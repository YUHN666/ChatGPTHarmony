import { common } from '@kit.AbilityKit';
import { util } from '@kit.ArkTS';
import { Local, Account } from '../services/Local';
import { OAuth } from '../services/OAuth';
import { fetchText, StreamRequest } from '../services/Transport';
import { Model, Message, Thread, USAGE, RESOURCE, hasPlan, catalog, payload, Attachment,
  levels, effortTitle, defaultTitle, effortKey, restoreEffort, allowsImage, checkAttachments,
  ContextInfo, contextInfo, compactCount, TEXT_LIMIT, TURN_LIMIT, FILE_PROMPT, canSummarize,
  elapsedLabel } from '../services/protocol';
import { pickAttachments } from '../attachments/Attachments';
import { fileSize } from '../attachments/fileTypes';
import { CopyText, ReplyView } from '../render/Reply';

const hints: Record<string, string> = {
  'denied': '授权已取消。你可以随时重新登录。',
  'registration': '授权回调与账号不匹配，请重新登录。',
  'scope': '尚未授权使用 ChatGPT 套餐，请重新授权。',
  'ineligible': '当前账号或工作区不支持共享套餐，请检查个人工作区和套餐资格。',
  'expired': '登录已失效，请重新授权。',
  'identity': '身份验证未通过，请确认设备时间正确，然后重新登录。',
  'token': '没有收到有效的登录凭据，请重新登录。',
  'limit': '已达到用量限制，请在 ChatGPT 中查看套餐和应用限额。',
  'forbidden': 'OpenAI 拒绝了此次请求（403）。请检查服务地区、网络和工作区权限。',
  'unavailable': '套餐服务暂不可用，请稍后重试。',
  'models': '这个账号暂时没有可用模型，请检查套餐权限。',
  'context': '对话内容太长，请新建对话或缩短问题。',
  'browser': '无法打开授权页，请设置系统默认浏览器。',
  'listen': '本机授权回调启动失败，请重新打开应用。',
  'timeout': '等待超时。登录时可将轻聊与浏览器分屏打开。',
  'stream': '没有收到完整回答，请检查网络后重试。',
  'storage': '本机加密存储不可用，请检查可用空间后重试。',
  'file': '无法读取所选附件，请确认文件已下载到本机，或重新选择。',
  'format': '暂不支持这种文件。请选择图片、PDF、Office 文档、文本或代码。',
  'photoSize': '单张原图不能超过 40 MB，请先缩小图片。',
  'size': '每条消息的附件合计最多 12 MB，请移除或缩小附件。',
  'count': '每条消息最多添加 4 个附件。',
  'large': '服务端拒绝了过大的请求，请减少附件后再试。',
  'effort': '模型不接受这个思考等级，请改用默认或刷新模型。',
  'summaryUnavailable': '当前请求无法获取摘要，请在「思考」里关闭摘要后重试。',
  'vision': '该模型不支持图片，请切换模型或移除图片。',
  'unsupported': '模型无法处理这个附件，请尝试其他格式或模型。',
  'long': '对话已超过本机单条记录上限，请新建对话。'
};

class ThreadSource implements IDataSource {
  private items: Thread[] = [];
  private listeners: DataChangeListener[] = [];

  totalCount(): number {
    return this.items.length;
  }

  getData(index: number): Thread {
    return this.items[index];
  }

  registerDataChangeListener(listener: DataChangeListener): void {
    if (!this.listeners.includes(listener)) this.listeners.push(listener);
  }

  unregisterDataChangeListener(listener: DataChangeListener): void {
    const index = this.listeners.indexOf(listener);
    if (index >= 0) this.listeners.splice(index, 1);
  }

  replace(items: Thread[]): void {
    this.items = items;
    this.listeners.forEach((listener: DataChangeListener) => listener.onDataReloaded());
  }
}

@Entry
@Component
struct Index {
  private local: Local = new Local();
  private auth: OAuth = new OAuth(this.local);
  private transport: StreamRequest = new StreamRequest();
  private scroller: Scroller = new Scroller();
  private currentId: string = '';
  @State private follow: boolean = true;
  private stopped: boolean = false;
  private clockId: number = -1;
  @State private summariesOn: boolean = true;
  @State private rejectionList: string[] = [];
  @State private liveSummary: string = '';
  @State private elapsedMs: number = 0;
  @State private page: string = 'login';
  @State private task: string = 'init';
  @State private problem: string = '';
  @State private accounts: Account[] = [];
  @State private email: string = '';
  @State private models: Model[] = [];
  @State private selected: number = 0;
  @State private effort: string = '';
  @State private choices: string[] = [];
  @State private panel: string = '';
  @State private files: Attachment[] = [];
  private threads: ThreadSource = new ThreadSource();
  @State private historyEmpty: boolean = true;
  @State private messages: Message[] = [];
  @State private draft: string = '';
  @State private partial: string = '';
  @State private unsaved: boolean = false;
  @State private initialized: boolean = false;

  aboutToAppear(): void {
    this.init();
  }

  aboutToDisappear(): void {
    this.auth.cancel();
    this.stop();
  }

  private context(): common.UIAbilityContext {
    return this.getUIContext().getHostContext() as common.UIAbilityContext;
  }

  private error(e: Error): void {
    const key = e.message;
    if (key === 'cancelled') return;
    this.problem = hints[key] || (/^HTTP \d{3}$/.test(key) ? '请求失败（' + key + '）' : '请求未完成，请检查网络连接后重试。');
  }

