import { http } from '@kit.NetworkKit';
import { util } from '@kit.ArkTS';
import { RESOURCE, EventStream, serviceFailure, TokenUsage } from './protocol';

export async function fetchText(url: string, token: string = '', formBody: string = ''): Promise<string> {
  const request = http.createHttp();
  const headers: Record<string, string> = { 'Accept': 'application/json' };
  if (token) headers['Authorization'] = 'Bearer ' + token;
  const options: http.HttpRequestOptions = {
    header: headers, usingCache: false, connectTimeout: 15000, readTimeout: 30000,
    expectDataType: http.HttpDataType.STRING, method: http.RequestMethod.GET
  };
  if (formBody) {
    headers['Content-Type'] = 'application/x-www-form-urlencoded';
    options.method = http.RequestMethod.POST;
    options.extraData = formBody;
  }
  try {
    const response = await request.request(url, options);
    const text = response.result as string;
    if (response.responseCode !== 200) throw serviceFailure(response.responseCode, text);
    return text;
  } finally {
    request.destroy();
  }
}

type RenderStream = (text: string, summary: string, firstTextAt: number) => void;

export class StreamRequest {
  private stop?: () => void;
  usage?: TokenUsage;
  summary: string = '';
  firstTextAt: number = 0;
  summaryRejected: boolean = false;
  private cancelled: boolean = false;

  cancel(): void {
    this.cancelled = true;
    this.stop?.();
  }

  async send(token: string, body: string, render: RenderStream, withoutSummary?: () => string): Promise<string> {
    this.usage = undefined;
    this.summary = '';
    this.firstTextAt = 0;
    this.summaryRejected = false;
    this.cancelled = false;
    try {
      return await this.attempt(token,body,render,!!withoutSummary);
    } catch (e) {
      // Only a pre-generation HTTP rejection of the summary field is safe to retry.
      const error = e as Error;
      if (this.cancelled || !withoutSummary || error.message !== 'summaryRejected') throw error;
      this.summaryRejected = true;
      return await this.attempt(token,withoutSummary(),render,false);
    }
  }

  private async attempt(token: string, body: string, render: RenderStream, summaries: boolean): Promise<string> {
    const req = http.createHttp();
    const parser = new EventStream(summaries);
    const decoder = util.TextDecoder.create('utf-8');
    // dataEnd and the request promise can arrive in either order.
    let raw = '';
    let status = 0;
    let ended = false;
    let settled = false;
    let timer = -1;
    let paint = -1;
    try {
      return await new Promise<string>((resolve, reject) => {
        const fail = (error: Error): void => {
          if (settled) return;
          settled = true;
          reject(error);
        };
        this.stop = () => fail(new Error('cancelled'));
        timer = setTimeout(() => fail(new Error('timeout')), 300000);
        const finish = (): void => {
          if (!ended || !status || settled) return;
          try {
            if (status !== 200) {
              if (parser.text || parser.summary) throw new Error('stream');
              throw serviceFailure(status,raw);
            }
            const answer = parser.finish();
            this.usage = parser.usage;
            this.summary = parser.summary;
            this.firstTextAt = parser.firstTextAt;
            settled = true;
            resolve(answer);
          } catch (e) {
            fail(e as Error);
          }
        };
        req.on('dataReceive', (packet: ArrayBuffer) => {
          if (settled) return;
          try {
            const chunk = decoder.decodeToString(new Uint8Array(packet), { stream: true });
            if (raw.length < 8192) raw += chunk.slice(0, 8192 - raw.length);
            parser.push(chunk);
            if (paint === -1 && (parser.text || parser.summary)) {
              paint = setTimeout(() => {
                if (!settled) render(parser.text,parser.summary,parser.firstTextAt);
                paint = -1;
              }, parser.text.length > 3000 ? 190 : 95);
            }
          } catch (e) {
            fail(e as Error);
          }
        });
        req.on('dataEnd', () => {
          if (settled) return;
          try {
            parser.push(decoder.decodeToString(new Uint8Array(0), { stream: false }));
            ended = true;
            finish();
          } catch (e) {
            fail(e as Error);
          }
        });
        const headers: Record<string, string> = {
          'Content-Type': 'application/json', 'Accept': 'text/event-stream', 'Authorization': 'Bearer ' + token
        };
        req.requestInStream(RESOURCE + '/responses', {
          method: http.RequestMethod.POST, extraData: body, header: headers,
          usingCache: false, connectTimeout: 15000, readTimeout: 240000
        }).then((code: number) => {
          status = code;
          finish();
        }).catch(() => fail(new Error('network')));
      });
    } finally {
      this.stop = undefined;
      clearTimeout(timer);
      clearTimeout(paint);
      req.destroy();
    }
  }
}
