package com.oneuibook.prism;

import android.graphics.Canvas;
import android.graphics.RectF;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;

/** glass context menu that grows out of the pill/button that opened it and shrinks back into it. */
final class GlassMenu extends FrameLayout {
    static final class Entry {
        final String title;
        final int icon;
        final boolean checked;
        final Runnable run;
        boolean checkable;
        /** Rich menu only: second line under the title, and a thin line above this row (new group). */
        String subtitle;
        boolean separatorBefore;

        Entry sub(String s) { subtitle = s; return this; }
        Entry group() { separatorBefore = true; return this; }

        Entry(String title, int icon, boolean checked, Runnable run) {
            this.title = title;
            this.icon = icon;
            this.checked = checked;
            this.run = run;
        }
    }

    private final MainActivity main;
    private final RectF anchor, target = new RectF(), cur = new RectF();
    private final Glass.Surface glass = new Glass.Surface();
    private final LinearLayout list;
    private final Ui.Spring p = new Ui.Spring(420f, 0.82f, 0.002f);
    private boolean closing;
    private final boolean dark;

    static GlassMenu show(MainActivity m, RectF anchor, List<Entry> entries) { return show(m, anchor, entries, false); }

    /** Sources currently hidden because a sheet/menu morphed out of them; callers must not reset their alpha. */
    private static final java.util.Set<View> HIDDEN_SOURCES = new java.util.HashSet<>();

    static boolean isSourceHidden(View v) { return v != null && HIDDEN_SOURCES.contains(v); }

