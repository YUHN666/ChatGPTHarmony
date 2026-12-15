export const ISSUER: string = 'https://auth.openai.com';
export const RESOURCE: string = 'https://api.openai.com/v1';
export const REGISTER: string = 'dynamic_agent_client';
export const PLAN: string = 'chatgpt.tokens.use.direct';
export const USAGE: string = 'https://chatgpt.com/settings/usage';

export interface Attempt {
  client: string;
  state: string;
  nonce: string;
  verifier: string;
  redirect: string;
}

export interface Grant {
  client: string;
  code: string;
}

export interface Identity {
  sub: string;
  email?: string;
  iss: string;
  aud: string | string[];
  azp?: string;
  nonce: string;
  exp: number;
  iat: number;
}

export interface Session {
  client: string;
  subject: string;
  email: string;
  access: string;
  refresh: string;
  expires: number;
  scopes: string;
}

export interface Tokens {
  access_token: string;
  refresh_token?: string;
  id_token?: string;
  token_type: string;
  expires_in: number;
  scope?: string;
}

export function form(values: Record<string, string>): string {
  return Object.keys(values).map((key: string) => key + '=' + encodeURIComponent(values[key])).join('&');
}

export function authorize(a: Attempt, host: string, challenge: string, consent: boolean): string {
  const values: Record<string, string> = {
    client_id: a.client || REGISTER, ext_agent_host_id: host,
    response_type: 'code', redirect_uri: a.redirect, resource: RESOURCE,
    scope: 'openid profile email offline_access resource.invoke ' + PLAN,
    state: a.state, nonce: a.nonce, code_challenge_method: 'S256', code_challenge: challenge
  };
  if (!a.client) {
    values['agent_name_hint'] = '轻聊原生版';
  } else if (consent) {
    values['prompt'] = 'consent';
  }
  return ISSUER + '/api/accounts/authorize?' + form(values);
}

