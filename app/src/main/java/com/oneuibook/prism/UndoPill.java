package com.oneuibook.prism;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/** A pill at the bottom that says what was just removed and takes it back; it leaves by itself. */
final class UndoPill {
    static final long SHOWN_MS = 6000;
    /** The one over the pages, for removed playlists and songs; the queue keeps its own. */
    private static View overPages;

    private UndoPill() {}

    static View add(FrameLayout host, int index, int bottomMargin, int what, Runnable undo) {
        Context c = host.getContext();
        LinearLayout pill = new LinearLayout(c);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPadding(Ui.dp(18), 0, Ui.dp(6), 0);
        pill.setBackground(Ui.round(0xF02A2A30, 100));
        pill.setElevation(Ui.dpf(6));
        pill.addView(Ui.text(c, c.getString(what), 13.5f, Ui.medium, 0xFFFFFFFF));
        TextView button = Ui.text(c, c.getString(R.string.undo), 13.5f, Ui.bold, 0xFFFFFFFF);
        button.setGravity(Gravity.CENTER);
        button.setPadding(Ui.dp(14), 0, Ui.dp(14), 0);
        button.setBackground(Ui.round(0x33FFFFFF, 100));
        button.setOnClickListener(v -> undo.run());
        Ui.press(button, 0.94f);
        LinearLayout.LayoutParams bl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(34));
        bl.leftMargin = Ui.dp(14);
        pill.addView(button, bl);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(46), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        lp.bottomMargin = bottomMargin;
        host.addView(pill, index, lp);
        pill.setAlpha(0f);
        pill.setTranslationY(Ui.dpf(16));
        pill.animate().alpha(1f).translationY(0f).setDuration(220).setInterpolator(Ui.FLUID_OUT).start();
        return pill;
    }

    /** Over the page, above the bottom bar and under the player. {@code undo} says whether it could take it back. */
    static void offer(MainActivity m, int what, java.util.function.BooleanSupplier undo) {
        drop();
        if (m.root == null) return;
        Page shown = m.currentPage();
        int under = m.np == null ? -1 : m.root.indexOfChild(m.np);
        View pill = add(m.root, under, m.bottomPadding(), what, () -> {
            drop();
            if (undo.getAsBoolean()) shown.rebuild();
            else Player.toast(R.string.undo_failed);
        });
        overPages = pill;
        pill.postDelayed(() -> { if (overPages == pill) drop(); }, SHOWN_MS);
    }

    static void drop() {
        if (overPages != null && overPages.getParent() != null) ((ViewGroup) overPages.getParent()).removeView(overPages);
        overPages = null;
    }
}
