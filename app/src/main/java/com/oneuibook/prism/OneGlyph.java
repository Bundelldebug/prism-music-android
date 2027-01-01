package com.oneuibook.prism;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;

/**
 * The G style's own glyphs, in a 24-unit box, with the parts that move: the skip arrows up against a bar, shuffle with a
 * slash that grows while it is off, and "repeat" in its three states. The skip arrows' shape is OneMusic's (GPL-3.0); the
 * others are drawn here after the look of its player.
 */
final class OneGlyph {
    private OneGlyph() {}
    private static final Paint P = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Path T = new Path();
    private static final RectF R = new RectF();
    private static final float LINE = 1.5f;

    private static void begin(Canvas c, float cx, float cy, float size, int color) {
        c.save();
        c.translate(cx - size / 2f, cy - size / 2f);
        c.scale(size / 24f, size / 24f);
        P.setColor(color);
        P.setStrokeCap(Paint.Cap.ROUND);
        P.setStrokeJoin(Paint.Join.ROUND);
    }
    private static void line() { P.setStyle(Paint.Style.STROKE); P.setStrokeWidth(LINE); }
    private static void solid() { P.setStyle(Paint.Style.FILL); }

    /** One triangle of the skip glyph with its left edge at {@code dx}, {@code k} of its size. */
    private static void triangle(Canvas c, float dx, float k) {
        c.save();
        c.translate(dx, 0);
        c.scale(0.6f * k, 0.78f * k, 12.53f, 12f);
        T.reset();
        T.moveTo(8.762f, 19.519f);
        T.lineTo(18.011f, 13.476f);
        T.cubicTo(19.148f, 12.82f, 19.148f, 11.18f, 18.011f, 10.524f);
        T.lineTo(8.762f, 4.481f);
        T.cubicTo(7.626f, 3.825f, 6.205f, 4.645f, 6.205f, 5.957f);
        T.lineTo(6.205f, 18.042f);
        T.cubicTo(6.205f, 19.355f, 7.626f, 20.175f, 8.762f, 19.519f);
        T.close();
        c.drawPath(T, P);
        c.restore();
    }

    /** Next (or previous); while {@code phase} runs 0..1 the triangles move one place on, as GFx.skip's do. */
    static void skip(Canvas c, float cx, float cy, float size, float phase, boolean back, int color) {
        float p = phase <= 0f || phase >= 1f ? 0f : phase;
        begin(c, cx, cy, size, color);
        solid();
        if (back) c.scale(-1f, 1f, 12f, 12f);
        int a = color >>> 24;
        float first = -5.235f, second = 2.27f;
        if (p > 0.02f) {
            P.setAlpha(Math.round(a * p));
            triangle(c, first - (second - first) * 0.4f * (1f - p), p);
            P.setAlpha(a);
            triangle(c, Ui.lerp(first, second, p), 1f);
            P.setAlpha(Math.round(a * (1f - p)));
            triangle(c, second + 2f * p, 1f - 0.6f * p);
            P.setAlpha(a);
        } else {
            triangle(c, first, 1f);
            triangle(c, second, 1f);
        }
        R.set(18.7f, 6f, 20.5f, 18f);
        c.drawRoundRect(R, 0.9f, 0.9f, P);
        c.restore();
    }

    /** The queue: three lines and a note. */
    static void queue(Canvas c, float cx, float cy, float size, int color) {
        begin(c, cx, cy, size, color);
        line();
        c.drawLine(3.2f, 5.6f, 20.4f, 5.6f, P);
        c.drawLine(3.2f, 11.6f, 12.2f, 11.6f, P);
        c.drawLine(3.2f, 17.6f, 9.6f, 17.6f, P);
        T.reset();
        T.moveTo(17.4f, 17.4f);
        T.lineTo(17.4f, 10f);
        T.quadTo(18.2f, 11.9f, 20.8f, 12.2f);
        c.drawPath(T, P);
        c.drawCircle(15.5f, 17.4f, 1.9f, P);
        c.restore();
    }

