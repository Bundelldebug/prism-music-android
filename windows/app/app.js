/* Prism Music PC 9.5 A1A3 — macOS 26 Tahoe Desktop Application Shell */
(function () {
  var TAB_TITLES = {
    recent: '최근 추가된 항목',
    artists: '아티스트',
    albums: '앨범',
    songs: '노래',
    liked: '좋아요 표시한 곡',
    playlists: '모든 플레이리스트',
    home: '홈',
    explore: '탐색',
    search: '검색',
    recap: '리캡',
    settings: '설정'
  };

  var SEARCH_PLACEHOLDERS = {
    recent: '최근 추가된 항목에서 찾기',
    artists: '아티스트에서 찾기',
    albums: '앨범에서 찾기',
    songs: '노래에서 찾기',
    liked: '좋아요 표시한 곡에서 찾기',
    playlists: '플레이리스트에서 찾기',
    home: '검색',
    explore: '검색',
    search: '아티스트, 곡, 앨범, 가사 검색…',
    recap: '리캡',
    settings: '검색'
  };

  var currentTab = 'recent';
  var viewStack = [];
  var filterQuery = '';
  var searchQuery = '';
  var sidebarCollapsed = false;
  var libCollapsed = false;
  var plCollapsed = false;
  var searchTimer = 0;
  var sourceDataCache = { spotify: null, ytm: null, tidal: null };
  var ytmAccountCache = null;
  try {
    var savedYtmAcc = localStorage.getItem('prism_ytm_account');
    if (savedYtmAcc) ytmAccountCache = JSON.parse(savedYtmAcc);
  } catch (_) {}
  var navHistory = [];
  var navCursor = -1;
  var lastNavEvtTs = 0;

  function $(id) { return document.getElementById(id); }

  function initChromeIcons() {
    if ($('sb-prism-mark')) $('sb-prism-mark').innerHTML = window.Icons.svg('prism');
    if ($('btn-sb-close')) $('btn-sb-close').innerHTML = window.Icons.svg('sidebar');
    if ($('btn-open-sidebar')) $('btn-open-sidebar').innerHTML = window.Icons.svg('sidebar');
    if ($('btn-nav-back')) $('btn-nav-back').innerHTML = window.Icons.svg('chevronLeft');
    if ($('btn-nav-fwd')) $('btn-nav-fwd').innerHTML = window.Icons.svg('chevronRight');
    if ($('btn-sort-filter')) $('btn-sort-filter').innerHTML = window.Icons.svg('filterSort');
    if ($('btn-search-icon')) $('btn-search-icon').innerHTML = window.Icons.svg('search');
    if ($('btn-search-clear')) $('btn-search-clear').innerHTML = window.Icons.svg('close');
    if ($('btn-sb-settings')) $('btn-sb-settings').innerHTML = window.Icons.svg('settings');
    if ($('btn-hdr-account')) $('btn-hdr-account').innerHTML = window.Icons.svg('more');
    if ($('btn-win-min')) $('btn-win-min').innerHTML = window.Icons.svg('winMin');
    if ($('btn-win-max')) $('btn-win-max').innerHTML = window.Icons.svg(window.Bridge && window.Bridge.info && window.Bridge.info.maximized ? 'winRestore' : 'winMax');
    if ($('btn-win-close')) $('btn-win-close').innerHTML = window.Icons.svg('winClose');
    if ($('sb-lib-chev')) $('sb-lib-chev').innerHTML = window.Icons.svg('chevronDown');
    if ($('sb-pl-chev')) $('sb-pl-chev').innerHTML = window.Icons.svg('chevronDown');
    updateSourceBtnIcon();
    updateProfileBar();
  }

  function updateSourceBtnIcon() {
    var b = $('btn-hdr-source');
    if (!b) return;
    var s = window.Bridge.prefs.source || 'local';
    var ico = s === 'spotify' ? 'spotify' : (s === 'ytm' ? 'ytm' : (s === 'tidal' ? 'tidal' : 'note'));
    var names = { spotify: 'Spotify', ytm: 'YouTube Music', tidal: 'TIDAL', local: '기기 음악' };
    b.innerHTML = window.Icons.svg(ico);
    b.title = '음악 소스 · ' + (names[s] || '기기 음악');
  }

  function updateProfileBar() {
    var av = $('sb-profile-av');
    var nm = $('sb-profile-name');
    var sub = $('sb-profile-sub');
    if (!av || !nm || !sub) return;
    var sp = window.Spotify && window.Spotify.isConnected() ? window.Spotify.profile : null;
    var ytmOn = window.YouTubeMusic && window.YouTubeMusic.isSignedIn();
    var tidalOn = window.Tidal && window.Tidal.isConnected();
    var s = window.Bridge.prefs.source || 'local';

    var name = '프리즘 계정';
    var subTxt = s === 'spotify' ? 'Spotify' : (s === 'ytm' ? 'YouTube Music' : (s === 'tidal' ? 'TIDAL' : '내 기기 음악'));
    var img = '';

    if (s === 'spotify' && sp) {
      name = sp.display_name || 'Spotify';
      subTxt = 'Spotify 연결됨';
      img = (sp.images && sp.images[0] && sp.images[0].url) || '';
    } else if (s === 'ytm' && ytmOn) {
      name = (ytmAccountCache && ytmAccountCache.name) || 'YouTube Music';
      subTxt = (ytmAccountCache && ytmAccountCache.handle) || 'Google 계정 동기화됨';
      img = (ytmAccountCache && ytmAccountCache.avatar) || '';
    } else if (s === 'tidal' && tidalOn) {
      name = (window.Tidal.profile && window.Tidal.profile.name) || 'TIDAL';
      subTxt = 'TIDAL 연결됨';
    } else if (sp) {
      name = sp.display_name || 'Spotify';
      subTxt = '로컬 + 스트리밍';
      img = (sp.images && sp.images[0] && sp.images[0].url) || '';
    } else if (ytmOn) {
      name = (ytmAccountCache && ytmAccountCache.name) || 'YouTube Music';
      subTxt = '로컬 + YouTube Music';
      img = (ytmAccountCache && ytmAccountCache.avatar) || '';
    } else {
      var cnt = window.LocalMusic && window.LocalMusic.tracks ? window.LocalMusic.tracks.length : 0;
      subTxt = cnt ? ('내 기기 음악 · ' + cnt + '곡') : '소스 연결 및 환경설정';
    }

    nm.textContent = name;
    sub.textContent = subTxt;
    if (img) {
      av.innerHTML = '<img src="' + window.Bridge.escapeHtml(img) + '" alt="">';
    } else {
      av.innerHTML = window.Icons.svg('profile');
    }
  }

  function syncYtmAccountIfNeeded() {
    if (!window.YouTubeMusic || !window.YouTubeMusic.isSignedIn()) {
      ytmAccountCache = null;
      try { localStorage.removeItem('prism_ytm_account'); } catch (_) {}
      return;
    }
    if (ytmAccountCache && (ytmAccountCache.handle || ytmAccountCache.name)) return;
    window.YouTubeMusic.getAccountInfo().then(function (info) {
      if (info && (info.name || info.handle)) {
        ytmAccountCache = info;
        try { localStorage.setItem('prism_ytm_account', JSON.stringify(info)); } catch (_) {}
        updateProfileBar();
        if (window.Player && window.Player.syncOverrideConfig) window.Player.syncOverrideConfig();
      }
    }).catch(function () {});
  }

  function makeSidebarRow(icon, label, active, onclick, artUrl) {
    var b = document.createElement('button');
    b.type = 'button';
    b.className = 'sb-item' + (active ? ' is-active' : '');
    var lead = '';
    if (artUrl) {
      lead = '<span class="sb-pl-thumb"><img src="' + window.Bridge.escapeHtml(artUrl) + '"></span>';
    } else if (icon) {
      lead = window.Icons.svg(icon);
    } else {
      lead = '<span class="sb-pl-thumb">' + window.Icons.svg('music') + '</span>';
    }
    b.innerHTML = lead + '<span class="sb-item-lbl">' + window.Bridge.escapeHtml(label) + '</span>';
    b.onclick = function () {
      var appEl = $('app');
      if (window.innerWidth <= 780 && appEl) appEl.classList.remove('sidebar-mobile-open');
      if (onclick) onclick();
    };
    return b;
  }

  function renderSidebar() {
    var topHost = $('sb-nav-top');
    var libHost = $('sb-nav-library');
    var plHost = $('sb-nav-playlists');
    var cur = currentView();
    var topRoute = cur ? cur.view : currentTab;

    if (topHost) {
      topHost.innerHTML = '';
      [
        { k: 'search', ico: 'search', l: '검색' },
        { k: 'home', ico: 'home', l: '홈' },
        { k: 'explore', ico: 'explore', l: '탐색' }
      ].forEach(function (it) {
        topHost.appendChild(makeSidebarRow(it.ico, it.l, topRoute === it.k, function () { navigate(it.k); }));
      });
    }

    if (libHost) {
      libHost.innerHTML = '';
      libHost.classList.toggle('is-closed', libCollapsed);
      if ($('sb-lib-chev')) $('sb-lib-chev').classList.toggle('is-closed', libCollapsed);
      [
        { k: 'recent', ico: 'clock', l: '최근 추가된 항목' },
        { k: 'liked', ico: 'heartFill', l: '좋아요 표시한 곡' },
        { k: 'artists', ico: 'artist', l: '아티스트' },
        { k: 'albums', ico: 'album', l: '앨범' },
        { k: 'songs', ico: 'music', l: '노래' },
        { k: 'recap', ico: 'recap', l: '리캡' }
      ].forEach(function (it) {
        libHost.appendChild(makeSidebarRow(it.ico, it.l, topRoute === it.k, function () { navigate(it.k); }));
      });
    }

    if (plHost) {
      plHost.innerHTML = '';
      plHost.classList.toggle('is-closed', plCollapsed);
      if ($('sb-pl-chev')) $('sb-pl-chev').classList.toggle('is-closed', plCollapsed);
      plHost.appendChild(makeSidebarRow('unified', '모든 플레이리스트', topRoute === 'playlists', function () {
        navigate('playlists');
      }));

      // Unified Cross-Platform Playlists
      var uList = window.Unified ? window.Unified.list : [];
      uList.forEach(function (pl) {
        var firstArt = (pl.tracks && pl.tracks[0] && pl.tracks[0].art) || '';
        var isAct = cur && cur.view === 'unified' && cur.params && cur.params.id === pl.id;
        plHost.appendChild(makeSidebarRow(firstArt ? '' : 'unified', pl.name, isAct, function () {
          viewStack = [];
          currentTab = 'playlists';
          pushView('unified', { id: pl.id });
        }, firstArt));
      });

      // Active streaming source playlists (if already cached)
      var s = window.Bridge.prefs.source || 'local';
      var sCache = sourceDataCache[s];
      if (sCache && Array.isArray(sCache.playlists)) {
        sCache.playlists.slice(0, 14).forEach(function (pl) {
          var pid = pl.id || pl.browseId || '';
          var rawPid = pl.rawId || pl.browseId || pid;
          var plTitle = pl.name || pl.title || '플레이리스트';
          var isAct = cur && cur.view === 'playlist' && cur.params && (cur.params.id === pid || cur.params.rawId === rawPid);
          plHost.appendChild(makeSidebarRow('', plTitle, isAct, function () {
            viewStack = [];
            currentTab = 'playlists';
            pushView('playlist', { source: s, id: pid, rawId: rawPid, browseId: pl.browseId || rawPid, name: plTitle, art: pl.art || '', item: pl });
          }, pl.art || ''));
        });
      }
    }
  }

  var lastLibRefreshTs = { spotify: 0, ytm: 0, tidal: 0 };
  function refreshSourcePlaylistCache(force) {
    var s = window.Bridge.prefs.source || 'local';
    var now = Date.now();
    if (!force && lastLibRefreshTs[s] && (now - lastLibRefreshTs[s] < 20000)) return;
    if (s === 'spotify' && window.Spotify.isConnected()) {
      lastLibRefreshTs.spotify = now;
      window.Spotify.getLibrary().then(function (lib) {
        sourceDataCache.spotify = lib;
        renderSidebar();
      }).catch(function () {});
    } else if (s === 'ytm' && window.YouTubeMusic.isSignedIn()) {
      lastLibRefreshTs.ytm = now;
      window.YouTubeMusic.getLibrary().then(function (lib) {
        sourceDataCache.ytm = lib;
        renderSidebar();
      }).catch(function () {});
    } else if (s === 'tidal' && window.Tidal && window.Tidal.isConnected()) {
      lastLibRefreshTs.tidal = now;
      window.Tidal.getLibrary().then(function (lib) {
        sourceDataCache.tidal = lib;
        renderSidebar();
      }).catch(function () {});
    }
  }

  function setSource(src) {
    window.Bridge.prefs.source = src;
    window.Bridge.savePrefs();
    if (window.Bridge.applyThemeAndAppearance) window.Bridge.applyThemeAndAppearance();
    updateSourceBtnIcon();
    updateProfileBar();
    refreshSourcePlaylistCache();
    syncYtmAccountIfNeeded();
    renderSidebar();
    renderCurrent();
  }

  function currentView() {
    return viewStack.length ? viewStack[viewStack.length - 1] : null;
  }

  function isLibraryFilterableTab(tab) {
    return tab === 'recent' || tab === 'liked' || tab === 'artists' || tab === 'albums' || tab === 'songs' || tab === 'playlists';
  }

  function cloneViewStack(vs) {
    return (vs || []).map(function (v) { return { view: v.view, params: Object.assign({}, v.params || {}) }; });
  }

  function snapshotKey(sn) {
    return sn.tab + '|' + sn.searchQuery + '|' + JSON.stringify(sn.viewStack.map(function (v) {
      var p = v.params || {};
      return v.view + ':' + (p.key || p.id || p.rawId || p.browseId || p.name || '');
    }));
  }

  function recordHistory() {
    var sn = {
      tab: currentTab,
      viewStack: cloneViewStack(viewStack),
      searchQuery: searchQuery,
      filterQuery: filterQuery
    };
    if (navCursor >= 0 && navHistory[navCursor] && snapshotKey(navHistory[navCursor]) === snapshotKey(sn)) {
      navHistory[navCursor] = sn;
      return;
    }
    if (navCursor < navHistory.length - 1) navHistory = navHistory.slice(0, navCursor + 1);
    navHistory.push(sn);
    if (navHistory.length > 60) navHistory.shift();
    navCursor = navHistory.length - 1;
  }

  function applySnapshot(sn, transitionMode) {
    currentTab = sn.tab || 'recent';
    viewStack = cloneViewStack(sn.viewStack);
    searchQuery = sn.searchQuery || '';
    filterQuery = sn.filterQuery || '';
    syncChromeUI();
    renderSidebar();
    renderCurrent(transitionMode || 'pop');
  }

  function navigate(tab) {
    if (tab === 'library') tab = 'recent';
    if (!TAB_TITLES[tab]) tab = 'recent';
    if (currentTab === tab && viewStack.length === 0) {
      renderCurrent();
      return;
    }
    viewStack = [];
    currentTab = tab;
    if (!isLibraryFilterableTab(tab) && tab !== 'search') filterQuery = '';
    recordHistory();
    syncChromeUI();
    renderSidebar();
    renderCurrent('tab');
  }

  function pushView(view, params) {
    viewStack.push({ view: view, params: params || {} });
    recordHistory();
    syncChromeUI();
    renderSidebar();
    renderCurrent('push');
  }

  function popView() {
    if (navCursor > 0) return goBack();
    if (!viewStack.length) return false;
    viewStack.pop();
    recordHistory();
    syncChromeUI();
    renderSidebar();
    renderCurrent('pop');
    return true;
  }

  function goBack() {
    var now = Date.now();
    if (now - lastNavEvtTs < 140) return false;
    lastNavEvtTs = now;
    if (window.Player && window.Player.isNowPlayingOpen) { window.Player.closeNowPlaying(); return true; }
    if (navCursor > 0) {
      navCursor--;
      applySnapshot(navHistory[navCursor], 'pop');
      return true;
    }
    if (viewStack.length) {
      viewStack.pop();
      recordHistory();
      syncChromeUI();
      renderSidebar();
      renderCurrent('pop');
      return true;
    }
    return false;
  }

  function goForward() {
    var now = Date.now();
    if (now - lastNavEvtTs < 140) return false;
    lastNavEvtTs = now;
    if (navCursor < navHistory.length - 1) {
      navCursor++;
      applySnapshot(navHistory[navCursor], 'push');
      return true;
    }
    return false;
  }

  function setPageHeader(title, sub) {
    var tEl = $('top-page-title');
    var sEl = $('top-filter-sub');
    if (tEl && title !== undefined) tEl.textContent = title || '';
    if (sEl) {
      if (sub) {
        sEl.textContent = sub;
        sEl.classList.remove('is-hidden');
      } else {
        sEl.textContent = '';
        sEl.classList.add('is-hidden');
      }
    }
  }

  function syncChromeUI() {
    var cur = currentView();
    var hasBack = (navCursor > 0) || !!cur;
    var hasFwd = navCursor < navHistory.length - 1;
    var topRoute = cur ? cur.view : currentTab;

    var isCompact = window.innerWidth <= 780;
    var appEl = $('app');
    var sbHidden = isCompact ? !(appEl && appEl.classList.contains('sidebar-mobile-open')) : sidebarCollapsed;
    if ($('btn-open-sidebar')) $('btn-open-sidebar').classList.toggle('is-hidden', !sbHidden);

    if ($('btn-nav-back')) $('btn-nav-back').disabled = !hasBack;
    if ($('btn-nav-fwd')) $('btn-nav-fwd').disabled = !hasFwd;

    var defaultTitle = TAB_TITLES[topRoute] || '';
    if (cur && cur.params && (cur.params.name || cur.params.title)) {
      defaultTitle = cur.params.name || cur.params.title;
    } else if (cur && cur.view === 'settings_sub') {
      defaultTitle = '설정';
    }
    setPageHeader(defaultTitle, '');

    var sortBtn = $('btn-sort-filter');
    if (sortBtn) {
      var showSort = !cur && (topRoute === 'recent' || topRoute === 'liked' || topRoute === 'artists' || topRoute === 'albums' || topRoute === 'songs' || topRoute === 'playlists');
      sortBtn.classList.toggle('is-hidden', !showSort);
    }

    var inp = $('global-search-input');
    var clr = $('btn-search-clear');
    if (inp) {
      inp.placeholder = cur ? '검색' : (SEARCH_PLACEHOLDERS[topRoute] || '검색');
      var shouldKeep = (topRoute === 'search') || (!cur && isLibraryFilterableTab(topRoute));
      var curVal = topRoute === 'search' ? searchQuery : (shouldKeep ? filterQuery : '');
      if (!shouldKeep) {
        if (inp.value !== '') inp.value = '';
      } else if (document.activeElement !== inp && inp.value !== curVal) {
        inp.value = curVal;
      }
      if (clr) clr.classList.toggle('is-hidden', !(inp.value && inp.value.length > 0));
    }

    var maxBtn = $('btn-win-max');
    var isMax = !!(window.Bridge && window.Bridge.info && window.Bridge.info.maximized);
    document.documentElement.classList.toggle('is-maximized', isMax);
    if (maxBtn) {
      maxBtn.title = isMax ? '이전 크기로 복원' : '최대화';
      maxBtn.innerHTML = window.Icons.svg(isMax ? 'winRestore' : 'winMax');
    }
  }

  function renderInto(host) {
    var cur = currentView();
    if (cur) {
      if (cur.view === 'album') return window.Pages.renderAlbumDetail(host, cur.params);
      if (cur.view === 'playlist') return window.Pages.renderPlaylistDetail(host, cur.params);
      if (cur.view === 'unified') return window.Pages.renderUnifiedDetail(host, cur.params);
      if (cur.view === 'artist') return window.Pages.renderArtistDetail(host, cur.params);
      if (cur.view === 'recap') return window.Pages.renderRecap(host);
      if (cur.view === 'settings_sub') return window.Pages.renderSettingsSub(host, cur.params.key);
    }
    if (currentTab === 'recent') return window.Pages.renderRecent(host, filterQuery);
    if (currentTab === 'liked') return window.Pages.renderLikedView(host, filterQuery);
    if (currentTab === 'artists') return window.Pages.renderArtistsSplit(host, filterQuery);
    if (currentTab === 'albums') return window.Pages.renderAlbumsView(host, filterQuery);
    if (currentTab === 'songs') return window.Pages.renderSongsTable(host, filterQuery);
    if (currentTab === 'playlists') return window.Pages.renderPlaylistsGrid(host, filterQuery);
    if (currentTab === 'home') return window.Pages.renderHome(host);
    if (currentTab === 'explore') return window.Pages.renderExplore(host);
    if (currentTab === 'search') return window.Pages.renderSearch(host, searchQuery);
    if (currentTab === 'recap') return window.Pages.renderRecap(host);
    if (currentTab === 'settings') return window.Pages.renderSettings(host);
    return window.Pages.renderRecent(host, filterQuery);
  }

  function renderCurrent(transitionMode) {
    var stage = $('stage');
    if (!stage) return;
    stage.scrollTop = 0;
    stage.innerHTML = '';
    window.Detail.clearWash();
    var inner = document.createElement('div');
    if (transitionMode) inner.className = 'stage-fade-in';
    stage.appendChild(inner);
    renderInto(inner);
  }

  function openAlbumFromTrack(track) {
    if (!track) return;
    if (track.source === 'local') {
      var alb = window.LocalMusic.albums.find(function (a) { return a.name === track.album; });
      if (alb) pushView('album', { source: 'local', albumObj: alb, name: alb.name });
    } else if (track.albumId) {
      pushView('album', { source: track.source, id: track.albumId, browseId: track.albumId, name: track.album, art: track.art });
    }
  }

  function openBitPerfect() {
    pushView('settings_sub', { key: 'bitperfect', name: '비트퍼펙트 어시스트' });
  }

  function openArtistFromTrack(track) {
    if (!track) return;
    if (track.source === 'local') {
      var art = window.LocalMusic.artists.find(function (a) { return a.name === track.artist; });
      if (art) pushView('artist', { source: 'local', artistObj: art, name: art.name });
    } else if (track.artistId) {
      pushView('artist', { source: track.source, id: track.artistId, browseId: track.artistId, name: track.artist });
    }
  }

  function toggleSidebar(force) {
    var appEl = $('app');
    if (window.innerWidth <= 780) {
      if (appEl) {
        var openMobile = (force !== undefined) ? !!force : !appEl.classList.contains('sidebar-mobile-open');
        appEl.classList.toggle('sidebar-mobile-open', openMobile);
      }
      syncChromeUI();
      return;
    }
    sidebarCollapsed = (force !== undefined) ? !force : !sidebarCollapsed;
    if (appEl) appEl.classList.toggle('sidebar-collapsed', sidebarCollapsed);
    document.body.classList.toggle('sidebar-collapsed', sidebarCollapsed);
    window.Bridge.prefs.sidebarCollapsed = sidebarCollapsed;
    window.Bridge.savePrefs();
    syncChromeUI();
  }

  function runSearch(q, keepFocus) {
    var val = String(q || '');
    searchQuery = val;
    viewStack = [];
    currentTab = 'search';
    var inp = $('global-search-input');
    var clr = $('btn-search-clear');
    if (inp) {
      inp.value = val;
      if (keepFocus) inp.focus();
    }
    if (clr) clr.classList.toggle('is-hidden', !(val && val.length > 0));
    recordHistory();
    syncChromeUI();
    renderSidebar();
    renderCurrent(val ? '' : 'tab');
  }

  function handleSearchInput(val) {
    var cur = currentView();
    var clr = $('btn-search-clear');
    if (clr) clr.classList.toggle('is-hidden', !(val && val.length > 0));

    if (!cur && isLibraryFilterableTab(currentTab)) {
      filterQuery = val;
      renderCurrent();
      return;
    }
    runSearch(val, true);
  }

  // ---- Window Edge & Corner Resize Hit-Testing (fixes WebView2 client capture) ----
  function getResizeEdge(x, y) {
    if (window.Bridge && window.Bridge.info && window.Bridge.info.maximized) return '';
    var W = window.innerWidth;
    var H = window.innerHeight;
    var edge = 7;
    var corner = 14;
    var left = x <= edge;
    var right = x >= W - edge;
    var top = y <= edge;
    var bottom = y >= H - edge;
    if ((x <= corner && y <= corner) || (top && left)) return 'nw';
    if ((x >= W - corner && y <= corner) || (top && right)) return 'ne';
    if ((x <= corner && y >= H - corner) || (bottom && left)) return 'sw';
    if ((x >= W - corner && y >= H - corner) || (bottom && right)) return 'se';
    if (left) return 'w';
    if (right) return 'e';
    if (top) return 'n';
    if (bottom) return 's';
    return '';
  }

  var EDGE_CURSORS = {
    n: 'ns-resize', s: 'ns-resize',
    w: 'ew-resize', e: 'ew-resize',
    nw: 'nwse-resize', se: 'nwse-resize',
    ne: 'nesw-resize', sw: 'nesw-resize'
  };

  function bindWindowResize() {
    var activeEdge = '';
    var draggingEdge = '';
    var dragPid = null;
    var root = document.documentElement;
    var rafPending = false;
    function setEdge(edge) {
      if (edge === activeEdge) return;
      activeEdge = edge;
      root.style.cursor = EDGE_CURSORS[edge] || '';
      if (edge) root.setAttribute('data-resize-edge', edge);
      else root.removeAttribute('data-resize-edge');
    }
    window.addEventListener('pointermove', function (e) {
      if (draggingEdge) {
        if (!rafPending) {
          rafPending = true;
          requestAnimationFrame(function () {
            rafPending = false;
            if (draggingEdge) window.Bridge.invoke('win.resizeMove').catch(function () {});
          });
        }
        return;
      }
      setEdge(getResizeEdge(e.clientX, e.clientY));
    }, true);
    root.addEventListener('pointerleave', function () {
      if (!draggingEdge) setEdge('');
    });
    window.addEventListener('pointerdown', function (e) {
      if (e.button !== 0) return;
      var edge = getResizeEdge(e.clientX, e.clientY);
      if (!edge) return;
      e.preventDefault();
      e.stopPropagation();
      draggingEdge = edge;
      dragPid = e.pointerId;
      try { root.setPointerCapture(e.pointerId); } catch (_) {}
      setEdge(edge);
      if (window.Bridge.startResize) window.Bridge.startResize(edge);
    }, true);
    function endResizeDrag() {
      if (!draggingEdge) return;
      draggingEdge = '';
      if (dragPid !== null) {
        try { root.releasePointerCapture(dragPid); } catch (_) {}
        dragPid = null;
      }
      window.Bridge.invoke('win.resizeEnd').catch(function () {});
    }
    window.addEventListener('pointerup', endResizeDrag, true);
    window.addEventListener('pointercancel', endResizeDrag, true);
  }

  function bindChromeEvents() {
    var draggingWin = false;
    var dragRaf = false;
    var winPid = null;
    ['win-drag-strip', 'sb-brand', 'top-chrome'].forEach(function (id) {
      var el = $(id);
      if (!el) return;
      el.addEventListener('pointerdown', function (e) {
        if (e.button !== 0) return;
        if (getResizeEdge(e.clientX, e.clientY)) return;
        if (e.target.closest('button, input, a, .inline-search-pill, .win-controls, .hdr-actions, .sb-close-btn')) return;
        if (e.detail === 2) { window.Bridge.invoke('win.max').catch(function () {}); return; }
        draggingWin = true;
        winPid = e.pointerId;
        try { el.setPointerCapture(e.pointerId); } catch (_) {}
        window.Bridge.invoke('win.drag').catch(function () {});
      });
    });
    window.addEventListener('pointermove', function () {
      if (!draggingWin || dragRaf) return;
      dragRaf = true;
      requestAnimationFrame(function () {
        dragRaf = false;
        if (draggingWin) window.Bridge.invoke('win.dragMove').catch(function () {});
      });
    }, true);
    function endWinDrag() {
      if (!draggingWin) return;
      draggingWin = false;
      winPid = null;
      window.Bridge.invoke('win.dragEnd').catch(function () {});
    }
    window.addEventListener('pointerup', endWinDrag, true);
    window.addEventListener('pointercancel', endWinDrag, true);

    if ($('btn-win-min')) $('btn-win-min').onclick = function () { window.Bridge.invoke('win.min').catch(function () {}); };
    if ($('btn-win-max')) $('btn-win-max').onclick = function () { window.Bridge.invoke('win.max').catch(function () {}); };
    if ($('btn-win-close')) $('btn-win-close').onclick = function () { window.Bridge.invoke('win.close').catch(function () {}); };

    if ($('btn-sb-close')) $('btn-sb-close').onclick = function () { toggleSidebar(false); };
    if ($('btn-open-sidebar')) $('btn-open-sidebar').onclick = function (e) { e.stopPropagation(); toggleSidebar(true); };
    if ($('btn-nav-back')) $('btn-nav-back').onclick = function () { goBack(); };
    if ($('btn-nav-fwd')) $('btn-nav-fwd').onclick = function () { goForward(); };
    if ($('btn-nav-refresh')) {
      $('btn-nav-refresh').innerHTML = window.Icons.svg('refresh');
      $('btn-nav-refresh').onclick = function () { refreshCurrentView(); };
    }
    if ($('btn-sb-settings')) $('btn-sb-settings').onclick = function (e) { e.stopPropagation(); navigate('settings'); };
    if ($('sb-profile-bar')) $('sb-profile-bar').onclick = function () { pushView('settings_sub', { key: 'accounts', name: '계정 및 연결' }); };
    if ($('stage')) $('stage').addEventListener('pointerdown', function () {
      if (window.innerWidth <= 780 && $('app') && $('app').classList.contains('sidebar-mobile-open')) {
        $('app').classList.remove('sidebar-mobile-open');
        syncChromeUI();
      }
    });
    window.addEventListener('resize', syncChromeUI);

    // Mouse side back/forward buttons (XButton1 = 3, XButton2 = 4) + native WM_APPCOMMAND events
    function onSideBtn(e) {
      if (e.button === 3) { e.preventDefault(); goBack(); }
      else if (e.button === 4) { e.preventDefault(); goForward(); }
    }
    window.addEventListener('mouseup', onSideBtn, true);
    window.addEventListener('auxclick', onSideBtn, true);
    window.Bridge.on('nav.back', function () { goBack(); });
    window.Bridge.on('nav.forward', function () { goForward(); });

    if ($('btn-sort-filter')) $('btn-sort-filter').onclick = function (e) {
      if (window.Pages && window.Pages.openSortMenu) window.Pages.openSortMenu(e.currentTarget, currentTab);
    };

    if ($('sb-lib-toggle')) $('sb-lib-toggle').onclick = function () {
      libCollapsed = !libCollapsed;
      if ($('sb-lib-chev')) $('sb-lib-chev').classList.toggle('is-closed', libCollapsed);
      if ($('sb-nav-library')) $('sb-nav-library').classList.toggle('is-closed', libCollapsed);
    };
    if ($('sb-pl-toggle')) $('sb-pl-toggle').onclick = function () {
      plCollapsed = !plCollapsed;
      if ($('sb-pl-chev')) $('sb-pl-chev').classList.toggle('is-closed', plCollapsed);
      if ($('sb-nav-playlists')) $('sb-nav-playlists').classList.toggle('is-closed', plCollapsed);
    };

    var inp = $('global-search-input');
    var clr = $('btn-search-clear');
    if (inp) {
      inp.addEventListener('input', function () {
        var val = inp.value;
        clearTimeout(searchTimer);
        searchTimer = setTimeout(function () { handleSearchInput(val); }, isLibraryFilterableTab(currentTab) && !currentView() ? 80 : 220);
      });
      inp.addEventListener('keydown', function (e) {
        if (e.key === 'Enter') {
          clearTimeout(searchTimer);
          handleSearchInput(inp.value);
        } else if (e.key === 'Escape') {
          inp.value = '';
          handleSearchInput('');
          inp.blur();
        }
      });
    }
    if (clr) clr.onclick = function () {
      if (inp) { inp.value = ''; inp.focus(); }
      handleSearchInput('');
    };

    if ($('btn-hdr-source')) $('btn-hdr-source').onclick = function (e) {
      var s = window.Bridge.prefs.source || 'local';
      window.Glass.menu(e.currentTarget, [
        { icon: 'spotify', label: 'Spotify', checkable: true, checked: s === 'spotify', onClick: function () { setSource('spotify'); } },
        { icon: 'ytm', label: 'YouTube Music', checkable: true, checked: s === 'ytm', onClick: function () { setSource('ytm'); } },
        { icon: 'tidal', label: 'TIDAL', checkable: true, checked: s === 'tidal', onClick: function () { setSource('tidal'); } },
        { icon: 'note', label: '기기 음악', checkable: true, checked: s === 'local', onClick: function () { setSource('local'); } }
      ]);
    };

    if ($('btn-hdr-account')) $('btn-hdr-account').onclick = function (e) {
      var cur = window.Bridge.prefs.style || 'a';
      var nextStyle = cur === 'a' ? 'g' : (cur === 'g' ? 'e' : 'a');
      var nextName = nextStyle === 'a' ? 'A 스타일 (리퀴드 글래스)' : (nextStyle === 'g' ? 'G 스타일 (One UI 9.5)' : '안드로이드 스타일');
      var isDark = window.Bridge.prefs.theme === 'dark';
      window.Glass.menu(e.currentTarget, [
        { icon: 'appearance', label: nextName, onClick: function () {
          window.Bridge.prefs.style = nextStyle; window.Bridge.savePrefs(); window.Bridge.applyThemeAndAppearance();
          window.Bridge.toast(nextName + ' 적용됨');
        } },
        { icon: 'aod', label: isDark ? '라이트 모드' : '다크 모드 (OLED)', onClick: function () {
          window.Bridge.prefs.theme = isDark ? 'light' : 'dark'; window.Bridge.savePrefs(); window.Bridge.applyThemeAndAppearance();
          if (currentTab === 'settings') renderCurrent();
        } },
        '-',
        { icon: 'sliders', label: '비트퍼펙트 어시스트', onClick: function () { openBitPerfect(); } },
        { icon: 'settings', label: '설정', onClick: function () { navigate('settings'); } }
      ]);
    };

    window.Bridge.on('window.state', function (st) {
      if (window.Bridge && window.Bridge.info && st) window.Bridge.info.maximized = !!st.maximized;
      syncChromeUI();
    });

    // Windows Drag & Drop Audio Files / Folders
    var dragDepth = 0;
    window.addEventListener('dragenter', function (e) {
      if (e.dataTransfer && e.dataTransfer.types && Array.prototype.indexOf.call(e.dataTransfer.types, 'Files') >= 0) {
        dragDepth++; $('drop-overlay').classList.add('is-open');
      }
    });
    window.addEventListener('dragleave', function () { dragDepth = Math.max(0, dragDepth - 1); if (dragDepth === 0) $('drop-overlay').classList.remove('is-open'); });
    window.addEventListener('dragover', function (e) { e.preventDefault(); });
    window.addEventListener('drop', function (e) { e.preventDefault(); dragDepth = 0; $('drop-overlay').classList.remove('is-open'); });

    window.Bridge.on('drop.tracks', function (rawTracks) {
      if (!rawTracks || !rawTracks.length) return;
      var norm = rawTracks.map(window.LocalMusic.normalizeTrack);
      window.Player.playQueue(norm, 0, '드롭된 음악 (' + norm.length + '곡)');
      window.Bridge.toast(norm.length + '곡 바로 재생합니다');
    });

    window.Bridge.on('local.updated', function () {
      updateProfileBar();
      if (!currentView() && isLibraryFilterableTab(currentTab)) renderCurrent();
    });
    window.Bridge.on('library.likedChanged', function () {
      if (!currentView() && currentTab === 'liked') renderCurrent();
    });
    window.Bridge.on('unified.updated', function () { renderSidebar(); if (currentTab === 'playlists') renderCurrent(); });
    var debouncedRenderTimer = 0;
    function scheduleSourceRender() {
      clearTimeout(debouncedRenderTimer);
      debouncedRenderTimer = setTimeout(function () { renderCurrent(); }, 120);
    }
    window.Bridge.on('spotify.updated', function () {
      updateProfileBar();
      if (window.Player && window.Player.syncOverrideConfig) window.Player.syncOverrideConfig();
      refreshSourcePlaylistCache();
      if (window.Bridge.prefs.source === 'spotify') scheduleSourceRender();
    });
    window.Bridge.on('ytm.updated', function () {
      syncYtmAccountIfNeeded();
      updateProfileBar();
      if (window.Player && window.Player.syncOverrideConfig) window.Player.syncOverrideConfig();
      refreshSourcePlaylistCache();
      if (window.Bridge.prefs.source === 'ytm') scheduleSourceRender();
    });
    window.Bridge.on('tidal.authChanged', function () {
      if (window.Bridge.applyThemeAndAppearance) window.Bridge.applyThemeAndAppearance();
      updateSourceBtnIcon();
      updateProfileBar();
      if (window.Player && window.Player.syncOverrideConfig) window.Player.syncOverrideConfig();
      refreshSourcePlaylistCache(true);
      if (window.Bridge.prefs.source === 'tidal' || currentTab === 'settings') scheduleSourceRender();
    });

    // Desktop Keyboard & Media Shortcuts
    window.addEventListener('keydown', function (e) {
      if (e.key === 'F5' || ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'r')) {
        e.preventDefault();
        refreshCurrentView();
        return;
      }
      if (e.key === 'Escape') {
        if (window.Player.isNowPlayingOpen) { window.Player.closeNowPlaying(); return; }
        if (goBack()) return;
      }
      var tag = (document.activeElement && document.activeElement.tagName) || '';
      if (tag === 'INPUT' || tag === 'TEXTAREA') return;
      if (e.code === 'Space') { e.preventDefault(); window.Player.togglePlay(); }
      else if (e.key === 'ArrowLeft' && e.altKey) { e.preventDefault(); goBack(); }
      else if (e.key === 'ArrowRight' && e.altKey) { e.preventDefault(); goForward(); }
      else if (e.key === 'ArrowRight' && (e.ctrlKey || e.metaKey)) { e.preventDefault(); window.Player.next(); }
      else if (e.key === 'ArrowLeft' && (e.ctrlKey || e.metaKey)) { e.preventDefault(); window.Player.prev(); }
      else if (e.key === 'ArrowRight' && !e.altKey && !e.ctrlKey && !e.metaKey) { e.preventDefault(); window.Player.seek(window.Player.posMs + 5000); }
      else if (e.key === 'ArrowLeft' && !e.altKey && !e.ctrlKey && !e.metaKey) { e.preventDefault(); window.Player.seek(Math.max(0, window.Player.posMs - 5000)); }
      else if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'b') { e.preventDefault(); toggleSidebar(); }
      else if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'f') {
        e.preventDefault();
        if (inp) { inp.focus(); inp.select(); }
      }
    });

    bindWindowResize();
  }

  function maybePromptOverrideBgPolicy() {
    var p = window.Bridge && window.Bridge.prefs;
    if (!p || p.overrideEnabled !== true || p.overrideBgPrompted) return;
    if (navigator.webdriver || window.__PRISM_TEST__) return;
    p.overrideBgPrompted = true;
    window.Bridge.savePrefs();
    setTimeout(function () {
      window.Glass.sheet('백그라운드 오버라이드 자동 열기', function (body, close) {
        var msg = document.createElement('div');
        msg.style.cssText = 'font-size:14px;line-height:1.58;color:var(--fg);padding:4px 4px 16px;';
        msg.textContent = '창을 닫아도 시스템 트레이에서 프리즘을 유지해 다른 기기에서 오버라이드를 보내면 즉시 앱을 열고 재생을 시작할까요? 설정 > 기기 간 이어듣기에서 언제든 끄고 켤 수 있어요.';
        body.appendChild(msg);

        var row = document.createElement('div');
        row.style.cssText = 'display:flex;justify-content:flex-end;gap:8px;';
        var later = document.createElement('button');
        later.type = 'button'; later.className = 'pill-btn'; later.textContent = '나중에';
        later.onclick = function () { close(); };
        var allow = document.createElement('button');
        allow.type = 'button'; allow.className = 'pill-btn primary'; allow.textContent = '허용';
        allow.onclick = function () {
          p.overrideBgOpen = true;
          window.Bridge.savePrefs();
          window.Bridge.invoke('override.setBgPolicy', { enabled: true }).catch(function () {});
          window.Bridge.toast('백그라운드 오버라이드 자동 열기가 켜졌어요');
          close();
        };
        row.appendChild(later);
        row.appendChild(allow);
        body.appendChild(row);
      });
    }, 650);
  }

  function bootstrap() {
    Promise.all([
      window.Bridge.initInfo().catch(function () {}),
      window.Bridge.loadPrefs()
    ]).then(function () {
      window.Bridge.applyThemeAndAppearance();
      sidebarCollapsed = !!window.Bridge.prefs.sidebarCollapsed;
      if (sidebarCollapsed) {
        if ($('app')) $('app').classList.add('sidebar-collapsed');
        document.body.classList.add('sidebar-collapsed');
      }
      initChromeIcons();
      bindChromeEvents();
      window.Player.init();
      window.Bridge.invoke('override.setBgPolicy', { enabled: !!window.Bridge.prefs.overrideBgOpen }).catch(function () {});

      return Promise.all([
        window.LocalMusic.scan(false).catch(function () {}),
        window.Unified.load().catch(function () {}),
        window.Recap.load().catch(function () {})
      ]);
    }).then(function () {
      window.Spotify.init().then(function () {
        if (window.Spotify.isConnected()) {
          refreshSourcePlaylistCache();
          updateProfileBar();
        }
      }).catch(function () {});
      window.YouTubeMusic.setAdBlock(window.Bridge.prefs.ytmAdBlock === true);
      window.YouTubeMusic.init().then(function (signed) {
        if (signed) {
          syncYtmAccountIfNeeded();
          refreshSourcePlaylistCache();
          updateProfileBar();
        }
      }).catch(function () {});
      recordHistory();
      updateProfileBar();
      renderSidebar();
      syncChromeUI();
      renderCurrent();
      maybePromptOverrideBgPolicy();
      setTimeout(function () { window.Bridge.autoUpdate(function () { return window.Player.isPlaying; }); }, 6000);
    });
  }

  function refreshChromeLabels() {
    initChromeIcons();
    renderSidebar();
    syncChromeUI();
    renderCurrent();
  }

  function refreshCurrentView() {
    var btn = $('btn-nav-refresh');
    if (btn) {
      btn.classList.remove('is-spinning');
      void btn.offsetWidth;
      btn.classList.add('is-spinning');
      setTimeout(function () { if (btn) btn.classList.remove('is-spinning'); }, 650);
    }
    if (window.Spotify && window.Spotify.clearCache) window.Spotify.clearCache();
    if (window.YouTubeMusic && window.YouTubeMusic.clearCache) window.YouTubeMusic.clearCache();
    var p = Promise.resolve();
    if (window.Bridge && window.Bridge.prefs && window.Bridge.prefs.source === 'local' && window.LocalMusic && window.LocalMusic.scan) {
      p = window.LocalMusic.scan(true).catch(function () {});
    }
    p.then(function () {
      refreshSourcePlaylistCache();
      updateProfileBar();
      renderSidebar();
      renderCurrent();
      window.Bridge.toast('새로고침했어요');
    });
  }

  window.App = {
    navigate: navigate, pushView: pushView, popView: popView, goBack: goBack, goForward: goForward,
    refreshCurrentView: refreshCurrentView,
    runSearch: runSearch,
    renderCurrent: renderCurrent, renderSidebar: renderSidebar, setSource: setSource,
    openAlbumFromTrack: openAlbumFromTrack, openArtistFromTrack: openArtistFromTrack,
    openBitPerfect: openBitPerfect, setPageHeader: setPageHeader,
    refreshChromeLabels: refreshChromeLabels,
    get currentTab() { return currentTab; },
    get filterQuery() { return filterQuery; },
    get ytmAccountHandle() { return (ytmAccountCache && (ytmAccountCache.handle || ytmAccountCache.name)) || ''; },
    get ytmAccountName() { return (ytmAccountCache && ytmAccountCache.name) || ''; }
  };

  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', bootstrap);
  else bootstrap();
})();
