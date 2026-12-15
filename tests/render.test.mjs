import test from 'node:test';
import assert from 'node:assert/strict';
import { parseReply, inline } from '../entry/src/main/ets/render/markdown.ts';
import { mathText, inlineMath, typeset } from '../entry/src/main/ets/render/math.ts';
import { compactCount, contextInfo, estimate, EventStream, FILE_PROMPT, payload, TEXT_LIMIT } from '../entry/src/main/ets/services/protocol.ts';

const raw = String.raw;
const gan = raw`\begin{aligned}
\mathcal{L}_D
&=\frac{1}{2}\mathbb{E}_{x}
\left[\max(0,1-D_{\mathrm{3D}}(x))\right]\\
&+\frac{1}{2}\mathbb{E}_{\hat{x}}
\left[\max(0,1+D_{\mathrm{3D}}(\hat{x}))\right]
\end{aligned}`;
const weight = raw`\lambda_{\mathrm{adaptive}}=\frac{
\left\|\nabla_{\theta_L}\mathcal{L}_{\mathrm{rec}}\right\|_2}{
\left\|\nabla_{\theta_L}\mathcal{L}_{\mathrm{GAN}}\right\|_2+\epsilon}`;
const message = raw`**GAN loss** 是什么？

## 1. Esser et al., 2021 指什么？
> **Taming Transformers**
> https://arxiv.org/abs/2012.09841

- **Encoder**：输入 \(x\)
- **Decoder**：输出 \(\hat{x}\)
1. 公式

| 特性 | 2D Discriminator | 3D Discriminator |
|:-|:-:|-:|
| 输入 | \(B\times C\) | \(B\times T\) |
| 差异 | 单帧 | 时空一致性 |
---
### 训练
\[
` + gan + raw`
\]
`;
const snippet = '    # 一个注释，含 ** 和 $x$，以及 |、##\n    loss = self.model(x)\n    return loss  ';
const fenced = '```python\n' + snippet + '\n```';

test('截图中的长回答能区分标题、引用、列表、表格、公式与 Python 缩进', () => {
  const blocks = parseReply((message + fenced).replaceAll('\n','\r\n'));
  assert.deepEqual(blocks.map(b=>b.kind), ['paragraph','title','quote','item','item','item','table','divider','title','math','code']);
  assert.deepEqual(blocks[0].runs[0],{text:'GAN loss',style:'',strong:true});
  assert.equal(blocks[1].level,2);
  assert.match(blocks[2].body,/Taming Transformers/);
  assert.ok(!blocks[2].body.includes('>'));
  assert.equal(blocks[3].runs.at(-1).style,'math');
  assert.equal(blocks[5].label,'1.');
  const table=blocks[6];
  assert.deepEqual(table.align,['left','center','right']);
  assert.equal(table.rows.length,3);
  assert.equal(mathText(table.rows[1][2][0].text),'B×T');
  assert.equal(blocks[9].body,gan);
  assert.equal(blocks[10].label,'python');
  assert.equal(blocks[10].body,snippet);
});

test('表中竖线、代码、链接和金额不会变成分栏或公式', () => {
  const table = parseReply('A | B\n:---|---:\n`a|b` | x\\|y\n\\(a|b\\) | **C**')[0];
  assert.equal(table.rows[1][0][0].text,'a|b');
  assert.equal(table.rows[1][1].map(r=>r.text).join(''),'x|y');
  assert.equal(table.rows[2][0][0].style,'math');
  assert.equal(table.rows[2][1][0].strong,true);
  const runs=inline('价格 $10 和 $20，`**x**`，[说明](https://example.org/a)，$x^2$');
  assert.equal(runs.filter(r=>r.style==='math').length,1);
  assert.equal(runs.find(r=>r.style==='code').text,'**x**');
  assert.equal(runs.find(r=>r.style==='link').text,'https://example.org/a');
  assert.equal(inline('价格 $10 和 $20').map(r=>r.text).join(''),'价格 $10 和 $20');
});

