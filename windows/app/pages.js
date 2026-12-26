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
    if (t <= 0.005) return L('불투명');
    if (Math.abs(t - 0.5) < 0.005) return L('기본');
    return Math.round(t * 100) + '%';
  }

  function formatBalance(b) {
    if (b === 0) return L('중앙');
    return b < 0 ? ('L ' + (-b) + '%') : ('R ' + b + '%');
  }

  function formatBytes(n) {
    n = Number(n || 0);
    return n < 1024 * 1024 ? Math.round(n / 1024) + ' KB' : (n / 1048576).toFixed(1) + ' MB';
  }

  // ---- Shared Rail & Card Builders ----
  function attachRailDrag(rail) {
    var down = false, startX = 0, startScroll = 0, dragged = false, playlistId = null;
    rail.addEventListener('pointerdown', function (e) {
      if (e.button !== 0 || e.target.closest('button')) return;
      down = true; dragged = false; startX = e.clientX; startScroll = rail.scrollLeft; playlistId = e.pointerId;
    });
    rail.addEventListener('pointermove', function (e) {
      if (!down) return;
      var dx = e.clientX - startX;
      if (!dragged && Math.abs(dx) > 6) {
        dragged = true;
        rail.classList.add('is-dragging');
        try { if (playlistId !== null) rail.setPointerCapture(playlistId); } catch (_) {}
      }
      if (dragged) rail.scrollLeft = startScroll - dx;
    });
    var endDrag = function () {
      if (!down) return;
      down = false;
      if (playlistId !== null) {
        try { rail.releasePointerCapture(playlistId); } catch (_) {}
        playlistId = null;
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
      rail.fitArrows = update;   // for cards that are added later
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
    var section = document.createElement('section');
    section.className = 'sec-block';
    if (title) {
      section.innerHTML = '<div class="sec-head"><h2 class="sec-title">' + esc(title) + '</h2>'
        + '<div class="sec-tools">'
        + '<button class="rail-arrow" data-dir="-1">' + window.Icons.svg('chevronLeft') + '</button>'
        + '<button class="rail-arrow" data-dir="1">' + window.Icons.svg('chevronRight') + '</button>'
        + '</div></div>';
    }
    var rail = document.createElement('div');
    rail.className = 'card-rail';
    nodes.forEach(function (n) { rail.appendChild(n); });
    section.appendChild(rail);
    section.querySelectorAll('.rail-arrow').forEach(function (b) {
      b.onclick = function () { rail.scrollBy({ left: Number(b.getAttribute('data-dir')) * 480, behavior: 'smooth' }); };
    });
    attachRailDrag(rail);
    if (title) syncRailArrows(rail, section.querySelector('.sec-tools'));
    return section;
  }

  /** How to get the songs of a card's album or playlist; null for cards that are not a list of songs. */
  function songsLoader(item, kind) {
    if (item.kind === 'smart') {
      var smart = window.Smart.get(String(item.id).slice(6));
      return smart && function () { return Promise.resolve(window.Smart.evaluate(smart)); };
    }
    if (Array.isArray(item.tracks) && item.tracks.length) return function () { return Promise.resolve(item.tracks); };
    kind = item.kind || kind;
    if ((kind !== 'album' && kind !== 'playlist') || !/^(spotify|ytm|tidal)$/.test(item.source) || !(item.rawId || item.id)) return null;
    return function () { return songsOfCollection(Object.assign({}, item, { kind: kind })); };
  }

  /** B1C8: right-click on the card of an album or playlist plays or queues it without opening it first. */
  function attachCardMenu(card, item, kind) {
    var load = songsLoader(item, kind);
    if (!load) return;
    var title = item.title || item.name || '';
    function withSongs(use) {
      var slow = setTimeout(function () { window.Bridge.toast(L('불러오는 중…')); }, 500);
      load().then(function (songs) {
        clearTimeout(slow);
        if (songs.length) use(songs); else window.Bridge.toast(L('재생할 곡이 없어요'));
      }).catch(function () { clearTimeout(slow); window.Bridge.toast(L('곡을 불러오지 못했어요')); });
    }
    function start(songs, shuffle) {
      window.Bridge.prefs.shuffle = shuffle;
      window.Player.playQueue(songs, shuffle ? Math.floor(Math.random() * songs.length) : 0, title);
    }
    card.addEventListener('contextmenu', function (e) {
      e.preventDefault();
      var entries = [
        { icon: 'play', label: L('재생'), onClick: function () { withSongs(function (songs) { start(songs, false); }); } },
        { icon: 'shuffle', label: L('셔플'), onClick: function () { withSongs(function (songs) { start(songs, true); }); } },
        { icon: 'queue', label: L('다음에 재생'), onClick: function () { withSongs(function (songs) { window.Player.playNext(songs, title); }); } }
      ];
      if (window.Player.currentTrack) entries.push({ icon: 'list', label: L('대기열 끝에 추가'), onClick: function () { withSongs(function (songs) { window.Player.addToQueue(songs, title); }); } });
      window.Glass.menu({ x: e.clientX, y: e.clientY }, entries);
    });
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
    attachCardMenu(card, item, opts.kind);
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
    var section = document.createElement('section');
    section.className = 'sec-block';
    if (title) section.innerHTML = '<div class="sec-head"><h2 class="sec-title">' + esc(title) + '</h2></div>';
    var grid = document.createElement('div');
    grid.className = 'wide-shelf-grid';
    cards.forEach(function (c) { grid.appendChild(c); });
    section.appendChild(grid);
    return section;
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
    attachCardMenu(card, item);
    card.addEventListener('click', onOpen);
    return card;
  }

  function makeGroupedTrackColumns(tracks, ctxLabel) {
    var cols = [];
    for (var i = 0; i < tracks.length; i += 3) {
      var chunk = tracks.slice(i, i + 3);
      var column = document.createElement('div');
      column.className = 'track-col-card';
      chunk.forEach(function (track, j) {
        var realIdx = i + j;
        var r = document.createElement('div');
        r.className = 'tc-row';
        r.innerHTML = '<div class="tc-art' + window.Motion.wideCls(track.art) + '">' + (track.art ? '<img loading="lazy" decoding="async" src="' + esc(track.art) + '">' : '<div class="m-art-ph">' + window.Icons.svg('music') + '</div>') + '</div>'
          + '<div class="tc-meta"><div class="tc-title">' + esc(track.title) + '</div>'
          + '<div class="tc-sub">' + esc(track.artist) + '</div></div>';
        r.addEventListener('click', function () { window.Player.playQueue(tracks, realIdx, ctxLabel); });
        r.addEventListener('contextmenu', function (e) { e.preventDefault(); window.Player.openTrackMenu({ x: e.clientX, y: e.clientY }, track); });
        column.appendChild(r);
      });
      cols.push(column);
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
      + (art ? '<img class="m-art-img" loading="lazy" decoding="async" src="' + esc(art) + '">' : '<div class="m-art-ph">' + window.Icons.svg(isArtist ? 'artist' : (opts.kind === 'unified' ? 'unified' : 'music')) + '</div>')
      + '</div><div class="m-card-title">' + esc(title) + '</div><div class="m-card-sub">' + esc(sub) + '</div>';
    attachCardMenu(card, item, opts.kind);
    card.addEventListener('click', function () { if (opts.onOpen) opts.onOpen(item); });
    return card;
  }

  function makeTrackRow(track, index, list, ctxLabel, opts) {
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
    row.innerHTML = (opts.numbered ? '<div class="t-idx"><span class="t-idx-num">' + (opts.number || index + 1) + '</span>' + eqHtml + '</div>' : '')
      + (opts.noArt ? '' : '<div class="t-art' + window.Motion.wideCls(track.art) + '">' + (track.art ? '<img loading="lazy" decoding="async" src="' + esc(track.art) + '">' : '<div class="m-art-ph">' + window.Icons.svg('music') + '</div>')
      + (opts.numbered ? '' : '<span class="t-art-eq" aria-hidden="true">' + eqHtml + '</span>') + '</div>')
      + '<div class="t-meta"><div class="t-title">' + esc(track.title) + '</div>'
      + '<div class="t-sub">' + esc(opts.sub || track.artist) + '</div></div>'
      + '<div class="t-right">' + badge
      + (opts.time ? '<span class="t-dur">' + esc(opts.time) + '</span>' : '')
      + ((opts.hideDur || !(track.duration > 0)) ? '' : '<span class="t-dur">' + window.Bridge.fmtTime(track.duration) + '</span>')
      + '<button class="t-more-btn">' + window.Icons.svg('more') + '</button></div>';
      row.addEventListener('click', function (e) {
        if (e.target.closest('.t-more-btn')) {
          e.stopPropagation();
          if (opts.onMore) opts.onMore(e.target.closest('.t-more-btn'), track, index);
          else window.Player.openTrackMenu(e.target.closest('.t-more-btn'), track);
          return;
        }
        window.Player.playQueue(typeof list === 'function' ? list() : list, index, ctxLabel, opts.ctxNav); // a list may still grow
      });
    row.addEventListener('contextmenu', function (e) {
      e.preventDefault();
      if (opts.onMore) opts.onMore({ x: e.clientX, y: e.clientY }, track, index);
      else window.Player.openTrackMenu({ x: e.clientX, y: e.clientY }, track);
    });
    return row;
  }

  function openYtmOrSpItem(item, listForTrack, index) {
    if (item.kind === 'track' || (!item.kind && item.source && !String(item.id).includes('_'))) {
      // B1E6: a shelf also holds albums, playlists and artists; only its songs make a queue
      var songs = (listForTrack || [item]).filter(function (x) { return x === item || x.kind === 'track'; });
      window.Player.playQueue(songs, Math.max(0, songs.indexOf(item)), item.title);
    } else if (item.kind === 'artist') window.App.pushView('artist', { source: item.source, rawId: item.rawId, name: item.name });
    else if (item.kind === 'album') window.App.pushView('album', { source: item.source, rawId: item.rawId, item: item });
    else if (item.kind === 'playlist') window.App.pushView('playlist', { source: item.source, rawId: item.rawId, item: item });
  }

  // =========================================================================
  // 1. HOME PAGE (Respects homeRecap, homeArtists, and user-reordered homeOrder!)
  // =========================================================================
  function renderHome(container) {
    var prefs = window.Bridge.prefs;
    var src = prefs.source || 'local';
    container.innerHTML = '';
    var wrap = document.createElement('div');
    wrap.className = 'page-enter';

    var greet = document.createElement('div'); greet.className = 'prism-greeting'; greet.textContent = greetingText();
    wrap.appendChild(greet);

    if (prefs.homeRecap !== false) {
      var recapLbl = src === 'spotify' ? L('Spotify 리캡') : (src === 'ytm' ? L('YouTube Music 리캡') : (src === 'tidal' ? L('TIDAL 리캡') : L('로컬 리캡')));
      var recapCard = document.createElement('div');
      recapCard.className = 'recap-card';
      recapCard.innerHTML = '<div class="recap-ico">' + window.Icons.svg('recap') + '</div>'
        + '<div class="recap-meta"><div class="recap-title">' + esc(recapLbl) + '</div>'
        + L('<div class="recap-sub">자주 들은 곡, 아티스트, 누적 감상 기록 보기</div></div>')
        + '<div class="recap-chev">' + window.Icons.svg('chevronRight') + '</div>';
      recapCard.onclick = function () { window.App.pushView('recap'); };
      wrap.appendChild(recapCard);
    }

    var body = document.createElement('div');
    wrap.appendChild(body);
    container.appendChild(wrap);

    if (src === 'local') {
      renderLocalHome(body);
      // B1B4: the covers lead the showcase home; the recap card moves under the smart playlists
      var sc = body.querySelector('.showcase');
      if (sc) {
        greet.remove();
        var rc = wrap.querySelector('.recap-card');
        var firstShelf = body.querySelector('.sec-block');
        if (rc && firstShelf) firstShelf.after(rc); else if (rc) sc.after(rc);
      }
    }
    else if (src === 'spotify') renderSpotifyHome(body);
    else if (src === 'tidal') renderTidalHome(body);
    else renderYtmHome(body);
  }

  function renderLocalHome(body) {
    var prefs = window.Bridge.prefs;
    var tracks = window.LocalMusic.tracks;
    var albums = window.LocalMusic.albums;
    var artists = window.LocalMusic.artists;
    if (!tracks.length && !window.Unified.list.length) {
      body.innerHTML = '<div class="empty-card"><div class="empty-ico">' + window.Icons.svg('music') + '</div>'
        + L('<div class="empty-title">PC에 저장된 음악을 재생하려면 음악 폴더를 추가하세요.</div>')
        + L('<div class="empty-sub">또는 FLAC · WAV · MP3 파일을 창에 바로 끌어다 놓을 수 있어요.</div>')
        + L('<button id="empty-add-dir" class="btn btn-primary" style="margin-top:6px">폴더 추가</button></div>');
      body.querySelector('#empty-add-dir').onclick = addLocalFolderAndScan;
      return;
    }

    if (prefs.localHome !== 'classic' && tracks.length) { renderShowcaseHome(body); return; }

    var order = Array.isArray(prefs.homeOrder) && prefs.homeOrder.length ? prefs.homeOrder : ['posters', 'foryou', 'unified', 'artists'];
    var descs = [];
    addUnfinishedShelf(descs);
    order.forEach(function (secKey) {
      if (secKey === 'posters' && albums.length) {
        addPosters(albums, descs);
      } else if (secKey === 'foryou' && tracks.length) {
        descs.push({
          title: L('나를 위한 추천 곡'),
          count: tracks.length,
          canPair: false,
          makeNodes: function () { return makeGroupedTrackColumns(tracks.slice(0, 18), L('기기 음악')); }
        });
      } else if (secKey === 'unified' && window.Unified.list.length) {
        addUnifiedShelf(descs);
      } else if (secKey === 'artists' && prefs.homeArtists !== false && artists.length) {
        addArtistShelf(artists, descs);
      }
    });
    appendAdaptiveShelves(body, descs);
  }

  // ------------------------------------------------------------------ B1B4: cover showcase home
  /** Per song id: plays and last played, from the recap history. */
  function localStats() { return window.Smart ? window.Smart.stats() : {}; }

  /** Albums heard most lately first, then the newest, at most eight. */
  function showcaseAlbums(st) {
    var lastOf = function (album) {
      return album.tracks.reduce(function (m, t) { return Math.max(m, st[t.id] ? st[t.id].last : 0); }, 0);
    };
    var addedOf = function (album) { return album.tracks.reduce(function (m, t) { return Math.max(m, t.added || 0); }, album.added || 0); };
    return window.LocalMusic.albums.slice().sort(function (a, b) {
      return (lastOf(b) - lastOf(a)) || (addedOf(b) - addedOf(a));
    }).slice(0, 8);
  }

  function renderShowcaseHome(body) {
    var st = localStats();
    var albums = showcaseAlbums(st);
    if (albums.length) body.appendChild(makeShowcase(albums, playLocalAlbum));
    var descs = [], add = showcaseRowMakers(st);
    localRows().forEach(function (row) { if (add[row]) add[row](descs); });   // "-smart" has no maker: hidden
    appendAdaptiveShelves(body, descs);
  }

  // B1E2: the listener's order of the rows. All rows in the chosen order; a hidden one starts with "-". Same text as on Android.
  var LOCAL_ROWS = ['continue', 'smart', 'shared', 'recent', 'most', 'artists'];
  function localRows() {
    var known = LOCAL_ROWS.slice();
    var kept = String(window.Bridge.prefs.localHomeRows || '').split(',').filter(function (row) {
      var at = known.indexOf(row.replace(/^-/, ''));
      if (at >= 0) known.splice(at, 1);
      return at >= 0;
    });
    return kept.concat(known);
  }

  function showcaseRowMakers(st) {
    var tracks = window.LocalMusic.tracks;
    var addSongs = function (descs, title, songs) {
      if (songs.length) descs.push({ title: title, count: songs.length, canPair: false, makeNodes: function () { return makeGroupedTrackColumns(songs, title); } });
    };
    var played = function (by) { return tracks.filter(function (t) { return st[t.id] && st[t.id].plays; }).sort(by).slice(0, 12); };
    var byLast = function (a, b) { return st[b.id].last - st[a.id].last; };
    return {
      'continue': addUnfinishedShelf,
      smart: function (descs) { addSmartShelf(descs, st); },
      shared: function (descs) { if (window.Unified.list.length) addUnifiedShelf(descs); },
      recent: function (descs) {
        var recent = played(byLast);
        if (recent.length) addSongs(descs, L('최근 재생'), recent);
        else addSongs(descs, L('최근 추가한 곡'), tracks.slice().sort(function (a, b) { return (b.added || 0) - (a.added || 0); }).slice(0, 12));
      },
      most: function (descs) { addSongs(descs, L('많이 들은 곡'), played(function (a, b) { return (st[b.id].plays - st[a.id].plays) || byLast(a, b); })); },
      artists: function (descs) {
        var playsOfArtist = function (ar) { return ar.tracks.reduce(function (n, t) { return n + (st[t.id] ? st[t.id].plays : 0); }, 0); };
        var artists = window.LocalMusic.artists.slice().sort(function (a, b) { return (playsOfArtist(b) - playsOfArtist(a)) || (b.tracks.length - a.tracks.length); });
        if (window.Bridge.prefs.homeArtists !== false && artists.length) addArtistShelf(artists, descs);
      }
    };
  }

  /** B1E1: mixes and audio books left in the middle; one click goes on where they stopped. */
  function addUnfinishedShelf(descs) {
    var left = window.LocalMusic.unfinished();
    if (left.length) descs.push({ title: L('이어 듣기'), count: left.length, canPair: false, makeNodes: function () { return left.map(unfinishedCard); } });
  }

  function unfinishedCard(x) {
    var play = function () { window.Player.playQueue([x.track], 0, L('이어 듣기')); };
    var card = makeMediaCard(x.track, { kind: 'song', sub: window.Bridge.fmtTime(x.left) + L(' 남음'), onOpen: play });
    var bar = document.createElement('i');
    bar.className = 'm-left-bar';
    bar.style.setProperty('--share', x.share);
    card.querySelector('.m-art-box').appendChild(bar);
    card.addEventListener('contextmenu', function (e) {
      e.preventDefault();
      window.Glass.menu({ x: e.clientX, y: e.clientY }, [
        { icon: 'play', label: L('이어서 재생'), onClick: play },
        { icon: 'refresh', label: L('처음부터 재생'), onClick: function () { window.LocalMusic.forgetPlace(x.track); play(); } },
        { icon: 'close', label: L('이어 듣기에서 지우기'), onClick: function () { window.LocalMusic.forgetPlace(x.track); var row = card.parentNode; (row.children.length > 1 ? card : row.closest('.sec-block') || card).remove(); } }
      ]);
    });
    return card;
  }

  function addSmartShelf(descs, st) {
    if (!window.Smart) return;
    var now = Date.now();
    var lists = window.Smart.all().map(function (p) { return { p: p, songs: window.Smart.evaluate(p, null, st, now) }; });
    descs.push({
      title: L('스마트 플레이리스트'),
      count: lists.length,
      canPair: false,
      makeNodes: function () {
        var nodes = lists.map(function (x) {
          return makeMediaCard(window.Smart.cardItem(x.p, x.songs), { kind: 'playlist', sub: Ln(x.songs.length, L('곡')), onOpen: function () { window.App.pushView('smart', { id: x.p.id, name: x.p.name }); } });
        });
        var all = makeMediaCard({ id: 'smart:all', title: L('모두 보기'), name: L('모두 보기'), art: '' }, { kind: 'playlist', sub: L('새로 만들기 · 편집'), onOpen: function () { window.App.pushView('smart', { name: L('스마트 플레이리스트') }); } });
        nodes.push(all);
        return nodes;
      }
    });
  }

  function playLocalAlbum(album) {
    return Promise.resolve(album.tracks.slice());   // already in album order
  }

  // ------------------------------------------------------------------ B1B8: the same home for Spotify, YouTube Music and TIDAL
  /** At most eight albums and playlists, each cover once. */
  function showcaseOf(lists) {
    var seen = {}, out = [];
    if (window.Bridge.prefs.localHome === 'classic') return out;
    lists.forEach(function (list) {
      (list || []).forEach(function (item) {
        var id = item && (item.rawId || item.id);
        if (!id || !item.art || seen[id] || out.length >= 8) return;
        seen[id] = true;
        out.push(item);
      });
    });
    return out.length >= 2 ? out : [];
  }

  /** The albums of songs heard lately: Spotify lists songs, not albums. */
  function albumsOfTracks(tracks) {
    return (tracks || []).filter(function (t) { return t.albumId; }).map(function (t) {
      return { kind: 'album', source: t.source, rawId: t.albumId, title: t.album, artist: t.artist, art: t.art };
    });
  }

  function songsOfCollection(item) {
    var id = stripEntityPrefix(item.rawId || item.id), playlist = item.kind === 'playlist', load;
    if (item.source === 'spotify') load = playlist ? window.Spotify.getPlaylist(id) : window.Spotify.getAlbum(id);
    else if (item.source === 'tidal') load = playlist ? window.Tidal.getPlaylist(id) : window.Tidal.getAlbum(id);
    else load = window.YouTubeMusic.getAlbumOrPlaylist(id, { title: item.title || '', art: item.art || '' });
    return Promise.resolve(load).then(function (full) { return (full && full.tracks) || []; });
  }

  function withKind(items, kind, source) {
    return (items || []).map(function (x) { return Object.assign({}, x, { kind: x.kind || kind, source: x.source || source }); });
  }

  function addShowcase(body, items) {
    if (items.length) body.appendChild(makeShowcase(items, songsOfCollection));
    return items.length > 0;
  }

  /** A stored home and the fresh one are mostly the same: painting it again would only make the covers jump. */
  function samePainting(body, data) {
    var now = JSON.stringify(data);
    if (body._painted === now && body.firstChild) return true;
    body._painted = now;
    return false;
  }

  /** Big covers to swipe (or click / arrow-key) through; the page takes the middle cover's colour. */
  function makeShowcase(albums, songsOf) {
    var box = document.createElement('section');
    box.className = 'showcase';
    box.tabIndex = 0;
    var stageEl = document.createElement('div');
    stageEl.className = 'sc-stage';
    var covers = albums.map(function (album, i) {
      var c = document.createElement('button');
      c.className = 'sc-cover';
      c.innerHTML = album.art ? '<img decoding="async" src="' + esc(album.art) + '" alt="">' : '<div class="sc-ph">' + window.Icons.svg('album') + '</div>';
      c.onclick = function () { if (i !== at) return go(i);
        window.App.pushView(album.kind === 'playlist' ? 'playlist' : 'album', { source: album.source || 'local', rawId: album.rawId, item: album });
      };
      attachCardMenu(c, album, album.kind === 'playlist' ? 'playlist' : 'album');
      stageEl.appendChild(c);
      return c;
    });
    var meta = document.createElement('div');
    meta.className = 'sc-meta';
    meta.innerHTML = '<div class="sc-title"></div><div class="sc-artist"></div>';
    var btns = document.createElement('div');
    btns.className = 'sc-buttons';
    var play = document.createElement('button'); play.className = 'btn btn-primary sc-play'; play.innerHTML = window.Icons.svg('play') + L('<span>재생</span>');
    var shuf = document.createElement('button'); shuf.className = 'btn btn-soft sc-shuffle'; shuf.innerHTML = window.Icons.svg('shuffle') + L('<span>셔플</span>');
    btns.appendChild(play); btns.appendChild(shuf);
    var dots = document.createElement('div');
    dots.className = 'sc-dots';
    albums.forEach(function (_, i) { var d = document.createElement('i'); d.onclick = function () { go(i); }; dots.appendChild(d); });
    var prevBtn = document.createElement('button'); prevBtn.className = 'sc-nav sc-prev'; prevBtn.innerHTML = window.Icons.svg('chevronLeft'); prevBtn.onclick = function () { go(at - 1); };
    var nextBtn = document.createElement('button'); nextBtn.className = 'sc-nav sc-next'; nextBtn.innerHTML = window.Icons.svg('chevronRight'); nextBtn.onclick = function () { go(at + 1); };
    stageEl.appendChild(prevBtn); stageEl.appendChild(nextBtn);
    box.appendChild(stageEl); box.appendChild(meta); box.appendChild(btns); box.appendChild(dots);

    var at = 0, drag = null;
    function start(shuffle) {
      var item = albums[at];
      if (box.classList.contains('is-loading')) return;
      box.classList.add('is-loading');
      songsOf(item).then(function (list) {
        if (!list.length) { window.Bridge.toast(L('재생할 곡을 불러오지 못했어요.')); return; }
        window.Bridge.prefs.shuffle = shuffle;
        window.Player.playQueue(list, shuffle ? Math.floor(Math.random() * list.length) : 0, item.title);
      }).catch(function () { window.Bridge.toast(L('재생할 곡을 불러오지 못했어요.')); })
        .then(function () { box.classList.remove('is-loading'); });
    }
    play.onclick = function () { start(false); };
    shuf.onclick = function () { start(true); };
    function place(offset) {
      covers.forEach(function (c, i) {
        var d = i - at - (offset || 0), ad = Math.min(Math.abs(d), 2.2);
        var scale = 1 - 0.16 * Math.min(ad, 1) - 0.06 * Math.max(0, ad - 1);
        c.style.transform = 'translateX(calc(-50% + ' + (d * 78).toFixed(2) + '%)) scale(' + scale.toFixed(3) + ')';
        c.style.opacity = ad > 2.1 ? '0' : String(1 - 0.42 * Math.min(ad, 1));
        c.style.zIndex = String(10 - Math.round(ad * 3));
        c.classList.toggle('is-current', i === at && !offset);
      });
    }
    function go(i) {
      at = Math.max(0, Math.min(albums.length - 1, i));
      box.classList.remove('is-dragging');
      place(0);
      var a = albums[at];
      meta.querySelector('.sc-title').textContent = a.title || '';
      meta.querySelector('.sc-artist').textContent = a.artist || a.owner || a.sub || a.desc || '';
      Array.prototype.forEach.call(dots.children, function (d, k) { d.classList.toggle('is-on', k === at); });
      prevBtn.disabled = at === 0; nextBtn.disabled = at === albums.length - 1;
      var want = a.art;
      window.Detail.washFrom(want, function () { return document.body.contains(box) && albums[at].art === want; });
    }
    stageEl.addEventListener('pointerdown', function (e) {
      if (e.target.closest('.sc-nav')) return;
      drag = { x: e.clientX, w: covers[0].offsetWidth * 0.78 || 240, moved: false };
    });
    function gone() {
      if (document.body.contains(box)) return false;
      window.removeEventListener('pointermove', onMove);
      window.removeEventListener('pointerup', onUp);
      return true;
    }
    function onMove(e) {
      if (gone() || !drag) return;
      var dx = e.clientX - drag.x;
      if (Math.abs(dx) > 6) { drag.moved = true; box.classList.add('is-dragging'); }
      if (drag.moved) place(-dx / drag.w);
    }
    function onUp(e) {
      if (gone() || !drag) return;
      var dx = e.clientX - drag.x, moved = drag.moved;
      var steps = Math.round(-dx / drag.w);
      drag = null;
      if (moved) {
        stageEl.addEventListener('click', function swallow(ev) { ev.stopPropagation(); ev.preventDefault(); stageEl.removeEventListener('click', swallow, true); }, true);
        go(at + (steps || (Math.abs(dx) > 40 ? (dx < 0 ? 1 : -1) : 0)));
      }
    }
    window.addEventListener('pointermove', onMove);
    window.addEventListener('pointerup', onUp);
    box.addEventListener('keydown', function (e) {
      if (e.key === 'ArrowLeft') { go(at - 1); e.preventDefault(); }
      else if (e.key === 'ArrowRight') { go(at + 1); e.preventDefault(); }
    });
    box.addEventListener('wheel', function (e) {
      if (Math.abs(e.deltaX) < 30 || Math.abs(e.deltaX) < Math.abs(e.deltaY)) return;
      e.preventDefault();
      var now = Date.now();
      if (now - (box._wheelTs || 0) < 380) return;
      box._wheelTs = now;
      go(at + (e.deltaX > 0 ? 1 : -1));
    }, { passive: false });
    setTimeout(function () { go(0); }, 0);
    box.go = go;
    return box;
  }

  function addPosters(albums, descs) {
    descs.push({
      title: '',
      count: Math.min(12, albums.length),
      canPair: false,
      makeNodes: function () {
        return albums.slice(0, 12).map(function (album) {
          var d = album.added ? new Date(album.added) : null;
          var tag = d && !isNaN(d.getTime()) ? ((d.getMonth() + 1) + '-' + d.getDate()) : (Ln(album.tracks.length, L('곡')));
          return makePosterCard(album, tag, function () { window.App.pushView('album', { source: 'local', item: album }); });
        });
      }
    });
  }

  function addUnifiedShelf(descs) {
    var ulist = window.Unified.list;
    descs.push({
      title: L('공용 플레이리스트'),
      count: ulist.length,
      canPair: ulist.length <= 5,
      makeNodes: function () {
        return ulist.map(function (playlist) {
          return makeMediaCard(playlist, { kind: 'unified', sub: Ln(playlist.tracks.length, L('곡 · 공용 플리')), onOpen: function () { window.App.pushView('unified', { id: playlist.id }); } });
        });
      },
      makeWideNodes: function () {
        return ulist.map(function (playlist) {
          return makeWideFeatureCard(playlist, { kind: 'unified', sub: Ln(playlist.tracks.length, L('곡 · 공용 플레이리스트')), onOpen: function () { window.App.pushView('unified', { id: playlist.id }); } });
        });
      }
    });
  }

  function addArtistShelf(artists, descs) {
    var arSlice = artists.slice(0, 14);
    descs.push({
      title: L('자주 듣는 아티스트'),
      count: arSlice.length,
      canPair: arSlice.length <= 5,
      makeNodes: function () {
        return arSlice.map(function (artist) {
          return makeMediaCard(artist, { kind: 'artist', sub: Ln(artist.tracks.length, L('곡')), onOpen: function () { window.App.pushView('artist', { source: 'local', item: artist }); } });
        });
      },
      makeWideNodes: function () {
        return arSlice.map(function (artist) {
          return makeWideFeatureCard(artist, { kind: 'artist', sub: Ln(artist.tracks.length, L('곡')), onOpen: function () { window.App.pushView('artist', { source: 'local', item: artist }); } });
        });
      }
    });
  }

  function paintSpotifyHome(body, data) {
    if (samePainting(body, data)) return;
    body.innerHTML = '';
    if (!data) return;
    var descs = [];
    var recentAlbums = albumsOfTracks(data.recent);
    var shown = addShowcase(body, showcaseOf([recentAlbums, data.savedAlbums, withKind(data.playlists, 'playlist', 'spotify')]));
    if (typeof addUnifiedShelf === 'function' && window.Unified && window.Unified.list.length) addUnifiedShelf(descs);
    if (recentAlbums && recentAlbums.length) {
      descs.push({
        title: shown ? L('최근 재생 앨범') : '',
        count: recentAlbums.length,
        canPair: false,
        makeNodes: function () {
          return recentAlbums.slice(0, 12).map(function (al) {
            return makePosterCard(al, al.artist || L('앨범'), function () { window.App.pushView('album', { source: 'spotify', rawId: al.rawId, item: al }); });
          });
        }
      });
    }
    if (data.recent && data.recent.length) {
      descs.push({ title: L('다시 듣기'), count: data.recent.length, canPair: false, makeNodes: function () { return makeGroupedTrackColumns(data.recent, L('다시 듣기')); } });
    }
    if (data.topTracks && data.topTracks.length) {
      descs.push({ title: L('나를 위한 추천 곡'), count: data.topTracks.length, canPair: false, makeNodes: function () { return makeGroupedTrackColumns(data.topTracks, L('나를 위한 추천 곡')); } });
    }
    if (data.savedAlbums && data.savedAlbums.length) {
      descs.push({
        title: L('저장한 앨범'), count: data.savedAlbums.length, canPair: false,
        makeNodes: function () {
          return data.savedAlbums.map(function (al) {
            return makeMediaCard(al, { kind: 'album', sub: al.artist || (al.year ? String(al.year) : L('앨범')), onOpen: function () { window.App.pushView('album', { source: 'spotify', rawId: al.rawId, item: al }); } });
          });
        }
      });
    }
    if (data.likedTracks && data.likedTracks.length) {
      descs.push({ title: L('좋아요 표시한 곡'), count: data.likedTracks.length, canPair: false, makeNodes: function () { return makeGroupedTrackColumns(data.likedTracks, L('좋아요 표시한 곡')); } });
    }
    if (window.Bridge.prefs.homeArtists !== false && data.topArtists && data.topArtists.length) {
      addSpotifyArtists(data, descs);
    }
    if (data.topArtistReleases && data.topArtistReleases.length && data.topArtistName) {
      descs.push({
        title: data.topArtistName + L('의 발매'), count: data.topArtistReleases.length, canPair: false,
        makeNodes: function () {
          return data.topArtistReleases.map(function (al) {
            return makeMediaCard(al, { kind: 'album', sub: al.year ? String(al.year) : L('앨범'), onOpen: function () { window.App.pushView('album', { source: 'spotify', rawId: al.rawId, item: al }); } });
          });
        }
      });
    }
    if (data.followedArtists && data.followedArtists.length) {
      descs.push({
        title: L('팔로우한 아티스트'), count: data.followedArtists.length, canPair: false,
        makeNodes: function () {
          return data.followedArtists.map(function (artist) {
            return makeMediaCard(artist, { kind: 'artist', sub: L('아티스트'), onOpen: function () { window.App.pushView('artist', { source: 'spotify', rawId: artist.rawId, name: artist.name }); } });
          });
        }
      });
    }
    if (data.playlists && data.playlists.length) {
      var playlists = data.playlists.slice(0, 12);
      descs.push({
        title: L('내 플레이리스트'),
        count: playlists.length,
        canPair: false,
        makeNodes: function () {
          return playlists.map(function (playlist) {
            return makePosterCard(playlist, playlist.count ? (Ln(playlist.count, L('곡'))) : L('플레이리스트'), function () { window.App.pushView('playlist', { source: 'spotify', rawId: playlist.rawId, item: playlist }); });
          });
        }
      });
    }
    if (data.longTopTracks && data.longTopTracks.length) {
      descs.push({ title: L('오래 사랑한 곡'), count: data.longTopTracks.length, canPair: false, makeNodes: function () { return makeGroupedTrackColumns(data.longTopTracks, L('오래 사랑한 곡')); } });
    }
    appendAdaptiveShelves(body, descs);
    // My Charts quick gradient tiles (parity with Android HomePage.addCharts)
    var chartSec = document.createElement('section'); chartSec.className = 'sec-block';
    chartSec.innerHTML = L('<div class="sec-head"><h2 class="sec-title">나의 차트</h2></div><div class="chart-tile-row" style="display:flex;gap:12px;flex-wrap:wrap"></div>');
    var crow = chartSec.querySelector('.chart-tile-row');
    [
      ['short_term', L('최근 4주'), 'linear-gradient(135deg,#32d74b,#8be36a)'],
      ['medium_term', L('최근 6개월'), 'linear-gradient(135deg,#5e3bee,#2e2a8f)'],
      ['long_term', L('전체 기간'), 'linear-gradient(135deg,#ff375f,#ff8a65)']
    ].forEach(function (cfg) {
      var b = document.createElement('button');
      b.style.cssText = 'width:168px;height:98px;border:none;border-radius:18px;padding:16px;text-align:left;color:#fff;font-size:17px;font-weight:800;cursor:pointer;background:' + cfg[2];
      b.textContent = cfg[1];
      b.onclick = function () { window.App.pushView('recap', { range: cfg[0] }); };
      crow.appendChild(b);
    });
    body.appendChild(chartSec);
  }

  function addSpotifyArtists(data, descs) {
    descs.push({
      title: L('자주 듣는 아티스트'),
      count: data.topArtists.length,
      canPair: false,
      makeNodes: function () {
        return data.topArtists.map(function (artist) {
          return makeMediaCard(artist, { kind: 'artist', sub: L('아티스트'), onOpen: function () { window.App.pushView('artist', { source: 'spotify', rawId: artist.rawId, name: artist.name }); } });
        });
      },
      makeWideNodes: function () {
        return data.topArtists.map(function (artist) {
          return makeWideFeatureCard(artist, { kind: 'artist', sub: L('아티스트'), onOpen: function () { window.App.pushView('artist', { source: 'spotify', rawId: artist.rawId, name: artist.name }); } });
        });
      }
    });
  }

  function renderSpotifyHome(body) {
    if (!window.Spotify.isConnected()) {
      body.innerHTML = '<div class="empty-card"><div class="empty-ico">' + window.Icons.svg('spotify') + '</div>'
        + L('<div class="empty-title">Spotify 계정을 연결하면 내 음악이 여기에 표시돼요.</div>')
        + L('<button id="go-sp-cfg" class="btn btn-primary" style="margin-top:6px">Spotify 연결</button></div>');
      body.querySelector('#go-sp-cfg').onclick = function () { window.App.pushView('settings_sub', { key: 'spotify' }); };
      return;
    }
    var cached = window.Spotify.getCachedHome && window.Spotify.getCachedHome();
    if (cached) paintSpotifyHome(body, cached);
    else body.innerHTML = L('<div style="padding:20px;color:var(--fg-2)">불러오는 중…</div>');
    window.Spotify.getHome().then(function (data) {
      if (!document.body.contains(body)) return;
      paintSpotifyHome(body, data);
    }).catch(function (e) {
      if (!cached && document.body.contains(body)) {
        body.innerHTML = L('<div class="empty-card"><div class="empty-title">불러오지 못했어요</div><div class="empty-sub">') + esc(e.message) + '</div></div>';
      }
    });
  }

  function paintYtmHome(body, data) {
    if (samePainting(body, data)) return;
    body.innerHTML = '';
    if (!data) return;
    if (data.authError || (!data.shelves || !data.shelves.length)) {
      var msg = window.YouTubeMusic.isSignedIn()
        ? L('Google 계정 세션이 만료되었거나 YouTube Music 홈을 불러오지 못했어요.')
        : L('YouTube Music 홈을 불러오지 못했어요.');
      body.innerHTML = '<div class="empty-card"><div class="empty-ico">' + window.Icons.svg('ytm') + '</div>'
        + '<div class="empty-title">' + esc(msg) + '</div>'
        + '<div style="display:flex;gap:8px;justify-content:center;margin-top:8px">'
        + L('<button id="ytm-retry-home" class="btn btn-soft">다시 시도</button>')
        + '<button id="ytm-relogin-home" class="btn btn-primary">' + (window.YouTubeMusic.isSignedIn() ? L('Google 계정 다시 연결') : L('Google 로그인')) + '</button>'
        + '</div></div>';
      body.querySelector('#ytm-retry-home').onclick = function () { window.YouTubeMusic.clearCache(); renderYtmHome(body); };
      body.querySelector('#ytm-relogin-home').onclick = function () { window.YouTubeMusic.login().then(function () { renderYtmHome(body); }); };
      return;
    }
    var big = data.shelves.map(function (shelf) {
      return shelf.items.filter(function (x) { return x.kind === 'album' || x.kind === 'playlist'; });
    }).find(function (items) { return items.length >= 2; });
    addShowcase(body, showcaseOf([withKind(big, 'playlist', 'ytm')]));
    var descs = describeYtmShelves(data);
    appendAdaptiveShelves(body, descs);
  }

  function describeYtmShelves(data) {
    var descs = (data.shelves || []).map(function (shelf) {
      var allTracks = shelf.items.every(function (x) { return x.kind === 'track'; });
      if (allTracks && shelf.items.length >= 6) {
        return {
          title: shelf.title,
          count: shelf.items.length,
          canPair: false,
          makeNodes: function () { return makeGroupedTrackColumns(shelf.items, shelf.title); }
        };
      }
      return {
        title: shelf.title,
        count: shelf.items.length,
        canPair: shelf.items.length <= 5,
        makeNodes: function () {
          return shelf.items.map(function (item, i) { return makeMediaCard(item, { kind: item.kind, onOpen: function () { openYtmOrSpItem(item, shelf.items, i); } }); });
        },
        makeWideNodes: function () {
          return shelf.items.map(function (item, i) { return makeWideFeatureCard(item, { kind: item.kind, onOpen: function () { openYtmOrSpItem(item, shelf.items, i); } }); });
        }
      };
    });
    return descs;
  }

  function paintTidalHome(body, data) {
    if (samePainting(body, data)) return;
    body.innerHTML = '';
    if (!data) return;
    var descs = [];
    var shown = addShowcase(body, showcaseOf([withKind(data.recommendedAlbums, 'album', 'tidal'), withKind(data.albums, 'album', 'tidal'),
      withKind(data.recommendedPlaylists, 'playlist', 'tidal'), withKind(data.playlists, 'playlist', 'tidal')]));
    if (data.playlists && data.playlists.length) {
      descs.push({
        title: shown ? L('내 플레이리스트') : '',
        count: data.playlists.length,
        canPair: false,
        makeNodes: function () {
          return data.playlists.slice(0, 12).map(function (playlist) {
            return makePosterCard(playlist, playlist.count ? (Ln(playlist.count, L('곡'))) : L('플레이리스트'), function () { window.App.pushView('playlist', { source: 'tidal', rawId: playlist.rawId, item: playlist }); });
          });
        }
      });
    }
    var recTracks = (data.recommendedTracks && data.recommendedTracks.length) ? data.recommendedTracks : data.tracks;
    if (recTracks && recTracks.length) {
      descs.push({ title: L('내 TIDAL 추천 곡'), count: recTracks.length, canPair: false, makeNodes: function () { return makeGroupedTrackColumns(recTracks, 'TIDAL'); } });
    }
    addTidalRecommended(data, descs);
    addTidalCollection(data, descs);
    if (!descs.length) {
      body.innerHTML = '<div class="empty-card"><div class="empty-ico">' + window.Icons.svg('tidal') + '</div>'
        + L('<div class="empty-title">TIDAL 홈 항목이 아직 없어요.</div>')
        + L('<div class="empty-sub">검색에서 음악을 찾아 재생하거나 보관함에 추가해 보세요.</div></div>');
      return;
    }
    appendAdaptiveShelves(body, descs);
  }

  function addTidalRecommended(data, descs) {
    if (data.recommendedAlbums && data.recommendedAlbums.length) {
      descs.push({
        title: L('좋아할 만한 앨범'),
        count: data.recommendedAlbums.length,
        canPair: data.recommendedAlbums.length <= 5,
        makeNodes: function () {
          return data.recommendedAlbums.slice(0, 16).map(function (album) {
            return makeMediaCard(album, { kind: 'album', sub: album.artist, onOpen: function () { window.App.pushView('album', { source: 'tidal', rawId: album.rawId, item: album }); } });
          });
        },
        makeWideNodes: function () {
          return data.recommendedAlbums.slice(0, 16).map(function (album) {
            return makeWideFeatureCard(album, { kind: 'album', sub: album.artist, onOpen: function () { window.App.pushView('album', { source: 'tidal', rawId: album.rawId, item: album }); } });
          });
        }
      });
    }
    if (data.recommendedPlaylists && data.recommendedPlaylists.length) {
      descs.push({
        title: L('좋아할 만한 플레이리스트'),
        count: data.recommendedPlaylists.length,
        canPair: data.recommendedPlaylists.length <= 5,
        makeNodes: function () {
          return data.recommendedPlaylists.slice(0, 16).map(function (playlist) {
            return makeMediaCard(playlist, { kind: 'playlist', sub: playlist.count ? (Ln(playlist.count, L('곡'))) : (playlist.desc || 'TIDAL'), onOpen: function () { window.App.pushView('playlist', { source: 'tidal', rawId: playlist.rawId, item: playlist }); } });
          });
        },
        makeWideNodes: function () {
          return data.recommendedPlaylists.slice(0, 16).map(function (playlist) {
            return makeWideFeatureCard(playlist, { kind: 'playlist', sub: playlist.count ? (Ln(playlist.count, L('곡'))) : (playlist.desc || 'TIDAL'), onOpen: function () { window.App.pushView('playlist', { source: 'tidal', rawId: playlist.rawId, item: playlist }); } });
          });
        }
      });
    }
  }

  function addTidalCollection(data, descs) {
    if (data.albums && data.albums.length) {
      descs.push({
        title: L('앨범'),
        count: data.albums.length,
        canPair: data.albums.length <= 5,
        makeNodes: function () {
          return data.albums.slice(0, 16).map(function (album) {
            return makeMediaCard(album, { kind: 'album', sub: album.artist, onOpen: function () { window.App.pushView('album', { source: 'tidal', rawId: album.rawId, item: album }); } });
          });
        },
        makeWideNodes: function () {
          return data.albums.slice(0, 16).map(function (album) {
            return makeWideFeatureCard(album, { kind: 'album', sub: album.artist, onOpen: function () { window.App.pushView('album', { source: 'tidal', rawId: album.rawId, item: album }); } });
          });
        }
      });
    }
    if (window.Bridge.prefs.homeArtists !== false && data.artists && data.artists.length) {
      descs.push({
        title: L('아티스트'),
        count: data.artists.length,
        canPair: false,
        makeNodes: function () {
          return data.artists.slice(0, 16).map(function (artist) {
            return makeMediaCard(artist, { kind: 'artist', sub: L('아티스트'), onOpen: function () { window.App.pushView('artist', { source: 'tidal', rawId: artist.rawId, name: artist.name, item: artist }); } });
          });
        }
      });
    }
  }

  function renderTidalHome(body) {
    if (!window.Tidal || !window.Tidal.isConnected()) {
      body.innerHTML = '<div class="empty-card"><div class="empty-ico" style="color:#00c4cc">' + window.Icons.svg('tidal') + '</div>'
        + L('<div class="empty-title">TIDAL 계정을 연결하면 Hi-Res 음악과 보관함이 여기에 표시돼요.</div>')
        + L('<button id="go-td-cfg" class="btn btn-primary" style="margin-top:6px">TIDAL 연결</button></div>');
      body.querySelector('#go-td-cfg').onclick = function () { window.App.pushView('settings_sub', { key: 'tidal' }); };
      return;
    }
    var cached = window.Tidal.getCachedHome();
    if (cached) paintTidalHome(body, cached);
    else body.innerHTML = L('<div style="padding:20px;color:var(--fg-2)">불러오는 중…</div>');
    window.Tidal.getHome().then(function (data) {
      if (!document.body.contains(body)) return;
      paintTidalHome(body, data);
    }).catch(function (e) {
      if (!cached && document.body.contains(body)) {
        body.innerHTML = L('<div class="empty-card"><div class="empty-title">불러오지 못했어요</div><div class="empty-sub">') + esc(e && e.message) + '</div></div>';
      }
    });
  }

  function renderYtmHome(body) {
    var cached = window.YouTubeMusic.getCachedHome && window.YouTubeMusic.getCachedHome();
    if (cached) paintYtmHome(body, cached);
    else body.innerHTML = L('<div style="padding:20px;color:var(--fg-2)">불러오는 중…</div>');
    window.YouTubeMusic.getHome().then(function (data) {
      if (!document.body.contains(body)) return;
      paintYtmHome(body, data);
    }).catch(function (e) {
      if (!cached && document.body.contains(body)) {
        body.innerHTML = L('<div class="empty-card"><div class="empty-title">불러오지 못했어요</div><div class="empty-sub">') + esc(e.message) + '</div></div>';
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
      var hires = window.LocalMusic.tracks.filter(function (t) { return window.DSP.evaluateHiRes(t).grade !== 'lossy'; });
      if (hires.length) body.appendChild(makeRailSection(L('Hi-Res · 무손실 음원'), makeGroupedTrackColumns(hires, L('Hi-Res 무손실'))));
      if (window.LocalMusic.albums.length) {
        body.appendChild(makeRailSection(L('추천 앨범'), window.LocalMusic.albums.slice(0, 14).map(function (album) {
          return makeMediaCard(album, { kind: 'album', sub: album.artist, onOpen: function () { window.App.pushView('album', { source: 'local', item: album }); } });
        })));
      }
    } else if (src === 'spotify') {
      return exploreSpotify(container, body);
    } else if (src === 'tidal') {
      return exploreTidal(container, body);
    } else {
      exploreYtm(body);
    }
  }

  function exploreSpotify(container, body) {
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
    expBody.innerHTML = L('<div style="padding:20px;color:var(--fg-2)">불러오는 중…</div>');
    body.appendChild(expBody);
    window.Spotify.getExplore(spExploreGenre).then(function (d) {
      if (!document.body.contains(expBody)) return;
      expBody.innerHTML = '';
      if (d.tracks && d.tracks.length) {
        expBody.appendChild(makeRailSection(L('나를 위한 추천 곡'), makeGroupedTrackColumns(d.tracks, L('탐색 추천'))));
      }
      if (d.becauseAlbums && d.becauseAlbums.length && d.becauseArtist) {
        expBody.appendChild(makeRailSection(d.becauseArtist + L('의 앨범 및 싱글'), d.becauseAlbums.map(function (album) {
          return makeMediaCard(album, { kind: 'album', sub: album.year ? String(album.year) : album.artist, onOpen: function () { window.App.pushView('album', { source: 'spotify', rawId: album.rawId, item: album }); } });
        })));
      }
      if (d.newReleases && d.newReleases.length) {
        expBody.appendChild(makeRailSection(L('발견한 앨범'), d.newReleases.map(function (album) {
          return makeMediaCard(album, { kind: 'album', sub: album.artist, onOpen: function () { window.App.pushView('album', { source: 'spotify', rawId: album.rawId, item: album }); } });
        })));
      }
      if (!expBody.children.length) {
        expBody.innerHTML = L('<div class="empty-card"><div class="empty-title">탐색 항목을 불러오지 못했어요.</div></div>');
      }
    });
  }

  function exploreTidal(container, body) {
    if (!window.Tidal || !window.Tidal.isConnected()) { renderTidalHome(body); return; }
    var tdGenres = [
      { id: 'Top Hits', label: L('인기 차트') }, { id: 'K-Pop', label: 'K-Pop' },
      { id: 'HiRes FLAC', label: 'Hi-Res' }, { id: 'Jazz', label: L('재즈') },
      { id: 'Classical', label: L('클래식') }, { id: 'Electronic', label: L('일렉트로닉') },
      { id: 'Hip-Hop', label: L('힙합') }, { id: 'Rock', label: L('록') }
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
    tdExpBody.innerHTML = L('<div style="padding:20px;color:var(--fg-2)">불러오는 중…</div>');
    body.appendChild(tdExpBody);
    loadTidalGenre(tdExpBody);
  }

  function loadTidalGenre(tdExpBody) {
    window.Tidal.search(tdExploreGenre).then(function (d) {
      if (!document.body.contains(tdExpBody)) return;
      tdExpBody.innerHTML = '';
      if (d.tracks && d.tracks.length) {
        tdExpBody.appendChild(makeRailSection(L('TIDAL 추천 곡'), makeGroupedTrackColumns(d.tracks, L('TIDAL 탐색'))));
      }
      if (d.albums && d.albums.length) {
        tdExpBody.appendChild(makeRailSection(L('발견한 앨범'), d.albums.map(function (album) {
          return makeMediaCard(album, { kind: 'album', sub: album.artist, onOpen: function () { window.App.pushView('album', { source: 'tidal', rawId: album.rawId, item: album }); } });
        })));
      }
      if (d.playlists && d.playlists.length) {
        tdExpBody.appendChild(makeRailSection(L('플레이리스트'), d.playlists.map(function (playlist) {
          return makeMediaCard(playlist, { kind: 'playlist', sub: playlist.count ? (Ln(playlist.count, L('곡'))) : '', onOpen: function () { window.App.pushView('playlist', { source: 'tidal', rawId: playlist.rawId, item: playlist }); } });
        })));
      }
      if (!tdExpBody.children.length) {
        tdExpBody.innerHTML = L('<div class="empty-card"><div class="empty-title">탐색 항목을 불러오지 못했어요.</div></div>');
      }
    }).catch(function () {
      if (document.body.contains(tdExpBody)) {
        tdExpBody.innerHTML = L('<div class="empty-card"><div class="empty-title">탐색 항목을 불러오지 못했어요.</div></div>');
      }
    });
  }

  function exploreYtm(body) {
    body.innerHTML = L('<div style="padding:20px;color:var(--fg-2)">불러오는 중…</div>');
    window.YouTubeMusic.getExplore().then(function (d) {
      if (!document.body.contains(body)) return;
      body.innerHTML = '';
      var shelves = (d && d.shelves) || [];
      if (!shelves.length) {
        body.innerHTML = L('<div class="empty-card"><div class="empty-title">탐색 항목을 불러오지 못했어요.</div></div>');
        return;
      }
      var expDescs = (d.shelves || []).map(function (shelf) {
        return {
          title: shelf.title,
          count: shelf.items.length,
          canPair: shelf.items.length <= 5,
          makeNodes: function () { return shelf.items.map(function (item, i) { return makeMediaCard(item, { kind: item.kind, onOpen: function () { openYtmOrSpItem(item, shelf.items, i); } }); }); },
          makeWideNodes: function () { return shelf.items.map(function (item, i) { return makeWideFeatureCard(item, { kind: item.kind, onOpen: function () { openYtmOrSpItem(item, shelf.items, i); } }); }); }
        };
      });
      appendAdaptiveShelves(body, expDescs);
    }).catch(function () {
      if (document.body.contains(body)) {
        body.innerHTML = L('<div class="empty-card"><div class="empty-title">탐색 항목을 불러오지 못했어요.</div></div>');
      }
    });
  }

  var selectedArtistKey = '';
  var songSortCol = 'title';
  var songSortAsc = true;

  var matchedQuery = null, matcher = null;
  function matchQuery(query, fields) {
    if (query !== matchedQuery) { matchedQuery = query; matcher = window.searchText(query); }
    return matcher.matches(fields);
  }

  function librarySort() { return window.Bridge.prefs.libSort || 'default'; }
  function libGridClass() { return 'card-grid' + (window.Bridge.prefs.libList === true ? ' is-list' : ''); }

  function sortLibArr(list) {
    var cp = list.slice();
    var songs = function (item) { return item.tracks ? item.tracks.length : item.count || 0; };
    if (librarySort() === 'count') cp.sort(function (a, b) { return songs(b) - songs(a); });
    if (librarySort() === 'title') cp.sort(function (a, b) { return String(a.title || a.name || '').localeCompare(String(b.title || b.name || ''), 'ko'); });
    else if (librarySort() === 'artist') cp.sort(function (a, b) { return String(a.artist || a.name || '').localeCompare(String(b.artist || b.name || ''), 'ko'); });
    return cp;
  }

  function updateLibHeader(title, q, matchCount) {
    // B1D8: a list that was still loading must not put its title on the screen that is shown by now
    if (!window.App || !window.App.setPageHeader || !window.App.shows(title)) return;
    var s = String(q || '').trim();
    if (!s) {
      window.App.setPageHeader(title, '');
    } else {
      window.App.setPageHeader(title, "'" + s + L("' 검색 결과 표시 중 · ") + (matchCount > 0 ? (matchCount + L('개')) : L('항목 없음')));
    }
  }

  function makeLibEmptyState(src, query) {
    var s = String(query || '').trim();
    var box = document.createElement('div');
    box.className = 'empty-card';
    box.style.margin = '48px auto';
    box.style.maxWidth = '420px';
    box.style.textAlign = 'center';
    box.style.padding = '40px 28px';
    box.innerHTML = '<div style="width:52px;height:52px;margin:0 auto 14px;border-radius:14px;background:var(--placeholder);display:grid;place-items:center;color:var(--fg-2)">' + window.Icons.svg('music') + '</div>'
      + '<div class="empty-title" style="font-size:18px;font-weight:800;margin-bottom:6px">' + (s ? L('일치하는 항목 없음') : L('보관함에 음악 추가')) + '</div>'
      + '<div style="font-size:13px;color:var(--fg-2);margin-bottom:18px">' + (s ? ("'" + esc(s) + L("'에 대한 검색 결과가 없어요.")) : (src === 'local' ? L('음악 폴더를 추가하거나 오디오 파일을 창에 끌어다 놓아 보세요.') : L('홈 및 탐색에서 좋아하는 음악을 둘러보세요.'))) + '</div>';
    var cta = document.createElement('button');
    cta.className = 'btn btn-primary';
    cta.textContent = src === 'local' && !s ? L('음악 폴더 추가') : (s ? L('검색 지우기') : L('홈 둘러보기'));
    cta.onclick = function () {
      if (src === 'local' && !s) addLocalFolderAndScan().then(function () { window.App.renderCurrent(); });
      else if (s) {
        var input = document.getElementById('global-search-input');
        if (input) { input.value = ''; input.dispatchEvent(new Event('input')); }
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
      return spotifyLibrary();
    }
    if (src === 'tidal') {
      return tidalLibrary();
    }
    if (!window.YouTubeMusic.isSignedIn()) return Promise.resolve({ source: 'ytm', disconnected: true, tracks: [], albums: [], recentAlbums: [], artists: [], playlists: [] });
    return window.YouTubeMusic.getLibrary().then(function (library) {
      if (window.Player && window.Player.syncLikedIds && library.liked) window.Player.syncLikedIds(library.liked);
      return {
        source: 'ytm',
        tracks: library.liked || [],
        albums: library.albums || [],
        recentAlbums: library.albums || [],
        artists: library.artists || [],
        playlists: library.playlists || []
      };
    });
  }

  function spotifyLibrary() {
    if (!window.Spotify.isConnected()) return Promise.resolve({ source: 'spotify', disconnected: true, tracks: [], albums: [], recentAlbums: [], artists: [], playlists: [] });
    return window.Spotify.getLibrary().then(function (library) {
      if (window.Player && window.Player.syncLikedIds && library.liked) window.Player.syncLikedIds(library.liked);
      return {
        source: 'spotify',
        tracks: library.liked || [],
        albums: library.albums || [],
        recentAlbums: library.albums || [],
        artists: library.artists || [],
        playlists: library.playlists || []
      };
    });
  }

  function tidalLibrary() {
    if (!window.Tidal || !window.Tidal.isConnected()) return Promise.resolve({ source: 'tidal', disconnected: true, tracks: [], albums: [], recentAlbums: [], artists: [], playlists: [] });
    return window.Tidal.getLibrary().then(function (library) {
      if (window.Player && window.Player.syncLikedIds && library.tracks) window.Player.syncLikedIds(library.tracks);
      return {
        source: 'tidal',
        tracks: library.tracks || [],
        albums: library.albums || [],
        recentAlbums: library.albums || [],
        artists: library.artists || [],
        playlists: library.playlists || []
      };
    });
  }

  function makeMosaicArtNode(playlist) {
    var box = document.createElement('div');
    box.className = 'm-art-box';
    var tracks = playlist.tracks || [];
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
    } else if (playlist.art || arts[0]) {
      box.innerHTML = '<img class="m-art-img" decoding="async" src="' + esc(playlist.art || arts[0]) + '">';
    } else {
      box.innerHTML = '<div class="m-art-ph">' + window.Icons.svg('unified') + '</div>';
    }
    return box;
  }

  /** Order of the library's albums, artists and playlists; B1E3: kept, with "most songs" and a list view. */
  function openSortMenu(anchor, tab) {
    var prefs = window.Bridge.prefs;
    var keep = function (name, value) { prefs[name] = value; window.Bridge.savePrefs(); window.App.renderCurrent(); };
    var sorts = [['default', 'clock', L('기본 / 최근 추가순')], ['title', 'music', L('제목순 (가나다)')], ['artist', 'artist', L('아티스트순')], ['count', 'list', L('곡 많은 순')]];
    var entries = sorts.map(function (s) {
      return { icon: s[1], label: s[2], checkable: true, checked: librarySort() === s[0], onClick: function () { keep('libSort', s[0]); } };
    });
    if (['recent', 'albums', 'playlists'].indexOf(tab) >= 0) entries.push({ icon: 'sidebar', label: L('목록으로 보기'), checkable: true, checked: prefs.libList === true, onClick: function () { keep('libList', prefs.libList !== true); } });
    window.Glass.menu(anchor, entries);
  }

  function appendChunked(parent, list, renderItem, firstBatch, chunkSize) {
    var total = list.length;
    var first = Math.min(total, firstBatch || 80);
    var step = chunkSize || 120;
    var frag = document.createDocumentFragment();
    for (var i = 0; i < first; i++) frag.appendChild(renderItem(list[i], i));
    parent.appendChild(frag);
    if (first >= total) return;
    var idx = first;
    function pump() {
      if (!parent.isConnected) return;
      var end = Math.min(total, idx + step);
      var f = document.createDocumentFragment();
      for (; idx < end; idx++) f.appendChild(renderItem(list[idx], idx));
      parent.appendChild(f);
      if (idx < total) requestAnimationFrame(pump);
    }
    requestAnimationFrame(pump);
  }

  function renderRecent(container, query) {
    container.innerHTML = L('<div style="padding:24px;color:var(--fg-2)">불러오는 중…</div>');
    getActiveLibraryData().then(function (data) {
      container.innerHTML = '';
      var wrap = document.createElement('div'); wrap.className = 'page-enter';
      if (data.disconnected) {
        updateLibHeader(L('최근 추가된 항목'), query, 0);
        if (data.source === 'spotify') renderSpotifyHome(wrap);
        else if (data.source === 'tidal') renderTidalHome(wrap);
        else renderYtmHome(wrap);
        container.appendChild(wrap);
        return;
      }
      var list = (data.recentAlbums || []).filter(function (album) { return matchQuery(query, [album.title, album.name, album.artist]); });
      if (librarySort() !== 'default') list = sortLibArr(list);
      updateLibHeader(L('최근 추가된 항목'), query, list.length);
      if (!list.length) {
        wrap.appendChild(makeLibEmptyState(data.source, query));
        container.appendChild(wrap);
        return;
      }
      var grid = document.createElement('div'); grid.className = libGridClass();
      wrap.appendChild(grid);
      container.appendChild(wrap);
      appendChunked(grid, list, function (album) {
        return makeMediaCard(album, {
          kind: 'album',
          sub: album.artist || '',
          onOpen: function () {
            if (data.source === 'local') window.App.pushView('album', { source: 'local', item: album, name: album.name || album.title });
            else window.App.pushView('album', { source: data.source, rawId: album.rawId || album.id, item: album, name: album.name || album.title });
          }
        });
      }, 60, 100);
    });
  }

  function renderAlbumsView(container, query) {
    container.innerHTML = L('<div style="padding:24px;color:var(--fg-2)">불러오는 중…</div>');
    getActiveLibraryData().then(function (data) {
      container.innerHTML = '';
      var wrap = document.createElement('div'); wrap.className = 'page-enter';
      if (data.disconnected) {
        updateLibHeader(L('앨범'), query, 0);
        if (data.source === 'spotify') renderSpotifyHome(wrap);
        else if (data.source === 'tidal') renderTidalHome(wrap);
        else renderYtmHome(wrap);
        container.appendChild(wrap);
        return;
      }
      var list = sortLibArr((data.albums || []).filter(function (album) { return matchQuery(query, [album.title, album.name, album.artist]); }));
      updateLibHeader(L('앨범'), query, list.length);
      if (!list.length) {
        wrap.appendChild(makeLibEmptyState(data.source, query));
        container.appendChild(wrap);
        return;
      }
      var grid = document.createElement('div'); grid.className = libGridClass();
      wrap.appendChild(grid);
      container.appendChild(wrap);
      appendChunked(grid, list, function (album) {
        return makeMediaCard(album, {
          kind: 'album',
          sub: album.artist || '',
          onOpen: function () {
            if (data.source === 'local') window.App.pushView('album', { source: 'local', item: album, name: album.name || album.title });
            else window.App.pushView('album', { source: data.source, rawId: album.rawId || album.id, item: album, name: album.name || album.title });
          }
        });
      }, 60, 100);
    });
  }

  /** The chosen service is not signed in: its sign-in screen takes the place of the list. */
  function showDisconnected(container, wrap, data, title, query) {
    updateLibHeader(title, query, 0);
    if (data.source === 'spotify') renderSpotifyHome(wrap);
    else if (data.source === 'tidal') renderTidalHome(wrap);
    else renderYtmHome(wrap);
    container.appendChild(wrap);
  }

  function renderArtistsSplit(container, query) {
    container.innerHTML = L('<div style="padding:24px;color:var(--fg-2)">불러오는 중…</div>');
    getActiveLibraryData().then(function (data) {
      container.innerHTML = '';
      var wrap = document.createElement('div'); wrap.className = 'page-enter';
      if (data.disconnected) { showDisconnected(container, wrap, data, L('아티스트'), query); return; }
      var list = sortLibArr((data.artists || []).filter(function (artist) { return matchQuery(query, [artist.name, artist.title]); }));
      updateLibHeader(L('아티스트'), query, list.length);
      if (!list.length) {
        wrap.appendChild(makeLibEmptyState(data.source, query));
        container.appendChild(wrap);
        return;
      }

      var split = document.createElement('div'); split.className = 'artists-split';
      var left = document.createElement('div'); left.className = 'artists-list-col';
      var right = document.createElement('div'); right.className = 'artists-detail-col';
      left.innerHTML = '<div class="artists-sub-hdr">' + window.Icons.svg('artist') + L('<span>모든 아티스트 · ') + list.length + L('명</span></div>');

      var selected = list.find(function (a) { return (a.id || a.rawId || a.name) === selectedArtistKey; }) || list[0];
      selectedArtistKey = selected.id || selected.rawId || selected.name;

      function paintArtistPane(artist) {
        right.innerHTML = '';
        if (data.source === 'local') {
          paintLocalArtist(right, artist);
        } else {
          renderArtistDetail(right, { source: data.source, rawId: artist.rawId || artist.id, name: artist.name, item: artist });
        }
      }

      addArtistRows(list, left, paintArtistPane);

      paintArtistPane(selected);
      split.appendChild(left);
      split.appendChild(right);
      wrap.appendChild(split);
      container.appendChild(wrap);
    });
  }

  function paintLocalArtist(right, artist) {
    var tracks = artist.tracks || [];
    var head = document.createElement('div'); head.className = 'artists-detail-head';
    head.innerHTML = '<div><h2 class="adh-title">' + esc(artist.name) + '</h2>'
      + '<div class="adh-sub">' + (artist.albums ? Ln(artist.albums.length, L('개 앨범 · ')) : '') + tracks.length + L('곡</div></div>')
      + '<div class="adh-actions">'
      + '<button id="as-play" class="btn btn-primary">' + window.Icons.svg('play') + L('재생</button>')
      + '<button id="as-shuf" class="btn btn-soft">' + window.Icons.svg('shuffle') + L('셔플</button>')
      + '</div>';
    right.appendChild(head);
    head.querySelector('#as-play').onclick = function () { if (tracks.length) window.Player.playQueue(tracks, 0, artist.name); };
    head.querySelector('#as-shuf').onclick = function () { if (tracks.length) { window.Bridge.prefs.shuffle = true; window.Player.playQueue(tracks, Math.floor(Math.random() * tracks.length), artist.name); } };

    if (artist.albums && artist.albums.length) {
      var ag = document.createElement('div'); ag.className = 'card-grid'; ag.style.marginBottom = '18px';
      artist.albums.forEach(function (album) {
        ag.appendChild(makeMediaCard(album, { kind: 'album', sub: album.year || '', onOpen: function () { window.App.pushView('album', { source: 'local', item: album, name: album.name || album.title }); } }));
      });
      right.appendChild(ag);
    }
    tracks.forEach(function (t, i) { right.appendChild(makeTrackRow(t, i, tracks, artist.name, { numbered: true })); });
  }

  function addArtistRows(list, left, paintArtistPane) {
    list.forEach(function (artist) {
      var key = artist.id || artist.rawId || artist.name;
      var row = document.createElement('button');
      row.type = 'button';
      row.className = 'artist-list-row' + (key === selectedArtistKey ? ' is-active' : '');
      row.innerHTML = '<div class="alr-av">' + (artist.art ? '<img loading="lazy" src="' + esc(artist.art) + '">' : window.Icons.svg('artist')) + '</div>'
        + '<span class="alr-name">' + esc(artist.name) + '</span>'
        + (artist.tracks ? '<span class="alr-sub">' + artist.tracks.length + '</span>' : '');
      row.onclick = function () {
        selectedArtistKey = key;
        left.querySelectorAll('.artist-list-row').forEach(function (n) { n.classList.remove('is-active'); });
        row.classList.add('is-active');
        paintArtistPane(artist);
      };
      left.appendChild(row);
    });
  }

  function renderSongsTable(container, query) {
    container.innerHTML = L('<div style="padding:24px;color:var(--fg-2)">불러오는 중…</div>');
    getActiveLibraryData().then(function (data) {
      container.innerHTML = '';
      var wrap = document.createElement('div'); wrap.className = 'page-enter';
      if (data.disconnected) { showDisconnected(container, wrap, data, L('노래'), query); return; }
      var list = (data.tracks || []).filter(function (track) { return matchQuery(query, [track.title, track.artist, track.album, track.genre]); });
      updateLibHeader(L('노래'), query, list.length);
      if (!list.length) {
        wrap.appendChild(makeLibEmptyState(data.source, query));
        container.appendChild(wrap);
        return;
      }

      list = list.slice().sort(function (a, b) {
        var av = songSortCol === 'duration' ? Number(a.duration || 0) : String(a[songSortCol] || '');
        var bv = songSortCol === 'duration' ? Number(b.duration || 0) : String(b[songSortCol] || '');
        var cmp = typeof av === 'number' ? (av - bv) : av.localeCompare(bv, 'ko');
        return songSortAsc ? cmp : -cmp;
      });

      var table = makeSongsHead(container, query);

      var tbody = document.createElement('tbody');
      var curId = window.Player.currentTrack && window.Player.currentTrack.id;
      table.appendChild(tbody);
      wrap.appendChild(table);
      container.appendChild(wrap);
      new window.RowWindow({
        scroller: container.closest('.stage') || container, box: tbody, tag: 'tr', count: list.length, height: 41,
        make: function (i) { return songRow(list, curId, list[i], i); }
      });
    });
  }

  function makeSongsHead(container, query) {
    var cols = [
      { k: 'title', label: L('제목'), cls: '' },
      { k: 'duration', label: L('길이'), cls: '' },
      { k: 'artist', label: L('아티스트'), cls: '' },
      { k: 'album', label: L('앨범'), cls: 'st-col-album' },
      { k: 'genre', label: L('장르'), cls: 'st-col-genre' },
      { k: 'source', label: L('출처'), cls: 'st-col-src' }
    ];
    var table = document.createElement('table'); table.className = 'songs-table';
    var thead = document.createElement('thead');
    var trH = document.createElement('tr');
    cols.forEach(function (c) {
      var th = document.createElement('th');
      th.className = (c.cls ? c.cls + ' ' : '') + (songSortCol === c.k ? 'is-sorted' : '');
      th.innerHTML = c.label + (songSortCol === c.k ? (songSortAsc ? ' ▲' : ' ▼') : '');
      th.onclick = function () {
        if (songSortCol === c.k) songSortAsc = !songSortAsc;
        else { songSortCol = c.k; songSortAsc = true; }
        renderSongsTable(container, query);
      };
      trH.appendChild(th);
    });
    thead.appendChild(trH);
    table.appendChild(thead);
    return table;
  }

  function songRow(list, curId, track, i) {
    var tr = document.createElement('tr');
    var isCur = window.Player.isCurrentTrack ? window.Player.isCurrentTrack(track) : (track.id === curId);
    tr.className = 'st-row' + (i % 2 ? ' is-odd' : '') + (isCur ? (' is-playing' + (window.Player.isPlaying ? '' : ' is-paused')) : '');
    tr.dataset.trackId = track.id || '';
    tr.dataset.trackUri = track.uri || '';
    tr.dataset.rawId = track.rawId || '';
    var srcName = track.source === 'spotify' ? 'Spotify' : (track.source === 'ytm' ? 'YouTube Music' : (track.source === 'tidal' ? 'TIDAL' : L('내 기기')));
    tr.innerHTML = '<td><div class="st-title-cell"><div class="st-thumb' + window.Motion.wideCls(track.art) + '">'
      + (track.art ? '<img loading="lazy" decoding="async" src="' + esc(track.art) + '">' : window.Icons.svg('music'))
      + '<span class="t-art-eq" aria-hidden="true"><span class="t-eq"><i></i><i></i><i></i><i></i></span></span>'
      + '</div><span class="st-title-txt">' + esc(track.title) + '</span></div></td>'
      + '<td style="color:var(--fg-2);font-variant-numeric:tabular-nums">' + (track.duration > 0 ? window.Bridge.fmtTime(track.duration) : '—') + '</td>'
      + '<td>' + esc(track.artist || '—') + '</td>'
      + '<td class="st-col-album">' + esc(track.album || '—') + '</td>'
      + '<td class="st-col-genre">' + esc(track.genre || '—') + '</td>'
      + '<td class="st-col-src">' + window.Unified.badgeHtml(track.source) + ' <span style="font-size:11.5px;color:var(--fg-2)">' + srcName + '</span></td>';
    tr.addEventListener('click', function () { window.Player.playQueue(list, i, L('노래')); });
    tr.addEventListener('contextmenu', function (e) { e.preventDefault(); window.Player.openTrackMenu({ x: e.clientX, y: e.clientY }, track); });
    return tr;
  }

  function renderLikedView(container, query) {
    container.innerHTML = L('<div style="padding:24px;color:var(--fg-2)">불러오는 중…</div>');
    getActiveLibraryData().then(function (data) {
      var loadFallback = Promise.resolve(data.tracks || []);
      if (!data.disconnected && data.source === 'ytm' && !(data.tracks && data.tracks.length) && window.YouTubeMusic.getAlbumOrPlaylist) {
        loadFallback = window.YouTubeMusic.getAlbumOrPlaylist('VLLM', { title: L('좋아요 표시한 곡') }).then(function (playlist) {
          return (playlist && playlist.tracks) || [];
        }).catch(function () { return []; });
      }
      return loadFallback.then(function (baseTracks) {
        if (!document.body.contains(container)) return;
        container.innerHTML = '';
        var wrap = document.createElement('div'); wrap.className = 'page-enter';
        if (data.disconnected) { showDisconnected(container, wrap, data, L('좋아요 표시한 곡'), query); return; }
        var pool = collectLiked(data, baseTracks);

        var list = sortLibArr(pool.filter(function (track) { return matchQuery(query, [track.title, track.artist, track.album]); }));
        updateLibHeader(L('좋아요 표시한 곡'), query, list.length);

        var srcLabel = data.source === 'spotify' ? 'Spotify' : (data.source === 'ytm' ? 'YouTube Music' : (data.source === 'tidal' ? 'TIDAL' : L('내 기기 음악')));
        var hero = makeLikedHero(wrap, list, srcLabel);
        if (list.length) {
          hero.querySelector('#lk-play').onclick = function () { window.Player.playQueue(list, 0, L('좋아요 표시한 곡')); };
          hero.querySelector('#lk-shuf').onclick = function () { window.Bridge.prefs.shuffle = true; window.Player.playQueue(list, Math.floor(Math.random() * list.length), L('좋아요 표시한 곡')); };
          container.appendChild(wrap);
          appendChunked(wrap, list, function (t, i) {
            return makeTrackRow(t, i, list, L('좋아요 표시한 곡'), { numbered: true, showSource: true });
          }, 80, 120);
          return;
        } else {
          addNoLikedYet(query, wrap);
        }
        container.appendChild(wrap);
      });
    });
  }

  function collectLiked(data, baseTracks) {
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
    return pool;
  }

  function makeLikedHero(wrap, list, srcLabel) {
    var hero = document.createElement('div');
    hero.className = 'detail-center-hero';
    hero.innerHTML = '<div class="detail-center-art" style="display:grid;place-items:center;background:linear-gradient(135deg,var(--accent),color-mix(in srgb,var(--accent) 45%,#000));color:#fff">'
      + '<span style="width:74px;height:74px;display:inline-flex">' + window.Icons.svg('heartFill') + '</span></div>'
      + L('<h1 class="detail-center-title">좋아요 표시한 곡</h1>')
      + '<div class="detail-center-sub">' + esc(srcLabel + ' · ' + Ln(list.length, L('곡'))) + '</div>'
      + (list.length ? '<div class="detail-pill-pair">'
        + '<button id="lk-play" class="detail-big-pill is-primary">' + window.Icons.svg('play') + L('재생</button>')
        + '<button id="lk-shuf" class="detail-big-pill is-soft">' + window.Icons.svg('shuffle') + L('셔플</button>')
        + '</div>' : '');
    wrap.appendChild(hero);
    return hero;
  }

  function addNoLikedYet(query, wrap) {
    var emp = document.createElement('div');
    emp.className = 'empty-card';
    emp.style.marginTop = '12px';
    emp.innerHTML = '<div class="empty-ico">' + window.Icons.svg('heart') + '</div>'
      + '<div class="empty-title">' + (query ? L('일치하는 곡이 없어요') : L('좋아요 표시한 곡이 아직 없어요')) + '</div>'
      + L('<div class="empty-sub">곡의 하트 버튼을 누르면 이곳에 모여 바로 재생할 수 있어요.</div>');
    wrap.appendChild(emp);
  }

  function renderPlaylistsGrid(container, query) {
    container.innerHTML = L('<div style="padding:24px;color:var(--fg-2)">불러오는 중…</div>');
    getActiveLibraryData().then(function (data) {
      container.innerHTML = '';
      var wrap = document.createElement('div'); wrap.className = 'page-enter';

      addNewPlaylistBar(wrap);

      var showLikedCard = matchQuery(query, [L('좋아요 표시한 곡'), L('좋아요'), 'liked']);
      var unified = sortLibArr((window.Unified.list || []).filter(function (playlist) { return matchQuery(query, [playlist.name, playlist.desc]); }));
      var remotePls = sortLibArr((data.playlists || []).filter(function (playlist) { return matchQuery(query, [playlist.name, playlist.title, playlist.owner]); }));
      var total = (showLikedCard ? 1 : 0) + unified.length + remotePls.length;
      updateLibHeader(L('모든 플레이리스트'), query, total);

      if (!total) {
        wrap.appendChild(makeLibEmptyState(data.source, query));
        container.appendChild(wrap);
        return;
      }

      var grid = document.createElement('div'); grid.className = libGridClass();
      if (showLikedCard) {
        addLikedCard(grid);
      }
      addUnifiedCards(unified, grid);
      remotePls.forEach(function (playlist) {
        grid.appendChild(makeMediaCard(playlist, {
          kind: 'playlist',
          sub: (playlist.count ? Ln(playlist.count, L('곡')) : (playlist.owner || '')),
          onOpen: function () { window.App.pushView('playlist', { source: data.source, rawId: playlist.rawId || playlist.id, item: playlist, name: playlist.name || playlist.title }); }
        }));
      });
      wrap.appendChild(grid);
      container.appendChild(wrap);
    });
  }

  function addNewPlaylistBar(wrap) {
    var topAct = document.createElement('div');
    topAct.style.cssText = 'display:flex;align-items:center;justify-content:space-between;margin-bottom:14px';
    topAct.innerHTML = L('<span style="font-size:13px;color:var(--fg-2)">공용 플레이리스트와 연동된 플레이리스트</span>')
      + '<div style="display:flex;gap:8px">'
      + L('<button id="pl-imp-m3u" class="btn btn-soft">M3U/M3U8 가져오기</button>')
      + '<button id="pl-mk-new" class="btn btn-soft">' + window.Icons.svg('plus') + L('새 공용 플레이리스트</button></div>');
    wrap.appendChild(topAct);
    topAct.querySelector('#pl-imp-m3u').onclick = function () { window.Unified.importM3u(); };
    topAct.querySelector('#pl-mk-new').onclick = openCreateUnifiedSheet;
  }

  function addLikedCard(grid) {
    var lkCard = document.createElement('div'); lkCard.className = 'm-card';
    lkCard.innerHTML = '<div class="m-art-box"><div class="m-art-ph" style="background:linear-gradient(135deg,var(--accent),color-mix(in srgb,var(--accent) 45%,#000));color:#fff">'
      + window.Icons.svg('heartFill') + '</div></div>'
      + L('<div><div class="m-card-title">좋아요 표시한 곡</div><div class="m-card-sub">보관함 · 고정 목록</div></div>');
    lkCard.onclick = function () { window.App.navigate('liked'); };
    grid.appendChild(lkCard);
  }

  function addUnifiedCards(unified, grid) {
    unified.forEach(function (playlist) {
      var card = document.createElement('div'); card.className = 'm-card';
      card.appendChild(makeMosaicArtNode(playlist));
      var meta = document.createElement('div');
      meta.innerHTML = '<div class="m-card-title">' + esc(playlist.name) + L('</div><div class="m-card-sub">공용 · ') + (playlist.tracks ? playlist.tracks.length : 0) + L('곡</div>');
      card.appendChild(meta);
      attachCardMenu(card, playlist);
      card.onclick = function () { window.App.pushView('unified', { id: playlist.id, name: playlist.name }); };
      grid.appendChild(card);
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
    if (window.App && window.App.setPageHeader) window.App.setPageHeader(q ? ('"' + q + '"') : L('검색'), '');

    var sugBox = document.createElement('div');
    sugBox.className = 'search-suggest-row';
    wrap.appendChild(sugBox);

    var mine = document.createElement('div'); wrap.appendChild(mine);
    var body = document.createElement('div'); wrap.appendChild(body); container.appendChild(wrap);
    var byLyrics = document.createElement('div'); wrap.appendChild(byLyrics);

    if (!q) {
      return showSearchStart(container, body);
    }

    rememberSearch(q);
    showMyPlaylists(mine, body, q);
    window.Lyrics.search(q).then(function (hits) { if (reqId === searchReqSeq) showLyricHits(byLyrics, body, q, hits); });

    // Instant live search suggestions (Local matches + YouTube Music InnerTube suggestions!)
    var localRes = window.LocalMusic.search(q);
    showSuggestions(reqId, q, sugBox, localRes);

    // Search active service (Spotify, YTM, or TIDAL) + Local Music cleanly, with loading & empty states
    var src = window.Bridge.prefs.source || 'local';
    var spP = (src === 'spotify' && window.Spotify.isConnected()) ? window.Spotify.search(q).catch(function () { return null; }) : Promise.resolve(null);
    var tdP = (src === 'tidal' && window.Tidal && window.Tidal.isConnected()) ? window.Tidal.search(q).catch(function () { return null; }) : Promise.resolve(null);
    var ytP = (src === 'ytm' || (src === 'spotify' && !window.Spotify.isConnected()) || (src === 'tidal' && (!window.Tidal || !window.Tidal.isConnected()))) ? window.YouTubeMusic.search(q).catch(function () { return null; }) : Promise.resolve(null);

    function paint(rem, done) {
      if (reqId !== searchReqSeq) return;
      return paintSearchResults(q, body, localRes, rem, done);
    }

    paint(null, src === 'local');
    showRemoteResults(spP, tdP, ytP, paint);
  }

  /** B1D8: the listener's own shared and smart playlists come first, whatever service is chosen. */
  function showMyPlaylists(box, body, query) {
    var want = window.searchText(query), stats = null;
    var cards = (window.Unified.list || []).filter(function (p) { return want.matches([p.name, p.desc]); }).map(function (p) {
      return makeMediaCard(p, { kind: 'unified', sub: Ln(p.tracks.length, L('곡 · 공용 플리')), onOpen: function () { window.App.pushView('unified', { id: p.id }); } });
    });
    if (window.LocalMusic.tracks.length) window.Smart.all().filter(function (p) { return want.matches([p.name]); }).forEach(function (p) {
      stats = stats || window.Smart.stats();
      var songs = window.Smart.evaluate(p, null, stats, Date.now());
      cards.push(makeMediaCard(window.Smart.cardItem(p, songs), { kind: 'playlist', sub: Ln(songs.length, L('곡')), onOpen: function () { window.App.pushView('smart', { id: p.id, name: p.name }); } }));
    });
    if (!cards.length) return;
    box.appendChild(makeRailSection(L('내 플레이리스트'), cards));
    body.classList.add('has-lyric-hits');
  }

  /** B1D7: songs whose kept lyrics have these words, below the other results. */
  function showLyricHits(box, body, query, hits) {
    if (!hits.length) return;
    var s = document.createElement('section'); s.className = 'sec-block by-lyrics';
    s.innerHTML = L('<div class="sec-head"><h2 class="sec-title">가사에서 찾은 곡</h2></div>');
    var songs = hits.map(function (h) { return h.track; });
    hits.forEach(function (h, i) { s.appendChild(makeTrackRow(h.track, i, songs, query, { showSource: true, sub: '“' + h.line + '” · ' + h.track.artist })); });
    box.appendChild(s);
    box.previousSibling.classList.toggle('has-lyric-hits', true);
  }

  function showSearchStart(container, body) {
    var recents = window.Bridge.prefs.recentSearches || [];
    if (recents.length) {
      var rSec = document.createElement('section'); rSec.className = 'sec-block';
      rSec.innerHTML = L('<div class="sec-head"><h2 class="sec-title">최근 검색어</h2><button class="chip" id="srch-clr-rec" style="color:var(--accent)">기록 지우기</button></div>');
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
    addRecommendedTerms(body);
    return;
  }

  function addRecommendedTerms(body) {
    var recs = [];
    var seenRec = new Set();
    var addRec = function (s) {
      if (!s || seenRec.has(s.toLowerCase())) return;
      seenRec.add(s.toLowerCase()); recs.push(s);
    };
    var spHome = window.Spotify.getCachedHome && window.Spotify.getCachedHome();
    if (spHome && spHome.topArtists) spHome.topArtists.slice(0, 5).forEach(function (a) { addRec(a.name); });
    (window.LocalMusic.artists || []).slice(0, 4).forEach(function (a) { if (a.name && a.name !== L('알 수 없는 아티스트')) addRec(a.name); });
    ['K-Pop', 'J-Pop', 'Lo-Fi', 'City Pop', 'Acoustic', 'OST', 'Jazz', 'Classical'].forEach(addRec);

    var recSec = document.createElement('section'); recSec.className = 'sec-block';
    recSec.innerHTML = L('<div class="sec-head"><h2 class="sec-title">추천 검색어</h2></div>');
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
  }

  function rememberSearch(q) {
    var list = window.Bridge.prefs.recentSearches || [];
    window.Bridge.prefs.recentSearches = [q].concat(list.filter(function (x) { return x !== q; })).slice(0, 10);
    window.Bridge.savePrefs();
  }

  function showSuggestions(reqId, query, sugBox, localRes) {
    var paintSuggestions = function (list) {
      if (reqId !== searchReqSeq) return;
      var seen = new Set([query.toLowerCase()]);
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
    var localSugs = localRes.artists.map(function (a) { return a.name; }).concat(localRes.tracks.map(function (track) { return track.title; })).slice(0, 4);
    paintSuggestions(localSugs);
    window.YouTubeMusic.getSearchSuggestions(query).then(function (ytSugs) {
      paintSuggestions(ytSugs.concat(localSugs));
    });
  }

  function paintSearchResults(query, body, localRes, rem, done) {
    body.innerHTML = '';
    var tracks = (rem && rem.tracks ? rem.tracks : []).concat(localRes.tracks);
    var albums = (rem && rem.albums ? rem.albums : []).concat(localRes.albums);
    var artists = (rem && rem.artists ? rem.artists : []).concat(localRes.artists);
    var playlists = (rem && rem.playlists ? rem.playlists : []);

    if (!tracks.length && !albums.length && !artists.length && !playlists.length) {
      body.innerHTML = '<div class="empty-card"><div class="empty-title">' + (done ? L('일치하는 검색 결과가 없어요.') : L('검색 중…')) + '</div></div>';
      return;
    }
    if (tracks.length) {
      var s = document.createElement('section'); s.className = 'sec-block';
      s.innerHTML = L('<div class="sec-head"><h2 class="sec-title">노래</h2></div>');
      tracks.slice(0, 18).forEach(function (t, i) { s.appendChild(makeTrackRow(t, i, tracks, query, { showSource: true })); });
      body.appendChild(s);
    }
    if (albums.length) body.appendChild(makeRailSection(L('앨범'), albums.slice(0, 12).map(function (album) { return makeMediaCard(album, { kind: 'album', sub: album.artist, onOpen: function () { window.App.pushView('album', { source: album.source, rawId: album.rawId, item: album }); } }); })));
    if (artists.length) body.appendChild(makeRailSection(L('아티스트'), artists.slice(0, 10).map(function (artist) { return makeMediaCard(artist, { kind: 'artist', onOpen: function () { window.App.pushView('artist', { source: artist.source, rawId: artist.rawId, item: artist, name: artist.name }); } }); })));
    if (playlists.length) body.appendChild(makeRailSection(L('플레이리스트'), playlists.slice(0, 10).map(function (playlist) { return makeMediaCard(playlist, { kind: 'playlist', onOpen: function () { window.App.pushView('playlist', { source: playlist.source, rawId: playlist.rawId, item: playlist }); } }); })));
  }

  function showRemoteResults(spP, tdP, ytP, paint) {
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

  function removeUnified(playlist) {
    var at = window.Unified.list.indexOf(playlist);
    window.Unified.remove(playlist.id);
    window.App.popView();
    window.Bridge.toast('"' + playlist.name + L('" 플레이리스트를 삭제했어요'), 0, { label: L('되돌리기'), onClick: function () {
      if (window.Unified.putBack(playlist, at)) window.App.renderAfterUndo();
    } });
  }

  /** Shows the songs that are in the list twice, and removes them when asked to. */
  function askDuplicates(playlist, container, params) {
    var twice = window.Unified.duplicates(playlist);
    if (!twice.length) { window.Bridge.toast(L('중복된 곡이 없어요')); return; }
    window.Glass.sheet(L('중복 곡 정리'), function (body, close) {
      body.innerHTML = L('<div class="xfer-label">두 번 들어간 곡 ') + Ln(twice.length, L('곡이에요. 먼저 나온 곡은 남겨 둬요.</div>'))
        + '<div class="xfer-list">' + twice.map(function (t) {
          return '<div class="xfer-row"><b>' + esc(t.title) + '</b><span>' + esc(t.artist) + '</span></div>';
        }).join('') + L('</div><div class="xfer-foot"><button class="btn btn-soft">취소</button><button class="btn btn-primary">지우기</button></div>');
      var buttons = body.querySelectorAll('.xfer-foot .btn');
      buttons[0].onclick = close;
      buttons[1].onclick = function () {
        close();
        removeSongs(playlist, twice, L('중복 곡 ') + Ln(twice.length, L('곡을 지웠어요')), container, params);
      };
    });
  }

  function removeSongs(playlist, songs, said, container, params) {
    var undo = window.Unified.removeTracks(playlist.id, songs);
    if (!undo) return;
    renderUnifiedDetail(container, params);
    window.Bridge.toast(said, 0, { label: L('되돌리기'), onClick: function () {
      if (!undo()) window.Bridge.toast(L('이제는 되돌릴 수 없어요'));
      else if (container.isConnected) renderUnifiedDetail(container, params);
    } });
  }

  function renderUnifiedDetail(container, params) {
    var playlist = window.Unified.get(params.id);
    if (!playlist) { window.App.popView(); return; }
    var rename = function () { openRenameUnified(playlist, container, params); };
    var page = window.Detail.open(container, {
      kind: serviceCounts(playlist.tracks) || L('공용 플레이리스트'), title: playlist.name, sub: playlist.desc, phIcon: 'unified',
      art: playlist.art, showSource: true, ctxLabel: playlist.name, sortKey: 'unified:' + playlist.id,
      addIcon: 'edit', addTitle: L('플레이리스트 편집'), onAdd: rename,
      onRemove: function (songs) { removeSongs(playlist, songs, Ln(songs.length, L('곡을 플레이리스트에서 삭제했어요')), container, params); },
      moreMenu: function () {
        var repaint = function () { if (container.isConnected && page.alive()) renderUnifiedDetail(container, params); };
        return [
          { icon: 'edit', label: L('플레이리스트 편집'), onClick: rename },
          { icon: 'album', label: L('커버 변경'), onClick: function () { window.Unified.pickCover(playlist.id).then(function (ok) { if (ok) repaint(); }); } }
        ].concat(playlist.coverAt ? [{ icon: 'close', label: L('원래 커버'), onClick: function () { window.Unified.clearCover(playlist.id); repaint(); } }] : [], [
          { icon: 'share', label: L('다른 서비스로 옮기기'), onClick: function () { window.Transfer.start(playlist.name, playlist.tracks.slice()); } },
          { icon: 'download', label: L('M3U8로 내보내기'), onClick: function () { window.Unified.exportM3u(playlist.id); } },
          { icon: 'check', label: L('중복 곡 정리'), onClick: function () { askDuplicates(playlist, container, params); } },
          { icon: 'trash', label: L('공용 플레이리스트 삭제'), danger: true, onClick: function () { removeUnified(playlist); } }
        ]);
      },
      onMore: function (anchor, trk, index) {
        window.Glass.menu(anchor, [
          { icon: 'play', label: L('바로 재생'), onClick: function () { window.Player.playQueue(playlist.tracks, index, playlist.name); } },
          { icon: 'trash', label: L('플레이리스트에서 삭제'), danger: true, onClick: function () {
            window.Unified.removeTrack(playlist.id, index);
            renderUnifiedDetail(container, params);
            window.Bridge.toast(L('플레이리스트에서 삭제했어요'), 0, { label: L('되돌리기'), onClick: function () {
              if (!window.Unified.putTrackBack(playlist.id, index, trk)) window.Bridge.toast(L('이제는 되돌릴 수 없어요'));
              else if (container.isConnected) renderUnifiedDetail(container, params);
            } });
          } }
        ]);
      }
    });
    page.setTracks(playlist.tracks, true);
    addSuggestions(page, playlist);
  }

  // ---------------------------------------------------------------- B1E6: songs that would suit a shared playlist
  var SUGGESTED = 6;

  /** Songs of this PC first; when they are few, the YouTube Music mix of one of the list's songs fills up. */
  function suggestionsFor(playlist) {
    var own = window.LocalMusic.fitting(playlist.tracks, 30);
    var online = playlist.tracks.filter(function (t) { return t.source === 'ytm' && t.rawId; });
    if (own.length >= SUGGESTED * 2 || !online.length) return Promise.resolve(own);
    var seed = online[Math.floor(Math.random() * online.length)];
    var have = new Set(playlist.tracks.map(function (t) { return t.id; }));
    return window.YouTubeMusic.getRadio(seed.rawId).then(function (mix) {
      return own.concat(mix.filter(function (t) { return !have.has(t.id); }));
    }).catch(function () { return own; });
  }

  function addSuggestions(page, playlist) {
    if (!playlist.tracks.length) return;
    var box = document.createElement('section');
    box.className = 'dt-suggest is-hidden';
    box.innerHTML = '<div class="dt-suggest-head"><div><h3>' + L('어울리는 곡') + '</h3><p>' + L('이 플레이리스트의 아티스트와 장르로 골랐어요') + '</p></div>'
      + '<button class="btn btn-soft">' + L('다른 곡 보기') + '</button></div><div class="dt-list"></div>';
    page.root.appendChild(box);
    var rows = box.querySelector('.dt-list'), pool = [];
    var paint = function () {
      var shown = pool.slice(0, SUGGESTED);
      box.classList.toggle('is-hidden', !shown.length);
      rows.innerHTML = '';
      shown.forEach(function (track, i) {
        var row = makeTrackRow(track, i, shown, L('어울리는 곡'), { showSource: true, onMore: function () { add(track); } });
        var button = row.querySelector('.t-more-btn');
        button.innerHTML = window.Icons.svg('plus');
        button.title = L('플레이리스트에 추가');
        rows.appendChild(row);
      });
    };
    var add = function (track) {
      if (!window.Unified.addTrack(playlist.id, track)) return;
      pool = pool.filter(function (t) { return t !== track; });
      page.spec.kind = serviceCounts(playlist.tracks);
      page.setTracks(playlist.tracks, true);
      paint();
    };
    var load = function () {
      suggestionsFor(playlist).then(function (songs) { if (page.alive()) { pool = songs; paint(); } });
    };
    // the next six of what was found, then a new search
    box.querySelector('button').onclick = function () { pool = pool.slice(SUGGESTED); if (pool.length) paint(); else load(); };
    load();
  }

  /** How many songs come from each service, e.g. "Spotify 3 · YouTube Music 4". */
  function serviceCounts(tracks) {
    var names = { spotify: 'Spotify', ytm: 'YouTube Music', tidal: 'TIDAL', local: L('기기') };
    return Object.keys(names).map(function (src) {
      var n = tracks.filter(function (t) { return (t.source || 'local') === src; }).length;
      return n ? names[src] + ' ' + n : '';
    }).filter(Boolean).join(' · ');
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
      + '<div class="empty-title">' + esc(title || L('불러오지 못했어요')) + '</div>'
      + (msg ? '<div class="empty-sub">' + esc(msg) + '</div>' : '')
      + '<div style="display:flex;gap:8px;justify-content:center;margin-top:8px">'
      + L('<button id="dt-back-btn" class="btn btn-soft">뒤로 가기</button>')
      + L('<button id="dt-retry-btn" class="btn btn-primary">다시 시도</button>')
      + '</div>';
    card.querySelector('#dt-back-btn').onclick = function () { if (window.App && window.App.goBack) window.App.goBack(); };
    card.querySelector('#dt-retry-btn').onclick = function () { if (typeof onRetry === 'function') onRetry(); };
    container.appendChild(card);
  }

  function renderAlbumDetail(container, params) {
    var rawId = stripEntityPrefix(params.rawId || params.browseId || params.id);
    renderCollection(container, params, rawId, {
      view: 'album', kind: L('앨범'), phIcon: 'album', numbered: true,
      retry: function () { renderAlbumDetail(container, params); },
      load: function (onPage) {
        if (params.source === 'local') return Promise.resolve(localAlbum(params));
        if (params.source === 'spotify') return window.Spotify.getAlbum(rawId, onPage);
        if (params.source === 'tidal') return window.Tidal.getAlbum(rawId, onPage);
        return window.YouTubeMusic.getAlbumOrPlaylist(rawId, null, onPage);
      },
      subOf: function (album) { return (album.artist || '') + (album.year ? ', ' + album.year : ''); }
    });
  }

  /** The album as the library has it now: a scan or a new cover makes new album objects. */
  function localAlbum(params) {
    var known = params.item || params.albumObj;
    return known && window.LocalMusic.albums.find(function (a) { return a.id === known.id; }) || known;
  }

  function coverEntries(params, repaint) {
    var album = localAlbum(params);
    if (!album || !album.coverKey) return [];
    var entries = [{ icon: 'album', label: L('커버 변경'), onClick: function () { window.LocalMusic.setCustomAlbumCover(album).then(function (ok) { if (ok) repaint(); }); } }];
    if (album.tracks[0].customCoverFile) entries.push({ icon: 'close', label: L('원래 커버'), onClick: function () { window.LocalMusic.clearAlbumCover(album); repaint(); } });
    return entries;
  }

  function renderPlaylistDetail(container, params) {
    var rawId = stripEntityPrefix(params.rawId || params.browseId || params.id);
    var retry = function () { renderPlaylistDetail(container, params); };
    if (!rawId) { paintLoadError(container, L('플레이리스트 ID가 올바르지 않아요'), '', retry); return; }
    var known = params.item || {};
    var fallbackMeta = { title: params.name || known.title || known.name || '', art: params.art || known.art || '', desc: known.desc || '' };
    renderCollection(container, params, rawId, {
      view: 'playlist', kind: L('플레이리스트'), phIcon: 'music', numbered: false, retry: retry,
      load: function (onPage) {
        if (params.source === 'spotify') return window.Spotify.getPlaylist(rawId, onPage);
        if (params.source === 'tidal') return window.Tidal.getPlaylist(rawId, onPage);
        return window.YouTubeMusic.getAlbumOrPlaylist(rawId, fallbackMeta, onPage);
      },
      subOf: function (playlist) { return playlist.desc || playlist.owner || ''; }
    });
  }

  /** "디스크 2" above the first song of each disc, when the album has more than one. */
  function discHeading(list, i) {
    if (list[0].disc === list[list.length - 1].disc || (i > 0 && list[i - 1].disc === list[i].disc)) return '';
    return list[i].disc > 0 ? L('디스크 ') + list[i].disc : L('기타');
  }

  /** An album or playlist of any service: what the previous screen knew at once, the songs as they load. */
  function renderCollection(container, params, rawId, how) {
    var known = (params.source === 'local' && how.view === 'album' ? localAlbum(params) : params.item || params.albumObj) || {};
    var name = known.title || known.name || params.name || how.kind;
    var latest = known;
    var page = window.Detail.open(container, {
      kind: how.kind, phIcon: how.phIcon, numbered: how.numbered, title: name, sub: how.subOf(known), art: known.art || params.art,
      headingOf: how.view === 'album' && params.source === 'local' ? discHeading : null,
      ctxLabel: name, ctxNav: { view: how.view, params: Object.assign({}, params, { rawId: rawId }) },
      onSub: how.view === 'album' ? function () { openArtistOf(latest, params.source); } : null,
      moreMenu: function () {
        var list = page.tracks || [];
        return list.length ? [{ icon: 'share', label: L('다른 서비스로 옮기기'), onClick: function () { window.Transfer.start(page.spec.ctxLabel || name, list.slice()); } }]
          .concat(how.view === 'album' && params.source === 'local' ? coverEntries(params, function () { if (page.alive()) how.retry(); }) : []) : [];
      }
    });
    var show = function (data, finished) {
      if (!page.alive()) return;
      latest = data;
      var title = data.title || data.name;
      if (title) page.spec.ctxLabel = title;
      if (window.App && window.App.setPageHeader) window.App.setPageHeader(title || name, '');
      page.setHeader({ title: title, sub: how.subOf(data), art: data.art });
      page.setTracks(data.tracks || [], finished);
      if (finished) page.tellHidden(data.hidden);
    };
    var failed = how.kind + (how.view === 'album' ? L('을') : L('를')) + L(' 불러오지 못했어요');
    how.load(function (partial) { show(partial, false); }).then(function (data) {
      if (!page.alive()) return;
      if (!data) { paintLoadError(container, failed, '', how.retry); return; }
      show(data, true);
      if (how.view === 'album' && params.source === 'local') addOtherAlbums(container, data);
    }).catch(function (err) {
      if (page.alive()) paintLoadError(container, failed, (err && err.message) || '', how.retry);
    });
  }

  /** B1D9: below an album of this PC, the other albums of its artist, newest first. */
  function addOtherAlbums(container, album) {
    var by = window.LocalMusic.knownArtist(album.artist) && window.LocalMusic.artists.find(function (a) { return a.name === album.artist; });
    var others = (by && by.albums || []).filter(function (a) { return a.id !== album.id; })
      .sort(function (a, b) { return (b.year || 0) - (a.year || 0); }).slice(0, 30);
    if (!others.length) return;
    container.appendChild(makeRailSection(album.artist + L('의 다른 앨범'), others.map(function (a) {
      return makeMediaCard(a, { kind: 'album', sub: a.year ? String(a.year) : a.artist, onOpen: function () { window.App.pushView('album', { source: 'local', item: a, name: a.name || a.title }); } });
    })));
  }

  function openArtistOf(album, source) {
    var first = album.tracks && album.tracks[0];
    if (first) window.App.openArtistFromTrack(first.source ? first : Object.assign({ source: source }, first));
  }

  function renderArtistDetail(container, params) {
    container.innerHTML = L('<div style="padding:24px;color:var(--fg-2)">불러오는 중…</div>');
    var rawId = stripEntityPrefix(params.rawId || params.browseId || params.id);
    var p = loadArtist(params, rawId);
    p.then(function (artist) {
      if (!document.body.contains(container)) return;
      if (!artist) { container.innerHTML = L('<div class="empty-card"><div class="empty-title">아티스트 정보를 찾을 수 없어요</div></div>'); return; }
      container.innerHTML = '';
      var wrap = document.createElement('div'); wrap.className = 'page-enter';
      var bio = (artist.desc || '').trim();
      var metaParts = [];
      if (artist.monthlyListeners) metaParts.push(artist.monthlyListeners);
      if (artist.followers) metaParts.push(L('팔로워 ') + artist.followers.toLocaleString() + L('명'));
      if (artist.subscriberText) metaParts.push(L('구독자 ') + artist.subscriberText);
      var metaLine = metaParts.join(' · ') || L('아티스트');
      var latest = artist.latestRelease || pickLatestArtistRelease(artist);
      var starOn = !!(artist.following || artist.subscribed);
      var starBtnId = artist.source === 'spotify' ? 'ar-follow' : (artist.source === 'ytm' && artist.channelId ? 'ar-sub' : 'ar-star');
      var latestHtml = latest ? (
        '<div class="ar-latest-card" id="ar-latest-card">'
        + (latest.art ? '<img src="' + esc(latest.art) + '">' : '')
        + '<div class="ar-latest-info">'
        + (latest.year ? '<div class="ar-latest-yr">' + esc(String(latest.year)) + (String(latest.year).indexOf('년') < 0 ? L('년') : '') + '</div>' : '')
        + '<div class="ar-latest-title">' + esc(latest.title || latest.name || '') + '</div>'
        + '<div class="ar-latest-sub">' + (latest.isAlbum === false ? L('최근 싱글') : L('최근 앨범')) + '</div></div>'
        + L('<button class="ar-latest-add" id="ar-latest-add" type="button" title="보관함/플레이리스트">') + window.Icons.svg('plus') + '</button></div>'
      ) : '';
      wrap.innerHTML = '<div class="ar-hero">'
        + (artist.art ? '<div class="ar-hero-bg" style="background-image:url(\'' + esc(artist.art).replace(/'/g, '%27') + '\')"></div>' : '')
        + '<div class="ar-hero-shade"></div>'
        + '<div class="ar-hero-left">'
        + '<h1 class="ar-hero-name">' + esc(artist.name) + '</h1>'
        + '<div class="ar-hero-meta">' + esc(metaLine) + '</div>'
        + '<div class="ar-hero-btns">'
        + L('<button id="ar-shuf" class="ar-btn-circle" title="셔플">') + window.Icons.svg('shuffle') + '</button>'
        + L('<button id="ar-play" class="ar-btn-play" title="재생">') + window.Icons.svg('play') + '</button>'
        + '<button id="' + starBtnId + '" class="ar-btn-circle' + (starOn ? ' is-on' : '') + L('" title="즐겨찾기/팔로우">') + window.Icons.svg(starOn ? 'starFill' : 'star') + '</button>'
        + '</div></div>'
        + latestHtml + '</div>';
      addArtistShelves(artist, wrap);
      container.appendChild(wrap);
      bindArtistButtons(artist, wrap, latest);
    }).catch(function (err) {
      paintLoadError(container, L('아티스트 정보를 불러오지 못했어요'), (err && err.message) || '', function () { renderArtistDetail(container, params); });
    });
  }

  function pickLatestArtistRelease(artist) {
    var list = [];
    (artist.albums || []).forEach(function (a) { list.push(Object.assign({ isAlbum: true }, a)); });
    (artist.singles || []).forEach(function (s) { list.push(Object.assign({ isAlbum: false }, s)); });
    if (!list.length) return null;
    list.sort(function (a, b) {
      return (parseInt(String(b.year || '').replace(/\D/g, ''), 10) || 0) - (parseInt(String(a.year || '').replace(/\D/g, ''), 10) || 0);
    });
    return list[0];
  }

  function loadArtist(params, rawId) {
    var p = params.source === 'local'
      ? Promise.resolve((function () {
          var found = params.item || params.artistObj || window.LocalMusic.artists.find(function (a) { return a.name.toLowerCase() === String(params.name || '').toLowerCase(); });
          return found ? { name: found.name, art: found.art, source: 'local', topTracks: found.tracks, albums: found.albums, singles: [], videos: [], featuredPlaylists: [], artistPlaylists: [], relatedArtists: [] } : null;
        })())
      : (params.source === 'spotify' ? window.Spotify.getArtist(rawId, params.name || (params.item && params.item.name))
      : (params.source === 'tidal' ? window.Tidal.getArtist(rawId).then(function (a) {
          if (a) {
            if (!a.topTracks) a.topTracks = a.tracks || [];
            if ((!a.name || a.name === 'Artist') && (params.name || (params.item && params.item.name))) a.name = params.name || params.item.name;
            if (!a.art && params.item && params.item.art) a.art = params.item.art;
          }
          return a;
        })
      : window.YouTubeMusic.getArtist(rawId)));
    return p;
  }

  function makeReleaseCard(artist, album, group) {
    var single = group === 'single';
    return makeMediaCard(album, {
      kind: 'album',
      sub: single ? (album.year ? (L('싱글 · ') + album.year) : L('싱글'))
        : (album.year ? (String(album.year) + (String(album.year).indexOf('년') < 0 ? L('년') : '')) : album.artist),
      onOpen: function () { window.App.pushView('album', { source: artist.source, rawId: album.rawId, item: album }); }
    });
  }

  /** Spotify gives 10 releases at a time: the rest join their shelves while the page is open. */
  function loadOtherReleases(artist, wrap, addReleases, end) {
    var shown = false;
    function alive() { shown = shown || wrap.isConnected; return !shown || wrap.isConnected; }
    window.Spotify.loadAllReleases(artist, addReleases, alive).then(function (complete) {
      if (complete || !alive()) return;
      var retry = document.createElement('button');
      retry.type = 'button'; retry.className = 'btn btn-soft';
      retry.textContent = L('일부 발매만 표시됨 · 눌러서 이어서 불러오기');
      retry.onclick = function () { retry.remove(); loadOtherReleases(artist, wrap, addReleases, end); };
      wrap.insertBefore(retry, end);
    });
  }

  function addArtistShelves(artist, wrap) {
    // 1. 인기 음악: 4-row multi-column horizontal grid (Photos 2)
    if (artist.topTracks && artist.topTracks.length) {
      var s = document.createElement('section'); s.className = 'sec-block';
      s.innerHTML = L('<div class="sec-head"><h2 class="sec-title">인기 음악</h2></div><div class="ar-pop-grid"></div>');
      var grid = s.querySelector('.ar-pop-grid');
      artist.topTracks.slice(0, 20).forEach(function (t, i) {
        var row = document.createElement('div'); row.className = 'ar-pop-row';
        row.innerHTML = (t.art ? '<img src="' + esc(t.art) + '">' : '<div class="m-art-ph" style="width:46px;height:46px;border-radius:8px">' + window.Icons.svg('music') + '</div>')
          + '<div class="ar-pop-meta"><div class="ar-pop-title">' + esc(t.title || t.name || '') + '</div>'
          + '<div class="ar-pop-sub">' + esc(t.artist || artist.name) + '</div></div>'
          + L('<button class="ar-pop-more" type="button" title="더 보기">') + window.Icons.svg('more') + '</button>';
        row.onclick = function () { window.Player.playQueue(artist.topTracks, i, artist.name); };
        row.querySelector('.ar-pop-more').onclick = function (ev) {
          ev.stopPropagation();
          if (window.Unified && window.Unified.openAddSheet) window.Unified.openAddSheet(t);
        };
        grid.appendChild(row);
      });
      wrap.appendChild(s);
    }
    // 2. 앨범 / 3. 싱글 및 EP
    var shelves = {};
    function addReleases(group, releases) {
      var shelf = shelves[group], cards = releases.map(function (album) { return makeReleaseCard(artist, album, group); });
      if (shelf.rail) {
        cards.forEach(function (card) { shelf.rail.appendChild(card); });
        if (shelf.rail.fitArrows) shelf.rail.fitArrows();
        return;
      }
      var section = makeRailSection(shelf.title, cards);
      shelf.rail = section.querySelector('.card-rail');
      wrap.insertBefore(section, shelf.end);
    }
    [['album', L('앨범')], ['single', L('싱글 및 EP')], ['compilation', L('컴필레이션')], ['appears_on', L('참여 앨범')]].forEach(function (s) {
      shelves[s[0]] = { title: s[1], end: wrap.appendChild(document.createComment(s[0])) };
    });
    if (artist.albums && artist.albums.length) addReleases('album', artist.albums);
    if (artist.singles && artist.singles.length) addReleases('single', artist.singles);
    if (artist.releases) loadOtherReleases(artist, wrap, addReleases, shelves.appears_on.end);
    // 4. 동영상 (16:9 wide cards — Photo 4)
    if (artist.videos && artist.videos.length) {
      var vs = document.createElement('section'); vs.className = 'sec-block';
      vs.innerHTML = L('<div class="sec-head"><h2 class="sec-title">동영상</h2></div><div class="ar-vid-row"></div>');
      var vrow = vs.querySelector('.ar-vid-row');
      artist.videos.forEach(function (v, i) {
        var card = document.createElement('div'); card.className = 'ar-vid-card';
        card.innerHTML = (v.art ? '<img src="' + esc(v.art) + '">' : '')
          + '<div class="ar-pop-title">' + esc(v.title || v.name || '') + '</div>'
          + '<div class="ar-pop-sub">' + esc(v.artist || v.sub || artist.name) + '</div>';
        card.onclick = function () { window.Player.playQueue(artist.videos, i, artist.name); };
        vrow.appendChild(card);
      });
      wrap.appendChild(vs);
    }
    // 5. 추천 콘텐츠 (Photo 4)
    if (artist.featuredPlaylists && artist.featuredPlaylists.length) {
      wrap.appendChild(makeRailSection(L('추천 콘텐츠'), artist.featuredPlaylists.map(function (pl) {
        return makeMediaCard(pl, { kind: 'playlist', sub: pl.sub || L('재생목록'), onOpen: function () { window.App.pushView('playlist', { source: artist.source, rawId: pl.rawId, item: pl }); } });
      })));
    }
    // 6. 아티스트의 재생목록 (Photo 5)
    if (artist.artistPlaylists && artist.artistPlaylists.length) {
      wrap.appendChild(makeRailSection(artist.name + L('의 재생목록'), artist.artistPlaylists.map(function (pl) {
        return makeMediaCard(pl, { kind: 'playlist', sub: pl.sub || L('재생목록'), onOpen: function () { window.App.pushView('playlist', { source: artist.source, rawId: pl.rawId, item: pl }); } });
      })));
    }
    // 7. 팬이 좋아할 만한 다른 아티스트 (rounded square cards — Photo 5)
    if (artist.relatedArtists && artist.relatedArtists.length) {
      wrap.appendChild(makeRailSection(L('팬이 좋아할 만한 다른 아티스트'), artist.relatedArtists.map(function (rel) {
        var card = makeMediaCard(rel, { kind: 'album', sub: rel.sub || L('아티스트'), onOpen: function () { window.App.pushView('artist', { source: artist.source, rawId: rel.rawId, name: rel.name || rel.title }); } });
        card.classList.add('ar-rel-card');
        return card;
      })));
    }
    // 8. 아티스트 정보 (chips + bio — Photo 5)
    var hasInfo = artist.subscriberText || artist.monthlyListeners || artist.followers || (artist.genres && artist.genres.length) || artist.desc;
    if (hasInfo) {
      var info = document.createElement('section'); info.className = 'sec-block';
      var chips = [];
      if (artist.subscriberText) chips.push(L('구독자 ') + artist.subscriberText);
      if (artist.monthlyListeners) chips.push(artist.monthlyListeners);
      if (artist.followers) chips.push(L('팔로워 ') + artist.followers.toLocaleString() + L('명'));
      (artist.genres || []).slice(0, 4).forEach(function (g) { chips.push(g); });
      info.innerHTML = L('<div class="sec-head"><h2 class="sec-title">아티스트 정보</h2></div>')
        + (chips.length ? '<div class="ar-info-chips">' + chips.map(function (c) { return '<span class="ar-info-chip">' + esc(c) + '</span>'; }).join('') + '</div>' : '')
        + (artist.desc ? '<div class="ar-info-bio">' + esc(artist.desc) + '</div>' : '');
      wrap.appendChild(info);
    }
  }

  function bindArtistButtons(artist, wrap, latest) {
    wrap.querySelector('#ar-play').onclick = function () { if (artist.topTracks && artist.topTracks.length) window.Player.playQueue(artist.topTracks, 0, artist.name); };
    wrap.querySelector('#ar-shuf').onclick = function () { if (artist.topTracks && artist.topTracks.length) { window.Bridge.prefs.shuffle = true; window.Player.playQueue(artist.topTracks, Math.floor(Math.random() * artist.topTracks.length), artist.name); } };
    var latCard = wrap.querySelector('#ar-latest-card');
    if (latCard && latest) {
      latCard.onclick = function () { window.App.pushView('album', { source: artist.source, rawId: latest.rawId, item: latest }); };
    }
    var latAdd = wrap.querySelector('#ar-latest-add');
    if (latAdd && latest) {
      latAdd.onclick = function (ev) {
        ev.stopPropagation();
        window.Bridge.toast(L('보관함에서 최신 발매를 열었어요'));
        window.App.pushView('album', { source: artist.source, rawId: latest.rawId, item: latest });
      };
    }
    // B1A2: YouTube Music subscribe
    var sBtn = wrap.querySelector('#ar-sub');
    if (sBtn) {
      sBtn.onclick = function () {
        if (!window.YouTubeMusic.isSignedIn()) { window.Bridge.toast(L('먼저 YouTube Music에 로그인해 주세요')); return; }
        var next = !artist.subscribed;
        sBtn.disabled = true;
        window.YouTubeMusic.subscribe(artist.channelId, next).then(function (ok) {
          sBtn.disabled = false;
          if (!ok) { window.Bridge.toast(L('구독 상태를 바꾸지 못했어요')); return; }
          artist.subscribed = next;
          sBtn.classList.toggle('is-on', next);
          sBtn.innerHTML = window.Icons.svg(next ? 'starFill' : 'star');
          window.Bridge.toast(next ? L('YouTube Music에서 구독했어요') : L('구독을 취소했어요'));
        });
      };
    }
    var fBtn = wrap.querySelector('#ar-follow');
    if (fBtn) {
      fBtn.onclick = function () {
        var nextState = !artist.following;
        window.Spotify.toggleFollowArtist(artist.rawId, nextState).then(function () {
          artist.following = nextState;
          fBtn.classList.toggle('is-on', nextState);
          fBtn.innerHTML = window.Icons.svg(nextState ? 'starFill' : 'star');
          window.Bridge.toast(nextState ? L('아티스트를 팔로우했어요') : L('팔로우를 해제했어요'));
        }).catch(function () { window.Bridge.toast(L('팔로우 상태를 변경하지 못했어요')); });
      };
    }
  }

  var recapPeriod = 'all', recapQuarter = '', recapYear = '', spRecapRange = 'long_term', spWrappedId = '', recapTab = '', recapReqSeq = 0;

  function formatQuarterLabel(quarterKey) {
    var match = String(quarterKey || '').match(/^(\d{4})-Q(\d)$/);
    return match ? (match[1] + L('년 ') + match[2] + L('분기')) : String(quarterKey || '');
  }

  function buildRecapHeroCard(config) {
    var hero = document.createElement('div');
    hero.className = 'recap-hero-card' + (config.cls ? ' ' + config.cls : '');
    var tracks = config.tracks || [];
    var artHtml = config.heroArt
      ? ('<div class="recap-hero-art' + (config.heroArtRound ? ' is-round' : '') + '"><img src="' + esc(config.heroArt) + '" alt=""></div>')
      : '';
    hero.innerHTML = '<div class="recap-hero-left">'
      + artHtml
      + '<div class="recap-hero-copy">'
      + '<div class="recap-hero-pill">' + window.Icons.svg(config.icon || 'recap') + '<span>' + esc(config.badge || L('리캡')) + '</span></div>'
      + '<div class="recap-hero-title">' + esc(config.title || '') + '</div>'
      + '<div class="recap-hero-sub">' + esc(config.sub || '') + '</div>'
      + '</div></div>'
      + (tracks.length ? '<div class="recap-hero-actions">'
        + '<button id="rcp-play" class="btn btn-primary">' + window.Icons.svg('play') + L('재생</button>')
        + '<button id="rcp-shuf" class="btn btn-soft">' + window.Icons.svg('shuffle') + L('셔플</button>')
        + '</div>' : '');
    if (tracks.length) {
      hero.querySelector('#rcp-play').onclick = function () { window.Player.playQueue(tracks, 0, config.ctxLabel || L('리캡')); };
      hero.querySelector('#rcp-shuf').onclick = function () { window.Bridge.prefs.shuffle = true; window.Player.playQueue(tracks, Math.floor(Math.random() * tracks.length), config.ctxLabel || L('리캡')); };
    }
    return hero;
  }

  function makeRankedArtistRow(artist, rank, subText, onOpen) {
    var row = document.createElement('div');
    row.className = 't-row recap-artist-row';
    var art = artist.art || '';
    row.innerHTML = '<div class="t-idx' + (rank <= 3 ? ' is-top3' : '') + '">' + rank + '</div>'
      + '<div class="t-art">' + (art ? '<img loading="lazy" decoding="async" src="' + esc(art) + '">' : '<div class="m-art-ph">' + window.Icons.svg('artist') + '</div>') + '</div>'
      + '<div class="t-meta"><div class="t-title">' + esc(artist.name || artist.title || '') + '</div>'
      + '<div class="t-sub">' + esc(subText || L('아티스트')) + '</div></div>'
      + '<div class="t-right"><span class="t-chev">' + window.Icons.svg('chevronRight') + '</span></div>';
    row.addEventListener('click', onOpen);
    return row;
  }

  function mountRecapDashboard(body, config) {
    body.appendChild(buildRecapHeroCard(config.hero));
    var hasLeft = config.tracks && config.tracks.length;
    var hasArtists = config.artists && config.artists.length;
    var hasSubs = (config.playlists && config.playlists.length) || (config.albums && config.albums.length);
    var grid = document.createElement('div');
    grid.className = 'recap-grid' + ((hasLeft && (hasArtists || hasSubs)) ? '' : ' is-single');

    if (hasLeft) {
      addRecapTracks(config, grid);
    }

    if (hasArtists || hasSubs) {
      addRecapSide(config, hasArtists, grid);
    }

    body.appendChild(grid);
  }

  function addRecapTracks(config, grid) {
    var leftCol = document.createElement('div');
    leftCol.className = 'recap-col-main';
    var secT = document.createElement('section'); secT.className = 'sec-block';
    secT.innerHTML = L('<div class="sec-head"><h2 class="sec-title">가장 많이 들은 곡</h2></div>');
    var card = document.createElement('div'); card.className = 'recap-list-card';
    config.tracks.slice(0, 20).forEach(function (t, i) {
      card.appendChild(makeTrackRow(t, i, config.tracks, config.ctxLabel || L('리캡'), { numbered: true, showSource: !!config.showSource }));
    });
    secT.appendChild(card);
    leftCol.appendChild(secT);
    grid.appendChild(leftCol);
  }

  function addRecapSide(config, hasArtists, grid) {
    var rightCol = document.createElement('div');
    rightCol.className = 'recap-col-side';
    if (hasArtists) {
      var secA = document.createElement('section'); secA.className = 'sec-block';
      secA.innerHTML = '<div class="sec-head"><h2 class="sec-title">' + esc(config.artistsTitle || L('가장 많이 들은 아티스트')) + '</h2></div>';
      var ag = document.createElement('div'); ag.className = 'recap-list-card recap-artist-list';
      config.artists.slice(0, 15).forEach(function (artist, index) {
        ag.appendChild(config.renderArtistRow ? config.renderArtistRow(artist, index + 1) : config.renderArtistCard(artist, index + 1));
      });
      secA.appendChild(ag);
      rightCol.appendChild(secA);
    }
    if (config.playlists && config.playlists.length) {
      var secP = document.createElement('section'); secP.className = 'sec-block';
      secP.innerHTML = L('<div class="sec-head"><h2 class="sec-title">공식 리캡 플레이리스트</h2></div>');
      var pg = document.createElement('div'); pg.className = 'recap-sub-grid';
      config.playlists.forEach(function (pl, i) {
        pg.appendChild(makeMediaCard(pl, { kind: 'playlist', onOpen: function () { openYtmOrSpItem(pl, config.playlists, i); } }));
      });
      secP.appendChild(pg);
      rightCol.appendChild(secP);
    }
    if (config.albums && config.albums.length) {
      var secAl = document.createElement('section'); secAl.className = 'sec-block';
      secAl.innerHTML = L('<div class="sec-head"><h2 class="sec-title">가장 많이 들은 앨범</h2></div>');
      var alg = document.createElement('div'); alg.className = 'recap-sub-grid';
      config.albums.slice(0, 8).forEach(function (album) { alg.appendChild(config.renderAlbumCard(album)); });
      secAl.appendChild(alg);
      rightCol.appendChild(secAl);
    }
    grid.appendChild(rightCol);
  }

  function renderLocalOrYtmHistoryRecap(body, sourceFilter, period) {
    var srcKey = sourceFilter || 'local';
    var isYtm = srcKey === 'ytm';
    var isSp = srcKey === 'spotify';
    var isTd = srcKey === 'tidal';
    var isAll = srcKey === 'all';
    var aggPeriod = period || 'all';
    var pLbl = L('전체 기간');
    if (aggPeriod === '7d') pLbl = L('최근 7일');
    else if (aggPeriod === '30d') pLbl = L('이번 달');
    else if (aggPeriod.indexOf('quarter') === 0) {
      var quarterKey = aggPeriod.length > 8 ? aggPeriod.slice(8) : (window.Recap.listQuarters(srcKey)[0] || '');
      aggPeriod = quarterKey ? ('quarter:' + quarterKey) : 'quarter';
      pLbl = formatQuarterLabel(quarterKey) + L(' 리캡');
    } else if (aggPeriod.indexOf('year') === 0) {
      var yearKey = aggPeriod.length > 5 ? aggPeriod.slice(5) : (window.Recap.listYears(srcKey)[0] || '');
      aggPeriod = yearKey ? ('year:' + yearKey) : 'year';
      pLbl = yearKey + L('년 연말 리캡');
    }

    var d = window.Recap.aggregate(aggPeriod, srcKey);
    if (!d.playCount) {
      showNoHistory(body, isYtm);
      return;
    }
    var hours = d.totalMs >= 3600000 ? ((d.totalMs / 3600000).toFixed(1) + L('시간')) : (Math.max(1, d.totalMinutes) + L('분'));
    var topAr = d.topArtists[0] || null;
    var trList = d.topTracks.map(function (x) { return x.track; });
    var srcTitle = isYtm ? 'YouTube Music' : (isSp ? 'Spotify' : (isTd ? 'TIDAL' : (isAll ? L('프리즘 통합') : L('내 기기 음악'))));
    var subTxt = L('총 ') + Ln(d.playCount, L('회 재생 · ')) + hours + L(' 청취 · ') + Ln((d.uniqueTracks || trList.length), L('곡 · 아티스트 ')) + (d.uniqueArtists || d.topArtists.length) + L('명');
    if (aggPeriod.indexOf('year') === 0 && d.peakMonth > 0) subTxt += L(' · 가장 많이 들은 달: ') + new Date(2000, d.peakMonth - 1).toLocaleDateString(window.I18n.locale, { month: 'long' });

    var storyBtn = document.createElement('button');
    storyBtn.className = 'btn btn-primary rcp-story-open';
    storyBtn.innerHTML = window.Icons.svg('play') + L('<span>스토리로 보기</span>');
    storyBtn.onclick = function () { window.Recap.openStory(aggPeriod, srcKey, srcTitle + ' · ' + pLbl); };
    mountHistoryDashboard(body, isYtm, isSp, isTd, isAll, pLbl, d, topAr, trList, srcTitle, subTxt);
    body.insertBefore(storyBtn, body.firstChild);
  }

  function showNoHistory(body, isYtm) {
    body.innerHTML = '<div class="empty-card"><div class="empty-ico">' + window.Icons.svg('recap') + '</div>'
      + '<div class="empty-title">' + (isYtm && !window.YouTubeMusic.isSignedIn() ? L('YouTube Music에 로그인하면 공식 리캡과 감상 기록을 볼 수 있어요.') : L('이 기간에 기록된 감상 이력이 아직 없어요.')) + '</div>'
      + (isYtm && !window.YouTubeMusic.isSignedIn() ? L('<button id="rcp-ytm-login" class="btn btn-primary" style="margin-top:8px">Google 계정으로 로그인</button>') : '')
      + '</div>';
    var lb = body.querySelector('#rcp-ytm-login');
    if (lb) lb.onclick = function () { window.YouTubeMusic.login().then(function () { window.App.renderCurrent(); }); };
  }

  function mountHistoryDashboard(body, isYtm, isSp, isTd, isAll, pLbl, d, topAr, trList, srcTitle, subTxt) {
    mountRecapDashboard(body, {
      hero: {
        cls: isYtm ? 'is-ytm' : (isSp ? 'is-spotify' : ''),
        icon: isYtm ? 'ytm' : (isSp ? 'spotify' : (isTd ? 'tidal' : 'recap')),
        badge: srcTitle + ' · ' + pLbl,
        title: L('가장 많이 들은 아티스트: ') + ((topAr && topAr.name) || '-'),
        sub: subTxt,
        heroArt: (topAr && topAr.art) || (trList[0] && trList[0].art) || '',
        heroArtRound: !!(topAr && topAr.art),
        tracks: trList,
        ctxLabel: srcTitle + L(' 리캡')
      },
      tracks: trList,
      artists: d.topArtists,
      albums: d.topAlbums,
      showSource: true,
      ctxLabel: srcTitle + L(' 리캡'),
      renderArtistRow: function (artist, rank) {
        return makeRankedArtistRow(artist, rank, Ln(artist.count, L('회 재생')), function () {
          if (!isYtm && !isSp && !isAll) window.App.pushView('artist', { source: 'local', name: artist.name });
          else window.App.runSearch(artist.name, false);
        });
      },
      renderAlbumCard: function (album) {
        return makeMediaCard(album, {
          kind: 'album', sub: (album.artist ? album.artist + ' · ' : '') + Ln(album.count, L('회 재생')),
          onOpen: function () {
            if (!isYtm && !isSp && !isAll) window.App.pushView('album', { source: 'local', item: window.LocalMusic.albums.find(function (x) { return x.title === album.name && x.artist === album.artist; }) || window.LocalMusic.albumOf({ album: album.name, artist: album.artist }) || album, name: album.name });
            else window.App.runSearch(album.name, false);
          }
        });
      }
    });
  }

  // B1C8: everything played in Prism, newest first and day by day
  var historySource = 'all';
  var HISTORY_SOURCES = [['all', L('전체')], ['local', L('내 기기')], ['spotify', 'Spotify'], ['ytm', 'YouTube Music'], ['tidal', 'TIDAL']];

  function dayName(start) {
    var today = new Date().setHours(0, 0, 0, 0), d = new Date(start);
    if (start >= today) return L('오늘');
    if (start >= new Date(today - 1).setHours(0, 0, 0, 0)) return L('어제');
    return d.toLocaleDateString(window.I18n.locale, { year: d.getFullYear() === new Date().getFullYear() ? undefined : 'numeric', month: 'long', day: 'numeric', weekday: 'long' });
  }

  function renderHistory(container, query) {
    container.innerHTML = '';
    var wrap = document.createElement('div'); wrap.className = 'page-enter history-page';
    container.appendChild(wrap);
    var heard = {};
    window.Recap.events.forEach(function (e) { if (e) heard[e.source || 'local'] = true; });
    if (historySource !== 'all' && !heard[historySource]) historySource = 'all';
    if (Object.keys(heard).length > 1) wrap.appendChild(historyChips(container, query, heard));
    var days = window.Recap.days(function (play) {
      return (historySource === 'all' || (play.source || 'local') === historySource) && matchQuery(query, [play.title, play.artist, play.album]);
    });
    updateLibHeader(L('재생 기록'), query, days.reduce(function (n, d) { return n + d.plays.length; }, 0));
    if (!days.length) {
      wrap.insertAdjacentHTML('beforeend', '<div class="empty-card"><div class="empty-ico">' + window.Icons.svg('clock') + '</div><div class="empty-title">'
        + (String(query || '').trim() ? L('검색 결과가 없어요') : L('프리즘에서 재생한 곡이 날짜별로 여기에 모여요')) + '</div></div>');
      return;
    }
    showDays(wrap, days);
  }

  function historyChips(container, query, heard) {
    var row = document.createElement('div'); row.className = 'chip-row';
    HISTORY_SOURCES.forEach(function (s) {
      if (s[0] !== 'all' && !heard[s[0]]) return;
      var chip = document.createElement('button');
      chip.className = 'chip' + (historySource === s[0] ? ' is-active' : '');
      chip.textContent = s[1];
      chip.onclick = function () { historySource = s[0]; renderHistory(container, query); };
      row.appendChild(chip);
    });
    return row;
  }

  /** Days come in as the page is scrolled towards them. */
  function showDays(wrap, days) {
    var next = 0, end = document.createElement('div');
    wrap.appendChild(end);
    function more() {
      for (var rows = 0; rows < 120 && next < days.length; next++) {
        wrap.insertBefore(daySection(days[next]), end);
        rows += days[next].plays.length;
      }
      if (next >= days.length) seen.disconnect();
    }
    var seen = new IntersectionObserver(function (hits) { if (hits[hits.length - 1].isIntersecting) { more(); seen.unobserve(end); if (next < days.length) seen.observe(end); } }, { rootMargin: '900px' });
    more();
    if (next < days.length) seen.observe(end);
  }

  function daySection(day) {
    var name = dayName(day.start), songs = [], placeOf = {};
    var section = document.createElement('section'); section.className = 'history-day';
    section.innerHTML = '<div class="history-head"><h2 class="sec-title">' + name + '</h2><span>' + Ln(day.plays.length, L('곡')) + '</span></div>';
    var list = document.createElement('div'); list.className = 'dt-list';
    day.plays.forEach(function (play) {   // a song played several times is once in the queue
      if (!(play.id in placeOf)) placeOf[play.id] = songs.push(window.Recap.songOf(play)) - 1;
    });
    day.plays.forEach(function (play) {
      var at = placeOf[play.id], t = new Date(play.ts);
      var row = makeTrackRow(songs[at], at, songs, name, {
        showSource: true, hideDur: true, time: t.toLocaleTimeString(window.I18n.locale, { hour: 'numeric', minute: '2-digit' }),
        onMore: function (anchor, track) { window.Player.openTrackMenu(anchor, track, forgetEntries(play)); }
      });
      row._play = play;
      list.appendChild(row);
    });
    section.appendChild(list);
    return section;
  }

  /** B1E7: forgetting this play, or all of the song's when there are more. */
  function forgetEntries(play) {
    var times = window.Recap.playsOfSong(play).length;
    return ['-', { icon: 'trash', label: L('재생 기록에서 지우기'), danger: true, onClick: function () { forgetPlay(play, false); } },
      times > 1 ? { icon: 'trash', label: L('이 곡의 기록 모두 지우기'), sub: Ln(times, L('번 재생')), danger: true, onClick: function () { forgetPlay(play, true); } } : null];
  }

  function forgetPlay(play, wholeSong) {
    var undo = window.Recap.forget(play, wholeSong), stage = document.getElementById('stage');
    var redraw = function () { var y = stage.scrollTop; window.App.renderAfterUndo(); stage.scrollTop = y; };
    redraw();
    window.Bridge.toast(L('재생 기록에서 지웠어요'), 0, { label: L('되돌리기'), onClick: function () { undo(); redraw(); } });
  }

  function renderRecap(container) {
    var reqId = ++recapReqSeq;
    if (!recapTab) {
      var s0 = (window.Bridge && window.Bridge.prefs && window.Bridge.prefs.source) || 'local';
      recapTab = s0 === 'spotify' ? 'spotify' : (s0 === 'ytm' ? 'ytm' : (s0 === 'tidal' ? 'tidal' : 'prism'));
    }
    if (window.App && window.App.setPageHeader) window.App.setPageHeader(L('리캡'), '');
    container.innerHTML = '';
    var wrap = document.createElement('div'); wrap.className = 'page-enter recap-page';
    var toolbar = document.createElement('div'); toolbar.className = 'recap-toolbar';

    var tr = document.createElement('div'); tr.className = 'chip-row'; tr.style.marginBottom = '0';
    [{ k: 'prism_all', l: L('프리즘 리캡') }, { k: 'prism', l: L('로컬 리캡') }, { k: 'spotify', l: L('Spotify 리캡') }, { k: 'ytm', l: L('YouTube Music 리캡') }, { k: 'tidal', l: L('TIDAL 리캡') }].forEach(function (x) {
      var b = document.createElement('button'); b.className = 'chip' + (recapTab === x.k ? ' is-active' : '');
      b.textContent = x.l; b.onclick = function () { recapTab = x.k; renderRecap(container); }; tr.appendChild(b);
    });
    var toHistory = document.createElement('button'); toHistory.className = 'chip'; toHistory.textContent = L('재생 기록');
    toHistory.onclick = function () { window.App.navigate('history'); };
    tr.appendChild(toHistory);
    toolbar.appendChild(tr);

    var pr = document.createElement('div'); pr.className = 'chip-row'; pr.style.marginBottom = '0';
    var subSelectorHost = document.createElement('div');
    addRecapPeriods(container, toolbar, pr, subSelectorHost);
    wrap.appendChild(toolbar);
    if (subSelectorHost.childNodes.length) wrap.appendChild(subSelectorHost);

    var body = document.createElement('div'); wrap.appendChild(body); container.appendChild(wrap);

    var activeHistPeriod = recapPeriod === 'quarter' && recapQuarter ? ('quarter:' + recapQuarter)
      : (recapPeriod === 'year' && recapYear ? ('year:' + recapYear) : recapPeriod);

    if (recapTab === 'prism_all' || recapTab === 'prism' || recapTab === 'tidal') {
      renderLocalOrYtmHistoryRecap(body, recapTab === 'prism_all' ? 'all' : (recapTab === 'tidal' ? 'tidal' : 'local'), activeHistPeriod);
    } else if (recapTab === 'spotify') {
      return recapSpotify(container, reqId, body);
    } else {
      return recapYtm(reqId, body, activeHistPeriod);
    }
  }

  function addRecapPeriods(container, toolbar, pr, subSelectorHost) {
    if (recapTab === 'spotify') {
      [{ k: 'short_term', l: L('최근 4주') }, { k: 'medium_term', l: L('최근 6개월') }, { k: 'long_term', l: L('전체 기간') }, { k: 'yearend', l: L('연말 리캡') }].forEach(function (p) {
        var b = document.createElement('button'); b.className = 'chip' + (spRecapRange === p.k ? ' is-active' : '');
        b.textContent = p.l; b.onclick = function () { spRecapRange = p.k; renderRecap(container); }; pr.appendChild(b);
      });
      toolbar.appendChild(pr);
    } else {
      [{ k: 'quarter', l: L('분기별') }, { k: 'year', l: L('연말 리캡') }, { k: '30d', l: L('이번 달') }, { k: '7d', l: L('최근 7일') }, { k: 'all', l: L('전체 기간') }].forEach(function (p) {
        var b = document.createElement('button'); b.className = 'chip' + (recapPeriod === p.k ? ' is-active' : '');
        b.textContent = p.l; b.onclick = function () { recapPeriod = p.k; renderRecap(container); }; pr.appendChild(b);
      });
      toolbar.appendChild(pr);

      addHistorySelector(container, subSelectorHost);
    }
  }

  function addHistorySelector(container, subSelectorHost) {
    var histSrc = recapTab === 'prism_all' ? 'all' : (recapTab === 'ytm' ? 'ytm' : (recapTab === 'tidal' ? 'tidal' : 'local'));
    if (recapPeriod === 'quarter') {
      var qs = window.Recap.listQuarters(histSrc);
      if (!recapQuarter || qs.indexOf(recapQuarter) < 0) recapQuarter = qs[0] || '';
      if (qs.length) {
        var qRow = document.createElement('div'); qRow.className = 'chip-row'; qRow.style.marginTop = '8px';
        qs.forEach(function (quarterKey) {
          var qb = document.createElement('button'); qb.className = 'chip' + (recapQuarter === quarterKey ? ' is-active' : '');
          qb.textContent = formatQuarterLabel(quarterKey);
          qb.onclick = function () { recapQuarter = quarterKey; renderRecap(container); };
          qRow.appendChild(qb);
        });
        subSelectorHost.appendChild(qRow);
      }
    } else if (recapPeriod === 'year') {
      var ys = window.Recap.listYears(histSrc);
      if (!recapYear || ys.indexOf(recapYear) < 0) recapYear = ys[0] || '';
      if (ys.length) {
        var yRow = document.createElement('div'); yRow.className = 'chip-row'; yRow.style.marginTop = '8px';
        ys.forEach(function (yearKey) {
          var yb = document.createElement('button'); yb.className = 'chip' + (recapYear === yearKey ? ' is-active' : '');
          yb.textContent = yearKey + L('년 연말');
          yb.onclick = function () { recapYear = yearKey; renderRecap(container); };
          yRow.appendChild(yb);
        });
        subSelectorHost.appendChild(yRow);
      }
    }
  }

  function recapSpotify(container, reqId, body) {
    if (!window.Spotify.isConnected()) { renderSpotifyHome(body); return; }
    body.innerHTML = L('<div style="padding:24px;color:var(--fg-2)">Spotify 리캡 불러오는 중…</div>');
    if (spRecapRange === 'yearend') {
      loadSpotifyYearEnd(container, reqId, body);
      return;
    }

    loadSpotifyTop(container, reqId, body);
  }

  function loadSpotifyYearEnd(container, reqId, body) {
    window.Spotify.getYearEndRecap(spWrappedId).then(function (d) {
      if (reqId !== recapReqSeq || !document.body.contains(body)) return;
      body.innerHTML = '';
      var playlists = (d && d.playlists) || [];
      var selected = (d && d.selectedPlaylist) || null;
      var tracks = (d && d.tracks) || [];
      var artists = (d && d.artists) || [];
      if (selected) spWrappedId = selected.rawId || selected.id;
      if (playlists.length > 1) {
        var wRow = document.createElement('div'); wRow.className = 'chip-row';
        playlists.forEach(function (playlist) {
          var playlistId = playlist.rawId || playlist.id;
          var wb = document.createElement('button'); wb.className = 'chip' + (spWrappedId === playlistId ? ' is-active' : '');
          wb.textContent = playlist.name || playlist.title;
          wb.onclick = function () { spWrappedId = playlistId; renderRecap(container); };
          wRow.appendChild(wb);
        });
        body.appendChild(wRow);
      }
      if (selected && tracks.length) {
        showWrappedYear(body, playlists, selected, tracks, artists);
        return;
      }
      renderLocalOrYtmHistoryRecap(body, 'spotify', 'year');
    }).catch(function () {
      if (reqId !== recapReqSeq || !document.body.contains(body)) return;
      renderLocalOrYtmHistoryRecap(body, 'spotify', 'year');
    });
  }

  function showWrappedYear(body, playlists, selected, tracks, artists) {
    var topAr = artists[0] || null;
    mountRecapDashboard(body, {
      hero: {
        cls: 'is-spotify',
        icon: 'spotify',
        badge: L('Spotify · 공식 연말 리캡'),
        title: selected.name || selected.title || 'Spotify Wrapped',
        sub: Ln(tracks.length, L('곡 · ')) + (topAr ? (L('최애 아티스트: ') + topAr.name) : L('Spotify 공식 결산')),
        heroArt: selected.art || (tracks[0] && tracks[0].art) || '',
        heroArtRound: false,
        tracks: tracks,
        ctxLabel: selected.name || selected.title || L('Spotify 연말 리캡')
      },
      tracks: tracks,
      artists: artists,
      playlists: playlists,
      ctxLabel: selected.name || selected.title || L('Spotify 연말 리캡'),
      renderArtistRow: function (artist, rank) {
        return makeRankedArtistRow(artist, rank, (artist.genres && artist.genres[0]) || L('아티스트'), function () {
          window.App.pushView('artist', { source: 'spotify', rawId: artist.rawId, name: artist.name });
        });
      }
    });
  }

  function loadSpotifyTop(container, reqId, body) {
    window.Spotify.getTopForRecap(spRecapRange).then(function (d) {
      if (reqId !== recapReqSeq || !document.body.contains(body)) return;
      body.innerHTML = '';
      var tracks = (d && d.tracks) || [];
      var artists = (d && d.artists) || [];
      var offPlaylists = (d && d.playlists) || [];
      if (!tracks.length && !artists.length && !offPlaylists.length) {
        body.innerHTML = '<div class="empty-card"><div class="empty-ico">' + window.Icons.svg('spotify') + '</div>'
          + L('<div class="empty-title">표시할 Spotify 청취 기록이 아직 없어요.</div>')
          + L('<div class="empty-sub">Spotify에서 음악을 더 재생하면 상위 아티스트와 곡 통계가 나타나요.</div></div>');
        return;
      }
      showSpotifyTop(body, tracks, artists, offPlaylists);
    }).catch(function (err) {
      if (reqId !== recapReqSeq || !document.body.contains(body)) return;
      paintLoadError(body, L('Spotify 리캡을 불러오지 못했어요'), (err && err.message) || '', function () { renderRecap(container); });
    });
  }

  function showSpotifyTop(body, tracks, artists, offPlaylists) {
    var periodLbl = spRecapRange === 'short_term' ? L('최근 4주') : (spRecapRange === 'medium_term' ? L('최근 6개월') : L('전체 기간'));
    var topAr = artists[0] || null;
    var topArName = (topAr && topAr.name) || (tracks[0] && tracks[0].artist) || L('내 상위 차트');
    mountRecapDashboard(body, {
      hero: {
        cls: 'is-spotify',
        icon: 'spotify',
        badge: L('Spotify · 공식 · ') + periodLbl,
        title: L('최애 아티스트: ') + topArName,
        sub: L('상위 ') + Ln(tracks.length, L('곡 · 상위 아티스트 ')) + artists.length + L('명'),
        heroArt: (topAr && topAr.art) || (tracks[0] && tracks[0].art) || '',
        heroArtRound: !!(topAr && topAr.art),
        tracks: tracks,
        ctxLabel: L('Spotify 리캡 (') + periodLbl + ')'
      },
      tracks: tracks,
      artists: artists,
      playlists: offPlaylists,
      ctxLabel: L('Spotify 리캡 (') + periodLbl + ')',
      renderArtistRow: function (artist, rank) {
        return makeRankedArtistRow(artist, rank, (artist.genres && artist.genres[0]) || L('아티스트'), function () {
          window.App.pushView('artist', { source: 'spotify', rawId: artist.rawId, name: artist.name });
        });
      }
    });
  }

  function recapYtm(reqId, body, activeHistPeriod) {
    if (recapPeriod === 'quarter' || recapPeriod === 'year') {
      renderLocalOrYtmHistoryRecap(body, 'ytm', activeHistPeriod);
      return;
    }
    body.innerHTML = L('<div style="padding:24px;color:var(--fg-2)">YouTube Music 리캡 불러오는 중…</div>');
    window.YouTubeMusic.getOfficialRecap().then(function (official) {
      if (reqId !== recapReqSeq || !document.body.contains(body)) return;
      body.innerHTML = '';
      if (official && official.fromOfficial && ((official.topTracks && official.topTracks.length) || (official.playlists && official.playlists.length))) {
        showOfficialYtmRecap(body, official);
        return;
      }
      renderLocalOrYtmHistoryRecap(body, 'ytm', activeHistPeriod);
    }).catch(function () {
      if (reqId !== recapReqSeq || !document.body.contains(body)) return;
      body.innerHTML = '';
      renderLocalOrYtmHistoryRecap(body, 'ytm', activeHistPeriod);
    });
  }

  function showOfficialYtmRecap(body, official) {
    var tracks = official.topTracks || [];
    var topAr = (official.topArtists && official.topArtists[0]) || null;
    mountRecapDashboard(body, {
      hero: {
        cls: 'is-ytm',
        icon: 'ytm',
        badge: L('YouTube Music · 공식'),
        title: official.headline || L('YouTube Music 공식 리캡'),
        sub: official.statSummary || (Ln(tracks.length, L('곡 · 공식 기록'))),
        heroArt: (topAr && topAr.art) || (tracks[0] && tracks[0].art) || '',
        heroArtRound: !!(topAr && topAr.art),
        tracks: tracks,
        ctxLabel: official.headline || L('YouTube Music 리캡')
      },
      tracks: tracks,
      artists: official.topArtists || [],
      artistsTitle: L('가장 많이 들은 아티스트'),
      playlists: official.playlists || [],
      ctxLabel: official.headline || L('YouTube Music 리캡'),
      renderArtistRow: function (artist, rank) {
        return makeRankedArtistRow(artist, rank, L('아티스트'), function () {
          if (artist.rawId && artist.rawId.indexOf('UC') === 0) window.App.pushView('artist', { source: 'ytm', rawId: artist.rawId, name: artist.name });
          else window.App.runSearch(artist.name, false);
        });
      }
    });
  }
  // =========================================================================
  // 3. EXACT 1:1 ANDROID SETTINGS ROOT & ALL 12 SUB-PAGES (Settings.java!)
  // =========================================================================
  function bpaSummary() {
    var dsp = window.Bridge.prefs.dsp;
    if (!dsp.enabled) return L('꺼짐');
    var prof = window.DSP.PROFILES[dsp.profile] || window.DSP.PROFILES.natural;
    return L('켜짐 · ') + prof.name;
  }

  function dspActiveCount() {
    var dsp = window.Bridge.prefs.dsp;
    var n = 0;
    if (dsp.replayGain) n++;
    if (dsp.crossfeed) n++;
    if (dsp.mono) n++;
    if (Number(dsp.balance || 0) !== 0) n++;
    if ((dsp.dither || 'tpdf') !== 'off') n++;
    return n === 0 ? L('기본') : (n + L('개 활성'));
  }

  function renderSettings(container) {
    if (window.App && window.App.setPageHeader) window.App.setPageHeader(L('설정'), '');
    container.innerHTML = '';
    var wrap = document.createElement('div'); wrap.className = 'page-enter settings-wrap';

    var gAcc = makeGroup(L('계정'));
    var spWho = window.Spotify.isConnected() ? ((window.Spotify.profile && window.Spotify.profile.display_name) || L('연결됨')) : L('연결 안 됨');
    var tdWho = (window.Tidal && window.Tidal.isConnected()) ? ((window.Tidal.profile && window.Tidal.profile.name) || L('연결됨')) : L('연결 안 됨');
    gAcc.appendChild(makeNavRow('spotify', 'Spotify', spWho, function () { window.App.pushView('settings_sub', { key: 'spotify' }); }));
    gAcc.appendChild(makeNavRow('ytm', 'YouTube Music', window.YouTubeMusic.isSignedIn() ? L('Google 계정 연결됨') : L('연결 안 됨'), function () { window.App.pushView('settings_sub', { key: 'ytm' }); }, '#ff2d55'));
    gAcc.appendChild(makeNavRow('tidal', 'TIDAL', tdWho, function () { window.App.pushView('settings_sub', { key: 'tidal' }); }, (window.Tidal && window.Tidal.brandColor) ? window.Tidal.brandColor() : '#00c4cc'));
    wrap.appendChild(gAcc);

    var gApp = makeGroup(L('애플리케이션'));
    gApp.appendChild(makeNavRow('globe', L('일반'), '', function () { window.App.pushView('settings_sub', { key: 'general' }); }));
    gApp.appendChild(makeNavRow('appearance', L('화면'), '', function () { window.App.pushView('settings_sub', { key: 'appearance' }); }));
    gApp.appendChild(makeNavRow('content', L('콘텐츠'), '', function () { window.App.pushView('settings_sub', { key: 'content' }); }));
    gApp.appendChild(makeNavRow('wave', window.I18n.t('set.playback'), '', function () { window.App.pushView('settings_sub', { key: 'playback' }); }));
    gApp.appendChild(makeNavRow('sliders', L('비트퍼펙트 어시스트'), bpaSummary(), function () { window.App.pushView('settings_sub', { key: 'bitperfect' }); }));
    gApp.appendChild(makeNavRow('lyrics', L('가사'), '', function () { window.App.pushView('settings_sub', { key: 'lyrics' }); }));
    gApp.appendChild(makeNavRow('storage', L('저장 공간 관리'), '', function () { window.App.pushView('settings_sub', { key: 'storage' }); }));
    wrap.appendChild(gApp);

    var gInfo = makeGroup('');
    gInfo.appendChild(makeNavRow('info', L('정보'), (window.Bridge.info && window.Bridge.info.version) || '', function () { window.App.pushView('settings_sub', { key: 'about' }); }));
    wrap.appendChild(gInfo);

    container.appendChild(wrap);
  }

  var SUB_TITLES = {
    accounts: L('계정 및 연결'), spotify: L('Spotify 계정'), ytm: L('YouTube Music 계정'), tidal: L('TIDAL 계정'),
    general: L('일반'), appearance: L('화면'), content: L('콘텐츠'), playback: window.I18n.t('set.playback'),
    bitperfect: L('비트퍼펙트 어시스트'), dsp_dac: L('DAC / 비트퍼펙트 출력'),
    dsp_sound: L('사운드 세부 조정'), dsp_tuning: L('보정 프로파일 및 상세 튜닝'),
    eq: L('이퀄라이저'), lyrics: L('가사'), storage: L('저장 공간 관리'), about: L('정보')
  };

  var editingAccentSrc = '';
  var SUB_PAGES = {
    accounts: fillAccounts,
    spotify: fillSpotify,
    ytm: fillYtm,
    tidal: fillTidal,
    general: fillGeneral,
    appearance: fillAppearance,
    content: fillContent,
    playback: fillPlayback,
    bitperfect: fillBitPerfect,
    dsp_dac: fillOutput,
    dsp_sound: fillSound,
    dsp_tuning: fillTuning,
    eq: fillEq,
    lyrics: fillLyrics,
    storage: fillStorage
  };

  function renderSettingsSub(container, params) {
    var key = typeof params === 'string' ? params : ((params && params.key) || 'general');
    if (window.App && window.App.setPageHeader) window.App.setPageHeader(SUB_TITLES[key] || L('설정'), '');
    var prefs = window.Bridge.prefs;
    container.innerHTML = '';
    var wrap = document.createElement('div'); wrap.className = 'page-enter settings-wrap';
    var rebuild = function () { renderSettingsSub(container, params); };

    (SUB_PAGES[key] || fillAbout)(wrap, prefs, rebuild);

    container.appendChild(wrap);
  }

  function fillAccounts(wrap, prefs) {
    var gAll = makeGroup(L('연결된 음악 서비스'));
    var spWho = window.Spotify.isConnected() ? ((window.Spotify.profile && window.Spotify.profile.display_name) || L('연결됨')) : L('연결 안 됨');
    var tdWho2 = (window.Tidal && window.Tidal.isConnected()) ? ((window.Tidal.profile && window.Tidal.profile.name) || L('연결됨')) : L('연결 안 됨');
    gAll.appendChild(makeNavRow('spotify', 'Spotify', spWho, function () { window.App.pushView('settings_sub', { key: 'spotify' }); }));
    gAll.appendChild(makeNavRow('ytm', 'YouTube Music', window.YouTubeMusic.isSignedIn() ? L('Google 계정 연결됨') : L('연결 안 됨'), function () { window.App.pushView('settings_sub', { key: 'ytm' }); }, '#ff2d55'));
    gAll.appendChild(makeNavRow('tidal', 'TIDAL', tdWho2, function () { window.App.pushView('settings_sub', { key: 'tidal' }); }, (window.Tidal && window.Tidal.brandColor) ? window.Tidal.brandColor() : '#00c4cc'));
    gAll.appendChild(makeNavRow('folder', L('내 기기 음악 폴더'), (prefs.localFolders && prefs.localFolders.length ? Ln(prefs.localFolders.length, L('개 폴더')) : L('기본 음악 폴더')), function () { window.App.pushView('settings_sub', { key: 'content' }); }));
    wrap.appendChild(gAll);
  }

  function fillSpotify(wrap, prefs, rebuild) {
    var st = makeGroup(L('상태'));
    if (window.Spotify.isConnected()) {
      var prof = window.Spotify.profile || {};
      var plan = prof.product === 'premium' ? 'Premium' : (prof.product ? 'Free' : '');
      st.appendChild(makeSimpleRow('artist', prof.display_name || L('연결됨'), '', plan));
      st.appendChild(makeNavRow('refresh', L('다시 연결'), window.Spotify.sdkReady ? L('앱 안 재생 준비됨') : L('앱 안 재생에 필요'), function () { window.Spotify.startLogin(prefs.spotifyClientId); }));
      st.appendChild(makeClickRow('winClose', L('로그아웃'), '', function () { window.Spotify.logout().then(rebuild); }));
    } else {
      st.appendChild(makeSimpleRow('artist', L('연결 안 됨'), '', ''));
      st.appendChild(makeNavRow('spotify', L('Spotify 연결'), '', function () {
        if (!prefs.spotifyClientId) openClientIdSheet(rebuild);
        else window.Spotify.startLogin(prefs.spotifyClientId);
      }));
    }
    wrap.appendChild(st);

    var device = makeGroup(L('개발자 앱'));
    var clientIdText = prefs.spotifyClientId || '';
    var mask = !clientIdText ? L('설정 안 됨') : (clientIdText.length <= 8 ? clientIdText : clientIdText.slice(0, 4) + '…' + clientIdText.slice(-4));
    var redir = 'http://127.0.0.1:' + (window.Bridge.info.port || 43821) + '/callback';
    device.appendChild(makeNavRow('edit', 'Client ID', mask, function () { openClientIdSheet(rebuild); }));
    device.appendChild(makeClickRow('info', 'Redirect URI', redir, function () {
      if (navigator.clipboard) navigator.clipboard.writeText(redir).catch(function () {});
      window.Bridge.toast(L('복사했어요'));
    }));
    device.appendChild(makeNavRow('explore', L('Spotify 개발자 대시보드 열기'), '', function () {
      window.Bridge.invoke('sys.openExternal', { url: 'https://developer.spotify.com/dashboard' }).catch(function () {});
    }));
    wrap.appendChild(device);
    wrap.appendChild(makeCaption(L('1. Spotify 개발자 대시보드에서 앱을 만들고 Web API를 선택하세요.\n2. Redirect URIs에 ') + redir + L(' 를 추가하세요.\n3. (개발 모드) User Management에 내 Spotify 계정을 추가하세요.\n4. 위에 앱의 Client ID를 붙여 넣고 \'Spotify 연결\'을 누르세요.')));
  }

  function fillYtm(wrap, prefs, rebuild) {
    var st2 = makeGroup(L('상태'));
    if (window.YouTubeMusic.isSignedIn()) {
      st2.appendChild(makeSimpleRow('ytm', L('Google 계정 연결됨'), '', L('연결됨'), '#ff2d55'));
      st2.appendChild(makeClickRow('winClose', L('로그아웃'), '', function () { window.YouTubeMusic.logout().then(rebuild); }));
    } else {
      st2.appendChild(makeSimpleRow('ytm', L('연결 안 됨'), '', '', '#ff2d55'));
      st2.appendChild(makeNavRow('ytm', L('Google 계정으로 로그인'), '', function () { window.YouTubeMusic.login().then(rebuild); }, '#ff2d55'));
    }
    wrap.appendChild(st2);

    var pb = makeGroup(window.I18n.t('set.playback'));
    pb.appendChild(makeToggleRow('ytm', L('YouTube Music 광고 차단 · 자동 건너뛰기'), '', prefs.ytmAdBlock !== false, function (v) {
      prefs.ytmAdBlock = v; window.Bridge.savePrefs(); window.YouTubeMusic.setAdBlock(v);
    }, '#ff2d55'));
    wrap.appendChild(pb);
    wrap.appendChild(makeCaption(L('YouTube Music 재생 중 광고 요청을 차단하고, 광고가 나오면 음소거 후 자동으로 건너뜁니다.')));
    wrap.appendChild(makeCaption(L('로그인 없이도 YouTube Music 탐색·검색·재생이 가능해요. Google 로그인 시 내 보관함, 좋아요 목록, 공식 리캡이 동기화돼요.')));
  }

  function fillTidal(wrap, prefs, rebuild) {
    var apiOn = !!(window.Tidal && window.Tidal.isConnected());
    var webOn = !!(window.Tidal && window.Tidal.isWebSignedIn());
    var tdColor = (window.Tidal && window.Tidal.brandColor) ? window.Tidal.brandColor() : '#00c4cc';

    // 1) 상태
    var stT = makeGroup(L('상태'));
    var tProf = (window.Tidal && window.Tidal.profile) || {};
    var statusSub = apiOn
      ? ((tProf.country || 'TIDAL') + ' · ' + (webOn ? L('웹 플레이어 연결됨') : L('미리듣기 모드')))
      : (webOn ? L('웹 플레이어 연결됨') : '');
    stT.appendChild(makeSimpleRow('tidal', apiOn ? (tProf.name || L('연결됨')) : L('연결 안 됨'), statusSub, '', tdColor));
    var webQuality = window.Tidal ? window.Tidal.detectedWebQuality() : '';
    var qualSub = webOn
      ? (webQuality ? (window.Tidal.audioQualityShortLabel(webQuality) + L(' · tidal.com 설정에서 변경')) : L('tidal.com 설정에서 변경'))
      : (window.Tidal ? window.Tidal.audioQualityLabel(window.Tidal.audioQuality()) : 'High (FLAC)');
    stT.appendChild(makeNavRow('wave', L('스트리밍 음질'), qualSub, function () {
      if (window.Tidal && window.Tidal.isWebSignedIn()) {
        window.Tidal.openWebSettings();
      } else {
        openTidalQualitySheet(rebuild);
      }
    }));
    if (apiOn || webOn) {
      stT.appendChild(makeClickRow('winClose', L('로그아웃'), '', function () { window.Tidal.logout().then(rebuild); }));
    }
    wrap.appendChild(stT);
    wrap.appendChild(makeCaption(webOn
      ? L('TIDAL 웹 플레이어 모드에서는 tidal.com 설정 페이지의 스트리밍 음질이 그대로 적용됩니다.')
      : L('다음 트랙부터 적용됩니다. 실제 재생 음질은 TIDAL 구독 및 음원 지원 여부에 따라 달라질 수 있어요.')));

    // 2) 계정 연결 · 개발자 설정 (순서대로)
    addTidalSetup(prefs, wrap, rebuild, apiOn, webOn, tProf);
  }

  function addTidalSetup(p, wrap, rebuild, apiOn, webOn, tProf) {
    var devT = makeGroup(L('계정 연결 · 개발자 설정'));
    var tcid = p.tidalClientId || '';
    var tmask = !tcid ? L('설정 안 됨') : (tcid.length <= 8 ? tcid : tcid.slice(0, 4) + '…' + tcid.slice(-4));
    var tRedir = window.Tidal ? window.Tidal.redirectUri() : ('http://127.0.0.1:' + (window.Bridge.info.port || 43821) + '/tidal-callback');
    devT.appendChild(makeNavRow('globe', L('1. TIDAL 일반 로그인 (웹 플레이어)'),
      webOn ? L('연결됨 · 풀트랙 재생 활성') : L('풀트랙 재생을 위해 tidal.com 로그인'),
      function () {
        if (!webOn) {
          window.Tidal.openWebSignIn();
        } else {
          window.Glass.sheet(L('TIDAL 웹 플레이어'), function (body, close) {
            var b1 = document.createElement('button'); b1.className = 'btn btn-soft'; b1.style.width = '100%'; b1.style.marginBottom = '8px';
            b1.textContent = L('웹 플레이어 설정 열기'); b1.onclick = function () { close(); window.Tidal.openWebSettings(); };
            var b2 = document.createElement('button'); b2.className = 'btn btn-soft'; b2.style.width = '100%';
            b2.textContent = L('웹 플레이어 연결 해제'); b2.onclick = function () { close(); window.Tidal.signOutWeb().then(rebuild); };
            body.appendChild(b1); body.appendChild(b2);
          });
        }
      }));
    devT.appendChild(makeClickRow('info', L('2. Redirect URI 복사'), tRedir, function () {
      if (navigator.clipboard) navigator.clipboard.writeText(tRedir).catch(function () {});
      window.Bridge.toast(L('복사했어요'));
    }));
    devT.appendChild(makeNavRow('explore', L('3. TIDAL 개발자 대시보드'), 'developer.tidal.com', function () {
      window.Tidal.openDeveloperDashboard();
    }));
    devT.appendChild(makeNavRow('edit', L('4. Client ID 입력'), tmask, function () { openTidalClientIdSheet(rebuild); }));
    devT.appendChild(makeNavRow('refresh', apiOn ? L('다시 연결') : L('5. TIDAL API 연결 (개발자 로그인)'),
      apiOn ? (tProf.name || '') : '',
      function () {
        if (!p.tidalClientId) openTidalClientIdSheet(rebuild);
        else window.Tidal.login().then(rebuild).catch(function (e) { if (e && e.message) window.Bridge.toast(L('TIDAL 연결 실패: ') + e.message); });
      }));
    wrap.appendChild(devT);
    wrap.appendChild(makeCaption(L('1. 먼저 TIDAL 일반 로그인(웹 플레이어)을 하면 풀트랙 재생이 활성화되고 개발자 로그인 시 재입력이 생략됩니다.\n2. Redirect URI(') + tRedir + L(')를 복사한 뒤 개발자 대시보드에서 앱을 생성하고 등록하세요.\n3. 대시보드 Scopes에서 다음 권한을 모두 허용하세요: collection.read, collection.write, entitlements.read, playback, playlists.read, playlists.write, recommendations.read, search.read, user.read\n4. Client ID를 입력한 뒤 TIDAL API 연결을 누르면 앱 내에서 바로 연동됩니다.')));
  }

  function fillGeneral(wrap, prefs, rebuild) {
    var gLang = makeGroup(L('언어'));
    [['system', L('시스템 기본값')], ['ko', '한국어'], ['en', 'English'], ['ja', '日本語']].forEach(function (o) {
      gLang.appendChild(makeOptionRow(o[1], (prefs.lang || 'system') === o[0], function () {
        prefs.lang = o[0];
        var reload = window.I18n.choose(o[0]);
        window.Bridge.savePrefs();
        if (reload) setTimeout(function () { location.reload(); }, 500);   // after the settings are written
        else rebuild();
      }));
    });
    wrap.appendChild(gLang);
    wrap.appendChild(makeCaption(L('언어를 바꾸면 화면을 새로 불러오고 재생이 멈춰요.')));
    var gKeys = makeGroup('');
    gKeys.appendChild(makeNavRow('info', L('키보드 단축키'), 'F1', function () { window.App.openShortcutSheet(); }));
    gKeys.appendChild(makeToggleRow('expand', L('다른 앱을 쓰는 중에도 단축키 사용'), L('Ctrl + Alt + P(재생) · ← →(이전·다음) · ↑ ↓(음량) · W(미니 창)'), !!prefs.globalHotkeys, function (v) {
      prefs.globalHotkeys = v; window.Bridge.savePrefs(); window.App.applyHotkeys(true);
    }));
    if (window.Bridge.info && window.Bridge.info.platform !== 'linux') {
      gKeys.appendChild(makeNavRow('music', L('음악 파일을 프리즘으로 열기'), L('Windows 설정에서 기본 앱으로 고를 수 있어요'), function () { window.Bridge.invoke('win.defaultApps'); }));
    }
    wrap.appendChild(gKeys);
  }

  function fillAppearance(wrap, prefs, rebuild) {
    addThemeAndStyle(prefs, wrap, rebuild);

    // 4x2 Exact Accent Color Grid (per-source customization: local / spotify / ytm / tidal)
    if (!prefs.accentBySource || typeof prefs.accentBySource !== 'object') {
      prefs.accentBySource = { local: prefs.accent || 'red', spotify: 'green', ytm: 'red', tidal: 'teal' };
    }
    if (!prefs.accentBySource.tidal) prefs.accentBySource.tidal = 'teal';
    if (!editingAccentSrc) editingAccentSrc = prefs.source || 'local';
    var gAc = makeGroup(L('소스별 강조 색상'));
    gAc.appendChild(makePillLabel(L('대상 소스')));
    gAc.appendChild(makePillSelector([['local', L('내 기기 음악')], ['spotify', 'Spotify'], ['ytm', 'YouTube Music'], ['tidal', 'TIDAL']], editingAccentSrc, function (saved) {
      editingAccentSrc = saved;
      rebuild();
    }));
    // the Android style has its own colour system and solid surfaces: accent and glass options do not apply to it
    var isAndroidStyle = prefs.style === 'e';
    fillAccentGrid(prefs, rebuild, gAc);
    if (isAndroidStyle) {
      addMainColours(prefs, wrap, rebuild);
    }
    if (!isAndroidStyle) {
      wrap.appendChild(gAc);
      wrap.appendChild(makeCaption(L('내 기기 음악, Spotify, YouTube Music, TIDAL 각각 다른 강조 색상을 고를 수 있어요.')));
    }

    addInterfaceGroups(prefs, wrap, isAndroidStyle);
  }

  function addThemeAndStyle(p, wrap, rebuild) {
    var gTh = makeGroup(L('테마'));
    [['system', L('시스템 기본값')], ['light', L('라이트')], ['dark', L('다크')]].forEach(function (o) {
      gTh.appendChild(makeOptionRow(o[1], (p.theme || 'system') === o[0], function () {
        p.theme = o[0]; window.Bridge.savePrefs(); window.Bridge.applyThemeAndAppearance(); rebuild();
      }));
    });
    wrap.appendChild(gTh);

    var gSt = makeGroup(L('스타일'));
    [['a', L('A 스타일 (글래스)')], ['g', L('G 스타일')], ['e', L('안드로이드 스타일')]].forEach(function (o) {
      gSt.appendChild(makeOptionRow(o[1], (p.style || 'a') === o[0], function () {
        p.style = o[0]; window.Bridge.savePrefs(); window.Bridge.applyThemeAndAppearance(); rebuild();
      }));
    });
    wrap.appendChild(gSt);
    wrap.appendChild(makeCaption(L('A: 뒤 화면을 굴절하는 글래스. G: 블러가 있는 반투명 알약, 미디어 플레이어형 재생 화면과 웨이브 재생 바. 안드로이드: Material 3 Expressive 도형·움직임에 AI 그라데이션을 더한 톤 표면.')));
  }

  function fillAccentGrid(prefs, rebuild, gAc) {
    var curSrcAccent = prefs.accentBySource[editingAccentSrc] || prefs.accent || 'red';
    var grid = document.createElement('div'); grid.className = 'accent-grid-4';
    [
      ['red', L('프리즘 레드'), '#e92d44'], ['blue', L('블루'), '#387aff'], ['violet', L('바이올렛'), '#7b61ff'], ['teal', L('민트'), '#0fb59d'],
      ['green', L('그린'), '#28b457'], ['orange', L('오렌지'), '#f26d21'], ['pink', L('핑크'), '#e84593'], ['dynamic', L('시스템'), window.Bridge.info.accent || '#e92d44']
    ].forEach(function (swatch) {
      var selected = curSrcAccent === swatch[0];
      var cell = document.createElement('button');
      cell.className = 'accent-cell' + (selected ? ' is-active' : '');
      cell.innerHTML = '<div class="accent-ring" style="border-color:' + (selected ? swatch[2] : 'transparent') + '">'
        + '<div class="accent-dot" style="background:' + swatch[2] + '">' + (selected ? window.Icons.svg('check') : '') + '</div></div>'
        + '<div class="accent-lbl">' + swatch[1] + '</div>';
      cell.onclick = function () {
        prefs.accentBySource[editingAccentSrc] = swatch[0];
        if (editingAccentSrc === 'tidal') { prefs.tidalAccentCustom = true; prefs.tidalMaxGold = false; }
        if (editingAccentSrc === (prefs.source || 'local')) prefs.accent = swatch[0];
        window.Bridge.savePrefs(); window.Bridge.applyThemeAndAppearance(); rebuild();
      };
      grid.appendChild(cell);
    });
    gAc.appendChild(grid);
  }

  function addMainColours(p, wrap, rebuild) {
    if (!p.eColorBySource || typeof p.eColorBySource !== 'object') {
      var defEc = p.eColor || 'google';
      p.eColorBySource = { local: defEc, spotify: defEc, ytm: defEc, tidal: defEc };
    }
    if (!p.eColorBySource.tidal) p.eColorBySource.tidal = p.eColor || 'google';
    var curSrcEColor = window.Bridge.activeEColorKey ? window.Bridge.activeEColorKey(editingAccentSrc) : (p.eColorBySource[editingAccentSrc] || p.eColor || 'google');
    var gMain = makeGroup(L('소스별 메인 색상'));
    gMain.appendChild(makePillLabel(L('대상 소스')));
    gMain.appendChild(makePillSelector([['local', L('내 기기 음악')], ['spotify', 'Spotify'], ['ytm', 'YouTube Music'], ['tidal', 'TIDAL']], editingAccentSrc, function (saved) {
      editingAccentSrc = saved;
      rebuild();
    }));
    var mGrid = document.createElement('div'); mGrid.className = 'accent-grid-4 accent-grid-main';
    [['google', 'Google'], ['blue', L('블루')], ['indigo', L('인디고')], ['pink', L('핑크')], ['red', L('레드')],
     ['orange', L('오렌지')], ['yellow', L('옐로')], ['green', L('그린')], ['teal', L('민트')], ['dynamic', L('시스템')]].forEach(function (swatch) {
      var selected = curSrcEColor === swatch[0];
      var pair = window.Bridge.eColorPair(swatch[0]);
      var ring = pair ? pair[0] : '#3186ff';
      var paint = pair ? 'linear-gradient(135deg,' + pair[0] + ' 0 52%,' + pair[1] + ')'
        : (swatch[0] === 'google' ? 'linear-gradient(135deg,#3186ff,#fc413d 38%,#ffc700 68%,#00af57)' : '#8a8a8e');
      var cell = document.createElement('button');
      cell.className = 'accent-cell' + (selected ? ' is-active' : '');
      cell.setAttribute('data-ecolor', swatch[0]);
      cell.innerHTML = '<div class="accent-ring" style="border-color:' + (selected ? ring : 'transparent') + '">'
        + '<div class="accent-dot" style="background:' + paint + '">' + (selected ? window.Icons.svg('check') : '') + '</div></div>'
        + '<div class="accent-lbl">' + swatch[1] + '</div>';
      cell.onclick = function () {
        p.eColorBySource[editingAccentSrc] = swatch[0];
        if (editingAccentSrc === 'tidal') { p.tidalEColorCustom = true; p.tidalMaxGold = false; }
        if (editingAccentSrc === (p.source || 'local')) p.eColor = swatch[0];
        window.Bridge.savePrefs(); window.Bridge.applyThemeAndAppearance(); rebuild();
      };
      mGrid.appendChild(cell);
    });
    gMain.appendChild(mGrid);
    wrap.appendChild(gMain);
    wrap.appendChild(makeCaption(L('내 기기 음악 · Spotify · YouTube Music · TIDAL별로 안드로이드 스타일 메인 색상을 다르게 고를 수 있어요. Google을 고르면 여러 제품 색을 함께 써요.')));
  }

  function addInterfaceGroups(p, wrap, isAndroidStyle) {
    // Interface Group (하단 컨트롤 높이 0~24dp)
    var gUi = makeGroup(L('인터페이스'));
    gUi.appendChild(makeFullSlider('chevronDown', L('하단 컨트롤 높이'), 0, 24, Number(p.raiseDp || 0), function (v) { return v + ' dp'; }, function (v) {
      p.raiseDp = v; window.Bridge.savePrefs(); window.Bridge.applyThemeAndAppearance();
    }));
    wrap.appendChild(gUi);
    wrap.appendChild(makeCaption(L('하단 음악 바를 화면 아래 가장자리에서 얼마나 띄울지 정해요.')));

    // Glass Transparency continuous slider (snaps near 0.5)
    var gLv = makeGroup('');
    gLv.appendChild(makeFullSlider('edit', L('글래스 투명도'), 0, 100, Math.round((p.glassT || 0.5) * 100), function (v) { return glassLabel(v / 100); }, function (v) {
      var t = v / 100;
      if (Math.abs(t - 0.5) < 0.03) t = 0.5;
      p.glassT = t; window.Bridge.savePrefs(); window.Bridge.applyThemeAndAppearance();
    }));
    if (!isAndroidStyle) wrap.appendChild(gLv);

    // Glass Master Effect Toggle
    var gFx = makeGroup(L('효과'));
    gFx.appendChild(makeToggleRow('sparkle', L('글래스 효과'), '', p.glassEnabled !== false, function (v) {
      p.glassEnabled = v; window.Bridge.savePrefs(); window.Bridge.applyThemeAndAppearance();
    }));
    if (!isAndroidStyle) wrap.appendChild(gFx);
    if (!isAndroidStyle) wrap.appendChild(makeCaption(L('끄면 굴절·렌즈 효과 대신 단순한 반투명 효과를 사용해요.')));
  }

  function renderFoldersView(container, query) {
    container.innerHTML = '';
    var wrap = document.createElement('div'); wrap.className = 'page-enter';
    var q = String(query || '').trim();
    var list = (window.LocalMusic.folders || []).filter(function (f) { return matchQuery(q, [f.name, f.path]); });
    if (window.App && window.App.setPageHeader) window.App.setPageHeader(L('폴더'), q ? (L('필터: ') + q + ' · ' + list.length + L('개')) : (list.length + L('개')));
    if (!list.length) {
      wrap.innerHTML = L('<div class="empty-msg">표시할 음악 폴더가 없어요.</div>');
      container.appendChild(wrap);
      return;
    }
    var g = makeGroup('');
    list.forEach(function (fo) {
      g.appendChild(makeNavRow('folder', fo.name, Ln(fo.tracks.length, L('곡')), function () {
        window.App.pushView('folder', { path: fo.path, folder: fo });
      }));
    });
    wrap.appendChild(g);
    container.appendChild(wrap);
  }

  function renderFolderDetail(container, params) {
    container.innerHTML = '';
    var wrap = document.createElement('div'); wrap.className = 'page-enter';
    var path = (params && params.path) || '';
    var fo = (window.LocalMusic.folders || []).find(function (f) { return f.path === path; }) || (params && params.folder);
    var tracks = (fo && fo.tracks) || [];
    var title = (fo && fo.name) || path || L('폴더');
    if (window.App && window.App.setPageHeader) window.App.setPageHeader(title, path);
    var head = document.createElement('div');
    head.className = 'sec-head';
    head.innerHTML = '<div><h2 class="sec-title" style="margin:0">' + esc(title) + '</h2><div class="set-caption" style="margin:4px 0 0">' + esc(path) + ' · ' + tracks.length + L('곡</div></div>')
      + L('<div style="display:flex;gap:8px"><button class="btn btn-primary" id="fo-play">재생</button><button class="btn btn-soft" id="fo-shuffle">셔플</button></div>');
    wrap.appendChild(head);
    var listEl = document.createElement('div');
    tracks.forEach(function (t, i) { listEl.appendChild(makeTrackRow(t, i, tracks, title, { showSource: false })); });
    wrap.appendChild(listEl);
    container.appendChild(wrap);
    var pb = wrap.querySelector('#fo-play'), sb = wrap.querySelector('#fo-shuffle');
    if (pb) pb.onclick = function () { if (tracks.length) window.Player.playQueue(tracks, 0, title); };
    if (sb) sb.onclick = function () {
      if (!tracks.length) return;
      var sh = tracks.slice().sort(function () { return Math.random() - 0.5; });
      window.Player.playQueue(sh, 0, title);
    };
  }

  function fillContent(wrap, prefs, rebuild) {
    var gH = makeGroup(L('홈 섹션'));
    gH.appendChild(makeToggleRow('home', L('커버 쇼케이스 홈'), L('큰 앨범 커버 캐러셀을 홈 맨 위에 보여줘요'), prefs.localHome !== 'classic', function (v) {
      prefs.localHome = v ? 'showcase' : 'classic'; window.Bridge.savePrefs(); rebuild();
    }));
    gH.appendChild(makeToggleRow('recap', L('홈 화면에 리캡 표시'), '', prefs.homeRecap !== false, function (v) { prefs.homeRecap = v; window.Bridge.savePrefs(); }));
    gH.appendChild(makeToggleRow('artist', L('자주 듣는 아티스트'), '', prefs.homeArtists !== false, function (v) { prefs.homeArtists = v; window.Bridge.savePrefs(); }));
    wrap.appendChild(gH);

    var gD = makeGroup(L('내 기기 음악'));
    gD.appendChild(makeNavRow('folder', L('음악 폴더 추가 및 스캔'), Ln(window.LocalMusic.tracks.length, L('곡')), function () {
      addLocalFolderAndScan().then(rebuild);
    }));
    gD.appendChild(makeToggleRow('album', L('여러 디스크 앨범 하나로 묶기'), '', prefs.mergeDiscs !== false, function (v) {
      prefs.mergeDiscs = v; window.Bridge.savePrefs(); window.LocalMusic.rebuildIndexes();
    }));
    gD.appendChild(makeToggleRow('music', L('같은 곡은 한 번만 보기'), L('음질이 가장 좋은 파일만 보여줘요'), !!prefs.hideDuplicates, function (v) {
      prefs.hideDuplicates = v; window.Bridge.savePrefs(); window.LocalMusic.rebuildIndexes(); window.Bridge.emit('local.updated'); rebuild();
    }));
    var twice = window.LocalMusic.duplicates.length;
    gD.appendChild(makeNavRow('list', L('파일이 여러 개인 곡'), twice ? Ln(twice, L('곡')) : L('없음'), openDuplicatesSheet));
    var minSec = Number(prefs.localMinDurSec || 0);
    gD.appendChild(makePillLabel(L('최소 곡 길이 필터')));
    gD.appendChild(makePillSelector([[0, L('끔')], [15, L('15초')], [30, L('30초')], [60, L('60초')]], minSec, function (v) {
      prefs.localMinDurSec = v; window.Bridge.savePrefs(); window.LocalMusic.rebuildIndexes(); window.Bridge.emit('local.updated'); rebuild();
    }));
    var exclArr = Array.isArray(prefs.localExcludedFolders) ? prefs.localExcludedFolders : [];
    gD.appendChild(makeNavRow('folder', L('제외할 폴더'), exclArr.length ? (exclArr.length + L('개 제외됨')) : L('없음'), function () {
      openExcludedFoldersSheet(prefs, rebuild);
    }));
    wrap.appendChild(gD);
    wrap.appendChild(makeCaption(L('“제목 Disc 1”, “제목 CD2”, “제목 (디스크 3)”처럼 디스크 번호가 붙은 앨범을 “제목” 하나로 묶고, 안의 곡은 디스크 순서대로 보여줘요.')));

    if (prefs.localHome !== 'classic') { wrap.appendChild(makeLocalRowsGroup(prefs, rebuild)); return; }   // the order below belongs to the classic home

    var titles = { posters: L('최근 추가 앨범 (포스터)'), foryou: L('나를 위한 추천 곡'), unified: L('공용 플레이리스트'), artists: L('자주 듣는 아티스트') };
    var order = Array.isArray(prefs.homeOrder) && prefs.homeOrder.length ? prefs.homeOrder.slice() : ['posters', 'foryou', 'unified', 'artists'];
    var gO = makeGroup(L('홈 표시 순서'));
    order.forEach(function (secKey, index) {
      var row = document.createElement('div'); row.className = 'oneui-row no-icon';
      row.innerHTML = '<div class="oneui-row-left"><div class="oneui-row-title">' + esc(titles[secKey] || secKey) + '</div></div>';
      var r = document.createElement('div'); r.className = 'oneui-row-right';
      var up = document.createElement('button'); up.className = 'order-btn'; up.disabled = index === 0;
      up.innerHTML = window.Icons.svg('chevronDown'); up.style.transform = 'rotate(180deg)';
      up.onclick = function () { var t = order[index]; order[index] = order[index - 1]; order[index - 1] = t; prefs.homeOrder = order; window.Bridge.savePrefs(); rebuild(); };
      var dn = document.createElement('button'); dn.className = 'order-btn'; dn.disabled = index === order.length - 1;
      dn.innerHTML = window.Icons.svg('chevronDown');
      dn.onclick = function () { var t = order[index]; order[index] = order[index + 1]; order[index + 1] = t; prefs.homeOrder = order; window.Bridge.savePrefs(); rebuild(); };
      r.appendChild(up); r.appendChild(dn); row.appendChild(r); gO.appendChild(row);
    });
    wrap.appendChild(gO);

    var gR = makeGroup('');
    gR.appendChild(makeClickRow('refresh', L('기본 순서로 되돌리기'), '', function () {
      prefs.homeOrder = ['posters', 'foryou', 'unified', 'artists']; window.Bridge.savePrefs(); rebuild();
    }));
    wrap.appendChild(gR);
  }

  /** B1E2: the rows of the home of the music on this PC: order, and shown or not. */
  function makeLocalRowsGroup(prefs, rebuild) {
    var titles = { 'continue': L('이어 듣기'), smart: L('스마트 플레이리스트'), shared: L('공용 플레이리스트'), recent: L('최근 재생'), most: L('많이 들은 곡'), artists: L('자주 듣는 아티스트') };
    var rows = localRows(), group = makeGroup(L('기기 음악 홈의 줄'));
    var save = function (list) { prefs.localHomeRows = list.join(','); window.Bridge.savePrefs(); };
    var mover = function (at, by) {
      var button = document.createElement('button');
      button.className = 'order-btn';
      button.disabled = !rows[at + by];
      button.setAttribute('aria-label', by < 0 ? L('위로') : L('아래로'));
      button.innerHTML = window.Icons.svg('chevronDown');
      if (by < 0) button.style.transform = 'rotate(180deg)';
      button.onclick = function () { rows.splice(at + by, 0, rows.splice(at, 1)[0]); save(rows); rebuild(); };
      return button;
    };
    rows.forEach(function (row, at) {
      var key = row.replace(/^-/, '');
      var line = document.createElement('div'); line.className = 'oneui-row no-icon';
      line.innerHTML = '<div class="oneui-row-left"><div class="oneui-row-title">' + esc(titles[key]) + '</div></div>';
      var right = document.createElement('div'); right.className = 'oneui-row-right';
      right.appendChild(mover(at, -1));
      right.appendChild(mover(at, 1));
      right.appendChild(window.Glass.toggle(row === key, function (on) { rows[at] = on ? key : '-' + key; save(rows); }));
      line.appendChild(right);
      group.appendChild(line);
    });
    group.appendChild(makeClickRow('refresh', L('기본 순서로 되돌리기'), '', function () { save([]); rebuild(); }));
    return group;
  }

  /** B1E2: the listener's own ListenBrainz account. */
  function addListensOptions(wrap, rebuild) {
    var user = window.Bridge.prefs.listenbrainzUser, listens = window.Listens;
    var group = makeGroup(L('재생 기록 보내기'));
    group.appendChild(makeNavRow('recap', 'ListenBrainz', listens.refused ? L('토큰이 더 이상 맞지 않음') : user || L('연결 안 됨'), function () { openListensSheet(rebuild); }));
    wrap.appendChild(group);
    wrap.appendChild(makeCaption(L('들은 곡의 제목, 아티스트, 앨범, 시각을 내 ListenBrainz 계정으로 보냅니다. ListenBrainz의 재생 기록은 누구나 볼 수 있습니다. 절반이나 4분을 들으면 한 번으로 셉니다.')
      + (user && listens.waiting ? ' ' + L('보내지 못한 곡:') + ' ' + listens.waiting : '')));
  }

  function openListensSheet(rebuild) {
    window.Glass.sheet('ListenBrainz', function (body, close) {
      body.appendChild(makeCaption(L('listenbrainz.org/settings에 있는 사용자 토큰을 붙여 넣으세요. 이 PC에 암호화해 저장하고 ListenBrainz에만 보냅니다.')));
      var box = document.createElement('div'); box.className = 'set-input-box';
      var field = document.createElement('input');
      field.className = 'glass-input ov-passkey'; field.type = 'password'; field.maxLength = 128; field.autocomplete = 'off'; field.spellcheck = false;
      field.placeholder = L('사용자 토큰');
      var go = document.createElement('button'); go.className = 'btn btn-primary'; go.textContent = L('연결');
      go.onclick = function () {
        var token = field.value.trim();
        if (!token) { field.focus(); return; }
        go.disabled = true;
        window.Listens.connect(token).then(function (user) {
          go.disabled = false;
          if (!user) { window.Bridge.toast(L('토큰이 맞지 않아요')); return; }
          window.Bridge.toast(L('연결했어요:') + ' ' + user);
          close();
          rebuild();
        }).catch(function () { go.disabled = false; window.Bridge.toast(L('ListenBrainz에 연결하지 못했어요')); });
      };
      field.onkeydown = function (e) { if (e.key === 'Enter') go.click(); };
      box.appendChild(field); box.appendChild(go);
      if (window.Bridge.prefs.listenbrainzUser) {
        var off = document.createElement('button'); off.className = 'btn btn-soft'; off.textContent = L('연결 해제');
        off.onclick = function () { window.Listens.disconnect(); close(); rebuild(); };
        box.appendChild(off);
      }
      body.appendChild(box);
      setTimeout(function () { field.focus(); }, 60);
    });
  }

  /** B1B4: gapless playback and crossfade for music on this device. */
  function addTransitionOptions(prefs, wrap) {
    var g = makeGroup(L('곡 전환'));
    g.appendChild(makeToggleRow('wave', L('끊김 없는 재생'), '', prefs.gapless !== false, function (v) {
      prefs.gapless = v; window.Bridge.savePrefs();
    }));
    g.appendChild(makeFullSlider('shuffle', L('크로스페이드'), 0, 12, Number(prefs.crossfade || 0), function (v) {
      return v <= 0 ? L('끔') : v + L('초');
    }, function (v) { prefs.crossfade = v; window.Bridge.savePrefs(); }));
    g.appendChild(makeToggleRow('album', L('같은 앨범 곡끼리는 페이드 없이 잇기'), '', prefs.crossfadeKeepAlbum !== false, function (v) {
      prefs.crossfadeKeepAlbum = v; window.Bridge.savePrefs();
    }));
    g.appendChild(makeToggleRow('next', L('곡 앞뒤의 무음 건너뛰기'), '', prefs.skipSilence === true, function (v) {
      prefs.skipSilence = v; window.Bridge.savePrefs();
    }));
    g.appendChild(makeToggleRow('clock', L('긴 곡은 들은 곳부터 이어 듣기'), L('15분 이상인 파일'), prefs.resumeLong !== false, function (v) {
      prefs.resumeLong = v; window.Bridge.savePrefs();
    }));
    wrap.appendChild(g);
    wrap.appendChild(makeCaption(L('기기 음악에 적용돼요. 다음 곡을 미리 불러 두었다가 바로 이어서 재생합니다.')));
  }

  function fillPlayback(wrap, prefs, rebuild) {
    var dsp = prefs.dsp;
    var gDev = makeGroup(L('Spotify Connect 기기'));
    addConnectDevices(gDev, rebuild);
    wrap.appendChild(gDev);

    var gOpen = makeGroup('');
    gOpen.appendChild(makeNavRow('spotify', L('Spotify 앱 열기'), '', function () { window.Bridge.invoke('sys.openExternal', { url: 'https://open.spotify.com/' }).catch(function () {}); }));
    wrap.appendChild(gOpen);

    addPlayerOptions(prefs, dsp, wrap);
    addTransitionOptions(prefs, wrap);
    addListensOptions(wrap, rebuild);

    var gOv = makeGroup(L('기기 간 이어듣기'));
    var keyRow = makeOverrideKeyRow();
    gOv.appendChild(makeToggleRow('override', L('오버라이드 (다른 기기 프리즘으로 전환)'), L('같은 보안 키를 쓰는 프리즘 간에 Spotify · YouTube Music · TIDAL과 내 기기 음악(로컬 뮤직 셰어 암호화 스트리밍)을 보냅니다'), prefs.overrideEnabled === true, function (v) {
      prefs.overrideEnabled = v; window.Bridge.savePrefs();
      if (window.Player && window.Player.syncOverrideConfig) window.Player.syncOverrideConfig();
      if (v) keyRow.askForKey();
    }));
    gOv.appendChild(keyRow.el);
    gOv.appendChild(makeToggleRow('chevronUp', L('백그라운드(트레이) 오버라이드 자동 열기'), L('창을 닫아도 트레이에서 대기하며 다른 기기에서 오버라이드를 보내면 자동으로 앱을 열고 재생합니다'), !!prefs.overrideBgOpen, function (v) {
      prefs.overrideBgOpen = v; window.Bridge.savePrefs();
      window.Bridge.invoke('override.setBgPolicy', { enabled: v }).catch(function () {});
    }));
    gOv.appendChild(makeToggleRow('album', L('전체화면 앨범 커버 모드'), L('펼친 미디어 플레이어에서 앨범 커버가 상단을 가득 채우고 아래로 부드럽게 사라집니다'), !!prefs.fullscreenCover, function (v) {
      prefs.fullscreenCover = v; window.Bridge.savePrefs();
      var np = document.getElementById('now-playing');
      if (np) np.classList.toggle('is-fs-cover', !!v);
    }));
    addOverrideHostsRow(prefs, gOv);
    addOverrideNameRow(prefs, gOv);
    gOv.appendChild(makeNavRow('link', L('폰에서 가져오기'), L('QR 코드'), function () { openDeviceLinkSheet(prefs, rebuild); }));
    wrap.appendChild(gOv);

    var gLabs = makeGroup(L('실험실 (Rust 고속 엔진)'));
    var rustRow = makeSimpleRow('sliders', L('Rust 네이티브 코어 상태 확인 중…'), '', '');
    gLabs.appendChild(rustRow);
    window.Bridge.invoke('rust.info').then(function (info) {
      var titleEl = rustRow.querySelector('.oneui-row-title') || rustRow.querySelector('.set-title');
      var subEl = rustRow.querySelector('.oneui-row-sub') || rustRow.querySelector('.set-sub');
      if (!info || !info.available) {
        if (titleEl) titleEl.textContent = L('Rust 엔진 비활성 (C# / JS 폴백 모드)');
        if (subEl) subEl.textContent = L('prism_scan.dll이 없거나 로드되지 않았습니다');
        return;
      }
      if (titleEl) titleEl.textContent = (info.engine || 'prism-rust-core') + ' · ' + (info.version || '') + ' (' + (info.threads || 0) + L(' 스레드)');
      var mods = Array.isArray(info.modules) ? info.modules.join(', ') : '';
      if (subEl) subEl.textContent = L('캐시 로드 ') + (info.lastCachedLoadMs || 0) + L('ms · 스캔 ') + (info.lastScanMs || 0) + L('ms · 가사 파싱 ') + (info.lastLyricsParseMs || 0) + 'ms · ' + mods;
    }).catch(function () {});
    wrap.appendChild(gLabs);

    addAssistLink(wrap);
  }

  function addConnectDevices(gDev, rebuild) {
    if (!window.Spotify.isConnected()) {
      gDev.appendChild(makeSimpleRow('device', L('먼저 Spotify를 연결해 주세요'), '', ''));
    } else {
      var loadRow = makeSimpleRow('device', L('기기 불러오는 중…'), '', '');
      gDev.appendChild(loadRow);
      window.Spotify.getDevices().then(function (devs) {
        loadRow.remove();
        if (!devs.length) gDev.appendChild(makeSimpleRow('device', L('기기를 찾지 못했어요. 먼저 기기에서 Spotify를 열어 주세요.'), '', ''));
        else devs.forEach(function (dv) {
          gDev.appendChild(makeOptionRow(dv.name + '  ·  ' + (dv.type || 'Connect'), !!dv.is_active, function () {
            window.Spotify.activeDeviceId = dv.id; window.Bridge.toast(dv.name + L(' 기기로 전환했어요')); rebuild();
          }));
        });
      });
    }
  }

  /** The security key row; askForKey() is for a switch that was just turned on without a key. */
  function openDeviceLinkSheet(prefs, rebuild) {
    var unsubs = [];
    var closed = false;
    function cleanup() {
      if (closed) return;
      closed = true;
      unsubs.forEach(function (u) { try { u(); } catch (_) {} });
      unsubs = [];
      window.Bridge.invoke('link.stop').catch(function () {});
    }
    window.Glass.sheet(L('폰에서 가져오기'), function (body, close) {
      var status = document.createElement('div');
      status.className = 'set-caption';
      status.textContent = L('연결을 준비하고 있어요…');
      var qrHost = document.createElement('div');
      qrHost.style.cssText = 'display:flex;justify-content:center;padding:12px 0';
      var codeRow = document.createElement('div');
      codeRow.style.cssText = 'display:flex;gap:8px;margin-top:8px;justify-content:center';
      var digitsBox = document.createElement('div');
      digitsBox.style.cssText = 'text-align:center;font-size:32px;font-weight:800;letter-spacing:6px;padding:14px 0;display:none';
      var agreeBtn = document.createElement('button');
      agreeBtn.className = 'btn btn-primary';
      agreeBtn.textContent = L('같은 번호예요 · 받기');
      agreeBtn.style.display = 'none';
      agreeBtn.onclick = function () {
        agreeBtn.disabled = true;
        window.Bridge.invoke('link.agree').catch(function () {});
      };
      body.appendChild(status);
      body.appendChild(qrHost);
      body.appendChild(digitsBox);
      body.appendChild(codeRow);
      body.appendChild(agreeBtn);

      unsubs.push(window.Bridge.on('link.phone', function (ev) {
        if (closed || !ev) return;
        qrHost.style.display = 'none';
        codeRow.style.display = 'none';
        digitsBox.style.display = 'block';
        var d = String(ev.digits || '');
        digitsBox.textContent = d.length === 6 ? (d.slice(0, 3) + ' ' + d.slice(3)) : d;
        status.textContent = (ev.name || L('휴대폰')) + (ev.trusted ? L('에서 설정을 보내고 있어요…') : L('의 6자리 번호를 확인해 주세요'));
        agreeBtn.style.display = ev.trusted ? 'none' : 'inline-flex';
      }));
      unsubs.push(window.Bridge.on('link.received', function (ev) {
        if (closed) return;
        var b = (ev && ev.data) || {};
        if (b.override && b.override.passkey) {
          prefs.overrideEnabled = true;
          if (b.override.custom) prefs.overrideCustomHosts = b.override.custom;
        }
        if (b.spotify && b.spotify.client) prefs.spotifyClientId = b.spotify.client;
        if (b.tidal && b.tidal.client) prefs.tidalClientId = b.tidal.client;
        if (b.prefs && typeof b.prefs === 'object') applyBackupPrefsToPc(b.prefs, prefs);
        window.Bridge.savePrefs();
        if (window.Player && window.Player.syncOverrideConfig) window.Player.syncOverrideConfig();
        window.Bridge.toast(L('휴대폰에서 설정을 가져왔어요'));
        cleanup();
        close();
        if (rebuild) rebuild();
      }));
      unsubs.push(window.Bridge.on('link.failed', function () {
        if (closed) return;
        status.textContent = L('연결이 끊어졌어요. 다시 시도해 주세요.');
      }));

      window.Bridge.invoke('link.start', { name: prefs.overrideDeviceName || '' }).then(function (res) {
        if (closed || !res || !res.qr) return;
        status.textContent = L('휴대폰 프리즘에서 QR을 찍거나 연결 코드를 입력하세요.');
        if (window.QrCode && window.QrCode.toSvg) {
          try { qrHost.innerHTML = window.QrCode.toSvg(res.qr, 210); } catch (_) {}
        }
        var copyBtn = document.createElement('button');
        copyBtn.className = 'btn btn-soft';
        copyBtn.textContent = L('연결 코드 복사');
        copyBtn.onclick = function () {
          try { navigator.clipboard.writeText(res.qr); window.Bridge.toast(L('연결 코드를 복사했어요')); }
          catch (_) { window.Bridge.toast(res.qr); }
        };
        codeRow.appendChild(copyBtn);
      }).catch(function () {
        status.textContent = L('연결 대기를 시작하지 못했어요.');
      });
    }, cleanup);
  }

  function makeOverrideKeyRow() {
    var ovKeyWrap = document.createElement('div');
    ovKeyWrap.className = 'set-input-row';
    ovKeyWrap.innerHTML = L('<div class="oneui-row no-icon"><div class="oneui-row-left"><div class="oneui-row-title">오버라이드 보안 키</div><div class="oneui-row-sub" id="ov-key-state">확인 중…</div></div></div>')
      + L('<div class="set-input-box"><input id="ov-passkey" class="glass-input ov-passkey" type="password" maxlength="128" autocomplete="off" spellcheck="false" placeholder="6자 이상 (모든 기기에 같은 키)">')
      + L('<button class="btn btn-soft" id="btn-ov-key-show">보기</button><button class="btn btn-soft" id="btn-ov-key-gen">자동 생성</button>')
      + L('<button class="btn btn-soft" id="btn-ov-key-copy">복사</button><button class="btn btn-primary" id="btn-ov-key-save">저장</button></div>');
    var ovKeyInput = ovKeyWrap.querySelector('#ov-passkey');
    var ovKeyState = ovKeyWrap.querySelector('#ov-key-state');
    var showOvKeyState = function (has) { ovKeyState.textContent = has ? L('설정됨') : L('미설정 — 키를 입력해야 동작합니다'); };
    var showOvKey = function (on) { ovKeyInput.type = on ? 'text' : 'password'; ovKeyWrap.querySelector('#btn-ov-key-show').textContent = on ? L('숨기기') : L('보기'); };
    var ensureOvPasskey = function () {
      window.Bridge.invoke('hasOverridePasskey').then(function (has) {
        if (has) return;
        if (!ovKeyInput.value) ovKeyInput.value = makeOverrideKey();
        showOvKey(true);
        ovKeyInput.focus();
        window.Bridge.toast(L('보안 키를 저장해야 오버라이드가 동작해요'));
      }).catch(function () {});
    };
    window.Bridge.invoke('get_override_passkey').then(function (v) { ovKeyInput.value = v || ''; showOvKeyState(!!v); }).catch(function () { showOvKeyState(false); });
    ovKeyWrap.querySelector('#btn-ov-key-show').onclick = function () { showOvKey(ovKeyInput.type === 'password'); };
    ovKeyWrap.querySelector('#btn-ov-key-gen').onclick = function () { ovKeyInput.value = makeOverrideKey(); showOvKey(true); };
    ovKeyWrap.querySelector('#btn-ov-key-copy').onclick = function () {
      if (!ovKeyInput.value.trim()) return;
      navigator.clipboard.writeText(ovKeyInput.value.trim()).then(function () { window.Bridge.toast(L('보안 키를 복사했어요')); }).catch(function () { window.Bridge.toast(L('복사하지 못했어요')); });
    };
    ovKeyWrap.querySelector('#btn-ov-key-save').onclick = function () { saveOverrideKey(ovKeyInput.value.trim(), showOvKeyState); };
    return { el: ovKeyWrap, askForKey: ensureOvPasskey };
  }

  function makeOverrideKey() {
    var abc = '23456789ABCDEFGHJKLMNPQRSTUVWXYZ', r = new Uint8Array(12), out = '';
    window.crypto.getRandomValues(r);
    for (var i = 0; i < 12; i++) out += (i && i % 4 === 0 ? '-' : '') + abc.charAt(r[i] % 32);
    return out;
  }

  function saveOverrideKey(v, showState) {
    if (v && v.length < 6) { window.Bridge.toast(L('키는 6자 이상이어야 해요')); return; }
    window.Bridge.invoke('set_override_passkey', { val: v }).then(function () {
      showState(!!v);
      if (window.Player && window.Player.syncOverrideConfig) window.Player.syncOverrideConfig();
      window.Bridge.invoke('override.probe').catch(function () {});
      window.Bridge.toast(v ? L('보안 키를 저장했어요') : L('보안 키를 지웠어요'));
    }).catch(function () { window.Bridge.toast(L('보안 키를 저장하지 못했어요')); });
  }

  function addPlayerOptions(prefs, dsp, wrap) {
    var gSc = makeGroup(L('재생 화면'));
    gSc.appendChild(makeToggleRow('ytm', L('YouTube Music 광고 차단 · 자동 건너뛰기'), '', prefs.ytmAdBlock !== false, function (v) { prefs.ytmAdBlock = v; window.Bridge.savePrefs(); window.YouTubeMusic.setAdBlock(v); }, '#ff2d55'));
    gSc.appendChild(makeToggleRow('album', L('일시정지하면 앨범 아트 축소'), '', prefs.shrinkPaused !== false, function (v) { prefs.shrinkPaused = v; window.Bridge.savePrefs(); }));
    gSc.appendChild(makeToggleRow('info', L('남은 시간 대신 곡 전체 길이 표시'), '', !!prefs.showTotal, function (v) { prefs.showTotal = v; window.Bridge.savePrefs(); }));
    gSc.appendChild(makeNavRow('eq', L('이퀄라이저'), dsp.eqEnabled ? L('켜짐') : L('꺼짐'), function () { window.App.pushView('settings_sub', { key: 'eq' }); }));
    wrap.appendChild(gSc);
  }

  function addAssistLink(wrap) {
    var gBpa = makeGroup(L('비트퍼펙트 어시스트'));
    gBpa.appendChild(makeNavRow('sparkle', L('비트퍼펙트 어시스트'), bpaSummary(), function () { window.App.pushView('settings_sub', { key: 'bitperfect' }); }));
    wrap.appendChild(gBpa);
  }

  function addOverrideHostsRow(prefs, gOv) {
    var ovHostsWrap = document.createElement('div');
    ovHostsWrap.className = 'set-input-row';
    ovHostsWrap.innerHTML = L('<div class="oneui-row no-icon"><div class="oneui-row-left"><div class="oneui-row-title">직접 연결 / Tailscale / VPN IP</div><div class="oneui-row-sub">동일 망 외에도 Tailscale(100.x) · VPN IP를 자동/수동 탐색합니다</div></div></div>')
      + L('<div class="set-input-box"><input id="ov-custom-hosts" class="glass-input" type="text" placeholder="쉼표 구분 입력 (예: 100.64.0.12, 192.168.0.15)" value="') + esc(prefs.overrideCustomHosts || '') + '">'
      + L('<button class="btn btn-primary" id="btn-ov-hosts-save">적용</button></div>');
    ovHostsWrap.querySelector('#btn-ov-hosts-save').onclick = function () {
      prefs.overrideCustomHosts = ovHostsWrap.querySelector('#ov-custom-hosts').value.trim();
      window.Bridge.savePrefs();
      if (window.Player && window.Player.syncOverrideConfig) window.Player.syncOverrideConfig();
      window.Bridge.invoke('override.probe').catch(function () {});
      window.Bridge.toast(L('오버라이드 연결 주소를 저장했어요'));
    };
    gOv.appendChild(ovHostsWrap);
  }

  function addOverrideNameRow(prefs, gOv) {
    // B1A3: how this PC appears on your other devices
    var ovIcons = [['', L('자동 (PC)')], ['pc', 'PC'], ['phone', L('휴대폰')], ['foldable', L('폴더블')], ['tablet', L('태블릿')], ['watch', L('워치')], ['tv', 'TV']];
    var ovOwnWrap = document.createElement('div');
    ovOwnWrap.className = 'set-input-row';
    ovOwnWrap.innerHTML = L('<div class="oneui-row no-icon"><div class="oneui-row-left"><div class="oneui-row-title">이 기기 이름 · 아이콘</div><div class="oneui-row-sub">다른 기기에 이렇게 보여요. 이름을 비워 두면 PC 이름을 써요</div></div></div>')
      + '<div class="set-input-box"><input id="ov-own-name" class="glass-input" type="text" maxlength="40" placeholder="' + esc((window.Bridge.info && window.Bridge.info.machine) || 'Prism PC') + '" value="' + esc(prefs.overrideDeviceName || '') + '">'
      + '<select id="ov-own-icon" class="glass-input" style="max-width:130px">' + ovIcons.map(function (o) { return '<option value="' + o[0] + '"' + ((prefs.overrideDeviceIcon || '') === o[0] ? ' selected' : '') + '>' + o[1] + '</option>'; }).join('') + '</select>'
      + L('<button class="btn btn-primary" id="btn-ov-own-save">적용</button></div>');
    ovOwnWrap.querySelector('#btn-ov-own-save').onclick = function () {
      prefs.overrideDeviceName = ovOwnWrap.querySelector('#ov-own-name').value.trim().slice(0, 40);
      prefs.overrideDeviceIcon = ovOwnWrap.querySelector('#ov-own-icon').value;
      window.Bridge.savePrefs();
      if (window.Player && window.Player.syncOverrideConfig) window.Player.syncOverrideConfig();
      window.Bridge.invoke('override.probe').catch(function () {});
      window.Bridge.toast(L('이 기기 이름과 아이콘을 저장했어요'));
    };
    gOv.appendChild(ovOwnWrap);
  }

  function fillBitPerfect(wrap, prefs, rebuild) {
    var dsp = prefs.dsp;
    var current = window.Player.currentTrack;
    var srcName = !current ? L('대기 중') : (current.source === 'spotify' ? 'Spotify' : (current.source === 'ytm' ? 'YouTube Music' : (current.source === 'tidal' ? 'TIDAL' : (current.isLocalShare ? L('뮤직 셰어 (내 기기)') : L('내 기기 음악')))));
    var procName = dsp.bitPerfect ? L('비트퍼펙트 바이패스') : (dsp.enabled ? ('DSP · ' + (dsp.filter || 'sharp').toUpperCase()) : L('시스템 기본 출력'));
    var systemOutput = (window.Bridge.info.platform === 'linux' ? 'Linux' : 'Windows') + L(' 기본 오디오 출력');
    var outSpec = (current && window.DSP.evaluateHiRes(current).spec) || systemOutput;

    var gSig = makeGroup(L('오디오 신호 경로'));
    var sp = document.createElement('div'); sp.className = 'sig-path';
    sp.innerHTML = '<div class="sig-step"><div class="sig-dot">' + window.Icons.svg('music') + L('</div><div><div class="sig-k">소스</div><div class="sig-v">') + esc(srcName) + '</div></div></div>'
      + '<div class="sig-conn"></div>'
      + '<div class="sig-step"><div class="sig-dot' + (dsp.enabled || dsp.bitPerfect ? ' is-active' : '') + '">' + window.Icons.svg('eq') + L('</div><div><div class="sig-k">오디오 처리</div><div class="sig-v">') + esc(procName) + '</div></div></div>'
      + '<div class="sig-conn"></div>'
      + '<div class="sig-step"><div class="sig-dot is-active">' + window.Icons.svg('device') + L('</div><div><div class="sig-k">출력 기기</div><div class="sig-v">') + esc(outSpec) + '</div></div></div>';
    gSig.appendChild(sp);
    wrap.appendChild(gSig);

    var gMain = makeGroup(L('음질 향상'));
    gMain.appendChild(makeToggleRow('sparkle', L('비트퍼펙트 음질 향상'), L('다중대역 고역 복원 · 다이내믹 레인지 확장'), !!dsp.enabled, function (v) {
      dsp.enabled = v; window.Bridge.savePrefs(); window.DSP.apply(); rebuild();
    }));
    gMain.appendChild(makeToggleRow('edit', L('Hi-Res 커버 글로우'), L('Hi-Res 재생 시 커버 외곽 글로우와 울트라 배경 효과 표시'), dsp.hiResGlow !== false, function (v) {
      dsp.hiResGlow = v; window.Bridge.savePrefs();
    }));
    wrap.appendChild(gMain);

    var gSub = makeGroup(L('세부 설정'));
    gSub.appendChild(makeNavRow('device', L('오디오 출력 및 하드웨어 설정'), dsp.bitPerfect ? L('켜짐') : L('꺼짐'), function () { window.App.pushView('settings_sub', { key: 'dsp_dac' }); }));
    gSub.appendChild(makeNavRow('eq', L('사운드 세부 조정'), dspActiveCount(), function () { window.App.pushView('settings_sub', { key: 'dsp_sound' }); }));
    gSub.appendChild(makeNavRow('sparkle', L('보정 프로파일 및 상세 튜닝'), dsp.enabled ? (dsp.strength + '%') : L('꺼짐'), function () { window.App.pushView('settings_sub', { key: 'dsp_tuning' }); }));
    gSub.appendChild(makeNavRow('eq', L('이퀄라이저 (10밴드)'), dsp.eqEnabled ? L('켜짐') : L('꺼짐'), function () { window.App.pushView('settings_sub', { key: 'eq' }); }));
    wrap.appendChild(gSub);
  }

  function fillOutput(wrap, prefs, rebuild) {
    var dsp = prefs.dsp;
    var gDac = makeGroup(L('하드웨어 출력'));
    gDac.appendChild(makeToggleRow('device', L('비트퍼펙트 바이패스 모드'), L('모든 EQ/DSP 효과를 우회하고 원음 경로 유지'), !!dsp.bitPerfect, function (v) {
      dsp.bitPerfect = v; window.Bridge.savePrefs(); window.DSP.apply(); rebuild();
    }));
    wrap.appendChild(gDac);

    var gCfg = makeGroup(L('출력 모드'));
    gCfg.appendChild(makePillLabel(L('출력 모드')));
    gCfg.appendChild(makePillSelector([['auto', L('자동 (비트퍼펙트)')], ['direct', L('다이렉트')], ['fixed', L('고정 볼륨')], ['float', L('고해상도 32-bit Float')]], dsp.outputMode || 'auto', function (v) {
      dsp.outputMode = v; window.Bridge.savePrefs(); rebuild();
    }));
    gCfg.appendChild(makePillLabel(L('목표 샘플레이트')));
    gCfg.appendChild(makePillSelector([[0, L('원본 자동')], [44100, '44.1 kHz'], [48000, '48 kHz'], [96000, '96 kHz'], [192000, '192 kHz'], [384000, '384 kHz']], Number(dsp.sampleRate || 0), function (v) {
      dsp.sampleRate = v; window.Bridge.savePrefs(); rebuild();
    }));
    gCfg.appendChild(makePillLabel(L('버퍼 지연 시간')));
    gCfg.appendChild(makePillSelector([[20, L('저지연 (20 ms)')], [45, L('표준 (45 ms)')], [90, L('안정 (90 ms)')]], Number(dsp.bufferMs || 45), function (v) {
      dsp.bufferMs = v; window.Bridge.savePrefs(); rebuild();
    }));
    wrap.appendChild(gCfg);
    wrap.appendChild(makeCaption(L('기기 음악을 리샘플링·효과 없이 원음 그대로 출력하도록 구성해요. 비트퍼펙트 바이패스가 켜져 있는 동안 이퀄라이저와 DSP 처리는 비활성화됩니다.')));
  }

  function fillSound(wrap, prefs, rebuild) {
    var dsp = prefs.dsp;
    var gFilt = makeGroup(L('오버샘플링 필터'));
    gFilt.appendChild(makePillLabel(L('디더링 (Dithering)')));
    gFilt.appendChild(makePillSelector([['off', L('끄기')], ['tpdf', 'TPDF'], ['ns', L('노이즈 셰이핑')]], dsp.dither || 'tpdf', function (v) {
      dsp.dither = v; window.Bridge.savePrefs(); window.DSP.apply(); rebuild();
    }));
    gFilt.appendChild(makePillLabel(L('오버샘플링 필터')));
    gFilt.appendChild(makePillSelector([['sharp', L('샤프 롤오프')], ['slow', L('슬로우 롤오프')], ['min', L('미니멈 페이즈')]], dsp.filter || 'sharp', function (v) {
      dsp.filter = v; window.Bridge.savePrefs(); window.DSP.apply(); rebuild();
    }));
    wrap.appendChild(gFilt);

    var gDsp = makeGroup(L('사운드 세부 조정'));
    gDsp.appendChild(makeToggleRow('sparkle', L('블루투스 이어폰 치찰음 완화'), L('5~8 kHz 대역의 날카로운 고역 피크를 부드럽게 다듬어요'), dsp.sibilanceSmooth !== false, function (v) { dsp.sibilanceSmooth = v; window.Bridge.savePrefs(); window.DSP.apply(); }));
    gDsp.appendChild(makeToggleRow('eq', L('음량 평준화 (ReplayGain)'), L('파일에 저장된 값으로 곡마다 음량을 맞추고, 값이 없는 곡은 직접 측정해 맞춰요(기기 음악만).'), !!dsp.replayGain, function (v) { dsp.replayGain = v; window.Bridge.savePrefs(); window.DSP.apply(); }));
    var rgSub = window.LocalMusic.isAnalyzingLoudness && window.LocalMusic.isAnalyzingLoudness()
      ? L('측정 중… (누르면 중지)')
      : (L('측정된 곡 ') + Ln((window.LocalMusic.measuredCount ? window.LocalMusic.measuredCount() : 0), L('곡')));
    var rgRow = makeClickRow('recap', L('태그 없는 곡 음량 분석'), rgSub, function () {
      if (window.LocalMusic.isAnalyzingLoudness()) {
        window.LocalMusic.cancelLoudness();
        window.Bridge.toast(L('음량 분석을 중지했어요'));
        rebuild();
        return;
      }
      window.Bridge.toast(L('태그 없는 곡 음량을 분석하고 있어요…'));
      var subEl = rgRow.querySelector('.oneui-row-right span');
      window.LocalMusic.analyzeLoudness(function (done, total, finished) {
        if (subEl) subEl.textContent = finished ? (L('측정된 곡 ') + Ln(window.LocalMusic.measuredCount(), L('곡'))) : (L('측정 완료 ') + done + ' / ' + total);
        if (finished) { window.Bridge.toast(L('음량 분석이 끝났어요')); if (window.LocalMusic.relevel) window.LocalMusic.relevel(); }
      });
    });
    gDsp.appendChild(rgRow);
    gDsp.appendChild(makeToggleRow('sparkle', L('헤드폰 크로스피드'), '', !!dsp.crossfeed, function (v) { dsp.crossfeed = v; window.Bridge.savePrefs(); window.DSP.apply(); }));
    gDsp.appendChild(makeToggleRow('volume', L('모노 다운믹스'), '', !!dsp.mono, function (v) { dsp.mono = v; window.Bridge.savePrefs(); window.DSP.apply(); }));
    gDsp.appendChild(makeFullSlider('eq', L('좌/우 채널 밸런스'), -100, 100, Number(dsp.balance || 0), formatBalance, function (v) {
      var b = Math.abs(v) < 6 ? 0 : v;
      dsp.balance = b; window.Bridge.savePrefs(); window.DSP.apply();
    }));
    wrap.appendChild(gDsp);
  }

  function fillTuning(wrap, prefs, rebuild) {
    var dsp = prefs.dsp;
    var gCurve = makeGroup(L('실시간 주파수 응답'));
    var canvas = document.createElement('canvas'); canvas.className = 'dsp-curve-canvas'; canvas.height = 144;
    canvas.style.margin = '14px 14px 8px'; canvas.style.width = 'calc(100% - 28px)';
    gCurve.appendChild(canvas);
    var redraw = function () { window.DSP.apply(); window.DSP.drawCurve(canvas); };

    var ab = document.createElement('button');
    ab.className = 'ab-full-btn';
    ab.textContent = L('길게 눌러 원음(Bypass)과 실시간 비교');
    ab.onpointerdown = function () { ab.classList.add('is-bypass'); ab.textContent = L('원음 재생 중 (Bypass)'); window.DSP.setBypass(true); redraw(); };
    ab.onpointerup = ab.onpointerleave = function () { ab.classList.remove('is-bypass'); ab.textContent = L('길게 눌러 원음(Bypass)과 실시간 비교'); window.DSP.setBypass(false); redraw(); };
    gCurve.appendChild(ab);
    wrap.appendChild(gCurve);

    addTuningGroups(dsp, wrap, rebuild, redraw);

    requestAnimationFrame(redraw);
  }

  function addTuningGroups(d, wrap, rebuild, redraw) {
    var gProf = makeGroup(L('보정 프로파일'));
    gProf.appendChild(makePillSelector([['natural', L('내추럴')], ['studio', L('스튜디오 마스터')], ['vocal', L('보컬 클리어')], ['air', L('하이레즈 에어')], ['custom', L('사용자 지정')]], d.profile || 'natural', function (v) {
      if (!d.enabled) d.enabled = true;
      window.DSP.applyProfile(v); rebuild();
    }));
    gProf.appendChild(makePillLabel(L('하모닉 익사이터 모드')));
    gProf.appendChild(makePillSelector([['off', L('끄기')], ['studio', L('스튜디오')], ['crystal', L('크리스탈')], ['warm', L('진공관 웜')]], d.harmonicMode || 'studio', function (v) {
      d.harmonicMode = v; window.Bridge.savePrefs(); redraw(); rebuild();
    }));
    wrap.appendChild(gProf);

    var gTune = makeGroup(L('상세 보정 강도'));
    [
      ['strength', L('전체 보정 강도')],
      ['air', L('고역 하모닉 복원 (8–20 kHz)')],
      ['dyn', L('다이내믹 레인지 확장')],
      ['vocal', L('보컬·중역 명료도')],
      ['bass', L('서브베이스 깊이')],
      ['space', L('스테레오 공간감 확장')]
    ].forEach(function (pair) {
      gTune.appendChild(makeFullSlider('', pair[1], 0, 100, Number(d[pair[0]] != null ? d[pair[0]] : 50), function (v) { return v + '%'; }, function (v) {
        d[pair[0]] = v; d.profile = 'custom'; window.Bridge.savePrefs(); redraw();
      }));
    });
    gTune.appendChild(makeToggleRow('eq', L('소프트 리미터'), '', d.limiter !== false, function (v) { d.limiter = v; window.Bridge.savePrefs(); redraw(); }));
    gTune.appendChild(makeToggleRow('device', L('출력 기기별 설정 자동 기억'), '', d.perDevice !== false, function (v) { d.perDevice = v; window.Bridge.savePrefs(); }));
    wrap.appendChild(gTune);
  }

  function fillEq(wrap, prefs, rebuild) {
    var dsp = prefs.dsp;
    var gUse = makeGroup('');
    gUse.appendChild(makeToggleRow('eq', L('이퀄라이저 사용'), '', !!dsp.eqEnabled, function (v) { dsp.eqEnabled = v; window.Bridge.savePrefs(); window.DSP.apply(); }));
    wrap.appendChild(gUse);

    var gBands = makeGroup(L('10밴드'));
    var eqg = document.createElement('div'); eqg.className = 'eq-grid';
    window.DSP.EQ_FREQS.forEach(function (f, index) {
      var column = document.createElement('div'); column.className = 'eq-col';
      var value = Number((dsp.eqBands && dsp.eqBands[index]) || 0);
      var dl = document.createElement('div'); dl.className = 'eq-db'; dl.textContent = (value > 0 ? '+' : '') + value;
      var slider = document.createElement('input'); slider.type = 'range'; slider.min = '-12'; slider.max = '12'; slider.step = '0.5'; slider.value = String(value); slider.className = 'eq-vslider';
      slider.oninput = function () { dsp.eqBands[index] = Number(slider.value); dsp.eqPreset = -1; dl.textContent = (slider.value > 0 ? '+' : '') + slider.value; window.Bridge.savePrefs(); window.DSP.apply(); };
      var fl = document.createElement('div'); fl.className = 'eq-freq'; fl.textContent = f >= 1000 ? (f / 1000) + 'k' : String(f);
      column.appendChild(dl); column.appendChild(slider); column.appendChild(fl); eqg.appendChild(column);
    });
    gBands.appendChild(eqg);
    wrap.appendChild(gBands);

    var gPre = makeGroup(L('프리셋'));
    var curBands = (dsp.eqBands && dsp.eqBands.length === 10) ? dsp.eqBands : [0, 0, 0, 0, 0, 0, 0, 0, 0, 0];
    var matchedPreset = -1;
    window.DSP.EQ_PRESETS.forEach(function (pr, index) {
      if (matchedPreset < 0 && pr.bands.every(function (b, i) { return Math.abs(b - Number(curBands[i] || 0)) < 0.01; })) matchedPreset = index;
    });
    dsp.eqPreset = matchedPreset;
    window.DSP.EQ_PRESETS.forEach(function (peer, index) {
      gPre.appendChild(makeOptionRow(peer.name, matchedPreset === index, function () { window.DSP.applyEqPreset(index); rebuild(); }));
    });
    if (matchedPreset < 0) gPre.appendChild(makeOptionRow(L('사용자 지정'), true, function () {}));
    wrap.appendChild(gPre);
    wrap.appendChild(makeCaption(L('기기 음악 재생에 적용돼요. Spotify는 보호된 웹 오디오로 재생돼 이퀄라이저가 적용되지 않아요. 비트퍼펙트 출력 중에는 이퀄라이저를 포함한 모든 처리가 빠져요.')));
  }

  function fillLyrics(wrap, prefs, rebuild) {
    var lp = prefs.lyricsProviders;
    var gL1 = makeGroup('');
    gL1.appendChild(makeToggleRow('lyrics', L('온라인 싱크 가사'), '', prefs.lyricsOnline !== false, function (v) { prefs.lyricsOnline = v; window.Bridge.savePrefs(); }));
    gL1.appendChild(makeToggleRow('explore', L('한국어 번역 자막 표시'), '', prefs.lyricsKoTrans !== false, function (v) { prefs.lyricsKoTrans = v; window.Bridge.savePrefs(); window.Lyrics.clearCache(); }));
    gL1.appendChild(makeToggleRow('info', L('나무위키 실시간 번역 가사'), '', !!lp.namuwiki, function (v) { lp.namuwiki = v; window.Bridge.savePrefs(); window.Lyrics.clearCache(); }));
    gL1.appendChild(makeToggleRow('download', L('가사 저장해 두고 바로 불러오기'), '', prefs.lyricsKeep !== false, function (v) { prefs.lyricsKeep = v; window.Bridge.savePrefs(); }));
    gL1.appendChild(makePillLabel(L('가사 글자 크기')));
    gL1.appendChild(makePillSelector([[80, L('작게')], [100, L('보통')], [120, L('크게')], [145, L('아주 크게')]], Number(prefs.lyricsSize) || 100, function (v) {
      prefs.lyricsSize = v; window.Bridge.savePrefs(); window.Bridge.applyThemeAndAppearance(); rebuild();
    }));
    wrap.appendChild(gL1);
    wrap.appendChild(makeCaption(L('기계 번역 대신, 자막 소스에 한국어 번역 자막이 함께 포함된 경우에만 원문 아래에 작게 표시해요.')));
    wrap.appendChild(makeCaption(L('한 번 불러온 가사는 이 PC에 저장해 두고 다음에는 로딩 없이 바로 보여 줘요. 가사 캐시를 비우면 함께 지워져요.')));
    wrap.appendChild(makeCaption(L('기본은 꺼짐입니다. 켜면 외국어 가사에 번역 자막이 없을 때 나무위키 문서의 가사·번역을 실시간으로 매칭해 표시해요.')));

    var gLp = makeGroup(L('가사 조회 소스'));
    gLp.appendChild(makePillLabel(L('우선 제공처')));
    gLp.appendChild(makePillSelector([['auto', L('자동')]].concat(window.Lyrics.allProviders().map(function (provider) { return [provider.id, provider.name]; })),
      prefs.lyricsPriority || 'auto', function (v) {
      prefs.lyricsPriority = v; window.Bridge.savePrefs(); window.Lyrics.clearCache(); rebuild();
    }));
    // B1A1: every source (incl. the word-synced Apple/QQ ones BitChord uses) can be turned on / off
    window.Lyrics.allProviders().forEach(function (provider) {
      if (provider.id === 'namuwiki') return;   // its own switch above
      gLp.appendChild(makeToggleRow('music', provider.name + (provider.word ? L(' · 단어 싱크') : ''), '', window.Lyrics.providerOn(provider.id), function (v) {
        lp[provider.id] = v; window.Bridge.savePrefs(); window.Lyrics.clearCache();
      }));
    });
    wrap.appendChild(gLp);

    var gLc = makeGroup('');
    gLc.appendChild(makeClickRow('trash', L('가사 캐시 비우기'), '', function () { window.Lyrics.clearCache(); window.Bridge.toast(L('지웠어요')); }));
    wrap.appendChild(gLc);
    wrap.appendChild(makeCaption(L('켜면 가사를 찾기 위해 곡 제목·아티스트·앨범·길이가 선택한 온라인 가사 소스(LRCLIB 등)로 전송돼요.')));
  }

  function fillStorage(wrap, prefs) {
    var gStg = makeGroup(L('이미지 캐시'));
    var szRow = makeSimpleRow('folder', L('크기'), '', L('계산 중…'));
    gStg.appendChild(szRow);
    var updateSz = function () {
      window.Bridge.invoke('cache.size').then(function (bytes) {
        var s = szRow.querySelector('strong'); if (s) s.textContent = formatBytes(bytes);
      }).catch(function () {});
    };
    gStg.appendChild(makeClickRow('trash', L('캐시 지우기'), '', function () {
      window.Bridge.invoke('cache.clear').then(function () { window.Lyrics.clearCache(); window.Bridge.toast(L('지웠어요')); updateSz(); });
    }));
    wrap.appendChild(gStg);
    updateSz();

    var gBk = makeGroup(L('백업 및 복원'));
    gBk.appendChild(makeClickRow('download', L('백업 파일 저장'), L('설정·목록·리캡·커버'), function () {
      exportPcBackup(prefs);
    }));
    gBk.appendChild(makeClickRow('folder', L('백업 파일에서 복원'), L('Android·PC 호환'), function () {
      importPcBackup(prefs);
    }));
    wrap.appendChild(gBk);
    wrap.appendChild(makeCaption(L('설정, 리캡 기록, 스마트·공용 플레이리스트, 직접 고른 앨범 커버를 파일 하나로 저장합니다. 로그인 정보와 보안 키는 포함되지 않으며, Android 백업 파일과 서로 호환됩니다.')));
  }

  function exportPcBackup(prefs) {
    var safePrefs = {
      lang: prefs.lang, theme: prefs.theme, style: prefs.style,
      localHome: prefs.localHome, localHomeRows: prefs.localHomeRows || '', libSort: prefs.libSort, libList: prefs.libList, homeRecap: prefs.homeRecap, homeArtists: prefs.homeArtists,
      mergeDiscs: prefs.mergeDiscs, hideDuplicates: !!prefs.hideDuplicates, resumeLong: prefs.resumeLong !== false, localMinDurSec: prefs.localMinDurSec || 0,
      gapless: prefs.gapless, crossfade: prefs.crossfade || 0, crossfadeKeepAlbum: prefs.crossfadeKeepAlbum, skipSilence: prefs.skipSilence === true,
      ytmAdBlock: prefs.ytmAdBlock, lyricsKeep: prefs.lyricsKeep, lyricsKoTrans: prefs.lyricsKoTrans,
      lyricsSize: Number(prefs.lyricsSize) || 100,
      lyricsPriority: prefs.lyricsPriority, glassT: prefs.glassT,
      dsp: prefs.dsp ? { replayGain: !!prefs.dsp.replayGain, crossfeed: !!prefs.dsp.crossfeed, mono: !!prefs.dsp.mono, balance: Number(prefs.dsp.balance || 0) } : {}
    };
    var songs = ((window.LocalMusic && window.LocalMusic.rawTracks) || []).map(function (t) {
      return { id: t.id, uri: t.path || '', title: t.title, artist: t.artist, dur: t.duration || 0, cover: t.customCoverFile || undefined };
    });
    Promise.all([
      window.Bridge.invoke('store.read', { name: 'recap_history', fallback: '[]' }).catch(function () { return '[]'; }),
      window.Bridge.invoke('store.read', { name: 'smart_playlists', fallback: '[]' }).catch(function () { return '[]'; }),
      window.Bridge.invoke('store.read', { name: 'unified_playlists', fallback: '[]' }).catch(function () { return '[]'; }),
      window.Lyrics.exportOwn()
    ]).then(function (arr) {
      var recapObj = { songs: [], plays: [], pcEvents: [] };
      try {
        var parsedRecap = JSON.parse(arr[0] || '[]');
        if (Array.isArray(parsedRecap)) recapObj.pcEvents = parsedRecap;
        else if (parsedRecap && typeof parsedRecap === 'object') recapObj = parsedRecap;
      } catch (_) {}
      return window.Bridge.invoke('backup.export', {
        prefs: JSON.stringify(safePrefs), recap: JSON.stringify(recapObj), smart: arr[1], shared: arr[2], songs: JSON.stringify(songs), lyrics: arr[3]
      });
    }).then(function (res) {
      if (res && res.ok) window.Bridge.toast(L('백업을 저장했어요'));
    }).catch(function (e) { window.Bridge.toast(L('백업 저장 실패: ') + (e && e.message || L('오류'))); });
  }

  function applyBackupPrefsToPc(incoming, prefs) {
    if (!incoming || typeof incoming !== 'object') return;
    if (typeof incoming.lang === 'string') prefs.lang = incoming.lang;
    if (typeof incoming.theme === 'string') prefs.theme = incoming.theme;
    if (typeof incoming.style === 'string') prefs.style = incoming.style;
    else if (typeof incoming.player_style === 'string') prefs.style = incoming.player_style === 'google' ? 'e' : incoming.player_style;
    if (typeof incoming.libSort === 'string') prefs.libSort = incoming.libSort;
    if (typeof incoming.libList === 'boolean') prefs.libList = incoming.libList;
    if (typeof incoming.localHomeRows === 'string') prefs.localHomeRows = incoming.localHomeRows;
    else if (typeof incoming.local_home_rows === 'string') prefs.localHomeRows = incoming.local_home_rows;
    if (typeof incoming.localHome === 'string') prefs.localHome = incoming.localHome;
    else if (typeof incoming.local_home === 'string') prefs.localHome = incoming.local_home;
    if (typeof incoming.homeRecap === 'boolean') prefs.homeRecap = incoming.homeRecap;
    else if (typeof incoming.home_recap === 'boolean') prefs.homeRecap = incoming.home_recap;
    if (typeof incoming.homeArtists === 'boolean') prefs.homeArtists = incoming.homeArtists;
    else if (typeof incoming.home_artists === 'boolean') prefs.homeArtists = incoming.home_artists;
    if (typeof incoming.mergeDiscs === 'boolean') prefs.mergeDiscs = incoming.mergeDiscs;
    else if (typeof incoming.merge_discs === 'boolean') prefs.mergeDiscs = incoming.merge_discs;
    if (typeof incoming.skipSilence === 'boolean') prefs.skipSilence = incoming.skipSilence;
    else if (typeof incoming.skip_silence === 'boolean') prefs.skipSilence = incoming.skip_silence;
    if (typeof incoming.resumeLong === 'boolean') prefs.resumeLong = incoming.resumeLong;
    else if (typeof incoming.resume_long === 'boolean') prefs.resumeLong = incoming.resume_long;
    if (typeof incoming.hideDuplicates === 'boolean') prefs.hideDuplicates = incoming.hideDuplicates;
    else if (typeof incoming.hide_duplicates === 'boolean') prefs.hideDuplicates = incoming.hide_duplicates;
    if (typeof incoming.gapless === 'boolean') prefs.gapless = incoming.gapless;
    if (typeof incoming.crossfade === 'number') prefs.crossfade = incoming.crossfade;
    else if (typeof incoming.crossfade_s === 'number') prefs.crossfade = incoming.crossfade_s;
    if (typeof incoming.crossfadeKeepAlbum === 'boolean') prefs.crossfadeKeepAlbum = incoming.crossfadeKeepAlbum;
    else if (typeof incoming.crossfade_keep_album === 'boolean') prefs.crossfadeKeepAlbum = incoming.crossfade_keep_album;
    if (typeof incoming.ytmAdBlock === 'boolean') prefs.ytmAdBlock = incoming.ytmAdBlock;
    else if (typeof incoming.ytm_adblock === 'boolean') prefs.ytmAdBlock = incoming.ytm_adblock;
    if (typeof incoming.lyricsKeep === 'boolean') prefs.lyricsKeep = incoming.lyricsKeep;
    else if (typeof incoming.lyrics_keep === 'boolean') prefs.lyricsKeep = incoming.lyrics_keep;
    if (typeof incoming.lyricsKoTrans === 'boolean') prefs.lyricsKoTrans = incoming.lyricsKoTrans;
    else if (typeof incoming.lyrics_ko_trans === 'boolean') prefs.lyricsKoTrans = incoming.lyrics_ko_trans;
    var size = typeof incoming.lyricsSize === 'number' ? incoming.lyricsSize : incoming.lyrics_size;
    if (typeof size === 'number') prefs.lyricsSize = Math.max(60, Math.min(200, size));
    if (typeof incoming.lyricsPriority === 'string') prefs.lyricsPriority = incoming.lyricsPriority;
    else if (typeof incoming.lyrics_priority === 'string') prefs.lyricsPriority = incoming.lyrics_priority;
    if (typeof incoming.localMinDurSec === 'number') prefs.localMinDurSec = Math.max(0, incoming.localMinDurSec);
    else if (typeof incoming.local_min_dur_s === 'number') prefs.localMinDurSec = Math.max(0, incoming.local_min_dur_s);
    if (typeof incoming.glassT === 'number') prefs.glassT = incoming.glassT;
    else if (typeof incoming.glass_t === 'number') prefs.glassT = incoming.glass_t;
    prefs.dsp = prefs.dsp || {};
    if (incoming.dsp && typeof incoming.dsp === 'object') {
      if (typeof incoming.dsp.replayGain === 'boolean') prefs.dsp.replayGain = incoming.dsp.replayGain;
      if (typeof incoming.dsp.crossfeed === 'boolean') prefs.dsp.crossfeed = incoming.dsp.crossfeed;
      if (typeof incoming.dsp.mono === 'boolean') prefs.dsp.mono = incoming.dsp.mono;
      if (typeof incoming.dsp.balance === 'number') prefs.dsp.balance = incoming.dsp.balance;
    }
    if (typeof incoming.bp_replaygain === 'boolean') prefs.dsp.replayGain = incoming.bp_replaygain;
    if (typeof incoming.bp_crossfeed === 'boolean') prefs.dsp.crossfeed = incoming.bp_crossfeed;
    if (typeof incoming.bp_mono === 'boolean') prefs.dsp.mono = incoming.bp_mono;
    if (typeof incoming.bp_balance === 'number') prefs.dsp.balance = incoming.bp_balance;
    window.Bridge.savePrefs();
    window.Bridge.applyThemeAndAppearance();
  }

  function importPcBackup(prefs) {
    window.Bridge.invoke('backup.import').then(function (res) {
      if (!res || res.canceled) return;
      if (!res.ok) { window.Bridge.toast(L('이 파일은 복원하지 못했어요')); return; }
      applyBackupPrefsToPc(res.prefs, prefs);
      var jobs = [];
      var parsed = function (text) { try { return JSON.parse(text); } catch (_) { return null; } };
      if (res.recap) jobs.push(window.Recap.mergeBackup(parsed(res.recap)).catch(function () {}));
      if (res.smart) {
        jobs.push(window.Bridge.invoke('store.read', { name: 'smart_playlists', fallback: '[]' }).then(function (curRaw) {
          var cur = [], add = [];
          try { cur = JSON.parse(curRaw || '[]'); } catch (_) {}
          try { add = JSON.parse(res.smart || '[]'); } catch (_) {}
          if (!Array.isArray(cur)) cur = [];
          if (Array.isArray(add)) {
            var seen = new Set(cur.map(function (x) { return x && x.id; }));
            add.forEach(function (p) { if (p && p.id && !seen.has(p.id)) { cur.push(p); seen.add(p.id); } });
            return window.Bridge.invoke('store.write', { name: 'smart_playlists', data: JSON.stringify(cur) }).then(function () {
              if (window.Smart && window.Smart.load) window.Smart.load();
            });
          }
        }).catch(function () {}));
      }
      if (res.lyrics) jobs.push(window.Lyrics.mergeOwn(res.lyrics));
      if (res.shared) jobs.push(window.Unified.mergeBackup(parsed(res.shared)));
      jobs.push(window.LocalMusic.restoreCovers(res.songs, res.covers ? res.coverDir : ''));
      Promise.all(jobs).then(function () {
        window.Bridge.savePrefs();
        window.LocalMusic.rebuildIndexes();
        window.Bridge.emit('local.updated');
        var missing = 0;
        var lib = (window.LocalMusic && window.LocalMusic.rawTracks) || [];
        if (Array.isArray(res.songs)) {
          res.songs.forEach(function (s) {
            if (!s || !s.title) return;
            var hit = lib.some(function (t) { return t.title.toLowerCase() === String(s.title).toLowerCase() && t.artist.toLowerCase() === String(s.artist || '').toLowerCase(); });
            if (!hit) missing++;
          });
        }
        if (window.I18n.choose(prefs.lang)) { setTimeout(function () { location.reload(); }, 500); return; }   // B1D8: the texts are chosen while the page loads
        window.Bridge.toast(missing > 0 ? (L('백업을 복원했어요 (이 PC에 없는 곡 ') + Ln(missing, L('곡)'))) : L('백업을 복원했어요'));
      });
    }).catch(function (e) { window.Bridge.toast(L('백업 복원 실패: ') + (e && e.message || L('오류'))); });
  }

  function fillAbout(wrap, prefs) {
    var curVer = (window.Bridge.info && window.Bridge.info.version) || '';
    var gAb = makeGroup('');
    gAb.appendChild(makeSimpleRow('info', L('버전'), '', curVer));
    gAb.appendChild(makeSimpleRow('music', L('음악 서비스'), '', L('Spotify · YouTube Music · 내 기기 음악')));
    gAb.appendChild(makeSimpleRow('lyrics', L('가사'), '', 'LRCLIB · NetEase · QQ · Kugou · SimpMusic · lyrics.ovh'));
    wrap.appendChild(gAb);

    var gUpd = makeGroup(L('업데이트'));
    var updRow = makeNavRow('refresh', L('업데이트 확인'), curVer, function () {
      window.AppUpdate.run(function (text) {
        var rSpan = updRow.querySelector('.oneui-row-right span');
        if (rSpan) rSpan.textContent = text;
      });
    });
    gUpd.appendChild(updRow);
    gUpd.appendChild(makeToggleRow('refresh', L('자동으로 업데이트 확인'), '', prefs.autoUpdate !== false, function (v) { prefs.autoUpdate = v; window.Bridge.savePrefs(); }));
    wrap.appendChild(gUpd);
    wrap.appendChild(makeCaption(L('새 버전이 있으면 앱 안에서 받아 확인한 뒤 바로 설치하고 다시 시작해요. 설정과 저장한 데이터는 그대로예요.')));

    wrap.appendChild(makeCaption(L('프리즘은 독립 앱이며 Spotify와 제휴 관계가 없어요. Spotify는 Spotify AB의 상표예요.')));
  }

  // ---- Exact Android Widgets.Group Row Factories ----
  function makeGroup(label) {
    var section = document.createElement('div');
    if (label) { var l = document.createElement('div'); l.className = 'set-sec-lbl'; l.textContent = label; section.appendChild(l); }
    var box = document.createElement('div'); box.className = 'oneui-group';
    section.appendChild(box);
    section.appendChild = function (c) { return box.appendChild(c); };
    return section;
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

  function makeSimpleRow(icon, title, sub, value, icoColor) {
    var row = document.createElement('div'); row.className = 'oneui-row';
    row.innerHTML = '<div class="oneui-row-left"><div class="oneui-ico-bare"' + (icoColor ? (' style="color:' + icoColor + '"') : '') + '>' + window.Icons.svg(icon) + '</div>'
      + '<div class="oneui-row-txt"><div class="oneui-row-title">' + esc(title) + '</div>' + (sub ? '<div class="oneui-row-sub">' + esc(sub) + '</div>' : '') + '</div></div>'
      + '<div class="oneui-row-right"><strong>' + esc(value) + '</strong></div>';
    return row;
  }

  function makeOptionRow(title, checked, onClick) {
    var row = document.createElement('div'); row.className = 'oneui-row no-icon is-clickable';
    row.innerHTML = '<div class="oneui-row-left"><div class="oneui-row-title">' + esc(title) + '</div></div>'
      + '<div class="oneui-row-right"><div class="oneui-opt-check">' + (checked ? window.Icons.svg('check') : '') + '</div></div>';
    row.onclick = onClick; return row;
  }

  function makeToggleRow(icon, title, sub, value, onChange, icoColor) {
    var row = document.createElement('div'); row.className = 'oneui-row';
    row.innerHTML = '<div class="oneui-row-left"><div class="oneui-ico-bare"' + (icoColor ? (' style="color:' + icoColor + '"') : '') + '>' + window.Icons.svg(icon) + '</div>'
      + '<div class="oneui-row-txt"><div class="oneui-row-title">' + esc(title) + '</div>' + (sub ? '<div class="oneui-row-sub">' + esc(sub) + '</div>' : '') + '</div></div>';
    var r = document.createElement('div'); r.className = 'oneui-row-right';
    r.appendChild(window.Glass.toggle(value, onChange));
    row.appendChild(r); return row;
  }

  function makeFullSlider(icon, title, min, max, value, fmtFn, onInput) {
    var wrap = document.createElement('div'); wrap.className = 'slider-wrap';
    var row = document.createElement('div'); row.className = 'oneui-row' + (icon ? '' : ' no-icon');
    row.style.minHeight = '44px'; row.style.paddingBottom = '2px';
    row.innerHTML = '<div class="oneui-row-left">' + (icon ? '<div class="oneui-ico-bare">' + window.Icons.svg(icon) + '</div>' : '')
      + '<div class="oneui-row-title">' + esc(title) + '</div></div>'
      + '<div class="oneui-row-right"><span class="sl-val">' + esc(fmtFn(value)) + '</span></div>';
    var slBox = document.createElement('div'); slBox.className = 'slider-block';
    var slider = document.createElement('input'); slider.type = 'range'; slider.min = min; slider.max = max; slider.value = value; slider.className = 'prism-range';
    var setFill = function (newValue) {
      var percent = Math.max(0, Math.min(100, ((newValue - min) / Math.max(1, max - min)) * 100));
      slider.style.setProperty('--pct', percent.toFixed(1) + '%');
    };
    setFill(value);
    slider.oninput = function () { var newValue = Number(slider.value); setFill(newValue); row.querySelector('.sl-val').textContent = fmtFn(newValue); onInput(newValue); };
    slBox.appendChild(slider); wrap.appendChild(row); wrap.appendChild(slBox);
    return wrap;
  }

  function makePillLabel(text) { var d = document.createElement('div'); d.className = 'pill-sub-lbl'; d.textContent = text; return d; }
  function makePillSelector(items, activeVal, onPick) {
    var row = document.createElement('div'); row.className = 'pill-scroll-row';
    items.forEach(function (item) {
      var b = document.createElement('button'); b.className = 'pill-opt' + (activeVal === item[0] ? ' is-active' : '');
      b.textContent = item[1]; b.onclick = function () { onPick(item[0]); }; row.appendChild(b);
    });
    return row;
  }

  function openTidalQualitySheet(onSaved) {
    if (!window.Tidal) return;
    window.Glass.sheet(L('스트리밍 음질'), function (body, close) {
      var current = window.Tidal.audioQuality();
      window.Tidal.AUDIO_QUALITIES.forEach(function (q) {
        var b = document.createElement('button');
        b.className = 'btn ' + (current === q ? 'btn-primary' : 'btn-soft');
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
      info.textContent = L('TIDAL 개발자 대시보드(developer.tidal.com)에 표시된 Client ID를 붙여 넣으세요. PKCE 방식이라 Client Secret은 필요 없어요.');
      var input = document.createElement('input'); input.className = 'field-input'; input.placeholder = L('Client ID 입력…'); input.value = window.Bridge.prefs.tidalClientId || '';
      var row = document.createElement('div'); row.style.display = 'flex'; row.style.justifyContent = 'flex-end'; row.style.gap = '8px'; row.style.marginTop = '14px';
      var c = document.createElement('button'); c.className = 'btn btn-soft'; c.textContent = L('취소'); c.onclick = close;
      var ok = document.createElement('button'); ok.className = 'btn btn-primary'; ok.textContent = L('저장');
      ok.onclick = function () {
        window.Bridge.prefs.tidalClientId = input.value.trim().replace(/[^A-Za-z0-9._-]/g, '');
        window.Bridge.savePrefs(); close(); if (onSaved) onSaved();
      };
      row.appendChild(c); row.appendChild(ok); body.appendChild(info); body.appendChild(input); body.appendChild(row);
    });
  }

  function openClientIdSheet(onSaved) {
    window.Glass.sheet('Spotify Client ID', function (body, close) {
      var info = document.createElement('div'); info.style.fontSize = '13px'; info.style.color = 'var(--fg-2)'; info.style.marginBottom = '12px';
      info.textContent = L('Spotify 개발자 앱에 표시된 Client ID를 붙여 넣으세요. PKCE 방식이라 Client Secret은 필요 없어요.');
      var input = document.createElement('input'); input.className = 'field-input'; input.placeholder = '0123456789abcdef…'; input.value = window.Bridge.prefs.spotifyClientId || '';
      var row = document.createElement('div'); row.style.display = 'flex'; row.style.justifyContent = 'flex-end'; row.style.gap = '8px'; row.style.marginTop = '14px';
      var c = document.createElement('button'); c.className = 'btn btn-soft'; c.textContent = L('취소'); c.onclick = close;
      var ok = document.createElement('button'); ok.className = 'btn btn-primary'; ok.textContent = L('저장');
      ok.onclick = function () {
        window.Bridge.prefs.spotifyClientId = input.value.trim().replace(/[^A-Za-z0-9]/g, '');
        window.Bridge.savePrefs(); close(); if (onSaved) onSaved();
      };
      row.appendChild(c); row.appendChild(ok); body.appendChild(info); body.appendChild(input); body.appendChild(row);
    });
  }

  function openCreateUnifiedSheet() {
    window.Glass.sheet(L('새 공용 플레이리스트'), function (body, close) {
      var input = document.createElement('input'); input.className = 'field-input'; input.placeholder = L('예: 드라이브 믹스');
      var row = document.createElement('div'); row.style.display = 'flex'; row.style.justifyContent = 'flex-end'; row.style.gap = '8px'; row.style.marginTop = '14px';
      var c = document.createElement('button'); c.className = 'btn btn-soft'; c.textContent = L('취소'); c.onclick = close;
      var ok = document.createElement('button'); ok.className = 'btn btn-primary'; ok.textContent = L('만들기');
      ok.onclick = function () { if (input.value.trim()) { var playlist = window.Unified.create(input.value.trim(), ''); close(); window.App.pushView('unified', { id: playlist.id }); } };
      row.appendChild(c); row.appendChild(ok); body.appendChild(input); body.appendChild(row);
      setTimeout(function () { input.focus(); }, 60);
    });
  }

  function openRenameUnified(playlist, container, params) {
    window.Glass.sheet(L('플레이리스트 편집'), function (body, close) {
      var input = document.createElement('input'); input.className = 'field-input'; input.value = playlist.name;
      var row = document.createElement('div'); row.style.display = 'flex'; row.style.justifyContent = 'flex-end'; row.style.gap = '8px'; row.style.marginTop = '14px';
      var c = document.createElement('button'); c.className = 'btn btn-soft'; c.textContent = L('취소'); c.onclick = close;
      var ok = document.createElement('button'); ok.className = 'btn btn-primary'; ok.textContent = L('저장');
      ok.onclick = function () { if (input.value.trim()) { window.Unified.rename(playlist.id, input.value.trim()); close(); renderUnifiedDetail(container, params); } };
      row.appendChild(c); row.appendChild(ok); body.appendChild(input); body.appendChild(row);
    });
  }

  function addLocalFolderAndScan() {
    return window.Bridge.invoke('lib.pickFolder').then(function (folder) {
      if (!folder) return;
      var list = window.Bridge.prefs.localFolders || [];
      if (list.indexOf(folder) < 0) list.push(folder);
      window.Bridge.prefs.localFolders = list;
      window.Bridge.savePrefs();
      return window.LocalMusic.scan(true).then(function (l) { window.Bridge.toast(Ln(l.length, L('곡 스캔 완료'))); });
    });
  }

  /** B1D8: songs that have more than one file: what each file is and where it is. A click plays that very file. */
  function openDuplicatesSheet() {
    var all = window.LocalMusic.duplicates;
    window.Glass.sheet(L('파일이 여러 개인 곡'), function (body) {
      body.appendChild(makeCaption(all.length ? L('제목, 아티스트, 앨범, 길이가 같은 파일이에요. 한 번만 볼 때는 맨 위 파일이 남아요. 파일은 지우지 않아요.') : L('파일이 여러 개인 곡이 없어요.')));
      all.slice(0, 200).forEach(function (files) {
        var g = makeGroup(files[0].title + ' · ' + files[0].artist);
        files.forEach(function (t) {
          var about = [t.codec, t.lossless ? t.bits + 'bit / ' + t.sampleRate / 1000 + 'kHz' : (t.bitrate > 0 ? Math.round(t.bitrate / (t.bitrate > 5000 ? 1000 : 1)) + 'kbps' : ''), t.folder];
          var row = makeSimpleRow('music', String(t.path).split(/[\\/]/).pop(), about.filter(Boolean).join(' · '), '');
          row.classList.add('is-clickable');
          row.querySelector('.oneui-row-sub').style.overflowWrap = 'anywhere';   // a long path has no spaces
          row.onclick = function () { window.Player.playQueue([t], 0, t.album); };
          g.appendChild(row);
        });
        body.appendChild(g);
      });
    });
  }

  function openExcludedFoldersSheet(prefs, rebuild) {
    var all = (window.LocalMusic.allFolders || []).slice();
    var cur = new Set(Array.isArray(prefs.localExcludedFolders) ? prefs.localExcludedFolders : []);
    cur.forEach(function (p) { if (!all.some(function (x) { return x.path === p; })) all.push({ path: p, count: 0 }); });
    window.Glass.sheet(L('제외할 폴더'), function (body, close) {
      if (!all.length) {
        body.innerHTML = L('<div class="set-caption">스캔된 음악 폴더가 없어요.</div>');
        return;
      }
      all.forEach(function (f) {
        var row = makeOptionRow(f.path + ' (' + Ln(f.count, L('곡)')), cur.has(f.path), function () {
          if (cur.has(f.path)) cur.delete(f.path); else cur.add(f.path);
          prefs.localExcludedFolders = Array.from(cur);
          window.Bridge.savePrefs();
          window.LocalMusic.rebuildIndexes();
          window.Bridge.emit('local.updated');
          close();
          openExcludedFoldersSheet(prefs, rebuild);
          if (rebuild) rebuild();
        });
        body.appendChild(row);
      });
    });
  }

  window.Pages = {
    makeTrackRow: makeTrackRow,
    renderHome: renderHome, renderExplore: renderExplore, renderLibrary: renderLibrary, renderSearch: renderSearch,
    renderRecent: renderRecent, renderLikedView: renderLikedView, renderArtistsSplit: renderArtistsSplit, renderAlbumsView: renderAlbumsView,
    renderFoldersView: renderFoldersView, renderFolderDetail: renderFolderDetail,
    renderSongsTable: renderSongsTable, renderPlaylistsGrid: renderPlaylistsGrid, openSortMenu: openSortMenu,
    renderAlbumDetail: renderAlbumDetail, renderPlaylistDetail: renderPlaylistDetail,
    renderUnifiedDetail: renderUnifiedDetail, renderArtistDetail: renderArtistDetail,
    attachCardMenu: attachCardMenu, renderRecap: renderRecap, renderHistory: renderHistory, renderSettings: renderSettings, renderSettingsSub: renderSettingsSub,
    openCreateUnifiedSheet: openCreateUnifiedSheet
  };
})();