  private toast(message: string): void {
    try {
      this.getUIContext().getPromptAction().showToast({ message: message });
    } catch {
      this.problem = message;
    }
  }

  private async setModel(available: Model[], index: number, save: boolean): Promise<void> {
    const s = this.auth.active;
    if (!s || !available[index]) return;
    const model = available[index];
    this.task = 'models';
    this.panel = '';
    try {
      const saved = await this.local.get(effortKey(s.client, model.slug));
      if (save) await this.local.put('model:' + s.client, model.slug);
      this.choices = levels(model);
      this.effort = restoreEffort(model, saved);
      this.models = available;
      this.selected = index;
      this.problem = '';
      this.page = 'chat';
    } catch {
      this.toast('未能读取或保存模型偏好，请重试。');
      if (!this.models.length) this.problem = hints['storage'];
    } finally {
      this.task = '';
    }
  }

  private async setEffort(value: string): Promise<void> {
    const s = this.auth.active;
    const model = this.models[this.selected];
    if (this.task || !s || !model || (value && !this.choices.includes(value))) return;
    this.task = 'preference';
    try {
      await this.local.put(effortKey(s.client, model.slug), value);
      this.effort = value;
      this.panel = '';
      if (this.problem === hints['effort']) this.problem = '';
    } catch {
      this.toast('思考等级保存失败，请重试。');
    } finally {
      this.task = '';
    }
  }

  private async toggleSummary(): Promise<void> {
    const s = this.auth.active;
    if (!s || this.task) return;
    this.task = 'preference';
    try {
      const next = !this.summariesOn;
      await this.local.put('summaries:' + s.client, next ? 'on' : 'off');
      this.summariesOn = next;
      if (next) this.rejectionList = [];
    } catch {
      this.toast('摘要设置保存失败，请重试。');
    } finally {
      this.task = '';
    }
  }

  private togglePanel(name: string): void {
    if ((this.task && name !== 'context') || !this.models.length) return;
    this.panel = this.panel === name ? '' : name;
  }

  private async attach(mode: string): Promise<void> {
    if (this.task || !this.models.length) return;
    this.panel = '';
    this.task = 'pick';
    try {
      if (mode !== 'file' && !allowsImage(this.models[this.selected])) throw new Error('vision');
      const picked = await pickAttachments(this.context(), mode, this.files);
      if (!picked.length) return;
      const all = this.files.concat(picked);
      checkAttachments(all, this.models[this.selected]);
      this.files = all;
    } catch (e) {
      this.toast(hints[(e as Error).message] || hints['file']);
    } finally {
      this.task = '';
    }
  }

  private async init(): Promise<void> {
    this.task = 'init';
    this.problem = '';
    try {
      await this.local.init(this.context());
      this.accounts = await this.local.accounts();
      await this.auth.resume();
      this.initialized = true;
      if (this.auth.active) await this.loadAccount();
    } catch (e) {
      if (!this.initialized) this.problem = hints['storage'];
      else this.error(e as Error);
    } finally {
      this.task = '';
    }
  }

  private async signIn(account?: Account): Promise<void> {
    if (this.task) return;
    this.task = 'login';
    this.problem = '';
    try {
      const current = this.auth.active;
      await this.auth.signIn(this.context(), account, !!current && !hasPlan(current));
      this.accounts = await this.local.accounts();
      await this.loadAccount();
    } catch (e) {
      this.error(e as Error);
    } finally {
      this.task = '';
    }
  }

  private setThreads(items: Thread[]): void {
    this.historyEmpty = items.length === 0;
    this.threads.replace(items);
  }

  private async loadAccount(): Promise<void> {
    const s = this.auth.active;
    if (!s) return;
    this.page = 'chat';
    this.email = s.email || 'ChatGPT 账号';
    this.task = 'models';
    this.panel = '';
    this.choices = [];
    this.effort = '';
    this.models = [];
    this.selected = 0;
    this.rejectionList = [];
    this.summariesOn = await this.local.get('summaries:' + s.client) !== 'off';
    this.setThreads(await this.local.chats(s.client));
    if (!hasPlan(s)) throw new Error('scope');
    if (!await this.local.get('welcome')) {
      this.getUIContext().showAlertDialog({
        title: '已启用 ChatGPT 套餐',
        message: '符合条件的请求会使用你的套餐额度或可用点数。你可以在「管理用量」中查看和调整限制。',
        confirm: { value: '知道了', action: () => { this.local.put('welcome', 'yes').catch(() => {}); } }
      });
    }
    const token = await this.auth.token();
    const available = catalog(await fetchText(RESOURCE + '/models', token));
    const saved = await this.local.get('model:' + s.client);
    await this.setModel(available, Math.max(0, available.findIndex((m: Model) => m.slug === saved)), false);
  }

  private async reload(): Promise<void> {
    if (this.task) return;
    this.problem = '';
    try {
      await this.loadAccount();
    } catch (e) {
      this.error(e as Error);
    } finally {
      this.task = '';
    }
  }

  private async logout(): Promise<void> {
    if (this.task) return;
    this.task = 'logout';
    try {
      const revoked = await this.auth.logout();
      this.resetChat();
      this.email = '';
      this.models = [];
      this.setThreads([]);
      this.page = 'login';
      if (!revoked) this.problem = '已在本机退出。未能确认远程撤销，请到 ChatGPT 设置中检查应用授权。';
    } catch {
      this.problem = hints['storage'];
    } finally {
      this.task = '';
    }
  }

