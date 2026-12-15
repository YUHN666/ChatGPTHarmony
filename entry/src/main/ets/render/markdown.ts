/** Presentation only. Never change the message stored or sent to the model. */
export interface Run {
  text: string;
  style: string;
  strong: boolean;
}

export class Block {
  kind: string;
  body: string;
  label: string;
  level: number;
  key = '';
  runs: Run[] = [];
  rows: Run[][][] = [];
  widths: number[] = [];
  align: string[] = [];

  constructor(kind: string, body: string, label: string = '', level: number = 0) {
    this.kind = kind;
    this.body = body;
    this.label = label;
    this.level = level;
    if (kind !== 'code' && kind !== 'math' && kind !== 'table') this.runs = inline(body);
  }
}

export function inline(source: string, strong: boolean = false): Run[] {
  const result: Run[] = [];
  const pattern = /``([^`]+)``|`([^`\n]+)`|\\\((.+?)\\\)|\\\[(.+?)\\\]|\$\$([^$\n]+)\$\$|\$(?!\s|\d+(?:[.,]\d+)?(?:\s+(?![\s+\-*\/=<>^\\×÷±≤≥])|[，。；、]|$))([^$\n`]+?)\$(?!\d)|\\([*_$`|~\\])|\*\*([^*\n]+?)\*\*|__([^_\n]+?)__|~~([^~\n]+)~~|\*([^*\n]+)\*|!?\[([^\]\n]+)\]\((https?:\/\/[^\s)]+)\)|<br\s*\/?>/gi;
  let start = 0;
  let m = pattern.exec(source);
  while (m) {
    if (m.index > start) result.push({ text: source.slice(start, m.index), style: '', strong });
    if (m[1] || m[2]) result.push({ text: m[1] || m[2], style: 'code', strong });
    else if (m[3] || m[4] || m[5] || m[6]) {
      result.push({ text: m[3] || m[4] || m[5] || m[6], style: 'math', strong });
    } else if (m[7]) result.push({ text: m[7], style: '', strong });
    else if (m[8] || m[9]) {
      if (strong) result.push({text: m[8] || m[9], style:'', strong});
      else result.push(...inline(m[8] || m[9], true));
    } else if (m[10]) result.push({ text: m[10], style: 'strike', strong });
    else if (m[11]) result.push({ text: m[11], style: 'em', strong });
    else if (m[12]) {
      if (m[12] !== m[13]) result.push({text: m[12]+' ', style:'', strong});
      result.push({text: m[13], style:'link', strong});
    } else result.push({ text: '\n', style: '', strong });
    start = pattern.lastIndex;
    m = pattern.exec(source);
  }
  if (start < source.length) result.push({ text: source.slice(start), style: '', strong });
  return result;
}

function cells(line: string): string[] {
  const parts: string[] = [];
  let s = '';
  const src = line.trim();
  const pattern = /`[^`]*`|\\\(.+?\\\)|\\\[.+?\\\]|\$\$[^$]+\$\$|\$[^$]+\$|\\\||\|/g;
  let start = 0;
  let m = pattern.exec(src);
  while (m) {
    s += src.slice(start,m.index);
    if (m[0] === '|') {
      if (m.index > 0) parts.push(s.trim());
      s = '';
    } else s += m[0];
    start = pattern.lastIndex;
    m = pattern.exec(src);
  }
  if (start < src.length || s) parts.push((s+src.slice(start)).trim());
  return parts;
}

function readTable(lines: string[], at: number): Block | undefined {
  if (!lines[at].includes('|') || !/^[ |:\t-]+$/.test(lines[at+1] || '') || !lines[at+1].includes('|')) return;
  const header = cells(lines[at]);
  const separators = cells(lines[at+1]);
  if (!header.length || header.length !== separators.length || !separators.every(s=>/^:?-+:?$/.test(s))) return;
  const table = new Block('table','');
  table.align = separators.map(s => s.endsWith(':') ? s.startsWith(':') ? 'center' : 'right' : 'left');
  table.widths = header.map(() => 88);
  let i = at;
  while (i < lines.length && lines[i].includes('|')) {
    if (i === at+1) { i++; continue; }
    const row = i === at ? header : cells(lines[i]);
    if (row.length !== header.length) break;
    const runs = row.map(v => inline(v));
    runs.forEach((cell,j) => {
      const text = cell.map(r => r.text).join('');
      const width = text.replace(/[^\x00-\x7f]/g,'xx').length * 8 + 26;
      table.widths[j] = Math.max(table.widths[j], Math.min(width,header.length < 3 ? 226 : 179));
    });
    table.rows.push(runs);
    i++;
  }
  table.body = lines.slice(at,i).join('\n');
  return table;
}

const fence = /^\s*(`{3,}|~{3,})(.*)$/;
const heading = /^(#{1,6})\s+(.+)/;
const item = /^(\s*)([-*+]|\d{1,5}[.)])\s+(.+)$/;
const divider = /^(?:-{3,}|_{3,}|\*{3,})$/;

function displayEnd(line: string): string {
  if (line.startsWith('\\[')) return '\\]';
  if (line.startsWith('$$')) return '$$';
  const env = /^\\begin\{(aligned|align\*?|equation\*?|gather\*?|split|gathered|multline\*?|cases|array|[bBpvV]?matrix)\}/.exec(line);
  return env ? '\\end{'+env[1]+'}' : '';
}

function identify(block: Block, index: number): string {
  let hash = 0;
  const text = block.label + block.body;
  for (let i=0; i<text.length; i++) hash = (hash * 31 + text.charCodeAt(i)) | 0;
  return index + ':' + block.kind + ':' + block.level + ':' + hash;
}

export function parseReply(source: string): Block[] {
  const lines = source.replace(/\r\n?/g,'\n').split('\n');
  const blocks: Block[] = [];
  let i=0;
  let paragraph: string[] = [];
  const flush = (): void => {
    if (paragraph.length) blocks.push(new Block('paragraph',paragraph.join('\n')));
    paragraph = [];
  };
  while (i < lines.length) {
    const raw = lines[i];
    const line = raw.trim();
    const code = fence.exec(raw);
    const title = heading.exec(line);
    const list = item.exec(raw);
    const end = displayEnd(line);
    const table = readTable(lines,i);
    if (line && !code && !title && !list && !end && !table && !divider.test(line) && !line.startsWith('>')) {
      paragraph.push(line);
      i++;
      continue;
    }
    flush();
    i++;
    if (!line) continue;
    if (code) {
      const start = i;
      while (i<lines.length) {
        const close = lines[i].trim();
        if (close.startsWith(code[1]) && close.split(code[1][0]).join('') === '') break;
        i++;
      }
      const label = code[2].trim().split(/\s+/)[0].slice(0,32);
      blocks.push(new Block('code',lines.slice(start,i).join('\n'),label || '代码'));
      i++;
    } else if (end) {
      const env = end.startsWith('\\end');
      let part = env ? line : line.slice(2);
      const math: string[] = [];
      while (!part.includes(end) && i<lines.length) {
        // Do not swallow subsequent Markdown when a display delimiter is missing.
        const next = lines[i].trim();
        if (fence.test(next) || heading.test(next) || (!env && next.startsWith('\\['))) break;
        if (!next && i+1 < lines.length && !lines[i+1].trim().startsWith(end)) break;
        math.push(part);
        part = lines[i++].trim();
      }
      const at = part.indexOf(end);
      math.push(at < 0 ? part : part.slice(0,at+(env ? end.length : 0)));
      const expression = math.join('\n').trim();
      if (expression) blocks.push(new Block(at < 0 ? 'pending' : 'math',expression));
      if (at >= 0 && part.slice(at+end.length).trim()) lines[--i] = part.slice(at+end.length).trim();
    } else if (table) {
      blocks.push(table);
      i += table.rows.length;
    } else if (title) blocks.push(new Block('title',title[2].replace(/\s+#+$/,''),'',title[1].length));
    else if (divider.test(line)) blocks.push(new Block('divider',''));
    else if (list) blocks.push(new Block('item',list[3],list[2].length === 1 ? '•' : list[2],Math.min(list[1].length,6)));
    else if (line.startsWith('>')) {
      const body = [line.replace(/^>\s?/,'')];
      while (i<lines.length && /^\s*>/.test(lines[i])) body.push(lines[i++].replace(/^\s*>\s?/,''));
      blocks.push(new Block('quote',body.join('\n')));
    }
  }
  flush();
  blocks.forEach((block,index) => {block.key = identify(block,index);});
  return blocks;
}
