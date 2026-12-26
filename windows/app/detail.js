/* ==========================================================================
   Prism PC album / playlist screen (detail.js)
   One screen for every source, the counterpart of Android's DetailPanel: large cover, centred title, artist and a
   one-line summary, shuffle - play - add, then the songs. The page takes a light (or dark) wash of the cover's colour.
   The header is there at once; songs appear as they load, and long lists are filled in small steps.
   ========================================================================== */
(function () {
  'use strict';

  var FIRST_ROWS = 40, STEP_ROWS = 80, LONG_LIST = 200;
  var SORTS = [['none', L('기본 순서')], ['title', L('제목')], ['artist', L('아티스트')], ['album', L('앨범')], ['duration', L('길이')], ['added', L('추가한 날')]];
  var SORTS_KEPT = 'prism_list_sort_v1', MAX_KEPT = 200;
  var openPage = null;

  function esc(s) { return window.Bridge.escapeHtml(s == null ? '' : String(s)); }
  function icon(name) { return window.Icons.svg(name); }

  function lengthText(totalMs) {
    var minutes = Math.floor(totalMs / 60000);
    if (minutes < 1) return '';
    return minutes < 60 ? minutes + L('분') : Math.floor(minutes / 60) + L('시간 ') + (minutes % 60) + L('분');
  }

  // ---------------------------------------------------------------- colour of the page
  function rgbToHsv(r, g, b) {
    var max = Math.max(r, g, b), min = Math.min(r, g, b), d = max - min, h = 0;
    if (d) h = max === r ? ((g - b) / d + 6) % 6 : (max === g ? (b - r) / d + 2 : (r - g) / d + 4);
    return [h * 60, max ? d / max : 0, max / 255];
  }

  /** The most colourful of sixteen spots of the cover, or null when the picture may not be read. */
  function vividColour(img) {
    try {
      var c = document.createElement('canvas');
      c.width = c.height = 4;
      var g = c.getContext('2d');
      g.drawImage(img, 0, 0, 4, 4);
      var px = g.getImageData(0, 0, 4, 4).data, best = null, bestSat = -1;
      for (var i = 0; i < px.length; i += 4) {
        var sat = rgbToHsv(px[i], px[i + 1], px[i + 2])[1];
        if (sat > bestSat) { bestSat = sat; best = [px[i], px[i + 1], px[i + 2]]; }
      }
      return best;
    } catch (_) { return null; }
  }

  function applyWash(rgb) {
    var main = document.getElementById('main-col');
    if (!main || !rgb || document.documentElement.dataset.e === '1') return;
    var hsv = rgbToHsv(rgb[0], rgb[1], rgb[2]);
    var css = 'rgb(' + rgb.join(',') + ')';
    var grey = hsv[1] < 0.12;
    main.style.setProperty('--wash-light', 'color-mix(in srgb, ' + css + ' 16%, #fff)');
    main.style.setProperty('--wash-dark', 'color-mix(in srgb, ' + css + ' 24%, #000)');
    main.style.setProperty('--tone-light', 'hsl(' + hsv[0] + ' ' + (grey ? 4 : 52) + '% 28%)');
    main.style.setProperty('--tone-dark', 'hsl(' + hsv[0] + ' ' + (grey ? 4 : 46) + '% 76%)');
    main.classList.add('is-washed');
  }

  function clearWash() {
    openPage = null;
    var main = document.getElementById('main-col');
    if (main) main.classList.remove('is-washed');
  }

  // ---------------------------------------------------------------- order of a list, remembered for each list
  function keptSorts() {
    try { var m = JSON.parse(localStorage.getItem(SORTS_KEPT) || '{}'); return m && typeof m === 'object' ? m : {}; } catch (_) { return {}; }
  }

  /** What names this list between visits; '' for lists without an address. */
  function listKey(spec) {
    if (spec.sortKey) return spec.sortKey;
    var nav = spec.ctxNav, p = nav && nav.params;
    var album = p && (p.item || p.albumObj);
    var id = p && (p.rawId || p.id || (album && (album.id || album.coverKey)));
    return id ? nav.view + ':' + (p.source || '') + ':' + id : '';
  }

  function keepSort(key, sort, reversed) {
    if (!key) return;
    var m = keptSorts();
    delete m[key];
    if (sort !== 'none' || reversed) m[key] = (reversed ? '-' : '') + sort;
    var keys = Object.keys(m);
    keys.slice(0, Math.max(0, keys.length - MAX_KEPT)).forEach(function (k) { delete m[k]; });
    try { localStorage.setItem(SORTS_KEPT, JSON.stringify(m)); } catch (_) {}
  }

  // ---------------------------------------------------------------- page
  /**
   * spec: kind, title, sub, art, numbered, showSource, ctxLabel, ctxNav, onSub(), onMore(anchor, track, index),
   *       addIcon, onAdd(anchor), moreMenu() -> Glass.menu entries
   */
  function Page(container, spec) {
    this.spec = spec;
    this.container = container;
    this.tracks = [];
    this.shown = [];
    var kept = String(keptSorts()[listKey(spec)] || 'none');
    this.reversed = kept.charAt(0) === '-';
    this.sort = kept.replace('-', '');
    if (!SORTS.some(function (s) { return s[0] === kept.replace('-', ''); })) this.sort = 'none';
    this.filter = '';
    this.built = 0;
    this.run = 0;
    this.build();
    openPage = this;
  }

  Page.prototype.build = function () {
    var spec = this.spec, page = this;
    this.container.innerHTML = '<div class="dt-page page-enter">'
      + '<div class="dt-tools pg-surface">'
      + L('<button data-act="search" title="이 목록에서 찾기">') + icon('search') + '</button>'
      + L('<button data-act="sort" title="정렬">') + icon('sortLines') + '</button>'
      + L('<button data-act="more" title="더 보기">') + icon('more') + '</button></div>'
      + '<div class="dt-fold"><div class="dt-hero"><div class="dt-art"></div><h1 class="dt-title"></h1>'
      + '<button class="dt-sub"></button><div class="dt-meta"></div>'
      + L('<div class="dt-buttons"><button class="dt-round" data-act="shuffle" title="셔플">') + icon('shuffle') + '</button>'
      + '<button class="dt-play" data-act="play">' + icon('play') + L('<span>재생</span></button>')
      + '<button class="dt-round" data-act="add" title="' + esc(spec.addTitle || L('공용 플레이리스트에 추가')) + '">' + icon(spec.addIcon || 'plus') + '</button></div></div></div>'
      + L('<div class="dt-find"><input class="dt-search" placeholder="이 목록에서 찾기" spellcheck="false" tabindex="-1"></div>')
      + '<div class="dt-list"></div></div>';
    this.root = this.container.firstChild;
    this.list = this.root.querySelector('.dt-list');
    this.search = this.root.querySelector('.dt-search');
    this.root.querySelectorAll('[data-act]').forEach(function (b) {
      b.onclick = function () { page.act(b.dataset.act, b); };
    });
    this.root.querySelector('.dt-sub').onclick = function () { if (spec.onSub) spec.onSub(); };
    this.list.addEventListener('click', function (e) { page.pickClick(e); }, true);
    this.search.oninput = function () { page.filter = page.search.value.trim().toLowerCase(); page.arrange(); };
    this.setHeader(spec);
    this.showSkeleton();
  };

  Page.prototype.alive = function () { return document.body.contains(this.root); };

  Page.prototype.act = function (name, button) {
    var page = this;
    if (name === 'play') this.play(0, false);
    else if (name === 'shuffle') this.play(-1, true);
    else if (name === 'sort') this.openSort(button);
    else if (name === 'search') this.toggleSearch();
    else if (name === 'more') {
      var entries = this.queueEntries().concat(this.tracks.length && !this.picked ? [{ icon: 'check', label: L('곡 선택'), onClick: function () { page.startPicking(); } }] : [])
        .concat(this.spec.moreMenu ? this.spec.moreMenu() : []);
      if (entries.length) window.Glass.menu(button, entries);
      else window.Bridge.toast(L('아직 곡이 없어요'));
    }
    else if (this.spec.onAdd) this.spec.onAdd(button);
    else if (this.tracks.length) window.Unified.openAddSheet(this.tracks);
  };

  Page.prototype.setHeader = function (info) {
    if (info.title) this.root.querySelector('.dt-title').textContent = info.title;
    var sub = this.root.querySelector('.dt-sub');
    if (info.sub) sub.textContent = info.sub;
    sub.classList.toggle('is-hidden', !sub.textContent);
    sub.classList.toggle('is-link', !!this.spec.onSub);
    if (info.art) this.setArt(info.art);
    else if (!this.art) this.root.querySelector('.dt-art').innerHTML = '<div class="m-art-ph">' + icon(this.spec.phIcon || 'music') + '</div>';
    this.syncMeta();
  };

  Page.prototype.setArt = function (url) {
    if (url === this.art) return;
    this.art = url;
    var page = this, box = this.root.querySelector('.dt-art');
    var shown = new Image();
    shown.decoding = 'async';
    shown.onload = function () { if (page.art === url) { box.innerHTML = ''; box.appendChild(shown); } };
    shown.src = url;
    var probe = new Image();   // a second request with CORS: servers that refuse it still show their picture above
    probe.crossOrigin = 'anonymous';
    probe.onload = function () { if (page.art === url && openPage === page && page.alive()) applyWash(vividColour(probe)); };
    probe.src = url;
  };

  Page.prototype.syncMeta = function () {
    var total = this.tracks.reduce(function (sum, track) { return sum + Number(track.duration || 0); }, 0);
    var parts = [this.spec.kind, this.tracks.length ? Ln(this.tracks.length, L('곡')) : '', lengthText(total)];
    this.root.querySelector('.dt-meta').textContent = parts.filter(Boolean).join(' · ');
  };

  // ---------------------------------------------------------------- songs
  Page.prototype.showSkeleton = function () {
    var row = '<div class="dt-skel"><i></i><div><b></b><b></b></div></div>';
    this.list.innerHTML = row + row + row + row + row + row;
  };

  /** Everything loaded so far; called again whenever another page of the list arrived. */
  Page.prototype.setTracks = function (tracks, finished) {
    if (!this.alive()) return;
    var longer = this.built > 0 && this.natural() && tracks.length >= this.tracks.length;
    this.tracks = tracks.slice();
    this.places = new Map(tracks.map(function (t, i) { return [t, i + 1]; }));
    if (this.picked) { this.picked = new Set(tracks.filter(this.picked.has, this.picked)); this.syncPicked(); }
    this.syncMeta();
    if (!tracks.length) {
      if (finished) this.list.innerHTML = L('<div class="dt-empty">표시할 곡이 없어요.</div>');
      return;
    }
    if (longer) { this.shown = this.tracks; this.fill(++this.run); }
    else this.arrange();
  };

  /** Says so when the service sent fewer songs than it counts ({told, got}). */
  Page.prototype.tellHidden = function (hidden) {
    var old = this.root.querySelector('.dt-hidden');
    if (old) old.remove();
    if (!hidden) return;
    if (!this.tracks.length) this.list.innerHTML = '';
    var note = document.createElement('div');
    note.className = 'dt-empty dt-hidden';
    note.textContent = L('YouTube Music이 {0}곡 중 {1}곡만 보냈어요. 지금 계정이나 지역에서 재생할 수 없는 곡은 YouTube Music이 숨겨요.')
      .replace('{0}', hidden.told).replace('{1}', hidden.got);
    this.list.parentNode.insertBefore(note, this.list);
  };

  Page.prototype.natural = function () { return this.sort === 'none' && !this.reversed && !this.filter; };

  Page.prototype.arrange = function () {
    if (!this.tracks.length) return;
    this.shown = this.natural() ? this.tracks : this.arranged(this.filter);
    this.lastPick = -1;
    this.dropWindow();
    this.list.innerHTML = '';
    this.built = 0;
    if (!this.shown.length) { this.run++; this.list.innerHTML = L('<div class="dt-empty">일치하는 곡이 없어요.</div>'); return; }
    this.fill(++this.run);
  };

  Page.prototype.arranged = function (want) {
    var search = want && window.searchText(want);
    var key = this.sort;
    var out = this.tracks.filter(function (track) { return !search || search.matches([track.title, track.artist, track.album]); });
    if (key === 'duration') out.sort(function (a, b) { return (a.duration || 0) - (b.duration || 0); });
    else if (key === 'added') out.sort(function (a, b) { return (b.added || 0) - (a.added || 0); });
    else if (key !== 'none') out.sort(function (a, b) { return String(a[key] || '').localeCompare(String(b[key] || '')); });
    return this.reversed ? out.reverse() : out;
  };

  /** Adds the missing rows: a screenful now, the rest while the app is idle. */
  Page.prototype.fill = function (run) {
    if (run !== this.run || !this.alive()) return;
    if (this.windowed()) { this.fillWindow(); return; }
    if (!this.built) this.list.innerHTML = '';
    var end = Math.min(this.shown.length, this.built + (this.built ? STEP_ROWS : FIRST_ROWS));
    var frag = document.createDocumentFragment();
    for (; this.built < end; this.built++) {
      var heading = this.spec.headingOf && this.natural() ? this.spec.headingOf(this.shown, this.built) : '';
      if (heading) {
        var h = document.createElement('h3');
        h.className = 'dt-disc';
        h.textContent = heading;
        frag.appendChild(h);
      }
      frag.appendChild(this.row(this.built));
    }
    this.list.appendChild(frag);
    if (end >= this.shown.length) return;
    var page = this;
    window.requestIdleCallback(function () { page.fill(run); }, { timeout: 400 });
  };

  /** B1E8: a long list only has the rows around the visible part; disc headings would break its even heights. */
  Page.prototype.windowed = function () {
    if (this.shown.length <= LONG_LIST) return false;
    var spec = this.spec, shown = this.shown;
    return !(spec.headingOf && this.natural() && shown.some(function (t, i) { return spec.headingOf(shown, i); }));
  };

  Page.prototype.fillWindow = function () {
    this.built = this.shown.length;
    if (this.rows) { this.rows.grow(this.shown.length); return; }
    var stage = document.getElementById('stage'), top = stage.scrollTop, page = this;
    this.list.innerHTML = '';
    this.list.classList.add('is-windowed');
    this.rows = new window.RowWindow({
      scroller: stage, box: this.list, count: this.shown.length, height: 64, scrollTo: top,
      make: function (i) { return page.row(i); }
    });
  };

  Page.prototype.dropWindow = function () {
    if (!this.rows) return;
    this.rows.stop();
    this.rows = null;
    this.list.classList.remove('is-windowed');
  };

  Page.prototype.row = function (position) {
    var page = this, spec = this.spec, track = this.shown[position];
    var row = window.Pages.makeTrackRow(track, position, function () { return page.shown; }, spec.ctxLabel || spec.title, {
      numbered: spec.numbered, number: track.trackNo || this.places.get(track), noArt: spec.numbered, showSource: spec.showSource, ctxNav: spec.ctxNav,
      onMore: spec.onMore ? function (anchor, t) { spec.onMore(anchor, t, page.tracks.indexOf(track)); } : null
    });
    row.pickIndex = position;
    if (this.picked) row.classList.toggle('is-picked', this.picked.has(track));
    return row;
  };

  // ---------------------------------------------------------------- B1D3: several songs at once
  Page.prototype.startPicking = function () {
    var page = this;
    this.picked = new Set();
    this.lastPick = -1;
    this.root.classList.add('is-picking');
    var bar = this.pickBar = document.createElement('div');
    bar.className = 'dt-pick pg-surface';
    bar.setAttribute('data-pg-refract', '');
    bar.innerHTML = L('<button data-pick="end" title="선택 끝내기">') + icon('close') + '</button><span></span>'
      + L('<button class="dt-pick-all" data-pick="all">전체</button><button data-pick="more" title="고른 곡으로 할 일">') + icon('more') + '</button>';
    bar.onclick = function (e) {
      var b = e.target.closest('[data-pick]');
      if (!b) return;
      if (b.dataset.pick === 'end') page.endPicking();
      else if (b.dataset.pick === 'all') page.pickAll();
      else page.openPicked(b);
    };
    this.root.appendChild(bar);
    window.Glass.attachSurface(bar);
    this.syncPicked();
  };

  Page.prototype.endPicking = function () {
    if (!this.picked) return;
    this.picked = null;
    this.pickBar.remove();
    this.root.classList.remove('is-picking');
    this.list.querySelectorAll('.is-picked').forEach(function (r) { r.classList.remove('is-picked'); });
  };

  Page.prototype.syncPicked = function () {
    var page = this;
    this.pickBar.querySelector('span').textContent = Ln(this.picked.size, L('곡'));
    this.list.querySelectorAll('.t-row').forEach(function (r) { r.classList.toggle('is-picked', page.picked.has(page.shown[r.pickIndex])); });
  };

  /** While choosing, a click on a song marks it instead of playing it; Shift marks everything since the last one. */
  Page.prototype.pickClick = function (e) {
    var row = this.picked && e.target.closest('.t-row');
    if (!row) return;
    e.stopPropagation();
    e.preventDefault();
    var at = row.pickIndex, picked = this.picked, track = this.shown[at];
    if (e.shiftKey && this.lastPick >= 0) {
      for (var i = Math.min(at, this.lastPick); i <= Math.max(at, this.lastPick); i++) if (this.shown[i]) picked.add(this.shown[i]);
    } else if (!picked.delete(track)) picked.add(track);
    this.lastPick = at;
    this.syncPicked();
  };

  /** Every song on screen (what a search found); once more lets go of them. */
  Page.prototype.pickAll = function () {
    var picked = this.picked, all = this.shown.every(function (t) { return picked.has(t); });
    this.shown.forEach(function (t) { if (all) picked.delete(t); else picked.add(t); });
    this.syncPicked();
  };

  Page.prototype.openPicked = function (button) {
    var page = this, picked = this.picked, label = this.spec.ctxLabel || this.spec.title;
    // in the order of the list, also the songs a search hides right now
    var songs = this.arranged('').filter(function (t) { return picked.has(t); });
    if (!songs.length) { window.Bridge.toast(L('먼저 곡을 골라 주세요')); return; }
    var then = function (work) { return function () { page.endPicking(); work(); }; };
    var entries = [
      { icon: 'queue', label: L('다음에 재생'), onClick: then(function () { window.Player.playNext(songs, label); }) },
      { icon: 'list', label: L('대기열 끝에 추가'), onClick: then(function () { window.Player.addToQueue(songs, label); }) },
      { icon: 'plus', label: L('공용 플레이리스트에 추가'), onClick: then(function () { window.Unified.openAddSheet(songs); }) }
    ];
    if (this.spec.onRemove) entries.push({ icon: 'trash', label: L('플레이리스트에서 삭제'), danger: true, onClick: then(function () { page.spec.onRemove(songs); }) });
    window.Glass.menu(button, entries, { pill: this.pickBar });
  };

  // B1C7: the whole list joins the queue, in the order on screen
  Page.prototype.queueEntries = function () {
    var list = this.shown.length ? this.shown : this.tracks, label = this.spec.ctxLabel || this.spec.title;
    if (!list.length) return [];
    return [
      { icon: 'queue', label: L('다음에 재생'), onClick: function () { window.Player.playNext(list, label); } },
      { icon: 'list', label: L('대기열 끝에 추가'), onClick: function () { window.Player.addToQueue(list, label); } }
    ];
  };

  Page.prototype.play = function (index, shuffle) {
    var list = this.shown.length ? this.shown : this.tracks;
    if (!list.length) return;
    if (shuffle) { window.Bridge.prefs.shuffle = true; index = Math.floor(Math.random() * list.length); }
    window.Player.playQueue(list, index, this.spec.ctxLabel || this.spec.title, this.spec.ctxNav);
  };

  // ---------------------------------------------------------------- sort and search
  Page.prototype.openSort = function (button) {
    var page = this;
    var tracks = this.tracks;
    var differ = function (key) { return tracks.some(function (t) { return t[key] && t[key] !== tracks[0][key]; }); };
    window.Glass.menu(button, SORTS.filter(function (s) {
      return s[0] === page.sort || (s[0] !== 'album' && s[0] !== 'added') || differ(s[0]);
    }).map(function (s) {
      var on = page.sort === s[0];
      return {
        icon: on ? 'check' : '', label: s[1] + (on ? (page.reversed ? L(' · 거꾸로') : L(' · 한 번 더 누르면 거꾸로')) : ''),
        onClick: function () {
          page.reversed = on && !page.reversed;
          page.sort = s[0];
          keepSort(listKey(page.spec), page.sort, page.reversed);
          page.arrange();
        }
      };
    }));
  };

  Page.prototype.toggleSearch = function () {
    // B1B8: cover, title and buttons fold away and the field takes their place
    var open = this.root.classList.toggle('is-searching');
    this.root.querySelector('.dt-fold').inert = open;
    this.search.tabIndex = open ? 0 : -1;
    this.root.querySelector('[data-act="search"]').innerHTML = icon(open ? 'close' : 'search');
    if (open) { this.search.focus({ preventScroll: true }); document.getElementById('stage').scrollTo({ top: 0, behavior: 'smooth' }); return; }
    this.search.value = '';
    this.search.blur();
    if (this.filter) { this.filter = ''; this.arrange(); }
  };

  window.Detail = {
    open: function (container, spec) { return new Page(container, spec); },
    clearWash: clearWash,
    /** Going back leaves the choosing of songs or the search inside a list first; false when there is none to leave. */
    closeSearch: function () {
      if (openPage && openPage.alive() && openPage.picked) { openPage.endPicking(); return true; }
      if (!openPage || !openPage.alive() || !openPage.root.classList.contains('is-searching')) return false;
      openPage.toggleSearch();
      return true;
    },
    /** B1B4: washes the page in this picture's colour while {@code stillWanted()} says so (home showcase). */
    washFrom: function (url, stillWanted) {
      if (!url) return;
      var probe = new Image();
      probe.crossOrigin = 'anonymous';
      probe.onload = function () { if (!stillWanted || stillWanted()) applyWash(vividColour(probe)); };
      probe.src = url;
    }
  };
})();
