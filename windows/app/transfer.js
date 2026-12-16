/* ==========================================================================
   Prism PC Playlist Transfer (transfer.js) — B1B4
   Copies a playlist to another service. Every song is looked up on the target
   by title, artist and length (same scoring as the Android app); what is found
   becomes a new playlist there (Spotify, YouTube Music, TIDAL), a shared Prism
   playlist, or a playlist of the matching songs on this PC. Songs that are not
   found are listed at the end.
   ========================================================================== */
(function () {
  'use strict';

  var ACCEPT = 1.2;
  var NAMES = { spotify: 'Spotify', ytm: 'YouTube Music', tidal: 'TIDAL', local: '기기 음악', shared: '공용 플레이리스트' };
  var ICONS = { spotify: 'spotify', ytm: 'ytm', tidal: 'tidal', local: 'music', shared: 'unified' };

  // ------------------------------------------------------------------ matching (pure)
  function firstArtist(a) {
    a = String(a || '');
    [',', ' & ', ' feat', ' ft.', ' x ', ' X ', '、', ' · ', ';'].forEach(function (sep) {
      var i = a.indexOf(sep);
      if (i > 0) a = a.slice(0, i);
    });
    return a.trim();
  }

  function norm(s) {
    var t = String(s || '').normalize('NFKD').replace(/[̀-ͯ]/g, '').toLowerCase();
    t = t.replace(/[(\[（【][^)\]）】]*[)\]）】]/g, ' ');
    t = t.replace(/\s[-–—]\s.*(remaster|version|edit|mix|live|mono|stereo|ver\.?).*$/, ' ');
    t = t.replace(/\b(feat|ft)\.?\s.*$/, ' ');
    t = t.replace(/[^\p{L}\p{N}]+/gu, ' ').trim();
    return t.replace(/\s+/g, ' ');
  }

  function words(s) { return s ? s.split(' ') : []; }

  function score(want, title, artist, ms) {
    var t1 = norm(want.title), t2 = norm(title);
    if (!t1 || !t2) return 0;
    var s;
    if (t1 === t2) s = 1;
    else if (t1.replace(/ /g, '') === t2.replace(/ /g, '')) s = 0.95;
    else if (t1.indexOf(t2) >= 0 || t2.indexOf(t1) >= 0) s = 0.75;
    else {
      var a = words(t1), b = words(t2), any = {}, both = 0;
      a.forEach(function (w) { any[w] = 1; });
      b.forEach(function (w) { if (any[w] === 1) { both++; any[w] = 2; } else if (!any[w]) any[w] = 3; });
      s = 0.7 * both / Math.max(1, Object.keys(any).length);
    }
    var wa = words(norm(want.artist)), ha = words(norm(artist));
    if (!wa.length || !ha.length) s += 0.15;
    else {
      var common = wa.some(function (w) { return ha.indexOf(w) >= 0; });
      var fa = norm(firstArtist(want.artist)).replace(/ /g, ''), fh = norm(artist).replace(/ /g, '');
      s += common || (fa && fh.indexOf(fa) >= 0) ? 0.5 : -0.3;
    }
    if (want.ms > 0 && ms > 0) {
      var d = Math.abs(want.ms - ms);
      s += d <= 3000 ? 0.3 : d <= 10000 ? 0.1 : d > 30000 ? -0.4 : 0;
    }
    return s;
  }

  function best(want, hits) {
    var top = ACCEPT, pick = null;
    hits.forEach(function (h) {
      var sc = score(want, h.title, h.artist, h.ms);
      if (sc >= top) { top = sc; pick = h; }
    });
    return pick;
  }

  function songOf(t) {
    var ms = Number(t.duration || 0);
    if (t.source === 'ytm' && ms === 210000) ms = 0;
    return { title: t.title || '', artist: t.artist || '', ms: ms, source: t.source || 'local', track: t };
  }

  function hitOf(t) {
    var ms = Number(t.duration || 0);
    if (t.source === 'ytm' && ms === 210000) ms = 0;
    return { title: t.title || '', artist: t.artist || '', ms: ms, track: t };
  }

  // ------------------------------------------------------------------ targets
  function targets(songs) {
    var from = {};
    songs.forEach(function (s) { from[s.source] = 1; });
    var only = Object.keys(from).length === 1 ? Object.keys(from)[0] : '';
    return ['spotify', 'ytm', 'tidal', 'local', 'shared'].filter(function (t) { return t === 'shared' || t !== only; });
  }

  function signedIn(target) {
    if (target === 'spotify') return !!(window.Spotify && window.Spotify.isConnected());
    if (target === 'ytm') return !!(window.YouTubeMusic && window.YouTubeMusic.isSignedIn());
    if (target === 'tidal') return !!(window.Tidal && window.Tidal.isConnected());
    return true;
  }

  function find(song, target) {
    var q = (song.title + ' ' + firstArtist(song.artist)).trim();
    if (target === 'local') return Promise.resolve(best(song, window.LocalMusic.tracks.map(hitOf)));
    var svc = target === 'spotify' ? window.Spotify : target === 'ytm' ? window.YouTubeMusic : window.Tidal;
    return svc.search(q).then(function (r) {
      return best(song, ((r && r.tracks) || []).map(hitOf));
    }).catch(function () { return null; });
  }

  function create(name, target, found) {
    var desc = '프리즘으로 옮김';
    var tracks = found.map(function (h) { return h.track; });
    if (target === 'spotify') {
      return window.Spotify.createPlaylist(name, desc).then(function (pl) {
        return window.Spotify.addTracksToPlaylist(pl.rawId || pl.id, tracks.map(function (t) { return t.uri || ('spotify:track:' + t.rawId); }));
      });
    }
    if (target === 'ytm') {
      return window.YouTubeMusic.createPlaylist(name, desc, tracks.map(function (t) { return t.rawId || String(t.id).replace(/^ytm:/, ''); }))
        .then(function (id) { if (!id) throw new Error('ytm'); });
    }
    if (target === 'tidal') {
      return window.Tidal.createPlaylist(name, desc, tracks.map(function (t) { return t.rawId || String(t.id).replace(/^tidal:/, ''); }));
    }
    var pl = window.Unified.create(name, desc);
    window.Unified.addTracks(pl.id, tracks);
    return Promise.resolve();
  }

  // ------------------------------------------------------------------ flow
  function start(name, tracks) {
    if (!tracks || !tracks.length) return;
    var songs = tracks.map(songOf);
    var anchor = { x: window.innerWidth / 2, y: window.innerHeight / 3 };
    window.Glass.menu(anchor, targets(songs).map(function (t) {
      return {
        icon: ICONS[t], label: NAMES[t], onClick: function () {
          if (!signedIn(t)) { window.Bridge.toast('먼저 ' + NAMES[t] + '에 로그인해 주세요.'); return; }
          run(name, songs, t);
        }
      };
    }));
  }

  function run(name, songs, target) {
    var stop = false;
    window.Glass.sheet(NAMES[target] + '(으)로 옮기기', function (body, close) {
      var label = document.createElement('div');
      label.className = 'xfer-label';
      var bar = document.createElement('div');
      bar.className = 'xfer-bar';
      bar.innerHTML = '<i></i>';
      var cancel = document.createElement('button');
      cancel.className = 'btn btn-soft';
      cancel.textContent = '취소';
      cancel.onclick = function () { stop = true; close(); window.Bridge.toast('중지했어요.'); };
      body.appendChild(label); body.appendChild(bar); body.appendChild(cancel);
      var found = [], missing = [];
      function step(i) {
        label.textContent = '곡 찾는 중… ' + i + ' / ' + songs.length;
        bar.firstChild.style.width = (100 * i / songs.length).toFixed(1) + '%';
        if (stop) return;
        if (i >= songs.length) return finish();
        var s = songs[i];
        var lookup = target === 'shared' ? Promise.resolve(hitOf(s.track)) : find(s, target);
        lookup.then(function (h) { if (h) found.push(h); else missing.push(s); step(i + 1); });
      }
      function finish() {
        if (!found.length) { report(body, close, NAMES[target] + '에서 곡을 하나도 찾지 못했어요.', missing); return; }
        label.textContent = '플레이리스트 만드는 중…';
        create(name, target, found).then(function () {
          report(body, close, songs.length + '곡 중 ' + found.length + '곡을 ' + NAMES[target] + '(으)로 옮겼어요.', missing);
        }).catch(function () {
          report(body, close, '곡은 찾았지만 ' + NAMES[target] + '에서 플레이리스트를 만들지 못했어요.', missing);
        });
      }
      step(0);
    });
  }

  function report(body, close, msg, missing) {
    body.innerHTML = '';
    var m = document.createElement('div');
    m.className = 'xfer-label';
    m.textContent = msg;
    body.appendChild(m);
    if (missing.length) {
      var t = document.createElement('div');
      t.className = 'xfer-missing-title';
      t.textContent = '못 찾은 곡 ' + missing.length;
      var list = document.createElement('div');
      list.className = 'xfer-missing';
      list.textContent = missing.map(function (s) { return s.title + ' — ' + s.artist; }).join('\n');
      body.appendChild(t); body.appendChild(list);
    }
    var ok = document.createElement('button');
    ok.className = 'btn btn-primary';
    ok.textContent = '확인';
    ok.onclick = close;
    body.appendChild(ok);
  }

  window.Transfer = { start: start, score: score, best: best, norm: norm, targets: targets, songOf: songOf, hitOf: hitOf };
})();
