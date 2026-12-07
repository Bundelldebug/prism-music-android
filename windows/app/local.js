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
      var albumTitle = merge ? stripDiscSuffix(t.album) : t.album;
      var aKey = (albumTitle + '||' + t.albumArtist).toLowerCase();
      if (!albumMap.has(aKey)) {
        albumMap.set(aKey, {
          id: 'local_album:' + aKey,
          source: 'local',
          title: albumTitle,
          artist: t.albumArtist,
          year: t.year || 0,
          added: t.added || 0,
          art: t.art,
          coverKey: 'album:' + albumTitle + '|' + t.albumArtist,
          tracks: []
        });
      }
      var al = albumMap.get(aKey);
      al.tracks.push(t);
      if (!al.art && t.art) al.art = t.art;
      if (t.year > al.year) al.year = t.year;
      if (t.added > al.added) al.added = t.added;

      var arKey = t.artist.toLowerCase();
      if (!artistMap.has(arKey)) {
        artistMap.set(arKey, {
          id: 'local_artist:' + arKey,
          source: 'local',
          name: t.artist,
          art: t.art,
          tracks: [],
          albums: []
        });
      }
      var ar = artistMap.get(arKey);
      ar.tracks.push(t);
      if (!ar.art && t.art) ar.art = t.art;
    });

    albums = Array.from(albumMap.values());
    albums.forEach(function (al) {
      al.tracks.sort(function (a, b) {
        if (a.album !== b.album) return a.album.localeCompare(b.album);
        return (a.trackNo || 999) - (b.trackNo || 999) || a.title.localeCompare(b.title);
      });
      var ar = artistMap.get(al.artist.toLowerCase());
      if (ar) ar.albums.push(al);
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

  function init(callbacks) {
    onEndedCb = callbacks && callbacks.onEnded;
    onStateCb = callbacks && callbacks.onState;
    audioEl = document.getElementById('local-audio');
    if (audioEl) {
      audioEl.addEventListener('timeupdate', emitState);
      audioEl.addEventListener('play', emitState);
      audioEl.addEventListener('pause', emitState);
      audioEl.addEventListener('loadedmetadata', function () {
        if (pendingSeekSec > 0 && isFinite(audioEl.duration) && audioEl.duration > 0) {
          var target = Math.max(0, Math.min(audioEl.duration - 0.25, pendingSeekSec));
          pendingSeekSec = 0;
          try { audioEl.currentTime = target; } catch (_) {}
        }
        emitState();
      });
      audioEl.addEventListener('ended', function () {
        if (onEndedCb) onEndedCb();
      });
    }

    // Instant cached load, then background scan
    return window.Bridge.invoke('lib.cached').then(function (res) {
      if (res && Array.isArray(res.tracks) && res.tracks.length) {
        tracks = res.tracks.map(normalizeTrack);
        rebuildIndexes();
        window.Bridge.emit('local.updated');
      }
      return scan(false);
    }).catch(function () { return []; });
  }

  function scan(force) {
    var folders = window.Bridge.prefs.localFolders || [];
    return window.Bridge.invoke('lib.scan', { folders: folders, rescan: !!force }).then(function (res) {
      if (res && Array.isArray(res.tracks)) {
        tracks = res.tracks.map(normalizeTrack);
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
      var nt = normalizeTrack(r);
      var idx = tracks.findIndex(function (x) { return x.id === nt.id; });
      if (idx >= 0) tracks[idx] = nt;
      else tracks.unshift(nt);
      added.push(nt);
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
    window.DSP.attachAudio(audioEl);
    pendingSeekSec = (seekMs && Number(seekMs) > 800) ? (Number(seekMs) / 1000) : 0;
    var tok = (window.Bridge.info && window.Bridge.info.token) ? ('?t=' + encodeURIComponent(window.Bridge.info.token)) : '';
    var url = track.shareUrl || (window.Bridge.mediaBase() + '/audio/' + encodeURIComponent(track.rawId || track.id.replace(/^local:/, '')) + tok);
    audioEl.src = url;
    audioEl.volume = Math.max(0, Math.min(1, Number(window.Bridge.prefs.volume || 0.85)));
    audioEl.play().catch(function (e) {
      window.Bridge.toast('재생 실패: ' + (e.message || '오디오 오류'));
    });
  }

  function pause() { if (audioEl) audioEl.pause(); }
  function resume() { if (audioEl) { window.DSP.attachAudio(audioEl); audioEl.play().catch(function () {}); } }
  function stop() { if (audioEl) { audioEl.pause(); audioEl.removeAttribute('src'); audioEl.load(); } }
  function seek(ms) { if (audioEl && isFinite(audioEl.duration)) audioEl.currentTime = Math.max(0, Math.min(audioEl.duration, ms / 1000)); }
  function setVolume(v) { if (audioEl) audioEl.volume = Math.max(0, Math.min(1, v)); }

  function setCustomAlbumCover(album) {
    return window.Bridge.invoke('lib.pickImage').then(function (imgPath) {
      if (!imgPath) return false;
      return window.Bridge.invoke('lib.setCover', { key: album.coverKey, path: imgPath }).then(function (ok) {
        if (ok) {
          coverVer = Date.now();
          var tok = (window.Bridge.info && window.Bridge.info.token) ? ('&t=' + encodeURIComponent(window.Bridge.info.token)) : '';
          var url = window.Bridge.mediaBase() + '/cover/' + encodeURIComponent(album.coverKey) + '?v=' + coverVer + tok;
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
      tracks: tracks.filter(function (t) {
        return t.title.toLowerCase().indexOf(q) >= 0 || t.artist.toLowerCase().indexOf(q) >= 0 || t.album.toLowerCase().indexOf(q) >= 0;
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
