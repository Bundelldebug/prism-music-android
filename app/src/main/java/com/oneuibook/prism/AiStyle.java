package com.oneuibook.prism;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.RenderEffect;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * The E style's own components, modelled on Google's AI-era design film: a rainbow aurora rising from the bottom of a
 * pure black (or white) stage, shape-morphing blobs, tonal cards lit from
 * below, gradient greetings that sharpen out of a blur, and the opening light streak that grows into a pill.
 * No third-party logos or brand marks are drawn.
 */
final class AiStyle {
    private AiStyle() {}

    /** The spectrum of the aurora. One main colour turns it into shades of that colour: see {@link #retint()}. */
    static int BLUE = 0xFF3186FF, LAVENDER = 0xFF8E7CFF, PINK = 0xFFFE61A0, RED = 0xFFFB413E,
            YELLOW = 0xFFFDC701, GREEN = 0xFF0DBC5F, CYAN = 0xFF00D3F2;

    private static final Paint blobPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Matrix mx = new Matrix();
    private static final RectF arc = new RectF();
    private static final RadialGradient[] unit = new RadialGradient[6];
    private static final int[] AURORA = {RED, PINK, LAVENDER, BLUE, GREEN, YELLOW};

    static void retint() {
        if (GFx.oneColour()) {
            int b = GFx.base(GFx.BLUE), t = GFx.tail(GFx.BLUE);
            BLUE = b;
            LAVENDER = Ui.mix(b, t, 0.5f);
            PINK = t;
            RED = Ui.mix(b, 0xFF000000, 0.14f);
            YELLOW = Ui.mix(t, 0xFFFFFFFF, 0.3f);
            GREEN = Ui.mix(b, 0xFFFFFFFF, 0.22f);
            CYAN = Ui.mix(b, 0xFFFFFFFF, 0.38f);
        } else {
            BLUE = 0xFF3186FF; LAVENDER = 0xFF8E7CFF; PINK = 0xFFFE61A0; RED = 0xFFFB413E;
            YELLOW = 0xFFFDC701; GREEN = 0xFF0DBC5F; CYAN = 0xFF00D3F2;
        }
        int[] now = {RED, PINK, LAVENDER, BLUE, GREEN, YELLOW};
        for (int i = 0; i < now.length; i++) {
            if (AURORA[i] != now[i]) unit[i] = null;
            AURORA[i] = now[i];
        }
        loaderGrad = null;
        sparkleSweep = null;
    }
    private static BlurMaskFilter soft;

    static {
        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeCap(Paint.Cap.ROUND);
    }

    /** A soft unit-radius glow for {@code col}; the six aurora colours are cached by slot. */
    private static RadialGradient glow(int i, int col) {
        if (unit[i] == null) unit[i] = soft(col);
        return unit[i];
    }

    private static RadialGradient soft(int col) {
        return new RadialGradient(0, 0, 1,
                new int[]{col, Ui.alpha(col, 0.52f), Ui.alpha(col, 0.14f), col & 0x00FFFFFF},
                new float[]{0f, 0.40f, 0.74f, 1f}, Shader.TileMode.CLAMP);
    }

    /** One elliptical light spot; {@code i} is the colour's slot in {@link #AURORA}. */
    private static void spot(Canvas c, int i, float cx, float cy, float rx, float ry, float a) {
        if (rx < 1f || ry < 1f || a <= 0.004f) return;
        RadialGradient g = glow(i, AURORA[i]);
        mx.setScale(rx, ry);
        mx.postTranslate(cx, cy);
        g.setLocalMatrix(mx);
        blobPaint.setShader(g);
        blobPaint.setAlpha(Math.round(255 * Ui.clamp(a, 0f, 1f)));
        c.drawRect(cx - rx, cy - ry, cx + rx, cy + ry, blobPaint);
        blobPaint.setShader(null);
        blobPaint.setAlpha(255);
    }

    private static final int S_RED = 0, S_PINK = 1, S_LAVENDER = 2, S_BLUE = 3;

