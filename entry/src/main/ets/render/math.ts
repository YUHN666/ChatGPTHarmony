/** A small, local TeX layout engine. No HTML, macros, network fetches, or executable input. */
const symbols: Record<string, string> = {
  alpha:'α', beta:'β', gamma:'γ', delta:'δ', epsilon:'ε', varepsilon:'ε', eta:'η', theta:'θ', vartheta:'ϑ',
  zeta:'ζ', iota:'ι', kappa:'κ', lambda:'λ', mu:'μ', nu:'ν', xi:'ξ', pi:'π', rho:'ρ', sigma:'σ',
  tau:'τ', upsilon:'υ', phi:'φ', varphi:'φ', chi:'χ', psi:'ψ', omega:'ω', Gamma:'Γ', Delta:'Δ', Theta:'Θ',
  Lambda:'Λ', Xi:'Ξ', Pi:'Π', Sigma:'Σ', Phi:'Φ', Psi:'Ψ', Omega:'Ω', partial:'∂', nabla:'∇', infty:'∞',
  pm:'±', mp:'∓', times:'×', cdot:'·', div:'÷', ast:'∗', circ:'∘', otimes:'⊗', oplus:'⊕', sum:'∑',
  prod:'∏', int:'∫', iint:'∬', oint:'∮', le:'≤', leq:'≤', ge:'≥', geq:'≥', ne:'≠', neq:'≠',
  ll:'≪', gg:'≫', approx:'≈', sim:'∼', simeq:'≃', equiv:'≡', propto:'∝', triangleq:'≜', forall:'∀',
  exists:'∃', in:'∈', notin:'∉', subset:'⊂', subseteq:'⊆', emptyset:'∅', cup:'∪', cap:'∩',
  land:'∧', lor:'∨', neg:'¬', to:'→', rightarrow:'→', leftarrow:'←', leftrightarrow:'↔',
  Rightarrow:'⇒', Leftarrow:'⇐', Leftrightarrow:'⇔', implies:'⇒', iff:'⇔', mapsto:'↦', perp:'⊥',
  langle:'⟨', rangle:'⟩', lbrace:'{', rbrace:'}', lvert:'|', rvert:'|', vert:'|', mid:'|',
  lVert:'‖', rVert:'‖', Vert:'‖', '|':'‖', lfloor:'⌊', rfloor:'⌋', lceil:'⌈', rceil:'⌉',
  ldots:'…', dots:'…', cdots:'⋯', vdots:'⋮', ddots:'⋱', quad:'  ', qquad:'    ', ',':' ', ';':' ',
  ':':' ', '!':'', left:'', right:'', big:'', Big:'', bigg:'', Bigg:'', bigl:'', bigr:'', limits:'',
  displaystyle:'', textstyle:'', mathop:'', nonumber:'', degree:'°', prime:'′', ell:'ℓ', top:'⊤',
  Re:'ℜ', Im:'ℑ', backslash:'\\', space:' ', therefore:'∴',
  angle:'∠', measuredangle:'∡', triangle:'△', star:'⋆',
  longrightarrow:'⟶', longleftarrow:'⟵', longleftrightarrow:'⟷', Longrightarrow:'⟹',
  mapstochar:'↦', gets:'←', uparrow:'↑', downarrow:'↓', rightleftharpoons:'⇌',
  leqslant:'≤', geqslant:'≥', nleq:'≰', ngeq:'≱', nsubseteq:'⊈', nsupseteq:'⊉',
  supset:'⊃', supseteq:'⊇', setminus:'∖', varnothing:'∅', complement:'∁',
  wedge:'∧', vee:'∨', lnot:'¬', xor:'⊕', parallel:'∥',
  odot:'⊙', oslash:'⊘', bigcup:'⋃', bigcap:'⋂', iiint:'∭', iiiint:'⨌', oiint:'∯',
  colon:':', cdotp:'·', dotsc:'…', dotsb:'⋯', hbar:'ℏ', imath:'ı', jmath:'ȷ',
  varrho:'ϱ', varpi:'ϖ', varsigma:'ς', digamma:'ϝ', varkappa:'ϰ',
  enspace:' ', negthinspace:'', nolimits:'', scriptstyle:'', scriptscriptstyle:'',
  thinspace:' ', medspace:' ', thickspace:' ', biggl:'', biggr:'', Bigl:'', Bigr:'', Biggl:'', Biggr:''
};
const blackboard: Record<string,string> = { E:'𝔼', R:'ℝ', N:'ℕ', Z:'ℤ', Q:'ℚ', C:'ℂ', P:'ℙ', H:'ℍ' };
const script: Record<string,string> = { L:'ℒ', H:'ℋ', F:'ℱ', D:'𝒟', G:'𝒢', N:'𝒩', X:'𝒳', P:'𝒫', O:'𝒪' };
const boundaries: Record<string,string> = {
  matrix:'', pmatrix:'()', bmatrix:'[]', Bmatrix:'{}', vmatrix:'||', Vmatrix:'‖‖', cases:'{', array:''
};
const accents: Record<string,string> = { hat:'ˆ', vec:'→', tilde:'˜', dot:'˙', ddot:'¨', check:'ˇ', breve:'˘' };
const combining: Record<string,string> = {
  hat:'\u0302', vec:'\u20d7', tilde:'\u0303', dot:'\u0307', ddot:'\u0308', check:'\u030c', breve:'\u0306',
  bar:'\u0305', overline:'\u0305'
};
const opposite: Record<string,string> = {
  '=':'≠', '<':'≮', '>':'≯', '∈':'∉', '≤':'≰', '≥':'≱', '⊆':'⊈', '⊇':'⊉', '≈':'≉', '≡':'≢', '∣':'∤', '|':'∤'
};