    /** Lyrics: a speech bubble with two quotation marks. */
    static void lyrics(Canvas c, float cx, float cy, float size, int color) {
        begin(c, cx, cy, size, color);
        line();
        T.reset();
        T.moveTo(7.2f, 4f);
        T.lineTo(16.8f, 4f);
        T.cubicTo(19.4f, 4f, 20.8f, 5.5f, 20.8f, 8f);
        T.lineTo(20.8f, 12.6f);
        T.cubicTo(20.8f, 15.1f, 19.4f, 16.6f, 16.8f, 16.6f);
        T.lineTo(13f, 16.6f);
        T.lineTo(9.2f, 20f);
        T.lineTo(9.2f, 16.6f);
        T.lineTo(7.2f, 16.6f);
        T.cubicTo(4.6f, 16.6f, 3.2f, 15.1f, 3.2f, 12.6f);
        T.lineTo(3.2f, 8f);
        T.cubicTo(3.2f, 5.5f, 4.6f, 4f, 7.2f, 4f);
        T.close();
        c.drawPath(T, P);
        for (float x = 8.9f; x < 16f; x += 4.6f) {
            solid();
            c.drawCircle(x, 10.9f, 1.25f, P);
            line();
            P.setStrokeWidth(1.1f);
            T.reset();
            T.moveTo(x - 0.7f, 10.6f);
            T.quadTo(x - 0.7f, 8.8f, x + 0.9f, 8.1f);
            c.drawPath(T, P);
        }
        c.restore();
    }

    /** Closes the player: a wide angle down. */
    static void down(Canvas c, float cx, float cy, float size, int color) {
        begin(c, cx, cy, size, color);
        line();
        P.setStrokeWidth(1.8f);
        T.reset();
        T.moveTo(4f, 8.6f);
        T.lineTo(12f, 16f);
        T.lineTo(20f, 8.6f);
        c.drawPath(T, P);
        c.restore();
    }

    /** Sound: columns of dots. */
    static void sound(Canvas c, float cx, float cy, float size, int color) {
        begin(c, cx, cy, size, color);
        solid();
        int[] high = {2, 6, 4, 3};
        for (int i = 0; i < high.length; i++)
            for (int k = 0; k < high[i]; k++) c.drawCircle(6.9f + i * 3.4f, 19.6f - k * 3f, 1.05f, P);
        c.restore();
    }

    /** Where the sound goes: a loudspeaker and a small wireless mark. */
    static void output(Canvas c, float cx, float cy, float size, int color) {
        begin(c, cx, cy, size, color);
        line();
        T.reset();
        T.moveTo(3.2f, 9.4f);
        T.lineTo(6.4f, 9.4f);
        T.lineTo(11.6f, 5f);
        T.lineTo(11.6f, 19f);
        T.lineTo(6.4f, 14.6f);
        T.lineTo(3.2f, 14.6f);
        T.close();
        c.drawPath(T, P);
        P.setStrokeWidth(1.3f);
        T.reset();
        T.moveTo(15.2f, 9.3f);
        T.lineTo(20.6f, 14.5f);
        T.lineTo(17.9f, 17f);
        T.lineTo(17.9f, 7f);
        T.lineTo(20.6f, 9.5f);
        T.lineTo(15.2f, 14.7f);
        c.drawPath(T, P);
        c.restore();
    }

