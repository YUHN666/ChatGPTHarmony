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
    private TextView counter, pending;
    private TextView modelButton, webButton, effortButton;
    private ImageButton sendButton, jump;
    private ContextRing ring;
    private Dialog navigation, tools;
    private Motion.Fold notes;
    private LinearLayout liveAnswer;
    private Rich.Reply preview, summaryPreview;
    private String displayedSummary = "";
    private String liveStage = "";
    private JSONArray liveCitations = new JSONArray();
    private LinearLayout liveSources;
    private Motion.Reader scroll;

    private enum Change {
        UPDATE,
        PAGE,
        EARLIER,
        APPEARANCE,
        FILES,
        SEND,
        RECEIVED,
        SYNC
    }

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
        closePanels();
        int previous = bg;
        theme();
        refreshOptions(Change.APPEARANCE);
        Motion.theme(root, previous, bg);
    }

    void appearanceMenu() {
        chooseAppearance(this::refreshAppearance);
    }

    @Override
    public void onDestroy() {
        closePanels();
        python.reset();
        sync.close();
        if (task != null) task.cancel();
        if (ticker != null && pending != null) pending.removeCallbacks(ticker);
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
        draw(generating ? Change.SEND : Change.UPDATE);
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
        draw(Change.SYNC);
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
            if (editing() || navigation != null || (thread != null && !follow)) {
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
                        draw(Change.PAGE);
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
        draw(Change.UPDATE);
    }

    private void draw(Change change) {
        boolean wasBusy = editor != null && !editor.isEnabled();
        if (ticker != null && pending != null) pending.removeCallbacks(ticker);
        ticker = null;
        pending = null;
        liveAnswer = null;
        root.removeAllViews();
        preview = summaryPreview = null;
        notes = null;
        displayedSummary = "";
        editor = null;
        modelButton = webButton = effortButton = null;
        editorVersion++;
        if (model == null) {
            welcome();
            if (change != Change.APPEARANCE) Motion.enter(root.getChildAt(0), 8);
            return;
        }
        LinearLayout layout = row();
        root.addView(layout, MATCH_PARENT, MATCH_PARENT);
        if (wide) layout.addView(sidebar(null), dp(Appearance.SIDEBAR), MATCH_PARENT);
        if (wide && change == Change.SYNC) Motion.changed(layout.getChildAt(0));
        LinearLayout main = col();
        layout.addView(main, new LinearLayout.LayoutParams(0, MATCH_PARENT, 1));
        LinearLayout top = row();
        // Anchor navigation to the pane edges, independent of the reading column.
        pad(top, Appearance.TOOLBAR_EDGE, 4);
        top.addView(
                wide
                        ? icon(R.drawable.ic_theme, "外观", ink, 0, this::appearanceMenu)
                        : icon(R.drawable.ic_menu, "对话与设置", ink, 0, this::history));
        // Equal end buttons and a centered, wrap-content label keep the chevron next to the name.
        LinearLayout middle = row();
        middle.setGravity(Gravity.CENTER);
        modelButton = link("", this::pickModel);
        modelButton.setTextSize(17);
        modelButton.setTextColor(ink);
        modelButton.setCompoundDrawablesRelative(
                null, null, glyph(R.drawable.ic_chevron, muted, 16), null);
        modelButton.setCompoundDrawablePadding(dp(6));
        middle.addView(modelButton, WRAP_CONTENT, WRAP_CONTENT);
        flex(top, middle);
        top.addView(icon(R.drawable.ic_compose, "新建对话", accent, 0, () -> switchTo(null)));
        full(main, top);
        if (thread != null || generating) divider(main);
        FrameLayout reading = new FrameLayout(this);
        scroll = new Motion.Reader(this, () -> follow && generating);
        scroll.setFillViewport(true);
        LinearLayout body = col();
        body.addOnLayoutChangeListener(
                (v, l, t, r, b, ol, ot, or, ob) -> {
                    if (b - t != ob - ot && v.getParent() == scroll) {
                        if (generating && follow && ot != ob) scroll.latest(true, false);
                        updateJump();
                    }
                });
        pad(body, gutter(), 14);
        scroll.addView(body, MATCH_PARENT, WRAP_CONTENT);
        reading.addView(scroll, MATCH_PARENT, MATCH_PARENT);
        jump = icon(R.drawable.ic_down, "回到最新消息", ink, card, () -> scroll.latest(true, true));
        jump.setVisibility(View.GONE);
        jump.setBackground(press(card, 24, true));
        jump.setElevation(dp(3));
        FrameLayout.LayoutParams jumpParams =
                new FrameLayout.LayoutParams(
                        dp(44), dp(44), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        jumpParams.bottomMargin = dp(10);
        reading.addView(jump, jumpParams);
        flex(main, reading);
        follow = thread != null || generating;
        scroll.setOnScrollChangeListener(
                (v, x, y, oldX, oldY) -> {
                    if (v != scroll) return;
                    int gap = body.getHeight() - y - v.getHeight();
                    follow = Appearance.followsLatest(follow, oldY, y, gap, dp(8));
                    if (y < oldY) scroll.interrupt();
                    updateJump();
                });
        scroll.addOnLayoutChangeListener(
                (v, l, t, r, b, ol, ot, or, ob) -> {
                    if (v == scroll && b - t != ob - ot) {
                        if (follow) bottom();
                        updateJump();
                    }
                });
        if (thread == null && !generating) empty(body);
        else conversation(body, change == Change.RECEIVED);
        if (generating) live(body, change == Change.SEND);
        else if (task != null) {
            TextView activity = label(status + "…", 14, accent);
            full(body, activity);
            Motion.enter(activity, 5);
        }
        if (!error.isEmpty()) {
            TextView alert = label(error, 14, appearance.warning);
            full(body, alert);
            if (change == Change.UPDATE) Motion.enter(alert, 5);
            gap(body, 6);
        }
        if (change == Change.PAGE || change == Change.EARLIER)
            Motion.enter(reading, change == Change.EARLIER ? -20 : 26);
        composer(main, change);
        if (wasBusy != (task != null)) Motion.turn(sendButton, task != null);
        bottom();
    }

    void updateJump() {
        boolean show =
                !follow
                        && (thread != null || generating)
                        && scroll.getChildAt(0).getHeight()
                                        - scroll.getScrollY()
                                        - scroll.getHeight()
                                > dp(8);
        Motion.floating(jump, show);
    }

    void bottom() {
        Motion.Reader target = scroll;
        target.post(
                () -> {
                    if (follow && target == scroll) target.latest(false, false);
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
        p.addView(logo(68));
        gap(p, 18);
        center(p, bold("轻聊", 30, ink));
        gap(p, 6);
        center(p, label("用你的 ChatGPT 账号开始对话", 15, muted));
        gap(p, 32);
        if (!error.isEmpty()) {
            TextView alert = label(error, 14, appearance.warning);
            alert.setBackground(shape(card, 14, true));
            pad(alert, 14, 12);
            center(p, alert);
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
                label("请在浏览器中授权使用套餐额度，再返回轻聊。提问和附件直接发送至 OpenAI。对话在本机加密保存，不同步官网历史。", 13, muted);
        hint.setLineSpacing(dp(2), 1.25f);
        center(p, hint);
        gap(p, 8);
        center(p, label("轻聊是独立开发的非官方客户端", 12, muted));
        gap(p, 8);
        full(p, link("外观 · " + appearance.selected.label + "  ▾", this::appearanceMenu));
    }

    void history() {
        if (navigation != null) return;
        FrameLayout host = new FrameLayout(this);
        Panel d =
                surface(
                        Gravity.START | Gravity.TOP,
                        dp(Math.min(340, Math.max(1, width() - 32))),
                        MATCH_PARENT,
                        host);
        host.addView(sidebar(d), MATCH_PARENT, MATCH_PARENT);
        navigation = d;
        d.setOnDismissListener(
                ignored -> {
                    if (navigation == d) navigation = null;
                });
        d.show();
    }

    LinearLayout sidebar(Panel d) {
        LinearLayout footer = col();
        LinearLayout brand = row();
        LinearLayout p =
                new LinearLayout(this) {
                    @Override
                    protected void onMeasure(int w, int h) {
                        // Allow keyboard and short landscape windows to leave a usable result list.
                        int height = MeasureSpec.getSize(h);
                        boolean shortView = height < dp(410);
                        footer.setVisibility(
                                shortView && hasFocus() && findFocus() instanceof EditText
                                        ? GONE
                                        : VISIBLE);
                        brand.setVisibility(height < dp(300) ? GONE : VISIBLE);
                        super.onMeasure(w, h);
                    }
                };
        p.setOrientation(LinearLayout.VERTICAL);
        if (d == null) p.setBackgroundColor(soft);
        else p.setBackground(shape(card, 0, true));
        p.setFocusableInTouchMode(true);
        pad(p, 12, 8);
        gap(brand, 8);
        brand.addView(logo(31));
        gap(brand, 10);
        flex(brand, bold("轻聊", 19, ink));
        if (d != null) {
            brand.addView(
                    icon(
                            R.drawable.ic_theme,
                            "外观 · " + appearance.selected.label,
                            muted,
                            0,
                            () -> d.closeThen(this::appearanceMenu)));
            brand.addView(icon(R.drawable.ic_close, "关闭侧栏", muted, 0, d::dismiss));
        } else brand.setMinimumHeight(dp(48));
        full(p, brand);
        gap(p, 8);
        EditText search =
                new EditText(
                        new ContextThemeWrapper(
                                this, dark ? R.style.NightEditor : R.style.LightChat));
        search.setHint("搜索对话标题");
        search.setSingleLine(true);
        search.setTextSize(14);
        search.setTextColor(ink);
        search.setHintTextColor(muted);
        search.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        search.setSaveEnabled(false);
        search.setBackground(shape(d == null ? card : soft, 14, false));
        search.setCompoundDrawablesRelative(
                glyph(R.drawable.ic_search, muted, 18), null, null, null);
        search.setCompoundDrawablePadding(dp(8));
        search.setMinHeight(dp(44));
        pad(search, 12, 8);
        if (threads.length() > 0) full(p, search);
        TextView recent = bold("最近对话", 13, muted);
        pad(recent, 10, 12);
        full(p, recent);
        ScrollView s = new ScrollView(this);
        LinearLayout list = col();
        s.addView(list);
        flex(p, s);
        TextView noResults = label(threads.length() == 0 ? "还没有对话" : "没有匹配的对话", 14, muted);
        pad(noResults, 10, 8);
        noResults.setVisibility(threads.length() == 0 ? View.VISIBLE : View.GONE);
        full(list, noResults);
        search.addTextChangedListener(
                new TextWatcher() {
                    public void beforeTextChanged(
                            CharSequence value, int start, int count, int after) {}

                    public void afterTextChanged(Editable value) {}

                    public void onTextChanged(
                            CharSequence value, int start, int before, int count) {
                        String query = value.toString().trim().toLowerCase(Locale.ROOT);
                        int found = 0;
                        boolean changed = false;
                        for (int i = 1; i < list.getChildCount(); i++) {
                            TextView title = (TextView) list.getChildAt(i);
                            boolean match =
                                    title.getText()
                                            .toString()
                                            .toLowerCase(Locale.ROOT)
                                            .contains(query);
                            changed |= match != (title.getVisibility() == View.VISIBLE);
                            title.setVisibility(match ? View.VISIBLE : View.GONE);
                            if (match) found++;
                        }
                        noResults.setVisibility(found == 0 ? View.VISIBLE : View.GONE);
                        s.scrollTo(0, 0);
                        if (changed) Motion.changed(s);
                    }
                });
        for (int i = 0; i < threads.length(); i++) {
            JSONObject item = threads.optJSONObject(i);
            TextView name =
                    action(
                            item.optString("title"),
                            item == thread ? accent : ink,
                            item == thread ? tint : 0,
                            () -> {
                                if (d != null) d.closeThen(() -> switchTo(item));
                                else switchTo(item);
                            });
            name.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            name.setTypeface(item == thread ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            name.setBackground(press(item == thread ? tint : 0, 12, false));
            name.setSelected(item == thread);
            name.setTooltipText("长按删除对话");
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
                                            boolean current = item == thread;
                                            removeThread(item);
                                            if (item == thread) {
                                                thread = null;
                                                draft = "";
                                                files.clear();
                                            }
                                            persist();
                                            draw(current ? Change.PAGE : Change.SYNC);
                                            sync.automatic(true);
                                        })
                                .show();
                        return true;
                    });
            full(list, name);
        }
        divider(footer);
        gap(footer, 6);
        full(
                footer,
                menuItem(
                        R.drawable.ic_sync,
                        "聊天同步",
                        () -> {
                            if (d != null) d.closeThen(sync::show);
                            else sync.show();
                        }));
        gap(footer, 4);
        LinearLayout account = row();
        gap(account, 12);
        TextView email = label(api.email(), 13, muted);
        email.setSingleLine(true);
        email.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        flex(account, email);
        account.addView(
                icon(
                        R.drawable.ic_logout,
                        "退出登录",
                        muted,
                        0,
                        () -> {
                            if (d != null) d.closeThen(this::logout);
                            else logout();
                        }));
        full(footer, account);
        full(p, footer);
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
                    draw(Change.PAGE);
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
        body.addView(logo(52));
        gap(body, 16);
        center(body, bold("今天想聊什么？", 24, ink));
        gap(body, 6);
        center(body, label("直接提问，或从下面开始", 14, muted));
        gap(body, 24);
        int[] icons = {R.drawable.ic_summary, R.drawable.ic_idea, R.drawable.ic_code};
        String[] suggestions = {"帮我梳理这份资料的重点", "用一个例子解释这个概念", "帮我检查下面的代码"};
        LinearLayout prompts = col();
        prompts.setBackground(shape(card, 20, true));
        pad(prompts, 6, 5);
        body.addView(prompts, dp(appearance.promptWidth), WRAP_CONTENT);
        for (int i = 0; i < icons.length; i++) {
            String text = suggestions[i];
            TextView prompt =
                    menuItem(
                            icons[i],
                            text,
                            () -> {
                                if (editor.isEnabled()) {
                                    editor.append(text + "：");
                                    editor.requestFocus();
                                    editor.post(
                                            () -> {
                                                if (editor != null && editor.hasFocus())
                                                    getSystemService(
                                                                    android.view.inputmethod
                                                                            .InputMethodManager
                                                                            .class)
                                                            .showSoftInput(
                                                                    editor,
                                                                    android.view.inputmethod
                                                                            .InputMethodManager
                                                                            .SHOW_IMPLICIT);
                                            });
                                }
                            });
            prompt.setCompoundDrawablesRelative(
                    glyph(icons[i], accent, 20),
                    null,
                    glyph(R.drawable.prompt_arrow, muted, 16),
                    null);
            prompt.setMinHeight(dp(54));
            full(prompts, prompt);
            if (i < icons.length - 1) {
                View divider = new View(this);
                divider.setBackgroundColor(line);
                LinearLayout.LayoutParams rule = new LinearLayout.LayoutParams(MATCH_PARENT, 1);
                rule.setMargins(dp(46), 0, dp(12), 0);
                prompts.addView(divider, rule);
            }
        }
    }

    JSONArray messages() {
        return thread == null ? new JSONArray() : thread.optJSONArray("messages");
    }

    View question(LinearLayout p, String q, String names) {
        LinearLayout align = row();
        align.setGravity(Gravity.END);
        int max = dp(Math.min(630, (appearance.mainWidth - 2 * gutter()) * 88 / 100) - 28);
        LinearLayout bubble = col();
        pad(bubble, 14, 10);
        bubble.setBackground(shape(tint, 18, false));
        TextView t = rich.selectable(q, 16);
        t.setMaxWidth(max);
        bubble.addView(t, WRAP_CONTENT, WRAP_CONTENT);
        if (!names.isEmpty()) {
            gap(bubble, 6);
            TextView attachment = rich.selectable(names, 13);
            attachment.setCompoundDrawablesRelative(
                    glyph(R.drawable.ic_folder, accent, 16), null, null, null);
            attachment.setCompoundDrawablePadding(dp(6));
            attachment.setTextColor(accent);
            attachment.setMaxWidth(max);
            bubble.addView(attachment, WRAP_CONTENT, WRAP_CONTENT);
        }
        align.addView(bubble);
        full(p, align);
        gap(p, 17);
        return bubble;
    }

    void conversation(LinearLayout p, boolean received) {
        JSONArray a = messages();
        if (a.length() > visible) {
            full(
                    p,
                    link(
                            "加载较早的消息",
                            () -> {
                                visible += 6;
                                draw(Change.EARLIER);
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
            head.addView(logo(24));
            gap(head, 8);
            TextView modelName = bold(m.optString("model"), 14, ink);
            modelName.setMaxLines(1);
            modelName.setEllipsize(TextUtils.TruncateAt.END);
            flex(head, modelName);
            String time = elapsed(m.optLong("first"));
            TextView timing = label("首字 " + time, 12, muted);
            timing.setMaxWidth(dp(100));
            timing.setSingleLine(true);
            timing.setEllipsize(TextUtils.TruncateAt.END);
            head.addView(timing);
            JSONArray citations = m.optJSONArray("citations");
            String linked = WebSearch.inline(s, citations);
            head.addView(icon(R.drawable.ic_copy, "复制回答", muted, 0, () -> copy(linked)));
            full(p, head);
            if (received && i == a.length() - 1) Motion.changed(head);
            String webStatus = m.optString("webStatus", "");
            if (!webStatus.isEmpty()) {
                boolean warn = webStatus.contains("未经");
                full(p, label(webStatus, 13, warn ? appearance.warning : muted));
            }
            String summary = m.optString("summary", "");
            if (!summary.isEmpty()) {
                Motion.Fold text = new Motion.Fold(this);
                if (received && i == a.length() - 1 && expanded) {
                    rich.block(text, summary);
                    text.setOpen(true);
                }
                pad(text, 14, 12);
                text.setBackground(shape(soft, 12, false));
                TextView toggle = link(text.isOpen() ? "收起思考摘要  ▴" : "查看思考摘要  ▾", () -> {});
                toggle.setOnClickListener(
                        v -> {
                            boolean show = !text.isOpen();
                            if (show && text.getChildCount() == 0) rich.block(text, summary);
                            text.setOpen(show);
                            toggle.setText(show ? "收起思考摘要  ▴" : "查看思考摘要  ▾");
                        });
                p.addView(toggle);
                full(p, text);
            }
            gap(p, 6);
            rich.block(p, linked);
            sources(p, citations);
            office.actions(p, s, linked);
            if (received && i == a.length() - 1)
                Motion.enter(p.getChildAt(p.getChildCount() - 1), 6);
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

    void live(LinearLayout p, boolean sent) {
        View bubble = question(p, prompt(), names());
        if (sent) Motion.enter(bubble, 12);
        pending =
                link(
                        "",
                        () -> {
                            expanded = !expanded;
                            updateLive();
                        });
        LinearLayout progress = row();
        progress.addView(logo(24));
        pending.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        pending.setTextSize(14);
        pending.setMaxLines(2);
        flex(progress, pending);
        full(p, progress);
        if (sent) Motion.enter(progress, 7);
        notes = new Motion.Fold(this);
        pad(notes, 12, 10);
        notes.setBackground(shape(soft, 14, false));
        full(p, notes);
        liveAnswer = col();
        full(p, liveAnswer);
        preview = rich.new Reply(liveAnswer);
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
        pending.setClickable(!liveSummary.isEmpty());
        String label = stage + (liveSummary.isEmpty() ? "" : expanded ? "   收起摘要 ▴" : "   思考摘要 ▾");
        if (!label.contentEquals(pending.getText())) pending.setText(label);
        notes.setOpen(expanded && !liveSummary.isEmpty());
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

    // Only structural changes (theme, window size, attachments) rebuild the conversation.
    private void refreshOptions(Change change) {
        if (editor == null || scroll == null || model == null) {
            draw(change);
            return;
        }
        int y = scroll.getScrollY();
        boolean keepReading = (thread != null || generating) && !follow;
        int start = editor.getSelectionStart(), end = editor.getSelectionEnd();
        boolean focus = editor.hasFocus();
        draw(change);
        if (editor == null) return;
        if (focus) editor.requestFocus();
        if (start >= 0 && end >= 0)
            editor.setSelection(Math.min(start, editor.length()), Math.min(end, editor.length()));
        if (keepReading) {
            follow = false;
            ScrollView target = scroll;
            target.post(
                    () -> {
                        if (target == scroll) target.scrollTo(0, y);
                    });
        }
    }

    void pickModel() {
        if (busy()) return;
        String[] names = new String[models.size()];
        for (int i = 0; i < names.length; i++) names[i] = models.get(i).name;
        choices(
                "选择模型",
                names,
                models.indexOf(model),
                -1,
                i -> {
                    if (model == models.get(i)) return;
                    model = models.get(i);
                    setting("model", model.slug);
                    bindModel();
                    count();
                });
    }

    void thinking() {
        if (busy()) return;
        ArrayList<String> levels = new ArrayList<>(model.levels);
        levels.add(0, "");
        String[] choices = new String[levels.size() + 1];
        for (int i = 0; i < levels.size(); i++) choices[i] = title(levels.get(i));
        if (!model.defaultLevel.isEmpty()) choices[0] = "默认（" + title(model.defaultLevel) + "）";
        boolean enabled = library.optBoolean("summary", true);
        choices[levels.size()] =
                model.summaries ? "思考摘要　" + (enabled ? "已开启" : "已关闭") : "此模型不支持思考摘要";
        choices(
                "思考等级",
                choices,
                levels.indexOf(effort()),
                levels.size(),
                i -> {
                    if (i == levels.size()) {
                        if (model.summaries) setting("summary", !enabled);
                        return;
                    }
                    if (levels.get(i).equals(effort())) return;
                    setting("effort:" + model.slug, levels.get(i));
                    bindEffort();
                });
    }

    WebSearch.Mode searchMode() {
        return WebSearch.Mode.read(library.optString("webMode"));
    }

    void chooseSearch() {
        if (busy()) return;
        WebSearch.Mode current = searchMode();
        String[] options = {"关闭联网", "自动联网", "始终联网", "读取网页"};
        String[] details = {"不使用搜索工具", "由模型决定是否搜索", "每次回答前都要求搜索", "预览后附加网页正文"};
        choices(
                "联网搜索",
                options,
                current.ordinal(),
                3,
                i -> {
                    if (i == 3) {
                        readPage();
                        return;
                    }
                    WebSearch.Mode mode = WebSearch.Mode.values()[i];
                    if (mode == current) return;
                    setting("webMode", mode.name());
                    if (mode != WebSearch.Mode.OFF && current == WebSearch.Mode.OFF)
                        say("已记住联网设置。搜索受模型和账号权限限制，可能消耗套餐额度。");
                    bindSearch();
                    count();
                },
                null,
                details);
    }

    void composer(LinearLayout parent, Change change) {
        LinearLayout c = col();
        pad(c, gutter(), 5);
        LinearLayout panel = col();
        pad(panel, Appearance.INSET, 7);
        panel.setBackground(shape(card, 22, true));
        panel.setElevation(dp(2));
        if (!files.isEmpty() && !generating) {
            LinearLayout chips = row();
            for (FilePart f : files) {
                LinearLayout file = row();
                file.setBackground(shape(soft, 14, false));
                TextView chip = label(f.book == null ? f.name : f.book.get(f.tab).name, 14, ink);
                pad(chip, 12, 8);
                chip.setSingleLine(true);
                chip.setEllipsize(TextUtils.TruncateAt.MIDDLE);
                chip.setMaxWidth(dp(Math.min(205, Math.max(120, appearance.mainWidth - 110))));
                chip.setCompoundDrawablesRelative(
                        glyph(
                                f.page != null && f.book == null
                                        ? R.drawable.ic_globe
                                        : R.drawable.ic_folder,
                                accent,
                                16),
                        null,
                        f.book == null ? null : glyph(R.drawable.ic_chevron, accent, 14),
                        null);
                chip.setCompoundDrawablePadding(dp(6));
                chip.setMinHeight(dp(48));
                chip.setGravity(Gravity.CENTER_VERTICAL);
                chip.setTooltipText(f.name);
                if (f.book != null) {
                    chip.setOnClickListener(
                            v -> {
                                if (!busy()) previewBook(f);
                            });
                    chip.setBackground(press(0, 14, false));
                    chip.setContentDescription("预览表格 " + chip.getText());
                }
                file.addView(chip);
                file.addView(
                        icon(
                                R.drawable.ic_close,
                                "移除 " + f.name,
                                muted,
                                0,
                                () -> {
                                    if (!busy()) {
                                        files.remove(f);
                                        refreshOptions(Change.FILES);
                                    }
                                }));
                chips.addView(file);
                gap(chips, 5);
            }
            full(panel, sideways(chips));
            if (change == Change.FILES) Motion.enter(chips, 7);
        } else if (change == Change.FILES) {
            Motion.changed(panel);
        }
        editor =
                new EditText(
                        new ContextThemeWrapper(
                                this, dark ? R.style.NightEditor : R.style.LightChat));
        editor.setHint(generating ? "正在生成回复…" : "输入消息…");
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
        buttons.addView(icon(R.drawable.ic_plus, "附件与工具", ink, soft, this::pickFile));
        gap(buttons, 4);
        LinearLayout modes = row();
        webButton = modeButton(this::chooseSearch);
        effortButton = modeButton(this::thinking);
        bindSearch();
        bindModel();
        modes.addView(webButton);
        gap(modes, 4);
        modes.addView(effortButton);
        flex(buttons, sideways(modes));
        gap(buttons, 4);
        sendButton =
                icon(
                        task == null ? R.drawable.ic_send : R.drawable.ic_stop,
                        task == null ? "发送" : "停止",
                        onAccent,
                        accent,
                        () -> {
                            if (task == null) send();
                            else cancel();
                        });
        buttons.addView(sendButton);
        full(panel, buttons);
        full(c, panel);
        LinearLayout info = row();
        pad(info, 2, 0);
        counter = link("", this::details);
        ring = new ContextRing(ring == null || change == Change.APPEARANCE ? -1 : ring.fraction);
        counter.setCompoundDrawablesRelative(ring, null, null, null);
        counter.setCompoundDrawablePadding(dp(7));
        counter.setTypeface(Typeface.DEFAULT);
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
        usage.setTextSize(13);
        usage.setTextColor(muted);
        usage.setTypeface(Typeface.DEFAULT);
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

    // The existing reader owns scroll position, expanded summaries and text selection.
    // Keep it attached when the user changes options for the next turn.
    private void bindModel() {
        modelButton.setText(model.name);
        modelButton.setContentDescription("选择模型，当前为" + model.name);
        bindEffort();
    }

    private void bindEffort() {
        String level = effort();
        bindMode(effortButton, R.drawable.ic_idea, "思考", title(level), !level.isEmpty());
    }

    private void bindSearch() {
        WebSearch.Mode mode = searchMode();
        bindMode(webButton, R.drawable.ic_globe, "联网", mode.shortName, mode != WebSearch.Mode.OFF);
    }

    private TextView modeButton(Runnable choose) {
        TextView t = action("", muted, 0, choose);
        t.setTextSize(13);
        t.setCompoundDrawablePadding(dp(4));
        t.setMinHeight(dp(44));
        t.setMaxWidth(dp(150));
        return t;
    }

    private void bindMode(TextView t, int icon, String label, String state, boolean enabled) {
        int color = enabled ? accent : muted;
        t.setBackground(press(enabled ? tint : 0, 22, false));
        t.setTextColor(color);
        t.setTypeface(enabled ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        t.setContentDescription(label + "，" + state);
        t.setTooltipText(label + " · " + state);
        int room = appearance.modeWidth();
        String full = label + " " + state;
        t.setText(t.getPaint().measureText(full) <= dp(room - 38) ? full : state);
        t.setCompoundDrawablesRelative(glyph(icon, color, 18), null, null, null);
        pad(t, room < 74 ? 4 : 8, 5);
    }

    private final class ContextRing extends android.graphics.drawable.Drawable {
        private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float fraction, target;
        private int color;

        ContextRing(float start) {
            fraction = start;
            setBounds(0, 0, dp(15), dp(15));
            pen.setStyle(Paint.Style.STROKE);
            pen.setStrokeCap(Paint.Cap.ROUND);
            pen.setStrokeWidth(dp(2));
        }

        void update(int used, long total, boolean warn) {
            color = warn ? appearance.warning : accent;
            target = total > 0 ? Math.min(1f, (float) used / total) : 0;
            // Text updates immediately. Only visibly large changes warrant an animation.
            if (fraction < 0 || !Motion.enabled(counter)) {
                Motion.cancel(counter);
                fraction = target;
            } else if (!Motion.running(counter)) {
                if (Math.abs(fraction - target) < .02f) fraction = target;
                else {
                    float start = fraction;
                    Motion.play(
                            counter,
                            Motion.PAGE,
                            t -> {
                                fraction = start + (target - start) * t;
                                invalidateSelf();
                            });
                }
            }
            invalidateSelf();
        }

        public void draw(Canvas canvas) {
            float radius = getBounds().width() / 2f, inset = pen.getStrokeWidth() / 2f;
            pen.setColor(line);
            canvas.drawCircle(radius, radius, radius - inset, pen);
            pen.setColor(color);
            if (fraction > 0)
                canvas.drawArc(
                        inset,
                        inset,
                        radius * 2 - inset,
                        radius * 2 - inset,
                        -90,
                        360 * fraction,
                        false,
                        pen);
        }

        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }

        public void setAlpha(int alpha) {
            pen.setAlpha(alpha);
        }

        public void setColorFilter(ColorFilter filter) {
            pen.setColorFilter(filter);
        }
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
        ring.update(tokens, model.window, selected.tooLarge || selected.start > 0);
        int room =
                dp(
                        appearance.mainWidth
                                - 2 * (gutter() + Appearance.INSET)
                                - appearance.actionWidth
                                - 30);
        String brief =
                "上下文 ≈ "
                        + Appearance.shortCount(tokens)
                        + (model.window > 0 ? " / " + Appearance.shortCount(model.window) : "")
                        + (selected.tooLarge ? " · 超限" : selected.start > 0 ? " · 已裁剪" : "");
        String display =
                counter.getPaint().measureText(brief) <= room
                        ? brief
                        : "上下文 ≈ "
                                + Appearance.shortCount(tokens)
                                + (selected.tooLarge ? " 超限" : selected.start > 0 ? " 已裁剪" : "");
        if (!display.contentEquals(counter.getText())) counter.setText(display);
        boolean ok = task != null || !prompt().isEmpty();
        Motion.available(sendButton, ok);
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
                                                        boolean first =
                                                                liveText.isEmpty()
                                                                        && !answer.isEmpty();
                                                        if (first || !liveStage.equals(stage))
                                                            Motion.changed(pending);
                                                        liveText = answer;
                                                        liveSummary = reason;
                                                        liveStage = stage;
                                                        if (refs.length()
                                                                != liveCitations.length()) {
                                                            liveCitations = refs;
                                                            liveSources.removeAllViews();
                                                            sources(liveSources, refs);
                                                            Motion.changed(liveSources);
                                                        }
                                                        preview.update(answer);
                                                        if (first) Motion.enter(liveAnswer, 6);
                                                        updateLive();
                                                        count();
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
                        draw(Change.RECEIVED);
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
                                                                refreshOptions(Change.FILES);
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
        if (busy() || tools != null) return;
        ScrollView viewport = new ScrollView(this);
        LinearLayout sheet = col();
        viewport.addView(sheet);
        viewport.setBackground(shape(card, 22, true));
        viewport.setClipToOutline(true);
        pad(sheet, 16, 14);
        Panel d =
                surface(
                        Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL,
                        dp(Math.max(1, Math.min(width() - 20, 480))),
                        WRAP_CONTENT,
                        viewport);
        WindowManager.LayoutParams layout = d.getWindow().getAttributes();
        layout.y = dp(10);
        d.getWindow().setAttributes(layout);
        LinearLayout title = row();
        gap(title, 12);
        flex(title, bold("附件与工具", 18, ink));
        title.addView(icon(R.drawable.ic_close, "关闭", muted, 0, d::dismiss));
        full(sheet, title);
        TextView hint = label("最多 4 个附件，合计不超过 12 MB", 13, muted);
        pad(hint, 12, 4);
        full(sheet, hint);
        gap(sheet, 6);
        int[] icons = {
            R.drawable.ic_camera,
            R.drawable.ic_photo,
            R.drawable.ic_folder,
            R.drawable.ic_globe,
            R.drawable.ic_code
        };
        String[] items = {"拍照", "选择图片", "选择文件 / Excel", "读取网页", "Python 运行器"};
        for (int i = 0; i < items.length; i++) {
            if (i == 4) {
                gap(sheet, 6);
                divider(sheet);
                gap(sheet, 6);
            }
            final int choice = i;
            full(sheet, menuItem(icons[i], items[i], () -> d.closeThen(() -> pickTool(choice))));
        }
        tools = d;
        d.setOnDismissListener(
                ignored -> {
                    if (tools == d) tools = null;
                });
        d.show();
    }

    void pickTool(int i) {
        if (busy()) return;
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
                    refreshOptions(Change.FILES);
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
                            draw(t.cancelled ? Change.UPDATE : Change.FILES);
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
