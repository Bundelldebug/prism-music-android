package com.oneuibook.prism;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.util.LruCache;
import android.view.View;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/** Tiny image pipeline: memory LRU + disk cache + de-duplicated network fetches. */
final class Img {
    private Img() {}

    static File dir;
    private static final LruCache<String, Bitmap> MEM = new LruCache<String, Bitmap>(
            (int) Math.min(Runtime.getRuntime().maxMemory() / 6, 96L * 1024 * 1024)) {
        @Override protected int sizeOf(String k, Bitmap b) { return b.getByteCount(); }
    };
    private static final Map<String, List<Consumer<Bitmap>>> PENDING = new HashMap<>();

    static Context appContext;
    /** Capped thread pool so image decoding never starves the UI thread. */
    private static final java.util.concurrent.ExecutorService POOL = java.util.concurrent.Executors.newFixedThreadPool(
            Math.max(2, Math.min(4, Runtime.getRuntime().availableProcessors())));
    /** Downloads have their own threads: a slow server must not hold back pictures that are already on the disk. */
    private static final java.util.concurrent.ExecutorService NET = java.util.concurrent.Executors.newFixedThreadPool(8, r -> {
        Thread t = new Thread(r, "prism-img-net");
        t.setDaemon(true);
        return t;
    });
    private static final long MAX_BYTES = 12L * 1024 * 1024;
    private static final LruCache<Bitmap, int[]> PAL_CACHE = new LruCache<>(16);
    private static final LruCache<Bitmap, Boolean> DARK_CACHE = new LruCache<>(64);
    private static final char[] HEX = "0123456789abcdef".toCharArray();
    private static final ThreadLocal<MessageDigest> SHA1 = new ThreadLocal<>();

