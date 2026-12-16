package com.yhn.lightchat;

import static java.nio.charset.StandardCharsets.UTF_8;

import android.app.*;
import android.content.*;
import android.graphics.Typeface;
import android.os.*;
import android.text.*;
import android.view.*;
import android.widget.*;

import java.util.*;

final class PythonPanel {
    private final MainActivity ui;
    private final Handler main = new Handler(Looper.getMainLooper());
    private AlertDialog dialog;
    private EditText source, stdin;
    private TextView output, status, run;
    private Job current;
    private String previousCode = "", previousInput = "", previousResult = "", previousStatus = "";

    PythonPanel(MainActivity ui) {
        this.ui = ui;
    }

    private EditText field(String hint, int lines) {
        EditText e = new EditText(ui);
        e.setHint(hint);
        e.setHintTextColor(ui.muted);
        e.setTextColor(ui.ink);
        e.setInputType(
                InputType.TYPE_CLASS_TEXT
                        | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                        | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        e.setTypeface(Typeface.MONOSPACE);
        e.setTextSize(14);
        e.setGravity(Gravity.TOP | Gravity.START);
        e.setMinLines(lines);
        e.setMaxLines(lines + 5);
        e.setFilters(
                new InputFilter[] {
                    new InputFilter.LengthFilter(
                            lines > 1 ? PythonService.MAX_CODE : PythonService.MAX_INPUT)
                });
        e.setSaveEnabled(false);
        e.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        e.setBackground(ui.shape(ui.soft, 12, true));
        ui.pad(e, 12, 10);
        e.setOnTouchListener(
                (v, event) -> {
                    boolean close =
                            event.getActionMasked() == MotionEvent.ACTION_UP
                                    || event.getActionMasked() == MotionEvent.ACTION_CANCEL;
                    v.getParent()
                            .requestDisallowInterceptTouchEvent(
                                    !close
                                            && (v.canScrollVertically(1)
                                                    || v.canScrollVertically(-1)));
                    return false;
                });
        return e;
    }

    void open(String code) {
        if (ui.busy() || dialog != null) return;
        if (code != null && code.getBytes(UTF_8).length > PythonService.MAX_CODE) {
            ui.say("代码超过 48 KiB，请分段运行。");
            return;
        }
        if (code != null && !previousCode.isEmpty() && !code.equals(previousCode)) {
            ui.dialog("替换编辑器中的代码？")
                    .setMessage("会清空上次的输入和输出。")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("替换", (d, i) -> show(code))
                    .show();
        } else show(code);
    }

    private void show(String code) {
        if (code != null && !code.equals(previousCode)) {
            previousCode = code;
            previousInput = "";
            previousResult = "";
            previousStatus = "";
        }
        ScrollView scroll = new ScrollView(ui);
        LinearLayout p = ui.col();
        ui.pad(p, 18, 10);
        scroll.addView(p);
        ui.full(p, ui.label("本机独立进程 · 最长 12 秒。请先检查代码，只运行可信内容。未安装第三方库。", 13, ui.muted));
        ui.gap(p, 10);
        source = field("输入 Python 代码，例如 print(2 + 3)", 5);
        source.setText(previousCode);
        ui.full(p, source);
        LinearLayout tools = ui.row();
        TextView example =
                ui.link(
                        "示例",
                        () -> {
                            if (current != null) return;
                            Runnable insert =
                                    () -> {
                                        source.setText(
                                                "import statistics\n"
                                                        + "values = [float(x) for x in"
                                                        + " input().split()]\n"
                                                        + "print('平均值', statistics.mean(values))\n"
                                                        + "print('最大值', max(values))");
                                        stdin.setText("12 18 30 24");
                                        status.setText("示例已填入，点击运行");
                                        Motion.changed(source);
                                        Motion.changed(stdin);
                                        output.setText("");
                                    };
                            if (source.length() == 0 && stdin.length() == 0) insert.run();
                            else
                                ui.dialog("用示例替换当前代码和输入？")
                                        .setNegativeButton("取消", null)
                                        .setPositiveButton("替换", (d, i) -> insert.run())
                                        .show();
                        });
        tools.addView(example);
        tools.addView(
                ui.link(
                        "保存 .py",
                        () -> {
                            if (current == null && source.length() > 0)
                                ui.savePython("py", source.getText().toString());
                        }));
        ui.flex(tools, new Space(ui));
        tools.addView(
                ui.link(
                        "清空",
                        () -> {
                            if (current != null) return;
                            ui.dialog("清空代码、输入和输出？")
                                    .setNegativeButton("取消", null)
                                    .setPositiveButton(
                                            "清空",
                                            (d, i) -> {
                                                source.setText("");
                                                stdin.setText("");
                                                output.setText("");
                                                status.setText("等待运行");
                                                Motion.changed(status);
                                            })
                                    .show();
                        }));
        ui.full(p, tools);
        stdin = field("标准输入（可选）· 每次 input() 一行", 1);
        stdin.setText(previousInput);
        ui.full(p, stdin);
        ui.gap(p, 10);
        run =
                ui.primary(
                        "运行 Python",
                        () -> {
                            if (current != null) {
                                current.finish("已手动停止", "", false);
                                return;
                            }
                            if (ui.busy()) return;
                            String value = source.getText().toString();
                            if (value.trim().isEmpty()) {
                                ui.say("请先输入代码");
                                return;
                            }
                            byte[] data = value.getBytes(UTF_8),
                                    input = stdin.getText().toString().getBytes(UTF_8);
                            if (data.length > PythonService.MAX_CODE
                                    || input.length > PythonService.MAX_INPUT) {
                                ui.say("代码最多 48 KiB，标准输入最多 16 KiB。");
                                return;
                            }
                            current = new Job(data, input);
                            current.start();
                        });
        ui.full(p, run);
        ui.gap(p, 10);
        status = ui.bold(previousStatus.isEmpty() ? "等待运行" : previousStatus, 14, ui.accent);
        ui.full(p, status);
        ui.gap(p, 7);
        output = ui.label(previousResult, 14, ui.ink);
        output.setTypeface(Typeface.MONOSPACE);
        output.setTextIsSelectable(true);
        output.setHint("输出和报错将显示在这里");
        output.setHintTextColor(ui.muted);
        output.setBackground(ui.shape(ui.soft, 12, false));
        ui.pad(output, 12, 10);
        ui.full(p, output);
        LinearLayout result = ui.row();
        ui.flex(
                result,
                ui.link(
                        "复制输出",
                        () -> {
                            if (output.length() > 0) ui.copy(output.getText().toString());
                        }));
        ui.flex(
                result,
                ui.link(
                        "保存 TXT",
                        () -> {
                            if (current == null && output.length() > 0)
                                ui.savePython("txt", output.getText().toString());
                        }));
        ui.full(p, result);
        ui.full(p, ui.label("关闭时停止运行。仅在当前应用进程内保留最近一次编辑，退出账号即清空。", 12, ui.muted));
        dialog = ui.dialog("Python 3.14").setView(scroll).setNegativeButton("关闭", null).create();
        dialog.getWindow()
                .setSoftInputMode(
                        WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                                | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        dialog.setOnDismissListener(
                d -> {
                    if (dialog != d) return;
                    if (current != null) current.finish("已停止", "", false);
                    previousCode = source.getText().toString();
                    previousInput = stdin.getText().toString();
                    previousResult = output.getText().toString();
                    previousStatus = status.getText().toString();
                    dialog = null;
                    source = stdin = null;
                    output = status = run = null;
                });
        dialog.show();
    }

    void reset() {
        if (current != null) current.finish("已停止", "", false);
        if (dialog != null) {
            dialog.setOnDismissListener(null);
            dialog.dismiss();
            dialog = null;
        }
        source = stdin = null;
        output = status = run = null;
        previousCode = previousInput = previousResult = previousStatus = "";
    }

    final class Job implements ServiceConnection {
        final byte[] code, input;
        final long started = SystemClock.elapsedRealtime();
        boolean bound;
        Messenger worker;

        Job(byte[] code, byte[] input) {
            this.code = code;
            this.input = input;
        }

        final Runnable timeout = () -> finish("运行器超时", "系统未按时返回，请重试。", true);
        final Runnable clock =
                new Runnable() {
                    public void run() {
                        if (current != Job.this) return;
                        status.setText(
                                (worker == null ? "正在启动" : "运行中")
                                        + " · "
                                        + (SystemClock.elapsedRealtime() - started) / 1000
                                        + " 秒");
                        main.postDelayed(this, 500);
                    }
                };

        void start() {
            source.setEnabled(false);
            stdin.setEnabled(false);
            run.setText("停止运行");
            Motion.changed(run);
            Motion.changed(status);
            output.setText("");
            status.setTextColor(ui.accent);
            clock.run();
            main.postDelayed(timeout, 20000);
            Intent target = new Intent(ui, PythonService.class);
            try {
                if (Build.VERSION.SDK_INT >= 29)
                    bound =
                            ui.bindIsolatedService(
                                    target,
                                    Context.BIND_AUTO_CREATE,
                                    "run" + UUID.randomUUID().toString().replace("-", ""),
                                    ui.getMainExecutor(),
                                    this);
                else bound = ui.bindService(target, this, Context.BIND_AUTO_CREATE);
                if (bound) return;
            } catch (RuntimeException ignored) {
            }
            finish("启动失败", "设备未能启动隔离进程，未执行代码。", true);
        }

        public void onServiceConnected(ComponentName name, IBinder binder) {
            if (current != this) return;
            worker = new Messenger(binder);
            Message request = Message.obtain(null, PythonService.RUN);
            request.getData().putByteArray("source", code);
            request.getData().putByteArray("stdin", input);
            request.replyTo =
                    new Messenger(
                            new Handler(
                                    Looper.getMainLooper(),
                                    reply -> {
                                        String text = reply.getData().getString("text", "");
                                        boolean ok = reply.what == PythonService.RESULT;
                                        String label =
                                                ok
                                                        ? "运行完成"
                                                        : reply.what == PythonService.TIMEOUT
                                                                ? "运行超时"
                                                                : "运行失败";
                                        finish(
                                                label,
                                                ok && text.isEmpty() ? "（没有标准输出）" : text,
                                                !ok);
                                        return true;
                                    }));
            try {
                worker.send(request);
            } catch (RemoteException e) {
                finish("启动失败", "无法发送代码，请重试。", true);
            }
        }

        public void onServiceDisconnected(ComponentName name) {
            finish("运行中断", "运行器已退出，可能超出资源限制或系统不兼容。", true);
        }

        public void onBindingDied(ComponentName name) {
            onServiceDisconnected(name);
        }

        public void onNullBinding(ComponentName name) {
            onServiceDisconnected(name);
        }

        void finish(String label, String text, boolean error) {
            if (current != this) return;
            current = null;
            main.removeCallbacks(timeout);
            main.removeCallbacks(clock);
            if (worker != null)
                try {
                    worker.send(Message.obtain(null, PythonService.STOP));
                } catch (RemoteException ignored) {
                }
            if (bound)
                try {
                    ui.unbindService(this);
                } catch (IllegalArgumentException ignored) {
                }
            source.setEnabled(true);
            stdin.setEnabled(true);
            run.setText("运行 Python");
            status.setTextColor(error ? ui.appearance.warning : ui.accent);
            status.setText(label + " · " + (SystemClock.elapsedRealtime() - started) + " ms");
            output.setText(text);
            Motion.changed(run);
            Motion.changed(status);
            if (!text.isEmpty()) Motion.enter(output, 6);
            status.post(
                    () -> {
                        if (status != null)
                            status.requestRectangleOnScreen(
                                    new android.graphics.Rect(
                                            0,
                                            0,
                                            status.getWidth(),
                                            status.getHeight() + ui.dp(80)));
                    });
        }
    }
}
