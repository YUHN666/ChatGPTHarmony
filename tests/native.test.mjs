import test from 'node:test';
import assert from 'node:assert/strict';
import { generateKeyPairSync, createPublicKey, sign, verify } from 'node:crypto';
import { readFileSync, readdirSync } from 'node:fs';
import {
  authorize, callback, verifyClaims, REGISTER, PLAN, ISSUER, RESOURCE, hasPlan,
  withTokens, rsaSpki, payload, catalog, EventStream, serviceFailure
} from '../entry/src/main/ets/services/protocol.ts';

const attempt = {
  redirect: 'http://127.0.0.1:51801/auth/callback', verifier: 'local-private-verifier',
  client: '', state: 'test-state', nonce: 'random-nonce'
};
const registered = {...attempt, client: 'oaiapp_test'};
const host = 'urn:uuid:bb922845-54c9-46d8-9d79-e66f50319a62';
const claims = { sub: 'userA', iss: ISSUER, nonce: attempt.nonce, exp: 101, iat: 70, aud: registered.client };

test('首次动态注册，回访复用 client，授权 URL 不含 verifier、令牌或密钥', () => {
  const url = new URL(authorize(attempt, host, 'hash', false));
  assert.equal(url.origin + url.pathname, ISSUER + '/api/accounts/authorize');
  const q = url.searchParams;
  assert.equal(q.get('client_id'), REGISTER);
  assert.equal(q.get('ext_agent_host_id'), host);
  assert.equal(q.get('agent_name_hint'), '轻聊原生版');
  assert.equal(q.get('resource'), RESOURCE);
  assert.equal(q.get('redirect_uri'), attempt.redirect);
  assert.equal(q.get('code_challenge_method'), 'S256');
  assert.equal(q.get('code_challenge'), 'hash');
  assert.ok(q.get('scope').split(' ').includes(PLAN));
  assert.doesNotMatch(url.href, /local-private-verifier|client_secret|access_token|refresh_token|id_token_hint/);
  const retry = new URL(authorize(registered, host, 'hash2', true)).searchParams;
  assert.equal(retry.get('client_id'), registered.client);
  assert.equal(retry.has('agent_name_hint'), false);
  assert.equal(retry.get('prompt'), 'consent');
});

const req = (q) => 'GET /auth/callback?' + q + ' HTTP/1.1\r\nHost: 127.0.0.1:51801';
const ok = 'state=test-state&client_id=oaiapp_test&code=ok%2Bx';
test('认证回调仅接收匹配的本机请求、路径、端口、state 和应用 ID', () => {
  const expected = {client: registered.client, code:'ok+x'};
  assert.deepEqual(callback(req(ok), attempt), expected);
  assert.deepEqual(callback(req('state=test-state&code=ok%2Bx'), registered), expected);
  for (const raw of [req(ok).replace('GET','POST'),req(ok).replace('51801','51802'),
    req(ok).replace('127.0.0.1','localhost'), req(ok).replace('/auth','/other'),
    req(ok).replace('test-state','bad'), req(ok + '&state=bad'), req(ok + '&code=x'),
    req(ok + '&bad=%xx'), req(ok) + '\r\nHost: example.org',req('error=access_denied')]) {
    assert.equal(callback(raw, attempt), null);
  }
  assert.throws(() => callback(req(ok + '&error=access_denied'), attempt), /denied/);
  assert.throws(() => callback(req(ok.replace('oaiapp_test', 'other')), registered), /registration/);
  assert.throws(() => callback(req('code=12&state=test-state'), attempt), /registration/);
  assert.throws(() => callback(req(ok.replace('oaiapp_test', REGISTER)), attempt), /registration/);
});

test('用本地生成的 RSA 密钥验证 DER 公钥转换和篡改检测', () => {
  const {publicKey, privateKey} = generateKeyPairSync('rsa', {modulusLength:2048});
  const jwk = publicKey.export({format:'jwk'});
  const der = rsaSpki(Buffer.from(jwk.n,'base64url'), Buffer.from(jwk.e,'base64url'));
  const restored = createPublicKey({key:Buffer.from(der),type:'spki',format:'der'});
  const sig = sign('RSA-SHA256', Buffer.from('header.payload'), privateKey);
  assert.ok(verify('RSA-SHA256', Buffer.from('header.payload'), restored, sig));
  assert.ok(!verify('RSA-SHA256', Buffer.from('header.tamper'), restored, sig));
});

