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
      var wq = detectedWebQuality();
      if (wq) return wq === 'HI_RES_LOSSLESS' || wq === 'HI_RES';
    }
    return audioQuality() === 'HI_RES_LOSSLESS';
  }

  function brandColor() {
    return isMaxQuality() ? COLOR_MAX_GOLD : COLOR_CYAN;
  }

  function audioQualityLabel(q) {
    if (q === 'HI_RES_LOSSLESS' || q === 'HI_RES') return 'Max (Hi-Res FLAC · 최대 24-bit/192 kHz)';
    if (q === 'HIGH') return 'Normal (AAC 320 kbps)';
    if (q === 'LOW') return 'Low (AAC 96 kbps · 데이터 절약)';
    return 'High (FLAC · 16-bit/44.1 kHz 무손실)';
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

  function sha256B64Url(str) {
    var data = new TextEncoder().encode(str);
    return crypto.subtle.digest('SHA-256', data).then(function (buf) {
      var arr = new Uint8Array(buf);
      var bin = '';
      for (var i = 0; i < arr.length; i++) bin += String.fromCharCode(arr[i]);
      return btoa(bin).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/, '');
    });
  }

  function init(callbacks) {
    onStateCb = callbacks && callbacks.onState;
    onEndedCb = callbacks && callbacks.onEnded;

    window.Bridge.on('tidal.sdk', function (msg) {
      if (!msg) return;
      if (msg.type === 'needCreds') {
        ensureToken().then(function (tok) {
          var ensureUid = (profile && profile.id) ? Promise.resolve(profile) : loadProfile();
          return ensureUid.then(function (p) {
            return window.Bridge.invoke('tidal.sdkCreds', {
              clientId: clientId(),
              token: tok || '',
              userId: (p && p.id) || '',
              expires: expiresAt || (Date.now() + 3600000),
              scopes: SCOPES,
              quality: audioQuality()
            });
          });
        }).catch(function () {
          window.Bridge.invoke('tidal.sdkCreds', { clientId: clientId(), token: '', userId: '', expires: 0, scopes: SCOPES, quality: audioQuality() }).catch(function () {});
        });
      } else if (msg.type === 'ready') {
        sdkReady = true;
        if (pendingLoad) {
          var p = pendingLoad;
          pendingLoad = null;
          window.Bridge.invoke('tidal.sdkLoad', p).catch(function () {});
        }
      } else if (msg.type === 'state') {
        if (msg.gen !== playGen) return;
        if (onStateCb) {
          onStateCb({
            playing: !!msg.playing,
            posMs: Number(msg.posMs || 0),
            durMs: Number(msg.durMs || 0)
          });
        }
      } else if (msg.type === 'quality') {
        var q = String(msg.quality || '');
        if (q && (q === 'HI_RES_LOSSLESS' || q === 'HI_RES' || !detectedWebQuality())) {
          setDetectedWebQuality(q);
        }
      } else if (msg.type === 'preview') {
        if (!previewHintShown && !isWebSignedIn()) {
          previewHintShown = true;
          window.Bridge.toast('Third-party API 키는 30초 미리듣기만 지원됩니다. 설정 → TIDAL 계정에서 웹 플레이어에 로그인해 주세요.');
        }
      } else if (msg.type === 'ended') {
        if (msg.gen === playGen && onEndedCb) onEndedCb();
      } else if (msg.type === 'error') {
        window.Bridge.toast('TIDAL 재생 오류: ' + (msg.message || '권한 또는 구독을 확인해 주세요'));
      }
    });

    window.Bridge.on('auth.callback', function (cb) {
      if (!cb || !pendingAuth) return;
      if (!cb.error && cb.state !== pendingAuth.state) return;
      completeAuthCallback(cb);
    });

    window.Bridge.on('tidal.webDialogDone', function (msg) {
      if (!msg) return;
      if (msg.mode === 'webLogin') {
        setWebSignedIn(true);
        window.Bridge.toast('TIDAL 웹 플레이어에 연결됐어요');
      } else if (msg.mode === 'webSettings') {
        if (msg.quality) setDetectedWebQuality(msg.quality);
        if (isMaxQuality() || msg.quality === 'HI_RES_LOSSLESS' || msg.quality === 'HI_RES') {
          resetCustomThemeForMax();
        }
        setWebSignedIn(true);
      }
    });

    return Promise.all([
      window.Bridge.invoke('vault.get', { key: 'tidal_token' }).catch(function () { return ''; }),
      window.Bridge.invoke('vault.get', { key: 'tidal_refresh' }).catch(function () { return ''; }),
      window.Bridge.invoke('vault.get', { key: 'tidal_exp' }).catch(function () { return '0'; })
    ]).then(function (vals) {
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
    });
  }

  // ---- OAuth 2.1 PKCE & In-App Dialogs ----
  function openWebSignIn() {
    return window.Bridge.invoke('tidal.openDialog', {
      mode: 'webLogin',
      url: 'https://tidal.com/',
      title: 'TIDAL 일반 로그인 (웹 플레이어)'
    });
  }

  function openWebSettings() {
    return window.Bridge.invoke('tidal.openDialog', {
      mode: 'webSettings',
      url: 'https://tidal.com/settings',
      title: 'TIDAL 스트리밍 음질 설정'
    });
  }

  function openDeveloperDashboard() {
    return window.Bridge.invoke('tidal.openDialog', {
      mode: 'dashboard',
      url: 'https://developer.tidal.com/dashboard',
      title: 'TIDAL 개발자 대시보드'
    });
  }

  function signOutWeb() {
    setWebSignedIn(false);
    return window.Bridge.invoke('tidal.webSignOut').catch(function () {});
  }

  function saveTokens(tok) {
    if (!tok) return Promise.resolve();
    if (tok.access_token) accessToken = tok.access_token;
    if (tok.refresh_token) refreshToken = tok.refresh_token;
    var expSec = Number(tok.expires_in || 3600);
    expiresAt = Date.now() + Math.max(60, expSec - 60) * 1000;
    connected = !!(refreshToken || accessToken);
    if (tok.user) {
      profile = {
        id: String(tok.user.userId || tok.user.id || ''),
        name: String(tok.user.username || tok.user.email || 'TIDAL'),
        country: String(tok.user.countryCode || country || 'US').toUpperCase()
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
    var cid = clientId();
    if (!cid) {
      window.Bridge.toast('설정에서 TIDAL Client ID를 먼저 입력해 주세요');
      return Promise.reject(new Error('Client ID 없음'));
    }
    var verifier = randomStr(64);
    var state = randomStr(24);
    return Promise.all([
      window.Bridge.invoke('auth.reset', { state: state }),
      sha256B64Url(verifier)
    ]).then(function (res) {
      var challenge = res[1];
      var url = AUTH_URL + '?response_type=code'
        + '&client_id=' + encodeURIComponent(cid)
        + '&redirect_uri=' + encodeURIComponent(redirectUri())
        + '&scope=' + encodeURIComponent(SCOPES)
        + '&state=' + encodeURIComponent(state)
        + '&code_challenge_method=S256'
        + '&code_challenge=' + encodeURIComponent(challenge);
      window.Bridge.invoke('tidal.openDialog', {
        mode: 'oauth',
        url: url,
        title: 'TIDAL API 연결'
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
      window.Bridge.toast('TIDAL 연결 실패: ' + err.message);
      pa.reject(err);
      return;
    }
    if (!cb.code || cb.state !== pa.state) {
      var err2 = new Error('state 불일치');
      window.Bridge.toast('TIDAL 연결 실패: ' + err2.message);
      pa.reject(err2);
      return;
    }
    var form = 'grant_type=authorization_code'
      + '&client_id=' + encodeURIComponent(clientId())
      + '&code=' + encodeURIComponent(cb.code)
      + '&redirect_uri=' + encodeURIComponent(redirectUri())
      + '&code_verifier=' + encodeURIComponent(pa.verifier);
    window.Bridge.invoke('tidal.tokenReq', { form: form }).then(function (r) {
      if (!r || r.status >= 400) {
        var detail = '';
        try { var j = JSON.parse((r && r.body) || '{}'); detail = j.error_description || j.error || ''; } catch (_) {}
        throw new Error('토큰 교환 실패 (' + (r && r.status) + (detail ? ': ' + detail : '') + ')');
      }
      var tok = JSON.parse(r.body || '{}');
      return saveTokens(tok).then(loadProfile).then(function () {
        window.Bridge.toast('TIDAL에 연결됐어요');
        window.Bridge.emit('tidal.authChanged');
        if (window.Player && window.Player.syncOverrideConfig) window.Player.syncOverrideConfig();
        pa.resolve(true);
      });
    }).catch(function (e) {
      window.Bridge.toast('TIDAL 연결 실패: ' + ((e && e.message) || '알 수 없는 오류'));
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
          if (pa) pa.reject(new Error('시간 초과'));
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
  function ensureToken() {
    if (accessToken && Date.now() < expiresAt) return Promise.resolve(accessToken);
    if (!refreshToken) {
      return accessToken ? Promise.resolve(accessToken) : Promise.reject(new Error('TIDAL 로그인 필요'));
    }
    var form = 'grant_type=refresh_token&refresh_token=' + encodeURIComponent(refreshToken)
      + '&client_id=' + encodeURIComponent(clientId());
    return window.Bridge.invoke('tidal.tokenReq', { form: form }).then(function (r) {
      if (!r || r.status >= 400) throw new Error('TIDAL 토큰 갱신 실패');
      var tok = JSON.parse(r.body || '{}');
      return saveTokens(tok).then(function () { return accessToken; });
    });
  }

  function api(method, path, bodyObj) {
    return ensureToken().then(function (tok) {
      var args = { method: method || 'GET', path: path, token: tok };
      if (bodyObj !== undefined && bodyObj !== null) {
        args.body = typeof bodyObj === 'string' ? bodyObj : JSON.stringify(bodyObj);
      }
      return window.Bridge.invoke('tidal.api', args).then(function (r) {
        if (!r || r.status >= 400) throw new Error('TIDAL API ' + (r && r.status));
        if (!r.body || !r.body.trim()) return {};
        return JSON.parse(r.body);
      });
    });
  }

  function loadProfile() {
    if (!connected) return Promise.resolve(null);
    return api('GET', '/users/me').then(function (doc) {
      var d = doc && doc.data;
      if (d) {
        var attr = d.attributes || {};
        var cc = String(attr.country || attr.countryCode || country || 'US').toUpperCase();
        if (cc.length === 2) country = cc;
        profile = {
          id: String(d.id || (profile && profile.id) || ''),
          name: String(attr.username || attr.email || (profile && profile.name) || 'TIDAL'),
          country: country
        };
      }
      return profile;
    }).catch(function () { return profile; });
  }

  // ---- JSON:API v2 Parsers ----
  function parseIsoDurationMs(iso) {
    if (!iso) return 0;
    var m = /^PT(?:(\d+)H)?(?:(\d+)M)?(?:(\d+(?:\.\d+)?)S)?$/i.exec(String(iso).trim());
    if (!m) {
      var sec = Number(iso);
      return isFinite(sec) ? Math.round(sec * 1000) : 0;
    }
    var h = Number(m[1] || 0), min = Number(m[2] || 0), s = Number(m[3] || 0);
    return Math.round(((h * 3600) + (min * 60) + s) * 1000);
  }

  function indexIncluded(doc) {
    var map = Object.create(null);
    var inc = doc && doc.included;
    if (Array.isArray(inc)) {
      for (var i = 0; i < inc.length; i++) {
        var o = inc[i];
        if (o && o.type && o.id) map[o.type + ':' + o.id] = o;
      }
    }
    return map;
  }

  function pickLink(arr, targetPx) {
    if (!Array.isArray(arr) || !arr.length) return '';
    var best = '', bestDiff = 1e9;
    for (var i = 0; i < arr.length; i++) {
      var it = arr[i];
      if (!it || !it.href || String(it.href).indexOf('https://') !== 0) continue;
      var w = (it.meta && it.meta.width) || 640;
      var diff = Math.abs(w - targetPx);
      if (!best || diff < bestDiff) { best = it.href; bestDiff = diff; }
    }
    return best;
  }

  function resolveArtwork(res, inc, targetPx) {
    if (!res) return '';
    var attr = res.attributes || {};
    var u = pickLink(attr.imageLinks, targetPx) || pickLink(attr.files, targetPx);
    if (u) return u;
    var rels = res.relationships;
    if (rels && inc) {
      var keys = ['coverArt', 'profileArt', 'artworks'];
      for (var k = 0; k < keys.length; k++) {
        var r = rels[keys[k]];
        if (!r || !r.data) continue;
        var list = Array.isArray(r.data) ? r.data : [r.data];
        for (var i = 0; i < list.length; i++) {
          var ref = list[i];
          var hit = ref && inc[ref.type + ':' + ref.id];
          var found = resolveArtwork(hit, null, targetPx);
          if (found) return found;
        }
      }
    }
    return '';
  }

  function related(res, relName, inc) {
    var out = [];
    var r = res && res.relationships && res.relationships[relName];
    if (!r || !r.data || !inc) return out;
    var list = Array.isArray(r.data) ? r.data : [r.data];
    for (var i = 0; i < list.length; i++) {
      var ref = list[i];
      var hit = ref && inc[ref.type + ':' + ref.id];
      if (hit) out.push(hit);
    }
    return out;
  }

  function qualityFromTags(tags) {
    if (!Array.isArray(tags)) return { lossless: false, bits: 16, sampleRate: 44100, codec: 'TIDAL' };
    var up = tags.map(function (t) { return String(t || '').toUpperCase(); });
    if (up.some(function (t) { return t.indexOf('HIRES') >= 0 || t.indexOf('HI_RES') >= 0; })) {
      return { lossless: true, bits: 24, sampleRate: 192000, codec: 'TIDAL MAX' };
    }
    if (up.some(function (t) { return t.indexOf('LOSSLESS') >= 0; })) {
      return { lossless: true, bits: 16, sampleRate: 44100, codec: 'FLAC' };
    }
    return { lossless: false, bits: 16, sampleRate: 44100, codec: 'AAC' };
  }

  function parseTrack(tr, inc) {
    if (!tr || !tr.id || !tr.attributes) return null;
    var attr = tr.attributes;
    var title = String(attr.title || '').trim();
    if (!title) return null;
    var version = String(attr.version || '').trim();
    if (version && title.toLowerCase().indexOf(version.toLowerCase()) < 0) {
      title = title + ' (' + version + ')';
    }
    var ars = related(tr, 'artists', inc);
    var arName = ars.map(function (a) { return (a.attributes && a.attributes.name) || ''; }).filter(Boolean).join(', ') || 'TIDAL';
    var arId = (ars[0] && ars[0].id) || '';
    var als = related(tr, 'albums', inc);
    var al = als[0] || null;
    var alId = (al && al.id) ? String(al.id) : '';
    if (!alId) {
      var alRel = tr.relationships && tr.relationships.albums && tr.relationships.albums.data;
      if (Array.isArray(alRel) && alRel[0] && alRel[0].id) alId = String(alRel[0].id);
      else if (alRel && alRel.id) alId = String(alRel.id);
    }
    var art = (al ? resolveArtwork(al, inc, 640) : '') || resolveArtwork(tr, inc, 640);
    var q = qualityFromTags(attr.mediaTags);
    return {
      id: 'tidal:' + tr.id,
      rawId: String(tr.id),
      uri: 'tidal:track:' + tr.id,
      source: 'tidal',
      title: title,
      artist: arName,
      artistId: arId ? ('tidal:' + arId) : '',
      album: (al && al.attributes && al.attributes.title) || '',
      albumId: alId ? ('tidal:' + alId) : '',
      albumRawId: alId,
      art: art,
      duration: parseIsoDurationMs(attr.duration),
      lossless: q.lossless,
      bits: q.bits,
      sampleRate: q.sampleRate,
      codec: q.codec
    };
  }

  function parseAlbum(al, inc) {
    if (!al || !al.id || !al.attributes) return null;
    var ars = related(al, 'artists', inc);
    var arName = ars.map(function (a) { return (a.attributes && a.attributes.name) || ''; }).filter(Boolean).join(', ');
    return {
      id: 'tidal:' + al.id,
      rawId: String(al.id),
      source: 'tidal',
      title: String(al.attributes.title || 'Album'),
      artist: arName || String(al.attributes.releaseDate || ''),
      art: resolveArtwork(al, inc, 640),
      year: String(al.attributes.releaseDate || '').slice(0, 4)
    };
  }

  function parseArtist(ar, inc) {
    if (!ar || !ar.id || !ar.attributes) return null;
    return {
      id: 'tidal:' + ar.id,
      rawId: String(ar.id),
      source: 'tidal',
      name: String(ar.attributes.name || 'Artist'),
      art: resolveArtwork(ar, inc, 480)
    };
  }

  function parsePlaylist(pl, inc) {
    if (!pl || !pl.id || !pl.attributes) return null;
    return {
      id: 'tidal:' + pl.id,
      rawId: String(pl.id),
      source: 'tidal',
      name: String(pl.attributes.name || 'Playlist'),
      title: String(pl.attributes.name || 'Playlist'),
      desc: String(pl.attributes.description || ''),
      count: Number(pl.attributes.numberOfItems || 0),
      art: resolveArtwork(pl, inc, 640)
    };
  }

  // ---- Artwork Hydration ----
  function buildFilterIds(ids) {
    return ids.map(function (id) { return 'filter[id]=' + encodeURIComponent(id); }).join('&');
  }

  function hydrateTracks(list) {
    var items = (list || []).slice();
    if (!items.length) return Promise.resolve(items);

    // Pass 1: resolve missing artist / albumId via repeated filter[id]
    var needTracks = [];
    items.forEach(function (t) {
      if (!t) return;
      var hasAlbum = !!t.albumRawId;
      var hasArtist = t.artist && t.artist !== 'TIDAL';
      if (hasAlbum && hasArtist) return;
      if (t.rawId && needTracks.indexOf(t.rawId) < 0 && needTracks.length < 60) needTracks.push(t.rawId);
    });

    var p1 = Promise.resolve();
    for (var off = 0; off < needTracks.length; off += 20) {
      (function (chunk) {
        p1 = p1.then(function () {
          return api('GET', '/tracks?countryCode=' + encodeURIComponent(country)
            + '&' + buildFilterIds(chunk) + '&include=artists,albums')
            .then(function (doc) {
              var inc = indexIncluded(doc);
              var map = Object.create(null);
              (doc.data || []).forEach(function (d) {
                var pt = parseTrack(d, inc);
                if (pt) map[pt.rawId] = pt;
              });
              for (var i = 0; i < items.length; i++) {
                if (items[i] && map[items[i].rawId]) items[i] = map[items[i].rawId];
              }
            }).catch(function () {});
        });
      })(needTracks.slice(off, off + 20));
    }

    // Pass 2: batch-fetch /albums?filter[id]=...&include=coverArt for all tracks missing art
    return p1.then(function () {
      var needAlbums = [];
      items.forEach(function (t) {
        if (!t || t.art || !t.albumRawId) return;
        if (needAlbums.indexOf(t.albumRawId) < 0 && needAlbums.length < 60) needAlbums.push(t.albumRawId);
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
                var inc = indexIncluded(doc);
                (doc.data || []).forEach(function (al) {
                  if (!al || !al.id) return;
                  var big = resolveArtwork(al, inc, 640);
                  if (big) artMap[String(al.id)] = big;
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
    });
  }

  function hydrateAlbums(list) {
    var items = (list || []).slice();
    var need = [];
    items.forEach(function (al) {
      if (al && !al.art && al.rawId && need.indexOf(al.rawId) < 0 && need.length < 40) need.push(al.rawId);
    });
    if (!need.length) return Promise.resolve(items);
    var p = Promise.resolve();
    for (var off = 0; off < need.length; off += 20) {
      (function (chunk) {
        p = p.then(function () {
          return api('GET', '/albums?countryCode=' + encodeURIComponent(country)
            + '&' + buildFilterIds(chunk) + '&include=artists,coverArt')
            .then(function (doc) {
              var inc = indexIncluded(doc);
              var map = Object.create(null);
              (doc.data || []).forEach(function (d) {
                var pa = parseAlbum(d, inc);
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
    items.forEach(function (ar) {
      if (ar && !ar.art && ar.rawId && need.indexOf(ar.rawId) < 0 && need.length < 40) need.push(ar.rawId);
    });
    if (!need.length) return Promise.resolve(items);
    var p = Promise.resolve();
    for (var off = 0; off < need.length; off += 20) {
      (function (chunk) {
        p = p.then(function () {
          return api('GET', '/artists?countryCode=' + encodeURIComponent(country)
            + '&' + buildFilterIds(chunk) + '&include=profileArt')
            .then(function (doc) {
              var inc = indexIncluded(doc);
              var map = Object.create(null);
              (doc.data || []).forEach(function (d) {
                var pa = parseArtist(d, inc);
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

  function searchApi(q, include) {
    return api('GET', '/searchResults?filter[query]=' + encodeURIComponent(q)
      + '&countryCode=' + encodeURIComponent(country)
      + '&include=' + include);
  }

  function search(q) {
    var trimmed = String(q || '').trim();
    if (!connected || !trimmed) return Promise.resolve({ tracks: [], albums: [], artists: [], playlists: [] });
    return searchApi(trimmed, 'topHits,tracks,albums,artists,playlists')
      .catch(function () { return searchApi(trimmed, 'tracks,albums,artists,playlists'); })
      .then(function (doc) {
        var inc = indexIncluded(doc);
        var data = unwrapSearchDoc(doc);
        var tracks = related(data, 'tracks', inc).map(function (x) { return parseTrack(x, inc); }).filter(Boolean);
        var albums = related(data, 'albums', inc).map(function (x) { return parseAlbum(x, inc); }).filter(Boolean);
        var artists = related(data, 'artists', inc).map(function (x) { return parseArtist(x, inc); }).filter(Boolean);
        var playlists = related(data, 'playlists', inc).map(function (x) { return parsePlaylist(x, inc); }).filter(Boolean);
        if (!tracks.length && !albums.length && !artists.length && !playlists.length && Array.isArray(doc && doc.included)) {
          doc.included.forEach(function (obj) {
            if (!obj || !obj.type) return;
            if (obj.type === 'tracks') { var pt = parseTrack(obj, inc); if (pt) tracks.push(pt); }
            else if (obj.type === 'albums') { var pa = parseAlbum(obj, inc); if (pa) albums.push(pa); }
            else if (obj.type === 'artists') { var par = parseArtist(obj, inc); if (par) artists.push(par); }
            else if (obj.type === 'playlists') { var ppl = parsePlaylist(obj, inc); if (ppl) playlists.push(ppl); }
          });
        }
        return Promise.all([
          hydrateTracks(tracks),
          hydrateAlbums(albums),
          hydrateArtists(artists),
          hydratePlaylists(playlists)
        ]).then(function (res) {
          return { tracks: res[0], albums: res[1], artists: res[2], playlists: res[3] };
        });
      }).catch(function () { return { tracks: [], albums: [], artists: [], playlists: [] }; });
  }

  function fetchCollection(kind) {
    if (!connected) return Promise.resolve([]);
    var ensure = (profile && profile.id) ? Promise.resolve(profile) : loadProfile();
    return ensure.then(function (p) {
      var uid = p && p.id;
      if (!uid) return [];
      if (kind === 'playlists') {
        var plPath = '/playlists?countryCode=' + encodeURIComponent(country)
          + '&filter[owners.id]=' + encodeURIComponent(uid) + '&include=coverArt';
        var pls = [], seen = new Set();
        function stepPl(path, idx) {
          if (!path || idx >= 10 || pls.length >= 500 || seen.has(path)) return Promise.resolve(pls);
          seen.add(path);
          return api('GET', path).then(function (doc) {
            var inc = indexIncluded(doc);
            var before = pls.length;
            (doc.data || []).forEach(function (x) { var item = parsePlaylist(x, inc); if (item) pls.push(item); });
            if (pls.length <= before) return pls;
            var nxt = doc && doc.links && doc.links.next;
            if (!nxt || nxt === 'null') return pls;
            return stepPl((nxt.indexOf('http') === 0 || nxt.indexOf('/') === 0) ? nxt : ('/' + nxt), idx + 1);
          }).catch(function () { return pls; });
        }
        return stepPl(plPath, 0);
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
          var inc = indexIncluded(doc);
          var refs = doc && doc.data && doc.data.relationships && doc.data.relationships.items && doc.data.relationships.items.data;
          var list = [];
          if (Array.isArray(refs)) {
            refs.forEach(function (ref) {
              var hit = ref && inc[ref.type + ':' + ref.id];
              if (!hit) return;
              var item = kind === 'tracks' ? parseTrack(hit, inc)
                : kind === 'albums' ? parseAlbum(hit, inc) : parseArtist(hit, inc);
              if (item) list.push(item);
            });
          }
          return list.length ? list : tryCandidates(i + 1);
        }).catch(function () { return tryCandidates(i + 1); });
      }

      return tryCandidates(0).then(function (items) {
        if (kind === 'tracks') return hydrateTracks(items);
        if (kind === 'albums') return hydrateAlbums(items);
        return items;
      });
    });
  }

  function getLibrary() {
    return Promise.all([
      fetchCollection('tracks'),
      fetchCollection('albums'),
      fetchCollection('artists'),
      fetchCollection('playlists')
    ]).then(function (res) {
      return { tracks: res[0], albums: res[1], artists: res[2], playlists: res[3] };
    });
  }

  function hydratePlaylists(list) {
    var items = (list || []).slice();
    var need = [];
    items.forEach(function (pl) {
      if (pl && !pl.art && pl.rawId && need.indexOf(pl.rawId) < 0 && need.length < 40) need.push(pl.rawId);
    });
    if (!need.length) return Promise.resolve(items);
    var p = Promise.resolve();
    for (var off = 0; off < need.length; off += 20) {
      (function (chunk) {
        p = p.then(function () {
          return api('GET', '/playlists?countryCode=' + encodeURIComponent(country)
            + '&' + buildFilterIds(chunk) + '&include=coverArt')
            .then(function (doc) {
              var inc = indexIncluded(doc);
              var map = Object.create(null);
              (doc.data || []).forEach(function (d) {
                var pp = parsePlaylist(d, inc);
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
        var inc = indexIncluded(doc);
        var refs = doc && doc.data && doc.data.relationships && doc.data.relationships.items && doc.data.relationships.items.data;
        var out = [];
        if (Array.isArray(refs)) {
          refs.forEach(function (ref) {
            if (!ref || !ref.id) return;
            var hit = inc[ref.type + ':' + ref.id];
            var pl = parsePlaylist(hit, inc);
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
        var inc = indexIncluded(doc);
        var list = related(doc.data, 'items', inc).map(function (x) { return parseTrack(x, inc); }).filter(Boolean).slice(0, limit || 24);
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
            return fetchPlaylistTracks(mx.rawId, 24 - acc.length).then(function (trs) { return acc.concat(trs); });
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
      var seen = Object.create(null);
      var out = [];
      var p = Promise.resolve();
      favTracks.slice(0, 2).forEach(function (ft) {
        if (!ft || !ft.rawId) return;
        p = p.then(function () {
          if (out.length >= 20) return;
          return api('GET', '/tracks/' + encodeURIComponent(ft.rawId) + '/relationships/similarTracks?countryCode=' + encodeURIComponent(country) + '&include=similarTracks')
            .then(function (doc) {
              var inc = indexIncluded(doc);
              (doc.data || []).forEach(function (ref) {
                if (out.length >= 20 || !ref || !ref.id) return;
                var tr = parseTrack(inc[ref.type + ':' + ref.id], inc);
                if (tr && !seen[tr.rawId]) { seen[tr.rawId] = true; out.push(tr); }
              });
            }).catch(function () {});
        });
      });
      return p.then(function () { return hydrateTracks(out); });
    });
  }

  function fetchAlbumsYoullLove(favAlbums, seedTracks) {
    var seen = Object.create(null);
    var seeds = [];
    (favAlbums || []).forEach(function (al) {
      if (!al || !al.rawId) return;
      seen[al.rawId] = true;
      if (seeds.length < 3) seeds.push(al.rawId);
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
            var inc = indexIncluded(doc);
            (doc.data || []).forEach(function (ref) {
              if (out.length >= 16 || !ref || !ref.id) return;
              var al = parseAlbum(inc[ref.type + ':' + ref.id], inc);
              if (al && !seen[al.rawId]) { seen[al.rawId] = true; out.push(al); }
            });
          }).catch(function () {});
      });
    });
    return p.then(function () { return hydrateAlbums(out); });
  }

  function fetchPlaylistsYoullLove(myPls, favArtists) {
    var seen = Object.create(null);
    (myPls || []).forEach(function (pl) { if (pl && pl.rawId) seen[pl.rawId] = true; });
    var out = [];
    return Promise.all([
      fetchUserMixPlaylists('/userDailyMixes/me'),
      fetchUserMixPlaylists('/userDiscoveryMixes/me')
    ]).then(function (res) {
      res[0].concat(res[1]).forEach(function (pl) {
        if (pl && pl.rawId && !seen[pl.rawId] && out.length < 16) { seen[pl.rawId] = true; out.push(pl); }
      });
      var p = Promise.resolve();
      (favArtists || []).slice(0, 2).forEach(function (ar) {
        var nm = ar && ar.name ? String(ar.name).trim() : '';
        if (!nm) return;
        p = p.then(function () {
          if (out.length >= 16) return;
          return searchApi(nm, 'playlists')
            .then(function (doc) {
              var inc = indexIncluded(doc);
              var data = unwrapSearchDoc(doc);
              related(data, 'playlists', inc).forEach(function (x) {
                if (out.length >= 16) return;
                var pl = parsePlaylist(x, inc);
                if (pl && !seen[pl.rawId]) { seen[pl.rawId] = true; out.push(pl); }
              });
            }).catch(function () {});
        });
      });
      return p.then(function () { return hydratePlaylists(out); });
    });
  }

  function getHome() {
    return getLibrary().then(function (lib) {
      if (!lib.tracks.length && !lib.albums.length && !lib.playlists.length && !lib.artists.length) {
        return search('top hits');
      }
      return fetchRecommendedNewTracks(lib.tracks).then(function (recTracks) {
        var seedTracks = recTracks.length ? recTracks : lib.tracks;
        return Promise.all([
          fetchAlbumsYoullLove(lib.albums, seedTracks),
          fetchPlaylistsYoullLove(lib.playlists, lib.artists)
        ]).then(function (extra) {
          return {
            recommendedTracks: recTracks.length ? recTracks : lib.tracks,
            recommendedAlbums: extra[0] || [],
            recommendedPlaylists: extra[1] || [],
            tracks: lib.tracks,
            albums: lib.albums,
            artists: lib.artists,
            playlists: lib.playlists
          };
        });
      });
    });
  }

  // ---- Detail & Mutations ----
  function getAlbum(id) {
    var raw = String(id || '').replace(/^tidal:(?:album:)?/, '');
    return api('GET', '/albums/' + encodeURIComponent(raw) + '?countryCode=' + encodeURIComponent(country)
      + '&include=artists,coverArt,items').then(function (doc) {
      var inc = indexIncluded(doc);
      var al = parseAlbum(doc.data, inc) || { id: 'tidal:' + raw, rawId: raw, source: 'tidal', title: 'Album', artist: '', art: '' };
      var tracks = related(doc.data, 'items', inc).map(function (x) {
        var t = parseTrack(x, inc);
        if (t && !t.art) t.art = al.art;
        return t;
      }).filter(Boolean);
      return hydrateTracks(tracks).then(function (ht) {
        al.tracks = ht;
        return al;
      });
    });
  }

  function getArtist(id) {
    var raw = String(id || '').replace(/^tidal:(?:artist:)?/, '');
    var cc = encodeURIComponent(country);
    var encId = encodeURIComponent(raw);
    var infoP = api('GET', '/artists/' + encId + '?countryCode=' + cc + '&include=profileArt')
      .then(function (doc) {
        var inc = indexIncluded(doc);
        return parseArtist(doc.data, inc);
      }).catch(function () { return null; });
    var tracksP = api('GET', '/artists/' + encId + '/relationships/tracks?collapseBy=FINGERPRINT&countryCode=' + cc + '&include=tracks')
      .then(function (doc) {
        var inc = indexIncluded(doc);
        var list = (doc.data || []).map(function (ref) {
          return ref ? parseTrack(inc[ref.type + ':' + ref.id], inc) : null;
        }).filter(Boolean).slice(0, 20);
        return hydrateTracks(list);
      }).catch(function () { return []; });
    var albumsP = api('GET', '/artists/' + encId + '/relationships/albums?countryCode=' + cc + '&include=albums')
      .then(function (doc) {
        var inc = indexIncluded(doc);
        var list = (doc.data || []).map(function (ref) {
          return ref ? parseAlbum(inc[ref.type + ':' + ref.id], inc) : null;
        }).filter(Boolean).slice(0, 24);
        return hydrateAlbums(list);
      }).catch(function () { return []; });
    return Promise.all([infoP, tracksP, albumsP]).then(function (res) {
      var ar = res[0] || { id: 'tidal:' + raw, rawId: raw, source: 'tidal', name: 'Artist', art: '' };
      ar.tracks = res[1] || [];
      ar.topTracks = ar.tracks;
      ar.albums = res[2] || [];
      return ar;
    });
  }

  function getPlaylist(id) {
    var raw = String(id || '').replace(/^tidal:(?:playlist:)?/, '');
    return api('GET', '/playlists/' + encodeURIComponent(raw) + '?countryCode=' + encodeURIComponent(country)
      + '&include=coverArt,items').then(function (doc) {
      var inc = indexIncluded(doc);
      var pl = parsePlaylist(doc.data, inc) || { id: 'tidal:' + raw, rawId: raw, source: 'tidal', name: 'Playlist', art: '' };
      var tracks = related(doc.data, 'items', inc).map(function (x) { return parseTrack(x, inc); }).filter(Boolean);
      return hydrateTracks(tracks).then(function (ht) {
        pl.tracks = ht;
        return pl;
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
    getHome: getHome,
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
