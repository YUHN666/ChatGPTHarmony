package com.yhn.lightchat;

import java.io.*;
import java.net.*;
import java.nio.charset.*;
import java.util.*;
import java.util.regex.*;

import javax.net.ssl.*;

/** A one-shot, user-initiated read. Never use the API or WebDAV request builder here. */
final class WebPage {
    static final int MAX_BYTES = 2 * 1024 * 1024, MAX_CHARS = 32000;
    static final Pattern CHARSET =
            Pattern.compile("(?i)charset\\s*=\\s*['\"]?([a-zA-Z0-9._-]{1,40})");
    static final Pattern ENTITY =
            Pattern.compile("&(#(?:[xX][0-9a-fA-F]{1,6}|[0-9]{1,7})|[A-Za-z]{2,9});");
    final String host, text;
    final boolean cut;

    WebPage(String host, String content) throws Api.Problem {
        this.host = host;
        if (content.isEmpty()) throw new Api.Problem("未找到可读正文，动态网页请复制正文或上传截图。");
        cut = content.length() > MAX_CHARS;
        int n = Math.min(content.length(), MAX_CHARS);
        if (Character.isHighSurrogate(content.charAt(n - 1))) n--;
        text = content.substring(0, n);
    }

    Protocol.FilePart attachment() {
        return new Protocol.FilePart(
                "网页 · " + host, "以下为用户选取的网页资料（" + host + (cut ? "，仅截取开头" : "") + "）\n" + text);
    }

    static URL url(String raw) throws Exception {
        if (!WebSearch.link(raw)) throw new Api.Problem("请输入完整的公开 HTTPS 网页地址");
        URL u = new URL(raw);
        if (!"https".equals(u.getProtocol())
                || (u.getPort() != -1 && u.getPort() != 443)
                || u.getHost().toLowerCase(Locale.ROOT).endsWith(".local")
                || u.getHost().toLowerCase(Locale.ROOT).endsWith(".localhost")
                || !u.getHost().matches("(?i)[a-z0-9.-]+\\.[a-z][a-z0-9-]+"))
            throw new Api.Problem("仅支持使用域名和默认端口的公开 HTTPS 网页");
        return u;
    }

    static void checkAddress(InetAddress address) throws IOException {
        byte[] a = address.getAddress();
        int x = a[0] & 255, y = a[1] & 255;
        if (address.isAnyLocalAddress()
                || address.isLoopbackAddress()
                || address.isLinkLocalAddress()
                || address.isSiteLocalAddress()
                || address.isMulticastAddress()
                || (a.length == 16 && ((x & 224) != 32 || x == 32 && y == 2))
                || (a.length == 4
                        && (x == 0
                                || x >= 224
                                || x == 100 && y >= 64 && y <= 127
                                || x == 198 && (y == 18 || y == 19))))
            throw new Api.Problem("仅允许读取公网网页");
    }

    // Check the actual peer again before TLS, even if DNS changed after validation.
    private static final class PublicTLS extends SSLSocketFactory {
        final SSLSocketFactory base = HttpsURLConnection.getDefaultSSLSocketFactory();

        public String[] getDefaultCipherSuites() {
            return base.getDefaultCipherSuites();
        }

        public String[] getSupportedCipherSuites() {
            return base.getSupportedCipherSuites();
        }

        public Socket createSocket(Socket s, String host, int port, boolean close)
                throws IOException {
            checkAddress(s.getInetAddress());
            return base.createSocket(s, host, port, close);
        }

        public Socket createSocket(String h, int p) throws IOException {
            throw new IOException();
        }

        public Socket createSocket(String h, int p, InetAddress l, int lp) throws IOException {
            throw new IOException();
        }

        public Socket createSocket(InetAddress a, int p) throws IOException {
            throw new IOException();
        }

        public Socket createSocket(InetAddress a, int p, InetAddress l, int lp) throws IOException {
            throw new IOException();
        }
    }

    interface Resolver {
        InetAddress[] resolve(String host) throws UnknownHostException;
    }

    static WebPage read(Api.Task task, String address) throws Exception {
        return read(task, address, InetAddress::getAllByName);
    }