interface Atom {
  kind: string;
  value: string;
  parts: Atom[];
}

function atom(kind: string, value: string = '', parts: Atom[] = []): Atom {
  return { kind, value, parts };
}

function group(parts: Atom[]): Atom {
  return parts.length === 1 ? parts[0] : atom('row', '', parts);
}

function lookup(map: Record<string,string>, name: string): string {
  return Object.prototype.hasOwnProperty.call(map, name) ? map[name] : name;
}

class Parser {
  tokens: string[];
  pos = 0;
  constructor(source: string) {
    this.tokens = source.match(/\\(?:begin|end)\{[a-zA-Z*]+\}|\\[a-zA-Z]+|\\.|[^\s]/gu) || [];
  }

  // Read column and row separators inside the environment that owns them.
  grid(name: string, depth: number): Atom {
    if (!Object.prototype.hasOwnProperty.call(boundaries,name)) throw new Error('environment');
    if (name === 'array') {
      if (this.tokens[this.pos] !== '{' || !/^[clr]+$/.test(linear(this.take(depth+1)))) throw new Error('array');
    }
    const end = '\\end{'+name+'}';
    const rows: Atom[] = [];
    let cells: Atom[] = [];
    while (this.pos < this.tokens.length) {
      if (this.tokens[this.pos] === end && !cells.length && rows.length) {
        this.pos++;
        return atom('grid',name,rows);
      }
      cells.push(this.row(depth+1,'cell'));
      const sep = this.tokens[this.pos++];
      if (sep === '&') continue;
      if (sep !== end && sep !== '\\\\') throw new Error('environment');
      rows.push(atom('cells','',cells));
      cells = [];
      if (sep === end) return atom('grid',name,rows);
    }
    throw new Error('environment');
  }

