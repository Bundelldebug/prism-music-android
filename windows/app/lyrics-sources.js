/* ==========================================================================
   Prism PC B1A1 extra lyrics providers (port of Android LyricsSources.java)
   - lrc.red        Apple Music TTML by ISRC (word / syllable timing)
   - BiniLyrics     the same catalogue matched on the recording, reports the ISRC
   - BetterLyrics   Apple Music TTML through the BetterLyrics backend
   - BL Portato     QQ Music karaoke timing through BetterLyrics
   - LyricsPlus     YouLy+ backend on volunteer mirrors (first one that answers wins)
   - Unison         community lyrics (TTML / LRC / plain)
   - Genius         plain text from the song page
   Every request goes through the host's allowlisted HTTPS GET (Bridge 'net.get'), identifying as Prism.
   ========================================================================== */
(function () {
  'use strict';

  function netGet(url, ms) {
    return window.Bridge.invoke('net.get', { url: url, referer: '', timeout: ms || 6000 })
      .then(function (response) { return response && response.status === 200 ? response.body : null; })
      .catch(function () { return null; });
  }
  function q(s) { return encodeURIComponent(s == null ? '' : s); }

  // ---------------------------------------------------------------- matching
  var VERSION_WORDS = { live: 1, remix: 1, remixed: 1, mix: 1, acoustic: 1, unplugged: 1, instrumental: 1, karaoke: 1,
    cappella: 1, acapella: 1, demo: 1, edit: 1, version: 1, cover: 1, sped: 1, slowed: 1, reverb: 1, nightcore: 1,
    lofi: 1, orchestral: 1, extended: 1 };
  var ISRC_RE = /^[A-Z]{2}[A-Z0-9]{3}\d{7}$/;

  function normalized(v) {
    if (!v) return '';
    return String(v).normalize('NFD').replace(/\p{Mn}+/gu, '').toLowerCase()
      .replace(/[^\p{L}\p{N}]/gu, ' ').replace(/\s+/g, ' ').trim();
  }
  function coreOf(title) {
    var t = title || '';
    var s = t.replace(/[(\[][^)\]]*[)\]]/g, ' ');
    var dash = s.indexOf(' - ');
    if (dash >= 0) s = s.slice(0, dash);
    var n = normalized(s);
    return n || normalized(t);
  }
  function versionOf(title) {
    var out = {};
    if (!title) return out;
    var extras = (title.match(/[(\[][^)\]]*[)\]]/g) || []).join(' ');
    var dash = title.indexOf(' - ');
    if (dash >= 0) extras += ' ' + title.slice(dash + 3);
    normalized(extras).split(' ').forEach(function (w) { if (VERSION_WORDS[w]) out[w] = 1; });
    return out;
  }
  function sameSet(a, b) {
    var ka = Object.keys(a), kb = Object.keys(b);
    return ka.length === kb.length && ka.every(function (k) { return b[k]; });
  }
  function artistsOf(artist) {
    var out = {};
    if (!artist) return out;
    String(artist).split(/\s*(?:,|&|;|\/|\s+and\s+|\s+x\s+|\s+with\s+|\s+feat\.?\s+|\s+ft\.?\s+)\s*/i).forEach(function (a) {
      var n = normalized(a);
      if (n) out[n] = 1;
    });
    return out;
  }
  function sameRecording(wantTitle, wantArtist, durMs, hitTitle, hitArtist, hitSec) {
    if (!hitTitle) return false;
    if (coreOf(wantTitle) !== coreOf(hitTitle)) return false;
    if (!sameSet(versionOf(wantTitle), versionOf(hitTitle))) return false;
    var wa = artistsOf(wantArtist);
    if (Object.keys(wa).length) {
      var shared = Object.keys(artistsOf(hitArtist)).some(function (a) { return wa[a]; });
      if (!shared) return false;
    }
    return !(durMs > 0) || !(hitSec > 0) || Math.abs(hitSec - durMs / 1000) <= 3;
  }

  // ---------------------------------------------------------------- TTML
  function time(v) {
    if (!v) return 0;
    var s = String(v).trim();
    if (/ms$/.test(s)) return Math.round(parseFloat(s));
    if (/s$/.test(s)) return Math.round(parseFloat(s) * 1000);
    var total = 0;
    s.split(':').forEach(function (p) { total = total * 60 + parseFloat(p); });
    return isNaN(total) ? 0 : Math.round(total * 1000);
  }
  function attr(el, name) {
    if (!el || !el.attributes) return null;
    for (var i = 0; i < el.attributes.length; i++) {
      var n = el.attributes[i].name;
      var c = n.indexOf(':');
      if ((c >= 0 ? n.slice(c + 1) : n) === name) return el.attributes[i].value;
    }
    return null;
  }
  function localName(el) { var n = el.localName || el.nodeName || ''; var c = n.indexOf(':'); return c >= 0 ? n.slice(c + 1) : n; }

  function parseTtml(xml) {
    if (!xml) return null;
    var doc;
    try { doc = new DOMParser().parseFromString(xml, 'application/xml'); } catch (e) { return null; }
    if (!doc || doc.getElementsByTagName('parsererror').length) return null;
    var appLang = (window.Bridge && window.Bridge.prefs && window.Bridge.prefs.lang) || (navigator.language || 'ko').slice(0, 2);
    var trans = {}, roman = {};
    var all = readTtmlNotes(doc, appLang, trans, roman);
    var lines = [];
    readTtmlLines(trans, roman, all, lines);
    if (!lines.length) return null;
    var timed = lines.some(function (l) { return l.t > 0 || l.words; });
    if (!timed) lines = lines.map(function (l) { return { t: -1, text: l.text, trans: l.trans || '', roman: l.roman }; });
    lines.sort(function (a, b) { return a.t - b.t; });
    return { synced: timed, lines: lines };
  }

  function readTtmlNotes(doc, appLang, trans, roman) {
    var all = doc.getElementsByTagName('*');
    for (var i = 0; i < all.length; i++) {
      var el = all[i], line = localName(el);
      if (line !== 'translation' && line !== 'transliteration') continue;
      var lang = (attr(el, 'lang') || '').toLowerCase();
      var mode = line === 'transliteration' ? 2 : (lang.indexOf(appLang) === 0 ? 1 : 3);
      var texts = el.getElementsByTagName('*');
      for (var k = 0; k < texts.length; k++) {
        if (localName(texts[k]) !== 'text') continue;
        var f = attr(texts[k], 'for'), v = (texts[k].textContent || '').trim();
        if (!f || !v) continue;
        if (mode === 1) trans[f] = v; else if (mode === 2) roman[f] = v;
      }
    }
    return all;
  }

  function readTtmlLines(trans, roman, all, lines) {
    for (var j = 0; j < all.length; j++) {
      var p = all[j];
      if (localName(p) !== 'p') continue;
      var pBegin = time(attr(p, 'begin')), pEnd = time(attr(p, 'end')), key = attr(p, 'key');
      var words = [], text = '';
      (function walk(node, bg) {
        for (var c = node.firstChild; c; c = c.nextSibling) {
          if (c.nodeType === 3) {
            if (bg) continue;
            var t = c.nodeValue.replace(/\s+/g, ' ');
            if (!t.trim()) {
              if (words.length) { words[words.length - 1].text += ' '; text += ' '; }
            } else if (node === p) text += t;
            continue;
          }
          if (c.nodeType !== 1 || localName(c) !== 'span') continue;
          var role = attr(c, 'role') || '';
          var isBg = bg || role.indexOf('bg') >= 0;
          if (isBg) continue;
          var b = attr(c, 'begin');
          if (b != null && !c.querySelector('*')) {
            var st = (c.textContent || '').replace(/\n/g, ' ');
            if (st) {
              var ws = time(b), we = time(attr(c, 'end'));
              words.push({ t: ws, dur: Math.max(1, we - ws), text: st });
              text += st;
            }
          } else walk(c, isBg);
        }
      })(p, false);
      text = text.replace(/\s+/g, ' ').trim();
      if (!text) continue;
      var start = words.length ? Math.min(pBegin, words[0].t) : pBegin;
      var line = { t: start, end: pEnd > start ? pEnd : 0, text: text, words: words.length ? words : null, trans: '' };
      if (key && trans[key]) line.trans = trans[key];
      if (key && roman[key]) line.roman = roman[key];
      lines.push(line);
    }
  }

  // ---------------------------------------------------------------- QRC / YRC karaoke and envelopes
  function parseKaraoke(v) {
    var rows = v.split('\n');
    var any = rows.some(function (l) { var match = /^\[(\d{1,8}),(\d{1,8})\](.*)$/.exec(l.trim()); return match && match[3].indexOf('(') >= 0; });
    if (!any) return null;
    var lines = [];
    rows.forEach(function (row) {
      var match = /^\[(\d{1,8}),(\d{1,8})\](.*)$/.exec(row.trim());
      if (!match) return;
      var ls = +match[1], ld = +match[2], body = match[3], words = [], text = '';
      var yrc = /\((\d+),(\d+),\d+\)([^(]*)/g, w;
      if (/^\(\d+,\d+,\d+\)/.test(body)) {
        while ((w = yrc.exec(body)) !== null) { if (w[3]) { words.push({ t: +w[1], dur: +w[2], text: w[3] }); text += w[3]; } }
      } else {
        var qrc = /([^()]*)\((\d{1,8}),(\d{1,8})(?:,\d{1,8})?\)/g;
        while ((w = qrc.exec(body)) !== null) { if (w[1]) { words.push({ t: +w[2], dur: +w[3], text: w[1] }); text += w[1]; } }
      }
      text = text.trim();
      if (!text) return;
      lines.push({ t: words.length ? Math.min(ls, words[0].t) : ls, end: ls + ld, text: text, words: words.length ? words : null, trans: '' });
    });
    lines.sort(function (a, b) { return a.t - b.t; });
    return lines.length ? { synced: true, lines: lines } : null;
  }

  var CONTENT_KEYS = ['ttml', 'ttmlContent', 'lyrics', 'lrc', 'content', 'text', 'plainLyrics', 'syncedLyrics', 'lyric', 'data', 'result', 'response'];
  function unwrap(raw) {
    if (raw == null) return null;
    var v = String(raw).replace(/﻿/g, '').trim();
    for (var d = 0; d < 3 && /^[\[{"]/.test(v); d++) {
      var o;
      try { o = JSON.parse(v); } catch (e) { break; }
      if (typeof o === 'string') { v = o.trim(); continue; }
      if (Array.isArray(o)) { v = o.filter(function (x) { return typeof x === 'string'; }).join('\n').trim(); continue; }
      if (o && typeof o === 'object') {
        if (o.isError || o.ok === false) return null;
        var found = null;
        for (var i = 0; i < CONTENT_KEYS.length; i++) {
          var x = o[CONTENT_KEYS[i]];
          if (typeof x === 'string' && x.trim()) { found = x; break; }
          if (x && typeof x === 'object') { found = JSON.stringify(x); break; }
        }
        if (found == null) return null;
        v = found.trim();
        continue;
      }
      break;
    }
    return v;
  }
  function decode(s) {
    return s.replace(/&amp;/g, '&').replace(/&quot;/g, '"').replace(/&#x27;|&#39;|&apos;/g, "'")
      .replace(/&lt;/g, '<').replace(/&gt;/g, '>').replace(/&nbsp;/g, ' ');
  }
  function parseAny(raw) {
    var v = unwrap(raw);
    if (!v || !v.trim()) return null;
    if (v.indexOf('&lt;tt') >= 0) v = decode(v);
    if (v.indexOf('<tt') >= 0 || v.indexOf('http://www.w3.org/ns/ttml') >= 0) return parseTtml(v);
    var k = parseKaraoke(v);
    if (k) return k;
    if (v.trim().charAt(0) === '<') return null;
    var L = window.LyricsParse;
    if (/\[\d{1,3}:\d{2}/.test(v)) { var ls = L.parseLrc(v); if (ls.length) return { synced: true, lines: ls }; }
    var pl = L.toPlainLines(v);
    return pl.length ? { synced: false, lines: pl } : null;
  }
  function named(r, name) { if (r) r.provider = name; return r; }

  // ---------------------------------------------------------------- providers
  var isrcs = new Map();
  function rememberIsrc(id, isrc) { if (id && isrc && ISRC_RE.test(isrc)) { if (isrcs.size > 200) isrcs.clear(); isrcs.set(id, isrc); } }

  function ttmlFrom(url) { return netGet(url, 6000).then(function (b) { return b ? parseTtml(b) : null; }); }

  function lrcRed(id, title, artist, durMs) {
    var known = isrcs.get(id);
    var first = known ? ttmlFrom('https://lrc.red/s/' + known + '.ttml') : Promise.resolve(null);
    return first.then(function (r) {
      if (r) return named(r, 'lrc.red');
      return netGet('https://lrc.red/search.json?q=' + q((title + ' ' + artist).trim()), 5500).then(function (body) {
        if (!body) return null;
        var hits = (JSON.parse(body) || {}).hits || [];
        var best = null, bestD = Infinity;
        hits.forEach(function (h) {
          var hi = String(h.isrc || '').trim().toUpperCase();
          if (!ISRC_RE.test(hi)) return;
          var sec = Number(h.duration || 0);
          if (!sameRecording(title, artist, durMs, h.title, h.artist, sec)) return;
          var d = durMs > 0 && sec > 0 ? Math.abs(sec - durMs / 1000) : 0;
          if (d < bestD) { bestD = d; best = hi; }
        });
        if (!best) return null;
        rememberIsrc(id, best);
        return ttmlFrom('https://lrc.red/s/' + best + '.ttml').then(function (x) { return named(x, 'lrc.red'); });
      });
    }).catch(function () { return null; });
  }

  function bini(id, title, artist, album, durMs) {
    var known = isrcs.get(id);
    var u = 'https://lyrics-api.binimum.org/?' + (known ? 'isrc=' + q(known)
      : 'track=' + q(title) + '&artist=' + q(artist) + (album ? '&album=' + q(album) : '') + (durMs > 0 ? '&duration=' + Math.round(durMs / 1000) : ''));
    return netGet(u, 5500).then(function (body) {
      if (!body) return null;
      var result = (JSON.parse(body) || {}).results || [];
      var hit = result.find(function (h) { return known || sameRecording(title, artist, durMs, h.track_name, h.artist_name, Number(h.duration || 0)); });
      if (!hit) return null;
      rememberIsrc(id, String(hit.isrc || '').trim().toUpperCase());
      var url = String(hit.lyricsUrl || '');
      if (url.indexOf('https://') !== 0) return null;
      return ttmlFrom(url).then(function (r) { return named(r, 'BiniLyrics'); });
    }).catch(function () { return null; });
  }

  function betterLyrics(title, artist, album, durMs, portato) {
    var u = (portato ? 'https://lyrics-api.boidu.dev/qq/getLyrics' : 'https://lyrics-api.boidu.dev/getLyrics')
      + '?s=' + q(title) + '&a=' + q(artist) + (durMs > 0 ? '&d=' + Math.round(durMs / 1000) : '') + (album ? '&al=' + q(album) : '');
    return netGet(u, 6000).then(function (b) { return named(parseAny(b), portato ? 'BetterLyrics Portato' : 'BetterLyrics'); })
      .catch(function () { return null; });
  }

  var LP_MIRRORS = ['https://lyricsplus.prjktla.my.id', 'https://lyricsplus.atomix.one', 'https://lyricsplus.binimum.org',
    'https://lyricsplus.prjktla.workers.dev', 'https://lyricsplus-seven.vercel.app', 'https://lyrics-plus-backend.vercel.app'];
  var lpLastGood = null;
  function parseLyricsPlus(o) {
    var ls = o && o.lyrics;
    if (!Array.isArray(ls) || !ls.length) return null;
    var lines = [];
    ls.forEach(function (l) {
      if (!l || l.time == null) return;
      var words = [], text = '';
      (l.syllabus || []).forEach(function (s) {
        if (!s || s.time == null || !s.text || s.isBackground) return;
        words.push({ t: +s.time, dur: Math.max(1, +(s.duration || 1)), text: s.text });
        text += s.text;
      });
      var line = (text || l.text || '').trim();
      if (!line) return;
      var start = words.length ? Math.min(+l.time, words[0].t) : +l.time;
      lines.push({ t: start, end: l.duration > 0 ? +l.time + +l.duration : 0, text: line, words: words.length ? words : null, trans: '' });
    });
    lines.sort(function (a, b) { return a.t - b.t; });
    return lines.length ? { synced: true, lines: lines } : null;
  }
  function lyricsPlus(id, title, artist, album, durMs) {
    var hosts = lpLastGood ? [lpLastGood].concat(LP_MIRRORS.filter(function (h) { return h !== lpLastGood; })) : LP_MIRRORS.slice();
    var qs = '/v2/lyrics/get?title=' + q(title) + '&artist=' + q(artist) + (durMs > 0 ? '&duration=' + Math.round(durMs / 1000) : '')
      + (album ? '&album=' + q(album) : '') + (isrcs.get(id) ? '&isrc=' + q(isrcs.get(id)) : '');
    return new Promise(function (resolve) {
      var left = hosts.length, done = false;
      var timer = setTimeout(function () { if (!done) { done = true; resolve(null); } }, 7000);
      hosts.forEach(function (h) {
        netGet(h + qs, 6000).then(function (body) {
          var r = null;
          try { r = body ? parseLyricsPlus(JSON.parse(body)) : null; } catch (e) { r = null; }
          if (r && !done) { done = true; clearTimeout(timer); lpLastGood = h; resolve(named(r, 'LyricsPlus')); }
        }).finally(function () { if (--left === 0 && !done) { done = true; clearTimeout(timer); resolve(null); } });
      });
    });
  }

  function unison(title, artist, album, durMs) {
    var u = 'https://unison.boidu.dev/lyrics?song=' + q(title) + '&artist=' + q(artist) + (album ? '&album=' + q(album) : '')
      + (durMs > 0 ? '&duration=' + Math.round(durMs / 1000) : '');
    return netGet(u, 5500).then(function (body) {
      if (!body) return null;
      var o = JSON.parse(body);
      if (!o || !o.success || !o.data) return null;
      var text = String(o.data.lyrics || '');
      if (!text.trim()) return null;
      var r;
      if (/ttml/i.test(o.data.format || '')) r = parseTtml(text);
      else if (/plain/i.test(o.data.syncType || '')) { var pl = window.LyricsParse.toPlainLines(text); r = pl.length ? { synced: false, lines: pl } : null; }
      else r = parseAny(text);
      return named(r, 'Unison');
    }).catch(function () { return null; });
  }

  function matchingDivEnd(s, open) {
    if (open < 0) return -1;
    var depth = 0, i = open;
    while (i < s.length) {
      var o = s.indexOf('<div', i), c = s.indexOf('</div>', i);
      if (c < 0) return -1;
      if (o >= 0 && o < c) { depth++; i = o + 4; } else { depth--; if (depth === 0) return c; i = c + 6; }
    }
    return -1;
  }
  function geniusLines(html) {
    var out = [];
    if (!html) return out;
    var from = 0;
    for (;;) {
      var at = html.indexOf('data-lyrics-container="true"', from);
      if (at < 0) break;
      var open = html.lastIndexOf('<div', at), end = matchingDivEnd(html, open);
      if (open < 0 || end < 0) break;
      var block = html.slice(html.indexOf('>', at) + 1, end);
      for (;;) {
        var ex = block.indexOf('data-exclude-from-selection="true"');
        if (ex < 0) break;
        var eo = block.lastIndexOf('<div', ex);
        if (eo < 0) break;
        var ee = matchingDivEnd(block, eo);
        block = ee < 0 ? block.slice(0, eo) : block.slice(0, eo) + block.slice(Math.min(block.length, ee + 6));
      }
      block = block.replace(/<br\s*\/?>/gi, '\n').replace(/<[^>]+>/g, '');
      decode(block).split('\n').forEach(function (s) { s = s.trim(); if (s) out.push(s); });
      from = end;
    }
    return out;
  }
  function genius(title, artist) {
    return netGet('https://genius.com/api/search/multi?q=' + q((artist + ' ' + title).trim()), 6000).then(function (body) {
      if (!body) return null;
      var sections = ((JSON.parse(body) || {}).response || {}).sections || [];
      var url = null, bestScore = 0, track = title.toLowerCase(), na = artist.toLowerCase();
      sections.forEach(function (s) {
        if (!s || s.type !== 'song') return;
        (s.hits || []).forEach(function (h) {
          var result = h && h.result;
          if (!result) return;
          var ht = String(result.title || '').toLowerCase(), ha = String(result.artist_names || '').toLowerCase();
          var tm = track && (ht === track || ht.indexOf(track) >= 0 || track.indexOf(ht) >= 0);
          var am = na && (ha === na || ha.indexOf(na) >= 0 || na.indexOf(ha) >= 0);
          if (!tm || !am) return;
          var score = (ht === track ? 50 : 25) + (ha === na ? 40 : 20) - (String(result.path || '').indexOf('translation') >= 0 ? 40 : 0);
          if (score > bestScore) { bestScore = score; url = result.url; }
        });
      });
      if (!url || url.indexOf('https://genius.com/') !== 0) return null;
      return netGet(url, 7000).then(function (html) {
        var lines = geniusLines(html);
        return lines.length ? { provider: 'Genius', synced: false, lines: lines.map(function (t) { return { t: -1, text: t, trans: '' }; }) } : null;
      });
    }).catch(function () { return null; });
  }

  window.LyricsSources = {
    lrcRed: lrcRed, bini: bini, betterLyrics: betterLyrics, lyricsPlus: lyricsPlus, unison: unison, genius: genius,
    parseTtml: parseTtml, parseAny: parseAny, sameRecording: sameRecording
  };
})();
