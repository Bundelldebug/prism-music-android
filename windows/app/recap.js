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

  // B1A1: Wrapped-style story — hour of day, weekday, streak, new artists, then a poster.
  function storyStats(period, src) {
    var d = aggregate(period, src);
    var hours = new Array(24).fill(0), days = new Array(7).fill(0), daySet = {}, firstSeen = {};
    var cutoff = period === '7d' ? Date.now() - 7 * 86400000 : (period === '30d' ? Date.now() - 30 * 86400000 : 0);
    events.forEach(function (ev) {
      var ak = (ev.artist || '').toLowerCase();
      if (ak && !(ak in firstSeen)) firstSeen[ak] = ev.ts;
      if (cutoff && ev.ts < cutoff) return;
      if (src && src !== 'all' && (ev.source || 'local') !== src) return;
      var t = new Date(ev.ts);
      hours[t.getHours()]++; days[t.getDay()]++;
      daySet[t.getFullYear() + '-' + t.getMonth() + '-' + t.getDate()] = 1;
    });
    var peakH = hours.indexOf(Math.max.apply(null, hours)), peakD = days.indexOf(Math.max.apply(null, days));
    var streak = 0, best = 0, day = new Date(); day.setHours(12, 0, 0, 0);
    var keys = Object.keys(daySet).map(function (k) { var a = k.split('-'); return new Date(+a[0], +a[1], +a[2], 12).getTime(); }).sort();
    for (var i = 0; i < keys.length; i++) { streak = (i && keys[i] - keys[i - 1] < 90000000) ? streak + 1 : 1; best = Math.max(best, streak); }
    var newArtists = 0;
    if (cutoff) Object.keys(firstSeen).forEach(function (k) { if (firstSeen[k] >= cutoff) newArtists++; });
    d.peakHour = peakH; d.peakDay = peakD; d.bestStreak = best; d.newArtists = newArtists; d.activeDays = keys.length;
    return d;
  }

  function openStory(period, src, label) {
    var d = storyStats(period, src);
    if (!d.playCount) { window.Bridge.toast('아직 리캡을 만들 감상 기록이 없어요'); return; }
    var esc = window.Bridge.escapeHtml;
    var DAYS = ['일요일', '월요일', '화요일', '수요일', '목요일', '금요일', '토요일'];
    var hourTxt = function (h) { return h < 6 ? '새벽' : h < 12 ? '아침' : h < 18 ? '오후' : '밤'; };
    var topAr = d.topArtists[0], topTr = d.topTracks[0] && d.topTracks[0].track;
    var art = (topTr && topTr.art) || (topAr && topAr.art) || '';
    var slides = [
      { k: '이번 리캡', big: esc(label || '나의 리캡'), sub: '프리즘이 들려 준 당신의 음악 이야기' },
      { k: '들은 시간', big: (d.totalMinutes || 0).toLocaleString() + '분', sub: '총 ' + d.playCount + '번 재생 · ' + d.uniqueTracks + '곡' },
      topAr ? { k: '가장 많이 들은 아티스트', big: esc(topAr.name), sub: topAr.count + '번 재생', img: topAr.art, round: true } : null,
      topTr ? { k: '가장 많이 들은 노래', big: esc(topTr.title), sub: esc(topTr.artist || '') + ' · ' + d.topTracks[0].count + '번', img: topTr.art } : null,
      { k: '당신의 음악 시간', big: hourTxt(d.peakHour) + ' ' + d.peakHour + '시', sub: DAYS[d.peakDay] + '에 가장 많이 들었어요' },
      { k: '꾸준함', big: d.bestStreak + '일 연속', sub: d.activeDays + '일 동안 음악을 들었어요' + (d.newArtists ? ' · 새 아티스트 ' + d.newArtists + '명' : '') },
      { k: '나의 TOP 5', list: d.topTracks.slice(0, 5).map(function (x, i) { return (i + 1) + '. ' + esc(x.track.title) + ' <span>' + esc(x.track.artist || '') + '</span>'; }), poster: true }
    ].filter(Boolean);
    var ov = document.createElement('div');
    ov.className = 'rcp-story';
    ov.innerHTML = '<div class="rcp-story-bg"' + (art ? ' style="background-image:url(\'' + esc(art) + '\')"' : '') + '></div>'
      + '<div class="rcp-story-bars">' + slides.map(function () { return '<i><b></b></i>'; }).join('') + '</div>'
      + '<button class="rcp-story-x" title="닫기">✕</button><div class="rcp-story-card"></div>'
      + '<button class="rcp-story-nav is-prev"></button><button class="rcp-story-nav is-next"></button>';
    document.body.appendChild(ov);
    var idx = -1, timer = 0;
    function close() { clearTimeout(timer); document.removeEventListener('keydown', onKey); ov.classList.add('is-out'); setTimeout(function () { ov.remove(); }, 260); }
    function show(i) {
      if (i >= slides.length) { close(); return; }
      idx = Math.max(0, i);
      var sl = slides[idx], card = ov.querySelector('.rcp-story-card');
      card.innerHTML = '<div class="rcp-st-in">' + (sl.img ? '<img class="rcp-st-img' + (sl.round ? ' is-round' : '') + '" src="' + esc(sl.img) + '">' : '')
        + '<div class="rcp-st-k">' + sl.k + '</div>'
        + (sl.big ? '<div class="rcp-st-big">' + sl.big + '</div>' : '')
        + (sl.sub ? '<div class="rcp-st-sub">' + sl.sub + '</div>' : '')
        + (sl.list ? '<ol class="rcp-st-list">' + sl.list.map(function (x) { return '<li>' + x + '</li>'; }).join('') + '</ol>' : '')
        + (sl.poster ? '<button class="rcp-st-copy">결과 복사</button>' : '') + '</div>';
      var cp = card.querySelector('.rcp-st-copy');
      if (cp) cp.onclick = function (e) {
        e.stopPropagation();
        var txt = '프리즘 리캡 · ' + (label || '') + '\n' + d.totalMinutes + '분 · ' + d.playCount + '번 재생\n' + d.topTracks.slice(0, 5).map(function (x, i) { return (i + 1) + '. ' + x.track.title + ' - ' + (x.track.artist || ''); }).join('\n');
        navigator.clipboard.writeText(txt).then(function () { window.Bridge.toast('리캡을 복사했어요'); });
      };
      ov.querySelectorAll('.rcp-story-bars i').forEach(function (b, j) { b.className = j < idx ? 'is-done' : (j === idx ? 'is-on' : ''); });
      clearTimeout(timer);
      if (!sl.poster) timer = setTimeout(function () { show(idx + 1); }, 5200);
    }
    function onKey(e) { if (e.key === 'Escape') close(); else if (e.key === 'ArrowRight') show(idx + 1); else if (e.key === 'ArrowLeft') show(idx - 1); }
    document.addEventListener('keydown', onKey);
    ov.querySelector('.rcp-story-x').onclick = close;
    ov.querySelector('.is-prev').onclick = function () { show(idx - 1); };
    ov.querySelector('.is-next').onclick = function () { show(idx + 1); };
    show(0);
    return ov;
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
    storyStats: storyStats,
    openStory: openStory,
    seedForTest: seedForTest
  };
})();