    static void trimMemory(int level) {
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL) {
            MEM.evictAll();
            PAL_CACHE.evictAll();
            DARK_CACHE.evictAll();
        } else if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) {
            MEM.trimToSize(Math.max(1, MEM.maxSize() / 2));
            DARK_CACHE.evictAll();
        }
    }

    static void init(Context c) {
        appContext = c.getApplicationContext();
        dir = new File(c.getCacheDir(), "img");
        dir.mkdirs();
    }

    static Bitmap cached(String url) { return url == null ? null : MEM.get(url); }

    /** Puts a picture in the memory cache as if it had been downloaded (screen tests). */
    static void remember(String url, Bitmap b) { if (url != null && b != null) MEM.put(url, b); }

    /** Shape of a YouTube video's own picture. */
    static final float VIDEO_ASPECT = 16f / 9f;
    private static final java.util.regex.Pattern YT_FRAME = java.util.regex.Pattern.compile(
            "^(https://(?:i\\d*\\.ytimg\\.com|img\\.youtube\\.com)/vi(?:_webp)?/[\\w-]{11}/)[^?]*?(\\.\\w+)(?:\\?.*)?$");

    /**
     * An ordinary YouTube video's picture (16:9) rather than a song's square cover. YouTube Music serves song covers
     * from googleusercontent.com and only video frames from ytimg.com, so the address alone tells — it also survives
     * the queue, saved playlists and Override, which carry nothing but the address.
     */
    static boolean isWide(String url) { return url != null && url.contains("/vi") && YT_FRAME.matcher(url).matches(); }

    /** Width of a track thumbnail {@code h} tall: square for a song, 16:9 at the same height for a video. */
    static int thumbW(String url, int h) { return isWide(url) ? Math.round(h * VIDEO_ASPECT) : h; }

    /** The largest rendition of a video's picture; not every video has one (404), so load it on top of the normal one. */
    static String videoHiRes(String url) {
        if (url == null) return null;
        java.util.regex.Matcher m = YT_FRAME.matcher(url);
        return m.matches() ? m.group(1) + "maxresdefault" + m.group(2) : null;
    }

    /** Fills {@code dst} with the middle of the picture (no stretching); for a shader's local matrix. */
    static void centreCrop(Matrix m, Bitmap b, RectF dst) {
        float s = Math.max(dst.width() / b.getWidth(), dst.height() / b.getHeight());
        m.setScale(s, s);
        m.postTranslate(dst.centerX() - b.getWidth() * s / 2f, dst.centerY() - b.getHeight() * s / 2f);
    }

    /** Warms the cache (background decode) so a later setUrl shows the image at once. */
    static void prefetch(String url) { load(url, b -> {}); }

    /** Swaps every artwork view showing {@code from} to {@code to}, anywhere under {@code v} (no rebuilds). */
    static void replaceArt(View v, String from, String to) {
        if (v instanceof ArtView) {
            ArtView a = (ArtView) v;
            if (from.equals(a.url)) a.setUrl(to);
        }
        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) replaceArt(g.getChildAt(i), from, to);
        }
    }

    static void load(String url, Consumer<Bitmap> cb) {
        if (url == null || url.isEmpty()) { cb.accept(null); return; }
        Bitmap b = MEM.get(url);
        if (b != null) { cb.accept(b); return; }
        synchronized (PENDING) {
            List<Consumer<Bitmap>> l = PENDING.get(url);
            if (l != null) { l.add(cb); return; }
            l = new ArrayList<>();
            l.add(cb);
            PENDING.put(url, l);
        }
        if (url.startsWith("content://") || url.startsWith("file://")) { POOL.execute(() -> deliver(url, localArt(url))); return; }
        if (!url.startsWith("https://") && !NasMusic.isCover(url)) { deliver(url, null); return; }
        POOL.execute(() -> {
            if (dir == null) { deliver(url, null); return; }
            File file = new File(dir, hash(url));
            if (file.exists()) { deliver(url, decode(url, file)); return; }
            NET.execute(() -> {
                try { if (NasMusic.isCover(url)) NasMusic.saveCover(url, file, partOf(file)); else download(url, file); } catch (Exception ignored) {}
                POOL.execute(() -> deliver(url, decode(url, file)));
            });
        });
    }

    /** Puts the picture in the memory cache and hands it to everyone who asked for it. */
    private static void deliver(String url, Bitmap bitmap) {
        if (bitmap != null) MEM.put(url, bitmap);
        Spotify.MAIN.post(() -> {
            List<Consumer<Bitmap>> waiting;
            synchronized (PENDING) { waiting = PENDING.remove(url); }
            if (waiting != null) for (Consumer<Bitmap> c : waiting) c.accept(bitmap);
        });
    }

    /** Saves the picture behind {@code url} to {@code file}; follows up to three redirects, https only. */
    private static void download(String url, File file) throws Exception {
        String address = url;
        for (int hop = 0; hop <= 3 && address != null && address.startsWith("https://"); hop++) {
            HttpURLConnection connection = (HttpURLConnection) new URL(address).openConnection();
            try {
                connection.setInstanceFollowRedirects(false);
                connection.setConnectTimeout(15000);
                connection.setReadTimeout(20000);
                int code = connection.getResponseCode();
                if (code != 301 && code != 302 && code != 303 && code != 307 && code != 308) {
                    if (code == 200 && connection.getContentLengthLong() <= MAX_BYTES) saveBody(connection, file);
                    return;
                }
                String location = connection.getHeaderField("Location");
                address = location == null || location.isEmpty() ? null : new URL(new URL(address), location).toString();
            } finally {
                connection.disconnect();
            }
        }
    }

    private static File partOf(File file) { return new File(dir, file.getName() + "." + Thread.currentThread().getId() + ".part"); }

    private static void saveBody(HttpURLConnection connection, File file) throws Exception {
        File part = partOf(file);
        long total = 0L;
        try (InputStream in = connection.getInputStream(); FileOutputStream out = new FileOutputStream(part)) {
            byte[] buf = new byte[16384];
            int n;
            while (total <= MAX_BYTES && (n = in.read(buf)) > 0) {
                total += n;
                out.write(buf, 0, n);
            }
        }
        if (total > MAX_BYTES) part.delete();
        else part.renameTo(file);
    }

    /** Decodes no larger than ~640px: smaller bitmaps upload faster and keep scrolling smooth. */
    private static Bitmap decode(String url, File file) {
        try {
            BitmapFactory.Options probe = new BitmapFactory.Options();
            probe.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(file.getAbsolutePath(), probe);
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inPreferredConfig = Bitmap.Config.ARGB_8888;
            o.inSampleSize = 1;
            int keep = url.contains("/maxresdefault.") ? 1280 : 640;   // a video picture shown across the whole screen
            while (Math.max(probe.outWidth, probe.outHeight) / (o.inSampleSize * 2) >= keep) o.inSampleSize *= 2;
            return BitmapFactory.decodeFile(file.getAbsolutePath(), o);
        } catch (Exception e) {
            return null;
        }
    }

    /** Allows local file:// artwork strictly under app-private covers or cache directories (blocks shared_prefs/arbitrary FS). */
    static boolean isAllowedLocalArtFile(String rawPath) {
        if (rawPath == null || rawPath.isEmpty() || appContext == null) return false;
        try {
            String path = rawPath;
            if (path.startsWith("file://")) path = path.substring(7);
            int q = path.indexOf('?');
            if (q >= 0) path = path.substring(0, q);
            File target = new File(path).getCanonicalFile();
            File covers = new File(appContext.getFilesDir(), "covers").getCanonicalFile();
            File cache = appContext.getCacheDir().getCanonicalFile();
            String tp = target.getPath();
            return tp.startsWith(covers.getPath() + File.separator) || tp.startsWith(cache.getPath() + File.separator);
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * On-device artwork. "file://…?v=…" = a cover the user picked; "content://…albums/ID#song=URI" = the album's
     * MediaStore thumbnail (one decode per album), else that song's embedded picture; plain content URI = a song.
     */
    private static Bitmap localArt(String url) {
        try {
            if (url.startsWith("file://")) {
                if (!isAllowedLocalArtFile(url)) return null;
                String path = url.substring(7);
                int q = path.indexOf('?');
                if (q >= 0) path = path.substring(0, q);
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                BitmapFactory.decodeFile(path, o);
                int s = 1;
                while (Math.max(o.outWidth, o.outHeight) / (s * 2) >= 640) s *= 2;
                BitmapFactory.Options d = new BitmapFactory.Options();
                d.inSampleSize = s;
                return BitmapFactory.decodeFile(path, d);
            }
            String main = url, song = null;
            int h = url.indexOf("#song=");
            if (h >= 0) { main = url.substring(0, h); song = url.substring(h + 6); }
            android.util.Size sz = new android.util.Size(640, 640);
            try {
                Bitmap b = appContext.getContentResolver().loadThumbnail(android.net.Uri.parse(main), sz, null);
                if (b != null) return b;
            } catch (Exception ignored) {}
            if (song != null) return appContext.getContentResolver().loadThumbnail(android.net.Uri.parse(song), sz, null);
        } catch (Exception ignored) {}
        return null;
    }

    private static String hash(String s) {
        try {
            MessageDigest md = SHA1.get();
            if (md == null) {
                md = MessageDigest.getInstance("SHA-1");
                SHA1.set(md);
            } else {
                md.reset();
            }
            byte[] d = md.digest(s.getBytes(StandardCharsets.UTF_8));
            char[] out = new char[d.length * 2];
            for (int i = 0; i < d.length; i++) {
                int v = d[i] & 0xFF;
                out[i * 2] = HEX[v >>> 4];
                out[i * 2 + 1] = HEX[v & 0x0F];
            }
            return new String(out);
        } catch (Exception e) {
            return Integer.toHexString(s.hashCode());
        }
    }

    /** Four representative colours (TL, TR, BL, BR) used for the now-playing gradient. */
    static int[] palette(Bitmap b) {
        if (b == null) return new int[]{0xFF5B4B8A, 0xFF8A4B7A, 0xFF3B5B8A, 0xFF6A3B6A};
        int[] cached = PAL_CACHE.get(b);
        if (cached != null) return cached;
        int[] out = new int[4];
        Bitmap s = Bitmap.createScaledBitmap(b, 2, 2, true);
        try {
            for (int i = 0; i < 4; i++) {
                int c = s.getPixel(i % 2, i / 2);
                float[] hsv = new float[3];
                Color.colorToHSV(c, hsv);
                hsv[1] = Math.min(1f, hsv[1] * 1.15f + 0.05f);
                hsv[2] = Math.max(0.28f, Math.min(0.72f, hsv[2]));
                out[i] = Color.HSVToColor(hsv);
            }
        } finally {
            if (s != b) s.recycle();
        }
        PAL_CACHE.put(b, out);
        return out;
    }

    static boolean isDark(Bitmap b) {
        if (b == null) return true;
        Boolean cached = DARK_CACHE.get(b);
        if (cached != null) return cached;
        Bitmap s = Bitmap.createScaledBitmap(b, 1, 1, true);
        boolean dark;
        try {
            int c = s.getPixel(0, 0);
            dark = (Color.red(c) * 299 + Color.green(c) * 587 + Color.blue(c) * 114) / 1000 < 150;
        } finally {
            if (s != b) s.recycle();
        }
        DARK_CACHE.put(b, dark);
        return dark;
    }

    /** Rounded, center-cropped artwork with a placeholder and a short fade-in. */
    static class ArtView extends View {
        private Bitmap bmp;
        String url;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Paint ph = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private final Matrix m = new Matrix();
        float radius;
        boolean circle;
        /** Vertical crop alignment (0 = top, 0.5 = center, 1 = bottom). Use ~0.18 for artist hero photos so heads aren't chopped. */
        float cropBiasY = 0.5f;
        int placeholderIcon = Icons.NOTE;
        private long fadeStart;
        /** Told about every picture that is shown (the page takes its colour from the cover). */
        Consumer<Bitmap> onBitmap;

        ArtView(Context c, float radiusDp) {
            super(c);
            radius = Ui.dpf(radiusDp);
            ph.setColor(Ui.placeholder());
            rim.setStyle(Paint.Style.STROKE);
            rim.setStrokeWidth(Math.max(1f, Ui.dpf(0.75f)));
        }

        void setUrl(String u) {
            if (u != null && u.equals(url) && bmp != null) return;
            url = u;
            Bitmap cached = cached(u);
            if (cached != null) { setBitmap(cached, false); return; }
            setBitmap(null, false);
            final String want = u;
            load(u, b -> { if (want != null && want.equals(url)) setBitmap(b, true); });
        }

        /** Like {@link #setUrl}, but what is on show stays until the new picture is there. */
        void upgradeTo(String u) {
            url = u;
            Bitmap ready = cached(u);
            if (ready != null) { setBitmap(ready, false); return; }
            boolean empty = bmp == null;
            load(u, b -> { if (b != null && u.equals(url)) setBitmap(b, empty); });
        }

        void setBitmap(Bitmap b, boolean fade) {
            bmp = b;
            if (b != null && onBitmap != null) onBitmap.accept(b);
            if (b != null) {
                paint.setShader(new BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP));
                fadeStart = fade ? SystemClock.uptimeMillis() : 0;
            } else paint.setShader(null);
            invalidate();
        }

        Bitmap bitmap() { return bmp; }

        @Override protected void onDraw(Canvas c) {
            r.set(0, 0, getWidth(), getHeight());
            float rad = circle ? getWidth() / 2f : radius;
            float a = 1f;
            if (fadeStart > 0) {
                a = Math.min(1f, (SystemClock.uptimeMillis() - fadeStart) / 220f);
                if (a < 1f) postInvalidateOnAnimation(); else fadeStart = 0;
            }
            if (bmp == null || a < 1f) {
                c.drawRoundRect(r, rad, rad, ph);
                if (bmp == null && placeholderIcon != 0)
                    Icons.draw(c, placeholderIcon, getWidth() / 2f, getHeight() / 2f, Math.min(getWidth(), getHeight()) * 0.36f, Ui.text3());
            }
            if (bmp != null) {
                float sc = Math.max(getWidth() / (float) bmp.getWidth(), getHeight() / (float) bmp.getHeight());
                m.setScale(sc, sc);
                m.postTranslate((getWidth() - bmp.getWidth() * sc) / 2f, (getHeight() - bmp.getHeight() * sc) * cropBiasY);
                paint.getShader().setLocalMatrix(m);
                paint.setAlpha((int) (255 * a));
                c.drawRoundRect(r, rad, rad, paint);
            }
            // Crisp hairline border so light covers on white bg and dark covers on OLED bg keep clean edges
            float sw = rim.getStrokeWidth() * 0.5f;
            rim.setColor(Ui.dark ? 0x1EFFFFFF : 0x16000000);
            r.inset(sw, sw);
            c.drawRoundRect(r, Math.max(0f, rad - sw), Math.max(0f, rad - sw), rim);
        }
    }
}
