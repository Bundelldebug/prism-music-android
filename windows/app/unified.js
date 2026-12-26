/* ==========================================================================
   Prism PC Cross-Platform Unified Playlists (unified.js)
   Exact circular platform icon badges matching Prism Android 98_unified_playlist_detail.png
   ========================================================================== */
(function () {
  'use strict';

  var playlists = [];

  /** What stands for the playlist: the picked cover, else the first song's. Worked out when asked and never saved. */
  function withArt(playlist) {
    if (!Object.getOwnPropertyDescriptor(playlist, 'art') || playlist.propertyIsEnumerable('art')) {
      Object.defineProperty(playlist, 'art', { configurable: true, enumerable: false, get: function () { return coverUrl(this) || (this.tracks && this.tracks[0] && this.tracks[0].art) || ''; } });
    }
    return playlist;
  }

  function coverKey(playlist) { return 'unified:' + playlist.id; }

  function coverUrl(playlist) {
    if (!playlist.coverAt) return '';
    var token = window.Bridge.info && window.Bridge.info.token;
    return window.Bridge.mediaBase() + '/cover/' + encodeURIComponent(coverKey(playlist)) + '?v=' + playlist.coverAt + (token ? '&t=' + encodeURIComponent(token) : '');
  }

  /** B1D3: a picture of your own as the cover. Resolves to whether it changed. */
  function pickCover(id) {
    return window.Bridge.invoke('lib.pickImage').then(function (file) {
      var playlist = get(id);
      if (!file || !playlist) return false;
      return window.Bridge.invoke('lib.setCover', { key: coverKey(playlist), path: file }).then(function (ok) {
        if (!ok) { window.Bridge.toast(L('이 그림은 쓸 수 없어요')); return false; }
        playlist.coverAt = Date.now();
        save();
        return true;
      });
    }).catch(function () { window.Bridge.toast(L('커버를 바꾸지 못했어요')); return false; });
  }

  function clearCover(id) {
    var playlist = get(id);
    if (!playlist || !playlist.coverAt) return;
    delete playlist.coverAt;
    window.Bridge.invoke('lib.clearCover', { key: coverKey(playlist) }).catch(function () {});
    save();
  }

  // a song keeps the address of its cover from when it was added: the library may have another one by now
  window.Bridge.on('local.updated', refreshArt);
  function refreshArt() {
    var art = new Map(window.LocalMusic.tracks.map(function (t) { return [t.id, t.art]; }));
    playlists.forEach(function (p) { p.tracks.forEach(function (t) { if (art.has(t.id)) t.art = art.get(t.id); }); });
  }

  function load() {
    return window.Bridge.invoke('store.read', { name: 'unified_playlists', fallback: '[]' }).then(function (raw) {
      try {
        var list = JSON.parse(raw || '[]');
        if (Array.isArray(list)) playlists = list.filter(Boolean).map(withArt);
        refreshArt();
        playlists.forEach(function (p) { if (p && Array.isArray(p.tracks)) p.tracks.forEach(identify); });
      } catch (_) { playlists = []; }
      window.Bridge.emit('unified.updated');
      return playlists;
    }).catch(function () { return playlists; });
  }

  function save() {
    window.Bridge.emit('unified.updated');
    return window.Bridge.invoke('store.write', {
      name: 'unified_playlists',
      data: JSON.stringify(playlists)
    }).catch(function () {});
  }

  function create(name, desc) {
    var pl = {
      id: 'unified_' + Date.now() + '_' + Math.random().toString(36).slice(2, 6),
      name: String(name || L('새 공용 플레이리스트')).trim(),
      desc: String(desc || '').trim(),
      createdAt: Date.now(),
      tracks: []
    };
    playlists.unshift(withArt(pl));
    save();
    return pl;
  }

  function get(id) { return playlists.find(function (p) { return p.id === id; }) || null; }

  function rename(id, name, desc) {
    var playlist = get(id);
    if (!playlist) return false;
    playlist.name = String(name || playlist.name).trim();
    if (desc !== undefined) playlist.desc = String(desc).trim();
    save();
    return true;
  }

  function remove(id) {
    var index = playlists.findIndex(function (p) { return p.id === id; });
    if (index < 0) return false;
    var gone = playlists.splice(index, 1)[0];
    save();
    // B1D8: its cover goes once the playlist can't be taken back any more
    if (gone.coverAt) setTimeout(function () { if (!get(id)) window.Bridge.invoke('lib.clearCover', { key: coverKey(gone) }).catch(function () {}); }, 15000);
    return true;
  }

  function addTrack(id, track) {
    var playlist = get(id);
    if (!playlist || !track) return false;
    if (playlist.tracks.some(function (t) { return t.id === track.id; })) {
      window.Bridge.toast(L('이미 플레이리스트에 있는 곡이에요'));
      return false;
    }
    playlist.tracks.push(toEntry(track));
    save();
    window.Bridge.toast('"' + playlist.name + L('"에 추가했어요'));
    return true;
  }

  /** Adds several songs with one write; songs already in the list are skipped. Returns how many were added. */
  function addTracks(id, tracks, quiet) {
    var playlist = get(id);
    if (!playlist) return 0;
    var have = new Set(playlist.tracks.map(function (t) { return t.id; }));
    var fresh = tracks.filter(function (t) { return t && t.id && !have.has(t.id) && have.add(t.id); });
    if (fresh.length) {
      playlist.tracks.push.apply(playlist.tracks, fresh.map(toEntry));
      save();
    }
    if (!quiet) window.Bridge.toast(fresh.length ? '"' + playlist.name + L('"에 ') + Ln(fresh.length, L('곡을 추가했어요')) : L('이미 플레이리스트에 있는 곡이에요'));
    return fresh.length;
  }

  /** Songs of a playlist file are known by address only: gives them the ids the players look for. */
  function identify(track) {
    if (!track || track.rawId || !/^(spotify|ytm|tidal)$/.test(track.source)) return track;
    var raw = String(track.uri || track.id || '').replace(/^(spotify|sp|ytm|tidal):((track|video):)?/, '');
    if (!raw || raw.indexOf(':') >= 0) return track;   // episodes and Spotify's own local files
    track.rawId = raw;
    track.id = (track.source === 'spotify' ? 'sp:' : track.source + ':') + raw;
    if (track.source === 'spotify') track.uri = 'spotify:track:' + raw;
    return track;
  }

  function toEntry(track) {
    return {
      id: track.id,
      rawId: track.rawId || '',
      uri: track.uri || '',
      source: track.source || 'local',
      title: track.title || '',
      artist: track.artist || '',
      artistId: track.artistId || '',
      album: track.album || '',
      albumId: track.albumId || '',
      art: track.art || '',
      duration: Number(track.duration || 0),
      codec: track.codec || '',
      bits: track.bits || 16,
      sampleRate: track.sampleRate || 44100,
      bitrate: track.bitrate || 0,
      lossless: !!track.lossless
    };
  }

  function removeTrack(id, index) {
    var playlist = get(id);
    if (!playlist || index < 0 || index >= playlist.tracks.length) return false;
    playlist.tracks.splice(index, 1);
    save();
    return true;
  }

  /**
   * The songs that are in the list already: the same song, or the same title and artist with nearly the same
   * length (one song from two services). The first one stays. Same rule as UnifiedPlaylist.duplicates on Android.
   */
  function duplicates(playlist) {
    var ids = new Set(), kept = {};
    var plain = function (s) { return String(s || '').trim().replace(/\s+/g, ' ').toLowerCase(); };
    return playlist.tracks.filter(function (t) {
      var id = t.id || t.uri, twice = !!id && ids.has(id), ms = Number(t.duration || 0);
      if (id) ids.add(id);
      var name = plain(t.title) + '\n' + plain(window.Transfer.firstArtist(t.artist));
      var lengths = kept[name] || (kept[name] = []);
      if (!twice && ms > 0 && plain(t.title)) twice = lengths.some(function (x) { return Math.abs(x - ms) <= 3000; });
      if (!twice && ms > 0) lengths.push(ms);
      return twice;
    });
  }

  /** Removes these songs with one write; returns what puts them back (false when the list was changed since). */
  function removeTracks(id, gone) {
    var playlist = get(id);
    if (!playlist) return null;
    var before = playlist.tracks.slice();
    var after = before.filter(function (t) { return gone.indexOf(t) < 0; });
    playlist.tracks = after.slice();
    save();
    return function () {
      var now = get(id);
      if (!now || now.tracks.length !== after.length || !now.tracks.every(function (t, i) { return t === after[i]; })) return false;
      now.tracks = before.slice();
      save();
      return true;
    };
  }

  /** B1C8: takes back remove(); a playlist that is there again stays as it is. */
  function putBack(playlist, at) {
    if (get(playlist.id)) return false;
    playlists.splice(Math.min(at, playlists.length), 0, playlist);
    save();
    return true;
  }

  /** B1C8: takes back removeTrack(); false when the playlist is gone by now. */
  function putTrackBack(id, index, track) {
    var playlist = get(id);
    if (!playlist) return false;
    playlist.tracks.splice(Math.min(index, playlist.tracks.length), 0, track);
    save();
    return true;
  }

  function moveTrack(id, fromIdx, toIdx) {
    var playlist = get(id);
    if (!playlist || fromIdx < 0 || fromIdx >= playlist.tracks.length || toIdx < 0 || toIdx >= playlist.tracks.length) return false;
    var item = playlist.tracks.splice(fromIdx, 1)[0];
    playlist.tracks.splice(toIdx, 0, item);
    save();
    return true;
  }

  /** B1C7: adds the shared playlists of a backup made here or on a phone; ones that are here already stay as they are. */
  function mergeBackup(data) {
    var list = Array.isArray(data) ? data : (data && data.playlists) || [];
    list.forEach(function (p) {
      if (!p || !p.id) return;
      var here = get(p.id);
      if (here) { if (p.coverAt) here.coverAt = Date.now(); return; }   // its picture came with the backup
      playlists.push(withArt({
        coverAt: p.coverAt || undefined, id: p.id, name: p.name || L('공용 플레이리스트'), desc: p.desc || '', createdAt: p.createdAt || Date.now(),
        tracks: (Array.isArray(p.tracks) ? p.tracks : []).map(fromBackup).filter(Boolean)
      }));
    });
    return save();
  }

  function fromBackup(t) {
    if (!t || !(t.id || t.uri)) return null;
    var song = Object.assign({}, t, { title: t.title || t.name || '', duration: Number(t.duration || t.durationMs || 0) });
    if (/^(spotify|ytm|tidal)$/.test(song.source)) return toEntry(identify(song));
    song.source = 'local';
    if (window.LocalMusic.tracks.some(function (x) { return x.id === song.id; })) return toEntry(song);
    var own = window.LocalMusic.find(song.title, song.artist, song.duration);
    // a phone's address means nothing here
    return own ? toEntry(own) : /^content:/.test(song.uri || '') ? null : toEntry(song);
  }

  /** track: one song or a list of songs. */
  function openAddSheet(track) {
    if (!track) return;
    var add = function (plId) { return Array.isArray(track) ? addTracks(plId, track) : addTrack(plId, track); };
    window.Glass.sheet(L('공용 플레이리스트에 추가'), function (body, close) {
      addCreateRow(add, body, close);

      var listWrap = document.createElement('div');
      listWrap.style.display = 'flex';
      listWrap.style.flexDirection = 'column';
      listWrap.style.gap = '6px';
      if (!playlists.length) {
        listWrap.innerHTML = L('<div style="font-size:13px;color:var(--fg-2);padding:8px 2px">위에서 새 공용 플레이리스트를 만들어 보세요.</div>');
      } else {
        playlists.forEach(function (playlist) {
          var row = document.createElement('button');
          row.className = 't-row';
          row.style.width = '100%';
          row.style.textAlign = 'left';
          row.innerHTML = '<div class="t-art">' + (playlist.art ? '<img src="' + window.Bridge.escapeHtml(playlist.art) + '">' : '<div class="m-art-ph">' + window.Icons.svg('unified') + '</div>') + '</div>'
            + '<div class="t-meta"><div class="t-title">' + window.Bridge.escapeHtml(playlist.name) + '</div>'
            + '<div class="t-sub">' + playlist.tracks.length + L('곡</div></div>');
          row.onclick = function () { add(playlist.id); close(); };
          listWrap.appendChild(row);
        });
      }
      body.appendChild(listWrap);
    });
  }

  function addCreateRow(add, body, close) {
    var createRow = document.createElement('div');
    createRow.style.display = 'flex';
    createRow.style.gap = '8px';
    createRow.style.marginBottom = '12px';
    var input = document.createElement('input');
    input.className = 'field-input';
    input.placeholder = L('새 공용 플레이리스트 이름');
    var addBtn = document.createElement('button');
    addBtn.className = 'btn btn-primary';
    addBtn.textContent = L('만들기');
    addBtn.onclick = function () {
      var nm = input.value.trim();
      if (!nm) return;
      var playlist = create(nm, '');
      add(playlist.id);
      close();
    };
    createRow.appendChild(input);
    createRow.appendChild(addBtn);
    body.appendChild(createRow);
  }

  // Exact circular colored platform icon badge (98_unified_playlist_detail.png)
  function badgeHtml(source) {
    if (source === 'spotify') return '<span class="src-dot src-spotify" title="Spotify">' + window.Icons.svg('spotify') + '</span>';
    if (source === 'ytm') return '<span class="src-dot src-ytm" title="YouTube Music">' + window.Icons.svg('ytm') + '</span>';
    if (source === 'tidal') return '<span class="src-dot src-tidal" title="TIDAL">' + window.Icons.svg('tidal') + '</span>';
    return L('<span class="src-dot src-local" title="기기 음악">') + window.Icons.svg('music') + '</span>';
  }

  // ------------------------------------------------------------------ B1C1: M3U / M3U8 import & export
  /** B1D9: the comma before the title, not one inside a quoted value (tvg-name="Rock, Pop"). */
  function commaAfterLength(s) {
    for (var i = 0, quoted = false; i < s.length; i++) {
      if (s[i] === '"') quoted = !quoted;
      else if (s[i] === ',' && !quoted) return i;
    }
    return s.indexOf(',');   // a quote that is never closed
  }

  function parseM3u(text) {
    var lines = String(text || '').replace(/^\uFEFF/, '').replace(/\r\n/g, '\n').replace(/\r/g, '\n').split('\n');
    var items = [], pendingArtist = '', pendingTitle = '', pendingDur = 0;
    for (var i = 0; i < lines.length; i++) {
      var line = lines[i].trim();
      if (!line) continue;
      if (line.indexOf('#EXTINF:') === 0) {
        var rest = line.slice(8);
        var comma = commaAfterLength(rest);
        if (comma >= 0) {
          var sec = parseFloat(rest.slice(0, comma));   // "215 tvg-id=…": some programs write more than the length
          pendingDur = isFinite(sec) && sec > 0 ? Math.round(sec * 1000) : 0;
          var meta = rest.slice(comma + 1).trim();
          var dash = meta.indexOf(' - ');
          if (dash > 0) { pendingArtist = meta.slice(0, dash).trim(); pendingTitle = meta.slice(dash + 3).trim(); }
          else { pendingArtist = ''; pendingTitle = meta; }
        }
        continue;
      }
      if (line.charAt(0) === '#') continue;
      items.push({ path: line, artist: window.LocalMusic.knownArtist(pendingArtist), title: pendingTitle || stemOf(line), duration: pendingDur });
      pendingArtist = ''; pendingTitle = ''; pendingDur = 0;
    }
    return items;
  }

  function decodeM3uPath(p) {
    var s = String(p || '').trim();
    if (/^file:\/\//i.test(s)) s = s.replace(/^file:\/\/(localhost(?=\/))?/i, '').replace(/^\/(?=[a-z]:)/i, '').replace(/^(?=[^\/])(?![a-z]:)/i, '//');   // file:///C:/…, file:///home/…, file://server/…
    if (s.indexOf('%') >= 0) {
      try { s = decodeURIComponent(s); } catch (_) {}
    }
    return s;
  }

  function stemOf(p) {
    var s = decodeM3uPath(p).replace(/\\/g, '/');
    var idx = s.lastIndexOf('/');
    var fn = idx >= 0 ? s.slice(idx + 1) : s;
    var dot = fn.lastIndexOf('.');
    return dot > 0 ? fn.slice(0, dot) : fn;
  }

  function normPath(p) {
    // lists next to the music say "../Album/song.mp3"
    return decodeM3uPath(p).replace(/\\/g, '/').normalize('NFC').toLowerCase().split('/').reduce(function (out, part) {
      if (part === '..' && out.length > 1) out.pop();
      else if (part !== '.') out.push(part);
      return out;
    }, []).join('/');
  }

  /** The file name fits; without an equal length the artist must not say it is someone else's song of that name. */
  function maybeSame(it, t, stem) {
    if (it.duration > 0 && t.duration > 0) return Math.abs(t.duration - it.duration) <= 3000;
    var want = it.artist.toLowerCase(), have = window.LocalMusic.knownArtist(t.artist).toLowerCase();
    return !want || !have || want.indexOf(have) >= 0 || have.indexOf(want) >= 0 || stem.indexOf(have) >= 0;
  }

  function importM3u() {
    return window.Bridge.invoke('playlist.pickM3u').then(function (picked) {
      if (!picked || !picked.text) return null;
      var items = parseM3u(picked.text);
      var allTracks = (window.LocalMusic && window.LocalMusic.tracks) || [];
      var byPath = new Map();
      allTracks.forEach(function (t) { if (t.path) byPath.set(normPath(t.path), t); });
      var matched = [], lost = [];
      var baseDir = String(picked.dir || '').replace(/\\/g, '/');
      items.forEach(function (it) {
        var norm = normPath(it.path);
        var hit = byPath.get(norm) || (baseDir && byPath.get(normPath(baseDir + '/' + it.path)));
        if (!hit && it.artist) {
          var la = it.artist.toLowerCase(), lt = it.title.toLowerCase();
          hit = allTracks.find(function (t) {
            return t.title.toLowerCase() === lt && window.LocalMusic.knownArtist(t.artist).toLowerCase() === la
              && (!it.duration || !t.duration || Math.abs(t.duration - it.duration) <= 3000);
          });
        }
        if (!hit && !it.artist && it.title) {
          var ltOnly = it.title.toLowerCase();
          hit = allTracks.find(function (t) {
            return t.title.toLowerCase() === ltOnly
              && (!it.duration || !t.duration || Math.abs(t.duration - it.duration) <= 3000);
          });
        }
        if (!hit) {
          var st = stemOf(it.path).toLowerCase();
          hit = allTracks.find(function (t) {
            var tn = t.title.toLowerCase();
            return st && (tn === st || st.endsWith(' - ' + tn)) && maybeSame(it, t, st);
          });
        }
        if (hit) matched.push(hit);
        else if (/^(spotify:|ytm:|tidal:)/.test(it.path)) {
          matched.push(identify({ id: it.path, uri: it.path, source: it.path.split(':')[0], title: it.title, artist: it.artist, duration: it.duration }));
        } else lost.push(it);
      });
      var missing = lost.length;
      var pl = create(picked.name || 'M3U', '');
      if (matched.length) addTracks(pl.id, matched, true);
      if (!missing) window.Bridge.toast(Ln(matched.length, L('곡을 가져왔어요')));
      else window.Glass.sheet(L('M3U/M3U8 가져오기'), function (body, close) {   // B1D9: which songs are not here
        window.Transfer.report(body, close, Ln(matched.length, L('곡을 가져왔어요')), lost);
      });
      return { playlist: pl, matched: matched.length, missing: missing };
    }).catch(function (e) {
      if (e && e.message) window.Bridge.toast(L('M3U 가져오기 실패: ') + e.message);
      return null;
    });
  }

  function exportM3u(id) {
    var pl = get(id);
    if (!pl) return Promise.resolve(false);
    return window.Bridge.invoke('lib.paths').catch(function () { return {}; }).then(function (paths) {
      var lines = ['#EXTM3U', '#PLAYLIST:' + String(pl.name || '').replace(/[\r\n]/g, ' ')];
      pl.tracks.forEach(function (t) {
        var sec = t.duration > 0 ? Math.round(t.duration / 1000) : -1;
        var by = window.LocalMusic.knownArtist(t.artist);
        var label = (by ? (by + ' - ') : '') + (t.title || '');
        lines.push('#EXTINF:' + sec + ',' + label.replace(/[\r\n]/g, ' '));
        var raw = t.rawId || String(t.id || '').replace(/^local:/, '');
        var target = (t.source === 'local' && paths && paths[raw]) ? paths[raw] : (t.path || t.uri || t.id);
        lines.push(target);
      });
      return window.Bridge.invoke('playlist.saveM3u', { name: pl.name, text: lines.join('\n') + '\n' }).then(function (r) {
        if (r && r.ok) window.Bridge.toast(L('M3U8 파일로 내보냈어요'));
        return !!(r && r.ok);
      });
    });
  }

  window.Unified = {
    load: load,
    create: create,
    get: get,
    rename: rename,
    remove: remove,
    addTrack: addTrack,
    addTracks: addTracks,
    mergeBackup: mergeBackup,
    removeTrack: removeTrack,
    putBack: putBack,
    duplicates: duplicates,
    removeTracks: removeTracks,
    pickCover: pickCover,
    clearCover: clearCover,
    putTrackBack: putTrackBack,
    identify: identify,
    moveTrack: moveTrack,
    openAddSheet: openAddSheet,
    importM3u: importM3u,
    exportM3u: exportM3u,
    badgeHtml: badgeHtml,
    get list() { return playlists; }
  };
})();