    /** As {@link #sheet}, but {@code source} (the tapped button) disappears into the sheet and reappears when it closes. */
    static GlassMenu sheet(MainActivity m, RectF anchor, String title, List<Entry> entries, View source) {
        GlassMenu menu = new GlassMenu(m, anchor, entries, true, false);
        menu.sheet = true;
        menu.source = source;
        // the button itself is taken over by the drop: a copy of it sinks into the glass (see drawGlyph)
        sinkSourceButton(source);
        // long lists (e.g. 16 lyrics sources) scroll inside the sheet instead of running off the top of the screen
        if (menu.list.getChildCount() > 0) {
            android.widget.ScrollView sv = new android.widget.ScrollView(m);
            sv.setVerticalScrollBarEnabled(false);
            sv.setOverScrollMode(OVER_SCROLL_IF_CONTENT_SCROLLS);
            LinearLayout in = new LinearLayout(m);
            in.setOrientation(LinearLayout.VERTICAL);
            while (menu.list.getChildCount() > 0) {
                View ch = menu.list.getChildAt(0);
                ViewGroup.LayoutParams lp = ch.getLayoutParams();
                menu.list.removeViewAt(0);
                in.addView(ch, lp);
            }
            sv.addView(in, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            menu.list.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            menu.sheetScroll = sv;
        }
        TextView label = Ui.text(m, title, 17, Ui.semibold, Ui.text());
        label.setGravity(Gravity.CENTER);
        menu.list.addView(label, 0, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(52)));
        View grip = new View(m);
        grip.setBackground(Ui.round(Ui.text3(), 3));
        LinearLayout.LayoutParams gl = new LinearLayout.LayoutParams(Ui.dp(36), Ui.dp(5));
        gl.gravity = Gravity.CENTER_HORIZONTAL;
        gl.topMargin = Ui.dp(4);
        menu.list.addView(grip, 0, gl);
        m.root.addView(menu, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        return menu;
    }

    private static void sinkSourceButton(View source) {
        if (source != null) {
            HIDDEN_SOURCES.add(source);
            source.animate().cancel();
            source.setAlpha(0f);
            source.setScaleX(1f);
            source.setScaleY(1f);
        }
    }

    private boolean sheet;
    private android.widget.ScrollView sheetScroll;
    private View source;

    // ---------------------------------------------------------------- B1A1: rich card menu (player "more")
    private boolean rich;

    /**
     * Card menu like YouTube Music's player menu: a row of square tiles on top (like / dislike / share), then
     * icon-left rows with an optional second line, split into groups by thin lines. Grows out of {@code source}.
     * Scrolls when it doesn't fit.
     */
    static GlassMenu rich(MainActivity m, RectF anchor, List<Entry> tiles, List<Entry> rows, View source) {
        GlassMenu menu = new GlassMenu(m, anchor, new java.util.ArrayList<>(), true, false);
        menu.rich = true;
        menu.source = source;
        sinkRichSource(source);
        menu.list.setPadding(0, 0, 0, 0);
        int textColor = Ui.text();
        android.widget.ScrollView scroll = new android.widget.ScrollView(m);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(OVER_SCROLL_NEVER);
        LinearLayout in = new LinearLayout(m);
        in.setOrientation(LinearLayout.VERTICAL);
        in.setPadding(0, Ui.dp(10), 0, Ui.dp(8));
        addTileRow(tiles, m, textColor, menu, in);
        for (Entry e : rows) {
            if (e.separatorBefore) {
                View d = new View(m);
                d.setBackgroundColor(Ui.alpha(textColor, Ui.dark ? 0.12f : 0.10f));
                LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, Ui.dp(0.7f)));
                dl.leftMargin = dl.rightMargin = Ui.dp(18);
                dl.topMargin = dl.bottomMargin = Ui.dp(5);
                in.addView(d, dl);
            }
            fillRichRow(m, e, textColor, menu, in);
        }
        scroll.addView(in, new android.widget.ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        menu.list.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        m.root.addView(menu, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        return menu;
    }

    private static void addTileRow(List<GlassMenu.Entry> tiles, MainActivity m, int textColor, GlassMenu menu, LinearLayout in) {
        if (tiles != null && !tiles.isEmpty()) {
            LinearLayout tr = new LinearLayout(m);
            tr.setPadding(Ui.dp(10), 0, Ui.dp(10), Ui.dp(6));
            for (Entry e : tiles) {
                LinearLayout t = new LinearLayout(m);
                t.setOrientation(LinearLayout.VERTICAL);
                t.setGravity(Gravity.CENTER);
                android.graphics.drawable.GradientDrawable bg = Ui.round(Ui.alpha(textColor, Ui.dark ? 0.09f : 0.06f), 18);
                t.setBackground(new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[]{bg, Widgets.ripple()}));
                Icons.IconView iv = new Icons.IconView(m, e.icon, 22, e.checked ? Ui.ACCENT : textColor);
                t.addView(iv, new LinearLayout.LayoutParams(Ui.dp(26), Ui.dp(26)));
                TextView tt = Ui.text(m, e.title, 12.5f, Ui.medium, textColor);
                tt.setGravity(Gravity.CENTER);
                tt.setSingleLine(true);
                LinearLayout.LayoutParams tl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                tl.topMargin = Ui.dp(5);
                t.addView(tt, tl);
                t.setOnClickListener(v -> { menu.dismiss(); if (e.run != null) menu.postDelayed(e.run, 140); });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, Ui.dp(70), 1f);
                lp.leftMargin = lp.rightMargin = Ui.dp(4);
                tr.addView(t, lp);
            }
            in.addView(tr, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
    }

    private static void fillRichRow(MainActivity m, GlassMenu.Entry e, int textColor, GlassMenu menu, LinearLayout in) {
        LinearLayout row = new LinearLayout(m);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Ui.dp(18), 0, Ui.dp(16), 0);
        LinearLayout.LayoutParams il = new LinearLayout.LayoutParams(Ui.dp(24), Ui.dp(24));
        il.rightMargin = Ui.dp(16);
        row.addView(new Icons.IconView(m, e.icon, 21, textColor), il);
        LinearLayout texts = new LinearLayout(m);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView label = Ui.text(m, e.title, 15.5f, Ui.regular, textColor);
        label.setSingleLine(true);
        label.setEllipsize(android.text.TextUtils.TruncateAt.END);
        texts.addView(label);
        if (e.subtitle != null && !e.subtitle.isEmpty()) {
            TextView st = Ui.text(m, e.subtitle, 12.5f, Ui.regular, Ui.text2());
            st.setSingleLine(true);
            st.setEllipsize(android.text.TextUtils.TruncateAt.END);
            texts.addView(st);
        }
        row.addView(texts, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        if (e.checked) {
            LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(Ui.dp(20), Ui.dp(20));
            cl.leftMargin = Ui.dp(10);
            row.addView(new Icons.IconView(m, Icons.CHECK, 17, Ui.ACCENT), cl);
        }
        row.setBackground(Widgets.ripple());
        row.setOnClickListener(v -> { menu.dismiss(); if (e.run != null) menu.postDelayed(e.run, 140); });
        in.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(e.subtitle != null && !e.subtitle.isEmpty() ? 58 : 50)));
    }

    private static void sinkRichSource(View source) {
        if (source != null) {
            HIDDEN_SOURCES.add(source);
            source.animate().cancel();
            source.setAlpha(0f);
        }
    }


    private PickBar pill;
    private final Glass.Surface pillGlass = new Glass.Surface();

    /** The whole pill turns into the menu, and the menu turns back into the pill. */
    static GlassMenu fromPill(MainActivity m, PickBar pill, List<Entry> entries) {
        RectF at = pill.pillRect();
        float[] root = Glass.abs(m.root);
        at.offset(-root[0], -root[1]);
        GlassMenu menu = new GlassMenu(m, at, entries, false, false);
        menu.pill = pill;
        pill.material(menu.pillGlass);
        menu.applyMaterial(0f);   // the first frame is drawn before the spring moves
        menu.morphGlyphDrawer = (c, a) -> {
            if (!pill.isAttachedToWindow()) return;
            float[] o = Glass.abs(pill), me = Glass.abs(menu);
            int layer = c.saveLayerAlpha(null, Math.round(255f * a));
            c.translate(o[0] - me[0], o[1] - me[1]);
            pill.drawContents(c);
            c.restoreToCount(layer);
        };
        menu.onDismissSync = () -> pill.setAlpha(1f);
        pill.animate().cancel();
        pill.setTranslationY(0f);
        pill.setAlpha(0f);
        m.root.addView(menu, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        return menu;
    }

    static GlassMenu show(MainActivity m, RectF anchor, List<Entry> entries, boolean darkStyle) {
        GlassMenu g = new GlassMenu(m, anchor, entries, darkStyle);
        m.root.addView(g, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        return g;
    }

    private GlassMenu(MainActivity m, RectF anchor, List<Entry> entries, boolean darkStyle) {
        this(m, anchor, entries, darkStyle, true);
    }

    private GlassMenu(MainActivity m, RectF anchor, List<Entry> entries, boolean darkStyle, boolean allowHeader) {
        super(m);
        main = m;
        dark = Ui.dark;
        this.anchor = new RectF(anchor);
        setWillNotDraw(false);
        // one material from the first frame to the last: the same blur as the bars, and every optical value
        // blended continuously from the button it grows out of (see onProgress) — no jump in frost or tint
        glass.blurDp = Ui.barBlur();
        glass.vibrance = 1.35f;
        glass.strokeColor = Ui.glassStroke();
        int textColor = Ui.text();
        boolean anyCheck = false;
        for (Entry e : entries) anyCheck |= e.checked || e.checkable;

        list = new LinearLayout(m);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(0, Ui.dp(6), 0, Ui.dp(6));
        addPlainEntries(entries, m, anyCheck, textColor);
        list.setAlpha(0f);
        addView(list, new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        p.stiffness = Ui.eStyle ? 360f : (Ui.gStyle ? 320f : 260f);
        p.damping = Ui.eStyle ? 0.66f : (Ui.gStyle ? 0.78f : 0.68f);
        p.onUpdate = this::onProgress;
        p.onEnd = () -> {
            if (closing) {
                if (fromHeader) main.header.setPillHidden(false);
                restoreSource();
                Runnable cb = onDismissSync;
                onDismissSync = null;
                if (cb != null) cb.run();
                main.root.removeView(this);
            }
        };
        cur.set(anchor);
        blobRadius = Math.min(anchor.width(), anchor.height()) / 2f;   // an upright pill keeps its round ends
        // in G style (and any menu opened over the player or via rich/sheet) never hijack the main header pill
        fromHeader = allowHeader && !Ui.gStyle && !overPlayer() && RectF.intersects(anchor, headerPillInRoot(m));
        if (fromHeader) m.header.setPillHidden(true);
    }

    private void addPlainEntries(List<GlassMenu.Entry> entries, MainActivity m, boolean anyCheck, int textColor) {
        for (Entry e : entries) {
            LinearLayout r = new LinearLayout(m);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPadding(Ui.dp(anyCheck ? 12 : 18), 0, Ui.dp(18), 0);
            if (anyCheck) {
                Icons.IconView ck = new Icons.IconView(m, Icons.CHECK, 17, Ui.gStyle ? Ui.ACCENT : textColor);
                ck.setVisibility(e.checked ? VISIBLE : INVISIBLE);
                LinearLayout.LayoutParams cl = new LinearLayout.LayoutParams(Ui.dp(22), Ui.dp(22));
                cl.rightMargin = Ui.dp(8);
                r.addView(ck, cl);
            }
            TextView label = Ui.text(m, e.title, 16, Ui.regular, textColor);
            r.addView(label, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            if (e.icon != 0) {
                LinearLayout.LayoutParams il = new LinearLayout.LayoutParams(Ui.dp(22), Ui.dp(22));
                il.leftMargin = Ui.dp(14);
                r.addView(new Icons.IconView(m, e.icon, 19, textColor), il);
            }
            r.setBackground(Widgets.ripple());
            if (Ui.eStyle && e.checked) {
                // the chosen row sits in its own tonal pill
                android.graphics.drawable.GradientDrawable sel = Ui.round(Ui.primaryContainer(), 22);
                r.setBackground(new android.graphics.drawable.LayerDrawable(new android.graphics.drawable.Drawable[]{
                        new android.graphics.drawable.InsetDrawable(sel, Ui.dp(6), Ui.dp(1), Ui.dp(6), Ui.dp(1)), Widgets.ripple()}));
                r.setPadding(Ui.dp(anyCheck ? 12 : 18), 0, Ui.dp(18), 0);
                label.setTextColor(Ui.onPrimaryContainer());
                for (int k = 0; k < r.getChildCount(); k++)
                    if (r.getChildAt(k) instanceof Icons.IconView) ((Icons.IconView) r.getChildAt(k)).setColor(Ui.onPrimaryContainer());
            }
            r.setOnClickListener(v -> { dismiss(); if (e.run != null) postDelayed(e.run, 140); });
            list.addView(r, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(46)));
        }
    }

    private boolean fromHeader;

    /**
     * E style, Material 3 Expressive container transform: the tapped button's own shape stretches into the menu
     * on a bouncy spring (round corners relaxing to 24dp) while the rows slide into place one after another.
     */
    private void expressiveProgress(float v) {
        float k = Ui.clamp(v, 0f, 1f);
        // the width leads and the height follows, which gives the container its elastic feel
        float kw = v, kh = v * v * (3f - 2f * k) * 0.55f + v * 0.45f;
        float w = Math.max(1f, Ui.lerp(anchor.width(), target.width(), kw));
        float h = Math.max(1f, Ui.lerp(anchor.height(), target.height(), kh));
        float cx = Ui.lerp(anchor.centerX(), target.centerX(), v), cy = Ui.lerp(anchor.centerY(), target.centerY(), kh);
        cur.set(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f);
        blobRadius = Ui.lerp(Math.min(anchor.width(), anchor.height()) / 2f, Ui.dpf(24f), k);
        applyMaterial(k);
        if (pill == null) glass.alpha = Ui.clamp(v * 5f, 0f, 1f);
        glass.shadowAlpha = 0.22f * k;
        glass.energy = 0f;
        list.setAlpha(1f);
        list.setScaleX(1f);
        list.setScaleY(1f);
        list.setTranslationX(cur.centerX() - target.centerX());
        list.setTranslationY((cur.top - target.top) * 0.5f);
        for (int i = 0; i < list.getChildCount(); i++) {
            View r = list.getChildAt(i);
            float a = closing ? Ui.clamp((v - 0.45f) / 0.55f, 0f, 1f) : Ui.clamp((v - 0.30f - Math.min(i, 8) * 0.05f) / 0.34f, 0f, 1f);
            r.setAlpha(a);
            r.setTranslationY(Ui.dpf(14) * (1f - a));
        }
        invalidate();
    }

    private static RectF headerPillInRoot(MainActivity m) {
        float[] o = Glass.abs(m.header);
        RectF r = new RectF(m.header.pill);
        r.offset(o[0], o[1]);
        return r;
    }

    @Override protected void onMeasure(int w, int h) {
        super.onMeasure(w, h);
        if (sheet) {
            int sw = Math.min(getMeasuredWidth() - Ui.dp(24), Ui.dp(560));
            int maxH = getMeasuredHeight() - Math.max(Ui.statusInset, Ui.dp(12)) - Ui.navInset - Ui.dp(36);
            list.measure(MeasureSpec.makeMeasureSpec(sw, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(Math.max(Ui.dp(160), maxH), MeasureSpec.AT_MOST));
            return;
        }
        if (rich) {
            int rw = Math.min(Ui.dp(340), getMeasuredWidth() - Ui.dp(24));
            int maxH = getMeasuredHeight() - Ui.statusInset - Ui.navInset - Ui.dp(24);
            list.measure(MeasureSpec.makeMeasureSpec(rw, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(Math.max(Ui.dp(120), maxH), MeasureSpec.AT_MOST));
            return;
        }
        int maxW = Math.min(Ui.dp(280), getMeasuredWidth() - Ui.dp(32));
        list.measure(MeasureSpec.makeMeasureSpec(maxW, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED));
        int mw = Math.max(Ui.dp(200), Math.min(maxW, list.getMeasuredWidth()));
        list.measure(MeasureSpec.makeMeasureSpec(mw, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(list.getMeasuredHeight(), MeasureSpec.EXACTLY));
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        int w = list.getMeasuredWidth(), h = list.getMeasuredHeight();
        float W = getWidth(), H = getHeight();
        if (sheet) {
            float left = (W - w) / 2f, bottom = H - Ui.navInset - Ui.dpf(12);
            target.set(left, bottom - h, left + w, bottom);
            list.layout((int) target.left, (int) target.top, (int) target.right, (int) target.bottom);
            if (!closing && p.target == 0f && p.value == 0f) p.to(1f);
            return;
        }
        boolean below = anchor.centerY() < H * 0.55f;
        boolean alignRight = anchor.centerX() > W / 2f;
        float left = alignRight ? Math.min(anchor.right, W - Ui.dpf(16)) - w : Math.max(anchor.left, Ui.dpf(16));
        if (pill != null) left = anchor.centerX() - w / 2f;
        left = Ui.clamp(left, Ui.dpf(12), W - Ui.dpf(12) - w);
        float top = below ? anchor.top : anchor.bottom - h;
        top = Ui.clamp(top, Ui.statusInset + Ui.dpf(4), H - Ui.dpf(12) - h);
        target.set(left, top, left + w, top + h);
        list.layout((int) left, (int) top, (int) left + w, (int) top + h);
        if (!closing && p.target == 0f && p.value == 0f) p.to(1f);
    }

    /**
     * Drop-like morph: the pill first gathers into a round blob that drifts toward
     * the menu's centre, then the blob swells into the menu (the spring's overshoot gives the wobble).
     */
    private void onProgress() {
        float v = p.value;
        if (Ui.eStyle) {
            expressiveProgress(v);
            return;
        }
        if (Ui.gStyle && pill == null) {
            // One UI 8.5/9.x popup card: clean corner-anchored scale 0.78 -> 1.0 + alpha fade, no liquid blob
            float sc = Ui.lerp(0.78f, 1f, Ui.clamp(v, 0f, 1.08f));
            float px = anchor.centerX() > getWidth() / 2f ? target.right : target.left;
            float py = anchor.centerY() < getHeight() * 0.55f ? target.top : target.bottom;
            float w = target.width() * sc, h = target.height() * sc;
            float l = px == target.right ? target.right - w : target.left;
            float t = py == target.top ? target.top : target.bottom - h;
            cur.set(l, t, l + w, t + h);
            blobRadius = Ui.dpf(26f) * sc;
            applyMaterial(Ui.clamp(v, 0f, 1f));
            glass.alpha = Ui.clamp(v * 1.4f, 0f, 1f);
            glass.energy = 0f;
            float ca = Ui.clamp((v - 0.15f) / 0.65f, 0f, 1f);
            list.setAlpha(ca);
            list.setPivotX(px - target.left);
            list.setPivotY(py - target.top);
            list.setScaleX(sc);
            list.setScaleY(sc);
            invalidate();
            return;
        }
        applyDropShape(v);
        invalidate();
    }

    private void applyDropShape(float v) {
        float gather = Ui.clamp(v / 0.42f, 0f, 1f);
        float swell = Ui.clamp((v - 0.28f) / 0.72f, 0f, 1.2f);
        gather = gather * gather * (3f - 2f * gather);
        // Item 3: use min(width, height) so tall vertical safe-area pills don't swell into a giant circle
        float blob = Math.min(anchor.width(), anchor.height()) * 1.18f;
        float bw = Ui.lerp(anchor.width(), blob, gather), bh = Ui.lerp(anchor.height(), blob, gather);
        float w = Ui.lerp(bw, target.width(), swell), h = Ui.lerp(bh, target.height(), swell);
        if (pill != null) {   // already a pill: it only grows
            swell = Ui.clamp(v, 0f, 1.15f);
            w = Ui.lerp(anchor.width(), target.width(), swell);
            h = Ui.lerp(anchor.height(), target.height(), swell);
        }
        float t = Ui.clamp(v, 0f, 1.15f);
        float cx = Ui.lerp(anchor.centerX(), target.centerX(), t), cy = Ui.lerp(anchor.centerY(), target.centerY(), t);
        // stretch slightly along the direction of travel while moving fastest
        float travel = pill != null ? 0f : (float) Math.sin(Math.PI * Ui.clamp(v, 0f, 1f)) * 0.08f;
        w *= 1f + travel;
        h *= 1f - travel * 0.5f;
        cur.set(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f);
        blobRadius = Ui.lerp(Math.min(w, h) * 0.5f, Ui.dpf(Ui.gStyle ? 26f : 22f), Ui.clamp(swell, 0f, 1f));
        applyMaterial(Ui.clamp(swell, 0f, 1f));
        float ca = Ui.clamp((v - 0.55f) / 0.45f, 0f, 1f);
        list.setAlpha(ca);
        float s = Ui.lerp(0.92f, 1f, ca);
        list.setPivotX(anchor.centerX() - target.left);
        list.setPivotY(anchor.centerY() - target.top);
        list.setScaleX(s);
        list.setScaleY(s);
    }

    private float blobRadius;
    private boolean restored;
    private final android.graphics.RenderNode extraNode = new android.graphics.RenderNode("menu-extra");
    private final android.graphics.Path clipPath = new android.graphics.Path();
    java.util.function.BiConsumer<Canvas, Float> morphGlyphDrawer;
    Runnable onDismissSync;

    /** Draws what the menu grew out of (header pill icons or the tapped button), riding along with the drop. */
    private void drawGlyph(Canvas c, float a) {
        if (a <= 0.01f) return;
        float s = Ui.clamp(Math.min(cur.width() / Math.max(1f, anchor.width()), cur.height() / Math.max(1f, anchor.height())), 0.7f, 1.12f);
        c.save();
        c.translate(cur.centerX(), cur.centerY());
        c.scale(s, s);
        c.translate(-anchor.centerX(), -anchor.centerY());
        if (fromHeader) {
            main.header.drawGlyphs(c, anchor, a);
        } else if (morphGlyphDrawer != null) {
            morphGlyphDrawer.accept(c, a);
        } else if (source != null) {
            float[] o = Glass.abs(source), me = Glass.abs(this);
            int sc = c.saveLayerAlpha(null, (int) (255 * a));
            c.translate(o[0] - me[0], o[1] - me[1]);
            source.draw(c);
            c.restoreToCount(sc);
        }
        c.restore();
    }

    private void restoreSource() {
        if (restored || source == null) return;
        restored = true;
        HIDDEN_SOURCES.remove(source);
        // the drop has shrunk back onto the button with the button's copy inside it: swap in place
        source.animate().cancel();
        source.setAlpha(1f); source.setScaleX(1f); source.setScaleY(1f);
    }

    @Override protected void onDetachedFromWindow() {
        restoreSource();
        Runnable cb = onDismissSync;
        onDismissSync = null;
        if (cb != null) cb.run();
        super.onDetachedFromWindow();
    }

    /** Over the player, rows sit on moving artwork, so the open sheet keeps a little more frost there. */
    private boolean overPlayer() { return main.np != null && main.np.getVisibility() == VISIBLE; }

    /**
     * k = 0: exactly the material of what it grew from (header pill = bar glass; a plain button = clear glass),
     * k = 1: the open menu. Everything in between is a straight blend, so frost and refraction never jump.
     */
    private void applyMaterial(float k) {
        // one material for the whole life of the menu: the same frost and tint folded, unfolding and open
        glass.tint = overPlayer() ? Ui.menuTint() : Ui.barTint();
        glass.blurDp = Ui.barBlur();
        // header pill optics → menu optics
        glass.refractDp = Ui.lerp(15f, 17f, k);
        glass.edgeDp = Ui.lerp(20f, 26f, k);
        glass.outerDp = Ui.lerp(5f, 7f, k);
        glass.outerRefractDp = Ui.lerp(11f, 12f, k);
        glass.rim = Ui.lerp(0.32f, 0.4f, k);
        glass.shadowAlpha = Ui.lerp(pill != null ? 0.12f : fromHeader ? 0.07f : 0f, 0.22f, k);
        glass.chroma = 0f;
        if (pill != null) {   // from the pill's own glass to the menu's
            glass.tint = Ui.mix(pillGlass.tint, glass.tint, k);
            glass.blurDp = Ui.lerp(pillGlass.blurDp, glass.blurDp, k);
            glass.refractDp = Ui.lerp(pillGlass.refractDp, 17f, k);
            glass.edgeDp = Ui.lerp(pillGlass.edgeDp, 26f, k);
            glass.outerRefractDp = Ui.lerp(pillGlass.outerRefractDp, 12f, k);
            glass.rim = Ui.lerp(pillGlass.rim, 0.4f, k);
            glass.strokeColor = Ui.mix(pillGlass.strokeColor, Ui.glassStroke(), k);
        }
        float v = p.value;
        // full-strength glass at every size; a drop from a plain button only fades in over its first few frames
        glass.alpha = fromHeader ? 1f : Ui.clamp(v / 0.1f, 0f, 1f);
        // a pill stays solid all the way; when the chosen action ended the picking there is none to go back to
        if (pill != null) glass.alpha = closing && !pill.isAttachedToWindow() ? Ui.clamp(v / 0.5f, 0f, 1f) : 1f;
    }

    @Override protected void dispatchDraw(Canvas c) {
        glass.shapes(cur, Math.min(blobRadius, Math.min(cur.width(), cur.height()) / 2f), null, 0, null, 0);
        // what the glass refracts: the player (when open over it) plus the button's own glyphs, which sink into
        // the drop and dissolve as it swells, and surface again as it shrinks back
        float v = p.value;
        float swell = Ui.clamp((v - 0.28f) / 0.72f, 0f, 1f);
        float inA = 1f - Ui.clamp(swell * 2.2f, 0f, 1f);
        boolean overNp = main.np != null && main.np.getVisibility() == VISIBLE && main.np.recorded && main.np.node.hasDisplayList();
        boolean hasMorphGlyph = fromHeader || source != null || morphGlyphDrawer != null;
        boolean glyph = inA > 0.01f && hasMorphGlyph && c.isHardwareAccelerated();
        if (glyph || overNp) {
            extraNode.setPosition(0, 0, getWidth(), getHeight());
            android.graphics.RecordingCanvas rc = extraNode.beginRecording(getWidth(), getHeight());
            try {
                if (overNp) rc.drawRenderNode(main.np.node);
                if (glyph) drawGlyph(rc, inA);
            } finally { extraNode.endRecording(); }
            glass.extra = extraNode;
        } else glass.extra = null;
        // Item 10: avoid double-sampling hidden home backdrop when sampling NowPlaying directly
        glass.draw(c, this, overNp ? null : main.backdrop);
        // a crisp copy on top hands over to the refracted one within the first moments of the morph
        float topA = 1f - Ui.clamp(v / 0.3f, 0f, 1f);
        if (topA > 0.01f && hasMorphGlyph) drawGlyph(c, topA);
        c.save();
        float cr = Math.min(blobRadius, Math.min(cur.width(), cur.height()) / 2f);
        clipPath.reset();
        clipPath.addRoundRect(cur, cr, cr, android.graphics.Path.Direction.CW);
        c.clipPath(clipPath);
        super.dispatchDraw(c);
        c.restore();
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN && !target.contains(e.getX(), e.getY())) {
            dismiss();
        }
        return true;
    }

    void dismiss() {
        if (closing) return;
        closing = true;
        p.stiffness = 380f;
        p.damping = 0.9f;
        p.to(0f);
    }

    static boolean dismissAny(ViewGroup root) {
        for (int i = root.getChildCount() - 1; i >= 0; i--) {
            View v = root.getChildAt(i);
            if (v instanceof GlassMenu) { ((GlassMenu) v).dismiss(); return true; }
        }
        return false;
    }
}
