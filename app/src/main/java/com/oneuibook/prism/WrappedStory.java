package com.oneuibook.prism;

import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.net.Uri;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import java.io.OutputStream;
import java.text.DateFormatSymbols;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * B1A1: year-end recap told as a story (like the "Wrapped" recaps): full-screen slides that advance on their own or
 * by tapping, numbers that count up, the listening clock and the year's curve, and a poster at the end that can be
 * shared as an image. All of it comes from Prism's own play history ({@link Recap#wrapped}).
 */
final class WrappedStory extends View {
    private static final int INTRO = 0, MINUTES = 1, TOP_SONG = 2, TOP_ARTIST = 3, TOP_ALBUM = 4, CLOCK = 5,
            MONTHS = 6, DISCOVER = 7, SOURCES = 8, POSTER = 9;
    private static final long SLIDE_MS = 7000L;
    private static final int[][] SKY = {
            {0xFF3A1C71, 0xFFD76D77, 0xFFFFAF7B},
            {0xFF0F2027, 0xFF2C5364, 0xFF00C9A7},
            {0xFF1D2B64, 0xFF6A3093, 0xFFF8CDDA},
            {0xFF42275A, 0xFF734B6D, 0xFFFF6E7F},
            {0xFF0B486B, 0xFF3B8686, 0xFFF56217},
            {0xFF141E30, 0xFF243B55, 0xFF7F7FD5},
            {0xFF16222A, 0xFF3A6073, 0xFF91EAE4},
            {0xFF5A3F37, 0xFF2C7744, 0xFFF0C27B},
            {0xFF232526, 0xFF414345, 0xFF1DB954},
            {0xFF000000, 0xFF1A1A2E, 0xFFE94560},
    };

    private final MainActivity main;
    private final Recap.Wrapped w;
    private final List<Integer> slides = new ArrayList<>();
    private int idx;
    private long slideStart, pausedAt;
    private boolean paused;
    private boolean closing;
    private final Map<String, Bitmap> art = new HashMap<>();
    private final TextPaint tp = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final RectF shareBtn = new RectF(), closeBtn = new RectF();
    private float downX, downY;
    private long downAt;

    static void open(MainActivity m, String year, String source) {
        Recap.Wrapped w = Recap.wrapped(m, year, source);
        WrappedStory s = new WrappedStory(m, w);
        m.root.addView(s, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        s.setElevation(Ui.dpf(200));
        s.bringToFront();
        s.setAlpha(0f);
        s.animate().alpha(1f).setDuration(320).start();
    }

    static boolean dismissAny(ViewGroup root) {
        for (int i = root.getChildCount() - 1; i >= 0; i--) {
            View v = root.getChildAt(i);
            if (v instanceof WrappedStory) { ((WrappedStory) v).close(); return true; }
        }
        return false;
    }

    private WrappedStory(MainActivity m, Recap.Wrapped w) {
        super(m);
        main = m;
        this.w = w;
        setClickable(true);
        slides.add(INTRO);
        if (w.sum.totalPlays > 0) {
            slides.add(MINUTES);
            if (!w.sum.topTracks.isEmpty()) slides.add(TOP_SONG);
            if (!w.sum.topArtists.isEmpty()) slides.add(TOP_ARTIST);
            if (!w.sum.topAlbums.isEmpty() && w.sum.topAlbums.get(0).plays >= 2) slides.add(TOP_ALBUM);
            if (w.hasLog) slides.add(CLOCK);
            slides.add(MONTHS);
            slides.add(DISCOVER);
            if (w.sources.size() > 1) slides.add(SOURCES);
            slides.add(POSTER);
        }
        for (int i = 0; i < Math.min(5, w.sum.topTracks.size()); i++) loadArt(w.sum.topTracks.get(i).art);
        if (!w.sum.topArtists.isEmpty()) loadArt(w.sum.topArtists.get(0).art);
        if (!w.sum.topAlbums.isEmpty()) loadArt(w.sum.topAlbums.get(0).art);
        slideStart = SystemClock.uptimeMillis();
    }

    private void loadArt(String url) {
        if (url == null || url.isEmpty() || art.containsKey(url)) return;
        art.put(url, null);
        Img.load(url, b -> { if (b != null) { art.put(url, b); invalidate(); } });
    }

    void close() {
        if (closing) return;
        closing = true;
        animate().alpha(0f).setDuration(240).withEndAction(() -> {
            ViewGroup pr = (ViewGroup) getParent();
            if (pr != null) pr.removeView(this);
        }).start();
    }

    private void go(int d) {
        int n = idx + d;
        if (n < 0) n = 0;
        if (n >= slides.size()) { close(); return; }
        idx = n;
        slideStart = SystemClock.uptimeMillis();
        paused = false;
        invalidate();
    }

    // ---------------------------------------------------------------- input
    @Override public boolean onTouchEvent(MotionEvent e) {
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = e.getX(); downY = e.getY(); downAt = SystemClock.uptimeMillis();
                pausedAt = SystemClock.uptimeMillis();
                paused = true;
                return true;
            case MotionEvent.ACTION_UP: {
                long held = SystemClock.uptimeMillis() - downAt;
                slideStart += SystemClock.uptimeMillis() - pausedAt;   // holding pauses the clock
                paused = false;
                float dy = e.getY() - downY;
                if (dy > Ui.dpf(120) && Math.abs(e.getX() - downX) < dy) { close(); return true; }
                if (held > 350) { invalidate(); return true; }
                if (closeBtn.contains(e.getX(), e.getY())) { close(); return true; }
                if (slides.get(idx) == POSTER && shareBtn.contains(e.getX(), e.getY())) { sharePoster(); return true; }
                go(e.getX() < getWidth() * 0.33f ? -1 : 1);
                return true;
            }
            case MotionEvent.ACTION_CANCEL:
                slideStart += SystemClock.uptimeMillis() - pausedAt;
                paused = false;
                return true;
        }
        return true;
    }

