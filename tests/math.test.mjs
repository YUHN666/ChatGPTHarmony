import test from 'node:test';
import assert from 'node:assert/strict';
import { mathText, inlineMath, typeset } from '../entry/src/main/ets/render/math.ts';
import { parseReply, inline } from '../entry/src/main/ets/render/markdown.ts';

const raw = String.raw;
const measure = (s,size)=>Array.from(s).length*size*0.6;

test('根指数与分数整体的乘方不会混入被开方数或分母', () => {
  assert.equal(mathText(raw`\sqrt[3]{x+1}`),'∛(x+1)');
  assert.equal(mathText(raw`\sqrt[n]{\frac{a}{b}}`),'√[n](a/b)');
  const {marks}=typeset(raw`\sqrt[3]{x+1}`,measure);
  const index=marks.find(m=>m.text==='3'), root=marks.find(m=>m.text==='√');
  assert.ok(index.y<root.y && index.size<root.size);
  assert.equal(mathText(raw`\frac{a}{b}^2`),'(a/b)²');
  assert.deepEqual(inlineMath(raw`\frac{a}{b}^2`),[{text:'(a/b)',offset:0},{text:'2',offset:6}]);
});

test('矩阵按行列布局，负数保留单独列，行列式与不同括号可以区分', () => {
  for (const [env,pair] of Object.entries({pmatrix:'()',bmatrix:'[]',Bmatrix:'{}',vmatrix:'||',Vmatrix:'‖‖'})) {
    const src = '\\begin{'+env+'}1&-2\\\\3&-4\\end{'+env+'}';
    assert.equal(parseReply(src)[0].kind,'math');
    assert.equal(mathText(src),pair[0]+'1,  -2;  3,  -4'+pair[1]);
    const box=typeset(src,measure);
    const [a,b,c,d]=['1','2','3','4'].map(s=>box.marks.find(m=>m.text===s));
    assert.ok(a.x===c.x && b.x===d.x && a.y===b.y && c.y===d.y && a.y<c.y && b.x-a.x>20);
    assert.equal(box.marks.filter(m=>m.stretch>1).map(m=>m.text).join(''),pair);
  }
  const cases=raw`f(x)=\begin{cases} x & x\ge 0 \\ -x & x<0\end{cases}`;
  assert.equal(typeset(cases,measure).marks.filter(m=>m.stretch).length,1);
  assert.equal(mathText(raw`\begin{array}{cc}a&b\\c&d\end{array}`),'a,  b;  c,  d');
  assert.equal(mathText(raw`\text{A \& B}`),'A & B');
});

test('常见工程符号、否定关系、导数与箭头标注', () => {
  assert.equal(mathText(raw`x\not=0,\ y\not\in A`),'x≠0, y∉A');
  assert.equal(mathText(raw`\dot x+\ddot y+\tilde z`),'x\u0307+y\u0308+z\u0303');
  assert.equal(mathText(raw`\sinc(t)=\frac{\sin(\pi t)}{\pi t}`),'sinc (t)=(sin (πt))/(πt)');
  const {marks}=typeset(raw`A\overset{\mathrm{FFT}}{\longrightarrow}B`,measure);
  assert.ok(marks.find(m=>m.text==='FFT').y<marks.find(m=>m.text==='⟶').y);
});

test('残缺参数、重复上标和未闭合公式保留可读文字，不吞后续标题代码', () => {
  for (const bad of [raw`\frac{a}`,raw`\sqrt[3{x}`,'a^2^3','{a','b}',raw`\begin{matrix}1&2\end{pmatrix}`]) {
    assert.equal(mathText(bad),bad);
    assert.deepEqual(inlineMath(bad),[{text:bad,offset:0}]);
    assert.throws(()=>typeset(bad,measure));
  }
  const reply=parseReply('\\[x^2\n\n## 下一节\n文字\n~~~python\nx=1\n~~~');
  assert.deepEqual(reply.map(b=>b.kind),['pending','title','paragraph','code']);
});

test('数字开头的行内公式、美元金额与表格内的绝对值', () => {
  const runs=inline('价格 $10 和 $20，计算 $2 + 3 = 5$ 或 $1 + x^2$。');
  assert.deepEqual(runs.filter(r=>r.style==='math').map(r=>r.text),['2 + 3 = 5','1 + x^2']);
  const table=parseReply('| a | b |\n|:-|:-|\n| $$|H|$$ | 1 |')[0];
  assert.equal(table.rows[1][0][0].text,'|H|');
});
