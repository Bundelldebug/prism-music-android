package com.oneuibook.prism;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.LinearGradient;
import android.graphics.RadialGradient;
import android.graphics.Matrix;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Material 3 Expressive controls for the E ("Android style") look, finished with the AI-era accents: the blue to
 * violet energy gradient of the play button on every filled control, shapes that morph under the finger, grouped
 * lists cut into tonal segments, a thick slider with a bar handle and shaped icon tiles.
 */
final class Expressive {
    private Expressive() {}

    private static final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final RectF r = new RectF();
    private static final Path path = new Path();

    static Shader energy(float left, float top, float right, float bottom) {
        return GFx.shader(GFx.BLUE, left, top, right, bottom);
    }

    // ---------------------------------------------------------------- filled / tonal controls

    /** Primary action background: gradient capsule in the E style, the accent capsule elsewhere. */
    static Drawable filled(float radiusDp) {
        return Ui.eStyle ? new Fill(1f, radiusDp, 12f) : Ui.round(Ui.ACCENT, radiusDp);
    }

    /** Selectable chip: a tonal rounded rectangle that becomes a gradient capsule when chosen. */
    static Drawable chip(boolean on) {
        return Ui.eStyle ? new Fill(on ? 1f : 0f, on ? 100f : 12f, on ? 12f : 100f) : Widgets.chipBg(on ? Ui.ACCENT : Ui.chip());
    }

    /** A background that morphs its corners while pressed; {@code sel} blends the tonal colour into the gradient. */
    static final class Fill extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF box = new RectF();
        private final float rest, held;
        private float sel, press;
        private boolean down;
        private ValueAnimator run;
        private Shader shader;
        private int hue = GFx.BLUE;
        /** 0..1 while the light of a released tap runs across the surface (1 = nothing showing). */
        private float flow = 1f;
        private ValueAnimator sweep;
        private final Paint light = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path clip = new Path();

        Fill(float sel, float restDp, float pressedDp) {
            this.sel = sel;
            rest = Ui.dpf(restDp);
            held = Ui.dpf(pressedDp);
        }

        Fill hue(int h) {
            hue = GFx.hue(h);
            shader = null;
            invalidateSelf();
            return this;
        }

        /** The film's "generating" press: colour floods the capsule from one side and leaves a lit lower rim. */
        private void ignite() {
            if (sweep != null) sweep.cancel();
            sweep = ValueAnimator.ofFloat(0f, 1f);
            sweep.setDuration(760);
            sweep.setInterpolator(new android.view.animation.PathInterpolator(0.2f, 0f, 0f, 1f));
            sweep.addUpdateListener(a -> { flow = (float) a.getAnimatedValue(); invalidateSelf(); });
            sweep.start();
        }

        private void drawFlow(Canvas c, float rad) {
            if (flow >= 1f || flow <= 0f) return;
            float fade = 1f - flow;
            float head = box.left + box.width() * (flow * 1.7f - 0.2f), reach = Math.max(1f, box.width() * 0.55f);
            int mid = sel > 0.5f ? 0xFFFFFFFF : GFx.base(hue);
            int end = sel > 0.5f ? 0xFFFFFFFF : GFx.tail(hue);
            light.setShader(new LinearGradient(head - reach, 0, head + reach * 0.5f, 0,
                    new int[]{mid & 0x00FFFFFF, Ui.alpha(mid, 0.50f * fade), Ui.alpha(end, 0.62f * fade), end & 0x00FFFFFF},
                    new float[]{0f, 0.5f, 0.72f, 1f}, Shader.TileMode.CLAMP));
            c.save();
            clip.reset();
            clip.addRoundRect(box, rad, rad, Path.Direction.CW);
            c.clipPath(clip);
            c.drawRect(box, light);
            c.restore();
            light.setShader(null);
            if (sel <= 0.5f) GFx.rimLight(c, box, rad, hue, Math.min(1f, fade * 1.6f));
        }

        void setSelection(float s) { sel = Ui.clamp(s, 0f, 1f); invalidateSelf(); }

