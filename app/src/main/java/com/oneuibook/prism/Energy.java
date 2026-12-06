package com.oneuibook.prism;

import android.animation.ValueAnimator;
import android.graphics.BlurMaskFilter;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.os.SystemClock;
import android.view.Choreographer;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

/**
 * E style (Google AI-era "energy" visual language): hand-picked hue-shifted brand pairs, luminous
 * auras that bloom around floating surfaces, a glowing edge line for dark surfaces, an ambient wash
 * rising behind the bottom bar, and the four voice-style states (idle pulse, gather, shift, recede).
 * Shaders are created once and only their local matrix changes per frame (no per-frame allocation).
 */
final class Energy {
    private Energy() {}

    // Google AI-era palette, sampled from the brand reference: base -> high-luminance hue-shifted partner
    static final int BLUE = 0xFF3186FF, BLUE_HI = 0xFF9CA3FE;
    static final int RED = 0xFFFB413E, RED_HI = 0xFFFE61A0;
    static final int YELLOW = 0xFFFDC701, YELLOW_HI = 0xFFFFB4E7;
    static final int GREEN = 0xFF00AD55, GREEN_HI = 0xFF70C6F2;

    /** Test seam: fixed clock in seconds (negative = live clock). */
    static float testClock = -1f;
    private static final long T0 = SystemClock.uptimeMillis();

    static float clock() {
        if (testClock >= 0f) return testClock;
        return (SystemClock.uptimeMillis() - T0) / 1000f;
    }

    /**
     * Hand-picked style hue shift: as a colour gains luminance it rotates into its neighbouring hue
     * (reds curve into pinks, blues bend toward lavender/cyan). Brand colours use the sampled pairs.
     */
    static int hueShift(int c) {
        int rgb = c | 0xFF000000;
        if (near(rgb, BLUE)) return BLUE_HI;
        if (near(rgb, RED)) return RED_HI;
        if (near(rgb, YELLOW)) return YELLOW_HI;
        if (near(rgb, GREEN)) return GREEN_HI;
        float[] hsv = new float[3];
        Color.colorToHSV(rgb, hsv);
        float h = hsv[0];
        // warm hues fall toward pink, cool hues climb toward lavender, greens jump to cyan
        if (h < 60f || h >= 300f) h -= 26f;
        else if (h < 170f) h += 55f;
        else h += 22f;
        if (h < 0f) h += 360f;
        if (h >= 360f) h -= 360f;
        hsv[0] = h;
        hsv[1] = Math.max(0.28f, hsv[1] * 0.62f);
        hsv[2] = Math.min(1f, Math.max(hsv[2], 0.92f));
        return Color.HSVToColor(hsv);
    }

    private static boolean near(int a, int b) {
        int dr = Math.abs(((a >> 16) & 255) - ((b >> 16) & 255));
        int dg = Math.abs(((a >> 8) & 255) - ((b >> 8) & 255));
        int db = Math.abs((a & 255) - (b & 255));
        return dr + dg + db < 48;
    }

    /** Third colour where two swatches meet (1 + 1 = 3): additive, then pulled toward luminance. */
    static int meet(int a, int b) {
        int r = Math.min(255, (((a >> 16) & 255) + ((b >> 16) & 255)) * 2 / 3 + 30);
        int g = Math.min(255, (((a >> 8) & 255) + ((b >> 8) & 255)) * 2 / 3 + 30);
        int bl = Math.min(255, ((a & 255) + (b & 255)) * 2 / 3 + 30);
        return 0xFF000000 | (r << 16) | (g << 8) | bl;
    }

    /** Three energy colours for an accent: accent, its hue-shifted partner and the neighbouring brand hue. */
    static int[] colors(int accent) {
        if (Ui.eStyle && GFx.oneColour())
            return new int[]{GFx.base(GFx.BLUE), GFx.tail(GFx.BLUE), Ui.mix(GFx.base(GFx.BLUE), 0xFFFFFFFF, 0.3f)};
        int a = accent | 0xFF000000;
        int hi = hueShift(a);
        float[] hsv = new float[3];
        Color.colorToHSV(a, hsv);
        float h = hsv[0];
        int neighbour = (h >= 180f && h < 280f) ? GREEN_HI : (h < 60f || h >= 300f) ? BLUE_HI : BLUE;
        return new int[]{a, hi, neighbour};
    }

    // ---- shared shaders (unit radius at the origin, positioned by a local matrix) ----
    private static final Paint blobPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint washPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Matrix m = new Matrix();
    private static final RectF tmp = new RectF();
    private static final int[] cacheCol = new int[3];
    private static final RadialGradient[] blobs = new RadialGradient[3];
    private static SweepGradient sweep;
    private static int sweepA, sweepB, sweepC;
    private static LinearGradient wash;
    private static int washCol, washH;
    private static BlurMaskFilter glowBlur;
    private static float glowBlurR;

