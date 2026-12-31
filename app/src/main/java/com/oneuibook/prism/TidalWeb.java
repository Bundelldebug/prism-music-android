package com.oneuibook.prism;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.MutableContextWrapper;
import android.net.Uri;
import android.os.SystemClock;
import android.util.Log;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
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
 *
 * Supports two playback backends:
 * 1) Official TIDAL Web Player (tidal.com) when the user signs in via Settings -> TIDAL account
 *    (full-track playback using the user's paid subscription, mirroring YouTubeMusic).
 * 2) Official @tidal-music/player Web SDK hosted on https://prism.local/__tidal_sdk.html
 *    with OAuth 2.1 PKCE credentials supplied over a 128-bit nonce-authenticated JS bridge.
 *
 * Navigator MediaSession is suppressed inside WebView so Prism's PlaybackService retains lockscreen
 * and hardware volume control.
 */
final class TidalWeb {
    private TidalWeb() {}

    private static final String TAG = "PrismTidal";
    static WebView web;
    static boolean ready;
    static boolean failed;
    static boolean webPlayerMode;
    static String lastError = "";
    private static volatile String bridgeNonce = newNonce();
    private static volatile long preservePlayUntilMs;
    private static String pendingTrackId = "";
    private static String pendingAlbumId = "";
    private static long pendingSeekMs;
    private static int playGen;
    private static int lastPreviewGen = -1;
    private static boolean previewHintShown;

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
        if (u == null) return false;
        String scheme = u.getScheme();
        if ("data".equalsIgnoreCase(scheme) || "blob".equalsIgnoreCase(scheme)) return true;
        if (!"https".equalsIgnoreCase(scheme)) return false;
        String host = u.getHost();
        if (host == null) return false;
        String h = host.toLowerCase(Locale.ROOT);
        String p = u.getPath() == null ? "" : u.getPath();
        if ("cdn.jsdelivr.net".equals(h)) {
            return p.startsWith("/npm/@tidal-music/player@" + TIDAL_SDK_VER + "/dist/");
        }
        if ("unpkg.com".equals(h)) {
            return p.startsWith("/@tidal-music/player@" + TIDAL_SDK_VER + "/");
        }
        if ("esm.sh".equals(h)) {
            return ("/@tidal-music/player@" + TIDAL_SDK_VER).equals(p)
                    || p.startsWith("/@tidal-music/player@" + TIDAL_SDK_VER + "/")
                    || (p.startsWith("/@tidal-music/") && p.contains("@"))
                    || (p.startsWith("/v") && p.contains("/@tidal-music/"))
                    || p.startsWith("/node/");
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
                || "cdn.jsdelivr.net".equals(h)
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

        @Override public boolean onTouchEvent(MotionEvent event) { return false; }
        @Override public boolean onInterceptTouchEvent(MotionEvent ev) { return false; }
    }

