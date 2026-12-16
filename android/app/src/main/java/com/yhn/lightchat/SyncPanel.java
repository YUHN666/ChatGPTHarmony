package com.yhn.lightchat;

import static com.yhn.lightchat.Protocol.*;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.os.*;
import android.text.*;
import android.view.*;
import android.widget.*;

import org.json.*;

import java.text.DateFormat;
import java.util.*;

final class SyncPanel {
    private static final int CONNECT = 301, EXPORT = 302, IMPORT = 303, NUT = 304, PAIR = 305;
    private static final int ACCESS =
            Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
    private final MainActivity ui;
    private final SyncFiles files;
    private String picking;
    private boolean running;
    private boolean retry;
    private final java.util.concurrent.ExecutorService io =
            java.util.concurrent.Executors.newSingleThreadExecutor();
    private String failure = "";
    private Api.Task background;
    private Api.Task probe;
    private long checked;

    SyncPanel(MainActivity activity) {
        ui = activity;
        files = new SyncFiles(ui.getContentResolver());
    }

    void reset() {
        if (probe != null) probe.cancel();
        probe = null;
        if (background != null) background.cancel();
        background = null;
        running = false;
        retry = false;
        checked = 0;
        failure = "";
        picking = null;
    }

    void close() {
        reset();
        io.shutdownNow();
    }

    private boolean ready() {
        if (ui.isDestroyed() || ui.library == null || ui.busy()) return false;
        if (running) {
            ui.say("正在同步，请稍后再试");
            return false;
        }
        return true;
    }

