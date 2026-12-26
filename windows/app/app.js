/* Prism Music PC 9.5 A1A3 — macOS 26 Tahoe Desktop Application Shell */
(function () {
  var TAB_TITLES = {
    recent: L('최근 추가된 항목'),
    artists: L('아티스트'),
    albums: L('앨범'),
    folders: L('폴더'),
    songs: L('노래'),
    liked: L('좋아요 표시한 곡'),
    playlists: L('모든 플레이리스트'),
    home: L('홈'),
    explore: L('탐색'),
    search: L('검색'),
    recap: L('리캡'),
    history: L('재생 기록'),
    settings: L('설정')
  };

  var SEARCH_PLACEHOLDERS = {
    recent: L('최근 추가된 항목에서 찾기'),
    artists: L('아티스트에서 찾기'),
    albums: L('앨범에서 찾기'),
    folders: L('폴더에서 찾기'),
    songs: L('노래에서 찾기'),
    liked: L('좋아요 표시한 곡에서 찾기'),
    playlists: L('플레이리스트에서 찾기'),
    home: L('검색'),
    explore: L('검색'),
    search: L('아티스트, 곡, 앨범, 가사 검색…'),
    recap: L('리캡'),
    history: L('재생 기록에서 찾기'),
    settings: L('검색')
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
    var source = window.Bridge.prefs.source || 'local';
    var icon = source === 'spotify' ? 'spotify' : (source === 'ytm' ? 'ytm' : (source === 'tidal' ? 'tidal' : 'note'));
    var names = { spotify: 'Spotify', ytm: 'YouTube Music', tidal: 'TIDAL', local: L('기기 음악') };
    b.innerHTML = window.Icons.svg(icon);
    b.title = L('음악 소스 · ') + (names[source] || L('기기 음악'));
  }

  function updateProfileBar() {
    var avatar = $('sb-profile-av');
    var nameEl = $('sb-profile-name');
    var sub = $('sb-profile-sub');
    if (!avatar || !nameEl || !sub) return;
    var info = profileInfo();
    nameEl.textContent = info.name;
    sub.textContent = info.sub;
    showAvatar(avatar, info.img);
  }

  /** What the account line at the bottom of the sidebar says for the chosen source. */
  function profileInfo() {
    var sp = window.Spotify && window.Spotify.isConnected() ? window.Spotify.profile : null;
    var ytmOn = window.YouTubeMusic && window.YouTubeMusic.isSignedIn();
    var tidalOn = window.Tidal && window.Tidal.isConnected();
    var source = window.Bridge.prefs.source || 'local';

    var name = L('프리즘 계정');
    var subTxt = source === 'spotify' ? 'Spotify' : (source === 'ytm' ? 'YouTube Music' : (source === 'tidal' ? 'TIDAL' : L('내 기기 음악')));
    var img = '';

    if (source === 'spotify' && sp) {
      name = sp.display_name || 'Spotify';
      subTxt = L('Spotify 연결됨');
      img = (sp.images && sp.images[0] && sp.images[0].url) || '';
    } else if (source === 'ytm' && ytmOn) {
      name = (ytmAccountCache && ytmAccountCache.name) || 'YouTube Music';
      subTxt = (ytmAccountCache && ytmAccountCache.handle) || L('Google 계정 동기화됨');
      img = (ytmAccountCache && ytmAccountCache.avatar) || '';
    } else if (source === 'tidal' && tidalOn) {
      name = (window.Tidal.profile && window.Tidal.profile.name) || 'TIDAL';
      subTxt = L('TIDAL 연결됨');
    } else if (sp) {
      name = sp.display_name || 'Spotify';
      subTxt = L('로컬 + 스트리밍');
      img = (sp.images && sp.images[0] && sp.images[0].url) || '';
    } else if (ytmOn) {
      name = (ytmAccountCache && ytmAccountCache.name) || 'YouTube Music';
      subTxt = L('로컬 + YouTube Music');
      img = (ytmAccountCache && ytmAccountCache.avatar) || '';
    } else {
      var count = window.LocalMusic && window.LocalMusic.tracks ? window.LocalMusic.tracks.length : 0;
      subTxt = count ? (L('내 기기 음악 · ') + Ln(count, L('곡'))) : L('소스 연결 및 환경설정');
    }
    return { name: name, sub: subTxt, img: img };
  }

  function showAvatar(avatar, img) {
    if (img) {
      avatar.innerHTML = '<img src="' + window.Bridge.escapeHtml(img) + '" alt="">';
    } else {
      avatar.innerHTML = window.Icons.svg('profile');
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
    var current = currentView();
    var topRoute = current ? current.view : currentTab;

    if (topHost) {
      addTopRows(topHost, topRoute);
    }

    addLibraryRows(libHost, topRoute);

    if (plHost) {
      plHost.innerHTML = '';
      plHost.classList.toggle('is-closed', plCollapsed);
      if ($('sb-pl-chev')) $('sb-pl-chev').classList.toggle('is-closed', plCollapsed);
      plHost.appendChild(makeSidebarRow('unified', L('모든 플레이리스트'), topRoute === 'playlists', function () {
        navigate('playlists');
      }));

      // Unified Cross-Platform Playlists
      var uList = window.Unified ? window.Unified.list : [];
      uList.forEach(function (playlist) {
        var firstArt = playlist.art || '';
        var isAct = current && current.view === 'unified' && current.params && current.params.id === playlist.id;
        plHost.appendChild(makeSidebarRow(firstArt ? '' : 'unified', playlist.name, isAct, function () {
          viewStack = [];
          currentTab = 'playlists';
          pushView('unified', { id: playlist.id });
        }, firstArt));
      });

      // Active streaming source playlists (if already cached)
      addSourcePlaylists(plHost, current);
    }
  }

  function addTopRows(topHost, topRoute) {
    topHost.innerHTML = '';
    [
      { k: 'search', ico: 'search', l: L('검색') },
      { k: 'home', ico: 'home', l: L('홈') },
      { k: 'explore', ico: 'explore', l: L('탐색') }
    ].forEach(function (item) {
      topHost.appendChild(makeSidebarRow(item.ico, item.l, topRoute === item.k, function () { navigate(item.k); }));
    });
  }

  function addLibraryRows(libHost, topRoute) {
    if (libHost) {
      libHost.innerHTML = '';
      libHost.classList.toggle('is-closed', libCollapsed);
      if ($('sb-lib-chev')) $('sb-lib-chev').classList.toggle('is-closed', libCollapsed);
      [
        { k: 'recent', ico: 'clock', l: L('최근 추가된 항목') },
        { k: 'liked', ico: 'heartFill', l: L('좋아요 표시한 곡') },
        { k: 'artists', ico: 'artist', l: L('아티스트') },
        { k: 'albums', ico: 'album', l: L('앨범') },
        { k: 'folders', ico: 'folder', l: L('폴더') },
        { k: 'songs', ico: 'music', l: L('노래') },
        { k: 'recap', ico: 'recap', l: L('리캡') },
        { k: 'history', ico: 'queue', l: L('재생 기록') }
      ].forEach(function (item) {
        libHost.appendChild(makeSidebarRow(item.ico, item.l, topRoute === item.k, function () { navigate(item.k); }));
      });
    }
  }

  function addSourcePlaylists(plHost, current) {
    var source = window.Bridge.prefs.source || 'local';
    var sCache = sourceDataCache[source];
    if (sCache && Array.isArray(sCache.playlists)) {
      sCache.playlists.slice(0, 14).forEach(function (playlist) {
        var playlistId = playlist.id || playlist.browseId || '';
        var rawPid = playlist.rawId || playlist.browseId || playlistId;
        var plTitle = playlist.name || playlist.title || L('플레이리스트');
        var isAct = current && current.view === 'playlist' && current.params && (current.params.id === playlistId || current.params.rawId === rawPid);
        plHost.appendChild(makeSidebarRow('', plTitle, isAct, function () {
          viewStack = [];
          currentTab = 'playlists';
          pushView('playlist', { source: source, id: playlistId, rawId: rawPid, browseId: playlist.browseId || rawPid, name: plTitle, art: playlist.art || '', item: playlist });
        }, playlist.art || ''));
      });
    }
  }

  var lastLibRefreshTs = { spotify: 0, ytm: 0, tidal: 0 };
  function refreshSourcePlaylistCache(force) {
    var source = window.Bridge.prefs.source || 'local';
    var now = Date.now();
    if (!force && lastLibRefreshTs[source] && (now - lastLibRefreshTs[source] < 20000)) return;
    if (source === 'spotify' && window.Spotify.isConnected()) {
      lastLibRefreshTs.spotify = now;
      var spReq = window.Spotify.getSidebarPlaylists ? window.Spotify.getSidebarPlaylists() : window.Spotify.getLibrary();
      spReq.then(function (library) {
        sourceDataCache.spotify = Object.assign({}, sourceDataCache.spotify || {}, library || {});
        renderSidebar();
      }).catch(function () {});
    } else if (source === 'ytm' && window.YouTubeMusic.isSignedIn()) {
      lastLibRefreshTs.ytm = now;
      var ytmReq = window.YouTubeMusic.getSidebarPlaylists ? window.YouTubeMusic.getSidebarPlaylists() : window.YouTubeMusic.getLibrary();
      ytmReq.then(function (library) {
        sourceDataCache.ytm = Object.assign({}, sourceDataCache.ytm || {}, library || {});
        renderSidebar();
      }).catch(function () {});
    } else if (source === 'tidal' && window.Tidal && window.Tidal.isConnected()) {
      lastLibRefreshTs.tidal = now;
      window.Tidal.getLibrary().then(function (library) {
        sourceDataCache.tidal = library;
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
    return tab === 'recent' || tab === 'liked' || tab === 'artists' || tab === 'albums' || tab === 'folders' || tab === 'songs' || tab === 'playlists' || tab === 'history';
  }

  function cloneViewStack(vs) {
    return (vs || []).map(function (v) { return { view: v.view, params: Object.assign({}, v.params || {}) }; });
  }

  function snapshotKey(snapshot) {
    return snapshot.tab + '|' + snapshot.searchQuery + '|' + JSON.stringify(snapshot.viewStack.map(function (v) {
      var p = v.params || {};
      return v.view + ':' + (p.key || p.id || p.rawId || p.browseId || p.name || '');
    }));
  }

  function recordHistory() {
    var snapshot = {
      tab: currentTab,
      viewStack: cloneViewStack(viewStack),
      searchQuery: searchQuery,
      filterQuery: filterQuery
    };
    if (navCursor >= 0 && navHistory[navCursor] && snapshotKey(navHistory[navCursor]) === snapshotKey(snapshot)) {
      navHistory[navCursor] = snapshot;
      return;
    }
    if (navCursor < navHistory.length - 1) navHistory = navHistory.slice(0, navCursor + 1);
    navHistory.push(snapshot);
    if (navHistory.length > 60) navHistory.shift();
    navCursor = navHistory.length - 1;
  }

  function applySnapshot(snapshot, transitionMode) {
    currentTab = snapshot.tab || 'recent';
    viewStack = cloneViewStack(snapshot.viewStack);
    searchQuery = snapshot.searchQuery || '';
    filterQuery = snapshot.filterQuery || '';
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
    if (window.Detail.closeSearch()) return true;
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
    var current = currentView();
    var hasBack = (navCursor > 0) || !!current;
    var hasFwd = navCursor < navHistory.length - 1;
    var topRoute = current ? current.view : currentTab;

    var isCompact = window.innerWidth <= 780;
    var appEl = $('app');
    var sbHidden = isCompact ? !(appEl && appEl.classList.contains('sidebar-mobile-open')) : sidebarCollapsed;
    if ($('btn-open-sidebar')) $('btn-open-sidebar').classList.toggle('is-hidden', !sbHidden);

    if ($('btn-nav-back')) $('btn-nav-back').disabled = !hasBack;
    if ($('btn-nav-fwd')) $('btn-nav-fwd').disabled = !hasFwd;

    var defaultTitle = TAB_TITLES[topRoute] || '';
    if (current && current.params && (current.params.name || current.params.title)) {
      defaultTitle = current.params.name || current.params.title;
    } else if (current && current.view === 'settings_sub') {
      defaultTitle = L('설정');
    }
    setPageHeader(defaultTitle, '');

    var sortBtn = $('btn-sort-filter');
    if (sortBtn) {
      var showSort = !current && (topRoute === 'recent' || topRoute === 'liked' || topRoute === 'artists' || topRoute === 'albums' || topRoute === 'songs' || topRoute === 'playlists');
      sortBtn.classList.toggle('is-hidden', !showSort);
    }

    var input = $('global-search-input');
    var clearButton = $('btn-search-clear');
    if (input) {
      syncSearchInput(current, topRoute, input, clearButton);
    }

    syncMaxButton();
  }

  function syncSearchInput(current, topRoute, input, clearButton) {
    input.placeholder = current ? L('검색') : (SEARCH_PLACEHOLDERS[topRoute] || L('검색'));
    var shouldKeep = (topRoute === 'search') || (!current && isLibraryFilterableTab(topRoute));
    var curVal = topRoute === 'search' ? searchQuery : (shouldKeep ? filterQuery : '');
    if (!shouldKeep) {
      if (input.value !== '') input.value = '';
    } else if (document.activeElement !== input && input.value !== curVal) {
      input.value = curVal;
    }
    if (clearButton) clearButton.classList.toggle('is-hidden', !(input.value && input.value.length > 0));
  }

  function syncMaxButton() {
    var maxBtn = $('btn-win-max');
    var isMax = !!(window.Bridge && window.Bridge.info && window.Bridge.info.maximized);
    document.documentElement.classList.toggle('is-maximized', isMax);
    if (maxBtn) {
      maxBtn.title = isMax ? L('이전 크기로 복원') : L('최대화');
      maxBtn.innerHTML = window.Icons.svg(isMax ? 'winRestore' : 'winMax');
    }
  }

  function renderInto(host) {
    var current = currentView();
    if (current) {
      if (current.view === 'album') return window.Pages.renderAlbumDetail(host, current.params);
      if (current.view === 'folder') return window.Pages.renderFolderDetail(host, current.params);
      if (current.view === 'playlist') return window.Pages.renderPlaylistDetail(host, current.params);
      if (current.view === 'unified') return window.Pages.renderUnifiedDetail(host, current.params);
      if (current.view === 'artist') return window.Pages.renderArtistDetail(host, current.params);
      if (current.view === 'recap') return window.Pages.renderRecap(host, current.params);
      if (current.view === 'smart') return current.params.id ? window.Smart.renderDetail(host, current.params) : window.Smart.renderList(host);
      if (current.view === 'settings_sub') return window.Pages.renderSettingsSub(host, current.params.key);
    }
    if (currentTab === 'recent') return window.Pages.renderRecent(host, filterQuery);
    if (currentTab === 'liked') return window.Pages.renderLikedView(host, filterQuery);
    if (currentTab === 'artists') return window.Pages.renderArtistsSplit(host, filterQuery);
    if (currentTab === 'albums') return window.Pages.renderAlbumsView(host, filterQuery);
    if (currentTab === 'folders') return window.Pages.renderFoldersView(host, filterQuery);
    if (currentTab === 'songs') return window.Pages.renderSongsTable(host, filterQuery);
    if (currentTab === 'playlists') return window.Pages.renderPlaylistsGrid(host, filterQuery);
    if (currentTab === 'history') return window.Pages.renderHistory(host, filterQuery);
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

  /** Whether the library list with this title is the screen shown now. */
  function shows(listTitle) {
    var current = currentView();
    return TAB_TITLES[current ? current.view : currentTab] === listTitle;
  }

  function openAlbumFromTrack(track) {
    if (!track) return;
    if (track.source === 'local') {
      var alb = window.LocalMusic.albumOf(track);
      if (alb) pushView('album', { source: 'local', item: alb, name: alb.title });
      else window.Bridge.toast(L('이 PC에서 앨범을 찾지 못했어요'));
    } else if (track.albumId) {
      pushView('album', { source: track.source, id: track.albumId, browseId: track.albumId, name: track.album, art: track.art });
    }
  }

  function openBitPerfect() {
    pushView('settings_sub', { key: 'bitperfect', name: L('비트퍼펙트 어시스트') });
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

  function runSearch(query, keepFocus) {
    var value = String(query || '');
    searchQuery = value;
    viewStack = [];
    currentTab = 'search';
    var input = $('global-search-input');
    var clearButton = $('btn-search-clear');
    if (input) {
      input.value = value;
      if (keepFocus) input.focus();
    }
    if (clearButton) clearButton.classList.toggle('is-hidden', !(value && value.length > 0));
    recordHistory();
    syncChromeUI();
    renderSidebar();
    renderCurrent(value ? '' : 'tab');
  }

  function handleSearchInput(value) {
    var current = currentView();
    var clearButton = $('btn-search-clear');
    if (clearButton) clearButton.classList.toggle('is-hidden', !(value && value.length > 0));

    if (!current && isLibraryFilterableTab(currentTab)) {
      filterQuery = value;
      renderCurrent();
      return;
    }
    runSearch(value, true);
  }

  // ---- Window Edge & Corner Resize Hit-Testing (fixes WebView2 client capture) ----
  function getResizeEdge(x, y) {
    if (window.MiniWindow && window.MiniWindow.active) return '';
    if (window.Bridge && window.Bridge.info && window.Bridge.info.maximized) return '';
    var screenW = window.innerWidth;
    var screenH = window.innerHeight;
    var edge = 7;
    var corner = 14;
    var left = x <= edge;
    var right = x >= screenW - edge;
    var top = y <= edge;
    var bottom = y >= screenH - edge;
    if ((x <= corner && y <= corner) || (top && left)) return 'nw';
    if ((x >= screenW - corner && y <= corner) || (top && right)) return 'ne';
    if ((x <= corner && y >= screenH - corner) || (bottom && left)) return 'sw';
    if ((x >= screenW - corner && y >= screenH - corner) || (bottom && right)) return 'se';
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
    var edgeDrag = {};
    edgeDrag.activeEdge = '';
    edgeDrag.draggingEdge = '';
    edgeDrag.dragPid = null;
    edgeDrag.root = document.documentElement;
    edgeDrag.rafPending = false;
    window.addEventListener('pointermove', function (e) {
      if (edgeDrag.draggingEdge) {
        if (!edgeDrag.rafPending) {
          edgeDrag.rafPending = true;
          requestAnimationFrame(function () {
            edgeDrag.rafPending = false;
            if (edgeDrag.draggingEdge) window.Bridge.invoke('win.resizeMove').catch(function () {});
          });
        }
        return;
      }
      showResizeEdge(edgeDrag, getResizeEdge(e.clientX, e.clientY));
    }, true);
    edgeDrag.root.addEventListener('pointerleave', function () {
      if (!edgeDrag.draggingEdge) showResizeEdge(edgeDrag, '');
    });
    window.addEventListener('pointerdown', function (e) {
      if (e.button !== 0) return;
      var edge = getResizeEdge(e.clientX, e.clientY);
      if (!edge) return;
      e.preventDefault();
      e.stopPropagation();
      edgeDrag.draggingEdge = edge;
      edgeDrag.dragPid = e.pointerId;
      try { edgeDrag.root.setPointerCapture(e.pointerId); } catch (_) {}
      showResizeEdge(edgeDrag, edge);
      if (window.Bridge.startResize) window.Bridge.startResize(edge);
    }, true);
    window.addEventListener('pointerup', function () { endEdgeDrag(edgeDrag); }, true);
    window.addEventListener('pointercancel', function () { endEdgeDrag(edgeDrag); }, true);
  }

  function endEdgeDrag(edgeDrag) {
    if (!edgeDrag.draggingEdge) return;
    edgeDrag.draggingEdge = '';
    if (edgeDrag.dragPid !== null) {
      try { edgeDrag.root.releasePointerCapture(edgeDrag.dragPid); } catch (_) {}
      edgeDrag.dragPid = null;
    }
    window.Bridge.invoke('win.resizeEnd').catch(function () {});
  }

  function showResizeEdge(edgeDrag, edge) {
    if (edge === edgeDrag.activeEdge) return;
    edgeDrag.activeEdge = edge;
    edgeDrag.root.style.cursor = EDGE_CURSORS[edge] || '';
    if (edge) edgeDrag.root.setAttribute('data-resize-edge', edge);
    else edgeDrag.root.removeAttribute('data-resize-edge');
  }

  function bindChromeEvents() {
    bindWindowMove();
    bindWindowButtons();
    bindNavButtons();

    // Mouse side back/forward buttons (XButton1 = 3, XButton2 = 4) + native WM_APPCOMMAND events
    bindSideButtons();
    bindSortButton();
    bindLibraryFold();
    bindPlaylistFold();

    var input = $('global-search-input');
    var clearButton = $('btn-search-clear');
    bindSearchBox(input);
    if (clearButton) clearButton.onclick = function () {
      if (input) { input.value = ''; input.focus(); }
      handleSearchInput('');
    };

    bindSourceMenu();
    bindStyleMenu();

    window.Bridge.on('window.state', function (state) {
      if (window.Bridge && window.Bridge.info && state) window.Bridge.info.maximized = !!state.maximized;
      syncChromeUI();
    });

    // Windows Drag & Drop Audio Files / Folders
    bindFileDrop();
    bindDroppedTracks();
    bindLibraryEvents();
    bindSourceEvents();

    // Desktop Keyboard & Media Shortcuts
    bindShortcuts(input);
    bindWindowResize();
  }

  function bindWindowMove() {
    var draggingWin = false;
    var dragRaf = false;
    ['win-drag-strip', 'sb-brand', 'top-chrome'].forEach(function (id) {
      var el = $(id);
      if (!el) return;
      el.addEventListener('pointerdown', function (e) {
        if (e.button !== 0) return;
        if (getResizeEdge(e.clientX, e.clientY)) return;
        if (e.target.closest('button, input, a, .inline-search-pill, .win-controls, .hdr-actions, .sb-close-btn')) return;
        if (e.detail === 2) { window.Bridge.invoke('win.max').catch(function () {}); return; }
        draggingWin = true;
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
      window.Bridge.invoke('win.dragEnd').catch(function () {});
    }
    window.addEventListener('pointerup', endWinDrag, true);
    window.addEventListener('pointercancel', endWinDrag, true);
  }

  function bindWindowButtons() {
    if ($('btn-win-min')) $('btn-win-min').onclick = function () { window.Bridge.invoke('win.min').catch(function () {}); };
    if ($('btn-win-max')) $('btn-win-max').onclick = function () { window.Bridge.invoke('win.max').catch(function () {}); };
    if ($('btn-win-close')) $('btn-win-close').onclick = function () { window.Bridge.invoke('win.close').catch(function () {}); };
  }

  function bindNavButtons() {
    if ($('btn-sb-close')) $('btn-sb-close').onclick = function () { toggleSidebar(false); };
    if ($('btn-open-sidebar')) $('btn-open-sidebar').onclick = function (e) { e.stopPropagation(); toggleSidebar(true); };
    if ($('btn-nav-back')) $('btn-nav-back').onclick = function () { goBack(); };
    if ($('btn-nav-fwd')) $('btn-nav-fwd').onclick = function () { goForward(); };
    if ($('btn-nav-refresh')) {
      $('btn-nav-refresh').innerHTML = window.Icons.svg('refresh');
      $('btn-nav-refresh').onclick = function () { refreshCurrentView(); };
    }
    if ($('btn-sb-settings')) $('btn-sb-settings').onclick = function (e) { e.stopPropagation(); navigate('settings'); };
    if ($('sb-profile-bar')) $('sb-profile-bar').onclick = function () { pushView('settings_sub', { key: 'accounts', name: L('계정 및 연결') }); };
    if ($('stage')) $('stage').addEventListener('pointerdown', function () {
      if (window.innerWidth <= 780 && $('app') && $('app').classList.contains('sidebar-mobile-open')) {
        $('app').classList.remove('sidebar-mobile-open');
        syncChromeUI();
      }
    });
    window.addEventListener('resize', syncChromeUI);
  }

  function bindSideButtons() {
    function onSideBtn(e) {
      if (e.button === 3) { e.preventDefault(); goBack(); }
      else if (e.button === 4) { e.preventDefault(); goForward(); }
    }
    window.addEventListener('mouseup', onSideBtn, true);
    window.addEventListener('auxclick', onSideBtn, true);
    window.Bridge.on('nav.back', function () { goBack(); });
    window.Bridge.on('nav.forward', function () { goForward(); });
  }

  function bindSortButton() {
    if ($('btn-sort-filter')) $('btn-sort-filter').onclick = function (e) {
      if (window.Pages && window.Pages.openSortMenu) window.Pages.openSortMenu(e.currentTarget, currentTab);
    };
  }

  function bindLibraryFold() {
    if ($('sb-lib-toggle')) $('sb-lib-toggle').onclick = function () {
      libCollapsed = !libCollapsed;
      if ($('sb-lib-chev')) $('sb-lib-chev').classList.toggle('is-closed', libCollapsed);
      if ($('sb-nav-library')) $('sb-nav-library').classList.toggle('is-closed', libCollapsed);
    };
  }

  function bindPlaylistFold() {
    if ($('sb-pl-toggle')) $('sb-pl-toggle').onclick = function () {
      plCollapsed = !plCollapsed;
      if ($('sb-pl-chev')) $('sb-pl-chev').classList.toggle('is-closed', plCollapsed);
      if ($('sb-nav-playlists')) $('sb-nav-playlists').classList.toggle('is-closed', plCollapsed);
    };
  }

  function bindSearchBox(input) {
    if (input) {
      input.addEventListener('input', function () {
        var value = input.value;
        clearTimeout(searchTimer);
        searchTimer = setTimeout(function () { handleSearchInput(value); }, isLibraryFilterableTab(currentTab) && !currentView() ? 80 : 220);
      });
      input.addEventListener('keydown', function (e) {
        if (e.key === 'Enter') {
          clearTimeout(searchTimer);
          handleSearchInput(input.value);
        } else if (e.key === 'Escape') {
          input.value = '';
          handleSearchInput('');
          input.blur();
        }
      });
    }
  }

  function bindSourceMenu() {
    if ($('btn-hdr-source')) $('btn-hdr-source').onclick = function (e) {
      var source = window.Bridge.prefs.source || 'local';
      window.Glass.menu(e.currentTarget, [
        { icon: 'spotify', label: 'Spotify', checkable: true, checked: source === 'spotify', onClick: function () { setSource('spotify'); } },
        { icon: 'ytm', label: 'YouTube Music', checkable: true, checked: source === 'ytm', onClick: function () { setSource('ytm'); } },
        { icon: 'tidal', label: 'TIDAL', checkable: true, checked: source === 'tidal', onClick: function () { setSource('tidal'); } },
        { icon: 'note', label: L('기기 음악'), checkable: true, checked: source === 'local', onClick: function () { setSource('local'); } }
      ]);
    };
  }

  function bindStyleMenu() {
    if ($('btn-hdr-account')) $('btn-hdr-account').onclick = function (e) {
      var current = window.Bridge.prefs.style || 'a';
      var nextStyle = current === 'a' ? 'g' : (current === 'g' ? 'e' : 'a');
      var nextName = nextStyle === 'a' ? L('A 스타일 (리퀴드 글래스)') : (nextStyle === 'g' ? L('G 스타일') : L('안드로이드 스타일'));
      var isDark = window.Bridge.prefs.theme === 'dark';
      window.Glass.menu(e.currentTarget, [
        { icon: 'appearance', label: nextName, onClick: function () {
          window.Bridge.prefs.style = nextStyle; window.Bridge.savePrefs(); window.Bridge.applyThemeAndAppearance();
          window.Bridge.toast(nextName + L(' 적용됨'));
        } },
        { icon: 'aod', label: isDark ? L('라이트 모드') : L('다크 모드 (OLED)'), onClick: function () {
          window.Bridge.prefs.theme = isDark ? 'light' : 'dark'; window.Bridge.savePrefs(); window.Bridge.applyThemeAndAppearance();
          if (currentTab === 'settings') renderCurrent();
        } },
        '-',
        { icon: 'sliders', label: L('비트퍼펙트 어시스트'), onClick: function () { openBitPerfect(); } },
        { icon: 'settings', label: L('설정'), onClick: function () { navigate('settings'); } }
      ]);
    };
  }

  function bindFileDrop() {
    var dragDepth = 0;
    window.addEventListener('dragenter', function (e) {
      if (e.dataTransfer && e.dataTransfer.types && Array.prototype.indexOf.call(e.dataTransfer.types, 'Files') >= 0) {
        dragDepth++; $('drop-overlay').classList.add('is-open');
      }
    });
    window.addEventListener('dragleave', function () { dragDepth = Math.max(0, dragDepth - 1); if (dragDepth === 0) $('drop-overlay').classList.remove('is-open'); });
    window.addEventListener('dragover', function (e) { e.preventDefault(); });
    window.addEventListener('drop', function (e) {
      e.preventDefault(); dragDepth = 0; $('drop-overlay').classList.remove('is-open');
      window.Bridge.dropFiles(e.dataTransfer && e.dataTransfer.files);
    });
  }

  function bindDroppedTracks() {
    window.Bridge.on('drop.tracks', function (rawTracks) {
      if (!rawTracks || !rawTracks.length) return;
      var norm = rawTracks.map(window.LocalMusic.normalizeTrack);
      window.Player.playQueue(norm, 0, norm.length === 1 ? norm[0].title : L('파일에서 연 음악'));
      window.Bridge.toast(Ln(norm.length, L('곡 바로 재생합니다')));
    });
  }

  function bindLibraryEvents() {
    window.Bridge.on('local.updated', function () {
      updateProfileBar();
      if (!currentView() && isLibraryFilterableTab(currentTab)) renderCurrent();
    });
    window.Bridge.on('library.likedChanged', function () {
      if (!currentView() && currentTab === 'liked') renderCurrent();
    });
    window.Bridge.on('unified.updated', function () { renderSidebar(); if (currentTab === 'playlists') renderCurrent(); });
  }

  function bindSourceEvents() {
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
  }

  // B1C4: what F1 shows. Keep it in step with bindShortcuts below.
  var SHORTCUTS = [
    [window.I18n.t('set.playback'), [[L('재생 · 일시정지'), 'Space'], [L('다음 곡 · 이전 곡'), 'Ctrl + → · ←'], [L('5초 뒤로 · 앞으로'), '← · →'],
      [L('음량 올리기 · 내리기'), 'Ctrl + ↑ · ↓'], [L('음소거'), 'M'], [L('가사 열기'), 'L'], [L('대기열 열기'), 'Q'], [L('재생 화면 열기 · 닫기'), 'P'], [L('셔플'), 'S'], [L('반복'), 'R'], [L('구간 반복 (기기 음악)'), 'A'], [L('기기로 넘기기 (재생 화면)'), 'Ctrl + Shift + O']]],
    [L('화면'), [[L('검색'), 'Ctrl + F'], [L('뒤로 · 앞으로'), 'Alt + ← · →'], [L('사이드바 접기'), 'Ctrl + B'], [L('항상 위 미니 창'), 'Ctrl + Shift + M'], [L('새로 고침'), 'F5'],
      [L('재생 화면 닫기 · 뒤로'), 'Esc'], [L('단축키 보기'), 'F1']]],
    [L('다른 앱을 쓰는 중 (설정 → 일반에서 켜기)'), [[L('재생 · 일시정지'), 'Ctrl + Alt + P'], [L('다음 곡 · 이전 곡'), 'Ctrl + Alt + → · ←'], [L('음량 올리기 · 내리기'), 'Ctrl + Alt + ↑ · ↓'], [L('항상 위 미니 창'), 'Ctrl + Alt + W']]]
  ];

  function nudgeVolume(by) {
    var volume = Number(window.Bridge.prefs.volume);
    window.Player.setVolume((isFinite(volume) ? volume : 0.85) + by);
  }

  // B1C6: keys that also work while another app is in front
  var HOTKEYS = {
    toggle: function () { window.Player.togglePlay(); },
    next: function () { window.Player.next(); },
    prev: function () { window.Player.prev(); },
    louder: function () { nudgeVolume(0.05); },
    quieter: function () { nudgeVolume(-0.05); },
    mini: function () { window.MiniWindow.toggle(); }
  };
  var HOTKEY_LABELS = { toggle: 'P', next: '→', prev: '←', louder: '↑', quieter: '↓', mini: 'W' };

  function applyHotkeys(tell) {
    return window.Bridge.invoke('win.hotkeys', { on: !!window.Bridge.prefs.globalHotkeys }).then(function (taken) {
      if (tell && taken && taken.length) {
        window.Bridge.toast(L('다른 앱이 이미 쓰는 키는 빠졌어요: Ctrl + Alt + ') + taken.map(function (k) { return HOTKEY_LABELS[k]; }).join(', '));
      }
    }).catch(function () { if (tell) window.Bridge.toast(L('단축키를 등록하지 못했어요')); });
  }

  function openShortcutSheet() {
    if (document.querySelector('.shortcut-list')) return;
    window.Glass.sheet(L('키보드 단축키'), function (body) {
      var list = document.createElement('div');
      list.className = 'shortcut-list';
      SHORTCUTS.forEach(function (group) {
        var head = document.createElement('div');
        head.className = 'shortcut-head';
        head.textContent = group[0];
        list.appendChild(head);
        group[1].forEach(function (item) {
          var row = document.createElement('div');
          row.className = 'shortcut-row';
          var name = document.createElement('span'), key = document.createElement('kbd');
          name.textContent = item[0];
          key.textContent = item[1];
          row.appendChild(name);
          row.appendChild(key);
          list.appendChild(row);
        });
      });
      body.appendChild(list);
    });
  }

  /** The small window only has room for the controls: keys that open something stay off, Esc brings the window back. */
  function miniWindowKey(e) {
    if (e.key === 'Escape') { e.preventDefault(); window.MiniWindow.set(false); return false; }
    return e.code === 'Space' || /^Arrow/.test(e.key) && !e.altKey || !e.ctrlKey && /^Key[MSRA]$/.test(e.code);
  }

  function bindShortcuts(input) {
    window.addEventListener('keydown', function (e) {
      if (e.code === 'KeyM' && e.shiftKey && (e.ctrlKey || e.metaKey)) { e.preventDefault(); window.MiniWindow.toggle(); return; }
      if (window.MiniWindow.active && !miniWindowKey(e)) return;
      if (e.key === 'F1') { e.preventDefault(); openShortcutSheet(); return; }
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
      else if ((e.key === 'ArrowUp' || e.key === 'ArrowDown') && (e.ctrlKey || e.metaKey)) {
        e.preventDefault();
        nudgeVolume(e.key === 'ArrowUp' ? 0.05 : -0.05);
      }
      else if (!e.altKey && !e.ctrlKey && !e.metaKey && !e.repeat && /^Key[MLQPSRA]$/.test(e.code)) {
        // the physical key, so that they also work while the Korean keyboard is on
        e.preventDefault();
        if (e.code === 'KeyM') window.Player.toggleMute();
        else if (e.code === 'KeyS') window.Player.toggleShuffle();
        else if (e.code === 'KeyR') window.Player.cycleRepeat();
        else if (e.code === 'KeyA') window.Player.pressLoop();
        else if (e.code === 'KeyP') { if (window.Player.isNowPlayingOpen) window.Player.closeNowPlaying(); else if (window.Player.currentTrack) window.Player.openNowPlaying(); }
        else window.Player.openNowPlaying(e.code === 'KeyL' ? 'lyrics' : 'queue');
      }
      else if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'b') { e.preventDefault(); toggleSidebar(); }
      else if ((e.ctrlKey || e.metaKey) && e.key.toLowerCase() === 'f') {
        e.preventDefault();
        if (input) { input.focus(); input.select(); }
      }
    });
  }

  function maybePromptOverrideBgPolicy() {
    var prefs = window.Bridge && window.Bridge.prefs;
    if (!prefs || prefs.overrideEnabled !== true || prefs.overrideBgPrompted) return;
    if (navigator.webdriver || window.__PRISM_TEST__) return;
    prefs.overrideBgPrompted = true;
    window.Bridge.savePrefs();
    setTimeout(function () {
      window.Glass.sheet(L('백그라운드 오버라이드 자동 열기'), function (body, close) {
        var msg = document.createElement('div');
        msg.style.cssText = 'font-size:14px;line-height:1.58;color:var(--fg);padding:4px 4px 16px;';
        msg.textContent = L('창을 닫아도 시스템 트레이에서 프리즘을 유지해 다른 기기에서 오버라이드를 보내면 즉시 앱을 열고 재생을 시작할까요? 설정 > 기기 간 이어듣기에서 언제든 끄고 켤 수 있어요.');
        body.appendChild(msg);

        var row = document.createElement('div');
        row.style.cssText = 'display:flex;justify-content:flex-end;gap:8px;';
        var later = document.createElement('button');
        later.type = 'button'; later.className = 'btn btn-soft'; later.textContent = L('나중에');
        later.onclick = function () { close(); };
        var allow = document.createElement('button');
        allow.type = 'button'; allow.className = 'btn btn-primary'; allow.textContent = L('허용');
        allow.onclick = function () {
          prefs.overrideBgOpen = true;
          window.Bridge.savePrefs();
          window.Bridge.invoke('override.setBgPolicy', { enabled: true }).catch(function () {});
          window.Bridge.toast(L('백그라운드 오버라이드 자동 열기가 켜졌어요'));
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
      showCollapsedSidebar();
      initChromeIcons();
      bindChromeEvents();
      window.Player.init();
      window.Bridge.on('hotkey', function (name) { if (HOTKEYS[name]) HOTKEYS[name](); });
      if (window.Bridge.prefs.globalHotkeys) applyHotkeys(false);
      window.Bridge.invoke('override.setBgPolicy', { enabled: !!window.Bridge.prefs.overrideBgOpen }).catch(function () {});

      // Render shell and active tab immediately without blocking on secondary JSON stores
      recordHistory();
      updateProfileBar();
      renderSidebar();
      syncChromeUI();
      renderCurrent();

      // Kick off streaming auth in parallel immediately
      startSpotify();
      startYtm();

      // Hydrate secondary stores in background and refresh only affected UI
      window.LocalMusic.ready.then(function () {
        updateProfileBar();
        if (!currentView() && isLibraryFilterableTab(currentTab)) renderCurrent();
      }).catch(function () {});
      window.Unified.load().then(function () {
        renderSidebar();
        if (currentTab === 'playlists' || currentTab === 'home') renderCurrent();
      }).catch(function () {});
      window.Recap.load().then(function () {
        if (currentTab === 'recap' || currentTab === 'history') renderCurrent();
      }).catch(function () {});
      window.Smart.load().then(function () {
        var cv = currentView();
        if (cv && cv.view === 'smart') renderCurrent();
      }).catch(function () {});

      maybePromptOverrideBgPolicy();
      setTimeout(function () { window.Bridge.autoUpdate(function () { return window.Player.isPlaying; }); }, 6000);
    });
  }

  /** Something deleted is back: pages that list it are drawn again, others stay as they are. */
  function renderAfterUndo() {
    var current = currentView();
    if (current ? current.view === 'smart' : (currentTab === 'home' || currentTab === 'playlists' || currentTab === 'history')) renderCurrent();
  }

  function showCollapsedSidebar() {
    if (sidebarCollapsed) {
      if ($('app')) $('app').classList.add('sidebar-collapsed');
      document.body.classList.add('sidebar-collapsed');
    }
  }

  function startSpotify() {
    window.Spotify.init().then(function () {
      if (window.Spotify.isConnected()) {
        updateProfileBar();
        setTimeout(function () { refreshSourcePlaylistCache(); }, 600);
      }
    }).catch(function () {});
  }

  function startYtm() {
    window.YouTubeMusic.setAdBlock(window.Bridge.prefs.ytmAdBlock === true);
    window.YouTubeMusic.init().then(function (signed) {
      if (signed) {
        syncYtmAccountIfNeeded();
        updateProfileBar();
        setTimeout(function () { refreshSourcePlaylistCache(); }, 600);
      }
    }).catch(function () {});
  }

  function refreshChromeLabels() {
    initChromeIcons();
    renderSidebar();
    syncChromeUI();
    renderCurrent();
  }

  function refreshCurrentView() {
    var button = $('btn-nav-refresh');
    if (button) {
      button.classList.remove('is-spinning');
      void button.offsetWidth;
      button.classList.add('is-spinning');
      setTimeout(function () { if (button) button.classList.remove('is-spinning'); }, 650);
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
      window.Bridge.toast(L('새로고침했어요'));
    });
  }

  window.App = {
    applyHotkeys: applyHotkeys,
    openShortcutSheet: openShortcutSheet,
    navigate: navigate, pushView: pushView, popView: popView, goBack: goBack, goForward: goForward,
    refreshCurrentView: refreshCurrentView,
    runSearch: runSearch,
    renderCurrent: renderCurrent, renderAfterUndo: renderAfterUndo, renderSidebar: renderSidebar, setSource: setSource,
    openAlbumFromTrack: openAlbumFromTrack, openArtistFromTrack: openArtistFromTrack,
    openBitPerfect: openBitPerfect, setPageHeader: setPageHeader, shows: shows,
    refreshChromeLabels: refreshChromeLabels,
    get currentTab() { return currentTab; },
    get filterQuery() { return filterQuery; },
    get ytmAccountHandle() { return (ytmAccountCache && (ytmAccountCache.handle || ytmAccountCache.name)) || ''; },
    get ytmAccountName() { return (ytmAccountCache && ytmAccountCache.name) || ''; }
  };

  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', bootstrap);
  else bootstrap();
})();