    // ------------------------------------------------------------------ Mode 1: Official tidal.com Web Player JS bridge
    private static final String WEB_BRIDGE_JS = "(function(){\n"
            + "const __N = '__PRISM_TIDAL_NONCE__';\n"
            + "if (window.__prismTidalWebHooked) {\n"
            + "  try { PrismTidal.onReady(__N); } catch(_) {}\n"
            + "  return;\n"
            + "}\n"
            + "window.__prismTidalWebHooked = true;\n"
            + "try {\n"
            + "  if (navigator.mediaSession) {\n"
            + "    navigator.mediaSession.metadata = null;\n"
            + "    navigator.mediaSession.playbackState = 'none';\n"
            + "  }\n"
            + "} catch(_) {}\n"
            + "const mediaSet = new Set();\n"
            + "try {\n"
            + "  const origPlay = HTMLMediaElement.prototype.play;\n"
            + "  HTMLMediaElement.prototype.play = function(){\n"
            + "    try { mediaSet.add(this); } catch(_) {}\n"
            + "    return origPlay.apply(this, arguments);\n"
            + "  };\n"
            + "} catch(_) {}\n"
            + "let cachedStore = null;\n"
            + "function findStore(){\n"
            + "  if (cachedStore && cachedStore.dispatch && cachedStore.getState) return cachedStore;\n"
            + "  try {\n"
            + "    const els = document.body ? document.body.querySelectorAll('*') : [];\n"
            + "    for (let i = 0; i < els.length && i < 400; i++) {\n"
            + "      const el = els[i];\n"
            + "      const fk = Object.keys(el).find(k => k.startsWith('__reactFiber'));\n"
            + "      if (!fk) continue;\n"
            + "      let f = el[fk];\n"
            + "      while (f) {\n"
            + "        const st = f.memoizedProps && f.memoizedProps.store;\n"
            + "        if (st && typeof st.dispatch === 'function' && typeof st.getState === 'function') {\n"
            + "          cachedStore = st;\n"
            + "          return st;\n"
            + "        }\n"
            + "        f = f.return;\n"
            + "      }\n"
            + "    }\n"
            + "  } catch(_) {}\n"
            + "  return null;\n"
            + "}\n"
            + "function dispatchRedux(type, payload){\n"
            + "  const st = findStore();\n"
            + "  if (!st) return false;\n"
            + "  try { st.dispatch(payload === undefined ? { type } : { type, payload }); return true; } catch(_) { return false; }\n"
            + "}\n"
            + "function allPlayers(){\n"
            + "  const out = [];\n"
            + "  try { document.querySelectorAll('video, audio').forEach(p => out.push(p)); } catch(_) {}\n"
            + "  mediaSet.forEach(p => { if (out.indexOf(p) < 0) out.push(p); });\n"
            + "  return out;\n"
            + "}\n"
            + "function getActivePlayer(){\n"
            + "  const list = allPlayers();\n"
            + "  return list.find(p => !p.paused && Number.isFinite(p.duration) && p.duration > 0)\n"
            + "      || list.find(p => Number.isFinite(p.duration) && p.duration > 0)\n"
            + "      || document.getElementById('video-one')\n"
            + "      || list[0] || null;\n"
            + "}\n"
            + "function pauseAllMedia(){\n"
            + "  dispatchRedux('playbackControls/PAUSE');\n"
            + "  try { const b = document.querySelector('[data-test=\"pause\"]'); if (b) b.click(); } catch(_) {}\n"
            + "  allPlayers().forEach(p => { try { if (!p.paused) p.pause(); } catch(_) {} });\n"
            + "}\n"
            + "function findTrackRow(tid){\n"
            + "  const esc = (window.CSS && CSS.escape) ? CSS.escape(tid) : tid.replace(/\"/g, '');\n"
            + "  let row = document.querySelector('[data-test=\"tracklist-row\"][data-track-id=\"' + esc + '\"]')\n"
            + "         || document.querySelector('[data-track-id=\"' + esc + '\"]');\n"
            + "  if (!row) {\n"
            + "    const link = document.querySelector('a[href*=\"/track/' + esc + '\"]');\n"
            + "    if (link) row = link.closest('[data-test=\"tracklist-row\"], [role=\"row\"], tr') || link.parentElement;\n"
            + "  }\n"
            + "  return row;\n"
            + "}\n"
            + "function findRowPlayBtn(row){\n"
            + "  if (!row) return null;\n"
            + "  return row.querySelector('[data-test=\"play-button\"], button[data-test*=\"play\"], [role=\"button\"][data-test*=\"play\"]');\n"
            + "}\n"
            + "let curGen = 0, targetId = '', sawTarget = false, clickedGen = -1, endedGen = -1;\n"
            + "let reportedCtxGen = -1, hardNavGen = -1, pendingSeekSec = 0, loadTimer = null;\n"
            + "function triggerRowPlay(row){\n"
            + "  try { row.scrollIntoView({ block: 'center' }); } catch(_) {}\n"
            + "  const btn = findRowPlayBtn(row);\n"
            + "  if (btn) { btn.click(); return; }\n"
            + "  row.dispatchEvent(new MouseEvent('dblclick', { bubbles: true, cancelable: true }));\n"
            + "}\n"
            + "window.__tidalLoad = function(trackId, seekMs, gen, albumId){\n"
            + "  curGen = gen; targetId = String(trackId || ''); sawTarget = false;\n"
            + "  clickedGen = -1; endedGen = -1; reportedCtxGen = -1; pendingSeekSec = Math.max(0, (seekMs||0)/1000);\n"
            + "  if (loadTimer) { clearInterval(loadTimer); loadTimer = null; }\n"
            + "  pauseAllMedia();\n"
            + "  const existingRow = findTrackRow(targetId);\n"
            + "  const desiredPath = '/track/' + encodeURIComponent(targetId);\n"
            + "  if (!existingRow && location.pathname !== desiredPath && !location.pathname.endsWith('/track/' + targetId)) {\n"
            + "    try {\n"
            + "      history.pushState({}, '', desiredPath);\n"
            + "      window.dispatchEvent(new PopStateEvent('popstate', { state: {} }));\n"
            + "    } catch(_) {}\n"
            + "  }\n"
            + "  const startAt = Date.now();\n"
            + "  let dblRetryAt = 0;\n"
            + "  loadTimer = setInterval(() => {\n"
            + "    if (gen !== curGen) { clearInterval(loadTimer); loadTimer = null; return; }\n"
            + "    const elapsed = Date.now() - startAt;\n"
            + "    const st = findStore();\n"
            + "    const pb = st && st.getState() && st.getState().playbackControls;\n"
            + "    const curProd = pb && pb.mediaProduct ? String(pb.mediaProduct.productId || '') : '';\n"
            + "    const curPb = pb ? String(pb.playbackState || '') : '';\n"
            + "    if (curProd === targetId && (curPb === 'PLAYING' || curPb === 'STALLED')) {\n"
            + "      sawTarget = true;\n"
            + "      clearInterval(loadTimer); loadTimer = null;\n"
            + "      return;\n"
            + "    }\n"
            + "    const row = findTrackRow(targetId);\n"
            + "    if (row) {\n"
            + "      if (clickedGen !== gen) {\n"
            + "        clickedGen = gen;\n"
            + "        triggerRowPlay(row);\n"
            + "        dblRetryAt = Date.now() + 1800;\n"
            + "      } else if (dblRetryAt > 0 && Date.now() > dblRetryAt && !sawTarget) {\n"
            + "        dblRetryAt = 0;\n"
            + "        row.dispatchEvent(new MouseEvent('dblclick', { bubbles: true, cancelable: true }));\n"
            + "        const btn = findRowPlayBtn(row); if (btn) btn.click();\n"
            + "      }\n"
            + "    } else if (elapsed > 4500 && hardNavGen !== gen && location.pathname.indexOf(targetId) < 0) {\n"
            + "      hardNavGen = gen;\n"
            + "      const base = location.origin || 'https://tidal.com';\n"
            + "      const fbUrl = albumId ? (base + '/album/' + encodeURIComponent(albumId) + '/track/' + encodeURIComponent(targetId)) : (base + '/track/' + encodeURIComponent(targetId));\n"
            + "      clearInterval(loadTimer); loadTimer = null;\n"
            + "      location.href = fbUrl;\n"
            + "      return;\n"
            + "    }\n"
            + "    if (elapsed > 14000) {\n"
            + "      clearInterval(loadTimer); loadTimer = null;\n"
            + "      if (!sawTarget) PrismTidal.onError(__N, 'Track row not found on tidal.com');\n"
            + "    }\n"
            + "  }, 250);\n"
            + "};\n"
            + "window.__tidalPlay = function(){\n"
            + "  if (!dispatchRedux('playbackControls/PLAY')) {\n"
            + "    const b = document.querySelector('[data-test=\"play\"]');\n"
            + "    if (b) b.click();\n"
            + "    else { const me = getActivePlayer(); if (me) me.play().catch(()=>{}); }\n"
            + "  }\n"
            + "};\n"
            + "window.__tidalPause = function(){ pauseAllMedia(); };\n"
            + "window.__tidalSeek = function(ms){\n"
            + "  const sec = Math.max(0, (ms || 0) / 1000);\n"
            + "  if (!dispatchRedux('playbackControls/SEEK', sec)) {\n"
            + "    const me = getActivePlayer(); if (me) me.currentTime = sec;\n"
            + "  }\n"
            + "};\n"
            + "let prismGain = 1;\n"
            + "window.__prismGain = function(g){ prismGain = Math.max(0, Math.min(1, g)); const me = getActivePlayer(); if (me) me.volume = prismGain; };\n"
            + "window.__tidalVol = function(v){\n"
            + "  const pct = Math.round(Math.max(0, Math.min(1, v)) * 100);\n"
            + "  dispatchRedux('playbackControls/SET_VOLUME', { volume: pct });\n"
            + "};\n"
            + "window.__tidalQuality = function(){};\n"
            // B1B8 battery: hidden and well before the end of the song, looking every 2 s is enough
            + "function fmtOf(c){\n"
            + "  if(!c) return '';\n"
            + "  const q = String(c.actualAudioQuality || ''), k = String(c.codec || '').toLowerCase(), less = q.indexOf('LOSSLESS') >= 0;\n"
            + "  const name = k.indexOf('flac') >= 0 ? 'FLAC' : (k.indexOf('mp4a') >= 0 || k === 'aac') ? 'AAC' : k ? k.toUpperCase() : less ? 'FLAC' : q ? 'AAC' : '';\n"
            + "  if(!name) return '';\n"
            + "  const bits = Number(c.bitDepth) || (q === 'LOSSLESS' ? 16 : 0), rate = Number(c.sampleRate) || (q === 'LOSSLESS' ? 44100 : 0);\n"
            + "  const res = [name !== 'AAC' && bits ? bits + 'bit' : '', rate ? Math.round(rate / 100) / 10 + 'kHz' : ''].filter(Boolean).join(' / ');\n"
            + "  return [name, name === 'AAC' && q === 'HIGH' ? '320kbps' : name === 'AAC' && q === 'LOW' ? '96kbps' : '', res].filter(Boolean).join(' · ');\n"
            + "}\n"
            + "const watch = () => {\n"
            + "  try {\n"
            + "    if (navigator.mediaSession) { navigator.mediaSession.metadata = null; navigator.mediaSession.playbackState = 'none'; }\n"
            + "  } catch(_) {}\n"
            + "  if (curGen <= 0 || !targetId) return;\n"
            + "  try {\n"
            + "    const st = findStore();\n"
            + "    const pb = st && st.getState() && st.getState().playbackControls;\n"
            + "    const prodId = pb && pb.mediaProduct ? String(pb.mediaProduct.productId || '') : '';\n"
            + "    const pbState = pb ? String(pb.playbackState || '') : '';\n"
            + "    const ctx = pb && pb.playbackContext;\n"
            + "    const me = getActivePlayer();\n"
            + "    if (me) { if (me.muted) me.muted = false; if (me.volume !== prismGain) me.volume = prismGain; }\n"
            + "    if (pb && typeof pb.volume === 'number' && pb.volume < 95) dispatchRedux('playbackControls/SET_VOLUME', { volume: 100 });\n"
            + "    if (!sawTarget) {\n"
            + "      if (prodId && prodId === targetId) sawTarget = true;\n"
            + "      else if (!prodId && clickedGen === curGen && me && !me.paused && me.readyState >= 2 && me.currentTime > 0.1) sawTarget = true;\n"
            + "    }\n"
            + "    if (!sawTarget) return;\n"
            + "    if (pendingSeekSec > 0.5 && me && me.readyState >= 2) {\n"
            + "      const s = pendingSeekSec; pendingSeekSec = 0;\n"
            + "      window.__tidalSeek(s * 1000);\n"
            + "    }\n"
            + "    const durSec = (ctx && ctx.actualDuration > 0) ? ctx.actualDuration : (me && Number.isFinite(me.duration) ? me.duration : 0);\n"
            + "    const durMs = durSec > 0 ? Math.round(durSec * 1000) : 0;\n"
            + "    const posMs = me && Number.isFinite(me.currentTime) ? Math.round(me.currentTime * 1000) : 0;\n"
            + "    PrismTidal.onFormat(__N, curGen, fmtOf(ctx));\n"
            + "    if (reportedCtxGen !== curGen && durMs > 0) {\n"
            + "      reportedCtxGen = curGen;\n"
            + "      const aq = ctx && ctx.actualAudioQuality ? String(ctx.actualAudioQuality) : '';\n"
            + "      if (aq) { try { PrismTidal.onQuality(__N, aq); } catch(_) {} }\n"
            + "    }\n"
            + "    if (endedGen !== curGen) {\n"
            + "      if (prodId && prodId !== targetId) {\n"
            + "        endedGen = curGen;\n"
            + "        pauseAllMedia();\n"
            + "        PrismTidal.onEnded(__N, curGen);\n"
            + "        return;\n"
            + "      }\n"
            + "      if (me && (me.ended || (durMs > 15000 && posMs >= durMs - 700))) {\n"
            + "        endedGen = curGen;\n"
            + "        pauseAllMedia();\n"
            + "        PrismTidal.onEnded(__N, curGen);\n"
            + "        return;\n"
            + "      }\n"
            + "    }\n"
            + "    const playing = pbState ? (pbState === 'PLAYING') : (!!me && !me.paused && !me.ended && me.readyState >= 2);\n"
            + "    PrismTidal.onState(__N, curGen, playing, posMs, durMs);\n"
            + "  } catch(_) {}\n"
            + "};\n"
            + "const pause = () => {\n"
            + "  if (!window.__prismBg) return 500;\n"
            + "  if (curGen <= 0 || !targetId) return 2000;\n"
            + "  const me = getActivePlayer();\n"
            + "  const left = sawTarget && endedGen !== curGen && me && Number.isFinite(me.duration) ? me.duration - me.currentTime : 0;\n"
            + "  return left > 6 ? 2000 : 500;\n"
            + "};\n"
            + "(function loop(){ watch(); let ms = 500; try { ms = pause(); } catch(_) {} setTimeout(loop, ms); })();\n"
            + "PrismTidal.onReady(__N);\n"
            + "})();";