    /**
     * The aurora: colour rising from the bottom edge. Dark stage = full spectrum drifting sideways; light stage = the
     * calm blue-to-lavender wash of a voice session.
     */
    private static final float AURORA_TALL = 1.4f;
    static void aurora(Canvas c, float left, float right, float bottom, float height, float intensity, float t, boolean dark) {
        if (intensity <= 0.01f || height <= 1f || right - left <= 1f) return;
        float w = right - left;
        c.save();
        c.clipRect(left, bottom - height * AURORA_TALL, right, bottom);
        if (dark) {
            for (int i = 0; i < AURORA.length; i++) {
                float f = (i + 0.5f) / AURORA.length + 0.11f * (float) Math.sin(t * (0.21f + 0.05f * i) + i * 1.9f);
                float lift = 0.82f + 0.30f * (float) Math.sin(t * (0.37f + 0.03f * i) + i * 2.7f);
                spot(c, i, left + w * f, bottom + height * 0.16f, w * 0.34f, height * lift, 0.50f * intensity);
            }
        } else {
            spot(c, S_BLUE, left + w * (0.50f + 0.14f * (float) Math.sin(t * 0.31f)), bottom + height * 0.10f, w * 0.80f, height * 1.05f, 0.34f * intensity);
            spot(c, S_LAVENDER, left + w * (0.16f + 0.10f * (float) Math.sin(t * 0.43f + 2f)), bottom + height * 0.12f, w * 0.46f, height * 0.82f, 0.30f * intensity);
            spot(c, S_PINK, left + w * (0.88f + 0.08f * (float) Math.cos(t * 0.27f)), bottom + height * 0.20f, w * 0.34f, height * 0.62f, 0.16f * intensity);
        }
        c.restore();
    }

    // ---------------------------------------------------------------- shape morphing

    /** Polar shapes the blob cycles through: circle, squircle, scallop, four-petal. {lobes, depth} */
    private static final float[][] SHAPES = {{4, 0f}, {4, -0.055f}, {9, 0.055f}, {4, 0.16f}};

    /** Builds the blob outline; {@code phase} counts shapes (1.0 = one morph step), {@code amount} 0 = plain circle. */
    static void blobPath(Path out, float cx, float cy, float radius, float phase, float spin, float amount) {
        int n = SHAPES.length;
        int i = ((int) Math.floor(phase)) % n;
        if (i < 0) i += n;
        float f = phase - (float) Math.floor(phase);
        // hold each shape briefly, then ease into the next one
        float e = Ui.clamp((f - 0.28f) / 0.72f, 0f, 1f);
        e = e * e * (3f - 2f * e);
        float[] a = SHAPES[i], b = SHAPES[(i + 1) % n];
        out.reset();
        final int steps = 90;
        for (int s = 0; s <= steps; s++) {
            double th = Math.PI * 2 * s / steps;
            double da = a[1] * Math.cos(a[0] * th), db = b[1] * Math.cos(b[0] * th);
            double rr = radius * (1 + amount * (da + (db - da) * e));
            float x = (float) (cx + rr * Math.cos(th + spin)), y = (float) (cy + rr * Math.sin(th + spin));
            if (s == 0) out.moveTo(x, y); else out.lineTo(x, y);
        }
        out.close();
    }


    private static final RectF loaderArc = new RectF();
    private static LinearGradient loaderGrad;
    private static RadialGradient stageCoverGrad;
    private static int stageCoverCol;
    private static boolean stageCoverDark;
    private static SweepGradient sparkleSweep;
    private static float[] htSinAEven = new float[0], htCosBEven = new float[0], htSinBEven = new float[0];
    private static float[] htSinAOdd = new float[0], htCosBOdd = new float[0], htSinBOdd = new float[0];