  take(depth: number): Atom {
    if (depth > 32) throw new Error('depth');
    const t = this.tokens[this.pos++];
    if (!t || t === '}' || t === '\\\\' || t === '&' || t.startsWith('\\end{')) throw new Error('argument');
    if (t === '{') return this.row(depth + 1,'}');
    if (t.startsWith('\\begin{')) return this.grid(t.slice(7,-1),depth);
    if (!t.startsWith('\\')) return atom('text', t === '~' ? ' ' : t);
    const cmd = t.slice(1).replace(/^wide(hat|tilde)$/,'$1');
    if (cmd === 'not') {
      const op = linear(this.take(depth+1));
      if (!Object.prototype.hasOwnProperty.call(opposite,op)) throw new Error('relation');
      return atom('text',opposite[op]);
    }
    if (['frac','tfrac','dfrac'].includes(cmd)) {
      return atom('frac', cmd, [this.take(depth+1), this.take(depth+1)]);
    }
    if (cmd === 'binom') {
      return group([atom('text','C('), this.take(depth+1), atom('text',', '), this.take(depth+1), atom('text',')')]);
    }
    if (cmd === 'sqrt' && this.tokens[this.pos] === '[') {
      this.pos++;
      const index = this.row(depth+1,']');
      if (!linear(index)) throw new Error('index');
      return atom('sqrt','',[this.take(depth+1),index]);
    }
    if (cmd === 'overset' || cmd === 'underset' || cmd === 'stackrel') {
      const note = this.take(depth+1);
      return atom(cmd === 'underset' ? 'below' : 'above','',[this.take(depth+1),note]);
    }
    if (cmd === 'sqrt' || cmd === 'boxed' || Object.prototype.hasOwnProperty.call(combining,cmd)) {
      return atom(cmd, '', [this.take(depth+1)]);
    }
    if (['mathrm','mathbf','mathcal','mathbb','mathsf','mathit','text','textbf','operatorname','boldsymbol','mathnormal'].includes(cmd)) {
      const arg = this.take(depth+1);
      if (cmd === 'mathbb' || cmd === 'mathcal') {
        return atom('text', lookup(cmd === 'mathbb' ? blackboard : script, linear(arg)));
      }
      return arg;
    }
    if (/^(sin|cos|tan|cot|sec|csc|sinc|arcsin|arccos|arctan|sinh|cosh|tanh|coth|lg|ln|log|exp|max|min|lim|sup|inf|det|arg|dim|rank|softmax|mod|gcd|Pr|argmin|argmax|ker|limsup|liminf|sign|sgn|erf|diag|tr|var|cov)$/.test(cmd)) {
      const scripted = this.tokens[this.pos] === '_' || this.tokens[this.pos] === '^';
      const afterNumber = /^[0-9]$/.test(this.tokens[this.pos-2] || '');
      return atom('text', (afterNumber ? ' ' : '') + cmd + (scripted ? '' : ' '));
    }
    // Preserve unrecognized notation locally. A single macro must not disable
    // the surrounding fractions, Greek letters and superscripts.
    if (/^[A-Za-z]+$/.test(cmd) && !Object.prototype.hasOwnProperty.call(symbols,cmd)) {
      const parts = [atom('text', t)];
      while (this.tokens[this.pos] === '{') {
        parts.push(atom('text','{'), this.take(depth+1), atom('text','}'));
      }
      return group(parts);
    }
    return atom('text', lookup(symbols, cmd));
  }

  row(depth: number = 0, until: string = ''): Atom {
    if (depth > 32) throw new Error('depth');
    const parts: Atom[] = [];
    while (this.pos < this.tokens.length) {
      const t = this.tokens[this.pos];
      if (t === until) {
        this.pos++;
        return group(parts);
      }
      if (t === '\\\\' || (until === 'cell' && (t === '&' || t.startsWith('\\end{')))) break;
      if (t === '&' && !until) {
        this.pos++;
        if (!['=','+','-'].includes(this.tokens[this.pos])) parts.push(atom('text','  '));
        continue;
      }
      if (t === '^' || t === '_') {
        this.pos++;
        const last = parts.pop() || atom('text');
        const base = last.kind === 'scripts' ? last : atom('scripts','',[last, atom('text'), atom('text')]);
        const at = t === '^' ? 1 : 2;
        if (base.parts[at].kind !== 'text' || base.parts[at].value) throw new Error('script');
        base.parts[at] = this.take(depth+1);
        parts.push(base);
        continue;
      }
      const next = this.take(depth);
      if (next.kind === 'text' && !next.value) continue;
      parts.push(next);
    }
    if (until === '}' || until === ']') throw new Error('group');
    return group(parts);
  }
}