  private resetChat(): void {
    this.files = [];
    this.panel = '';
    this.currentId = '';
    this.messages = [];
    this.partial = '';
    this.draft = '';
    this.unsaved = false;
    this.problem = '';
    this.follow = true;
    this.page = 'chat';
  }

  private async choose(t: Thread): Promise<void> {
    const s = this.auth.active;
    if (!s || this.task) return;
    this.task = 'open';
    try {
      const thread = await this.local.load(s.client, t.id);
      this.resetChat();
      this.currentId = t.id;
      this.messages = thread.messages;
      this.bottom();
    } catch {
      this.problem = hints['storage'];
    } finally {
      this.task = '';
    }
  }

  private async erase(t: Thread): Promise<void> {
    const s = this.auth.active;
    if (!s || this.task) return;
    this.task = 'delete';
    try {
      await this.local.remove(s.client, t.id);
      this.setThreads(await this.local.chats(s.client));
      if (this.currentId === t.id) {
        this.resetChat();
        this.page = 'history';
      }
    } catch {
      this.problem = hints['storage'];
    } finally {
      this.task = '';
    }
  }

  private async persist(): Promise<void> {
    const s = this.auth.active;
    if (!s || !this.messages.length) return;
    if (!this.currentId) this.currentId = util.generateRandomUUID();
    try {
      await this.local.saveChat(s.client, {
        id: this.currentId, title: this.messages[0].content.slice(0, 60), messages: this.messages
      });
      this.unsaved = false;
      this.setThreads(await this.local.chats(s.client));
    } catch (e) {
      this.unsaved = true;
      this.problem = (e as Error).message === 'long' ? hints['long'] : '未能保存对话，离开前请复制需要保留的内容。';
    }
  }

  private async retrySave(): Promise<void> {
    if (this.task) return;
    this.task = 'saving';
    this.problem = '';
    try {
      await this.persist();
    } finally {
      this.task = '';
    }
  }

  private bottom(): void {
    setTimeout(() => {
      if (this.page === 'chat' && this.follow && this.messages.length) this.scroller.scrollEdge(Edge.Bottom);
    }, 40);
  }

  private stop(): void {
    this.stopped = true;
    this.stopClock();
    this.transport.cancel();
  }

  private stopClock(): void {
    if (this.clockId !== -1) clearInterval(this.clockId);
    this.clockId = -1;
  }

  private async send(): Promise<void> {
    const question = this.draft.trim() || (this.files.length ? FILE_PROMPT : '');
    const model = this.models[this.selected];
    if (!question || !model || this.task || this.unsaved) return;
    try {
      checkAttachments(this.files, model);
    } catch (e) {
      this.toast(hints[(e as Error).message] || hints['file']);
      return;
    }
    this.task = 'send';
    const started = Date.now();
    this.liveSummary = '';
    this.elapsedMs = 0;
    this.clockId = setInterval(() => {
      this.elapsedMs = Math.max(0, Date.now() - started);
    }, 1000);
    if (this.panel !== 'context') this.panel = '';
    const pending = this.files;
    const draft = this.draft;
    this.files = [];
    this.problem = '';
    this.partial = '';
    this.follow = true;
    this.stopped = false;
    this.draft = '';
    const before = this.messages;
    const user: Message = { role: 'user', content: question };
    if (pending.length) user.filenames = pending.map((f: Attachment) => f.name);
    this.messages = before.concat([user]);
    this.bottom();
    try {
      const token = await this.auth.token();
      if (this.stopped) throw new Error('cancelled');
      const effort = restoreEffort(model, this.effort);
      const include = this.summariesOn && canSummarize(model,effort) && !this.rejectionList.includes(model.slug);
      const body = payload(model.slug,this.messages,effort,pending,include);
      const fallback = (): string => payload(model.slug,this.messages,effort,pending);
      const text = await this.transport.send(token, body,
        (value: string, summary: string, firstTextAt: number) => {
          if (this.stopped) return;
          if (firstTextAt && this.clockId !== -1) {
            this.stopClock();
            this.elapsedMs = Math.max(0,firstTextAt-started);
          }
          this.liveSummary = summary;
          this.partial = value;
          this.bottom();
        }, include ? fallback : undefined);
      this.stopClock();
      if (this.stopped) throw new Error('cancelled');
      if (this.transport.summaryRejected) {
        this.rejectionList = this.rejectionList.concat([model.slug]);
        this.toast('当前模型未接受摘要请求，已切换为普通回答。');
      }
      const reply: Message = { role: 'assistant', content: text, usage: this.transport.usage,
        modelName: model.display_name || model.slug, effort: effort,
        firstTextMs: Math.max(0,(this.transport.firstTextAt || Date.now()) - started) };
      if (include && this.transport.summary) reply.summary = this.transport.summary;
      this.messages = this.messages.concat([reply]);
      this.partial = '';
      this.task = 'saving';
      await this.persist();
    } catch (e) {
      this.messages = before;
      this.draft = draft;
      this.files = pending;
      this.error(e as Error);
    } finally {
      this.stopClock();
      this.liveSummary = '';
      this.transport.summary = '';
      this.partial = '';
      this.task = '';
      this.bottom();
    }
  }

  private usage(): void {
    this.context().openLink(USAGE, { appLinkingOnly: false }).catch(() => {
      this.problem = hints['browser'];
    });
  }

