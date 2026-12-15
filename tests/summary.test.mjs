import test from 'node:test';
import assert from 'node:assert/strict';
import {EventStream, payload, elapsedLabel, contextInfo, serviceFailure, canSummarize} from '../entry/src/main/ets/services/protocol.ts';

const user = {role:'user',content:'测试'};
const delta = (delta,summary_index=0,output_index=0)=>({type:'response.reasoning_summary_text.delta',delta,summary_index,output_index});
const item = text => ({type:'reasoning',summary:[{type:'summary_text',text}]});
const send = (stream, data) => stream.push('data: '+JSON.stringify(data)+'\r\n\r\n');
const answer = {type:'response.output_text.delta',delta:'回答'};
const done = {type:'response.completed'};

test('开关、模型能力、默认与禁用思考的请求参数',()=>{
  const body=(effort,on)=>JSON.parse(payload('x',[user],effort,[],on));
  assert.deepEqual(body('high',true).reasoning,{effort:'high',summary:'auto'});
  assert.deepEqual(body('',true).reasoning,{summary:'auto'});
  assert.deepEqual(body('none',true).reasoning,{effort:'none'});
  assert.equal(body('',false).reasoning,undefined);
  assert.equal(canSummarize({},'medium'),true);
  assert.equal(canSummarize({supports_reasoning_summaries:false},'high'),false);
  assert.equal(canSummarize({supportsReasoningSummaries:false},''),false);
  assert.equal(canSummarize({},'none'),false);
});

test('乱序分段、文本结束、段落结束、条目结束和最终快照去重，首字独立计时',()=>{
  const s=new EventStream(true);
  send(s,delta('另一个条目',0,2));
  send(s,delta('第二段',1));
  send(s,delta('第一'));
  send(s,delta('段'));
  assert.equal(s.summary,'第一段\n\n第二段\n\n另一个条目');
  assert.equal(s.firstTextAt,0);
  assert.equal(s.text,'');
  send(s,{type:'response.reasoning_summary_text.done',text:'第一段',summary_index:0,output_index:0});
  send(s,{type:'response.reasoning_summary_part.done',part:{type:'summary_text',text:'第二段。'},summary_index:1,output_index:0});
  send(s,{type:'response.output_item.done',item:item('另一个条目'),output_index:2});
  send(s,answer);
  const started=s.firstTextAt;
  assert.ok(started>0);
  send(s,answer);
  send(s,{...done,response:{output:[{...item('第一段'),summary:[{type:'summary_text',text:'第一段'},{type:'summary_text',text:'第二段。'}]},{type:'message'},item('另一个条目')]}});
  assert.equal(s.finish(),'回答回答');
  assert.equal(s.firstTextAt,started);
  assert.equal(s.summary,'第一段\n\n第二段。\n\n另一个条目');
  assert.equal(elapsedLabel(1099),'1 秒');
  assert.equal(elapsedLabel(990),'不足 1 秒');
  assert.equal(elapsedLabel(63150),'1 分 3 秒');
});

test('只读公开摘要字段，关闭时忽略摘要，不把内部字段当摘要或回答',()=>{
  for(const on of [false,true]) {
    const s=new EventStream(on);
    send(s,{type:'response.reasoning_text.delta',delta:'PRIVATE'});
    send(s,{type:'response.reasoning_summary_part.done',part:{type:'text',text:'PRIVATE'}});
    send(s,answer);
    send(s,{...done,response:{output:[{...item('摘要'),content:[{type:'reasoning_text',text:'PRIVATE'}],encrypted_content:'PRIVATE'},
      {type:'message',summary:[{type:'summary_text',text:'PRIVATE'}]}]}});
    assert.equal(s.finish(),'回答');
    assert.equal(s.summary,on?'摘要':'');
  }
  const empty = new EventStream(true);
  send(empty,answer);send(empty,done);
  assert.equal(empty.finish(),'回答');
  assert.equal(empty.summary,'');
  const incomplete=new EventStream(true);
  send(incomplete,delta('摘要'));send(incomplete,done);
  assert.throws(()=>incomplete.finish(),/stream/);
});

test('摘要与计时可保存，不纳入上下文统计或后续请求',()=>{
  const messages=[user,{role:'assistant',content:'回答'}];
  const info=contextInfo(messages,'继续',0,'');
  const saved=JSON.parse(JSON.stringify([user,{...messages[1],summary:'仅保存在本机',firstTextMs:3050}]));
  assert.equal(saved[1].firstTextMs,3050);
  assert.equal(saved[1].summary,'仅保存在本机');
  assert.deepEqual(contextInfo(saved,'继续',0,''),info);
  assert.doesNotMatch(payload('x',saved.concat(user),'high',[],true),/仅保存在本机|firstTextMs/);
});

test('只允许明确拒绝摘要参数的 HTTP 请求回退',()=>{
  const cause='{"error":{"param":"reasoning.summary"}}';
  for(const code of [400,422]) assert.equal(serviceFailure(code,cause).message,'summaryRejected');
  for(const code of [200,401,403,429,500,503]) assert.notEqual(serviceFailure(code,cause).message,'summaryRejected');
  assert.equal(serviceFailure(400,'{"error":{"param":"reasoning.effort"}}').message,'effort');
  assert.equal(serviceFailure(400,'{"error":{"message":"Reasoning summaries are not supported"}}').message,'summaryRejected');
});

test('摘要长度受限，不截断正式回答',()=>{
  const s=new EventStream(true);
  send(s,delta('字'.repeat(25000)));
  assert.match(s.summary,/已截取/);
  assert.ok(s.summary.length<24100);
  send(s,answer);send(s,done);
  assert.equal(s.finish(),'回答');
});
