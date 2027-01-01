package com.oneuibook.prism;

import android.animation.TimeInterpolator;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.animation.PathInterpolator;

/**
 * The G style's tokens: colours, curves and sizes, and the colours it takes from a cover. The look, its numbers and the
 * colour arithmetic are adapted from OneMusic (GPL-3.0, (c) 2026 fahadalijaved) - see NOTICE.md.
 */
final class One {
    private One() {}

    // ---- curves ----
    static final TimeInterpolator EVEN = new PathInterpolator(0.33f, 0f, 0.67f, 1f);
    static final TimeInterpolator SOFT = new PathInterpolator(0.33f, 0f, 0.4f, 1f);
    static final TimeInterpolator LONG = new PathInterpolator(0.33f, 0f, 0.1f, 1f);
    static final TimeInterpolator HELD = new PathInterpolator(0.4f, 0f, 0.2f, 1f);
    static final TimeInterpolator QUICK = new PathInterpolator(0.22f, 0.25f, 0f, 1f);
    /** A tab far away, and a page's own slide. */
    static final TimeInterpolator CROSS = new PathInterpolator(0.33f, 0f, 0.2f, 1f);
    /** What lies under an opened page, as the page comes. */
    static final TimeInterpolator COMING = new PathInterpolator(0.22f, 0.5f, 0f, 1f);
    static final TimeInterpolator TINT = new PathInterpolator(0.33f, 0f, 0.3f, 1f);

    // ---- colours (light / dark) ----
    static int page() { return Ui.dark ? 0xFF010102 : 0xFFFCFCFF; }
    static int text() { return Ui.dark ? 0xFFFAFAFF : 0xFF010102; }
    static int second() { return Ui.dark ? 0xFF99999E : 0xFF848487; }
    static int selected() { return Ui.dark ? 0xFF2D2D30 : 0xFFE4E4E7; }
    static int circle() { return Ui.dark ? 0xFF2D2D30 : 0xFFE9E9EC; }
    static int press() { return Ui.dark ? 0x33FFFFFF : 0x1A000000; }
    static int coverEmpty() { return 0x4FACACAC; }
    static int coverOutline() { return Ui.dark ? 0x26FCFCFF : 0x1A17171A; }
    static int chipOutline() { return Ui.dark ? 0xFF4D4D52 : 0xFFCCCCCE; }

    // ---- sizes, dp ----
    /** Under the status bar: the name's row with the air over it, then the tab row; the two floating bars are this high. */
    static final float TITLE_ROW = 64, TITLE_TOP = 8, TAB_ROW = 56, BAR = 48;
    static final float SIDE = 12, TITLE_START = 24, ACTION = 42, BAR_GAP = 10, BAR_INNER = 4;
    static final float COVER_RADIUS = 12, ROW_COVER_RADIUS = 8;
    /** Where the floating bars stand under the status bar. */
    static final float BAR_DOWN = TITLE_TOP + (TITLE_ROW - TITLE_TOP - BAR) / 2f;

    /** What a tab's page leaves free at its top. */
    static float rootRoom() { return TITLE_ROW + TAB_ROW; }

    /** How far a page scrolls while the header over it closes. */
    static float closing() { return Ui.dpf(TITLE_ROW + (TAB_ROW - BAR) / 2f - BAR_DOWN); }

    // ---- what the closing header shows at 0..1 of its way ----
    static float nameSeen(float part) { return Ui.clamp(1f - part * 1.8f, 0f, 1f); }
    static float glassSeen(float part) { return Ui.clamp((part - 0.5f) / 0.5f, 0f, 1f); }
    static float drawnIn(float part) { return Ui.clamp(part / 0.5f, 0f, 1f); }

    // ---- drawing ----
    private static final Paint EDGE = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final RectF EDGE_AT = new RectF();
    private static final android.graphics.Matrix EDGE_M = new android.graphics.Matrix();
    private static LinearGradient edgeLight, edgeDark;