  onBackPress(): boolean {
    if (this.panel) {
      this.panel = '';
      return true;
    }
    if (this.task === 'login') {
      this.auth.cancel();
      return true;
    }
    if (this.page === 'history' || this.page === 'models') {
      this.page = 'chat';
      return true;
    }
    return false;
  }

  @Builder
  private brand(size: number) {
    Image($r('app.media.app_icon')).width(size).height(size).borderRadius(size * 0.31)
  }

  @Builder
  private notice() {
    if (this.problem) {
      Column({ space: 6 }) {
        Text(this.problem).fontSize(14).lineHeight(21).fontColor($r('app.color.warn')).width('100%')
        if (this.page === 'chat' && !this.task) {
          Row({ space: 12 }) {
            if (this.unsaved) {
              Button('重试保存').onClick(() => { this.retrySave(); })
            } else if (this.problem === hints['limit']) {
              Button('管理用量').onClick(() => { this.usage(); })
            } else {
              Button('刷新模型').onClick(() => { this.reload(); })
              Button('重新授权').onClick(() => {
                const s = this.auth.active;
                if (s) this.signIn({ client: s.client, subject: s.subject, email: s.email });
              })
            }
          }
        }
      }.width('100%').padding(12).backgroundColor($r('app.color.card')).borderRadius(16)
    }
  }

  @Builder
  private login() {
    Scroll() {
      Column() {
        this.brand(74)
        Text('轻聊').fontSize(36).fontWeight(FontWeight.Bold).fontColor($r('app.color.ink')).margin({ top: 24 })
        Text('连接你的 ChatGPT 账号').fontSize(21).fontWeight(FontWeight.Medium)
          .fontColor($r('app.color.ink')).margin({ top: 12, bottom: 24 })
        Column({ space: 14 }) {
          Text('用浏览器完成授权').fontWeight(FontWeight.Medium).fontSize(17).fontColor($r('app.color.accent'))
          Text('在 OpenAI 授权页选择原来的 Google 账号和个人工作区，允许使用套餐，然后返回轻聊。')
            .fontSize(15).lineHeight(24).fontColor($r('app.color.ink'))
          Divider().color($r('app.color.line'))
          Text('聊天在应用内完成，使用套餐额度或可用点数。新对话仅保存在本机，不同步官网历史。')
            .fontSize(14).lineHeight(22).fontColor($r('app.color.muted'))
        }.alignItems(HorizontalAlign.Start).width('100%').padding(20)
          .backgroundColor($r('app.color.tint')).borderRadius(24).margin({ bottom: 24 })
        if (this.task) {
          LoadingProgress().width(30).height(30).color($r('app.color.accent'))
          Text(this.task === 'login' ? '等待授权，完成后请回到这里' : '正在打开加密数据库…')
            .fontSize(15).fontColor($r('app.color.muted')).margin({ top: 12, bottom: 10 })
          if (this.task === 'login') {
            Button('取消授权').onClick(() => { this.auth.cancel(); })
          }
        } else if (!this.initialized) {
          Button('重试').onClick(() => { this.init(); })
        } else {
          ForEach(this.accounts, (account: Account) => {
            Button(account.email || '使用已保存的账号').width('100%').height(48).margin({ bottom: 10 })
              .backgroundColor($r('app.color.tint')).fontColor($r('app.color.accent'))
              .onClick(() => { this.signIn(account); })
          }, (a: Account) => a.client)
          Button(this.accounts.length ? '使用其他 ChatGPT 账号' : 'Continue with ChatGPT')
            .width('100%').height(52).backgroundColor($r('app.color.ink')).fontColor($r('app.color.paper'))
            .onClick(() => { this.signIn(); })
        }
        this.notice()
        Text('第三方原生客户端  ·  仅在 OpenAI 官网授权')
          .fontSize(13).fontColor($r('app.color.muted')).margin({ top: 22 })
      }.width('100%').constraintSize({ maxWidth: 480 }).alignItems(HorizontalAlign.Start).padding(24)
    }.width('100%').height('100%')
  }

  @Builder
  private top() {
    Row({ space: 6 }) {
      Button({ type: ButtonType.Circle }) {
        Image(this.page === 'chat' ? $r('app.media.nav_menu') : $r('app.media.nav_back'))
          .width(23).height(23).fillColor($r('app.color.ink'))
      }.width(42).height(42).backgroundColor(Color.Transparent).enabled(!this.task)
        .accessibilityText(this.page === 'chat' ? '对话记录' : '返回')
        .onClick(() => {
          this.panel = '';
          this.page = this.page === 'chat' ? 'history' : 'chat';
        })
      Row({ space: 6 }) {
        Text(this.page === 'history' ? '本机对话' : this.page === 'models' ? '选择模型' :
          this.models[this.selected]?.display_name || this.models[this.selected]?.slug || '轻聊')
          .fontSize(17).fontWeight(FontWeight.Bold).fontColor($r('app.color.ink')).flexShrink(1)
          .maxLines(1).textOverflow({ overflow: TextOverflow.Ellipsis })
        if (this.page === 'chat' && this.models.length) {
          Image($r('app.media.fold_down')).width(15).height(15).fillColor($r('app.color.muted'))
        }
      }.layoutWeight(1).justifyContent(FlexAlign.Center).height(44)
        .onClick(() => {
          if (!this.task && this.page === 'chat' && this.models.length) {
            this.panel = '';
            this.page = 'models';
          }
        })
      Button({ type: ButtonType.Circle }) {
        Image($r('app.media.compose_new')).width(21).height(21).fillColor($r('app.color.accent'))
      }.width(40).height(40).backgroundColor($r('app.color.tint')).enabled(!this.task)
        .accessibilityText('新建对话').onClick(() => { this.resetChat(); })
    }.height(58).width('100%').padding({ left: 10, right: 15 })
    Divider().color($r('app.color.line')).strokeWidth(0.6)
  }

