package com.oneuibook.prism;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.CornerPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.animation.LinearInterpolator;

/**
 * Google product gradients and the small motions that go with them. A product gradient stays one solid hue for
 * about half of its length and only then turns into its lighter neighbour (blue to lavender, red to pink, yellow to
 * pink, green to sky, indigo to sky). The motions: transport glyphs that morph and advance, and a ring that opens
 * away from a tapped control.
 */
final class GFx {
    private GFx() {}

    static final int BLUE = 0, RED = 1, YELLOW = 2, GREEN = 3, INDIGO = 4, HUES = 5;

    private static final int[][] PAIRS = {
            {0xFF3186FF, 0xFFA9A8FF},
            {0xFFFC413D, 0xFFFF63A1},
            {0xFFFFC700, 0xFFFFB6E8},
            {0xFF00AF57, 0xFF78C9FF},
            {0xFF7573FF, 0xFF78B8FF},
    };

    // ---------------------------------------------------------------- main colour

    /** The choices of the Android style's main colour. "google" keeps the product colours side by side. */
    static final String[] MAIN_KEYS = {"google", "blue", "indigo", "pink", "red", "orange", "yellow", "green", "teal", "dynamic"};
    private static final int[][] MAIN_PAIRS = {
            null, {0xFF3186FF, 0xFFA9A8FF}, {0xFF7573FF, 0xFFB9A6FF}, {0xFFF2478F, 0xFFFFA8D2}, {0xFFFC413D, 0xFFFF63A1},
            {0xFFFF7A14, 0xFFFFBE5C}, {0xFFFFC700, 0xFFFFB6E8}, {0xFF00AF57, 0xFF78C9FF}, {0xFF00A39B, 0xFF86E3C4}, null,
    };
    /** {base, tail} of the chosen main colour; null while the product colours are in use. */
    private static int[] main;

    /** The pair behind a key, or null for the multicolour default and for unknown keys. */
    static int[] pairFor(Context c, String key) {
        if ("dynamic".equals(key)) {
            try {
                return new int[]{c.getColor(android.R.color.system_accent1_500) | 0xFF000000,
                        c.getColor(android.R.color.system_accent3_300) | 0xFF000000};
            } catch (Throwable ignored) {
                return null;
            }
        }
        for (int i = 0; i < MAIN_KEYS.length; i++)
            if (MAIN_KEYS[i].equals(key)) return MAIN_PAIRS[i];
        return null;
    }

    static String mainColorPrefKey(String source) {
        if ("local".equals(source)) return "e_color_local";
        if ("ytm".equals(source)) return "e_color_ytm";
        if ("tidal".equals(source)) return "e_color_tidal";
        return "e_color_spotify";
    }

    static String mainColorKey(SharedPreferences p, String source) {
        if (p == null) return "google";
        String k = p.getString(mainColorPrefKey(source), null);
        if (k != null && !k.isEmpty()) return k;
        return p.getString("e_color", "google");
    }

    static void setMainColorForSource(Context c, String source, String key) {
        if (c == null || key == null) return;
        String src = (source == null || source.isEmpty()) ? MainActivity.source(c) : source;
        SharedPreferences p = MainActivity.prefs(c);
        SharedPreferences.Editor ed = p.edit().putString(mainColorPrefKey(src), key);
        if (src.equals(MainActivity.source(c))) ed.putString("e_color", key);
        ed.apply();
        Ui.syncAccent(c);
    }

    /** Applies the stored main colour for the active source. Only the Android style has one; the others keep the product colours. */
    static void apply(Context c) {
        String key = Ui.eStyle ? mainColorKey(MainActivity.prefs(c), MainActivity.source(c)) : "google";
        main = pairFor(c, key);
        for (int i = 0; i < HUES; i++) { UNIT_H[i] = null; UNIT_V[i] = null; RIM_G[i] = null; }
        AiStyle.retint();
    }

    static boolean oneColour() { return main != null; }

    static int hue(int i) { return ((i % HUES) + HUES) % HUES; }
    static int base(int h) { return main != null ? main[0] : PAIRS[hue(h)][0]; }
    static int tail(int h) { return main != null ? main[1] : PAIRS[hue(h)][1]; }

    /** Text and icon colour that stays readable on the hue: white, except on yellow and other very light colours. */
    static int ink(int h) {
        int b = base(h);
        return isLight(b) ? Ui.mix(b, 0xFF000000, 0.78f) : 0xFFFFFFFF;
    }