test('分段输出不丢失代码和公式，已完成段落保留稳定标识', () => {
  const content = message + fenced;
  for(let i=1;i<=content.length;i++) parseReply(content.slice(0,i));
  const finished = parseReply(content);
  const pending = parseReply(content.slice(0,-5));
  assert.equal(pending.at(-1).kind,'code');
  assert.notEqual(pending.at(-1).key,finished.at(-1).key);
  assert.equal(pending[0].key,finished[0].key);
  assert.equal(parseReply('$$a+b').at(-1).kind,'pending');
  assert.equal(parseReply('$$a+b$$。')[1].body,'。');
  assert.equal(parseReply('~~~text\n  x   y\n~~~')[0].body,'  x   y');
  assert.equal(parseReply('第一行\n第二行')[0].body,'第一行\n第二行');
});

const measure = (s,size)=>Array.from(s).length*size*0.6;
test('数字滤波器增益响应：常用对数、希腊字母和复指数均能排版', () => {
  const src = raw`G(\omega)=20\lg|H(e^{j\omega})|`;
  const [block] = parseReply('\\[\n' + src + '\n\\]');
  assert.equal(block.kind,'math');
  assert.equal(block.body,src);
  assert.equal(mathText(src),'G(ω)=20 lg |H(e^(jω))|');
  const {marks} = typeset(block.body,measure);
  assert.equal(marks.map(m=>m.text).join(''),'G(ω)=20 lg |H(ejω)|');
  const e = marks.find(m=>m.text==='e');
  const exponent = marks.filter(m=>m.y < e.y && m.size < e.size);
  assert.equal(exponent.map(m=>m.text).join(''),'jω');
  assert.deepEqual(inlineMath(src).find(p=>p.offset>0),{text:'jω',offset:6});
  assert.equal(mathText(raw`20\log_{10}\left|H(\omega)\right|`),'20 log₁₀|H(ω)|');
});

test('局部未知命令不影响整条公式，其余符号、分数和上标继续排版', () => {
  const src = raw`\omega+\custom{a}{b}+\frac{1}{2}e^{j\omega}`;
  assert.equal(mathText(src),'ω+\\custom{a}{b}+1/2e^(jω)');
  const { marks } = typeset(src,measure);
  assert.ok(marks.some(m=>m.text==='\\custom'));
  assert.ok(marks.some(m=>!m.text && m.width>0));
  assert.equal(marks.filter(m=>m.text==='ω').length,2);
  assert.deepEqual(inlineMath(src).at(-1),{text:'jω',offset:6});
});

test('GAN 与自适应权重公式的分数线、角标、希腊字母和换行', () => {
  for (const expression of [gan,weight,raw`\boxed{\mathcal L_{\mathrm{GAN}}=-\mathbb E_x[D_{\mathrm{3D}}(\hat x)]}`]) {
    const flat = mathText(expression);
    assert.doesNotMatch(flat,/[\\{}&]/);
    const box = typeset(expression,measure);
    assert.ok(box.width>50 && box.height>20);
    assert.ok(box.marks.some(m=>!m.text));
    assert.ok(box.marks.some(m=>m.text && m.size<14));
    for (const m of box.marks) {
      assert.ok(m.x>=0 && m.x<box.width && m.y>=0 && m.y<box.height,JSON.stringify(m));
    }
  }
  assert.equal(mathText(gan).split('\n').length,2);
  assert.match(mathText(weight),/∇.*θ.*ℒ.*rec.*‖/);
  assert.equal(mathText(raw`B\times C\times T\times H\times W`),'B×C×T×H×W');
  assert.equal(mathText(raw`\hat{x}\leq 1`),'x̂≤1');
  assert.equal(mathText(raw`\text{Batch Size}`),'Batch Size');
  assert.deepEqual(inlineMath(raw`D_{\mathrm{3D}}(x)^2`), [
    {text:'D',offset:0},{text:'3D',offset:-3},{text:'(x)',offset:0},{text:'2',offset:6}
  ]);
  assert.equal(mathText(raw`\unknown{xy}`),raw`\unknown{xy}`);
  const deep='{'.repeat(50)+'x'+'}'.repeat(50);
  assert.equal(mathText(deep),deep);
  assert.throws(()=>typeset(deep,measure),/depth/);
  assert.throws(()=>typeset('x'.repeat(2000),measure),/oversize/);
});