  @Builder
  private history() {
    List({ space: 8 }) {
      if (this.historyEmpty) {
        ListItem() {
          Text('发送第一条消息后，对话会保存在这里。').fontColor($r('app.color.muted')).fontSize(15).padding(16)
        }
      }
      LazyForEach(this.threads, (t: Thread) => {
        ListItem() {
          Row({ space: 8 }) {
            Text(t.title).layoutWeight(1).fontSize(16).maxLines(2).textOverflow({ overflow: TextOverflow.Ellipsis })
              .fontColor($r('app.color.ink')).padding(14).onClick(() => { this.choose(t); })
            Button('删除').fontSize(14).fontColor($r('app.color.warn')).backgroundColor(Color.Transparent)
              .enabled(!this.task).onClick(() => {
                this.getUIContext().showAlertDialog({
                  title: '删除这条本机对话？', message: t.title,
                  primaryButton: { value: '取消', action: () => {} },
                  secondaryButton: { value: '删除', action: () => { this.erase(t); } }
                });
              })
          }.width('100%').borderRadius(16).backgroundColor(this.currentId === t.id ? $r('app.color.tint') : $r('app.color.card'))
        }
      }, (t: Thread) => t.id)
    }.width('100%').padding(14).layoutWeight(1)
    this.notice()
    Column({ space: 8 }) {
      Text(this.email).fontSize(15).fontColor($r('app.color.ink'))
      Text('退出后保留本机对话与账号名称').fontSize(13).fontColor($r('app.color.muted'))
      Row({ space: 12 }) {
        Button('管理用量').onClick(() => { this.usage(); })
        Button(this.task === 'logout' ? '正在退出…' : '退出登录').enabled(!this.task)
          .backgroundColor($r('app.color.tint')).fontColor($r('app.color.accent'))
          .onClick(() => { this.logout(); })
      }
    }.width('100%').padding(16).backgroundColor($r('app.color.card'))
  }

  @Builder
  private picker() {
    List({ space: 10 }) {
      ForEach(this.models, (model: Model, index: number) => {
        ListItem() {
          Column({ space: 6 }) {
            Text((index === this.selected ? '✓  ' : '') + (model.display_name || model.slug))
              .fontWeight(FontWeight.Medium).fontSize(17).fontColor($r('app.color.ink'))
            Text(model.slug + (levels(model).length ? '   ·   ' + levels(model).length + ' 档思考' : '') +
              (allowsImage(model) ? '' : '   ·   不支持图片')).fontSize(13).fontColor($r('app.color.muted'))
          }.width('100%').alignItems(HorizontalAlign.Start).padding(16).borderRadius(18)
            .backgroundColor(index === this.selected ? $r('app.color.tint') : $r('app.color.card'))
            .onClick(() => {
              if (!this.task) this.setModel(this.models, index, true);
            })
        }
      }, (model: Model) => model.slug)
    }.layoutWeight(1).width('100%').padding(14)
    Button('刷新可用模型').margin(16).onClick(() => { this.reload(); })
  }

  @Builder
  private empty() {
    Scroll() {
      Column({ space: 11 }) {
        this.brand(58)
        Text('今天想聊什么？').fontSize(26).fontWeight(FontWeight.Bold).fontColor($r('app.color.ink'))
          .margin({ top: 6, bottom: 10 })
        if (this.task) {
          Text(this.task === 'login' ? '等待浏览器授权…' : this.task === 'pick' ? '正在处理附件…' :
            this.task === 'preference' ? '正在保存…' : '正在加载可用模型…')
            .fontColor($r('app.color.muted')).fontSize(14)
        } else if (this.models.length && !this.draft && !this.files.length) {
          ForEach(['梳理一篇论文的核心观点', '解释一段代码的运行过程', '把一段话改得更简洁'], (item: string) => {
            Row() {
              Text(item).fontSize(15).fontColor($r('app.color.ink')).layoutWeight(1)
              Image($r('app.media.arrow_send')).width(17).height(17).fillColor($r('app.color.accent'))
                .rotate({ angle: 45 })
            }.width('100%').padding(15).borderRadius(16).backgroundColor($r('app.color.card'))
              .border({ width: 1, color: $r('app.color.line') })
              .onClick(() => { this.draft = '请帮我' + item + '：'; })
          })
        }
      }.width('90%').constraintSize({ maxWidth: 350 }).padding(12)
    }.layoutWeight(1).width('100%')
  }

