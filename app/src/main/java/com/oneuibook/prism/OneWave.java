package com.oneuibook.prism;

import android.animation.ValueAnimator;
import android.graphics.BlendMode;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.View;
import android.view.animation.PathInterpolator;

/**
 * The G style's seek bar: a straight line with a ringed, glowing handle; while the song plays, waves in shades of its colour
 * stand on the played part and drift toward the handle. Adapted from OneMusic's WaveSeekBar (GPL-3.0, (c) 2026
 * fahadalijaved) - see NOTICE.md.
 */
final class OneWave {
    private static final float LINE = 5, HANDLE = 14, RING = 2, GLOW = 14, GAP = 3.5f, TALL = 5, STEP = 2, CYCLES = 3, DRIFT = 4.5f;
    private static final int REST = 0x66, GLOW_ALPHA = 0x77, HAZE = 0x40;
    private static final long MOST_FRAME_MS = 64;
    private static final PathInterpolator ENDS = new PathInterpolator(0.22f, 0.25f, 0.63f, 1f);
    /** From the back to the front - main, soft, warm, deep, haze: length in thirds of the bar, height, where it starts. */
    private static final float[] LENGTH = {1 / 0.7f, 1 / 1.3f, 1 / 1.7f, 1 / 2f, 1 / 0.9f}, HEIGHT = {1f, 0.7f, 0.55f, 0.4f, 0.85f}, TURN = {0f, 2.51f, 3.77f, 5.03f, 1.26f};

