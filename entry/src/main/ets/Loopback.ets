import { socket } from '@kit.NetworkKit';
import { util } from '@kit.ArkTS';
import { Attempt, Grant, callback } from './protocol';

interface Pending {
  attempt: Attempt;
  finish: (g: Grant) => void;
  fail: (e: Error) => void;
}

// API 12 TCPSocketServer has no close(). Reuse a single loopback-only
// listener. Outside a pending sign-in, immediately close every connection.
export class Loopback {
  private server?: socket.TCPSocketServer;
  private pending?: Pending;
  private port: number = 0;
  private timer: number = -1;

  async listen(): Promise<string> {
    if (!this.server) {
      const server = socket.constructTCPSocketServerInstance();
      server.on('connect', (connection: socket.TCPSocketConnection) => this.accept(connection));
      server.on('error', () => {
        this.cancel('listen');
        this.server = undefined;
      });
      try {
        // Use the dynamic port range explicitly. Some phone builds reject port zero.
        const seed = util.generateRandomBinaryUUID();
        const port = 49152 + ((seed[0] & 63) << 8) + seed[1];
        await server.listen({ address: '127.0.0.1', port: port, family: 1 });
        const bound = await server.getLocalAddress();
        if (bound.port !== port || bound.address !== '127.0.0.1') throw new Error('listen');
        this.port = bound.port;
        this.server = server;
      } catch {
        throw new Error('listen');
      }
    }
    return 'http://127.0.0.1:' + this.port + '/auth/callback';
  }

  wait(attempt: Attempt, launch: () => Promise<void>): Promise<Grant> {
    return new Promise<Grant>((resolve, reject) => {
      this.pending = { attempt: attempt, finish: resolve, fail: reject };
      this.timer = setTimeout(() => this.cancel('timeout'), 240000);
      launch().catch(() => {
        if (this.pending?.attempt === attempt) this.cancel('browser');
      });
    });
  }

  cancel(reason: string = 'cancelled'): void {
    clearTimeout(this.timer);
    this.pending?.fail(new Error(reason));
    this.pending = undefined;
  }

  private accept(conn: socket.TCPSocketConnection): void {
    const current = this.pending;
    const close = (): void => {
      conn.close().catch(() => {});
    };
    if (!current) {
      close();
      return;
    }
    const timer = setTimeout(close, 5000);
    conn.on('close', () => clearTimeout(timer));
    conn.on('error', close);
    let request = '';
    let answered = false;
    conn.on('message', (info: socket.SocketMessageInfo) => {
      if (answered) return;
      if (current !== this.pending || request.length + info.message.byteLength > 16384) {
        close();
        return;
      }
      request += util.TextDecoder.create('utf-8').decodeToString(new Uint8Array(info.message));
      const boundary = request.indexOf('\r\n\r\n');
      if (boundary < 0) return;
      answered = true;
      let received = false;
      try {
        const grant = callback(request.slice(0, boundary), current.attempt);
        if (grant) {
          this.pending = undefined;
          clearTimeout(this.timer);
          current.finish(grant);
          received = true;
        }
      } catch (e) {
        this.cancel((e as Error).message);
      }
      const result = received ? '200 OK' : '400 Bad Request';
      const text = received ? '已收到授权回调，请返回轻聊原生版查看结果。' : '授权未完成，请返回轻聊原生版重试。';
      const page = 'HTTP/1.1 ' + result + '\r\nContent-Type: text/html; charset=utf-8\r\n' +
        'Cache-Control: no-store\r\nReferrer-Policy: no-referrer\r\nConnection: close\r\n' +
        "Content-Security-Policy: default-src 'none'\r\n\r\n" +
        '<!doctype html><meta name="viewport" content="width=device-width"><title>轻聊原生版</title><p>' + text + '</p>';
      conn.send({ data: page }).then(close).catch(close);
    });
  }
}
