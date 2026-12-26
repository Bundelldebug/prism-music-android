/* ==========================================================================
   Prism PC Spotify Client (spotify.js)
   - PKCE OAuth 2.0 (http://127.0.0.1:<port>/callback) + DPAPI Vault tokens
   - Split 429 cooldown (browse vs play), request pacer, 5-min GET cache
   - In-app hidden WebView2 Spotify Web Playback SDK + Connect Remote fallback
   - Full Home / Explore / Library / Search / Artist / Album / Playlist CRUD
   ========================================================================== */
(function () {
  'use strict';

  var SCOPES = [
    'streaming',
    'user-read-email',
    'user-read-private',
    'user-read-playback-state',
    'user-modify-playback-state',
    'user-read-currently-playing',
    'user-read-recently-played',
    'user-top-read',
    'user-library-read',
    'user-library-modify',
    'user-follow-read',
    'user-follow-modify',
    'playlist-read-private',
    'playlist-read-collaborative',
    'playlist-modify-public',
    'playlist-modify-private',
    'ugc-image-upload'
  ].join(' ');

  var token = '';
  var refreshToken = '';
  var tokenExp = 0;
  var profile = null;
  var sdkDeviceId = '';
  var sdkReady = false;
  var activeDeviceId = '';
  var pkceVerifier = '';
  var pkceState = '';

  var browseCooldownUntil = 0;
  var playCooldownUntil = 0;
  var getCache = new Map();
  var inFlightGets = new Map();
  var followCache = new Map();
  var followEndpointMode = 0; // 0 = unknown, 1 = /me/library, 2 = /me/following
  var nextBrowseTs = 0;
  var BROWSE_GAP = 220, BROWSE_BURST = 4;

  /** Start time of the next request: a few at once when it was quiet, then one per BROWSE_GAP. */
  function browseTurn() {
    var now = Date.now();
    nextBrowseTs = Math.max(now, nextBrowseTs);
    var wait = Math.max(0, nextBrowseTs - now - (BROWSE_BURST - 1) * BROWSE_GAP);
    nextBrowseTs += BROWSE_GAP;
    return wait > 0 ? new Promise(function (r) { setTimeout(r, wait); }) : Promise.resolve();
  }
  var lastPlayTs = 0;
  var refreshInFlight = null;
  var initPromise = null;
  var listenersBound = false;
  var onStateCb = null;
  var onEndedCb = null;
  var lastSdkTrackId = '';
  var lastSdkPos = 0;
  var lastSdkDur = 0;
  var lastSdkPaused = true;
  var lastRepeatTrackId = '';

  function randomStr(len) {
    var chars = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~';
    var list = new Uint8Array(len);
    crypto.getRandomValues(list);
    var out = '';
    for (var i = 0; i < len; i++) out += chars[list[i] % chars.length];
    return out;
  }

  function sha256Base64Url(text) {
    var data = new TextEncoder().encode(text);
    return crypto.subtle.digest('SHA-256', data).then(function (buf) {
      var bytes = new Uint8Array(buf);
      var bin = '';
      for (var i = 0; i < bytes.length; i++) bin += String.fromCharCode(bytes[i]);
      return btoa(bin).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
    });
  }

  function redirectUri() {
    return 'http://127.0.0.1:' + (window.Bridge.info.port || 43821) + '/callback';
  }

  function isConnected() { return !!(token || refreshToken); }

  function acceptLanguageForCountry(countryCode) {
    var code = String(countryCode || '').trim().toUpperCase();
    var map = {
      KR: 'ko-KR,ko;q=0.9,en-US;q=0.3',
      JP: 'ja-JP,ja;q=0.9,en-US;q=0.3',
      TW: 'zh-TW,zh-Hant;q=0.9,en-US;q=0.3',
      HK: 'zh-HK,zh-Hant;q=0.9,en-US;q=0.3',
      CN: 'zh-CN,zh-Hans;q=0.9,en-US;q=0.3',
      TH: 'th-TH,th;q=0.9,en-US;q=0.3',
      VN: 'vi-VN,vi;q=0.9,en-US;q=0.3',
      DE: 'de-DE,de;q=0.9,en-US;q=0.3', AT: 'de-DE,de;q=0.9,en-US;q=0.3', CH: 'de-DE,de;q=0.9,en-US;q=0.3',
      FR: 'fr-FR,fr;q=0.9,en-US;q=0.3',
      ES: 'es-ES,es;q=0.9,en-US;q=0.3', MX: 'es-ES,es;q=0.9,en-US;q=0.3', AR: 'es-ES,es;q=0.9,en-US;q=0.3',
      CO: 'es-ES,es;q=0.9,en-US;q=0.3', CL: 'es-ES,es;q=0.9,en-US;q=0.3', PE: 'es-ES,es;q=0.9,en-US;q=0.3',
      BR: 'pt-BR,pt;q=0.9,en-US;q=0.3', PT: 'pt-BR,pt;q=0.9,en-US;q=0.3',
      IT: 'it-IT,it;q=0.9,en-US;q=0.3',
      RU: 'ru-RU,ru;q=0.9,en-US;q=0.3',
      ID: 'id-ID,id;q=0.9,en-US;q=0.3',
      TR: 'tr-TR,tr;q=0.9,en-US;q=0.3',
      PL: 'pl-PL,pl;q=0.9,en-US;q=0.3',
      NL: 'nl-NL,nl;q=0.9,en-US;q=0.3',
      SE: 'sv-SE,sv;q=0.9,en-US;q=0.3',
      US: 'en-US,en;q=0.9', GB: 'en-US,en;q=0.9', CA: 'en-US,en;q=0.9',
      AU: 'en-US,en;q=0.9', NZ: 'en-US,en;q=0.9', IE: 'en-US,en;q=0.9', SG: 'en-US,en;q=0.9'
    };
    if (map[code]) return map[code];
    var navigatorInfo = (typeof navigator !== 'undefined' && navigator.language) ? String(navigator.language) : '';
    if (navigatorInfo) {
      var base = navigatorInfo.split('-')[0];
      return base && base.toLowerCase() !== navigatorInfo.toLowerCase() ? (navigatorInfo + ',' + base + ';q=0.9,en-US;q=0.3') : (navigatorInfo + ',en-US;q=0.3');
    }
    return 'en-US,en;q=0.9';
  }

  function acceptLanguage() {
    return acceptLanguageForCountry(profile && profile.country);
  }

  function readDisk(k) {
    try {
      var raw = localStorage.getItem('prism_sp_' + k);
      if (!raw) return null;
      var o = JSON.parse(raw);
      return o && o.v ? o.v : null;
    } catch (_) { return null; }
  }
  function writeDisk(k, v) {
    try { localStorage.setItem('prism_sp_' + k, JSON.stringify({ t: Date.now(), v: v })); } catch (_) {}
  }
  /** Signing out: nothing of this account stays for the next one. */
  function forgetAccount() {
    getCache.clear();
    followCache.clear();
    try {
      Object.keys(localStorage).forEach(function (k) {
        if (k.indexOf('prism_sp_') === 0 && k !== 'prism_sp_loc_ver') localStorage.removeItem(k);
      });
    } catch (_) {}
  }
  function clearLocaleDiskCache() {
    getCache.clear();
    try { localStorage.removeItem('prism_sp_home'); localStorage.removeItem('prism_sp_library'); } catch (_) {}
  }

  function init(callbacks) {
    if (callbacks && callbacks.onState) onStateCb = callbacks.onState;
    if (callbacks && callbacks.onEnded) onEndedCb = callbacks.onEnded;

    profile = readDisk('profile') || null;
    try {
      if (localStorage.getItem('prism_sp_loc_ver') !== '2') {
        clearLocaleDiskCache();
        localStorage.setItem('prism_sp_loc_ver', '2');
      }
    } catch (_) {}
    if (!listenersBound) {
      bindListeners();
    }
    if (initPromise) return initPromise;

    initPromise = Promise.all([
      window.Bridge.invoke('vault.get', { key: 'sp_token' }),
      window.Bridge.invoke('vault.get', { key: 'sp_refresh' }),
      window.Bridge.invoke('vault.get', { key: 'sp_exp' })
    ]).then(function (vals) {
      token = vals[0] || '';
      refreshToken = vals[1] || '';
      tokenExp = Number(vals[2] || 0);
      if (isConnected()) {
        // Emit immediately only when cached profile exists; re-emit once after fetch if needed
        var hadCachedProf = !!profile;
        if (hadCachedProf) window.Bridge.emit('spotify.updated');
        return ensureToken().then(function (ok) {
          if (ok) {
            // Lazy hidden WebView2 startup: only pre-warm after boot when Spotify is the active source
            if (window.Bridge.prefs && window.Bridge.prefs.source === 'spotify') {
              setTimeout(function () { if (isConnected() && !sdkReady) startSdk(); }, 4500);
            }
            return fetchProfile().then(function () {
              if (!hadCachedProf) window.Bridge.emit('spotify.updated');
            });
          }
        }).catch(function () {});
      }
    }).catch(function () {});
    return initPromise;
  }

  function bindListeners() {
    listenersBound = true;
    window.Bridge.on('auth.callback', handleAuthCallback);
    window.Bridge.on('spotify.sdk', handleSdkEvent);
    window.addEventListener('online', function () {
      if (isConnected() && !sdkReady) {
        setTimeout(function () { if (isConnected() && !sdkReady) startSdk(); }, 900);
      }
    });
  }

  function startLogin(clientId) {
    var clientIdText = String(clientId || window.Bridge.prefs.spotifyClientId || '').trim();
    if (!clientIdText) {
      window.Bridge.toast(L('먼저 Spotify Client ID를 입력해 주세요'));
      return Promise.resolve(false);
    }
    window.Bridge.prefs.spotifyClientId = clientIdText;
    window.Bridge.savePrefs();

    pkceVerifier = randomStr(64);
    pkceState = randomStr(24);
    return window.Bridge.invoke('auth.reset', { state: pkceState }).then(function () {
      return sha256Base64Url(pkceVerifier);
    }).then(function (challenge) {
      var url = 'https://accounts.spotify.com/authorize?response_type=code'
        + '&client_id=' + encodeURIComponent(clientIdText)
        + '&scope=' + encodeURIComponent(SCOPES)
        + '&redirect_uri=' + encodeURIComponent(redirectUri())
        + '&state=' + encodeURIComponent(pkceState)
        + '&code_challenge_method=S256'
        + '&code_challenge=' + encodeURIComponent(challenge);
      return window.Bridge.invoke('sys.openExternal', { url: url });
    });
  }

  function constTimeEq(a, b) {
    a = String(a || ''); b = String(b || '');
    var diff = a.length ^ b.length;
    var n = Math.min(a.length, b.length);
    for (var i = 0; i < n; i++) diff |= a.charCodeAt(i) ^ b.charCodeAt(i);
    return diff === 0;
  }

  function handleAuthCallback(cb) {
    if (!cb) return;
    if (cb.error) {
      pkceState = pkceVerifier = '';
      window.Bridge.invoke('vault.set', { key: 'sp_pkce_state', val: '' }).catch(function () {});
      window.Bridge.invoke('vault.set', { key: 'sp_pkce_verifier', val: '' }).catch(function () {});
      window.Bridge.toast(L('Spotify 연결 취소: ') + cb.error);
      return;
    }
    if (!cb.code || !pkceVerifier) return;
    var expectedState = pkceState;
    var verifier = pkceVerifier;
    pkceState = pkceVerifier = '';
    window.Bridge.invoke('vault.set', { key: 'sp_pkce_state', val: '' }).catch(function () {});
    window.Bridge.invoke('vault.set', { key: 'sp_pkce_verifier', val: '' }).catch(function () {});
    if (!expectedState || !constTimeEq(cb.state, expectedState)) {
      window.Bridge.toast(L('보안 상태(state) 검증 실패'));
      return;
    }
    var clientIdText = window.Bridge.prefs.spotifyClientId;
    var form = 'grant_type=authorization_code'
      + '&code=' + encodeURIComponent(cb.code)
      + '&redirect_uri=' + encodeURIComponent(redirectUri())
      + '&client_id=' + encodeURIComponent(clientIdText)
      + '&code_verifier=' + encodeURIComponent(verifier);

    window.Bridge.invoke('spotify.tokenReq', { form: form }).then(function (result) {
      if (result.status !== 200) throw new Error('Token HTTP ' + result.status);
      var json = JSON.parse(result.body);
      return saveTokens(json.access_token, json.refresh_token, json.expires_in).then(function () {
        startSdk();
        return fetchProfile();
      }).then(function () {
        window.Bridge.toast(L('Spotify 연결 완료!'));
        window.Bridge.emit('spotify.updated');
      });
    }).catch(function (e) {
      window.Bridge.toast(L('Spotify 토큰 교환 실패: ') + e.message);
    });
  }

  function saveTokens(acc, ref, expiresIn) {
    token = acc || '';
    if (ref) refreshToken = ref;
    tokenExp = Date.now() + Math.max(60, Number(expiresIn || 3600) - 90) * 1000;
    return Promise.all([
      window.Bridge.invoke('vault.set', { key: 'sp_token', val: token }),
      window.Bridge.invoke('vault.set', { key: 'sp_refresh', val: refreshToken }),
      window.Bridge.invoke('vault.set', { key: 'sp_exp', val: String(tokenExp) })
    ]);
  }

  function ensureToken() {
    if (token && Date.now() < tokenExp) return Promise.resolve(token);
    if (!refreshToken || !window.Bridge.prefs.spotifyClientId) return Promise.resolve('');
    if (refreshInFlight) return refreshInFlight;
    var used = refreshToken;
    var form = 'grant_type=refresh_token'
      + '&refresh_token=' + encodeURIComponent(used)
      + '&client_id=' + encodeURIComponent(window.Bridge.prefs.spotifyClientId);
    refreshInFlight = window.Bridge.invoke('spotify.tokenReq', { form: form }).then(function (result) {
      refreshInFlight = null;
      if (result.status !== 200 || refreshToken !== used) return '';   // signed out while waiting
      var json = JSON.parse(result.body);
      return saveTokens(json.access_token, json.refresh_token, json.expires_in).then(function () { return token; });
    }).catch(function () { refreshInFlight = null; return ''; });
    return refreshInFlight;
  }

  function logout() {
    token = refreshToken = sdkDeviceId = activeDeviceId = '';
    tokenExp = 0;
    profile = null;
    sdkReady = false;
    forgetAccount();
    return Promise.all([
      window.Bridge.invoke('vault.set', { key: 'sp_token', val: '' }),
      window.Bridge.invoke('vault.set', { key: 'sp_refresh', val: '' }),
      window.Bridge.invoke('vault.set', { key: 'sp_exp', val: '' }),
      window.Bridge.invoke('spotify.sdkStop')
    ]).then(function () {
      window.Bridge.emit('spotify.updated');
      window.Bridge.toast(L('Spotify 연결이 해제되었어요'));
    });
  }

  function startSdk() {
    if (!isConnected()) return;
    var name = 'Prism PC (' + (window.Bridge.info.machine || 'Windows') + ')';
    window.Bridge.invoke('spotify.sdkStart', { deviceName: name }).catch(function () {});
  }

  // Pick highest-resolution cover (SDK returns [64, 300, 640] smallest-first; Web API returns largest-first!)
  function bestImg(imgs) {
    if (!Array.isArray(imgs) || !imgs.length) return '';
    var best = imgs[0];
    for (var i = 1; i < imgs.length; i++) {
      if ((Number(imgs[i].width) || 0) > (Number(best.width) || 0)) best = imgs[i];
    }
    return (best && best.url) || '';
  }

  function handleSdkEvent(msg) {
    if (!msg) return;
    if (msg.type === 'needToken') {
      ensureToken().then(function (token) {
        window.Bridge.invoke('spotify.sdkToken', { token: token || '' }).catch(function () {});
      });
    } else if (msg.type === 'ready') {
      if (!activeDeviceId || activeDeviceId === sdkDeviceId) activeDeviceId = msg.deviceId || '';   // a reconnected player has a new id
      sdkDeviceId = msg.deviceId || '';
      sdkReady = true;
      var savedVol = Number(window.Bridge.prefs.volume);
      if (isFinite(savedVol) && savedVol >= 0) setVolume(savedVol);
      window.Bridge.emit('spotify.sdkReady', sdkDeviceId);
    } else if (msg.type === 'notReady') {
      sdkReady = false;
    } else if (msg.type === 'error') {
      console.warn('[Spotify SDK]', msg.message);
    } else if (msg.type === 'state' && msg.data) {
      onSdkState(msg);
    }
  }

  function onSdkState(msg) {
    var s = msg.data;
    // Detect natural track end for cross-platform Unified Playlist handoff or repeat-one fallback
    if (!lastSdkPaused && s.paused && s.position === 0 && lastSdkTrackId && lastSdkTrackId === s.id && lastSdkDur > 5000 && lastSdkPos > lastSdkDur - 4000) {
      if (onEndedCb) onEndedCb();
    }
    lastSdkTrackId = s.id || '';
    lastSdkPos = Number(s.position || 0);
    lastSdkDur = Number(s.duration || 0);
    lastSdkPaused = !!s.paused;
    var wantRep = Number(window.Bridge.prefs.repeat || 0);
    if (s.id && s.id !== lastRepeatTrackId && !s.paused && wantRep > 0) {
      lastRepeatTrackId = s.id;
      setRepeat(wantRep);
    }

    if (onStateCb) {
      onStateCb({
        playing: !s.paused,
        posMs: Number(s.position || 0),
        durMs: Number(s.duration || 0),
        track: s.id ? {
          id: 'sp:' + s.id,
          rawId: s.id,
          uri: s.uri || ('spotify:track:' + s.id),
          source: 'spotify',
          title: s.name || '',
          artist: (s.artists || []).map(function (a) { return a.name; }).join(', '),
          artistId: (s.artists && s.artists[0] && s.artists[0].uri) ? s.artists[0].uri.split(':').pop() : '',
          album: s.album_name || '',
          albumId: s.album_uri ? s.album_uri.split(':').pop() : '',
          art: bestImg(s.images),
          duration: Number(s.duration || 0),
          codec: 'AAC',
          bitrate: 256
        } : null
      });
    }
  }

  function invalidateCachePrefix() {
    var prefixes = Array.prototype.slice.call(arguments);
    Array.from(getCache.keys()).forEach(function (k) {
      if (prefixes.some(function (px) { return k.indexOf(px) === 0; })) getCache.delete(k);
    });
  }

  // Serialized, strictly paced, cache-first, split-429-resilient Spotify API caller (8-min cache, auto-retry on 429)
  function api(method, path, body, opts) {
    opts = opts || {};
    var isPlay = !!opts.play;
    var now = Date.now();
    var cacheKey = method === 'GET' ? path : '';
    var staleHit = cacheKey ? getCache.get(cacheKey) : null;
    if (cacheKey && !opts.noCache && staleHit && (now - staleHit.t < 480000)) {
      return Promise.resolve(staleHit.v);
    }
    if (isPlay && now < playCooldownUntil) {
      return Promise.reject(new Error('429 cooldown'));
    }
    if (!isPlay && now < browseCooldownUntil) {
      if (staleHit) return Promise.resolve(staleHit.v);
      return Promise.reject(new Error('429 cooldown'));
    }
    if (cacheKey && inFlightGets.has(cacheKey)) return inFlightGets.get(cacheKey);

    var sendOnce = function (attempt) {
      return sendRequest(method, path, body, opts, isPlay, cacheKey, staleHit, sendOnce, attempt);
    };

    var reqPromise = sendOnce(0).then(function (v) {
      if (cacheKey) inFlightGets.delete(cacheKey);
      return v;
    }, function (err) {
      if (cacheKey) inFlightGets.delete(cacheKey);
      throw err;
    });
    if (cacheKey) inFlightGets.set(cacheKey, reqPromise);
    return reqPromise;
  }

  function sendRequest(method, path, body, opts, isPlay, cacheKey, staleHit, sendOnce, attempt) {
    var pacingPromise = waitForTurn(isPlay);

    return pacingPromise.then(ensureToken).then(function (token) {
      if (!token) throw new Error(L('Spotify 로그인 필요'));
      var bodyStr = body == null ? null : (typeof body === 'string' ? body : JSON.stringify(body));
      return window.Bridge.invoke('spotify.api', {
        method: method,
        path: path,
        body: bodyStr,
        contentType: opts.contentType || 'application/json',
        token: token,
        acceptLanguage: acceptLanguage()
      });
    }).then(function (response) {
      if (response.status === 401 && attempt === 0) {   // ended early by Spotify: renew it once
        if (tokenExp && token) tokenExp = 0;
        return sendOnce(1);
      }
      if (response.status === 429) {
        return handleRateLimit(isPlay, staleHit, sendOnce, attempt, response);
      }
      return parseAnswer(cacheKey, response);
    });
  }

  function waitForTurn(isPlay) {
    var pacingPromise;
    if (isPlay) {
      var wPlay = Math.max(0, 80 - (Date.now() - lastPlayTs));
      lastPlayTs = Date.now() + wPlay;
      pacingPromise = wPlay > 0 ? new Promise(function (r) { setTimeout(r, wPlay); }) : Promise.resolve();
    } else {
      pacingPromise = browseTurn();
    }
    return pacingPromise;
  }

  function handleRateLimit(isPlay, staleHit, sendOnce, attempt, r) {
    var rawRa = Number(r.retryAfter || 2);
    var waitSec = Math.min(isPlay ? 3 : 8, Math.max(1, isFinite(rawRa) ? rawRa : 2));
    if (attempt === 0) {
      return new Promise(function (result) { setTimeout(result, waitSec * 1000); }).then(function () { return sendOnce(1); });
    }
    if (isPlay) playCooldownUntil = Date.now() + waitSec * 1000;
    else browseCooldownUntil = Date.now() + waitSec * 1000;
    if (!isPlay && staleHit) return staleHit.v;
    throw new Error(L('요청이 많아 ') + waitSec + L('초 대기 중'));
  }

  function parseAnswer(cacheKey, response) {
    if (response.status === 204 || !response.body) return null;
    if (response.status >= 400) throw new Error('Spotify HTTP ' + response.status);
    var parsed = null;
    try { parsed = JSON.parse(response.body); } catch (_) { parsed = response.body; }
    if (cacheKey) getCache.set(cacheKey, { t: Date.now(), v: parsed });
    return parsed;
  }

  function normTrack(track, fallbackArt) {
    if (!track || !track.id) return null;
    var imgs = (track.album && track.album.images) || [];
    return {
      id: 'sp:' + track.id,
      rawId: track.id,
      uri: track.uri || ('spotify:track:' + track.id),
      source: 'spotify',
      title: track.name || '',
      artist: (track.artists || []).map(function (a) { return a.name; }).join(', '),
      artistId: (track.artists && track.artists[0] && track.artists[0].id) || '',
      album: (track.album && track.album.name) || '',
      albumId: (track.album && track.album.id) || '',
      art: bestImg(imgs) || fallbackArt || '',
      duration: Number(track.duration_ms || 0),
      codec: 'AAC',
      bitrate: 256
    };
  }

  function normAlbum(a) {
    if (!a || !a.id) return null;
    return {
      id: 'sp_album:' + a.id,
      rawId: a.id,
      source: 'spotify',
      title: a.name || '',
      artist: (a.artists || []).map(function (x) { return x.name; }).join(', '),
      year: a.release_date ? Number(String(a.release_date).slice(0, 4)) : 0,
      art: bestImg(a.images) || ''
    };
  }

  function normPlaylist(p) {
    if (!p || !p.id) return null;
    var count = (p.items && typeof p.items.total === 'number' ? p.items.total : 0)
      || (p.tracks && typeof p.tracks.total === 'number' ? p.tracks.total : 0)
      || (p.items && Array.isArray(p.items.items) ? p.items.items.length : 0)
      || (p.tracks && Array.isArray(p.tracks.items) ? p.tracks.items.length : 0);
    return {
      id: 'sp_pl:' + p.id,
      rawId: p.id,
      source: 'spotify',
      title: p.name || '',
      desc: p.description || '',
      owner: (p.owner && (p.owner.display_name || p.owner.id)) || '',
      ownerId: (p.owner && p.owner.id) || '',
      collaborative: !!p.collaborative,
      count: count,
      art: bestImg(p.images) || ''
    };
  }

  function normArtist(a) {
    if (!a || !a.id) return null;
    return {
      id: 'sp_artist:' + a.id,
      rawId: a.id,
      source: 'spotify',
      name: a.name || '',
      followers: (a.followers && a.followers.total) || 0,
      genres: a.genres || [],
      art: bestImg(a.images) || ''
    };
  }

  function fetchProfile() {
    var prevCc = profile && profile.country;
    return api('GET', '/me').then(function (me) {
      profile = me;
      writeDisk('profile', me);
      if (me && me.country && me.country !== prevCc) clearLocaleDiskCache();
      return me;
    });
  }

  function getCachedHome() { return readDisk('home'); }

  function getHome() {
    return Promise.all([
      api('GET', '/me/player/recently-played?limit=24').catch(function () { return null; }),
      api('GET', '/me/top/tracks?time_range=short_term&limit=20').catch(function () { return null; }),
      api('GET', '/me/top/artists?time_range=medium_term&limit=15').catch(function () { return null; }),
      api('GET', '/me/playlists?limit=24').catch(function () { return null; }),
      api('GET', '/me/albums?limit=16').catch(function () { return null; }),
      api('GET', '/me/tracks?limit=16').catch(function () { return null; }),
      api('GET', '/me/following?type=artist&limit=16').catch(function () { return null; }),
      api('GET', '/me/top/tracks?time_range=long_term&limit=16').catch(function () { return null; })
    ]).then(function (r) {
      var recent = [];
      var seen = new Set();
      ((r[0] && r[0].items) || []).forEach(function (item) {
        var track = normTrack(item.track);
        if (track && !seen.has(track.id)) { seen.add(track.id); recent.push(track); }
      });
      var topTracks = ((r[1] && r[1].items) || []).map(function (x) { return normTrack(x); }).filter(Boolean);
      var topArtists = ((r[2] && r[2].items) || []).map(normArtist).filter(Boolean);
      var myId = profile && profile.id;
      var playlists = ((r[3] && r[3].items) || []).map(normPlaylist).filter(function (p) {
        return p && (!myId || p.ownerId === myId || p.collaborative);
      });
      var savedAlbums = ((r[4] && r[4].items) || []).map(function (it) { return it && it.album ? normAlbum(it.album) : null; }).filter(Boolean);
      var likedTracks = ((r[5] && r[5].items) || []).map(function (it) { return it && it.track ? normTrack(it.track) : null; }).filter(Boolean);
      var followedArtists = ((r[6] && r[6].artists && r[6].artists.items) || []).map(normArtist).filter(Boolean);
      var longTopTracks = ((r[7] && r[7].items) || []).map(function (x) { return normTrack(x); }).filter(Boolean);
      var out = {
        recent: recent, topTracks: topTracks, topArtists: topArtists, playlists: playlists,
        savedAlbums: savedAlbums, likedTracks: likedTracks, followedArtists: followedArtists,
        longTopTracks: longTopTracks, topArtistReleases: [], topArtistName: ''
      };
      var seed = topArtists[0];
      var finish = function (finalOut) {
        if (finalOut.recent.length || finalOut.topTracks.length || finalOut.playlists.length || finalOut.savedAlbums.length) {
          writeDisk('home', finalOut);
        }
        return finalOut;
      };
      if (seed && seed.rawId) {
        return api('GET', '/artists/' + encodeURIComponent(seed.rawId) + '/albums?include_groups=album,single&limit=10').then(function (ar) {
          out.topArtistName = seed.name || '';
          out.topArtistReleases = ((ar && ar.items) || []).map(normAlbum).filter(Boolean);
          return finish(out);
        }).catch(function () { return finish(out); });
      }
      return finish(out);
    });
  }

  // Spotify 2026 Dev Mode blocks /browse/new-releases & /browse/categories (403).
  // Mirror Android Pages.java Explore: personalized artist albums + /search?limit=10 by genre!
  var THIS_YEAR = new Date().getFullYear();
  var RECENT = 'year:' + (THIS_YEAR - 1) + '-' + THIS_YEAR, LATELY = 'year:' + (THIS_YEAR - 2) + '-' + THIS_YEAR;
  var EXPLORE_GENRES = [
    { id: 'foryou', label: L('추천'), q: '' },
    { id: 'new', label: L('최신 음악'), q: RECENT },
    { id: 'kpop', label: 'K-Pop', q: 'genre:"k-pop" ' + LATELY },
    { id: 'jpop', label: 'J-Pop', q: 'genre:"j-pop" ' + LATELY },
    { id: 'pop', label: 'Pop', q: 'genre:pop ' + LATELY },
    { id: 'hiphop', label: L('힙합'), q: 'genre:"hip hop" ' + LATELY },
    { id: 'rnb', label: 'R&B', q: 'genre:r&b ' + LATELY },
    { id: 'rock', label: L('록'), q: 'genre:rock ' + LATELY },
    { id: 'indie', label: L('인디'), q: 'genre:indie ' + LATELY },
    { id: 'jazz', label: L('재즈'), q: 'genre:jazz' },
    { id: 'classical', label: L('클래식'), q: 'genre:classical' },
    { id: 'edm', label: 'EDM', q: 'genre:edm ' + LATELY }
  ];

  function extractAlbumsFromTracks(tracks) {
    var map = new Map();
    (tracks || []).forEach(function (track) {
      if (track && track.album && track.album.id && !map.has(track.album.id)) {
        var na = normAlbum(track.album);
        if (na) map.set(track.album.id, na);
      }
    });
    return Array.from(map.values());
  }

  function getExplore(genreId) {
    var g = EXPLORE_GENRES.find(function (x) { return x.id === genreId; }) || EXPLORE_GENRES[0];
    if (g.id === 'foryou') {
      return Promise.all([
        api('GET', '/me/top/artists?time_range=short_term&limit=6').catch(function () { return null; }),
        api('GET', '/search?type=track&limit=10&q=' + encodeURIComponent(RECENT)).catch(function () { return null; })
      ]).then(function (r) {
        return forYouAnswer(r);
      });
    }
    return Promise.all([
      api('GET', '/search?type=track&limit=10&offset=0&q=' + encodeURIComponent(g.q)).catch(function () { return null; }),
      api('GET', '/search?type=track&limit=10&offset=10&q=' + encodeURIComponent(g.q)).catch(function () { return null; })
    ]).then(function (r) {
      return genreAnswer(r);
    });
  }

  function forYouAnswer(r) {
    var artists = ((r[0] && r[0].items) || []).map(normArtist).filter(Boolean);
    var fav = artists[0] || null;
    var seedItems = (r[1] && r[1].tracks && r[1].tracks.items) || [];
    var followups = [];
    if (fav) {
      followups.push(api('GET', '/artists/' + encodeURIComponent(fav.rawId) + '/albums?include_groups=album,single&limit=10').catch(function () { return null; }));
      followups.push(api('GET', '/search?type=track&limit=10&q=' + encodeURIComponent(fav.name)).catch(function () { return null; }));
    } else {
      followups.push(Promise.resolve(null), Promise.resolve(null));
    }
    return Promise.all(followups).then(function (r2) {
      var becauseAlbums = ((r2[0] && r2[0].items) || []).map(normAlbum).filter(Boolean);
      var rawTracks = ((r2[1] && r2[1].tracks && r2[1].tracks.items) || []).concat(seedItems);
      var seenT = new Set();
      var tracks = [];
      rawTracks.forEach(function (x) {
        var track = normTrack(x);
        if (track && !seenT.has(track.id)) { seenT.add(track.id); tracks.push(track); }
      });
      var discoverAlbums = extractAlbumsFromTracks(rawTracks);
      return {
        genres: EXPLORE_GENRES,
        becauseArtist: fav ? fav.name : '',
        becauseAlbums: becauseAlbums,
        tracks: tracks.slice(0, 12),
        newReleases: discoverAlbums.slice(0, 16)
      };
    });
  }

  function genreAnswer(r) {
    var raw = ((r[0] && r[0].tracks && r[0].tracks.items) || []).concat((r[1] && r[1].tracks && r[1].tracks.items) || []);
    var seenT = new Set();
    var tracks = [];
    raw.forEach(function (x) {
      var track = normTrack(x);
      if (track && !seenT.has(track.id)) { seenT.add(track.id); tracks.push(track); }
    });
    return {
      genres: EXPLORE_GENRES,
      becauseArtist: '',
      becauseAlbums: [],
      tracks: tracks.slice(0, 12),
      newReleases: extractAlbumsFromTracks(raw).slice(0, 16)
    };
  }

  /** onPage (optional) gets the growing list each time another page is needed. */
  function fetchAllPages(firstPage, mapFn, maxItems, maxPages, onPage) {
    var out = [];
    var seenNext = new Set();
    function collect(pg) {
      if (!pg) return;
      var box = (pg.artists && Array.isArray(pg.artists.items)) ? pg.artists : pg;
      var list = Array.isArray(box.items) ? box.items : [];
      for (var i = 0; i < list.length && out.length < maxItems; i++) {
        var m = mapFn(list[i]);
        if (m) out.push(m);
      }
    }
    function nextUrlOf(pg) {
      if (!pg) return '';
      var box = (pg.artists && typeof pg.artists === 'object') ? pg.artists : pg;
      var n = box.next;
      if (!n || n === 'null') return '';
      return String(n).replace('https://api.spotify.com/v1', '').replace('limit=100', 'limit=50');   // the short form, so that edits clear it from the cache
    }
    collect(firstPage);
    function step(pg, pageIdx) {
      var n = nextUrlOf(pg);
      if (!n || pageIdx >= maxPages || out.length >= maxItems || seenNext.has(n)) return Promise.resolve(out);
      seenNext.add(n);
      if (onPage) onPage(out);
      return api('GET', n).then(function (pg2) {
        var before = out.length;
        collect(pg2);
        if (out.length <= before) return out;
        return step(pg2, pageIdx + 1);
      }).catch(function () { return out; });
    }
    return step(firstPage, 0);
  }

  function getLibrary() {
    var diskLib = readDisk('library');
    return Promise.all([
      api('GET', '/me/tracks?limit=50').then(function (p) { return fetchAllPages(p, function (x) { return normTrack(x && (x.track || x.item)); }, 2000, 40); }).catch(function () { return null; }),
      api('GET', '/me/albums?limit=50').then(function (p) { return fetchAllPages(p, function (x) { return normAlbum(x && x.album); }, 500, 10); }).catch(function () { return null; }),
      api('GET', '/me/playlists?limit=50').then(function (p) { return fetchAllPages(p, normPlaylist, 500, 10); }).catch(function () { return null; }),
      api('GET', '/me/following?type=artist&limit=50').then(function (p) { return fetchAllPages(p, normArtist, 500, 10); }).catch(function () { return null; })
    ]).then(function (r) {
      var myId = profile && profile.id;
      var old = diskLib || {};   // a part that could not be read keeps what was there
      var liked = r[0] || old.liked || [];
      var albums = r[1] || old.albums || [];
      var playlists = (r[2] || old.playlists || []).filter(function (p) {
        return p && (!myId || p.ownerId === myId || p.collaborative);
      });
      var artists = r[3] || old.artists || [];
      if (!r[0] && !r[1] && !r[2] && !r[3] && diskLib) return diskLib;
      var out = { liked: liked, albums: albums, playlists: playlists, artists: artists };
      if (liked.length || albums.length || playlists.length || artists.length) writeDisk('library', out);
      return out;
    });
  }

  // Spotify 2026 Dev Mode enforces limit <= 10 on /search (limit=12 returns 400!)
  function search(query) {
    var q = encodeURIComponent(String(query || '').trim());
    if (!q) return Promise.resolve({ tracks: [], albums: [], artists: [], playlists: [] });
    return api('GET', '/search?type=track,album,artist,playlist&limit=8&q=' + q).then(function (r) {
      return {
        tracks: ((r && r.tracks && r.tracks.items) || []).map(function (x) { return normTrack(x); }).filter(Boolean),
        albums: ((r && r.albums && r.albums.items) || []).map(normAlbum).filter(Boolean),
        artists: ((r && r.artists && r.artists.items) || []).map(normArtist).filter(Boolean),
        playlists: ((r && r.playlists && r.playlists.items) || []).map(normPlaylist).filter(Boolean)
      };
    });
  }

  function stripSpPrefix(id) {
    return String(id || '').replace(/^sp_(pl|album|artist):/, '').trim();
  }

  function getAlbum(albumId, onPage) {
    var raw = stripSpPrefix(albumId);
    if (!raw) return Promise.resolve(null);
    return api('GET', '/albums/' + encodeURIComponent(raw)).then(function (a) {
      var album = normAlbum(a);
      if (!album) return null;
      var art = album ? album.art : '';
      var mapAlbumTrack = function (track) {
        if (!track) return null;
        track.album = { id: a.id, name: a.name, images: a.images };
        return normTrack(track, art);
      };
      var onMore = onPage && function (tracks) { album.tracks = tracks; onPage(album); };
      return fetchAllPages(a && a.tracks, mapAlbumTrack, 500, 12, onMore).then(function (tracks) {
        album.tracks = tracks;
        return album;
      });
    });
  }

  // Spotify 2026 Dev Mode uses p.items.items (and /playlists/{id}/items) instead of p.tracks.items!
  function getPlaylist(plId, onPage) {
    var raw = stripSpPrefix(plId);
    if (!raw) return Promise.resolve(null);
    var mapPlTrack = function (item) { return item ? normTrack(item.item || item.track || item) : null; };
    return api('GET', '/playlists/' + encodeURIComponent(raw)).then(function (p) {
      var playlist = normPlaylist(p);
      if (!playlist) return null;
      var pageObj = (p && p.items && Array.isArray(p.items.items)) ? p.items
        : ((p && p.tracks && Array.isArray(p.tracks.items)) ? p.tracks : null);
      var onMore = onPage && function (tracks) { playlist.tracks = tracks; onPage(playlist); };
      if (pageObj && pageObj.items.length) {
        return fetchAllPages(pageObj, mapPlTrack, 2000, 40, onMore).then(function (tracks) {
          playlist.tracks = tracks;
          if (!playlist.count || tracks.length > playlist.count) playlist.count = tracks.length;
          return playlist;
        });
      }
      return api('GET', '/playlists/' + encodeURIComponent(raw) + '/items?limit=50')
        .catch(function () { return api('GET', '/playlists/' + encodeURIComponent(raw) + '/tracks?limit=50').catch(function () { return null; }); })
        .then(function (sub) {
          return fetchAllPages(sub, mapPlTrack, 2000, 40, onMore).then(function (tracks) {
            playlist.tracks = tracks;
            if (!playlist.count || tracks.length > playlist.count) playlist.count = tracks.length;
            return playlist;
          });
        });
    });
  }

  function parseContainsFlag(result) {
    if (Array.isArray(result) && result.length > 0) return !!result[0];
    if (result && Array.isArray(result.items) && result.items.length > 0) return !!result.items[0];
    return null;
  }

  function isFollowingArtist(raw) {
    if (!raw || !isConnected()) return Promise.resolve(false);
    if (followCache.has(raw)) return Promise.resolve(followCache.get(raw));
    var p1 = '/me/library/contains?uris=' + encodeURIComponent('spotify:artist:' + raw);
    var p2 = '/me/following/contains?type=artist&ids=' + encodeURIComponent(raw);
    var first = followEndpointMode === 2 ? p2 : p1;
    var second = followEndpointMode === 2 ? null : p2;
    return api('GET', first).then(function (r) {
      var v = parseContainsFlag(r);
      if (v !== null) {
        followEndpointMode = first.indexOf('/me/library') === 0 ? 1 : 2;
        followCache.set(raw, v);
        return v;
      }
      throw new Error('empty');
    }).catch(function () {
      if (!second) return false;
      return api('GET', second).then(function (r2) {
        var v2 = parseContainsFlag(r2);
        if (v2 !== null) {
          followEndpointMode = 2;
          followCache.set(raw, v2);
          return v2;
        }
        return false;
      }).catch(function () { return false; });
    });
  }

  // Spotify 2026 Dev Mode blocks /artists/{id}/top-tracks (403), /me/following/contains (403), and /artists/{id}/albums?limit>10 (400)!
  function getArtist(artistId, nameHint) {
    var raw = stripSpPrefix(artistId);
    if (!raw) return Promise.resolve(null);
    return Promise.all([
      api('GET', '/artists/' + encodeURIComponent(raw)).catch(function () { return null; }),
      releasePage(raw, 'album', 0).catch(function () { return null; }),
      releasePage(raw, 'single', 0).catch(function () { return null; }),
      isFollowingArtist(raw).catch(function () { return false; })
    ]).then(function (r) {
      var artist = r[0] ? normArtist(r[0]) : { id: 'sp_artist:' + raw, rawId: raw, source: 'spotify', name: nameHint || L('아티스트'), followers: 0, genres: [], art: '' };
      artist.releases = { seen: {}, next: { album: nextRelease(r[1], 0), single: nextRelease(r[2], 0), compilation: 0, appears_on: 0 } };
      var albums = newReleases(artist, r[1]);
      var singles = newReleases(artist, r[2]);
      artist.following = !!r[3];
      artist.albums = albums;
      artist.singles = singles;

      var qName = artist.name || nameHint || '';
      if (!qName) { artist.topTracks = []; return artist; }
      return api('GET', '/search?type=track&limit=10&q=' + encodeURIComponent('artist:"' + qName + '"'))
        .catch(function () { return null; })
        .then(function (sr) {
          var items = (sr && sr.tracks && sr.tracks.items) || [];
          if (items.length) return items;
          return api('GET', '/search?type=track&limit=10&q=' + encodeURIComponent(qName))
            .catch(function () { return null; })
            .then(function (sr2) {
              return ((sr2 && sr2.tracks && sr2.tracks.items) || []).filter(function (tr) {
                return (tr.artists || []).some(function (a) { return a.id === raw || (a.name || '').toLowerCase() === qName.toLowerCase(); });
              });
            });
        })
        .then(function (rawTracks) {
          artist.topTracks = rawTracks.map(function (x) { return normTrack(x); }).filter(Boolean);
          if (!artist.albums.length && !artist.singles.length) {
            artist.albums = extractAlbumsFromTracks(rawTracks);
          }
          return artist;
        });
    });
  }

  function releasePage(raw, group, offset) {
    return api('GET', '/artists/' + encodeURIComponent(raw) + '/albums?include_groups=' + group + '&limit=10' + (offset ? '&offset=' + offset : ''));
  }

  /** Where the page after this one starts; -1 = that was all, or there was no answer to go on from. */
  function nextRelease(page, offset) {
    if (!page) return offset;   // failed: this page is still to be read
    var next = offset + ((page.items && page.items.length) || 0);
    return next > offset && next < Number(page.total || 0) ? next : -1;
  }

  /** The releases of a page that are not on show yet (Spotify lists one release several times, once per region). */
  function newReleases(artist, page) {
    var seen = artist.releases.seen;
    return ((page && page.items) || []).filter(function (a) {
      if (!a || !a.id) return false;
      var look = String(a.name || '').toLowerCase() + '|' + (a.release_date || '') + '|' + (a.total_tracks || 0);
      if (seen[a.id] || seen[look]) return false;
      seen[a.id] = seen[look] = true;
      return true;
    }).map(normAlbum).filter(Boolean);
  }

  /** Other people's albums a busy artist sings on can run into the hundreds. */
  var APPEARS_MAX = 50;

  /**
   * Reads the rest of an artist's releases, 10 at a time (Spotify gives no more at once), and hands each part to
   * onPart(group, releases). Stops when alive() says the page is gone. Resolves to false when Spotify cut it short.
   */
  function loadAllReleases(artist, onPart, alive) {
    var order = ['album', 'single', 'compilation', 'appears_on'], next = artist.releases.next, waits = 0;
    function step() {
      if (!alive()) return true;
      var group = order.find(function (g) { return next[g] >= 0 && !(g === 'appears_on' && next[g] >= APPEARS_MAX); });
      if (!group) return true;
      return releasePage(artist.rawId, group, next[group]).then(function (page) {
        next[group] = nextRelease(page || {}, next[group]);
        var part = newReleases(artist, page);
        if (part.length && alive()) onPart(group, part);
        return step();
      }, function (err) {
        var pause = browseCooldownUntil - Date.now();   // asked to slow down: go on after the break
        if (pause <= 0 || ++waits > 3) return false;
        pause += 300;
        return new Promise(function (r) { setTimeout(r, pause); }).then(step);
      });
    }
    return Promise.resolve(step());
  }

  function toggleFollowArtist(artistId, follow) {
    var raw = stripSpPrefix(artistId);
    if (!raw) return Promise.reject(new Error('missing artist id'));
    var method = follow ? 'PUT' : 'DELETE';
    var artistUri = 'spotify:artist:' + raw;
    var onOk = function () {
      followCache.set(raw, !!follow);
      invalidateCachePrefix('/me/following', '/me/library');
      return !!follow;
    };
    return api(method, '/me/library?uris=' + encodeURIComponent(artistUri), null, { noCache: true }).then(onOk).catch(function (e1) {
      if (String(e1 && e1.message).indexOf('429') >= 0) throw e1;
      return api(method, '/me/library', { uris: [artistUri] }, { noCache: true }).then(onOk);
    }).catch(function (e2) {
      if (String(e2 && e2.message).indexOf('429') >= 0) throw e2;
      return api(method, '/me/following?type=artist&ids=' + encodeURIComponent(raw), null, { noCache: true }).then(onOk);
    });
  }

  function createPlaylist(name, desc) {
    if (!profile || !profile.id) return Promise.reject(new Error(L('프로필 없음')));
    return api('POST', '/users/' + encodeURIComponent(profile.id) + '/playlists', { name: name, description: desc || '', public: false }, { noCache: true })
      .then(function (p) { invalidateCachePrefix('/me/playlists'); return normPlaylist(p); });
  }

  function updatePlaylist(plId, name, desc) {
    var raw = stripSpPrefix(plId);
    return api('PUT', '/playlists/' + encodeURIComponent(raw), { name: name, description: desc || '' }, { noCache: true })
      .then(function () { invalidateCachePrefix('/me/playlists', '/playlists/' + encodeURIComponent(raw)); return true; });
  }

  function uploadPlaylistCover(plId, jpegB64) {
    var raw = stripSpPrefix(plId);
    return api('PUT', '/playlists/' + encodeURIComponent(raw) + '/images', jpegB64, { contentType: 'image/jpeg', noCache: true })
      .then(function () { invalidateCachePrefix('/me/playlists', '/playlists/' + encodeURIComponent(raw)); return true; });
  }

  function addTrackToPlaylist(plId, trackUri) {
    var raw = stripSpPrefix(plId);
    return api('POST', '/playlists/' + encodeURIComponent(raw) + '/items', { uris: [trackUri] }, { noCache: true })
      .catch(function () { return api('POST', '/playlists/' + encodeURIComponent(raw) + '/tracks', { uris: [trackUri] }, { noCache: true }); })
      .then(function () { invalidateCachePrefix('/me/playlists', '/playlists/' + encodeURIComponent(raw)); return true; });
  }

  /** B1B4: adds many songs at once (100 per request). */
  function addTracksToPlaylist(plId, uris) {
    var raw = stripSpPrefix(plId), parts = [];
    for (var i = 0; i < uris.length; i += 100) parts.push(uris.slice(i, i + 100));
    return parts.reduce(function (p, part) {
      return p.then(function () {
        return api('POST', '/playlists/' + encodeURIComponent(raw) + '/items', { uris: part }, { noCache: true })
          .catch(function () { return api('POST', '/playlists/' + encodeURIComponent(raw) + '/tracks', { uris: part }, { noCache: true }); });
      });
    }, Promise.resolve()).then(function () { invalidateCachePrefix('/me/playlists', '/playlists/' + encodeURIComponent(raw)); return true; });
  }

  function isYearEndWrappedName(nm) {
    var s = String(nm || '');
    return /(your top songs|wrapped|내 최애 곡|연말\s*결산|トップソング)/i.test(s)
      || (/20\d\d/.test(s) && /(top songs|최애|인기|리캡|wrapped)/i.test(s));
  }

  function extractYearNum(nm) {
    var match = String(nm || '').match(/20(\d\d)/);
    return match ? (2000 + Number(match[1])) : 0;
  }

  function isOfficialRecapPlaylist(rawPl) {
    if (!rawPl || !rawPl.name) return false;
    var ownerId = ((rawPl.owner && rawPl.owner.id) || '').toLowerCase();
    var ownerName = ((rawPl.owner && rawPl.owner.display_name) || '').toLowerCase();
    var nm = String(rawPl.name || '');
    var bySpotify = ownerId === 'spotify' || ownerName === 'spotify';
    var officialTitle = /(top songs|wrapped|your top|on repeat|repeat rewind|best of|인기\s*곡|최애\s*곡|연말\s*결산|리캡|톱\s*송|トップソング|まとめ)/i.test(nm);
    return (bySpotify && officialTitle) || isYearEndWrappedName(nm);
  }

  function fetchOfficialPlaylistsPaged() {
    return api('GET', '/me/playlists?limit=50').then(function (r1) {
      var list = ((r1 && r1.items) || []).slice();
      if (r1 && r1.next && list.length >= 50) {
        return api('GET', '/me/playlists?limit=50&offset=50').then(function (r2) {
          return list.concat((r2 && r2.items) || []);
        }).catch(function () { return list; });
      }
      return list;
    }).catch(function () { return []; }).then(function (all) {
      var seen = new Set();
      var out = all.filter(isOfficialRecapPlaylist).map(normPlaylist).filter(function (playlist) {
        if (!playlist || seen.has(playlist.id)) return false;
        seen.add(playlist.id);
        return true;
      });
      out.sort(function (a, b) {
        var ya = isYearEndWrappedName(a.name || a.title) ? Math.max(1, extractYearNum(a.name || a.title)) : 0;
        var yb = isYearEndWrappedName(b.name || b.title) ? Math.max(1, extractYearNum(b.name || b.title)) : 0;
        return yb - ya;
      });
      return out;
    });
  }

  function getTopForRecap(range) {
    var tr = range || 'long_term';
    var diskRecap = readDisk('recap_' + tr);
    return Promise.all([
      api('GET', '/me/top/tracks?time_range=' + tr + '&limit=20').catch(function () { return null; }),
      api('GET', '/me/top/artists?time_range=' + tr + '&limit=15').catch(function () { return null; }),
      fetchOfficialPlaylistsPaged()
    ]).then(function (r) {
      if (!r[0] && !r[1] && diskRecap) return diskRecap;
      var offPlaylists = r[2] || [];
      var out = {
        tracks: ((r[0] && r[0].items) || []).map(function (x) { return normTrack(x); }).filter(Boolean),
        artists: ((r[1] && r[1].items) || []).map(normArtist).filter(Boolean),
        playlists: offPlaylists
      };
      if (out.tracks.length || out.artists.length || out.playlists.length) writeDisk('recap_' + tr, out);
      return out;
    });
  }

  function getYearEndRecap(preferredId) {
    return Promise.all([
      fetchOfficialPlaylistsPaged(),
      api('GET', '/me/top/artists?time_range=long_term&limit=15').catch(function () { return null; })
    ]).then(function (rs) {
      var playlists = rs[0] || [];
      var topArtists = ((rs[1] && rs[1].items) || []).map(normArtist).filter(Boolean);
      var picked = null;
      if (preferredId) picked = playlists.find(function (p) { return p.rawId === preferredId || p.id === preferredId; }) || null;
      if (!picked) picked = playlists.find(function (p) { return isYearEndWrappedName(p.name || p.title); }) || playlists[0] || null;
      if (!picked) return { playlists: [], selectedPlaylist: null, tracks: [], artists: topArtists };
      return getPlaylist(picked.rawId || picked.id).then(function (full) {
        return {
          playlists: playlists,
          selectedPlaylist: picked,
          tracks: (full && full.tracks) || [],
          artists: topArtists
        };
      }).catch(function () {
        return { playlists: playlists, selectedPlaylist: picked, tracks: [], artists: topArtists };
      });
    });
  }

  function getDevices() {
    return api('GET', '/me/player/devices', null, { noCache: true }).then(function (r) {
      return (r && r.devices) || [];
    }).catch(function () { return []; });
  }

  function waitForSdkReady(ms) {
    if (sdkDeviceId && sdkReady) return Promise.resolve(sdkDeviceId);
    startSdk();
    return new Promise(function (resolve) {
      var done = false;
      var off = window.Bridge.on('spotify.sdkReady', function (id) {
        if (done) return;
        done = true; off(); resolve(id || sdkDeviceId);
      });
      setTimeout(function () { if (!done) { done = true; off(); resolve(sdkDeviceId || ''); } }, ms || 2500);
    });
  }

  function restartSdkAndWait(ms) {
    sdkReady = false;
    sdkDeviceId = '';
    return window.Bridge.invoke('spotify.sdkStop').catch(function () {}).then(function () {
      return new Promise(function (r) { setTimeout(r, 150); });
    }).then(function () {
      return waitForSdkReady(ms || 6500);
    });
  }

  function transferPlayback(devId, play) {
    if (!isConnected() || !devId) return Promise.resolve();
    return api('PUT', '/me/player', { device_ids: [devId], play: play !== false }, { play: true, noCache: true }).catch(function () {});
  }

  var overrideStartGuardUntil = 0;

  function playTracks(uris, offsetIndex, positionMs) {
    var guardActive = Date.now() < overrideStartGuardUntil;
    var readyPromise = (!sdkReady && (guardActive || !activeDeviceId || activeDeviceId === sdkDeviceId) && isConnected()) ? waitForSdkReady(7500) : Promise.resolve(guardActive ? sdkDeviceId : (activeDeviceId || sdkDeviceId));
    return readyPromise.then(function () {
      var target = guardActive ? sdkDeviceId : (activeDeviceId || sdkDeviceId);
      if (!target && isConnected()) return restartSdkAndWait(6500);
      return target;
    }).then(function () {
      var device = guardActive ? sdkDeviceId : (activeDeviceId || sdkDeviceId);
      if (guardActive && !device) {
        window.Bridge.toast(L('PC Spotify 플레이어가 아직 준비되지 않았어요.'));
        throw new Error('PC Spotify SDK not ready for override');
      }
      var q = device ? ('?device_id=' + encodeURIComponent(device)) : '';
      // Spotify PUT /me/player/play caps uris at ~100: window around offsetIndex so playlists > 100 tracks play cleanly!
      var sendUris = Array.isArray(uris) ? uris : [];
      var sendOffset = Math.max(0, Number(offsetIndex || 0));
      if (sendUris.length > 80) {
        var winStart = Math.max(0, Math.min(sendUris.length - 80, sendOffset - 15));
        sendUris = sendUris.slice(winStart, winStart + 80);
        sendOffset = Math.max(0, sendOffset - winStart);
      }
      var body = { uris: sendUris };
      if (sendOffset > 0) body.offset = { position: sendOffset };
      if (positionMs > 800) body.position_ms = Math.round(positionMs);
      return api('PUT', '/me/player/play' + q, body, { play: true }).catch(function (e) {
        return retryPlay(guardActive, device, q, body, e);
      });
    }).then(function () {
      afterPlayStarted();
    }).catch(function (e) {
      window.Bridge.toast(L('Spotify 재생 실패 (Premium 계정 또는 활성 기기 확인): ') + e.message);
    });
  }

  function retryPlay(guardActive, device, q, body, e) {
    if (String(e && e.message || '').indexOf('404') < 0) throw e;
    return getDevices().then(function (devices) {
      var liveDev = device && Array.isArray(devices) && devices.some(function (d) { return d && d.id === device; });
      if (liveDev) {
        return api('PUT', '/me/player', { device_ids: [device], play: false }, { play: true, noCache: true })
          .then(function () { return new Promise(function (r) { setTimeout(r, 350); }); })
          .then(function () { return api('PUT', '/me/player/play' + q, body, { play: true }); });
      }
      if (activeDeviceId === device) activeDeviceId = '';
      return restartSdkAndWait(6500).then(function (newDev) {
        if (newDev) {
          var nq = '?device_id=' + encodeURIComponent(newDev);
          return api('PUT', '/me/player/play' + nq, body, { play: true }).catch(function (e2) {
            if (String(e2 && e2.message || '').indexOf('404') < 0) throw e2;
            return api('PUT', '/me/player', { device_ids: [newDev], play: false }, { play: true, noCache: true })
              .then(function () { return new Promise(function (r) { setTimeout(r, 350); }); })
              .then(function () { return api('PUT', '/me/player/play' + nq, body, { play: true }); });
          });
        }
        if (guardActive) {
          window.Bridge.toast(L('PC Spotify 플레이어가 아직 준비되지 않았어요.'));
          throw e;
        }
        var fallback = Array.isArray(devices) ? devices.find(function (d) { return d && !d.is_restricted && d.id; }) : null;
        if (fallback) {
          activeDeviceId = fallback.id;
          return api('PUT', '/me/player/play?device_id=' + encodeURIComponent(fallback.id), body, { play: true });
        }
        throw e;
      });
    });
  }

  function afterPlayStarted() {
    var repeatMode = Number(window.Bridge.prefs.repeat || 0);
    if (repeatMode > 0) setTimeout(function () { setRepeat(repeatMode); }, 650);
    if (sdkReady && (!activeDeviceId || activeDeviceId === sdkDeviceId)) {
      setTimeout(function () {
        if (sdkReady && lastSdkPaused && (!activeDeviceId || activeDeviceId === sdkDeviceId)) {
          window.Bridge.invoke('spotify.sdkCmd', { cmd: 'resume' }).catch(function () {});
        }
      }, 1100);
    }
  }

  function setRepeat(mode) {
    if (!isConnected()) return Promise.resolve();
    var state = mode === 2 ? 'track' : (mode === 1 ? 'context' : 'off');
    var device = activeDeviceId || sdkDeviceId;
    var q = '?state=' + state + (device ? ('&device_id=' + encodeURIComponent(device)) : '');
    return api('PUT', '/me/player/repeat' + q, null, { play: true, noCache: true }).catch(function () {});
  }

  function setShuffle(on) {
    if (!isConnected()) return Promise.resolve();
    var device = activeDeviceId || sdkDeviceId;
    var q = '?state=' + (on ? 'true' : 'false') + (device ? ('&device_id=' + encodeURIComponent(device)) : '');
    return api('PUT', '/me/player/shuffle' + q, null, { play: true, noCache: true }).catch(function () {});
  }

  function pauseSdkOnly() {
    if (sdkReady) {
      return window.Bridge.invoke('spotify.sdkCmd', { cmd: 'pause' }).catch(function () {});
    }
    return Promise.resolve();
  }

  function pause() {
    if (sdkReady && (!activeDeviceId || activeDeviceId === sdkDeviceId)) {
      window.Bridge.invoke('spotify.sdkCmd', { cmd: 'pause' }).catch(function () {
        api('PUT', '/me/player/pause', null, { play: true }).catch(function () {});
      });
    } else {
      api('PUT', '/me/player/pause', null, { play: true }).catch(function () {});
    }
  }

  function resume() {
    if (sdkReady && (!activeDeviceId || activeDeviceId === sdkDeviceId)) {
      window.Bridge.invoke('spotify.sdkCmd', { cmd: 'resume' }).catch(function () {
        api('PUT', '/me/player/play', null, { play: true }).catch(function () {});
      });
    } else {
      api('PUT', '/me/player/play', null, { play: true }).catch(function () {});
    }
  }

  function seek(ms) {
    if (sdkReady && (!activeDeviceId || activeDeviceId === sdkDeviceId)) {
      window.Bridge.invoke('spotify.sdkCmd', { cmd: 'seek', arg: ms }).catch(function () {
        api('PUT', '/me/player/seek?position_ms=' + Math.round(ms), null, { play: true }).catch(function () {});
      });
    } else {
      api('PUT', '/me/player/seek?position_ms=' + Math.round(ms), null, { play: true }).catch(function () {});
    }
  }

  var volumeTimer = 0;

  /** This PC's player, or the Connect device chosen here; never a device Spotify happens to be playing on by itself. */
  function setVolume(v) {
    if (!activeDeviceId || activeDeviceId === sdkDeviceId) {
      if (sdkReady) window.Bridge.invoke('spotify.sdkCmd', { cmd: 'vol', arg: v }).catch(function () {});
      return;
    }
    clearTimeout(volumeTimer);
    volumeTimer = setTimeout(function () {   // one request per pause of the slider
      api('PUT', '/me/player/volume?volume_percent=' + Math.round(v * 100) + '&device_id=' + encodeURIComponent(activeDeviceId), null, { play: true }).catch(function () {});
    }, 180);
  }

  function toggleSaveTrack(rawId, save) {
    var raw = String(rawId || '').replace(/^sp:/, '').trim();
    var method = save ? 'PUT' : 'DELETE';
    var trackUri = 'spotify:track:' + raw;
    var onOk = function () { invalidateCachePrefix('/me/tracks', '/me/library'); return save; };
    return api(method, '/me/library?uris=' + encodeURIComponent(trackUri), null, { noCache: true }).then(onOk).catch(function (e1) {
      if (String(e1 && e1.message).indexOf('429') >= 0) throw e1;
      return api(method, '/me/tracks?ids=' + encodeURIComponent(raw), null, { noCache: true }).then(onOk);
    });
  }

  function getSidebarPlaylists() {
    if (!isConnected()) return Promise.resolve({ playlists: [] });
    return api('GET', '/me/playlists?limit=20').then(function (p) {
      var list = ((p && p.items) || []).map(normPlaylist).filter(Boolean);
      return { playlists: list };
    }).catch(function () { return { playlists: [] }; });
  }

  window.Spotify = {
    init: init,
    startLogin: startLogin,
    logout: logout,
    isConnected: isConnected,
    isPlayingHere: function () { return sdkReady && (!activeDeviceId || activeDeviceId === sdkDeviceId); },
    get profile() { return profile; },
    get sdkReady() { return sdkReady; },
    get sdkDeviceId() { return sdkDeviceId; },
    get activeDeviceId() { return activeDeviceId; },
    set activeDeviceId(v) { activeDeviceId = v; },
    get overrideStartGuardUntil() { return overrideStartGuardUntil; },
    set overrideStartGuardUntil(v) { overrideStartGuardUntil = Number(v || 0); },
    getHome: getHome,
    getCachedHome: getCachedHome,
    EXPLORE_GENRES: EXPLORE_GENRES,
    getExplore: getExplore,
    getLibrary: getLibrary,
    getSidebarPlaylists: getSidebarPlaylists,
    search: search,
    getAlbum: getAlbum,
    getPlaylist: getPlaylist,
    getArtist: getArtist,
    loadAllReleases: loadAllReleases,
    toggleFollowArtist: toggleFollowArtist,
    createPlaylist: createPlaylist,
    addTracksToPlaylist: addTracksToPlaylist,
    updatePlaylist: updatePlaylist,
    uploadPlaylistCover: uploadPlaylistCover,
    addTrackToPlaylist: addTrackToPlaylist,
    getTopForRecap: getTopForRecap,
    getYearEndRecap: getYearEndRecap,
    isOfficialRecapPlaylist: isOfficialRecapPlaylist,
    getDevices: getDevices,
    transferPlayback: transferPlayback,
    playTracks: playTracks,
    setRepeat: setRepeat,
    setShuffle: setShuffle,
    pause: pause,
    pauseSdkOnly: pauseSdkOnly,
    resume: resume,
    seek: seek,
    setVolume: setVolume,
    toggleSaveTrack: toggleSaveTrack,
    clearCache: function () { getCache.clear(); }
  };
})();
