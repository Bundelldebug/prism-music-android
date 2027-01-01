package com.oneuibook.prism;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The G style's player background: the cover blurred to soft blobs of its colours, with a few more that drift slowly over
 * it, and the colours everything on it is drawn in. Worked out once per cover on a 128-pixel copy, away from the main
 * thread; a frame draws one tiny picture stretched over the page, so nothing is blurred while it moves.
 * Adapted from OneMusic's Frost / LivingFrost (GPL-3.0, (c) 2026 fahadalijaved) - see NOTICE.md.
 */
final class OneStage {
    private static final int SIDE = 128, BLUR = 6, PASSES = 3;
    private static final float SATURATION = 1.35f, LIGHT_FROM = 0.4f, LEAST_SCRIM_DARK = 0.18f, MOST_SCRIM = 0.92f, SCRIM_STEP = 0.02f;
    private static final int BLACK = 0xFF000000, WHITE = 0xFFFFFFFF;
    static final int TEXT_LIGHT = 0xFFFAFAFF, TEXT_DARK = 0xFF252528;
    static final long CROSS_MS = 400L;

    /** One thread, and none at all while no cover is waiting. */
    private static final ExecutorService WORK = worker();
    private static ExecutorService worker() {
        java.util.concurrent.ThreadPoolExecutor e = new java.util.concurrent.ThreadPoolExecutor(1, 1, 5, java.util.concurrent.TimeUnit.SECONDS,
                new java.util.concurrent.LinkedBlockingQueue<>());
        e.allowCoreThreadTimeOut(true);
        return e;
    }

    /** One song's background and the colours on it. */
    static final class Frost {
        int[] px, blobs;
        boolean dark;
        int top, mid, bottom;
        int text, second, icon, bar, time;
        /** The seek bar: the cover's colour, as strong as it can be read where the bar is. */
        int seek;
    }

    static void make(Bitmap cover, boolean systemDark, java.util.function.Consumer<Frost> done) {
        WORK.execute(() -> {
            int[] px = One.pixels(cover, SIDE);
            Frost f = px.length == 0 ? neutral(systemDark) : of(px, systemDark);
            Spotify.MAIN.post(() -> done.accept(f));
        });
    }

    static Frost of(int[] cover, boolean systemDark) {
        int vibrant = One.vibrant(cover), seed = One.seed(cover);
        int[] px = cover.clone();
        int[] tmp = new int[px.length];
        for (int i = 0; i < PASSES; i++) { box(px, tmp, true); box(tmp, px, false); }
        for (int i = 0; i < px.length; i++) px[i] = vivid(px[i]);
        return finish(px, systemDark, vibrant, seed);
    }

    /** No cover: a quiet one from the page colour, lighter at the top and deeper at the bottom. */
    static Frost neutral(boolean systemDark) {
        int page = One.page();
        boolean dark = One.luminance(page) < 0.5;
        int top = Ui.mix(page, dark ? WHITE : BLACK, dark ? 0.07f : 0.02f), end = Ui.mix(page, dark ? BLACK : WHITE, dark ? 0.25f : 0.5f);
        int[] px = new int[SIDE * SIDE];
        for (int y = 0; y < SIDE; y++) {
            int c = Ui.mix(top, end, y / (SIDE - 1f));
            for (int x = 0; x < SIDE; x++) px[y * SIDE + x] = c;
        }
        return finish(px, systemDark || dark, 0, 0);
    }

    private static Frost finish(int[] px, boolean systemDark, int vibrant, int seed) {
        double[] lum = new double[px.length];
        double mean = 0;
        for (int i = 0; i < px.length; i++) mean += lum[i] = One.luminance(px[i]);
        Frost f = new Frost();
        f.dark = systemDark || mean / px.length < LIGHT_FROM;
        f.text = f.dark ? TEXT_LIGHT : TEXT_DARK;
        int over = f.dark ? BLACK : WHITE;
        float scrim = scrim(px, lum, f.dark, f.text, over, systemDark ? LEAST_SCRIM_DARK : 0f);
        for (int i = 0; i < px.length; i++) px[i] = Ui.mix(px[i], over, scrim) | BLACK;
        f.px = px;
        int band = SIDE / 8;
        f.top = average(px, 0, band);
        f.mid = average(px, SIDE / 2 - band / 2, SIDE / 2 + band / 2);
        f.bottom = average(px, SIDE - band, SIDE);
        f.second = Ui.alpha(f.text, f.dark ? 0.86f : 0.78f);
        f.icon = f.dark ? WHITE : f.text;
        f.bar = f.dark ? f.text : Ui.alpha(f.text, 0.8f);
        f.time = f.dark ? 0xFFF5F5F5 : f.text;
        f.seek = seekOn(f, vibrant);
        f.blobs = seed == 0 ? null : blobs(seed, vibrant, f);
        return f;
    }

