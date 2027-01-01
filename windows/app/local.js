/* ==========================================================================
   Prism PC Local Music Library & Streaming Player (local.js)
   - Instant cached load (lib.cached) + background scan (lib.scan)
   - Multi-disc album merging (Disc 1 / CD 2 / 디스크 3)
   - Album sorting + Custom album cover storage
   - Local loopback streaming (/audio/<id>) routed through Web Audio DSP
   ========================================================================== */
(function () {
  'use strict';

  var rawTracks = [];
  var tracks = [];
  var albums = [];
  var artists = [];
  var folders = [];
  var allFolders = [];
  var audioEl = null;
  var onEndedCb = null;
  var onFailedCb = null, unplayable = '', failedInARow = 0;   // B1D8: songs in a row whose file could not be played
  var onStateCb = null;
  var pendingSeekSec = 0;
  // B1B4: a second <audio> takes the next song for gapless playback and crossfade
  var spareEl = null;
  var onAdvanceCb = null;
  var peekNextCb = null;
  var prepared = null;      // { track, el } — the next song loaded on the spare element
  var handedOver = '';      // id of a song this module already started itself
  var fading = null;        // { el, end } — the old song fading out
  var watchTimer = 0;
  var coverVer = Date.now();
  // B1C1: measured LUFS cache for tagless local songs (shared by Windows and Linux)
  var measuredMap = {};
  var measuredLoaded = false;
  var measurePending = {};
  var analyzingLoudness = false;
  var cancelLoudnessFlag = false;
  var measuredSaveTimer = 0;

  var DISC_SUFFIX = /\s*[\(\[]?\s*(?:disc|disk|cd|디스크)\s*(\d+)\s*[\)\]]?$/i;

  /** B1C9: the disc a song is on, from its tag or else from an album name like "Best (Disc 2)"; 0 = not known. */
  function discOf(raw) {
    var said = Number(raw.disc || 0);
    if (said > 0) return said;
    var named = DISC_SUFFIX.exec(String(raw.album || ''));
    return named ? Number(named[1]) : 0;
  }

  /** Disc, then track number, then the songs without a number by title. */
  function albumOrder(a, b) {
    return (a.disc || 0) - (b.disc || 0) || (a.trackNo || 9999) - (b.trackNo || 9999) || a.title.localeCompare(b.title);
  }

  function stripDiscSuffix(album) {
    return String(album || '')
      .replace(DISC_SUFFIX, '')
      .trim() || String(album || L('알 수 없는 앨범'));
  }

  function coverUrlFor(track) {
    if (track.customCoverFile) return 'https://covers.prism.local/' + encodeURIComponent(track.customCoverFile) + '?v=' + track.customCoverAt;
    if (track.hasArt) return 'https://art.prism.local/' + encodeURIComponent(track.rawId || track.id.replace(/^local:/, '')) + '.jpg?v=' + coverVer;
    return '';
  }

  /** The Windows host counts from the year 1: "added in the last 30 days" was true for every song until B1B8. */
  function unixMs(added) {
    var n = Number(added || 0);
    return n > 62135596800000 ? n - 62135596800000 : n;
  }

  function folderOf(filePath) {
    var p = String(filePath || '').replace(/\\/g, '/');
    var idx = p.lastIndexOf('/');
    return idx > 0 ? p.slice(0, idx) : L('내 기기');
  }

  function normalizeTrack(raw) {
    var t = {
      id: 'local:' + raw.id,
      rawId: raw.id,
      path: raw.path || '',
      folder: folderOf(raw.path),
      source: 'local',
      title: raw.title || L('제목 없음'),
      artist: knownArtist(raw.artist) || L('알 수 없는 아티스트'),
      album: raw.album && raw.album !== '알 수 없는 앨범' ? raw.album : L('알 수 없는 앨범'),
      albumArtist: knownArtist(raw.albumArtist) || knownArtist(raw.artist) || L('알 수 없는 아티스트'),
      trackNo: Number(raw.trackNo || 0),
      disc: discOf(raw),
      year: Number(raw.year || 0),
      genre: raw.genre || '',
      duration: Number(raw.duration || 0),
      added: unixMs(raw.added),
      rgTrack: typeof raw.rgTrack === 'number' ? raw.rgTrack : null,
      rgAlbum: typeof raw.rgAlbum === 'number' ? raw.rgAlbum : null,
      hasArt: !!raw.hasArt,
      art: '',
      ext: raw.ext || '',
      bits: Number(raw.bits || 0),   // 0: the file does not say
      sampleRate: Number(raw.sampleRate || 0),
      bitrate: Number(raw.bitrate || 0),
      codec: raw.codec || raw.ext || '',
      lossless: !!raw.lossless
    };
    t.art = coverUrlFor(t);
    return t;
  }

  /**
   * B1D8: the same song stored in several files (an MP3 next to a FLAC, a copy in another folder), best file first.
   * Only files of the same album count: a song that is also on a compilation belongs there. Same rules as
   * Duplicates.java on Android.
   */
  var duplicates = [];
  function findDuplicates(songs) {
    var byName = new Map(), out = [];
    var same = function (s) { return String(s || '').trim().toLowerCase(); };
    songs.forEach(function (t) {
      var artist = knownArtist(t.artist);
      if (!artist || !(t.duration > 0)) return;   // "Track 1" without an artist says nothing
      var key = [same(t.title), same(artist), same(stripDiscSuffix(t.album))].join('\n');
      if (byName.has(key)) byName.get(key).push(t); else byName.set(key, [t]);
    });
    byName.forEach(function (list) {
      if (list.length < 2) return;
      var groups = [];
      list.sort(function (a, b) { return a.duration - b.duration; }).forEach(function (t) {
        var home = groups.find(function (g) { return g.every(function (o) { return sameSong(o, t); }); });
        if (home) home.push(t); else groups.push([t]);
      });
      groups.forEach(function (g) { if (g.length > 1) out.push(g.sort(betterFile)); });
    });
    return out;
  }

  /** Same length, and not two different tracks of the album (a live album can have two songs called "Intro"). */
  function sameSong(a, b) {
    return Math.abs(a.duration - b.duration) <= 2000 && !(a.trackNo > 0 && b.trackNo > 0 && a.trackNo !== b.trackNo)
      && !(a.disc > 0 && b.disc > 0 && a.disc !== b.disc);
  }

  function betterFile(a, b) {
    return (b.lossless ? 1 : 0) - (a.lossless ? 1 : 0) || (a.lossless ? b.bits * b.sampleRate - a.bits * a.sampleRate : 0)
      || b.bitrate - a.bitrate || a.added - b.added;
  }

  function rebuildIndexes() {
    var merge = window.Bridge.prefs.mergeDiscs !== false;
    var minSec = Math.max(0, Number(window.Bridge.prefs.localMinDurSec || 0));
    var minMs = minSec > 0 ? minSec * 1000 : 0;
    var exclSet = new Set(Array.isArray(window.Bridge.prefs.localExcludedFolders) ? window.Bridge.prefs.localExcludedFolders : []);
    var allFolderMap = new Map();
    rawTracks.forEach(function (t) {
      var f = t.folder || L('내 기기');
      allFolderMap.set(f, (allFolderMap.get(f) || 0) + 1);
    });
    allFolders = Array.from(allFolderMap.entries()).map(function (e) { return { path: e[0], count: e[1] }; })
      .sort(function (a, b) { return a.path.localeCompare(b.path); });
    tracks = rawTracks.filter(function (t) {
      if (exclSet.has(t.folder || L('내 기기'))) return false;
      if (minMs > 0 && t.duration > 0 && t.duration < minMs) return false;
      return true;
    });
    duplicates = findDuplicates(tracks);
    if (window.Bridge.prefs.hideDuplicates) {
      var extra = new Set();
      duplicates.forEach(function (g) { g.slice(1).forEach(function (t) { extra.add(t); }); });
      tracks = tracks.filter(function (t) { return !extra.has(t); });
    }
    var albumMap = new Map();
    var artistMap = new Map();
    var folderMap = new Map();

    tracks.forEach(function (t) {
      indexAlbum(merge, albumMap, t);

      indexArtist(artistMap, t);

      var fk = t.folder || L('내 기기');
      if (!folderMap.has(fk)) {
        var slash = fk.lastIndexOf('/');
        folderMap.set(fk, {
          id: 'local_folder:' + fk,
          path: fk,
          name: slash >= 0 ? fk.slice(slash + 1) : fk,
          art: t.art || '',
          tracks: []
        });
      }
      var fo = folderMap.get(fk);
      fo.tracks.push(t);
      if (!fo.art && t.art) fo.art = t.art;
    });

    folders = Array.from(folderMap.values()).sort(function (a, b) { return a.path.localeCompare(b.path); });

    albums = Array.from(albumMap.values());
    albums.forEach(function (album) {
      album.tracks.sort(albumOrder);
      var artist = artistMap.get(album.artist.toLowerCase());
      if (artist) artist.albums.push(album);
    });

    var sort = window.Bridge.prefs.albumSort || 'name';
    albums.sort(function (a, b) {
      if (sort === 'artist') return a.artist.localeCompare(b.artist) || a.title.localeCompare(b.title);
      if (sort === 'year') return (b.year || 0) - (a.year || 0) || a.title.localeCompare(b.title);
      if (sort === 'recent') return (b.added || 0) - (a.added || 0);
      return a.title.localeCompare(b.title);
    });

    artists = Array.from(artistMap.values()).sort(function (a, b) { return a.name.localeCompare(b.name); });
  }

  /** The album of the library a song is on, also for a song that was saved in a list long ago. */
  function albumOf(track) {
    var has = function (test) { return albums.find(function (a) { return a.tracks.some(test); }); };
    return has(function (t) { return t.id === track.id; })
      || has(function (t) { return t.album === track.album && t.artist === track.artist; }) || null;
  }

  /** The song of this PC with this title, artist and (if known) length, or null. */
  /** B1D6: files without an artist carry a placeholder in the language of the app: '' for it, the name otherwise. */
  function knownArtist(name) {
    var who = String(name || '').trim();
    return /^(알 수 없는 아티스트|Unknown artist|不明なアーティスト|<unknown>)$/i.test(who) ? '' : who;
  }

  function find(title, artist, ms) {
    var t = String(title || '').trim().toLowerCase(), a = knownArtist(artist).toLowerCase();
    return rawTracks.find(function (x) {
      return x.title.trim().toLowerCase() === t && knownArtist(x.artist).toLowerCase() === a
        && (!(ms > 0) || !(x.duration > 0) || Math.abs(x.duration - ms) <= 3000);
    }) || null;
  }

  /** B1D4: covers the user picked for albums: the album's coverKey → its file and when it was picked. */
  function pickedCovers() {
    var prefs = window.Bridge.prefs;
    if (!prefs.albumCovers || typeof prefs.albumCovers !== 'object') prefs.albumCovers = {};
    return prefs.albumCovers;
  }

  function applyPickedCover(album, track) {
    var own = pickedCovers()[album.coverKey];
    if (!own && !track.customCoverFile) return;
    track.customCoverFile = own ? own.file : '';
    track.customCoverAt = own ? own.at : 0;
    track.art = coverUrlFor(track);
  }

  function indexAlbum(merge, albumMap, track) {
    var albumTitle = merge ? stripDiscSuffix(track.album) : track.album;
    var aKey = (albumTitle + '||' + track.albumArtist).toLowerCase();
    if (!albumMap.has(aKey)) {
      albumMap.set(aKey, {
        id: 'local_album:' + aKey,
        source: 'local',
        title: albumTitle,
        artist: track.albumArtist,
        year: track.year || 0,
        added: track.added || 0,
        art: '',
        coverKey: ('album:' + albumTitle + '|' + track.albumArtist).toLowerCase(),
        tracks: []
      });
    }
    var album = albumMap.get(aKey);
    applyPickedCover(album, track);
    album.tracks.push(track);
    if (!album.art && track.art) album.art = track.art;
    if (track.year > album.year) album.year = track.year;
    if (track.added > album.added) album.added = track.added;
  }

  function indexArtist(artistMap, track) {
    var arKey = track.artist.toLowerCase();
    if (!artistMap.has(arKey)) {
      artistMap.set(arKey, {
        id: 'local_artist:' + arKey,
        source: 'local',
        name: track.artist,
        art: track.art,
        tracks: [],
        albums: []
      });
    }
    var artist = artistMap.get(arKey);
    artist.tracks.push(track);
    if (!artist.art && track.art) artist.art = track.art;
  }

  var scanPromise = null;
  var lastTracksSig = '';
  var readyResolve = null;
  var readyPromise = new Promise(function (resolve) { readyResolve = resolve; });

  function tracksSignature(list) {
    var len = list.length;
    if (!len) return '0';
    var h = len;
    for (var i = 0; i < len; i++) {
      var t = list[i];
      var m = Number(t.mtime || 0);
      h = ((h * 31) + (m & 0x7FFFFFFF) + Number(t.disc || 0) * 7 + (t.id ? t.id.charCodeAt(0) : 0)) | 0;
    }
    return len + ':' + h + ':' + (list[0].id || '') + ':' + (list[len - 1].id || '');
  }

  function init(callbacks) {
    onEndedCb = callbacks && callbacks.onEnded;
    onFailedCb = callbacks && callbacks.onFailed;
    onStateCb = callbacks && callbacks.onState;
    onAdvanceCb = callbacks && callbacks.onAdvance;
    peekNextCb = callbacks && callbacks.peekNext;
    loadPlaces();
    audioEl = document.getElementById('local-audio');
    if (audioEl) {
      spareEl = audioEl.cloneNode(false);
      spareEl.id = 'local-audio-2';
      audioEl.parentNode.appendChild(spareEl);
      [audioEl, spareEl].forEach(wireElement);
    }

    // Instant cached load (< 5ms), then deferred background incremental scan after first paint
    loadMeasured();
    return placesReady.then(function () { return window.Bridge.invoke('lib.cached'); }).then(function (result) {
      if (result && Array.isArray(result.tracks) && result.tracks.length) {
        rawTracks = result.tracks.map(normalizeTrack);
        lastTracksSig = tracksSignature(rawTracks);
        rebuildIndexes();
        window.Bridge.emit('local.updated');
      }
      if (readyResolve) { readyResolve(tracks); readyResolve = null; }
      setTimeout(function () { scan(false).then(mendOldTags); }, 1500);
      return tracks;
    }).catch(function () {
      if (readyResolve) { readyResolve(tracks); readyResolve = null; }
      setTimeout(function () { scan(false); }, 1500);
      return [];
    });
  }

  function scan(force) {
    if (!force && scanPromise) return scanPromise;
    var folders = window.Bridge.prefs.localFolders || [];
    var p = window.Bridge.invoke('lib.scan', { folders: folders, rescan: !!force }).then(function (result) {
      if (result && Array.isArray(result.tracks)) {
        var nextRaw = result.tracks.map(normalizeTrack);
        var nextSig = tracksSignature(nextRaw);
        if (force || nextSig !== lastTracksSig) {
          rawTracks = nextRaw;
          lastTracksSig = nextSig;
          rebuildIndexes();
          window.Bridge.emit('local.updated');
        }
      }
      return tracks;
    }).catch(function () { return tracks; });
    if (!force) {
      scanPromise = p.then(function (r) { scanPromise = null; return r; }, function (e) { scanPromise = null; throw e; });
      return scanPromise;
    }
    return p;
  }

  /** B1E1: old Korean tags were read as Latin letters ("¾ÆÀÌÀ¯") and kept that way; such a library is read once more. */
  function mendOldTags() {
    if (window.Bridge.prefs.oldTagsRead) return;
    window.Bridge.prefs.oldTagsRead = true;
    window.Bridge.savePrefs();
    var odd = /[\u00b0-\u00c8][\u00a1-\u00fe]/;
    if (rawTracks.some(function (t) { return odd.test(t.title) || odd.test(t.artist) || odd.test(t.album); })) scan(true);
  }

  function addDroppedTracks(rawList) {
    if (!Array.isArray(rawList) || !rawList.length) return [];
    var added = [];
    rawList.forEach(function (r) {
      var track = normalizeTrack(r);
      var index = rawTracks.findIndex(function (x) { return x.id === track.id; });
      if (index >= 0) rawTracks[index] = track;
      else rawTracks.unshift(track);
      added.push(track);
    });
    rebuildIndexes();
    window.Bridge.emit('local.updated');
    return added;
  }

  function emitState() {
    if (!audioEl || !onStateCb) return;
    onStateCb({
      playing: !audioEl.paused && !audioEl.ended,
      posMs: Math.round((audioEl.currentTime || 0) * 1000),
      durMs: isFinite(audioEl.duration) && audioEl.duration > 0 ? Math.round(audioEl.duration * 1000) : 0
    });
  }

  function playTrack(track, seekMs) {
    if (!audioEl || !track) return;
    if (handedOver && track.id === handedOver && !(seekMs > 800)) { handedOver = ''; emitState(); return; }
    handedOver = '';
    dropPrepared();
    finishFade();
    if (window.DSP.cancelSuspend) window.DSP.cancelSuspend();
    window.DSP.attachAudio(audioEl);
    setLevel(audioEl, track, currentTrackRef);
    currentTrackRef = track;
    unplayable = '';
    setGain(audioEl, 1);
    maybeMeasureTrack(track);
    pendingSeekSec = (seekMs && Number(seekMs) > 800) ? (Number(seekMs) / 1000) : quietOf(track).start / 1000;
    var token = (window.Bridge.info && window.Bridge.info.token) ? ('?t=' + encodeURIComponent(window.Bridge.info.token)) : '';
    var url = track.shareUrl || (window.Bridge.mediaBase() + '/audio/' + encodeURIComponent(track.rawId || track.id.replace(/^local:/, '')) + token);
    audioEl.src = url;
    audioEl.volume = Math.max(0, Math.min(1, volumePref()));
    audioEl.play().catch(function (e) {
      // B1D8: another song was asked for meanwhile (AbortError), or the file can't be played (its error event says so)
      if (e && (e.name === 'AbortError' || e.name === 'NotSupportedError')) return;
      window.Bridge.toast(L('재생 실패: ') + (e.message || L('오디오 오류')));
    });
  }

  // B1C5: repeats a part of the song that plays now, from A to B (seconds)
  var loop = { id: '', a: -1, b: -1 };
  function loopStarted() { return loop.a >= 0 && !!currentTrackRef && currentTrackRef.id === loop.id; }
  function loopActive() { return loopStarted() && loop.b > loop.a; }
  function clearLoop() { loop = { id: '', a: -1, b: -1 }; window.Bridge.emit('local.loop'); }

  /** The one button: A here, then B here, then off. False when B would be too close to A. */
  function pressLoop() {
    if (!audioEl || !currentTrackRef) return false;
    if (loopActive()) { clearLoop(); return true; }
    var at = audioEl.currentTime;
    if (!loopStarted()) loop = { id: currentTrackRef.id, a: at, b: -1 };
    else {
      if (isFinite(audioEl.duration)) at = Math.min(at, audioEl.duration - 0.3);
      if (at - loop.a < 1) return false;
      loop.b = at;
      finishFade();
      dropPrepared();
      watch();   // a wait of up to a second may be running
    }
    window.Bridge.emit('local.loop');
    return true;
  }

  // B1D9: long files (mixes, radio shows, audio books) go on where they were left. Same rules as LongSongs on Android.
  var LONG_MS = 15 * 60000, EDGE_MS = 30000, places = {}, placesTimer = 0, placesReady = null;
  function isLong(t) { return !!t && t.source === 'local' && !t.shareUrl && Number(t.duration || 0) >= LONG_MS; }

  function loadPlaces() {
    placesReady = window.Bridge.invoke('store.read', { name: 'long_songs', fallback: '{}' }).then(function (raw) {
      var kept = JSON.parse(raw || '{}');
      if (kept && typeof kept === 'object' && !Array.isArray(kept)) places = Object.assign(kept, places);
    }).catch(function () {});
  }

  function savePlaces() {
    if (placesTimer) return;
    placesTimer = setTimeout(function () {
      placesTimer = 0;
      var ids = Object.keys(places);
      if (ids.length > 200) ids.sort(function (a, b) { return places[a].at - places[b].at; }).slice(0, ids.length - 200).forEach(function (id) { delete places[id]; });
      window.Bridge.invoke('store.write', { name: 'long_songs', data: JSON.stringify(places) }).catch(function () {});
    }, 400);
  }

  /** Where this song was left, in ms, or 0. */
  function placeOf(track) {
    var p = isLong(track) && window.Bridge.prefs.resumeLong !== false ? places[track.id] : null;
    return p && Math.abs(p.d - track.duration) <= 2000 && p.p < track.duration - EDGE_MS ? p.p : 0;
  }

  /** B1E1: long files left in the middle, last heard first: [{track, left}]. */
  function unfinished() {
    return tracks.filter(placeOf).sort(function (a, b) { return places[b.id].at - places[a.id].at; }).slice(0, 12)
      .map(function (t) { return { track: t, left: t.duration - placeOf(t), share: placeOf(t) / t.duration }; });
  }

  function forgetPlace(track) { if (places[track.id]) { delete places[track.id]; savePlaces(); } }

  /** The first seconds say nothing: a file that is still opening reports 0. */
  function notePlace(track, ms, always) {
    if (!isLong(track) || ms < EDGE_MS) return;
    var known = places[track.id];
    if (ms >= track.duration - EDGE_MS) { if (known) { delete places[track.id]; savePlaces(); } return; }
    if (known && Math.abs(known.p - ms) < (always ? 1000 : 10000)) return;
    places[track.id] = { p: Math.round(ms), d: track.duration, at: Date.now() };
    savePlaces();
  }

  function pause() { if (audioEl && currentTrackRef) notePlace(currentTrackRef, audioEl.currentTime * 1000, true); finishFade(); if (audioEl) audioEl.pause(); if (window.DSP.suspendIdle) window.DSP.suspendIdle(); }
  function resume() { if (audioEl) { if (window.DSP.cancelSuspend) window.DSP.cancelSuspend(); window.DSP.attachAudio(audioEl); audioEl.play().catch(function () {}); } }
  function stop() { finishFade(); dropPrepared(); handedOver = ''; if (audioEl) { audioEl.pause(); audioEl.removeAttribute('src'); audioEl.load(); } if (window.DSP.suspendIdle) window.DSP.suspendIdle(); }
  function seek(ms) {
    finishFade();
    if (ms < EDGE_MS && currentTrackRef && places[currentTrackRef.id]) { delete places[currentTrackRef.id]; savePlaces(); }   // from the beginning again
    if (loopActive() && ms / 1000 > loop.b) { clearLoop(); window.Bridge.toast(L('구간 반복을 껐어요')); }
    if (!loopStarted()) ms = Math.max(ms, quietOf(currentTrackRef).start);
    if (audioEl && isFinite(audioEl.duration)) audioEl.currentTime = Math.max(0, Math.min(audioEl.duration, ms / 1000));
    if (prepared && prepared.el) prepared.el.currentTime = quietOf(prepared.track).start / 1000;
  }
  // B1C4: playback speed, kept until Prism is closed. The browser keeps the pitch.
  var rate = 1;
  function setRate(r) {
    rate = Math.max(0.5, Math.min(2, Number(r) || 1));
    [audioEl, spareEl].forEach(function (el) { if (el) { el.defaultPlaybackRate = rate; el.playbackRate = rate; } });
    emitState();
  }
  function setVolume(v) {
    v = Math.max(0, Math.min(1, v));
    [audioEl, spareEl].forEach(function (el) { if (el) el.volume = v; });
  }

  // ------------------------------------------------------------------ B1B4: gapless + crossfade
  function wireElement(el) {
    el.addEventListener('timeupdate', function () { if (el === audioEl) { if (el.currentTime > 0) failedInARow = 0; if (currentTrackRef) notePlace(currentTrackRef, el.currentTime * 1000); emitState(); } });
    el.addEventListener('play', function () { if (el === audioEl) { emitState(); startWatch(); } });
    el.addEventListener('pause', function () { if (el === audioEl) emitState(); });
    el.addEventListener('loadedmetadata', function () {
      if (el !== audioEl) return;
      if (pendingSeekSec > 0 && isFinite(el.duration) && el.duration > 0) {
        var target = Math.max(0, Math.min(el.duration - 0.25, pendingSeekSec));
        pendingSeekSec = 0;
        try { el.currentTime = target; } catch (_) {}
      }
      emitState();
    });
    el.addEventListener('ended', function () {
      if (el !== audioEl) return;
      if (loopActive()) { el.currentTime = loop.a; el.play().catch(function () {}); return; }
      if (prepared && prepared.ready && gaplessOn()) { handOver(false); return; }
      if (onEndedCb) onEndedCb();
    });
    el.addEventListener('error', function () {
      if (prepared && el === prepared.el) { unplayable = prepared.track.id; dropPrepared(); }   // asked for again only when its turn comes
      else if (el === audioEl && el.getAttribute('src') && onFailedCb) onFailedCb(currentTrackRef, ++failedInARow);
    });
  }

  /** The volume set in Prism; 0 is a choice, not a missing value. */
  function volumePref() { var v = window.Bridge.prefs.volume; return typeof v === 'number' && isFinite(v) ? Math.max(0, Math.min(1, v)) : 0.85; }
  function gaplessOn() { return window.Bridge.prefs.gapless !== false; }
  function fadeSeconds() { return Math.max(0, Math.min(12, Number(window.Bridge.prefs.crossfade || 0))); }
  function sameAlbum(a, b) { return !!a && !!b && a.album === b.album && a.albumArtist === b.albumArtist; }

  function urlFor(track) {
    var token = (window.Bridge.info && window.Bridge.info.token) ? ('?t=' + encodeURIComponent(window.Bridge.info.token)) : '';
    return track.shareUrl || (window.Bridge.mediaBase() + '/audio/' + encodeURIComponent(track.rawId || track.id.replace(/^local:/, '')) + token);
  }

  // ------------------------------------------------------------------ B1B8/B1C1: volume leveling (ReplayGain + LUFS measurement)
  function loadMeasured() {
    if (measuredLoaded) return Promise.resolve(measuredMap);
    return window.Bridge.invoke('store.read', { name: 'replaygain_measured', fallback: '{}' }).then(function (raw) {
      measuredLoaded = true;
      try {
        var o = JSON.parse(raw || '{}');
        if (o && typeof o === 'object') measuredMap = o;
      } catch (_) {}
      return measuredMap;
    }).catch(function () { measuredLoaded = true; return measuredMap; });
  }

  function saveMeasuredSoon() {
    if (measuredSaveTimer) return;
    measuredSaveTimer = setTimeout(function () {
      measuredSaveTimer = 0;
      window.Bridge.invoke('store.write', { name: 'replaygain_measured', data: JSON.stringify(measuredMap) }).catch(function () {});
    }, 600);
  }

  function measuredGainOf(track) {
    if (!track) return null;
    var key = track.rawId || track.id.replace(/^local:/, '');
    var e = measuredMap[key];
    if (!e || typeof e.g !== 'number' || !isFinite(e.g)) return null;
    if (track.duration > 0 && e.d > 0 && Math.abs(track.duration - e.d) > 2000) return null;
    return e.g;
  }

  function computeKWeight(sr) {
    var f0 = 1681.974450955533, g = 3.999843853973347, q = 0.7071752369554196;
    var k = Math.tan(Math.PI * f0 / sr);
    var vh = Math.pow(10, g / 20), vb = Math.pow(vh, 0.4996667741545416);
    var a0 = 1 + k / q + k * k;
    var s1 = { b0: (vh + vb * k / q + k * k) / a0, b1: 2 * (k * k - vh) / a0, b2: (vh - vb * k / q + k * k) / a0, a1: 2 * (k * k - 1) / a0, a2: (1 - k / q + k * k) / a0 };
    var f0h = 38.13547087602444, qh = 0.5003270373238773;
    var kh = Math.tan(Math.PI * f0h / sr), d = 1 + kh / qh + kh * kh;
    var s2 = { b0: 1 / d, b1: -2 / d, b2: 1 / d, a1: 2 * (kh * kh - 1) / d, a2: (1 - kh / qh + kh * kh) / d };
    return [s1, s2];
  }

  /** ITU-R BS.1770-4 / EBU R128 integrated LUFS from an AudioBuffer. */
  function measureAudioBuffer(buf) {
    var sr = Math.max(8000, buf.sampleRate || 44100);
    var chCount = Math.min(8, buf.numberOfChannels || 1);
    var totalFrames = buf.length || 0;
    if (!totalFrames) return NaN;
    var chans = [];
    for (var c = 0; c < chCount; c++) chans.push(buf.getChannelData(c));
    var kw = computeKWeight(sr);
    var s1 = kw[0], s2 = kw[1];
    var z1a = new Float64Array(chCount), z2a = new Float64Array(chCount);
    var z1b = new Float64Array(chCount), z2b = new Float64Array(chCount);
    var blockFrames = Math.max(1, Math.round(sr * 0.4));
    var blocks = [];
    var stepFrames = totalFrames > sr * 45 ? Math.round(sr * 15) : totalFrames;
    var starts = totalFrames > sr * 45
      ? [Math.floor(totalFrames * 0.2), Math.floor(totalFrames * 0.5), Math.floor(totalFrames * 0.8)]
      : [0];
    for (var w = 0; w < starts.length; w++) {
      z1a.fill(0); z2a.fill(0); z1b.fill(0); z2b.fill(0);
      var from = starts[w], to = Math.min(totalFrames, from + stepFrames);
      var sum = 0, cnt = 0;
      for (var i = from; i < to; i++) {
        var fe = 0;
        for (var ch = 0; ch < chCount; ch++) {
          var x = chans[ch][i];
          var y1 = s1.b0 * x + z1a[ch];
          z1a[ch] = s1.b1 * x - s1.a1 * y1 + z2a[ch];
          z2a[ch] = s1.b2 * x - s1.a2 * y1;
          var y2 = s2.b0 * y1 + z1b[ch];
          z1b[ch] = s2.b1 * y1 - s2.a1 * y2 + z2b[ch];
          z2b[ch] = s2.b2 * y1 - s2.a2 * y2;
          var wt = chCount === 6 && ch === 3 ? 0 : ch >= 3 && (chCount === 5 || chCount === 6) ? 1.41 : 1.0;   // the bass channel does not count
          fe += wt * y2 * y2;
        }
        sum += fe;
        if (++cnt >= blockFrames) { blocks.push(sum / blockFrames); sum = 0; cnt = 0; }
      }
      if (cnt >= blockFrames / 2) blocks.push(sum / cnt);
    }
    if (!blocks.length) return NaN;
    var absGate = Math.pow(10, (-70 + 0.691) / 10);
    var sum1 = 0, n1 = 0;
    for (var j = 0; j < blocks.length; j++) if (blocks[j] > absGate) { sum1 += blocks[j]; n1++; }
    if (!n1) return NaN;
    var relGate = (sum1 / n1) * 0.1;
    var sum2 = 0, n2 = 0;
    for (var k = 0; k < blocks.length; k++) if (blocks[k] > absGate && blocks[k] > relGate) { sum2 += blocks[k]; n2++; }
    if (!n2) return NaN;
    return -0.691 + 10 * Math.log10(sum2 / n2);
  }

  function gainForLufs(lufs) {
    if (!isFinite(lufs)) return NaN;
    return Math.max(-18, Math.min(6, Math.round((-18 - lufs) * 100) / 100));
  }

  var decodeCtx = null;
  function getDecodeContext() {
    if (decodeCtx) return decodeCtx;
    var OAC = window.OfflineAudioContext || window.webkitOfflineAudioContext;
    if (OAC) { decodeCtx = new OAC(1, 1, 44100); return decodeCtx; }
    var AC = window.AudioContext || window.webkitAudioContext;
    if (AC) { decodeCtx = new AC(); return decodeCtx; }
    return null;
  }

  // ------------------------------------------------------------------ B1E5: silence around songs. Same rules as SilenceSkip on Android.
  var LOUD = 0.0018, QUIET_WINDOW = 30, NO_QUIET = { start: 0, end: 0 };
  var quiet = new Map(), quietAsked = {};
  function skipsQuiet(t) { return window.Bridge.prefs.skipSilence === true && !!t && t.source === 'local' && !t.shareUrl && t.duration > 0 && !isLong(t); }

  /** Where the music of a song starts and ends in ms; 0 = at the file's own start or end, or not known yet. */
  function quietOf(track) { return skipsQuiet(track) && quiet.get(track.id) || NO_QUIET; }

  /** {length, first sound, end of the last sound} in ms → what to skip. */
  function quietBounds(length, first, last) {
    var start = first - 80, end = last + 250;
    if (start < 600) start = 0;
    if (length - end < 600) end = 0;
    return (end || length) - start < 10000 ? NO_QUIET : { start: start, end: end };
  }

  function findQuiet(buf) {
    var n = buf.length, sr = buf.sampleRate, win = Math.min(n, Math.round(QUIET_WINDOW * sr)), first = win, last = n - win;
    for (var c = 0; c < buf.numberOfChannels; c++) {
      var d = buf.getChannelData(c);
      for (var i = 0; i < first; i++) if (Math.abs(d[i]) > LOUD) { first = i; break; }
      for (var j = n - 1; j > last; j--) if (Math.abs(d[j]) > LOUD) { last = j; break; }
    }
    return quietBounds(n / sr * 1000, first / sr * 1000, last / sr * 1000);
  }

  /** Reads the song once; an element that already plays its opening silence moves on to the music. */
  function learnQuiet(track) {
    if (!skipsQuiet(track) || quiet.has(track.id) || quietAsked[track.id]) return;
    quietAsked[track.id] = true;
    decodeTrack(track).then(function (buf) {
      delete quietAsked[track.id];
      if (!quiet.has(track.id)) quiet.set(track.id, NO_QUIET);   // it could not be read
      if (quiet.size > 400) quiet.delete(quiet.keys().next().value);
      if (!buf || loopStarted()) return;
      var start = quietOf(track).start / 1000;
      [audioEl, prepared && prepared.el].forEach(function (el) {
        if (el && start && el._track && el._track.id === track.id && el.currentTime < start) el.currentTime = start;
      });
    });
  }

  /** When the playing song is over, in seconds of the song: its last sound, or the end of the file. */
  function songEnd() { return quietOf(currentTrackRef).end / 1000 || audioEl.duration; }

  /** Only silence is left: go on as if the file had ended. */
  function endEarly() {
    audioEl.pause();
    audioEl.currentTime = quietOf(currentTrackRef).start / 1000;   // Play starts the song again when nothing follows
    if (onEndedCb) onEndedCb();
  }

  var decoding = {};
  /** The unpacked sound of a song, or null. Asked for twice at once, it is unpacked once. */
  function decodeTrack(track) {
    if (decoding[track.id]) return decoding[track.id];
    var done = decoding[track.id] = unpack(track).then(function (buf) {
      delete decoding[track.id];
      if (buf) quiet.set(track.id, findQuiet(buf));
      return buf;
    });
    return done;
  }

  function unpack(track) {
    var ctx = getDecodeContext();
    if (!ctx) return Promise.resolve(null);
    return fetch(urlFor(track)).then(function (res) {
      if (!res.ok) return null;
      var len = Number(res.headers.get('content-length') || 0);
      if (len > 150 * 1024 * 1024) return null;
      return res.arrayBuffer();
    }).then(function (ab) {
      return ab && ab.byteLength <= 150 * 1024 * 1024 ? ctx.decodeAudioData(ab) : null;
    }).catch(function () { return null; });
  }

  function measureTrack(track) {
    // B1E1: the whole song is unpacked in memory, over a gigabyte for an hour; long ones get the average level
    if (!track || track.shareUrl || isLong(track)) return Promise.resolve(null);
    var key = track.rawId || track.id.replace(/^local:/, '');
    return decodeTrack(track).then(function (audioBuf) {
      if (!audioBuf) return null;
      var g = gainForLufs(measureAudioBuffer(audioBuf));
      if (!isFinite(g)) return null;
      measuredMap[key] = { d: Math.round(track.duration || 0), g: g };
      saveMeasuredSoon();
      return g;
    }).catch(function () { return null; });
  }

  function maybeMeasureTrack(track) {
    if (!window.DSP.leveling || !track || track.shareUrl) return;
    if (typeof track.rgTrack === 'number' || typeof track.rgAlbum === 'number') return;
    if (measuredGainOf(track) !== null) return;
    if (measurePending[track.id]) return;
    measurePending[track.id] = true;
    measureTrack(track).then(function (g) {
      delete measurePending[track.id];
      if (g !== null && currentTrackRef && currentTrackRef.id === track.id) relevel();
    });
  }

  function analyzeLoudness(onProgress) {
    if (analyzingLoudness) return Promise.resolve(false);
    analyzingLoudness = true;
    cancelLoudnessFlag = false;
    return loadMeasured().then(function () {
      var list = tracks.slice();
      var idx = 0, total = list.length;
      function step() {
        if (cancelLoudnessFlag || idx >= total) {
          analyzingLoudness = false;
          if (onProgress) onProgress(idx, total, true);
          return Promise.resolve(!cancelLoudnessFlag);
        }
        var t = list[idx++];
        var has = typeof t.rgTrack === 'number' || typeof t.rgAlbum === 'number' || measuredGainOf(t) !== null;
        var p = has ? Promise.resolve(null) : measureTrack(t);
        return p.then(function () {
          if (onProgress) onProgress(idx, total, false);
          return new Promise(function (resolve) { setTimeout(resolve, has ? 0 : 30); });
        }).then(step);
      }
      return step();
    });
  }

  function cancelLoudness() { cancelLoudnessFlag = true; }
  function measuredCount() { return Object.keys(measuredMap).length; }
  function isAnalyzingLoudness() { return analyzingLoudness; }

  /** Average gain of the songs that have one: what a song without values gets, so it does not stick out. */
  function typicalDb() {
    var sum = 0, n = 0;
    tracks.forEach(function (t) {
      var v = typeof t.rgTrack === 'number' ? t.rgTrack : measuredGainOf(t);
      if (v !== null) { sum += v; n++; }
    });
    return n ? Math.max(-12, Math.min(0, sum / n)) : -1.3;
  }

  /** Album values only while the album plays in order; songs are only ever turned down, like on Android. */
  function levelOf(track, before) {
    if (!window.DSP.leveling || !track) return 1;
    var next = peekNextCb ? peekNextCb() : null;
    var inOrder = !window.Bridge.prefs.shuffle && (sameAlbum(before, track) || (next && next.id !== track.id && sameAlbum(track, next)));
    var own = typeof track.rgTrack === 'number' ? track.rgTrack : measuredGainOf(track);
    var album = typeof track.rgAlbum === 'number' ? track.rgAlbum : null;
    var db = inOrder ? (album !== null ? album : own) : (own !== null ? own : album);
    return Math.min(1, Math.pow(10, Math.max(-24, db !== null ? db : typicalDb()) / 20));
  }

  function setLevel(el, track, before) { el._track = track; el._before = before; el._level = levelOf(track, before); }

  /** Leveling was switched, or bit-perfect took over: the playing song moves to its level at once. */
  function relevel() {
    if (!audioEl || !audioEl._track) return;
    setLevel(audioEl, audioEl._track, audioEl._before);
    if (!fading) setGain(audioEl, 1);
  }

  /** {@code g} is the share of a fade; the song's own level comes on top. */
  function setGain(el, g) {
    var node = window.DSP.elementGain ? window.DSP.elementGain(el) : null;
    if (el && el._level) g *= el._level;
    if (node) { node.gain.cancelScheduledValues(0); node.gain.value = g; }
    else if (el) el.volume = Math.max(0, Math.min(1, g * volumePref()));
  }

  /** Equal-power ramp of one element's gain over {@code secs} (Web Audio), or its volume when there is none. */
  function ramp(el, from, to, secs) {
    var node = window.DSP.elementGain ? window.DSP.elementGain(el) : null;
    var steps = 24, curve = new Float32Array(steps), level = el._level || 1;
    for (var i = 0; i < steps; i++) {
      var x = i / (steps - 1);
      curve[i] = level * (to > from ? Math.sin(x * Math.PI / 2) : Math.cos(x * Math.PI / 2));
    }
    if (node && window.DSP.context) {
      node.gain.cancelScheduledValues(0);
      try { node.gain.setValueCurveAtTime(curve, window.DSP.context.currentTime, Math.max(0.05, secs)); } catch (_) { node.gain.value = to * level; }
      return;
    }
    var t0 = performance.now(), base = volumePref();
    (function step() {
      var x = Math.min(1, (performance.now() - t0) / (secs * 1000));
      var g = to > from ? Math.sin(x * Math.PI / 2) : Math.cos(x * Math.PI / 2);
      el.volume = Math.max(0, Math.min(1, g * base * level));
      if (x < 1) setTimeout(step, 30);   // not in frames: a window out of sight has none
    })();
  }

  function startWatch() {
    if (!watchTimer) watch();
  }

  function stopWatch() { clearTimeout(watchTimer); watchTimer = 0; }

  /** Loads the next song a little before it is needed, then starts it at the right moment. */
  function watch() {
    clearTimeout(watchTimer);
    if (!audioEl || audioEl.paused) { watchTimer = 0; return; }
    // B1B8: exact only near the end of the song, once a second before that
    var togo = (songEnd() - audioEl.currentTime) / rate;
    if (loopActive()) {
      if (audioEl.currentTime >= loop.b) audioEl.currentTime = loop.a;
      watchTimer = setTimeout(watch, Math.max(10, Math.min(1000, (loop.b - audioEl.currentTime) / rate * 1000)));
      return;
    }
    watchTimer = setTimeout(watch, togo > fadeSeconds() + 10 ? 1000 : 40);
    watchSong();
  }

  function watchSong() {
    var dur = audioEl.duration;
    if (!isFinite(dur) || dur <= 0) return;
    learnQuiet(currentTrackRef);
    var trimmed = quietOf(currentTrackRef).end > 0;
    var left = (songEnd() - audioEl.currentTime) / rate;   // real seconds, not song seconds
    var fade = fadeSeconds();
    if (goOn(dur, left, fade) || !trimmed || left > 0.05) return;
    endEarly();
  }

  /** Opens the next song in time and starts it at the right moment; true once it plays. */
  function goOn(dur, left, fade) {
    if (!gaplessOn() && fade <= 0) return false;
    var next = peekNextCb ? peekNextCb() : null;
    if (!next || next.source !== 'local') { dropPrepared(); return false; }
    if (prepared && prepared.track.id !== next.id) dropPrepared();
    if (!prepared && left <= fade + 8 && next.id !== unplayable) prepare(next);
    if (!prepared || !prepared.ready) return false;
    var useFade = fade > 0 && dur > fade * 3 && !(window.Bridge.prefs.crossfadeKeepAlbum !== false && sameAlbum(currentOf(), next));
    if (useFade ? left > fade : !gaplessOn() || left > 0.05) return false;
    handOver(useFade);
    return true;
  }

  var currentTrackRef = null;
  function currentOf() { return currentTrackRef; }

  function prepare(track) {
    var el = spareEl === audioEl ? null : spareEl;
    if (!el) return;
    prepared = { track: track, el: el, ready: false };
    window.DSP.attachAudio(el);
    setLevel(el, track, currentOf());
    setGain(el, 0);
    el.src = urlFor(track);
    el.volume = Math.max(0, Math.min(1, volumePref()));
    el.preload = 'auto';
    var mine = prepared, begin = quietOf(track).start / 1000;
    if (begin) el.addEventListener('loadedmetadata', function () { if (prepared === mine) el.currentTime = begin; }, { once: true });
    learnQuiet(track);
    el.addEventListener('canplaythrough', function ok() {
      el.removeEventListener('canplaythrough', ok);
      if (prepared === mine) mine.ready = true;
    });
    el.load();
  }

  function dropPrepared() {
    if (!prepared) return;
    var el = prepared.el;
    prepared = null;
    if (el && el !== audioEl) { el.pause(); el.removeAttribute('src'); el.load(); }
  }

  /** The spare element becomes the playing one; the player is told the next song has begun. */
  function handOver(fade) {
    var p = prepared;
    if (!p) return;
    prepared = null;
    var old = audioEl, secs = fadeSeconds(), over = quietOf(currentTrackRef).end / 1000;
    audioEl = p.el;
    spareEl = old;
    var left = isFinite(old.duration) ? Math.max(0.05, ((over || old.duration) - old.currentTime) / rate) : secs;
    if (fade) {
      setGain(audioEl, 0);
      ramp(audioEl, 0, 1, left);
      ramp(old, 1, 0, left);
      fading = { el: old, end: performance.now() + left * 1000 };
      setTimeout(function () { if (fading && fading.el === old) finishFade(); }, left * 1000 + 80);
    } else {
      setGain(audioEl, 1);
      old.pause();
    }
    audioEl.play().catch(function () {});
    handedOver = p.track.id;
    currentTrackRef = p.track;
    if (onAdvanceCb) onAdvanceCb(p.track); else if (onEndedCb) onEndedCb();
  }

  function finishFade() {
    if (!fading) return;
    var el = fading.el;
    fading = null;
    if (el && el !== audioEl) { el.pause(); el.removeAttribute('src'); el.load(); setGain(el, 1); }
    if (audioEl) setGain(audioEl, 1);
  }

  /**
   * B1D7: songs that go with a song: the same artist or genre, better still from the same years. At most six songs of
   * one artist while there are others. Same rules as SimilarSongs on Android.
   */
  function similar(seed, skip, count) {
    var used = new Set([seed.id].concat((skip || []).map(function (t) { return t.id; })));
    var found = [];
    tracks.forEach(function (t) {
      var s = used.has(t.id) ? 0 : likeness(seed, t);
      if (s > 0) found.push({ t: t, s: s + Math.random() * 2 });
    });
    found.sort(function (a, b) { return b.s - a.s; });
    var out = [], rest = [], perArtist = {};
    found.forEach(function (f) {
      var who = 'a:' + firstArtist(f.t).toLowerCase();
      perArtist[who] = (perArtist[who] || 0) + 1;
      (perArtist[who] <= 6 && out.length < count ? out : rest).push(f.t);
    });
    return out.concat(rest.slice(0, count - out.length));
  }

  function firstArtist(t) { return knownArtist(t.artist).split(/[,&]/)[0].trim(); }
  function genresOf(t) {
    return String(t.genre || '').toLowerCase().split(/[;,/|]/).map(function (g) { return g.trim(); })
      .filter(function (g) { return g && !/^(other|unknown|기타|その他)$/.test(g); });
  }

  /** 0 when neither artist nor genre fits: the year alone says little. */
  function likeness(a, b) {
    var who = firstArtist(a).toLowerCase(), other = genresOf(b);
    var s = (who && who === firstArtist(b).toLowerCase() ? 3 : 0) + (genresOf(a).some(function (g) { return other.indexOf(g) >= 0; }) ? 3 : 0);
    if (s > 0 && a.year > 0 && b.year > 0) s += Math.max(0, 1.5 - Math.abs(a.year - b.year) / 5);
    return s;
  }

  /**
   * B1E6: songs of this PC that would suit a list: by its artists, or of the genres most of it has. None that is in it
   * already (also not under another file or service), two of an artist at most. Same rules as SimilarSongs on Android.
   */
  function fitting(list, count) {
    var have = new Set(), artists = new Set(), genres = {}, known = 0, byId = new Map(tracks.map(function (t) { return [t.id, t]; }));
    var nameOf = function (t) { return String(t.title || '').trim().toLowerCase() + '|' + firstArtist(t).toLowerCase(); };
    list.forEach(function (t) {
      have.add(t.id).add(nameOf(t));
      if (firstArtist(t)) artists.add(firstArtist(t).toLowerCase());
      var own = genresOf(byId.get(t.id) || t);
      if (own.length) known++;
      own.forEach(function (g) { genres[g] = (genres[g] || 0) + 1; });
    });
    var found = [];
    tracks.forEach(function (t) {
      if (have.has(t.id) || have.has(nameOf(t))) return;
      var share = Math.max.apply(null, [0].concat(genresOf(t).map(function (g) { return (genres[g] || 0) / (known || 1); })));
      var s = (artists.has(firstArtist(t).toLowerCase()) ? 3 : 0) + (share >= 0.2 ? 3 * share : 0);
      if (s > 0) found.push({ t: t, s: s + Math.random() * 2 });
    });
    found.sort(function (a, b) { return b.s - a.s; });
    var out = [], perArtist = {};
    found.forEach(function (f) {
      var who = 'a:' + firstArtist(f.t).toLowerCase(), name = nameOf(f.t);
      if (out.length >= count || have.has(name) || (perArtist[who] || 0) >= 2) return;
      perArtist[who] = (perArtist[who] || 0) + 1;
      have.add(name);
      out.push(f.t);
    });
    return out;
  }

  /** What follows when the queue has run out: similar songs, or any others when there are none. */
  function songsAfter(last, queue) {
    var next = similar(last, queue, 25);
    if (next.length) return next;
    var heard = new Set([last.id].concat(queue.map(function (t) { return t.id; })));
    next = tracks.filter(function (t) { return !heard.has(t.id); });
    if (!next.length) next = tracks.filter(function (t) { return t.id !== last.id; });
    next = next.map(function (t) { return { t: t, s: Math.random() }; }).sort(function (a, b) { return a.s - b.s; });
    return next.slice(0, 25).map(function (x) { return x.t; });
  }

  function coversChanged() {
    window.Bridge.savePrefs();
    rebuildIndexes();
    window.Bridge.emit('local.updated');
  }

  function setCustomAlbumCover(album) {
    return window.Bridge.invoke('lib.pickImage').then(function (path) {
      if (!path) return false;
      return window.Bridge.invoke('lib.setCover', { key: album.coverKey, path: path }).then(function (file) {
        if (!file) { window.Bridge.toast(L('이 그림은 쓸 수 없어요')); return false; }
        pickedCovers()[album.coverKey] = { file: file, at: Date.now() };
        coversChanged();
        return true;
      });
    }).catch(function () { window.Bridge.toast(L('커버를 바꾸지 못했어요')); return false; });
  }

  function clearAlbumCover(album) {
    delete pickedCovers()[album.coverKey];
    window.Bridge.invoke('lib.clearCover', { key: album.coverKey }).catch(function () {});
    coversChanged();
  }

  /** The album covers of a backup, from a phone or a computer; its songs name the picture of their album. */
  function restoreCovers(songs, folder) {
    var jobs = [], done = {};
    (Array.isArray(songs) ? songs : []).forEach(function (s) {
      if (!s || !folder || !/^[0-9a-z_]{1,40}\.jpg$/.test(s.cover || '')) return;
      var own = find(s.title, s.artist, s.dur), album = own && albumOf(own);
      if (!album || done[album.coverKey]) return;
      done[album.coverKey] = true;
      var keep = function (file) { if (file) pickedCovers()[album.coverKey] = { file: file, at: Date.now() }; };
      if (/^[0-9a-f]{20}\.jpg$/.test(s.cover)) keep(s.cover);   // a computer's: already under its own name
      else jobs.push(window.Bridge.invoke('lib.setCover', { key: album.coverKey, path: folder + '/' + s.cover }).then(keep).catch(function () {}));
    });
    return Promise.all(jobs);
  }

  function search(query) {
    if (!String(query || '').trim()) return { tracks: [], albums: [], artists: [] };
    var want = window.searchText(query);
    return {
      tracks: want.pick(tracks, function (t) { return [t.title, t.artist, t.album]; }).slice(0, 30),
      albums: want.pick(albums, function (a) { return [a.title, a.artist]; }).slice(0, 16),
      artists: want.pick(artists, function (a) { return [a.name]; }).slice(0, 12)
    };
  }

  window.LocalMusic = {
    init: init,
    normalizeTrack: normalizeTrack,
    scan: scan,
    rebuildIndexes: rebuildIndexes,
    addDroppedTracks: addDroppedTracks,
    playTrack: playTrack,
    pause: pause,
    resume: resume,
    stop: stop,
    seek: seek,
    setVolume: setVolume,
    setRate: setRate,
    get rate() { return rate; },
    pressLoop: pressLoop,
    get loop() { return loopStarted() ? { a: loop.a * 1000, b: loop.b * 1000, on: loopActive() } : null; },
    setCustomAlbumCover: setCustomAlbumCover,
    search: search,
    relevel: relevel,
    quietOf: quietOf,
    quietBounds: quietBounds,
    analyzeLoudness: analyzeLoudness,
    cancelLoudness: cancelLoudness,
    measuredCount: measuredCount,
    isAnalyzingLoudness: isAnalyzingLoudness,
    get ready() { return readyPromise; },
    get tracks() { return tracks; },
    /** Songs with more than one file, also while the extra files are hidden. */
    get duplicates() { return duplicates; },
    find: find,
    placeOf: placeOf,
    unfinished: unfinished,
    forgetPlace: forgetPlace,
    similar: similar,
    fitting: fitting,
    songsAfter: songsAfter,
    knownArtist: knownArtist,
    albumOf: albumOf,
    clearAlbumCover: clearAlbumCover,
    restoreCovers: restoreCovers,
    albumOrder: albumOrder,
    get rawTracks() { return rawTracks; },
    get albums() { return albums; },
    get artists() { return artists; },
    get folders() { return folders; },
    get allFolders() { return allFolders; },
    get recentlyAddedAlbums() {
      return albums.slice().sort(function (a, b) { return (b.added || 0) - (a.added || 0) || a.title.localeCompare(b.title); });
    }
  };
})();
