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

  function ymOfTs(ts) {
    var d = new Date(Number(ts || 0));
    if (isNaN(d.getTime())) return '';
    return d.getFullYear() + '-' + String(d.getMonth() + 1).padStart(2, '0');
  }

  function quarterKeyOfTs(ts) {
    var d = new Date(Number(ts || 0));
    if (isNaN(d.getTime())) return '';
    var q = Math.floor(d.getMonth() / 3) + 1;
    return d.getFullYear() + '-Q' + q;
  }

  function yearOfTs(ts) {
    var d = new Date(Number(ts || 0));
    return isNaN(d.getTime()) ? '' : String(d.getFullYear());
  }

  function listQuarters(sourceFilter) {
    var set = new Set([quarterKeyOfTs(Date.now())]);
    events.forEach(function (ev) {
      if (sourceFilter && sourceFilter !== 'all' && (ev.source || 'local') !== sourceFilter) return;
      var qk = quarterKeyOfTs(ev.ts);
      if (qk) set.add(qk);
    });
    return Array.from(set).sort().reverse();
  }

  function listYears(sourceFilter) {
    var set = new Set([yearOfTs(Date.now())]);
    events.forEach(function (ev) {
      if (sourceFilter && sourceFilter !== 'all' && (ev.source || 'local') !== sourceFilter) return;
      var y = yearOfTs(ev.ts);
      if (y) set.add(y);
    });
    return Array.from(set).sort().reverse();
  }

  function aggregate(period, sourceFilter) {
    var cutoff = 0;
    var p = String(period || 'all');
    var targetQuarter = '';
    var targetYear = '';
    if (p === '7d') cutoff = Date.now() - 7 * 86400000;
    else if (p === '30d' || p === 'month') cutoff = Date.now() - 30 * 86400000;
    else if (p === 'quarter') targetQuarter = quarterKeyOfTs(Date.now());
    else if (p.indexOf('quarter:') === 0) targetQuarter = p.slice(8);
    else if (p === 'year' || p === 'yearend' || p === '365d') targetYear = yearOfTs(Date.now());
    else if (p.indexOf('year:') === 0) targetYear = p.slice(5);

    var trackMap = new Map();
    var artistMap = new Map();
    var albumMap = new Map();
    var monthlyPlays = [0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0];
    var totalMs = 0;
    var playCount = 0;

    events.forEach(function (ev) {
      if (cutoff && ev.ts < cutoff) return;
      if (targetQuarter && quarterKeyOfTs(ev.ts) !== targetQuarter) return;
      if (targetYear && yearOfTs(ev.ts) !== targetYear) return;
      if (sourceFilter && sourceFilter !== 'all' && (ev.source || 'local') !== sourceFilter) return;
      playCount++;
      totalMs += Math.min(600000, Number(ev.duration || 180000));
      var d = new Date(Number(ev.ts || 0));
      if (!isNaN(d.getTime())) monthlyPlays[d.getMonth()]++;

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

    var peakMonth = 0, peakPlays = 0;
    for (var mi = 0; mi < 12; mi++) {
      if (monthlyPlays[mi] > peakPlays) { peakPlays = monthlyPlays[mi]; peakMonth = mi + 1; }
    }

    var topTracks = Array.from(trackMap.values()).sort(function (a, b) { return b.count - a.count; }).slice(0, 20);
    var topArtists = Array.from(artistMap.values()).sort(function (a, b) { return b.count - a.count; }).slice(0, 15);
    var topAlbums = Array.from(albumMap.values()).sort(function (a, b) { return b.count - a.count; }).slice(0, 12);

    return {
      playCount: playCount,
      totalMs: totalMs,
      totalMinutes: Math.round(totalMs / 60000),
      uniqueTracks: trackMap.size,
      uniqueArtists: artistMap.size,
      monthlyPlays: monthlyPlays,
      peakMonth: peakMonth,
      topTracks: topTracks,
      topArtists: topArtists,
      topAlbums: topAlbums
    };
  }

  function seedForTest(arr) {
    events = Array.isArray(arr) ? arr.slice() : [];
  }

  window.Recap = {
    load: load,
    recordPlay: recordPlay,
    aggregate: aggregate,
    listQuarters: listQuarters,
    listYears: listYears,
    seedForTest: seedForTest
  };
})();
