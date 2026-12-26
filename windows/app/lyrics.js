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
      .replace(/\s+-\s+(.*\bremaster(ed)?\b|single version|radio edit|live\b).*$/i, '')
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
      ms += f.length === 1 ? Number(f) * 100 : f.length === 2 ? Number(f) * 10 : Number(f.slice(0, 3));
    }
    return ms;
  }

  // Parses standard LRC and Enhanced LRC (<mm:ss.xx>word)
  function parseLrc(text) {
    var lines = [];
    var rows = String(text || '').split(/\r?\n/);
    var tagRe = /\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?\]/g;
    var wordRe = /<(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?>([^<]*)/g;
    var early = /\[offset:\s*([+-]?\d+)\s*\]/i.exec(String(text || ''));   // B1E1: ms the whole text is shown earlier
    var time = function (m) { return Math.max(0, parseTimeTag(m[1], m[2], m[3]) - (early ? Number(early[1]) : 0)); };

    rows.forEach(function (row) {
      var times = [];
      tagRe.lastIndex = 0;
      var match;
      while ((match = tagRe.exec(row)) !== null) {
        times.push(time(match));
      }
      if (!times.length) return;
      var body = row.replace(tagRe, '').trim();
      var words = [];
      wordRe.lastIndex = 0;
      var wm;
      while ((wm = wordRe.exec(body)) !== null) {
        words.push({ t: time(wm), text: wm[4] });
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
    lines.forEach(function (line) {
      var best = null;
      var bestDiff = 650;
      for (var i = 0; i < tLines.length; i++) {
        var d = Math.abs(tLines[i].t - line.t);
        if (d < bestDiff) { bestDiff = d; best = tLines[i]; }
      }
      if (best && best.text && best.text !== line.text) line.trans = best.text;
    });
    return lines;
  }

  /** B1E6: a line that is only "♪" (or empty) is a break, not something to sing (as on Android). */
  function markBreaks(lines) {
    var out = [], isBreak = function (l) { return !!l.interlude || /^(♪|🎵|…|\.\.\.|\s)*$/u.test(l.text || ''); };
    lines.forEach(function (l, i) {
      if (!isBreak(l)) { out.push(l); return; }
      if (out.length && out[out.length - 1].interlude) return;
      var next = lines.slice(i + 1).find(function (x) { return !isBreak(x); });
      if (next && next.t - l.t > 1500) out.push({ t: l.t, interlude: true, endT: next.t });
    });
    return out;
  }

  function addInterludes(lines) {
    if (!lines || lines.length < 2) return lines || [];
    lines = markBreaks(lines);
    if (lines.length < 2) return lines;
    var out = [];
    if (lines[0].t > 7000 && !lines[0].interlude) out.push({ t: 0, interlude: true, endT: lines[0].t });
    for (var i = 0; i < lines.length; i++) {
      out.push(lines[i]);
      if (i + 1 < lines.length && !lines[i].interlude && !lines[i + 1].interlude && lines[i + 1].t - lines[i].t > 9500) {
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

  // Fast Rust LRC parser helper (Windows only, seamless JS fallback)
  function parseLrcFast(raw) {
    if (!window.Bridge || !window.Bridge.invoke) return Promise.resolve(parseLrc(raw));
    return window.Bridge.invoke('rust.parseLyrics', { raw: String(raw || '') }).then(function (r) {
      if (r && Array.isArray(r.lines)) {
        return r.lines.map(function (l) {
          var item = { t: l.time, text: l.text || '', trans: '' };
          if (l.end) item.endT = l.end;
          if (l.interlude) item.interlude = true;
          if (l.words && l.words.length) item.words = l.words.map(function (w) { return { t: w.time, endT: w.end || 0, text: w.text }; });
          return item;
        });
      }
      return parseLrc(raw);
    }).catch(function () { return parseLrc(raw); });
  }

  /**
   * B1E5: a search answers with other songs and other versions too. The closest one of the same length (4.5 s), or null.
   * read(x) → { title, sec, words: false when it has no synced text }. Same rule as in Lyrics.java on Android.
   */
  var OTHER_VERSION = ['live', 'remix', 'acoustic', 'instrumental', 'karaoke', 'sped up', 'slowed', 'nightcore', 'cover', 'piano ver'];
  function closest(list, read, title, durSec) {
    var low = String(title || '').toLowerCase();
    var plain = function (s) { return cleanTitle(s).toLowerCase().replace(/[^\p{L}\p{N}]+/gu, ''); }, want = plain(title), best = null, bestScore = Infinity;
    (Array.isArray(list) ? list : []).forEach(function (x, i) {
      var r = read(x), sec = Number(r.sec || 0), off = durSec > 0 && sec > 0 ? Math.abs(sec - durSec) : 0;
      if (off > 4.5 || OTHER_VERSION.some(function (v) { return String(r.title || '').toLowerCase().indexOf(v) >= 0 && low.indexOf(v) < 0; })) return;
      var name = plain(r.title), alike = !!name && (name.indexOf(want) >= 0 || want.indexOf(name) >= 0);
      var score = off * 1000 + i * 150 + (alike ? 0 : 3000) + (r.words === false ? 8000 : 0);
      if (score < bestScore) { bestScore = score; best = x; }
    });
    return best;
  }

  // 1. LRCLIB
  function fetchLrclib(title, artist, album, durSec) {
    var q = 'https://lrclib.net/api/get?track_name=' + encodeURIComponent(title) + '&artist_name=' + encodeURIComponent(artist)
      + (album ? '&album_name=' + encodeURIComponent(album) : '')
      + (durSec > 0 ? '&duration=' + Math.round(durSec) : '');
    return netGet(q).then(function (response) {
      if (response.status === 200) {
        var json = JSON.parse(response.body);
        if (json.instrumental) return { provider: 'LRCLIB', synced: true, instrumental: true, lines: [] };
        if (json.syncedLyrics) return parseLrcFast(json.syncedLyrics).then(function (ls) { return { provider: 'LRCLIB', synced: true, lines: addInterludes(ls) }; });
        if (json.plainLyrics) return { provider: 'LRCLIB', synced: false, lines: toPlainLines(json.plainLyrics) };
      }
      return netGet('https://lrclib.net/api/search?q=' + encodeURIComponent(title + ' ' + artist)).then(function (sr) {
        if (sr.status !== 200) return null;
        var list = JSON.parse(sr.body);
        var pick = closest(Array.isArray(list) && list.filter(function (x) { return x.syncedLyrics || x.plainLyrics || x.instrumental; }),
          function (x) { return { title: x.trackName, sec: x.duration, words: !!x.syncedLyrics }; }, title, durSec);
        if (!pick) return null;
        if (pick.instrumental && !pick.syncedLyrics && !pick.plainLyrics) return { provider: 'LRCLIB', synced: true, instrumental: true, lines: [] };
        if (pick.syncedLyrics) return parseLrcFast(pick.syncedLyrics).then(function (ls) { return { provider: 'LRCLIB', synced: true, lines: addInterludes(ls) }; });
        if (pick.plainLyrics) return { provider: 'LRCLIB', synced: false, lines: toPlainLines(pick.plainLyrics) };
        return null;
      });
    }).catch(function () { return null; });
  }

  /** A song without an artist: the same title and the same length. */
  function fetchByLength(title, durSec) {
    if (!title || !(durSec > 0)) return Promise.resolve(null);
    var plain = function (s) { return cleanTitle(s).toLowerCase().replace(/[^\p{L}\p{N}]+/gu, ''); }, want = plain(title);
    return netGet('https://lrclib.net/api/search?track_name=' + encodeURIComponent(title)).then(function (response) {
      var list = response.status === 200 ? JSON.parse(response.body) : null;
      if (!want || !Array.isArray(list)) return null;
      list = list.filter(function (x) { return plain(x.trackName) === want && Math.abs(Number(x.duration || 0) - durSec) <= 2; });
      var pick = list.find(function (x) { return x.syncedLyrics; }) || list.find(function (x) { return x.plainLyrics; });
      if (!pick) return null;
      if (!pick.syncedLyrics) return { provider: 'LRCLIB', synced: false, lines: toPlainLines(pick.plainLyrics) };
      return parseLrcFast(pick.syncedLyrics).then(function (ls) { return { provider: 'LRCLIB', synced: true, lines: addInterludes(ls) }; });
    }).catch(function () { return null; });
  }

  // 2. NetEase Cloud Music (YRC word-sync + LRC + Korean translation)
  function fetchNetease(title, artist, durSec) {
    var url = 'https://music.163.com/api/search/get?s=' + encodeURIComponent(title + ' ' + artist) + '&type=1&limit=10';
    return netGet(url, 'https://music.163.com/').then(function (response) {
      if (response.status !== 200) return null;
      var json = JSON.parse(response.body);
      var songs = json && json.result && json.result.songs;
      var song = closest(songs, function (x) { return { title: x.name, sec: x.duration / 1000 }; }, title, durSec);
      if (!song) return null;
      var id = song.id;
      return netGet('https://interface.music.163.com/api/song/lyric?id=' + id + '&lv=1&tv=1&yv=1', 'https://music.163.com/').then(function (lr) {
        if (lr.status !== 200) return null;
        var lyricsJson = JSON.parse(lr.body);
        var yrc = lyricsJson.yrc && lyricsJson.yrc.lyric;
        var lrcText = lyricsJson.lrc && lyricsJson.lrc.lyric;
        var tlyric = lyricsJson.tlyric && lyricsJson.tlyric.lyric;
        if (yrc) {
          var yl = mergeTranslation(parseYrc(yrc), tlyric);
          if (yl.length) return { provider: 'NetEase', synced: true, lines: addInterludes(yl) };
        }
        if (lrcText) {
          var ll = mergeTranslation(parseLrc(lrcText), tlyric);
          if (ll.length) return { provider: 'NetEase', synced: true, lines: addInterludes(ll) };
        }
        return null;
      });
    }).catch(function () { return null; });
  }

  // 3. QQ Music
  function fetchQq(title, artist, durSec) {
    var url = 'https://c.y.qq.com/soso/fcgi-bin/client_search_cp?w=' + encodeURIComponent(title + ' ' + artist) + '&format=json&n=8';
    return netGet(url, 'https://y.qq.com/').then(function (response) {
      if (response.status !== 200) return null;
      var json = JSON.parse(response.body);
      var list = json && json.data && json.data.song && json.data.song.list;
      var song = closest(list, function (x) { return { title: x.songname, sec: x.interval }; }, title, durSec);
      var mid = song && song.songmid;
      if (!mid) return null;
      var lurl = 'https://c.y.qq.com/lyric/fcgi-bin/fcg_query_lyric_new.fcg?songmid=' + encodeURIComponent(mid) + '&format=json&nobase64=0';
      return netGet(lurl, 'https://y.qq.com/').then(function (lr) {
        if (lr.status !== 200) return null;
        var lyricsJson = JSON.parse(lr.body);
        var lrcText = decodeBase64Utf8(lyricsJson.lyric);
        var trans = decodeBase64Utf8(lyricsJson.trans);
        var lines = mergeTranslation(parseLrc(lrcText), trans);
        return lines.length ? { provider: 'QQ Music', synced: true, lines: addInterludes(lines) } : null;
      });
    }).catch(function () { return null; });
  }

  // 4. Kugou
  function fetchKugou(title, artist, durMs) {
    var url = 'https://krcs.kugou.com/search?ver=1&man=yes&client=mobi&keyword=' + encodeURIComponent(artist + ' - ' + title)
      + (durMs > 0 ? '&duration=' + Math.round(durMs) : '');
    return netGet(url).then(function (response) {
      if (response.status !== 200) return null;
      var json = JSON.parse(response.body);
      var cands = json && json.candidates;
      var c = closest(cands, function (x) { return { title: x.song, sec: x.duration / 1000 }; }, title, durMs / 1000);
      if (!c) return null;
      var durl = 'https://lyrics.kugou.com/download?ver=1&client=pc&id=' + encodeURIComponent(c.id) + '&accesskey=' + encodeURIComponent(c.accesskey) + '&fmt=lrc&charset=utf8';
      return netGet(durl).then(function (dr) {
        if (dr.status !== 200) return null;
        var dj = JSON.parse(dr.body);
        var lrcText = decodeBase64Utf8(dj.content);
        var lines = parseLrc(lrcText);
        return lines.length ? { provider: 'Kugou', synced: true, lines: addInterludes(lines) } : null;
      });
    }).catch(function () { return null; });
  }

  // 5. SimpMusic
  function fetchSimpMusic(title, artist, durSec) {
    var url = 'https://api-lyrics.simpmusic.org/v1/search?q=' + encodeURIComponent(title + ' ' + artist);
    return netGet(url).then(function (response) {
      if (response.status !== 200) return null;
      var json = JSON.parse(response.body);
      var list = Array.isArray(json) ? json : (json && json.data) || [];
      var pick = closest(list.filter(function (x) { return x.syncedLyrics || x.plainLyrics; }), function (x) {
        var d = Number(x.durationSeconds || x.duration || 0);
        return { title: x.songTitle || x.title, sec: d > 10000 ? d / 1000 : d, words: !!x.syncedLyrics };
      }, title, durSec);
      if (!pick) return null;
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
    return netGet(url).then(function (response) {
      if (response.status !== 200) return null;
      var json = JSON.parse(response.body);
      if (json && json.lyrics) {
        var lines = toPlainLines(json.lyrics);
        if (lines.length) return { provider: 'lyrics.ovh', synced: false, lines: lines };
      }
      return null;
    }).catch(function () { return null; });
  }

  function extractNamuLinesRaw(html) {
    if (!html || html.indexOf('가사') < 0) return null;
    var doc = new DOMParser().parseFromString(html, 'text/html');
    var headings = doc.querySelectorAll('h2, h3, h4');
    var target = findLyricsHeading(headings);
    if (!target) return null;
    var targetLevel = parseInt(target.tagName.slice(1), 10) || 3;
    var cleaned = collectLyricLines(target, targetLevel);
    if (cleaned.length < 4) return null;
    // Detect alternating foreign-original + Korean-translation layout and pair as "original || translation"
    var foreign = 0, followed = 0;
    for (var ci = 0; ci < cleaned.length - 1; ci++) {
      if (/[a-zA-Z\u3040-\u30ff]/.test(cleaned[ci]) && !/[가-힣]/.test(cleaned[ci])) {
        foreign++;
        if (/[가-힣]/.test(cleaned[ci + 1])) followed++;
      }
    }
    if (foreign >= 4 && followed >= foreign * 0.75) {
      var paired = [];
      for (var k = 0; k < cleaned.length; k++) {
        var current = cleaned[k];
        if (k + 1 < cleaned.length && /[a-zA-Z\u3040-\u30ff]/.test(current) && !/[가-힣]/.test(current) && /[가-힣]/.test(cleaned[k + 1])) {
          paired.push({ text: current, trans: cleaned[k + 1] });
          k++;
        } else {
          paired.push({ text: current, trans: '' });
        }
      }
      return paired;
    }
    return cleaned.slice(0, 180).map(function (text) { return { text: text, trans: '' }; });
  }

  function findLyricsHeading(headings) {
    var target = null;
    for (var i = 0; i < headings.length; i++) {
      var text = (headings[i].textContent || '').replace(/\[\d+\]|\[편집\]/g, '').trim();
      if (/^(\d+\.?\s*)?가사(\s*\(.*\))?$/.test(text)) { target = headings[i]; break; }
    }
    if (!target) {
      for (var j = 0; j < headings.length; j++) {
        var t2 = (headings[j].textContent || '').trim();
        if (/가사/.test(t2) && t2.length < 20) { target = headings[j]; break; }
      }
    }
    return target;
  }

  function collectLyricLines(target, targetLevel) {
    var collected = [];
    var node = target.nextElementSibling;
    for (var steps = 0; node && steps < 14; node = node.nextElementSibling, steps++) {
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
      return l.length > 0 && l.length < 180 && !/^\[접기|^펼치기|^가사\s*편집|^작사|^작곡|^편곡|^수록곡|더\s*보기|최근\s*수정|이\s*저작물/.test(l);
    });
    return cleaned;
  }

  // 7. Namuwiki (Extracts ONLY lyrics block inside the Lyrics section heading on namu.wiki)
  function extractNamuLyrics(html) {
    var list = extractNamuLinesRaw(html);
    if (!list || !list.length) return null;
    return list.map(function (x) { return { t: -1, text: x.text, trans: x.trans || '' }; });
  }

  function fetchNamuwiki(title, artist, customUrl) {
    if (customUrl) {
      try {
        var u = new URL(customUrl);
        if (u.protocol !== 'https:' || !/(\.|^)namu\.wiki$/i.test(u.hostname)) {
          return Promise.reject(new Error(L('https://namu.wiki URL만 허용됩니다')));
        }
      } catch (_) {
        return Promise.reject(new Error(L('유효한 나무위키 URL이 아닙니다')));
      }
      return netGet(customUrl, 'https://namu.wiki/').then(function (response) {
        if (response.status === 200 && response.body) {
          var lines = extractNamuLyrics(response.body);
          if (lines && lines.length) return { provider: L('나무위키'), synced: false, lines: lines };
        }
        return null;
      });
    }
    var candidates = [
      title + '(' + artist + ')',
      title + '(노래)',
      title
    ];
    function tryNext(index) {
      if (index >= candidates.length) return Promise.resolve(null);
      var url = 'https://namu.wiki/w/' + encodeURIComponent(candidates[index]);
      return netGet(url, 'https://namu.wiki/').then(function (response) {
        if (response.status === 200 && response.body) {
          var lines = extractNamuLyrics(response.body);
          if (lines && lines.length) return { provider: L('나무위키'), synced: false, lines: lines };
        }
        return tryNext(index + 1);
      }).catch(function () { return tryNext(index + 1); });
    }
    return tryNext(0);
  }

  function trackKey(track) {
    return ((track.title || '') + '|' + (track.artist || '')).toLowerCase();
  }

  // ---- Per-Track Persistent Local Lyrics & Template Importer (9.5 A1A6) ----
  var localMap = null;
  var localLoadPromise = null;

  function loadLocalMap() {
    if (localMap) return Promise.resolve(localMap);
    if (localLoadPromise) return localLoadPromise;
    localLoadPromise = window.Bridge.invoke('store.read', { name: 'local_lyrics', fallback: '{}' }).then(function (raw) {
      try {
        var o = JSON.parse(raw || '{}');
        localMap = (o && typeof o === 'object' && !Array.isArray(o)) ? o : {};
      } catch (_) { localMap = {}; }
      return localMap;
    }).catch(function () { localMap = {}; return localMap; });
    return localLoadPromise;
  }

  function saveLocalMap() {
    if (!localMap) return Promise.resolve();
    return window.Bridge.invoke('store.write', { name: 'local_lyrics', data: JSON.stringify(localMap) }).catch(function () {});
  }

  function localKeys(track) {
    if (!track) return [];
    var out = [];
    if (track.id) out.push('id:' + String(track.id));
    var mk = 'meta:' + cleanTitle(track.title || '').toLowerCase() + '|' + primaryArtist(track.artist || '').toLowerCase();
    if (mk !== 'meta:|') out.push(mk);
    return out;
  }

  function hasLocal(track) {
    if (!localMap || !track) return false;
    var ks = localKeys(track);
    for (var i = 0; i < ks.length; i++) if (localMap[ks[i]] && localMap[ks[i]].raw) return true;
    return false;
  }

  function getLocalRaw(track) {
    if (!localMap || !track) return '';
    var ks = localKeys(track);
    for (var i = 0; i < ks.length; i++) {
      if (localMap[ks[i]] && localMap[ks[i]].raw) return String(localMap[ks[i]].raw);
    }
    return '';
  }

  function parseCustomText(raw, sourceLabel) {
    var norm = String(raw || '').replace(/\r\n/g, '\n').trim();
    if (!norm) return null;
    var lines = [];
    var rows = norm.split('\n');
    var hasTags = rows.some(function (r) { return /\[\d{1,3}:\d{2}(?:[.:]\d{1,3})?\]/.test(r); });
    if (hasTags) {
      var parsed = parseLrc(norm);
      var merged = mergeSyncedPairs(lines, parsed);
      if (merged.length) {
        return { provider: sourceLabel || L('로컬 가사'), synced: true, lines: addInterludes(merged) };
      }
    }
    rows.forEach(function (r) {
      var s = r.trim();
      if (!s) return;
      var sep = s.indexOf(' || ');
      if (sep > 0) {
        var o = s.slice(0, sep).trim(), tr = s.slice(sep + 4).trim();
        if (o) lines.push({ t: -1, text: o, trans: tr });
      } else {
        lines.push({ t: -1, text: s, trans: '' });
      }
    });
    return lines.length ? { provider: sourceLabel || L('로컬 가사'), synced: false, lines: lines } : null;
  }

  function mergeSyncedPairs(lines, parsed) {
    parsed.forEach(function (line) {
      var text = line.text || '';
      var sep = text.indexOf(' || ');
      if (sep > 0) {
        lines.push({ t: line.t, text: text.slice(0, sep).trim(), trans: text.slice(sep + 4).trim(), words: null });
      } else {
        lines.push(line);
      }
    });
    // Collapse same-timestamp translation lines (e.g. LRC with bilingual pair on identical timestamp)
    var merged = [];
    for (var i = 0; i < lines.length; i++) {
      var a = lines[i];
      if (i + 1 < lines.length && Math.abs(lines[i + 1].t - a.t) <= 150) {
        var b = lines[i + 1];
        var aKo = /[가-힣]/.test(a.text), bKo = /[가-힣]/.test(b.text);
        if (!aKo && bKo) { a.trans = b.text; merged.push(a); i++; continue; }
        if (aKo && !bKo) { b.trans = a.text; merged.push(b); i++; continue; }
      }
      merged.push(a);
    }
    return merged;
  }

  function serializeEditable(result) {
    if (!result || !Array.isArray(result.lines) || !result.lines.length) return '';
    return result.lines.filter(function (line) { return line && !line.interlude && line.text; }).map(function (line) {
      var pre = '';
      if (result.synced && line.t >= 0) {
        var ms = Math.max(0, Math.round(line.t));
        var m = Math.floor(ms / 60000);
        var s = Math.floor((ms % 60000) / 1000);
        var cs = Math.floor((ms % 1000) / 10);
        pre = '[' + String(m).padStart(2, '0') + ':' + String(s).padStart(2, '0') + '.' + String(cs).padStart(2, '0') + ']';
      }
      return pre + line.text + (line.trans ? (' || ' + line.trans) : '');
    }).join('\n');
  }

  function saveLocal(track, rawText, sourceLabel) {
    if (!track) return Promise.resolve(false);
    var parsed = parseCustomText(rawText, sourceLabel || L('로컬 가사'));
    if (!parsed || !parsed.lines.length) return Promise.resolve(false);
    return loadLocalMap().then(function (m) {
      var ks = localKeys(track);
      if (!ks.length) return false;
      m[ks[0]] = {
        raw: String(rawText || '').replace(/\r\n/g, '\n').trim(),
        src: sourceLabel || L('로컬 가사'),
        title: track.title || '', artist: track.artist || '',
        updatedAt: Date.now()
      };
      memCache.set(trackKey(track), { res: parsed, at: Date.now() });
      lyricsGen++;
      return saveLocalMap().then(function () { return true; });
    });
  }

  // ---------------------------------------------------------------- B1C9: own lyrics in the backup
  /** The phone's name for a song that is not a file: Lyrics.localTrackKeys in the Android app. */
  function phoneMetaKey(title, artist) {
    var plain = function (s) { return s.toLowerCase().replace(/[^\p{L}\p{N}]/gu, ''); };
    var name = String(title || '');
    var clean = name.replace(/\s*[(\[](feat\.?|ft\.?|with|prod\.?|ver\.?|version|remaster|live|ost|from\s)[^)\]]*[)\]]/gi, '')
      .replace(/\s+-\s+.*(remaster|version|edit|live|mix|mono|stereo|ver\.).*$/i, '').trim() || name;
    var first = String(artist || '');
    [',', '&'].forEach(function (cut) { var i = first.indexOf(cut); if (i > 0) first = first.slice(0, i); });
    return plain(clean) ? 'meta:' + plain(first) + '|' + plain(clean) : '';
  }

  /** Every song's own lyrics as {key, data}; the host names the file after the key, like the phone does. */
  function exportOwn() {
    return loadLocalMap().then(function (m) {
      var here = new Map(((window.LocalMusic && window.LocalMusic.rawTracks) || []).map(function (t) { return ['id:' + t.id, t]; }));
      return Object.keys(m).map(function (k) {
        var e = m[k], song = here.get(k);
        if (!e || !e.raw) return null;
        var title = (song && song.title) || e.title || '', artist = (song && song.artist) || e.artist || '';
        var key = song ? k : phoneMetaKey(title, artist);
        if (!key) return null;   // saved before B1C9 for a song that is not here: nothing says whose it is
        var data = { raw: e.raw, src: e.src || L('로컬 가사'), title: title, artist: artist, updatedAt: e.updatedAt || 0 };
        if (e.words) data.words = e.words;
        return { key: key, data: JSON.stringify(data) };
      }).filter(Boolean);
    });
  }

  /** Adds a backup's own lyrics; the newer of two versions of a song stays. Returns how many were added. */
  function mergeOwn(texts) {
    return loadLocalMap().then(function (m) {
      var added = 0;
      (texts || []).forEach(function (text) {
        var o = null;
        try { o = JSON.parse(text); } catch (_) {}
        if (!o || typeof o.raw !== 'string' || !o.raw.trim() || !o.title) return;
        var song = window.LocalMusic && window.LocalMusic.find(o.title, o.artist);
        var key = localKeys(song || { title: String(o.title), artist: String(o.artist || '') })[0];
        if (!key || (m[key] && (m[key].updatedAt || 0) >= (Number(o.updatedAt) || 0))) return;
        m[key] = { raw: o.raw, src: String(o.src || L('로컬 가사')), title: String(o.title), artist: String(o.artist || ''), updatedAt: Number(o.updatedAt) || 0 };
        if (Array.isArray(o.words)) m[key].words = o.words;
        added++;
      });
      if (!added) return 0;
      memCache.clear();
      lyricsGen++;
      return saveLocalMap().then(function () { return added; });
    });
  }

  function deleteLocal(track) {
    if (!track) return Promise.resolve(false);
    return loadLocalMap().then(function (m) {
      var removed = false;
      localKeys(track).forEach(function (k) {
        if (Object.prototype.hasOwnProperty.call(m, k)) { delete m[k]; removed = true; }
      });
      memCache.delete(trackKey(track));
      lyricsGen++;
      return saveLocalMap().then(function () { return removed; });
    });
  }

  function fetchTemplate(providerId, title, artist, customUrl, curResult, trackDurMs) {
    var tStr = String(title || '').trim();
    var aStr = primaryArtist(artist || '');
    var urlStr = String(customUrl || '').trim();
    if (providerId === 'current') {
      return currentTemplate(curResult);
    }
    var p;
    var labelMap = { namuwiki: L('나무위키'), lrclib: 'LRCLIB', netease: 'NetEase', qq: 'QQ Music', kugou: 'Kugou', simpmusic: 'SimpMusic' };
    if (providerId === 'namuwiki') p = fetchNamuwiki(cleanTitle(tStr), aStr, urlStr);
    else if (providerId === 'lrclib') p = fetchLrclib(cleanTitle(tStr), aStr, '', (trackDurMs || 0) / 1000);
    else if (providerId === 'netease') p = fetchNetease(cleanTitle(tStr), aStr, (trackDurMs || 0) / 1000);
    else if (providerId === 'qq') p = fetchQq(cleanTitle(tStr), aStr, (trackDurMs || 0) / 1000);
    else if (providerId === 'kugou') p = fetchKugou(cleanTitle(tStr), aStr, trackDurMs || 0);
    else if (providerId === 'simpmusic') p = fetchSimpMusic(cleanTitle(tStr), aStr, (trackDurMs || 0) / 1000);
    else p = Promise.resolve(null);

    return p.then(function (result) {
      if (!result || !result.lines || !result.lines.length) {
        return { ok: false, rawText: '', providerLabel: labelMap[providerId] || providerId, lineCount: 0, synced: false, hasTrans: false };
      }
      var rawText = serializeEditable(result);
      var lineCount = result.lines.filter(function (x) { return !x.interlude; }).length;
      var hasTrans = result.lines.some(function (x) { return !!x.trans; });
      return {
        ok: true,
        rawText: rawText,
        providerLabel: result.provider || labelMap[providerId] || providerId,
        lineCount: lineCount,
        synced: !!result.synced,
        hasTrans: hasTrans
      };
    }).catch(function (err) {
      return { ok: false, rawText: '', providerLabel: labelMap[providerId] || providerId, lineCount: 0, synced: false, hasTrans: false, error: err && err.message };
    });
  }

  function currentTemplate(curResult) {
    var text = serializeEditable(curResult);
    var count = (curResult && curResult.lines || []).filter(function (x) { return !x.interlude; }).length;
    return Promise.resolve({
      ok: !!text,
      rawText: text,
      providerLabel: (curResult && curResult.provider) || L('현재 가사'),
      lineCount: count,
      synced: !!(curResult && curResult.synced),
      hasTrans: !!(curResult && curResult.lines && curResult.lines.some(function (x) { return !!x.trans; }))
    });
  }

  // ---------------------------------------------------------------- B1A1/B1A2: providers, saved lyrics, source pick
  var PROVIDERS = [
    { id: 'embedded', name: L('파일 내장 가사') },
    { id: 'lrcred', name: 'lrc.red', word: true },
    { id: 'bini', name: 'BiniLyrics', word: true },
    { id: 'better', name: 'BetterLyrics', word: true },
    { id: 'portato', name: 'BetterLyrics Portato', word: true },
    { id: 'lyricsplus', name: 'LyricsPlus', word: true },
    { id: 'lrclib', name: 'LRCLIB' },
    { id: 'netease', name: 'NetEase Cloud Music' },
    { id: 'qq', name: 'QQ Music' },
    { id: 'kugou', name: 'Kugou Lyrics' },
    { id: 'simpmusic', name: 'SimpMusic Lyrics' },
    { id: 'unison', name: 'Unison' },
    { id: 'namuwiki', name: L('나무위키'), defOff: true },
    { id: 'genius', name: 'Genius' },
    { id: 'lyricsovh', name: 'lyrics.ovh' }
  ];
  function providerOn(id) {
    var en = (window.Bridge.prefs.lyricsProviders || {});
    var p = PROVIDERS.find(function (x) { return x.id === id; });
    return p && p.defOff ? en[id] === true : en[id] !== false;
  }
  function runProvider(id, track) {
    var title = cleanTitle(track.title), artist = primaryArtist(window.LocalMusic.knownArtist(track.artist)), album = track.album || '';
    var durMs = Number(track.duration || 0), S = window.LyricsSources;
    // the title alone finds other people's songs: only a source that also tells the length may answer
    if (!artist && id !== 'embedded') return id === 'lrclib' ? fetchByLength(title, durMs / 1000) : Promise.resolve(null);
    switch (id) {
      case 'embedded': return fetchEmbedded(track);
      case 'lrcred': return S.lrcRed(track.id, title, artist, durMs);
      case 'bini': return S.bini(track.id, title, artist, album, durMs);
      case 'better': return S.betterLyrics(title, artist, album, durMs, false);
      case 'portato': return S.betterLyrics(title, artist, album, durMs, true);
      case 'lyricsplus': return S.lyricsPlus(track.id, title, artist, album, durMs);
      case 'unison': return S.unison(title, artist, album, durMs);
      case 'genius': return S.genius(title, artist);
      case 'lrclib': return fetchLrclib(title, artist, album, durMs / 1000);
      case 'netease': return fetchNetease(title, artist, durMs / 1000);
      case 'qq': return fetchQq(title, artist, durMs / 1000);
      case 'kugou': return fetchKugou(title, artist, durMs);
      case 'simpmusic': return fetchSimpMusic(title, artist, durMs / 1000);
      case 'namuwiki': return fetchNamuwiki(title, artist, '');
      case 'lyricsovh': return fetchLyricsOvh(title, artist);
    }
    return Promise.resolve(null);
  }
  function wordSynced(r) { return !!(r && r.synced && r.lines && r.lines.some(function (l) { return l.words && l.words.length; })); }

  // saved lyrics: kept in localStorage (LRU), shown at once next time without a lookup
  var SAVED_KEY = 'prism_lyrics_saved_v1', SAVED_MAX = 600;
  var savedMap = null;
  function keepOn() { return window.Bridge.prefs.lyricsKeep !== false; }
  function loadSaved() {
    if (savedMap) return savedMap;
    try { savedMap = JSON.parse(localStorage.getItem(SAVED_KEY) || '{}') || {}; } catch (e) { savedMap = {}; }
    return savedMap;
  }
  var saveTimer = 0;
  function persistSaved() {
    if (saveTimer) return;
    saveTimer = setTimeout(function () {
      saveTimer = 0;
      var m = loadSaved(), keys = Object.keys(m);
      if (keys.length > SAVED_MAX) {
        keys.sort(function (a, b) { return (m[a].at || 0) - (m[b].at || 0); });
        keys.slice(0, keys.length - SAVED_MAX).forEach(function (k) { delete m[k]; });
      }
      try { localStorage.setItem(SAVED_KEY, JSON.stringify(m)); }
      catch (e) { // storage full: drop the older half and try once more
        keys = Object.keys(m).sort(function (a, b) { return (m[a].at || 0) - (m[b].at || 0); });
        keys.slice(0, Math.floor(keys.length / 2)).forEach(function (k) { delete m[k]; });
        try { localStorage.setItem(SAVED_KEY, JSON.stringify(m)); } catch (e2) {}
      }
    }, 800);
  }
  function savedGet(key) {
    if (!keepOn()) return null;
    var e = loadSaved()[key];
    if (!e || !e.res) return null;
    e.at = Date.now();
    return e.res;
  }
  function savedPut(key, result) {
    if (!keepOn() || !result) return;
    loadSaved()[key] = { res: result, at: Date.now() };
    persistSaved();
  }
  function savedClear() { savedMap = {}; try { localStorage.removeItem(SAVED_KEY); } catch (e) {} }

  function pickedProvider(track) { var m = window.Bridge.prefs.lyricsPicks || {}; return m[trackKey(track)] || null; }
  function setPicked(track, id) {
    var m = window.Bridge.prefs.lyricsPicks || (window.Bridge.prefs.lyricsPicks = {});
    if (!id || id === 'auto') delete m[trackKey(track)]; else m[trackKey(track)] = id;
    window.Bridge.savePrefs();
  }

  /** Synchronous: the user's local lyrics are async, so this only answers from memory / saved lyrics. */
  function cachedNow(track) {
    if (!track || !track.title) return null;
    var key = trackKey(track);
    var c = memCache.get(key);
    if (c && c.res) return c.res;
    var s = savedGet(key);
    if (s) { memCache.set(key, { res: s, at: Date.now() }); return s; }
    return null;
  }

  function fetchEmbedded(track) {
    if (!track || track.source !== 'local' || !track.rawId || track.shareUrl) return Promise.resolve(null);
    return window.Bridge.invoke('lyrics.embedded', { id: track.rawId }).then(function (r) {
      if (!r || !r.ok || !r.text) return null;
      var label = r.kind === 'sidecar' ? L('LRC 파일') : L('파일 내장 가사');
      var parsed = parseCustomText(r.text, label);
      return (parsed && parsed.lines && parsed.lines.length) ? parsed : null;
    }).catch(function () { return null; });
  }

  function fetchLyrics(track, forceRefresh) {
    if (!track || !track.title) return Promise.resolve(null);
    return loadLocalMap().then(function (m) {
      var ks = localKeys(track);
      for (var li = 0; li < ks.length; li++) {
        var entry = m[ks[li]];
        if (entry && entry.raw) {
          var locRes = parseCustomText(entry.raw, entry.src || L('로컬 가사'));
          if (locRes && locRes.lines && locRes.lines.length) return locRes;
        }
      }
      var picked = pickedProvider(track);
      var prio = window.Bridge.prefs.lyricsPriority || 'auto';
      var tryEmbedded = track.source === 'local' && !picked && prio === 'auto' && providerOn('embedded');
      var embP = tryEmbedded ? fetchEmbedded(track) : Promise.resolve(null);
      return embP.then(function (embRes) {
        if (embRes) return embRes;
        if (window.Bridge.prefs.lyricsOnline === false) return null;
        var key = trackKey(track);
        if (!forceRefresh && memCache.has(key)) {
          var cached = memCache.get(key);
          if (cached && cached.res) return cached.res;
          if (cached && !cached.res && Date.now() - cached.at < NEG_TTL) return null;
          memCache.delete(key);
        }
        if (!forceRefresh) {
          var saved = savedGet(key);
          if (saved) { memCache.set(key, { res: saved, at: Date.now() }); return saved; }
        }

        var reqGen = lyricsGen;
        if (picked) {
          return runProvider(picked, track).then(function (r) {
            if (reqGen !== lyricsGen) return null;
            if (r && r.lines && r.lines.length) { memCache.set(key, { res: r, at: Date.now() }); savedPut(key, r); return r; }
            return autoChain(track, key, reqGen);
          }).catch(function () { return autoChain(track, key, reqGen); });
        }
        return autoChain(track, key, reqGen);
      });
    });
  }

  function autoChain(track, key, reqGen) {
    var prio = window.Bridge.prefs.lyricsPriority || 'auto';
    function done(result) {
      if (reqGen !== lyricsGen) return null;
      memCache.set(key, { res: result, at: Date.now() });
      if (result) savedPut(key, result);
      return result;
    }
    // 0) word / syllable-timed sources asked together, taken in their order (Bini first: its ISRC helps the rest)
    var wordIds = PROVIDERS.filter(function (p) { return p.word && providerOn(p.id) && p.id !== prio; }).map(function (p) { return p.id; });
    var stage0 = Promise.resolve(null);
    if (wordIds.length && (prio === 'auto' || !prio)) {
      stage0 = raceWordSources(track, wordIds);
    }
    return stage0.then(function (w) {
      if (reqGen !== lyricsGen) return null;
      if (w) return done(w);
      var chain = PROVIDERS.filter(function (p) { return !p.word && providerOn(p.id); }).map(function (p) { return p.id; });
      if (prio && prio !== 'auto') { chain = chain.filter(function (id) { return id !== prio; }); chain.unshift(prio); }
      var bestPlain = null;
      function run(i) {
        if (reqGen !== lyricsGen) return Promise.resolve(null);
        if (i >= chain.length) return Promise.resolve(done(bestPlain));
        return runProvider(chain[i], track).then(function (result) {
          if (reqGen !== lyricsGen) return null;
          if (result && result.lines && result.lines.length) {
            if (prio === chain[i] || result.synced) return done(result);
            if (!bestPlain) bestPlain = result;
          }
          return run(i + 1);
        }).catch(function () { return run(i + 1); });
      }
      return run(0);
    });
  }

  function raceWordSources(track, wordIds) {
    var stage0;
    var biniFirst = wordIds.indexOf('bini') >= 0 ? runProvider('bini', track).catch(function () { return null; }) : Promise.resolve(null);
    stage0 = biniFirst.then(function (b) {
      var rest = wordIds.filter(function (id) { return id !== 'bini'; });
      var ps = rest.map(function (id) { return runProvider(id, track).catch(function () { return null; }); });
      return Promise.all(ps).then(function (rs) {
        var order = ['lrcred', 'bini', 'better', 'lyricsplus', 'portato'];
        var got = { bini: b };
        rest.forEach(function (id, i) { got[id] = rs[i]; });
        for (var i = 0; i < order.length; i++) if (wordSynced(got[order[i]])) return got[order[i]];
        return null;
      });
    });
    return stage0;
  }

  /** The lyrics pane's source picker: one provider (remembered for this song), or 'auto'. */
  // B1A2: ask every switched-on source at once so the picker only lists the ones that have this song
  var probeCache = new Map();
  function probed(track) { return track ? (probeCache.get(trackKey(track)) || null) : null; }
  function probe(track) {
    if (!track) return Promise.resolve({});
    var key = trackKey(track);
    if (probeCache.has(key)) return Promise.resolve(probeCache.get(key));
    var list = PROVIDERS.filter(function (p) { return providerOn(p.id); });
    var found = {};
    var jobs = list.map(function (p) {
      return Promise.race([
        runProvider(p.id, track).catch(function () { return null; }),
        new Promise(function (result) { setTimeout(function () { result(null); }, 9000); })
      ]).then(function (r) { if (r && r.lines && r.lines.length) found[p.id] = r; });
    });
    return Promise.all(jobs).then(function () {
      probeCache.set(key, found);
      if (probeCache.size > 6) probeCache.delete(probeCache.keys().next().value);
      return found;
    });
  }

  function fetchFrom(track, id) {
    if (!track) return Promise.resolve(null);
    var key = trackKey(track);
    var pr = probeCache.get(key);
    if (pr && id && id !== 'auto' && pr[id]) {
      setPicked(track, id);
      lyricsGen++;
      memCache.set(key, { res: pr[id], at: Date.now() }); savedPut(key, pr[id]);
      return Promise.resolve(pr[id]);
    }
    setPicked(track, id);
    memCache.delete(key);
    var saved = loadSaved(); if (saved[key]) { delete saved[key]; persistSaved(); }
    if (!id || id === 'auto') return fetchLyrics(track, true);
    lyricsGen++;
    var gen = lyricsGen;
    return runProvider(id, track).then(function (r) {
      if (gen !== lyricsGen) return null;
      if (r && r.lines && r.lines.length) { memCache.set(key, { res: r, at: Date.now() }); savedPut(key, r); return r; }
      return null;
    }).catch(function () { return null; });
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

  // ---------------------------------------------------------------- B1D7: songs by words of their lyrics
  /** Lower case, one space between words, without punctuation: "Don't stop," is found by "dont stop". */
  function plainWords(s) { return String(s || '').toLowerCase().replace(/[\p{P}\p{S}]+/gu, '').replace(/\s+/g, ' ').trim(); }

  /** Among the lyrics kept here (shown before, or the listener's own): [{track, line}]. */
  function searchKept(query) {
    var want = plainWords(query);
    if (want.length < 2) return Promise.resolve([]);
    return loadLocalMap().then(function (own) {
      var songs = new Map(), byId = new Map();
      ((window.Recap && window.Recap.events) || []).forEach(function (e) {
        if (e && e.title && e.source && e.source !== 'local') songs.set(trackKey(e), e);
      });
      window.LocalMusic.tracks.forEach(function (t) { songs.set(trackKey(t), t); byId.set('id:' + t.id, t); });
      var out = [], shown = new Set();
      function add(song, lines) {
        if (!song || out.length >= 20) return;
        var line = lines.find(function (l) { return plainWords(l).indexOf(want) >= 0; });
        if (line) out.push({ track: song.ts ? window.Recap.songOf(song) : song, line: line.trim() });
      }
      Object.keys(own).forEach(function (k) {
        var e = own[k], song = e && e.raw && (byId.get(k) || songs.get(trackKey(e)));
        if (!song) return;
        shown.add(trackKey(song));   // the kept lyrics of a service are not what this song shows
        add(song, e.raw.replace(/[\[<][0-9:.]+[\]>]/g, '').split('\n'));
      });
      var kept = keepOn() ? loadSaved() : {};
      Object.keys(kept).forEach(function (k) {
        var lines = kept[k] && kept[k].res && kept[k].res.lines;
        if (!lines || shown.has(k)) return;
        add(songs.get(k), lines.reduce(function (all, l) { return all.concat(l.text || '', l.trans || ''); }, []));
      });
      return out;
    });
  }

  window.Lyrics = {
    search: searchKept,
    fetch: fetchLyrics,
    loadLocalMap: loadLocalMap,
    exportOwn: exportOwn,
    mergeOwn: mergeOwn,
    hasLocal: hasLocal,
    getLocalRaw: getLocalRaw,
    saveLocal: saveLocal,
    deleteLocal: deleteLocal,
    parseCustomText: parseCustomText,
    serializeEditable: serializeEditable,
    fetchTemplate: fetchTemplate,
    getOffset: getOffset,
    adjustOffset: adjustOffset,
    clearCache: function () { lyricsGen++; memCache.clear(); probeCache.clear(); savedClear(); },
    cachedNow: cachedNow,
    fetchFrom: fetchFrom,
    probe: probe,
    probed: probed,
    pickedProvider: pickedProvider,
    providers: function () { return PROVIDERS.filter(function (p) { return providerOn(p.id); }); },
    allProviders: function () { return PROVIDERS.slice(); },
    providerOn: providerOn
  };
  window.LyricsParse = { closest: closest, cleanTitle: cleanTitle, parseLrc: parseLrc, toPlainLines: toPlainLines, addInterludes: addInterludes };
})();