    // ---------------------------------------------------------------- drawing
    @Override protected void onDraw(Canvas c) {
        long now = SystemClock.uptimeMillis();
        long el = paused ? pausedAt - slideStart : now - slideStart;
        int kind = slides.get(idx);
        if (!paused && kind != POSTER && el > SLIDE_MS) { go(1); return; }
        drawSlide(c, kind, getWidth(), getHeight(), el, now, true);
        drawChrome(c, el);
        postInvalidateOnAnimation();
    }

    private void drawChrome(Canvas c, long elapsed) {
        float W = getWidth();
        float top = Ui.statusInset + Ui.dpf(10);
        int n = slides.size();
        float gap = Ui.dpf(4), side = Ui.dpf(12);
        float segW = (W - side * 2 - gap * (n - 1)) / n;
        p.setShader(null);
        p.setStyle(Paint.Style.FILL);
        for (int i = 0; i < n; i++) {
            float x = side + i * (segW + gap);
            r.set(x, top, x + segW, top + Ui.dpf(3));
            p.setColor(0x4DFFFFFF);
            c.drawRoundRect(r, Ui.dpf(2), Ui.dpf(2), p);
            float f = i < idx ? 1f : i > idx ? 0f : (slides.get(idx) == POSTER ? 1f : Ui.clamp(elapsed / (float) SLIDE_MS, 0f, 1f));
            if (f > 0) {
                r.right = r.left + segW * f;
                p.setColor(0xFFFFFFFF);
                c.drawRoundRect(r, Ui.dpf(2), Ui.dpf(2), p);
            }
        }
        // close (×)
        float cx = W - Ui.dpf(30), cy = top + Ui.dpf(28);
        closeBtn.set(cx - Ui.dpf(22), cy - Ui.dpf(22), cx + Ui.dpf(22), cy + Ui.dpf(22));
        Icons.draw(c, Icons.CLOSE, cx, cy, Ui.dpf(22), 0xFFFFFFFF);
        tp.setTypeface(Ui.semibold);
        tp.setTextSize(Ui.sp(13));
        tp.setColor(0xCCFFFFFF);
        c.drawText("Prism Recap " + w.year, Ui.dpf(16), cy + Ui.dpf(5), tp);
    }

    private static float ease(float t) { t = Ui.clamp(t, 0f, 1f); return 1f - (1f - t) * (1f - t) * (1f - t); }

    /** Element {@code i} of a slide: 0..1 as it rises in (staggered). */
    private static float in(long el, int i) { return ease((el - 150 - i * 140) / 520f); }

