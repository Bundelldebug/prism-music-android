/* ==========================================================================
   Prism PC TIDAL Official OAuth 2.1 PKCE + OpenAPI v2 + Web SDK (tidal.js)
   ========================================================================== */
(function () {
  'use strict';

  var AUTH_URL = 'https://login.tidal.com/authorize';
  var SCOPES = 'user.read collection.read collection.write playlists.read playlists.write search.read playback recommendations.read entitlements.read';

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

  function redirectUri() {
    var port = (window.Bridge && window.Bridge.info && window.Bridge.info.port) || 43821;
    return 'http://127.0.0.1:' + port + '/tidal-callback';
  }

  function clientId() {
    return String((window.Bridge && window.Bridge.prefs && window.Bridge.prefs.tidalClientId) || '').trim();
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
          window.Bridge.invoke('tidal.sdkCreds', {
            clientId: clientId(),
            token: tok || '',
            expires: expiresAt || (Date.now() + 3600000),
            scopes: SCOPES
          }).catch(function () {});
        }).catch(function () {
          window.Bridge.invoke('tidal.sdkCreds', { clientId: clientId(), token: '', expires: 0, scopes: SCOPES }).catch(function () {});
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
      } else if (msg.type === 'ended') {
        if (msg.gen === playGen && onEndedCb) onEndedCb();
      } else if (msg.type === 'error') {
        window.Bridge.toast('TIDAL 재생 오류: ' + (msg.message || '권한 또는 구독을 확인해 주세요'));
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

  function saveTokens(tok) {
    if (!tok) return;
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
      window.Bridge.invoke('vault.set', { key: 'tidal_pkce_verifier', val: verifier }),
      window.Bridge.invoke('vault.set', { key: 'tidal_pkce_state', val: state }),
      window.Bridge.invoke('auth.reset', { state: state }),
      sha256B64Url(verifier)
    ]).then(function (res) {
      var challenge = res[3];
      var url = AUTH_URL + '?response_type=code'
        + '&client_id=' + encodeURIComponent(cid)
        + '&redirect_uri=' + encodeURIComponent(redirectUri())
        + '&scope=' + encodeURIComponent(SCOPES)
        + '&state=' + encodeURIComponent(state)
        + '&code_challenge_method=S256'
        + '&code_challenge=' + encodeURIComponent(challenge);
      window.Bridge.invoke('sys.openExternal', { url: url }).catch(function () {});
      window.Bridge.toast('브라우저에서 TIDAL 로그인을 완료해 주세요');
      return pollAuthCallback(verifier, state);
    });
  }

  function pollAuthCallback(verifier, expectedState) {
    clearInterval(authPollTimer);
    return new Promise(function (resolve, reject) {
      var tries = 0;
      authPollTimer = setInterval(function () {
        if (++tries > 180) { clearInterval(authPollTimer); reject(new Error('시간 초과')); return; }
        window.Bridge.invoke('auth.poll').then(function (cb) {
          if (!cb) return;
          clearInterval(authPollTimer);
          if (cb.error) { reject(new Error(cb.error)); return; }
          if (!cb.code || cb.state !== expectedState) { reject(new Error('state 불일치')); return; }
          var form = 'grant_type=authorization_code'
            + '&client_id=' + encodeURIComponent(clientId())
            + '&code=' + encodeURIComponent(cb.code)
            + '&redirect_uri=' + encodeURIComponent(redirectUri())
            + '&code_verifier=' + encodeURIComponent(verifier);
          window.Bridge.invoke('tidal.tokenReq', { form: form }).then(function (r) {
            if (!r || r.status >= 400) throw new Error('토큰 교환 실패 (' + (r && r.status) + ')');
            var tok = JSON.parse(r.body || '{}');
            return saveTokens(tok).then(loadProfile).then(function () {
              window.Bridge.toast('TIDAL에 연결됐어요');
              window.Bridge.emit('tidal.authChanged');
              if (window.Player && window.Player.syncOverrideConfig) window.Player.syncOverrideConfig();
              resolve(true);
            });
          }).catch(reject);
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
    window.Bridge.invoke('tidal.sdkStop').catch(function () {});
    return Promise.all([
      window.Bridge.invoke('vault.set', { key: 'tidal_token', val: '' }),
      window.Bridge.invoke('vault.set', { key: 'tidal_refresh', val: '' }),
      window.Bridge.invoke('vault.set', { key: 'tidal_exp', val: '0' })
    ]).then(function () {
      window.Bridge.emit('tidal.authChanged');
      if (window.Player && window.Player.syncOverrideConfig) window.Player.syncOverrideConfig();
    });
  }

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
    var ars = related(tr, 'artists', inc);
    var arName = ars.map(function (a) { return (a.attributes && a.attributes.name) || ''; }).filter(Boolean).join(', ') || 'TIDAL';
    var arId = (ars[0] && ars[0].id) || '';
    var als = related(tr, 'albums', inc);
    var al = als[0] || null;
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
      albumId: al ? ('tidal:' + al.id) : '',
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

  function hydrateTracks(list) {
    var need = (list || []).filter(function (t) { return t && (!t.art || t.artist === 'TIDAL'); }).slice(0, 20);
    if (!need.length) return Promise.resolve(list || []);
    var ids = need.map(function (t) { return t.rawId; }).join(',');
    return api('GET', '/tracks?countryCode=' + encodeURIComponent(country)
      + '&filter[id]=' + encodeURIComponent(ids) + '&include=artists,albums,albums.coverArt')
      .then(function (doc) {
        var inc = indexIncluded(doc);
        var map = Object.create(null);
        (doc.data || []).forEach(function (d) {
          var pt = parseTrack(d, inc);
          if (pt) map[pt.rawId] = pt;
        });
        return (list || []).map(function (t) { return (t && map[t.rawId]) || t; });
      }).catch(function () { return list || []; });
  }

  function search(q) {
    if (!connected || !String(q || '').trim()) return Promise.resolve({ tracks: [], albums: [], artists: [], playlists: [] });
    var path = '/searchResults/' + encodeURIComponent(String(q).trim())
      + '?countryCode=' + encodeURIComponent(country)
      + '&include=topHits,tracks,albums,artists,playlists';
    return api('GET', path).then(function (doc) {
      var inc = indexIncluded(doc);
      var data = doc && doc.data;
      var tracks = related(data, 'tracks', inc).map(function (x) { return parseTrack(x, inc); }).filter(Boolean);
      var albums = related(data, 'albums', inc).map(function (x) { return parseAlbum(x, inc); }).filter(Boolean);
      var artists = related(data, 'artists', inc).map(function (x) { return parseArtist(x, inc); }).filter(Boolean);
      var playlists = related(data, 'playlists', inc).map(function (x) { return parsePlaylist(x, inc); }).filter(Boolean);
      return hydrateTracks(tracks).then(function (ht) {
        return { tracks: ht, albums: albums, artists: artists, playlists: playlists };
      });
    }).catch(function () { return { tracks: [], albums: [], artists: [], playlists: [] }; });
  }

  function fetchCollection(kind) {
    if (!connected) return Promise.resolve([]);
    var ensure = (profile && profile.id) ? Promise.resolve(profile) : loadProfile();
    return ensure.then(function (p) {
      var uid = p && p.id;
      if (!uid) return [];
      var incParam = kind === 'tracks' ? 'tracks,tracks.artists,tracks.albums,tracks.albums.coverArt'
        : kind === 'albums' ? 'albums,albums.artists,albums.coverArt'
        : 'artists,artists.profileArt';
      var firstPath = kind === 'playlists'
        ? ('/playlists?countryCode=' + encodeURIComponent(country) + '&filter[owners.id]=' + encodeURIComponent(uid) + '&include=coverArt')
        : ('/userCollections/' + encodeURIComponent(uid) + '/relationships/' + kind + '?countryCode=' + encodeURIComponent(country) + '&include=' + encodeURIComponent(incParam));
      var out = [];
      var seenNext = new Set();
      function step(path, pageIdx) {
        if (!path || pageIdx >= 20 || out.length >= 1500 || seenNext.has(path)) return Promise.resolve(out);
        seenNext.add(path);
        return api('GET', path).then(function (doc) {
          var inc = indexIncluded(doc);
          var before = out.length;
          if (kind === 'playlists') {
            (doc.data || []).forEach(function (x) { var item = parsePlaylist(x, inc); if (item) out.push(item); });
          } else {
            (doc.data || []).forEach(function (ref) {
              var hit = ref && inc[ref.type + ':' + ref.id];
              if (!hit) return;
              var item = kind === 'tracks' ? parseTrack(hit, inc)
                : kind === 'albums' ? parseAlbum(hit, inc) : parseArtist(hit, inc);
              if (item) out.push(item);
            });
          }
          if (out.length <= before) return out;
          var nxt = doc && doc.links && doc.links.next;
          if (!nxt || nxt === 'null') return out;
          var nextPath = (nxt.indexOf('http') === 0 || nxt.indexOf('/') === 0) ? nxt : ('/' + nxt);
          return step(nextPath, pageIdx + 1);
        }).catch(function () { return out; });
      }
      return step(firstPath, 0).then(function (items) {
        return kind === 'tracks' ? hydrateTracks(items) : items;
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

  function getHome() {
    return getLibrary().then(function (lib) {
      if (lib.tracks.length || lib.albums.length || lib.playlists.length) return lib;
      return search('top hits');
    });
  }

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
    return api('GET', '/artists/' + encodeURIComponent(raw) + '?countryCode=' + encodeURIComponent(country)
      + '&include=profileArt,albums,tracks').then(function (doc) {
      var inc = indexIncluded(doc);
      var ar = parseArtist(doc.data, inc) || { id: 'tidal:' + raw, rawId: raw, source: 'tidal', name: 'Artist', art: '' };
      var tracks = related(doc.data, 'tracks', inc).map(function (x) { return parseTrack(x, inc); }).filter(Boolean);
      var albums = related(doc.data, 'albums', inc).map(function (x) { return parseAlbum(x, inc); }).filter(Boolean);
      return hydrateTracks(tracks).then(function (ht) {
        ar.tracks = ht;
        ar.albums = albums;
        return ar;
      });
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
    var uid = profile && profile.id;
    if (!uid) return Promise.resolve(false);
    return api(save ? 'POST' : 'DELETE',
      '/userCollections/' + encodeURIComponent(uid) + '/relationships/tracks?countryCode=' + encodeURIComponent(country),
      { data: [{ type: 'tracks', id: String(rawId).replace(/^tidal:(?:track:)?/, '') }] })
      .then(function () { return true; }).catch(function () { return false; });
  }

  // ---- Playback via Hidden WebView2 TIDAL SDK ----
  function playTrack(track, seekMs) {
    if (!track) return;
    var raw = String(track.rawId || track.id || '').replace(/^tidal:(?:track:)?/, '');
    if (!raw) return;
    playGen++;
    var payload = { trackId: raw, seekMs: Math.max(0, Number(seekMs || 0)), gen: playGen };
    window.Bridge.invoke('tidal.sdkStart').catch(function () {});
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
