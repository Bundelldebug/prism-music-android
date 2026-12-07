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

  function extractNamuLinesRaw(html) {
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
        var cur = cleaned[k];
        if (k + 1 < cleaned.length && /[a-zA-Z\u3040-\u30ff]/.test(cur) && !/[가-힣]/.test(cur) && /[가-힣]/.test(cleaned[k + 1])) {
          paired.push({ text: cur, trans: cleaned[k + 1] });
          k++;
        } else {
          paired.push({ text: cur, trans: '' });
        }
      }
      return paired;
    }
    return cleaned.slice(0, 180).map(function (text) { return { text: text, trans: '' }; });
  }

  // 7. Namuwiki (Extracts ONLY lyrics block inside the Lyrics section heading on namu.wiki)
  function extractNamuLyrics(html) {
    var arr = extractNamuLinesRaw(html);
    if (!arr || !arr.length) return null;
    return arr.map(function (x) { return { t: -1, text: x.text, trans: x.trans || '' }; });
  }

  function fetchNamuwiki(title, artist, customUrl) {
    if (customUrl) {
      try {
        var u = new URL(customUrl);
        if (u.protocol !== 'https:' || !/(\.|^)namu\.wiki$/i.test(u.hostname)) {
          return Promise.reject(new Error('https://namu.wiki URL만 허용됩니다'));
        }
      } catch (_) {
        return Promise.reject(new Error('유효한 나무위키 URL이 아닙니다'));
      }
      return netGet(customUrl, 'https://namu.wiki/').then(function (r) {
        if (r.status === 200 && r.body) {
          var lines = extractNamuLyrics(r.body);
          if (lines && lines.length) return { provider: '나무위키', synced: false, lines: lines };
        }
        return null;
      });
    }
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

  // ---- Machine translation (port of Android LyricsTranslate.java; off by default) ----
  // Only lines whose source has no translation of its own are translated, into the app's
  // language, and labelled with the engine. Keys live in the DPAPI vault, POSTs go through
  // the net.post bridge (host-allowlisted in MediaServer.NetPost).
  var MT_LABEL = { deepl: 'DeepL', google: 'Google Cloud Translation', papago: 'Papago (NAVER Cloud)' };
  var RE_LETTER = /[\p{L}]/u;

  function mtEngine() {
    var e = window.Bridge.prefs.lyricsMtEngine || 'off';
    return MT_LABEL[e] ? e : 'off';
  }

  function mtEnabled() { return mtEngine() !== 'off'; }

  // "ko" / "en" / "ja" — the app's language (other languages: English)
  function mtTarget() {
    var l = (window.I18n && window.I18n.lang) || 'en';
    return (l === 'ko' || l === 'ja') ? l : 'en';
  }

  function isLetter(ch) {
    return ch.length === 1 && RE_LETTER.test(ch);
  }

  // True when the line is already mostly in the target language's script
  function alreadyIn(s, lang) {
    var letters = 0, hit = 0;
    for (var i = 0; i < s.length; i++) {
      var ch = s.charAt(i);
      if (!isLetter(ch)) continue;
      letters++;
      var c = ch.charCodeAt(0);
      if (lang === 'ko') { if (c >= 0xAC00 && c <= 0xD7A3) hit++; }
      else if (lang === 'ja') { if ((c >= 0x3040 && c <= 0x30FF) || (c >= 0x4E00 && c <= 0x9FFF)) hit++; }
      else if (c < 0x250) hit++;
    }
    return letters > 0 && hit * 2 > letters;
  }

  function hasLetters(s) {
    for (var i = 0; i < s.length; i++) if (isLetter(s.charAt(i))) return true;
    return false;
  }

  // Script of the source text (Papago needs an explicit source language)
  function guessLang(lines) {
    var kana = 0, hangul = 0, han = 0, latin = 0;
    for (var li = 0; li < lines.length; li++) {
      var s = lines[li];
      for (var i = 0; i < s.length; i++) {
        var c = s.charCodeAt(i);
        if (c >= 0x3040 && c <= 0x30FF) kana++;
        else if (c >= 0xAC00 && c <= 0xD7A3) hangul++;
        else if (c >= 0x4E00 && c <= 0x9FFF) han++;
        else if (c < 0x250 && isLetter(s.charAt(i))) latin++;
      }
    }
    if (kana > 0 && kana + han >= latin) return 'ja';
    if (hangul > latin && hangul > han) return 'ko';
    if (han > latin) return 'zh';
    return 'en';
  }

  function mtVaultGet(key) {
    return window.Bridge.invoke('vault.get', { key: key }).then(function (v) {
      return String(v == null ? '' : v).trim();
    });
  }

  function mtPost(url, headers, body, contentType) {
    return window.Bridge.invoke('net.post', {
      url: url, headers: headers || {}, body: body,
      contentType: contentType || 'application/json; charset=utf-8'
    }).then(function (r) {
      if (!r || r.status !== 200) throw new Error('HTTP ' + (r ? r.status : '?'));
      return String(r.body || '');
    });
  }

  // DeepL: 50 lines per call; free keys (":fx") go to api-free.deepl.com
  function mtDeepl(src, target) {
    return mtVaultGet('mt_deepl_key').then(function (k) {
      if (!k) return null;
      var host = k.slice(-3) === ':fx' ? 'https://api-free.deepl.com' : 'https://api.deepl.com';
      var out = [];
      function batch(i) {
        if (i >= src.length) return Promise.resolve(out);
        var part = src.slice(i, i + 50);
        return mtPost(host + '/v2/translate', { Authorization: 'DeepL-Auth-Key ' + k },
          JSON.stringify({ text: part, target_lang: target.toUpperCase() })).then(function (body) {
            var res = JSON.parse(body);
            var a = res && res.translations;
            if (!Array.isArray(a)) throw new Error('bad response');
            for (var j = 0; j < a.length; j++) out.push(a[j] && a[j].text != null ? String(a[j].text) : '');
            return batch(i + 50);
          });
      }
      return batch(0);
    });
  }

  // Google Cloud Translation v2: 100 lines per call, key in a header (not the URL)
  function mtGoogle(src, target) {
    return mtVaultGet('mt_google_key').then(function (k) {
      if (!k) return null;
      var out = [];
      function batch(i) {
        if (i >= src.length) return Promise.resolve(out);
        var part = src.slice(i, i + 100);
        return mtPost('https://translation.googleapis.com/language/translate/v2', { 'X-Goog-Api-Key': k },
          JSON.stringify({ q: part, target: target, format: 'text' })).then(function (body) {
            var res = JSON.parse(body);
            var a = res && res.data && res.data.translations;
            if (!Array.isArray(a)) throw new Error('bad response');
            for (var j = 0; j < a.length; j++) out.push(a[j] && a[j].translatedText != null ? String(a[j].translatedText) : '');
            return batch(i + 100);
          });
      }
      return batch(0);
    });
  }

  // NAVER Cloud Papago: one text per call — lines go as one newline-joined text (< 4800 chars),
  // and a batch whose translation changed line count is discarded (no misaligned lyrics).
  function mtPapago(src, target) {
    return Promise.all([mtVaultGet('mt_papago_id'), mtVaultGet('mt_papago_secret')]).then(function (ks) {
      var id = ks[0], secret = ks[1];
      if (!id || !secret) return null;
      var source = guessLang(src);
      if (source === 'zh') source = 'zh-CN';
      var out = [];
      var i = 0;
      function call() {
        if (i >= src.length) return Promise.resolve(out);
        var sb = '', start = i;
        while (i < src.length && sb.length + src[i].length + 1 < 4800) {
          if (sb.length > 0) sb += '\n';
          sb += src[i]; i++;
        }
        if (i === start) { sb = src[i].slice(0, Math.min(4800, src[i].length)); i++; }
        var form = 'source=' + encodeURIComponent(source) + '&target=' + encodeURIComponent(target)
          + '&text=' + encodeURIComponent(sb);
        return mtPost('https://papago.apigw.ntruss.com/nmt/v1/translation',
          { 'X-NCP-APIGW-API-KEY-ID': id, 'X-NCP-APIGW-API-KEY': secret },
          form, 'application/x-www-form-urlencoded; charset=UTF-8').then(function (body) {
            var res = JSON.parse(body);
            var text = res && res.message && res.message.result && res.message.result.translatedText;
            if (text == null) throw new Error('bad response');
            var lines = String(text).split('\n');
            if (lines.length !== i - start) return null; // line count changed: don't misalign translations
            for (var j = 0; j < lines.length; j++) out.push(lines[j]);
            return call();
          });
      }
      return call();
    });
  }

  function hasTranslations(res) {
    return !!(res && res.lines && res.lines.some(function (ln) { return !!ln.trans; }));
  }

  /** Translates res's lines in place (into ln.trans); resolves true if anything was translated. */
  function mtTranslate(res) {
    if (!res || !res.lines || !res.lines.length) return Promise.resolve(false);
    var e = mtEngine(), target = mtTarget();
    if (e === 'off') return Promise.resolve(false);
    // unique lines that aren't already in the target language
    var todo = new Map();
    res.lines.forEach(function (ln) {
      var t = String(ln.text == null ? '' : ln.text).trim();
      if (t.length < 2 || alreadyIn(t, target) || !hasLetters(t)) return;
      todo.set(t, null);
    });
    if (!todo.size) return Promise.resolve(false);
    var src = Array.from(todo.keys());
    var run = e === 'deepl' ? mtDeepl(src, target) : e === 'google' ? mtGoogle(src, target) : mtPapago(src, target);
    return run.then(function (out) {
      if (!out || out.length !== src.length) return false;
      var any = false;
      for (var i = 0; i < src.length; i++) todo.set(src[i], out[i]);
      res.lines.forEach(function (ln) {
        var t = String(ln.text == null ? '' : ln.text).trim();
        var tr = todo.get(t);
        if (tr == null) return;
        var trt = String(tr).trim();
        if (trt && trt.toLowerCase() !== t.toLowerCase()) { ln.trans = trt; any = true; }
      });
      if (any) res.transEngine = MT_LABEL[e];
      return any;
    }).catch(function () { return false; });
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
    var hasTags = rows.some(function (r) { return /\[\d{1,3}:\d{2}(?:\.\d{1,3})?\]/.test(r); });
    if (hasTags) {
      var parsed = parseLrc(norm);
      parsed.forEach(function (ln) {
        var txt = ln.text || '';
        var sep = txt.indexOf(' || ');
        if (sep > 0) {
          lines.push({ t: ln.t, text: txt.slice(0, sep).trim(), trans: txt.slice(sep + 4).trim(), words: null });
        } else {
          lines.push(ln);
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
      if (merged.length) {
        return { provider: sourceLabel || '로컬 가사', synced: true, lines: addInterludes(merged) };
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
    return lines.length ? { provider: sourceLabel || '로컬 가사', synced: false, lines: lines } : null;
  }

  function serializeEditable(res) {
    if (!res || !Array.isArray(res.lines) || !res.lines.length) return '';
    return res.lines.filter(function (ln) { return ln && !ln.interlude && ln.text; }).map(function (ln) {
      var pre = '';
      if (res.synced && ln.t >= 0) {
        var ms = Math.max(0, Math.round(ln.t));
        var m = Math.floor(ms / 60000);
        var s = Math.floor((ms % 60000) / 1000);
        var cs = Math.floor((ms % 1000) / 10);
        pre = '[' + String(m).padStart(2, '0') + ':' + String(s).padStart(2, '0') + '.' + String(cs).padStart(2, '0') + ']';
      }
      return pre + ln.text + (ln.trans ? (' || ' + ln.trans) : '');
    }).join('\n');
  }

  function saveLocal(track, rawText, sourceLabel) {
    if (!track) return Promise.resolve(false);
    var parsed = parseCustomText(rawText, sourceLabel || '로컬 가사');
    if (!parsed || !parsed.lines.length) return Promise.resolve(false);
    return loadLocalMap().then(function (m) {
      var ks = localKeys(track);
      if (!ks.length) return false;
      m[ks[0]] = {
        raw: String(rawText || '').replace(/\r\n/g, '\n').trim(),
        src: sourceLabel || '로컬 가사',
        updatedAt: Date.now()
      };
      memCache.set(trackKey(track), { res: parsed, at: Date.now() });
      lyricsGen++;
      return saveLocalMap().then(function () { return true; });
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
      var txt = serializeEditable(curResult);
      var cnt = (curResult && curResult.lines || []).filter(function (x) { return !x.interlude; }).length;
      return Promise.resolve({
        ok: !!txt,
        rawText: txt,
        providerLabel: (curResult && curResult.provider) || '현재 가사',
        lineCount: cnt,
        synced: !!(curResult && curResult.synced),
        hasTrans: !!(curResult && curResult.lines && curResult.lines.some(function (x) { return !!x.trans; }))
      });
    }
    var p;
    var labelMap = { namuwiki: '나무위키', lrclib: 'LRCLIB', netease: 'NetEase', qq: 'QQ Music', kugou: 'Kugou', simpmusic: 'SimpMusic' };
    if (providerId === 'namuwiki') p = fetchNamuwiki(cleanTitle(tStr), aStr, urlStr);
    else if (providerId === 'lrclib') p = fetchLrclib(cleanTitle(tStr), aStr, '', (trackDurMs || 0) / 1000);
    else if (providerId === 'netease') p = fetchNetease(cleanTitle(tStr), aStr);
    else if (providerId === 'qq') p = fetchQq(cleanTitle(tStr), aStr);
    else if (providerId === 'kugou') p = fetchKugou(cleanTitle(tStr), aStr, trackDurMs || 0);
    else if (providerId === 'simpmusic') p = fetchSimpMusic(cleanTitle(tStr), aStr);
    else p = Promise.resolve(null);

    return p.then(function (res) {
      if (!res || !res.lines || !res.lines.length) {
        return { ok: false, rawText: '', providerLabel: labelMap[providerId] || providerId, lineCount: 0, synced: false, hasTrans: false };
      }
      var rawText = serializeEditable(res);
      var lineCount = res.lines.filter(function (x) { return !x.interlude; }).length;
      var hasTrans = res.lines.some(function (x) { return !!x.trans; });
      return {
        ok: true,
        rawText: rawText,
        providerLabel: res.provider || labelMap[providerId] || providerId,
        lineCount: lineCount,
        synced: !!res.synced,
        hasTrans: hasTrans
      };
    }).catch(function (err) {
      return { ok: false, rawText: '', providerLabel: labelMap[providerId] || providerId, lineCount: 0, synced: false, hasTrans: false, error: err && err.message };
    });
  }

  function fetchLyrics(track, forceRefresh) {
    if (!track || !track.title) return Promise.resolve(null);
    return loadLocalMap().then(function (m) {
      var ks = localKeys(track);
      for (var li = 0; li < ks.length; li++) {
        var entry = m[ks[li]];
        if (entry && entry.raw) {
          var locRes = parseCustomText(entry.raw, entry.src || '로컬 가사');
          if (locRes && locRes.lines && locRes.lines.length) return locRes;
        }
      }
      if (window.Bridge.prefs.lyricsOnline === false) return null;
      var key = trackKey(track);
      if (!forceRefresh && memCache.has(key)) {
        var cached = memCache.get(key);
        if (cached && cached.res) return cached.res;
        if (cached && !cached.res && Date.now() - cached.at < NEG_TTL) return null;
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
        { id: 'namuwiki', on: enabled.namuwiki === true, fn: function () { return fetchNamuwiki(title, artist, ''); } },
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
      // machine translation: only where the source has no translation of its own (port of Android Lyrics.java)
      return run(0).then(function (res) {
        if (!res || !mtEnabled() || hasTranslations(res)) return res;
        return mtTranslate(res).then(function () { return res; });
      });
    });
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
    loadLocalMap: loadLocalMap,
    hasLocal: hasLocal,
    getLocalRaw: getLocalRaw,
    saveLocal: saveLocal,
    deleteLocal: deleteLocal,
    parseCustomText: parseCustomText,
    serializeEditable: serializeEditable,
    fetchTemplate: fetchTemplate,
    getOffset: getOffset,
    adjustOffset: adjustOffset,
    clearCache: function () { lyricsGen++; memCache.clear(); }
  };
})();