    static boolean isLight(int color) {
        return 0.299f * ((color >> 16) & 255) + 0.587f * ((color >> 8) & 255) + 0.114f * (color & 255) > 168f;
    }

    /** The main colour darkened until it reads as text on a white page. */
    static int deep() {
        int c = base(BLUE);
        for (int i = 0; i < 6 && 0.299f * ((c >> 16) & 255) + 0.587f * ((c >> 8) & 255) + 0.114f * (c & 255) > 96f; i++)
            c = Ui.mix(c, 0xFF000000, 0.16f);
        return c;
    }

    /** {base, base, tail}: use with {@link #stops(float)}. */
    static int[] colors(int h) { return new int[]{base(h), base(h), tail(h)}; }
    static float[] stops(float solid) { return new float[]{0f, solid, 1f}; }

    private static final LinearGradient[] UNIT_H = new LinearGradient[HUES];
    private static final LinearGradient[] UNIT_V = new LinearGradient[HUES];
    private static final LinearGradient[] RIM_G = new LinearGradient[HUES];
    private static final Matrix SHARED_M = new Matrix();
    private static final float[] STOPS_50 = {0f, 0.50f, 1f};
    private static final float[] STOPS_54 = {0f, 0.54f, 1f};
    private static final float[] STOPS_55 = {0f, 0.55f, 1f};
    private static final float[] STOPS_62 = {0f, 0.62f, 1f};
    private static final float[] RIM_WIDTHS = {11f, 6f, 2.2f};
    private static final float[] RIM_STRENGTH = {0.13f, 0.26f, 0.95f};

    /** Wide boxes run left to right, tall or square ones top to bottom, the way the brand art lays them out. */
    static Shader shader(int h, float l, float t, float r, float b) {
        boolean wide = (r - l) > (b - t) * 1.6f;
        return wide
                ? new LinearGradient(l, 0, Math.max(l + 1, r), 0, colors(h), stops(0.54f), Shader.TileMode.CLAMP)
                : new LinearGradient(0, t, 0, Math.max(t + 1, b), colors(h), stops(0.50f), Shader.TileMode.CLAMP);
    }

    /** Cached unit gradient + matrix for immediate draw-and-clear callers (avoids per-frame Shader allocation). */
    static Shader sharedShader(int h, float l, float t, float r, float b) {
        int slot = hue(h);
        boolean wide = (r - l) > (b - t) * 1.6f;
        LinearGradient g;
        if (wide) {
            g = UNIT_H[slot];
            if (g == null) {
                g = new LinearGradient(0f, 0f, 1f, 0f, colors(slot), STOPS_54, Shader.TileMode.CLAMP);
                UNIT_H[slot] = g;
            }
            SHARED_M.setScale(Math.max(1f, r - l), 1f);
            SHARED_M.postTranslate(l, 0f);
        } else {
            g = UNIT_V[slot];
            if (g == null) {
                g = new LinearGradient(0f, 0f, 0f, 1f, colors(slot), STOPS_50, Shader.TileMode.CLAMP);
                UNIT_V[slot] = g;
            }
            SHARED_M.setScale(1f, Math.max(1f, b - t));
            SHARED_M.postTranslate(0f, t);
        }
        g.setLocalMatrix(SHARED_M);
        return g;
    }

    // ---------------------------------------------------------------- transport glyphs

    private static final Paint glyph = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Path gp = new Path();
    private static final CornerPathEffect round = new CornerPathEffect(0.9f);

    private static void quad(float... v) {
        gp.moveTo(v[0], v[1]);
        for (int i = 2; i < v.length; i += 2) gp.lineTo(v[i], v[i + 1]);
        gp.close();
    }

    private static void prepare(int color) {
        glyph.setStyle(Paint.Style.FILL_AND_STROKE);
        glyph.setStrokeWidth(0.7f);
        glyph.setStrokeJoin(Paint.Join.ROUND);
        glyph.setPathEffect(round);
        glyph.setColor(color);
    }

