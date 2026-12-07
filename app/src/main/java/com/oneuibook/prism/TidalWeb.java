package com.oneuibook.prism;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.MutableContextWrapper;
import android.net.Uri;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.Toast;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Locale;

/**
 * Hidden Android WebView playback engine for TIDAL.
 * Uses the official @tidal-music/player Web SDK hosted on https://prism.local/__tidal_sdk.html
 * with OAuth 2.1 PKCE credentials supplied over a 128-bit nonce-authenticated JS bridge.
 * Audio MediaSession is suppressed inside WebView so Prism's PlaybackService keeps lockscreen/volume control.
 */
final class TidalWeb {
    private TidalWeb() {}

    static WebView web;
    static boolean ready;
    static boolean failed;
    static String lastError = "";
    private static volatile String bridgeNonce = newNonce();
    private static volatile long preservePlayUntilMs;
    private static String pendingTrackId = "";
    private static long pendingSeekMs;
    private static int playGen;

    private static String newNonce() {
        byte[] b = new byte[16];
        new SecureRandom().nextBytes(b);
        return android.util.Base64.encodeToString(b, android.util.Base64.NO_WRAP | android.util.Base64.URL_SAFE | android.util.Base64.NO_PADDING);
    }

    static boolean verifyNonce(String candidate) {
        String cur = bridgeNonce;
        if (cur == null || candidate == null) return false;
        return MessageDigest.isEqual(cur.getBytes(StandardCharsets.UTF_8), candidate.getBytes(StandardCharsets.UTF_8));
    }

    private static final String TIDAL_SDK_VER = "0.20.1";

    static boolean isAllowedCdnRequest(Uri u) {
        if (u == null || !"https".equalsIgnoreCase(u.getScheme())) return false;
        String host = u.getHost();
        if (host == null) return false;
        String h = host.toLowerCase(Locale.ROOT);
        String p = u.getPath() == null ? "" : u.getPath();
        if ("esm.sh".equals(h)) {
            return ("/@tidal-music/player@" + TIDAL_SDK_VER).equals(p)
                    || p.startsWith("/@tidal-music/player@" + TIDAL_SDK_VER + "/")
                    || p.startsWith("/@tidal-music/") && p.contains("@")
                    || p.startsWith("/v") && p.contains("/@tidal-music/")
                    || "/node/process.mjs".equals(p);
        }
        if ("unpkg.com".equals(h)) {
            return p.startsWith("/@tidal-music/player@" + TIDAL_SDK_VER + "/");
        }
        return true;
    }

    static boolean isTrustedOrigin(Uri org) {
        if (org == null || !"https".equalsIgnoreCase(org.getScheme())) return false;
        String host = org.getHost();
        if (host == null) return false;
        String h = host.toLowerCase(Locale.ROOT);
        return "prism.local".equals(h)
                || "tidal.com".equals(h) || h.endsWith(".tidal.com")
                || "esm.sh".equals(h)
                || "unpkg.com".equals(h);
    }

    private static final class TidalWebView extends WebView {
        TidalWebView(Context c) { super(c); }

        @Override protected void onWindowVisibilityChanged(int visibility) {
            super.onWindowVisibilityChanged((Player.playing || SystemClock.elapsedRealtime() < preservePlayUntilMs)
                    ? View.VISIBLE : visibility);
        }

        @Override protected void onVisibilityChanged(View changedView, int visibility) {
            super.onVisibilityChanged(changedView, (Player.playing || SystemClock.elapsedRealtime() < preservePlayUntilMs)
                    ? View.VISIBLE : visibility);
        }

        @Override public void onPause() {
            if (Player.playing || SystemClock.elapsedRealtime() < preservePlayUntilMs) return;
            super.onPause();
        }
    }