  @Builder
  private transcript() {
    Stack({ alignContent: Alignment.BottomEnd }) {
      Scroll(this.scroller) {
        Column({ space: 20 }) {
          ForEach(this.messages, (m: Message) => {
            if (m.role === 'user') {
              Row() {
                Column({ space: 6 }) {
                  if (m.filenames?.length) {
                    Text('附件 · ' + m.filenames.join('、')).fontSize(13).maxLines(3)
                      .textOverflow({ overflow: TextOverflow.Ellipsis }).fontColor($r('app.color.accent'))
                  }
                  Text(m.content).fontSize(16).lineHeight(25).fontColor($r('app.color.ink')).copyOption(CopyOptions.LocalDevice)
                }.alignItems(HorizontalAlign.Start).constraintSize({ maxWidth: '90%' })
                  .backgroundColor($r('app.color.tint'))
                  .borderRadius({ topLeft: 21, topRight: 21, bottomLeft: 21, bottomRight: 5 })
                  .padding({ left: 16, right: 16, top: 11, bottom: 11 })
              }.width('100%').justifyContent(FlexAlign.End)
            } else {
              Column({ space: 9 }) {
                Row({ space: 8 }) {
                  this.brand(26)
                  Text(m.modelName || '轻聊').fontSize(14).fontWeight(FontWeight.Medium).layoutWeight(1)
                    .maxLines(1).textOverflow({ overflow: TextOverflow.Ellipsis }).fontColor($r('app.color.accent'))
                  if (m.effort) {
                    Text('思考 · ' + effortTitle(m.effort)).fontSize(12).fontColor($r('app.color.muted'))
                  }
                }.width('100%')
                if (m.firstTextMs !== undefined) {
                  if (this.summariesOn && m.summary) {
                    SummaryView({ value: m.summary, elapsed: m.firstTextMs })
                  } else {
                    Text('首字用时 ' + elapsedLabel(m.firstTextMs)).fontSize(12).fontColor($r('app.color.muted'))
                  }
                }
                ReplyView({ value: m.content })
                Row({ space: 6 }) {
                  CopyText({ value: m.content, label: '复制原文' })
                  Blank()
                  if (m.usage) {
                    Text('输出 ' + compactCount(m.usage.output_tokens) + ' tokens').fontSize(12)
                      .fontColor($r('app.color.muted'))
                  }
                }.width('100%')
              }.width('100%').alignItems(HorizontalAlign.Start)
            }
          }, (_m: Message, index: number) => this.currentId + ':' + index.toString())
          if (this.task === 'send') {
            Column({ space: 10 }) {
              Row({ space: 8 }) {
                this.brand(26)
                Text(this.partial ? '正在回答' : (this.liveSummary ? '正在思考' : '等待回答') +
                  ' · ' + Math.floor(this.elapsedMs/1000) + ' 秒').fontSize(14).fontColor($r('app.color.accent'))
                LoadingProgress().color($r('app.color.accent')).width(16).height(16)
              }
              if (this.summariesOn && this.liveSummary) {
                SummaryView({ value: this.liveSummary, elapsed: this.elapsedMs, live: true, waiting: !this.partial })
              }
              ReplyView({ value: this.partial })
            }.width('100%').alignItems(HorizontalAlign.Start)
          }
        }.width('100%').padding({ left: 18, right: 18, top: 18, bottom: 12 })
      }.width('100%').height('100%').align(Alignment.Top)
        .onTouch((event: TouchEvent) => { if (event.type === TouchType.Move) this.follow = false; })
        .onReachEnd(() => { this.follow = true; })
      if (!this.follow) {
        Button({ type: ButtonType.Circle }) {
          Image($r('app.media.arrow_send')).width(20).height(20).rotate({ angle: 180 })
            .fillColor($r('app.color.accent'))
        }.width(42).height(42).margin(12).accessibilityText('回到底部')
          .backgroundColor($r('app.color.card')).border({ width: 1, color: $r('app.color.line') })
          .onClick(() => { this.follow = true; this.bottom(); })
      }
    }.width('100%').layoutWeight(1)
  }

  @Builder
  private fileStrip() {
    Scroll() {
      Row({ space: 8 }) {
        ForEach(this.files, (file: Attachment) => {
          Row({ space: 8 }) {
            if (file.mime.startsWith('image/')) {
              Image(file.data).width(46).height(46).objectFit(ImageFit.Cover).borderRadius(10)
            } else {
              Text('文档').fontSize(13).fontColor($r('app.color.accent')).padding(7)
                .backgroundColor($r('app.color.tint')).borderRadius(9)
            }
            Column({ space: 4 }) {
              Text(file.name).fontSize(14).maxLines(1).textOverflow({ overflow: TextOverflow.Ellipsis })
                .fontColor($r('app.color.ink')).width(112)
              Text(fileSize(file.bytes)).fontSize(12).fontColor($r('app.color.muted'))
            }.alignItems(HorizontalAlign.Start)
            Button('×').width(36).height(36).padding(0).fontSize(22)
              .accessibilityText('移除' + file.name).enabled(!this.task)
              .backgroundColor(Color.Transparent).fontColor($r('app.color.muted'))
              .onClick(() => { this.files = this.files.filter((item: Attachment) => item.id !== file.id); })
          }.padding(7).borderRadius(14).backgroundColor($r('app.color.card'))
        }, (item: Attachment) => item.id)
      }
    }.width('100%').align(Alignment.Start).scrollable(ScrollDirection.Horizontal).scrollBar(BarState.Off)
  }

