package com.oneuibook.prism;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.RectF;
import android.net.Uri;
import android.os.Bundle;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewTreeObserver;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.widget.FrameLayout;
import android.widget.Toast;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Random;

public final class MainActivity extends Activity implements Dock.Listener, Header.Listener, PlayerHost {
    /** App version name, read from the installed package (the manifest's versionName) — never written in code. */
    private static String versionName;
    static String version() {
        if (versionName != null && !versionName.isEmpty()) return versionName;
        android.content.Context c = Img.appContext != null ? Img.appContext : Player.activity;
        if (c == null) return "";
        try {
            String v = c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
            versionName = v == null ? "" : v;
        } catch (Exception e) { versionName = ""; }
        return versionName;
    }

    FrameLayout root;
    Glass.Backdrop backdrop;
    private FrameLayout pageHost;
    Header header;
    DesktopToolbar desktopToolbar;
    Dock dock;
    NowPlaying np;
    AodOverlay aod;
    OverrideOverlay overrideFx;
    static volatile MainActivity activeInstance;
    static volatile boolean isForeground;
    private final NavStack[] tabs = new NavStack[4];
    private int tab;
    private Pages.SearchPage searchPage;
    private float playerP;

    private static boolean serviceHooked;

    static SharedPreferences prefs(Context c) { return c.getApplicationContext().getSharedPreferences("prism", MODE_PRIVATE); }

    @Override protected void attachBaseContext(Context base) {
        String lang = prefs(base).getString("lang", "system");
        if (!"system".equals(lang)) {
            Configuration cfg = new Configuration(base.getResources().getConfiguration());
            cfg.setLocale(new Locale(lang));
            base = base.createConfigurationContext(cfg);
        }
        super.attachBaseContext(base);
    }

    /** Opened on a TV or watch: their own screen takes over and nothing here is set up. */
    private boolean elsewhere;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        Class<?> home = FormFactor.home(this);
        if (home != MainActivity.class) {
            elsewhere = true;
            startActivity(new Intent(getIntent()).setClass(this, home).setFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            finish();
            return;
        }
        SharedPreferences p = prefs(this);
        Ui.init(this, p);
        Spotify.init(p);
        Tidal.init(this, p);
        AudioInfo.init(this);
        askBluetoothPermission(p);
        BleOverride.registerPassiveWake(this);
        prepareWindow();
        // the header's height depends on the screen shape (upright pill beside the foldable rail): keep it right
        // whenever the window changes size, not only when the status bar inset changes
        watchHeaderHeight();
        buildLayers();
        // glass surfaces re-sample the backdrop only when its content/version/scroll actually changed
        syncGlassBeforeDraw();

        LocalMusic.app = getApplicationContext();
        YouTubeMusic.app = getApplicationContext();
        YtmVpn.init(this);
        openTabs(state);
        syncHeader();
        setLightStatus(true);

        startSources();
        // keep the media session / foreground service in step with every playback change
        LocalMusic.app = getApplicationContext();
        YouTubeMusic.app = getApplicationContext();
        LocalMusic.artChanged = this::onAlbumArtChanged;
        // once per process: the notification must follow playback even after this window is gone
        hookServiceOnce();
        if (state == null) handleIntent(getIntent());   // a window made again (dark mode, language) must not play the widget's song again
        // new release on GitHub? (at most once a day, can be turned off in Settings → About)
        if (state == null) root.postDelayed(() -> Updater.autoCheck(this), 3000);
        // tablet & GoogleBook OS desktop: keep sidebar synced with mode
        syncDesktopChrome();
        restoreSidebar();
        restorePlayer(state);
    }

    private void buildLayers() {
        dock = new Dock(this, backdrop, new String[]{getString(R.string.tab_home), getString(R.string.tab_explore),
                getString(R.string.tab_library), getString(R.string.tab_settings)});
        addLayers();

        setContentView(root);
        AiStyle.maybeIntro(this, root);
        OverrideKeepAliveService.clearLegacyNotifications(this);

        applyWindowInsets();
    }

    /** Warms up the signed-in services and the on-device library without holding up the first frame. */
    private void startSources() {
        if (Spotify.loggedIn() && (Spotify.userName == null || Spotify.userId().isEmpty())) Spotify.loadProfile(null);
        // pre-warm OAuth token off-thread right away, and defer WebView creation past the first home frame
        // so Chromium init never stalls the initial cover/track reveal
        if (Spotify.loggedIn()) Spotify.prewarm();
        // on-device library is read once in the background even while Spotify is the source, so switching is instant
        if (!LocalMusic.loaded && NasMusic.available(this)) {
            LocalMusic.load(this, () -> {
                SessionState.restore(this);
                if (isLocalSource()) reloadAll();
            });
        } else {
            SessionState.restore(this);
        }
        root.postDelayed(this::startSpotifyPlayer, 220);
        // If YouTube Music / TIDAL WebView is already playing across rotation / fold re-creation, re-attach it cleanly
        YouTubeMusic.attachWeb(this, root);
        TidalWeb.attach(this, root);
    }

    private void prepareWindow() {
        Img.init(this);
        Player.activity = this;
        setVolumeControlStream(android.media.AudioManager.STREAM_MUSIC);
        setUpWindow();

        addPageHost();
    }