    // ------------------------------------------------------------------ Mode 2: Official @tidal-music/player Web SDK HTML
    private static final String SDK_HTML = "<!DOCTYPE html><html><head><meta charset='utf-8'>"
            + "<script>try{Object.defineProperty(navigator,'mediaSession',{configurable:true,get:function(){return {"
            + "metadata:null,playbackState:'none',setActionHandler:function(){},setPositionState:function(){}"
            + "};}});}catch(e){}</script>"
            + "<script type='module'>\n"
            + "const __N = '__PRISM_TIDAL_NONCE__';\n"
            + "let playerMod = null, ready = false, curGen = 0, curTrackId = '', endedGen = -1, previewGen = -1, curDurMs = 0;\n"
            + "async function boot(){\n"
            + "  try {\n"
            + "    const urls = ['https://cdn.jsdelivr.net/npm/@tidal-music/player@" + TIDAL_SDK_VER + "/dist/index.js', 'https://unpkg.com/@tidal-music/player@" + TIDAL_SDK_VER + "/dist/index.js', 'https://esm.sh/@tidal-music/player@" + TIDAL_SDK_VER + "'];\n"
            + "    let lastErr = null;\n"
            + "    for (const u of urls) {\n"
            + "      try { playerMod = await import(u); if (playerMod) break; } catch(e) { lastErr = e; }\n"
            + "    }\n"
            + "    if (!playerMod) throw (lastErr || new Error('TIDAL SDK unavailable'));\n"
            + "    const credProvider = {\n"
            + "      bus: function(){ return { unsubscribe: function(){} }; },\n"
            + "      getCredentials: async function(){\n"
            + "        const raw = PrismTidal.credentials(__N);\n"
            + "        const c = JSON.parse(raw || '{}');\n"
            + "        return { clientId: c.clientId || '', token: c.token || '', userId: c.userId || '', expires: c.expires || (Date.now()+3600000), requestedScopes: (c.scopes||'').split(' ').filter(Boolean) };\n"
            + "      }\n"
            + "    };\n"
            + "    if (playerMod.setCredentialsProvider) playerMod.setCredentialsProvider(credProvider);\n"
            + "    if (playerMod.setEventSender) playerMod.setEventSender({ sendEvent: async function(){} });\n"
            + "    if (playerMod.setStreamingWifiAudioQuality) {\n"
            + "      const q = (PrismTidal.audioQuality && PrismTidal.audioQuality(__N)) || 'LOSSLESS';\n"
            + "      playerMod.setStreamingWifiAudioQuality(q);\n"
            + "    }\n"
            + "    if (playerMod.setVolumeLevel) playerMod.setVolumeLevel(1.0);\n"
            + "    if (playerMod.events) {\n"
            + "      const onEv = (name, fn) => { try { playerMod.events.addEventListener(name, fn); } catch(e) { try { playerMod.events.on(name, fn); } catch(_) {} } };\n"
            + "      onEv('ended', () => { if (endedGen !== curGen) { endedGen = curGen; PrismTidal.onEnded(__N, curGen); } });\n"
            + "      onEv('media-product-transition', (ev) => {\n"
            + "        try {\n"
            + "          const pc = ev && ev.detail && ev.detail.playbackContext;\n"
            + "          const d = pc && pc.actualDuration; if (d > 0) curDurMs = Math.round(d * 1000);\n"
            + "          if (pc && pc.actualAssetPresentation === 'PREVIEW' && previewGen !== curGen) {\n"
            + "            previewGen = curGen;\n"
            + "            PrismTidal.onPreview(__N, curGen, curTrackId);\n"
            + "          }\n"
            + "        } catch(_) {}\n"
            + "      });\n"
            + "      onEv('playback-state-change', () => pushState());\n"
            + "      onEv('error', (ev) => {\n"
            + "        try { const det = ev && ev.detail; PrismTidal.onError(__N, det ? JSON.stringify(det) : 'unknown sdk error'); } catch(_) {}\n"
            + "      });\n"
            + "    }\n"
            + "    ready = true;\n"
            + "    PrismTidal.onReady(__N);\n"
            + "    (function loop(){ pushState(); setTimeout(loop, window.__prismBg ? 2000 : 600); })();\n"
            + "  } catch(err) {\n"
            + "    PrismTidal.onError(__N, String(err && err.message || err));\n"
            + "  }\n"
            + "}\n"
            + "function unmuteMedia(){\n"
            + "  try {\n"
            + "    const me = playerMod && playerMod.getMediaElement ? playerMod.getMediaElement() : null;\n"
            + "    if (me) { if (me.muted) me.muted = false; if (me.volume < 0.99) me.volume = 1.0; }\n"
            + "    return me;\n"
            + "  } catch(_) { return null; }\n"
            + "}\n"
            + "function fmtOf(c){\n"
            + "  if(!c) return '';\n"
            + "  const q = String(c.actualAudioQuality || ''), k = String(c.codec || '').toLowerCase(), less = q.indexOf('LOSSLESS') >= 0;\n"
            + "  const name = k.indexOf('flac') >= 0 ? 'FLAC' : (k.indexOf('mp4a') >= 0 || k === 'aac') ? 'AAC' : k ? k.toUpperCase() : less ? 'FLAC' : q ? 'AAC' : '';\n"
            + "  if(!name) return '';\n"
            + "  const bits = Number(c.bitDepth) || (q === 'LOSSLESS' ? 16 : 0), rate = Number(c.sampleRate) || (q === 'LOSSLESS' ? 44100 : 0);\n"
            + "  const res = [name !== 'AAC' && bits ? bits + 'bit' : '', rate ? Math.round(rate / 100) / 10 + 'kHz' : ''].filter(Boolean).join(' / ');\n"
            + "  return [name, name === 'AAC' && q === 'HIGH' ? '320kbps' : name === 'AAC' && q === 'LOW' ? '96kbps' : '', res].filter(Boolean).join(' · ');\n"
            + "}\n"
            + "function pushState(){\n"
            + "  if (!ready || !playerMod) return;\n"
            + "  try {\n"
            + "    unmuteMedia();\n"
            + "    const st = playerMod.getPlaybackState ? playerMod.getPlaybackState() : 'IDLE';\n"
            + "    const posSec = playerMod.getAssetPosition ? playerMod.getAssetPosition() : 0;\n"
            + "    PrismTidal.onState(__N, curGen, st === 'PLAYING', Math.round((posSec||0)*1000), curDurMs);\n"
            + "    PrismTidal.onFormat(__N, curGen, fmtOf(playerMod.getPlaybackContext ? playerMod.getPlaybackContext() : null));\n"
            + "  } catch(_) {}\n"
            + "}\n"
            + "window.__tidalLoad = async function(trackId, seekMs, gen){\n"
            + "  curGen = gen; curTrackId = String(trackId || ''); endedGen = -1; previewGen = -1; curDurMs = 0;\n"
            + "  if (!ready || !playerMod) { PrismTidal.onError(__N, 'SDK not ready'); return; }\n"
            + "  try {\n"
            + "    if (playerMod.setVolumeLevel) playerMod.setVolumeLevel(1.0);\n"
            + "    await playerMod.load({ productId: String(trackId), productType: 'track', sourceId: '', sourceType: '' }, Math.max(0, (seekMs||0)/1000));\n"
            + "    const pc = playerMod.getPlaybackContext ? playerMod.getPlaybackContext() : null;\n"
            + "    if (pc) {\n"
            + "      if (pc.actualDuration > 0) curDurMs = Math.round(pc.actualDuration * 1000);\n"
            + "      if (pc.actualAssetPresentation === 'PREVIEW' && previewGen !== curGen) {\n"
            + "        previewGen = curGen;\n"
            + "        PrismTidal.onPreview(__N, curGen, curTrackId);\n"
            + "      }\n"
            + "    }\n"
            + "    unmuteMedia();\n"
            + "    await playerMod.play();\n"
            + "    unmuteMedia();\n"
            + "    pushState();\n"
            + "  } catch(e) {\n"
            + "    const detail = e ? ((e.errorCode ? (e.errorCode + '/' + e.errorId + ' ') : '') + (e.message || String(e))) : 'unknown load error';\n"
            + "    PrismTidal.onError(__N, detail);\n"
            + "  }\n"
            + "};\n"
            + "window.__tidalPlay = function(){ try{ unmuteMedia(); playerMod && playerMod.play && playerMod.play(); }catch(_) {} };\n"
            + "window.__tidalPause = function(){ try{ playerMod && playerMod.pause && playerMod.pause(); }catch(_) {} };\n"
            + "window.__tidalSeek = function(ms){ try{ playerMod && playerMod.seek && playerMod.seek(Math.max(0, ms/1000)); }catch(_) {} };\n"
            + "window.__tidalVol = function(v){ try{ playerMod && playerMod.setVolumeLevel && playerMod.setVolumeLevel(Math.max(0, Math.min(1, v))); }catch(_) {} };\n"
            + "window.__tidalQuality = function(q){ try{ if (playerMod && playerMod.setStreamingWifiAudioQuality && q) playerMod.setStreamingWifiAudioQuality(String(q)); }catch(_) {} };\n"
            + "boot();\n"
            + "</script></head><body></body></html>";

