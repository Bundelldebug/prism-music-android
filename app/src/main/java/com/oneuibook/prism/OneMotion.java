package com.oneuibook.prism;

import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.view.View;

/**
 * The G style's player buttons and how they move: play turning into pause, the skip arrows moving on, shuffle's slash,
 * repeat's ring, a like's rising hearts. Shapes, curves and times after OneMusic (GPL-3.0) - see NOTICE.md.
 */
final class OneMotion {
    private OneMotion() {}

    /** A glyph that draws itself on an {@link Icons.IconView} in place of the icon. */
    interface Face { void draw(Canvas c, float cx, float cy, float size, int color); }

    private static boolean moves(View v) { return v.isShown() && ValueAnimator.areAnimatorsEnabled(); }

    /** A value that runs to its next state and draws its view on the way. */
    private static final class Turn {
        final View v;
        float at = 1f;
        private ValueAnimator run;
        Turn(View v) { this.v = v; }
        void go(float from, long ms, boolean animate) {
            if (run != null) run.cancel();
            run = null;
            if (!animate || !moves(v)) { at = 1f; v.invalidate(); return; }
            at = from;
            run = Ui.animate(from, 1f, ms, One.EVEN, a -> { at = (float) a.getAnimatedValue(); v.invalidate(); });
        }
    }

    // ---------------------------------------------------------------- play / pause
    static final class Play implements Face {
        private final Turn turn;
        private boolean playing;
        Play(View v) { turn = new Turn(v); }
        void set(boolean on, boolean animate) {
            if (on == playing) return;
            playing = on;
            turn.go(1f - turn.at, 200, animate);
        }
        @Override public void draw(Canvas c, float cx, float cy, float size, int color) {
            playPause(c, cx, cy, size, playing ? turn.at : 1f - turn.at, color);
        }
    }

    private static final Paint P = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Path SHAPE = new Path();
    private static final int OUTLINE = 1024, CHAIN = 256;
    private static final float TOP = 7f, LOW = 17f;
    /** The two halves of the triangle and the bar each becomes, as the same number of points along their outer edges. */
    private static float[][] half, bar;

    /** {@code k}: 0 = the play triangle, 1 = the pause bars. */
    static void playPause(Canvas c, float cx, float cy, float size, float k, int color) {
        c.save();
        c.translate(cx - size / 2f, cy - size / 2f);
        c.scale(size / 24f, size / 24f);
        P.setColor(color);
        if (k <= 0f) c.drawPath(triangle(), P);
        else if (k >= 1f) { c.drawPath(bars(0), P); c.drawPath(bars(1), P); }
        else {
            if (half == null) build();
            SHAPE.rewind();
            for (int s = 0; s < 2; s++) {
                float[] a = half[s], b = bar[s];
                for (int i = 0; i < a.length; i += 2) {
                    float x = a[i] + (b[i] - a[i]) * k, y = a[i + 1] + (b[i + 1] - a[i + 1]) * k;
                    if (i == 0) SHAPE.moveTo(x, y); else SHAPE.lineTo(x, y);
                }
                SHAPE.close();
            }
            c.drawPath(SHAPE, P);
        }
        c.restore();
    }

    private static Path triangle, left, right;
    private static Path triangle() {
        if (triangle != null) return triangle;
        Path t = new Path();
        t.moveTo(8.762f, 19.519f);
        t.lineTo(18.011f, 13.476f);
        t.cubicTo(19.148f, 12.82f, 19.148f, 11.18f, 18.011f, 10.524f);
        t.lineTo(8.762f, 4.481f);
        t.cubicTo(7.626f, 3.825f, 6.205f, 4.645f, 6.205f, 5.957f);
        t.lineTo(6.205f, 18.042f);
        t.cubicTo(6.205f, 19.355f, 7.626f, 20.175f, 8.762f, 19.519f);
        t.close();
        return triangle = t;
    }
    private static Path bars(int side) {
        if (left == null) {
            left = new Path();
            left.addRoundRect(6.2504f, 4.541f, 9.7974f, 19.459f, 1.7735f, 1.7735f, Path.Direction.CW);
            right = new Path();
            right.addRoundRect(14.2026f, 4.541f, 17.7496f, 19.459f, 1.7735f, 1.7735f, Path.Direction.CW);
        }
        return side == 0 ? left : right;
    }

    private static void build() {
        float[] whole = outline(triangle());
        float min = Float.MAX_VALUE, max = -Float.MAX_VALUE;
        for (int i = 0; i < whole.length; i += 2) { min = Math.min(min, whole[i]); max = Math.max(max, whole[i]); }
        float cut = (min + max) / 2f;
        float[][] h = new float[2][], b = new float[2][];
        for (int s = 0; s < 2; s++) {
            float[] part = clip(whole, cut, s == 0), edge = outline(bars(s));
            float up = Float.MAX_VALUE, low = -Float.MAX_VALUE;
            for (int i = 0; i < part.length; i += 2) if (part[i] == cut) { up = Math.min(up, part[i + 1]); low = Math.max(low, part[i + 1]); }
            float face = s == 0 ? 9.7974f : 14.2026f;
            // both run the way round their outline goes: the left side up its outer edge, the right one down
            h[s] = s == 0 ? chain(part, cut, low, cut, up) : chain(part, cut, up, cut, low);
            b[s] = s == 0 ? chain(edge, face, LOW, face, TOP) : chain(edge, face, TOP, face, LOW);
        }
        bar = b;
        half = h;
    }

