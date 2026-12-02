/* ==========================================================================
   Prism PC Listening Recap Tracker (recap.js)
   Tracks local + cross-platform listening history & aggregates Top Songs /
   Top Artists / Total Minutes across All Time (default), 30 Days, 7 Days.
   ========================================================================== */
(function () {
  'use strict';

  var events = [];

  function load() {
    return window.Bridge.invoke('store.read', { name: 'recap_history', fallback: '[]' }).then(function (raw) {
      try {
        var arr = JSON.parse(raw || '[]');
        if (Array.isArray(arr)) events = arr;
      } catch (_) { events = []; }
      return events;
    }).catch(function () { return events; });
  }

  function recordPlay(track) {
    if (!track || !track.title) return;
    events.push({
      ts: Date.now(),
      id: track.id,
      source: track.source || 'local',
      title: track.title,
      artist: track.artist || '',
      album: track.album || '',
      art: track.art || '',
      duration: Number(track.duration || 180000)
    });
    if (events.length > 4000) events = events.slice(events.length - 4000);
    window.Bridge.invoke('store.write', { name: 'recap_history', data: JSON.stringify(events) }).catch(function () {});
  }

  function aggregate(period, sourceFilter) {
    var cutoff = 0;
    if (period === '7d') cutoff = Date.now() - 7 * 86400000;
    else if (period === '30d' || period === 'month') cutoff = Date.now() - 30 * 86400000;
    else if (period === 'year' || period === '365d') cutoff = Date.now() - 365 * 86400000;

    var trackMap = new Map();
    var artistMap = new Map();
    var albumMap = new Map();
    var totalMs = 0;
    var playCount = 0;

    events.forEach(function (ev) {
      if (ev.ts < cutoff) return;
      if (sourceFilter && sourceFilter !== 'all' && (ev.source || 'local') !== sourceFilter) return;
      playCount++;
      totalMs += Math.min(600000, Number(ev.duration || 180000));

      var tk = (ev.title + '|' + ev.artist).toLowerCase();
      if (!trackMap.has(tk)) {
        trackMap.set(tk, { count: 0, track: ev });
      }
      trackMap.get(tk).count++;

      var ak = (ev.artist || '알 수 없는 아티스트').toLowerCase();
      if (!artistMap.has(ak)) {
        artistMap.set(ak, { name: ev.artist || '알 수 없는 아티스트', art: ev.art || '', count: 0 });
      }
      artistMap.get(ak).count++;

      if (ev.album) {
        var alk = ev.album.toLowerCase();
        if (!albumMap.has(alk)) {
          albumMap.set(alk, { title: ev.album, name: ev.album, artist: ev.artist || '', art: ev.art || '', count: 0 });
        }
        albumMap.get(alk).count++;
      }
    });

    var topTracks = Array.from(trackMap.values()).sort(function (a, b) { return b.count - a.count; }).slice(0, 20);
    var topArtists = Array.from(artistMap.values()).sort(function (a, b) { return b.count - a.count; }).slice(0, 12);
    var topAlbums = Array.from(albumMap.values()).sort(function (a, b) { return b.count - a.count; }).slice(0, 12);

    return {
      playCount: playCount,
      totalMs: totalMs,
      totalMinutes: Math.round(totalMs / 60000),
      topTracks: topTracks,
      topArtists: topArtists,
      topAlbums: topAlbums
    };
  }

  window.Recap = {
    load: load,
    recordPlay: recordPlay,
    aggregate: aggregate
  };
})();
