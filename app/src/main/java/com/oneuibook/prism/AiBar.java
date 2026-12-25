package com.oneuibook.prism;

import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.text.TextPaint;
import android.view.View;

/**
 * The E style's navigation and playback chrome, built on Material 3 Expressive rather than on the glass dock:
 * a floating toolbar whose selected destination grows into a labelled tonal pill (neighbours give way on a
 * bouncy spatial spring), a shape-morphing search FAB, a tonal player card with a cookie-shaped cover, a
 * squircle play button and wavy progress. {@link Dock} keeps the geometry and gestures; this class decides
 * what everything looks like and how it moves.
 */
final class AiBar {
    private static final int MAX = 5;
    /** Extra width (in slot units) the selected destination takes when its label sits beside the icon. */
    private static final float GROW = 1.15f;

    private final View host;
    private final Ui.Spring[] sel = new Ui.Spring[MAX];
    private final Ui.Spring[] press = new Ui.Spring[MAX];
    private final float[] start = new float[MAX], end = new float[MAX];
    private int target = -1, held = -1, count = 4;
    private boolean vertical;

    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint label = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final RectF r = new RectF();
    private final RectF pill = new RectF();
    private final Path path = new Path();

    AiBar(View host) {
        this.host = host;
        for (int i = 0; i < MAX; i++) {
            // expressive spatial spring: visibly overshoots, settles quickly
            sel[i] = new Ui.Spring(380f, 0.62f, 0.002f);
            press[i] = new Ui.Spring(620f, 0.70f, 0.002f);
            sel[i].onUpdate = host::invalidate;
            press[i].onUpdate = host::invalidate;
        }
        label.setTextAlign(Paint.Align.LEFT);
    }

    boolean animating() {
        for (int i = 0; i < MAX; i++) if (sel[i].running || press[i].running) return true;
        return false;
    }

    /** Moves the expanded destination to {@code index}; {@code pressed} is the one under the finger (or -1). */
    void sync(int index, int pressed, boolean animate) {
        if (index != target) {
            boolean first = target < 0;
            target = index;
            for (int i = 0; i < MAX; i++) {
                float to = i == index ? 1f : 0f;
                if (animate && !first && ValueAnimator.areAnimatorsEnabled()) sel[i].to(to); else sel[i].snap(to);
            }
        }
        if (pressed != held) {
            held = pressed;
            for (int i = 0; i < MAX; i++) press[i].to(i == pressed ? 1f : 0f);
        }
    }

    /** Lays the destinations along the toolbar axis; their widths follow the selection springs. */
    void layout(float axisStart, float axisLen, float pad, int n, boolean verticalAxis) {
        count = Math.max(1, Math.min(MAX, n));
        vertical = verticalAxis;
        float grow = vertical ? 0.42f : GROW;
        float total = 0;
        float[] w = new float[MAX];
        for (int i = 0; i < count; i++) {
            w[i] = Math.max(0.55f, 1f + grow * sel[i].value - 0.12f * press[i].value * (1f - sel[i].value));
            total += w[i];
        }
        float base = Math.max(1f, axisLen - pad * 2f);
        float at = axisStart + pad;
        for (int i = 0; i < count; i++) {
            start[i] = at;
            at += base * w[i] / total;
            end[i] = at;
        }
    }

    float center(int i) {
        int k = Math.max(0, Math.min(count - 1, i));
        return (start[k] + end[k]) / 2f;
    }

    int slotAt(float a) {
        for (int i = 0; i < count; i++) if (a < end[i]) return i;
        return count - 1;
    }

    /** The selected destination's indicator, used by the dock as its "lens" rectangle. */
    void indicator(RectF out, RectF bar, int i) {
        int k = Math.max(0, Math.min(count - 1, i));
        float in = Ui.dpf(6);
        if (vertical) out.set(bar.left + in, start[k] + Ui.dpf(2), bar.right - in, end[k] - Ui.dpf(2));
        else out.set(start[k] + Ui.dpf(2), bar.top + in, end[k] - Ui.dpf(2), bar.bottom - in);
    }

    // ---------------------------------------------------------------- surfaces