    private static int seekOn(Frost f, int vibrant) {
        if (vibrant != 0) for (float tone : f.dark ? new float[]{0.6f, 0.68f, 0.76f, 0.83f, 0.89f} : new float[]{0.4f, 0.32f, 0.26f, 0.2f}) {
            int c = One.tone(vibrant, tone);
            if (One.contrast(c, f.mid) >= One.CONTROL_CONTRAST && One.contrast(c, f.bottom) >= One.CONTROL_CONTRAST) return c;
        }
        return f.text;
    }

    /** The least veil under which the text reads nearly everywhere; the worst twentieth is let off. */
    private static float scrim(int[] px, double[] lum, boolean dark, int text, int over, float least) {
        double[] sorted = lum.clone();
        java.util.Arrays.sort(sorted);
        double at = sorted[(int) ((sorted.length - 1) * (dark ? 0.95 : 0.05))];
        int worst = px[0];
        double off = Double.MAX_VALUE;
        for (int i = 0; i < px.length; i++) if (Math.abs(lum[i] - at) < off) { off = Math.abs(lum[i] - at); worst = px[i]; }
        for (float a = least; a < MOST_SCRIM; a += SCRIM_STEP) {
            int bg = Ui.mix(worst, over, a) | BLACK;
            if (One.contrast(text, bg) >= One.TEXT_CONTRAST && One.contrast(Ui.mix(bg, text, 0.7f), bg) >= One.CONTROL_CONTRAST) return a;
        }
        return MOST_SCRIM;
    }

    private static int vivid(int p) {
        int r = (p >> 16) & 255, g = (p >> 8) & 255, b = p & 255;
        float l = 0.2126f * r + 0.7152f * g + 0.0722f * b;
        return Color.rgb(lift(r, l), lift(g, l), lift(b, l));
    }
    private static int lift(int v, float l) { return Math.max(0, Math.min(255, Math.round(l + (v - l) * SATURATION))); }

    private static void box(int[] src, int[] dst, boolean across) {
        int n = SIDE, span = 2 * BLUR + 1;
        for (int line = 0; line < n; line++) {
            int from = across ? line * n : line, step = across ? 1 : n, r = 0, g = 0, b = 0;
            for (int i = -BLUR; i <= BLUR; i++) {
                int p = src[from + step * Math.max(0, i)];
                r += (p >> 16) & 255; g += (p >> 8) & 255; b += p & 255;
            }
            for (int i = 0; i < n; i++) {
                dst[from + step * i] = Color.rgb(r / span, g / span, b / span);
                int out = src[from + step * Math.max(0, i - BLUR)], in = src[from + step * Math.min(n - 1, i + BLUR + 1)];
                r += ((in >> 16) & 255) - ((out >> 16) & 255);
                g += ((in >> 8) & 255) - ((out >> 8) & 255);
                b += (in & 255) - (out & 255);
            }
        }
    }

    private static int average(int[] px, int from, int to) {
        long r = 0, g = 0, b = 0;
        int n = (to - from) * SIDE;
        for (int i = from * SIDE; i < to * SIDE; i++) { r += (px[i] >> 16) & 255; g += (px[i] >> 8) & 255; b += px[i] & 255; }
        return Color.rgb((int) (r / n), (int) (g / n), (int) (b / n));
    }

    // ---- the drifting blobs ----
    private static final int COUNT = 4;
    private static final float[] LOOP_S = {15f, 12f, 18f, 14f};
    private static final int[] TURNS_X = {1, 2, 1, 2}, TURNS_Y = {2, 1, 1, 3};
    private static final float[] CENTRE_X = {0.28f, 0.74f, 0.62f, 0.3f}, CENTRE_Y = {0.26f, 0.38f, 0.74f, 0.84f};
    private static final float[] REACH_X = {0.22f, 0.2f, 0.26f, 0.18f}, REACH_Y = {0.16f, 0.2f, 0.14f, 0.1f};
    private static final float[] PHASE_X = {0f, 0.25f, 0.6f, 0.4f}, PHASE_Y = {0.15f, 0.5f, 0f, 0.8f};
    private static final float[] RADIUS = {0.42f, 0.38f, 0.46f, 0.36f}, STRONG = {0.9f, 0.85f, 0.7f, 0.75f};
    private static final float[] TONE_DARK = {0.34f, 0.4f, 0.28f, 0.32f}, TONE_LIGHT = {0.8f, 0.76f, 0.86f, 0.82f};