    @SuppressLint("SetJavaScriptEnabled")
    static void ensureStarted(Context ctx, ViewGroup host) {
        if (ctx == null || FormFactor.isWatch(ctx)) return;
        boolean wantWeb = Tidal.webSignedIn();
        if (web != null && !failed && webPlayerMode == wantWeb) {
            attach(ctx, host);
            return;
        }
        if (web != null) {
            stop();
        }
        try {
            bridgeNonce = newNonce();
            webPlayerMode = wantWeb;
            ready = false;
            failed = false;
            lastError = "";
            WebView w = new TidalWebView(new MutableContextWrapper(ctx.getApplicationContext()));
            applyPlayerSettings(w);
            w.setLayerType(View.LAYER_TYPE_HARDWARE, null);
            allowMedia(w);
            watchPlayerPages(w);
            w.addJavascriptInterface(new Bridge(), "PrismTidal");
            web = w;
            attach(ctx, host);
            loadPlayerPage(w);
        } catch (Throwable t) {
            failed = true;
            lastError = t.getMessage() == null ? "WebView init failed" : t.getMessage();
            Log.w(TAG, "WebView init failed: " + lastError);
        }
    }

    private static void applyPlayerSettings(WebView w) {
        WebSettings s = w.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        if (webPlayerMode) {
            s.setUserAgentString(Tidal.DESKTOP_UA);
            s.setUseWideViewPort(true);
            s.setLoadWithOverviewMode(true);
            CookieManager.getInstance().setAcceptCookie(true);
            CookieManager.getInstance().setAcceptThirdPartyCookies(w, true);
        }
    }

