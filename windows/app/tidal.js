/* ==========================================================================
   Prism PC TIDAL Integration (tidal.js)
   - Catalog/Search/Library/Recommendations: Official TIDAL OpenAPI v2 + OAuth 2.1 PKCE
   - Playback: Hidden WebView2 (tidal.com Web Player default, @tidal-music/player SDK fallback)
   ========================================================================== */
(function () {
  'use strict';

  var AUTH_URL = 'https://login.tidal.com/authorize';
  var SCOPES = 'user.read collection.read collection.write playlists.read playlists.write search.read playback recommendations.read entitlements.read';
  var COLOR_CYAN = '#00c4cc';
  var COLOR_MAX_GOLD = '#e5b84b';
  var AUDIO_QUALITIES = ['HI_RES_LOSSLESS', 'LOSSLESS', 'HIGH', 'LOW'];

  var accessToken = '';
  var refreshToken = '';
  var expiresAt = 0;
  var profile = null;
  var country = 'US';
  var connected = false;
  var sdkReady = false;
  var playGen = 0;
  var pendingLoad = null;
  var onStateCb = null;
  var onEndedCb = null;
  var authPollTimer = 0;
  var pendingAuth = null;
  var previewHintShown = false;

  // ---- Settings & Audio Quality ----
  function prefs() { return (window.Bridge && window.Bridge.prefs) || {}; }
  function savePrefs() { if (window.Bridge && window.Bridge.savePrefs) window.Bridge.savePrefs(); }

  function redirectUri() {
    var port = (window.Bridge && window.Bridge.info && window.Bridge.info.port) || 43821;
    return 'http://127.0.0.1:' + port + '/tidal-callback';
  }

  function clientId() {
    return String(prefs().tidalClientId || '').trim();
  }

  function isWebSignedIn() {
    return !!prefs().tidalWebSignedIn;
  }

  function setWebSignedIn(on) {
    prefs().tidalWebSignedIn = !!on;
    if (!on) prefs().tidalWebQuality = '';
    savePrefs();
    sdkReady = false;
    window.Bridge.invoke('tidal.sdkStop').catch(function () {});
    window.Bridge.emit('tidal.authChanged');
  }

  function audioQuality() {
    var q = String(prefs().tidalAudioQuality || 'LOSSLESS');
    return AUDIO_QUALITIES.indexOf(q) >= 0 ? q : 'LOSSLESS';
  }

  function resetCustomThemeForMax() {
    var p = prefs();
    p.tidalAccentCustom = false;
    p.tidalEColorCustom = false;
    p.tidalMaxGold = true;
    savePrefs();
  }

  function setAudioQuality(q) {
    var clean = AUDIO_QUALITIES.indexOf(q) >= 0 ? q : 'LOSSLESS';
    prefs().tidalAudioQuality = clean;
    if (clean === 'HI_RES_LOSSLESS') resetCustomThemeForMax();
    else savePrefs();
    window.Bridge.invoke('tidal.sdkCmd', { cmd: 'quality', arg: 0, str: clean }).catch(function () {});
    window.Bridge.emit('tidal.authChanged');
  }

  function detectedWebQuality() {
    return String(prefs().tidalWebQuality || '');
  }

  function setDetectedWebQuality(q) {
    if (!q) return;
    var norm = String(q).trim().toUpperCase();
    if (norm === 'HI_RES') norm = 'HI_RES_LOSSLESS';
    if (AUDIO_QUALITIES.indexOf(norm) < 0) return;
    if (prefs().tidalWebQuality !== norm) {
      prefs().tidalWebQuality = norm;
      savePrefs();
      window.Bridge.emit('tidal.authChanged');
    }
  }

  function isMaxQuality() {
    if (isWebSignedIn()) {
      var webQuality = detectedWebQuality();
      if (webQuality) return webQuality === 'HI_RES_LOSSLESS' || webQuality === 'HI_RES';
    }
    return audioQuality() === 'HI_RES_LOSSLESS';
  }

  function brandColor() {
    return isMaxQuality() ? COLOR_MAX_GOLD : COLOR_CYAN;
  }

  function audioQualityLabel(q) {
    if (q === 'HI_RES_LOSSLESS' || q === 'HI_RES') return L('Max (Hi-Res FLAC · 최대 24-bit/192 kHz)');
    if (q === 'HIGH') return 'Normal (AAC 320 kbps)';
    if (q === 'LOW') return L('Low (AAC 96 kbps · 데이터 절약)');
    return L('High (FLAC · 16-bit/44.1 kHz 무손실)');
  }

  function audioQualityShortLabel(q) {
    if (q === 'HI_RES_LOSSLESS' || q === 'HI_RES') return 'Max';
    if (q === 'LOSSLESS') return 'High';
    if (q === 'HIGH') return 'Normal';
    if (q === 'LOW') return 'Low';
    return '';
  }

  function randomStr(len) {
    var chars = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~';
    var bytes = new Uint8Array(len);
    crypto.getRandomValues(bytes);
    var out = '';
    for (var i = 0; i < len; i++) out += chars[bytes[i] % chars.length];
    return out;
  }

  function sha256B64Url(text) {
    var data = new TextEncoder().encode(text);
    return crypto.subtle.digest('SHA-256', data).then(function (buf) {
      var list = new Uint8Array(buf);
      var bin = '';
      for (var i = 0; i < list.length; i++) bin += String.fromCharCode(list[i]);
      return btoa(bin).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
    });
  }

  function init(callbacks) {
    onStateCb = callbacks && callbacks.onState;
    onEndedCb = callbacks && callbacks.onEnded;

    bindTidalEvents();

    return Promise.all([
      window.Bridge.invoke('vault.get', { key: 'tidal_token' }).catch(function () { return ''; }),
      window.Bridge.invoke('vault.get', { key: 'tidal_refresh' }).catch(function () { return ''; }),
      window.Bridge.invoke('vault.get', { key: 'tidal_exp' }).catch(function () { return '0'; })
    ]).then(function (vals) {
      return restoreTokens(vals);
    });
  }

  function bindTidalEvents() {
    window.Bridge.on('tidal.sdk', function (msg) {
      if (!msg) return;
      if (msg.type === 'needCreds') {
        sendCredentials();
      } else if (msg.type === 'ready') {
        sdkReady = true;
        if (pendingLoad) {
          var p = pendingLoad;
          pendingLoad = null;
          window.Bridge.invoke('tidal.sdkLoad', p).catch(function () {});
        }
      } else if (msg.type === 'state') {
        return onSdkState(msg);
      } else if (msg.type === 'quality') {
        var q = String(msg.quality || '');
        if (q && (q === 'HI_RES_LOSSLESS' || q === 'HI_RES' || !detectedWebQuality())) {
          setDetectedWebQuality(q);
        }
      } else if (msg.type === 'preview') {
        hintPreviewOnly();
      } else if (msg.type === 'ended') {
        if (msg.gen === playGen && onEndedCb) onEndedCb();
      } else if (msg.type === 'error') {
        window.Bridge.toast(L('TIDAL 재생 오류: ') + (msg.message || L('권한 또는 구독을 확인해 주세요')));
      }
    });

    window.Bridge.on('auth.callback', function (cb) {
      if (!cb || !pendingAuth) return;
      if (!cb.error && cb.state !== pendingAuth.state) return;
      completeAuthCallback(cb);
    });

    window.Bridge.on('tidal.webDialogDone', function (msg) {
      return onWebDialogDone(msg);
    });
  }

  function hintPreviewOnly() {
    if (!previewHintShown && !isWebSignedIn()) {
      previewHintShown = true;
      window.Bridge.toast(L('Third-party API 키는 30초 미리듣기만 지원됩니다. 설정 → TIDAL 계정에서 웹 플레이어에 로그인해 주세요.'));
    }
  }

  function sendCredentials() {
    ensureToken().then(function (token) {
      var ensureUid = (profile && profile.id) ? Promise.resolve(profile) : loadProfile();
      return ensureUid.then(function (p) {
        return window.Bridge.invoke('tidal.sdkCreds', {
          clientId: clientId(),
          token: token || '',
          userId: (p && p.id) || '',
          expires: expiresAt || (Date.now() + 3600000),
          scopes: SCOPES,
          quality: audioQuality()
        });
      });
    }).catch(function () {
      window.Bridge.invoke('tidal.sdkCreds', { clientId: clientId(), token: '', userId: '', expires: 0, scopes: SCOPES, quality: audioQuality() }).catch(function () {});
    });
  }

  function onSdkState(msg) {
    if (msg.gen !== playGen) return;
    if (onStateCb) {
      onStateCb({
        playing: !!msg.playing,
        posMs: Number(msg.posMs || 0),
        durMs: Number(msg.durMs || 0),
        format: String(msg.format || '')
      });
    }
  }

  function onWebDialogDone(msg) {
    if (!msg) return;
    if (msg.mode === 'webLogin') {
      setWebSignedIn(true);
      window.Bridge.toast(L('TIDAL 웹 플레이어에 연결됐어요'));
    } else if (msg.mode === 'webSettings') {
      if (msg.quality) setDetectedWebQuality(msg.quality);
      if (isMaxQuality() || msg.quality === 'HI_RES_LOSSLESS' || msg.quality === 'HI_RES') {
        resetCustomThemeForMax();
      }
      setWebSignedIn(true);
    }
  }

  function restoreTokens(vals) {
    accessToken = vals[0] || '';
    refreshToken = vals[1] || '';
    expiresAt = Number(vals[2] || 0);
    connected = !!(refreshToken || accessToken);
    if (connected) {
      loadProfile().then(function () {
        window.Bridge.emit('tidal.authChanged');
        if (window.Player && window.Player.syncOverrideConfig) window.Player.syncOverrideConfig();
      }).catch(function () {});
    }
    return connected;
  }

  // ---- OAuth 2.1 PKCE & In-App Dialogs ----
  function openWebSignIn() {
    return window.Bridge.invoke('tidal.openDialog', {
      mode: 'webLogin',
      url: 'https://tidal.com/',
      title: L('TIDAL 일반 로그인 (웹 플레이어)')
    });
  }

  function openWebSettings() {
    return window.Bridge.invoke('tidal.openDialog', {
      mode: 'webSettings',
      url: 'https://tidal.com/settings',
      title: L('TIDAL 스트리밍 음질 설정')
    });
  }

  function openDeveloperDashboard() {
    return window.Bridge.invoke('tidal.openDialog', {
      mode: 'dashboard',
      url: 'https://developer.tidal.com/dashboard',
      title: L('TIDAL 개발자 대시보드')
    });
  }

  function signOutWeb() {
    setWebSignedIn(false);
    return window.Bridge.invoke('tidal.webSignOut').catch(function () {});
  }

  function saveTokens(token) {
    if (!token) return Promise.resolve();
    if (token.access_token) accessToken = token.access_token;
    if (token.refresh_token) refreshToken = token.refresh_token;
    var expSec = Number(token.expires_in || 3600);
    expiresAt = Date.now() + Math.max(60, expSec - 60) * 1000;
    connected = !!(refreshToken || accessToken);
    if (token.user) {
      profile = {
        id: String(token.user.userId || token.user.id || ''),
        name: String(token.user.username || token.user.email || 'TIDAL'),
        country: String(token.user.countryCode || country || 'US').toUpperCase()
      };
      if (profile.country.length === 2) country = profile.country;
    }
    return Promise.all([
      window.Bridge.invoke('vault.set', { key: 'tidal_token', val: accessToken }),
      window.Bridge.invoke('vault.set', { key: 'tidal_refresh', val: refreshToken }),
      window.Bridge.invoke('vault.set', { key: 'tidal_exp', val: String(expiresAt) })
    ]);
  }

  function login() {
    var clientIdText = clientId();
    if (!clientIdText) {
      window.Bridge.toast(L('설정에서 TIDAL Client ID를 먼저 입력해 주세요'));
      return Promise.reject(new Error(L('Client ID 없음')));
    }
    var verifier = randomStr(64);
    var state = randomStr(24);
    return Promise.all([
      window.Bridge.invoke('auth.reset', { state: state }),
      sha256B64Url(verifier)
    ]).then(function (result) {
      var challenge = result[1];
      var url = AUTH_URL + '?response_type=code'
        + '&client_id=' + encodeURIComponent(clientIdText)
        + '&redirect_uri=' + encodeURIComponent(redirectUri())
        + '&scope=' + encodeURIComponent(SCOPES)
        + '&state=' + encodeURIComponent(state)
        + '&code_challenge_method=S256'
        + '&code_challenge=' + encodeURIComponent(challenge);
      window.Bridge.invoke('tidal.openDialog', {
        mode: 'oauth',
        url: url,
        title: L('TIDAL API 연결')
      }).catch(function () {
        window.Bridge.invoke('sys.openExternal', { url: url }).catch(function () {});
      });
      return pollAuthCallback(verifier, state);
    });
  }

  function completeAuthCallback(cb) {
    var pa = pendingAuth;
    if (!pa) return;
    pendingAuth = null;
    clearInterval(authPollTimer);
    if (cb.error) {
      var err = new Error(cb.error);
      window.Bridge.toast(L('TIDAL 연결 실패: ') + err.message);
      pa.reject(err);
      return;
    }
    if (!cb.code || cb.state !== pa.state) {
      var err2 = new Error(L('state 불일치'));
      window.Bridge.toast(L('TIDAL 연결 실패: ') + err2.message);
      pa.reject(err2);
      return;
    }
    var form = 'grant_type=authorization_code'
      + '&client_id=' + encodeURIComponent(clientId())
      + '&code=' + encodeURIComponent(cb.code)
      + '&redirect_uri=' + encodeURIComponent(redirectUri())
      + '&code_verifier=' + encodeURIComponent(pa.verifier);
    window.Bridge.invoke('tidal.tokenReq', { form: form }).then(function (response) {
      if (!response || response.status >= 400) {
        var detail = '';
        try { var json = JSON.parse((response && response.body) || '{}'); detail = json.error_description || json.error || ''; } catch (_) {}
        throw new Error(L('토큰 교환 실패 (') + (response && response.status) + (detail ? ': ' + detail : '') + ')');
      }
      var token = JSON.parse(response.body || '{}');
      return saveTokens(token).then(loadProfile).then(function () {
        window.Bridge.toast(L('TIDAL에 연결됐어요'));
        window.Bridge.emit('tidal.authChanged');
        if (window.Player && window.Player.syncOverrideConfig) window.Player.syncOverrideConfig();
        pa.resolve(true);
      });
    }).catch(function (e) {
      window.Bridge.toast(L('TIDAL 연결 실패: ') + ((e && e.message) || L('알 수 없는 오류')));
      pa.reject(e);
    });
  }

  function pollAuthCallback(verifier, expectedState) {
    clearInterval(authPollTimer);
    return new Promise(function (resolve, reject) {
      pendingAuth = { verifier: verifier, state: expectedState, resolve: resolve, reject: reject };
      var tries = 0;
      authPollTimer = setInterval(function () {
        if (!pendingAuth) { clearInterval(authPollTimer); return; }
        if (++tries > 180) {
          clearInterval(authPollTimer);
          var pa = pendingAuth; pendingAuth = null;
          if (pa) pa.reject(new Error(L('시간 초과')));
          return;
        }
        window.Bridge.invoke('auth.poll').then(function (cb) {
          if (!cb || !pendingAuth) return;
          completeAuthCallback(cb);
        }).catch(function () {});
      }, 650);
    });
  }

  function logout() {
    accessToken = '';
    refreshToken = '';
    expiresAt = 0;
    profile = null;
    connected = false;
    sdkReady = false;
    forgetHome();
    prefs().tidalWebSignedIn = false;
    prefs().tidalWebQuality = '';
    savePrefs();
    window.Bridge.invoke('tidal.sdkStop').catch(function () {});
    window.Bridge.invoke('tidal.webSignOut').catch(function () {});
    return Promise.all([
      window.Bridge.invoke('vault.set', { key: 'tidal_token', val: '' }),
      window.Bridge.invoke('vault.set', { key: 'tidal_refresh', val: '' }),
      window.Bridge.invoke('vault.set', { key: 'tidal_exp', val: '0' })
    ]).then(function () {
      window.Bridge.emit('tidal.authChanged');
      if (window.Player && window.Player.syncOverrideConfig) window.Player.syncOverrideConfig();
    });
  }

  // ---- OpenAPI v2 Client & JSON:API Parsers ----
  var renewing = null;

  function ensureToken() {
    if (accessToken && Date.now() < expiresAt) return Promise.resolve(accessToken);
    if (!refreshToken) {
      return accessToken ? Promise.resolve(accessToken) : Promise.reject(new Error(L('TIDAL 로그인 필요')));
    }
    // B1E3: one renewal for all requests that wait: the refresh token may only be good for one
    if (renewing) return renewing;
    var used = refreshToken;
    var form = 'grant_type=refresh_token&refresh_token=' + encodeURIComponent(used)
      + '&client_id=' + encodeURIComponent(clientId());
    renewing = window.Bridge.invoke('tidal.tokenReq', { form: form }).then(function (response) {
      if (!response || response.status >= 400) throw new Error(L('TIDAL 토큰 갱신 실패'));
      if (refreshToken !== used) throw new Error(L('TIDAL 로그인 필요'));   // signed out while waiting
      return saveTokens(JSON.parse(response.body || '{}')).then(function () { return accessToken; });
    }).finally(function () { renewing = null; });
    return renewing;
  }

  function api(method, path, bodyObj) {
    return ensureToken().then(function (token) {
      var args = { method: method || 'GET', path: path, token: token };
      if (bodyObj !== undefined && bodyObj !== null) {
        args.body = typeof bodyObj === 'string' ? bodyObj : JSON.stringify(bodyObj);
      }
      return window.Bridge.invoke('tidal.api', args).then(function (response) {
        if (!response || response.status >= 400) throw new Error('TIDAL API ' + (response && response.status));
        if (!response.body || !response.body.trim()) return {};
        return JSON.parse(response.body);
      });
    });
  }

  /** B1B4: a playlist with these TIDAL track ids (v2 JSON:API); resolves to its id. */
  function createPlaylist(name, desc, trackIds) {
    var body = { data: { type: 'playlists', attributes: { name: name, description: desc || '', accessType: 'UNLISTED' } } };
    return api('POST', '/playlists?countryCode=' + encodeURIComponent(country), body).then(function (doc) {
      var id = doc && doc.data && doc.data.id;
      if (!id) throw new Error('TIDAL playlist not created');
      var parts = [];
      for (var i = 0; i < trackIds.length; i += 20) parts.push(trackIds.slice(i, i + 20));
      return parts.reduce(function (p, part) {
        return p.then(function () {
          return api('POST', '/playlists/' + encodeURIComponent(id) + '/relationships/items?countryCode=' + encodeURIComponent(country),
            { data: part.map(function (t) { return { type: 'tracks', id: String(t) }; }) });
        });
      }, Promise.resolve()).then(function () { return String(id); });
    });
  }

  function loadProfile() {
    if (!connected) return Promise.resolve(null);
    return api('GET', '/users/me').then(function (doc) {
      var d = doc && doc.data;
      if (d) {
        var attributes = d.attributes || {};
        var countryCode = String(attributes.country || attributes.countryCode || country || 'US').toUpperCase();
        if (countryCode.length === 2) country = countryCode;
        profile = {
          id: String(d.id || (profile && profile.id) || ''),
          name: String(attributes.username || attributes.email || (profile && profile.name) || 'TIDAL'),
          country: country
        };
      }
      return profile;
    }).catch(function () { return profile; });
  }

  // ---- JSON:API v2 Parsers ----
  function parseIsoDurationMs(iso) {
    if (!iso) return 0;
    var match = /^PT(?:(\d+)H)?(?:(\d+)M)?(?:(\d+(?:\.\d+)?)S)?$/i.exec(String(iso).trim());
    if (!match) {
      var sec = Number(iso);
      return isFinite(sec) ? Math.round(sec * 1000) : 0;
    }
    var h = Number(match[1] || 0), min = Number(match[2] || 0), s = Number(match[3] || 0);
    return Math.round(((h * 3600) + (min * 60) + s) * 1000);
  }

  function indexIncluded(doc) {
    var map = Object.create(null);
    var included = doc && doc.included;
    if (Array.isArray(included)) {
      for (var i = 0; i < included.length; i++) {
        var o = included[i];
        if (o && o.type && o.id) map[o.type + ':' + o.id] = o;
      }
    }
    return map;
  }

  function pickLink(list, targetPx) {
    if (!Array.isArray(list) || !list.length) return '';
    var best = '', bestDiff = 1e9;
    for (var i = 0; i < list.length; i++) {
      var item = list[i];
      if (!item || !item.href || String(item.href).indexOf('https://') !== 0) continue;
      var w = (item.meta && item.meta.width) || 640;
      var diff = Math.abs(w - targetPx);
      if (!best || diff < bestDiff) { best = item.href; bestDiff = diff; }
    }
    return best;
  }

  function resolveArtwork(result, included, targetPx) {
    if (!result) return '';
    var attributes = result.attributes || {};
    var u = pickLink(attributes.imageLinks, targetPx) || pickLink(attributes.files, targetPx);
    if (u) return u;
    var rels = result.relationships;
    if (rels && included) {
      var keys = ['coverArt', 'profileArt', 'artworks'];
      for (var k = 0; k < keys.length; k++) {
        var r = rels[keys[k]];
        if (!r || !r.data) continue;
        var list = Array.isArray(r.data) ? r.data : [r.data];
        for (var i = 0; i < list.length; i++) {
          var ref = list[i];
          var hit = ref && included[ref.type + ':' + ref.id];
          var found = resolveArtwork(hit, null, targetPx);
          if (found) return found;
        }
      }
    }
    return '';
  }

  function related(result, relName, included) {
    var out = [];
    var r = result && result.relationships && result.relationships[relName];
    if (!r || !r.data || !included) return out;
    var list = Array.isArray(r.data) ? r.data : [r.data];
    for (var i = 0; i < list.length; i++) {
      var ref = list[i];
      var hit = ref && included[ref.type + ':' + ref.id];
      if (hit) out.push(hit);
    }
    return out;
  }

  function qualityFromTags(tags) {
    if (!Array.isArray(tags)) return { lossless: false, bits: 0, sampleRate: 0, codec: 'TIDAL' };
    var up = tags.map(function (t) { return String(t || '').toUpperCase(); });
    if (up.some(function (t) { return t.indexOf('HIRES') >= 0 || t.indexOf('HI_RES') >= 0; })) {
      return { lossless: true, bits: 24, sampleRate: 0, codec: 'TIDAL MAX' };   // up to 192 kHz: only the stream knows
    }
    if (up.some(function (t) { return t.indexOf('LOSSLESS') >= 0; })) {
      return { lossless: true, bits: 16, sampleRate: 44100, codec: 'FLAC' };
    }
    return { lossless: false, bits: 0, sampleRate: 0, codec: 'AAC' };
  }

  function parseTrack(tr, included) {
    if (!tr || !tr.id || !tr.attributes) return null;
    var attributes = tr.attributes;
    var title = String(attributes.title || '').trim();
    if (!title) return null;
    var version = String(attributes.version || '').trim();
    if (version && title.toLowerCase().indexOf(version.toLowerCase()) < 0) {
      title = title + ' (' + version + ')';
    }
    var ars = related(tr, 'artists', included);
    var arName = ars.map(function (a) { return (a.attributes && a.attributes.name) || ''; }).filter(Boolean).join(', ') || 'TIDAL';
    var arId = (ars[0] && ars[0].id) || '';
    var als = related(tr, 'albums', included);
    var album = als[0] || null;
    var alId = albumIdOf(tr, album);
    var art = (album ? resolveArtwork(album, included, 640) : '') || resolveArtwork(tr, included, 640);
    var q = qualityFromTags(attributes.mediaTags);
    return {
      id: 'tidal:' + tr.id,
      rawId: String(tr.id),
      uri: 'tidal:track:' + tr.id,
      source: 'tidal',
      title: title,
      artist: arName,
      artistId: arId ? ('tidal:' + arId) : '',
      album: (album && album.attributes && album.attributes.title) || '',
      albumId: alId ? ('tidal:' + alId) : '',
      albumRawId: alId,
      art: art,
      duration: parseIsoDurationMs(attributes.duration),
      lossless: q.lossless,
      bits: q.bits,
      sampleRate: q.sampleRate,
      codec: q.codec
    };
  }

  function albumIdOf(tr, album) {
    var alId = (album && album.id) ? String(album.id) : '';
    if (!alId) {
      var alRel = tr.relationships && tr.relationships.albums && tr.relationships.albums.data;
      if (Array.isArray(alRel) && alRel[0] && alRel[0].id) alId = String(alRel[0].id);
      else if (alRel && alRel.id) alId = String(alRel.id);
    }
    return alId;
  }

  function parseAlbum(album, included) {
    if (!album || !album.id || !album.attributes) return null;
    var ars = related(album, 'artists', included);
    var arName = ars.map(function (a) { return (a.attributes && a.attributes.name) || ''; }).filter(Boolean).join(', ');
    return {
      id: 'tidal:' + album.id,
      rawId: String(album.id),
      source: 'tidal',
      title: String(album.attributes.title || 'Album'),
      artist: arName || String(album.attributes.releaseDate || ''),
      art: resolveArtwork(album, included, 640),
      year: String(album.attributes.releaseDate || '').slice(0, 4)
    };
  }

  function parseArtist(artist, included) {
    if (!artist || !artist.id || !artist.attributes) return null;
    return {
      id: 'tidal:' + artist.id,
      rawId: String(artist.id),
      source: 'tidal',
      name: String(artist.attributes.name || 'Artist'),
      art: resolveArtwork(artist, included, 480)
    };
  }

  function parsePlaylist(playlist, included) {
    if (!playlist || !playlist.id || !playlist.attributes) return null;
    return {
      id: 'tidal:' + playlist.id,
      rawId: String(playlist.id),
      source: 'tidal',
      name: String(playlist.attributes.name || 'Playlist'),
      title: String(playlist.attributes.name || 'Playlist'),
      desc: String(playlist.attributes.description || ''),
      count: Number(playlist.attributes.numberOfItems || 0),
      art: resolveArtwork(playlist, included, 640)
    };
  }

  // ---- Artwork Hydration ----
  function buildFilterIds(ids) {
    return ids.map(function (id) { return 'filter[id]=' + encodeURIComponent(id); }).join('&');
  }

  var MOST_SONGS = 300;

  function nextPage(part) {
    var next = String((part && part.links && part.links.next) || '');
    if (!next) return '';
    if (next.indexOf('include=') < 0) next += (next.indexOf('?') < 0 ? '?' : '&') + 'include=items';
    return next.indexOf('http') === 0 || next.charAt(0) === '/' ? next : '/' + next;
  }

  /** B1E7: an album, playlist or collection answers with its first songs only; the rest follow page by page. */
  function readMoreSongs(data, songs) {
    var seen = new Set();
    function step(path) {
      if (!path || songs.length >= MOST_SONGS || seen.has(path)) return Promise.resolve(songs);
      seen.add(path);
      return api('GET', path).then(function (page) {
        var included = indexIncluded(page);
        (page.data || []).forEach(function (ref) {
          var song = ref && parseTrack(included[ref.type + ':' + ref.id], included);
          if (song) songs.push(song);
        });
        return step(nextPage(page));
      }).catch(function () { return songs; });
    }
    return step(nextPage(data && data.relationships && data.relationships.items));
  }

  function hydrateTracks(list) {
    var items = (list || []).slice();
    if (!items.length) return Promise.resolve(items);

    // Pass 1: resolve missing artist / albumId via repeated filter[id]
    var p1 = fetchTrackDetails(items);

    // Pass 2: batch-fetch /albums?filter[id]=...&include=coverArt for all tracks missing art
    return p1.then(function () {
      return fetchMissingArt(items);
    });
  }

  function fetchTrackDetails(items) {
    var needTracks = [];
    items.forEach(function (track) {
      if (!track) return;
      var hasAlbum = !!track.albumRawId;
      var hasArtist = track.artist && track.artist !== 'TIDAL';
      if (hasAlbum && hasArtist) return;
      if (track.rawId && needTracks.indexOf(track.rawId) < 0 && needTracks.length < MOST_SONGS) needTracks.push(track.rawId);
    });

    var p1 = Promise.resolve();
    for (var off = 0; off < needTracks.length; off += 20) {
      (function (chunk) {
        p1 = p1.then(function () {
          return api('GET', '/tracks?countryCode=' + encodeURIComponent(country)
            + '&' + buildFilterIds(chunk) + '&include=artists,albums')
            .then(function (doc) {
              var included = indexIncluded(doc);
              var map = Object.create(null);
              (doc.data || []).forEach(function (d) {
                var pt = parseTrack(d, included);
                if (pt) map[pt.rawId] = pt;
              });
              for (var i = 0; i < items.length; i++) {
                if (items[i] && map[items[i].rawId]) items[i] = map[items[i].rawId];
              }
            }).catch(function () {});
        });
      })(needTracks.slice(off, off + 20));
    }
    return p1;
  }

  function fetchMissingArt(items) {
    var needAlbums = [];
    items.forEach(function (t) {
      if (!t || t.art || !t.albumRawId) return;
      if (needAlbums.indexOf(t.albumRawId) < 0 && needAlbums.length < MOST_SONGS) needAlbums.push(t.albumRawId);
    });
    if (!needAlbums.length) return items;
    var artMap = Object.create(null);
    var p2 = Promise.resolve();
    for (var off2 = 0; off2 < needAlbums.length; off2 += 20) {
      (function (chunk) {
        p2 = p2.then(function () {
          return api('GET', '/albums?countryCode=' + encodeURIComponent(country)
            + '&' + buildFilterIds(chunk) + '&include=coverArt')
            .then(function (doc) {
              var included = indexIncluded(doc);
              (doc.data || []).forEach(function (album) {
                if (!album || !album.id) return;
                var big = resolveArtwork(album, included, 640);
                if (big) artMap[String(album.id)] = big;
              });
            }).catch(function () {});
        });
      })(needAlbums.slice(off2, off2 + 20));
    }
    return p2.then(function () {
      items.forEach(function (t) {
        if (t && !t.art && t.albumRawId && artMap[t.albumRawId]) t.art = artMap[t.albumRawId];
      });
      return items;
    });
  }

  function hydrateAlbums(list) {
    var items = (list || []).slice();
    var need = [];
    items.forEach(function (album) {
      if (album && !album.art && album.rawId && need.indexOf(album.rawId) < 0 && need.length < 40) need.push(album.rawId);
    });
    if (!need.length) return Promise.resolve(items);
    var p = Promise.resolve();
    for (var off = 0; off < need.length; off += 20) {
      (function (chunk) {
        p = p.then(function () {
          return api('GET', '/albums?countryCode=' + encodeURIComponent(country)
            + '&' + buildFilterIds(chunk) + '&include=artists,coverArt')
            .then(function (doc) {
              var included = indexIncluded(doc);
              var map = Object.create(null);
              (doc.data || []).forEach(function (d) {
                var pa = parseAlbum(d, included);
                if (pa) map[pa.rawId] = pa;
              });
              for (var i = 0; i < items.length; i++) {
                if (items[i] && map[items[i].rawId]) items[i] = map[items[i].rawId];
              }
            }).catch(function () {});
        });
      })(need.slice(off, off + 20));
    }
    return p.then(function () { return items; });
  }

  function hydrateArtists(list) {
    var items = (list || []).slice();
    var need = [];
    items.forEach(function (artist) {
      if (artist && !artist.art && artist.rawId && need.indexOf(artist.rawId) < 0 && need.length < 40) need.push(artist.rawId);
    });
    if (!need.length) return Promise.resolve(items);
    var p = Promise.resolve();
    for (var off = 0; off < need.length; off += 20) {
      (function (chunk) {
        p = p.then(function () {
          return api('GET', '/artists?countryCode=' + encodeURIComponent(country)
            + '&' + buildFilterIds(chunk) + '&include=profileArt')
            .then(function (doc) {
              var included = indexIncluded(doc);
              var map = Object.create(null);
              (doc.data || []).forEach(function (d) {
                var pa = parseArtist(d, included);
                if (pa) map[pa.rawId] = pa;
              });
              for (var i = 0; i < items.length; i++) {
                if (items[i] && map[items[i].rawId]) items[i] = map[items[i].rawId];
              }
            }).catch(function () {});
        });
      })(need.slice(off, off + 20));
    }
    return p.then(function () { return items; });
  }

  // ---- Search, Library & Home Recommendations ----
  function unwrapSearchDoc(doc) {
    var raw = doc && doc.data;
    return Array.isArray(raw) ? (raw[0] || null) : (raw || null);
  }

  function searchApi(query, include) {
    return api('GET', '/searchResults?filter[query]=' + encodeURIComponent(query)
      + '&countryCode=' + encodeURIComponent(country)
      + '&include=' + include);
  }

  function search(query) {
    var trimmed = String(query || '').trim();
    if (!connected || !trimmed) return Promise.resolve({ tracks: [], albums: [], artists: [], playlists: [] });
    return searchApi(trimmed, 'topHits,tracks,albums,artists,playlists')
      .catch(function () { return searchApi(trimmed, 'tracks,albums,artists,playlists'); })
      .then(function (doc) {
        var included = indexIncluded(doc);
        var data = unwrapSearchDoc(doc);
        var tracks = related(data, 'tracks', included).map(function (x) { return parseTrack(x, included); }).filter(Boolean);
        var albums = related(data, 'albums', included).map(function (x) { return parseAlbum(x, included); }).filter(Boolean);
        var artists = related(data, 'artists', included).map(function (x) { return parseArtist(x, included); }).filter(Boolean);
        var playlists = related(data, 'playlists', included).map(function (x) { return parsePlaylist(x, included); }).filter(Boolean);
        if (!tracks.length && !albums.length && !artists.length && !playlists.length && Array.isArray(doc && doc.included)) {
          doc.included.forEach(function (node) {
            if (!node || !node.type) return;
            if (node.type === 'tracks') { var pt = parseTrack(node, included); if (pt) tracks.push(pt); }
            else if (node.type === 'albums') { var pa = parseAlbum(node, included); if (pa) albums.push(pa); }
            else if (node.type === 'artists') { var par = parseArtist(node, included); if (par) artists.push(par); }
            else if (node.type === 'playlists') { var ppl = parsePlaylist(node, included); if (ppl) playlists.push(ppl); }
          });
        }
        return Promise.all([
          hydrateTracks(tracks),
          hydrateAlbums(albums),
          hydrateArtists(artists),
          hydratePlaylists(playlists)
        ]).then(function (result) {
          return { tracks: result[0], albums: result[1], artists: result[2], playlists: result[3] };
        });
      }).catch(function () { return { tracks: [], albums: [], artists: [], playlists: [], failed: true }; });
  }

  function fetchCollection(kind) {
    if (!connected) return Promise.resolve([]);
    var ensure = (profile && profile.id) ? Promise.resolve(profile) : loadProfile();
    return ensure.then(function (p) {
      var uid = p && p.id;
      if (!uid) return [];
      if (kind === 'playlists') {
        return fetchPlaylistPages(uid);
      }

      // 1) Current TIDAL OpenAPI v2 resource-specific collection endpoints (/userCollection*/me)
      var candidates = kind === 'tracks'
        ? ['/userCollectionTracks/me?include=items,items.artists,items.albums,items.albums.coverArt',
           '/userCollectionTracks/me?include=items,items.artists,items.albums']
        : kind === 'albums'
        ? ['/userCollectionAlbums/me?include=items,items.artists,items.coverArt']
        : ['/userCollectionArtists/me?include=items,items.profileArt'];

      function tryCandidates(i) {
        if (i >= candidates.length) return Promise.resolve([]);
        return api('GET', candidates[i]).then(function (doc) {
          return readCandidate(kind, i, doc, tryCandidates);
        }).catch(function () { return tryCandidates(i + 1); });
      }

      return tryCandidates(0).then(function (items) {
        if (kind === 'tracks') return hydrateTracks(items);
        if (kind === 'albums') return hydrateAlbums(items);
        return items;
      });
    });
  }

  function fetchPlaylistPages(uid) {
    var plPath = '/playlists?countryCode=' + encodeURIComponent(country)
      + '&filter[owners.id]=' + encodeURIComponent(uid) + '&include=coverArt';
    var playlists = [], seen = new Set();
    function stepPl(path, index) {
      if (!path || index >= 10 || playlists.length >= 500 || seen.has(path)) return Promise.resolve(playlists);
      seen.add(path);
      return api('GET', path).then(function (doc) {
        var included = indexIncluded(doc);
        var before = playlists.length;
        (doc.data || []).forEach(function (x) { var item = parsePlaylist(x, included); if (item) playlists.push(item); });
        if (playlists.length <= before) return playlists;
        var nxt = doc && doc.links && doc.links.next;
        if (!nxt || nxt === 'null') return playlists;
        return stepPl((nxt.indexOf('http') === 0 || nxt.indexOf('/') === 0) ? nxt : ('/' + nxt), index + 1);
      }).catch(function () { return playlists; });
    }
    return stepPl(plPath, 0);
  }

  function readCandidate(kind, i, doc, tryCandidates) {
    var included = indexIncluded(doc);
    var refs = doc && doc.data && doc.data.relationships && doc.data.relationships.items && doc.data.relationships.items.data;
    var list = [];
    if (Array.isArray(refs)) {
      refs.forEach(function (ref) {
        var hit = ref && included[ref.type + ':' + ref.id];
        if (!hit) return;
        var item = kind === 'tracks' ? parseTrack(hit, included)
          : kind === 'albums' ? parseAlbum(hit, included) : parseArtist(hit, included);
        if (item) list.push(item);
      });
    }
    if (!list.length) return tryCandidates(i + 1);
    return kind === 'tracks' ? readMoreSongs(doc.data, list) : list;
  }

  function getLibrary() {
    return Promise.all([
      fetchCollection('tracks'),
      fetchCollection('albums'),
      fetchCollection('artists'),
      fetchCollection('playlists')
    ]).then(function (result) {
      return { tracks: result[0], albums: result[1], artists: result[2], playlists: result[3] };
    });
  }

  function hydratePlaylists(list) {
    var items = (list || []).slice();
    var need = [];
    items.forEach(function (playlist) {
      if (playlist && !playlist.art && playlist.rawId && need.indexOf(playlist.rawId) < 0 && need.length < 40) need.push(playlist.rawId);
    });
    if (!need.length) return Promise.resolve(items);
    var p = Promise.resolve();
    for (var off = 0; off < need.length; off += 20) {
      (function (chunk) {
        p = p.then(function () {
          return api('GET', '/playlists?countryCode=' + encodeURIComponent(country)
            + '&' + buildFilterIds(chunk) + '&include=coverArt')
            .then(function (doc) {
              var included = indexIncluded(doc);
              var map = Object.create(null);
              (doc.data || []).forEach(function (d) {
                var pp = parsePlaylist(d, included);
                if (pp) map[pp.rawId] = pp;
              });
              for (var i = 0; i < items.length; i++) {
                if (items[i] && map[items[i].rawId]) items[i] = map[items[i].rawId];
              }
            }).catch(function () {});
        });
      })(need.slice(off, off + 20));
    }
    return p.then(function () { return items; });
  }

  function fetchUserMixPlaylists(endpoint) {
    var paths = [endpoint + '?include=items,items.coverArt', endpoint + '?include=items'];
    function tryIdx(i) {
      if (i >= paths.length) return Promise.resolve([]);
      return api('GET', paths[i]).then(function (doc) {
        var included = indexIncluded(doc);
        var refs = doc && doc.data && doc.data.relationships && doc.data.relationships.items && doc.data.relationships.items.data;
        var out = [];
        if (Array.isArray(refs)) {
          refs.forEach(function (ref) {
            if (!ref || !ref.id) return;
            var hit = included[ref.type + ':' + ref.id];
            var pl = parsePlaylist(hit, included);
            if (pl) out.push(pl);
            else out.push({ id: 'tidal:' + ref.id, rawId: String(ref.id), source: 'tidal', name: 'TIDAL Mix', title: 'TIDAL Mix', desc: '', count: 0, art: '' });
          });
        }
        return out.length ? hydratePlaylists(out) : tryIdx(i + 1);
      }).catch(function () { return tryIdx(i + 1); });
    }
    return tryIdx(0);
  }

  function fetchPlaylistTracks(plId, limit) {
    if (!plId) return Promise.resolve([]);
    return api('GET', '/playlists/' + encodeURIComponent(plId) + '?countryCode=' + encodeURIComponent(country) + '&include=items')
      .then(function (doc) {
        var included = indexIncluded(doc);
        var list = related(doc.data, 'items', included).map(function (x) { return parseTrack(x, included); }).filter(Boolean).slice(0, limit || 24);
        if (list.length) return hydrateTracks(list);
        return api('GET', '/playlists/' + encodeURIComponent(plId) + '/relationships/items?countryCode=' + encodeURIComponent(country) + '&include=items')
          .then(function (doc2) {
            var inc2 = indexIncluded(doc2);
            var list2 = (doc2.data || []).map(function (ref) {
              var hit = ref && inc2[ref.type + ':' + ref.id];
              return parseTrack(hit, inc2);
            }).filter(Boolean).slice(0, limit || 24);
            return hydrateTracks(list2);
          }).catch(function () { return []; });
      }).catch(function () { return []; });
  }

  function fetchRecommendedNewTracks(favTracks) {
    return fetchUserMixPlaylists('/userNewReleaseMixes/me').then(function (mixes) {
      if (mixes.length) {
        var p = Promise.resolve([]);
        mixes.slice(0, 2).forEach(function (mx) {
          p = p.then(function (acc) {
            if (acc.length >= 24) return acc;
            return fetchPlaylistTracks(mx.rawId, 24 - acc.length).then(function (tracks) { return acc.concat(tracks); });
          });
        });
        return p;
      }
      return [];
    }).then(function (tracks) {
      if (tracks.length) return tracks;
      return fetchUserMixPlaylists('/userDiscoveryMixes/me').then(function (mixes) {
        return mixes.length ? fetchPlaylistTracks(mixes[0].rawId, 24) : [];
      });
    }).then(function (tracks) {
      if (tracks.length || !favTracks || !favTracks.length) return tracks;
      return similarTracks(favTracks);
    });
  }

  function similarTracks(favTracks) {
    var seen = Object.create(null);
    var out = [];
    var p = Promise.resolve();
    favTracks.slice(0, 2).forEach(function (ft) {
      if (!ft || !ft.rawId) return;
      p = p.then(function () {
        if (out.length >= 20) return;
        return api('GET', '/tracks/' + encodeURIComponent(ft.rawId) + '/relationships/similarTracks?countryCode=' + encodeURIComponent(country) + '&include=similarTracks')
          .then(function (doc) {
            var included = indexIncluded(doc);
            (doc.data || []).forEach(function (ref) {
              if (out.length >= 20 || !ref || !ref.id) return;
              var tr = parseTrack(included[ref.type + ':' + ref.id], included);
              if (tr && !seen[tr.rawId]) { seen[tr.rawId] = true; out.push(tr); }
            });
          }).catch(function () {});
      });
    });
    return p.then(function () { return hydrateTracks(out); });
  }

  function fetchAlbumsYoullLove(favAlbums, seedTracks) {
    var seen = Object.create(null);
    var seeds = [];
    (favAlbums || []).forEach(function (album) {
      if (!album || !album.rawId) return;
      seen[album.rawId] = true;
      if (seeds.length < 3) seeds.push(album.rawId);
    });
    if (seeds.length < 3) {
      (seedTracks || []).forEach(function (t) {
        if (!t || !t.albumRawId || seeds.length >= 3) return;
        if (seeds.indexOf(t.albumRawId) < 0) seeds.push(t.albumRawId);
      });
    }
    var out = [];
    var p = Promise.resolve();
    seeds.forEach(function (seedId) {
      p = p.then(function () {
        if (out.length >= 16) return;
        return api('GET', '/albums/' + encodeURIComponent(seedId) + '/relationships/similarAlbums?countryCode=' + encodeURIComponent(country) + '&include=similarAlbums')
          .then(function (doc) {
            var included = indexIncluded(doc);
            (doc.data || []).forEach(function (ref) {
              if (out.length >= 16 || !ref || !ref.id) return;
              var album = parseAlbum(included[ref.type + ':' + ref.id], included);
              if (album && !seen[album.rawId]) { seen[album.rawId] = true; out.push(album); }
            });
          }).catch(function () {});
      });
    });
    return p.then(function () { return hydrateAlbums(out); });
  }

  function fetchPlaylistsYoullLove(myPls, favArtists) {
    var seen = Object.create(null);
    (myPls || []).forEach(function (playlist) { if (playlist && playlist.rawId) seen[playlist.rawId] = true; });
    var out = [];
    return Promise.all([
      fetchUserMixPlaylists('/userDailyMixes/me'),
      fetchUserMixPlaylists('/userDiscoveryMixes/me')
    ]).then(function (result) {
      result[0].concat(result[1]).forEach(function (playlist) {
        if (playlist && playlist.rawId && !seen[playlist.rawId] && out.length < 16) { seen[playlist.rawId] = true; out.push(playlist); }
      });
      var p = Promise.resolve();
      (favArtists || []).slice(0, 2).forEach(function (artist) {
        var nm = artist && artist.name ? String(artist.name).trim() : '';
        if (!nm) return;
        p = p.then(function () {
          if (out.length >= 16) return;
          return searchApi(nm, 'playlists')
            .then(function (doc) {
              var included = indexIncluded(doc);
              var data = unwrapSearchDoc(doc);
              related(data, 'playlists', included).forEach(function (x) {
                if (out.length >= 16) return;
                var playlist = parsePlaylist(x, included);
                if (playlist && !seen[playlist.rawId]) { seen[playlist.rawId] = true; out.push(playlist); }
              });
            }).catch(function () {});
        });
      });
      return p.then(function () { return hydratePlaylists(out); });
    });
  }

  // B1E8: the last home screen, there at once while the new one is read (as for Spotify and YouTube Music)
  var HOME_KEPT = 'prism_tidal_home', HOME_KEPT_ITEMS = 60;
  function getCachedHome() {
    try { return JSON.parse(localStorage.getItem(HOME_KEPT) || 'null'); } catch (_) { return null; }
  }
  function keepHome(home) {
    var kept = {};
    Object.keys(home).forEach(function (k) { kept[k] = (home[k] || []).slice(0, HOME_KEPT_ITEMS); });
    try { localStorage.setItem(HOME_KEPT, JSON.stringify(kept)); } catch (_) {}
    return home;
  }
  function forgetHome() { try { localStorage.removeItem(HOME_KEPT); } catch (_) {} }

  function getHome() {
    return getLibrary().then(function (library) {
      if (!library.tracks.length && !library.albums.length && !library.playlists.length && !library.artists.length) {
        return search('top hits');
      }
      return fetchRecommendedNewTracks(library.tracks).then(function (recTracks) {
        var seedTracks = recTracks.length ? recTracks : library.tracks;
        return Promise.all([
          fetchAlbumsYoullLove(library.albums, seedTracks),
          fetchPlaylistsYoullLove(library.playlists, library.artists)
        ]).then(function (extra) {
          return keepHome({
            recommendedTracks: recTracks.length ? recTracks : library.tracks,
            recommendedAlbums: extra[0] || [],
            recommendedPlaylists: extra[1] || [],
            tracks: library.tracks,
            albums: library.albums,
            artists: library.artists,
            playlists: library.playlists
          });
        });
      });
    });
  }

  // ---- Detail & Mutations ----
  /** B1E8: the first songs are shown while the other pages are read; onPage may be missing. */
  function readWholeList(data, songs, owner, onPage) {
    if (!nextPage(data && data.relationships && data.relationships.items)) onPage = null;
    var first = onPage && songs.length ? hydrateTracks(songs).then(function (list) { owner.tracks = list.slice(); onPage(owner); }) : Promise.resolve();
    return first.then(function () { return readMoreSongs(data, songs); });
  }

  function getAlbum(id, onPage) {
    var raw = String(id || '').replace(/^tidal:(?:album:)?/, '');
    return api('GET', '/albums/' + encodeURIComponent(raw) + '?countryCode=' + encodeURIComponent(country)
      + '&include=artists,coverArt,items').then(function (doc) {
      var included = indexIncluded(doc);
      var album = parseAlbum(doc.data, included) || { id: 'tidal:' + raw, rawId: raw, source: 'tidal', title: 'Album', artist: '', art: '' };
      var tracks = related(doc.data, 'items', included).map(function (x) {
        var t = parseTrack(x, included);
        if (t && !t.art) t.art = album.art;
        return t;
      }).filter(Boolean);
      return readWholeList(doc.data, tracks, album, onPage).then(function () {
        tracks.forEach(function (t) { if (!t.art) t.art = album.art; });
        return hydrateTracks(tracks);
      }).then(function (ht) {
        album.tracks = ht;
        return album;
      });
    });
  }

  function getArtist(id) {
    var raw = String(id || '').replace(/^tidal:(?:artist:)?/, '');
    var countryCode = encodeURIComponent(country);
    var encId = encodeURIComponent(raw);
    var infoP = api('GET', '/artists/' + encId + '?countryCode=' + countryCode + '&include=profileArt')
      .then(function (doc) {
        var included = indexIncluded(doc);
        return parseArtist(doc.data, included);
      }).catch(function () { return null; });
    var tracksP = api('GET', '/artists/' + encId + '/relationships/tracks?collapseBy=FINGERPRINT&countryCode=' + countryCode + '&include=tracks')
      .then(function (doc) {
        var included = indexIncluded(doc);
        var list = (doc.data || []).map(function (ref) {
          return ref ? parseTrack(included[ref.type + ':' + ref.id], included) : null;
        }).filter(Boolean).slice(0, 20);
        return hydrateTracks(list);
      }).catch(function () { return []; });
    var albumsP = api('GET', '/artists/' + encId + '/relationships/albums?countryCode=' + countryCode + '&include=albums')
      .then(function (doc) {
        var included = indexIncluded(doc);
        var list = (doc.data || []).map(function (ref) {
          return ref ? parseAlbum(included[ref.type + ':' + ref.id], included) : null;
        }).filter(Boolean).slice(0, 24);
        return hydrateAlbums(list);
      }).catch(function () { return []; });
    return Promise.all([infoP, tracksP, albumsP]).then(function (result) {
      var artist = result[0] || { id: 'tidal:' + raw, rawId: raw, source: 'tidal', name: 'Artist', art: '' };
      artist.tracks = result[1] || [];
      artist.topTracks = artist.tracks;
      artist.albums = result[2] || [];
      return artist;
    });
  }

  function getPlaylist(id, onPage) {
    var raw = String(id || '').replace(/^tidal:(?:playlist:)?/, '');
    return api('GET', '/playlists/' + encodeURIComponent(raw) + '?countryCode=' + encodeURIComponent(country)
      + '&include=coverArt,items').then(function (doc) {
      var included = indexIncluded(doc);
      var playlist = parsePlaylist(doc.data, included) || { id: 'tidal:' + raw, rawId: raw, source: 'tidal', name: 'Playlist', art: '' };
      var tracks = related(doc.data, 'items', included).map(function (x) { return parseTrack(x, included); }).filter(Boolean);
      return readWholeList(doc.data, tracks, playlist, onPage).then(hydrateTracks).then(function (ht) {
        playlist.tracks = ht;
        return playlist;
      });
    });
  }

  function toggleLike(rawId, save) {
    if (!connected || !rawId) return Promise.resolve(false);
    return api(save ? 'POST' : 'DELETE',
      '/userCollectionTracks/me/relationships/items?countryCode=' + encodeURIComponent(country),
      { data: [{ type: 'tracks', id: String(rawId).replace(/^tidal:(?:track:)?/, '') }] })
      .then(function () { return true; }).catch(function () { return false; });
  }

  // ---- Playback via Hidden WebView2 (tidal.com Web Player or @tidal-music/player SDK) ----
  function playTrack(track, seekMs) {
    if (!track) return;
    var raw = String(track.rawId || track.id || '').replace(/^tidal:(?:track:)?/, '');
    if (!raw) return;
    var alRaw = String(track.albumRawId || track.albumId || '').replace(/^tidal:(?:album:)?/, '');
    playGen++;
    var webMode = isWebSignedIn();
    var payload = { trackId: raw, albumId: alRaw, seekMs: Math.max(0, Number(seekMs || 0)), gen: playGen, webMode: webMode };
    window.Bridge.invoke('tidal.sdkStart', { webMode: webMode, quality: audioQuality() }).catch(function () {});
    if (sdkReady) {
      window.Bridge.invoke('tidal.sdkLoad', payload).catch(function () {});
    } else {
      pendingLoad = payload;
    }
  }

  function pause() { window.Bridge.invoke('tidal.sdkCmd', { cmd: 'pause', arg: 0 }).catch(function () {}); }
  function resume() { window.Bridge.invoke('tidal.sdkCmd', { cmd: 'play', arg: 0 }).catch(function () {}); }
  function stop() { playGen++; pendingLoad = null; pause(); }
  function seek(ms) { window.Bridge.invoke('tidal.sdkCmd', { cmd: 'seek', arg: Math.max(0, Number(ms || 0)) }).catch(function () {}); }
  function setVolume(v) { window.Bridge.invoke('tidal.sdkCmd', { cmd: 'vol', arg: Math.max(0, Math.min(1, Number(v || 0))) }).catch(function () {}); }

  window.Tidal = {
    init: init,
    createPlaylist: createPlaylist,
    login: login,
    logout: logout,
    isConnected: function () { return connected; },
    isWebSignedIn: isWebSignedIn,
    openWebSignIn: openWebSignIn,
    openWebSettings: openWebSettings,
    openDeveloperDashboard: openDeveloperDashboard,
    signOutWeb: signOutWeb,
    audioQuality: audioQuality,
    setAudioQuality: setAudioQuality,
    detectedWebQuality: detectedWebQuality,
    audioQualityLabel: audioQualityLabel,
    audioQualityShortLabel: audioQualityShortLabel,
    isMaxQuality: isMaxQuality,
    brandColor: brandColor,
    AUDIO_QUALITIES: AUDIO_QUALITIES,
    redirectUri: redirectUri,
    get profile() { return profile; },
    get country() { return country; },
    getHome: getHome, getCachedHome: getCachedHome,
    getLibrary: getLibrary,
    fetchCollection: fetchCollection,
    search: search,
    getAlbum: getAlbum,
    getArtist: getArtist,
    getPlaylist: getPlaylist,
    toggleLike: toggleLike,
    playTrack: playTrack,
    pause: pause,
    resume: resume,
    stop: stop,
    seek: seek,
    setVolume: setVolume
  };
})();
