package com.yhn.lightchat;

import static com.yhn.lightchat.Protocol.*;

import android.content.ContentResolver;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.DocumentsContract.Document;

import org.json.*;

import java.io.*;
import java.security.*;
import java.util.*;

/** Access only a user-selected document or a dedicated directory via the Android file picker. */
final class SyncFiles {
    static final String CONFIG = "syncFolder";
    static final String EXT = ".lcchat";
    final ContentResolver resolver;

    SyncFiles(ContentResolver resolver) {
        this.resolver = resolver;
    }

    static void validate(Uri uri) throws IOException {
        if (uri == null
                || !"content".equals(uri.getScheme())
                || uri.getAuthority() == null
                || CaptureProvider.AUTHORITY.equals(uri.getAuthority())) throw new IOException();
    }

    byte[] read(Uri uri) throws IOException {
        validate(uri);
        try (InputStream in = resolver.openInputStream(uri);
                ByteArrayOutputStream data = new ByteArrayOutputStream()) {
            if (in == null) throw new IOException();
            byte[] buf = new byte[32768];
            int n;
            while ((n = in.read(buf)) != -1) {
                if (data.size() + n > ChatSync.LIMIT_BYTES)
                    throw new Api.Problem("加密记录文件超过 16 MiB 上限");
                data.write(buf, 0, n);
            }
            return data.toByteArray();
        }
    }

    void write(Uri uri, byte[] encrypted) throws IOException {
        validate(uri);
        try (OutputStream out = resolver.openOutputStream(uri, "wt")) {
            if (out == null) throw new IOException();
            out.write(encrypted);
        }
    }

    static String message(Exception e) {
        if (e instanceof Api.Problem || e instanceof NutSync.Issue) return e.getMessage();
        if (e instanceof GeneralSecurityException || e instanceof JSONException)
            return "同步口令或 ChatGPT 账号不匹配，或文件已损坏。本机对话未被替换。";
        if (e instanceof SecurityException) return "文件访问授权失效，请重新选择同步位置。";
        if ("size".equals(e.getMessage())) return "记录超过 16 MiB 同步上限。请先保留本机数据。";
        return "文件读写失败，请检查云盘连接和文件权限，或改用加密文件导入导出。";
    }

    static JSONObject setup(Uri tree, byte[] key, boolean auto) throws Exception {
        validate(tree);
        return obj(
                "uri",
                tree.toString(),
                "key",
                b64(key),
                "device",
                UUID.randomUUID().toString(),
                "auto",
                auto);
    }

    static boolean automatic(JSONObject library) {
        JSONObject cfg = library.optJSONObject(CONFIG);
        return cfg != null && cfg.optBoolean("auto");
    }

    // One writer per device. Other devices' files are never overwritten or removed.
    // Always read and authenticate the complete folder before publishing a merged snapshot.
    void exchange(JSONObject copy, Api.Task task) throws Exception {
        JSONObject cfg = copy.getJSONObject(CONFIG);
        Uri tree = Uri.parse(cfg.getString("uri"));
        validate(tree);
        byte[] key = bin(cfg.getString("key"));
        String id = DocumentsContract.getTreeDocumentId(tree);
        Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, id);
        String mine = "LightChat-" + cfg.getString("device") + EXT;
        Uri destination = null;
        List<Uri> files = new ArrayList<>();
        String[] columns = {
            Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE
        };
        try (Cursor cursor = resolver.query(children, columns, null, null, null)) {
            if (cursor == null
                    || cursor.getExtras().getBoolean(DocumentsContract.EXTRA_LOADING)
                    || cursor.getExtras().getString(DocumentsContract.EXTRA_ERROR) != null)
                throw new Api.Problem("同步目录尚未加载完成，请稍后重试");
            while (cursor.moveToNext()) {
                task.check();
                String name = cursor.getString(1);
                if (name == null
                        || !name.startsWith("LightChat-")
                        || !name.endsWith(EXT)
                        || Document.MIME_TYPE_DIR.equals(cursor.getString(2))) continue;
                Uri file = DocumentsContract.buildDocumentUriUsingTree(tree, cursor.getString(0));
                if (name.equals(mine)) {
                    if (destination != null) throw new Api.Problem("发现重复的本机同步文件，请先整理目录");
                    destination = file;
                } else files.add(file);
                if (files.size() > 32) throw new Api.Problem("同步目录中记录文件过多，请选择专用目录");
            }
        }
        long total = 0;
        for (Uri file : files) {
            task.check();
            byte[] data = read(file);
            total += data.length;
            if (total > 64L * 1024 * 1024) throw new Api.Problem("同步目录超过 64 MiB，请检查文件");
            ChatSync.merge(copy, ChatSync.decrypt(data, key));
        }
        task.check();
        if (destination != null) {
            // Validate the previous snapshot and recover any missing turns before replacing it.
            byte[] previous = read(destination);
            if (previous.length != 0) {
                JSONObject own = ChatSync.decrypt(previous, key);
                ChatSync.merge(copy, own);
                if (own.toString().equals(ChatSync.portable(copy).toString())) {
                    cfg.put("last", System.currentTimeMillis());
                    return;
                }
            }
        }
        byte[] encrypted = ChatSync.encrypt(copy, key);
        task.check();
        if (destination == null) {
            Uri dir = DocumentsContract.buildDocumentUriUsingTree(tree, id);
            destination =
                    DocumentsContract.createDocument(
                            resolver, dir, "application/octet-stream", mine);
        }
        write(destination, encrypted);
        if (!MessageDigest.isEqual(encrypted, read(destination)))
            throw new IOException("verification");
        cfg.put("last", System.currentTimeMillis());
    }
}
