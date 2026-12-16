package com.oneuibook.prism;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.FileNotFoundException;
import java.util.List;
import java.util.regex.Pattern;

/**
 * B1B4: hands the TV launcher the cover pictures of Prism's home-screen cards. Read-only, and only the PNG copies
 * {@link TvHome#posterUri} made in its own folder: a name is 24 hex digits, so no path can reach anything else.
 */
public final class TvArtProvider extends ContentProvider {
    static final String AUTHORITY = "com.oneuibook.prism.tvart";
    private static final Pattern NAME = Pattern.compile("[0-9a-f]{24}\\.png");

    static File dir(Context c) {
        File d = new File(c.getCacheDir(), "tvart");
        if (!d.isDirectory()) d.mkdirs();
        return d;
    }

    @Override public boolean onCreate() { return true; }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (!"r".equals(mode)) throw new SecurityException("read-only");
        List<String> seg = uri.getPathSegments();
        if (seg.size() != 1 || !NAME.matcher(seg.get(0)).matches()) throw new FileNotFoundException();
        File f = new File(dir(getContext()), seg.get(0));
        if (!f.isFile()) throw new FileNotFoundException();
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public String getType(Uri uri) { return "image/png"; }
    @Override public Cursor query(Uri uri, String[] p, String s, String[] a, String o) { return null; }
    @Override public Uri insert(Uri uri, ContentValues v) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri, String s, String[] a) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues v, String s, String[] a) { throw new UnsupportedOperationException(); }
}
