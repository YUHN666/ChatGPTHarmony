package com.yhn.lightchat;

import static com.yhn.lightchat.Offline.*;
import static com.yhn.lightchat.Protocol.*;

import java.io.*;
import java.net.*;
import java.security.cert.Certificate;
import java.util.*;

import javax.net.ssl.HttpsURLConnection;

/** Run in a separate JVM. All HTTPS requests terminate in this in-memory connection. */
public class DavOffline {
    static int response;
    static byte[] body;
    static int requests;

    static class Connection extends HttpsURLConnection {
        final ByteArrayOutputStream sent = new ByteArrayOutputStream();

        Connection(URL url) {
            super(url);
            requests++;
        }

        public void connect() {}

        public void disconnect() {}

        public boolean usingProxy() {
            return false;
        }

        public String getCipherSuite() {
            return "test";
        }

        public Certificate[] getLocalCertificates() {
            return null;
        }

        public Certificate[] getServerCertificates() {
            return null;
        }

        public OutputStream getOutputStream() {
            return sent;
        }

        public InputStream getInputStream() {
            return new ByteArrayInputStream(body);
        }

        public int getResponseCode() {
            check(url.toString().startsWith("https://dav.jianguoyun.com/dav/LightChat/lc-"));
            check(!getInstanceFollowRedirects() && !getUseCaches());
            check("Basic YTpi".equals(getRequestProperty("Authorization")));
            if (getRequestMethod().equals("PUT")) {
                check(getDoOutput() && sent.size() == fixedContentLength);
                body = sent.toByteArray();
            } else check(getRequestMethod().equals("GET") && sent.size() == 0);
            return response;
        }
    }

    public static void main(String[] args) throws Exception {
        URL.setURLStreamHandlerFactory(
                protocol -> {
                    if (!protocol.equals("https") && !protocol.equals("http")) return null;
                    return new URLStreamHandler() {
                        protected URLConnection openConnection(URL u) {
                            if (!protocol.equals("https")) throw new AssertionError(protocol);
                            return new Connection(u);
                        }
                    };
                });
        String space = NutSync.space("alice"), file = "lc-" + space + "-phone.bin";
        Api.Task task = new Api.Task();
        NutDav dav = new NutDav(task, obj("user", "a", "appPassword", "b"));
        response = 404;
        check(dav.test(space).contains("未找到") && requests == 2);
        reject(() -> dav.get("../file.bin"));
        check(requests == 2);
        byte[] bytes = new byte[70000];
        rng.nextBytes(bytes);
        for (int code : new int[] {200, 201, 204}) {
            response = code;
            dav.put(file, bytes);
            response = 200;
            check(Arrays.equals(bytes, dav.get(file)));
        }
        for (int code : new int[] {301, 302, 307, 401, 403, 409, 413, 429, 503, 507}) {
            response = code;
            reject(() -> dav.get(file));
            reject(() -> dav.put(file, bytes));
            check(task.http == null);
        }
        response = 200;
        body = new byte[ChatSync.LIMIT_BYTES + 1];
        reject(() -> dav.get(file));
        task.cancelled = true;
        int previous = requests;
        reject(() -> dav.get(file));
        check(previous == requests);
        System.out.println("WebDAV offline checks passed: " + checks);
    }
}
