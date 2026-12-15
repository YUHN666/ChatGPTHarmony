import { cryptoFramework as crypto } from '@kit.CryptoArchitectureKit';
import { util } from '@kit.ArkTS';
import { common } from '@kit.AbilityKit';
import { Session, Attempt, Tokens, ISSUER, RESOURCE, Identity, rsaSpki, verifyClaims,
  hasPlan, authorize, form, withTokens } from './protocol';
import { Loopback } from './Loopback';
import { Local, Account } from './Local';
import { fetchText } from './Transport';

interface JwtHeader {
  alg: string;
  kid: string;
  crit?: string[];
}
interface Jwk {
  kty: string;
  kid: string;
  alg?: string;
  use?: string;
  n: string;
  e: string;
}
interface KeySet {
  keys: Jwk[];
}

const base64 = new util.Base64Helper();
const TOKEN = ISSUER + '/api/accounts/oauth/token';
const loopback = new Loopback();

function encode(bytes: Uint8Array): string {
  return base64.encodeToStringSync(bytes).replace(/=/g, '').replace(/\+/g, '-').replace(/\//g, '_');
}
function decode(s: string): Uint8Array {
  if (!/^[\w-]+$/.test(s)) throw new Error('identity');
  return base64.decodeSync(s.replace(/-/g, '+').replace(/_/g, '/') + '='.repeat((4 - s.length % 4) % 4));
}
function random(): string {
  return encode(crypto.createRandom().generateRandomSync(32).data);
}
async function challenge(verifier: string): Promise<string> {
  const sha = crypto.createMd('SHA256');
  await sha.update({ data: new util.TextEncoder().encodeInto(verifier) });
  return encode((await sha.digest()).data);
}

async function identity(token: string, a: Attempt, client: string, prior: string): Promise<Identity> {
  const parts = token.split('.');
  if (parts.length !== 3) throw new Error('identity');
  const decoder = util.TextDecoder.create('utf-8');
  const header = JSON.parse(decoder.decodeToString(decode(parts[0]))) as JwtHeader;
  if (header.alg !== 'RS256' || !header.kid || header.crit) throw new Error('identity');
  const keys = JSON.parse(await fetchText(ISSUER + '/.well-known/jwks.json')) as KeySet;
  const key = keys.keys.find((k: Jwk) => k.kid === header.kid && k.kty === 'RSA' &&
    (!k.alg || k.alg === 'RS256') && (!k.use || k.use === 'sig'));
  if (!key) throw new Error('identity');
  const n = decode(key.n);
  if (![256, 384, 512].includes(n.length)) throw new Error('identity');
  const algorithm = 'RSA' + (n.length * 8).toString();
  const generator = crypto.createAsyKeyGenerator(algorithm);
  const pair = await generator.convertKey({ data: rsaSpki(n, decode(key.e)) }, null);
  const verify = crypto.createVerify(algorithm + '|PKCS1|SHA256');
  await verify.init(pair.pubKey);
  const signed = new util.TextEncoder().encodeInto(parts[0] + '.' + parts[1]);
  if (!await verify.verify({ data: signed }, { data: decode(parts[2]) })) throw new Error('identity');
  const claims = JSON.parse(decoder.decodeToString(decode(parts[1]))) as Identity;
  verifyClaims(claims, a, client, prior, Date.now() / 1000);
  return claims;
}

export class OAuth {
  private local: Local;
  private renew?: Promise<Session>;
  active?: Session;

  constructor(local: Local) {
    this.local = local;
  }

  cancel(): void {
    loopback.cancel();
  }

  async resume(): Promise<void> {
    const saved = await this.local.get('active');
    this.active = saved ? JSON.parse(saved) as Session : undefined;
  }

  async signIn(context: common.UIAbilityContext, account?: Account, consent: boolean = false): Promise<Session> {
    const attempt: Attempt = {
      client: account?.client || '', redirect: await loopback.listen(),
      verifier: random(), state: random(), nonce: random()
    };
    const address = authorize(attempt, this.local.host, await challenge(attempt.verifier), consent);
    const grant = await loopback.wait(attempt, () => context.openLink(address, { appLinkingOnly: false }));
    const result = await fetchText(TOKEN, '', form({
      grant_type: 'authorization_code', client_id: grant.client, code: grant.code,
      code_verifier: attempt.verifier, redirect_uri: attempt.redirect, resource: RESOURCE
    }));
    const t = JSON.parse(result) as Tokens;
    const claims = await identity(t.id_token || '', attempt, grant.client, account?.subject || '');
    const initial: Session = {
      client: grant.client, subject: claims.sub, email: claims.email || '',
      access: '', refresh: '', expires: 0, scopes: ''
    };
    const session = withTokens(initial, t, Date.now());
    await this.local.save(session);
    this.active = session;
    return session;
  }

  private async refresh(s: Session): Promise<Session> {
    if (!s.refresh) throw new Error('expired');
    const text = await fetchText(TOKEN, '', form({
      grant_type: 'refresh_token', refresh_token: s.refresh, client_id: s.client, resource: RESOURCE
    }));
    const session = withTokens(s, JSON.parse(text) as Tokens, Date.now());
    await this.local.save(session);
    this.active = session;
    return session;
  }

  async token(): Promise<string> {
    let s = this.active;
    if (!s) throw new Error('expired');
    if (s.expires <= Date.now() + 90000) {
      if (!this.renew) this.renew = this.refresh(s);
      try {
        s = await this.renew;
      } finally {
        this.renew = undefined;
      }
    }
    if (!hasPlan(s)) throw new Error('scope');
    return s.access;
  }

  async logout(): Promise<boolean> {
    const s = this.active;
    let confirmed = false;
    if (s && s.refresh) {
      const data = form({ token: s.refresh, token_type_hint: 'refresh_token', client_id: s.client });
      for (let i = 0; i < 2; i++) {
        try {
          await fetchText(ISSUER + '/api/accounts/oauth/revoke', '', data);
          confirmed = true;
          break;
        } catch (e) {
          if (['expired', 'forbidden'].includes((e as Error).message)) break;
          if (!i) await new Promise<void>((resolve) => setTimeout(resolve, 900));
        }
      }
    }
    await this.local.put('active', '');
    this.active = undefined;
    return confirmed;
  }
}
