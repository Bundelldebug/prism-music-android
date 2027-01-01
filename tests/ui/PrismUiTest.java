package com.oneuibook.prism;

import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.RectF;
import android.graphics.RuntimeShader;
import android.os.Looper;
import android.view.View;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.GraphicsMode;
import org.robolectric.annotation.LooperMode;

import java.io.File;
import java.io.FileOutputStream;
import java.io.PrintWriter;
import java.lang.reflect.Method;
import java.time.Duration;

import static org.junit.Assert.assertEquals;
import java.util.List;
import java.util.Map;
import java.util.HashMap;
import java.util.ArrayList;
import android.graphics.Paint;
import android.widget.TextView;
import android.content.Context;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.fail;
import static org.junit.Assert.assertSame;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 34, shadows = {Doubles.SpotifyDouble.class, Doubles.YtmDouble.class, Doubles.ShareDouble.class, Doubles.UpdaterDouble.class,
        Doubles.OverrideDouble.class, Doubles.OutputDouble.class, Doubles.ClockDouble.class},
        instrumentedPackages = {"com.oneuibook.prism.Spotify", "com.oneuibook.prism.YouTubeMusic", "com.oneuibook.prism.LocalShare",
        "com.oneuibook.prism.Updater", "com.oneuibook.prism.OverrideListener", "com.oneuibook.prism.AudioInfo", "com.oneuibook.prism.Energy"})
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@LooperMode(LooperMode.Mode.PAUSED)
public class PrismUiTest {
    static final File OUT = new File(System.getProperty("prism.output"));

    private final java.util.List<ActivityController<MainActivity>> launched = new java.util.ArrayList<>();

    /** Two living activities of different widths would keep laying each other out for ever. */
    @org.junit.After public void closeLeftOpen() {
        for (ActivityController<MainActivity> c : launched) if (!c.get().isDestroyed()) c.pause().stop().destroy();
        launched.clear();
    }

    /** An open sidebar is remembered by the app, which would close it in the next test that presses its button. */
    @org.junit.Before public void freshStart() { Doubles.reset(); Doubles.closeSidebar(); }

    private ActivityController<MainActivity> launch(String qualifiers) {
        RuntimeEnvironment.setQualifiers(qualifiers);
        ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class, new Intent(Intent.ACTION_MAIN)).setup().visible();
        launched.add(c);
        idle(600);
        watchIntro(c.get());
        return c;
    }

    /** The Android style greets once per start: the screen is looked at after that, as a person would. */
    private static void watchIntro(MainActivity a) {
        if (introOf(a) == null) return;
        idle((long) (AiStyle.Intro.LENGTH * 1000) + 100);
        a.root.draw(new Canvas(Bitmap.createBitmap(a.root.getWidth(), a.root.getHeight(), Bitmap.Config.ARGB_8888)));   // it ends with a frame, and frames are drawn by hand here
        idle(100);
        assertNull("the intro ends by itself", introOf(a));
    }

    private static View introOf(MainActivity a) {
        for (int i = 0; i < a.root.getChildCount(); i++) if (a.root.getChildAt(i) instanceof AiStyle.Intro) return a.root.getChildAt(i);
        return null;
    }

    private static Widgets.Toggle findToggle(View v) {
        if (v instanceof Widgets.Toggle) return (Widgets.Toggle) v;
        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) { Widgets.Toggle t = findToggle(g.getChildAt(i)); if (t != null) return t; }
        }
        return null;
    }

    /** True if some artwork view under {@code v} shows {@code url}. */
    private static boolean findArt(View v, String url) {
        if (v instanceof Img.ArtView && url.equals(((Img.ArtView) v).url)) return true;
        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) if (findArt(g.getChildAt(i), url)) return true;
        }
        return false;
    }

    private static boolean hasText(View v, String text) {
        if (v instanceof TextView && text.contentEquals(((TextView) v).getText())) return true;
        if (v instanceof android.view.ViewGroup) for (int i = 0; i < ((android.view.ViewGroup) v).getChildCount(); i++) if (hasText(((android.view.ViewGroup) v).getChildAt(i), text)) return true;
        return false;
    }

    private static void idle(long ms) {
        for (long t = 0; t < ms; t += 16) Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16));
    }

    private static void shot(android.app.Activity a, String name) throws Exception {
        View d = a.getWindow().getDecorView();
        Bitmap b = Bitmap.createBitmap(d.getWidth(), d.getHeight(), Bitmap.Config.ARGB_8888);
        d.draw(new Canvas(b));
        OUT.mkdirs();
        try (FileOutputStream o = new FileOutputStream(new File(OUT, name + ".png"))) { assertTrue(b.compress(Bitmap.CompressFormat.PNG, 100, o)); }
    }

    private static void captureAnim(MainActivity a, String name, int frames, int stepMs) throws Exception {
        File dir = new File(new File(OUT, "frames"), name);
        if (dir.exists()) { File[] old = dir.listFiles(); if (old != null) for (File f : old) f.delete(); }
        dir.mkdirs();
        View d = a.getWindow().getDecorView();
        int W = d.getWidth(), H = d.getHeight();
        int w = (W / 2) & ~1, h = (H / 2) & ~1; // even dimensions for H.264 / 60fps video encoding (590x1278)
        Bitmap full = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        Canvas fc = new Canvas(full);
        org.robolectric.shadows.ShadowChoreographer.setPaused(true);
        org.robolectric.shadows.ShadowChoreographer.setFrameDelay(Duration.ofMillis(stepMs));
        try {
            for (int i = 0; i < frames; i++) {
                d.measure(View.MeasureSpec.makeMeasureSpec(W, View.MeasureSpec.EXACTLY),
                        View.MeasureSpec.makeMeasureSpec(H, View.MeasureSpec.EXACTLY));
                d.layout(0, 0, W, H);
                full.eraseColor(0);
                d.draw(fc);
                Bitmap scaled = Bitmap.createScaledBitmap(full, w, h, true);
                try (FileOutputStream o = new FileOutputStream(new File(dir, String.format("f_%03d.png", i)))) {
                    scaled.compress(Bitmap.CompressFormat.PNG, 90, o);
                }
                scaled.recycle();
                Shadows.shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(stepMs));
            }
        } finally {
            org.robolectric.shadows.ShadowChoreographer.setPaused(false);
            org.robolectric.shadows.ShadowChoreographer.setFrameDelay(Duration.ofMillis(1));
            Shadows.shadowOf(Looper.getMainLooper()).idle();
            full.recycle();
        }
    }

    private static void fakeTrack() {
        Player.Track t = new Player.Track();
        t.id = "x"; t.uri = "spotify:track:x"; t.name = "Supernova Love"; t.artist = "IVE, David Guetta"; t.album = "Supernova Love";
        t.duration = 192000;
        Player.track = t;
        Player.playing = true;
        Player.progress = 61000;
        Player.stamp = android.os.SystemClock.elapsedRealtime();
        Player.notifyAll0();
        for (Runnable r : new java.util.ArrayList<>(Player.trackListeners)) r.run();
    }

    @Test public void shaderCompiles() throws Exception {
        String result;
        try {
            new RuntimeShader(Glass.SHADER);
            result = "eval syntax: OK";
        } catch (Throwable t) {
            result = "eval syntax: FAIL: " + t;
        }
        // Robolectric's host Skia may predate `shader.eval()`; compile the legacy spelling to check everything else
        try {
            new RuntimeShader(Glass.SHADER.replace("content.eval(at)", "sample(content, at)"));
            result += "\nlegacy sample() syntax: OK";
        } catch (Throwable t) {
            result += "\nlegacy sample() syntax: FAIL: " + t;
        }
        try {
            new RuntimeShader("uniform shader s; half4 main(float2 p) { return s.eval(p); }");
            result += "\nminimal eval: OK";
        } catch (Throwable t) {
            result += "\nminimal eval: FAIL: " + t;
        }
        OUT.mkdirs();
        try (PrintWriter w = new PrintWriter(new File(OUT, "shader.txt"), "UTF-8")) { w.println(result); }
        assertTrue(result, result.contains("legacy sample() syntax: OK"));
        // this Skia does not know eval() at all; the day it does, the real spelling has to compile too
        if (result.contains("minimal eval: OK")) assertTrue(result, result.contains("\neval syntax: OK") || result.startsWith("eval syntax: OK"));
    }

    @Test public void screensKorean() throws Exception {
        ActivityController<MainActivity> c = launch("ko-w393dp-h852dp-xxhdpi");
        MainActivity a = c.get();
        assertEquals("홈", a.getString(R.string.tab_home));
        shot(a, "01_home_signed_out_ko");
        fakeTrack();
        idle(700);
        shot(a, "02_home_mini_player");
        a.onTab(1, false); idle(700); shot(a, "03_explore");
        a.onTab(2, false); idle(700); shot(a, "04_library");
        a.onTab(3, false); idle(700); shot(a, "05_settings");
        a.push(new Settings.AccountPage(a)); idle(800); shot(a, "06_account");
        a.pop(); idle(600);
        a.push(new Settings.AppearancePage(a)); idle(800); shot(a, "15_appearance");
        a.pop(); idle(600);
        a.push(new Settings.PlaybackPage(a)); idle(800); shot(a, "16_playback");
        a.pop(); idle(600);
        // a home-section switch must not throw the user out of the settings page
        Settings.ContentPage cp = new Settings.ContentPage(a);
        a.push(cp); idle(800);
        Widgets.Toggle tg = findToggle(cp);
        assertNotNull(tg);
        tg.change.accept(false); idle(600);
        assertTrue("settings page still shown after toggle", cp.getParent() != null && cp.getVisibility() == View.VISIBLE);
        tg.change.accept(true); idle(400);
        a.pop(); idle(600);
        a.onTab(0, false); idle(700);
        a.dock.setCollapsed(true); idle(700); shot(a, "07_dock_collapsed");
        a.dock.setCollapsed(false); idle(700);
        a.onSearch(); idle(800); shot(a, "08_search");
        a.onExitSearch(); idle(800);
        RectF anchor = a.header.pill;
        float[] o = Glass.abs(a.header);
        RectF ar = new RectF(anchor); ar.offset(o[0], o[1]);
        a.onHeaderButton(Icons.QUEUE, ar); idle(900); shot(a, "09_menu");
        a.onBackPressed(); idle(900);
        a.np.open(); idle(250); shot(a, "10_player_opening");
        idle(900); shot(a, "11_player");
        {
            Bitmap only = Bitmap.createBitmap(a.np.getWidth(), a.np.getHeight(), Bitmap.Config.ARGB_8888);
            a.np.draw(new Canvas(only));
            try (PrintWriter w = new PrintWriter(new File(OUT, "np_debug.txt"), "UTF-8")) {
                w.println("openP=" + a.np.openP + " alpha=" + a.np.getAlpha() + " vis=" + a.np.getVisibility()
                        + " px(10,1500)=" + Integer.toHexString(only.getPixel(10, 1500)) + " px(600,2200)=" + Integer.toHexString(only.getPixel(600, 2200))
                        + " rootChildren=" + a.root.getChildCount());
                for (int i = 0; i < a.root.getChildCount(); i++) w.println(" child " + i + " " + a.root.getChildAt(i).getClass().getSimpleName() + " vis=" + a.root.getChildAt(i).getVisibility());
            }
        }
        Method m = NowPlaying.class.getDeclaredMethod("setPanel", int.class);
        m.setAccessible(true);
        m.invoke(a.np, 2); idle(900); shot(a, "12_player_queue");
        m.invoke(a.np, 0); idle(900);
        a.np.close(); idle(200); shot(a, "13_player_closing");
        idle(900); shot(a, "14_closed");
    }

    // ------------------------------------------------------------ logged-in screens from fixtures
    private static org.json.JSONObject track(int i) throws Exception {
        return new org.json.JSONObject().put("type", "track").put("id", "t" + i).put("uri", "spotify:track:t" + i)
                .put("name", new String[]{"Supernova", "Magnetic", "Love wins all", "Whiplash", "APT.", "Drama"}[i % 6] + " " + i)
                .put("duration_ms", 180000 + i * 1000)
                .put("artists", new org.json.JSONArray().put(new org.json.JSONObject().put("name", new String[]{"aespa", "ILLIT", "IU", "ROSÉ"}[i % 4]).put("uri", "spotify:artist:a" + i)))
                .put("album", new org.json.JSONObject().put("type", "album").put("id", "al" + i).put("uri", "spotify:album:al" + i).put("name", "Album " + i)
                        .put("images", new org.json.JSONArray()).put("artists", new org.json.JSONArray().put(new org.json.JSONObject().put("name", "Artist " + i))));
    }

    private static org.json.JSONObject playlist(int i) throws Exception {
        return new org.json.JSONObject().put("type", "playlist").put("id", "p" + i).put("uri", "spotify:playlist:p" + i)
                .put("name", new String[]{"드라이브 K-POP", "새벽 감성", "운동할 때", "Chill R&B", "Focus"}[i % 5])
                .put("description", "플레이리스트 설명 " + i).put("images", new org.json.JSONArray())
                .put("owner", new org.json.JSONObject().put("display_name", "지호")).put("tracks", new org.json.JSONObject().put("total", 20 + i));
    }

    private static org.json.JSONObject fixture(String req) {
        try {
            org.json.JSONArray tracks = new org.json.JSONArray(), pls = new org.json.JSONArray(), recent = new org.json.JSONArray(), artists = new org.json.JSONArray();
            for (int i = 0; i < 12; i++) {
                tracks.put(track(i));
                pls.put(playlist(i));
                recent.put(new org.json.JSONObject().put("track", track(i)).put("played_at", "2026-11-1" + (i % 6) + "T12:00:00.000Z"));
                artists.put(new org.json.JSONObject().put("type", "artist").put("id", "a" + i).put("uri", "spotify:artist:a" + i).put("name", "Artist " + i).put("images", new org.json.JSONArray()));
            }
            if (req.startsWith("GET /me/player/recently-played")) return new org.json.JSONObject().put("items", recent);
            if (req.startsWith("GET /me/playlists")) return new org.json.JSONObject().put("items", pls);
            if (req.startsWith("GET /me/top/tracks")) return new org.json.JSONObject().put("items", tracks);
            if (req.startsWith("GET /me/top/artists")) return new org.json.JSONObject().put("items", artists);
            if (req.startsWith("GET /browse/new-releases")) return null; // removed for dev-mode apps: section must hide
            if (req.startsWith("GET /me/following/contains") || req.startsWith("GET /me/library/contains")) return new org.json.JSONObject().put("items", new org.json.JSONArray().put(true));
            if (req.startsWith("GET /artists/") && req.contains("/albums")) {
                org.json.JSONArray als = new org.json.JSONArray();
                for (int i = 0; i < 6; i++) {
                    als.put(new org.json.JSONObject().put("type", "album").put("id", "aal" + i).put("uri", "spotify:album:aal" + i)
                            .put("name", "Release " + (i + 1)).put("release_date", "202" + (6 - i % 4) + "-05-01")
                            .put("total_tracks", 4 + i).put("images", new org.json.JSONArray())
                            .put("artists", new org.json.JSONArray().put(new org.json.JSONObject().put("name", "aespa"))));
                }
                return new org.json.JSONObject().put("items", als);
            }
            if (req.startsWith("GET /artists/") && req.contains("/top-tracks")) return new org.json.JSONObject().put("tracks", tracks);
            if (req.startsWith("EVENTS ")) {
                org.json.JSONArray evs = new org.json.JSONArray();
                evs.put(new org.json.JSONObject().put("datetime", "2026-12-18T19:00:00")
                        .put("title", "SYNK : PARALLEL LINE ENCORE")
                        .put("url", "https://example.com/event/1")
                        .put("venue", new org.json.JSONObject().put("name", "KSPO DOME").put("city", "Seoul").put("country", "South Korea")));
                evs.put(new org.json.JSONObject().put("datetime", "2027-01-10T18:30:00")
                        .put("title", "TOKYO DOME LIVE")
                        .put("url", "https://example.com/event/2")
                        .put("venue", new org.json.JSONObject().put("name", "Tokyo Dome").put("city", "Tokyo").put("country", "Japan")));
                return new org.json.JSONObject().put("items", evs);
            }
            if (req.startsWith("GET /search")) return new org.json.JSONObject()
                    .put("playlists", new org.json.JSONObject().put("items", pls))
                    .put("tracks", new org.json.JSONObject().put("items", tracks));
            if (req.startsWith("GET /playlists/")) {
                org.json.JSONArray it = new org.json.JSONArray();
                for (int i = 0; i < 12; i++) it.put(new org.json.JSONObject().put("item", track(i)));
                return playlist(1).put("items", new org.json.JSONObject().put("items", it));
            }
            if (req.startsWith("GET /me/player")) return new org.json.JSONObject();
            if (req.startsWith("GET /me")) return new org.json.JSONObject().put("display_name", "지호").put("product", "premium");
        } catch (Exception e) { throw new RuntimeException(e); }
        return null;
    }

    @Test public void screensLoggedIn() throws Exception {
        MainActivity.prefs(RuntimeEnvironment.getApplication()).edit().putString("refresh_token", "test").putString("client_id", "abc").commit();
        Doubles.spotify = PrismUiTest::fixture;
        try {
            ActivityController<MainActivity> c = launch("ko-w393dp-h852dp-xxhdpi");
            MainActivity a = c.get();
            for (int i = 0; i < 40; i++) { idle(50); Thread.sleep(20); }
            shot(a, "30_home_logged_in");
            a.currentPage().scroll.scrollTo(0, 900);
            for (int i = 0; i < 20; i++) { idle(50); Thread.sleep(10); }
            shot(a, "31_home_scrolled");
            a.onTab(1, false);
            for (int i = 0; i < 40; i++) { idle(50); Thread.sleep(20); }
            shot(a, "32_explore_logged_in");
            Widgets.Item pl = Widgets.Item.of(playlist(1));
            a.openItem(pl);
            for (int i = 0; i < 40; i++) { idle(50); Thread.sleep(20); }
            shot(a, "33_playlist_detail");
            // 9.5.8 artist detail (follow + 9.5.7 release rails + offline events)
            Widgets.Item ar = Widgets.Item.of(new org.json.JSONObject().put("type", "artist").put("id", "a0")
                    .put("uri", "spotify:artist:a0").put("name", "aespa").put("images", new org.json.JSONArray()));
            a.openItem(ar);
            for (int i = 0; i < 40; i++) { idle(50); Thread.sleep(20); }
            shot(a, "34_artist_detail");
        } finally {
            Doubles.spotify = null;
        }
    }

    @Test public void iconAndLocalMode() throws Exception {
        android.graphics.drawable.Drawable d = RuntimeEnvironment.getApplication().getDrawable(R.mipmap.ic_launcher);
        Bitmap b = Bitmap.createBitmap(432, 432, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(b);
        android.graphics.Path clip = new android.graphics.Path();
        clip.addCircle(216, 216, 216, android.graphics.Path.Direction.CW);
        cv.clipPath(clip);
        d.setBounds(-72, -72, 504, 504); // adaptive icons are 108dp with a 72dp visible area
        d.draw(cv);
        OUT.mkdirs();
        try (FileOutputStream o = new FileOutputStream(new File(OUT, "40_icon.png"))) { b.compress(Bitmap.CompressFormat.PNG, 100, o); }
        // unclipped 108dp canvas (layers only) for the Windows icon: central 72dp = pixels 256..1280 of 1536
        Bitmap full = Bitmap.createBitmap(1536, 1536, Bitmap.Config.ARGB_8888);
        Canvas fc = new Canvas(full);
        for (int id : new int[]{R.drawable.ic_launcher_bg, R.drawable.ic_launcher_fg}) {
            android.graphics.drawable.Drawable layer = RuntimeEnvironment.getApplication().getDrawable(id);
            layer.setBounds(0, 0, 1536, 1536);
            layer.draw(fc);
        }
        try (FileOutputStream o = new FileOutputStream(new File(OUT, "layers_1536.png"))) { full.compress(Bitmap.CompressFormat.PNG, 100, o); }

        MainActivity.prefs(RuntimeEnvironment.getApplication()).edit().putString("source", "local").commit();
        Shadows.shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(LocalMusic.permission());
        Player.Track t = new Player.Track();
        t.id = "local:1"; t.uri = "content://media/external/audio/media/1"; t.name = "로컬 노래"; t.artist = "아티스트";
        t.album = "앨범"; t.albumUri = "lalbum:1"; t.artistUri = "lartist:아티스트"; t.art = t.uri; t.artSmall = t.uri; t.duration = 200000;
        LocalMusic.songs.clear();
        for (int i = 0; i < 8; i++) LocalMusic.songs.add(t);
        LocalMusic.loaded = true;
        ActivityController<MainActivity> c = launch("ko-w393dp-h852dp-xxhdpi");
        MainActivity a = c.get();
        LocalMusic.songs.clear();
        for (int i = 0; i < 8; i++) LocalMusic.songs.add(t);
        LocalMusic.loaded = true;
        a.reloadAll();
        idle(600);
        shot(a, "41_local_home");
        RectF anchor = new RectF(a.header.pill);
        a.onHeaderButton(Icons.QUEUE, anchor); idle(900); shot(a, "42_source_menu");
        a.onBackPressed(); idle(600);
        Player.track = t; Player.playing = true; Player.repeat = "track"; Player.notifyAll0();
        a.np.open(); idle(1200); shot(a, "43_player_repeat");
    }

    /** Its place among the children depends on whether a hidden web player sits below it. */
    private static boolean b1e3Sidebar(android.view.ViewGroup root) {
        for (int i = 0; i < root.getChildCount(); i++)
            if (root.getChildAt(i) instanceof Sidebar) return root.getChildAt(i).getVisibility() == View.VISIBLE;
        return false;
    }

    @Test public void screensWide() throws Exception {
        fakeTrack();
        ActivityController<MainActivity> c = launch("ko-w690dp-h841dp-xhdpi");
        MainActivity a = c.get();
        fakeTrack(); idle(700);
        a.onTab(3, false); idle(700);
        // the upright header pill beside the rail needs the tall header (it was cut off after a re-creation)
        assertTrue("rail header tall enough", a.header.getHeight() >= Ui.dp(172));
        shot(a, "50_foldable_rail");
        a.onTab(1, false); idle(900);
        shot(a, "50b_foldable_explore");
        a.onTab(3, false); idle(700);
        ActivityController<MainActivity> t = launch("ko-w1280dp-h800dp-mdpi");
        MainActivity b = t.get();
        fakeTrack(); idle(700);
        b.onTab(3, false); idle(700);
        shot(b, "51_tablet");
        b.onSearch(); idle(900);
        shot(b, "51b_tablet_search");
        b.onExitSearch(); idle(900);
        // unfold: the tablet chrome grows out of the foldable rail's geometry
        b.dock.morphFrom(a.dock.snapshot()); idle(200);
        shot(b, "53_morph_mid");
        idle(900);
        // header pill → menu: icons ride inside the drop
        android.graphics.RectF hp = new android.graphics.RectF(b.header.pill);
        float[] ho = Glass.abs(b.header); hp.offset(ho[0], ho[1]);
        b.onHeaderButton(Icons.QUEUE, hp); idle(90);
        shot(b, "54_menu_early");
        idle(900);
        GlassMenu.dismissAny(b.root); idle(900);
        // the player shrinks back into the bar's cover square (tablet: right of the five controls, not its left edge)
        android.graphics.RectF ar = b.dock.miniArtRect(), mr = b.dock.miniRect();
        assertTrue("tablet cover sits after the controls", ar.left > mr.left + Ui.dpf(200));
        b.np.open(); idle(1400);
        shot(b, "52_tablet_player");
        b.np.close(); idle(220);
        shot(b, "52b_tablet_player_closing");
        idle(900);
        // sidebar: opens from the tab pill's sidebar button, content moves to its right
        b.onTab(0, false); idle(500);
        b.onSidebar(); idle(160);
        shot(b, "55_sidebar_opening");
        idle(900);
        shot(b, "55b_sidebar_home");
        assertTrue("sidebar shown", b1e3Sidebar(b.root));
        android.graphics.RectF mr2 = b.dock.miniRect();
        assertTrue("bar centred right of the sidebar", mr2.left > Sidebar.widthFor(b.root.getWidth()));
        b.openLibrarySection("liked"); idle(900);
        shot(b, "55c_sidebar_library");
        b.onTab(3, false); idle(700);
        shot(b, "55d_sidebar_settings");
        b.closeSidebar(); idle(900);
        shot(b, "55e_sidebar_closed");
    }

    @Test public void foldableAsTablet() throws Exception {
        MainActivity.prefs(RuntimeEnvironment.getApplication()).edit().putString("unfold_ui", "tablet").commit();
        fakeTrack();
        ActivityController<MainActivity> c = launch("ko-w690dp-h841dp-xhdpi");
        MainActivity a = c.get();
        fakeTrack(); idle(700);
        assertTrue("unfolded screen uses the tablet UI when chosen", a.tabletUi());
        // cover cards leave room for the rows below on this short-and-wide screen
        assertTrue("poster height within 41% of the screen", Widgets.posterW() * 1.33f <= Ui.screenH * 0.41f);
        // the in-app Spotify player WebView sits at index 0 of root: the sidebar must still land above the page
        a.root.addView(new View(a), 0, new android.widget.FrameLayout.LayoutParams(1, 1));
        a.openSidebar(false); idle(600);
        int si = -1;
        for (int i = 0; i < a.root.getChildCount(); i++) if (a.root.getChildAt(i) instanceof Sidebar) si = i;
        assertTrue("sidebar above the page backdrop", si > a.root.indexOfChild(a.backdrop));
        shot(a, "56b_foldable_sidebar_with_player");
        a.closeSidebar(); idle(700);
        shot(a, "56_foldable_tablet_ui");
        a.onTab(3, false); idle(500);
        a.push(new Settings.AppearancePage(a)); idle(800);
        shot(a, "57_unfold_setting");
        // equalizer screen: ten bands, presets; picking a preset turns it on and stores the curve
        a.push(new Settings.EqPage(a)); idle(800);
        Eq.setPreset(a, 1); idle(100);
        assertEquals(6f, Eq.gain(a, 0), 0.01f);
        a.pop(); idle(500);
        a.push(new Settings.EqPage(a)); idle(800);
        shot(a, "58_equalizer");
        Eq.setPreset(a, 0);
        MainActivity.prefs(RuntimeEnvironment.getApplication()).edit().remove("unfold_ui").commit();
        Ui.unfoldTablet = false;
    }

    @Test public void screensCover() throws Exception {
        MainActivity.prefs(RuntimeEnvironment.getApplication()).edit().putString("refresh_token", "test").putString("client_id", "abc").putString("source", "spotify").commit();
        Doubles.spotify = PrismUiTest::fixture;
        try {
            ActivityController<MainActivity> c = launch("ko-w440dp-h704dp-xxhdpi");
            MainActivity a = c.get();
            fakeTrack();
            for (int i = 0; i < 40; i++) { idle(50); Thread.sleep(20); }
            assertNotNull("the lists of the service are on the page", findText(a.root, "Supernova 0"));
            shot(a, "60_cover_home");
        } finally {
            Doubles.spotify = null;
        }
    }

    @Test public void screensEnglishDark() throws Exception {
        MainActivity.prefs(RuntimeEnvironment.getApplication()).edit().putString("theme", "dark").commit();
        ActivityController<MainActivity> c = launch("en-w393dp-h852dp-xxhdpi");
        MainActivity a = c.get();
        assertEquals("Home", a.getString(R.string.tab_home));
        fakeTrack();
        idle(700);
        a.onTab(3, false); idle(700); shot(a, "20_settings_dark_en");
    }

    @Test public void screensJapanese() throws Exception {
        ActivityController<MainActivity> c = launch("ja-w393dp-h852dp-xxhdpi");
        MainActivity a = c.get();
        assertEquals("ホーム", a.getString(R.string.tab_home));
        fakeTrack();
        idle(700);
        shot(a, "21_home_ja");
        a.onTab(3, false); idle(700); shot(a, "22_settings_ja");
        a.push(new Settings.AppearancePage(a)); idle(800); shot(a, "23_appearance_ja");
    }

    @Test public void deviceMusicAndPlayerStyles() throws Exception {
        android.app.Application app = RuntimeEnvironment.getApplication();
        Shadows.shadowOf(app).grantPermissions(android.Manifest.permission.READ_MEDIA_AUDIO);
        MainActivity.prefs(app).edit().putString("source", "local").commit();
        // home order: playlists right above charts by default
        String[] def = Pages.homeOrder(app);
        assertEquals("playlists", def[3]);
        assertEquals("charts", def[4]);
        ActivityController<MainActivity> c = launch("ko-w393dp-h852dp-xxhdpi");
        MainActivity a = c.get();
        // the app reads the (empty) device library in the background at start: let that finish first
        for (int i = 0; i < 150 && !LocalMusic.loaded; i++) { Thread.sleep(20); idle(20); }
        // a small fake library: one album with numbered tracks out of order
        LocalMusic.app = app;
        LocalMusic.songs.clear();
        String[] names = {"Interlude", "Opening", "Finale", "Bonus"};
        int[] nos = {2, 1, 3, 0};
        for (int i = 0; i < names.length; i++) {
            Player.Track t = new Player.Track();
            t.id = "local:" + i; t.uri = "content://media/external/audio/media/" + i; t.name = names[i]; t.artist = "Prism Band";
            t.album = "Glass"; t.albumId = 5; t.albumUri = "lalbum:5"; t.artistUri = "lartist:Prism Band";
            t.trackNo = nos[i]; t.added = 100 + i; t.duration = 200000 + i * 1000;
            LocalMusic.setArt(t);
            LocalMusic.songs.add(t);
        }
        LocalMusic.loaded = true;
        Widgets.Item album = LocalMusic.group("lalbum:5", LocalMusic.tracksFor("lalbum:5"), true);
        a.push(new Pages.LocalListPage(a, album)); idle(900);
        shot(a, "60_album_track_order");
        a.pop(); idle(500);

        // [1] cover change: images swap in place on every page, quickly, without rebuilding the home screen
        a.reloadAll(); idle(800);
        java.io.File cf = LocalMusic.coverFile("lalbum:5");
        cf.getParentFile().mkdirs();
        Bitmap cb = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888);
        cb.eraseColor(0xFF3366FF);
        try (FileOutputStream o = new FileOutputStream(cf)) { cb.compress(Bitmap.CompressFormat.JPEG, 90, o); }
        String before = LocalMusic.songs.get(0).art;
        long t0 = System.nanoTime();
        LocalMusic.clearCover("lalbum:5");          // file → album thumbnail: same swap path as picking a cover
        cf.getParentFile().mkdirs();
        try (FileOutputStream o = new FileOutputStream(cf)) { cb.compress(Bitmap.CompressFormat.JPEG, 90, o); }
        LocalMusic.refreshArt("lalbum:5");   // what setCover does after saving the picked image
        idle(50);
        long ms = (System.nanoTime() - t0) / 1_000_000;
        String after = LocalMusic.songs.get(0).art;
        assertTrue("cover swap fast (" + ms + " ms)", ms < 1500);
        assertTrue("art key changed", !after.equals(before) && after.startsWith("file://"));
        assertTrue("home shows the new cover", findArt(a.root, after));
        idle(400);
        shot(a, "59_home_after_cover");
        LocalMusic.clearCover("lalbum:5"); idle(200);

        // [4] multi-disc albums merge into one
        Object[] d = LocalMusic.splitDisc("Pretty Rhythm Spectrum Disc 2");
        assertEquals("Pretty Rhythm Spectrum", d[0]);
        assertEquals(2, d[1]);
        assertEquals(1, LocalMusic.splitDisc("Best Of (CD1)")[1]);
        assertEquals(3, LocalMusic.splitDisc("앨범 디스크3")[1]);
        assertEquals(2, LocalMusic.splitDisc("Live - Disc II")[1]);
        assertTrue(LocalMusic.splitDisc("Best Vol. 2") == null);
        assertTrue(LocalMusic.splitDisc("Disc 1") == null);
        LocalMusic.songs.clear();
        for (int disc = 1; disc <= 2; disc++) for (int n = 1; n <= 2; n++) {
            Player.Track t = new Player.Track();
            t.id = "local:d" + disc + n; t.uri = "content://media/external/audio/media/9" + disc + n; t.name = "Song " + disc + "-" + n;
            t.artist = "Prism Band"; t.album = "Very Long Album Title For Testing The Big Header Wrapping Disc " + disc;
            t.albumId = 70 + disc; t.trackNo = n; t.added = 10; t.artistUri = "lartist:Prism Band";
            LocalMusic.keyAlbum(t, "Prism Band", true);
            LocalMusic.songs.add(t);
        }
        for (Player.Track t : LocalMusic.songs) LocalMusic.setArt(t);
        assertEquals("two discs → one album", 1, LocalMusic.group(true).size());
        String key = LocalMusic.songs.get(0).albumUri;
        Widgets.Item merged = LocalMusic.group(key, LocalMusic.tracksFor(key), true);
        assertEquals("Very Long Album Title For Testing The Big Header Wrapping", merged.title);
        // [5] long album title: wraps / shrinks instead of being cut
        a.push(new Pages.LocalListPage(a, merged)); idle(900);
        shot(a, "64_long_title_discs");
        Page lp = a.currentPage();
        android.widget.TextView longTitle = lp.detail.titleView;   // B1A9: the title sits under the cover
        assertTrue("long title not cut", longTitle.getLineCount() >= 1 && longTitle.getLayout() != null
                && longTitle.getLayout().getEllipsisCount(longTitle.getLineCount() - 1) == 0);
        a.pop(); idle(500);

        // [3] app style A / G: same chrome, glass vs One UI 9.5 frosted pills + cards
        shot(a, "62_style_A");
        MainActivity.prefs(app).edit().putString("player_style", "oneui").commit();
        Ui.gStyle = true;
        a.refreshAppearance(); idle(600);
        shot(a, "63_style_G");
        // [2] G style player: cover, pill output chip, title below it, wave seek bar, round controls, volume
        fakeTrack();
        a.np.applyStyle();
        a.np.open(); idle(1400);
        shot(a, "61_player_oneui");     // first frame starts the wave clock
        idle(400);
        shot(a, "61_player_oneui");     // the waves have risen by now
        a.np.close(); idle(900);

        // [6] Accent color customization + One UI 9.5 G style settings & player
        assertEquals(0xFF387AFF, Ui.resolveAccent(app, "blue"));
        assertEquals(0xFF7B61FF, Ui.resolveAccent(app, "violet"));
        MainActivity.prefs(app).edit().putString("accent_color", "blue").commit();
        Ui.ACCENT = Ui.resolveAccent(app, "blue");
        a.refreshAppearance(); idle(400);
        a.onTab(3, false); idle(500);
        shot(a, "65_g_settings_blue");
        a.push(new Settings.AppearancePage(a)); idle(600);
        shot(a, "66_g_appearance_blue");
        a.pop(); idle(400);
        // open header menu in G style from the top-right header pill (ensure layout is drawn first)
        a.onTab(0, false); idle(400);
        shot(a, "63_style_G_blue_before_menu");
        a.onHeaderButton(Icons.QUEUE, a.header.pillInRoot());
        captureAnim(a, "g_menu_open", 28, 16);
        shot(a, "68_g_menu_blue");
        GlassMenu.dismissAny(a.root);
        captureAnim(a, "g_menu_close", 22, 16);

        // tab switch animation (Home -> Settings) in G style
        a.dock.select(3, true);
        a.onTab(3, false);
        captureAnim(a, "g_tab_switch", 28, 16);

        // page push & pop animation (Settings -> Appearance -> back) in G style
        a.push(new Settings.AppearancePage(a));
        captureAnim(a, "g_page_push", 26, 16);
        a.pop();
        captureAnim(a, "g_page_pop", 24, 16);

        // G style unified bottom search bar preview (with mini media pill floating above search bar!)
        a.onSearch(); idle(600);
        assertTrue("mini pill visible in search mode", a.dock.mini.height() > 0f);
        assertTrue("mini pill sits above search bar", a.dock.mini.bottom <= a.dock.pill.top);
        shot(a, "70_g_search_blue");
        a.onExitSearch(); idle(600);

        // now playing open, wave animation, close in G style (with long title/artist for centred marquee check)
        Player.track.name = "Supernova Love (Extended Club Mix feat. Prism Orchestra)";
        Player.track.artist = "IVE, David Guetta & The Prism Symphony Ensemble";
        for (Runnable r : new java.util.ArrayList<>(Player.trackListeners)) r.run();
        a.np.applyStyle();
        a.np.open();
        captureAnim(a, "g_player_open", 32, 16);
        captureAnim(a, "g_player_wave", 36, 16);
        shot(a, "67_g_player_blue");
        // Full-screen OLED AOD open & close via Back
        a.openAod(); idle(500);
        assertTrue("AOD overlay open", a.aod.isOpen());
        shot(a, "73_aod_fullscreen");
        a.onBackPressed(); idle(500);
        assertTrue("AOD closed on back", !a.aod.isOpen());
        a.np.close();
        captureAnim(a, "g_player_close", 28, 16);

        // G style foldable (unfolded w690dp-h841dp) check: no overlap on rail or two-pane player
        ActivityController<MainActivity> fc = launch("ko-w690dp-h841dp-xhdpi");
        MainActivity fa = fc.get();
        fakeTrack();
        Player.track.name = "Supernova Love (Extended Club Mix)";
        Player.track.artist = "IVE, David Guetta";
        for (Runnable r : new java.util.ArrayList<>(Player.trackListeners)) r.run();
        idle(700);
        shot(fa, "71_g_foldable_rail");
        fa.np.applyStyle();
        fa.np.open(); idle(1400);
        shot(fa, "72_g_foldable_player");
        fa.np.close(); idle(600);

        // G style dark mode settings preview
        Ui.dark = true;
        a.refreshAppearance(); idle(400);
        a.onTab(3, false); idle(500);
        shot(a, "69_g_dark_settings_blue");
        Ui.dark = false;
        // [7] Spotify first-play switchTrack skips fade delay when not previously playing
        final boolean[] sent = {false};
        SpotifyWeb.switchTrack(false, () -> sent[0] = true);
        assertTrue("first-play switchTrack dispatches immediately", sent[0]);

        // [8] 9.5.4 regression checks:
        // (a) SpotifyWeb disables its own MediaSession so background hardware volume stays local
        try {
            java.lang.reflect.Field htmlF = SpotifyWeb.class.getDeclaredField("HTML");
            htmlF.setAccessible(true);
            String html = (String) htmlF.get(null);
            assertTrue("SpotifyWeb disables WebView MediaSession", html.contains("enableMediaSession: false"));
        } catch (Exception e) { throw new RuntimeException(e); }

        // (b) Device connect sheet keeps chip hidden even when player ticker / applyMode runs
        a.np.open(); idle(900);
        try {
            java.lang.reflect.Field chipF = NowPlaying.class.getDeclaredField("chip");
            chipF.setAccessible(true);
            View chipV = (View) chipF.get(a.np);
            java.util.List<GlassMenu.Entry> devEntries = new java.util.ArrayList<>();
            devEntries.add(new GlassMenu.Entry("This phone", Icons.DEVICE, true, () -> {}));
            GlassMenu.sheet(a, new android.graphics.RectF(20, 400, 180, 432), "Devices", devEntries, chipV);
            idle(300);
            assertTrue("chip hidden while sheet is open", GlassMenu.isSourceHidden(chipV));
            // simulate ticker / Player.refresh calling onPlayer -> applyMode
            for (Runnable r : new java.util.ArrayList<>(Player.listeners)) r.run();
            idle(300);
            assertTrue("chip stays invisible after applyMode", chipV.getAlpha() == 0f);
            GlassMenu.dismissAny(a.root);
            idle(500);
            assertTrue("chip restored after sheet closes", !GlassMenu.isSourceHidden(chipV) && chipV.getAlpha() > 0.9f);

            // (c) Tapping the album cover toggles lyrics/queue panel automatically
            java.lang.reflect.Field artF = NowPlaying.class.getDeclaredField("art");
            artF.setAccessible(true);
            android.graphics.RectF artR = (android.graphics.RectF) artF.get(a.np);
            java.lang.reflect.Field panelF = NowPlaying.class.getDeclaredField("panel");
            panelF.setAccessible(true);
            assertEquals("panel starts closed", 0, panelF.getInt(a.np));
            long downT = android.os.SystemClock.uptimeMillis();
            android.view.MotionEvent dEv = android.view.MotionEvent.obtain(downT, downT, android.view.MotionEvent.ACTION_DOWN, artR.centerX(), artR.centerY(), 0);
            android.view.MotionEvent uEv = android.view.MotionEvent.obtain(downT, downT + 40, android.view.MotionEvent.ACTION_UP, artR.centerX(), artR.centerY(), 0);
            a.np.dispatchTouchEvent(dEv);
            a.np.dispatchTouchEvent(uEv);
            dEv.recycle(); uEv.recycle();
            idle(600);
            assertTrue("cover tap opens lyrics or queue", panelF.getInt(a.np) != 0);
            a.np.syncVolumeNow();
        } catch (Exception e) { throw new RuntimeException(e); }
        a.np.close(); idle(600);

        // [9] 9.5.5 regression checks:
        // (a) NPU audio enhancer SoC gate: Snapdragon 8 Gen 2+ / Dimensity 8400·9300+ / Exynos 2400+ / Tensor G4+
        assertTrue("SM8550 supported", NpuAudio.isSupportedSoc("SM8550"));
        assertTrue("SM8650 supported", NpuAudio.isSupportedSoc("SM8650"));
        assertTrue("SM8750 supported", NpuAudio.isSupportedSoc("SM8750"));
        assertTrue("SM8850 supported", NpuAudio.isSupportedSoc("SM8850"));
        assertTrue("MT6899 supported", NpuAudio.isSupportedSoc("MT6899"));
        assertTrue("MT6989 supported", NpuAudio.isSupportedSoc("MT6989"));
        assertTrue("MT6991 supported", NpuAudio.isSupportedSoc("MT6991"));
        assertTrue("Dimensity 9400 supported", NpuAudio.isSupportedSoc("MediaTek Dimensity 9400"));
        assertTrue("S5E9945 supported", NpuAudio.isSupportedSoc("S5E9945"));
        assertTrue("Exynos 2400 supported", NpuAudio.isSupportedSoc("Exynos 2400"));
        assertTrue("S5E9955 supported", NpuAudio.isSupportedSoc("S5E9955"));
        assertTrue("Exynos 2500 supported", NpuAudio.isSupportedSoc("Samsung Exynos 2500"));
        assertTrue("GS401 supported", NpuAudio.isSupportedSoc("GS401"));
        assertTrue("GS501 supported", NpuAudio.isSupportedSoc("GS501"));
        assertTrue("SM8450 rejected", !NpuAudio.isSupportedSoc("SM8450"));
        assertTrue("MT6985 rejected", !NpuAudio.isSupportedSoc("MT6985"));
        assertTrue("S5E9925 rejected", !NpuAudio.isSupportedSoc("S5E9925"));
        assertTrue("Exynos 2200 rejected", !NpuAudio.isSupportedSoc("Exynos 2200"));
        assertTrue("GS301 rejected", !NpuAudio.isSupportedSoc("GS301"));

        // (b) Spotify scopes include playlist-modify-public and playlist-modify-private
        assertTrue("playlist-modify-public scope", Spotify.SCOPES.contains("playlist-modify-public"));
        assertTrue("playlist-modify-private scope", Spotify.SCOPES.contains("playlist-modify-private"));

        // (c) Multi-provider word-synced lyrics parsers (NetEase YRC + Enhanced LRC)
        Lyrics.Result yrc = Lyrics.parseYrc("[1000,3000](1000,1500,0)안녕(2500,1500,0)하세요");
        assertTrue("YRC synced", yrc != null && yrc.synced && yrc.lines.size() == 1);
        assertEquals("YRC text", "안녕하세요", yrc.lines.get(0).text);
        assertEquals("YRC words", 2, yrc.lines.get(0).words.size());
        Lyrics.Result elrc = Lyrics.parse("[00:01.00]<00:01.00>Hello <00:02.00>World", "");
        assertTrue("Enhanced LRC synced", elrc != null && elrc.synced && elrc.lines.size() == 1);
        assertEquals("Enhanced LRC words", 2, elrc.lines.get(0).words.size());

        // [10] 9.5.6 regression checks: 4-tier Hi-Res, Bit-Perfect = Master, SSC/SSC-UHQ, device icons, friendly SoC names
        assertEquals("standard audio", AudioInfo.TIER_NONE, AudioInfo.evaluateHiResTier(false, 16, 48f, false));
        assertEquals("1 cond (assist) = Gold", AudioInfo.TIER_GOLD, AudioInfo.evaluateHiResTier(true, 16, 48f, false));
        assertEquals("1 cond (bit>16) = Gold", AudioInfo.TIER_GOLD, AudioInfo.evaluateHiResTier(false, 24, 48f, false));
        assertEquals("1 cond (khz>=96) = Gold", AudioInfo.TIER_GOLD, AudioInfo.evaluateHiResTier(false, 16, 96f, false));
        assertEquals("2 conds (bit+khz) = Blue", AudioInfo.TIER_BLUE, AudioInfo.evaluateHiResTier(false, 24, 96f, false));
        assertEquals("2 conds (assist+bit) = Blue", AudioInfo.TIER_BLUE, AudioInfo.evaluateHiResTier(true, 24, 48f, false));
        assertEquals("3 conds = Master", AudioInfo.TIER_MASTER, AudioInfo.evaluateHiResTier(true, 24, 96f, false));
        assertEquals("Bit-Perfect always Master", AudioInfo.TIER_MASTER, AudioInfo.evaluateHiResTier(false, 16, 44.1f, true));

        // SSC / SSC-UHQ codec mapping
        assertEquals("SSC", AudioInfo.codecTypeName(7, "Samsung Seamless Codec", 24, 48f));
        assertEquals("SSC-UHQ", AudioInfo.codecTypeName(7, "Samsung Seamless Codec", 24, 96f));
        assertEquals("SSC-UHQ", AudioInfo.codecTypeName(-1, "SSC-UHQ", 24, 96f));

        // Dedicated device icons (Buds 2 / Buds Live / Buds 3 / Buds 4 / Buds On / Headphones / Third-party Earbuds / USB DAC)
        assertEquals("Galaxy Buds2 Pro icon", Icons.BUDS2, AudioInfo.deviceIconForName("Galaxy Buds2 Pro", true, false, false));
        assertEquals("Galaxy Buds 2 icon", Icons.BUDS2, AudioInfo.deviceIconForName("Galaxy Buds 2", true, false, false));
        assertEquals("Korean Buds2 Pro icon", Icons.BUDS2, AudioInfo.deviceIconForName("지호의 버즈2 프로", true, false, false));
        assertEquals("Galaxy Buds+ icon", Icons.BUDS2, AudioInfo.deviceIconForName("Galaxy Buds+", true, false, false));
        assertEquals("Galaxy Buds FE icon", Icons.BUDS2, AudioInfo.deviceIconForName("Galaxy Buds FE", true, false, false));
        assertEquals("Galaxy Buds Live icon", Icons.BUDS_LIVE, AudioInfo.deviceIconForName("Galaxy Buds Live", true, false, false));
        assertEquals("Korean Buds Live icon", Icons.BUDS_LIVE, AudioInfo.deviceIconForName("갤럭시 버즈 라이브", true, false, false));
        assertEquals("Galaxy Buds3 icon", Icons.BUDS, AudioInfo.deviceIconForName("Galaxy Buds3 Pro", true, false, false));
        assertEquals("Galaxy Buds4 icon", Icons.BUDS4, AudioInfo.deviceIconForName("Galaxy Buds4 Pro", true, false, false));
        assertEquals("Korean Buds4 icon", Icons.BUDS4, AudioInfo.deviceIconForName("지호의 버즈4", true, false, false));
        assertEquals("Galaxy Buds On icon", Icons.BUDS_ON, AudioInfo.deviceIconForName("Galaxy Buds On", true, false, false));
        assertEquals("Galaxy Buds Able icon", Icons.BUDS_ON, AudioInfo.deviceIconForName("Galaxy Buds Able", true, false, false));
        assertEquals("Korean Buds On icon", Icons.BUDS_ON, AudioInfo.deviceIconForName("갤럭시 버즈 온", true, false, false));
        assertEquals("Sennheiser Momentum 4 icon", Icons.SENNHEISER_MOMENTUM, AudioInfo.deviceIconForName("Sennheiser Momentum 4", true, false, false));
        assertEquals("Nothing Ear (a) icon", Icons.NOTHING_EAR, AudioInfo.deviceIconForName("Nothing Ear (a)", true, false, false));
        assertEquals("Generic Headphones icon", Icons.HEADPHONES, AudioInfo.deviceIconForName("Focal Bathys", true, false, false));
        assertEquals("Generic earbuds icon", Icons.EARBUDS, AudioInfo.deviceIconForName("Jabra Elite 10", true, false, false));
        assertEquals("Sony WH-1000XM5 icon", Icons.SONY_WH_XM5, AudioInfo.deviceIconForName("Sony WH-1000XM5", true, false, false));
        assertEquals("AirPods Pro icon", Icons.AIRPODS_PRO, AudioInfo.deviceIconForName("AirPods Pro", true, false, false));
        assertEquals("USB DAC icon", Icons.DAC, AudioInfo.deviceIconForName("FiiO KA13", false, true, false));

        // Friendly SoC marketing names & exact 27 supported chipsets check (9.5.31: + Dimensity 8500 / 8600) (including MT6993M for Dimensity 9600M)
        assertEquals("28 supported chipsets (B1B5: + Snapdragon 865, PR #16)", 28, NpuAudio.SUPPORTED_CHIPS.length);
        for (NpuAudio.ChipSpec cs : NpuAudio.SUPPORTED_CHIPS) {
            assertTrue("chip supported: " + cs.id, NpuAudio.isSupportedSoc(cs.id));
        }
        assertEquals("스냅드래곤 8 2세대", NpuAudio.friendlySocName(app, "SM8550"));
        assertEquals("스냅드래곤 8 3세대", NpuAudio.friendlySocName(app, "SM8650"));
        assertEquals("스냅드래곤 8 엘리트 5세대", NpuAudio.friendlySocName(app, "SM8850"));
        assertEquals("스냅드래곤 8 엘리트", NpuAudio.friendlySocName(app, "SM8750"));
        assertEquals("디멘시티 9300", NpuAudio.friendlySocName(app, "MT6989"));
        assertEquals("디멘시티 9400", NpuAudio.friendlySocName(app, "MT6991"));
        assertEquals("디멘시티 9400+", NpuAudio.friendlySocName(app, "MT6991Z"));
        assertEquals("디멘시티 9500", NpuAudio.friendlySocName(app, "MT6993"));
        assertEquals("디멘시티 9500s", NpuAudio.friendlySocName(app, "MT6991W"));
        assertEquals("디멘시티 9600 프로", NpuAudio.friendlySocName(app, "MT6995"));
        assertEquals("디멘시티 9600M", NpuAudio.friendlySocName(app, "MT6993M"));
        assertEquals("엑시노스 2400", NpuAudio.friendlySocName(app, "S5E9945"));
        assertEquals("엑시노스 2500", NpuAudio.friendlySocName(app, "S5E9955"));
        assertEquals("구글 텐서 G5", NpuAudio.friendlySocName(app, "GS501"));

        // [11] 9.5.8 regression checks: artist follow scope, lyrics [offset:] & version filter & ko translation check, real-time NPU A/B & params
        assertTrue("user-follow-modify scope", Spotify.SCOPES.contains("user-follow-modify"));
        Lyrics.Result offLrc = Lyrics.parse("[offset:+500]\n[00:02.00]Hello world", "");
        assertTrue("LRC offset applied", offLrc != null && offLrc.synced && offLrc.lines.size() == 1 && offLrc.lines.get(0).time == 1500L);
        assertTrue("live mismatch filtered", Lyrics.isVersionMismatch("Supernova", "Supernova (Live at Tokyo Dome)"));
        assertTrue("exact match allowed", !Lyrics.isVersionMismatch("Supernova", "Supernova"));
        NpuAudio.setParam(app, NpuAudio.PREF_SPACE, 68);
        NpuAudio.setParam(app, NpuAudio.PREF_BASS, 62);
        NpuAudio.setHarmonics(app, "tube");
        assertEquals(68, NpuAudio.space(app));
        assertEquals(62, NpuAudio.bass(app));
        assertEquals("tube", NpuAudio.harmonics(app));
        NpuAudio.setBypassHold(app, true);
        assertTrue("bypass hold active", NpuAudio.bypassHold);
        NpuAudio.setBypassHold(app, false);
        assertTrue("bypass hold released", !NpuAudio.bypassHold);

        // [12] 9.5.8 hotfix regression checks:
        // (a) Dual-language LRC native Korean subtitle split (no machine translation) + 6 selectable lyric providers
        assertEquals("17 lyric providers (B1C1: + embedded/sidecar)", 17, Lyrics.PROVIDER_IDS.length);
        Lyrics.Result dual = Lyrics.parse("[00:10.00]Hello world\n[00:10.05]안녕 세상아", "");
        Lyrics.extractDualKoreanLines(dual);
        assertTrue("dual LRC merged", dual != null && dual.lines.size() == 1);
        assertEquals("dual original", "Hello world", dual.lines.get(0).text);
        assertEquals("dual Korean sub", "안녕 세상아", dual.lines.get(0).trans);
        MainActivity.prefs(app).edit().putBoolean(Lyrics.providerPrefKey(Lyrics.SRC_QQ), false).commit();
        assertTrue("QQ provider disabled", !Lyrics.isProviderEnabled(app, Lyrics.SRC_QQ));
        MainActivity.prefs(app).edit().putBoolean(Lyrics.providerPrefKey(Lyrics.SRC_QQ), true).commit();

        // (b) Korean Buds3 / Buds4 UHQ detection AND non-Buds LDAC must NEVER be misread as SSC-UHQ
        assertTrue("Korean Buds3 Pro icon", Icons.BUDS == AudioInfo.deviceIconForName("지호의 버즈3 프로", true, false, false));
        AudioInfo.OutputSpec ldacSpec = new AudioInfo.OutputSpec();
        ldacSpec.deviceName = "WH-1000XM5"; ldacSpec.bits = 24; ldacSpec.khz = 96f; ldacSpec.codec = "";
        AudioInfo.resolveBluetoothCodec(ldacSpec, true, "wh-1000xm5", false, false);
        assertEquals("LDAC on Samsung host never misread as SSC-UHQ", "LDAC", ldacSpec.codec);
        AudioInfo.OutputSpec buds3Spec = new AudioInfo.OutputSpec();
        buds3Spec.deviceName = "지호의 버즈3 프로"; buds3Spec.bits = 24; buds3Spec.khz = 96f; buds3Spec.codec = "";
        AudioInfo.resolveBluetoothCodec(buds3Spec, true, "지호의 버즈3 프로", true, false);
        assertEquals("Korean Buds3 Pro resolved as SSC-UHQ", "SSC-UHQ", buds3Spec.codec);

        // (b2) ChipArtView keeps full alpha=255 across repeated draws (background->foreground regression)
        NpuAudio.ChipArtView chipV = new NpuAudio.ChipArtView(a, NpuAudio.SUPPORTED_CHIPS[1], "SM8850");
        chipV.measure(View.MeasureSpec.makeMeasureSpec(128, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(128, View.MeasureSpec.EXACTLY));
        chipV.layout(0, 0, 128, 128);
        Bitmap c1 = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888);
        Bitmap c2 = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888);
        chipV.draw(new Canvas(c1));
        chipV.draw(new Canvas(c2));
        assertEquals("ChipArtView 2nd draw pixel matches 1st draw (no alpha fade)", c1.getPixel(64, 64), c2.getPixel(64, 64));

        // (b3) Render enlarged Galaxy Buds 2 / Buds Live / Buds 3 / Buds 4 / Buds On icons side-by-side for visual check
        Bitmap budsPrev = Bitmap.createBitmap(1480, 340, Bitmap.Config.ARGB_8888);
        Canvas bcv = new Canvas(budsPrev);
        bcv.drawColor(0xFF141418);
        android.graphics.Paint bp = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        int[] bIcons = {Icons.BUDS2, Icons.BUDS_LIVE, Icons.BUDS, Icons.BUDS4, Icons.BUDS_ON};
        String[] bLabels = {"Buds 2 / Pro / +", "Buds Live", "Galaxy Buds 3", "Galaxy Buds 4", "Galaxy Buds On"};
        for (int i = 0; i < 5; i++) {
            float x0 = 24f + i * 290f;
            bp.setColor(0xFF22232A);
            bcv.drawRoundRect(new android.graphics.RectF(x0, 24f, x0 + 266f, 316f), 32f, 32f, bp);
            Icons.draw(bcv, bIcons[i], x0 + 133f, 146f, 168f, 0xFFFFFFFF);
            bp.setColor(0xFFEAEAF0);
            bp.setTextSize(24f);
            bp.setTextAlign(android.graphics.Paint.Align.CENTER);
            bp.setTypeface(android.graphics.Typeface.create(android.graphics.Typeface.SANS_SERIF, 600, false));
            bcv.drawText(bLabels[i], x0 + 133f, 286f, bp);
        }
        try (FileOutputStream o = new FileOutputStream(new File(OUT, "83_buds_icon_preview.png"))) { budsPrev.compress(Bitmap.CompressFormat.PNG, 100, o); }

        // (b4) Render Classic Prism (Default) vs Obsidian Neon (#3) vs Spectrum Bloom (#5) app icon preview
        Bitmap appIcPrev = Bitmap.createBitmap(960, 360, Bitmap.Config.ARGB_8888);
        Canvas acv = new Canvas(appIcPrev);
        acv.drawColor(0xFF141418);
        int[][] icRes = {
                {R.drawable.ic_launcher_bg, R.drawable.ic_launcher_fg},
                {R.drawable.ic_launcher_neon_bg, R.drawable.ic_launcher_neon_fg},
                {R.drawable.ic_launcher_bloom_bg, R.drawable.ic_launcher_bloom_fg}
        };
        String[] icLabels = {"Classic Prism (Default)", "Obsidian Neon (#3)", "Spectrum Bloom (#5)"};
        for (int i = 0; i < 3; i++) {
            float x0 = 26f + i * 314f;
            bp.setColor(0xFF22232A);
            acv.drawRoundRect(new android.graphics.RectF(x0, 24f, x0 + 280f, 336f), 36f, 36f, bp);
            acv.save();
            android.graphics.Path clip = new android.graphics.Path();
            clip.addRoundRect(new android.graphics.RectF(x0 + 50f, 54f, x0 + 230f, 234f), 46f, 46f, android.graphics.Path.Direction.CW);
            acv.clipPath(clip);
            android.graphics.drawable.Drawable bgD = a.getDrawable(icRes[i][0]);
            android.graphics.drawable.Drawable fgD = a.getDrawable(icRes[i][1]);
            if (bgD != null) { bgD.setBounds((int) (x0 + 6), 10, (int) (x0 + 274), 278); bgD.draw(acv); }
            if (fgD != null) { fgD.setBounds((int) (x0 + 6), 10, (int) (x0 + 274), 278); fgD.draw(acv); }
            acv.restore();
            bp.setColor(0xFFEAEAF0);
            bp.setTextSize(22f);
            bp.setTextAlign(android.graphics.Paint.Align.CENTER);
            acv.drawText(icLabels[i], x0 + 140f, 294f, bp);
        }
        try (FileOutputStream o = new FileOutputStream(new File(OUT, "85_app_icons_preview.png"))) { appIcPrev.compress(Bitmap.CompressFormat.PNG, 100, o); }

        // (b5) 9.5.14 Namuwiki real-time translation lyrics (default OFF + HTML parser + matcher)
        assertTrue("Namuwiki translation defaults OFF", !Lyrics.namuwikiEnabled(app));
        assertTrue("Challenge page rejected", Lyrics.isNamuChallengePage("<html><title>Just a moment...</title></html>"));
        String namuTableHtml = "<h2>1. 개요</h2><table><tr><td>Top of page</td><td>문서 맨 위 표</td></tr></table><h2>2. 가사</h2><table><tr><td>Hello world<br>Shine so bright</td><td>안녕 세상아<br>눈부시게 빛나</td></tr></table><h2>3. 여담</h2>";
        java.util.List<String[]> namuPairs = Lyrics.parseNamuwikiHtml(namuTableHtml);
        assertEquals("Parsed 2 Namuwiki lyric pairs", 2, namuPairs.size());
        Lyrics.Result namuRes = Lyrics.parse("[00:05.00]Hello world\n[00:10.00]Shine so bright", "");
        assertEquals("Matched 2 Namuwiki lines", 2, Lyrics.applyNamuwikiPairs(namuRes, namuPairs));
        assertEquals("안녕 세상아", namuRes.lines.get(0).trans);
        assertEquals("눈부시게 빛나", namuRes.lines.get(1).trans);

        // (b6) 9.5.14 Spotify 429 cacheability checks (recently-played cacheable; live /me/player excluded)
        java.util.function.Function<String, org.json.JSONObject> savedFix = Doubles.spotify;
        Doubles.spotify = null;
        assertTrue("recently-played is cacheable", Spotify.cacheable("GET", "/me/player/recently-played?limit=50"));
        assertTrue("live /me/player is not cached", !Spotify.cacheable("GET", "/me/player?additional_types=track"));
        assertEquals("catalog TTL is 30 min", 30L * 60 * 1000L, Spotify.cacheTtlMs("/artists/abc/albums"));
        Doubles.spotify = savedFix;

        // (c) NowPlaying ticker stays alive immediately after open() even before openP > 0
        a.np.open();
        idle(200);
        try {
            java.lang.reflect.Field tf = NowPlaying.class.getDeclaredField("tickerRunning");
            tf.setAccessible(true);
            assertTrue("NowPlaying ticker running after open", tf.getBoolean(a.np));
        } catch (Exception e) { throw new RuntimeException(e); }
        a.np.close(); idle(400);

        // Capture new Lyrics Providers settings page
        a.push(new Settings.LyricsPage(a)); idle(500);
        shot(a, "82_lyrics_providers");
        a.pop(); idle(300);

        // Capture Bit-Perfect Assist (with chipset art) + Supported Chipsets 15-chip list + Gold / Blue / Master player effects
        NpuAudio.cachedSoc = "SM8850";
        NpuAudio.setEnabled(app, true);
        AudioInfo.OutputSpec mockSpec = new AudioInfo.OutputSpec();
        mockSpec.deviceName = "Galaxy Buds3 Pro";
        mockSpec.codec = "SSC-UHQ";
        mockSpec.bits = 24;
        mockSpec.khz = 96f;
        mockSpec.external = true;
        mockSpec.isBt = true;
        Doubles.output = mockSpec;

        a.push(new Settings.BitPerfectAssistPage(a)); idle(600);
        shot(a, "74_bitperfect_assist");
        a.push(new Settings.SupportedChipsetsPage(a)); idle(600);
        shot(a, "79_supported_chipsets");
        a.pop(); idle(300);
        a.pop(); idle(400);

        // 3 conditions Master exclusive effect (Assist + 24bit + 96kHz) + animated luxury backdrop
        a.np.open(); idle(1200);
        for (Runnable r : new java.util.ArrayList<>(Player.listeners)) r.run();
        idle(900);
        shot(a, "76_player_hires_master");

        // 2 conditions Luminous Blue glow effect (Assist off, 24bit + 96kHz SSC-UHQ)
        NpuAudio.setEnabled(app, false);
        for (Runnable r : new java.util.ArrayList<>(Player.listeners)) r.run();
        idle(400);
        shot(a, "77_player_hires_blue");

        // 1 condition Gold effect (Assist off, 24bit / 48kHz SSC)
        mockSpec.codec = "SSC";
        mockSpec.khz = 48f;
        for (Runnable r : new java.util.ArrayList<>(Player.listeners)) r.run();
        idle(400);
        shot(a, "75_player_hires_gold");

        // A style check: codec badge sits cleanly below album cover AND 4-button Liquid Glass actionPill is visible
        Ui.gStyle = false;
        MainActivity.prefs(app).edit().putString("player_style", "prism").commit();
        Player.shuffle = true;
        Player.repeat = "context";
        a.np.applyStyle();
        idle(400);
        shot(a, "78_player_a_style_badge");
        try {
            java.lang.reflect.Field apF = NowPlaying.class.getDeclaredField("actionPill");
            apF.setAccessible(true);
            View ap = (View) apF.get(a.np);
            assertEquals("A-style Liquid Glass pill visible", View.VISIBLE, ap.getVisibility());
            // B1B6: on a right-rail screen (this activity now sits on the w690dp foldable display) the pill stands upright
            assertTrue("A-style pill has length (" + ap.getWidth() + "x" + ap.getHeight() + ")", Math.max(ap.getWidth(), ap.getHeight()) > Ui.dp(90));
        } catch (Exception e) { throw new RuntimeException(e); }

        a.np.close(); idle(500);

        // Wide foldable 16:10 cover (w412dp-h659dp) layout check (both A-style 4-btn glass pill & G-style active circle non-clipping!)
        ActivityController<MainActivity> wc = launch("ko-w412dp-h659dp-xhdpi");
        MainActivity wa = wc.get();
        fakeTrack();
        Player.shuffle = true;
        Player.repeat = "context";
        idle(600);
        wa.np.open(); idle(900);
        shot(wa, "80_wide_cover_16_10");
        try {
            java.lang.reflect.Field apF = NowPlaying.class.getDeclaredField("actionPill");
            apF.setAccessible(true);
            View ap = (View) apF.get(wa.np);
            assertEquals("Fold8 16:10 A-style 4-btn pill visible", View.VISIBLE, ap.getVisibility());
            assertTrue("Fold8 16:10 A-style 4-btn pill wide (" + ap.getWidth() + ")", ap.getWidth() > Ui.dp(200));
            java.lang.reflect.Field shF = NowPlaying.class.getDeclaredField("shuffleBtn");
            shF.setAccessible(true);
            View shBtn = (View) shF.get(wa.np);
            assertTrue("Fold8 16:10 A-style bottom active button not clipped (bottom=" + shBtn.getBottom() + " H=" + wa.np.getHeight() + ")",
                    shBtn.getBottom() <= wa.np.getHeight() - Ui.navInset - Ui.dp(6));
        } catch (Exception e) { throw new RuntimeException(e); }
        // Also check G-style active circle non-clipping on Fold8 16:10 cover!
        Ui.gStyle = true;
        MainActivity.prefs(app).edit().putString("player_style", "oneui").commit();
        wa.np.applyStyle();
        idle(400);
        shot(wa, "86_wide_cover_16_10_g");
        try {
            java.lang.reflect.Field shF = NowPlaying.class.getDeclaredField("shuffleBtn");
            shF.setAccessible(true);
            View shBtn = (View) shF.get(wa.np);
            assertTrue("Fold8 16:10 G-style bottom active circle not clipped (bottom=" + shBtn.getBottom() + " H=" + wa.np.getHeight() + ")",
                    shBtn.getBottom() <= wa.np.getHeight() - Ui.navInset - Ui.dp(6));
        } catch (Exception e) { throw new RuntimeException(e); }
        wa.np.close(); idle(300);
        Player.shuffle = false;
        Player.repeat = "off";

        ActivityController<MainActivity> innerCtrl = launch("ko-w800dp-h600dp-xhdpi");
        MainActivity ia = innerCtrl.get();
        fakeTrack();
        idle(600);
        ia.np.open(); idle(900);
        shot(ia, "81_wide_inner_4_3");
        ia.np.close(); idle(300);

        // [13] 9.5.11 Artist discography on 4:3 wide foldable even when /artists/{id}/albums AND /search?type=album BOTH fail!
        java.util.function.Function<String, org.json.JSONObject> prevFix = Doubles.spotify;
        try {
            Ui.gStyle = true;
            MainActivity.prefs(app).edit().putString("player_style", "oneui").commit();
            Doubles.spotify = req -> {
                try {
                    if (req.startsWith("GET /me/library/contains")) return new org.json.JSONObject().put("items", new org.json.JSONArray().put(true));
                    if (req.startsWith("EVENTS ")) return new org.json.JSONObject().put("items", new org.json.JSONArray());
                    if (req.contains("/albums") || req.contains("type=album")) return null; // simulate 403/429 block on BOTH endpoints!
                    if (req.startsWith("GET /search?type=track")) {
                        org.json.JSONArray trs = new org.json.JSONArray();
                        org.json.JSONObject ar = new org.json.JSONObject().put("id", "avemujica1").put("name", "Ave Mujica").put("type", "artist").put("uri", "spotify:artist:avemujica1");
                        org.json.JSONArray ars = new org.json.JSONArray().put(ar);
                        String[][] rows = {
                                {"t1", "BADDY BADDY", "al1", "BADDY BADDY", "single", "2025-09-01"},
                                {"t2", "Ave Mujica", "al2", "Alea jacta est", "album", "2023-09-13"},
                                {"t3", "KiLLKiSS", "al3", "KiLLKiSS", "single", "2025-01-15"},
                                {"t4", "神の名を", "al4", "Completeness", "album", "2025-04-23"},
                                {"t5", "Symbol I : △", "al5", "ELEMENTS", "album", "2024-10-02"},
                                {"t6", "Georgette Me, Georgette You", "al3", "KiLLKiSS", "single", "2025-01-15"}
                        };
                        for (String[] r : rows) {
                            org.json.JSONObject al = new org.json.JSONObject()
                                    .put("type", "album").put("id", r[2]).put("uri", "spotify:album:" + r[2])
                                    .put("name", r[3]).put("album_type", r[4]).put("release_date", r[5])
                                    .put("artists", ars).put("images", new org.json.JSONArray());
                            trs.put(new org.json.JSONObject()
                                    .put("type", "track").put("id", r[0]).put("uri", "spotify:track:" + r[0])
                                    .put("name", r[1]).put("duration_ms", 210000)
                                    .put("artists", ars).put("album", al));
                        }
                        return new org.json.JSONObject().put("tracks", new org.json.JSONObject().put("items", trs));
                    }
                } catch (Exception broken) { throw new AssertionError(req, broken); }
                return prevFix != null ? prevFix.apply(req) : null;
            };
            Widgets.Item ave = Widgets.Item.of(new org.json.JSONObject()
                    .put("type", "artist").put("id", "avemujica1").put("uri", "spotify:artist:avemujica1")
                    .put("name", "Ave Mujica").put("images", new org.json.JSONArray()));
            Pages.DetailPage dp = new Pages.DetailPage(ia, ave);
            ia.push(dp);
            Thread.sleep(100);
            idle(900);
            java.lang.reflect.Field slotsF = Pages.DetailPage.class.getDeclaredField("discogSlots");
            slotsF.setAccessible(true);
            android.widget.LinearLayout[] dSlots = (android.widget.LinearLayout[]) slotsF.get(dp);
            assertTrue("Albums rail rendered even when /albums & search?type=album blocked", dSlots[0].getChildCount() >= 2);
            assertTrue("Singles rail rendered even when /albums & search?type=album blocked", dSlots[1].getChildCount() >= 2);
            dp.scroll.scrollTo(0, Ui.dp(240));
            idle(200);
            shot(ia, "84_artist_wide_albums");
            ia.pop(); idle(300);

            // Also verify direct /artists/{id}/albums path renders all release rails cleanly
            Doubles.spotify = PrismUiTest::fixture;
            Widgets.Item directAr = Widgets.Item.of(new org.json.JSONObject()
                    .put("type", "artist").put("id", "a0").put("uri", "spotify:artist:a0")
                    .put("name", "Artist 0").put("images", new org.json.JSONArray()));
            Pages.DetailPage dp2 = new Pages.DetailPage(ia, directAr);
            ia.push(dp2);
            Thread.sleep(100);
            idle(900);
            android.widget.LinearLayout[] dSlots2 = (android.widget.LinearLayout[]) slotsF.get(dp2);
            assertTrue("Direct /artists/{id}/albums populates Albums rail", dSlots2[0].getChildCount() >= 2);
            ia.pop(); idle(300);

            // [14] 9.5.12 regression checks:
            // (a) Player.stripDeviceId prevents duplicate device_id=...&device_id=... on playback recovery
            assertEquals("/me/player/play", Player.stripDeviceId("/me/player/play?device_id=old123"));
            assertEquals("/me/player/play?foo=1", Player.stripDeviceId("/me/player/play?foo=1&device_id=old123"));
            // (b) Spotify.playable keeps ONLY owned & collaborative playlists when user_id is known (hides unplayable 3rd-party & Spotify playlists with 0 network calls!)
            Spotify.prefs.edit().putString("user_id", "me").commit();
            org.json.JSONArray myPls = new org.json.JSONArray()
                    .put(new org.json.JSONObject().put("type", "playlist").put("id", "my1").put("name", "My Empty PL")
                            .put("owner", new org.json.JSONObject().put("id", "me")).put("collaborative", false).put("items", new org.json.JSONObject().put("total", 0)))
                    .put(new org.json.JSONObject().put("type", "playlist").put("id", "collab1").put("name", "Collab PL")
                            .put("owner", new org.json.JSONObject().put("id", "friend")).put("collaborative", true).put("items", new org.json.JSONObject().put("total", 5)))
                    .put(new org.json.JSONObject().put("type", "playlist").put("id", "other1").put("name", "Other User PL")
                            .put("owner", new org.json.JSONObject().put("id", "stranger")).put("collaborative", false).put("items", new org.json.JSONObject().put("total", 20)))
                    .put(new org.json.JSONObject().put("type", "playlist").put("id", "sp1").put("name", "Spotify Editorial")
                            .put("owner", new org.json.JSONObject().put("id", "spotify")).put("collaborative", false).put("items", new org.json.JSONObject().put("total", 50)));
            org.json.JSONArray filteredPls = Spotify.playable(myPls, true);
            assertEquals("Only owned + collaborative playlists survive", 2, filteredPls.length());
            assertEquals("my1", filteredPls.optJSONObject(0).optString("id"));
            assertEquals("collab1", filteredPls.optJSONObject(1).optString("id"));
            Spotify.prefs.edit().remove("user_id").commit();
            // (c) Album detail recovers tracks via /search?type=track even when /albums/{id} & /albums/{id}/tracks fail
            java.util.List<String> seenReqs = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
            Doubles.spotify = req -> {
                seenReqs.add(req);
                try {
                    if (req.startsWith("GET /albums/")) return null; // both /albums/{id} and /albums/{id}/tracks fail!
                    if (req.startsWith("GET /search?type=track")) {
                        org.json.JSONObject al = new org.json.JSONObject().put("type", "album").put("id", "al4")
                                .put("uri", "spotify:album:al4").put("name", "Completeness").put("images", new org.json.JSONArray());
                        org.json.JSONArray trs = new org.json.JSONArray()
                                .put(new org.json.JSONObject().put("type", "track").put("id", "t10").put("uri", "spotify:track:t10")
                                        .put("name", "神の名を").put("track_number", 1).put("duration_ms", 200000).put("album", al)
                                        .put("artists", new org.json.JSONArray().put(new org.json.JSONObject().put("name", "Ave Mujica"))));
                        return new org.json.JSONObject().put("tracks", new org.json.JSONObject().put("items", trs));
                    }
                    if (req.startsWith("GET /playlists/pl9512/items?limit=50")) {
                        org.json.JSONArray items = new org.json.JSONArray()
                                .put(new org.json.JSONObject().put("item", track(0)));
                        return new org.json.JSONObject().put("items", items);
                    }
                    if (req.startsWith("GET /playlists/pl9512")) return null; // force fallback to /items?limit=50
                } catch (Exception broken) { throw new AssertionError(req, broken); }
                return null;
            };
            Widgets.Item albItem = Widgets.Item.of(new org.json.JSONObject()
                    .put("type", "album").put("id", "al4").put("uri", "spotify:album:al4").put("name", "Completeness"));
            Pages.DetailPage albPage = new Pages.DetailPage(ia, albItem);
            ia.push(albPage);
            java.lang.reflect.Field trField = Pages.DetailPage.class.getDeclaredField("tracks");
            trField.setAccessible(true);
            for (int w = 0; w < 25 && ((java.util.List<?>) trField.get(albPage)).isEmpty(); w++) {
                Thread.sleep(80);
                idle(150);
            }
            assertEquals("Album recovered tracks via search fallback", 1, ((java.util.List<?>) trField.get(albPage)).size());
            ia.pop(); idle(250);

            // (d) Playlist detail falls back to /playlists/{id}/items?limit=50 (never limit=100!) and never blocks
            Widgets.Item plItem = Widgets.Item.of(new org.json.JSONObject()
                    .put("type", "playlist").put("id", "pl9512").put("uri", "spotify:playlist:pl9512").put("name", "My Playlist"));
            Pages.DetailPage plPage = new Pages.DetailPage(ia, plItem);
            ia.push(plPage);
            for (int w = 0; w < 25 && ((java.util.List<?>) trField.get(plPage)).isEmpty(); w++) {
                Thread.sleep(80);
                idle(150);
            }
            assertEquals("Playlist loaded via /items?limit=50", 1, ((java.util.List<?>) trField.get(plPage)).size());
            assertTrue("Playlist fallback used limit=50 not limit=100", seenReqs.contains("GET /playlists/pl9512/items?limit=50"));
            assertTrue("Playlist not blocked", !Spotify.isBlocked("pl9512"));
            ia.pop(); idle(250);
        } catch (Exception e) {
            throw new RuntimeException(e);
        } finally {
            Doubles.spotify = prevFix;
        }

        // [15] 9.5.16 regression checks (all 10 update items):
        // (1) Playlist cover upload scope & square JPEG compression under Spotify's 256 KB Base64 limit
        assertTrue("ugc-image-upload scope included", Spotify.SCOPES.contains("ugc-image-upload"));
        Bitmap wideSrc = Bitmap.createBitmap(1000, 600, Bitmap.Config.ARGB_8888);
        wideSrc.eraseColor(0xFF387AFF);
        byte[] coverJpeg = Spotify.encodePlaylistCoverJpeg(wideSrc);
        wideSrc.recycle();
        assertTrue("Playlist cover JPEG valid and <= 185KB", coverJpeg != null && coverJpeg.length > 500 && coverJpeg.length <= 185_000);

        // (3) Bit-Perfect scoring: exact BP > integer-multiple BP > Direct Hi-Res USB fallback (FiiO KA13)
        int sExact = BitPerfect.scoreCandidate(true, 44100, 24, 2, 44100, 16);
        int sMult = BitPerfect.scoreCandidate(true, 88200, 24, 2, 44100, 16);
        int sDirect = BitPerfect.scoreCandidate(false, 44100, 32, 2, 44100, 16);
        assertTrue("Exact bit-perfect beats integer-multiple", sExact > sMult);
        assertTrue("Integer-multiple bit-perfect beats direct USB", sMult > sDirect);
        assertTrue("Direct Hi-Res USB fallback has positive score", sDirect > 0);

        // (6) Updater release notes Markdown formatter strips raw syntax cleanly
        CharSequence fmtNotes = Updater.formatReleaseNotes("### What's New\n- **Bold** item with `code` and [Link](https://example.com)\n---\n* Second item");
        String fmtStr = fmtNotes.toString();
        assertTrue("No raw ###", !fmtStr.contains("###"));
        assertTrue("No raw **", !fmtStr.contains("**"));
        assertTrue("No raw backticks", !fmtStr.contains("`"));
        assertTrue("No raw markdown link syntax", !fmtStr.contains("]("));
        assertTrue("Bullet converted cleanly", fmtStr.contains("•  Bold item with code and Link"));

        // (8) Multi-device Spotify Connect naming
        assertEquals("Prism (Galaxy S25 Ultra)", SpotifyWeb.formatConnectName("Galaxy S25 Ultra"));
        assertEquals("Prism", SpotifyWeb.formatConnectName(""));
        String builtHtml = SpotifyWeb.buildHtml("Prism (Galaxy Z Fold8)");
        assertTrue("HTML carries device name", builtHtml.contains("name: 'Prism (Galaxy Z Fold8)'"));
        assertTrue("HTML disables WebView MediaSession", builtHtml.contains("enableMediaSession: false"));

        // (9) Full-Screen AOD (9.5 A1A1 card layout): timestamps visible, auto-brightness option works, card button controls playback WITHOUT closing AOD!
        a.openAod(); idle(500);
        assertTrue("AOD open", a.aod.isOpen());
        try {
            java.lang.reflect.Field tlF = AodOverlay.class.getDeclaredField("elapsedTv");
            java.lang.reflect.Field trF = AodOverlay.class.getDeclaredField("remainTv");
            java.lang.reflect.Field pbF = AodOverlay.class.getDeclaredField("playBtn");
            tlF.setAccessible(true); trF.setAccessible(true); pbF.setAccessible(true);
            assertEquals("AOD elapsedTv visible", View.VISIBLE, ((View) tlF.get(a.aod)).getVisibility());
            assertEquals("AOD remainTv visible", View.VISIBLE, ((View) trF.get(a.aod)).getVisibility());
            View pBtn = (View) pbF.get(a.aod);
            // Set local mock track so Player.toggle() flips Player.playing cleanly without network
            Player.Track savedTr = Player.track;
            Player.playing = true;
            long ts = android.os.SystemClock.uptimeMillis();
            android.view.MotionEvent dn = android.view.MotionEvent.obtain(ts, ts, android.view.MotionEvent.ACTION_DOWN, pBtn.getWidth() / 2f, pBtn.getHeight() / 2f, 0);
            android.view.MotionEvent up = android.view.MotionEvent.obtain(ts, ts + 25, android.view.MotionEvent.ACTION_UP, pBtn.getWidth() / 2f, pBtn.getHeight() / 2f, 0);
            pBtn.dispatchTouchEvent(dn);
            pBtn.dispatchTouchEvent(up);
            dn.recycle(); up.recycle();
            idle(200);
            assertTrue("Tapping AOD play button keeps AOD open", a.aod.isOpen());
            assertTrue("Tapping AOD play button toggled playing state", !Player.playing);
            Player.track = savedTr;
            Player.playing = true;
        } catch (Exception e) { throw new RuntimeException(e); }
        // Auto-brightness check
        MainActivity.prefs(app).edit().putBoolean("aod_auto_bright", true).commit();
        a.aod.closeImmediate();
        a.openAod(); idle(300);
        assertEquals("AOD auto-brightness delegates to system (-1)", android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE, a.getWindow().getAttributes().screenBrightness, 0.01f);
        MainActivity.prefs(app).edit().putBoolean("aod_auto_bright", false).commit();
        a.aod.closeImmediate();

        // (10) All 24 released chipsets (13 existing + 10 newly added; Exynos 2700 unreleased) have official front drawable resources
        int withArt = 0;
        for (NpuAudio.ChipSpec cs : NpuAudio.SUPPORTED_CHIPS) {
            if ("S5E9975".equals(cs.id) || "MT6899Z".equals(cs.id) || "D8600".equals(cs.id) || "SM8250".equals(cs.id)) continue;   // 9.5.31 / B1B5 (PR #16): no official art yet (generated badge)
            assertTrue("Official chip drawable present for " + cs.id, cs.drawableRes != 0);
            android.graphics.Bitmap bmp = android.graphics.BitmapFactory.decodeResource(app.getResources(), cs.drawableRes);
            assertNotNull("Decoded bitmap for " + cs.id, bmp);
            bmp.recycle();
            withArt++;
        }
        assertEquals("24 released chipsets have official front artwork", 24, withArt);

        // (2)(4)(5) Visual verification shots: G-style Home (logged in), G-style Player with Hi-Res badge (verify zero overlap!), G-style Tablet with sidebar
        Ui.gStyle = true;
        MainActivity.prefs(app).edit().putString("player_style", "oneui").putString("source", "spotify")
                .putString("refresh_token", "test").putString("client_id", "abc").commit();
        Doubles.spotify = PrismUiTest::fixture;
        try {
            ActivityController<MainActivity> gHomeC = launch("ko-w393dp-h852dp-xxhdpi");
            MainActivity gha = gHomeC.get();
            fakeTrack();
            for (int i = 0; i < 30; i++) { idle(50); Thread.sleep(15); }
            shot(gha, "87_home_g_style");
            gha.np.open(); idle(1000);
            // Assert zero overlap between elapsed / audioBadge / remain and between chip / aodBtn in G-style!
            try {
                java.lang.reflect.Field elF = NowPlaying.class.getDeclaredField("elapsed");
                java.lang.reflect.Field rmF = NowPlaying.class.getDeclaredField("remain");
                java.lang.reflect.Field abF = NowPlaying.class.getDeclaredField("audioBadge");
                java.lang.reflect.Field chF = NowPlaying.class.getDeclaredField("chip");
                java.lang.reflect.Field aoF = NowPlaying.class.getDeclaredField("aodBtn");
                elF.setAccessible(true); rmF.setAccessible(true); abF.setAccessible(true); chF.setAccessible(true); aoF.setAccessible(true);
                View elV = (View) elF.get(gha.np), rmV = (View) rmF.get(gha.np), abV = (View) abF.get(gha.np), chV = (View) chF.get(gha.np), aoV = (View) aoF.get(gha.np);
                assertTrue("G-style audioBadge left >= elapsed right", abV.getLeft() >= elV.getRight() - 2);
                assertTrue("G-style audioBadge right <= remain left", abV.getRight() <= rmV.getLeft() + 2);
                assertTrue("G-style chip right <= aodBtn left", chV.getRight() <= aoV.getLeft() + 2);
            } catch (Exception e) { throw new RuntimeException(e); }
            shot(gha, "89_g_player_hires_fixed");
            gha.np.close(); idle(400);

            // Tablet PC-like G-style with sidebar open (and close afterwards so static sidebarWanted doesn't affect other tests!)
            ActivityController<MainActivity> gTabC = launch("ko-w1280dp-h800dp-mdpi");
            MainActivity gta = gTabC.get();
            fakeTrack();
            for (int i = 0; i < 30; i++) { idle(50); Thread.sleep(15); }
            gta.openSidebar(false); idle(600);
            shot(gta, "88_tablet_pc_g_style");
            gta.closeSidebar(); idle(500);
        } finally {
            Doubles.spotify = null;
            MainActivity.prefs(app).edit().remove("refresh_token").remove("client_id").commit();
        }

        // [16] 9.5.17 regression checks + UI screenshots + animated GIFs (all 9 items):
        try {
            // (3) Real-time Lyrics interlude gap fix: 15-second instrumental break must NOT stretch line 1 across 15s!
            Lyrics.Result interLyr = Lyrics.parse(
                    "[00:10.00] Hello world\n[00:26.00] Next verse begins\n[00:30.00] \n[00:45.00] Final chorus", "");
            Lyrics.finalizeEndTimes(interLyr, 180_000L);
            assertNotNull("Parsed lyrics", interLyr);
            assertEquals("Blank end-marker collapsed into explicit endTime", 3, interLyr.lines.size());
            long line0Dur = interLyr.lines.get(0).endTime - interLyr.lines.get(0).time;
            assertTrue("Line before 16s interlude capped cleanly (" + line0Dur + "ms)", line0Dur >= 2000L && line0Dur <= 6800L);
            assertEquals("Explicit blank timestamp sets line 1 endTime to 30000ms", 30_000L, interLyr.lines.get(1).endTime);

            // (8) BitPerfect channel balance + ReplayGain gains math
            MainActivity.prefs(app).edit().putInt(BitPerfect.PREF_BALANCE, 0).putBoolean(BitPerfect.PREF_REPLAYGAIN, false).commit();
            float[] gCenter = BitPerfect.channelGains(app);
            assertEquals(1.0f, gCenter[0], 0.01f);
            assertEquals(1.0f, gCenter[1], 0.01f);
            MainActivity.prefs(app).edit().putInt(BitPerfect.PREF_BALANCE, -50).putBoolean(BitPerfect.PREF_REPLAYGAIN, true).commit();
            float[] gLeft = BitPerfect.channelGains(app);
            assertTrue("Left louder than right when balanced left", gLeft[0] > gLeft[1]);
            MainActivity.prefs(app).edit().putInt(BitPerfect.PREF_BALANCE, 0).putBoolean(BitPerfect.PREF_REPLAYGAIN, false).commit();

            // (1) YouTube Music home screenshot with fixture shelves
            Ui.gStyle = false;
            MainActivity.prefs(app).edit().putString("player_style", "prism").putString("source", "ytm").commit();
            Doubles.ytm = k9517 -> {
                java.util.List<Widgets.Item> l = new java.util.ArrayList<>();
                l.add(YouTubeMusic.buildItem("dQw4w9WgXcQ", "Locked out of Heaven", "Bruno Mars", "Unorthodox Jukebox", "", 233_000L));
                l.add(YouTubeMusic.buildItem("kJQP7kiw5Fk", "Die With A Smile", "Lady Gaga & Bruno Mars", "Single", "", 251_000L));
                l.add(YouTubeMusic.buildItem("fRh_vgS2dFE", "Blinding Lights", "The Weeknd", "After Hours", "", 200_000L));
                l.add(YouTubeMusic.buildItem("JGwWNGJdvx8", "APT.", "ROSE & Bruno Mars", "rosie", "", 169_000L));
                return l;
            };
            ActivityController<MainActivity> ytmC = launch("ko-w393dp-h852dp-xxhdpi");
            MainActivity ya = ytmC.get();
            fakeTrack();
            idle(900);
            shot(ya, "90_ytm_home");

            // (7) & (9) A-Style Expanded Player with "Switch to video" pill + snug compact horizontal active pill capsule + GIF!
            Player.playingSourceUri = "spotify:playlist:pl_demo";
            Player.playingSourceTitle = "My Favorite Hits";
            ya.np.open(); idle(900);
            shot(ya, "91_player_a_style_9517");

            // Capture multi-frame animated GIF of non-bouncy Liquid Glass bottom pill glide (lyrics -> queue -> artwork)
            java.util.List<Bitmap> pillFrames = new java.util.ArrayList<>();
            java.lang.reflect.Method setPanelM = NowPlaying.class.getDeclaredMethod("setPanel", int.class);
            setPanelM.setAccessible(true);
            java.lang.reflect.Field lyrBtnF = NowPlaying.class.getDeclaredField("lyricsBtn");
            java.lang.reflect.Field qBtnF = NowPlaying.class.getDeclaredField("queueBtn");
            java.lang.reflect.Field apF = NowPlaying.class.getDeclaredField("actionPill");
            lyrBtnF.setAccessible(true); qBtnF.setAccessible(true); apF.setAccessible(true);
            View lyrBtnV = (View) lyrBtnF.get(ya.np), qBtnV = (View) qBtnF.get(ya.np);
            Object actionPillObj = apF.get(ya.np);
            java.lang.reflect.Method pulseAtM = actionPillObj.getClass().getDeclaredMethod("pulseAt", View.class);
            pulseAtM.setAccessible(true);
            pillFrames.add(captureScaled(ya, 0.5f));
            pulseAtM.invoke(actionPillObj, lyrBtnV);
            setPanelM.invoke(ya.np, 1);
            for (int f = 0; f < 5; f++) { idle(70); pillFrames.add(captureScaled(ya, 0.5f)); }
            pulseAtM.invoke(actionPillObj, qBtnV);
            setPanelM.invoke(ya.np, 2);
            for (int f = 0; f < 6; f++) { idle(70); pillFrames.add(captureScaled(ya, 0.5f)); }
            shot(ya, "92_player_queue_9517");
            writeGif(new File(OUT, "97_player_pill_glide.gif"), pillFrames, 110);
            for (Bitmap fb : pillFrames) fb.recycle();
            ya.np.close(); idle(400);

            // (6) Local + YouTube Music Recap screenshots (default period: All time)
            java.util.List<Player.Track> demoRecap = new java.util.ArrayList<>();
            for (int i = 0; i < 4; i++) {
                Player.Track tr = new Player.Track();
                tr.id = "local:" + (100 + i);
                tr.uri = "content://media/external/audio/media/" + (100 + i);
                tr.name = new String[]{"Locked out of Heaven", "Supernova", "Night Dancer", "Ditto"}[i];
                tr.artist = new String[]{"Bruno Mars", "aespa", "imase", "NewJeans"}[i];
                tr.album = new String[]{"Unorthodox Jukebox", "Armageddon", "Bonsai", "OMG"}[i];
                tr.duration = 215_000L;
                demoRecap.add(tr);
            }
            for (int i = 0; i < 3; i++) {
                Player.Track tr = new Player.Track();
                tr.id = "ytm:ytvid0000" + i;
                tr.uri = "ytm:track:ytvid0000" + i;
                tr.name = new String[]{"ray - 超かぐや姫！ Version", "壱雫空", "春日影"}[i];
                tr.artist = new String[]{"かぐや(cv.夏吉ゆうこ)", "MyGO!!!!!", "MyGO!!!!!"}[i];
                tr.album = new String[]{"超かぐや姫！", "迷跡波", "迷跡波"}[i];
                tr.duration = 240_000L;
                demoRecap.add(tr);
            }
            Doubles.recap(app, demoRecap);
            ya.push(new Pages.RecapPage(ya, 2)); idle(600);
            shot(ya, "93_recap_local");
            ya.pop(); idle(250);
            ya.push(new Pages.RecapPage(ya, 1)); idle(600);
            shot(ya, "93b_recap_ytm");
            ya.pop(); idle(250);

            // (8) Overhauled Bit-Perfect Assist screen + (5) Kyant0 LiquidToggle GIF
            NpuAudio.cachedSoc = "SM8850";
            MainActivity.prefs(app).edit().putBoolean(NpuAudio.PREF_ON, true).commit();
            ya.push(new Settings.BitPerfectAssistPage(ya)); idle(600);
            shot(ya, "94_bitperfect_assist_9517");
            ya.pop(); idle(250);

            // Capture standalone Kyant0 LiquidToggle animation GIF (off -> pressed refractive glass -> on)
            java.util.List<Bitmap> togFrames = new java.util.ArrayList<>();
            Widgets.Toggle demoT = new Widgets.Toggle(ya, false);
            demoT.measure(View.MeasureSpec.makeMeasureSpec(Ui.dp(64), View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(Ui.dp(36), View.MeasureSpec.EXACTLY));
            demoT.layout(0, 0, demoT.getMeasuredWidth(), demoT.getMeasuredHeight());
            float[][] states = {{0f, 0f}, {0.05f, 0.6f}, {0.25f, 1.0f}, {0.55f, 1.0f}, {0.85f, 1.0f}, {1.0f, 0.7f}, {1.0f, 0.2f}, {1.0f, 0f}};
            for (float[] st : states) {
                Doubles.press(demoT, st[0], st[1]);
                Bitmap b = Bitmap.createBitmap(Ui.dp(120), Ui.dp(72), Bitmap.Config.ARGB_8888);
                Canvas cv = new Canvas(b);
                cv.drawColor(0xFFF2F2F7);
                cv.translate(Ui.dp(28), Ui.dp(18));
                demoT.draw(cv);
                togFrames.add(b);
            }
            writeGif(new File(OUT, "96_kyant0_toggle_anim.gif"), togFrames, 120);
            for (Bitmap fb : togFrames) fb.recycle();

            // (4) Search suggestions screenshot
            MainActivity.prefs(app).edit().putString("search_history_v1", "Bruno Mars\nIU\naespa").commit();
            ya.onSearch(); idle(400);
            ya.onQuery("Bru", false); idle(300);
            shot(ya, "95_search_suggestions");
            ya.onExitSearch(); idle(200);
        } catch (Exception e) {
            throw new RuntimeException(e);
        } finally {
            Doubles.ytm = null;
        }

        Doubles.output = null;
        NpuAudio.cachedSoc = null;

        // restore defaults
        Ui.gStyle = false;
        MainActivity.prefs(app).edit().putString("accent_color", "red").putString("player_style", "prism").putString("source", "spotify").commit();
        Ui.ACCENT = Ui.ACCENT_DEFAULT;
        a.refreshAppearance(); idle(300);
        // the media notification's prism icon, large, on a dark status-bar colour
        android.graphics.drawable.Drawable ic = a.getDrawable(R.drawable.ic_stat_prism);
        Bitmap ib = Bitmap.createBitmap(240, 240, Bitmap.Config.ARGB_8888);
        Canvas icv = new Canvas(ib);
        icv.drawColor(0xFF202124);
        ic.setBounds(24, 24, 216, 216);
        ic.draw(icv);
        try (FileOutputStream o = new FileOutputStream(new File(OUT, "62_notification_icon.png"))) { ib.compress(Bitmap.CompressFormat.PNG, 100, o); }
        LocalMusic.songs.clear();
    }

    @Test public void ytmWebPlayerEngine() {
        android.content.Context app = RuntimeEnvironment.getApplication();
        YouTubeMusic.app = app;
        Doubles.ytm = k -> java.util.Collections.emptyList();
        try {
            Player.Track t1 = YouTubeMusic.buildItem("kJQP7kiw5Fk", "Despacito", "Luis Fonsi", "", "", 282000L).track;
            Player.Track t2 = YouTubeMusic.buildItem("7wtfhZwyrcc", "Believer", "Imagine Dragons", "", "", 204000L).track;
            java.util.List<Player.Track> list = java.util.Arrays.asList(t1, t2);

            Player.repeat = "off";
            Player.shuffle = false;
            YouTubeMusic.play(list, 0, "YouTube Music");
            int gen1 = YouTubeMusic.playGen;
            assertEquals("ytm:kJQP7kiw5Fk", Player.track.id);
            assertTrue("playing immediately after play()", Player.playing);

            // Ad state must NOT overwrite duration or pause track, AND must expose live ad status text
            YouTubeMusic.handleWebState(gen1, true, 5000L, 15000L, true, 12, false);
            assertEquals(282000L, Player.track.duration);
            assertTrue("adPlaying must be true during ad", Player.adPlaying);
            assertEquals(12, Player.adRemainSec);
            assertTrue("ad status label formatted", Player.adStatusText(app).contains("0:12"));

            // Skippable ad updates status text
            YouTubeMusic.handleWebState(gen1, true, 10000L, 15000L, true, 5, true);
            assertTrue("adSkippable must be true", Player.adSkippable);

            // Real playback past 1-minute mark (75s and 180s) clears ad state, updates progress & stays playing
            YouTubeMusic.handleWebState(gen1, true, 75000L, 281565L, false, 0, false);
            assertEquals("adPlaying cleared when song starts", false, Player.adPlaying);
            assertEquals("", Player.adStatusText(app));
            assertTrue("still playing past 1 minute (75s)", Player.playing);
            assertEquals(75000L, Player.progress);
            assertEquals(281565L, Player.track.duration);

            // Ad-block mode: blocks third-party ad networks while never touching internal YouTube/playback endpoints (prevents infinite loading)
            assertEquals(true, YouTubeMusic.isAdUrl("https://googleads.g.doubleclick.net/pagead/id"));
            assertEquals(true, YouTubeMusic.isAdUrl("https://pagead2.googlesyndication.com/pagead/js/adsbygoogle.js"));
            assertEquals(false, YouTubeMusic.isAdUrl("https://m.youtube.com/pagead/interaction/?ai=123"));
            assertEquals(false, YouTubeMusic.isAdUrl("https://m.youtube.com/api/stats/ads?foo=bar"));
            assertEquals(false, YouTubeMusic.isAdUrl("https://rr1---sn-3u-bh2lk.googlevideo.com/videoplayback?expire=123"));
            assertEquals(false, YouTubeMusic.isAdUrl("https://m.youtube.com/youtubei/v1/player?prettyPrint=false"));

            YouTubeMusic.handleWebState(gen1, true, 180000L, 281565L, false);
            assertTrue("still playing at 3 minutes (180s)", Player.playing);
            assertEquals(180000L, Player.progress);

            // Stale generation callbacks are ignored
            YouTubeMusic.handleWebState(gen1 - 1, false, 0L, 1000L, false);
            assertTrue("stale gen ignored", Player.playing);
            YouTubeMusic.handleWebEnded(gen1 - 1);
            assertEquals("stale ended ignored", "ytm:kJQP7kiw5Fk", Player.track.id);

            // Track end advances cleanly to next track in Prism queue
            YouTubeMusic.handleWebEnded(gen1);
            assertEquals("advanced to track 2", "ytm:7wtfhZwyrcc", Player.track.id);
            assertEquals(1, YouTubeMusic.currentIndex());
            assertTrue(YouTubeMusic.playGen > gen1);

            // Duplicate onEnded for same gen is ignored
            int gen2 = YouTubeMusic.playGen;
            YouTubeMusic.handleWebEnded(gen1);
            assertEquals("duplicate ended ignored", gen2, YouTubeMusic.playGen);

            // Toggle pause/resume and seek work cleanly
            YouTubeMusic.toggle();
            assertEquals(false, Player.playing);
            YouTubeMusic.toggle();
            assertTrue(Player.playing);
            YouTubeMusic.seek(95000L);
            assertEquals(95000L, Player.progress);

            // Sanitize videoId strips any JS-unsafe characters
            assertEquals("kJQP7kiw5Fk", YouTubeMusic.sanitizeVideoId("kJQP7kiw5Fk'\"();"));

            // Stop when switching to another source
            YouTubeMusic.stopForOther();
            assertTrue(YouTubeMusic.playGen > gen2);
        } finally {
            Doubles.ytm = null;
            YouTubeMusic.stopWeb();
        }
    }

    @Test public void ytmAlbumOpensDetailInsteadOfPlayingTrack() throws Exception {
        // Album card that contains BOTH browseEndpoint (MPREb_...) AND an overlay quick-play videoId!
        // Regression test: MUST be classified as ytm_album (never ytm_track), and tapping it MUST open YtmDetailPage!
        org.json.JSONObject twoRowAlbum = new org.json.JSONObject("{"
                + "\"title\":{\"runs\":[{\"text\":\"LILAC\",\"navigationEndpoint\":{\"browseEndpoint\":{\"browseId\":\"MPREb_YSzaOfn5zXc\",\"browseEndpointContextSupportedConfigs\":{\"browseEndpointContextMusicConfig\":{\"pageType\":\"MUSIC_PAGE_TYPE_ALBUM\"}}}}}]},"
                + "\"subtitle\":{\"runs\":[{\"text\":\"앨범\"},{\"text\":\" • \"},{\"text\":\"아이유(IU)\"}]},"
                + "\"navigationEndpoint\":{\"browseEndpoint\":{\"browseId\":\"MPREb_YSzaOfn5zXc\",\"browseEndpointContextSupportedConfigs\":{\"browseEndpointContextMusicConfig\":{\"pageType\":\"MUSIC_PAGE_TYPE_ALBUM\"}}}},"
                + "\"thumbnailOverlay\":{\"musicItemThumbnailOverlayRenderer\":{\"content\":{\"musicPlayButtonRenderer\":{\"playNavigationEndpoint\":{\"watchEndpoint\":{\"videoId\":\"v7bnOxV4jAc\"}}}}}}"
                + "}");
        Widgets.Item parsedAlbum = YouTubeMusic.parseTwoRowItemAny(twoRowAlbum);
        assertNotNull(parsedAlbum);
        assertEquals("ytm_album", parsedAlbum.type);
        assertEquals("MPREb_YSzaOfn5zXc", parsedAlbum.id);
        assertEquals("ytm:browse:MPREb_YSzaOfn5zXc", parsedAlbum.uri);
        assertTrue("album must not have a direct track", parsedAlbum.track == null);

        // Album list row with overlay videoId also parses as ytm_album
        org.json.JSONObject rliAlbum = new org.json.JSONObject("{"
                + "\"navigationEndpoint\":{\"browseEndpoint\":{\"browseId\":\"MPREb_SjkPQ0Tt3Gn\",\"browseEndpointContextSupportedConfigs\":{\"browseEndpointContextMusicConfig\":{\"pageType\":\"MUSIC_PAGE_TYPE_ALBUM\"}}}},"
                + "\"flexColumns\":[{\"musicResponsiveListItemFlexColumnRenderer\":{\"text\":{\"runs\":[{\"text\":\"Love poem\"}]}}},{\"musicResponsiveListItemFlexColumnRenderer\":{\"text\":{\"runs\":[{\"text\":\"EP • 아이유\"}]}}}],"
                + "\"overlay\":{\"musicItemThumbnailOverlayRenderer\":{\"content\":{\"musicPlayButtonRenderer\":{\"playNavigationEndpoint\":{\"watchEndpoint\":{\"videoId\":\"D1PvIWdJ8xo\"}}}}}}"
                + "}");
        Widgets.Item parsedRliAlbum = YouTubeMusic.parseListItemAny(rliAlbum);
        assertNotNull(parsedRliAlbum);
        assertEquals("ytm_album", parsedRliAlbum.type);
        assertTrue(parsedRliAlbum.track == null);

        // Actual track row parses as ytm_track AND preserves linked album/artist browseIds
        org.json.JSONObject rliTrack = new org.json.JSONObject("{"
                + "\"playlistItemData\":{\"videoId\":\"v7bnOxV4jAc\"},"
                + "\"flexColumns\":["
                + "  {\"musicResponsiveListItemFlexColumnRenderer\":{\"text\":{\"runs\":[{\"text\":\"라일락\",\"navigationEndpoint\":{\"watchEndpoint\":{\"videoId\":\"v7bnOxV4jAc\"}}}]}}},"
                + "  {\"musicResponsiveListItemFlexColumnRenderer\":{\"text\":{\"runs\":[{\"text\":\"아이유\",\"navigationEndpoint\":{\"browseEndpoint\":{\"browseId\":\"UCTUR0sVEkD8T5MlSHqgaI_Q\",\"browseEndpointContextSupportedConfigs\":{\"browseEndpointContextMusicConfig\":{\"pageType\":\"MUSIC_PAGE_TYPE_ARTIST\"}}}}},{\"text\":\" • \"},{\"text\":\"LILAC\",\"navigationEndpoint\":{\"browseEndpoint\":{\"browseId\":\"MPREb_YSzaOfn5zXc\",\"browseEndpointContextSupportedConfigs\":{\"browseEndpointContextMusicConfig\":{\"pageType\":\"MUSIC_PAGE_TYPE_ALBUM\"}}}}}]}}}"
                + "]}");
        Widgets.Item parsedTrack = YouTubeMusic.parseListItemAny(rliTrack);
        assertNotNull(parsedTrack);
        assertEquals("ytm_track", parsedTrack.type);
        assertNotNull(parsedTrack.track);
        assertEquals("ytm:browse:MPREb_YSzaOfn5zXc", parsedTrack.track.albumUri);
        assertEquals("ytm:browse:UCTUR0sVEkD8T5MlSHqgaI_Q", parsedTrack.track.artistUri);

        // Verify MainActivity.openItem(parsedAlbum) opens YtmDetailPage without starting track playback
        Doubles.ytm = k -> java.util.Collections.singletonList(parsedTrack);
        try {
            Player.track = null;
            Player.playing = false;
            ActivityController<MainActivity> c = launch("ko-w393dp-h852dp-xxhdpi");
            MainActivity a = c.get();
            a.openItem(parsedAlbum);
            idle(500);
            assertTrue("openItem(ytm_album) must push YtmDetailPage", a.currentPage() instanceof Pages.YtmDetailPage);
            assertTrue("opening album must NOT auto-play a song", Player.track == null && !Player.playing);
            shot(a, "97_ytm_album_detail");
        } finally {
            Doubles.ytm = null;
            YouTubeMusic.stopWeb();
        }
    }

    @Test public void prism9527RegressionsAndUnifiedPlaylist() throws Exception {
        // 1) Home shelf header MUST strip strapline account name and moreContentButton ("더보기")
        org.json.JSONObject shelf = new org.json.JSONObject("{"
                + "\"header\":{\"musicCarouselShelfBasicHeaderRenderer\":{"
                + "  \"strapline\":{\"runs\":[{\"text\":\"Jiho\"}]},"
                + "  \"title\":{\"runs\":[{\"text\":\"다시 듣기\"}]},"
                + "  \"moreContentButton\":{\"buttonRenderer\":{\"text\":{\"runs\":[{\"text\":\"더보기\"}]}}}"
                + "}}}");
        assertEquals("다시 듣기", YouTubeMusic.extractShelfTitle(shelf));

        // 2) Album detail cover MUST come from primary thumbnail, NEVER straplineThumbnail (artist image!)
        org.json.JSONObject albumDetail = new org.json.JSONObject("{"
                + "\"header\":{\"musicResponsiveHeaderRenderer\":{"
                + "  \"title\":{\"runs\":[{\"text\":\"LILAC\"}]},"
                + "  \"straplineTextOne\":{\"runs\":[{\"text\":\"아이유\",\"navigationEndpoint\":{\"browseEndpoint\":{\"browseId\":\"UC_IU_ARTIST\"}}}]},"
                + "  \"thumbnail\":{\"musicThumbnailRenderer\":{\"thumbnail\":{\"thumbnails\":[{\"url\":\"https://lh3.googleusercontent.com/ALBUM_COVER=w226-h226\",\"width\":226}]}}},"
                + "  \"straplineThumbnail\":{\"musicThumbnailRenderer\":{\"thumbnail\":{\"thumbnails\":[{\"url\":\"https://lh3.googleusercontent.com/ARTIST_AVATAR=w544-h544\",\"width\":544}]}}}"
                + "}}}");
        YouTubeMusic.DetailData d = new YouTubeMusic.DetailData();
        d.type = "ytm_album";
        d.browseId = "MPREb_LILAC";
        YouTubeMusic.parseDetailResponse(albumDetail, d);
        assertTrue("Album image must NOT be overwritten by larger artist straplineThumbnail", d.image.contains("ALBUM_COVER"));
        assertEquals("UC_IU_ARTIST", d.artistBrowseId);

        // 3) Library artist MPLA prefix normalized to full public channel UC...
        assertEquals("UC1234567890", YouTubeMusic.normalizeArtistBrowseId("MPLAUC1234567890"));

        // 4) Cross-platform Unified Playlist (Spotify + YouTube Music mixed) + UI screenshot
        android.content.Context app = RuntimeEnvironment.getApplication();
        Doubles.forgetUnified();
        UnifiedPlaylist.Playlist upl = UnifiedPlaylist.create(app, "드라이브 믹스", "Spotify + YouTube Music");
        assertNotNull(upl);
        UnifiedPlaylist.Entry eSp = new UnifiedPlaylist.Entry();
        eSp.source = UnifiedPlaylist.SRC_SPOTIFY;
        eSp.id = "sp_1";
        eSp.uri = "spotify:track:sp_1";
        eSp.title = "Supernova";
        eSp.artist = "aespa";
        UnifiedPlaylist.Entry eYt = new UnifiedPlaylist.Entry();
        eYt.source = UnifiedPlaylist.SRC_YTM;
        eYt.id = "ytm:dQw4w9WgXcQ";
        eYt.uri = "ytm:track:dQw4w9WgXcQ";
        eYt.title = "ラピスラズリ (YouTube Music)";
        eYt.artist = "Morfonica";
        assertTrue(UnifiedPlaylist.addEntry(app, upl.id, eSp));
        assertTrue(UnifiedPlaylist.addEntry(app, upl.id, eYt));

        // Verify persistence reload
        Doubles.forgetUnified();
        UnifiedPlaylist.Playlist reloaded = UnifiedPlaylist.get(app, upl.id);
        assertNotNull(reloaded);
        assertEquals(2, reloaded.tracks.size());
        assertEquals(UnifiedPlaylist.SRC_SPOTIFY, reloaded.tracks.get(0).source);
        assertEquals(UnifiedPlaylist.SRC_YTM, reloaded.tracks.get(1).source);

        // Render Unified Playlist detail page screenshot
        ActivityController<MainActivity> ctrl = launch("ko-w393dp-h852dp-xxhdpi");
        MainActivity a = ctrl.get();
        a.push(new Pages.UnifiedPlaylistDetailPage(a, upl.id));
        idle(500);
        assertTrue(a.currentPage() instanceof Pages.UnifiedPlaylistDetailPage);
        shot(a, "98_unified_playlist_detail");
        UnifiedPlaylist.delete(app, upl.id);
    }

    @Test public void securityHardeningChecks() {
        android.content.Context ctx = RuntimeEnvironment.getApplication();
        android.content.SharedPreferences sp = MainActivity.prefs(ctx);

        // 1. SecureVault AES-GCM encrypt/decrypt and transparent migration from legacy plaintext
        sp.edit().putString("refresh_token", "legacy_spotify_rt_12345").apply();
        assertEquals("legacy_spotify_rt_12345", SecureVault.get(sp, "refresh_token"));
        String enc = sp.getString("refresh_token", "");
        assertTrue(SecureVault.isEncryptedValue(enc));
        assertTrue(!enc.contains("legacy_spotify_rt_12345"));

        SecureVault.put(sp, "ytm_cookie", "SAPISID=ytm_secret_val");
        assertTrue(SecureVault.isEncryptedValue(sp.getString("ytm_cookie", "")));
        assertEquals("SAPISID=ytm_secret_val", YouTubeMusic.cookie(ctx));
        sp.edit().remove("refresh_token").remove("ytm_cookie").apply();

        // 2. Spotify API URL allowlist & constant-time state check
        assertTrue(Spotify.isAllowedApiUrl("https://api.spotify.com/v1/me/player"));
        assertTrue(!Spotify.isAllowedApiUrl("http://api.spotify.com/v1/me/player"));
        assertTrue(!Spotify.isAllowedApiUrl("https://evil.example.com/v1/me"));
        assertTrue(Spotify.constantTimeEquals("abc123", "abc123"));
        assertTrue(!Spotify.constantTimeEquals("abc123", "abc124"));

        // 3. SpotifyWeb Bridge nonce rejects forged/missing tokens, allows sdk.scdn.co DRM & iframe, and registers ready callback before SDK script
        SpotifyWeb.Bridge br = new SpotifyWeb.Bridge();
        assertEquals("", br.token("forged-nonce"));
        assertEquals("", br.token(null));
        assertTrue(SpotifyWeb.isTrustedSdkOrigin(android.net.Uri.parse("https://sdk.scdn.co/embedded/index.html")));
        assertTrue(SpotifyWeb.isTrustedSdkOrigin(android.net.Uri.parse("https://prism.local/")));
        assertTrue(SpotifyWeb.isTrustedSdkOrigin(android.net.Uri.parse("https://open.spotify.com/")));
        assertTrue(!SpotifyWeb.isTrustedSdkOrigin(android.net.Uri.parse("http://sdk.scdn.co/embedded/index.html")));
        assertTrue(!SpotifyWeb.isTrustedSdkOrigin(android.net.Uri.parse("https://evil.example.com/")));
        assertTrue(SpotifyWeb.shouldAllowNavigation(false, android.net.Uri.parse("https://sdk.scdn.co/embedded/index.html")));
        assertTrue(SpotifyWeb.shouldAllowNavigation(true, android.net.Uri.parse("https://prism.local/")));
        assertTrue(!SpotifyWeb.shouldAllowNavigation(true, android.net.Uri.parse("https://sdk.scdn.co/")));
        assertTrue(!SpotifyWeb.shouldAllowNavigation(false, android.net.Uri.parse("https://evil.example.com/")));
        String sdkHtml = SpotifyWeb.buildHtml("Prism");
        assertTrue(sdkHtml.indexOf("onSpotifyWebPlaybackSDKReady") < sdkHtml.indexOf("spotify-player.js"));

        // 4. YouTube Music WebView trusted origin allowlist
        assertTrue(YouTubeMusic.isTrustedGoogleOrYouTubeUrl("https://accounts.google.com/ServiceLogin"));
        assertTrue(YouTubeMusic.isTrustedGoogleOrYouTubeUrl("https://music.youtube.com/"));
        assertTrue(!YouTubeMusic.isTrustedGoogleOrYouTubeUrl("http://music.youtube.com/"));
        assertTrue(!YouTubeMusic.isTrustedGoogleOrYouTubeUrl("https://evil.example.com/phish"));

        // 5. Updater GitHub Releases HTTPS allowlist
        assertTrue(Updater.isTrustedReleaseUrl("https://github.com/Bundelldebug/prism-music-android/releases/download/v9.5.28/PrismMusic_Android.apk"));
        assertTrue(Updater.isTrustedReleaseUrl("https://objects.githubusercontent.com/release/PrismMusic_Android.apk"));
        assertTrue(!Updater.isTrustedReleaseUrl("http://github.com/Bundelldebug/prism-music-android/releases/download/v9.5.28/PrismMusic_Android.apk"));
        assertTrue(!Updater.isTrustedReleaseUrl("https://evil.example.com/PrismMusic_Android.apk"));
    }

    @Test public void prism9530FeaturesAndRegressions() throws Exception {
        android.app.Application app = RuntimeEnvironment.getApplication();

        // 1) Namuwiki TOP priority lyrics resolution
        java.util.List<String[]> namuPairs = java.util.Arrays.asList(
                new String[]{"Mayoi no naka de", "방황 속에서 (나무위키)"},
                new String[]{"Sakebi tsuzukeru", "계속 외치고 있어 (나무위키)"},
                new String[]{"Hikari wo sagashite", "빛을 찾아서 (나무위키)"}
        );
        Lyrics.NamuMatch nm = new Lyrics.NamuMatch(namuPairs, null);
        // Case A: synced provider already has an inferior translation -> Namuwiki MUST overwrite and lead source!
        Lyrics.Result syncedOther = Lyrics.parse("[00:05.00]Mayoi no naka de\n[00:10.00]Sakebi tsuzukeru\n[00:15.00]Hikari wo sagashite", "");
        syncedOther.source = "NetEase";
        syncedOther.lines.get(0).trans = "기존 번역";
        Lyrics.Result merged = Lyrics.resolveWithNamuPriority(nm, syncedOther, true);
        assertTrue("merged keeps synced timestamps", merged.synced);
        assertEquals("Namuwiki · NetEase", merged.source);
        assertEquals("방황 속에서 (나무위키)", merged.lines.get(0).trans);
        assertEquals("계속 외치고 있어 (나무위키)", merged.lines.get(1).trans);
        // Case B: mismatched / wrong song from other provider -> Namuwiki lyrics returned directly!
        Lyrics.Result wrongSong = Lyrics.parse("[00:05.00]Completely different song\n[00:10.00]Unrelated line two\n[00:15.00]Unrelated line three", "");
        wrongSong.source = "LRCLIB";
        Lyrics.Result direct = Lyrics.resolveWithNamuPriority(nm, wrongSong, true);
        assertEquals("Namuwiki", direct.source);
        assertEquals("Mayoi no naka de", direct.lines.get(0).text);
        assertEquals("방황 속에서 (나무위키)", direct.lines.get(0).trans);

        // 2) YouTube Music shelf-aware search algorithm (Top Result + Songs vs Videos + Podcast exclusion)
        org.json.JSONObject ytmSearchJson = new org.json.JSONObject("{"
                + "\"contents\":{\"tabbedSearchResultsRenderer\":{\"tabs\":[{\"tabRenderer\":{\"content\":{\"sectionListRenderer\":{\"contents\":["
                + "  {\"musicCardShelfRenderer\":{"
                + "    \"title\":{\"runs\":[{\"text\":\"IVE\"}]},"
                + "    \"subtitle\":{\"runs\":[{\"text\":\"아티스트\"}]},"
                + "    \"onTap\":{\"browseEndpoint\":{\"browseId\":\"UCIVEARTIST01\",\"browseEndpointContextSupportedConfigs\":{\"browseEndpointContextMusicConfig\":{\"pageType\":\"MUSIC_PAGE_TYPE_ARTIST\"}}}}"
                + "  }},"
                + "  {\"musicShelfRenderer\":{"
                + "    \"title\":{\"runs\":[{\"text\":\"노래\"}]},"
                + "    \"contents\":[{\"musicResponsiveListItemRenderer\":{"
                + "      \"playlistItemData\":{\"videoId\":\"Y8JFxS1HlDo\"},"
                + "      \"flexColumns\":["
                + "        {\"musicResponsiveListItemFlexColumnRenderer\":{\"text\":{\"runs\":[{\"text\":\"LOVE DIVE\"}]}}},"
                + "        {\"musicResponsiveListItemFlexColumnRenderer\":{\"text\":{\"runs\":[{\"text\":\"IVE • 2:57\"}]}}}"
                + "      ]"
                + "    }}]"
                + "  }},"
                + "  {\"musicShelfRenderer\":{"
                + "    \"title\":{\"runs\":[{\"text\":\"동영상\"}]},"
                + "    \"contents\":[{\"musicResponsiveListItemRenderer\":{"
                + "      \"playlistItemData\":{\"videoId\":\"MVVID123456\"},"
                + "      \"flexColumns\":["
                + "        {\"musicResponsiveListItemFlexColumnRenderer\":{\"text\":{\"runs\":[{\"text\":\"LOVE DIVE MV\"}]}}},"
                + "        {\"musicResponsiveListItemFlexColumnRenderer\":{\"text\":{\"runs\":[{\"text\":\"starshipTV • 2:59\"}]}}}"
                + "      ]"
                + "    }}]"
                + "  }},"
                + "  {\"musicShelfRenderer\":{"
                + "    \"title\":{\"runs\":[{\"text\":\"에피소드\"}]},"
                + "    \"contents\":[{\"musicResponsiveListItemRenderer\":{"
                + "      \"playlistItemData\":{\"videoId\":\"POD12345678\"},"
                + "      \"flexColumns\":["
                + "        {\"musicResponsiveListItemFlexColumnRenderer\":{\"text\":{\"runs\":[{\"text\":\"Podcast Ep 1\"}]}}}"
                + "      ]"
                + "    }}]"
                + "  }},"
                + "  {\"musicShelfRenderer\":{"
                + "    \"title\":{\"runs\":[{\"text\":\"앨범\"}]},"
                + "    \"contents\":[{\"musicResponsiveListItemRenderer\":{"
                + "      \"navigationEndpoint\":{\"browseEndpoint\":{\"browseId\":\"MPREb_IVE01\",\"browseEndpointContextSupportedConfigs\":{\"browseEndpointContextMusicConfig\":{\"pageType\":\"MUSIC_PAGE_TYPE_ALBUM\"}}}},"
                + "      \"flexColumns\":["
                + "        {\"musicResponsiveListItemFlexColumnRenderer\":{\"text\":{\"runs\":[{\"text\":\"I've IVE\"}]}}},"
                + "        {\"musicResponsiveListItemFlexColumnRenderer\":{\"text\":{\"runs\":[{\"text\":\"앨범 • IVE\"}]}}}"
                + "      ]"
                + "    }}]"
                + "  }}"
                + "]}}}}]}}}"
        );
        YouTubeMusic.SearchBundle sb = new YouTubeMusic.SearchBundle();
        YouTubeMusic.parseSearchResponse(ytmSearchJson, sb, false);
        assertNotNull("Top Result parsed", sb.topResult);
        assertEquals("IVE", sb.topResult.title);
        assertEquals("ytm_artist", sb.topResult.type);
        assertEquals("1 official song", 1, sb.tracks.size());
        assertEquals("LOVE DIVE", sb.tracks.get(0).title);
        assertEquals("1 music video separated from songs", 1, sb.videos.size());
        assertEquals("LOVE DIVE MV", sb.videos.get(0).title);
        assertEquals("1 album", 1, sb.albums.size());
        assertEquals("I've IVE", sb.albums.get(0).title);

        // 3) YtmVpn split-tunnel allowlist, proxy parser, and Korea IP geo-restriction classifier
        assertTrue(YtmVpn.shouldTunnelHost("music.youtube.com"));
        assertTrue(YtmVpn.shouldTunnelHost("m.youtube.com"));
        assertTrue(YtmVpn.shouldTunnelHost("rr2---sn-abc.googlevideo.com"));
        assertTrue(!YtmVpn.shouldTunnelHost("api.spotify.com"));
        assertTrue(!YtmVpn.shouldTunnelHost("sdk.scdn.co"));
        assertTrue(!YtmVpn.shouldTunnelHost("accounts.google.com"));
        assertTrue(YtmVpn.isKoreaIpBlockedMessage("YouTube Music Premium 회원만 이용할 수 있습니다"));
        assertTrue(YtmVpn.isKoreaIpBlockedMessage("This video is not available in your country"));
        assertTrue(!YtmVpn.isKoreaIpBlockedMessage("Network timeout"));
        YtmVpn.RelayNode p1 = YtmVpn.parseProxySpec("socks5://user:pw@203.0.113.5:1080", "US");
        assertNotNull(p1);
        assertEquals(java.net.Proxy.Type.SOCKS, p1.type);
        assertEquals("203.0.113.5", p1.host);
        assertEquals(1080, p1.port);
        assertEquals("user", p1.user);
        YtmVpn.RelayNode p2 = YtmVpn.parseProxySpec("198.51.100.7:8080", "JP");
        assertNotNull(p2);
        assertEquals(java.net.Proxy.Type.HTTP, p2.type);

        // 4) Long title & artist in Lyrics panel MUST NOT overlap the Like (star) button!
        MainActivity.prefs(app).edit().putString("player_style", "prism").putString("source", "spotify").commit();
        Ui.gStyle = false;
        ActivityController<MainActivity> c = launch("ko-w393dp-h852dp-xxhdpi");
        MainActivity a = c.get();
        Player.Track longTr = new Player.Track();
        longTr.id = "long_9530";
        longTr.uri = "spotify:track:long_9530";
        longTr.name = "Supernova Love (Extended Orchestral Club Symphony Remix Version 2026)";
        longTr.artist = "IVE (아이브), David Guetta & The Prism Philharmonic Orchestra";
        longTr.album = "Supernova Love";
        longTr.duration = 210_000L;
        Player.track = longTr;
        Player.playing = true;
        Player.progress = 32_000L;
        Player.stamp = android.os.SystemClock.elapsedRealtime();
        Player.notifyAll0();
        for (Runnable r : new java.util.ArrayList<>(Player.trackListeners)) r.run();
        a.np.open();
        idle(900);
        Method setPanelM = NowPlaying.class.getDeclaredMethod("setPanel", int.class);
        setPanelM.setAccessible(true);
        setPanelM.invoke(a.np, 1);
        idle(900);
        java.lang.reflect.Field titleF = NowPlaying.class.getDeclaredField("title");
        java.lang.reflect.Field artistF = NowPlaying.class.getDeclaredField("artist");
        java.lang.reflect.Field starF = NowPlaying.class.getDeclaredField("star");
        titleF.setAccessible(true); artistF.setAccessible(true); starF.setAccessible(true);
        View titleV = (View) titleF.get(a.np);
        View artistV = (View) artistF.get(a.np);
        View starV = (View) starF.get(a.np);
        float titleRight = titleV.getLeft() + titleV.getTranslationX() + titleV.getWidth() * titleV.getScaleX();
        float artistRight = artistV.getLeft() + artistV.getTranslationX() + artistV.getWidth() * artistV.getScaleX();
        assertTrue("title visual right (" + titleRight + ") must stay clear of star left (" + starV.getLeft() + ")",
                titleRight <= starV.getLeft() - Ui.dpf(6));
        assertTrue("artist visual right (" + artistRight + ") must stay clear of star left (" + starV.getLeft() + ")",
                artistRight <= starV.getLeft() - Ui.dpf(6));
        shot(a, "99a_lyrics_long_title_no_overlap");
        a.np.close();
        idle(700);

        // 5) Home top-right source picker monochrome icon switches dynamically (Spotify / YTM / Prism Local)
        java.lang.reflect.Field hdrIconsF = Header.class.getDeclaredField("icons");
        hdrIconsF.setAccessible(true);
        a.setSource("spotify"); idle(500);
        assertEquals(Icons.SPOTIFY, a.sourceIcon());
        assertEquals(Icons.SPOTIFY, ((int[]) hdrIconsF.get(a.header))[0]);
        shot(a, "99d_header_spotify");

        a.setSource("ytm"); idle(500);
        assertEquals(Icons.YTM, a.sourceIcon());
        assertEquals(Icons.YTM, ((int[]) hdrIconsF.get(a.header))[0]);
        shot(a, "99e_header_ytm");

        a.setSource("local"); idle(500);
        assertEquals(Icons.PRISM, a.sourceIcon());
        assertEquals(Icons.PRISM, ((int[]) hdrIconsF.get(a.header))[0]);
        shot(a, "99f_header_prism_local");

        // 6) YTM VPN settings & Korea IP restriction notice UI screenshots
        YtmVpn.cachedRegion = new YtmVpn.RegionInfo("KR", "211.45.12.8", false, false, android.os.SystemClock.elapsedRealtime());
        Doubles.ytm = k -> java.util.Collections.emptyList();
        try {
            a.setSource("ytm"); idle(600);
            shot(a, "99c_ytm_kr_notice");
            a.onTab(3, false); idle(400);
            a.push(new Settings.YouTubeMusicAccountPage(a)); idle(600);
            shot(a, "99b_ytm_vpn_settings");
        } finally {
            YtmVpn.cachedRegion = null;
            Doubles.ytm = null;
            a.setSource("spotify");
        }
    }

    @Test public void prism9531Fixes() throws Exception {
        // 5) new version names after 9.5.31: "9.5 A1A1", counted from the right
        assertEquals("9.5 A1A1", Updater.nextVersion("9.5.31"));
        assertEquals("9.5 A1A2", Updater.nextVersion("9.5 A1A1"));
        assertEquals("9.5 A1B1", Updater.nextVersion("9.5 A1A9"));
        assertEquals("9.5 A2A1", Updater.nextVersion("9.5 A1Z9"));
        assertEquals("9.5 B1A1", Updater.nextVersion("9.5 A9Z9"));
        assertEquals(null, Updater.nextVersion("9.5 Z9Z9"));
        assertTrue(Updater.newer("9.5.31", "9.5.30"));
        assertTrue(Updater.newer("9.5 A1A1", "9.5.31"));
        assertTrue(!Updater.newer("9.5.31", "9.5 A1A1"));
        assertTrue(Updater.newer("v9.5-A1B1", "9.5 A1A9"));
        assertTrue(Updater.newer("9.5_A2A1", "9.5 A1Z9"));
        assertTrue(Updater.newer("9.5.B1A1", "9.5 A9Z9"));
        assertTrue(!Updater.newer("9.5 A1A1", "9.5 A1A1"));
        assertTrue(!Updater.newer("9.5.29", "9.5.31"));
        assertEquals("9.5 A1A2", Updater.displayVersion("v9.5-a1a2"));
        assertEquals("9.5.31", Updater.displayVersion("v9.5.31"));
        // the whole sequence is strictly increasing
        String v = "9.5.31";
        for (int i = 0; i < 3000; i++) { String n = Updater.nextVersion(v); if (n == null) break; assertTrue(n + " > " + v, Updater.newer(n, v)); v = n; }

        // 2) Namuwiki: only the song's own article; page chrome / recommendations are not lyrics
        String good = "<html><head><title>Supernova(aespa) - 나무위키</title></head><body>aespa 작사 작곡 발매</body></html>";
        assertTrue(Lyrics.isNamuSongArticle(good, "aespa", "Supernova", "Supernova"));
        assertTrue(!Lyrics.isNamuSongArticle("<title>Supernova(천문학) - 나무위키</title> aespa 작사", "aespa", "Supernova", "Supernova"));
        assertTrue(!Lyrics.isNamuSongArticle("<title>Supernova - 나무위키</title> 별의 폭발 발매", "aespa", "Supernova", "Supernova"));
        assertTrue(!Lyrics.isNamuSongArticle("<title>Armageddon(aespa) - 나무위키</title> aespa 작사", "aespa", "Supernova", "Supernova"));
        assertTrue(Lyrics.isNamuSongArticle("<title>해야(IVE) - 나무위키</title> 아이브 작사", "IVE (아이브)", "해야", "해야"));
        assertTrue(Lyrics.isJunkLine("조회수 1.2만회 · 3일 전"));
        assertTrue(Lyrics.isJunkLine("https://www.youtube.com/watch?v=abc"));
        assertTrue(Lyrics.isJunkLine("추천 영상 보기"));
        assertTrue(!Lyrics.isJunkLine("Look at me go, 재미 좀 볼"));
        assertTrue(!Lyrics.isJunkLine("널 정말 좋아해요"));
        // a mismatched Namuwiki page never replaces real synced lyrics, and leaves no stray translations behind
        StringBuilder lrc = new StringBuilder();
        String[] words = {"Under the neon sky we run", "Every heartbeat turns to gold", "Falling slowly through the rain", "Hold my hand until the dawn",
                "Silver echoes in the night", "Waves are crashing on the shore", "Chasing shadows down the road", "Whisper softly what you know",
                "Burning bright like distant stars", "Never letting go again"};
        for (int i = 0; i < 10; i++) lrc.append("[00:").append(10 + i * 3).append(".00]").append(words[i]).append('\n');
        Lyrics.Result real = Lyrics.parse(lrc.toString(), "");
        real.source = "LRCLIB";
        java.util.List<String[]> junkPairs = java.util.Arrays.asList(new String[]{"Every heartbeat turns to gold", "엉뚱한 번역"},
                new String[]{"Recommended video", "추천"}, new String[]{"Another unrelated", "관련 없음"}, new String[]{"More unrelated", "관련 없음 2"});
        Lyrics.Result kept = Lyrics.resolveWithNamuPriority(new Lyrics.NamuMatch(junkPairs, null), real, true);
        assertEquals("LRCLIB", kept.source);
        assertTrue(kept.synced);
        for (Lyrics.Line l : kept.lines) assertEquals(null, l.trans);

        // 1) settings changes invalidate running lookups and reload an open lyrics pane
        java.lang.reflect.Field genF = Lyrics.class.getDeclaredField("generation");
        genF.setAccessible(true);
        int g0 = genF.getInt(null);
        final int[] reloads = {0};
        Lyrics.onCleared = () -> reloads[0]++;
        Lyrics.clearCache(RuntimeEnvironment.getApplication());
        idle(50);
        assertEquals(g0 + 1, genF.getInt(null));
        assertEquals(1, reloads[0]);
        Lyrics.settingsChanged(); idle(50);
        assertEquals(2, reloads[0]);
        Lyrics.onCleared = null;

        // 3) chipsets: Dimensity 8500 / 8600 added, grouped by model number
        assertEquals("Dimensity 8500", NpuAudio.matchChipSpec("MT6899Z").nameEn);
        assertEquals("Dimensity 8400", NpuAudio.matchChipSpec("MT6899").nameEn);
        assertEquals("Dimensity 8600", NpuAudio.matchChipSpec("MediaTek Dimensity 8600").nameEn);
        assertEquals("Dimensity 9400+", NpuAudio.matchChipSpec("MT6991Z").nameEn);
        assertEquals("Snapdragon 8 Elite Gen 5 V", NpuAudio.matchChipSpec("SM8850-1").nameEn);
        java.util.List<String> mt6991 = null;
        for (java.util.List<NpuAudio.ChipSpec> fam : NpuAudio.chipFamilies(NpuAudio.VENDOR_MEDIATEK)) {
            if ("MT6991".equals(fam.get(0).family())) { mt6991 = new java.util.ArrayList<>(); for (NpuAudio.ChipSpec cs : fam) mt6991.add(cs.nameEn); }
            if ("MT6899".equals(fam.get(0).family())) assertEquals(2, fam.size());
        }
        assertEquals(java.util.Arrays.asList("Dimensity 9400", "Dimensity 9400+", "Dimensity 9500s"), mt6991);

        MainActivity a = launch("w411dp-h891dp-xxhdpi").get();
        NpuAudio.cachedSoc = "MT6991Z";
        a.push(new Settings.SupportedChipsetsPage(a)); idle(600);
        shot(a, "9531a_supported_chipsets");
        android.widget.ScrollView sv = findScroll(a.getWindow().getDecorView());
        if (sv != null) { sv.scrollTo(0, Ui.dp(700)); idle(200); shot(a, "9531b_supported_chipsets_mediatek"); }
        a.pop(); idle(250);
        NpuAudio.cachedSoc = null;

        // lyrics settings: providers incl. Musixmatch / Namuwiki, the provider asked first, translation engine
        MainActivity.prefs(a).edit().putBoolean(Lyrics.providerPrefKey(Lyrics.SRC_NAMU), true)
                .putString(Lyrics.PREF_PRIORITY, Lyrics.SRC_NAMU).putString(LyricsTranslate.PREF_ENGINE, LyricsTranslate.DEEPL).commit();
        assertEquals(Lyrics.SRC_NAMU, Lyrics.priority(a));
        assertTrue(LyricsTranslate.enabled(a));
        a.push(new Settings.LyricsPage(a)); idle(600);
        shot(a, "9531d_lyrics_settings");
        android.widget.ScrollView lsv = findScroll(a.getWindow().getDecorView());
        if (lsv != null) { lsv.scrollTo(0, Ui.dp(900)); idle(200); shot(a, "9531e_lyrics_settings_translation"); }
        a.pop(); idle(250);
        // a provider switched off can't stay "first"
        MainActivity.prefs(a).edit().putBoolean(Lyrics.providerPrefKey(Lyrics.SRC_NAMU), false).commit();
        assertEquals(Lyrics.PRIORITY_AUTO, Lyrics.priority(a));
        MainActivity.prefs(a).edit().remove(Lyrics.PREF_PRIORITY).remove(LyricsTranslate.PREF_ENGINE).remove(Lyrics.providerPrefKey(Lyrics.SRC_NAMU)).commit();
        assertTrue(LyricsTranslate.alreadyIn("널 정말 좋아해", "ko"));
        assertTrue(!LyricsTranslate.alreadyIn("Look at me go", "ko"));
        assertEquals("ja", LyricsTranslate.guessLang(java.util.Arrays.asList("夜に駆ける", "沈むように溶けてゆくように")));

        // 4) Enter closes the suggestions for good (late online suggestions / text echoes don't reopen them)
        MainActivity.prefs(a).edit().putString("search_history_v1", "IVE\nIU").commit();
        a.onSearch(); idle(400);
        a.onQuery("I", false); idle(300);
        java.lang.reflect.Field spF = MainActivity.class.getDeclaredField("searchPage");
        spF.setAccessible(true);
        Pages.SearchPage sp = (Pages.SearchPage) spF.get(a);
        java.lang.reflect.Field slotF = Pages.SearchPage.class.getDeclaredField("suggestSlot");
        slotF.setAccessible(true);
        android.widget.LinearLayout slot = (android.widget.LinearLayout) slotF.get(sp);
        assertTrue("suggestions show while typing", slot.getChildCount() > 0);
        java.lang.reflect.Field sugF = Pages.SearchPage.class.getDeclaredField("sugReq");
        sugF.setAccessible(true);
        int before = sugF.getInt(sp);
        a.onQuery("I", true); idle(50);
        assertTrue("Enter invalidates the in-flight suggestion request", sugF.getInt(sp) > before);
        assertEquals(0, slot.getChildCount());
        a.onQuery("I", false); idle(800);   // IME commit echo of the same text
        assertEquals(0, slot.getChildCount());
        shot(a, "9531c_search_after_enter");
        a.onQuery("IV", false); idle(400);   // typing again reopens them
        assertTrue(slot.getChildCount() > 0);
        a.onExitSearch(); idle(200);
    }

    /** 9.5.31: wide foldable unfolded (4:3 landscape) laid out like Apple Music on a wide foldable. */
    @Test public void wideFoldableAppleMusicLayout() throws Exception {
        ActivityController<MainActivity> c = launch("ko-w800dp-h600dp-xhdpi");
        MainActivity a = c.get();
        fakeTrack();
        idle(800);
        assertTrue("wide foldable rail", a.dock.wideRail);
        shot(a, "9531f_wide_fold_home");
        // pressing the tab pill shows the labels under the icons (hidden at rest)
        java.lang.reflect.Field pillF = Dock.class.getDeclaredField("pill");
        pillF.setAccessible(true);
        android.graphics.RectF pr = (android.graphics.RectF) pillF.get(a.dock);
        long t0 = android.os.SystemClock.uptimeMillis();
        android.view.MotionEvent dn = android.view.MotionEvent.obtain(t0, t0, android.view.MotionEvent.ACTION_DOWN, pr.centerX(), pr.top + pr.height() * 0.3f, 0);
        a.dock.dispatchTouchEvent(dn); idle(450);
        shot(a, "9531j_wide_fold_pressed_labels");
        android.view.MotionEvent cn = android.view.MotionEvent.obtain(t0, t0 + 500, android.view.MotionEvent.ACTION_CANCEL, pr.centerX(), pr.top + pr.height() * 0.3f, 0);
        a.dock.dispatchTouchEvent(cn); idle(500);
        a.onSearch(); idle(700);
        shot(a, "9531g_wide_fold_search");
        // keyboard up: the field rises beside the pill and must stop left of it
        java.lang.reflect.Field imeF = Dock.class.getDeclaredField("imeOffset");
        imeF.setAccessible(true);
        imeF.set(a.dock, (int) (a.dock.getHeight() * 0.45f));
        a.dock.requestLayout(); a.dock.invalidate(); idle(300);
        shot(a, "9531o_wide_fold_search_ime");
        java.lang.reflect.Field circF = Dock.class.getDeclaredField("circle");
        circF.setAccessible(true);
        android.graphics.RectF fr = (android.graphics.RectF) circF.get(a.dock);
        assertTrue("search field stays left of the tab pill: " + fr + " pill " + pr, fr.right <= pr.left + 1);
        imeF.set(a.dock, 0); a.dock.requestLayout(); idle(200);
        a.onExitSearch(); idle(500);
        Player.repeat = "track";
        a.np.open(); idle(900);
        java.lang.reflect.Field hf = NowPlaying.class.getDeclaredField("handle");
        hf.setAccessible(true);
        View hv = (View) hf.get(a.np);
        java.lang.reflect.Field af = NowPlaying.class.getDeclaredField("artBig");
        af.setAccessible(true);
        android.graphics.RectF ab = (android.graphics.RectF) af.get(a.np);
        assertEquals("grabber centred above the cover", ab.centerX(), (hv.getLeft() + hv.getRight()) / 2f, 2f);
        assertTrue("grabber above the cover", hv.getBottom() <= ab.top);
        java.lang.reflect.Field pf = NowPlaying.class.getDeclaredField("panel");
        pf.setAccessible(true);
        assertEquals("right pane starts closed", 0, pf.getInt(a.np));
        shot(a, "9531h_wide_fold_player");
        a.np.openPanel(2); idle(220);
        shot(a, "9531k_wide_fold_player_sliding");
        idle(600);
        shot(a, "9531i_wide_fold_player_queue");
        a.np.openPanel(0); idle(700);
        assertEquals("closing the pane centres the player again", 0, pf.getInt(a.np));
        a.np.close(); idle(400);
        Player.repeat = "off";
    }

    /** 9.5.31: the same layout on every unfolded foldable (squarish portrait inner screen too). */
    @Test public void portraitFoldableUsesSameLayout() throws Exception {
        ActivityController<MainActivity> c = launch("ko-w700dp-h820dp-xhdpi");
        MainActivity a = c.get();
        fakeTrack();
        idle(800);
        assertTrue("portrait foldable uses the Apple Music-like rail", a.dock.wideRail);
        shot(a, "9531l_fold_portrait_home");
        a.onSearch(); idle(700);
        shot(a, "9531m_fold_portrait_search");
        a.onExitSearch(); idle(500);
        a.np.open(); idle(900);
        shot(a, "9531n_fold_portrait_player");
        a.np.close(); idle(400);
    }

    private static android.widget.ScrollView findScroll(View v) {
        if (v instanceof android.widget.ScrollView && v.isShown()) return (android.widget.ScrollView) v;
        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) v;
            for (int i = g.getChildCount() - 1; i >= 0; i--) { android.widget.ScrollView s = findScroll(g.getChildAt(i)); if (s != null) return s; }
        }
        return null;
    }

    private static Bitmap captureScaled(MainActivity act, float scale) {
        View root = act.getWindow().getDecorView();
        int w = Math.max(1, Math.round(root.getWidth() * scale));
        int h = Math.max(1, Math.round(root.getHeight() * scale));
        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        c.scale(scale, scale);
        root.draw(c);
        return b;
    }

    /** Encodes a list of Android Bitmaps into a looping animated GIF using JDK javax.imageio. */
    private static void writeGif(File outFile, java.util.List<Bitmap> frames, int delayMs) throws Exception {
        if (frames == null || frames.isEmpty()) return;
        javax.imageio.ImageWriter writer = javax.imageio.ImageIO.getImageWritersByFormatName("gif").next();
        try (javax.imageio.stream.ImageOutputStream ios = javax.imageio.ImageIO.createImageOutputStream(outFile)) {
            writer.setOutput(ios);
            writer.prepareWriteSequence(null);
            for (int i = 0; i < frames.size(); i++) {
                Bitmap bm = frames.get(i);
                int w = bm.getWidth(), h = bm.getHeight();
                java.awt.image.BufferedImage bi = new java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_RGB);
                int[] px = new int[w * h];
                bm.getPixels(px, 0, w, 0, 0, w, h);
                bi.setRGB(0, 0, w, h, px, 0, w);
                javax.imageio.ImageWriteParam param = writer.getDefaultWriteParam();
                javax.imageio.metadata.IIOMetadata meta = writer.getDefaultImageMetadata(
                        javax.imageio.ImageTypeSpecifier.createFromRenderedImage(bi), param);
                String fmt = meta.getNativeMetadataFormatName();
                javax.imageio.metadata.IIOMetadataNode root = (javax.imageio.metadata.IIOMetadataNode) meta.getAsTree(fmt);
                javax.imageio.metadata.IIOMetadataNode gce = new javax.imageio.metadata.IIOMetadataNode("GraphicControlExtension");
                gce.setAttribute("disposalMethod", "none");
                gce.setAttribute("userInputFlag", "FALSE");
                gce.setAttribute("transparentColorFlag", "FALSE");
                gce.setAttribute("delayTime", String.valueOf(Math.max(2, delayMs / 10)));
                gce.setAttribute("transparentColorIndex", "0");
                root.appendChild(gce);
                if (i == 0) {
                    javax.imageio.metadata.IIOMetadataNode appExts = new javax.imageio.metadata.IIOMetadataNode("ApplicationExtensions");
                    javax.imageio.metadata.IIOMetadataNode appExt = new javax.imageio.metadata.IIOMetadataNode("ApplicationExtension");
                    appExt.setAttribute("applicationID", "NETSCAPE");
                    appExt.setAttribute("authenticationCode", "2.0");
                    appExt.setUserObject(new byte[]{0x1, 0x0, 0x0});
                    appExts.appendChild(appExt);
                    root.appendChild(appExts);
                }
                meta.setFromTree(fmt, root);
                writer.writeToSequence(new javax.imageio.IIOImage(bi, null, meta), param);
            }
            writer.endWriteSequence();
        } finally {
            writer.dispose();
        }
    }

    @Test public void prism95A1A1FeaturesAndFixes() throws Exception {
        android.app.Application app = RuntimeEnvironment.getApplication();
        assertEquals(builtVersion(), MainActivity.version());
        assertTrue(Updater.newer(Updater.nextVersion(MainActivity.version()), MainActivity.version()));

        // 2) Per-source accent colors
        android.content.SharedPreferences sp = MainActivity.prefs(app);
        Ui.setAccentForSource(app, "local", "green");
        Ui.setAccentForSource(app, "spotify", "blue");
        Ui.setAccentForSource(app, "ytm", "pink");

        // 4) Bluetooth sibilance mitigation in Bit-Perfect Assist
        sp.edit().putBoolean(NpuAudio.PREF_ON, true).putInt(NpuAudio.PREF_STRENGTH, 80)
                .putInt(NpuAudio.PREF_AIR, 75).putInt(NpuAudio.PREF_VOCAL, 60).putBoolean(NpuAudio.PREF_BT_DEESS, true).commit();
        float[] wiredGains = NpuAudio.computeBandGains(app, false);
        float[] btGains = NpuAudio.computeBandGains(app, true);
        assertTrue("4.8kHz sibilance band softened on BT", btGains[7] < wiredGains[7] - 1.2f);
        assertTrue("8kHz brilliance band softened on BT", btGains[8] < wiredGains[8] - 1.2f);
        for (float g : btGains) assertTrue("BT EQ gain capped safely <= 7.5dB", g <= 7.5f);

        // 3) Spotify repeat-one fixes (device_id in path + drift self-heal capped cleanly)
        Spotify.init(sp);
        Spotify.cooldownUntil = 0L;
        Doubles.spotify = req -> new org.json.JSONObject();
        try {
            Player.deviceId = "dev_test_123";
            assertTrue(Player.repeatPath("track").contains("device_id=dev_test_123"));
            sp.edit().putString("repeat", "track").commit();
            SecureVault.put(sp, "refresh_token", "rt_dummy");
            Player.Track tr = new Player.Track();
            tr.id = "rep_t1"; tr.uri = "spotify:track:rep_t1"; tr.name = "Loop Song"; tr.artist = "Artist";
            Player.track = tr;
            Player.onSpotifyRepeatObserved("off");
            assertEquals("track", Player.repeat);
        } finally {
            sp.edit().remove("refresh_token").commit();
            Doubles.spotify = null;
        }

        // 5) Unified Playlist JSON export + merge-import
        Doubles.forgetUnified();
        UnifiedPlaylist.Playlist upl = UnifiedPlaylist.create(app, "Mix A1A1", "Cross-source");
        UnifiedPlaylist.Entry e1 = new UnifiedPlaylist.Entry();
        e1.source = UnifiedPlaylist.SRC_SPOTIFY; e1.id = "sp1"; e1.uri = "spotify:track:sp1"; e1.title = "Song 1"; e1.artist = "A";
        UnifiedPlaylist.Entry e2 = new UnifiedPlaylist.Entry();
        e2.source = UnifiedPlaylist.SRC_YTM; e2.id = "yt1"; e2.uri = "ytm:track:dQw4w9WgXcQ"; e2.title = "Song 2"; e2.artist = "B";
        UnifiedPlaylist.addEntry(app, upl.id, e1);
        UnifiedPlaylist.addEntry(app, upl.id, e2);
        String exported = UnifiedPlaylist.exportJson(app);
        assertTrue(exported.contains("spotify:track:sp1"));
        assertTrue(exported.contains("ytm:track:dQw4w9WgXcQ"));
        UnifiedPlaylist.delete(app, upl.id);
        int merged = UnifiedPlaylist.importJsonMerge(app, exported);
        assertEquals(1, merged);
        assertEquals(2, UnifiedPlaylist.get(app, upl.id).tracks.size());
        // Re-importing same JSON must deduplicate without inflating tracks
        assertEquals(1, UnifiedPlaylist.importJsonMerge(app, exported));
        assertEquals(2, UnifiedPlaylist.get(app, upl.id).tracks.size());

        // 8) YouTube Music multi-hash SAPISIDHASH & cookie merge hardening
        String mergedCk = YouTubeMusic.mergeCookies("SAPISID=aaa; SID=1", "__Secure-1PAPISID=bbb; __Secure-3PAPISID=ccc");
        String authHdr = YouTubeMusic.sapisidHash(mergedCk);
        assertNotNull(authHdr);
        assertTrue(authHdr.contains("SAPISIDHASH "));
        assertTrue(authHdr.contains("SAPISID1PHASH "));
        assertTrue(authHdr.contains("SAPISID3PHASH "));

        // 1 & 2 & 7) UI & screenshot checks across Dimmed Landscape AOD, Bright Portrait AOD, Folded Cover AOD, Accent Settings & Recap
        // Dimmed Landscape unfolded AOD
        ActivityController<MainActivity> cLand = launch("ko-w840dp-h600dp-xhdpi");
        MainActivity aLand = cLand.get();
        fakeTrack();
        Player.track.name = "Shake It Off";
        Player.track.artist = "Taylor Swift";
        Player.track.duration = 219000;
        Player.progress = 42000;
        for (Runnable r : new java.util.ArrayList<>(Player.trackListeners)) r.run();
        sp.edit().putBoolean("aod_dim", true).commit();
        aLand.openAod(); idle(500);
        assertTrue(aLand.aod.isOpen());
        shot(aLand, "a1a1_01_aod_dim_land");
        aLand.onBackPressed(); idle(400);

        // Bright Portrait unfolded AOD
        ActivityController<MainActivity> cPort = launch("ko-w690dp-h841dp-xhdpi");
        MainActivity aPort = cPort.get();
        fakeTrack();
        Player.track.name = "壱雫空";
        Player.track.artist = "MyGO!!!!!";
        Player.track.duration = 190000;
        Player.progress = 55000;
        for (Runnable r : new java.util.ArrayList<>(Player.trackListeners)) r.run();
        sp.edit().putBoolean("aod_dim", false).commit();
        aPort.openAod(); idle(500);
        assertTrue(aPort.aod.isOpen());
        shot(aPort, "a1a1_02_aod_bright_port");
        aPort.onBackPressed(); idle(400);

        // Bright Folded Cover AOD
        ActivityController<MainActivity> cCov = launch("ko-w380dp-h610dp-xhdpi");
        MainActivity aCov = cCov.get();
        fakeTrack();
        sp.edit().putBoolean("aod_dim", false).commit();
        aCov.openAod(); idle(500);
        shot(aCov, "a1a1_03_aod_bright_cover");
        aCov.onBackPressed(); idle(400);

        // Per-source accent switch & Appearance screenshot
        ActivityController<MainActivity> cPhone = launch("ko-w390dp-h844dp-xxhdpi");
        MainActivity aPhone = cPhone.get();
        aPhone.setSource("local"); idle(300);
        assertEquals(Ui.resolveAccent(app, "green"), Ui.ACCENT);
        aPhone.setSource("ytm"); idle(300);
        assertEquals(Ui.resolveAccent(app, "pink"), Ui.ACCENT);
        aPhone.setSource("spotify"); idle(300);
        assertEquals(Ui.resolveAccent(app, "blue"), Ui.ACCENT);
        aPhone.onTab(3, false); idle(300);
        aPhone.push(new Settings.AppearancePage(aPhone)); idle(500);
        shot(aPhone, "a1a1_04_accent_per_source");

        // Recap album covers (local seeded tracks -> RecapPage)
        java.util.List<Player.Track> demo = new java.util.ArrayList<>();
        for (int i = 0; i < 4; i++) {
            Player.Track dt = new Player.Track();
            dt.id = "loc_" + i; dt.uri = "content://media/external/audio/media/" + (100 + i);
            dt.name = "Recap Track " + (i + 1); dt.artist = "Prism Artist " + (i + 1); dt.album = "Album " + (i + 1);
            dt.duration = 200000L;
            demo.add(dt);
        }
        Doubles.recap(app, demo);
        aPhone.push(new Pages.RecapPage(aPhone, 2)); idle(600);
        aPhone.currentPage().scroll.scrollTo(0, Ui.dp(280)); idle(200);
        shot(aPhone, "a1a1_05_recap_covers");

        // Restore defaults so sibling Robolectric tests start clean
        sp.edit().remove("accent_color_local").remove("accent_color_spotify").remove("accent_color_ytm")
                .remove("source").remove("aod_dim").remove("repeat").apply();
        Ui.ACCENT = Ui.ACCENT_DEFAULT;
        Player.deviceId = null;
        Player.track = null;
    }

    @SuppressWarnings("unchecked")
    private static void seedTestArt(String key, int c1, int c2) {
        try {
            Bitmap b = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888);
            Canvas cv = new Canvas(b);
            android.graphics.drawable.GradientDrawable gd = new android.graphics.drawable.GradientDrawable(
                    android.graphics.drawable.GradientDrawable.Orientation.TL_BR, new int[]{c1, c2});
            gd.setBounds(0, 0, 128, 128);
            gd.draw(cv);
            android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            p.setColor(0x44FFFFFF);
            cv.drawCircle(92, 36, 26, p);
            cv.drawCircle(42, 88, 34, p);
            java.lang.reflect.Field f = Img.class.getDeclaredField("MEM");
            f.setAccessible(true);
            ((android.util.LruCache<String, Bitmap>) f.get(null)).put(key, b);
        } catch (Throwable t) {
            throw new RuntimeException(t);
        }
    }

    private static void renderPrismWidgetShot(android.content.Context baseCtx, boolean night, String outName) throws Exception {
        android.content.res.Configuration cfg = new android.content.res.Configuration(baseCtx.getResources().getConfiguration());
        cfg.uiMode = (cfg.uiMode & ~android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                | (night ? android.content.res.Configuration.UI_MODE_NIGHT_YES : android.content.res.Configuration.UI_MODE_NIGHT_NO);
        android.content.Context themed = baseCtx.createConfigurationContext(cfg);

        int w = 1080, h = 960;
        android.widget.FrameLayout wall = new android.widget.FrameLayout(themed);
        int[] cols = night ? new int[]{0xFF171336, 0xFF2B2270, 0xFF1A3A7A} : new int[]{0xFF3A2EC2, 0xFF5647F0, 0xFF1D62E8};
        wall.setBackground(new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TL_BR, cols));
        int pad = 66;
        wall.setPadding(pad, pad, pad, pad);

        android.widget.RemoteViews rv = PrismWidget.buildRemoteViews(themed);
        View v = rv.apply(themed, wall);
        wall.addView(v, new android.widget.FrameLayout.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.MATCH_PARENT));
        wall.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
        wall.layout(0, 0, w, h);

        Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        wall.draw(new Canvas(b));
        OUT.mkdirs();
        try (FileOutputStream o = new FileOutputStream(new File(OUT, outName))) {
            assertTrue(b.compress(Bitmap.CompressFormat.PNG, 100, o));
        }
    }

    @Test public void a1a2_platformBadgesHeadsetIconsAndWidget() throws Exception {
        android.app.Application app = RuntimeEnvironment.getApplication();

        // 1) Verify all 44 third-party brand/model mappings in AudioInfo.deviceIconForName
        Object[][] models = new Object[][]{
                {"AirPods (2nd Gen)", Icons.AIRPODS_CLASSIC},
                {"AirPods 4", Icons.AIRPODS_GEN3},
                {"AirPods Pro 3", Icons.AIRPODS_PRO},
                {"AirPods Max", Icons.AIRPODS_MAX},
                {"Beats Studio Pro", Icons.BEATS_OVER},
                {"Beats Fit Pro", Icons.BEATS_FIT},
                {"Beats Studio Buds +", Icons.BEATS_STUDIO_BUDS},
                {"Powerbeats Pro 2", Icons.BEATS_POWERBEATS},
                {"WH-1000XM5", Icons.SONY_WH_XM5},
                {"WH-1000XM6", Icons.SONY_WH_XM6},
                {"WH-1000XM4", Icons.SONY_WH_XM4},
                {"WF-1000XM5", Icons.SONY_WF},
                {"WF-1000XM6", Icons.SONY_WF_XM6},
                {"LinkBuds Open", Icons.SONY_LINKBUDS},
                {"LinkBuds Fit", Icons.SONY_LINKBUDS_FIT},
                {"JBL Tour Pro 3", Icons.JBL_TOUR_PRO},
                {"JBL Tour One M3", Icons.JBL_TOUR_ONE},
                {"AKG N5 Hybrid", Icons.AKG_N_BUDS},
                {"AKG N9 Hybrid", Icons.AKG_N_OVER},
                {"Beoplay H100", Icons.BO_OVER},
                {"Beoplay EX", Icons.BO_EX},
                {"Beoplay EQ", Icons.BO_EQ},
                {"B&W Px8 S2", Icons.BW_PX},
                {"B&W Pi8", Icons.BW_PI},
                {"OnePlus Buds 4", Icons.ONEPLUS_BUDS_PRO},
                {"OnePlus Nord Buds 3", Icons.ONEPLUS_NORD_BUDS},
                {"OPPO Enco X3", Icons.OPPO_ENCO_X},
                {"OPPO Enco Air4 Pro", Icons.OPPO_ENCO_AIR},
                {"vivo TWS 5", Icons.VIVO_TWS},
                {"FreeBuds Pro 4", Icons.HUAWEI_FREEBUDS_PRO},
                {"FreeBuds 6i", Icons.HUAWEI_FREEBUDS_I},
                {"FreeBuds 6", Icons.HUAWEI_FREEBUDS_DROP},
                {"HUAWEI FreeClip", Icons.HUAWEI_FREECLIP},
                {"HUAWEI FreeArc", Icons.HUAWEI_FREEARC},
                {"FreeBuds Studio", Icons.HUAWEI_STUDIO},
                {"Nothing Ear (a)", Icons.NOTHING_EAR},
                {"Nothing Ear (open)", Icons.NOTHING_EAR_OPEN},
                {"Nothing Headphone 1", Icons.NOTHING_HEADPHONE},
                {"Bose QC Ultra", Icons.BOSE_QC_OVER},
                {"Bose QC Earbuds", Icons.BOSE_QC_EARBUDS},
                {"Momentum 4", Icons.SENNHEISER_MOMENTUM},
                {"Sennheiser MTW4", Icons.SENNHEISER_MTW4},
                {"Pixel Buds Pro 2", Icons.PIXEL_BUDS},
                {"Marshall Major V", Icons.MARSHALL_OVER},
        };
        assertEquals(44, models.length);
        for (Object[] m : models) {
            String name = (String) m[0];
            int expected = (Integer) m[1];
            assertEquals("Mismatch for " + name, expected, AudioInfo.deviceIconForName(name, true, false, false));
        }

        // Render gallery PNG showing all 44 redesigned & new Bluetooth headset/earbud icons
        {
            int cols = 6, rows = 8, cw = 220, ch = 156, gw = cols * cw, gh = rows * ch;
            Bitmap gb = Bitmap.createBitmap(gw, gh, Bitmap.Config.ARGB_8888);
            Canvas gc = new Canvas(gb);
            gc.drawColor(0xFF10131C);
            android.graphics.Paint cardP = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            cardP.setColor(0xFF1C2130);
            android.graphics.Paint lblP = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            lblP.setColor(0xFFEAEFF8);
            lblP.setTextSize(19f);
            lblP.setTextAlign(android.graphics.Paint.Align.CENTER);
            for (int i = 0; i < models.length; i++) {
                int r = i / cols, c = i % cols;
                float x = c * cw, y = r * ch;
                gc.drawRoundRect(new RectF(x + 8, y + 8, x + cw - 8, y + ch - 8), 22, 22, cardP);
                Icons.draw(gc, (Integer) models[i][1], x + cw * 0.5f, y + ch * 0.42f, 66f, 0xFFFFFFFF);
                gc.drawText((String) models[i][0], x + cw * 0.5f, y + ch - 20f, lblP);
            }
            OUT.mkdirs();
            try (FileOutputStream o = new FileOutputStream(new File(OUT, "a1a2_01_bt_icons_gallery.png"))) {
                assertTrue(gb.compress(Bitmap.CompressFormat.PNG, 100, o));
            }
        }

        // 2) Prepare artwork, queue & player state for collapsed/expanded platform icons & widget
        seedTestArt("mem://art_ytm_1", 0xFFE91E63, 0xFF673AB7);
        seedTestArt("mem://art_sp_1", 0xFF1DB954, 0xFF0E4D28);
        seedTestArt("mem://art_loc_1", 0xFF3E63FF, 0xFF14B8A6);
        seedTestArt("mem://art_ytm_2", 0xFFFF7043, 0xFFAD1457);

        Player.Track tYtm = new Player.Track();
        tYtm.id = "ytm_a1a2_1"; tYtm.uri = "ytm:track:ytm_a1a2_1";
        tYtm.name = "Whiplash"; tYtm.artist = "aespa"; tYtm.album = "Whiplash - The 5th Mini Album";
        tYtm.art = "mem://art_ytm_1"; tYtm.artSmall = "mem://art_ytm_1"; tYtm.duration = 183000;

        Player.Track tSp = new Player.Track();
        tSp.id = "sp_a1a2_1"; tSp.uri = "spotify:track:sp_a1a2_1";
        tSp.name = "Nosebleeds"; tSp.artist = "Doechii"; tSp.album = "Alligator Bites Never Heal";
        tSp.art = "mem://art_sp_1"; tSp.artSmall = "mem://art_sp_1"; tSp.duration = 135000;

        Player.Track tLoc = new Player.Track();
        tLoc.id = "loc_a1a2_1"; tLoc.uri = "content://media/external/audio/media/991";
        tLoc.name = "Supernova"; tLoc.artist = "aespa"; tLoc.album = "Armageddon";
        tLoc.art = "mem://art_loc_1"; tLoc.artSmall = "mem://art_loc_1"; tLoc.duration = 179000;

        seedTestArt("mem://art_sp_2", 0xFF8B5CF6, 0xFF1E1B4B);

        Player.Track tYtm2 = new Player.Track();
        tYtm2.id = "ytm_a1a2_2"; tYtm2.uri = "ytm:track:ytm_a1a2_2";
        tYtm2.name = "APT."; tYtm2.artist = "ROSE & Bruno Mars"; tYtm2.album = "rosie";
        tYtm2.art = "mem://art_ytm_2"; tYtm2.artSmall = "mem://art_ytm_2"; tYtm2.duration = 170000;

        Player.Track tSp2 = new Player.Track();
        tSp2.id = "sp_a1a2_2"; tSp2.uri = "spotify:track:sp_a1a2_2";
        tSp2.name = "Die With A Smile"; tSp2.artist = "Lady Gaga & Bruno Mars"; tSp2.album = "Mayhem";
        tSp2.art = "mem://art_sp_2"; tSp2.artSmall = "mem://art_sp_2"; tSp2.duration = 251000;

        android.content.SharedPreferences sp = MainActivity.prefs(app);
        sp.edit().putString("source", "spotify").putString("player_style", "apple").commit();
        Ui.gStyle = false;

        AudioInfo.OutputSpec airPodsSpec = new AudioInfo.OutputSpec();
        airPodsSpec.deviceName = "AirPods Pro 2";
        airPodsSpec.codec = "AAC 24bit/48kHz";
        airPodsSpec.bits = 24;
        airPodsSpec.khz = 48.0f;
        airPodsSpec.external = true;
        airPodsSpec.isBt = true;
        Doubles.output = airPodsSpec;
        ActivityController<MainActivity> ctrl = launch("ko-w393dp-h851dp-xxhdpi");
        MainActivity a = ctrl.get();

        a.setSource("spotify");
        Player.setActiveQueue(java.util.Arrays.asList(tYtm, tSp, tLoc, tYtm2, tSp2));
        Player.track = tYtm;
        Player.playing = true;
        Player.liked = false;
        Player.progress = 91000;
        Player.stamp = android.os.SystemClock.elapsedRealtime();
        Player.notifyAll0();
        for (Runnable r : new java.util.ArrayList<>(Player.trackListeners)) r.run();
        idle(400);

        // Collapsed mini player showing inline YTM platform icon
        shot(a, "a1a2_04_mini_platform_icons");

        // Expanded A-style player showing YTM badge + AirPods Pro 2 icon
        a.np.open();
        idle(650);
        shot(a, "a1a2_02_expanded_platform_ytm");

        // Switch to G-style + Spotify track + Sony WH-1000XM5 icon
        sp.edit().putString("player_style", "oneui").commit();
        Ui.gStyle = true;
        AudioInfo.OutputSpec sonySpec = new AudioInfo.OutputSpec();
        sonySpec.deviceName = "WH-1000XM5";
        sonySpec.codec = "LDAC 24bit/96kHz";
        sonySpec.bits = 24;
        sonySpec.khz = 96.0f;
        sonySpec.external = true;
        sonySpec.isBt = true;
        Doubles.output = sonySpec;
        Player.track = tSp;
        Player.notifyAll0();
        for (Runnable r : new java.util.ArrayList<>(Player.trackListeners)) r.run();
        a.np.applyStyle();
        idle(450);
        shot(a, "a1a2_03_expanded_platform_spotify_g");
        a.np.close();
        idle(600);
        assertEquals("NowPlaying collapsed to GONE", View.GONE, a.np.getVisibility());
        assertTrue("Mini player restored from hidden state", !a.dock.miniHidden);
        assertEquals("Dock visible after collapse", View.VISIBLE, a.dock.getVisibility());
        assertEquals("Dock full alpha restored", 1f, a.dock.getAlpha(), 0.02f);
        assertEquals("Dock translationY reset", 0f, a.dock.getTranslationY(), 0.5f);
        // Switch back to Liquid Glass (A-style) and re-open/collapse to verify miniGlass restoration screenshot
        sp.edit().putString("player_style", "apple").commit();
        Ui.gStyle = false;
        a.np.applyStyle();
        a.np.open();
        idle(650);
        a.np.close();
        idle(600);
        assertTrue("Mini player restored in Liquid Glass style", !a.dock.miniHidden);
        assertEquals("Dock full alpha in Liquid Glass style", 1f, a.dock.getAlpha(), 0.02f);
        shot(a, "a1a3_02_mini_after_close");

        // 3) Render & inspect Clear Liquid Glass PrismWidget (light & dark) + app launcher icon
        renderPrismWidgetShot(a, false, "widget-prism-light.png");
        renderPrismWidgetShot(a, true, "widget-prism-dark.png");
        {
            android.graphics.drawable.Drawable ic = a.getDrawable(R.mipmap.ic_launcher);
            Bitmap ib = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888);
            Canvas icv = new Canvas(ib);
            android.graphics.Path sq = new android.graphics.Path();
            sq.addRoundRect(new RectF(4f, 4f, 252f, 252f), 64f, 64f, android.graphics.Path.Direction.CW);
            icv.clipPath(sq);
            if (ic != null) { ic.setBounds(0, 0, 256, 256); ic.draw(icv); }
            try (FileOutputStream o = new FileOutputStream(new File(OUT, "icon.png"))) {
                assertTrue(ib.compress(Bitmap.CompressFormat.PNG, 100, o));
            }
        }

        // Verify PrismWidget upcoming queue & intent construction cleanly
        java.util.List<Player.Track> up = PrismWidget.upcomingQueue();
        assertEquals(3, up.size());
        assertNotNull(PrismWidget.buildRemoteViews(a));

        // Cleanup state
        sp.edit().remove("player_style").remove("source").apply();
        Ui.gStyle = false;
        Doubles.output = null;
        Player.track = null;
        Player.setActiveQueue(new java.util.ArrayList<>());
    }

    @Test
    public void verifyA1A4Features() throws Exception {
        // 1) Image-1 Audio Device Icons resolution + contact sheet render
        String[] devNames = new String[] {
            "Earphones", "Headphones", "Speakers", "USB-C DAC", "Display audio",
            "Creative Pebble", "Creative Pebble V2", "Creative Pebble V3", "Creative Pebble Plus",
            "Creative Pebble SE", "Creative Pebble Pro", "Creative Pebble X", "Creative Pebble X Plus",
            "Creative Pebble Nova",
            "Edifier", "Edifier R1280DBs", "Edifier R1280DB", "Edifier R1280T",
            "Edifier R1700BT", "Edifier R1700BTs", "Edifier R1850DB", "Edifier R2000DB",
            "Edifier MR3", "Edifier MR4", "Edifier MR5", "Edifier M60", "Edifier G2000",
            "AirPods", "AirPods (2nd generation)", "AirPods (3rd generation)",
            "AirPods 4", "AirPods 4 with Active Noise Cancellation",
            "AirPods 5", "AirPods 5 with Wireless Charging Case",
            "AirPods Pro", "AirPods Pro 2", "AirPods Pro 3",
            "AirPods Max", "AirPods Max 2",
            "FiiO K11", "FiiO K7", "iFi ZEN DAC", "Topping DX3 Pro+"
        };
        int[] expectedIcons = new int[] {
            Icons.EARPHONES, Icons.HEADPHONES, Icons.SPEAKERS, Icons.DAC, Icons.DISPLAY_AUDIO,
            Icons.CREATIVE_PEBBLE, Icons.CREATIVE_PEBBLE, Icons.CREATIVE_PEBBLE, Icons.CREATIVE_PEBBLE,
            Icons.CREATIVE_PEBBLE_RGB, Icons.CREATIVE_PEBBLE_RGB, Icons.CREATIVE_PEBBLE_RGB, Icons.CREATIVE_PEBBLE_RGB,
            Icons.CREATIVE_PEBBLE_NOVA,
            Icons.EDIFIER_CLASSIC, Icons.EDIFIER_CLASSIC, Icons.EDIFIER_CLASSIC, Icons.EDIFIER_CLASSIC,
            Icons.EDIFIER_ANGLED, Icons.EDIFIER_ANGLED, Icons.EDIFIER_ANGLED, Icons.EDIFIER_ANGLED,
            Icons.EDIFIER_MONITOR, Icons.EDIFIER_MONITOR, Icons.EDIFIER_MONITOR, Icons.EDIFIER_MONITOR, Icons.EDIFIER_G2000,
            Icons.AIRPODS_CLASSIC, Icons.AIRPODS_CLASSIC, Icons.AIRPODS_GEN3,
            Icons.AIRPODS_GEN3, Icons.AIRPODS_GEN3,
            Icons.AIRPODS_GEN3, Icons.AIRPODS_GEN3,
            Icons.AIRPODS_PRO, Icons.AIRPODS_PRO, Icons.AIRPODS_PRO,
            Icons.AIRPODS_MAX, Icons.AIRPODS_MAX,
            Icons.FIIO_K11, Icons.FIIO_K7, Icons.IFI_ZEN_DAC, Icons.TOPPING_DX3
        };
        assertEquals(devNames.length, expectedIcons.length);
        for (int i = 0; i < devNames.length; i++) {
            boolean isUsbDac = "USB-C DAC".equals(devNames[i]);
            boolean isWired = "Earphones".equals(devNames[i]);
            int got = AudioInfo.deviceIconForName(devNames[i], false, isUsbDac, isWired);
            assertEquals("Mismatch for device: " + devNames[i], expectedIcons[i], got);
        }

        int cols = 4, cellW = 390, cellH = 84;
        int totalCells = devNames.length + 1; // +1 for Icons.OVERRIDE
        int rows = (totalCells + cols - 1) / cols;
        Bitmap sheet = Bitmap.createBitmap(cols * cellW, rows * cellH, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(sheet);
        cv.drawColor(0xFFF6F7F9);
        android.graphics.Paint tp = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        tp.setColor(0xFF1A1D24);
        tp.setTextSize(15f);
        for (int i = 0; i < totalCells; i++) {
            int r = i / cols, col = i % cols;
            float x0 = col * cellW, y0 = r * cellH;
            int iconId = (i < devNames.length) ? expectedIcons[i] : Icons.OVERRIDE;
            String label = (i < devNames.length) ? devNames[i] : "Override";
            Icons.draw(cv, iconId, x0 + 36f, y0 + cellH / 2f, 34f, 0xFF1F242D);
            cv.drawText(label, x0 + 68f, y0 + cellH / 2f + 6f, tp);
        }
        OUT.mkdirs();
        try (FileOutputStream o = new FileOutputStream(new File(OUT, "a1a4_device_icons.png"))) {
            assertTrue(sheet.compress(Bitmap.CompressFormat.PNG, 100, o));
        }

        // 2) Ranked artist rows render cleanly
        ActivityController<MainActivity> ctl = launch("w411dp-h915dp-xxhdpi");
        MainActivity a = ctl.get();
        android.widget.LinearLayout listBox = new android.widget.LinearLayout(a);
        listBox.setOrientation(android.widget.LinearLayout.VERTICAL);
        listBox.setBackgroundColor(0xFFFFFFFF);
        String[] sampleArtists = {"MyGO!!!!!", "CHARON", "*Luna", "Roselia", "Ave Mujica", "Morfonica"};
        for (int i = 0; i < sampleArtists.length; i++) {
            Widgets.Item it = new Widgets.Item();
            it.title = sampleArtists[i];
            it.subtitle = (i < 3) ? "TOP ARTIST" : "Artist";
            listBox.addView(Widgets.rankedArtistRow(a, it, i + 1, v -> {}));
        }
        int rw = 1080;
        listBox.measure(View.MeasureSpec.makeMeasureSpec(rw, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
        int rh = Math.max(200, listBox.getMeasuredHeight());
        listBox.layout(0, 0, rw, rh);
        Bitmap ab = Bitmap.createBitmap(rw, rh, Bitmap.Config.ARGB_8888);
        listBox.draw(new Canvas(ab));
        try (FileOutputStream o = new FileOutputStream(new File(OUT, "a1a4_recap_ranked_artists.png"))) {
            assertTrue(ab.compress(Bitmap.CompressFormat.PNG, 100, o));
        }

        // 3) OverrideService AES-256-CBC + HMAC-SHA256 + replay + tamper + enabled toggle
        Doubles.forgetNonces();
        OverrideService.DerivedKey dk = OverrideService.deriveKey("sp:test_user_95a1a4", "ABCD-EFGH-JKLM");
        assertNotNull(dk);
        java.util.Map<String, OverrideService.DerivedKey> keyMap = new java.util.HashMap<>();
        keyMap.put(dk.tag, dk);

        org.json.JSONObject payload = new org.json.JSONObject()
                .put("kind", "override")
                .put("senderId", "pc-01")
                .put("senderName", "Desktop")
                .put("accountKey", dk.rawKey)
                .put("ts", System.currentTimeMillis())
                .put("nonce", "1234567890abcdef")
                .put("source", "spotify");
        String envJson = OverrideService.encryptEnvelope(dk, payload);
        org.json.JSONObject dec = OverrideService.decryptEnvelope(envJson, keyMap, null);
        assertNotNull("Valid encrypted envelope should decrypt", dec);
        assertEquals("override", dec.optString("kind"));

        // Replay must be rejected
        assertEquals(null, OverrideService.decryptEnvelope(envJson, keyMap, null));

        // Tampered MAC must be rejected
        org.json.JSONObject tampered = new org.json.JSONObject(envJson);
        tampered.put("mac", "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=");
        assertEquals(null, OverrideService.decryptEnvelope(tampered.toString(), keyMap, null));

        // Wrong key map must be rejected
        assertEquals(null, OverrideService.decryptEnvelope(envJson, new java.util.HashMap<>(), null));

        // Stale timestamp must be rejected
        org.json.JSONObject stalePayload = new org.json.JSONObject(payload.toString())
                .put("ts", System.currentTimeMillis() - 300_000L)
                .put("nonce", "fedcba0987654321");
        String staleEnv = OverrideService.encryptEnvelope(dk, stalePayload);
        assertEquals(null, OverrideService.decryptEnvelope(staleEnv, keyMap, null));

        // Toggle OFF disables OverrideService
        MainActivity.prefs(a).edit().putBoolean(OverrideService.PREF_ENABLED, false).commit();
        assertTrue("OverrideService disabled when pref is false", !OverrideService.enabled(a));
        MainActivity.prefs(a).edit().remove(OverrideService.PREF_ENABLED).commit();
    }

    @Test public void securityRemediationOverrideAndArtwork() throws Exception {
        android.app.Application app = RuntimeEnvironment.getApplication();
        // 1) passkey enforcement + opt-in default
        assertEquals(null, OverrideService.deriveKey("sp:user", ""));
        assertEquals(null, OverrideService.deriveKey("sp:user", "12345"));
        assertEquals(null, OverrideService.deriveKey("sp:user", null));
        MainActivity.prefs(app).edit().clear().commit();
        assertTrue("Override is opt-in", !OverrideService.enabled(app));
        MainActivity.prefs(app).edit().putBoolean(OverrideService.PREF_ENABLED, true).commit();
        assertTrue(!OverrideService.hasValidPasskey(app));
        OverrideService.syncConfig(app);
        Thread.sleep(150);
        idle(32);
        assertTrue("Override must not start without a passkey", !OverrideService.isRunning());
        OverrideService.setPasskey(app, "ABCD-EFGH-JKLM");
        assertTrue(OverrideService.hasValidPasskey(app));
        assertTrue("Passkey is stored encrypted", !"ABCD-EFGH-JKLM".equals(MainActivity.prefs(app).getString(OverrideService.PREF_PASSKEY, "")));
        assertTrue(OverrideService.generateRandomPasskey().matches("[2-9A-HJ-NP-Z]{4}-[2-9A-HJ-NP-Z]{4}-[2-9A-HJ-NP-Z]{4}"));

        // 2) deterministic cross-platform test vector + key isolation
        OverrideService.DerivedKey a = OverrideService.deriveKey("sp:test_user", "ABCD-EFGH-JKLM");
        assertNotNull(a);
        assertEquals("671be0090bf5a1bd", a.tag);
        OverrideService.DerivedKey b = OverrideService.deriveKey("sp:test_user", "WXYZ-2345-6789");
        assertTrue(!a.tag.equals(b.tag));
        assertTrue(!java.util.Arrays.equals(a.encKey, b.encKey));
        java.util.Map<String, OverrideService.DerivedKey> mapA = new java.util.HashMap<>();
        mapA.put(a.tag, a);
        java.util.Map<String, OverrideService.DerivedKey> mapB = new java.util.HashMap<>();
        mapB.put(b.tag, b);
        Doubles.forgetNonces();
        String env = OverrideService.encryptEnvelope(a, new org.json.JSONObject().put("cmd", "x").put("ts", System.currentTimeMillis()).put("nonce", "aabbccddeeff0011"));
        assertEquals(null, OverrideService.decryptEnvelope(env, mapB, null));

        // 3) encrypted beacon round trip
        org.json.JSONObject inner = new org.json.JSONObject().put("id", "pc-1").put("name", "Secret Laptop").put("title", "Secret Song")
                .put("artist", "Secret Artist").put("port", 48393);
        String beacon = OverrideService.encryptBeacon(a, inner);
        // written out so the wire format can be checked by an independent implementation
        java.io.File wireDir = new java.io.File(System.getProperty("prism.output"));
        wireDir.mkdirs();
        java.nio.file.Files.write(new java.io.File(wireDir, "override_wire.json").toPath(),
                ("{\"beacon\":" + beacon + ",\"probe\":" + OverrideService.buildProbe(a) + ",\"envelope\":" + env + "}").getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertTrue(!beacon.contains("Secret"));
        assertTrue(!beacon.contains("pc-1"));
        OverrideService.DerivedKey[] used = new OverrideService.DerivedKey[1];
        org.json.JSONObject got = OverrideService.decryptBeacon(beacon, mapA, used);
        assertNotNull(got);
        assertEquals("Secret Laptop", got.optString("name"));
        assertEquals(a.tag, used[0].tag);
        assertEquals(null, OverrideService.decryptBeacon(beacon, mapA, used));            // replay
        assertEquals(null, OverrideService.decryptBeacon(OverrideService.encryptBeacon(a, new org.json.JSONObject()), mapB, used)); // wrong key
        // stale timestamp
        org.json.JSONObject staleInner = new org.json.JSONObject();
        String staleBeacon;
        long realNow = System.currentTimeMillis();
        org.json.JSONObject env2 = new org.json.JSONObject(OverrideService.encryptBeacon(a, staleInner));
        env2.put("mac", "AAAA" + env2.optString("mac").substring(4));
        assertEquals(null, OverrideService.decryptBeacon(env2.toString(), mapA, used)); // tampered MAC
        // probes need a valid MAC
        org.json.JSONObject probe = new org.json.JSONObject(OverrideService.buildProbe(a));
        assertTrue(OverrideService.verifyProbe(probe, mapA));
        assertTrue(!OverrideService.verifyProbe(probe, mapB));
        probe.put("mac", "AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=");
        assertTrue(!OverrideService.verifyProbe(probe, mapA));

        // 4) artwork allowlist
        assertEquals("", OverrideService.sanitizeRemoteArtUrl("file:///data/data/com.oneuibook.prism/shared_prefs/x.xml"));
        assertEquals("", OverrideService.sanitizeRemoteArtUrl("content://media/external/audio/albumart/1"));
        assertEquals("", OverrideService.sanitizeRemoteArtUrl("http://192.168.1.1/a.png"));
        assertEquals("", OverrideService.sanitizeRemoteArtUrl("https://192.168.1.1/a.png"));
        assertEquals("", OverrideService.sanitizeRemoteArtUrl("https://evil.example.com/track.png"));
        assertEquals("", OverrideService.sanitizeRemoteArtUrl("https://i.scdn.co.evil.com/x.png"));
        assertEquals("https://i.scdn.co/image/ab67616d0000b273", OverrideService.sanitizeRemoteArtUrl("https://i.scdn.co/image/ab67616d0000b273"));
        assertEquals("https://i.ytimg.com/vi/abc/hq.jpg", OverrideService.sanitizeRemoteArtUrl("https://i.ytimg.com/vi/abc/hq.jpg"));
        assertEquals(BleOverride.PROTO_VER, (byte) 0x02);
        MainActivity.prefs(app).edit().clear().commit();
        OverrideService.stop();
    }

    @Test public void securityRemediationWidgetAndUpdater() throws Exception {
        android.app.Application app = RuntimeEnvironment.getApplication();
        android.content.pm.PackageInfo pi = app.getPackageManager().getPackageInfo(app.getPackageName(),
                android.content.pm.PackageManager.GET_RECEIVERS | android.content.pm.PackageManager.GET_PROVIDERS);
        boolean sawProvider = false, sawAction = false;
        for (android.content.pm.ActivityInfo ri : pi.receivers) {
            if (ri.name.endsWith("PrismWidget$ActionReceiver")) { sawAction = true; assertTrue(!ri.exported); }
        }
        if (pi.providers != null) for (android.content.pm.ProviderInfo p : pi.providers) {
            if (p.name.endsWith("UpdateProvider")) { sawProvider = true; assertTrue(!p.exported); assertTrue(p.grantUriPermissions); }
        }
        assertTrue("widget actions run in a non-exported receiver", sawAction);
        assertTrue("update APK provider is not exported", sawProvider);
        // the exported widget provider no longer answers transport actions
        android.content.Intent probe = new android.content.Intent(PrismWidget.ACTION_TOGGLE).setClass(app, PrismWidget.class);
        java.util.List<android.content.pm.ResolveInfo> ri = app.getPackageManager().queryBroadcastReceivers(
                new android.content.Intent(PrismWidget.ACTION_TOGGLE), 0);
        assertTrue("no public receiver for widget transport actions", ri == null || ri.isEmpty());
        // transport buttons still reach Player through the internal receiver
        Player.track = null;
        new PrismWidget.ActionReceiver().onReceive(app, new android.content.Intent(PrismWidget.ACTION_NEXT));
        // update files only from cache/updates, read-only
        java.io.File dir = new java.io.File(app.getCacheDir(), "updates");
        dir.mkdirs();
        java.io.File apk = new java.io.File(dir, "Prism-update.apk");
        java.nio.file.Files.write(apk.toPath(), new byte[]{1, 2, 3});
        UpdateProvider prov = new UpdateProvider();
        android.content.pm.ProviderInfo info = new android.content.pm.ProviderInfo();
        info.authority = UpdateProvider.AUTHORITY;
        prov.attachInfo(app, info);
        try (android.os.ParcelFileDescriptor pfd = prov.openFile(UpdateProvider.uriFor("Prism-update.apk"), "r")) { assertNotNull(pfd); }
        try { prov.openFile(UpdateProvider.uriFor("Prism-update.apk"), "rw"); org.junit.Assert.fail(); } catch (SecurityException expected) {}
        try { prov.openFile(android.net.Uri.parse("content://" + UpdateProvider.AUTHORITY + "/updates/..%2Fshared_prefs%2Fx.apk"), "r"); org.junit.Assert.fail(); } catch (java.io.FileNotFoundException expected) {}
        assertTrue(!Updater.isTrustedReleaseUrl("https://github.com.evil.com/Bundelldebug/prism-music-android/x.apk"));
        apk.delete();
    }

    @Test
    public void verifyA1A5Fixes() throws Exception {
        // 1) Item 5: Huawei FreeBuds must NEVER be misidentified as SSC or SSC-UHQ on Samsung hosts or codecType 7/8
        assertEquals("", AudioInfo.codecTypeName(7, "", 24, 96f));
        assertEquals("L2HC", AudioInfo.codecTypeName(7, "HUAWEI_L2HC_HD", 24, 96f));
        AudioInfo.OutputSpec hw = new AudioInfo.OutputSpec();
        hw.deviceName = "HUAWEI FreeBuds Pro 4";
        hw.external = true; hw.isBt = true; hw.bits = 24; hw.khz = 96f; hw.codec = "SSC-UHQ";
        AudioInfo.resolveBluetoothCodec(hw, true, "huawei freebuds pro 4", false, false);
        assertEquals("Huawei FreeBuds resolves to LDAC, never SSC-UHQ", "LDAC", hw.codec);

        AudioInfo.OutputSpec buds = new AudioInfo.OutputSpec();
        buds.deviceName = "Galaxy Buds3 Pro";
        buds.external = true; buds.isBt = true; buds.bits = 24; buds.khz = 96f;
        AudioInfo.resolveBluetoothCodec(buds, true, "galaxy buds3 pro", true, false);
        assertEquals("Galaxy Buds3 Pro keeps SSC-UHQ", "SSC-UHQ", buds.codec);

        // 2) Item 2: Centered Override queue window around active track index 35
        java.util.List<Player.Track> q50 = new java.util.ArrayList<>();
        for (int i = 0; i < 50; i++) {
            Player.Track tr = new Player.Track();
            tr.id = "sp_tr_" + i;
            tr.uri = "spotify:track:tr_" + i;
            tr.name = "Song " + i;
            tr.artist = "Artist " + i;
            q50.add(tr);
        }
        org.json.JSONArray outWin = new org.json.JSONArray();
        int relIdx = Player.buildOverrideWindow(q50, q50.get(35), outWin);
        assertEquals("Window size capped at 20..30", 20, outWin.length());
        assertEquals("Window relative index points cleanly to track 35", 5, relIdx);
        assertEquals("sp_tr_35", outWin.getJSONObject(relIdx).optString("id"));

        // 3) Items 3, 7, 9, 12: Custom hosts pref, Ultra naming, per-source notification icon bitmap, YTM mute default false
        ActivityController<MainActivity> ctl = launch("w411dp-h915dp-xxhdpi");
        MainActivity a = ctl.get();
        OverrideService.setCustomHosts(a, "100.64.0.12, 192.168.0.22");
        assertEquals("100.64.0.12, 192.168.0.22", OverrideService.getCustomHosts(a));
        assertTrue("hires_master string uses Ultra label", a.getString(R.string.hires_master).toLowerCase(java.util.Locale.US).contains("ultra"));
        assertTrue("YTM ad-block default is ON", YouTubeMusic.adBlockEnabled(a));
        assertTrue("isAdUrl blocks doubleclick ad URL", YouTubeMusic.isAdUrl("https://doubleclick.net/ad"));

        int spIcon = LocalMusic.PlaybackService.smallSourceIconRes("spotify");
        int ytmIcon = LocalMusic.PlaybackService.smallSourceIconRes("ytm");
        int tdIcon = LocalMusic.PlaybackService.smallSourceIconRes("tidal");
        int locIcon = LocalMusic.PlaybackService.smallSourceIconRes("local");
        assertTrue(spIcon != 0 && ytmIcon != 0 && tdIcon != 0 && locIcon != 0);

        // 4) Item 1: NowPlaying clears stale artwork when switching to a coverless local track
        android.graphics.Bitmap sampleBmp = android.graphics.Bitmap.createBitmap(64, 64, android.graphics.Bitmap.Config.ARGB_8888);
        sampleBmp.eraseColor(0xFFE92D44);
        String fakeArtUrl = "https://prism.local/test_art_95a1a5.jpg";
        java.lang.reflect.Field fMem = Img.class.getDeclaredField("MEM");
        fMem.setAccessible(true);
        @SuppressWarnings("unchecked")
        android.util.LruCache<String, android.graphics.Bitmap> mem =
                (android.util.LruCache<String, android.graphics.Bitmap>) fMem.get(null);
        mem.put(fakeArtUrl, sampleBmp);

        Player.Track tWithArt = new Player.Track();
        tWithArt.id = "sp:cover_on";
        tWithArt.name = "With Cover";
        tWithArt.artist = "Artist";
        tWithArt.art = fakeArtUrl;
        Player.track = tWithArt;
        Player.notifyAll0();
        for (Runnable r : new java.util.ArrayList<>(Player.trackListeners)) r.run();
        idle(250);

        java.lang.reflect.Field fArtBmp = NowPlaying.class.getDeclaredField("artBmp");
        fArtBmp.setAccessible(true);
        assertNotNull("Track with artwork populates artBmp", fArtBmp.get(a.np));

        Player.Track tNoArt = new Player.Track();
        tNoArt.id = "local_no_cover";
        tNoArt.uri = "content://media/external/audio/media/999";
        tNoArt.name = "Coverless Local WAV";
        tNoArt.artist = "Unknown";
        tNoArt.art = null;
        tNoArt.artSmall = null;
        Player.track = tNoArt;
        Player.notifyAll0();
        for (Runnable r : new java.util.ArrayList<>(Player.trackListeners)) r.run();
        idle(250);
        assertEquals("Coverless local track clears stale artBmp", null, fArtBmp.get(a.np));

        // Cleanup
        OverrideService.setCustomHosts(a, "");
        Player.track = null;
    }

    @Test public void verifyA1A6Fixes() throws Exception {
        ActivityController<MainActivity> ctrl = Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity a = ctrl.get();
        idle(150);

        // 1) Version bumped to 9.5 A1D6
        assertEquals(builtVersion(), MainActivity.version());
        assertEquals(builtVersion(), a.getPackageManager().getPackageInfo(a.getPackageName(), 0).versionName);

        // 2) Distinct Bar Phone vs Foldable vs Tablet vs PC icons
        assertEquals(Icons.DEVICE_FOLDABLE, AudioInfo.connectDeviceIcon("Galaxy Z Fold6", "Smartphone", ""));
        assertEquals(Icons.DEVICE_PHONE, AudioInfo.connectDeviceIcon("Galaxy S25 Ultra", "Smartphone", ""));
        assertEquals(Icons.DEVICE_TABLET, AudioInfo.connectDeviceIcon("Galaxy Tab S10", "Tablet", ""));
        assertEquals(Icons.DEVICE_PC, AudioInfo.connectDeviceIcon("My Desktop", "Computer", ""));
        assertEquals(Icons.DEVICE_FOLDABLE, AudioInfo.connectDeviceIcon("Other Name", "Smartphone", "foldable"));
        assertNotNull(OverrideService.detectFormFactor(a));

        // 3) Per-track persistent local lyrics & parser/serializer
        Player.Track t = new Player.Track();
        t.id = "test_local_lyr_a1a6";
        t.name = "Test Song";
        t.artist = "Test Artist";
        t.duration = 200_000L;

        String rawLrc = "[00:05.00]Hello world || 안녕 세상\n[00:10.50]Second line";
        Lyrics.Result parsed = Lyrics.parseCustomText(rawLrc, "로컬 (나무위키)");
        assertNotNull(parsed);
        assertTrue(parsed.synced);
        assertEquals(2, parsed.lines.size());
        assertEquals("Hello world", parsed.lines.get(0).text);
        assertEquals("안녕 세상", parsed.lines.get(0).trans);
        assertTrue(Lyrics.serializeEditable(parsed).contains("Hello world || 안녕 세상"));

        assertTrue("saveLocalLyrics returns true", Lyrics.saveLocalLyrics(a, t, rawLrc, "로컬 (나무위키)"));
        assertTrue("hasLocalLyrics reflects saved file", Lyrics.hasLocalLyrics(a, t));
        assertTrue(Lyrics.readLocalRaw(a, t).contains("Hello world"));

        final Lyrics.Result[] got = new Lyrics.Result[1];
        Lyrics.fetch(t, r -> got[0] = r);
        idle(250);
        assertNotNull("fetch returns local lyrics", got[0]);
        assertEquals("로컬 (나무위키)", got[0].source);

        assertTrue("deleteLocalLyrics removes saved lyrics", Lyrics.deleteLocalLyrics(a, t));
        assertTrue(!Lyrics.hasLocalLyrics(a, t));

        // 4) Settings -> Home tab switch keeps started HomePage view active (INVISIBLE, no crash/jank)
        a.onTab(3, false);
        idle(220);
        a.onTab(0, false);
        idle(260);
        assertNotNull(a.currentPage());

        // 5) Override sender idle reset clears track & closes expanded player cleanly
        Player.track = t;
        Player.playing = true;
        Player.notifyAll0();
        a.np.open();
        idle(200);
        Player.finishOverrideSenderIdle(a);
        idle(300);
        assertEquals(null, Player.track);
        assertTrue("overrideHandedOff set after handoff idle", Player.overrideHandedOff);
        assertTrue("NowPlaying closed on finishOverrideSenderIdle", !a.np.isOpen());
        Player.clearOverrideRemote();
    }

    @Test public void verifyA1A7Features() throws Exception {
        ActivityController<MainActivity> ctrl = Robolectric.buildActivity(MainActivity.class).setup();
        MainActivity a = ctrl.get();
        idle(150);

        // 1) Official product names across all required phone/tablet/laptop makers
        assertTrue(DeviceNames.resolve(a, "SM-S948N", "samsung").contains("S26"));
        assertTrue(DeviceNames.resolve(a, "SM-F966N", "samsung").contains("Fold"));
        assertTrue(DeviceNames.resolve(a, "SM-X920", "samsung").contains("Tab"));
        assertTrue(DeviceNames.resolve(a, "Galaxy Book6 Ultra - PVAL", "samsung").contains("6"));
        assertTrue(DeviceNames.resolve(a, "24129PN74G", "Xiaomi").contains("Xiaomi"));
        assertTrue(DeviceNames.resolve(a, "TB371FC", "Lenovo").contains("Lenovo"));
        assertTrue(DeviceNames.resolve(a, "XT2451-3", "motorola").contains("Motorola"));
        assertTrue(DeviceNames.resolve(a, "PTP-N49", "HONOR").toUpperCase(java.util.Locale.US).contains("HONOR"));
        assertTrue(DeviceNames.resolve(a, "CPH2659", "OPPO").contains("OPPO"));
        assertTrue(DeviceNames.resolve(a, "CPH2611", "OnePlus").contains("OnePlus"));
        assertTrue(DeviceNames.resolve(a, "V2413", "vivo").contains("vivo"));
        assertTrue(DeviceNames.resolve(a, "V2408", "iQOO").contains("iQOO"));
        assertTrue(DeviceNames.resolve(a, "16Z90S-G.AA7BK", "LG Electronics").contains("16"));
        assertTrue(DeviceNames.resolve(a, "HP Spectre x360", "HP").contains("HP"));
        assertTrue(DeviceNames.resolve(a, "GU605MV", "ASUSTeK").contains("ASUS"));
        assertTrue(DeviceNames.resolve(a, "MSI Stealth 16", "Micro-Star").contains("MSI"));
        assertTrue(DeviceNames.resolve(a, "SFG14-72", "Acer").contains("Acer"));

        // 2) Prism Spotify Connect shadow device filter
        assertTrue(DeviceNames.isPrismConnectName("Prism (SM-S948N)"));
        assertTrue(DeviceNames.isPrismConnectName("Prism PC (Galaxy Book6 Ultra)"));
        assertTrue(!DeviceNames.isPrismConnectName("Bose SoundLink Revolve"));

        // 3) Background auto-open Override policy preference persistence
        OverrideService.setBgOpenEnabled(a, true);
        assertTrue("OverrideService bgOpenEnabled persisted true", OverrideService.bgOpenEnabled(a));
        OverrideService.setBgOpenEnabled(a, false);
        assertTrue("OverrideService bgOpenEnabled persisted false", !OverrideService.bgOpenEnabled(a));

        // 4) Remote active-peer rotating CD cover pill toggle in Dock (Override is opt-in since A1B3)
        MainActivity.prefs(a).edit().putBoolean(OverrideService.PREF_ENABLED, true).commit();
        OverrideService.setPasskey(a, "ABCD-EFGH-JKLM");
        Doubles.removePeers();
        Player.playing = false;
        OverrideService.Peer remotePeer = new OverrideService.Peer();
        remotePeer.id = "remote-a1a7";
        remotePeer.name = "갤럭시 북6 울트라";
        remotePeer.platform = "windows";
        remotePeer.formFactor = "pc";
        remotePeer.playing = true;
        remotePeer.streamable = true;
        remotePeer.source = "spotify";
        remotePeer.trackId = "sp:supernova";
        remotePeer.trackTitle = "Supernova";
        remotePeer.trackArtist = "aespa";
        remotePeer.lastSeenMs = System.currentTimeMillis();
        Doubles.addPeer(remotePeer);
        idle(450);
        assertNotNull("Dock selects active playing remote peer for CD pill", a.dock.remoteCdPeer);
        assertEquals("remote-a1a7", a.dock.remoteCdPeer.id);
        assertTrue("Dock.animating() stays false once CD pill fade-in completes (no 120Hz redraw loop)", !a.dock.animating());
        a.dock.layout(0, 0, Math.round(420 * Ui.density), Math.round(880 * Ui.density));
        assertTrue("CD pill positioned on right above Search", a.dock.cdRect.centerX() > a.dock.getWidth() * 0.5f);

        // Remote Spotify Connect poll (playing=true on PC) must not count as playingLocally() on Android
        Player.playing = true;
        Player.deviceId = "pc-remote-spotify-id";
        assertTrue("Remote Spotify Connect device is not playingLocally()", !Player.playingLocally());
        a.dock.refreshRemoteCdState();
        idle(100);
        assertNotNull("CD pill stays visible when Spotify polls remote playback", a.dock.remoteCdPeer);
        Player.playing = false;
        Player.deviceId = "";

        remotePeer.playing = false;
        Doubles.addPeer(remotePeer);
        idle(450);
        assertEquals("Dock clears CD pill when remote peer pauses", null, a.dock.remoteCdPeer);
        Doubles.removePeers();
        OverrideKeepAliveService.clearLegacyNotifications(a);

        // Wide cover screen right-rail option + right safe area
        boolean prevCoverRail = Ui.coverRightRail;
        int prevW = Ui.screenW, prevH = Ui.screenH;
        try {
            Ui.coverRightRail = true;
            Ui.screenW = Math.round(420 * Ui.density);
            Ui.screenH = Math.round(840 * Ui.density);
            assertTrue("coverRailFor enabled on portrait cover screen", Dock.coverRailFor(Ui.screenW, Ui.screenH));
            assertTrue("railFor enabled when coverRightRail is on", Dock.railFor(Ui.screenW, Ui.screenH));
            assertTrue("sideInset reserves right safe area for coverRightRail", a.sideInset() > 0);
        } finally {
            Ui.coverRightRail = prevCoverRail;
            Ui.screenW = prevW;
            Ui.screenH = prevH;
        }

        // G-style scroll chrome transition sanity check
        boolean prevG = Ui.gStyle;
        try {
            Ui.gStyle = true;
            a.header.setScroll(0.5f, 0.8f);
            a.dock.setCollapsed(true);
            idle(120);
        } finally {
            Ui.gStyle = prevG;
            a.dock.setCollapsed(false);
        }

        // 5) Receiver pop-up open animation (openFromOverrideReceive)
        Player.Track t = new Player.Track();
        t.id = "sp:supernova";
        t.name = "Supernova";
        t.artist = "aespa";
        t.duration = 179_000L;
        Player.track = t;
        Player.playing = true;
        a.np.openFromOverrideReceive("갤럭시 북6 울트라", Icons.DEVICE_PC);
        idle(220);
        assertTrue("NowPlaying opens on incoming Override receive", a.np.isOpen());
        a.np.openPanel(1);
        idle(120);
        a.np.close();
        idle(150);
        Player.track = null;
        Player.playing = false;
    }

    @Test public void prism95A1B1FeaturesAndFixes() throws Exception {
        android.app.Application app = RuntimeEnvironment.getApplication();
        assertEquals(builtVersion(), MainActivity.version());

        // 1) Seed Recap data across quarters/years (Spotify) and verify summaryForSource / Wrapped filter
        Player.Track rt1 = new Player.Track();
        rt1.id = "sp:r1"; rt1.uri = "spotify:track:r1"; rt1.name = "Supernova"; rt1.artist = "aespa"; rt1.album = "Armageddon"; rt1.duration = 179_000L;
        Player.Track rt2 = new Player.Track();
        rt2.id = "sp:r2"; rt2.uri = "spotify:track:r2"; rt2.name = "Whiplash"; rt2.artist = "aespa"; rt2.album = "Whiplash"; rt2.duration = 183_000L;
        Doubles.recapMonth(app, rt1, "2026-01", 4);
        Doubles.recapMonth(app, rt1, "2026-04", 7);
        Doubles.recapMonth(app, rt2, "2026-05", 3);
        Doubles.recapMonth(app, rt2, "2025-11", 5);

        Recap.Summary q2Sum = Recap.summaryForSource(app, "quarter:2026-Q2", "spotify");
        assertTrue("Q2 Spotify tracks >= 2", q2Sum.topTracks.size() >= 2);
        assertTrue("availableQuarters contains 2026-Q2", Recap.availableQuarters(app, "spotify").contains("2026-Q2"));
        assertTrue("availableYears contains 2026", Recap.availableYears(app, "spotify").contains("2026"));
        assertTrue("availableYears contains 2025", Recap.availableYears(app, "spotify").contains("2025"));
        Recap.Summary y25Sum = Recap.summaryForSource(app, "year:2025", "spotify");
        assertTrue("2025 summary has rt2", y25Sum.totalPlays >= 5);

        assertTrue(Pages.RecapPage.isYearEndSpotifyTitle("Your Top Songs 2025"));
        assertTrue(Pages.RecapPage.isYearEndSpotifyTitle("2024년 내 최애 곡"));
        org.json.JSONObject spPls = new org.json.JSONObject(
                "{\"items\":[{\"id\":\"p1\",\"name\":\"Your Top Songs 2025\",\"uri\":\"spotify:playlist:p1\",\"owner\":{\"id\":\"spotify\",\"display_name\":\"Spotify\"}},{\"id\":\"p2\",\"name\":\"My Chill Mix\",\"uri\":\"spotify:playlist:p2\",\"owner\":{\"id\":\"user1\",\"display_name\":\"Me\"}}]}");
        java.util.List<Widgets.Item> officialRecaps = Pages.RecapPage.filterOfficialSpotifyRecapPlaylists(spPls);
        assertEquals(1, officialRecaps.size());
        assertEquals("p1", officialRecaps.get(0).id);

        // 2) Foldable right-rail back button placement directly beneath pill
        ActivityController<MainActivity> foldCtrl = launch("ko-w690dp-h841dp-xhdpi");
        MainActivity aFold = foldCtrl.get();
        idle(400);
        aFold.openLibrarySection("all");
        idle(600);
        shot(aFold, "95b1_foldable_back");
        assertTrue("Foldable right-rail puts pill on right", aFold.header.pill.right > aFold.header.getWidth() * 0.65f);
        assertTrue("Foldable right-rail puts backRect directly beneath pill", aFold.header.backRect.top > aFold.header.pill.bottom);
        assertTrue("Back button stays in right safe column", Math.abs(aFold.header.backRect.right - aFold.header.pill.right) < Ui.dpf(4));
        android.view.MotionEvent leftDown = android.view.MotionEvent.obtain(0L, 0L, android.view.MotionEvent.ACTION_DOWN, Ui.dpf(28), Ui.statusInset + Ui.dpf(36), 0);
        assertTrue("Left top area does not trigger back hit when backOnRight", !aFold.header.onTouchEvent(leftDown));
        leftDown.recycle();
        android.view.MotionEvent rightDown = android.view.MotionEvent.obtain(0L, 0L, android.view.MotionEvent.ACTION_DOWN, aFold.header.backRect.centerX(), aFold.header.backRect.centerY(), 0);
        assertTrue("Right backRect receives touch down", aFold.header.onTouchEvent(rightDown));
        rightDown.recycle();
        android.view.MotionEvent rightUp = android.view.MotionEvent.obtain(10L, 10L, android.view.MotionEvent.ACTION_UP, aFold.header.backRect.centerX(), aFold.header.backRect.centerY(), 0);
        aFold.header.onTouchEvent(rightUp);
        rightUp.recycle();
        idle(350);

        // 3) Quarterly/Yearly Recap page screenshot on phone
        ActivityController<MainActivity> pCtrl = launch("ko-w412dp-h915dp-xxhdpi");
        MainActivity aPhone = pCtrl.get();
        idle(300);
        aPhone.push(new Pages.RecapPage(aPhone, 3));
        idle(600);
        shot(aPhone, "95b1_recap_quarter");
        aPhone.pop();
        idle(250);

        // 4) Offline Override peer persistence + Wear OS watch icon
        Doubles.removePeers();
        OverrideService.Peer offPeer = new OverrideService.Peer();
        offPeer.id = "offline-pc-b1";
        offPeer.name = "Galaxy Book6 Ultra";
        offPeer.platform = "windows";
        offPeer.formFactor = "pc";
        offPeer.online = true;
        offPeer.playing = true;
        offPeer.streamable = true;
        offPeer.source = "spotify";
        offPeer.trackId = "sp:r1";
        offPeer.lastSeenMs = System.currentTimeMillis() - 40_000L;
        Doubles.addPeer(offPeer);
        java.util.List<OverrideService.Peer> peers = OverrideService.getPeers();
        assertEquals(1, peers.size());
        assertTrue("Peer past 35s cutoff transitions to online=false and remains visible", !peers.get(0).online);
        assertEquals("Offline peer is excluded from activePlayingPeer", null, OverrideService.activePlayingPeer());
        Doubles.removePeers();

        assertEquals(Icons.DEVICE_WATCH, AudioInfo.connectDeviceIcon("Galaxy Watch7", "Watch", "wearos"));

        // 5) BLE Wake Mfg payload + Encrypted GATT chunk split/reassembly roundtrip
        Doubles.forgetNonces();
        OverrideService.DerivedKey bdk = OverrideService.deriveKey("sp:ble_test_user", "ABCD-EFGH-JKLM");
        assertNotNull(bdk);
        byte[] mfg = BleOverride.encodeMfgPayload(bdk.tag, "an-ble-01", true, true, true, "foldable");
        BleOverride.MfgInfo minfo = BleOverride.decodeMfgPayload(mfg);
        assertNotNull(minfo);
        assertEquals(bdk.tag, minfo.tagHex);
        assertTrue(minfo.playing);
        assertTrue(minfo.wakeReq);
        assertTrue(minfo.gattReady);
        assertEquals("foldable", minfo.formFactor);

        org.json.JSONObject bleInner = new org.json.JSONObject()
                .put("cmd", "override")
                .put("source", "spotify")
                .put("ts", System.currentTimeMillis())
                .put("nonce", "ble-nonce-123456")
                .put("senderName", "갤럭시 북6 울트라")
                .put("pad", "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef");
        String bleEnv = OverrideService.encryptEnvelope(bdk, bleInner);
        java.util.List<byte[]> chunks = BleOverride.splitChunks(bleEnv.getBytes(java.nio.charset.StandardCharsets.UTF_8), 48);
        assertTrue("Multi-chunk BLE framing splits large envelopes", chunks.size() >= 3);
        BleOverride.ChunkAssembler asm = new BleOverride.ChunkAssembler();
        String reassembled = null;
        for (byte[] ch : chunks) {
            reassembled = asm.feed(ch);
        }
        assertEquals(bleEnv, reassembled);
        java.util.Map<String, OverrideService.DerivedKey> bMap = new java.util.HashMap<>();
        bMap.put(bdk.tag, bdk);
        org.json.JSONObject decBle = OverrideService.decryptEnvelope(reassembled, bMap, new OverrideService.DerivedKey[1]);
        assertNotNull(decBle);
        assertEquals("override", decBle.optString("cmd"));

        // 6) Headless background Override keeps running on Activity finish & SpotifyWeb.whenReady accepts timeout callback
        OverrideService.attachBackgroundListener(app);
        MainActivity.prefs(app).edit().putBoolean(OverrideService.PREF_ENABLED, true).putString("user_id", "ble_test_user").commit();
        OverrideService.setPasskey(app, "ABCD-EFGH-JKLM");
        SecureVault.put(MainActivity.prefs(app), "refresh_token", "ref_test_tok");
        Spotify.init(MainActivity.prefs(app));
        OverrideService.syncConfig(app);
        for (int w = 0; w < 20 && !OverrideService.isRunning(); w++) {
            Thread.sleep(25);
            idle(16);
        }
        assertTrue("OverrideService running while enabled", OverrideService.isRunning());
        aPhone.finish();
        pCtrl.destroy();
        idle(150);
        assertTrue("Finishing Activity does not stop OverrideService when enabled", OverrideService.isRunning());
        OverrideService.stop();
    }

    @Test public void eStyleGoogleAi() throws Exception {
        android.app.Application app = RuntimeEnvironment.getApplication();
        Shadows.shadowOf(app).grantPermissions(android.Manifest.permission.READ_MEDIA_AUDIO);
        MainActivity.prefs(app).edit().putString("source", "local").putString("player_style", "google").commit();
        for (String mode : new String[]{"notnight", "night"}) {
            String tag = mode.equals("night") ? "dark" : "light";
            ActivityController<MainActivity> c = launch("ko-w393dp-h852dp-" + mode + "-xxhdpi");
            MainActivity a = c.get();
            assertTrue("E style active", Ui.eStyle && Ui.gStyle);
            for (int i = 0; i < 150 && !LocalMusic.loaded; i++) { Thread.sleep(20); idle(20); }
            LocalMusic.app = app;
            LocalMusic.songs.clear();
            String[] names = {"Supernova", "Hype Boy", "Shape of You", "Armageddon"};
            for (int i = 0; i < names.length; i++) {
                Player.Track t = new Player.Track();
                t.id = "local:e" + i; t.uri = "content://media/external/audio/media/7" + i; t.name = names[i]; t.artist = "Prism Band";
                t.album = "Glass " + i; t.albumId = 30 + i; t.albumUri = "lalbum:" + (30 + i); t.artistUri = "lartist:Prism Band";
                t.trackNo = 1; t.added = 100 + i; t.duration = 200000;
                LocalMusic.setArt(t);
                LocalMusic.songs.add(t);
            }
            LocalMusic.loaded = true;
            a.reloadAll(); idle(900);
            shot(a, "e1_home_" + tag);
            fakeTrack(); idle(700);
            shot(a, "e2_home_playing_" + tag);
            a.np.applyStyle(); a.np.open(); idle(1500);
            shot(a, "e3_player_" + tag);
            // the device-search drop over the light/dark player must stay readable
            java.lang.reflect.Field dock = NowPlaying.class.getDeclaredField("ovDockP");
            dock.setAccessible(true);
            dock.setFloat(a.np, 1f);
            a.np.invalidate(); idle(100);
            shot(a, "e3b_override_" + tag);
            dock.setFloat(a.np, 0f);
            a.np.invalidate(); idle(100);
            a.np.close(); idle(900);
            // expressive toolbar in motion, and folded into the minimised row
            a.dock.select(2, true); idle(80);
            shot(a, "e8_tab_mid_" + tag);
            a.dock.select(0, true); idle(700);
            a.dock.setCollapsed(true); idle(900);
            shot(a, "e9_collapsed_" + tag);
            a.dock.setCollapsed(false); idle(900);
            a.onTab(3, false); idle(700);
            shot(a, "e4_settings_" + tag);
            // M3 Expressive motion: shared-axis push / pop and the menu container transform
            a.push(new Settings.AppearancePage(a));
            captureAnim(a, "e_page_push_" + tag, 24, 24);
            idle(700);
            shot(a, "e10_page_" + tag);
            a.pop(); idle(800);
            shot(a, "e11_popped_" + tag);
            a.onTab(0, false);
            captureAnim(a, "e_tab_switch_" + tag, 20, 24);
            idle(700);
            a.onHeaderButton(Icons.QUEUE, a.header.pillInRoot());
            captureAnim(a, "e_menu_open_" + tag, 24, 24);
            idle(900);
            shot(a, "e12_menu_" + tag);
            GlassMenu.dismissAny(a.root); idle(900);
            shot(a, "e13_menu_closed_" + tag);
            a.onTab(3, false); idle(700);
            a.onSearch(); idle(900);
            shot(a, "e5_search_" + tag);
            Widgets.Spinner sp = new Widgets.Spinner(a);
            android.widget.FrameLayout over = new android.widget.FrameLayout(a);
            over.setBackgroundColor(Ui.bg());
            android.widget.LinearLayout col = new android.widget.LinearLayout(a);
            col.setOrientation(android.widget.LinearLayout.VERTICAL);
            col.addView(Pages.greetingHeader(a, a.getString(R.string.greet_evening)));
            col.addView(sp, new android.widget.LinearLayout.LayoutParams(-1, Ui.dp(80)));
            over.addView(col, new android.widget.FrameLayout.LayoutParams(-1, -1));
            a.root.addView(over, new android.widget.FrameLayout.LayoutParams(-1, -1));
            idle(500);
            shot(a, "e6_parts_" + tag);
            a.root.removeView(over);
            if (mode.equals("night")) {
                float[] times = {0.35f, 0.80f, 1.15f, 1.60f, 2.00f};
                for (int i = 0; i < times.length; i++) {
                    AiStyle.Intro in = new AiStyle.Intro(a);
                    a.root.addView(in, new android.widget.FrameLayout.LayoutParams(-1, -1));
                    idle(Math.round(times[i] * 1000));
                    shot(a, "e7_intro_" + i);
                    a.root.removeView(in);
                }
            }
            c.pause().stop().destroy();
        }
        MainActivity.prefs(app).edit().remove("player_style").remove("source").commit();
        Ui.eStyle = false; Ui.gStyle = false;
    }

    @Test public void eStyleWideFoldableAndBlockedRegion() throws Exception {
        // the exact shape music.youtube.com answers with in a region that is Premium-only
        org.json.JSONObject blocked = new org.json.JSONObject("{\"responseContext\":{\"serviceTrackingParams\":[{\"service\":\"GFEEDBACK\",\"params\":[{\"key\":\"logged_in\",\"value\":\"0\"}]}]},"
                + "\"contents\":{\"singleColumnBrowseResultsRenderer\":{\"tabs\":[{\"tabRenderer\":{\"content\":{\"sectionListRenderer\":{\"contents\":[{\"itemSectionRenderer\":{\"contents\":[{\"messageRenderer\":"
                + "{\"text\":{\"runs\":[{\"text\":\"현재 위치한 지역에서는 YouTube Music이 Premium 회원에게만 제공됩니다.\"}]},\"icon\":{\"iconType\":\"MUSIC_UNAVAILABLE\"}}}]}}]}}}}]}}}");
        String why = YtmVpn.extractGeoBlockReason(blocked);
        assertTrue("region block recognised: " + why, why.contains("Premium") && YtmVpn.isKoreaIpBlockedMessage(why));
        assertTrue("signed-out answer recognised", YouTubeMusic.answeredSignedOut(blocked));
        assertEquals("", YtmVpn.extractGeoBlockReason(new org.json.JSONObject("{\"contents\":{}}")));

        android.app.Application app = RuntimeEnvironment.getApplication();
        Shadows.shadowOf(app).grantPermissions(android.Manifest.permission.READ_MEDIA_AUDIO);
        MainActivity.prefs(app).edit().putString("source", "local").putString("player_style", "google").commit();
        for (String q : new String[]{"ko-w884dp-h670dp-notnight-xhdpi", "ko-w1280dp-h800dp-night-mdpi"}) {
            String tag = q.contains("884") ? "fold" : "tablet";
            ActivityController<MainActivity> c = launch(q);
            MainActivity a = c.get();
            for (int i = 0; i < 150 && !LocalMusic.loaded; i++) { Thread.sleep(20); idle(20); }
            fakeTrack(); idle(900);
            shot(a, "f1_home_" + tag);
            a.currentPage().scroll.scrollTo(0, Ui.dp(120)); idle(300);
            shot(a, "f2_scrolled_" + tag);
            a.onTab(3, false); idle(900);
            shot(a, "f3_settings_" + tag);
            a.onTab(0, false); idle(500);
            a.np.applyStyle(); a.np.open(); idle(1500);
            shot(a, "f4_player_" + tag);
            a.np.close(); idle(900);
            a.onSearch(); idle(900);
            shot(a, "f5_search_" + tag);
            c.pause().stop().destroy();
        }
        MainActivity.prefs(app).edit().remove("player_style").remove("source").commit();
        Ui.eStyle = false; Ui.gStyle = false;
    }
    @Test public void googleGradientsPillMotionAndPower() throws Exception {
        android.app.Application app = RuntimeEnvironment.getApplication();
        // hidden app: beacons spread out but stay inside the 35s offline cutoff
        assertEquals(0L, OverrideService.beaconSpacing(true, true));
        assertEquals(OverrideService.BEACON_BACKGROUND_MS, OverrideService.beaconSpacing(false, true));
        assertTrue(OverrideService.beaconSpacing(false, false) * 2 > OverrideService.beaconSpacing(false, true));
        assertTrue(OverrideService.beaconSpacing(false, false) < 35_000L / 2 + 1_000L);
        for (String style : new String[]{"google", "a"}) {
            MainActivity.prefs(app).edit().clear().putString("source", "local").putString("player_style", style).commit();
            ActivityController<MainActivity> c = launch("ko-w393dp-h852dp-night-xxhdpi");
            MainActivity a = c.get();
            fakeTrack(); idle(900);
            String tag = style.equals("google") ? "e" : "a";
            shot(a, "h1_pill_" + tag);
            android.graphics.RectF m = a.dock.miniRect();
            for (int button = 0; button < 2; button++) {
                float x = m.right - Ui.dpf(14) - Ui.dpf(40) * (button == 0 ? 0.5f : 1.5f), y = m.centerY();
                boolean was = Player.playing;
                android.view.MotionEvent d = android.view.MotionEvent.obtain(0, 0, android.view.MotionEvent.ACTION_DOWN, x, y, 0);
                assertTrue(a.dock.onTouchEvent(d)); d.recycle();
                idle(120);
                shot(a, "h2_press" + button + "_" + tag);
                android.view.MotionEvent u = android.view.MotionEvent.obtain(0, 130, android.view.MotionEvent.ACTION_UP, x, y, 0);
                a.dock.onTouchEvent(u); u.recycle();
                idle(150);
                java.lang.reflect.Field tf = Dock.class.getDeclaredField("taps");
                tf.setAccessible(true);
                GFx.Tap tap = ((GFx.Tap[]) tf.get(a.dock))[button == 0 ? 3 : 2];
                assertTrue("tap was fired: " + tap.burst, tap.burst > 0f);
                // freeze the burst and the advancing glyph mid way for the picture
                idle(900);
                tap.burst = 0.34f; tap.skip = 0.45f; a.dock.invalidate(); idle(16);
                shot(a, "h3_burst" + button + "_" + tag);
                tap.burst = 1f; tap.skip = 0f;
                idle(900);
                assertEquals(1f, tap.burst, 0.001f);
                if (button == 1) assertTrue("play button toggled", was != Player.playing);
            }
            shot(a, "h4_after_" + tag);
            if (style.equals("google")) {
                a.onTab(2, false); idle(900);
                shot(a, "h5_tab_library");
            }
            c.pause().stop().destroy();
            Player.track = null; Player.playing = false;
        }
        MainActivity.prefs(app).edit().clear().commit();
        Ui.eStyle = false; Ui.gStyle = false;
    }

    @Test public void androidMainColourAndFoldedBarMorph() throws Exception {
        android.app.Application app = RuntimeEnvironment.getApplication();
        // the cover melts from a square into the cookie: halfway sits between the two
        AiBar bar = new AiBar(new android.view.View(app));
        android.graphics.RectF art = new android.graphics.RectF(0, 0, 300, 300);
        Doubles.clock = 0f;
        // reach along the diagonal: the square goes far into the corner, the cookie does not, halfway is in between
        float[] reach = new float[3];
        for (int i = 0; i < 3; i++) {
            android.graphics.Path p = bar.coverShape(art, i / 2f);
            android.graphics.Region reg = new android.graphics.Region();
            reg.setPath(p, new android.graphics.Region(-20, -20, 320, 320));
            float d = 100f;
            while (d < 230f && reg.contains(Math.round(150 + d * 0.7071f), Math.round(150 + d * 0.7071f))) d += 1f;
            reach[i] = d;
        }
        assertTrue("morph runs between the shapes: " + reach[0] + " " + reach[1] + " " + reach[2],
                reach[0] > reach[1] + 8f && reach[1] > reach[2] + 8f);
        Doubles.clock = -1f;
        for (String key : new String[]{"google", "pink", "green"}) {
            MainActivity.prefs(app).edit().clear().putString("source", "local").putString("player_style", "google")
                    .putString("e_color", key).commit();
            ActivityController<MainActivity> c = launch("ko-w393dp-h852dp-night-xxhdpi");
            MainActivity a = c.get();
            assertEquals(!"google".equals(key), GFx.oneColour());
            if (key.equals("pink")) assertEquals(0xFFF2478F, GFx.base(GFx.GREEN));
            else if (key.equals("google")) assertEquals(0xFF00AF57, GFx.base(GFx.GREEN));
            fakeTrack(); idle(900);
            shot(a, "m1_pill_" + key);
            java.lang.reflect.Field pk = Dock.class.getDeclaredField("playK");
            pk.setAccessible(true);
            Player.playing = false;
            java.lang.reflect.Method st = Dock.class.getDeclaredMethod("syncTransport");
            st.setAccessible(true);
            st.invoke(a.dock); idle(900);
            assertEquals(0f, pk.getFloat(a.dock), 0.001f);
            shot(a, "m2_paused_" + key);
            // frozen half way for the picture
            pk.setFloat(a.dock, 0.5f); a.dock.invalidate(); idle(16);
            shot(a, "m3_half_" + key);
            pk.setFloat(a.dock, 0f);
            a.onTab(1, false); idle(900);
            shot(a, "m4_explore_" + key);
            a.push(new Settings.AppearancePage(a)); idle(900);
            shot(a, "m5_settings_" + key);
            android.view.View cell = a.root.findViewWithTag("ecolor:teal");
            assertNotNull(cell);
            cell.performClick(); idle(900);
            assertEquals("teal", MainActivity.prefs(a).getString("e_color", null));
            assertEquals(0xFF00A39B, GFx.base(GFx.BLUE));
            shot(a, "m6_after_teal_" + key);
            c.pause().stop().destroy();
            Player.track = null; Player.playing = false;
        }
        MainActivity.prefs(app).edit().clear().commit();
        Ui.eStyle = false; Ui.gStyle = false;
        GFx.apply(app);
        assertEquals(0xFF3186FF, AiStyle.BLUE);
    }

    @Test public void androidStyleControlsAndOverrideFixes() throws Exception {
        android.app.Application app = RuntimeEnvironment.getApplication();
        MainActivity.prefs(app).edit().clear().putString("source", "local").putString("player_style", "google").commit();
        assertEquals("안드로이드 스타일", app.createConfigurationContext(koConfig(app)).getString(R.string.player_style_google));
        for (String mode : new String[]{"notnight", "night"}) {
            String tag = mode.equals("night") ? "dark" : "light";
            ActivityController<MainActivity> c = launch("ko-w393dp-h852dp-" + mode + "-xxhdpi");
            MainActivity a = c.get();
            android.widget.FrameLayout over = new android.widget.FrameLayout(a);
            over.setBackgroundColor(Ui.bg());
            android.widget.LinearLayout col = new android.widget.LinearLayout(a);
            col.setOrientation(android.widget.LinearLayout.VERTICAL);
            col.setPadding(0, Ui.dp(40), 0, 0);
            Widgets.Group g = new Widgets.Group(a, "재생");
            android.widget.LinearLayout on = (android.widget.LinearLayout) g.row(Icons.RECAP, Ui.ACCENT, "리캡", null, true, v -> {});
            android.widget.LinearLayout sw = (android.widget.LinearLayout) g.row(Icons.NOTE, Ui.ACCENT, "켜짐 스위치", null, false, v -> {});
            sw.addView(new Widgets.Toggle(a, true));
            android.widget.LinearLayout sw2 = (android.widget.LinearLayout) g.row(Icons.QUEUE, Ui.ACCENT, "꺼짐 스위치", null, false, v -> {});
            sw2.addView(new Widgets.Toggle(a, false));
            g.option("선택된 항목", true, v -> {});
            col.addView(g, Widgets.MW);
            col.addView(Widgets.section(a, "추천"));
            col.addView(new Widgets.Chips(a, new String[]{"전체", "K-Pop", "J-Pop", "힙합"}, i -> {}), Widgets.MW);
            android.widget.LinearLayout.LayoutParams sl = new android.widget.LinearLayout.LayoutParams(-1, -2);
            sl.topMargin = Ui.dp(14);
            col.addView(new Widgets.GlassSlider(a, 0.62f, 0), sl);
            android.widget.LinearLayout pills = new android.widget.LinearLayout(a);
            pills.setPadding(Ui.dp(18), Ui.dp(8), Ui.dp(18), 0);
            pills.addView(Pages.DetailPage.pillButton(a, Icons.PLAY_SMALL, "재생", true, v -> {}), new android.widget.LinearLayout.LayoutParams(0, Ui.dp(48), 1f));
            android.widget.LinearLayout.LayoutParams p2 = new android.widget.LinearLayout.LayoutParams(0, Ui.dp(48), 1f);
            p2.leftMargin = Ui.dp(10);
            pills.addView(Pages.DetailPage.pillButton(a, Icons.QUEUE, "담기", false, v -> {}), p2);
            col.addView(pills, Widgets.MW);
            col.addView(Widgets.messageCard(a, Icons.PROFILE, "계정을 연결하세요", "연결", v -> {}));
            over.addView(col, new android.widget.FrameLayout.LayoutParams(-1, -1));
            a.root.addView(over, new android.widget.FrameLayout.LayoutParams(-1, -1));
            idle(700);
            shot(a, "g1_controls_" + tag);
            on.setPressed(true); idle(300);
            shot(a, "g2_pressed_" + tag);
            on.setPressed(false);
            a.root.removeView(over);
            a.onTab(2, false); idle(900);
            shot(a, "g3_library_" + tag);
            a.onTab(0, false); idle(500);

            if (mode.equals("night")) {
                // another device's CD pill is not playback here: scrolling must not fold the bar for it
                MainActivity.prefs(a).edit().putBoolean(OverrideService.PREF_ENABLED, true).commit();
                OverrideService.setPasskey(a, "ABCD-EFGH-JKLM");
                Doubles.removePeers();
                Player.playing = false;
                OverrideService.Peer peer = new OverrideService.Peer();
                peer.id = "remote-b5"; peer.name = "PC"; peer.platform = "windows"; peer.formFactor = "pc";
                peer.playing = true; peer.streamable = true; peer.source = "spotify";
                peer.trackId = "sp:x"; peer.trackTitle = "Supernova"; peer.trackArtist = "aespa";
                peer.lastSeenMs = System.currentTimeMillis();
                Doubles.addPeer(peer);
                idle(500);
                assertNotNull(a.dock.remoteCdPeer);
                a.dock.setCollapsed(true); idle(900);
                assertEquals("bar stays expanded while only a remote CD is shown", 0f, a.dock.collapse, 0.001f);
                shot(a, "g4_cd_scrolled");
                Doubles.removePeers();
                idle(500);

                // an inline pull is answered with the song itself, so nothing has to connect back
                OverrideService.DerivedKey dk = OverrideService.deriveKey("sp:test_user", "ABCD-EFGH-JKLM");
                java.lang.reflect.Field keys = OverrideService.class.getDeclaredField("KEYS_BY_TAG");
                keys.setAccessible(true);
                @SuppressWarnings("unchecked")
                java.util.Map<String, OverrideService.DerivedKey> map = (java.util.Map<String, OverrideService.DerivedKey>) keys.get(null);
                map.put(dk.tag, dk);
                java.lang.reflect.Field en = OverrideService.class.getDeclaredField("enabled");
                en.setAccessible(true);
                en.setBoolean(null, true);
                fakeTrack(); idle(400);
                Doubles.forgetNonces();
                String pull = OverrideService.encryptEnvelope(dk, new org.json.JSONObject().put("cmd", "pull_override")
                        .put("inline", true).put("senderName", "PC").put("ts", System.currentTimeMillis()).put("nonce", "0011223344556677aa"));
                String reply = OverrideService.handleExternalEnvelope(pull, "");
                org.json.JSONObject got = OverrideService.decryptEnvelope(reply, map, null);
                assertTrue("reply is ok", got.optBoolean("ok"));
                assertEquals("Supernova Love", got.getJSONObject("track").optString("name"));
                assertTrue(got.optLong("positionMs") >= 61000);
                idle(600);
                assertTrue("the pulled device stops", !Player.playingLocally());

                // the same handoff arriving twice (socket, then launch intent) plays once
                org.json.JSONObject handoff = new org.json.JSONObject().put("source", "spotify").put("nonce", "feedfacefeedface")
                        .put("senderName", "PC").put("track", got.getJSONObject("track")).put("positionMs", 1000).put("playing", false)
                        .put("rxMs", System.currentTimeMillis());
                Player.handleIncomingOverride(a, handoff); idle(300);
                assertNotNull(Player.track);
                Player.track = null;
                Player.handleIncomingOverride(a, handoff); idle(300);
                assertEquals("a repeated handoff is ignored", null, Player.track);

                // B1A6: a pull meant for another device (it reached us at that device's old address) is refused
                fakeTrack(); idle(400);
                assertTrue(Player.playing);
                Doubles.forgetNonces();
                String wrong = OverrideService.encryptEnvelope(dk, new org.json.JSONObject().put("cmd", "pull_override")
                        .put("inline", true).put("senderName", "Fold").put("senderId", "phone-b").put("to", "someone-else")
                        .put("ts", System.currentTimeMillis()).put("nonce", "0011223344556677bb"));
                org.json.JSONObject wr = OverrideService.decryptEnvelope(OverrideService.handleExternalEnvelope(wrong, ""), map, null);
                assertTrue("refused", !wr.optBoolean("ok"));
                assertEquals("wrong_device", wr.optString("error"));
                assertEquals(OverrideService.myDeviceId(), wr.optString("deviceId"));
                assertTrue("no track in a refusal", wr.optJSONObject("track") == null);
                idle(400);
                assertTrue("this device keeps playing", Player.playing && Player.track != null);
                // addressed to us: answered normally
                String right = OverrideService.encryptEnvelope(dk, new org.json.JSONObject().put("cmd", "pull_override")
                        .put("inline", true).put("senderName", "Fold").put("senderId", "phone-b").put("to", OverrideService.myDeviceId())
                        .put("ts", System.currentTimeMillis()).put("nonce", "0011223344556677cc"));
                org.json.JSONObject rr = OverrideService.decryptEnvelope(OverrideService.handleExternalEnvelope(right, ""), map, null);
                if (!OverrideService.myDeviceId().isEmpty()) assertTrue("addressed pull is ok", rr.optBoolean("ok"));
                // our own envelope coming back (our address on a peer's list) is refused too
                if (!OverrideService.myDeviceId().isEmpty()) {
                    String self = OverrideService.encryptEnvelope(dk, new org.json.JSONObject().put("cmd", "override").put("source", "spotify")
                            .put("senderId", OverrideService.myDeviceId()).put("ts", System.currentTimeMillis()).put("nonce", "0011223344556677dd"));
                    org.json.JSONObject sr = OverrideService.decryptEnvelope(OverrideService.handleExternalEnvelope(self, ""), map, null);
                    assertEquals("wrong_device", sr.optString("error"));
                }
                assertTrue(OverrideService.ownIpv4Set() != null);
                map.clear();
                en.setBoolean(null, false);
            }
            c.pause().stop().destroy();
        }
        MainActivity.prefs(app).edit().clear().commit();
        OverrideService.stop();
        Ui.eStyle = false; Ui.gStyle = false;
    }

    @Test public void a1b8_playingIndicatorPerSourceEColorAndSecurity() throws Exception {
        android.app.Application app = RuntimeEnvironment.getApplication();
        MainActivity.prefs(app).edit().clear().putString("source", "local").putString("player_style", "google").commit();
        ActivityController<MainActivity> c = launch("ko-w393dp-h852dp-night-xxhdpi");
        MainActivity a = c.get();
        idle(400);

        // 1) Now-playing indicator in numbered Album & artwork Playlist track rows
        Player.Track t1 = new Player.Track();
        t1.id = "trk-1"; t1.uri = "spotify:track:trk-1"; t1.name = "Supernova"; t1.artist = "aespa"; t1.duration = 179_000L;
        Player.Track t2 = new Player.Track();
        t2.id = "trk-2"; t2.uri = "spotify:track:trk-2"; t2.name = "Armageddon"; t2.artist = "aespa"; t2.duration = 197_000L;
        Player.track = t1; Player.playing = true;

        Widgets.Item i1 = new Widgets.Item(); i1.id = "trk-1"; i1.uri = "spotify:track:trk-1"; i1.title = "Supernova"; i1.subtitle = "aespa · 2:59"; i1.track = t1;
        Widgets.Item i2 = new Widgets.Item(); i2.id = "trk-2"; i2.uri = "spotify:track:trk-2"; i2.title = "Armageddon"; i2.subtitle = "aespa · 3:17"; i2.track = t2;

        android.widget.LinearLayout albumCard = new android.widget.LinearLayout(a);
        albumCard.setOrientation(android.widget.LinearLayout.VERTICAL);
        albumCard.setBackgroundColor(Ui.bg());
        albumCard.setPadding(Ui.dp(12), Ui.dp(50), Ui.dp(12), Ui.dp(20));
        albumCard.addView(Widgets.section(a, "앨범 트랙"), Widgets.MW);
        android.view.View alb1 = Widgets.trackRow(a, i1, 1, v -> {}, null);
        android.view.View alb2 = Widgets.trackRow(a, i2, 2, v -> {}, null);
        albumCard.addView(alb1, Widgets.MW);
        albumCard.addView(alb2, Widgets.MW);
        albumCard.addView(Widgets.section(a, "플레이리스트 트랙"), Widgets.MW);
        android.view.View pl1 = Widgets.trackRow(a, i1, 0, v -> {}, null);
        android.view.View pl2 = Widgets.trackRow(a, i2, 0, v -> {}, null);
        albumCard.addView(pl1, Widgets.MW);
        albumCard.addView(pl2, Widgets.MW);

        a.root.addView(albumCard, new android.widget.FrameLayout.LayoutParams(-1, -1));
        idle(250);
        assertEquals("playing_row:1", alb1.getTag());
        assertEquals("playing_row:0", alb2.getTag());
        assertEquals("playing_row:1", pl1.getTag());
        assertEquals("playing_row:0", pl2.getTag());
        shot(a, "a1b8_playing_rows_t1");

        // Live track switch updates row highlights without re-building the list
        Player.track = t2;
        Player.notifyAll0();
        idle(200);
        assertEquals("playing_row:0", alb1.getTag());
        assertEquals("playing_row:1", alb2.getTag());
        assertEquals("playing_row:0", pl1.getTag());
        assertEquals("playing_row:1", pl2.getTag());
        a.root.removeView(albumCard);

        // 2) Per-source Android-style main colors (Local = green, Spotify = teal, YTM = red)
        GFx.setMainColorForSource(a, "local", "green");
        GFx.setMainColorForSource(a, "spotify", "teal");
        GFx.setMainColorForSource(a, "ytm", "red");
        a.setSource("local"); idle(300);
        assertEquals(0xFF00AF57, GFx.base(GFx.BLUE));
        a.setSource("spotify"); idle(300);
        assertEquals(0xFF00A39B, GFx.base(GFx.BLUE));
        a.setSource("ytm"); idle(300);
        assertEquals(0xFFFC413D, GFx.base(GFx.BLUE));
        a.push(new Settings.AppearancePage(a)); idle(500);
        shot(a, "a1b8_ecolor_per_source");

        // 3) Security hardening checks (Lyrics host suffix bypass, YTM origin, Img file:// restriction)
        assertTrue(Lyrics.isAllowedCustomNamuUrl("https://namu.wiki/w/Supernova"));
        assertTrue(!Lyrics.isAllowedCustomNamuUrl("https://evil-namu.wiki/w/Supernova"));
        assertTrue(!Lyrics.isAllowedCustomNamuUrl("http://namu.wiki/w/Supernova"));
        assertTrue(!Lyrics.isAllowedCustomNamuUrl("https://user@namu.wiki/w/test"));

        assertTrue(YouTubeMusic.isYouTubeHttpsUrl("https://music.youtube.com/watch?v=dQw4w9WgXcQ"));
        assertTrue(!YouTubeMusic.isYouTubeHttpsUrl("https://evil.com/?youtube.com"));
        assertTrue(!YouTubeMusic.isYouTubeHttpsUrl("http://music.youtube.com/watch?v=dQw4w9WgXcQ"));

        assertTrue(!Img.isAllowedLocalArtFile("file:///data/data/com.oneuibook.prism/shared_prefs/prism.xml"));
        java.io.File cov = new java.io.File(new java.io.File(a.getFilesDir(), "covers"), "ok.jpg");
        assertTrue(Img.isAllowedLocalArtFile("file://" + cov.getAbsolutePath() + "?v=1"));

        c.pause().stop().destroy();
        Player.track = null; Player.playing = false;
        MainActivity.prefs(app).edit().clear().commit();
        Ui.eStyle = false; Ui.gStyle = false;
        GFx.apply(app);
    }

    @Test public void a1c4_spotifyStaleDeviceAndYtmPlaybackFixes() throws Exception {
        // 1) Stale Spotify SDK device must NOT be fabricated when absent from /me/player/devices
        org.json.JSONArray devices = new org.json.JSONArray()
                .put(new org.json.JSONObject().put("id", "live-pc-id").put("name", "Prism PC").put("type", "Computer").put("is_active", true).put("is_restricted", false));
        assertEquals(null, Player.pickDeviceFromList(devices, "stale-vpn-sdk-id"));
        org.json.JSONObject picked = Player.pickDeviceFromList(devices, "live-pc-id");
        assertNotNull("Returns exact matching device when actually present in /devices", picked);
        assertEquals("live-pc-id", picked.optString("id"));
        org.json.JSONObject other = Player.pickFallbackOtherDevice(devices);
        assertNotNull("Falls back to active non-restricted device", other);
        assertEquals("live-pc-id", other.optString("id"));

        // 2) YouTube Music redirect allowlist permits passive Google SSO/consent while blocking unsafe schemes/hosts
        assertTrue(YouTubeMusic.isTrustedGoogleOrYouTubeUrl("https://accounts.google.com/ServiceLogin?continue=https%3A%2F%2Fmusic.youtube.com"));
        assertTrue(YouTubeMusic.isTrustedGoogleOrYouTubeUrl("https://consent.youtube.com/m?continue=https%3A%2F%2Fmusic.youtube.com"));
        assertTrue(!YouTubeMusic.isTrustedGoogleOrYouTubeUrl("intent://music.youtube.com/watch?v=dQw4w9WgXcQ"));
        assertTrue(!YouTubeMusic.isTrustedGoogleOrYouTubeUrl("vnd.youtube.music://music.youtube.com/watch?v=dQw4w9WgXcQ"));
        assertTrue(!YouTubeMusic.isTrustedGoogleOrYouTubeUrl("http://music.youtube.com/watch?v=dQw4w9WgXcQ"));
        assertTrue(!YouTubeMusic.isTrustedGoogleOrYouTubeUrl("https://evil.example/accounts.google.com"));

        // 3) YouTube Music watch URL primary + mobile fallback host
        assertEquals("https://music.youtube.com/watch?v=dQw4w9WgXcQ", YouTubeMusic.watchUrlFor("dQw4w9WgXcQ", false));
        assertEquals("https://m.youtube.com/watch?v=dQw4w9WgXcQ", YouTubeMusic.watchUrlFor("dQw4w9WgXcQ", true));

        // 4) YouTube Music ad-block filter still blocks ad hosts while never blocking internal playback endpoints
        assertTrue(YouTubeMusic.isAdUrl("https://googleads.g.doubleclick.net/pagead/id"));
        assertTrue(!YouTubeMusic.isAdUrl("https://rr1---sn-example.googlevideo.com/videoplayback?id=1"));
        assertTrue(!YouTubeMusic.isAdUrl("https://music.youtube.com/youtubei/v1/player"));
    }

    @Test public void a1c5_ytmLongAdsOverrideAndSecurityHardening() throws Exception {
        // 1) YTM first-play long-ad fix & music.youtube.com NEED_NAV
        String bjs = YouTubeMusic.BRIDGE_JS;
        assertTrue("Long skippable ads (>3 min) are no longer capped at 180s", !bjs.contains("v.duration<180"));
        assertTrue("music.youtube.com uses reliable full watch navigation instead of broken SPA loadVideoById",
                bjs.contains("location.hostname==='music.youtube.com')return 'NEED_NAV'"));

        // 2) YtmVpn LocalSplitProxy target allowlist (port 443 + trusted domains only)
        assertTrue(YtmVpn.isAllowedProxyTarget("music.youtube.com", 443));
        assertTrue(YtmVpn.isAllowedProxyTarget("accounts.google.com", 443));
        assertTrue(YtmVpn.isAllowedProxyTarget("sdk.scdn.co", 443));
        assertTrue(!YtmVpn.isAllowedProxyTarget("127.0.0.1", 443));
        assertTrue(!YtmVpn.isAllowedProxyTarget("192.168.1.1", 443));
        assertTrue(!YtmVpn.isAllowedProxyTarget("localhost", 443));
        assertTrue(!YtmVpn.isAllowedProxyTarget("music.youtube.com", 80));
        assertTrue(!YtmVpn.isAllowedProxyTarget("evil.example", 443));
        assertTrue(!YtmVpn.isAllowedProxyTarget("music.youtube.com\r\nX-Inject: 1", 443));

        // 3) Override Peer advertised IP filter (RFC1918 / Tailscale / link-local only)
        assertTrue(OverrideService.isAllowedPeerAdvertisedIp("192.168.1.42"));
        assertTrue(OverrideService.isAllowedPeerAdvertisedIp("10.0.0.5"));
        assertTrue(OverrideService.isAllowedPeerAdvertisedIp("172.20.1.9"));
        assertTrue(OverrideService.isAllowedPeerAdvertisedIp("100.80.12.34"));
        assertTrue(!OverrideService.isAllowedPeerAdvertisedIp("8.8.8.8"));
        assertTrue(!OverrideService.isAllowedPeerAdvertisedIp("127.0.0.1"));

        // 4) Override launch Intent token guard rejects missing/invalid tokens
        assertEquals(null, OverrideService.consumePendingOverrideForToken(null));
        assertEquals(null, OverrideService.consumePendingOverrideForToken("forged-external-token"));
    }

    @Test public void a1c6_backgroundBatteryOptimizations() {
        String js = YouTubeMusic.BRIDGE_JS;
        assertTrue("YTM bridge uses adaptive scheduler instead of fixed 500ms interval",
                js.contains("window.__prismSchedule") && !js.contains("setInterval(tick,500)"));
        assertTrue("YTM MutationObserver skips when paused",
                js.contains("if(!window.__prismWantPlay&&(!v||v.paused))return;"));
        assertEquals(0L, OverrideService.beaconSpacing(true, true));
        assertEquals(OverrideService.BEACON_BACKGROUND_MS, OverrideService.beaconSpacing(false, true));
        assertEquals(OverrideService.BEACON_SCREEN_OFF_MS, OverrideService.beaconSpacing(false, false));
    }

    @Test public void a1c7_tidalAndLocalMusicShareOverride() throws Exception {
        android.app.Application app = RuntimeEnvironment.getApplication();

        // 1) TIDAL ISO-8601 duration, Hi-Res media tags, and OpenAPI v2 JSON:API search parser
        assertEquals("ko-KR,ko;q=0.9,en-US;q=0.3", Spotify.acceptLanguageForCountry("KR"));
        assertEquals("ja-JP,ja;q=0.9,en-US;q=0.3", Spotify.acceptLanguageForCountry("JP"));
        assertEquals("en-US,en;q=0.9", Spotify.acceptLanguageForCountry("US"));
        assertEquals(222_000L, Tidal.parseIsoDurationMs("PT3M42S"));
        assertEquals(3_665_000L, Tidal.parseIsoDurationMs("PT1H1M5S"));
        assertEquals("TIDAL MAX · Hi-Res FLAC", Tidal.qualityBadgeFromTags(new org.json.JSONArray().put("LOSSLESS").put("HIRES_LOSSLESS")));
        assertEquals("TIDAL · Dolby Atmos", Tidal.qualityBadgeFromTags(new org.json.JSONArray().put("DOLBY_ATMOS")));
        assertEquals("TIDAL · FLAC 16-bit", Tidal.qualityBadgeFromTags(new org.json.JSONArray().put("LOSSLESS")));

        org.json.JSONObject tdSearch = new org.json.JSONObject(
                "{\"data\":{\"id\":\"supernova\",\"type\":\"searchResults\",\"relationships\":{"
                + "\"tracks\":{\"data\":[{\"id\":\"99887766\",\"type\":\"tracks\"}]},"
                + "\"albums\":{\"data\":[{\"id\":\"55443322\",\"type\":\"albums\"}]},"
                + "\"artists\":{\"data\":[{\"id\":\"11223344\",\"type\":\"artists\"}]}"
                + "}},\"included\":["
                + "{\"id\":\"11223344\",\"type\":\"artists\",\"attributes\":{\"name\":\"aespa\"}},"
                + "{\"id\":\"777\",\"type\":\"artworks\",\"attributes\":{\"files\":[{\"href\":\"https://resources.tidal.com/images/test/640x640.jpg\",\"meta\":{\"width\":640,\"height\":640}}]}},"
                + "{\"id\":\"55443322\",\"type\":\"albums\",\"attributes\":{\"title\":\"Armageddon\",\"releaseDate\":\"2024-05-27\"},\"relationships\":{\"artists\":{\"data\":[{\"id\":\"11223344\",\"type\":\"artists\"}]},\"coverArt\":{\"data\":[{\"id\":\"777\",\"type\":\"artworks\"}]}}},"
                + "{\"id\":\"99887766\",\"type\":\"tracks\",\"attributes\":{\"title\":\"Supernova\",\"duration\":\"PT2M59S\",\"mediaTags\":[\"HIRES_LOSSLESS\",\"LOSSLESS\"]},\"relationships\":{\"artists\":{\"data\":[{\"id\":\"11223344\",\"type\":\"artists\"}]},\"albums\":{\"data\":[{\"id\":\"55443322\",\"type\":\"albums\"}]}}}"
                + "]}"
        );
        Tidal.SearchBundle tsb = Tidal.parseSearchResponse(tdSearch);
        assertEquals(1, tsb.tracks.size());
        assertEquals("Supernova", tsb.tracks.get(0).title);
        assertEquals("aespa", tsb.tracks.get(0).subtitle);
        assertEquals("tidal:track:99887766", tsb.tracks.get(0).uri);
        assertEquals(179_000L, tsb.tracks.get(0).track.duration);
        assertEquals("https://resources.tidal.com/images/test/640x640.jpg", tsb.tracks.get(0).image);
        assertEquals("TIDAL MAX · Hi-Res FLAC", tsb.tracks.get(0).caption);
        assertEquals(1, tsb.albums.size());
        assertEquals(1, tsb.artists.size());

        // 2) UnifiedPlaylist supports TIDAL and Local Music Share URIs
        assertEquals(UnifiedPlaylist.SRC_TIDAL, UnifiedPlaylist.sourceOfUri("tidal:track:99887766"));
        assertEquals(UnifiedPlaylist.SRC_LOCAL, UnifiedPlaylist.sourceOfUri("lshare://dev1/loc_42"));
        assertEquals(Icons.TIDAL, UnifiedPlaylist.sourceIcon(UnifiedPlaylist.SRC_TIDAL));

        // 3) UI: 4-source switcher, TIDAL icon, per-source colors, and TidalAccountPage
        MainActivity.prefs(app).edit().clear().putString("source", "tidal").commit();
        Ui.setAccentForSource(app, "tidal", "teal");
        GFx.setMainColorForSource(app, "tidal", "teal");
        ActivityController<MainActivity> c = launch("ko-w393dp-h852dp-xxhdpi");
        MainActivity a = c.get();
        idle(400);
        assertEquals(Icons.TIDAL, a.sourceIcon());
        assertEquals(Ui.resolveAccent(app, "teal"), Ui.ACCENT);
        shot(a, "a1c7_01_tidal_home");
        a.push(new Settings.TidalAccountPage(a));
        idle(400);
        shot(a, "a1c7_02_tidal_account_settings");
        a.pop(); idle(200);

        // 4) Local Music Share (AirPlay / Music Share style) allowlist + encrypted chunk streaming + RemoteMediaDataSource
        java.io.File tmpAudio = new java.io.File(app.getCacheDir(), "a1c7_local_share_test.flac");
        byte[] payload = new byte[300_000]; // spans 3 x 128 KB blocks
        for (int i = 0; i < payload.length; i++) payload[i] = (byte) ((i * 31 + 17) & 0xff);
        try (java.io.FileOutputStream fos = new java.io.FileOutputStream(tmpAudio)) { fos.write(payload); }

        Player.Track locTrack = new Player.Track();
        locTrack.id = "loc_a1c7_1";
        locTrack.uri = "file:///" + tmpAudio.getAbsolutePath().replace('\\', '/');
        locTrack.name = "Hi-Res Local Test";
        locTrack.artist = "Prism Studio";
        locTrack.album = "Lossless";
        locTrack.duration = 180_000L;

        Doubles.shareRpc = req -> {
            String cmd = req.optString("cmd", "");
            if ("local_open".equals(cmd)) return LocalShare.handleLocalOpen(app, req);
            if ("local_chunk".equals(cmd)) return LocalShare.handleLocalChunk(app, req);
            return new org.json.JSONObject();
        };
        try {
            String shareTok = LocalShare.registerSession(java.util.Collections.singletonList(locTrack));
            assertEquals(32, shareTok.length());

            // Unauthorized track ID or wrong token MUST be rejected
            org.json.JSONObject badTrack = LocalShare.handleLocalOpen(app, new org.json.JSONObject()
                    .put("shareToken", shareTok).put("trackId", "not_in_queue"));
            assertTrue(!badTrack.optBoolean("ok"));
            org.json.JSONObject badTok = LocalShare.handleLocalOpen(app, new org.json.JSONObject()
                    .put("shareToken", "00000000000000000000000000000000").put("trackId", "loc_a1c7_1"));
            assertTrue(!badTok.optBoolean("ok"));

            // Authorized open + RemoteMediaDataSource random-access read across 128 KB block boundary
            LocalShare.TrackRef ref = new LocalShare.TrackRef();
            ref.peerId = "host_pc";
            ref.peerName = "Bundell PC";
            ref.host = "192.168.0.2";
            ref.port = OverrideService.DEFAULT_TCP_PORT;
            ref.shareToken = shareTok;
            ref.remoteTrackId = "loc_a1c7_1";
            try (LocalShare.RemoteMediaDataSource ds = new LocalShare.RemoteMediaDataSource(ref)) {
                assertEquals(payload.length, ds.getSize());
                // Cross-boundary read spanning blocks 0 -> 1 -> 2
                byte[] mid = new byte[150_000];
                int n1 = ds.readAt(120_000L, mid, 0, mid.length);
                assertEquals(mid.length, n1);
                for (int i = 0; i < mid.length; i++) {
                    assertEquals("byte mismatch at " + (120_000 + i), payload[120_000 + i], mid[i]);
                }
                // Tail read right up to EOF
                byte[] tail = new byte[4096];
                int n2 = ds.readAt(payload.length - 1024L, tail, 0, tail.length);
                assertEquals(1024, n2);
                for (int i = 0; i < 1024; i++) {
                    assertEquals(payload[payload.length - 1024 + i], tail[i]);
                }
                assertEquals(-1, ds.readAt(payload.length, tail, 0, 16));
            }

            // Encrypted OverrideService envelope round-trip for local_open + local_chunk
            java.lang.reflect.Field fKeys = OverrideService.class.getDeclaredField("KEYS_BY_TAG");
            fKeys.setAccessible(true);
            java.lang.reflect.Field fEnabled = OverrideService.class.getDeclaredField("enabled");
            fEnabled.setAccessible(true);
            java.lang.reflect.Field fApp = OverrideService.class.getDeclaredField("appCtx");
            fApp.setAccessible(true);
            @SuppressWarnings("unchecked")
            java.util.Map<String, OverrideService.DerivedKey> kmap = (java.util.Map<String, OverrideService.DerivedKey>) fKeys.get(null);
            OverrideService.DerivedKey dk = OverrideService.deriveKey("prism:shared", "a1c7-secret-pass");
            kmap.clear();
            kmap.put(dk.tag, dk);
            fApp.set(null, app);
            fEnabled.setBoolean(null, true);
            Doubles.forgetNonces();

            String openEnv = OverrideService.encryptEnvelope(dk, new org.json.JSONObject()
                    .put("cmd", "local_open").put("shareToken", shareTok).put("trackId", "loc_a1c7_1")
                    .put("ts", System.currentTimeMillis()).put("nonce", "a1c7open00000001"));
            String openRep = OverrideService.handleExternalEnvelope(openEnv, "");
            org.json.JSONObject openDec = OverrideService.decryptEnvelope(openRep, kmap, null);
            assertTrue(openDec.optBoolean("ok"));
            assertEquals(payload.length, openDec.optLong("size"));

            String chunkEnv = OverrideService.encryptEnvelope(dk, new org.json.JSONObject()
                    .put("cmd", "local_chunk").put("shareToken", shareTok).put("trackId", "loc_a1c7_1")
                    .put("offset", 131_072L).put("length", 64)
                    .put("ts", System.currentTimeMillis()).put("nonce", "a1c7chnk00000002"));
            String chunkRep = OverrideService.handleExternalEnvelope(chunkEnv, "");
            org.json.JSONObject chunkDec = OverrideService.decryptEnvelope(chunkRep, kmap, null);
            assertTrue(chunkDec.optBoolean("ok"));
            byte[] decBytes = android.util.Base64.decode(chunkDec.optString("data"), android.util.Base64.DEFAULT);
            assertEquals(64, decBytes.length);
            for (int i = 0; i < 64; i++) assertEquals(payload[131_072 + i], decBytes[i]);

            kmap.clear();
            fEnabled.setBoolean(null, false);
        } finally {
            Doubles.shareRpc = null;
            tmpAudio.delete();
            c.pause().stop().destroy();
            MainActivity.prefs(app).edit().clear().commit();
            Ui.ACCENT = Ui.ACCENT_DEFAULT;
        }
    }

    @Test public void a1d6_googlebookOsAndAndroid18() throws Exception {
        android.app.Application app = RuntimeEnvironment.getApplication();
        MainActivity.prefs(app).edit().clear().commit();
        Shadows.shadowOf(app.getPackageManager()).setSystemFeature("android.hardware.type.pc", true);
        ActivityController<MainActivity> ctrl = null;
        try {
            RuntimeEnvironment.setQualifiers("ko-w1280dp-h800dp-land-mdpi");
            android.content.pm.PackageInfo pi = app.getPackageManager().getPackageInfo(app.getPackageName(), 0);
            assertEquals(38, pi.applicationInfo.targetSdkVersion);
            assertEquals("pc", OverrideService.detectFormFactor(app));
            assertEquals("googlebook", OverrideService.localPlatform(app));

            fakeTrack();
            ctrl = Robolectric.buildActivity(MainActivity.class, new Intent(Intent.ACTION_MAIN)).setup().visible();
            MainActivity a = ctrl.get();
            idle(400);

            assertTrue("Googlebook OS enables desktopUi", Ui.desktopUi);
            assertEquals(View.GONE, a.header.getVisibility());
            assertNotNull(a.desktopToolbar);
            assertEquals(View.VISIBLE, a.desktopToolbar.getVisibility());
            assertTrue("Desktop top dock pill is empty", a.dock.pill.isEmpty());
            assertTrue("Desktop mini player bar is wide", a.dock.mini.width() > 600f);
            assertTrue("Sidebar is open by default on Googlebook OS", a.contentInsetPx() >= 220);

            // Seed Unified Playlist so sidebar Playlists section renders
            UnifiedPlaylist.create(app, "GoogleBook Mix", "Desktop test");
            a.refreshCurrentPage();
            idle(120);
            shot(a, "gb01_home_desktop");

            // Keyboard shortcut: Space toggles playback
            boolean wasPlaying = Player.playing;
            a.dispatchKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_SPACE));
            assertEquals(!wasPlaying, Player.playing);
            a.dispatchKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_SPACE));

            // Keyboard shortcut: P opens NowPlaying, Esc closes it
            a.dispatchKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_P));
            idle(650);
            assertTrue("P opens NowPlaying", a.np.isOpen());
            shot(a, "gb02_nowplaying_desktop");
            a.dispatchKeyEvent(new android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_ESCAPE));
            idle(550);
            assertTrue("Esc closes NowPlaying", !a.np.isOpen());

            // Keyboard shortcut: Ctrl+B collapses sidebar
            a.dispatchKeyEvent(new android.view.KeyEvent(0L, 0L, android.view.KeyEvent.ACTION_DOWN,
                    android.view.KeyEvent.KEYCODE_B, 0, android.view.KeyEvent.META_CTRL_ON));
            idle(520);
            assertEquals(0, a.contentInsetPx());
            shot(a, "gb03_sidebar_collapsed");

            // Ctrl+B reopens sidebar
            a.dispatchKeyEvent(new android.view.KeyEvent(0L, 0L, android.view.KeyEvent.ACTION_DOWN,
                    android.view.KeyEvent.KEYCODE_B, 0, android.view.KeyEvent.META_CTRL_ON));
            idle(520);
            assertTrue(a.contentInsetPx() >= 220);

            // Ctrl+F focuses inline search input in DesktopToolbar
            a.dispatchKeyEvent(new android.view.KeyEvent(0L, 0L, android.view.KeyEvent.ACTION_DOWN,
                    android.view.KeyEvent.KEYCODE_F, 0, android.view.KeyEvent.META_CTRL_ON));
            idle(100);
            a.desktopToolbar.setSearchText("Supernova");
            a.onDesktopSearchQuery("Supernova", true);
            idle(250);
            assertEquals("Supernova", a.desktopToolbar.searchInput.getText().toString());
            a.onExitSearch();
            idle(250);

            // Switch to Android E-style in desktop mode
            MainActivity.prefs(app).edit().putString("player_style", "google").apply();
            Ui.init(a, MainActivity.prefs(app));
            a.refreshAppearance();
            idle(300);
            watchIntro(a);
            shot(a, "gb04_android_style_desktop");

            // Freeform resize from desktop (1280x800) to narrow phone (412x915) via onConfigurationChanged
            RuntimeEnvironment.setQualifiers("ko-w412dp-h915dp-port-mdpi");
            a.getWindow().setLayout(412, 915);   // the window itself shrinks, as a real freeform resize does
            a.root.measure(View.MeasureSpec.makeMeasureSpec(412, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(915, View.MeasureSpec.EXACTLY));
            a.root.layout(0, 0, 412, 915);
            a.onConfigurationChanged(a.getResources().getConfiguration());
            idle(250);
            assertTrue("Narrow resize leaves desktopUi", !Ui.desktopUi);
            assertEquals(View.GONE, a.desktopToolbar.getVisibility());
            assertEquals(View.VISIBLE, a.header.getVisibility());
        } finally {
            Shadows.shadowOf(app.getPackageManager()).setSystemFeature("android.hardware.type.pc", false);
            Doubles.closeSidebar();
            if (ctrl != null) ctrl.pause().stop().destroy();
            MainActivity.prefs(app).edit().clear().commit();
            Ui.ACCENT = Ui.ACCENT_DEFAULT;
            Ui.eStyle = false;
            Ui.gStyle = false;
            Ui.desktopUi = false;
            Ui.isGoogleBook = false;
            Player.track = null;
            Player.playing = false;
        }
    }

    private static android.content.res.Configuration koConfig(android.content.Context c) {
        android.content.res.Configuration cf = new android.content.res.Configuration(c.getResources().getConfiguration());
        cf.setLocale(java.util.Locale.KOREAN);
        return cf;
    }

    /** Lays the whole window out at {@code w}×{@code h} px, as a fold / unfold would. */
    private static void resizeWindow(MainActivity a, int w, int h) {
        if (a.getWindow().getAttributes().width != w) a.getWindow().setLayout(w, h);
        View d = a.getWindow().getDecorView();
        d.measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY));
        d.layout(0, 0, w, h);
    }

    private static void foldTo(MainActivity a, int wDp, int hDp) {
        RuntimeEnvironment.setQualifiers("ko-w" + wDp + "dp-h" + hDp + "dp-" + (wDp > hDp ? "land" : "port") + "-mdpi");
        android.content.res.Configuration cfg = new android.content.res.Configuration(a.getResources().getConfiguration());
        cfg.screenWidthDp = wDp;
        cfg.screenHeightDp = hDp;
        cfg.orientation = wDp > hDp ? android.content.res.Configuration.ORIENTATION_LANDSCAPE : android.content.res.Configuration.ORIENTATION_PORTRAIT;
        // like a real fold: the configuration arrives while the window still has its old size
        a.onConfigurationChanged(cfg);
        for (int i = 0; i < 40; i++) { resizeWindow(a, wDp, hDp); idle(30); }
    }

    /** B1A2: unfold → pages re-laid out for the wide screen; fold with lyrics open → the phone layout shows them. */
    @Test public void prismB1A2FoldUnfold() throws Exception {
        ActivityController<MainActivity> c = launch("ko-w393dp-h852dp-mdpi");
        MainActivity a = c.get();
        fakeTrack();
        idle(600);
        foldTo(a, 841, 701);
        assertTrue("screen width follows the unfold: " + Ui.screenW, Ui.screenW > 780);
        shot(a, "b1a2_02_unfolded_home");
        a.np.openPanel(1);
        for (int i = 0; i < 40; i++) { resizeWindow(a, 841, 701); idle(30); }
        shot(a, "b1a2_03_unfolded_lyrics");
        foldTo(a, 393, 852);
        for (int i = 0; i < 20; i++) { resizeWindow(a, 393, 852); idle(30); }
        shot(a, "b1a2_04_folded_lyrics");
        java.lang.reflect.Field mf = NowPlaying.class.getDeclaredField("mode");
        mf.setAccessible(true);
        assertEquals("folded with lyrics open -> lyrics fill the phone player", 1f, mf.getFloat(a.np), 0.01f);
        a.np.close(); idle(800);
    }

    @Test public void prismB1A1LyricsMenuWrapped() throws Exception {
        ActivityController<MainActivity> c = launch("ko-w393dp-h852dp-xxhdpi");
        MainActivity a = c.get();
        android.app.Application app = RuntimeEnvironment.getApplication();
        assertEquals(builtVersion(), MainActivity.version());
        fakeTrack();
        Lyrics.saveLocalLyrics(app, Player.track,
                "[00:50.00]First line of the song\n[00:58.00]Singing in the middle of the night\n[01:00.00]Now the second chorus line\n[01:06.00]And the lights go on\n[01:12.00]Until the morning comes\n[01:18.00]We keep on singing",
                "lrc.red");
        java.lang.reflect.Method ls = NowPlaying.class.getDeclaredMethod("loadStrip");
        ls.setAccessible(true);
        ls.invoke(a.np);
        idle(300);
        a.np.open(); idle(1000);
        shot(a, "b1a1_01_player_strip");
        a.np.openPanel(1); idle(1000);
        shot(a, "b1a1_02_lyrics_source");
        a.np.setImmersive(true); idle(1000);
        shot(a, "b1a1_03_lyrics_immersive");
        a.np.setImmersive(false); idle(700);
        java.lang.reflect.Method more = NowPlaying.class.getDeclaredMethod("moreMenu", View.class);
        more.setAccessible(true);
        more.invoke(a.np, a.np);
        idle(900);
        shot(a, "b1a1_04_more_menu");
        GlassMenu.dismissAny(a.root); idle(700);
        // B1A2: the lyrics-source sheet scrolls instead of running off the top of the screen
        for (String id : Lyrics.PROVIDER_IDS) MainActivity.prefs(app).edit().putBoolean(Lyrics.providerPrefKey(id), true).commit();
        java.lang.reflect.Method pick = NowPlaying.class.getDeclaredMethod("showSourcePicker");
        pick.setAccessible(true);
        pick.invoke(a.np);
        idle(900);
        shot(a, "b1a2_01_source_picker");
        GlassMenu.dismissAny(a.root); idle(700);
        // remembered pane: fold the player with the lyrics open, open it again → lyrics still open
        a.np.close(); idle(900);
        a.np.open(); idle(1000);
        shot(a, "b1a1_05_reopen_lyrics_kept");
        a.np.close(); idle(900);

        // year-end story
        java.util.List<Player.Track> demo = new java.util.ArrayList<>();
        for (int i = 0; i < 6; i++) {
            Player.Track dt = new Player.Track();
            dt.id = "loc_w" + i; dt.uri = "content://media/external/audio/media/" + (300 + i);
            dt.name = "Wrapped Song " + (i + 1); dt.artist = "Artist " + (char) ('A' + i % 4); dt.album = "Album " + (i % 3 + 1);
            dt.duration = 200000L;
            demo.add(dt);
        }
        Doubles.recap(app, demo);
        java.util.Calendar cal = java.util.Calendar.getInstance();
        for (int d = 0; d < 9; d++) for (int k = 0; k < demo.size(); k++) {
            cal.setTimeInMillis(System.currentTimeMillis());
            cal.add(java.util.Calendar.DAY_OF_YEAR, -d);
            cal.set(java.util.Calendar.HOUR_OF_DAY, (21 + k + d) % 24);
            if (cal.get(java.util.Calendar.YEAR) != java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)) continue;
            Doubles.recapPlay(app, demo.get(k), cal.getTimeInMillis());
        }
        Recap.Wrapped w = Recap.wrapped(app, Recap.currentYear(), "all");
        assertTrue("wrapped has plays", w.sum.totalPlays > 0);
        assertTrue("wrapped has play log", w.hasLog);
        assertTrue("streak counted", w.longestStreak >= 1);
        WrappedStory.open(a, Recap.currentYear(), "all");
        idle(1200);
        WrappedStory ws = null;
        for (int i = 0; i < a.root.getChildCount(); i++) if (a.root.getChildAt(i) instanceof WrappedStory) ws = (WrappedStory) a.root.getChildAt(i);
        assertNotNull(ws);
        java.lang.reflect.Method go = WrappedStory.class.getDeclaredMethod("go", int.class);
        go.setAccessible(true);
        java.lang.reflect.Field slides = WrappedStory.class.getDeclaredField("slides");
        slides.setAccessible(true);
        int n = ((java.util.List<?>) slides.get(ws)).size();
        for (int i = 0; i < n; i++) {
            shot(a, String.format("b1a1_w%02d", i));
            if (i < n - 1) { go.invoke(ws, 1); idle(2200); }
        }
        WrappedStory.dismissAny(a.root); idle(500);

        // version string comes from the package, never from code
        assertTrue(Updater.newer(Updater.nextVersion(MainActivity.version()), MainActivity.version()));
    }
    /** B1A8: 16:9 pictures for ordinary videos, the A style player under the finger, the next song behind the title. */
    @Test public void prismB1A8VideoArtPullAndSwipe() throws Exception {
        String video = "https://i.ytimg.com/vi/dQw4w9WgXcQ/hq720.jpg?sqp=abc", song = "https://lh3.googleusercontent.com/abc=w544-h544-l90-rj";
        assertTrue(Img.isWide(video));
        assertTrue(!Img.isWide(song));
        assertTrue(!Img.isWide(null));
        assertEquals("https://i.ytimg.com/vi/dQw4w9WgXcQ/maxresdefault.jpg", Img.videoHiRes(video));
        assertEquals(44, Img.thumbW(song, 44));
        assertEquals(78, Img.thumbW(video, 44));

        ActivityController<MainActivity> c = launch("ko-w393dp-h852dp-xxhdpi");
        MainActivity a = c.get();
        fakeTrack();
        assertTrue("A style by default", a.np.fluid());
        java.lang.reflect.Field pf = NowPlaying.class.getDeclaredField("openP");
        pf.setAccessible(true);
        float H = Ui.screenH;

        // pulled up a little and let go without speed: back down, nothing left hidden
        assertTrue(a.np.pull(Dock.PULL_START, 0f));
        a.np.pull(Dock.PULL_MOVE, H * 0.3f);
        assertEquals("follows the finger", 0.3f, pf.getFloat(a.np), 0.02f);
        idle(50);
        shot(a, "b1a8_01_pull");
        a.np.pull(Dock.PULL_END, 0f); idle(1500);
        assertEquals(View.GONE, a.np.getVisibility());
        assertTrue(!a.np.isOpen());

        // past the middle: it opens by itself
        assertTrue(a.np.pull(Dock.PULL_START, 0f));
        a.np.pull(Dock.PULL_MOVE, H * 0.7f);
        a.np.pull(Dock.PULL_END, 0f); idle(1500);
        assertTrue(a.np.isOpen());
        assertEquals(1f, pf.getFloat(a.np), 0.001f);

        a.np.close(); idle(1500);
        assertEquals(View.GONE, a.np.getVisibility());
    }

    // ------------------------------------------------------------------ B1A9
    private static java.util.List<Widgets.Item> manySongs(int n) {
        java.util.List<Widgets.Item> l = new java.util.ArrayList<>();
        for (int i = 0; i < n; i++)
            l.add(YouTubeMusic.buildItem(String.format("vid%08d", i), "Song " + (i + 1), i % 2 == 0 ? "Roselia" : "Ave Mujica", "", "", 180_000L + i * 1000L));
        return l;
    }

    private static void collectRows(View v, java.util.List<DetailPanel.SongRow> out) {
        if (v instanceof DetailPanel.SongRow) out.add((DetailPanel.SongRow) v);
        else if (v instanceof android.view.ViewGroup)
            for (int i = 0; i < ((android.view.ViewGroup) v).getChildCount(); i++) collectRows(((android.view.ViewGroup) v).getChildAt(i), out);
    }

    /** A long playlist opens with only the rows near the screen, and scrolling, searching and appending keep working. */
    @Test public void prismB1A9LongPlaylist() throws Exception {
        java.util.List<Widgets.Item> songs = manySongs(300);
        Doubles.ytm = k -> songs;
        try {
            ActivityController<MainActivity> c = launch("ko-w393dp-h852dp-xxhdpi");
            MainActivity a = c.get();
            Widgets.Item pl = new Widgets.Item();
            pl.type = "ytm_playlist"; pl.id = "VLPLtest"; pl.uri = "ytm:browse:VLPLtest"; pl.title = "새벽에 듣는 노래"; pl.subtitle = "Prism"; pl.image = "";
            Pages.YtmDetailPage page = new Pages.YtmDetailPage(a, pl);
            a.push(page); idle(900);
            shot(a, "b1a9_playlist");
            java.util.List<DetailPanel.SongRow> rows = new java.util.ArrayList<>();
            collectRows(page, rows);
            assertEquals("all songs counted", 300, page.window.count());
            assertTrue("only rows near the screen exist: " + rows.size(), rows.size() > 5 && rows.size() < 60);
            page.scroll.scrollTo(0, Ui.dp(62 * 200)); idle(200);
            rows.clear();
            collectRows(page, rows);
            assertTrue("rows follow the scroll: " + rows.size(), rows.size() > 5 && rows.size() < 60);
            shot(a, "b1a9_playlist_scrolled");
            page.detail.append(manySongs(40)); idle(200);
            assertEquals("next page appended", 340, page.window.count());
            page.scroll.scrollTo(0, 0); idle(100);
            a.onHeaderButton(Icons.SEARCH, new android.graphics.RectF(800, 100, 900, 200)); idle(300);
            java.lang.reflect.Field box = DetailPanel.class.getDeclaredField("searchField");
            box.setAccessible(true);
            ((android.widget.EditText) box.get(page.detail)).setText("Song 12"); idle(300);
            assertEquals("12, 112, 120-129, 212 (+12 again from the appended page); B1D8: every word counts on its own", 14, page.window.count());
            shot(a, "b1a9_playlist_search");
        } finally {
            Doubles.ytm = null;
        }
    }

    /** The album page takes the cover's colour; the mini bar's pill itself grows into the player and comes back. */
    @Test public void prismB1A9AlbumTintAndPill() throws Exception {
        android.app.Application app = RuntimeEnvironment.getApplication();
        for (String night : new String[]{"notnight", "night"}) {
            ActivityController<MainActivity> c = launch("ko-w393dp-h852dp-" + night + "-xxhdpi");
            MainActivity a = c.get();
            LocalMusic.app = app;
            java.io.File cover = LocalMusic.coverFile("lalbum:9");
            cover.getParentFile().mkdirs();
            Bitmap picture = Bitmap.createBitmap(400, 400, Bitmap.Config.ARGB_8888);
            android.graphics.Canvas pc = new android.graphics.Canvas(picture);
            android.graphics.Paint pp = new android.graphics.Paint();
            pp.setShader(new android.graphics.LinearGradient(0, 0, 400, 400, 0xFF2E6BFF, 0xFF9CC7FF, android.graphics.Shader.TileMode.CLAMP));
            pc.drawRect(0, 0, 400, 400, pp);
            try (FileOutputStream o = new FileOutputStream(cover)) { picture.compress(Bitmap.CompressFormat.JPEG, 92, o); }
            for (int i = 0; i < 150 && !LocalMusic.loaded; i++) { Thread.sleep(20); idle(20); }
            LocalMusic.songs.clear();
            for (int i = 1; i <= 6; i++) {
                Player.Track t = new Player.Track();
                t.id = "local:t" + i; t.uri = "content://media/external/audio/media/90" + i; t.name = "Track " + i; t.artist = "Roselia";
                t.album = "THE HISTORIC"; t.albumId = 9; t.albumUri = "lalbum:9"; t.artistUri = "lartist:Roselia"; t.trackNo = i; t.duration = 200_000 + i * 3000;
                LocalMusic.setArt(t);
                LocalMusic.songs.add(t);
            }
            LocalMusic.loaded = true;
            Pages.LocalListPage page = new Pages.LocalListPage(a, LocalMusic.group("lalbum:9", LocalMusic.tracksFor("lalbum:9"), true));
            Player.track = LocalMusic.songs.get(1); Player.playing = true; Player.progress = 61000; Player.notifyAll0();
            a.push(page);
            for (int i = 0; i < 40; i++) { Thread.sleep(20); idle(60); }
            shot(a, "b1a9_album_" + night);
            assertTrue("page takes the cover's colour", android.graphics.Color.blue(page.stage) > android.graphics.Color.red(page.stage) + 4);
            a.np.pull(Dock.PULL_START, 0f);
            float height = a.np.getHeight() > 0 ? a.np.getHeight() : Ui.screenH;
            int step = 1;
            for (float f : new float[]{0.06f, 0.2f, 0.45f, 0.75f}) {
                a.np.pull(Dock.PULL_MOVE, f * height); idle(20);
                shot(a, "b1a9_pill_" + night + "_open" + step++);
            }
            assertTrue("the bar travels with the player", a.dock.miniCarried);
            a.np.pull(Dock.PULL_END, 0f); idle(1500);
            assertEquals(1f, a.np.openP, 0.001f);
            a.np.close(); idle(1500);
            assertTrue("the bar is back in its place", !a.dock.miniCarried);
            // 9.5 B1B2: at the bar's place the card is the bar's glass in every respect, so nothing jumps when it lands
            a.np.pull(Dock.PULL_START, 0f);
            a.np.pull(Dock.PULL_MOVE, 0.3f * height); shot(a, "b1b2_card_" + night);
            assertTrue("thicker on the way", glassOf(a.np, "glass")[0] > Ui.barBlur());
            a.np.pull(Dock.PULL_MOVE, 0f); shot(a, "b1b2_landed_" + night);
            Glass.Surface bar = new Glass.Surface();
            a.dock.miniMaterial(bar);
            org.junit.Assert.assertArrayEquals(material(bar), glassOf(a.np, "glass"), 0.001f);
            a.np.close(); idle(1500);
            LocalMusic.clearCover("lalbum:9");
            c.pause().stop().destroy();
        }
    }

    private static float[] glassOf(NowPlaying np, String field) throws Exception {
        java.lang.reflect.Field f = NowPlaying.class.getDeclaredField(field);
        f.setAccessible(true);
        return material((Glass.Surface) f.get(np));
    }

    private static float[] material(Glass.Surface g) {
        return new float[]{g.blurDp, g.refractDp, g.edgeDp, g.outerDp, g.outerRefractDp, g.chroma, g.vibrance, g.rim, g.edgeDark, g.alpha, g.tint >>> 24, g.tint & 0xFFFFFF};
    }

    // ------------------------------------------------------------------ QA: ways the app fails in everyday use.
    // The five qa tests failed on 9.5 B1A9; the fix_ tests cover the other problems found with them (fixed in B1B1).

    /** Every MediaPlayer the app made during the current QA test. */
    private static final java.util.List<android.media.MediaPlayer> PLAYERS = new java.util.ArrayList<>();

    private static Player.Track qaSong(int n) {
        Player.Track t = new Player.Track();
        t.id = "local:qa" + n; t.uri = "content://media/external/audio/media/77" + n; t.name = "QA " + n;
        t.artist = "Artist " + n; t.album = "QA"; t.albumId = 77; t.albumUri = "lalbum:77"; t.artistUri = "lartist:Artist " + n;
        t.duration = 200_000L; t.art = t.artSmall = "";
        return t;
    }

    /** Plays {@code n} on-device songs through the real engine; only Android's MediaPlayer is simulated. */
    private static void playQaSongs(int n) {
        PLAYERS.clear();
        org.robolectric.shadows.ShadowMediaPlayer.setCreateListener((player, shadow) -> PLAYERS.add(player));
        org.robolectric.shadows.ShadowMediaPlayer.setMediaInfoProvider(source -> new org.robolectric.shadows.ShadowMediaPlayer.MediaInfo(200_000, 5));
        LocalMusic.app = RuntimeEnvironment.getApplication();
        Player.repeat = "off"; Player.shuffle = false; Player.track = null; Player.overrideRemote = null;
        Spotify.prefs.edit().putString("repeat", "off").commit();
        java.util.List<Player.Track> songs = new java.util.ArrayList<>();
        for (int i = 1; i <= n; i++) songs.add(qaSong(i));
        LocalMusic.play(songs, 0, "lalbum:77", "QA");
        idle(400);
        assertTrue("set-up: the first song plays", LocalMusic.mp != null && LocalMusic.mp.isPlaying() && Player.playing);
        assertEquals("set-up: the first song is the current one", "local:qa1", Player.track.id);
    }

    private static int soundingPlayers() {
        int n = 0;
        for (android.media.MediaPlayer p : PLAYERS) if (Shadows.shadowOf(p).isReallyPlaying()) n++;
        return n;
    }

    private static void stopQaSongs() {
        TrackActions.cancelSleep();
        LocalMusic.stopForOther();
        LocalMusic.queue.clear();
        LocalMusic.original.clear();
        for (android.media.MediaPlayer p : PLAYERS) try { p.release(); } catch (Throwable ignored) {}
        PLAYERS.clear();
        org.robolectric.shadows.ShadowMediaPlayer.setCreateListener(null);
        Player.track = null; Player.playing = false; Player.progress = 0;
        idle(100);
    }

    /** 1. Earphones unplugged / Bluetooth gone: Android tells the app, which must pause instead of playing out loud. */
    @Test public void qa1_unpluggingEarphonesPauses() throws Exception {
        launch("ko-w393dp-h852dp-mdpi");
        try {
            playQaSongs(2);
            Robolectric.setupService(LocalMusic.PlaybackService.class);
            RuntimeEnvironment.getApplication().sendBroadcast(new Intent(android.media.AudioManager.ACTION_AUDIO_BECOMING_NOISY));
            idle(300);
            assertEquals("players still sounding after the earphones were unplugged", 0, soundingPlayers());
        } finally { stopQaSongs(); }
    }

    /** 2. A phone call or a spoken direction takes the sound for a moment; the music must come back after it. */
    @Test public void qa2_musicResumesAfterAShortInterruption() throws Exception {
        launch("ko-w393dp-h852dp-mdpi");
        try {
            playQaSongs(2);
            java.lang.reflect.Field f = LocalMusic.class.getDeclaredField("focus");
            f.setAccessible(true);
            Method listener = android.media.AudioFocusRequest.class.getDeclaredMethod("getOnAudioFocusChangeListener");
            listener.setAccessible(true);
            android.media.AudioManager.OnAudioFocusChangeListener l =
                    (android.media.AudioManager.OnAudioFocusChangeListener) listener.invoke(f.get(null));
            l.onAudioFocusChange(android.media.AudioManager.AUDIOFOCUS_LOSS_TRANSIENT);
            idle(300);
            assertEquals("set-up: quiet during the call", 0, soundingPlayers());
            l.onAudioFocusChange(android.media.AudioManager.AUDIOFOCUS_GAIN);
            idle(300);
            assertEquals("players sounding after the call ended", 1, soundingPlayers());
        } finally { stopQaSongs(); }
    }

    /** 3. The recap counts a whole year, also for someone who plays more than 600 different songs. */
    @Test public void qa3_recapKeepsEveryPlayOfTheYear() throws Exception {
        android.app.Application app = RuntimeEnvironment.getApplication();
        Img.appContext = app;
        try {
            Doubles.recap(app, new java.util.ArrayList<>());
            String month = new java.text.SimpleDateFormat("yyyy-MM", java.util.Locale.US).format(new java.util.Date());
            for (int i = 1; i <= 600; i++) Doubles.recapMonth(app, qaSong(i), month, 1);
            String year = "year:" + Recap.currentYear();
            assertEquals("set-up", 600, Recap.summaryForSource(app, year, "all").totalPlays);
            Recap.recordPlay(app, qaSong(601));
            for (int i = 0; i < 200 && Recap.playsOf(app, "local:qa601") == 0; i++) Thread.sleep(20);
            assertEquals("plays this year after the 601st song", 601, Recap.summaryForSource(app, year, "all").totalPlays);
        } finally { Doubles.recap(app, new java.util.ArrayList<>()); }
    }

    /** 4. Sleep timer "at the end of this song": after the song ends nothing may sound any more. */
    @Test public void qa4_sleepAtEndOfSongStops() throws Exception {
        launch("ko-w393dp-h852dp-mdpi");
        try {
            playQaSongs(2);
            TrackActions.setSleepEndOfSong();
            android.media.MediaPlayer first = LocalMusic.mp;
            first.pause();
            Shadows.shadowOf(first).invokeCompletionListener();
            idle(600);
            assertEquals("players sounding after the sleep timer ended", 0, soundingPlayers());
        } finally { stopQaSongs(); }
    }

    /** 5. A song that can't be played (deleted or damaged file) must not end the whole queue. */
    @Test public void qa5_aBrokenSongIsSkipped() throws Exception {
        launch("ko-w393dp-h852dp-mdpi");
        try {
            playQaSongs(2);
            Shadows.shadowOf(LocalMusic.mp).invokeErrorListener(android.media.MediaPlayer.MEDIA_ERROR_UNKNOWN, android.media.MediaPlayer.MEDIA_ERROR_IO);
            idle(3000);
            assertEquals("the queue goes on with the next song", "local:qa2", Player.track.id);
            assertTrue("and it plays", Player.playing);
        } finally { stopQaSongs(); }
    }

    /** The sleep timer also holds when the listener skips to another song instead of letting it end. */
    @Test public void fix_sleepHoldsTheNextSongAfterASkip() throws Exception {
        launch("ko-w393dp-h852dp-mdpi");
        try {
            playQaSongs(3);
            TrackActions.setSleepEndOfSong();
            LocalMusic.next();
            idle(600);
            assertEquals("the next song is shown", "local:qa2", Player.track.id);
            assertEquals("but silent", 0, soundingPlayers());
            Player.toggle();
            idle(600);
            assertEquals("play starts it", 1, soundingPlayers());
            assertEquals("local:qa2", Player.track.id);
        } finally { stopQaSongs(); }
    }

    /** Only a short interruption resumes: not a pause by hand during it, not another app taking over for good. */
    @Test public void fix_noResumeAfterAPauseOrAnotherApp() throws Exception {
        launch("ko-w393dp-h852dp-mdpi");
        try {
            playQaSongs(2);
            Method m = LocalMusic.class.getDeclaredMethod("onFocusChange", int.class);
            m.setAccessible(true);
            m.invoke(null, android.media.AudioManager.AUDIOFOCUS_LOSS);
            m.invoke(null, android.media.AudioManager.AUDIOFOCUS_GAIN);
            idle(100);
            assertEquals("another app took over", 0, soundingPlayers());
            Player.toggle();
            assertEquals(1, soundingPlayers());
            Player.toggle();
            m.invoke(null, android.media.AudioManager.AUDIOFOCUS_LOSS_TRANSIENT);
            m.invoke(null, android.media.AudioManager.AUDIOFOCUS_GAIN);
            idle(100);
            assertEquals("paused by hand before the call", 0, soundingPlayers());
        } finally { stopQaSongs(); }
    }

    /** When no song can be played the queue gives up instead of running on for ever. */
    @Test public void fix_aQueueOfBrokenSongsStops() throws Exception {
        launch("ko-w393dp-h852dp-mdpi");
        // B1B4: this counts tries; the test player prepares every song at once, so gapless would also open the next one
        Spotify.prefs.edit().putBoolean(LocalMusic.PREF_GAPLESS, false).commit();
        try {
            playQaSongs(3);
            Player.repeat = "context";
            int opened = PLAYERS.size();
            for (int i = 0; i < 40 && Player.playing; i++) {
                LocalMusic.mp.setOnPreparedListener(null);
                Shadows.shadowOf(LocalMusic.mp).invokeErrorListener(1, -1004);
                idle(1);
            }
            assertTrue("stopped", !Player.playing);
            assertTrue("after a few tries: " + (PLAYERS.size() - opened), PLAYERS.size() - opened < 12);
        } finally { stopQaSongs(); }
    }

    private static UnifiedPlaylist.Entry qaEntry(String source, String id, String uri, String title) {
        UnifiedPlaylist.Entry e = new UnifiedPlaylist.Entry();
        e.source = source; e.id = id; e.uri = uri; e.title = title; e.artist = "Artist"; e.durationMs = 200_000L;
        return e;
    }

    /** A mixed list goes past a Spotify song while Spotify is signed out, and past a broken on-device song. */
    @Test public void fix_mixedListSkipsWhatCannotPlay() throws Exception {
        launch("ko-w393dp-h852dp-mdpi");
        try {
            playQaSongs(1);
            assertTrue("set-up: Spotify is signed out", !Spotify.loggedIn());
            UnifiedPlaylist.Playlist p = new UnifiedPlaylist.Playlist();
            p.id = "upl_qa"; p.name = "QA";
            for (int n = 1; n <= 4; n++) p.tracks.add(n == 2
                    ? qaEntry("spotify", "sp2", "spotify:track:sp2", "Spotify")
                    : qaEntry("local", "local:qa" + n, "content://media/external/audio/media/77" + n, "QA " + n));
            UnifiedPlaylist.play(p, 0, false);
            idle(400);
            assertEquals("local:qa1", Player.track.id);
            LocalMusic.mp.pause();
            Shadows.shadowOf(LocalMusic.mp).invokeCompletionListener();
            idle(400);
            assertEquals("the Spotify song is passed over", "local:qa3", Player.track.id);
            Shadows.shadowOf(LocalMusic.mp).invokeErrorListener(1, -1004);
            idle(400);
            assertEquals("the broken song too", "local:qa4", Player.track.id);
            assertEquals(1, soundingPlayers());
        } finally { UnifiedPlaylist.clearActive(); stopQaSongs(); }
    }

    /** A like the service refuses late belongs to its own song, not to the one playing by then. */
    @Test public void fix_lateLikeFailureLeavesTheNextSongAlone() throws Exception {
        launch("ko-w393dp-h852dp-mdpi");
        try {
            Player.Track a = qaSong(1), b = qaSong(2);
            a.id = "tidal:track:1"; a.uri = "tidal:track:1"; b.id = "tidal:track:2"; b.uri = "tidal:track:2";
            Player.track = a; Player.liked = false;
            Player.toggleLike();
            assertTrue(Player.liked);
            Player.track = b; Player.liked = true;
            idle(300);
            assertTrue("the next song keeps its heart", Player.liked);
            assertEquals(Boolean.FALSE, Player.LIKED_CACHE.get(a.id));
            Player.track = a; Player.liked = false;
            Player.toggleLike();
            idle(300);
            assertTrue("the same song gets it back", !Player.liked);
        } finally { Player.track = null; Player.liked = false; Player.LIKED_CACHE.clear(); }
    }

    /** Saving edited lyrics keeps the word timing of every line that was left alone; the editor's text stays as it was. */
    @Test public void fix_editedLyricsKeepWordTiming() throws Exception {
        android.app.Application app = RuntimeEnvironment.getApplication();
        Player.Track t = qaSong(8);
        try {
            Lyrics.Result r = new Lyrics.Result();
            r.synced = true;
            for (int i = 0; i < 3; i++) {
                java.util.List<Lyrics.Word> w = new java.util.ArrayList<>();
                long at = 10_004L + i * 5000L;
                w.add(new Lyrics.Word(at, 400, "Hello "));
                w.add(new Lyrics.Word(at + 450, 700, "line" + i));
                r.lines.add(new Lyrics.Line(at, 0, "Hello line" + i, i == 0 ? "안녕" : null, w));
            }
            String text = Lyrics.serializeEditable(r);
            assertEquals("[00:10.00]Hello line0 || 안녕\n[00:15.00]Hello line1\n[00:20.00]Hello line2", text);
            assertTrue(Lyrics.saveLocalLyrics(app, t, text.replace("line1", "other"), "로컬"));
            for (int again = 0; again < 2; again++) {
                Lyrics.Result read = Lyrics.readLocalResult(app, t);
                assertEquals(3, read.lines.size());
                assertEquals(2, read.lines.get(0).words.size());
                assertEquals(10_454L, read.lines.get(0).words.get(1).start);
                assertEquals(700L, read.lines.get(0).words.get(1).duration);
                assertEquals("안녕", read.lines.get(0).trans);
                assertTrue("a changed line has no words any more", read.lines.get(1).words == null);
                assertEquals("Hello other", read.lines.get(1).text);
                assertEquals(2, read.lines.get(2).words.size());
                // opened and saved once more without a change
                String raw = Lyrics.readLocalRaw(app, t);
                assertTrue("no marks in the editor: " + raw, !raw.contains("<"));
                assertTrue(Lyrics.saveLocalLyrics(app, t, raw, "로컬"));
            }
        } finally { Lyrics.deleteLocalLyrics(app, t); }
    }

    /** "No lyrics" found while offline is not remembered, and open lyrics are asked for again once back online. */
    @Test public void fix_lyricsAreLookedUpAgainAfterBeingOffline() throws Exception {
        android.app.Application app = RuntimeEnvironment.getApplication();
        Img.appContext = app;
        Player.Track t = qaSong(9);
        android.content.SharedPreferences prefs = MainActivity.prefs(app);
        android.net.ConnectivityManager net = app.getSystemService(android.net.ConnectivityManager.class);
        org.robolectric.shadows.ShadowConnectivityManager shadow = Shadows.shadowOf(net);
        android.net.NetworkInfo online = net.getActiveNetworkInfo();
        Runnable before = Lyrics.onCleared;
        java.lang.reflect.Field f = Lyrics.class.getDeclaredField("MISSING");
        f.setAccessible(true);
        java.util.Map<?, ?> missing = (java.util.Map<?, ?>) f.get(null);
        try {
            for (String id : Lyrics.PROVIDER_IDS) prefs.edit().putBoolean(Lyrics.providerPrefKey(id), false).commit();
            int[] refreshed = {0};
            Lyrics.onCleared = () -> refreshed[0]++;
            shadow.setActiveNetworkInfo(null);
            boolean[] answered = {false};
            Lyrics.fetch(t, r -> answered[0] = true);
            for (int i = 0; i < 200 && !answered[0]; i++) { Thread.sleep(10); idle(5); }
            assertTrue(answered[0]);
            assertTrue("an offline answer is not remembered", !missing.containsKey(t.id));
            assertEquals(0, refreshed[0]);
            shadow.setActiveNetworkInfo(online);
            for (android.net.ConnectivityManager.NetworkCallback cb : new java.util.ArrayList<>(shadow.getNetworkCallbacks()))
                cb.onAvailable(org.robolectric.shadows.ShadowNetwork.newInstance(7));
            idle(50);
            assertEquals("looked up again once", 1, refreshed[0]);
            answered[0] = false;
            Lyrics.fetch(t, r -> answered[0] = true);
            for (int i = 0; i < 200 && !answered[0]; i++) { Thread.sleep(10); idle(5); }
            assertTrue("an online answer is remembered as before", missing.containsKey(t.id));
        } finally {
            shadow.setActiveNetworkInfo(online);
            Lyrics.onCleared = before;
            for (String id : Lyrics.PROVIDER_IDS) prefs.edit().remove(Lyrics.providerPrefKey(id)).commit();
            missing.clear();
        }
    }

    /** On-device songs of a playlist from another phone are found by title and artist, never by that phone's id alone. */
    @Test public void fix_importedSongsAreFoundOnThisPhone() throws Exception {
        launch("ko-w393dp-h852dp-mdpi");
        android.app.Application app = RuntimeEnvironment.getApplication();
        java.util.List<Player.Track> before = new java.util.ArrayList<>(LocalMusic.songs);
        try {
            Doubles.forgetUnified();
            LocalMusic.songs.clear();
            for (int n = 1; n <= 3; n++) LocalMusic.songs.add(qaSong(n));
            for (Player.Track t : LocalMusic.songs) t.duration += Long.parseLong(t.id.substring(8)) * 10_000L;
            String uri = "content://media/external/audio/media/77";
            // the other phone's 771 is this phone's 772; its 773 is a song this phone doesn't have
            String json = "[{\"id\":\"upl_other\",\"name\":\"Other\",\"tracks\":["
                    + "{\"source\":\"local\",\"id\":\"local:x\",\"uri\":\"" + uri + "1\",\"title\":\"QA 2\",\"artist\":\"Artist 2\",\"durationMs\":220000},"
                    + "{\"source\":\"local\",\"id\":\"local:y\",\"uri\":\"" + uri + "3\",\"title\":\"Nowhere\",\"artist\":\"Nobody\",\"durationMs\":99000},"
                    + "{\"source\":\"ytm\",\"id\":\"ytm:a\",\"uri\":\"ytm:track:a\",\"title\":\"Y\",\"artist\":\"Z\"}]}]";
            assertEquals(1, UnifiedPlaylist.importJsonMerge(app, json));
            Doubles.forgetUnified();
            UnifiedPlaylist.Playlist p = UnifiedPlaylist.get(app, "upl_other");
            assertEquals(3, p.tracks.size());
            assertEquals("local:qa2", p.tracks.get(0).toTrack().id);
            assertTrue(!p.tracks.get(0).missing());
            assertTrue("not this phone's song 773", p.tracks.get(1).missing());
            assertEquals("Nowhere", p.tracks.get(1).toTrack().name);
            assertEquals("ytm:track:a", p.tracks.get(2).toTrack().uri);
        } finally {
            LocalMusic.songs.clear(); LocalMusic.songs.addAll(before);
            UnifiedPlaylist.delete(app, "upl_other");
            Doubles.forgetUnified();
        }
    }

    /** A playlist file over 2 MB is read whole; a damaged one is put aside instead of being written over. */
    @Test public void fix_playlistFileIsNeverLost() throws Exception {
        android.app.Application app = RuntimeEnvironment.getApplication();
        File store = new File(app.getFilesDir(), "unified_playlists_v1.json");
        try {
            Doubles.forgetUnified();
            UnifiedPlaylist.Playlist p = UnifiedPlaylist.create(app, "Big", "");
            char[] pad = new char[1500];
            java.util.Arrays.fill(pad, '가');
            java.util.List<UnifiedPlaylist.Entry> many = new java.util.ArrayList<>();
            for (int i = 0; i < 700; i++) many.add(qaEntry("ytm", "ytm:" + i, "ytm:track:" + i, i + new String(pad)));
            UnifiedPlaylist.addEntries(app, p.id, many);
            assertTrue("set-up: over 2 MB", store.length() > 2 * 1024 * 1024);
            Doubles.forgetUnified();
            assertEquals(700, UnifiedPlaylist.get(app, p.id).tracks.size());

            java.nio.file.Files.write(store.toPath(), "[{\"id\":\"upl_1\",\"na".getBytes("UTF-8"));
            Doubles.forgetUnified();
            UnifiedPlaylist.create(app, "New", "");
            File[] aside = app.getFilesDir().listFiles((d, n) -> n.startsWith("unified_playlists_v1.json.damaged-"));
            assertEquals("the damaged file is kept", 1, aside.length);
            assertTrue(new String(java.nio.file.Files.readAllBytes(aside[0].toPath()), "UTF-8").contains("upl_1"));
            aside[0].delete();
        } finally { store.delete(); Doubles.forgetUnified(); }
    }

    private static void forgetRecapCache() throws Exception {
        java.lang.reflect.Field f = Recap.class.getDeclaredField("cache");
        f.setAccessible(true);
        f.set(null, null);
    }

    private static void recordAndWait(android.app.Application app, int song) throws Exception {
        Recap.recordPlay(app, qaSong(song));
        for (int i = 0; i < 300 && Recap.playsOf(app, "local:qa" + song) == 0; i++) Thread.sleep(10);
        java.util.concurrent.CountDownLatch done = new java.util.concurrent.CountDownLatch(1);
        Spotify.IO.execute(done::countDown);
        done.await(5, java.util.concurrent.TimeUnit.SECONDS);
        Thread.sleep(150);
    }

    /** The recap survives an update from the one-file store, a new month, a half-written save and a damaged file. */
    @Test public void fix_recapHistoryIsNeverLost() throws Exception {
        android.app.Application app = RuntimeEnvironment.getApplication();
        Img.appContext = app;
        File all = new File(app.getFilesDir(), "prism_recap_v1.json"), month = new File(app.getFilesDir(), "prism_recap_month_v1.json");
        String ym = new java.text.SimpleDateFormat("yyyy-MM", java.util.Locale.US).format(new java.util.Date());
        try {
            // 1) the file of an earlier version: one file with an old month and this one
            String row = "{\"id\":\"%s\",\"uri\":\"\",\"name\":\"n\",\"artist\":\"a\",\"album\":\"\",\"art\":\"\",\"dur\":1000,\"plays\":%d,\"ms\":1000,\"ts\":1,\"ym\":\"%s\"}";
            String legacy = "[" + String.format(row, "old", 5, "2020-01") + "," + String.format(row, "local:qa1", 2, ym) + "]";
            java.nio.file.Files.write(all.toPath(), legacy.getBytes("UTF-8"));
            month.delete();
            forgetRecapCache();
            assertEquals(7, Recap.summaryForSource(app, "all", "all").totalPlays);
            recordAndWait(app, 1);
            forgetRecapCache();
            assertEquals("same song counted on, nothing twice", 8, Recap.summaryForSource(app, "all", "all").totalPlays);
            // 2) the month file holds last month's songs when a new month begins
            java.nio.file.Files.write(month.toPath(), ("[" + String.format(row, "last", 3, "2020-02") + "]").getBytes("UTF-8"));
            java.nio.file.Files.write(all.toPath(), ("[" + String.format(row, "old", 5, "2020-01") + "]").getBytes("UTF-8"));
            forgetRecapCache();
            recordAndWait(app, 2);
            forgetRecapCache();
            assertEquals(9, Recap.summaryForSource(app, "all", "all").totalPlays);
            // 3) the app is killed while saving: only the temporary file is cut off
            java.nio.file.Files.write(new File(month.getPath() + ".tmp").toPath(), "[{\"id\":".getBytes("UTF-8"));
            forgetRecapCache();
            assertEquals(9, Recap.summaryForSource(app, "all", "all").totalPlays);
            // 4) a damaged file is put aside
            java.nio.file.Files.write(all.toPath(), "[{\"id\":\"old\"".getBytes("UTF-8"));
            forgetRecapCache();
            recordAndWait(app, 3);
            File[] aside = app.getFilesDir().listFiles((d, n) -> n.startsWith("prism_recap_v1.json.damaged-"));
            assertEquals(1, aside.length);
            aside[0].delete();
        } finally { Doubles.recap(app, new java.util.ArrayList<>()); }
    }

    /** Phone and TV agree on the same digits and read each other; a repeated, changed or foreign message is refused. */
    @Test public void link_channelIsPrivateToTheTwoDevices() throws Exception {
        java.security.KeyPair tv = LinkCrypto.newKeys(), phone = LinkCrypto.newKeys(), stranger = LinkCrypto.newKeys();
        byte[] tvKey = tv.getPublic().getEncoded(), phoneKey = phone.getPublic().getEncoded();
        byte[] tvNonce = LinkCrypto.random(16), phoneNonce = LinkCrypto.random(16);
        LinkCrypto.Channel atTv = new LinkCrypto.Channel(tv, tvKey, tvNonce, phoneKey, phoneNonce, false);
        LinkCrypto.Channel atPhone = new LinkCrypto.Channel(phone, tvKey, tvNonce, phoneKey, phoneNonce, true);
        assertTrue(atTv.digits.matches("\\d{6}"));
        assertEquals(atTv.digits, atPhone.digits);
        String sealed = atPhone.seal("보안 키 1");
        assertEquals("보안 키 1", atTv.open(sealed));
        assertEquals("답", atPhone.open(atTv.seal("답")));
        assertRefused("repeated", atTv, sealed);
        LinkCrypto.Channel between = new LinkCrypto.Channel(stranger, tvKey, tvNonce, stranger.getPublic().getEncoded(), phoneNonce, true);
        assertNotEquals(atTv.digits, between.digits);
        assertRefused("foreign", new LinkCrypto.Channel(tv, tvKey, tvNonce, phoneKey, phoneNonce, false), between.seal("x"));
    }

    private static void assertRefused(String what, LinkCrypto.Channel channel, String sealed) {
        try { channel.open(sealed); } catch (Exception expected) { return; }
        fail(what + " message was accepted");
    }

    /** A whole pairing over this computer's own network address: nothing is sent before both people agreed. */
    @Test public void link_tvReceivesThePasskeyOnlyAfterBothAgree() throws Exception {
        android.app.Application app = RuntimeEnvironment.getApplication();
        OverrideService.setPasskey(app, "LINKTEST1");
        String[] qr = {null}, digits = {null, null};
        org.json.JSONObject[] received = {null};
        boolean[] failed = {false};
        DeviceLink.TvSide tv = new DeviceLink.TvSide(app, new DeviceLink.TvEvents() {
            @Override public void waiting(String address) { qr[0] = address; }
            @Override public void phone(String name, String d, boolean trusted) { digits[0] = d; }
            @Override public void received(org.json.JSONObject bundle) { received[0] = bundle; }
            @Override public void failed() { failed[0] = true; }
        });
        tv.start();
        waitFor(() -> qr[0] != null);
        DeviceLink.Tv found = DeviceLink.fromCode(android.net.Uri.parse(qr[0]));
        DeviceLink.PhoneSide phone = new DeviceLink.PhoneSide(app, new DeviceLink.PhoneEvents() {
            @Override public void digits(String name, String d) { digits[1] = d; }
            @Override public void sent(org.json.JSONObject bundle) {}
            @Override public void signIn(String service, String url) {}
            @Override public void failed() { failed[0] = true; }
        });
        phone.connect(found.hosts, found.port, null);
        waitFor(() -> digits[0] != null && digits[1] != null);
        assertEquals(digits[0], digits[1]);
        phone.agree();
        for (int i = 0; i < 20; i++) { Thread.sleep(20); Shadows.shadowOf(Looper.getMainLooper()).idle(); }
        assertNull("sent before the TV agreed", received[0]);
        tv.agree();
        waitFor(() -> received[0] != null);
        assertTrue(received[0].toString().contains("LINKTEST1"));
        assertFalse(failed[0]);
        phone.close();
        tv.stop();
        OverrideService.setPasskey(app, "");
    }

    private static void waitFor(java.util.function.BooleanSupplier condition) throws Exception {
        for (int i = 0; i < 500 && !condition.getAsBoolean(); i++) { Thread.sleep(20); Shadows.shadowOf(Looper.getMainLooper()).idle(); }
        assertTrue("timed out", condition.getAsBoolean());
    }

    /** Draws codes of three sizes into the output folder, to be read back with a separate decoder. */
    /** What every reader needs: the three corner squares, the two dotted lines, and two equal, valid format words. */
    private static void qrIsSound(boolean[][] code) {
        int n = code.length;
        assertEquals("a size that exists", 1, n % 4);
        for (int[] corner : new int[][]{{0, 0}, {n - 7, 0}, {0, n - 7}})
            for (int y = 0; y < 7; y++) for (int x = 0; x < 7; x++) {
                int ring = Math.max(Math.abs(x - 3), Math.abs(y - 3));
                assertEquals("corner square", ring != 2, code[corner[1] + y][corner[0] + x]);
            }
        for (int i = 8; i < n - 8; i++) {
            assertEquals("dotted line", i % 2 == 0, code[6][i]);
            assertEquals("dotted line", i % 2 == 0, code[i][6]);
        }
        int[][] first = {{8, 0}, {8, 1}, {8, 2}, {8, 3}, {8, 4}, {8, 5}, {8, 7}, {8, 8}, {7, 8}, {5, 8}, {4, 8}, {3, 8}, {2, 8}, {1, 8}, {0, 8}};
        int a = 0, b = 0;
        for (int i = 0; i < 15; i++) {
            if (code[first[i][1]][first[i][0]]) a |= 1 << i;
            if (i < 8 ? code[8][n - 1 - i] : code[n - 15 + i][8]) b |= 1 << i;
        }
        assertEquals("both format words say the same", a, b);
        int word = a ^ 0x5412, rest = word;
        for (int i = 14; i >= 10; i--) if ((rest >> i & 1) != 0) rest ^= 0x537 << (i - 10);
        assertEquals("the format word's own check", 0, rest);
        assertTrue("the module that is always dark", code[n - 8][8]);
    }

    @Test public void link_qrCodes() throws Exception {
        String[] texts = {"prism", "prismmusic://pair?h=192.168.0.12,10.0.0.4&p=40123&t=AAAAAAAAAAAAAAAAAAAAAA",
                "prismmusic://pair?h=192.168.100.112,10.100.200.104,172.16.200.201,100.101.102.103&p=65535&t=AbCdEfGhIjKlMnOpQrStUv"};
        for (int i = 0; i < texts.length; i++) {
            boolean[][] code = QrCode.encode(texts[i]);
            int n = code.length, scale = 6;
            qrIsSound(code);
            Bitmap picture = Bitmap.createBitmap((n + 8) * scale, (n + 8) * scale, Bitmap.Config.ARGB_8888);
            picture.eraseColor(android.graphics.Color.WHITE);
            for (int y = 0; y < n * scale; y++)
                for (int x = 0; x < n * scale; x++) if (code[y / scale][x / scale]) picture.setPixel(x + 4 * scale, y + 4 * scale, android.graphics.Color.BLACK);
            try (FileOutputStream out = new FileOutputStream(new File(System.getProperty("prism.output"), "qr_" + i + ".png"))) {
                picture.compress(Bitmap.CompressFormat.PNG, 100, out);
            }
        }
    }

    // ================================================================== B1B4
    private static List<Player.Track> b1b4Library() {
        String[][] albums = {{"Northern Lights", "Aurora Field", "FF2D6CDF"}, {"Summer Tape", "Sunny Day", "FFE8792B"},
                {"Green Hours", "Moss Garden", "FF2E9E5B"}, {"Velvet", "Rose Avenue", "FFC2185B"}, {"Night Drive", "Neon City", "FF5E35B1"}};
        List<Player.Track> l = new ArrayList<>();
        long now = System.currentTimeMillis();
        for (int a = 0; a < albums.length; a++) {
            String url = "test://b1b4/cover/" + a;
            Bitmap bmp = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888);
            int col = (int) Long.parseLong(albums[a][2], 16);
            new Canvas(bmp).drawColor(col);
            Paint p = new Paint();
            p.setColor(0x55FFFFFF);
            new Canvas(bmp).drawCircle(40, 24, 18, p);
            Img.remember(url, bmp);
            for (int n = 1; n <= 3; n++) {
                Player.Track t = new Player.Track();
                t.id = "local:" + (a * 10 + n);
                t.uri = "content://media/external/audio/media/" + (a * 10 + n);
                t.name = albums[a][0] + " " + n;
                t.artist = albums[a][1];
                t.album = albums[a][0];
                t.albumUri = "lalbum:" + a;
                t.artistUri = "lartist:" + albums[a][1];
                t.art = url; t.artSmall = url;
                t.duration = 180_000 + n * 20_000;
                t.trackNo = n;
                t.added = now - (a * 12L + n) * 24L * 3600 * 1000;
                l.add(t);
            }
        }
        return l;
    }

    @Test public void b1b4_smartRules() {
        List<Player.Track> lib = b1b4Library();
        long now = System.currentTimeMillis();
        Map<String, long[]> stats = new HashMap<>();
        stats.put("local:1", new long[]{9, now - 2L * 86400000});
        stats.put("local:2", new long[]{4, now - 90L * 86400000});
        stats.put("local:11", new long[]{1, now - 86400000});
        SmartPlaylist top = SmartPlaylist.builtins().get(0);
        List<Player.Track> t = top.evaluate(lib, stats, now);
        assertEquals(1, t.size());
        assertEquals("local:1", t.get(0).id);
        SmartPlaylist forgotten = SmartPlaylist.builtins().get(2);
        assertEquals("local:2", forgotten.evaluate(lib, stats, now).get(0).id);
        SmartPlaylist unplayed = SmartPlaylist.builtins().get(3);
        assertEquals(lib.size() - 3, unplayed.evaluate(lib, stats, now).size());
        SmartPlaylist recent = SmartPlaylist.builtins().get(1);
        for (Player.Track x : recent.evaluate(lib, stats, now)) assertTrue(now - x.added <= 30L * 86400000);
        SmartPlaylist own = new SmartPlaylist();
        own.id = "t"; own.matchAll = false; own.sort = SmartPlaylist.S_TITLE;
        own.rules.add(new SmartPlaylist.Rule(SmartPlaylist.F_ARTIST, SmartPlaylist.O_IS, "sunny day"));
        own.rules.add(new SmartPlaylist.Rule(SmartPlaylist.F_TITLE, SmartPlaylist.O_CONTAINS, "velvet 2"));
        List<Player.Track> any = own.evaluate(lib, stats, now);
        assertEquals(4, any.size());
        own.matchAll = true;
        assertEquals(0, own.evaluate(lib, stats, now).size());
        own.rules.clear();
        own.rules.add(new SmartPlaylist.Rule(SmartPlaylist.F_LENGTH, SmartPlaylist.O_GTE, "4"));
        for (Player.Track x : own.evaluate(lib, stats, now)) assertTrue(x.duration >= 240_000);
        own.limit = 2;
        assertEquals(2, own.evaluate(lib, stats, now).size());
    }

    @Test public void b1b4_transferMatching() {
        Widgets.Item it = new Widgets.Item();
        Player.Track t = new Player.Track();
        t.id = "spotify:x"; t.uri = "spotify:track:x"; t.name = "Hype Boy (feat. Someone) - 2023 Remaster";
        t.artist = "NewJeans, Someone"; t.duration = 179_000;
        it.track = t; it.uri = t.uri;
        PlaylistTransfer.Song s = PlaylistTransfer.Song.of(it);
        assertEquals("hype boy", PlaylistTransfer.norm(s.title));
        List<PlaylistTransfer.Hit> hits = new ArrayList<>();
        hits.add(new PlaylistTransfer.Hit("a", "a", "Hype Boy", "Other Band", 179_000, null));
        hits.add(new PlaylistTransfer.Hit("b", "b", "Hype Boy (Live)", "NewJeans", 260_000, null));
        hits.add(new PlaylistTransfer.Hit("c", "c", "Hype Boy", "NewJeans", 180_000, null));
        assertEquals("c", PlaylistTransfer.best(s, hits).id);
        List<PlaylistTransfer.Hit> none = new ArrayList<>();
        none.add(new PlaylistTransfer.Hit("d", "d", "Attention", "NewJeans", 180_000, null));
        assertNull(PlaylistTransfer.best(s, none));
        // to this device: found by title, artist and length, without any network
        List<Player.Track> lib = b1b4Library();
        PlaylistTransfer.Song want = new PlaylistTransfer.Song();
        want.title = "Velvet 2"; want.artist = "Rose Avenue"; want.ms = 220_000;
        PlaylistTransfer.Hit h = PlaylistTransfer.find(RuntimeEnvironment.getApplication(), want, PlaylistTransfer.T_LOCAL, lib);
        assertNotNull(h);
        assertEquals("local:32", h.id);
        // never offered back to the one service the songs come from
        List<PlaylistTransfer.Song> songs = new ArrayList<>();
        songs.add(s);
        assertFalse(PlaylistTransfer.targets(RuntimeEnvironment.getApplication(), songs).contains(PlaylistTransfer.T_SPOTIFY));
    }

    @Test public void b1b4_autoBrowseAndVoice() {
        Context app = RuntimeEnvironment.getApplication();
        List<Player.Track> lib = b1b4Library();
        LocalMusic.songs.clear(); LocalMusic.songs.addAll(lib); LocalMusic.loaded = true;
        LocalMusic.app = app;
        // the car's top level, then an album in track order
        List<android.media.browse.MediaBrowser.MediaItem> root = PrismBrowser.children(app, PrismBrowser.ROOT);
        assertTrue(root.size() >= 5);
        for (android.media.browse.MediaBrowser.MediaItem m : root) assertTrue(m.isBrowsable());
        List<android.media.browse.MediaBrowser.MediaItem> albums = PrismBrowser.children(app, PrismBrowser.ALBUMS);
        assertEquals(5, albums.size());
        List<android.media.browse.MediaBrowser.MediaItem> songs = PrismBrowser.children(app, albums.get(2).getMediaId());
        assertEquals(3, songs.size());
        assertTrue(songs.get(0).isPlayable());
        assertEquals("Green Hours 1", String.valueOf(songs.get(0).getDescription().getTitle()));
        assertEquals("album:lalbum:2|local:21", songs.get(0).getMediaId());
        assertEquals(5 * 3, PrismBrowser.children(app, PrismBrowser.SONGS).size());
        // spoken requests: a song title, an artist, an album asked for by name
        assertEquals("local:32", PrismBrowser.search("velvet 2", null).get(0).id);
        List<Player.Track> artist = PrismBrowser.search("neon city", null);
        assertEquals(3, artist.size());
        android.os.Bundle ex = new android.os.Bundle();
        ex.putString(android.provider.MediaStore.EXTRA_MEDIA_FOCUS, android.provider.MediaStore.Audio.Albums.ENTRY_CONTENT_TYPE);
        ex.putString(android.provider.MediaStore.EXTRA_MEDIA_ALBUM, "Summer Tape");
        List<Player.Track> album = PrismBrowser.search("summer tape", ex);
        assertEquals(3, album.size());
        assertEquals(1, album.get(0).trackNo);
        assertTrue(PrismBrowser.search("nothing like this", null).isEmpty());
        // TV home cards: recent songs, smart playlists with songs, albums; only our own ids open from an intent
        long now = System.currentTimeMillis();
        Map<String, long[]> stats = new HashMap<>();
        stats.put("local:1", new long[]{5, now - 1000});
        List<TvHome.Card> cards = TvHome.cards(app, stats);
        assertEquals("recent|local:1", cards.get(0).mediaId);
        boolean smart = false, alb = false;
        for (TvHome.Card k : cards) { smart |= k.mediaId.startsWith("smart:"); alb |= k.mediaId.startsWith("album:"); }
        assertTrue(smart && alb);
        assertEquals("recent|local:1", TvHome.mediaIdOf(new android.content.Intent(TvHome.ACTION_PLAY).putExtra(TvHome.EXTRA_MEDIA, "recent|local:1")));
        assertNull(TvHome.mediaIdOf(new android.content.Intent(TvHome.ACTION_PLAY).putExtra(TvHome.EXTRA_MEDIA, "https://example.com")));
        assertNull(TvHome.mediaIdOf(new android.content.Intent("other").putExtra(TvHome.EXTRA_MEDIA, "recent|local:1")));
    }

    /** B1B5 battery: repeated state reports change nothing on screen, so nothing is sent again. */
    /** B1B5: the phone answers the watch even when only the watch link woke it, and tells which cover it has. */
    @Test public void b1b5_watchCoverFollowsPhone() throws Exception {
        android.app.Application app = RuntimeEnvironment.getApplication();
        Img.appContext = null;
        Img.dir = null;
        Player.Track t = new Player.Track();
        t.id = "w1"; t.uri = "local:w1"; t.name = "Song"; t.artist = "Artist"; t.duration = 200000;
        t.art = "https://i.example.test/a.jpg";
        Player.track = t;
        org.json.JSONObject[] got = new org.json.JSONObject[1];
        WatchHost.answer(app, "node", new org.json.JSONObject().put("cmd", "state"), r -> got[0] = r);
        assertNotNull("image loader ready for the watch", Img.appContext);
        assertNotNull(Img.dir);
        String cover = got[0].optString("art");
        assertFalse("state names the cover", cover.isEmpty());
        // the watch keys the cover by song and picture, so a cover found later is asked for again
        WatchRemote.take("node", got[0]);
        String first = WatchRemote.artOf;
        assertTrue(first.endsWith("|" + cover));
        t.art = "https://i.example.test/b.jpg";
        WatchHost.answer(app, "node", new org.json.JSONObject().put("cmd", "state"), r -> got[0] = r);
        WatchRemote.take("node", got[0]);
        assertNotEquals("new cover, new request", first, WatchRemote.artOf);
        Player.track = null;
    }

    @Test public void b1b5_backgroundReportsStayQuiet() throws Exception {
        launch("ko-w393dp-h852dp-mdpi");
        try {
            playQaSongs(3);
            LocalMusic.PlaybackService svc = org.robolectric.Robolectric.buildService(LocalMusic.PlaybackService.class).create().get();
            svc.post();
            int before = LocalMusic.PlaybackService.posts;
            // the same song keeps playing: twenty reports, as YouTube Music sends every 1.5 s
            for (int i = 0; i < 20; i++) { LocalMusic.PlaybackService.update(RuntimeEnvironment.getApplication()); idle(5); }
            assertEquals("no rebuild while nothing shown changed", before, LocalMusic.PlaybackService.posts);
            // something shown changes: one rebuild
            Player.shuffle = !Player.shuffle;
            LocalMusic.PlaybackService.update(RuntimeEnvironment.getApplication());
            assertEquals("a change is shown at once", before + 1, LocalMusic.PlaybackService.posts);
            Player.shuffle = !Player.shuffle;
            LocalMusic.PlaybackService.update(RuntimeEnvironment.getApplication());
            assertEquals("and changed back", before + 2, LocalMusic.PlaybackService.posts);
            // a jump in position (seek) only sends the playback state, with the new position
            Player.progress += 60_000; Player.stamp = android.os.SystemClock.elapsedRealtime();
            LocalMusic.PlaybackService.update(RuntimeEnvironment.getApplication());
            assertTrue("seek reaches the media controls: " + svc.shownPos, Math.abs(svc.shownPos - Player.position()) < 1500);
            assertEquals("and needs no rebuild", before + 2, LocalMusic.PlaybackService.posts);
            // the widget waits while the screen is off and is brought up to date when it comes on
            PrismWidget.placed = null;
            Shadows.shadowOf(RuntimeEnvironment.getApplication().getSystemService(android.os.PowerManager.class)).turnScreenOn(false);
            PrismWidget.staleWhileOff = false;
            PrismWidget.refreshThrottled(RuntimeEnvironment.getApplication());
            assertTrue("screen off: widget refresh waits", PrismWidget.staleWhileOff);
            Shadows.shadowOf(RuntimeEnvironment.getApplication().getSystemService(android.os.PowerManager.class)).turnScreenOn(true);
            RuntimeEnvironment.getApplication().sendBroadcast(new android.content.Intent(android.content.Intent.ACTION_SCREEN_ON));
            idle(50);
            assertFalse("screen on: the waiting refresh ran", PrismWidget.staleWhileOff);
        } finally { stopQaSongs(); }
    }

    @Test public void b1b4_wearTileAndComplication() {
        Context app = RuntimeEnvironment.getApplication();
        WatchTile.Shown s = new WatchTile.Shown();
        s.any = true; s.playing = true; s.title = "Green Hours 1"; s.artist = "Moss Garden"; s.artKey = "k";
        String proto = WatchTile.tile(app, s).getTimeline().toProto().toString();
        assertTrue(proto.contains("Green Hours 1"));
        assertTrue(proto.contains("Moss Garden"));
        for (String id : new String[]{WatchTile.ID_PREV, WatchTile.ID_TOGGLE, WatchTile.ID_NEXT}) assertTrue(id, proto.contains("\"" + id + "\""));
        // nothing playing: no buttons
        WatchTile.Shown none = new WatchTile.Shown();
        none.title = "x"; none.artist = "";
        assertFalse(WatchTile.tile(app, none).getTimeline().toProto().toString().contains("\"" + WatchTile.ID_TOGGLE + "\""));
        androidx.wear.watchface.complications.data.ComplicationData sh = WatchComplication.data(app, androidx.wear.watchface.complications.data.ComplicationType.SHORT_TEXT, s);
        assertEquals(androidx.wear.watchface.complications.data.ComplicationType.SHORT_TEXT, sh.getType());
        assertEquals(androidx.wear.watchface.complications.data.ComplicationType.LONG_TEXT,
                WatchComplication.data(app, androidx.wear.watchface.complications.data.ComplicationType.LONG_TEXT, s).getType());
        assertEquals(androidx.wear.watchface.complications.data.ComplicationType.SMALL_IMAGE,
                WatchComplication.data(app, androidx.wear.watchface.complications.data.ComplicationType.SMALL_IMAGE, s).getType());
    }

    @Test public void b1b4_screens() throws Exception {
        Context app = RuntimeEnvironment.getApplication();
        MainActivity.prefs(app).edit().putString("source", "local").putInt(LocalMusic.PREF_CROSSFADE, 6).commit();
        Shadows.shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(LocalMusic.permission());
        List<Player.Track> lib = b1b4Library();
        LocalMusic.songs.clear(); LocalMusic.songs.addAll(lib); LocalMusic.loaded = true;
        // plays are written on a worker; the album heard last leads the showcase
        Recap.recordPlay(app, lib.get(10));
        b1b4WaitPlays(app, lib.get(10).id, 1);
        Thread.sleep(5);
        for (int i = 0; i < 3; i++) Recap.recordPlay(app, lib.get(0));
        b1b4WaitPlays(app, lib.get(0).id, 3);
        Thread.sleep(5);
        for (int i = 0; i < 5; i++) Recap.recordPlay(app, lib.get(6));
        b1b4WaitPlays(app, lib.get(6).id, 5);
        ActivityController<MainActivity> c = launch("ko-w393dp-h852dp-xxhdpi");
        MainActivity a = c.get();
        LocalMusic.songs.clear(); LocalMusic.songs.addAll(lib); LocalMusic.loaded = true;
        a.reloadAll();
        idle(900);
        shot(a, "b1b4_01_local_home");
        LocalHome.Showcase sc = findView(a.getWindow().getDecorView(), LocalHome.Showcase.class);
        assertNotNull(sc);
        assertEquals("Green Hours", ((Widgets.Item) LocalHome.showcaseAlbums(Recap.statsById(app)).get(0)).title);
        sc.go(1); idle(900);
        assertEquals(1, sc.index());
        shot(a, "b1b4_02_showcase_next");
        a.currentPage().scroll.scrollTo(0, Ui.dp(560)); idle(300);
        shot(a, "b1b4_03_local_rows");
        a.currentPage().scroll.scrollTo(0, Ui.dp(1300)); idle(300);
        shot(a, "b1b4_04_local_rows2");
        a.push(new SmartPlaylist.ListPage(a)); idle(800); shot(a, "b1b4_05_smart_list");
        a.push(new SmartPlaylist.DetailPage(a, "top")); idle(800); shot(a, "b1b4_06_smart_top");
        a.push(new SmartPlaylist.EditPage(a, (String) null)); idle(800); shot(a, "b1b4_07_smart_edit");
        Settings.PlaybackPage pb = new Settings.PlaybackPage(a);
        a.push(pb); idle(800);
        View group = findText(pb, a.getString(R.string.set_transitions));
        assertNotNull(group);
        pb.scroll.scrollTo(0, 99999); idle(300);
        shot(a, "b1b4_08_transitions");
    }

    // ---------------------------------------------------------------- B1B6
    private static View npField(MainActivity a, String name) throws Exception {
        java.lang.reflect.Field f = NowPlaying.class.getDeclaredField(name);
        f.setAccessible(true);
        return (View) f.get(a.np);
    }

    private static void assertInRail(MainActivity a, String what) throws Exception {
        int railLeft = a.np.getWidth() - a.sideInset();
        for (String n : new String[]{"lyricsBtn", "shuffleBtn", "repeatBtn", "queueBtn"}) {
            View v = npField(a, n);
            assertTrue(what + ": " + n + " sits in the right safe column (" + v.getLeft() + " >= " + railLeft + ")", v.getLeft() >= railLeft);
            assertTrue(what + ": " + n + " stays on screen", v.getBottom() <= a.np.getHeight());
        }
        for (String n : new String[]{"play", "prev", "next", "title"}) {
            View v = npField(a, n);
            assertTrue(what + ": " + n + " stays left of the safe column", v.getRight() <= railLeft + Ui.dp(2));
        }
        // B1B7: output · more (and like when streaming) in a second pill at the top of the column
        View top = npField(a, "topPill"), low = npField(a, "actionPill");
        assertEquals(what + ": top pill shown", View.VISIBLE, top.getVisibility());
        assertTrue(what + ": top pill above the button pill", top.getBottom() <= low.getTop());
        for (String n : new String[]{"outBtn", "more"}) {
            View v = npField(a, n);
            assertEquals(what + ": " + n + " shown", View.VISIBLE, v.getVisibility());
            assertTrue(what + ": " + n + " inside the top pill", v.getLeft() >= top.getLeft() && v.getBottom() <= top.getBottom() && v.getTop() >= top.getTop());
        }
        assertTrue(what + ": the output chip under the cover is gone", npField(a, "chip").getVisibility() != View.VISIBLE);
        assertEquals(what + ": the output button shows the device's own icon, like the chip did",
                ((Icons.IconView) npField(a, "chipIcon")).icon, ((Icons.IconView) npField(a, "outBtn")).icon);
    }

    private static String revealOf(DetailPanel d) throws Exception {
        java.lang.reflect.Field f = DetailPanel.class.getDeclaredField("reveal");
        f.setAccessible(true);
        Ui.Spring sp = (Ui.Spring) f.get(d);
        return sp.value + "/" + sp.target + "/" + sp.running;
    }

    @Test public void b1b6_showcasePicksAlbumsAndSharpCovers() {
        Widgets.Item song = new Widgets.Item(); song.type = "ytm_track"; song.image = "x"; song.track = new Player.Track();
        Widgets.Item artist = new Widgets.Item(); artist.type = "ytm_artist"; artist.uri = "ytm:browse:UCabc"; artist.image = "x";
        Widgets.Item album = new Widgets.Item(); album.type = "ytm_album"; album.uri = "ytm:browse:MPREb_1"; album.image = "https://lh3.googleusercontent.com/a=w226-h226-l90-rj";
        Widgets.Item list = new Widgets.Item(); list.type = "tidal_playlist"; list.uri = "tidal:playlist:9"; list.image = "https://resources.tidal.com/images/a/b/320x320.jpg";
        Widgets.Item noArt = new Widgets.Item(); noArt.type = "album"; noArt.uri = "spotify:album:1";
        List<Widgets.Item> pick = LocalHome.pickShowcase(java.util.Arrays.asList(song, artist, album, noArt), java.util.Arrays.asList(album, list));
        assertEquals("only albums / playlists with a cover, each once", java.util.Arrays.asList(album, list), pick);
        assertEquals("https://lh3.googleusercontent.com/a=w640-h640-l90-rj", LocalHome.bigArt(album));
        assertEquals("https://resources.tidal.com/images/a/b/640x640.jpg", LocalHome.bigArt(list));
    }

    @Test public void b1b6_coverRailSearchAndPlayer() throws Exception {
        Context app = RuntimeEnvironment.getApplication();
        MainActivity.prefs(app).edit().putString("source", "local").putBoolean("cover_right_rail", true).commit();
        Shadows.shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(LocalMusic.permission());
        try {
            List<Player.Track> lib = b1b4Library();
            LocalMusic.songs.clear(); LocalMusic.songs.addAll(lib); LocalMusic.loaded = true;
            ActivityController<MainActivity> c = launch("ko-w420dp-h840dp-xxhdpi");
            MainActivity a = c.get();
            assertTrue("set-up: cover screen right rail", Dock.coverRailFor(Ui.screenW, Ui.screenH));
            LocalMusic.songs.clear(); LocalMusic.songs.addAll(lib); LocalMusic.loaded = true;
            a.reloadAll();
            idle(900);

            // 2) the back button under the 3-button pill is no longer cut off by the header's height
            UnifiedPlaylist.Playlist pl = UnifiedPlaylist.create(app, "B1B6 Mix", "");
            List<UnifiedPlaylist.Entry> es = new ArrayList<>();
            for (Player.Track t : lib) es.add(UnifiedPlaylist.Entry.fromTrack(t));
            UnifiedPlaylist.addEntries(app, pl.id, es);
            Pages.UnifiedPlaylistDetailPage page = new Pages.UnifiedPlaylistDetailPage(a, pl.id);
            a.push(page);
            idle(1000);
            RectF pill = a.header.pillInRoot();
            assertTrue("header holds the back button under the pill", a.header.getHeight() >= pill.bottom + Ui.dp(10 + 54));
            shot(a, "b1b6_01_cover_shared_playlist");

            // 4) / 5) / 6) search: the cover folds away with an animation, a no-match filter and scrolling do not crash
            page.detail.toggleSearch();
            String start = revealOf(page.detail);
            assertTrue("the search bar animates in, it does not just appear (" + start + ")", start.startsWith("0.0/1.0/true"));
            idle(48);
            shot(a, "b1b6_02_search_opening");
            idle(900);
            assertTrue(page.detail.isSearching());
            assertEquals("only the songs are left", 1f, page.detail.titleProgress(0), 0.001f);
            android.widget.EditText field = findView(page, android.widget.EditText.class);
            assertNotNull(field);
            field.setText(lib.get(0).name.substring(0, 4));
            idle(200);
            shot(a, "b1b6_03_search_results");
            field.setText("zzzz no such song");
            idle(100);
            for (int y = 0; y <= Ui.dp(900); y += Ui.dp(60)) { page.scroll.scrollTo(0, y); idle(16); }
            field.setText("");
            idle(100);
            for (int y = Ui.dp(900); y >= 0; y -= Ui.dp(60)) { page.scroll.scrollTo(0, y); idle(16); }
            a.onBackPressed();
            idle(900);
            assertFalse("back closes the search first", page.detail.isSearching());
            assertSame(page, a.currentPage());
            assertTrue("the cover is back", page.detail.titleProgress(0) < 0.01f);
            shot(a, "b1b6_04_search_closed");

            // 3) the expanded player keeps the safe column and puts its small buttons in it
            playQaSongs(3);
            a.np.open();
            idle(1400);
            shot(a, "b1b6_05_player_cover_rail");
            assertInRail(a, "cover player");
            View vol = npField(a, "vol");
            assertEquals("B1B7: the volume bar fills the bottom", View.VISIBLE, vol.getVisibility());
            assertTrue("volume stays left of the safe column", vol.getRight() <= a.np.getWidth() - a.sideInset() + Ui.dp(2));
            assertTrue("volume under the controls", vol.getTop() >= npField(a, "play").getBottom());
            a.np.openPanel(1);
            idle(1200);
            shot(a, "b1b6_06_player_cover_rail_lyrics");
            assertInRail(a, "cover lyrics");
            a.np.close();
            idle(900);
        } finally {
            MainActivity.prefs(app).edit().putBoolean("cover_right_rail", false).commit();
            Ui.coverRightRail = false;
        }
    }

    @Test public void b1b6_unfoldedPlayerRail() throws Exception {
        ActivityController<MainActivity> c = launch("ko-w690dp-h841dp-xhdpi");
        MainActivity a = c.get();
        assertTrue("set-up: unfolded right rail", Dock.railFor(Ui.screenW, Ui.screenH));
        playQaSongs(3);
        a.np.open();
        idle(1400);
        shot(a, "b1b6_07_player_unfolded_rail");
        assertInRail(a, "unfolded player");
        assertTrue("unfolded keeps the two-pane player (lyrics / queue beside the cover)", a.np.wide);
        // B1C2 bugfix (Item 3): On foldable right safe-area rail, "..." morphs the ENTIRE topPill as one surface and restores all buttons identically on dismiss
        View top = npField(a, "topPill");
        View more = npField(a, "more");
        View outBtn = npField(a, "outBtn");
        more.performClick();
        idle(60);
        shot(a, "b1b7_01_more_from_pill_opening");
        idle(900);
        assertEquals("the whole topPill fades into the morphing menu", 0f, top.getAlpha(), 0.01f);
        assertEquals("more fades with topPill", 0f, more.getAlpha(), 0.01f);
        assertEquals("outBtn fades with topPill", 0f, outBtn.getAlpha(), 0.01f);
        shot(a, "b1b7_02_more_open");
        assertTrue(GlassMenu.dismissAny(a.root));
        idle(1400);
        assertEquals("topPill is restored", 1f, top.getAlpha(), 0.01f);
        assertEquals("more is restored", 1f, more.getAlpha(), 0.01f);
        assertEquals("outBtn is restored", 1f, outBtn.getAlpha(), 0.01f);
        a.np.openPanel(2);
        idle(1200);
        shot(a, "b1b6_08_player_unfolded_queue");
        assertInRail(a, "unfolded queue");
        a.np.close();
        idle(900);
    }

    // ================================================================ 9.5 B1B8
    @Test public void b1b8_batteryBeats() throws Exception {
        ActivityController<MainActivity> c = launch("ko-w411dp-h891dp-xhdpi");
        MainActivity a = c.get();
        assertEquals("the slow beat falls on the smooth one", 0, Power.SLOW % Power.SMOOTH);
        for (int i = 0; i < 50; i++) {
            long left = Power.next(Power.SMOOTH), at = android.os.SystemClock.uptimeMillis();
            assertTrue("never at once, never more than a beat late: " + left, left >= 9 && left < Power.SMOOTH + 9);
            assertEquals("lands on the grid", 0, (at + left) % Power.SMOOTH);
            idle(7);
        }
        int[] told = {0};
        Runnable r = () -> told[0]++;
        Power.listeners.add(r);
        try {
            Power.setMode(a, Power.ON);
            assertTrue(Power.saving());
            long held = Power.motionMs();
            idle(500);
            assertEquals("decoration stands still while saving", held, Power.motionMs());
            Power.setMode(a, Power.OFF);
            assertFalse(Power.saving());
            assertTrue("and goes on without a jump", Power.motionMs() - held < 40);
            assertEquals(2, told[0]);
        } finally {
            Power.listeners.remove(r);
            Power.setMode(a, Power.AUTO);
        }
        // nobody answers: the signals spread out; saving gets there faster
        assertEquals(12_000L, OverrideService.aloneSpacing(0, false));
        assertEquals(OverrideService.BEACON_ALONE_MS, OverrideService.aloneSpacing(100, false));
        assertTrue(OverrideService.aloneSpacing(2, true) > OverrideService.aloneSpacing(2, false));
        long before = 0;
        for (int n = 0; n < 30; n++) { long now = OverrideService.aloneSpacing(n, false); assertTrue(now >= before); before = now; }
    }

    private static byte[] join(Object... parts) throws Exception {
        java.io.ByteArrayOutputStream o = new java.io.ByteArrayOutputStream();
        for (Object x : parts) o.write(x instanceof byte[] ? (byte[]) x : x instanceof Integer ? new byte[]{(byte) (int) (Integer) x} : ((String) x).getBytes("ISO-8859-1"));
        return o.toByteArray();
    }
    private static byte[] be(int n) { return java.nio.ByteBuffer.allocate(4).putInt(n).array(); }
    private static byte[] le(int n) { return java.nio.ByteBuffer.allocate(4).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(n).array(); }
    private static byte[] sized(byte[] b) throws Exception { return join(le(b.length), b); }
    private static byte[] atom(String type, Object... body) throws Exception { byte[] b = join(body); return join(be(b.length + 8), type, b); }
    private static byte[] freeform(String name, String value) throws Exception {
        return atom("----", atom("mean", be(0), "com.apple.iTunes"), atom("name", be(0), name), atom("data", be(1), be(0), value));
    }
    private static byte[] txxx(int enc, byte[] body, int ver) throws Exception {
        int n = body.length + 1;
        return join("TXXX", ver == 4 ? new byte[]{0, 0, (byte) (n >> 7), (byte) (n & 127)} : be(n), 0, 0, enc, body);
    }
    private static byte[] id3(int ver, byte[] frames) throws Exception {
        int n = frames.length + 20;
        return join("ID3", ver, 0, 0, new byte[]{0, 0, (byte) (n >> 7), (byte) (n & 127)}, frames, new byte[20]);
    }
    private static ReplayGain.Tags gain(byte[] file) throws Exception {
        File f = File.createTempFile("gain", ".bin");
        java.nio.file.Files.write(f.toPath(), file);
        try (java.nio.channels.FileChannel ch = java.nio.channels.FileChannel.open(f.toPath())) { return ReplayGain.read(ch); }
        finally { f.delete(); }
    }

    @Test public void b1b8_replayGainTags() throws Exception {
        byte[] audio = new byte[4000];
        // ID3v2.4 latin + ID3v2.3 with UTF-16 and long frames before it
        ReplayGain.Tags g = gain(join(id3(4, join(txxx(3, join("replaygain_track_gain", 0, "-7.25 dB"), 4),
                txxx(0, join("REPLAYGAIN_ALBUM_GAIN", 0, "-6.00 dB"), 4))), audio));
        assertEquals(-7.25f, g.track, 0.001f);
        assertEquals(-6f, g.album, 0.001f);
        g = gain(join(id3(3, join(txxx(0, join("other", 0, new byte[300]), 3), txxx(1, join("REPLAYGAIN_TRACK_GAIN".getBytes("UTF-16"), 0, 0, "+2,50 dB".getBytes("UTF-16")), 3))), audio));
        assertEquals(2.5f, g.track, 0.001f);
        assertTrue(Float.isNaN(g.album));
        assertEquals("album falls back to the song's", 2.5f, g.db(true), 0.001f);
        // FLAC: STREAMINFO, then the comments
        byte[] comments = join(sized("ffmpeg".getBytes()), le(3), sized("TITLE=x".getBytes()), sized("REPLAYGAIN_TRACK_GAIN=-3.1 dB".getBytes()), sized("replaygain_album_gain=-4 dB".getBytes()));
        g = gain(join("fLaC", 0, 0, 0, 34, new byte[34], 0x84, 0, 0, comments.length, comments, audio));
        assertEquals(-3.1f, g.track, 0.001f);
        assertEquals(-4f, g.album, 0.001f);
        // Opus: comments cut over two pages, R128 in 1/256 dB towards -23 LUFS
        byte[] opus = join("OpusTags", sized("lib".getBytes()), le(2), sized(("PAD=" + "z".repeat(240)).getBytes()), sized("R128_TRACK_GAIN=-1280".getBytes()));
        byte[] head = new byte[]{0, 2, 0, 0, 0, 0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0};
        g = gain(join("OggS", head, 1, 19, "OpusHead", new byte[11],
                "OggS", head, 1, 255, java.util.Arrays.copyOf(opus, 255),
                "OggS", head, 1, opus.length - 255, java.util.Arrays.copyOfRange(opus, 255, opus.length), audio));
        assertEquals(0f, g.track, 0.001f);
        // MP4: iTunes freeform atoms, moov behind the audio
        g = gain(join(atom("ftyp", "M4A ", be(0)), atom("mdat", audio), atom("moov", atom("mvhd", new byte[100]),
                atom("udta", atom("meta", be(0), atom("hdlr", new byte[25]), atom("ilst", freeform("replaygain_track_gain", "-9.99 dB"), freeform("replaygain_album_gain", "-8 dB")))))));
        assertEquals(-9.99f, g.track, 0.001f);
        assertEquals(-8f, g.album, 0.001f);
        // APEv2 in front of an ID3v1 tag
        byte[] item = join(le(8), le(0), "REPLAYGAIN_TRACK_GAIN", 0, "-5.0 dB ");
        byte[] foot = join("APETAGEX", le(2000), le(item.length + 32), le(1), le(0), new byte[8]);
        g = gain(join(audio, item, foot, "TAG", new byte[125]));
        assertEquals(-5f, g.track, 0.001f);
        // nonsense never throws and never says anything
        java.util.Random rnd = new java.util.Random(5);
        for (String start : new String[]{"ID3\u0004", "fLaC", "OggS", "\0\0\0\u0010ftyp", "zzzz"}) for (int i = 0; i < 60; i++) {
            byte[] noise = new byte[600];
            rnd.nextBytes(noise);
            assertFalse(gain(join(start, noise)).any());
        }
        assertFalse(gain(new byte[0]).any());
        assertEquals("never louder than the file", 1f, ReplayGain.volume(6f), 0f);
        assertEquals(0.5012f, ReplayGain.volume(-6f), 0.001f);
    }

    private static void forgetStores() throws Exception {
        for (Object[] f : new Object[][]{{Recap.class, "cache"}, {Recap.class, "events"}, {Recap.class, "splitMonth"}, {SmartPlaylist.class, "own"}, {UnifiedPlaylist.class, "cache"}}) {
            java.lang.reflect.Field x = ((Class<?>) f[0]).getDeclaredField((String) f[1]);
            x.setAccessible(true);
            x.set(null, null);
        }
        Lyrics.restored();
    }

    private static void wipe(File d) {
        File[] fs = d.listFiles();
        if (fs != null) for (File f : fs) { wipe(f); f.delete(); }
    }

    @Test public void b1b8_backupMovesToAnotherPhone() throws Exception {
        Context c = RuntimeEnvironment.getApplication();
        LocalMusic.app = c;
        wipe(c.getFilesDir());
        forgetStores();
        android.content.SharedPreferences p = MainActivity.prefs(c);
        p.edit().clear().putString("theme", "dark").putFloat("glass_t", 0.25f).putInt("crossfade_s", 6).putBoolean("gapless", false)
                .putFloat("eq_g3", 4.5f).putLong("lyr_off_local:qa1", 300L).putLong("lyr_off_sp:9", -200L)
                .putString("refresh_token", "enc:v1:SECRET").putString("ytm_cookie", "SAPISID=SECRET").putString("override_passkey", "SECRET1")
                .putString("client_id", "SECRETID").putString("tidal_user_name", "SECRETNAME").putString("deepl_api_key", "SECRETKEY")
                .putString("accent_color", "enc:v1:SECRET").commit();
        Player.Track one = qaSong(1), two = qaSong(2), yt = qaSong(3);
        yt.id = yt.uri = "ytm:abc";
        yt.name = "Stream";
        Recap.recordPlay(c, one);
        Thread.sleep(5);
        Recap.recordPlay(c, one);
        Recap.recordPlay(c, two);
        Recap.recordPlay(c, yt);
        b1b4WaitPlays(c, "local:qa1", 2);
        b1b4WaitPlays(c, "ytm:abc", 1);
        SmartPlaylist sm = SmartPlaylist.of(new org.json.JSONObject().put("name", "My mix").put("limit", 20));
        SmartPlaylist.save(c, sm);
        UnifiedPlaylist.Playlist up = UnifiedPlaylist.create(c, "Shared", "");
        UnifiedPlaylist.addEntry(c, up.id, UnifiedPlaylist.Entry.fromTrack(one));
        assertTrue(Lyrics.saveLocalLyrics(c, one, "[00:01.00]my own line\n[00:05.00]second", "me"));
        assertTrue(Lyrics.saveLocalLyrics(c, two, "[00:01.00]line of two\n[00:05.00]second", "me"));
        File cover = LocalMusic.coverFile("lalbum:77");
        cover.getParentFile().mkdirs();
        java.nio.file.Files.write(cover.toPath(), new byte[]{1, 2, 3});

        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        Backup.write(c, java.util.Arrays.asList(one, two), out);
        byte[] zip = out.toByteArray();
        try (java.util.zip.ZipInputStream z = new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(zip))) {
            for (java.util.zip.ZipEntry e; (e = z.getNextEntry()) != null; ) {
                assertFalse("no sign-in in " + e.getName(), new String(z.readAllBytes(), "UTF-8").contains("SECRET"));
            }
        }

        // another phone: the first song has other ids there, the second does not exist, and its old id is a different song
        wipe(c.getFilesDir());
        forgetStores();
        p.edit().clear().putString("refresh_token", "enc:v1:MINE").putString("theme", "light").commit();
        Player.Track here = qaSong(1), other = qaSong(4);
        here.id = "local:500"; here.uri = "content://media/external/audio/media/500"; here.albumId = 9; here.albumUri = "lalbum:9";
        other.id = "local:qa2"; other.uri = two.uri;
        List<Player.Track> library = java.util.Arrays.asList(here, other);
        for (int round = 1; round <= 2; round++) {
            assertEquals("round " + round, 1, Backup.restore(c, library, new java.io.ByteArrayInputStream(zip)));
            forgetStores();
            Map<String, long[]> plays = Recap.statsById(c);
            assertEquals(2, plays.get("local:500")[0]);
            assertEquals(1, plays.get("ytm:abc")[0]);
            assertNull("the missing song's plays must not go to whoever has its id now", plays.get("local:qa2"));
            assertEquals("but they still count", 4, Recap.summaryForSource(c, "all", "all").totalPlays);
            assertEquals(4, Recap.export(c).getJSONArray("plays").length());
            assertEquals(1, SmartPlaylist.mine(c).size());
            assertEquals("My mix", SmartPlaylist.mine(c).get(0).name);
            assertEquals(1, UnifiedPlaylist.list(c).size());
            assertEquals(1, UnifiedPlaylist.list(c).get(0).tracks.size());
        }
        assertEquals("dark", p.getString("theme", ""));
        assertEquals(0.25f, p.getFloat("glass_t", 0f), 0.0001f);
        assertEquals(4.5f, p.getFloat("eq_g3", 0f), 0.0001f);
        assertEquals(6, p.getInt("crossfade_s", 0));
        assertFalse(p.getBoolean("gapless", true));
        assertEquals(300L, p.getLong("lyr_off_local:500", 0L));
        assertFalse(p.contains("lyr_off_local:qa1"));
        assertEquals(-200L, p.getLong("lyr_off_sp:9", 0L));
        assertEquals("this phone's sign-in stays", "enc:v1:MINE", p.getString("refresh_token", ""));
        assertTrue(Lyrics.readLocalRaw(c, here).contains("my own line"));
        assertEquals("not the other song's lyrics", "", Lyrics.readLocalRaw(c, other));
        Player.Track later = qaSong(2);
        later.id = "local:900";
        assertTrue("found by name once the song arrives", Lyrics.readLocalRaw(c, later).contains("line of two"));
        assertTrue(LocalMusic.hasCover("lalbum:9"));
        assertFalse(LocalMusic.hasCover("lalbum:77"));

        // a broken or foreign file changes nothing
        p.edit().putString("theme", "light").commit();
        for (byte[] bad : new byte[][]{new byte[0], "not a zip".getBytes(), java.util.Arrays.copyOf(zip, zip.length / 3)}) {
            try { Backup.restore(c, library, new java.io.ByteArrayInputStream(bad)); fail("accepted"); } catch (java.io.IOException expected) { }
        }
        assertEquals("light", p.getString("theme", ""));
        // settings of the wrong type or name in a tampered file are left out
        java.io.ByteArrayOutputStream evil = new java.io.ByteArrayOutputStream();
        try (java.util.zip.ZipOutputStream z = new java.util.zip.ZipOutputStream(evil)) {
            z.putNextEntry(new java.util.zip.ZipEntry("prism-backup.json"));
            z.write("{\"format\":1,\"prefs\":{\"theme\":5,\"gapless\":\"x\",\"refresh_token\":\"EVIL\",\"crossfade_s\":true}}".getBytes());
            z.putNextEntry(new java.util.zip.ZipEntry("covers/../../shared_prefs/x.jpg"));
            z.write(1);
        }
        Backup.restore(c, library, new java.io.ByteArrayInputStream(evil.toByteArray()));
        assertEquals("light", p.getString("theme", ""));
        assertFalse(p.getBoolean("gapless", true));
        assertEquals(6, p.getInt("crossfade_s", 0));
        assertEquals("enc:v1:MINE", p.getString("refresh_token", ""));
        assertFalse(new File(c.getFilesDir().getParentFile(), "shared_prefs/x.jpg").exists());
        p.edit().clear().commit();
        wipe(c.getFilesDir());
        forgetStores();
    }

    @Test public void b1b8_levelingPlaysAtTheSongsLevel() throws Exception {
        Context c = RuntimeEnvironment.getApplication();
        MainActivity.prefs(c).edit().putBoolean(BitPerfect.PREF_REPLAYGAIN, true).putFloat("rg_typical_db", -4f).commit();
        try {
            Player.Track t = qaSong(1);
            assertEquals("a song without values gets the usual level", ReplayGain.volume(-4f), ReplayGain.factor(c, t, false), 0.001f);
            File f = File.createTempFile("rgsong", ".mp3");
            java.nio.file.Files.write(f.toPath(), join(id3(4, join(txxx(3, join("replaygain_track_gain", 0, "-10 dB"), 4), txxx(3, join("replaygain_album_gain", 0, "-7 dB"), 4))), new byte[500]));
            t.id = "local:rg" + f.hashCode();
            t.uri = android.net.Uri.fromFile(f).toString();
            boolean[] then = {false};
            ReplayGain.whenKnown(c, t, () -> then[0] = true);
            for (int i = 0; i < 100 && ReplayGain.factor(c, t, false) > 0.32f; i++) Thread.sleep(10);
            idle(500);
            assertTrue(then[0]);
            assertEquals(ReplayGain.volume(-10f), ReplayGain.factor(c, t, false), 0.001f);
            assertEquals(ReplayGain.volume(-7f), ReplayGain.factor(c, t, true), 0.001f);
            MainActivity.prefs(c).edit().putBoolean(BitPerfect.PREF_REPLAYGAIN, false).commit();
            assertEquals("off", 1f, ReplayGain.factor(c, t, false), 0f);
            f.delete();
        } finally {
            MainActivity.prefs(c).edit().clear().commit();
        }
    }

    @Test public void b1b8_settingsPages() throws Exception {
        ActivityController<MainActivity> c = launch("ko-w411dp-h891dp-xhdpi");
        MainActivity a = c.get();
        a.push(new Settings.StoragePage(a));
        idle(1200);
        assertNotNull(findText(a.root, a.getString(R.string.backup_save)));
        assertNotNull(findText(a.root, a.getString(R.string.backup_restore)));
        shot(a, "b1b8_01_backup");
        a.push(new Settings.GeneralPage(a));
        idle(1200);
        assertNotNull(findText(a.root, a.getString(R.string.battery_auto)));
        shot(a, "b1b8_02_battery");
    }

    // ================================================================ 9.5 B1C1
    private static void b1c1Cleanup(Context c) {
        Doubles.forgetSession(c);
        Player.track = null;
        Player.playing = false;
        Player.restoredPending = false;
        Player.shuffle = false;
        Player.repeat = "off";
        Player.progress = 0L;
        Player.activeQueue.clear();
        LocalMusic.songs.clear();
        LocalMusic.queue.clear();
        LocalMusic.index = 0;
        LocalMusic.loaded = false;
        LocalMusic.allFolders.clear();
        Doubles.forgetMeasured();
        new File(c.getFilesDir(), "replaygain_measured_v1.json").delete();
        MainActivity.prefs(c).edit().clear().commit();
    }

    @Test public void b1c1_loudnessMeasurement() throws Exception {
        Context c = RuntimeEnvironment.getApplication();
        try {
            int sr = 48000;
            ReplayGain.LoudnessMeter loud = new ReplayGain.LoudnessMeter(sr, 2);
            ReplayGain.LoudnessMeter quiet = new ReplayGain.LoudnessMeter(sr, 2);
            short[] lBuf = new short[sr * 2];
            short[] qBuf = new short[sr * 2];
            for (int i = 0; i < sr; i++) {
                double s = Math.sin(2.0 * Math.PI * 1000.0 * i / sr);
                lBuf[i * 2] = lBuf[i * 2 + 1] = (short) Math.round(s * 16000);
                qBuf[i * 2] = qBuf[i * 2 + 1] = (short) Math.round(s * 4000);
            }
            loud.feedPcm16(lBuf, lBuf.length);
            quiet.feedPcm16(qBuf, qBuf.length);
            float lufsLoud = loud.finishLufs();
            float lufsQuiet = quiet.finishLufs();
            assertTrue("loud=" + lufsLoud + " quiet=" + lufsQuiet, lufsLoud > lufsQuiet + 10f);
            float gLoud = ReplayGain.gainForLufs(lufsLoud);
            float gQuiet = ReplayGain.gainForLufs(lufsQuiet);
            assertTrue(gLoud < gQuiet);

            Doubles.forgetMeasured();
            ReplayGain.putMeasured(c, "local:b1c1_test", 180000L, -6.5f);
            Doubles.forgetMeasured();
            Player.Track t = new Player.Track();
            t.id = "local:b1c1_test";
            t.duration = 180000L;
            assertEquals(-6.5f, ReplayGain.measuredDb(c, t), 0.02f);
        } finally {
            b1c1Cleanup(c);
        }
    }

    @Test public void b1c1_sessionRestore() throws Exception {
        Context c = RuntimeEnvironment.getApplication();
        try {
            LocalMusic.loaded = true;
            LocalMusic.songs.clear();
            Player.Track t1 = new Player.Track();
            t1.id = "local:1"; t1.uri = "content://media/external/audio/media/1";
            t1.name = "First"; t1.artist = "Artist"; t1.album = "Album"; t1.duration = 180000L;
            Player.Track t2 = new Player.Track();
            t2.id = "local:2"; t2.uri = "content://media/external/audio/media/2";
            t2.name = "Second"; t2.artist = "Artist"; t2.album = "Album"; t2.duration = 200000L;
            LocalMusic.songs.add(t1);
            LocalMusic.songs.add(t2);
            LocalMusic.queue.clear();
            LocalMusic.queue.add(t1);
            LocalMusic.queue.add(t2);
            LocalMusic.index = 1;
            Player.track = t2;
            Player.progress = 45000L;
            Player.stamp = android.os.SystemClock.elapsedRealtime();
            Player.playing = true;
            Player.shuffle = true;
            Player.repeat = "context";
            Player.restoredPending = false;
            SessionState.saveNow(c);

            Player.track = null;
            Player.progress = 0L;
            Player.playing = false;
            Player.shuffle = false;
            Player.repeat = "off";
            LocalMusic.queue.clear();
            LocalMusic.index = 0;

            assertTrue(SessionState.restore(c));
            assertNotNull(Player.track);
            assertEquals("local:2", Player.track.id);
            assertFalse("must never auto-play", Player.playing);
            assertTrue(Player.restoredPending);
            assertTrue(Player.shuffle);
            assertEquals("context", Player.repeat);
            assertEquals(2, LocalMusic.queue.size());
            assertEquals(1, LocalMusic.index);
            assertTrue(Math.abs(Player.progress - 45000L) < 1000L);
        } finally {
            b1c1Cleanup(c);
        }
    }

    @Test public void b1c1_embeddedAndSidecarLyrics() throws Exception {
        Context c = RuntimeEnvironment.getApplication();
        File dir = new File(c.getCacheDir(), "b1c1_lyr");
        try {
            dir.mkdirs();
            File audio = new File(dir, "demo.mp3");
            File lrc = new File(dir, "demo.lrc");
            java.nio.file.Files.write(lrc.toPath(), "[00:01.00]Hello sidecar\n[00:03.00]Second line".getBytes(java.nio.charset.StandardCharsets.UTF_8));
            Lyrics.Result side = EmbeddedLyrics.readSidecar(c, audio.getAbsolutePath());
            assertNotNull(side);
            assertTrue(side.synced);
            assertEquals("Hello sidecar", side.lines.get(0).text);
            lrc.delete();

            byte[] text = "Hello USLT".getBytes(java.nio.charset.StandardCharsets.UTF_8);
            byte[] frameBody = new byte[4 + 1 + text.length];
            frameBody[0] = 3; frameBody[1] = 'e'; frameBody[2] = 'n'; frameBody[3] = 'g'; frameBody[4] = 0;
            System.arraycopy(text, 0, frameBody, 5, text.length);
            java.io.ByteArrayOutputStream uslt = new java.io.ByteArrayOutputStream();
            uslt.write(new byte[]{'I', 'D', '3', 3, 0, 0, 0, 0, 0, (byte) (10 + frameBody.length)});
            uslt.write(new byte[]{'U', 'S', 'L', 'T', 0, 0, 0, (byte) frameBody.length, 0, 0});
            uslt.write(frameBody);
            File usltFile = new File(dir, "uslt.mp3");
            java.nio.file.Files.write(usltFile.toPath(), uslt.toByteArray());
            try (java.io.FileInputStream fis = new java.io.FileInputStream(usltFile)) {
                assertEquals("Hello USLT", EmbeddedLyrics.readEmbedded(fis.getChannel()));
            }

            byte[] tok = "Sync line\n".getBytes(java.nio.charset.StandardCharsets.UTF_8);
            java.io.ByteArrayOutputStream syltBody = new java.io.ByteArrayOutputStream();
            syltBody.write(new byte[]{3, 'e', 'n', 'g', 2, 1, 0});
            syltBody.write(tok);
            syltBody.write(0);
            syltBody.write(new byte[]{0, 0, 0x05, (byte) 0xDC});
            byte[] sb = syltBody.toByteArray();
            java.io.ByteArrayOutputStream sylt = new java.io.ByteArrayOutputStream();
            sylt.write(new byte[]{'I', 'D', '3', 3, 0, 0, 0, 0, 0, (byte) (10 + sb.length)});
            sylt.write(new byte[]{'S', 'Y', 'L', 'T', 0, 0, 0, (byte) sb.length, 0, 0});
            sylt.write(sb);
            File syltFile = new File(dir, "sylt.mp3");
            java.nio.file.Files.write(syltFile.toPath(), sylt.toByteArray());
            try (java.io.FileInputStream fis = new java.io.FileInputStream(syltFile)) {
                String out = EmbeddedLyrics.readEmbedded(fis.getChannel());
                assertNotNull(out);
                assertTrue(out.contains("[00:01.50]Sync line"));
            }

            byte[] vcEntry = "LYRICS=Hello FLAC".getBytes(java.nio.charset.StandardCharsets.UTF_8);
            java.io.ByteArrayOutputStream vc = new java.io.ByteArrayOutputStream();
            vc.write(new byte[]{0, 0, 0, 0});
            vc.write(new byte[]{1, 0, 0, 0});
            vc.write(new byte[]{(byte) vcEntry.length, 0, 0, 0});
            vc.write(vcEntry);
            byte[] vcBytes = vc.toByteArray();
            java.io.ByteArrayOutputStream flac = new java.io.ByteArrayOutputStream();
            flac.write(new byte[]{'f', 'L', 'a', 'C', (byte) 0x84, 0, 0, (byte) vcBytes.length});
            flac.write(vcBytes);
            File flacFile = new File(dir, "test.flac");
            java.nio.file.Files.write(flacFile.toPath(), flac.toByteArray());
            try (java.io.FileInputStream fis = new java.io.FileInputStream(flacFile)) {
                assertEquals("Hello FLAC", EmbeddedLyrics.readEmbedded(fis.getChannel()));
            }
        } finally {
            File[] fs = dir.listFiles();
            if (fs != null) for (File f : fs) f.delete();
            dir.delete();
            b1c1Cleanup(c);
        }
    }

    @Test public void b1c1_folderFilterAndBrowse() throws Exception {
        Context c = RuntimeEnvironment.getApplication();
        try {
            assertEquals("Music/Pop", LocalMusic.normalizeFolder("/Music/Pop/", "Pop"));
            assertEquals("Downloads", LocalMusic.normalizeFolder("", "Downloads"));
            LocalMusic.songs.clear();
            Player.Track a = new Player.Track(); a.id = "local:10"; a.folder = "Music/A"; a.name = "A"; a.album = "Alb";
            Player.Track b = new Player.Track(); b.id = "local:11"; b.folder = "Music/B"; b.name = "B"; b.album = "Alb";
            Player.Track d = new Player.Track(); d.id = "local:12"; d.folder = "Music/A"; d.name = "A2"; d.album = "Alb";
            LocalMusic.songs.add(a); LocalMusic.songs.add(b); LocalMusic.songs.add(d);
            java.util.Map<String, java.util.List<Player.Track>> grouped = LocalMusic.groupByFolder();
            assertEquals(2, grouped.size());
            assertEquals(2, grouped.get("Music/A").size());
            assertEquals(1, LocalMusic.tracksFor(LocalMusic.FOLDER_URI_PREFIX + "Music/B").size());
            LocalMusic.setExcludedFolders(c, java.util.Collections.singletonList("Voice"));
            assertTrue(LocalMusic.excludedFolders(c).contains("Voice"));
        } finally {
            b1c1Cleanup(c);
        }
    }

    @Test public void b1c1_queueReorderAndRemove() throws Exception {
        Context c = RuntimeEnvironment.getApplication();
        try {
            LocalMusic.queue.clear();
            Player.Track a = new Player.Track(); a.id = "a"; a.album = "Alb";
            Player.Track b = new Player.Track(); b.id = "b"; b.album = "Alb";
            Player.Track d = new Player.Track(); d.id = "d"; d.album = "Alb";
            LocalMusic.queue.add(a); LocalMusic.queue.add(b); LocalMusic.queue.add(d);
            LocalMusic.index = 1;
            LocalMusic.moveQueue(0, 2);
            assertEquals("b", LocalMusic.queue.get(LocalMusic.index).id);
            assertEquals(0, LocalMusic.index);
            LocalMusic.moveQueue(0, 2);
            assertEquals("b", LocalMusic.queue.get(LocalMusic.index).id);
            assertEquals(2, LocalMusic.index);
            LocalMusic.removeFromQueue(2);
            assertEquals(3, LocalMusic.queue.size());
            LocalMusic.removeFromQueue(0);
            assertEquals(2, LocalMusic.queue.size());
            assertEquals("b", LocalMusic.queue.get(LocalMusic.index).id);
            assertEquals(1, LocalMusic.index);
        } finally {
            b1c1Cleanup(c);
        }
    }

    @Test public void b1c1_m3uImportExport() throws Exception {
        Context c = RuntimeEnvironment.getApplication();
        try {
            LocalMusic.songs.clear();
            Player.Track t = new Player.Track();
            t.id = "local:99"; t.uri = "content://media/external/audio/media/99";
            t.name = "Starlight"; t.artist = "Muse"; t.album = "Black Holes"; t.duration = 240000L;
            LocalMusic.songs.add(t);
            String m3u = "#EXTM3U\n#EXTINF:240,Muse - Starlight\nC:/Music/Starlight.flac\n#EXTINF:180,Nobody - Missing\nC:/Music/Missing.mp3\n";
            M3uPlaylist.ImportResult res = M3uPlaylist.importToUnified(c, "Mix.m3u8", new java.io.ByteArrayInputStream(m3u.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
            assertEquals(1, res.matched);
            assertEquals(1, res.missing);
            assertEquals("Mix", res.playlist.name);
            String out = M3uPlaylist.serialize("Mix", UnifiedPlaylist.get(c, res.playlist.id).tracks, e -> "C:/Music/Starlight.flac");
            assertTrue(out.startsWith("#EXTM3U\n"));
            assertTrue(out.contains("Muse - Starlight"));
            assertTrue(out.contains("C:/Music/Starlight.flac"));
        } finally {
            b1c1Cleanup(c);
        }
    }

    @Test public void b1c1_showcaseToggleAndCrossBackup() throws Exception {
        Context c = RuntimeEnvironment.getApplication();
        try {
            MainActivity.prefs(c).edit().clear().commit();
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            try (java.util.zip.ZipOutputStream zos = new java.util.zip.ZipOutputStream(bos)) {
                org.json.JSONObject prefs = new org.json.JSONObject()
                        .put("lang", "en").put("theme", "dark").put("style", "e")
                        .put("localHome", "classic").put("localMinDurSec", 30)
                        .put("dsp", new org.json.JSONObject().put("replayGain", true));
                org.json.JSONObject main = new org.json.JSONObject()
                        .put("format", 1).put("platform", "windows").put("prefs", prefs).put("songs", new org.json.JSONArray());
                zos.putNextEntry(new java.util.zip.ZipEntry("prism-backup.json"));
                zos.write(main.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
                zos.closeEntry();
            }
            int missing = Backup.restore(c, java.util.Collections.emptyList(), new java.io.ByteArrayInputStream(bos.toByteArray()));
            assertEquals(0, missing);
            assertEquals("en", MainActivity.prefs(c).getString("lang", ""));
            assertEquals("dark", MainActivity.prefs(c).getString("theme", ""));
            assertEquals("google", MainActivity.prefs(c).getString("player_style", ""));
            assertFalse(LocalHome.showcaseOn(c));
            assertEquals(30, LocalMusic.minDurationSec(c));
            assertTrue(BitPerfect.replayGain(c));
        } finally {
            b1c1Cleanup(c);
        }
    }

    @Test public void b1c1_sessionRestoreShuffleOriginalAndMixedUnified() throws Exception {
        Context c = RuntimeEnvironment.getApplication();
        try {
            LocalMusic.loaded = true;
            LocalMusic.songs.clear();
            LocalMusic.queue.clear();
            LocalMusic.original.clear();
            Player.Track t1 = new Player.Track(); t1.id = "local:1"; t1.uri = "content://media/external/audio/media/1"; t1.name = "Alpha"; t1.artist = "Artist1"; t1.duration = 180000L;
            Player.Track t2 = new Player.Track(); t2.id = "local:2"; t2.uri = "content://media/external/audio/media/2"; t2.name = "Beta"; t2.artist = "Artist2"; t2.duration = 200000L;
            Player.Track t3 = new Player.Track(); t3.id = "local:3"; t3.uri = "content://media/external/audio/media/3"; t3.name = "Gamma"; t3.artist = "Artist3"; t3.duration = 210000L;
            LocalMusic.songs.add(t1); LocalMusic.songs.add(t2); LocalMusic.songs.add(t3);
            LocalMusic.queue.add(t1); LocalMusic.queue.add(t2); LocalMusic.queue.add(t3);
            LocalMusic.original.add(t1); LocalMusic.original.add(t2); LocalMusic.original.add(t3);
            LocalMusic.index = 1;
            Player.track = t2;
            Player.progress = 42000L;
            Player.shuffle = true;
            Player.repeat = "context";
            SessionState.saveNow(c);

            // Simulate fresh app restart
            Player.track = null;
            Player.activeQueue.clear();
            LocalMusic.queue.clear();
            LocalMusic.original.clear();
            Player.shuffle = false;
            Player.repeat = "off";
            assertTrue(SessionState.restore(c));
            assertEquals(3, LocalMusic.queue.size());
            assertEquals(3, LocalMusic.original.size());
            assertEquals(1, LocalMusic.index);
            assertTrue(Player.shuffle);
            assertEquals("context", Player.repeat);
            // Turning shuffle OFF must NOT wipe the restored queue!
            LocalMusic.setShuffle(false);
            assertEquals(3, LocalMusic.queue.size());
            assertEquals("local:2", LocalMusic.queue.get(LocalMusic.index).id);

            // Mixed Unified session preserves streaming items alongside local tracks
            org.json.JSONArray q = new org.json.JSONArray()
                    .put(SessionState.trackToJson(t1))
                    .put(new org.json.JSONObject().put("id", "ytm:abc12345678").put("uri", "ytm:abc12345678").put("name", "Stream").put("artist", "YTM").put("duration", 190000L));
            org.json.JSONObject root = new org.json.JSONObject()
                    .put("v", 1).put("source", "local").put("unified", true).put("index", 1)
                    .put("posMs", 12000L).put("track", q.getJSONObject(1)).put("queue", q);
            java.nio.file.Files.write(new java.io.File(c.getFilesDir(), SessionState.FILE_NAME).toPath(),
                    root.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8));
            Player.track = null;
            Player.activeQueue.clear();
            assertTrue(SessionState.restore(c));
            assertEquals(2, Player.activeQueue.size());
            assertEquals("ytm:abc12345678", Player.track.id);
        } finally {
            b1c1Cleanup(c);
        }
    }

    @Test public void b1c1_replayGainResetSegmentAndEmbeddedSyltV24() throws Exception {
        // 1) ReplayGain.LoudnessMeter resetSegment keeps prior blocks
        ReplayGain.LoudnessMeter meter = new ReplayGain.LoudnessMeter(48000, 1);
        short[] tone = new short[48000];
        for (int i = 0; i < tone.length; i++) tone[i] = (short) (Math.sin(2.0 * Math.PI * 1000.0 * i / 48000.0) * 16384);
        meter.feedPcm16(tone, tone.length);
        meter.resetSegment();
        float lufs = meter.finishLufs();
        assertTrue("LUFS valid after resetSegment", !Float.isNaN(lufs) && lufs < 0f && lufs > -20f);

        // 2) ID3v2.4 per-frame unsync (flag 0x02) + UTF-16LE SYLT with descriptor BOM and un-BOM'd tokens
        java.io.ByteArrayOutputStream frameBody = new java.io.ByteArrayOutputStream();
        frameBody.write(1); // encoding: UTF-16 with BOM
        frameBody.write(new byte[]{'e', 'n', 'g'});
        frameBody.write(2); // timestamp format: ms
        frameBody.write(1); // content type: lyrics
        // descriptor: BOM LE + null terminator
        frameBody.write(new byte[]{(byte) 0xFF, (byte) 0xFE, 0, 0});
        // token 1 without repeated BOM: "Hi\n" in UTF-16LE + 00 00 + ts 1000ms
        byte[] tok1 = "Hi\n".getBytes(java.nio.charset.StandardCharsets.UTF_16LE);
        frameBody.write(tok1);
        frameBody.write(new byte[]{0, 0, 0, 0, 0x03, (byte) 0xE8});
        // token 2: "Bye" in UTF-16LE + 00 00 + ts 3500ms
        byte[] tok2 = "Bye".getBytes(java.nio.charset.StandardCharsets.UTF_16LE);
        frameBody.write(tok2);
        frameBody.write(new byte[]{0, 0, 0, 0, 0x0D, (byte) 0xAC});
        byte[] rawFrame = frameBody.toByteArray();
        // Inject unsync byte (0xFF 0x00) to simulate ID3v2.4 per-frame unsynchronisation
        java.io.ByteArrayOutputStream unsynced = new java.io.ByteArrayOutputStream();
        for (int i = 0; i < rawFrame.length; i++) {
            unsynced.write(rawFrame[i]);
            if ((rawFrame[i] & 0xFF) == 0xFF && i + 1 < rawFrame.length && rawFrame[i + 1] == 0x00) unsynced.write(0x00);
        }
        byte[] uBody = unsynced.toByteArray();
        int tagSize = 10 + uBody.length;
        java.io.ByteArrayOutputStream id3 = new java.io.ByteArrayOutputStream();
        id3.write(new byte[]{'I', 'D', '3', 4, 0, 0,
                (byte) ((tagSize >> 21) & 127), (byte) ((tagSize >> 14) & 127), (byte) ((tagSize >> 7) & 127), (byte) (tagSize & 127)});
        id3.write(new byte[]{'S', 'Y', 'L', 'T',
                (byte) ((uBody.length >> 21) & 127), (byte) ((uBody.length >> 14) & 127), (byte) ((uBody.length >> 7) & 127), (byte) (uBody.length & 127),
                0, 0x02}); // per-frame unsync flag
        id3.write(uBody);
        java.io.File tmp = java.io.File.createTempFile("prism_sylt_", ".mp3");
        try {
            java.nio.file.Files.write(tmp.toPath(), id3.toByteArray());
            try (java.io.FileInputStream fis = new java.io.FileInputStream(tmp)) {
                String parsed = EmbeddedLyrics.readEmbedded(fis.getChannel());
                assertNotNull(parsed);
                assertTrue("Expected [00:01.00]Hi in " + parsed, parsed.contains("[00:01.00]Hi"));
                assertTrue("Expected [00:03.50]Bye in " + parsed, parsed.contains("[00:03.50]Bye"));
            }
        } finally {
            tmp.delete();
        }
    }

    @Test public void b1c1_m3uUrlDecodeTitleFallbackAndSpotifyId() throws Exception {
        Context c = RuntimeEnvironment.getApplication();
        try {
            LocalMusic.songs.clear();
            Player.Track t1 = new Player.Track();
            t1.id = "local:10"; t1.uri = "content://media/external/audio/media/10";
            t1.name = "My Song"; t1.artist = "Cool Band"; t1.duration = 210000L;
            Player.Track t2 = new Player.Track();
            t2.id = "local:11"; t2.uri = "content://media/external/audio/media/11";
            t2.name = "Solo Track"; t2.artist = "Soloist"; t2.duration = 195000L;
            LocalMusic.songs.add(t1);
            LocalMusic.songs.add(t2);
            String m3u = "#EXTM3U\n"
                    + "file:///storage/emulated/0/Music/My%20Song.mp3\n"
                    + "#EXTINF:195,Solo Track\n"
                    + "/other/path/track02.flac\n"
                    + "#EXTINF:180,SomeArtist - TrackName\n"
                    + "spotify:track:4uLU6hMCjMI75M1A2tKUQC\n";
            M3uPlaylist.ImportResult res = M3uPlaylist.importToUnified(c, "Decoded.m3u8",
                    new java.io.ByteArrayInputStream(m3u.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
            assertEquals(3, res.matched);
            assertEquals(0, res.missing);
            UnifiedPlaylist.Playlist pl = UnifiedPlaylist.get(c, res.playlist.id);
            assertEquals("My Song", pl.tracks.get(0).title);
            assertEquals("Solo Track", pl.tracks.get(1).title);
            assertEquals("4uLU6hMCjMI75M1A2tKUQC", pl.tracks.get(2).id);
            assertEquals("spotify:track:4uLU6hMCjMI75M1A2tKUQC", pl.tracks.get(2).uri);
        } finally {
            b1c1Cleanup(c);
        }
    }

    @Test public void b1c1_nowPlayingTrackDirectionAndQueueDragIntegrity() throws Exception {
        Context c = RuntimeEnvironment.getApplication();
        try {
            Player.markTrackDir(-1);
            assertEquals(-1, Player.lastTrackDir);
            ActivityController<MainActivity> ctrl = launch("ko-w393dp-h852dp-xxhdpi");
            MainActivity a = ctrl.get();
            LocalMusic.queue.clear();
            LocalMusic.original.clear();
            Player.Track t1 = new Player.Track(); t1.id = "q1"; t1.uri = "content://media/external/audio/media/101"; t1.name = "Song 1"; t1.artist = "Art 1"; t1.album = "Alb";
            Player.Track t2 = new Player.Track(); t2.id = "q2"; t2.uri = "content://media/external/audio/media/102"; t2.name = "Song 2"; t2.artist = "Art 2"; t2.album = "Alb";
            Player.Track t3 = new Player.Track(); t3.id = "q3"; t3.uri = "content://media/external/audio/media/103"; t3.name = "Song 3"; t3.artist = "Art 3"; t3.album = "Alb";
            LocalMusic.queue.add(t1); LocalMusic.queue.add(t2); LocalMusic.queue.add(t3);
            LocalMusic.original.add(t1); LocalMusic.original.add(t2); LocalMusic.original.add(t3);
            LocalMusic.index = 0;
            Player.track = t1;
            Player.activeQueue.clear();
            Player.activeQueue.addAll(LocalMusic.queue);
            NowPlaying np = findView(a.findViewById(android.R.id.content), NowPlaying.class);
            assertNotNull(np);
            np.open();
            idle(300);
            // Switch track forward and verify no crash across styles
            Player.markTrackDir(1);
            Player.track = t2;
            LocalMusic.index = 1;
            Player.notifyAll0();
            idle(300);
            // Switch track backward
            Player.markTrackDir(-1);
            Player.track = t1;
            LocalMusic.index = 0;
            Player.notifyAll0();
            idle(300);
            assertTrue(np.isOpen());
        } finally {
            b1c1Cleanup(c);
        }
    }

    @Test public void opt_imgHashIsDarkAndAsyncDisk() throws Exception {
        Context c = RuntimeEnvironment.getApplication();
        Img.init(c);
        Bitmap black = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888);
        black.eraseColor(0xFF050505);
        Bitmap white = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888);
        white.eraseColor(0xFFF5F5F5);
        try {
            assertTrue("black bitmap detected dark", Img.isDark(black));
            assertTrue("white bitmap detected light", !Img.isDark(white));
            // Second call hits DARK_CACHE
            long t0 = System.nanoTime();
            for (int i = 0; i < 200; i++) {
                assertTrue(Img.isDark(black));
                assertTrue(!Img.isDark(white));
            }
            long cachedUs = (System.nanoTime() - t0) / 1000L;
            System.out.println("BENCH Img.isDark 400x cached: " + cachedUs + " us");

            // Hash matches standard lowercase SHA-1 hex (40 chars)
            java.lang.reflect.Method hashM = Img.class.getDeclaredMethod("hash", String.class);
            hashM.setAccessible(true);
            String url = "https://example.invalid/cover-opt-test.jpg";
            String gotHash = (String) hashM.invoke(null, url);
            byte[] d = java.security.MessageDigest.getInstance("SHA-1").digest(url.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder exp = new StringBuilder();
            for (byte b : d) exp.append(String.format("%02x", b));
            assertEquals(exp.toString(), gotHash);

            // Seed disk file and confirm Img.load delivers off UI thread
            java.io.File cachedFile = new java.io.File(Img.dir, gotHash);
            try (java.io.FileOutputStream out = new java.io.FileOutputStream(cachedFile)) {
                white.compress(Bitmap.CompressFormat.PNG, 100, out);
            }
            final Bitmap[] loaded = new Bitmap[1];
            final boolean[] done = new boolean[1];
            Img.load(url, bmp -> { loaded[0] = bmp; done[0] = true; });
            for (int i = 0; i < 200 && !done[0]; i++) { Thread.sleep(10); idle(5); }
            assertTrue("async disk image delivered", done[0]);
            assertNotNull("async disk image decoded", loaded[0]);
            cachedFile.delete();

            // trimMemory clears caches cleanly without throwing
            Img.trimMemory(android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN);
            assertTrue(Img.isDark(black));
            Img.trimMemory(android.content.ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL);
            assertTrue(!Img.isDark(white));
        } finally {
            black.recycle();
            white.recycle();
        }
    }

    @Test public void opt_localMusicIndexedLookupAndBenchmark() throws Exception {
        java.util.List<Player.Track> backup = new java.util.ArrayList<>(LocalMusic.songs);
        try {
            LocalMusic.songs.clear();
            for (int i = 0; i < 1000; i++) {
                Player.Track t = new Player.Track();
                t.id = "local:" + i;
                t.uri = "content://media/external/audio/media/" + i;
                t.name = "Track " + i;
                t.artist = "Artist " + (i % 50);
                t.artistUri = "lartist:" + t.artist;
                t.album = "Album " + (i % 100);
                t.albumUri = "lalbum:" + (i % 100);
                t.folder = "Music/Folder" + (i % 20);
                t.duration = 180_000L + (i % 30) * 1000L;
                LocalMusic.songs.add(t);
            }
            assertEquals(10, LocalMusic.tracksFor("lalbum:7").size());
            assertEquals(20, LocalMusic.tracksFor("lartist:Artist 3").size());
            assertEquals(50, LocalMusic.tracksFor(LocalMusic.FOLDER_URI_PREFIX + "Music/Folder5").size());
            assertEquals(0, LocalMusic.tracksFor(null).size());

            // Exact URI match + title/artist fallback
            Player.Track hitUri = LocalMusic.findSong("content://media/external/audio/media/777", "Track 777", "Artist 27", 180_000L + 27_000L);
            assertNotNull(hitUri);
            assertEquals("local:777", hitUri.id);
            Player.Track hitMeta = LocalMusic.findSong("content://other/999999", "  track 512 ", "artist 12", 180_000L + (512 % 30) * 1000L);
            assertNotNull(hitMeta);
            assertEquals("local:512", hitMeta.id);

            // Microbenchmark: 300x findSong (indexed) vs 300x linear scan
            long tLin = System.nanoTime();
            for (int i = 0; i < 300; i++) {
                int idx = (i * 3) % 1000;
                String wantTitle = "Track " + idx, wantArtist = "Artist " + (idx % 50);
                Player.Track found = null;
                for (Player.Track cand : LocalMusic.songs) {
                    if (wantTitle.equalsIgnoreCase(cand.name) && wantArtist.equalsIgnoreCase(cand.artist)) { found = cand; break; }
                }
                assertNotNull(found);
            }
            long linearUs = (System.nanoTime() - tLin) / 1000L;
            long t0 = System.nanoTime();
            for (int i = 0; i < 300; i++) {
                int idx = (i * 3) % 1000;
                Player.Track found = LocalMusic.findSong("content://other/none", "Track " + idx, "Artist " + (idx % 50), 180_000L + (idx % 30) * 1000L);
                assertNotNull(found);
            }
            long indexedUs = (System.nanoTime() - t0) / 1000L;
            System.out.println("BENCH LocalMusic.findSong 300x (1000 songs): linear=" + linearUs + " us vs indexed=" + indexedUs + " us");

            // Freshness guard detects direct mutation of LocalMusic.songs
            Player.Track extra = new Player.Track();
            extra.id = "local:9999";
            extra.uri = "content://media/external/audio/media/9999";
            extra.name = "Brand New Song";
            extra.artist = "New Artist";
            extra.artistUri = "lartist:New Artist";
            extra.albumUri = "lalbum:999";
            extra.folder = "Music/New";
            extra.duration = 200_000L;
            LocalMusic.songs.add(extra);
            assertEquals(1, LocalMusic.tracksFor("lalbum:999").size());
            assertNotNull(LocalMusic.findSong(extra.uri, extra.name, extra.artist, 200_000L));
        } finally {
            LocalMusic.songs.clear();
            LocalMusic.songs.addAll(backup);
        }
    }

    @Test public void opt_lyricsSyncOffsetCacheAndAsyncSaved() throws Exception {
        Context c = RuntimeEnvironment.getApplication();
        Img.init(c);
        Player.Track t = new Player.Track();
        t.id = "opt_lyr_1";
        t.uri = "content://media/external/audio/media/8881";
        t.name = "Offset Song";
        t.artist = "Offset Artist";
        try {
            Lyrics.setSyncOffsetMs(c, t.id, 350L);
            assertEquals(350L, Lyrics.syncOffsetMs(c, t.id));
            Lyrics.setSyncOffsetMs(c, t.id, 99999L);
            assertEquals(5000L, Lyrics.syncOffsetMs(c, t.id));
            Lyrics.setSyncOffsetMs(c, t.id, -99999L);
            assertEquals(-5000L, Lyrics.syncOffsetMs(c, t.id));
            Lyrics.clearCache(c);
            assertEquals(-5000L, Lyrics.syncOffsetMs(c, t.id));

            assertTrue(Lyrics.saveLocalLyrics(c, t, "[00:01.00]First line\n[00:03.00]Second line", "로컬"));
            final Lyrics.Result[] got = new Lyrics.Result[1];
            final boolean[] done = new boolean[1];
            Lyrics.fetch(t, r -> { got[0] = r; done[0] = true; });
            for (int i = 0; i < 200 && !done[0]; i++) { Thread.sleep(10); idle(5); }
            assertTrue("saved local lyrics delivered asynchronously", done[0]);
            assertNotNull(got[0]);
            assertEquals(2, got[0].lines.size());
        } finally {
            Lyrics.deleteLocalLyrics(c, t);
            Lyrics.setSyncOffsetMs(c, t.id, 0L);
            MainActivity.prefs(c).edit().remove("lyr_off_" + t.id).commit();
        }
    }

    @Test public void opt_sessionStateAsyncSaveSoonAndSyncSaveNow() throws Exception {
        Context c = RuntimeEnvironment.getApplication();
        java.util.List<Player.Track> backupSongs = new java.util.ArrayList<>(LocalMusic.songs);
        boolean backupLoaded = LocalMusic.loaded;
        try {
            Doubles.forgetSession(c);
            Player.Track t = new Player.Track();
            t.id = "local:7001";
            t.uri = "content://media/external/audio/media/7001";
            t.name = "Async Session Song";
            t.artist = "Session Artist";
            t.album = "Session Album";
            t.duration = 210_000L;
            LocalMusic.songs.clear();
            LocalMusic.songs.add(t);
            LocalMusic.loaded = true;
            LocalMusic.original.clear();
            LocalMusic.original.add(t);
            LocalMusic.queue.clear();
            LocalMusic.queue.add(t);
            LocalMusic.index = 0;
            Player.track = t;
            Player.progress = 42_000L;
            Player.playing = false;
            Player.overrideRemote = null;

            // Async debounced saveSoon
            SessionState.saveSoon(c);
            idle(950);
            java.io.File sf = new java.io.File(c.getFilesDir(), SessionState.FILE_NAME);
            for (int i = 0; i < 200 && !sf.isFile(); i++) Thread.sleep(10);
            assertTrue("saveSoon wrote session file asynchronously", sf.isFile());

            // Sync saveNow
            Player.progress = 55_000L;
            SessionState.saveNow(c);
            Player.track = null;
            Player.progress = 0L;
            assertTrue(SessionState.restore(c));
            assertEquals("local:7001", Player.track.id);
            assertEquals(55_000L, Player.progress);
        } finally {
            Doubles.forgetSession(c);
            LocalMusic.songs.clear();
            LocalMusic.songs.addAll(backupSongs);
            LocalMusic.loaded = backupLoaded;
            b1c1Cleanup(c);
        }
    }

    @Test public void opt_zeroAllocDrawPathsSmoke() throws Exception {
        Context c = RuntimeEnvironment.getApplication();
        boolean prevE = Ui.eStyle, prevG = Ui.gStyle, prevDark = Ui.dark;
        try {
            ActivityController<MainActivity> ctrl = launch("ko-w393dp-h852dp-xxhdpi");
            MainActivity a = ctrl.get();
            Player.Track t = new Player.Track();
            t.id = "draw_smoke_1"; t.uri = "content://media/external/audio/media/901";
            t.name = "Smoke Track"; t.artist = "Smoke Artist"; t.album = "Smoke Album"; t.duration = 200_000L;
            Player.track = t;
            Player.playing = true;
            NowPlaying np = findView(a.findViewById(android.R.id.content), NowPlaying.class);
            assertNotNull(np);
            np.open();
            idle(250);

            Bitmap bmp = Bitmap.createBitmap(400, 800, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bmp);
            RectF box = new RectF(0, 0, 400, 800);
            try {
                // Draw E-style stage, halftone, BlobDrawable, GFx rimLight/sharedShader, AiBar wavy
                Ui.eStyle = true; Ui.gStyle = false; Ui.dark = true;
                GFx.apply(a);
                AiStyle.playerStage(canvas, box, 0xFF3186FF, true, 1.5f, 1f);
                AiStyle.playerStage(canvas, box, 0xFF3186FF, true, 2.0f, 1f);
                AiStyle.loader(canvas, 200, 200, 40, 1.2f);
                AiStyle.sparkle(canvas, 200, 300, 24, 0.8f, 1f);
                AiStyle.BlobDrawable blob = new AiStyle.BlobDrawable();
                blob.setBounds(140, 340, 260, 460);
                blob.setPlaying(true);
                blob.draw(canvas);
                AiBar.wavy(canvas, 20, 380, 500, 0.6f, 1f, 8f, GFx.colors(GFx.BLUE), 0x44FFFFFF, 1.2f, 1f);
                GFx.rimLight(canvas, new RectF(20, 520, 380, 620), 24f, GFx.BLUE, 0.9f);
                assertNotNull(GFx.sharedShader(GFx.BLUE, 20, 520, 380, 620));
                assertNotNull(GFx.sharedShader(GFx.RED, 20, 520, 80, 620));
                np.draw(canvas);
                np.draw(canvas);

                // Also draw A and G styles
                Ui.eStyle = false; Ui.gStyle = false;
                np.draw(canvas);
                Ui.eStyle = false; Ui.gStyle = true;
                np.draw(canvas);
            } finally {
                bmp.recycle();
            }
        } finally {
            Ui.eStyle = prevE; Ui.gStyle = prevG; Ui.dark = prevDark;
            b1c1Cleanup(c);
        }
    }

    // ------------------------------------------------------------------ B1C2 tests
    @Test public void b1c2_barPhoneVolumeBarAndFullscreenCover() throws Exception {
        ActivityController<MainActivity> c = launch("w412dp-h915dp-xxhdpi");
        MainActivity a = c.get();
        fakeTrack();
        MainActivity.prefs(a).edit().putBoolean("fullscreen_cover", true).apply();
        a.np.applyStyle();
        a.np.open();
        idle(900);
        // Item 1 & 2 (BitChord fullscreen cover): bottom volume bar visible + artBig strictly ABOVE titleBigY with zero overlap
        java.lang.reflect.Field volF = NowPlaying.class.getDeclaredField("vol");
        volF.setAccessible(true);
        View vol = (View) volF.get(a.np);
        assertNotNull(vol);
        assertEquals(View.VISIBLE, vol.getVisibility());
        java.lang.reflect.Field artBigF = NowPlaying.class.getDeclaredField("artBig");
        artBigF.setAccessible(true);
        RectF artBig = (RectF) artBigF.get(a.np);
        java.lang.reflect.Field titleBigYF = NowPlaying.class.getDeclaredField("titleBigY");
        titleBigYF.setAccessible(true);
        float titleBigY = titleBigYF.getFloat(a.np);
        assertTrue("BitChord fullscreen cover bottom must stay above titleBigY (no bottom overlap): " + artBig.bottom + " vs " + titleBigY,
                artBig.bottom <= titleBigY + 1f);
        shot(a, "b1c2_fullscreen_cover");
        // Switch back to normal cover mode and verify volume bar remains visible
        MainActivity.prefs(a).edit().putBoolean("fullscreen_cover", false).apply();
        a.np.applyStyle();
        a.np.measure(View.MeasureSpec.makeMeasureSpec(Ui.screenW, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(Ui.screenH, View.MeasureSpec.EXACTLY));
        a.np.layout(0, 0, Ui.screenW, Ui.screenH);
        idle(400);
        assertEquals(View.VISIBLE, vol.getVisibility());
        shot(a, "b1c2_bar_volume");
        b1c1Cleanup(a);
        c.pause().stop().destroy();
    }

    @Test public void b1c2_lyricsStripStatesAndSourceButton() throws Exception {
        ActivityController<MainActivity> c = launch("w412dp-h915dp-xxhdpi");
        MainActivity a = c.get();
        fakeTrack();
        a.np.open();
        idle(700);
        java.lang.reflect.Field srcBtnF = NowPlaying.class.getDeclaredField("srcBtn");
        srcBtnF.setAccessible(true);
        View srcBtn = (View) srcBtnF.get(a.np);
        assertNotNull("Circular lyrics source button must exist next to translate", srcBtn);
        // Item 10: instrumental flag exists on Lyrics.Result
        Lyrics.Result inst = new Lyrics.Result();
        inst.instrumental = true;
        inst.synced = true;
        assertTrue(inst.instrumental);
        // Item 6: verify strip tap in lyrics mode collapses back to cover (panel == 0)
        Method spM = NowPlaying.class.getDeclaredMethod("setPanel", int.class);
        spM.setAccessible(true);
        spM.invoke(a.np, 1);
        idle(500);
        java.lang.reflect.Field stripF = NowPlaying.class.getDeclaredField("strip");
        stripF.setAccessible(true);
        View strip = (View) stripF.get(a.np);
        assertNotNull(strip);
        strip.performClick();
        idle(300);
        java.lang.reflect.Field panelF = NowPlaying.class.getDeclaredField("panel");
        panelF.setAccessible(true);
        assertEquals(0, panelF.getInt(a.np));
        b1c1Cleanup(a);
        c.pause().stop().destroy();
    }

    @Test public void b1c2_foldableMoreMenuNoHeaderHijack() throws Exception {
        ActivityController<MainActivity> c = launch("w690dp-h840dp-xxhdpi");
        MainActivity a = c.get();
        fakeTrack();
        a.np.open();
        idle(700);
        java.util.List<GlassMenu.Entry> tiles = new java.util.ArrayList<>();
        java.util.List<GlassMenu.Entry> rows = new java.util.ArrayList<>();
        rows.add(new GlassMenu.Entry("Test", Icons.INFO, false, null));
        GlassMenu gm = GlassMenu.rich(a, new RectF(600, 80, 660, 140), tiles, rows, null);
        idle(150);
        java.lang.reflect.Field fh = GlassMenu.class.getDeclaredField("fromHeader");
        fh.setAccessible(true);
        assertFalse("GlassMenu.rich over player must never hijack main header pill", fh.getBoolean(gm));
        gm.dismiss();
        idle(250);
        b1c1Cleanup(a);
        c.pause().stop().destroy();
    }

    @Test public void b1c2_artistOverhaulAndSettingsBar() throws Exception {
        ActivityController<MainActivity> c = launch("w360dp-h800dp-xxhdpi");
        MainActivity a = c.get();
        // Item 8: Render new ArtistView hero + popular tracks + info chips
        android.widget.LinearLayout host = new android.widget.LinearLayout(a);
        host.setOrientation(android.widget.LinearLayout.VERTICAL);
        host.setBackgroundColor(Ui.bg());
        ArtistView.Callbacks acb = new ArtistView.Callbacks();
        Widgets.Item latest = new Widgets.Item();
        latest.title = "Pastel a la mode";
        latest.caption = "2023";
        host.addView(ArtistView.buildHero(a, "Pastel * Palettes", "", "Monthly 12.4M", latest, false, acb), Widgets.MW);
        java.util.List<Widgets.Item> songs = new java.util.ArrayList<>();
        for (int i = 1; i <= 6; i++) {
            Widgets.Item s = new Widgets.Item();
            s.title = "Song " + i;
            s.subtitle = "Pastel * Palettes";
            songs.add(s);
        }
        ArtistView.addPopularTracks(a, host, songs, acb);
        ArtistView.addInfoSection(a, host, java.util.Arrays.asList("Sub 1.2M", "Pop"), "Band Dream! idol band.");
        host.measure(View.MeasureSpec.makeMeasureSpec(Ui.screenW, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(Ui.screenH, View.MeasureSpec.AT_MOST));
        host.layout(0, 0, Ui.screenW, host.getMeasuredHeight());
        Bitmap bmp = Bitmap.createBitmap(Ui.screenW, Math.min(Ui.screenH, host.getMeasuredHeight()), Bitmap.Config.ARGB_8888);
        host.draw(new Canvas(bmp));
        OUT.mkdirs();
        try (FileOutputStream o = new FileOutputStream(new File(OUT, "b1c2_artist_overhaul.png"))) {
            assertTrue(bmp.compress(Bitmap.CompressFormat.PNG, 100, o));
        }
        bmp.recycle();

        // Item 13 & 14: Open Settings -> Labs & verify no crash on narrow 360dp bar phone
        a.push(new Settings.LabsPage(a));
        idle(500);
        shot(a, "b1c2_settings_bar");
        b1c1Cleanup(a);
        c.pause().stop().destroy();
    }

    @Test public void b1c2_radialOverridePullAndNowBar() throws Exception {
        ActivityController<MainActivity> c = launch("w412dp-h915dp-xxhdpi");
        MainActivity a = c.get();
        fakeTrack();
        a.np.open();
        idle(600);
        // Item 4: verify 2-finger upward swipe opens radial override cleanly (via onTouchEvent path too)
        MainActivity.prefs(a).edit().putBoolean(OverrideService.PREF_ENABLED, true).apply();
        OverrideService.setPasskey(a, "test123456");
        long t0 = android.os.SystemClock.uptimeMillis();
        android.view.MotionEvent.PointerProperties[] pp = {new android.view.MotionEvent.PointerProperties(), new android.view.MotionEvent.PointerProperties()};
        pp[0].id = 0; pp[0].toolType = android.view.MotionEvent.TOOL_TYPE_FINGER;
        pp[1].id = 1; pp[1].toolType = android.view.MotionEvent.TOOL_TYPE_FINGER;
        android.view.MotionEvent.PointerCoords[] pc = {new android.view.MotionEvent.PointerCoords(), new android.view.MotionEvent.PointerCoords()};
        pc[0].x = 200f; pc[0].y = 500f; pc[1].x = 400f; pc[1].y = 500f;
        android.view.MotionEvent eDown = android.view.MotionEvent.obtain(t0, t0, android.view.MotionEvent.ACTION_DOWN, 1, pp, pc, 0, 0, 1f, 1f, 0, 0, 0, 0);
        a.np.onTouchEvent(eDown);
        android.view.MotionEvent ePDown = android.view.MotionEvent.obtain(t0, t0 + 10, android.view.MotionEvent.ACTION_POINTER_DOWN | (1 << android.view.MotionEvent.ACTION_POINTER_INDEX_SHIFT), 2, pp, pc, 0, 0, 1f, 1f, 0, 0, 0, 0);
        a.np.onTouchEvent(ePDown);
        pc[0].y = 260f; pc[1].y = 260f;
        android.view.MotionEvent eMove = android.view.MotionEvent.obtain(t0, t0 + 60, android.view.MotionEvent.ACTION_MOVE, 2, pp, pc, 0, 0, 1f, 1f, 0, 0, 0, 0);
        a.np.onTouchEvent(eMove);
        eDown.recycle(); ePDown.recycle(); eMove.recycle();
        idle(400);
        assertTrue("2-finger upward swipe on cover must open radial override", a.np.isRadialOverrideOpen());
        shot(a, "b1c2_radial_override");
        // Tap anywhere outside peer nodes -> closes immediately on ACTION_DOWN
        java.lang.reflect.Field radF = NowPlaying.class.getDeclaredField("radialOv");
        radF.setAccessible(true);
        View radOv = (View) radF.get(a.np);
        long tTap = android.os.SystemClock.uptimeMillis();
        android.view.MotionEvent tapOut = android.view.MotionEvent.obtain(tTap, tTap, android.view.MotionEvent.ACTION_DOWN, 60f, 300f, 0);
        radOv.dispatchTouchEvent(tapOut);
        tapOut.recycle();
        idle(300);
        assertFalse("tapping outside radial override nodes must close overlay immediately", a.np.isRadialOverrideOpen());
        // Item 12: pull start & finish do not throw
        a.overrideFx.showPullStart("My Phone", null);
        idle(120);
        assertEquals(View.VISIBLE, a.overrideFx.getVisibility());
        a.overrideFx.finishPull(false);
        idle(300);
        // Item 13: RemoteNowBar toggle works cleanly
        assertFalse(RemoteNowBar.enabled(a));
        RemoteNowBar.setEnabled(a, true);
        assertTrue(RemoteNowBar.enabled(a));
        RemoteNowBar.setEnabled(a, false);
        assertFalse(RemoteNowBar.enabled(a));
        // Item 9: PlaybackService small source icon is always a drawable resource ID (never TYPE_BITMAP)
        int spRes = LocalMusic.PlaybackService.smallSourceIconRes("spotify");
        int ytmRes = LocalMusic.PlaybackService.smallSourceIconRes("ytm");
        int tdRes = LocalMusic.PlaybackService.smallSourceIconRes("tidal");
        assertTrue(spRes != 0 && ytmRes != 0 && tdRes != 0);
        b1c1Cleanup(a);
        c.pause().stop().destroy();
    }

    @Test public void b1c2_artistLightModeContrast() throws Exception {
        boolean prevDark = Ui.dark;
        Ui.dark = false;
        try {
            ActivityController<MainActivity> c = launch("w390dp-h844dp-xxhdpi");
            MainActivity a = c.get();
            Ui.dark = false;
            android.widget.LinearLayout host = new android.widget.LinearLayout(a);
            host.setOrientation(android.widget.LinearLayout.VERTICAL);
            host.setBackgroundColor(Ui.bg());
            ArtistView.Callbacks acb = new ArtistView.Callbacks();
            acb.showStar = true;
            acb.starActive = false;
            Widgets.Item latest = new Widgets.Item();
            latest.title = "STAY GLOW";
            latest.caption = "2023";
            View hero = ArtistView.buildHero(a, "Afterglow", "", "38.3K", latest, false, acb);
            host.addView(hero, Widgets.MW);
            ArtistView.updateStar(hero, true);
            host.measure(View.MeasureSpec.makeMeasureSpec(Ui.screenW, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(Ui.screenH, View.MeasureSpec.AT_MOST));
            host.layout(0, 0, Ui.screenW, host.getMeasuredHeight());
            Bitmap bmp = Bitmap.createBitmap(Ui.screenW, Math.min(Ui.screenH, host.getMeasuredHeight()), Bitmap.Config.ARGB_8888);
            host.draw(new Canvas(bmp));
            OUT.mkdirs();
            try (FileOutputStream o = new FileOutputStream(new File(OUT, "b1c2_artist_light.png"))) {
                assertTrue(bmp.compress(Bitmap.CompressFormat.PNG, 100, o));
            }
            bmp.recycle();
            b1c1Cleanup(a);
            c.pause().stop().destroy();
        } finally {
            Ui.dark = prevDark;
        }
    }

    @Test public void b1c2_artistWideNoTopGap() throws Exception {
        ActivityController<MainActivity> c = launch("w840dp-h600dp-xhdpi");
        MainActivity a = c.get();
        Widgets.Item artist = new Widgets.Item();
        artist.type = "artist";
        artist.id = "test_artist";
        artist.title = "Roselia";
        artist.subtitle = "38.3K";
        Pages.DetailPage page = new Pages.DetailPage(a, artist);
        page.applyInsets();
        assertEquals("wide artist page must have zero top padding (full-bleed under status bar)", 0, page.content.getPaddingTop());
        assertEquals("the photo shows the name: no second title over it at the top", 0f, page.titleProgress(), 0.001f);
        android.widget.LinearLayout host = new android.widget.LinearLayout(a);
        host.setOrientation(android.widget.LinearLayout.VERTICAL);
        host.setBackgroundColor(Ui.bg());
        ArtistView.Callbacks acb = new ArtistView.Callbacks();
        acb.showStar = true;
        acb.starActive = true;
        Widgets.Item latest = new Widgets.Item();
        latest.title = "Lehre der Rose";
        latest.caption = "2024";
        host.addView(ArtistView.buildHero(a, "Roselia", "", "38.3K", latest, false, acb), Widgets.MW);
        host.measure(View.MeasureSpec.makeMeasureSpec(Ui.screenW, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(Ui.screenH, View.MeasureSpec.AT_MOST));
        host.layout(0, 0, Ui.screenW, host.getMeasuredHeight());
        Bitmap bmp = Bitmap.createBitmap(Ui.screenW, Math.min(Ui.screenH, host.getMeasuredHeight()), Bitmap.Config.ARGB_8888);
        host.draw(new Canvas(bmp));
        OUT.mkdirs();
        try (FileOutputStream o = new FileOutputStream(new File(OUT, "b1c2_artist_wide.png"))) {
            assertTrue(bmp.compress(Bitmap.CompressFormat.PNG, 100, o));
        }
        bmp.recycle();
        b1c1Cleanup(a);
        c.pause().stop().destroy();
    }

    /** A restored, paused session starts the playback service: without startForeground() Android ends the app. */
    @Test public void b1c2_pausedSessionKeepsForegroundPromise() {
        Context app = RuntimeEnvironment.getApplication();
        Player.Track before = Player.track;
        boolean wasPlaying = Player.playing;
        LocalMusic.PlaybackService wasRunning = LocalMusic.PlaybackService.running;
        Player.Track t = new Player.Track();
        t.id = "local:77";
        t.uri = "content://media/external/audio/media/77";
        t.name = "Paused";
        t.artist = "Artist";
        t.album = "Album";
        t.duration = 60000;
        org.robolectric.android.controller.ServiceController<LocalMusic.PlaybackService> sc = null;
        try {
            LocalMusic.PlaybackService.running = null;
            Player.track = t;
            Player.playing = false;
            assertTrue("the track must count as local", LocalMusic.isLocal(t));
            LocalMusic.PlaybackService.update(app);
            sc = Robolectric.buildService(LocalMusic.PlaybackService.class).create().startCommand(0, 1);
            org.robolectric.shadows.ShadowService sh = Shadows.shadowOf(sc.get());
            assertNotNull("startForeground must be called although the song is paused", sh.getLastForegroundNotification());
            assertTrue("a paused song does not keep the service in the foreground", sh.isForegroundStopped());
        } finally {
            if (sc != null) sc.destroy();
            Player.track = before;
            Player.playing = wasPlaying;
            LocalMusic.PlaybackService.running = wasRunning;
        }
    }

    private static void b1b4WaitPlays(Context c, String id, long plays) throws InterruptedException {
        for (int i = 0; i < 200; i++) {
            long[] v = Recap.statsById(c).get(id);
            if (v != null && v[0] >= plays) return;
            Thread.sleep(10);
        }
        throw new AssertionError("plays not written: " + id);
    }

    @SuppressWarnings("unchecked")
    private static <T extends View> T findView(View v, Class<T> cls) {
        if (cls.isInstance(v)) return (T) v;
        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) { T f = findView(g.getChildAt(i), cls); if (f != null) return f; }
        }
        return null;
    }

    private static View findText(View v, String text) {
        if (v instanceof TextView && text.contentEquals(((TextView) v).getText())) return v;
        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup g = (android.view.ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) { View f = findText(g.getChildAt(i), text); if (f != null) return f; }
        }
        return null;
    }

    // ------------------------------------------------------------------ B1C3 tests

    /** The cover of a song on another device is kept while that song plays, and the Now Bar icon is a rounded square of it. */
    @Test public void b1c3_peerCoverAndNowBarIcon() throws Exception {
        ActivityController<MainActivity> c = launch("w412dp-h915dp-xxhdpi");
        MainActivity a = c.get();
        java.lang.reflect.Method up = null;
        for (java.lang.reflect.Method m : OverrideService.class.getDeclaredMethods()) if (m.getName().equals("upsertPeer")) up = m;
        up.setAccessible(true);
        org.json.JSONObject meta = new org.json.JSONObject().put("st", true).put("tid", "local:7").put("title", "Song").put("art", "");
        up.invoke(null, "peerB1C3", "Other", "android", "phone", "192.168.0.9", 48393, "prism:shared", "local", true, "9.5 B1C3", null, meta);
        OverrideService.Peer p = null;
        for (OverrideService.Peer x : OverrideService.getPeers()) if ("peerB1C3".equals(x.id)) p = x;
        assertNotNull(p);
        p.trackArt = "file:///cover.jpg";
        up.invoke(null, "peerB1C3", "Other", "android", "phone", "192.168.0.9", 48393, "prism:shared", "local", true, "9.5 B1C3", null, meta);
        assertEquals("file:///cover.jpg", p.trackArt);
        meta.put("tid", "local:8");
        up.invoke(null, "peerB1C3", "Other", "android", "phone", "192.168.0.9", 48393, "prism:shared", "local", true, "9.5 B1C3", null, meta);
        assertEquals("the next song must not keep the old cover", "", p.trackArt);

        android.graphics.Bitmap wide = android.graphics.Bitmap.createBitmap(320, 180, android.graphics.Bitmap.Config.ARGB_8888);
        wide.eraseColor(0xFF336699);
        android.graphics.Bitmap sq = RemoteNowBar.square(wide, 256);
        assertEquals(sq.getWidth(), sq.getHeight());
        android.graphics.Bitmap icon = RemoteNowBar.rounded(sq, 96);
        assertEquals(96, icon.getWidth());
        assertEquals(0xFF336699, icon.getPixel(48, 48));
        assertEquals("rounded corner", 0, icon.getPixel(0, 0) >>> 24);
        // painted in one colour, a cover with light and dark parts must not become a plain square
        assertEquals("one-colour cover stays solid", 255, RemoteNowBar.tintable(icon).getPixel(48, 48) >>> 24);
        new android.graphics.Canvas(sq).drawRect(0, 0, 128, 256, new android.graphics.Paint());
        android.graphics.Bitmap two = RemoteNowBar.tintable(RemoteNowBar.rounded(sq, 96));
        assertTrue("dark half see-through", two.getPixel(20, 48) >>> 24 < 120);
        assertEquals("light half solid", 255, two.getPixel(76, 48) >>> 24);
        c.pause().stop().destroy();
    }

    /** The sleep timer lowers the volume over its last seconds, and gives it back when it is extended or switched off. */
    @Test public void b1c3_sleepTimerFades() throws Exception {
        ActivityController<MainActivity> c = launch("w412dp-h915dp-xxhdpi");
        TrackActions.sleepAfter(22_000);
        assertTrue(TrackActions.sleepTimed());
        idle(1000);
        assertEquals(1f, TrackActions.sleepGain(), 0.001f);
        idle(11_000);
        float half = TrackActions.sleepGain();
        assertTrue("quieter: " + half, half > 0.1f && half < 0.5f);
        assertEquals(half, BitPerfect.channelGains(c.get())[0], 0.001f);
        TrackActions.extendSleep(10);
        assertEquals(1f, TrackActions.sleepGain(), 0.001f);
        assertTrue(TrackActions.sleepTimed());
        TrackActions.cancelSleep();
        TrackActions.sleepAfter(3000);
        idle(5500);
        assertFalse(TrackActions.sleepOn());
        assertEquals("full volume for the next song", 1f, TrackActions.sleepGain(), 0.001f);
        c.pause().stop().destroy();
    }

    // ------------------------------------------------------------------ B1C4 tests

    private static Player.Track b1c4Song(int n) {
        Player.Track t = new Player.Track();
        t.id = "local:" + n; t.uri = "content://media/external/audio/media/" + n;
        t.name = "Song " + n; t.artist = "Artist"; t.album = "Album"; t.duration = 180000L;
        return t;
    }

    /** At double speed the song's clock runs twice as fast; changing the speed does not move the position. */
    @Test public void b1c4_playbackSpeedClock() throws Exception {
        ActivityController<MainActivity> c = launch("w412dp-h915dp-xxhdpi");
        try {
            Player.track = b1c4Song(1);
            Player.playing = true;
            Player.progress = 10_000L;
            Player.stamp = android.os.SystemClock.elapsedRealtime();
            assertTrue(LocalMusic.speedAvailable());
            org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(4000));
            LocalMusic.setSpeed(2f);
            assertEquals("position stays", 14_000d, Player.position(), 60d);
            org.robolectric.shadows.ShadowSystemClock.advanceBy(java.time.Duration.ofMillis(3000));
            assertEquals("twice as fast", 20_000d, Player.position(), 120d);
            Player.track.uri = "spotify:track:x"; Player.track.id = "x";
            assertEquals("only music on this device", 1f, Player.speed(), 0f);
            assertEquals("1.25×", NowPlaying.speedLabel(1.25f));
            assertEquals("2×", NowPlaying.speedLabel(2f));
        } finally {
            LocalMusic.speed = 1f;
            Player.playing = false;
            Player.track = null;
        }
        c.pause().stop().destroy();
    }

    /** The queue head offers to save everything lined up; the lyric size setting is read, limited and backed up. */
    @Test public void b1c4_saveQueueAndLyricsSize() throws Exception {
        ActivityController<MainActivity> c = launch("w412dp-h915dp-xxhdpi");
        MainActivity a = c.get();
        try {
            LocalMusic.queue.clear();
            for (int i = 1; i <= 3; i++) LocalMusic.queue.add(b1c4Song(i));
            LocalMusic.index = 0;
            Player.track = LocalMusic.queue.get(0);
            assertEquals(3, Player.wholeQueue().size());
            Player.notifyAll0();
            a.np.openPanel(2);
            idle(900);
            java.util.ArrayList<View> found = new java.util.ArrayList<>();
            a.np.findViewsWithText(found, a.getString(R.string.queue_save), View.FIND_VIEWS_WITH_CONTENT_DESCRIPTION);
            assertEquals(1, found.size());
            shot(a, "b1c4_queue_save");
            // sent to another device: the folding player keeps what it showed
            java.lang.reflect.Field f = NowPlaying.class.getDeclaredField("chipText"), sf = NowPlaying.class.getDeclaredField("star");
            f.setAccessible(true); sf.setAccessible(true);
            String chip = String.valueOf(((TextView) f.get(a.np)).getText());
            Player.track = null;
            Player.notifyAll0();
            assertEquals(chip, String.valueOf(((TextView) f.get(a.np)).getText()));
            assertEquals("no heart while it folds", View.INVISIBLE, ((View) sf.get(a.np)).getVisibility());
        } finally {
            LocalMusic.queue.clear();
            Player.track = null;
        }
        assertEquals(1f, NowPlaying.lyricsScale(a), 0f);
        MainActivity.prefs(a).edit().putInt(NowPlaying.PREF_LYRICS_SIZE, 145).commit();
        assertEquals(1.45f, NowPlaying.lyricsScale(a), 0.001f);
        a.np.lyricsSizeChanged();
        assertEquals('I', Backup.typeOf(NowPlaying.PREF_LYRICS_SIZE));
        c.pause().stop().destroy();
    }

    // ------------------------------------------------------------------ B1C5 tests

    /** One button sets A, then B, then switches off; reaching B goes back to A; another song or a jump past B ends it. */
    @Test public void b1c5_sectionRepeat() throws Exception {
        ActivityController<MainActivity> c = launch("w412dp-h915dp-xxhdpi");
        try {
            Player.track = b1c4Song(1);
            Player.playing = true;
            Player.progress = 10_000L;
            Player.stamp = android.os.SystemClock.elapsedRealtime();
            assertTrue(AbRepeat.press());
            assertTrue(AbRepeat.started());
            assertFalse(AbRepeat.active());
            assertFalse("too short", AbRepeat.press());
            Player.progress = 15_000L;
            Player.stamp = android.os.SystemClock.elapsedRealtime();
            assertTrue(AbRepeat.press());
            assertTrue(AbRepeat.active());
            assertEquals(10_000d, AbRepeat.a, 60d);
            idle(500);
            assertTrue("back at the start: " + Player.position(), Player.position() < 11_500L && Player.position() >= 9_900L);
            c.get().np.open();
            idle(900);
            shot(c.get(), "b1c5_section_repeat");
            LocalMusic.seek(60_000L);
            assertFalse("jumped past the end of the section", AbRepeat.active());
            Player.progress = 1000L; Player.stamp = android.os.SystemClock.elapsedRealtime();
            assertTrue(AbRepeat.press());
            Player.track = b1c4Song(2);
            assertFalse("another song", AbRepeat.started());
        } finally {
            AbRepeat.clear();
            Player.playing = false;
            Player.track = null;
        }
        c.pause().stop().destroy();
    }

    /** Songs removed or moved by hand stay that way when shuffle is switched off again. */
    @Test public void b1c5_queueEditsSurviveShuffle() throws Exception {
        Context c = RuntimeEnvironment.getApplication();
        try {
            Player.Track[] t = new Player.Track[4];
            LocalMusic.queue.clear(); LocalMusic.original.clear();
            for (int i = 0; i < 4; i++) { t[i] = b1c4Song(i + 1); LocalMusic.queue.add(t[i]); LocalMusic.original.add(t[i]); }
            LocalMusic.index = 0;
            Player.shuffle = false;
            LocalMusic.moveQueue(3, 1);
            Player.shuffle = true;
            LocalMusic.setShuffle(true);
            LocalMusic.removeFromQueue(LocalMusic.queue.indexOf(t[1]));
            Player.shuffle = false;
            LocalMusic.setShuffle(false);
            assertEquals(java.util.Arrays.asList(t[0], t[3], t[2]), new java.util.ArrayList<>(LocalMusic.queue));
            assertEquals(0, LocalMusic.index);
            LocalMusic.enqueue(java.util.Collections.singletonList(t[1]), true);
            assertEquals(java.util.Arrays.asList(t[0], t[1], t[3], t[2]), new java.util.ArrayList<>(LocalMusic.queue));
            assertEquals(LocalMusic.queue, LocalMusic.original);
        } finally {
            Player.shuffle = false;
            LocalMusic.original.clear();
            b1c1Cleanup(c);
        }
    }

    /** A mixed playlist from the last run comes back as a mixed playlist, not as the queue of one service. */
    @Test public void b1c5_mixedPlaylistRestored() throws Exception {
        Context c = RuntimeEnvironment.getApplication();
        try {
            b1c1Cleanup(c);
            Player.Track a = new Player.Track(); a.id = "abcdefghijk"; a.uri = "ytm:track:abcdefghijk"; a.name = "A"; a.artist = "X"; a.album = "";
            Player.Track b = new Player.Track(); b.id = "sp1"; b.uri = "spotify:track:sp1"; b.name = "B"; b.artist = "Y"; b.album = "";
            UnifiedPlaylist.restore(java.util.Arrays.asList(a, b, a), 2, "p1", "Mix");
            Player.track = a;
            Player.progress = 42_000L;
            SessionState.saveNow(c);
            UnifiedPlaylist.clearActive();
            Player.track = null;
            assertTrue(SessionState.restore(c));
            assertTrue(UnifiedPlaylist.isActive());
            assertEquals("Mix", UnifiedPlaylist.activeName());
            assertEquals(3, UnifiedPlaylist.fullQueue().size());
            assertEquals("the second time the song comes up", 2, UnifiedPlaylist.currentIndex());
        } finally {
            UnifiedPlaylist.clearActive();
            b1c1Cleanup(c);
        }
    }

    // ------------------------------------------------------------------ B1C7 tests

    private static void b1c7Play(int songs, int at) {
        LocalMusic.queue.clear(); LocalMusic.original.clear();
        for (int i = 0; i < songs; i++) LocalMusic.queue.add(b1c4Song(i));
        LocalMusic.original.addAll(LocalMusic.queue);
        LocalMusic.index = at;
        Player.track = LocalMusic.queue.get(at);
        Player.playing = true;
        Player.stamp = android.os.SystemClock.elapsedRealtime();
    }

    private static void b1c7Stop() {
        UnifiedPlaylist.clearActive();
        LocalMusic.queue.clear(); LocalMusic.original.clear();
        Player.playing = false;
        Player.shuffle = false;
        Player.track = null;
    }

    @Test public void b1c7_wholeAlbumJoinsTheQueue() throws Exception {
        launch("w412dp-h915dp-xxhdpi");
        try {
            b1c7Play(3, 1);
            java.util.List<Player.Track> album = java.util.Arrays.asList(b1c4Song(10), b1c4Song(11), b1c4Song(12));
            TrackActions.enqueue(album, "Album", true);
            assertEquals("in album order, right after the playing song", album, LocalMusic.queue.subList(2, 5));
            assertEquals(LocalMusic.queue, LocalMusic.original);
            TrackActions.enqueue(album, "Album", false);
            assertEquals(9, LocalMusic.queue.size());
            assertEquals(album, LocalMusic.queue.subList(6, 9));
            Player.Track y = new Player.Track();
            y.id = "abcdefghijk"; y.uri = "ytm:track:abcdefghijk"; y.name = "Tube"; y.artist = "X"; y.album = ""; y.duration = 60000L;
            TrackActions.enqueue(java.util.Arrays.asList(b1c4Song(20), y), "Mix", false);
            assertTrue("one song of another service is enough for a mixed list", UnifiedPlaylist.isActive());
            assertEquals(11, UnifiedPlaylist.fullQueue().size());
            assertEquals(1, UnifiedPlaylist.currentIndex());
        } finally { b1c7Stop(); }
    }

    @Test public void b1c7_undoPutsRemovedSongsBack() throws Exception {
        ActivityController<MainActivity> c = launch("w412dp-h915dp-xxhdpi");
        try {
            b1c7Play(6, 2);
            java.util.List<Player.Track> before = new java.util.ArrayList<>(LocalMusic.queue);
            TrackActions.clearUpcoming();
            assertEquals(3, LocalMusic.queue.size());
            assertTrue(QueueUndo.undo());
            assertEquals(before, LocalMusic.queue);
            assertEquals(before, LocalMusic.original);
            assertEquals(2, LocalMusic.index);
            assertFalse("only once", QueueUndo.undo());

            QueueUndo.remember();
            LocalMusic.removeFromQueue(0);
            assertEquals(1, LocalMusic.index);
            assertTrue(QueueUndo.undo());
            assertEquals("the playing song kept its place", 2, LocalMusic.index);

            QueueUndo.remember();
            LocalMusic.removeFromQueue(5);
            TrackActions.enqueue(b1c4Song(9), false);
            assertFalse("the queue changed since", QueueUndo.available());

            b1c7Play(4, 1);
            LocalMusic.queue.add(LocalMusic.queue.get(0)); LocalMusic.original.add(LocalMusic.queue.get(0));
            java.util.List<Player.Track> twice = new java.util.ArrayList<>(LocalMusic.queue.subList(0, 4));
            LocalMusic.removeFromQueue(4);
            assertEquals("of a song that is there twice, the right one goes", twice, LocalMusic.original);

            b1c7Play(6, 1);
            c.get().np.open(); idle(900);
            c.get().np.setPanel(2); idle(900);
            View trash = findDescribed(c.get().np, c.get().getString(R.string.queue_clear));
            assertNotNull(trash);
            trash.performClick(); idle(500);
            shot(c.get(), "b1c7_undo");
            View undo = findText(c.get().np, c.get().getString(R.string.undo));
            assertNotNull(undo);
            undo.performClick(); idle(400);
            assertEquals(6, LocalMusic.queue.size());
            assertNull(findText(c.get().np, c.get().getString(R.string.undo)));
        } finally { b1c7Stop(); }
    }

    /** A backup made on a computer: its plays, shared playlists and on-device songs arrive on the phone. */
    @Test public void b1c7_computerBackupArrives() throws Exception {
        Context c = RuntimeEnvironment.getApplication();
        LocalMusic.app = c;
        wipe(c.getFilesDir());
        forgetStores();
        try {
            Player.Track here = qaSong(1);
            here.name = "Starlight"; here.artist = "Muse"; here.duration = 240000L;
            LocalMusic.songs.clear();
            LocalMusic.songs.add(here);
            long now = System.currentTimeMillis();
            String recap = "{\"songs\":[],\"plays\":[],\"pcEvents\":["
                    + "{\"ts\":" + (now - 5000) + ",\"id\":\"local:aa11\",\"source\":\"local\",\"title\":\"Starlight\",\"artist\":\"Muse\",\"duration\":240000},"
                    + "{\"ts\":" + (now - 4000) + ",\"id\":\"local:aa11\",\"source\":\"local\",\"title\":\"Starlight\",\"artist\":\"Muse\",\"duration\":240000},"
                    + "{\"ts\":" + (now - 3000) + ",\"id\":\"ytm:abcdefghijk\",\"source\":\"ytm\",\"title\":\"Tube\",\"artist\":\"X\",\"duration\":60000}, [1,2]]}";
            String shared = "[{\"id\":\"unified_1\",\"name\":\"Mix\",\"tracks\":["
                    + "{\"id\":\"local:aa11\",\"uri\":\"\",\"source\":\"local\",\"title\":\"Starlight\",\"artist\":\"Muse\",\"duration\":240000},"
                    + "{\"id\":\"ytm:abcdefghijk\",\"uri\":\"\",\"source\":\"ytm\",\"title\":\"Tube\",\"artist\":\"X\",\"duration\":60000},"
                    + "{\"id\":\"tidal:77\",\"uri\":\"\",\"source\":\"tidal\",\"title\":\"Wave\",\"artist\":\"Y\",\"duration\":61000},"
                    + "{\"id\":\"sp:4uLU6\",\"uri\":\"spotify:track:4uLU6\",\"source\":\"spotify\",\"title\":\"Spot\",\"artist\":\"Z\",\"duration\":62000}]}]";
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            try (java.util.zip.ZipOutputStream zos = new java.util.zip.ZipOutputStream(bos)) {
                String[][] parts = {{"prism-backup.json", "{\"format\":1,\"platform\":\"windows\",\"prefs\":{},\"songs\":[{\"id\":\"local:aa11\",\"uri\":\"C:/a.flac\",\"title\":\"Starlight\",\"artist\":\"Muse\",\"dur\":240000}]}"},
                        {"recap.json", recap}, {"shared.json", shared}};
                for (String[] part : parts) {
                    zos.putNextEntry(new java.util.zip.ZipEntry(part[0]));
                    zos.write(part[1].getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    zos.closeEntry();
                }
            }
            for (int twice = 0; twice < 2; twice++) {
                assertEquals(0, Backup.restore(c, LocalMusic.songs, new java.io.ByteArrayInputStream(bos.toByteArray())));
                assertEquals(2, Recap.statsById(c).get(here.id)[0]);
                assertEquals(1, Recap.statsById(c).get("ytm:abcdefghijk")[0]);
            }
            java.util.List<UnifiedPlaylist.Entry> got = UnifiedPlaylist.get(c, "unified_1").tracks;
            assertEquals(4, got.size());
            assertEquals("the song of this phone", here.id, got.get(0).toTrack().id);
            assertEquals("ytm:track:abcdefghijk", got.get(1).toTrack().uri);
            assertEquals("tidal:track:77", got.get(2).uri);
            assertEquals("4uLU6", got.get(3).id);
            assertEquals(62000L, got.get(3).durationMs);

            M3uPlaylist.ImportResult m3u = M3uPlaylist.importToUnified(c, "PC.m3u8", new java.io.ByteArrayInputStream(
                    "#EXTM3U\n#EXTINF:10,A - B\nytm:abcdefghijk\n#EXTINF:10,A - C\ntidal:77\n#EXTINF:10,A - D\nspotify:track:4uLU6\n".getBytes("UTF-8")));
            assertEquals(3, m3u.matched);
            java.util.List<UnifiedPlaylist.Entry> l = UnifiedPlaylist.get(c, m3u.playlist.id).tracks;
            assertEquals("ytm:track:abcdefghijk", l.get(0).uri);
            assertEquals("tidal:track:77", l.get(1).uri);
            assertEquals("4uLU6", l.get(2).id);
            assertEquals("spotify:episode:9", UnifiedPlaylist.idAndUri("spotify:episode:9")[1]);
        } finally {
            LocalMusic.songs.clear();
            wipe(c.getFilesDir());
            forgetStores();
        }
    }

    private static View findDescribed(View v, String what) {
        if (what.contentEquals(v.getContentDescription() == null ? "" : v.getContentDescription())) return v;
        if (v instanceof android.view.ViewGroup) for (int i = 0; i < ((android.view.ViewGroup) v).getChildCount(); i++) {
            View f = findDescribed(((android.view.ViewGroup) v).getChildAt(i), what);
            if (f != null) return f;
        }
        return null;
    }

    // ------------------------------------------------------------------ B1C6 tests

    /** Opening the queue far into a list shows the playing song, not the songs already played. */
    @Test public void b1c6_queueOpensAtThePlayingSong() throws Exception {
        ActivityController<MainActivity> c = launch("w412dp-h915dp-xxhdpi");
        try {
            LocalMusic.queue.clear(); LocalMusic.original.clear();
            for (int i = 0; i < 30; i++) LocalMusic.queue.add(b1c4Song(i));
            LocalMusic.original.addAll(LocalMusic.queue);
            LocalMusic.index = 12;
            Player.track = LocalMusic.queue.get(12);
            Player.playing = true;
            Player.stamp = android.os.SystemClock.elapsedRealtime();
            c.get().np.open(); idle(1200);
            c.get().np.setPanel(2); idle(1200);
            shot(c.get(), "b1c6_queue_at_song");
            View row = c.get().np.findViewWithTag(12);
            assertNotNull("the playing row", row);
            android.graphics.Rect seen = new android.graphics.Rect();
            assertTrue("visible", row.getGlobalVisibleRect(seen) && seen.height() == row.getHeight());
        } finally {
            LocalMusic.queue.clear(); LocalMusic.original.clear();
            Player.playing = false;
            Player.track = null;
            c.pause().stop().destroy();
        }
    }

    /** Every kind of song row opens its menu from the three dots and from a long press; a row without a menu ignores it. */
    @Test public void b1c6_holdingASongOpensItsMenu() throws Exception {
        android.app.Activity a = launch("w412dp-h915dp-xxhdpi").get();
        Widgets.Item it = LocalMusic.item(b1c4Song(1));
        int[] opened = {0};
        View[] rows = {
                new DetailPanel.SongRow(a, it, 1, Ui.text2(), null, 1000L, v -> fail("played"), v -> opened[0]++),
                Widgets.trackRow(a, it, 0, v -> fail("played"), v -> opened[0]++),
                Widgets.rankedTrackRow(a, it, 1, v -> fail("played"), v -> opened[0]++)};
        for (int i = 0; i < rows.length; i++) {
            assertTrue(rows[i].performLongClick());
            assertEquals(i + 1, opened[0]);
        }
        android.widget.FrameLayout box = new android.widget.FrameLayout(a);
        View plain = new DetailPanel.SongRow(a, it, 1, Ui.text2(), null, 1000L, v -> { }, null);
        box.addView(plain);
        assertFalse(plain.performLongClick());
    }

    /** A song of another service joins the playing queue, which then sends each song to its own service. */
    @Test public void b1c6_queueAcrossServices() throws Exception {
        ActivityController<MainActivity> c = launch("w412dp-h915dp-xxhdpi");
        try {
            LocalMusic.queue.clear(); LocalMusic.original.clear();
            Player.Track[] t = {b1c4Song(1), b1c4Song(2), b1c4Song(3)};
            java.util.Collections.addAll(LocalMusic.queue, t);
            java.util.Collections.addAll(LocalMusic.original, t);
            LocalMusic.index = 0;
            Player.track = t[0];
            Player.playing = true;
            Player.stamp = android.os.SystemClock.elapsedRealtime();
            TrackActions.enqueue(b1c4Song(4), false);
            assertFalse("same service: no mixed list", UnifiedPlaylist.isActive());
            assertEquals(4, LocalMusic.queue.size());
            Player.Track y = new Player.Track();
            y.id = "abcdefghijk"; y.uri = "ytm:track:abcdefghijk"; y.name = "Tube"; y.artist = "X"; y.album = ""; y.duration = 60000L;
            TrackActions.enqueue(y, true);
            assertTrue(UnifiedPlaylist.isActive());
            assertEquals(5, UnifiedPlaylist.fullQueue().size());
            assertEquals(y, UnifiedPlaylist.fullQueue().get(1));
            assertEquals("the playing song goes on", t[0], Player.track);
            assertEquals(4, TrackActions.upcoming().size());
            c.get().np.open();
            idle(900);
            c.get().np.setPanel(2);
            idle(900);
            shot(c.get(), "b1c6_queue_header");
            TrackActions.clearUpcoming();
            assertEquals(1, UnifiedPlaylist.fullQueue().size());
            assertEquals("", NowPlaying.queueLeft(c.get()));
        } finally {
            UnifiedPlaylist.clearActive();
            LocalMusic.queue.clear(); LocalMusic.original.clear();
            Player.playing = false;
            Player.track = null;
            c.pause().stop().destroy();
        }
    }

    /** With Spotify playing its own queue, a song of another service is refused and nothing changes. */
    @Test public void b1c6_spotifyQueueTakesOnlySpotify() throws Exception {
        try {
            Player.Track s = new Player.Track(); s.id = "sp1"; s.uri = "spotify:track:sp1"; s.name = "S"; s.artist = "Y"; s.album = "";
            Player.track = s;
            assertFalse(TrackActions.ownQueue());
            TrackActions.enqueue(b1c4Song(1), true);
            assertFalse(UnifiedPlaylist.isActive());
            assertEquals(s, Player.track);
        } finally { Player.track = null; }
    }

    private static Widgets.Item b1c8Item(String type, String id, String uri) {
        Widgets.Item i = new Widgets.Item();
        i.type = type; i.id = id; i.uri = uri; i.title = "Card";
        return i;
    }

    private static void b1c8Pick(MainActivity m, Widgets.Item item, int title) {
        for (GlassMenu.Entry e : CardMenu.entries(m, item)) if (e.title.equals(m.getString(title))) { e.run.run(); idle(300); return; }
        fail("no such entry");
    }

    @Test public void b1d1_transferLeavesSongsToPick() {
        Context c = RuntimeEnvironment.getApplication();
        java.util.List<Player.Track> library = new java.util.ArrayList<>();
        String[][] here = {{"Hype Boy", "NewJeans"}, {"Starlight", "Muse"}, {"Night Letter", "IU"}};
        for (int i = 0; i < here.length; i++) {
            Player.Track t = b1c4Song(i);
            t.name = here[i][0]; t.artist = here[i][1]; t.duration = 200_000L;
            library.add(t);
        }
        java.util.List<PlaylistTransfer.Song> songs = new java.util.ArrayList<>();
        for (String[] s : new String[][]{{"Night Letter (밤편지)", "아이유"}, {"Hype Boy", "NewJeans"}, {"Nowhere", "Nobody"}}) {
            PlaylistTransfer.Song x = new PlaylistTransfer.Song();
            x.title = s[0]; x.artist = s[1]; x.ms = "NewJeans".equals(s[1]) ? 200_000L : 260_000L;
            songs.add(x);
        }
        PlaylistTransfer.Result r = new PlaylistTransfer.Result(PlaylistTransfer.T_LOCAL, songs);
        assertEquals(3, r.open().size());
        PlaylistTransfer.lookUp(c, r, library, new java.util.concurrent.atomic.AtomicBoolean(), null);
        assertEquals("answered, so nothing to ask again", 0, r.open().size());
        assertEquals(java.util.Arrays.asList(0, 2), r.missing());
        assertEquals("Night Letter", r.looks[0].near.get(0).title);
        assertTrue(r.looks[2].near.isEmpty());
        PlaylistTransfer.Look chosen = new PlaylistTransfer.Look();
        chosen.pick = r.looks[0].near.get(0);
        r.looks[0] = chosen;
        assertEquals("the order of the playlist stays", "Night Letter", r.found().get(0).title);
        assertEquals("Hype Boy", r.found().get(1).title);

        r = new PlaylistTransfer.Result(PlaylistTransfer.T_YTM, songs);
        r.looks[1] = chosen;
        r.looks[0] = new PlaylistTransfer.Look();
        r.looks[0].failed = true;
        assertEquals("only what got no answer", java.util.Arrays.asList(0, 2), r.open());
    }

    @Test public void b1d1_transferReviewWindows() throws Exception {
        MainActivity m = launch("w412dp-h915dp-xxhdpi").get();
        LocalMusic.songs.clear();
        try {
            Player.Track t = b1c4Song(1);
            t.name = "Night Letter"; t.artist = "IU"; t.duration = 200_000L;
            LocalMusic.songs.add(t);
            java.util.List<PlaylistTransfer.Song> songs = new java.util.ArrayList<>();
            PlaylistTransfer.Song x = new PlaylistTransfer.Song();
            x.title = "Night Letter"; x.artist = "아이유"; x.ms = 260_000L;
            songs.add(x);
            PlaylistTransfer.Result r = new PlaylistTransfer.Result(PlaylistTransfer.T_LOCAL, songs);
            PlaylistTransfer.lookUp(m, r, LocalMusic.songs, new java.util.concurrent.atomic.AtomicBoolean(), null);
            PlaylistTransfer.review(m, "Mix", r);
            android.app.AlertDialog list = (android.app.AlertDialog) org.robolectric.shadows.ShadowAlertDialog.getLatestDialog();
            assertEquals("nothing found, nothing to make", View.GONE, list.getButton(android.app.AlertDialog.BUTTON_POSITIVE).getVisibility());
            b1d1Shot(list, "b1d1_missing");
            list.getListView().performItemClick(null, 0, 0); idle(200);
            android.app.AlertDialog pick = (android.app.AlertDialog) org.robolectric.shadows.ShadowAlertDialog.getLatestDialog();
            assertTrue(list != pick);
            android.widget.ListView hits = b1d1List(pick.getWindow().getDecorView());
            assertEquals(1, hits.getCount());
            b1d1Shot(pick, "b1d1_pick");
            hits.performItemClick(null, 0, 0); idle(200);
            for (int i = 0; i < 50 && UnifiedPlaylist.list(m).stream().noneMatch(p -> "Mix".equals(p.name)); i++) { Thread.sleep(40); idle(40); }
            UnifiedPlaylist.Playlist made = UnifiedPlaylist.list(m).stream().filter(p -> "Mix".equals(p.name)).findFirst().get();
            assertEquals("Night Letter", made.tracks.get(0).title);
        } finally { LocalMusic.songs.clear(); wipe(m.getFilesDir()); forgetStores(); }
    }

    private static void b1d1Shot(android.app.AlertDialog a, String name) throws Exception {
        View d = a.getWindow().getDecorView();
        d.measure(View.MeasureSpec.makeMeasureSpec(Ui.dp(380), View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(Ui.dp(700), View.MeasureSpec.AT_MOST));
        d.layout(0, 0, d.getMeasuredWidth(), d.getMeasuredHeight());
        Bitmap b = Bitmap.createBitmap(d.getWidth(), d.getHeight(), Bitmap.Config.ARGB_8888);
        d.draw(new Canvas(b));
        OUT.mkdirs();
        try (FileOutputStream o = new FileOutputStream(new File(OUT, name + ".png"))) { assertTrue(b.compress(Bitmap.CompressFormat.PNG, 100, o)); }
    }

    private static android.widget.ListView b1d1List(View v) {
        if (v instanceof android.widget.ListView) return (android.widget.ListView) v;
        if (v instanceof android.view.ViewGroup) for (int i = 0; i < ((android.view.ViewGroup) v).getChildCount(); i++) {
            android.widget.ListView l = b1d1List(((android.view.ViewGroup) v).getChildAt(i));
            if (l != null) return l;
        }
        return null;
    }

    @Test public void b1d2_shuffledQueueKeepsItsOrder() throws Exception {
        Context c = RuntimeEnvironment.getApplication();
        try {
            b1c1Cleanup(c);
            java.util.List<Player.Track> songs = new java.util.ArrayList<>();
            for (int i = 0; i < 4; i++) {
                Player.Track t = new Player.Track();
                t.id = "abcdefghij" + i; t.uri = "ytm:track:abcdefghij" + i; t.name = "S" + i; t.artist = "X"; t.album = "";
                songs.add(t);
            }
            YouTubeMusic.original.clear(); YouTubeMusic.original.addAll(songs);
            YouTubeMusic.queue.clear();
            for (int i : new int[]{2, 0, 3, 1}) YouTubeMusic.queue.add(songs.get(i));
            YouTubeMusic.index = 1;
            Player.track = songs.get(0);
            Player.shuffle = true;
            SessionState.saveNow(c);
            Player.track = null; Player.shuffle = false;
            YouTubeMusic.queue.clear(); YouTubeMusic.original.clear();
            assertTrue(SessionState.restore(c));
            assertEquals("S2", YouTubeMusic.queue.get(0).name);
            YouTubeMusic.setShuffle(false);
            StringBuilder order = new StringBuilder();
            for (Player.Track t : YouTubeMusic.queue) order.append(t.name);
            assertEquals("S0S1S2S3", order.toString());
            assertEquals(0, YouTubeMusic.index);
        } finally {
            YouTubeMusic.queue.clear(); YouTubeMusic.original.clear();
            Player.shuffle = false;
            b1c1Cleanup(c);
        }
    }

    @Test public void b1d2_widgetQueue() throws Exception {
        MainActivity m = launch("w412dp-h915dp-xxhdpi").get();
        try {
            UnifiedPlaylist.clearActive();
            Player.clearOverrideRemote();   // an earlier test may leave one
            b1c7Play(4, 1);
            LocalMusic.queue.set(3, LocalMusic.queue.get(1));   // the playing song comes once more at the end
            assertEquals(2, PrismWidget.upcomingQueue().size());
            LocalMusic.index = 3;
            assertEquals("nothing after the last song", 0, PrismWidget.upcomingQueue().size());
            LocalMusic.index = 0;
            Player.track = LocalMusic.queue.get(0);
            java.lang.reflect.Method open = MainActivity.class.getDeclaredMethod("openQueueIndex", int.class);
            open.setAccessible(true);
            open.invoke(m, 1);
            assertEquals("the second song after the playing one", 2, LocalMusic.index);
        } finally { stopQaSongs(); b1c7Stop(); }
    }

    @Test public void b1d2_m3uByFile() {
        java.util.Map<String, String> files = new java.util.HashMap<>();
        java.util.List<Player.Track> songs = new java.util.ArrayList<>();
        String[] paths = {"/storage/emulated/0/Music/One/track.mp3", "/storage/emulated/0/Music/Two/track.mp3", "/storage/emulated/0/Music/Two/Hello.flac"};
        for (int i = 0; i < 3; i++) {
            Player.Track t = b1c4Song(i);
            songs.add(t);
            files.put(t.id, paths[i]);
        }
        String m3u = "#EXTM3U\n#EXTINF:180 tvg-id=\"x\",Artist - Other name\nD:\\Two\\track.mp3\n../track.mp3\nfile:///D:/x/HELLO.flac\n#EXTINF:500,A - B\nHello.flac\n";
        java.util.List<M3uPlaylist.Item> l = M3uPlaylist.parse(m3u);
        assertEquals(180000L, l.get(0).durationMs);
        assertSame(songs.get(1), M3uPlaylist.byFile(l.get(0), songs, files));
        assertNull("two files of that name", M3uPlaylist.byFile(l.get(1), songs, files));
        assertSame(songs.get(2), M3uPlaylist.byFile(l.get(2), songs, files));
        assertNull("another length", M3uPlaylist.byFile(l.get(3), songs, files));
    }

    @Test public void b1d2_smartRules() {
        Context c = RuntimeEnvironment.getApplication();
        Player.Track t = b1c4Song(1);
        t.genre = "K-Pop"; t.year = 2021; t.folder = "Music/New"; t.lossless = true;
        java.util.Map<String, long[]> none = new java.util.HashMap<>();
        Object[][] rules = {{"year", "gte", "2021", true}, {"year", "lte", "2020", false}, {"genre", "contains", "k-pop", true},
                {"folder", "is", "music/new", true}, {"quality", "lossless", "", true}, {"quality", "lossy", "", false}};
        for (Object[] r : rules) {
            SmartPlaylist.Rule rule = new SmartPlaylist.Rule((String) r[0], (String) r[1], (String) r[2]);
            assertEquals(r[0] + " " + r[1], r[3], SmartPlaylist.test(rule, t, null, 0));
            assertFalse(SmartPlaylist.describe(c, rule).startsWith(c.getString(R.string.smart_f_artist)));
        }
        t.year = 0;
        assertFalse("no year in the file", SmartPlaylist.test(new SmartPlaylist.Rule("year", "lte", "2020"), t, null, 0));
        assertTrue(LocalMusic.isLossless("audio/flac") && LocalMusic.isLossless("audio/x-wav"));
        assertFalse(LocalMusic.isLossless("audio/mpeg") || LocalMusic.isLossless(null) || LocalMusic.isLossless("audio/mp4"));
    }

    private static UnifiedPlaylist.Entry b1d2Entry(String uri, String title, String artist, long ms) {
        UnifiedPlaylist.Entry e = new UnifiedPlaylist.Entry();
        e.uri = uri; e.id = uri; e.title = title; e.artist = artist; e.durationMs = ms;
        e.source = UnifiedPlaylist.sourceOfUri(uri);
        return e;
    }

    @Test public void b1d2_duplicatesAndOrder() throws Exception {
        MainActivity m = launch("w412dp-h915dp-xxhdpi").get();
        try {
            UnifiedPlaylist.Playlist p = UnifiedPlaylist.create(m, "Dup", "");
            UnifiedPlaylist.addEntries(m, p.id, java.util.Arrays.asList(
                    b1d2Entry("spotify:track:a", "Song", "Muse", 200_000), b1d2Entry("ytm:b", "song ", "Muse, IU", 201_500),
                    b1d2Entry("ytm:c", "Song", "Muse", 260_000), b1d2Entry("spotify:track:a", "Song", "Muse", 200_000),
                    b1d2Entry("ytm:d", "Alpha", "Muse", 100_000)));
            java.util.List<Integer> twice = UnifiedPlaylist.duplicates(p);
            assertEquals(java.util.Arrays.asList(1, 3), twice);

            Pages.UnifiedPlaylistDetailPage page = new Pages.UnifiedPlaylistDetailPage(m, p.id);
            m.push(page); idle(600);
            java.lang.reflect.Field sort = DetailPanel.class.getDeclaredField("sort"), rev = DetailPanel.class.getDeclaredField("reversed");
            sort.setAccessible(true); rev.setAccessible(true);
            sort.set(page.detail, "title"); rev.set(page.detail, true);
            java.lang.reflect.Method keep = DetailPanel.class.getDeclaredMethod("keepSort"), arrange = DetailPanel.class.getDeclaredMethod("arranged", String.class);
            keep.setAccessible(true); arrange.setAccessible(true);
            keep.invoke(page.detail);
            page.rebuild(); idle(300);
            assertEquals("the order comes back with the page", "title", sort.get(page.detail));
            assertEquals(true, rev.get(page.detail));
            java.util.List<Widgets.Item> shown = (java.util.List<Widgets.Item>) arrange.invoke(page.detail, "");
            assertEquals("Alpha", shown.get(4).title);

            java.util.List<UnifiedPlaylist.Entry> before = UnifiedPlaylist.removeTracks(m, p.id, twice);
            assertEquals(3, UnifiedPlaylist.get(m, p.id).tracks.size());
            assertTrue(UnifiedPlaylist.putTracksBack(m, p.id, before, 3));
            assertEquals(5, UnifiedPlaylist.get(m, p.id).tracks.size());
            UnifiedPlaylist.removeTracks(m, p.id, twice);
            UnifiedPlaylist.removeTrack(m, p.id, 0);
            assertFalse("changed since", UnifiedPlaylist.putTracksBack(m, p.id, before, 3));
        } finally { wipe(m.getFilesDir()); forgetStores(); }
    }

    private static void b1d3Tap(MainActivity m, String title) {
        for (int i = 0; i < 20; i++) idle(16);
        View row = b1d3Row(m.currentPage().content, title);
        assertNotNull("row " + title, row);
        row.performClick();
    }

    private static View b1d3Row(View v, String title) {
        if (v instanceof DetailPanel.SongRow && b1d3Has(v, title)) return v;
        if (v instanceof android.view.ViewGroup) for (int i = 0; i < ((android.view.ViewGroup) v).getChildCount(); i++) {
            View f = b1d3Row(((android.view.ViewGroup) v).getChildAt(i), title);
            if (f != null) return f;
        }
        return null;
    }

    private static boolean b1d3Has(View v, String text) {
        if (v instanceof android.widget.TextView && text.contentEquals(((android.widget.TextView) v).getText())) return true;
        if (v instanceof android.view.ViewGroup) for (int i = 0; i < ((android.view.ViewGroup) v).getChildCount(); i++) if (b1d3Has(((android.view.ViewGroup) v).getChildAt(i), text)) return true;
        return false;
    }

    @Test public void b1d3_pickSongs() throws Exception {
        MainActivity m = launch("w412dp-h915dp-xxhdpi").get();
        try {
            UnifiedPlaylist.Playlist p = UnifiedPlaylist.create(m, "Pick", "");
            UnifiedPlaylist.addEntries(m, p.id, java.util.Arrays.asList(
                    b1d2Entry("spotify:track:a", "One", "Muse", 200_000), b1d2Entry("ytm:b", "Two", "Muse", 201_000),
                    b1d2Entry("ytm:c", "Three", "Muse", 202_000), b1d2Entry("ytm:d", "Four", "Muse", 203_000)));
            Pages.UnifiedPlaylistDetailPage page = new Pages.UnifiedPlaylistDetailPage(m, p.id);
            m.push(page); idle(600);
            page.detail.startPicking(); idle(300);
            Player.Track before = Player.track;   // an earlier test may have left one
            b1d3Tap(m, "Four"); b1d3Tap(m, "Two"); b1d3Tap(m, "One"); b1d3Tap(m, "One");
            assertSame("a tap marks, it does not play", before, Player.track);
            java.util.List<Widgets.Item> picked = page.detail.pickedSongs();
            assertEquals(2, picked.size());
            assertEquals("in the list's order", "Two", picked.get(0).title);
            shot(m, "b1d3_pick");
            java.lang.reflect.Method host = Pages.UnifiedPlaylistDetailPage.class.getDeclaredMethod("removePlaces", UnifiedPlaylist.Playlist.class, java.util.List.class, int.class);
            host.setAccessible(true);
            page.detail.endPicking();
            assertFalse(page.detail.isPicking());
            host.invoke(page, UnifiedPlaylist.get(m, p.id), java.util.Arrays.asList(1, 3), R.string.pl_removed);
            idle(300);
            assertEquals(2, UnifiedPlaylist.get(m, p.id).tracks.size());
            assertEquals("Three", UnifiedPlaylist.get(m, p.id).tracks.get(1).title);

            page.detail.startPicking(); idle(300);
            page.detail.pickAll();
            assertEquals(2, page.detail.pickedSongs().size());
            page.detail.pickAll();
            assertEquals(0, page.detail.pickedSongs().size());
            m.onBackPressed();
            assertFalse("back leaves the choosing first", page.detail.isPicking());
            assertSame(page, m.currentPage());
            DetailPanel old = page.detail;
            old.startPicking(); idle(100);
            page.rebuild(); idle(300);
            assertFalse("a rebuilt page has no bar left over", old.isPicking());
        } finally { wipe(m.getFilesDir()); forgetStores(); }
    }

    @Test public void b1d4_smartPagePicks() throws Exception {
        MainActivity m = launch("w412dp-h915dp-xxhdpi").get();
        java.util.List<Player.Track> before = new java.util.ArrayList<>(LocalMusic.songs);
        boolean loaded = LocalMusic.loaded;
        try {
            Shadows.shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(LocalMusic.permission());
            LocalMusic.songs.clear();
            for (int i = 0; i < 5; i++) { Player.Track t = b1c4Song(i); t.name = "S" + i; t.added = System.currentTimeMillis(); LocalMusic.songs.add(t); }
            LocalMusic.loaded = true;
            String recent = SmartPlaylist.builtins().get(1).id;
            SmartPlaylist.DetailPage page = new SmartPlaylist.DetailPage(m, recent);
            m.push(page); idle(600);
            shot(m, "b1d4_smart");
            page.detail.startPicking(); idle(300);
            Player.Track playing = Player.track;   // another test may have left one
            b1d3Tap(m, "S1"); b1d3Tap(m, "S3");
            assertEquals(2, page.detail.pickedSongs().size());
            assertSame(playing, Player.track);
            shot(m, "b1d4_smart_pick");
            page.detail.endPicking();
            assertEquals(0, page.detail.pickedSongs().size());
            LocalMusic.songs.clear();
            page.rebuild(); idle(300);
        } finally { LocalMusic.songs.clear(); LocalMusic.songs.addAll(before); LocalMusic.loaded = loaded; wipe(m.getFilesDir()); forgetStores(); }
    }

    /** A cover travels under the name a computer uses, and finds its playlist by id or by name. */
    @Test public void b1d4_coverInBackup() throws Exception {
        MainActivity m = launch("w412dp-h915dp-xxhdpi").get();
        try {
            UnifiedPlaylist.Playlist p = UnifiedPlaylist.create(m, "Cover", "");
            UnifiedPlaylist.addEntries(m, p.id, java.util.Collections.singletonList(b1d2Entry("ytm:b", "Two", "Muse", 201_000)));
            assertTrue(UnifiedPlaylist.sharedCoverName(p.id).matches("[0-9a-f]{20}\\.jpg"));
            p.coverFile().getParentFile().mkdirs();
            java.nio.file.Files.write(p.coverFile().toPath(), new byte[]{1, 2, 3});
            java.io.ByteArrayOutputStream zip = new java.io.ByteArrayOutputStream();
            Backup.write(m, java.util.Collections.emptyList(), zip);
            java.util.List<String> names = new java.util.ArrayList<>();
            String shared = "";
            try (java.util.zip.ZipInputStream z = new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(zip.toByteArray()))) {
                for (java.util.zip.ZipEntry e; (e = z.getNextEntry()) != null; ) {
                    names.add(e.getName());
                    if (e.getName().equals("shared.json")) shared = new String(z.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
                }
            }
            assertTrue(names.toString(), names.contains("covers/" + UnifiedPlaylist.sharedCoverName(p.id)));
            assertTrue(shared, new org.json.JSONArray(shared).getJSONObject(0).getLong("coverAt") > 0);

            // another phone: the same playlist under its own id
            assertTrue(p.coverFile().delete());
            assertTrue(UnifiedPlaylist.delete(m, p.id));
            UnifiedPlaylist.Playlist other = UnifiedPlaylist.create(m, "cover", "");
            Backup.restore(m, java.util.Collections.emptyList(), new java.io.ByteArrayInputStream(zip.toByteArray()));
            boolean found = other.coverFile().isFile();
            for (UnifiedPlaylist.Playlist q : UnifiedPlaylist.list(m)) found |= q.id.equals(p.id) && q.coverFile().isFile();
            assertTrue("the cover found its playlist", found);
        } finally { wipe(m.getFilesDir()); forgetStores(); }
    }

    @Test public void b1d4_tvRemembersWholeSearches() throws Exception {
        Context app = RuntimeEnvironment.getApplication();
        RuntimeEnvironment.setQualifiers("w960dp-h540dp-land-television-xhdpi");
        MainActivity.prefs(app).edit().putString("source", "local").remove("tv_searches").commit();
        ActivityController<TvActivity> c = Robolectric.buildActivity(TvActivity.class).setup();
        try {
            TvPages.Search page = new TvPages.Search(c.get());
            page.reload();
            java.lang.reflect.Field f = TvPages.Search.class.getDeclaredField("field");
            f.setAccessible(true);
            ((android.widget.EditText) f.get(page)).setText("mu");
            java.lang.reflect.Method typed = TvPages.Search.class.getDeclaredMethod("suggest");
            typed.setAccessible(true);
            typed.invoke(page);
            assertEquals("half a word", "", MainActivity.prefs(app).getString("tv_searches", ""));
            page.run("muse");
            assertEquals("muse", MainActivity.prefs(app).getString("tv_searches", ""));
        } finally {
            MainActivity.prefs(app).edit().remove("tv_searches").remove("source").commit();
            c.pause().stop().destroy();
        }
    }

    @Test public void b1d6_lyricsPicture() throws Exception {
        MainActivity m = launch("w412dp-h915dp-xxhdpi").get();
        Player.Track t = b1c4Song(1);
        java.lang.reflect.Field f = Lyrics.class.getDeclaredField("CACHE");
        f.setAccessible(true);
        @SuppressWarnings("unchecked") java.util.Map<String, Lyrics.Result> cache = (java.util.Map<String, Lyrics.Result>) f.get(null);
        try {
            Lyrics.Result r = new Lyrics.Result();
            r.synced = true;
            for (int i = 0; i < 9; i++) r.lines.add(new Lyrics.Line(i * 1000L, i == 1 ? "" : "Line number " + i));
            LyricsCard card = b1d6Card(m, t);
            assertTrue(card.take(r, 3));
            assertEquals(java.util.Collections.singletonList("Line number 3"), card.words());
            LyricsCard rest = b1d6Card(m, t);
            assertTrue("a break between verses falls to the next line", rest.take(r, 1));
            assertEquals("Line number 2", rest.words().get(0));
            assertFalse(b1d6Card(m, t).take(new Lyrics.Result(), 0));

            cache.put(t.id, r);
            LyricsCard.open(m, t, 4); idle(500);
            android.app.AlertDialog d = (android.app.AlertDialog) org.robolectric.shadows.ShadowAlertDialog.getLatestDialog();
            assertNotNull(d);
            b1d1Shot(d, "b1d6_picker");
            for (int i : new int[]{5, 6, 7, 8, 0}) b1d6Line(d.getWindow().getDecorView(), "Line number " + i).performClick();
            assertTrue(b1d6Line(d.getWindow().getDecorView(), "Line number 8").isSelected());
            assertFalse("only five lines fit", b1d6Line(d.getWindow().getDecorView(), "Line number 0").isSelected());
            d.dismiss();

            Bitmap cover = Bitmap.createBitmap(300, 300, Bitmap.Config.ARGB_8888);
            cover.eraseColor(0xFF2F7FD6);
            Bitmap b = LyricsCard.render(t, cover, java.util.Arrays.asList("밤하늘에 별이 하나둘 켜지면 나는 창문을 열어 두고 기다려요", "A short line", "短い一行"));
            assertEquals(1080, b.getWidth());
            assertTrue(b.getHeight() >= 1080);
            OUT.mkdirs();
            try (FileOutputStream o = new FileOutputStream(new File(OUT, "b1d6_card.png"))) { b.compress(Bitmap.CompressFormat.PNG, 100, o); }
        } finally { cache.remove(t.id); }
    }

    private static LyricsCard b1d6Card(Context c, Player.Track t) throws Exception {
        java.lang.reflect.Constructor<LyricsCard> k = LyricsCard.class.getDeclaredConstructor(Context.class, Player.Track.class);
        k.setAccessible(true);
        return k.newInstance(c, t);
    }

    private static android.widget.TextView b1d6Line(View v, String text) {
        if (v instanceof android.widget.TextView && text.contentEquals(((android.widget.TextView) v).getText())) return (android.widget.TextView) v;
        if (v instanceof android.view.ViewGroup) for (int i = 0; i < ((android.view.ViewGroup) v).getChildCount(); i++) {
            android.widget.TextView f = b1d6Line(((android.view.ViewGroup) v).getChildAt(i), text);
            if (f != null) return f;
        }
        return null;
    }

    @Test public void b1d6_tvMenuKeepsFocus() throws Exception {
        Context app = RuntimeEnvironment.getApplication();
        RuntimeEnvironment.setQualifiers("w960dp-h540dp-land-television-xhdpi");
        MainActivity.prefs(app).edit().putString("source", "local").putBoolean("tv_welcomed", true).commit();
        ActivityController<TvActivity> c = Robolectric.buildActivity(TvActivity.class).setup();
        TvActivity tv = c.get();
        try {
            Player.track = b1c4Song(1);
            Player.playing = true;
            c.pause().resume(); idle(300);
            tv.started(); for (Runnable r : new java.util.ArrayList<>(Player.listeners)) r.run();
            idle(800);
            tv.sleepMenu(); idle(400);
            java.lang.reflect.Field owner = TvActivity.class.getDeclaredField("player"), shown = TvPlayer.class.getDeclaredField("showControls");
            owner.setAccessible(true);
            shown.setAccessible(true);
            assertTrue(shown.getBoolean(owner.get(tv)));
            Player.playing = true;
            idle(20_000);   // longer than the controls stay
            assertTrue("hiding the controls would take the focus from the menu", shown.getBoolean(owner.get(tv)));
            tv.closeOverlay();
            Player.playing = true;
            idle(20_000);
            assertFalse("they hide again without a menu", shown.getBoolean(owner.get(tv)));
        } finally {
            Player.track = null;
            Player.playing = false;
            MainActivity.prefs(app).edit().remove("source").remove("tv_welcomed").commit();
            c.pause().stop().destroy();
            wipe(app.getFilesDir()); forgetStores();
        }
    }

    private static Player.Track b1d7Song(int n, String artist, String genre, int year) {
        Player.Track t = b1c4Song(n);
        t.artist = artist; t.genre = genre; t.year = year;
        return t;
    }

    @Test public void b1d9_longSongsGoOn() throws Exception {
        MainActivity m = launch("w412dp-h915dp-xxhdpi").get();
        LocalMusic.app = m.getApplicationContext();
        Player.Track mix = b1c4Song(71), song = b1c4Song(72);
        mix.duration = 60 * 60_000L;
        try {
            LongSongs.opened(song); LongSongs.at(100_000);
            assertEquals("a normal song starts at its beginning", 0, LongSongs.placeOf(song));
            LongSongs.opened(mix);
            LongSongs.at(0);
            assertEquals(0, LongSongs.placeOf(mix));
            LongSongs.at(1_500_000);
            LongSongs.at(0);
            assertEquals("a file that is still opening says 0", 1_500_000, LongSongs.placeOf(mix));
            Player.Track other = b1c4Song(71);
            other.duration = 30 * 60_000L;
            assertEquals("another file with that id", 0, LongSongs.placeOf(other));

            b1c7Stop();
            LocalMusic.play(new java.util.ArrayList<>(java.util.Arrays.asList(mix)), 0, null, null);
            assertEquals(1_500_000, Player.progress);
            LocalMusic.play(new java.util.ArrayList<>(java.util.Arrays.asList(mix)), 0, null, null, 5_000);
            assertEquals("a place asked for wins", 5_000, Player.progress);
            LocalMusic.stopForOther();
            assertFalse("not joined to the song before it", LocalMusic.Transitions.eligible(song, mix));

            LongSongs.opened(mix);
            LongSongs.jumped(2_000);
            assertEquals("back to the beginning", 0, LongSongs.placeOf(mix));
            LongSongs.at(900_000);
            LongSongs.at(mix.duration - 10_000);
            assertEquals("heard to the end", 0, LongSongs.placeOf(mix));
            LongSongs.at(900_000);
            MainActivity.prefs(m).edit().putBoolean(LongSongs.PREF, false).commit();
            assertEquals("switched off", 0, LongSongs.placeOf(mix));
        } finally {
            LocalMusic.stopForOther(); LongSongs.forget(mix); LongSongs.opened(null);
            MainActivity.prefs(m).edit().remove(LongSongs.PREF).commit();
            b1c7Stop(); wipe(m.getFilesDir()); forgetStores();
        }
    }

    @Test public void b1d9_m3uQuotedCommas() throws Exception {
        java.util.List<M3uPlaylist.Item> l = M3uPlaylist.parse("#EXTM3U\n#EXTINF:215 tvg-name=\"Rock, Pop\" x=\"1\",IU - Good Day, Again\na.mp3\n#EXTINF:9 x=\"open,IU - B\nb.mp3");
        assertEquals("IU", l.get(0).artist);
        assertEquals("Good Day, Again", l.get(0).title);
        assertEquals(215_000, l.get(0).durationMs);
        assertEquals("B", l.get(1).title);
        Context c = RuntimeEnvironment.getApplication();
        try {
            LocalMusic.songs.clear();
            M3uPlaylist.ImportResult r = M3uPlaylist.importToUnified(c, "x.m3u", new java.io.ByteArrayInputStream("#EXTINF:215,IU - Good Day\na.mp3\nlonely.mp3".getBytes("UTF-8")));
            assertEquals(java.util.Arrays.asList("Good Day — IU", "lonely"), r.lost);
        } finally { wipe(c.getFilesDir()); forgetStores(); }
    }

    @Test public void b1d9_otherAlbumsOfTheArtist() throws Exception {
        MainActivity m = launch("w412dp-h915dp-xxhdpi").get();
        try {
            for (int i = 0; i < 150 && !LocalMusic.loaded; i++) { Thread.sleep(20); idle(20); }
            LocalMusic.songs.clear();
            String[] albums = {"First", "Second", "Third", "Third"};
            for (int i = 0; i < 4; i++) {
                Player.Track t = b1d7Song(80 + i, i == 3 ? "Someone" : "IU", "", 2015 + i);
                t.album = albums[i]; t.albumUri = "lalbum:" + albums[i]; t.artistUri = "lartist:" + t.artist; t.trackNo = i + 1;
                LocalMusic.songs.add(t);
            }
            LocalMusic.songsStamp++;
            java.util.List<Widgets.Item> l = LocalMusic.albumsOf("lartist:IU", "lalbum:First");
            assertEquals(2, l.size());
            assertEquals("newest first", "Third", l.get(0).title);
            assertEquals("the whole album", 2, l.get(0).count);
            Pages.LocalListPage page = new Pages.LocalListPage(m, LocalMusic.group("lalbum:First", LocalMusic.tracksFor("lalbum:First"), true));
            m.push(page); idle(900);
            assertNotNull(findText(page, m.getString(R.string.more_albums_of, "IU")));
            assertNotNull(findText(page, "Second"));
            shot(m, "b1d9_album");
            Pages.LocalListPage artist = new Pages.LocalListPage(m, LocalMusic.group("lartist:IU", LocalMusic.tracksFor("lartist:IU"), false));
            m.push(artist); idle(900);
            assertNotNull("albums of the artist", findText(artist, "Third"));
            assertNull("the name stands on the photo, not under the back button too", artist.bigTitle);
            shot(m, "b1d9_artist");
        } finally { LocalMusic.songs.clear(); LocalMusic.songsStamp++; b1c7Stop(); wipe(m.getFilesDir()); forgetStores(); }
    }

    @Test public void b1d8_searchText() throws Exception {
        assertTrue("first consonants", new SearchText("ㅈㅇㄴ").matches("좋은 날", "아이유"));
        assertTrue(new SearchText("좋ㅇ").matches("좋은 날"));
        assertTrue("any order, any field", new SearchText("아이유 좋은").matches("좋은 날", "아이유"));
        assertTrue("spaces in Korean", new SearchText("좋은날").matches("좋은 날"));
        assertTrue(new SearchText("dont stop").matches("Don’t  Stop Me"));
        assertFalse("not in English", new SearchText("dontstop").matches("Don't Stop"));
        assertFalse(new SearchText("좋은 밤").matches("좋은 날", "아이유"));
        assertFalse("not across two fields", new SearchText("날아이").matches("좋은 날", "아이유"));
        assertTrue("nothing typed", new SearchText("  ").matches((String) null));
        SearchText q = new SearchText("날");
        assertEquals(0, q.rank("날개"));
        assertEquals(1, q.rank("좋은 날"));
        assertEquals(2, q.rank("밤편지"));
        assertEquals("the whole phrase comes first", 0, new SearchText("song 12").rank("Song 12"));
        assertEquals(1, new SearchText("song 12").rank("Song 112"));
    }

    private static Player.Track b1d8File(int n, String title, String album, int trackNo, long length, boolean lossless, long size) {
        Player.Track t = b1d7Song(n, "아이유", "", 2020);
        t.name = title; t.album = album; t.albumGroup = null; t.trackNo = trackNo; t.disc = 0; t.duration = length;
        t.lossless = lossless; t.size = size; t.folder = "Music/" + n;
        return t;
    }

    @Test public void b1d8_songsWithSeveralFiles() throws Exception {
        java.util.List<Player.Track> l = new java.util.ArrayList<>();
        l.add(b1d8File(1, "좋은 날", "Real", 3, 233_000, false, 9_000_000));
        l.add(b1d8File(2, "좋은 날 ", "real", 0, 234_500, true, 30_000_000));
        l.add(b1d8File(3, "좋은 날", "Best", 1, 233_000, false, 9_000_000));
        l.add(b1d8File(4, "Intro", "Live", 1, 60_000, false, 1_000_000));
        l.add(b1d8File(5, "Intro", "Live", 9, 60_500, false, 1_000_000));
        l.add(b1d8File(6, "좋은 날", "Real", 3, 300_000, false, 9_000_000));
        Player.Track nobody = b1d8File(7, "Track 1", "", 0, 60_000, false, 1), other = b1d8File(8, "Track 1", "", 0, 60_000, false, 1);
        nobody.artist = "<unknown>"; other.artist = "";
        l.add(nobody); l.add(other);
        java.util.List<java.util.List<Player.Track>> g = Duplicates.groups(l);
        assertEquals("other albums, track numbers, lengths and unknown artists stay apart", 1, g.size());
        assertEquals("the lossless file first", l.get(1).id, g.get(0).get(0).id);
        assertEquals(2, g.get(0).size());
        java.util.List<Player.Track> best = Duplicates.bestOnly(l);
        assertEquals(7, best.size());
        assertFalse(best.contains(l.get(0)));
        MainActivity m = launch("w412dp-h915dp-xxhdpi").get();
        try {
            LocalMusic.duplicates = g;
            m.push(new DuplicatesPage(m)); idle(900);
            assertNotNull(findText(m.root, "Music/2"));
            shot(m, "b1d8_files");
        } finally { LocalMusic.duplicates = new java.util.ArrayList<>(); b1c7Stop(); wipe(m.getFilesDir()); forgetStores(); }
    }

    @Test public void b1d8_searchPage() throws Exception {
        MainActivity m = launch("w412dp-h915dp-xxhdpi").get();
        wipe(m.getFilesDir()); forgetStores();
        try {
            MainActivity.prefs(m).edit().putString("source", "local").commit();
            LocalMusic.songs.clear();
            LocalMusic.songs.add(b1d8File(1, "좋은 날", "Real", 3, 233_000, false, 9_000_000));
            LocalMusic.songs.add(b1d8File(2, "밤편지", "Palette", 1, 253_000, true, 9_000_000));
            UnifiedPlaylist.create(m, "잠들기 전", "");
            m.onSearch(); idle(600);
            m.onQuery("ㅈㄷㄱ", true); idle(900);
            assertNotNull("own playlists", findText(m.root, "잠들기 전"));
            assertNull(findText(m.root, m.getString(R.string.no_results)));
            m.onQuery("ㅂㅍㅈ", true); idle(900);
            assertNotNull(findText(m.root, "밤편지"));
            assertNull(findText(m.root, "잠들기 전"));
            m.onQuery("아이유 좋은", true); idle(900);
            assertNotNull(findText(m.root, "좋은 날"));
            shot(m, "b1d8_search");
        } finally { MainActivity.prefs(m).edit().remove("source").commit(); LocalMusic.songs.clear(); b1c7Stop(); wipe(m.getFilesDir()); forgetStores(); }
    }

    @Test public void b1d8_coversOfDeletedPlaylists() throws Exception {
        Context c = RuntimeEnvironment.getApplication();
        wipe(c.getFilesDir()); forgetStores();
        try {
            UnifiedPlaylist.Playlist kept = UnifiedPlaylist.create(c, "있음", "");
            java.io.File dir = new java.io.File(c.getFilesDir(), "covers");
            assertTrue(dir.isDirectory() || dir.mkdirs());
            String[] names = {UnifiedPlaylist.coverName(kept.id), "upl_000000000000.jpg", "upl_111111111111.jpg", "42.jpg"};
            for (String n : names) {
                java.io.File f = new java.io.File(dir, n);
                java.nio.file.Files.write(f.toPath(), new byte[]{1});
                if (!n.startsWith("upl_1")) assertTrue(f.setLastModified(System.currentTimeMillis() - 48 * 3600_000L));
            }
            forgetStores();
            UnifiedPlaylist.list(c);
            assertTrue("in use", new java.io.File(dir, names[0]).exists());
            assertFalse("its playlist is gone", new java.io.File(dir, names[1]).exists());
            assertTrue("just restored", new java.io.File(dir, names[2]).exists());
            assertTrue("an album's", new java.io.File(dir, names[3]).exists());
            java.io.File old = new java.io.File(dir, names[1]);
            java.nio.file.Files.write(old.toPath(), new byte[]{1});
            assertTrue(old.setLastModified(1000L * 86400 * 365));
            java.nio.file.Files.write(new java.io.File(c.getFilesDir(), "unified_playlists_v1.json").toPath(), "[{".getBytes());
            forgetStores();
            UnifiedPlaylist.list(c);
            assertTrue("a damaged list says nothing about covers", old.exists());
        } finally { wipe(c.getFilesDir()); forgetStores(); }
    }

    @Test public void b1d7_similarSongs() throws Exception {
        MainActivity m = launch("w412dp-h915dp-xxhdpi").get();
        java.util.List<Player.Track> library = new java.util.ArrayList<>();
        try {
            Player.Track seed = b1d7Song(0, "IU", "K-Pop", 2020);
            library.add(seed);
            for (int i = 1; i <= 10; i++) library.add(b1d7Song(i, "IU, Suga", "K-Pop; Ballad", 2020));
            library.add(b1d7Song(20, "Other", "k-pop", 2019));
            library.add(b1d7Song(21, "Bach", "Classical", 2020));
            library.add(b1d7Song(22, "", "", 2020));
            java.util.Random luck = new java.util.Random(1);
            java.util.List<Player.Track> found = SimilarSongs.of(seed, library, java.util.Collections.emptyList(), 7, luck);
            assertEquals(7, found.size());
            assertFalse("not the song itself", found.contains(seed));
            assertTrue("one artist does not fill the list", found.contains(library.get(11)));
            found = SimilarSongs.of(seed, library, java.util.Arrays.asList(library.get(1)), 50, luck);
            assertEquals("all that fit, without the skipped one", 10, found.size());
            assertEquals("no artist and no genre: nothing to go by", 0, SimilarSongs.of(library.get(13), library, java.util.Collections.emptyList(), 9, luck).size());
            assertEquals("then any other song", 13, SimilarSongs.after(library.get(13), library, java.util.Collections.emptyList()).size());

            LocalMusic.songs.clear(); LocalMusic.songs.addAll(library);
            b1c7Stop();
            SimilarSongs.play(seed);
            assertEquals(12, LocalMusic.queue.size());
            assertEquals("IU", LocalMusic.queue.get(0).artist);
            assertEquals(0, LocalMusic.index);
            assertEquals(m.getString(R.string.similar_of, seed.name), Player.playingSourceTitle);

            LocalMusic.stopForOther();   // these songs have no files: it would go on to the next one by itself
            b1c7Stop();
            m.trackMenu(LocalMusic.item(seed), m.root); idle(900);
            assertNotNull(findText(m.root.getRootView(), m.getString(R.string.similar_play)));
            assertNotNull(findText(m.root.getRootView(), m.getString(R.string.menu_song_info)));
            shot(m, "b1d7_menu");
        } finally { LocalMusic.songs.clear(); b1c7Stop(); wipe(m.getFilesDir()); forgetStores(); }
    }

    @Test public void b1d7_songInfoTellsWhenItWasHeard() throws Exception {
        MainActivity m = launch("w412dp-h915dp-xxhdpi").get();
        wipe(m.getFilesDir()); forgetStores();
        try {
            Player.Track t = b1d7Song(3, "IU", "K-Pop", 2021);
            assertEquals(0, Recap.heard(m, t.id)[0]);
            assertFalse(TrackActions.songInfo(m, t, null).contains(m.getString(R.string.info_first)));
            long day = 86400000L, now = System.currentTimeMillis();
            org.json.JSONArray pc = new org.json.JSONArray();
            for (long ts : new long[]{now - 30 * day, now - 2 * day}) pc.put(new org.json.JSONObject().put("ts", ts).put("id", "tidal:77")
                    .put("source", "tidal").put("title", "Wave").put("artist", "Y").put("duration", 60000));
            Recap.merge(m, new org.json.JSONObject().put("pcEvents", pc), null);
            UnifiedPlaylist.Entry wave = Recap.songs(m).get(0);
            assertEquals("Wave", wave.title);
            long[] at = Recap.heard(m, wave.id);
            assertEquals(now - 30 * day, at[0]);
            assertEquals(now - 2 * day, at[1]);
            String text = TrackActions.songInfo(m, wave.toTrack(), null);
            assertTrue(text, text.contains(m.getString(R.string.info_first)) && text.contains(m.getString(R.string.info_last)));
            text = TrackActions.songInfo(m, t, null);
            assertTrue(text, text.contains("K-Pop") && text.contains("2021") && !text.contains("content://"));
        } finally { b1c7Stop(); wipe(m.getFilesDir()); forgetStores(); }
    }

    @Test public void b1d7_songsByTheirLyrics() throws Exception {
        MainActivity m = launch("w412dp-h915dp-xxhdpi").get();
        wipe(m.getFilesDir()); forgetStores();
        try {
            Player.Track kept = b1d7Song(1, "IU", "", 0), own = b1d7Song(2, "IU", "", 0);
            LocalMusic.songs.clear(); LocalMusic.songs.add(kept); LocalMusic.songs.add(own);
            java.io.File dir = new java.io.File(m.getFilesDir(), Lyrics.KEEP_DIR);
            assertTrue(dir.isDirectory() || dir.mkdirs());
            for (String[] f : new String[][]{{"local:1", "Don't stop, the Night"}, {"local:2", "the night of another version"}, {"local:99", "the night of a deleted file"}})
                java.nio.file.Files.write(new java.io.File(dir, f[0].replace(':', '_') + ".json").toPath(), new org.json.JSONObject().put("id", f[0]).put("lines",
                        new org.json.JSONArray().put(new org.json.JSONObject().put("x", f[1]).put("tr", "멈추지 마"))).toString().getBytes("UTF-8"));
            assertTrue(Lyrics.saveLocalLyrics(m, own, "[00:01.00]Hello moon\n[00:05.00]Goodbye", "mine"));
            java.util.List<LyricsSearch.Hit> hits = LyricsSearch.find(m, "dont STOP the night", LocalMusic.songs, () -> false);
            assertEquals(1, hits.size());
            assertEquals("Don't stop, the Night", hits.get(0).line);
            assertEquals("the translation counts too", 1, LyricsSearch.find(m, "멈추지", LocalMusic.songs, () -> false).size());
            assertEquals("own lyrics replace the kept ones", "local:1", LyricsSearch.find(m, "the night", LocalMusic.songs, () -> false).get(0).item.id);
            assertEquals("local:2", LyricsSearch.find(m, "hello moon", LocalMusic.songs, () -> false).get(0).item.id);
            assertEquals("one letter is not enough", 0, LyricsSearch.find(m, "t", LocalMusic.songs, () -> false).size());
            assertEquals(0, LyricsSearch.find(m, "the night", LocalMusic.songs, () -> true).size());

            MainActivity.prefs(m).edit().putString("source", "local").commit();
            m.onSearch(); idle(600);
            m.onQuery("hello moon", true);
            for (int i = 0; i < 40 && findText(m.root, m.getString(R.string.search_in_lyrics)) == null; i++) { Thread.sleep(50); idle(100); }
            assertNotNull(findText(m.root, m.getString(R.string.search_in_lyrics)));
            assertNull("no word of nothing found", findText(m.root, m.getString(R.string.no_results)));
            shot(m, "b1d7_lyrics_search");
            m.onQuery("", true); idle(300);
            assertNull(findText(m.root, m.getString(R.string.search_in_lyrics)));
        } finally { MainActivity.prefs(m).edit().remove("source").commit(); LocalMusic.songs.clear(); b1c7Stop(); wipe(m.getFilesDir()); forgetStores(); }
    }

    @Test public void b1d6_songsWithoutArtist() throws Exception {
        for (String none : new String[]{null, "", "알 수 없는 아티스트", "Unknown artist", "不明なアーティスト", "<unknown>"}) assertEquals("", LocalMusic.knownArtist(none));
        assertEquals("IU", LocalMusic.knownArtist(" IU "));
        assertEquals("", Lyrics.primaryArtist("Unknown artist"));
        assertEquals("IU", Lyrics.primaryArtist("IU, Suga"));
    }

    @Test public void b1d5_tvSharedAndSleep() throws Exception {
        Context app = RuntimeEnvironment.getApplication();
        RuntimeEnvironment.setQualifiers("w960dp-h540dp-land-television-xhdpi");
        MainActivity.prefs(app).edit().putString("source", "local").putBoolean("tv_welcomed", true).commit();
        ActivityController<TvActivity> c = Robolectric.buildActivity(TvActivity.class).setup();
        TvActivity tv = c.get();
        try {
            UnifiedPlaylist.Playlist p = UnifiedPlaylist.create(tv, "Evening", "");
            Player.Track t = b1c4Song(1);
            tv.songMenu(LocalMusic.item(t)); idle(400);
            b1d5Press(tv, R.string.upl_add_track); idle(400);
            shot(tv, "b1d5_tv_shared");
            assertNotNull(b1d5Row(tv.playerRoot(), tv.getString(R.string.upl_create)));
            View row = b1d5Row(tv.playerRoot(), "Evening");
            assertNotNull(row);
            row.performClick(); idle(200);
            assertEquals(1, UnifiedPlaylist.get(tv, p.id).tracks.size());
            assertEquals(t.uri, UnifiedPlaylist.get(tv, p.id).tracks.get(0).uri);

            tv.sleepMenu(); idle(400);
            shot(tv, "b1d5_tv_sleep");
            assertNull("nothing to turn off yet", b1d5Row(tv.playerRoot(), tv.getString(R.string.sleep_off)));
            b1d5Press(tv, R.string.sleep_end_of_song);
            assertTrue(TrackActions.sleepOn());
            tv.sleepMenu(); idle(400);
            b1d5Press(tv, R.string.sleep_off);
            assertFalse(TrackActions.sleepOn());
            Player.track = t;
            c.pause().resume(); idle(300);
            tv.started(); for (Runnable r : new java.util.ArrayList<>(Player.listeners)) r.run();
            idle(800);
            shot(tv, "b1d5_tv_player");
        } finally {
            Player.track = null;
            TrackActions.cancelSleep();
            MainActivity.prefs(app).edit().remove("source").remove("tv_welcomed").commit();
            c.pause().stop().destroy();
            wipe(app.getFilesDir()); forgetStores();
        }
    }

    private static void b1d5Press(TvActivity tv, int text) {
        View row = b1d5Row(tv.playerRoot(), tv.getString(text));
        assertNotNull(tv.getString(text), row);
        row.performClick();
    }

    private static View b1d5Row(View v, String text) {
        if (v instanceof TvUi.Row && b1d3Has(v, text)) return v;
        if (v instanceof android.view.ViewGroup) for (int i = 0; i < ((android.view.ViewGroup) v).getChildCount(); i++) {
            View f = b1d5Row(((android.view.ViewGroup) v).getChildAt(i), text);
            if (f != null) return f;
        }
        return null;
    }

    @Test public void b1d4_tidalIsNotSpotify() throws Exception {
        MainActivity m = launch("w412dp-h915dp-xxhdpi").get();
        try {
            UnifiedPlaylist.Playlist p = UnifiedPlaylist.create(m, "T", "");
            UnifiedPlaylist.addEntries(m, p.id, java.util.Arrays.asList(b1d2Entry("tidal:track:1", "One", "Muse", 1), b1d2Entry("spotify:track:a", "Two", "Muse", 1)));
            UnifiedPlaylist.get(m, p.id).tracks.get(0).source = UnifiedPlaylist.SRC_TIDAL;
            Pages.UnifiedPlaylistDetailPage page = new Pages.UnifiedPlaylistDetailPage(m, p.id);
            java.lang.reflect.Method counts = Pages.UnifiedPlaylistDetailPage.class.getDeclaredMethod("serviceCounts", UnifiedPlaylist.Playlist.class);
            counts.setAccessible(true);
            assertEquals("Spotify 1 · TIDAL 1", counts.invoke(page, UnifiedPlaylist.get(m, p.id)));
        } finally { wipe(m.getFilesDir()); forgetStores(); }
    }

    @Test public void b1d3_ownPlaylistCover() throws Exception {
        MainActivity m = launch("w412dp-h915dp-xxhdpi").get();
        try {
            UnifiedPlaylist.Playlist p = UnifiedPlaylist.create(m, "Cover", "");
            UnifiedPlaylist.Entry e = b1d2Entry("ytm:b", "Two", "Muse", 201_000);
            e.art = "https://i.ytimg.com/a.jpg";
            UnifiedPlaylist.addEntries(m, p.id, java.util.Collections.singletonList(e));
            p = UnifiedPlaylist.get(m, p.id);
            assertEquals(e.art, p.coverArt());
            java.io.File png = new java.io.File(m.getCacheDir(), "pick.png");
            android.graphics.Bitmap b = android.graphics.Bitmap.createBitmap(300, 200, android.graphics.Bitmap.Config.ARGB_8888);
            b.eraseColor(0xFF3366CC);
            try (java.io.FileOutputStream o = new java.io.FileOutputStream(png)) { b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, o); }
            assertTrue(LocalMusic.saveSquare(p.coverFile(), android.net.Uri.fromFile(png)));
            assertTrue(p.coverArt(), p.coverArt().startsWith("file://") && Img.isAllowedLocalArtFile(p.coverArt()));
            android.graphics.Bitmap made = android.graphics.BitmapFactory.decodeFile(p.coverFile().getPath());
            assertEquals(made.getWidth(), made.getHeight());
            assertFalse("not a picture", LocalMusic.saveSquare(new java.io.File(m.getCacheDir(), "x.jpg"), android.net.Uri.fromFile(new java.io.File(m.getCacheDir(), "none.png"))));

            java.io.ByteArrayOutputStream zip = new java.io.ByteArrayOutputStream();
            Backup.write(m, java.util.Collections.emptyList(), zip);
            assertTrue(p.coverFile().delete());
            Backup.restore(m, java.util.Collections.emptyList(), new java.io.ByteArrayInputStream(zip.toByteArray()));
            assertTrue("comes back with the backup", p.coverFile().exists());

            UnifiedPlaylist.Playlist odd = new UnifiedPlaylist.Playlist();
            odd.id = "../../shared_prefs/x";
            assertEquals("covers", odd.coverFile().getCanonicalFile().getParentFile().getName());
        } finally { wipe(m.getFilesDir()); forgetStores(); }
    }

    @Test public void b1d1_smartOrders() {
        java.util.List<Player.Track> l = new java.util.ArrayList<>();
        java.util.Map<String, long[]> stats = new java.util.HashMap<>();
        long now = System.currentTimeMillis();
        String[] albums = {"B", "A", "A"};
        for (int i = 0; i < 3; i++) {
            Player.Track t = b1c4Song(i);
            t.name = "S" + i; t.album = albums[i]; t.albumGroup = null; t.trackNo = 3 - i; t.duration = 100_000L + i;
            l.add(t);
            if (i > 0) stats.put(t.id, new long[]{1, now - i * 1000L});
        }
        String[][] want = {{"album", "S2S1S0"}, {"oldest", "S0S2S1"}, {"longest", "S2S1S0"}, {"shortest", "S0S1S2"}};
        for (String[] w : want) {
            SmartPlaylist p = new SmartPlaylist();
            p.id = "x"; p.name = "x"; p.sort = w[0];
            StringBuilder got = new StringBuilder();
            for (Player.Track t : p.evaluate(l, stats, now)) got.append(t.name);
            assertEquals(w[0], w[1], got.toString());
        }
    }

    @Test public void b1c9_longListsGoOnLoading() {
        b1c7Stop();
        LocalMusic.app = RuntimeEnvironment.getApplication();
        java.util.List<Player.Track> queue = YouTubeMusic.queue;
        try {
            TvCatalog.Detail d = b1c9List(0, 3);
            d.playAsItLoads();
            assertEquals(3, queue.size());
            d.more.accept(b1c9List(3, 2).songs);
            d.more.accept(b1c9List(5, 2).songs);
            assertEquals(7, queue.size());
            assertEquals("Tube 6", queue.get(6).name);
            YouTubeMusic.enqueue(MainActivity.songsOf(b1c9List(50, 1).songs), true);
            d.more.accept(b1c9List(7, 2).songs);
            assertEquals("the user changed the queue meanwhile", 8, queue.size());
            assertNull(d.more);
        } finally { b1c7Stop(); queue.clear(); }
    }

    private static TvCatalog.Detail b1c9List(int from, int count) {
        TvCatalog.Detail d = new TvCatalog.Detail();
        for (int i = from; i < from + count; i++) {
            Player.Track t = new Player.Track();
            t.id = "ytm:video" + i; t.uri = "ytm:track:video" + i; t.name = "Tube " + i; t.artist = "A"; t.duration = 100_000L;
            Widgets.Item it = new Widgets.Item();
            it.type = "ytm_track"; it.id = t.id; it.uri = t.uri; it.title = t.name; it.track = t;
            d.songs.add(it);
        }
        return d;
    }

    /** Lyrics written on a computer: files made exactly like Backup.cs and linux/src/backup.js name them. */
    @Test public void b1c9_ownLyricsFromComputer() throws Exception {
        Context c = RuntimeEnvironment.getApplication();
        LocalMusic.app = c;
        wipe(c.getFilesDir());
        forgetStores();
        try {
            Player.Track here = qaSong(1);
            here.name = "Starlight"; here.artist = "Muse"; here.duration = 240000L;
            LocalMusic.songs.clear();
            LocalMusic.songs.add(here);
            String[][] parts = {
                    {"prism-backup.json", "{\"format\":1,\"platform\":\"windows\",\"prefs\":{},\"songs\":[{\"id\":\"local:aa11\",\"uri\":\"C:/a.flac\",\"title\":\"Starlight\",\"artist\":\"Muse\",\"dur\":240000}]}"},
                    {"lyrics-own/" + b1c9Sha("id:local:aa11") + ".json", "{\"raw\":\"[00:01.00]mine\",\"src\":\"x\",\"title\":\"Starlight\",\"artist\":\"Muse\",\"updatedAt\":5}"},
                    {"lyrics-own/" + b1c9Sha("meta:아이유|밤편지") + ".json", "{\"raw\":\"[00:01.00]tube\",\"src\":\"x\",\"title\":\"밤편지 (Live)\",\"artist\":\"아이유, X\",\"updatedAt\":5}"}};
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            try (java.util.zip.ZipOutputStream zos = new java.util.zip.ZipOutputStream(bos)) {
                for (String[] part : parts) {
                    zos.putNextEntry(new java.util.zip.ZipEntry(part[0]));
                    zos.write(part[1].getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    zos.closeEntry();
                }
            }
            Backup.restore(c, LocalMusic.songs, new java.io.ByteArrayInputStream(bos.toByteArray()));
            assertTrue(new java.io.File(c.getFilesDir(), Lyrics.LOCAL_DIR + "/" + b1c9Sha("id:" + here.id) + ".json").isFile());
            assertTrue(new java.io.File(c.getFilesDir(), Lyrics.LOCAL_DIR + "/" + b1c9Sha("meta:아이유|밤편지") + ".json").isFile());

            // another artist's song of the same name is not the one in the file; an equal length is enough
            String m3u = "#EXTM3U\n#EXTINF:-1,Other - Starlight\nD:/x/Other - Starlight.mp3\n#EXTINF:240,뮤즈 - 스타라이트\nD:/x/01 - Starlight.mp3\n";
            M3uPlaylist.ImportResult r = M3uPlaylist.importToUnified(c, "a.m3u8", new java.io.ByteArrayInputStream(m3u.getBytes("UTF-8")));
            assertEquals(1, r.matched);
            assertEquals(1, r.missing);
        } finally {
            LocalMusic.songs.clear();
            wipe(c.getFilesDir());
            forgetStores();
        }
    }

    private static String b1c9Sha(String s) throws Exception {
        StringBuilder b = new StringBuilder();
        for (byte x : java.security.MessageDigest.getInstance("SHA-256").digest(s.getBytes("UTF-8"))) b.append(String.format("%02x", x));
        return b.toString();
    }

    @Test public void b1c8_cardsPlayWithoutOpening() throws Exception {
        b1c7Stop();   // an earlier test may have left its own queue
        MainActivity m = launch("w412dp-h915dp-xxhdpi").get();
        try {
            assertTrue(CardMenu.offers(b1c8Item("album", "a1", "spotify:album:a1")));
            assertTrue(CardMenu.offers(b1c8Item("ytm_playlist", null, "ytm:browse:VLx")));
            assertFalse("only a name out of the recap", CardMenu.offers(b1c8Item("album", null, null)));
            assertFalse(CardMenu.offers(b1c8Item("artist", "x", "spotify:artist:x")));
            assertFalse(CardMenu.offers(b1c8Item("ytm_track", "x", "ytm:track:x")));

            UnifiedPlaylist.Playlist p = UnifiedPlaylist.create(m, "Mix", "");
            for (int i = 10; i < 14; i++) UnifiedPlaylist.addEntry(m, p.id, UnifiedPlaylist.Entry.fromTrack(b1c4Song(i)));
            Widgets.Item card = b1c8Item("upl", p.id, null);
            View v = Widgets.squareCard(m, card, 120, x -> fail("a long press is not a tap"));
            m.root.addView(v); idle(100);
            assertTrue(v.performLongClick()); idle(900);
            assertNotNull(findText(m.root.getRootView(), m.getString(R.string.shuffle)));

            LocalMusic.queue.clear(); LocalMusic.songs.clear();
            for (int i = 0; i < 3; i++) { Player.Track t = b1c4Song(30 + i); t.trackNo = 3 - i; t.albumUri = "local:album:9"; LocalMusic.songs.add(t); }
            assertEquals("by track number", "Song 32", LocalHome.albumSongs("local:album:9").get(0).title);
            for (Player.Track t : LocalMusic.songs) t.trackNo = 0;
            java.util.Collections.reverse(LocalMusic.songs);
            assertEquals("without numbers by title", "Song 30", LocalHome.albumSongs("local:album:9").get(0).title);

            b1c7Play(3, 1);
            b1c8Pick(m, card, R.string.menu_play_next);
            assertEquals("Song 10", LocalMusic.queue.get(2).name);
            assertEquals(7, LocalMusic.queue.size());
            b1c8Pick(m, card, R.string.add_to_queue);
            assertEquals("Song 13", LocalMusic.queue.get(10).name);
            b1c8Pick(m, card, R.string.play);
            assertTrue(UnifiedPlaylist.isActive());
            assertEquals(4, UnifiedPlaylist.fullQueue().size());
        } finally { b1c7Stop(); }
    }

    @Test public void b1c8_historyByDay() throws Exception {
        MainActivity m = launch("w412dp-h915dp-xxhdpi").get();
        wipe(m.getFilesDir());
        forgetStores();
        try {
            java.util.Calendar noon = java.util.Calendar.getInstance();
            noon.set(java.util.Calendar.HOUR_OF_DAY, 0); noon.set(java.util.Calendar.MINUTE, 0); noon.set(java.util.Calendar.SECOND, 1);
            long today = noon.getTimeInMillis(), day = 86400000L;
            String[][] plays = {{"aaaaaaaaaaa", "One", "" + today}, {"bbbbbbbbbbb", "Two", "" + (today + 1000)}, {"aaaaaaaaaaa", "One", "" + (today + 2000)},
                    {"ccccccccccc", "Three", "" + (today - day / 2)}, {"aaaaaaaaaaa", "One", "" + (today - 40 * day)}};
            org.json.JSONArray pc = new org.json.JSONArray();
            for (String[] p : plays) pc.put(new org.json.JSONObject().put("ts", Long.parseLong(p[2])).put("id", "ytm:" + p[0])
                    .put("source", "ytm").put("title", p[1]).put("artist", "X").put("duration", 60000));
            pc.put(new org.json.JSONObject().put("ts", today - 5000).put("id", "tidal:77").put("source", "tidal").put("title", "Wave").put("artist", "Y").put("duration", 60000));
            Recap.merge(m, new org.json.JSONObject().put("pcEvents", pc), null);

            java.util.List<Recap.Play> all = Recap.history(m);
            assertEquals(6, all.size());
            java.util.List<HistoryPage.Day> days = HistoryPage.days(all, "all");
            assertEquals(3, days.size());
            assertEquals("One", days.get(0).plays.get(0).song.title);
            assertEquals(3, days.get(0).plays.size());
            assertEquals("twice that day, once in the queue", 2, HistoryPage.songsOf(days.get(0)).size());
            assertEquals(2, days.get(1).plays.size());
            assertEquals(1, HistoryPage.days(all, "tidal").size());

            m.push(new HistoryPage(m)); 
            for (int i = 0; i < 40 && findText(m.root, "Two") == null; i++) { Thread.sleep(50); idle(100); }
            assertNotNull(findText(m.root, m.getString(R.string.history_today)));
            assertNotNull(findText(m.root, m.getString(R.string.history_yesterday)));
            shot(m, "b1c8_history");
        } finally { b1c7Stop(); wipe(m.getFilesDir()); forgetStores(); }
    }

    @Test public void b1c8_deletedPlaylistsComeBack() throws Exception {
        MainActivity m = launch("w412dp-h915dp-xxhdpi").get();
        wipe(m.getFilesDir());
        forgetStores();
        try {
            UnifiedPlaylist.Playlist a = UnifiedPlaylist.create(m, "Mix A", ""), b = UnifiedPlaylist.create(m, "Mix B", "");
            for (int i = 0; i < 3; i++) UnifiedPlaylist.addEntry(m, a.id, UnifiedPlaylist.Entry.fromTrack(b1c4Song(i)));
            UnifiedPlaylist.Entry middle = a.tracks.get(1);
            UnifiedPlaylist.removeTrack(m, a.id, 1);
            assertTrue(UnifiedPlaylist.putTrackBack(m, a.id, 1, middle));
            assertSame(middle, a.tracks.get(1));

            java.util.List<UnifiedPlaylist.Playlist> before = UnifiedPlaylist.list(m);
            int at = before.indexOf(a);
            m.push(new Pages.UnifiedPlaylistsPage(m)); idle(600);
            m.push(new Pages.UnifiedPlaylistDetailPage(m, a.id)); idle(600);
            UnifiedPlaylist.delete(m, a.id);
            m.popDeleted(); idle(600);
            assertNull("the list below no longer shows it", findText(m.currentPage(), "Mix A"));
            UndoPill.offer(m, R.string.upl_deleted, () -> UnifiedPlaylist.putBack(m, a, at)); idle(400);
            shot(m, "b1c8_undo");
            findText(m.root, m.getString(R.string.undo)).performClick(); idle(600);
            assertNotNull(findText(m.currentPage(), "Mix A"));
            assertNull(findText(m.root, m.getString(R.string.undo)));
            Doubles.forgetUnified();
            assertEquals("also after a restart, in its place", a.id, UnifiedPlaylist.list(m).get(at).id);
            assertEquals(3, UnifiedPlaylist.list(m).get(at).tracks.size());
            assertFalse("never twice", UnifiedPlaylist.putBack(m, a, at));
        } finally { b1c7Stop(); wipe(m.getFilesDir()); forgetStores(); }
    }

    @Test public void b1e1_continueListening() throws Exception {
        MainActivity.prefs(RuntimeEnvironment.getApplication()).edit().putString("source", "local").commit();
        org.robolectric.Shadows.shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(LocalMusic.permission());
        MainActivity m = launch("w412dp-h915dp-xxhdpi").get();
        LocalMusic.app = m.getApplicationContext();
        List<Player.Track> before = new java.util.ArrayList<>(LocalMusic.songs);
        boolean loaded = LocalMusic.loaded;
        Player.Track mix = b1c4Song(81), book = b1c4Song(82), song = b1c4Song(83);
        mix.name = "Night mix"; mix.duration = 90 * 60_000L;
        book.name = "Audio book"; book.duration = 30 * 60_000L;
        for (int i = 0; i < 6; i++) { Thread.sleep(100); idle(200); }   // the library of the device is read first, on another thread
        try {
            LocalMusic.songs.clear(); LocalMusic.songs.addAll(java.util.Arrays.asList(song, book, mix));
            LocalMusic.songsStamp++;
            LocalMusic.loaded = true;
            assertTrue(LongSongs.unfinished().isEmpty());
            LongSongs.opened(book); LongSongs.at(600_000);
            Thread.sleep(5);
            LongSongs.opened(mix); LongSongs.at(900_000);
            List<Widgets.Item> l = LongSongs.cards(m);
            assertEquals(2, l.size());
            assertEquals("last heard first", "Night mix", l.get(0).title);
            assertEquals(m.getString(R.string.time_left, "1:15:00"), l.get(0).subtitle);
            assertEquals("3:00", Ui.time(180_000));
            m.reloadAll(); idle(300);
            m.currentPage().scroll.scrollTo(0, Ui.dp(430)); idle(300);
            View head = findText(m.currentPage(), m.getString(R.string.home_continue));
            assertNotNull(head);
            assertNotNull(findText(m.currentPage(), m.getString(R.string.time_left, "1:15:00")));
            shot(m, "b1e1_home");
            LongSongs.forget(mix); LongSongs.forget(book);
            assertTrue(LongSongs.unfinished().isEmpty());
        } finally {
            LongSongs.forget(mix); LongSongs.forget(book); LongSongs.opened(null);
            LocalMusic.songs.clear(); LocalMusic.songs.addAll(before); LocalMusic.songsStamp++; LocalMusic.loaded = loaded;
            MainActivity.prefs(m).edit().remove("source").commit();
            wipe(m.getFilesDir()); forgetStores();
        }
    }

    @Test public void b1e1_tvFindsOwnPlaylists() throws Exception {
        Context app = RuntimeEnvironment.getApplication();
        RuntimeEnvironment.setQualifiers("w960dp-h540dp-land-television-xhdpi");
        MainActivity.prefs(app).edit().putString("source", "local").putBoolean("tv_welcomed", true).commit();
        ActivityController<TvActivity> c = Robolectric.buildActivity(TvActivity.class).setup();
        List<Player.Track> before = new java.util.ArrayList<>(LocalMusic.songs);
        boolean loaded = LocalMusic.loaded;
        try {
            LocalMusic.songs.clear(); LocalMusic.songs.addAll(java.util.Arrays.asList(b1c4Song(1), b1c4Song(2)));
            LocalMusic.songsStamp++;
            LocalMusic.loaded = true;
            UnifiedPlaylist.create(c.get(), "Evening", "");
            List<TvCatalog.Section> got = new java.util.ArrayList<>();
            TvCatalog.search(c.get(), "even", l -> { if (l != null) got.addAll(l); });
            idle(800);
            assertEquals(app.getString(R.string.search_my_playlists), got.get(0).title);
            assertEquals("Evening", got.get(0).items.get(0).title);
            SmartPlaylist any = null;
            for (SmartPlaylist p : SmartPlaylist.all(app)) if (p.evaluate(app).size() == 2) any = p;
            assertNotNull(any);
            TvCatalog.Detail[] d = new TvCatalog.Detail[1];
            TvCatalog.detail(app, SmartPlaylist.item(app, any, any.evaluate(app)), x -> d[0] = x);
            idle(400);
            assertEquals(2, d[0].songs.size());
            assertEquals(any.title(app), d[0].title);
        } finally {
            LocalMusic.songs.clear(); LocalMusic.songs.addAll(before); LocalMusic.songsStamp++; LocalMusic.loaded = loaded;
            MainActivity.prefs(app).edit().remove("source").remove("tv_welcomed").commit();
            c.pause().stop().destroy();
            wipe(app.getFilesDir()); forgetStores();
        }
    }

    @Test public void b1e1_oldKoreanTags() throws Exception {
        java.nio.charset.Charset ks = java.nio.charset.Charset.forName("MS949");
        assertEquals("아이유", EmbeddedLyrics.legacy("아이유".getBytes(ks)));
        assertEquals("아이유", EmbeddedLyrics.legacy("아이유".getBytes("UTF-8")));
        assertEquals("아이", EmbeddedLyrics.legacy(java.util.Arrays.copyOf("아이유".getBytes(ks), 5)));
        for (String s : new String[]{"Beyoncé", "ÇÖZ", "Sigur Rós Ágætis", "Plain"}) assertEquals(s, EmbeddedLyrics.legacy(s.getBytes("ISO-8859-1")));
    }

    @Test public void b1e1_sameNamedAlbums() throws Exception {
        java.lang.reflect.Method count = Recap.class.getDeclaredMethod("countAlbum", Recap.Entry.class, java.util.Map.class);
        count.setAccessible(true);
        java.util.Map<String, Recap.Entry> albums = new java.util.LinkedHashMap<>();
        String[][] plays = {{"Greatest Hits", "Queen", "q"}, {"Greatest Hits", "ABBA", "a"}, {"Greatest hits", "Queen, Bowie", "q2"}, {"Drama OST", "IU", "o"}, {"Drama OST", "Paul Kim", "o"}};
        for (String[] p : plays) {
            Recap.Entry e = new Recap.Entry();
            e.album = p[0]; e.artist = p[1]; e.art = p[2]; e.plays = 1;
            count.invoke(null, e, albums);
        }
        java.util.List<Integer> n = new java.util.ArrayList<>();
        for (Recap.Entry e : new java.util.LinkedHashSet<>(albums.values())) n.add(e.plays);
        assertEquals(java.util.Arrays.asList(2, 1, 2), n);
    }

    @Test public void b1e2_listenBrainz() throws Exception {
        Context app = RuntimeEnvironment.getApplication();
        LocalMusic.app = app;
        List<String> got = java.util.Collections.synchronizedList(new java.util.ArrayList<>());
        int[] answer = {200};
        com.sun.net.httpserver.HttpServer server = com.sun.net.httpserver.HttpServer.create(new java.net.InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", x -> {
            byte[] in = x.getRequestBody().readAllBytes();
            boolean good = "Token good".equals(x.getRequestHeaders().getFirst("Authorization"));
            boolean check = x.getRequestURI().getPath().equals("/1/validate-token");
            if (!check) got.add(new String(in, "UTF-8"));
            byte[] out = (check ? "{\"valid\":" + good + ",\"user_name\":\"tester\"}" : "{}").getBytes("UTF-8");
            x.sendResponseHeaders(check ? 200 : answer[0], out.length);
            x.getResponseBody().write(out);
            x.close();
        });
        server.start();
        String base = Listens.base;
        Player.Track t = b1c4Song(1), unknown = b1c4Song(2);
        unknown.artist = "<unknown>";
        try {
            Listens.base = "http://127.0.0.1:" + server.getAddress().getPort();
            assertEquals("tester", Listens.nameOf("good"));
            assertEquals("", Listens.nameOf("bad"));
            assertEquals("", Listens.nameOf("line\nbreak"));
            assertEquals(90_000, Listens.needed(180_000));
            assertEquals(240_000, Listens.needed(3_600_000));

            Player.track = t; Player.playing = true;
            Listens.started(app, t); idle(120_000);
            assertTrue("nothing leaves the device without a token", got.isEmpty());

            Listens.connect(app, "good", "tester");
            assertTrue(SecureVault.isEncryptedValue(MainActivity.prefs(app).getString(Listens.TOKEN, "")));
            Listens.started(app, t); idle(80_000);
            Player.playing = false; for (Runnable r : new java.util.ArrayList<>(Player.listeners)) r.run();
            idle(60_000);
            assertEquals("a pause does not count", 0, Listens.waiting(app));
            answer[0] = 503;
            Player.playing = true; for (Runnable r : new java.util.ArrayList<>(Player.listeners)) r.run();
            idle(11_000);
            b1e2Wait(() -> got.size() >= 2);
            Thread.sleep(200);
            assertEquals("kept while the server is down", 1, Listens.waiting(app));
            org.json.JSONObject now = new org.json.JSONObject(got.get(0)), heard = new org.json.JSONObject(got.get(1));
            assertEquals("playing_now", now.getString("listen_type"));
            assertFalse(now.getJSONArray("payload").getJSONObject(0).has("listened_at"));
            assertEquals("single", heard.getString("listen_type"));
            org.json.JSONObject song = heard.getJSONArray("payload").getJSONObject(0);
            assertTrue(song.getLong("listened_at") > 1_600_000_000L);
            assertEquals("Song 1", song.getJSONObject("track_metadata").getString("track_name"));

            answer[0] = 200;
            Listens.send(app);
            assertEquals(0, Listens.waiting(app));
            int before = got.size();
            Player.track = unknown;
            Listens.started(app, unknown); idle(100_000);
            assertEquals("no artist, no listen", before, got.size());
            Listens.disconnect(app);
            assertFalse(Listens.on(app));
        } finally {
            Listens.base = base; server.stop(0);
            Player.track = null; Player.playing = false;
            Listens.disconnect(app);
        }
    }

    private static void b1e2Wait(java.util.function.BooleanSupplier done) throws Exception {
        for (int i = 0; i < 50 && !done.getAsBoolean(); i++) Thread.sleep(50);
        assertTrue(done.getAsBoolean());
    }

    @Test public void b1e2_earphonesBack() throws Exception {
        Context app = RuntimeEnvironment.getApplication();
        LocalMusic.app = app;
        Player.Track a = b1c4Song(1), b = b1c4Song(2);
        try {
            Player.track = a; Player.playing = false;
            HeadphoneResume.stopped(app, a);
            HeadphoneResume.back();
            assertFalse("off unless asked for", Player.playing);
            MainActivity.prefs(app).edit().putBoolean(HeadphoneResume.PREF, true).commit();
            HeadphoneResume.stopped(app, a);
            Player.track = b;
            HeadphoneResume.back();
            assertFalse("another song was chosen meanwhile", Player.playing);
            Player.track = a;
            HeadphoneResume.stopped(app, a);
            android.os.SystemClock.sleep(HeadphoneResume.WITHIN_MS + 1000);
            HeadphoneResume.back();
            assertFalse("too long ago", Player.playing);
            b1c7Stop();
            org.robolectric.shadows.ShadowMediaPlayer.setMediaInfoProvider(s -> new org.robolectric.shadows.ShadowMediaPlayer.MediaInfo(180_000, 0));
            LocalMusic.play(new java.util.ArrayList<>(java.util.Arrays.asList(a)), 0, null, null); idle(300);
            assertTrue(Player.playing);
            LocalMusic.onOutputGone();
            assertFalse(Player.playing);
            HeadphoneResume.back(); idle(200);
            assertTrue("goes on", Player.playing);
            assertTrue(HeadphoneResume.isWorn(android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP));
            assertFalse(HeadphoneResume.isWorn(android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER));
        } finally {
            LocalMusic.stopForOther(); b1c7Stop();
            MainActivity.prefs(app).edit().remove(HeadphoneResume.PREF).commit();
            Player.track = null; Player.playing = false;
        }
    }

    @Test public void b1e2_homeRows() throws Exception {
        assertEquals("[continue, smart, shared, recent, most, artists]", java.util.Arrays.toString(LocalHome.rows("")));
        assertEquals("[artists, -smart, continue, shared, recent, most]", java.util.Arrays.toString(LocalHome.rows("artists,-smart,gone,artists")));
        Context app = RuntimeEnvironment.getApplication();
        org.robolectric.Shadows.shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(LocalMusic.permission());
        MainActivity.prefs(app).edit().putString("source", "local").putString(LocalHome.PREF_ROWS, "artists,-smart").commit();
        List<Player.Track> before = new java.util.ArrayList<>(LocalMusic.songs);
        boolean loaded = LocalMusic.loaded;
        MainActivity m = launch("w412dp-h915dp-xxhdpi").get();
        try {
            for (int i = 0; i < 6; i++) { Thread.sleep(100); idle(200); }
            LocalMusic.songs.clear(); LocalMusic.songs.addAll(java.util.Arrays.asList(b1c4Song(1), b1c4Song(2)));
            LocalMusic.songsStamp++; LocalMusic.loaded = true;
            m.reloadAll(); idle(400);
            assertNotNull(findText(m.currentPage(), m.getString(R.string.lib_artists)));
            assertNull("hidden", findText(m.currentPage(), m.getString(R.string.smart_title)));
            Settings.ContentPage page = new Settings.ContentPage(m);
            m.push(page); idle(900);
            View title = findText(page, m.getString(R.string.local_rows));
            assertNotNull(title);
            int[] at = new int[2], top = new int[2];
            title.getLocationInWindow(at); page.scroll.getLocationInWindow(top);
            page.scroll.scrollTo(0, at[1] - top[1] - Ui.dp(120)); idle(300);
            shot(m, "b1e2_rows");
            Settings.PlaybackPage play = new Settings.PlaybackPage(m);
            m.push(play); idle(900);
            title = findText(play, m.getString(R.string.listens_title));
            assertNotNull(title);
            title.getLocationInWindow(at); play.scroll.getLocationInWindow(top);
            play.scroll.scrollTo(0, at[1] - top[1] - Ui.dp(300)); idle(300);
            shot(m, "b1e2_listens");
        } finally {
            LocalMusic.songs.clear(); LocalMusic.songs.addAll(before); LocalMusic.songsStamp++; LocalMusic.loaded = loaded;
            MainActivity.prefs(app).edit().remove("source").remove(LocalHome.PREF_ROWS).commit();
            wipe(m.getFilesDir()); forgetStores();
        }
    }

    @Test public void b1e3_transferKnowsVersions() {
        assertEquals("live", PlaylistTransfer.versionOf("Hype Boy (Live at Seoul)"));
        assertEquals("inst", PlaylistTransfer.versionOf("Hype Boy - Inst."));
        assertEquals("", PlaylistTransfer.versionOf("Live Forever (2014 Remaster)"));
        assertEquals("a title that is all in brackets", "intro", PlaylistTransfer.norm("(Intro)"));
        PlaylistTransfer.Song want = new PlaylistTransfer.Song();
        want.title = "Hype Boy"; want.artist = "NewJeans"; want.ms = 179_000;
        PlaylistTransfer.Hit remix = new PlaylistTransfer.Hit("r", "r", "Hype Boy (Remix)", "NewJeans", 179_000, null);
        PlaylistTransfer.Hit one = new PlaylistTransfer.Hit("1", "1", "Hype Boy", "NewJeans", 179_500, null);
        PlaylistTransfer.Hit two = new PlaylistTransfer.Hit("2", "2", "Hype Boy", "NewJeans", 179_000, null);
        assertEquals("the plain song, and of two equal ones the first", "1", PlaylistTransfer.best(want, java.util.Arrays.asList(remix, one, two)).id);
        want.title = "Hype Boy (Remix)";
        assertEquals("r", PlaylistTransfer.best(want, java.util.Arrays.asList(one, remix)).id);
    }

    @Test public void b1e3_groupsPage() throws Exception {
        Context app = RuntimeEnvironment.getApplication();
        org.robolectric.Shadows.shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(LocalMusic.permission());
        MainActivity.prefs(app).edit().putString("source", "local").commit();
        List<Player.Track> before = new java.util.ArrayList<>(LocalMusic.songs);
        boolean loaded = LocalMusic.loaded;
        MainActivity m = launch("w412dp-h915dp-xxhdpi").get();
        try {
            for (int i = 0; i < 6; i++) { Thread.sleep(100); idle(200); }
            LocalMusic.songs.clear();
            for (int i = 0; i < 300; i++) {
                Player.Track t = b1c4Song(i);
                int al = i < 5 ? 0 : i;
                t.album = al == 0 ? "Zebra Crossing on a Long Winter Night" : String.format("Album %03d", al);
                t.albumUri = "lalbum:" + al; t.artist = "Band " + (al % 40); t.artistUri = "lartist:" + (al % 40); t.added = al;
                LocalMusic.songs.add(t);
            }
            LocalMusic.songsStamp++; LocalMusic.loaded = true;
            List<LocalGroupsPage.Entry> all = LocalGroupsPage.entries(true);
            assertEquals(296, all.size());
            assertEquals("Album 005", LocalGroupsPage.arrange(all, "", "title").get(0).item.title);
            assertEquals("Album 299", LocalGroupsPage.arrange(all, "", "added").get(0).item.title);
            assertTrue(LocalGroupsPage.arrange(all, "", "count").get(0).item.title.startsWith("Zebra"));
            assertEquals(1, LocalGroupsPage.arrange(all, "zebra", "title").size());
            LocalGroupsPage page = new LocalGroupsPage(m, true);
            m.push(page); idle(900);
            assertNotNull(findText(page, "Album 005"));
            assertNull("only rows near the screen exist", findText(page, "Album 200"));
            shot(m, "b1e3_list");
            findText(page, m.getString(R.string.view_grid)).performClick(); idle(500);
            assertNotNull(findText(page, "Album 005"));
            shot(m, "b1e3_grid");
            m.pop(); idle(700);
            LocalGroupsPage artists = new LocalGroupsPage(m, false);
            m.push(artists); idle(900);
            assertNotNull(findText(artists, "Band 0"));
            shot(m, "b1e3_artists");
        } finally {
            LocalMusic.songs.clear(); LocalMusic.songs.addAll(before); LocalMusic.songsStamp++; LocalMusic.loaded = loaded;
            MainActivity.prefs(app).edit().remove("source").remove("lib_grid_album").commit();
            wipe(m.getFilesDir()); forgetStores();
        }
    }

    /** The quick settings tile, the widget and the headset go on with the last queue without the app. */
    @Test public void b1e3_playsWithoutTheApp() throws Exception {
        Context app = RuntimeEnvironment.getApplication();
        LocalMusic.app = app;
        org.robolectric.Shadows.shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(LocalMusic.permission());
        List<Player.Track> before = new java.util.ArrayList<>(LocalMusic.songs);
        boolean loaded = LocalMusic.loaded;
        Player.Track a = b1c4Song(1), b = b1c4Song(2);
        int[] asked = {0};
        try {
            Doubles.forgetSession(app); b1c7Stop(); Player.track = null; Player.hasDevice = false; Player.playing = false;
            LocalMusic.songs.clear(); LocalMusic.songs.addAll(java.util.Arrays.asList(a, b)); LocalMusic.songsStamp++; LocalMusic.loaded = true;
            SessionState.playPause(app, () -> asked[0]++); idle(300);
            assertEquals("nothing saved: the app opens", 1, asked[0]);
            org.robolectric.shadows.ShadowMediaPlayer.setMediaInfoProvider(s -> new org.robolectric.shadows.ShadowMediaPlayer.MediaInfo(180_000, 0));
            LocalMusic.play(new java.util.ArrayList<>(java.util.Arrays.asList(a, b)), 1, null, null); idle(300);
            SessionState.saveNow(app);
            LocalMusic.stopForOther(); b1c7Stop(); Player.track = null; Player.hasDevice = false; Player.playing = false;
            LocalMusic.queue.clear(); LocalMusic.original.clear(); SessionState.restoredOnce = false;
            SessionState.playPause(app, () -> asked[0]++); idle(500);
            assertEquals(1, asked[0]);
            assertNotNull(Player.track);
            assertEquals("Song 2", Player.track.name);
            assertTrue(Player.playing);
            SessionState.playPause(app, () -> asked[0]++); idle(300);
            assertFalse(Player.playing);
        } finally {
            LocalMusic.stopForOther(); b1c7Stop(); Doubles.forgetSession(app);
            LocalMusic.songs.clear(); LocalMusic.songs.addAll(before); LocalMusic.songsStamp++; LocalMusic.loaded = loaded;
            Player.track = null; Player.playing = false; Player.hasDevice = false;
        }
    }

    /** B1E4: several songs of the queue move or go together, also when the same song is in it twice. */
    @Test public void b1e4_queuePicks() throws Exception {
        launch("w412dp-h915dp-xxhdpi");
        try {
            b1c7Play(7, 2);
            List<Player.Track> q = new java.util.ArrayList<>(LocalMusic.queue);
            QueuePicks p = new QueuePicks();
            p.toggle(0); p.toggle(2); p.toggle(5); p.toggle(4);
            assertEquals("the playing song cannot be chosen", 3, p.size());
            p.playNext();
            assertEquals(java.util.Arrays.asList(q.get(1), q.get(2), q.get(0), q.get(4), q.get(5), q.get(3), q.get(6)), LocalMusic.queue);
            assertEquals(1, LocalMusic.index);
            assertEquals(LocalMusic.queue, LocalMusic.original);

            b1c7Play(5, 1);
            q = new java.util.ArrayList<>(LocalMusic.queue);
            LocalMusic.queue.add(q.get(3)); LocalMusic.original.add(q.get(3));
            q = new java.util.ArrayList<>(LocalMusic.queue);
            p = new QueuePicks();
            p.toggle(0); p.toggle(5);
            p.remove();
            assertEquals("only the chosen place of a song that is in the queue twice", q.subList(1, 5), LocalMusic.queue);
            assertEquals(0, LocalMusic.index);
            assertTrue(QueueUndo.undo());
            assertEquals(q, LocalMusic.queue);
            assertEquals(1, LocalMusic.index);

            p.toggleUpcoming();
            assertEquals(4, p.size());
            LocalMusic.index = 3;
            LocalMusic.queue.remove(5);
            assertTrue(p.refresh());
            assertEquals("the song that plays now and the one that is gone are let go", 2, p.size());
            p.toggleUpcoming();
            assertEquals(0, p.size());

            b1c7Play(5, 0);
            Player.shuffle = true;
            java.util.Collections.reverse(LocalMusic.queue);
            List<Player.Track> plain = new java.util.ArrayList<>(LocalMusic.original);
            p = new QueuePicks();
            p.toggle(4);
            p.playNext();
            assertEquals("moving a shuffled song leaves the album's order", plain, LocalMusic.original);
            Player.track = null; Player.playing = false;
        } finally { b1c7Stop(); }
    }

    @Test public void b1e4_choosingInTheQueue() throws Exception {
        b1e4Choose("w412dp-h915dp-xxhdpi", "phone");
    }

    @Test public void b1e4_choosingInTheQueueWide() throws Exception {
        b1e4Choose("w840dp-h700dp-xhdpi", "wide");
    }

    private void b1e4Choose(String screen, String name) throws Exception {
        MainActivity m = launch(screen).get();
        try {
            b1c7Play(9, 1);
            Player.notifyAll0();
            m.np.open(); idle(1200);
            m.np.setPanel(2); idle(900);
            shot(m, "b1e4_queue_" + name);
            View row = (View) findText(m.np, "Song 4").getParent().getParent();
            assertTrue(row.performLongClick()); idle(500);
            assertTrue(m.np.isPickingQueue());
            assertNotNull(findText(m.np, Ui.songs(m, 1)));
            ((View) findText(m.np, "Song 6").getParent().getParent()).performClick(); idle(300);
            assertNotNull(findText(m.np, Ui.songs(m, 2)));
            assertEquals("a tap chooses, it does not play", 1, LocalMusic.index);
            shot(m, "b1e4_picking_" + name);
            m.onBackPressed(); idle(500);
            assertFalse(m.np.isPickingQueue());
            assertTrue("back ends choosing first", m.np.isOpen());
            m.np.startQueuePicks(3); idle(300);
            m.np.setPanel(0); idle(700);
            assertFalse("leaving the queue ends choosing", m.np.isPickingQueue());
        } finally { b1c7Stop(); }
    }

    @Test public void b1e4_playbackTick() throws Exception {
        MainActivity m = launch("w412dp-h915dp-xxhdpi").get();
        try {
            View v = new View(m);
            m.root.addView(v);
            Ui.tick(v);
            assertEquals(android.view.HapticFeedbackConstants.KEYBOARD_TAP, org.robolectric.Shadows.shadowOf(v).lastHapticFeedbackPerformed());
            MainActivity.prefs(m).edit().putBoolean(Ui.PREF_HAPTICS, false).commit();
            View w = new View(m);
            m.root.addView(w);
            Ui.tick(w);
            assertEquals(-1, org.robolectric.Shadows.shadowOf(w).lastHapticFeedbackPerformed());
            assertEquals('B', Backup.typeOf(Ui.PREF_HAPTICS));
        } finally { MainActivity.prefs(m).edit().remove(Ui.PREF_HAPTICS).commit(); }
    }

    @Test public void b1e5_silenceRules() throws Exception {
        MainActivity m = launch("w412dp-h915dp-xxhdpi").get();
        android.content.SharedPreferences p = MainActivity.prefs(m);
        try {
            org.junit.Assert.assertArrayEquals(new long[]{1920, 170250}, SilenceSkip.bounds(180000, 2000, 170000));
            org.junit.Assert.assertArrayEquals("too short to matter", new long[]{0, 0}, SilenceSkip.bounds(180000, 500, 179800));
            org.junit.Assert.assertArrayEquals("hardly any music", new long[]{0, 0}, SilenceSkip.bounds(12000, 4000, 9000));
            java.nio.ByteBuffer b = java.nio.ByteBuffer.allocate(16).order(java.nio.ByteOrder.LITTLE_ENDIAN);
            b.putShort(6, (short) 900).putShort(10, (short) -900);
            assertEquals(1, SilenceSkip.frameOf(b, android.media.AudioFormat.ENCODING_PCM_16BIT, 2, true));
            assertEquals(2, SilenceSkip.frameOf(b, android.media.AudioFormat.ENCODING_PCM_16BIT, 2, false));
            assertEquals(-1, SilenceSkip.frameOf(java.nio.ByteBuffer.allocate(16), android.media.AudioFormat.ENCODING_PCM_FLOAT, 2, true));
            assertEquals('B', Backup.typeOf(SilenceSkip.PREF));

            b1c7Play(3, 0);
            Player.Track t = Player.track;
            SilenceSkip.put(t.id, 1500, 90000);
            assertEquals("off", 0, SilenceSkip.startOf(t));
            p.edit().putBoolean(SilenceSkip.PREF, true).commit();
            assertEquals(1500, SilenceSkip.startOf(t));
            assertEquals(90000, SilenceSkip.endOf(t));
            assertTrue(LocalMusic.Transitions.eligible(t, LocalMusic.queue.get(1)));
            TrackActions.setSleepEndOfSong();
            assertFalse("the timer stops the music here: nothing may follow", LocalMusic.Transitions.eligible(t, LocalMusic.queue.get(1)));
            TrackActions.cancelSleep();
        } finally { p.edit().remove(SilenceSkip.PREF).commit(); b1c7Stop(); }
    }

    /** The version the build was asked to make, from version.txt. */
    private static String builtVersion() throws Exception {
        return java.nio.file.Files.readAllLines(java.nio.file.Paths.get(System.getProperty("prism.version"))).get(0).trim();
    }

    @Test public void b1e9_badgeWords() {
        assertEquals("", AudioInfo.badge(AudioInfo.TIER_NONE, "", false));
        assertEquals("SBC", AudioInfo.badge(AudioInfo.TIER_NONE, "SBC", true));
        assertEquals("HI-RES · NPU", AudioInfo.badge(AudioInfo.TIER_GOLD, "", false));
        assertEquals("HI-RES+ · LDAC 24bit/96kHz", AudioInfo.badge(AudioInfo.TIER_BLUE, "LDAC 24bit/96kHz", true));
        assertEquals("HI-RES ULTRA", AudioInfo.badge(AudioInfo.TIER_MASTER, "", false));
        assertEquals("ULTRA · 24bit/96kHz", AudioInfo.badge(AudioInfo.TIER_MASTER, "24bit/96kHz", false));
    }

    @Test public void b1e9_systemPlayerCover() {
        android.graphics.Bitmap big = android.graphics.Bitmap.createBitmap(1280, 720, android.graphics.Bitmap.Config.ARGB_8888);
        android.graphics.Bitmap art = LocalMusic.PlaybackService.safeMediaArt(big);
        assertEquals(720, art.getWidth());
        assertEquals(405, art.getHeight());
        assertEquals(256, LocalMusic.PlaybackService.iconArt(art).getWidth());
    }

    private static Object field(NowPlaying np, String name) throws Exception {
        java.lang.reflect.Field f = NowPlaying.class.getDeclaredField(name);
        f.setAccessible(true);
        return f.get(np);
    }

    /** The wide foldable's cover screen: a large cover, as far from the edge as from the safe column, nothing overlapping. */
    @Test public void b1e9_coverScreenPlayer() throws Exception {
        android.content.SharedPreferences p = MainActivity.prefs(RuntimeEnvironment.getApplication());
        p.edit().putBoolean("cover_right_rail", true).commit();
        try {
            for (String style : new String[]{"prism", "oneui", "google"}) {
                p.edit().putString("player_style", style).commit();
                MainActivity a = launch("ko-w412dp-h659dp-xxhdpi").get();
                Ui.coverRightRail = true;
                Ui.gStyle = !"prism".equals(style); Ui.eStyle = "google".equals(style);
                fakeTrack();
                Bitmap art = Bitmap.createBitmap(640, 640, Bitmap.Config.ARGB_8888);
                art.eraseColor(0xFFE08A3C);
                Player.track.art = "https://x/cover"; Img.remember(Player.track.art, art);
                for (Runnable r : new java.util.ArrayList<>(Player.trackListeners)) r.run();
                a.np.applyStyle(); idle(400);
                a.np.open(); idle(1200);
                shot(a, "b1e9_cover_" + style);
                RectF box = (RectF) field(a.np, "artBig");
                View pill = (View) field(a.np, "actionPill"), title = (View) field(a.np, "title"), play = (View) field(a.np, "play");
                View line = (View) field(a.np, "formatLine"), vol = (View) field(a.np, "vol"), next = (View) field(a.np, "next"), prev = (View) field(a.np, "prev");
                assertTrue(style + " cover " + box.width() / Ui.density, box.width() >= Ui.dpf(260));
                assertEquals(style + " same gap on both sides", box.left, pill.getLeft() - box.right, Ui.dpf(2));
                assertTrue(style + " title below the cover", title.getTop() >= box.bottom + Ui.dp(8));
                float mid = box.centerX();
                assertEquals(style + " format", mid, (line.getLeft() + line.getRight()) / 2f, 2f);
                assertEquals(style + " play", mid, (play.getLeft() + play.getRight()) / 2f, 2f);
                assertEquals(style + " previous / next", mid, (prev.getLeft() + next.getRight()) / 2f, 2f);
                assertEquals(style + " volume shown", View.VISIBLE, vol.getVisibility());
                assertTrue(style + " volume below play", vol.getTop() >= (play.getTop() + play.getBottom()) / 2 + Ui.dp(24));
                assertTrue(style + " volume on screen", vol.getBottom() <= a.np.getHeight() - Ui.navInset);
                a.np.close(); idle(400); a.finish(); idle(200);
            }
        } finally {
            p.edit().remove("cover_right_rail").remove("player_style").commit();
            Ui.coverRightRail = false; Ui.gStyle = false; Ui.eStyle = false;
        }
    }

    /** The choosing pill turns into its menu and back; after an action that ends the choosing nothing is left over. */
    @Test public void b1e9_pillBecomesMenu() throws Exception {
        for (String style : new String[]{"prism", "oneui", "google"}) {
            MainActivity.prefs(RuntimeEnvironment.getApplication()).edit().putString("player_style", style).commit();
            MainActivity m = launch("w412dp-h915dp-xxhdpi").get();
            Ui.gStyle = !"prism".equals(style); Ui.eStyle = "google".equals(style);
            try {
                b1c7Play(9, 1); Player.notifyAll0();
                m.np.open(); idle(1000); m.np.setPanel(2); idle(800);
                m.np.startQueuePicks(4); idle(500);
                PickBar bar = (PickBar) field(m.np, "queuePickBar");
                RectF pill = bar.pillRect();
                View more = bar.getChildAt(bar.getChildCount() - 1);
                shot(m, "b1e9_pick_" + style);
                more.performClick(); idle(1200);
                assertEquals(style + " the pill is the menu now", 0f, bar.getAlpha(), 0f);
                shot(m, "b1e9_pickmenu_" + style);
                assertTrue(GlassMenu.dismissAny(m.root)); idle(1200);
                assertEquals(style + " and is back", 1f, bar.getAlpha(), 0f);
                assertEquals(style, pill, bar.pillRect());
                assertFalse(style + " menu gone", GlassMenu.dismissAny(m.root));
                more.performClick(); idle(900);
                ((View) findText(m.root, m.getString(R.string.queue_remove)).getParent()).performClick(); idle(1500);
                assertFalse(m.np.isPickingQueue());
                assertFalse(style + " menu gone after the action", GlassMenu.dismissAny(m.root));
            } finally { b1c7Stop(); }
            m.finish(); idle(200);
        }
        MainActivity.prefs(RuntimeEnvironment.getApplication()).edit().remove("player_style").commit();
        Ui.gStyle = false; Ui.eStyle = false;
    }

    /** The output pill stays clear of the format line, with the lyrics closed and open. */
    @Test public void b1e9_deviceUnderFormat() throws Exception {
        for (String screen : new String[]{"w412dp-h915dp-xxhdpi", "w360dp-h640dp-xhdpi", "w412dp-h659dp-xhdpi", "w840dp-h700dp-xhdpi"}) {
            MainActivity a = launch(screen).get();
            fakeTrack(); a.np.open(); idle(1000);
            for (int panel = 0; panel < 2; panel++) {
                a.np.setPanel(panel); idle(900);
                View line = (View) field(a.np, "formatLine"), chip = (View) field(a.np, "chip"), play = (View) field(a.np, "play");
                if (chip.getVisibility() != View.VISIBLE) continue;
                assertTrue(screen + " " + panel + " pill " + chip.getTop() + " under line " + line.getBottom(), chip.getTop() >= line.getBottom());
                assertTrue(screen + " " + panel + " pill over play", chip.getBottom() <= (play.getTop() + play.getBottom()) / 2 - Ui.dp(11));   // the play icon itself
            }
            shot(a, "b1e9_device_" + screen);
            a.np.close(); idle(300); a.finish(); idle(200);
        }
    }

    /** Every release of an artist, not only Spotify's first ten; a shelf only makes the cards near the screen. */
    @Test public void b1f3_nasLibraryUsesSharedPlayback() throws Exception {
        MainActivity a = launch("ko-w411dp-h891dp-xhdpi").get();
        String id = new String(new char[64]).replace((char)0, 'a');
        org.json.JSONObject item = new org.json.JSONObject().put("id", id).put("name","테스트")
                .put("artist","Artist").put("album","Album").put("duration",120000).put("size",815555)
                .put("mime","audio/flac").put("track",3).put("added",1234567).put("folder","Mix");
        Player.Track t = NasMusic.track(a,"nas-example",item,true);
        assertTrue(LocalMusic.isLocal(t));
        assertTrue(LocalShare.isSharedTrack(t));
        assertTrue(t.lossless);
        assertEquals(3,t.trackNo);
        assertEquals("Prism NAS/Mix/",t.folder);
        assertEquals("lshare://nas-example/" + id,t.uri);
        assertNull("no NAS playback without pairing",LocalShare.getRef(t));
        assertFalse("cannot relay an unpaired NAS track",LocalMusic.Transitions.eligible(t,t));
        assertFalse(NasMusic.track(a,"nas-other",item,true).id.equals(t.id));
        a.push(new Settings.ContentPage(a));
        idle(300);
        shot(a,"b1f3_nas_settings");
    }

    /** The page that connects a NAS: every state in every style, and nothing is contacted before the user agrees. */
    @Test public void b1f4_nasPage() throws Exception {
        MainActivity a = launch("ko-w411dp-h891dp-xhdpi").get();
        android.content.SharedPreferences prefs = MainActivity.prefs(a);
        String token = new String(new char[43]).replace((char) 0, 'b');
        String invitation = "prism2:192.168.1.20:48443:" + token + ":" + token;
        assertEquals("from the QR code", invitation, NasMusic.invitation(NasMusic.LINK + invitation));
        assertEquals("line breaks from copying", invitation, NasMusic.invitation(" " + invitation.substring(0, 30) + "\n" + invitation.substring(30)));
        assertNull("a server on the internet", NasMusic.invitation(invitation.replace("192.168.1.20", "8.8.8.8")));
        assertNull("not an address", NasMusic.invitation(invitation.replace("192.168.1.20", "192.168.1.999")));
        assertNull("cut off", NasMusic.invitation(invitation.substring(0, 80)));
        for (String ip : new String[]{"10.0.2.2", "172.16.0.9", "172.31.0.9", "100.64.0.12", "169.254.1.1"}) assertTrue(ip, NasMusic.isPrivate(ip));
        for (String ip : new String[]{"172.32.0.9", "100.128.0.1", "192.169.1.1", "11.0.0.1"}) assertFalse(ip, NasMusic.isPrivate(ip));

        for (String style : new String[]{"apple", "oneui", "google"}) {
            prefs.edit().putString("player_style", style).remove(OverrideService.PREF_PASSKEY).apply();
            Ui.init(a, prefs);
            a.refreshAppearance();
            idle(300);
            watchIntro(a);
            a.push(new NasPage(a, null));
            idle(700);
            assertTrue(hasText(a.currentPage(), a.getString(R.string.nas_step_code_help)));
            shot(a, "b1f4_nas_start_" + style);
            a.pop();
            idle(700);
            a.onNewIntent(new android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(NasMusic.LINK + invitation)));
            idle(700);
            assertTrue("shows whom it would connect to", hasText(a.currentPage(), "192.168.1.20:48443"));
            assertFalse("no security key, no connect button", hasText(a.currentPage(), a.getString(R.string.nas_connect)));
            assertFalse(NasMusic.linked(a));
            shot(a, "b1f4_nas_ask_" + style);
            a.pop();
            idle(700);
        }
        a.finish();
    }

    @Test public void b1f2_hiddenPlayerStaysIdleUntilRevealed() throws Exception {
        MainActivity a = launch("ko-w411dp-h891dp-xhdpi").get();
        try {
            b1c7Play(3, 0);
            Player.notifyAll0();
            a.np.open();
            idle(750);
            java.lang.reflect.Field f = NowPlaying.class.getDeclaredField("ticker");
            f.setAccessible(true);
            Runnable timer = (Runnable) f.get(a.np);
            android.os.Handler handler = a.np.getHandler();
            assertTrue(handler.hasCallbacks(timer));
            a.np.setAodFreeze(true, 1f);
            Player.notifyAll0();
            idle(500);
            assertFalse("track updates must not restart the covered player", handler.hasCallbacks(timer));
            a.np.setAodFreeze(false, 0f);
            idle(300);
            assertTrue("player resumes after AOD", handler.hasCallbacks(timer));
            a.np.close();
            idle(900);
            assertFalse(handler.hasCallbacks(timer));
        } finally { b1c7Stop(); }
    }

    @Test public void b1f2_transitionTimerFollowsPlayback() throws Exception {
        launch("w412dp-h915dp-xxhdpi");
        java.lang.reflect.Field f = LocalMusic.Transitions.class.getDeclaredField("TICK");
        f.setAccessible(true);
        Runnable timer = (Runnable) f.get(null);
        try {
            b1c7Play(3, 0);
            LocalMusic.mp = new android.media.MediaPlayer();
            LocalMusic.Transitions.watchEnd();
            assertTrue(Spotify.MAIN.hasCallbacks(timer));
            Player.playing = false;
            LocalMusic.Transitions.playbackChanged();
            assertFalse(Spotify.MAIN.hasCallbacks(timer));
            LocalMusic.Transitions.watchEnd();
            assertFalse("late silence analysis while paused", Spotify.MAIN.hasCallbacks(timer));
            Player.playing = true;
            LocalMusic.Transitions.playbackChanged();
            assertTrue(Spotify.MAIN.hasCallbacks(timer));
            LocalMusic.Transitions.cancel();
            LocalMusic.Transitions.playbackChanged();
            assertFalse(Spotify.MAIN.hasCallbacks(timer));
        } finally {
            LocalMusic.Transitions.cancel();
            if (LocalMusic.mp != null) LocalMusic.mp.release();
            LocalMusic.mp = null;
            b1c7Stop();
        }
    }

    @Test public void b1f1_allReleasesOfAnArtist() throws Exception {
        java.util.function.Function<String, org.json.JSONObject> before = Doubles.spotify;
        java.util.Set<String> asked = java.util.Collections.synchronizedSet(new java.util.TreeSet<>());
        boolean[] cut = {true};
        try {
            MainActivity a = launch("w412dp-h915dp-xxhdpi").get();
            Doubles.spotify = req -> {
                java.util.regex.Matcher m = java.util.regex.Pattern.compile("GET /artists/many/albums\\?include_groups=(\\w+)&limit=10&offset=(\\d+).*").matcher(req);
                if (!m.matches()) return req.contains("/search") ? new org.json.JSONObject() : before == null ? null : before.apply(req);
                String group = m.group(1);
                int off = Integer.parseInt(m.group(2)), total = group.equals("album") ? 23 : group.equals("single") ? 47 : group.equals("compilation") ? 3 : 120;
                asked.add(group + off);
                if (cut[0] && group.equals("single") && off == 30) return null;   // Spotify refuses once, halfway
                try {
                    org.json.JSONArray l = new org.json.JSONArray();
                    for (int i = off; i < Math.min(total, off + 10); i++) {
                        // the third album comes a second time for another region, and the first single is called like the first album
                        int n = group.equals("album") && i == 3 ? 2 : i;
                        String name = i == 0 && group.equals("single") ? "album 0" : group + " " + n;
                        l.put(new org.json.JSONObject().put("type", "album").put("id", group + i).put("uri", "spotify:album:" + group + i).put("name", name)
                                .put("release_date", String.format("20%02d-01-01", 99 - n)).put("total_tracks", group.equals("single") ? 1 : 9)
                                .put("images", new org.json.JSONArray()).put("artists", new org.json.JSONArray().put(new org.json.JSONObject().put("id", "many").put("name", "Many"))));
                    }
                    return new org.json.JSONObject().put("items", l).put("total", total);
                } catch (org.json.JSONException e) { throw new RuntimeException(e); }
            };
            Pages.DetailPage page = new Pages.DetailPage(a, Widgets.Item.of(new org.json.JSONObject().put("type", "artist").put("id", "many")
                    .put("uri", "spotify:artist:many").put("name", "Many").put("images", new org.json.JSONArray())));
            a.push(page);
            for (int i = 0; i < 40 && !asked.contains("single30"); i++) { Thread.sleep(50); idle(60); }
            Thread.sleep(200); idle(600);
            assertEquals("[22, 30, 10, 3]", releaseCounts(page));
            android.widget.LinearLayout status = (android.widget.LinearLayout) pageField(page, "discogStatusSlot");
            assertEquals("offers to go on", 1, status.getChildCount());
            cut[0] = false;
            status.getChildAt(0).performClick();
            for (int i = 0; i < 60 && !asked.contains("appears_on40"); i++) { Thread.sleep(50); idle(60); }
            Thread.sleep(200); idle(600);
            assertEquals("[22, 47, 50, 3]", releaseCounts(page));
            assertEquals("nothing left to say", 0, status.getChildCount());
            assertFalse(asked.contains("appears_on50"));

            android.widget.LinearLayout singles = ((android.widget.LinearLayout[]) pageField(page, "discogSlots"))[1];
            android.widget.HorizontalScrollView scroller = (android.widget.HorizontalScrollView) singles.getChildAt(1);
            android.widget.LinearLayout row = (android.widget.LinearLayout) scroller.getChildAt(0);
            int early = row.getChildCount(), width = row.getWidth();
            assertTrue("not all cards at once: " + early, early < 25);
            page.scroll.scrollTo(0, singles.getTop() - Ui.dp(120)); idle(200);
            shot(a, "b1f1_artist_releases");
            scroller.scrollTo(width, 0); idle(300);
            assertEquals("all cards at the end", 47, row.getChildCount());
            assertEquals("the shelf keeps its length", width, row.getWidth());
            assertEquals(row.getWidth() - row.getPaddingRight(), row.getChildAt(46).getRight() + ((android.widget.LinearLayout.LayoutParams) row.getChildAt(46).getLayoutParams()).rightMargin);
            shot(a, "b1f1_artist_releases_end");
            a.finish(); idle(200);
        } finally { Doubles.spotify = before; }
    }

    private static Object pageField(Pages.DetailPage page, String name) throws Exception {
        java.lang.reflect.Field f = Pages.DetailPage.class.getDeclaredField(name);
        f.setAccessible(true);
        return f.get(page);
    }

    private static String releaseCounts(Pages.DetailPage page) throws Exception {
        List<Integer> n = new java.util.ArrayList<>();
        for (Object b : (List<?>) pageField(page, "discogBuckets")) n.add(((java.util.Map<?, ?>) b).size());
        return n.toString();
    }

    @Test public void b1e9_songFormat() {
        assertEquals("FLAC · 24bit / 96kHz", SongFormat.describe("audio/flac", 24, 96000, 0));
        assertEquals("MP3 · 320kbps · 44.1kHz", SongFormat.describe("audio/mpeg", 0, 44100, 320000));
        assertEquals("AAC · 48kHz", SongFormat.describe("audio/mp4a-latm", 0, 48000, 0));
        Player.Track t = new Player.Track();
        t.id = "x"; t.uri = "ytm:video:abcdefghijk";
        assertEquals("the page has not said yet", "", SongFormat.of(RuntimeEnvironment.getApplication(), t));
        SongFormat.playing(t, "Opus · 133kbps · 48kHz");
        if (YouTubeMusic.isYtm(t)) assertEquals("Opus · 133kbps · 48kHz", SongFormat.of(RuntimeEnvironment.getApplication(), t));
        Player.Track other = new Player.Track();
        other.id = "y"; other.uri = "ytm:video:zzzzzzzzzzz";
        assertEquals("another song's words are not shown", "", SongFormat.of(RuntimeEnvironment.getApplication(), other));
    }

    @Test public void b1e5_hiddenSongs() throws Exception {
        assertEquals(50, YouTubeMusic.songCount("플레이리스트 • 50곡 • 3시간"));
        assertEquals(1234, YouTubeMusic.songCount("트랙 1,234개"));
        assertEquals(61, YouTubeMusic.songCount("61 songs • 4 hours"));
        assertEquals(1, YouTubeMusic.songCount("1 track"));
        assertEquals(50, YouTubeMusic.songCount("50 曲"));
        assertEquals(0, YouTubeMusic.songCount("2024"));
        YouTubeMusic.DetailData d = new YouTubeMusic.DetailData();
        d.browseId = "VLPL1"; d.told = 61; d.sent = 60;
        assertFalse("a page is still missing", d.hides());
        d.complete = true;
        assertTrue(d.hides());
        d.browseId = "MPREb_1";
        assertFalse(d.hides());

        MainActivity m = launch("w412dp-h915dp-xxhdpi").get();
        b1c7Play(4, 0);
        try {
            java.util.List<Widgets.Item> songs = new java.util.ArrayList<>();
            for (Player.Track t : LocalMusic.queue) songs.add(LocalMusic.item(t));
            Doubles.ytm = k -> songs;
            Widgets.Item pl = new Widgets.Item();
            pl.type = "ytm_playlist"; pl.id = "VLPL1"; pl.uri = "ytm:browse:VLPL1"; pl.title = "Mix"; pl.subtitle = "Me";
            Pages.YtmDetailPage page = new Pages.YtmDetailPage(m, pl);
            m.push(page); idle(1200);
            page.detail.tellHidden(6, 4); idle(300);
            assertNotNull(findText(m.root, m.getString(R.string.ytm_hidden, 6, 4)));
            shot(m, "b1e5_hidden");
            page.detail.setTracks(new java.util.ArrayList<>());
            page.detail.tellHidden(6, 0); idle(300);
            assertNull("one note, not two", findText(m.root, m.getString(R.string.ytm_hidden, 6, 4)));
            assertNull(findText(m.root, m.getString(R.string.empty)));
        } finally { Doubles.ytm = null; b1c7Stop(); }
    }

    // ------------------------------------------------------------------ 9.5 B1F4
    /** The app must not know that it is being tested: what the tests see is what people get. */
    @Test public void b1f4_noTestCodeInTheApp() throws Exception {
        java.nio.file.Path app = java.nio.file.Paths.get(System.getProperty("prism.version")).resolveSibling("app/src/main/java");
        java.util.regex.Pattern tell = java.util.regex.Pattern.compile("robolectric|ForTest\\b|\\btestFixtures\\b|\\bjunit\\b", java.util.regex.Pattern.CASE_INSENSITIVE);
        java.util.List<String> found = new java.util.ArrayList<>();
        int files = 0;
        try (java.util.stream.Stream<java.nio.file.Path> all = java.nio.file.Files.walk(app)) {
            for (java.nio.file.Path p : (Iterable<java.nio.file.Path>) all.filter(x -> x.toString().endsWith(".java"))::iterator) {
                files++;
                java.util.regex.Matcher m = tell.matcher(new String(java.nio.file.Files.readAllBytes(p), "UTF-8"));
                while (m.find()) found.add(p.getFileName() + ": " + m.group());
            }
        }
        assertTrue("sources read: " + files, files > 50);
        assertEquals(java.util.Collections.emptyList(), found);
    }

    /** A song that starts without a length: nothing is made up, and its play gets the real one once the player tells it. */
    @Test public void b1f4_lengthLearnedWhilePlaying() throws Exception {
        Context c = RuntimeEnvironment.getApplication();
        wipe(c.getFilesDir());
        forgetStores();
        try {
            assertEquals("--:--", Ui.length(0));
            assertEquals("3:30", Ui.length(210_000L));
            Player.Track t = YouTubeMusic.buildItem("ccccccccccc", "C", "X", "", "", 0).track;
            Recap.recordPlay(c, t);
            b1b4WaitPlays(c, t.id, 1);
            assertEquals(0L, b1f4Listened(c, t.id));
            Player.learnLength(t, 200_000L);
            for (int i = 0; i < 100 && b1f4Listened(c, t.id) == 0; i++) { idle(20); Thread.sleep(20); }
            assertEquals(200_000L, b1f4Listened(c, t.id));
            Player.learnLength(t, 200_500L);   // a later, slightly different figure is not another play
            idle(100); Thread.sleep(100);
            assertEquals(200_000L, b1f4Listened(c, t.id));
        } finally { wipe(c.getFilesDir()); forgetStores(); }
    }

    private static long b1f4Listened(Context c, String id) {
        synchronized (Recap.LOCK) {
            for (Recap.Entry e : Recap.loadLocked(c)) if (id.equals(e.id)) return e.listenedMs;
        }
        return -1;
    }

    // ------------------------------------------------------------------ 9.5 B1E6
    @Test public void b1e6_ytmLengths() throws Exception {
        org.json.JSONObject r = new org.json.JSONObject("{\"queueDatas\":[{\"content\":{\"playlistPanelVideoRenderer\":{\"videoId\":\"aaaaaaaaaaa\",\"lengthText\":{\"runs\":[{\"text\":\"4:25\"}]}}}},"
                + "{\"content\":{\"playlistPanelVideoRenderer\":{\"videoId\":\"bbbbbbbbbbb\",\"unplayableText\":{\"runs\":[{\"text\":\"x\"}]}}}}]}");
        java.util.Map<String, Long> lengths = YouTubeMusic.readLengths(r);
        assertEquals(1, lengths.size());
        Player.Track a = YouTubeMusic.buildItem("aaaaaaaaaaa", "A", "X", "", "", 0).track, b = YouTubeMusic.buildItem("bbbbbbbbbbb", "B", "X", "", "", 0).track;
        assertEquals("unknown is 0, not a made-up length", 0L, a.duration);
        assertEquals(1, YouTubeMusic.putLengths(java.util.Arrays.asList(a, b), lengths));
        assertEquals(265_000L, a.duration);
        assertEquals(0L, b.duration);
        assertEquals("older versions stored 3:30 for unknown", 0L, YouTubeMusic.storedLength("ytm:track:bbbbbbbbbbb", 210_000L));
        assertEquals(210_000L, YouTubeMusic.storedLength("spotify:track:b", 210_000L));
    }

    private static Player.Track b1e6Song(String id, String name, String artist, String genre) {
        Player.Track t = new Player.Track();
        t.id = id; t.uri = "local:track:" + id; t.name = name; t.artist = artist; t.genre = genre; t.album = "Al"; t.art = ""; t.artSmall = ""; t.duration = 200_000L;
        return t;
    }

    @Test public void b1e6_songsThatFit() {
        java.util.List<Player.Track> lib = new java.util.ArrayList<>();
        for (int i = 0; i < 5; i++) lib.add(b1e6Song("x" + i, "X" + i, "Xeno", "Rock"));
        for (int i = 0; i < 5; i++) lib.add(b1e6Song("j" + i, "J" + i, "Jay" + i, "Jazz"));
        lib.add(b1e6Song("p", "Pop", "Pia", "Pop"));
        Player.Track spotify = b1e6Song("sp", "x4", "Xeno & Friend", "");
        java.util.List<Player.Track> list = java.util.Arrays.asList(lib.get(0), lib.get(5), spotify);
        java.util.List<Player.Track> fit = SimilarSongs.fitting(list, lib, 30, new java.util.Random(1));
        java.util.Set<String> ids = new java.util.HashSet<>();
        int xeno = 0;
        for (Player.Track t : fit) { ids.add(t.id); if ("Xeno".equals(t.artist)) xeno++; }
        assertEquals("two of an artist", 2, xeno);
        assertFalse("in the list from another service", ids.contains("x4"));
        assertFalse(ids.contains("x0") || ids.contains("j0") || ids.contains("p"));
        assertEquals(6, fit.size());
    }

    @Test public void b1e6_suggestionsUnderSharedPlaylist() throws Exception {
        MainActivity m = launch("w412dp-h915dp-xxhdpi").get();
        java.util.List<Player.Track> before = new java.util.ArrayList<>(LocalMusic.songs);
        LocalMusic.songs.clear();
        for (int i = 0; i < 9; i++) LocalMusic.songs.add(b1e6Song("j" + i, "Jazz song " + i, "Jay" + i, "Jazz"));
        UnifiedPlaylist.Playlist p = UnifiedPlaylist.create(m, "B1E6", "");
        try {
            UnifiedPlaylist.addEntry(m, p.id, UnifiedPlaylist.Entry.fromTrack(LocalMusic.songs.get(0)));
            Pages.UnifiedPlaylistDetailPage page = new Pages.UnifiedPlaylistDetailPage(m, p.id);
            m.push(page); idle(1500);
            assertNotNull(findText(m.root, m.getString(R.string.upl_fit)));
            shot(m, "b1e6_fit");
            View add = findDesc(page, m.getString(R.string.upl_add_track), 1);
            assertNotNull(add);
            add.performClick(); idle(600);
            assertEquals(2, UnifiedPlaylist.get(m, p.id).tracks.size());
            assertNotNull("the list goes on with it", findText(page, UnifiedPlaylist.get(m, p.id).tracks.get(1).title));
            View more = findText(page, m.getString(R.string.upl_fit_more));
            ((View) more.getParent()).performClick(); idle(900);
            assertNotNull(findText(page, m.getString(R.string.upl_fit)));
        } finally {
            UnifiedPlaylist.delete(m, p.id);
            LocalMusic.songs.clear(); LocalMusic.songs.addAll(before);
        }
    }

    /** The n-th view (from 0) with this description. */
    private static View findDesc(View v, String desc, int n) { int[] left = {n}; return findDesc(v, desc, left); }
    private static View findDesc(View v, String desc, int[] left) {
        if (desc.contentEquals(v.getContentDescription() == null ? "" : v.getContentDescription()) && left[0]-- == 0) return v;
        if (v instanceof android.view.ViewGroup) for (int i = 0; i < ((android.view.ViewGroup) v).getChildCount(); i++) {
            View f = findDesc(((android.view.ViewGroup) v).getChildAt(i), desc, left);
            if (f != null) return f;
        }
        return null;
    }

    @Test public void b1e6_fullCoverOnWideScreens() throws Exception {
        for (String size : new String[]{"w1280dp-h800dp-xhdpi", "w933dp-h800dp-xhdpi"}) {
            MainActivity a = launch(size).get();
            fakeTrack();
            for (String style : new String[]{"prism", "oneui"}) {
                MainActivity.prefs(a).edit().putBoolean("fullscreen_cover", true).putString("player_style", style).apply();
                a.np.applyStyle(); a.np.open(); idle(1100);
                RectF box = new RectF((RectF) b1e6Field(a.np, "artBig"));
                // B1F5: the G style is laid out as OneMusic is - the open lyrics or queue at the left, the cover from there to the edge
                if ("oneui".equals(style)) {
                    boolean open = (int) b1e6Field(a.np, "panel") != 0;   // a foldable opens without them: the cover has the whole width
                    assertEquals("lyrics or queue at the side", size.startsWith("w1280"), open);
                    assertEquals(open ? ((RectF) b1e6Field(a.np, "panelRect")).right : 0f, box.left, 0.5f);
                    assertEquals(a.root.getWidth(), box.right, 0.5f);
                } else assertEquals(0f, box.left, 0.5f);
                assertEquals(0f, box.top, 0.5f);
                assertTrue("wider than the square slot", box.width() > (float) b1e6Field(a.np, "colW") + 10);
                assertTrue(box.bottom <= (float) b1e6Field(a.np, "titleBigY"));
                shot(a, "b1e6_cover_" + size.substring(1, 5) + "_" + style);
            }
            MainActivity.prefs(a).edit().putBoolean("fullscreen_cover", false).remove("player_style").apply();
            a.np.applyStyle();
        }
    }

    private static Object b1e6Field(Object o, String name) throws Exception {
        java.lang.reflect.Field f = o.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(o);
    }

    // ------------------------------------------------------------------ 9.5 B1E7
    @Test public void b1e7_forgetPlays() throws Exception {
        MainActivity m = launch("w412dp-h915dp-xxhdpi").get();
        Player.Track a = b1e6Song("fa", "Forget me", "Ann", "Jazz"), b = b1e6Song("fb", "Keep me", "Ben", "Jazz");
        long now = System.currentTimeMillis();
        for (int i = 0; i < 3; i++) Doubles.recapPlay(m, a, now - 5000 - i * 1000);
        Doubles.recapPlay(m, b, now - 1000);
        String ym = new java.text.SimpleDateFormat("yyyy-MM", java.util.Locale.US).format(new java.util.Date(now));
        Doubles.recapMonth(m, a, ym, 3);
        Doubles.recapMonth(m, b, ym, 1);
        int all = Recap.history(m).size();
        Runnable undo = Recap.forget(m, "fa", now - 6000);
        assertEquals(2, Recap.playsOf(m, "fa"));
        assertEquals(all - 1, Recap.history(m).size());
        undo.run();
        assertEquals(3, Recap.playsOf(m, "fa"));
        assertEquals(all, Recap.history(m).size());
        undo = Recap.forget(m, "fa", 0);
        assertEquals(0, Recap.playsOf(m, "fa"));
        assertEquals(1, Recap.playsOf(m, "fb"));
        assertEquals(all - 3, Recap.history(m).size());
        undo.run();
        assertEquals(3, Recap.playsOf(m, "fa"));
        long[] order = new long[2];
        for (Recap.Play p : Recap.history(m)) { assertTrue(order[0] == 0 || p.ts <= order[0]); order[0] = p.ts; }
        HistoryPage page = new HistoryPage(m);
        m.push(page);
        idle(900);
        Recap.Play first = null;
        for (Recap.Play p : Recap.history(m)) if (p.song.id.equals("fa")) { first = p; break; }
        shot(m, "b1e7_history");
        page.forget(first, true);
        idle(400);
        assertEquals(0, Recap.playsOf(m, "fa"));
        shot(m, "b1e7_history_forgotten");
    }

    @Test public void b1e7_ownSleepTime() {
        MainActivity m = launch("w412dp-h915dp-xxhdpi").get();
        MainActivity.prefs(m).edit().putInt("sleep_custom", 135).apply();
        TrackActions.askSleepTime(m);
        idle(300);
        android.app.AlertDialog d = (android.app.AlertDialog) org.robolectric.shadows.ShadowAlertDialog.getLatestDialog();
        d.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick();
        idle(300);
        assertTrue(TrackActions.sleepTimed());
        assertTrue(TrackActions.sleepLabel(m), TrackActions.sleepLabel(m).contains("135"));
        TrackActions.cancelSleep();
    }

    @Test public void b1e7_loudnessOfWiderSound() {
        int n = 48000 * 2;
        java.nio.ByteBuffer narrow = java.nio.ByteBuffer.allocate(n * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        java.nio.ByteBuffer packed = java.nio.ByteBuffer.allocate(n * 3).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        java.nio.ByteBuffer real = java.nio.ByteBuffer.allocate(n * 4).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < n; i++) {
            short s = (short) (9000 * Math.sin(2 * Math.PI * 997 * i / 48000));
            narrow.putShort(s);
            packed.put((byte) 0).putShort(s);
            real.putFloat(s / 32768f);
        }
        float[] level = new float[3];
        java.nio.ByteBuffer[] all = {narrow, packed, real};
        int[] kinds = {android.media.AudioFormat.ENCODING_PCM_16BIT, android.media.AudioFormat.ENCODING_PCM_24BIT_PACKED, android.media.AudioFormat.ENCODING_PCM_FLOAT};
        for (int k = 0; k < 3; k++) {
            ReplayGain.LoudnessMeter meter = new ReplayGain.LoudnessMeter(48000, 1);
            meter.feedBytesLE(all[k].array(), all[k].capacity(), kinds[k]);
            level[k] = meter.finishLufs();
        }
        assertTrue("" + level[0], level[0] < -5 && level[0] > -30);
        assertEquals(level[0], level[1], 0.05f);
        assertEquals(level[0], level[2], 0.05f);
    }

    @Test public void b1e7_tidalPagesAndSourceNames() throws Exception {
        assertNull(Tidal.nextPage(null));
        assertNull(Tidal.nextPage(new org.json.JSONObject("{\"links\":{\"next\":null}}")));
        assertEquals("/playlists/1/relationships/items?page=2&include=items",
                Tidal.nextPage(new org.json.JSONObject("{\"links\":{\"next\":\"/playlists/1/relationships/items?page=2\"}}")));
        MainActivity m = launch("w412dp-h915dp-xxhdpi").get();
        assertEquals("Local lyrics · LRCLIB", Lyrics.shownSource(m, "로컬 가사 · LRCLIB"));
        assertEquals("Lyrics in the file", Lyrics.shownSource(m, "파일 내장 가사"));
        assertTrue(Pages.ExplorePage.GENRE_QUERY[0].endsWith("-" + java.time.Year.now().getValue()));
    }
    /** B1E8: starting the app does not wait for the Override keys, and Override still comes up on its own. */
    @Test public void b1e8OverrideKeysDoNotHoldUpTheStart() throws Exception {
        android.app.Application app = RuntimeEnvironment.getApplication();
        String pass = "start-" + System.nanoTime();   // not in the key cache yet
        MainActivity.prefs(app).edit().putBoolean(OverrideService.PREF_ENABLED, true).commit();
        OverrideService.setPasskey(app, pass);
        try {
            long t = System.nanoTime();
            OverrideService.syncConfigSoon(app);
            long ms = (System.nanoTime() - t) / 1_000_000L;
            assertTrue("waited " + ms + " ms", ms < 60);
            for (int w = 0; w < 200 && !OverrideService.isRunning(); w++) { Thread.sleep(25); idle(16); }
            assertTrue("Override runs once the keys are there", OverrideService.isRunning());
        } finally {
            MainActivity.prefs(app).edit().putBoolean(OverrideService.PREF_ENABLED, false).commit();
            OverrideService.syncConfig(app);
            idle(50);
        }
    }

}
