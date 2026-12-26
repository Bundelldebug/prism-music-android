package com.oneuibook.prism;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/** The bar over a list while several songs are being chosen: end, how many, all, and what to do with them. */
final class PickBar extends LinearLayout {
    static final int HEIGHT_DP = 52;
    private final TextView count;

    PickBar(Context c, Runnable end, Runnable all, OnClickListener more) {
        super(c);
        setGravity(Gravity.CENTER_VERTICAL);
        setPadding(Ui.dp(6), 0, Ui.dp(6), 0);
        setBackground(Ui.round(0xF02A2A30, 100));
        setElevation(Ui.dpf(6));
        setClickable(true);   // a tap beside a button must not reach the song below
        addView(button(Icons.CLOSE, R.string.cancel, v -> end.run()), new LayoutParams(Ui.dp(44), Ui.dp(44)));
        count = Ui.text(c, "", 14, Ui.semibold, 0xFFFFFFFF);
        count.setPadding(Ui.dp(4), 0, Ui.dp(14), 0);
        addView(count);
        TextView every = Ui.text(c, c.getString(R.string.pick_all), 13.5f, Ui.bold, 0xFFFFFFFF);
        every.setGravity(Gravity.CENTER);
        every.setPadding(Ui.dp(14), 0, Ui.dp(14), 0);
        every.setBackground(Ui.round(0x33FFFFFF, 100));
        every.setOnClickListener(v -> all.run());
        Ui.press(every, 0.94f);
        addView(every, new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(36)));
        addView(button(Icons.MORE, R.string.more, more), new LayoutParams(Ui.dp(44), Ui.dp(44)));
    }

    private View button(int icon, int description, OnClickListener click) {
        FrameLayout b = new FrameLayout(getContext());
        b.addView(new Icons.IconView(getContext(), icon, 19, 0xFFFFFFFF), new FrameLayout.LayoutParams(Ui.dp(24), Ui.dp(24), Gravity.CENTER));
        b.setContentDescription(getContext().getString(description));
        b.setOnClickListener(click);
        Ui.press(b, 0.9f);
        return b;
    }

    void show(int songs) { count.setText(Ui.songs(getContext(), songs)); }

    /** Slides in at the bottom of {@code host}. */
    void enter(FrameLayout host, int bottomMargin) {
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(HEIGHT_DP), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        lp.bottomMargin = bottomMargin;
        host.addView(this, lp);
        setAlpha(0f);
        setTranslationY(Ui.dpf(16));
        animate().alpha(1f).translationY(0f).setDuration(220).setInterpolator(Ui.FLUID_OUT).start();
    }

    /** The round mark at the end of a row. */
    static final class Mark extends FrameLayout {
        private final View check;
        private final int ring;

        Mark(Context c, int ring) {
            super(c);
            this.ring = ring;
            check = new Icons.IconView(c, Icons.CHECK, 14, 0xFFFFFFFF);
            addView(check, new LayoutParams(Ui.dp(16), Ui.dp(16), Gravity.CENTER));
        }

        void set(boolean on) {
            android.graphics.drawable.GradientDrawable disc = Ui.round(on ? Ui.ACCENT : 0, 100);
            if (!on) disc.setStroke(Ui.dp(1.6f), ring);
            setBackground(disc);
            check.setVisibility(on ? VISIBLE : INVISIBLE);
        }
    }
}
