package com.oneuibook.prism;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.RecordingCanvas;
import android.graphics.RectF;
import android.graphics.RenderEffect;
import android.graphics.RenderNode;
import android.graphics.Shader;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.MotionEvent;
import android.view.View;

/** Fixed top chrome: progressive blur under the status bar, collapsing small title, glass buttons. */
final class Header extends View {
    interface Listener {
        void onHeaderButton(int icon, RectF anchor);
        void onBack();
        /** G style: a tab of the row under the app's name. */
        default void onTab(int index, boolean reselect) {}
        default void onSidebar() {}
    }

    private final Glass.Backdrop backdrop;
    private Listener listener;
    private final Glass.Surface pillGlass = new Glass.Surface();
    private final Glass.Surface backGlass = new Glass.Surface();
    private final RenderNode blurNode = new RenderNode("header-blur");
    private final Paint mask = new Paint();
    private final Paint wash = new Paint();
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final TextPaint titlePaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);

    private String title = "";
    private int[] icons = {Icons.QUEUE, Icons.PROFILE};
    private boolean back;
    float titleAlpha, blurAlpha;
    private float contentAlpha = 1f;
    boolean onDarkContent;
    /** The page's own background (an album's colour); 0 = the app's. */
    int stage;

    final RectF pill = new RectF(), backRect = new RectF();
    private int pressed = -1; // index into icons, or 99 for back
    private final Ui.Spring press = new Ui.Spring(700f, 0.9f, 0.002f);

    Header(Context c, Glass.Backdrop backdrop) {
        super(c);
        this.backdrop = backdrop;
        titlePaint.setTypeface(Ui.bold);
        titlePaint.setTextSize(Ui.sp(17));
        mask.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
        pillGlass.blurDp = 10;
        pillGlass.refractDp = 15;
        pillGlass.edgeDp = 20;
        pillGlass.outerRefractDp = 11;
        pillGlass.vibrance = 1.35f;
        pillGlass.rim = 0.32f;
        pillGlass.shadowAlpha = 0.07f;
        backGlass.blurDp = 10;
        backGlass.refractDp = 6;
        backGlass.edgeDp = 12;
        backGlass.rim = 0.25f;
        backGlass.shadowAlpha = 0.07f;
        press.onUpdate = this::invalidate;
        morph.onUpdate = this::invalidate;
        backP.onUpdate = this::invalidate;
        morph.snap(1f);
    }

    void setListener(Listener l) { listener = l; }

    // ---- G style: the name and the tabs of a tab's page (OneHeader), this view's own back button and title on an opened one ----
    private OneHeader tabsRow;
    OneHeader one() {
        if (tabsRow == null) {
            Context c = getContext();
            tabsRow = new OneHeader(this, backdrop, c.getString(R.string.app_name), new String[]{c.getString(R.string.tab_home),
                    c.getString(R.string.tab_explore), c.getString(R.string.tab_library), c.getString(R.string.tab_settings)});
        }
        return tabsRow;
    }

    /** 1 = a tab's own page is in front, 0 = one opened from it (or the search). */
    private float root = 1f;
    private boolean rootWanted = true;
    private android.animation.ValueAnimator rootAnim;
    private static final long COMES_MS = 400, GOES_MS = 350;

    void setRoot(boolean on) {
        boolean going = rootAnim != null && rootAnim.isRunning();
        if (on == rootWanted && configured && (going || root == (on ? 1f : 0f))) return;
        rootWanted = on;
        if (rootAnim != null) rootAnim.cancel();
        if (!configured || !isShown()) { root = on ? 1f : 0f; invalidate(); return; }
        rootAnim = Ui.animate(root, on ? 1f : 0f, on ? GOES_MS : COMES_MS, on ? One.QUICK : One.COMING, a -> { root = (float) a.getAnimatedValue(); invalidate(); });
    }

    /** The back gesture has uncovered this much of the tab's page. */
    void followRoot(float way) {
        if (rootAnim != null) rootAnim.cancel();
        root = way;
        rootWanted = way >= 1f;
        invalidate();
    }

    void setPageOffset(float px) { if (one().setOffset(px)) invalidate(); }

    private final android.graphics.Paint topWash = new android.graphics.Paint();
    private int topWashKey;

    private void drawOne(Canvas c) {
        int w = getWidth();
        int ink = Ui.text();
        float surface = Ui.lerp(Ui.clamp(blurAlpha * 1.45f, 0f, 1f), One.glassSeen(one().part()), root);
        drawTopWash(c, w, Ui.lerp(blurAlpha, one().part(), root));
        if (contentAlpha <= 0.01f) return;
        one().draw(c, w, pill.isEmpty() ? w : pill.left, Ui.clamp((root - 0.6f) / 0.4f, 0f, 1f) * contentAlpha, 1f - root, this);
        float bp = backP.value, seen = 1f - root;
        drawBack(bp, surface, c, ink);
        float x = Ui.lerp(Ui.dpf(One.TITLE_START), backRect.right + Ui.dpf(6), Ui.clamp(bp, 0f, 1f));
        float keep = titleAlpha;
        titleAlpha *= seen;
        drawTitle(ink, bp, w, x, c);
        titleAlpha = keep;
        drawActionPill(surface, c, ink);
    }

    /** The page's colour behind the clock, so a cover that runs up there does not hide it. */
    private void drawTopWash(Canvas c, int w, float a) {
        if (a <= 0.01f) return;
        int h = Ui.statusInset + Ui.dp(One.BAR_DOWN + One.BAR);
        int key = 31 * h + pageBg();
        if (key != topWashKey) {
            topWashKey = key;
            topWash.setShader(new LinearGradient(0, 0, 0, h, new int[]{Ui.alpha(pageBg(), 0.92f), Ui.alpha(pageBg(), 0.6f), Ui.alpha(pageBg(), 0f)},
                    new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
        }
        topWash.setAlpha(Math.round(255 * Math.min(1f, a)));
        c.drawRect(0, 0, w, h, topWash);
    }

    // ---- morph between pages: pill reshapes (2 icons <-> 1 <-> none), back button pops in/out ----
    private int[] prevIcons = new int[0];
    private final RectF fromPill = new RectF(), drawn = new RectF();
    private final Ui.Spring morph = new Ui.Spring(340f, 0.74f, 0.002f);
    private final Ui.Spring backP = new Ui.Spring(420f, 0.72f, 0.002f);
    private boolean configured;

    void configure(String t, int[] ic, boolean b) {
        title = t == null ? "" : t;
        int[] next = ic == null ? new int[0] : ic;
        if (!java.util.Arrays.equals(next, icons)) {
            prevIcons = icons;
            fromPill.set(drawn);
            icons = next;
            if (configured) { morph.snap(0f); morph.to(1f); } else morph.snap(1f);
        }
        if (b != back || !configured) {
            back = b;
            if (configured) backP.to(b ? 1f : 0f); else backP.snap(b ? 1f : 0f);
        }
        configured = true;
        invalidate();
    }

    // ---- fold / unfold / rotate: the pill reshapes from where it was on the previous screen ----
    private float[] pendingFrom;

    /** Pill position across an activity re-creation: x as a screen fraction, y in px (the top inset doesn't change). */
    float[] snapshot() {
        float W = Math.max(1, getWidth());
        if (drawn.width() < 1) return null;
        return new float[]{drawn.left / W, drawn.top, drawn.right / W, drawn.bottom};
    }

    void morphFrom(float[] g) {
        if (g == null || g.length < 4) return;
        pendingFrom = g;
        invalidate();
    }

    private void startPendingMorph() {
        if (pendingFrom == null || getWidth() <= 0 || icons.length == 0) return;
        float W = getWidth();
        fromPill.set(pendingFrom[0] * W, pendingFrom[1], pendingFrom[2] * W, pendingFrom[3]);
        pendingFrom = null;
        prevIcons = icons;          // the same icons fold away and come back laid out for the new shape
        morph.snap(0f);
        morph.to(1f);
    }

    void setScroll(float titleA, float blurA) {
        if (Math.abs(titleA - titleAlpha) < 0.003f && Math.abs(blurA - blurAlpha) < 0.003f) return;
        titleAlpha = titleA;
        blurAlpha = blurA;
        invalidate();
    }

    void setContentAlpha(float a) { contentAlpha = a; invalidate(); }

    private RenderEffect blurFx;
    private final float[] blurOff = new float[2], blurAbsA = new float[2], blurAbsB = new float[2];
    private long lastHeaderBlurVer = -1L;
    private int lastHeaderBlurW, lastHeaderBlurH;
    private float lastHeaderOffX, lastHeaderOffY;
    private LinearGradient fallbackGrad;
    private int fbH = -1, fbBg = 0;
    private float fbAlpha = -1f;

    void invalidateGlassCaches() {
        blurFx = null;
        lastHeaderBlurVer = -1L;
        pillGlass.invalidateCache();
        if (tabsRow != null) tabsRow.invalidateGlass();
        backGlass.invalidateCache();
        invalidate();
    }
    private LinearGradient washGrad, maskGrad;
    private int washW, washH, washBg, maskW, maskH;
    private float maskAlpha = -1f;

    /** True while any of the header's own springs is moving (it must redraw even if the page is idle). */
    boolean animating() { return morph.running || backP.running || press.running; }

    private boolean pillHidden;
    boolean vertical;
    private boolean backOnRight;
    private float touchX, touchY;

    /** While a menu grows out of the pill, the menu *is* the pill: hide the original. */
    void setPillHidden(boolean h) { pillHidden = h; invalidate(); }

    private int pageBg() { return stage != 0 ? stage : Ui.bg(); }

    void setStage(int color) {
        if (stage == color) return;
        stage = color;
        invalidate();
    }

    int barBottom() { return Ui.statusInset + Ui.dp(Ui.oneChrome() ? One.BAR_DOWN + One.BAR : 60); }

    @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w > 0 && h > 0) layoutRects();
    }

    /** Right-hand header pill bounds in root coordinates (ensuring layout is up to date). */
    RectF pillInRoot() {
        layoutRects();
        float[] o = Glass.abs(this);
        RectF a = new RectF(pill);
        a.offset(o[0], o[1]);
        return a;
    }

    private void layoutOneRects() {
        vertical = backOnRight = false;
        float top = Ui.statusInset + Ui.dpf(One.BAR_DOWN), h = Ui.dpf(One.BAR), right = getWidth() - Ui.dpf(One.SIDE);
        pill.set(right - Math.max(h, icons.length * Ui.dpf(One.ACTION)), top, right, top + h);
        if (icons.length == 0) pill.setEmpty();
        backRect.set(Ui.dpf(One.SIDE), top, Ui.dpf(One.SIDE) + h, top + h);
    }

    private void layoutRects() {
        if (Ui.oneChrome()) { layoutOneRects(); return; }
        float top = Ui.statusInset + Ui.dpf(14);
        int rw = getRootView().getWidth() > 0 ? getRootView().getWidth() : Ui.screenW;
        int rh = getRootView().getHeight() > 0 ? getRootView().getHeight() : Ui.screenH;
        boolean rail = Dock.railFor(rw, rh);
        boolean coverRail = Dock.coverRailFor(rw, rh);
        vertical = rail && icons.length > 1;
        backOnRight = rail;
        // folded wide cover right-rail uses compact 54dp pills; unfolded foldable uses 60dp
        float h = Ui.dpf(coverRail ? 54 : (rail ? 60 : 46));
        float len = icons.length <= 1 ? h : Ui.dpf(coverRail ? 102 : (rail ? 112 : 100)) + (icons.length - 2) * Ui.dpf(rail ? 50 : 48);
        float right = getWidth() - Ui.dpf(coverRail ? 12 : (rail ? 20 : 16));
        if (vertical) pill.set(right - h, top, right, top + len);
        else pill.set(right - len, top, right, top + h);
        if (icons.length == 0) pill.setEmpty();
        if (backOnRight) {
            float backSize = h;
            float backTop = pill.isEmpty() ? top : (pill.bottom + Ui.dpf(10));
            backRect.set(right - backSize, backTop, right, backTop + backSize);
        } else {
            // Align backRect vertically dead-centre with the 46dp header pill row
            backRect.set(Ui.dpf(16), top + Ui.dpf(1), Ui.dpf(16) + Ui.dpf(44), top + Ui.dpf(45));
        }
    }

    @Override protected void onDraw(Canvas c) {
        layoutRects();
        if (pendingFrom != null) startPendingMorph();
        if (Ui.oneChrome()) { drawOne(c); return; }
        int w = getWidth(), h = getHeight();
        int blurH = Math.min(h, barBottom() + Ui.dp(28));
        // progressive blur strip
        drawProgressiveBlur(c, w, blurH);
        if (contentAlpha <= 0.01f) return;
        int textColor = Ui.text();
        // G style (One UI 8.5/9.0): top icons are borderless at scroll 0 and float inside frosted pills once scrolled
        float gScrollSurface = (Ui.gStyle && !vertical) ? Ui.clamp(blurAlpha * 1.45f, 0f, 1f) : 1f;
        float backSurface = backOnRight ? 1f : gScrollSurface;
        // back button: on foldable right-rail sits inside the safe area directly below the top-right pill
        float bp = backP.value;
        float titleX = backOnRight
                ? Ui.dpf(Ui.gStyle ? 22 : 16)
                : Ui.lerp(Ui.dpf(Ui.gStyle ? 22 : 16), backRect.right + Ui.dpf(Ui.gStyle ? 6 : 12), Ui.clamp(bp, 0f, 1f));
        drawBack(bp, backSurface, c, textColor);
        // small title (20sp Bold in G style collapsed header / sub-page bar)
        drawTitle(textColor, bp, w, titleX, c);
        // pill action buttons: in G style, borderless icons at top -> floating frosted pill on scroll
        drawActionPill(gScrollSurface, c, textColor);
    }

    private void drawProgressiveBlur(Canvas c, int w, int blurH) {
        // Item 10: skip progressive blur on solid E-style (Page draws tonal scrim), check hasDisplayList(), and pad below blurH to eliminate CLAMP smear seam
        if (Ui.eStyle || blurAlpha <= 0.01f) return;
        if (c.isHardwareAccelerated() && backdrop.recorded && backdrop.node.hasDisplayList() && Ui.glass) {
            int padB = (int) Math.ceil(Ui.dpf(18f));
            int recH = blurH + padB;
            int sc = c.saveLayer(0, 0, w, blurH, null);
            blurNode.setPosition(0, 0, w, recH);
            if (blurFx == null) blurFx = RenderEffect.createBlurEffect(Ui.dpf(16), Ui.dpf(16), Shader.TileMode.CLAMP);
            blurNode.setRenderEffect(blurFx);
            Glass.offsetIn(this, backdrop, blurOff, blurAbsA, blurAbsB);
            boolean skipRec = blurNode.hasDisplayList()
                    && lastHeaderBlurVer == backdrop.version
                    && lastHeaderBlurW == w && lastHeaderBlurH == recH
                    && Math.abs(lastHeaderOffX - blurOff[0]) < 0.5f && Math.abs(lastHeaderOffY - blurOff[1]) < 0.5f;
            if (!skipRec) {
                RecordingCanvas rc = blurNode.beginRecording(w, recH);
                try {
                    rc.translate(-blurOff[0], -blurOff[1]);
                    rc.drawRenderNode(backdrop.node);
                } finally { blurNode.endRecording(); }
                lastHeaderBlurVer = backdrop.version;
                lastHeaderBlurW = w; lastHeaderBlurH = recH;
                lastHeaderOffX = blurOff[0]; lastHeaderOffY = blurOff[1];
            }
            c.drawRenderNode(blurNode);
            int bg = onDarkContent ? 0xFF000000 : pageBg();
            if (washGrad == null || washW != w || washH != blurH || washBg != bg) {
                washW = w; washH = blurH; washBg = bg;
                washGrad = new LinearGradient(0, 0, 0, blurH, new int[]{Ui.alpha(bg, 0.72f), Ui.alpha(bg, 0.35f), Ui.alpha(bg, 0f)},
                        new float[]{0f, 0.55f, 1f}, Shader.TileMode.CLAMP);
            }
            wash.setShader(washGrad);
            c.drawRect(0, 0, w, blurH, wash);
            if (maskGrad == null || maskW != w || maskH != blurH || Math.abs(maskAlpha - blurAlpha) > 0.004f) {
                maskW = w; maskH = blurH; maskAlpha = blurAlpha;
                maskGrad = new LinearGradient(0, 0, 0, blurH, new int[]{Ui.alpha(0xFF000000, blurAlpha), Ui.alpha(0xFF000000, blurAlpha), 0},
                        new float[]{0f, 0.6f, 1f}, Shader.TileMode.CLAMP);
            }
            mask.setShader(maskGrad);
            c.drawRect(0, 0, w, blurH, mask);
            c.restoreToCount(sc);
        } else {
            int pbg = pageBg();
            if (fallbackGrad == null || fbH != blurH || fbBg != pbg || Math.abs(fbAlpha - blurAlpha) > 0.004f) {
                fbH = blurH; fbBg = pbg; fbAlpha = blurAlpha;
                fallbackGrad = new LinearGradient(0, 0, 0, blurH, new int[]{Ui.alpha(pbg, 0.95f * blurAlpha), Ui.alpha(pbg, 0f)},
                        null, Shader.TileMode.CLAMP);
            }
            wash.setShader(fallbackGrad);
            c.drawRect(0, 0, w, blurH, wash);
        }
    }

    private void drawBack(float bp, float backSurface, Canvas c, int textColor) {
        if (bp > 0.01f) {
            float s = Ui.lerp(0.35f, 1f, bp), ba = Ui.clamp(bp, 0f, 1f) * contentAlpha;
            float gs = Ui.gStyle ? Ui.lerp(0.92f, 1f, backSurface) : 1f;
            RectF br = tmpRect;
            br.set(backRect.centerX() - backRect.width() / 2f * s * gs, backRect.centerY() - backRect.height() / 2f * s * gs,
                    backRect.centerX() + backRect.width() / 2f * s * gs, backRect.centerY() + backRect.height() / 2f * s * gs);
            if (!Ui.gStyle || backSurface > 0.02f) {
                backGlass.shapes(br, br.height() / 2f, null, 0, null, 0);
                backGlass.alpha = ba * backSurface;
                backGlass.tint = Ui.barTint();
                backGlass.blurDp = Ui.gStyle ? 22f : Ui.barBlur();
                backGlass.shadowAlpha = Ui.gStyle ? 0.14f : 0.07f;
                backGlass.draw(c, this, backdrop);
            }
            Icons.draw(c, Icons.BACK, br.centerX() - Ui.dpf(1), br.centerY(), Ui.dpf(Ui.gStyle ? 24 : 22) * s, Ui.alpha(textColor, ba));
            if (pressed == 99) {
                fill.setColor(Ui.alpha(Ui.pressed(), press.value));
                c.drawOval(br, fill);
            }
        }
    }

    private void drawTitle(int textColor, float bp, int w, float titleX, Canvas c) {
        if (titleAlpha > 0.01f && title.length() > 0) {
            titlePaint.setColor(Ui.alpha(textColor, titleAlpha * contentAlpha));
            int rw = getRootView().getWidth() > 0 ? getRootView().getWidth() : Ui.screenW;
            int rh = getRootView().getHeight() > 0 ? getRootView().getHeight() : Ui.screenH;
            boolean onTablet = Dock.tabletFor(rw, rh) && !Ui.oneChrome();
            float rightBound = !pill.isEmpty() ? pill.left - Ui.dpf(12)
                    : (backOnRight && bp > 0.01f ? backRect.left - Ui.dpf(12) : w - Ui.dpf(16));
            if (onTablet) {
                // Keep header title cleanly to the left of the centred tablet top tab pill (zero overlap!)
                float maxTabLeft = Math.max(titleX + Ui.dpf(80), (w - Math.min(rw * 0.42f, Ui.dpf(440)) - Ui.dpf(92)) / 2f - Ui.dpf(10));
                rightBound = Math.min(rightBound, maxTabLeft);
            }
            float avail = Math.max(Ui.dpf(40), rightBound - titleX);
            float rowCy = backOnRight ? (Ui.statusInset + Ui.dpf(37)) : (pill.isEmpty() ? backRect.centerY() : pill.centerY());
            // long names get smaller before anything is cut off
            float ts = Ui.gStyle ? (onTablet ? 18f : 20f) : 17f;
            titlePaint.setTextSize(Ui.sp(ts));
            while (ts > 13f && titlePaint.measureText(title) > avail) { ts -= 1f; titlePaint.setTextSize(Ui.sp(ts)); }
            CharSequence t = TextUtils.ellipsize(title, titlePaint, avail, TextUtils.TruncateAt.END);
            float baseline = rowCy + titlePaint.getTextSize() * 0.36f;
            c.drawText(t, 0, t.length(), titleX, baseline - Ui.dpf(3) * (1f - titleAlpha), titlePaint);
        }
    }

    private void drawActionPill(float gScrollSurface, Canvas c, int textColor) {
        float k = morph.value;
        RectF from = fromPill.isEmpty() ? pointAt(pill.isEmpty() ? fromPill : pill) : fromPill;
        RectF to = pill.isEmpty() ? pointAt(fromPill) : pill;
        drawn.set(Ui.lerp(from.left, to.left, k), Ui.lerp(from.top, to.top, k), Ui.lerp(from.right, to.right, k), Ui.lerp(from.bottom, to.bottom, k));
        float pillA = pill.isEmpty() ? 1f - Ui.clamp(k, 0f, 1f) : (fromPill.isEmpty() ? Ui.clamp(k * 1.5f, 0f, 1f) : 1f);
        if (drawn.width() > 1 && pillA > 0.01f && !pillHidden) {
            float surfaceA = gScrollSurface;
            pillGlass.shapes(drawn, Math.min(drawn.width(), drawn.height()) / 2f, null, 0, null, 0);
            pillGlass.alpha = contentAlpha * pillA * surfaceA;
            pillGlass.tint = Ui.barTint();
            pillGlass.blurDp = Ui.gStyle ? 22f : Ui.barBlur();
            pillGlass.shadowAlpha = Ui.gStyle ? 0.14f : 0.07f;
            // E style: the header only lights up under the finger
            pillGlass.energy = Ui.eStyle ? 0.55f * (pressed >= 0 && pressed < SIDE_BUTTON ? press.value : 0f) : 0f;
            // pressing the pill makes it glow white under the finger before the menu drops out of it
            pillGlass.pressX = touchX; pillGlass.pressY = touchY;
            pillGlass.pressR = Ui.dpf(40);
            pillGlass.pressAmt = pressed >= 0 && pressed < SIDE_BUTTON ? press.value : 0f;
            if (pillGlass.alpha > 0.02f) pillGlass.draw(c, this, backdrop);
            // outgoing icons shrink away during the first half, incoming ones pop in during the second
            if (k < 0.5f && prevIcons.length > 0) drawIcons(c, prevIcons, drawn, 1f - k * 2f, textColor);
            float inA = prevIcons.length == 0 && fromPill.isEmpty() ? Ui.clamp(k, 0f, 1f) : Ui.clamp(k * 2f - 1f, 0f, 1f);
            drawIcons(c, icons, drawn, inA, textColor);
        }
    }

    private final RectF tmpRect = new RectF(), pointRect = new RectF();

    private RectF pointAt(RectF r) {
        pointRect.set(r.centerX(), r.centerY(), r.centerX(), r.centerY());
        return pointRect;
    }

    /** The pill's icons, laid out in {@code box} (any canvas), for a menu that grows out of the pill. */
    void drawGlyphs(Canvas c, RectF box, float a) {
        float keep = contentAlpha;
        contentAlpha = 1f;
        int pr = pressed;
        pressed = -1;
        drawIcons(c, icons, box, a, Ui.text());
        pressed = pr;
        contentAlpha = keep;
    }

    private void drawIcons(Canvas c, int[] set, RectF box, float a, int textColor) {
        if (a <= 0.01f) return;
        int n = set.length;
        boolean vert = box.height() > box.width() * 1.2f;
        float s = 0.6f + 0.4f * a;
        {
            for (int i = 0; i < n; i++) {
                float along = n == 1 ? 0.5f : (i * 2 + 1) / (2f * n);
                float nudge = Ui.oneChrome() ? 0f : i == 0 && n > 1 ? Ui.dpf(3) : (i == n - 1 && n > 1 ? -Ui.dpf(3) : 0f);
                float cx = vert ? box.centerX() : box.left + box.width() * along + nudge;
                float cy = vert ? box.top + box.height() * along + nudge : box.centerY();
                boolean one = Ui.oneChrome();
                if (one && pressed == i && press.value > 0.01f) {
                    fill.setColor(Ui.alpha(One.press(), press.value * a));
                    c.drawCircle(cx, cy, Ui.dpf(21), fill);
                }
                if (!one && pressed == i && press.value > 0.01f && !Glass.shadersOk) {
                    fill.setColor(Ui.alpha(Ui.pressed(), press.value));
                    float r = Math.min(pill.width(), pill.height()) / 2f - Ui.dpf(3);
                    c.drawCircle(cx, cy, r, fill);
                }
                Icons.draw(c, set[i], cx, cy, Ui.dpf(one ? 24 : set[i] == Icons.PROFILE ? 27 : 25) * s * (one && pressed == i ? 1f - 0.04f * press.value : 1f), Ui.alpha(textColor, contentAlpha * a));
            }
        }
    }

    private static final int SIDE_BUTTON = 98;

    private int hit(float x, float y) {
        if (Ui.oneChrome() && root > 0.9f && one().part() < 0.5f && one().sideRect.contains(x, y)) return SIDE_BUTTON;
        if (back && x >= backRect.left - Ui.dpf(8) && x <= backRect.right + Ui.dpf(8)
                && y >= backRect.top - Ui.dpf(8) && y <= backRect.bottom + Ui.dpf(8)) return 99;
        if (!pill.isEmpty() && x >= pill.left - Ui.dpf(6) && y >= pill.top - Ui.dpf(6) && y <= pill.bottom + Ui.dpf(6)) {
            int n = icons.length;
            int i = vertical ? (int) ((y - pill.top) / (pill.height() / n)) : (int) ((x - pill.left) / (pill.width() / n));
            return Math.max(0, Math.min(n - 1, i));
        }
        return -1;
    }

    private boolean onTabs;

    private boolean touchTabs(MotionEvent e) {
        int act = e.getActionMasked();
        if (act == MotionEvent.ACTION_MOVE) one().move(e.getX(), android.view.ViewConfiguration.get(getContext()).getScaledTouchSlop());
        else if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
            int i = one().up(e.getX(), e.getY(), act == MotionEvent.ACTION_UP);
            onTabs = false;
            if (i >= 0 && listener != null) { playSoundEffect(android.view.SoundEffectConstants.CLICK); listener.onTab(i, one().isOpen(i)); }
        }
        return true;
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (onTabs && e.getActionMasked() != MotionEvent.ACTION_DOWN) return touchTabs(e);
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (contentAlpha < 0.5f) return false;
                layoutRects();
                onTabs = false;
                if (Ui.oneChrome() && root > 0.9f && one().down(e.getX(), e.getY())) return onTabs = true;
                pressed = hit(e.getX(), e.getY());
                if (pressed < 0) return false;
                touchX = e.getX(); touchY = e.getY();
                press.to(1f);
                return true;
            case MotionEvent.ACTION_UP: {
                int p = pressed;
                press.to(0f);
                if (p >= 0 && hit(e.getX(), e.getY()) == p && listener != null) {
                    if (p == SIDE_BUTTON) listener.onSidebar();
                    else if (p == 99) listener.onBack();
                    else {
                        float[] o = Glass.abs(this);
                        RectF a = new RectF(pill);
                        a.offset(o[0], o[1]);
                        listener.onHeaderButton(icons[p], a);
                    }
                }
                return true;
            }
            case MotionEvent.ACTION_CANCEL:
                press.to(0f);
                return true;
        }
        return pressed >= 0;
    }
}