    /** The 10.5-13.5s two-tone thick rounded-cap progress ring with a subtle inner glow. */
    static void loader(Canvas c, float cx, float cy, float radius, float t) {
        spot(c, S_BLUE, cx, cy, radius * 2.1f, radius * 2.1f, 0.28f);
        float stroke = Math.max(Ui.dpf(4.5f), radius * 0.28f);
        float r = radius - stroke * 0.5f;
        loaderArc.set(cx - r, cy - r, cx + r, cy + r);
        strokePaint.setStrokeWidth(stroke);
        strokePaint.setShader(null);
        // Dim navy secondary track arc
        strokePaint.setColor(Ui.dark ? 0xFF132860 : Ui.alpha(GFx.base(GFx.BLUE), 0.22f));
        float spin = (t * 240f) % 360f;
        float activeSweep = 215f + 45f * (float) Math.sin(t * 2.6f);
        float gap = 28f;
        float trackSweep = Math.max(24f, 360f - activeSweep - gap * 2f);
        c.drawArc(loaderArc, spin + activeSweep + gap, trackSweep, false, strokePaint);
        // Bright gradient active arc
        if (loaderGrad == null) {
            int b = GFx.base(GFx.BLUE), tail = GFx.tail(GFx.BLUE);
            loaderGrad = new LinearGradient(0f, 0f, 1f, 1f,
                    new int[]{b, Ui.mix(b, tail, 0.5f), Ui.mix(tail, 0xFFEAF7FF, 0.35f)}, null, Shader.TileMode.CLAMP);
        }
        float d = Math.max(1f, r * 2f);
        mx.setScale(d, d);
        mx.postTranslate(cx - r, cy - r);
        loaderGrad.setLocalMatrix(mx);
        strokePaint.setShader(loaderGrad);
        strokePaint.setColor(0xFFFFFFFF);
        c.drawArc(loaderArc, spin, activeSweep, false, strokePaint);
        strokePaint.setShader(null);
    }

    /** The play button's backdrop: a circle at rest, a slowly morphing, turning shape while music plays. */
    static final class BlobDrawable extends Drawable implements Runnable {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final Matrix bloomM = new Matrix();
        private RadialGradient bloomGrad;
        private int bloomTail;
        private float bloomAmt = -1f;
        private boolean playing;
        private float amount, phase, spin;
        private long last;
        private boolean scheduled;

        void setPlaying(boolean on) {
            if (playing == on) return;
            playing = on;
            last = 0;
            invalidateSelf();
        }

        @Override public void draw(Canvas c) {
            long now = SystemClock.uptimeMillis();
            float dt = last == 0 ? 0f : Math.min(0.1f, (now - last) / 1000f);
            last = now;
            float target = playing ? 1f : 0f;
            amount += (target - amount) * Math.min(1f, dt * 6f);
            if (Math.abs(amount - target) < 0.004f) amount = target;
            if (playing && !Power.saving()) { phase += dt * 0.55f; spin += dt * 0.55f; }
            float cx = getBounds().exactCenterX(), cy = getBounds().exactCenterY();
            float rad = Math.min(getBounds().width(), getBounds().height()) * 0.47f;
            blobPath(path, cx, cy, rad * 0.94f, phase, spin, amount);
            spot(c, S_BLUE, cx, cy, rad * 1.5f, rad * 1.5f, 0.30f + 0.18f * amount);
            p.setShader(GFx.sharedShader(GFx.BLUE, cx - rad, cy - rad, cx + rad, cy + rad));
            c.drawPath(path, p);
            // 10.5-11.5s bottom-right luminous radial bloom inside the active AI shape
            int tail = GFx.tail(GFx.BLUE);
            if (bloomGrad == null || bloomTail != tail || Math.abs(amount - bloomAmt) > 0.02f) {
                bloomTail = tail;
                bloomAmt = amount;
                int hot = Ui.mix(tail, 0xFFE8F7FF, 0.72f);
                bloomGrad = new RadialGradient(0f, 0f, 1f,
                        new int[]{Ui.alpha(hot, 0.76f + 0.18f * amount), Ui.alpha(tail, 0.34f), 0x00FFFFFF},
                        new float[]{0f, 0.48f, 1f}, Shader.TileMode.CLAMP);
            }
            float br = Math.max(1f, rad * 1.15f);
            bloomM.setScale(br, br);
            bloomM.postTranslate(cx + rad * 0.22f, cy + rad * 0.76f);
            bloomGrad.setLocalMatrix(bloomM);
            p.setShader(bloomGrad);
            c.drawPath(path, p);
            p.setShader(null);
            if ((playing || amount != target) && !scheduled && isVisible() && getCallback() != null && ValueAnimator.areAnimatorsEnabled()) {
                scheduled = true;
                scheduleSelf(this, SystemClock.uptimeMillis() + (Power.saving() && amount == target ? Power.next(1000L) : Power.smooth(null)));
            }
        }

