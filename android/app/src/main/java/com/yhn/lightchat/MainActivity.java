package com.yhn.lightchat;

import static android.view.ViewGroup.LayoutParams.*;

import static com.yhn.lightchat.Protocol.*;

import android.app.*;
import android.content.*;
import android.content.res.Configuration;
import android.graphics.*;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.text.*;
import android.view.*;
import android.widget.*;

import org.json.*;

import java.util.*;
import java.util.concurrent.*;

public final class MainActivity extends Ui {
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    Api api;
    Api.Task task;
    private SyncPanel sync;
    private List<Model> models = Collections.emptyList();
    private Model model;
    JSONObject library;
    private JSONObject thread;
    private JSONArray threads;
    private String status = "", error = "", draft = "", liveText = "", liveSummary = "";
    private long editorVersion;
    private boolean generating, expanded, follow = true;
    private int visible = 6;
    private long started;
    private final List<FilePart> files = new ArrayList<>();
    private Uri capture;
    private EditText editor;
    private TextView counter, sendButton, pending;
    private LinearLayout notes;
    private Rich.Reply preview, summaryPreview;
    private String displayedSummary = "";
    private String liveStage = "";
    private JSONArray liveCitations = new JSONArray();
    private LinearLayout liveSources;
    private ScrollView scroll;
    private final Rich rich = new Rich(this);
    private final OfficePanel office = new OfficePanel(this);
    private final PythonPanel python = new PythonPanel(this);
    private Runnable ticker;

    @Override
    public void onCreate(Bundle state) {
        super.onCreate(state);
        sync = new SyncPanel(this);
        if (state != null) capture = state.getParcelable("photo");
        theme();
        init();
    }

    @Override
    public void onStart() {
        super.onStart();
        sync.automatic(false);
    }