const pair = (q,a)=>[{role:'user', content:q},{role:'assistant',content:a}];
test('上下文复用请求的整轮裁剪逻辑，逐字符核对临界值', () => {
  const history=Array.from({length:24},(_,i)=>pair('第'+i+'问','a'.repeat(2000))).flat();
  for(const length of [1,1000,7990,12217,32000]) {
    const draft='问'.repeat(length);
    const info=contextInfo(history,draft,0,'',{context_window:128000});
    const {input}=JSON.parse(payload('x',[...history,{role:'user',content:draft}]));
    assert.equal(info.characters,input.reduce((s,m)=>s+m.content.length,0));
    assert.equal(info.tokens,input.reduce((s,m)=>s+estimate(m.content)+4,0));
    assert.equal(info.window,128000);
    assert.equal(info.pairs,(input.length-1)/2);
    assert.equal(info.omitted,24-info.pairs);
    assert.ok(info.pairs<=20 && info.characters<=TEXT_LIMIT);
  }
  const exact=pair('Q','A'.repeat(TEXT_LIMIT-2));
  assert.equal(contextInfo(exact,'a',0,'').pairs,1);
  assert.equal(contextInfo(exact,'ab',0,'').pairs,0);
});

test('草稿、单独附件和流式文本实时更新，发送时避免重复计算', () => {
  const empty=contextInfo([],'',0,'');
  assert.equal(empty.tokens,0);
  assert.equal(empty.window,0);
  const files=contextInfo([],'',1,'');
  assert.equal(files.characters,FILE_PROMPT.length);
  const sending=[{role:'user',content:FILE_PROMPT,filenames:['a.png']}];
  const info=contextInfo(sending,'',0,'第一段',{maxContextWindow:64000});
  assert.equal(info.files,1);
  assert.equal(info.tokens,files.tokens+estimate('第一段'));
  assert.equal(info.window,64000);
  assert.ok(contextInfo(sending,'',0,'第一段文字').tokens>info.tokens);
  assert.equal(compactCount(12500),'13k');
  assert.equal(compactCount(1500),'1.5k');
});

test('服务端 token 明细可本地保存，旧记录和缺失用量能正常读取，元数据不会回发', () => {
  const stream=new EventStream();
  const usage={input_tokens:121,output_tokens:80,total_tokens:201};
  const frame='data: {"type":"response.output_text.delta","delta":"测试"}\n\n' +
    'data: '+JSON.stringify({type:'response.completed',response:{usage}})+'\n\n';
  for(const c of frame) stream.push(c);
  assert.equal(stream.finish(),'测试');
  assert.deepEqual(stream.usage,usage);
  const h=pair('你好','测试');
  assert.equal(contextInfo(h,'',0,'').usage,undefined);
  Object.assign(h[1],{usage:stream.usage,modelName:'模型',effort:'high'});
  const saved=JSON.parse(JSON.stringify(h));
  assert.deepEqual(contextInfo(saved,'',0,'').usage,usage);
  const req=payload('x',saved.concat({role:'user',content:'继续'}));
  assert.doesNotMatch(req,/usage|modelName|effort|output_tokens/);
  const invalid=new EventStream();
  invalid.push(frame.replace('"input_tokens":121','"input_tokens":-1'));
  assert.equal(invalid.usage,undefined);
});