    private void shadowed(Canvas c, RectF box, float radius, int color, float alpha, float lift) {
        fill.setShader(null);
        fill.setColor(Ui.alpha(color, alpha));
        fill.setShadowLayer(Ui.dpf(10 + 8 * lift), 0, Ui.dpf(3 + 2 * lift), Ui.alpha(0xFF000000, alpha * (Ui.dark ? 0.55f : 0.16f)));
        c.drawRoundRect(box, radius, radius, fill);
        fill.clearShadowLayer();
    }

    private void flat(Canvas c, RectF box, float radius, int color) {
        fill.setShader(null);
        fill.setColor(color);
        c.drawRoundRect(box, radius, radius, fill);
    }

    /** The floating toolbar's container. */
    void drawToolbar(Canvas c, RectF bar, float alpha) {
        shadowed(c, bar, Math.min(bar.width(), bar.height()) / 2f, Ui.surfaceHigh(), alpha, 0f);
    }

    /**
     * Destinations. {@code folded} 0..1 = the toolbar shrinking around the selected one;
     * {@code labelsHeld} shows labels under the icons of a vertical rail.
     */
    void drawItems(Canvas c, RectF bar, int[] icons, String[] names, float alpha, float folded, boolean textOnly) {
        float inset = Ui.dpf(6);
        for (int i = 0; i < count; i++) {
            drawItem(i, alpha, folded, bar, inset, c, textOnly, names, icons);
        }
    }

    private void drawItem(int i, float alpha, float folded, RectF bar, float inset, Canvas c, boolean textOnly, String[] names, int[] icons) {
        float s = sel[i].value, p = Ui.clamp(press[i].value, 0f, 1.2f);
        float on = Ui.clamp(s, 0f, 1f);
        float a = alpha * Ui.clamp(i == target ? 1f : 1f - folded * 1.6f, 0f, 1f);
        if (a <= 0.01f) return;
        float mid = center(i);
        float len = end[i] - start[i];
        if (!vertical && folded > 0f && i == target) {
            mid = Ui.lerp(mid, bar.centerX(), folded);
            len = Ui.lerp(len, bar.height() - inset * 2, folded);
        }
        if (vertical) r.set(bar.left + inset, mid - len / 2f + Ui.dpf(2), bar.right - inset, mid + len / 2f - Ui.dpf(2));
        else r.set(mid - len / 2f + Ui.dpf(2), bar.top + inset, mid + len / 2f - Ui.dpf(2), bar.bottom - inset);
        // pressing squares the pill off (shape morph), releasing lets it round out again
        float full = Math.min(r.width(), r.height()) / 2f;
        float rad = Ui.lerp(full, Ui.dpf(12), Math.min(1f, p));
        if (on > 0.01f) {
            float grow = Ui.lerp(0.55f, 1f, on);
            float cx = r.centerX(), cy = r.centerY(), hw = r.width() / 2f * grow, hh = r.height() / 2f * Ui.lerp(0.8f, 1f, on);
            pill.set(cx - hw, cy - hh, cx + hw, cy + hh);
            gradient(c, pill, Math.min(rad, pill.height() / 2f), TAB_HUE[i], on * a);
        }
        if (p > 0.01f && on < 0.9f) flat(c, r, rad, Ui.alpha(Ui.text(), 0.09f * Math.min(1f, p) * a));
        int col = Ui.alpha(Ui.mix(Ui.text2(), GFx.ink(TAB_HUE[i]), on), a);
        float pop = 1f + 0.10f * Math.max(0f, s - 0.9f) * 4f - 0.08f * Math.min(1f, p);
        drawItemLabel(textOnly, on, col, c, names, i, icons, pop, folded);
    }

