package com.oneuibook.prism;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * The full-screen player. With the controls hidden the remote drives the music directly (left / right change the
 * song, OK pauses); any other key brings the controls, which leave again after a few seconds of playing.
 */
final class TvPlayer extends FrameLayout {
    private static final long HIDE_MS = 5000, SEEK_STEP = 10_000, SEEK_COMMIT_MS = 650;

    private final TvActivity tv;
    private final TvUi.Backdrop back;
    private final Img.ArtView cover;
    private final LinearLayout left;
    private final TextView title, artist, source, elapsed, total;
    private final TvLyrics lyrics;
    private final LinearLayout controls;
    private final Scrubber scrubber;
    private final TvUi.Pill shuffle, play, repeat, like, words, sleep;
    private final Flash flash;
    private final FrameLayout queue;
    private TvUi.Column queueList;
    private SongList.Queue songs;
    private boolean open, showControls, wantLyrics;
    private String shownTrack;
    private String shownArt = "";
    private long seekTo = -1;
    private final Runnable hide = this::hideControls;
    private final Runnable commit = this::commitSeek;
    private final Runnable clock = new Runnable() {
        @Override public void run() {
            if (!open) return;
            if (showControls) tick();
            postDelayed(this, 500);
        }
    };

    TvPlayer(TvActivity tv) {
        super(tv);
        this.tv = tv;
        setVisibility(GONE);
        setClipChildren(false);
        setClickable(true);
        wantLyrics = MainActivity.prefs(tv).getBoolean("tv_lyrics", true);
        back = new TvUi.Backdrop(tv, 0.85f);
        addView(back, new LayoutParams(-1, -1));

        left = new LinearLayout(tv);
        left.setOrientation(LinearLayout.VERTICAL);
        left.setGravity(Gravity.CENTER_HORIZONTAL);
        int size = Ui.dp(276);
        cover = new Img.ArtView(tv, 14);
        cover.setElevation(Ui.dp(18));
        cover.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(View v, android.graphics.Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), Ui.dpf(14)); }
        });
        cover.onBitmap = b -> { back.setArt(b); tv.tint(b); };
        left.addView(cover, new LinearLayout.LayoutParams(size, size));
        title = TvUi.label(tv, "", 24f, TvUi.TEXT, true);
        title.setEllipsize(android.text.TextUtils.TruncateAt.MARQUEE);
        title.setMarqueeRepeatLimit(-1);
        title.setSelected(true);
        title.setGravity(Gravity.CENTER);
        left.addView(title, TvUi.gap(Ui.dp(340), -2, 0, 22));
        artist = TvUi.label(tv, "", 16f, TvUi.TEXT2, false);
        artist.setGravity(Gravity.CENTER);
        left.addView(artist, TvUi.gap(Ui.dp(340), -2, 0, 7));
        source = TvUi.label(tv, "", 12f, TvUi.TEXT3, false);
        source.setGravity(Gravity.CENTER);
        left.addView(source, TvUi.gap(Ui.dp(340), -2, 0, 8));
        LayoutParams ll = new LayoutParams(Ui.dp(360), -2, Gravity.CENTER);
        addView(left, ll);

        lyrics = new TvLyrics(tv, 27f, false);
        lyrics.onChange = () -> place(true);
        LayoutParams yl = new LayoutParams(Ui.dp(460), -1, Gravity.END);
        yl.rightMargin = Ui.dp(TvUi.SIDE);
        addView(lyrics, yl);

        controls = new LinearLayout(tv);
        controls.setOrientation(LinearLayout.VERTICAL);
        controls.setClipChildren(false);
        controls.setClipToPadding(false);
        controls.setPadding(Ui.dp(TvUi.SIDE), Ui.dp(64), Ui.dp(TvUi.SIDE), Ui.dp(22));
        controls.setBackground(new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0, 0xB3000000}));
        LinearLayout bar = new LinearLayout(tv);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        elapsed = TvUi.label(tv, "0:00", 13f, TvUi.TEXT2, false);
        total = TvUi.label(tv, "0:00", 13f, TvUi.TEXT2, false);
        total.setGravity(Gravity.END);
        bar.addView(elapsed, new LinearLayout.LayoutParams(Ui.dp(54), -2));
        scrubber = new Scrubber(tv);
        bar.addView(scrubber, new LinearLayout.LayoutParams(0, Ui.dp(30), 1f));
        bar.addView(total, new LinearLayout.LayoutParams(Ui.dp(54), -2));
        controls.addView(bar);

        LinearLayout buttons = new LinearLayout(tv);
        buttons.setGravity(Gravity.CENTER);
        buttons.setClipChildren(false);
        shuffle = button(buttons, Icons.SHUFFLE, R.string.shuffle, Player::toggleShuffle);
        button(buttons, Icons.PREV, R.string.tv_previous, Player::prev);
        play = button(buttons, Icons.PLAY, R.string.play, Player::toggle);
        button(buttons, Icons.NEXT, R.string.tv_next, Player::next);
        repeat = button(buttons, Icons.REPEAT, R.string.tv_repeat, Player::cycleRepeat);
        like = button(buttons, Icons.HEART, R.string.lib_liked, Player::toggleLike);
        words = button(buttons, Icons.LYRICS, R.string.lyrics, this::toggleLyrics);
        button(buttons, Icons.OVERRIDE, R.string.override_title, tv::showDevices);
        sleep = button(buttons, Icons.SLEEP, R.string.menu_sleep, tv::sleepMenu);
        button(buttons, Icons.QUEUE, R.string.up_next, () -> queue(true));
        controls.addView(buttons, TvUi.gap(-1, -2, 0, 10));
        controls.setVisibility(INVISIBLE);
        addView(controls, new LayoutParams(-1, -2, Gravity.BOTTOM));

        flash = new Flash(tv);
        addView(flash, new LayoutParams(Ui.dp(96), Ui.dp(96), Gravity.CENTER));
        queue = new FrameLayout(tv);
        queue.setVisibility(GONE);
        queue.setClipChildren(false);
        addView(queue, new LayoutParams(-1, -1));
    }

    private TvUi.Pill button(LinearLayout row, int icon, int name, Runnable click) {
        TvUi.Pill p = new TvUi.Pill(tv, icon, null, () -> { click.run(); stay(); });
        p.setContentDescription(getContext().getString(name));
        row.addView(p, TvUi.gap(Ui.dp(48), Ui.dp(44), row.getChildCount() == 0 ? 0 : 10, 0));
        return p;
    }

    // ------------------------------------------------------------------ open / close
    boolean isOpen() { return open; }

    void open() {
        if (Player.track == null) return;
        if (!open) {
            open = true;
            tv.playerOpened();
            setVisibility(VISIBLE);
            setAlpha(0f);
            setTranslationY(Ui.dp(40));
            animate().alpha(1f).translationY(0).setDuration(420).setInterpolator(Ui.EMPHASIZED).withEndAction(null).start();
            post(clock);
        }
        sync();
        controls(true);
        play.requestFocus();
    }

    void close() {
        if (!open) return;
        open = false;
        removeCallbacks(hide);
        removeCallbacks(clock);
        queue.setVisibility(GONE);
        animate().alpha(0f).translationY(Ui.dp(40)).setDuration(260).setInterpolator(Ui.FLUID)
                .withEndAction(() -> { if (!open) setVisibility(GONE); }).start();
        tv.playerClosed();
    }

    /** Back: queue, then controls, then the player itself. */
    boolean back() {
        if (!open) return false;
        if (queue.getVisibility() == VISIBLE) queue(false);
        else if (showControls && Player.playing) controls(false);
        else close();
        return true;
    }

    private void controls(boolean on) {
        removeCallbacks(hide);
        if (on) postDelayed(hide, HIDE_MS);
        if (on == showControls) return;
        showControls = on;
        if (on) { controls.setVisibility(VISIBLE); tick(); }
        else requestFocusHere();
        controls.animate().alpha(on ? 1f : 0f).translationY(on ? 0 : Ui.dp(24)).setDuration(280).setInterpolator(Ui.EMPHASIZED)
                .withEndAction(() -> { if (!showControls) controls.setVisibility(INVISIBLE); }).start();
        left.animate().translationY(on ? -Ui.dp(52) : 0).setDuration(360).setInterpolator(Ui.EMPHASIZED).start();
    }

    private void requestFocusHere() {
        setFocusable(true);
        setDescendantFocusability(FOCUS_BEFORE_DESCENDANTS);
        requestFocus();
        setDescendantFocusability(FOCUS_AFTER_DESCENDANTS);
    }

    /** B1D6: not under an open menu: hiding the controls takes the focus, and the menu would lose it. */
    private void hideControls() {
        if (tv.menuOpen()) stay();
        else if (Player.playing && seekTo < 0) controls(false);
    }

    private void stay() { removeCallbacks(hide); postDelayed(hide, HIDE_MS); }

    /** Keys while the player is on top; true when used here. */
    boolean key(KeyEvent e) {
        if (!open) return false;
        int k = e.getKeyCode();
        if (queue.getVisibility() == VISIBLE) return false;
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
        if (showControls) {
            if (down) stay();
            if (scrubber.isFocused() && (k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_DPAD_RIGHT)) {
                if (down) scrub(k == KeyEvent.KEYCODE_DPAD_LEFT ? -SEEK_STEP : SEEK_STEP, e.getRepeatCount());
                return true;
            }
            if (k == KeyEvent.KEYCODE_DPAD_DOWN && !scrubber.isFocused()) {
                if (down) queue(true);
                return true;
            }
            return false;
        }
        switch (k) {
            case KeyEvent.KEYCODE_DPAD_LEFT:
                if (down && e.getRepeatCount() == 0) { flash.show(Icons.PREV); Player.prev(); }
                return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                if (down && e.getRepeatCount() == 0) { flash.show(Icons.NEXT); Player.next(); }
                return true;
            case KeyEvent.KEYCODE_DPAD_CENTER:
            case KeyEvent.KEYCODE_ENTER:
            case KeyEvent.KEYCODE_NUMPAD_ENTER:
                if (down && e.getRepeatCount() == 0) {
                    flash.show(Player.playing ? Icons.PAUSE : Icons.PLAY);
                    Player.toggle();
                    if (!Player.playing) { controls(true); play.requestFocus(); }
                }
                return true;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                if (down) queue(true);
                return true;
            case KeyEvent.KEYCODE_DPAD_UP:
                if (down) { controls(true); play.requestFocus(); }
                return true;
            default:
                return false;
        }
    }

    // ------------------------------------------------------------------ seeking
    private void scrub(long step, int held) {
        Player.Track t = Player.track;
        if (t == null || t.duration <= 0) return;
        if (seekTo < 0) seekTo = Player.position();
        seekTo = Math.max(0, Math.min(t.duration - 1000, seekTo + step * (held > 12 ? 3 : 1)));
        tick();
        removeCallbacks(commit);
        postDelayed(commit, SEEK_COMMIT_MS);
    }

    private void commitSeek() {
        if (seekTo < 0) return;
        Player.seek(seekTo);
        seekTo = -1;
        stay();
    }

    private void tick() {
        Player.Track t = Player.track;
        long d = t == null ? 0 : t.duration, at = seekTo >= 0 ? seekTo : Player.position();
        elapsed.setText(Ui.time(at));
        total.setText(Ui.length(d));
        scrubber.set(d <= 0 ? 0 : Ui.clamp(at / (float) d, 0f, 1f));
    }

    // ------------------------------------------------------------------ state
    void sync() {
        Player.Track t = Player.track;
        if (t == null) { if (open) close(); return; }
        if (!open) return;
        if (!java.util.Objects.equals(shownTrack, t.id)) {
            shownTrack = t.id;
            removeCallbacks(commit);
            seekTo = -1;
            lyrics.follow();
            place(false);
            if (queue.getVisibility() == VISIBLE) loadQueue();
        }
        // the cover of a song from another device arrives after the song
        String art = Widgets.nonEmpty(t.art, Widgets.nonEmpty(t.artSmall, ""));
        if (!art.equals(shownArt)) cover.upgradeTo(shownArt = art);
        title.setText(t.name);
        String ad = Player.adStatusText(tv);
        artist.setText(ad.isEmpty() ? t.artist : ad);
        source.setText(sourceLine());
        play.icon.setIcon(Player.playing ? Icons.PAUSE : Icons.PLAY);
        play.setContentDescription(tv.getString(Player.playing ? R.string.tv_pause : R.string.play));
        shuffle.setChosen(Player.shuffle);
        repeat.setChosen(!"off".equals(Player.repeat));
        repeat.icon.setIcon("track".equals(Player.repeat) ? Icons.REPEAT_ONE : Icons.REPEAT);
        like.icon.setIcon(Player.liked ? Icons.HEART_FILL : Icons.HEART);
        words.setChosen(wantLyrics);
        sleep.setChosen(TrackActions.sleepOn());
        cover.animate().scaleX(Player.playing ? 1f : 0.94f).scaleY(Player.playing ? 1f : 0.94f).setDuration(420).setInterpolator(Ui.EMPHASIZED).start();
        lyrics.invalidate();
        if (!Player.playing) controls(true);
        else if (showControls) stay();
        tick();
    }

    private String sourceLine() {
        Player.OverrideTarget remote = Player.overrideRemote;
        if (remote != null) return remote.peerName;
        String s = UnifiedPlaylist.sourceOf(Player.track);
        return "ytm".equals(s) ? tv.getString(R.string.source_ytm) : "tidal".equals(s) ? tv.getString(R.string.source_tidal)
                : "local".equals(s) ? tv.getString(R.string.source_local) : "Spotify";
    }

    private void toggleLyrics() {
        wantLyrics = !wantLyrics;
        MainActivity.prefs(tv).edit().putBoolean("tv_lyrics", wantLyrics).apply();
        words.setChosen(wantLyrics);
        place(true);
    }

    /** Cover in the middle, or at the left beside the lyrics. */
    private void place(boolean animate) {
        boolean side = wantLyrics && lyrics.hasLyrics();
        float x = side ? -(getWidth() > 0 ? getWidth() : Ui.screenW) * 0.245f : 0;
        if (!animate || !open) {
            left.setTranslationX(x);
            lyrics.setAlpha(side ? 1f : 0f);
        } else {
            left.animate().translationX(x).setDuration(520).setInterpolator(Ui.EMPHASIZED).start();
            lyrics.animate().alpha(side ? 1f : 0f).setDuration(360).start();
        }
    }

    // ------------------------------------------------------------------ up next
    private void queue(boolean on) {
        if (on == (queue.getVisibility() == VISIBLE)) return;
        removeCallbacks(hide);
        if (!on) {
            queue.animate().alpha(0f).translationY(Ui.dp(30)).setDuration(200).withEndAction(() -> queue.setVisibility(GONE)).start();
            queue.setVisibility(INVISIBLE);
            if (showControls) { play.requestFocus(); stay(); } else requestFocusHere();
            return;
        }
        queue.removeAllViews();
        queue.setBackgroundColor(0xE6000000);
        queue.setAlpha(0f);
        queue.setTranslationY(Ui.dp(30));
        queue.setVisibility(VISIBLE);
        queue.animate().alpha(1f).translationY(0).setDuration(300).setInterpolator(Ui.EMPHASIZED).start();
        loadQueue();
    }

    private void loadQueue() {
        SongList.queue(q -> {
            if (queue.getVisibility() != VISIBLE) return;
            songs = q;
            queue.removeAllViews();
            queueList = new TvUi.Column(tv);
            queueList.centred = true;
            queueList.content.setPadding(Ui.dp(150), Ui.dp(44), Ui.dp(150), Ui.dp(60));
            queueList.content.addView(TvUi.label(tv, tv.getString(q.tracks.isEmpty() ? R.string.queue_empty : R.string.up_next), 22f, TvUi.TEXT, true),
                    TvUi.gap(-1, -2, 12, 0));
            View at = null;
            int from = Math.max(0, q.index - 3), to = Math.min(q.tracks.size(), q.index + 60);
            for (int i = from; i < to; i++) {
                final int k = i;
                Player.Track t = q.tracks.get(i);
                TvUi.Row r = new TvUi.Row(tv, 0, Widgets.nonEmpty(t.artSmall, Widgets.nonEmpty(t.art, "")), t.name, t.artist,
                        t.duration > 0 ? Ui.time(t.duration) : "", () -> { SongList.jumpTo(songs, k); queue(false); });
                r.setCurrent(i == q.index);
                queueList.content.addView(r, TvUi.gap(-1, -2, 0, i == from ? 14 : 2));
                if (i == q.index || at == null) at = r;
            }
            queue.addView(queueList, new LayoutParams(-1, -1));
            if (at != null) at.requestFocus(); else { queue.setFocusable(true); queue.requestFocus(); }
        });
    }

    // ------------------------------------------------------------------ parts
    private static final class Scrubber extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private float at, thick;

        Scrubber(Context c) {
            super(c);
            setFocusable(true);
            setOnFocusChangeListener((v, on) -> Ui.animate(thick, on ? 1f : 0f, 220, Ui.EMPHASIZED, a -> { thick = (float) a.getAnimatedValue(); invalidate(); }));
            setOnClickListener(v -> Player.toggle());
            setContentDescription(c.getString(R.string.tv_seek));
        }

        void set(float v) { at = v; invalidate(); }

        @Override protected void onDraw(Canvas c) {
            float h = Ui.dpf(Ui.lerp(5, 9, thick)), y = getHeight() / 2f, pad = Ui.dpf(8), w = getWidth() - 2 * pad;
            p.setColor(0x40FFFFFF);
            c.drawRoundRect(pad, y - h / 2, pad + w, y + h / 2, h / 2, h / 2, p);
            p.setColor(TvUi.WHITE);
            c.drawRoundRect(pad, y - h / 2, pad + Math.max(h, w * at), y + h / 2, h / 2, h / 2, p);
            if (thick > 0.01f) c.drawCircle(pad + w * at, y, Ui.dpf(9) * thick, p);
        }
    }

    /** What a hidden-controls key press did. */
    private static final class Flash extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int icon;

        Flash(Context c) { super(c); setAlpha(0f); p.setColor(0x80000000); }

        void show(int id) {
            icon = id;
            invalidate();
            animate().cancel();
            setAlpha(1f);
            setScaleX(0.8f);
            setScaleY(0.8f);
            animate().scaleX(1.1f).scaleY(1.1f).alpha(0f).setStartDelay(120).setDuration(620).setInterpolator(Ui.FLUID_OUT).start();
        }

        @Override protected void onDraw(Canvas c) {
            c.drawCircle(getWidth() / 2f, getHeight() / 2f, getWidth() / 2f, p);
            if (icon != 0) Icons.draw(c, icon, getWidth() / 2f, getHeight() / 2f, Ui.dpf(40), TvUi.WHITE);
        }
    }
}
