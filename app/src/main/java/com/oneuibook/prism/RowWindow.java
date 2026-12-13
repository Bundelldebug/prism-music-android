package com.oneuibook.prism;

import android.content.Context;
import android.util.SparseArray;
import android.view.View;
import android.view.ViewGroup;

import java.util.function.IntFunction;

/**
 * A long column of fixed-height rows inside a {@link Page}. Takes the full height of the list, but only the rows near
 * the screen exist as views, so a playlist of 2000 songs opens as fast as one of 20 and loads only the covers in sight.
 */
final class RowWindow extends ViewGroup {
    /** Rows kept ready above and below the screen. */
    private static final int OVERSCAN_DP = 420;

    private final Page page;
    private final int rowHeight;
    private final SparseArray<View> live = new SparseArray<>();
    private IntFunction<View> factory;
    private int count;

    RowWindow(Context c, Page page, int rowHeight) {
        super(c);
        this.page = page;
        this.rowHeight = rowHeight;
    }

    /** Replaces the list. Rows on screen are built again. */
    void show(int count, IntFunction<View> factory) {
        this.factory = factory;
        this.count = count;
        live.clear();
        removeAllViews();
        requestLayout();
    }

    /** The list got longer; what is already there stays. */
    void grow(int count) {
        if (count <= this.count) return;
        this.count = count;
        requestLayout();
    }

    int count() { return count; }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec);
        for (int i = 0; i < live.size(); i++) measureRow(live.valueAt(i), width);
        setMeasuredDimension(width, count * rowHeight);
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        for (int i = 0; i < live.size(); i++) placeRow(live.keyAt(i), live.valueAt(i));
        sync();
    }

    private void measureRow(View row, int width) {
        row.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(rowHeight, MeasureSpec.EXACTLY));
    }

    private void placeRow(int index, View row) { row.layout(0, index * rowHeight, getWidth(), (index + 1) * rowHeight); }

    /** Adds the rows that came near the screen and drops the ones that left it. */
    void sync() {
        if (factory == null || getWidth() == 0) return;
        int top = page.scroll.getScrollY() - topInPage();
        int margin = Ui.dp(OVERSCAN_DP);
        int screen = page.scroll.getHeight() > 0 ? page.scroll.getHeight() : Ui.screenH;
        int first = Math.max(0, (top - margin) / rowHeight);
        int last = Math.min(count - 1, (top + screen + margin) / rowHeight);
        dropOutside(first, last);
        for (int i = first; i <= last; i++) if (live.get(i) == null) addRow(i);
    }

    private void dropOutside(int first, int last) {
        for (int i = live.size() - 1; i >= 0; i--) {
            int index = live.keyAt(i);
            if (index >= first && index <= last) continue;
            removeViewInLayout(live.valueAt(i));
            live.removeAt(i);
        }
    }

    private void addRow(int index) {
        View row = factory.apply(index);
        live.put(index, row);
        addViewInLayout(row, -1, new LayoutParams(LayoutParams.MATCH_PARENT, rowHeight), true);
        measureRow(row, getWidth());
        placeRow(index, row);
    }

    private int topInPage() {
        int y = 0;
        for (View v = this; v != null && v != page.scroll; v = v.getParent() instanceof View ? (View) v.getParent() : null) y += v.getTop();
        return y;
    }
}