    private void drawItemLabel(boolean textOnly, float on, int col, Canvas c, String[] names, int i, int[] icons, float pop, float folded) {
        if (textOnly) {
            label.setTypeface(on > 0.5f ? Ui.bold : Ui.medium);
            label.setTextSize(Ui.sp(14.5f));
            label.setColor(col);
            c.drawText(names[i], r.centerX() - label.measureText(names[i]) / 2f, r.centerY() + label.getTextSize() * 0.36f, label);
            return;
        }
        label.setTypeface(Ui.semibold);
        label.setColor(Ui.alpha(col, Ui.clamp((on - 0.35f) / 0.65f, 0f, 1f)));
        if (vertical) {
            label.setTextSize(Ui.sp(10.5f));
            float shift = Ui.dpf(8) * on;
            Icons.draw(c, icons[i], r.centerX(), r.centerY() - shift, Ui.dpf(24) * pop, col);
            if (on > 0.35f) c.drawText(names[i], r.centerX() - label.measureText(names[i]) / 2f, r.centerY() + Ui.dpf(17), label);
        } else {
            label.setTextSize(Ui.sp(13f));
            float icon = Ui.dpf(23);
            float tw = label.measureText(names[i]);
            float room = Math.max(0f, r.width() - icon - Ui.dpf(26));
            float shown = Math.min(tw, room) * Ui.clamp(on * (1f - folded * 2f), 0f, 1f);
            float gap = shown > 1f ? Ui.dpf(6) : 0f;
            float left = r.centerX() - (icon + gap + shown) / 2f;
            Icons.draw(c, icons[i], left + icon / 2f, r.centerY(), icon * pop, col);
            if (shown > 1f) {
                c.save();
                c.clipRect(left + icon + gap, r.top, left + icon + gap + shown + Ui.dpf(1), r.bottom);
                c.drawText(names[i], left + icon + gap, r.centerY() + label.getTextSize() * 0.36f, label);
                c.restore();
            }
        }
    }

    /** Each destination wears its own product gradient: blue, red, green, indigo, yellow. */
    private static final int[] TAB_HUE = {GFx.BLUE, GFx.RED, GFx.GREEN, GFx.INDIGO, GFx.YELLOW};

    private void gradient(Canvas c, RectF box, float radius, int hue, float alpha) {
        fill.setColor(0xFFFFFFFF);
        fill.setShader(GFx.sharedShader(hue, box.left, box.top, box.right, box.bottom));
        fill.setAlpha(Math.round(255 * Ui.clamp(alpha, 0f, 1f)));
        c.drawRoundRect(box, radius, radius, fill);
        fill.setShader(null);
        fill.setAlpha(255);
    }

    /** Search FAB: a rounded square that morphs into a circle under the finger and into a field in search mode. */
    void drawFab(Canvas c, RectF box, float search, float pressed, float folded, float alpha) {
        if (box.isEmpty()) return;
        float full = box.height() / 2f;
        float rest = Math.min(full, Ui.dpf(20));
        float rad = Ui.lerp(Ui.lerp(rest, full, Math.max(search, folded)), full, Ui.clamp(pressed, 0f, 1f));
        float away = Ui.clamp(search, 0f, 1f);
        float squeeze = Ui.dpf(2.5f) * Ui.clamp(pressed, 0f, 1f) * (1f - search);
        r.set(box);
        r.inset(squeeze, squeeze);
        shadowed(c, r, rad, Ui.surfaceHigh(), alpha, pressed);
        if (away < 0.99f) gradient(c, r, rad, GFx.INDIGO, alpha * (1f - away));
        float cx = Ui.lerp(box.centerX(), box.left + Ui.dpf(26), search);
        Icons.draw(c, Icons.SEARCH, cx, box.centerY(), Ui.dpf(24) * Ui.lerp(1f, 0.84f, search),
                Ui.alpha(Ui.mix(0xFFFFFFFF, Ui.text2(), away), alpha));
    }

    // ---------------------------------------------------------------- player card

    void drawCard(Canvas c, RectF box, float folded, float pressed, float alpha, float live) {
        float rad = Ui.lerp(Ui.dpf(22), box.height() / 2f, Ui.clamp(folded, 0f, 1f));
        rad = Ui.lerp(rad, Ui.dpf(14), Ui.clamp(pressed, 0f, 1f) * 0.6f);
        shadowed(c, box, rad, Ui.surfaceHigh(), alpha, pressed);
        path.reset();
        path.addRoundRect(box, rad, rad, Path.Direction.CW);
        // energy appears only while something is happening: a soft blue breath behind a playing card, rising from the
        // lower edge when playback starts and sinking back when it stops ({@code live} 0..1)
        live = Ui.clamp(live, 0f, 1f);
        if (live > 0.005f) {
            c.save();
            c.clipPath(path);
            AiStyle.aurora(c, box.left, box.right, box.bottom, box.height() * 0.95f * (0.3f + 0.7f * live),
                    0.55f * alpha * live, Energy.clock(), false);
            c.restore();
        }
        GFx.rimLight(c, box, rad, GFx.BLUE, alpha * (0.35f + 0.5f * live));
    }

