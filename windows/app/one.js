/* ==========================================================================
   The G style on PC: the colours it takes from a cover, the player's drifting background, the wave on the seek bar,
   the glyphs that move and the dots on the song that plays. The same as One/OneStage/OneWave/OneGlyph/OneMotion on
   Android. Look, numbers and colour arithmetic adapted from OneMusic (GPL-3.0, (c) 2026 fahadalijaved) - see NOTICE.md.
   Everything here sleeps unless <html data-one="1">.
   ========================================================================== */
(function () {
  'use strict';

  var root = document.documentElement;
  var still = window.matchMedia('(prefers-reduced-motion: reduce)');
  function on() { return root.getAttribute('data-one') === '1'; }
  function dark() { return root.getAttribute('data-theme') === 'dark'; }
  function clamp(v, a, b) { return v < a ? a : (v > b ? b : v); }

  // ---------------------------------------------------------------- colours: [r, g, b], 0..255
  var TEXT_CONTRAST = 4.5, CONTROL_CONTRAST = 3;
  var BLACK = [0, 0, 0], WHITE = [255, 255, 255];
  function css(c, a) { return a === undefined ? 'rgb(' + c.map(Math.round).join(',') + ')' : 'rgba(' + c.map(Math.round).join(',') + ',' + a + ')'; }
  function mix(a, b, k) { return [a[0] + (b[0] - a[0]) * k, a[1] + (b[1] - a[1]) * k, a[2] + (b[2] - a[2]) * k]; }
  function channel(v) { v /= 255; return v <= 0.03928 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4); }
  var CHANNEL = []; for (var ci = 0; ci < 256; ci++) CHANNEL.push(channel(ci));
  function luminance(c) { return 0.2126 * channel(c[0]) + 0.7152 * channel(c[1]) + 0.0722 * channel(c[2]); }
  function contrast(a, b) { var x = luminance(a), y = luminance(b); return (Math.max(x, y) + 0.05) / (Math.min(x, y) + 0.05); }
  /** Hue 0..360, saturation and lightness 0..1. */
  function hsl(c) {
    var r = c[0] / 255, g = c[1] / 255, b = c[2] / 255, mx = Math.max(r, g, b), mn = Math.min(r, g, b), l = (mx + mn) / 2, d = mx - mn;
    if (!d) return [0, 0, l];
    var h = mx === r ? 60 * (((g - b) / d) % 6) : mx === g ? 60 * ((b - r) / d + 2) : 60 * ((r - g) / d + 4);
    return [h < 0 ? h + 360 : h, clamp(d / (1 - Math.abs(2 * l - 1)), 0, 1), l];
  }
  function fromHsl(h, s, l) {
    var a = s * Math.min(l, 1 - l);
    return [0, 8, 4].map(function (n) { var k = (n + h / 30) % 12; return 255 * (l - a * Math.max(-1, Math.min(k - 3, 9 - k, 1))); });
  }
  /** `c` moved towards black or white until it can be told from `surface`. */
  function readable(c, surface, least) {
    var toward = luminance(surface) > 0.5 ? BLACK : WHITE, out = c;
    for (var step = 1; step <= 20 && contrast(out, surface) < least; step++) out = mix(c, toward, step / 20);
    return out;
  }

  /** The cover's colour: its colourful pixels count most, so a grey border does not wash a red cover out. */
  function seedOf(px) {
    var r = 0, g = 0, b = 0, weight = 0, pr = 0, pg = 0, pb = 0, count = 0;
    for (var i = 0; i < px.length; i += 4) {
      if (px[i + 3] < 128) continue;
      var x = px[i], y = px[i + 1], z = px[i + 2], chroma = (Math.max(x, y, z) - Math.min(x, y, z)) / 255, w = chroma * chroma;
      count++;
      pr += x; pg += y; pb += z;
      r += x * w; g += y * w; b += z * w;
      weight += w;
    }
    if (!count) return null;
    return weight / count < 0.01 ? [pr / count, pg / count, pb / count] : [r / weight, g / weight, b / weight];
  }
  /** The cover's most colourful tone, or null when it has none worth the name. */
  function vibrantOf(px) {
    var x = 0, y = 0, sat = 0, weight = 0;
    for (var i = 0; i < px.length; i += 4) {
      if (px[i + 3] < 128) continue;
      var h = hsl([px[i], px[i + 1], px[i + 2]]);
      if (h[1] < 0.35 || h[2] < 0.2 || h[2] > 0.85) continue;
      var w = h[1] * (1 - Math.abs(2 * h[2] - 1)), rad = h[0] * Math.PI / 180;
      x += Math.cos(rad) * w; y += Math.sin(rad) * w;
      sat += h[1] * w;
      weight += w;
    }
    if (weight / (px.length / 4) < 0.05) return null;
    var hue = Math.atan2(y, x) * 180 / Math.PI;
    return fromHsl(hue < 0 ? hue + 360 : hue, clamp(sat / weight, 0.35, 1), 0.5);
  }
  function tone(c, lightness) { var h = hsl(c); return fromHsl(h[0], h[1], lightness); }

  function copyOf(image, side) {
    var c = document.createElement('canvas');
    c.width = c.height = side;
    var g = c.getContext('2d', { willReadFrequently: true });
    g.imageSmoothingQuality = 'high';
    // a 16:9 picture gives its middle, as the square covers do
    var s = Math.min(image.naturalWidth, image.naturalHeight);
    g.drawImage(image, (image.naturalWidth - s) / 2, (image.naturalHeight - s) / 2, s, s, 0, 0, side, side);
    return g.getImageData(0, 0, side, side);
  }

  /** The mini player's colours on one song. */
  function dressMini(px) {
    var seed = px && seedOf(px);
    ['--m-fill', '--m-text', '--m-accent'].forEach(function (n) { root.style.removeProperty(n); });
    if (!seed) return;
    var isDark = dark(), h = hsl(seed), vibrant = vibrantOf(px);
    var fill = fromHsl(h[0], h[1] < 0.06 ? h[1] : clamp(h[1], 0.22, isDark ? 0.6 : 0.55), isDark ? 0.19 : 0.9);
    root.style.setProperty('--m-fill', css(fill, isDark ? 0.55 : 0.5));   // over the blur: it leads, and the page still shows through
    root.style.setProperty('--m-text', css(readable(isDark ? [250, 250, 255] : [1, 1, 2], fill, TEXT_CONTRAST)));
    root.style.setProperty('--m-accent', css(readable(tone(vibrant || seed, isDark ? 0.7 : 0.4), fill, CONTROL_CONTRAST)));
  }

  // ---------------------------------------------------------------- the player's background
  // Worked out once per cover on a 128-pixel copy; a frame draws one tiny picture which the page stretches, so nothing
  // is blurred while it moves.
  var SIDE = 128, BLUR = 6, PASSES = 3, SATURATION = 1.35, LIGHT_FROM = 0.4, LEAST_SCRIM = 0.18, MOST_SCRIM = 0.92, SCRIM_STEP = 0.02;
  var TEXT_LIGHT = [250, 250, 255], TEXT_DARK = [37, 37, 40], CROSS = 400;

  function box(src, dst, across) {
    var n = SIDE, span = 2 * BLUR + 1, step = (across ? 1 : n) * 4;
    for (var line = 0; line < n; line++) {
      var from = (across ? line * n : line) * 4;
      for (var ch = 0; ch < 3; ch++) {
        var sum = 0, i;
        for (i = -BLUR; i <= BLUR; i++) sum += src[from + step * Math.max(0, i) + ch];
        for (i = 0; i < n; i++) {
          dst[from + step * i + ch] = sum / span;
          sum += src[from + step * Math.min(n - 1, i + BLUR + 1) + ch] - src[from + step * Math.max(0, i - BLUR) + ch];
        }
      }
    }
  }

  function average(d, from, to) {
    var r = 0, g = 0, b = 0, n = (to - from) * SIDE;
    for (var i = from * SIDE * 4; i < to * SIDE * 4; i += 4) { r += d[i]; g += d[i + 1]; b += d[i + 2]; }
    return [r / n, g / n, b / n];
  }

  /** The least veil under which the text reads nearly everywhere; the worst twentieth is let off. */
  function scrimFor(d, lum, isDark, text, over, least) {
    var at = Float64Array.from(lum).sort()[Math.floor((lum.length - 1) * (isDark ? 0.95 : 0.05))], worst = 0, off = Infinity;
    for (var i = 0; i < lum.length; i++) if (Math.abs(lum[i] - at) < off) { off = Math.abs(lum[i] - at); worst = i * 4; }
    for (var a = least; a < MOST_SCRIM; a += SCRIM_STEP) {
      var bg = mix([d[worst], d[worst + 1], d[worst + 2]], over, a);
      if (contrast(text, bg) >= TEXT_CONTRAST && contrast(mix(bg, text, 0.7), bg) >= CONTROL_CONTRAST) return a;
    }
    return MOST_SCRIM;
  }

  /** One song's background and the colours on it. */
  function frostOf(image, systemDark) {
    var data, seed = null, vibrant = null, d, i;
    if (image) {
      data = copyOf(image, SIDE); d = data.data;
      seed = seedOf(d); vibrant = vibrantOf(d);
      var tmp = new Uint8ClampedArray(d.length);
      for (i = 0; i < PASSES; i++) { box(d, tmp, true); box(tmp, d, false); }
      for (i = 0; i < d.length; i += 4) {
        var l = 0.2126 * d[i] + 0.7152 * d[i + 1] + 0.0722 * d[i + 2];
        for (var ch = 0; ch < 3; ch++) d[i + ch] = l + (d[i + ch] - l) * SATURATION;
      }
    } else {   // no cover: a quiet one from the page colour, lighter at the top and deeper at the bottom
      data = new ImageData(SIDE, SIDE); d = data.data;
      var page = systemDark ? [1, 1, 2] : [252, 252, 255];
      var top = mix(page, systemDark ? WHITE : BLACK, systemDark ? 0.07 : 0.02), end = mix(page, systemDark ? BLACK : WHITE, systemDark ? 0.25 : 0.5);
      for (i = 0; i < d.length; i += 4) {
        var c = mix(top, end, Math.floor(i / 4 / SIDE) / (SIDE - 1));
        d[i] = c[0]; d[i + 1] = c[1]; d[i + 2] = c[2];
      }
    }
    var lum = new Float64Array(SIDE * SIDE), mean = 0;
    for (i = 0; i < lum.length; i++) mean += lum[i] = 0.2126 * CHANNEL[d[i * 4]] + 0.7152 * CHANNEL[d[i * 4 + 1]] + 0.0722 * CHANNEL[d[i * 4 + 2]];
    var f = { dark: systemDark || mean / lum.length < LIGHT_FROM };
    var text = f.dark ? TEXT_LIGHT : TEXT_DARK, over = f.dark ? BLACK : WHITE;
    var veil = scrimFor(d, lum, f.dark, text, over, systemDark ? LEAST_SCRIM : 0);
    for (i = 0; i < d.length; i += 4) {
      for (var k = 0; k < 3; k++) d[i + k] += (over[k] - d[i + k]) * veil;
      d[i + 3] = 255;
    }
    f.picture = document.createElement('canvas');
    f.picture.width = f.picture.height = SIDE;
    f.picture.getContext('2d').putImageData(data, 0, 0);
    var mid = average(d, SIDE / 2 - SIDE / 16, SIDE / 2 + SIDE / 16), bottom = average(d, SIDE - SIDE / 8, SIDE);
    f.text = text;
    f.seek = text;
    (vibrant ? f.dark ? [0.6, 0.68, 0.76, 0.83, 0.89] : [0.4, 0.32, 0.26, 0.2] : []).some(function (t) {
      var c = tone(vibrant, t);
      if (contrast(c, mid) < CONTROL_CONTRAST || contrast(c, bottom) < CONTROL_CONTRAST) return false;
      f.seek = c;
      return true;
    });
    f.blobs = seed && blobsOf(seed, vibrant || seed, f);
    return f;
  }

  // ---- the blobs that drift over it
  var LOOP_S = [15, 12, 18, 14], TURNS_X = [1, 2, 1, 2], TURNS_Y = [2, 1, 1, 3];
  var CENTRE_X = [0.28, 0.74, 0.62, 0.3], CENTRE_Y = [0.26, 0.38, 0.74, 0.84], REACH_X = [0.22, 0.2, 0.26, 0.18], REACH_Y = [0.16, 0.2, 0.14, 0.1];
  var PHASE_X = [0, 0.25, 0.6, 0.4], PHASE_Y = [0.15, 0.5, 0, 0.8], RADIUS = [0.42, 0.38, 0.46, 0.36], STRONG = [0.9, 0.85, 0.7, 0.75];
  var TONE_DARK = [0.34, 0.4, 0.28, 0.32], TONE_LIGHT = [0.8, 0.76, 0.86, 0.82];

  function blobsOf(seed, bright, f) {
    var s = hsl(seed), v = hsl(bright);
    return [seed, bright, fromHsl(s[0], s[1] * 0.35, s[2]), fromHsl((v[0] + 28) % 360, v[1], v[2])].map(function (from, i) {
      var h = hsl(from), c = fromHsl(h[0], Math.min(h[1], f.dark ? 0.7 : 0.6), (f.dark ? TONE_DARK : TONE_LIGHT)[i]);
      var toward = f.dark ? BLACK : WHITE;
      for (var step = 1; step <= 20 && contrast(f.text, c) < TEXT_CONTRAST; step++) c = mix(c, toward, step / 20);
      return softBlob(c, STRONG[i]);
    });
  }
  /** One soft round blob, full at its heart and gone at its edge. */
  function softBlob(c, strong) {
    var side = 64, out = document.createElement('canvas'), edge = Math.exp(-3.2);
    out.width = out.height = side;
    var g = out.getContext('2d'), data = g.createImageData(side, side), d = data.data;
    for (var i = 0; i < side * side; i++) {
      var x = (i % side + 0.5) / side * 2 - 1, y = (Math.floor(i / side) + 0.5) / side * 2 - 1, r = x * x + y * y;
      d[i * 4] = c[0]; d[i * 4 + 1] = c[1]; d[i * 4 + 2] = c[2];
      d[i * 4 + 3] = r >= 1 ? 0 : 255 * strong * (Math.exp(-3.2 * r) - edge) / (1 - edge);
    }
    g.putImageData(data, 0, 0);
    return out;
  }

  var shown = null, before = null, crossFrom = 0, blobPage = null;
  function layer(g, w, h, f, seconds, alpha) {
    g.globalAlpha = alpha;
    g.drawImage(f.picture, (w - SIDE) / 2, (h - SIDE) / 2);
    if (!f.blobs) return;
    // on a page of their own first: together they are half there, not each of them
    if (!blobPage) blobPage = document.createElement('canvas');
    if (blobPage.width !== w || blobPage.height !== h) { blobPage.width = w; blobPage.height = h; }
    var b = blobPage.getContext('2d');
    b.clearRect(0, 0, w, h);
    f.blobs.forEach(function (blob, i) {
      var turn = seconds % LOOP_S[i] / LOOP_S[i], r = RADIUS[i] * SIDE;
      var x = (CENTRE_X[i] + REACH_X[i] * Math.sin(2 * Math.PI * (TURNS_X[i] * turn + PHASE_X[i]))) * w;
      var y = (CENTRE_Y[i] + REACH_Y[i] * Math.sin(2 * Math.PI * (TURNS_Y[i] * turn + PHASE_Y[i]))) * h;
      b.drawImage(blob, x - r, y - r, 2 * r, 2 * r);
    });
    g.globalAlpha = alpha * (f.dark ? 0.55 : 0.5);
    g.drawImage(blobPage, 0, 0);
  }

  function drawStage(canvas, now, seconds) {
    if (!shown) return;
    if (still.matches) seconds = 0;
    var cw = canvas.clientWidth || window.innerWidth, ch = canvas.clientHeight || window.innerHeight;
    var w = cw >= ch ? SIDE : Math.max(8, Math.round(SIDE * cw / ch)), h = cw >= ch ? Math.max(8, Math.round(SIDE * ch / cw)) : SIDE;
    if (canvas.width !== w || canvas.height !== h) { canvas.width = w; canvas.height = h; }
    var g = canvas.getContext('2d'), k = before ? clamp((now - crossFrom) / CROSS, 0, 1) : 1;
    if (before) layer(g, w, h, before, seconds, 1);
    layer(g, w, h, shown, seconds, k);
    g.globalAlpha = 1;
    if (k >= 1) before = null;
  }

  // ---------------------------------------------------------------- one cover for all of it
  var coverUrl = null, coverDark = false, asked = 0;
  function wear(image, done) {
    var f = frostOf(image, dark());
    dressMini(image && copyOf(image, 24).data);
    before = still.matches ? null : shown;
    shown = f;
    crossFrom = performance.now();
    root.setAttribute('data-one-stage', f.dark ? 'dark' : 'light');
    var t = css(f.text);
    var vars = {
      '--o-text': t, '--o-second': css(f.text, f.dark ? 0.86 : 0.78), '--o-icon': f.dark ? '#fff' : t, '--o-bar': f.dark ? t : css(f.text, 0.8),
      '--o-time': f.dark ? '#f5f5f5' : t, '--o-seek': css(f.seek), '--o-soft': css(f.text, 0.12), '--o-softer': css(f.text, 0.07),
      '--o-quiet': css(f.text, f.dark ? 0.45 : 0.6), '--o-track': css(f.text, 0.4), '--o-back': f.dark ? '#111114' : '#fcfcff'
    };
    Object.keys(vars).forEach(function (n) { root.style.setProperty(n, vars[n]); });
    wave.colors(f.seek, f.text);
    if (done) done();
  }

  /** The song's cover, or the theme under it, changed: new colours everywhere. `done` is called when they are there. */
  function cover(url, done) {
    url = url || '';
    if (!on() || url === coverUrl && coverDark === dark()) return;
    coverUrl = url;
    coverDark = dark();
    var mine = ++asked;
    if (!url) { wear(null, done); return; }
    var image = new Image();
    image.crossOrigin = 'anonymous';
    image.onload = function () {
      if (mine !== asked || !on()) return;
      try { wear(image, done); } catch (_) { wear(null, done); }   // a cover from elsewhere may not be read
    };
    image.onerror = function () { if (mine === asked && on()) wear(null, done); };
    image.src = url;
  }

  // ---------------------------------------------------------------- the wave on the seek bar
  var wave = (function () {
    var LINE = 5, HANDLE = 14, RING = 2, GLOW = 14, GAP = 3.5, TALL = 5, STEP = 2, CYCLES = 3, DRIFT = 4.5, REST = 0.4, PAD = 10;
    // from the back to the front: length in thirds of the bar, height, where it starts
    var LENGTH = [1 / 0.7, 1 / 1.3, 1 / 1.7, 1 / 2, 1 / 0.9], HEIGHT = [1, 0.7, 0.55, 0.4, 0.85], TURN = [0, 2.51, 3.77, 5.03, 1.26];
    var shade = [], accent = WHITE, text = WHITE, handle = WHITE, standing = 0, held = 0, drifted = 0, drawnAt = 0, page = null, moving = false;

    function hsv(c) {
      var mx = Math.max(c[0], c[1], c[2]), mn = Math.min(c[0], c[1], c[2]);
      return [hsl(c)[0], mx ? (mx - mn) / mx : 0, mx / 255];
    }
    function fromHsv(h, s, v) {
      s = Math.min(1, s); v = Math.min(1, v);
      return [5, 3, 1].map(function (n) { var k = (n + h / 60) % 6; return 255 * (v - v * s * Math.max(0, Math.min(k, 4 - k, 1))); });
    }
    function colors(a, t) {
      accent = a; text = t;
      var h = hsv(a), deep = luminance(a) < 0.18;   // on a light page the bar is deep, and so are its shades
      var of = function (deg, s, v) { return fromHsv((h[0] + deg) % 360, h[1] * s, h[2] * v); };
      var grey = [136, 136, 136];
      shade = h[1] < 0.1 ? [a, mix(a, grey, 0.35), mix(a, grey, 0.5), mix(a, grey, 0.75)]
        : deep ? [a, of(0, 0.8, 1.35), of(8, 1, 0.8), of(0, 1, 0.4)] : [a, of(0, 0.58, 1.4), of(8, 1.2, 1.06), of(0, 1, 0.8)];
      shade = shade.map(function (c) { return css(c); });
      shade.push(css(deep ? a : mix(a, WHITE, 0.25), 0.25));
      // the ring is white: a bar as light as that has a dark handle in it
      handle = contrast(WHITE, a) < 1.35 ? mix(a, BLACK, 0.72) : a;
    }

    // cubic-bezier(.22, .25, .63, 1), from a table
    var ENDS = [];
    for (var i = 0; i <= 64; i++) {
      var lo = 0, hi = 1, m = 0;
      for (var k = 0; k < 24; k++) { m = (lo + hi) / 2; if (3 * (1 - m) * (1 - m) * m * 0.22 + 3 * (1 - m) * m * m * 0.63 + m * m * m < i / 64) lo = m; else hi = m; }
      ENDS.push(3 * (1 - m) * (1 - m) * m * 0.25 + 3 * (1 - m) * m * m + m * m * m);
    }

    function hills(g, left, end, ground, span, dpr) {
      var far = end - left, tall = TALL * standing * clamp(far / (span / 6), 0, 1);
      if (tall < 0.25) return;
      // on a layer of their own: they lighten each other, never the page behind them
      var w = Math.ceil((far + 1) * dpr), h = Math.ceil((2 * TALL + 2) * dpr), room = Math.ceil((span + 2) * dpr);
      if (!page) page = document.createElement('canvas');
      if (page.width !== room || page.height !== h) { page.width = room; page.height = h; }
      var p = page.getContext('2d'), low = 2 * TALL + 2;
      p.setTransform(dpr, 0, 0, dpr, 0, 0);
      p.clearRect(0, 0, room, low);
      for (var i = 0; i < 5; i++) {
        var per = 2 * Math.PI * CYCLES / (span * LENGTH[i]), at = TURN[i] - DRIFT * drifted;
        p.beginPath();
        p.moveTo(0, low);
        for (var x = 0; ; x = Math.min(x + STEP, far)) {
          var fromEnd = clamp(Math.min(x, far - x) / (far / 2), 0, 1), open = 2 * Math.sqrt(fromEnd) - fromEnd;
          p.lineTo(x, low - 1 - HEIGHT[i] * open * (1 - open * Math.sin(x * per + at)) * ENDS[Math.round(fromEnd * 64)] * tall);
          if (x >= far) break;
        }
        p.lineTo(far, low);
        p.fillStyle = shade[i];
        p.globalCompositeOperation = i === 2 || i === 3 ? 'screen' : 'source-over';
        p.fill();
      }
      g.drawImage(page, 0, 0, w, h, left, ground + 1 - low, w / dpr, h / dpr);
    }

    /** `part` of the song played; `runs`: it plays and nobody holds the handle. */
    function draw(g, w, h, part, runs, grab, now, dpr) {
      var dt = drawnAt ? clamp((now - drawnAt) / 1000, 0, 0.064) : 0;
      drawnAt = now;
      var goal = runs && !still.matches ? 1 : 0, hold = grab ? 1 : 0;
      standing += (goal - standing) * (1 - Math.exp(-9 * dt));
      held += (hold - held) * (1 - Math.exp(-16 * dt));
      if (still.matches || Math.abs(goal - standing) < 0.004) standing = goal;
      if (still.matches || Math.abs(hold - held) < 0.004) held = hold;
      moving = standing !== goal || held !== hold;
      if (goal) drifted += dt;
      var r = HANDLE / 2, left = PAD + LINE / 2, right = w - PAD - LINE / 2, y = h / 2;
      var from = left + r - LINE / 2, at = from + (right - r + LINE / 2 - from) * part, next = at + r + RING / 2 + GAP + LINE / 2;
      g.lineCap = 'round';
      g.lineWidth = LINE;
      if (next < right) { g.strokeStyle = css(text, REST); g.beginPath(); g.moveTo(next, y); g.lineTo(right, y); g.stroke(); }
      hills(g, left, at, y - LINE / 2, right - left, dpr);
      g.strokeStyle = css(accent); g.beginPath(); g.moveTo(left, y); g.lineTo(at, y); g.stroke();
      var grown = 1 + 0.12 * held, glow = g.createRadialGradient(at, y, 0, at, y, GLOW * grown);
      glow.addColorStop(HANDLE / 2 / GLOW, css(accent, 0.47));
      glow.addColorStop(1, css(accent, 0));
      g.fillStyle = glow; g.beginPath(); g.arc(at, y, GLOW * grown, 0, 7); g.fill();
      g.fillStyle = css(handle); g.beginPath(); g.arc(at, y, (r - RING / 2) * grown, 0, 7); g.fill();
      g.strokeStyle = '#fff'; g.lineWidth = RING * grown; g.beginPath(); g.arc(at, y, r * grown, 0, 7); g.stroke();
    }
    return { colors: colors, draw: draw, get moving() { return moving; } };
  })();

  // ---------------------------------------------------------------- glyphs, in a 24-unit box
  var LINES = 'fill="none" stroke="currentColor" stroke-width="1.5" stroke-linecap="round" stroke-linejoin="round"';
  function glyph(body, more) { return '<svg viewBox="0 0 24 24" ' + LINES + ' aria-hidden="true"' + (more || '') + '>' + body + '</svg>'; }
  var TRIANGLE = 'M8.762 19.519L18.011 13.476C19.148 12.82 19.148 11.18 18.011 10.524L8.762 4.481C7.626 3.825 6.205 4.645 6.205 5.957V18.042C6.205 19.355 7.626 20.175 8.762 19.519Z';

  function skip(back) {
    var one = function (cls, dx) { return '<g class="' + cls + '"><path transform="translate(' + dx + ' 0) translate(12.53 12) scale(.6 .78) translate(-12.53 -12)" d="' + TRIANGLE + '"/></g>'; };
    return '<svg viewBox="0 0 24 24" class="one-skip" fill="currentColor" aria-hidden="true"><g' + (back ? ' transform="matrix(-1 0 0 1 24 0)"' : '') + '>'
      + one('sk-in', -5.235) + one('sk-a', -5.235) + one('sk-b', 2.27) + '<rect x="18.7" y="6" width="1.8" height="12" rx=".9"/></g></svg>';
  }
  var maskNo = 0;
  function shuffle() {   // the slash and the gap round it grow while it is off (one.css)
    var id = 'one-cut-' + (++maskNo);
    return glyph('<mask id="' + id + '" maskUnits="userSpaceOnUse" x="0" y="0" width="24" height="24" stroke="none"><rect width="24" height="24" fill="#fff"/>'
      + '<path class="sh-cut" pathLength="1" d="M5.5 3.2L21.1 19.6" stroke="#000" stroke-width="3.9"/></mask><g mask="url(#' + id + ')">'
      + '<path d="M3.2 7.2H6.2C11 7.2 12 16.8 16.8 16.8H20.2M3.2 16.8H6.2C11 16.8 12 7.2 16.8 7.2H20.2M17.8 4.6L20.4 7.2L17.8 9.8M17.8 14.2L20.4 16.8L17.8 19.4"/></g>'
      + '<path class="sh-slash" pathLength="1" d="M4.2 3.8L19.8 20.2"/>');
  }
  /** Off: the letter over one arrow; on: the arrow closes to a ring round it, with a 1 in it for this song only. */
  function repeat() {
    var arc = function (from, sweep) {
      var p = [from, from + sweep].map(function (a) { a *= Math.PI / 180; return (12 + 8.8 * Math.cos(a)).toFixed(2) + ' ' + (12 + 7.4 * Math.sin(a)).toFixed(2); });
      return 'M' + p[0] + 'A8.8 7.4 0 ' + (sweep > 180 ? 1 : 0) + ' 1 ' + p[1];
    };
    return glyph('<path class="rp-arrow" d="M4.4 19H19.4M16.8 16.4L19.5 19"/><path class="rp-ring" d="' + arc(155, 205) + arc(20, 110) + 'M18.4 9.6L20.8 12L22.6 9.4"/>'
      + '<path class="rp-all"/><path class="rp-one"/>', ' class="one-repeat"');
  }
  var STATIC = {
    queue: glyph('<path d="M3.2 5.6H20.4M3.2 11.6H12.2M3.2 17.6H9.6M17.4 17.4V10Q18.2 11.9 20.8 12.2"/><circle cx="15.5" cy="17.4" r="1.9"/>'),
    lyrics: glyph('<path d="M7.2 4H16.8C19.4 4 20.8 5.5 20.8 8V12.6C20.8 15.1 19.4 16.6 16.8 16.6H13L9.2 20V16.6H7.2C4.6 16.6 3.2 15.1 3.2 12.6V8C3.2 5.5 4.6 4 7.2 4Z"/>'
      + [8.9, 13.5].map(function (x) { return '<circle cx="' + x + '" cy="10.9" r="1.25" fill="currentColor" stroke="none"/><path stroke-width="1.1" d="M' + (x - 0.7) + ' 10.6Q' + (x - 0.7) + ' 8.8 ' + (x + 0.9) + ' 8.1"/>'; }).join('')),
    close: glyph('<path stroke-width="1.8" d="M4 8.6L12 16L20 8.6"/>'),
    eq: '<svg viewBox="0 0 24 24" fill="currentColor" aria-hidden="true">' + [2, 6, 4, 3].map(function (high, i) {
      var dots = '';
      for (var k = 0; k < high; k++) dots += '<circle cx="' + (6.9 + i * 3.4) + '" cy="' + (19.6 - k * 3) + '" r="1.05"/>';
      return dots;
    }).join('') + '</svg>',
    device: glyph('<path d="M3.2 9.4H6.4L11.6 5V19L6.4 14.6H3.2Z"/><path stroke-width="1.3" d="M15.2 9.3L20.6 14.5L17.9 17V7L20.6 9.5L15.2 14.7"/>'),
    more: '<svg viewBox="0 0 24 24" fill="currentColor" aria-hidden="true"><circle cx="12" cy="5" r="1.7"/><circle cx="12" cy="12" r="1.7"/><circle cx="12" cy="19" r="1.7"/></svg>',
    plus: glyph('<path d="M12 4.5V19.5M4.5 12H19.5"/>'),
    sort: glyph('<path d="M5 4.6V19M2.6 16.6L5 19.2L7.4 16.6M9.6 5.4H21.4M9.6 11H18.4M9.6 16.6H15.4"/>')
  };
  /** The glyph this style has for an icon name, else the common one. */
  function icon(name) {
    if (name === 'play') return '<svg viewBox="0 0 24 24" class="one-play" fill="currentColor" aria-hidden="true"><path/></svg>';
    if (name === 'prev' || name === 'next') return skip(name === 'prev');
    if (name === 'shuffle') return shuffle();
    if (name === 'repeat') return repeat();
    return STATIC[name] || window.Icons.svg(name);
  }

  // ---- play turning into pause: both outlines as the same number of points, so that the style sheet can move one to the other
  var shapes = null;
  function buildShapes() {
    var maker = document.createElementNS('http://www.w3.org/2000/svg', 'path'), POINTS = 720, CHAIN = 96;
    function outline(d) {
      maker.setAttribute('d', d);
      var len = maker.getTotalLength(), out = [], area = 0, i;
      for (i = 0; i < POINTS; i++) { var p = maker.getPointAtLength(len * i / POINTS); out.push([p.x, p.y]); }
      for (i = 0; i < POINTS; i++) { var n = out[(i + 1) % POINTS]; area += out[i][0] * n[1] - out[i][1] * n[0]; }
      return area >= 0 ? out : out.reverse();
    }
    function clip(pts, cut, left) {
      var out = [];
      pts.forEach(function (a, i) {
        var b = pts[(i + 1) % pts.length], ina = left ? a[0] <= cut : a[0] >= cut, inb = left ? b[0] <= cut : b[0] >= cut;
        if (ina) out.push(a);
        if (ina !== inb) out.push([cut, a[1] + (b[1] - a[1]) * (cut - a[0]) / (b[0] - a[0])]);
      });
      return out;
    }
    function nearest(p, x, y) {
      var at = 0, best = Infinity;
      p.forEach(function (q, i) { var d = (q[0] - x) * (q[0] - x) + (q[1] - y) * (q[1] - y); if (d < best) { best = d; at = i; } });
      return at;
    }
    /** The outline from one point round to another, as CHAIN points evenly along its length. */
    function chain(p, a, b) {
      var q = [a], i = nearest(p, a[0], a[1]), last = nearest(p, b[0], b[1]), d = [0], out = [], s = 1;
      for (; i !== last; i = (i + 1) % p.length) q.push(p[i]);
      q.push(b);
      for (i = 1; i < q.length; i++) d.push(d[i - 1] + Math.hypot(q[i][0] - q[i - 1][0], q[i][1] - q[i - 1][1]));
      for (i = 0; i < CHAIN; i++) {
        var want = d[d.length - 1] * i / (CHAIN - 1);
        while (s < d.length - 1 && d[s] < want) s++;
        var t = d[s] > d[s - 1] ? (want - d[s - 1]) / (d[s] - d[s - 1]) : 0;
        out.push((q[s - 1][0] + (q[s][0] - q[s - 1][0]) * t).toFixed(2) + ' ' + (q[s - 1][1] + (q[s][1] - q[s - 1][1]) * t).toFixed(2));
      }
      return 'M' + out.join('L') + 'Z';
    }
    function bar(x0, x1) {
      var r = 1.7735, a = 'A' + r + ' ' + r + ' 0 0 1 ';
      return 'M' + (x0 + r) + ' 4.541H' + (x1 - r) + a + x1 + ' ' + (4.541 + r) + 'V' + (19.459 - r) + a + (x1 - r) + ' 19.459H' + (x0 + r) + a + x0 + ' ' + (19.459 - r) + 'V' + (4.541 + r) + a + (x0 + r) + ' 4.541Z';
    }
    var whole = outline(TRIANGLE), xs = whole.map(function (p) { return p[0]; }), cut = (Math.min.apply(null, xs) + Math.max.apply(null, xs)) / 2;
    var play = '', pause = '';
    [true, false].forEach(function (left) {
      var part = clip(whole, cut, left), ys = part.filter(function (p) { return p[0] === cut; }).map(function (p) { return p[1]; });
      var up = [cut, Math.min.apply(null, ys)], low = [cut, Math.max.apply(null, ys)];
      var edge = outline(left ? bar(6.2504, 9.7974) : bar(14.2026, 17.7496)), face = left ? 9.7974 : 14.2026;
      play += left ? chain(part, low, up) : chain(part, up, low);
      pause += left ? chain(edge, [face, 17], [face, 7]) : chain(edge, [face, 7], [face, 17]);
    });
    shapes = { play: 'path("' + play + '")', pause: 'path("' + pause + '")' };
  }
  function showPlay(button, playing) {
    var path = button && button.querySelector('.one-play path');
    if (!path) return;
    if (!shapes) buildShapes();
    path.style.setProperty('d', playing ? shapes.pause : shapes.play);
  }

  // ---- a click moves the glyph
  document.addEventListener('click', function (e) {
    var b = on() && e.target.closest && e.target.closest('button'), s = b && b.querySelector('.one-skip');
    if (!s) return;
    s.classList.remove('is-going');
    void s.getBoundingClientRect();
    s.classList.add('is-going');
  }, true);

  /** A like: small hearts rise from the button, fan out and fade. */
  function hearts(button) {
    if (!on() || !button || still.matches) return;
    var r = button.getBoundingClientRect(), nest = document.createElement('div');
    if (!r.width) return;
    nest.className = 'one-hearts';
    nest.style.left = (r.left + r.width / 2) + 'px';
    nest.style.top = (r.top + r.height / 2) + 'px';
    nest.style.color = getComputedStyle(button).color;
    var between = function (a, b) { return a + Math.random() * (b - a); }, last = 0;
    document.body.appendChild(nest);
    for (var i = 0; i < 10; i++) {
      var h = document.createElement('i'), far = between(50, 200), lean = between(-40, 40), ms = between(800, 2000), small = between(0.1, 0.5), big = between(0.6, 1);
      h.innerHTML = window.Icons.svg('heartFill');
      nest.appendChild(h);
      var steps = [];
      for (var k = 0; k <= 10; k++) {
        var t = k / 10, way = (-90 + lean + (lean > 0 ? -20 : 20) * t) * Math.PI / 180;
        steps.push({
          opacity: t < 0.2 ? 0 : t < 0.4 ? 0.6 * (t - 0.2) / 0.2 : 0.6 * (1 - (t - 0.4) / 0.6),
          transform: 'translate(' + (Math.cos(way) * far * t).toFixed(1) + 'px,' + (Math.sin(way) * far * t).toFixed(1) + 'px) scale(' + (small + (big - small) * t).toFixed(3) + ')'
        });
      }
      h.animate(steps, { duration: ms, delay: i * 50, easing: 'cubic-bezier(.07,.42,.4,1)', fill: 'both' });
      last = Math.max(last, i * 50 + ms);
    }
    setTimeout(function () { nest.remove(); }, last + 50);
  }

  // ---------------------------------------------------------------- the ring round the mini player's button
  function ring(button, part) {
    var c = button && button.querySelector('.one-ring .is-far');
    if (c) c.style.strokeDashoffset = (1 - part).toFixed(4);
  }
  var RING = '<svg class="one-ring" viewBox="0 0 40 40" fill="none" aria-hidden="true"><circle cx="20" cy="20" r="18.75"/><circle class="is-far" cx="20" cy="20" r="18.75" pathLength="1"/></svg>';

  // ---------------------------------------------------------------- the song that plays, in a list
  // Three columns of dots that jump to the music, ten times a second; at rest one row of them.
  var DOT_MS = 100, LOOK_MS = 700, MOST = 5, high = [3, 3, 3], want = [2, 5, 3], beat = 0;
  function seen(el) {
    if (!el.checkVisibility() || document.body.classList.contains('np-is-open') && el.closest('#stage')) return false;
    var r = el.getBoundingClientRect();
    return r.bottom > 0 && r.top < window.innerHeight;
  }
  function step() {
    var list = Array.prototype.filter.call(document.querySelectorAll('.is-playing .t-eq, .eq-bars'), seen);
    var runs = root.getAttribute('data-playing') === '1' && !still.matches;
    for (var i = 0; i < 3; i++) {
      if (!runs) want[i] = 3; else if (high[i] === want[i]) want[i] = Math.floor(Math.random() * (MOST + 1));
      high[i] += Math.sign(want[i] - high[i]);
    }
    var rest = !runs && high.join() === '3,3,3';
    list.forEach(function (el) {
      el.classList.toggle('is-live', !rest);
      for (var i = 0; i < 3; i++) if (el.children[i]) el.children[i].style.setProperty('--n', high[i]);
    });
    beat = rest ? 0 : setTimeout(step, list.length ? DOT_MS : LOOK_MS);   // nobody sees them: only look now and then
  }
  /** Starts or stops the beat: called when the song, the page or the window changes. */
  function dots() {
    clearTimeout(beat);
    beat = 0;
    if (on() && !document.hidden && !window.__prismWinHidden) beat = setTimeout(step, 0);
  }

  // ---------------------------------------------------------------- the lyrics: each row starts a little after the one over it
  var SETTLE = 400, LATER = 0.06, STEPS = 6, READ_MS = 5000, readUntil = 0;
  function reading() { return performance.now() < readUntil; }
  var readTimer = 0;
  function read(panel) {
    readUntil = performance.now() + READ_MS;
    panel.classList.add('is-reading');
    clearTimeout(readTimer);
    readTimer = setTimeout(function () { panel.classList.remove('is-reading'); }, READ_MS);
  }
  /** Brings line `at` to its place; the lines round it are as clear as they are near. */
  function glide(panel, lines, at, quiet) {
    lines.forEach(function (n, i) { var far = Math.min(5, Math.abs(i - at)); if (n.dataset.far !== String(far)) n.dataset.far = far; });
    if (at < 0 || !lines[at] || reading()) return;
    var from = panel.scrollTop;
    panel.scrollTop = lines[at].offsetTop - lines[0].offsetTop;
    var moved = panel.scrollTop - from;
    if (quiet || still.matches || Math.abs(moved) < 1) return;
    // the list is already there: the rows that can be seen run to their places
    var area = panel.clientHeight + Math.abs(moved);
    lines.forEach(function (n, i) {
      var y = n.offsetTop - lines[at].offsetTop;
      if (y < -area || y > area) return;
      var late = LATER * clamp(i - at, 0, STEPS);
      n.animate([{ translate: '0 ' + moved.toFixed(1) + 'px' }, { translate: '0 0' }],
        { duration: SETTLE * (1 - LATER * STEPS), delay: SETTLE * late, easing: 'cubic-bezier(.41,0,.12,.99)', fill: 'backwards' });
    });
  }

  window.One = {
    on: on, icon: icon, showPlay: showPlay, hearts: hearts, ring: ring, RING: RING, CROSS: CROSS,
    cover: cover, forget: function () { coverUrl = null; shown = before = null; asked++; root.removeAttribute('data-one-stage'); },
    drawStage: drawStage, wave: wave, dots: dots, glide: glide, read: read
  };
})();