    static {
        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setStrokeCap(Paint.Cap.ROUND);
        blobPaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.SCREEN));
    }

    private static RadialGradient blob(int i, int col) {
        if (blobs[i] == null || cacheCol[i] != col) {
            cacheCol[i] = col;
            blobs[i] = new RadialGradient(0f, 0f, 1f,
                    new int[]{col, Ui.alpha(col, 0.55f), Ui.alpha(col, 0.16f), col & 0x00FFFFFF},
                    new float[]{0f, 0.38f, 0.72f, 1f}, Shader.TileMode.CLAMP);
        }
        return blobs[i];
    }

    /**
     * Aura that blooms around a floating surface. Drawn before the surface, so the frosted surface
     * hides the middle and only the luminous halo shows at its edges (and below it).
     */
    static void drawAura(Canvas c, RectF r, float intensity, float t, int accent) {
        if (intensity <= 0.01f || r.isEmpty()) return;
        int[] cols = colors(accent);
        float base = Ui.dark ? 0.62f : 0.46f;
        float a = Ui.clamp(intensity, 0f, 1.5f) * base;
        float w = r.width(), h = r.height();
        float rad = Math.max(h * 1.25f, Math.min(w * 0.42f, h * 3.2f)) * (0.86f + 0.14f * Math.min(1.4f, intensity));
        for (int i = 0; i < 3; i++) {
            float ph = t * (0.32f + 0.07f * i) + i * 2.1f;
            float fx = i == 0 ? 0.22f : (i == 1 ? 0.78f : 0.5f);
            float cx = r.left + w * (fx + 0.10f * (float) Math.sin(ph));
            float cy = r.centerY() + h * (0.42f + 0.16f * (float) Math.cos(ph * 1.3f));
            float rr = rad * (i == 2 ? 0.86f : 1f) * (0.92f + 0.08f * (float) Math.sin(ph * 0.7f + 1f));
            RadialGradient g = blob(i, cols[i]);
            m.setScale(rr, rr * 0.62f);
            m.postTranslate(cx, cy);
            g.setLocalMatrix(m);
            blobPaint.setShader(g);
            blobPaint.setAlpha(Math.round(255 * Ui.clamp(a * (i == 2 ? 0.8f : 1f), 0f, 1f)));
            c.drawCircle(cx, cy, rr, blobPaint);
        }
        blobPaint.setShader(null);
        blobPaint.setAlpha(255);
    }

    /** Luminous edge line ("Ask anything" pill): wide soft stroke + thin bright stroke, colours flowing round. */
    static void drawEdgeGlow(Canvas c, RectF r, float radius, float intensity, float t, int accent) {
        if (intensity <= 0.01f || r.isEmpty()) return;
        if (r.height() < Ui.dpf(96)) {
            return;   // pills and search bars carry no rainbow outline
        }
        int[] cols = colors(accent);
        if (sweep == null || sweepA != cols[0] || sweepB != cols[1] || sweepC != cols[2]) {
            sweepA = cols[0]; sweepB = cols[1]; sweepC = cols[2];
            int clear = cols[0] & 0x00FFFFFF;
            sweep = new SweepGradient(0f, 0f,
                    new int[]{clear, cols[0], cols[1], clear, clear, cols[2], cols[0], clear},
                    new float[]{0f, 0.10f, 0.22f, 0.36f, 0.58f, 0.70f, 0.84f, 1f});
        }
        m.setRotate((t * 38f) % 360f);
        m.postScale(1f, Math.max(0.2f, r.height() / Math.max(1f, r.width())));
        m.postTranslate(r.centerX(), r.centerY());
        sweep.setLocalMatrix(m);
        linePaint.setShader(sweep);
        float k = Ui.clamp(intensity, 0f, 1.4f);
        float wide = Ui.dpf(5f);
        if (glowBlur == null || glowBlurR != wide) {
            glowBlurR = wide;
            glowBlur = new BlurMaskFilter(wide, BlurMaskFilter.Blur.NORMAL);
        }
        // soft outer bloom (BlurMaskFilter is ignored on some hardware layers: the alpha keeps it subtle there)
        linePaint.setMaskFilter(glowBlur);
        linePaint.setStrokeWidth(wide);
        linePaint.setAlpha(Math.round(255 * Ui.clamp(0.55f * k, 0f, 1f)));
        c.drawRoundRect(r, radius, radius, linePaint);
        linePaint.setMaskFilter(null);
        linePaint.setStrokeWidth(Math.max(1.2f, Ui.dpf(1.3f)));
        linePaint.setAlpha(Math.round(255 * Ui.clamp(0.95f * k, 0f, 1f)));
        c.drawRoundRect(r, radius, radius, linePaint);
        linePaint.setShader(null);
        linePaint.setAlpha(255);
    }

    /**
     * Ambient wash rising from the bottom of the screen behind the floating bar (Gemini input):
     * a soft vertical fade plus two drifting colour blooms.
     */
    static void drawAmbient(Canvas c, int w, float top, float bottom, float intensity, float t, int accent) {
        if (intensity <= 0.01f || bottom <= top) return;
        // the full-spectrum aurora of the film (calm blue wash on the light stage)
        AiStyle.aurora(c, 0, w, bottom, (bottom - top) * 1.08f, Math.min(1.2f, intensity), t, Ui.dark);
    }

    /** Accent-tinted wash (previous ambient), kept for surfaces that should follow the user's accent. */
    static void drawAccentWash(Canvas c, int w, float top, float bottom, float intensity, float t, int accent) {
        if (intensity <= 0.01f || bottom <= top) return;
        int[] cols = colors(accent);
        float h = bottom - top;
        int tint = Ui.alpha(cols[1], Ui.dark ? 0.20f : 0.30f);
        if (wash == null || washCol != tint || washH != Math.round(h)) {
            washCol = tint;
            washH = Math.round(h);
            wash = new LinearGradient(0f, 0f, 0f, h, tint & 0x00FFFFFF, tint, Shader.TileMode.CLAMP);
        }
        m.setTranslate(0f, top);
        wash.setLocalMatrix(m);
        washPaint.setShader(wash);
        washPaint.setAlpha(Math.round(255 * Ui.clamp(intensity, 0f, 1f)));
        c.drawRect(0, top, w, bottom, washPaint);
        washPaint.setShader(null);
        washPaint.setAlpha(255);
        tmp.set(0, bottom - h * 0.55f, w, bottom + h * 0.15f);
        drawAura(c, tmp, intensity * 0.55f, t * 0.6f, accent);
    }

    /**
     * Voice-style energy state: idle pulse, gather on touch, shift while working, recede when done.
     * {@link #value(float)} returns the current intensity multiplier.
     */
    static final class Pulse {
        final Ui.Spring presence = new Ui.Spring(260f, 0.86f, 0.002f);
        boolean idle = true;

        Pulse(Runnable onUpdate) {
            presence.onUpdate = onUpdate;
            presence.snap(1f);
        }

        void gather() { presence.to(1.35f); }
        void settle() { presence.to(1f); }
        void recede() { presence.to(0f); }
        void show() { presence.to(1f); }

        float value(float t) {
            float breathe = idle ? 0.91f + 0.09f * (float) Math.sin(t * (2f * Math.PI / 3.2f)) : 1f;
            return presence.value * breathe;
        }
    }

    /** A surface that can tell it is covered or hidden, so animating it would only burn power. */
    interface Quiet { boolean quiet(); }

    /**
     * ~28fps redraw driver for the few visible energy surfaces. It asks for one frame at a time (not every vsync) and
     * stops as soon as nothing on screen needs it: window hidden, surface covered, or music paused.
     */
    static final class Driver implements Choreographer.FrameCallback {
        static final Driver I = new Driver();
        private final List<View> views = new ArrayList<>();
        private boolean posted;
        /** The glow moves only while music plays, plus a short flourish after a view appears or something changes. */
        private long awakeUntil;

        void add(View v) {
            if (v == null) return;
            if (!views.contains(v)) views.add(v);
            awakeUntil = SystemClock.uptimeMillis() + 3200;
            post();
        }

        void remove(View v) { views.remove(v); }

        private static boolean wants(View v) {
            return v.getVisibility() == View.VISIBLE && v.getWindowVisibility() == View.VISIBLE
                    && !(v instanceof Quiet && ((Quiet) v).quiet());
        }

        private void post() {
            if (posted || views.isEmpty() || !Ui.eStyle) return;
            // never idle-spin: screen tests would wait forever, and a resting phone should not redraw
            if (!ValueAnimator.areAnimatorsEnabled() || "robolectric".equals(android.os.Build.FINGERPRINT)) return;
            if (!Player.playing && SystemClock.uptimeMillis() > awakeUntil) return;
            boolean any = false;
            for (int i = 0; i < views.size(); i++) any |= wants(views.get(i));
            if (!any) return;   // the view calls add() again when it comes back
            posted = true;
            Choreographer.getInstance().postFrameCallbackDelayed(this, 30);
        }

        @Override public void doFrame(long now) {
            posted = false;
            if (!Ui.eStyle) return;
            for (int i = views.size() - 1; i >= 0; i--) {
                View v = views.get(i);
                if (!v.isAttachedToWindow()) { views.remove(i); continue; }
                if (wants(v)) v.invalidate();
            }
            post();
        }
    }
}
