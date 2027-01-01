/* ==========================================================================
   Prism PC Native JSON-RPC Bridge, Event Bus & Full 1:1 Android Prefs (bridge.js)
   ========================================================================== */
(function () {
  'use strict';

  var nextId = 1;
  var pending = new Map();
  var listeners = new Map();
  var appInfo = { version: '', port: 43821, token: '', machine: 'PC', accent: '#E92D44', maximized: false };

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

  /** Hands dropped files to the app, which alone can see where they are on the disk. */
  function dropFiles(files) {
    if (!files || !files.length || !hasHost() || !window.chrome.webview.postMessageWithAdditionalObjects) return;
    window.chrome.webview.postMessageWithAdditionalObjects(JSON.stringify({ id: -1, method: 'lib.drop' }), files);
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
    window.chrome.webview.addEventListener('message', function (event) {
      var msg = event.data;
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
    source: 'local',        // spotify | ytm | tidal | local
    sidebarOpen: true,

    // Appearance
    theme: 'system',        // system | light | dark
    style: 'a',             // a (glass) | g (One UI 9.5)
    eColor: 'google',       // 안드로이드 스타일 main colour
    eColorBySource: { local: 'google', spotify: 'google', ytm: 'google', tidal: 'google' },
    accent: 'red',          // fallback accent
    accentBySource: { local: 'red', spotify: 'green', ytm: 'red', tidal: 'teal' },
    keepExpanded: false,
    raiseDp: 0,             // 0..24 dp bottom bar lift
    glassT: 0.5,            // 0..1 continuous glass transparency
    glassEnabled: true,     // master optical refraction toggle

    // Content
    homeRecap: true,
    homeArtists: true,
    localHome: 'showcase',
    localHomeRows: '',
    libSort: 'default',
    libList: false,
    listenbrainzUser: '',
    mergeDiscs: true,
    localMinDurSec: 0,
    localExcludedFolders: [],
    albumSort: 'name',
    homeOrder: ['posters', 'foryou', 'unified', 'artists'],
    localFolders: [],

    // Playback & Override
    volume: 0.85,
    shuffle: false,
    repeat: 0,
    ytmAdBlock: true,
    shrinkPaused: true,
    showTotal: false,
    overrideEnabled: false,
    overrideCustomHosts: '',
    overrideDeviceName: '',
    overrideDeviceIcon: '',
    overrideBgOpen: false,
    overrideBgPrompted: false,
    autoUpdate: true,
    globalHotkeys: false,

    // Spotify, TIDAL & Search
    spotifyClientId: '',
    tidalClientId: '',
    tidalWebSignedIn: false,
    tidalAudioQuality: 'LOSSLESS',
    tidalWebQuality: '',
    recentSearches: [],

    // Lyrics
    lyricsOnline: true,
    lyricsKoTrans: true,
    lyricsSize: 100,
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
      try {
        var parsed = JSON.parse(raw || '{}');
        deepMerge(prefs, parsed);
        if (parsed && typeof parsed.eColor === 'string' && (!parsed.eColorBySource || typeof parsed.eColorBySource !== 'object')) {
          prefs.eColorBySource = { local: parsed.eColor, spotify: parsed.eColor, ytm: parsed.eColor, tidal: parsed.eColor };
        }
      } catch (_) {}
      if (window.I18n.choose(prefs.lang)) { location.reload(); return new Promise(function () {}); }
      invoke('win.lang', { lang: window.I18n.lang }).catch(function () {});
      return prefs;
    }).catch(function () { return prefs; });
  }

  function savePrefs() {
    clearTimeout(saveTimer);
    saveTimer = setTimeout(function () {
      invoke('store.write', { name: 'prefs', data: JSON.stringify(prefs) }).catch(function () {});
    }, 160);
  }

  // action: { label, onClick } puts a button in the toast, which then stays a little longer
  function toast(message, ms, action) {
    var host = document.getElementById('toast-host');
    if (!host || !message) return;
    var el = document.createElement('div');
    el.className = 'toast-item';
    el.textContent = L(String(message));   // a message of the program itself comes in Korean
    if (action) {
      var button = document.createElement('button');
      button.className = 'toast-action';
      button.textContent = action.label;
      button.onclick = function () { el.remove(); action.onClick(); };
      el.appendChild(button);
    }
    host.appendChild(el);
    setTimeout(function () {
      el.style.opacity = '0';
      el.style.transform = 'translateY(-8px)';
      el.style.transition = 'opacity 0.22s ease, transform 0.22s ease';
      setTimeout(function () { if (el.parentNode) el.parentNode.removeChild(el); }, 240);
    }, ms || (action ? 6000 : 2400));
  }

  function fmtTime(ms) {
    if (!isFinite(ms) || ms < 0) return '0:00';
    var total = Math.floor(ms / 1000);
    var h = Math.floor(total / 3600), m = Math.floor(total / 60) % 60;
    var s = total % 60;
    return (h ? h + ':' + (m < 10 ? '0' : '') : '') + m + ':' + (s < 10 ? '0' : '') + s;
  }

  function escapeHtml(s) {
    return String(s == null ? '' : s)
      .replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')
      .replace(/"/g, '&quot;').replace(/'/g, '&#39;');
  }

  function hexToRgbStr(hex) {
    var match = /^#?([0-9a-f]{6})$/i.exec((hex || '').trim());
    if (!match) return '233, 45, 68';
    var n = parseInt(match[1], 16);
    return ((n >> 16) & 255) + ', ' + ((n >> 8) & 255) + ', ' + (n & 255);
  }

  function activeAccentKey() {
    var bySrc = prefs.accentBySource || {};
    return bySrc[prefs.source || 'local'] || prefs.accent || 'red';
  }

  function activeEColorKey(src) {
    var source = src || prefs.source || 'local';
    var bySrc = prefs.eColorBySource || {};
    return bySrc[source] || prefs.eColor || 'google';
  }

  // 안드로이드 스타일 main colour: the same keys and pairs as GFx.java
  var E_COLORS = {
    blue: ['#3186ff', '#a9a8ff'], indigo: ['#7573ff', '#b9a6ff'], pink: ['#f2478f', '#ffa8d2'], red: ['#fc413d', '#ff63a1'],
    orange: ['#ff7a14', '#ffbe5c'], yellow: ['#ffc700', '#ffb6e8'], green: ['#00af57', '#78c9ff'], teal: ['#00a39b', '#86e3c4'],
    gold: ['#e5b84b', '#ffe08a']
  };
  var E_GOOGLE_STOPS = ['#3186ff', '#8e7cff', '#fe61a0'];
  var eStops = E_GOOGLE_STOPS;

  function rgbOf(hex) {
    var n = parseInt(String(hex).replace('#', ''), 16);
    return [(n >> 16) & 255, (n >> 8) & 255, n & 255];
  }
  function mixHex(a, b, t) {
    var x = rgbOf(a), y = rgbOf(b);
    return '#' + x.map(function (v, i) { return ('0' + Math.round(v + (y[i] - v) * t).toString(16)).slice(-2); }).join('');
  }
  function lumaOf(hex) { var c = rgbOf(hex); return 0.299 * c[0] + 0.587 * c[1] + 0.114 * c[2]; }
  function deepOf(hex) {
    var c = hex;
    for (var i = 0; i < 6 && lumaOf(c) > 96; i++) c = mixHex(c, '#000000', 0.16);
    return c;
  }
  function eColorPair(key) {
    if (key === 'dynamic') {
      var sys = /^#[0-9a-f]{6}$/i.test(appInfo.accent || '') ? appInfo.accent : null;
      return sys ? [sys, mixHex(sys, '#ffffff', 0.45)] : null;
    }
    return E_COLORS[key] || null;
  }

  function isTidalMaxTheme() {
    return (prefs.source || 'local') === 'tidal'
      && !!(window.Tidal && typeof window.Tidal.isMaxQuality === 'function' && window.Tidal.isMaxQuality());
  }

  var eProps = [];
  function applyEColor(root, isE, isDark, tidalMax) {
    eProps.forEach(function (n) { root.style.removeProperty(n); });
    eProps = [];
    eStops = E_GOOGLE_STOPS;
    var eKey = activeEColorKey();
    var useGoldE = tidalMax && !prefs.tidalEColorCustom && (eKey === 'google' || !!prefs.tidalMaxGold);
    var pair = isE ? eColorPair(useGoldE ? 'gold' : eKey) : null;
    if (!pair) return;
    var b = pair[0], t = pair[1], mid = mixHex(b, t, 0.5), deep = deepOf(b);
    var ink = lumaOf(b) > 168 ? mixHex(b, '#000000', 0.78) : '#ffffff';
    var accent = isDark ? mixHex(b, '#ffffff', 0.14) : deep;
    var set = {
      '--eb': b, '--eb-t': t, '--eb-rgb': hexToRgbStr(b), '--eb-soft': hexToRgbStr(mid),
      '--ea2-rgb': hexToRgbStr(mid), '--ea3-rgb': hexToRgbStr(t), '--eb-deep': deep, '--e-ink': ink, '--h-yellow-ink': ink,
      '--eg1': isDark ? b : deep, '--eg2': isDark ? mid : mixHex(deep, b, 0.6), '--eg3': isDark ? t : mixHex(t, '#000000', 0.28),
      '--primary': isDark ? mixHex(b, '#ffffff', 0.52) : deep,
      '--primary-c': isDark ? mixHex(b, '#000000', 0.54) : mixHex(b, '#ffffff', 0.76),
      '--on-primary-c': isDark ? mixHex(b, '#ffffff', 0.76) : mixHex(b, '#000000', 0.74),
      '--accent': accent, '--accent-rgb': hexToRgbStr(accent)
    };
    ['red', 'yellow', 'green', 'indigo'].forEach(function (h) { set['--h-' + h] = b; set['--h-' + h + '-t'] = t; });
    if (!isDark) {
      set['--card'] = mixHex('#f4f4f6', b, 0.06);
      set['--chip'] = mixHex('#f1f1f3', b, 0.10);
      set['--surface-high'] = mixHex('#f1f1f3', b, 0.07);
    }
    Object.keys(set).forEach(function (n) {
      root.style.setProperty(n, set[n], n.indexOf('--accent') === 0 ? 'important' : '');
      eProps.push(n);
    });
    eStops = [b, mid, t];
  }

  function applyThemeAndAppearance() {
    var sysDark = window.matchMedia && window.matchMedia('(prefers-color-scheme: dark)').matches;
    var isDark = prefs.theme === 'dark' || (prefs.theme === 'system' && sysDark);
    var tidalMax = isTidalMaxTheme();
    var baseAccKey = activeAccentKey();
    var accKey = (tidalMax && !prefs.tidalAccentCustom && (baseAccKey === 'teal' || !!prefs.tidalMaxGold)) ? 'gold' : baseAccKey;
    var root = document.documentElement;
    root.setAttribute('data-theme', isDark ? 'dark' : 'light');
    // 안드로이드 스타일 ('e') keeps the G-style layout and repaints it (android.css)
    var isE = prefs.style === 'e';
    root.setAttribute('data-style', isE ? 'g' : (prefs.style || 'a'));
    root.setAttribute('data-e', isE ? '1' : '0');
    root.setAttribute('data-one', prefs.style === 'g' ? '1' : '0');   // the G style's own look (one.css, one.js)
    root.setAttribute('data-accent', accKey);
    root.setAttribute('data-glass-on', prefs.glassEnabled === false ? '0' : '1');

    // Bottom bar lift (raise_dp: 0..24)
    var raise = Math.max(0, Math.min(24, Number(prefs.raiseDp || 0)));
    root.style.setProperty('--mini-bottom', (14 + raise) + 'px');
    root.style.setProperty('--lyr-scale', String(Math.max(60, Math.min(200, Number(prefs.lyricsSize) || 100)) / 100));

    if (accKey === 'dynamic') {
      var hex = appInfo.accent || '#E92D44';
      root.style.setProperty('--accent', hex);
      root.style.setProperty('--accent-rgb', hexToRgbStr(hex));
    } else {
      root.style.removeProperty('--accent');
      root.style.removeProperty('--accent-rgb');
    }

    applyEColor(root, isE, isDark, tidalMax);

    if (window.Glass && typeof window.Glass.tune === 'function') {
      var effStyle = (prefs.glassEnabled === false || isE) ? 'g' : (prefs.style || 'a');
      window.Glass.tune(prefs.glassT, effStyle, isDark);
    }
    invoke('win.theme', { dark: isDark }).catch(function () {});
  }

  // ---- in-app update: check, download, verify and install happen in the host (Updater.cs) ----
  var updating = false;
  var updateStatus = function () {};

  function runUpdate(status) {
    updateStatus = status || function () {};
    if (updating) return Promise.resolve(false);
    updating = true;
    updateStatus(L('확인하는 중…'));
    return invoke('update.check').then(function (u) {
      if (!u.newer) { updateStatus(L('최신 버전이에요')); return false; }
      if (!u.installable) {
        updateStatus(L('새 버전 ') + u.latest);
        toast(L('새 버전 ') + u.latest + L('이 있어요. 설치 파일로 설치한 프리즘에서만 자동 업데이트돼요'));
        return false;
      }
      updateStatus(L('받는 중… 0%'));
      toast(L('새 버전 ') + u.latest + L('을 받아 설치해요'));
      return invoke('update.install').then(function () {
        updateStatus(L('설치하고 다시 시작해요'));
        return true;
      });
    }).then(function (done) {
      if (!done) updating = false;
      return done;
    }).catch(function (e) {
      updating = false;
      var why = (e && e.message) || String(e || '');
      updateStatus(/[가-힣]/.test(why) ? L(why) : L('업데이트하지 못했어요'));
      return false;
    });
  }

  // at start-up: install a newer release right away, unless music is playing or the same one already failed to stick
  function autoUpdate(isPlaying) {
    if (prefs.autoUpdate === false) return;
    invoke('update.check').then(function (u) {
      if (!u.newer || !u.installable) return;
      if (isPlaying() || prefs.autoUpdateTried === u.latest) {
        toast(L('새 버전 ') + u.latest + L('이 있어요. 설정 > 정보에서 업데이트할 수 있어요'));
        return;
      }
      prefs.autoUpdateTried = u.latest;
      savePrefs();
      runUpdate();
    }).catch(function () {});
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

  on('update.progress', function (percent) { updateStatus(L('받는 중… ') + percent + '%'); });
  window.AppUpdate = { run: runUpdate };

  window.Bridge = {
    invoke: invoke, on: on, emit: emit, dropFiles: dropFiles,
    get info() { return appInfo; },
    get prefs() { return prefs; },
    initInfo: initInfo, loadPrefs: loadPrefs, savePrefs: savePrefs,
    activeAccentKey: activeAccentKey,
    activeEColorKey: activeEColorKey,
    eColorPair: eColorPair,
    autoUpdate: autoUpdate,
    get eStops() { return eStops; },
    applyThemeAndAppearance: applyThemeAndAppearance,
    startResize: startResize,
    toast: toast, fmtTime: fmtTime, escapeHtml: escapeHtml,
    mediaBase: function () { return 'http://127.0.0.1:' + (appInfo.port || 43821); }
  };
})();
