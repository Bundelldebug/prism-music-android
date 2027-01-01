package com.oneuibook.prism;

import android.animation.ValueAnimator;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.text.TextPaint;

/**
 * The G style's foot, drawn for {@link Dock}: a pill with the song, its colour over the glass, a ring of progress round the
 * play button, and the search field that stands under it while searching. Adapted from OneMusic's MiniPlayerView,
 * MiniPlayerGestures, BarTint, ProgressRingView and SearchDock (GPL-3.0) - see NOTICE.md.
 */
final class OneBar {
    static final float HIGH = 58, COVER = 38, START = 11, SEARCH_HIGH = 52, GAP = 8;
    private static final float END = 12, BUTTON = 42, WORDS_START = 5, WORDS_END = 3, WORDS_LEAST = 50, WIDE_FROM = 416, WIDE = 370, SIDES = 16;
    private static final float RING = 40, RING_WIDE = 2.5f, PRESS = 21;
    private static final int LOADED = 0x59, TRACK = 0x26;
    /** The buttons after the words, in their order. */
    static final int PREV = 0, PLAY = 1, NEXT = 2, QUEUE = 3;

    private final Dock dock;
    private final TextPaint name = new TextPaint(Paint.ANTI_ALIAS_FLAG), line = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), ring = new Paint(Paint.ANTI_ALIAS_FLAG), fadeP = new Paint();
    private final RectF arc = new RectF();
    private final float[] at = new float[4];
    private final boolean[] has = new boolean[4];
    private float wordsL, wordsR;

    OneBar(Dock dock) {
        this.dock = dock;
        name.setTypeface(Ui.semibold);
        name.setTextSize(Ui.sp(15));
        line.setTypeface(Ui.regular);
        line.setTextSize(Ui.dpf(11));
        ring.setStyle(Paint.Style.STROKE);
        ring.setStrokeCap(Paint.Cap.ROUND);
        ring.setStrokeWidth(Ui.dpf(RING_WIDE));
        fadeP.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_OUT));
    }

    /** The pill over {@code bottom} in the middle of a place {@code left}..{@code right}. */
    static void place(RectF out, float left, float right, float bottom, float high) {
        float w = right - left, wide = w / Ui.density >= WIDE_FROM ? Ui.dpf(WIDE) : w - 2 * Ui.dpf(SIDES);
        out.set(left + (w - wide) / 2f, bottom - high, left + (w + wide) / 2f, bottom);
    }

    /** Which buttons the pill has room for beside the words; the song's own button always stays. */
    private void placeButtons(RectF mini) {
        for (int i = 0; i < 4; i++) has[i] = true;
        int[] goes = {PREV, QUEUE, NEXT};
        float b = Ui.dpf(BUTTON), words = Ui.dpf(WORDS_LEAST);
        wordsL = mini.left + Ui.dpf(START + COVER + WORDS_START);
        for (int k = 0, n = 4; k < goes.length && mini.right - Ui.dpf(END + WORDS_END) - n * b - wordsL < words; k++, n--) has[goes[k]] = false;
        float x = mini.right - Ui.dpf(END);
        for (int i = 3; i >= 0; i--) if (has[i]) { at[i] = x - b / 2f; x -= b; }
        wordsR = x - Ui.dpf(WORDS_END);
    }

    int buttonAt(RectF mini, float x) {
        placeButtons(mini);
        for (int i = 0; i < 4; i++) if (has[i] && Math.abs(x - at[i]) <= Ui.dpf(BUTTON) / 2f) return i;
        return -1;
    }

    RectF buttonRect(RectF mini, int i) {
        placeButtons(mini);
        return new RectF(at[i] - Ui.dpf(BUTTON) / 2f, mini.top, at[i] + Ui.dpf(BUTTON) / 2f, mini.bottom);
    }

    // ---- the song's colours ----
    private One.Palette now, before;
    private float turned = 1f;
    private ValueAnimator turning;
    private Bitmap readFrom;
    private boolean readDark;

    /** The cover has changed: the pill takes its colours. */
    void cover(Bitmap b, boolean animate) {
        if (b == readFrom && readDark == Ui.dark) return;
        readFrom = b;
        readDark = Ui.dark;
        before = now;
        now = One.palette(b);
        if (turning != null) turning.cancel();
        turned = 1f;
        if (animate) turning = Ui.animate(0f, 1f, 300, One.TINT, a -> { turned = (float) a.getAnimatedValue(); dock.invalidate(); });
    }

    private int between(int from, int to) { return turned >= 1f ? to : Ui.mix(from, to, turned); }
    int text() { return between(before == null ? Ui.text() : before.text, now == null ? Ui.text() : now.text); }
    private int accent() { return between(before == null ? Ui.text() : before.accent, now == null ? Ui.text() : now.accent); }

    /** The song's colour over the glass; also over the player's sheet while it is still the pill. */
    int fillColor() {
        int a = before == null ? 0 : Ui.alpha(before.fill, One.fillOverGlass()), b = now == null ? 0 : Ui.alpha(now.fill, One.fillOverGlass());
        if (a == 0) a = b & 0x00FFFFFF;
        if (b == 0) b = a & 0x00FFFFFF;
        return between(a, b);
    }

    void drawFill(Canvas c, RectF mini, float alpha) { drawFill(c, mini, mini.height() / 2f, alpha); }

    void drawFill(Canvas c, RectF r, float radius, float alpha) {
        int color = fillColor();
        if ((color >>> 24) == 0) return;
        fill.setColor(Ui.alpha(color, alpha));
        c.drawRoundRect(r, radius, radius, fill);
    }

    // ---- the row ----
    private String shownName = "", shownLine = "";
    /** How far the words are pulled aside by a finger, and how much of them is there. */
    private float aside, seen = 1f;
    private ValueAnimator words;
    private long runFrom;
    private static final int RUNS = 2;
    private static final float RUN_SPEED = 30, RUN_GAP = 48;
    private static final long RUN_WAIT = 1200;

    /** {@code fade}: the sheet grows out of the pill and the row goes before it. */
    void drawRow(Canvas c, RectF mini, float show, float playK, GFx.Tap[] taps) {
        placeButtons(mini);
        int ink = text();
        for (int i = 0; i < 4; i++) if (has[i]) drawButton(c, mini, i, ink, show, playK, taps);
        Player.Track t = Player.track;
        if (t == null || wordsR - wordsL < Ui.dpf(20)) return;
        String ad = Player.adStatusText(dock.getContext());
        boolean isAd = !ad.isEmpty();
        say(t.name, isAd ? ad : t.artist);
        int save = c.saveLayer(wordsL, mini.top, wordsR, mini.bottom, null);
        float cy = mini.centerY();
        name.setColor(Ui.alpha(ink, show * seen));
        line.setColor(Ui.alpha(isAd ? 0xFFE69A00 : ink, show * seen));
        boolean more = run(c, shownName, name, shownLine.isEmpty() ? cy + Ui.dpf(5.5f) : cy - Ui.dpf(1.5f));
        more |= run(c, shownLine, line, cy + Ui.dpf(13));
        c.restoreToCount(save);
        if (more) Power.smooth(dock, 2);
    }

    private void say(String n, String l) {
        if (n == null) n = "";
        if (l == null) l = "";
        if (n.equals(shownName) && l.equals(shownLine)) return;
        shownName = n;
        shownLine = l;
        runFrom = SystemClock.uptimeMillis();
    }

    /** Words that do not fit run past twice, then rest: a bar that never stands still would keep the phone awake. */
    private boolean run(Canvas c, String s, TextPaint p, float y) {
        float w = p.measureText(s), room = wordsR - wordsL;
        if (w <= room || w <= 0) { c.drawText(s, wordsL + aside, y, p); return false; }
        float lap = w + Ui.dpf(RUN_GAP);
        long lapMs = RUN_WAIT + (long) (lap / Ui.dpf(RUN_SPEED) * 1000f), gone = SystemClock.uptimeMillis() - runFrom;
        boolean runs = gone < RUNS * lapMs && ValueAnimator.areAnimatorsEnabled() && !Power.saving();
        float x = runs ? Math.max(0f, (gone % lapMs - RUN_WAIT) / 1000f * Ui.dpf(RUN_SPEED)) : 0f;
        c.drawText(s, wordsL + aside - x, y, p);
        if (lap - x < room) c.drawText(s, wordsL + aside - x + lap, y, p);
        edge(c, wordsR, -Ui.dpf(14), 1f);
        if (x > 0) edge(c, wordsL, Ui.dpf(14), Math.min(1f, Math.min(x, lap - x) / Ui.dpf(14)));
        return runs;
    }

    private final LinearGradient edgeG = new LinearGradient(0, 0, 1, 0, 0xFF000000, 0, Shader.TileMode.CLAMP);
    private final Matrix edgeM = new Matrix();
    private void edge(Canvas c, float from, float length, float strength) {
        edgeM.setScale(length, 1f);
        edgeM.postTranslate(from, 0);
        edgeG.setLocalMatrix(edgeM);
        fadeP.setShader(edgeG);
        fadeP.setAlpha(Math.round(255 * strength));
        c.drawRect(Math.min(from, from + length), 0, Math.max(from, from + length), dock.getHeight(), fadeP);
    }

    private void drawButton(Canvas c, RectF mini, int i, int ink, float show, float playK, GFx.Tap[] taps) {
        float x = at[i], y = mini.centerY();
        GFx.Tap tap = i == QUEUE ? queueTap : taps[i == PREV ? Dock.B_PREV : i == PLAY ? Dock.B_PLAY : Dock.B_NEXT];
        float press = Ui.clamp(tap.press.value, 0f, 1f);
        if (press > 0.01f) {
            fill.setColor(Ui.alpha(One.press(), press * show));
            c.drawCircle(x, y, Ui.dpf(PRESS), fill);
        }
        float s = 1f - 0.04f * press;
        int color = Ui.alpha(ink, show);
        if (i == PLAY) {
            drawRing(c, x, y, show);
            GFx.playPause(c, x, y, Ui.dpf(20) * s, playK, color);
        } else if (i == QUEUE) OneGlyph.queue(c, x, y, Ui.dpf(22) * s, color);
        else OneGlyph.skip(c, x, y, Ui.dpf(24) * s, tap.skip, i == PREV, color);
    }
    GFx.Tap queueTap;

    private final Runnable beat = this::onBeat;
    private void onBeat() { if (dock.isShown()) dock.invalidate(); }

    private void drawRing(Canvas c, float x, float y, float show) {
        Player.Track t = Player.track;
        if (t == null || t.duration <= 0) return;
        float r = Ui.dpf((RING - RING_WIDE) / 2f);
        arc.set(x - r, y - r, x + r, y + r);
        int accent = accent();
        ring.setColor(Ui.alpha(accent, TRACK / 255f * show));
        c.drawCircle(x, y, r, ring);
        ring.setColor(Ui.alpha(accent, show));
        float part = Ui.clamp(Player.position() / (float) t.duration, 0f, 1f);
        if (part > 0.001f) c.drawArc(arc, -90f, 360f * part, false, ring);
        dock.removeCallbacks(beat);
        // a step is about a pixel of the ring
        if (Player.playing) dock.postDelayed(beat, Math.max(250L, Math.min(2000L, (long) (t.duration / (2 * Math.PI * r)))));
    }

    // ---- the words pulled aside: another song ----
    private static final float FAR = 72, GIVES = 0.7f, GIVES_NOT = 0.12f;
    private static final long OUT_MS = 125, BACK_MS = 350;
    private boolean sideways;

    boolean onWords(float x) { return x < wordsR; }
    boolean sideways() { return sideways; }

    void pull(float dx) {
        if (!sideways) { sideways = true; if (words != null) words.cancel(); }
        boolean can = Player.neighbour(dx < 0) != null;
        aside = dx * (can ? GIVES : GIVES_NOT);
        seen = 1f - 0.7f * Ui.clamp(Math.abs(aside) / Ui.dpf(FAR), 0f, 1f);
        dock.invalidate();
    }

    void letGo(float dx, boolean counts) {
        sideways = false;
        boolean next = dx < 0;
        boolean goes = counts && Math.abs(dx) * GIVES >= Ui.dpf(FAR) * 0.5f && Player.neighbour(next) != null;
        if (!goes) { glide(aside, 0f, seen, 1f, BACK_MS, One.QUICK, null); return; }
        float out = Math.signum(dx) * Ui.dpf(FAR);
        glide(aside, out, seen, 0f, OUT_MS, One.EVEN, () -> {
            if (next) Player.next(); else Player.prev();
            glide(-out, 0f, 0f, 1f, BACK_MS, One.QUICK, null);
        });
    }

    private void glide(float from, float to, float a0, float a1, long ms, android.animation.TimeInterpolator in, Runnable then) {
        if (words != null) words.cancel();
        words = Ui.animate(0f, 1f, ms, in, a -> {
            float t = (float) a.getAnimatedValue();
            aside = Ui.lerp(from, to, t);
            seen = Ui.lerp(a0, a1, t);
            dock.invalidate();
        });
        if (then != null) words.addListener(new android.animation.AnimatorListenerAdapter() {
            private boolean stopped;
            @Override public void onAnimationCancel(android.animation.Animator a) { stopped = true; }
            @Override public void onAnimationEnd(android.animation.Animator a) { if (!stopped) then.run(); }
        });
    }

    // ---- the search field's pill ----
    private static final float KEY = 48;
    static final int BACK = 0, CLEAR = 1, VOICE = 2;

    static float fieldLeft(RectF pill) { return pill.left + Ui.dpf(KEY); }
    static float fieldRoom(float pillWidth) { return pillWidth - Ui.dpf(KEY * 3); }

    int keyAt(RectF pill, float x, boolean said) {
        if (x < pill.left + Ui.dpf(KEY)) return BACK;
        if (x > pill.right - Ui.dpf(KEY)) return VOICE;
        return said && x > pill.right - Ui.dpf(KEY * 2) ? CLEAR : -1;
    }

    void drawSearch(Canvas c, RectF pill, float shown, boolean said, int pressedKey, float press) {
        float half = Ui.dpf(KEY / 2f), y = pill.centerY();
        float[] x = {pill.left + half, pill.right - half * 3, pill.right - half};
        if (pressedKey >= 0 && press > 0.01f) {
            fill.setColor(Ui.alpha(One.press(), press * shown));
            c.drawCircle(x[pressedKey], y, Ui.dpf(20), fill);
        }
        Icons.draw(c, Icons.BACK, x[0], y, Ui.dpf(24), Ui.alpha(Ui.text(), shown));
        if (said) Icons.draw(c, Icons.CLOSE, x[1], y, Ui.dpf(20), Ui.alpha(Ui.text2(), shown));
        Icons.draw(c, Icons.MIC, x[2], y, Ui.dpf(22), Ui.alpha(Ui.text(), shown));
    }
}