    private static void allowMedia(WebView w) {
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
    }

    private static void watchPlayerPages(WebView w) {
        w.setWebViewClient(new PlayerPages());
    }

    private static final class PlayerPages extends WebViewClient {
        @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
            return req == null || !isTrustedOrigin(req.getUrl());
        }

        @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest req) {
            Uri u = req == null ? null : req.getUrl();
            if (u != null && "prism.local".equalsIgnoreCase(u.getHost()) && "/favicon.ico".equals(u.getPath())) {
                return new WebResourceResponse("image/x-icon", null, 204, "No Content",
                        java.util.Collections.emptyMap(), new java.io.ByteArrayInputStream(new byte[0]));
            }
            if (!webPlayerMode && u != null && !isAllowedCdnRequest(u)) {
                return new WebResourceResponse("text/plain", "UTF-8", 403, "Forbidden",
                        java.util.Collections.emptyMap(), new java.io.ByteArrayInputStream(new byte[0]));
            }
            return super.shouldInterceptRequest(view, req);
        }

        @Override public void onPageFinished(WebView view, String url) {
            super.onPageFinished(view, url);
            if (!webPlayerMode || url == null) return;
            if (url.contains("login.tidal.com")) {
                lastError = "TIDAL Web Player session expired";
                Spotify.MAIN.post(() -> {
                    if (Player.activity != null) {
                        Toast.makeText(Player.activity, R.string.tidal_web_connect_hint, Toast.LENGTH_LONG).show();
                    }
                });
                return;
            }
            if (url.startsWith("https://tidal.com/") || url.startsWith("https://listen.tidal.com/")) {
                view.evaluateJavascript(WEB_BRIDGE_JS.replace("__PRISM_TIDAL_NONCE__", bridgeNonce), null);
            }
        }

        @Override public void onReceivedError(WebView view, WebResourceRequest req, WebResourceError err) {
            if (err != null) Log.w(TAG, "WebView error " + err.getErrorCode() + ": " + err.getDescription());
        }
    }

    private static void loadPlayerPage(WebView w) {
        if (webPlayerMode) {
            w.loadUrl("https://tidal.com/");
        } else {
            String html = SDK_HTML.replace("__PRISM_TIDAL_NONCE__", bridgeNonce);
            w.loadDataWithBaseURL("https://prism.local/__tidal_sdk.html", html, "text/html", "UTF-8", null);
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
            int wPx = webPlayerMode ? Ui.dp(1024) : Ui.dp(320);
            int hPx = webPlayerMode ? Ui.dp(720) : Ui.dp(180);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(wPx, hPx);
            web.setAlpha(0.01f);
            web.setClickable(false);
            web.setFocusable(false);
            web.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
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
            web.evaluateJavascript("window.__prismBg=" + bg + ";", null);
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

    static void playTrack(Context ctx, ViewGroup host, String trackId, String albumId, long seekMs) {
        if (trackId == null || trackId.isEmpty()) return;
        wakeForBackground();
        ensureStarted(ctx, host);
        pendingTrackId = trackId;
        pendingAlbumId = albumId == null ? "" : albumId;
        pendingSeekMs = Math.max(0L, seekMs);
        playGen++;
        if (ready && web != null) {
            dispatchLoad(pendingTrackId, pendingAlbumId, pendingSeekMs, playGen);
        }
    }

    private static void dispatchLoad(String tid, String alId, long seekMs, int gen) {
        if (web == null || tid == null || tid.isEmpty()) return;
        String safe = tid.replaceAll("[^A-Za-z0-9_-]", "");
        String safeAl = alId == null ? "" : alId.replaceAll("[^A-Za-z0-9_-]", "");
        web.evaluateJavascript("window.__tidalLoad && window.__tidalLoad('" + safe + "'," + seekMs + "," + gen + ",'" + safeAl + "')", null);
    }

    static void play() {
        wakeForBackground();
        if (web != null) web.evaluateJavascript("window.__tidalPlay && window.__tidalPlay()", null);
    }

    /** The sleep timer's fade. */
    static void setGain(float g) {
        if (web != null) web.evaluateJavascript("window.__prismGain && window.__prismGain(" + g + ")", null);
    }

    static void pause() {
        if (web != null) web.evaluateJavascript("window.__tidalPause && window.__tidalPause()", null);
    }

    static void seek(long ms) {
        if (web != null) web.evaluateJavascript("window.__tidalSeek && window.__tidalSeek(" + Math.max(0L, ms) + ")", null);
    }

    static void setAudioQuality(String q) {
        if (q == null || q.isEmpty()) return;
        String safe = q.replaceAll("[^A-Z0-9_]", "");
        if (web != null) {
            Spotify.MAIN.post(() -> {
                if (web != null) web.evaluateJavascript("window.__tidalQuality && window.__tidalQuality('" + safe + "')", null);
            });
        }
    }

    static void stop() {
        ready = false;
        pendingTrackId = "";
        pendingAlbumId = "";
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
        @JavascriptInterface public String audioQuality(String nonce) {
            if (!verifyNonce(nonce)) return "LOSSLESS";
            return Tidal.audioQuality();
        }

        @JavascriptInterface public String credentials(String nonce) {
            if (!verifyNonce(nonce)) return "{}";
            try {
                String tok = Tidal.validAccessTokenSync();
                String uid = Tidal.userId();
                if (uid == null || uid.isEmpty()) {
                    Tidal.loadProfileSync();
                    uid = Tidal.userId();
                }
                return new org.json.JSONObject()
                        .put("clientId", Tidal.clientId())
                        .put("token", tok)
                        .put("userId", uid == null ? "" : uid)
                        .put("expires", Tidal.tokenExpiresAt())
                        .put("scopes", Tidal.SCOPES)
                        .toString();
            } catch (Throwable t) {
                Log.w(TAG, "Credentials bridge error: " + t.getMessage());
                return "{}";
            }
        }

        @JavascriptInterface public void onReady(String nonce) {
            if (!verifyNonce(nonce)) return;
            Spotify.MAIN.post(() -> {
                ready = true;
                failed = false;
                if (pendingTrackId != null && !pendingTrackId.isEmpty() && Player.tidal()) {
                    dispatchLoad(pendingTrackId, pendingAlbumId, pendingSeekMs, playGen);
                }
            });
        }

        @JavascriptInterface public void onFormat(String nonce, int gen, String text) {
            if (!verifyNonce(nonce)) return;
            Spotify.MAIN.post(() -> { if (gen == playGen && Player.tidal()) SongFormat.playing(Player.track, text); });
        }

        @JavascriptInterface public void onQuality(String nonce, String q) {
            if (!verifyNonce(nonce) || q == null || q.isEmpty()) return;
            // Only upgrade to HI_RES_LOSSLESS from playback context, or record initial quality if not set yet
            String cur = Tidal.detectedWebQuality();
            if ("HI_RES_LOSSLESS".equalsIgnoreCase(q) || "HI_RES".equalsIgnoreCase(q) || cur.isEmpty()) {
                Tidal.setDetectedWebQuality(Tidal.app, q);
            }
        }

        @JavascriptInterface public void onState(String nonce, int gen, boolean playing, long posMs, long durMs) {
            if (!verifyNonce(nonce)) return;
            Spotify.MAIN.post(() -> {
                if (gen != playGen || !Player.tidal()) return;
                long safePos = Math.max(0L, posMs);
                long drift = Math.abs(Player.position() - safePos);
                // Never overwrite a real full-track duration with a 30s preview duration (breaks synced lyrics matching)
                boolean previewDur = (durMs <= 35_000L && Player.track != null && Player.track.duration > 60_000L);
                boolean durChanged = (!previewDur && durMs > 15_000L && Player.track != null
                        && Math.abs(Player.track.duration - durMs) > 1500L);
                boolean changed = (Player.playing != playing) || drift > 1200L || durChanged;
                Player.playing = playing;
                if (changed || !playing) {
                    Player.progress = safePos;
                    Player.stamp = SystemClock.elapsedRealtime();
                }
                if (durChanged) Player.learnLength(Player.track, durMs);
                if (changed) {
                    Player.notifyAll0();
                    if (Tidal.app != null) LocalMusic.PlaybackService.update(Tidal.app);
                }
            });
        }

        @JavascriptInterface public void onPreview(String nonce, int gen, String trackId) {
            if (!verifyNonce(nonce) || trackId == null || trackId.isEmpty()) return;
            if (lastPreviewGen == gen) return;
            lastPreviewGen = gen;
            Tidal.IO.execute(() -> {
                String rep = Tidal.resolveReplacementSync(trackId);
                if (rep != null && !rep.isEmpty() && !rep.equals(trackId)) {
                    Spotify.MAIN.post(() -> {
                        if (gen != playGen || !Player.tidal() || web == null) return;
                        pendingTrackId = rep;
                        dispatchLoad(rep, pendingAlbumId, pendingSeekMs, playGen);
                    });
                } else if (!previewHintShown && !Tidal.webSignedIn()) {
                    previewHintShown = true;
                    Spotify.MAIN.post(() -> {
                        if (Player.activity != null) {
                            Toast.makeText(Player.activity, R.string.tidal_preview_hint, Toast.LENGTH_LONG).show();
                        }
                    });
                }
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
            Log.w(TAG, "Playback error: " + msg);
            Spotify.MAIN.post(() -> {
                lastError = msg == null ? "" : msg;
                if (!ready) failed = true;
                if (Player.tidal()) {
                    Player.playing = false;
                    Player.notifyAll0();
                    if (Player.activity != null) {
                        String shortErr = lastError.length() > 90 ? lastError.substring(0, 90) + "…" : lastError;
                        Toast.makeText(Player.activity,
                                Player.activity.getString(R.string.tidal_playback_error)
                                        + (shortErr.isEmpty() ? "" : ("\n" + shortErr)),
                                Toast.LENGTH_LONG).show();
                    }
                }
            });
        }
    }
}