    /** Points evenly along the outline, clockwise on screen. */
    private static float[] outline(Path p) {
        PathMeasure m = new PathMeasure(p, true);
        float len = m.getLength(), area = 0;
        float[] out = new float[OUTLINE * 2], at = new float[2];
        for (int i = 0; i < OUTLINE; i++) {
            m.getPosTan(len * i / OUTLINE, at, null);
            out[i * 2] = at[0];
            out[i * 2 + 1] = at[1];
        }
        for (int i = 0; i < OUTLINE; i++) {
            int n = (i + 1) % OUTLINE;
            area += out[i * 2] * out[n * 2 + 1] - out[i * 2 + 1] * out[n * 2];
        }
        if (area >= 0) return out;
        float[] back = new float[out.length];
        for (int i = 0; i < OUTLINE; i++) { back[i * 2] = out[(OUTLINE - 1 - i) * 2]; back[i * 2 + 1] = out[(OUTLINE - 1 - i) * 2 + 1]; }
        return back;
    }

    private static float[] clip(float[] pts, float cut, boolean keepLeft) {
        float[] out = new float[pts.length + 8];
        int n = 0, count = pts.length / 2;
        for (int i = 0; i < count; i++) {
            int j = (i + 1) % count;
            float ax = pts[i * 2], ay = pts[i * 2 + 1], bx = pts[j * 2], by = pts[j * 2 + 1];
            boolean a = keepLeft ? ax <= cut : ax >= cut, b = keepLeft ? bx <= cut : bx >= cut;
            if (a) { out[n++] = ax; out[n++] = ay; }
            if (a != b) { out[n++] = cut; out[n++] = ay + (by - ay) * (cut - ax) / (bx - ax); }
        }
        return java.util.Arrays.copyOf(out, n);
    }

    private static int nearest(float[] p, float x, float y) {
        int at = 0;
        float best = Float.MAX_VALUE;
        for (int i = 0; i < p.length; i += 2) {
            float d = (p[i] - x) * (p[i] - x) + (p[i + 1] - y) * (p[i + 1] - y);
            if (d < best) { best = d; at = i / 2; }
        }
        return at;
    }

    /** The outline from one point round to another, as {@link #CHAIN} points evenly along its length. */
    private static float[] chain(float[] p, float x0, float y0, float x1, float y1) {
        int count = p.length / 2, i = nearest(p, x0, y0), last = nearest(p, x1, y1), n = 0;
        float[] q = new float[p.length + 4];
        q[n++] = x0; q[n++] = y0;
        for (; i != last; i = (i + 1) % count) { q[n++] = p[i * 2]; q[n++] = p[i * 2 + 1]; }
        q[n++] = x1; q[n++] = y1;
        int m = n / 2;
        float[] d = new float[m], out = new float[CHAIN * 2];
        for (int k = 1; k < m; k++) d[k] = d[k - 1] + (float) Math.hypot(q[k * 2] - q[k * 2 - 2], q[k * 2 + 1] - q[k * 2 - 1]);
        int s = 1;
        for (int k = 0; k < CHAIN; k++) {
            float want = d[m - 1] * k / (CHAIN - 1);
            while (s < m - 1 && d[s] < want) s++;
            float span = d[s] - d[s - 1], t = span > 0 ? (want - d[s - 1]) / span : 0;
            out[k * 2] = Ui.lerp(q[s * 2 - 2], q[s * 2], t);
            out[k * 2 + 1] = Ui.lerp(q[s * 2 - 1], q[s * 2 + 1], t);
        }
        return out;
    }

    // ---------------------------------------------------------------- skip, shuffle, repeat
    static final class Skip implements Face {
        private final Turn turn;
        private final boolean back;
        Skip(View v, boolean back) { turn = new Turn(v); this.back = back; }
        void go() { turn.go(0f, 300, true); }
        @Override public void draw(Canvas c, float cx, float cy, float size, int color) { OneGlyph.skip(c, cx, cy, size, turn.at, back, color); }
    }

    static final class Shuffle implements Face {
        private final Turn turn;
        private boolean on;
        Shuffle(View v) { turn = new Turn(v); }
        void set(boolean want, boolean animate) {
            if (want == on) return;
            on = want;
            turn.go(1f - turn.at, 200, animate);
        }
        @Override public void draw(Canvas c, float cx, float cy, float size, int color) {
            OneGlyph.shuffle(c, cx, cy, size, on ? turn.at : 1f - turn.at, color);
        }
    }