    private static int[] blobs(int seed, int vibrant, Frost f) {
        int bright = vibrant != 0 ? vibrant : seed;
        float[] s = One.hsl(seed), v = One.hsl(bright);
        int[] from = {seed, bright, One.fromHsl(s[0], s[1] * 0.35f, s[2]), One.fromHsl((v[0] + 28f) % 360f, v[1], v[2])};
        int[] out = new int[COUNT];
        for (int i = 0; i < COUNT; i++) {
            float[] h = One.hsl(from[i]);
            int c = One.fromHsl(h[0], Math.min(h[1], f.dark ? 0.7f : 0.6f), (f.dark ? TONE_DARK : TONE_LIGHT)[i]);
            int toward = f.dark ? BLACK : WHITE;
            for (int step = 1; step <= 20 && One.contrast(f.text, c) < One.TEXT_CONTRAST; step++) c = Ui.mix(c, toward, step / 20f);
            out[i] = c;
        }
        return out;
    }

    /** One soft round blob, full at its heart and gone at its edge. */
    private static Bitmap mask;
    private static Bitmap mask() {
        if (mask != null) return mask;
        int side = 64;
        double edge = Math.exp(-3.2);
        int[] px = new int[side * side];
        for (int i = 0; i < px.length; i++) {
            double x = (i % side + 0.5) / side * 2 - 1, y = (i / side + 0.5) / side * 2 - 1, d = x * x + y * y;
            double a = d >= 1 ? 0 : (Math.exp(-3.2 * d) - edge) / (1 - edge);
            px[i] = ((int) Math.round(a * 255) << 24) | 0xFFFFFF;
        }
        Bitmap argb = Bitmap.createBitmap(px, side, side, Bitmap.Config.ARGB_8888);
        mask = argb.extractAlpha();
        argb.recycle();
        return mask;
    }

    // ---- drawing ----
    Frost now;
    private Frost before;
    private Bitmap nowBmp, beforeBmp, page;
    private Canvas pageCanvas;
    private float cross = 1f;
    private final Paint soft = new Paint(Paint.FILTER_BITMAP_FLAG), blob = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.ANTI_ALIAS_FLAG);
    private final Paint out = new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
    private final RectF r = new RectF(), whole = new RectF();

    void show(Frost f, boolean fade) {
        before = fade ? now : null;
        beforeBmp = fade ? nowBmp : null;
        now = f;
        nowBmp = Bitmap.createBitmap(f.px, SIDE, SIDE, Bitmap.Config.ARGB_8888);
        cross = before == null ? 1f : 0f;
    }

    void cross(float k) {
        cross = k;
        if (k >= 1f) { before = null; beforeBmp = null; }
    }

    /** Fills {@code dst} (the page); the blobs are where {@code seconds} puts them. */
    void draw(Canvas c, RectF dst, float seconds, float alpha) {
        if (now == null || dst.isEmpty()) return;
        boolean wide = dst.width() >= dst.height();
        int w = wide ? SIDE : Math.max(8, Math.round(SIDE * dst.width() / dst.height())), h = wide ? Math.max(8, Math.round(SIDE * dst.height() / dst.width())) : SIDE;
        if (page == null || page.getWidth() != w || page.getHeight() != h) {
            page = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            page.setHasAlpha(false);
            pageCanvas = new Canvas(page);
        }
        whole.set(0, 0, w, h);
        layer(beforeBmp, before, seconds, 1f);
        layer(nowBmp, now, seconds, cross);
        out.setAlpha(Math.round(255 * alpha));
        c.drawBitmap(page, null, dst, out);
    }

    /** One song's picture with its blobs over it, at {@code alpha}. */
    private void layer(Bitmap bmp, Frost f, float seconds, float alpha) {
        if (bmp == null || alpha <= 0f) return;
        Canvas p = pageCanvas;
        int sc = alpha >= 1f ? p.save() : p.saveLayerAlpha(whole, Math.round(255 * alpha));
        p.drawBitmap(bmp, (whole.width() - SIDE) / 2f, (whole.height() - SIDE) / 2f, soft);
        if (f.blobs != null) {
            int bl = p.saveLayerAlpha(whole, Math.round(255 * (f.dark ? 0.55f : 0.5f)));
            for (int i = 0; i < COUNT; i++) {
                double turn = seconds % LOOP_S[i] / LOOP_S[i];
                float x = (CENTRE_X[i] + REACH_X[i] * (float) Math.sin(2 * Math.PI * (TURNS_X[i] * turn + PHASE_X[i]))) * whole.width();
                float y = (CENTRE_Y[i] + REACH_Y[i] * (float) Math.sin(2 * Math.PI * (TURNS_Y[i] * turn + PHASE_Y[i]))) * whole.height();
                float rad = RADIUS[i] * SIDE;
                r.set(x - rad, y - rad, x + rad, y + rad);
                blob.setColor(f.blobs[i]);
                blob.setAlpha(Math.round(255 * STRONG[i]));
                p.drawBitmap(mask(), null, r, blob);
            }
            p.restoreToCount(bl);
        }
        p.restoreToCount(sc);
    }
}
