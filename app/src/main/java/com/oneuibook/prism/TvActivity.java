package com.oneuibook.prism;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;

/** Prism on Android TV and Google TV: everything is reached with the remote's arrows, OK and Back. */
public final class TvActivity extends Activity implements PlayerHost, TvUi.TabHost {
    private static final int LIBRARY = 2, SEARCH = 3, SETTINGS = 4, NOW = 5;
    private static boolean serviceHooked;

    private FrameLayout root, host, overlay;
    private TvUi.Backdrop backdrop;
    private TvUi.Tabs tabs;
    private TvPlayer player;
    private final TvPages.Page[] pages = new TvPages.Page[NOW];
    private final List<TvPages.Detail> details = new ArrayList<>();
    private final List<View> detailFocus = new ArrayList<>();
    private int tab, pendingTab;
    private View beforeOverlay, beforePlayer;
    private TvLink link;
    private boolean stopped, opening, tabsAway;
    private final Runnable changed = this::playerChanged;
    private final Runnable switchTab = () -> showTab(pendingTab);
    private final Runnable giveUpOpening = () -> opening = false;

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
        // the manifest opts in to the new Back dispatch, which no longer calls onBackPressed by itself
        if (android.os.Build.VERSION.SDK_INT >= 33)
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::onBackPressed);
        android.content.SharedPreferences p = MainActivity.prefs(this);
        Ui.init(this, p);
        Ui.dark = true;
        Spotify.init(p);
        Tidal.init(this, p);
        AudioInfo.init(this);
        Img.init(this);
        Player.activity = this;
        LocalMusic.app = YouTubeMusic.app = getApplicationContext();
        YtmVpn.init(this);
        build();
        startSources();
        if (!serviceHooked) {
            serviceHooked = true;
            Context app = getApplicationContext();
            Player.listeners.add(() -> LocalMusic.PlaybackService.update(app));
        }
        Player.listeners.add(changed);
        showTab(0);
        root.post(() -> { if (root.findFocus() == null) tabs.tab(0).requestFocus(); });
        if (state == null) handleIntent(getIntent());
        if (state == null) root.postDelayed(() -> Updater.autoCheck(this), 4000);
        root.postDelayed(() -> TvHome.sync(this, true), 6000);
    }

    private void build() {
        root = new FrameLayout(this);
        root.setClipChildren(false);
        backdrop = new TvUi.Backdrop(this, 0.42f);
        root.addView(backdrop, fill());
        host = new FrameLayout(this);
        host.setClipChildren(false);
        root.addView(host, fill());
        tabs = new TvUi.Tabs(this, new int[]{0, 0, 0, Icons.SEARCH, Icons.SETTINGS, Icons.PLAY},
                new String[]{getString(R.string.tab_home), getString(R.string.tab_explore), getString(R.string.tab_library),
                        getString(R.string.tv_search), getString(R.string.tab_settings), getString(R.string.now_playing_label)}, this);
        FrameLayout.LayoutParams tl = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        tl.topMargin = Ui.dp(20);
        root.addView(tabs, tl);
        player = new TvPlayer(this);
        root.addView(player, fill());
        overlay = new FrameLayout(this);
        overlay.setVisibility(View.GONE);
        overlay.setBackgroundColor(0xB3000000);
        overlay.setClipChildren(false);
        root.addView(overlay, fill());
        setContentView(root);
        playerChanged();
    }

    private static FrameLayout.LayoutParams fill() { return new FrameLayout.LayoutParams(-1, -1); }

    private void startSources() {
        if (Spotify.loggedIn()) {
            if (Spotify.userName == null || Spotify.userId().isEmpty()) Spotify.loadProfile(null);
            Spotify.prewarm();
        }
        if (!LocalMusic.loaded && LocalMusic.hasPermission(this)) LocalMusic.load(this, this::reloadAll);
        root.postDelayed(this::startSpotifyPlayer, 400);
        YouTubeMusic.attachWeb(this, root);
        TidalWeb.attach(this, root);
    }

    // ------------------------------------------------------------------ player host
    @Override public ViewGroup playerRoot() { return root; }

    @Override public void startSpotifyPlayer() {
        if (!isDestroyed() && Spotify.loggedIn() && Spotify.hasScope("streaming")) SpotifyWeb.start(this, root);
    }

    @Override public void reloadAll() {
        if (isDestroyed()) return;
        boolean inPages = host.hasFocus();
        for (int i = 0; i < pages.length; i++) {
            if (pages[i] == null) continue;
            if (i == tab) pages[i].reload();
            else { host.removeView(pages[i]); pages[i] = null; }
        }
        if (inPages && details.isEmpty()) focusTabs();
    }

    @Override public void syncOverride() {
        OverrideService.setListener(new OverrideService.Listener() {
            @Override public void onPeersChanged(List<OverrideService.Peer> peers) {
                Player.onOverridePeersUpdated(null, peers);
                if (pages[0] != null) pages[0].peers();
            }
            @Override public void onIncomingOverride(JSONObject msg) { receive(msg); }
            @Override public void onRemoteControl(JSONObject msg) { Player.handleRemoteControlBackground(TvActivity.this, msg); }
            @Override public void onPullRequest(JSONObject msg) { Player.handlePullRequest(TvActivity.this, msg); }
        });
        OverrideService.syncConfigSoon(this);
    }

    private void receive(JSONObject msg) {
        Player.handleIncomingOverrideBackground(this, msg);
        closeOverlay();
        player.open();
    }

    // ------------------------------------------------------------------ life cycle
    @Override protected void onResume() {
        super.onResume();
        MainActivity.isForeground = true;
        stopped = false;
        YouTubeMusic.setBackground(false);
        SpotifyWeb.setBackground(false);
        TidalWeb.setBackground(false);
        OverrideKeepAliveService.sync(this);
        Player.start(this);
        syncOverride();
        OverrideService.probe();
        YouTubeMusic.refreshAccountHandle(this, this::syncOverride);
        // it has been playing since it arrived; this only clears it
        if (OverrideService.consumePendingOverride() != null && Player.track != null) player.open();
    }

    @Override protected void onPause() {
        super.onPause();
        MainActivity.isForeground = false;
        Player.stop();
    }

    @Override protected void onStop() {
        super.onStop();
        stopped = true;
        // B1B4: the home screen's Prism row and "continue listening" card
        TvHome.updateContinue(this);
        TvHome.sync(this, false);
        YouTubeMusic.setBackground(true);
        SpotifyWeb.setBackground(true);
        TidalWeb.setBackground(true);
    }

    @Override protected void onDestroy() {
        Player.listeners.remove(changed);
        if (link != null) link.stop();
        if (Player.activity == this) Player.activity = null;
        MainActivity.isForeground = false;
        OverrideService.releaseListener(getApplicationContext());
        if (isFinishing() && !Player.playing) {
            SpotifyWeb.stop();
            YouTubeMusic.stopWeb();
            TidalWeb.stop();
            LocalMusic.PlaybackService.stopNow();
        } else {
            SpotifyWeb.detach(this);
            YouTubeMusic.detachWeb(this);
            TidalWeb.detach(this);
        }
        super.onDestroy();
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        handleIntent(i);
    }

    private void handleIntent(Intent i) {
        if (i == null) return;
        String token = i.getStringExtra("override_launch_token");
        JSONObject msg = token == null ? null : OverrideService.consumePendingOverrideForToken(token);
        if (msg != null || i.getBooleanExtra("open_player", false)) player.open();
        String query = "android.media.action.MEDIA_PLAY_FROM_SEARCH".equals(i.getAction()) ? i.getStringExtra(android.app.SearchManager.QUERY) : null;
        if (query != null && !query.trim().isEmpty()) {
            showTab(SEARCH);
            ((TvPages.Search) pages[SEARCH]).run(query);
            // B1B4: "play … on Prism" from the remote's microphone plays the best song on this TV straight away
            PrismBrowser.playFromSearch(this, query.trim(), i.getExtras(), false);
        }
        String media = TvHome.mediaIdOf(i);
        if (media != null) {
            PrismBrowser.playMediaId(this, media, Math.max(0L, i.getLongExtra("seek_ms", 0L)));
            root.postDelayed(player::open, 400);
        }
    }

    /** B1B4: the remote's search / microphone key asks for words when the TV can listen, else opens the search tab. */
    private void voiceSearch() {
        Intent ask = new Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, getString(R.string.tv_search_hint));
        try { startActivityForResult(ask, REQ_VOICE); }
        catch (Exception e) { tabs.tab(SEARCH).requestFocus(); }
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (code != REQ_VOICE || result != RESULT_OK || data == null) return;
        java.util.ArrayList<String> said = data.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS);
        if (said == null || said.isEmpty() || said.get(0).trim().isEmpty()) return;
        showTab(SEARCH);
        ((TvPages.Search) pages[SEARCH]).run(said.get(0));
    }

    private static final int REQ_VOICE = 61;

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (LocalMusic.hasPermission(this) && !LocalMusic.loaded) LocalMusic.load(this, this::reloadAll);
        if (code == 43) { syncOverride(); OverrideService.probe(); }
    }

    void askMusicPermission() { LocalMusic.requestPermission(this); }

    void askLocalNetwork() {
        if (OverrideService.needsLocalNetworkPermission(this)) requestPermissions(new String[]{OverrideService.PERM_LOCAL_NETWORK}, 43);
    }

    // ------------------------------------------------------------------ pages
    @Override public void onTab(int i, boolean pressed) {
        if (i == NOW) { if (pressed) player.open(); return; }
        root.removeCallbacks(switchTab);
        pendingTab = i;
        if (pressed) {
            showTab(i);
            View first = android.view.FocusFinder.getInstance().findNextFocus(host, null, View.FOCUS_DOWN);
            if (first != null) first.requestFocus();
        } else if (i != tab) root.postDelayed(switchTab, 160);
    }

    private TvPages.Page newPage(int i) {
        switch (i) {
            case 0: return new TvPages.Home(this);
            case 1: return new TvPages.Explore(this);
            case 2: return new TvPages.Library(this);
            case SEARCH: return new TvPages.Search(this);
            default: return new TvPages.Settings(this);
        }
    }

    private void showTab(int i) {
        if (isDestroyed()) return;
        while (!details.isEmpty()) host.removeView(details.remove(details.size() - 1));
        detailFocus.clear();
        tab = i;
        if (pages[i] == null) {
            pages[i] = newPage(i);
            host.addView(pages[i], fill());
            pages[i].reload();
        } else if (i == SETTINGS && !pages[i].hasFocus()) {
            pages[i].reload();
        }
        for (int k = 0; k < pages.length; k++) if (pages[k] != null) pages[k].setVisibility(k == i ? View.VISIBLE : View.GONE);
        pages[i].setAlpha(0f);
        pages[i].animate().alpha(1f).setDuration(220).start();
        tabs.select(i);
        scrolled();
    }

    private TvPages.Page page() { return details.isEmpty() ? pages[tab] : details.get(details.size() - 1); }

    /** The tabs leave with the content and come back with it. */
    void scrolled() {
        TvPages.Page p = page();
        boolean hide = !details.isEmpty() || p != null && p.column.getScrollY() > Ui.dp(24);
        if (tabsAway == hide) return;
        tabsAway = hide;
        tabs.setVisibility(View.VISIBLE);
        tabs.animate().translationY(hide ? -Ui.dp(90) : 0).setDuration(280).setInterpolator(Ui.EMPHASIZED)
                .withEndAction(() -> { if (tabsAway && !details.isEmpty()) tabs.setVisibility(View.INVISIBLE); }).start();
    }

    void focusTabs() {
        tabs.setVisibility(View.VISIBLE);
        tabs.tab(tab).requestFocus();
        if (pages[tab] != null) pages[tab].column.glideTo(0);
    }

    void openDetail(Widgets.Item item) {
        TvPages.Page under = page();
        detailFocus.add(host.findFocus());
        TvPages.Detail d = new TvPages.Detail(this, item);
        details.add(d);
        host.addView(d, fill());
        // holds the focus until its songs arrive
        d.setFocusable(true);
        d.requestFocus();
        d.reload();
        under.setVisibility(View.INVISIBLE);
        d.setAlpha(0f);
        d.setTranslationX(Ui.dp(46));
        d.animate().alpha(1f).translationX(0).setDuration(380).setInterpolator(Ui.EMPHASIZED).start();
        scrolled();
    }

    private void closeDetail() {
        TvPages.Detail d = details.remove(details.size() - 1);
        View focus = detailFocus.remove(detailFocus.size() - 1);
        TvPages.Page under = page();
        under.setVisibility(View.VISIBLE);
        scrolled();
        if (focus == null || !focus.isAttachedToWindow() || !focus.requestFocus()) focusPage();
        d.animate().alpha(0f).translationX(Ui.dp(46)).setDuration(220).withEndAction(() -> host.removeView(d)).start();
    }

    private void focusPage() { if (details.isEmpty()) focusTabs(); else page().requestFocus(); }

    void play(List<Widgets.Item> songs, int at, String from) {
        started();
        SongList.play(songs, at, from);
    }

    /** Something was started from a page: the player comes up as soon as the song is known. */
    void started() {
        opening = true;
        root.removeCallbacks(giveUpOpening);
        root.postDelayed(giveUpOpening, 15_000);
    }

    void tint(Bitmap b) { backdrop.setArt(b); }

    private void playerChanged() {
        if (isDestroyed() || player == null) return;
        Player.Track t = Player.track;
        TvUi.Pill now = tabs.tab(NOW);
        if (t == null && now.isFocused()) focusTabs();
        now.setVisibility(t == null ? View.GONE : View.VISIBLE);
        if (t != null && now.text != null) {
            now.text.setMaxWidth(Ui.dp(150));
            now.text.setText(t.name);
            now.icon.setIcon(Player.playing ? Icons.PLAY : Icons.PAUSE);
        }
        if (opening && t != null && !stopped) { opening = false; player.open(); }
        else player.sync();
        if (t != null && !player.isOpen() && details.isEmpty()) Img.load(t.art, b -> { if (b != null && Player.track == t) tint(b); });
        if (page() != null) page().playing();
        keepScreenOn(Player.playing && player.isOpen());
        block();
    }

    private void keepScreenOn(boolean on) {
        if (on) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    /** The player is about to cover the page; remembers where the focus was. */
    void playerOpened() {
        View f = getCurrentFocus();
        if (f != null && (inside(f, host) || inside(f, tabs))) beforePlayer = f;
        keepScreenOn(Player.playing);
        block();
    }

    void playerClosed() {
        keepScreenOn(false);
        block();
        if (beforePlayer != null && beforePlayer.isAttachedToWindow() && beforePlayer.isShown() && beforePlayer.requestFocus()) return;
        focusPage();
    }

    /** Only the top layer may take the focus. */
    private void block() {
        boolean open = overlay.getVisibility() == View.VISIBLE, under = open || player.isOpen();
        set(host, under);
        set(tabs, under);
        set(player, open);
    }

    private static void set(ViewGroup v, boolean blocked) {
        int want = blocked ? ViewGroup.FOCUS_BLOCK_DESCENDANTS : ViewGroup.FOCUS_AFTER_DESCENDANTS;
        if (v.getDescendantFocusability() != want) v.setDescendantFocusability(want);
    }

    private static boolean inside(View v, ViewGroup in) {
        for (Object p = v; p instanceof View; p = ((View) p).getParent()) if (p == in) return true;
        return false;
    }

    // ------------------------------------------------------------------ keys
    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        int k = e.getKeyCode();
        if (k == KeyEvent.KEYCODE_BACK || k == KeyEvent.KEYCODE_ESCAPE) {
            if (e.getAction() == KeyEvent.ACTION_UP && !e.isCanceled()) back();
            return true;
        }
        if (mediaKey(k, e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0)) return true;
        if (overlay.getVisibility() != View.VISIBLE && player.key(e)) return true;
        return super.dispatchKeyEvent(e);
    }

    private boolean mediaKey(int k, boolean down) {
        switch (k) {
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE: if (down) Player.toggle(); return true;
            case KeyEvent.KEYCODE_MEDIA_PLAY: if (down && !Player.playing) Player.toggle(); return true;
            case KeyEvent.KEYCODE_MEDIA_PAUSE:
            case KeyEvent.KEYCODE_MEDIA_STOP: if (down && Player.playing) Player.toggle(); return true;
            case KeyEvent.KEYCODE_MEDIA_NEXT: if (down) Player.next(); return true;
            case KeyEvent.KEYCODE_MEDIA_PREVIOUS: if (down) Player.prev(); return true;
            case KeyEvent.KEYCODE_MEDIA_FAST_FORWARD: if (down) Player.seek(Player.position() + 10_000); return true;
            case KeyEvent.KEYCODE_MEDIA_REWIND: if (down) Player.seek(Math.max(0, Player.position() - 10_000)); return true;
            case KeyEvent.KEYCODE_SEARCH:
                if (down) { closeOverlay(); player.close(); showTab(SEARCH); voiceSearch(); }
                return true;
            default: return false;
        }
    }

    @Override public void onBackPressed() { back(); }

    private void back() {
        if (overlay.getVisibility() == View.VISIBLE) { closeOverlay(); return; }
        if (player.back()) return;
        if (!details.isEmpty()) { closeDetail(); return; }
        if (!tabs.hasFocus()) { focusTabs(); return; }
        if (tab != 0) { root.removeCallbacks(switchTab); showTab(0); tabs.tab(0).requestFocus(); return; }
        // music goes on behind the TV's home screen
        if (Player.playing) moveTaskToBack(true); else finish();
    }

    // ------------------------------------------------------------------ overlays
    private void showOverlay(View v, FrameLayout.LayoutParams lp) {
        if (overlay.getVisibility() != View.VISIBLE) beforeOverlay = getCurrentFocus();
        overlay.animate().cancel();
        overlay.removeAllViews();
        overlay.addView(v, lp);
        overlay.setAlpha(0f);
        overlay.setVisibility(View.VISIBLE);
        overlay.animate().alpha(1f).setDuration(200).start();
        v.setScaleX(0.94f);
        v.setScaleY(0.94f);
        v.animate().scaleX(1f).scaleY(1f).setDuration(320).setInterpolator(Ui.EMPHASIZED).start();
        block();
        // a list that is not laid out yet cannot look for its first row itself
        List<View> rows = v.getFocusables(View.FOCUS_DOWN);
        if (!v.requestFocus() && !rows.isEmpty()) rows.get(0).requestFocus();
    }

    boolean menuOpen() { return overlay.getVisibility() == View.VISIBLE; }

    void closeOverlay() {
        if (overlay.getVisibility() != View.VISIBLE) return;
        if (link != null) { link.stop(); link = null; }
        overlay.setVisibility(View.GONE);
        overlay.removeAllViews();
        block();
        if (beforeOverlay != null && beforeOverlay.isAttachedToWindow() && beforeOverlay.isShown() && beforeOverlay.requestFocus()) return;
        if (player.isOpen()) player.open(); else focusPage();
    }

    static final class Choice {
        final int icon;
        final String title, sub, end;
        final Runnable run;
        Choice(int icon, String title, String sub, String end, Runnable run) {
            this.icon = icon; this.title = title; this.sub = sub; this.end = end; this.run = run;
        }
    }

    void menu(String title, String message, List<Choice> choices) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(4), Ui.dp(24), Ui.dp(4), Ui.dp(14));
        box.setBackground(Ui.round(0xF21E1F26, 28));
        android.widget.TextView t = TvUi.label(this, title, 20f, TvUi.TEXT, true);
        t.setPadding(Ui.dp(28), 0, Ui.dp(28), Ui.dp(2));
        box.addView(t);
        if (message != null) {
            android.widget.TextView m = TvUi.label(this, message, 14f, TvUi.TEXT2, false);
            m.setSingleLine(false);
            m.setPadding(Ui.dp(28), 0, Ui.dp(28), Ui.dp(4));
            box.addView(m);
        }
        TvUi.Column list = new TvUi.Column(this);
        list.centred = true;
        // the chosen row grows a little: room for it inside the list, which cuts off what is outside
        list.setPadding(Ui.dp(14), Ui.dp(4), Ui.dp(14), Ui.dp(4));
        for (Choice c : choices) {
            list.content.addView(new TvUi.Row(this, c.icon, null, c.title, c.sub, c.end, () -> { closeOverlay(); c.run.run(); }),
                    TvUi.gap(-1, -2, 0, 2));
        }
        box.addView(list, new LinearLayout.LayoutParams(-1, -2));
        if (choices.isEmpty()) box.setFocusable(true);
        showOverlay(box, new FrameLayout.LayoutParams(Ui.dp(480), -2, Gravity.CENTER));
    }

    void chooseSource() {
        List<Choice> l = new ArrayList<>();
        String now = MainActivity.source(this);
        String[] keys = {"ytm", "spotify", "tidal", "local"};
        int[] icons = {Icons.YTM, Icons.SPOTIFY, Icons.TIDAL, Icons.PRISM};
        for (int i = 0; i < keys.length; i++) {
            final String key = keys[i];
            l.add(new Choice(icons[i], sourceName(this, key), null, key.equals(now) ? "✓" : "", () -> {
                MainActivity.prefs(this).edit().putString("source", key).putBoolean("tv_welcomed", true).apply();
                reloadAll();
            }));
        }
        menu(getString(R.string.tv_choose_source), null, l);
    }

    static String sourceName(Context c, String s) {
        return "ytm".equals(s) ? c.getString(R.string.source_ytm) : "tidal".equals(s) ? c.getString(R.string.source_tidal)
                : "local".equals(s) ? c.getString(R.string.source_local) : "Spotify";
    }

    void accountMenu(String service) {
        boolean ytm = "ytm".equals(service), spotify = "spotify".equals(service);
        boolean in = ytm ? YouTubeMusic.signedIn(this) : spotify ? Spotify.loggedIn() : Tidal.loggedIn();
        List<Choice> l = new ArrayList<>();
        l.add(new Choice(Icons.DEVICE_PHONE, getString(R.string.link_from_phone), null, "", this::showLink));
        if (ytm) l.add(new Choice(Icons.DEVICE_TV, getString(R.string.tv_signin_here), null, "", () -> YouTubeMusic.showSignInDialog(this, this::reloadAll)));
        if (in) l.add(new Choice(Icons.LOGOUT, getString(R.string.logout), null, "", () -> {
            if (ytm) YouTubeMusic.signOut(this); else if (spotify) Spotify.logout(); else Tidal.logout();
            reloadAll();
        }));
        menu(sourceName(this, service), null, l);
    }

    void songMenu(Widgets.Item i) {
        List<Choice> l = new ArrayList<>();
        l.add(new Choice(Icons.PLAY, getString(R.string.play), null, "", () -> play(java.util.Collections.singletonList(i), 0, null)));
        Player.Track t = i.track != null ? i.track : i.raw != null ? Player.Track.from(i.raw) : null;
        if (t != null && Player.track != null) {
            if (TrackActions.ownQueue()) l.add(new Choice(Icons.PLAY_NEXT, getString(R.string.menu_play_next), null, "", () -> TrackActions.enqueue(t, true)));
            l.add(new Choice(Icons.ADD_QUEUE, getString(R.string.add_to_queue), null, "", () -> TrackActions.enqueue(t, false)));
        }
        if (t != null && t.albumUri != null && !t.albumUri.isEmpty())
            l.add(new Choice(Icons.ALBUM, getString(R.string.go_album), t.album, "", () -> openUri(t.albumUri, t.album, "album")));
        if (t != null && t.artistUri != null && !t.artistUri.isEmpty())
            l.add(new Choice(Icons.ARTIST, getString(R.string.go_artist), t.artist, "", () -> openUri(t.artistUri, t.artist, "artist")));
        UnifiedPlaylist.Entry entry = UnifiedPlaylist.Entry.fromItem(i);
        if (entry != null && !entry.uri.isEmpty()) l.add(new Choice(Icons.PLUS, getString(R.string.upl_add_track), null, "", () -> addToShared(i.title, entry)));
        menu(i.title, i.subtitle, l);
    }

    private void addToShared(String song, UnifiedPlaylist.Entry entry) {
        List<Choice> l = new ArrayList<>();
        l.add(new Choice(Icons.PLUS, getString(R.string.upl_create), null, "", () -> ask(R.string.upl_create, "", R.string.pl_name_hint, name -> {
            UnifiedPlaylist.Playlist made = UnifiedPlaylist.create(this, name, "");
            if (made != null) putInShared(made, entry);
        })));
        for (UnifiedPlaylist.Playlist p : UnifiedPlaylist.list(this))
            l.add(new Choice(Icons.QUEUE, p.name, null, String.valueOf(p.tracks.size()), () -> putInShared(p, entry)));
        menu(getString(R.string.upl_add_track), song, l);
    }

    private void putInShared(UnifiedPlaylist.Playlist p, UnifiedPlaylist.Entry entry) {
        if (!UnifiedPlaylist.addEntry(this, p.id, entry)) { Player.toast(R.string.action_failed); return; }
        Player.toast(R.string.upl_added);
        // the library shows the shared playlists: it is made again the next time it is opened
        if (tab != LIBRARY && pages[LIBRARY] != null) { host.removeView(pages[LIBRARY]); pages[LIBRARY] = null; }
    }

    void sleepMenu() {
        List<Choice> l = new ArrayList<>();
        if (TrackActions.sleepTimed()) l.add(sleepChoice(Icons.PLUS, getString(R.string.sleep_extend, 10), () -> TrackActions.extendSleep(10)));
        for (int m : new int[]{15, 30, 45, 60, 90}) l.add(sleepChoice(Icons.SLEEP, getString(R.string.sleep_minutes, m), () -> TrackActions.setSleep(m)));
        l.add(sleepChoice(Icons.NOTE, getString(R.string.sleep_end_of_song), TrackActions::setSleepEndOfSong));
        if (TrackActions.sleepOn()) l.add(sleepChoice(Icons.CLOSE, getString(R.string.sleep_off), () -> {
            TrackActions.cancelSleep();
            Player.toast(R.string.sleep_cancelled);
        }));
        menu(getString(R.string.menu_sleep), TrackActions.sleepLabel(this), l);
    }

    private Choice sleepChoice(int icon, String title, Runnable run) {
        return new Choice(icon, title, null, "", () -> { run.run(); player.sync(); });
    }

    private void openUri(String uri, String name, String kind) {
        Widgets.Item i = new Widgets.Item();
        i.uri = uri;
        i.title = name;
        i.id = uri.substring(uri.lastIndexOf(':') + 1);
        i.type = uri.startsWith("ytm:") ? "ytm_" + kind : uri.startsWith("tidal:") ? "tidal_" + kind : uri.startsWith("local") ? "l" + kind : kind;
        openDetail(i);
    }

    /** Other Prism devices: send the song there, or bring theirs here. */
    void showDevices() {
        List<Choice> l = new ArrayList<>();
        if (!OverrideKeepAliveService.wanted(this)) {
            l.add(new Choice(Icons.DEVICE_PHONE, getString(R.string.link_from_phone), getString(R.string.link_from_phone_sub), "", this::showLink));
            menu(getString(R.string.override_title), getString(R.string.tv_override_off), l);
            return;
        }
        OverrideService.probe();
        for (OverrideService.Peer p : OverrideService.getPeers()) {
            if (!p.online) continue;
            String name = OverridePull.nameOf(this, p);
            int icon = AudioInfo.connectDeviceIcon(name, p.platform, p.formFactor);
            if (p.playing && p.trackTitle != null && !p.trackTitle.isEmpty())
                l.add(new Choice(icon, name, p.trackTitle, getString(R.string.tv_pull), () -> pull(p)));
            if (Player.track != null) l.add(new Choice(icon, name, null, getString(R.string.tv_send), () -> Player.sendOverride(p, null, null)));
        }
        menu(getString(R.string.override_title), l.isEmpty() ? getString(R.string.tv_no_devices) : null, l);
    }

    void pull(OverrideService.Peer p) {
        started();
        OverridePull.start(this, null, p, ok -> {
            if (ok) return;
            opening = false;
            Player.toast(R.string.override_failed);
        });
    }

    void showLink() {
        MainActivity.prefs(this).edit().putBoolean("tv_welcomed", true).apply();
        askLocalNetwork();
        if (link != null) link.stop();
        link = new TvLink(this);
        showOverlay(link, fill());
        link.start();
    }

    /** New passkey or sign-ins arrived. */
    void linked() {
        syncOverride();
        OverrideService.probe();
        startSpotifyPlayer();
        reloadAll();
    }

    // ------------------------------------------------------------------ typing
    private void ask(int title, String value, int hint, Consumer<String> done) {
        EditText f = new EditText(this);
        f.setSingleLine(true);
        f.setText(value);
        f.setHint(hint);
        f.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        FrameLayout box = new FrameLayout(this);
        box.setPadding(Ui.dp(22), Ui.dp(8), Ui.dp(22), 0);
        box.addView(f);
        new AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle(title).setView(box)
                .setPositiveButton(R.string.save, (d, w) -> done.accept(f.getText().toString().trim()))
                .setNegativeButton(R.string.cancel, null).show();
    }

    void askPasskey() {
        ask(R.string.override_passkey_title, OverrideService.passkey(this), R.string.override_passkey_hint, v -> {
            if (v.length() < OverrideService.MIN_PASSKEY_LEN) { Player.toast(R.string.override_passkey_short); return; }
            OverrideService.setPasskey(this, v);
            linked();
        });
    }

    void askName() {
        ask(R.string.override_own_name, DeviceNames.localDeviceName(this), R.string.override_own_name_hint, v -> {
            MainActivity.prefs(this).edit().putString(OverrideService.PREF_OWN_NAME, v).apply();
            syncOverride();
            if (pages[SETTINGS] != null) pages[SETTINGS].reload();
        });
    }

    void checkUpdate() {
        Updater.check((r, err) -> {
            if (isDestroyed()) return;
            if (r != null) Updater.offer(this, r);
            else Player.toast(err == null ? R.string.upd_latest : R.string.load_failed);
        });
    }
}
