/* ==========================================================================
   Prism PC 1:1 Android Tablet Pages & ALL 12 Exact Settings Sub-Pages (pages.js)
   Mirrors Settings.java, BitPerfect.java, Eq.java, and Pages.java line-for-line!
   ========================================================================== */
(function () {
  'use strict';

  var esc = function (s) { return window.Bridge.escapeHtml(s); };

  function greetingText() {
    var h = new Date().getHours();
    if (h < 12) return window.I18n.t('home.goodMorning');
    if (h < 18) return window.I18n.t('home.goodAfternoon');
    return window.I18n.t('home.goodEvening');
  }

  function glassLabel(t) {
    if (t <= 0.005) return '불투명';
    if (Math.abs(t - 0.5) < 0.005) return '기본';
    return Math.round(t * 100) + '%';
  }

  function formatBalance(b) {
    if (b === 0) return '중앙';
    return b < 0 ? ('L ' + (-b) + '%') : ('R ' + b + '%');
  }

  function formatBytes(n) {
    n = Number(n || 0);
    return n < 1024 * 1024 ? Math.round(n / 1024) + ' KB' : (n / 1048576).toFixed(1) + ' MB';
  }

  // ---- Shared Rail & Card Builders ----
  function attachRailDrag(rail) {
    var down = false, startX = 0, startScroll = 0, dragged = false, pid = null;
    rail.addEventListener('pointerdown', function (e) {
      if (e.button !== 0 || e.target.closest('button')) return;
      down = true; dragged = false; startX = e.clientX; startScroll = rail.scrollLeft; pid = e.pointerId;
    });
    rail.addEventListener('pointermove', function (e) {
      if (!down) return;
      var dx = e.clientX - startX;
      if (!dragged && Math.abs(dx) > 6) {
        dragged = true;
        rail.classList.add('is-dragging');
        try { if (pid !== null) rail.setPointerCapture(pid); } catch (_) {}
      }
      if (dragged) rail.scrollLeft = startScroll - dx;
    });
    var endDrag = function () {
      if (!down) return;
      down = false;
      if (pid !== null) {
        try { rail.releasePointerCapture(pid); } catch (_) {}
        pid = null;
      }
      setTimeout(function () { rail.classList.remove('is-dragging'); dragged = false; }, 30);
    };
    rail.addEventListener('pointerup', endDrag);
    rail.addEventListener('pointercancel', endDrag);
    rail.addEventListener('click', function (e) {
      if (dragged) { e.preventDefault(); e.stopPropagation(); dragged = false; }
    }, true);
    rail.addEventListener('wheel', function (e) {
      if (e.shiftKey) {
        rail.scrollLeft += (e.deltaY || e.deltaX) * 1.6;
        e.preventDefault();
      }
    }, { passive: false });
  }

  function syncRailArrows(rail, tools) {
    if (!rail || !tools) return;
    var update = function () {
      if (!rail.isConnected) return;
      var hasOverflow = (rail.scrollWidth - rail.clientWidth) > 6;
      tools.classList.toggle('is-hidden', !hasOverflow);
    };
    requestAnimationFrame(update);
    if (typeof ResizeObserver !== 'undefined') {
      var ro = new ResizeObserver(function () {
        if (!rail.isConnected) { ro.disconnect(); return; }
        update();
      });
      ro.observe(rail);
    }
  }

  function makeRailSection(title, nodes) {
    var sec = document.createElement('section');
    sec.className = 'sec-block';
    if (title) {
      sec.innerHTML = '<div class="sec-head"><h2 class="sec-title">' + esc(title) + '</h2>'
        + '<div class="sec-tools">'
        + '<button class="rail-arrow" data-dir="-1">' + window.Icons.svg('chevronLeft') + '</button>'
        + '<button class="rail-arrow" data-dir="1">' + window.Icons.svg('chevronRight') + '</button>'
        + '</div></div>';
    }
    var rail = document.createElement('div');
    rail.className = 'card-rail';
    nodes.forEach(function (n) { rail.appendChild(n); });
    sec.appendChild(rail);
    sec.querySelectorAll('.rail-arrow').forEach(function (b) {
      b.onclick = function () { rail.scrollBy({ left: Number(b.getAttribute('data-dir')) * 480, behavior: 'smooth' }); };
    });
    attachRailDrag(rail);
    if (title) syncRailArrows(rail, sec.querySelector('.sec-tools'));
    return sec;
  }

  function makeWideFeatureCard(item, opts) {
    opts = opts || {};
    var card = document.createElement('div');
    card.className = 'wide-feature-card';
    var isArtist = opts.kind === 'artist' || item.kind === 'artist';
    var title = item.title || item.name || '';
    var sub = opts.sub !== undefined ? opts.sub : (item.artist || item.owner || item.desc || item.sub || '');
    var art = item.art || (item.tracks && item.tracks[0] && item.tracks[0].art) || '';
    card.innerHTML = '<div class="wf-art' + (isArtist ? ' is-round' : '') + '">'
      + (art ? '<img decoding="async" src="' + esc(art) + '">' : '<div class="m-art-ph">' + window.Icons.svg(isArtist ? 'artist' : (opts.kind === 'unified' ? 'unified' : 'music')) + '</div>')
      + '</div><div class="wf-meta"><div class="wf-title">' + esc(title) + '</div><div class="wf-sub">' + esc(sub) + '</div></div>';
    card.addEventListener('click', function () { if (opts.onOpen) opts.onOpen(item); });
    return card;
  }

  function makeBentoPanel(title, nodes) {
    var box = document.createElement('section');
    box.className = 'bento-panel';
    if (title) box.innerHTML = '<div class="sec-head" style="margin-bottom:12px"><h2 class="sec-title" style="font-size:18px">' + esc(title) + '</h2></div>';
    var grid = document.createElement('div');
    grid.className = 'bento-grid';
    nodes.forEach(function (n) { grid.appendChild(n); });
    box.appendChild(grid);
    return box;
  }

  function makeWideShelfSection(title, cards) {
    var sec = document.createElement('section');
    sec.className = 'sec-block';
    if (title) sec.innerHTML = '<div class="sec-head"><h2 class="sec-title">' + esc(title) + '</h2></div>';
    var grid = document.createElement('div');
    grid.className = 'wide-shelf-grid';
    cards.forEach(function (c) { grid.appendChild(c); });
    sec.appendChild(grid);
    return sec;
  }

  // Adaptively packs adjacent short card shelves into a 2-column Bento row and expands solo tiny shelves
  function appendAdaptiveShelves(body, descriptors) {
    for (var i = 0; i < descriptors.length; i++) {
      var d = descriptors[i];
      if (!d || !d.count) continue;
      if (d.canPair && i + 1 < descriptors.length && descriptors[i + 1] && descriptors[i + 1].canPair) {
        var nextD = descriptors[i + 1];
        var pair = document.createElement('div');
        pair.className = 'bento-pair-row';
        pair.appendChild(makeBentoPanel(d.title, d.makeNodes()));
        pair.appendChild(makeBentoPanel(nextD.title, nextD.makeNodes()));
        body.appendChild(pair);
        i++;
      } else if (d.makeWideNodes && d.count <= 4) {
        body.appendChild(makeWideShelfSection(d.title, d.makeWideNodes()));
      } else {
        body.appendChild(makeRailSection(d.title, d.makeNodes()));
      }
    }
  }

  function makePosterCard(item, tagText, onOpen) {
    var card = document.createElement('div');
    card.className = 'poster-card';
    var art = item.art || (item.tracks && item.tracks[0] && item.tracks[0].art) || '';
    card.innerHTML = (art ? '<img class="poster-img" decoding="async" src="' + esc(art) + '">' : '<div class="poster-ph">' + window.Icons.svg('music') + '</div>')
      + '<div class="poster-scrim"></div>'
      + '<div class="poster-foot">'
      + (tagText ? '<div class="poster-tag">' + esc(tagText) + '</div>' : '')
      + '<div class="poster-title">' + esc(item.title || item.name || '') + '</div>'
      + '</div>';
    card.addEventListener('click', onOpen);
    return card;
  }

  function makeGroupedTrackColumns(tracks, ctxLabel) {
    var cols = [];
    for (var i = 0; i < tracks.length; i += 3) {
      var chunk = tracks.slice(i, i + 3);
      var col = document.createElement('div');
      col.className = 'track-col-card';
      chunk.forEach(function (t, j) {
        var realIdx = i + j;
        var r = document.createElement('div');
        r.className = 'tc-row';
        r.innerHTML = '<div class="tc-art' + window.Motion.wideCls(t.art) + '">' + (t.art ? '<img loading="lazy" decoding="async" src="' + esc(t.art) + '">' : '<div class="m-art-ph">' + window.Icons.svg('music') + '</div>') + '</div>'
          + '<div class="tc-meta"><div class="tc-title">' + esc(t.title) + '</div>'
          + '<div class="tc-sub">' + esc(t.artist) + '</div></div>';
        r.addEventListener('click', function () { window.Player.playQueue(tracks, realIdx, ctxLabel); });
        r.addEventListener('contextmenu', function (e) { e.preventDefault(); window.Player.openTrackMenu({ x: e.clientX, y: e.clientY }, t); });
        col.appendChild(r);
      });
      cols.push(col);
    }
    return cols;
  }

  function makeMediaCard(item, opts) {
    opts = opts || {};
    var card = document.createElement('div');
    card.className = 'm-card';
    var isArtist = opts.kind === 'artist' || item.kind === 'artist';
    var title = item.title || item.name || '';
    var sub = opts.sub !== undefined ? opts.sub : (item.artist || item.owner || item.desc || item.sub || '');
    var art = item.art || (item.tracks && item.tracks[0] && item.tracks[0].art) || '';
    card.innerHTML = '<div class="m-art-box' + (isArtist ? ' is-round' : '') + '">'
      + (art ? '<img class="m-art-img" decoding="async" src="' + esc(art) + '">' : '<div class="m-art-ph">' + window.Icons.svg(isArtist ? 'artist' : (opts.kind === 'unified' ? 'unified' : 'music')) + '</div>')
      + '</div><div class="m-card-title">' + esc(title) + '</div><div class="m-card-sub">' + esc(sub) + '</div>';
    card.addEventListener('click', function () { if (opts.onOpen) opts.onOpen(item); });
    return card;
  }

  function makeTrackRow(track, idx, list, ctxLabel, opts) {
    opts = opts || {};
    var row = document.createElement('div');
    var isCur = window.Player.isCurrentTrack ? window.Player.isCurrentTrack(track)
      : (window.Player.currentTrack && window.Player.currentTrack.id === track.id);
    row.className = 't-row' + (opts.numbered ? ' is-numbered' : '') + (isCur ? (' is-playing' + (window.Player.isPlaying ? '' : ' is-paused')) : '');
    row.dataset.trackId = track.id || '';
    row.dataset.trackUri = track.uri || '';
    row.dataset.rawId = track.rawId || '';
    var badge = opts.showSource ? window.Unified.badgeHtml(track.source) : '';
    var eqHtml = '<span class="t-eq" aria-hidden="true"><i></i><i></i><i></i><i></i></span>';
    row.innerHTML = (opts.numbered ? '<div class="t-idx"><span class="t-idx-num">' + (idx + 1) + '</span>' + eqHtml + '</div>' : '')
      + '<div class="t-art' + window.Motion.wideCls(track.art) + '">' + (track.art ? '<img loading="lazy" decoding="async" src="' + esc(track.art) + '">' : '<div class="m-art-ph">' + window.Icons.svg('music') + '</div>')
      + (opts.numbered ? '' : '<span class="t-art-eq" aria-hidden="true">' + eqHtml + '</span>') + '</div>'
      + '<div class="t-meta"><div class="t-title">' + esc(track.title) + '</div>'
      + '<div class="t-sub">' + esc(track.artist) + '</div></div>'
      + '<div class="t-right">' + badge
      + ((opts.hideDur || !(track.duration > 0)) ? '' : '<span class="t-dur">' + window.Bridge.fmtTime(track.duration) + '</span>')
      + '<button class="t-more-btn">' + window.Icons.svg('more') + '</button></div>';
      row.addEventListener('click', function (e) {
        if (e.target.closest('.t-more-btn')) {
          e.stopPropagation();
          if (opts.onMore) opts.onMore(e.target.closest('.t-more-btn'), track, idx);
          else window.Player.openTrackMenu(e.target.closest('.t-more-btn'), track);
          return;
        }
        window.Player.playQueue(list, idx, ctxLabel, opts.ctxNav);
      });
    row.addEventListener('contextmenu', function (e) {
      e.preventDefault();
      if (opts.onMore) opts.onMore({ x: e.clientX, y: e.clientY }, track, idx);
      else window.Player.openTrackMenu({ x: e.clientX, y: e.clientY }, track);
    });
    return row;
  }

  function openYtmOrSpItem(it, listForTrack, idx) {
    if (it.kind === 'track' || (!it.kind && it.source && !String(it.id).includes('_'))) {
      window.Player.playQueue(listForTrack || [it], idx || 0, it.title);
    } else if (it.kind === 'artist') window.App.pushView('artist', { source: it.source, rawId: it.rawId, name: it.name });
    else if (it.kind === 'album') window.App.pushView('album', { source: it.source, rawId: it.rawId, item: it });
    else if (it.kind === 'playlist') window.App.pushView('playlist', { source: it.source, rawId: it.rawId, item: it });
  }

  // =========================================================================
  // 1. HOME PAGE (Respects homeRecap, homeArtists, and user-reordered homeOrder!)
  // =========================================================================
  function renderHome(container) {
    var p = window.Bridge.prefs;
    var src = p.source || 'local';
    container.innerHTML = '';
    var wrap = document.createElement('div');
    wrap.className = 'page-enter';

    var greet = document.createElement('div'); greet.className = 'prism-greeting'; greet.textContent = greetingText();
    wrap.appendChild(greet);

    if (p.homeRecap !== false) {
      var recapLbl = src === 'spotify' ? 'Spotify 리캡' : (src === 'ytm' ? 'YouTube Music 리캡' : (src === 'tidal' ? 'TIDAL 리캡' : '로컬 리캡'));
      var recapCard = document.createElement('div');
      recapCard.className = 'recap-card';
      recapCard.innerHTML = '<div class="recap-ico">' + window.Icons.svg('recap') + '</div>'
        + '<div class="recap-meta"><div class="recap-title">' + esc(recapLbl) + '</div>'
        + '<div class="recap-sub">자주 들은 곡, 아티스트, 누적 감상 기록 보기</div></div>'
        + '<div class="recap-chev">' + window.Icons.svg('chevronRight') + '</div>';
      recapCard.onclick = function () { window.App.pushView('recap'); };
      wrap.appendChild(recapCard);
    }

    var body = document.createElement('div');
    wrap.appendChild(body);
    container.appendChild(wrap);

    if (src === 'local') renderLocalHome(body);
    else if (src === 'spotify') renderSpotifyHome(body);
    else if (src === 'tidal') renderTidalHome(body);
    else renderYtmHome(body);
  }

  function renderLocalHome(body) {
    var p = window.Bridge.prefs;
    var tracks = window.LocalMusic.tracks;
    var albums = window.LocalMusic.albums;
    var artists = window.LocalMusic.artists;
    if (!tracks.length && !window.Unified.list.length) {
      body.innerHTML = '<div class="empty-card"><div class="empty-ico">' + window.Icons.svg('music') + '</div>'
        + '<div class="empty-title">PC에 저장된 음악을 재생하려면 음악 폴더를 추가하세요.</div>'
        + '<div class="empty-sub">또는 FLAC · WAV · MP3 파일을 창에 바로 끌어다 놓을 수 있어요.</div>'
        + '<button id="empty-add-dir" class="btn btn-primary" style="margin-top:6px">폴더 추가</button></div>';
      body.querySelector('#empty-add-dir').onclick = addLocalFolderAndScan;
      return;
    }

    var order = Array.isArray(p.homeOrder) && p.homeOrder.length ? p.homeOrder : ['posters', 'foryou', 'unified', 'artists'];
    var descs = [];
    order.forEach(function (secKey) {
      if (secKey === 'posters' && albums.length) {
        descs.push({
          title: '',
          count: Math.min(12, albums.length),
          canPair: false,
          makeNodes: function () {
            return albums.slice(0, 12).map(function (al) {
              var d = al.added ? new Date(al.added) : null;
              var tag = d && !isNaN(d.getTime()) ? ((d.getMonth() + 1) + '-' + d.getDate()) : (al.tracks.length + '곡');
              return makePosterCard(al, tag, function () { window.App.pushView('album', { source: 'local', item: al }); });
            });
          }
        });
      } else if (secKey === 'foryou' && tracks.length) {
        descs.push({
          title: '나를 위한 추천 곡',
          count: tracks.length,
          canPair: false,
          makeNodes: function () { return makeGroupedTrackColumns(tracks.slice(0, 18), '기기 음악'); }
        });
      } else if (secKey === 'unified' && window.Unified.list.length) {
        var ulist = window.Unified.list;
        descs.push({
          title: '공용 플레이리스트',
          count: ulist.length,
          canPair: ulist.length <= 5,
          makeNodes: function () {
            return ulist.map(function (pl) {
              return makeMediaCard(pl, { kind: 'unified', sub: pl.tracks.length + '곡 · 공용 플리', onOpen: function () { window.App.pushView('unified', { id: pl.id }); } });
            });
          },
          makeWideNodes: function () {
            return ulist.map(function (pl) {
              return makeWideFeatureCard(pl, { kind: 'unified', sub: pl.tracks.length + '곡 · 공용 플레이리스트', onOpen: function () { window.App.pushView('unified', { id: pl.id }); } });
            });
          }
        });
      } else if (secKey === 'artists' && p.homeArtists !== false && artists.length) {
        var arSlice = artists.slice(0, 14);
        descs.push({
          title: '자주 듣는 아티스트',
          count: arSlice.length,
          canPair: arSlice.length <= 5,
          makeNodes: function () {
            return arSlice.map(function (ar) {
              return makeMediaCard(ar, { kind: 'artist', sub: ar.tracks.length + '곡', onOpen: function () { window.App.pushView('artist', { source: 'local', item: ar }); } });
            });
          },
          makeWideNodes: function () {
            return arSlice.map(function (ar) {
              return makeWideFeatureCard(ar, { kind: 'artist', sub: ar.tracks.length + '곡', onOpen: function () { window.App.pushView('artist', { source: 'local', item: ar }); } });
            });
          }
        });
      }
    });
    appendAdaptiveShelves(body, descs);
  }

  function paintSpotifyHome(body, data) {
    body.innerHTML = '';
    if (!data) return;
    var descs = [];
    if (data.playlists && data.playlists.length) {
      var pls = data.playlists.slice(0, 12);
      descs.push({
        title: '',
        count: pls.length,
        canPair: false,
        makeNodes: function () {
          return pls.map(function (pl) {
            return makePosterCard(pl, pl.count ? (pl.count + '곡') : '플레이리스트', function () { window.App.pushView('playlist', { source: 'spotify', rawId: pl.rawId, item: pl }); });
          });
        }
      });
    }
    if (data.recent && data.recent.length) {
      descs.push({ title: '최근 재생', count: data.recent.length, canPair: false, makeNodes: function () { return makeGroupedTrackColumns(data.recent, '최근 재생'); } });
    }
    if (data.topTracks && data.topTracks.length) {
      descs.push({ title: '나를 위한 추천 곡', count: data.topTracks.length, canPair: false, makeNodes: function () { return makeGroupedTrackColumns(data.topTracks, '나를 위한 추천 곡'); } });
    }
    if (window.Bridge.prefs.homeArtists !== false && data.topArtists && data.topArtists.length) {
      descs.push({
        title: '자주 듣는 아티스트',
        count: data.topArtists.length,
        canPair: false,
        makeNodes: function () {
          return data.topArtists.map(function (ar) {
            return makeMediaCard(ar, { kind: 'artist', sub: '아티스트', onOpen: function () { window.App.pushView('artist', { source: 'spotify', rawId: ar.rawId, name: ar.name }); } });
          });
        },
        makeWideNodes: function () {
          return data.topArtists.map(function (ar) {
            return makeWideFeatureCard(ar, { kind: 'artist', sub: '아티스트', onOpen: function () { window.App.pushView('artist', { source: 'spotify', rawId: ar.rawId, name: ar.name }); } });
          });
        }
      });
    }
    appendAdaptiveShelves(body, descs);
  }

  function renderSpotifyHome(body) {
    if (!window.Spotify.isConnected()) {
      body.innerHTML = '<div class="empty-card"><div class="empty-ico">' + window.Icons.svg('spotify') + '</div>'
        + '<div class="empty-title">Spotify 계정을 연결하면 내 음악이 여기에 표시돼요.</div>'
        + '<button id="go-sp-cfg" class="btn btn-primary" style="margin-top:6px">Spotify 연결</button></div>';
      body.querySelector('#go-sp-cfg').onclick = function () { window.App.pushView('settings_sub', { key: 'spotify' }); };
      return;
    }
    var cached = window.Spotify.getCachedHome && window.Spotify.getCachedHome();
    if (cached) paintSpotifyHome(body, cached);
    else body.innerHTML = '<div style="padding:20px;color:var(--fg-2)">불러오는 중…</div>';
    window.Spotify.getHome().then(function (data) {
      if (!document.body.contains(body)) return;
      paintSpotifyHome(body, data);
    }).catch(function (e) {
      if (!cached && document.body.contains(body)) {
        body.innerHTML = '<div class="empty-card"><div class="empty-title">불러오지 못했어요</div><div class="empty-sub">' + esc(e.message) + '</div></div>';
      }
    });
  }

  function paintYtmHome(body, data) {
    body.innerHTML = '';
    if (!data) return;
    if (data.authError || (!data.shelves || !data.shelves.length)) {
      var msg = window.YouTubeMusic.isSignedIn()
        ? 'Google 계정 세션이 만료되었거나 YouTube Music 홈을 불러오지 못했어요.'
        : 'YouTube Music 홈을 불러오지 못했어요.';
      body.innerHTML = '<div class="empty-card"><div class="empty-ico">' + window.Icons.svg('ytm') + '</div>'
        + '<div class="empty-title">' + esc(msg) + '</div>'
        + '<div style="display:flex;gap:8px;justify-content:center;margin-top:8px">'
        + '<button id="ytm-retry-home" class="btn btn-soft">다시 시도</button>'
        + '<button id="ytm-relogin-home" class="btn btn-primary">' + (window.YouTubeMusic.isSignedIn() ? 'Google 계정 다시 연결' : 'Google 로그인') + '</button>'
        + '</div></div>';
      body.querySelector('#ytm-retry-home').onclick = function () { window.YouTubeMusic.clearCache(); renderYtmHome(body); };
      body.querySelector('#ytm-relogin-home').onclick = function () { window.YouTubeMusic.login().then(function () { renderYtmHome(body); }); };
      return;
    }
    var descs = (data.shelves || []).map(function (sh) {
      var allTracks = sh.items.every(function (x) { return x.kind === 'track'; });
      if (allTracks && sh.items.length >= 6) {
        return {
          title: sh.title,
          count: sh.items.length,
          canPair: false,
          makeNodes: function () { return makeGroupedTrackColumns(sh.items, sh.title); }
        };
      }
      return {
        title: sh.title,
        count: sh.items.length,
        canPair: sh.items.length <= 5,
        makeNodes: function () {
          return sh.items.map(function (it, i) { return makeMediaCard(it, { kind: it.kind, onOpen: function () { openYtmOrSpItem(it, sh.items, i); } }); });
        },
        makeWideNodes: function () {
          return sh.items.map(function (it, i) { return makeWideFeatureCard(it, { kind: it.kind, onOpen: function () { openYtmOrSpItem(it, sh.items, i); } }); });
        }
      };
    });
    appendAdaptiveShelves(body, descs);
  }

  function paintTidalHome(body, data) {
    body.innerHTML = '';
    if (!data) return;
    var descs = [];
    if (data.playlists && data.playlists.length) {
      descs.push({
        title: '',
        count: data.playlists.length,
        canPair: false,
        makeNodes: function () {
          return data.playlists.slice(0, 12).map(function (pl) {
            return makePosterCard(pl, pl.count ? (pl.count + '곡') : '플레이리스트', function () { window.App.pushView('playlist', { source: 'tidal', rawId: pl.rawId, item: pl }); });
          });
        }
      });
    }
    var recTracks = (data.recommendedTracks && data.recommendedTracks.length) ? data.recommendedTracks : data.tracks;
    if (recTracks && recTracks.length) {
      descs.push({ title: '내 TIDAL 추천 곡', count: recTracks.length, canPair: false, makeNodes: function () { return makeGroupedTrackColumns(recTracks, 'TIDAL'); } });
    }
    if (data.recommendedAlbums && data.recommendedAlbums.length) {
      descs.push({
        title: '좋아할 만한 앨범',
        count: data.recommendedAlbums.length,
        canPair: data.recommendedAlbums.length <= 5,
        makeNodes: function () {
          return data.recommendedAlbums.slice(0, 16).map(function (al) {
            return makeMediaCard(al, { kind: 'album', sub: al.artist, onOpen: function () { window.App.pushView('album', { source: 'tidal', rawId: al.rawId, item: al }); } });
          });
        },
        makeWideNodes: function () {
          return data.recommendedAlbums.slice(0, 16).map(function (al) {
            return makeWideFeatureCard(al, { kind: 'album', sub: al.artist, onOpen: function () { window.App.pushView('album', { source: 'tidal', rawId: al.rawId, item: al }); } });
          });
        }
      });
    }
    if (data.recommendedPlaylists && data.recommendedPlaylists.length) {
      descs.push({
        title: '좋아할 만한 플레이리스트',
        count: data.recommendedPlaylists.length,
        canPair: data.recommendedPlaylists.length <= 5,
        makeNodes: function () {
          return data.recommendedPlaylists.slice(0, 16).map(function (pl) {
            return makeMediaCard(pl, { kind: 'playlist', sub: pl.count ? (pl.count + '곡') : (pl.desc || 'TIDAL'), onOpen: function () { window.App.pushView('playlist', { source: 'tidal', rawId: pl.rawId, item: pl }); } });
          });
        },
        makeWideNodes: function () {
          return data.recommendedPlaylists.slice(0, 16).map(function (pl) {
            return makeWideFeatureCard(pl, { kind: 'playlist', sub: pl.count ? (pl.count + '곡') : (pl.desc || 'TIDAL'), onOpen: function () { window.App.pushView('playlist', { source: 'tidal', rawId: pl.rawId, item: pl }); } });
          });
        }
      });
    }
    if (data.albums && data.albums.length) {
      descs.push({
        title: '앨범',
        count: data.albums.length,
        canPair: data.albums.length <= 5,
        makeNodes: function () {
          return data.albums.slice(0, 16).map(function (al) {
            return makeMediaCard(al, { kind: 'album', sub: al.artist, onOpen: function () { window.App.pushView('album', { source: 'tidal', rawId: al.rawId, item: al }); } });
          });
        },
        makeWideNodes: function () {
          return data.albums.slice(0, 16).map(function (al) {
            return makeWideFeatureCard(al, { kind: 'album', sub: al.artist, onOpen: function () { window.App.pushView('album', { source: 'tidal', rawId: al.rawId, item: al }); } });
          });
        }
      });
    }
    if (window.Bridge.prefs.homeArtists !== false && data.artists && data.artists.length) {
      descs.push({
        title: '아티스트',
        count: data.artists.length,
        canPair: false,
        makeNodes: function () {
          return data.artists.slice(0, 16).map(function (ar) {
            return makeMediaCard(ar, { kind: 'artist', sub: '아티스트', onOpen: function () { window.App.pushView('artist', { source: 'tidal', rawId: ar.rawId, name: ar.name, item: ar }); } });
          });
        }
      });
    }
    if (!descs.length) {
      body.innerHTML = '<div class="empty-card"><div class="empty-ico">' + window.Icons.svg('tidal') + '</div>'
        + '<div class="empty-title">TIDAL 홈 항목이 아직 없어요.</div>'
        + '<div class="empty-sub">검색에서 음악을 찾아 재생하거나 보관함에 추가해 보세요.</div></div>';
      return;
    }
    appendAdaptiveShelves(body, descs);
  }

  function renderTidalHome(body) {
    if (!window.Tidal || !window.Tidal.isConnected()) {
      body.innerHTML = '<div class="empty-card"><div class="empty-ico" style="color:#00c4cc">' + window.Icons.svg('tidal') + '</div>'
        + '<div class="empty-title">TIDAL 계정을 연결하면 Hi-Res 음악과 보관함이 여기에 표시돼요.</div>'
        + '<button id="go-td-cfg" class="btn btn-primary" style="margin-top:6px">TIDAL 연결</button></div>';
      body.querySelector('#go-td-cfg').onclick = function () { window.App.pushView('settings_sub', { key: 'tidal' }); };
      return;
    }
    body.innerHTML = '<div style="padding:20px;color:var(--fg-2)">불러오는 중…</div>';
    window.Tidal.getHome().then(function (data) {
      if (!document.body.contains(body)) return;
      paintTidalHome(body, data);
    }).catch(function (e) {
      if (document.body.contains(body)) {
        body.innerHTML = '<div class="empty-card"><div class="empty-title">불러오지 못했어요</div><div class="empty-sub">' + esc(e && e.message) + '</div></div>';
      }
    });
  }

  function renderYtmHome(body) {
    var cached = window.YouTubeMusic.getCachedHome && window.YouTubeMusic.getCachedHome();
    if (cached) paintYtmHome(body, cached);
    else body.innerHTML = '<div style="padding:20px;color:var(--fg-2)">불러오는 중…</div>';
    window.YouTubeMusic.getHome().then(function (data) {
      if (!document.body.contains(body)) return;
      paintYtmHome(body, data);
    }).catch(function (e) {
      if (!cached && document.body.contains(body)) {
        body.innerHTML = '<div class="empty-card"><div class="empty-title">불러오지 못했어요</div><div class="empty-sub">' + esc(e.message) + '</div></div>';
      }
    });
  }

  // =========================================================================
  // 2. EXPLORE, LIBRARY, SEARCH, DETAIL & RECAP
  // =========================================================================
  var spExploreGenre = 'foryou';
  var tdExploreGenre = 'Top Hits';
  function renderExplore(container) {
    var src = window.Bridge.prefs.source || 'local';
    container.innerHTML = '';
    var wrap = document.createElement('div'); wrap.className = 'page-enter';
    var body = document.createElement('div'); wrap.appendChild(body); container.appendChild(wrap);
    if (src === 'local') {
      var hires = window.LocalMusic.tracks.filter(function (t) { return window.DSP.evaluateHiRes(t).tier !== 'none'; });
      if (hires.length) body.appendChild(makeRailSection('Hi-Res · 무손실 음원', makeGroupedTrackColumns(hires, 'Hi-Res 무손실')));
      if (window.LocalMusic.albums.length) {
        body.appendChild(makeRailSection('추천 앨범', window.LocalMusic.albums.slice(0, 14).map(function (al) {
          return makeMediaCard(al, { kind: 'album', sub: al.artist, onOpen: function () { window.App.pushView('album', { source: 'local', item: al }); } });
        })));
      }
    } else if (src === 'spotify') {
      if (!window.Spotify.isConnected()) { renderSpotifyHome(body); return; }
      var chips = document.createElement('div'); chips.className = 'chip-row';
      (window.Spotify.EXPLORE_GENRES || []).forEach(function (g) {
        var b = document.createElement('button');
        b.className = 'chip' + (spExploreGenre === g.id ? ' is-active' : '');
        b.textContent = g.label;
        b.onclick = function () { spExploreGenre = g.id; renderExplore(container); };
        chips.appendChild(b);
      });
      body.appendChild(chips);
      var expBody = document.createElement('div');
      expBody.innerHTML = '<div style="padding:20px;color:var(--fg-2)">불러오는 중…</div>';
      body.appendChild(expBody);
      window.Spotify.getExplore(spExploreGenre).then(function (d) {
        if (!document.body.contains(expBody)) return;
        expBody.innerHTML = '';
        if (d.tracks && d.tracks.length) {
          expBody.appendChild(makeRailSection('나를 위한 추천 곡', makeGroupedTrackColumns(d.tracks, '탐색 추천')));
        }
        if (d.becauseAlbums && d.becauseAlbums.length && d.becauseArtist) {
          expBody.appendChild(makeRailSection(d.becauseArtist + '의 앨범 및 싱글', d.becauseAlbums.map(function (al) {
            return makeMediaCard(al, { kind: 'album', sub: al.year ? String(al.year) : al.artist, onOpen: function () { window.App.pushView('album', { source: 'spotify', rawId: al.rawId, item: al }); } });
          })));
        }
        if (d.newReleases && d.newReleases.length) {
          expBody.appendChild(makeRailSection('발견한 앨범', d.newReleases.map(function (al) {
            return makeMediaCard(al, { kind: 'album', sub: al.artist, onOpen: function () { window.App.pushView('album', { source: 'spotify', rawId: al.rawId, item: al }); } });
          })));
        }
        if (!expBody.children.length) {
          expBody.innerHTML = '<div class="empty-card"><div class="empty-title">탐색 항목을 불러오지 못했어요.</div></div>';
        }
      });
    } else if (src === 'tidal') {
      if (!window.Tidal || !window.Tidal.isConnected()) { renderTidalHome(body); return; }
      var tdGenres = [
        { id: 'Top Hits', label: '인기 차트' }, { id: 'K-Pop', label: 'K-Pop' },
        { id: 'HiRes FLAC', label: 'Hi-Res' }, { id: 'Jazz', label: '재즈' },
        { id: 'Classical', label: '클래식' }, { id: 'Electronic', label: '일렉트로닉' },
        { id: 'Hip-Hop', label: '힙합' }, { id: 'Rock', label: '록' }
      ];
      var tdChips = document.createElement('div'); tdChips.className = 'chip-row';
      tdGenres.forEach(function (g) {
        var b = document.createElement('button');
        b.className = 'chip' + (tdExploreGenre === g.id ? ' is-active' : '');
        b.textContent = g.label;
        b.onclick = function () { tdExploreGenre = g.id; renderExplore(container); };
        tdChips.appendChild(b);
      });
      body.appendChild(tdChips);
      var tdExpBody = document.createElement('div');
      tdExpBody.innerHTML = '<div style="padding:20px;color:var(--fg-2)">불러오는 중…</div>';
      body.appendChild(tdExpBody);
      window.Tidal.search(tdExploreGenre).then(function (d) {
        if (!document.body.contains(tdExpBody)) return;
        tdExpBody.innerHTML = '';
        if (d.tracks && d.tracks.length) {
          tdExpBody.appendChild(makeRailSection('TIDAL 추천 곡', makeGroupedTrackColumns(d.tracks, 'TIDAL 탐색')));
        }
        if (d.albums && d.albums.length) {
          tdExpBody.appendChild(makeRailSection('발견한 앨범', d.albums.map(function (al) {
            return makeMediaCard(al, { kind: 'album', sub: al.artist, onOpen: function () { window.App.pushView('album', { source: 'tidal', rawId: al.rawId, item: al }); } });
          })));
        }
        if (d.playlists && d.playlists.length) {
          tdExpBody.appendChild(makeRailSection('플레이리스트', d.playlists.map(function (pl) {
            return makeMediaCard(pl, { kind: 'playlist', sub: pl.count ? (pl.count + '곡') : '', onOpen: function () { window.App.pushView('playlist', { source: 'tidal', rawId: pl.rawId, item: pl }); } });
          })));
        }
        if (!tdExpBody.children.length) {
          tdExpBody.innerHTML = '<div class="empty-card"><div class="empty-title">탐색 항목을 불러오지 못했어요.</div></div>';
        }
      }).catch(function () {
        if (document.body.contains(tdExpBody)) {
          tdExpBody.innerHTML = '<div class="empty-card"><div class="empty-title">탐색 항목을 불러오지 못했어요.</div></div>';
        }
      });
    } else {
      body.innerHTML = '<div style="padding:20px;color:var(--fg-2)">불러오는 중…</div>';
      window.YouTubeMusic.getExplore().then(function (d) {
        if (!document.body.contains(body)) return;
        body.innerHTML = '';
        var shelves = (d && d.shelves) || [];
        if (!shelves.length) {
          body.innerHTML = '<div class="empty-card"><div class="empty-title">탐색 항목을 불러오지 못했어요.</div></div>';
          return;
        }
        var expDescs = (d.shelves || []).map(function (sh) {
          return {
            title: sh.title,
            count: sh.items.length,
            canPair: sh.items.length <= 5,
            makeNodes: function () { return sh.items.map(function (it, i) { return makeMediaCard(it, { kind: it.kind, onOpen: function () { openYtmOrSpItem(it, sh.items, i); } }); }); },
            makeWideNodes: function () { return sh.items.map(function (it, i) { return makeWideFeatureCard(it, { kind: it.kind, onOpen: function () { openYtmOrSpItem(it, sh.items, i); } }); }); }
          };
        });
        appendAdaptiveShelves(body, expDescs);
      }).catch(function () {
        if (document.body.contains(body)) {
          body.innerHTML = '<div class="empty-card"><div class="empty-title">탐색 항목을 불러오지 못했어요.</div></div>';
        }
      });
    }
  }

  var libFilter = 'albums';
  var libSort = 'default';
  var selectedArtistKey = '';
  var songSortCol = 'title';
  var songSortAsc = true;

  function matchQuery(q, fields) {
    var s = String(q || '').trim().toLowerCase();
    if (!s) return true;
    for (var i = 0; i < fields.length; i++) {
      if (String(fields[i] || '').toLowerCase().indexOf(s) >= 0) return true;
    }
    return false;
  }

  function sortLibArr(arr) {
    var cp = arr.slice();
    if (libSort === 'title') cp.sort(function (a, b) { return String(a.title || a.name || '').localeCompare(String(b.title || b.name || ''), 'ko'); });
    else if (libSort === 'artist') cp.sort(function (a, b) { return String(a.artist || a.name || '').localeCompare(String(b.artist || b.name || ''), 'ko'); });
    return cp;
  }

  function updateLibHeader(title, q, matchCount) {
    if (!window.App || !window.App.setPageHeader) return;
    var s = String(q || '').trim();
    if (!s) {
      window.App.setPageHeader(title, '');
    } else {
      window.App.setPageHeader(title, "'" + s + "' 검색 결과 표시 중 · " + (matchCount > 0 ? (matchCount + '개') : '항목 없음'));
    }
  }

  function makeLibEmptyState(src, q) {
    var s = String(q || '').trim();
    var box = document.createElement('div');
    box.className = 'empty-card';
    box.style.margin = '48px auto';
    box.style.maxWidth = '420px';
    box.style.textAlign = 'center';
    box.style.padding = '40px 28px';
    box.innerHTML = '<div style="width:52px;height:52px;margin:0 auto 14px;border-radius:14px;background:var(--placeholder);display:grid;place-items:center;color:var(--fg-2)">' + window.Icons.svg('music') + '</div>'
      + '<div class="empty-title" style="font-size:18px;font-weight:800;margin-bottom:6px">' + (s ? '일치하는 항목 없음' : '보관함에 음악 추가') + '</div>'
      + '<div style="font-size:13px;color:var(--fg-2);margin-bottom:18px">' + (s ? ("'" + esc(s) + "'에 대한 검색 결과가 없어요.") : (src === 'local' ? '음악 폴더를 추가하거나 오디오 파일을 창에 끌어다 놓아 보세요.' : '홈 및 탐색에서 좋아하는 음악을 둘러보세요.')) + '</div>';
    var cta = document.createElement('button');
    cta.className = 'btn btn-primary';
    cta.textContent = src === 'local' && !s ? '음악 폴더 추가' : (s ? '검색 지우기' : '홈 둘러보기');
    cta.onclick = function () {
      if (src === 'local' && !s) addLocalFolderAndScan().then(function () { window.App.renderCurrent(); });
      else if (s) {
        var inp = document.getElementById('global-search-input');
        if (inp) { inp.value = ''; inp.dispatchEvent(new Event('input')); }
      } else {
        window.App.navigate('home');
      }
    };
    box.appendChild(cta);
    return box;
  }

  function getActiveLibraryData() {
    var src = window.Bridge.prefs.source || 'local';
    if (src === 'local') {
      return Promise.resolve({
        source: 'local',
        tracks: window.LocalMusic.tracks || [],
        albums: window.LocalMusic.albums || [],
        recentAlbums: window.LocalMusic.recentlyAddedAlbums || window.LocalMusic.albums || [],
        artists: window.LocalMusic.artists || [],
        playlists: []
      });
    }
    if (src === 'spotify') {
      if (!window.Spotify.isConnected()) return Promise.resolve({ source: 'spotify', disconnected: true, tracks: [], albums: [], recentAlbums: [], artists: [], playlists: [] });
      return window.Spotify.getLibrary().then(function (lib) {
        if (window.Player && window.Player.syncLikedIds && lib.liked) window.Player.syncLikedIds(lib.liked);
        return {
          source: 'spotify',
          tracks: lib.liked || [],
          albums: lib.albums || [],
          recentAlbums: lib.albums || [],
          artists: lib.artists || [],
          playlists: lib.playlists || []
        };
      });
    }
    if (src === 'tidal') {
      if (!window.Tidal || !window.Tidal.isConnected()) return Promise.resolve({ source: 'tidal', disconnected: true, tracks: [], albums: [], recentAlbums: [], artists: [], playlists: [] });
      return window.Tidal.getLibrary().then(function (lib) {
        if (window.Player && window.Player.syncLikedIds && lib.tracks) window.Player.syncLikedIds(lib.tracks);
        return {
          source: 'tidal',
          tracks: lib.tracks || [],
          albums: lib.albums || [],
          recentAlbums: lib.albums || [],
          artists: lib.artists || [],
          playlists: lib.playlists || []
        };
      });
    }
    if (!window.YouTubeMusic.isSignedIn()) return Promise.resolve({ source: 'ytm', disconnected: true, tracks: [], albums: [], recentAlbums: [], artists: [], playlists: [] });
    return window.YouTubeMusic.getLibrary().then(function (lib) {
      if (window.Player && window.Player.syncLikedIds && lib.liked) window.Player.syncLikedIds(lib.liked);
      return {
        source: 'ytm',
        tracks: lib.liked || [],
        albums: lib.albums || [],
        recentAlbums: lib.albums || [],
        artists: lib.artists || [],
        playlists: lib.playlists || []
      };
    });
  }

  function makeMosaicArtNode(pl) {
    var box = document.createElement('div');
    box.className = 'm-art-box';
    var tracks = pl.tracks || [];
    var arts = [];
    for (var i = 0; i < tracks.length && arts.length < 4; i++) {
      if (tracks[i] && tracks[i].art && arts.indexOf(tracks[i].art) < 0) arts.push(tracks[i].art);
    }
    if (arts.length >= 2) {
      var mos = document.createElement('div');
      mos.className = 'pl-mosaic';
      for (var j = 0; j < 4; j++) {
        if (arts[j]) {
          var img = document.createElement('img'); img.decoding = 'async'; img.src = arts[j]; mos.appendChild(img);
        } else {
          var ph = document.createElement('div'); ph.className = 'pl-mosaic-cell'; ph.innerHTML = window.Icons.svg('music'); mos.appendChild(ph);
        }
      }
      box.appendChild(mos);
    } else if (pl.art || arts[0]) {
      box.innerHTML = '<img class="m-art-img" decoding="async" src="' + esc(pl.art || arts[0]) + '">';
    } else {
      box.innerHTML = '<div class="m-art-ph">' + window.Icons.svg('unified') + '</div>';
    }
    return box;
  }

  function openSortMenu(anchor, tab) {
    window.Glass.menu(anchor, [
      { icon: 'clock', label: '기본 / 최근 추가순', checkable: true, checked: libSort === 'default', onClick: function () { libSort = 'default'; window.App.renderCurrent(); } },
      { icon: 'music', label: '제목순 (가나다)', checkable: true, checked: libSort === 'title', onClick: function () { libSort = 'title'; window.App.renderCurrent(); } },
      { icon: 'artist', label: '아티스트순', checkable: true, checked: libSort === 'artist', onClick: function () { libSort = 'artist'; window.App.renderCurrent(); } }
    ]);
  }

  function renderRecent(container, q) {
    container.innerHTML = '<div style="padding:24px;color:var(--fg-2)">불러오는 중…</div>';
    getActiveLibraryData().then(function (data) {
      container.innerHTML = '';
      var wrap = document.createElement('div'); wrap.className = 'page-enter';
      if (data.disconnected) {
        updateLibHeader('최근 추가된 항목', q, 0);
        if (data.source === 'spotify') renderSpotifyHome(wrap);
        else if (data.source === 'tidal') renderTidalHome(wrap);
        else renderYtmHome(wrap);
        container.appendChild(wrap);
        return;
      }
      var list = (data.recentAlbums || []).filter(function (al) { return matchQuery(q, [al.title, al.name, al.artist]); });
      if (libSort !== 'default') list = sortLibArr(list);
      updateLibHeader('최근 추가된 항목', q, list.length);
      if (!list.length) {
        wrap.appendChild(makeLibEmptyState(data.source, q));
        container.appendChild(wrap);
        return;
      }
      var grid = document.createElement('div'); grid.className = 'card-grid';
      list.forEach(function (al) {
        grid.appendChild(makeMediaCard(al, {
          kind: 'album',
          sub: al.artist || '',
          onOpen: function () {
            if (data.source === 'local') window.App.pushView('album', { source: 'local', item: al, name: al.name || al.title });
            else window.App.pushView('album', { source: data.source, rawId: al.rawId || al.id, item: al, name: al.name || al.title });
          }
        }));
      });
      wrap.appendChild(grid);
      container.appendChild(wrap);
    });
  }

  function renderAlbumsView(container, q) {
    container.innerHTML = '<div style="padding:24px;color:var(--fg-2)">불러오는 중…</div>';
    getActiveLibraryData().then(function (data) {
      container.innerHTML = '';
      var wrap = document.createElement('div'); wrap.className = 'page-enter';
      if (data.disconnected) {
        updateLibHeader('앨범', q, 0);
        if (data.source === 'spotify') renderSpotifyHome(wrap);
        else if (data.source === 'tidal') renderTidalHome(wrap);
        else renderYtmHome(wrap);
        container.appendChild(wrap);
        return;
      }
      var list = sortLibArr((data.albums || []).filter(function (al) { return matchQuery(q, [al.title, al.name, al.artist]); }));
      updateLibHeader('앨범', q, list.length);
      if (!list.length) {
        wrap.appendChild(makeLibEmptyState(data.source, q));
        container.appendChild(wrap);
        return;
      }
      var grid = document.createElement('div'); grid.className = 'card-grid';
      list.forEach(function (al) {
        grid.appendChild(makeMediaCard(al, {
          kind: 'album',
          sub: al.artist || '',
          onOpen: function () {
            if (data.source === 'local') window.App.pushView('album', { source: 'local', item: al, name: al.name || al.title });
            else window.App.pushView('album', { source: data.source, rawId: al.rawId || al.id, item: al, name: al.name || al.title });
          }
        }));
      });
      wrap.appendChild(grid);
      container.appendChild(wrap);
    });
  }

  function renderArtistsSplit(container, q) {
    container.innerHTML = '<div style="padding:24px;color:var(--fg-2)">불러오는 중…</div>';
    getActiveLibraryData().then(function (data) {
      container.innerHTML = '';
      var wrap = document.createElement('div'); wrap.className = 'page-enter';
      if (data.disconnected) {
        updateLibHeader('아티스트', q, 0);
        if (data.source === 'spotify') renderSpotifyHome(wrap);
        else if (data.source === 'tidal') renderTidalHome(wrap);
        else renderYtmHome(wrap);
        container.appendChild(wrap);
        return;
      }
      var list = sortLibArr((data.artists || []).filter(function (ar) { return matchQuery(q, [ar.name, ar.title]); }));
      updateLibHeader('아티스트', q, list.length);
      if (!list.length) {
        wrap.appendChild(makeLibEmptyState(data.source, q));
        container.appendChild(wrap);
        return;
      }

      var split = document.createElement('div'); split.className = 'artists-split';
      var left = document.createElement('div'); left.className = 'artists-list-col';
      var right = document.createElement('div'); right.className = 'artists-detail-col';
      left.innerHTML = '<div class="artists-sub-hdr">' + window.Icons.svg('artist') + '<span>모든 아티스트 · ' + list.length + '명</span></div>';

      var selected = list.find(function (a) { return (a.id || a.rawId || a.name) === selectedArtistKey; }) || list[0];
      selectedArtistKey = selected.id || selected.rawId || selected.name;

      function paintArtistPane(ar) {
        right.innerHTML = '';
        if (data.source === 'local') {
          var trs = ar.tracks || [];
          var head = document.createElement('div'); head.className = 'artists-detail-head';
          head.innerHTML = '<div><h2 class="adh-title">' + esc(ar.name) + '</h2>'
            + '<div class="adh-sub">' + (ar.albums ? ar.albums.length + '개 앨범 · ' : '') + trs.length + '곡</div></div>'
            + '<div class="adh-actions">'
            + '<button id="as-play" class="btn btn-primary">' + window.Icons.svg('play') + '재생</button>'
            + '<button id="as-shuf" class="btn btn-soft">' + window.Icons.svg('shuffle') + '셔플</button>'
            + '</div>';
          right.appendChild(head);
          head.querySelector('#as-play').onclick = function () { if (trs.length) window.Player.playQueue(trs, 0, ar.name); };
          head.querySelector('#as-shuf').onclick = function () { if (trs.length) { window.Bridge.prefs.shuffle = true; window.Player.playQueue(trs, Math.floor(Math.random() * trs.length), ar.name); } };

          if (ar.albums && ar.albums.length) {
            var ag = document.createElement('div'); ag.className = 'card-grid'; ag.style.marginBottom = '18px';
            ar.albums.forEach(function (al) {
              ag.appendChild(makeMediaCard(al, { kind: 'album', sub: al.year || '', onOpen: function () { window.App.pushView('album', { source: 'local', item: al, name: al.name || al.title }); } }));
            });
            right.appendChild(ag);
          }
          trs.forEach(function (t, i) { right.appendChild(makeTrackRow(t, i, trs, ar.name, { numbered: true })); });
        } else {
          renderArtistDetail(right, { source: data.source, rawId: ar.rawId || ar.id, name: ar.name, item: ar });
        }
      }

      list.forEach(function (ar) {
        var key = ar.id || ar.rawId || ar.name;
        var row = document.createElement('button');
        row.type = 'button';
        row.className = 'artist-list-row' + (key === selectedArtistKey ? ' is-active' : '');
        row.innerHTML = '<div class="alr-av">' + (ar.art ? '<img loading="lazy" src="' + esc(ar.art) + '">' : window.Icons.svg('artist')) + '</div>'
          + '<span class="alr-name">' + esc(ar.name) + '</span>'
          + (ar.tracks ? '<span class="alr-sub">' + ar.tracks.length + '</span>' : '');
        row.onclick = function () {
          selectedArtistKey = key;
          left.querySelectorAll('.artist-list-row').forEach(function (n) { n.classList.remove('is-active'); });
          row.classList.add('is-active');
          paintArtistPane(ar);
        };
        left.appendChild(row);
      });

      paintArtistPane(selected);
      split.appendChild(left);
      split.appendChild(right);
      wrap.appendChild(split);
      container.appendChild(wrap);
    });
  }

  function renderSongsTable(container, q) {
    container.innerHTML = '<div style="padding:24px;color:var(--fg-2)">불러오는 중…</div>';
    getActiveLibraryData().then(function (data) {
      container.innerHTML = '';
      var wrap = document.createElement('div'); wrap.className = 'page-enter';
      if (data.disconnected) {
        updateLibHeader('노래', q, 0);
        if (data.source === 'spotify') renderSpotifyHome(wrap);
        else if (data.source === 'tidal') renderTidalHome(wrap);
        else renderYtmHome(wrap);
        container.appendChild(wrap);
        return;
      }
      var list = (data.tracks || []).filter(function (t) { return matchQuery(q, [t.title, t.artist, t.album, t.genre]); });
      updateLibHeader('노래', q, list.length);
      if (!list.length) {
        wrap.appendChild(makeLibEmptyState(data.source, q));
        container.appendChild(wrap);
        return;
      }

      list = list.slice().sort(function (a, b) {
        var av = songSortCol === 'duration' ? Number(a.duration || 0) : String(a[songSortCol] || '');
        var bv = songSortCol === 'duration' ? Number(b.duration || 0) : String(b[songSortCol] || '');
        var cmp = typeof av === 'number' ? (av - bv) : av.localeCompare(bv, 'ko');
        return songSortAsc ? cmp : -cmp;
      });

      var cols = [
        { k: 'title', label: '제목', cls: '' },
        { k: 'duration', label: '시간', cls: '' },
        { k: 'artist', label: '아티스트', cls: '' },
        { k: 'album', label: '앨범', cls: 'st-col-album' },
        { k: 'genre', label: '장르', cls: 'st-col-genre' },
        { k: 'source', label: '출처', cls: 'st-col-src' }
      ];
      var tbl = document.createElement('table'); tbl.className = 'songs-table';
      var thead = document.createElement('thead');
      var trH = document.createElement('tr');
      cols.forEach(function (c) {
        var th = document.createElement('th');
        th.className = (c.cls ? c.cls + ' ' : '') + (songSortCol === c.k ? 'is-sorted' : '');
        th.innerHTML = c.label + (songSortCol === c.k ? (songSortAsc ? ' ▲' : ' ▼') : '');
        th.onclick = function () {
          if (songSortCol === c.k) songSortAsc = !songSortAsc;
          else { songSortCol = c.k; songSortAsc = true; }
          renderSongsTable(container, q);
        };
        trH.appendChild(th);
      });
      thead.appendChild(trH);
      tbl.appendChild(thead);

      var tbody = document.createElement('tbody');
      var frag = document.createDocumentFragment();
      var curId = window.Player.currentTrack && window.Player.currentTrack.id;
      list.forEach(function (t, i) {
        var tr = document.createElement('tr');
        var isCur = window.Player.isCurrentTrack ? window.Player.isCurrentTrack(t) : (t.id === curId);
        tr.className = 'st-row' + (isCur ? (' is-playing' + (window.Player.isPlaying ? '' : ' is-paused')) : '');
        tr.dataset.trackId = t.id || '';
        tr.dataset.trackUri = t.uri || '';
        tr.dataset.rawId = t.rawId || '';
        var srcName = t.source === 'spotify' ? 'Spotify' : (t.source === 'ytm' ? 'YouTube Music' : (t.source === 'tidal' ? 'TIDAL' : '내 기기'));
        tr.innerHTML = '<td><div class="st-title-cell"><div class="st-thumb' + window.Motion.wideCls(t.art) + '">'
          + (t.art ? '<img loading="lazy" decoding="async" src="' + esc(t.art) + '">' : window.Icons.svg('music'))
          + '<span class="t-art-eq" aria-hidden="true"><span class="t-eq"><i></i><i></i><i></i><i></i></span></span>'
          + '</div><span class="st-title-txt">' + esc(t.title) + '</span></div></td>'
          + '<td style="color:var(--fg-2);font-variant-numeric:tabular-nums">' + (t.duration > 0 ? window.Bridge.fmtTime(t.duration) : '—') + '</td>'
          + '<td>' + esc(t.artist || '—') + '</td>'
          + '<td class="st-col-album">' + esc(t.album || '—') + '</td>'
          + '<td class="st-col-genre">' + esc(t.genre || '—') + '</td>'
          + '<td class="st-col-src">' + window.Unified.badgeHtml(t.source) + ' <span style="font-size:11.5px;color:var(--fg-2)">' + srcName + '</span></td>';
        tr.addEventListener('click', function () { window.Player.playQueue(list, i, '노래'); });
        tr.addEventListener('contextmenu', function (e) { e.preventDefault(); window.Player.openTrackMenu({ x: e.clientX, y: e.clientY }, t); });
        frag.appendChild(tr);
      });
      tbody.appendChild(frag);
      tbl.appendChild(tbody);
      wrap.appendChild(tbl);
      container.appendChild(wrap);
    });
  }

  function renderLikedView(container, q) {
    container.innerHTML = '<div style="padding:24px;color:var(--fg-2)">불러오는 중…</div>';
    getActiveLibraryData().then(function (data) {
      var loadFallback = Promise.resolve(data.tracks || []);
      if (!data.disconnected && data.source === 'ytm' && !(data.tracks && data.tracks.length) && window.YouTubeMusic.getAlbumOrPlaylist) {
        loadFallback = window.YouTubeMusic.getAlbumOrPlaylist('VLLM', { title: '좋아요 표시한 곡' }).then(function (pl) {
          return (pl && pl.tracks) || [];
        }).catch(function () { return []; });
      }
      return loadFallback.then(function (baseTracks) {
        if (!document.body.contains(container)) return;
        container.innerHTML = '';
        var wrap = document.createElement('div'); wrap.className = 'page-enter';
        if (data.disconnected) {
          updateLibHeader('좋아요 표시한 곡', q, 0);
          if (data.source === 'spotify') renderSpotifyHome(wrap);
          else if (data.source === 'tidal') renderTidalHome(wrap);
          else renderYtmHome(wrap);
          container.appendChild(wrap);
          return;
        }
        var pool = [];
        var seen = new Set();
        var isUnliked = function (id) { return window.Player && window.Player.isUnlikedInSession && window.Player.isUnlikedInSession(id); };
        var pushTrack = function (t) {
          if (!t || !t.id || seen.has(t.id) || isUnliked(t.id)) return;
          seen.add(t.id);
          pool.push(t);
        };
        if (data.source === 'local') {
          var localById = Object.create(null);
          (data.tracks || []).forEach(function (lt) { if (lt && lt.id) localById[lt.id] = lt; });
          (window.Player && window.Player.getLikedTracks ? window.Player.getLikedTracks('local') : []).forEach(function (lt) {
            pushTrack(localById[lt.id] || lt);
          });
        } else {
          (window.Player && window.Player.getLikedTracks ? window.Player.getLikedTracks(data.source) : []).forEach(pushTrack);
          baseTracks.forEach(pushTrack);
          if (window.Player && window.Player.syncLikedIds) window.Player.syncLikedIds(baseTracks);
        }

        var list = sortLibArr(pool.filter(function (t) { return matchQuery(q, [t.title, t.artist, t.album]); }));
        updateLibHeader('좋아요 표시한 곡', q, list.length);

        var srcLabel = data.source === 'spotify' ? 'Spotify' : (data.source === 'ytm' ? 'YouTube Music' : (data.source === 'tidal' ? 'TIDAL' : '내 기기 음악'));
        var hero = document.createElement('div');
        hero.className = 'detail-center-hero';
        hero.innerHTML = '<div class="detail-center-art" style="display:grid;place-items:center;background:linear-gradient(135deg,var(--accent),color-mix(in srgb,var(--accent) 45%,#000));color:#fff">'
          + '<span style="width:74px;height:74px;display:inline-flex">' + window.Icons.svg('heartFill') + '</span></div>'
          + '<h1 class="detail-center-title">좋아요 표시한 곡</h1>'
          + '<div class="detail-center-sub">' + esc(srcLabel + ' · ' + list.length + '곡') + '</div>'
          + (list.length ? '<div class="detail-pill-pair">'
            + '<button id="lk-play" class="detail-big-pill is-primary">' + window.Icons.svg('play') + '재생</button>'
            + '<button id="lk-shuf" class="detail-big-pill is-soft">' + window.Icons.svg('shuffle') + '셔플</button>'
            + '</div>' : '');
        wrap.appendChild(hero);
        if (list.length) {
          hero.querySelector('#lk-play').onclick = function () { window.Player.playQueue(list, 0, '좋아요 표시한 곡'); };
          hero.querySelector('#lk-shuf').onclick = function () { window.Bridge.prefs.shuffle = true; window.Player.playQueue(list, Math.floor(Math.random() * list.length), '좋아요 표시한 곡'); };
          var frag = document.createDocumentFragment();
          list.forEach(function (t, i) { frag.appendChild(makeTrackRow(t, i, list, '좋아요 표시한 곡', { numbered: true, showSource: true })); });
          wrap.appendChild(frag);
        } else {
          var emp = document.createElement('div');
          emp.className = 'empty-card';
          emp.style.marginTop = '12px';
          emp.innerHTML = '<div class="empty-ico">' + window.Icons.svg('heart') + '</div>'
            + '<div class="empty-title">' + (q ? '일치하는 곡이 없어요' : '좋아요 표시한 곡이 아직 없어요') + '</div>'
            + '<div class="empty-sub">곡의 하트 버튼을 누르면 이곳에 모여 바로 재생할 수 있어요.</div>';
          wrap.appendChild(emp);
        }
        container.appendChild(wrap);
      });
    });
  }

  function renderPlaylistsGrid(container, q) {
    container.innerHTML = '<div style="padding:24px;color:var(--fg-2)">불러오는 중…</div>';
    getActiveLibraryData().then(function (data) {
      container.innerHTML = '';
      var wrap = document.createElement('div'); wrap.className = 'page-enter';

      var topAct = document.createElement('div');
      topAct.style.cssText = 'display:flex;align-items:center;justify-content:space-between;margin-bottom:14px';
      topAct.innerHTML = '<span style="font-size:13px;color:var(--fg-2)">공용 플레이리스트와 연동된 플레이리스트</span>'
        + '<button id="pl-mk-new" class="btn btn-soft">' + window.Icons.svg('plus') + '새 공용 플레이리스트</button>';
      wrap.appendChild(topAct);
      topAct.querySelector('#pl-mk-new').onclick = openCreateUnifiedSheet;

      var showLikedCard = matchQuery(q, ['좋아요 표시한 곡', '좋아요', 'liked']);
      var unified = sortLibArr((window.Unified.list || []).filter(function (pl) { return matchQuery(q, [pl.name, pl.desc]); }));
      var remotePls = sortLibArr((data.playlists || []).filter(function (pl) { return matchQuery(q, [pl.name, pl.title, pl.owner]); }));
      var total = (showLikedCard ? 1 : 0) + unified.length + remotePls.length;
      updateLibHeader('모든 플레이리스트', q, total);

      if (!total) {
        wrap.appendChild(makeLibEmptyState(data.source, q));
        container.appendChild(wrap);
        return;
      }

      var grid = document.createElement('div'); grid.className = 'card-grid';
      if (showLikedCard) {
        var lkCard = document.createElement('div'); lkCard.className = 'm-card';
        lkCard.innerHTML = '<div class="m-art-box"><div class="m-art-ph" style="background:linear-gradient(135deg,var(--accent),color-mix(in srgb,var(--accent) 45%,#000));color:#fff">'
          + window.Icons.svg('heartFill') + '</div></div>'
          + '<div><div class="m-card-title">좋아요 표시한 곡</div><div class="m-card-sub">보관함 · 고정 목록</div></div>';
        lkCard.onclick = function () { window.App.navigate('liked'); };
        grid.appendChild(lkCard);
      }
      unified.forEach(function (pl) {
        var card = document.createElement('div'); card.className = 'm-card';
        card.appendChild(makeMosaicArtNode(pl));
        var meta = document.createElement('div');
        meta.innerHTML = '<div class="m-card-title">' + esc(pl.name) + '</div><div class="m-card-sub">공용 · ' + (pl.tracks ? pl.tracks.length : 0) + '곡</div>';
        card.appendChild(meta);
        card.onclick = function () { window.App.pushView('unified', { id: pl.id, name: pl.name }); };
        grid.appendChild(card);
      });
      remotePls.forEach(function (pl) {
        grid.appendChild(makeMediaCard(pl, {
          kind: 'playlist',
          sub: (pl.count ? pl.count + '곡' : (pl.owner || '')),
          onOpen: function () { window.App.pushView('playlist', { source: data.source, rawId: pl.rawId || pl.id, item: pl, name: pl.name || pl.title }); }
        }));
      });
      wrap.appendChild(grid);
      container.appendChild(wrap);
    });
  }

  function renderLibrary(container, initialFilter) {
    if (initialFilter === 'liked') return renderLikedView(container, '');
    if (initialFilter === 'artists') return renderArtistsSplit(container, '');
    if (initialFilter === 'tracks') return renderSongsTable(container, '');
    if (initialFilter === 'playlists' || initialFilter === 'unified') return renderPlaylistsGrid(container, '');
    return renderAlbumsView(container, '');
  }

  var searchReqSeq = 0;
  function renderSearch(container, query) {
    var reqId = ++searchReqSeq;
    container.innerHTML = '';
    var wrap = document.createElement('div'); wrap.className = 'page-enter';
    var q = String(query || '').trim();
    if (window.App && window.App.setPageHeader) window.App.setPageHeader(q ? ('"' + q + '"') : '검색', '');

    var sugBox = document.createElement('div');
    sugBox.className = 'search-suggest-row';
    wrap.appendChild(sugBox);

    var body = document.createElement('div'); wrap.appendChild(body); container.appendChild(wrap);

    if (!q) {
      var recents = window.Bridge.prefs.recentSearches || [];
      if (recents.length) {
        var rSec = document.createElement('section'); rSec.className = 'sec-block';
        rSec.innerHTML = '<div class="sec-head"><h2 class="sec-title">최근 검색어</h2><button class="chip" id="srch-clr-rec" style="color:var(--accent)">기록 지우기</button></div>';
        var r = document.createElement('div'); r.className = 'chip-row';
        recents.forEach(function (term) {
          var b = document.createElement('button'); b.className = 'chip'; b.textContent = term;
          b.onclick = function () { window.App.runSearch(term, false); }; r.appendChild(b);
        });
        rSec.appendChild(r);
        rSec.querySelector('#srch-clr-rec').onclick = function () { window.Bridge.prefs.recentSearches = []; window.Bridge.savePrefs(); renderSearch(container, ''); };
        body.appendChild(rSec);
      }

      // Recommended Search Chips (built from Spotify/YTM cached top artists + local artists + popular genres!)
      var recs = [];
      var seenRec = new Set();
      var addRec = function (s) {
        if (!s || seenRec.has(s.toLowerCase())) return;
        seenRec.add(s.toLowerCase()); recs.push(s);
      };
      var spHome = window.Spotify.getCachedHome && window.Spotify.getCachedHome();
      if (spHome && spHome.topArtists) spHome.topArtists.slice(0, 5).forEach(function (a) { addRec(a.name); });
      (window.LocalMusic.artists || []).slice(0, 4).forEach(function (a) { if (a.name && a.name !== '알 수 없는 아티스트') addRec(a.name); });
      ['K-Pop', 'J-Pop', 'Lo-Fi', 'City Pop', 'Acoustic', 'OST', 'Jazz', 'Classical'].forEach(addRec);

      var recSec = document.createElement('section'); recSec.className = 'sec-block';
      recSec.innerHTML = '<div class="sec-head"><h2 class="sec-title">추천 검색어</h2></div>';
      var rc = document.createElement('div'); rc.className = 'chip-row';
      recs.slice(0, 12).forEach(function (term) {
        var b = document.createElement('button'); b.className = 'chip';
        b.innerHTML = '<span style="display:inline-flex;align-items:center;gap:6px">' + window.Icons.svg('search') + esc(term) + '</span>';
        b.querySelector('svg').style.width = '14px'; b.querySelector('svg').style.height = '14px';
        b.onclick = function () { window.App.runSearch(term, false); };
        rc.appendChild(b);
      });
      recSec.appendChild(rc);
      body.appendChild(recSec);
      return;
    }

    var arr = window.Bridge.prefs.recentSearches || [];
    window.Bridge.prefs.recentSearches = [q].concat(arr.filter(function (x) { return x !== q; })).slice(0, 10);
    window.Bridge.savePrefs();

    // Instant live search suggestions (Local matches + YouTube Music InnerTube suggestions!)
    var localRes = window.LocalMusic.search(q);
    var paintSuggestions = function (list) {
      if (reqId !== searchReqSeq) return;
      var seen = new Set([q.toLowerCase()]);
      var merged = [];
      list.forEach(function (s) {
        var k = String(s || '').trim();
        if (k && !seen.has(k.toLowerCase())) { seen.add(k.toLowerCase()); merged.push(k); }
      });
      sugBox.innerHTML = '';
      if (!merged.length) return;
      merged.slice(0, 7).forEach(function (term) {
        var b = document.createElement('button'); b.className = 'chip';
        b.innerHTML = '<span style="display:inline-flex;align-items:center;gap:5px">' + window.Icons.svg('search') + esc(term) + '</span>';
        b.querySelector('svg').style.width = '13px'; b.querySelector('svg').style.height = '13px';
        b.onclick = function () { window.App.runSearch(term, false); };
        sugBox.appendChild(b);
      });
    };
    var localSugs = localRes.artists.map(function (a) { return a.name; }).concat(localRes.tracks.map(function (t) { return t.title; })).slice(0, 4);
    paintSuggestions(localSugs);
    window.YouTubeMusic.getSearchSuggestions(q).then(function (ytSugs) {
      paintSuggestions(ytSugs.concat(localSugs));
    });

    // Search active service (Spotify, YTM, or TIDAL) + Local Music cleanly, with loading & empty states
    var src = window.Bridge.prefs.source || 'local';
    var spP = (src === 'spotify' && window.Spotify.isConnected()) ? window.Spotify.search(q).catch(function () { return null; }) : Promise.resolve(null);
    var tdP = (src === 'tidal' && window.Tidal && window.Tidal.isConnected()) ? window.Tidal.search(q).catch(function () { return null; }) : Promise.resolve(null);
    var ytP = (src === 'ytm' || (src === 'spotify' && !window.Spotify.isConnected()) || (src === 'tidal' && (!window.Tidal || !window.Tidal.isConnected()))) ? window.YouTubeMusic.search(q).catch(function () { return null; }) : Promise.resolve(null);

    function paint(rem, done) {
      if (reqId !== searchReqSeq) return;
      body.innerHTML = '';
      var tracks = (rem && rem.tracks ? rem.tracks : []).concat(localRes.tracks);
      var albums = (rem && rem.albums ? rem.albums : []).concat(localRes.albums);
      var artists = (rem && rem.artists ? rem.artists : []).concat(localRes.artists);
      var playlists = (rem && rem.playlists ? rem.playlists : []);

      if (!tracks.length && !albums.length && !artists.length && !playlists.length) {
        body.innerHTML = '<div class="empty-card"><div class="empty-title">' + (done ? '일치하는 검색 결과가 없어요.' : '검색 중…') + '</div></div>';
        return;
      }
      if (tracks.length) {
        var s = document.createElement('section'); s.className = 'sec-block';
        s.innerHTML = '<div class="sec-head"><h2 class="sec-title">노래</h2></div>';
        tracks.slice(0, 18).forEach(function (t, i) { s.appendChild(makeTrackRow(t, i, tracks, q, { showSource: true })); });
        body.appendChild(s);
      }
      if (albums.length) body.appendChild(makeRailSection('앨범', albums.slice(0, 12).map(function (al) { return makeMediaCard(al, { kind: 'album', sub: al.artist, onOpen: function () { window.App.pushView('album', { source: al.source, rawId: al.rawId, item: al }); } }); })));
      if (artists.length) body.appendChild(makeRailSection('아티스트', artists.slice(0, 10).map(function (ar) { return makeMediaCard(ar, { kind: 'artist', onOpen: function () { window.App.pushView('artist', { source: ar.source, rawId: ar.rawId, item: ar, name: ar.name }); } }); })));
      if (playlists.length) body.appendChild(makeRailSection('플레이리스트', playlists.slice(0, 10).map(function (pl) { return makeMediaCard(pl, { kind: 'playlist', onOpen: function () { window.App.pushView('playlist', { source: pl.source, rawId: pl.rawId, item: pl }); } }); })));
    }

    paint(null, src === 'local');
    Promise.all([spP, ytP, tdP]).then(function (rs) {
      var sp = rs[0], yt = rs[1], td = rs[2];
      var merged = {
        tracks: ((sp && sp.tracks) || []).concat((td && td.tracks) || []).concat((yt && yt.tracks) || []),
        albums: ((sp && sp.albums) || []).concat((td && td.albums) || []).concat((yt && yt.albums) || []),
        artists: ((sp && sp.artists) || []).concat((td && td.artists) || []).concat((yt && yt.artists) || []),
        playlists: ((sp && sp.playlists) || []).concat((td && td.playlists) || []).concat((yt && yt.playlists) || [])
      };
      paint(merged, true);
    });
  }

  function renderUnifiedDetail(container, params) {
    var pl = window.Unified.get(params.id);
    if (!pl) { window.App.popView(); return; }
    container.innerHTML = '';
    var wrap = document.createElement('div'); wrap.className = 'page-enter';
    var art = pl.tracks[0] && pl.tracks[0].art;
    var c = { spotify: 0, ytm: 0, tidal: 0, local: 0 };
    pl.tracks.forEach(function (t) { c[t.source || 'local'] = (c[t.source || 'local'] || 0) + 1; });
    var parts = [];
    if (c.spotify) parts.push('Spotify ' + c.spotify);
    if (c.ytm) parts.push('YouTube Music ' + c.ytm);
    if (c.tidal) parts.push('TIDAL ' + c.tidal);
    if (c.local) parts.push('기기 ' + c.local);

    wrap.innerHTML = '<div class="detail-center-hero">'
      + '<div class="detail-center-art">' + (art ? '<img src="' + esc(art) + '">' : '<div class="m-art-ph">' + window.Icons.svg('unified') + '</div>') + '</div>'
      + '<h1 class="detail-center-title">' + esc(pl.name) + '</h1>'
      + '<div class="detail-center-sub">' + esc(parts.join(' · ') || '공용 플레이리스트') + '</div>'
      + '<div class="detail-pill-pair">'
      + '<button id="u-play" class="detail-big-pill is-primary">' + window.Icons.svg('play') + '재생</button>'
      + '<button id="u-shuf" class="detail-big-pill is-soft">' + window.Icons.svg('shuffle') + '셔플</button>'
      + '</div></div>';

    pl.tracks.forEach(function (t, i) {
      wrap.appendChild(makeTrackRow(t, i, pl.tracks, pl.name, {
        showSource: true, hideDur: true,
        onMore: function (anchor, trk, idx) {
          window.Glass.menu(anchor, [
            { icon: 'play', label: '바로 재생', onClick: function () { window.Player.playQueue(pl.tracks, idx, pl.name); } },
            { icon: 'edit', label: '플레이리스트 편집', onClick: function () { openRenameUnified(pl, container, params); } },
            { icon: 'trash', label: '플레이리스트에서 삭제', danger: true, onClick: function () { window.Unified.removeTrack(pl.id, idx); renderUnifiedDetail(container, params); } },
            '-',
            { icon: 'trash', label: '공용 플레이리스트 삭제', danger: true, onClick: function () { window.Unified.remove(pl.id); window.App.popView(); } }
          ]);
        }
      }));
    });
    var foot = document.createElement('div');
    foot.style.padding = '12px 10px'; foot.style.color = 'var(--fg-2)'; foot.style.fontSize = '13px';
    foot.textContent = pl.tracks.length + '곡';
    wrap.appendChild(foot);
    container.appendChild(wrap);
    wrap.querySelector('#u-play').onclick = function () { if (pl.tracks.length) window.Player.playQueue(pl.tracks, 0, pl.name); };
    wrap.querySelector('#u-shuf').onclick = function () { if (pl.tracks.length) { window.Bridge.prefs.shuffle = true; window.Player.playQueue(pl.tracks, Math.floor(Math.random() * pl.tracks.length), pl.name); } };
  }

  function stripEntityPrefix(id) {
    return String(id || '').replace(/^(sp|ytm|tidal)_(pl|album|artist):/, '').replace(/^tidal:(album|artist|playlist|track):/, '').trim();
  }

  function paintLoadError(container, title, msg, onRetry) {
    if (!document.body.contains(container)) return;
    container.innerHTML = '';
    var card = document.createElement('div');
    card.className = 'empty-card';
    card.innerHTML = '<div class="empty-ico">' + window.Icons.svg('music') + '</div>'
      + '<div class="empty-title">' + esc(title || '불러오지 못했어요') + '</div>'
      + (msg ? '<div class="empty-sub">' + esc(msg) + '</div>' : '')
      + '<div style="display:flex;gap:8px;justify-content:center;margin-top:8px">'
      + '<button id="dt-back-btn" class="btn btn-soft">뒤로 가기</button>'
      + '<button id="dt-retry-btn" class="btn btn-primary">다시 시도</button>'
      + '</div>';
    card.querySelector('#dt-back-btn').onclick = function () { if (window.App && window.App.goBack) window.App.goBack(); };
    card.querySelector('#dt-retry-btn').onclick = function () { if (typeof onRetry === 'function') onRetry(); };
    container.appendChild(card);
  }

  function renderAlbumDetail(container, params) {
    container.innerHTML = '<div style="padding:24px;color:var(--fg-2)">불러오는 중…</div>';
    var rid = stripEntityPrefix(params.rawId || params.browseId || params.id);
    var ctxNav = { view: 'album', params: Object.assign({}, params, { rawId: rid }) };
    var p = params.source === 'local' ? Promise.resolve(params.item || params.albumObj)
      : (params.source === 'spotify' ? window.Spotify.getAlbum(rid)
      : (params.source === 'tidal' ? window.Tidal.getAlbum(rid) : window.YouTubeMusic.getAlbumOrPlaylist(rid)));
    p.then(function (al) {
      if (!document.body.contains(container)) return;
      if (!al) { paintLoadError(container, '앨범을 찾을 수 없어요', '', function () { renderAlbumDetail(container, params); }); return; }
      if (window.App && window.App.setPageHeader) window.App.setPageHeader(al.title || al.name || '앨범', '');
      container.innerHTML = '';
      var wrap = document.createElement('div'); wrap.className = 'page-enter';
      wrap.innerHTML = '<div class="detail-center-hero">'
        + '<div class="detail-center-art">' + (al.art ? '<img src="' + esc(al.art) + '">' : '<div class="m-art-ph">' + window.Icons.svg('album') + '</div>') + '</div>'
        + '<h1 class="detail-center-title">' + esc(al.title || al.name) + '</h1>'
        + '<div class="detail-center-sub">' + esc(al.artist) + (al.year ? ' · ' + al.year : '') + '</div>'
        + '<div class="detail-pill-pair">'
        + '<button id="dt-play" class="detail-big-pill is-primary">' + window.Icons.svg('play') + '재생</button>'
        + '<button id="dt-shuf" class="detail-big-pill is-soft">' + window.Icons.svg('shuffle') + '셔플</button>'
        + '</div></div>';
      var tracks = al.tracks || [];
      tracks.forEach(function (t, i) { wrap.appendChild(makeTrackRow(t, i, tracks, al.title || al.name, { numbered: true, ctxNav: ctxNav })); });
      container.appendChild(wrap);
      wrap.querySelector('#dt-play').onclick = function () { if (tracks.length) window.Player.playQueue(tracks, 0, al.title || al.name, ctxNav); };
      wrap.querySelector('#dt-shuf').onclick = function () { if (tracks.length) { window.Bridge.prefs.shuffle = true; window.Player.playQueue(tracks, Math.floor(Math.random() * tracks.length), al.title || al.name, ctxNav); } };
    }).catch(function (err) {
      paintLoadError(container, '앨범을 불러오지 못했어요', (err && err.message) || '', function () { renderAlbumDetail(container, params); });
    });
  }

  function renderPlaylistDetail(container, params) {
    container.innerHTML = '<div style="padding:24px;color:var(--fg-2)">불러오는 중…</div>';
    var rid = stripEntityPrefix(params.rawId || params.browseId || params.id);
    var ctxNav = { view: 'playlist', params: Object.assign({}, params, { rawId: rid }) };
    if (!rid) {
      paintLoadError(container, '플레이리스트 ID가 올바르지 않아요', '', function () { renderPlaylistDetail(container, params); });
      return;
    }
    var fbMeta = { title: params.name || (params.item && (params.item.title || params.item.name)) || '', art: params.art || (params.item && params.item.art) || '' };
    var p = params.source === 'spotify' ? window.Spotify.getPlaylist(rid)
      : (params.source === 'tidal' ? window.Tidal.getPlaylist(rid) : window.YouTubeMusic.getAlbumOrPlaylist(rid, fbMeta));
    p.then(function (pl) {
      if (!document.body.contains(container)) return;
      if (!pl) { paintLoadError(container, '플레이리스트를 불러오지 못했어요', '', function () { renderPlaylistDetail(container, params); }); return; }
      if (window.App && window.App.setPageHeader) window.App.setPageHeader(pl.title || params.name || '플레이리스트', '');
      container.innerHTML = '';
      var wrap = document.createElement('div'); wrap.className = 'page-enter';
      wrap.innerHTML = '<div class="detail-center-hero">'
        + '<div class="detail-center-art">' + (pl.art ? '<img src="' + esc(pl.art) + '">' : '<div class="m-art-ph">' + window.Icons.svg('music') + '</div>') + '</div>'
        + '<h1 class="detail-center-title">' + esc(pl.title) + '</h1>'
        + '<div class="detail-center-sub">' + esc(pl.desc || pl.owner || '') + '</div>'
        + '<div class="detail-pill-pair">'
        + '<button id="pl-play" class="detail-big-pill is-primary">' + window.Icons.svg('play') + '재생</button>'
        + '<button id="pl-shuf" class="detail-big-pill is-soft">' + window.Icons.svg('shuffle') + '셔플</button>'
        + '</div></div>';
      var tracks = pl.tracks || [];
      if (!tracks.length) {
        var emp = document.createElement('div');
        emp.style.cssText = 'padding:28px 12px;text-align:center;color:var(--fg-2);font-size:13.5px';
        emp.textContent = '이 플레이리스트에 표시할 트랙이 없어요.';
        wrap.appendChild(emp);
      } else {
        var frag = document.createDocumentFragment();
        tracks.forEach(function (t, i) { frag.appendChild(makeTrackRow(t, i, tracks, pl.title, { numbered: true, ctxNav: ctxNav })); });
        wrap.appendChild(frag);
      }
      container.appendChild(wrap);
      wrap.querySelector('#pl-play').onclick = function () { if (tracks.length) window.Player.playQueue(tracks, 0, pl.title, ctxNav); };
      wrap.querySelector('#pl-shuf').onclick = function () { if (tracks.length) { window.Bridge.prefs.shuffle = true; window.Player.playQueue(tracks, Math.floor(Math.random() * tracks.length), pl.title, ctxNav); } };
    }).catch(function (err) {
      paintLoadError(container, '플레이리스트를 불러오지 못했어요', (err && err.message) || '', function () { renderPlaylistDetail(container, params); });
    });
  }

  function renderArtistDetail(container, params) {
    container.innerHTML = '<div style="padding:24px;color:var(--fg-2)">불러오는 중…</div>';
    var rid = stripEntityPrefix(params.rawId || params.browseId || params.id);
    var p = params.source === 'local'
      ? Promise.resolve((function () {
          var found = params.item || params.artistObj || window.LocalMusic.artists.find(function (a) { return a.name.toLowerCase() === String(params.name || '').toLowerCase(); });
          return found ? { name: found.name, art: found.art, source: 'local', topTracks: found.tracks, albums: found.albums, singles: [], videos: [] } : null;
        })())
      : (params.source === 'spotify' ? window.Spotify.getArtist(rid, params.name || (params.item && params.item.name))
      : (params.source === 'tidal' ? window.Tidal.getArtist(rid).then(function (a) {
          if (a) {
            if (!a.topTracks) a.topTracks = a.tracks || [];
            if ((!a.name || a.name === 'Artist') && (params.name || (params.item && params.item.name))) a.name = params.name || params.item.name;
            if (!a.art && params.item && params.item.art) a.art = params.item.art;
          }
          return a;
        })
      : window.YouTubeMusic.getArtist(rid)));
    p.then(function (ar) {
      if (!document.body.contains(container)) return;
      if (!ar) { container.innerHTML = '<div class="empty-card"><div class="empty-title">아티스트 정보를 찾을 수 없어요</div></div>'; return; }
      container.innerHTML = '';
      var wrap = document.createElement('div'); wrap.className = 'page-enter';
      var bio = (ar.desc || '').trim();
      var shortSub = ar.followers ? ('팔로워 ' + ar.followers.toLocaleString() + '명') : (ar.subscriberText ? ('구독자 ' + ar.subscriberText) : '아티스트');
      wrap.innerHTML = '<div class="detail-center-hero">'
        + '<div class="detail-center-art is-round">' + (ar.art ? '<img src="' + esc(ar.art) + '">' : '<div class="m-art-ph">' + window.Icons.svg('artist') + '</div>') + '</div>'
        + '<h1 class="detail-center-title">' + esc(ar.name) + '</h1>'
        + '<div class="detail-center-sub">' + esc(shortSub) + '</div>'
        + (bio ? '<div class="detail-center-bio">' + esc(bio) + '</div>' : '')
        + '<div class="detail-pill-pair">'
        + '<button id="ar-play" class="detail-big-pill is-primary">' + window.Icons.svg('play') + '재생</button>'
        + '<button id="ar-shuf" class="detail-big-pill is-soft">' + window.Icons.svg('shuffle') + '셔플</button>'
        + '</div>'
        + (ar.source === 'spotify' ? '<button id="ar-follow" class="detail-follow-pill' + (ar.following ? ' is-on' : '') + '">' + window.Icons.svg(ar.following ? 'heartFill' : 'heart') + '<span>' + (ar.following ? '팔로잉' : '팔로우') + '</span></button>' : '')
        + (ar.source === 'ytm' && ar.channelId ? '<button id="ar-sub" class="detail-follow-pill' + (ar.subscribed ? ' is-on' : '') + '">' + window.Icons.svg('ytm') + '<span>' + (ar.subscribed ? '구독 중' : '구독') + '</span></button>' : '')
        + '</div>';
      if (ar.topTracks && ar.topTracks.length) {
        var s = document.createElement('section'); s.className = 'sec-block';
        s.innerHTML = '<div class="sec-head"><h2 class="sec-title">인기 곡</h2></div>';
        ar.topTracks.slice(0, 10).forEach(function (t, i) { s.appendChild(makeTrackRow(t, i, ar.topTracks, ar.name, { numbered: true })); });
        wrap.appendChild(s);
      }
      if (ar.albums && ar.albums.length) wrap.appendChild(makeRailSection('앨범', ar.albums.map(function (al) { return makeMediaCard(al, { kind: 'album', sub: al.year ? String(al.year) : al.artist, onOpen: function () { window.App.pushView('album', { source: ar.source, rawId: al.rawId, item: al }); } }); })));
      if (ar.singles && ar.singles.length) wrap.appendChild(makeRailSection('싱글 및 EP', ar.singles.map(function (al) { return makeMediaCard(al, { kind: 'album', sub: al.year ? String(al.year) : '싱글', onOpen: function () { window.App.pushView('album', { source: ar.source, rawId: al.rawId, item: al }); } }); })));
      if (ar.videos && ar.videos.length) wrap.appendChild(makeRailSection('뮤직비디오', ar.videos.map(function (v, i) { return makeMediaCard(v, { kind: 'track', onOpen: function () { window.Player.playQueue(ar.videos, i, ar.name); } }); })));
      container.appendChild(wrap);
      wrap.querySelector('#ar-play').onclick = function () { if (ar.topTracks.length) window.Player.playQueue(ar.topTracks, 0, ar.name); };
      wrap.querySelector('#ar-shuf').onclick = function () { if (ar.topTracks.length) { window.Bridge.prefs.shuffle = true; window.Player.playQueue(ar.topTracks, Math.floor(Math.random() * ar.topTracks.length), ar.name); } };
      // B1A2: YouTube Music subscribe (was: nothing / open in YouTube Music)
      var sBtn = wrap.querySelector('#ar-sub');
      if (sBtn) {
        sBtn.onclick = function () {
          if (!window.YouTubeMusic.isSignedIn()) { window.Bridge.toast('먼저 YouTube Music에 로그인해 주세요'); return; }
          var next = !ar.subscribed;
          sBtn.disabled = true;
          window.YouTubeMusic.subscribe(ar.channelId, next).then(function (ok) {
            sBtn.disabled = false;
            if (!ok) { window.Bridge.toast('구독 상태를 바꾸지 못했어요'); return; }
            ar.subscribed = next;
            sBtn.classList.toggle('is-on', next);
            sBtn.querySelector('span').textContent = next ? '구독 중' : '구독';
            window.Bridge.toast(next ? 'YouTube Music에서 구독했어요' : '구독을 취소했어요');
          });
        };
      }
      var fBtn = wrap.querySelector('#ar-follow');
      if (fBtn) {
        fBtn.onclick = function () {
          var nextState = !ar.following;
          window.Spotify.toggleFollowArtist(ar.rawId, nextState).then(function () {
            ar.following = nextState;
            fBtn.classList.toggle('is-on', nextState);
            fBtn.innerHTML = window.Icons.svg(nextState ? 'heartFill' : 'heart') + '<span>' + (nextState ? '팔로잉' : '팔로우') + '</span>';
            window.Bridge.toast(nextState ? '아티스트를 팔로우했어요' : '팔로우를 해제했어요');
          }).catch(function () { window.Bridge.toast('팔로우 상태를 변경하지 못했어요'); });
        };
      }
    }).catch(function (err) {
      paintLoadError(container, '아티스트 정보를 불러오지 못했어요', (err && err.message) || '', function () { renderArtistDetail(container, params); });
    });
  }

  var recapPeriod = 'all', recapQuarter = '', recapYear = '', spRecapRange = 'long_term', spWrappedId = '', recapTab = '', recapReqSeq = 0;

  function formatQuarterLabel(qk) {
    var m = String(qk || '').match(/^(\d{4})-Q(\d)$/);
    return m ? (m[1] + '년 ' + m[2] + '분기') : String(qk || '');
  }

  function buildRecapHeroCard(cfg) {
    var hero = document.createElement('div');
    hero.className = 'recap-hero-card' + (cfg.cls ? ' ' + cfg.cls : '');
    var trs = cfg.tracks || [];
    var artHtml = cfg.heroArt
      ? ('<div class="recap-hero-art' + (cfg.heroArtRound ? ' is-round' : '') + '"><img src="' + esc(cfg.heroArt) + '" alt=""></div>')
      : '';
    hero.innerHTML = '<div class="recap-hero-left">'
      + artHtml
      + '<div class="recap-hero-copy">'
      + '<div class="recap-hero-pill">' + window.Icons.svg(cfg.icon || 'recap') + '<span>' + esc(cfg.badge || '리캡') + '</span></div>'
      + '<div class="recap-hero-title">' + esc(cfg.title || '') + '</div>'
      + '<div class="recap-hero-sub">' + esc(cfg.sub || '') + '</div>'
      + '</div></div>'
      + (trs.length ? '<div class="recap-hero-actions">'
        + '<button id="rcp-play" class="btn btn-primary">' + window.Icons.svg('play') + '재생</button>'
        + '<button id="rcp-shuf" class="btn btn-soft">' + window.Icons.svg('shuffle') + '셔플</button>'
        + '</div>' : '');
    if (trs.length) {
      hero.querySelector('#rcp-play').onclick = function () { window.Player.playQueue(trs, 0, cfg.ctxLabel || '리캡'); };
      hero.querySelector('#rcp-shuf').onclick = function () { window.Bridge.prefs.shuffle = true; window.Player.playQueue(trs, Math.floor(Math.random() * trs.length), cfg.ctxLabel || '리캡'); };
    }
    return hero;
  }

  function makeRankedArtistRow(ar, rank, subText, onOpen) {
    var row = document.createElement('div');
    row.className = 't-row recap-artist-row';
    var art = ar.art || '';
    row.innerHTML = '<div class="t-idx' + (rank <= 3 ? ' is-top3' : '') + '">' + rank + '</div>'
      + '<div class="t-art">' + (art ? '<img loading="lazy" decoding="async" src="' + esc(art) + '">' : '<div class="m-art-ph">' + window.Icons.svg('artist') + '</div>') + '</div>'
      + '<div class="t-meta"><div class="t-title">' + esc(ar.name || ar.title || '') + '</div>'
      + '<div class="t-sub">' + esc(subText || '아티스트') + '</div></div>'
      + '<div class="t-right"><span class="t-chev">' + window.Icons.svg('chevronRight') + '</span></div>';
    row.addEventListener('click', onOpen);
    return row;
  }

  function mountRecapDashboard(body, cfg) {
    body.appendChild(buildRecapHeroCard(cfg.hero));
    var hasLeft = cfg.tracks && cfg.tracks.length;
    var hasArtists = cfg.artists && cfg.artists.length;
    var hasSubs = (cfg.playlists && cfg.playlists.length) || (cfg.albums && cfg.albums.length);
    var grid = document.createElement('div');
    grid.className = 'recap-grid' + ((hasLeft && (hasArtists || hasSubs)) ? '' : ' is-single');

    if (hasLeft) {
      var leftCol = document.createElement('div');
      leftCol.className = 'recap-col-main';
      var secT = document.createElement('section'); secT.className = 'sec-block';
      secT.innerHTML = '<div class="sec-head"><h2 class="sec-title">가장 많이 들은 곡</h2></div>';
      var card = document.createElement('div'); card.className = 'recap-list-card';
      cfg.tracks.slice(0, 20).forEach(function (t, i) {
        card.appendChild(makeTrackRow(t, i, cfg.tracks, cfg.ctxLabel || '리캡', { numbered: true, showSource: !!cfg.showSource }));
      });
      secT.appendChild(card);
      leftCol.appendChild(secT);
      grid.appendChild(leftCol);
    }

    if (hasArtists || hasSubs) {
      var rightCol = document.createElement('div');
      rightCol.className = 'recap-col-side';
      if (hasArtists) {
        var secA = document.createElement('section'); secA.className = 'sec-block';
        secA.innerHTML = '<div class="sec-head"><h2 class="sec-title">' + esc(cfg.artistsTitle || '가장 많이 들은 아티스트') + '</h2></div>';
        var ag = document.createElement('div'); ag.className = 'recap-list-card recap-artist-list';
        cfg.artists.slice(0, 15).forEach(function (ar, idx) {
          ag.appendChild(cfg.renderArtistRow ? cfg.renderArtistRow(ar, idx + 1) : cfg.renderArtistCard(ar, idx + 1));
        });
        secA.appendChild(ag);
        rightCol.appendChild(secA);
      }
      if (cfg.playlists && cfg.playlists.length) {
        var secP = document.createElement('section'); secP.className = 'sec-block';
        secP.innerHTML = '<div class="sec-head"><h2 class="sec-title">공식 리캡 플레이리스트</h2></div>';
        var pg = document.createElement('div'); pg.className = 'recap-sub-grid';
        cfg.playlists.forEach(function (pl, i) {
          pg.appendChild(makeMediaCard(pl, { kind: 'playlist', onOpen: function () { openYtmOrSpItem(pl, cfg.playlists, i); } }));
        });
        secP.appendChild(pg);
        rightCol.appendChild(secP);
      }
      if (cfg.albums && cfg.albums.length) {
        var secAl = document.createElement('section'); secAl.className = 'sec-block';
        secAl.innerHTML = '<div class="sec-head"><h2 class="sec-title">가장 많이 들은 앨범</h2></div>';
        var alg = document.createElement('div'); alg.className = 'recap-sub-grid';
        cfg.albums.slice(0, 8).forEach(function (al) { alg.appendChild(cfg.renderAlbumCard(al)); });
        secAl.appendChild(alg);
        rightCol.appendChild(secAl);
      }
      grid.appendChild(rightCol);
    }

    body.appendChild(grid);
  }

  function renderLocalOrYtmHistoryRecap(body, sourceFilter, period) {
    var srcKey = sourceFilter || 'local';
    var isYtm = srcKey === 'ytm';
    var isSp = srcKey === 'spotify';
    var isTd = srcKey === 'tidal';
    var isAll = srcKey === 'all';
    var aggPeriod = period || 'all';
    var pLbl = '전체 기간';
    if (aggPeriod === '7d') pLbl = '최근 7일';
    else if (aggPeriod === '30d') pLbl = '이번 달';
    else if (aggPeriod.indexOf('quarter') === 0) {
      var qk = aggPeriod.length > 8 ? aggPeriod.slice(8) : (window.Recap.listQuarters(srcKey)[0] || '');
      aggPeriod = qk ? ('quarter:' + qk) : 'quarter';
      pLbl = formatQuarterLabel(qk) + ' 리캡';
    } else if (aggPeriod.indexOf('year') === 0) {
      var yk = aggPeriod.length > 5 ? aggPeriod.slice(5) : (window.Recap.listYears(srcKey)[0] || '');
      aggPeriod = yk ? ('year:' + yk) : 'year';
      pLbl = yk + '년 연말 리캡';
    }

    var d = window.Recap.aggregate(aggPeriod, srcKey);
    if (!d.playCount) {
      body.innerHTML = '<div class="empty-card"><div class="empty-ico">' + window.Icons.svg('recap') + '</div>'
        + '<div class="empty-title">' + (isYtm && !window.YouTubeMusic.isSignedIn() ? 'YouTube Music에 로그인하면 공식 리캡과 감상 기록을 볼 수 있어요.' : '이 기간에 기록된 감상 이력이 아직 없어요.') + '</div>'
        + (isYtm && !window.YouTubeMusic.isSignedIn() ? '<button id="rcp-ytm-login" class="btn btn-primary" style="margin-top:8px">Google 계정으로 로그인</button>' : '')
        + '</div>';
      var lb = body.querySelector('#rcp-ytm-login');
      if (lb) lb.onclick = function () { window.YouTubeMusic.login().then(function () { window.App.renderCurrent(); }); };
      return;
    }
    var hours = d.totalMs >= 3600000 ? ((d.totalMs / 3600000).toFixed(1) + '시간') : (Math.max(1, d.totalMinutes) + '분');
    var topAr = d.topArtists[0] || null;
    var trList = d.topTracks.map(function (x) { return x.track; });
    var srcTitle = isYtm ? 'YouTube Music' : (isSp ? 'Spotify' : (isTd ? 'TIDAL' : (isAll ? '프리즘 통합' : '내 기기 음악')));
    var subTxt = '총 ' + d.playCount + '회 재생 · ' + hours + ' 청취 · ' + (d.uniqueTracks || trList.length) + '곡 · 아티스트 ' + (d.uniqueArtists || d.topArtists.length) + '명';
    if (aggPeriod.indexOf('year') === 0 && d.peakMonth > 0) subTxt += ' · 가장 많이 들은 달: ' + d.peakMonth + '월';

    var storyBtn = document.createElement('button');
    storyBtn.className = 'btn btn-primary rcp-story-open';
    storyBtn.innerHTML = window.Icons.svg('play') + '<span>스토리로 보기</span>';
    storyBtn.onclick = function () { window.Recap.openStory(aggPeriod, srcKey, srcTitle + ' · ' + pLbl); };
    mountRecapDashboard(body, {
      hero: {
        cls: isYtm ? 'is-ytm' : (isSp ? 'is-spotify' : ''),
        icon: isYtm ? 'ytm' : (isSp ? 'spotify' : (isTd ? 'tidal' : 'recap')),
        badge: srcTitle + ' · ' + pLbl,
        title: '가장 많이 들은 아티스트: ' + ((topAr && topAr.name) || '-'),
        sub: subTxt,
        heroArt: (topAr && topAr.art) || (trList[0] && trList[0].art) || '',
        heroArtRound: !!(topAr && topAr.art),
        tracks: trList,
        ctxLabel: srcTitle + ' 리캡'
      },
      tracks: trList,
      artists: d.topArtists,
      albums: d.topAlbums,
      showSource: true,
      ctxLabel: srcTitle + ' 리캡',
      renderArtistRow: function (ar, rank) {
        return makeRankedArtistRow(ar, rank, ar.count + '회 재생', function () {
          if (!isYtm && !isSp && !isAll) window.App.pushView('artist', { source: 'local', name: ar.name });
          else window.App.runSearch(ar.name, false);
        });
      },
      renderAlbumCard: function (al) {
        return makeMediaCard(al, {
          kind: 'album', sub: (al.artist ? al.artist + ' · ' : '') + al.count + '회 재생',
          onOpen: function () {
            if (!isYtm && !isSp && !isAll) window.App.pushView('album', { source: 'local', item: window.LocalMusic.albums.find(function (x) { return x.name === al.name; }) || al, name: al.name });
            else window.App.runSearch(al.name, false);
          }
        });
      }
    });
    body.insertBefore(storyBtn, body.firstChild);
  }

  function renderRecap(container) {
    var reqId = ++recapReqSeq;
    if (!recapTab) {
      var s0 = (window.Bridge && window.Bridge.prefs && window.Bridge.prefs.source) || 'local';
      recapTab = s0 === 'spotify' ? 'spotify' : (s0 === 'ytm' ? 'ytm' : (s0 === 'tidal' ? 'tidal' : 'prism'));
    }
    if (window.App && window.App.setPageHeader) window.App.setPageHeader('리캡', '');
    container.innerHTML = '';
    var wrap = document.createElement('div'); wrap.className = 'page-enter recap-page';
    var toolbar = document.createElement('div'); toolbar.className = 'recap-toolbar';

    var tr = document.createElement('div'); tr.className = 'chip-row'; tr.style.marginBottom = '0';
    [{ k: 'prism_all', l: '프리즘 리캡' }, { k: 'prism', l: '로컬 리캡' }, { k: 'spotify', l: 'Spotify 리캡' }, { k: 'ytm', l: 'YouTube Music 리캡' }, { k: 'tidal', l: 'TIDAL 리캡' }].forEach(function (x) {
      var b = document.createElement('button'); b.className = 'chip' + (recapTab === x.k ? ' is-active' : '');
      b.textContent = x.l; b.onclick = function () { recapTab = x.k; renderRecap(container); }; tr.appendChild(b);
    });
    toolbar.appendChild(tr);

    var pr = document.createElement('div'); pr.className = 'chip-row'; pr.style.marginBottom = '0';
    var subSelectorHost = document.createElement('div');
    if (recapTab === 'spotify') {
      [{ k: 'short_term', l: '최근 4주' }, { k: 'medium_term', l: '최근 6개월' }, { k: 'long_term', l: '전체 기간' }, { k: 'yearend', l: '연말 리캡' }].forEach(function (p) {
        var b = document.createElement('button'); b.className = 'chip' + (spRecapRange === p.k ? ' is-active' : '');
        b.textContent = p.l; b.onclick = function () { spRecapRange = p.k; renderRecap(container); }; pr.appendChild(b);
      });
      toolbar.appendChild(pr);
    } else {
      [{ k: 'quarter', l: '분기별' }, { k: 'year', l: '연말 리캡' }, { k: '30d', l: '이번 달' }, { k: '7d', l: '최근 7일' }, { k: 'all', l: '전체 기간' }].forEach(function (p) {
        var b = document.createElement('button'); b.className = 'chip' + (recapPeriod === p.k ? ' is-active' : '');
        b.textContent = p.l; b.onclick = function () { recapPeriod = p.k; renderRecap(container); }; pr.appendChild(b);
      });
      toolbar.appendChild(pr);

      var histSrc = recapTab === 'prism_all' ? 'all' : (recapTab === 'ytm' ? 'ytm' : (recapTab === 'tidal' ? 'tidal' : 'local'));
      if (recapPeriod === 'quarter') {
        var qs = window.Recap.listQuarters(histSrc);
        if (!recapQuarter || qs.indexOf(recapQuarter) < 0) recapQuarter = qs[0] || '';
        if (qs.length) {
          var qRow = document.createElement('div'); qRow.className = 'chip-row'; qRow.style.marginTop = '8px';
          qs.forEach(function (qk) {
            var qb = document.createElement('button'); qb.className = 'chip' + (recapQuarter === qk ? ' is-active' : '');
            qb.textContent = formatQuarterLabel(qk);
            qb.onclick = function () { recapQuarter = qk; renderRecap(container); };
            qRow.appendChild(qb);
          });
          subSelectorHost.appendChild(qRow);
        }
      } else if (recapPeriod === 'year') {
        var ys = window.Recap.listYears(histSrc);
        if (!recapYear || ys.indexOf(recapYear) < 0) recapYear = ys[0] || '';
        if (ys.length) {
          var yRow = document.createElement('div'); yRow.className = 'chip-row'; yRow.style.marginTop = '8px';
          ys.forEach(function (yk) {
            var yb = document.createElement('button'); yb.className = 'chip' + (recapYear === yk ? ' is-active' : '');
            yb.textContent = yk + '년 연말';
            yb.onclick = function () { recapYear = yk; renderRecap(container); };
            yRow.appendChild(yb);
          });
          subSelectorHost.appendChild(yRow);
        }
      }
    }
    wrap.appendChild(toolbar);
    if (subSelectorHost.childNodes.length) wrap.appendChild(subSelectorHost);

    var body = document.createElement('div'); wrap.appendChild(body); container.appendChild(wrap);

    var activeHistPeriod = recapPeriod === 'quarter' && recapQuarter ? ('quarter:' + recapQuarter)
      : (recapPeriod === 'year' && recapYear ? ('year:' + recapYear) : recapPeriod);

    if (recapTab === 'prism_all' || recapTab === 'prism' || recapTab === 'tidal') {
      renderLocalOrYtmHistoryRecap(body, recapTab === 'prism_all' ? 'all' : (recapTab === 'tidal' ? 'tidal' : 'local'), activeHistPeriod);
    } else if (recapTab === 'spotify') {
      if (!window.Spotify.isConnected()) { renderSpotifyHome(body); return; }
      body.innerHTML = '<div style="padding:24px;color:var(--fg-2)">Spotify 리캡 불러오는 중…</div>';
      if (spRecapRange === 'yearend') {
        window.Spotify.getYearEndRecap(spWrappedId).then(function (d) {
          if (reqId !== recapReqSeq || !document.body.contains(body)) return;
          body.innerHTML = '';
          var pls = (d && d.playlists) || [];
          var sel = (d && d.selectedPlaylist) || null;
          var tracks = (d && d.tracks) || [];
          var artists = (d && d.artists) || [];
          if (sel) spWrappedId = sel.rawId || sel.id;
          if (pls.length > 1) {
            var wRow = document.createElement('div'); wRow.className = 'chip-row';
            pls.forEach(function (pl) {
              var pid = pl.rawId || pl.id;
              var wb = document.createElement('button'); wb.className = 'chip' + (spWrappedId === pid ? ' is-active' : '');
              wb.textContent = pl.name || pl.title;
              wb.onclick = function () { spWrappedId = pid; renderRecap(container); };
              wRow.appendChild(wb);
            });
            body.appendChild(wRow);
          }
          if (sel && tracks.length) {
            var topAr = artists[0] || null;
            mountRecapDashboard(body, {
              hero: {
                cls: 'is-spotify',
                icon: 'spotify',
                badge: 'Spotify · 공식 연말 리캡',
                title: sel.name || sel.title || 'Spotify Wrapped',
                sub: tracks.length + '곡 · ' + (topAr ? ('최애 아티스트: ' + topAr.name) : 'Spotify 공식 결산'),
                heroArt: sel.art || (tracks[0] && tracks[0].art) || '',
                heroArtRound: false,
                tracks: tracks,
                ctxLabel: sel.name || sel.title || 'Spotify 연말 리캡'
              },
              tracks: tracks,
              artists: artists,
              playlists: pls,
              ctxLabel: sel.name || sel.title || 'Spotify 연말 리캡',
              renderArtistRow: function (ar, rank) {
                return makeRankedArtistRow(ar, rank, (ar.genres && ar.genres[0]) || '아티스트', function () {
                  window.App.pushView('artist', { source: 'spotify', rawId: ar.rawId, name: ar.name });
                });
              }
            });
            return;
          }
          renderLocalOrYtmHistoryRecap(body, 'spotify', 'year');
        }).catch(function () {
          if (reqId !== recapReqSeq || !document.body.contains(body)) return;
          renderLocalOrYtmHistoryRecap(body, 'spotify', 'year');
        });
        return;
      }

      window.Spotify.getTopForRecap(spRecapRange).then(function (d) {
        if (reqId !== recapReqSeq || !document.body.contains(body)) return;
        body.innerHTML = '';
        var tracks = (d && d.tracks) || [];
        var artists = (d && d.artists) || [];
        var offPlaylists = (d && d.playlists) || [];
        if (!tracks.length && !artists.length && !offPlaylists.length) {
          body.innerHTML = '<div class="empty-card"><div class="empty-ico">' + window.Icons.svg('spotify') + '</div>'
            + '<div class="empty-title">표시할 Spotify 청취 기록이 아직 없어요.</div>'
            + '<div class="empty-sub">Spotify에서 음악을 더 재생하면 상위 아티스트와 곡 통계가 나타나요.</div></div>';
          return;
        }
        var periodLbl = spRecapRange === 'short_term' ? '최근 4주' : (spRecapRange === 'medium_term' ? '최근 6개월' : '전체 기간');
        var topAr = artists[0] || null;
        var topArName = (topAr && topAr.name) || (tracks[0] && tracks[0].artist) || '내 상위 차트';
        mountRecapDashboard(body, {
          hero: {
            cls: 'is-spotify',
            icon: 'spotify',
            badge: 'Spotify · 공식 · ' + periodLbl,
            title: '최애 아티스트: ' + topArName,
            sub: '상위 ' + tracks.length + '곡 · 상위 아티스트 ' + artists.length + '명',
            heroArt: (topAr && topAr.art) || (tracks[0] && tracks[0].art) || '',
            heroArtRound: !!(topAr && topAr.art),
            tracks: tracks,
            ctxLabel: 'Spotify 리캡 (' + periodLbl + ')'
          },
          tracks: tracks,
          artists: artists,
          playlists: offPlaylists,
          ctxLabel: 'Spotify 리캡 (' + periodLbl + ')',
          renderArtistRow: function (ar, rank) {
            return makeRankedArtistRow(ar, rank, (ar.genres && ar.genres[0]) || '아티스트', function () {
              window.App.pushView('artist', { source: 'spotify', rawId: ar.rawId, name: ar.name });
            });
          }
        });
      }).catch(function (err) {
        if (reqId !== recapReqSeq || !document.body.contains(body)) return;
        paintLoadError(body, 'Spotify 리캡을 불러오지 못했어요', (err && err.message) || '', function () { renderRecap(container); });
      });
    } else {
      if (recapPeriod === 'quarter' || recapPeriod === 'year') {
        renderLocalOrYtmHistoryRecap(body, 'ytm', activeHistPeriod);
        return;
      }
      body.innerHTML = '<div style="padding:24px;color:var(--fg-2)">YouTube Music 리캡 불러오는 중…</div>';
      window.YouTubeMusic.getOfficialRecap().then(function (off) {
        if (reqId !== recapReqSeq || !document.body.contains(body)) return;
        body.innerHTML = '';
        if (off && off.fromOfficial && ((off.topTracks && off.topTracks.length) || (off.playlists && off.playlists.length))) {
          var trs = off.topTracks || [];
          var topAr = (off.topArtists && off.topArtists[0]) || null;
          mountRecapDashboard(body, {
            hero: {
              cls: 'is-ytm',
              icon: 'ytm',
              badge: 'YouTube Music · 공식',
              title: off.headline || 'YouTube Music 공식 리캡',
              sub: off.statSummary || (trs.length + '곡 · 공식 기록'),
              heroArt: (topAr && topAr.art) || (trs[0] && trs[0].art) || '',
              heroArtRound: !!(topAr && topAr.art),
              tracks: trs,
              ctxLabel: off.headline || 'YouTube Music 리캡'
            },
            tracks: trs,
            artists: off.topArtists || [],
            artistsTitle: '가장 많이 들은 아티스트',
            playlists: off.playlists || [],
            ctxLabel: off.headline || 'YouTube Music 리캡',
            renderArtistRow: function (ar, rank) {
              return makeRankedArtistRow(ar, rank, '아티스트', function () {
                if (ar.rawId && ar.rawId.indexOf('UC') === 0) window.App.pushView('artist', { source: 'ytm', rawId: ar.rawId, name: ar.name });
                else window.App.runSearch(ar.name, false);
              });
            }
          });
          return;
        }
        renderLocalOrYtmHistoryRecap(body, 'ytm', activeHistPeriod);
      }).catch(function () {
        if (reqId !== recapReqSeq || !document.body.contains(body)) return;
        body.innerHTML = '';
        renderLocalOrYtmHistoryRecap(body, 'ytm', activeHistPeriod);
      });
    }
  }
  // =========================================================================
  // 3. EXACT 1:1 ANDROID SETTINGS ROOT & ALL 12 SUB-PAGES (Settings.java!)
  // =========================================================================
  function bpaSummary() {
    var d = window.Bridge.prefs.dsp;
    if (!d.enabled) return '꺼짐';
    var prof = window.DSP.PROFILES[d.profile] || window.DSP.PROFILES.natural;
    return '켜짐 · ' + prof.name;
  }

  function dspActiveCount() {
    var d = window.Bridge.prefs.dsp;
    var n = 0;
    if (d.replayGain) n++;
    if (d.crossfeed) n++;
    if (d.mono) n++;
    if (Number(d.balance || 0) !== 0) n++;
    if ((d.dither || 'tpdf') !== 'off') n++;
    return n === 0 ? '기본' : (n + '개 활성');
  }

  function renderSettings(container) {
    if (window.App && window.App.setPageHeader) window.App.setPageHeader('설정', '');
    container.innerHTML = '';
    var wrap = document.createElement('div'); wrap.className = 'page-enter settings-wrap';

    var gAcc = makeGroup('계정');
    var spWho = window.Spotify.isConnected() ? ((window.Spotify.profile && window.Spotify.profile.display_name) || '연결됨') : '연결 안 됨';
    var tdWho = (window.Tidal && window.Tidal.isConnected()) ? ((window.Tidal.profile && window.Tidal.profile.name) || '연결됨') : '연결 안 됨';
    gAcc.appendChild(makeNavRow('spotify', 'Spotify', spWho, function () { window.App.pushView('settings_sub', { key: 'spotify' }); }));
    gAcc.appendChild(makeNavRow('ytm', 'YouTube Music', window.YouTubeMusic.isSignedIn() ? 'Google 계정 연결됨' : '연결 안 됨', function () { window.App.pushView('settings_sub', { key: 'ytm' }); }, '#ff2d55'));
    gAcc.appendChild(makeNavRow('tidal', 'TIDAL', tdWho, function () { window.App.pushView('settings_sub', { key: 'tidal' }); }, (window.Tidal && window.Tidal.brandColor) ? window.Tidal.brandColor() : '#00c4cc'));
    wrap.appendChild(gAcc);

    var gApp = makeGroup('애플리케이션');
    gApp.appendChild(makeNavRow('globe', '일반', '', function () { window.App.pushView('settings_sub', { key: 'general' }); }));
    gApp.appendChild(makeNavRow('appearance', '화면', '', function () { window.App.pushView('settings_sub', { key: 'appearance' }); }));
    gApp.appendChild(makeNavRow('content', '콘텐츠', '', function () { window.App.pushView('settings_sub', { key: 'content' }); }));
    gApp.appendChild(makeNavRow('wave', '재생', '', function () { window.App.pushView('settings_sub', { key: 'playback' }); }));
    gApp.appendChild(makeNavRow('sliders', '비트퍼펙트 어시스트', bpaSummary(), function () { window.App.pushView('settings_sub', { key: 'bitperfect' }); }));
    gApp.appendChild(makeNavRow('lyrics', '가사', '', function () { window.App.pushView('settings_sub', { key: 'lyrics' }); }));
    gApp.appendChild(makeNavRow('storage', '저장 공간 관리', '', function () { window.App.pushView('settings_sub', { key: 'storage' }); }));
    wrap.appendChild(gApp);

    var gInfo = makeGroup('');
    gInfo.appendChild(makeNavRow('info', '정보', (window.Bridge.info && window.Bridge.info.version) || '9.5 A1C7', function () { window.App.pushView('settings_sub', { key: 'about' }); }));
    wrap.appendChild(gInfo);

    container.appendChild(wrap);
  }

  var SUB_TITLES = {
    accounts: '계정 및 연결', spotify: 'Spotify 계정', ytm: 'YouTube Music 계정', tidal: 'TIDAL 계정',
    general: '일반', appearance: '화면', content: '콘텐츠', playback: '재생',
    bitperfect: '비트퍼펙트 어시스트', dsp_dac: 'DAC / 비트퍼펙트 출력',
    dsp_sound: '사운드 세부 조정', dsp_tuning: '보정 프로파일 및 상세 튜닝',
    eq: '이퀄라이저', lyrics: '가사', storage: '저장 공간 관리', about: '정보'
  };

  var editingAccentSrc = '';
  function renderSettingsSub(container, params) {
    var key = typeof params === 'string' ? params : ((params && params.key) || 'general');
    if (window.App && window.App.setPageHeader) window.App.setPageHeader(SUB_TITLES[key] || '설정', '');
    var p = window.Bridge.prefs;
    var d = p.dsp;
    container.innerHTML = '';
    var wrap = document.createElement('div'); wrap.className = 'page-enter settings-wrap';
    var rebuild = function () { renderSettingsSub(container, params); };

    if (key === 'accounts') {
      var gAll = makeGroup('연결된 음악 서비스');
      var spWho = window.Spotify.isConnected() ? ((window.Spotify.profile && window.Spotify.profile.display_name) || '연결됨') : '연결 안 됨';
      var tdWho2 = (window.Tidal && window.Tidal.isConnected()) ? ((window.Tidal.profile && window.Tidal.profile.name) || '연결됨') : '연결 안 됨';
      gAll.appendChild(makeNavRow('spotify', 'Spotify', spWho, function () { window.App.pushView('settings_sub', { key: 'spotify' }); }));
      gAll.appendChild(makeNavRow('ytm', 'YouTube Music', window.YouTubeMusic.isSignedIn() ? 'Google 계정 연결됨' : '연결 안 됨', function () { window.App.pushView('settings_sub', { key: 'ytm' }); }, '#ff2d55'));
      gAll.appendChild(makeNavRow('tidal', 'TIDAL', tdWho2, function () { window.App.pushView('settings_sub', { key: 'tidal' }); }, (window.Tidal && window.Tidal.brandColor) ? window.Tidal.brandColor() : '#00c4cc'));
      gAll.appendChild(makeNavRow('folder', '내 기기 음악 폴더', (p.localFolders && p.localFolders.length ? p.localFolders.length + '개 폴더' : '기본 음악 폴더'), function () { window.App.pushView('settings_sub', { key: 'content' }); }));
      wrap.appendChild(gAll);

    // ------------------------------------------------------------ 1. Spotify 계정
    } else if (key === 'spotify') {
      var st = makeGroup('상태');
      if (window.Spotify.isConnected()) {
        var prof = window.Spotify.profile || {};
        var plan = prof.product === 'premium' ? 'Premium' : (prof.product ? 'Free' : '');
        st.appendChild(makeSimpleRow('artist', prof.display_name || '연결됨', '', plan));
        st.appendChild(makeNavRow('refresh', '다시 연결', window.Spotify.sdkReady ? '앱 안 재생 준비됨' : '앱 안 재생에 필요', function () { window.Spotify.startLogin(p.spotifyClientId); }));
        st.appendChild(makeClickRow('winClose', '로그아웃', '', function () { window.Spotify.logout().then(rebuild); }));
      } else {
        st.appendChild(makeSimpleRow('artist', '연결 안 됨', '', ''));
        st.appendChild(makeNavRow('spotify', 'Spotify 연결', '', function () {
          if (!p.spotifyClientId) openClientIdSheet(rebuild);
          else window.Spotify.startLogin(p.spotifyClientId);
        }));
      }
      wrap.appendChild(st);

      var dev = makeGroup('개발자 앱');
      var cid = p.spotifyClientId || '';
      var mask = !cid ? '설정 안 됨' : (cid.length <= 8 ? cid : cid.slice(0, 4) + '…' + cid.slice(-4));
      var redir = 'http://127.0.0.1:' + (window.Bridge.info.port || 43821) + '/callback';
      dev.appendChild(makeNavRow('edit', 'Client ID', mask, function () { openClientIdSheet(rebuild); }));
      dev.appendChild(makeClickRow('info', 'Redirect URI', redir, function () {
        if (navigator.clipboard) navigator.clipboard.writeText(redir).catch(function () {});
        window.Bridge.toast('복사했어요');
      }));
      dev.appendChild(makeNavRow('explore', 'Spotify 개발자 대시보드 열기', '', function () {
        window.Bridge.invoke('sys.openExternal', { url: 'https://developer.spotify.com/dashboard' }).catch(function () {});
      }));
      wrap.appendChild(dev);
      wrap.appendChild(makeCaption('1. Spotify 개발자 대시보드에서 앱을 만들고 Web API를 선택하세요.\n2. Redirect URIs에 ' + redir + ' 를 추가하세요.\n3. (개발 모드) User Management에 내 Spotify 계정을 추가하세요.\n4. 위에 앱의 Client ID를 붙여 넣고 \'Spotify 연결\'을 누르세요.'));

    // ------------------------------------------------------------ 2. YouTube Music 계정
    } else if (key === 'ytm') {
      var st2 = makeGroup('상태');
      if (window.YouTubeMusic.isSignedIn()) {
        st2.appendChild(makeSimpleRow('ytm', 'Google 계정 연결됨', '', '연결됨', '#ff2d55'));
        st2.appendChild(makeClickRow('winClose', '로그아웃', '', function () { window.YouTubeMusic.logout().then(rebuild); }));
      } else {
        st2.appendChild(makeSimpleRow('ytm', '연결 안 됨', '', '', '#ff2d55'));
        st2.appendChild(makeNavRow('ytm', 'Google 계정으로 로그인', '', function () { window.YouTubeMusic.login().then(rebuild); }, '#ff2d55'));
      }
      wrap.appendChild(st2);

      var pb = makeGroup('재생');
      pb.appendChild(makeToggleRow('ytm', 'YouTube Music 광고 차단 · 자동 건너뛰기', '', p.ytmAdBlock !== false, function (v) {
        p.ytmAdBlock = v; window.Bridge.savePrefs(); window.YouTubeMusic.setAdBlock(v);
      }, '#ff2d55'));
      wrap.appendChild(pb);
      wrap.appendChild(makeCaption('YouTube Music 재생 중 광고 요청을 차단하고, 광고가 나오면 음소거 후 자동으로 건너뜁니다.'));
      wrap.appendChild(makeCaption('로그인 없이도 YouTube Music 탐색·검색·재생이 가능해요. Google 로그인 시 내 보관함, 좋아요 목록, 공식 리캡이 동기화돼요.'));

    // ------------------------------------------------------------ 2-2. TIDAL 계정
    } else if (key === 'tidal') {
      var apiOn = !!(window.Tidal && window.Tidal.isConnected());
      var webOn = !!(window.Tidal && window.Tidal.isWebSignedIn());
      var tdColor = (window.Tidal && window.Tidal.brandColor) ? window.Tidal.brandColor() : '#00c4cc';

      // 1) 상태
      var stT = makeGroup('상태');
      var tProf = (window.Tidal && window.Tidal.profile) || {};
      var statusSub = apiOn
        ? ((tProf.country || 'TIDAL') + ' · ' + (webOn ? '웹 플레이어 연결됨' : '미리듣기 모드'))
        : (webOn ? '웹 플레이어 연결됨' : '');
      stT.appendChild(makeSimpleRow('tidal', apiOn ? (tProf.name || '연결됨') : '연결 안 됨', statusSub, '', tdColor));
      var wq = window.Tidal ? window.Tidal.detectedWebQuality() : '';
      var qualSub = webOn
        ? (wq ? (window.Tidal.audioQualityShortLabel(wq) + ' · tidal.com 설정에서 변경') : 'tidal.com 설정에서 변경')
        : (window.Tidal ? window.Tidal.audioQualityLabel(window.Tidal.audioQuality()) : 'High (FLAC)');
      stT.appendChild(makeNavRow('wave', '스트리밍 음질', qualSub, function () {
        if (window.Tidal && window.Tidal.isWebSignedIn()) {
          window.Tidal.openWebSettings();
        } else {
          openTidalQualitySheet(rebuild);
        }
      }));
      if (apiOn || webOn) {
        stT.appendChild(makeClickRow('winClose', '로그아웃', '', function () { window.Tidal.logout().then(rebuild); }));
      }
      wrap.appendChild(stT);
      wrap.appendChild(makeCaption(webOn
        ? 'TIDAL 웹 플레이어 모드에서는 tidal.com 설정 페이지의 스트리밍 음질이 그대로 적용됩니다.'
        : '다음 트랙부터 적용됩니다. 실제 재생 음질은 TIDAL 구독 및 음원 지원 여부에 따라 달라질 수 있어요.'));

      // 2) 계정 연결 · 개발자 설정 (순서대로)
      var devT = makeGroup('계정 연결 · 개발자 설정');
      var tcid = p.tidalClientId || '';
      var tmask = !tcid ? '설정 안 됨' : (tcid.length <= 8 ? tcid : tcid.slice(0, 4) + '…' + tcid.slice(-4));
      var tRedir = window.Tidal ? window.Tidal.redirectUri() : ('http://127.0.0.1:' + (window.Bridge.info.port || 43821) + '/tidal-callback');
      devT.appendChild(makeNavRow('globe', '1. TIDAL 일반 로그인 (웹 플레이어)',
        webOn ? '연결됨 · 풀트랙 재생 활성' : '풀트랙 재생을 위해 tidal.com 로그인',
        function () {
          if (!webOn) {
            window.Tidal.openWebSignIn();
          } else {
            window.Glass.sheet('TIDAL 웹 플레이어', function (body, close) {
              var b1 = document.createElement('button'); b1.className = 'btn btn-soft'; b1.style.width = '100%'; b1.style.marginBottom = '8px';
              b1.textContent = '웹 플레이어 설정 열기'; b1.onclick = function () { close(); window.Tidal.openWebSettings(); };
              var b2 = document.createElement('button'); b2.className = 'btn btn-soft'; b2.style.width = '100%';
              b2.textContent = '웹 플레이어 연결 해제'; b2.onclick = function () { close(); window.Tidal.signOutWeb().then(rebuild); };
              body.appendChild(b1); body.appendChild(b2);
            });
          }
        }));
      devT.appendChild(makeClickRow('info', '2. Redirect URI 복사', tRedir, function () {
        if (navigator.clipboard) navigator.clipboard.writeText(tRedir).catch(function () {});
        window.Bridge.toast('복사했어요');
      }));
      devT.appendChild(makeNavRow('explore', '3. TIDAL 개발자 대시보드', 'developer.tidal.com', function () {
        window.Tidal.openDeveloperDashboard();
      }));
      devT.appendChild(makeNavRow('edit', '4. Client ID 입력', tmask, function () { openTidalClientIdSheet(rebuild); }));
      devT.appendChild(makeNavRow('refresh', apiOn ? '다시 연결' : '5. TIDAL API 연결 (개발자 로그인)',
        apiOn ? (tProf.name || '') : '',
        function () {
          if (!p.tidalClientId) openTidalClientIdSheet(rebuild);
          else window.Tidal.login().then(rebuild).catch(function (e) { if (e && e.message) window.Bridge.toast('TIDAL 연결 실패: ' + e.message); });
        }));
      wrap.appendChild(devT);
      wrap.appendChild(makeCaption('1. 먼저 TIDAL 일반 로그인(웹 플레이어)을 하면 풀트랙 재생이 활성화되고 개발자 로그인 시 재입력이 생략됩니다.\n2. Redirect URI(' + tRedir + ')를 복사한 뒤 개발자 대시보드에서 앱을 생성하고 등록하세요.\n3. 대시보드 Scopes에서 다음 권한을 모두 허용하세요: collection.read, collection.write, entitlements.read, playback, playlists.read, playlists.write, recommendations.read, search.read, user.read\n4. Client ID를 입력한 뒤 TIDAL API 연결을 누르면 앱 내에서 바로 연동됩니다.'));

    // ------------------------------------------------------------ 3. 일반 (GeneralPage)
    } else if (key === 'general') {
      var gLang = makeGroup('언어');
      [['system', '시스템 기본값'], ['ko', '한국어'], ['en', 'English'], ['ja', '日本語']].forEach(function (o) {
        gLang.appendChild(makeOptionRow(o[1], (p.lang || 'system') === o[0], function () {
          p.lang = o[0];
          window.I18n.setLang(o[0] === 'system' ? 'ko' : o[0]);
          window.Bridge.savePrefs();
          window.App.refreshChromeLabels();
          rebuild();
        }));
      });
      wrap.appendChild(gLang);

    // ------------------------------------------------------------ 4. 화면 (AppearancePage — ALL 6 GROUPS!)
    } else if (key === 'appearance') {

      var gTh = makeGroup('테마');
      [['system', '시스템 기본값'], ['light', '라이트'], ['dark', '다크']].forEach(function (o) {
        gTh.appendChild(makeOptionRow(o[1], (p.theme || 'system') === o[0], function () {
          p.theme = o[0]; window.Bridge.savePrefs(); window.Bridge.applyThemeAndAppearance(); rebuild();
        }));
      });
      wrap.appendChild(gTh);

      var gSt = makeGroup('스타일');
      [['a', 'A 스타일 (글래스)'], ['g', 'G 스타일'], ['e', '안드로이드 스타일']].forEach(function (o) {
        gSt.appendChild(makeOptionRow(o[1], (p.style || 'a') === o[0], function () {
          p.style = o[0]; window.Bridge.savePrefs(); window.Bridge.applyThemeAndAppearance(); rebuild();
        }));
      });
      wrap.appendChild(gSt);
      wrap.appendChild(makeCaption('A: 뒤 화면을 굴절하는 글래스. G: 블러가 있는 반투명 알약, 미디어 플레이어형 재생 화면과 웨이브 재생 바. 안드로이드: Material 3 Expressive 도형·움직임에 AI 그라데이션을 더한 톤 표면.'));

      // 4x2 Exact Accent Color Grid (per-source customization: local / spotify / ytm / tidal)
      if (!p.accentBySource || typeof p.accentBySource !== 'object') {
        p.accentBySource = { local: p.accent || 'red', spotify: 'green', ytm: 'red', tidal: 'teal' };
      }
      if (!p.accentBySource.tidal) p.accentBySource.tidal = 'teal';
      if (!editingAccentSrc) editingAccentSrc = p.source || 'local';
      var gAc = makeGroup('소스별 강조 색상');
      gAc.appendChild(makePillLabel('대상 소스'));
      gAc.appendChild(makePillSelector([['local', '내 기기 음악'], ['spotify', 'Spotify'], ['ytm', 'YouTube Music'], ['tidal', 'TIDAL']], editingAccentSrc, function (sv) {
        editingAccentSrc = sv;
        rebuild();
      }));
      // the Android style has its own colour system and solid surfaces: accent and glass options do not apply to it
      var isAndroidStyle = p.style === 'e';
      var curSrcAccent = p.accentBySource[editingAccentSrc] || p.accent || 'red';
      var grid = document.createElement('div'); grid.className = 'accent-grid-4';
      [
        ['red', '프리즘 레드', '#e92d44'], ['blue', '블루', '#387aff'], ['violet', '바이올렛', '#7b61ff'], ['teal', '민트', '#0fb59d'],
        ['green', '그린', '#28b457'], ['orange', '오렌지', '#f26d21'], ['pink', '핑크', '#e84593'], ['dynamic', '시스템', window.Bridge.info.accent || '#e92d44']
      ].forEach(function (sw) {
        var sel = curSrcAccent === sw[0];
        var cell = document.createElement('button');
        cell.className = 'accent-cell' + (sel ? ' is-active' : '');
        cell.innerHTML = '<div class="accent-ring" style="border-color:' + (sel ? sw[2] : 'transparent') + '">'
          + '<div class="accent-dot" style="background:' + sw[2] + '">' + (sel ? window.Icons.svg('check') : '') + '</div></div>'
          + '<div class="accent-lbl">' + sw[1] + '</div>';
        cell.onclick = function () {
          p.accentBySource[editingAccentSrc] = sw[0];
          if (editingAccentSrc === 'tidal') { p.tidalAccentCustom = true; p.tidalMaxGold = false; }
          if (editingAccentSrc === (p.source || 'local')) p.accent = sw[0];
          window.Bridge.savePrefs(); window.Bridge.applyThemeAndAppearance(); rebuild();
        };
        grid.appendChild(cell);
      });
      gAc.appendChild(grid);
      if (isAndroidStyle) {
        if (!p.eColorBySource || typeof p.eColorBySource !== 'object') {
          var defEc = p.eColor || 'google';
          p.eColorBySource = { local: defEc, spotify: defEc, ytm: defEc, tidal: defEc };
        }
        if (!p.eColorBySource.tidal) p.eColorBySource.tidal = p.eColor || 'google';
        var curSrcEColor = window.Bridge.activeEColorKey ? window.Bridge.activeEColorKey(editingAccentSrc) : (p.eColorBySource[editingAccentSrc] || p.eColor || 'google');
        var gMain = makeGroup('소스별 메인 색상');
        gMain.appendChild(makePillLabel('대상 소스'));
        gMain.appendChild(makePillSelector([['local', '내 기기 음악'], ['spotify', 'Spotify'], ['ytm', 'YouTube Music'], ['tidal', 'TIDAL']], editingAccentSrc, function (sv) {
          editingAccentSrc = sv;
          rebuild();
        }));
        var mGrid = document.createElement('div'); mGrid.className = 'accent-grid-4 accent-grid-main';
        [['google', 'Google'], ['blue', '블루'], ['indigo', '인디고'], ['pink', '핑크'], ['red', '레드'],
         ['orange', '오렌지'], ['yellow', '옐로'], ['green', '그린'], ['teal', '민트'], ['dynamic', '시스템']].forEach(function (sw) {
          var sel = curSrcEColor === sw[0];
          var pair = window.Bridge.eColorPair(sw[0]);
          var ring = pair ? pair[0] : '#3186ff';
          var paint = pair ? 'linear-gradient(135deg,' + pair[0] + ' 0 52%,' + pair[1] + ')'
            : (sw[0] === 'google' ? 'linear-gradient(135deg,#3186ff,#fc413d 38%,#ffc700 68%,#00af57)' : '#8a8a8e');
          var cell = document.createElement('button');
          cell.className = 'accent-cell' + (sel ? ' is-active' : '');
          cell.setAttribute('data-ecolor', sw[0]);
          cell.innerHTML = '<div class="accent-ring" style="border-color:' + (sel ? ring : 'transparent') + '">'
            + '<div class="accent-dot" style="background:' + paint + '">' + (sel ? window.Icons.svg('check') : '') + '</div></div>'
            + '<div class="accent-lbl">' + sw[1] + '</div>';
          cell.onclick = function () {
            p.eColorBySource[editingAccentSrc] = sw[0];
            if (editingAccentSrc === 'tidal') { p.tidalEColorCustom = true; p.tidalMaxGold = false; }
            if (editingAccentSrc === (p.source || 'local')) p.eColor = sw[0];
            window.Bridge.savePrefs(); window.Bridge.applyThemeAndAppearance(); rebuild();
          };
          mGrid.appendChild(cell);
        });
        gMain.appendChild(mGrid);
        wrap.appendChild(gMain);
        wrap.appendChild(makeCaption('내 기기 음악 · Spotify · YouTube Music · TIDAL별로 안드로이드 스타일 메인 색상을 다르게 고를 수 있어요. Google을 고르면 여러 제품 색을 함께 써요.'));
      }
      if (!isAndroidStyle) {
        wrap.appendChild(gAc);
        wrap.appendChild(makeCaption('내 기기 음악, Spotify, YouTube Music, TIDAL 각각 다른 강조 색상을 고를 수 있어요.'));
      }

      // Interface Group (하단 컨트롤 높이 0~24dp)
      var gUi = makeGroup('인터페이스');
      gUi.appendChild(makeFullSlider('chevronDown', '하단 컨트롤 높이', 0, 24, Number(p.raiseDp || 0), function (v) { return v + ' dp'; }, function (v) {
        p.raiseDp = v; window.Bridge.savePrefs(); window.Bridge.applyThemeAndAppearance();
      }));
      wrap.appendChild(gUi);
      wrap.appendChild(makeCaption('하단 음악 바를 화면 아래 가장자리에서 얼마나 띄울지 정해요.'));

      // Glass Transparency continuous slider (snaps near 0.5)
      var gLv = makeGroup('');
      gLv.appendChild(makeFullSlider('edit', '글래스 투명도', 0, 100, Math.round((p.glassT || 0.5) * 100), function (v) { return glassLabel(v / 100); }, function (v) {
        var t = v / 100;
        if (Math.abs(t - 0.5) < 0.03) t = 0.5;
        p.glassT = t; window.Bridge.savePrefs(); window.Bridge.applyThemeAndAppearance();
      }));
      if (!isAndroidStyle) wrap.appendChild(gLv);

      // Glass Master Effect Toggle
      var gFx = makeGroup('효과');
      gFx.appendChild(makeToggleRow('sparkle', '글래스 효과', '', p.glassEnabled !== false, function (v) {
        p.glassEnabled = v; window.Bridge.savePrefs(); window.Bridge.applyThemeAndAppearance();
      }));
      if (!isAndroidStyle) wrap.appendChild(gFx);
      if (!isAndroidStyle) wrap.appendChild(makeCaption('끄면 굴절·렌즈 효과 대신 단순한 반투명 효과를 사용해요.'));

    // ------------------------------------------------------------ 5. 콘텐츠 (ContentPage — ALL 4 GROUPS!)
    } else if (key === 'content') {
      var gH = makeGroup('홈 섹션');
      gH.appendChild(makeToggleRow('recap', '홈 화면에 리캡 표시', '', p.homeRecap !== false, function (v) { p.homeRecap = v; window.Bridge.savePrefs(); }));
      gH.appendChild(makeToggleRow('artist', '자주 듣는 아티스트', '', p.homeArtists !== false, function (v) { p.homeArtists = v; window.Bridge.savePrefs(); }));
      wrap.appendChild(gH);

      var gD = makeGroup('내 기기 음악');
      gD.appendChild(makeNavRow('folder', '음악 폴더 추가 및 스캔', window.LocalMusic.tracks.length + '곡', function () {
        addLocalFolderAndScan().then(rebuild);
      }));
      gD.appendChild(makeToggleRow('album', '여러 디스크 앨범 하나로 묶기', '', p.mergeDiscs !== false, function (v) {
        p.mergeDiscs = v; window.Bridge.savePrefs(); window.LocalMusic.rebuildIndexes();
      }));
      wrap.appendChild(gD);
      wrap.appendChild(makeCaption('“제목 Disc 1”, “제목 CD2”, “제목 (디스크 3)”처럼 디스크 번호가 붙은 앨범을 “제목” 하나로 묶고, 안의 곡은 디스크 순서대로 보여줘요.'));

      var titles = { posters: '최근 추가 앨범 (포스터)', foryou: '나를 위한 추천 곡', unified: '공용 플레이리스트', artists: '자주 듣는 아티스트' };
      var order = Array.isArray(p.homeOrder) && p.homeOrder.length ? p.homeOrder.slice() : ['posters', 'foryou', 'unified', 'artists'];
      var gO = makeGroup('홈 표시 순서');
      order.forEach(function (secKey, idx) {
        var row = document.createElement('div'); row.className = 'oneui-row no-icon';
        row.innerHTML = '<div class="oneui-row-left"><div class="oneui-row-title">' + esc(titles[secKey] || secKey) + '</div></div>';
        var r = document.createElement('div'); r.className = 'oneui-row-right';
        var up = document.createElement('button'); up.className = 'order-btn'; up.disabled = idx === 0;
        up.innerHTML = window.Icons.svg('chevronDown'); up.style.transform = 'rotate(180deg)';
        up.onclick = function () { var t = order[idx]; order[idx] = order[idx - 1]; order[idx - 1] = t; p.homeOrder = order; window.Bridge.savePrefs(); rebuild(); };
        var dn = document.createElement('button'); dn.className = 'order-btn'; dn.disabled = idx === order.length - 1;
        dn.innerHTML = window.Icons.svg('chevronDown');
        dn.onclick = function () { var t = order[idx]; order[idx] = order[idx + 1]; order[idx + 1] = t; p.homeOrder = order; window.Bridge.savePrefs(); rebuild(); };
        r.appendChild(up); r.appendChild(dn); row.appendChild(r); gO.appendChild(row);
      });
      wrap.appendChild(gO);

      var gR = makeGroup('');
      gR.appendChild(makeClickRow('refresh', '기본 순서로 되돌리기', '', function () {
        p.homeOrder = ['posters', 'foryou', 'unified', 'artists']; window.Bridge.savePrefs(); rebuild();
      }));
      wrap.appendChild(gR);

    // ------------------------------------------------------------ 6. 재생 (PlaybackPage — ALL 5 GROUPS!)
    } else if (key === 'playback') {
      var gDev = makeGroup('Spotify Connect 기기');
      if (!window.Spotify.isConnected()) {
        gDev.appendChild(makeSimpleRow('device', '먼저 Spotify를 연결해 주세요', '', ''));
      } else {
        var loadRow = makeSimpleRow('device', '기기 불러오는 중…', '', '');
        gDev.appendChild(loadRow);
        window.Spotify.getDevices().then(function (devs) {
          loadRow.remove();
          if (!devs.length) gDev.appendChild(makeSimpleRow('device', '기기를 찾지 못했어요. 먼저 기기에서 Spotify를 열어 주세요.', '', ''));
          else devs.forEach(function (dv) {
            gDev.appendChild(makeOptionRow(dv.name + '  ·  ' + (dv.type || 'Connect'), !!dv.is_active, function () {
              window.Spotify.activeDeviceId = dv.id; window.Bridge.toast(dv.name + ' 기기로 전환했어요'); rebuild();
            }));
          });
        });
      }
      wrap.appendChild(gDev);

      var gOpen = makeGroup('');
      gOpen.appendChild(makeNavRow('spotify', 'Spotify 앱 열기', '', function () { window.Bridge.invoke('sys.openExternal', { url: 'https://open.spotify.com/' }).catch(function () {}); }));
      wrap.appendChild(gOpen);

      var gSc = makeGroup('재생 화면');
      gSc.appendChild(makeToggleRow('ytm', 'YouTube Music 광고 차단 · 자동 건너뛰기', '', p.ytmAdBlock !== false, function (v) { p.ytmAdBlock = v; window.Bridge.savePrefs(); window.YouTubeMusic.setAdBlock(v); }, '#ff2d55'));
      gSc.appendChild(makeToggleRow('album', '일시정지하면 앨범 아트 축소', '', p.shrinkPaused !== false, function (v) { p.shrinkPaused = v; window.Bridge.savePrefs(); }));
      gSc.appendChild(makeToggleRow('info', '남은 시간 대신 곡 전체 길이 표시', '', !!p.showTotal, function (v) { p.showTotal = v; window.Bridge.savePrefs(); }));
      gSc.appendChild(makeNavRow('eq', '이퀄라이저', d.eqEnabled ? '켜짐' : '꺼짐', function () { window.App.pushView('settings_sub', { key: 'eq' }); }));
      wrap.appendChild(gSc);

      var gOv = makeGroup('기기 간 이어듣기');
      gOv.appendChild(makeToggleRow('override', '오버라이드 (다른 기기 프리즘으로 전환)', '같은 보안 키를 쓰는 프리즘 간에 Spotify · YouTube Music · TIDAL과 내 기기 음악(로컬 뮤직 셰어 암호화 스트리밍)을 보냅니다', p.overrideEnabled === true, function (v) {
        p.overrideEnabled = v; window.Bridge.savePrefs();
        if (window.Player && window.Player.syncOverrideConfig) window.Player.syncOverrideConfig();
        if (v) ensureOvPasskey();
      }));
      var ovKeyWrap = document.createElement('div');
      ovKeyWrap.className = 'set-input-row';
      ovKeyWrap.innerHTML = '<div class="oneui-row no-icon"><div class="oneui-row-left"><div class="oneui-row-title">오버라이드 보안 키</div><div class="oneui-row-sub" id="ov-key-state">확인 중…</div></div></div>'
        + '<div class="set-input-box"><input id="ov-passkey" class="glass-input ov-passkey" type="password" maxlength="128" autocomplete="off" spellcheck="false" placeholder="6자 이상 (모든 기기에 같은 키)">'
        + '<button class="pill-btn" id="btn-ov-key-show">보기</button><button class="pill-btn" id="btn-ov-key-gen">자동 생성</button>'
        + '<button class="pill-btn" id="btn-ov-key-copy">복사</button><button class="pill-btn is-accent" id="btn-ov-key-save">저장</button></div>';
      var ovKeyInput = ovKeyWrap.querySelector('#ov-passkey');
      var ovKeyState = ovKeyWrap.querySelector('#ov-key-state');
      var showOvKeyState = function (has) { ovKeyState.textContent = has ? '설정됨' : '미설정 — 키를 입력해야 동작합니다'; };
      var showOvKey = function (on) { ovKeyInput.type = on ? 'text' : 'password'; ovKeyWrap.querySelector('#btn-ov-key-show').textContent = on ? '숨기기' : '보기'; };
      var makeOvKey = function () {
        var abc = '23456789ABCDEFGHJKLMNPQRSTUVWXYZ', r = new Uint8Array(12), out = '';
        window.crypto.getRandomValues(r);
        for (var i = 0; i < 12; i++) out += (i && i % 4 === 0 ? '-' : '') + abc.charAt(r[i] % 32);
        return out;
      };
      var ensureOvPasskey = function () {
        window.Bridge.invoke('hasOverridePasskey').then(function (has) {
          if (has) return;
          if (!ovKeyInput.value) ovKeyInput.value = makeOvKey();
          showOvKey(true);
          ovKeyInput.focus();
          window.Bridge.toast('보안 키를 저장해야 오버라이드가 동작해요');
        }).catch(function () {});
      };
      window.Bridge.invoke('get_override_passkey').then(function (v) { ovKeyInput.value = v || ''; showOvKeyState(!!v); }).catch(function () { showOvKeyState(false); });
      ovKeyWrap.querySelector('#btn-ov-key-show').onclick = function () { showOvKey(ovKeyInput.type === 'password'); };
      ovKeyWrap.querySelector('#btn-ov-key-gen').onclick = function () { ovKeyInput.value = makeOvKey(); showOvKey(true); };
      ovKeyWrap.querySelector('#btn-ov-key-copy').onclick = function () {
        if (!ovKeyInput.value.trim()) return;
        navigator.clipboard.writeText(ovKeyInput.value.trim()).then(function () { window.Bridge.toast('보안 키를 복사했어요'); }).catch(function () { window.Bridge.toast('복사하지 못했어요'); });
      };
      ovKeyWrap.querySelector('#btn-ov-key-save').onclick = function () {
        var v = ovKeyInput.value.trim();
        if (v && v.length < 6) { window.Bridge.toast('키는 6자 이상이어야 해요'); return; }
        window.Bridge.invoke('set_override_passkey', { val: v }).then(function () {
          showOvKeyState(!!v);
          if (window.Player && window.Player.syncOverrideConfig) window.Player.syncOverrideConfig();
          window.Bridge.invoke('override.probe').catch(function () {});
          window.Bridge.toast(v ? '보안 키를 저장했어요' : '보안 키를 지웠어요');
        }).catch(function () { window.Bridge.toast('보안 키를 저장하지 못했어요'); });
      };
      gOv.appendChild(ovKeyWrap);
      gOv.appendChild(makeToggleRow('chevronUp', '백그라운드(트레이) 오버라이드 자동 열기', '창을 닫아도 트레이에서 대기하며 다른 기기에서 오버라이드를 보내면 자동으로 앱을 열고 재생합니다', !!p.overrideBgOpen, function (v) {
        p.overrideBgOpen = v; window.Bridge.savePrefs();
        window.Bridge.invoke('override.setBgPolicy', { enabled: v }).catch(function () {});
      }));
      var ovHostsWrap = document.createElement('div');
      ovHostsWrap.className = 'set-input-row';
      ovHostsWrap.innerHTML = '<div class="oneui-row no-icon"><div class="oneui-row-left"><div class="oneui-row-title">직접 연결 / Tailscale / VPN IP</div><div class="oneui-row-sub">동일 망 외에도 Tailscale(100.x) · VPN IP를 자동/수동 탐색합니다</div></div></div>'
        + '<div class="set-input-box"><input id="ov-custom-hosts" class="glass-input" type="text" placeholder="쉼표 구분 입력 (예: 100.64.0.12, 192.168.0.15)" value="' + esc(p.overrideCustomHosts || '') + '">'
        + '<button class="pill-btn is-accent" id="btn-ov-hosts-save">적용</button></div>';
      ovHostsWrap.querySelector('#btn-ov-hosts-save').onclick = function () {
        p.overrideCustomHosts = ovHostsWrap.querySelector('#ov-custom-hosts').value.trim();
        window.Bridge.savePrefs();
        if (window.Player && window.Player.syncOverrideConfig) window.Player.syncOverrideConfig();
        window.Bridge.invoke('override.probe').catch(function () {});
        window.Bridge.toast('오버라이드 연결 주소를 저장했어요');
      };
      gOv.appendChild(ovHostsWrap);
      // B1A3: how this PC appears on your other devices
      var ovIcons = [['', '자동 (PC)'], ['pc', 'PC'], ['phone', '휴대폰'], ['foldable', '폴더블'], ['tablet', '태블릿'], ['watch', '워치']];
      var ovOwnWrap = document.createElement('div');
      ovOwnWrap.className = 'set-input-row';
      ovOwnWrap.innerHTML = '<div class="oneui-row no-icon"><div class="oneui-row-left"><div class="oneui-row-title">이 기기 이름 · 아이콘</div><div class="oneui-row-sub">다른 기기에 이렇게 보여요. 이름을 비워 두면 PC 이름을 써요</div></div></div>'
        + '<div class="set-input-box"><input id="ov-own-name" class="glass-input" type="text" maxlength="40" placeholder="' + esc((window.Bridge.info && window.Bridge.info.machine) || 'Prism PC') + '" value="' + esc(p.overrideDeviceName || '') + '">'
        + '<select id="ov-own-icon" class="glass-input" style="max-width:130px">' + ovIcons.map(function (o) { return '<option value="' + o[0] + '"' + ((p.overrideDeviceIcon || '') === o[0] ? ' selected' : '') + '>' + o[1] + '</option>'; }).join('') + '</select>'
        + '<button class="pill-btn is-accent" id="btn-ov-own-save">적용</button></div>';
      ovOwnWrap.querySelector('#btn-ov-own-save').onclick = function () {
        p.overrideDeviceName = ovOwnWrap.querySelector('#ov-own-name').value.trim().slice(0, 40);
        p.overrideDeviceIcon = ovOwnWrap.querySelector('#ov-own-icon').value;
        window.Bridge.savePrefs();
        if (window.Player && window.Player.syncOverrideConfig) window.Player.syncOverrideConfig();
        window.Bridge.invoke('override.probe').catch(function () {});
        window.Bridge.toast('이 기기 이름과 아이콘을 저장했어요');
      };
      gOv.appendChild(ovOwnWrap);
      wrap.appendChild(gOv);

      var gBpa = makeGroup('비트퍼펙트 어시스트');
      gBpa.appendChild(makeNavRow('sparkle', '비트퍼펙트 어시스트', bpaSummary(), function () { window.App.pushView('settings_sub', { key: 'bitperfect' }); }));
      wrap.appendChild(gBpa);

    // ------------------------------------------------------------ 7. 비트퍼펙트 어시스트 메인 (BitPerfectAssistPage)
    } else if (key === 'bitperfect') {
      var cur = window.Player.currentTrack;
      var srcName = !cur ? '대기 중' : (cur.source === 'spotify' ? 'Spotify' : (cur.source === 'ytm' ? 'YouTube Music' : (cur.source === 'tidal' ? 'TIDAL' : (cur.isLocalShare ? '뮤직 셰어 (내 기기)' : '내 기기 음악'))));
      var procName = d.bitPerfect ? '비트퍼펙트 바이패스' : (d.enabled ? ('DSP · ' + (d.filter || 'sharp').toUpperCase()) : '시스템 기본 출력');
      var outSpec = cur ? (window.DSP.evaluateHiRes(cur).spec || 'Windows 기본 오디오 출력') : 'Windows 기본 오디오 출력';

      var gSig = makeGroup('오디오 신호 경로');
      var sp = document.createElement('div'); sp.className = 'sig-path';
      sp.innerHTML = '<div class="sig-step"><div class="sig-dot">' + window.Icons.svg('music') + '</div><div><div class="sig-k">소스</div><div class="sig-v">' + esc(srcName) + '</div></div></div>'
        + '<div class="sig-conn"></div>'
        + '<div class="sig-step"><div class="sig-dot' + (d.enabled || d.bitPerfect ? ' is-active' : '') + '">' + window.Icons.svg('eq') + '</div><div><div class="sig-k">오디오 처리</div><div class="sig-v">' + esc(procName) + '</div></div></div>'
        + '<div class="sig-conn"></div>'
        + '<div class="sig-step"><div class="sig-dot is-active">' + window.Icons.svg('device') + '</div><div><div class="sig-k">출력 기기</div><div class="sig-v">' + esc(outSpec) + '</div></div></div>';
      gSig.appendChild(sp);
      wrap.appendChild(gSig);

      var gMain = makeGroup('음질 향상');
      gMain.appendChild(makeToggleRow('sparkle', '비트퍼펙트 음질 향상', '다중대역 고역 복원 · 다이내믹 레인지 확장', !!d.enabled, function (v) {
        d.enabled = v; window.Bridge.savePrefs(); window.DSP.apply(); rebuild();
      }));
      gMain.appendChild(makeToggleRow('edit', 'Hi-Res 커버 글로우', 'Hi-Res 재생 시 커버 외곽 글로우와 울트라 배경 효과 표시', d.hiResGlow !== false, function (v) {
        d.hiResGlow = v; window.Bridge.savePrefs();
      }));
      wrap.appendChild(gMain);

      var gSub = makeGroup('세부 설정');
      gSub.appendChild(makeNavRow('device', '오디오 출력 및 하드웨어 설정', d.bitPerfect ? '켜짐' : '꺼짐', function () { window.App.pushView('settings_sub', { key: 'dsp_dac' }); }));
      gSub.appendChild(makeNavRow('eq', '사운드 세부 조정', dspActiveCount(), function () { window.App.pushView('settings_sub', { key: 'dsp_sound' }); }));
      gSub.appendChild(makeNavRow('sparkle', '보정 프로파일 및 상세 튜닝', d.enabled ? (d.strength + '%') : '꺼짐', function () { window.App.pushView('settings_sub', { key: 'dsp_tuning' }); }));
      gSub.appendChild(makeNavRow('eq', '이퀄라이저 (10밴드)', d.eqEnabled ? '켜짐' : '꺼짐', function () { window.App.pushView('settings_sub', { key: 'eq' }); }));
      wrap.appendChild(gSub);

    // ------------------------------------------------------------ 7-1. 오디오 출력 및 하드웨어 설정 (BitPerfectDacPage)
    } else if (key === 'dsp_dac') {
      var gDac = makeGroup('하드웨어 출력');
      gDac.appendChild(makeToggleRow('device', '비트퍼펙트 바이패스 모드', '모든 EQ/DSP 효과를 우회하고 원음 경로 유지', !!d.bitPerfect, function (v) {
        d.bitPerfect = v; window.Bridge.savePrefs(); window.DSP.apply(); rebuild();
      }));
      wrap.appendChild(gDac);

      var gCfg = makeGroup('출력 모드');
      gCfg.appendChild(makePillLabel('출력 모드'));
      gCfg.appendChild(makePillSelector([['auto', '자동 (비트퍼펙트)'], ['direct', '다이렉트'], ['fixed', '고정 볼륨'], ['float', '고해상도 32-bit Float']], d.outputMode || 'auto', function (v) {
        d.outputMode = v; window.Bridge.savePrefs(); rebuild();
      }));
      gCfg.appendChild(makePillLabel('목표 샘플레이트'));
      gCfg.appendChild(makePillSelector([[0, '원본 자동'], [44100, '44.1 kHz'], [48000, '48 kHz'], [96000, '96 kHz'], [192000, '192 kHz'], [384000, '384 kHz']], Number(d.sampleRate || 0), function (v) {
        d.sampleRate = v; window.Bridge.savePrefs(); rebuild();
      }));
      gCfg.appendChild(makePillLabel('버퍼 지연 시간'));
      gCfg.appendChild(makePillSelector([[20, '저지연 (20 ms)'], [45, '표준 (45 ms)'], [90, '안정 (90 ms)']], Number(d.bufferMs || 45), function (v) {
        d.bufferMs = v; window.Bridge.savePrefs(); rebuild();
      }));
      wrap.appendChild(gCfg);
      wrap.appendChild(makeCaption('기기 음악을 리샘플링·효과 없이 원음 그대로 출력하도록 구성해요. 비트퍼펙트 바이패스가 켜져 있는 동안 이퀄라이저와 DSP 처리는 비활성화됩니다.'));

    // ------------------------------------------------------------ 7-2. 사운드 세부 조정 (BitPerfectDspPage)
    } else if (key === 'dsp_sound') {
      var gFilt = makeGroup('오버샘플링 필터');
      gFilt.appendChild(makePillLabel('디더링 (Dithering)'));
      gFilt.appendChild(makePillSelector([['off', '끄기'], ['tpdf', 'TPDF'], ['ns', '노이즈 셰이핑']], d.dither || 'tpdf', function (v) {
        d.dither = v; window.Bridge.savePrefs(); window.DSP.apply(); rebuild();
      }));
      gFilt.appendChild(makePillLabel('오버샘플링 필터'));
      gFilt.appendChild(makePillSelector([['sharp', '샤프 롤오프'], ['slow', '슬로우 롤오프'], ['min', '미니멈 페이즈']], d.filter || 'sharp', function (v) {
        d.filter = v; window.Bridge.savePrefs(); window.DSP.apply(); rebuild();
      }));
      wrap.appendChild(gFilt);

      var gDsp = makeGroup('사운드 세부 조정');
      gDsp.appendChild(makeToggleRow('sparkle', '블루투스 이어폰 치찰음 완화', '5~8 kHz 대역의 날카로운 고역 피크를 부드럽게 다듬어요', d.sibilanceSmooth !== false, function (v) { d.sibilanceSmooth = v; window.Bridge.savePrefs(); window.DSP.apply(); }));
      gDsp.appendChild(makeToggleRow('eq', '음량 평준화 (ReplayGain)', '', !!d.replayGain, function (v) { d.replayGain = v; window.Bridge.savePrefs(); window.DSP.apply(); }));
      gDsp.appendChild(makeToggleRow('sparkle', '헤드폰 크로스피드', '', !!d.crossfeed, function (v) { d.crossfeed = v; window.Bridge.savePrefs(); window.DSP.apply(); }));
      gDsp.appendChild(makeToggleRow('volume', '모노 다운믹스', '', !!d.mono, function (v) { d.mono = v; window.Bridge.savePrefs(); window.DSP.apply(); }));
      gDsp.appendChild(makeFullSlider('eq', '좌/우 채널 밸런스', -100, 100, Number(d.balance || 0), formatBalance, function (v) {
        var b = Math.abs(v) < 6 ? 0 : v;
        d.balance = b; window.Bridge.savePrefs(); window.DSP.apply();
      }));
      wrap.appendChild(gDsp);

    // ------------------------------------------------------------ 7-3. 보정 프로파일 및 상세 튜닝 (BitPerfectTuningPage — ALL 6 SLIDERS!)
    } else if (key === 'dsp_tuning') {
      var gCurve = makeGroup('실시간 주파수 응답');
      var cv = document.createElement('canvas'); cv.className = 'dsp-curve-canvas'; cv.height = 144;
      cv.style.margin = '14px 14px 8px'; cv.style.width = 'calc(100% - 28px)';
      gCurve.appendChild(cv);
      var redraw = function () { window.DSP.apply(); window.DSP.drawCurve(cv); };

      var ab = document.createElement('button');
      ab.className = 'ab-full-btn';
      ab.textContent = '길게 눌러 원음(Bypass)과 실시간 비교';
      ab.onpointerdown = function () { ab.classList.add('is-bypass'); ab.textContent = '원음 재생 중 (Bypass)'; window.DSP.setBypass(true); redraw(); };
      ab.onpointerup = ab.onpointerleave = function () { ab.classList.remove('is-bypass'); ab.textContent = '길게 눌러 원음(Bypass)과 실시간 비교'; window.DSP.setBypass(false); redraw(); };
      gCurve.appendChild(ab);
      wrap.appendChild(gCurve);

      var gProf = makeGroup('보정 프로파일');
      gProf.appendChild(makePillSelector([['natural', '내추럴'], ['studio', '스튜디오 마스터'], ['vocal', '보컬 클리어'], ['air', '하이레즈 에어'], ['custom', '사용자 지정']], d.profile || 'natural', function (v) {
        if (!d.enabled) d.enabled = true;
        window.DSP.applyProfile(v); rebuild();
      }));
      gProf.appendChild(makePillLabel('하모닉 익사이터 모드'));
      gProf.appendChild(makePillSelector([['off', '끄기'], ['studio', '스튜디오'], ['crystal', '크리스탈'], ['warm', '진공관 웜']], d.harmonicMode || 'studio', function (v) {
        d.harmonicMode = v; window.Bridge.savePrefs(); redraw(); rebuild();
      }));
      wrap.appendChild(gProf);

      var gTune = makeGroup('상세 보정 강도');
      [
        ['strength', '전체 보정 강도'],
        ['air', '고역 하모닉 복원 (8–20 kHz)'],
        ['dyn', '다이내믹 레인지 확장'],
        ['vocal', '보컬·중역 명료도'],
        ['bass', '서브베이스 깊이'],
        ['space', '스테레오 공간감 확장']
      ].forEach(function (pair) {
        gTune.appendChild(makeFullSlider('', pair[1], 0, 100, Number(d[pair[0]] != null ? d[pair[0]] : 50), function (v) { return v + '%'; }, function (v) {
          d[pair[0]] = v; d.profile = 'custom'; window.Bridge.savePrefs(); redraw();
        }));
      });
      gTune.appendChild(makeToggleRow('eq', '소프트 리미터', '', d.limiter !== false, function (v) { d.limiter = v; window.Bridge.savePrefs(); redraw(); }));
      gTune.appendChild(makeToggleRow('device', '출력 기기별 설정 자동 기억', '', d.perDevice !== false, function (v) { d.perDevice = v; window.Bridge.savePrefs(); }));
      wrap.appendChild(gTune);

      requestAnimationFrame(redraw);

    // ------------------------------------------------------------ 8. 이퀄라이저 (EqPage — Exact 9 Eq.java Presets!)
    } else if (key === 'eq') {
      var gUse = makeGroup('');
      gUse.appendChild(makeToggleRow('eq', '이퀄라이저 사용', '', !!d.eqEnabled, function (v) { d.eqEnabled = v; window.Bridge.savePrefs(); window.DSP.apply(); }));
      wrap.appendChild(gUse);

      var gBands = makeGroup('10밴드');
      var eqg = document.createElement('div'); eqg.className = 'eq-grid';
      window.DSP.EQ_FREQS.forEach(function (f, idx) {
        var col = document.createElement('div'); col.className = 'eq-col';
        var val = Number((d.eqBands && d.eqBands[idx]) || 0);
        var dl = document.createElement('div'); dl.className = 'eq-db'; dl.textContent = (val > 0 ? '+' : '') + val;
        var sl = document.createElement('input'); sl.type = 'range'; sl.min = '-12'; sl.max = '12'; sl.step = '0.5'; sl.value = String(val); sl.className = 'eq-vslider';
        sl.oninput = function () { d.eqBands[idx] = Number(sl.value); d.eqPreset = -1; dl.textContent = (sl.value > 0 ? '+' : '') + sl.value; window.Bridge.savePrefs(); window.DSP.apply(); };
        var fl = document.createElement('div'); fl.className = 'eq-freq'; fl.textContent = f >= 1000 ? (f / 1000) + 'k' : String(f);
        col.appendChild(dl); col.appendChild(sl); col.appendChild(fl); eqg.appendChild(col);
      });
      gBands.appendChild(eqg);
      wrap.appendChild(gBands);

      var gPre = makeGroup('프리셋');
      var curBands = (d.eqBands && d.eqBands.length === 10) ? d.eqBands : [0, 0, 0, 0, 0, 0, 0, 0, 0, 0];
      var matchedPreset = -1;
      window.DSP.EQ_PRESETS.forEach(function (pr, idx) {
        if (matchedPreset < 0 && pr.bands.every(function (b, i) { return Math.abs(b - Number(curBands[i] || 0)) < 0.01; })) matchedPreset = idx;
      });
      d.eqPreset = matchedPreset;
      window.DSP.EQ_PRESETS.forEach(function (pr, idx) {
        gPre.appendChild(makeOptionRow(pr.name, matchedPreset === idx, function () { window.DSP.applyEqPreset(idx); rebuild(); }));
      });
      if (matchedPreset < 0) gPre.appendChild(makeOptionRow('사용자 지정', true, function () {}));
      wrap.appendChild(gPre);
      wrap.appendChild(makeCaption('기기 음악 재생에 적용돼요. Spotify는 보호된 웹 오디오로 재생돼 이퀄라이저가 적용되지 않아요. 비트퍼펙트 출력 중에는 이퀄라이저를 포함한 모든 처리가 빠져요.'));

    // ------------------------------------------------------------ 9. 가사 (LyricsPage — Exact Settings.java:1018!)
    } else if (key === 'lyrics') {
      var lp = p.lyricsProviders;
      var gL1 = makeGroup('');
      gL1.appendChild(makeToggleRow('lyrics', '온라인 싱크 가사', '', p.lyricsOnline !== false, function (v) { p.lyricsOnline = v; window.Bridge.savePrefs(); }));
      gL1.appendChild(makeToggleRow('explore', '한국어 번역 자막 표시', '', p.lyricsKoTrans !== false, function (v) { p.lyricsKoTrans = v; window.Bridge.savePrefs(); window.Lyrics.clearCache(); }));
      gL1.appendChild(makeToggleRow('info', '나무위키 실시간 번역 가사', '', !!lp.namuwiki, function (v) { lp.namuwiki = v; window.Bridge.savePrefs(); window.Lyrics.clearCache(); }));
      gL1.appendChild(makeToggleRow('download', '가사 저장해 두고 바로 불러오기', '', p.lyricsKeep !== false, function (v) { p.lyricsKeep = v; window.Bridge.savePrefs(); }));
      wrap.appendChild(gL1);
      wrap.appendChild(makeCaption('기계 번역 대신, 자막 소스에 한국어 번역 자막이 함께 포함된 경우에만 원문 아래에 작게 표시해요.'));
      wrap.appendChild(makeCaption('한 번 불러온 가사는 이 PC에 저장해 두고 다음에는 로딩 없이 바로 보여 줘요. 가사 캐시를 비우면 함께 지워져요.'));
      wrap.appendChild(makeCaption('기본은 꺼짐입니다. 켜면 외국어 가사에 번역 자막이 없을 때 나무위키 문서의 가사·번역을 실시간으로 매칭해 표시해요.'));

      var gLp = makeGroup('가사 조회 소스');
      gLp.appendChild(makePillLabel('우선 제공처'));
      gLp.appendChild(makePillSelector([['auto', '자동']].concat(window.Lyrics.allProviders().map(function (pv) { return [pv.id, pv.name]; })),
        p.lyricsPriority || 'auto', function (v) {
        p.lyricsPriority = v; window.Bridge.savePrefs(); window.Lyrics.clearCache(); rebuild();
      }));
      // B1A1: every source (incl. the word-synced Apple/QQ ones BitChord uses) can be turned on / off
      window.Lyrics.allProviders().forEach(function (pv) {
        if (pv.id === 'namuwiki') return;   // its own switch above
        gLp.appendChild(makeToggleRow('music', pv.name + (pv.word ? ' · 단어 싱크' : ''), '', window.Lyrics.providerOn(pv.id), function (v) {
          lp[pv.id] = v; window.Bridge.savePrefs(); window.Lyrics.clearCache();
        }));
      });
      wrap.appendChild(gLp);

      var gLc = makeGroup('');
      gLc.appendChild(makeClickRow('trash', '가사 캐시 비우기', '', function () { window.Lyrics.clearCache(); window.Bridge.toast('지웠어요'); }));
      wrap.appendChild(gLc);
      wrap.appendChild(makeCaption('켜면 가사를 찾기 위해 곡 제목·아티스트·앨범·길이가 선택한 온라인 가사 소스(LRCLIB 등)로 전송돼요.'));

    // ------------------------------------------------------------ 10. 저장 공간 관리 (StoragePage)
    } else if (key === 'storage') {
      var gStg = makeGroup('이미지 캐시');
      var szRow = makeSimpleRow('folder', '크기', '', '계산 중…');
      gStg.appendChild(szRow);
      var updateSz = function () {
        window.Bridge.invoke('cache.size').then(function (bytes) {
          var s = szRow.querySelector('strong'); if (s) s.textContent = formatBytes(bytes);
        }).catch(function () {});
      };
      gStg.appendChild(makeClickRow('trash', '캐시 지우기', '', function () {
        window.Bridge.invoke('cache.clear').then(function () { window.Lyrics.clearCache(); window.Bridge.toast('지웠어요'); updateSz(); });
      }));
      wrap.appendChild(gStg);
      updateSz();

    // ------------------------------------------------------------ 11. 정보 (AboutPage)
    } else {
      var curVer = (window.Bridge.info && window.Bridge.info.version) || '9.5 A1B7';
      var gAb = makeGroup('');
      gAb.appendChild(makeSimpleRow('info', '버전', '', curVer));
      gAb.appendChild(makeSimpleRow('music', '음악 서비스', '', 'Spotify · YouTube Music · 내 기기 음악'));
      gAb.appendChild(makeSimpleRow('lyrics', '가사', '', 'LRCLIB · NetEase · QQ · Kugou · SimpMusic · lyrics.ovh'));
      wrap.appendChild(gAb);

      var gUpd = makeGroup('업데이트');
      var updRow = makeNavRow('refresh', '업데이트 확인', curVer, function () {
        window.AppUpdate.run(function (text) {
          var rSpan = updRow.querySelector('.oneui-row-right span');
          if (rSpan) rSpan.textContent = text;
        });
      });
      gUpd.appendChild(updRow);
      gUpd.appendChild(makeToggleRow('refresh', '자동으로 업데이트 확인', '', p.autoUpdate !== false, function (v) { p.autoUpdate = v; window.Bridge.savePrefs(); }));
      wrap.appendChild(gUpd);
      wrap.appendChild(makeCaption('새 버전이 있으면 앱 안에서 받아 확인한 뒤 바로 설치하고 다시 시작해요. 설정과 저장한 데이터는 그대로예요.'));

      wrap.appendChild(makeCaption('PC 단축키: Space(재생/정지) · ←/→(이전/다음) · Shift+←/→(5초 탐색) · ↑/↓(음량) · M(음소거) · S(셔플) · R(반복) · P(플레이어) · L(가사) · Q(대기열) · Ctrl+F(검색) · Ctrl+B(사이드바)'));
      wrap.appendChild(makeCaption('프리즘은 독립 앱이며 Spotify와 제휴 관계가 없어요. Spotify는 Spotify AB의 상표예요.'));
    }

    container.appendChild(wrap);
  }

  // ---- Exact Android Widgets.Group Row Factories ----
  function makeGroup(label) {
    var sec = document.createElement('div');
    if (label) { var l = document.createElement('div'); l.className = 'set-sec-lbl'; l.textContent = label; sec.appendChild(l); }
    var box = document.createElement('div'); box.className = 'oneui-group';
    sec.appendChild(box);
    sec.appendChild = function (c) { return box.appendChild(c); };
    return sec;
  }

  function makeCaption(text) {
    var d = document.createElement('div'); d.className = 'set-caption'; d.textContent = text; return d;
  }

  function makeNavRow(icon, title, rightText, onClick, icoColor) {
    var row = document.createElement('div'); row.className = 'oneui-row is-clickable';
    row.innerHTML = '<div class="oneui-row-left"><div class="oneui-ico-bare"' + (icoColor ? (' style="color:' + icoColor + '"') : '') + '>' + window.Icons.svg(icon) + '</div>'
      + '<div class="oneui-row-txt"><div class="oneui-row-title">' + esc(title) + '</div></div></div>'
      + '<div class="oneui-row-right">' + (rightText ? '<span>' + esc(rightText) + '</span>' : '')
      + '<span class="oneui-chev">' + window.Icons.svg('chevronRight') + '</span></div>';
    row.onclick = onClick; return row;
  }

  function makeClickRow(icon, title, rightText, onClick) {
    var row = document.createElement('div'); row.className = 'oneui-row is-clickable';
    row.innerHTML = '<div class="oneui-row-left"><div class="oneui-ico-bare">' + window.Icons.svg(icon) + '</div>'
      + '<div class="oneui-row-txt"><div class="oneui-row-title">' + esc(title) + '</div></div></div>'
      + '<div class="oneui-row-right">' + (rightText ? '<span>' + esc(rightText) + '</span>' : '') + '</div>';
    row.onclick = onClick; return row;
  }

  function makeSimpleRow(icon, title, sub, val, icoColor) {
    var row = document.createElement('div'); row.className = 'oneui-row';
    row.innerHTML = '<div class="oneui-row-left"><div class="oneui-ico-bare"' + (icoColor ? (' style="color:' + icoColor + '"') : '') + '>' + window.Icons.svg(icon) + '</div>'
      + '<div class="oneui-row-txt"><div class="oneui-row-title">' + esc(title) + '</div>' + (sub ? '<div class="oneui-row-sub">' + esc(sub) + '</div>' : '') + '</div></div>'
      + '<div class="oneui-row-right"><strong>' + esc(val) + '</strong></div>';
    return row;
  }

  function makeOptionRow(title, checked, onClick) {
    var row = document.createElement('div'); row.className = 'oneui-row no-icon is-clickable';
    row.innerHTML = '<div class="oneui-row-left"><div class="oneui-row-title">' + esc(title) + '</div></div>'
      + '<div class="oneui-row-right"><div class="oneui-opt-check">' + (checked ? window.Icons.svg('check') : '') + '</div></div>';
    row.onclick = onClick; return row;
  }

  function makeToggleRow(icon, title, sub, val, onChange, icoColor) {
    var row = document.createElement('div'); row.className = 'oneui-row';
    row.innerHTML = '<div class="oneui-row-left"><div class="oneui-ico-bare"' + (icoColor ? (' style="color:' + icoColor + '"') : '') + '>' + window.Icons.svg(icon) + '</div>'
      + '<div class="oneui-row-txt"><div class="oneui-row-title">' + esc(title) + '</div>' + (sub ? '<div class="oneui-row-sub">' + esc(sub) + '</div>' : '') + '</div></div>';
    var r = document.createElement('div'); r.className = 'oneui-row-right';
    r.appendChild(window.Glass.toggle(val, onChange));
    row.appendChild(r); return row;
  }

  function makeFullSlider(icon, title, min, max, val, fmtFn, onInput) {
    var wrap = document.createElement('div'); wrap.className = 'slider-wrap';
    var row = document.createElement('div'); row.className = 'oneui-row' + (icon ? '' : ' no-icon');
    row.style.minHeight = '44px'; row.style.paddingBottom = '2px';
    row.innerHTML = '<div class="oneui-row-left">' + (icon ? '<div class="oneui-ico-bare">' + window.Icons.svg(icon) + '</div>' : '')
      + '<div class="oneui-row-title">' + esc(title) + '</div></div>'
      + '<div class="oneui-row-right"><span class="sl-val">' + esc(fmtFn(val)) + '</span></div>';
    var slBox = document.createElement('div'); slBox.className = 'slider-block';
    var sl = document.createElement('input'); sl.type = 'range'; sl.min = min; sl.max = max; sl.value = val; sl.className = 'prism-range';
    var setFill = function (nv) {
      var pct = Math.max(0, Math.min(100, ((nv - min) / Math.max(1, max - min)) * 100));
      sl.style.setProperty('--pct', pct.toFixed(1) + '%');
    };
    setFill(val);
    sl.oninput = function () { var nv = Number(sl.value); setFill(nv); row.querySelector('.sl-val').textContent = fmtFn(nv); onInput(nv); };
    slBox.appendChild(sl); wrap.appendChild(row); wrap.appendChild(slBox);
    return wrap;
  }

  function makePillLabel(txt) { var d = document.createElement('div'); d.className = 'pill-sub-lbl'; d.textContent = txt; return d; }
  function makePillSelector(items, activeVal, onPick) {
    var row = document.createElement('div'); row.className = 'pill-scroll-row';
    items.forEach(function (it) {
      var b = document.createElement('button'); b.className = 'pill-opt' + (activeVal === it[0] ? ' is-active' : '');
      b.textContent = it[1]; b.onclick = function () { onPick(it[0]); }; row.appendChild(b);
    });
    return row;
  }

  function openTidalQualitySheet(onSaved) {
    if (!window.Tidal) return;
    window.Glass.sheet('스트리밍 음질', function (body, close) {
      var cur = window.Tidal.audioQuality();
      window.Tidal.AUDIO_QUALITIES.forEach(function (q) {
        var b = document.createElement('button');
        b.className = 'btn ' + (cur === q ? 'btn-primary' : 'btn-soft');
        b.style.width = '100%'; b.style.marginBottom = '8px'; b.style.textAlign = 'left';
        b.textContent = window.Tidal.audioQualityLabel(q);
        b.onclick = function () {
          window.Tidal.setAudioQuality(q);
          close();
          if (onSaved) onSaved();
        };
        body.appendChild(b);
      });
    });
  }

  function openTidalClientIdSheet(onSaved) {
    window.Glass.sheet('TIDAL Client ID', function (body, close) {
      var info = document.createElement('div'); info.style.fontSize = '13px'; info.style.color = 'var(--fg-2)'; info.style.marginBottom = '12px';
      info.textContent = 'TIDAL 개발자 대시보드(developer.tidal.com)에 표시된 Client ID를 붙여 넣으세요. PKCE 방식이라 Client Secret은 필요 없어요.';
      var inp = document.createElement('input'); inp.className = 'field-input'; inp.placeholder = 'Client ID 입력…'; inp.value = window.Bridge.prefs.tidalClientId || '';
      var row = document.createElement('div'); row.style.display = 'flex'; row.style.justifyContent = 'flex-end'; row.style.gap = '8px'; row.style.marginTop = '14px';
      var c = document.createElement('button'); c.className = 'btn btn-soft'; c.textContent = '취소'; c.onclick = close;
      var ok = document.createElement('button'); ok.className = 'btn btn-primary'; ok.textContent = '저장';
      ok.onclick = function () {
        window.Bridge.prefs.tidalClientId = inp.value.trim().replace(/[^A-Za-z0-9._-]/g, '');
        window.Bridge.savePrefs(); close(); if (onSaved) onSaved();
      };
      row.appendChild(c); row.appendChild(ok); body.appendChild(info); body.appendChild(inp); body.appendChild(row);
    });
  }

  function openClientIdSheet(onSaved) {
    window.Glass.sheet('Spotify Client ID', function (body, close) {
      var info = document.createElement('div'); info.style.fontSize = '13px'; info.style.color = 'var(--fg-2)'; info.style.marginBottom = '12px';
      info.textContent = 'Spotify 개발자 앱에 표시된 Client ID를 붙여 넣으세요. PKCE 방식이라 Client Secret은 필요 없어요.';
      var inp = document.createElement('input'); inp.className = 'field-input'; inp.placeholder = '0123456789abcdef…'; inp.value = window.Bridge.prefs.spotifyClientId || '';
      var row = document.createElement('div'); row.style.display = 'flex'; row.style.justifyContent = 'flex-end'; row.style.gap = '8px'; row.style.marginTop = '14px';
      var c = document.createElement('button'); c.className = 'btn btn-soft'; c.textContent = '취소'; c.onclick = close;
      var ok = document.createElement('button'); ok.className = 'btn btn-primary'; ok.textContent = '저장';
      ok.onclick = function () {
        window.Bridge.prefs.spotifyClientId = inp.value.trim().replace(/[^A-Za-z0-9]/g, '');
        window.Bridge.savePrefs(); close(); if (onSaved) onSaved();
      };
      row.appendChild(c); row.appendChild(ok); body.appendChild(info); body.appendChild(inp); body.appendChild(row);
    });
  }

  function openCreateUnifiedSheet() {
    window.Glass.sheet('새 공용 플레이리스트', function (body, close) {
      var inp = document.createElement('input'); inp.className = 'field-input'; inp.placeholder = '예: 드라이브 믹스';
      var row = document.createElement('div'); row.style.display = 'flex'; row.style.justifyContent = 'flex-end'; row.style.gap = '8px'; row.style.marginTop = '14px';
      var c = document.createElement('button'); c.className = 'btn btn-soft'; c.textContent = '취소'; c.onclick = close;
      var ok = document.createElement('button'); ok.className = 'btn btn-primary'; ok.textContent = '만들기';
      ok.onclick = function () { if (inp.value.trim()) { var pl = window.Unified.create(inp.value.trim(), ''); close(); window.App.pushView('unified', { id: pl.id }); } };
      row.appendChild(c); row.appendChild(ok); body.appendChild(inp); body.appendChild(row);
      setTimeout(function () { inp.focus(); }, 60);
    });
  }

  function openRenameUnified(pl, container, params) {
    window.Glass.sheet('플레이리스트 편집', function (body, close) {
      var inp = document.createElement('input'); inp.className = 'field-input'; inp.value = pl.name;
      var row = document.createElement('div'); row.style.display = 'flex'; row.style.justifyContent = 'flex-end'; row.style.gap = '8px'; row.style.marginTop = '14px';
      var c = document.createElement('button'); c.className = 'btn btn-soft'; c.textContent = '취소'; c.onclick = close;
      var ok = document.createElement('button'); ok.className = 'btn btn-primary'; ok.textContent = '저장';
      ok.onclick = function () { if (inp.value.trim()) { window.Unified.rename(pl.id, inp.value.trim()); close(); renderUnifiedDetail(container, params); } };
      row.appendChild(c); row.appendChild(ok); body.appendChild(inp); body.appendChild(row);
    });
  }

  function addLocalFolderAndScan() {
    return window.Bridge.invoke('lib.pickFolder').then(function (folder) {
      if (!folder) return;
      var arr = window.Bridge.prefs.localFolders || [];
      if (arr.indexOf(folder) < 0) arr.push(folder);
      window.Bridge.prefs.localFolders = arr;
      window.Bridge.savePrefs();
      return window.LocalMusic.scan(true).then(function (l) { window.Bridge.toast(l.length + '곡 스캔 완료'); });
    });
  }

  window.Pages = {
    renderHome: renderHome, renderExplore: renderExplore, renderLibrary: renderLibrary, renderSearch: renderSearch,
    renderRecent: renderRecent, renderLikedView: renderLikedView, renderArtistsSplit: renderArtistsSplit, renderAlbumsView: renderAlbumsView,
    renderSongsTable: renderSongsTable, renderPlaylistsGrid: renderPlaylistsGrid, openSortMenu: openSortMenu,
    renderAlbumDetail: renderAlbumDetail, renderPlaylistDetail: renderPlaylistDetail,
    renderUnifiedDetail: renderUnifiedDetail, renderArtistDetail: renderArtistDetail,
    renderRecap: renderRecap, renderSettings: renderSettings, renderSettingsSub: renderSettingsSub,
    openCreateUnifiedSheet: openCreateUnifiedSheet
  };
})();