function scriptText(s: string, top: boolean): string {
  if (!s) return '';
  const ascii = top ? '0123456789+-=()in' : '0123456789+-=()aehijklmnoprstuvx';
  const uni = top ? '⁰¹²³⁴⁵⁶⁷⁸⁹⁺⁻⁼⁽⁾ⁱⁿ' : '₀₁₂₃₄₅₆₇₈₉₊₋₌₍₎ₐₑₕᵢⱼₖₗₘₙₒₚᵣₛₜᵤᵥₓ';
  let out = '';
  for (const c of s) {
    const at = ascii.indexOf(c);
    if (at < 0) return top ? '^(' + s + ')' : '₍' + s + '₎';
    out += uni[at];
  }
  return out;
}

function linear(node: Atom): string {
  if (node.kind === 'text') return node.value;
  const a = node.parts.map(linear);
  if (node.kind === 'grid') {
    const pair = boundaries[node.value];
    return pair.charAt(0) + a.join(';  ') + pair.charAt(1);
  }
  if (node.kind === 'cells') return a.join(',  ');
  if (node.kind === 'frac') return (a[0].length > 1 ? '('+a[0]+')' : a[0]) + '/' +
    (a[1].length > 1 ? '('+a[1]+')' : a[1]);
  if (node.kind === 'sqrt') {
    const root = !a[1] || a[1] === '2' ? '√' : a[1] === '3' ? '∛' : a[1] === '4' ? '∜' : '√['+a[1]+']';
    return root + '(' + a[0] + ')';
  }
  if (node.kind === 'scripts') return scriptBase(node.parts[0],a[0]) + scriptText(a[2],false) + scriptText(a[1],true);
  if (node.kind === 'above' || node.kind === 'below') return a[0] + (node.kind === 'above' ? '⁽' : '₍') +
    a[1] + (node.kind === 'above' ? '⁾' : '₎');
  if (Object.prototype.hasOwnProperty.call(combining,node.kind)) {
    return a[0].length === 1 ? a[0]+combining[node.kind] : node.kind+'('+a[0]+')';
  }
  return a.join('');
}

function scriptBase(base: Atom, text: string): string {
  return base.kind === 'frac' || base.kind === 'scripts' ? '('+text+')' : text;
}

function expressions(source: string): Atom[] {
  if (source.length > 5000) throw new Error('length');
  const cleaned = source
    .replace(/\\(?:begin|end)\{(?:align\*?|aligned|equation\*?|split|gathered|gather\*?|multline\*?)\}/g, '')
    .replace(/\\(?:text|operatorname|mathrm)\{([^{}]*)\}/g, (_, t) => '{'+t.replace(/ /g,'~')+'}')
    .replace(/\\(?:left|right)\./g,'').replace(/\\\\\[-?[\d.]+(?:pt|em|ex|mm|cm|px)\]/g,'\\\\');
  const parser = new Parser(cleaned);
  const rows: Atom[] = [];
  while (parser.pos < parser.tokens.length) {
    rows.push(parser.row());
    if (parser.tokens[parser.pos] === '\\\\') parser.pos++;
  }
  return rows;
}

export function mathText(source: string): string {
  try {
    return expressions(source).map(linear).join('\n');
  } catch {
    return source;
  }
}

export interface MathPart {
  text: string;
  offset: number;
}

// Keep scripts such as L_GAN as real raised/lowered spans, including non-Unicode subscripts.
function flatten(n: Atom, parts: MathPart[]): void {
  if (n.kind === 'row') {
    for (const child of n.parts) flatten(child, parts);
  } else if (n.kind === 'scripts') {
    const base = n.parts[0];
    if (base.kind === 'frac' || base.kind === 'scripts') parts.push({text:scriptBase(base,linear(base)),offset:0});
    else flatten(base,parts);
    const sub = linear(n.parts[2]), sup = linear(n.parts[1]);
    if (sub) parts.push({text: sub, offset: -3});
    if (sup) parts.push({text: sup, offset: 6});
  } else {
    const prev = parts[parts.length-1];
    if (prev && prev.offset === 0) prev.text += linear(n);
    else parts.push({text: linear(n), offset: 0});
  }
}