    /** The light along a floating bar's edge: bright at the top, gone three quarters of the way down. */
    static void edge(Canvas c, RectF r, float radius, float alpha) {
        if (alpha <= 0.01f || r.isEmpty()) return;
        LinearGradient g = Ui.dark ? edgeDark : edgeLight;
        if (g == null) {
            g = new LinearGradient(0, 0, 0, 1, new int[]{Ui.dark ? 0x1AFFFFFF : 0xB3FFFFFF, 0x00FFFFFF}, new float[]{0f, 0.75f}, Shader.TileMode.CLAMP);
            if (Ui.dark) edgeDark = g; else edgeLight = g;
        }
        float w = Ui.dpf(1);
        EDGE_AT.set(r);
        EDGE_AT.inset(w / 2f, w / 2f);
        EDGE_M.setScale(1f, EDGE_AT.height());
        EDGE_M.postTranslate(0, EDGE_AT.top);
        g.setLocalMatrix(EDGE_M);
        EDGE.setStyle(Paint.Style.STROKE);
        EDGE.setStrokeWidth(w);
        EDGE.setShader(g);
        EDGE.setAlpha(Math.round(255 * alpha));
        float rr = Math.min(radius - w / 2f, Math.min(EDGE_AT.width(), EDGE_AT.height()) / 2f);
        c.drawRoundRect(EDGE_AT, rr, rr, EDGE);
    }

    /** The note on a cover that has no picture. */
    static void emptyCover(Canvas c, RectF r, float radius, float alpha, Paint p) {
        p.setColor(Ui.alpha(coverEmpty(), alpha));
        c.drawRoundRect(r, radius, radius, p);
        Icons.draw(c, Icons.NOTE, r.centerX(), r.centerY(), r.height() * 0.5f, Ui.alpha(0xFFFAFAFA, alpha));
    }

    // ---- a cover's colours ----
    static final double TEXT_CONTRAST = 4.5, CONTROL_CONTRAST = 3.0;

    /** A small copy's pixels: plenty to tell a cover's colours from. */
    static int[] pixels(Bitmap b, int side) {
        Bitmap soft = b;
        if (b.getConfig() == Bitmap.Config.HARDWARE) soft = b.copy(Bitmap.Config.ARGB_8888, false);
        if (soft == null) return new int[0];
        Bitmap s = Bitmap.createScaledBitmap(soft, side, side, true);
        int[] px = new int[side * side];
        s.getPixels(px, 0, side, 0, 0, side, side);
        if (s != b && s != soft) s.recycle();
        if (soft != b) soft.recycle();
        return px;
    }

    /** The cover's colour: its colourful pixels count most, so a grey border does not wash a red cover out. 0 = nothing to read. */
    static int seed(int[] pixels) {
        double r = 0, g = 0, b = 0, weight = 0, pr = 0, pg = 0, pb = 0;
        int count = 0;
        for (int p : pixels) {
            if ((p >>> 24) < 0x80) continue;
            int cr = (p >> 16) & 255, cg = (p >> 8) & 255, cb = p & 255;
            count++;
            pr += cr; pg += cg; pb += cb;
            double chroma = (Math.max(cr, Math.max(cg, cb)) - Math.min(cr, Math.min(cg, cb))) / 255.0;
            double w = chroma * chroma;
            r += cr * w; g += cg * w; b += cb * w;
            weight += w;
        }
        if (count == 0) return 0;
        return weight / count < 0.01 ? rgb(pr / count, pg / count, pb / count) : rgb(r / weight, g / weight, b / weight);
    }

    /** The cover's most colourful tone, or 0 when it has none worth the name. */
    static int vibrant(int[] pixels) {
        double x = 0, y = 0, sat = 0, weight = 0;
        for (int p : pixels) {
            if ((p >>> 24) < 0x80) continue;
            float[] h = hsl(p);
            if (h[1] < 0.35f || h[2] < 0.2f || h[2] > 0.85f) continue;
            double w = h[1] * (1f - Math.abs(2f * h[2] - 1f));
            double rad = Math.toRadians(h[0]);
            x += Math.cos(rad) * w;
            y += Math.sin(rad) * w;
            sat += h[1] * w;
            weight += w;
        }
        if (pixels.length == 0 || weight / pixels.length < 0.05) return 0;
        double hue = Math.toDegrees(Math.atan2(y, x));
        return fromHsl((float) (hue < 0 ? hue + 360 : hue), Ui.clamp((float) (sat / weight), 0.35f, 1f), 0.5f);
    }

