/* ==========================================================================
   Prism PC 7-Provider Synced Lyrics Engine (lyrics.js)
   1:1 port of Prism Android Lyrics.java:
   1. LRCLIB       (synced LRC + plain)
   2. NetEase      (YRC word-sync + LRC + tlyric Korean translation)
   3. QQ Music     (LRC + trans)
   4. Kugou        (LRC)
   5. SimpMusic    (synced LRC)
   6. lyrics.ovh   (plain fallback)
   7. Namuwiki     (Korean song wiki article lyrics extractor)
   ========================================================================== */
(function () {
  'use strict';

  var memCache = new Map();
  var lyricsGen = 0;
  var NEG_TTL = 600000; // 10 min retry window for negative cache

  function cleanTitle(s) {
    return String(s || '')
      .replace(/\s*\((feat|ft|prod|ver|version|official|audio|mv|lyric|remaster|live|acoustic)[^)]*\)/gi, '')
      .replace(/\s*\[(feat|ft|official|mv|audio|remaster|live)[^\]]*\]/gi, '')
      .replace(/\s*-\s*(remaster|single version|radio edit|live).*$/i, '')
      .trim();
  }

  function primaryArtist(s) {
    return String(s || '').split(/[,&·\/]|feat\.|ft\./i)[0].trim();
  }

  function decodeBase64Utf8(b64) {
    try {
      var bin = atob(String(b64 || '').replace(/\s+/g, ''));
      var bytes = new Uint8Array(bin.length);
      for (var i = 0; i < bin.length; i++) bytes[i] = bin.charCodeAt(i);
      return new TextDecoder('utf-8').decode(bytes);
    } catch (_) { return ''; }
  }

  function parseTimeTag(m, s, frac) {
    var ms = Number(m) * 60000 + Number(s) * 1000;
    if (frac) {
      var f = String(frac);
      ms += f.length === 2 ? Number(f) * 10 : Number(f.slice(0, 3));
    }
    return ms;
  }

  // Parses standard LRC and Enhanced LRC (<mm:ss.xx>word)
  function parseLrc(text) {
    var lines = [];
    var rows = String(text || '').split(/\r?\n/);
    var tagRe = /\[(\d{1,3}):(\d{2})(?:\.(\d{1,3}))?\]/g;
    var wordRe = /<(\d{1,3}):(\d{2})(?:\.(\d{1,3}))?>([^<]*)/g;

    rows.forEach(function (row) {
      var times = [];
      tagRe.lastIndex = 0;
      var m;
      while ((m = tagRe.exec(row)) !== null) {
        times.push(parseTimeTag(m[1], m[2], m[3]));
      }
      if (!times.length) return;
      var body = row.replace(tagRe, '').trim();
      var words = [];
      wordRe.lastIndex = 0;
      var wm;
      while ((wm = wordRe.exec(body)) !== null) {
        words.push({ t: parseTimeTag(wm[1], wm[2], wm[3]), text: wm[4] });
      }
      var clean = words.length ? words.map(function (w) { return w.text; }).join('').trim() : body;
      if (!clean) return;
      times.forEach(function (t) {
        lines.push({ t: t, text: clean, words: words.length ? words : null, trans: '' });
      });
    });

    lines.sort(function (a, b) { return a.t - b.t; });
    return lines;
  }

  // Parses NetEase YRC word-synced format: [startMs,durMs](wordStart,wordDur,0)word
  function parseYrc(text) {
    var lines = [];
    String(text || '').split(/\r?\n/).forEach(function (row) {
      var hm = /^\[(\d+),(\d+)\](.+)$/.exec(row.trim());
      if (!hm) return;
      var start = Number(hm[1]);
      var rest = hm[3];
      var words = [];
      var re = /\((\d+),(\d+),\d+\)([^(]*)/g;
      var wm;
      while ((wm = re.exec(rest)) !== null) {
        words.push({ t: Number(wm[1]), dur: Number(wm[2]), text: wm[3] });
      }
      var full = words.map(function (w) { return w.text; }).join('').trim();
      if (!full) return;
      lines.push({ t: start, text: full, words: words, trans: '' });
    });
    lines.sort(function (a, b) { return a.t - b.t; });
    return lines;
  }

  function mergeTranslation(lines, transLrc) {
    if (!lines.length || !transLrc) return lines;
    var tLines = parseLrc(transLrc);
    if (!tLines.length) return lines;
    lines.forEach(function (ln) {
      var best = null;
      var bestDiff = 650;
      for (var i = 0; i < tLines.length; i++) {
        var d = Math.abs(tLines[i].t - ln.t);
        if (d < bestDiff) { bestDiff = d; best = tLines[i]; }
      }
      if (best && best.text && best.text !== ln.text) ln.trans = best.text;
    });
    return lines;
  }

  function addInterludes(lines) {
    if (!lines || lines.length < 2) return lines || [];
    var out = [];
    if (lines[0].t > 7000) out.push({ t: 0, interlude: true, endT: lines[0].t });
    for (var i = 0; i < lines.length; i++) {
      out.push(lines[i]);
      if (i + 1 < lines.length && lines[i + 1].t - lines[i].t > 9500) {
        out.push({ t: lines[i].t + 4500, interlude: true, endT: lines[i + 1].t });
      }
    }
    return out;
  }

  function toPlainLines(raw) {
    return String(raw || '').split(/\r?\n/)
      .map(function (s) { return s.trim(); })
      .filter(Boolean)
      .map(function (text) { return { t: -1, text: text, trans: '' }; });
  }

  function netGet(url, referer) {
    return window.Bridge.invoke('net.get', { url: url, referer: referer || '', timeout: 6500 });
  }

  // 1. LRCLIB
  function fetchLrclib(title, artist, album, durSec) {
    var q = 'https://lrclib.net/api/get?track_name=' + encodeURIComponent(title) + '&artist_name=' + encodeURIComponent(artist)
      + (album ? '&album_name=' + encodeURIComponent(album) : '')
      + (durSec > 0 ? '&duration=' + Math.round(durSec) : '');
    return netGet(q).then(function (r) {
      if (r.status === 200) {
        var j = JSON.parse(r.body);
        if (j.syncedLyrics) return { provider: 'LRCLIB', synced: true, lines: addInterludes(parseLrc(j.syncedLyrics)) };
        if (j.plainLyrics) return { provider: 'LRCLIB', synced: false, lines: toPlainLines(j.plainLyrics) };
      }
      return netGet('https://lrclib.net/api/search?q=' + encodeURIComponent(title + ' ' + artist)).then(function (sr) {
        if (sr.status !== 200) return null;
        var arr = JSON.parse(sr.body);
        if (!Array.isArray(arr) || !arr.length) return null;
        var pick = arr.find(function (x) { return x.syncedLyrics; }) || arr[0];
        if (pick.syncedLyrics) return { provider: 'LRCLIB', synced: true, lines: addInterludes(parseLrc(pick.syncedLyrics)) };
        if (pick.plainLyrics) return { provider: 'LRCLIB', synced: false, lines: toPlainLines(pick.plainLyrics) };
        return null;
      });
    }).catch(function () { return null; });
  }

  // 2. NetEase Cloud Music (YRC word-sync + LRC + Korean translation)
  function fetchNetease(title, artist) {
    var url = 'https://music.163.com/api/search/get?s=' + encodeURIComponent(title + ' ' + artist) + '&type=1&limit=5';
    return netGet(url, 'https://music.163.com/').then(function (r) {
      if (r.status !== 200) return null;
      var j = JSON.parse(r.body);
      var songs = j && j.result && j.result.songs;
      if (!songs || !songs.length) return null;
      var id = songs[0].id;
      return netGet('https://interface.music.163.com/api/song/lyric?id=' + id + '&lv=1&tv=1&yv=1', 'https://music.163.com/').then(function (lr) {
        if (lr.status !== 200) return null;
        var lj = JSON.parse(lr.body);
        var yrc = lj.yrc && lj.yrc.lyric;
        var lrc = lj.lrc && lj.lrc.lyric;
        var tlyric = lj.tlyric && lj.tlyric.lyric;
        if (yrc) {
          var yl = mergeTranslation(parseYrc(yrc), tlyric);
          if (yl.length) return { provider: 'NetEase', synced: true, lines: addInterludes(yl) };
        }
        if (lrc) {
          var ll = mergeTranslation(parseLrc(lrc), tlyric);
          if (ll.length) return { provider: 'NetEase', synced: true, lines: addInterludes(ll) };
        }
        return null;
      });
    }).catch(function () { return null; });
  }

  // 3. QQ Music
  function fetchQq(title, artist) {
    var url = 'https://c.y.qq.com/soso/fcgi-bin/client_search_cp?w=' + encodeURIComponent(title + ' ' + artist) + '&format=json&n=3';
    return netGet(url, 'https://y.qq.com/').then(function (r) {
      if (r.status !== 200) return null;
      var j = JSON.parse(r.body);
      var list = j && j.data && j.data.song && j.data.song.list;
      if (!list || !list.length) return null;
      var mid = list[0].songmid;
      if (!mid) return null;
      var lurl = 'https://c.y.qq.com/lyric/fcgi-bin/fcg_query_lyric_new.fcg?songmid=' + encodeURIComponent(mid) + '&format=json&nobase64=0';
      return netGet(lurl, 'https://y.qq.com/').then(function (lr) {
        if (lr.status !== 200) return null;
        var lj = JSON.parse(lr.body);
        var lrc = decodeBase64Utf8(lj.lyric);
        var trans = decodeBase64Utf8(lj.trans);
        var lines = mergeTranslation(parseLrc(lrc), trans);
        return lines.length ? { provider: 'QQ Music', synced: true, lines: addInterludes(lines) } : null;
      });
    }).catch(function () { return null; });
  }

  // 4. Kugou
  function fetchKugou(title, artist, durMs) {
    var url = 'https://krcs.kugou.com/search?ver=1&man=yes&client=mobi&keyword=' + encodeURIComponent(artist + ' - ' + title)
      + (durMs > 0 ? '&duration=' + Math.round(durMs) : '');
    return netGet(url).then(function (r) {
      if (r.status !== 200) return null;
      var j = JSON.parse(r.body);
      var cands = j && j.candidates;
      if (!cands || !cands.length) return null;
      var c = cands[0];
      var durl = 'https://lyrics.kugou.com/download?ver=1&client=pc&id=' + encodeURIComponent(c.id) + '&accesskey=' + encodeURIComponent(c.accesskey) + '&fmt=lrc&charset=utf8';
      return netGet(durl).then(function (dr) {
        if (dr.status !== 200) return null;
        var dj = JSON.parse(dr.body);
        var lrc = decodeBase64Utf8(dj.content);
        var lines = parseLrc(lrc);
        return lines.length ? { provider: 'Kugou', synced: true, lines: addInterludes(lines) } : null;
      });
    }).catch(function () { return null; });
  }

  // 5. SimpMusic
  function fetchSimpMusic(title, artist) {
    var url = 'https://api-lyrics.simpmusic.org/v1/search?q=' + encodeURIComponent(title + ' ' + artist);
    return netGet(url).then(function (r) {
      if (r.status !== 200) return null;
      var j = JSON.parse(r.body);
      var list = Array.isArray(j) ? j : (j && j.data) || [];
      if (!list.length) return null;
      var pick = list.find(function (x) { return x.syncedLyrics; }) || list[0];
      if (pick.syncedLyrics) {
        var lines = parseLrc(pick.syncedLyrics);
        if (lines.length) return { provider: 'SimpMusic', synced: true, lines: addInterludes(lines) };
      }
      if (pick.plainLyrics) return { provider: 'SimpMusic', synced: false, lines: toPlainLines(pick.plainLyrics) };
      return null;
    }).catch(function () { return null; });
  }

  // 6. lyrics.ovh
  function fetchLyricsOvh(title, artist) {
    var url = 'https://api.lyrics.ovh/v1/' + encodeURIComponent(artist) + '/' + encodeURIComponent(title);
    return netGet(url).then(function (r) {
      if (r.status !== 200) return null;
      var j = JSON.parse(r.body);
      if (j && j.lyrics) {
        var lines = toPlainLines(j.lyrics);
        if (lines.length) return { provider: 'lyrics.ovh', synced: false, lines: lines };
      }
      return null;
    }).catch(function () { return null; });
  }

  // 7. Namuwiki (Extracts ONLY lyrics block inside the Lyrics section heading on namu.wiki)
  function extractNamuLyrics(html) {
    if (!html || html.indexOf('가사') < 0) return null;
    var doc = new DOMParser().parseFromString(html, 'text/html');
    var headings = doc.querySelectorAll('h2, h3, h4');
    var target = null;
    for (var i = 0; i < headings.length; i++) {
      var txt = (headings[i].textContent || '').replace(/\[\d+\]|\[편집\]/g, '').trim();
      if (/^(\d+\.?\s*)?가사(\s*\(.*\))?$/.test(txt)) { target = headings[i]; break; }
    }
    if (!target) {
      for (var j = 0; j < headings.length; j++) {
        var t2 = (headings[j].textContent || '').trim();
        if (/가사/.test(t2) && t2.length < 20) { target = headings[j]; break; }
      }
    }
    if (!target) return null;
    var targetLevel = parseInt(target.tagName.slice(1), 10) || 3;
    var collected = [];
    var node = target.nextElementSibling;
    for (var steps = 0; node && steps < 12; node = node.nextElementSibling, steps++) {
      if (/^H[1-6]$/.test(node.tagName)) {
        var lvl = parseInt(node.tagName.slice(1), 10) || 6;
        if (lvl <= targetLevel) break;
      }
      collected.push(node.innerText || node.textContent || '');
    }
    var raw = collected.join('\n');
    var cleaned = raw.split(/\r?\n/).map(function (l) {
      return l.replace(/\[\d+\]/g, '').trim();
    }).filter(function (l) {
      return l.length > 0 && l.length < 140 && !/^\[접기|^펼치기|^가사\s*편집|^작사|^작곡|^편곡|^수록곡|더\s*보기|최근\s*수정|이\s*저작물/.test(l);
    });
    if (cleaned.length < 4) return null;
    return cleaned.slice(0, 180).map(function (text) { return { t: -1, text: text, trans: '' }; });
  }

  function fetchNamuwiki(title, artist) {
    var candidates = [
      title + '(' + artist + ')',
      title + '(노래)',
      title
    ];
    function tryNext(idx) {
      if (idx >= candidates.length) return Promise.resolve(null);
      var url = 'https://namu.wiki/w/' + encodeURIComponent(candidates[idx]);
      return netGet(url, 'https://namu.wiki/').then(function (r) {
        if (r.status === 200 && r.body) {
          var lines = extractNamuLyrics(r.body);
          if (lines && lines.length) return { provider: '나무위키', synced: false, lines: lines };
        }
        return tryNext(idx + 1);
      }).catch(function () { return tryNext(idx + 1); });
    }
    return tryNext(0);
  }

  function trackKey(track) {
    return ((track.title || '') + '|' + (track.artist || '')).toLowerCase();
  }

  function fetchLyrics(track, forceRefresh) {
    if (!track || !track.title) return Promise.resolve(null);
    if (window.Bridge.prefs.lyricsOnline === false) return Promise.resolve(null);
    var key = trackKey(track);
    if (!forceRefresh && memCache.has(key)) {
      var cached = memCache.get(key);
      if (cached && cached.res) return Promise.resolve(cached.res);
      if (cached && !cached.res && Date.now() - cached.at < NEG_TTL) return Promise.resolve(null);
      memCache.delete(key);
    }

    var reqGen = lyricsGen;
    var title = cleanTitle(track.title);
    var artist = primaryArtist(track.artist);
    var album = track.album || '';
    var durMs = Number(track.duration || 0);
    var durSec = durMs / 1000;
    var enabled = window.Bridge.prefs.lyricsProviders || {};
    var prio = window.Bridge.prefs.lyricsPriority || 'auto';

    var defs = [
      { id: 'lrclib', on: enabled.lrclib !== false, fn: function () { return fetchLrclib(title, artist, album, durSec); } },
      { id: 'netease', on: enabled.netease !== false, fn: function () { return fetchNetease(title, artist); } },
      { id: 'qq', on: enabled.qq !== false, fn: function () { return fetchQq(title, artist); } },
      { id: 'kugou', on: enabled.kugou !== false, fn: function () { return fetchKugou(title, artist, durMs); } },
      { id: 'simpmusic', on: enabled.simpmusic !== false, fn: function () { return fetchSimpMusic(title, artist); } },
      { id: 'namuwiki', on: enabled.namuwiki === true, fn: function () { return fetchNamuwiki(title, artist); } },
      { id: 'lyricsovh', on: enabled.lyricsovh !== false, fn: function () { return fetchLyricsOvh(title, artist); } }
    ];
    if (prio && prio !== 'auto') {
      var pIdx = defs.findIndex(function (x) { return x.id === prio && x.on; });
      if (pIdx > 0) defs.unshift(defs.splice(pIdx, 1)[0]);
    }
    var chain = defs.filter(function (x) { return x.on; });

    var bestPlain = null;
    function run(i) {
      if (reqGen !== lyricsGen) return Promise.resolve(null);
      if (i >= chain.length) {
        memCache.set(key, { res: bestPlain, at: Date.now() });
        return Promise.resolve(bestPlain);
      }
      return chain[i].fn().then(function (res) {
        if (reqGen !== lyricsGen) return null;
        if (res && res.lines && res.lines.length) {
          if (prio === chain[i].id || res.synced) {
            memCache.set(key, { res: res, at: Date.now() });
            return res;
          }
          if (!bestPlain) bestPlain = res;
        }
        return run(i + 1);
      }).catch(function () { return run(i + 1); });
    }
    return run(0);
  }

  function getOffset(track) {
    if (!track) return 0;
    var m = window.Bridge.prefs.lyricsOffsets || {};
    return Number(m[trackKey(track)] || 0);
  }

  function adjustOffset(track, deltaSec) {
    if (!track) return 0;
    var m = window.Bridge.prefs.lyricsOffsets || (window.Bridge.prefs.lyricsOffsets = {});
    var k = trackKey(track);
    var next = Math.round(((Number(m[k] || 0)) + deltaSec) * 10) / 10;
    m[k] = Math.max(-10, Math.min(10, next));
    window.Bridge.savePrefs();
    return m[k];
  }

  window.Lyrics = {
    fetch: fetchLyrics,
    getOffset: getOffset,
    adjustOffset: adjustOffset,
    clearCache: function () { lyricsGen++; memCache.clear(); }
  };
})();
