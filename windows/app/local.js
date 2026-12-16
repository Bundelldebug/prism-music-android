/* ==========================================================================
   Prism PC Local Music Library & Streaming Player (local.js)
   - Instant cached load (lib.cached) + background scan (lib.scan)
   - Multi-disc album merging (Disc 1 / CD 2 / 디스크 3)
   - Album sorting + Custom album cover storage
   - Local loopback streaming (/audio/<id>) routed through Web Audio DSP
   ========================================================================== */
(function () {
  'use strict';

  var tracks = [];
  var albums = [];
  var artists = [];
  var audioEl = null;
  var onEndedCb = null;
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

  function stripDiscSuffix(album) {
    return String(album || '')
      .replace(/\s*[\(\[]?\s*(?:disc|disk|cd|디스크)\s*\d+\s*[\)\]]?$/i, '')
      .trim() || String(album || '알 수 없는 앨범');
  }

  function coverUrlFor(track) {
    if (track.customCover && track.customCoverFile) return 'https://covers.prism.local/' + encodeURIComponent(track.customCoverFile) + '?v=' + coverVer;
    if (track.hasArt) return 'https://art.prism.local/' + encodeURIComponent(track.rawId || track.id.replace(/^local:/, '')) + '.jpg?v=' + coverVer;
    return '';
  }

  function normalizeTrack(raw) {
    var t = {
      id: 'local:' + raw.id,
      rawId: raw.id,
      source: 'local',
      title: raw.title || '제목 없음',
      artist: raw.artist || '알 수 없는 아티스트',
      album: raw.album || '알 수 없는 앨범',
      albumArtist: raw.albumArtist || raw.artist || '알 수 없는 아티스트',
      trackNo: Number(raw.trackNo || 0),
      year: Number(raw.year || 0),
      genre: raw.genre || '',
      duration: Number(raw.duration || 0),
      added: Number(raw.added || 0),
      hasArt: !!raw.hasArt,
      art: '',
      ext: raw.ext || '',
      bits: Number(raw.bits || 16),
      sampleRate: Number(raw.sampleRate || 44100),
      bitrate: Number(raw.bitrate || 0),
      codec: raw.codec || raw.ext || '',
      lossless: !!raw.lossless
    };
    t.art = coverUrlFor(t);
    return t;
  }

  function rebuildIndexes() {
    var merge = window.Bridge.prefs.mergeDiscs !== false;
    var albumMap = new Map();
    var artistMap = new Map();

    tracks.forEach(function (t) {
      indexAlbum(merge, albumMap, t);

      indexArtist(artistMap, t);
    });

    albums = Array.from(albumMap.values());
    albums.forEach(function (album) {
      album.tracks.sort(function (a, b) {
        if (a.album !== b.album) return a.album.localeCompare(b.album);
        return (a.trackNo || 999) - (b.trackNo || 999) || a.title.localeCompare(b.title);
      });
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
        art: track.art,
        coverKey: 'album:' + albumTitle + '|' + track.albumArtist,
        tracks: []
      });
    }
    var album = albumMap.get(aKey);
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

  function init(callbacks) {
    onEndedCb = callbacks && callbacks.onEnded;
    onStateCb = callbacks && callbacks.onState;
    onAdvanceCb = callbacks && callbacks.onAdvance;
    peekNextCb = callbacks && callbacks.peekNext;
    audioEl = document.getElementById('local-audio');
    if (audioEl) {
      spareEl = audioEl.cloneNode(false);
      spareEl.id = 'local-audio-2';
      audioEl.parentNode.appendChild(spareEl);
      [audioEl, spareEl].forEach(wireElement);
    }

    // Instant cached load, then background scan
    return window.Bridge.invoke('lib.cached').then(function (result) {
      if (result && Array.isArray(result.tracks) && result.tracks.length) {
        tracks = result.tracks.map(normalizeTrack);
        rebuildIndexes();
        window.Bridge.emit('local.updated');
      }
      return scan(false);
    }).catch(function () { return []; });
  }

  function scan(force) {
    var folders = window.Bridge.prefs.localFolders || [];
    return window.Bridge.invoke('lib.scan', { folders: folders, rescan: !!force }).then(function (result) {
      if (result && Array.isArray(result.tracks)) {
        tracks = result.tracks.map(normalizeTrack);
        rebuildIndexes();
        window.Bridge.emit('local.updated');
      }
      return tracks;
    }).catch(function () { return tracks; });
  }

  function addDroppedTracks(rawList) {
    if (!Array.isArray(rawList) || !rawList.length) return [];
    var added = [];
    rawList.forEach(function (r) {
      var track = normalizeTrack(r);
      var index = tracks.findIndex(function (x) { return x.id === track.id; });
      if (index >= 0) tracks[index] = track;
      else tracks.unshift(track);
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
    currentTrackRef = track;
    window.DSP.attachAudio(audioEl);
    setGain(audioEl, 1);
    pendingSeekSec = (seekMs && Number(seekMs) > 800) ? (Number(seekMs) / 1000) : 0;
    var token = (window.Bridge.info && window.Bridge.info.token) ? ('?t=' + encodeURIComponent(window.Bridge.info.token)) : '';
    var url = track.shareUrl || (window.Bridge.mediaBase() + '/audio/' + encodeURIComponent(track.rawId || track.id.replace(/^local:/, '')) + token);
    audioEl.src = url;
    audioEl.volume = Math.max(0, Math.min(1, Number(window.Bridge.prefs.volume || 0.85)));
    audioEl.play().catch(function (e) {
      window.Bridge.toast('재생 실패: ' + (e.message || '오디오 오류'));
    });
  }

  function pause() { finishFade(); if (audioEl) audioEl.pause(); }
  function resume() { if (audioEl) { window.DSP.attachAudio(audioEl); audioEl.play().catch(function () {}); } }
  function stop() { finishFade(); dropPrepared(); handedOver = ''; if (audioEl) { audioEl.pause(); audioEl.removeAttribute('src'); audioEl.load(); } }
  function seek(ms) {
    finishFade();
    if (audioEl && isFinite(audioEl.duration)) audioEl.currentTime = Math.max(0, Math.min(audioEl.duration, ms / 1000));
    if (prepared && prepared.el) prepared.el.currentTime = 0;
  }
  function setVolume(v) {
    v = Math.max(0, Math.min(1, v));
    [audioEl, spareEl].forEach(function (el) { if (el) el.volume = v; });
  }

  // ------------------------------------------------------------------ B1B4: gapless + crossfade
  function wireElement(el) {
    el.addEventListener('timeupdate', function () { if (el === audioEl) emitState(); });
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
      if (prepared && prepared.ready && gaplessOn()) { handOver(false); return; }
      if (onEndedCb) onEndedCb();
    });
    el.addEventListener('error', function () { if (prepared && el === prepared.el) dropPrepared(); });
  }

  function gaplessOn() { return window.Bridge.prefs.gapless !== false; }
  function fadeSeconds() { return Math.max(0, Math.min(12, Number(window.Bridge.prefs.crossfade || 0))); }
  function sameAlbum(a, b) { return !!a && !!b && a.album === b.album && a.albumArtist === b.albumArtist; }

  function urlFor(track) {
    var token = (window.Bridge.info && window.Bridge.info.token) ? ('?t=' + encodeURIComponent(window.Bridge.info.token)) : '';
    return track.shareUrl || (window.Bridge.mediaBase() + '/audio/' + encodeURIComponent(track.rawId || track.id.replace(/^local:/, '')) + token);
  }

  function setGain(el, g) {
    var node = window.DSP.elementGain ? window.DSP.elementGain(el) : null;
    if (node) { node.gain.cancelScheduledValues(0); node.gain.value = g; }
    else if (el) el.volume = Math.max(0, Math.min(1, g * Number(window.Bridge.prefs.volume || 0.85)));
  }

  /** Equal-power ramp of one element's gain over {@code secs} (Web Audio), or its volume when there is none. */
  function ramp(el, from, to, secs) {
    var node = window.DSP.elementGain ? window.DSP.elementGain(el) : null;
    var steps = 24, curve = new Float32Array(steps);
    for (var i = 0; i < steps; i++) {
      var x = i / (steps - 1);
      curve[i] = to > from ? Math.sin(x * Math.PI / 2) : Math.cos(x * Math.PI / 2);
    }
    if (node && window.DSP.context) {
      node.gain.cancelScheduledValues(0);
      try { node.gain.setValueCurveAtTime(curve, window.DSP.context.currentTime, Math.max(0.05, secs)); } catch (_) { node.gain.value = to; }
      return;
    }
    var t0 = performance.now(), base = Number(window.Bridge.prefs.volume || 0.85);
    (function step() {
      var x = Math.min(1, (performance.now() - t0) / (secs * 1000));
      var g = to > from ? Math.sin(x * Math.PI / 2) : Math.cos(x * Math.PI / 2);
      el.volume = Math.max(0, Math.min(1, g * base));
      if (x < 1) requestAnimationFrame(step);
    })();
  }

  function startWatch() {
    if (watchTimer) return;
    watchTimer = setInterval(watch, 40);
  }

  function stopWatch() { if (watchTimer) { clearInterval(watchTimer); watchTimer = 0; } }

  /** Loads the next song a little before it is needed, then starts it at the right moment. */
  function watch() {
    if (!audioEl || audioEl.paused) { stopWatch(); return; }
    var dur = audioEl.duration;
    if (!isFinite(dur) || dur <= 0) return;
    var left = dur - audioEl.currentTime;
    var fade = fadeSeconds();
    if (!gaplessOn() && fade <= 0) return;
    var next = peekNextCb ? peekNextCb() : null;
    if (!next || next.source !== 'local') { dropPrepared(); return; }
    if (prepared && prepared.track.id !== next.id) dropPrepared();
    if (!prepared && left <= fade + 8) prepare(next);
    if (!prepared || !prepared.ready) return;
    var useFade = fade > 0 && dur > fade * 3 && !(window.Bridge.prefs.crossfadeKeepAlbum !== false && sameAlbum(currentOf(), next));
    if (useFade && left <= fade) handOver(true);
    else if (!useFade && gaplessOn() && left <= 0.05) handOver(false);
  }

  var currentTrackRef = null;
  function currentOf() { return currentTrackRef; }

  function prepare(track) {
    var el = spareEl === audioEl ? null : spareEl;
    if (!el) return;
    prepared = { track: track, el: el, ready: false };
    window.DSP.attachAudio(el);
    setGain(el, 0);
    el.src = urlFor(track);
    el.volume = Math.max(0, Math.min(1, Number(window.Bridge.prefs.volume || 0.85)));
    el.preload = 'auto';
    var mine = prepared;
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
    var old = audioEl, secs = fadeSeconds();
    audioEl = p.el;
    spareEl = old;
    var left = isFinite(old.duration) ? Math.max(0.05, old.duration - old.currentTime) : secs;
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

  function setCustomAlbumCover(album) {
    return window.Bridge.invoke('lib.pickImage').then(function (imgPath) {
      if (!imgPath) return false;
      return window.Bridge.invoke('lib.setCover', { key: album.coverKey, path: imgPath }).then(function (ok) {
        if (ok) {
          coverVer = Date.now();
          var token = (window.Bridge.info && window.Bridge.info.token) ? ('&t=' + encodeURIComponent(window.Bridge.info.token)) : '';
          var url = window.Bridge.mediaBase() + '/cover/' + encodeURIComponent(album.coverKey) + '?v=' + coverVer + token;
          album.art = url;
          album.tracks.forEach(function (t) { t.customCover = true; t.art = url; });
          window.Bridge.emit('local.updated');
          window.Bridge.toast('앨범 커버를 변경했어요');
        }
        return ok;
      });
    });
  }

  function search(query) {
    var q = String(query || '').trim().toLowerCase();
    if (!q) return { tracks: [], albums: [], artists: [] };
    return {
      tracks: tracks.filter(function (track) {
        return track.title.toLowerCase().indexOf(q) >= 0 || track.artist.toLowerCase().indexOf(q) >= 0 || track.album.toLowerCase().indexOf(q) >= 0;
      }).slice(0, 30),
      albums: albums.filter(function (a) {
        return a.title.toLowerCase().indexOf(q) >= 0 || a.artist.toLowerCase().indexOf(q) >= 0;
      }).slice(0, 16),
      artists: artists.filter(function (a) {
        return a.name.toLowerCase().indexOf(q) >= 0;
      }).slice(0, 12)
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
    setCustomAlbumCover: setCustomAlbumCover,
    search: search,
    get tracks() { return tracks; },
    get albums() { return albums; },
    get artists() { return artists; },
    get recentlyAddedAlbums() {
      return albums.slice().sort(function (a, b) { return (b.added || 0) - (a.added || 0) || a.title.localeCompare(b.title); });
    }
  };
})();