  @Builder
  private actions() {
    if (this.panel === 'effort' && this.models.length) {
      Column({ space: 8 }) {
        Row({ space: 10 }) {
          Column({ space: 4 }) {
            Text('思考摘要').fontSize(16).fontWeight(FontWeight.Medium).fontColor($r('app.color.ink'))
            Text(!this.summariesOn ? '已隐藏历史摘要，新消息不请求摘要。' :
              !canSummarize(this.models[this.selected], this.effort) || this.rejectionList.includes(this.models[this.selected].slug) ?
                '当前模型或档位暂不提供摘要。' : '有摘要时实时显示，随对话保存在本机。')
              .fontSize(12).lineHeight(18).fontColor($r('app.color.muted'))
          }.alignItems(HorizontalAlign.Start).layoutWeight(1)
          Button(this.summariesOn ? '已开启' : '已关闭').fontSize(14).height(34)
            .fontColor(this.summariesOn ? $r('app.color.paper') : $r('app.color.accent'))
            .backgroundColor(this.summariesOn ? $r('app.color.accent') : $r('app.color.tint'))
            .enabled(!this.task).accessibilityText(this.summariesOn ? '关闭思考摘要' : '开启思考摘要')
            .onClick(() => { this.toggleSummary(); })
        }.width('100%')
        Divider().color($r('app.color.line'))
        Text(this.choices.length ? '思考等级越高，通常耗时更长、用量更多。' : '当前模型使用默认思考等级。')
          .fontColor($r('app.color.muted')).fontSize(13)
        Flex({ wrap: FlexWrap.Wrap }) {
          ForEach([''].concat(this.choices), (value: string) => {
            Button(value ? effortTitle(value) : defaultTitle(this.models[this.selected]))
              .fontSize(15).height(38).margin({ right: 6, bottom: 6 }).enabled(!this.task)
              .backgroundColor(this.effort === value ? $r('app.color.accent') : $r('app.color.tint'))
              .fontColor(this.effort === value ? $r('app.color.paper') : $r('app.color.accent'))
              .onClick(() => { this.setEffort(value); })
          }, (value: string) => 'option-' + value)
        }.width('100%')
      }.width('100%').alignItems(HorizontalAlign.Start).padding(12)
        .backgroundColor($r('app.color.card')).borderRadius(18)
    } else if (this.panel === 'add') {
      Column({ space: 10 }) {
        Row({ space: 8 }) {
          ForEach(['拍照', '相册', '文件'], (name: string, index: number) => {
            Button(name).layoutWeight(1).height(42).fontSize(16)
              .backgroundColor($r('app.color.tint')).fontColor($r('app.color.accent'))
              .onClick(() => { this.attach(index === 0 ? 'camera' : index === 1 ? 'album' : 'file'); })
          })
        }.width('100%')
        Text('最多 4 个，共 12 MB。仅本次发送原件，记录只保留文件名。')
          .fontSize(12).fontColor($r('app.color.muted'))
      }.padding(12).borderRadius(18).backgroundColor($r('app.color.card')).width('100%')
    }
  }

  @Builder
  private composer() {
    Column({ space: 6 }) {
      this.notice()
      if (this.task === 'login') {
        Button('取消授权').onClick(() => { this.auth.cancel(); })
      }
      this.actions()
      if (this.files.length) {
        this.fileStrip()
      }
      if (this.panel === 'context') {
        ContextDetails({ info: contextInfo(this.messages, this.draft, this.files.length, this.partial,
          this.models[this.selected]) })
      }
      Column({ space: 2 }) {
        TextArea({ text: this.draft, placeholder: this.files.length ? '想问什么？' : '输入消息，或添加附件' })
          .width('100%').maxLines(5).maxLength(32000).padding({ left: 10, right: 10, top: 9, bottom: 8 })
          .fontSize(16).fontColor($r('app.color.ink')).placeholderColor($r('app.color.muted'))
          .backgroundColor(Color.Transparent).enabled(!this.task)
          .onFocus(() => { if (this.panel !== 'context') this.panel = ''; })
          .onChange((s: string) => { this.draft = s; })
        Row({ space: 7 }) {
          Button({ type: ButtonType.Circle }) {
            Image($r('app.media.attach_plus')).width(22).height(22).fillColor($r('app.color.ink'))
              .rotate({ angle: this.panel === 'add' ? 45 : 0 })
          }.width(38).height(38).backgroundColor($r('app.color.paper')).border({ width: 1, color: $r('app.color.line') })
            .enabled(!this.task && this.models.length > 0).accessibilityText('添加附件')
            .onClick(() => { this.togglePanel('add'); })
          Button('思考 · ' + effortTitle(this.effort) + '  ▾')
            .fontSize(14).height(36).padding({ left: 12, right: 12 }).flexShrink(1)
            .fontColor($r('app.color.accent')).backgroundColor($r('app.color.tint'))
            .enabled(!this.task && this.models.length > 0).onClick(() => { this.togglePanel('effort'); })
          Blank()
          if (this.task === 'send') {
            Button({ type: ButtonType.Circle }) {
              Row().width(14).height(14).borderRadius(3).backgroundColor(Color.White)
            }.width(40).height(40).backgroundColor('#105E50').accessibilityText('停止生成')
              .onClick(() => { this.stop(); })
          } else {
            Button({ type: ButtonType.Circle }) {
              Image($r('app.media.arrow_send')).width(23).height(23).fillColor(Color.White)
            }.width(40).height(40).backgroundColor('#105E50').accessibilityText('发送')
              .enabled(!this.task && (!!this.draft.trim() || this.files.length > 0) && this.models.length > 0 && !this.unsaved)
              .onClick(() => { this.send(); })
          }
        }.width('100%')
      }.width('100%').padding(9).borderRadius(24).backgroundColor($r('app.color.card'))
        .border({ width: 1, color: $r('app.color.line') })
      Row({ space: 6 }) {
        Row() {
          ContextBadge({ info: contextInfo(this.messages, this.draft, this.files.length, this.partial,
            this.models[this.selected]) })
        }.height(32).layoutWeight(1).onClick(() => { this.togglePanel('context'); })
        Text('管理用量').fontSize(13).fontColor($r('app.color.accent')).padding(6).onClick(() => { this.usage(); })
      }.width('100%').padding({ left: 8, right: 2 })
    }.padding({ left: 13, right: 13, bottom: 4 }).width('100%')
  }

