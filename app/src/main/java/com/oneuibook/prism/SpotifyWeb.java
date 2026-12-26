package com.oneuibook.prism;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.view.ViewGroup;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;

/**
 * In-app Spotify Connect device using Spotify's official Web Playback SDK inside a hidden WebView.
 * Audio is decoded and played by Prism itself, so the Spotify app doesn't have to be installed or opened.
 * Needs a Premium account and the "streaming" scope.
 */
final class SpotifyWeb {
    private SpotifyWeb() {}

    static WebView web;
    static String deviceId;
    static boolean failed;
    static String error;
    private static final List<Runnable> waiting = new ArrayList<>();
    private static int reconnectAttempts;
    private static long lastReconnectMs;
    private static volatile long preservePlayUntilMs;
    private static android.net.ConnectivityManager.NetworkCallback netCb;
    private static final Runnable NET_REFRESH_RUNNABLE = SpotifyWeb::onNetworkChanged;

    /** Keeps Spotify Web Playback SDK alive when backgrounded or switched away via Override. */
    private static final class SpotifyWebView extends WebView {
        SpotifyWebView(android.content.Context c) { super(c); }

        @Override protected void onWindowVisibilityChanged(int visibility) {
            super.onWindowVisibilityChanged((Player.playing || android.os.SystemClock.elapsedRealtime() < preservePlayUntilMs)
                    ? android.view.View.VISIBLE : visibility);
        }

        @Override protected void onVisibilityChanged(android.view.View changedView, int visibility) {
            super.onVisibilityChanged(changedView, (Player.playing || android.os.SystemClock.elapsedRealtime() < preservePlayUntilMs)
                    ? android.view.View.VISIBLE : visibility);
        }

        @Override public void onPause() {
            if (Player.playing || android.os.SystemClock.elapsedRealtime() < preservePlayUntilMs) return;
            super.onPause();
        }
    }

    static void setBackground(boolean bg) {
        if (web != null) {
            try {
                if (bg && !Player.playing) web.onPause();
                else if (!bg) { web.onResume(); web.resumeTimers(); }
            } catch (Throwable ignored) {}
        }
    }

    static void wakeForBackground() {
        preservePlayUntilMs = android.os.SystemClock.elapsedRealtime() + 15_000L;
        if (web != null) {
            try {
                web.onResume();
                web.resumeTimers();
            } catch (Throwable ignored) {}
            activate();
        }
    }

    static boolean ready() { return deviceId != null; }

    /** True when the hidden in-app Web Playback SDK is currently the active output device (zero Web API calls needed for controls/state). */
    static boolean active() { return web != null && ready() && deviceId.equals(Player.deviceId); }

    static void togglePlay() { if (web != null) web.evaluateJavascript("window.prismPlayer && window.prismPlayer.togglePlay()", null); }
    static void pause() { if (web != null) web.evaluateJavascript("window.prismPlayer && window.prismPlayer.pause()", null); }
    static void nextTrack() { if (web != null) web.evaluateJavascript("window.prismPlayer && window.prismPlayer.nextTrack()", null); }
    static void prevTrack() { if (web != null) web.evaluateJavascript("window.prismPlayer && window.prismPlayer.previousTrack()", null); }
    static void seekTo(long ms) { if (web != null) web.evaluateJavascript("window.prismPlayer && window.prismPlayer.seek(" + Math.max(0, ms) + ")", null); }

    private static final String SDK_URL = "https://sdk.scdn.co/spotify-player.js";
    private static final long SDK_TTL_MS = 24L * 60 * 60 * 1000;
    private static volatile String bridgeNonce = newNonce();

    private static String newNonce() {
        byte[] b = new byte[16];
        new java.security.SecureRandom().nextBytes(b);
        return android.util.Base64.encodeToString(b, android.util.Base64.NO_WRAP | android.util.Base64.URL_SAFE | android.util.Base64.NO_PADDING);
    }