    /** Play (k = 0) morphing into pause (k = 1): the triangle splits into the two bars. Drawn in a 24-unit box. */
    static void playPause(Canvas c, float cx, float cy, float size, float k, int color) {
        k = Ui.clamp(k, 0f, 1f);
        c.save();
        c.translate(cx - size / 2f, cy - size / 2f);
        c.scale(size / 24f, size / 24f);
        gp.reset();
        quad(l(7.4f, 6f, k), l(4.6f, 4.4f, k), l(13.9f, 9.5f, k), l(8.5f, 4.4f, k),
                l(13.9f, 9.5f, k), l(15.5f, 19.6f, k), l(7.4f, 6f, k), l(19.4f, 19.6f, k));
        quad(l(13.2f, 14.5f, k), l(8.15f, 4.4f, k), l(19.8f, 18f, k), l(12f, 4.4f, k),
                l(19.8f, 18f, k), l(12f, 19.6f, k), l(13.2f, 14.5f, k), l(15.85f, 19.6f, k));
        prepare(color);
        c.drawPath(gp, glyph);
        c.restore();
    }

    private static float l(float a, float b, float k) { return a + (b - a) * k; }

    /**
     * Skip glyph. While {@code phase} runs 0..1 the pair of triangles advances one place: the front one leaves,
     * a new one grows in behind, and the motion ends exactly where it began.
     */
    static void skip(Canvas c, float cx, float cy, float size, float phase, boolean back, int color) {
        float p = phase <= 0f || phase >= 1f ? 0f : phase;
        c.save();
        c.translate(cx - size / 2f, cy - size / 2f);
        c.scale(size / 24f, size / 24f);
        if (back) c.scale(-1, 1, 12, 12);
        prepare(color);
        int alpha = color >>> 24;
        for (int i = -1; i < 2; i++) {
            float k = i < 0 ? p : i == 0 ? 1f : 1f - p;
            if (k <= 0.02f) continue;
            float left = i < 0 ? 2.4f * p : i == 0 ? 2.4f + 9.6f * p : 12f + 8f * p;
            float h = 6.2f * (0.35f + 0.65f * k), w = 9.4f * (0.35f + 0.65f * k);
            gp.reset();
            quad(left, 12f - h, left + w, 12f, left, 12f + h);
            glyph.setAlpha(Math.round(alpha * k));
            c.drawPath(gp, glyph);
        }
        c.restore();
    }

    // ---------------------------------------------------------------- tap burst

    private static final Paint spark = new Paint(Paint.ANTI_ALIAS_FLAG);

    /**
     * A ring opening away from a control. In the Android style it is a single blue ring; the other styles also throw
     * a few dots of their own text colour outwards. {@code t} runs 0..1.
     */
    static void burst(Canvas c, float cx, float cy, float radius, float t, boolean android, int mono, float alpha) {
        if (t <= 0f || t >= 1f || alpha <= 0.01f) return;
        float out = 1f - (1f - t) * (1f - t) * (1f - t);
        float fade = (1f - t) * alpha;
        spark.setShader(null);
        spark.setStyle(Paint.Style.STROKE);
        spark.setStrokeWidth(Math.max(1f, radius * 0.22f * (1f - out)));
        spark.setColor(Ui.alpha(android ? base(BLUE) : mono, 0.75f * fade));
        c.drawCircle(cx, cy, radius * (0.72f + 0.62f * out), spark);
        if (android) return;
        spark.setStyle(Paint.Style.FILL);
        for (int i = 0; i < 10; i++) {
            double a = Math.PI * 2 * i / 10 + 0.35 + out * 0.9;
            float far = radius * (0.95f + (i % 2 == 0 ? 0.62f : 0.40f) * out);
            spark.setColor(Ui.alpha(mono, Math.min(1f, fade * 1.5f)));
            c.drawCircle(cx + (float) Math.cos(a) * far, cy + (float) Math.sin(a) * far,
                    radius * (i % 2 == 0 ? 0.15f : 0.10f) * (1f - 0.6f * t), spark);
        }
    }

    /** State of one transport button: how far it is pressed, its burst and its skip advance. */
    static final class Tap {
        final Ui.Spring press;
        float burst = 1f, skip = 0f;
        private ValueAnimator run;
        private final Runnable redraw;

        Tap(Runnable redraw) {
            this.redraw = redraw;
            press = new Ui.Spring(640f, 0.55f, 0.002f);
            press.onUpdate = redraw;
        }

        void down() { if (ValueAnimator.areAnimatorsEnabled()) press.to(1f); }

        void release() { press.to(0f); }

