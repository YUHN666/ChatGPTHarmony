package com.yhn.lightchat;

import static java.nio.charset.StandardCharsets.UTF_8;

import org.json.JSONObject;

import java.io.*;
import java.net.URL;
import java.util.Base64;

import javax.net.ssl.HttpsURLConnection;

/** Fixed HTTPS destination. Neither server error bodies nor credentials are shown or logged. */
final class NutDav implements NutSync.Store {
    private static final String ROOT = "https://dav.jianguoyun.com/dav/LightChat/";
    private final Api.Task task;
    private final String auth;

    NutDav(Api.Task task, JSONObject cfg) throws Exception {
        this.task = task;
        String user = cfg.getString("user"), pass = cfg.getString("appPassword");
        if (user.isEmpty() || user.contains(":") || pass.isEmpty())
            throw new Api.Problem("请填写坚果云账号和应用密码");
        auth = "Basic " + Base64.getEncoder().encodeToString((user + ":" + pass).getBytes(UTF_8));
    }

    String test(String space) throws Exception {
        for (String which : new String[] {"phone", "tablet"}) {
            if (get("lc-" + space + "-" + which + ".bin") != null) return "已读到坚果云同步文件，连接时将验证同步口令。";
        }
        return "未找到同步文件。请确认坚果云顶层已有 LightChat 文件夹，连接时将验证写入权限。";
    }

    @Override
    public byte[] get(String name) throws Exception {
        return request(name, null);
    }

    @Override
    public void put(String name, byte[] data) throws Exception {
        request(name, data);
    }

    private byte[] request(String name, byte[] data) throws Exception {
        if (!name.matches("lc-[A-Za-z0-9_-]{43}-(phone|tablet|[A-Za-z0-9_-]{43})\\.bin"))
            throw new Api.Problem("同步文件名无效");
        task.check();
        HttpsURLConnection h = (HttpsURLConnection) new URL(ROOT + name).openConnection();
        task.http = h;
        try {
            task.check();
            h.setConnectTimeout(15000);
            h.setReadTimeout(30000);
            h.setInstanceFollowRedirects(false);
            h.setUseCaches(false);
            h.setRequestProperty("Cache-Control", "no-cache");
            h.setRequestProperty("Authorization", auth);
            h.setRequestProperty("Accept-Encoding", "identity");
            if (data != null) {
                h.setRequestMethod("PUT");
                h.setRequestProperty("Content-Type", "application/octet-stream");
                h.setDoOutput(true);
                h.setFixedLengthStreamingMode(data.length);
                try (OutputStream out = h.getOutputStream()) {
                    for (int offset = 0; offset < data.length; offset += 32768) {
                        task.check();
                        out.write(data, offset, Math.min(32768, data.length - offset));
                    }
                }
            }
            int code = h.getResponseCode();
            task.check();
            if (code == 401) throw new Api.Problem("坚果云认证失败，请检查账号和第三方应用密码。");
            if (code == 429 || code == 503) throw new Api.Problem("坚果云暂时忙或请求过多，请稍后再试。");
            if (code == 507 || code == 413) throw new Api.Problem("请检查坚果云剩余流量和文件大小限制。");
            if (data == null && code == 404) return null;
            if (code == 409 || code == 404 || code == 403)
                throw new Api.Problem("请确认坚果云顶层已创建可读写的 LightChat 文件夹，检查应用授权和剩余流量。");
            if (data != null && (code == 200 || code == 201 || code == 204)) return null;
            if (code != 200) throw new Api.Problem("坚果云请求失败（HTTP " + code + "），请稍后重试。");
            try (InputStream in = h.getInputStream();
                    ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
                byte[] buf = new byte[32768];
                int n;
                while ((n = in.read(buf)) != -1) {
                    task.check();
                    if (bytes.size() + n > ChatSync.LIMIT_BYTES)
                        throw new Api.Problem("坚果云同步文件过大，已停止读取。");
                    bytes.write(buf, 0, n);
                }
                return bytes.toByteArray();
            }
        } catch (Api.Problem e) {
            throw e;
        } catch (IOException e) {
            task.check();
            throw new Api.Problem("无法连接坚果云，请检查网络和应用授权后重试。");
        } finally {
            task.http = null;
            h.disconnect();
        }
    }
}