    @Override
    public void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putParcelable("photo", capture);
    }

    @Override
    public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        refreshAppearance();
    }

    void refreshAppearance() {
        int y = scroll == null ? 0 : scroll.getScrollY();
        boolean keepReading = model != null && !follow;
        int cursor = editor == null ? -1 : editor.getSelectionStart();
        theme();
        draw();
        if (editor != null && cursor >= 0) editor.setSelection(Math.min(cursor, editor.length()));
        if (keepReading) {
            follow = false;
            ScrollView target = scroll;
            target.post(
                    () -> {
                        if (target == scroll) target.scrollTo(0, y);
                    });
        }
    }

    void appearanceMenu() {
        chooseAppearance(this::refreshAppearance);
    }

    @Override
    public void onDestroy() {
        python.reset();
        sync.close();
        if (task != null) task.cancel();
        if (ticker != null) root.removeCallbacks(ticker);
        worker.shutdown();
        super.onDestroy();
    }

    interface Job {
        Runnable perform(Api.Task t) throws Exception;
    }

    void job(String message, Job work) {
        if (task != null) return;
        Api.Task t = new Api.Task();
        task = t;
        status = message;
        error = "";
        draw();
        worker.execute(
                () -> {
                    try {
                        Runnable finish = work.perform(t);
                        runOnUiThread(
                                () -> {
                                    if (isDestroyed() || task != t) return;
                                    task = null;
                                    status = "";
                                    if (t.cancelled && generating) {
                                        generating = false;
                                        draw();
                                        return;
                                    }
                                    finish.run();
                                });
                    } catch (Exception | OutOfMemoryError ex) {
                        runOnUiThread(
                                () -> {
                                    if (isDestroyed() || task != t) return;
                                    task = null;
                                    status = "";
                                    generating = false;
                                    error =
                                            t.cancelled
                                                    ? ""
                                                    : ex instanceof Api.Problem
                                                            ? ex.getMessage()
                                                            : ex
                                                                            instanceof
                                                                            java.net
                                                                                    .SocketTimeoutException
                                                                    ? "等待超时，请检查网络或重新授权"
                                                                    : ex
                                                                                    instanceof
                                                                                    java.security
                                                                                            .GeneralSecurityException
                                                                            ? "身份或本地密钥验证失败，请检查系统时间和账号"
                                                                            : ex
                                                                                            instanceof
                                                                                            OutOfMemoryError
                                                                                    ? "可用内存不足，请减少附件"
                                                                                    : ex
                                                                                                    instanceof
                                                                                                    JSONException
                                                                                            ? "未能解析数据，请重试"
                                                                                            : message
                                                                                                    + "未完成，请检查网络、文件或账号授权";
                                    draw();
                                    if (model != null && !error.isEmpty()) say(error);
                                });
                    }
                });
    }

    void cancel() {
        if (task != null) {
            task.cancel();
            status = "正在停止";
        }
    }

    void init() {
        job(
                "打开轻聊",
                t -> {
                    Api service = new Api(new Vault(getApplicationContext()));
                    return () -> {
                        api = service;
                        if (api.logged()) load();
                        else draw();
                    };
                });
    }

    void login(boolean reuse) {
        job(
                "等待浏览器授权",
                t -> {
                    api.login(
                            t,
                            reuse,
                            url ->
                                    runOnUiThread(
                                            () -> {
                                                if (task != t || t.cancelled || isDestroyed())
                                                    return;
                                                try {
                                                    open(url);
                                                } catch (ActivityNotFoundException ex) {
                                                    say("请先启用系统浏览器");
                                                    t.cancel();
                                                }
                                            }),
                            () ->
                                    runOnUiThread(
                                            () -> {
                                                if (task == t && !t.cancelled && !isDestroyed()) {
                                                    status = "已收到回调，正在验证身份";
                                                    draw();
                                                }
                                            }));
                    return this::load;
                });
    }

    void open(String url) {
        startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
    }

    String libraryId() {
        return "threads:" + api.owner() + ":" + api.account.optString("sub");
    }

    void applyLibrary(JSONObject data) {
        String oldTip = ChatSync.tip(thread);
        library = data;
        threads = data.optJSONArray("threads");
        thread = null;
        for (int i = 0; i < threads.length(); i++) {
            JSONObject item = threads.optJSONObject(i);
            if (ChatSync.contains(item, oldTip)) {
                thread = item;
                break;
            }
        }
        draw();
    }

    boolean editing() {
        return !draft.isEmpty() || !files.isEmpty();
    }

    void acceptBackgroundSync(JSONObject copy) throws JSONException {
        if (threads.toString().equals(copy.getJSONArray("threads").toString())) {
            // No visual changes. Keep cursor, scroll position and any open dialogs.
            library.put(SyncFiles.CONFIG, copy.getJSONObject(SyncFiles.CONFIG));
            library.put("removedTurns", copy.optJSONObject("removedTurns"));
        } else {
            if (editing() || (thread != null && !follow)) {
                say("其他设备的记录有更新，请在聊天同步中点「立即同步」");
                return;
            }
            applyLibrary(copy);
        }
        persist();
    }

    void load() {
        job(
                "加载模型",
                t -> {
                    JSONObject data = api.vault.read(libraryId());
                    if (!data.has("threads")) data.put("threads", new JSONArray());
                    if (ChatSync.prepare(data)) api.vault.save(libraryId(), data);
                    JSONArray list = data.getJSONArray("threads");
                    List<Model> available = api.models(t);
                    return () -> {
                        library = data;
                        threads = list;
                        models = available;
                        model = models.get(0);
                        for (Model m : models)
                            if (m.slug.equals(library.optString("model"))) model = m;
                        draw();
                        processFiles();
                        sync.automatic(true);
                    };
                });
    }

    void persist() {
        String id = libraryId(), snapshot = library.toString();
        worker.execute(
                () -> {
                    try {
                        api.vault.save(id, new JSONObject(snapshot));
                    } catch (Exception e) {
                        runOnUiThread(
                                () -> {
                                    if (!isDestroyed()) say("本机保存失败，请先复制重要内容");
                                });
                    }
                });
    }

    void setting(String key, Object value) {
        try {
            library.put(key, value);
            persist();
        } catch (JSONException e) {
            say("无法保存偏好");
        }
    }

    void logout() {
        if (busy()) return;
        dialog("退出当前账号？")
                .setMessage("会清除本机登录凭据和当前草稿，保留此账号的加密对话。")
                .setNegativeButton("取消", null)
                .setPositiveButton(
                        "退出",
                        (d, i) -> {
                            job(
                                    "退出登录",
                                    t -> {
                                        boolean revoked = api.logout(t);
                                        return () -> {
                                            python.reset();
                                            sync.reset();
                                            library = null;
                                            threads = null;
                                            thread = null;
                                            model = null;
                                            draft = "";
                                            files.clear();
                                            models = Collections.emptyList();
                                            if (!revoked)
                                                say("已退出本机。未确认远程撤销，如有需要请在 ChatGPT 中管理授权。");
                                            draw();
                                        };
                                    });
                        })
                .show();
    }

    boolean busy() {
        if (task == null) return false;
        say("请先完成或停止当前操作");
        return true;
    }

    void draw() {
        root.removeAllViews();
        preview = summaryPreview = null;
        notes = null;
        displayedSummary = "";
        editor = null;
        editorVersion++;
        if (model == null) {
            welcome();
            return;
        }
        LinearLayout layout = row();
        root.addView(layout, MATCH_PARENT, MATCH_PARENT);
        if (wide) layout.addView(sidebar(null), dp(Appearance.SIDEBAR), MATCH_PARENT);
        LinearLayout main = col();
        layout.addView(main, new LinearLayout.LayoutParams(0, MATCH_PARENT, 1));
        LinearLayout top = row();
        // Anchor navigation to the pane edges, independent of the reading column.
        pad(top, Appearance.TOOLBAR_EDGE, 6);
        if (wide) {
            slot(top, action("外观", accent, soft, this::appearanceMenu));
        } else {
            TextView history = link("☰", this::history);
            history.setContentDescription("历史对话与外观");
            history.setTextSize(21);
            history.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            slot(top, history);
        }
        TextView pick = link(model.name + "  ▾", this::pickModel);
        pad(pick, 4, 6);
        pick.setTextSize(appearance.compact ? 16 : 18);
        pick.setTextColor(ink);
        flex(top, pick);
        slot(top, action(appearance.compact ? "新建" : "＋ 新建", accent, tint, () -> switchTo(null)));
        full(main, top);
        divider(main);
        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout body = col();
        body.addOnLayoutChangeListener(
                (v, l, t, r, b, ol, ot, or, ob) -> {
                    if (generating && follow && b - t != ob - ot && v.getParent() == scroll)
                        bottom();
                });
        pad(body, gutter(), 14);
        scroll.addView(body, MATCH_PARENT, WRAP_CONTENT);
        flex(main, scroll);
        follow = thread != null || generating;
        scroll.setOnScrollChangeListener(
                (v, x, y, oldX, oldY) -> {
                    if (y < oldY) follow = false;
                    if (body.getHeight() - y - v.getHeight() < dp(75)) follow = true;
                });
        scroll.addOnLayoutChangeListener(
                (v, l, t, r, b, ol, ot, or, ob) -> {
                    if (v == scroll && follow && b - t != ob - ot) bottom();
                });
        if (thread == null && !generating) empty(body);
        else conversation(body);
        if (generating) live(body);
        else if (task != null) full(body, label(status + "…", 14, accent));
        if (!error.isEmpty()) {
            full(body, label(error, 14, appearance.warning));
            gap(body, 6);
        }
        composer(main);
        bottom();
    }

    void bottom() {
        ScrollView target = scroll;
        target.post(
                () -> {
                    if (follow && target == scroll)
                        target.scrollTo(0, target.getChildAt(0).getHeight());
                });
    }

    ImageView logo(int n) {
        ImageView img = new ImageView(this);
        img.setImageResource(R.drawable.brand);
        img.setLayoutParams(new LinearLayout.LayoutParams(dp(n), dp(n)));
        return img;
    }

    void welcome() {
        ScrollView s = new ScrollView(this);
        s.setFillViewport(true);
        root.addView(s, MATCH_PARENT, MATCH_PARENT);
        LinearLayout p = col();
        p.setGravity(Gravity.CENTER);
        pad(p, Math.max(28, (width() - 410) / 2), 35);
        s.addView(p);
        p.addView(logo(78));
        gap(p, 18);
        center(p, bold("轻聊", 32, ink));
        gap(p, 6);
        center(p, label("在你的设备上，与 ChatGPT 对话", 16, muted));
        gap(p, 32);
        if (!error.isEmpty()) {
            center(p, label(error, 15, appearance.warning));
            gap(p, 12);
        }
        if (task != null) {
            ProgressBar progress = new ProgressBar(this);
            progress.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(accent));
            p.addView(progress, dp(36), dp(36));
            gap(p, 16);
            center(p, bold(status + "…", 17, accent));
            if (status.contains("授权")) {
                gap(p, 10);
                center(p, label("在系统浏览器中确认授权，完成后请切回轻聊。", 15, muted));
            }
            if (api != null) p.addView(link("取消", this::cancel));
        } else if (api == null) full(p, primary("重新打开", this::init));
        else if (api.logged()) {
            full(p, primary("重新加载模型", this::load));
            full(p, link("退出登录", this::logout));
        } else {
            boolean reuse = !api.owner().isEmpty();
            full(p, primary(reuse ? "继续使用 " + api.email() : "使用 ChatGPT 登录", () -> login(reuse)));
            if (reuse) full(p, link("使用其他账号", () -> login(false)));
        }
        gap(p, 26);
        TextView hint =
                label(
                        "轻聊是独立开发的非官方客户端。授权使用系统浏览器，提问和附件直接发送至 OpenAI，可能消耗套餐额度。对话加密保存在本机，不同步网页版历史。",
                        13,
                        muted);
        hint.setLineSpacing(dp(2), 1.25f);
        full(p, hint);
        gap(p, 8);
        full(p, link("外观 · " + appearance.selected.label + "  ▾", this::appearanceMenu));
    }

    void history() {
        AlertDialog d = dialog("对话").create();
        d.setView(sidebar(d));
        d.show();
    }

    LinearLayout sidebar(Dialog d) {
        LinearLayout p = col();
        p.setBackgroundColor(soft);
        pad(p, 14, 12);
        if (d == null) {
            LinearLayout b = row();
            b.addView(logo(34));
            gap(b, 10);
            b.addView(bold("轻聊", 22, ink));
            full(p, b);
            gap(p, 28);
        } else {
            full(
                    p,
                    action(
                            "外观 · " + appearance.selected.label + "  ▾",
                            accent,
                            tint,
                            () -> {
                                d.dismiss();
                                appearanceMenu();
                            }));
            gap(p, 12);
        }
        full(p, bold("最近对话", 14, muted));
        gap(p, 10);
        ScrollView s = new ScrollView(this);
        LinearLayout list = col();
        s.addView(list);
        if (d == null) flex(p, s);
        else
            p.addView(
                    s,
                    MATCH_PARENT,
                    dp(
                            Math.max(
                                    100,
                                    Math.min(
                                            350,
                                            getResources().getConfiguration().screenHeightDp
                                                    - 424))));
        if (threads.length() == 0) full(list, label("发送第一条消息后显示", 14, muted));
        for (int i = 0; i < threads.length(); i++) {
            JSONObject item = threads.optJSONObject(i);
            TextView name =
                    action(
                            item.optString("title"),
                            item == thread ? accent : ink,
                            item == thread ? tint : 0,
                            () -> {
                                if (d != null) d.dismiss();
                                switchTo(item);
                            });
            name.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            name.setOnLongClickListener(
                    v -> {
                        if (busy()) return true;
                        dialog("删除此对话？")
                                .setMessage("将从本机移除。之后合并或同步记录时，删除也会同步到其他设备。")
                                .setNegativeButton("取消", null)
                                .setPositiveButton(
                                        "删除",
                                        (x, pos) -> {
                                            if (d != null) d.dismiss();
                                            if (busy()) return;
                                            if (!isListed(item)) {
                                                say("对话列表已更新，请重新选择");
                                                return;
                                            }
                                            try {
                                                ChatSync.forget(library, item);
                                            } catch (JSONException e) {
                                                say("删除失败，请重试");
                                                return;
                                            }
                                            removeThread(item);
                                            if (item == thread) {
                                                thread = null;
                                                draft = "";
                                                files.clear();
                                            }
                                            persist();
                                            draw();
                                            sync.automatic(true);
                                        })
                                .show();
                        return true;
                    });
            full(list, name);
            gap(list, 5);
        }
        divider(p);
        gap(p, 10);
        TextView email = label(api.email(), 13, muted);
        email.setSingleLine(true);
        email.setEllipsize(TextUtils.TruncateAt.END);
        center(p, email);
        gap(p, 14);
        full(
                p,
                action(
                        "聊天同步",
                        accent,
                        tint,
                        () -> {
                            if (d != null) d.dismiss();
                            sync.show();
                        }));
        full(
                p,
                link(
                        "退出登录",
                        () -> {
                            if (d != null) d.dismiss();
                            logout();
                        }));
        return p;
    }

    boolean isListed(JSONObject item) {
        for (int i = 0; i < threads.length(); i++)
            if (threads.optJSONObject(i) == item) return true;
        return false;
    }

    void removeThread(JSONObject item) {
        for (int i = 0; i < threads.length(); i++)
            if (threads.optJSONObject(i) == item) {
                threads.remove(i);
                return;
            }
    }

    void switchTo(JSONObject item) {
        if (busy()) return;
        if (item != null && !isListed(item)) {
            say("对话列表已更新，请重新选择");
            return;
        }
        if (thread == item && item != null) return;
        Runnable go =
                () -> {
                    thread = item;
                    draft = "";
                    files.clear();
                    visible = 6;
                    error = "";
                    draw();
                };
        if (!draft.isEmpty() || !files.isEmpty())
            dialog("放弃当前草稿？")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("继续", (d, i) -> go.run())
                    .show();
        else go.run();
    }

    void empty(LinearLayout body) {
        body.setGravity(Gravity.CENTER);
        body.addView(logo(55));
        gap(body, 15);
        center(body, bold("今天想聊什么？", 25, ink));
        gap(body, 7);
        center(body, label("可以直接提问，也可以添加图片或文件", 14, muted));
        gap(body, 24);
        for (String text : new String[] {"帮我梳理这份资料的重点", "用一个例子解释这个概念", "帮我检查下面的代码"}) {
            TextView prompt =
                    action(
                            text,
                            accent,
                            soft,
                            () -> {
                                if (editor.isEnabled()) {
                                    editor.append(text + "：");
                                    editor.requestFocus();
                                }
                            });
            android.graphics.drawable.Drawable arrow =
                    getDrawable(R.drawable.prompt_arrow).mutate();
            arrow.setTint(accent);
            prompt.setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, arrow, null);
            prompt.setCompoundDrawablePadding(dp(10));
            prompt.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            prompt.setMaxLines(2);
            pad(prompt, 18, 9);
            prompt.setWidth(dp(appearance.promptWidth));
            body.addView(prompt, WRAP_CONTENT, WRAP_CONTENT);
            gap(body, 8);
        }
    }

    JSONArray messages() {
        return thread == null ? new JSONArray() : thread.optJSONArray("messages");
    }

    void question(LinearLayout p, String q, String names) {
        LinearLayout align = row();
        align.setGravity(Gravity.END);
        TextView t = rich.selectable(q + (names.isEmpty() ? "" : "\n＋ " + names), 16);
        pad(t, 16, 11);
        t.setMaxWidth(dp(Math.min(630, appearance.mainWidth * 84 / 100)));
        t.setBackground(shape(tint, 18, false));
        align.addView(t);
        full(p, align);
        gap(p, 17);
    }

    void conversation(LinearLayout p) {
        JSONArray a = messages();
        if (a.length() > visible) {
            full(
                    p,
                    link(
                            "加载较早的消息",
                            () -> {
                                visible += 6;
                                draw();
                                follow = false;
                            }));
        }
        for (int i = Math.max(0, a.length() - visible); i < a.length(); i++) {
            JSONObject m = a.optJSONObject(i);
            String s = m.optString("content");
            if (i % 2 == 0) {
                question(p, s, m.optString("files"));
                continue;
            }
            LinearLayout head = row();
            head.addView(logo(23));
            gap(head, 8);
            flex(
                    head,
                    bold(
                            m.optString("model") + "  ·  " + elapsed(m.optLong("first")) + "后开始回答",
                            13,
                            muted));
            JSONArray citations = m.optJSONArray("citations");
            String linked = WebSearch.inline(s, citations);
            head.addView(link("复制", () -> copy(linked)));
            full(p, head);
            String webStatus = m.optString("webStatus", "");
            if (!webStatus.isEmpty()) {
                boolean warn = webStatus.contains("未经");
                full(p, label(webStatus, 13, warn ? appearance.warning : muted));
            }
            String summary = m.optString("summary", "");
            if (!summary.isEmpty()) {
                LinearLayout text = col();
                text.setVisibility(View.GONE);
                pad(text, 14, 12);
                text.setBackground(shape(soft, 12, false));
                TextView toggle = link("查看思考摘要  ▾", () -> {});
                toggle.setOnClickListener(
                        v -> {
                            boolean show = text.getVisibility() == View.GONE;
                            if (show && text.getChildCount() == 0) rich.block(text, summary);
                            text.setVisibility(show ? View.VISIBLE : View.GONE);
                            toggle.setText(show ? "收起思考摘要  ▴" : "查看思考摘要  ▾");
                        });
                p.addView(toggle);
                full(p, text);
            }
            gap(p, 6);
            rich.block(p, linked);
            sources(p, citations);
            office.actions(p, s, linked);
            gap(p, 18);
        }
    }

    void sources(LinearLayout p, JSONArray citations) {
        if (citations == null || citations.length() == 0) return;
        Set<String> seen = new LinkedHashSet<>();
        LinearLayout row = row();
        for (int i = 0; i < citations.length(); i++) {
            JSONObject ref = citations.optJSONObject(i);
            if (ref == null) continue;
            String url = ref.optString("url");
            if (!WebSearch.link(url) || !seen.add(url)) continue;
            String title = ref.optString("title", "");
            String host = Uri.parse(url).getHost();
            TextView chip =
                    action(
                            seen.size() + " · " + host + (title.isEmpty() ? "" : "\n" + title),
                            accent,
                            soft,
                            () -> rich.openLink(url));
            chip.setTextSize(13);
            chip.setMaxLines(2);
            chip.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            chip.setMaxWidth(dp(Math.max(120, Math.min(235, appearance.mainWidth - 60))));
            chip.setContentDescription("来源 " + seen.size() + " " + title + " " + host);
            row.addView(chip);
            gap(row, 7);
        }
        if (seen.isEmpty()) return;
        gap(p, 6);
        full(p, bold("参考来源 · " + seen.size(), 13, muted));
        gap(p, 6);
        full(p, sideways(row));
    }

    String elapsed(long ms) {
        return ms < 1000 ? "不到 1 秒" : ms / 1000 + " 秒";
    }

    void live(LinearLayout p) {
        question(p, prompt(), names());
        pending =
                link(
                        "",
                        () -> {
                            expanded = !expanded;
                            updateLive();
                        });
        p.addView(pending);
        notes = col();
        pad(notes, 12, 10);
        notes.setBackground(shape(soft, 14, false));
        full(p, notes);
        LinearLayout answer = col();
        full(p, answer);
        preview = rich.new Reply(answer);
        preview.update(liveText);
        liveSources = col();
        full(p, liveSources);
        sources(liveSources, liveCitations);
        final TextView label = pending;
        ticker =
                new Runnable() {
                    public void run() {
                        if (!generating || pending != label || isDestroyed()) return;
                        updateLive();
                        label.postDelayed(this, 1000);
                    }
                };
        ticker.run();
    }

    void updateLive() {
        if (!generating) return;
        String stage =
                liveText.isEmpty()
                        ? "等待回答 · " + elapsed(SystemClock.elapsedRealtime() - started)
                        : "正在回答";
        if (!liveStage.isEmpty())
            stage =
                    liveStage
                            + " · "
                            + (liveText.isEmpty()
                                    ? elapsed(SystemClock.elapsedRealtime() - started)
                                    : "正在回答");
        if (task != null && task.cancelled) stage = "正在停止";
        pending.setText(
                stage + (liveSummary.isEmpty() ? "" : expanded ? "   收起摘要 ▴" : "   思考摘要 ▾"));
        notes.setVisibility(expanded && !liveSummary.isEmpty() ? View.VISIBLE : View.GONE);
        if (expanded && !displayedSummary.equals(liveSummary)) {
            // Final summary snapshots may replace or reorder previously streamed parts.
            if (summaryPreview == null || !liveSummary.startsWith(displayedSummary)) {
                notes.removeAllViews();
                summaryPreview = rich.new Reply(notes);
            }
            summaryPreview.update(liveSummary);
            displayedSummary = liveSummary;
        }
    }

    String effort() {
        return model.choose(library.optString("effort:" + model.slug));
    }

    void pickModel() {
        if (busy()) return;
        String[] names = new String[models.size()];
        for (int i = 0; i < names.length; i++) names[i] = models.get(i).name;
        dialog("选择模型")
                .setSingleChoiceItems(
                        names,
                        models.indexOf(model),
                        (d, i) -> {
                            d.dismiss();
                            model = models.get(i);
                            setting("model", model.slug);
                            draw();
                        })
                .show();
    }

    void thinking() {
        if (busy()) return;
        ArrayList<String> levels = new ArrayList<>(model.levels);
        levels.add(0, "");
        String[] choices = new String[levels.size() + 1];
        for (int i = 0; i < levels.size(); i++)
            choices[i] = title(levels.get(i)) + (effort().equals(levels.get(i)) ? "   ✓" : "");
        if (!model.defaultLevel.isEmpty())
            choices[0] =
                    "默认（" + title(model.defaultLevel) + "）" + (effort().isEmpty() ? "   ✓" : "");
        boolean enabled = library.optBoolean("summary", true);
        choices[levels.size()] =
                model.summaries ? "思考摘要    " + (enabled ? "已开启，点此关闭" : "已关闭，点此开启") : "此模型不支持思考摘要";
        dialog("思考等级")
                .setItems(
                        choices,
                        (d, i) -> {
                            if (i < levels.size()) setting("effort:" + model.slug, levels.get(i));
                            else if (model.summaries) setting("summary", !enabled);
                            draw();
                        })
                .show();
    }

    WebSearch.Mode searchMode() {
        return WebSearch.Mode.read(library.optString("webMode"));
    }

    void chooseSearch() {
        if (busy()) return;
        WebSearch.Mode current = searchMode();
        String[] choices = {
            "关闭联网 · 不使用搜索工具", "自动联网 · 由模型决定是否搜索", "始终联网 · 每次回答前都要求搜索", "读取网页 · 预览后附加正文"
        };
        choices[current.ordinal()] += "   ✓";
        dialog("联网搜索")
                .setItems(
                        choices,
                        (d, i) -> {
                            if (i == 3) {
                                readPage();
                                return;
                            }
                            WebSearch.Mode mode = WebSearch.Mode.values()[i];
                            setting("webMode", mode.name());
                            if (mode != WebSearch.Mode.OFF && current == WebSearch.Mode.OFF)
                                say("已记住联网设置。搜索受模型和账号权限限制，可能消耗套餐额度。");
                            draw();
                        })
                .setNegativeButton("取消", null)
                .show();
    }

    void composer(LinearLayout parent) {
        LinearLayout c = col();
        pad(c, gutter(), 5);
        LinearLayout panel = col();
        pad(panel, Appearance.INSET, 7);
        panel.setBackground(shape(card, 23, true));
        if (!files.isEmpty() && !generating) {
            LinearLayout chips = row();
            for (FilePart f : files) {
                TextView chip =
                        action(
                                f.book == null
                                        ? f.name + "  ×"
                                        : "表格 · " + f.book.get(f.tab).name + "  ▾",
                                accent,
                                tint,
                                () -> {
                                    if (!busy()) {
                                        if (f.book != null) {
                                            previewBook(f);
                                            return;
                                        }
                                        files.remove(f);
                                        draw();
                                    }
                                });
                chip.setMaxWidth(dp(205));
                chips.addView(chip);
                if (f.book != null) {
                    TextView remove =
                            link(
                                    "×",
                                    () -> {
                                        if (!busy()) {
                                            files.remove(f);
                                            draw();
                                        }
                                    });
                    remove.setContentDescription("移除 " + f.name);
                    chips.addView(remove);
                }
                gap(chips, 5);
            }
            full(panel, sideways(chips));
        }
        editor =
                new EditText(
                        new ContextThemeWrapper(
                                this, dark ? R.style.NightEditor : R.style.LightChat));
        editor.setHint(generating ? "正在生成回复…" : "输入消息，或添加附件");
        editor.setTextColor(ink);
        editor.setHintTextColor(muted);
        editor.setTextSize(16);
        editor.setBackground(null);
        editor.setInputType(
                InputType.TYPE_CLASS_TEXT
                        | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                        | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        editor.setFilters(new InputFilter[] {new InputFilter.LengthFilter(LIMIT)});
        editor.setMaxLines(getResources().getConfiguration().screenHeightDp < 540 ? 2 : 5);
        editor.setMinHeight(dp(44));
        pad(editor, 6, 7);
        editor.setText(generating ? "" : draft);
        editor.setSelection(editor.length());
        editor.setEnabled(task == null);
        full(panel, editor);
        LinearLayout buttons = row();
        TextView plus = action("＋", ink, soft, this::pickFile);
        plus.setTextSize(19);
        plus.setContentDescription("添加附件");
        pad(plus, 0, 5);
        buttons.addView(plus, dp(44), WRAP_CONTENT);
        gap(buttons, 8);
        WebSearch.Mode mode = searchMode();
        TextView web =
                action(
                        "联网 · " + mode.shortName + " ▾",
                        mode == WebSearch.Mode.OFF ? muted : accent,
                        mode == WebSearch.Mode.OFF ? soft : tint,
                        this::chooseSearch);
        web.setContentDescription("联网搜索，" + mode.label);
        TextView level = action("思考 · " + title(effort()) + "  ▾", accent, tint, this::thinking);
        int available =
                appearance.mainWidth
                        - 2 * (gutter() + Appearance.INSET)
                        - appearance.actionWidth
                        - 60;
        int width = Math.max(44, (available - 6) / 2);
        for (TextView chip : new TextView[] {web, level}) {
            chip.setTextSize(appearance.compact ? 13 : 14);
            pad(chip, 6, 5);
            chip.setMaxWidth(dp(Math.min(155, width)));
            if (chip.getPaint().measureText(chip.getText().toString()) > dp(width - 12))
                chip.setText(chip == web ? "联网" + mode.shortName : "思考" + title(effort()));
            if (chip.getPaint().measureText(chip.getText().toString()) > dp(width - 12))
                chip.setText(chip == web ? "网·" + mode.shortName : title(effort()) + " ▾");
            buttons.addView(chip);
            gap(buttons, 6);
        }
        flex(buttons, new Space(this));
        sendButton =
                primary(
                        task == null ? "发送" : "停止",
                        () -> {
                            if (task == null) send();
                            else cancel();
                        });
        slot(buttons, sendButton);
        full(panel, buttons);
        full(c, panel);
        LinearLayout info = row();
        pad(info, Appearance.INSET, 0);
        counter = link("", this::details);
        pad(counter, 6, 5);
        counter.setTextSize(12);
        counter.setTextColor(muted);
        counter.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        flex(info, counter);
        TextView usage =
                link(
                        "管理用量",
                        () -> {
                            try {
                                open("https://chatgpt.com/settings/usage");
                            } catch (ActivityNotFoundException e) {
                                say("请先启用系统浏览器");
                            }
                        });
        usage.setTextSize(appearance.compact ? 12 : 13);
        if (usage.getPaint().measureText("管理用量") > dp(appearance.actionWidth)) {
            usage.setText("用量");
            usage.setContentDescription("管理用量");
        }
        slot(info, usage);
        full(c, info);
        full(parent, c);
        long version = editorVersion;
        editor.addTextChangedListener(
                new TextWatcher() {
                    public void beforeTextChanged(CharSequence s, int a, int b, int n) {}

                    public void onTextChanged(CharSequence s, int a, int b, int n) {
                        if (editorVersion == version && !generating) {
                            draft = s.toString();
                            count();
                        }
                    }

                    public void afterTextChanged(Editable s) {}
                });
        count();
    }

    String prompt() {
        String question = draft.trim();
        if (!question.isEmpty() || files.isEmpty()) return question;
        if (files.size() == 1 && files.get(0).book != null) return "请分析这张表格，概括主要规律和异常值。";
        return files.size() == 1 && files.get(0).page != null ? "请总结这篇网页的要点。" : PROMPT;
    }

    ContextSize size() {
        return new ContextSize(model, messages(), prompt(), files, searchMode());
    }

    void count() {
        ContextSize selected = size();
        int tokens = selected.tokens + estimate(generating ? liveText : "");
        counter.setTextColor(selected.tooLarge || selected.start > 0 ? appearance.warning : muted);
        String text =
                contextLabel(tokens)
                        + (selected.tooLarge ? " · 超限" : selected.start > 0 ? " · 已裁剪" : "");
        counter.setContentDescription(text);
        int room =
                dp(
                        appearance.mainWidth
                                - 2 * (gutter() + Appearance.INSET)
                                - appearance.actionWidth
                                - 12);
        counter.setText(
                counter.getPaint().measureText(text) <= room
                        ? text
                        : "上下文 ≈ "
                                + tokens
                                + (selected.tooLarge
                                        ? " 超限"
                                        : selected.start > 0 ? " 已裁剪" : "  ▾"));
        boolean ok = task != null || !prompt().isEmpty();
        sendButton.setEnabled(ok);
        sendButton.setAlpha(ok ? 1 : .45f);
    }

    String contextLabel(int tokens) {
        return "上下文 ≈ " + tokens + (model.window > 0 ? " / " + model.window : "") + " tokens";
    }

    void details() {
        ContextSize context = size();
        JSONArray a = messages();
        JSONObject usage =
                a.length() > 0 ? a.optJSONObject(a.length() - 1).optJSONObject("usage") : null;
        String stats =
                usage != null
                        ? "\n\n上轮实际用量\n输入 "
                                + usage.optLong("input_tokens")
                                + " · 输出 "
                                + usage.optLong("output_tokens")
                                + " tokens"
                        : "";
        dialog("上下文")
                .setMessage(
                        counter.getContentDescription()
                                + "\n\n本轮文本预算约 "
                                + context.budget
                                + " tokens。"
                                + (model.window > 0 ? "" : "模型未返回窗口大小，暂按 32,768 tokens 估算。")
                                + "\n带入最近 "
                                + ((a.length() - context.start) / 2)
                                + " 轮，省略较早的 "
                                + context.start / 2
                                + " 轮。历史仍保存在本机。"
                                + (context.tooLarge ? "\n当前输入超出预算，请减少正文或附件。" : "")
                                + "\n\n"
                                + "已为回复、启用的搜索及附件预留空间。网页正文和选中表格的发送文本计入估算，图片和其他文件的实际消耗由服务端计算。附件仅随本轮发送。文本另有约"
                                + " 104 万字符的本机上限。"
                                + stats
                                + "\n\n思考摘要仅在模型返回时展示。计时包含网络等待时间。")
                .setPositiveButton("知道了", null)
                .show();
    }

    String names() {
        StringJoiner n = new StringJoiner("、");
        for (FilePart f : files) n.add(f.name);
        return n.toString();
    }

    void send() {
        if (busy() || prompt().isEmpty()) return;
        if (size().tooLarge) {
            details();
            return;
        }
        for (FilePart f : files)
            if (f.image() && !model.vision) {
                say("请切换到支持图片的模型");
                return;
            }
        String text = prompt(), effort = effort(), names = names();
        WebSearch.Mode mode = searchMode();
        boolean summary = library.optBoolean("summary", true);
        JSONArray history = messages();
        List<FilePart> parts = new ArrayList<>(files);
        started = SystemClock.elapsedRealtime();
        liveText = "";
        liveSummary = "";
        liveStage = "";
        liveCitations = new JSONArray();
        expanded = false;
        generating = true;
        job(
                "请求回答",
                t -> {
                    JSONObject request =
                            Protocol.request(model, history, text, parts, effort, summary, mode);
                    Stream s =
                            api.chat(
                                    t,
                                    request,
                                    started,
                                    (answer, reason, ms, stage, refs) ->
                                            runOnUiThread(
                                                    () -> {
                                                        if (task != t
                                                                || t.cancelled
                                                                || isDestroyed()) return;
                                                        liveText = answer;
                                                        liveSummary = reason;
                                                        liveStage = stage;
                                                        if (refs.length()
                                                                != liveCitations.length()) {
                                                            liveCitations = refs;
                                                            liveSources.removeAllViews();
                                                            sources(liveSources, refs);
                                                        }
                                                        preview.update(answer);
                                                        updateLive();
                                                        count();
                                                        bottom();
                                                    }));
                    JSONObject user = obj("role", "user", "content", text, "files", names);
                    JSONObject response =
                            obj(
                                    "role",
                                    "assistant",
                                    "content",
                                    s.text.toString(),
                                    "model",
                                    model.name,
                                    "effort",
                                    effort,
                                    "first",
                                    s.first,
                                    "summary",
                                    s.summary(),
                                    "usage",
                                    s.usage);
                    if (!s.web.result().isEmpty()) response.put("webStatus", s.web.result());
                    JSONArray refs = s.web.citations();
                    if (refs.length() > 0) response.put("citations", refs);
                    JSONObject item =
                            thread != null
                                    ? thread
                                    : obj(
                                            "title",
                                            text.substring(0, Math.min(text.length(), 36))
                                                    .replace('\n', ' '),
                                            "messages",
                                            history);
                    return () -> {
                        history.put(user).put(response);
                        try {
                            ChatSync.stamp(item);
                        } catch (JSONException e) {
                            say("对话同步标记保存失败");
                        }
                        removeThread(item);
                        thread = item;
                        JSONArray updated = new JSONArray().put(item);
                        for (int i = 0; i < threads.length(); i++)
                            updated.put(threads.optJSONObject(i));
                        threads = updated;
                        setting("threads", threads);
                        draft = "";
                        liveText = "";
                        liveSummary = "";
                        liveStage = "";
                        liveCitations = new JSONArray();
                        liveSources = null;
                        files.clear();
                        generating = false;
                        boolean keep = follow;
                        int y = scroll.getScrollY();
                        draw();
                        sync.automatic(true);
                        if (!keep) {
                            follow = false;
                            ScrollView target = scroll;
                            target.post(() -> target.scrollTo(0, y));
                        }
                    };
                });
    }

    static final int CAMERA = 201, PICK = 202;
    static final int FLAGS =
            Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;

    void readPage() {
        if (busy()) return;
        if (files.size() >= 4) {
            say("网页和附件合计最多 4 个");
            return;
        }
        LinearLayout form = col();
        pad(form, 22, 12);
        full(form, label("本机将访问该公开 HTTPS 网页。确认添加后，正文只随本轮提问发送。请勿输入私密链接。", 14, muted));
        gap(form, 10);
        EditText url = new EditText(this);
        url.setTextColor(ink);
        url.setHintTextColor(muted);
        url.setHint("https://…");
        url.setSingleLine(true);
        url.setSaveEnabled(false);
        url.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        java.util.regex.Matcher m =
                java.util.regex.Pattern.compile("https://[^\\s<>，。；！？）】]+").matcher(draft);
        if (m.find()) url.setText(m.group());
        full(form, url);
        dialog("读取网页")
                .setView(form)
                .setNegativeButton("取消", null)
                .setPositiveButton(
                        "读取并预览",
                        (d, i) -> {
                            if (busy()) return;
                            String raw = url.getText().toString().trim();
                            if (!WebSearch.link(raw)) {
                                say("请填写完整的公开 HTTPS 链接");
                                return;
                            }
                            job(
                                    "读取网页",
                                    t -> {
                                        WebPage page = WebPage.read(t, raw);
                                        t.check();
                                        return () -> {
                                            draw();
                                            if (t.cancelled) return;
                                            ScrollView scroll = new ScrollView(this);
                                            TextView text = rich.selectable(page.text, 15);
                                            pad(text, 22, 12);
                                            scroll.addView(text);
                                            dialog(
                                                            page.host
                                                                    + " · "
                                                                    + page.text.length()
                                                                    + " 字符"
                                                                    + (page.cut ? "（已截取）" : ""))
                                                    .setView(scroll)
                                                    .setNegativeButton("取消", null)
                                                    .setPositiveButton(
                                                            "添加到消息",
                                                            (x, n) -> {
                                                                if (busy()) return;
                                                                FilePart file = page.attachment();
                                                                int total = file.bytes.length;
                                                                for (FilePart old : files)
                                                                    total += old.size;
                                                                if (total > MAX
                                                                        || files.size() >= 4) {
                                                                    say("附件合计最多 4 个、12 MiB");
                                                                    return;
                                                                }
                                                                files.add(file);
                                                                draw();
                                                            })
                                                    .show();
                                        };
                                    });
                        })
                .show();
    }

    void openPython(String code) {
        python.open(code);
    }

    void savePython(String extension, String value) {
        office.save(
                extension,
                "text/plain",
                out -> out.write(value.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
    }

    void pickFile() {
        if (busy()) return;
        dialog("工具与附件 · 附件合计最多 12 MB")
                .setItems(
                        new String[] {"拍照", "选择图片", "选择文件 / Excel", "读取网页", "Python 运行器"},
                        (d, i) -> {
                            if (i == 4) {
                                openPython(null);
                                return;
                            }
                            if (files.size() >= 4) {
                                say("每次最多添加 4 个附件");
                                return;
                            }
                            if (i == 3) {
                                readPage();
                                return;
                            }
                            try {
                                if (i == 0) {
                                    capture = CaptureProvider.create(this);
                                    Intent camera = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
                                    camera.putExtra(MediaStore.EXTRA_OUTPUT, capture);
                                    camera.addFlags(FLAGS);
                                    camera.setClipData(ClipData.newRawUri("photo", capture));
                                    startActivityForResult(camera, CAMERA);
                                } else {
                                    Intent pick =
                                            new Intent(Intent.ACTION_OPEN_DOCUMENT)
                                                    .addCategory(Intent.CATEGORY_OPENABLE);
                                    pick.setType(i == 1 ? "image/*" : "*/*");
                                    pick.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                                    startActivityForResult(pick, PICK);
                                }
                            } catch (Exception e) {
                                cleanup(capture);
                                capture = null;
                                say("无法启动相机或文件选择器");
                            }
                        })
                .show();
    }

    void cleanup(Uri photo) {
        if (photo == null) return;
        revokeUriPermission(photo, FLAGS);
        CaptureProvider.file(this, photo).delete();
    }

    private final ArrayList<Uri> returning = new ArrayList<>();
    private boolean returningPhoto;

    @Override
    public void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (office.result(request, result, data)) return;
        if (sync.result(request, result, data)) return;
        if (request != CAMERA && request != PICK) return;
        if (result != RESULT_OK) {
            cleanup(capture);
            capture = null;
            return;
        }
        returningPhoto = request == CAMERA;
        if (returningPhoto && capture != null) {
            revokeUriPermission(capture, FLAGS);
            returning.add(capture);
            capture = null;
        } else if (data != null && !returningPhoto) {
            ClipData clips = data.getClipData();
            if (clips != null) {
                for (int i = 0; i < Math.min(5, clips.getItemCount()); i++) {
                    Uri u = clips.getItemAt(i).getUri();
                    if (u != null) returning.add(u);
                }
            } else if (data.getData() != null) returning.add(data.getData());
        }
        processFiles();
    }

    void previewBook(FilePart f) {
        office.show(
                f.book,
                f.tab,
                selected -> {
                    int i = files.indexOf(f);
                    if (i < 0 || busy() || selected == f.tab) return;
                    FilePart next = new FilePart(f.name, f.book, selected, f.size);
                    int total = next.size;
                    for (FilePart item : files) if (item != f) total += item.size;
                    if (total > MAX) {
                        say("附件合计不能超过 12 MiB，已保留原工作表");
                        return;
                    }
                    files.set(i, next);
                    draw();
                });
    }

    void processFiles() {
        if (returning.isEmpty() || task != null || model == null) return;
        ArrayList<Uri> uris = new ArrayList<>(returning);
        returning.clear();
        boolean photo = returningPhoto;
        if (uris.size() + files.size() > 4) {
            if (photo) cleanup(uris.get(0));
            say("每次最多添加 4 个附件");
            return;
        }
        job(
                "读取附件",
                t -> {
                    try {
                        int remaining = MAX;
                        for (FilePart f : files) remaining -= f.size;
                        List<FilePart> result = new ArrayList<>();
                        for (Uri u : uris) {
                            t.check();
                            FilePart f =
                                    Attachments.read(getContentResolver(), u, photo, remaining);
                            remaining -= f.size;
                            result.add(f);
                        }
                        return () -> {
                            if (!t.cancelled) files.addAll(result);
                            draw();
                            if (!t.cancelled)
                                for (FilePart f : result)
                                    if (f.book != null) {
                                        previewBook(f);
                                        break;
                                    }
                        };
                    } finally {
                        if (photo) cleanup(uris.get(0));
                    }
                });
    }
}