        /** The tap went through: throw the burst and advance the glyph. */
        void fire() {
            if (!ValueAnimator.areAnimatorsEnabled()) return;
            if (run != null) run.cancel();
            run = ValueAnimator.ofFloat(0f, 1f);
            run.setDuration(560);
            run.setInterpolator(new LinearInterpolator());
            run.addUpdateListener(a -> {
                float v = (float) a.getAnimatedValue();
                burst = v;
                float s = Ui.clamp(v / 0.72f, 0f, 1f);
                skip = s * s * (3f - 2f * s);
                redraw.run();
            });
            run.start();
        }

        /** Icon scale under the finger: squashes in, springs a little past full size on release. */
        float scale() { return 1f - 0.22f * Ui.clamp(press.value, -0.6f, 1f); }
    }

    /** Soft pressed disc behind a transport glyph. */
    static void halo(Canvas c, float cx, float cy, float radius, float press, int color, float alpha) {
        float k = Ui.clamp(press, 0f, 1f);
        if (k <= 0.01f || alpha <= 0.01f) return;
        spark.setShader(null);
        spark.setStyle(Paint.Style.FILL);
        spark.setColor(Ui.alpha(color, 0.16f * k * alpha));
        c.drawCircle(cx, cy, radius * (0.70f + 0.30f * k), spark);
    }

    // ---------------------------------------------------------------- inner rim light

    private static final Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Path rimClip = new Path();
    private static final RectF rimBox = new RectF();

    /**
     * Light caught along the inside of the lower edge, as on the film's dark buttons and cards: nothing at the top,
     * a bright hairline and a soft bloom at the bottom.
     */
    static void rimLight(Canvas c, RectF r, float radius, int h, float alpha) {
        if (alpha <= 0.01f || r.isEmpty()) return;
        c.save();
        rimClip.reset();
        rimClip.addRoundRect(r, radius, radius, Path.Direction.CW);
        c.clipPath(rimClip);
        float from = r.bottom - Math.min(r.height() * 0.78f, Ui.dpf(84));
        int slot = hue(h);
        LinearGradient g = RIM_G[slot];
        if (g == null) {
            int b = base(slot);
            g = new LinearGradient(0f, 0f, 0f, 1f, new int[]{b & 0x00FFFFFF, b, tail(slot)}, STOPS_62, Shader.TileMode.CLAMP);
            RIM_G[slot] = g;
        }
        SHARED_M.setScale(1f, Math.max(1f, r.bottom - from));
        SHARED_M.postTranslate(0f, from);
        g.setLocalMatrix(SHARED_M);
        rim.setShader(g);
        rim.setStyle(Paint.Style.STROKE);
        for (int i = 0; i < RIM_WIDTHS.length; i++) {
            rim.setStrokeWidth(Ui.dpf(RIM_WIDTHS[i]));
            rim.setAlpha(Math.round(255 * Ui.clamp(RIM_STRENGTH[i] * alpha, 0f, 1f)));
            rimBox.set(r);
            c.drawRoundRect(rimBox, radius, radius, rim);
        }
        rim.setShader(null);
        rim.setAlpha(255);
        c.restore();
    }

    // ---------------------------------------------------------------- 9-13s AI bloom & comet aura

    private static final Paint bloom = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Path bloomClip = new Path();
    private static final RectF bloomArc = new RectF();

    /**
     * Luminous bottom-right radial bloom seen on active AI buttons in the 10.5-11.5s segment of the film:
     * a soft outer glow beneath the shape plus an inner cyan-white light pooling at the bottom-right rim.
     */
    static void aiBloom(Canvas c, RectF r, float radius, int h, float alpha) {
        if (alpha <= 0.01f || r.isEmpty()) return;
        int b = base(h), t = tail(h);
        int hot = Ui.mix(t, 0xFFE6F7FF, 0.72f);
        float cx = r.left + r.width() * 0.56f;
        float cy = r.bottom - r.height() * 0.06f;
        float rad = Math.max(r.width(), r.height()) * 0.78f;

        // Soft outer halo below/right of the surface
        bloom.setStyle(Paint.Style.FILL);
        bloom.setShader(new RadialGradient(cx, r.bottom, rad * 0.92f,
                new int[]{Ui.alpha(hot, 0.42f * alpha), Ui.alpha(b, 0.20f * alpha), b & 0x00FFFFFF},
                new float[]{0f, 0.48f, 1f}, Shader.TileMode.CLAMP));
        c.drawRoundRect(r.left - Ui.dpf(6), r.top - Ui.dpf(2), r.right + Ui.dpf(6), r.bottom + Ui.dpf(10),
                radius + Ui.dpf(6), radius + Ui.dpf(6), bloom);

        // Inner radial pool at bottom-right
        c.save();
        bloomClip.reset();
        bloomClip.addRoundRect(r, radius, radius, Path.Direction.CW);
        c.clipPath(bloomClip);
        bloom.setShader(new RadialGradient(cx, cy, rad,
                new int[]{Ui.alpha(hot, 0.85f * alpha), Ui.alpha(t, 0.45f * alpha), b & 0x00FFFFFF},
                new float[]{0f, 0.42f, 1f}, Shader.TileMode.CLAMP));
        c.drawRect(r, bloom);
        bloom.setShader(null);
        c.restore();
    }

