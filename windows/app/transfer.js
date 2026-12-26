/* ==========================================================================
   Prism PC Playlist Transfer (transfer.js) — B1B4
   Copies a playlist to another service. Every song is looked up on the target
   by title, artist and length (same scoring as the Android app); what is found
   becomes a new playlist there (Spotify, YouTube Music, TIDAL), a shared Prism
   playlist, or a playlist of the matching songs on this PC. Songs that are not
   found can be picked by hand before the playlist is made (B1D1).
   ========================================================================== */
(function () {
  'use strict';

  var ACCEPT = 1.2;
  var NAMES = { spotify: 'Spotify', ytm: 'YouTube Music', tidal: 'TIDAL', local: L('기기 음악'), shared: L('공용 플레이리스트') };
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
    var whole = String(s || '').normalize('NFKD').replace(/\p{M}+/gu, '').toLowerCase(), t = whole;
    t = t.replace(/[(\[（【][^)\]）】]*[)\]）】]/g, ' ');
    t = t.replace(/\s[-–—]\s.*(remaster|version|edit|mix|live|mono|stereo|ver\.?).*$/, ' ');
    t = t.replace(/\b(feat|ft)\.?\s.*$/, ' ');
    return lettersOf(t) || lettersOf(whole);   // a title that is all in brackets
  }

  function lettersOf(s) { return s.replace(/[^\p{L}\p{N}]+/gu, ' ').trim(); }

  // B1E3: another recording of the song, said in brackets or after a dash. The same words as in PlaylistTransfer.java.
  var VERSIONS = [
    ['live', /\blive\b|라이브|ライブ/], ['remix', /\bremix|리믹스|リミックス/], ['inst', /\binst(rumental)?\b|karaoke|노래방|カラオケ|\bmr\b/],
    ['acoustic', /acoustic|어쿠스틱|アコースティック/], ['cover', /\bcover\b|커버|カバー/], ['demo', /\bdemo\b|데모/], ['speed', /sped up|slowed|nightcore/]];

  /** "live", "remix" … as one word; '' for the plain recording. */
  function versionOf(title) {
    var notes = '';
    String(title || '').normalize('NFKC').toLowerCase().replace(/[(\[（【]([^)\]）】]*)[)\]）】]|\s[-–—]\s(.*)$/g, function (_, inside, after) { notes += ' ' + (inside !== undefined ? inside : after); return ''; });
    return VERSIONS.filter(function (v) { return v[1].test(notes); }).map(function (v) { return v[0]; }).join(' ');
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
    if (versionOf(want.title) !== versionOf(title)) s -= 0.35;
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
      if (pick ? sc > top : sc >= top) { top = sc; pick = h; }   // as good as another: the one the service names first
    });
    return pick;
  }

  function songOf(t) {
    var ms = Number(t.duration || 0);
    if (t.source === 'ytm' && ms === 210000) ms = 0;
    return { title: t.title || '', artist: window.LocalMusic.knownArtist(t.artist), ms: ms, source: t.source || 'local', track: t };
  }

  function hitOf(t) {
    var ms = Number(t.duration || 0);
    if (t.source === 'ytm' && ms === 210000) ms = 0;
    return { title: t.title || '', artist: window.LocalMusic.knownArtist(t.artist), ms: ms, track: t };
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

  /**
   * Offered when no hit is close enough by itself, best first. The title counts most: the artist may be written
   * in another script (IU, 아이유) and a live version has another length.
   */
  function near(song, hits) {
    return hits.map(function (h) {
      var title = score({ title: song.title }, h.title, '', 0) - 0.15;
      return { h: h, title: title, s: 2 * title + score(song, h.title, h.artist, h.ms) };
    }).filter(function (x) { return x.title >= 0.2; })
      .sort(function (a, b) { return b.s - a.s; })
      .slice(0, 8).map(function (x) { return x.h; });
  }

  /** What the target has for these words. Rejects when it could not be asked. */
  function searchTarget(query, target) {
    if (target === 'local') return Promise.resolve(window.LocalMusic.search(query).tracks.map(hitOf));
    var svc = target === 'spotify' ? window.Spotify : target === 'ytm' ? window.YouTubeMusic : window.Tidal;
    return svc.search(query).then(function (r) {
      if (r && r.failed) throw new Error('offline');
      return ((r && r.tracks) || []).map(hitOf);
    });
  }

  /** → {pick, near, failed}; failed: the service did not answer, which says nothing about the song. */
  function find(song, target) {
    if (target === 'shared') return Promise.resolve({ pick: hitOf(song.track), near: [], failed: false });
    var hits = target === 'local' ? Promise.resolve(window.LocalMusic.tracks.map(hitOf))
      : searchTarget((song.title + ' ' + firstArtist(song.artist)).trim(), target);
    return hits.then(function (list) {
      return { pick: best(song, list), near: near(song, list), failed: false };
    }).catch(function () { return { pick: null, near: [], failed: true }; });
  }

  function create(name, target, found) {
    var desc = L('프리즘으로 옮김');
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
          if (!signedIn(t)) { window.Bridge.toast(L('먼저 ') + NAMES[t] + L('에 로그인해 주세요.')); return; }
          run(name, songs, t);
        }
      };
    }));
  }

  function el(tag, cls, text) {
    var e = document.createElement(tag);
    e.className = cls;
    if (text) e.textContent = text;
    return e;
  }

  function button(cls, text, onClick) { var b = el('button', 'btn ' + cls, text); b.onclick = onClick; return b; }

  function run(name, songs, target) {
    window.Glass.sheet(NAMES[target] + L('(으)로 옮기기'), function (body, close) {
      var job = { name: name, songs: songs, target: target, results: [], body: body, close: close };
      look(job, songs.map(function (_, i) { return i; }));
    });
  }

  /** Looks up the songs at these places, then makes the playlist, or first shows what was not found. */
  function look(job, places) {
    var stop = false, body = job.body;
    body.innerHTML = '';
    var label = el('div', 'xfer-label'), bar = el('div', 'xfer-bar');
    bar.innerHTML = '<i></i>';
    body.appendChild(label);
    body.appendChild(bar);
    body.appendChild(button('btn-soft', L('취소'), function () { stop = true; job.close(); window.Bridge.toast(L('중지했어요.')); }));
    (function step(n) {
      if (stop) return;
      label.textContent = L('곡 찾는 중… ') + n + ' / ' + places.length;
      bar.firstChild.style.width = (100 * n / places.length).toFixed(1) + '%';
      if (n >= places.length) { if (missingOf(job).length) review(job); else make(job); return; }
      find(job.songs[places[n]], job.target).then(function (r) { job.results[places[n]] = r; step(n + 1); });
    })(0);
  }

  function missingOf(job) {
    return job.songs.map(function (_, i) { return i; }).filter(function (i) { return !job.results[i].pick; });
  }

  function foundOf(job) { return job.results.map(function (r) { return r.pick; }).filter(Boolean); }

  /** The sheet was closed while the songs were looked up: shows it again and goes on there. */
  function reopened(job, next) {
    if (job.body.isConnected) return false;
    window.Glass.sheet(NAMES[job.target] + L('(으)로 옮기기'), function (body, close) {
      job.body = body; job.close = close;
      requestAnimationFrame(function () { next(job); });
    });
    return true;
  }

  /** Before anything is made: the songs not found, each of which can be picked by hand. */
  function review(job) {
    if (reopened(job, review)) return;
    var body = job.body, missing = missingOf(job), found = foundOf(job).length;
    if (!missing.length) { make(job); return; }
    var failed = missing.filter(function (i) { return job.results[i].failed; });
    body.innerHTML = '';
    body.appendChild(el('div', 'xfer-label', Ln(job.songs.length, L('곡 중 ')) + Ln(found, L('곡을 찾았어요. 못 찾은 곡은 눌러서 직접 고를 수 있어요.'))));
    var list = el('div', 'xfer-list');
    missing.forEach(function (i) {
      var s = job.songs[i];
      list.appendChild(row(s.title, job.results[i].failed ? L('연결 오류로 찾지 못했어요') : s.artist, function () { choose(job, i); }));
    });
    body.appendChild(list);
    var foot = el('div', 'xfer-foot');
    if (failed.length) foot.appendChild(button('btn-soft', L('다시 찾기 (') + failed.length + ')', function () { look(job, failed); }));
    var go = button('btn-primary', found ? Ln(found, L('곡으로 만들기')) : L('찾은 곡 없음'), function () { make(job); });
    go.disabled = !found;
    foot.appendChild(go);
    body.appendChild(foot);
  }

  function row(title, sub, onClick) {
    var r = el('button', 'xfer-row');
    r.appendChild(el('b', '', title));
    r.appendChild(el('span', '', sub));
    r.onclick = onClick;
    return r;
  }

  /** The closest hits for one song, and a search of its own. */
  function choose(job, i) {
    var song = job.songs[i], body = job.body, asked = 0;
    body.innerHTML = '';
    body.appendChild(el('div', 'xfer-label', song.title + (song.artist ? ' — ' + song.artist : '')));
    var input = el('input', 'field-input');
    input.placeholder = NAMES[job.target] + L('에서 검색');
    input.value = (song.title + ' ' + firstArtist(song.artist)).trim();
    var list = el('div', 'xfer-list');
    var show = function (hits, none) {
      list.innerHTML = '';
      if (!hits.length) list.appendChild(el('div', 'xfer-none', none));
      hits.forEach(function (h) {
        var len = h.ms > 0 ? window.Bridge.fmtTime(h.ms) : '';
        list.appendChild(row(h.title, [h.artist, h.track.album, len].filter(Boolean).join(' · '), function () {
          job.results[i] = { pick: h, near: [], failed: false };
          review(job);
        }));
      });
    };
    var search = function () {
      var mine = ++asked, q = input.value.trim();
      if (!q) return;
      show([], L('검색 중…'));
      searchTarget(q, job.target).then(function (hits) { if (mine === asked) show(hits.slice(0, 20), L('검색 결과가 없어요.')); })
        .catch(function () { if (mine === asked) show([], L('연결 오류로 검색하지 못했어요.')); });
    };
    input.onkeydown = function (e) { e.stopPropagation(); if (e.key === 'Enter' && !e.isComposing) search(); };
    body.appendChild(input);
    body.appendChild(list);
    var foot = el('div', 'xfer-foot');
    foot.appendChild(button('btn-soft', L('뒤로'), function () { review(job); }));
    foot.appendChild(button('btn-primary', L('검색'), search));
    body.appendChild(foot);
    show(job.results[i].near, L('비슷한 곡이 없어요. 다른 말로 검색해 보세요.'));
    input.focus({ preventScroll: true });
  }

  function make(job) {
    if (reopened(job, make)) return;
    var body = job.body, found = foundOf(job), where = NAMES[job.target];
    var missing = missingOf(job).map(function (i) { return job.songs[i]; });
    body.innerHTML = '';
    body.appendChild(el('div', 'xfer-label', L('플레이리스트 만드는 중…')));
    create(job.name, job.target, found).then(function () {
      report(body, job.close, Ln(job.songs.length, L('곡 중 ')) + Ln(found.length, L('곡을 ')) + where + L('(으)로 옮겼어요.'), missing);
    }).catch(function () {
      report(body, job.close, L('곡은 찾았지만 ') + where + L('에서 플레이리스트를 만들지 못했어요.'), missing);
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
      t.textContent = L('못 찾은 곡 ') + missing.length;
      var list = document.createElement('div');
      list.className = 'xfer-missing';
      list.textContent = missing.map(function (s) { return s.title + (s.artist ? ' — ' + s.artist : ''); }).join('\n');
      body.appendChild(t); body.appendChild(list);
    }
    var ok = document.createElement('button');
    ok.className = 'btn btn-primary';
    ok.textContent = L('확인');
    ok.onclick = close;
    body.appendChild(ok);
  }

  window.Transfer = { start: start, report: report, score: score, best: best, near: near, versionOf: versionOf, find: find, norm: norm, firstArtist: firstArtist, targets: targets, songOf: songOf, hitOf: hitOf };
})();