    /** {@code on}: 0 = a slash lies over it, 1 = none. */
    static void shuffle(Canvas c, float cx, float cy, float size, float on, int color) {
        begin(c, cx, cy, size, color);
        boolean cuts = on < 0.995f;
        if (cuts) c.saveLayer(0, 0, 24, 24, null);
        line();
        T.reset();
        T.moveTo(3.2f, 7.2f);
        T.lineTo(6.2f, 7.2f);
        T.cubicTo(11f, 7.2f, 12f, 16.8f, 16.8f, 16.8f);
        T.lineTo(20.2f, 16.8f);
        T.moveTo(3.2f, 16.8f);
        T.lineTo(6.2f, 16.8f);
        T.cubicTo(11f, 16.8f, 12f, 7.2f, 16.8f, 7.2f);
        T.lineTo(20.2f, 7.2f);
        T.moveTo(17.8f, 4.6f);
        T.lineTo(20.4f, 7.2f);
        T.lineTo(17.8f, 9.8f);
        T.moveTo(17.8f, 14.2f);
        T.lineTo(20.4f, 16.8f);
        T.lineTo(17.8f, 19.4f);
        c.drawPath(T, P);
        if (cuts) {
            float k = 1f - on, x = 4.2f + 15.6f * k, y = 3.8f + 16.4f * k;
            P.setBlendMode(android.graphics.BlendMode.CLEAR);
            P.setStrokeWidth(LINE * 2.6f);
            c.drawLine(5.5f, 3.2f, x + 1.3f, y - 0.6f, P);
            P.setBlendMode(null);
            P.setStrokeWidth(LINE);
            c.drawLine(4.2f, 3.8f, x, y, P);
            c.restore();
        }
        c.restore();
    }

    static final int OFF = 0, ALL = 1, THIS = 2;

    /** {@code t}: 0..1 from {@code was} to {@code now}. */
    static void repeat(Canvas c, float cx, float cy, float size, int was, int now, float t, int color) {
        begin(c, cx, cy, size, color);
        int a = color >>> 24;
        float ring = Ui.lerp(was == OFF ? 0f : 1f, now == OFF ? 0f : 1f, t);
        // off: the letter over one arrow; on: the same arrow closes to a ring round it
        line();
        if (ring < 0.995f) {
            P.setAlpha(Math.round(a * (1f - ring)));
            c.drawLine(4.4f, 19f, 19.4f, 19f, P);
            T.reset();
            T.moveTo(16.8f, 16.4f);
            T.lineTo(19.5f, 19f);
            c.drawPath(T, P);
        }
        if (ring > 0.005f) {
            P.setAlpha(Math.round(a * ring));
            c.save();
            c.rotate(-90f * (1f - ring), 12f, 12f);
            R.set(3.2f, 4.6f, 20.8f, 19.4f);
            c.drawArc(R, 155f, 205f, false, P);
            c.drawArc(R, 20f, 110f, false, P);
            T.reset();
            T.moveTo(18.4f, 9.6f);
            T.lineTo(20.8f, 12f);
            T.lineTo(22.6f, 9.4f);
            c.drawPath(T, P);
            c.restore();
        }
        float mid = Ui.lerp(9.6f, 12f, ring), high = Ui.lerp(5.6f, 3.4f, ring);
        letter(c, was == THIS, mid, high, a * (1f - t));
        letter(c, now == THIS, mid, high, a * t);
        c.restore();
    }

    private static void letter(Canvas c, boolean one, float y, float high, float alpha) {
        if (alpha < 1f) return;
        P.setAlpha(Math.round(alpha));
        T.reset();
        if (one) {
            T.moveTo(10.6f, y - high + 1.2f);
            T.lineTo(12.4f, y - high);
            T.lineTo(12.4f, y + high);
        } else {
            float w = high * 0.78f;
            T.moveTo(12f - w, y + high);
            T.lineTo(12f, y - high);
            T.lineTo(12f + w, y + high);
            T.moveTo(12f - w * 0.66f, y + high * 0.36f);
            T.lineTo(12f + w * 0.66f, y + high * 0.36f);
        }
        c.drawPath(T, P);
    }

    /** The sort button: three lines, each shorter, and an arrow down. */
    static void sort(Canvas c, float cx, float cy, float size, int color) {
        begin(c, cx, cy, size, color);
        line();
        c.drawLine(5f, 4.6f, 5f, 19f, P);
        T.reset();
        T.moveTo(2.6f, 16.6f);
        T.lineTo(5f, 19.2f);
        T.lineTo(7.4f, 16.6f);
        c.drawPath(T, P);
        c.drawLine(9.6f, 5.4f, 21.4f, 5.4f, P);
        c.drawLine(9.6f, 11f, 18.4f, 11f, P);
        c.drawLine(9.6f, 16.6f, 15.4f, 16.6f, P);
        c.restore();
    }
}
