/* ==========================================================================
   Prism PC Cross-Platform Unified Playlists (unified.js)
   Exact circular platform icon badges matching Prism Android 98_unified_playlist_detail.png
   ========================================================================== */
(function () {
  'use strict';

  var playlists = [];

  function load() {
    return window.Bridge.invoke('store.read', { name: 'unified_playlists', fallback: '[]' }).then(function (raw) {
      try {
        var list = JSON.parse(raw || '[]');
        if (Array.isArray(list)) playlists = list;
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
      name: String(name || '새 공용 플레이리스트').trim(),
      desc: String(desc || '').trim(),
      createdAt: Date.now(),
      tracks: []
    };
    playlists.unshift(pl);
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
    playlists.splice(index, 1);
    save();
    return true;
  }

  function addTrack(id, track) {
    var playlist = get(id);
    if (!playlist || !track) return false;
    if (playlist.tracks.some(function (t) { return t.id === track.id; })) {
      window.Bridge.toast('이미 플레이리스트에 있는 곡이에요');
      return false;
    }
    playlist.tracks.push(toEntry(track));
    save();
    window.Bridge.toast('"' + playlist.name + '"에 추가했어요');
    return true;
  }

  /** Adds several songs with one write; songs already in the list are skipped. Returns how many were added. */
  function addTracks(id, tracks) {
    var playlist = get(id);
    if (!playlist) return 0;
    var have = new Set(playlist.tracks.map(function (t) { return t.id; }));
    var fresh = tracks.filter(function (t) { return t && t.id && !have.has(t.id) && have.add(t.id); });
    if (fresh.length) {
      playlist.tracks.push.apply(playlist.tracks, fresh.map(toEntry));
      save();
    }
    window.Bridge.toast(fresh.length ? '"' + playlist.name + '"에 ' + fresh.length + '곡을 추가했어요' : '이미 플레이리스트에 있는 곡이에요');
    return fresh.length;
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

  function moveTrack(id, fromIdx, toIdx) {
    var playlist = get(id);
    if (!playlist || fromIdx < 0 || fromIdx >= playlist.tracks.length || toIdx < 0 || toIdx >= playlist.tracks.length) return false;
    var item = playlist.tracks.splice(fromIdx, 1)[0];
    playlist.tracks.splice(toIdx, 0, item);
    save();
    return true;
  }

  /** track: one song or a list of songs. */
  function openAddSheet(track) {
    if (!track) return;
    var add = function (plId) { return Array.isArray(track) ? addTracks(plId, track) : addTrack(plId, track); };
    window.Glass.sheet('공용 플레이리스트에 추가', function (body, close) {
      addCreateRow(add, body, close);

      var listWrap = document.createElement('div');
      listWrap.style.display = 'flex';
      listWrap.style.flexDirection = 'column';
      listWrap.style.gap = '6px';
      if (!playlists.length) {
        listWrap.innerHTML = '<div style="font-size:13px;color:var(--fg-2);padding:8px 2px">위에서 새 공용 플레이리스트를 만들어 보세요.</div>';
      } else {
        playlists.forEach(function (playlist) {
          var row = document.createElement('button');
          row.className = 't-row';
          row.style.width = '100%';
          row.style.textAlign = 'left';
          row.innerHTML = '<div class="t-art">' + (playlist.tracks[0] && playlist.tracks[0].art ? '<img src="' + window.Bridge.escapeHtml(playlist.tracks[0].art) + '">' : '<div class="m-art-ph">' + window.Icons.svg('unified') + '</div>') + '</div>'
            + '<div class="t-meta"><div class="t-title">' + window.Bridge.escapeHtml(playlist.name) + '</div>'
            + '<div class="t-sub">' + playlist.tracks.length + '곡</div></div>';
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
    input.placeholder = '새 공용 플레이리스트 이름';
    var addBtn = document.createElement('button');
    addBtn.className = 'btn btn-primary';
    addBtn.textContent = '만들기';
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
    return '<span class="src-dot src-local" title="기기 음악">' + window.Icons.svg('music') + '</span>';
  }

  window.Unified = {
    load: load,
    create: create,
    get: get,
    rename: rename,
    remove: remove,
    addTrack: addTrack,
    removeTrack: removeTrack,
    moveTrack: moveTrack,
    openAddSheet: openAddSheet,
    badgeHtml: badgeHtml,
    get list() { return playlists; }
  };
})();
