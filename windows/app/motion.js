/* ==========================================================================
   Prism PC motion: wide video thumbnails, the A-style sheet with its flying cover,
   cover crossfades and the title swipe. Same rules as Dock/NowPlaying on Android.
   ========================================================================== */
(function () {
  'use strict';

  var root = document.documentElement;
  var calmQuery = window.matchMedia('(prefers-reduced-motion: reduce)');
  var hooks = {};

  function $(id) { return document.getElementById(id); }
  function clamp(v, a, b) { return v < a ? a : (v > b ? b : v); }
  function lerp(a, b, k) { return a + (b - a) * k; }
  function calm() { return calmQuery.matches; }
  /** The A and G styles have the continuous motion; the Android style keeps its own. */
  function one() { return root.getAttribute('data-one') === '1'; }
  function fluid() { return one() || root.getAttribute('data-style') === 'a' && root.getAttribute('data-e') !== '1'; }

  // ---------------------------------------------------------------- wide thumbnails
  var VIDEO_ART = /^https?:\/\/(?:i\d*\.ytimg\.com|img\.youtube\.com)\/vi(?:_webp)?\/([\w-]{11})\//;
  function videoId(url) { var match = VIDEO_ART.exec(String(url || '')); return match ? match[1] : ''; }
  /** An ordinary YouTube video: its picture is 16:9, not a square album cover. */
  function isWide(url) { return !!videoId(url); }
  function wideCls(url) { return isWide(url) ? ' is-wide' : ''; }

  // ---------------------------------------------------------------- spring and tween
  function Spring(stiffness, damping, onStep, onRest) {
    this.k = stiffness;
    this.c = 2 * damping * Math.sqrt(stiffness);
    this.onStep = onStep;
    this.onRest = onRest;
    this.x = 0; this.v = 0; this.target = 0;
    this.eps = 0.001;
    this.raf = 0;
    this.last = 0;
    this.tick = this.tick.bind(this);
  }
  Spring.prototype.halt = function () { if (this.raf) cancelAnimationFrame(this.raf); this.raf = 0; };
  Spring.prototype.set = function (x) { this.halt(); this.x = x; this.v = 0; this.onStep(x); };
  Spring.prototype.to = function (target, v) {
    this.target = target;
    if (typeof v === 'number') this.v = v;
    if (calm()) { this.set(target); if (this.onRest) this.onRest(target); return; }
    if (!this.raf) { this.last = 0; this.raf = requestAnimationFrame(this.tick); }
  };
  Spring.prototype.tick = function (now) {
    var dt = this.last ? Math.min(0.05, (now - this.last) / 1000) : 1 / 120;
    this.last = now;
    for (var left = dt; left > 0; left -= 0.002) {
      var h = Math.min(0.002, left);
      this.v += (-this.k * (this.x - this.target) - this.c * this.v) * h;
      this.x += this.v * h;
    }
    if (Math.abs(this.x - this.target) < this.eps && Math.abs(this.v) < this.eps * 20) {
      this.raf = 0;
      this.x = this.target; this.v = 0;
      this.onStep(this.x);
      if (this.onRest) this.onRest(this.x);
      return;
    }
    this.raf = requestAnimationFrame(this.tick);
    this.onStep(this.x);
  };

  // cubic-bezier(0, 0, .2, 1)
  function easeOut(t) {
    var lo = 0, hi = 1, s = t;
    for (var i = 0; i < 18; i++) {
      s = (lo + hi) / 2;
      if (3 * (1 - s) * s * s * 0.2 + s * s * s < t) lo = s; else hi = s;
    }
    return 3 * (1 - s) * s * s + s * s * s;
  }
  function tween(from, to, ms, step, done) {
    if (calm()) { step(to); if (done) done(); return; }
    var t0 = 0;
    requestAnimationFrame(function frame(now) {
      if (!t0) t0 = now;
      var t = clamp((now - t0) / ms, 0, 1);
      step(lerp(from, to, easeOut(t)));
      if (t < 1) requestAnimationFrame(frame); else if (done) done();
    });
  }

  /** Pointer speed over the last moments before release, px/s. */
  function Tracker() { this.pts = []; }
  Tracker.prototype.add = function (e) {
    var now = performance.now();
    this.pts.push([now, e.clientX, e.clientY]);
    while (this.pts.length > 2 && now - this.pts[0][0] > 90) this.pts.shift();
  };
  Tracker.prototype.speed = function (axis) {
    var n = this.pts.length;
    if (n < 2 || performance.now() - this.pts[n - 1][0] > 90) return 0;
    var a = this.pts[0], b = this.pts[n - 1], dt = (b[0] - a[0]) / 1000;
    return dt > 0.004 ? (b[axis] - a[axis]) / dt : 0;
  };

  // a drag must not also count as a click on what it started on
  var eatClick = false;
  window.addEventListener('click', function (e) {
    if (!eatClick) return;
    eatClick = false;
    e.stopPropagation();
    e.preventDefault();
  }, true);
  function swallowClick() { eatClick = true; setTimeout(function () { eatClick = false; }, 0); }

  // ---------------------------------------------------------------- cover crossfade
  var FADE = 420;

  function shownFace(wrap) {
    var img = wrap.querySelector('img.np-art:not(.cf-old), img.mini-art:not(.cf-old)');
    return img && img.classList.contains('has-img') ? img : wrap.querySelector('.np-art-ph:not(.cf-old), .mini-art-ph:not(.cf-old)');
  }
  function copyFace(el) {
    var c = el.cloneNode(true);
    c.removeAttribute('id');
    c.classList.remove('is-hidden', 'track-slide-in');
    c.style.cssText = '';
    return c;
  }
  function clearOld(wrap) {
    Array.prototype.forEach.call(wrap.querySelectorAll('.cf-old'), function (n) { n.remove(); });
  }

  /** Call before the cover is replaced: what is on screen now stays, underneath. */
  function holdCover(wrap) {
    var st = wrap.cf || (wrap.cf = { gen: 0, pending: false });
    if (st.pending) return;                 // the cover before never showed; the one under it is still right
    var face = shownFace(wrap);
    if (!face) return;
    var previous = copyFace(face);
    previous.classList.add('cf-old');
    previous.style.opacity = getComputedStyle(face).opacity;
    var first = wrap.querySelector('img:not(.cf-old)');
    wrap.insertBefore(previous, first);
  }

  /** Call after the new source is set: once it can be drawn it fades in over the old one; the box takes its shape meanwhile. */
  function revealCover(wrap, img, wide, done) {
    var state = wrap.cf || (wrap.cf = { gen: 0, pending: false });
    var gen = ++state.gen;
    clearTimeout(state.timer);
    state.pending = true;
    var ph = wrap.querySelector('.np-art-ph:not(.cf-old), .mini-art-ph:not(.cf-old)');
    [img, ph].forEach(function (el) { if (el) { el.style.transition = 'none'; el.style.opacity = '0'; } });
    var show = function () {
      if (gen !== state.gen) return;
      state.pending = false;
      wrap.classList.toggle('is-wide', wide && img.classList.contains('has-img'));
      void wrap.offsetWidth;
      [img, ph].forEach(function (el) { if (el) { el.style.transition = calm() ? 'none' : 'opacity ' + FADE + 'ms linear'; el.style.opacity = '1'; } });
      sheet.repaint();
      state.timer = setTimeout(function () {
        if (gen !== state.gen) return;
        clearOld(wrap);
        [img, ph].forEach(function (el) { if (el) { el.style.transition = ''; el.style.opacity = ''; } });
        if (done) done();
      }, calm() ? 0 : FADE + 30);
    };
    if (!img.classList.contains('has-img')) { show(); return; }
    img.decode().then(show, function () {
      if (gen !== state.gen) return;
      if (!img.classList.contains('has-img')) { show(); return; }   // gave up on it: the placeholder
      img.addEventListener('load', show, { once: true });           // being retried
      setTimeout(show, 2500);
    });
  }

  /** Videos have a sharper picture than the one lists use; put it on top of the first when it exists. */
  function sharpen(wrap, img, art) {
    var id = videoId(art);
    if (!id || /\/maxresdefault\./.test(art)) return;
    var hi = new Image();
    hi.onload = function () {
      if (hi.naturalWidth < 640 || img.dataset.art !== art || !img.classList.contains('has-img')) return;
      holdCover(wrap);
      img.src = hi.src;
      revealCover(wrap, img, true);
    };
    hi.src = 'https://i.ytimg.com/vi/' + id + '/maxresdefault.jpg';
  }

  // ---------------------------------------------------------------- the player sheet
  // p: 0 = only the mini bar, 1 = open. The whole bar turns into the player: its pill grows to the window's size with
  // its title and buttons fading, the player shows inside that growing shape, and the cover travels above both.
  var sheet = (function () {
    var p = 0, moving = false, flight = null, scrim = null, pill = null, pillGlass = null, offset = 0, round = 20;
    var spring = new Spring(195, 1, place, rest);
    spring.eps = 0.0004;

    function np() { return $('now-playing'); }
    function miniWrap() { return document.querySelector('#mini-player .mini-art-wrap'); }

    function begin(from) {
      if (moving) return;
      moving = true;
      p = from;
      offset = from >= 1 ? 0 : window.innerHeight;
      var el = np();
      el.classList.add('is-fluid');
      el.setAttribute('aria-hidden', 'false');
      if (!scrim) {
        scrim = document.createElement('div');
        scrim.className = 'np-scrim';
        el.parentNode.insertBefore(scrim, el);
      }
      scrim.style.display = 'block';
      var mini = miniWrap(), art = $('np-art-wrap');
      var mr = mini && mini.getBoundingClientRect();
      if (mr && mr.width > 0 && art && !$('mini-player').classList.contains('is-hidden') && !art.classList.contains('is-ov-lifting')) {
        round = parseFloat(getComputedStyle(art).borderTopLeftRadius) || 20;
        flight = document.createElement('div');
        flight.className = 'np-flight';
        if (np().classList.contains('is-fs-cover')) {     // the full-screen cover fades out on its way as well
          flight.classList.add('is-fs');
          flight.style.setProperty('--fs-side', getComputedStyle(art).getPropertyValue('--fs-side') || 'linear-gradient(#000, #000)');
        }
        flight.setAttribute('aria-hidden', 'true');
        document.body.appendChild(flight);
        dress();
        pill = carry($('mini-player'));
        el.parentNode.insertBefore(pill, el);
        document.body.classList.add('np-flying');
      }
      place(from);
    }

    /** A copy of the bar (glass, title, buttons) that can grow while the real one keeps its place in the layout. */
    function carry(bar) {
      var box = document.createElement('div'), row = bar.cloneNode(true);
      box.className = 'np-pill pg-surface';   // the bar's own glass, tint, rim and shadow
      pillGlass = window.Glass.growFrom(bar);
      box.setAttribute('aria-hidden', 'true');
      row.removeAttribute('id');
      row.classList.remove('pg-surface');
      Array.prototype.forEach.call(row.querySelectorAll('[id]'), function (n) { n.removeAttribute('id'); });
      row.style.width = bar.clientWidth + 'px';
      row.style.height = bar.clientHeight + 'px';
      box.appendChild(row);
      return box;
    }

    /** The shape the player has right now, between the bar (p = 0) and the window (p = 1). */
    function shape(bar, screenH) {
      var screenW = window.innerWidth;
      return {
        left: lerp(bar.left, 0, p), top: lerp(bar.top, 0, p),
        right: lerp(bar.right, screenW, p), bottom: lerp(bar.bottom, screenH, p),
        // the G style stays a pill until the last fifth
        corner: lerp(bar.height / 2, 0, one() ? clamp((p - 0.8) / 0.2, 0, 1) : clamp((p - 0.1) / 0.9, 0, 1))
      };
    }

    function dress() {
      if (!flight) return;
      var face = shownFace($('np-art-wrap'));
      flight.innerHTML = '';
      Array.prototype.forEach.call($('np-art-wrap').querySelectorAll('.cf-old'), function (o) { flight.appendChild(o.cloneNode(true)); });
      if (!face) return;
      var top = copyFace(face);
      top.classList.add('cf-top');
      if (flight.childNodes.length) {       // opened in the middle of a crossfade: carry it on
        top.style.opacity = getComputedStyle(face).opacity;
        flight.appendChild(top);
        void top.offsetWidth;
        if (!$('np-art-wrap').cf.pending) { top.style.transition = 'opacity ' + FADE + 'ms linear'; top.style.opacity = '1'; }
      } else flight.appendChild(top);
    }

    function place(v) {
      p = clamp(v, 0, 1);
      var screenH = window.innerHeight, el = np(), art = $('np-art-wrap');
      var target = null, mini = null, bar = null;
      if (flight) {                         // measured before anything is written
        target = art.getBoundingClientRect();
        mini = miniWrap().getBoundingClientRect();
        bar = $('mini-player').getBoundingClientRect();
      }
      var was = offset;
      var box = bar && bar.width ? shape(bar, screenH) : null;
      offset = box ? box.top : (1 - p) * screenH;
      el.style.transform = 'translate3d(0,' + offset.toFixed(2) + 'px,0)';
      var cover = clamp((p - 0.06) / 0.42, 0, 1);
      el.style.opacity = cover.toFixed(4);
      if (box) {
        var corner = box.corner.toFixed(2) + 'px';
        el.style.clipPath = 'inset(0 ' + (window.innerWidth - box.right).toFixed(2) + 'px ' + (screenH - box.bottom + offset).toFixed(2) + 'px '
          + box.left.toFixed(2) + 'px round ' + corner + ')';
        pill.style.transform = 'translate3d(' + box.left.toFixed(2) + 'px,' + box.top.toFixed(2) + 'px,0)';
        pill.style.width = (box.right - box.left).toFixed(2) + 'px';
        pill.style.height = (box.bottom - box.top).toFixed(2) + 'px';
        pill.style.borderRadius = corner;
        // thickens only as far as the player already covers it, so it lands as the bar itself; fully covered: no glass to draw
        var heavy = cover * cover * (3 - 2 * cover);
        pill.style.visibility = cover >= 1 ? 'hidden' : '';
        pill.style.setProperty('--heavy', (heavy * 100).toFixed(1) + '%');
        pillGlass(pill, heavy);
        pill.firstChild.style.transform = 'translate3d(' + (bar.left - box.left).toFixed(2) + 'px,0,0)';
        pill.firstChild.style.opacity = (1 - clamp(p / 0.2, 0, 1)).toFixed(3);
      }
      scrim.style.opacity = (0.32 * p).toFixed(4);
      document.body.classList.toggle('np-is-open', p > 0.5);
      if (!flight || !target.width) return;
      var ty = target.top - was;
      var x = lerp(mini.left, target.left, p);
      var y = lerp(mini.top, ty, p);
      var s = lerp(mini.width, target.width, p) / target.width;
      var spare = Math.max(0, target.height - target.width) / 2 * (1 - p);   // a tall cover starts as the bar's square one
      y -= spare * s;
      flight.style.clipPath = spare ? 'inset(' + spare.toFixed(1) + 'px 0)' : '';
      var coverCorner = lerp(one() ? mini.width / 2 : 8, round * target.width / Math.max(1, art.offsetWidth), p);
      flight.style.width = target.width + 'px';
      flight.style.height = target.height + 'px';
      flight.style.borderRadius = (coverCorner / s).toFixed(2) + 'px';
      flight.style.transform = 'translate3d(' + x.toFixed(2) + 'px,' + y.toFixed(2) + 'px,0) scale(' + s.toFixed(5) + ')';
      flight.style.setProperty('--shade', p.toFixed(3));
    }

    function rest(v) {
      if (!moving) return;
      moving = false;
      var el = np();
      document.body.classList.remove('np-flying');
      if (flight) { flight.remove(); flight = null; }
      if (pill) { pill.remove(); pill = null; }
      scrim.style.display = 'none';
      el.classList.toggle('is-open', v >= 1);
      el.setAttribute('aria-hidden', v >= 1 ? 'false' : 'true');
      el.style.transform = '';
      el.style.opacity = '';
      el.style.clipPath = '';
      void el.offsetWidth;                  // settle before the other styles' transition applies again
      el.classList.remove('is-fluid');
    }

    return {
      /** Let go of the sheet: it carries on with the speed it has (px/s, up is positive). */
      go: function (open, speed) {
        begin(open ? 0 : 1);
        np().classList.toggle('is-open', !!open);
        spring.x = p;
        spring.to(open ? 1 : 0, typeof speed === 'number' ? speed / window.innerHeight : undefined);
      },
      /** Under the finger. */
      hold: function (value) {
        begin(value > 0.5 ? 1 : 0);
        spring.halt();
        spring.v = 0;
        spring.x = clamp(value, 0, 1);
        place(spring.x);
      },
      /** The other styles move the sheet with CSS; leave nothing of ours behind. */
      stop: function (open) { if (moving) { spring.halt(); p = open ? 1 : 0; rest(p); } },
      repaint: function () { if (flight) dress(); },
      get moving() { return moving; }
    };
  })();

  // ---------------------------------------------------------------- title swipe
  var swipe = (function () {
    var on = false, busy = false, waiting = 0, side = 0, ghost = null, width = 0, offset = 0;
    var nudge = new Spring(400, 1, function (x) {
      // moving the stage would move what the full-screen cover is placed in
      var st = document.querySelector(np().classList.contains('is-fs-cover') ? '#np-art-wrap' : '.np-art-stage');
      if (st) st.style.transform = x ? 'translate3d(' + x.toFixed(2) + 'px,0,0)' : '';
    });
    nudge.eps = 0.1;
    var back = new Spring(400, 1, function (x) { shift(x); }, function () { clean(); });
    back.eps = 0.2;

    function box() { return document.querySelector('.np-meta-text'); }
    function rows() { return box().querySelectorAll(':scope > .np-title-row, :scope > .np-artist-row'); }

    function shift(x) {
      offset = x;
      Array.prototype.forEach.call(rows(), function (r) { r.style.transform = x ? 'translate3d(' + x.toFixed(2) + 'px,0,0)' : ''; });
      if (ghost) ghost.style.transform = 'translate3d(' + (x - side * width).toFixed(2) + 'px,0,0)';
    }
    function dropGhost() { if (ghost) ghost.remove(); ghost = null; }
    function clean() {
      on = false; busy = false; side = 0;
      clearTimeout(waiting); waiting = 0;
      dropGhost();
      shift(0);
      box().classList.remove('is-swiping');
    }

    /** The neighbour's title and artist, waiting just outside the edge it comes from. */
    function face(dir) {
      dropGhost();
      side = dir;
      var track = hooks.neighbour(dir < 0);     // dragged left: the next song
      if (!track) return;
      ghost = document.createElement('div');
      ghost.className = 'np-meta-ghost';
      ghost.setAttribute('aria-hidden', 'true');
      var title = document.createElement('div'), artist = document.createElement('div'), name = document.createElement('span');
      title.className = 'np-title';
      title.textContent = track.title || '';
      artist.className = 'np-artist-row';
      name.className = 'np-artist-link';
      name.textContent = track.artist || '';
      var badge = $('np-src-badge');
      if (badge && hooks.badge) { var b = document.createElement('span'); hooks.badge(b, track.source); artist.appendChild(b); }
      artist.appendChild(name);
      ghost.appendChild(title);
      ghost.appendChild(artist);
      box().appendChild(ghost);
    }

    return {
      get busy() { return busy; },
      get waiting() { return !!waiting; },
      start: function () {
        if (busy) return false;
        back.halt(); nudge.halt();
        clean();
        on = true;
        width = box().clientWidth;
        box().classList.add('is-swiping');
        return true;
      },
      move: function (dx) {
        if (!on) return;
        if (dx && (dx > 0 ? 1 : -1) !== side) face(dx > 0 ? 1 : -1);
        shift(ghost ? clamp(dx, -width, width) : dx * 0.35);
        nudge.set(dx * 0.35);
      },
      end: function (dx, cancelled) {
        if (!on) return;
        on = false;
        nudge.target = 0;
        nudge.to(0);
        var go = !cancelled && Math.abs(dx) > 72;
        var forward = dx < 0;
        if (go && ghost) {
          busy = true;
          var dir = side;
          tween(offset, dir * width, 280, shift, function () {
            waiting = setTimeout(function () { waiting = 0; busy = false; back.x = offset; back.v = 0; back.to(0); },
              hooks.slow && hooks.slow() ? 2500 : 1000);
            hooks.skip(forward);
          });
          return;
        }
        back.x = offset; back.v = 0;
        back.to(0);
        if (go) hooks.skip(forward);
      },
      /** The song did change: the real title takes the place of the one that was dragged in. */
      landed: function () { if (waiting) clean(); }
    };
  })();

  // ---------------------------------------------------------------- gestures
  function bind(h) {
    hooks = h;

    // mini bar: pulling it up opens the player under the finger
    drag($('mini-open-trigger'), {
      can: function () { return fluid() && hooks.canOpen(); },
      axis: function (dx, dy) { return dy < 0 && -dy > Math.abs(dx) ? 'y' : ''; },
      start: function () { hooks.hold(); },
      move: function (axis, dx, dy) { sheet.hold(Math.max(0, -dy) / window.innerHeight); },
      end: function (axis, dx, dy, tr, cancelled) {
        var v = -tr.speed(2);
        var open = !cancelled && (Math.abs(v) > 125 ? v > 0 : -dy > window.innerHeight / 2);
        hooks.release(open, v);
      }
    });

    var down = function (dy) { sheet.hold(1 - Math.max(0, dy) / window.innerHeight); };
    var drop = function (dy, tr, cancelled) {
      var v = tr.speed(2);
      var close = !cancelled && (Math.abs(v) > 125 ? v > 0 : dy > 56);
      hooks.release(!close, -v);
    };
    drag($('np-close'), {
      can: function (e) { return fluid() && hooks.isOpen() && !e.target.closest('button, input, .np-top-vol-pill'); },
      axis: function (dx, dy) { return dy > 0 && dy > Math.abs(dx) ? 'y' : ''; },
      move: function (axis, dx, dy) { down(dy); },
      end: function (axis, dx, dy, tr, cancelled) { drop(dy, tr, cancelled); }
    });

    // left column above the seek bar: sideways changes the song, down closes
    bindTitleDrag(down, drop);
  }

  function bindTitleDrag(down, drop) {
    drag(document.querySelector('.np-left'), {
      can: function (e) {
        return hooks.isOpen() && !sheet.moving && !swipe.busy
          && !e.target.closest('.np-seek-block, .np-transport, .np-g-toprow, .np-a-actions, .np-one-options, .np-one-vol, .np-ad-overlay, input');
      },
      axis: function (dx, dy) {
        if ($('np-art-wrap').classList.contains('is-ov-lifting')) return 'none';
        if (Math.abs(dx) > Math.abs(dy)) return hooks.canSwipe() ? 'x' : 'none';
        return fluid() && dy > 0 && document.querySelector('.np-body').scrollTop <= 0 ? 'y' : 'none';
      },
      start: function (axis) { if (axis === 'x') swipe.start(); },
      move: function (axis, dx, dy) { if (axis === 'x') swipe.move(dx); else down(dy); },
      end: function (axis, dx, dy, tr, cancelled) { if (axis === 'x') swipe.end(dx, cancelled); else drop(dy, tr, cancelled); }
    });
  }

  var SLOP = 10;
  function drag(el, o) {
    if (!el) return;
    var id = null, x = 0, y = 0, axis = '', tr = null;
    el.addEventListener('pointerdown', function (e) {
      if (id !== null || e.button !== 0 || !e.isPrimary || !o.can(e)) return;
      id = e.pointerId; x = e.clientX; y = e.clientY; axis = '';
      tr = new Tracker();
      tr.add(e);
    });
    window.addEventListener('pointermove', function (e) {
      if (e.pointerId !== id) return;
      if (e.pointerType === 'mouse' && !(e.buttons & 1)) { finish(e, true); return; }
      tr.add(e);
      var dx = e.clientX - x, dy = e.clientY - y;
      if (!axis) {
        if (Math.hypot(dx, dy) < SLOP) return;
        axis = o.axis(dx, dy);
        if (!axis || axis === 'none') { id = null; axis = ''; return; }
        // what it took to tell a drag from a click is not part of the drag
        if (axis === 'x') x += Math.sign(dx) * Math.min(SLOP, Math.abs(dx)); else y += Math.sign(dy) * Math.min(SLOP, Math.abs(dy));
        dx = e.clientX - x; dy = e.clientY - y;
        try { el.setPointerCapture(id); } catch (_) {}
        if (o.start) o.start(axis);
      }
      o.move(axis, dx, dy);
    });
    function finish(e, cancelled) {
      if (e.pointerId !== id) return;
      id = null;
      if (!axis) return;
      var a = axis;
      axis = '';
      if (!cancelled) swallowClick();
      o.end(a, e.clientX - x, e.clientY - y, tr, cancelled);
    }
    window.addEventListener('pointerup', function (e) { finish(e, false); });
    window.addEventListener('pointercancel', function (e) { finish(e, true); });
  }

  window.Motion = {
    fluid: fluid, isWide: isWide, wideCls: wideCls,
    holdCover: holdCover, revealCover: revealCover, sharpen: sharpen,
    sheet: sheet, swipe: swipe, bind: bind
  };
})();