// Malformed and unsolicited requests must never consume the pending attempt.
export function callback(request: string, a: Attempt): Grant | null {
  const lines = request.split('\r\n');
  const req = /^GET \/auth\/callback\?([^ #]+) HTTP\/1\.[01]$/.exec(lines[0]);
  const hosts = lines.filter((s: string) => /^host:/i.test(s));
  if (!req || hosts.length !== 1 || 'http://' + hosts[0].slice(5).trim() + '/auth/callback' !== a.redirect) {
    return null;
  }
  const query = new Map<string, string>();
  try {
    for (const pair of req[1].split('&')) {
      const i = pair.indexOf('=');
      if (i < 1) return null;
      const name = decodeURIComponent(pair.slice(0, i));
      if (query.has(name)) return null;
      query.set(name, decodeURIComponent(pair.slice(i + 1).replace(/\+/g, ' ')));
    }
  } catch {
    return null;
  }
  if (!a.state || query.get('state') !== a.state) return null;
  if (query.has('error')) throw new Error('denied');
  const client = query.get('client_id') || a.client;
  const code = query.get('code');
  if (!code || !client || client === REGISTER || (a.client && client !== a.client)) throw new Error('registration');
  return { client: client, code: code };
}

export function verifyClaims(c: Identity, a: Attempt, client: string, prior: string, now: number): void {
  const aud: string[] = typeof c.aud === 'string' ? [c.aud] : c.aud;
  if (c.iss !== ISSUER || !Array.isArray(aud) || !aud.includes(client) ||
    ((aud.length > 1 || c.azp !== undefined) && c.azp !== client) ||
    typeof c.sub !== 'string' || !c.sub || (prior && prior !== c.sub) ||
    !a.nonce || c.nonce !== a.nonce || !Number.isFinite(c.exp) || c.exp <= now ||
    !Number.isFinite(c.iat) || c.iat > now + 90) {
    throw new Error('identity');
  }
}

export function withTokens(s: Session, t: Tokens, now: number): Session {
  if (!t.access_token || t.token_type?.toLowerCase() !== 'bearer' ||
    !Number.isFinite(t.expires_in) || t.expires_in <= 0) throw new Error('token');
  return {
    client: s.client, subject: s.subject, email: s.email, access: t.access_token,
    refresh: t.refresh_token || s.refresh, expires: now + t.expires_in * 1000,
    scopes: t.scope === undefined ? s.scopes : t.scope
  };
}

export function hasPlan(s: Session): boolean {
  const list = s.scopes.split(/\s+/);
  return list.includes(PLAN) && list.includes('resource.invoke');
}

interface EffortOption {
  effort: string;
}
type Level = EffortOption | string;
export interface Model {
  display_name: string;
  slug: string;
  visibility: string;
  supported_reasoning_levels?: Level[];
  supported_reasoning_efforts?: Level[];
  supportedReasoningEfforts?: Level[];
  default_reasoning_level?: string;
  default_reasoning_effort?: string;
  defaultReasoningEffort?: string;
  input_modalities?: string[];
  inputModalities?: string[];
  context_window?: number;
  max_context_window?: number;
  contextWindow?: number;
  maxContextWindow?: number;
  supports_reasoning_summaries?: boolean;
  supportsReasoningSummaries?: boolean;
}

export function canSummarize(model: Model, effort: string): boolean {
  return effort !== 'none' && (model.supports_reasoning_summaries ?? model.supportsReasoningSummaries ?? true);
}

export function elapsedLabel(ms: number): string {
  const seconds = Math.max(0, Math.floor(ms / 1000));
  if (seconds === 0) return '不足 1 秒';
  return seconds < 60 ? seconds + ' 秒' : Math.floor(seconds/60) + ' 分 ' + seconds%60 + ' 秒';
}

const EFFORT_NAMES: Record<string, string> = {
  'none': '无', 'minimal': '极低', 'low': '低', 'medium': '中', 'high': '高', 'xhigh': '超高', 'max': '最高'
};

export function effortTitle(value: string): string {
  if (!value) return '默认';
  return Object.keys(EFFORT_NAMES).includes(value) ? EFFORT_NAMES[value] : value;
}

export function levels(model?: Model): string[] {
  if (!model) return [];
  const options = model.supported_reasoning_levels ?? model.supported_reasoning_efforts ??
    model.supportedReasoningEfforts ?? [];
  const result: string[] = [];
  if (!Array.isArray(options)) return result;
  for (const option of options) {
    const level = typeof option === 'string' ? option : option?.effort;
    if (typeof level === 'string' && /^[a-z][a-z0-9_-]{0,20}$/.test(level) && !result.includes(level)) {
      result.push(level);
    }
  }
  return result;
}

export function effortKey(client: string, slug: string): string {
  return 'effort:' + encodeURIComponent(client) + ':' + encodeURIComponent(slug);
}

export function restoreEffort(model: Model, saved: string): string {
  return levels(model).includes(saved) ? saved : '';
}

export function defaultTitle(model: Model): string {
  const name = model.default_reasoning_level || model.default_reasoning_effort || model.defaultReasoningEffort || '';
  return name ? '默认（' + effortTitle(name) + '）' : '默认';
}

export function allowsImage(model: Model): boolean {
  const types = model.input_modalities ?? model.inputModalities;
  return !types?.length || types.includes('image');
}
export interface Catalog {
  models: Model[];
}
export function catalog(body: string): Model[] {
  const data = JSON.parse(body) as Catalog;
  const models = (data.models || []).filter((model: Model) => model.visibility === 'list' && !!model.slug);
  if (!models.length) throw new Error('models');
  return models;
}

export interface TokenUsage {
  input_tokens: number;
  output_tokens: number;
  total_tokens: number;
}
export interface Message {
  role: string;
  content: string;
  filenames?: string[];
  usage?: TokenUsage;
  modelName?: string;
  effort?: string;
  summary?: string;
  firstTextMs?: number;
}
export interface Thread {
  id: string;
  title: string;
  messages: Message[];
}
export interface Attachment {
  id: string;
  name: string;
  mime: string;
  bytes: number;
  data: string;
}
export const MAX_FILES: number = 4;
export const MAX_BYTES: number = 12 * 1024 * 1024;
export function checkAttachments(files: Attachment[], model?: Model): void {
  if (files.length > MAX_FILES) throw new Error('count');
  let total = 0;
  for (const file of files) {
    if (!file.bytes || !file.data) throw new Error('file');
    total += file.bytes;
    if (total > MAX_BYTES) throw new Error('size');
    if (model && file.mime.startsWith('image/') && !allowsImage(model)) throw new Error('vision');
  }
}

interface Part {
  type: string;
  text?: string;
  image_url?: string;
  filename?: string;
  file_data?: string;
}
interface Input {
  role: string;
  content: string | Part[];
}
interface Reasoning {
  effort?: string;
  summary?: string;
}
interface Payload {
  model: string;
  input: Input[];
  reasoning?: Reasoning;
  stream: boolean;
  store: boolean;
}

export const TEXT_LIMIT: number = 48000;
export const TURN_LIMIT: number = 20;
export const FILE_PROMPT: string = '请分析这些附件。';

// end excludes the current prompt. Never cut the middle of a user/assistant pair.
function historyStart(messages: Message[], end: number, draftLength: number): number {
  let start = end;
  let length = draftLength;
  while (start >= 2 && end - start < 2 * TURN_LIMIT) {
    length += messages[start - 2].content.length + messages[start - 1].content.length;
    if (length > TEXT_LIMIT) break;
    start -= 2;
  }
  return start;
}

export interface ContextInfo {
  tokens: number;
  window: number;
  characters: number;
  pairs: number;
  omitted: number;
  files: number;
  liveOutput: number;
  usage?: TokenUsage;
}

// Local approximation only: no uploads or extra API requests while typing.
export function estimate(text: string): number {
  let units = 0;
  for (let i = 0; i < text.length; i++) {
    const c = text.charCodeAt(i);
    if (c >= 0xd800 && c <= 0xdbff && i + 1 < text.length && (text.charCodeAt(i + 1) & 0xfc00) === 0xdc00) {
      units += 8;
      i++;
    } else if (c > 127) units += 4;
    else if ((c >= 65 && c <= 90) || (c >= 97 && c <= 122) || c === 32) units++;
    else units += 2;
  }
  return Math.ceil(units / 4);
}

export function contextInfo(messages: Message[], draft: string, fileCount: number,
  partial: string, model?: Model): ContextInfo {
  const last = messages[messages.length - 1];
  const sending = last?.role === 'user';
  const files = sending ? last.filenames?.length || 0 : fileCount;
  const prompt = sending ? last.content : draft.trim() || (files ? FILE_PROMPT : '');
  const end = messages.length - (sending ? 1 : 0);
  const start = historyStart(messages, end, prompt.length);
  let characters = prompt.length;
  let tokens = prompt.length ? estimate(prompt) + 4 : 0;
  for (let i = start; i < end; i++) {
    characters += messages[i].content.length;
    tokens += estimate(messages[i].content) + 4;
  }
  const size = model?.context_window || model?.contextWindow || model?.max_context_window || model?.maxContextWindow || 0;
  const output = sending ? estimate(partial) : 0;
  return {
    tokens: tokens + output, characters: characters, window: Number.isSafeInteger(size) && size > 0 ? size : 0,
    pairs: (end - start) / 2, omitted: start / 2, files: files, liveOutput: output, usage: messages[end - 1]?.usage
  };
}

export function compactCount(count: number): string {
  if (count < 1000) return count.toString();
  return (count / 1000).toFixed(count < 10000 ? 1 : 0).replace(/\.0$/, '') + 'k';
}

export function payload(model: string, messages: Message[], effort: string = '', files: Attachment[] = [],
  summaries: boolean = false): string {
  if (!model || !messages.length || messages[messages.length - 1].role !== 'user') throw new Error('input');
  const start = historyStart(messages, messages.length - 1, messages[messages.length - 1].content.length);
  checkAttachments(files);
  const input: Input[] = messages.slice(start).map((m: Message): Input => {
    return { role: m.role, content: m.content };
  });
  if (files.length) {
    const parts: Part[] = [{ type: 'input_text', text: messages[messages.length - 1].content }];
    for (const file of files) {
      if (file.mime.startsWith('image/')) {
        parts.push({ type: 'input_image', image_url: file.data });
      } else {
        parts.push({ type: 'input_file', filename: file.name, file_data: file.data });
      }
    }
    input[input.length - 1].content = parts;
  }
  const request: Payload = { model: model, input: input, store: false, stream: true };
  if (effort) request.reasoning = { effort: effort };
  if (summaries && effort !== 'none') {
    if (!request.reasoning) request.reasoning = {};
    request.reasoning.summary = 'auto';
  }
  return JSON.stringify(request);
}

interface ServiceError {
  code?: string;
  param?: string;
  message?: string;
}
interface SummaryPart {
  type: string;
  text?: string;
}
interface OutputItem {
  type: string;
  summary?: SummaryPart[];
}
interface Frame {
  type: string;
  delta?: string;
  code?: string;
  error?: ServiceError;
  response?: Frame;
  usage?: TokenUsage;
  output_index?: number;
  summary_index?: number;
  text?: string;
  part?: SummaryPart;
  item?: OutputItem;
  output?: OutputItem[];
}

export function serviceFailure(status: number, body: string): Error {
  let code = '';
  let param = '';
  let detail = '';
  try {
    const event = JSON.parse(body) as Frame;
    code = event.response?.error?.code || event.error?.code || event.code || '';
    param = event.response?.error?.param || event.error?.param || '';
    detail = event.response?.error?.message || event.error?.message || '';
  } catch {
    // Network intermediaries sometimes return HTML. Do not display it.
  }
  if (code === 'subscription_sharing_usage_limit_exceeded' || status === 429) return new Error('limit');
  if (code === 'subscription_sharing_user_not_eligible') return new Error('ineligible');
  if (code === 'context_length_exceeded') return new Error('context');
  if (status === 413) return new Error('large');
  if ((status === 400 || status === 422) && (param === 'reasoning.summary' ||
    (typeof detail === 'string' && /reasoning[. ]summar(y|ies)/i.test(detail) &&
      /unsupported|not supported|not (available|allowed)|must be verified|unknown parameter/i.test(detail)))) {
    return new Error('summaryRejected');
  }
  if (param === 'reasoning.summary' && status === 200) return new Error('summaryUnavailable');
  if (typeof param === 'string' && param.startsWith('reasoning')) return new Error('effort');
  if (/file|image/.test(code)) return new Error('unsupported');
  if (code === 'invalid_grant' || status === 401) return new Error('expired');
  if (status === 403) return new Error('forbidden');
  if (status === 503) return new Error('unavailable');
  return new Error(status >= 400 ? 'HTTP ' + status : 'stream');
}

interface SummaryChunk {
  row: number;
  column: number;
  text: string;
}

// Only consume public summary_text parts. Never read reasoning content or encrypted data.
class SummaryBuffer {
  private chunks: SummaryChunk[] = [];
  private size = 0;
  private clipped = false;

  private set(row: number, column: number, value: string | undefined, append: boolean): void {
    if (!Number.isSafeInteger(row) || row < 0 || !Number.isSafeInteger(column) || column < 0 ||
      typeof value !== 'string' || !value) return;
    let part = this.chunks.find((item: SummaryChunk) => item.row === row && item.column === column);
    if (!part) {
      if (this.chunks.length >= 128) {
        this.clipped = true;
        return;
      }
      part = { row, column, text: '' };
      this.chunks.push(part);
      this.chunks.sort((a: SummaryChunk,b: SummaryChunk) => a.row-b.row || a.column-b.column);
    }
    if (!append) {
      this.size -= part.text.length;
      part.text = '';
    }
    const piece = value.slice(0,24000-this.size);
    part.text += piece;
    this.size += piece.length;
    if (piece.length < value.length) this.clipped = true;
  }

  private item(row: number, output?: OutputItem): void {
    if (output?.type !== 'reasoning' || !Array.isArray(output.summary)) return;
    output.summary.forEach((part: SummaryPart, i: number) => {
      if (part?.type === 'summary_text') this.set(row,i,part.text,false);
    });
  }

  read(event: Frame): void {
    const row = event.output_index ?? 0;
    const col = event.summary_index ?? 0;
    if (event.type === 'response.reasoning_summary_text.delta') {
      this.set(row,col,event.delta,true);
    } else if (event.type === 'response.reasoning_summary_text.done') {
      this.set(row,col,event.text,false);
    } else if (event.type === 'response.reasoning_summary_part.done' && event.part?.type === 'summary_text') {
      this.set(row,col,event.part.text,false);
    } else if (event.type === 'response.output_item.done') {
      this.item(row,event.item);
    } else if (event.type === 'response.completed' && Array.isArray(event.response?.output)) {
      event.response.output.forEach((item: OutputItem,i: number) => this.item(i,item));
    }
  }

  value(): string {
    const text = this.chunks.map((part: SummaryChunk) => part.text.trim()).filter((s: string) => !!s).join('\n\n');
    return this.clipped ? text + '\n\n（摘要过长，已截取前段）' : text;
  }
}

export class EventStream {
  private buffer: string = '';
  private complete: boolean = false;
  private summaries?: SummaryBuffer;
  firstTextAt: number = 0;
  usage?: TokenUsage;
  text: string = '';

  constructor(includeSummary: boolean = false) {
    if (includeSummary) this.summaries = new SummaryBuffer();
  }

  get summary(): string {
    return this.summaries?.value() || '';
  }

  push(chunk: string): void {
    this.buffer += chunk;
    let boundary = /\r?\n\r?\n/.exec(this.buffer);
    while (boundary) {
      const item = this.buffer.slice(0, boundary.index);
      this.buffer = this.buffer.slice(boundary.index + boundary[0].length);
      this.frame(item);
      boundary = /\r?\n\r?\n/.exec(this.buffer);
    }
    if (this.buffer.length > 8000000) throw new Error('stream');
  }

  private frame(raw: string): void {
    const data = raw.split(/\r?\n/).filter((line: string) => line.startsWith('data:'))
      .map((line: string) => line.slice(5).trimStart()).join('\n');
    if (!data || data === '[DONE]' || this.complete) return;
    const event = JSON.parse(data) as Frame;
    this.summaries?.read(event);
    if (event.type === 'response.output_text.delta' || event.type === 'response.refusal.delta') {
      if (!this.text && event.delta) this.firstTextAt = Date.now();
      this.text += event.delta || '';
    } else if (event.type === 'response.completed') {
      const u = event.response?.usage;
      if (u && Number.isSafeInteger(u.input_tokens) && u.input_tokens >= 0 &&
        Number.isSafeInteger(u.output_tokens) && u.output_tokens >= 0) {
        this.usage = { input_tokens: u.input_tokens, output_tokens: u.output_tokens,
          total_tokens: Number.isSafeInteger(u.total_tokens) && u.total_tokens >= 0 ?
            u.total_tokens : u.input_tokens + u.output_tokens };
      }
      this.complete = true;
    } else if (event.type === 'error' || event.type === 'response.failed' || event.type === 'response.incomplete') {
      throw serviceFailure(200, data);
    }
  }

  finish(): string {
    if (this.buffer.trim()) this.frame(this.buffer);
    if (!this.complete || !this.text) throw new Error('stream');
    return this.text;
  }
}

// Convert the RSA public components from an OpenAI JWK to X.509 SubjectPublicKeyInfo.
function der(tag: number, value: number[]): number[] {
  const n = value.length;
  const size: number[] = n < 128 ? [n] : (n < 256 ? [129, n] : [130, n >> 8, n & 255]);
  return [tag].concat(size, value);
}
function integer(bytes: Uint8Array): number[] {
  const value: number[] = Array.from(bytes);
  if (value[0] >= 128) value.unshift(0);
  return der(2, value);
}
export function rsaSpki(n: Uint8Array, e: Uint8Array): Uint8Array {
  const rsa = der(48, integer(n).concat(integer(e)));
  const algorithm: number[] = [48,13,6,9,42,134,72,134,247,13,1,1,1,5,0];
  return new Uint8Array(der(48, algorithm.concat(der(3, [0].concat(rsa)))));
}
