package com.oneuibook.prism;

import android.content.Context;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;

/**
 * What the G style's lists are made of: the line over a list (its order at the start, round grey buttons at the end),
 * outlined chips and the sizes of rows and tiles. Adapted from OneMusic's library (GPL-3.0) - see NOTICE.md.
 */
final class OneList {
    private OneList() {}

    /** dp: a row, its cover, the way to its words; an album song's number stands in a column of its own. */
    static final int ROW = 70, COVER = 48, SIDE = 24, GAP = 16, NUMBER = 60, DIVIDER_END = 22;
    /** dp: the line over a list; the touch of its buttons and the circle one sees. */
    private static final int BAR = 56, TOUCH = 48, CIRCLE = 34, GLYPH = 20;
    /** dp: tiles on a phone and on a wider list. */
    private static final int PHONE = 480, WIDE = 960;
    static final int TILE_WORDS = 45, SHELF_TILE = 148;

    static boolean phone(float widthDp) { return widthDp <= PHONE; }
    static int tileSide(float widthDp) { return phone(widthDp) ? 20 : 24; }
    static int tileGap(float widthDp) { return phone(widthDp) ? 12 : 16; }
    static int tileUnder(float widthDp) { return phone(widthDp) ? 30 : 34; }

    static int columns(float widthDp, boolean circles) {
        if (circles) return widthDp >= 840 ? 6 : widthDp >= 600 ? 5 : widthDp >= PHONE ? 4 : 3;
        return phone(widthDp) ? 2 : widthDp < WIDE ? 4 : 6;
    }

    /** The line over a list. {@code order} names how it is sorted (null = it cannot be); {@code ends} stand at its end. */
    static LinearLayout bar(Context c, String order, View.OnClickListener sort, View... ends) {
        LinearLayout row = new LinearLayout(c);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Ui.dp(18), 0, Ui.dp(17), 0);
        row.setMinimumHeight(Ui.dp(BAR));
        if (order != null) {
            LinearLayout b = new LinearLayout(c);
            b.setGravity(Gravity.CENTER_VERTICAL);
            b.setPadding(Ui.dp(6), 0, Ui.dp(6), 0);
            b.addView(new Icons.IconView(c, Icons.SORT, GLYPH, Ui.text2()), new LinearLayout.LayoutParams(Ui.dp(GLYPH), Ui.dp(TOUCH)));
            TextView t = Ui.text(c, order, 13, Ui.semibold, Ui.text2());
            t.setId(R.id.list_order);
            t.setPadding(Ui.dp(6), 0, 0, 0);
            b.addView(t);
            b.setOnClickListener(sort);
            Ui.press(b, 0.96f);
            row.addView(b);
        }
        row.addView(new View(c), new LinearLayout.LayoutParams(0, 1, 1f));
        for (View v : ends) if (v != null) row.addView(v, new LinearLayout.LayoutParams(Ui.dp(TOUCH), Ui.dp(TOUCH)));
        return row;
    }

    /** A quiet grey circle with a glyph. */
    static View circle(Context c, int icon, String says, View.OnClickListener click) {
        FrameLayout b = new FrameLayout(c);
        View disc = new View(c);
        disc.setBackground(Ui.round(One.circle(), 100));
        b.addView(disc, new FrameLayout.LayoutParams(Ui.dp(CIRCLE), Ui.dp(CIRCLE), Gravity.CENTER));
        b.addView(new Icons.IconView(c, icon, GLYPH, Ui.text()), new FrameLayout.LayoutParams(Ui.dp(GLYPH), Ui.dp(GLYPH), Gravity.CENTER));
        b.setContentDescription(says);
        b.setOnClickListener(click);
        Ui.press(b, 0.96f);
        return b;
    }

    static View shuffle(Context c, Runnable run) { return circle(c, Icons.SHUFFLE, c.getString(R.string.shuffle), v -> run.run()); }
    static View play(Context c, Runnable run) { return circle(c, Icons.PLAY_SMALL, c.getString(R.string.play), v -> run.run()); }

    static RectF at(View v) {
        float[] o = Glass.abs(v);
        return new RectF(o[0], o[1], o[0] + v.getWidth(), o[1] + v.getHeight());
    }

    /** One line of outlined chips that scrolls sideways. */
    static View chips(Context c, List<String> names, java.util.function.IntConsumer open) {
        android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(c);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setOverScrollMode(View.OVER_SCROLL_NEVER);
        LinearLayout row = new LinearLayout(c);
        row.setPadding(Ui.dp(22), Ui.dp(8), Ui.dp(14), Ui.dp(8));
        for (int i = 0; i < names.size(); i++) {
            int at = i;
            TextView t = Ui.text(c, names.get(i), 14, Ui.regular, Ui.text());
            t.setGravity(Gravity.CENTER);
            t.setPadding(Ui.dp(16), 0, Ui.dp(16), 0);
            t.setBackground(chip(false));
            t.setOnClickListener(v -> open.accept(at));
            Ui.press(t, 0.96f);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(32));
            lp.rightMargin = Ui.dp(8);
            row.addView(t, lp);
        }
        hs.addView(row);
        return hs;
    }

    static GradientDrawable chip(boolean on) {
        GradientDrawable g = Ui.round(on ? One.selected() : 0, 100);
        g.setStroke(Math.max(1, Ui.dp(1)), on ? One.selected() : One.chipOutline());
        return g;
    }
}
