package com.yhn.lightchat;

import static com.yhn.lightchat.Protocol.*;

import static java.nio.charset.StandardCharsets.UTF_8;

import android.os.SystemClock;

import org.json.*;

import java.io.*;
import java.net.*;
import java.util.*;

import javax.net.ssl.HttpsURLConnection;

final class Api {
    interface Launch {
        void open(String address);
    }

    interface Paint {
        void update(String text, String summary, long first, String stage, JSONArray citations);
    }

    static final class Problem extends IOException {
        final boolean rejectSummary;

        Problem(String msg) {
            this(msg, false);
        }

        Problem(String msg, boolean retry) {
            super(msg);
            rejectSummary = retry;
        }
    }

    static final class Task {
        volatile boolean cancelled;
        volatile HttpsURLConnection http;
        volatile ServerSocket listener;

        void check() throws IOException {
            if (cancelled) throw new InterruptedIOException();
        }

        void cancel() {
            cancelled = true;
            new Thread(
                            () -> {
                                try {
                                    ServerSocket s = listener;
                                    if (s != null) s.close();
                                } catch (IOException ignored) {
                                }
                                HttpsURLConnection h = http;
                                if (h != null) h.disconnect();
                            })
                    .start();
        }
    }

    final Vault vault;
    final JSONObject account;
    JSONObject session;

    Api(Vault vault) throws Exception {
        this.vault = vault;
        account = vault.read("account");
        if (!account.has("host")) {
            account.put("host", "urn:uuid:" + UUID.randomUUID());
            vault.save("account", account);
        }
        session = vault.read("session");
    }

    boolean logged() {
        return session.has("access");
    }

    String owner() {
        return account.optString("client");
    }

    String email() {
        return account.optString("email", "ChatGPT");
    }

