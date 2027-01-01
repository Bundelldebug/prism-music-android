package com.oneuibook.prism;

import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RectF;
import android.graphics.Shader;
import android.text.TextPaint;
import android.view.View;

/**
 * The G style's top chrome over a tab's page, drawn for {@link Header}: the app's name and, under it, the tabs as words
 * with a pill round the open one. As the page scrolls the name goes up with it and the tab row draws in to a pill of glass
 * beside the actions. Adapted from OneMusic's FloatingHeader and TabPillStrip (GPL-3.0) - see NOTICE.md.
 */
final class OneHeader {
    private static final float WORD = 15, WORD_SIDE = 15, WORD_LEAST = 48, PILL = 40, FADE = 52, HEAVIER = 0.035f;
    private static final float PRESSED = 0.95f;
    private static final long PRESS_IN_MS = 100, PRESS_MS = 250, RELEASE_MS = 350;

    private final Header host;
    private final Glass.Backdrop backdrop;
    private final Glass.Surface plate = new Glass.Surface();
    private final TextPaint name = new TextPaint(Paint.ANTI_ALIAS_FLAG), word = new TextPaint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG), fadeP = new Paint();
    private final RectF bar = new RectF(), strip = new RectF(), shape = new RectF();
    private final String app;
    private final String[] labels;
    private final float[] lefts, widths;
    /** How open each tab is, 0..1; together 1. */
    private final float[] open;
    private float wordsW;
    /** How far the row is scrolled, and where a finger has pulled it. */
    private float scrolled;
    private float offset;

    // the word under the finger
    private int pressed = -1;
    private boolean held;
    private float depth = 1f, shade;
    private ValueAnimator shrinking, tinting;

    OneHeader(Header host, Glass.Backdrop backdrop, String app, String[] labels) {
        this.host = host;
        this.backdrop = backdrop;
        this.app = app;
        this.labels = labels;
        lefts = new float[labels.length];
        widths = new float[labels.length];
        open = new float[labels.length];
        open[0] = 1f;
        name.setTypeface(Ui.bold);
        name.setTextSize(Ui.sp(20));
        word.setTypeface(Ui.regular);
        word.setTextSize(Ui.sp(WORD));
        for (int i = 0; i < labels.length; i++) {
            lefts[i] = wordsW;
            widths[i] = Math.max(Ui.dpf(WORD_LEAST), word.measureText(labels[i]) + 2 * Ui.dpf(WORD_SIDE));
            wordsW += widths[i];
        }
        plate.blurDp = 22f;
        plate.shadowAlpha = 0.14f;
        fadeP.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_OUT));
    }

    /** The page under it is {@code px} from its top. */
    boolean setOffset(float px) {
        float to = Ui.clamp(px, 0f, One.closing());
        if (Math.abs(to - offset) < 0.25f) return false;
        offset = to;
        return true;
    }

    float part() { return offset / One.closing(); }

    /** On the way from one tab to another. */
    void between(int from, int to, float t) {
        for (int i = 0; i < open.length; i++) open[i] = (i == from ? 1f - t : 0f) + (i == to ? t : 0f);
        if (t >= 1f && !held) letGo();
        host.invalidate();
    }

    /** The sidebar's button before the name, where there is a sidebar. */
    boolean sidebar;
    final RectF sideRect = new RectF();

    private void place(float w, float actionsLeft) {
        float part = part(), drawn = One.drawnIn(part);
        float side = Ui.dpf(One.SIDE), inner = Ui.dpf(One.BAR_INNER), high = Ui.dpf(One.BAR);
        float hugged = Math.max(0, Math.min(actionsLeft - Ui.dpf(One.BAR_GAP) - side, wordsW + 2 * inner));
        float left = side * drawn, top = Ui.statusInset + Ui.dpf(One.BAR_DOWN) + One.closing() - offset;
        bar.set(left, top, left + Ui.lerp(w, hugged, drawn), top + high);
        strip.set(bar.left + inner * drawn, bar.top, bar.right - inner * drawn, bar.bottom);
        // the first word lines up with the app's name while the row is open
        room = Ui.dpf(One.TITLE_START - WORD_SIDE) * (1f - drawn);
        float centre = 0f;
        for (int i = 0; i < open.length; i++) centre += open[i] * (lefts[i] + widths[i] / 2f);
        float most = Math.max(0f, wordsW + 2 * room - strip.width());
        scrolled = Ui.clamp(centre + room - strip.width() / 2f + pulled, 0f, most);
    }

    private float room;
    /** A finger has moved the row by this much from where the open tab is in the middle. */
    private float pulled;

    private float wordLeft(int i) { return strip.left + room + lefts[i] - scrolled; }

    /** {@code seen}: 1 = this page is in front, 0 = another lies over it. */
    void draw(Canvas c, int w, float actionsLeft, float seen, float aside, View view) {
        place(w, actionsLeft);
        if (seen <= 0.01f) return;
        int save = c.save();
        c.translate(-w * 0.33f * aside, 0);
        float glass = One.glassSeen(part()) * seen;
        if (glass > 0.01f) {
            plate.shapes(bar, bar.height() / 2f, null, 0, null, 0);
            plate.alpha = glass;
            plate.tint = Ui.barTint();
            plate.draw(c, view, backdrop);
        }
        float nameA = One.nameSeen(part()) * seen;
        float x = Ui.dpf(One.TITLE_START);
        float mid = Ui.statusInset + Ui.dpf(One.TITLE_TOP + (One.TITLE_ROW - One.TITLE_TOP) / 2f) - offset;
        sideRect.setEmpty();
        if (sidebar) {
            sideRect.set(Ui.dpf(One.SIDE), mid - Ui.dpf(One.BAR / 2f), Ui.dpf(One.SIDE + One.ACTION), mid + Ui.dpf(One.BAR / 2f));
            Icons.draw(c, Icons.SIDEBAR, sideRect.centerX(), mid, Ui.dpf(24), Ui.alpha(Ui.text(), nameA));
            x = sideRect.right + Ui.dpf(8);
        }
        if (nameA > 0.01f) {
            name.setColor(Ui.alpha(Ui.text(), nameA));
            c.drawText(app, x, mid + name.getTextSize() * 0.36f, name);
        }
        drawWords(c, seen);
        c.restoreToCount(save);
    }

    private void drawWords(Canvas c, float seen) {
        float most = Math.max(0f, wordsW + 2 * room - strip.width());
        boolean fades = most > 0.5f;
        int save = fades ? c.saveLayer(strip, null) : c.save();
        c.clipRect(strip);
        float pillL = 0, pillR = 0;
        for (int i = 0; i < open.length; i++) {
            pillL += open[i] * wordLeft(i);
            pillR += open[i] * (wordLeft(i) + widths[i]);
        }
        boolean own = pressed < 0 || open[pressed] >= 1f;
        drawPill(c, pillL, pillR, own ? depth : 1f, seen);
        if (!own) drawPill(c, wordLeft(pressed), wordLeft(pressed) + widths[pressed], depth, shade * seen);
        word.setStyle(Paint.Style.FILL_AND_STROKE);
        for (int i = 0; i < labels.length; i++) {
            float l = wordLeft(i);
            if (l > strip.right || l + widths[i] < strip.left) continue;
            word.setStrokeWidth(word.getTextSize() * HEAVIER * open[i]);
            word.setColor(Ui.alpha(Ui.mix(Ui.text2(), Ui.text(), open[i]), seen));
            float tw = word.measureText(labels[i]);
            c.drawText(labels[i], l + (widths[i] - tw) / 2f, strip.centerY() + word.getTextSize() * 0.35f, word);
        }
        if (fades) {
            float fade = Math.min(Ui.dpf(FADE), strip.width() / 2f);
            drawFade(c, strip.left, fade, Ui.clamp(scrolled / fade, 0f, 1f));
            drawFade(c, strip.right, -fade, Ui.clamp((most - scrolled) / fade, 0f, 1f));
        }
        c.restoreToCount(save);
    }

    private final LinearGradient fadeG = new LinearGradient(0, 0, 1, 0, 0xFF000000, 0, Shader.TileMode.CLAMP);
    private final Matrix fadeM = new Matrix();

    /** The words dissolve towards the row's end where it goes on. */
    private void drawFade(Canvas c, float from, float length, float strength) {
        if (strength <= 0.01f) return;
        fadeM.setScale(length, 1f);
        fadeM.postTranslate(from, 0);
        fadeG.setLocalMatrix(fadeM);
        fadeP.setShader(fadeG);
        fadeP.setAlpha(Math.round(255 * strength));
        c.drawRect(Math.min(from, from + length), strip.top, Math.max(from, from + length), strip.bottom, fadeP);
    }

    private void drawPill(Canvas c, float l, float r, float scale, float alpha) {
        float h = Ui.dpf(PILL);
        shape.set(l, strip.centerY() - h / 2f, r, strip.centerY() + h / 2f);
        shape.inset(shape.width() * (1f - scale) / 2f, h * (1f - scale) / 2f);
        fill.setColor(Ui.alpha(One.selected(), alpha));
        c.drawRoundRect(shape, shape.height() / 2f, shape.height() / 2f, fill);
    }

    // ---- touch ----
    private float downX, pulledAt;
    private boolean pulling;

    int tabAt(float x, float y) {
        if (!strip.contains(x, y) && !(y >= bar.top - Ui.dpf(4) && y <= bar.bottom + Ui.dpf(4) && x >= strip.left && x <= strip.right)) return -1;
        for (int i = 0; i < labels.length; i++) if (x >= wordLeft(i) && x < wordLeft(i) + widths[i]) return i;
        return -1;
    }

    /** Where tab {@code i} stands now, for what opens from it and for a screen reader. */
    RectF tabRect(int i) { return new RectF(wordLeft(i), strip.top, wordLeft(i) + widths[i], strip.bottom); }

    boolean down(float x, float y) {
        int i = tabAt(x, y);
        if (i < 0) return false;
        downX = x;
        pulledAt = pulled;
        pulling = false;
        press(i);
        return true;
    }

    void move(float x, float slop) {
        if (!pulling && Math.abs(x - downX) > slop && wordsW + 2 * room > strip.width()) {
            pulling = true;
            release(false);
        }
        if (pulling) {
            pulled = pulledAt - (x - downX);
            host.invalidate();
        }
    }

    /** The finger is up; the tab it tapped, or -1. */
    int up(float x, float y, boolean counts) {
        int i = pulling || !counts ? -1 : tabAt(x, y);
        boolean tapped = i >= 0 && i == pressed;
        release(tapped);
        pulling = false;
        if (tapped && pulled != 0f) {
            float from = pulled;
            Ui.animate(1f, 0f, PRESS_MS, One.QUICK, a -> { pulled = from * (float) a.getAnimatedValue(); host.invalidate(); });
        }
        return tapped ? i : -1;
    }

    private void press(int i) {
        pressed = i;
        held = true;
        depth = 1f;
        shade = open[i] >= 1f ? 1f : 0f;
        shrink(PRESSED, PRESS_MS);
        if (tinting != null) tinting.cancel();
        if (shade < 1f) tinting = Ui.animate(0f, 1f, PRESS_IN_MS, null, a -> { shade = (float) a.getAnimatedValue(); host.invalidate(); });
    }

    private void release(boolean tapped) {
        if (!held) return;
        held = false;
        if (!tapped && pressed >= 0 && open[pressed] < 1f) { letGo(); return; }
        shrink(1f, RELEASE_MS);
    }

    private void letGo() {
        if (pressed < 0) return;
        pressed = -1;
        if (shrinking != null) shrinking.cancel();
        if (tinting != null) tinting.cancel();
        depth = 1f;
        shade = 0f;
        host.invalidate();
    }

    private void shrink(float to, long ms) {
        if (shrinking != null) shrinking.cancel();
        shrinking = Ui.animate(depth, to, ms, One.QUICK, a -> { depth = (float) a.getAnimatedValue(); host.invalidate(); });
    }

    String label(int i) { return labels[i]; }
    int count() { return labels.length; }
    boolean isOpen(int i) { return open[i] > 0.5f; }
    void invalidateGlass() { plate.invalidateCache(); }
}