    /**
     * Outline the cover is clipped to: a soft square at rest ({@code k} = 0) that melts into a turning nine-lobed
     * cookie while playing ({@code k} = 1). Both are measured along the same rays, so every step between is one shape.
     */
    Path coverShape(RectF art, float k) {
        k = Ui.clamp(k, 0f, 1f);
        float cx = art.centerX(), cy = art.centerY(), half = art.width() / 2f, corner = Math.min(Ui.dpf(12), half);
        if (k >= 0.999f) AiStyle.blobPath(path, cx, cy, half * 0.98f, 2f, Energy.clock() * 0.5f, 1f);
        else if (k <= 0.001f) {
            path.reset();
            path.addRoundRect(art, corner, corner, Path.Direction.CW);
        } else {
            path.reset();
            float spin = Energy.clock() * 0.5f;
            final int steps = 120;
            for (int s = 0; s <= steps; s++) {
                double th = Math.PI * 2 * s / steps;
                float cookie = half * 0.98f * (1f + 0.055f * (float) Math.cos(9 * (th - spin)));
                float rr = Ui.lerp(squareRay(th, half, corner), cookie, k);
                float x = (float) (cx + rr * Math.cos(th)), y = (float) (cy + rr * Math.sin(th));
                if (s == 0) path.moveTo(x, y); else path.lineTo(x, y);
            }
            path.close();
        }
        return path;
    }

    /** Distance from the centre of a rounded square (half side {@code half}) to its edge in direction {@code th}. */
    private static float squareRay(double th, float half, float corner) {
        double ax = Math.abs(Math.cos(th)), ay = Math.abs(Math.sin(th));
        double u = Math.max(ax, ay), v = Math.min(ax, ay);
        double t = half / u;
        double inner = half - corner;
        if (t * v <= inner) return (float) t;
        double b = (u + v) * inner;
        double disc = b * b - (2 * inner * inner - (double) corner * corner);
        return (float) (b + Math.sqrt(Math.max(0, disc)));
    }

    /** Filled tonal backdrop of the card's play button: a circle while paused that squares off while playing. */
    void drawPlayChip(Canvas c, float cx, float cy, float size, float k, float alpha) {
        r.set(cx - size / 2f, cy - size / 2f, cx + size / 2f, cy + size / 2f);
        gradient(c, r, Ui.lerp(size / 2f, Ui.dpf(13), Ui.clamp(k, 0f, 1f)), GFx.BLUE, alpha);
    }

    /** Tonal chip behind a toggle (shuffle / repeat) that is switched on. */
    void drawToggleChip(Canvas c, float cx, float cy, float size, float alpha) {
        r.set(cx - size / 2f, cy - size / 2f, cx + size / 2f, cy + size / 2f);
        gradient(c, r, Ui.dpf(11), GFx.INDIGO, alpha);
    }

    private static final Paint wavePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Path wavePath = new Path();
    private static final Matrix waveM = new Matrix();
    private static LinearGradient waveGrad;
    private static int waveC0, waveC1, waveLen;

