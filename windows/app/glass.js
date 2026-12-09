/* ==========================================================================
   Prism PC 1:1 Android Glass.java + GlassMenu.java + Kyant0 Liquid Glass Engine
   - Exact Glass.java dual-bevel optical displacement (body bevel + steep outer lip)
   - Per-element 1:1 aspect-ratio ResizeObserver SVG filters (zero stretching!)
   - True 3-channel RGB Chromatic Dispersion SVG filter on lifted Tab Lens
   - Gaussian touch/pointer Press Bloom (Glass.java:104-109)
   - Exact GlassMenu.java single-droplet gather -> swell spring morph & reverse close
   - Real under-damped Spring(stiffness, dampingRatio) + velocity-stretch Tab Lens
   - True Kyant0 LiquidToggle (clear refracting glass bubble on press/drag!)
   ========================================================================== */
(function () {
  'use strict';

  var SVG_NS = 'http://www.w3.org/2000/svg';
  var XLINK_NS = 'http://www.w3.org/1999/xlink';

  var Glass = {};
  var defsEl = null;
  var filterCache = new Map();
  var observedEls = new WeakSet();
  var resizeObs = null;

  var currentGlassT = 0.5;
  var currentStyle = 'a';
  var currentDark = false;

  function clamp(v, lo, hi) { return v < lo ? lo : v > hi ? hi : v; }
  function lerp(a, b, t) { return a + (b - a) * t; }

  // Exact Ui.Spring(stiffness, dampingRatio, precision) with 6-substep integrator (Ui.java:267-321)
  function Spring(stiffness, dampingRatio, eps) {
    this.stiffness = stiffness || 360;
    this.dampingRatio = dampingRatio || 0.74;
    this.eps = eps || 0.002;
    this.value = 0;
    this.target = 0;
    this.velocity = 0;
  }
  Spring.prototype.snap = function (v) { this.value = this.target = v; this.velocity = 0; };
  Spring.prototype.step = function (dt) {
    var steps = 6;
    var h = Math.min(dt, 1 / 30) / steps;
    var w0 = Math.sqrt(this.stiffness);
    var c = 2 * this.dampingRatio * w0;
    for (var i = 0; i < steps; i++) {
      var acc = -this.stiffness * (this.value - this.target) - c * this.velocity;
      this.velocity += acc * h;
      this.value += this.velocity * h;
    }
    if (Math.abs(this.velocity) < this.eps * 6 && Math.abs(this.value - this.target) < this.eps) {
      this.value = this.target;
      this.velocity = 0;
      return false;
    }
    return true;
  };
  Glass.Spring = Spring;

  // Exact Glass.java quarter-circle bevel: 1 at rim, 0 once depth reaches width
  function bevel(depth, width) {
    var t = clamp(depth / Math.max(width, 0.001), 0, 1);
    var u = 1 - t;
    return 1 - Math.sqrt(Math.max(0, 1 - u * u));
  }

  function smoothstep(e0, e1, x) {
    var t = clamp((x - e0) / Math.max(0.0001, e1 - e0), 0, 1);
    return t * t * (3 - 2 * t);
  }

  // Exact Glass.java:69-88 + liquid-glass-web convex inward-sampling SDF refraction map (1:1 aspect ratio)
  function buildOpticalMap(w, h, radius, edgeW, outerW, refr, outerRefr) {
    var dpr = Math.min(window.devicePixelRatio || 1, 2);
    var scaleRatio = clamp(dpr, 1, 1.8);
    var maxSide = 480;
    var ratio = Math.min(scaleRatio, maxSide / Math.max(w, h, 1));
    var cw = Math.max(48, Math.round(w * ratio));
    var ch = Math.max(48, Math.round(h * ratio));
    var rr = Math.min(radius * ratio, cw * 0.5, ch * 0.5);
    var eW = Math.max(4, edgeW * ratio);
    var oW = Math.max(2, outerW * ratio);

    var canvas = document.createElement('canvas');
    canvas.width = cw;
    canvas.height = ch;
    var ctx = canvas.getContext('2d');
    var img = ctx.createImageData(cw, ch);
    var data = img.data;

    var hw = cw * 0.5, hh = ch * 0.5;
    var gradR = Math.min(rr * 1.45, hw, hh);
    var dxBuf = new Float32Array(cw * ch);
    var dyBuf = new Float32Array(cw * ch);
    var maxDisp = 0.0001;

    for (var y = 0; y < ch; y++) {
      var py = (y + 0.5) - hh;
      for (var x = 0; x < cw; x++) {
        var px = (x + 0.5) - hw;
        var qx = Math.abs(px) - (hw - rr);
        var qy = Math.abs(py) - (hh - rr);
        var mx = Math.max(qx, 0), my = Math.max(qy, 0);
        var d = Math.hypot(mx, my) + Math.min(Math.max(qx, qy), 0) - rr;
        var idx = y * cw + x;
        if (d >= 0) continue;

        var depth = -d;
        if (depth >= eW) continue;

        // Smooth outward SDF normal
        var nx = 0, ny = 0;
        var cx = Math.abs(px) - (hw - gradR);
        var cy = Math.abs(py) - (hh - gradR);
        if (cx >= 0 || cy >= 0) {
          var mcx = Math.max(cx, 0), mcy = Math.max(cy, 0);
          var ml = Math.hypot(mcx, mcy);
          if (ml > 1e-4) {
            nx = (px < 0 ? -1 : 1) * (mcx / ml);
            ny = (py < 0 ? -1 : 1) * (mcy / ml);
          }
        } else if (cx >= cy) {
          nx = px < 0 ? -1 : 1;
        } else {
          ny = py < 0 ? -1 : 1;
        }

        // Exact Glass.java:84-85 + liquid-glass-web lessons.md:
        // sample INWARD (-nx, -ny) for convex liquid magnification, smoothstep over outer 1.6px to prevent edge stair-steps!
        var lip = 1 - smoothstep(0, oW, depth);
        var bend = refr * bevel(depth, eW) + outerRefr * bevel(depth, oW) * lip;
        var edgeFade = smoothstep(0, Math.max(2.2, 2.4 * ratio), depth);

        var dx = -nx * bend * edgeFade;
        var dy = -ny * bend * edgeFade;
        dxBuf[idx] = dx;
        dyBuf[idx] = dy;
        var m = Math.max(Math.abs(dx), Math.abs(dy));
        if (m > maxDisp) maxDisp = m;
      }
    }

    for (var i = 0; i < cw * ch; i++) {
      var p = i * 4;
      data[p]     = clamp(128 + Math.round((dxBuf[i] / maxDisp) * 126), 0, 255);
      data[p + 1] = clamp(128 + Math.round((dyBuf[i] / maxDisp) * 126), 0, 255);
      data[p + 2] = 128;
      data[p + 3] = 255;
    }
    ctx.putImageData(img, 0, 0);
    return canvas.toDataURL('image/png');
  }

  function ensureDefs() {
    if (!defsEl) defsEl = document.getElementById('glass-defs');
    return defsEl;
  }

  // Creates/caches an SVG optical refraction filter (optional chromatic RGB dispersion for Lens!)
  function getOpticalFilter(w, h, radius, scale, chroma) {
    var defs = ensureDefs();
    if (!defs) return '';
    var qw = Math.max(32, Math.round(w / 4) * 4);
    var qh = Math.max(32, Math.round(h / 4) * 4);
    var qr = Math.min(Math.round(radius / 2) * 2, Math.floor(Math.min(qw, qh) * 0.5));
    var key = 'g_' + qw + 'x' + qh + '_r' + qr + '_s' + scale + (chroma ? '_c' : '');
    if (filterCache.has(key)) return filterCache.get(key);

    var id = 'pg-' + key;
    var mapUrl = buildOpticalMap(qw, qh, qr, 24, 6.5, 17, 12);
    var flt = document.createElementNS(SVG_NS, 'filter');
    flt.setAttribute('id', id);
    flt.setAttribute('x', '0%');
    flt.setAttribute('y', '0%');
    flt.setAttribute('width', '100%');
    flt.setAttribute('height', '100%');
    flt.setAttribute('color-interpolation-filters', 'sRGB');

    var feImg = document.createElementNS(SVG_NS, 'feImage');
    feImg.setAttribute('href', mapUrl);
    feImg.setAttributeNS(XLINK_NS, 'xlink:href', mapUrl);
    feImg.setAttribute('preserveAspectRatio', 'none');
    feImg.setAttribute('result', 'dispMap');
    flt.appendChild(feImg);

    if (chroma) {
      // Exact Glass.java:89-98 RGB Chromatic Dispersion for Lifted Tab Lens!
      var mkChannel = function (s, matrix, outName) {
        var d = document.createElementNS(SVG_NS, 'feDisplacementMap');
        d.setAttribute('in', 'SourceGraphic');
        d.setAttribute('in2', 'dispMap');
        d.setAttribute('scale', String(s));
        d.setAttribute('xChannelSelector', 'R');
        d.setAttribute('yChannelSelector', 'G');
        d.setAttribute('result', outName + '_d');
        flt.appendChild(d);

        var cm = document.createElementNS(SVG_NS, 'feColorMatrix');
        cm.setAttribute('in', outName + '_d');
        cm.setAttribute('type', 'matrix');
        cm.setAttribute('values', matrix);
        cm.setAttribute('result', outName);
        flt.appendChild(cm);
      };
      mkChannel((scale * 0.86).toFixed(1), '1 0 0 0 0  0 0 0 0 0  0 0 0 0 0  0 0 0 1 0', 'chR');
      mkChannel((scale * 1.00).toFixed(1), '0 0 0 0 0  0 1 0 0 0  0 0 0 0 0  0 0 0 1 0', 'chG');
      mkChannel((scale * 1.14).toFixed(1), '0 0 0 0 0  0 0 0 0 0  0 0 1 0 0  0 0 0 1 0', 'chB');

      var b1 = document.createElementNS(SVG_NS, 'feBlend');
      b1.setAttribute('in', 'chR'); b1.setAttribute('in2', 'chG'); b1.setAttribute('mode', 'screen'); b1.setAttribute('result', 'chRG');
      flt.appendChild(b1);

      var b2 = document.createElementNS(SVG_NS, 'feBlend');
      b2.setAttribute('in', 'chRG'); b2.setAttribute('in2', 'chB'); b2.setAttribute('mode', 'screen');
      flt.appendChild(b2);
    } else {
      var disp = document.createElementNS(SVG_NS, 'feDisplacementMap');
      disp.setAttribute('in', 'SourceGraphic');
      disp.setAttribute('in2', 'dispMap');
      disp.setAttribute('scale', String(scale));
      disp.setAttribute('xChannelSelector', 'R');
      disp.setAttribute('yChannelSelector', 'G');
      flt.appendChild(disp);
    }

    defs.appendChild(flt);
    var ref = 'url(#' + id + ')';
    if (filterCache.size >= 32) {
      var oldestKey = filterCache.keys().next().value;
      if (oldestKey) {
        var oldRef = filterCache.get(oldestKey);
        filterCache.delete(oldestKey);
        var mOld = /#([^)]+)/.exec(oldRef || '');
        if (mOld) {
          var oldNode = document.getElementById(mOld[1]);
          if (oldNode && oldNode.parentNode) oldNode.parentNode.removeChild(oldNode);
        }
      }
    }
    filterCache.set(key, ref);
    return ref;
  }

  // Exact Ui.java:151-159 piecewise glass blend (opaque -> medium -> crystal high)
  function glassBlend(opaque, medium, high) {
    var t = currentGlassT;
    return t >= 0.5 ? lerp(medium, high, (t - 0.5) * 2) : lerp(opaque, medium, t * 2);
  }

  function applySurfaceFilter(el) {
    if (!el || !el.isConnected) return;
    var glassOff = document.documentElement.getAttribute('data-glass-off') === '1';
    if (currentStyle === 'g' || glassOff) {
      el.style.removeProperty('--pg-filter');
      return;
    }
    var r = el.getBoundingClientRect();
    if (r.width < 12 || r.height < 12) return;
    var cs = getComputedStyle(el);
    var rad = parseFloat(cs.borderTopLeftRadius) || Math.min(r.width, r.height) * 0.5;
    var isMini = el.id === 'mini-player';
    // Exact liquid-glass-web order: refract crisp pixels FIRST via url(#pg), THEN gentle blur + vibrance saturate!
    var blurPx = currentGlassT >= 0.5
      ? lerp(isMini ? 3.2 : 4.2, isMini ? 1.2 : 1.8, (currentGlassT - 0.5) * 2)
      : (isMini ? 3.2 : 4.2);
    var sat = isMini ? 1.70 : 1.42;
    var scale = Math.round(lerp(16, 26, clamp(currentGlassT + 0.25, 0, 1)));
    var ref = getOpticalFilter(r.width, r.height, rad, scale, false);
    el.style.setProperty('--pg-filter', ref + ' blur(' + blurPx.toFixed(1) + 'px) saturate(' + sat + ')');
  }

  var resizeTimers = new WeakMap();
  function ensureObserver() {
    if (resizeObs || typeof ResizeObserver === 'undefined') return;
    resizeObs = new ResizeObserver(function (entries) {
      entries.forEach(function (ent) {
        var el = ent.target;
        clearTimeout(resizeTimers.get(el));
        if (!el.isConnected) {
          resizeObs.unobserve(el);
          return;
        }
        resizeTimers.set(el, setTimeout(function () { applySurfaceFilter(el); }, 140));
      });
    });
  }

  // Attaches per-element 1:1 optical refraction + Glass.java touch Press Bloom
  Glass.attachSurface = function (el) {
    if (!el || observedEls.has(el)) return;
    observedEls.add(el);
    ensureObserver();
    if (resizeObs) resizeObs.observe(el);
    applySurfaceFilter(el);

    // Exact Glass.java:104-109 Gaussian touch bloom on pointerdown/move inside glass pill
    el.addEventListener('pointerdown', function (e) {
      if (currentStyle === 'g') return;
      var rect = el.getBoundingClientRect();
      el.style.setProperty('--press-x', (e.clientX - rect.left) + 'px');
      el.style.setProperty('--press-y', (e.clientY - rect.top) + 'px');
      el.classList.add('pg-pressed');
    });
    var clearPress = function () { el.classList.remove('pg-pressed'); };
    el.addEventListener('pointerup', clearPress);
    el.addEventListener('pointercancel', clearPress);
    el.addEventListener('pointerleave', clearPress);
  };

  Glass.refreshAll = function () {
    document.querySelectorAll('.pg-surface').forEach(function (el) {
      Glass.attachSurface(el);
      applySurfaceFilter(el);
    });
  };

  Glass.tune = function (glassT, style, dark) {
    currentGlassT = clamp(Number(glassT), 0, 1);
    if (isNaN(currentGlassT)) currentGlassT = 0.5;
    currentStyle = style || 'a';
    currentDark = !!dark;

    var root = document.documentElement;
    root.setAttribute('data-glass-t', currentGlassT.toFixed(2));
    root.setAttribute('data-style', currentStyle);
    root.setAttribute('data-theme', currentDark ? 'dark' : 'light');

    if (currentStyle === 'g') {
      // Exact Ui.java gTint(): One UI 9.5 basic_token_effect_blur_surface
      var ga = lerp(currentDark ? 0.90 : 0.94, currentDark ? 0.70 : 0.72, currentGlassT);
      root.style.setProperty('--glass-bg', currentDark ? ('rgba(52,52,56,' + ga.toFixed(2) + ')') : ('rgba(252,252,255,' + ga.toFixed(2) + ')'));
      root.style.setProperty('--glass-bg-strong', currentDark ? 'rgba(34,34,38,0.92)' : 'rgba(252,252,255,0.94)');
      root.style.setProperty('--glass-blur', '24px');
      root.style.setProperty('--glass-sat', '1.28');
      root.style.removeProperty('--pg-lens-filter');
    } else {
      // Exact Ui.java:154-160 barTint() & menuTint() piecewise alpha!
      var aBar = currentDark ? glassBlend(1.0, 0.65, 0.32) : glassBlend(1.0, 0.66, 0.25);
      var aMenu = currentDark ? glassBlend(0.96, 0.72, 0.55) : glassBlend(0.96, 0.74, 0.55);
      var blurBar = currentGlassT >= 0.5 ? lerp(6.0, 2.0, (currentGlassT - 0.5) * 2) : 6.0;

      root.style.setProperty('--glass-bg', currentDark ? ('rgba(28,28,30,' + aBar.toFixed(2) + ')') : ('rgba(250,250,252,' + aBar.toFixed(2) + ')'));
      root.style.setProperty('--glass-bg-strong', currentDark ? ('rgba(28,28,30,' + aMenu.toFixed(2) + ')') : ('rgba(250,250,252,' + aMenu.toFixed(2) + ')'));
      root.style.setProperty('--glass-blur', blurBar.toFixed(1) + 'px');
      root.style.setProperty('--glass-sat', '1.42');

      // Exact Dock.java:146-155 Chromatic-Dispersion Lifted Lens filter (refract FIRST, then saturate!)
      var lensChroma = getOpticalFilter(84, 38, 19, 26, true);
      if (lensChroma) root.style.setProperty('--pg-lens-filter', lensChroma + ' saturate(1.75)');
    }

    requestAnimationFrame(Glass.refreshAll);
  };

  // =========================================================================
  // Exact Dock.java Draggable Refracting Tab Lens (Spring X + Width + Lift + Velocity Stretch)
  // =========================================================================
  Glass.bindTabDock = function (dockEl, lensEl, onSelectTab) {
    if (!dockEl || !lensEl) return { moveTo: function () {} };
    Glass.attachSurface(dockEl);

    var xSpring = new Spring(420, 0.72, 0.2);
    var wSpring = new Spring(420, 0.76, 0.2);
    var liftSpring = new Spring(560, 0.78, 0.002);
    var stretchSpring = new Spring(320, 0.65, 0.002);
    liftSpring.snap(0);
    stretchSpring.snap(0);

    var rafId = 0, lastTime = 0, dragging = false, activeTab = 'home';
    var startX = 0, prevX = 0, moved = false;

    function tabs() { return Array.prototype.slice.call(dockEl.querySelectorAll('.tab-item')); }
    function rectFor(key) {
      var list = tabs();
      var el = list.find(function (b) { return b.getAttribute('data-tab') === key; }) || list[0];
      return el ? { x: el.offsetLeft, w: el.offsetWidth } : { x: 48, w: 72 };
    }

    function render(now) {
      var dt = lastTime ? Math.min(0.032, (now - lastTime) / 1000) : 0.016;
      lastTime = now;
      var a = xSpring.step(dt), b = wSpring.step(dt), c = liftSpring.step(dt), d = stretchSpring.step(dt);

      var lift = clamp(liftSpring.value, 0, 1.2);
      var stretch = clamp(stretchSpring.value, -0.18, 0.18);
      var sx = 1 + lift * 0.12 + Math.abs(stretch);
      var sy = 1 + lift * 0.10 - Math.abs(stretch) * 0.45;

      lensEl.style.width = Math.max(36, wSpring.value).toFixed(1) + 'px';
      lensEl.style.transform = 'translate3d(' + (xSpring.value - 4).toFixed(1) + 'px,0,0) scale(' + sx.toFixed(3) + ',' + sy.toFixed(3) + ')';

      if (a || b || c || d || dragging) rafId = requestAnimationFrame(render);
      else { rafId = 0; lastTime = 0; }
    }
    function wake() { if (!rafId) rafId = requestAnimationFrame(render); }

    function moveTo(key, immediate) {
      activeTab = key;
      var r = rectFor(key);
      if (immediate) {
        xSpring.snap(r.x); wSpring.snap(r.w);
        lensEl.style.width = r.w + 'px';
        lensEl.style.transform = 'translate3d(' + (r.x - 4) + 'px,0,0)';
      } else {
        xSpring.target = r.x; wSpring.target = r.w;
        wake();
      }
    }

    function hitTab(cx) {
      var dr = dockEl.getBoundingClientRect();
      var rel = cx - dr.left;
      var list = tabs(), best = list[0], bestD = Infinity;
      for (var i = 0; i < list.length; i++) {
        var dist = Math.abs(rel - (list[i].offsetLeft + list[i].offsetWidth * 0.5));
        if (dist < bestD) { bestD = dist; best = list[i]; }
      }
      return best;
    }

    dockEl.addEventListener('pointerdown', function (e) {
      if (e.button !== 0 || e.target.closest('.dock-side-btn')) return;
      dragging = true; moved = false; startX = prevX = e.clientX;
      liftSpring.target = 1;
      lensEl.classList.add('is-lifted');
      wake();
      try { dockEl.setPointerCapture(e.pointerId); } catch (_) {}
    });

    dockEl.addEventListener('pointermove', function (e) {
      if (!dragging) return;
      var vx = e.clientX - prevX;
      prevX = e.clientX;
      if (Math.abs(e.clientX - startX) > 4) moved = true;
      if (!moved) return;
      var dr = dockEl.getBoundingClientRect();
      var hit = hitTab(e.clientX);
      var w = hit ? hit.offsetWidth : 74;
      var firstTab = tabs()[0];
      var minX = firstTab ? firstTab.offsetLeft : 46;
      var maxX = Math.max(minX, dr.width - w - 5);
      xSpring.target = clamp(e.clientX - dr.left - w * 0.5, minX, maxX);
      wSpring.target = w;
      stretchSpring.target = clamp(vx * 0.012, -0.16, 0.16);
      wake();
    });

    function endDrag(e) {
      if (!dragging) return;
      dragging = false;
      liftSpring.target = 0;
      stretchSpring.target = 0;
      lensEl.classList.remove('is-lifted');
      var hit = hitTab(e.clientX);
      var key = hit ? hit.getAttribute('data-tab') : activeTab;
      if (key && onSelectTab) onSelectTab(key);
      moveTo(key || activeTab, false);
    }
    dockEl.addEventListener('pointerup', endDrag);
    dockEl.addEventListener('pointercancel', endDrag);
    window.addEventListener('resize', function () { moveTo(activeTab, true); });
    setTimeout(function () { moveTo(activeTab, true); }, 40);
    return { moveTo: moveTo };
  };

  // =========================================================================
  // Exact GlassMenu.java Single-Droplet Gather -> Swell Spring Morph & Reverse Close!
  // =========================================================================
  var activeCloser = null;
  var portalGen = 0;
  var menuRaf = 0;
  var activeHeaderRestore = null;

  function cancelActiveMenuRaf() {
    if (menuRaf) { cancelAnimationFrame(menuRaf); menuRaf = 0; }
    if (typeof activeHeaderRestore === 'function') {
      var fn = activeHeaderRestore;
      activeHeaderRestore = null;
      fn();
    }
  }

  Glass.closeAll = function () {
    portalGen++;
    cancelActiveMenuRaf();
    if (typeof activeCloser === 'function') {
      var fn = activeCloser;
      activeCloser = null;
      fn();
      return;
    }
    var portal = document.getElementById('glass-portal');
    if (!portal) return;
    portal.classList.remove('is-active');
    portal.setAttribute('aria-hidden', 'true');
    portal.innerHTML = '';
  };

  Glass.menu = function (anchorOrPoint, items, opts) {
    if (activeCloser) { var old = activeCloser; activeCloser = null; old(true); }
    var myGen = ++portalGen;
    cancelActiveMenuRaf();
    var portal = document.getElementById('glass-portal');
    if (!portal || !items || !items.length) return;
    portal.innerHTML = '';
    portal.classList.add('is-active');
    portal.setAttribute('aria-hidden', 'false');

    var bd = document.createElement('div');
    bd.className = 'glass-backdrop is-clear is-open';
    portal.appendChild(bd);

    // Resolve anchor rect & optional source pill element
    var sourceEl = (anchorOrPoint && anchorOrPoint.nodeType === 1) ? anchorOrPoint : null;
    var headerPill = sourceEl && sourceEl.closest('.header-actions');
    var morphSource = (currentStyle === 'a' && headerPill) ? headerPill : sourceEl;
    var aRect;
    if (morphSource) {
      var r = morphSource.getBoundingClientRect();
      aRect = { left: r.left, top: r.top, right: r.right, bottom: r.bottom, width: r.width, height: r.height, cx: r.left + r.width * 0.5, cy: r.top + r.height * 0.5 };
    } else if (anchorOrPoint && typeof anchorOrPoint.x === 'number') {
      aRect = { left: anchorOrPoint.x - 16, top: anchorOrPoint.y - 16, right: anchorOrPoint.x + 16, bottom: anchorOrPoint.y + 16, width: 32, height: 32, cx: anchorOrPoint.x, cy: anchorOrPoint.y };
    } else {
      aRect = { left: window.innerWidth - 100, top: 20, right: window.innerWidth - 20, bottom: 64, width: 80, height: 44, cx: window.innerWidth - 60, cy: 42 };
    }

    // Build menu droplet container
    var menu = document.createElement('div');
    menu.className = 'glass-menu-morph pg-surface';
    var inner = document.createElement('div');
    inner.className = 'glass-menu-inner';

    var closing = false;
    function restoreHeader() {
      if (headerPill) headerPill.style.visibility = '';
    }
    function dismiss(immediate) {
      if (closing && !immediate) return;
      closing = true;
      if (activeCloser === dismiss) activeCloser = null;
      if (immediate) {
        if (myGen === portalGen) {
          cancelActiveMenuRaf();
          restoreHeader();
          portal.classList.remove('is-active');
          portal.setAttribute('aria-hidden', 'true');
          portal.innerHTML = '';
        } else {
          restoreHeader();
        }
        return;
      }
      pSpring.stiffness = 380;
      pSpring.dampingRatio = 0.90;
      pSpring.target = 0;
      wake();
    }
    activeCloser = dismiss;
    bd.addEventListener('click', function () { dismiss(false); });

    var anyCheck = items.some(function (it) { return it && typeof it === 'object' && (it.checked || it.checkable); });
    // B1A1 rich card menu: square tiles on top (like / share …), icon-left rows with a second line
    if (opts && opts.tiles && opts.tiles.length) {
      menu.classList.add('is-rich');
      var tr = document.createElement('div');
      tr.className = 'gm-tiles';
      opts.tiles.forEach(function (tl) {
        var tb = document.createElement('button');
        tb.className = 'gm-tile' + (tl.active ? ' is-on' : '');
        tb.innerHTML = window.Icons.svg(tl.icon) + '<span>' + escapeHtml(tl.label || '') + '</span>';
        tb.addEventListener('click', function () {
          dismiss(false);
          if (typeof tl.onClick === 'function') setTimeout(tl.onClick, 140);
        });
        tr.appendChild(tb);
      });
      inner.appendChild(tr);
    }
    var rich = !!(opts && opts.tiles);
    items.forEach(function (it) {
      if (it === '-' || it.sep) {
        var sep = document.createElement('div'); sep.className = 'gm-sep';
        inner.appendChild(sep); return;
      }
      var btn = document.createElement('button');
      btn.className = 'gm-item' + (it.danger ? ' is-danger' : '') + (anyCheck ? ' has-check' : '');
      var ckHtml = anyCheck ? ('<span class="gm-check' + (it.checked ? ' is-on' : '') + '">' + (it.checked ? window.Icons.svg('check') : '') + '</span>') : '';
      if (rich) {
        btn.className += ' gm-rich';
        btn.innerHTML = (it.icon ? window.Icons.svg(it.icon) : '<span></span>') + '<span class="gm-lbl">' + escapeHtml(it.label || '')
          + (it.sub ? '<small>' + escapeHtml(it.sub) + '</small>' : '') + '</span>';
      } else
      btn.innerHTML = ckHtml + '<span class="gm-lbl">' + escapeHtml(it.label || '') + '</span>' + (it.icon ? window.Icons.svg(it.icon) : '');
      btn.addEventListener('click', function () {
        dismiss(false);
        if (typeof it.onClick === 'function') setTimeout(it.onClick, 140);
      });
      inner.appendChild(btn);
    });
    menu.appendChild(inner);
    portal.appendChild(menu);

    // Measure natural target rect & apply optical refraction from frame 1 (GlassMenu.java:91-95)
    var tw = Math.max(216, Math.min(opts && opts.width ? opts.width : 286, menu.offsetWidth || 240));
    var th = menu.offsetHeight || 180;
    // B1A2: a long menu (e.g. 15 lyrics sources) scrolls inside the window instead of running off the top
    var maxH = window.innerHeight - 24;
    if (th > maxH) {
      th = maxH;
      inner.style.maxHeight = maxH + 'px';
      inner.style.overflowY = 'auto';
      inner.style.overscrollBehavior = 'contain';
    }
    var below = aRect.cy < window.innerHeight * 0.58;
    var alignRight = aRect.cx > window.innerWidth * 0.5;
    var tl = alignRight ? Math.min(aRect.right, window.innerWidth - 14) - tw : Math.max(aRect.left, 14);
    tl = clamp(tl, 12, window.innerWidth - 12 - tw);
    var tt = below ? aRect.top : (aRect.bottom - th);
    tt = clamp(tt, 12, window.innerHeight - 12 - th);
    var tRect = { left: tl, top: tt, width: tw, height: th, cx: tl + tw * 0.5, cy: tt + th * 0.5 };
    Glass.attachSurface(menu);

    if (currentStyle === 'a' && headerPill) {
      headerPill.style.visibility = 'hidden';
      activeHeaderRestore = restoreHeader;
    }

    // Exact GlassMenu.java:127-128 Spring(260, 0.68) for A-style wobble, Spring(320, 0.78) for G-style
    var pSpring = new Spring(currentStyle === 'g' ? 320 : 260, currentStyle === 'g' ? 0.78 : 0.68, 0.002);
    pSpring.snap(0);
    pSpring.target = 1;

    var prevT = 0;
    function stepMenu(now) {
      if (myGen !== portalGen) {
        menuRaf = 0;
        restoreHeader();
        return;
      }
      var dt = prevT ? Math.min(0.032, (now - prevT) / 1000) : 0.016;
      prevT = now;
      var moving = pSpring.step(dt);
      var v = pSpring.value;

      if (currentStyle === 'g') {
        // Exact GlassMenu.java:193-212: One UI 9.5 clean corner-anchored scale 0.78 -> 1.0
        var sc = lerp(0.78, 1.0, clamp(v, 0, 1.08));
        var w = tRect.width * sc, h = tRect.height * sc;
        var l = alignRight ? (tRect.left + tRect.width - w) : tRect.left;
        var t = below ? tRect.top : (tRect.top + tRect.height - h);
        menu.style.left = l.toFixed(1) + 'px';
        menu.style.top = t.toFixed(1) + 'px';
        menu.style.width = w.toFixed(1) + 'px';
        menu.style.height = h.toFixed(1) + 'px';
        menu.style.borderRadius = (26 * sc).toFixed(1) + 'px';
        menu.style.opacity = clamp(v * 1.4, 0, 1).toFixed(3);
        inner.style.opacity = clamp((v - 0.15) / 0.65, 0, 1).toFixed(3);
      } else {
        // Exact GlassMenu.java:214-236: Gather into droplet -> Swell into menu with travel stretch!
        var gather = clamp(v / 0.42, 0, 1);
        gather = gather * gather * (3 - 2 * gather);
        var swell = clamp((v - 0.28) / 0.72, 0, 1.22);
        var blob = Math.max(36, aRect.height * 1.16);
        var bw = lerp(aRect.width, blob, gather), bh = lerp(aRect.height, blob, gather);
        var w2 = lerp(bw, tRect.width, swell), h2 = lerp(bh, tRect.height, swell);
        var travel = Math.sin(Math.PI * clamp(v, 0, 1)) * 0.08;
        w2 *= (1 + travel);
        h2 *= (1 - travel * 0.5);
        var cx = lerp(aRect.cx, tRect.cx, clamp(v, 0, 1.14));
        var cy = lerp(aRect.cy, tRect.cy, clamp(v, 0, 1.14));
        var rad = lerp(Math.min(w2, h2) * 0.5, 22, clamp(swell, 0, 1));

        menu.style.left = (cx - w2 * 0.5).toFixed(1) + 'px';
        menu.style.top = (cy - h2 * 0.5).toFixed(1) + 'px';
        menu.style.width = Math.max(24, w2).toFixed(1) + 'px';
        menu.style.height = Math.max(24, h2).toFixed(1) + 'px';
        menu.style.borderRadius = rad.toFixed(1) + 'px';
        menu.style.opacity = headerPill ? '1' : clamp(v / 0.12, 0, 1).toFixed(3);
        var ca = clamp((v - 0.48) / 0.46, 0, 1);
        inner.style.opacity = ca.toFixed(3);
        inner.style.transform = 'scale(' + lerp(0.92, 1, ca).toFixed(3) + ')';
      }

      if (moving) {
        menuRaf = requestAnimationFrame(stepMenu);
      } else {
        menuRaf = 0; prevT = 0;
        if (closing) {
          restoreHeader();
          if (myGen === portalGen) {
            portal.classList.remove('is-active');
            portal.setAttribute('aria-hidden', 'true');
            portal.innerHTML = '';
          }
        } else {
          Glass.attachSurface(menu);
        }
      }
    }
    function wake() { if (!menuRaf) menuRaf = requestAnimationFrame(stepMenu); }
    wake();
  };

  Glass.sheet = function (title, buildBodyFn) {
    if (activeCloser) { var old = activeCloser; activeCloser = null; old(true); }
    var myGen = ++portalGen;
    cancelActiveMenuRaf();
    var portal = document.getElementById('glass-portal');
    if (!portal) return;
    portal.innerHTML = '';
    portal.classList.add('is-active');
    portal.setAttribute('aria-hidden', 'false');

    var bd = document.createElement('div');
    bd.className = 'glass-backdrop';
    portal.appendChild(bd);

    var sheet = document.createElement('div');
    sheet.className = 'glass-sheet pg-surface';
    if (title) {
      var h = document.createElement('h3'); h.className = 'gs-title'; h.textContent = title;
      sheet.appendChild(h);
    }
    var body = document.createElement('div');
    sheet.appendChild(body);
    portal.appendChild(sheet);

    function close(immediate) {
      if (activeCloser === close) activeCloser = null;
      if (immediate) {
        if (myGen === portalGen) {
          portal.classList.remove('is-active'); portal.setAttribute('aria-hidden', 'true'); portal.innerHTML = '';
        }
        return;
      }
      bd.classList.remove('is-open');
      sheet.classList.remove('is-open');
      setTimeout(function () {
        if (myGen === portalGen && !activeCloser) {
          portal.classList.remove('is-active'); portal.setAttribute('aria-hidden', 'true'); portal.innerHTML = '';
        }
      }, 240);
    }
    activeCloser = close;
    bd.addEventListener('click', function () { close(false); });
    if (typeof buildBodyFn === 'function') buildBodyFn(body, function () { close(false); });

    requestAnimationFrame(function () {
      if (myGen !== portalGen) return;
      bd.classList.add('is-open');
      sheet.classList.add('is-open');
      Glass.attachSurface(sheet);
    });
  };

  // True Kyant0 LiquidToggle (draggable + translucent clear refracting bubble on press!)
  Glass.toggle = function (checked, onChange) {
    var btn = document.createElement('button');
    btn.type = 'button';
    btn.className = 'l-toggle' + (checked ? ' is-on' : '');
    btn.setAttribute('role', 'switch');
    btn.setAttribute('aria-checked', checked ? 'true' : 'false');
    btn.innerHTML = '<div class="l-toggle-thumb"></div>';

    var startX = 0, dragging = false, dragged = false;
    btn.addEventListener('pointerdown', function (e) {
      e.stopPropagation();
      dragging = true; dragged = false; startX = e.clientX;
      btn.classList.add('is-pressing');
      try { btn.setPointerCapture(e.pointerId); } catch (_) {}
    });
    btn.addEventListener('pointermove', function (e) {
      if (!dragging) return;
      var dx = e.clientX - startX;
      if (Math.abs(dx) > 6) {
        dragged = true;
        var next = dx > 0;
        if (next !== checked) {
          checked = next;
          btn.classList.toggle('is-on', checked);
          btn.setAttribute('aria-checked', checked ? 'true' : 'false');
          if (typeof onChange === 'function') onChange(checked);
        }
      }
    });
    var end = function (e) {
      if (!dragging) return;
      dragging = false;
      btn.classList.remove('is-pressing');
      if (!dragged) {
        checked = !checked;
        btn.classList.toggle('is-on', checked);
        btn.setAttribute('aria-checked', checked ? 'true' : 'false');
        if (typeof onChange === 'function') onChange(checked);
      }
    };
    btn.addEventListener('pointerup', end);
    btn.addEventListener('pointercancel', end);
    return btn;
  };

  function escapeHtml(s) {
    return String(s).replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;');
  }

  window.Glass = Glass;
})();