  build() {
    Column() {
      if (this.page === 'login') {
        this.login()
      } else {
        this.top()
        if (this.page === 'history') {
          this.history()
        } else if (this.page === 'models') {
          this.picker()
        } else {
          if (this.messages.length) {
            this.transcript()
          } else {
            this.empty()
          }
          this.composer()
        }
      }
    }.width('100%').height('100%').backgroundColor($r('app.color.paper'))
  }
}

@Component
struct SummaryView {
  @Prop value: string = '';
  @Prop elapsed: number = 0;
  @Prop live: boolean = false;
  @Prop waiting: boolean = false;
  @State private expanded: boolean = false;

  aboutToAppear(): void {
    this.expanded = this.live;
  }

  build() {
    Column() {
      Row({ space: 8 }) {
        Row().width(4).height(15).borderRadius(2).backgroundColor($r('app.color.accent'))
        Text('思考摘要').fontWeight(FontWeight.Medium).fontSize(14).fontColor($r('app.color.accent'))
        if (!this.waiting) {
          Text('首字用时 ' + elapsedLabel(this.elapsed)).fontSize(12).fontColor($r('app.color.muted'))
            .maxLines(1).textOverflow({ overflow: TextOverflow.Ellipsis }).flexShrink(1)
        }
        Blank()
        Image($r('app.media.fold_down')).width(16).height(16).fillColor($r('app.color.accent'))
          .rotate({ angle: this.expanded ? 180 : 0 })
      }.width('100%').height(44).padding({ left: 13, right: 13 })
        .accessibilityText(this.expanded ? '收起思考摘要' : '展开思考摘要')
        .onClick(() => { this.expanded = !this.expanded; })
      if (this.expanded) {
        Column() {
          ReplyView({ value: this.value })
        }.width('100%').padding({ left: 14, right: 14, bottom: 14 })
      }
    }.width('100%').borderRadius(15).backgroundColor($r('app.color.card'))
      .border({ width: 1, color: $r('app.color.line') })
  }
}

@Component
struct ContextBadge {
  @Prop info: ContextInfo;

  build() {
    Row({ space: 6 }) {
      Progress({ value: Math.min(this.info.characters, TEXT_LIMIT), total: TEXT_LIMIT, type: ProgressType.Ring })
        .width(16).height(16).style({ strokeWidth: 3 }).backgroundColor($r('app.color.line'))
        .color(this.info.omitted || this.info.characters > TEXT_LIMIT * 0.9 ? $r('app.color.warn') : $r('app.color.accent'))
        .accessibilityText('文本长度占本机发送上限的比例')
      Text('上下文 ≈ ' + compactCount(this.info.tokens) + ' tokens' +
        (this.info.files ? ' + 附件' : '') + (this.info.omitted ? ' · 已省略 ' + this.info.omitted + ' 轮' : ''))
        .fontSize(12).fontColor(this.info.omitted ? $r('app.color.warn') : $r('app.color.muted'))
        .maxLines(1).textOverflow({ overflow: TextOverflow.Ellipsis }).flexShrink(1)
      Image($r('app.media.fold_down')).width(13).height(13).fillColor($r('app.color.muted'))
    }.width('100%')
  }
}

@Component
struct ContextDetails {
  @Prop info: ContextInfo;

  build() {
    Column({ space: 6 }) {
      Row() {
        Text('文本上下文').fontSize(15).fontWeight(FontWeight.Bold).fontColor($r('app.color.ink'))
        Blank()
        Text('≈ ' + this.info.tokens + (this.info.window ? ' / ' + this.info.window : '') + ' tokens')
          .fontSize(14).fontColor($r('app.color.accent'))
      }.width('100%')
      Text('带入 ' + this.info.pairs + ' / ' + TURN_LIMIT + ' 轮历史  ·  输入 ' +
        this.info.characters + ' / ' + TEXT_LIMIT + ' 字符').fontSize(13).fontColor($r('app.color.ink'))
      Progress({ value: this.info.characters, total: TEXT_LIMIT, type: ProgressType.Linear })
        .width('100%').color($r('app.color.accent')).backgroundColor($r('app.color.line'))
      if (this.info.omitted) {
        Text('已省略最早 ' + this.info.omitted + ' 轮，仍保留在本机。').fontSize(13).fontColor($r('app.color.warn'))
      }
      if (this.info.liveOutput) {
        Text('正在生成 · 估算已包含约 ' + this.info.liveOutput + ' 个输出 tokens')
          .fontSize(13).fontColor($r('app.color.accent'))
      }
      if (this.info.usage) {
        Text('上轮实测 · 输入 ' + this.info.usage.input_tokens + '，输出 ' + this.info.usage.output_tokens + ' tokens')
          .fontSize(13).fontColor($r('app.color.ink'))
      }
      Text('圆环表示输入字符占比。估算不含附件、系统提示和隐藏推理。' +
        (this.info.window ? '分母为模型报告的窗口大小。' : '模型未报告窗口大小。'))
        .fontSize(12).lineHeight(18).fontColor($r('app.color.muted'))
    }.width('100%').alignItems(HorizontalAlign.Start).padding(14).backgroundColor($r('app.color.card'))
      .borderRadius(18).border({ width: 1, color: $r('app.color.line') })
  }
}