    static final class Repeat implements Face {
        private final Turn turn;
        private int was, now;
        Repeat(View v) { turn = new Turn(v); }
        void set(String mode, boolean animate) {
            int want = "track".equals(mode) ? OneGlyph.THIS : "context".equals(mode) ? OneGlyph.ALL : OneGlyph.OFF;
            if (want == now) return;
            was = now;
            now = want;
            turn.go(0f, 300, animate);
        }
        @Override public void draw(Canvas c, float cx, float cy, float size, int color) { OneGlyph.repeat(c, cx, cy, size, was, now, turn.at, color); }
    }

    // ---------------------------------------------------------------- hearts
    /** A like: small hearts rise from the button, fan out and fade. */
    static final class Hearts extends View {
        private static final int COUNT = 10;
        private static final android.animation.TimeInterpolator WAY = new android.view.animation.PathInterpolator(0.07f, 0.42f, 0.4f, 1f);
        private final float[][] h = new float[COUNT][5];
        private final java.util.Random random = new java.util.Random();
        private ValueAnimator run;
        private float ms;
        int color = 0xFFFFFFFF;

        Hearts(android.content.Context c) { super(c); setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO); }

        private float between(float a, float b) { return a + random.nextFloat() * (b - a); }

        void rise() {
            if (!moves(this) || Power.saving()) return;
            float end = 0;
            for (int i = 0; i < COUNT; i++) {
                h[i][0] = between(800, 2000);
                h[i][1] = Ui.dpf(between(50, 200));
                h[i][2] = -90 + between(-40, 40);
                h[i][3] = between(0.1f, 0.5f);
                h[i][4] = between(0.6f, 1f);
                end = Math.max(end, i * 50 + h[i][0]);
            }
            if (run != null) run.cancel();
            run = Ui.animate(0f, end, (long) end, new android.view.animation.LinearInterpolator(), a -> { ms = (float) a.getAnimatedValue(); invalidate(); });
        }

        @Override protected void onDraw(Canvas c) {
            if (run == null || !run.isRunning()) return;
            for (int i = 0; i < COUNT; i++) {
                float raw = (ms - i * 50) / h[i][0];
                if (raw <= 0 || raw >= 1) continue;
                float t = WAY.getInterpolation(raw);
                float seen = t < 0.2f ? 0f : t < 0.4f ? 0.6f * (t - 0.2f) / 0.2f : 0.6f * (1f - (t - 0.4f) / 0.6f);
                if (seen <= 0) continue;
                double way = Math.toRadians(h[i][2] + (h[i][2] > -90 ? -20 : 20) * t);
                float x = getWidth() / 2f + (float) Math.cos(way) * h[i][1] * t, y = getHeight() + (float) Math.sin(way) * h[i][1] * t;
                float s = Ui.dpf(64) * Ui.lerp(h[i][3], h[i][4], t);
                Icons.draw(c, Icons.HEART_FILL, x, y - s / 2f, s, Ui.alpha(color, seen));
            }
        }
        @Override protected void onDetachedFromWindow() { if (run != null) run.cancel(); super.onDetachedFromWindow(); }
    }

    // ---------------------------------------------------------------- the song that plays, in a list
    /** Three columns of dots that jump to the music; at rest one row of them. */
    static final class Dots extends View {
        private static final int MOST = 5;
        private final int[] high = {3, 3, 3}, want = {2, 5, 3};
        private final java.util.Random random = new java.util.Random();
        private final int color;
        private boolean waiting;
        private final Runnable step = () -> { waiting = false; move(); invalidate(); };

        Dots(android.content.Context c, int color) { super(c); this.color = color; }

        boolean live() { return Player.playing && !Power.saving() && ValueAnimator.areAnimatorsEnabled(); }

        void move() {
            for (int i = 0; i < 3; i++) {
                if (!live()) want[i] = 3;
                else if (high[i] == want[i]) want[i] = random.nextInt(MOST + 1);
                high[i] += Integer.compare(want[i], high[i]);
            }
        }

        void sync() { invalidate(); }

        boolean resting() { return !live() && high[0] == 3 && high[1] == 3 && high[2] == 3; }

        void paint(Canvas c, float size) {
            float s = size / 24f;
            boolean rest = resting();
            for (int i = 0; i < 3; i++) for (int d = 0; d < high[i]; d++) {
                if (rest && d != 2) continue;
                P.setColor(Ui.alpha(color, 1f - (rest ? 0 : Math.max(0, d - want[i] + 1) * 0.24f)));
                c.drawCircle((7.5f + i * 4.5f) * s, (20.25f - d * 4f) * s, 1.25f * s, P);
            }
        }

        @Override protected void onDraw(Canvas c) {
            paint(c, Math.min(getWidth(), getHeight()));
            if (resting() || waiting || !isShown()) return;
            waiting = true;
            postDelayed(step, Power.next(live() ? 100 : 80));
        }
        @Override protected void onDetachedFromWindow() { removeCallbacks(step); waiting = false; super.onDetachedFromWindow(); }
    }
}
