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
    /** White on the player's clear glass, the theme's own text colour elsewhere. */
    private final int ink;

    /** Room around the glass for its shadow; touches there belong to the list. */
    private static final int ROOM_DP = 18;
    private final Glass.Surface glass = new Glass.Surface();
    private final android.graphics.RenderNode behind = new android.graphics.RenderNode("pick-behind");
    private final android.graphics.RectF shape = new android.graphics.RectF();
    private final android.view.ViewTreeObserver.OnPreDrawListener follow = () -> { followList(); return true; };
    private android.view.ViewTreeObserver watched;
    private long seen;
    /** What lies under the list itself: null = the page colour. */
    private final java.util.function.Consumer<android.graphics.Canvas> ground;
    private final java.util.function.LongSupplier groundBeat;

    PickBar(Context c, Runnable end, Runnable all, OnClickListener more) { this(c, end, all, more, null, null); }

    PickBar(Context c, Runnable end, Runnable all, OnClickListener more,
            java.util.function.Consumer<android.graphics.Canvas> ground, java.util.function.LongSupplier groundBeat) {
        super(c);
        this.ground = ground;
        this.groundBeat = groundBeat;
        setWillNotDraw(false);
        ink = ground != null && !(Ui.eStyle && !Ui.dark) ? 0xFFFFFFFF : Ui.text();
        setGravity(Gravity.CENTER_VERTICAL);
        int room = Ui.dp(ROOM_DP);
        setPadding(room + Ui.dp(6), room, room + Ui.dp(6), room);
        setClickable(true);   // a tap beside a button must not reach the song below
        addView(button(Icons.CLOSE, R.string.cancel, v -> end.run()), new LayoutParams(Ui.dp(44), Ui.dp(44)));
        count = Ui.text(c, "", 14, Ui.semibold, ink);
        count.setPadding(Ui.dp(4), 0, Ui.dp(14), 0);
        addView(count);
        TextView every = Ui.text(c, c.getString(R.string.pick_all), 13.5f, Ui.bold, ink);
        every.setGravity(Gravity.CENTER);
        every.setPadding(Ui.dp(14), 0, Ui.dp(14), 0);
        every.setBackground(Ui.round(Ui.alpha(ink, 0.14f), 100));
        every.setOnClickListener(v -> all.run());
        Ui.press(every, 0.94f);
        addView(every, new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(36)));
        addView(button(Icons.MORE, R.string.more, more), new LayoutParams(Ui.dp(44), Ui.dp(44)));
    }

    private View button(int icon, int description, OnClickListener click) {
        FrameLayout b = new FrameLayout(getContext());
        b.addView(new Icons.IconView(getContext(), icon, 19, ink), new FrameLayout.LayoutParams(Ui.dp(24), Ui.dp(24), Gravity.CENTER));
        b.setContentDescription(getContext().getString(description));
        b.setOnClickListener(click);
        Ui.press(b, 0.9f);
        return b;
    }

    void show(int songs) { count.setText(Ui.songs(getContext(), songs)); invalidate(); }

    /** The pill itself, without the room for its shadow, in window coordinates. */
    android.graphics.RectF pillRect() {
        float[] at = Glass.abs(this);
        float room = Ui.dpf(ROOM_DP);
        return new android.graphics.RectF(at[0] + room, at[1] + room, at[0] + getWidth() - room, at[1] + getHeight() - room);
    }

    /** Only the buttons and the text: they ride along when the pill turns into a menu. */
    void drawContents(android.graphics.Canvas c) { super.dispatchDraw(c); }

    /** This pill's glass: over the player as clear as the buttons at the bottom, elsewhere that of the tab bar. */
    void material(Glass.Surface g) {
        boolean clear = ground != null && !Ui.eStyle;
        g.tint = clear ? Ui.alpha(0xFFFFFFFF, Ui.dark ? 0.06f : 0.12f) : Ui.barTint();
        g.blurDp = clear ? 5.5f : Ui.barBlur();
        g.vibrance = 1.35f;
        g.strokeColor = clear ? 0x58FFFFFF : Ui.glassStroke();
        g.onStage = ground != null && !(Ui.eStyle && !Ui.dark);
        g.refractDp = clear ? 16f : 15f;
        g.edgeDp = clear ? 18f : 20f;
        g.outerDp = 5f;
        g.outerRefractDp = clear ? 5f : 11f;
        g.rim = clear ? 0.46f : 0.32f;
        g.shadowAlpha = 0.12f;
    }

    @Override protected void onDraw(android.graphics.Canvas c) {
        float room = Ui.dpf(ROOM_DP);
        shape.set(room, room, getWidth() - room, getHeight() - room);
        glass.shapes(shape, shape.height() / 2f, null, 0, null, 0);
        material(glass);
        boolean live = c.isHardwareAccelerated() && Ui.glass && !Ui.eStyle && getParent() instanceof ViewGroup;
        if (live) recordBehind((ViewGroup) getParent());
        glass.extra = live ? behind : null;
        glass.draw(c, this, null);
    }

    /** The list under the pill, drawn again for the glass to bend: the pill lies in the same page and cannot use its picture. */
    private void recordBehind(ViewGroup host) {
        behind.setPosition(0, 0, getWidth(), getHeight());
        android.graphics.RecordingCanvas rc = behind.beginRecording(getWidth(), getHeight());
        try {
            rc.translate(-getX(), -getY());
            if (ground != null) ground.accept(rc); else rc.drawColor(Ui.bg());
            for (int i = 0; i < host.getChildCount(); i++) {
                View v = host.getChildAt(i);
                if (v == this) break;
                if (v.getVisibility() != VISIBLE || v.getAlpha() < 0.01f) continue;
                rc.save();
                rc.translate(v.getX(), v.getY());
                rc.clipRect(0, 0, v.getWidth(), v.getHeight());
                rc.translate(-v.getScrollX(), -v.getScrollY());
                v.draw(rc);
                rc.restore();
            }
        } finally { behind.endRecording(); }
    }

    /** Redraws the glass when the list or the ground under it moved, and only then. */
    private void followList() {
        if (!(getParent() instanceof ViewGroup)) return;
        ViewGroup host = (ViewGroup) getParent();
        long now = groundBeat == null ? 0 : groundBeat.getAsLong();
        for (int i = 0; i < host.getChildCount(); i++) {
            View v = host.getChildAt(i);
            if (v == this) break;
            now = now * 31 + v.getScrollY() + v.getVisibility() * 7L + Math.round(v.getY());
        }
        if (now != seen) { seen = now; invalidate(); }
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        watched = getViewTreeObserver();
        watched.addOnPreDrawListener(follow);
    }

    @Override protected void onDetachedFromWindow() {
        if (watched != null && watched.isAlive()) watched.removeOnPreDrawListener(follow);
        getViewTreeObserver().removeOnPreDrawListener(follow);
        super.onDetachedFromWindow();
    }

    @Override public boolean dispatchTouchEvent(android.view.MotionEvent e) {
        float room = Ui.dpf(ROOM_DP);
        if (e.getActionMasked() == android.view.MotionEvent.ACTION_DOWN
                && (e.getX() < room || e.getY() < room || e.getX() > getWidth() - room || e.getY() > getHeight() - room)) return false;
        return super.dispatchTouchEvent(e);
    }

    /** Slides in at the bottom of {@code host}. */
    void enter(FrameLayout host, int bottomMargin) {
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(HEIGHT_DP + ROOM_DP * 2), Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        lp.bottomMargin = bottomMargin - Ui.dp(ROOM_DP);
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