    private void drawBackground(Canvas c, int kind, float W, float H, long now) {
        int[] sky = SKY[kind % SKY.length];
        p.setColor(0xFF000000);   // full alpha: the paint keeps the last colour's alpha even with a shader
        p.setShader(new LinearGradient(0, 0, W * 0.3f, H, sky[0], sky[1], Shader.TileMode.CLAMP));
        p.setStyle(Paint.Style.FILL);
        c.drawRect(0, 0, W, H, p);
        // slow drifting glows
        double t = now / 1000.0;
        for (int i = 0; i < 3; i++) {
            float bx = (float) (W * (0.5 + 0.38 * Math.sin(t * (0.21 + i * 0.07) + i * 2.1)));
            float by = (float) (H * (0.45 + 0.35 * Math.cos(t * (0.17 + i * 0.05) + i * 1.3)));
            float rad = Math.max(W, H) * (0.42f + 0.08f * i);
            int col = i == 1 ? sky[2] : (i == 0 ? sky[1] : sky[2]);
            p.setColor(0xFF000000);
            p.setShader(new RadialGradient(bx, by, rad, new int[]{(col & 0x00FFFFFF) | 0x80000000, col & 0x00FFFFFF}, null, Shader.TileMode.CLAMP));
            c.drawCircle(bx, by, rad, p);
        }
        p.setColor(0xFF000000);
        p.setShader(new LinearGradient(0, H * 0.55f, 0, H, 0x00000000, 0x66000000, Shader.TileMode.CLAMP));
        c.drawRect(0, 0, W, H, p);
        p.setShader(null);
    }

    private float text(Canvas c, String s, float x, float y, float sizeSp, android.graphics.Typeface tf, int color, float maxW, float a, boolean center) {
        if (s == null) s = "";
        tp.setTypeface(tf);
        tp.setTextSize(Ui.sp(sizeSp));
        tp.setColor(Ui.alpha(color, Ui.clamp(a, 0f, 1f) * (Color.alpha(color) / 255f)));
        StaticLayout l = StaticLayout.Builder.obtain(s, 0, s.length(), tp, (int) Math.max(1, maxW))
                .setAlignment(center ? Layout.Alignment.ALIGN_CENTER : Layout.Alignment.ALIGN_NORMAL)
                .setMaxLines(3).setEllipsize(TextUtils.TruncateAt.END).setLineSpacing(0, 1.02f).build();
        c.save();
        c.translate(x, y + (1f - Ui.clamp(a, 0f, 1f)) * Ui.dpf(18));
        l.draw(c);
        c.restore();
        return l.getHeight();
    }

    private static final class Color { static int alpha(int c) { return c >>> 24; } }

    private void cover(Canvas c, String url, float x, float y, float size, float a, float radius) {
        Bitmap b = url == null ? null : art.get(url);
        r.set(x, y + (1f - a) * Ui.dpf(24), x + size, y + size + (1f - a) * Ui.dpf(24));
        p.setStyle(Paint.Style.FILL);
        if (b != null) {
            BitmapShader sh = new BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
            Matrix mx = new Matrix();
            float s = Math.max(size / b.getWidth(), size / b.getHeight());
            mx.setScale(s, s);
            mx.postTranslate(r.left + (size - b.getWidth() * s) / 2f, r.top + (size - b.getHeight() * s) / 2f);
            sh.setLocalMatrix(mx);
            p.setShader(sh);
            p.setAlpha((int) (255 * a));
            c.drawRoundRect(r, radius, radius, p);
            p.setShader(null);
            p.setAlpha(255);
        } else {
            p.setColor(Ui.alpha(0xFFFFFFFF, 0.16f * a));
            c.drawRoundRect(r, radius, radius, p);
            Icons.draw(c, Icons.NOTE, r.centerX(), r.centerY(), size * 0.36f, Ui.alpha(0xFFFFFFFF, 0.7f * a));
        }
    }

    private void drawSlide(Canvas c, int kind, float W, float H, long elapsed, long now, boolean live) {
        Context ctx = getContext();
        drawBackground(c, kind, W, H, now);
        float side = Ui.dpf(28), cw = W - side * 2;
        float y = Ui.statusInset + Ui.dpf(72);
        Recap.Summary summary = w.sum;
        switch (kind) {
            case INTRO: drawIntro(elapsed, W, H, now, c, ctx, side, cw, summary); break;
            case MINUTES: drawMinutes(y, H, c, ctx, side, cw, elapsed); break;
            case TOP_SONG: drawTopSong(summary, y, c, ctx, side, cw, elapsed, H, W); break;
            case TOP_ARTIST: drawTopArtist(summary, y, H, c, ctx, side, cw, elapsed, W); break;
            case TOP_ALBUM: drawTopAlbum(summary, y, H, c, ctx, side, cw, elapsed, W); break;
            case CLOCK: drawClock(y, c, ctx, side, cw, elapsed, H, W); break;
            case MONTHS: drawMonths(y, c, ctx, side, cw, elapsed, summary, H); break;
            case DISCOVER: drawDiscover(y, c, ctx, side, cw, elapsed, summary); break;
            case SOURCES: drawSources(y, c, ctx, side, cw, elapsed, W); break;
            case POSTER: drawPoster(y, c, ctx, side, cw, elapsed, H, summary, W, live); break;
        }
    }

