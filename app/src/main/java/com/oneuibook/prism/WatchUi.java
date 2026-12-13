package com.oneuibook.prism;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** Pieces of the watch screens, drawn for a round display. */
final class WatchUi {
    private WatchUi() {}

    static final int PLATE = 0x2BFFFFFF;

    static void tick(View v) { v.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK); }

    /** Takes the crown. */
    interface Turns { void turn(float clicks); }

    /** Centres a view at a fraction of the screen. */
    static void at(ViewGroup parent, View v, float cx, float cy, int w, int h) {
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(w, h);
        lp.leftMargin = Math.round(Ui.screenW * cx - w / 2f);
        lp.topMargin = Math.round(Ui.screenH * cy - h / 2f);
        parent.addView(v, lp);
    }

    // ------------------------------------------------------------------ list
    /** Entries shrink and fade towards the top and bottom edge, and the crown scrolls. */
    static final class ListPage extends FrameLayout implements Turns {
        final LinearLayout content;
        private final ScrollView scroll;
        private float carry;

        ListPage(Context c, String title) {
            super(c);
            setBackgroundColor(0xFF000000);
            scroll = new ScrollView(c) {
                @Override protected void onScrollChanged(int l, int t, int ol, int ot) { super.onScrollChanged(l, t, ol, ot); curve(); }
                @Override protected void onLayout(boolean ch, int l, int t, int r, int b) { super.onLayout(ch, l, t, r, b); curve(); }
            };
            scroll.setVerticalScrollBarEnabled(false);
            scroll.setOverScrollMode(OVER_SCROLL_NEVER);
            content = new LinearLayout(c);
            content.setOrientation(LinearLayout.VERTICAL);
            int side = Math.round(Ui.screenW * 0.06f);
            content.setPadding(side, Math.round(Ui.screenW * 0.14f), side, Math.round(Ui.screenW * 0.34f));
            scroll.addView(content, new FrameLayout.LayoutParams(-1, -2));
            addView(scroll, new LayoutParams(-1, -1));
            TextView t = label(title, 15f, TvUi.TEXT, true);
            t.setPadding(Ui.dp(26), 0, Ui.dp(26), Ui.dp(8));
        }

        private TextView label(String s, float size, int color, boolean strong) {
            TextView t = TvUi.label(getContext(), s, size, color, strong);
            t.setGravity(Gravity.CENTER);
            content.addView(t, new LinearLayout.LayoutParams(-1, -2));
            return t;
        }

        Row row(int icon, String title, String sub, Runnable click) {
            Row r = new Row(getContext(), icon, title, sub, click);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.bottomMargin = Ui.dp(5);
            content.addView(r, lp);
            return r;
        }

        void text(String s) {
            TextView t = label(s, 13f, TvUi.TEXT2, false);
            t.setSingleLine(false);
            t.setPadding(Ui.dp(12), Ui.dp(6), Ui.dp(12), Ui.dp(10));
        }

        void head(String s) { label(s, 12.5f, TvUi.TEXT2, true).setPadding(Ui.dp(20), Ui.dp(10), Ui.dp(20), Ui.dp(6)); }

        /** Drops everything below the title. */
        void clear() { while (content.getChildCount() > 1) content.removeViewAt(1); }

        void show(View v) { scroll.post(() -> scroll.scrollTo(0, Math.max(0, v.getTop() - (getHeight() - v.getHeight()) / 2))); }

        private void curve() {
            float half = getHeight() / 2f;
            if (half <= 0) return;
            for (int i = 0; i < content.getChildCount(); i++) {
                View v = content.getChildAt(i);
                float off = Math.abs(v.getTop() + v.getHeight() / 2f - scroll.getScrollY() - half) / half;
                float k = Ui.clamp((off - 0.55f) / 0.6f, 0f, 1f);
                v.setScaleX(1f - 0.2f * k);
                v.setScaleY(1f - 0.2f * k);
                v.setAlpha(1f - 0.65f * k);
            }
        }

        @Override public void turn(float clicks) {
            carry += clicks * Ui.dpf(34);
            int px = (int) carry, was = scroll.getScrollY();
            carry -= px;
            scroll.scrollBy(0, px);
            if (scroll.getScrollY() != was) tick(this);
        }
    }

    static final class Row extends LinearLayout {
        final TvUi.IconView icon;
        private final TextView sub;

        Row(Context c, int iconId, String text, String subText, Runnable click) {
            super(c);
            setGravity(Gravity.CENTER_VERTICAL);
            setPadding(Ui.dp(iconId == 0 ? 18 : 12), Ui.dp(7), Ui.dp(16), Ui.dp(7));
            setMinimumHeight(Ui.dp(50));
            setBackground(Ui.round(PLATE, 26));
            icon = iconId == 0 ? null : new TvUi.IconView(c, iconId);
            if (icon != null) {
                icon.size = 20;
                LayoutParams il = new LayoutParams(Ui.dp(28), Ui.dp(28));
                il.rightMargin = Ui.dp(8);
                addView(icon, il);
            }
            LinearLayout texts = new LinearLayout(c);
            texts.setOrientation(VERTICAL);
            texts.addView(TvUi.label(c, text, 14.5f, TvUi.TEXT, true));
            sub = TvUi.label(c, subText, 12f, TvUi.TEXT2, false);
            texts.addView(sub);
            sub(subText);
            addView(texts, new LayoutParams(0, -2, 1f));
            if (click != null) setOnClickListener(v -> { tick(v); click.run(); });
        }

        void sub(String s) { sub.setText(s); sub.setVisibility(s == null || s.isEmpty() ? GONE : VISIBLE); }
        Row on(boolean on) { setBackground(Ui.round(on ? 0x66FFFFFF : PLATE, 26)); return this; }
    }

    // ------------------------------------------------------------------ round button
    static final class Round extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float size;
        private final int plate;
        private int icon;
        private boolean on;

        Round(Context c, int icon, float iconDp, int plate, String name, Runnable click) {
            super(c);
            this.icon = icon;
            this.size = iconDp;
            this.plate = plate;
            setContentDescription(name);
            setOnClickListener(v -> { tick(v); click.run(); });
        }

        void set(int id, boolean chosen) { if (icon != id || on != chosen) { icon = id; on = chosen; invalidate(); } }

        @Override public boolean onTouchEvent(MotionEvent e) {
            int a = e.getActionMasked();
            if (a == MotionEvent.ACTION_DOWN) animate().scaleX(0.88f).scaleY(0.88f).setDuration(90).start();
            else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) animate().scaleX(1f).scaleY(1f).setDuration(220).start();
            return super.onTouchEvent(e);
        }

        @Override protected void onDraw(Canvas c) {
            float x = getWidth() / 2f, y = getHeight() / 2f;
            p.setColor(on ? 0x80FFFFFF : plate);
            if (p.getAlpha() > 0) c.drawCircle(x, y, Math.min(x, y), p);
            Icons.draw(c, icon, x, y, Ui.dpf(size), TvUi.WHITE);
        }
    }

    // ------------------------------------------------------------------ cover with the progress ring
    /** Tap: play or pause. Hold: scrub by turning a finger around it or with the crown. */
    static final class Disc extends FrameLayout {
        private static final long COMMIT_MS = 1200, CROWN_MS = 5000;
        private final Img.ArtView art;
        private final View glyph;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private final Runnable commit = this::commit;
        private final Runnable hold = () -> scrub(true);
        private long seekTo = -1;
        private boolean scrubbing, pressed, paused;
        private float shown, downX, downY, lastAngle;
        Runnable onScrub;

        Disc(Context c) {
            super(c);
            setWillNotDraw(false);
            setContentDescription(c.getString(R.string.play));
            art = new Img.ArtView(c, 999);
            art.circle = true;
            addView(art, inRing());
            glyph = new View(c) {
                @Override protected void onDraw(Canvas cv) {
                    float x = getWidth() / 2f;
                    p.setStyle(Paint.Style.FILL);
                    p.setColor(Ui.alpha(0xFF000000, 0.45f * shown));
                    cv.drawCircle(x, x, x, p);
                    if (shown > 0.02f) Icons.draw(cv, Icons.PLAY, x, x, Ui.dpf(34), Ui.alpha(0xFFFFFFFF, shown));
                }
            };
            addView(glyph, inRing());
            setOnClickListener(v -> WatchRemote.toggle());
        }

        private static LayoutParams inRing() {
            LayoutParams lp = new LayoutParams(-1, -1);
            int m = Ui.dp(7);
            lp.setMargins(m, m, m, m);
            return lp;
        }

        void setArt(android.graphics.Bitmap b, String url) {
            if (url != null && !url.isEmpty()) { art.setUrl(url); return; }
            art.url = null;
            art.setBitmap(b, true);
        }

        void sync() {
            boolean now = !WatchRemote.playing() && !WatchRemote.loading();
            if (now != paused) {
                paused = now;
                Ui.animate(shown, now ? 1f : 0f, 220, Ui.STANDARD, a -> { shown = (float) a.getAnimatedValue(); glyph.invalidate(); });
            }
            invalidate();
        }

        boolean scrubbing() { return scrubbing; }
        long shownPosition() { return seekTo >= 0 ? seekTo : WatchRemote.position(); }

        private void scrub(boolean on) {
            Player.Track t = WatchRemote.track();
            if (scrubbing == on || on && (t == null || t.duration <= 0)) return;
            scrubbing = on;
            if (on) {
                performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
                seekTo = WatchRemote.position();
                commitSoon();
            }
            animate().scaleX(on ? 1.08f : 1f).scaleY(on ? 1.08f : 1f).setDuration(260).setInterpolator(Ui.EMPHASIZED).start();
            if (onScrub != null) onScrub.run();
            invalidate();
        }

        private void commitSoon() { removeCallbacks(commit); postDelayed(commit, COMMIT_MS); }

        private void commit() {
            if (pressed) { commitSoon(); return; }
            long to = seekTo;
            seekTo = -1;
            if (to >= 0) WatchRemote.seek(to);
            scrub(false);
        }

        private void move(long by) {
            Player.Track t = WatchRemote.track();
            if (t == null) return;
            seekTo = Math.max(0, Math.min(t.duration - 500, seekTo + by));
            commitSoon();
            if (onScrub != null) onScrub.run();
            invalidate();
        }

        void turn(float clicks) { move((long) (clicks * CROWN_MS)); tick(this); }

        private float angle(MotionEvent e) { return (float) Math.toDegrees(Math.atan2(e.getY() - getHeight() / 2f, e.getX() - getWidth() / 2f)); }
        private double moved(MotionEvent e) { return Math.hypot(e.getX() - downX, e.getY() - downY); }

        @Override public boolean onInterceptTouchEvent(MotionEvent e) { return true; }

        @Override public boolean onTouchEvent(MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    pressed = true;
                    downX = e.getX();
                    downY = e.getY();
                    lastAngle = angle(e);
                    if (scrubbing) getParent().requestDisallowInterceptTouchEvent(true);
                    else postDelayed(hold, ViewConfiguration.getLongPressTimeout());
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (scrubbing) drag(e);
                    else if (moved(e) > ViewConfiguration.get(getContext()).getScaledTouchSlop()) removeCallbacks(hold);
                    break;
                case MotionEvent.ACTION_UP:
                    pressed = false;
                    removeCallbacks(hold);
                    if (scrubbing) commitSoon();
                    else if (moved(e) < Ui.dpf(12)) { tick(this); performClick(); }
                    break;
                case MotionEvent.ACTION_CANCEL:
                    pressed = false;
                    removeCallbacks(hold);
                    break;
                default: break;
            }
            return true;
        }

        private void drag(MotionEvent e) {
            getParent().requestDisallowInterceptTouchEvent(true);
            float a = angle(e), d = a - lastAngle;
            if (d > 180) d -= 360; else if (d < -180) d += 360;
            lastAngle = a;
            Player.Track t = WatchRemote.track();
            if (t != null) move((long) (d / 360f * t.duration));
        }

        @Override protected void onDraw(Canvas c) {
            float w = Ui.dpf(scrubbing ? 5 : 3.5f);
            r.set(w, w, getWidth() - w, getHeight() - w);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(w);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setColor(0x38FFFFFF);
            c.drawOval(r, p);
            p.setColor(TvUi.WHITE);
            if (WatchRemote.loading() && !scrubbing) {
                c.drawArc(r, (android.os.SystemClock.uptimeMillis() % 1000) * 0.36f - 90, 80, false, p);
                if (isShown()) postInvalidateOnAnimation();
                return;
            }
            Player.Track t = WatchRemote.track();
            float k = t == null || t.duration <= 0 ? 0 : Ui.clamp(shownPosition() / (float) t.duration, 0f, 1f);
            if (k > 0) c.drawArc(r, -90, 360 * k, false, p);
            if (!scrubbing) return;
            double a = Math.toRadians(360 * k - 90);
            p.setStyle(Paint.Style.FILL);
            c.drawCircle(r.centerX() + (float) Math.cos(a) * r.width() / 2, r.centerY() + (float) Math.sin(a) * r.width() / 2, Ui.dpf(5), p);
        }
    }

    // ------------------------------------------------------------------ volume
    /** Arc at the right edge, next to the crown; leaves by itself. */
    static final class VolumeArc extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private final Runnable leave = () -> animate().alpha(0f).setDuration(260).start();
        private float v;

        VolumeArc(Context c) { super(c); setAlpha(0f); }

        void show(float volume) {
            v = volume;
            animate().cancel();
            setAlpha(1f);
            invalidate();
            removeCallbacks(leave);
            postDelayed(leave, 1200);
        }

        @Override protected void onDraw(Canvas c) {
            float in = Ui.dpf(6);
            r.set(in, in, getWidth() - in, getHeight() - in);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeWidth(Ui.dpf(6));
            p.setColor(0x4DFFFFFF);
            c.drawArc(r, 28, -56, false, p);
            p.setColor(TvUi.WHITE);
            if (v > 0.005f) c.drawArc(r, 28, -56 * v, false, p);
        }
    }

    // ------------------------------------------------------------------ pages
    /** A stack of pages; the top one leaves with a swipe to the right or the Back button. */
    static final class Stack extends FrameLayout {
        private final float slop;
        private float downX, downY;
        private boolean dragging;
        private VelocityTracker speed;
        Runnable onEmpty;

        Stack(Context c) { super(c); slop = ViewConfiguration.get(c).getScaledTouchSlop() * 1.5f; }

        View top() { return getChildAt(getChildCount() - 1); }

        void push(View page) {
            View under = top();
            addView(page, new LayoutParams(-1, -1));
            page.setTranslationX(Ui.screenW);
            page.animate().translationX(0).setDuration(300).setInterpolator(Ui.EMPHASIZED)
                    .withEndAction(() -> { if (under != null && under != top()) under.setVisibility(INVISIBLE); }).start();
        }

        boolean pop() {
            if (getChildCount() < 2) return false;
            View v = top();
            getChildAt(getChildCount() - 2).setVisibility(VISIBLE);
            // out of the stack at once, so that a second Back meets the page below
            getOverlay().add(v);
            v.animate().translationX(getWidth()).setDuration(220).setInterpolator(Ui.FLUID).withEndAction(() -> getOverlay().remove(v)).start();
            return true;
        }

        @Override public boolean onInterceptTouchEvent(MotionEvent e) {
            if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
                downX = e.getX();
                downY = e.getY();
                dragging = false;
            } else if (e.getActionMasked() == MotionEvent.ACTION_MOVE) {
                float dx = e.getX() - downX;
                if (dx > slop && dx > 1.6f * Math.abs(e.getY() - downY)) {
                    dragging = true;
                    if (getChildCount() > 1) getChildAt(getChildCount() - 2).setVisibility(VISIBLE);
                }
            }
            return dragging;
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            int a = e.getActionMasked();
            if (a != MotionEvent.ACTION_DOWN && !dragging) return onInterceptTouchEvent(e) || true;
            if (speed == null) speed = VelocityTracker.obtain();
            speed.addMovement(e);
            if (a == MotionEvent.ACTION_MOVE) {
                top().setTranslationX(Math.max(0, e.getX() - downX));
            } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_CANCEL) {
                speed.computeCurrentVelocity(1000);
                boolean away = a == MotionEvent.ACTION_UP && (e.getX() - downX > getWidth() * 0.4f || speed.getXVelocity() > Ui.dpf(500));
                speed.recycle();
                speed = null;
                dragging = false;
                if (!away) top().animate().translationX(0).setDuration(200).start();
                else if (!pop() && onEmpty != null) onEmpty.run();
            }
            return true;
        }
    }
}