    /**
     * "Generate -> Generating" 3-phase animation from 12.0-13.5s of the film:
     * 1) radial cyan-blue flood from the left,
     * 2) full gradient illumination + top-right border aura,
     * 3) focused glowing comet arc sweeping clockwise along the perimeter.
     */
    static void cometAura(Canvas c, RectF r, float radius, int h, float phase) {
        if (phase <= 0f || phase >= 1f || r.isEmpty()) return;
        int b = base(h), t = tail(h);
        int bright = Ui.mix(t, 0xFFEAF7FF, 0.65f);

        // Phase 1 & 2: interior radial flood (peaks around 0.42)
        float floodAlpha = phase < 0.42f ? (phase / 0.42f) : Math.max(0f, 1f - (phase - 0.42f) / 0.36f);
        drawFlood(floodAlpha, c, r, radius, phase, bright, b);

        // Phase 2 & 3: sweeping perimeter comet-arc aura (0.18 -> 1.0)
        drawCometArc(phase, r, bright, b, c, radius);
    }

    private static void drawFlood(float floodAlpha, Canvas c, RectF r, float radius, float phase, int bright, int b) {
        if (floodAlpha > 0.01f) {
            c.save();
            bloomClip.reset();
            bloomClip.addRoundRect(r, radius, radius, Path.Direction.CW);
            c.clipPath(bloomClip);
            float fx = r.left + r.width() * Ui.clamp(phase * 1.45f, 0f, 1.1f);
            float fr = Math.max(r.width() * 0.72f, r.height() * 1.6f);
            bloom.setStyle(Paint.Style.FILL);
            bloom.setShader(new RadialGradient(fx, r.centerY(), fr,
                    new int[]{Ui.alpha(bright, 0.62f * floodAlpha), Ui.alpha(b, 0.42f * floodAlpha), b & 0x00FFFFFF},
                    new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP));
            c.drawRect(r, bloom);
            bloom.setShader(null);
            c.restore();
        }
    }

    private static void drawCometArc(float phase, RectF r, int bright, int b, Canvas c, float radius) {
        if (phase > 0.14f) {
            float k = Ui.clamp((phase - 0.14f) / 0.86f, 0f, 1f);
            float fade = k < 0.25f ? (k / 0.25f) : (1f - (k - 0.25f) / 0.75f);
            if (fade > 0.01f) {
                float angleDeg = -135f + k * 250f;
                float cx = r.centerX(), cy = r.centerY();
                float rad = Math.max(r.width(), r.height()) * 0.68f;
                float hx = cx + (float) Math.cos(Math.toRadians(angleDeg)) * (r.width() * 0.42f);
                float hy = cy + (float) Math.sin(Math.toRadians(angleDeg)) * (r.height() * 0.45f);
                bloom.setStyle(Paint.Style.STROKE);
                bloom.setShader(new RadialGradient(hx, hy, rad,
                        new int[]{Ui.alpha(0xFFFFFFFF, 0.92f * fade), Ui.alpha(bright, 0.78f * fade),
                                Ui.alpha(b, 0.35f * fade), b & 0x00FFFFFF},
                        new float[]{0f, 0.28f, 0.62f, 1f}, Shader.TileMode.CLAMP));
                float[] widths = {9f, 4.5f, 1.8f};
                float[] strengths = {0.22f, 0.48f, 0.95f};
                for (int i = 0; i < widths.length; i++) {
                    bloom.setStrokeWidth(Ui.dpf(widths[i]));
                    bloom.setAlpha(Math.round(255 * Ui.clamp(strengths[i] * fade, 0f, 1f)));
                    bloomArc.set(r);
                    c.drawRoundRect(bloomArc, radius, radius, bloom);
                }
                bloom.setShader(null);
                bloom.setAlpha(255);
            }
        }
    }
}