export function inlineMath(source: string): MathPart[] {
  try {
    const rows = expressions(source);
    const parts: MathPart[] = [];
    if (rows.length === 1) flatten(rows[0], parts);
    if (parts.length) return parts;
  } catch {
    return [{text: source, offset: 0}];
  }
  return [{text: mathText(source), offset: 0}];
}

export interface Mark {
  text: string;
  x: number;
  y: number;
  size: number;
  width: number;
  stretch?: number;
}
export interface Formula {
  width: number;
  height: number;
  marks: Mark[];
}
interface Box {
  width: number;
  up: number;
  down: number;
  marks: Mark[];
}
type Measure = (s: string, size: number) => number;

function put(into: Mark[], from: Box, x: number, y: number): void {
  for (const m of from.marks) {
    into.push({ ...m, x: m.x+x, y: m.y+y });
  }
}
function rule(x: number, y: number, width: number, thickness: number = 1): Mark {
  return {x, y, width, size: thickness, text:''};
}

function layoutGrid(n: Atom, size: number, measure: Measure): Box {
  const marks: Mark[] = [];
  const widths: number[] = [];
  const rows = n.parts.map(row => row.parts.map((cell,j) => {
    const b = layout(cell,size,measure);
    widths[j] = Math.max(widths[j] || 0,b.width);
    return b;
  }));
  const gap = size * 0.9;
  const pair = boundaries[n.value];
  const left = pair ? size : 0;
  const right = left + widths.reduce((a,b)=>a+b,0) + gap * (widths.length-1);
  const width = right + (pair.length === 2 ? size : 0);
  let height = 0;
  for (const row of rows) {
    const ascent = row.reduce((v,b)=>Math.max(v,b.up),size*0.82);
    const descent = row.reduce((v,b)=>Math.max(v,b.down),size*0.25);
    let x = left;
    for (let j=0; j<row.length; j++) {
      const cell = row[j];
      put(marks,cell,x+(n.value === 'cases' ? 0 : (widths[j]-cell.width)/2),height+ascent);
      x += widths[j]+gap;
    }
    height += ascent + descent + size*0.38;
  }
  height -= size*0.38;
  const up = height/2+size*0.25;
  for (const m of marks) m.y -= up;
  for (let j=0; j<pair.length; j++) {
    const ch = pair[j];
    const center = j === 0 ? left/2 : right+size/2;
    const w = measure(ch,size);
    marks.push({text:ch, x:center-w/2, y:-up+height/2+size*0.335,
      width:w,size,stretch:Math.max(1,height/size)});
  }
  return {marks,width,up:up+3,down:height-up+3};
}