    static WebPage read(Api.Task task, String address, Resolver dns) throws Exception {
        URL target = url(address);
        for (int hops = 0; hops <= 4; hops++) {
            task.check();
            try {
                for (InetAddress a : dns.resolve(target.getHost())) checkAddress(a);
            } catch (UnknownHostException e) {
                throw new Api.Problem("无法解析网页域名，请检查链接和网络。");
            }
            HttpsURLConnection h = (HttpsURLConnection) target.openConnection(Proxy.NO_PROXY);
            task.http = h;
            try {
                task.check();
                h.setSSLSocketFactory(new PublicTLS());
                h.setInstanceFollowRedirects(false);
                h.setUseCaches(false);
                h.setConnectTimeout(12000);
                h.setReadTimeout(18000);
                h.setRequestProperty("User-Agent", "LightChat/2.6 (Android; webpage reader)");
                h.setRequestProperty(
                        "Accept", "text/html, text/plain, application/xhtml+xml, text/markdown");
                int code = h.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String next = h.getHeaderField("Location");
                    if (next == null) throw new Api.Problem("网页跳转缺少地址");
                    target = url(new URL(target, next).toExternalForm());
                    continue;
                }
                if (code != 200) throw new Api.Problem("网页读取失败（HTTP " + code + "），请尝试公开链接或粘贴正文。");
                if (h.getContentLengthLong() > MAX_BYTES)
                    throw new Api.Problem("网页超过 2 MiB，请改为粘贴正文。");
                try (InputStream in = h.getInputStream();
                        ByteArrayOutputStream data = new ByteArrayOutputStream()) {
                    byte[] buf = new byte[16384];
                    int n;
                    while ((n = in.read(buf)) != -1) {
                        task.check();
                        if (data.size() + n > MAX_BYTES)
                            throw new Api.Problem("网页超过 2 MiB，请改为粘贴正文。");
                        data.write(buf, 0, n);
                    }
                    return parse(target.getHost(), h.getContentType(), data.toByteArray());
                }
            } finally {
                task.http = null;
                h.disconnect();
            }
        }
        throw new Api.Problem("网页跳转次数过多，请粘贴最终地址。");
    }

    static WebPage parse(String host, String type, byte[] data) throws Exception {
        String mime = type == null ? "" : type.split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
        boolean html = mime.equals("text/html") || mime.equals("application/xhtml+xml");
        if (!html && !mime.equals("text/plain") && !mime.equals("text/markdown"))
            throw new Api.Problem("只支持 HTML 和纯文本，PDF 等请用「选择文件」。");
        Matcher charset = CHARSET.matcher(type);
        String encoding = "UTF-8";
        if (charset.find()) encoding = charset.group(1);
        else if (html) {
            charset =
                    CHARSET.matcher(
                            new String(
                                    data,
                                    0,
                                    Math.min(4096, data.length),
                                    StandardCharsets.ISO_8859_1));
            if (charset.find()) encoding = charset.group(1);
        }
        if ("gb2312".equalsIgnoreCase(encoding)) encoding = "GB18030";
        try {
            if (!Charset.isSupported(encoding)) throw new Api.Problem("无法识别网页编码，请粘贴正文。");
        } catch (IllegalCharsetNameException e) {
            throw new Api.Problem("无法识别网页编码，请粘贴正文。");
        }
        String raw = new String(data, Charset.forName(encoding));
        return new WebPage(host, (html ? extract(raw) : raw).trim());
    }

    private static final Pattern RAW_END = Pattern.compile("(?i)</(script|style)\\s*>");

    static String extract(String raw) {
        StringBuilder text = new StringBuilder();
        String hidden = "";
        Matcher rawEnd = RAW_END.matcher(raw);
        for (int i = 0; i < raw.length(); ) {
            if (raw.startsWith("<!--", i)) {
                int e = raw.indexOf("-->", i + 4);
                if (e < 0) break;
                i = e + 3;
                continue;
            }
            if (raw.charAt(i) != '<') {
                int end = raw.indexOf('<', i);
                if (end < 0) end = raw.length();
                if (hidden.isEmpty()) text.append(raw, i, end);
                i = end;
                continue;
            }
            if (i + 1 < raw.length()
                    && !Character.isLetter(raw.charAt(i + 1))
                    && "/!?".indexOf(raw.charAt(i + 1)) < 0) {
                if (hidden.isEmpty()) text.append('<');
                i++;
                continue;
            }
            int end = raw.indexOf('>', i + 1);
            if (end < 0) break;
            int start = i + 1;
            boolean close = start < end && raw.charAt(start) == '/';
            if (close) start++;
            int stop = start;
            while (stop < end && Character.isLetterOrDigit(raw.charAt(stop))) stop++;
            String tag = raw.substring(start, stop).toLowerCase(Locale.ROOT);
            i = end + 1;
            if (!close
                    && (tag.equals("script") || tag.equals("style"))
                    && raw.charAt(end - 1) != '/') {
                rawEnd.region(i, raw.length());
                boolean found = false;
                while (rawEnd.find())
                    if (rawEnd.group(1).equalsIgnoreCase(tag)) {
                        i = rawEnd.end();
                        found = true;
                        break;
                    }
                if (!found) break;
                continue;
            }
            if (!close && tag.equals("body") && hidden.equals("head")) hidden = "";
            if (!hidden.isEmpty()) {
                if (close && hidden.equals(tag)) hidden = "";
                continue;
            }
            switch (tag) {
                case "head":
                case "noscript":
                case "iframe":
                case "svg":
                case "nav":
                case "footer":
                case "form":
                case "template":
                    if (!close && raw.charAt(end - 1) != '/') hidden = tag;
                    break;
                case "p":
                case "br":
                case "li":
                case "div":
                case "pre":
                case "tr":
                case "section":
                case "article":
                case "h1":
                case "h2":
                case "h3":
                case "h4":
                case "h5":
                case "h6":
                    text.append('\n');
                    break;
                case "td":
                case "th":
                    text.append(' ');
                    break;
            }
        }
        Matcher m = ENTITY.matcher(text);
        StringBuffer decoded = new StringBuffer();
        while (m.find()) {
            String s = m.group(1), value = m.group();
            switch (s) {
                case "amp":
                    value = "&";
                    break;
                case "lt":
                    value = "<";
                    break;
                case "gt":
                    value = ">";
                    break;
                case "quot":
                    value = "\"";
                    break;
                case "apos":
                    value = "'";
                    break;
                case "nbsp":
                    value = " ";
                    break;
                case "mdash":
                    value = "—";
                    break;
                case "hellip":
                    value = "…";
                    break;
                default:
                    if (s.startsWith("#")) {
                        boolean hex = s.charAt(1) == 'x' || s.charAt(1) == 'X';
                        int cp = Integer.parseInt(s.substring(hex ? 2 : 1), hex ? 16 : 10);
                        if (Character.isValidCodePoint(cp))
                            value = new String(Character.toChars(cp));
                    }
            }
            m.appendReplacement(decoded, Matcher.quoteReplacement(value));
        }
        m.appendTail(decoded);
        return decoded.toString()
                .replaceAll("[\\t\\r ]+", " ")
                .replaceAll("\\n[ \\n]+", "\n")
                .trim();
    }
}
