/* ==========================================================================
   Prism PC Listening Recap Tracker (recap.js)
   Tracks local + cross-platform listening history & aggregates Top Songs /
   Top Artists / Total Minutes across All Time (default), 30 Days, 7 Days.
   ========================================================================== */
(function () {
  'use strict';

  var MAX_EVENTS = 10000;
  var events = [], loaded = null;

  function load() {
    var early = loaded ? [] : events;   // plays from before the history was here
    loaded = window.Bridge.invoke('store.read', { name: 'recap_history', fallback: '[]' }).then(function (raw) {
      try {
        var list = JSON.parse(raw || '[]');
        if (Array.isArray(list)) events = list.filter(isPlay).concat(early);
      } catch (_) {}
      return events;
    }).catch(function () { return events; });
    return loaded;
  }

  function recordPlay(track) {
    if (!track || !track.title) return;
    window.Listens.started(track);
    events.push({
      ts: Date.now(),
      id: track.id,
      source: track.source || 'local',
      title: track.title,
      artist: window.LocalMusic.knownArtist(track.artist),
      album: track.album || '',
      art: track.art || '',
      duration: Number(track.duration || 0)   // 0: lengthKnown adds it
    });
    if (events.length > MAX_EVENTS) events = events.slice(events.length - MAX_EVENTS);
    // B1E1: written before the kept plays are read, this one would replace them all
    (loaded || load()).then(save);
  }

  /** A song that began before its length was known: the play kept without one gets it. */
  function lengthKnown(track) {
    for (var i = events.length - 1; i >= Math.max(0, events.length - 20); i--) {
      if (events[i].id !== track.id || events[i].duration > 0) continue;
      events[i].duration = Number(track.duration);
      window.Listens.started(track);
      (loaded || load()).then(save);
      return;
    }
  }

  /**
   * B1C7: the plays of a backup as this app keeps them. The phone writes [time, id, artist, album, service, length]
   * and the names in a separate list; its on-device songs are looked up here by title and artist.
   */
  function fromBackup(data) {
    if (Array.isArray(data)) return data.filter(isPlay);
    var out = ((data && data.pcEvents) || []).filter(isPlay);
    var byId = {};
    ((data && data.songs) || []).forEach(function (s) { if (s && s.id && s.name) byId[s.id] = s; });
    ((data && data.plays) || []).forEach(function (p) {
      if (isPlay(p)) { out.push(p); return; }
      var s = Array.isArray(p) && byId[p[1]];
      if (!s || !(Number(p[0]) > 0)) return;
      var source = /^(ytm|tidal|spotify)$/.test(p[4]) ? p[4] : 'local';
      var own = source === 'local' && window.LocalMusic.find(s.name, s.artist, s.dur);
      var art = own ? own.art : String(s.art || '');
      out.push({
        ts: Number(p[0]),
        id: own ? own.id : source === 'spotify' ? 'sp:' + String(p[1]).replace(/^(sp:|spotify:track:)/, '') : String(p[1]),
        source: source, title: s.name, artist: s.artist || '', album: s.album || '',
        art: /^https:/.test(art) ? art : '', duration: Number(p[5] || s.dur || 0)
      });
    });
    return out;
  }

  function isPlay(p) { return !!p && !Array.isArray(p) && Number(p.ts) > 0 && !!p.title && !!p.id; }

  /** Adds a backup's plays; one that is here already counts once. */
  function mergeBackup(data) {
    var seen = {}, key = function (e) { return e.ts + '|' + e.title; };
    events = events.filter(isPlay).concat(fromBackup(data)).filter(function (e) { return !seen[key(e)] && (seen[key(e)] = true); })
      .sort(function (a, b) { return a.ts - b.ts; }).slice(-MAX_EVENTS);
    return save();
  }

  function quarterKeyOfTs(time) {
    var d = new Date(Number(time || 0));
    if (isNaN(d.getTime())) return '';
    var q = Math.floor(d.getMonth() / 3) + 1;
    return d.getFullYear() + '-Q' + q;
  }

  function yearOfTs(time) {
    var d = new Date(Number(time || 0));
    return isNaN(d.getTime()) ? '' : String(d.getFullYear());
  }

  function listQuarters(sourceFilter) {
    var set = new Set([quarterKeyOfTs(Date.now())]);
    events.forEach(function (play) {
      if (sourceFilter && sourceFilter !== 'all' && (play.source || 'local') !== sourceFilter) return;
      var quarterKey = quarterKeyOfTs(play.ts);
      if (quarterKey) set.add(quarterKey);
    });
    return Array.from(set).sort().reverse();
  }

  function listYears(sourceFilter) {
    var set = new Set([yearOfTs(Date.now())]);
    events.forEach(function (play) {
      if (sourceFilter && sourceFilter !== 'all' && (play.source || 'local') !== sourceFilter) return;
      var y = yearOfTs(play.ts);
      if (y) set.add(y);
    });
    return Array.from(set).sort().reverse();
  }

  /** Which plays belong to the chosen period and service. */
  function playFilter(period, sourceFilter) {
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

    return function (play) {
      if (cutoff && play.ts < cutoff) return false;
      if (targetQuarter && quarterKeyOfTs(play.ts) !== targetQuarter) return false;
      if (targetYear && yearOfTs(play.ts) !== targetYear) return false;
      if (sourceFilter && sourceFilter !== 'all' && (play.source || 'local') !== sourceFilter) return false;
      return true;
    };
  }

  function mostPlayed(map, limit) {
    return Array.from(new Set(map.values())).sort(function (a, b) { return b.count - a.count; }).slice(0, limit);
  }

  /** 1–12, or 0 when nothing was played. */
  function busiestMonth(monthlyPlays) {
    var peakMonth = 0, peakPlays = 0;
    for (var month = 0; month < 12; month++) {
      if (monthlyPlays[month] > peakPlays) { peakPlays = monthlyPlays[month]; peakMonth = month + 1; }
    }
    return peakMonth;
  }

  function aggregate(period, sourceFilter) {
    var wanted = playFilter(period, sourceFilter);
    var trackMap = new Map();
    var artistMap = new Map();
    var albumMap = new Map();
    var monthlyPlays = [0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0];
    var totalMs = 0;
    var playCount = 0;

    events.forEach(function (play) {
      if (!wanted(play)) return;
      playCount++;
      totalMs += Math.min(600000, Number(play.duration || 0));
      var d = new Date(Number(play.ts || 0));
      if (!isNaN(d.getTime())) monthlyPlays[d.getMonth()]++;

      countPlay(trackMap, artistMap, albumMap, play);
    });

    return {
      playCount: playCount,
      totalMs: totalMs,
      totalMinutes: Math.round(totalMs / 60000),
      uniqueTracks: trackMap.size,
      uniqueArtists: artistMap.size,
      monthlyPlays: monthlyPlays,
      peakMonth: busiestMonth(monthlyPlays),
      topTracks: mostPlayed(trackMap, 20).map(function (x) { return { count: x.count, track: songOf(x.track) }; }),
      topArtists: mostPlayed(artistMap, 15),
      topAlbums: mostPlayed(albumMap, 12)
    };
  }

  /** B1C8: a play as a song the players can play: the log keeps no service ids, and a file may have moved since. */
  function songOf(play) {
    var song = Object.assign({}, play, { source: play.source || 'local' });
    delete song.ts;
    if (song.source !== 'local') return window.Unified.identify(song);
    return window.LocalMusic.tracks.find(function (t) { return t.id === play.id; })
      || window.LocalMusic.find(play.title, play.artist, play.duration) || song;
  }

  function sameSong(a, b) {
    return a.id === b.id || (a.title === b.title && window.LocalMusic.knownArtist(a.artist) === window.LocalMusic.knownArtist(b.artist) && (a.source || 'local') === (b.source || 'local'));
  }

  function playsOfSong(play) { return events.filter(function (e) { return e && sameSong(e, play); }); }

  /** B1E7: takes this play (or every play of the song) out of the history and the recap; the returned function puts it back. */
  function forget(play, wholeSong) {
    var gone = wholeSong ? playsOfSong(play) : events.filter(function (e) { return e === play; });
    events = events.filter(function (e) { return gone.indexOf(e) < 0; });
    save();
    return function () {
      events = events.concat(gone).sort(function (a, b) { return a.ts - b.ts; });
      save();
    };
  }

  function save() { return window.Bridge.invoke('store.write', { name: 'recap_history', data: JSON.stringify(events) }).catch(function () {}); }

  /** Newest first, one entry per day: {start, plays}. */
  function days(wanted) {
    var out = [], day = null;
    events.slice().sort(function (a, b) { return b.ts - a.ts; }).forEach(function (play) {
      if (!isPlay(play) || !wanted(play)) return;
      if (!day || play.ts < day.start) {
        day = { start: new Date(play.ts).setHours(0, 0, 0, 0), plays: [] };
        out.push(day);
      }
      day.plays.push(play);
    });
    return out;
  }

  function countPlay(trackMap, artistMap, albumMap, play) {
    var tk = (play.title + '|' + window.LocalMusic.knownArtist(play.artist)).toLowerCase();
    if (!trackMap.has(tk)) {
      trackMap.set(tk, { count: 0, track: play });
    }
    trackMap.get(tk).count++;

    var by = window.LocalMusic.knownArtist(play.artist), ak = by.toLowerCase();   // older plays were kept with the placeholder
    if (by) {
      if (!artistMap.has(ak)) artistMap.set(ak, { name: by, art: play.art || '', count: 0 });
      artistMap.get(ak).count++;
    }

    if (play.album) {
      // B1E1: "Greatest Hits" of two artists are two albums; one with many artists is known by its cover
      var name = play.album.toLowerCase(), byArtist = name + '|a:' + ak.split(/[,&]/)[0].trim();
      var byCover = play.art ? name + '|c:' + play.art : byArtist;
      var album = albumMap.get(byArtist) || albumMap.get(byCover)
        || { title: play.album, name: play.album, artist: play.artist || '', art: play.art || '', count: 0 };
      if (!albumMap.has(byArtist)) albumMap.set(byArtist, album);
      if (!albumMap.has(byCover)) albumMap.set(byCover, album);
      album.count++;
    }
  }

  // B1A1: Wrapped-style story — hour of day, weekday, streak, new artists, then a poster.
  function storyStats(period, src) {
    var d = aggregate(period, src);
    var hours = new Array(24).fill(0), days = new Array(7).fill(0), daySet = {}, firstSeen = {};
    var inPeriod = playFilter(period, 'all'), wanted = playFilter(period, src);
    events.forEach(function (play) {
      var ak = window.LocalMusic.knownArtist(play.artist).toLowerCase();
      if (ak && !(ak in firstSeen)) firstSeen[ak] = play.ts;
      if (!wanted(play)) return;
      var t = new Date(play.ts);
      hours[t.getHours()]++; days[t.getDay()]++;
      daySet[t.getFullYear() + '-' + t.getMonth() + '-' + t.getDate()] = 1;
    });
    var peakH = hours.indexOf(Math.max.apply(null, hours)), peakD = days.indexOf(Math.max.apply(null, days));
    var streak = 0, best = 0, day = new Date(); day.setHours(12, 0, 0, 0);
    var keys = Object.keys(daySet).map(function (k) { var a = k.split('-'); return new Date(+a[0], +a[1], +a[2], 12).getTime(); }).sort();
    for (var i = 0; i < keys.length; i++) { streak = (i && keys[i] - keys[i - 1] < 90000000) ? streak + 1 : 1; best = Math.max(best, streak); }
    var newArtists = 0;
    if (String(period || 'all') !== 'all') Object.keys(firstSeen).forEach(function (k) { if (inPeriod({ ts: firstSeen[k] })) newArtists++; });
    d.peakHour = peakH; d.peakDay = peakD; d.bestStreak = best; d.newArtists = newArtists; d.activeDays = keys.length;
    return d;
  }

  function openStory(period, src, label) {
    var d = storyStats(period, src);
    if (!d.playCount) { window.Bridge.toast(L('아직 리캡을 만들 감상 기록이 없어요')); return; }
    var esc = window.Bridge.escapeHtml;
    var DAYS = [L('일요일'), L('월요일'), L('화요일'), L('수요일'), L('목요일'), L('금요일'), L('토요일')];
    var hourTxt = function (h) { return h < 6 ? L('새벽') : h < 12 ? L('아침') : h < 18 ? L('오후') : L('밤'); };
    var topAr = d.topArtists[0], topTr = d.topTracks[0] && d.topTracks[0].track;
    var art = (topTr && topTr.art) || (topAr && topAr.art) || '';
    var slides = storySlides(label, d, esc, DAYS, hourTxt, topAr, topTr);
    var ov = document.createElement('div');
    ov.className = 'rcp-story';
    ov.innerHTML = '<div class="rcp-story-bg"' + (art ? ' style="background-image:url(\'' + esc(art) + '\')"' : '') + '></div>'
      + '<div class="rcp-story-bars">' + slides.map(function () { return '<i><b></b></i>'; }).join('') + '</div>'
      + L('<button class="rcp-story-x" title="닫기">✕</button><div class="rcp-story-card"></div>')
      + '<button class="rcp-story-nav is-prev"></button><button class="rcp-story-nav is-next"></button>';
    document.body.appendChild(ov);
    var index = -1, timer = 0;
    function close() { clearTimeout(timer); document.removeEventListener('keydown', onKey); ov.classList.add('is-out'); setTimeout(function () { ov.remove(); }, 260); }
    function show(i) {
      if (i >= slides.length) { close(); return; }
      index = Math.max(0, i);
      var slide = slides[index], card = ov.querySelector('.rcp-story-card');
      drawStoryCard(label, d, esc, slide, card);
      ov.querySelectorAll('.rcp-story-bars i').forEach(function (b, j) { b.className = j < index ? 'is-done' : (j === index ? 'is-on' : ''); });
      clearTimeout(timer);
      if (!slide.poster) timer = setTimeout(function () { show(index + 1); }, 5200);
    }
    function onKey(e) { if (e.key === 'Escape') close(); else if (e.key === 'ArrowRight') show(index + 1); else if (e.key === 'ArrowLeft') show(index - 1); }
    document.addEventListener('keydown', onKey);
    ov.querySelector('.rcp-story-x').onclick = close;
    ov.querySelector('.is-prev').onclick = function () { show(index - 1); };
    ov.querySelector('.is-next').onclick = function () { show(index + 1); };
    show(0);
    return ov;
  }

  function storySlides(label, d, esc, DAYS, hourTxt, topAr, topTr) {
    var slides = [
      { k: L('이번 리캡'), big: esc(label || L('나의 리캡')), sub: L('프리즘이 들려 준 당신의 음악 이야기') },
      { k: L('들은 시간'), big: (d.totalMinutes || 0).toLocaleString() + L('분'), sub: L('총 ') + Ln(d.playCount, L('번 재생 · ')) + Ln(d.uniqueTracks, L('곡')) },
      topAr ? { k: L('가장 많이 들은 아티스트'), big: esc(topAr.name), sub: Ln(topAr.count, L('번 재생')), img: topAr.art, round: true } : null,
      topTr ? { k: L('가장 많이 들은 노래'), big: esc(topTr.title), sub: esc(topTr.artist || '') + ' · ' + d.topTracks[0].count + L('번'), img: topTr.art } : null,
      { k: L('당신의 음악 시간'), big: hourTxt(d.peakHour) + ' ' + d.peakHour + L('시'), sub: DAYS[d.peakDay] + L('에 가장 많이 들었어요') },
      { k: L('꾸준함'), big: d.bestStreak + L('일 연속'), sub: d.activeDays + L('일 동안 음악을 들었어요') + (d.newArtists ? L(' · 새 아티스트 ') + d.newArtists + L('명') : '') },
      { k: L('나의 TOP 5'), list: d.topTracks.slice(0, 5).map(function (x, i) { return (i + 1) + '. ' + esc(x.track.title) + ' <span>' + esc(x.track.artist || '') + '</span>'; }), poster: true }
    ].filter(Boolean);
    return slides;
  }

  function drawStoryCard(label, d, esc, slide, card) {
    card.innerHTML = '<div class="rcp-st-in">' + (slide.img ? '<img class="rcp-st-img' + (slide.round ? ' is-round' : '') + '" src="' + esc(slide.img) + '">' : '')
      + '<div class="rcp-st-k">' + slide.k + '</div>'
      + (slide.big ? '<div class="rcp-st-big">' + slide.big + '</div>' : '')
      + (slide.sub ? '<div class="rcp-st-sub">' + slide.sub + '</div>' : '')
      + (slide.list ? '<ol class="rcp-st-list">' + slide.list.map(function (x) { return '<li>' + x + '</li>'; }).join('') + '</ol>' : '')
      + (slide.poster ? L('<button class="rcp-st-copy">결과 복사</button>') : '') + '</div>';
    var cp = card.querySelector('.rcp-st-copy');
    if (cp) cp.onclick = function (e) {
      e.stopPropagation();
      var text = L('프리즘 리캡 · ') + (label || '') + '\n' + d.totalMinutes + L('분 · ') + Ln(d.playCount, L('번 재생\n')) + d.topTracks.slice(0, 5).map(function (x, i) { return (i + 1) + '. ' + x.track.title + ' - ' + (x.track.artist || ''); }).join('\n');
      navigator.clipboard.writeText(text).then(function () { window.Bridge.toast(L('리캡을 복사했어요')); });
    };
  }

  function seedForTest(list) {
    events = Array.isArray(list) ? list.slice() : [];
  }

  window.Recap = {
    load: load,
    recordPlay: recordPlay,
    lengthKnown: lengthKnown,
    mergeBackup: mergeBackup,
    songOf: songOf,
    days: days,
    forget: forget,
    playsOfSong: playsOfSong,
    aggregate: aggregate,
    listQuarters: listQuarters,
    listYears: listYears,
    storyStats: storyStats,
    openStory: openStory,
    seedForTest: seedForTest,
    get events() { return events; }
  };
})();