    static int tone(int color, float lightness) {
        float[] h = hsl(color);
        return fromHsl(h[0], h[1], lightness);
    }

    /** {@code color} moved towards black or white until it can be told from {@code surface}. */
    static int readable(int color, int surface, double least) {
        if (contrast(color, surface) >= least) return color;
        int toward = luminance(surface) > 0.5 ? 0xFF000000 : 0xFFFFFFFF;
        int c = color;
        for (int step = 1; step <= 20; step++) {
            c = Ui.mix(color, toward, step / 20f);
            if (contrast(c, surface) >= least) return c;
        }
        return c;
    }

    static double contrast(int a, int b) {
        double la = luminance(a), lb = luminance(b);
        return (Math.max(la, lb) + 0.05) / (Math.min(la, lb) + 0.05);
    }

    static double luminance(int color) {
        return 0.2126 * channel((color >> 16) & 255) + 0.7152 * channel((color >> 8) & 255) + 0.0722 * channel(color & 255);
    }

    private static double channel(int c) {
        double s = c / 255.0;
        return s <= 0.03928 ? s / 12.92 : Math.pow((s + 0.055) / 1.055, 2.4);
    }

    /** Hue 0..360, saturation and lightness 0..1. */
    static float[] hsl(int color) {
        float r = ((color >> 16) & 255) / 255f, g = ((color >> 8) & 255) / 255f, b = (color & 255) / 255f;
        float mx = Math.max(r, Math.max(g, b)), mn = Math.min(r, Math.min(g, b)), l = (mx + mn) / 2f, d = mx - mn;
        if (d == 0f) return new float[]{0f, 0f, l};
        float s = d / (1f - Math.abs(2f * l - 1f));
        float h = mx == r ? 60f * (((g - b) / d) % 6f) : mx == g ? 60f * ((b - r) / d + 2f) : 60f * ((r - g) / d + 4f);
        return new float[]{h < 0 ? h + 360f : h, Ui.clamp(s, 0f, 1f), l};
    }

    static int fromHsl(float h, float s, float l) {
        float c = (1f - Math.abs(2f * l - 1f)) * s, x = c * (1f - Math.abs((h / 60f) % 2f - 1f)), m = l - c / 2f;
        float r, g, b;
        switch (Math.max(0, Math.min(5, (int) (h / 60f)))) {
            case 0: r = c; g = x; b = 0; break;
            case 1: r = x; g = c; b = 0; break;
            case 2: r = 0; g = c; b = x; break;
            case 3: r = 0; g = x; b = c; break;
            case 4: r = x; g = 0; b = c; break;
            default: r = c; g = 0; b = x;
        }
        return rgb((r + m) * 255, (g + m) * 255, (b + m) * 255);
    }

    private static int rgb(double r, double g, double b) {
        return 0xFF000000 | (part(r) << 16) | (part(g) << 8) | part(b);
    }
    private static int part(double v) { return (int) Math.max(0, Math.min(255, v)); }

    /** The mini player's colours on one song. */
    static final class Palette {
        int seed, vibrant, fill, text, accent;
    }

    static Palette palette(Bitmap cover) {
        if (cover == null) return null;
        int[] px = pixels(cover, 24);
        int seed = seed(px);
        if (seed == 0) return null;
        Palette p = new Palette();
        p.seed = seed;
        p.vibrant = vibrant(px);
        float[] h = hsl(seed);
        float s = h[1] < 0.06f ? h[1] : Ui.clamp(h[1], 0.22f, Ui.dark ? 0.6f : 0.55f);
        p.fill = fromHsl(h[0], s, Ui.dark ? 0.19f : 0.9f);
        p.text = readable(text(), p.fill, TEXT_CONTRAST);
        p.accent = readable(tone(p.vibrant != 0 ? p.vibrant : seed, Ui.dark ? 0.7f : 0.4f), p.fill, CONTROL_CONTRAST);
        return p;
    }
    /** The song's colour over the blur: it leads, and the page still shows through. */
    static float fillOverGlass() { return Ui.dark ? 0.55f : 0.5f; }
}