    private void drawIntro(long elapsed, float W, float H, long now, Canvas c, Context ctx, float side, float cw, Recap.Summary summary) {
        float a = in(elapsed, 0);
        float big = Math.min(W, H) * 0.42f;
        // spinning prism of rings
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Ui.dpf(3));
        for (int i = 0; i < 5; i++) {
            float rot = (now % 12000) / 12000f * 360f * (i % 2 == 0 ? 1 : -1) + i * 24;
            c.save();
            c.rotate(rot, W / 2f, H * 0.38f);
            p.setColor(Ui.alpha(0xFFFFFFFF, (0.16f + i * 0.08f) * a));
            float rr = big * (0.4f + i * 0.13f) * (0.7f + 0.3f * a);
            r.set(W / 2f - rr, H * 0.38f - rr * 0.82f, W / 2f + rr, H * 0.38f + rr * 0.82f);
            c.drawOval(r, p);
            c.restore();
        }
        p.setStyle(Paint.Style.FILL);
        float ty = H * 0.62f;
        ty += text(c, ctx.getString(R.string.wr_intro_title, w.year), side, ty, 38, Ui.heavy, 0xFFFFFFFF, cw, in(elapsed, 1), true) + Ui.dpf(12);
        text(c, summary.totalPlays > 0 ? ctx.getString(R.string.wr_intro_sub) : ctx.getString(R.string.wr_empty), side, ty, 17, Ui.medium, 0xDDFFFFFF, cw, in(elapsed, 2), true);
    }

    private float drawMinutes(float y, float H, Canvas c, Context ctx, float side, float cw, long elapsed) {
        y = H * 0.24f;
        y += text(c, ctx.getString(R.string.wr_minutes_head), side, y, 22, Ui.bold, 0xFFFFFFFF, cw, in(elapsed, 0), false) + Ui.dpf(18);
        float k = ease((elapsed - 400) / 1800f);
        String num = String.format(Locale.getDefault(), "%,d", Math.round(w.minutes * k));
        y += text(c, num, side, y, 76, Ui.heavy, 0xFFFFFFFF, cw, in(elapsed, 1), false);
        y += text(c, ctx.getString(R.string.wr_minutes_unit), side, y, 26, Ui.bold, 0xCCFFFFFF, cw, in(elapsed, 1), false) + Ui.dpf(26);
        int perDay = (int) Math.round(w.minutes / (double) Math.max(1, daysSoFar()));
        String days = String.format(Locale.getDefault(), "%.1f", w.minutes / 1440.0);
        text(c, ctx.getString(R.string.wr_minutes_sub, perDay, days), side, y, 17, Ui.medium, 0xE6FFFFFF, cw, in(elapsed, 3), false);
        return y;
    }

    private float drawTopSong(Recap.Summary summary, float y, Canvas c, Context ctx, float side, float cw, long elapsed, float H, float W) {
        Recap.Entry t = summary.topTracks.get(0);
        y += text(c, ctx.getString(R.string.wr_top_song_head), side, y, 20, Ui.bold, 0xFFFFFFFF, cw, in(elapsed, 0), false) + Ui.dpf(18);
        float size = Math.min(cw * 0.78f, H * 0.32f);
        float a = in(elapsed, 1);
        c.save();
        float sc = 0.9f + 0.1f * a;
        c.scale(sc, sc, W / 2f, y + size / 2f);
        cover(c, t.art, (W - size) / 2f, y, size, a, Ui.dpf(18));
        c.restore();
        y += size + Ui.dpf(20);
        y += text(c, t.name, side, y, 28, Ui.heavy, 0xFFFFFFFF, cw, in(elapsed, 2), true);
        y += text(c, t.artist + " · " + ctx.getString(R.string.wr_plays_fmt, t.plays), side, y + Ui.dpf(4), 16, Ui.medium, 0xCCFFFFFF, cw, in(elapsed, 2), true) + Ui.dpf(22);
        for (int i = 1; i < Math.min(5, summary.topTracks.size()); i++) {
            Recap.Entry e = summary.topTracks.get(i);
            float ra = in(elapsed, 2 + i);
            cover(c, e.art, side, y, Ui.dpf(40), ra, Ui.dpf(8));
            text(c, (i + 1) + "  " + e.name, side + Ui.dpf(52), y + Ui.dpf(1), 15.5f, Ui.semibold, 0xFFFFFFFF, cw - Ui.dpf(52), ra, false);
            text(c, e.artist, side + Ui.dpf(52), y + Ui.dpf(21), 12.5f, Ui.regular, 0xB3FFFFFF, cw - Ui.dpf(52), ra, false);
            y += Ui.dpf(50);
        }
        return y;
    }

    private float drawTopArtist(Recap.Summary summary, float y, float H, Canvas c, Context ctx, float side, float cw, long elapsed, float W) {
        Recap.Entry t = summary.topArtists.get(0);
        y = H * 0.18f;
        y += text(c, ctx.getString(R.string.wr_top_artist_head), side, y, 20, Ui.bold, 0xFFFFFFFF, cw, in(elapsed, 0), false) + Ui.dpf(20);
        float size = Math.min(cw * 0.6f, H * 0.26f);
        float a = in(elapsed, 1);
        cover(c, t.art, (W - size) / 2f, y, size, a, size / 2f);
        y += size + Ui.dpf(18);
        y += text(c, t.name, side, y, 34, Ui.heavy, 0xFFFFFFFF, cw, in(elapsed, 2), true);
        y += text(c, ctx.getString(R.string.wr_plays_fmt, t.plays) + " · " + ctx.getString(R.string.wr_minutes_short, t.listenedMs / 60000), side, y + Ui.dpf(4), 16, Ui.medium, 0xCCFFFFFF, cw, in(elapsed, 2), true) + Ui.dpf(26);
        for (int i = 1; i < Math.min(5, summary.topArtists.size()); i++) {
            Recap.Entry e = summary.topArtists.get(i);
            text(c, (i + 1) + "   " + e.name, side, y, 18, Ui.semibold, 0xF2FFFFFF, cw, in(elapsed, 2 + i), false);
            y += Ui.dpf(34);
        }
        return y;
    }

    private float drawTopAlbum(Recap.Summary summary, float y, float H, Canvas c, Context ctx, float side, float cw, long elapsed, float W) {
        Recap.Entry t = summary.topAlbums.get(0);
        y = H * 0.2f;
        y += text(c, ctx.getString(R.string.wr_top_album_head), side, y, 20, Ui.bold, 0xFFFFFFFF, cw, in(elapsed, 0), false) + Ui.dpf(22);
        float size = Math.min(cw * 0.8f, H * 0.36f);
        float a = in(elapsed, 1);
        // a record peeking out of the sleeve
        float slide = Ui.dpf(46) * ease((elapsed - 700) / 700f);
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xFF111111);
        c.drawCircle(W / 2f + slide, y + size / 2f, size * 0.47f * a, p);
        p.setColor(0xFF333333);
        c.drawCircle(W / 2f + slide, y + size / 2f, size * 0.14f * a, p);
        cover(c, t.art, (W - size) / 2f - slide * 0.4f, y, size, a, Ui.dpf(10));
        y += size + Ui.dpf(22);
        y += text(c, t.name, side, y, 28, Ui.heavy, 0xFFFFFFFF, cw, in(elapsed, 2), true);
        text(c, t.artist + " · " + ctx.getString(R.string.wr_plays_fmt, t.plays), side, y + Ui.dpf(4), 16, Ui.medium, 0xCCFFFFFF, cw, in(elapsed, 3), true);
        return y;
    }

    private float drawClock(float y, Canvas c, Context ctx, float side, float cw, long elapsed, float H, float W) {
        y += text(c, ctx.getString(R.string.wr_clock_head), side, y, 20, Ui.bold, 0xFFFFFFFF, cw, in(elapsed, 0), false) + Ui.dpf(10);
        y += text(c, persona(ctx), side, y, 32, Ui.heavy, 0xFFFFFFFF, cw, in(elapsed, 1), false) + Ui.dpf(16);
        // radial 24-hour clock
        float rad = Math.min(cw, H * 0.34f) / 2f;
        float cx = W / 2f, cy = y + rad + Ui.dpf(16);
        int mx = 1;
        for (int v : w.hours) mx = Math.max(mx, v);
        float grow = ease((elapsed - 500) / 1200f);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeWidth(Ui.dpf(1));
        p.setColor(0x33FFFFFF);
        c.drawCircle(cx, cy, rad * 0.36f, p);
        c.drawCircle(cx, cy, rad, p);
        p.setStrokeWidth(Math.max(Ui.dpf(4), rad * 0.07f));
        drawClockHours(rad, mx, grow, c, cx, cy);
        tp.setTextAlign(Paint.Align.LEFT);
        y = cy + rad + Ui.dpf(34);
        if (w.peakHour >= 0) y += text(c, ctx.getString(R.string.wr_peak_hour, w.peakHour), side, y, 17, Ui.semibold, 0xFFFFFFFF, cw, in(elapsed, 3), false) + Ui.dpf(6);
        if (w.peakWeekday >= 0) text(c, ctx.getString(R.string.wr_peak_weekday, weekdayName(w.peakWeekday)), side, y, 16, Ui.medium, 0xCCFFFFFF, cw, in(elapsed, 4), false);
        return y;
    }

    private void drawClockHours(float rad, int mx, float grow, Canvas c, float cx, float cy) {
        for (int h = 0; h < 24; h++) {
            double ang = Math.toRadians(h * 15 - 90);
            float len = rad * 0.36f + (rad * 0.64f) * (w.hours[h] / (float) mx) * grow;
            p.setColor(h == w.peakHour ? 0xFFFFFFFF : 0x99FFFFFF);
            c.drawLine(cx + (float) Math.cos(ang) * rad * 0.36f, cy + (float) Math.sin(ang) * rad * 0.36f,
                    cx + (float) Math.cos(ang) * len, cy + (float) Math.sin(ang) * len, p);
        }
        p.setStyle(Paint.Style.FILL);
        tp.setTypeface(Ui.semibold);
        tp.setTextSize(Ui.sp(11));
        tp.setColor(0xB3FFFFFF);
        tp.setTextAlign(Paint.Align.CENTER);
        for (int h = 0; h < 24; h += 6) {
            double ang = Math.toRadians(h * 15 - 90);
            c.drawText(String.valueOf(h), cx + (float) Math.cos(ang) * (rad + Ui.dpf(14)), cy + (float) Math.sin(ang) * (rad + Ui.dpf(14)) + Ui.dpf(4), tp);
        }
    }

    private float drawMonths(float y, Canvas c, Context ctx, float side, float cw, long elapsed, Recap.Summary summary, float H) {
        y += text(c, ctx.getString(R.string.wr_month_head), side, y, 20, Ui.bold, 0xFFFFFFFF, cw, in(elapsed, 0), false) + Ui.dpf(10);
        String peak = summary.peakMonth > 0 ? monthName(summary.peakMonth) : "";
        y += text(c, ctx.getString(R.string.wr_peak_month, peak), side, y, 30, Ui.heavy, 0xFFFFFFFF, cw, in(elapsed, 1), false) + Ui.dpf(30);
        int mx = 1;
        for (int v : summary.monthlyPlays) mx = Math.max(mx, v);
        float chartH = Math.min(H * 0.34f, Ui.dpf(260));
        float bw = cw / 12f;
        float base = y + chartH;
        p.setStyle(Paint.Style.FILL);
        for (int i = 0; i < 12; i++) {
            float g = ease((elapsed - 450 - i * 70) / 650f);
            float bh = Math.max(Ui.dpf(4), chartH * summary.monthlyPlays[i] / (float) mx) * g;
            r.set(side + i * bw + bw * 0.16f, base - bh, side + (i + 1) * bw - bw * 0.16f, base);
            p.setColor(i + 1 == summary.peakMonth ? 0xFFFFFFFF : 0x80FFFFFF);
            c.drawRoundRect(r, Ui.dpf(5), Ui.dpf(5), p);
        }
        tp.setTypeface(Ui.medium);
        tp.setTextSize(Ui.sp(11));
        tp.setColor(0xB3FFFFFF);
        tp.setTextAlign(Paint.Align.CENTER);
        for (int i = 0; i < 12; i++) c.drawText(String.valueOf(i + 1), side + (i + 0.5f) * bw, base + Ui.dpf(18), tp);
        tp.setTextAlign(Paint.Align.LEFT);
        return y;
    }

    private float drawDiscover(float y, Canvas c, Context ctx, float side, float cw, long elapsed, Recap.Summary summary) {
        y += text(c, ctx.getString(R.string.wr_discover_head), side, y, 20, Ui.bold, 0xFFFFFFFF, cw, in(elapsed, 0), false) + Ui.dpf(22);
        String[][] rows = {
                {count(summary.uniqueTracks, elapsed, 1), ctx.getString(R.string.wr_stat_songs)},
                {count(summary.uniqueArtists, elapsed, 2), ctx.getString(R.string.wr_stat_artists)},
                {w.hasLog ? count(w.newArtists, elapsed, 3) : null, ctx.getString(R.string.wr_stat_new)},
                {w.hasLog ? ctx.getString(R.string.wr_days_fmt, w.activeDays) : null, ctx.getString(R.string.wr_stat_days)},
                {w.hasLog ? ctx.getString(R.string.wr_days_fmt, w.longestStreak) : null, ctx.getString(R.string.wr_stat_streak)},
        };
        int i = 0;
        for (String[] row : rows) {
            if (row[0] == null) continue;
            float a = in(elapsed, 1 + i++);
            float h = text(c, row[0], side, y, 40, Ui.heavy, 0xFFFFFFFF, cw, a, false);
            text(c, row[1], side, y + h - Ui.dpf(4), 15, Ui.medium, 0xCCFFFFFF, cw, a, false);
            y += h + Ui.dpf(30);
        }
        if (w.topDay != null) text(c, ctx.getString(R.string.wr_top_day, w.topDay, w.topDayPlays), side, y, 15, Ui.medium, 0xE6FFFFFF, cw, in(elapsed, 7), false);
        return y;
    }

    private float drawSources(float y, Canvas c, Context ctx, float side, float cw, long elapsed, float W) {
        y += text(c, ctx.getString(R.string.wr_sources_head), side, y, 20, Ui.bold, 0xFFFFFFFF, cw, in(elapsed, 0), false) + Ui.dpf(30);
        int total = 0;
        for (int v : w.sources.values()) total += v;
        int i = 0;
        for (Map.Entry<String, Integer> e : w.sources.entrySet()) {
            float a = in(elapsed, 1 + i);
            float frac = e.getValue() / (float) Math.max(1, total);
            String name = "ytm".equals(e.getKey()) ? "YouTube Music" : "spotify".equals(e.getKey()) ? "Spotify"
                    : "tidal".equals(e.getKey()) ? "TIDAL" : ctx.getString(R.string.src_local);
            text(c, name, side, y, 18, Ui.bold, 0xFFFFFFFF, cw, a, false);
            String pct = Math.round(frac * 100) + "%";
            tp.setTextAlign(Paint.Align.RIGHT);
            tp.setTypeface(Ui.heavy);
            tp.setTextSize(Ui.sp(18));
            tp.setColor(Ui.alpha(0xFFFFFFFF, a));
            c.drawText(pct, W - side, y + Ui.sp(18), tp);
            tp.setTextAlign(Paint.Align.LEFT);
            y += Ui.dpf(30);
            r.set(side, y, W - side, y + Ui.dpf(12));
            p.setStyle(Paint.Style.FILL);
            p.setColor(0x33FFFFFF);
            c.drawRoundRect(r, Ui.dpf(6), Ui.dpf(6), p);
            r.right = side + (W - side * 2) * frac * ease((elapsed - 500 - i * 150) / 800f);
            p.setColor(0xFFFFFFFF);
            c.drawRoundRect(r, Ui.dpf(6), Ui.dpf(6), p);
            y += Ui.dpf(40);
            i++;
        }
        return y;
    }

    private void drawPoster(float y, Canvas c, Context ctx, float side, float cw, long elapsed, float H, Recap.Summary summary, float W, boolean live) {
        y = Ui.statusInset + Ui.dpf(64);
        y += text(c, ctx.getString(R.string.wr_poster_head, w.year), side, y, 30, Ui.heavy, 0xFFFFFFFF, cw, in(elapsed, 0), false) + Ui.dpf(16);
        float size = Math.min(cw * 0.5f, H * 0.2f);
        if (!summary.topTracks.isEmpty()) cover(c, summary.topTracks.get(0).art, side, y, size, in(elapsed, 1), Ui.dpf(14));
        float mx = side + size + Ui.dpf(18);
        float mh = text(c, String.format(Locale.getDefault(), "%,d", w.minutes), mx, y + size * 0.18f, 36, Ui.heavy, 0xFFFFFFFF, W - mx - side, in(elapsed, 1), false);
        text(c, ctx.getString(R.string.wr_minutes_unit_long), mx, y + size * 0.18f + mh, 14, Ui.medium, 0xCCFFFFFF, W - mx - side, in(elapsed, 1), false);
        y += size + Ui.dpf(24);
        float colW = (cw - Ui.dpf(16)) / 2f;
        text(c, ctx.getString(R.string.wr_top_artists), side, y, 14, Ui.bold, 0xB3FFFFFF, colW, in(elapsed, 2), false);
        text(c, ctx.getString(R.string.wr_top_songs), side + colW + Ui.dpf(16), y, 14, Ui.bold, 0xB3FFFFFF, colW, in(elapsed, 2), false);
        y += Ui.dpf(24);
        for (int i = 0; i < 5; i++) {
            float a = in(elapsed, 3 + i);
            if (i < summary.topArtists.size()) text(c, (i + 1) + " " + summary.topArtists.get(i).name, side, y, 15.5f, Ui.semibold, 0xFFFFFFFF, colW, a, false);
            if (i < summary.topTracks.size()) text(c, (i + 1) + " " + summary.topTracks.get(i).name, side + colW + Ui.dpf(16), y, 15.5f, Ui.semibold, 0xFFFFFFFF, colW, a, false);
            y += Ui.dpf(28);
        }
        y += Ui.dpf(14);
        if (w.hasLog && w.peakHour >= 0) y += text(c, persona(ctx), side, y, 16, Ui.bold, 0xFFFFFFFF, cw, in(elapsed, 8), false) + Ui.dpf(4);
        text(c, ctx.getString(R.string.wr_poster_foot, summary.uniqueTracks, summary.uniqueArtists), side, y, 13.5f, Ui.medium, 0xB3FFFFFF, cw, in(elapsed, 8), false);
        if (live) {
            float bw = Ui.dpf(150), bh = Ui.dpf(48);
            shareBtn.set((W - bw) / 2f, H - Ui.navInset - Ui.dpf(28) - bh, (W + bw) / 2f, H - Ui.navInset - Ui.dpf(28));
            p.setStyle(Paint.Style.FILL);
            p.setColor(Ui.alpha(0xFFFFFFFF, in(elapsed, 9)));
            c.drawRoundRect(shareBtn, bh / 2f, bh / 2f, p);
            Icons.draw(c, Icons.SHARE, shareBtn.left + Ui.dpf(30), shareBtn.centerY(), Ui.dpf(20), 0xFF111111);
            tp.setTypeface(Ui.bold);
            tp.setTextSize(Ui.sp(16));
            tp.setColor(0xFF111111);
            c.drawText(ctx.getString(R.string.share), shareBtn.left + Ui.dpf(50), shareBtn.centerY() + Ui.sp(6), tp);
        }
    }

    private String count(int v, long el, int i) {
        float k = ease((el - 300 - i * 140) / 1100f);
        return String.format(Locale.getDefault(), "%,d", Math.round(v * k));
    }

    private int daysSoFar() {
        java.util.Calendar cal = java.util.Calendar.getInstance();
        if (!String.valueOf(cal.get(java.util.Calendar.YEAR)).equals(w.year)) return 365;
        return cal.get(java.util.Calendar.DAY_OF_YEAR);
    }

    private String persona(Context c) {
        int h = w.peakHour;
        if (h < 0) return "";
        if (h < 5) return c.getString(R.string.wr_persona_dawn);
        if (h < 9) return c.getString(R.string.wr_persona_morning);
        if (h < 17) return c.getString(R.string.wr_persona_day);
        if (h < 21) return c.getString(R.string.wr_persona_evening);
        return c.getString(R.string.wr_persona_night);
    }

    private static String weekdayName(int monFirst) {
        String[] d = DateFormatSymbols.getInstance().getWeekdays();   // 1 = Sunday
        return d[(monFirst + 1) % 7 + 1];
    }

    private static String monthName(int m) {
        String[] n = DateFormatSymbols.getInstance().getMonths();
        return m >= 1 && m <= 12 ? n[m - 1] : "";
    }

    // ---------------------------------------------------------------- share
    private void sharePoster() {
        int W = 1080, H = 1920;
        try {
            Bitmap b = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(b);
            float sc = W / (float) Math.max(1, getWidth());
            c.scale(sc, sc);
            drawSlide(c, POSTER, getWidth(), H / sc, 60_000L, SystemClock.uptimeMillis(), false);
            ContentValues v = new ContentValues();
            v.put(MediaStore.Images.Media.DISPLAY_NAME, "prism_recap_" + w.year + "_" + System.currentTimeMillis() + ".png");
            v.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
            v.put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Prism");
            Uri uri = getContext().getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v);
            if (uri == null) { Player.toast(R.string.action_failed); return; }
            try (OutputStream os = getContext().getContentResolver().openOutputStream(uri)) {
                b.compress(Bitmap.CompressFormat.PNG, 100, os);
            }
            b.recycle();
            Intent i = new Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            getContext().startActivity(Intent.createChooser(i, getContext().getString(R.string.share)));
        } catch (Throwable t) {
            Player.toast(R.string.action_failed);
        }
    }
}
