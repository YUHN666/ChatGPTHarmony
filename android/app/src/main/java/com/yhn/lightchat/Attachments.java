package com.yhn.lightchat;

import static com.yhn.lightchat.Protocol.*;

import android.content.*;
import android.database.Cursor;
import android.graphics.*;
import android.media.ExifInterface;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.webkit.MimeTypeMap;

import java.io.*;
import java.util.Locale;

final class Attachments {
    static FilePart read(ContentResolver r, Uri uri, boolean photo, int remaining)
            throws IOException {
        if (!"content".equals(uri.getScheme())
                || (!photo && CaptureProvider.AUTHORITY.equals(uri.getAuthority())))
            throw new Api.Problem("请选择系统文件管理器中的文件");
        String name = null;
        try (Cursor c =
                r.query(uri, new String[] {OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) name = c.getString(0);
        } catch (RuntimeException ignored) {
        }
        if (name == null || name.isEmpty()) name = "attachment";
        name = name.replaceAll("[/\\\\\\p{Cntrl}]", "_");
        if (name.length() > 140) name = name.substring(name.length() - 140);
        String ext = name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
        String mime = r.getType(uri);
        if (mime == null || mime.equals("application/octet-stream"))
            mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
        if (ext.matches("md|txt|java|ts|js|cpp|c|h|py|log|kt|rs|go|yaml|yml|sql"))
            mime = "text/plain";
        if (mime == null || !mime.matches("[a-zA-Z0-9.+-]+/[a-zA-Z0-9.+-]+"))
            mime = "application/octet-stream";
        boolean image = mime.startsWith("image/");
        int max = image ? 40 * 1024 * 1024 : remaining;
        byte[] raw;
        try (InputStream in = r.openInputStream(uri);
                ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            if (in == null) throw new IOException();
            byte[] buf = new byte[32768];
            int n;
            while ((n = in.read(buf)) != -1) {
                if (n + out.size() > max)
                    throw new Api.Problem(image ? "单张原图不能超过 40 MB" : "附件合计不能超过 12 MB");
                out.write(buf, 0, n);
            }
            raw = out.toByteArray();
        }
        if (raw.length == 0) throw new Api.Problem("文件为空，无法添加");
        if (WorkbookReader.accepts(name)) {
            try {
                FilePart part = new FilePart(name, WorkbookReader.parse(name, raw), 0, raw.length);
                if (part.size > remaining) throw new Api.Problem("附件合计不能超过 12 MiB");
                return part;
            } catch (SheetData.Error e) {
                throw new Api.Problem(e.getMessage());
            }
        }
        if (image) {
            byte[] jpg = jpeg(raw);
            if (jpg.length > remaining) throw new Api.Problem("附件合计不能超过 12 MB");
            return new FilePart(
                    photo ? "拍照.jpg" : name.replaceFirst("\\.[^.]*$", "") + ".jpg",
                    "image/jpeg",
                    jpg);
        }
        return new FilePart(name, mime, raw);
    }

    static byte[] jpeg(byte[] bytes) throws IOException {
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(bytes, 0, bytes.length, opts);
        int edge = Math.max(opts.outHeight, opts.outWidth);
        if (edge < 1 || edge > 65535) throw new Api.Problem("图片尺寸或格式不支持");
        opts.inJustDecodeBounds = false;
        opts.inSampleSize = 1;
        while (edge / opts.inSampleSize > 3072) opts.inSampleSize *= 2;
        int orientation = 1;
        try {
            orientation =
                    new ExifInterface(new ByteArrayInputStream(bytes))
                            .getAttributeInt(ExifInterface.TAG_ORIENTATION, 1);
        } catch (IOException ignored) {
        }
        Bitmap src = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, opts);
        if (src == null) throw new Api.Problem("无法读取图片，请改用 JPEG 或 PNG");
        float scale = Math.min(1f, 2048f / Math.max(src.getWidth(), src.getHeight()));
        Matrix m = new Matrix();
        m.setScale(scale, scale);
        if (orientation == 3 || orientation == 4) m.postRotate(180);
        if (orientation == 5 || orientation == 6) m.postRotate(90);
        if (orientation == 7 || orientation == 8) m.postRotate(-90);
        if (orientation == 2 || orientation == 4 || orientation == 5 || orientation == 7)
            m.postScale(-1, 1);
        RectF bounds = new RectF(0, 0, src.getWidth(), src.getHeight());
        m.mapRect(bounds);
        m.postTranslate(-bounds.left, -bounds.top);
        Bitmap dest =
                Bitmap.createBitmap(
                        Math.max(1, Math.round(bounds.width())),
                        Math.max(1, Math.round(bounds.height())),
                        Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(dest);
        canvas.drawColor(Color.WHITE);
        canvas.drawBitmap(src, m, new Paint(Paint.FILTER_BITMAP_FLAG));
        src.recycle();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try {
            if (!dest.compress(Bitmap.CompressFormat.JPEG, 90, out)) throw new IOException();
            return out.toByteArray();
        } finally {
            dest.recycle();
        }
    }
}
