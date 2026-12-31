package com.oneuibook.prism;

import android.app.Activity;
import android.app.RemoteInput;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.view.Gravity;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONObject;

import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/**
 * Prism on Wear OS: a remote for the phone, and a player of its own for YouTube Music and for songs handed over from
 * the phone. Hold the cover to scrub; the crown changes the volume.
 */
public final class WatchActivity extends Activity {
    private static final long ASK_MS = 30_000, SEARCH_MS = 8000;
    private static final int TYPED = 7;
    private static boolean serviceHooked;
    static boolean visible;

    private WatchUi.Stack stack;
    private FrameLayout root, ambient;
    private NowPage now;
    private TextView ambientText;
    private WatchAmbient always;
    private Consumer<String> typed;
    private final Runnable changed = this::sync;
    private final Runnable ask = new Runnable() {
        @Override public void run() {
            if (!visible) return;
            WatchRemote.refresh(WatchActivity.this);
            root.postDelayed(this, WatchRemote.connected() || !WatchRemote.searched ? ASK_MS : SEARCH_MS);
        }
    };

    @Override protected void attachBaseContext(Context base) {
        String lang = MainActivity.prefs(base).getString("lang", "system");
        if (!"system".equals(lang)) {
            Configuration cfg = new Configuration(base.getResources().getConfiguration());
            cfg.setLocale(new Locale(lang));
            base = base.createConfigurationContext(cfg);
        }
        super.attachBaseContext(base);
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        // exported for Wear's remote-media launch; anywhere else it opens the normal app
        if (!FormFactor.isWatch(this)) { startActivity(new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); finish(); return; }
        // the manifest opts in to the new Back dispatch, which no longer calls onBackPressed by itself
        if (android.os.Build.VERSION.SDK_INT >= 33)
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::onBackPressed);
        android.content.SharedPreferences p = MainActivity.prefs(this);
        Ui.init(this, p);
        Ui.dark = true;
        Spotify.init(p);
        Tidal.init(this, p);
        Img.init(this);
        LocalMusic.app = YouTubeMusic.app = getApplicationContext();
        if (!serviceHooked) {
            serviceHooked = true;
            Context app = getApplicationContext();
            Player.listeners.add(() -> LocalMusic.PlaybackService.update(app));
            Player.listeners.add(WatchRemote::changed);
            WatchTile.watchState(app);
        }
        build();
        WatchRemote.listeners.add(changed);
        always = WatchAmbient.attach(this, this::setAmbient);
        if (android.os.Build.VERSION.SDK_INT >= 33 && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 8);
    }

    private void build() {
        root = new FrameLayout(this);
        root.setBackgroundColor(0xFF000000);
        stack = new WatchUi.Stack(this);
        stack.onEmpty = this::finish;
        now = new NowPage(this);
        stack.addView(now, new FrameLayout.LayoutParams(-1, -1));
        root.addView(stack, new FrameLayout.LayoutParams(-1, -1));
        ambient = new FrameLayout(this);
        ambient.setBackgroundColor(0xFF000000);
        ambient.setVisibility(View.GONE);
        ambientText = TvUi.label(this, "", 16f, 0xB3FFFFFF, false);
        ambientText.setSingleLine(false);
        ambientText.setMaxLines(4);
        ambientText.setGravity(Gravity.CENTER);
        ambient.addView(ambientText, new FrameLayout.LayoutParams(Math.round(Ui.screenW * 0.7f), -2, Gravity.CENTER));
        root.addView(ambient, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);
    }

    // ------------------------------------------------------------------ life cycle
    @Override protected void onResume() {
        super.onResume();
        visible = true;
        MainActivity.isForeground = true;
        if (always != null) always.resume();
        Player.start(this);
        root.removeCallbacks(ask);
        root.post(ask);
        listen();
        sync();
    }

    /** The watch is reachable for Override only while Prism shows or plays: an open socket costs battery. */
    void listen() {
        OverrideService.setListener(new OverrideService.Listener() {
            @Override public void onPeersChanged(List<OverrideService.Peer> peers) {
                View v = stack.top();
                if (v instanceof WatchPages.Devices) ((WatchPages.Devices) v).peers();
            }
            @Override public void onIncomingOverride(JSONObject msg) { Player.handleIncomingOverrideBackground(WatchActivity.this, msg); home(); }
            @Override public void onRemoteControl(JSONObject msg) { Player.handleRemoteControlBackground(WatchActivity.this, msg); }
            @Override public void onPullRequest(JSONObject msg) { Player.handlePullRequest(WatchActivity.this, msg); }
        });
        OverrideService.syncConfig(this);
    }

    @Override protected void onPause() {
        super.onPause();
        MainActivity.isForeground = false;
        if (always != null) always.pause();
        Player.stop();
    }

    @Override protected void onStop() {
        super.onStop();
        if (always != null) always.stop();
        visible = false;
        root.removeCallbacks(ask);
        WatchRemote.leave();
        if (!Player.playing) OverrideService.stop();
    }

    @Override protected void onDestroy() {
        WatchRemote.listeners.remove(changed);
        if (always != null) always.destroy();
        OverrideService.releaseListener(getApplicationContext());
        super.onDestroy();
    }

    @Override public void onBackPressed() { if (!stack.pop()) finish(); }

    private void sync() {
        now.sync();
        View v = stack.top();
        if (v instanceof WatchPages.Live) ((WatchPages.Live) v).sync();
        if (ambient.getVisibility() == View.VISIBLE) fillAmbient();
    }

    void open(View page) { stack.push(page); }

    /** Back to the now-playing page. */
    void home() {
        for (int i = stack.getChildCount() - 2; i > 0; i--) stack.removeViewAt(i);
        stack.pop();
    }

    void toast(int res) { toast(getString(res)); }
    void toast(String s) { android.widget.Toast.makeText(this, s, android.widget.Toast.LENGTH_SHORT).show(); }

    // ------------------------------------------------------------------ always-on display
    private void setAmbient(boolean on) {
        ambient.setVisibility(on ? View.VISIBLE : View.GONE);
        stack.setVisibility(on ? View.INVISIBLE : View.VISIBLE);
        if (on) fillAmbient();
    }

    /** Text only, in another spot every minute, so that nothing burns in. */
    private void fillAmbient() {
        Player.Track t = WatchRemote.track();
        ambientText.setText(t == null ? "Prism" : t.name + "\n" + t.artist);
        long minute = System.currentTimeMillis() / 60_000;
        ambientText.setTranslationX(Ui.dp(5) * (minute % 3 - 1));
        ambientText.setTranslationY(Ui.dp(5) * (minute / 3 % 3 - 1));
    }

    // ------------------------------------------------------------------ crown, keyboard, voice
    @Override public boolean dispatchGenericMotionEvent(MotionEvent e) {
        if (e.getAction() == MotionEvent.ACTION_SCROLL && e.isFromSource(InputDevice.SOURCE_ROTARY_ENCODER)) {
            float px = -e.getAxisValue(MotionEvent.AXIS_SCROLL) * ViewConfiguration.get(this).getScaledVerticalScrollFactor();
            View v = stack.top();
            if (v instanceof WatchUi.Turns) ((WatchUi.Turns) v).turn(px / Ui.dpf(34));
            return true;
        }
        return super.dispatchGenericMotionEvent(e);
    }

    void ask(int title, Consumer<String> done) {
        typed = done;
        RemoteInput in = new RemoteInput.Builder("text").setLabel(getString(title)).build();
        Intent i = new Intent("android.support.wearable.input.action.REMOTE_INPUT")
                .putExtra("android.support.wearable.input.extra.REMOTE_INPUTS", new RemoteInput[]{in});
        try { startActivityForResult(i, TYPED); } catch (Exception e) { toast(R.string.load_failed); }
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (code != TYPED) return;
        Bundle b = result == RESULT_OK && data != null ? RemoteInput.getResultsFromIntent(data) : null;
        CharSequence s = b == null ? null : b.getCharSequence("text");
        if (s != null && typed != null && !s.toString().trim().isEmpty()) typed.accept(s.toString().trim());
        typed = null;
    }

    // ------------------------------------------------------------------ now playing
    static final class NowPage extends FrameLayout implements WatchUi.Turns {
        private static final float VOLUME_STEP = 0.045f;
        private final WatchActivity w;
        private final TvUi.Backdrop back;
        private final WatchUi.Disc disc;
        private final TextView title, artist, time;
        private final WatchUi.Round like;
        private final View[] player;
        private final WatchUi.VolumeArc volume;
        private final FrameLayout empty;
        private final TextView emptyText;
        private Bitmap shownArt;
        private String shownUrl = "";
        private final Runnable clock = new Runnable() {
            @Override public void run() {
                if (!isAttachedToWindow()) return;
                if (visible) { disc.invalidate(); if (disc.scrubbing()) showTime(); }
                postDelayed(this, 1000);
            }
        };

        NowPage(WatchActivity w) {
            super(w);
            this.w = w;
            setBackgroundColor(0xFF000000);
            back = new TvUi.Backdrop(w, 0.75f);
            addView(back, new LayoutParams(-1, -1));
            int d = Ui.screenW, big = Math.round(d * 0.5f), side = Math.round(d * 0.2f), chip = Math.round(d * 0.175f);
            artist = text(12.5f, TvUi.TEXT2, 0.115f, 0.5f, 18);
            title = text(16f, TvUi.TEXT, 0.205f, 0.68f, 24);
            title.setEllipsize(android.text.TextUtils.TruncateAt.MARQUEE);
            title.setMarqueeRepeatLimit(-1);
            title.setSelected(true);
            time = text(16f, TvUi.TEXT, 0.205f, 0.68f, 24);
            time.setVisibility(GONE);
            WatchUi.Round prev = button(Icons.PREV, 24, 0, R.string.tv_previous, WatchRemote::prev, 0.125f, 0.52f, side);
            WatchUi.Round next = button(Icons.NEXT, 24, 0, R.string.tv_next, WatchRemote::next, 0.875f, 0.52f, side);
            disc = new WatchUi.Disc(w);
            disc.onScrub = this::showTime;
            WatchUi.at(this, disc, 0.5f, 0.52f, big, big);
            like = button(Icons.HEART, 19, WatchUi.PLATE, R.string.lib_liked, WatchRemote::like, 0.29f, 0.845f, chip);
            WatchUi.Round queue = button(Icons.QUEUE, 19, WatchUi.PLATE, R.string.up_next, () -> w.open(new WatchPages.Queue(w)), 0.5f, 0.885f, chip);
            WatchUi.Round more = button(Icons.MORE, 19, WatchUi.PLATE, R.string.more, () -> w.open(new WatchPages.More(w)), 0.71f, 0.845f, chip);
            player = new View[]{disc, artist, prev, next, like, queue, more};

            empty = new FrameLayout(w);
            LinearLayout box = new LinearLayout(w);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setGravity(Gravity.CENTER_HORIZONTAL);
            TvUi.IconView mark = new TvUi.IconView(w, Icons.PRISM);
            mark.size = 30;
            box.addView(mark, new LinearLayout.LayoutParams(Ui.dp(40), Ui.dp(40)));
            emptyText = TvUi.label(w, "", 13f, TvUi.TEXT2, false);
            emptyText.setSingleLine(false);
            emptyText.setGravity(Gravity.CENTER);
            emptyText.setPadding(0, Ui.dp(6), 0, Ui.dp(10));
            box.addView(emptyText);
            box.addView(new WatchUi.Row(w, Icons.LIBRARY, w.getString(R.string.tab_library), null, () -> w.open(new WatchPages.Browse(w))), TvUi.gap(-1, -2, 0, 0));
            box.addView(new WatchUi.Row(w, Icons.MORE, w.getString(R.string.more), null, () -> w.open(new WatchPages.More(w))), TvUi.gap(-1, -2, 0, 5));
            empty.addView(box, new LayoutParams(Math.round(d * 0.74f), -2, Gravity.CENTER));
            addView(empty, new LayoutParams(-1, -1));
            volume = new WatchUi.VolumeArc(w);
            addView(volume, new LayoutParams(-1, -1));
        }

        private TextView text(float size, int color, float y, float width, int heightDp) {
            TextView t = TvUi.label(w, "", size, color, color == TvUi.TEXT);
            t.setGravity(Gravity.CENTER);
            WatchUi.at(this, t, 0.5f, y, Math.round(Ui.screenW * width), Ui.dp(heightDp));
            return t;
        }

        private WatchUi.Round button(int icon, float size, int plate, int name, Runnable click, float x, float y, int px) {
            WatchUi.Round b = new WatchUi.Round(w, icon, size, plate, w.getString(name), click);
            WatchUi.at(this, b, x, y, px, px);
            return b;
        }

        @Override protected void onAttachedToWindow() { super.onAttachedToWindow(); post(clock); }
        @Override protected void onDetachedFromWindow() { super.onDetachedFromWindow(); removeCallbacks(clock); }

        private void showTime() {
            Player.Track t = WatchRemote.track();
            boolean on = disc.scrubbing() && t != null;
            time.setVisibility(on ? VISIBLE : GONE);
            title.setVisibility(on || t == null ? GONE : VISIBLE);
            if (on) time.setText(Ui.time(disc.shownPosition()) + " / " + Ui.length(t.duration));
        }

        void sync() {
            Player.Track t = WatchRemote.track();
            boolean none = t == null;
            empty.setVisibility(none ? VISIBLE : GONE);
            for (View v : player) v.setVisibility(none ? GONE : VISIBLE);
            showTime();
            if (none) {
                emptyText.setText(!WatchRemote.searched ? w.getString(R.string.loading)
                        : WatchRemote.connected() ? w.getString(R.string.watch_nothing_on, WatchRemote.phoneName) : w.getString(R.string.watch_no_phone));
                return;
            }
            if (!t.name.contentEquals(title.getText())) title.setText(t.name);
            artist.setText(t.artist);
            showArt(t);
            like.set(WatchRemote.liked() ? Icons.HEART_FILL : Icons.HEART, false);
            disc.sync();
        }

        private void showArt(Player.Track t) {
            if (WatchRemote.here()) {
                String url = t.art == null ? "" : t.art;
                shownArt = null;
                if (url.equals(shownUrl)) return;
                shownUrl = url;
                disc.setArt(null, url);
                Img.load(url, b -> { if (b != null && url.equals(shownUrl)) back.setArt(b); });
            } else if (WatchRemote.art != shownArt || !shownUrl.isEmpty()) {
                shownUrl = "";
                shownArt = WatchRemote.art;
                disc.setArt(shownArt, null);
                if (shownArt != null) back.setArt(shownArt);
            }
        }

        @Override public void turn(float clicks) {
            if (disc.scrubbing()) { disc.turn(clicks); return; }
            float v = WatchRemote.volume();
            if (v < 0 || WatchRemote.track() == null) return;
            float to = Ui.clamp(v + clicks * VOLUME_STEP, 0f, 1f);
            WatchRemote.setVolume(to);
            volume.show(to);
            WatchUi.tick(this);
        }
    }
}
