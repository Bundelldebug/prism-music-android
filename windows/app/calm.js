/*
 * B1F1: the small endless animations (playing bars, the record, the play button's shape) at 60 steps a second.
 *
 * A CSS animation moves in every frame of the screen. On a 180 Hz screen four bars of 15 px made the whole window be
 * put together 180 times a second, which cost more than everything else in the player. On such screens the same curves
 * are worked out here instead, in the same frames as the player's own drawing. Whatever is moved here carries
 * data-calm, which switches its CSS animation off (prism.css, android.css). Screens up to 90 Hz keep the CSS ones,
 * and so does everything that stands still.
 */
(function () {
  'use strict';
  var root = document.documentElement;
  var STEP = 1000 / 60, LOOK = 250;
  var live = [], frame = 0, last = 0, lookedAt = 0, raf = 0, timer = 0;

  function calm() { return frame > 0 && frame < 11; }
  function asleep() { return document.hidden || window.__prismWinHidden; }
  function playing() { return root.getAttribute('data-playing') === '1'; }
  function playerOpen() { return !!document.body && document.body.classList.contains('np-is-open'); }

  /** CSS ease-in-out, cubic-bezier(.42, 0, .58, 1), from a table. */
  var EASE = (function () {
    var out = [];
    for (var i = 0; i <= 64; i++) {
      var lo = 0, hi = 1, m = 0;
      for (var k = 0; k < 24; k++) {
        m = (lo + hi) / 2;
        var x = 3 * (1 - m) * (1 - m) * m * 0.42 + 3 * (1 - m) * m * m * 0.58 + m * m * m;
        if (x < i / 64) lo = m; else hi = m;
      }
      out.push(3 * (1 - m) * m * m + m * m * m);
    }
    return out;
  })();
  function ease(k) {
    var at = Math.max(0, Math.min(64, k * 64)), i = Math.min(63, Math.floor(at));
    return EASE[i] + (EASE[i + 1] - EASE[i]) * (at - i);
  }
  /** Up and down again: 0 → 1 → 0 within 2, eased both ways. */
  function sway(k) { k = ((k % 2) + 2) % 2; return ease(k < 1 ? k : 2 - k); }

  // the same numbers as @keyframes eqBounce / prismEq / cdSpin / eBlob
  var EQ = [[720, 0], [620, 160], [820, 80], [680, 240]], ROW = [[680, 0], [560, 240], [760, 450], [620, 150]];
  var BLOB = [[0, 0, [50, 50, 50, 50, 50, 50, 50, 50]], [0.25, 45, [34, 34, 34, 34, 34, 34, 34, 34]], [0.5, 120, [46, 54, 42, 58, 55, 44, 56, 45]],
    [0.75, 210, [38, 38, 38, 38, 38, 38, 38, 38]], [1, 0, [50, 50, 50, 50, 50, 50, 50, 50]]];
  var KINDS = {
    eqBounce: {
      bars: true,
      on: function (el) { return el.classList.contains('is-anim'); },
      draw: function (el, t) { bars(el, EQ, function (b) { return 0.27 + 0.73 * (t < b[1] ? 0 : sway((t - b[1]) / (b[0] / 2))); }); }
    },
    prismEq: {
      bars: true,
      on: function (el) { return !el.closest('.is-paused'); }, holds: true,
      draw: function (el, t) { bars(el, ROW, function (b) { return 0.28 + 0.72 * sway((t + b[1]) / b[0]); }); }
    },
    cdSpin: {
      on: function () { return true; },
      draw: function (el, t) { el.style.transform = 'rotate(' + (t % 9000 / 25).toFixed(2) + 'deg)'; }
    },
    eBlob: {
      on: function () { return playing(); },
      draw: function (el, t) {
        var k = t % 7000 / 7000, i = Math.min(3, Math.floor(k * 4)), a = BLOB[i], b = BLOB[i + 1], e = ease(k * 4 - i);
        var r = a[2].map(function (v, n) { return (v + (b[2][n] - v) * e).toFixed(2) + '%'; });
        el.style.setProperty('--blob', r.slice(0, 4).join(' ') + ' / ' + r.slice(4).join(' '));
        el.style.setProperty('--blob-turn', (a[1] + (b[1] - a[1]) * e).toFixed(2) + 'deg');
      }
    }
  };

  /**
   * The bars are painted on a small canvas over the real ones, which are hidden meanwhile: moving four elements makes
   * the browser sort all layers of the window again in every frame, a changed canvas does not.
   */
  function bars(el, list, height) {
    var c = el.calmCanvas;
    if (!c) return;
    var g = c.getContext('2d'), m = c.calmBars;
    g.setTransform(1, 0, 0, 1, 0, 0);
    g.clearRect(0, 0, c.width, c.height);
    g.fillStyle = m.color;
    for (var i = 0; i < m.x.length && i < list.length; i++) {
      var s = height(list[i]), y = m.low ? m.box - m.tall * s : (m.box - m.tall * s) / 2;
      g.setTransform(1, 0, 0, m.dpr * s, m.x[i], y * m.dpr);
      g.beginPath(); g.roundRect(0, 0, m.wide[i], m.tall, m.wide[i] / 2); g.fill();
    }
  }

  /** Where the real bars stand and what colour they have (the theme and the accent may change). */
  function measureBars(el) {
    var c = el.calmCanvas, list = Array.prototype.filter.call(el.children, function (n) { return n.tagName === 'I'; });
    var box = el.getBoundingClientRect();
    if (!list.length || !box.width) return;
    if (!c) {
      c = el.calmCanvas = document.createElement('canvas');
      c.className = 'calm-bars';
      el.appendChild(c);
    }
    var dpr = window.devicePixelRatio || 1, w = Math.round(box.width * dpr), h = Math.round(box.height * dpr);
    if (c.width !== w || c.height !== h) { c.width = w; c.height = h; }
    // the browser puts a box's sides on whole pixels: so do these
    var side = function (v) { return Math.round(v * dpr); };
    var rects = list.map(function (n) { return n.getBoundingClientRect(); });
    c.calmBars = {
      dpr: dpr, box: box.height, tall: list[0].offsetHeight, low: el.classList.contains('eq-bars'), color: getComputedStyle(list[0]).backgroundColor,
      x: rects.map(function (r) { return side(r.left) - side(box.left); }),
      wide: rects.map(function (r) { return Math.max(1, side(r.right) - side(r.left)); })
    };
  }

  /** A CSS animation of this kind began: from here on it is moved by hand. */
  function take(e) {
    var kind = KINDS[e.animationName];
    if (!kind || !calm()) return;
    var el = /^(eqBounce|prismEq)$/.test(e.animationName) ? e.target.parentElement : e.target;
    if (!el || el.dataset.calm || !kind.on(el)) return;
    el.dataset.calm = '1';
    live.push({ el: el, kind: kind, at: 0, seen: true });
    if (kind.bars) measureBars(el);
    kind.draw(el, 0);
    kick();
  }

  /** Gives an element back to the style sheet. */
  function release(item) {
    delete item.el.dataset.calm;
    item.el.style.removeProperty('transform');
    item.el.style.removeProperty('--blob');
    item.el.style.removeProperty('--blob-turn');
    if (item.el.calmCanvas) { item.el.calmCanvas.remove(); item.el.calmCanvas = null; }
  }

  /** Whether somebody can see it move. */
  function shown(el, behind) {
    if (behind && el.closest('#stage') || !el.checkVisibility()) return false;
    var r = el.getBoundingClientRect();
    return r.bottom > 0 && r.top < window.innerHeight && r.right > 0 && r.left < window.innerWidth;
  }

  function look() {
    var behind = playerOpen();
    live = live.filter(function (item) {
      if (!item.el.isConnected) return false;
      if (item.kind.bars && root.getAttribute('data-one') === '1') { release(item); return false; }   // that style has dots (one.js)
      var on = item.kind.on(item.el);
      if (!on && !item.kind.holds) { release(item); return false; }   // a paused row keeps its bars where they are
      item.seen = on && shown(item.el, behind);
      if (item.seen && item.kind.bars) measureBars(item.el);
      return true;
    });
  }

  /** Moves them all to this frame's time; returns how many are moving. */
  function step(now) {
    var dt = Math.max(0, Math.min(100, now - last)), n = 0;
    last = now;
    if (!live.length) return 0;
    if (now - lookedAt >= LOOK) { lookedAt = now; look(); }
    live.forEach(function (item) {
      if (!item.seen) return;
      n++;
      item.at += dt;
      item.kind.draw(item.el, item.at);
    });
    return n;
  }

  function stop() {
    if (raf) { cancelAnimationFrame(raf); raf = 0; }
    if (timer) { clearTimeout(timer); timer = 0; }
  }

  function ask() { timer = 0; raf = requestAnimationFrame(tick); }

  function tick(now) {
    raf = 0;
    if (asleep() || playerOpen() && playing()) return;   // the open player calls step() in its own frames
    var n = step(now);
    if (n) timer = setTimeout(ask, Math.max(0, (Math.max(1, Math.round(STEP / frame)) - 0.5) * frame - (performance.now() - now)));
    else if (live.length && playing()) timer = setTimeout(ask, LOOK * 2);
  }

  /** Something started, stopped, opened or closed: look again. */
  function kick() {
    stop();
    lookedAt = 0;
    if (live.length && !asleep()) ask();
  }

  /** One frame of this screen takes so long (ms). */
  function screen(ms) {
    frame = ms;
    if (!calm()) { live.forEach(release); live = []; }
    kick();
  }

  document.addEventListener('animationstart', take, true);
  var wasOpen = playerOpen();
  new MutationObserver(function () { if (playerOpen() !== wasOpen) { wasOpen = !wasOpen; kick(); } })
    .observe(document.body, { attributes: true, attributeFilter: ['class'] });
  window.Calm = { step: step, kick: kick, screen: screen };
})();