    static boolean verifyBridgeNonce(String candidate) {
        String cur = bridgeNonce;
        if (cur == null || candidate == null) return false;
        return java.security.MessageDigest.isEqual(
                cur.getBytes(java.nio.charset.StandardCharsets.UTF_8),
                candidate.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    static boolean isTrustedSdkOrigin(android.net.Uri org) {
        if (org == null || !"https".equalsIgnoreCase(org.getScheme())) return false;
        String host = org.getHost();
        if (host == null) return false;
        String h = host.toLowerCase(java.util.Locale.ROOT);
        return "prism.local".equals(h)
                || "scdn.co".equals(h) || h.endsWith(".scdn.co")
                || "spotify.com".equals(h) || h.endsWith(".spotify.com")
                || "spotifycdn.com".equals(h) || h.endsWith(".spotifycdn.com");
    }

    static boolean shouldAllowNavigation(boolean isMainFrame, android.net.Uri uri) {
        if (uri == null || !"https".equalsIgnoreCase(uri.getScheme())) return false;
        String host = uri.getHost();
        if (host == null) return false;
        String h = host.toLowerCase(java.util.Locale.ROOT);
        if (isMainFrame) return "prism.local".equals(h);
        return isTrustedSdkOrigin(uri);
    }

    private static final String HTML = "<!DOCTYPE html><html><head><meta charset='utf-8'>"
            // Block browser MediaSession BEFORE Spotify SDK loads so WebView never hijacks lockscreen / Now Bar / volume controls
            + "<script>try{Object.defineProperty(navigator,'mediaSession',{configurable:true,get:function(){return {"
            + "metadata:null,playbackState:'none',setActionHandler:function(){},setPositionState:function(){}"
            + "};}});}catch(e){}</script>"
            + "<link rel='preconnect' href='https://apresolve.spotify.com' crossorigin>"
            + "<link rel='preconnect' href='https://api.spotify.com' crossorigin>"
            + "<link rel='preconnect' href='https://dealer.spotify.com' crossorigin>"
            + "<link rel='preconnect' href='https://spclient.wg.spotify.com' crossorigin>"
            + "<script>\n"
            + "(function(){ var __N = '__PRISM_BRIDGE_NONCE__';\n"
            + "window.onSpotifyWebPlaybackSDKReady = function() {\n"
            // disable SDK's own MediaSession so Android never routes background volume keys to a remote Spotify session
            + "  var player = new Spotify.Player({ name: '__PRISM_DEVICE_NAME__', volume: 1.0, enableMediaSession: false,\n"
            + "    getOAuthToken: function(cb) { cb(Prism.token(__N)); } });\n"
            + "  window.prismPlayer = player;\n"
            + "  player.addListener('ready', function(e) { Prism.onReady(__N, e.device_id); });\n"
            + "  player.addListener('not_ready', function(e) { Prism.onNotReady(__N, e.device_id); });\n"
            + "  ['initialization_error','authentication_error','account_error','playback_error'].forEach(function(n) {\n"
            + "    player.addListener(n, function(e) { Prism.onError(__N, n + ': ' + e.message); });\n"
            + "  });\n"
            + "  player.addListener('player_state_changed', function(s) {\n"
            + "    if (!s) return;\n"
            + "    var t = s.track_window && s.track_window.current_track;\n"
            + "    var al = t && t.album;\n"
            + "    var ars = (t && t.artists) ? t.artists.map(function(a){ return {name: a.name || '', uri: a.uri || ''}; }) : [];\n"
            + "    var imgs = (al && al.images) ? al.images.map(function(im){ return {url: im.url || '', width: im.width || 0}; }) : [];\n"
            + "    Prism.onState(__N, JSON.stringify({\n"
            + "      paused: !!s.paused, position: s.position || 0, duration: s.duration || (t && t.duration_ms) || 0,\n"
            + "      shuffle: !!s.shuffle, repeat_mode: s.repeat_mode || 0,\n"
            + "      context_uri: (s.context && s.context.uri) || '',\n"
            + "      id: (t && t.id) || '', uri: (t && t.uri) || '', name: (t && t.name) || '',\n"
            + "      album_name: (al && al.name) || '', album_uri: (al && al.uri) || '',\n"
            + "      images: imgs, artists: ars\n"
            + "    }));\n"
            + "  });\n"
            + "  player.connect();\n"
            + "};\n"
            // short volume ramps: cutting a waveform mid-cycle (old song) or starting one at full level (new song)
            // is what produces the click when switching songs
            + "window.prismVol = 1;\n"
            + "window.prismRestoreVol = function() {\n"
            + "  window.prismFadeId = (window.prismFadeId || 0) + 1;\n"
            + "  if (window.prismVol < 0.99 && window.prismPlayer) { window.prismVol = 1; try { window.prismPlayer.setVolume(1.0); } catch (e) {} }\n"
            + "};\n"
            + "window.prismFade = function(to, ms, tag) {\n"
            + "  var p = window.prismPlayer; if (!p) { Prism.faded(__N, tag); return; }\n"
            + "  var from = window.prismVol, t0 = performance.now(); window.prismFadeId = (window.prismFadeId || 0) + 1; var id = window.prismFadeId;\n"
            + "  (function step() {\n"
            + "    if (id !== window.prismFadeId) return;\n"
            + "    var k = Math.min(1, (performance.now() - t0) / ms), e = k * k * (3 - 2 * k), v = from + (to - from) * e;\n"
            + "    window.prismVol = v;\n"
            // fire-and-forget: waiting on each setVolume promise stretched a 120ms ramp to several hundred ms
            + "    try { p.setVolume(Math.max(0.0001, v)); } catch (e) {}\n"
            + "    if (k < 1) setTimeout(step, 16); else Prism.faded(__N, tag);\n"
            + "  })();\n"
            + "};\n"
            + "})();\n"
            + "</script><script src='" + SDK_URL + "'></script></head><body></body></html>";

    /** The WebView's context: the current activity while one is open, the application after it closes. */
    private static android.content.MutableContextWrapper ctx;

    /**
     * Puts the (already running) player into a new activity's view tree. The player outlives activities: closing the
     * app from Recents must not stop the song (the media notification keeps controlling it).
     */
    private static void attach(Activity a, ViewGroup root) {
        if (ctx != null && a != null) ctx.setBaseContext(a);
        if (web.getParent() instanceof ViewGroup) ((ViewGroup) web.getParent()).removeView(web);
        if (root != null) root.addView(web, 0, new FrameLayout.LayoutParams(1, 1));
    }

    /** The activity is going away (closed from Recents, or re-created): keep the player, drop the activity. */
    static void detach(Activity a) {
        if (web == null) return;
        if (ctx != null && ctx.getBaseContext() == a) ctx.setBaseContext(a.getApplicationContext());
        if (web.getParent() instanceof ViewGroup && ((ViewGroup) web.getParent()).getContext() == a)
            ((ViewGroup) web.getParent()).removeView(web);
    }

    /** Cached spotify-player.js on disk so cold start doesn't wait on scdn.co before connecting. */
    private static File sdkCacheFile(android.content.Context c) {
        return new File(c.getApplicationContext().getCacheDir(), "spotify_sdk.js");
    }

    private static void refreshSdkCache(File f) {
                    Spotify.IO.execute(() -> {
            try {
                HttpURLConnection connection = (HttpURLConnection) new URL(SDK_URL).openConnection();
                connection.setInstanceFollowRedirects(false);
                connection.setConnectTimeout(10000);
                connection.setReadTimeout(15000);
                if (connection.getResponseCode() == 200) {
                    long len = connection.getContentLengthLong();
                    if (len > 2L * 1024 * 1024) return;
                    File tmp = new File(f.getParentFile(), "spotify_sdk.js.tmp");
                    long total = 0L;
                    try (InputStream in = connection.getInputStream(); FileOutputStream out = new FileOutputStream(tmp)) {
                        byte[] buf = new byte[16384];
                        int n;
                        while ((n = in.read(buf)) > 0) {
                            total += n;
                            if (total > 2L * 1024 * 1024) { total = -1L; break; }
                            out.write(buf, 0, n);
                        }
                    }
                    if (total > 1024) tmp.renameTo(f);
                    else tmp.delete();
                }
            } catch (Exception ignored) {}
        });
    }

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    static void start(android.content.Context a, ViewGroup root) {
        if (web != null && failed) stop();
        if (web != null) { if (a instanceof Activity) attach((Activity) a, root); return; }
        if (a == null || FormFactor.isWatch(a) || !Spotify.loggedIn() || !Spotify.hasScope("streaming")) return;
        failed = false;
        error = null;
        Spotify.prewarm();
        final File sdkFile = sdkCacheFile(a);
        if (!sdkFile.isFile() || System.currentTimeMillis() - sdkFile.lastModified() > SDK_TTL_MS) refreshSdkCache(sdkFile);
        bridgeNonce = newNonce();
        ctx = new android.content.MutableContextWrapper(a);
        web = new SpotifyWebView(ctx);
        WebSettings s = web.getSettings();
        applyWebSettings(s);
        watchPages(sdkFile);
        grantProtectedMedia();
        web.addJavascriptInterface(new Bridge(), "Prism");
        // 1px, invisible, but attached when a window exists so the SDK stays active
        if (root != null) root.addView(web, 0, new FrameLayout.LayoutParams(1, 1));
        web.setAlpha(0f);
        registerNetworkCallback(a);
        web.loadDataWithBaseURL("https://prism.local/", buildHtml(playerDeviceName(a)), "text/html", "utf-8", null);
    }

    private static void applyWebSettings(WebSettings s) {
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setAllowFileAccessFromFileURLs(false);
        s.setAllowUniversalAccessFromFileURLs(false);
        s.setSaveFormData(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
    }

    private static void watchPages(File sdkFile) {
        web.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
                if (req == null) return true;
                return !shouldAllowNavigation(req.isForMainFrame(), req.getUrl());
            }
            @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest req) {
                if (req != null && req.getUrl() != null && SDK_URL.equals(req.getUrl().toString()) && sdkFile.isFile() && sdkFile.length() > 1024) {
                    try { return new WebResourceResponse("application/javascript", "utf-8", new FileInputStream(sdkFile)); }
                    catch (Exception ignored) {}
                }
                return super.shouldInterceptRequest(view, req);
            }
        });
    }

    private static void grantProtectedMedia() {
        web.setWebChromeClient(new WebChromeClient() {
            // Spotify's Web Playback SDK runs Widevine EME DRM inside its https://sdk.scdn.co iframe
            @Override public void onPermissionRequest(PermissionRequest r) {
                if (!isTrustedSdkOrigin(r.getOrigin())) { r.deny(); return; }
                List<String> ok = new ArrayList<>();
                for (String res : r.getResources())
                    if (PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID.equals(res)) ok.add(res);
                if (ok.isEmpty()) r.deny(); else r.grant(ok.toArray(new String[0]));
            }
        });
    }

    private static void registerNetworkCallback(android.content.Context a) {
        if (a == null || netCb != null || "robolectric".equals(android.os.Build.FINGERPRINT)) return;
        try {
            android.net.ConnectivityManager cm = (android.net.ConnectivityManager) a.getApplicationContext().getSystemService(android.content.Context.CONNECTIVITY_SERVICE);
            if (cm == null) return;
            android.net.ConnectivityManager.NetworkCallback cb = new android.net.ConnectivityManager.NetworkCallback() {
                private void bump() {
                    Spotify.MAIN.removeCallbacks(NET_REFRESH_RUNNABLE);
                    Spotify.MAIN.postDelayed(NET_REFRESH_RUNNABLE, 1200L);
                }
                @Override public void onAvailable(android.net.Network network) { bump(); }
                @Override public void onLost(android.net.Network network) { bump(); }
                @Override public void onCapabilitiesChanged(android.net.Network network, android.net.NetworkCapabilities nc) { bump(); }
            };
            cm.registerDefaultNetworkCallback(cb);
            netCb = cb;
        } catch (Throwable ignored) {}
    }

    private static void unregisterNetworkCallback(android.content.Context c) {
        android.net.ConnectivityManager.NetworkCallback cb = netCb;
        netCb = null;
        if (cb == null || c == null) return;
        try {
            android.net.ConnectivityManager cm = (android.net.ConnectivityManager) c.getApplicationContext().getSystemService(android.content.Context.CONNECTIVITY_SERVICE);
            if (cm != null) cm.unregisterNetworkCallback(cb);
        } catch (Throwable ignored) {}
    }

    static void onNetworkChanged() {
        if (web == null || !Spotify.loggedIn() || failed) return;
        reconnectAttempts = 0;
        if (!ready()) {
            try { web.evaluateJavascript("window.prismPlayer && window.prismPlayer.connect()", null); } catch (Throwable ignored) {}
        }
    }

    static void restartForStaleDevice(android.content.Context a, ViewGroup root) {
        android.content.Context useCtx = a != null ? a : (ctx != null ? ctx.getApplicationContext() : LocalMusic.app);
        deviceId = null;
        failed = false;
        error = null;
        reconnectAttempts = 0;
        if (web != null) stopInternal(false);
        if (useCtx != null) start(useCtx, root);
    }

    /** Builds a distinct Spotify Connect device name ("Prism (<device>)") so multiple Prism devices are distinguishable. */
    static String playerDeviceName(android.content.Context c) {
        return formatConnectName(DeviceNames.localDeviceName(c));
    }

    static String formatConnectName(String deviceLabel) {
        if (deviceLabel == null) return "Prism";
        String clean = deviceLabel.replaceAll("[\\r\\n\\t]+", " ").trim();
        if (clean.isEmpty() || "unknown".equalsIgnoreCase(clean)) return "Prism";
        if (clean.length() > 36) clean = clean.substring(0, 36).trim();
        return "Prism (" + clean + ")";
    }

    static String buildHtml(String deviceName) {
        String safe = (deviceName == null || deviceName.trim().isEmpty() ? "Prism" : deviceName.trim())
                .replace("\\", "\\\\")
                .replace("'", "\\'")
                .replace("\r", "")
                .replace("\n", "")
                .replace("<", "")
                .replace(">", "");
        return HTML.replace("__PRISM_DEVICE_NAME__", safe)
                .replace("__PRISM_BRIDGE_NONCE__", bridgeNonce);
    }

    static void stop() {
        stopInternal(true);
    }

    private static void stopInternal(boolean clearPlaybackState) {
        if (ctx != null) unregisterNetworkCallback(ctx);
        if (web == null) return;
        web.evaluateJavascript("window.prismPlayer && window.prismPlayer.disconnect()", null);
        if (web.getParent() instanceof ViewGroup) ((ViewGroup) web.getParent()).removeView(web);
        web.destroy();
        web = null;
        ctx = null;
        deviceId = null;
        activated = false;
        // no player left: a notification still saying "playing" would be a lie
        if (clearPlaybackState && !LocalMusic.isLocal(Player.track) && !YouTubeMusic.isYtm(Player.track)) {
            Player.playing = false;
            LocalMusic.PlaybackService.stopNow();
        }
    }

    /** Runs {@code r} once the in-app device is registered (or immediately if it already is). */
    static void whenReady(Runnable r, Runnable fallback) {
        whenReady(8000L, r, fallback);
    }

    static void whenReady(long timeoutMs, Runnable r, Runnable fallback) {
        if (ready()) { r.run(); return; }
        if (web == null || failed) { fallback.run(); return; }
        waiting.add(r);
        Spotify.MAIN.postDelayed(() -> {
            if (waiting.remove(r)) fallback.run();
        }, Math.max(1500L, timeoutMs));
    }

    /** Required by browsers' autoplay rules on first playback. */
    private static boolean activated;

    /** Unlocks audio once per session; calling it on every play made an audible tick at each new song. */
    static void activate() {
        if (activated || web == null) return;
        activated = true;
        web.evaluateJavascript("window.prismPlayer && window.prismPlayer.activateElement()", null);
    }

    static void forceActivate() {
        if (web == null) return;
        try {
            web.onResume();
            web.resumeTimers();
        } catch (Throwable ignored) {}
        activated = true;
        web.evaluateJavascript("window.prismPlayer && window.prismPlayer.activateElement()", null);
    }

    static void resume() {
        if (web != null) {
            try {
                web.onResume();
                web.resumeTimers();
            } catch (Throwable ignored) {}
            web.evaluateJavascript("if(window.prismPlayer){try{window.prismPlayer.activateElement&&window.prismPlayer.activateElement();}catch(e){}window.prismPlayer.resume&&window.prismPlayer.resume();}", null);
        }
    }

    // ---- click-free song switches ----
    private static boolean fadeInPending;
    private static int fadeSeq;
    private static String lastStateId = "", fadeFromId = "";
    private static String prevSdkId = "";
    private static long prevSdkPos, prevSdkDur;
    private static boolean prevSdkPaused = true;
    private static Player.Track prevSdkTrack;

    static void switchTrack(Runnable send) { switchTrack(Player.playing, send); }

    /**
     * Click-free switch without the wait: only fades when another song is actually playing on this device.
     * On first play (or from paused), skips the fade-out/fade-in completely and ensures volume is 1.0 so audio starts
     * immediately without an extra ramp delay.
     */
    static void switchTrack(boolean wasPlaying, Runnable send) {
        if (web == null || !ready() || !wasPlaying || !deviceId.equals(Player.deviceId)) {
            if (web != null && ready()) web.evaluateJavascript("window.prismRestoreVol && window.prismRestoreVol()", null);
            fadeInPending = false;
            send.run();
            return;
        }
        final int seq = ++fadeSeq;
        fadeFromId = lastStateId;
        fadeInPending = true;
        web.evaluateJavascript("window.prismFade && window.prismFade(0, 110, 'out')", null);
        send.run();
        // fallback if no state with the new song arrives
        Spotify.MAIN.postDelayed(() -> { if (seq == fadeSeq) fadeIn(); }, 900);
    }

    /** Silently registers Prism as the active Connect device when nothing else is playing, cutting first-play latency. */
    private static void preTransfer(String id) {
        if (id == null || !Spotify.loggedIn() || Spotify.fixtures != null) return;
        if (Player.playing || Player.hasDevice || LocalMusic.isLocal(Player.track)) return;
        try {
            JSONObject b = new JSONObject().put("device_ids", new JSONArray().put(id)).put("play", false);
            Spotify.sendPlay("PUT", "/me/player", b.toString(), new Spotify.Cb() {
                @Override public void ok(JSONObject o) {
                    if (Player.deviceId == null) Player.deviceId = id;
                    Player.hasDevice = true;
                }
            });
        } catch (Exception ignored) {}
    }

    /** The sleep timer's fade; a song starting meanwhile goes back to full volume by itself. */
    static void setGain(float g) {
        if (web == null) return;
        web.evaluateJavascript(g >= 1f ? "window.prismRestoreVol && window.prismRestoreVol()"
                : "window.prismFade && window.prismFade(" + g + ", 240, 'sleep')", null);
    }

    static void restoreVolume() {
        fadeInPending = false;
        if (web != null) web.evaluateJavascript("window.prismRestoreVol && window.prismRestoreVol()", null);
    }

    private static void fadeIn() {
        if (!fadeInPending || web == null) return;
        fadeInPending = false;
        web.evaluateJavascript("window.prismFade && window.prismFade(1, 180, 'in')", null);
    }

    /** 5-stage Web Audio post-processing chain (Air/HighShelf/Vocal/Sub + DynamicsCompressor) for Spotify playback. */
    static void setNpuEnhancer(boolean on, float airDb, float vocalDb, float subDb, float dynK) {
        if (web == null) return;
        final float aDb = on ? airDb : 0f;
        final float vDb = on ? vocalDb : 0f;
        final float sDb = on ? subDb : 0f;
        final float compRatio = on ? (1.2f + 1.4f * dynK) : 1.0f;
        Spotify.MAIN.post(() -> {
            if (web == null) return;
            String js = "try{window.__prismNpu=" + on + ";"
                    + "if(window.__prismNpu && !window.__prismNpuHooked){window.__prismNpuHooked=true;"
                    + "var AC=window.AudioContext||window.webkitAudioContext;"
                    + "if(AC){var ctx=new AC({latencyHint:'playback'});window.__prismAc=ctx;"
                    + "var sub=ctx.createBiquadFilter();sub.type='lowshelf';sub.frequency.value=65;"
                    + "var pk=ctx.createBiquadFilter();pk.type='peaking';pk.frequency.value=3200;pk.Q.value=0.85;"
                    + "var hs=ctx.createBiquadFilter();hs.type='highshelf';hs.frequency.value=10500;"
                    + "var air=ctx.createBiquadFilter();air.type='highshelf';air.frequency.value=15500;"
                    + "var cmp=ctx.createDynamicsCompressor();cmp.threshold.value=-18;cmp.knee.value=12;cmp.attack.value=0.004;cmp.release.value=0.08;"
                    + "sub.connect(pk);pk.connect(hs);hs.connect(air);air.connect(cmp);cmp.connect(ctx.destination);"
                    + "window.__prismSub=sub;window.__prismPk=pk;window.__prismHs=hs;window.__prismAir=air;window.__prismCmp=cmp;window.__prismNpuIn=sub;}}"
                    + "if(window.__prismSub){window.__prismSub.gain.value=" + sDb + ";}"
                    + "if(window.__prismPk){window.__prismPk.gain.value=" + vDb + ";}"
                    + "if(window.__prismHs){window.__prismHs.gain.value=" + (aDb * 0.72f) + ";}"
                    + "if(window.__prismAir){window.__prismAir.gain.value=" + (aDb * 0.45f) + ";}"
                    + "if(window.__prismCmp){window.__prismCmp.ratio.value=" + compRatio + ";}"
                    + "if(window.__prismAc && window.__prismNpu){window.__prismAc.resume();}"
                    + "document.querySelectorAll('audio,video').forEach(function(el){"
                    + "if(window.__prismNpu && !el.__prismWired && window.__prismAc && window.__prismNpuIn){"
                    + "try{var s=window.__prismAc.createMediaElementSource(el);s.connect(window.__prismNpuIn);el.__prismWired=true;}catch(e){}"
                    + "}});}catch(e){}";
            web.evaluateJavascript(js, null);
        });
    }

    static final class Bridge {
        @JavascriptInterface public void faded(String nonce, String tag) {
            if (!verifyBridgeNonce(nonce)) return;
        }

        @JavascriptInterface public String token(String nonce) {
            if (!verifyBridgeNonce(nonce)) return "";
            try { return Spotify.token(); } catch (Exception e) { return ""; }
        }

        @JavascriptInterface public void onReady(String nonce, String id) {
            if (!verifyBridgeNonce(nonce)) return;
            Spotify.MAIN.post(() -> {
                reconnectAttempts = 0;
                failed = false;
                error = null;
                deviceId = id;
                activate();
                if (web != null) NpuAudio.apply(web.getContext());
                List<Runnable> l = new ArrayList<>(waiting);
                waiting.clear();
                for (Runnable r : l) r.run();
                if (l.isEmpty()) preTransfer(id);
            });
        }

        @JavascriptInterface public void onNotReady(String nonce, String id) {
            if (!verifyBridgeNonce(nonce)) return;
            Spotify.MAIN.post(() -> {
                if (id.equals(deviceId)) deviceId = null;
                long now = android.os.SystemClock.elapsedRealtime();
                if (now - lastReconnectMs > 30_000L) reconnectAttempts = 0;
                if (web != null && !failed && Spotify.loggedIn() && reconnectAttempts < 3 && now - lastReconnectMs > 3000L) {
                    reconnectAttempts++;
                    lastReconnectMs = now;
                    Spotify.MAIN.postDelayed(() -> {
                        if (web != null && deviceId == null && Spotify.loggedIn()) {
                            web.evaluateJavascript("window.prismPlayer && window.prismPlayer.connect()", null);
                        }
                    }, 3500L);
                }
            });
        }

        @JavascriptInterface public void onError(String nonce, String msg) {
            if (!verifyBridgeNonce(nonce)) return;
            Spotify.MAIN.post(() -> {
                error = msg;
                if (msg != null && msg.startsWith("authentication") && Spotify.loggedIn() && reconnectAttempts < 2) {
                    reconnectAttempts++;
                    if (Spotify.prefs != null) Spotify.prefs.edit().putLong("expires_at", 0L).apply();
                    Spotify.prewarm();
                    Spotify.MAIN.postDelayed(() -> {
                        if (web != null && Spotify.loggedIn()) {
                            web.evaluateJavascript("window.prismPlayer && window.prismPlayer.connect()", null);
                        }
                    }, 2200L);
                    return;
                }
                if (msg != null && (msg.startsWith("initialization") || msg.startsWith("account") || msg.startsWith("authentication"))) failed = true;
            });
        }

        @JavascriptInterface public void onState(String nonce, String json) {
            if (!verifyBridgeNonce(nonce)) return;
            Spotify.MAIN.post(() -> {
                try {
                    applyState(json);
                } catch (Exception ignored) {}
                // Do NOT call Player.refresh() on every SDK state event: SDK already pushes full track/position/pause state with 0 Web API calls!
            });
        }

        private void applyState(String json) throws org.json.JSONException {
            JSONObject o = new JSONObject(json);
            String sid = o.optString("id");
            boolean newSong = !sid.isEmpty() && !sid.equals(fadeFromId);
            lastStateId = sid;
            // the new song is running (a different track, or the same one restarted): bring the level back
            if (fadeInPending && !o.optBoolean("paused") && (newSong || o.optLong("position") < 2000))
                Spotify.MAIN.postDelayed(SpotifyWeb::fadeIn, 40);
            if (Player.local() || Player.ytm() || !ready()) return;
            if (Player.deviceId == null || deviceId.equals(Player.deviceId)) {
                applyThisDevice(o, sid);
            }
        }

        private void applyThisDevice(JSONObject o, String sid) throws org.json.JSONException {
            Player.deviceId = deviceId;
            Player.hasDevice = true;
            boolean wasPlaying = Player.playing;
            boolean pausedNow = o.optBoolean("paused");
            long posNow = o.optLong("position");
            long durNow = o.optLong("duration", 0);
            int rm = o.optInt("repeat_mode", 0);
            String sdkRepeat = rm == 2 ? "track" : (rm == 1 ? "context" : "off");
            long nowMs = android.os.SystemClock.elapsedRealtime();

            // Single-track repeat safety net if Spotify SDK finishes/skips a track while repeat_mode drifted
            if (restartRepeatedTrack(rm, nowMs, pausedNow, posNow, sid)) return;
            prevSdkId = sid;
            prevSdkPaused = pausedNow;
            prevSdkPos = posNow;
            prevSdkDur = durNow;

            Player.playing = !pausedNow;
            Player.progress = posNow;
            Player.stamp = nowMs;
            Player.shuffle = o.optBoolean("shuffle", Player.shuffle);
            Player.onSpotifyRepeatObserved(sdkRepeat);
            String ctxUri = o.optString("context_uri", "");
            if (!ctxUri.isEmpty()) Player.contextUri = ctxUri;
            boolean trackChanged = false;
            if (!sid.isEmpty() && (Player.track == null || !sid.equals(Player.track.id))) {
                trackChanged = showSdkTrack(sid, o, durNow, trackChanged);
            } else if (Player.track != null && durNow > 0 && Player.track.duration <= 0) {
                Player.track.duration = durNow;
            }
            if (Player.track != null && sid.equals(Player.track.id)) prevSdkTrack = Player.track;
            announceState(trackChanged, sid, pausedNow, posNow, durNow, wasPlaying);
        }

        private void announceState(boolean trackChanged, String sid, boolean pausedNow, long posNow, long durNow, boolean wasPlaying) {
            if (trackChanged) {
                for (Runnable r : new ArrayList<>(Player.trackListeners)) r.run();
                Spotify.MAIN.postDelayed(Player::checkLiked, 800);
            }
            Player.notifyAll0();
            UnifiedPlaylist.onSpotifyWebState(sid, pausedNow, posNow, durNow);
            if (ctx != null && (Player.playing || wasPlaying)) {
                LocalMusic.PlaybackService.claimControl(ctx.getApplicationContext());
            }
        }

        private boolean restartRepeatedTrack(int rm, long nowMs, boolean pausedNow, long posNow, String sid) {
            if ("track".equals(Player.wantedRepeat()) && rm != 2 && !UnifiedPlaylist.isActive()
                    && nowMs - Player.lastUserSkipMs > 3000L && !prevSdkId.isEmpty() && prevSdkDur > 5000L) {
                boolean endedHere = pausedNow && posNow == 0L && !prevSdkPaused && prevSdkPos >= prevSdkDur - 3500L && sid.equals(prevSdkId);
                boolean autoSkipped = !sid.isEmpty() && !sid.equals(prevSdkId) && prevSdkPos >= prevSdkDur - 4000L
                        && prevSdkTrack != null && prevSdkTrack.uri != null;
                if (endedHere) {
                    prevSdkPos = 0L;
                    seekTo(0);
                    togglePlay();
                    Player.applyWantedRepeat();
                    return true;
                }
                if (autoSkipped) {
                    Player.Track loopTr = prevSdkTrack;
                    prevSdkPos = 0L;
                    prevSdkPaused = true;
                    Player.playUris(java.util.Collections.singletonList(loopTr.uri), 0, loopTr);
                    return true;
                }
            }
            return false;
        }

        private boolean showSdkTrack(String sid, JSONObject o, long durNow, boolean trackChanged) throws org.json.JSONException {
            Player.Track t = new Player.Track();
            t.id = sid;
            t.uri = o.optString("uri", "spotify:track:" + sid);
            t.name = o.optString("name", "");
            t.duration = durNow;
            t.album = o.optString("album_name", "");
            readArtistsAndCover(o, t);
            Player.track = t;
            Player.liked = false;
            trackChanged = true;
            return trackChanged;
        }

        private void readArtistsAndCover(JSONObject o, Player.Track track) throws org.json.JSONException {
            String aUri = o.optString("album_uri", "");
            track.albumUri = aUri.isEmpty() ? null : aUri;
            JSONArray ars = o.optJSONArray("artists");
            StringBuilder sb = new StringBuilder();
            if (ars != null) {
                for (int i = 0; i < ars.length(); i++) {
                    JSONObject ar = ars.optJSONObject(i);
                    if (ar == null) continue;
                    if (sb.length() > 0) sb.append(", ");
                    sb.append(ar.optString("name"));
                    if (track.artistUri == null && !ar.optString("uri").isEmpty()) track.artistUri = ar.optString("uri");
                }
            }
            track.artist = sb.toString();
            JSONArray imgs = o.optJSONArray("images");
            if (imgs != null && imgs.length() > 0) {
                JSONObject imgWrap = new JSONObject().put("images", imgs);
                track.art = Spotify.image(imgWrap, 600);
                track.artSmall = Spotify.image(imgWrap, 120);
            }
        }
    }
}