function layout(n: Atom, size: number, measure: Measure): Box {
  const marks: Mark[] = [];
  if (n.kind === 'grid') return layoutGrid(n,size,measure);
  if (n.kind === 'text') {
    const gap = /^[=+−<>±≈≤≥×→]$/.test(n.value) ? size*0.17 : 0;
    const width = n.value ? measure(n.value, size) + gap*2 : 0;
    if (width && n.value.trim()) marks.push({text:n.value,x:gap,y:0,size,width});
    return {width, up: size*0.82, down:size*0.25, marks};
  }
  if (n.kind === 'frac') {
    const a = layout(n.parts[0],Math.max(11,size*0.86),measure);
    const b = layout(n.parts[1],Math.max(11,size*0.86),measure);
    const width = Math.max(a.width,b.width)+10;
    const mid = -size*0.28;
    put(marks,a,(width-a.width)/2,mid-3-a.down);
    put(marks,b,(width-b.width)/2,mid+4+b.up);
    marks.push(rule(1,mid,width-2));
    return {width, up:a.up+a.down+3-mid,down:b.up+b.down+4+mid,marks};
  }
  if (n.kind === 'row') {
    let width=0, up=0, down=0;
    for (let i=0; i<n.parts.length; i++) {
      let part = n.parts[i];
      // Measure adjacent letters together for proper kerning and fewer native views.
      if (part.kind === 'text' && /^[a-zA-Z0-9]+$/.test(part.value)) {
        let word = part.value;
        while (i+1 < n.parts.length && n.parts[i+1].kind === 'text' && /^[a-zA-Z0-9]+$/.test(n.parts[i+1].value)) {
          word += n.parts[++i].value;
        }
        part = atom('text',word);
      }
      const b=layout(part,size,measure);
      put(marks,b,width,0);
      width+=b.width;
      up=Math.max(up,b.up);
      down=Math.max(down,b.down);
    }
    return {width,up,down,marks};
  }
  const base=layout(n.parts[0],size,measure);
  if (n.kind === 'above' || n.kind === 'below') {
    const note = layout(n.parts[1], Math.max(10,size*0.72),measure);
    const width = Math.max(base.width,note.width);
    const above = n.kind === 'above';
    const extra = note.up+note.down+3;
    put(marks,base,(width-base.width)/2,0);
    put(marks,note,(width-note.width)/2,above ? -base.up-3-note.down : base.down+3+note.up);
    return {marks,width,up:base.up+(above?extra:0),down:base.down+(above?0:extra)};
  }
  if (n.kind === 'scripts') {
    put(marks,base,0,0);
    const sup=layout(n.parts[1],Math.max(10,size*0.68),measure);
    const sub=layout(n.parts[2],Math.max(10,size*0.68),measure);
    const raise = Math.max(size*0.46,sup.down+size*0.2);
    const fall = Math.max(size*0.3,sub.up-size*0.13);
    put(marks,sup,base.width+1,-raise);
    put(marks,sub,base.width+1,fall);
    return {width:base.width+Math.max(sup.width,sub.width)+2,up:Math.max(base.up,sup.width?sup.up+raise:0),
      down:Math.max(base.down,sub.width?sub.down+fall:0),marks};
  }
  if (n.kind === 'boxed') {
    const width=base.width+14, up=base.up+5, down=base.down+5;
    put(marks,base,7,0);
    marks.push(rule(1,-up,width-2),rule(1,down,width-2),rule(1,-up,1,up+down),rule(width-2,-up,1,up+down));
    return {width,up,down:down+1,marks};
  }
  if (n.kind === 'sqrt') {
    const symbol=layout(atom('text','√'),size*1.12,measure);
    const idx = n.parts[1] ? layout(n.parts[1], Math.max(9,size*0.58),measure) : undefined;
    const inset = idx ? Math.max(0,idx.width-symbol.width*0.25) : 0;
    const shift = inset+symbol.width;
    const raise = Math.max(base.up*0.72,size*0.5);
    if (idx) put(marks,idx,0,-raise-idx.down);
    put(marks,symbol,inset,0);
    put(marks,base,shift,0);
    marks.push(rule(shift-1,-base.up-1,base.width+2));
    return {width:base.width+shift+2,up:Math.max(symbol.up,base.up+4,idx ? raise+idx.up+idx.down : 0),
      down:Math.max(symbol.down,base.down+2),marks};
  }
  if (Object.prototype.hasOwnProperty.call(accents,n.kind)) {
    const accent=layout(atom('text',accents[n.kind]),size*0.72,measure);
    const width=Math.max(base.width,accent.width);
    put(marks,base,(width-base.width)/2,0);
    put(marks,accent,(width-accent.width)/2,-base.up+2);
    return {width,up:base.up+size*0.65,down:base.down,marks};
  }
  put(marks,base,0,0);
  marks.push(rule(0,-base.up-2,base.width));
  return {width:base.width,up:base.up+size*0.65,down:base.down,marks};
}

export function typeset(source:string, measure:Measure): Formula {
  const marks: Mark[]=[];
  let width=0, height=6;
  for (const row of expressions(source)) {
    const box=layout(row,18,measure);
    if (box.width > 3900 || height+box.up+box.down > 1200) throw new Error('oversize');
    put(marks,box,6,height+box.up);
    width=Math.max(width,box.width);
    height+=box.up+box.down+9;
  }
  return {width:Math.ceil(width+12),height:Math.ceil(height),marks};
}