    void show() {
        if (!ready()) return;
        JSONObject cfg = ui.library.optJSONObject(SyncFiles.CONFIG);
        LinearLayout p = ui.col();
        ui.pad(p, 22, 12);
        ScrollView scroll = new ScrollView(ui);
        scroll.addView(p);
        AlertDialog d = ui.dialog("聊天同步").setView(scroll).setNegativeButton("关闭", null).create();
        if (cfg == null) {
            ui.full(p, ui.label("手机和平板登录同一 ChatGPT 账号，使用同一个坚果云账号和同步口令。", 15, ui.ink));
            ui.gap(p, 12);
            ui.full(
                    p,
                    ui.primary(
                            "连接坚果云",
                            () -> {
                                d.dismiss();
                                nutDialog();
                            }));
            ui.gap(p, 8);
            ui.full(p, ui.label("支持免费版，直接通过 WebDAV 同步加密记录，无需选择本地目录。", 13, ui.muted));
            ui.gap(p, 12);
            ui.divider(p);
            ui.full(
                    p,
                    ui.link(
                            "连接同步文件夹",
                            () -> {
                                d.dismiss();
                                pick(CONNECT);
                            }));
            ui.gap(p, 10);
            ui.full(
                    p,
                    ui.label(
                            "只有文件选择器提供华为云盘时，才能直接选它。本地文件夹不会自动上传。也可以导出加密文件，通过华为云盘传到另一台设备后导入。",
                            14,
                            ui.muted));
        } else {
            long last = cfg.optLong("last");
            String time =
                    last == 0
                            ? "尚未同步"
                            : DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)
                                    .format(new Date(last));
            ui.full(
                    p,
                    ui.label(
                            nut(cfg)
                                    ? "坚果云 · "
                                            + ("phone".equals(cfg.optString("slot")) ? "手机" : "平板")
                                            + " · LightChat"
                                    : "已连接文件夹 · " + Uri.parse(cfg.optString("uri")).getAuthority(),
                            14,
                            ui.muted));
            ui.full(p, ui.label("上次读写成功  " + time, 15, ui.ink));
            if (nut(cfg)) {
                boolean paired = cfg.optBoolean("paired");
                String mode = paired ? "邮箱配对" : "旧版登录标识";
                String space = cfg.optString("space");
                ui.full(
                        p,
                        ui.label(
                                mode + " · 同步组 " + space.substring(0, Math.min(8, space.length())),
                                14,
                                ui.muted));
                ui.full(
                        p,
                        ui.label(
                                NutSync.status(cfg, ui.library.optJSONArray("threads").length()),
                                14,
                                NutSync.sawPeer(cfg) ? ui.ink : ui.appearance.warning));
                if (!paired) {
                    ui.full(
                            p,
                            ui.link(
                                    "按邮箱配对",
                                    () -> {
                                        d.dismiss();
                                        password(PAIR, null);
                                    }));
                }
            }
            if (!failure.isEmpty()) ui.full(p, ui.label(failure, 14, ui.appearance.warning));
            ui.gap(p, 10);
            ui.full(
                    p,
                    ui.primary(
                            "立即同步",
                            () -> {
                                d.dismiss();
                                transfer(0, null, null, false);
                            }));
            boolean automatic = cfg.optBoolean("auto");
            ui.full(
                    p,
                    ui.link(
                            automatic ? "关闭自动同步" : "开启自动同步",
                            () -> {
                                d.dismiss();
                                try {
                                    cfg.put("auto", !automatic);
                                    ui.persist();
                                } catch (JSONException e) {
                                    ui.say("保存设置失败");
                                    return;
                                }
                                if (!automatic) automatic(true);
                            }));
            ui.full(p, ui.label("自动同步会在打开应用、返回前台及完成或删除对话后尝试合并。云盘服务决定文件何时传到其他设备。", 13, ui.muted));
            ui.full(
                    p,
                    ui.link(
                            nut(cfg) ? "断开坚果云" : "断开文件夹",
                            () -> {
                                d.dismiss();
                                disconnect(cfg);
                            }));
        }
        ui.gap(p, 14);
        ui.divider(p);
        ui.gap(p, 10);
        ui.full(p, ui.bold("加密文件", 15, ui.ink));
        ui.full(
                p,
                ui.link(
                        "导出加密记录",
                        () -> {
                            d.dismiss();
                            pick(EXPORT);
                        }));
        ui.full(
                p,
                ui.link(
                        "导入并合并记录",
                        () -> {
                            d.dismiss();
                            pick(IMPORT);
                        }));
        ui.full(p, ui.label("仅包含已完成的文字问答、公开摘要、用量和删除标记。附件、文件名、草稿、账号凭据和设置不会写入同步文件。", 13, ui.muted));
        d.show();
    }

    private void disconnect(JSONObject cfg) {
        ui.dialog("断开同步？")
                .setMessage(
                        nut(cfg)
                                ? "将清除本机保存的坚果云账号、应用密码和同步密钥。聊天和云端文件会保留。可在坚果云撤销应用密码。"
                                : "将清除本机的同步密钥和文件夹授权。已保存的聊天和已写入的文件会保留。")
                .setNegativeButton("取消", null)
                .setPositiveButton(
                        "断开",
                        (d, i) -> {
                            if (!ready()) return;
                            ui.library.remove(SyncFiles.CONFIG);
                            ui.persist();
                            if (!nut(cfg)) release(Uri.parse(cfg.optString("uri")));
                            reset();
                            ui.say("已断开同步");
                        })
                .show();
    }

    private void release(Uri tree) {
        try {
            ui.getContentResolver().releasePersistableUriPermission(tree, ACCESS);
        } catch (SecurityException ignored) {
        }
    }

    private void pick(int kind) {
        if (!ready()) return;
        if (kind == EXPORT
                && ui.library.optJSONArray("threads").length() == 0
                && !ui.library.has("removedTurns")) {
            ui.say("当前账号还没有可导出的聊天");
            return;
        }
        Intent request;
        if (kind == CONNECT) {
            request =
                    new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                            .addFlags(
                                    ACCESS
                                            | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                                            | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
        } else {
            request =
                    new Intent(
                                    kind == EXPORT
                                            ? Intent.ACTION_CREATE_DOCUMENT
                                            : Intent.ACTION_OPEN_DOCUMENT)
                            .addCategory(Intent.CATEGORY_OPENABLE)
                            .setType(kind == EXPORT ? "application/octet-stream" : "*/*");
            if (kind == EXPORT)
                request.putExtra(
                        Intent.EXTRA_TITLE,
                        "LightChat-" + System.currentTimeMillis() + SyncFiles.EXT);
        }
        picking = ui.libraryId();
        try {
            ui.startActivityForResult(request, kind);
        } catch (ActivityNotFoundException | SecurityException ex) {
            picking = null;
            ui.say("此设备不支持该文件选择方式，请尝试加密文件导入导出");
        }
    }

    boolean result(int request, int result, Intent data) {
        if (request != CONNECT && request != IMPORT && request != EXPORT) return false;
        String id = picking;
        picking = null;
        if (result != Activity.RESULT_OK) return true;
        if (!ready() || !ui.libraryId().equals(id) || data == null || data.getData() == null) {
            ui.say("选择已失效，请重新选择");
            return true;
        }
        Uri uri = data.getData();
        if (request == CONNECT && (data.getFlags() & ACCESS) != ACCESS) {
            ui.say("该目录没有读写权限，请换一个目录");
            return true;
        }
        password(request, uri);
        return true;
    }

    private EditText field(String hint) {
        EditText input = new EditText(ui);
        input.setHint(hint);
        input.setHintTextColor(ui.muted);
        input.setTextColor(ui.ink);
        input.setSingleLine(true);
        input.setSaveEnabled(false);
        if (Build.VERSION.SDK_INT >= 26)
            input.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        input.setFilters(new InputFilter[] {new InputFilter.LengthFilter(128)});
        return input;
    }

    private static boolean nut(JSONObject cfg) {
        return "nut".equals(cfg.optString("provider"));
    }

    private CheckBox option(String label) {
        CheckBox option = new CheckBox(ui);
        option.setText(label);
        option.setTextColor(ui.ink);
        option.setButtonTintList(android.content.res.ColorStateList.valueOf(ui.accent));
        return option;
    }

    private void nutDialog() {
        if (!ready()) return;
        LinearLayout p = ui.col();
        ui.pad(p, 22, 10);
        ScrollView scroll = new ScrollView(ui);
        scroll.addView(p);
        ui.full(
                p,
                ui.label("先在坚果云顶层新建私有文件夹 LightChat。到「账户信息 → 安全选项 → 第三方应用管理」生成应用密码。", 14, ui.muted));
        ui.gap(p, 10);
        EditText user = field("坚果云账号（邮箱）"), app = field("坚果云应用密码，非登录密码");
        user.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        ui.full(p, user);
        ui.full(p, app);
        TextView test = ui.action("测试连接", ui.accent, ui.tint, () -> {});
        ui.gap(p, 6);
        ui.full(p, test);
        TextView status = ui.label("", 13, ui.muted);
        ui.full(p, status);
        ui.gap(p, 10);
        ui.full(p, ui.bold("本机位置 · 两端请选不同位置", 15, ui.ink));
        RadioGroup group = new RadioGroup(ui);
        group.setOrientation(LinearLayout.HORIZONTAL);
        RadioButton phone = new RadioButton(ui), tablet = new RadioButton(ui);
        phone.setId(View.generateViewId());
        tablet.setId(View.generateViewId());
        phone.setText("手机");
        tablet.setText("平板");
        for (RadioButton b : new RadioButton[] {phone, tablet}) {
            b.setTextColor(ui.ink);
            b.setButtonTintList(android.content.res.ColorStateList.valueOf(ui.accent));
            group.addView(
                    b, new RadioGroup.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        }
        group.check(
                ui.getResources().getConfiguration().smallestScreenWidthDp >= 600
                        ? tablet.getId()
                        : phone.getId());
        ui.full(p, group);
        ui.gap(p, 8);
        CheckBox paired = option("按邮箱配对（先连接手机）");
        paired.setChecked(ui.api.email().contains("@"));
        ui.full(p, paired);
        ui.full(p, ui.label("两端均用相同的 ChatGPT 邮箱和口令。要找回旧版同步文件，请取消勾选。", 13, ui.muted));
        ui.full(p, ui.label("两台设备使用相同的独立同步口令。请妥善保管，遗失后无法在新设备解密。", 14, ui.muted));
        EditText first = field("同步口令，至少 12 个字符"), again = field("再次输入同步口令");
        ui.full(p, first);
        ui.full(p, again);
        CheckBox auto = option("自动同步聊天和删除操作"), replace = option("换机接替此位置（旧设备已断开）");
        auto.setChecked(true);
        ui.full(p, auto);
        ui.full(p, replace);
        ui.full(p, ui.label("应用密码和派生密钥加密保存在本机。首次连接会合并两端的聊天和删除标记。", 13, ui.muted));
        TextView error = ui.label("", 13, ui.appearance.warning);
        ui.full(p, error);
        AlertDialog d =
                ui.dialog("连接坚果云")
                        .setView(scroll)
                        .setNegativeButton("取消", null)
                        .setPositiveButton("连接并同步", null)
                        .create();
        d.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        d.setOnDismissListener(
                x -> {
                    if (probe != null) probe.cancel();
                    probe = null;
                    for (EditText f : new EditText[] {user, app, first, again}) f.setText("");
                });
        d.show();
        Button connect = d.getButton(DialogInterface.BUTTON_POSITIVE);
        View.OnClickListener submit =
                v -> {
                    if (!ready() || probe != null) return;
                    String account = user.getText().toString().trim(),
                            pass = app.getText().toString().trim();
                    if (account.isEmpty() || account.contains(":") || pass.isEmpty()) {
                        user.setError("请填写坚果云账号及应用密码");
                        user.requestFocus();
                        return;
                    }
                    user.setError(null);
                    String subject = ui.api.account.optString("sub");
                    JSONObject cfg;
                    try {
                        cfg =
                                obj(
                                        "provider",
                                        "nut",
                                        "user",
                                        account,
                                        "appPassword",
                                        pass,
                                        "slot",
                                        phone.isChecked() ? "phone" : "tablet",
                                        "owner",
                                        challenge(ui.api.account.getString("host")),
                                        "space",
                                        NutSync.space(subject),
                                        "paired",
                                        paired.isChecked(),
                                        "replace",
                                        replace.isChecked(),
                                        "auto",
                                        auto.isChecked());
                    } catch (Exception e) {
                        ui.say("请先重新登录 ChatGPT");
                        return;
                    }
                    if (v == test) {
                        String email = ui.api.email();
                        Editable value = first.getText();
                        if (paired.isChecked()
                                && (TextUtils.getTrimmedLength(value) < 12
                                        || TextUtils.equals(value, pass))) {
                            first.setError("请先输入至少 12 个字符的独立同步口令，以查找配对文件");
                            first.requestFocus();
                            scroll.fullScroll(View.FOCUS_DOWN);
                            return;
                        }
                        char[] secret = new char[paired.isChecked() ? value.length() : 0];
                        value.getChars(0, secret.length, secret, 0);
                        Api.Task t = new Api.Task();
                        probe = t;
                        test.setEnabled(false);
                        connect.setEnabled(false);
                        user.setEnabled(false);
                        app.setEnabled(false);
                        paired.setEnabled(false);
                        first.setEnabled(false);
                        status.setText("正在检查坚果云连接…");
                        Motion.changed(status);
                        scroll.smoothScrollTo(0, 0);
                        io.execute(
                                () -> {
                                    String msg;
                                    try {
                                        JSONObject target =
                                                cfg.optBoolean("paired")
                                                        ? NutSync.paired(cfg, email, secret)
                                                        : cfg;
                                        msg = new NutDav(t, target).test(target.optString("space"));
                                    } catch (Exception ex) {
                                        msg = SyncFiles.message(ex);
                                    } finally {
                                        Arrays.fill(secret, '\0');
                                    }
                                    String result = msg;
                                    ui.runOnUiThread(
                                            () -> {
                                                if (probe != t
                                                        || ui.isDestroyed()
                                                        || !d.isShowing()) return;
                                                probe = null;
                                                test.setEnabled(true);
                                                connect.setEnabled(true);
                                                user.setEnabled(true);
                                                app.setEnabled(true);
                                                paired.setEnabled(true);
                                                first.setEnabled(true);
                                                status.setText(result);
                                                Motion.changed(status);
                                            });
                                });
                        return;
                    }
                    Editable value = first.getText();
                    if (TextUtils.getTrimmedLength(value) < 12
                            || !TextUtils.equals(value, again.getText())
                            || TextUtils.equals(value, pass)) {
                        error.setText("请输入两次相同的独立口令，至少 12 个字符，不能使用应用密码。");
                        Motion.changed(error);
                        scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
                        return;
                    }
                    char[] chars = new char[value.length()];
                    value.getChars(0, value.length(), chars, 0);
                    d.dismiss();
                    transfer(NUT, null, chars, auto.isChecked(), cfg);
                };
        test.setOnClickListener(submit);
        connect.setOnClickListener(submit);
    }

    private void password(int kind, Uri uri) {
        LinearLayout p = ui.col();
        ui.pad(p, 22, 8);
        ScrollView s = new ScrollView(ui);
        s.addView(p);
        String action =
                kind == PAIR
                        ? "按邮箱配对"
                        : kind == IMPORT ? "导入并合并" : kind == EXPORT ? "加密导出" : "连接并同步";
        String info =
                kind == EXPORT ? "请妥善保管口令，忘记后无法解密文件。" : "只选择自己的加密记录。合并会同步删除标记，分别续写的对话会保留两个分支。";
        if (kind == CONNECT) info += " 请使用空的专用目录或已连接的轻聊目录。密钥加密保存在本机，忘记口令无法在新设备恢复。";
        if (kind == PAIR) {
            info =
                    "先在手机配对，再在平板输入相同的同步口令。两端须使用同一 ChatGPT 邮箱和坚果云账号。\n\n"
                            + "将本机对话和删除标记合并到新的同步组，保留旧版云端文件。请先备份重要记录。\n\n登录邮箱："
                            + ui.api.email();
        }
        ui.full(p, ui.label(info, 14, ui.muted));
        ui.gap(p, 8);
        EditText first = field("同步口令，至少 12 个字符");
        ui.full(p, first);
        EditText confirm = field("再次输入同步口令");
        if (kind != IMPORT) ui.full(p, confirm);
        CheckBox auto = new CheckBox(ui);
        if (kind == CONNECT) {
            auto.setText("自动同步对话和删除操作");
            auto.setTextColor(ui.ink);
            auto.setButtonTintList(android.content.res.ColorStateList.valueOf(ui.accent));
            ui.full(p, auto);
        }
        TextView error = ui.label("", 13, ui.appearance.warning);
        ui.full(p, error);
        AlertDialog d =
                ui.dialog(action)
                        .setView(s)
                        .setNegativeButton("取消", null)
                        .setPositiveButton(action, null)
                        .create();
        d.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        d.setOnDismissListener(
                x -> {
                    first.setText("");
                    confirm.setText("");
                });
        d.show();
        d.getButton(DialogInterface.BUTTON_POSITIVE)
                .setOnClickListener(
                        v -> {
                            Editable value = first.getText();
                            if (value.length() < 12 || TextUtils.getTrimmedLength(value) < 12) {
                                error.setText("请使用至少 12 个字符的独立口令");
                                Motion.changed(error);
                                return;
                            }
                            if (kind != IMPORT && !TextUtils.equals(value, confirm.getText())) {
                                error.setText("两次输入不一致");
                                Motion.changed(error);
                                return;
                            }
                            if (!ready()) return;
                            if (kind == PAIR
                                    && TextUtils.equals(
                                            value,
                                            ui.library
                                                    .optJSONObject(SyncFiles.CONFIG)
                                                    .optString("appPassword"))) {
                                error.setText("同步口令不能使用坚果云应用密码");
                                Motion.changed(error);
                                return;
                            }
                            char[] chars = new char[value.length()];
                            value.getChars(0, value.length(), chars, 0);
                            d.dismiss();
                            transfer(kind, uri, chars, auto.isChecked());
                        });
    }

    private void transfer(int kind, Uri uri, char[] password, boolean auto) {
        transfer(kind, uri, password, auto, null);
    }

    private void exchange(JSONObject copy, Api.Task t) throws Exception {
        JSONObject cfg = copy.getJSONObject(SyncFiles.CONFIG);
        if (nut(cfg)) new NutSync(new NutDav(t, cfg), cfg).exchange(copy);
        else files.exchange(copy, t);
    }

    private void transfer(int kind, Uri uri, char[] password, boolean auto, JSONObject cloud) {
        String snapshot = ui.library.toString(),
                id = ui.libraryId(),
                email = ui.api.email(),
                subject = ui.api.account.optString("sub");
        ui.job(
                kind == EXPORT ? "加密导出" : "合并聊天",
                t -> {
                    boolean granted = false, committed = false;
                    try {
                        JSONObject copy = new JSONObject(snapshot);
                        byte[] key = null;
                        if (kind == PAIR || (kind == NUT && cloud.optBoolean("paired"))) {
                            JSONObject source =
                                    kind == PAIR ? copy.getJSONObject(SyncFiles.CONFIG) : cloud;
                            copy.put(SyncFiles.CONFIG, NutSync.paired(source, email, password));
                        } else if (password != null) {
                            key =
                                    ChatSync.derive(
                                            password, kind == NUT ? "nut/1/" + subject : subject);
                            if (kind == NUT) copy.put(SyncFiles.CONFIG, cloud.put("key", b64(key)));
                        }
                        t.check();
                        if (kind == EXPORT) {
                            byte[] data = ChatSync.encrypt(copy, key);
                            t.check();
                            files.write(uri, data);
                            return () -> {
                                ui.draw();
                                ui.say("加密记录已导出");
                            };
                        }
                        if (kind == IMPORT) {
                            ChatSync.merge(copy, ChatSync.decrypt(files.read(uri), key));
                        } else {
                            if (kind == CONNECT) {
                                copy.put(SyncFiles.CONFIG, SyncFiles.setup(uri, key, auto));
                                ui.getContentResolver().takePersistableUriPermission(uri, ACCESS);
                                granted = true;
                            }
                            exchange(copy, t);
                        }
                        t.check();
                        ui.api.vault.save(id, copy);
                        committed = true;
                        return () -> {
                            failure = "";
                            checked = SystemClock.elapsedRealtime();
                            ui.applyLibrary(copy);
                            JSONObject cfg = copy.optJSONObject(SyncFiles.CONFIG);
                            int count = copy.optJSONArray("threads").length();
                            if (kind != IMPORT && cfg != null && nut(cfg))
                                ui.say(NutSync.status(cfg, count));
                            else ui.say((kind == IMPORT ? "已合并" : "已同步") + "，共 " + count + " 个对话");
                        };
                    } catch (Exception e) {
                        throw new Api.Problem(SyncFiles.message(e));
                    } finally {
                        if (password != null) Arrays.fill(password, '\0');
                        if (granted && !committed) release(uri);
                    }
                });
    }

    void automatic(boolean force) {
        if (ui.library == null
                || ui.isDestroyed()
                || ui.task != null
                || picking != null
                || !SyncFiles.automatic(ui.library)) return;
        if (running) {
            retry |= force;
            return;
        }
        long now = SystemClock.elapsedRealtime();
        if (!force && checked != 0 && now - checked < 30000) return;
        checked = now;
        running = true;
        Api.Task token = new Api.Task();
        background = token;
        String snapshot = ui.library.toString();
        io.execute(
                () -> {
                    try {
                        JSONObject copy = new JSONObject(snapshot);
                        exchange(copy, token);
                        ui.runOnUiThread(
                                () -> {
                                    if (ui.isDestroyed() || background != token) return;
                                    running = false;
                                    failure = "";
                                    // Never replace edits or detach an active reply while the
                                    // picker provider was busy.
                                    if (retry) {
                                        retry = false;
                                        automatic(true);
                                        return;
                                    }
                                    if (ui.library == null
                                            || ui.task != null
                                            || !snapshot.equals(ui.library.toString())) return;
                                    try {
                                        ui.acceptBackgroundSync(copy);
                                    } catch (JSONException e) {
                                        ui.say("合并失败，请重试");
                                    }
                                });
                    } catch (Exception | OutOfMemoryError ex) {
                        ui.runOnUiThread(
                                () -> {
                                    if (ui.isDestroyed() || background != token) return;
                                    running = false;
                                    retry = false;
                                    failure =
                                            ex instanceof Exception
                                                    ? SyncFiles.message((Exception) ex)
                                                    : "可用内存不足";
                                    ui.say("自动同步未完成，可在聊天同步中重试");
                                });
                    }
                });
    }
}
