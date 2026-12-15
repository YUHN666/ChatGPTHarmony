import test from 'node:test';
import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import { stripTypeScriptTypes } from 'node:module';
import { EventEmitter } from 'node:events';
import * as crypto from 'node:crypto';
import { ISSUER, RESOURCE, payload, catalog } from '../entry/src/main/ets/services/protocol.ts';

// Run the actual non-UI ArkTS modules with in-memory replacements for the
// HarmonyOS framework calls. This test never contacts a live identity provider.
const dir = new URL('../entry/src/main/ets/services/', import.meta.url);
const { publicKey, privateKey } = crypto.generateKeyPairSync('rsa', {modulusLength:2048});
const as64 = value => Buffer.from(JSON.stringify(value)).toString('base64url');
const mockUtil = {
  TextDecoder: {create() {
    const d = new TextDecoder();
    return {decodeToString: (bytes, options) => d.decode(bytes, options)};
  }},
  TextEncoder: class {encodeInto(str) {return Buffer.from(str)}},
  Base64Helper: class {
    encodeToStringSync(bytes) {return Buffer.from(bytes).toString('base64')}
    decodeSync(text) {return Buffer.from(text,'base64')}
  },
  generateRandomBinaryUUID: () => crypto.randomBytes(16)
};
const mockCrypto = {
  createRandom: () => ({generateRandomSync: len => ({data:crypto.randomBytes(len)})}),
  createMd() {
    const hash=crypto.createHash('sha256');
    return {update: blob => hash.update(blob.data), digest: () => ({data:hash.digest()})};
  },
  createAsyKeyGenerator: () => ({
    convertKey: data => ({pubKey:crypto.createPublicKey({type:'spki',format:'der',key:data.data})})
  }),
  createVerify() {
    let key;
    return {
      init: k => { key=k; },
      verify: (data, sig) => crypto.verify('RSA-SHA256',data.data,key,sig.data)
    };
  }
};
let socketServer, query, returnedPage, tokenCalls=0, refreshes=0, revoked=false, corrupt=false;
const socket = {constructTCPSocketServerInstance() {
  const server = new EventEmitter();
  server.listen = addr => { server.addr=addr; };
  server.getLocalAddress = () => server.addr;
  socketServer = server;
  return server;
}};
const context = {async openLink(url) {
  query = new URL(url).searchParams;
  const redirect = new URL(query.get('redirect_uri'));
  assert.equal(redirect.hostname, '127.0.0.1');
  assert.equal(Number(redirect.port),socketServer.addr.port);
  const c=new EventEmitter();
  c.close=async()=>{ c.emit('close') };
  c.send=async msg=>{ returnedPage=msg.data };
  socketServer.emit('connect',c);
  for (const fragment of ['GET /auth/call','back?code=unit_code&client_id=oaiapp_mock&state=',
    query.get('state'),' HTTP/1.1\r\nHost: ',redirect.host,'\r\n\r\n']) {
    c.emit('message',{message:new TextEncoder().encode(fragment).buffer});
  }
}};

function service(url,opts) {
  const data = new URLSearchParams(opts.extraData);
  if (url === ISSUER+'/.well-known/jwks.json') {
    return {keys:[{...publicKey.export({format:'jwk'}),kid:'k',alg:'RS256'}]};
  }
  if (url === ISSUER+'/api/accounts/oauth/token') {
    tokenCalls++;
    assert.equal(data.get('client_id'),'oaiapp_mock');
    assert.equal(data.get('resource'),RESOURCE);
    if (data.get('grant_type') === 'refresh_token') {
      refreshes++;
      assert.equal(data.get('refresh_token'),'rotate1');
      return {token_type:'Bearer',access_token:'access2',refresh_token:'rotate2',expires_in:3600};
    }
    assert.equal(data.get('code'),'unit_code');
    assert.equal(data.get('redirect_uri'),query.get('redirect_uri'));
    const challenge=crypto.createHash('sha256').update(data.get('code_verifier')).digest('base64url');
    assert.equal(challenge,query.get('code_challenge'));
    const now=Math.floor(Date.now()/1000);
    const claims={iss:ISSUER,sub:'user',aud:data.get('client_id'),nonce:query.get('nonce'),iat:now,exp:now+600};
    const body=as64({kid:'k',alg:'RS256'})+'.'+as64(claims);
    const sig=crypto.sign('RSA-SHA256',Buffer.from(body),privateKey);
    if (corrupt) sig[0]^=1;
    return {id_token:body+'.'+sig.toString('base64url'),access_token:'access1',
      token_type:'Bearer',refresh_token:'rotate1',expires_in:60,scope:query.get('scope')};
  }
  if (url === RESOURCE+'/models') {
    assert.equal(opts.header.Authorization,'Bearer access2');
    return {models:[{display_name:'Test',slug:'test',visibility:'list'}]};
  }
  if (url === ISSUER+'/api/accounts/oauth/revoke') {
    assert.equal(data.get('token'),'rotate2');
    revoked=true;
    return {};
  }
  assert.fail('Unexpected destination');
}
const requests=[];
const http = {
  RequestMethod:{GET:'GET',POST:'POST'},HttpDataType:{STRING:1},
  createHttp() {
    const req=new EventEmitter();
    req.destroy=()=>req.removeAllListeners();
    req.request=async(url,opts)=>({responseCode:200,result:JSON.stringify(service(url,opts))});
    req.requestInStream=async(url,opts)=>{
      assert.equal(url, RESOURCE+'/responses');
      assert.equal(opts.header.Authorization,'Bearer access2');
      const body=JSON.parse(opts.extraData);
      assert.equal(body.model,'test');
      const question=body.input[0].content;
      requests.push(body);
      if (question==='cancel') return 200;
      const write = data => req.emit('dataReceive',Uint8Array.from(Buffer.from(data)).buffer);
      if (question==='live' || question==='stopSummary') {
        write('data: {"type":"response.reasoning_summary_text.delta","delta":"公开摘要"}\n\n');
        if (question==='stopSummary') return 200;
      }
      if ((question==='reject' && body.reasoning?.summary) || question==='busy' || question==='partial') {
        if (question==='partial') write('data: {"type":"response.output_text.delta","delta":"半句"}\n\n');
        write('{"error":{"param":"reasoning.summary"}}');
        req.emit('dataEnd');
        return question==='busy'?429:400;
      }
      const response=body.input[0].content==='early'?{usage:{input_tokens:84,output_tokens:7}}:{};
      const bytes=Buffer.from('data: {"type":"response.output_text.delta","delta":"收到！"}\n\ndata: '+
        JSON.stringify({type:'response.completed',response})+'\n\n');
      const send=()=>{
        for (const byte of bytes) req.emit('dataReceive',Uint8Array.of(byte).buffer);
        req.emit('dataEnd');
      };
      if (question==='live') setTimeout(send,160);
      else if (question==='late') setTimeout(send,1);
      else send();
      return 200;
    };
    return req;
  }
};

