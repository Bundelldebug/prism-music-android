package com.oneuibook.prism;

import android.graphics.RectF;

/**
 * Where everything in the G style's player stands, worked out from the window alone: on a phone one column, on a wide or
 * sideways screen the cover (or the open lyrics / queue) at the start and the rest beside it.
 * The measures are OneMusic's PlayerPlaces (GPL-3.0, (c) 2026 fahadalijaved) - see NOTICE.md.
 */
final class OnePlaces {
    static final float BAR = 60, BAR_LOW = 56, TALL_ENOUGH = 441, CENTRE = 0.45f, MARGIN = 0.03f, COVER_START = 0.045f, WORDS = 0.85f;
    static final float SMALLEST = 136, LEAST = 48, OPTIONS = 62, SEEK = 32, SEEK_SIDE = 18, TIMES_OVER = 16, TIMES = 22, STATUS = 40, STATUS_OVER = 12;
    static final float VOLUME = 40, VOLUME_UNDER = 4, OVER_SEEK = 42, HEAD = 60, HEAD_COVER = 52, HEAD_SIDE = 24, INFO = 44, TITLE_LINE = 24;

    /** What the window is like. */
    static final class Window {
        float w, h, top, bottom;
        float smallestDp;
        boolean large, land;
        /** The lyrics or the queue stand beside the rest. */
        boolean paneOpen;
        /** The small buttons are in the safe column at the side, so their row is not here. */
        boolean railed;
        /** The cover may take all the height that is left: the short cover screen of a foldable. */
        boolean fill;
        /** The cover reaches the edges of the screen: nothing stands beside it. */
        boolean stacked;
    }

    final RectF bar = new RectF(), cover = new RectF(), paused = new RectF(), info = new RectF(), options = new RectF(), seek = new RectF(),
            transport = new RectF(), volume = new RectF(), head = new RectF(), pane = new RectF();
    float infoPaused, timesTop;
    /** The status line has a row of its own under the times. */
    boolean statusAlone;

    private static float dp(float v) { return Ui.dpf(v); }