    private static final String HTML = "<!DOCTYPE html><html><head><meta charset='utf-8'>"
            + "<script>try{Object.defineProperty(navigator,'mediaSession',{configurable:true,get:function(){return {"
            + "metadata:null,playbackState:'none',setActionHandler:function(){},setPositionState:function(){}"
            + "};}});}catch(e){}</script>"
            + "<script type='module'>\n"
            + "const __N = '__PRISM_TIDAL_NONCE__';\n"
            + "let playerMod = null; let ready = false; let curGen = 0; let endedGen = -1; let curDurMs = 0;\n"
            + "async function boot(){\n"
            + "  try {\n"
            + "    const urls = ['https://esm.sh/@tidal-music/player@" + TIDAL_SDK_VER + "', 'https://unpkg.com/@tidal-music/player@" + TIDAL_SDK_VER + "/dist/index.js'];\n"
            + "    let lastErr = null;\n"
            + "    for (const u of urls) {\n"
            + "      try { playerMod = await import(u); if (playerMod) break; } catch(e) { lastErr = e; }\n"
            + "    }\n"
            + "    if (!playerMod) throw (lastErr || new Error('TIDAL SDK unavailable'));\n"
            + "    const credProvider = {\n"
            + "      bus: function(fn){ return { unsubscribe: function(){} }; },\n"
            + "      getCredentials: async function(){\n"
            + "        const raw = PrismTidal.credentials(__N);\n"
            + "        const c = JSON.parse(raw || '{}');\n"
            + "        return { clientId: c.clientId || '', token: c.token || '', expires: c.expires || (Date.now()+3600000), requestedScopes: (c.scopes||'').split(' ') };\n"
            + "      }\n"
            + "    };\n"
            + "    if (playerMod.setCredentialsProvider) playerMod.setCredentialsProvider(credProvider);\n"
            + "    if (playerMod.setEventSender) playerMod.setEventSender({ sendEvent: async function(){} });\n"
            + "    if (playerMod.events) {\n"
            + "      const onEv = (name, fn) => { try { playerMod.events.addEventListener(name, fn); } catch(e) { try { playerMod.events.on(name, fn); } catch(_) {} } };\n"
            + "      onEv('ended', () => { if (endedGen !== curGen) { endedGen = curGen; PrismTidal.onEnded(__N, curGen); } });\n"
            + "      onEv('media-product-transition', (ev) => {\n"
            + "        try { const d = ev && ev.detail && ev.detail.playbackContext && ev.detail.playbackContext.actualDuration;\n"
            + "          if (d > 0) curDurMs = Math.round(d * 1000); } catch(_) {}\n"
            + "      });\n"
            + "      onEv('playback-state-change', () => pushState());\n"
            + "      onEv('error', (ev) => { try { const m = ev && ev.detail && (ev.detail.message || ev.detail.errorCode); if (m) PrismTidal.onError(__N, String(m)); } catch(_) {} });\n"
            + "    }\n"
            + "    ready = true;\n"
            + "    PrismTidal.onReady(__N);\n"
            + "    setInterval(pushState, 600);\n"
            + "  } catch(err) {\n"
            + "    PrismTidal.onError(__N, String(err && err.message || err));\n"
            + "  }\n"
            + "}\n"
            + "function pushState(){\n"
            + "  if (!ready || !playerMod) return;\n"
            + "  try {\n"
            + "    const st = playerMod.getPlaybackState ? playerMod.getPlaybackState() : 'IDLE';\n"
            + "    const posSec = playerMod.getAssetPosition ? playerMod.getAssetPosition() : 0;\n"
            + "    const playing = (st === 'PLAYING');\n"
            + "    PrismTidal.onState(__N, curGen, playing, Math.round((posSec||0)*1000), curDurMs);\n"
            + "  } catch(_) {}\n"
            + "}\n"
            + "window.__tidalLoad = async function(trackId, seekMs, gen){\n"
            + "  curGen = gen; endedGen = -1; curDurMs = 0;\n"
            + "  if (!ready || !playerMod) { PrismTidal.onError(__N, 'SDK not ready'); return; }\n"
            + "  try {\n"
            + "    await playerMod.load({ productId: String(trackId), productType: 'track', sourceId: '', sourceType: '' }, Math.max(0, (seekMs||0)/1000));\n"
            + "    await playerMod.play();\n"
            + "    pushState();\n"
            + "  } catch(e) { PrismTidal.onError(__N, String(e && e.message || e)); }\n"
            + "};\n"
            + "window.__tidalPlay = function(){ try{ playerMod && playerMod.play && playerMod.play(); }catch(e){} };\n"
            + "window.__tidalPause = function(){ try{ playerMod && playerMod.pause && playerMod.pause(); }catch(e){} };\n"
            + "window.__tidalSeek = function(ms){ try{ playerMod && playerMod.seek && playerMod.seek(Math.max(0, ms/1000)); }catch(e){} };\n"
            + "window.__tidalVol = function(v){ try{ playerMod && playerMod.setVolumeLevel && playerMod.setVolumeLevel(Math.max(0, Math.min(1, v))); }catch(e){} };\n"
            + "boot();\n"
            + "</script></head><body></body></html>";

