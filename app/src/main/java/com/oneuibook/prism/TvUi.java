package com.oneuibook.prism;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Outline;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/** Pieces of the TV screens. Focus is shown by lifting: a card grows and casts a shadow, a row turns white. */
final class TvUi {
    private TvUi() {}

    static final int SIDE = 48, CARD = 148;
    static final int TEXT = 0xFFFFFFFF, TEXT2 = 0xB3FFFFFF, TEXT3 = 0x80FFFFFF, PLATE = 0x1FFFFFFF, WHITE = 0xFFF5F5F7, INK = 0xFF101014;

    private static void lift(View v, boolean on, float scale) {
        v.animate().scaleX(on ? scale : 1f).scaleY(on ? scale : 1f).translationZ(on ? Ui.dp(14) : 0)
                .setDuration(on ? 260 : 200).setInterpolator(Ui.EMPHASIZED).start();
    }

    private static void roundShadow(View v, float radiusDp) {
        v.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View view, Outline o) {
                float r = radiusDp < 0 ? Math.min(view.getWidth(), view.getHeight()) / 2f : Ui.dpf(radiusDp);
                o.setRoundRect(0, 0, view.getWidth(), view.getHeight(), r);
            }
        });
    }

    static TextView label(Context c, String text, float size, int color, boolean strong) {
        return Ui.text(c, text == null ? "" : text, size, strong ? Ui.semibold : Ui.regular, color);
    }

    // ------------------------------------------------------------------ card
    /** Cover with its title below. The picture is only fetched once the shelf comes near the screen. */
    static final class Card extends LinearLayout {
        final Widgets.Item item;
        private final Img.ArtView art;
        private final TextView title;

        Card(Context c, Widgets.Item item, Runnable open, Runnable menu) {
            super(c);
            this.item = item;
            setOrientation(VERTICAL);
            setClipChildren(false);
            setClipToPadding(false);
            boolean artist = item.type != null && item.type.contains("artist");
            boolean wide = Img.isWide(item.image);
            int h = Ui.dp(wide ? CARD * 0.72f : CARD), w = wide ? Math.round(h * 16f / 9f) : h;
            art = new Img.ArtView(c, 12);
            art.circle = artist;
            art.placeholderIcon = artist ? Icons.ARTIST : Icons.NOTE;
            art.setFocusable(true);
            art.setContentDescription(item.title);
            roundShadow(art, artist ? -1 : 12);
            LayoutParams al = new LayoutParams(w, h);
            al.topMargin = Ui.dp(CARD) - h;
            addView(art, al);
            title = label(c, item.title, 13.5f, TEXT, true);
            title.setPadding(0, Ui.dp(12), 0, Ui.dp(2));
            if (artist) title.setGravity(Gravity.CENTER);
            addView(title, new LayoutParams(w, -2));
            String sub = item.subtitle == null || item.subtitle.isEmpty() ? (item.count > 0 ? c.getResources().getString(R.string.tv_songs_count, item.count) : "") : item.subtitle;
            TextView under = label(c, artist ? "" : sub, 12f, TEXT2, false);
            if (!artist) addView(under, new LayoutParams(w, -2));
            art.setOnFocusChangeListener((v, on) -> {
                lift(art, on, 1.1f);
                title.animate().translationY(on ? Ui.dp(6) : 0).setDuration(200).start();
                under.animate().translationY(on ? Ui.dp(6) : 0).setDuration(200).start();
                title.setEllipsize(on ? android.text.TextUtils.TruncateAt.MARQUEE : android.text.TextUtils.TruncateAt.END);
                title.setSelected(on);
            });
            art.setOnClickListener(v -> open.run());
            if (menu != null) art.setOnLongClickListener(v -> { menu.run(); return true; });
        }

        void showArt() { if (art.url == null && item.image != null) art.setUrl(item.image); }
    }

    // ------------------------------------------------------------------ horizontal row
    /** Keeps the focused card at the left margin and remembers it when focus comes back. */
    static final class Rail extends HorizontalScrollView {
        final LinearLayout row;
        private View last;
        private ValueAnimator glide;

        Rail(Context c, int gapDp) {
            super(c);
            setHorizontalScrollBarEnabled(false);
            setOverScrollMode(OVER_SCROLL_NEVER);
            setClipChildren(false);
            setClipToPadding(false);
            setFocusable(false);
            row = new LinearLayout(c);
            row.setClipChildren(false);
            row.setClipToPadding(false);
            row.setPadding(Ui.dp(SIDE), Ui.dp(12), Ui.dp(SIDE), Ui.dp(14));
            android.graphics.drawable.GradientDrawable gap = new android.graphics.drawable.GradientDrawable();
            gap.setSize(Ui.dp(gapDp), 1);
            row.setDividerDrawable(gap);
            row.setShowDividers(LinearLayout.SHOW_DIVIDER_MIDDLE);
            addView(row);
        }

        @Override protected int computeScrollDeltaToGetChildRectOnScreen(Rect r) { return 0; }

        @Override public void requestChildFocus(View child, View focused) {
            super.requestChildFocus(child, focused);
            View item = focused;
            while (item != null && item.getParent() != row) item = item.getParent() instanceof View ? (View) item.getParent() : null;
            if (item == null) return;
            last = focused;
            final View at = item;
            post(() -> {
                int to = Math.max(0, Math.min(at.getLeft() - Ui.dp(SIDE), row.getWidth() - getWidth()));
                if (glide != null) glide.cancel();
                if (Math.abs(to - getScrollX()) < 2) return;
                glide = Ui.animate(getScrollX(), to, 320, Ui.EMPHASIZED, a -> scrollTo(Math.round((float) a.getAnimatedValue()), 0));
            });
        }

        @Override public void addFocusables(java.util.ArrayList<View> views, int direction, int mode) {
            if (!hasFocus() && (direction == FOCUS_UP || direction == FOCUS_DOWN)) {
                View v = last != null && last.isAttachedToWindow() && last.isShown() ? last : null;
                if (v == null) {
                    ArrayList<View> all = new ArrayList<>();
                    super.addFocusables(all, direction, mode);
                    if (!all.isEmpty()) v = all.get(0);
                }
                if (v != null) views.add(v);
                return;
            }
            super.addFocusables(views, direction, mode);
        }

        @Override public boolean arrowScroll(int direction) { return false; }

        @Override public View focusSearch(View focused, int direction) {
            if (direction == FOCUS_LEFT || direction == FOCUS_RIGHT) {
                View next = android.view.FocusFinder.getInstance().findNextFocus(this, focused, direction);
                return next == null ? focused : next;
            }
            return super.focusSearch(focused, direction);
        }
    }

    /** A title and its cards. */
    static final class Shelf extends LinearLayout {
        final Rail rail;
        private boolean shown;

        Shelf(Context c, String title) {
            super(c);
            setOrientation(VERTICAL);
            setClipChildren(false);
            setClipToPadding(false);
            TextView t = label(c, title, 18f, TEXT, true);
            t.setPadding(Ui.dp(SIDE), Ui.dp(18), Ui.dp(SIDE), Ui.dp(2));
            addView(t);
            rail = new Rail(c, 20);
            addView(rail, new LayoutParams(-1, -2));
        }

        void showArt() {
            if (shown) return;
            shown = true;
            for (int i = 0; i < rail.row.getChildCount(); i++) {
                View v = rail.row.getChildAt(i);
                if (v instanceof Card) ((Card) v).showArt();
            }
        }
    }

    // ------------------------------------------------------------------ vertical page
    /** Scrolls in whole shelves: the one in focus always sits at the same height. */
    static class Column extends ScrollView {
        final LinearLayout content;
        int anchor = Ui.dp(78);
        /** Rows of one list are centred instead of pinned. */
        boolean centred;
        Runnable onScroll;
        private ValueAnimator glide;

        Column(Context c) {
            super(c);
            setVerticalScrollBarEnabled(false);
            setOverScrollMode(OVER_SCROLL_NEVER);
            setClipChildren(false);
            setClipToPadding(false);
            setFocusable(false);
            content = new LinearLayout(c);
            content.setOrientation(LinearLayout.VERTICAL);
            content.setClipChildren(false);
            content.setClipToPadding(false);
            addView(content, new LayoutParams(-1, -2));
        }

        @Override protected int computeScrollDeltaToGetChildRectOnScreen(Rect r) { return 0; }
        @Override public boolean arrowScroll(int direction) { return false; }

        @Override public void requestChildFocus(View child, View focused) {
            super.requestChildFocus(child, focused);
            View block = focused;
            while (block != null && block.getParent() != content) block = block.getParent() instanceof View ? (View) block.getParent() : null;
            if (block == null) return;
            final View at = block;
            post(() -> {
                boolean first = content.getChildCount() > 0 && at == content.getChildAt(0);
                int to = first ? 0 : centred ? at.getTop() - (getHeight() - at.getHeight()) / 2 : at.getTop() - anchor;
                glideTo(to);
            });
        }

        void glideTo(int y) {
            int to = Math.max(0, Math.min(y, content.getHeight() - getHeight()));
            if (glide != null) glide.cancel();
            if (Math.abs(to - getScrollY()) < 2) return;
            glide = Ui.animate(getScrollY(), to, 360, Ui.EMPHASIZED, a -> scrollTo(0, Math.round((float) a.getAnimatedValue())));
        }

        @Override protected void onScrollChanged(int l, int t, int ol, int ot) {
            super.onScrollChanged(l, t, ol, ot);
            showNear();
            if (onScroll != null) onScroll.run();
        }

        @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
            super.onLayout(changed, l, t, r, b);
            showNear();
        }

        private void showNear() {
            int from = getScrollY() - getHeight() / 2, to = getScrollY() + getHeight() * 3 / 2;
            for (int i = 0; i < content.getChildCount(); i++) {
                View v = content.getChildAt(i);
                if (v.getBottom() < from || v.getTop() > to) continue;
                if (v instanceof Shelf) ((Shelf) v).showArt();
                else if (v instanceof Row) ((Row) v).showArt();
            }
        }
    }

    // ------------------------------------------------------------------ list row
    /** One line of a list: a song, a setting, a device. Turns white while focused. */
    static final class Row extends LinearLayout {
        final TextView title, sub, end;
        private final Img.ArtView art;
        private final IconView icon;
        private String url;
        private boolean current;

        Row(Context c, int iconId, String image, String titleText, String subText, String endText, Runnable click) {
            super(c);
            setGravity(Gravity.CENTER_VERTICAL);
            setPadding(Ui.dp(12), Ui.dp(8), Ui.dp(18), Ui.dp(8));
            setMinimumHeight(Ui.dp(56));
            setBackground(Ui.round(0, 14));
            roundShadow(this, 14);
            if (image != null) {
                art = new Img.ArtView(c, 6);
                url = image;
                addView(art, new LayoutParams(Ui.dp(40), Ui.dp(40)));
                icon = null;
            } else {
                art = null;
                icon = new IconView(c, iconId);
                addView(icon, new LayoutParams(Ui.dp(40), Ui.dp(40)));
            }
            LinearLayout texts = new LinearLayout(c);
            texts.setOrientation(VERTICAL);
            texts.setPadding(Ui.dp(14), 0, Ui.dp(14), 0);
            title = label(c, titleText, 15f, TEXT, true);
            texts.addView(title);
            sub = label(c, subText, 12.5f, TEXT2, false);
            sub.setPadding(0, Ui.dp(3), 0, 0);
            sub.setVisibility(subText == null || subText.isEmpty() ? GONE : VISIBLE);
            texts.addView(sub);
            addView(texts, new LayoutParams(0, -2, 1f));
            end = label(c, endText, 13f, TEXT2, false);
            addView(end);
            setFocusable(click != null);
            if (click != null) setOnClickListener(v -> click.run());
            setOnFocusChangeListener((v, on) -> {
                lift(this, on, 1.02f);
                tint();
            });
        }

        void set(String endText) { end.setText(endText); }

        void showArt() { if (art != null && art.url == null && url != null && !url.isEmpty()) art.setUrl(url); }

        void setCurrent(boolean on) { if (current != on) { current = on; tint(); } }

        private void tint() {
            boolean on = isFocused();
            setBackground(Ui.round(on ? WHITE : current ? PLATE : 0, 14));
            title.setTextColor(on ? INK : TEXT);
            sub.setTextColor(on ? 0xB3101014 : TEXT2);
            end.setTextColor(on ? 0xB3101014 : TEXT2);
            if (icon != null) icon.setColor(on ? INK : TEXT);
        }
    }

    static final class IconView extends View {
        int id;
        private int color = TEXT;
        float size = 22;

        IconView(Context c, int id) { super(c); this.id = id; }
        void setColor(int v) { if (color != v) { color = v; invalidate(); } }
        void setIcon(int v) { if (id != v) { id = v; invalidate(); } }
        @Override protected void onDraw(Canvas c) { Icons.draw(c, id, getWidth() / 2f, getHeight() / 2f, Ui.dpf(size), color); }
    }

    // ------------------------------------------------------------------ buttons
    /** Pill with an icon, a word or both; white while focused. */
    static final class Pill extends LinearLayout {
        final IconView icon;
        final TextView text;
        private boolean chosen;

        Pill(Context c, int iconId, String label, Runnable click) {
            super(c);
            setGravity(Gravity.CENTER);
            int h = Ui.dp(44);
            setMinimumHeight(h);
            setMinimumWidth(h);
            setPadding(Ui.dp(label == null ? 0 : 18), 0, Ui.dp(label == null ? 0 : 20), 0);
            icon = iconId == 0 ? null : new IconView(c, iconId);
            if (icon != null) addView(icon, new LayoutParams(Ui.dp(label == null ? 44 : 22), h));
            text = label == null ? null : TvUi.label(c, label, 14.5f, TEXT, true);
            if (text != null) {
                if (icon != null) text.setPadding(Ui.dp(8), 0, 0, 0);
                addView(text);
            }
            setFocusable(true);
            setContentDescription(label);
            roundShadow(this, -1);
            setOnClickListener(v -> click.run());
            setOnFocusChangeListener((v, on) -> { lift(this, on, 1.07f); tint(); });
            tint();
        }

        void setChosen(boolean on) { if (chosen != on) { chosen = on; tint(); } }

        private void tint() {
            boolean on = isFocused();
            setBackground(Ui.round(on ? WHITE : chosen ? 0x4DFFFFFF : PLATE, 999));
            if (icon != null) icon.setColor(on ? INK : TEXT);
            if (text != null) text.setTextColor(on ? INK : TEXT);
        }
    }

    static LinearLayout.LayoutParams gap(int w, int h, int leftDp, int topDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(w, h);
        lp.leftMargin = Ui.dp(leftDp);
        lp.topMargin = Ui.dp(topDp);
        return lp;
    }

    /** A message where content would be, with at most one button. */
    static LinearLayout note(Context c, int icon, String message, String button, Runnable click) {
        LinearLayout v = new LinearLayout(c);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setGravity(Gravity.CENTER);
        v.setPadding(Ui.dp(SIDE), Ui.dp(70), Ui.dp(SIDE), Ui.dp(40));
        IconView i = new IconView(c, icon);
        i.size = 44;
        i.setColor(TEXT3);
        v.addView(i, new LinearLayout.LayoutParams(Ui.dp(60), Ui.dp(60)));
        TextView t = label(c, message, 16f, TEXT2, false);
        t.setSingleLine(false);
        t.setGravity(Gravity.CENTER);
        t.setMaxWidth(Ui.dp(560));
        t.setLineSpacing(0, 1.2f);
        t.setPadding(0, Ui.dp(14), 0, Ui.dp(22));
        v.addView(t);
        if (button != null) v.addView(new Pill(c, 0, button, click), new LinearLayout.LayoutParams(-2, -2));
        return v;
    }

    // ------------------------------------------------------------------ background
    /** Black, warmed by the colours of whatever plays. */
    static final class Backdrop extends View {
        private int[] from = {0xFF26203A, 0xFF1B2740, 0xFF141414, 0xFF141414}, to = from;
        private float k = 1f;
        private final Paint p = new Paint();
        private final float strength;

        Backdrop(Context c, float strength) { super(c); this.strength = strength; }

        void setArt(Bitmap b) {
            int[] next = Img.palette(b);
            if (java.util.Arrays.equals(next, to)) return;
            from = now();
            to = next;
            Ui.animate(0f, 1f, 900, Ui.STANDARD, a -> { k = (float) a.getAnimatedValue(); invalidate(); });
        }

        private int[] now() {
            int[] o = new int[4];
            for (int i = 0; i < 4; i++) o[i] = Ui.mix(from[i], to[i], k);
            return o;
        }

        @Override protected void onDraw(Canvas c) {
            int[] n = now();
            int w = getWidth(), h = getHeight();
            c.drawColor(0xFF000000);
            float[][] at = {{0.1f, 0f}, {0.95f, 0.05f}, {0f, 1f}, {1f, 1f}};
            for (int i = 0; i < 4; i++) {
                float s = strength * (i < 2 ? 1f : 0.6f);
                p.setShader(new RadialGradient(w * at[i][0], h * at[i][1], w * 0.75f,
                        Ui.alpha(n[i], s), Ui.alpha(n[i], 0f), Shader.TileMode.CLAMP));
                c.drawRect(0, 0, w, h, p);
            }
        }
    }

    // ------------------------------------------------------------------ tabs
    interface TabHost { void onTab(int i, boolean pressed); }

    /** The capsule at the top: moving along it switches the page, as on a TV's own home screen. */
    static final class Tabs extends FrameLayout {
        private final LinearLayout row;
        private final List<Pill> items = new ArrayList<>();
        private final RectF r = new RectF();
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int selected;

        Tabs(Context c, int[] icons, String[] names, TabHost host) {
            super(c);
            setWillNotDraw(false);
            setClipChildren(false);
            setClipToPadding(false);
            setPadding(Ui.dp(6), Ui.dp(5), Ui.dp(6), Ui.dp(5));
            row = new LinearLayout(c);
            row.setClipChildren(false);
            for (int i = 0; i < names.length; i++) {
                final int at = i;
                Pill pill = new Pill(c, icons[i], icons[i] == Icons.SEARCH || icons[i] == Icons.SETTINGS ? null : names[i], () -> host.onTab(at, true));
                pill.setContentDescription(names[i]);
                View.OnFocusChangeListener lifted = pill.getOnFocusChangeListener();
                pill.setOnFocusChangeListener((v, on) -> {
                    lifted.onFocusChange(v, on);
                    if (on) host.onTab(at, false);
                });
                items.add(pill);
                row.addView(pill, gap(-2, Ui.dp(38), i == 0 ? 0 : 4, 0));
            }
            addView(row);
            select(0);
        }

        void select(int i) {
            selected = i;
            for (int k = 0; k < items.size(); k++) {
                Pill pill = items.get(k);
                pill.setChosen(k == i);
            }
        }

        Pill tab(int i) { return items.get(i); }

        @Override public void addFocusables(ArrayList<View> views, int direction, int mode) {
            if (!hasFocus() && (direction == FOCUS_UP || direction == FOCUS_DOWN)) {
                if (isShown() && selected >= 0) views.add(items.get(selected));
                return;
            }
            super.addFocusables(views, direction, mode);
        }

        @Override protected void onDraw(Canvas c) {
            r.set(0, 0, getWidth(), getHeight());
            float rad = getHeight() / 2f;
            p.setStyle(Paint.Style.FILL);
            p.setShader(null);
            p.setColor(0xC41B1C22);
            c.drawRoundRect(r, rad, rad, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Ui.dpf(1));
            p.setShader(new LinearGradient(0, 0, 0, getHeight(), 0x47FFFFFF, 0x12FFFFFF, Shader.TileMode.CLAMP));
            r.inset(Ui.dpf(0.5f), Ui.dpf(0.5f));
            c.drawRoundRect(r, rad, rad, p);
        }
    }

    static void removeFrom(View v) { if (v != null && v.getParent() instanceof ViewGroup) ((ViewGroup) v.getParent()).removeView(v); }
}