    /**
     * Material 3 Expressive wavy progress: the played part waves (and flows while playing, lies flat when paused),
     * the rest is a quiet straight track ending in a stop dot.
     */
    static void wavy(Canvas c, float left, float right, float cy, float frac, float flow, float thickness,
                     int[] colors, int track, float t, float alpha) {
        if (right - left < Ui.dpf(12) || alpha <= 0.01f) return;
        float head = left + (right - left) * Ui.clamp(frac, 0f, 1f);
        float amp = thickness * 0.72f * Ui.clamp(flow, 0f, 1f);
        float length = Math.max(Ui.dpf(14), thickness * 5.2f);
        wavePaint.setStyle(Paint.Style.STROKE);
        wavePaint.setStrokeCap(Paint.Cap.ROUND);
        wavePaint.setStrokeWidth(thickness);
        float gap = thickness * 1.8f;
        if (head + gap < right) {
            wavePaint.setShader(null);
            wavePaint.setColor(Ui.alpha(track, alpha));
            c.drawLine(head + gap, cy, right - thickness / 2f, cy, wavePaint);
        }
        drawWave(head, left, thickness, gap, length, cy, amp, t, colors, alpha, c);
        wavePaint.setStyle(Paint.Style.FILL);
        wavePaint.setColor(Ui.alpha(colors[colors.length - 1], alpha));
        c.drawCircle(right - thickness / 2f, cy, thickness * 0.5f, wavePaint);
    }

    private static void drawWave(float head, float left, float thickness, float gap, float length, float cy, float amp, float t,
            int[] colors, float alpha, Canvas c) {
        if (head - left > thickness) {
            wavePath.reset();
            float x = left + thickness / 2f;
            float stop = Math.max(x, head - gap * 0.4f);
            boolean firstPoint = true;
            while (true) {
                // the wave eases in from the start so the line does not jump at the left edge
                float ease = Math.min(1f, (x - left) / length);
                float y = cy + amp * ease * (float) Math.sin((x - left) / length * Math.PI * 2 - t * 5.2f);
                if (firstPoint) wavePath.moveTo(x, y); else wavePath.lineTo(x, y);
                firstPoint = false;
                if (x >= stop) break;
                x = Math.min(stop, x + Ui.dpf(1.5f));
            }
            wavePaint.setColor(0xFFFFFFFF);
            // product gradients hold their hue and turn only towards the head
            int c0 = colors[0], cLast = colors[colors.length - 1], clen = colors.length;
            if (waveGrad == null || waveC0 != c0 || waveC1 != cLast || waveLen != clen) {
                waveC0 = c0; waveC1 = cLast; waveLen = clen;
                waveGrad = new LinearGradient(0f, 0f, 1f, 0f, colors,
                        clen == 3 ? GFx.stops(0.55f) : null, Shader.TileMode.CLAMP);
            }
            waveM.setScale(Math.max(1f, head - left), 1f);
            waveM.postTranslate(left, 0f);
            waveGrad.setLocalMatrix(waveM);
            wavePaint.setShader(waveGrad);
            wavePaint.setAlpha(Math.round(255 * alpha));
            c.drawPath(wavePath, wavePaint);
            wavePaint.setShader(null);
            wavePaint.setAlpha(255);
        }
    }

    // ---------------------------------------------------------------- player buttons

    /** A button container that morphs from a circle to a rounded square while pressed. */
    static final class MorphDrawable extends Drawable {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF box = new RectF();
        private final Ui.Spring k = new Ui.Spring(620f, 0.62f, 0.002f);
        private final float wide;
        private boolean down;

        MorphDrawable(int color, float wideRatio) {
            p.setColor(color);
            wide = wideRatio;
            k.onUpdate = this::invalidateSelf;
        }

        @Override public void draw(Canvas c) {
            float v = k.value;
            box.set(getBounds());
            float h = Math.min(box.height(), box.width() / Math.max(0.1f, wide));
            float w = Math.min(box.width(), h * (wide + 0.16f * v));
            float cx = box.centerX(), cy = box.centerY();
            box.set(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f);
            float rad = Ui.lerp(h / 2f, h * 0.24f, Ui.clamp(v, 0f, 1f));
            c.drawRoundRect(box, rad, rad, p);
        }

        @Override public boolean isStateful() { return true; }

        @Override protected boolean onStateChange(int[] state) {
            boolean now = false;
            for (int s : state) if (s == android.R.attr.state_pressed) now = true;
            if (now == down) return false;
            down = now;
            k.to(now ? 1f : 0f);
            return true;
        }

        @Override public void setAlpha(int alpha) { p.setAlpha(alpha); }
        @Override public void setColorFilter(ColorFilter cf) { p.setColorFilter(cf); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }
}