    @SuppressLint("SetJavaScriptEnabled")
    static void ensureStarted(Context ctx, ViewGroup host) {
        if (ctx == null) return;
        if (web != null) {
            attach(ctx, host);
            return;
        }
        try {
            bridgeNonce = newNonce();
            ready = false;
            failed = false;
            lastError = "";
            WebView w = new TidalWebView(new MutableContextWrapper(ctx.getApplicationContext()));
            WebSettings s = w.getSettings();
            s.setJavaScriptEnabled(true);
            s.setDomStorageEnabled(true);
            s.setMediaPlaybackRequiresUserGesture(false);
            s.setCacheMode(WebSettings.LOAD_DEFAULT);
            w.setLayerType(View.LAYER_TYPE_HARDWARE, null);
            w.setWebChromeClient(new WebChromeClient() {
                @Override public void onPermissionRequest(PermissionRequest r) {
                    if (r == null) return;
                    if (!isTrustedOrigin(r.getOrigin())) { r.deny(); return; }
                    for (String res : r.getResources()) {
                        if (PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID.equals(res)) {
                            r.grant(new String[]{PermissionRequest.RESOURCE_PROTECTED_MEDIA_ID});
                            return;
                        }
                    }
                    r.deny();
                }
            });
            w.setWebViewClient(new WebViewClient() {
                @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
                    return req == null || !isTrustedOrigin(req.getUrl());
                }
                @Override public android.webkit.WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest req) {
                    Uri u = req == null ? null : req.getUrl();
                    if (u != null && !isAllowedCdnRequest(u)) {
                        return new android.webkit.WebResourceResponse("text/plain", "UTF-8", 403, "Forbidden",
                                java.util.Collections.emptyMap(), new java.io.ByteArrayInputStream(new byte[0]));
                    }
                    return super.shouldInterceptRequest(view, req);
                }
            });
            w.addJavascriptInterface(new Bridge(), "PrismTidal");
            web = w;
            attach(ctx, host);
            String html = HTML.replace("__PRISM_TIDAL_NONCE__", bridgeNonce);
            w.loadDataWithBaseURL("https://prism.local/__tidal_sdk.html", html, "text/html", "UTF-8", null);
        } catch (Throwable t) {
            failed = true;
            lastError = t.getMessage() == null ? "WebView init failed" : t.getMessage();
        }
    }

    static void attach(Context ctx, ViewGroup host) {
        if (web == null) return;
        if (web.getContext() instanceof MutableContextWrapper && ctx != null) {
            ((MutableContextWrapper) web.getContext()).setBaseContext(ctx);
        }
        if (host != null && web.getParent() != host) {
            ViewGroup old = (ViewGroup) web.getParent();
            if (old != null) old.removeView(web);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(2, 2);
            lp.leftMargin = -10;
            lp.topMargin = -10;
            host.addView(web, 0, lp);
        }
    }

    static void detach(Context ctx) {
        if (web == null) return;
        ViewGroup p = (ViewGroup) web.getParent();
        if (p != null) p.removeView(web);
        if (web.getContext() instanceof MutableContextWrapper && ctx != null) {
            ((MutableContextWrapper) web.getContext()).setBaseContext(ctx.getApplicationContext());
        }
    }

    static void setBackground(boolean bg) {
        if (web == null) return;
        try {
            if (bg && !Player.playing) web.onPause();
            else if (!bg) { web.onResume(); web.resumeTimers(); }
        } catch (Throwable ignored) {}
    }

    static void wakeForBackground() {
        preservePlayUntilMs = SystemClock.elapsedRealtime() + 15_000L;
        if (web != null) {
            try { web.onResume(); web.resumeTimers(); } catch (Throwable ignored) {}
        }
    }

    static void playTrack(Context ctx, ViewGroup host, String trackId, long seekMs) {
        if (trackId == null || trackId.isEmpty()) return;
        wakeForBackground();
        ensureStarted(ctx, host);
        pendingTrackId = trackId;
        pendingSeekMs = Math.max(0L, seekMs);
        playGen++;
        if (ready && web != null) {
            dispatchLoad(pendingTrackId, pendingSeekMs, playGen);
        }
    }

    private static void dispatchLoad(String tid, long seekMs, int gen) {
        if (web == null || tid == null || tid.isEmpty()) return;
        String safe = tid.replaceAll("[^A-Za-z0-9_-]", "");
        web.evaluateJavascript("window.__tidalLoad && window.__tidalLoad('" + safe + "'," + seekMs + "," + gen + ")", null);
    }

    static void play() {
        wakeForBackground();
        if (web != null) web.evaluateJavascript("window.__tidalPlay && window.__tidalPlay()", null);
    }

    static void pause() {
        if (web != null) web.evaluateJavascript("window.__tidalPause && window.__tidalPause()", null);
    }

    static void seek(long ms) {
        if (web != null) web.evaluateJavascript("window.__tidalSeek && window.__tidalSeek(" + Math.max(0L, ms) + ")", null);
    }

    static void stop() {
        ready = false;
        pendingTrackId = "";
        if (web != null) {
            try {
                ViewGroup p = (ViewGroup) web.getParent();
                if (p != null) p.removeView(web);
                web.destroy();
            } catch (Throwable ignored) {}
            web = null;
        }
    }

    private static final class Bridge {
        @JavascriptInterface public String credentials(String nonce) {
            if (!verifyNonce(nonce)) return "{}";
            try {
                String tok = Tidal.validAccessTokenSync();
                return new org.json.JSONObject()
                        .put("clientId", Tidal.clientId())
                        .put("token", tok)
                        .put("expires", Tidal.tokenExpiresAt())
                        .put("scopes", Tidal.SCOPES)
                        .toString();
            } catch (Throwable ignored) {
                return "{}";
            }
        }

        @JavascriptInterface public void onReady(String nonce) {
            if (!verifyNonce(nonce)) return;
            Spotify.MAIN.post(() -> {
                ready = true;
                failed = false;
                if (pendingTrackId != null && !pendingTrackId.isEmpty() && Player.tidal()) {
                    dispatchLoad(pendingTrackId, pendingSeekMs, playGen);
                }
            });
        }

        @JavascriptInterface public void onState(String nonce, int gen, boolean playing, long posMs, long durMs) {
            if (!verifyNonce(nonce)) return;
            Spotify.MAIN.post(() -> {
                if (gen != playGen || !Player.tidal()) return;
                Player.playing = playing;
                Player.progress = Math.max(0L, posMs);
                if (durMs > 0 && Player.track != null) Player.track.duration = durMs;
                Player.stamp = SystemClock.elapsedRealtime();
                Player.notifyAll0();
            });
        }

        @JavascriptInterface public void onEnded(String nonce, int gen) {
            if (!verifyNonce(nonce)) return;
            Spotify.MAIN.post(() -> {
                if (gen != playGen || !Player.tidal()) return;
                Tidal.onTrackEnded();
            });
        }

        @JavascriptInterface public void onError(String nonce, String msg) {
            if (!verifyNonce(nonce)) return;
            Spotify.MAIN.post(() -> {
                lastError = msg == null ? "" : msg;
                if (Player.tidal()) {
                    Player.playing = false;
                    Player.notifyAll0();
                    if (Player.activity != null) {
                        Toast.makeText(Player.activity,
                                Player.activity.getString(R.string.tidal_playback_error), Toast.LENGTH_SHORT).show();
                    }
                }
            });
        }
    }
}
