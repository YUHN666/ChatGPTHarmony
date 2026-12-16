package com.yhn.lightchat;

import static com.yhn.lightchat.Offline.*;

import static java.nio.charset.StandardCharsets.UTF_8;

import java.io.*;
import java.net.*;
import java.util.*;

public class PageOffline {
    static int calls;

    static final class Fake extends DavOffline.Connection {
        Fake(URL u) {
            super(u);
        }

        public int getResponseCode() {
            calls++;
            check(
                    getRequestProperty("Authorization") == null
                            && getRequestProperty("Cookie") == null);
            check(getRequestMethod().equals("GET") && !getInstanceFollowRedirects());
            return url.getPath().equals("/article") ? 200 : 302;
        }

        public String getHeaderField(String k) {
            if (!k.equalsIgnoreCase("Location")) return null;
            return url.getPath().equals("/unsafe") ? "http://private.example.org/" : "/article";
        }

        public String getContentType() {
            return "text/html;charset=UTF-8";
        }

        public InputStream getInputStream() {
            return new ByteArrayInputStream("<p>示例正文</p>".getBytes(UTF_8));
        }
    }

    public static void main(String[] args) throws Exception {
        if (args.length == 1 && args[0].equals("--public-smoke")) {
            WebPage page =
                    WebPage.read(new Api.Task(), "https://www.iana.org/help/example-domains");
            check(
                    page.text.contains("Example Domains")
                            && page.text.contains("documentation purposes"));
            System.out.println("Public HTTPS reader OK");
            return;
        }
        for (String bad :
                new String[] {
                    "file:///a",
                    "http://example.org",
                    "https://user:pw@example.org",
                    "https://example.org:8080/a",
                    "https://127.0.0.1/",
                    "https://localhost/",
                    "https://[::1]/"
                }) reject(() -> WebPage.url(bad));
        for (String ip :
                new String[] {
                    "127.0.0.1",
                    "169.254.169.254",
                    "10.0.0.7",
                    "172.16.0.1",
                    "192.168.1.1",
                    "100.65.0.1",
                    "::1",
                    "fc00::1",
                    "fe80::1"
                }) reject(() -> WebPage.checkAddress(InetAddress.getByName(ip)));
        WebPage.checkAddress(InetAddress.getByName("8.8.8.8"));
        WebPage.checkAddress(InetAddress.getByName("2606:4700:4700::1111"));
        check(WebPage.url("https://example.org/docs?q=test").getHost().equals("example.org"));
        String html =
                "<html><head><title>hidden</title></head><body><nav>ignore</nav><h1>标题</h1><p>你好"
                    + " &amp;"
                    + " &#x4e2d;&#25991;</p><script>hidden</script><!--private--></body></html>";
        WebPage page =
                WebPage.parse("example.org", "text/html; charset=gb2312", html.getBytes("GB18030"));
        check(page.text.equals("标题\n你好 & 中文"));
        check(
                WebPage.extract(
                                "<head><script>if(a<b){}</script></head><body>1 <"
                                    + " 3<script>if(a<b)alert(0)</script>正文</body>")
                        .equals("1 < 3正文"));
        check(page.attachment().page.contains("example.org") && !page.attachment().image());
        check(
                WebPage.parse("example.org", "text/plain", "1 < 2".getBytes(UTF_8))
                        .text
                        .equals("1 < 2"));
        check(new WebPage("example.org", "字".repeat(40000)).cut);
        reject(() -> WebPage.parse("example.org", "application/json", "{}".getBytes(UTF_8)));
        reject(
                () ->
                        WebPage.parse(
                                "example.org",
                                "text/html",
                                "<script>alert(1)</script>".getBytes(UTF_8)));
        check(Api.problem(400, "{\"error\":{\"param\":\"tools[0]\"}}").getMessage().contains("联网"));
        check(
                Api.problem(403, "{\"error\":{\"message\":\"Web search is blocked\"}}")
                        .getMessage()
                        .contains("联网"));
        URL.setURLStreamHandlerFactory(
                protocol -> {
                    if (!protocol.equals("https") && !protocol.equals("http")) return null;
                    return new URLStreamHandler() {
                        protected URLConnection openConnection(URL u) {
                            throw new AssertionError();
                        }

                        protected URLConnection openConnection(URL u, Proxy p) {
                            check(p == Proxy.NO_PROXY && u.getProtocol().equals("https"));
                            return new Fake(u);
                        }
                    };
                });
        WebPage.Resolver publicIp = host -> new InetAddress[] {InetAddress.getByName("8.8.8.8")};
        Api.Task task = new Api.Task();
        check(WebPage.read(task, "https://example.org/start", publicIp).text.equals("示例正文"));
        check(calls == 2 && task.http == null);
        reject(() -> WebPage.read(task, "https://example.org/unsafe", publicIp));
        check(calls == 3 && task.http == null);
        reject(
                () ->
                        WebPage.read(
                                task,
                                "https://example.org/",
                                h -> new InetAddress[] {InetAddress.getLoopbackAddress()}));
        task.cancelled = true;
        reject(() -> WebPage.read(task, "https://example.org/", publicIp));
        check(calls == 3);
        System.out.println("Page offline checks passed: " + checks);
    }
}