        private float radius() {
            float full = Math.min(box.width(), box.height()) / 2f;
            return Ui.lerp(Math.min(rest, full), Math.min(held, full), press);
        }

        @Override protected void onBoundsChange(android.graphics.Rect b) { shader = null; }

        @Override public void draw(Canvas c) {
            box.set(getBounds());
            if (box.isEmpty()) return;
            float rad = radius();
            paint.setShader(null);
            if (sel < 1f) {
                paint.setColor(Ui.chip());
                c.drawRoundRect(box, rad, rad, paint);
            }
            if (sel > 0f) {
                if (shader == null) shader = GFx.shader(hue, box.left, box.top, box.right, box.bottom);
                paint.setColor(0xFFFFFFFF);
                paint.setShader(shader);
                paint.setAlpha(Math.round(255 * sel));
                c.drawRoundRect(box, rad, rad, paint);
                paint.setShader(null);
            }
            if (press > 0f) {
                paint.setColor(Ui.alpha(sel > 0.5f ? 0xFFFFFFFF : Ui.text(), 0.10f * press));
                c.drawRoundRect(box, rad, rad, paint);
                if (sel <= 0.5f) GFx.rimLight(c, box, rad, hue, press);
            }
            drawFlow(c, rad);
        }

        @Override public boolean isStateful() { return true; }

        @Override protected boolean onStateChange(int[] state) {
            boolean now = false;
            for (int s : state) if (s == android.R.attr.state_pressed) now = true;
            if (now == down) return false;
            down = now;
            if (run != null) run.cancel();
            if (!ValueAnimator.areAnimatorsEnabled()) {
                press = now ? 1f : 0f;
                invalidateSelf();
                return true;
            }
            if (!now) ignite();
            run = ValueAnimator.ofFloat(press, now ? 1f : 0f);
            run.setDuration(now ? 130 : 340);
            run.setInterpolator(Ui.M3_SPATIAL);
            run.addUpdateListener(a -> { press = Ui.clamp((float) a.getAnimatedValue(), 0f, 1f); invalidateSelf(); });
            run.start();
            return true;
        }

        @Override public void getOutline(Outline o) { box.set(getBounds()); o.setRoundRect(getBounds(), radius()); }
        @Override public void setAlpha(int alpha) {}
        @Override public void setColorFilter(ColorFilter cf) {}
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    // ---------------------------------------------------------------- shaped tiles

    /** Icon tile in one of the expressive shapes filled with a product gradient; tiles in a list rotate the hues. */
    static final class ShapeTile extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path outline = new Path();
        private final int shape;
        private final boolean vivid;
        private int hue = GFx.BLUE;

        ShapeTile(int shape, boolean vivid) {
            this.shape = Math.abs(shape);
            this.vivid = vivid;
        }

        ShapeTile hue(int h) {
            hue = GFx.hue(h);
            return this;
        }