// The imports below are replaced only inside this Node test process.
const mocks = {util:mockUtil,crypto:mockCrypto,socket,http};
const protocol = await import('../entry/src/main/ets/services/protocol.ts');
Object.assign(mocks,protocol);
globalThis.__frameworkMocks = mocks;
for (const name of ['Loopback','Transport','OAuth']) {
  const raw=readFileSync(new URL(name+'.ets',dir),'utf8');
  const js=stripTypeScriptTypes(raw.replace(/import\s*\{[^}]+\}\s*from\s*'[^']+';/g,''));
  const entry='const {' + Object.keys(mocks).join(',') + '} = globalThis.__frameworkMocks;\n'+js;
  Object.assign(mocks,await import('data:text/javascript;base64,'+Buffer.from(entry).toString('base64')));
}
delete globalThis.__frameworkMocks;

test('模拟流式摘要先于正文到达、停止生成、降级和禁止重复发送', async()=>{
  const stream=new mocks.StreamRequest();
  const frames=[];
  const send=(question,render=()=>{})=>{
    const body=summary=>payload('test',[{role:'user',content:question}],'high',[],summary);
    return stream.send('access2',body(true),render,()=>body(false));
  };
  assert.equal(await send('live',(...frame)=>frames.push(frame)),'收到！');
  assert.deepEqual(frames[0],['','公开摘要',0]);
  assert.ok(stream.firstTextAt>0);
  assert.equal(stream.summary,'公开摘要');
  const pending=send('stopSummary',()=>stream.cancel());
  await assert.rejects(pending,/cancelled/);
  assert.equal(stream.summary,'');
  assert.equal(stream.firstTextAt,0);
  assert.equal(await send('reject'),'收到！');
  assert.equal(stream.summaryRejected,true);
  assert.deepEqual(requests.slice(-2).map(b=>b.reasoning),[{effort:'high',summary:'auto'},{effort:'high'}]);
  assert.deepEqual(requests.at(-2).input,requests.at(-1).input);
  const before=requests.length;
  await assert.rejects(send('busy'),/limit/);
  await assert.rejects(send('partial'),/stream/);
  assert.equal(requests.length,before+2);
});

test('模拟端到端授权、重启恢复、并发刷新、模型获取、流式回答、取消、撤销和验签失败',async()=>{
  let saved='';
  const db={
    host:'urn:uuid:'+crypto.randomUUID(),
    async save(session){ saved=JSON.stringify(session) },
    async get(){return saved},
    async put(key,value){assert.equal(key,'active');saved=value}
  };
  const initial=new mocks.OAuth(db);
  const session=await initial.signIn(context);
  assert.equal(session.subject,'user');
  assert.match(returnedPage,/200 OK/);
  assert.doesNotMatch(returnedPage,/unit_code/);
  const auth=new mocks.OAuth(db);
  await auth.resume();
  const tokens=await Promise.all([auth.token(),auth.token()]);
  assert.deepEqual(tokens,['access2','access2']);
  assert.equal(refreshes,1);
  assert.equal(tokenCalls,2);
  const models=catalog(await mocks.fetchText(RESOURCE+'/models',tokens[0]));
  const stream=new mocks.StreamRequest();
  const run = text => stream.send(tokens[0],payload(models[0].slug,[{role:'user',content:text}]),()=>{});
  assert.equal(await run('early'),'收到！');
  assert.deepEqual(stream.usage,{input_tokens:84,output_tokens:7,total_tokens:91});
  assert.equal(await run('late'),'收到！');
  assert.equal(stream.usage,undefined);
  const stopped=run('cancel');
  stream.cancel();
  await assert.rejects(stopped,/cancelled/);
  assert.ok(await auth.logout());
  assert.equal(saved,'');
  assert.ok(revoked);
  corrupt=true;
  await assert.rejects(auth.signIn(context),/identity/);
  assert.equal(saved,'');
});