        @Override public void run() { scheduled = false; invalidateSelf(); }
        @Override public boolean setVisible(boolean visible, boolean restart) {
            boolean r = super.setVisible(visible, restart);
            if (!visible) { unscheduleSelf(this); scheduled = false; last = 0; }
            return r;
        }
        @Override public void setAlpha(int alpha) { p.setAlpha(alpha); }
        @Override public void setColorFilter(ColorFilter cf) { p.setColorFilter(cf); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    // ---------------------------------------------------------------- player stage

    private static final Paint dots = new Paint(Paint.ANTI_ALIAS_FLAG);

    /** Halftone wave: a field of dots whose size follows two slow interfering waves. */
    static void halftone(Canvas c, float left, float top, float right, float bottom, int color, float strength, float t, float alpha) {
        if (strength * alpha <= 0.01f || right <= left || bottom <= top) return;
        float g = Ui.dpf(11);
        float halfG = g * 0.5f;
        float dotBase = Ui.dpf(1.7f);
        float invSpanY = 1f / Math.max(1f, bottom - top);
        float invGx = 1f / (g * 5.2f);
        float invGy = 1f / (g * 4.1f);
        float invGxy = 1f / (g * 11.0f);
        int cols = (int) Math.ceil((right - left) / g) + 2;
        if (htSinAEven.length < cols) {
            htSinAEven = new float[cols]; htCosBEven = new float[cols]; htSinBEven = new float[cols];
            htSinAOdd = new float[cols]; htCosBOdd = new float[cols]; htSinBOdd = new float[cols];
        }
        double tA = t * 0.55;
        double tB = t * 0.42;
        for (int ci = 0; ci < cols; ci++) {
            float xe = left + halfG + ci * g;
            double ae = xe * invGx + tA, be = xe * invGxy;
            htSinAEven[ci] = (float) Math.sin(ae);
            htCosBEven[ci] = (float) Math.cos(be);
            htSinBEven[ci] = (float) Math.sin(be);
            float xo = xe + halfG;
            double ao = xo * invGx + tA, bo = xo * invGxy;
            htSinAOdd[ci] = (float) Math.sin(ao);
            htCosBOdd[ci] = (float) Math.cos(bo);
            htSinBOdd[ci] = (float) Math.sin(bo);
        }
        dots.setColor(color);
        for (float y = top + halfG; y < bottom; y += g) {
            float v = (y - top) * invSpanY;
            boolean odd = (((int) (y / g)) & 1) != 0;
            float[] sA = odd ? htSinAOdd : htSinAEven;
            float[] cB = odd ? htCosBOdd : htCosBEven;
            float[] sB = odd ? htSinBOdd : htSinBEven;
            double yt = y * invGy - tB;
            float cy = (float) Math.cos(yt), sy = (float) Math.sin(yt);
            float xStart = left + halfG + (odd ? halfG : 0f);
            float vStr = v * strength;
            int ci = 0;
            for (float x = xStart; x < right && ci < cols; x += g, ci++) {
                float w = sA[ci] + (cy * cB[ci] - sy * sB[ci]);
                float k = Ui.clamp((w - 0.15f) / 1.6f, 0f, 1f) * vStr;
                if (k < 0.06f) continue;
                dots.setAlpha(Math.round(255 * 0.55f * k * alpha));
                c.drawCircle(x, y, dotBase * (0.45f + 0.55f * k), dots);
            }
        }
        dots.setAlpha(255);
    }

    private static final SoftLayer stageGround = new SoftLayer("ai-ground"), stageAurora = new SoftLayer("ai-aurora");
    private static final RectF auroraAt = new RectF();

    /** Full-screen player backdrop: black (or white in light mode) stage, cover colour, halftone swell and aurora. */
    static void playerStage(Canvas c, RectF r, int coverColor, boolean playing, float t, float alpha) {
        float breathe = playing ? 0.92f + 0.08f * (float) Math.sin(t * 2.4f) : 0.62f;
        int dotColor = Ui.dark ? 0xFF9C8CFF : 0xFF5A7FFF;
        float dotStrength = Ui.dark ? 0.65f : 0.24f, high = r.height() * 0.30f;
        if (!c.isHardwareAccelerated()) {
            stageGround(c, r, coverColor);
            halftone(c, r.left, r.top + r.height() * 0.62f, r.right, r.bottom, dotColor, dotStrength, t, 1f);
            aurora(c, r.left, r.right, r.bottom, high, breathe, t, Ui.dark);
            return;
        }
        // the ground stays as it is until the song or the theme changes; only the glow at the bottom is drawn again
        stageGround.draw(c, r, alpha, (((long) coverColor) << 1) | (Ui.dark ? 1 : 0), small -> stageGround(small, r, coverColor));
        halftone(c, r.left, r.top + r.height() * 0.62f, r.right, r.bottom, dotColor, dotStrength, t, alpha);
        auroraAt.set(r.left, r.bottom - high * AURORA_TALL, r.right, r.bottom);
        stageAurora.draw(c, auroraAt, alpha, null, small -> aurora(small, r.left, r.right, r.bottom, high, breathe, t, Ui.dark));
    }

    private static void stageGround(Canvas c, RectF r, int coverColor) {
        fillPaint.setShader(null);
        fillPaint.setColor(Ui.dark ? 0xFF000000 : 0xFFFDFDFE);
        c.drawRect(r, fillPaint);
        spot(c, S_LAVENDER, r.centerX(), r.top - r.height() * 0.06f, r.width() * 0.9f, r.height() * 0.30f, Ui.dark ? 0.16f : 0.10f);
        fillPaint.setColor(0xFFFFFFFF);
        if (stageCoverGrad == null || stageCoverCol != coverColor || stageCoverDark != Ui.dark) {
            stageCoverCol = coverColor;
            stageCoverDark = Ui.dark;
            stageCoverGrad = new RadialGradient(0f, 0f, 1f,
                    Ui.alpha(coverColor, Ui.dark ? 0.34f : 0.14f), coverColor & 0x00FFFFFF, Shader.TileMode.CLAMP);
        }
        float rad = Math.max(1f, r.width() * 0.86f);
        mx.setScale(rad, rad);
        mx.postTranslate(r.centerX(), r.top + r.height() * 0.34f);
        stageCoverGrad.setLocalMatrix(mx);
        fillPaint.setShader(stageCoverGrad);
        c.drawRect(r, fillPaint);
        fillPaint.setShader(null);
    }

    // ---------------------------------------------------------------- sparkle, greeting, ask pill

    private static final Path star = new Path();

    /** Four-point sparkle filled with a turning spectrum. */
    static void sparkle(Canvas c, float cx, float cy, float radius, float spin, float alpha) {
        if (radius < 0.5f || alpha <= 0.004f) return;
        star.reset();
        float k = radius * 0.16f;
        star.moveTo(cx, cy - radius);
        star.cubicTo(cx + k, cy - k * 2.2f, cx + k * 2.2f, cy - k, cx + radius, cy);
        star.cubicTo(cx + k * 2.2f, cy + k, cx + k, cy + k * 2.2f, cx, cy + radius);
        star.cubicTo(cx - k, cy + k * 2.2f, cx - k * 2.2f, cy + k, cx - radius, cy);
        star.cubicTo(cx - k * 2.2f, cy - k, cx - k, cy - k * 2.2f, cx, cy - radius);
        star.close();
        if (sparkleSweep == null) {
            sparkleSweep = new SweepGradient(0f, 0f, new int[]{BLUE, CYAN, GREEN, YELLOW, RED, PINK, LAVENDER, BLUE}, null);
        }
        mx.setRotate((float) Math.toDegrees(spin));
        mx.postTranslate(cx, cy);
        sparkleSweep.setLocalMatrix(mx);
        fillPaint.setColor(0xFFFFFFFF);
        fillPaint.setShader(sparkleSweep);
        fillPaint.setAlpha(Math.round(255 * Ui.clamp(alpha, 0f, 1f)));
        c.save();
        c.rotate((float) Math.sin(spin) * 8f, cx, cy);
        c.drawPath(star, fillPaint);
        c.restore();
        fillPaint.setShader(null);
        fillPaint.setAlpha(255);
    }

    static final class SparkleView extends View {
        private final long born = SystemClock.uptimeMillis();
        SparkleView(Context c) { super(c); }
        @Override protected void onDraw(Canvas c) {
            float t = (SystemClock.uptimeMillis() - born) / 1000f;
            boolean anim = ValueAnimator.areAnimatorsEnabled();
            if (!anim) t = 10f;
            float grow = Ui.clamp(t / 0.6f, 0f, 1f);
            float back = 1f + 2.2f * (float) Math.pow(grow - 1, 3) + 1.2f * (float) Math.pow(grow - 1, 2);
            float rad = Math.min(getWidth(), getHeight()) / 2f * 0.92f;
            sparkle(c, getWidth() / 2f, getHeight() / 2f, rad * Math.max(0.05f, back), Math.min(t, 2.6f) * 1.2f + (1 - grow) * 4f, 1f);
            // a short intro spin only: the home screen must not redraw forever
            if (t < 2.6f && isShown()) postInvalidateOnAnimation();
        }
    }

    /** Text that sharpens out of a soft blur while rising into place. */
    static void blurIn(View v, long delay) {
        blurIn(v, delay, null);
    }

    /**
     * Same, but the rise is handed to {@code rise} instead of being written to the view's translation: for views whose
     * translation is owned by a layout (the player's title sits translated into the header while lyrics are open).
     */
    static void blurIn(View v, long delay, java.util.function.Consumer<Float> rise) {
        if (!ValueAnimator.areAnimatorsEnabled()) return;
        // Item 10: cancel any prior blurIn animator on this view & guarantee RenderEffect is cleared on cancel/end
        Object prev = v.getTag(0x7F0A99B1);
        if (prev instanceof ValueAnimator) ((ValueAnimator) prev).cancel();
        v.setAlpha(0f);
        ValueAnimator a = ValueAnimator.ofFloat(0f, 1f);
        v.setTag(0x7F0A99B1, a);
        a.setStartDelay(delay);
        a.setDuration(720);
        a.setInterpolator(Ui.EMPHASIZED);
        a.addUpdateListener(an -> {
            float k = (float) an.getAnimatedValue();
            v.setAlpha(Ui.clamp(k, 0f, 1f));
            if (rise != null) rise.accept(Ui.dpf(18) * (1 - k));
            else v.setTranslationY(Ui.dpf(18) * (1 - k));
            float blur = Ui.dpf(14) * (1 - k);
            v.setRenderEffect(blur < 0.5f ? null : RenderEffect.createBlurEffect(blur, blur, Shader.TileMode.DECAL));
        });
        a.addListener(new android.animation.AnimatorListenerAdapter() {
            private void clean() {
                v.setRenderEffect(null);
                if (v.getTag(0x7F0A99B1) == a) v.setTag(0x7F0A99B1, null);
            }
            @Override public void onAnimationEnd(android.animation.Animator animation) { clean(); }
            @Override public void onAnimationCancel(android.animation.Animator animation) { clean(); }
        });
        a.start();
    }

    /** Home header of the Android style: sparkle, gradient greeting and question. */
    static View hero(MainActivity m, String greeting) {
        LinearLayout box = new LinearLayout(m);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setClipChildren(false);
        box.setClipToPadding(false);
        box.setPadding(Ui.dp(22), Ui.dp(10), Ui.dp(18), Ui.dp(16));
        SparkleView sp = new SparkleView(m);
        box.addView(sp, new LinearLayout.LayoutParams(Ui.dp(30), Ui.dp(30)));
        TextView hi = Ui.text(m, greeting, 29, Ui.medium, Ui.primary());
        hi.setSingleLine(false);
        float tw = Math.max(1f, hi.getPaint().measureText(greeting));
        hi.getPaint().setShader(new LinearGradient(0, 0, tw, 0,
                Ui.dark ? new int[]{GFx.base(GFx.BLUE), GFx.base(GFx.BLUE), GFx.tail(GFx.BLUE), GFx.tail(GFx.RED)}
                        : GFx.oneColour() ? new int[]{GFx.deep(), GFx.deep(), Ui.mix(GFx.deep(), GFx.base(GFx.BLUE), 0.6f),
                                Ui.mix(GFx.tail(GFx.BLUE), 0xFF000000, 0.28f)}
                        : new int[]{0xFF1967D2, 0xFF1967D2, 0xFF6B5BE6, 0xFFC94F8C},
                new float[]{0f, 0.42f, 0.74f, 1f}, Shader.TileMode.CLAMP));
        LinearLayout.LayoutParams hl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hl.topMargin = Ui.dp(12);
        box.addView(hi, hl);
        TextView ask = Ui.text(m, m.getString(R.string.ai_question), 29, Ui.medium, Ui.text());
        ask.setSingleLine(false);
        box.addView(ask, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        blurIn(hi, 40);
        blurIn(ask, 150);
        return box;
    }

    // ---------------------------------------------------------------- tonal card

    /** Card lit from its lower edge, like the film's suggestion cards. */
    static final class TonalDrawable extends Drawable {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path clip = new Path();
        private final RectF r = new RectF();
        private final Matrix m = new Matrix();
        private final RadialGradient g = new RadialGradient(0, 0, 1,
                new int[]{Ui.alpha(BLUE, Ui.dark ? 0.34f : 0.20f), BLUE & 0x00FFFFFF}, null, Shader.TileMode.CLAMP);
        private final float radius;

        TonalDrawable(float radiusDp) { radius = Ui.dpf(radiusDp); }

        @Override public void draw(Canvas c) {
            r.set(getBounds());
            if (r.isEmpty()) return;
            p.setShader(null);
            p.setStyle(Paint.Style.FILL);
            p.setColor(Ui.card());
            c.drawRoundRect(r, radius, radius, p);
            float rx = r.width() * 0.72f, ry = Math.min(Ui.dpf(86), r.height() * 0.8f);
            m.setScale(rx, ry);
            m.postTranslate(r.centerX(), r.bottom + ry * 0.12f);
            g.setLocalMatrix(m);
            c.save();
            clip.reset();
            clip.addRoundRect(r, radius, radius, Path.Direction.CW);
            c.clipPath(clip);
            p.setColor(0xFFFFFFFF);
            p.setShader(g);
            c.drawRect(r, p);
            c.restore();
            p.setShader(null);
            GFx.rimLight(c, r, radius, GFx.BLUE, Ui.dark ? 0.72f : 0.50f);
            p.setStyle(Paint.Style.STROKE);
            float sw = Math.max(1f, Ui.dpf(0.7f));
            p.setStrokeWidth(sw);
            p.setColor(Ui.dark ? 0x1FFFFFFF : 0x12000000);
            r.inset(sw / 2f, sw / 2f);
            c.drawRoundRect(r, radius, radius, p);
        }

        @Override public void getOutline(android.graphics.Outline o) { o.setRoundRect(getBounds(), radius); }
        @Override public void setAlpha(int alpha) {}
        @Override public void setColorFilter(ColorFilter cf) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    // ---------------------------------------------------------------- opening animation

    private static boolean introPlayed;
    /** Set when the user switches to the E style so the opening plays again. */
    static boolean introRequested;

    static void maybeIntro(MainActivity m, FrameLayout root) {
        if (!Ui.eStyle || (introPlayed && !introRequested)) return;
        introPlayed = true;
        introRequested = false;
        if (!ValueAnimator.areAnimatorsEnabled()) return;
        root.addView(new Intro(m), new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    /**
     * Opening: aurora blooms out of black, a light streak stretches across, thickens into the ask pill whose text types in,
     * then the stage dissolves into the app. Tap to skip.
     */
    static final class Intro extends View {
        static final float LENGTH = 2.3f;
        private final long born = SystemClock.uptimeMillis();
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final android.text.TextPaint tp = new android.text.TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private final String text;
        private boolean done;

        Intro(Context c) {
            super(c);
            text = c.getString(R.string.ai_question);
            setClickable(true);
            setElevation(Ui.dpf(40));
            setOutlineProvider(null);
            setOnClickListener(v -> finish());
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        private void remove() {
            if (getParent() instanceof ViewGroup) ((ViewGroup) getParent()).removeView(this);
        }

        private void finish() {
            if (done) return;
            done = true;
            animate().alpha(0f).setDuration(220).withEndAction(this::remove).start();
        }

        private static float seg(float t, float a, float b) {
            float k = Ui.clamp((t - a) / (b - a), 0f, 1f);
            return k * k * (3f - 2f * k);
        }

        @Override protected void onDraw(Canvas c) {
            float t = (SystemClock.uptimeMillis() - born) / 1000f;
            float w = getWidth(), h = getHeight();
            float out = seg(t, LENGTH - 0.45f, LENGTH);
            int sc = out > 0 ? c.saveLayerAlpha(0, 0, w, h, Math.round(255 * (1 - out))) : c.save();
            c.drawColor(0xFF000000);
            float rise = seg(t, 0f, 0.55f), settle = seg(t, 0.55f, 1.2f);
            aurora(c, 0, w, h, h * (0.46f * rise - 0.24f * settle), rise * (1f - 0.45f * settle), t * 2.2f, true);
            float streak = seg(t, 0.45f, 0.95f), open = seg(t, 0.90f, 1.40f);
            float pw = Math.min(w - Ui.dpf(48), Ui.dpf(420)) * streak, ph = Ui.lerp(Ui.dpf(2.5f), Ui.dpf(62), open);
            float cy = h * 0.46f;
            r.set(w / 2f - pw / 2f, cy - ph / 2f, w / 2f + pw / 2f, cy + ph / 2f);
            drawStreak(streak, c, cy, pw, ph, open);
            float type = seg(t, 1.25f, 1.80f);
            drawGreeting(open, t, cy, c, type, w);
            c.restoreToCount(sc);
            if (t >= LENGTH) {
                if (!done) {
                    done = true;
                    post(this::remove);
                }
            } else postInvalidateOnAnimation();
        }

        private void drawStreak(float streak, Canvas c, float cy, float pw, float ph, float open) {
            if (streak > 0.01f) {
                spot(c, S_BLUE, r.centerX(), cy, pw * 0.7f, ph * 0.9f + Ui.dpf(26), 0.42f * streak * (1f - 0.5f * open));
                if (open < 0.25f) {
                    p.setColor(0xFFFFFFFF);
                    p.setShader(new LinearGradient(r.left, 0, r.right + 1, 0,
                            new int[]{BLUE & 0x00FFFFFF, BLUE, CYAN, GREEN, YELLOW & 0x00FFFFFF}, null, Shader.TileMode.CLAMP));
                    c.drawRoundRect(r, ph / 2f, ph / 2f, p);
                    p.setShader(null);
                } else {
                    p.setColor(Ui.alpha(0xFF0C0E12, open));
                    c.drawRoundRect(r, ph / 2f, ph / 2f, p);
                }
            }
        }

        private void drawGreeting(float open, float t, float cy, Canvas c, float type, float w) {
            if (open > 0.6f) {
                tp.setTypeface(Ui.regular);
                tp.setTextSize(Ui.sp(16));
                tp.setColor(Ui.alpha(0xFFE6E8EC, seg(t, 1.2f, 1.45f)));
                float base = cy - (tp.ascent() + tp.descent()) / 2f;
                c.drawText("＋", r.left + Ui.dpf(22), base, tp);
                int n = Math.round(text.length() * type);
                float tx = r.left + Ui.dpf(52);
                c.save();
                c.clipRect(r);
                c.drawText(text, 0, n, tx, base, tp);
                if (type < 1f) {
                    p.setColor(CYAN);
                    float cx = tx + tp.measureText(text, 0, n) + Ui.dpf(2);
                    c.drawRect(cx, cy - Ui.dpf(10), cx + Ui.dpf(1.6f), cy + Ui.dpf(10), p);
                }
                c.restore();
                sparkle(c, w / 2f, r.top - Ui.dpf(46), Ui.dpf(18) * seg(t, 1.2f, 1.6f), t * 2.4f, 1f);
            }
        }
    }
}
