/* Pure JS QR code SVG generator (ISO 18004, byte mode, level M, versions 1..10).
   Ported from app/src/main/java/com/oneuibook/prism/QrCode.java for CSP-safe offline rendering. */
(function () {
  'use strict';

  var LAYOUT = [
    [10, 1, 16, 0], [16, 1, 28, 0], [26, 1, 44, 0], [18, 2, 32, 0], [24, 2, 43, 0],
    [16, 4, 27, 0], [18, 4, 31, 0], [22, 2, 38, 2], [22, 3, 36, 2], [26, 4, 43, 1]
  ];
  var ALIGN = [
    [], [6, 18], [6, 22], [6, 26], [6, 30], [6, 34], [6, 22, 38], [6, 24, 42], [6, 26, 46], [6, 28, 50]
  ];

  function toUtf8Bytes(str) {
    if (typeof TextEncoder !== 'undefined') return new TextEncoder().encode(str);
    var out = [];
    for (var i = 0; i < str.length; i++) {
      var c = str.charCodeAt(i);
      if (c < 128) out.push(c);
      else if (c < 2048) out.push(192 | (c >> 6), 128 | (c & 63));
      else out.push(224 | (c >> 12), 128 | ((c >> 6) & 63), 128 | (c & 63));
    }
    return new Uint8Array(out);
  }

  function capacity(v) {
    var l = LAYOUT[v - 1];
    return l[1] * l[2] + l[3] * (l[2] + 1);
  }

  function put(out, at, value, bits) {
    for (var i = bits - 1; i >= 0; i--, at++) {
      if (((value >> i) & 1) !== 0) out[at >> 3] |= 128 >> (at & 7);
    }
    return at;
  }

  function dataWords(v, data) {
    var out = new Uint8Array(capacity(v));
    var at = put(out, 0, 4, 4);
    at = put(out, at, data.length, v < 10 ? 8 : 16);
    for (var i = 0; i < data.length; i++) at = put(out, at, data[i], 8);
    at = Math.min(out.length * 8, at + 4);
    for (var j = (at + 7) >> 3, pad = 0; j < out.length; j++, pad++) {
      out[j] = (pad % 2 === 0) ? 0xEC : 0x11;
    }
    return out;
  }

  function mul(a, b) {
    var r = 0;
    for (var i = 7; i >= 0; i--) {
      r = (r << 1) ^ ((r >> 7) * 0x11D);
      r ^= ((b >> i) & 1) * a;
    }
    return r;
  }

  function correction(data, ec) {
    var gen = new Array(ec).fill(0);
    gen[ec - 1] = 1;
    var root = 1;
    for (var i = 0; i < ec; i++) {
      for (var j = 0; j < ec; j++) gen[j] = mul(gen[j], root) ^ (j + 1 < ec ? gen[j + 1] : 0);
      root = mul(root, 2);
    }
    var rem = new Array(ec).fill(0);
    for (var k = 0; k < data.length; k++) {
      var f = data[k] ^ rem[0];
      rem.shift();
      rem.push(0);
      for (var m = 0; m < ec; m++) rem[m] ^= mul(gen[m], f);
    }
    return rem;
  }

  function interleave(v, data) {
    var l = LAYOUT[v - 1];
    var blocks = l[1] + l[3], ec = l[0];
    var d = [], e = [];
    for (var b = 0, at = 0; b < blocks; b++) {
      var len = l[2] + (b < l[1] ? 0 : 1);
      var slice = data.slice(at, at + len);
      at += len;
      d.push(slice);
      e.push(correction(slice, ec));
    }
    var out = new Uint8Array(data.length + blocks * ec);
    var n = 0;
    for (var i = 0; i <= l[2]; i++) {
      for (var x = 0; x < d.length; x++) if (i < d[x].length) out[n++] = d[x][i];
    }
    for (var r = 0; r < ec; r++) {
      for (var y = 0; y < e.length; y++) out[n++] = e[y][r];
    }
    return out;
  }

  function setMod(m, fixed, y, x, dark) { m[y][x] = dark; fixed[y][x] = true; }

  function finder(m, fixed, cy, cx) {
    for (var y = -4; y <= 4; y++) {
      for (var x = -4; x <= 4; x++) {
        var r = Math.max(Math.abs(x), Math.abs(y)), yy = cy + y, xx = cx + x;
        if (yy >= 0 && yy < m.length && xx >= 0 && xx < m.length) setMod(m, fixed, yy, xx, r !== 2 && r !== 4);
      }
    }
  }

  function drawFormat(m, fixed, mask) {
    var rem = mask;
    for (var i = 0; i < 10; i++) rem = (rem << 1) ^ ((rem >> 9) * 0x537);
    var bits = ((mask << 10) | rem) ^ 0x5412, n = m.length;
    for (var j = 0; j < 15; j++) {
      var b = ((bits >> j) & 1) !== 0;
      if (j < 6) setMod(m, fixed, j, 8, b);
      else if (j < 8) setMod(m, fixed, j + 1, 8, b);
      else if (j === 8) setMod(m, fixed, 8, 7, b);
      else setMod(m, fixed, 8, 14 - j, b);
      if (j < 8) setMod(m, fixed, 8, n - 1 - j, b);
      else setMod(m, fixed, n - 15 + j, 8, b);
    }
    setMod(m, fixed, n - 8, 8, true);
  }

  function drawVersion(m, fixed, v) {
    var rem = v;
    for (var i = 0; i < 12; i++) rem = (rem << 1) ^ ((rem >> 11) * 0x1F25);
    var bits = (v << 12) | rem;
    for (var j = 0; j < 18; j++) {
      var b = ((bits >> j) & 1) !== 0;
      var a = m.length - 11 + (j % 3), c = Math.floor(j / 3);
      setMod(m, fixed, c, a, b);
      setMod(m, fixed, a, c, b);
    }
  }

  function masked(mask, y, x) {
    switch (mask) {
      case 0: return (x + y) % 2 === 0;
      case 1: return y % 2 === 0;
      case 2: return x % 3 === 0;
      case 3: return (x + y) % 3 === 0;
      case 4: return (Math.floor(x / 3) + Math.floor(y / 2)) % 2 === 0;
      case 5: return ((x * y) % 2) + ((x * y) % 3) === 0;
      case 6: return (((x * y) % 2) + ((x * y) % 3)) % 2 === 0;
      default: return (((x + y) % 2) + ((x * y) % 3)) % 2 === 0;
    }
  }

  function draw(v, words, mask) {
    var n = 17 + 4 * v;
    var m = [], fixed = [];
    for (var r = 0; r < n; r++) {
      m.push(new Array(n).fill(false));
      fixed.push(new Array(n).fill(false));
    }
    for (var i = 0; i < n; i++) { setMod(m, fixed, 6, i, i % 2 === 0); setMod(m, fixed, i, 6, i % 2 === 0); }
    finder(m, fixed, 3, 3);
    finder(m, fixed, n - 4, 3);
    finder(m, fixed, 3, n - 4);
    var al = ALIGN[v - 1];
    for (var ai = 0; ai < al.length; ai++) {
      for (var aj = 0; aj < al.length; aj++) {
        if ((ai === 0 && aj === 0) || (ai === 0 && aj === al.length - 1) || (ai === al.length - 1 && aj === 0)) continue;
        for (var y = -2; y <= 2; y++) {
          for (var x = -2; x <= 2; x++) setMod(m, fixed, al[ai] + y, al[aj] + x, Math.max(Math.abs(x), Math.abs(y)) !== 1);
        }
      }
    }
    drawFormat(m, fixed, mask);
    if (v >= 7) drawVersion(m, fixed, v);
    var at = 0;
    for (var right = n - 1; right >= 1; right -= 2) {
      if (right === 6) right = 5;
      for (var k = 0; k < n; k++) {
        for (var j = 0; j < 2; j++) {
          var cx = right - j, cy = ((right + 1) & 2) === 0 ? n - 1 - k : k;
          if (fixed[cy][cx]) continue;
          var dark = at < words.length * 8 && (((words[at >> 3] >> (7 - (at & 7))) & 1) !== 0);
          at++;
          m[cy][cx] = dark !== masked(mask, cy, cx);
        }
      }
    }
    return m;
  }

  function penalty(m) {
    var n = m.length, score = 0, dark = 0;
    for (var pass = 0; pass < 2; pass++) {
      for (var i = 0; i < n; i++) {
        var run = 0, history = 0, last = false;
        for (var j = 0; j < n; j++) {
          var d = pass === 0 ? m[i][j] : m[j][i];
          run = j > 0 && d === last ? run + 1 : 1;
          last = d;
          if (run === 5) score += 3; else if (run > 5) score++;
          history = ((history << 1) | (d ? 1 : 0)) & 0x7FF;
          if (j >= 10 && (history === 0x05D || history === 0x5D0)) score += 40;
        }
      }
    }
    for (var y = 0; y < n; y++) {
      for (var x = 0; x < n; x++) {
        if (m[y][x]) dark++;
        if (y > 0 && x > 0 && m[y][x] === m[y - 1][x] && m[y][x] === m[y][x - 1] && m[y][x] === m[y - 1][x - 1]) score += 3;
      }
    }
    return score + Math.floor(Math.abs(dark * 20 - n * n * 10) / (n * n)) * 10;
  }

  function encode(text) {
    var data = toUtf8Bytes(String(text || ''));
    var v = 1;
    while (v <= 10 && capacity(v) * 8 < 4 + (v < 10 ? 8 : 16) + data.length * 8) v++;
    if (v > 10) throw new Error('Text too long for QR code');
    var words = interleave(v, dataWords(v, data));
    var best = null, bestScore = 1e9;
    for (var mask = 0; mask < 8; mask++) {
      var m = draw(v, words, mask);
      var s = penalty(m);
      if (s < bestScore) { bestScore = s; best = m; }
    }
    return best;
  }

  function toSvg(text, size) {
    var m = encode(text);
    var n = m.length, pad = 2, vb = n + pad * 2;
    var s = Number(size || 200);
    var d = '';
    for (var y = 0; y < n; y++) {
      for (var x = 0; x < n; x++) {
        if (m[y][x]) d += 'M' + (x + pad) + ' ' + (y + pad) + 'h1v1h-1z';
      }
    }
    return '<svg xmlns="http://www.w3.org/2000/svg" width="' + s + '" height="' + s + '" viewBox="0 0 ' + vb + ' ' + vb
      + '" shape-rendering="crispEdges"><rect width="' + vb + '" height="' + vb + '" fill="#fff"/><path fill="#111" d="' + d + '"/></svg>';
  }

  window.QrCode = { encode: encode, toSvg: toSvg };
})();