    private void askBluetoothPermission(SharedPreferences prefs) {
        if (android.os.Build.VERSION.SDK_INT >= 31
                && (checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) != android.content.pm.PackageManager.PERMISSION_GRANTED
                || checkSelfPermission(android.Manifest.permission.BLUETOOTH_SCAN) != android.content.pm.PackageManager.PERMISSION_GRANTED
                || checkSelfPermission(android.Manifest.permission.BLUETOOTH_ADVERTISE) != android.content.pm.PackageManager.PERMISSION_GRANTED)
                && !prefs.getBoolean("asked_bt_perm_v2", false)) {
            prefs.edit().putBoolean("asked_bt_perm_v2", true).putBoolean("asked_bt_perm", true).apply();
            requestPermissions(new String[]{
                    android.Manifest.permission.BLUETOOTH_CONNECT,
                    android.Manifest.permission.BLUETOOTH_SCAN,
                    android.Manifest.permission.BLUETOOTH_ADVERTISE
            }, 42);
        }
    }

    private void setUpWindow() {

        Window w = getWindow();
        w.setDecorFitsSystemWindows(false);
        w.setStatusBarColor(Color.TRANSPARENT);
        w.setNavigationBarColor(Color.TRANSPARENT);
        w.setNavigationBarContrastEnforced(false);
        w.getDecorView().setBackgroundColor(Ui.bg());
    }

    private void addPageHost() {
        root = new FrameLayout(this);
        backdrop = new Glass.Backdrop(this);
        backdrop.setBackgroundColor(Ui.bg());
        root.addView(backdrop, match());
        pageHost = new FrameLayout(this);
        backdrop.addView(pageHost, match());

        header = new Header(this, backdrop);
        header.setListener(this);
        root.addView(header, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, headerHeight()));
        desktopToolbar = new DesktopToolbar(this);
        desktopToolbar.setVisibility(View.GONE);
        root.addView(desktopToolbar, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, DesktopToolbar.preferredHeight()));
    }

    private void watchHeaderHeight() {
        root.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            fitHeader();
            // fold / unfold handled in place: onConfigurationChanged can run before the window is re-laid out, so the
            // real width only shows up here. Pages sized from the old width would stay squeezed to one side.
            final int lw = r - l, lh = b - t;
            if (lw > 0 && lh > 0 && Math.abs(lw - Ui.screenW) > Ui.dp(24)) { // width only: the keyboard changes the height
                v.post(() -> applyWindowSize(lw, lh));
            }
        });
    }

    private void addLayers() {
        dock.setListener(this);
        root.addView(dock, match());

        np = new NowPlaying(this, dock);
        root.addView(np, match());

        aod = new AodOverlay(this);
        root.addView(aod, match());

        overrideFx = new OverrideOverlay(this);
        root.addView(overrideFx, match());
    }

    private void applyWindowInsets() {
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            int cap = insets.getInsets(WindowInsets.Type.captionBar()).top;
            int st = Math.max(insets.getInsets(WindowInsets.Type.statusBars()).top, cap);
            int nav = insets.getInsets(WindowInsets.Type.navigationBars()).bottom;
            int ime = insets.getInsets(WindowInsets.Type.ime()).bottom;
            int sysL = insets.getInsets(WindowInsets.Type.systemBars()).left;
            int sysR = insets.getInsets(WindowInsets.Type.systemBars()).right;
            boolean changed = st != Ui.statusInset || nav != Ui.navInset || cap != Ui.captionInset
                    || sysL != Ui.leftInset || sysR != Ui.rightInset;
            Ui.captionInset = cap;
            Ui.statusInset = st;
            Ui.navInset = nav;
            Ui.leftInset = sysL;
            Ui.rightInset = sysR;
            dock.setImeOffset(ime);
            // after a fold / unfold re-creation the inset is often unchanged, but this new screen may need another height
            fitHeader();
            if (changed) {
                for (NavStack s : tabs) if (s != null) s.applyInsets();
                if (searchPage != null) searchPage.applyInsets();
                np.requestLayout();
                if (Ui.desktopUi && sidebar != null) {
                    boolean wasOpen = sidebar.getVisibility() == View.VISIBLE && sideP > 0.5f;
                    root.removeView(sidebar);
                    sidebar = null;
                    if (wasOpen) openSidebar(false);
                }
            }
            return WindowInsets.CONSUMED;
        });
    }

    private void syncGlassBeforeDraw() {
        root.getViewTreeObserver().addOnPreDrawListener(new ViewTreeObserver.OnPreDrawListener() {
            private Page lastPage;
            private int lastScrollY = Integer.MIN_VALUE;
            private long lastPlayerSeq = -1L;

            @Override public boolean onPreDraw() {
                boolean npCovering = np.getVisibility() == View.VISIBLE && playerP >= 0.999f;
                backdrop.setPaused(npCovering);
                backdrop.setCovered(npCovering && np.coversAll());
                boolean playerChanged = np.drawSeq != lastPlayerSeq;
                lastPlayerSeq = np.drawSeq;
                if (npCovering) {
                    if (playerChanged) refreshMenus();
                    return true;
                }
                Page cur = currentPage();
                int sy = cur != null ? cur.scroll.getScrollY() : 0;
                if (cur != lastPage || sy != lastScrollY) {
                    lastPage = cur;
                    lastScrollY = sy;
                    if (cur != null) updateScrollChrome(cur);
                    backdrop.invalidate();   // the glass follows a moving page in every frame
                }
                boolean pageChanged = backdrop.refreshing;
                if (pageChanged || header.animating()) header.invalidate();
                if (dock.getVisibility() == View.VISIBLE && (pageChanged || dock.animating())) dock.invalidate();
                if (pageChanged || playerChanged) refreshMenus();
                if (np.getVisibility() == View.VISIBLE && playerP < 1f) np.invalidate();
                return true;
            }

            /** Open menus draw again only when what they refract has changed (doing it always kept the screen redrawing). */
            private void refreshMenus() {
                for (int i = 0; i < root.getChildCount(); i++) {
                    View c = root.getChildAt(i);
                    if (c instanceof GlassMenu) c.invalidate();
                }
            }
        });
    }

    private void openTabs(Bundle state) {
        tabs[0] = new NavStack(new Pages.HomePage(this));
        tabs[1] = new NavStack(new Pages.ExplorePage(this));
        tabs[2] = new NavStack(new Pages.LibraryPage(this));
        tabs[3] = new NavStack(new Settings.SettingsPage(this));
        for (NavStack s : tabs) { s.setVisibility(View.GONE); pageHost.addView(s, match()); }
        int start = state == null ? 0 : state.getInt("tab", 0);
        tab = start;
        tabs[tab].setVisibility(View.VISIBLE);
        tabs[tab].top().show();
        dock.select(tab, false);
        header.one().between(tab, tab, 1f);
    }

    private void hookServiceOnce() {
        if (!serviceHooked) {
            serviceHooked = true;
            Context app = getApplicationContext();
            Player.listeners.add(() -> LocalMusic.PlaybackService.update(app));
        }
    }

    private void restoreSidebar() {
        if (Ui.desktopUi && !desktopSidebarUserCollapsed) {
            root.post(() -> { if (Ui.desktopUi && !desktopSidebarUserCollapsed) openSidebar(false); });
        } else if (sidebarWanted) {
            root.post(() -> { if (tabletUi()) openSidebar(false); });
        }
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            try {
                getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                        android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::onBackPressed);
            } catch (Throwable ignored) {}
        }
    }

    private void restorePlayer(Bundle state) {
        if (state != null) {
            final Bundle st0 = state;
            root.post(() -> {
                boolean sameShape = screenChangeTransition(st0);
                if (st0.getBoolean("np_open") && Player.track != null) {
                    // same window (dark / light switch): the player is simply there again under the fading old frame
                    if (sameShape) np.openInstant();
                    else root.postDelayed(np::open, 180);
                }
            });
        }
    }

    /** The foldable rail stands the header pill upright with the back circle directly below it. */
    private int headerHeight() {
        int W = root != null && root.getWidth() > 0 ? root.getWidth() : Ui.screenW;
        int H = root != null && root.getHeight() > 0 ? root.getHeight() : Ui.screenH;
        // B1B6: tall enough for the 3-button vertical pill plus the back button under it (it was cut off below 196 / 216dp)
        if (Dock.coverRailFor(W, H)) return Ui.statusInset + Ui.dp(248);
        if (Ui.oneChrome()) return Ui.statusInset + Ui.dp(One.rootRoom() + 8);
        return Ui.statusInset + Ui.dp(Dock.railFor(W, H) ? 264 : 88);
    }

    private void fitHeader() {
        if (header == null) return;
        int h = headerHeight();
        if (header.getLayoutParams().height != h) {
            header.getLayoutParams().height = h;
            header.post(header::requestLayout);
        }
        if (desktopToolbar != null) {
            int dh = DesktopToolbar.preferredHeight();
            if (desktopToolbar.getLayoutParams().height != dh) {
                desktopToolbar.getLayoutParams().height = dh;
                desktopToolbar.post(desktopToolbar::requestLayout);
            }
        }
    }

    @Override public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        // the new window size comes from the configuration: the root still has the old (folded) size here
        float dens = getResources().getDisplayMetrics().density;
        int nw = newConfig.screenWidthDp > 0 ? Math.round(newConfig.screenWidthDp * dens) : getResources().getDisplayMetrics().widthPixels;
        int nh = newConfig.screenHeightDp > 0 ? Math.round(newConfig.screenHeightDp * dens) : getResources().getDisplayMetrics().heightPixels;
        // a window that was already re-laid out (freeform resize) knows its real size better than the configuration
        if (root != null && root.getWidth() > 0 && Math.abs(root.getWidth() - Ui.screenW) > Ui.dp(24)) {
            nw = root.getWidth();
            nh = root.getHeight();
        }
        applyWindowSize(nw, nh);
    }

    private int laidW, laidH;

    /** Re-sizes everything for a new window size; pages whose rows were measured for the old width are rebuilt. */
    void applyWindowSize(int nw, int nh) {
        if (nw <= 0 || nh <= 0) return;
        boolean widthChanged = laidW == 0 || Math.abs(nw - laidW) > Ui.dp(24) || Math.abs(nw - Ui.screenW) > Ui.dp(24);
        if (!widthChanged && Math.abs(nh - laidH) <= Ui.dp(24)) return;
        laidW = nw; laidH = nh;
        boolean prevDesktop = Ui.desktopUi;
        Ui.updateWindowMetrics(this, nw, nh);
        if (prevDesktop != Ui.desktopUi) {
            if (sidebar != null) {
                root.removeView(sidebar);
                sidebar = null;
            }
            finishClose();
            syncDesktopChrome();
            if (Ui.desktopUi && !desktopSidebarUserCollapsed) {
                openSidebar(false);
            }
            refreshAppearance();
        } else {
            fitHeader();
            for (NavStack s : tabs) if (s != null) s.applyInsets();
            if (searchPage != null) searchPage.applyInsets();
            if (dock != null) dock.requestLayout();
            if (np != null) np.requestLayout();
            syncHeader();
            if (widthChanged) relayoutPages();
        }
    }

    /** Pages measure their grids / rails from Ui.screenW when built: rebuild the visible one, mark the rest dirty. */
    private void relayoutPages() {
        Page cur = currentPage();
        for (NavStack s : tabs) {
            if (s == null) continue;
            for (Page p : s.stack) {
                if (p == cur) p.rebuild();
                else p.markDirty();
            }
        }
        if (searchPage != null) {
            if (searching) searchPage.rebuild();
            else searchPage.markDirty();
        }
    }

    private static FrameLayout.LayoutParams match() {
        return new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("tab", tab);
        // fold / unfold re-creates the activity on the other screen: remember where the chrome was
        if (dock != null && dock.getWidth() > 0) out.putFloatArray("dock_geo", dock.snapshot());
        if (np != null) out.putBoolean("np_open", np.isOpen());
        if (np != null && np.isOpen()) np.rememberPanelNow();
        if (header != null) { float[] hg = header.snapshot(); if (hg != null) out.putFloatArray("hdr_geo", hg); }
        // the last frame of this screen, faded out over the new one so folding / rotating never cuts hard
        lastFrame = isChangingConfigurations() ? captureFrame() : null;
    }

    /** Last frame before a fold / rotation re-creation (same process, so a static hand-over is enough). */
    private static android.graphics.Bitmap lastFrame;

    private android.graphics.Bitmap captureFrame() {
        try {
            int w = root.getWidth(), h = root.getHeight();
            if (w <= 0 || h <= 0) return null;
            float s = 0.5f;   // half resolution: it is only on screen for a quarter of a second while fading
            android.graphics.Bitmap b = android.graphics.Bitmap.createBitmap((int) (w * s), (int) (h * s), android.graphics.Bitmap.Config.ARGB_8888);
            android.graphics.Canvas c = new android.graphics.Canvas(b);
            c.scale(s, s);
            root.draw(c);   // software canvas: glass falls back to its frosted fill for this one frame
            return b;
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * Fold ↔ unfold and rotation: old frame fades away, the page settles in, header and dock morph from their old shapes.
     * Same window size (dark / light switch, theme setting): the old frame just dissolves into the new colours.
     * @return true when the window kept its shape
     */
    private boolean screenChangeTransition(Bundle state) {
        android.graphics.Bitmap frame = lastFrame;
        lastFrame = null;
        float[] g = state.getFloatArray("dock_geo");
        if (g == null) return false;
        boolean grew = Ui.screenW > g[0] * 1.08f;
        boolean shrank = Ui.screenW < g[0] * 0.92f;
        boolean reshaped = Math.abs(Ui.screenH - g[1]) > g[1] * 0.08f;
        if (restoreWithoutTransition(grew, shrank, reshaped, frame)) return true;
        fadeOutLastFrame(frame, grew);
        float from = grew ? 0.92f : 1.06f;
        pageHost.setAlpha(0f);
        pageHost.setScaleX(from); pageHost.setScaleY(from);
        pageHost.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(520).setInterpolator(Ui.EMPHASIZED).start();
        float[] hg = state.getFloatArray("hdr_geo");
        if (hg != null) header.morphFrom(hg);
        else {
            header.setAlpha(0f);
            header.animate().alpha(1f).setStartDelay(140).setDuration(380).setInterpolator(Ui.DECEL).start();
        }
        dock.morphFrom(g);
        return false;
    }

    private boolean restoreWithoutTransition(boolean grew, boolean shrank, boolean reshaped, android.graphics.Bitmap frame) {
        if (!grew && !shrank && !reshaped) {
            if (frame != null) {
                android.widget.ImageView old = new android.widget.ImageView(this);
                old.setImageBitmap(frame);
                old.setScaleType(android.widget.ImageView.ScaleType.FIT_XY);
                old.setOutlineProvider(null);
                old.setElevation(Ui.dpf(200));   // over the player and the Android style's intro
                root.addView(old, match());
                old.animate().alpha(0f).setStartDelay(60).setDuration(360).setInterpolator(Ui.DECEL)
                        .withEndAction(() -> { root.removeView(old); frame.recycle(); }).start();
            }
            return true;
        }
        return false;
    }

    private void fadeOutLastFrame(android.graphics.Bitmap frame, boolean grew) {
        if (frame != null) {
            android.widget.ImageView old = new android.widget.ImageView(this);
            old.setImageBitmap(frame);
            old.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
            root.addView(old, match());
            old.animate().alpha(0f).scaleX(grew ? 1.06f : 0.96f).scaleY(grew ? 1.06f : 0.96f).setDuration(280).setInterpolator(Ui.DECEL)
                    .withEndAction(() -> { root.removeView(old); frame.recycle(); }).start();
        }
    }

    private boolean autoAodRxRegistered;
    private final android.content.BroadcastReceiver autoAodScreenOffRx = new android.content.BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent intent) {
            if (!Intent.ACTION_SCREEN_OFF.equals(intent.getAction())) return;
            if (!Settings.pref(MainActivity.this, AodOverlay.PREF_AUTO_SCREEN_OFF, false)) return;
            if (aod == null || aod.isOpen()) return;
            try {
                android.os.PowerManager pm = (android.os.PowerManager) getSystemService(Context.POWER_SERVICE);
                if (pm != null) {
                    @SuppressWarnings("deprecation")
                    android.os.PowerManager.WakeLock wl = pm.newWakeLock(
                            android.os.PowerManager.SCREEN_DIM_WAKE_LOCK | android.os.PowerManager.ACQUIRE_CAUSES_WAKEUP,
                            "prism:auto_aod");
                    wl.acquire(1800L);
                }
            } catch (Throwable ignored) {}
            root.post(() -> { if (aod != null && !aod.isOpen()) aod.open(true); });
        }
    };

    void syncAutoAodReceiver() {
        boolean want = Settings.pref(this, AodOverlay.PREF_AUTO_SCREEN_OFF, false);
        if (want && !autoAodRxRegistered) {
            try {
                android.content.IntentFilter f = new android.content.IntentFilter(Intent.ACTION_SCREEN_OFF);
                if (android.os.Build.VERSION.SDK_INT >= 33) registerReceiver(autoAodScreenOffRx, f, Context.RECEIVER_EXPORTED);
                else registerReceiver(autoAodScreenOffRx, f);
                autoAodRxRegistered = true;
            } catch (Throwable ignored) {}
        } else if (!want && autoAodRxRegistered) {
            try { unregisterReceiver(autoAodScreenOffRx); } catch (Throwable ignored) {}
            autoAodRxRegistered = false;
        }
    }

    /**
     * B1A7: Android 17 drops Override connections to other devices until "local network" access is granted. Asked
     * when Override is on (once on its own; again whenever the user opens Override settings or the device list).
     */
    void maybeAskLocalNetworkForOverride(boolean userAction) {
        if (OverrideKeepAliveService.wanted(this)) askLocalNetwork(userAction);
    }

    /** Finding a waiting TV needs the same access, even while Override is still off. */
    void maybeAskLocalNetworkForLink() { askLocalNetwork(true); }

    private void askLocalNetwork(boolean userAction) {
        if (!OverrideService.needsLocalNetworkPermission(this)) return;
        SharedPreferences sp = prefs(this);
        if (!userAction && sp.getBoolean("ov_lan_asked", false)) return;
        sp.edit().putBoolean("ov_lan_asked", true).apply();
        if (sp.getBoolean("ov_lan_requested", false) && !shouldShowRequestPermissionRationale(OverrideService.PERM_LOCAL_NETWORK)) {
            // denied for good: only the app's settings page can turn it on
            Player.toast(R.string.override_lan_perm_settings);
            try {
                startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())));
            } catch (Throwable ignored) {}
            return;
        }
        sp.edit().putBoolean("ov_lan_requested", true).apply();
        try { requestPermissions(new String[]{OverrideService.PERM_LOCAL_NETWORK}, 43); } catch (Throwable ignored) {}
    }

    private void maybeAskBatteryForOverride() {
        if (!OverrideKeepAliveService.wanted(this)) return;
        try {
            android.os.PowerManager pm = getSystemService(android.os.PowerManager.class);
            if (pm == null || pm.isIgnoringBatteryOptimizations(getPackageName())) return;
            android.content.SharedPreferences sp = prefs(this);
            if (sp.getBoolean("ov_batt_asked", false)) return;
            sp.edit().putBoolean("ov_batt_asked", true).apply();
            Player.toast(R.string.override_battery_ask);
            startActivity(new Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    android.net.Uri.parse("package:" + getPackageName())));
        } catch (Throwable ignored) {}
    }

    @Override protected void onResume() {
        if (elsewhere) { super.onResume(); return; }
        super.onResume();
        activeInstance = this;
        isForeground = true;
        mainStopped = false;
        YouTubeMusic.setBackground(false);
        SpotifyWeb.setBackground(false);
        TidalWeb.setBackground(false);
        // Override must stay reachable in the background: keep its listener service up and, once,
        // ask to leave battery optimisation so deep sleep (Doze) does not cut its network either
        OverrideKeepAliveService.sync(this);
        maybeAskLocalNetworkForOverride(false);
        maybeAskBatteryForOverride();
        Power.listeners.remove(powerChanged);
        Power.listeners.add(powerChanged);
        Player.activity = this;
        Player.start(this);
        if (backdrop != null) backdrop.invalidate();
        if (dock != null) dock.invalidateGlassCaches();
        if (header != null) header.invalidateGlassCaches();
        root.post(() -> {
            if (isFinishing() || isDestroyed()) return;
            syncAutoAodReceiver();
            syncOverride();
            YouTubeMusic.refreshAccountHandle(this, this::syncOverride);
            PrismWidget.refreshAll(this);
            JSONObject pendingOv = OverrideService.consumePendingOverride();
            if (pendingOv != null) {
                Player.handleIncomingOverride(MainActivity.this, MainActivity.this, pendingOv, true);
            }
            promptBgOverrideOnce();
        });
    }

    void promptBgOverrideOnce() {
        if (!OverrideService.enabled(this)) return;
        SharedPreferences p = prefs(this);
        if (p.getBoolean(OverrideService.PREF_BG_PROMPTED, false)) return;
        p.edit().putBoolean(OverrideService.PREF_BG_PROMPTED, true).apply();
        new android.app.AlertDialog.Builder(this)
                .setTitle(R.string.override_bg_prompt_title)
                .setMessage(R.string.override_bg_prompt_msg)
                .setPositiveButton(R.string.override_bg_prompt_allow, (d, w) -> {
                    OverrideService.setBgOpenEnabled(this, true);
                    requestBgOverridePermissions();
                })
                .setNegativeButton(R.string.override_bg_prompt_later, (d, w) -> OverrideService.setBgOpenEnabled(this, false))
                .show();
    }

    void requestBgOverridePermissions() {
        try {
            if (!android.provider.Settings.canDrawOverlays(this)) {
                Intent i = new Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName()));
                startActivity(i);
                return;
            }
            android.os.PowerManager pm = (android.os.PowerManager) getSystemService(Context.POWER_SERVICE);
            if (pm != null && !pm.isIgnoringBatteryOptimizations(getPackageName())) {
                Intent i = new Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                        Uri.parse("package:" + getPackageName()));
                startActivity(i);
            }
        } catch (Throwable ignored) {}
    }

    static void syncOverrideGlobal() {
        MainActivity a = activeInstance;
        if (a != null && !a.isFinishing() && !a.isDestroyed()) Spotify.MAIN.post(a::syncOverride);
    }

    @Override public void syncOverride() {
        OverrideService.setListener(new OverrideService.Listener() {
            @Override public void onPeersChanged(List<OverrideService.Peer> peers) {
                Player.onOverridePeersUpdated(MainActivity.this, peers);
                if (dock != null) dock.onOverridePeersChanged();
                if (np != null) np.onOverridePeersChanged(peers);
                RemoteNowBar.sync(MainActivity.this);
            }
            @Override public void onIncomingOverride(JSONObject msg) {
                Player.handleIncomingOverride(MainActivity.this, msg);
            }
            @Override public void onRemoteControl(JSONObject msg) {
                Player.handleRemoteControl(MainActivity.this, msg);
            }
            @Override public void onPullRequest(JSONObject msg) {
                Player.handlePullRequest(MainActivity.this, msg);
            }
        });
        OverrideService.syncConfigSoon(this);
        if (dock != null) dock.onOverridePeersChanged();
    }

    @Override protected void onPause() {
        if (elsewhere) { super.onPause(); return; }
        super.onPause();
        isForeground = false;
        boolean keepAutoAod = aod != null && aod.isAutoLockActive();
        if (!keepAutoAod && aod != null && aod.isOpen()) aod.closeImmediate();
        if (!keepAutoAod && autoAodRxRegistered) {
            try { unregisterReceiver(autoAodScreenOffRx); } catch (Throwable ignored) {}
            autoAodRxRegistered = false;
        }
        if (Player.playing && Player.track != null && Player.onThisPhone()) {
            LocalMusic.PlaybackService.claimControl(getApplicationContext());
        }
        Player.stop();
    }

    @Override protected void onStop() {
        if (elsewhere) { super.onStop(); return; }
        super.onStop();
        SessionState.saveNow(this);
        mainStopped = true;
        restWebPlayers();
    }

    /** The power saver was switched: still surfaces stop where they are, or move on. */
    private final Runnable powerChanged = () -> {
        Energy.Driver.I.retune();
        if (np != null) np.powerChanged();
    };

    /** The hidden web players go quiet: paused pages stop, and with nothing playing their timers stop too. */
    private static void restWebPlayers() {
        YouTubeMusic.setBackground(true);
        SpotifyWeb.setBackground(true);
        TidalWeb.setBackground(true);
        if (!Player.playing) {
            try {
                if (YouTubeMusic.web != null) YouTubeMusic.web.pauseTimers();
                else if (SpotifyWeb.web != null) SpotifyWeb.web.pauseTimers();
                else if (TidalWeb.web != null) TidalWeb.web.pauseTimers();
            } catch (Throwable ignored) {}
        }
    }

    /**
     * B1B5 battery: the web players were put to rest only when the app went to the background. Music paused later
     * (notification, lock screen, earphones, a call that never gave the sound back) left them running for good -
     * and Override's service keeps the app alive, so that was hours of a whole web page working for nothing. Now
     * the same rest follows once the music has stayed paused for a while with the app hidden. Playing again wakes
     * them the way it always did after the app was left while paused.
     */
    private static boolean restPending;
    /** The phone app's window was left (TV and watch screens are other activities and keep their own rules). */
    private static volatile boolean mainStopped;
    private static final Runnable REST_HIDDEN = () -> {
        restPending = false;
        if (isForeground || Player.playing || Player.loading()) return;
        restWebPlayers();
    };

    static void playbackChanged() {
        if (Player.playing || isForeground || !mainStopped) {
            if (restPending) { Spotify.MAIN.removeCallbacks(REST_HIDDEN); restPending = false; }
            return;
        }
        if (restPending || !mainStopped) return;
        restPending = true;
        Spotify.MAIN.postDelayed(REST_HIDDEN, 30_000L);
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    private void handleIntent(Intent i) {
        if (i == null) return;
        String ovTok = i.getStringExtra("override_launch_token");
        if (openOverrideToken(ovTok, i)) return;
        if (RemoteNowBar.ACTION_PULL.equals(i.getAction())) {
            String peerId = i.getStringExtra(RemoteNowBar.EXTRA_PEER_ID);
            OverrideService.Peer target = null;
            for (OverrideService.Peer p : OverrideService.getPeers()) {
                if (peerId != null && peerId.equals(p.id)) { target = p; break; }
            }
            if (target == null) target = OverrideService.activePlayingPeer();
            if (target != null) {
                final OverrideService.Peer chosen = target;
                root.post(() -> onPullRemoteOverride(chosen));
            }
            return;
        }
        if (openSharedAudio(i)) return;
        if (playFromSearch(i)) return;
        if (i.getBooleanExtra("open_queue", false)) {
            if (Player.track != null && np != null) root.post(() -> np.openPanel(2));
            return;
        }
        int qi = i.getIntExtra("open_queue_index", -1);
        if (openQueueIndex(qi)) return;
        if (i.getBooleanExtra("open_player", false)) {
            if (Player.track != null && np != null) root.post(() -> np.open());
            return;
        }
        Uri d = i.getData();
        if (d == null || !"prismmusic".equals(d.getScheme())) return;
        if (DeviceLink.finishRelayedSignIn(d)) return;
        if ("pair".equals(d.getHost())) {
            push(new LinkPage(this, d));
            return;
        }
        if ("nas".equals(d.getHost())) {
            String invitation = NasMusic.invitation(d.toString());
            if (invitation == null) Player.toast(R.string.nas_bad_invitation);
            else push(new NasPage(this, invitation));
            return;
        }
        if (finishTidalSignIn(d)) return;
        Spotify.handleRedirect(d, () -> {
            Toast.makeText(this, getString(R.string.connected_as, Widgets.nonEmpty(Spotify.userName, "Spotify")), Toast.LENGTH_SHORT).show();
            reloadAll();
            startSpotifyPlayer();
            Player.refresh();
        }, err -> Toast.makeText(this, getString(R.string.login_failed, err), Toast.LENGTH_LONG).show());
    }

    private boolean openOverrideToken(String ovTok, Intent i) {
        if (ovTok != null && !ovTok.isEmpty()) {
            i.removeExtra("override_launch_token");
            final JSONObject msg = OverrideService.consumePendingOverrideForToken(ovTok);
            if (msg != null && root != null) {
                root.post(() -> Player.handleIncomingOverride(MainActivity.this, MainActivity.this, msg, true));
            }
            return true;
        }
        return false;
    }

    private boolean openSharedAudio(Intent i) {
        if (Intent.ACTION_VIEW.equals(i.getAction()) && i.getData() != null
                && !"prismmusic".equalsIgnoreCase(i.getData().getScheme())) {
            final android.net.Uri audioUri = i.getData();
            String nm = audioUri.getLastPathSegment();
            try (android.database.Cursor cur = getContentResolver().query(audioUri,
                    new String[]{android.provider.OpenableColumns.DISPLAY_NAME}, null, null, null)) {
                if (cur != null && cur.moveToFirst()) {
                    String dn = cur.getString(0);
                    if (dn != null && !dn.isEmpty()) nm = dn;
                }
            } catch (Throwable ignored) {}
            if (nm == null || nm.isEmpty()) nm = "Audio";
            int dot = nm.lastIndexOf('.');
            if (dot > 0) nm = nm.substring(0, dot);
            Player.Track track = new Player.Track();
            track.id = "local:" + audioUri.toString();
            track.uri = audioUri.toString();
            track.name = nm;
            track.artist = getString(R.string.source_local);
            track.album = "";
            List<Player.Track> one = new ArrayList<>();
            one.add(track);
            LocalMusic.play(one, 0, "local:external", track.name);
            if (np != null && root != null) root.post(np::open);
            return true;
        }
        return false;
    }

    private boolean playFromSearch(Intent i) {
        if ("android.media.action.MEDIA_PLAY_FROM_SEARCH".equals(i.getAction())) {
            String q = i.getStringExtra(android.app.SearchManager.QUERY);
            if (q != null && !q.trim().isEmpty() && dock != null && root != null) {
                final String query = q.trim();
                root.post(() -> { onSearch(); if (dock.field != null) dock.field.setText(query); });
            }
            return true;
        }
        return false;
    }

    private boolean openQueueIndex(int qi) {
        if (qi >= 0) {
            // B1D2: only Spotify's songs could be started this way; every other service has its own queue
            if (Player.track != null && TrackActions.ownQueue()) SongList.queue(q -> SongList.jumpTo(q, q.index + 1 + qi));
            else Player.playFromActiveQueue(PrismWidget.upcomingQueue(), qi);
            if (Player.track != null && np != null) root.post(() -> np.openPanel(2));
            return true;
        }
        return false;
    }

    private boolean finishTidalSignIn(Uri d) {
        if ("tidal-callback".equalsIgnoreCase(d.getHost())) {
            Tidal.handleRedirect(d, () -> {
                Toast.makeText(this, getString(R.string.connected_as, Tidal.accountLabel(this)), Toast.LENGTH_SHORT).show();
                syncOverride();
                reloadAll();
            }, err -> Toast.makeText(this, getString(R.string.login_failed, err), Toast.LENGTH_LONG).show());
            return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ navigation
    /** Is this page still open in one of the tabs? */
    boolean holds(Page page) {
        for (NavStack s : tabs) if (s != null && s.stack.contains(page)) return true;
        return false;
    }

    /** Per-tab stack of pages with slide-in push/pop and an edge swipe-back gesture. */
    final class NavStack extends FrameLayout {
        final List<Page> stack = new ArrayList<>();
        private float edgeDownX, edgeDownY;
        private boolean edgeDrag;
        private VelocityTracker vt;

        NavStack(Page rootPage) {
            super(MainActivity.this);
            stack.add(rootPage);
            addView(rootPage, match());
        }

        Page top() { return stack.get(stack.size() - 1); }

        void applyInsets() { for (Page p : stack) p.applyInsets(); }

        // B1A2 performance: a hidden tab (kept INVISIBLE so coming back is instant) still went through measure /
        // layout every time anything on screen asked for a layout - the whole home feed, while scrolling Settings.
        // Hidden tabs now keep their last size and catch up once, when shown again.
        private int lastWSpec = -1, lastHSpec = -1;
        private boolean layoutSkipped;

        @Override protected void onMeasure(int wSpec, int hSpec) {
            if (getVisibility() != VISIBLE && wSpec == lastWSpec && hSpec == lastHSpec && getMeasuredWidth() > 0) {
                setMeasuredDimension(getMeasuredWidth(), getMeasuredHeight());
                layoutSkipped = true;
                return;
            }
            lastWSpec = wSpec; lastHSpec = hSpec;
            super.onMeasure(wSpec, hSpec);
        }

        @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
            if (getVisibility() != VISIBLE && !changed && layoutSkipped) return;
            super.onLayout(changed, l, t, r, b);
        }

        @Override public void setVisibility(int v) {
            boolean show = v == VISIBLE && getVisibility() != VISIBLE;
            super.setVisibility(v);
            if (show && layoutSkipped) {
                layoutSkipped = false;
                lastWSpec = -1;
                requestLayout();
            }
        }

        void push(Page p) {
            Page prev = top();
            stack.add(p);
            addView(p, match());
            p.show();
            int W = getWidth() > 0 ? getWidth() : Ui.screenW;
            p.setElevation(Ui.dpf(1));
            if (Ui.eStyle) {
                // M3 Expressive shared axis: the new page springs in while the old one sinks back and fades
                p.setTranslationX(W * 0.22f);
                p.setAlpha(0f);
                p.setScaleX(0.96f);
                p.setScaleY(0.96f);
                p.animate().translationX(0).alpha(1f).scaleX(1f).scaleY(1f).setStartDelay(50).setDuration(520).setInterpolator(Ui.M3_SPATIAL_SLOW).start();
                prev.animate().translationX(-W * 0.10f).alpha(0f).scaleX(0.94f).scaleY(0.94f).setStartDelay(0).setDuration(200).setInterpolator(Ui.M3_EFFECTS).start();
                syncHeader();
                return;
            }
            p.setTranslationX(W);
            android.animation.TimeInterpolator interp = Ui.gStyle ? One.COMING : Ui.EMPHASIZED;
            int dur = Ui.gStyle ? 400 : 460;
            p.animate().translationX(0).setStartDelay(0).setDuration(dur).setInterpolator(interp).start();
            prev.animate().translationX(-W * 0.28f).alpha(0.9f).setStartDelay(0).setDuration(dur).setInterpolator(interp).start();
            syncHeader();
        }

        boolean pop() {
            if (stack.size() <= 1) return false;
            Page page = stack.remove(stack.size() - 1);
            Page prev = top();
            if (prev.dirty && prev.isStarted()) prev.show();
            int W = getWidth();
            if (Ui.eStyle) {
                page.animate().translationX(W * 0.22f).alpha(0f).scaleX(0.92f).scaleY(0.92f).setStartDelay(0).setDuration(220)
                        .setInterpolator(Ui.M3_EFFECTS).withEndAction(() -> removeView(page)).start();
                prev.animate().translationX(0).alpha(1f).scaleX(1f).scaleY(1f).setStartDelay(60).setDuration(480)
                        .setInterpolator(Ui.M3_SPATIAL).start();
                syncHeader();
                return true;
            }
            android.animation.TimeInterpolator interp = Ui.gStyle ? One.QUICK : Ui.EMPHASIZED;
            int dur = Ui.gStyle ? 350 : 380;
            page.animate().translationX(W).setStartDelay(0).setDuration(dur).setInterpolator(interp).withEndAction(() -> removeView(page)).start();
            prev.animate().translationX(0).alpha(1f).scaleX(1f).scaleY(1f).setStartDelay(0).setDuration(dur).setInterpolator(interp).start();
            syncHeader();
            return true;
        }

        void popToRoot() { while (stack.size() > 1) pop(); }

        @Override public boolean onInterceptTouchEvent(MotionEvent e) {
            if (stack.size() <= 1) return Ui.oneChrome() && !searching && takesSwipe(e);
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    edgeDownX = e.getX(); edgeDownY = e.getY();
                    edgeDrag = false;
                    return false;
                case MotionEvent.ACTION_MOVE:
                    if (edgeDownX < Ui.dpf(28) && e.getX() - edgeDownX > Ui.dpf(12) && Math.abs(e.getY() - edgeDownY) < Ui.dpf(30)) {
                        edgeDrag = true;
                        if (vt != null) vt.recycle();
                        vt = VelocityTracker.obtain();
                        return true;
                    }
            }
            return false;
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            if (swiping) return swipe(e);
            if (!edgeDrag) return false;
            if (vt != null) vt.addMovement(e);
            Page page = top(), prev = stack.get(stack.size() - 2);
            int W = getWidth();
            float dx = Math.max(0, e.getX() - edgeDownX);
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_MOVE:
                    dragEdge(page, prev, W, dx);
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL: {
                    releaseEdge(page, prev, W, dx);
                    return true;
                }
            }
            return true;
        }

        // ---- G style: a tab's page pulled sideways brings the tab beside it ----
        private boolean swiping, still;

        private boolean takesSwipe(MotionEvent e) {
            int act = e.getActionMasked();
            if (act == MotionEvent.ACTION_DOWN) { edgeDownX = e.getX(); edgeDownY = e.getY(); swiping = false; still = false; return false; }
            if (e.getPointerCount() > 1) still = true;
            if (act != MotionEvent.ACTION_MOVE || still) return false;
            float dx = e.getX() - edgeDownX, dy = e.getY() - edgeDownY;
            int slop = android.view.ViewConfiguration.get(getContext()).getScaledPagingTouchSlop();
            if (Math.abs(dy) > slop) { still = true; return false; }
            if (Math.abs(dx) < slop || Math.abs(dx) < Math.abs(dy) * 2f) return false;
            if (scrollsAside(this, edgeDownX, edgeDownY, dx < 0 ? 1 : -1)) { still = true; return false; }
            if (vt != null) vt.recycle();
            vt = VelocityTracker.obtain();
            edgeDownX = e.getX();
            return swiping = pagerTake();
        }

        private boolean swipe(MotionEvent e) {
            if (vt != null) vt.addMovement(e);
            int act = e.getActionMasked();
            if (act == MotionEvent.ACTION_MOVE) pagerMove(e.getX() - edgeDownX);
            else if (act == MotionEvent.ACTION_UP || act == MotionEvent.ACTION_CANCEL) {
                float v = 0f;
                if (vt != null) { vt.computeCurrentVelocity(1000); v = vt.getXVelocity(); vt.recycle(); vt = null; }
                swiping = false;
                pagerRelease(v);
            }
            return true;
        }

        private void dragEdge(Page p, Page prev, int W, float dx) {
            if (Ui.eStyle) {
                // predictive back: the page shrinks under the finger and the one behind surfaces
                float k = Ui.clamp(dx / W, 0f, 1f);
                p.setTranslationX(dx * 0.35f);
                p.setScaleX(1f - 0.12f * k);
                p.setScaleY(1f - 0.12f * k);
                p.setAlpha(1f - 0.7f * k);
                prev.setTranslationX(-W * 0.10f * (1f - k));
                prev.setScaleX(0.94f + 0.06f * k);
                prev.setScaleY(0.94f + 0.06f * k);
                prev.setAlpha(k);
                return;
            }
            p.setTranslationX(dx);
            if (Ui.oneChrome() && stack.size() == 2) header.followRoot(Ui.clamp(dx / W, 0f, 0.99f));
            prev.setTranslationX(-W * 0.28f * (1f - dx / W));
            prev.setScaleX(1f);
            prev.setScaleY(1f);
            prev.setAlpha(0.9f);
        }

        private void releaseEdge(Page page, Page prev, int W, float dx) {
            float v = 0;
            if (vt != null) { vt.computeCurrentVelocity(1000); v = vt.getXVelocity(); vt.recycle(); vt = null; }
            edgeDrag = false;
            if (dx > W / 3f || v > 1000) pop();
            else if (Ui.eStyle) {
                page.animate().translationX(0).alpha(1f).scaleX(1f).scaleY(1f).setStartDelay(0).setDuration(420).setInterpolator(Ui.M3_SPATIAL).start();
                prev.animate().translationX(-W * 0.10f).alpha(0f).scaleX(0.94f).scaleY(0.94f).setStartDelay(0).setDuration(200).setInterpolator(Ui.M3_EFFECTS).start();
            } else {
                page.animate().translationX(0).setStartDelay(0).setDuration(300).setInterpolator(Ui.EMPHASIZED).start();
                prev.animate().translationX(-W * 0.28f).setStartDelay(0).setDuration(300).setInterpolator(Ui.EMPHASIZED).start();
                header.setRoot(false);
            }
        }
    }

    private boolean searching;

    Page currentPage() {
        if (searchPage != null && searching) return searchPage;
        return tabs[tab].top();
    }

    void push(Page p) {
        if (searching) { onExitSearch(); }
        tabs[tab].push(p);
        dock.setCollapsed(false);
    }

    void pop() { tabs[tab].pop(); }

    /** Leaves the page of something just deleted; the page below must not show it any more. */
    void popDeleted() {
        pop();
        currentPage().rebuild();
    }

    /** Foldable inner screens (or wide cover screens with right-rail enabled) keep a safe right margin for buttons. */
    int sideInset() {
        if (Dock.coverRailFor(Ui.screenW, Ui.screenH)) return Ui.dp(12 + 54 + 10);
        return Dock.railFor(Ui.screenW, Ui.screenH) ? Ui.dp(20 + 64 + 12) : 0;
    }

    int bottomPadding() { return dock == null ? Ui.dp(200) : dock.chromeHeight() + Ui.dp(12); }

    /** Monochrome header source icon matching the currently active music source (Local=Prism, Spotify, YouTube Music, TIDAL). */
    int sourceIcon() {
        if (isLocalSource()) return Icons.PRISM;
        if (isYtmSource()) return Icons.YTM;
        if (isTidalSource()) return Icons.TIDAL;
        return Icons.SPOTIFY;
    }

    private static final int[] ONE_ROOT_ICONS = {Icons.SEARCH, Icons.MORE_VERT};

    // ---- G style: the tabs side by side ----
    private static final long PAGE_MS = 300;
    private int beside = -1;
    private float pagerAt;
    private android.animation.ValueAnimator pagerAnim;

    /** Something under the finger scrolls that way itself. */
    private static boolean scrollsAside(View v, float x, float y, int way) {
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = g.getChildCount() - 1; i >= 0; i--) {
                View c = g.getChildAt(i);
                if (c.getVisibility() != View.VISIBLE) continue;
                float cx = x + g.getScrollX() - c.getLeft() - c.getTranslationX(), cy = y + g.getScrollY() - c.getTop() - c.getTranslationY();
                if (cx >= 0 && cy >= 0 && cx < c.getWidth() && cy < c.getHeight() && scrollsAside(c, cx, cy, way)) return true;
            }
        }
        return v.canScrollHorizontally(way) || v instanceof Widgets.GlassSlider;
    }

    private boolean pagerTake() {
        if (pagerAnim != null) pagerAnim.cancel();
        return true;
    }

    private void pagerMove(float dx) {
        int W = Math.max(1, pageHost.getWidth());
        int to = dx < 0 ? tab + 1 : tab - 1;
        if (to < 0 || to >= tabs.length) { to = -1; dx *= 0.15f; }
        if (to != beside) { hideBeside(); beside = to; if (to >= 0) showBeside(to); }
        placePager(Ui.clamp(dx, -W, W), W);
    }

    private void showBeside(int i) {
        NavStack s = tabs[i];
        s.animate().cancel();
        s.top().show();
        s.setAlpha(1f);
        s.setTranslationY(0f);
        s.setVisibility(View.VISIBLE);
    }

    private void hideBeside() {
        if (beside < 0 || beside == tab) return;
        tabs[beside].setVisibility(View.INVISIBLE);
        tabs[beside].setTranslationX(0f);
        beside = -1;
    }

    private void placePager(float dx, int W) {
        pagerAt = dx;
        tabs[tab].setTranslationX(dx);
        if (beside < 0) return;
        tabs[beside].setTranslationX(dx + (dx < 0 ? W : -W));
        float t = Math.abs(dx) / W;
        header.one().between(tab, beside, t);
        header.setPageOffset(Ui.lerp(headOffset(tabs[tab].top()), headOffset(tabs[beside].top()), t));
    }

    /** How far a tab's header is closed: one with something opened over it is not seen. */
    private static float headOffset(Page p) { return p.back ? 0f : p.scroll.getScrollY(); }

    private void pagerRelease(float v) {
        int W = Math.max(1, pageHost.getWidth());
        boolean goes = beside >= 0 && (Math.abs(v) > Ui.dpf(400) ? Math.signum(v) == Math.signum(pagerAt) : Math.abs(pagerAt) > W / 2f);
        slidePager(goes ? Math.signum(pagerAt) * W : 0f, goes, W);
    }

    private void slidePager(float to, boolean goes, int W) {
        float from = pagerAt;
        pagerAnim = Ui.animate(from, to, PAGE_MS, One.CROSS, a -> placePager((float) a.getAnimatedValue(), W));
        pagerAnim.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator a) { settlePager(goes); }
        });
    }

    private void settlePager(boolean goes) {
        pagerAnim = null;
        int left = tab, now = goes && beside >= 0 ? beside : tab;
        for (NavStack s : tabs) s.setTranslationX(0f);
        if (now != left) {
            tab = now;
            tabs[left].setVisibility(View.INVISIBLE);
            beside = -1;
            if (dock.selected != now) dock.select(now, false);
            if (sidebar != null) sidebar.setSelected(now);
        } else hideBeside();
        pagerAt = 0f;
        header.one().between(now, now, 1f);
        syncHeader();
    }

    /** From one tab to another by a tap: they slide past each other, as far apart as they may be in the row. */
    private void slideToTab(int i) {
        if (pagerAnim != null) pagerAnim.end();
        if (i == tab) return;
        int W = Math.max(1, pageHost.getWidth());
        beside = i;
        showBeside(i);
        pagerAt = 0f;
        if (!root.isLaidOut() || !android.animation.ValueAnimator.areAnimatorsEnabled()) { settlePager(true); return; }
        slidePager(i > tab ? -W : W, true, W);
    }

    void syncHeader() {
        Page page = currentPage();
        int[] src = page.headerIcons;
        boolean atRoot = Ui.oneChrome() && !page.back && !searching;
        if (atRoot) src = ONE_ROOT_ICONS;
        else if (Ui.oneChrome() && searching) src = new int[0];
        header.one().sidebar = tabletUi();
        header.setRoot(atRoot);
        if (beside < 0) header.one().between(tab, tab, 1f);
        if ((src == null || src.length == 0) && page.back && Dock.railFor(Ui.screenW, Ui.screenH)) {
            src = new int[]{Icons.QUEUE, Icons.PROFILE};
        }
        int[] resolved = src;
        if (src != null && src.length > 0) {
            for (int ic : src) {
                if (ic == Icons.QUEUE) {
                    resolved = src.clone();
                    int si = sourceIcon();
                    for (int i = 0; i < resolved.length; i++) {
                        if (resolved[i] == Icons.QUEUE) resolved[i] = si;
                    }
                    break;
                }
            }
        }
        if (Ui.oneChrome() && page.back && resolved != null) {
            resolved = resolved.clone();
            for (int i = 0; i < resolved.length; i++) if (resolved[i] == Icons.MORE) resolved[i] = Icons.MORE_VERT;
        }
        header.configure(page.title, resolved, page.back);
        if (desktopToolbar != null) {
            desktopToolbar.configure(page.title, searching || tabs[tab].stack.size() > 1, sourceIcon());
            desktopToolbar.setSidebarOpen(sideP > 0.5f);
        }
        updateScrollChrome(page);
    }

    void syncDesktopChrome() {
        if (desktopToolbar == null || header == null) return;
        if (Ui.desktopUi) {
            header.setVisibility(View.GONE);
            desktopToolbar.setVisibility(playerP >= 0.999f ? View.INVISIBLE : View.VISIBLE);
            desktopToolbar.refreshStyle();
            desktopToolbar.setSidebarOpen(sideP > 0.5f);
        } else {
            desktopToolbar.setVisibility(View.GONE);
            header.setVisibility(playerP >= 0.999f ? View.INVISIBLE : View.VISIBLE);
        }
    }

    void refreshCurrentPage() {
        Page cur = currentPage();
        if (cur == null) return;
        YouTubeMusic.forgetDetails();
        if (cur.onPullRefresh != null) cur.onPullRefresh.run();
        else cur.rebuild();
        if (sidebar != null) { sidebar.buildLibrary(); sidebar.refreshPlaylists(); sidebar.refreshProfile(); }
    }

    void onDesktopSearchQuery(String q, boolean submit) {
        String s = q == null ? "" : q.trim();
        if (s.isEmpty() && !submit) {
            if (searching) onExitSearch();
            return;
        }
        if (!searching) {
            if (searchPage == null) {
                searchPage = new Pages.SearchPage(this);
                pageHost.addView(searchPage, match());
            }
            searching = true;
            searchPage.setVisibility(View.VISIBLE);
            searchPage.show();
            searchPage.setAlpha(1f);
            searchPage.setTranslationY(0f);
            syncHeader();
        }
        if (searchPage != null) searchPage.query(q, submit);
    }

    void updateScrollChrome(Page p) {
        float t = p.titleProgress();
        header.setStage(p.stage);
        header.setScroll(t, p.blurProgress());
        if (!p.back && !searching && beside < 0) header.setPageOffset(p.scroll.getScrollY());
        if (p.bigTitle != null) p.bigTitle.setAlpha(1f - t);
    }

    /** The page in front took its cover's colour: the header's wash follows. */
    void onPageStage(Page p) {
        if (p != currentPage()) return;
        header.setStage(p.stage);
        if (backdrop != null) backdrop.invalidate();
    }

    private float collapseAcc;

    void onPageScroll(Page p, int y, int dy) {
        if (p != currentPage()) return;
        updateScrollChrome(p);
        if (dock.inSearch()) { dock.hideIme(); return; }
        if ((dy > 0) != (collapseAcc > 0)) collapseAcc = 0;
        collapseAcc += dy;
        if (y < Ui.dp(60)) dock.setCollapsed(false);
        else if (collapseAcc > Ui.dp(28)) dock.setCollapsed(true);
        else if (collapseAcc < -Ui.dp(14)) dock.setCollapsed(false);
    }

    private Runnable pendingTabShow;

    private void switchTab(int i) {
        if (i == tab) return;
        if (Ui.oneChrome()) { dock.select(i, false); slideToTab(i); return; }
        final NavStack from = tabs[tab], to = tabs[i];
        tab = i;
        if (pendingTabShow != null) { root.removeCallbacks(pendingTabShow); pendingTabShow = null; }
        if (dock.selected != i) dock.select(i, true);
        from.animate().cancel();
        to.animate().cancel();
        // Keep previously visited tabs INVISIBLE (never GONE); NO .withLayer() to avoid dual full-screen FBO allocation stutter!
        final boolean wasStarted = to.top().isStarted();
        final boolean needsDeferredRebuild = wasStarted && to.top().dirty;
        if (!wasStarted) to.top().show();
        long dur = Ui.eStyle ? 340 : 210;
        from.animate().alpha(0f).setStartDelay(0).setDuration(Ui.eStyle ? 80 : 120)
                .withEndAction(() -> {
                    from.setVisibility(from.top().isStarted() ? View.INVISIBLE : View.GONE);
                    from.setAlpha(1f);
                }).start();
        to.setVisibility(View.VISIBLE);
        to.setAlpha(0f);
        to.setScaleX(1f);
        to.setScaleY(1f);
        to.setTranslationY(Ui.dpf(Ui.eStyle ? 12 : 8));
        to.animate().alpha(1f).translationY(0f).setStartDelay(0).setDuration(dur)
                .setInterpolator(Ui.eStyle ? Ui.M3_SPATIAL : Ui.EMPHASIZED).start();
        if (needsDeferredRebuild) {
            // Cancelable rebuild strictly after the transition settles
            pendingTabShow = () -> {
                pendingTabShow = null;
                if (!isFinishing() && !isDestroyed() && tab == i && to.top().dirty) {
                    to.postOnAnimation(() -> {
                        if (!isFinishing() && !isDestroyed() && tab == i && to.top().dirty) to.top().show();
                    });
                }
            };
            root.postDelayed(pendingTabShow, dur + 48);
        }
        if (sidebar != null) sidebar.setSelected(i);
        dock.setCollapsed(false);
        syncHeader();
    }

    // ------------------------------------------------------------------ Dock.Listener
    @Override public void onTab(int index, boolean reselect) {
        if (searching) { onExitSearch(); dock.select(index, true); }
        if (reselect) {
            NavStack s = tabs[index];
            if (s.stack.size() > 1) s.popToRoot(); else s.top().scrollToTop();
            return;
        }
        switchTab(index);
    }

    @Override public void onMini() { np.open(); }

    @Override public boolean onMiniPull(int phase, float v) { return np != null && np.pull(phase, v); }

    @Override public void onMiniAction(int which, RectF anchor) {
        if (which == Dock.MINI_MORE) np.trackMenuAt(anchor);
        else if (which == Dock.MINI_DEVICE) np.deviceMenuAt(anchor);
        else if (which == Dock.MINI_VOLUME) showMiniVolumeMenu(anchor);
        else np.openPanel(which == Dock.MINI_LYRICS ? 1 : 2);
    }

    private void showMiniVolumeMenu(RectF anchor) {
        android.media.AudioManager audio = (android.media.AudioManager) getSystemService(Context.AUDIO_SERVICE);
        if (audio == null) return;
        int cur = audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC);
        int max = Math.max(1, audio.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC));
        int pct = Math.round(cur * 100f / max);
        List<GlassMenu.Entry> e = new ArrayList<>();
        e.add(new GlassMenu.Entry(getString(R.string.desktop_vol_fmt, pct), Icons.VOLUME, false, null));
        e.add(new GlassMenu.Entry(getString(R.string.desktop_vol_up), Icons.VOLUME, false, () ->
                audio.adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC, android.media.AudioManager.ADJUST_RAISE, 0)));
        e.add(new GlassMenu.Entry(getString(R.string.desktop_vol_down), Icons.VOLUME_LOW, false, () ->
                audio.adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC, android.media.AudioManager.ADJUST_LOWER, 0)));
        e.add(new GlassMenu.Entry(getString(R.string.desktop_vol_mute), Icons.VOLUME_LOW, cur == 0, () ->
                audio.adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC, android.media.AudioManager.ADJUST_TOGGLE_MUTE, 0)));
        GlassMenu.show(this, anchor, e);
    }

    // ------------------------------------------------------------------ tablet & desktop sidebar
    private Sidebar sidebar;
    /** Survives fold / rotation re-creation so the sidebar comes back where the user left it. */
    static boolean sidebarWanted;
    static boolean desktopSidebarUserCollapsed;
    private float sideP;
    private android.animation.ValueAnimator sideAnim;

    boolean tabletUi() { return Dock.tabletFor(root.getWidth() > 0 ? root.getWidth() : Ui.screenW, root.getHeight() > 0 ? root.getHeight() : Ui.screenH); }

    @Override public void onSidebar() { if (sideP > 0.5f) closeSidebar(); else openSidebar(true); }

    void openSidebar(boolean animate) {
        if (!tabletUi()) return;
        if (searching && !Ui.desktopUi) onExitSearch();
        if (Ui.desktopUi) desktopSidebarUserCollapsed = false; else sidebarWanted = true;
        int W = root.getWidth() > 0 ? root.getWidth() : Ui.screenW;
        float sw = Sidebar.widthFor(W);
        if (sidebar == null) {
            sidebar = new Sidebar(this);
            // above the page, below the header / dock / player
            // right above the page backdrop (the in-app player WebView may sit before it at index 0)
            root.addView(sidebar, root.indexOfChild(backdrop) + 1, new FrameLayout.LayoutParams((int) sw, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        sidebar.getLayoutParams().width = (int) sw;
        sidebar.setSelected(tab);
        sidebar.refreshProfile();
        sidebar.refreshPlaylists();
        sidebar.setVisibility(View.VISIBLE);
        if (desktopToolbar != null) desktopToolbar.setSidebarOpen(true);
        // content re-flows once into the narrower area, then slides over to its new place
        setContentInset((int) sw);
        animateSidebar(1f, animate);
    }

    void closeSidebar() {
        if (Ui.desktopUi) desktopSidebarUserCollapsed = true; else sidebarWanted = false;
        if (sidebar == null || sideP <= 0f) return;
        animateSidebar(0f, true);
    }

    private void animateSidebar(float to, boolean animate) {
        if (sideAnim != null) sideAnim.cancel();
        if (!animate) { applySidebar(to); if (to == 0f) finishClose(); return; }
        sideAnim = Ui.animate(sideP, to, to > 0 ? 460 : 380, Ui.EMPHASIZED, a -> applySidebar((float) a.getAnimatedValue()));
        sideAnim.addListener(new android.animation.AnimatorListenerAdapter() {
            boolean canceled;
            @Override public void onAnimationCancel(android.animation.Animator a) { canceled = true; }
            @Override public void onAnimationEnd(android.animation.Animator a) { if (!canceled && to == 0f) finishClose(); }
        });
    }

    /** One frame of the open / close slide: sidebar in from the left, content (already inset) slides along. */
    private void applySidebar(float p) {
        sideP = p;
        float sw = sidebar == null ? 0 : sidebar.getLayoutParams().width;
        if (sidebar != null) sidebar.setTranslationX(-sw * (1f - p));
        float dx = -sw * (1f - p);
        pageHost.setTranslationX(dx);
        header.setTranslationX(dx);
        if (desktopToolbar != null) desktopToolbar.setTranslationX(dx);
        dock.setSidebar(sw, p);
    }

    /** Closed: hide the sidebar and give the content its full width back. */
    private void finishClose() {
        sideP = 0f;
        if (sidebar != null) sidebar.setVisibility(View.GONE);
        setContentInset(0);
        pageHost.setTranslationX(0);
        header.setTranslationX(0);
        if (desktopToolbar != null) {
            desktopToolbar.setTranslationX(0);
            desktopToolbar.setSidebarOpen(false);
        }
        dock.setSidebar(0, 0);
    }

    private int contentInset = -1;

    private void setContentInset(int px) {
        if (px == contentInset) return;
        contentInset = px;
        ((FrameLayout.LayoutParams) pageHost.getLayoutParams()).leftMargin = px;
        pageHost.requestLayout();
        ((FrameLayout.LayoutParams) header.getLayoutParams()).leftMargin = px;
        header.requestLayout();
        if (desktopToolbar != null) {
            ((FrameLayout.LayoutParams) desktopToolbar.getLayoutParams()).leftMargin = px;
            desktopToolbar.requestLayout();
        }
        // pages that size their grids from the content width lay out again for the new width
        for (NavStack s : tabs) for (Page p : s.stack) if (p instanceof Pages.ExplorePage) p.rebuild();
    }

    int contentInsetPx() { return Math.max(0, contentInset); }

    void sidebarSearch() {
        closeSidebar();
        root.postDelayed(this::onSearch, 300);
    }

    void sidebarTab(int i) {
        if (i == tab) { NavStack s = tabs[i]; if (s.stack.size() > 1) s.popToRoot(); else s.top().scrollToTop(); return; }
        onTab(i, false);
    }

    /** Sidebar library shortcuts: library tab, back to its root, then that list. */
    void openLibrarySection(String kind) {
        if (tab != 2) onTab(2, false);
        tabs[2].popToRoot();
        Page page;
        switch (kind) {
            case "all": { Widgets.Item all = new Widgets.Item(); all.title = getString(R.string.all_songs); page = new Pages.LocalListPage(this, all); break; }
            case "lalbums": page = new LocalGroupsPage(this, true); break;
            case "lartists": page = new LocalGroupsPage(this, false); break;
            default: {
                if (!Spotify.loggedIn()) { Player.toast(R.string.login_needed); return; }
                int title = "liked".equals(kind) ? R.string.lib_liked : "playlists".equals(kind) ? R.string.lib_playlists
                        : "albums".equals(kind) ? R.string.lib_albums : "artists".equals(kind) ? R.string.lib_artists : R.string.lib_recent;
                page = new Pages.ListPage(this, getString(title), kind);
            }
        }
        push(page);
    }

    @Override public void onSearch() {
        if (Ui.desktopUi && desktopToolbar != null) {
            desktopToolbar.focusSearch();
            return;
        }
        if (searchPage == null) {
            searchPage = new Pages.SearchPage(this);
            pageHost.addView(searchPage, match());
        }
        searching = true;
        searchPage.setVisibility(View.VISIBLE);
        searchPage.show();
        searchPage.setAlpha(0f);
        searchPage.setTranslationY(Ui.dp(16));
        searchPage.animate().alpha(1f).translationY(0).setDuration(320).setInterpolator(Ui.EMPHASIZED).start();
        dock.setSearchMode(true);
        syncHeader();
    }

    @Override public void onExitSearch() {
        searching = false;
        dock.setSearchMode(false);
        if (desktopToolbar != null) desktopToolbar.clearSearch();
        if (searchPage != null) {
            Pages.SearchPage s = searchPage;
            s.animate().alpha(0f).setDuration(200).withEndAction(() -> s.setVisibility(View.GONE)).start();
        }
        header.post(this::syncHeader);
    }

    @Override public void onQuery(String q, boolean submit) {
        if (searchPage != null) searchPage.query(q, submit);
    }

    // ------------------------------------------------------------------ Header.Listener
    @Override public void onHeaderButton(int icon, RectF anchor) {
        if (icon == Icons.SEARCH && currentPage().detail == null) { onSearch(); return; }
        if (icon == Icons.MORE_VERT && !currentPage().back) { showRootMenu(anchor); return; }
        if (icon == Icons.QUEUE || icon == Icons.SPOTIFY || icon == Icons.YTM || icon == Icons.PRISM || icon == Icons.TIDAL) {
            // music source picker: Local / Spotify / YouTube Music / TIDAL
            List<GlassMenu.Entry> e = new ArrayList<>();
            addSources(e, anchor);
            GlassMenu.show(this, anchor, e);
        } else if (icon == Icons.PROFILE) {
            showSourceMenu(anchor);
        } else if (icon == Icons.SORT || icon == Icons.SEARCH) {
            DetailPanel detail = currentPage().detail;
            if (detail == null) return;
            if (icon == Icons.SORT) detail.sortMenu(anchor);
            else detail.toggleSearch();
        } else if (icon == Icons.MORE || icon == Icons.MORE_VERT) {
            Page p = currentPage();
            if (p instanceof Pages.DetailPage) ((Pages.DetailPage) p).openMenu(anchor);
            else if (p instanceof Pages.YtmDetailPage) ((Pages.YtmDetailPage) p).openMenu(anchor);
            else if (p instanceof Pages.LocalListPage) ((Pages.LocalListPage) p).openMenu(anchor);
            else if (p instanceof Pages.UnifiedPlaylistDetailPage) ((Pages.UnifiedPlaylistDetailPage) p).openMenu(anchor);
            else if (p instanceof Pages.MenuPage) ((Pages.MenuPage) p).openMenu(anchor);
        }
    }

    private void addSources(List<GlassMenu.Entry> e, RectF anchor) {
        e.add(new GlassMenu.Entry(getString(R.string.source_local), Icons.PRISM, isLocalSource(), () -> setSource("local")));
        e.add(new GlassMenu.Entry("Spotify", Icons.SPOTIFY, isSpotifySource(), () -> setSource("spotify")));
        e.add(new GlassMenu.Entry(getString(R.string.source_ytm), Icons.YTM, isYtmSource(), () -> setSource("ytm")));
        e.add(new GlassMenu.Entry(getString(R.string.source_tidal), Icons.TIDAL, isTidalSource(), () -> setSource("tidal")));
        if (isSpotifySource() && Spotify.loggedIn())
            e.add(new GlassMenu.Entry(getString(R.string.choose_device), Icons.DEVICE, false, () -> np.deviceMenuAt(anchor)));
    }

    /** G style: everything the other styles keep behind two buttons at the top. */
    private void showRootMenu(RectF anchor) {
        List<GlassMenu.Entry> e = new ArrayList<>();
        addSources(e, anchor);
        addSourceEntries(e);
        GlassMenu.show(this, anchor, e);
    }

    private static final int ASK_VOICE = 71;
    @Override public void onVoiceSearch() {
        Intent ask = new Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, getString(R.string.search_hint));
        try { startActivityForResult(ask, ASK_VOICE); }
        catch (android.content.ActivityNotFoundException e) { Player.toast(R.string.voice_search_missing); }
    }

    private void showSourceMenu(RectF anchor) {
        List<GlassMenu.Entry> e = new ArrayList<>();
        addSourceEntries(e);
        GlassMenu.show(this, anchor, e);
    }

    private void addSourceEntries(List<GlassMenu.Entry> entries) {
        if (isTidalSource()) {
            if (Tidal.loggedIn()) {
                entries.add(new GlassMenu.Entry(Tidal.accountLabel(this), Icons.TIDAL, false, () -> push(new Settings.TidalAccountPage(this))));
                entries.add(new GlassMenu.Entry(getString(R.string.logout), Icons.LOGOUT, false, () -> {
                    Tidal.logout();
                    reloadAll();
                }));
            } else {
                entries.add(new GlassMenu.Entry(getString(R.string.connect_tidal), Icons.TIDAL, false, () -> {
                    if (Tidal.configured()) Tidal.login(this); else push(new Settings.TidalAccountPage(this));
                }));
            }
        } else if (isYtmSource()) {
            if (YouTubeMusic.signedIn(this)) {
                entries.add(new GlassMenu.Entry(YouTubeMusic.accountLabel(this), Icons.YTM, false, () -> push(new Settings.YouTubeMusicAccountPage(this))));
                entries.add(new GlassMenu.Entry(getString(R.string.logout), Icons.LOGOUT, false, () -> {
                    YouTubeMusic.signOut(this);
                    reloadAll();
                }));
            } else {
                entries.add(new GlassMenu.Entry(getString(R.string.ytm_sign_in), Icons.YTM, false, () -> YouTubeMusic.showSignInDialog(this, this::reloadAll)));
            }
        } else if (Spotify.loggedIn()) {
            entries.add(new GlassMenu.Entry(Widgets.nonEmpty(Spotify.userName, getString(R.string.connected)), Icons.PROFILE, false, () -> push(new Settings.AccountPage(this))));
            entries.add(new GlassMenu.Entry(getString(R.string.logout), Icons.LOGOUT, false, () -> {
                Spotify.logout();
                Player.track = null;
                Player.notifyAll0();
                reloadAll();
            }));
        } else {
            entries.add(new GlassMenu.Entry(getString(R.string.connect_spotify), Icons.LINK, false, () -> {
                if (Spotify.configured()) Spotify.login(this); else push(new Settings.AccountPage(this));
            }));
        }
    }

    @Override public void onPullRemoteOverride(OverrideService.Peer peer) {
        if (peer == null) return;
        String name = DeviceNames.resolve(this, peer.name, "");
        if (name.isEmpty()) name = peer.name == null ? "Prism" : peer.name;
        Toast.makeText(this, getString(R.string.override_pull_requested, name), Toast.LENGTH_SHORT).show();
        if (overrideFx != null) overrideFx.showPullStart(name, peer.trackArt);
        if ("spotify".equals(peer.source) && Spotify.loggedIn() && Spotify.hasScope("streaming")) {
            startSpotifyPlayer();
            SpotifyWeb.wakeForBackground();
        } else if ("ytm".equals(peer.source)) {
            YouTubeMusic.wakeForBackground();
        } else if ("tidal".equals(peer.source)) {
            TidalWeb.wakeForBackground();
        }
        OverridePull.start(this, this, peer, ok -> {
            if (!ok) {
                if (overrideFx != null) overrideFx.finishPull(false);
                Toast.makeText(this, R.string.override_failed, Toast.LENGTH_SHORT).show();
            }
        });
    }

    @Override public void onBack() { onBackPressed(); }

    @Override public android.view.ViewGroup playerRoot() { return root; }

    /** Starts the in-app Spotify player, or asks to reconnect once if the old login lacks "streaming". */
    @Override public void startSpotifyPlayer() {
        if (!Spotify.loggedIn()) return;
        if (!Spotify.hasScope("streaming")) {
            if (!prefs(this).getBoolean("asked_streaming", false)) {
                prefs(this).edit().putBoolean("asked_streaming", true).apply();
                Toast.makeText(this, R.string.relogin_streaming, Toast.LENGTH_LONG).show();
            }
            return;
        }
        SpotifyWeb.start(this, root);
    }

    @Override protected void onDestroy() {
        if (elsewhere) { super.onDestroy(); return; }
        if (autoAodRxRegistered) {
            try { unregisterReceiver(autoAodScreenOffRx); } catch (Throwable ignored) {}
            autoAodRxRegistered = false;
        }
        Power.listeners.remove(powerChanged);
        if (Player.activity == this) Player.activity = null;
        if (activeInstance == this) activeInstance = null;
        isForeground = false;
        if (activeInstance == null) OverrideService.releaseListener(getApplicationContext());
        // Keep Override discovery & BLE wake active while Override is enabled (zero background notification)
        if (isFinishing() && !OverrideService.enabled(this)) OverrideService.stop();
        if (isFinishing() && !Player.playing && !NpuAudio.enabled(this)) NpuAudio.release();
        // closing the app (Recents swipe / back) while Spotify plays in-app: the player keeps running in this process
        // under the media service, like any music app. Paused, or a re-creation: just let go of this window.
        if (isFinishing() && !(Player.playing && (LocalMusic.PlaybackService.inApp() || Player.ytm() || Player.tidal()))) {
            SpotifyWeb.stop();
            YouTubeMusic.stopWeb();
            TidalWeb.stop();
            if (!Player.playing) LocalMusic.PlaybackService.stopNow();
        } else {
            SpotifyWeb.detach(this);
            YouTubeMusic.detachWeb(this);
            TidalWeb.detach(this);
        }
        super.onDestroy();
    }

    // ------------------------------------------------------------------ music source
    static String source(Context c) {
        return prefs(c).getString("source", Spotify.loggedIn() ? "spotify" : "local");
    }

    /** On-device music is the default until a Spotify account is connected. */
    static boolean isLocalSource(Context c) { return "local".equals(source(c)); }
    static boolean isYtmSource(Context c) { return "ytm".equals(source(c)); }
    static boolean isTidalSource(Context c) { return "tidal".equals(source(c)); }

    boolean isLocalSource() { return isLocalSource(this); }
    boolean isYtmSource() { return isYtmSource(this); }
    boolean isTidalSource() { return isTidalSource(this); }
    boolean isSpotifySource() { return !isLocalSource() && !isYtmSource() && !isTidalSource(); }

    // ------------------------------------------------------------------ custom album & playlist covers
    private String coverAlbum;
    private java.util.function.Consumer<Uri> playlistCoverCb;
    private java.util.function.Consumer<String> lyricsPickCb;
    private Runnable unifiedImportCb;

    void pickLyricsFile(java.util.function.Consumer<String> cb) {
        lyricsPickCb = cb;
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
        try { startActivityForResult(i, 81); } catch (Exception e) { Toast.makeText(this, R.string.action_failed, Toast.LENGTH_SHORT).show(); }
    }

    void exportUnifiedPlaylists() {
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/json")
                .putExtra(Intent.EXTRA_TITLE, "prism_unified_playlists.json");
        try { startActivityForResult(i, 79); } catch (Exception e) { Toast.makeText(this, R.string.action_failed, Toast.LENGTH_SHORT).show(); }
    }

    void importUnifiedPlaylists(Runnable onDone) {
        unifiedImportCb = onDone;
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*");
        try { startActivityForResult(i, 80); } catch (Exception e) { Toast.makeText(this, R.string.action_failed, Toast.LENGTH_SHORT).show(); }
    }

    /** B1D9: an imported list says which songs are not on this device, not only how many. */
    private void showLostSongs(M3uPlaylist.ImportResult r) {
        if (isFinishing()) return;
        String songs = String.join("\n", r.lost.subList(0, Math.min(500, r.lost.size())));
        new android.app.AlertDialog.Builder(this)
                .setTitle(getString(R.string.m3u_imported_missing, r.matched, r.missing))
                .setMessage(songs)
                .setPositiveButton(android.R.string.ok, null)
                .setNeutralButton(android.R.string.copy, (d, w) -> ((android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE))
                        .setPrimaryClip(android.content.ClipData.newPlainText("Prism", songs)))
                .show();
    }

    void pickCover(String albumKey) {
        coverAlbum = albumKey;
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*");
        try { startActivityForResult(i, 77); } catch (Exception e) { Toast.makeText(this, R.string.action_failed, Toast.LENGTH_SHORT).show(); }
    }

    void pickPlaylistCover(java.util.function.Consumer<Uri> cb) {
        playlistCoverCb = cb;
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*");
        try { startActivityForResult(i, 78); } catch (Exception e) { Toast.makeText(this, R.string.action_failed, Toast.LENGTH_SHORT).show(); }
    }

    @SuppressWarnings("deprecation")
    @Override protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (code == ASK_VOICE) {
            List<String> said = result == RESULT_OK && data != null ? data.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS) : null;
            if (said != null && !said.isEmpty() && searching) dock.searchFor(said.get(0));
            return;
        }
        if (result != RESULT_OK || data == null || data.getData() == null) return;
        if (receivePlaylistCover(code, data)) return;
        if (exportSharedPlaylists(code, data)) return;
        if (importSharedPlaylists(code, data)) return;
        if (receiveLyricsFile(code, data)) return;
        if (backupPicked(code, data.getData())) return;
        if (m3uPicked(code, data.getData())) return;
        if (code != 77 || coverAlbum == null) return;
        String album = coverAlbum;
        Uri img = data.getData();
        Spotify.IO.execute(() -> {
            // decode + save off the main thread; the swap on screen happens through LocalMusic.artChanged
            boolean ok = LocalMusic.setCover(album, img);
            if (!ok) Spotify.MAIN.post(() -> Toast.makeText(this, R.string.action_failed, Toast.LENGTH_SHORT).show());
        });
    }

    private boolean receivePlaylistCover(int code, Intent data) {
        if (code == 78 && playlistCoverCb != null) {
            java.util.function.Consumer<Uri> cb = playlistCoverCb;
            playlistCoverCb = null;
            cb.accept(data.getData());
            return true;
        }
        return false;
    }

    private boolean exportSharedPlaylists(int code, Intent data) {
        if (code == 79) {
            final Uri outUri = data.getData();
            Spotify.IO.execute(() -> {
                boolean ok = false;
                try (java.io.OutputStream os = getContentResolver().openOutputStream(outUri)) {
                    if (os != null) {
                        os.write(UnifiedPlaylist.exportJson(this).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                        ok = true;
                    }
                } catch (Throwable ignored) {}
                final boolean fok = ok;
                Spotify.MAIN.post(() -> Toast.makeText(this, fok ? R.string.upl_export_ok : R.string.action_failed, Toast.LENGTH_SHORT).show());
            });
            return true;
        }
        return false;
    }

    private boolean importSharedPlaylists(int code, Intent data) {
        if (code == 80) {
            final Uri inUri = data.getData();
            final Runnable doneCb = unifiedImportCb;
            unifiedImportCb = null;
            Spotify.IO.execute(() -> {
                int merged = 0;
                try (java.io.InputStream is = getContentResolver().openInputStream(inUri)) {
                    if (is != null) {
                        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                        byte[] buf = new byte[16384];
                        int n, tot = 0;
                        while ((n = is.read(buf)) > 0) {
                            tot += n;
                            if (tot > 4 * 1024 * 1024) break;
                            bos.write(buf, 0, n);
                        }
                        if (tot <= 4 * 1024 * 1024) {
                            merged = UnifiedPlaylist.importJsonMerge(this, bos.toString("UTF-8"));
                        }
                    }
                } catch (Throwable ignored) {}
                final int fm = merged;
                Spotify.MAIN.post(() -> {
                    if (fm > 0) {
                        Toast.makeText(this, getString(R.string.upl_import_ok, fm), Toast.LENGTH_SHORT).show();
                        if (doneCb != null) doneCb.run();
                    } else {
                        Toast.makeText(this, R.string.action_failed, Toast.LENGTH_SHORT).show();
                    }
                });
            });
            return true;
        }
        return false;
    }

    void saveBackup() {
        String day = new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(new java.util.Date());
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("application/zip")
                .putExtra(Intent.EXTRA_TITLE, "Prism_" + day + ".zip");
        try { startActivityForResult(i, 82); } catch (Exception e) { Toast.makeText(this, R.string.action_failed, Toast.LENGTH_SHORT).show(); }
    }

    private boolean askedForRestore;

    void restoreBackup() {
        // songs are matched by name with the library here, so Prism should be able to see it first
        if (!LocalMusic.hasPermission(this) && !askedForRestore) {
            askedForRestore = true;
            Toast.makeText(this, R.string.backup_need_music, Toast.LENGTH_LONG).show();
            LocalMusic.requestPermission(this);
            return;
        }
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
        try { startActivityForResult(i, 83); } catch (Exception e) { Toast.makeText(this, R.string.action_failed, Toast.LENGTH_SHORT).show(); }
    }

    private UnifiedPlaylist.Playlist pendingM3uExport;
    private Runnable pendingM3uRefresh;

    void importM3uPlaylist(Runnable onDone) {
        if (!LocalMusic.hasPermission(this)) {
            LocalMusic.requestPermission(this);
            Toast.makeText(this, R.string.backup_need_music, Toast.LENGTH_LONG).show();
            return;
        }
        pendingM3uRefresh = onDone;
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
        try { startActivityForResult(i, 84); } catch (Exception e) { Toast.makeText(this, R.string.action_failed, Toast.LENGTH_SHORT).show(); }
    }

    void exportM3uPlaylist(UnifiedPlaylist.Playlist pl) {
        if (pl == null) return;
        pendingM3uExport = pl;
        String safe = pl.name == null ? "playlist" : pl.name.replaceAll("[\\\\/:*?\"<>|]", "_");
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                .setType("audio/x-mpegurl").putExtra(Intent.EXTRA_TITLE, safe + ".m3u8");
        try { startActivityForResult(i, 85); } catch (Exception e) { Toast.makeText(this, R.string.action_failed, Toast.LENGTH_SHORT).show(); }
    }

    private boolean m3uPicked(int code, Uri file) {
        if (code != 84 && code != 85) return false;
        if (code == 84) {
            final Runnable done = pendingM3uRefresh;
            pendingM3uRefresh = null;
            LocalMusic.load(this, () -> Spotify.IO.execute(() -> {
                String label = "M3U";
                try (android.database.Cursor cur = getContentResolver().query(file, new String[]{android.provider.OpenableColumns.DISPLAY_NAME}, null, null, null)) {
                    if (cur != null && cur.moveToFirst()) label = cur.getString(0);
                } catch (Exception ignored) {}
                M3uPlaylist.ImportResult res = null;
                try (java.io.InputStream in = getContentResolver().openInputStream(file)) {
                    if (in != null) res = M3uPlaylist.importToUnified(this, label, in);
                } catch (Exception ignored) {}
                final M3uPlaylist.ImportResult fin = res;
                Spotify.MAIN.post(() -> {
                    if (fin == null) Toast.makeText(this, R.string.m3u_import_failed, Toast.LENGTH_SHORT).show();
                    else if (fin.missing > 0) showLostSongs(fin);
                    else Toast.makeText(this, getString(R.string.m3u_imported, fin.matched), Toast.LENGTH_SHORT).show();
                    if (done != null) done.run();
                });
            }));
        } else {
            final UnifiedPlaylist.Playlist pl = pendingM3uExport;
            pendingM3uExport = null;
            if (pl != null) Spotify.IO.execute(() -> {
                boolean ok = false;
                try (java.io.OutputStream os = getContentResolver().openOutputStream(file, "wt")) {
                    if (os != null) { M3uPlaylist.exportUnified(this, pl, os); ok = true; }
                } catch (Exception ignored) {}
                final int msg = ok ? R.string.m3u_exported : R.string.m3u_export_failed;
                Spotify.MAIN.post(() -> Toast.makeText(this, msg, Toast.LENGTH_SHORT).show());
            });
        }
        return true;
    }

    private boolean backupPicked(int code, Uri file) {
        if (code != 82 && code != 83) return false;
        LocalMusic.load(this, () -> {
            List<Player.Track> songs = new ArrayList<>(LocalMusic.songs);
            Spotify.IO.execute(() -> {
                if (code == 82) writeBackup(songs, file);
                else readBackup(songs, file);
            });
        });
        return true;
    }

    private void writeBackup(List<Player.Track> songs, Uri file) {
        boolean ok = false;
        try (java.io.OutputStream os = getContentResolver().openOutputStream(file, "wt")) {
            if (os != null) {
                Backup.write(this, songs, os);
                ok = true;
            }
        } catch (Exception e) { android.util.Log.w("Prism", "backup", e); }
        final int text = ok ? R.string.backup_saved : R.string.backup_save_failed;
        Spotify.MAIN.post(() -> Toast.makeText(this, text, Toast.LENGTH_SHORT).show());
    }

    private void readBackup(List<Player.Track> songs, Uri file) {
        int missing = -1;
        try (java.io.InputStream in = getContentResolver().openInputStream(file)) {
            if (in != null) missing = Backup.restore(this, songs, in);
        } catch (Exception e) { android.util.Log.w("Prism", "restore", e); }
        final int n = missing;
        Spotify.MAIN.post(() -> {
            String text = n < 0 ? getString(R.string.backup_restore_failed) : n == 0 ? getString(R.string.backup_restored)
                    : getString(R.string.backup_restored_missing, n);
            Toast.makeText(this, text, Toast.LENGTH_LONG).show();
            if (n < 0) return;
            Power.setMode(this, prefs(this).getString(Power.PREF, Power.AUTO));
            // covers and disc merging may differ now
            LocalMusic.load(this, () -> {
                LocalMusic.applyChannelBalance();
                if (!isDestroyed()) recreate();
            });
        });
    }

    private boolean receiveLyricsFile(int code, Intent data) {
        if (code == 81 && lyricsPickCb != null) {
            final Uri inUri = data.getData();
            final java.util.function.Consumer<String> cb = lyricsPickCb;
            lyricsPickCb = null;
            Spotify.IO.execute(() -> {
                String text = null;
                text = readLyricsFile(inUri, text);
                final String out = text;
                Spotify.MAIN.post(() -> {
                    if (out != null && !out.trim().isEmpty()) cb.accept(out);
                    else Toast.makeText(this, R.string.action_failed, Toast.LENGTH_SHORT).show();
                });
            });
            return true;
        }
        return false;
    }

    private String readLyricsFile(Uri inUri, String text) {
        try (java.io.InputStream is = getContentResolver().openInputStream(inUri)) {
            if (is != null) {
                java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                byte[] buf = new byte[16384];
                int n, tot = 0;
                while ((n = is.read(buf)) > 0) {
                    tot += n;
                    if (tot > 2 * 1024 * 1024) break;
                    bos.write(buf, 0, n);
                }
                if (tot <= 2 * 1024 * 1024) {
                    byte[] rawBytes = bos.toByteArray();
                    try {
                        java.nio.charset.CharsetDecoder dec = java.nio.charset.StandardCharsets.UTF_8.newDecoder()
                                .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                                .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT);
                        text = dec.decode(java.nio.ByteBuffer.wrap(rawBytes)).toString();
                    } catch (Throwable badUtf8) {
                        text = new String(rawBytes, java.nio.charset.Charset.forName("EUC-KR"));
                    }
                }
            }
        } catch (Throwable ignored) {}
        return text;
    }

    /**
     * An album's cover changed: swap the images in place on every page (home, library, album, mini bar…) and redo
     * only the page in front (its cover buttons change). Rebuilding every page at once is what froze the home screen.
     */
    void onAlbumArtChanged(String from, String to) {
        Img.replaceArt(root, from, to);
        Page p = currentPage();
        if (p instanceof Pages.LocalListPage) p.rebuild();
    }

    void setSource(String s) {
        prefs(this).edit().putString("source", s).apply();
        Ui.syncAccent(this);
        if (Ui.eStyle) {
            getWindow().getDecorView().setBackgroundColor(Ui.bg());
            if (backdrop != null) backdrop.setBackgroundColor(Ui.bg());
        }
        if (np != null) np.applyStyle();
        if (dock != null) { dock.select(tab, false); dock.invalidate(); }
        if (header != null) header.invalidate();
        if ("local".equals(s) && !NasMusic.available(this)) LocalMusic.requestPermission(this);
        // not read yet (e.g. permission granted after start): read it now and show it as soon as it is in
        else if ("local".equals(s) && !LocalMusic.loaded) LocalMusic.load(this, () -> { if (isLocalSource()) reloadAll(); });
        reloadAll();
    }

    @Override public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        super.onRequestPermissionsResult(code, perms, results);
        if (code == 41) LocalMusic.load(this, this::reloadAll);
        if (code == 42) AudioInfo.init(this, true);
        if (code == 43) {
            OverrideService.diag("local network permission " + (OverrideService.needsLocalNetworkPermission(this) ? "denied" : "granted"));
            OverrideService.probe();
        }
    }

    void openAod() {
        if (aod != null) aod.open();
    }

    @Override public boolean dispatchKeyEvent(android.view.KeyEvent event) {
        int code = event.getKeyCode();
        if (code == android.view.KeyEvent.KEYCODE_VOLUME_UP || code == android.view.KeyEvent.KEYCODE_VOLUME_DOWN
                || code == android.view.KeyEvent.KEYCODE_VOLUME_MUTE) {
            boolean handled = super.dispatchKeyEvent(event);
            if (np != null) {
                np.syncVolumeNow();
                root.post(np::syncVolumeNow);
            }
            return handled;
        }
        if (event.getAction() == android.view.KeyEvent.ACTION_DOWN) {
            if (handleShortcut(event, code)) return true;
        }
        return super.dispatchKeyEvent(event);
    }

    private boolean handleShortcut(android.view.KeyEvent event, int code) {
        boolean ctrl = event.isCtrlPressed() || event.isMetaPressed();
        boolean alt = event.isAltPressed();
        boolean editing = getCurrentFocus() instanceof android.widget.EditText;

        if (code == android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) { Player.toggle(); return true; }
        if (code == android.view.KeyEvent.KEYCODE_MEDIA_PLAY) { if (!Player.playing) Player.toggle(); return true; }
        if (code == android.view.KeyEvent.KEYCODE_MEDIA_PAUSE) { if (Player.playing) Player.toggle(); return true; }
        if (code == android.view.KeyEvent.KEYCODE_MEDIA_NEXT) { Player.next(); return true; }
        if (code == android.view.KeyEvent.KEYCODE_MEDIA_PREVIOUS) { Player.prev(); return true; }

        if (ctrl && code == android.view.KeyEvent.KEYCODE_B && tabletUi()) {
            onSidebar();
            return true;
        }
        if (ctrl && code == android.view.KeyEvent.KEYCODE_F) {
            onSearch();
            return true;
        }
        if (code == android.view.KeyEvent.KEYCODE_F5 || (ctrl && code == android.view.KeyEvent.KEYCODE_R)) {
            refreshCurrentPage();
            return true;
        }
        if (alt && code == android.view.KeyEvent.KEYCODE_DPAD_LEFT) {
            onBackPressed();
            return true;
        }
        if (code == android.view.KeyEvent.KEYCODE_ESCAPE) {
            onBackPressed();
            return true;
        }
        if (handlePlaybackKey(editing, code, ctrl)) return true;
        return false;
    }

    private boolean handlePlaybackKey(boolean editing, int code, boolean ctrl) {
        if (!editing) {
            if (code == android.view.KeyEvent.KEYCODE_SPACE) { Player.toggle(); return true; }
            if (code == android.view.KeyEvent.KEYCODE_P) {
                if (np.isOpen()) np.close(); else np.open();
                return true;
            }
            if (code == android.view.KeyEvent.KEYCODE_L && Player.track != null) {
                np.openPanel(1);
                return true;
            }
            if (code == android.view.KeyEvent.KEYCODE_Q && Player.track != null) {
                np.openPanel(2);
                return true;
            }
            if (code == android.view.KeyEvent.KEYCODE_S) { Player.toggleShuffle(); return true; }
            if (code == android.view.KeyEvent.KEYCODE_R) { Player.cycleRepeat(); return true; }
            if (code == android.view.KeyEvent.KEYCODE_M) {
                android.media.AudioManager am = (android.media.AudioManager) getSystemService(Context.AUDIO_SERVICE);
                if (am != null) am.adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC,
                        android.media.AudioManager.ADJUST_TOGGLE_MUTE, 0);
                return true;
            }
            if (code == android.view.KeyEvent.KEYCODE_SLASH) { onSearch(); return true; }
            if ((ctrl || np.isOpen()) && code == android.view.KeyEvent.KEYCODE_DPAD_LEFT) { Player.prev(); return true; }
            if ((ctrl || np.isOpen()) && code == android.view.KeyEvent.KEYCODE_DPAD_RIGHT) { Player.next(); return true; }
        }
        return false;
    }

    @Override public boolean dispatchGenericMotionEvent(MotionEvent ev) {
        if (Ui.desktopUi && ev != null && ev.getActionButton() == MotionEvent.BUTTON_BACK
                && ev.getActionMasked() == MotionEvent.ACTION_BUTTON_PRESS) {
            onBackPressed();
            return true;
        }
        return super.dispatchGenericMotionEvent(ev);
    }

    @SuppressWarnings("deprecation")
    @Override public void onBackPressed() {
        if (aod != null && aod.isOpen()) { aod.close(); return; }
        if (OutputSheet.dismissAny(root)) return;
        if (GlassMenu.dismissAny(root)) return;
        if (WrappedStory.dismissAny(root)) return;
        if (np.isRadialOverrideOpen()) { np.closeRadialOverride(); return; }
        if (np.getVisibility() == View.VISIBLE && playerP > 0.5f) {
            if (np.isPickingQueue()) np.endQueuePicks(); else np.close();
            return;
        }
        if (searching) { onExitSearch(); return; }
        DetailPanel openDetail = currentPage().detail;
        if (openDetail != null && openDetail.isPicking()) { openDetail.endPicking(); return; }
        if (openDetail != null && openDetail.isSearching()) { openDetail.closeSearch(); return; }
        if (tabs[tab].pop()) return;
        if (tab != 0) { dock.select(0, true); switchTab(0); return; }
        super.onBackPressed();
    }

    // ------------------------------------------------------------------ player chrome
    void onPlayerProgress(float p) {
        if (p <= 0.001f) p = 0f;
        playerP = p;
        // A style: the player is a sheet that slides over the app, so what it covers stays exactly as it is
        boolean sheet = np != null && np.fluid();
        header.setContentAlpha(sheet ? 1f : Ui.clamp(1f - p * 1.6f, 0f, 1f));
        float da = sheet ? 1f : Ui.clamp(1f - p * 1.8f, 0f, 1f);
        dock.setAlpha(da);
        dock.setTranslationY(sheet ? 0f : Ui.dpf(30) * Ui.clamp(p * 1.4f, 0f, 1f));
        dock.invalidate(); // moved: its glass must re-sample at the new offset
        header.invalidate();
        int vis = p >= 0.999f ? View.INVISIBLE : View.VISIBLE;
        if (dock.getVisibility() != vis) dock.setVisibility(vis);
        if (Ui.desktopUi) {
            if (header.getVisibility() != View.GONE) header.setVisibility(View.GONE);
            if (desktopToolbar != null) {
                desktopToolbar.setAlpha(sheet ? 1f : Ui.clamp(1f - p * 1.6f, 0f, 1f));
                if (desktopToolbar.getVisibility() != vis) desktopToolbar.setVisibility(vis);
            }
        } else {
            if (desktopToolbar != null && desktopToolbar.getVisibility() != View.GONE) desktopToolbar.setVisibility(View.GONE);
            if (header.getVisibility() != vis) header.setVisibility(vis);
        }
        // the Android style's light theme keeps the player on a light stage: keep dark status / navigation icons there
        setLightStatus(p < (sheet ? 0.9f : 0.45f) || Ui.eStyle || np != null && np.paleTop());
    }

    private Boolean lightStatus;

    private void setLightStatus(boolean light) {
        boolean want = light && !Ui.dark;
        if (lightStatus != null && want == lightStatus && getWindow().getInsetsController() != null) return;
        lightStatus = want;
        WindowInsetsController c = getWindow().getInsetsController();
        if (c == null) return;
        int mask = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
        c.setSystemBarsAppearance(want ? mask : 0, mask);
    }

    void invalidateChrome() {
        header.invalidate();
        dock.invalidate();
        if (desktopToolbar != null) desktopToolbar.refreshStyle();
    }

    /** Re-applies style (A / G) or accent color across all chrome, sidebar, player, and pages without losing position. */
    void refreshAppearance() {
        AiStyle.maybeIntro(this, root);
        getWindow().getDecorView().setBackgroundColor(Ui.bg());
        backdrop.setBackgroundColor(Ui.bg());
        np.applyStyle();
        dock.select(tab, false);
        dock.requestLayout();
        invalidateChrome();
        if (backdrop != null) backdrop.invalidate();
        if (dock != null) dock.invalidateGlassCaches();
        if (header != null) header.invalidateGlassCaches();
        syncDesktopChrome();
        fitHeader();
        syncHeader();
        if (sidebar != null) {
            boolean wasOpen = sidebar.getVisibility() == View.VISIBLE && sideP > 0.5f;
            root.removeView(sidebar);
            sidebar = null;
            if (wasOpen && tabletUi()) openSidebar(false);
        }
        Page cur = currentPage();
        int keepY = cur == null ? 0 : cur.scroll.getScrollY();
        for (int i = 0; i < tabs.length; i++) {
            NavStack s = tabs[i];
            if (s == null) continue;
            for (Page p : s.stack) {
                p.setGrouped(p.grouped);
                p.applyInsets();
                if (i == tab && p == s.top()) p.rebuild();
                else p.markDirty();
            }
        }
        if (searchPage != null) {
            searchPage.setGrouped(searchPage.grouped);
            searchPage.applyInsets();
            if (searching) searchPage.rebuild();
            else searchPage.markDirty();
        }
        if (cur != null && keepY > 0) cur.scroll.post(() -> cur.scroll.scrollTo(0, keepY));
    }

    @Override public void reloadAll() {
        for (int i = 0; i < tabs.length; i++) {
            NavStack s = tabs[i];
            if (s == null) continue;
            while (s.stack.size() > 1) { Page p = s.stack.remove(s.stack.size() - 1); s.removeView(p); }
            s.top().setTranslationX(0);
            s.top().setAlpha(1f);
            if (i == tab) s.top().rebuild();
            else s.top().markDirty();
        }
        if (searchPage != null && !searching) searchPage.markDirty();
        if (sidebar != null) { sidebar.buildLibrary(); sidebar.refreshPlaylists(); sidebar.refreshProfile(); }
        syncHeader();
    }

    /** Refreshes the content tabs but leaves any stack showing settings where it is (a settings toggle must not throw
     *  the user back to the settings root). */
    void reloadContent() {
        for (int i = 0; i < tabs.length; i++) {
            NavStack s = tabs[i];
            if (s == null) continue;
            boolean inSettings = false;
            for (Page p : s.stack) if (p instanceof Settings.SettingsPage || p instanceof Settings.Sub) { inSettings = true; break; }
            if (inSettings) continue;
            while (s.stack.size() > 1) { Page p = s.stack.remove(s.stack.size() - 1); s.removeView(p); }
            s.top().setTranslationX(0);
            s.top().setAlpha(1f);
            if (i == tab) s.top().rebuild();
            else s.top().markDirty();
        }
        syncHeader();
    }

    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        Img.trimMemory(level);
    }

    // ------------------------------------------------------------------ actions
    void openItem(Widgets.Item item) {
        if (item == null) return;
        if (item.action != null) { item.action.run(); return; }
        if ("lalbum".equals(item.type) || "lartist".equals(item.type)) { push(new Pages.LocalListPage(this, item)); return; }
        if ("ytm_album".equals(item.type) || "ytm_playlist".equals(item.type) || "ytm_artist".equals(item.type)
                || (item.uri != null && item.uri.startsWith("ytm:browse:"))) {
            push(new Pages.YtmDetailPage(this, item));
            return;
        }
        if ("tidal_album".equals(item.type) || "tidal_playlist".equals(item.type) || "tidal_artist".equals(item.type)
                || (item.uri != null && (item.uri.startsWith("tidal:album:") || item.uri.startsWith("tidal:artist:") || item.uri.startsWith("tidal:playlist:")))) {
            push(new Pages.TidalDetailPage(this, item));
            return;
        }
        if ("track".equals(item.type) || "ltrack".equals(item.type) || "ytm_track".equals(item.type) || "tidal_track".equals(item.type)) {
            List<Widgets.Item> one = new ArrayList<>();
            one.add(item);
            playList(one, 0, null);
            return;
        }
        push(new Pages.DetailPage(this, item));
    }

    /** Navigates directly to the currently playing playlist / album / source list (from Expanded Player Queue). */
    void openCurrentPlayingContext() {
        Player.Track t = Player.track;
        if (t == null) return;
        if (np != null && np.isOpen()) np.close();
        String src = Player.playingSourceUri;
        if ((src == null || src.isEmpty()) && Player.contextUri != null && !Player.contextUri.isEmpty()) {
            src = Player.contextUri;
        }
        if (src != null && src.startsWith("upl:")) {
            UnifiedPlaylist.Playlist upl = UnifiedPlaylist.get(this, src.substring(4));
            if (upl != null) { push(new Pages.UnifiedPlaylistDetailPage(this, upl.id)); return; }
        }
        if (openLocalContext(src, t)) return;
        if (openYtmContext(src, t)) return;
        if (openTidalContext(src, t)) return;
        if ("liked".equals(src)) {
            openLibrarySection("liked");
            return;
        }
        if (src != null && src.startsWith("spotify:")) {
            openUri(src, Player.playingSourceTitle != null ? Player.playingSourceTitle : t.album);
            return;
        }
        if (t.albumUri != null && !t.albumUri.isEmpty()) {
            openUri(t.albumUri, t.album);
            return;
        }
        openLibrarySection("playlists");
    }

    private boolean openLocalContext(String src, Player.Track track) {
        if (Player.local()) {
            if (src != null && (src.startsWith("lalbum") || src.startsWith("lartist:"))) {
                openUri(src, Player.playingSourceTitle != null ? Player.playingSourceTitle : track.album);
            } else if (track.albumUri != null && !track.albumUri.isEmpty()) {
                openUri(track.albumUri, track.album);
            } else {
                Widgets.Item all = new Widgets.Item();
                all.title = getString(R.string.all_songs);
                push(new Pages.LocalListPage(this, all));
            }
            return true;
        }
        return false;
    }

    private boolean openYtmContext(String src, Player.Track track) {
        if (Player.ytm()) {
            if (src != null && src.startsWith("ytm:browse:")) {
                openUri(src, Widgets.nonEmpty(Player.playingSourceTitle, track.album));
                return true;
            }
            if (track.albumUri != null && track.albumUri.startsWith("ytm:browse:")) {
                openUri(track.albumUri, Widgets.nonEmpty(track.album, track.name));
                return true;
            }
            if (!isYtmSource()) setSource("ytm");
            if (tab != 0) { dock.select(0, true); switchTab(0); }
            tabs[0].popToRoot();
            return true;
        }
        return false;
    }

    private boolean openTidalContext(String src, Player.Track track) {
        if (Player.tidal()) {
            if (src != null && (src.startsWith("tidal:album:") || src.startsWith("tidal:playlist:") || src.startsWith("tidal:artist:"))) {
                openUri(src, Widgets.nonEmpty(Player.playingSourceTitle, track.album));
                return true;
            }
            if (track.albumUri != null && track.albumUri.startsWith("tidal:album:")) {
                openUri(track.albumUri, Widgets.nonEmpty(track.album, track.name));
                return true;
            }
            if (!isTidalSource()) setSource("tidal");
            if (tab != 0) { dock.select(0, true); switchTab(0); }
            tabs[0].popToRoot();
            return true;
        }
        return false;
    }

    /** Opens spotify:album:… / spotify:artist:… / spotify:playlist:… / ytm:browse:… / lalbum:… */
    void openUri(String uri, String name) {
        if (uri == null) return;
        if (uri.startsWith("lalbum") || uri.startsWith("lartist:")) {
            List<Player.Track> l = LocalMusic.tracksFor(uri);
            if (!l.isEmpty()) openItem(LocalMusic.group(uri, l, uri.startsWith("lalbum")));
            return;
        }
        if (openYtmUri(uri, name)) return;
        if (openTidalUri(uri, name)) return;
        String[] p = uri.split(":");
        if (p.length < 3) return;
        String type = p[1], id = p[2];
        Spotify.get("/" + type + "s/" + id, new Spotify.Cb() {
            @Override public void ok(JSONObject o) { openItem(Widgets.Item.of(o)); }
            @Override public void err(int c, String m) {
                try { openItem(Widgets.Item.of(new JSONObject().put("type", type).put("id", id).put("uri", uri).put("name", name))); } catch (Exception ignored) {}
            }
        });
    }

    private boolean openYtmUri(String uri, String name) {
        if (uri.startsWith("ytm:browse:")) {
            String bid = uri.substring(11);
            Widgets.Item it = new Widgets.Item();
            boolean isAr = bid.startsWith("UC") || bid.startsWith("MPLA");
            it.id = isAr ? YouTubeMusic.normalizeArtistBrowseId(bid) : bid;
            it.uri = "ytm:browse:" + it.id;
            it.title = Widgets.nonEmpty(name, getString(R.string.source_ytm));
            it.type = (bid.startsWith("MPREb_") || bid.startsWith("OLAK")) ? "ytm_album"
                    : (isAr ? "ytm_artist" : "ytm_playlist");
            push(new Pages.YtmDetailPage(this, it));
            return true;
        }
        return false;
    }

    private boolean openTidalUri(String uri, String name) {
        if (uri.startsWith("tidal:")) {
            String[] tp = uri.split(":");
            if (tp.length >= 3) {
                Widgets.Item it = new Widgets.Item();
                it.type = "tidal_" + tp[1];
                it.id = tp[2];
                it.uri = uri;
                it.title = Widgets.nonEmpty(name, "TIDAL");
                push(new Pages.TidalDetailPage(this, it));
            }
            return true;
        }
        return false;
    }

    /** Resolves a YouTube Music artist channel by name and opens YtmDetailPage when a track lacks artistUri. */
    void openYtmArtistByName(String artistName) {
        if (artistName == null || artistName.trim().isEmpty()) return;
        YouTubeMusic.resolveArtistBrowseId(artistName, bid -> {
            if (isFinishing() || isDestroyed()) return;
            if (bid != null && !bid.isEmpty()) {
                openUri("ytm:browse:" + bid, artistName);
            } else {
                onSearch();
                onQuery(artistName, true);
            }
        });
    }

    void playYtmList(List<Widgets.Item> items, int idx, String sourceUri, String sourceTitle) {
        SongList.playYtm(items, idx, sourceUri, sourceTitle);
    }

    void playList(List<Widgets.Item> items, int idx, String ctx) {
        if (!SongList.play(items, idx, ctx)) openItem(items.get(Math.max(0, Math.min(idx, items.size() - 1))));
    }

    void shuffleList(List<Widgets.Item> items) {
        List<Widgets.Item> l = new ArrayList<>(items);
        Collections.shuffle(l, new Random());
        Spotify.send("PUT", "/me/player/shuffle?state=true", null, null);
        Player.shuffle = true;
        playList(l, 0, null);
    }

    /** What the page that opened the menu adds at its end. */
    private List<GlassMenu.Entry> menuTail;

    void trackMenu(Widgets.Item item, View anchor, List<GlassMenu.Entry> tail) {
        menuTail = tail;
        trackMenu(item, anchor);
        menuTail = null;
    }

    private void showTrackMenu(RectF from, List<GlassMenu.Entry> entries) {
        if (menuTail != null) entries.addAll(menuTail);
        GlassMenu.show(this, from, entries);
    }

    void trackMenu(Widgets.Item item, View anchor) {
        if (item == null || anchor == null) return;
        float[] o = Glass.abs(anchor);
        RectF a = new RectF(o[0], o[1], o[0] + anchor.getWidth(), o[1] + anchor.getHeight());
        List<GlassMenu.Entry> entries = new ArrayList<>();
        boolean isYtm = "ytm_track".equals(item.type) || YouTubeMusic.isYtm(item.track);
        boolean isTidal = "tidal_track".equals(item.type) || Tidal.isTidal(item.track);
        boolean isLoc = "ltrack".equals(item.type) || LocalMusic.isLocal(item.track);
        entries.add(new GlassMenu.Entry(getString(R.string.play), Icons.PLAY_SMALL, false, () -> {
            List<Widgets.Item> one = new ArrayList<>();
            one.add(item);
            playList(one, 0, null);
        }));
        if (addYtmTrackEntries(isYtm, item, entries, a)) return;
        if (addTidalTrackEntries(isTidal, item, entries, a)) return;
        if (addLocalTrackEntries(isLoc, item, entries, a)) return;
        UnifiedPlaylist.Entry song = UnifiedPlaylist.Entry.fromItem(item);
        if (song != null) addQueueEntries(song.toTrack(), entries);
        addSpotifyTrackEntries(item, entries);
        entries.add(new GlassMenu.Entry(getString(R.string.open_in_spotify), Icons.LINK, false, () -> Player.openInSpotify(item.uri)));
        addInfoEntry(song == null ? null : song.toTrack(), entries);
        showTrackMenu(a, entries);
    }

    private void addInfoEntry(Player.Track track, List<GlassMenu.Entry> entries) {
        if (track != null) entries.add(new GlassMenu.Entry(getString(R.string.menu_song_info), Icons.INFO, false, () -> TrackActions.showInfo(this, track, null)));
    }

    /** B1C6: every song can go into the playing queue, whichever service it comes from. */
    private void addQueueEntries(Player.Track track, List<GlassMenu.Entry> entries) {
        if (Player.track == null || TrackActions.ownQueue())
            entries.add(new GlassMenu.Entry(getString(R.string.menu_play_next), Icons.PLAY_NEXT, false, () -> TrackActions.enqueue(track, true)));
        if (Player.track != null)
            entries.add(new GlassMenu.Entry(getString(R.string.add_to_queue), Icons.ADD_QUEUE, false, () -> TrackActions.enqueue(track, false)));
    }

    /** B1C7: a whole album or playlist joins the queue. */
    void addQueueAllEntries(List<Widgets.Item> items, String title, List<GlassMenu.Entry> entries) {
        if (currentPage().detail != null) currentPage().detail.addPickEntry(entries);
        if (items.isEmpty() || !TrackActions.canEnqueueAll()) return;
        entries.add(new GlassMenu.Entry(getString(R.string.menu_play_next), Icons.PLAY_NEXT, false, () -> TrackActions.enqueue(songsOf(items), title, true)));
        if (Player.track != null)
            entries.add(new GlassMenu.Entry(getString(R.string.add_to_queue), Icons.ADD_QUEUE, false, () -> TrackActions.enqueue(songsOf(items), title, false)));
    }

    static List<Player.Track> songsOf(List<Widgets.Item> items) {
        List<Player.Track> songs = new ArrayList<>();
        for (Widgets.Item it : items) {
            UnifiedPlaylist.Entry e = it.track != null ? null : UnifiedPlaylist.Entry.fromItem(it);
            if (it.track != null) songs.add(it.track);
            else if (e != null) songs.add(e.toTrack());
        }
        return songs;
    }

    private boolean addYtmTrackEntries(boolean isYtm, Widgets.Item item, List<GlassMenu.Entry> entries, RectF a) {
        if (isYtm) {
            Player.Track tr = item.track;
            if (tr != null) {
                addQueueEntries(tr, entries);
                entries.add(new GlassMenu.Entry(getString(R.string.upl_add_track), Icons.QUEUE, false, () -> addToUnifiedPlaylistDialog(UnifiedPlaylist.Entry.fromTrack(tr))));
                if (tr.albumUri != null && tr.albumUri.startsWith("ytm:browse:")) {
                    entries.add(new GlassMenu.Entry(getString(R.string.go_album), Icons.ALBUM, false, () -> openUri(tr.albumUri, tr.album)));
                }
                if (tr.artistUri != null && tr.artistUri.startsWith("ytm:browse:")) {
                    entries.add(new GlassMenu.Entry(getString(R.string.go_artist), Icons.ARTIST, false, () -> openUri(tr.artistUri, tr.artist)));
                } else if (tr.artist != null && !tr.artist.isEmpty() && !"YouTube Music".equals(tr.artist)) {
                    entries.add(new GlassMenu.Entry(getString(R.string.go_artist), Icons.ARTIST, false, () -> openYtmArtistByName(tr.artist)));
                }
                String vid = YouTubeMusic.videoIdOf(tr.uri);
                if (!vid.isEmpty()) {
                    entries.add(new GlassMenu.Entry(getString(R.string.open_in_ytm), Icons.LINK, false, () -> {
                        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://music.youtube.com/watch?v=" + vid))); } catch (Exception ignored) {}
                    }));
                }
            }
            addInfoEntry(item.track, entries);
            showTrackMenu(a, entries);
            return true;
        }
        return false;
    }

    private boolean addTidalTrackEntries(boolean isTidal, Widgets.Item item, List<GlassMenu.Entry> entries, RectF a) {
        if (isTidal) {
            Player.Track tr = item.track;
            if (tr != null) {
                addQueueEntries(tr, entries);
                entries.add(new GlassMenu.Entry(getString(R.string.upl_add_track), Icons.QUEUE, false, () -> addToUnifiedPlaylistDialog(UnifiedPlaylist.Entry.fromTrack(tr))));
                if (tr.albumUri != null && tr.albumUri.startsWith("tidal:album:")) {
                    entries.add(new GlassMenu.Entry(getString(R.string.go_album), Icons.ALBUM, false, () -> openUri(tr.albumUri, tr.album)));
                }
                if (tr.artistUri != null && tr.artistUri.startsWith("tidal:artist:")) {
                    entries.add(new GlassMenu.Entry(getString(R.string.go_artist), Icons.ARTIST, false, () -> openUri(tr.artistUri, tr.artist)));
                }
                String tid = Tidal.trackIdOf(tr.uri);
                if (!tid.isEmpty()) {
                    entries.add(new GlassMenu.Entry(getString(R.string.open_in_tidal), Icons.LINK, false, () -> {
                        try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse("https://tidal.com/browse/track/" + tid))); } catch (Exception ignored) {}
                    }));
                }
            }
            addInfoEntry(item.track, entries);
            showTrackMenu(a, entries);
            return true;
        }
        return false;
    }

    private boolean addLocalTrackEntries(boolean isLoc, Widgets.Item item, List<GlassMenu.Entry> entries, RectF a) {
        if (isLoc) {
            Player.Track tr = item.track;
            if (tr != null) {
                addQueueEntries(tr, entries);
                entries.add(new GlassMenu.Entry(getString(R.string.similar_play), Icons.RADIO, false, () -> SimilarSongs.play(tr)));
                entries.add(new GlassMenu.Entry(getString(R.string.upl_add_track), Icons.QUEUE, false, () -> addToUnifiedPlaylistDialog(UnifiedPlaylist.Entry.fromTrack(tr))));
            }
            if (tr != null && tr.albumUri != null && !tr.albumUri.isEmpty()) {
                entries.add(new GlassMenu.Entry(getString(R.string.go_album), Icons.ALBUM, false, () -> openUri(tr.albumUri, tr.album)));
            }
            if (tr != null && tr.artistUri != null && !tr.artistUri.isEmpty()) {
                entries.add(new GlassMenu.Entry(getString(R.string.go_artist), Icons.ARTIST, false, () -> openUri(tr.artistUri, tr.artist)));
            }
            addInfoEntry(item.track, entries);
            showTrackMenu(a, entries);
            return true;
        }
        return false;
    }

    private void addSpotifyTrackEntries(Widgets.Item item, List<GlassMenu.Entry> entries) {
        if (item.uri != null && item.uri.startsWith("spotify:track:")) {
            entries.add(new GlassMenu.Entry(getString(R.string.pl_add_track), Icons.QUEUE, false, () -> addToPlaylistDialog(item.uri)));
            entries.add(new GlassMenu.Entry(getString(R.string.upl_add_track), Icons.LIST, false, () -> addToUnifiedPlaylistDialog(UnifiedPlaylist.Entry.fromItem(item))));
        }
        JSONObject al = item.raw == null ? null : item.raw.optJSONObject("album");
        if (al != null && al.optString("uri", null) != null)
            entries.add(new GlassMenu.Entry(getString(R.string.go_album), Icons.ALBUM, false, () -> openUri(al.optString("uri"), al.optString("name"))));
        org.json.JSONArray ar = item.raw == null ? null : item.raw.optJSONArray("artists");
        if (ar != null && ar.length() > 0)
            entries.add(new GlassMenu.Entry(getString(R.string.go_artist), Icons.ARTIST, false, () -> openUri(ar.optJSONObject(0).optString("uri"), ar.optJSONObject(0).optString("name"))));
    }

    /** Builds the clickable cover-image picker row shared by createPlaylistDialog & editPlaylistDialog. */
    private android.widget.LinearLayout playlistCoverRow(String existingUrl, Uri[] pickedOut) {
        android.widget.LinearLayout row = new android.widget.LinearLayout(this);
        row.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setPadding(0, Ui.dp(4), 0, Ui.dp(12));

        android.widget.FrameLayout thumbBox = new android.widget.FrameLayout(this);
        thumbBox.setBackground(Ui.round(Ui.chip(), 14));
        thumbBox.setClipToOutline(true);
        Img.ArtView artPrev = new Img.ArtView(this, 14);
        artPrev.placeholderIcon = Icons.ALBUM;
        if (existingUrl != null && !existingUrl.isEmpty()) artPrev.setUrl(existingUrl);
        android.widget.ImageView localPrev = new android.widget.ImageView(this);
        localPrev.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
        localPrev.setVisibility(View.GONE);
        thumbBox.addView(artPrev, new FrameLayout.LayoutParams(Ui.dp(68), Ui.dp(68)));
        thumbBox.addView(localPrev, new FrameLayout.LayoutParams(Ui.dp(68), Ui.dp(68)));
        row.addView(thumbBox, new android.widget.LinearLayout.LayoutParams(Ui.dp(68), Ui.dp(68)));

        android.widget.LinearLayout col = new android.widget.LinearLayout(this);
        col.setOrientation(android.widget.LinearLayout.VERTICAL);
        col.setPadding(Ui.dp(14), 0, 0, 0);
        android.widget.TextView btn = coverButton(existingUrl != null && !existingUrl.isEmpty());
        col.addView(btn, new android.widget.LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        android.widget.TextView sub = addCoverHint(col);
        row.addView(col, new android.widget.LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        View.OnClickListener pickClick = v -> pickPlaylistCover(uri -> {
            pickedOut[0] = uri;
            localPrev.setImageURI(uri);
            localPrev.setVisibility(View.VISIBLE);
            sub.setText(getString(R.string.pl_cover_selected));
            btn.setText(getString(R.string.pl_cover_change));
        });
        thumbBox.setOnClickListener(pickClick);
        btn.setOnClickListener(pickClick);
        return row;
    }

    private android.widget.TextView addCoverHint(android.widget.LinearLayout col) {
        android.widget.TextView sub = Ui.text(this, getString(R.string.pl_cover_hint), 12, Ui.regular, Ui.text2());
        sub.setSingleLine(false);
        android.widget.LinearLayout.LayoutParams sl = new android.widget.LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sl.topMargin = Ui.dp(5);
        col.addView(sub, sl);
        return sub;
    }

    private android.widget.TextView coverButton(boolean hasCover) {
        android.widget.TextView btn = Ui.text(this, getString(hasCover ? R.string.pl_cover_change : R.string.pl_cover_pick), 14, Ui.semibold, Ui.ACCENT);
        btn.setPadding(Ui.dp(14), Ui.dp(8), Ui.dp(14), Ui.dp(8));
        btn.setBackground(Ui.round(Ui.alpha(Ui.ACCENT, 0.12f), 100));
        return btn;
    }

    /** Creates a new Spotify playlist (with optional custom cover image upload), then calls {@code onCreated}. */
    void createPlaylistDialog(Runnable onCreated) {
        if (!Spotify.loggedIn()) { Player.toast(R.string.login_needed); return; }
        final Uri[] pickedCover = {null};
        android.widget.LinearLayout form = new android.widget.LinearLayout(this);
        form.setOrientation(android.widget.LinearLayout.VERTICAL);
        form.setPadding(Ui.dp(22), Ui.dp(12), Ui.dp(22), Ui.dp(4));
        form.addView(playlistCoverRow(null, pickedCover), Widgets.MW);
        android.widget.EditText nameIn = new android.widget.EditText(this);
        nameIn.setHint(R.string.pl_name_hint);
        nameIn.setSingleLine(true);
        form.addView(nameIn, Widgets.MW);
        android.widget.EditText descIn = new android.widget.EditText(this);
        descIn.setHint(R.string.pl_desc_hint);
        form.addView(descIn, Widgets.MW);
        android.widget.CheckBox pub = new android.widget.CheckBox(this);
        pub.setText(R.string.pl_public);
        pub.setChecked(false);
        form.addView(pub, Widgets.MW);
        showCreateDialog(form, nameIn, descIn, pub, pickedCover, onCreated);
    }

    private void showCreateDialog(android.widget.LinearLayout form, android.widget.EditText nameIn, android.widget.EditText descIn,
            android.widget.CheckBox pub, Uri[] pickedCover, Runnable onCreated) {
        new android.app.AlertDialog.Builder(this)
                .setTitle(R.string.pl_create)
                .setView(form)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.create, (d, w) -> {
                    String name = nameIn.getText().toString().trim();
                    if (name.isEmpty()) return;
                    String desc = descIn.getText().toString().trim();
                    sendCreatePlaylist(name, desc, pub, pickedCover, onCreated);
                }).show();
    }

    private void sendCreatePlaylist(String name, String desc, android.widget.CheckBox pub, Uri[] pickedCover, Runnable onCreated) {
        Spotify.createPlaylist(name, desc, pub.isChecked(), new Spotify.Cb() {
            @Override public void ok(JSONObject json) {
                String newId = json == null ? "" : json.optString("id", "");
                if (pickedCover[0] != null && !newId.isEmpty()) {
                    Spotify.uploadPlaylistImage(MainActivity.this, newId, pickedCover[0], new Spotify.Cb() {
                        @Override public void ok(JSONObject r) {
                            Player.toast(R.string.pl_created);
                            if (onCreated != null) onCreated.run();
                        }
                        @Override public void err(int c, String m) {
                            Player.toast(c == 401 || c == 403 ? R.string.pl_cover_relogin : R.string.pl_cover_failed);
                            if (onCreated != null) onCreated.run();
                        }
                    });
                } else {
                    Player.toast(R.string.pl_created);
                    if (onCreated != null) onCreated.run();
                }
            }
            @Override public void err(int c, String m) {
                Player.toast(c == 403 ? R.string.pl_relogin_scope : R.string.action_failed);
            }
        });
    }

    /** Edits an existing Spotify playlist's name, description, and optional custom cover image. */
    void editPlaylistDialog(String playlistId, String curName, String curDesc, String curImage, java.util.function.BiConsumer<String, String> onUpdated) {
        if (!Spotify.loggedIn()) { Player.toast(R.string.login_needed); return; }
        final Uri[] pickedCover = {null};
        android.widget.LinearLayout form = new android.widget.LinearLayout(this);
        form.setOrientation(android.widget.LinearLayout.VERTICAL);
        form.setPadding(Ui.dp(22), Ui.dp(12), Ui.dp(22), Ui.dp(4));
        form.addView(playlistCoverRow(curImage, pickedCover), Widgets.MW);
        android.widget.EditText nameIn = new android.widget.EditText(this);
        nameIn.setHint(R.string.pl_name_hint);
        nameIn.setSingleLine(true);
        if (curName != null) nameIn.setText(curName);
        form.addView(nameIn, Widgets.MW);
        android.widget.EditText descIn = new android.widget.EditText(this);
        descIn.setHint(R.string.pl_desc_hint);
        if (curDesc != null) descIn.setText(curDesc);
        form.addView(descIn, Widgets.MW);
        showEditDialog(form, nameIn, descIn, playlistId, pickedCover, onUpdated);
    }

    private void showEditDialog(android.widget.LinearLayout form, android.widget.EditText nameIn, android.widget.EditText descIn,
            String playlistId, Uri[] pickedCover, java.util.function.BiConsumer<String, String> onUpdated) {
        new android.app.AlertDialog.Builder(this)
                .setTitle(R.string.pl_edit)
                .setView(form)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.save, (d, w) -> {
                    String name = nameIn.getText().toString().trim();
                    if (name.isEmpty()) return;
                    String desc = descIn.getText().toString().trim();
                    sendEditPlaylist(playlistId, name, desc, pickedCover, onUpdated);
                }).show();
    }

    private void sendEditPlaylist(String playlistId, String name, String desc, Uri[] pickedCover,
            java.util.function.BiConsumer<String, String> onUpdated) {
        Spotify.editPlaylist(playlistId, name, desc, new Spotify.Cb() {
            @Override public void ok(JSONObject json) {
                if (pickedCover[0] != null) {
                    Spotify.uploadPlaylistImage(MainActivity.this, playlistId, pickedCover[0], new Spotify.Cb() {
                        @Override public void ok(JSONObject r) {
                            Player.toast(R.string.pl_updated);
                            if (onUpdated != null) onUpdated.accept(name, desc);
                        }
                        @Override public void err(int c, String m) {
                            Player.toast(c == 401 || c == 403 ? R.string.pl_cover_relogin : R.string.pl_cover_failed);
                            if (onUpdated != null) onUpdated.accept(name, desc);
                        }
                    });
                } else {
                    Player.toast(R.string.pl_updated);
                    if (onUpdated != null) onUpdated.accept(name, desc);
                }
            }
            @Override public void err(int c, String m) {
                Player.toast(c == 403 ? R.string.pl_relogin_scope : R.string.action_failed);
            }
        });
    }

    /** Shows the user's Spotify playlists to add {@code trackUri} (with a shortcut to create a new playlist). */
    void addToPlaylistDialog(String trackUri) {
        if (!Spotify.loggedIn() || trackUri == null || trackUri.isEmpty()) { Player.toast(R.string.login_needed); return; }
        Spotify.IO.execute(() -> {
            JSONObject res = null;
            try { res = Spotify.callCached("/me/playlists?limit=50"); } catch (Exception ignored) {}
            final JSONObject o = res;
            Spotify.MAIN.post(() -> {
                showPlaylistPicker(o, trackUri);
            });
        });
    }

    private void showPlaylistPicker(JSONObject o, String trackUri) {
        if (o == null) { Player.toast(R.string.load_failed); return; }
        org.json.JSONArray array = o.optJSONArray("items");
        List<String> names = new ArrayList<>();
        List<String> ids = new ArrayList<>();
        names.add("+ " + getString(R.string.pl_create));
        ids.add(null);
        String myUid = Spotify.userId();
        if (array != null) {
            for (int i = 0; i < array.length(); i++) {
                JSONObject pl = array.optJSONObject(i);
                if (pl == null) continue;
                JSONObject owner = pl.optJSONObject("owner");
                String oid = owner == null ? "" : owner.optString("id", "");
                boolean collab = pl.optBoolean("collaborative", false);
                if (!myUid.isEmpty() && !oid.isEmpty() && !oid.equals(myUid) && !collab) continue;
                names.add(pl.optString("name"));
                ids.add(pl.optString("id"));
            }
        }
        new android.app.AlertDialog.Builder(MainActivity.this)
                .setTitle(R.string.pl_add_track)
                .setItems(names.toArray(new String[0]), (d, which) -> {
                    String peerId = ids.get(which);
                    if (peerId == null) {
                        createPlaylistDialog(() -> addToPlaylistDialog(trackUri));
                        return;
                    }
                    List<String> uris = new ArrayList<>();
                    uris.add(trackUri);
                    Spotify.addTracksToPlaylist(peerId, uris, new Spotify.Cb() {
                        @Override public void ok(JSONObject r) { Player.toast(R.string.pl_added); }
                        @Override public void err(int c, String m) {
                            Player.toast(c == 401 || c == 403 ? R.string.pl_relogin_scope : R.string.action_failed);
                        }
                    });
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }

    /** Creates a cross-platform Unified Playlist (Spotify + YouTube Music + Local). */
    void createUnifiedPlaylistDialog(java.util.function.Consumer<UnifiedPlaylist.Playlist> onCreated) {
        android.widget.LinearLayout form = new android.widget.LinearLayout(this);
        form.setOrientation(android.widget.LinearLayout.VERTICAL);
        form.setPadding(Ui.dp(22), Ui.dp(12), Ui.dp(22), Ui.dp(4));
        android.widget.EditText nameIn = new android.widget.EditText(this);
        nameIn.setHint(R.string.pl_name_hint);
        nameIn.setSingleLine(true);
        form.addView(nameIn, Widgets.MW);
        android.widget.EditText descIn = new android.widget.EditText(this);
        descIn.setHint(R.string.pl_desc_hint);
        form.addView(descIn, Widgets.MW);
        new android.app.AlertDialog.Builder(this)
                .setTitle(R.string.upl_create)
                .setView(form)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.create, (d, w) -> {
                    String name = nameIn.getText().toString().trim();
                    if (name.isEmpty()) return;
                    UnifiedPlaylist.Playlist pl = UnifiedPlaylist.create(this, name, descIn.getText().toString().trim());
                    if (pl != null) {
                        Player.toast(R.string.pl_created);
                        if (onCreated != null) onCreated.accept(pl);
                    }
                }).show();
    }

    void editUnifiedPlaylistDialog(UnifiedPlaylist.Playlist playlist, Runnable onUpdated) {
        if (playlist == null) return;
        android.widget.LinearLayout form = new android.widget.LinearLayout(this);
        form.setOrientation(android.widget.LinearLayout.VERTICAL);
        form.setPadding(Ui.dp(22), Ui.dp(12), Ui.dp(22), Ui.dp(4));
        android.widget.EditText nameIn = new android.widget.EditText(this);
        nameIn.setHint(R.string.pl_name_hint);
        nameIn.setSingleLine(true);
        nameIn.setText(playlist.name);
        form.addView(nameIn, Widgets.MW);
        android.widget.EditText descIn = new android.widget.EditText(this);
        descIn.setHint(R.string.pl_desc_hint);
        descIn.setText(playlist.desc);
        form.addView(descIn, Widgets.MW);
        new android.app.AlertDialog.Builder(this)
                .setTitle(R.string.pl_edit)
                .setView(form)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.save, (d, w) -> {
                    String name = nameIn.getText().toString().trim();
                    if (name.isEmpty()) return;
                    if (UnifiedPlaylist.rename(this, playlist.id, name, descIn.getText().toString().trim())) {
                        Player.toast(R.string.pl_updated);
                        if (onUpdated != null) onUpdated.run();
                    }
                }).show();
    }

    /** Lets the user add any Spotify, YouTube Music, or Local track to a cross-platform Unified Playlist. */
    void addToUnifiedPlaylistDialog(UnifiedPlaylist.Entry entry) {
        if (entry == null || entry.uri == null || entry.uri.isEmpty()) { Player.toast(R.string.action_failed); return; }
        addToUnifiedPlaylistDialog(Collections.singletonList(entry));
    }

    void addToUnifiedPlaylistDialog(List<UnifiedPlaylist.Entry> entries) {
        List<UnifiedPlaylist.Playlist> pls = UnifiedPlaylist.list(this);
        List<String> names = new ArrayList<>();
        names.add("+ " + getString(R.string.upl_create));
        for (UnifiedPlaylist.Playlist p : pls) {
            names.add(p.name + "  (" + p.tracks.size() + ")");
        }
        new android.app.AlertDialog.Builder(this)
                .setTitle(R.string.upl_add_track)
                .setItems(names.toArray(new String[0]), (d, which) -> {
                    if (which == 0) {
                        createUnifiedPlaylistDialog(created -> {
                            if (created != null && UnifiedPlaylist.addEntries(this, created.id, entries)) {
                                Player.toast(R.string.upl_added);
                            }
                        });
                        return;
                    }
                    UnifiedPlaylist.Playlist target = pls.get(which - 1);
                    if (UnifiedPlaylist.addEntries(this, target.id, entries)) {
                        Player.toast(R.string.upl_added);
                    }
                })
                .setNegativeButton(R.string.cancel, null)
                .show();
    }
}