    static String read(InputStream is, int max) throws IOException {
        if (is == null) return "";
        try (InputStream in = is;
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) != -1) {
                if (out.size() + n > max) throw new Problem("数据过大，请缩短问题或更换附件");
                out.write(buf, 0, n);
            }
            return out.toString("UTF-8");
        }
    }

    static Problem problem(int status, String raw) {
        String param = "", code = "", detail = "";
        try {
            JSONObject err = new JSONObject(raw).getJSONObject("error");
            param = err.optString("param");
            code = err.optString("code");
            detail = err.optString("message").toLowerCase(Locale.ROOT);
            if ((status == 400 || status == 403 || status == 422) && WebSearch.toolError(err))
                return new Problem(new WebSearch.Unavailable().getMessage());
        } catch (Exception ignored) {
        }
        if (status == 401 || code.equals("invalid_grant")) return new Problem("登录已失效，请重新授权");
        if (status == 403) return new Problem("服务拒绝了请求，请检查服务地区及账号权限");
        if (status == 429) return new Problem("用量或请求频率达到限制，请稍后重试");
        if (status == 413) return new Problem("请求过大，请减少附件");
        if (status == 400 || status == 422) {
            if (param.equals("reasoning.summary")
                    || ((detail.contains("reasoning.summary")
                                    || detail.contains("reasoning summaries"))
                            && (detail.contains("unsupported")
                                    || detail.contains("not supported")
                                    || detail.contains("not available"))))
                return new Problem("当前模型不支持摘要", true);
            if (param.startsWith("reasoning")) return new Problem("请切换到默认思考等级后再试");
            if (code.contains("context")) return new Problem("上下文过长，请缩短问题或新建对话");
        }
        return new Problem("请求未完成（HTTP " + status + "），请检查模型、附件和授权");
    }

    static HttpsURLConnection connect(Task t, String url, String token, String body, boolean stream)
            throws Exception {
        t.check();
        HttpsURLConnection h = (HttpsURLConnection) new URL(url).openConnection();
        t.http = h;
        try {
            t.check();
            h.setInstanceFollowRedirects(false);
            h.setUseCaches(false);
            h.setConnectTimeout(18000);
            h.setReadTimeout(stream ? 240000 : 35000);
            h.setRequestProperty("Accept", stream ? "text/event-stream" : "application/json");
            if (token != null) h.setRequestProperty("Authorization", "Bearer " + token);
            if (body != null) {
                h.setRequestMethod("POST");
                h.setDoOutput(true);
                h.setRequestProperty(
                        "Content-Type",
                        stream ? "application/json" : "application/x-www-form-urlencoded");
                byte[] bytes = body.getBytes(UTF_8);
                h.setFixedLengthStreamingMode(bytes.length);
                try (OutputStream out = h.getOutputStream()) {
                    out.write(bytes);
                }
            }
            int status = h.getResponseCode();
            if (status < 200 || status >= 300)
                throw problem(status, read(h.getErrorStream(), 1024 * 1024));
            return h;
        } catch (Exception e) {
            h.disconnect();
            throw e;
        }
    }

    static JSONObject json(Task t, String url, String token, String form) throws Exception {
        HttpsURLConnection h = connect(t, url, token, form, false);
        try {
            String body = read(h.getInputStream(), 8 * 1024 * 1024);
            return body.isEmpty() ? new JSONObject() : new JSONObject(body);
        } finally {
            h.disconnect();
        }
    }

    static String headers(Socket sock) throws IOException {
        InputStream in = new BufferedInputStream(sock.getInputStream());
        StringBuilder head = new StringBuilder();
        int ch, last = 0;
        while (head.length() < 16384 && (ch = in.read()) != -1) {
            head.append((char) ch);
            last = (last << 8) | ch;
            if (last == 0x0d0a0d0a) return head.toString();
        }
        return "";
    }

    static void respond(Socket socket, boolean ok) {
        try {
            byte[] msg = (ok ? "已收到授权回调。请切回轻聊，等待身份验证。" : "此授权链接已失效，请返回轻聊重试。").getBytes(UTF_8);
            OutputStream out = socket.getOutputStream();
            out.write(
                    ("HTTP/1.1 "
                                    + (ok ? "200 OK" : "400 Bad Request")
                                    + "\r\n"
                                    + "Content-Type: text/plain; charset=utf-8\r\n"
                                    + "Cache-Control: no-store\r\n"
                                    + "Referrer-Policy: no-referrer\r\n"
                                    + "Connection: close\r\n"
                                    + "Content-Length: "
                                    + msg.length
                                    + "\r\n\r\n")
                            .getBytes(UTF_8));
            out.write(msg);
            out.flush();
        } catch (IOException ignored) {
        }
    }

    void login(Task t, boolean reuse, Launch launch, Runnable verifying) throws Exception {
        String[] result = null;
        Login a;
        try (ServerSocket server = new ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))) {
            t.listener = server;
            t.check();
            a = new Login(server.getLocalPort(), reuse ? owner() : "");
            launch.open(a.url(account.getString("host")));
            long end = SystemClock.elapsedRealtime() + 240000;
            while (result == null) {
                t.check();
                long remaining = end - SystemClock.elapsedRealtime();
                if (remaining <= 0) throw new SocketTimeoutException();
                server.setSoTimeout((int) remaining);
                try (Socket sock = server.accept()) {
                    sock.setSoTimeout(3500);
                    String request;
                    try {
                        request = headers(sock);
                    } catch (IOException ignored) {
                        continue;
                    }
                    try {
                        result = a.parse(request);
                    } catch (IOException e) {
                        respond(sock, false);
                        throw new Problem(e.getMessage());
                    }
                    respond(sock, result != null);
                }
            }
        } finally {
            t.listener = null;
        }
        t.check();
        verifying.run();
        String id = result[0];
        JSONObject tokens =
                json(
                        t,
                        AUTH + "/api/accounts/oauth/token",
                        null,
                        form(
                                "grant_type",
                                "authorization_code",
                                "client_id",
                                id,
                                "code",
                                result[1],
                                "code_verifier",
                                a.verifier,
                                "redirect_uri",
                                a.redirect,
                                "resource",
                                API));
        JSONArray keys = json(t, AUTH + "/.well-known/jwks.json", null, null).getJSONArray("keys");
        JSONObject claims =
                a.verify(
                        tokens.getString("id_token"),
                        keys,
                        id,
                        reuse ? account.optString("sub") : "",
                        System.currentTimeMillis() / 1000);
        JSONObject next = validated(tokens, new JSONObject(), id);
        t.check();
        account.put("client", id)
                .put("sub", claims.getString("sub"))
                .put("email", claims.optString("email", "ChatGPT"));
        vault.save("account", account);
        vault.save("session", next);
        session = next;
    }

    private JSONObject validated(JSONObject token, JSONObject old, String id) throws Exception {
        String scope = token.optString("scope", old.optString("scope"));
        List<String> permissions = Arrays.asList(scope.split("\\s+"));
        if (!permissions.contains(PLAN) || !permissions.contains("resource.invoke"))
            throw new Problem("账号未授权套餐使用，请检查工作区和权限");
        if (token.optString("access_token").isEmpty()
                || !"bearer".equalsIgnoreCase(token.optString("token_type"))
                || token.optLong("expires_in") <= 0) throw new Problem("授权凭据无效，请重试");
        String refresh = token.optString("refresh_token");
        return obj(
                "client",
                id,
                "access",
                token.getString("access_token"),
                "refresh",
                refresh.isEmpty() ? old.optString("refresh") : refresh,
                "expires",
                System.currentTimeMillis() + 1000L * token.getLong("expires_in"),
                "scope",
                scope);
    }

    String token(Task t) throws Exception {
        if (!logged() || !owner().equals(session.optString("client"))) throw new Problem("请重新登录");
        if (session.optLong("expires") < System.currentTimeMillis() + 90000) {
            if (session.optString("refresh").isEmpty()) throw new Problem("登录已失效，请重新授权");
            JSONObject next =
                    validated(
                            json(
                                    t,
                                    AUTH + "/api/accounts/oauth/token",
                                    null,
                                    form(
                                            "grant_type",
                                            "refresh_token",
                                            "client_id",
                                            owner(),
                                            "refresh_token",
                                            session.getString("refresh"),
                                            "resource",
                                            API)),
                            session,
                            owner());
            vault.save("session", next);
            session = next;
        }
        return session.getString("access");
    }

    boolean logout(Task t) throws Exception {
        JSONObject old = session;
        vault.save("session", new JSONObject());
        session = new JSONObject();
        try {
            if (old.optString("refresh").isEmpty()) return false;
            json(
                    t,
                    AUTH + "/api/accounts/oauth/revoke",
                    null,
                    form(
                            "token",
                            old.getString("refresh"),
                            "token_type_hint",
                            "refresh_token",
                            "client_id",
                            old.getString("client")));
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    List<Model> models(Task t) throws Exception {
        JSONArray items = json(t, API + "/models", token(t), null).getJSONArray("models");
        ArrayList<Model> out = new ArrayList<>();
        for (int i = 0; i < items.length(); i++) {
            JSONObject row = items.getJSONObject(i);
            if ("list".equals(row.optString("visibility")) && !row.optString("slug").isEmpty())
                out.add(new Model(row));
        }
        if (out.isEmpty()) throw new Problem("当前账号未返回可用模型，请检查套餐授权");
        return out;
    }

    Stream chat(Task t, JSONObject request, long start, Paint render) throws Exception {
        String access = token(t);
        JSONObject reasoning = request.optJSONObject("reasoning");
        boolean summaries = reasoning != null && reasoning.has("summary");
        HttpsURLConnection h;
        try {
            h = connect(t, API + "/responses", access, request.toString(), true);
        } catch (Problem e) {
            if (!summaries || !e.rejectSummary) throw e;
            t.check();
            reasoning.remove("summary");
            if (reasoning.length() == 0) request.remove("reasoning");
            summaries = false;
            h = connect(t, API + "/responses", access, request.toString(), true);
        }
        Stream s =
                new Stream(
                        summaries,
                        !request.has("tools")
                                ? WebSearch.Mode.OFF
                                : "required".equals(request.optString("tool_choice"))
                                        ? WebSearch.Mode.ALWAYS
                                        : WebSearch.Mode.AUTO);
        try (BufferedReader r =
                new BufferedReader(new InputStreamReader(h.getInputStream(), UTF_8))) {
            long paint = 0;
            String stage = "";
            while (!s.done) {
                String line = r.readLine();
                t.check();
                long now = SystemClock.elapsedRealtime();
                if (s.line(line, now - start)
                        && (!stage.equals(s.web.state())
                                || (now - paint > 130
                                        && (s.text.length() > 0 || s.summarySize > 0)))) {
                    paint = now;
                    stage = s.web.state();
                    render.update(
                            s.text.toString(), s.summary(), s.first, stage, s.web.citations());
                }
                if (line == null) break;
            }
            s.finish();
            t.check();
            return s;
        } catch (WebSearch.Unavailable e) {
            throw new Problem(e.getMessage());
        } finally {
            h.disconnect();
        }
    }
}
