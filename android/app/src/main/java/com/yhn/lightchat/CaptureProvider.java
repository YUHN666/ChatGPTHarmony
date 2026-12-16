package com.yhn.lightchat;

import android.content.*;
import android.database.*;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.*;
import java.util.UUID;

/** A single-use URI grant for the system camera. No filesystem paths from the caller. */
public final class CaptureProvider extends ContentProvider {
    static final String AUTHORITY = "com.yhn.lightchat.capture";

    static Uri create(Context c) throws IOException {
        File[] stale = c.getCacheDir().listFiles((dir, n) -> n.matches("[0-9a-f-]{36}\\.jpg"));
        if (stale != null)
            for (File old : stale)
                if (old.lastModified() < System.currentTimeMillis() - 86400000L) old.delete();
        File f = new File(c.getCacheDir(), UUID.randomUUID() + ".jpg");
        if (!f.createNewFile()) throw new IOException();
        return Uri.parse("content://" + AUTHORITY + "/" + f.getName());
    }

    static File file(Context c, Uri u) {
        if (!AUTHORITY.equals(u.getAuthority())
                || !u.getEncodedPath().matches("/[0-9a-f-]{36}\\.jpg"))
            throw new IllegalArgumentException();
        return new File(c.getCacheDir(), u.getLastPathSegment());
    }

    public boolean onCreate() {
        return true;
    }

    public String getType(Uri uri) {
        return "image/jpeg";
    }

    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        return ParcelFileDescriptor.open(
                file(getContext(), uri),
                ParcelFileDescriptor.parseMode(mode) & ~ParcelFileDescriptor.MODE_CREATE);
    }

    public Cursor query(Uri uri, String[] columns, String where, String[] args, String order) {
        if (columns == null)
            columns = new String[] {OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
        File f = file(getContext(), uri);
        MatrixCursor cursor = new MatrixCursor(columns);
        MatrixCursor.RowBuilder row = cursor.newRow();
        for (String col : columns) {
            if (col.equals(OpenableColumns.SIZE)) row.add(f.length());
            else row.add(col.equals(OpenableColumns.DISPLAY_NAME) ? f.getName() : null);
        }
        return cursor;
    }

    public int delete(Uri u, String s, String[] a) {
        throw new UnsupportedOperationException();
    }

    public Uri insert(Uri u, ContentValues v) {
        throw new UnsupportedOperationException();
    }

    public int update(Uri u, ContentValues v, String s, String[] a) {
        throw new UnsupportedOperationException();
    }
}