    private final View v;
    private final int[] shade = new int[5];
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG), fill = new Paint(Paint.ANTI_ALIAS_FLAG), glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path shape = new Path();
    private final Ui.Spring standing = new Ui.Spring(200f, 1f, 0.01f);
    private int accent, text, handle;
    private boolean coloured;
    private float drifted;
    private long drawnAt;

    OneWave(View v) {
        this.v = v;
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeCap(Paint.Cap.ROUND);
        standing.onUpdate = v::invalidate;
    }

    int text() { return text; }

    void colors(int accent, int text) {
        if (coloured && accent == this.accent && text == this.text) return;
        coloured = true;
        this.accent = accent;
        this.text = text;
        float[] hsv = new float[3];
        Color.colorToHSV(accent, hsv);
        boolean onLight = One.luminance(accent) < 0.18;   // on a light page the bar is deep, and so are its shades
        shade[0] = accent;
        if (hsv[1] < 0.1f) {
            shade[1] = Ui.mix(accent, 0xFF888888, 0.35f);
            shade[2] = Ui.mix(accent, 0xFF888888, 0.5f);
            shade[3] = Ui.mix(accent, 0xFF888888, 0.75f);
        } else {
            shade[1] = onLight ? shade(hsv, 0, 0.8f, 1.35f) : shade(hsv, 0, 0.58f, 1.4f);
            shade[2] = onLight ? shade(hsv, 8, 1f, 0.8f) : shade(hsv, 8, 1.2f, 1.06f);
            shade[3] = onLight ? shade(hsv, 0, 1f, 0.4f) : shade(hsv, 0, 1f, 0.8f);
        }
        shade[4] = (onLight ? accent : Ui.mix(accent, 0xFFFFFFFF, 0.25f)) & 0xFFFFFF | HAZE << 24;
        // the ring is white: a bar as light as that has a dark handle in it
        handle = One.contrast(0xFFFFFFFF, accent) < 1.35 ? Ui.mix(accent, 0xFF000000, 0.72f) : accent;
        glow.setShader(new RadialGradient(0, 0, Ui.dpf(GLOW), new int[]{accent & 0xFFFFFF | GLOW_ALPHA << 24, accent & 0xFFFFFF}, new float[]{HANDLE / 2 / GLOW, 1f}, Shader.TileMode.CLAMP));
        v.invalidate();
    }

    private static int shade(float[] hsv, float degrees, float colour, float light) {
        return Color.HSVToColor(new float[]{(hsv[0] + degrees) % 360f, Math.min(1f, hsv[1] * colour), Math.min(1f, hsv[2] * light)});
    }

    /** {@code part} of the song played; {@code held}: 0..1, a finger has it. */
    void draw(Canvas c, float pad, float part, boolean runs, float held) {
        boolean moves = runs && !Power.saving() && ValueAnimator.areAnimatorsEnabled();
        if (!v.isShown()) { standing.halt(); standing.value = standing.target = moves ? 1f : 0f; }
        else if (standing.target != (moves ? 1f : 0f)) standing.to(moves ? 1f : 0f);
        float w = Ui.dpf(LINE), r = Ui.dpf(HANDLE / 2), left = pad + w / 2, right = v.getWidth() - pad - w / 2, y = v.getHeight() / 2f;
        if (right <= left) return;
        float from = left + r - w / 2, to = right - r + w / 2, at = from + (to - from) * Ui.clamp(part, 0f, 1f);
        line.setStrokeWidth(w);
        float next = at + r + Ui.dpf(RING / 2 + GAP) + w / 2;
        line.setColor(text & 0xFFFFFF | REST << 24);
        if (next < right) c.drawLine(next, y, right, y, line);
        waves(c, left, at, y - w / 2, right - left, moves);
        line.setColor(accent);
        c.drawLine(left, y, at, y, line);
        c.save();
        c.translate(at, y);
        float grown = 1f + 0.12f * held;
        c.scale(grown, grown);
        c.drawCircle(0, 0, Ui.dpf(GLOW), glow);
        fill.setColor(handle);
        c.drawCircle(0, 0, r - Ui.dpf(RING / 2), fill);
        line.setStrokeWidth(Ui.dpf(RING));
        line.setColor(0xFFFFFFFF);
        c.drawCircle(0, 0, r, line);
        c.restore();
        if (moves && standing.value > 0f && v.isShown()) v.postInvalidateDelayed(Power.smooth(v));
    }

    private void waves(Canvas c, float left, float end, float ground, float span, boolean moves) {
        long now = SystemClock.uptimeMillis();
        if (moves && drawnAt != 0) drifted += Math.min(MOST_FRAME_MS, Math.max(0, now - drawnAt)) / 1000f;
        drawnAt = now;
        float far = end - left, tall = Ui.dpf(TALL) * Ui.clamp(standing.value, 0f, 1f) * Ui.clamp(far / (span / 6), 0f, 1f);
        if (tall < 1f) return;
        // on a layer of their own: they lighten each other, never the page behind them
        int layer = c.saveLayer(left, ground - 2 * Ui.dpf(TALL), end, ground + 1, null);
        float step = Ui.dpf(STEP);
        for (int i = 0; i < 5; i++) {
            shape.rewind();
            shape.moveTo(left, ground + 1);
            for (float x = left; ; x = Math.min(x + step, end)) {
                shape.lineTo(x, ground - rise(i, x - left, far, span) * tall);
                if (x >= end) break;
            }
            shape.lineTo(end, ground + 1);
            shape.close();
            fill.setColor(shade[i]);
            fill.setBlendMode(i == 2 || i == 3 ? BlendMode.SCREEN : null);
            c.drawPath(shape, fill);
        }
        fill.setBlendMode(null);
        c.restoreToCount(layer);
    }

    private float rise(int i, float x, float far, float span) {
        float fromEnd = Ui.clamp(Math.min(x, far - x) / (far / 2), 0f, 1f), open = 2 * (float) Math.sqrt(fromEnd) - fromEnd;
        double angle = 2 * Math.PI * CYCLES * x / (span * LENGTH[i]) - DRIFT * drifted + TURN[i];
        return HEIGHT[i] * open * (1 - open * (float) Math.sin(angle)) * ENDS.getInterpolation(fromEnd);
    }
}
