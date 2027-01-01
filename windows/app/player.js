/* ==========================================================================
   Prism PC Unified Player & Now Playing Controller (player.js)
   ========================================================================== */
(function () {
  'use strict';

  var queue = [];
  var queueIdx = -1;
  var currentTrack = null;
  var contextName = '';
  var contextNav = null;
  var sysDevice = { name: L('이 PC'), kind: 'speaker' };
  var remoteConnectName = '';
  var remoteConnectType = '';
  var overrideRemote = null;
  var overrideHandedOff = false;
  var pullingOverride = false;
  var overridePeers = [];
  var activeRemoteCdPeer = null;
  var overrideSnapTimer = 0;
  var overrideFxTimer = 0;
  var ovSuckTimer = 0;
  var ovRecvPillTimer = 0;
  var ovPopupTimer = 0;
  var playing = false;
  var restoredPending = false;
  var sessionSaveTimer = 0;
  var sessionRestored = false;
  var posMs = 0;
  var durMs = 0;
  var lastTickTs = 0;
  var adShowing = false;
  var adRemainSec = 0;
  var adSkippable = false;
  /** ∞ in the queue: when it has run out, music of this device goes on with similar songs. */
  function autoplayOn() { return window.Bridge.prefs.autoplay !== false; }
  var likedIds = new Set();
  var likedTracksMap = Object.create(null);
  var unlikedSessionIds = new Set();

  function loadLikedTracks() {
    window.Bridge.invoke('store.read', { name: 'liked_tracks', fallback: '[]' }).then(function (raw) {
      try {
        var list = JSON.parse(raw || '[]');
        if (Array.isArray(list)) {
          list.forEach(function (t) {
            if (t && t.id && !unlikedSessionIds.has(t.id)) {
              likedIds.add(t.id);
              likedTracksMap[t.id] = t;
            }
          });
          updateLikeBtns();
          window.Bridge.emit('library.likedChanged');
        }
      } catch (_) {}
    }).catch(function () {});
  }

  function saveLikedTracks() {
    var list = Object.keys(likedTracksMap).map(function (k) { return likedTracksMap[k]; }).filter(Boolean);
    if (list.length > 500) list = list.slice(0, 500);
    window.Bridge.invoke('store.write', { name: 'liked_tracks', data: JSON.stringify(list) }).catch(function () {});
  }

  function syncLikedIds(tracks) {
    if (!Array.isArray(tracks)) return;
    tracks.forEach(function (t) {
      if (t && t.id && !unlikedSessionIds.has(t.id)) {
        likedIds.add(t.id);
        if (!likedTracksMap[t.id]) likedTracksMap[t.id] = t;
      }
    });
    updateLikeBtns();
  }

  function getLikedTracks(sourceFilter) {
    return Object.keys(likedTracksMap).map(function (k) { return likedTracksMap[k]; }).filter(function (t) {
      if (!t || !t.id || unlikedSessionIds.has(t.id)) return false;
      if (sourceFilter && sourceFilter !== 'all' && (t.source || 'local') !== sourceFilter) return false;
      return true;
    });
  }

  var npOpen = false;
  var npPane = 'queue'; // 'queue' | 'lyrics'

  var lyricsData = null;
  var lyricsAsked = true;   // false once the sources have answered: no lyrics then means there are none
  var lyricsTrackId = '';
  var activeLyricIdx = -1;

  // Prism background & Hi-Res aura animation state
  var blurredCoverCanvas = null;
  var prevBlurredCoverCanvas = null;
  var coverFadeStart = 0;
  var coverLoaded = false;
  var curPaletteRgb = [[110, 43, 75], [56, 42, 92], [42, 55, 97], [27, 26, 46]];
  var targetPaletteRgb = [[110, 43, 75], [56, 42, 92], [42, 55, 97], [27, 26, 46]];
  var lastAnimatedTrackId = '';
  var lastAnimatedArt = '';
  var trackTransitionDir = 1;
  var hiResTier = 'none'; // none | cd | gold | blue | master
  var waveDragging = false;
  var seekHover = false;
  var seekThick = 0;
  var waveK = 0;
  var waveLastTs = 0;
  var t0 = performance.now();
  var rafId = 0, npTimer = 0, screenFrame = 1000 / 60;
  var miniTimerId = 0;
  var lastBgFrameTs = 0, lastAuraTs = 0, AURA_MS = 30;   // a slow glow: every other frame is enough
  var pausedSettled = false;

  var SPECTRUM = ['#FF3B6B', '#FF9F0A', '#FFE14D', '#34E89E', '#22C3FF', '#5E5CE6', '#C86BFF', '#FF3B6B'];
  var MASTER_RING = ['#FFD56B', '#FF6B9D', '#C084FC', '#38BDF8', '#34D399', '#FFD56B'];

  function $(id) { return document.getElementById(id); }

  function init() {
    if (window.Bridge && window.Bridge.info && window.Bridge.info.outputDevice) {
      applySystemOutputDevice(window.Bridge.info.outputDevice);
    }
    bindIcons();
    bindControls();
    loadLikedTracks();
    syncLoops();
    measureScreen();

    if (window.Bridge.info && window.Bridge.info.outputDevice) {
      applySystemOutputDevice(window.Bridge.info.outputDevice);
    } else {
      window.Bridge.invoke('audio.outputDevice').then(function (device) {
        applySystemOutputDevice(device);
      }).catch(function () {});
    }
    window.Bridge.on('audio.deviceChanged', function (device) {
      applySystemOutputDevice(device);
    });
    document.addEventListener('visibilitychange', syncLoops);

    initLocalEngine();

    initSpotifyEngine();

    initYtmEngine();

    if (window.Tidal) {
      initTidalEngine();
    }

    bindPlayerEvents();

    syncOverrideConfig();
    if (window.Bridge && window.Bridge.prefs && typeof window.Bridge.prefs.volume === 'number') {
      window.YouTubeMusic.setVolume(window.Bridge.prefs.volume);
    }
    syncVolumeUI();
    syncTransportUI();
    window.Bridge.on('local.updated', maybeRestoreSession);
    window.addEventListener('beforeunload', function () { saveSessionNow(); });
    setTimeout(maybeRestoreSession, 350);
  }

  // ------------------------------------------------------------------ B1C1: playback session & queue restore
  function saveSessionSoon() {
    if (restoredPending || overrideRemote || !currentTrack) return;
    if (sessionSaveTimer) clearTimeout(sessionSaveTimer);
    sessionSaveTimer = setTimeout(function () { sessionSaveTimer = 0; saveSessionNow(); }, 800);
  }

  function saveSessionNow() {
    if (sessionSaveTimer) { clearTimeout(sessionSaveTimer); sessionSaveTimer = 0; }
    if (overrideRemote || !currentTrack || currentTrack.shareUrl) return;
    var q = queue.length ? queue : [currentTrack];
    var start = 0, end = q.length;
    if (end > 300) { start = Math.max(0, Math.min(queueIdx - 100, end - 300)); end = start + 300; }
    var outQ = [], savedIdx = 0;
    for (var i = start; i < end; i++) {
      var t = q[i];
      if (!t || t.shareUrl) continue;
      if (i === queueIdx) savedIdx = outQ.length;
      outQ.push(t);
    }
    var payload = {
      v: 1, savedAt: Date.now(),
      index: savedIdx,
      posMs: Math.max(0, Math.round(posMs || 0)),
      shuffle: !!window.Bridge.prefs.shuffle,
      repeat: Number(window.Bridge.prefs.repeat || 0),
      track: currentTrack,
      queue: outQ
    };
    window.Bridge.invoke('store.write', { name: 'playback_session', data: JSON.stringify(payload) }).catch(function () {});
  }

  function maybeRestoreSession() {
    if (sessionRestored || currentTrack || overrideRemote) return;
    sessionRestored = true;
    window.Bridge.invoke('store.read', { name: 'playback_session', fallback: '' }).then(function (raw) {
      if (!raw || currentTrack || overrideRemote) return;
      var s;
      try { s = JSON.parse(raw); } catch (_) { return; }
      if (!s || s.v !== 1 || !s.track) return;
      var localList = (window.LocalMusic && window.LocalMusic.tracks) || [];
      function resolve(t) {
        if (!t) return null;
        if (t.source === 'ytm' && /^(VL|RD|PL|MPRE)/.test(t.rawId || '') && t.rawId.length > 11) return null;   // a playlist an older version put into the queue
        if (t.source !== 'local') return t;
        var hit = localList.find(function (x) { return x.id === t.id; });
        if (hit) return hit;
        return localList.find(function (x) { return x.title === t.title && x.artist === t.artist && Math.abs((x.duration || 0) - (t.duration || 0)) < 3000; }) || null;
      }
      var cur = resolve(s.track);
      var q = Array.isArray(s.queue) ? s.queue.map(resolve).filter(Boolean) : [];
      if (!cur && q.length) cur = q[Math.max(0, Math.min(s.index || 0, q.length - 1))];
      if (!cur) { sessionRestored = false; return; }
      if (!q.length) q = [cur];
      var idx = Number(s.index || 0);   // the same song may be in the queue twice
      if (!q[idx] || q[idx].id !== cur.id) idx = q.findIndex(function (x) { return x.id === cur.id; });
      if (idx < 0) { q.unshift(cur); idx = 0; }
      currentTrack = cur;
      queue = q;
      queueIdx = idx;
      posMs = Math.max(0, Number(s.posMs || 0));
      durMs = Number(cur.duration || 0);
      if (durMs > 0 && posMs > durMs - 1000) posMs = 0;
      playing = false;
      restoredPending = true;
      window.Bridge.prefs.shuffle = !!s.shuffle;
      window.Bridge.prefs.repeat = Number(s.repeat || 0);
      updateTrackVisuals();
      renderQueuePanel();
      syncActiveTrackRows();
      syncTransportUI();
      if (npOpen) loadLyrics(false);
    }).catch(function () {});
  }

  function initLocalEngine() {
    window.LocalMusic.init({
      onState: function (state) {
        if (!currentTrack || currentTrack.source !== 'local') return;
        playing = state.playing;
        posMs = state.posMs;
        if (state.durMs > 0) durMs = state.durMs;
        lastTickTs = performance.now();
        adShowing = false;
        endLoadingFrom(state);
        syncTransportUI();
      },
      onEnded: handleTrackEnded,
      onFailed: handleTrackFailed,
      // B1B4: the song that will follow on its own (none for repeat-one or the end of the queue)
      peekNext: function () {
        if (sleepEndOfSong || !currentTrack || currentTrack.source !== 'local' || overrideRemote) return null;
        var repeatMode = Number(window.Bridge.prefs.repeat || 0);
        if (repeatMode === 2) return null;
        if (repeatMode !== 1 && queueRanOut()) return null;
        var after = neighbour(true);
        return after && window.LocalMusic.placeOf(after) ? null : after;   // it does not start at its beginning
      },
      onAdvance: function () {
        if (sleepEndOfSong) {
          sleepEndOfSong = false;
          pause();
          window.Bridge.toast(L('현재 곡이 끝나 재생을 멈췄어요'));
          return;
        }
        next(true);
      }
    });
  }

  function initSpotifyEngine() {
    window.Spotify.init({
      onState: function (state) {
        if (overrideHandedOff && !currentTrack) return;
        if (!currentTrack || currentTrack.source === 'spotify') {
          if (state.track && (!currentTrack || currentTrack.id !== state.track.id)) {
            if (currentTrack && sleepEndOfSong) {
              sleepEndOfSong = false;
              currentTrack = state.track;
              pause();
              onTrackChanged();
              window.Bridge.toast(L('현재 곡이 끝나 재생을 멈췄어요'));
              return;
            }
            currentTrack = state.track;
            onTrackChanged();
          }
          playing = state.playing;
          posMs = state.posMs;
          if (state.durMs > 0) durMs = state.durMs;
          lastTickTs = performance.now();
          adShowing = false;
          endLoadingFrom(state);
          syncTransportUI();
        }
      },
      onEnded: handleTrackEnded
    });
  }

  function initYtmEngine() {
    window.YouTubeMusic.init({
      onState: function (state) {
        if (!currentTrack || currentTrack.source !== 'ytm') return;
        noteStreamFormat(state.adShowing ? '' : state.format);
        adShowing = !!state.adShowing;
        adRemainSec = state.adRemainSec;
        adSkippable = state.adSkippable;
        if (!adShowing) {
          playing = state.playing;
          posMs = state.posMs;
          if (state.durMs > 0) {
            durMs = state.durMs;
            if (!(currentTrack.duration > 0)) { currentTrack.duration = durMs; window.Recap.lengthKnown(currentTrack); }
          }
          lastTickTs = performance.now();
          endLoadingFrom(state);
        } else setTrackLoading(false);
        syncTransportUI();
      },
      onEnded: handleTrackEnded
    });
  }

  function initTidalEngine() {
    window.Tidal.init({
      onState: function (state) {
        if (!currentTrack || currentTrack.source !== 'tidal') return;
        noteStreamFormat(state.format);
        playing = state.playing;
        posMs = state.posMs;
        if (state.durMs > 15000 && !(state.durMs <= 35000 && durMs > 60000)) durMs = state.durMs;
        lastTickTs = performance.now();
        adShowing = false;
        endLoadingFrom(state);
        syncTransportUI();
      },
      onEnded: handleTrackEnded
    });
  }

  /** The edge-to-edge cover is centred over the title and the controls, whatever the window's width. */
  function centreWideCover() {
    var np = $('now-playing'), left = np && np.querySelector('.np-left');
    if (!left || !window.ResizeObserver) return;
    new ResizeObserver(function () {
      var r = left.getBoundingClientRect();
      if (r.width) np.style.setProperty('--fs-w', ((r.left - np.getBoundingClientRect().left + r.width / 2) * 2).toFixed(1) + 'px');
    }).observe(left);
  }

  function bindPlayerEvents() {
    centreWideCover();
    window.Bridge.on('media.key', function (cmd) {
      if (cmd === 'toggle') togglePlay();
      else if (cmd === 'play') resume();
      else if (cmd === 'pause') pause();
      else if (cmd === 'next') next(false);
      else if (cmd === 'prev') prev();
    });
    window.Bridge.on('media.seek', function (ms) {
      if (typeof ms === 'number' && isFinite(ms)) seek(ms);
    });
    window.Bridge.on('override.peersChanged', function (peers) {
      if (Array.isArray(peers)) overridePeers = peers;
      updateRemoteCdPill();
      checkPendingOfflineOverride(overridePeers);
    });
    window.Bridge.on('override.incoming', handleIncomingOverride);
    window.Bridge.on('override.remoteCmd', handleRemoteControl);
    window.Bridge.on('override.pullRequest', handlePullRequest);
    window.Bridge.on('override.pullById', handlePullById);
    window.Bridge.on('window.hidden', stopAndClearMediaSession);
    window.Bridge.on('window.visibility', function (d) {
      window.__prismWinHidden = !!(d && d.hidden);
      if (document.body) document.body.classList.toggle('win-hidden', window.__prismWinHidden);
      syncLoops();
    });
  }

  function iconFor(name) { return window.One.on() ? window.One.icon(name) : window.Icons.svg(name); }

  function paintIcons() {
    var map = {
      'mini-art-ph': 'music', 'np-art-ph': 'music',
      'mini-shuffle': 'shuffle', 'mini-prev': 'prev', 'mini-play': 'play', 'mini-next': 'next', 'mini-repeat': 'repeat',
      'mini-more-btn': 'more', 'mini-lyrics-btn': 'lyrics', 'mini-queue-btn': 'queue',
      'mini-device-btn': 'device', 'mini-vol-btn': 'volume',
      'np-close-btn': 'close',
      'np-top-device': 'device', 'np-top-vol-mute': 'volume',
      'np-like-btn': 'heart', 'np-more-btn': 'more',
      'np-g-like': 'heart', 'np-g-more': 'more',
      'np-shuffle': 'shuffle', 'np-prev': 'prev', 'np-play': 'play', 'np-next': 'next', 'np-repeat': 'repeat',
      'np-cap-shuf': 'shuffle', 'np-cap-rep': 'repeat',
      'np-bp-lyrics': 'lyrics', 'np-bp-queue': 'queue',
      'np-one-eq': 'eq', 'np-one-more': 'more', 'np-one-queue': 'queue', 'np-one-lyrics': 'lyrics', 'np-one-device': 'device', 'np-one-plus': 'plus'
    };
    Object.keys(map).forEach(function (id) {
      var el = $(id);
      if (el) el.innerHTML = iconFor(map[id]);
    });
    if (window.One.on()) $('mini-play').insertAdjacentHTML('afterbegin', window.One.RING);
  }

  function bindIcons() {
    paintIcons();
    updateDevicePillLabel();
    if ($('np-go-context')) $('np-go-context').innerHTML = window.Icons.svg('playlistGo') + L('<span>재생목록 이동</span>');
    if ($('np-hires-badge')) { $('np-hires-badge').style.cursor = 'pointer'; $('np-hires-badge').addEventListener('click', openAudioInfoSheet); }
    if ($('np-g-hires-badge')) { $('np-g-hires-badge').style.cursor = 'pointer'; $('np-g-hires-badge').addEventListener('click', openAudioInfoSheet); }
  }

  function applySystemOutputDevice(device) {
    if (device && device.name) {
      sysDevice = { name: String(device.name), kind: String(device.kind || 'speaker') };
      updateDevicePillLabel();
      refreshHiResBadge();
    }
  }

  function resolveActiveOutputDevice() {
    if (overrideRemote && overrideRemote.peerName) {
      return {
        name: overrideRemote.peerName,
        icon: window.Icons.connectDeviceIcon ? window.Icons.connectDeviceIcon(overrideRemote.peerName, overrideRemote.platform, overrideRemote.formFactor) : 'devicePhone'
      };
    }
    var isRemoteSp = currentTrack && currentTrack.source === 'spotify'
      && window.Spotify && window.Spotify.activeDeviceId
      && window.Spotify.activeDeviceId !== window.Spotify.sdkDeviceId
      && remoteConnectName;
    if (isRemoteSp) {
      return {
        name: remoteConnectName,
        icon: (window.Icons.connectDeviceIcon ? window.Icons.connectDeviceIcon(remoteConnectName, remoteConnectType, '') : 'device')
      };
    }
    var nm = (sysDevice && sysDevice.name) || L('이 PC');
    return {
      name: nm,
      icon: (window.Icons.deviceIconForName ? window.Icons.deviceIconForName(nm, sysDevice && sysDevice.kind) : 'speaker')
    };
  }

  function updateDevicePillLabel(explicitLabel, explicitIcon) {
    var resolved = resolveActiveOutputDevice();
    var label = explicitLabel || resolved.name || L('이 PC');
    var devIcon = explicitIcon || (explicitLabel && window.Icons.deviceIconForName ? window.Icons.deviceIconForName(explicitLabel, sysDevice && sysDevice.kind) : resolved.icon) || 'speaker';
    var icon = window.Icons.svg(devIcon);
    var html = icon + '<span>' + window.Bridge.escapeHtml(label) + '</span>';
    if ($('np-device-pill')) $('np-device-pill').innerHTML = html;
    if ($('np-g-device-pill')) $('np-g-device-pill').innerHTML = html;
    if ($('np-top-device')) { $('np-top-device').innerHTML = icon; $('np-top-device').title = L('출력 기기 · ') + label; }
    if ($('mini-device-btn')) { $('mini-device-btn').innerHTML = icon; $('mini-device-btn').title = L('출력 기기 · ') + label; }
    $('np-one-device').title = L('출력 기기 · ') + label;
  }

  function pullFromPeer(peer) {
    if (!peer || pullingOverride) return;
    pullingOverride = true;
    triggerOverrideAnim('pull', peer.name, peerCover(peer));
    window.Bridge.toast((peer.name || L('다른 기기')) + L('에서 재생을 가져오는 중…'));
    window.Bridge.invoke('override.pull', {
      peerId: peer.id,
      host: peer.host,
      port: peer.port,
      acctTag: peer.acctTag
    }).then(function (resp) {
      pullingOverride = false;
      if (resp && resp.ok === false) throw new Error(resp.error || L('가져올 곡이 없어요'));
      // current peers answer with the song itself; older ones send it back as a normal handoff
      if (resp && resp.track) {
        handleIncomingOverride(Object.assign({}, resp, {
          senderName: peer.name || resp.deviceName,
          senderHost: resp._resolvedHost || peer.host || '',
          senderPort: peer.port || 48393,
          acctTag: peer.acctTag || '',
          senderId: peer.id || '',
          playing: true
        }));
      }
    }).catch(function (e) {
      pullingOverride = false;
      var em = String((e && e.message) || '');
      // a reset / unanswered connection: the other device's Prism is asleep in the background (Android 15+ freezes it)
      if (/강제로 끊|forcibly closed|응답이 늦|timed out|연결할 수 없|refused|Unreachable/i.test(em)) em = L('상대 기기의 프리즘이 응답하지 않아요. 그 기기에서 프리즘을 한 번 열어 주세요 (9.5 B1A3 이상은 백그라운드에서도 받아요)');
      window.Bridge.toast(L('이어받기 실패: ') + (em || L('연결 오류')));
    });
  }

  function findPeerById(list, peerId) {
    if (!Array.isArray(list) || !peerId) return null;
    for (var i = 0; i < list.length; i++) {
      if (list[i] && list[i].id === peerId) return list[i];
    }
    return null;
  }

  function handlePullById(peerId) {
    var pid = String(peerId || '').trim();
    if (!pid) return;
    if (!(window.Bridge.prefs && window.Bridge.prefs.overrideEnabled === true)) {
      window.Bridge.toast(L('오버라이드 설정이 꺼져 있어요'));
      return;
    }
    var pr = findPeerById(overridePeers, pid);
    if (pr && pr.online !== false) { pullFromPeer(pr); return; }
    window.Bridge.invoke('override.peers').then(function (peers) {
      if (Array.isArray(peers)) overridePeers = peers;
      var found = findPeerById(overridePeers, pid);
      if (found && found.online !== false) { pullFromPeer(found); return; }
      return window.Bridge.invoke('override.probe').then(function () {
        return new Promise(function (resolve) { setTimeout(resolve, 650); });
      }).then(function () {
        return window.Bridge.invoke('override.peers');
      }).then(function (ps2) {
        if (Array.isArray(ps2)) overridePeers = ps2;
        var found2 = findPeerById(overridePeers, pid);
        if (found2 && found2.online !== false) pullFromPeer(found2);
        else window.Bridge.toast(L('해당 기기에서 재생 중인 곡을 찾지 못했어요'));
      });
    }).catch(function () {
      window.Bridge.toast(L('해당 기기에서 재생 중인 곡을 찾지 못했어요'));
    });
  }

  function bindControls() {
    if ($('remote-cd-pill')) {
      $('remote-cd-pill').addEventListener('click', function () {
        var pr = activeRemoteCdPeer;
        if (pr) pullFromPeer(pr);
      });
    }
    bindMiniBar();

    bindStageButtons();

    bindQueueButtons();

    bindCoverOverrideDrag();

    window.Motion.bind({
      isOpen: function () { return npOpen; },
      canOpen: function () { return !npOpen && !!currentTrack; },
      hold: function () { openNowPlaying(null, true); },
      release: function (open, speed) { if (open) runSheetTransition(true, speed); else closeNowPlaying(speed); },
      canSwipe: function () { return !!currentTrack && !adShowing && !waveDragging; },
      neighbour: neighbour,
      skip: function (forward) { if (forward) next(); else prev(); },
      slow: function () { return !!currentTrack && currentTrack.source === 'spotify'; },
      badge: function (el, src) { renderSourceBadge(el, src); }
    });

    $('np-pane-seg').addEventListener('click', function (e) {
      var button = e.target.closest('.np-bp-btn');
      if (!button) return;
      setNpPane(button.getAttribute('data-pane'));
    });

    bindLyricButtons();
    bindImmersive();

    // Seekbar drag / hover
    bindSeekWave();
  }

  function bindMiniBar() {
    window.Bridge.on('local.loop', drawLoopMarks);
    $('mini-window-btn').innerHTML = window.Icons.svg('miniWindow');
    $('mini-window-btn').addEventListener('click', function () { window.MiniWindow.toggle(); });
    $('mini-open-trigger').addEventListener('click', function () { openNowPlaying(); });
    $('mini-play').addEventListener('click', togglePlay);
    $('mini-prev').addEventListener('click', prev);
    $('mini-next').addEventListener('click', function () { next(false); });
    $('mini-shuffle').addEventListener('click', toggleShuffle);
    $('mini-repeat').addEventListener('click', cycleRepeat);
    $('mini-lyrics-btn').addEventListener('click', function () { openNowPlaying('lyrics'); });
    $('mini-queue-btn').addEventListener('click', function () { openNowPlaying('queue'); });
    if ($('mini-device-btn')) $('mini-device-btn').addEventListener('click', openDeviceSheet);
    if ($('mini-vol-btn')) {
      $('mini-vol-btn').addEventListener('click', function (e) {
        e.stopPropagation();
        var popover = $('mini-vol-pop');
        if (popover) popover.classList.toggle('is-open');
      });
    }
    if ($('mini-vol-slider')) {
      $('mini-vol-slider').addEventListener('input', function (e) {
        var value = Number(e.target.value);
        e.target.style.setProperty('--pct', value + '%');
        setVolume(value / 100);
      });
    }
    document.addEventListener('pointerdown', function (e) {
      var popover = $('mini-vol-pop');
      var button = $('mini-vol-btn');
      if (popover && popover.classList.contains('is-open') && !popover.contains(e.target) && (!button || !button.contains(e.target))) {
        popover.classList.remove('is-open');
      }
    });
    $('mini-more-btn').addEventListener('click', function (e) { openTrackMenu(e.currentTarget); });

    $('mini-progress-track').addEventListener('click', function (e) {
      if (!durMs) return;
      var rect = e.currentTarget.getBoundingClientRect();
      seek(Math.max(0, Math.min(1, (e.clientX - rect.left) / rect.width)) * durMs);
    });
  }

  function bindStageButtons() {
    $('np-close').addEventListener('click', closeNowPlaying);
    if ($('np-close-btn')) $('np-close-btn').addEventListener('click', function (e) { e.stopPropagation(); closeNowPlaying(); });
    $('np-play').addEventListener('click', togglePlay);
    $('np-prev').addEventListener('click', prev);
    $('np-next').addEventListener('click', function () { next(false); });
    $('np-shuffle').addEventListener('click', toggleShuffle);
    $('np-repeat').addEventListener('click', cycleRepeat);
    if ($('np-cap-shuf')) $('np-cap-shuf').addEventListener('click', toggleShuffle);
    if ($('np-cap-rep')) $('np-cap-rep').addEventListener('click', cycleRepeat);
    if ($('np-cap-auto')) $('np-cap-auto').classList.toggle('is-on', autoplayOn());
    if ($('np-cap-auto')) $('np-cap-auto').addEventListener('click', function () {
      window.Bridge.prefs.autoplay = !autoplayOn();
      window.Bridge.savePrefs();
      $('np-cap-auto').classList.toggle('is-on', autoplayOn());
      window.Bridge.toast(autoplayOn() ? L('자동 재생 켜짐') : L('자동 재생 꺼짐'));
    });

    if ($('np-top-vol-mute')) $('np-top-vol-mute').addEventListener('click', toggleMute);
    $('np-one-mute').addEventListener('click', toggleMute);
    [$('np-top-vol-slider'), $('np-one-vol-slider')].forEach(function (slider) {
      slider.addEventListener('input', function (e) {
        var value = Number(e.target.value);
        e.target.style.setProperty('--pct', value + '%');
        setVolume(value / 100);
      });
    });
    bindOneButtons();
    if ($('np-top-device')) $('np-top-device').addEventListener('click', openDeviceSheet);

    if ($('np-like-btn')) $('np-like-btn').addEventListener('click', toggleLikeCurrent);
    if ($('np-g-like')) $('np-g-like').addEventListener('click', toggleLikeCurrent);
    if ($('np-more-btn')) $('np-more-btn').addEventListener('click', function (e) { openTrackMenu(e.currentTarget); });
    if ($('np-g-more')) $('np-g-more').addEventListener('click', function (e) { openTrackMenu(e.currentTarget); });
    if ($('np-device-pill')) $('np-device-pill').addEventListener('click', openDeviceSheet);
    if ($('np-g-device-pill')) $('np-g-device-pill').addEventListener('click', openDeviceSheet);
    if ($('np-ad-skip')) $('np-ad-skip').addEventListener('click', function () { window.YouTubeMusic.skipAd(); });
  }

  /** The G style's own buttons round the player; they do what the other styles' pills do. */
  function bindOneButtons() {
    document.querySelector('.np-one-top').addEventListener('click', function (e) { e.stopPropagation(); });   // the bar under it closes the player
    $('np-one-eq').addEventListener('click', function () { closeNowPlaying(); window.App.pushView('settings_sub', { key: 'eq' }); });
    $('np-one-more').addEventListener('click', function (e) { openTrackMenu(e.currentTarget); });
    $('np-one-queue').addEventListener('click', function () { setNpPane(npPane === 'queue' ? 'cover' : 'queue'); });
    $('np-one-lyrics').addEventListener('click', function () { setNpPane('lyrics'); });
    $('np-one-like').addEventListener('click', function (e) {
      toggleLikeCurrent();
      if (currentTrack && likedIds.has(currentTrack.id)) window.One.hearts(e.currentTarget);
    });
    $('np-one-device').addEventListener('click', openDeviceSheet);
    $('np-one-plus').addEventListener('click', function () { if (currentTrack) window.Unified.openAddSheet(currentTrack); });
    ['wheel', 'pointerdown'].forEach(function (what) {
      $('np-lyrics-panel').addEventListener(what, function (e) { if (window.One.on()) window.One.read(e.currentTarget); }, { passive: true });
    });
  }

  function bindQueueButtons() {
    if ($('np-go-context')) $('np-go-context').addEventListener('click', function () {
      closeNowPlaying();
      if (contextNav && contextNav.view) window.App.pushView(contextNav.view, contextNav.params || {});
      else window.App.navigate('songs');
    });
    if ($('np-q-pick')) $('np-q-pick').addEventListener('click', function () { if (queuePicked) endQueuePick(); else startQueuePick(); });
    if ($('np-q-save')) $('np-q-save').addEventListener('click', function () {
      if (!queue.length) return;
      var playlist = window.Unified.create((contextName || L('재생 대기열')) + L(' 믹스'), '');
      queue.forEach(function (t) { window.Unified.addTrack(playlist.id, t); });
      window.Bridge.toast(L('공용 플레이리스트로 저장했어요 (') + Ln(queue.length, L('곡)')));
    });
    if ($('np-q-clear')) $('np-q-clear').addEventListener('click', function () {
      if (currentTrack && queue.length < 2) return;
      var before = queue.slice(), at = queueIdx;
      if (currentTrack) { queue = [queue[queueIdx] || currentTrack]; queueIdx = 0; } else { queue = []; queueIdx = -1; }
      renderQueuePanel();
      saveSessionSoon();
      pushOverrideSnapshot();
      offerQueueUndo(L('대기열을 비웠어요'), before, at);
    });

    $('np-artist').addEventListener('click', function () {
      if (!currentTrack) return;
      closeNowPlaying();
      window.App.openArtistFromTrack(currentTrack);
    });
  }

  function bindLyricButtons() {
    $('np-sync-minus').addEventListener('click', function () { adjustLyricsOffset(-0.1); });
    $('np-sync-plus').addEventListener('click', function () { adjustLyricsOffset(0.1); });
    $('np-lyrics-refresh').addEventListener('click', function () { loadLyrics(true); });
    if ($('np-lyrics-edit')) $('np-lyrics-edit').addEventListener('click', function () { openLocalLyricsSheet(currentTrack); });
    // B1A1/B1A2/B1C2: circular source button next to translate, strip collapses lyrics when expanded
    if ($('np-lyrics-provider')) $('np-lyrics-provider').addEventListener('click', function (e) { openLyricsSourcePicker($('np-lyr-source') || e.currentTarget); });
    if ($('np-lyr-source')) $('np-lyr-source').addEventListener('click', function (e) {
      e.stopPropagation();
      openLyricsSourcePicker(e.currentTarget);
    });
    if ($('np-lyr-strip')) $('np-lyr-strip').addEventListener('click', function () {
      if (npPane === 'lyrics') setNpPane('cover'); else setNpPane('lyrics');
    });
    if ($('np-lyr-roman')) $('np-lyr-roman').addEventListener('click', function () { toggleLyricExtra('roman'); });
    if ($('np-lyr-trans')) $('np-lyr-trans').addEventListener('click', function () { toggleLyricExtra('trans'); });
  }

  function bindImmersive() {
    (function () {
      var np = $('now-playing');
      if (!np) return;
      ['mousemove', 'mousedown', 'keydown'].forEach(function (event) {
        np.addEventListener(event, function (e) {
          // in the queue the pointer is needed to pick a song: only scrolling back, or leaving the list, calls the controls
          if (npPane === 'queue' && immersive && e.target.closest && e.target.closest('#np-queue-panel')) return;
          lyricActivity();
        }, { passive: true });
      });
      // Item 3: On PC, keep player controls visible at all times when lyrics or queue pane is open
      var queuePanel = $('np-queue-panel'), qTop = 0, qAcc = 0, qH = 0;
      if (queuePanel) queuePanel.addEventListener('scroll', function () {
        var d = queuePanel.scrollTop - qTop;
        qTop = queuePanel.scrollTop;
        if (qH !== queuePanel.clientHeight) { qH = queuePanel.clientHeight; qAcc = 0; return; }
        if (npPane === 'queue' || npPane === 'lyrics') return;
        qAcc = (qAcc > 0) === (d > 0) ? qAcc + d : d;
        if (qAcc > 26) setImmersive(true);
        else if (qAcc < -26) setImmersive(false);
      }, { passive: true });
      var lyricsPanel = $('np-lyrics-panel');
      if (lyricsPanel) lyricsPanel.addEventListener('wheel', function (e) {
        if (npPane === 'lyrics' || npPane === 'queue') return;
        if (e.deltaY > 4) setImmersive(true);
        else if (e.deltaY < -4) lyricActivity();
      }, { passive: true });
    })();
  }

  function bindSeekWave() {
    var waveWrap = $('np-wave-wrap');
    function seekFromEvt(e) {
      if (!durMs) return;
      var rect = waveWrap.getBoundingClientRect();
      var pad = 10;
      var f = Math.max(0, Math.min(1, (e.clientX - rect.left - pad) / Math.max(10, rect.width - pad * 2)));
      posMs = f * durMs;
      lastTickTs = performance.now();
      seek(posMs);
    }
    waveWrap.addEventListener('pointerenter', function () { seekHover = true; syncLoops(); });
    waveWrap.addEventListener('pointerleave', function () { seekHover = false; });
    waveWrap.addEventListener('pointerdown', function (e) {
      waveDragging = true;
      syncLoops();
      try { waveWrap.setPointerCapture(e.pointerId); } catch (_) {}
      seekFromEvt(e);
    });
    waveWrap.addEventListener('pointermove', function (e) { if (waveDragging) seekFromEvt(e); });
    waveWrap.addEventListener('pointerup', function () { waveDragging = false; });
    waveWrap.addEventListener('pointercancel', function () { waveDragging = false; });
  }

  // ---- Cross-Platform Playback Control ----
  function stopOtherEngines(keep) {
    if (keep !== 'local') window.LocalMusic.stop();
    if (keep !== 'ytm') window.YouTubeMusic.stop();
    if (keep !== 'tidal' && window.Tidal) window.Tidal.stop();
    if (keep !== 'spotify' && window.Spotify.isConnected()) window.Spotify.pause();
  }

  function collectOverrideAccounts() {
    var acc = [];
    if (window.Spotify && window.Spotify.isConnected() && window.Spotify.profile && window.Spotify.profile.id) {
      acc.push('sp:' + String(window.Spotify.profile.id).trim().toLowerCase());
    }
    if (window.YouTubeMusic && window.YouTubeMusic.isSignedIn()) {
      var cands = [
        (window.App && window.App.ytmAccountHandle) || '',
        (window.App && window.App.ytmAccountName) || ''
      ];
      for (var yi = 0; yi < cands.length; yi++) {
        var yh = String(cands[yi] || '').trim().replace(/^@+/, '').toLowerCase();
        if (yh && acc.indexOf('ytm:' + yh) < 0) acc.push('ytm:' + yh);
      }
    }
    if (window.Tidal && window.Tidal.isConnected() && window.Tidal.profile && window.Tidal.profile.id) {
      var tk = 'tidal:' + String(window.Tidal.profile.id).trim().toLowerCase();
      if (acc.indexOf(tk) < 0) acc.push(tk);
    }
    acc.push('prism:shared');
    return acc;
  }

  function buildOverrideWindow(srcQ, curTr, fallbackIdx) {
    if (!curTr) return { list: [], index: 0 };
    var list = Array.isArray(srcQ) ? srcQ : [];
    var matchIdx = -1;
    var curRaw = String(curTr.rawId || curTr.id || '').replace(/^(ytm:|spotify:track:|sp:)/, '');
    for (var i = 0; i < list.length; i++) {
      var x = list[i];
      if (!x) continue;
      if (x === curTr || (curTr.id && x.id === curTr.id) || (curRaw && String(x.rawId || x.id || '').replace(/^(ytm:|spotify:track:|sp:)/, '') === curRaw)) {
        matchIdx = i;
        break;
      }
    }
    if (matchIdx < 0 && fallbackIdx >= 0 && fallbackIdx < list.length) matchIdx = fallbackIdx;
    if (matchIdx < 0 || !list.length) return { list: [curTr], index: 0 };
    var start = Math.max(0, matchIdx - 5);
    var slice = list.slice(start, start + 30);
    return { list: slice, index: matchIdx - start };
  }

  function isPlayingLocally() {
    if (!playing || !currentTrack) return false;
    var isRemoteSp = currentTrack.source === 'spotify'
      && window.Spotify && window.Spotify.activeDeviceId
      && window.Spotify.activeDeviceId !== window.Spotify.sdkDeviceId
      && remoteConnectName;
    return !isRemoteSp;
  }

  function pushOverrideSnapshot() {
    var en = !!(window.Bridge.prefs && window.Bridge.prefs.overrideEnabled === true);
    if (!en) return;
    if (!currentTrack) {
      window.Bridge.invoke('override.snapshot', {
        source: '',
        track: null,
        queue: [],
        queueIndex: 0,
        positionMs: 0,
        playing: false
      }).catch(function () {});
      return;
    }
    var win = buildOverrideWindow(queue, currentTrack, queueIdx);
    window.Bridge.invoke('override.snapshot', {
      source: currentTrack.source || '',
      track: currentTrack,
      queue: win.list,
      queueIndex: win.index,
      positionMs: Math.round(posMs || 0),
      playing: isPlayingLocally()
    }).catch(function () {});
  }

  function syncOverrideConfig() {
    var en = !!(window.Bridge.prefs && window.Bridge.prefs.overrideEnabled === true);
    var acc = en ? collectOverrideAccounts() : [];
    var devName = (window.Bridge.prefs && window.Bridge.prefs.overrideDeviceName) || (window.Bridge.info && window.Bridge.info.machine) || 'Prism PC';
    var ownFf = (window.Bridge.prefs && window.Bridge.prefs.overrideDeviceIcon) || 'pc';
    var ch = (window.Bridge.prefs && window.Bridge.prefs.overrideCustomHosts) || '';
    window.Bridge.invoke('override.config', {
      enabled: en,
      accounts: acc,
      deviceName: devName,
      ff: ownFf,
      ownName: (window.Bridge.prefs && window.Bridge.prefs.overrideDeviceName) || '',
      src: (currentTrack && currentTrack.source) || '',
      playing: !!playing,
      customHosts: ch
    }).catch(function () {});
    if (!en) {
      overrideRemote = null;
      overridePeers = [];
      clearInterval(overrideSnapTimer);
      overrideSnapTimer = 0;
      updateDevicePillLabel();
      updateRemoteCdPill();
    } else {
      pushOverrideSnapshot();
      updateRemoteCdPill();
      if (!overrideSnapTimer) {
        overrideSnapTimer = setInterval(function () { if (playing && overridePeers.length > 0) pushOverrideSnapshot(); }, 2500);
      }
    }
  }

  function getActiveRemotePeer() {
    if (window.Bridge.prefs && window.Bridge.prefs.overrideEnabled !== true) return null;
    if (!Array.isArray(overridePeers) || !overridePeers.length) return null;
    for (var i = 0; i < overridePeers.length; i++) {
      var pr = overridePeers[i];
      if (!pr || pr.online === false || !pr.playing) continue;
      var src = String(pr.src || pr.source || '').toLowerCase();
      if (pr.streamable === true || src === 'spotify' || src === 'ytm' || src === 'tidal' || src === 'local') return pr;
    }
    return null;
  }

  // B1C3: a song stored on the other device has no web address for its cover, so the picture is asked for once
  var peerCoverKey = '', peerCoverUrl = '';
  function peerCover(peer) {
    if (peer.trackArt) return peer.trackArt;
    if (peer.source !== 'local' || !peer.trackId || !peer.host) return '';
    var key = peer.id + '|' + peer.trackId;
    if (key === peerCoverKey) return peerCoverUrl;
    peerCoverKey = key;
    peerCoverUrl = '';
    window.Bridge.invoke('override.send', {
      peerId: peer.id, host: peer.host, port: peer.port, acctTag: peer.acctTag, payload: { cmd: 'now_art', trackId: peer.trackId }
    }).then(function (resp) {
      if (key !== peerCoverKey || !resp || !resp.ok || !/^[A-Za-z0-9+/=]+$/.test(resp.data || '')) return;
      peerCoverUrl = 'data:image/jpeg;base64,' + resp.data;
      updateRemoteCdPill();
    }).catch(function () {});
    return '';
  }

  function updateRemoteCdPill() {
    var peer = (!isPlayingLocally()) ? getActiveRemotePeer() : null;
    activeRemoteCdPeer = peer;
    var pill = $('remote-cd-pill');
    var img = $('remote-cd-img');
    var ph = $('remote-cd-ph');
    var mini = $('mini-player');
    if (pill) {
      if (peer) {
        var art = peerCover(peer);
        if (img) {
          img.onerror = function () {
            img.classList.remove('has-img');
            img.removeAttribute('src');
            if (ph) { ph.innerHTML = window.Icons.svg('music'); ph.classList.remove('is-hidden'); }
          };
          if (art) {
            img.src = art;
            img.classList.add('has-img');
            if (ph) ph.classList.add('is-hidden');
          } else {
            img.removeAttribute('src');
            img.classList.remove('has-img');
            if (ph) { ph.innerHTML = window.Icons.svg('music'); ph.classList.remove('is-hidden'); }
          }
        }
        pill.title = (peer.name || L('다른 기기')) + (peer.trackTitle ? (' · ' + peer.trackTitle) : '') + L(' 재생 중 — 클릭하여 이 기기로 이어받기');
        pill.classList.remove('is-hidden');
      } else {
        pill.classList.add('is-hidden');
      }
    }
    if (mini) {
      mini.classList.toggle('is-hidden', !currentTrack || !!peer);
    }
  }

  function triggerOverrideAnim(mode, peerName, artUrl) {
    var fx = $('override-fx');
    if (!fx) return;
    clearTimeout(overrideFxTimer);
    var img = $('ov-art'), ph = $('ov-art-ph'), badge = $('ov-badge'), label = $('ov-label');
    if (img && ph) {
      if (artUrl) {
        img.src = artUrl; img.classList.add('has-img'); ph.classList.add('is-hidden');
      } else {
        img.removeAttribute('src'); img.classList.remove('has-img'); ph.classList.remove('is-hidden'); ph.innerHTML = window.Icons.svg('music');
      }
    }
    if (badge) badge.innerHTML = window.Icons.svg('override');
    var nm = peerName || L('다른 기기');
    if (label) {
      label.textContent = mode === 'receive' ? (nm + L('에서 오버라이드됨'))
        : (mode === 'pull' ? (nm + L('에서 끌어오는 중...')) : (nm + L('으로 오버라이드')));
    }
    fx.classList.remove('is-open', 'is-send', 'is-receive', 'is-pull');
    void fx.offsetWidth;
    fx.classList.add('is-open', mode === 'receive' ? 'is-receive' : (mode === 'pull' ? 'is-pull' : 'is-send'));
    fx.setAttribute('aria-hidden', 'false');
    overrideFxTimer = setTimeout(function () {
      fx.classList.remove('is-open', 'is-send', 'is-receive', 'is-pull');
      fx.setAttribute('aria-hidden', 'true');
    }, mode === 'pull' ? 2400 : 1500);
  }

  // Item 11: Radial Override Handoff Overlay on PC (Ctrl+Shift+O, 2-finger touch swipe up, or menu)
  var radialOpen = false;
  function closeRadialOverride() {
    var ov = $('np-radial-override');
    if (!ov) return;
    radialOpen = false;
    ov.classList.add('is-hidden');
    ov.setAttribute('aria-hidden', 'true');
  }
  function openRadialOverride() {
    var ov = $('np-radial-override'), cover = $('np-rad-cover'), nodes = $('np-rad-nodes'), empty = $('np-rad-empty');
    if (!ov || !cover || !nodes) return;
    radialOpen = true;
    var artUrl = (currentTrack && (currentTrack.art || currentTrack.artSmall)) || '';
    cover.classList.remove('is-sucking');
    cover.style.transform = '';
    cover.style.backgroundImage = artUrl ? ('url("' + artUrl.replace(/"/g, '\\"') + '")') : 'none';
    nodes.innerHTML = '';
    var peers = (overridePeers || []).filter(function (p) { return p && p.online !== false; });
    if (empty) empty.classList.toggle('is-hidden', peers.length > 0);
    var retryBtn = $('np-rad-retry');
    if (retryBtn) retryBtn.onclick = function (e) { e.stopPropagation(); window.Bridge.invoke('override.probe').catch(function () {}); };
    ov.classList.remove('is-hidden');
    ov.setAttribute('aria-hidden', 'false');
    var radius = 152;
    peers.slice(0, 8).forEach(function (peer, idx) {
      var angle = -Math.PI / 2 + (idx * Math.PI * 2) / Math.min(8, peers.length);
      var tx = Math.cos(angle) * radius;
      var ty = Math.sin(angle) * radius;
      var btn = document.createElement('button');
      btn.type = 'button';
      btn.className = 'np-rad-node';
      var iconName = peer.formFactor === 'phone' ? 'devicePhone' : (peer.formFactor === 'tablet' ? 'deviceTablet' : 'devicePc');
      btn.innerHTML = '<div class="np-rad-node-icon">' + (window.Icons.svg(iconName) || window.Icons.svg('override')) + '</div>'
        + '<span class="np-rad-node-label">' + window.Bridge.escapeHtml(peer.name || 'Prism') + '</span>';
      btn.onclick = function (ev) {
        ev.stopPropagation();
        cover.classList.add('is-sucking');
        cover.style.transform = 'translate(' + tx.toFixed(1) + 'px,' + ty.toFixed(1) + 'px) scale(0.12)';
        setTimeout(function () {
          closeRadialOverride();
          sendOverrideToPeer(peer);
        }, 430);
      };
      nodes.appendChild(btn);
      setTimeout(function () {
        btn.style.transform = 'translate(' + tx.toFixed(1) + 'px,' + ty.toFixed(1) + 'px) scale(1)';
        btn.classList.add('is-in');
      }, 40 + idx * 45);
    });
    ov.onclick = function () { closeRadialOverride(); };
  }
  window.addEventListener('keydown', function (ev) {
    if (!npOpen) return;
    if (radialOpen && ev.key === 'Escape') { closeRadialOverride(); ev.stopPropagation(); }
    else if (ev.ctrlKey && ev.shiftKey && (ev.key === 'O' || ev.key === 'o')) { openRadialOverride(); ev.preventDefault(); }
  });
  (function bindTwoFingerRadial() {
    var wrap = $('np-art-wrap');
    if (!wrap) return;
    var sy = 0, st = 0, active = false;
    wrap.addEventListener('touchstart', function (ev) {
      if (ev.touches.length === 2) {
        sy = (ev.touches[0].clientY + ev.touches[1].clientY) * 0.5;
        st = performance.now();
        active = true;
      }
    }, { passive: true });
    wrap.addEventListener('touchmove', function (ev) {
      if (!active || ev.touches.length < 2) return;
      var cy = (ev.touches[0].clientY + ev.touches[1].clientY) * 0.5;
      var dy = cy - sy;
      var dt = Math.max(1, performance.now() - st);
      if (dy < -88 || (dy < -48 && (Math.abs(dy) / dt) > 0.55)) {
        active = false;
        openRadialOverride();
      }
    }, { passive: true });
    wrap.addEventListener('touchend', function () { active = false; }, { passive: true });
  })();

  function stopLocalForOverride() {
    if (!currentTrack) return;
    playing = false;
    if (currentTrack.source === 'local') window.LocalMusic.stop();
    else if (currentTrack.source === 'ytm') window.YouTubeMusic.stop();
    else if (currentTrack.source === 'tidal' && window.Tidal) window.Tidal.stop();
    else if (currentTrack.source === 'spotify') window.Spotify.pauseSdkOnly();
  }

  function finishOverrideSenderIdle() {
    clearTimeout(ovSuckTimer);
    ovSuckTimer = 0;
    overrideHandedOff = true;
    overrideRemote = null;
    stopLocalForOverride();
    currentTrack = null;
    queue = [];
    queueIdx = -1;
    playing = false;
    posMs = 0;
    durMs = 0;
    adShowing = false;
    var dest = $('np-ov-dest');
    if (dest) dest.classList.add('is-hidden');
    if ($('np-art-wrap')) $('np-art-wrap').classList.remove('is-ov-lifting');
    closeNowPlaying();
    updateTrackVisuals();
    pushOverrideSnapshot();
    updateRemoteCdPill();
  }

  function runOverrideSuckOut(targetName, targetIcon, targetRect, fromGhost) {
    clearTimeout(ovSuckTimer);
    var wrap = $('np-art-wrap');
    var ghost = $('np-drag-ghost');
    var ghostImg = $('np-drag-ghost-img');
    var dest = $('np-ov-dest');
    var destIco = $('np-ov-dest-ico');
    var destLbl = $('np-ov-dest-lbl');
    var icoName = targetIcon || 'devicePhone';

    if (ghost && targetRect && isFinite(targetRect.cx) && isFinite(targetRect.cy)) {
      if (!fromGhost && wrap) {
        showDragGhost(wrap, ghost, ghostImg);
      }
      if (wrap) wrap.classList.add('is-ov-lifting');
      void ghost.offsetWidth;
      ghost.classList.add('is-sucking');
      ghost.style.left = targetRect.cx + 'px';
      ghost.style.top = targetRect.cy + 'px';
      ghost.style.transform = 'translate(-50%, -50%) scale(0.08)';
      setTimeout(function () {
        ghost.classList.remove('is-open', 'is-sucking');
        ghost.style.transform = '';
      }, 390);
    }

    if (dest && destIco && destLbl) {
      if ($('np-art')) { $('np-art').classList.remove('has-img'); $('np-art').removeAttribute('src'); }
      if ($('np-art-ph')) $('np-art-ph').classList.add('is-hidden');
      destIco.innerHTML = window.Icons.svg(icoName);
      destLbl.textContent = (targetName || L('다른 기기')) + L('으로 보냄');
      dest.classList.remove('is-hidden');
      dest.setAttribute('aria-hidden', 'false');
    }
    ovSuckTimer = setTimeout(function () {
      finishOverrideSenderIdle();
    }, 950);
  }

  function showDragGhost(wrap, ghost, ghostImg) {
    var wrapRect = wrap.getBoundingClientRect();
    if (currentTrack && currentTrack.art) { ghostImg.src = currentTrack.art; ghostImg.style.display = 'block'; }
    else { ghostImg.removeAttribute('src'); ghostImg.style.display = 'none'; }
    ghost.classList.remove('is-sucking');
    ghost.style.left = (wrapRect.left + wrapRect.width / 2) + 'px';
    ghost.style.top = (wrapRect.top + wrapRect.height / 2) + 'px';
    ghost.style.transform = 'translate(-50%, -50%) scale(1)';
    ghost.classList.add('is-open');
  }

  var pendingOvTargetId = '';
  var pendingOvTrackId = '';
  var pendingOvUntilMs = 0;
  var pendingOvSuckOpts = null;

  function clearPendingOfflineOverride() {
    pendingOvTargetId = '';
    pendingOvTrackId = '';
    pendingOvUntilMs = 0;
    pendingOvSuckOpts = null;
  }

  function checkPendingOfflineOverride(peers) {
    if (!pendingOvTargetId || !Array.isArray(peers) || !currentTrack) return;
    if (Date.now() > pendingOvUntilMs || pendingOvTrackId !== currentTrack.id) {
      clearPendingOfflineOverride();
      return;
    }
    var hit = peers.find(function (pr) { return pr && pr.online !== false && pr.id === pendingOvTargetId; });
    if (hit) {
      var opts = pendingOvSuckOpts;
      clearPendingOfflineOverride();
      sendOverrideToPeer(hit, opts);
    }
  }

  function stopAndClearMediaSession() {
    playing = false;
    clearPendingOfflineOverride();
    if (currentTrack) {
      if (currentTrack.source === 'local') window.LocalMusic.stop();
      else if (currentTrack.source === 'ytm') window.YouTubeMusic.stop();
      else if (currentTrack.source === 'tidal' && window.Tidal) window.Tidal.stop();
      else if (currentTrack.source === 'spotify') window.Spotify.pauseSdkOnly();
    }
    if ('mediaSession' in navigator) {
      try { navigator.mediaSession.metadata = null; navigator.mediaSession.playbackState = 'none'; } catch (_) {}
    }
    lastSmtcKey = '';
    window.Bridge.invoke('smtc.clear').catch(function () {});
    syncTransportUI();
    pushOverrideSnapshot();
    updateRemoteCdPill();
  }

  function formatPeerSubLabel(peer) {
    var formFactorName = (peer && peer.formFactor) || '';
    var plat = (peer && peer.platform) || '';
    var platLabel = (formFactorName === 'watch' || plat === 'wearos') ? 'Wear OS'
      : (plat === 'googlebook' ? 'Googlebook OS'
      : (formFactorName === 'foldable' ? 'Foldable'
      : (formFactorName === 'tablet' ? 'Tablet'
      : (formFactorName === 'tv' ? 'TV'
      : (plat === 'windows' ? 'Windows PC'
      : (plat === 'linux' ? 'Linux PC' : 'Android Phone'))))));
    return (peer && peer.online === false) ? (platLabel + L(' · 앱 꺼짐 (대기)')) : (platLabel + ' · ' + (currentTrack && currentTrack.source === 'local' ? 'Music Share' : L('오버라이드')));
  }

  function sendOverrideToPeer(peer, suckOpts) {
    if (!peer || !currentTrack) return Promise.resolve(false);
    var src = currentTrack.source || 'local';
    if (src !== 'spotify' && src !== 'ytm' && src !== 'tidal' && src !== 'local') {
      window.Bridge.toast(L('이 소스는 오버라이드할 수 없어요'));
      return Promise.resolve(false);
    }
    var curPos = Math.round(posMs || 0);
    var win = buildOverrideWindow(queue, currentTrack, queueIdx);
    var prepShare = registerShareIfLocal(src, win);
    var wasOffline = peer.online === false;
    var tidSnapshot = currentTrack.id;
    return prepShare.then(function (shareMeta) {
      var payload = overridePayload(src, curPos, win, shareMeta);
      return window.Bridge.invoke('override.send', {
        peerId: peer.id,
        host: peer.host,
        port: peer.port,
        acctTag: peer.acctTag,
        payload: payload
      });
    }).then(function (resp) {
      if (!resp || !resp.ok) throw new Error((resp && resp.error) || L('전송 실패'));
      clearPendingOfflineOverride();
      showHandedOff(peer, suckOpts, resp);
      return true;
    }).catch(function (e) {
      if (wasOffline && peer.id) {
        pendingOvTargetId = peer.id;
        pendingOvTrackId = tidSnapshot;
        pendingOvUntilMs = Date.now() + 30000;
        pendingOvSuckOpts = suckOpts || null;
        window.Bridge.invoke('override.probe').catch(function () {});
        window.Bridge.toast((peer.name || L('대상 기기')) + L('의 프리즘 앱이 꺼져 있어요. 30초 안에 앱을 열면 자동으로 이어집니다.'));
      } else {
        window.Bridge.toast(L('오버라이드 실패: ') + ((e && e.message) || L('연결 오류')));
      }
      return false;
    });
  }

  function registerShareIfLocal(src, win) {
    var prepShare = Promise.resolve(null);
    if (src === 'local') {
      if (currentTrack.shareMeta) {
        prepShare = Promise.resolve(currentTrack.shareMeta);
      } else {
        var tids = win.list.map(function (x) { return (x && (x.rawId || x.id)) || ''; }).filter(Boolean);
        prepShare = window.Bridge.invoke('localShare.registerHost', { trackIds: tids });
      }
    }
    return prepShare;
  }

  function overridePayload(src, curPos, win, shareMeta) {
    var normList = win.list.map(function (track) {
      if (!track || src !== 'local') return track;
      return Object.assign({}, track, {
        art: '',
        originDeviceId: track.originDeviceId || (shareMeta && shareMeta.peerId) || '',
        originTrackId: track.originTrackId || track.rawId || track.id
      });
    });
    var curPayloadTrack = normList[win.index] || Object.assign({}, currentTrack, src === 'local' ? { art: '' } : {});
    var payload = {
      cmd: 'override',
      source: src,
      track: curPayloadTrack,
      queue: normList,
      queueIndex: win.index,
      positionMs: curPos,
      playing: true
    };
    if (shareMeta) payload.share = shareMeta;
    return payload;
  }

  function showHandedOff(peer, suckOpts, resp) {
    var targetName = resp.deviceName || peer.name || L('다른 기기');
    var peerIco = window.Icons.connectDeviceIcon
      ? window.Icons.connectDeviceIcon(targetName, peer.platform, peer.formFactor)
      : 'devicePhone';
    stopLocalForOverride();
    var wrapRect = $('np-art-wrap') ? $('np-art-wrap').getBoundingClientRect() : null;
    var tRect = (suckOpts && suckOpts.rect) || (wrapRect ? { cx: wrapRect.left + wrapRect.width / 2, cy: Math.max(40, wrapRect.top - 48) } : { cx: window.innerWidth / 2, cy: 64 });
    runOverrideSuckOut(targetName, peerIco, tRect, !!(suckOpts && suckOpts.fromGhost));
  }

  function sendRemoteControl(action, arg) {
    if (!overrideRemote) return Promise.resolve(null);
    return window.Bridge.invoke('override.control', {
      host: overrideRemote.host,
      port: overrideRemote.port,
      acctTag: overrideRemote.acctTag,
      payload: { cmd: 'control', action: action, arg: arg || 0 }
    }).catch(function () { return null; });
  }

  function reclaimFromRemote() {
    if (!overrideRemote) return Promise.resolve(false);
    var targetName = overrideRemote.peerName || L('다른 기기');
    return sendRemoteControl('reclaim', 0).then(function (resp) {
      overrideRemote = null;
      updateDevicePillLabel();
      if (resp && resp.track && resp.track.title) {
        var list = Array.isArray(resp.queue) && resp.queue.length ? resp.queue : [resp.track];
        var index = Math.max(0, Math.min(list.length - 1, Number(resp.queueIndex || 0)));
        var seekMs = Math.max(0, Number(resp.positionMs || 0));
        playQueue(list, index, L('오버라이드'), null, seekMs);
        triggerOverrideAnim('receive', targetName, resp.track.art || '');
      } else {
        resume();
      }
      window.Bridge.toast(L('이 기기로 재생을 되돌렸어요'));
      return true;
    });
  }

  function normOverrideTrack(track, fbSrc, remoteShare) {
    if (!track) return null;
    var src = track.source || fbSrc || 'spotify';
    if (src === 'local') {
      return localOverrideTrack(track, remoteShare);
    }
    var raw = String(track.rawId || track.id || track.uri || '').replace(/^(ytm:track:|ytm:|tidal:track:|tidal:|spotify:track:|sp:)/, '');
    if (src === 'ytm' && raw.indexOf('http') === 0) {
      try {
        var yu = new URL(raw);
        var yv = yu.searchParams.get('v') || (yu.hostname === 'youtu.be' ? yu.pathname.replace(/^\/+/, '').split('/')[0] : '');
        if (yv) raw = yv;
      } catch (_) {}
    }
    if (!raw) return null;
    return {
      id: track.id || (src === 'ytm' ? ('ytm:' + raw) : (src === 'tidal' ? ('tidal:' + raw) : ('sp:' + raw))),
      rawId: raw,
      uri: track.uri || (src === 'ytm' ? ('ytm:' + raw) : (src === 'tidal' ? ('tidal:track:' + raw) : ('spotify:track:' + raw))),
      source: src,
      title: track.title || track.name || 'Track',
      artist: track.artist || '',
      album: track.album || '',
      art: sanitizeRemoteArtUrl(track.art),
      duration: Number(track.duration || 0)
    };
  }

  function localOverrideTrack(o, remoteShare) {
    var rawL = String(o.rawId || o.id || o.uri || '');
    if (!rawL) return null;
    // Smart origin return: if we already own this local track on this PC, play directly from disk!
    if (o.originTrackId && window.LocalMusic && Array.isArray(window.LocalMusic.tracks)) {
      var stripped = String(o.originTrackId).replace(/^local:/, '');
      var own = window.LocalMusic.tracks.find(function (lt) { return lt && (lt.rawId === stripped || lt.id === o.originTrackId); });
      if (own) return own;
    }
    if (!remoteShare || !remoteShare.sessionId) return null;
    var token = (window.Bridge.info && window.Bridge.info.token) ? ('?t=' + encodeURIComponent(window.Bridge.info.token)) : '';
    var base = window.Bridge.mediaBase();
    return {
      id: 'lshare:' + remoteShare.sessionId + ':' + rawL,
      rawId: rawL,
      uri: 'lshare://' + (remoteShare.peerId || 'peer') + '/' + rawL,
      source: 'local',
      title: o.title || o.name || 'Track',
      artist: o.artist || '',
      album: o.album || '',
      art: base + '/share-art/' + encodeURIComponent(remoteShare.sessionId) + '/' + encodeURIComponent(rawL) + token,
      shareUrl: base + '/share-audio/' + encodeURIComponent(remoteShare.sessionId) + '/' + encodeURIComponent(rawL) + token,
      shareMeta: remoteShare.rawShare,
      sharePeerName: remoteShare.peerName || L('다른 기기'),
      originDeviceId: o.originDeviceId || remoteShare.peerId || '',
      originTrackId: o.originTrackId || rawL,
      duration: Number(o.duration || 0)
    };
  }

  // Artwork received from another device: short https URL on a known music/artwork CDN only.
  function sanitizeRemoteArtUrl(url) {
    if (typeof url !== 'string' || !url || url.length > 512) return '';
    try {
      var u = new URL(url);
      if (u.protocol !== 'https:' || u.username || u.password) return '';
      var h = u.hostname.toLowerCase();
      var ok = ['.scdn.co', '.spotifycdn.com', '.ytimg.com', '.ggpht.com', '.googleusercontent.com', '.mzstatic.com', '.tidal.com'];
      for (var i = 0; i < ok.length; i++) if (h.endsWith(ok[i]) || h === ok[i].slice(1)) return url;
    } catch (_) {}
    return '';
  }

  function handleIncomingOverride(msg) {
    if (!msg || (window.Bridge.prefs && window.Bridge.prefs.overrideEnabled !== true)) return;
    if (msg.source !== 'spotify' && msg.source !== 'ytm' && msg.source !== 'tidal' && msg.source !== 'local') return;

    var prepRemote = Promise.resolve(null);
    if (msg.source === 'local' && msg.share && msg.share.token) {
      prepRemote = registerRemoteShare(msg);
    }

    prepRemote.then(function (remoteShare) {
      var tr = normOverrideTrack(msg.track, msg.source, remoteShare);
      if (!tr) return;
      overrideHandedOff = false;
      overrideRemote = null;
      if (window.Spotify) {
        window.Spotify.overrideStartGuardUntil = Date.now() + 18000;
        window.Spotify.activeDeviceId = window.Spotify.sdkDeviceId || '';
      }
      remoteConnectName = '';
      remoteConnectType = '';
      var rawQ = Array.isArray(msg.queue) && msg.queue.length ? msg.queue : [msg.track];
      var q = rawQ.map(function (item) { return normOverrideTrack(item, msg.source, remoteShare); }).filter(Boolean);
      if (!q.length) q = [tr];
      var index = Math.max(0, Math.min(q.length - 1, Number(msg.queueIndex || 0)));
      var chosen = q[index];
      if (!chosen || (chosen.rawId !== tr.rawId && chosen.uri !== tr.uri && chosen.id !== tr.id)) {
        var foundIdx = q.findIndex(function (x) { return x && (x.rawId === tr.rawId || x.uri === tr.uri || x.id === tr.id); });
        if (foundIdx >= 0) index = foundIdx;
        else { q.unshift(tr); index = 0; }
      }
      var seekMs = Math.max(0, Number(msg.positionMs || 0));
      var ctxLbl = msg.source === 'local' ? ('Music Share · ' + (msg.senderName || L('다른 기기'))) : L('오버라이드');
      playQueue(q, index, ctxLbl, null, seekMs);
      if (msg.playing === false) setTimeout(function () { pause(); }, 250);
      openNowPlayingFromOverride(msg.senderName || L('다른 기기'));
      updateRemoteCdPill();
    });
  }

  function registerRemoteShare(msg) {
    var prepRemote;
    var sHost = msg.share.host || msg.senderHost || '';
    var sPort = Number(msg.share.port || msg.senderPort || 48393);
    var sPeerId = msg.share.peerId || msg.senderId || '';
    var sPeerName = msg.share.peerName || msg.senderName || L('다른 기기');
    prepRemote = window.Bridge.invoke('localShare.registerRemote', {
      host: sHost,
      port: sPort,
      acctTag: msg.acctTag || '',
      token: msg.share.token,
      peerId: sPeerId,
      peerName: sPeerName
    }).then(function (r) {
      return {
        sessionId: (r && r.sessionId) || '',
        peerId: sPeerId,
        peerName: sPeerName,
        rawShare: Object.assign({}, msg.share, { host: sHost, port: sPort })
      };
    }).catch(function () { return null; });
    return prepRemote;
  }

  function handlePullRequest(msg) {
    if (!msg || (window.Bridge.prefs && window.Bridge.prefs.overrideEnabled !== true)) return;
    if (!currentTrack || (currentTrack.source !== 'spotify' && currentTrack.source !== 'ytm' && currentTrack.source !== 'tidal' && currentTrack.source !== 'local')) return;
    if (msg.inline) {
      // the other device already has the song from our reply: just stop here and show where it went
      var who = msg.senderName || L('다른 기기');
      var icon = window.Icons.connectDeviceIcon ? window.Icons.connectDeviceIcon(who, msg.senderPlatform, msg.ff) : 'devicePhone';
      stopLocalForOverride();
      runOverrideSuckOut(who, icon, { cx: window.innerWidth / 2, cy: 64 }, false);
      return;
    }
    var pid = msg.senderId || msg.peerId || '';
    var host = msg.senderHost || msg.host || '';
    var port = Number(msg.senderPort || msg.port || 48393);
    var targetPeer = null;
    if (pid && Array.isArray(overridePeers)) {
      for (var i = 0; i < overridePeers.length; i++) {
        if (overridePeers[i] && overridePeers[i].id === pid) { targetPeer = overridePeers[i]; break; }
      }
    }
    if (!targetPeer && host && port > 0) {
      targetPeer = {
        id: pid,
        host: host,
        port: port,
        acctTag: msg.acctTag || '',
        name: msg.senderName || L('다른 기기'),
        platform: msg.senderPlatform || msg.platform || 'android',
        formFactor: msg.ff || msg.formFactor || 'phone'
      };
    }
    if (targetPeer) {
      if (host && (!targetPeer.host || targetPeer.host !== host)) targetPeer = Object.assign({}, targetPeer, { host: host, port: port });
      sendOverrideToPeer(targetPeer);
    }
  }

  function handleRemoteControl(msg) {
    if (!msg || (window.Bridge.prefs && window.Bridge.prefs.overrideEnabled !== true)) return;
    var act = msg.action || '';
    if (act === 'pause') pause();
    else if (act === 'play') resume();
    else if (act === 'toggle') togglePlay();
    else if (act === 'next') next(false);
    else if (act === 'prev') prev();
    else if (act === 'seek') seek(Number(msg.arg || 0));
    else if (act === 'reclaim') {
      pause();
      window.Bridge.toast((msg.senderName || L('다른 기기')) + L('에서 재생을 이어갔어요'));
    }
  }

  function pauseLocalOnly() {
    if (!currentTrack) return;
    playing = false;
    if (currentTrack.source === 'local') window.LocalMusic.pause();
    else if (currentTrack.source === 'ytm') window.YouTubeMusic.pause();
    else if (currentTrack.source === 'tidal' && window.Tidal) window.Tidal.pause();
    else if (currentTrack.source === 'spotify') window.Spotify.pause();
    syncTransportUI();
  }

  function playQueue(list, startIndex, ctxLabel, ctxNav, startPosMs) {
    if (!Array.isArray(list) || !list.length) return;
    restoredPending = false;
    overrideHandedOff = false;
    overrideRemote = null;
    queue = list.slice();
    heard.clear();
    trail = [];
    asked = [];
    contextName = ctxLabel || '';
    contextNav = ctxNav || null;
    playAt(Math.max(0, Math.min(queue.length - 1, Number(startIndex || 0))), null, startPosMs);
  }

  function playAt(index, forcedDir, startPosMs) {
    if (index < 0 || index >= queue.length) return;
    restoredPending = false;
    overrideHandedOff = false;
    clearPendingOfflineOverride();
    var prevIdx = queueIdx;
    if (forcedDir) trackTransitionDir = forcedDir;
    else if (prevIdx >= 0 && index !== prevIdx) {
      if (index === 0 && prevIdx === queue.length - 1 && queue.length > 2) trackTransitionDir = 1;
      else if (index === queue.length - 1 && prevIdx === 0 && queue.length > 2) trackTransitionDir = -1;
      else trackTransitionDir = index > prevIdx ? 1 : -1;
    } else {
      trackTransitionDir = 1;
    }
    queueIdx = index;
    shufflePicked = null;
    var track = queue[index];
    if (!track) return;
    if (forcedDir !== -1 && currentTrack && currentTrack !== track) { trail.push(currentTrack); if (trail.length > 200) trail.shift(); }
    heard.add(track);
    currentTrack = track;
    var seekMs = Math.max(0, Number(startPosMs || 0));
    var left = !seekMs && track.source === 'local' ? window.LocalMusic.placeOf(track) : 0;
    if (left) {
      seekMs = left;
      window.Bridge.toast(window.Bridge.fmtTime(left) + L('부터 이어서 재생해요'), 0, { label: L('처음부터'), onClick: function () { if (currentTrack === track) seek(0); } });
    }
    posMs = seekMs;
    durMs = Number(track.duration || 0);
    lastTickTs = performance.now();
    playing = true;
    adShowing = false;
    setTrackLoading(true, seekMs);

    stopOtherEngines(track.source);
    startEngine(index, track, seekMs);

    maybeRecordRecap(track);
    onTrackChanged();
  }

  function startEngine(index, track, seekMs) {
    if (track.source === 'local') {
      window.LocalMusic.playTrack(track, seekMs);
    } else if (track.source === 'ytm') {
      window.YouTubeMusic.playTrack(track, seekMs / 1000);
    } else if (track.source === 'tidal' && window.Tidal) {
      window.Tidal.playTrack(track, seekMs);
    } else if (track.source === 'spotify') {
      var mixed = queue.some(function (q) { return q.source !== 'spotify'; });
      if (mixed) window.Spotify.playTracks([track.uri || ('spotify:track:' + track.rawId)], 0, seekMs);
      else window.Spotify.playTracks(queue.map(function (q) { return q.uri || ('spotify:track:' + q.rawId); }), index, seekMs);
    }
  }

  var lastRecapTrackId = '';
  var lastRecapAt = 0;
  function maybeRecordRecap(track) {
    if (!track || !track.title || !window.Recap || !window.Recap.recordPlay) return;
    var now = Date.now();
    var k = String(track.id || track.title);
    if (k === lastRecapTrackId && now - lastRecapAt < 120000) return;
    lastRecapTrackId = k;
    lastRecapAt = now;
    window.Recap.recordPlay(track);
  }

  function normTrackKey(s) {
    s = String(s || '');
    if (s.indexOf('spotify:track:') === 0) return s.slice(14);
    if (s.indexOf('sp:') === 0) return s.slice(3);
    if (s.indexOf('ytm:track:') === 0) return 'ytm:' + s.slice(10);
    return s;
  }

  function isCurrentTrack(tr) {
    if (!currentTrack || !tr) return false;
    if (currentTrack === tr) return true;
    if (currentTrack.id && tr.id && currentTrack.id === tr.id) return true;
    if (currentTrack.uri && tr.uri && currentTrack.uri === tr.uri) return true;
    if (currentTrack.rawId && tr.rawId && currentTrack.rawId === tr.rawId) return true;
    var c1 = normTrackKey(currentTrack.id || currentTrack.uri || currentTrack.rawId);
    var c2 = normTrackKey(tr.id || tr.uri || tr.rawId);
    return !!(c1 && c2 && (c1 === c2 || c1 === ('ytm:' + c2) || c2 === ('ytm:' + c1)));
  }

  function syncActiveTrackRows() {
    var rows = document.querySelectorAll('#stage .t-row[data-track-id], #stage .st-row[data-track-id]');
    for (var i = 0; i < rows.length; i++) {
      var r = rows[i];
      var match = isCurrentTrack({
        id: r.dataset.trackId || '',
        uri: r.dataset.trackUri || '',
        rawId: r.dataset.rawId || ''
      });
      r.classList.toggle('is-playing', match);
      r.classList.toggle('is-paused', match && !playing);
    }
    window.One.dots();
  }

  function onTrackChanged() {
    updateTrackVisuals();
    renderQueuePanel();
    syncActiveTrackRows();
    loadLyrics(false);
    pushOverrideSnapshot();
    saveSessionSoon();
    maybeRecordRecap(currentTrack);
    window.Bridge.emit('player.track', currentTrack);
  }

  /** Every song of the queue was heard: nothing follows the playing one on its own. */
  function queueRanOut() {
    return window.Bridge.prefs.shuffle ? queue.every(function (t) { return heard.has(t); }) : queueIdx + 1 >= queue.length;
  }

  function handleTrackEnded() {
    if (sleepEndOfSong) {
      sleepEndOfSong = false;
      pause();
      window.Bridge.toast(L('현재 곡이 끝나 재생을 멈췄어요'));
      return;
    }
    var repeatMode = Number(window.Bridge.prefs.repeat || 0);
    if (repeatMode === 2) {
      if (currentTrack && currentTrack.source === 'spotify') {
        if (queueIdx >= 0) { playAt(queueIdx); return; }
        seek(0);
        setTimeout(resume, 120);
        return;
      }
      if (queueIdx >= 0) { playAt(queueIdx); return; }
      if (currentTrack) { seek(0); resume(); return; }
    }
    if (autoplayOn() && repeatMode === 0 && currentTrack && currentTrack.source === 'local' && queueRanOut()) {
      queue = queue.concat(window.LocalMusic.songsAfter(currentTrack, queue).map(function (t) { return Object.assign({}, t); }));
    }
    if (autoplayOn() || repeatMode === 1 || queueIdx + 1 < queue.length
      || (window.Bridge.prefs.shuffle && queue.some(function (t) { return !heard.has(t); }))) next(true);
    else { playing = false; syncTransportUI(); if (currentTrack && currentTrack.source === 'ytm') window.YouTubeMusic.stop(); }
  }

  /** B1D8: a file that is gone or broken must not end the music: the next song plays, like on Android. */
  function handleTrackFailed(track, inARow) {
    if (!currentTrack || currentTrack.source !== 'local' || !track || track.id !== currentTrack.id) return;
    window.Bridge.toast(L('재생할 수 없는 파일이에요: ') + (track.title || ''));
    var repeatAll = Number(window.Bridge.prefs.repeat || 0) === 1;
    var last = window.Bridge.prefs.shuffle ? queueRanOut() : queueIdx + 1 >= queue.length;
    if (inARow >= Math.min(10, queue.length) || (last && !repeatAll)) {
      setTrackLoading(false);
      playing = false;
      syncTransportUI();
      return;
    }
    next(true);
  }

  function togglePlay() {
    if (overrideRemote) {
      playing = !playing;
      syncTransportUI();
      sendRemoteControl(playing ? 'play' : 'pause', 0);
      return;
    }
    if (!currentTrack) {
      if (window.LocalMusic.tracks.length) playQueue(window.LocalMusic.tracks, 0, L('기기 음악'));
      return;
    }
    if (playing) pause(); else resume();
  }

  function pause() {
    if (!currentTrack) return;
    if (overrideRemote) { playing = false; syncTransportUI(); sendRemoteControl('pause', 0); return; }
    pauseLocalOnly();
    pushOverrideSnapshot();
    saveSessionSoon();
  }

  function resume() {
    if (!currentTrack) return;
    if (overrideRemote) { playing = true; syncTransportUI(); sendRemoteControl('play', 0); return; }
    if (restoredPending) {
      restoredPending = false;
      var seekAt = Math.max(0, Math.round(posMs || 0));
      var idx = queueIdx >= 0 ? queueIdx : 0;
      playAt(idx, 0, seekAt);
      return;
    }
    playing = true;
    lastTickTs = performance.now();
    if (currentTrack.source === 'local') window.LocalMusic.resume();
    else if (currentTrack.source === 'ytm') window.YouTubeMusic.resume();
    else if (currentTrack.source === 'tidal' && window.Tidal) window.Tidal.resume();
    else if (currentTrack.source === 'spotify') window.Spotify.resume();
    syncTransportUI();
    pushOverrideSnapshot();
    saveSessionSoon();
  }

  // B1C5: shuffle plays every song once before any comes back, songs asked for with "다음에 재생" first,
  // and the previous button goes to what was really heard before
  var shufflePicked = null, heard = new Set(), trail = [], asked = [];
  function shufflePick() {
    asked = asked.filter(function (t) { return t !== currentTrack && queue.indexOf(t) >= 0; });
    if (asked.length) return queue.indexOf(asked[0]);
    var at = shufflePicked ? queue.indexOf(shufflePicked) : -1;
    if (at < 0 || at === queueIdx) {
      var others = queue.map(function (_, i) { return i; }).filter(function (i) { return i !== queueIdx; });
      var fresh = others.filter(function (i) { return !heard.has(queue[i]); });
      if (!fresh.length) { heard.clear(); fresh = others; }
      at = fresh[Math.floor(Math.random() * fresh.length)];
      shufflePicked = queue[at];
    }
    return at;
  }

  /** Where the previous button leads: with shuffle on, the song heard before this one if it is still in the queue. */
  function previousIndex() {
    if (window.Bridge.prefs.shuffle) {
      for (var i = trail.length - 1; i >= 0; i--) {
        var at = queue.indexOf(trail[i]);
        if (at >= 0 && at !== queueIdx) return at;
      }
    }
    return queueIdx > 0 ? queueIdx - 1 : queue.length - 1;
  }

  /** The song next() / prev() would go to, or null when it is not known or the same song restarts. */
  function neighbour(forward) {
    if (overrideRemote || !currentTrack || queue.length < 2) return null;
    if (!forward) return posMs > 3500 ? null : queue[previousIndex()];
    if (window.Bridge.prefs.shuffle) return queue[shufflePick()];
    return queue[queueIdx + 1 < queue.length ? queueIdx + 1 : 0];
  }

  function next(fromAuto) {
    if (overrideRemote) { sendRemoteControl('next', 0); return; }
    if (!queue.length) return;
    var shuf = !!window.Bridge.prefs.shuffle;
    var repeatMode = Number(window.Bridge.prefs.repeat || 0);
    if (shuf && queue.length > 1) {
      playAt(shufflePick(), 1);
      return;
    }
    if (queueIdx + 1 < queue.length) playAt(queueIdx + 1, 1);
    else if (repeatMode === 1 || !fromAuto) playAt(0, 1);
    else { playing = false; syncTransportUI(); }
  }

  function prev() {
    if (overrideRemote) { sendRemoteControl('prev', 0); return; }
    if (!currentTrack) return;
    if (posMs > 3500) { seek(0); return; }
    if (!queue.length) return;
    var at = previousIndex(), back = trail.lastIndexOf(queue[at]);
    if (back >= 0) trail.length = back;
    playAt(at, -1);
  }

  function seek(ms) {
    if (!currentTrack) return;
    if (overrideRemote) { posMs = Math.max(0, ms); syncTimeDisplays(); sendRemoteControl('seek', posMs); return; }
    posMs = Math.max(0, Math.min(durMs || ms, ms));
    lastTickTs = performance.now();
    if (currentTrack.source === 'local') window.LocalMusic.seek(posMs);
    else if (currentTrack.source === 'ytm') window.YouTubeMusic.seek(posMs);
    else if (currentTrack.source === 'tidal' && window.Tidal) window.Tidal.seek(posMs);
    else if (currentTrack.source === 'spotify') window.Spotify.seek(posMs);
    syncTimeDisplays();
  }

  var preMute = 0.85;
  function setVolume(v) {
    v = Math.max(0, Math.min(1, Number(v)));
    window.Bridge.prefs.volume = v;
    window.Bridge.savePrefs();
    window.LocalMusic.setVolume(v);
    window.YouTubeMusic.setVolume(v);
    if (window.Tidal) window.Tidal.setVolume(v);
    if (window.Spotify.isConnected()) window.Spotify.setVolume(v);
    syncVolumeUI();
  }
  function toggleMute() {
    var c = Number(window.Bridge.prefs.volume || 0);
    if (c > 0.01) { preMute = c; setVolume(0); } else setVolume(preMute || 0.85);
  }

  function toggleShuffle() {
    window.Bridge.prefs.shuffle = !window.Bridge.prefs.shuffle;
    window.Bridge.savePrefs();
    if (currentTrack && currentTrack.source === 'spotify' && window.Spotify.isConnected()) {
      window.Spotify.setShuffle(!!window.Bridge.prefs.shuffle);
    }
    syncTransportUI();
    if ($('np-queue-left')) $('np-queue-left').textContent = queueLeftText();
    window.Bridge.toast(window.Bridge.prefs.shuffle ? L('셔플 켜짐') : L('셔플 꺼짐'));
  }

  function cycleRepeat() {
    window.Bridge.prefs.repeat = (Number(window.Bridge.prefs.repeat || 0) + 1) % 3;
    window.Bridge.savePrefs();
    if (currentTrack && currentTrack.source === 'spotify' && window.Spotify.isConnected()) {
      window.Spotify.setRepeat(window.Bridge.prefs.repeat);
    }
    syncTransportUI();
    window.Bridge.toast([L('반복 꺼짐'), L('전체 반복'), L('한 곡 반복')][window.Bridge.prefs.repeat]);
  }

  function toggleLikeTrack(track) {
    if (!track || !track.id) return;
    var liked = likedIds.has(track.id);
    if (liked) {
      likedIds.delete(track.id);
      delete likedTracksMap[track.id];
      unlikedSessionIds.add(track.id);
    } else {
      likedIds.add(track.id);
      unlikedSessionIds.delete(track.id);
      likedTracksMap[track.id] = {
        id: track.id, rawId: track.rawId || '', uri: track.uri || '', source: track.source || 'local',
        title: track.title || '', artist: track.artist || '', album: track.album || '',
        art: track.art || '', duration: Number(track.duration || 0),
        albumId: track.albumId || '', artistId: track.artistId || ''
      };
    }
    saveLikedTracks();
    if (track.source === 'spotify' && window.Spotify.isConnected()) {
      window.Spotify.toggleSaveTrack(track.rawId, !liked).catch(function () {});
    } else if (track.source === 'ytm' && window.YouTubeMusic.isSignedIn()) {
      window.YouTubeMusic.likeTrack(track.rawId, !liked).catch(function () {});
    } else if (track.source === 'tidal' && window.Tidal && window.Tidal.isConnected()) {
      window.Tidal.toggleLike(track.rawId, !liked).catch(function () {});
    }
    updateLikeBtns();
    window.Bridge.emit('library.likedChanged');
    window.Bridge.toast(!liked ? L('좋아요에 추가했어요') : L('좋아요에서 제거했어요'));
  }

  function toggleLikeCurrent() {
    if (!currentTrack) return;
    toggleLikeTrack(currentTrack);
  }

  function buildBlurredCoverCanvas(image) {
    try {
      var cw = 160, ch = 160;
      var c = document.createElement('canvas');
      c.width = cw; c.height = ch;
      var g = c.getContext('2d');
      g.filter = 'blur(22px) saturate(1.35)';
      g.drawImage(image, -20, -20, cw + 40, ch + 40);
      return c;
    } catch (_) {
      return null;
    }
  }

  // ---- Cover & Palette Extraction for Exact Prism Light Rays ----
  var coverReqGen = 0;
  var bgArtUrl = null;
  function bgFadeMs() { return window.One.on() ? window.One.CROSS : window.Motion.fluid() ? 900 : 520; }
  /** What the background shows right now, as one picture (a fade may still be running). */
  function snapshotBg() {
    if (!coverLoaded || !blurredCoverCanvas) return prevBlurredCoverCanvas;
    var k = coverFadeStart ? Math.min(1, (performance.now() - coverFadeStart) / bgFadeMs()) : 1;
    if (k >= 1 || !prevBlurredCoverCanvas) return blurredCoverCanvas;
    var c = document.createElement('canvas');
    c.width = blurredCoverCanvas.width; c.height = blurredCoverCanvas.height;
    var g = c.getContext('2d');
    g.drawImage(prevBlurredCoverCanvas, 0, 0, c.width, c.height);
    g.globalAlpha = k;
    g.drawImage(blurredCoverCanvas, 0, 0, c.width, c.height);
    return c;
  }
  function loadCoverForBg(artUrl) {
    if (window.One.on()) {
      window.One.cover(artUrl, function () {
        prevBlurredCoverCanvas = null;
        coverFadeStart = performance.now();
        pausedSettled = false;
        if (npOpen) syncLoops();
      });
      return;
    }
    if (artUrl && artUrl === bgArtUrl && coverLoaded) return;
    bgArtUrl = artUrl;
    var reqId = ++coverReqGen;
    prevBlurredCoverCanvas = snapshotBg();
    coverFadeStart = 0;
    coverLoaded = false;
    blurredCoverCanvas = null;
    pausedSettled = false;
    if (!artUrl) {
      coverFadeStart = performance.now();
      targetPaletteRgb = [[125, 60, 100], [78, 60, 120], [60, 77, 122], [36, 27, 53]];
      return;
    }
    var image = new Image();
    image.crossOrigin = 'anonymous';
    image.onerror = function () {
      return fallBackToDefaultCover(reqId);
    };
    image.onload = function () {
      if (reqId !== coverReqGen) return;
      blurredCoverCanvas = buildBlurredCoverCanvas(image);
      coverLoaded = true;
      coverFadeStart = performance.now();
      pausedSettled = false;
      syncLoops();
      samplePalette(image);
    };
    image.src = artUrl;
  }

  function fallBackToDefaultCover(reqId) {
    if (reqId !== coverReqGen) return;
    coverLoaded = false;
    blurredCoverCanvas = null;
    coverFadeStart = performance.now();
    pausedSettled = false;
    syncLoops();
    targetPaletteRgb = [[125, 60, 100], [78, 60, 120], [60, 77, 122], [36, 27, 53]];
  }

  function samplePalette(image) {
    try {
      var c = document.createElement('canvas');
      c.width = 8; c.height = 8;
      var g = c.getContext('2d');
      g.drawImage(image, 0, 0, 8, 8);
      var d = g.getImageData(0, 0, 8, 8).data;
      var sampleRgb = function (x, y) {
        var index = (y * 8 + x) * 4;
        return [Math.round(d[index] * 0.62), Math.round(d[index + 1] * 0.62), Math.round(d[index + 2] * 0.62)];
      };
      targetPaletteRgb = [sampleRgb(1, 1), sampleRgb(6, 2), sampleRgb(2, 6), sampleRgb(6, 6)];
    } catch (_) {}
  }

  function prefersReducedMotion() {
    return !!(window.matchMedia && window.matchMedia('(prefers-reduced-motion: reduce)').matches);
  }

  function animateTrackSwitch(dir, prevArt, fluid) {
    if (prefersReducedMotion()) return;
    var dStr = dir < 0 ? '-1' : '1';
    var pairs = [
      { wrapSel: '#mini-player .mini-art-wrap', imgId: 'mini-art', phId: 'mini-art-ph', metaSel: '#mini-player .mini-meta', outCls: 'mini-art-outgoing', ms: fluid ? 320 : 290 },
      { wrapSel: '#np-art-wrap', imgId: 'np-art', phId: 'np-art-ph', metaSel: '.np-meta-block', outCls: 'np-art-outgoing', ms: fluid ? 400 : 380 }
    ];
    pairs.forEach(function (config) {
      var wrap = document.querySelector(config.wrapSel);
      var handSwiped = !!(window.Motion.swipe.waiting && config.imgId === 'np-art');
      if (wrap && !handSwiped) {
        Array.prototype.forEach.call(wrap.querySelectorAll('.' + config.outCls), function (n) { n.remove(); });
        var out = document.createElement('div');
        out.className = config.outCls + (fluid ? ' is-fluid-switch' : '');
        out.style.setProperty('--td', dStr);
        out.innerHTML = prevArt
          ? ('<img src="' + window.Bridge.escapeHtml(prevArt) + '" alt="">')
          : ('<div class="np-art-ph" style="background:rgba(128,128,138,0.18)">' + window.Icons.svg('music') + '</div>');
        wrap.appendChild(out);
        setTimeout(function () { if (out.parentNode) out.remove(); }, config.ms);

        [$(config.imgId), $(config.phId)].forEach(function (el) {
          if (!el) return;
          el.classList.remove('track-slide-in', 'is-fluid-switch');
          el.style.setProperty('--td', dStr);
          void el.offsetWidth;
          el.classList.add('track-slide-in');
          if (fluid) el.classList.add('is-fluid-switch');
        });
      }
      var meta = document.querySelector(config.metaSel);
      if (meta && !handSwiped) {   // dragged in by hand: already there
        meta.classList.remove('track-meta-in', 'is-fluid-switch');
        meta.style.setProperty('--td', dStr);
        void meta.offsetWidth;
        meta.classList.add('track-meta-in');
        if (fluid) meta.classList.add('is-fluid-switch');
      }
    });
  }

  function applyMarquee(boxEl, text) {
    if (!boxEl) return;
    var inner = boxEl.querySelector('.marquee-inner');
    if (!inner) return;
    inner.textContent = text || '';
    boxEl.classList.remove('is-scrolling');
    requestAnimationFrame(function () {
      var diff = inner.scrollWidth - boxEl.clientWidth;
      if (diff > 10) {
        boxEl.style.setProperty('--marquee-dist', (-diff - 16) + 'px');
        boxEl.style.setProperty('--marquee-dur', Math.max(6, Math.min(18, diff / 24 + 4)) + 's');
        boxEl.classList.add('is-scrolling');
      }
    });
  }

  function renderSourceBadge(el, src) {
    if (!el) return;
    if (!src) {
      el.className = el.id === 'mini-src-badge' ? 'mini-src-badge is-hidden' : 'np-src-badge is-hidden';
      el.innerHTML = '';
      return;
    }
    var icon = src === 'spotify' ? 'spotify' : (src === 'ytm' ? 'ytm' : 'folder');
    var className = src === 'spotify' ? 'is-spotify' : (src === 'ytm' ? 'is-ytm' : 'is-local');
    el.className = (el.id === 'mini-src-badge' ? 'mini-src-badge ' : 'np-src-badge ') + className;
    el.innerHTML = window.Icons.svg(icon);
    el.title = src === 'spotify' ? 'Spotify' : (src === 'ytm' ? 'YouTube Music' : L('내 기기 음악'));
  }

  /** What the playing page says it is really playing right now (YouTube Music, TIDAL). */
  var streamFormat = { id: '', text: '' };

  function noteStreamFormat(text) {
    if (!text || (streamFormat.id === currentTrack.id && streamFormat.text === text)) return;
    streamFormat = { id: currentTrack.id, text: String(text).slice(0, 48) };
    showSourceFormat();
  }

  /** The song's own format: the file, or what the service sends; empty when this PC cannot know it. */
  function sourceFormat() {
    var t = currentTrack;
    if (!t || overrideRemote) return '';
    if (t.source === 'spotify') return hearsHere() ? 'AAC · 256kbps' : '';   // Spotify's own figure for its web player
    if (t.source === 'ytm' || t.source === 'tidal') return streamFormat.id === t.id ? streamFormat.text : '';
    return t.codec || t.ext ? window.DSP.sourceOf(t).spec : '';
  }

  function hearsHere() {
    var S = window.Spotify;
    return !(S && S.activeDeviceId && S.activeDeviceId !== S.sdkDeviceId);
  }

  function showSourceFormat() {
    var el = $('np-format'), text = sourceFormat();
    if (el && el.textContent !== text) el.textContent = text;
  }

  function refreshHiResBadge() {
    showSourceFormat();
    var t = currentTrack;
    var hr = t ? window.DSP.evaluateHiRes(t, sysDevice) : { tier: 'none', label: '', spec: '' };
    hiResTier = hr.tier;
    var badgeText = hr.tier !== 'none' ? hr.label + ' · ' + hr.spec : '';
    var aWrap = $('np-hires-center-wrap');
    var aBadge = $('np-hires-badge');
    var gBadge = $('np-g-hires-badge');
    if (!aWrap || !aBadge || !gBadge) return;
    if (badgeText) {
      aWrap.classList.remove('is-hidden');
      aBadge.className = 'np-hires-badge tier-' + hr.tier;
      aBadge.textContent = badgeText;
      gBadge.className = 'np-hires-badge np-g-badge tier-' + hr.tier;
      gBadge.textContent = badgeText;
    } else {
      aWrap.classList.add('is-hidden');
      gBadge.className = 'np-hires-badge np-g-badge is-hidden';
    }
  }

  function updateTrackVisuals() {
    var track = currentTrack;
    updateRemoteCdPill();
    drawLoopMarks();
    if (track && $('np-ov-dest')) $('np-ov-dest').classList.add('is-hidden');
    if (track && $('np-art-wrap')) $('np-art-wrap').classList.remove('is-ov-lifting');
    var title = track ? track.title : L('재생 중인 곡 없음');
    var artist = track ? track.artist : L('프리즘');
    var trackId = track ? track.id : '';
    var art = (track && track.art) || '';
    var prevArt = lastAnimatedArt;
    var switched = !!trackId && !!lastAnimatedTrackId && trackId !== lastAnimatedTrackId;
    lastAnimatedTrackId = trackId;
    lastAnimatedArt = art;

    applyMarquee($('mini-title'), title);
    $('mini-artist').textContent = artist;
    applyMarquee($('np-title'), title);
    $('np-artist').textContent = artist;
    if ($('np-context-label')) $('np-context-label').textContent = contextName || (track && track.album) || L('대기열');

    renderSourceBadge($('mini-src-badge'), track ? track.source : '');
    renderSourceBadge($('np-src-badge'), track ? track.source : '');

    [['mini-art', 'mini-art-ph'], ['np-art', 'np-art-ph']].forEach(function (pair) {
      return showCover(art, pair);
    });
    if (switched) animateTrackSwitch(trackTransitionDir, prevArt, window.Motion.fluid());
    window.Motion.swipe.landed();
    loadCoverForBg(art);

    updateDevicePillLabel();
    refreshHiResBadge();

    updateLikeBtns();
    syncMediaSession();
    syncTransportUI();
  }

  function showCover(art, pair) {
    var img = $(pair[0]), ph = $(pair[1]);
    if (!img) return;
    var wrap = img.parentNode, wide = window.Motion.isWide(art), isBig = pair[0] === 'np-art';
    if (img.dataset.art === art && img.classList.contains('has-img') === !!art) return;
    img.dataset.art = art;
    var fade = window.Motion.fluid();
    if (fade) window.Motion.holdCover(wrap); else wrap.classList.toggle('is-wide', wide);
    var retried = false;
    img.onerror = function () {
      if (!retried && art && art.indexOf('/share-art/') >= 0) {
        retried = true;
        setTimeout(function () {
          if (currentTrack && currentTrack.art === art) {
            img.src = art + (art.indexOf('?') >= 0 ? '&r=1' : '?r=1');
          }
        }, 650);
        return;
      }
      img.removeAttribute('src');
      img.classList.remove('has-img');
      wrap.classList.remove('is-wide');
      if (ph) ph.classList.remove('is-hidden');
    };
    if (art) {
      img.src = art; img.classList.add('has-img');
      if (ph) ph.classList.add('is-hidden');
    } else {
      img.removeAttribute('src'); img.classList.remove('has-img');
      if (ph) ph.classList.remove('is-hidden');
    }
    var sharpen = function () { if (isBig && wide) window.Motion.sharpen(wrap, img, art); };
    if (fade) window.Motion.revealCover(wrap, img, wide, sharpen); else sharpen();
  }

  var lastSmtcKey = '';
  var lastSmtcTimelineTs = 0;
  var uiMsBound = false;
  function syncUiMediaSession(track) {
    if (!('mediaSession' in navigator)) return;
    try {
      if (!track || track.source !== 'local') {
        navigator.mediaSession.metadata = null;
        navigator.mediaSession.playbackState = 'none';
        return;
      }
      var artUrl = track.art || 'https://prism.local/assets/icon.png';
      navigator.mediaSession.metadata = new MediaMetadata({
        title: track.title || L('프리즘'),
        artist: track.artist || '',
        album: track.album || '',
        artwork: [{ src: artUrl, sizes: '640x640' }]
      });
      navigator.mediaSession.playbackState = playing ? 'playing' : 'paused';
      if (!uiMsBound) {
        uiMsBound = true;
        navigator.mediaSession.setActionHandler('play', resume);
        navigator.mediaSession.setActionHandler('pause', pause);
        navigator.mediaSession.setActionHandler('nexttrack', function () { next(false); });
        navigator.mediaSession.setActionHandler('previoustrack', prev);
        navigator.mediaSession.setActionHandler('seekto', function (d) { if (d && typeof d.seekTime === 'number') seek(d.seekTime * 1000); });
      }
    } catch (_) {}
  }

  function syncMediaSession(force) {
    var track = currentTrack;
    syncUiMediaSession(track);
    if (!track) {
      if (lastSmtcKey !== '') {
        lastSmtcKey = '';
        window.Bridge.invoke('smtc.update', { source: '', hasTrack: false, playing: false }).catch(function () {});
      }
      return;
    }
    var key = (track.source || '') + '|' + (track.id || '') + '|' + (track.title || '') + '|' + (track.artist || '') + '|' + (track.art || '');
    if (force || key !== lastSmtcKey) {
      lastSmtcKey = key;
      window.Bridge.invoke('smtc.update', {
        source: track.source || 'local',
        title: track.title || L('프리즘'),
        artist: track.artist || '',
        album: track.album || '',
        art: track.art || '',
        hasTrack: true,
        playing: !!playing
      }).catch(function () {});
    } else {
      window.Bridge.invoke('smtc.state', { source: track.source || 'local', playing: !!playing }).catch(function () {});
    }
    syncSmtcTimeline(true);
  }

  function syncSmtcTimeline(force) {
    if (!currentTrack || !(durMs > 0)) return;
    var now = performance.now();
    if (!force && now - lastSmtcTimelineTs < 2500) return;
    lastSmtcTimelineTs = now;
    if (currentTrack.source === 'local' && 'mediaSession' in navigator) {
      try { navigator.mediaSession.setPositionState({ duration: durMs / 1000, playbackRate: songRate(), position: Math.max(0, Math.min(durMs / 1000, (posMs || 0) / 1000)) }); } catch (_) {}
    }
    window.Bridge.invoke('smtc.timeline', { source: currentTrack.source || 'local', pos: (posMs || 0) / 1000, dur: durMs / 1000 }).catch(function () {});
  }

  function updateLikeBtns() {
    var liked = !!(currentTrack && likedIds.has(currentTrack.id));
    var icon = window.Icons.svg(liked ? 'heartFill' : 'heart');
    ['np-like-btn', 'np-g-like', 'np-one-like'].forEach(function (id) {
      var b = $(id);
      if (!b) return;
      b.classList.toggle('is-liked', liked);
      b.innerHTML = icon;
    });
  }

  function syncVolumeUI() {
    var percent = Math.round(Number(window.Bridge.prefs.volume || 0) * 100);
    var volIco = window.Icons.svg(percent === 0 ? 'mute' : 'volume');
    [$('np-top-vol-slider'), $('mini-vol-slider'), $('np-one-vol-slider')].forEach(function (sl) {
      if (!sl) return;
      sl.value = percent;
      sl.style.setProperty('--pct', percent + '%');
    });
    if ($('np-top-vol-mute')) $('np-top-vol-mute').innerHTML = volIco;
    if ($('mini-vol-btn')) $('mini-vol-btn').innerHTML = volIco;
    $('np-one-mute').innerHTML = volIco;
  }

  var lastUiPlaying = null;
  var lastUiRepeat = -1;
  var lastUiShuffle = null;
  var lastUiAdShowing = null;
  var lastUiAdRemain = -1;
  var lastUiAdSkip = null;
  function syncTransportUI() {
    if (lastUiPlaying !== !!playing) {
      showPlayState();
    }
    if (currentTrack) syncSmtcTimeline(false);

    var shuf = !!window.Bridge.prefs.shuffle;
    if (lastUiShuffle !== shuf) {
      lastUiShuffle = shuf;
      $('mini-shuffle').classList.toggle('is-active', shuf);
      $('np-shuffle').classList.toggle('is-active', shuf);
      $('np-cap-shuf').classList.toggle('is-on', shuf);
    }

    var repeatMode = Number(window.Bridge.prefs.repeat || 0);
    if (lastUiRepeat !== repeatMode) {
      lastUiRepeat = repeatMode;
      ['mini-repeat', 'np-repeat', 'np-cap-rep'].forEach(function (id) {
        if (window.One.on()) $(id).dataset.rep = String(repeatMode);   // that glyph moves from one to the next by itself
        else $(id).innerHTML = window.Icons.svg(repeatMode === 2 ? 'repeat1' : 'repeat');
      });
      $('mini-repeat').classList.toggle('is-active', repeatMode > 0);
      $('np-repeat').classList.toggle('is-active', repeatMode > 0);
      $('np-cap-rep').classList.toggle('is-on', repeatMode > 0);
    }

    var adOn = !!adShowing;
    if (lastUiAdShowing !== adOn) {
      lastUiAdShowing = adOn;
      $('mini-ad-badge').classList.toggle('is-hidden', !adOn);
      $('np-ad-overlay').classList.toggle('is-hidden', !adOn);
    }
    if (adOn) {
      if (lastUiAdRemain !== adRemainSec) {
        lastUiAdRemain = adRemainSec;
        $('np-ad-remain').textContent = adRemainSec > 0 ? (adRemainSec + L('초 남음')) : '';
      }
      var sk = !!adSkippable;
      if (lastUiAdSkip !== sk) {
        lastUiAdSkip = sk;
        $('np-ad-skip').classList.toggle('is-hidden', !sk);
      }
    }

    if (npOpen && npPane === 'queue') {
      var bars = document.querySelector('#np-queue-panel .q-item.is-current .eq-bars');
      if (bars) bars.classList.toggle('is-anim', playing);
    }
    syncTimeDisplays(false);
  }

  function paintPlay() {
    [$('mini-play'), $('np-play')].forEach(function (b) {
      if (window.One.on()) window.One.showPlay(b, playing);
      else b.innerHTML = window.Icons.svg(playing ? 'pause' : 'play');
    });
  }

  function showPlayState() {
    lastUiPlaying = !!playing;
    document.documentElement.setAttribute('data-playing', playing ? '1' : '0');
    paintPlay();
    if (currentTrack) {
      if (currentTrack.source === 'local' && 'mediaSession' in navigator) {
        try { navigator.mediaSession.playbackState = playing ? 'playing' : 'paused'; } catch (_) {}
      }
      window.Bridge.invoke('smtc.state', { source: currentTrack.source || 'local', playing: !!playing }).catch(function () {});
    }
    if ($('np-art-wrap')) $('np-art-wrap').classList.toggle('is-paused', !playing && window.Bridge.prefs.shrinkPaused !== false);
    pausedSettled = false;
    syncActiveTrackRows();
    pushOverrideSnapshot();
    updateRemoteCdPill();
    syncLoops();
  }

  var lastMiniTimeStr = '';
  var lastNpCurStr = '';
  var lastNpRemStr = '';
  var lastMiniPct = -1;

  function syncTimeDisplays(force) {
    var current = window.Bridge.fmtTime(posMs);
    var tot = window.Bridge.fmtTime(durMs);
    var miniTxt = current + ' / ' + tot;
    if (force || miniTxt !== lastMiniTimeStr) {
      lastMiniTimeStr = miniTxt;
      $('mini-time').textContent = miniTxt;
    }
    if (npOpen || force) {
      if (force || current !== lastNpCurStr) { lastNpCurStr = current; $('np-time-cur').textContent = current; }
      var rightTxt = window.Bridge.prefs.showTotal ? tot : ('-' + window.Bridge.fmtTime(Math.max(0, durMs - posMs)));
      if (force || rightTxt !== lastNpRemStr) { lastNpRemStr = rightTxt; $('np-time-rem').textContent = rightTxt; }
    }
    var percent = durMs > 0 ? Math.max(0, Math.min(1, posMs / durMs)) : 0;
    var qPct = Math.round(percent * 500) / 500;
    if (force || qPct !== lastMiniPct) {
      lastMiniPct = qPct;
      $('mini-progress-fill').style.transform = 'scaleX(' + qPct.toFixed(4) + ')';
      if (window.One.on()) window.One.ring($('mini-play'), qPct);
    }
  }

  var cachedAccent = '';
  var cachedEbRgb = '';
  var auraCleared = false, auraStill = true, calmMoves = 0;
  var paletteAt = 0;
  var lastPlainSeekPx = -1;
  var stripOver = -1;
  var cachedLyricLines = [];
  var cachedLyricWords = [];
  var cachedWordSung = [];
  function refreshStyleCache() {
    var cs = getComputedStyle(document.documentElement);
    cachedAccent = cs.getPropertyValue('--accent').trim() || '#387aff';
    cachedEbRgb = cs.getPropertyValue('--eb-rgb').trim() || '49, 134, 255';
    stripOver = -1;
    lastPlainSeekPx = -1;
    syncOne();
  }

  /** Into the G style or out of it: its glyphs move, so they are its own; and its colours follow the cover and the theme. */
  var oneWas = false;
  function syncOne() {
    var one = window.One.on();
    if (one !== oneWas) {
      oneWas = one;
      paintIcons();
      paintPlay();
      updateDevicePillLabel();
      updateLikeBtns();
      syncVolumeUI();
      lastUiRepeat = -1;
      lastMiniPct = -1;
      syncTransportUI();
      if (!one) window.One.forget();
      if (npOpen) { renderQueuePanel(); if (npPane === 'lyrics') renderLyricsPanel(); }
      window.Calm.kick();
      stageKey = lightStageKey = '';
      pausedSettled = false;
      loadCoverForBg((currentTrack && currentTrack.art) || '');
    } else if (one) loadCoverForBg((currentTrack && currentTrack.art) || '');
    window.One.dots();
  }
  window.addEventListener('resize', function () {
    stripOver = -1;
    lastPlainSeekPx = -1;
  });

  // ---- EXACT Android NowPlaying.java drawPrismLight() Canvas Renderer ----
  function drawPrismBg(now) {
    var canvas = $('np-bg-canvas');
    if (!canvas) return;
    if (!canvas.oncontextrestored) canvas.oncontextrestored = function () { lightStageKey = stageKey = ''; pausedSettled = false; };
    if (window.One.on()) {
      if (playing) oneSeconds += Math.min(200, now - paletteAt) / 1000;   // it drifts with the music and stays where it was in a pause
      paletteAt = now;
      window.One.drawStage(canvas, now, oneSeconds);
      return;
    }
    var w = canvas.clientWidth || window.innerWidth;
    var h = canvas.clientHeight || window.innerHeight;
    // Render at 0.35x res for ultra-light GPU scaling on soft blurred lights
    var rw = Math.max(180, Math.round(w * 0.35));
    var rh = Math.max(120, Math.round(h * 0.35));
    if (canvas.width !== rw || canvas.height !== rh) { canvas.width = rw; canvas.height = rh; }

    var g = canvas.getContext('2d');
    var time = (now - t0) / 1000;

    // Smoothly interpolate background palette across track switches, equally fast at any frame rate
    var blend = 1 - Math.pow(0.915, Math.min(200, now - paletteAt) / 50);
    paletteAt = now;
    for (var pi = 0; pi < 4; pi++) {
      for (var ci = 0; ci < 3; ci++) {
        curPaletteRgb[pi][ci] += (targetPaletteRgb[pi][ci] - curPaletteRgb[pi][ci]) * blend;
      }
    }
    var isELight = document.documentElement.getAttribute('data-e') === '1'
      && document.documentElement.getAttribute('data-theme') !== 'dark';
    if (isELight) {
      // B1F1: this stage stands still once its colours have arrived, so nothing is drawn or put on the screen again
      var lightKey = [rw, rh, cachedEbRgb].concat(curPaletteRgb[1].map(Math.round)).join();
      if (lightKey === lightStageKey) return;
      drawLightStage(rw, rh, g);
      lightStageKey = lightKey;
      return;
    }
    lightStageKey = '';
    g.save();
    g.globalCompositeOperation = 'source-over';
    drawCoverStage(now, rw, rh, g);

    // Master Hi-Res exclusive velvet + champagne-gold & sapphire aurora wash
    if (hiResTier === 'master') {
      drawMasterGlow(rw, rh, g, time);
    }

    // EXACT 3 Diagonal Rainbow Prism Light Shafts fanning from upper-left (NowPlaying.java:1084-1106)
    drawSpectrumBeams(rw, rh, g, time);
    g.restore();
  }

  var lightStageKey = '', oneSeconds = 0;
  function drawLightStage(rw, rh, g) {
    g.fillStyle = '#fdfdfe';
    g.fillRect(0, 0, rw, rh);
    var covTop = g.createRadialGradient(rw * 0.5, rh * 0.28, 0, rw * 0.5, rh * 0.28, Math.max(rw, rh) * 0.65);
    covTop.addColorStop(0, 'rgba(' + Math.round(curPaletteRgb[1][0]) + ',' + Math.round(curPaletteRgb[1][1]) + ',' + Math.round(curPaletteRgb[1][2]) + ',0.14)');
    covTop.addColorStop(1, 'rgba(253,253,254,0)');
    g.fillStyle = covTop;
    g.fillRect(0, 0, rw, rh);
    var eb = cachedEbRgb || '49, 134, 255';
    var aur = g.createRadialGradient(rw * 0.5, rh * 1.05, 0, rw * 0.5, rh * 1.05, Math.max(rw, rh) * 0.68);
    aur.addColorStop(0, 'rgba(' + eb + ', 0.20)');
    aur.addColorStop(1, 'rgba(' + eb + ', 0)');
    g.fillStyle = aur;
    g.fillRect(0, 0, rw, rh);
  }

  /** B1F1: the part under the moving light (colours, cover, scrim) only changes with the song: painted once, then copied. */
  var stageCopy = null, stageKey = '', stageCover = null;
  function drawCoverStage(now, rw, rh, g) {
    var settled = !(prevBlurredCoverCanvas || coverFadeStart && now - coverFadeStart < bgFadeMs());
    var cover = coverLoaded ? blurredCoverCanvas : null;
    var key = settled ? [rw, rh].concat(curPaletteRgb[0].map(Math.round), curPaletteRgb[1].map(Math.round), curPaletteRgb[2].map(Math.round)).join() : '';
    if (!settled) { stageKey = ''; stageCover = null; paintCoverStage(now, rw, rh, g); return; }
    if (key !== stageKey || cover !== stageCover) {
      stageCopy = stageCopy || document.createElement('canvas');
      if (stageCopy.width !== rw || stageCopy.height !== rh) { stageCopy.width = rw; stageCopy.height = rh; }
      paintCoverStage(now, rw, rh, stageCopy.getContext('2d'));
      stageKey = key; stageCover = cover;
    }
    g.drawImage(stageCopy, 0, 0);
  }

  function paintCoverStage(now, rw, rh, g) {
    var rgbCss = function (list) {
      return 'rgb(' + Math.round(list[0]) + ',' + Math.round(list[1]) + ',' + Math.round(list[2]) + ')';
    };
    var baseGrad = g.createLinearGradient(0, 0, rw, rh);
    baseGrad.addColorStop(0, rgbCss(curPaletteRgb[0]));
    baseGrad.addColorStop(0.5, rgbCss(curPaletteRgb[1]));
    baseGrad.addColorStop(1, rgbCss(curPaletteRgb[2]));
    g.fillStyle = baseGrad;
    g.fillRect(0, 0, rw, rh);

    // no start yet: the new cover is still loading, the old one stays
    var fadeK = coverFadeStart ? Math.max(0, Math.min(1, (now - coverFadeStart) / bgFadeMs())) : (prevBlurredCoverCanvas ? 0 : 1);
    if (prevBlurredCoverCanvas && fadeK < 1) {
      g.save();
      g.globalAlpha = 0.42 * (1 - fadeK);
      g.drawImage(prevBlurredCoverCanvas, 0, 0, rw, rh);
      g.restore();
    } else if (fadeK >= 1) {
      prevBlurredCoverCanvas = null;
    }
    if (coverLoaded && blurredCoverCanvas) {
      g.save();
      g.globalAlpha = 0.42 * fadeK;
      g.drawImage(blurredCoverCanvas, 0, 0, rw, rh);
      g.restore();
    }

    // Subtle dark scrim so white text is always crisp
    g.fillStyle = 'rgba(18, 14, 30, 0.34)';
    g.fillRect(0, 0, rw, rh);
  }

  function drawMasterGlow(rw, rh, g, time) {
    var dx = Math.cos(time * 0.22) * rw * 0.14;
    var dy = Math.sin(time * 0.18) * rh * 0.10;
    var mg = g.createLinearGradient(dx, 0, rw - dx, rh);
    mg.addColorStop(0, 'rgba(10, 18, 56, 0.58)');
    mg.addColorStop(0.52, 'rgba(46, 18, 84, 0.54)');
    mg.addColorStop(1, 'rgba(62, 38, 12, 0.50)');
    g.fillStyle = mg;
    g.fillRect(0, 0, rw, rh);

    g.globalCompositeOperation = 'screen';
    var r1 = g.createRadialGradient(rw * 0.78 + dx * 0.5, rh * 0.2 + dy, 0, rw * 0.78, rh * 0.2, Math.max(rw, rh) * 0.65);
    r1.addColorStop(0, 'rgba(255, 213, 107, 0.36)');
    r1.addColorStop(0.48, 'rgba(168, 85, 247, 0.18)');
    r1.addColorStop(1, 'rgba(0,0,0,0)');
    g.fillStyle = r1;
    g.fillRect(0, 0, rw, rh);
  }

  // B1F1: one gradient for all three shafts, in the shaft's own coordinates (1 long, 1 to each side)
  var beamGrad = null, beamShape = null;
  function drawSpectrumBeams(rw, rh, g, time) {
    g.globalCompositeOperation = 'screen';
    if (!beamGrad) {
      beamGrad = g.createLinearGradient(0, -1, 0, 1);
      for (var s = 0; s < SPECTRUM.length; s++) beamGrad.addColorStop(s / (SPECTRUM.length - 1), SPECTRUM[s]);
      beamShape = new Path2D('M0 0L1 -1L1 1Z');
    }
    var len = Math.hypot(rw, rh) * 1.35;
    g.fillStyle = beamGrad;
    for (var i = 0; i < 3; i++) {
      var ang = (14 + i * 13 + 6 * Math.sin(time * 0.21 + i * 1.7)) * Math.PI / 180;
      var spread = (5.5 + 1.5 * Math.sin(time * 0.33 + i)) * Math.PI / 180;
      var along = Math.cos(spread) * len, across = Math.sin(spread) * len, c = Math.cos(ang), n = Math.sin(ang);
      g.setTransform(c * along, n * along, -n * across, c * across, -rw * 0.10, rh * 0.22);
      g.globalAlpha = (0.14 + 0.05 * Math.sin(time * 0.5 + i * 2.1));
      g.fill(beamShape);
    }
  }

  // ---- EXACT Android NowPlaying.java drawHiResAura() (Gold / Blue / Master Rainbow + 12 Sparkles!) ----
  function fitCanvas(canvas, w, h, dpr) {
    var nw = Math.round(w * dpr), nh = Math.round(h * dpr);
    if (canvas.width !== nw || canvas.height !== nh) {
      canvas.width = nw; canvas.height = nh;
      return true;
    }
    return false;
  }

  /** Whether the ring around the cover is on the screen (asked four times a second). */
  var auraSeen = false, auraAskedAt = 0;
  function auraShown() {
    var now = performance.now();
    if (now - auraAskedAt >= 250 || !auraSeen) { auraAskedAt = now; auraSeen = $('np-aura-canvas').clientWidth > 0; }
    return auraSeen;
  }

  function drawHiResAura(now) {
    var canvas = $('np-aura-canvas');
    var wrap = $('np-art-wrap');
    if (!canvas || !wrap) return;
    if (hiResTier === 'none' || hiResTier === 'cd' || window.Bridge.prefs.dsp.hiResGlow === false) {
      auraStill = true;
      if (!auraCleared && canvas.width > 0 && canvas.height > 0) {
        var cg = canvas.getContext('2d');
        cg.clearRect(0, 0, canvas.width, canvas.height);
        auraCleared = true;
      }
      return;
    }
    auraStill = !auraShown();
    if (auraStill) return;   // the full-screen cover has no ring: nothing is painted for nobody
    auraCleared = false;
    var dpr = window.devicePixelRatio || 1;
    var w = canvas.clientWidth || 360;
    var h = canvas.clientHeight || 360;
    fitCanvas(canvas, w, h, dpr);
    var g = canvas.getContext('2d');
    g.save();
    g.scale(dpr, dpr);
    g.clearRect(0, 0, w, h);

    // measured every time: the cover changes shape between songs (16:9 and square) and shrinks while paused
    var stageR = canvas.getBoundingClientRect(), artR = wrap.getBoundingClientRect();
    var left = artR.left - stageR.left, top = artR.top - stageR.top, aw = artR.width, ah = artR.height;
    var rad = (window.One.on() ? parseFloat(getComputedStyle(wrap).borderTopLeftRadius) : 20) * aw / (wrap.offsetWidth || aw);
    var time = (now - t0) / 1000;
    var pulse = 0.78 + 0.22 * Math.sin(time * 1.9);

    function roundRectPath(x, y, rw, rh, r) {
      g.beginPath();
      g.roundRect(x, y, rw, rh, r);
    }

    if (hiResTier === 'master') {
      drawMasterRing(g, left, top, aw, ah, rad, time, pulse, roundRectPath);
    } else if (hiResTier === 'blue') {
      drawBlueRings(g, left, top, aw, ah, rad, pulse, roundRectPath);
    } else if (hiResTier === 'gold') {
      drawGoldRings(g, left, top, aw, ah, rad, pulse, roundRectPath);
    }
    g.restore();
  }

  function drawBlueRings(g, left, top, aw, ah, rad, pulse, roundRectPath) {
    var blues = ['#2563EB', '#38BDF8', '#7DD3FC', '#BAE6FD'];
    var bsp = [10, 6, 3, 1.2], bw = [10, 6, 3, 1.5], ba = [0.16, 0.28, 0.48, 0.90];
    for (var bi = 0; bi < bsp.length; bi++) {
      roundRectPath(left - bsp[bi], top - bsp[bi], aw + bsp[bi] * 2, ah + bsp[bi] * 2, rad + bsp[bi]);
      g.strokeStyle = blues[bi]; g.lineWidth = bw[bi]; g.globalAlpha = ba[bi] * (bi === 3 ? 1 : pulse); g.stroke();
    }
  }

  function drawGoldRings(g, left, top, aw, ah, rad, pulse, roundRectPath) {
    var gsp = [8, 4, 1.2], gw = [8, 4, 1.5], ga = [0.16, 0.30, 0.80];
    for (var gi = 0; gi < gsp.length; gi++) {
      roundRectPath(left - gsp[gi], top - gsp[gi], aw + gsp[gi] * 2, ah + gsp[gi] * 2, rad + gsp[gi]);
      g.strokeStyle = '#FFD56B'; g.lineWidth = gw[gi]; g.globalAlpha = ga[gi] * (gi === 2 ? 1 : pulse); g.stroke();
    }
  }

  function drawMasterRing(g, left, top, aw, ah, rad, time, pulse, roundRectPath) {
    var cx = left + aw * 0.5, cy = top + ah * 0.5;
    var sweep = g.createConicGradient ? g.createConicGradient((time * 0.6) % (Math.PI * 2), cx, cy) : g.createLinearGradient(left, top, left + aw, top + ah);
    MASTER_RING.forEach(function (col, index) { sweep.addColorStop(index / (MASTER_RING.length - 1), col); });
    var spreads = [11, 6.5, 3.2, 1.2], widths = [11, 6, 3.2, 1.6], alphas = [0.16, 0.28, 0.48, 0.92];
    for (var i = 0; i < spreads.length; i++) {
      var sp = spreads[i];
      roundRectPath(left - sp, top - sp, aw + sp * 2, ah + sp * 2, rad + sp);
      g.strokeStyle = sweep;
      g.lineWidth = widths[i];
      g.globalAlpha = alphas[i] * (i === 3 ? 1 : pulse);
      g.stroke();
    }
    // 12 twinkling sparkles
    for (var k = 0; k < 12; k++) {
      var ang = (k * Math.PI * 2 / 12) + time * 0.16;
      var tw = 0.25 + 0.75 * (0.5 + 0.5 * Math.sin(time * 2.6 + k * 1.7));
      var px = cx + Math.cos(ang) * (aw * 0.5 + 11) * (0.94 + 0.06 * Math.sin(time + k));
      var py = cy + Math.sin(ang) * (ah * 0.5 + 11) * (0.94 + 0.06 * Math.cos(time * 1.1 + k));
      g.beginPath();
      g.arc(px, py, 1.4 + 1.2 * tw, 0, Math.PI * 2);
      g.fillStyle = MASTER_RING[k % (MASTER_RING.length - 1)];
      g.globalAlpha = 0.85 * tw;
      g.fill();
    }
  }

  // ---- EXACT Seekbar per Style: A style: a plain bar, G style: one.js, Android style: a wavy line ----
  function drawSeekbar(now, frac) {
    var canvas = $('np-wave-canvas');
    if (!canvas) return;
    var dpr = window.devicePixelRatio || 1;
    var w = canvas.clientWidth || 320;
    var h = canvas.clientHeight || 42;
    var resized = fitCanvas(canvas, w, h, dpr);
    var isE = document.documentElement.getAttribute('data-e') === '1';
    var f = Math.max(0, Math.min(1, frac));

    if (!isE && !window.One.on()) {
      // EXACT A-Style Seekbar (NowPlaying.java:2321-2332): sleek rounded bar, thickens on hover/scrub!
      // Skip BEFORE clearRect so an unchanged frame never flashes blank.
      var qPx = Math.round(f * w * 2);
      if (!resized && !waveDragging && !seekHover && seekThick < 0.005 && qPx === lastPlainSeekPx) {
        return;
      }
      lastPlainSeekPx = qPx;
    } else {
      lastPlainSeekPx = -1;
    }

    var g = canvas.getContext('2d');
    g.save();
    g.scale(dpr, dpr);
    g.clearRect(0, 0, w, h);

    if (window.One.on()) {
      window.One.wave.draw(g, w, h, f, playing && !waveDragging, waveDragging, now, dpr);
      g.restore();
      return;
    }

    if (isE) {
      // 안드로이드 스타일: M3 Expressive wavy progress with a bar handle (AiBar.wavy)
      return drawWavyBar(now, w, h, g, f);
    }

    drawPlainBar(w, h, g, f);
  }

  function drawWavyBar(now, w, h, g, f) {
    var eDt = waveLastTs ? Math.min(0.05, (now - waveLastTs) / 1000) : 0.016;
    waveLastTs = now;
    waveK += (((playing && !waveDragging) ? 1 : 0) - waveK) * Math.min(1, eDt * 6.2);
    var eLight = document.documentElement.getAttribute('data-theme') !== 'dark';   // the light theme has a light stage
    var eL = 8, eR = w - 8, eY = h * 0.5, head = eL + (eR - eL) * f, th = 5, gap = 9;
    var eGrad = g.createLinearGradient(eL, 0, Math.max(eL + 1, head), 0);
    var eStops = window.Bridge.eStops;
    eGrad.addColorStop(0, eStops[0]); eGrad.addColorStop(0.6, eStops[1]); eGrad.addColorStop(1, eStops[2]);
    g.lineCap = 'round'; g.lineWidth = th;
    if (head + gap < eR) {
      g.beginPath(); g.moveTo(head + gap, eY); g.lineTo(eR, eY);
      g.strokeStyle = eLight ? 'rgba(31, 31, 31, 0.16)' : 'rgba(255, 255, 255, 0.28)'; g.stroke();
      g.beginPath(); g.arc(eR, eY, 2.4, 0, Math.PI * 2); g.fillStyle = eStops[2]; g.fill();
    }
    var stop = head - gap * 0.6;
    if (stop > eL + 2) {
      var len = 26, amp = th * 0.72 * waveK, ph = ((now - t0) / 1000) * 5.2;
      g.beginPath();
      for (var x = eL; ; x = Math.min(stop, x + 1.5)) {
        var y = eY + amp * Math.min(1, (x - eL) / len) * Math.sin((x - eL) / len * Math.PI * 2 - ph);
        if (x === eL) g.moveTo(x, y); else g.lineTo(x, y);
        if (x >= stop) break;
      }
      g.strokeStyle = eGrad; g.stroke();
    }
    var hw = waveDragging ? 2.5 : 4.5;
    g.beginPath(); g.roundRect(head - hw / 2, eY - 11, hw, 22, hw / 2);
    g.fillStyle = eLight ? '#1f1f1f' : '#ffffff'; g.fill();
    g.restore();
    return;
  }

  function drawPlainBar(w, h, g, f) {
    var targetT = (waveDragging || seekHover) ? 1 : 0;
    seekThick += (targetT - seekThick) * 0.22;
    if (!waveDragging && !seekHover && seekThick < 0.005) seekThick = 0;
    var pad = 6 - 4 * seekThick;
    var bh = 6 + 5 * seekThick;
    var cy = h * 0.5;
    var span = Math.max(10, w - pad * 2);

    g.beginPath();
    g.roundRect(pad, cy - bh * 0.5, span, bh, bh * 0.5);
    g.fillStyle = 'rgba(255, 255, 255, 0.24)';
    g.fill();

    if (f > 0.001) {
      g.save();
      g.beginPath();
      g.rect(pad, 0, span * f, h);
      g.clip();
      g.beginPath();
      g.roundRect(pad, cy - bh * 0.5, span, bh, bh * 0.5);
      g.fillStyle = waveDragging ? '#ffffff' : 'rgba(255, 255, 255, 0.88)';
      g.fill();
      g.restore();
    }
    g.restore();
    return;
  }

  // ---- Queue Panel (with drag-reorder FLIP/remove/clear/save-as-Unified) & 60fps Synced Lyrics ----
  var qDragIdx = -1;
  function buildQueueItemKeys(list) {
    var counts = Object.create(null);
    return list.map(function (t) {
      var base = (t && (t.id || t.uri || t.title)) || 'item';
      var c = counts[base] || 0;
      counts[base] = c + 1;
      return base + '#' + c;
    });
  }

  function snapshotQueueRects(panel) {
    var map = Object.create(null);
    if (!panel) return map;
    var items = panel.querySelectorAll('.q-item[data-q-key]');
    for (var i = 0; i < items.length; i++) {
      var k = items[i].dataset.qKey;
      if (k) map[k] = items[i].getBoundingClientRect().top;
    }
    return map;
  }

  function animateQueueFlip(panel, beforeMap, movedKey) {
    if (!panel || prefersReducedMotion()) return;
    var items = panel.querySelectorAll('.q-item[data-q-key]');
    var moving = [];
    for (var i = 0; i < items.length; i++) {
      var el = items[i];
      var k = el.dataset.qKey;
      if (!k || !(k in beforeMap)) continue;
      var dy = beforeMap[k] - el.getBoundingClientRect().top;
      if (Math.abs(dy) >= 1) {
        el.style.transition = 'none';
        el.style.transform = 'translateY(' + dy.toFixed(1) + 'px)';
        moving.push(el);
      }
      if (movedKey && k === movedKey) {
        el.classList.remove('is-settled');
        void el.offsetWidth;
        el.classList.add('is-settled');
      }
    }
    if (!moving.length) return;
    void panel.offsetHeight;
    requestAnimationFrame(function () {
      for (var j = 0; j < moving.length; j++) {
        moving[j].style.transition = 'transform 300ms cubic-bezier(0.22, 1, 0.36, 1)';
        moving[j].style.transform = 'translateY(0)';
      }
      setTimeout(function () {
        for (var j = 0; j < moving.length; j++) {
          moving[j].style.transition = '';
          moving[j].style.transform = '';
        }
      }, 340);
    });
  }

  function moveQueueItem(from, to) {
    var n = queue.length;
    if (from < 0 || from >= n || to < 0 || to >= n || from === to) return;
    var panel = $('np-queue-panel');
    var beforeKeys = buildQueueItemKeys(queue);
    var movedKey = beforeKeys[from];
    var beforeMap = snapshotQueueRects(panel);
    var item = queue.splice(from, 1)[0];
    queue.splice(to, 0, item);
    if (queueIdx === from) queueIdx = to;
    else if (from < queueIdx && to >= queueIdx) queueIdx--;
    else if (from > queueIdx && to <= queueIdx) queueIdx++;
    renderQueuePanel();
    animateQueueFlip(panel, beforeMap, movedKey);
    saveSessionSoon();
    pushOverrideSnapshot();
  }

  /** B1C6: how much is still to come, e.g. "12곡 · 43분 남음". Shuffled, the songs not heard yet count. */
  function queueLeftText() {
    var left = queue.filter(function (t, i) { return i !== queueIdx && (window.Bridge.prefs.shuffle ? !heard.has(t) : i > queueIdx); });
    if (!left.length) return '';
    var minutes = Math.round(left.reduce(function (sum, t) { return sum + (Number(t.duration) || 0); }, 0) / 60000);
    var time = minutes < 1 ? '' : minutes < 60 ? ' · ' + minutes + L('분') : ' · ' + Math.floor(minutes / 60) + L('시간') + (minutes % 60 ? ' ' + minutes % 60 + L('분') : '');
    return Ln(left.length, L('곡')) + time + L(' 남음');
  }

  var queueRows = null; // B1E8: only the rows around the visible part exist
  var queueShownFor = null; // the playing song the queue was last scrolled to

  // Opening the queue or a new song brings the playing row into view, with the song before it above.
  function showPlayingRow(opened) {
    var panel = $('np-queue-panel'), song = queue[queueIdx];
    if (!panel || !song || !panel.clientHeight || (!opened && queueShownFor === song.id)) return;
    if (!queueRows) return;
    queueShownFor = song.id;
    queueRows.update();
    var top = queueRows.topOf(queueIdx), high = queueRows.height;
    if (top < 0 || top + high > panel.clientHeight) { panel.scrollTop += top - high; queueRows.update(); }
  }

  // ---------------------------------------------------------------- B1E4: several songs of the queue at once
  var queuePicked = null, lastQueuePick = -1;
  function startQueuePick() {
    if (queue.length < 2) return;
    queuePicked = new Set();
    lastQueuePick = -1;
    var bar = $('np-q-pickbar');
    bar.innerHTML = L('<button data-pick="end" title="선택 끝내기">') + window.Icons.svg('close') + '</button><span></span>'
      + L('<button class="dt-pick-all" data-pick="all">전체</button><button data-pick="more" title="고른 곡으로 할 일">') + window.Icons.svg('more') + '</button>';
    bar.onclick = function (e) {
      var b = e.target.closest('[data-pick]');
      if (!b) return;
      if (b.dataset.pick === 'end') endQueuePick();
      else if (b.dataset.pick === 'all') pickAllUpcoming();
      else openQueuePicked(b);
    };
    renderQueuePanel();
    window.Glass.attachSurface(bar);
    window.Glass.refreshAll();
  }

  function endQueuePick() {
    if (!queuePicked) return;
    queuePicked = null;
    renderQueuePanel();
  }

  /** The songs in the order of the queue; one that left it or plays now is no longer chosen. */
  function pickedInQueue() {
    return queue.filter(function (t, i) { return i !== queueIdx && queuePicked.has(t); });
  }

  function syncQueuePick() {
    var panel = $('np-queue-panel'), bar = $('np-q-pickbar');
    if (queuePicked && queue.length < 2) queuePicked = null;
    panel.classList.toggle('is-picking', !!queuePicked);
    if (bar) bar.classList.toggle('is-hidden', !queuePicked || npPane !== 'queue');
    if ($('np-q-pick')) $('np-q-pick').classList.toggle('is-hidden', queue.length < 2);
    if (!queuePicked) return;
    queuePicked = new Set(pickedInQueue());
    if (bar) bar.querySelector('span').textContent = Ln(queuePicked.size, L('곡'));
    panel.querySelectorAll('.q-item').forEach(function (r) { r.classList.toggle('is-picked', queuePicked.has(queue[Number(r.dataset.qIdx)])); });
  }

  /** Shift marks everything since the last one. */
  function clickQueuePick(at, shift) {
    if (at === queueIdx) return;
    if (shift && lastQueuePick >= 0) {
      for (var i = Math.min(at, lastQueuePick); i <= Math.max(at, lastQueuePick); i++) if (queue[i]) queuePicked.add(queue[i]);
    } else if (!queuePicked.delete(queue[at])) queuePicked.add(queue[at]);
    lastQueuePick = at;
    syncQueuePick();
  }

  function pickAllUpcoming() {
    var next = queue.slice(queueIdx + 1), all = next.every(function (t) { return queuePicked.has(t); });
    if (all) queuePicked.clear();
    else next.forEach(function (t) { queuePicked.add(t); });
    syncQueuePick();
  }

  /** Takes the songs out of the queue, or puts them right after the playing one. */
  function rearrangePicked(songs, next) {
    var gone = new Set(songs), before = queue.slice(), at = queueIdx, playing = queue[queueIdx];
    if (gone.has(playing)) songs = songs.filter(function (t) { return t !== playing; });
    var head = queue.slice(0, queueIdx).filter(function (t) { return !gone.has(t); });
    var tail = queue.slice(queueIdx + 1).filter(function (t) { return !gone.has(t); });
    queue = head.concat(queueIdx >= 0 ? [playing] : [], next ? songs : [], tail);
    queueIdx = queueIdx >= 0 ? head.length : -1;
    asked = (next ? songs : []).concat(asked.filter(function (t) { return !gone.has(t); }));
    queuePicked = null;
    renderQueuePanel();
    saveSessionSoon();
    pushOverrideSnapshot();
    if (next) window.Bridge.toast(L('다음에 재생해요'));
    else offerQueueUndo(L('대기열에서 뺐어요'), before, at);
  }

  function openQueuePicked(button) {
    var songs = pickedInQueue();
    if (!songs.length) { window.Bridge.toast(L('먼저 곡을 골라 주세요')); return; }
    window.Glass.menu(button, [
      { icon: 'queue', label: L('다음에 재생'), onClick: function () { rearrangePicked(songs, true); } },
      { icon: 'plus', label: L('공용 플레이리스트에 추가'), onClick: function () { endQueuePick(); window.Unified.openAddSheet(songs); } },
      { icon: 'trash', label: L('대기열에서 제거'), danger: true, onClick: function () { rearrangePicked(songs, false); } }
    ], { pill: $('np-q-pickbar') });
  }

  function lengthOf(track) { return track && track.duration > 0 ? window.Bridge.fmtTime(track.duration) : ''; }

  /** The lengths YouTube Music told later go into the rows that are there already. */
  function showLengths() {
    document.querySelectorAll('#np-queue-panel .q-time').forEach(function (el) { el.textContent = lengthOf(queue[Number(el.parentNode.dataset.qIdx)]); });
    if ($('np-queue-left')) $('np-queue-left').textContent = queueLeftText();
    saveSessionSoon();
  }

  function renderQueuePanel() {
    var panel = $('np-queue-panel');
    if (!panel) return;
    window.YouTubeMusic.askLengths(queue.slice(Math.max(0, queueIdx)).concat(queue.slice(0, Math.max(0, queueIdx))), showLengths);
    requestAnimationFrame(function () { showPlayingRow(false); window.One.dots(); });
    if ($('np-queue-left')) $('np-queue-left').textContent = queueLeftText();
    if ($('np-q-save')) $('np-q-save').classList.toggle('is-hidden', !queue.length);
    if ($('np-q-clear')) $('np-q-clear').classList.toggle('is-hidden', !queue.length);
    var scrolled = panel.scrollTop;
    if (queueRows) { queueRows.stop(); queueRows = null; }
    if (!queue.length) {
      syncQueuePick();
      panel.innerHTML = L('<div style="padding:36px 4px;color:var(--np-dim,rgba(255,255,255,0.52));font-size:16px;font-weight:700">대기 목록에 항목이 없습니다.</div>');
      return;
    }
    var keys = buildQueueItemKeys(queue);
    panel.innerHTML = '';
    queueRows = new window.RowWindow({
      scroller: panel, box: panel, count: queue.length, height: window.One.on() ? 68 : 69, scrollTo: scrolled,
      make: function (i) { return queueRow(panel, queue[i], i, keys[i]); }
    });
    syncQueuePick();
  }

  /** One row; it is made again whenever the queue changes, so its place never goes stale. */
  function queueRow(panel, track, i, key) {
    var isCur = i === queueIdx;
    var row = document.createElement('div');
    row.className = 'q-item' + (isCur ? ' is-current' : '');
    row.draggable = !queuePicked;
    row.dataset.qIdx = String(i);
    row.dataset.qKey = key;
    row.innerHTML = L('<span class="q-drag-handle" title="드래그하여 순서 변경" aria-hidden="true">⋮⋮</span>')
      + '<div class="q-art' + window.Motion.wideCls(track.art) + '">' + (track.art ? '<img src="' + window.Bridge.escapeHtml(track.art) + '">' : '<div class="m-art-ph" style="background:rgba(255,255,255,0.12);color:var(--np-dim,rgba(255,255,255,0.55))">' + window.Icons.svg('music') + '</div>') + '</div>'
      + '<div class="q-meta"><div class="q-title">' + window.Bridge.escapeHtml(track.title) + '</div>'
      + '<div class="q-sub">' + window.Bridge.escapeHtml(track.artist) + '</div></div>'
      + window.Unified.badgeHtml(track.source)
      + (isCur ? '<div class="eq-bars' + (playing ? ' is-anim' : '') + '"><i></i><i></i><i></i><i></i></div>'
        : '<span class="q-time" style="font-size:12px;color:var(--np-dim,rgba(255,255,255,0.52));min-width:34px;text-align:right">' + lengthOf(track) + '</span>');
    // Item 2: inline add-to-playlist button on every queue row
    var addPlBtn = document.createElement('button');
    addPlBtn.className = 'q-add-pl';
    addPlBtn.title = L('플레이리스트에 추가');
    addPlBtn.innerHTML = '<svg width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round"><line x1="12" y1="5" x2="12" y2="19"/><line x1="5" y1="12" x2="19" y2="12"/></svg>';
    addPlBtn.onclick = function (event) {
      event.stopPropagation();
      if (window.Unified && window.Unified.openAddSheet) window.Unified.openAddSheet(track);
    };
    row.appendChild(addPlBtn);
    if (!isCur) {
      var rm = document.createElement('button'); rm.className = 'q-rm'; rm.title = L('대기열에서 제거');
      rm.innerHTML = window.Icons.svg('close');
      var removeThis = function () {
        if (row.classList.contains('is-removing')) return;
        rm.disabled = true;
        var doRemove = function () {
          var beforeMap = snapshotQueueRects(panel), before = queue.slice(), at = queueIdx;
          queue.splice(i, 1);
          if (i < queueIdx) queueIdx--;
          renderQueuePanel();
          animateQueueFlip(panel, beforeMap, '');
          saveSessionSoon();
          pushOverrideSnapshot();
          offerQueueUndo(L('대기열에서 뺐어요'), before, at);
        };
        if (prefersReducedMotion()) { doRemove(); return; }
        row.classList.add('is-removing');
        setTimeout(doRemove, 170);
      };
      rm.onclick = function (event) { event.stopPropagation(); removeThis(); };
      row.appendChild(rm);
      // Item 2: horizontal pointer swipe-to-remove matching mobile
      var swStartX = 0, swStartY = 0, swActive = false, swId = -1;
      row.addEventListener('pointerdown', function (ev) {
        if (queuePicked || ev.target && ev.target.closest && ev.target.closest('.q-drag-handle, .q-rm, .q-add-pl')) return;
        swStartX = ev.clientX; swStartY = ev.clientY; swActive = false; swId = ev.pointerId;
      });
      row.addEventListener('pointermove', function (ev) {
        if (swId !== ev.pointerId || ev.buttons === 0 || qDragIdx >= 0) return;
        var dx = ev.clientX - swStartX, dy = ev.clientY - swStartY;
        if (!swActive && Math.abs(dx) > 14 && Math.abs(dx) > Math.abs(dy) * 1.5) swActive = true;
        if (!swActive) return;
        row.style.transform = 'translateX(' + dx + 'px)';
        row.style.opacity = String(Math.max(0.35, 1 - Math.abs(dx) / 180));
      });
      var endSwipe = function (ev) {
        if (swId !== ev.pointerId) return;
        swId = -1;
        if (!swActive) return;
        swActive = false;
        var dx = ev.clientX - swStartX;
        if (Math.abs(dx) > 96) {
          row.style.transform = 'translateX(' + (dx > 0 ? 220 : -220) + 'px)';
          row.style.opacity = '0';
          removeThis();
        } else {
          row.style.transform = '';
          row.style.opacity = '';
        }
      };
      row.addEventListener('pointerup', endSwipe);
      row.addEventListener('pointercancel', endSwipe);
    }
    row.addEventListener('dragstart', function (ev) {
      qDragIdx = i;
      if (queueRows) queueRows.keepAll = true; // taking the dragged row away would end the drag
      row.classList.add('is-dragging');
      if (ev.dataTransfer) { ev.dataTransfer.effectAllowed = 'move'; ev.dataTransfer.setData('text/plain', String(i)); }
    });
    row.addEventListener('dragover', function (ev) {
      if (qDragIdx < 0 || qDragIdx === i) return;
      ev.preventDefault();
      var rect = row.getBoundingClientRect();
      var below = ev.clientY > rect.top + rect.height * 0.5;
      row.classList.toggle('is-drop-above', !below);
      row.classList.toggle('is-drop-below', below);
    });
    row.addEventListener('dragleave', function () {
      row.classList.remove('is-drop-above', 'is-drop-below');
    });
    row.addEventListener('drop', function (ev) {
      ev.preventDefault();
      var from = qDragIdx;
      var rect = row.getBoundingClientRect();
      var below = ev.clientY > rect.top + rect.height * 0.5;
      row.classList.remove('is-drop-above', 'is-drop-below');
      qDragIdx = -1;
      if (from < 0 || from === i) return;
      var to = below ? (from < i ? i : i + 1) : (from < i ? i - 1 : i);
      moveQueueItem(from, Math.max(0, Math.min(queue.length - 1, to)));
    });
    row.addEventListener('dragend', function () {
      qDragIdx = -1;
      if (queueRows) queueRows.keepAll = false;
      row.classList.remove('is-dragging', 'is-drop-above', 'is-drop-below');
    });
    if (queuePicked && !isCur) { var mark = document.createElement('i'); mark.className = 'q-mark'; row.appendChild(mark); }
    row.addEventListener('click', function (ev) { if (queuePicked) clickQueuePick(i, ev.shiftKey); else playAt(i); });
    row.addEventListener('contextmenu', function (event) { event.preventDefault(); openTrackMenu({ x: event.clientX, y: event.clientY }, track); });
    if (queuePicked) row.classList.toggle('is-picked', queuePicked.has(track));
    return row;
  }

  function loadLyrics(force) {
    var panel = $('np-lyrics-panel');
    if (!panel) return;
    if (!currentTrack) {
      if ($('np-lyrics-provider')) $('np-lyrics-provider').textContent = '';
      panel.innerHTML = L('<div style="padding:36px 4px;color:var(--np-dim,rgba(255,255,255,0.52));font-size:16px;font-weight:700">여기에서 가사를 보려면 노래를 재생하십시오.</div>');
      return;
    }
    lyricsTrackId = currentTrack.id;
    activeLyricIdx = -1;
    var instant = !force && window.Lyrics.cachedNow ? window.Lyrics.cachedNow(currentTrack) : null;
    if (instant) { lyricsData = instant; renderLyricsPanel(); return; }
    lyricsData = null;
    lyricsAsked = true;
    syncLyricStrip(true);
    $('np-lyrics-provider').textContent = L('로딩중...');
    $('np-sync-val').textContent = window.Lyrics.getOffset(currentTrack).toFixed(1) + 's';
    panel.innerHTML = L('<div style="padding:28px 4px;display:flex;flex-direction:column;gap:6px"><div style="color:var(--np-dim,rgba(255,255,255,0.82));font-size:16px;font-weight:700">가사를 불러오고 있어요...</div><div style="color:var(--np-dim,rgba(255,255,255,0.52));font-size:13px">싱크 가사와 번역을 찾는 중입니다</div></div>');
    var trackId = currentTrack.id;
    window.Lyrics.fetch(currentTrack, force).catch(function () { return null; }).then(function (result) {
      if (!currentTrack || currentTrack.id !== trackId) return;
      lyricsAsked = false;
      lyricsData = result;
      renderLyricsPanel();
    });
  }

  function renderLyricsPanel() {
    var panel = $('np-lyrics-panel');
    if (!panel) return;
    if (!currentTrack) {
      if ($('np-lyrics-provider')) $('np-lyrics-provider').textContent = '';
      panel.innerHTML = L('<div style="padding:36px 4px;color:var(--np-dim,rgba(255,255,255,0.52));font-size:16px;font-weight:700">여기에서 가사를 보려면 노래를 재생하십시오.</div>');
      return;
    }
    if (lyricsData && lyricsData.instrumental) {
      $('np-lyrics-provider').textContent = lyricsData.provider || L('간주중');
      panel.innerHTML = L('<div style="padding:36px 4px;color:var(--np-dim,rgba(255,255,255,0.72));font-size:18px;font-weight:700">간주중...</div>');
      syncLyricStrip(true);
      return;
    }
    if (!lyricsData || !lyricsData.lines || !lyricsData.lines.length) {
      $('np-lyrics-provider').textContent = L('가사 없음');
      panel.innerHTML = '<div style="padding:28px 4px;display:flex;flex-direction:column;gap:14px;align-items:flex-start">'
        + L('<div style="color:var(--np-dim,rgba(255,255,255,0.72));font-size:16px;font-weight:700">가사가 없는 곡입니다.</div>')
        + L('<button class="np-sync-btn" id="np-lyr-empty-add" style="padding:8px 14px;font-size:13px">나무위키 템플릿 / 로컬 가사 추가</button></div>');
      var emptyAddBtn = $('np-lyr-empty-add');
      if (emptyAddBtn) emptyAddBtn.addEventListener('click', function () { openLocalLyricsSheet(currentTrack); });
      syncLyricStrip(true);
      return;
    }
    $('np-lyrics-provider').textContent = lyricsData.provider + (lyricsData.synced ? L(' · 싱크') : L(' · 일반')) + ' ⌄';
    var frag = document.createDocumentFragment();
    var showTrans = window.Bridge.prefs.lyricsKoTrans !== false;
    var showRoman = window.Bridge.prefs.lyrShowRoman === true;
    syncLyricExtraButtons();
    lyricsData.lines.forEach(function (line, index) {
      addLyricLine(frag, showTrans, showRoman, line, index);
    });
    panel.innerHTML = '';
    panel.appendChild(frag);
    cachedLyricLines = Array.prototype.slice.call(panel.querySelectorAll('.lyr-line'));
    cachedLyricWords = cachedLyricLines.map(function (node) {
      var list = node.querySelectorAll('.lyr-word');
      return list.length ? Array.prototype.slice.call(list) : null;
    });
    cachedWordSung = cachedLyricWords.map(function (ws) { return ws ? -1 : -2; });
    if (window.One.on() && lyricsData.synced) window.One.glide(panel, cachedLyricLines, activeLyricIdx, true);
    syncLyricStrip(true);
  }

  function addLyricLine(frag, showTrans, showRoman, line, index) {
    var div = document.createElement('div');
    div.className = 'lyr-line';
    div.setAttribute('data-idx', String(index));
    if (line.interlude) div.innerHTML = '<div class="lyr-dots"><span></span><span></span><span></span></div>';
    else if (line.words && line.words.length) {
      div.innerHTML = '<div class="lyr-text">' + line.words.map(function (w, wi) {
        return '<span class="lyr-word" data-wi="' + wi + '">' + window.Bridge.escapeHtml(w.text) + '</span>';
      }).join('') + '</div>' + (showRoman && line.roman ? '<div class="lyr-roman">' + window.Bridge.escapeHtml(line.roman) + '</div>' : '')
        + (showTrans && line.trans ? '<div class="lyr-trans">' + window.Bridge.escapeHtml(line.trans) + '</div>' : '');
    } else {
      div.innerHTML = '<div class="lyr-text">' + window.Bridge.escapeHtml(line.text) + '</div>'
        + (showRoman && line.roman ? '<div class="lyr-roman">' + window.Bridge.escapeHtml(line.roman) + '</div>' : '')
        + (showTrans && line.trans ? '<div class="lyr-trans">' + window.Bridge.escapeHtml(line.trans) + '</div>' : '');
    }
    if (line.t >= 0) div.addEventListener('click', function () { seek(line.t); });
    if (!line.interlude) div.addEventListener('contextmenu', function (e) { e.preventDefault(); e.stopPropagation(); window.LyricsCard.open(currentTrack, line); });
    frag.appendChild(div);
  }

  function adjustLyricsOffset(delta) {
    if (!currentTrack) return;
    var value = window.Lyrics.adjustOffset(currentTrack, delta);
    $('np-sync-val').textContent = (value > 0 ? '+' : '') + value.toFixed(1) + 's';
  }

  function updateLyricsHighlight(curMs) {
    if (!npOpen || npPane !== 'lyrics' || !lyricsData || !lyricsData.synced) return;
    var t = curMs + window.Lyrics.getOffset(currentTrack) * 1000;
    var lines = lyricsData.lines;
    var found = -1;
    for (var i = 0; i < lines.length; i++) { if (lines[i].t <= t) found = i; else break; }
    if (found !== activeLyricIdx) {
      if (activeLyricIdx >= 0 && cachedLyricLines[activeLyricIdx]) cachedLyricLines[activeLyricIdx].classList.remove('is-active');
      var had = activeLyricIdx >= 0;
      activeLyricIdx = found;
      if (found >= 0 && cachedLyricLines[found]) {
        cachedLyricLines[found].classList.add('is-active');
        if (window.One.on()) window.One.glide($('np-lyrics-panel'), cachedLyricLines, found, !had);
        else cachedLyricLines[found].scrollIntoView({ behavior: 'smooth', block: 'center' });
      }
    }
    if (found >= 0 && lines[found].words && cachedLyricWords[found]) {
      var spans = cachedLyricWords[found];
      var words = lines[found].words;
      var sung = 0;
      for (var wi = 0; wi < words.length; wi++) {
        if (t >= words[wi].t) sung = wi + 1; else break;
      }
      if (sung !== cachedWordSung[found]) {
        cachedWordSung[found] = sung;
        for (var j = 0; j < spans.length; j++) spans[j].classList.toggle('is-sung', j < sung);
      }
    }
  }

  /** How fast the song's own clock runs: only music on this PC can be sped up or slowed down. */
  function songRate() {
    return currentTrack && currentTrack.source === 'local' && !overrideRemote ? window.LocalMusic.rate : 1;
  }

  function advancePlaybackClock(now) {
    if (playing && lastTickTs > 0 && !waveDragging) {
      var dt = now - lastTickTs;
      if (dt > 0 && dt < 5000) {
        dt *= songRate();
        posMs = Math.min(durMs || posMs + dt, posMs + dt);
      }
      lastTickTs = now;
    }
  }

  /** B1E9: how long one frame of this screen takes (180 Hz: 5.6 ms); asked again when the window moves or the player opens. */
  function measureScreen() {
    var gaps = [], last = 0;
    requestAnimationFrame(function step(now) {
      if (last) gaps.push(now - last);
      last = now;
      if (gaps.length < 12) { requestAnimationFrame(step); return; }
      gaps.sort(function (a, b) { return a - b; });
      if (gaps[5] > 2 && gaps[5] < 40) { screenFrame = gaps[5]; window.Calm.screen(screenFrame); }
    });
  }

  /** A hand on the bar, a fading cover and the moving sheet get every frame, everything else 60 a second. */
  function npFrameGap(fading) {
    if (waveDragging || seekHover || fading || window.Motion.sheet.moving || seekThick > 0 && !wavySeek()) return 0;
    return onlyLightMoves() ? 1000 / 30 : 1000 / 60;
  }

  /** B1F1: no wave, no bars and no timed lyrics: just the background and the ring, which are drawn 30 times a second anyway. */
  function onlyLightMoves() {
    return !wavySeek() && !calmMoves && !(lyricsData && lyricsData.synced);
  }

  function wavySeek() {
    var root = document.documentElement;
    return root.getAttribute('data-e') === '1' || root.getAttribute('data-style') === 'g';
  }

  /** Waits whole frames of this screen: a plain timer drifts against them, and motion then stutters. */
  function nextNpFrame(gap, drawnAt) {
    var frames = Math.max(1, Math.round(gap / screenFrame));
    var wait = (frames - 0.5) * screenFrame - (performance.now() - drawnAt);
    if (frames === 1 || wait < 1) { rafId = requestAnimationFrame(tickNp); return; }
    npTimer = setTimeout(function () { npTimer = 0; rafId = requestAnimationFrame(tickNp); }, wait);
  }

  function tickNp(now) {
    rafId = 0;
    if (!npOpen || document.hidden || window.__prismWinHidden) return;
    advancePlaybackClock(now);
    var fading = coverFadeStart && (now - coverFadeStart) < bgFadeMs() + 60;
    var activeCanvas = playing || waveDragging || seekHover || fading;
    if (activeCanvas || !pausedSettled) {
      // while the sheet moves its frames come first: the slow light behind it can wait
      if (now - lastBgFrameTs >= (window.Motion.sheet.moving ? 400 : 30)) {
        lastBgFrameTs = now;
        drawPrismBg(now);
      }
      if (!window.Motion.sheet.moving && now - lastAuraTs >= AURA_MS) { lastAuraTs = now; drawHiResAura(now); }
      calmMoves = window.Calm.step(now);
      drawSeekbar(now, durMs > 0 ? posMs / durMs : 0);
      syncTimeDisplays(false);
      updateLyricsHighlight(posMs);
      syncLyricStrip(false);
      pausedSettled = !activeCanvas && (!prevBlurredCoverCanvas || !coverFadeStart) && !(window.One.on() && window.One.wave.moving);
    }
    if (npOpen && !document.hidden && !window.__prismWinHidden && (playing || waveDragging || seekHover || fading || !pausedSettled)) {
      nextNpFrame(pausedSettled || playing ? npFrameGap(fading) : 0, now);
    }
  }

  function syncLoops() {
    if (rafId) { cancelAnimationFrame(rafId); rafId = 0; }
    if (npTimer) { clearTimeout(npTimer); npTimer = 0; }
    if (miniTimerId) { clearInterval(miniTimerId); miniTimerId = 0; }
    window.Calm.kick();
    window.One.dots();
    if (document.hidden || window.__prismWinHidden) return;
    if (npOpen) {
      pausedSettled = false;
      measureScreen();
      rafId = requestAnimationFrame(tickNp);
    } else if (playing) {
      syncTimeDisplays(false);
      miniTimerId = setInterval(function () {
        if (document.hidden || window.__prismWinHidden || npOpen || !playing) return;
        advancePlaybackClock(performance.now());
        syncTimeDisplays(false);
      }, 500);
    }
  }

  // ---- macOS 26 Tahoe NowPlaying Sheet Slide-Up / Slide-Down ----
  var sheetTimer = 0;

  function runSheetTransition(opening, speed) {
    if (sheetTimer) { clearTimeout(sheetTimer); sheetTimer = 0; }
    var el = $('now-playing');
    if (el && window.Motion.fluid()) { window.Motion.sheet.go(!!opening, speed); return; }
    window.Motion.sheet.stop(!!opening);
    document.body.classList.toggle('np-is-open', !!opening);
    if (!el) return;
    el.classList.remove('is-dragging');
    el.style.transform = '';
    el.style.borderRadius = '';
    if (opening) {
      el.setAttribute('aria-hidden', 'false');
      el.classList.add('is-open');
    } else {
      el.classList.remove('is-open');
      sheetTimer = setTimeout(function () {
        sheetTimer = 0;
        if (!npOpen) el.setAttribute('aria-hidden', 'true');
      }, 450);
    }
  }

  // Interactive drag-down on top handle to dismiss NowPlaying (with spring snap-back)
  (function bindDragDismiss() {
    var handle = $('np-close');
    var el = $('now-playing');
    if (!handle || !el) return;
    var down = false, startY = 0, curDy = 0;
    handle.addEventListener('pointerdown', function (e) {
      if (window.Motion.fluid() || e.target.closest('button, input, .np-top-vol-pill')) return;
      down = true; startY = e.clientY; curDy = 0;
      el.classList.add('is-dragging');
      try { handle.setPointerCapture(e.pointerId); } catch (_) {}
    });
    handle.addEventListener('pointermove', function (e) {
      if (!down) return;
      curDy = Math.max(0, e.clientY - startY);
      if (curDy > 3) {
        el.style.transform = 'translateY(' + curDy + 'px)';
        el.style.borderRadius = Math.min(26, curDy * 0.16).toFixed(1) + 'px';
      }
    });
    var end = function () {
      if (!down) return;
      down = false;
      el.classList.remove('is-dragging');
      if (curDy > 95) {
        el.style.transform = '';
        el.style.borderRadius = '';
        closeNowPlaying();
      } else {
        el.style.transform = '';
        el.style.borderRadius = '';
      }
    };
    handle.addEventListener('pointerup', end);
    handle.addEventListener('pointercancel', end);
  })();

  var npPaneRestored = false;
  function openNowPlaying(pane, held) {
    if (!npPaneRestored) { npPaneRestored = true; if (window.Bridge.prefs && window.Bridge.prefs.npPane) npPane = window.Bridge.prefs.npPane; }
    if (pane) setNpPane(pane, true);
    else setNpPane(npPane, true);
    var already = npOpen;
    npOpen = true;
    var npRoot = $('now-playing');
    if (npRoot) npRoot.classList.toggle('is-fs-cover', !!(window.Bridge.prefs && window.Bridge.prefs.fullscreenCover));
    lastPlainSeekPx = -1;
    renderQueuePanel();
    if (!currentTrack || lyricsTrackId !== currentTrack.id) loadLyrics(false);
    updateTrackVisuals();
    if (!already && !held) runSheetTransition(true);
    if (!already) lyricActivity();
    requestAnimationFrame(function () { showPlayingRow(true); });
    syncLoops();
  }

  function openNowPlayingFromOverride(senderName) {
    var el = $('now-playing');
    if (el) {
      clearTimeout(ovPopupTimer);
      el.classList.add('is-ov-popup');
      ovPopupTimer = setTimeout(function () {
        if ($('now-playing')) $('now-playing').classList.remove('is-ov-popup');
      }, 680);
    }
    openNowPlaying();
    var recvPill = $('np-ov-recv-pill');
    if (recvPill) {
      clearTimeout(ovRecvPillTimer);
      var nm = senderName || L('다른 기기');
      recvPill.innerHTML = window.Icons.svg('override') + '<span>' + window.Bridge.escapeHtml(nm + L('에서 이어받음')) + '</span>';
      recvPill.classList.remove('is-hidden');
      recvPill.setAttribute('aria-hidden', 'false');
      void recvPill.offsetWidth;
      recvPill.classList.add('is-visible');
      ovRecvPillTimer = setTimeout(function () {
        recvPill.classList.remove('is-visible');
        recvPill.setAttribute('aria-hidden', 'true');
        setTimeout(function () {
          if (!recvPill.classList.contains('is-visible')) recvPill.classList.add('is-hidden');
        }, 320);
      }, 2800);
    }
  }

  function closeNowPlaying(speed) {
    if (!npOpen) return;
    npOpen = false;
    runSheetTransition(false, speed);
    syncLoops();
  }

  function setNpPane(pane, force) {
    var next = pane === 'lyrics' ? 'lyrics' : (pane === 'cover' ? 'cover' : 'queue');
    // Item 6: re-clicking active lyrics collapses cleanly back to cover mode (unless restoring saved state)
    if (!force && pane === 'lyrics' && npPane === 'lyrics') next = 'cover';
    npPane = next;
    if (window.Bridge.prefs && window.Bridge.prefs.npPane !== npPane) { window.Bridge.prefs.npPane = npPane; window.Bridge.savePrefs(); }
    var np = $('now-playing');
    if (np) {
      np.classList.toggle('is-cover-only', npPane === 'cover');
      np.classList.toggle('is-fs-cover', !!(window.Bridge.prefs && window.Bridge.prefs.fullscreenCover));
    }
    lyricActivity();
    syncLyricStrip(true);
    var seg = $('np-pane-seg');
    if (seg) seg.setAttribute('data-pane', npPane);
    if ($('np-bp-lyrics')) $('np-bp-lyrics').classList.toggle('is-active', npPane === 'lyrics');
    if ($('np-bp-queue')) $('np-bp-queue').classList.toggle('is-active', npPane === 'queue');
    $('np-one-lyrics').classList.toggle('is-on', npPane === 'lyrics');
    $('np-one-queue').classList.toggle('is-on', npPane === 'queue');
    var queuePanel = $('np-queue-panel'), lyricsPanel = $('np-lyrics-panel');
    if (queuePanel) {
      queuePanel.classList.toggle('is-hidden', npPane !== 'queue');
      if (npPane === 'queue') { queuePanel.classList.remove('np-pane-anim'); void queuePanel.offsetWidth; queuePanel.classList.add('np-pane-anim'); }
    }
    if (lyricsPanel) {
      lyricsPanel.classList.toggle('is-hidden', npPane !== 'lyrics');
      if (npPane === 'lyrics') { lyricsPanel.classList.remove('np-pane-anim'); void lyricsPanel.offsetWidth; lyricsPanel.classList.add('np-pane-anim'); }
    }
    if ($('np-queue-head')) $('np-queue-head').classList.toggle('is-hidden', npPane !== 'queue');
    if ($('np-right-caps')) $('np-right-caps').classList.toggle('is-hidden', npPane !== 'queue');
    if ($('np-lyrics-tools')) $('np-lyrics-tools').classList.toggle('is-hidden', npPane !== 'lyrics');
    if (npPane === 'queue') showPlayingRow(true);
    else endQueuePick();
    if (npPane === 'lyrics') {
      if (currentTrack && !lyricsData) loadLyrics(false);
      else renderLyricsPanel();
    }
  }

  function openDeviceSheet() {
    var ovEnabled = !!(window.Bridge.prefs && window.Bridge.prefs.overrideEnabled === true);
    if (ovEnabled) window.Bridge.invoke('override.probe').catch(function () {});
    window.Glass.sheet(L('출력 기기'), function (body, close) {
      var list = document.createElement('div');
      list.style.display = 'flex'; list.style.flexDirection = 'column'; list.style.gap = '6px';

      if (overrideRemote) {
        addReclaimButton(close, list);
      }

      addThisPcRow(close, list);

      var ovContainer = document.createElement('div');
      ovContainer.style.display = 'flex'; ovContainer.style.flexDirection = 'column'; ovContainer.style.gap = '4px';
      list.appendChild(ovContainer);

      if (ovEnabled) {
        addPeerRows(close, ovContainer);
      }

      if (window.Spotify.isConnected()) {
        addConnectRows(ovEnabled, close, list);
      }
      body.appendChild(list);
    });
  }

  function addReclaimButton(close, list) {
    var recBtn = document.createElement('button');
    recBtn.className = 'ov-reclaim-btn';
    recBtn.innerHTML = window.Icons.svg('override') + L('<span>이 기기로 되돌리기 (') + window.Bridge.escapeHtml(overrideRemote.peerName || '') + ')</span>';
    recBtn.onclick = function () { close(); reclaimFromRemote(); };
    list.appendChild(recBtn);
  }

  function addThisPcRow(close, list) {
    var sysName = (sysDevice && sysDevice.name) || L('이 PC');
    var sysIco = (window.Icons.deviceIconForName ? window.Icons.deviceIconForName(sysName, sysDevice && sysDevice.kind) : 'speaker');
    var pcRow = document.createElement('button');
    pcRow.className = 't-row' + (!overrideRemote && !remoteConnectName ? ' is-active' : '');
    pcRow.style.width = '100%';
    pcRow.innerHTML = '<div class="oneui-ico-bare">' + window.Icons.svg(sysIco) + '</div>'
      + '<div class="t-meta"><div class="t-title">' + window.Bridge.escapeHtml(sysName) + L('</div><div class="t-sub">현재 PC 출력</div></div>');
    pcRow.onclick = function () {
      if (overrideRemote) { close(); reclaimFromRemote(); return; }
      window.Spotify.activeDeviceId = '';
      remoteConnectName = '';
      updateDevicePillLabel();
      close();
    };
    list.appendChild(pcRow);
  }

  function addPeerRows(close, ovContainer) {
    var header = document.createElement('div');
    header.className = 'ov-sec-hdr';
    header.textContent = L('오버라이드 (같은 계정 프리즘)');
    ovContainer.appendChild(header);
    function renderPeers(peers) {
      ovContainer.querySelectorAll('.ov-peer-row,.ov-peer-empty').forEach(function (x) { x.remove(); });
      if (!Array.isArray(peers) || !peers.length) return;
      peers.forEach(function (peer) {
        var isAct = !!(overrideRemote && overrideRemote.peerId === peer.id);
        var r = document.createElement('button');
        r.className = 'ov-peer-row' + (isAct ? ' is-active' : '');
        if (peer.online === false) r.style.opacity = '0.72';
        var pIco = window.Icons.connectDeviceIcon ? window.Icons.connectDeviceIcon(peer.name, peer.platform, peer.formFactor) : 'devicePhone';
        r.innerHTML = '<div class="oneui-ico-bare">' + window.Icons.svg(pIco) + '</div>'
          + '<div class="t-meta"><div class="t-title">' + window.Bridge.escapeHtml(peer.name || L('프리즘')) + '</div><div class="t-sub">' + window.Bridge.escapeHtml(formatPeerSubLabel(peer)) + '</div></div>';
        r.onclick = function () { close(); sendOverrideToPeer(peer); };
        ovContainer.appendChild(r);
      });
    }
    renderPeers(overridePeers);
    setTimeout(function () {
      if (!ovContainer.isConnected) return;
      window.Bridge.invoke('override.peers').then(function (peers) {
        if (Array.isArray(peers)) { overridePeers = peers; renderPeers(peers); }
      }).catch(function () {});
    }, 450);
  }

  function addConnectRows(ovEnabled, close, list) {
    window.Spotify.getDevices().then(function (devs) {
      var others = devs.filter(function (d) {
        if (window.Spotify.sdkDeviceId && d.id === window.Spotify.sdkDeviceId) return false;
        if (window.Icons && window.Icons.isPrismConnectName && window.Icons.isPrismConnectName(d.name)) return false;
        return true;
      });
      if (!others.length) return;
      var spHdr = document.createElement('div');
      spHdr.className = 'ov-sec-hdr';
      spHdr.textContent = 'Spotify Connect';
      list.appendChild(spHdr);
      others.forEach(function (d) {
        var r = document.createElement('button');
        r.className = 't-row'; r.style.width = '100%';
        var dIco = (window.Icons.connectDeviceIcon ? window.Icons.connectDeviceIcon(d.name, d.type, '') : 'device');
        r.innerHTML = '<div class="oneui-ico-bare">' + window.Icons.svg(dIco) + '</div>'
          + '<div class="t-meta"><div class="t-title">' + window.Bridge.escapeHtml(d.name) + '</div><div class="t-sub">' + window.Bridge.escapeHtml((d.type || 'Spotify Connect') + ' · Spotify Connect') + '</div></div>';
        r.onclick = function () {
          close();
          window.Spotify.transferPlayback(d.id, true);
          if (ovEnabled && currentTrack && currentTrack.source === 'spotify') {
            stopLocalForOverride();
            var wrapRect = $('np-art-wrap') ? $('np-art-wrap').getBoundingClientRect() : null;
            runOverrideSuckOut(d.name, dIco, wrapRect ? { cx: wrapRect.left + wrapRect.width / 2, cy: Math.max(40, wrapRect.top - 48) } : { cx: window.innerWidth / 2, cy: 64 }, false);
          } else {
            window.Spotify.activeDeviceId = d.id;
            remoteConnectName = d.name;
            remoteConnectType = d.type || '';
            updateDevicePillLabel();
          }
        };
        list.appendChild(r);
      });
    });
  }

  var sleepTimerId = 0;
  var sleepEndMs = 0;
  var sleepEndOfSong = false;
  var sleepFadeId = 0;
  var SLEEP_FADE_MS = 20000;

  /** The volume of whatever is playing, without touching the user's own setting. */
  function setEngineVolume(v) {
    var src = currentTrack && currentTrack.source;
    if (src === 'local') window.LocalMusic.setVolume(v);
    else if (src === 'ytm') window.YouTubeMusic.setVolume(v);
    else if (src === 'tidal' && window.Tidal) window.Tidal.setVolume(v);
    else if (src === 'spotify' && window.Spotify.isPlayingHere()) window.Spotify.setVolume(v);
  }
  function userVolume() { var v = Number(window.Bridge.prefs.volume); return isFinite(v) ? v : 1; }

  function clearSleepTimer() {
    clearTimeout(sleepTimerId);
    clearInterval(sleepFadeId);
    if (sleepFadeId) setEngineVolume(userVolume());
    sleepTimerId = 0; sleepFadeId = 0; sleepEndMs = 0; sleepEndOfSong = false;
  }

  function sleepAfter(ms) {
    clearSleepTimer();
    sleepEndMs = Date.now() + ms;
    sleepTimerId = setTimeout(fadeToSleep, Math.max(0, ms - SLEEP_FADE_MS));
  }

  /** B1C3: the last seconds get quieter instead of stopping at full volume. */
  function fadeToSleep() {
    sleepFadeId = setInterval(function () {
      var left = Math.max(0, sleepEndMs - Date.now()) / SLEEP_FADE_MS;
      if (left > 0) { if (playing) setEngineVolume(userVolume() * Math.min(1, left * left)); return; }
      clearInterval(sleepFadeId);
      sleepFadeId = 0; sleepTimerId = 0; sleepEndMs = 0;
      if (playing) pause();
      setTimeout(function () { setEngineVolume(userVolume()); }, 1500);
      window.Bridge.toast(L('취침 타이머가 종료되어 재생을 멈췄어요'));
    }, 500);
  }

  function openAudioInfoSheet() {
    var t = currentTrack;
    if (!t) return;
    window.Glass.sheet(L('오디오 음질 정보'), function (body) {
      var dsp = window.Bridge.prefs.dsp || {};
      var format = (sourceFormat() || t.format || t.codec || (t.source === 'spotify' ? 'AAC' : (t.source === 'ytm' ? 'Opus / AAC' : (t.source === 'tidal' ? 'FLAC / Hi-Res' : '')))).toUpperCase();
      var sampleRate = t.sampleRate ? (t.sampleRate >= 1000 ? (t.sampleRate / 1000).toFixed(1).replace(/\.0$/, '') + ' kHz' : t.sampleRate + ' Hz') : '';
      var known = window.DSP.sourceOf(t);
      var bd = known.bits ? known.bits + '-bit' : (t.source === 'local' ? '' : L('스트리밍'));
      var grades = { hires: 'Hi-Res', lossless: L('표준 무손실'), lossy: L('표준 음질') };
      var rows = [
        [L('등급'), grades[window.DSP.evaluateHiRes(t, sysDevice).grade]],
        [L('포맷 / 코덱'), format],
        [L('해상도'), [bd, sampleRate].filter(Boolean).join(' · ')],
        [L('비트레이트'), known.kbps ? known.kbps + ' kbps' : ''],
        [L('소스'), t.source === 'spotify' ? 'Spotify' : (t.source === 'ytm' ? 'YouTube Music' : (t.source === 'tidal' ? 'TIDAL' : (t.sharePeerName ? ('Music Share · ' + t.sharePeerName) : L('내 기기 음악'))))],
        [L('비트퍼펙트 어시스트'), dsp.bitPerfect ? L('비트퍼펙트 Bypass 활성') : (dsp.enabled ? L('활성 (') + (dsp.profile || 'natural') + ')' : L('꺼짐'))]
      ].filter(function (r) { return r[1]; });   // what is not known is left out
      rows.forEach(function (r) {
        var el = document.createElement('div');
        el.className = 'oneui-row no-icon';
        el.innerHTML = '<div class="oneui-row-left"><div class="oneui-row-title">' + r[0] + '</div></div><div class="oneui-row-right"><strong>' + window.Bridge.escapeHtml(r[1]) + '</strong></div>';
        body.appendChild(el);
      });
    });
  }

  function openSleepTimerSheet() {
    window.Glass.sheet(L('취침 타이머'), function (body, close) {
      var opts = [
        [0, L('타이머 끄기')], ['end', L('현재 곡이 끝나면 정지')], [15, L('15분 후 정지')], [30, L('30분 후 정지')], [45, L('45분 후 정지')], [60, L('60분 후 정지')], [90, L('90분 후 정지')]
      ];
      var leftMs = sleepEndMs - Date.now();
      if (leftMs > 0) opts.unshift(['more', L('10분 더 (') + Math.ceil(leftMs / 60000) + L('분 남음)')]);
      opts.forEach(function (o) {
        var r = document.createElement('div');
        r.className = 'oneui-row no-icon is-clickable';
        r.innerHTML = '<div class="oneui-row-left"><div class="oneui-row-title">' + o[1] + '</div></div>';
        r.onclick = function () {
          if (o[0] === 'more') {
            sleepAfter(Math.max(0, sleepEndMs - Date.now()) + 600000);
            window.Bridge.toast(Math.ceil((sleepEndMs - Date.now()) / 60000) + L('분 후 재생이 멈춰요'));
            close();
            return;
          }
          clearSleepTimer();
          if (o[0] === 'end') {
            sleepEndOfSong = true;
            window.Bridge.toast(L('현재 곡이 끝나면 재생이 멈춰요'));
          } else if (o[0] > 0) {
            sleepAfter(o[0] * 60000);
            window.Bridge.toast(o[0] + L('분 후 재생이 멈춰요'));
          } else {
            window.Bridge.toast(L('취침 타이머를 껐어요'));
          }
          close();
        };
        body.appendChild(r);
      });
      body.appendChild(ownSleepTime(close));
    });
  }

  /** B1E7: hours and minutes of the user's own; starts with what was chosen last time. */
  function ownSleepTime(close) {
    var last = Number(window.Bridge.prefs.sleepCustom) || 120;
    var row = document.createElement('div');
    row.className = 'oneui-row no-icon sleep-own';
    row.innerHTML = '<div class="oneui-row-left"><div class="oneui-row-title">' + L('시간 직접 정하기') + '</div></div><div class="oneui-row-right">'
      + '<input class="glass-input" type="number" min="0" max="12" value="' + Math.floor(last / 60) + '"><span>' + L('시간') + '</span>'
      + '<input class="glass-input" type="number" min="0" max="59" value="' + last % 60 + '"><span>' + L('분') + '</span>'
      + '<button class="btn btn-primary">' + L('시작') + '</button></div>';
    var fields = row.querySelectorAll('input');
    function start() {
      var minutes = Math.min(720, Math.round(Math.max(0, Number(fields[0].value) || 0) * 60 + Math.max(0, Number(fields[1].value) || 0)));
      if (!minutes) { fields[1].focus(); return; }
      window.Bridge.prefs.sleepCustom = minutes;
      window.Bridge.savePrefs();
      sleepAfter(minutes * 60000);
      window.Bridge.toast(minutes + L('분 후 재생이 멈춰요'));
      close();
    }
    row.querySelector('button').onclick = start;
    row.addEventListener('keydown', function (e) { e.stopPropagation(); if (e.key === 'Enter') start(); });
    return row;
  }

  function canLoop() { return !!currentTrack && currentTrack.source === 'local' && !overrideRemote; }
  function loopText() {
    var l = window.LocalMusic.loop;
    if (!l) return L('지금 위치를 시작으로 정하기');
    return l.on ? fmtMs(l.a) + '~' + fmtMs(l.b) + L(' 반복 중 · 누르면 끄기') : fmtMs(l.a) + L('부터 · 지금 위치를 끝으로 정하기');
  }
  function pressLoop() {
    if (!canLoop()) { window.Bridge.toast(L('구간 반복은 기기 음악에서만 쓸 수 있어요')); return; }
    if (!window.LocalMusic.pressLoop()) { window.Bridge.toast(L('구간은 1초보다 길어야 해요')); return; }
    var l = window.LocalMusic.loop;
    window.Bridge.toast(!l ? L('구간 반복을 껐어요') : l.on ? fmtMs(l.a) + '~' + fmtMs(l.b) + L('를 반복해요') : fmtMs(l.a) + L('부터 · 한 번 더 누르면 끝을 정해요'));
  }
  /** Marks A and B on the seek bar; the wave leaves 10 px free at both ends. */
  function drawLoopMarks() {
    var wrap = $('np-wave-wrap'), l = canLoop() ? window.LocalMusic.loop : null;
    if (!wrap) return;
    wrap.querySelectorAll('.np-loop-mark').forEach(function (m) { m.remove(); });
    if (!l || !durMs) return;
    [l.a, l.b].forEach(function (at) {
      if (at < 0) return;
      var m = document.createElement('i'), f = Math.min(1, at / durMs);
      m.className = 'np-loop-mark';
      m.style.left = 'calc(10px + (100% - 20px) * ' + f.toFixed(5) + ')';
      wrap.appendChild(m);
    });
  }

  function rateLabel(r) { return String(r) + '×'; }
  function openRateSheet() {
    window.Glass.sheet(L('재생 속도'), function (body, close) {
      [0.5, 0.75, 0.9, 1, 1.1, 1.25, 1.5, 2].forEach(function (r) {
        var row = document.createElement('div');
        row.className = 'oneui-row no-icon is-clickable';
        row.innerHTML = '<div class="oneui-row-left"><div class="oneui-row-title">' + (r === 1 ? L('보통') : rateLabel(r)) + '</div></div>'
          + (window.LocalMusic.rate === r ? '<div class="oneui-row-right">' + window.Icons.svg('check') + '</div>' : '');
        row.onclick = function () { window.LocalMusic.setRate(r); close(); };
        body.appendChild(row);
      });
    });
  }

  /** One song or a whole list, in its order; with nothing playing it simply starts. */
  function enqueue(songs, afterCurrent, ctxLabel) {
    // copies: the same song may be in the queue twice
    var copies = [].concat(songs || []).map(function (t) { return Object.assign({}, t); });
    if (!copies.length) return;
    if (!currentTrack) { playQueue(copies, 0, ctxLabel || copies[0].album || ''); return; }
    if (afterCurrent) {
      queue.splice.apply(queue, [queueIdx + 1, 0].concat(copies));
      asked = copies.concat(asked);
    } else queue = queue.concat(copies);
    renderQueuePanel();
    saveSessionSoon();
    pushOverrideSnapshot();
    var many = copies.length > 1 ? Ln(copies.length, L('곡을 ')) : '';
    window.Bridge.toast(afterCurrent ? many + L('다음에 재생해요') : many + L('대기열 끝에 추가했어요'));
  }
  function addToQueue(songs, ctxLabel) { enqueue(songs, false, ctxLabel); }
  function playNext(songs, ctxLabel) { enqueue(songs, true, ctxLabel); }

  /** Songs were just taken out: the toast can put them back while the queue is still that list with songs missing. */
  function offerQueueUndo(message, before, playedAt) {
    window.Bridge.toast(message, 0, { label: L('되돌리기'), onClick: function () {
      var at = 0, playingAt = -1;
      for (var i = 0; i < queue.length; i++) {
        if (i === queueIdx && before[playedAt] === queue[i] && playedAt >= at) at = playedAt;
        while (at < before.length && before[at] !== queue[i]) at++;
        if (at === before.length) { window.Bridge.toast(L('그 사이 대기열이 바뀌어 되돌릴 수 없어요')); return; }
        if (i === queueIdx) playingAt = at;
        at++;
      }
      if (queue.length >= before.length) return;
      queue = before.slice();
      queueIdx = playingAt;
      renderQueuePanel();
      saveSessionSoon();
      pushOverrideSnapshot();
    } });
  }

  // ---------------------------------------------------------------- B1A1/B1A2 lyrics extras
  var stripText = '', stripMode = '';
  function lyricLineAt(ms) {
    if (!currentTrack) return '';
    if (!lyricsData) return lyricsAsked ? L('로딩중...') : L('가사가 없는 곡입니다.');
    if (lyricsData.instrumental) return L('간주중...');
    if (!lyricsData.lines || !lyricsData.lines.length) return L('가사가 없는 곡입니다.');
    var lines = lyricsData.lines;
    if (!lyricsData.synced) { for (var j = 0; j < lines.length; j++) if (lines[j].text) return lines[j].text; return L('가사가 없는 곡입니다.'); }
    var t = ms + (currentTrack ? window.Lyrics.getOffset(currentTrack) * 1000 : 0), found = -1;
    for (var i = 0; i < lines.length; i++) { if (lines[i].t <= t) found = i; else break; }
    if (found < 0) return L('간주중...');
    if (lines[found].interlude) return L('간주중...');
    // B1A2: with translation on, the strip shows the translated line as well
    if (window.Bridge.prefs.lyricsKoTrans !== false && lines[found].trans) return lines[found].trans;
    return lines[found].text || L('간주중...');
  }
  function lyricLineSpan(ms) {
    if (!lyricsData || !lyricsData.synced || !lyricsData.lines || !lyricsData.lines.length) return null;
    var lines = lyricsData.lines;
    var t = ms + (currentTrack ? window.Lyrics.getOffset(currentTrack) * 1000 : 0), found = -1;
    for (var i = 0; i < lines.length; i++) { if (lines[i].t <= t) found = i; else break; }
    if (found < 0) return null;
    var t0 = lines[found].t, t1 = found + 1 < lines.length ? lines[found + 1].t : t0 + 6000;
    if (t1 - t0 < 600) t1 = t0 + 600;
    return Math.max(0, Math.min(1, (t - t0) / (t1 - t0)));
  }
  /** B1A2: a line wider than the strip glides to its end while the song moves through it. */
  function scrollLyricStrip(lineEl) {
    if (!lineEl) return;
    var inner = lineEl.firstElementChild;
    if (!inner) return;
    if (stripOver < 0) stripOver = inner.scrollWidth - lineEl.clientWidth;
    var over = stripOver;
    if (over <= 1) { inner.style.transform = ''; lineEl.classList.remove('is-over', 'is-mid', 'is-end'); return; }
    var f = lyricLineSpan(posMs);
    var k = f == null ? 0 : Math.max(0, Math.min(1, (f - 0.14) / 0.72));
    k = k * k * (3 - 2 * k);
    inner.style.transform = 'translateX(' + (-over * k).toFixed(1) + 'px)';
    lineEl.classList.add('is-over');
    lineEl.classList.toggle('is-mid', k > 0.01 && k < 0.99);
    lineEl.classList.toggle('is-end', k >= 0.99);
  }
  function syncLyricStrip(force) {
    var el = $('np-lyr-strip');
    if (!el) return;
    var lineEl = el.querySelector('.np-lyr-line'), srcEl = el.querySelector('.np-lyr-src');
    var srcMode = npPane === 'lyrics';
    var text = '';
    if (srcMode) {
      text = L('가사 접기 ⌃') + (lyricsData && lyricsData.provider ? (' · ' + lyricsData.provider) : '');
    } else text = lyricLineAt(posMs);
    var mode = srcMode ? 'src' : 'line';
    if (!force && text === stripText && mode === stripMode) { if (!srcMode) scrollLyricStrip(lineEl); return; }
    el.classList.toggle('is-empty', !text);
    el.classList.toggle('is-src', srcMode);
    var changed = text !== stripText;
    stripText = text; stripMode = mode;
    stripOver = -1;
    var target = srcMode ? srcEl : lineEl, other = srcMode ? lineEl : srcEl;
    other.textContent = '';
    function fill() {
      if (srcMode) { target.textContent = text; return; }
      target.textContent = '';
      var sp = document.createElement('span');
      sp.className = 'np-lyr-inner';
      sp.textContent = text;
      target.appendChild(sp);
    }
    if (changed && !force) {
      target.classList.remove('is-in'); void target.offsetWidth;
      fill();
      target.classList.add('is-in');
    } else fill();
    if (!srcMode) scrollLyricStrip(lineEl);
  }

  function openLyricsSourcePicker(anchor) {
    var t = currentTrack;
    if (!t || !window.Lyrics.providers) return;
    // B1A2: only the sources that really have this song can be picked — ask them all first (cached per song)
    var el = $('np-lyr-strip');
    if (!window.Lyrics.probed(t)) {
      window.Bridge.toast(L('가사 출처를 찾는 중…'));
      if (el) el.classList.add('is-loading');
    }
    window.Lyrics.probe(t).then(function (found) {
      if (el) el.classList.remove('is-loading');
      if (!currentTrack || currentTrack.id !== t.id) return;
      var picked = window.Lyrics.pickedProvider(t);
      var current = lyricsData && lyricsData.provider ? lyricsData.provider : '';
      var items = [{ label: L('자동'), checked: !picked, checkable: true, onClick: function () { pickLyricsSource(t, 'auto'); } }, '-'];
      var n = 0;
      window.Lyrics.providers().forEach(function (p) {
        var r = found[p.id];
        if (!r) return;
        n++;
        var kind = r.lines.some(function (l) { return l.words && l.words.length; }) ? L('단어 싱크') : (r.synced ? L('줄 싱크') : L('일반 가사'));
        var on = p.id === picked;
        var now = !picked && current && current.indexOf(p.name) === 0;   // what "auto" landed on, without a second check mark
        items.push({ label: p.name + ' · ' + kind + (now ? L(' · 지금 표시 중') : ''), checked: on, checkable: true, onClick: function () { pickLyricsSource(t, p.id); } });
      });
      if (!n) { items.pop(); window.Bridge.toast(L('이 곡의 가사를 가진 출처가 없어요')); }
      window.Glass.menu(anchor, items);
    });
  }
  function pickLyricsSource(t, id) {
    window.Bridge.toast(L('가사를 다시 찾는 중…'));
    var el = $('np-lyr-strip');
    if (el) el.classList.add('is-loading');
    window.Lyrics.fetchFrom(t, id).then(function (r) {
      if (el) el.classList.remove('is-loading');
      if (!currentTrack || currentTrack.id !== t.id) return;
      if (!r && id !== 'auto') {
        window.Bridge.toast(L('이 출처에서 가사를 찾지 못했어요'));
        window.Lyrics.fetchFrom(t, 'auto').then(function (r2) { if (currentTrack && currentTrack.id === t.id) { lyricsData = r2; activeLyricIdx = -1; renderLyricsPanel(); } });
        return;
      }
      lyricsData = r; activeLyricIdx = -1;
      renderLyricsPanel();
    });
  }

  function hasExtra(kind) {
    return !!(lyricsData && lyricsData.lines && lyricsData.lines.some(function (l) { return !!l[kind]; }));
  }
  function syncLyricExtraButtons() {
    var r = $('np-lyr-roman'), tr = $('np-lyr-trans');
    if (r) { r.classList.toggle('is-on', window.Bridge.prefs.lyrShowRoman === true && hasExtra('roman')); r.classList.toggle('is-dim', !hasExtra('roman')); }
    if (tr) { tr.classList.toggle('is-on', window.Bridge.prefs.lyricsKoTrans !== false && hasExtra('trans')); tr.classList.toggle('is-dim', !hasExtra('trans')); }
  }
  function toggleLyricExtra(kind) {
    if (!hasExtra(kind)) {
      window.Bridge.toast(kind === 'roman' ? L('이 가사 출처에는 로마자 표기가 없어요') : L('이 가사 출처에는 번역이 없어요'));
      return;
    }
    if (kind === 'roman') window.Bridge.prefs.lyrShowRoman = !(window.Bridge.prefs.lyrShowRoman === true);
    else window.Bridge.prefs.lyricsKoTrans = !(window.Bridge.prefs.lyricsKoTrans !== false);
    window.Bridge.savePrefs();
    activeLyricIdx = -1;
    renderLyricsPanel();
  }

  // Item 3: On PC expanded player, NEVER auto-hide controls when lyrics or queue pane is open
  var immersive = false, immTimer = 0;
  function setImmersive(on) {
    if (npPane === 'lyrics' || npPane === 'queue') on = false;
    on = !!on && npOpen;
    if (immTimer && !on) { clearTimeout(immTimer); immTimer = 0; }
    if (on === immersive) return;
    immersive = on;
    var np = $('now-playing');
    if (np) np.classList.toggle('np-immersive', on);
  }
  function lyricActivity() {
    if (immersive) setImmersive(false);
    if (immTimer) clearTimeout(immTimer);
    immTimer = 0;
  }

  // cover spinner while a song is being loaded
  var trackLoading = false, loadingFromMs = 0, loadingTimer = 0;
  function setTrackLoading(on, fromMs) {
    if (loadingTimer) { clearTimeout(loadingTimer); loadingTimer = 0; }
    trackLoading = !!on;
    loadingFromMs = Number(fromMs || 0);
    if (on) loadingTimer = setTimeout(function () { setTrackLoading(false); }, 15000);
    var els = [$('np-art-wrap'), document.querySelector('.mini-art-wrap')];
    els.forEach(function (e) { if (e) e.classList.toggle('is-loading', trackLoading); });
  }
  function endLoadingFrom(state) {
    if (!trackLoading || !state) return;
    if (state.playing && Number(state.posMs || 0) > loadingFromMs + 150) setTrackLoading(false);
  }

  function trackLink(track) {
    if (!track) return '';
    if (track.source === 'spotify') { var sid = track.rawId || String(track.uri || '').replace('spotify:track:', ''); return sid ? 'https://open.spotify.com/track/' + sid : ''; }
    if (track.source === 'ytm') { var vid = track.rawId || String(track.id || '').replace(/^ytm:(track:)?/, ''); return /^[A-Za-z0-9_-]{11}$/.test(vid) ? 'https://music.youtube.com/watch?v=' + vid : ''; }
    if (track.source === 'tidal') { var trackId = track.rawId || ''; return trackId ? 'https://tidal.com/browse/track/' + trackId : ''; }
    return '';
  }
  function shareTrack(track) {
    var link = trackLink(track);
    var by = window.LocalMusic.knownArtist(track.artist);
    var text = (track.title || '') + (by ? ' - ' + by : '') + (link ? '\n' + link : '');
    if (navigator.clipboard) navigator.clipboard.writeText(text).then(function () { window.Bridge.toast(link ? L('링크를 복사했어요') : L('곡 정보를 복사했어요')); })
      .catch(function () { window.Bridge.toast(L('복사하지 못했어요')); });
  }
  function fmtMs(ms) { ms = Math.max(0, Math.round(Number(ms || 0) / 1000)); return Math.floor(ms / 60) + ':' + String(ms % 60).padStart(2, '0'); }
  /** B1D7: the song goes on with others like it; when it plays already, only what follows changes. */
  function playSimilar(track) {
    var next = window.LocalMusic.similar(track, [], 25).map(function (t) { return Object.assign({}, t); });
    if (!next.length) { window.Bridge.toast(L('이 PC에 비슷한 곡이 없어요')); return; }
    var name = track.title + L(' — 비슷한 곡');
    if (currentTrack && currentTrack.id === track.id && playing && !overrideRemote) {
      queue = [currentTrack].concat(next);
      queueIdx = 0;
      heard = new Set([currentTrack]);
      trail = []; asked = []; shufflePicked = null;
      contextName = name;
      contextNav = null;
      updateTrackVisuals();
      renderQueuePanel();
      saveSessionSoon();
      pushOverrideSnapshot();
    } else playQueue([track].concat(next), 0, name);
    window.Bridge.toast(L('비슷한 곡 ') + Ln(next.length, L('곡을 이어서 재생해요')));
  }

  /** How often and when this song was played: {plays, first, last}. */
  function playsOf(track) {
    var out = { plays: 0, first: 0, last: 0 };
    ((window.Recap && window.Recap.events) || []).forEach(function (e) {
      if (!e || e.id !== track.id || !(e.ts > 0)) return;
      out.plays++;
      if (!out.first || e.ts < out.first) out.first = e.ts;
      if (e.ts > out.last) out.last = e.ts;
    });
    return out;
  }

  function openSongInfo(track) {
    var heardAt = playsOf(track);
    var day = function (ts) { return ts ? new Date(ts).toLocaleDateString(window.I18n.locale, { year: 'numeric', month: 'long', day: 'numeric' }) : ''; };
    window.Glass.sheet(L('노래 정보'), function (body) {
      var rows = [[L('제목'), track.title], [L('아티스트'), track.artist], [L('앨범'), track.album], [L('길이'), track.duration ? fmtMs(track.duration) : ''],
        [L('출처'), ({ spotify: 'Spotify', ytm: 'YouTube Music', local: L('이 PC'), tidal: 'TIDAL' })[track.source] || track.source],
        [L('가사'), lyricsData && currentTrack && currentTrack.id === track.id ? lyricsData.provider : ''], [L('링크'), trackLink(track)],
        [L('장르'), track.genre], [L('연도'), track.year || ''], [L('파일 위치'), track.source === 'local' ? track.path : ''],
        [L('재생 횟수'), heardAt.plays ? heardAt.plays + L('번') : ''], [L('처음 들은 날'), day(heardAt.first)], [L('마지막으로 들은 날'), day(heardAt.last)]];
      var box = document.createElement('div');
      box.className = 'song-info';
      rows.forEach(function (r) {
        if (!r[1]) return;
        var row = document.createElement('div');
        row.className = 'song-info-row';
        row.innerHTML = '<span>' + window.Bridge.escapeHtml(r[0]) + '</span><b>' + window.Bridge.escapeHtml(String(r[1])) + '</b>';
        box.appendChild(row);
      });
      body.appendChild(box);
    });
  }

  /** @param tail more entries at the end, from the page the song is on */
  function openTrackMenu(anchor, trackOpt, tail) {
    var track = trackOpt || currentTrack;
    if (!track) return;
    var liked = likedIds.has(track.id);
    var sleepOn = sleepEndMs > Date.now();
    // B1A1: card menu like the YouTube Music player's — tiles on top, grouped rows with a second line
    window.Glass.menu(anchor, [
      { icon: 'play', label: L('바로 재생'), onClick: function () { playQueue([track], 0, track.album || track.title); } },
      { icon: 'queue', label: L('다음에 재생'), sub: L('지금 곡이 끝나면 이어서'), onClick: function () { playNext(track); } },
      { icon: 'list', label: L('대기열 끝에 추가'), onClick: function () { addToQueue(track); } },
      track.source === 'local' ? { icon: 'infinity', label: L('비슷한 곡 이어 듣기'), sub: L('아티스트와 장르가 같은 곡'), onClick: function () { playSimilar(track); } } : null,
      { icon: 'unified', label: L('공용 플레이리스트에 추가'), onClick: function () { window.Unified.openAddSheet(track); } },
      '-',
      { icon: 'album', label: L('앨범으로 이동'), sub: track.album || '', onClick: function () { closeNowPlaying(); window.App.openAlbumFromTrack(track); } },
      { icon: 'artist', label: L('아티스트로 이동'), sub: track.artist || '', onClick: function () { closeNowPlaying(); window.App.openArtistFromTrack(track); } },
      { icon: 'info', label: L('노래 정보'), onClick: function () { openSongInfo(track); } },
      { icon: 'info', label: L('오디오 음질 정보'), onClick: openAudioInfoSheet },
      '-',
      { icon: 'lyrics', label: L('가사 보기'), onClick: function () { if (!currentTrack || currentTrack.id !== track.id) playQueue([track], 0, track.title); openNowPlaying('lyrics'); } },
      { icon: 'share', label: L('가사 이미지로 공유'), onClick: function () { window.LyricsCard.open(track, currentTrack && currentTrack.id === track.id && lyricsData && lyricsData.synced && lyricsData.lines[activeLyricIdx]); } },
      { icon: 'edit', label: L('로컬 가사 편집 · 템플릿'), onClick: function () { openLocalLyricsSheet(track); } },
      { icon: 'clock', label: L('취침 타이머'), sub: sleepEndOfSong ? L('이 곡 끝') : (sleepOn ? (Math.ceil((sleepEndMs - Date.now()) / 60000) + L('분 남음')) : ''), onClick: openSleepTimerSheet },
      currentTrack && currentTrack.source === 'local' ? { icon: 'clock', label: L('재생 속도'), sub: window.LocalMusic.rate === 1 ? L('보통') : rateLabel(window.LocalMusic.rate), onClick: openRateSheet } : null,
      canLoop() ? { icon: 'repeat', label: L('구간 반복'), sub: loopText(), onClick: pressLoop } : null,
      { icon: 'miniWindow', label: L('항상 위 미니 창'), sub: 'Ctrl+Shift+M', onClick: function () { window.MiniWindow.toggle(); } },
      { icon: 'override', label: L('방사형 기기 넘기기'), sub: 'Ctrl+Shift+O', onClick: openRadialOverride },
      { icon: 'album', label: L('전체화면 앨범 커버 모드'), checked: !!(window.Bridge.prefs && window.Bridge.prefs.fullscreenCover), checkable: true, onClick: function () {
        if (!window.Bridge.prefs) return;
        window.Bridge.prefs.fullscreenCover = !window.Bridge.prefs.fullscreenCover;
        window.Bridge.savePrefs();
        var np = $('now-playing');
        if (np) np.classList.toggle('is-fs-cover', !!window.Bridge.prefs.fullscreenCover);
      } },
      { icon: 'sliders', label: L('비트퍼펙트 어시스트'), onClick: function () { closeNowPlaying(); window.App.openBitPerfect(); } }
    ].concat(tail || []).filter(Boolean), { tiles: [
      { icon: liked ? 'heartFill' : 'heart', label: liked ? L('좋아요 취소') : L('좋아요'), active: liked, onClick: function () { toggleLikeTrack(track); } },
      { icon: 'share', label: L('공유'), onClick: function () { shareTrack(track); } }
    ], width: 320 });
  }

  // ---- Local Per-Track Lyrics Editor & Namuwiki/Provider Template Importer ----
  function openLocalLyricsSheet(trackOpt) {
    var track = trackOpt || currentTrack;
    if (!track) { window.Bridge.toast(L('먼저 곡을 선택하거나 재생해 주세요')); return; }
    window.Lyrics.loadLocalMap().then(function () {
      window.Glass.sheet(L('로컬 가사 편집 · 템플릿 가져오기'), function (body, close) {
        var editor = {};
        var wrap = document.createElement('div');
        wrap.className = 'lyr-ed-wrap';

        var sub = document.createElement('div');
        sub.className = 'lyr-ed-sub';
        sub.textContent = (track.title || '') + (track.artist ? (' · ' + track.artist) : '');
        wrap.appendChild(sub);

        addProviderChips(editor, wrap);

        addLyricQuery(track, editor, wrap);

        addEditorButtons(editor, wrap);

        addLyricText(track, editor, wrap);

        checkLyricsText(editor);
        editor.ta.addEventListener('input', function () { checkLyricsText(editor); });

        editor.fetchBtn.onclick = function () {
          fetchLyricTemplate(track, editor);
        };

        editor.fileBtn.onclick = function () {
          importLyricFile(editor);
        };

        addEditorActions(track, close, editor, wrap);

        body.appendChild(wrap);
      });
    });
  }

  function addProviderChips(editor, wrap) {
    var provRow = document.createElement('div');
    provRow.className = 'lyr-ed-chips';
    var provs = [
      ['namuwiki', L('나무위키')],
      ['lrclib', 'LRCLIB'],
      ['netease', 'NetEase'],
      ['qq', 'QQ Music'],
      ['kugou', 'Kugou'],
      ['current', L('현재 가사')]
    ];
    editor.selProv = 'namuwiki';
    editor.lastSrcLabel = L('로컬 가사');
    provs.forEach(function (provider) {
      var b = document.createElement('button');
      b.type = 'button';
      b.className = 'chip' + (provider[0] === editor.selProv ? ' is-active' : '');
      b.textContent = provider[1];
      b.onclick = function () {
        editor.selProv = provider[0];
        provRow.querySelectorAll('.chip').forEach(function (x, xi) { x.classList.toggle('is-active', provs[xi][0] === editor.selProv); });
      };
      provRow.appendChild(b);
    });
    wrap.appendChild(provRow);
  }

  function addLyricQuery(track, editor, wrap) {
    var inpRow = document.createElement('div');
    inpRow.className = 'lyr-ed-inputs';
    editor.qInp = document.createElement('input');
    editor.qInp.type = 'text'; editor.qInp.className = 'glass-input'; editor.qInp.id = 'lyr-ed-query';
    editor.qInp.placeholder = L('곡 제목 또는 https://namu.wiki/w/...');
    editor.qInp.value = track.title || '';
    editor.aInp = document.createElement('input');
    editor.aInp.type = 'text'; editor.aInp.className = 'glass-input'; editor.aInp.id = 'lyr-ed-artist';
    editor.aInp.placeholder = L('아티스트');
    editor.aInp.value = track.artist || '';
    inpRow.appendChild(editor.qInp);
    inpRow.appendChild(editor.aInp);
    wrap.appendChild(inpRow);
  }

  function addEditorButtons(editor, wrap) {
    var btnRow = document.createElement('div');
    btnRow.className = 'lyr-ed-btns';
    editor.fetchBtn = document.createElement('button');
    editor.fetchBtn.type = 'button'; editor.fetchBtn.className = 'btn btn-primary'; editor.fetchBtn.id = 'lyr-ed-fetch';
    editor.fetchBtn.textContent = L('템플릿 가져오기');
    editor.fileBtn = document.createElement('button');
    editor.fileBtn.type = 'button'; editor.fileBtn.className = 'btn btn-soft'; editor.fileBtn.id = 'lyr-ed-file';
    editor.fileBtn.textContent = L('파일(.lrc/.txt) 불러오기');
    btnRow.appendChild(editor.fetchBtn);
    btnRow.appendChild(editor.fileBtn);
    wrap.appendChild(btnRow);
  }

  function addLyricText(t, editor, wrap) {
    editor.status = document.createElement('div');
    editor.status.className = 'lyr-ed-status is-muted';
    editor.status.id = 'lyr-ed-status';
    wrap.appendChild(editor.status);

    editor.ta = document.createElement('textarea');
    editor.ta.className = 'lyr-ed-textarea';
    editor.ta.id = 'lyr-ed-text';
    editor.ta.placeholder = L('[00:12.34] 싱크 가사 또는 일반 가사를 입력·수정하세요.\n번역 줄은 한 줄에 "원문 || 번역" 형식으로 넣을 수 있어요.');
    var savedRaw = window.Lyrics.getLocalRaw(t);
    if (savedRaw) {
      editor.ta.value = savedRaw;
    } else if (currentTrack && currentTrack.id === t.id && lyricsData) {
      editor.ta.value = window.Lyrics.serializeEditable(lyricsData);
    }
    wrap.appendChild(editor.ta);
  }

  function fetchLyricTemplate(track, editor) {
    var q = editor.qInp.value.trim();
    var art = editor.aInp.value.trim();
    var isUrl = /^https?:\/\//i.test(q);
    editor.fetchBtn.disabled = true;
    checkLyricsText(editor, { text: L('템플릿을 가져오는 중…') });
    window.Lyrics.fetchTemplate(
      editor.selProv,
      isUrl ? (track.title || '') : q,
      art,
      isUrl ? q : '',
      (currentTrack && currentTrack.id === track.id) ? lyricsData : null,
      track.duration || 0
    ).then(function (result) {
      editor.fetchBtn.disabled = false;
      if (result && result.ok) {
        editor.lastSrcLabel = L('로컬 (') + result.providerLabel + ')';
        editor.ta.value = result.rawText;
        checkLyricsText(editor, {
          text: result.providerLabel + L('에서 가져옴 (') + result.lineCount + L('줄') + (result.synced ? L(' · 싱크') : '') + (result.hasTrans ? L(' · 번역') : '') + L(') — 확인 후 저장하세요')
        });
      } else {
        checkLyricsText(editor, {
          err: true,
          text: (result && result.error) ? (L('가져오기 실패: ') + result.error) : L('일치하는 가사 템플릿을 찾지 못했어요. URL을 직접 넣거나 직접 입력해 보세요.')
        });
      }
    });
  }

  function importLyricFile(editor) {
    window.Bridge.invoke('lyrics.pickFile').then(function (f) {
      if (f && f.text) {
        editor.lastSrcLabel = L('로컬 (') + (f.name || L('파일')) + ')';
        editor.ta.value = f.text;
        checkLyricsText(editor);
      }
    }).catch(function (e) { window.Bridge.toast((e && e.message) || L('파일을 읽지 못했어요')); });
  }

  function addEditorActions(t, close, editor, wrap) {
    var actRow = document.createElement('div');
    actRow.className = 'lyr-ed-actions';
    if (window.Lyrics.hasLocal(t)) {
      var delBtn = document.createElement('button');
      delBtn.type = 'button'; delBtn.className = 'btn btn-soft';
      delBtn.textContent = L('로컬 가사 삭제');
      delBtn.onclick = function () {
        window.Lyrics.deleteLocal(t).then(function () {
          window.Bridge.toast(L('로컬 가사를 삭제했어요'));
          close();
          if (currentTrack && currentTrack.id === t.id) loadLyrics(true);
        });
      };
      actRow.appendChild(delBtn);
    }
    var cancelBtn = document.createElement('button');
    cancelBtn.type = 'button'; cancelBtn.className = 'btn btn-soft'; cancelBtn.textContent = L('닫기');
    cancelBtn.onclick = close;
    var saveBtn = document.createElement('button');
    saveBtn.type = 'button'; saveBtn.className = 'btn btn-primary'; saveBtn.id = 'lyr-ed-save';
    saveBtn.textContent = L('이 곡에 저장');
    saveBtn.onclick = function () {
      saveEditedLyrics(t, close, editor);
    };
    actRow.appendChild(cancelBtn);
    actRow.appendChild(saveBtn);
    wrap.appendChild(actRow);
  }

  function saveEditedLyrics(t, close, editor) {
    window.Lyrics.saveLocal(t, editor.ta.value, editor.lastSrcLabel).then(function (ok) {
      if (!ok) {
        checkLyricsText(editor, { err: true, text: L('저장할 가사 내용이 올바르지 않아요') });
        return;
      }
      window.Bridge.toast(L('이 곡의 로컬 가사를 저장했어요'));
      close();
      if (currentTrack && currentTrack.id === t.id) {
        if (!npOpen) openNowPlaying('lyrics');
        else { setNpPane('lyrics'); loadLyrics(true); }
      }
    });
  }

  function checkLyricsText(editor, customStatus) {
    if (customStatus) {
      editor.status.className = 'lyr-ed-status' + (customStatus.err ? ' is-err' : '');
      editor.status.textContent = customStatus.text;
      return;
    }
    var parsed = window.Lyrics.parseCustomText(editor.ta.value, editor.lastSrcLabel);
    if (!parsed || !parsed.lines || !parsed.lines.length) {
      editor.status.className = 'lyr-ed-status is-muted';
      editor.status.textContent = L('가사가 비어 있어요 · 템플릿 가져오기나 직접 입력을 이용해 주세요');
      return;
    }
    var realLines = parsed.lines.filter(function (x) { return !x.interlude; });
    var trCnt = realLines.filter(function (x) { return !!x.trans; }).length;
    var extra = trCnt > 0 ? (L(' · 번역 ') + trCnt + L('줄')) : '';
    editor.status.className = 'lyr-ed-status';
    editor.status.textContent = L('체크 완료 · ') + (parsed.synced ? L('싱크 가사 ') : L('일반 가사 ')) + realLines.length + L('줄') + extra;
  }

  // ---- Long-press Album Cover -> Color Wave + Droplet->Liquid Glass Pill Override ----
  function bindCoverOverrideDrag() {
    var drag = {};
    drag.wrap = $('np-art-wrap');
    drag.wave = $('np-art-wave');
    drag.dock = $('np-override-dock');
    drag.ghost = $('np-drag-ghost');
    drag.ghostImg = $('np-drag-ghost-img');
    if (!drag.wrap || !drag.dock || !drag.ghost) return;

    drag.wrap.addEventListener('dragstart', function (e) { e.preventDefault(); });
    if ($('np-art')) $('np-art').addEventListener('dragstart', function (e) { e.preventDefault(); });

    drag.holdTimer = 0;
    drag.dockDropTimer = 0;
    drag.dockHideTimer = 0;
    drag.active = false;
    drag.downX = 0; drag.downY = 0;
    drag.hotCard = null;
    drag.dragTargets = [];

    drag.wrap.addEventListener('pointerdown', function (e) {
      return armCoverDrag(drag, e);
    });

    window.addEventListener('pointermove', function (e) {
      return moveCover(drag, e);
    });

    window.addEventListener('pointerup', function () { endCoverDrag(drag, true); });
    window.addEventListener('pointercancel', function () { endCoverDrag(drag, false); });
  }

  function armCoverDrag(drag, e) {
    if (e.button !== 0 || !npOpen || !currentTrack) return;
    var ovOn = !!(window.Bridge.prefs && window.Bridge.prefs.overrideEnabled === true);
    if (!ovOn || (currentTrack.source !== 'spotify' && currentTrack.source !== 'ytm' && currentTrack.source !== 'tidal' && currentTrack.source !== 'local')) return;
    drag.downX = e.clientX; drag.downY = e.clientY;
    clearTimeout(drag.holdTimer);
    drag.holdTimer = setTimeout(function () {
      return liftCover(drag, e);
    }, 280);
  }

  function liftCover(drag, e) {
    if (!npOpen) return;
    drag.active = true;
    clearTimeout(drag.dockHideTimer);
    try { drag.wrap.setPointerCapture(e.pointerId); } catch (_) {}
    drag.wrap.classList.add('is-ov-lifting');
    if (drag.wave) {
      drag.wave.classList.remove('is-pulsing');
      void drag.wave.offsetWidth;
      drag.wave.classList.add('is-pulsing');
    }
    if (currentTrack.art) { drag.ghostImg.src = currentTrack.art; drag.ghostImg.style.display = 'block'; }
    else { drag.ghostImg.removeAttribute('src'); drag.ghostImg.style.display = 'none'; }
    drag.ghost.classList.remove('is-sucking', 'is-hover-hot');
    drag.ghost.style.left = drag.downX + 'px';
    drag.ghost.style.top = drag.downY + 'px';
    drag.ghost.style.transform = 'translate(-50%, -50%) scale(0.88)';
    drag.ghost.classList.add('is-open');
    drag.ghost.setAttribute('aria-hidden', 'false');
    drag.dock.classList.remove('is-retracting', 'is-active-glow');
    drag.dockDropTimer = setTimeout(function () {
      if (!drag.active) return;
      drag.dock.classList.add('is-open');
      drag.dock.setAttribute('aria-hidden', 'false');
      findDropTargets(drag);
    }, 90);
  }

  function moveCover(drag, e) {
    if (drag.holdTimer && !drag.active && Math.hypot(e.clientX - drag.downX, e.clientY - drag.downY) > 10) {
      clearTimeout(drag.holdTimer);
    }
    if (!drag.active) return;
    drag.ghost.style.left = e.clientX + 'px';
    drag.ghost.style.top = e.clientY + 'px';
    var upFrac = Math.max(0, Math.min(1, (drag.downY - e.clientY) / Math.max(120, window.innerHeight * 0.42)));
    if (!drag.hotCard) {
      drag.ghost.style.transform = 'translate(-50%, -50%) scale(' + (0.88 - 0.36 * upFrac).toFixed(3) + ')';
    }

    var nextHot = null;
    drag.dock.querySelectorAll('.np-ov-card').forEach(function (card) {
      var rect = card.getBoundingClientRect();
      if (e.clientX >= rect.left - 8 && e.clientX <= rect.right + 8 && e.clientY >= rect.top - 12 && e.clientY <= rect.bottom + 24) {
        nextHot = card;
      }
    });
    if (drag.hotCard !== nextHot) {
      if (drag.hotCard) drag.hotCard.classList.remove('is-hot');
      drag.hotCard = nextHot;
      if (drag.hotCard) drag.hotCard.classList.add('is-hot');
      drag.ghost.classList.toggle('is-hover-hot', !!drag.hotCard);
      drag.dock.classList.toggle('is-active-glow', !!drag.hotCard);
    }
  }

  function endCoverDrag(drag, commit) {
    clearTimeout(drag.holdTimer);
    clearTimeout(drag.dockDropTimer);
    if (!drag.active) return;
    drag.active = false;
    var dropCard = drag.hotCard;
    var chosenIdx = dropCard ? Number(dropCard.getAttribute('data-idx')) : -1;
    var cardRect = dropCard ? dropCard.getBoundingClientRect() : null;
    var suckRect = cardRect ? { cx: cardRect.left + cardRect.width / 2, cy: cardRect.top + cardRect.height / 2 } : null;
    if (dropCard && chosenIdx >= 0) dropCard.classList.add('is-sucked');
    if (drag.hotCard) drag.hotCard.classList.remove('is-hot');
    drag.hotCard = null;
    drag.ghost.classList.remove('is-hover-hot');
    var target = (commit && chosenIdx >= 0 && drag.dragTargets[chosenIdx]) ? drag.dragTargets[chosenIdx] : null;
    if (target) {
      dropOnTarget(drag, suckRect, target);
    } else {
      drag.wrap.classList.remove('is-ov-lifting');
      resetDock(drag);
      drag.ghost.classList.remove('is-open', 'is-sucking');
      drag.ghost.setAttribute('aria-hidden', 'true');
    }
  }

  function dropOnTarget(drag, suckRect, target) {
    drag.dock.classList.add('is-active-glow');
    clearTimeout(drag.dockHideTimer);
    drag.dockHideTimer = setTimeout(function () {
      drag.dock.classList.add('is-retracting');
      setTimeout(function () {
        drag.dock.classList.remove('is-open', 'is-active-glow', 'is-retracting');
        drag.dock.setAttribute('aria-hidden', 'true');
      }, 390);
    }, 340);
    if (target.type === 'peer') {
      sendOverrideToPeer(target.peer, { rect: suckRect, fromGhost: true }).then(function (ok) {
        if (!ok) {
          drag.wrap.classList.remove('is-ov-lifting');
          drag.ghost.classList.remove('is-open', 'is-sucking');
          drag.ghost.setAttribute('aria-hidden', 'true');
          resetDock(drag);
        }
      });
    } else if (target.type === 'spotify') {
      window.Spotify.transferPlayback(target.id, true);
      stopLocalForOverride();
      runOverrideSuckOut(target.name, target.icon, suckRect || { cx: window.innerWidth / 2, cy: 64 }, true);
    }
  }

  function resetDock(drag) {
    clearTimeout(drag.dockDropTimer);
    clearTimeout(drag.dockHideTimer);
    drag.dock.classList.remove('is-open', 'is-active-glow', 'is-retracting');
    drag.dock.setAttribute('aria-hidden', 'true');
    drag.ghost.classList.remove('is-hover-hot');
    if (drag.wave) drag.wave.classList.remove('is-pulsing');
  }

  function findDropTargets(drag) {
    drag.dragTargets = [];
    (overridePeers || []).forEach(function (peer) {
      drag.dragTargets.push({
        type: 'peer', peer: peer, name: peer.name || L('프리즘'),
        sub: formatPeerSubLabel(peer),
        icon: window.Icons.connectDeviceIcon ? window.Icons.connectDeviceIcon(peer.name, peer.platform, peer.formFactor) : 'devicePhone'
      });
    });
    drawDockCards(drag);
    if (window.__PRISM_TEST__) return;
    window.Bridge.invoke('override.probe').then(function (peers) {
      if (!drag.active || !Array.isArray(peers)) return;
      overridePeers = peers;
      drag.dragTargets = peers.map(function (peer) {
        return {
          type: 'peer', peer: peer, name: peer.name || L('프리즘'),
          sub: formatPeerSubLabel(peer),
          icon: window.Icons.connectDeviceIcon ? window.Icons.connectDeviceIcon(peer.name, peer.platform, peer.formFactor) : 'devicePhone'
        };
      });
      drawDockCards(drag);
    }).catch(function () {});
    if (window.Spotify && window.Spotify.isConnected()) {
      addConnectTargets(drag);
    }
  }

  function addConnectTargets(drag) {
    window.Spotify.getDevices().then(function (devs) {
      if (!drag.active) return;
      devs.filter(function (d) {
        if (window.Spotify.sdkDeviceId && d.id === window.Spotify.sdkDeviceId) return false;
        if (window.Icons && window.Icons.isPrismConnectName && window.Icons.isPrismConnectName(d.name)) return false;
        return true;
      }).forEach(function (d) {
        drag.dragTargets.push({
          type: 'spotify', id: d.id, name: d.name || 'Spotify Connect',
          sub: (d.type || 'Connect') + ' · Spotify Connect',
          icon: window.Icons.connectDeviceIcon ? window.Icons.connectDeviceIcon(d.name, d.type, '') : 'device'
        });
      });
      drawDockCards(drag);
    }).catch(function () {});
  }

  function drawDockCards(drag) {
    drag.dock.innerHTML = '';
    if (!drag.dragTargets.length) {
      drag.dock.innerHTML = '<div class="np-ov-empty">' + window.Icons.svg('override') + L('<span>오버라이드 가능한 기기를 찾는 중…</span></div>');
      return;
    }
    drag.dragTargets.slice(0, 4).forEach(function (target, index) {
      var el = document.createElement('div');
      el.className = 'np-ov-card';
      el.setAttribute('data-idx', String(index));
      el.innerHTML = '<div class="np-ov-ico">' + window.Icons.svg(target.icon) + '</div>'
        + '<div class="np-ov-meta"><div class="np-ov-name">' + window.Bridge.escapeHtml(target.name) + '</div>'
        + '<div class="np-ov-sub">' + window.Bridge.escapeHtml(target.sub) + '</div></div>';
      drag.dock.appendChild(el);
    });
  }

  window.Player = {
    init: init, playQueue: playQueue, playAt: playAt, playNext: playNext, addToQueue: addToQueue,
    togglePlay: togglePlay, pause: pause, resume: resume, next: next, prev: prev,
    seek: seek, setVolume: setVolume, toggleMute: toggleMute,
    toggleShuffle: toggleShuffle, cycleRepeat: cycleRepeat, pressLoop: pressLoop,
    openNowPlaying: openNowPlaying, openNowPlayingFromOverride: openNowPlayingFromOverride, closeNowPlaying: closeNowPlaying, setNpPane: setNpPane,
    openTrackMenu: openTrackMenu, openAudioInfoSheet: openAudioInfoSheet, openSleepTimerSheet: openSleepTimerSheet, openRateSheet: openRateSheet,
    openLocalLyricsSheet: openLocalLyricsSheet, finishOverrideSenderIdle: finishOverrideSenderIdle, runOverrideSuckOut: runOverrideSuckOut,
    syncOverrideConfig: syncOverrideConfig, triggerOverrideAnim: triggerOverrideAnim,
    refreshStyleCache: refreshStyleCache,
    stopAndClearMediaSession: stopAndClearMediaSession,
    toggleLikeTrack: toggleLikeTrack, syncLikedIds: syncLikedIds, getLikedTracks: getLikedTracks,
    isUnlikedInSession: function (id) { return unlikedSessionIds.has(id); },
    updateRemoteCdPill: updateRemoteCdPill, handleIncomingOverride: handleIncomingOverride,
    isCurrentTrack: isCurrentTrack, syncActiveTrackRows: syncActiveTrackRows,
    get overrideRemote() { return overrideRemote; },
    get activeRemoteCdPeer() { return activeRemoteCdPeer; },
    get currentTrack() { return currentTrack; },
    get queue() { return queue; },
    get isPlaying() { return playing; },
    get isNowPlayingOpen() { return npOpen; },
    get posMs() { return posMs; },
    get durMs() { return durMs; }
  };
})();

/* 재생 알약의 버튼을 누르면(마우스·키보드 클릭 모두) 한 번 튕기고 고리가 퍼진다. */
(function () {
  'use strict';
  var timers = new WeakMap();
  document.addEventListener('click', function (e) {
    var b = e.target && e.target.closest ? e.target.closest('#mini-player .mc-btn') : null;
    if (!b) return;
    clearTimeout(timers.get(b));
    b.classList.remove('is-tap');
    void b.offsetWidth;   // restart the animation on a quick second tap
    b.classList.add('is-tap');
    timers.set(b, setTimeout(function () { b.classList.remove('is-tap'); }, 620));
  }, true);
})();