    void place(Window n) {
        float w = n.w, h = n.h, foot = h - n.bottom, middle = CENTRE * w;
        boolean large = n.large, land = n.land, besideQueue = n.paneOpen, beside = land && !besideQueue && !n.stacked;
        bar.set(0, n.top, w, n.top + dp(h >= dp(TALL_ENOUGH) ? BAR : BAR_LOW));
        float columnStart = beside || besideQueue ? middle : 0f, side = MARGIN * w, rowStart = columnStart + side, rowEnd = w - side;
        float infoHeight = dp(INFO), optionsHigh = n.railed ? 0f : dp(OPTIONS), air = large ? 0.017f * h : 0f;
        // from the bottom up
        float under = (land ? 0f : n.smallestDp >= 600 ? 0.06f : large ? 0.037f : 0.045f) * h;
        float end = foot - Math.max(n.fill ? 0f : under, dp(VOLUME + VOLUME_UNDER));
        transport.set(rowStart, end - dp(large && n.smallestDp < 600 ? 72 : 84), rowEnd, end);
        float timesDown = dp(large ? 29 : 23), near = large ? 0.027f * h : dp(8), row = Math.max(near, timesDown + dp(TIMES + STATUS - STATUS_OVER - SEEK));
        float over = beside ? Math.max(large ? n.top + 0.24f * h : 0.2f * h, bar.bottom) : bar.bottom + 0.025f * h + dp(LEAST + 4);
        statusAlone = transport.top - row - dp(SEEK) - optionsHigh - air >= over + infoHeight;
        float seekEnd = transport.top - (statusAlone ? row : near);
        seek.set(rowStart, seekEnd - dp(SEEK), rowEnd, seekEnd);
        float lowest = seek.top - air - optionsHigh;
        timesTop = seek.top + timesDown;
        volume.set(seek.left + dp(SEEK_SIDE), transport.bottom, seek.right - dp(SEEK_SIDE), transport.bottom + dp(VOLUME));
        // from the top down
        float size, small;
        if (besideQueue) {
            float column = (1 - CENTRE) * w;
            boolean big = n.smallestDp >= 800;
            size = land ? Math.min((big ? 0.37f : 0.48f) * column, 0.32f * h) : (big ? 0.64f : 0.68f) * column;
            small = land ? Math.min((big ? 0.32f : 0.37f) * column, 0.28f * h) : (big ? 0.5f : 0.46f) * column;
        } else if (beside) {
            size = Math.min((large ? 0.75f : 0.8f) * middle, 0.75f * h);
            small = Math.max((large ? 0.46f : 0.54f) * middle, dp(SMALLEST));
        } else if (large) {
            size = Math.min(0.38f * w, 0.36f * h);
            small = Math.max(0.25f * w, dp(SMALLEST));
        } else {
            size = Math.min(0.85f * w, (n.smallestDp >= 360 ? 0.37f : n.smallestDp >= 320 ? 0.34f : 0.4f) * h);
            small = Math.max(0.47f * w, dp(SMALLEST));
        }
        float infoTop;
        if (beside) {
            float x = (COVER_START * w + middle) / 2f, y = (n.top + foot) / 2f;
            square(cover, x, y - size / 2f, size);
            float less = Math.min(small, size);
            square(paused, x, y - less / 2f, less);
            infoTop = infoPaused = over;
        } else {
            float x = (columnStart + w) / 2f, from = Math.max((!large ? 0.12f : n.smallestDp >= 800 && !land ? 0.14f : 0.11f) * h, bar.bottom), gap = 0.025f * h;
            float room = lowest - from - gap - infoHeight - dp(4);
            if (n.fill) { size = w - 2 * dp(20); small = Math.max(small, 0.72f * Math.min(size, room)); }
            size = Math.max(0f, Math.min(size, room));
            if (size < dp(LEAST)) size = 0f;
            square(cover, x, from, size);
            float less = Math.min(small, size);
            square(paused, x, from + Math.min(land ? 0f : dp(n.smallestDp >= 800 ? 50 : 30), size - less), less);
            infoTop = size > 0f ? cover.bottom + gap : Math.max(bar.bottom, Math.min(from, lowest - infoHeight));
            infoPaused = size > 0f ? Math.min(paused.bottom + 0.034f * h, Math.max(infoTop, lowest - infoHeight)) : infoTop;
        }
        float across = (1 - WORDS) / 2f * (w - columnStart);
        info.set(columnStart + across, infoTop, w - across, infoTop + infoHeight);
        float optionsTop = land ? Math.max(info.bottom, Math.min(lowest, (info.bottom + lowest) / 2f)) : lowest;
        options.set(rowStart, optionsTop, rowEnd, optionsTop + optionsHigh);
        head.set(columnStart, bar.bottom, w, bar.bottom + dp(HEAD));
        if (besideQueue || beside || large || land) pane.set(0, bar.bottom, middle, foot);
        else pane.set(0, head.bottom, w, seek.top - (n.railed ? dp(8) : dp(OVER_SEEK)));
    }

    private static void square(RectF r, float x, float top, float size) { r.set(x - size / 2f, top, x + size / 2f, top + size); }

    /** {@code t} of the way from {@code a} to {@code b}: the pane comes in or goes. */
    void between(OnePlaces a, OnePlaces b, float t) {
        mix(bar, a.bar, b.bar, t); mix(cover, a.cover, b.cover, t); mix(paused, a.paused, b.paused, t); mix(info, a.info, b.info, t);
        mix(options, a.options, b.options, t); mix(seek, a.seek, b.seek, t); mix(transport, a.transport, b.transport, t);
        mix(volume, a.volume, b.volume, t); mix(head, a.head, b.head, t); mix(pane, a.pane, b.pane, t);
        infoPaused = Ui.lerp(a.infoPaused, b.infoPaused, t);
        timesTop = Ui.lerp(a.timesTop, b.timesTop, t);
        statusAlone = a.statusAlone && b.statusAlone;
    }

    private static void mix(RectF o, RectF a, RectF b, float t) {
        o.set(Ui.lerp(a.left, b.left, t), Ui.lerp(a.top, b.top, t), Ui.lerp(a.right, b.right, t), Ui.lerp(a.bottom, b.bottom, t));
    }

    /** The middle of the {@code i}-th of five buttons in a row; the second and the fourth have a little more room. */
    static float fifth(RectF row, int i) { return row.left + row.width() * (9f + 19f * i) / 94f; }
}
