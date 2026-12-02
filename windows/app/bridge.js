/* ==========================================================================
   Prism PC Native JSON-RPC Bridge, Event Bus & Full 1:1 Android Prefs (bridge.js)
   ========================================================================== */
(function () {
  'use strict';

  var nextId = 1;
  var pending = new Map();
  var listeners = new Map();
  var appInfo = { version: '9.5 A1A9', port: 43821, token: '', machine: 'PC', accent: '#E92D44', maximized: false };

  function hasHost() {
    return !!(window.chrome && window.chrome.webview && typeof window.chrome.webview.postMessage === 'function');
  }

  function invoke(method, args) {
    if (!hasHost()) return Promise.reject(new Error('Host unavailable'));
    return new Promise(function (resolve, reject) {
      var id = nextId++;
      pending.set(id, { resolve: resolve, reject: reject });
      try {
        window.chrome.webview.postMessage(JSON.stringify({ id: id, method: method, args: args || {} }));
      } catch (e) {
        pending.delete(id);
        reject(e);
      }
    });
  }

  function on(eventName, fn) {
    if (!listeners.has(eventName)) listeners.set(eventName, new Set());
    listeners.get(eventName).add(fn);
    return function () { var s = listeners.get(eventName); if (s) s.delete(fn); };
  }

  function emit(eventName, payload) {
    var s = listeners.get(eventName);
    if (!s) return;
    s.forEach(function (fn) { try { fn(payload); } catch (e) { console.error('[Event]', eventName, e); } });
  }

  if (hasHost()) {
    window.chrome.webview.addEventListener('message', function (ev) {
      var msg = ev.data;
      if (typeof msg === 'string') { try { msg = JSON.parse(msg); } catch (_) { return; } }
      if (!msg || typeof msg !== 'object') return;
      if (msg.event) { emit(msg.event, msg.data); return; }
      if (typeof msg.id === 'number' && pending.has(msg.id)) {
        var p = pending.get(msg.id);
        pending.delete(msg.id);
        if (msg.ok) p.resolve(msg.data);
        else p.reject(new Error(msg.error || 'RPC error'));
      }
    });
  }

  // Complete 1:1 Android Prism Preferences
  var DEFAULT_PREFS = {
    // General
    lang: 'system',         // system | ko | en | ja
    source: 'local',        // spotify | ytm | local
    sidebarOpen: true,

    // Appearance
    theme: 'system',        // system | light | dark
    style: 'a',             // a (glass) | g (One UI 9.5)
    accent: 'red',          // fallback accent
    accentBySource: { local: 'red', spotify: 'green', ytm: 'red' },
    keepExpanded: false,
    raiseDp: 0,             // 0..24 dp bottom bar lift
    glassT: 0.5,            // 0..1 continuous glass transparency
    glassEnabled: true,     // master optical refraction toggle

    // Content
    homeRecap: true,
    homeArtists: true,
    mergeDiscs: true,
    albumSort: 'name',
    homeOrder: ['posters', 'foryou', 'unified', 'artists'],
    localFolders: [],

    // Playback & Override
    volume: 0.85,
    shuffle: false,
    repeat: 0,
    ytmAdBlock: false,
    shrinkPaused: true,
    showTotal: false,
    overrideEnabled: true,
    overrideCustomHosts: '',
    overrideBgOpen: false,
    overrideBgPrompted: false,
    autoUpdate: true,

    // Spotify & Search
    spotifyClientId: '',
    recentSearches: [],

    // Lyrics
    lyricsOnline: true,
    lyricsKoTrans: true,
    lyricsPriority: 'auto',
    lyricsOffsets: {},
    lyricsProviders: {
      lrclib: true,
      netease: true,
      qq: true,
      kugou: true,
      simpmusic: true,
      lyricsovh: true,
      namuwiki: false
    },

    // Bit-Perfect Assist & 10-Band EQ (1:1 Android Settings.java + BitPerfect.java + Eq.java)
    dsp: {
      enabled: false,
      hiResGlow: true,
      // Hardware / Output
      bitPerfect: false,
      outputMode: 'auto',     // auto | direct | fixed | float
      sampleRate: 0,          // 0 (auto) | 44100 | 48000 | 96000 | 192000 | 384000
      bufferMs: 45,           // 20 | 45 | 90
      // Sound Fine-Tuning
      dither: 'tpdf',         // off | tpdf | ns
      filter: 'sharp',        // sharp | slow | min
      replayGain: false,
      crossfeed: false,
      mono: false,
      balance: 0,             // -100..100
      // Profile & 6-Slider Tuning
      profile: 'natural',     // natural | studio | vocal | air | custom
      harmonicMode: 'studio', // off | studio | crystal | warm
      strength: 75,           // 0..100
      air: 55,                // 0..100 (8-20 kHz)
      dyn: 45,                // 0..100
      vocal: 50,              // 0..100
      bass: 45,               // 0..100
      space: 40,              // 0..100
      limiter: true,
      sibilanceSmooth: true,
      perDevice: true,
      // 10-Band EQ
      eqEnabled: false,
      eqPreset: 0,            // 0..8 or -1 (custom)
      eqBands: [0, 0, 0, 0, 0, 0, 0, 0, 0, 0]
    }
  };

  var prefs = JSON.parse(JSON.stringify(DEFAULT_PREFS));
  var saveTimer = 0;

  function deepMerge(base, patch) {
    if (!patch || typeof patch !== 'object') return base;
    Object.keys(patch).forEach(function (k) {
      var v = patch[k];
      if (v && typeof v === 'object' && !Array.isArray(v) && base[k] && typeof base[k] === 'object' && !Array.isArray(base[k])) {
        deepMerge(base[k], v);
      } else if (v !== undefined) {
        base[k] = v;
      }
    });
    return base;
  }

  function loadPrefs() {
    return invoke('store.read', { name: 'prefs', fallback: '{}' }).then(function (raw) {
      try { deepMerge(prefs, JSON.parse(raw || '{}')); } catch (_) {}
      return prefs;
    }).catch(function () { return prefs; });
  }

  function savePrefs() {
    clearTimeout(saveTimer);
    saveTimer = setTimeout(function () {
      invoke('store.write', { name: 'prefs', data: JSON.stringify(prefs) }).catch(function () {});
    }, 160);
  }

  function toast(msg, ms) {
    var host = document.getElementById('toast-host');
    if (!host || !msg) return;
    var el = document.createElement('div');
    el.className = 'toast-item';
    el.textContent = msg;
    host.appendChild(el);
    setTimeout(function () {
      el.style.opacity = '0';
      el.style.transform = 'translateY(-8px)';
      el.style.transition = 'opacity 0.22s ease, transform 0.22s ease';
      setTimeout(function () { if (el.parentNode) el.parentNode.removeChild(el); }, 240);
    }, ms || 2400);
  }

  function fmtTime(ms) {
    if (!isFinite(ms) || ms < 0) return '0:00';
    var total = Math.floor(ms / 1000);
    var m = Math.floor(total / 60);
    var s = total % 60;
    return m + ':' + (s < 10 ? '0' : '') + s;
  }

  function escapeHtml(s) {
    return String(s == null ? '' : s)
      .replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
      .replace(/"/g, '&quot;').replace(/'/g, '&#39;');
  }

  function hexToRgbStr(hex) {
    var m = /^#?([0-9a-f]{6})$/i.exec((hex || '').trim());
    if (!m) return '233, 45, 68';
    var n = parseInt(m[1], 16);
    return ((n >> 16) & 255) + ', ' + ((n >> 8) & 255) + ', ' + (n & 255);
  }

  function activeAccentKey() {
    var bySrc = prefs.accentBySource || {};
    return bySrc[prefs.source || 'local'] || prefs.accent || 'red';
  }

  function applyThemeAndAppearance() {
    var sysDark = window.matchMedia && window.matchMedia('(prefers-color-scheme: dark)').matches;
    var isDark = prefs.theme === 'dark' || (prefs.theme === 'system' && sysDark);
    var accKey = activeAccentKey();
    var root = document.documentElement;
    root.setAttribute('data-theme', isDark ? 'dark' : 'light');
    root.setAttribute('data-style', prefs.style || 'a');
    root.setAttribute('data-accent', accKey);
    root.setAttribute('data-glass-on', prefs.glassEnabled === false ? '0' : '1');

    // Bottom bar lift (raise_dp: 0..24)
    var raise = Math.max(0, Math.min(24, Number(prefs.raiseDp || 0)));
    root.style.setProperty('--mini-bottom', (14 + raise) + 'px');

    if (accKey === 'dynamic') {
      var hex = appInfo.accent || '#E92D44';
      root.style.setProperty('--accent', hex);
      root.style.setProperty('--accent-rgb', hexToRgbStr(hex));
    } else {
      root.style.removeProperty('--accent');
      root.style.removeProperty('--accent-rgb');
    }

    if (window.Glass && typeof window.Glass.tune === 'function') {
      var effStyle = prefs.glassEnabled === false ? 'g' : (prefs.style || 'a');
      window.Glass.tune(prefs.glassT, effStyle, isDark);
    }
    invoke('win.theme', { dark: isDark }).catch(function () {});
  }

  function startResize(edge) {
    return invoke('win.resize', { edge: edge }).catch(function () {});
  }

  function initInfo() {
    return invoke('app.info').then(function (info) {
      if (info && typeof info === 'object') Object.assign(appInfo, info);
      return appInfo;
    }).catch(function () { return appInfo; });
  }

  window.Bridge = {
    invoke: invoke, on: on, emit: emit,
    get info() { return appInfo; },
    get prefs() { return prefs; },
    initInfo: initInfo, loadPrefs: loadPrefs, savePrefs: savePrefs,
    activeAccentKey: activeAccentKey,
    applyThemeAndAppearance: applyThemeAndAppearance,
    startResize: startResize,
    toast: toast, fmtTime: fmtTime, escapeHtml: escapeHtml,
    mediaBase: function () { return 'http://127.0.0.1:' + (appInfo.port || 43821); }
  };
})();
