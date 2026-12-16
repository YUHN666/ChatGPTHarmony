package com.yhn.lightchat;

import android.app.Service;
import android.content.Intent;
import android.os.*;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;

/** Single-use isolated UID. No app state, file descriptors or account credentials are passed in. */
public final class PythonService extends Service {
    static final int RUN = 1, STOP = 2, RESULT = 3, TIMEOUT = 4, ERROR = 5;
    static final int MAX_CODE = 49152, MAX_INPUT = 16384, MAX_OUTPUT = 49152, SECONDS = 12;
    private final AtomicBoolean finished = new AtomicBoolean();
    private Messenger client;
    private boolean started;
    private final Messenger inbox =
            new Messenger(new Handler(Looper.getMainLooper(), this::receive));

    @Override
    public IBinder onBind(Intent intent) {
        return inbox.getBinder();
    }

    @Override
    public boolean onUnbind(Intent intent) {
        terminate();
        return false;
    }

    @Override
    public void onDestroy() {
        terminate();
        super.onDestroy();
    }

    private void terminate() {
        if (android.os.Process.myUid() != getApplicationInfo().uid)
            android.os.Process.killProcess(android.os.Process.myPid());
    }

    private boolean receive(Message msg) {
        if (msg.what == STOP) {
            terminate();
            return true;
        }
        if (msg.what != RUN || started || msg.replyTo == null) return true;
        started = true;
        client = msg.replyTo;
        if (android.os.Process.myUid() == getApplicationInfo().uid) {
            finish(ERROR, "系统未分配独立进程身份，已取消运行。");
            return true;
        }
        byte[] source = msg.getData().getByteArray("source"),
                input = msg.getData().getByteArray("stdin");
        if (source == null
                || input == null
                || source.length > MAX_CODE
                || input.length > MAX_INPUT) {
            finish(ERROR, "代码或输入过长。");
            return true;
        }
        new Handler(Looper.getMainLooper())
                .postDelayed(() -> finish(TIMEOUT, "运行超过 " + SECONDS + " 秒，已停止。"), SECONDS * 1000L);
        new Thread(
                        () -> {
                            try {
                                System.loadLibrary("lightpy");
                                String path = getApplicationInfo().sourceDir + "/assets/python";
                                byte[] result =
                                        execute(
                                                path,
                                                getApplicationInfo().nativeLibraryDir,
                                                bootstrap(),
                                                source,
                                                input);
                                if (result == null
                                        || result.length < 1
                                        || result.length > MAX_OUTPUT + 1)
                                    finish(ERROR, "Python 初始化或执行失败。请检查设备兼容性及内存。");
                                else
                                    finish(
                                            result[0] == '0' ? RESULT : ERROR,
                                            new String(
                                                    result,
                                                    1,
                                                    result.length - 1,
                                                    StandardCharsets.UTF_8));
                            } catch (Throwable e) {
                                finish(ERROR, "无法启动本机 Python。请检查安装包、系统架构及隔离进程支持。");
                            }
                        },
                        "PythonRunner")
                .start();
        return true;
    }

    private byte[] bootstrap() throws IOException {
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        try (InputStream in = getAssets().open("lightchat_runner.py")) {
            byte[] buf = new byte[4096];
            for (int n; (n = in.read(buf)) != -1; ) data.write(buf, 0, n);
        }
        data.write(0);
        return data.toByteArray();
    }

    private void finish(int code, String text) {
        if (!finished.compareAndSet(false, true)) return;
        Message result = Message.obtain(null, code);
        result.getData().putString("text", text);
        try {
            client.send(result);
        } catch (RemoteException ignored) {
            terminate();
        }
        // Let the client unbind after receiving the message, with a fallback if it died.
        new Handler(Looper.getMainLooper()).postDelayed(this::terminate, 500);
    }

    private static native byte[] execute(
            String path, String libs, byte[] bootstrap, byte[] source, byte[] input);
}
