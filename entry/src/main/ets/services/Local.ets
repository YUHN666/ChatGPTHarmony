import { common } from '@kit.AbilityKit';
import { relationalStore } from '@kit.ArkData';
import { util } from '@kit.ArkTS';
import { Session, Thread } from './protocol';

export interface Account {
  client: string;
  subject: string;
  email: string;
}

export class Local {
  private db?: relationalStore.RdbStore;
  host: string = '';

  private store(): relationalStore.RdbStore {
    if (!this.db) throw new Error('storage');
    return this.db;
  }

  async init(context: common.UIAbilityContext): Promise<void> {
    this.db = await relationalStore.getRdbStore(context, {
      name: 'LightChatNative.db', securityLevel: relationalStore.SecurityLevel.S3, encrypt: true
    });
    await this.db.executeSql('CREATE TABLE IF NOT EXISTS kv (k TEXT PRIMARY KEY, v TEXT NOT NULL)');
    await this.db.executeSql('CREATE TABLE IF NOT EXISTS chats (owner TEXT, id TEXT, title TEXT, body TEXT, updated INTEGER, PRIMARY KEY(owner,id))');
    await this.db.executeSql('INSERT OR IGNORE INTO kv VALUES (?,?)', ['host', 'urn:uuid:' + util.generateRandomUUID()]);
    this.host = await this.get('host');
    if (!this.host) throw new Error('storage');
  }

  async get(key: string): Promise<string> {
    const row = await this.store().querySql('SELECT v FROM kv WHERE k=?', [key]);
    try {
      return row.goToFirstRow() ? row.getString(0) : '';
    } finally {
      row.close();
    }
  }

  async put(key: string, value: string): Promise<void> {
    await this.store().executeSql('INSERT OR REPLACE INTO kv VALUES (?,?)', [key, value]);
  }

  async save(s: Session): Promise<void> {
    const account: Account = { client: s.client, subject: s.subject, email: s.email };
    await this.store().executeSql('INSERT OR REPLACE INTO kv VALUES (?,?),(?,?)',
      ['account:' + s.client, JSON.stringify(account), 'active', JSON.stringify(s)]);
  }

  async accounts(): Promise<Account[]> {
    const rows = await this.store().querySql("SELECT v FROM kv WHERE k LIKE 'account:%' ORDER BY rowid DESC");
    const result: Account[] = [];
    try {
      while (rows.goToNextRow()) result.push(JSON.parse(rows.getString(0)) as Account);
      return result;
    } finally {
      rows.close();
    }
  }

  async saveChat(owner: string, t: Thread): Promise<void> {
    const body = JSON.stringify(t);
    if (body.length > 420000) throw new Error('long');
    await this.store().executeSql('INSERT OR REPLACE INTO chats VALUES (?,?,?,?,?)',
      [owner, t.id, t.title, body, Date.now()]);
  }

  async chats(owner: string): Promise<Thread[]> {
    const rows = await this.store().querySql('SELECT id,title FROM chats WHERE owner=? ORDER BY updated DESC', [owner]);
    const result: Thread[] = [];
    try {
      while (rows.goToNextRow()) {
        result.push({ id: rows.getString(0), title: rows.getString(1), messages: [] });
      }
      return result;
    } finally {
      rows.close();
    }
  }

  async load(owner: string, id: string): Promise<Thread> {
    const row = await this.store().querySql('SELECT body FROM chats WHERE owner=? AND id=?', [owner, id]);
    try {
      if (!row.goToFirstRow()) throw new Error('storage');
      return JSON.parse(row.getString(0)) as Thread;
    } finally {
      row.close();
    }
  }

  async remove(owner: string, id: string): Promise<void> {
    await this.store().executeSql('DELETE FROM chats WHERE owner=? AND id=?', [owner, id]);
  }
}