        @Override public void draw(Canvas c) {
            android.graphics.Rect b = getBounds();
            if (b.isEmpty()) return;
            float rad = Math.min(b.width(), b.height()) / 2f * 0.98f;
            AiStyle.blobPath(outline, b.exactCenterX(), b.exactCenterY(), rad, 1 + shape % 3, shape % 3 == 2 ? 0.785f : 0f, 1f);
            paint.setColor(0xFFFFFFFF);
            paint.setShader(vivid ? GFx.shader(hue, b.left, b.top, b.right, b.bottom)
                    : new LinearGradient(0, b.top, 0, b.bottom,
                    new int[]{Ui.primaryContainer(), Ui.primaryContainer(), Ui.mix(Ui.primaryContainer(), GFx.tail(hue), 0.42f)},
                    GFx.stops(0.46f), Shader.TileMode.CLAMP));
            c.drawPath(outline, paint);
        }

        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
        @Override public void setColorFilter(ColorFilter cf) { paint.setColorFilter(cf); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /** Small four-point gradient spark that leads a section title. */
    static void decorateTitle(TextView t) {
        if (!Ui.eStyle) return;
        final int size = Ui.dp(15);
        final int hue = GFx.hue(Math.abs(String.valueOf(t.getText()).hashCode()));
        Drawable d = new Drawable() {
            private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Path star = new Path();
            @Override public void draw(Canvas c) {
                android.graphics.Rect b = getBounds();
                float cx = b.exactCenterX(), cy = b.exactCenterY(), h = b.width() / 2f;
                star.reset();
                star.moveTo(cx, cy - h);
                star.quadTo(cx, cy, cx + h, cy);
                star.quadTo(cx, cy, cx, cy + h);
                star.quadTo(cx, cy, cx - h, cy);
                star.quadTo(cx, cy, cx, cy - h);
                star.close();
                paint.setShader(GFx.shader(hue, b.left, b.top, b.right, b.bottom));
                c.drawPath(star, paint);
            }
            @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
            @Override public void setColorFilter(ColorFilter cf) { paint.setColorFilter(cf); }
            @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        };
        d.setBounds(0, 0, size, size);
        t.setCompoundDrawablesRelative(d, null, null, null);
        t.setCompoundDrawablePadding(Ui.dp(8));
        t.setGravity(android.view.Gravity.CENTER_VERTICAL);
    }

    // ---------------------------------------------------------------- segmented list

    /** A grouped list drawn as separate tonal segments: large outer corners, small inner ones, a 2dp seam. */
    static final class Segments extends LinearLayout {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path seg = new Path();
        private final RectF box = new RectF();
        private final float[] radii = new float[8];
        private final Matrix m = new Matrix();
        private final RadialGradient light = new RadialGradient(0, 0, 1,
                new int[]{Ui.alpha(AiStyle.BLUE, Ui.dark ? 0.28f : 0.17f), AiStyle.BLUE & 0x00FFFFFF}, null, Shader.TileMode.CLAMP);

        Segments(Context c) {
            super(c);
            setOrientation(VERTICAL);
            setWillNotDraw(false);
        }

        private boolean segment(View v) { return v.getVisibility() == VISIBLE && v.getHeight() > Ui.dp(4); }

        @Override protected void onDraw(Canvas c) {
            int first = -1, last = -1;
            for (int i = 0; i < getChildCount(); i++) {
                if (!segment(getChildAt(i))) continue;
                if (first < 0) first = i;
                last = i;
            }
            float outer = Ui.dpf(26), inner = Ui.dpf(6), seam = Ui.dpf(1.25f);
            for (int i = 0; i < getChildCount(); i++) {
                View v = getChildAt(i);
                if (!segment(v)) continue;
                box.set(v.getLeft(), v.getTop() + (i == first ? 0 : seam), v.getRight(), v.getBottom() - (i == last ? 0 : seam));
                boolean held = v.isPressed();
                float top = held ? outer : (i == first ? outer : inner), bottom = held ? outer : (i == last ? outer : inner);
                for (int k = 0; k < 4; k++) radii[k] = top;
                for (int k = 4; k < 8; k++) radii[k] = bottom;
                seg.reset();
                seg.addRoundRect(box, radii, Path.Direction.CW);
                paint.setShader(null);
                paint.setColor(held ? Ui.mix(Ui.card(), Ui.primary(), 0.16f) : Ui.card());
                c.drawPath(seg, paint);
                if (i == last) {
                    float rx = box.width() * 0.7f, ry = Math.min(Ui.dpf(80), box.height());
                    m.setScale(rx, ry);
                    m.postTranslate(box.centerX(), box.bottom + ry * 0.14f);
                    light.setLocalMatrix(m);
                    paint.setColor(0xFFFFFFFF);
                    paint.setShader(light);
                    c.drawPath(seg, paint);
                    paint.setShader(null);
                }
            }
        }

        @Override public void childDrawableStateChanged(View child) {
            super.childDrawableStateChanged(child);
            invalidate();
        }

        @Override protected void onLayout(boolean changed, int l, int t, int right, int b) {
            super.onLayout(changed, l, t, right, b);
            invalidate();
        }
    }

    // ---------------------------------------------------------------- switch and slider

    /** M3 Expressive switch: the thumb grows as it turns on (and more under the finger) and carries a check. */
    static void drawSwitch(Canvas c, float w, float h, float pos, float press) {
        float tw = Ui.dpf(52), th = Ui.dpf(32), left = (w - tw) / 2f, top = (h - th) / 2f;
        float on = Ui.clamp(pos, 0f, 1f), pr = Ui.clamp(press, 0f, 1f);
        r.set(left, top, left + tw, top + th);
        p.setShader(null);
        p.setStyle(Paint.Style.FILL);
        p.setColor(Ui.surfaceHigh());
        c.drawRoundRect(r, th / 2f, th / 2f, p);
        if (on < 1f) {
            float sw = Ui.dpf(2);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(sw);
            p.setColor(Ui.alpha(Ui.text2(), (1f - on) * 0.9f));
            r.inset(sw / 2f, sw / 2f);
            c.drawRoundRect(r, r.height() / 2f, r.height() / 2f, p);
            r.inset(-sw / 2f, -sw / 2f);
            p.setStyle(Paint.Style.FILL);
        }
        if (on > 0f) {
            p.setColor(0xFFFFFFFF);
            p.setShader(energy(r.left, r.top, r.right, r.bottom));
            p.setAlpha(Math.round(255 * on));
            c.drawRoundRect(r, th / 2f, th / 2f, p);
            p.setShader(null);
        }
        float cx = left + th / 2f + (tw - th) * on, cy = h / 2f;
        float rad = Ui.lerp(Ui.lerp(Ui.dpf(8), Ui.dpf(12), on), Ui.dpf(14), pr);
        p.setColor(Ui.mix(Ui.text2() | 0xFF000000, 0xFFFFFFFF, on));
        c.drawCircle(cx, cy, rad, p);
        if (on > 0.55f) Icons.draw(c, Icons.CHECK, cx, cy, rad * 1.25f, Ui.alpha(0xFF3F5FD8, (on - 0.55f) / 0.45f));
    }

    /**
     * M3 Expressive slider: thick two-part track split by a bar handle that thins under the finger, the played part
     * carrying the energy gradient and a stop dot closing the other end.
     */
    static void drawSlider(Canvas c, float left, float right, float cy, float value, float press,
                           float track, float handle, int rest, int handleColor) {
        drawSlider(c, left, right, cy, value, press, track, handle, rest, handleColor, GFx.BLUE);
    }

    static void drawSlider(Canvas c, float left, float right, float cy, float value, float press,
                           float track, float handle, int rest, int handleColor, int hue) {
        float v = Ui.clamp(value, 0f, 1f), pr = Ui.clamp(press, 0f, 1f);
        float x = left + (right - left) * v;
        float hw = Ui.lerp(Ui.dpf(4), Ui.dpf(2), pr), gap = hw / 2f + Ui.dpf(5);
        float outer = track / 2f, inner = Math.min(outer, Ui.dpf(3));
        p.setStyle(Paint.Style.FILL);
        p.setShader(null);
        if (x - gap > left + 1f) {
            r.set(left, cy - track / 2f, x - gap, cy + track / 2f);
            p.setColor(0xFFFFFFFF);
            p.setShader(GFx.shader(hue, left, 0, right, track));
            half(c, outer, inner);
            p.setShader(null);
        }
        if (right > x + gap + 1f) {
            r.set(x + gap, cy - track / 2f, right, cy + track / 2f);
            p.setColor(rest);
            half(c, inner, outer);
            if (right - x - gap > track) {
                p.setColor(handleColor);
                c.drawCircle(right - track / 2f, cy, Ui.dpf(2), p);
            }
        }
        r.set(x - hw / 2f, cy - handle / 2f, x + hw / 2f, cy + handle / 2f);
        p.setColor(handleColor);
        c.drawRoundRect(r, hw / 2f, hw / 2f, p);
    }

    private static void half(Canvas c, float startRadius, float endRadius) {
        path.reset();
        path.addRoundRect(r, new float[]{startRadius, startRadius, endRadius, endRadius, endRadius, endRadius, startRadius, startRadius},
                Path.Direction.CW);
        c.drawPath(path, p);
    }
}