test('验证令牌身份、授权对象、有效期和随机数', () => {
  const check = patch => verifyClaims({...claims,...patch}, attempt, registered.client, 'userA', 100);
  check({});
  check({aud:['another',registered.client],azp:registered.client});
  for (const patch of [{iss:'https://invalid.example'}, {nonce:'bad'}, {aud:'test'}, {sub:'other'},
    {exp:100},{iat:191},{aud:[registered.client,'second']},{azp:'other'}]) {
    assert.throws(() => check(patch), /identity/);
  }
});

test('刷新保留未变的权限并轮换刷新令牌，权限缺失时停用套餐', () => {
  const before = {client:'test',subject:'u',email:'',access:'old',refresh:'refresh1',scopes:'',expires:10};
  const token = {access_token:'new',refresh_token:'refresh2',token_type:'Bearer',expires_in:3600};
  assert.ok(!hasPlan(withTokens(before, token, 100)));
  const s = withTokens(before,{...token,scope:'resource.invoke ' + PLAN},100);
  assert.equal(s.expires,3600100);
  assert.equal(s.refresh,'refresh2');
  assert.ok(hasPlan(withTokens(s,token,100)));
  assert.ok(!hasPlan(withTokens(s,{...token,scope:'openid'},100)));
  assert.throws(() => withTokens(s,{...token,token_type:'other'},100));
});

test('模型来自账号可见列表，按服务端顺序排列', () => {
  const models = catalog(JSON.stringify({models:[
    {visibility:'list',slug:'a'}, {visibility:'hide',slug:'b'}, {visibility:'list',slug:'c'}
  ]}));
  assert.deepEqual(models.map(m=>m.slug),['a','c']);
  assert.throws(()=>catalog('{"models":[]}'), /models/);
});

test('只发送当前会话最近的完整轮次，不依赖服务端持久化', () => {
  const history=Array.from({length:51},(_,i)=>({role:i%2?'assistant':'user',content:String(i)}));
  const body=JSON.parse(payload('selected',history));
  assert.deepEqual(body,{model:'selected',stream:true,store:false,input:history.slice(-41)});
  history[49].content='x'.repeat(48000);
  assert.equal(JSON.parse(payload('selected',history)).input.length,1);
});

test('SSE 逐字节、中文和 emoji 跨包、多行、心跳、CRLF 与无尾换行', () => {
  const data = ': ping\r\n\r\nevent: part\r\ndata: {"type":"response.output_text.delta",\r\ndata: "delta":"你好✨"}\r\n\r\n' +
    'data: {"type":"response.output_text.delta","delta":"🌙"}\n\ndata: {"type":"response.completed"}';
  const decoder = new TextDecoder(), stream = new EventStream();
  for (const b of Buffer.from(data)) stream.push(decoder.decode(Uint8Array.of(b), {stream:true}));
  assert.equal(stream.finish(),'你好✨🌙');
});

test('断流和失败不能伪装成完整回答，额度、资格和连接错误分别处理', () => {
  const stream = new EventStream();
  stream.push('data: {"type":"response.output_text.delta","delta":"half"}\n\ndata: [DONE]\n\n');
  assert.throws(()=>stream.finish(), /stream/);
  assert.throws(()=>stream.push('data: {"type":"response.failed","response":{"error":{"code":"subscription_sharing_usage_limit_exceeded"}}}\n\n'),/limit/);
  assert.equal(serviceFailure(403,'{"error":{"code":"subscription_sharing_user_not_eligible"}}').message,'ineligible');
  assert.equal(serviceFailure(403,'<body>').message,'forbidden');
  assert.equal(serviceFailure(401,'').message,'expired');
  assert.equal(serviceFailure(503,'').message,'unavailable');
});

test('应用不含网页组件或私有接口，数据库加密并且只声明联网权限', () => {
  const base = new URL('../entry/src/main/',import.meta.url);
  const manifest = JSON.parse(readFileSync(new URL('module.json5',base),'utf8'));
  assert.deepEqual(manifest.module.requestPermissions,[{name:'ohos.permission.INTERNET'}]);
  const dir = new URL('ets/',base);
  const source = readdirSync(dir,{recursive:true}).filter(p=>p.endsWith('.ts')||p.endsWith('.ets'))
    .map(p=>readFileSync(new URL(p.replaceAll('\\','/'),dir),'utf8')).join('\n');
  assert.doesNotMatch(source,/ArkWeb|Web\(\{|backend-api|console\.|remoteValidation:|client_secret/);
  assert.match(source,/encrypt: true/);
  assert.match(source,/address: '127\.0\.0\.1'/);
});
