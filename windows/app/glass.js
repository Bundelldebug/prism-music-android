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
    var scaleRatio = 1.0;
    var maxSide = 144;
    var ratio = Math.min(scaleRatio, maxSide / Math.max(w, h, 1));
    var cw = Math.max(36, Math.round(w * ratio));
    var ch = Math.max(36, Math.round(h * ratio));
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
      maxDisp = fillDisplacementRow(refr, outerRefr, ratio, cw, rr, eW, oW, hw, hh, gradR, dxBuf, dyBuf, maxDisp, y, py);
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

  function fillDisplacementRow(refr, outerRefr, ratio, cw, rr, eW, oW, hw, hh, gradR, dxBuf, dyBuf, maxDisp, y, py) {
    for (var x = 0; x < cw; x++) {
      var px = (x + 0.5) - hw;
      var qx = Math.abs(px) - (hw - rr);
      var qy = Math.abs(py) - (hh - rr);
      var mx = Math.max(qx, 0), my = Math.max(qy, 0);
      var d = Math.hypot(mx, my) + Math.min(Math.max(qx, qy), 0) - rr;
      var index = y * cw + x;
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
      maxDisp = storeShift(refr, outerRefr, ratio, eW, oW, dxBuf, dyBuf, maxDisp, index, depth, nx, ny);
    }
    return maxDisp;
  }

  function storeShift(refr, outerRefr, ratio, eW, oW, dxBuf, dyBuf, maxDisp, index, depth, nx, ny) {
    var lip = 1 - smoothstep(0, oW, depth);
    var bend = refr * bevel(depth, eW) + outerRefr * bevel(depth, oW) * lip;
    var edgeFade = smoothstep(0, Math.max(2.2, 2.4 * ratio), depth);

    var dx = -nx * bend * edgeFade;
    var dy = -ny * bend * edgeFade;
    dxBuf[index] = dx;
    dyBuf[index] = dy;
    var m = Math.max(Math.abs(dx), Math.abs(dy));
    if (m > maxDisp) maxDisp = m;
    return maxDisp;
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
    var filter = document.createElementNS(SVG_NS, 'filter');
    filter.setAttribute('id', id);
    filter.setAttribute('x', '0%');
    filter.setAttribute('y', '0%');
    filter.setAttribute('width', '100%');
    filter.setAttribute('height', '100%');
    filter.setAttribute('color-interpolation-filters', 'sRGB');

    addMapImage(mapUrl, filter);

    if (chroma) {
      // Exact Glass.java:89-98 RGB Chromatic Dispersion for Lifted Tab Lens!
      addChromaChannels(scale, filter);
    } else {
      var disp = document.createElementNS(SVG_NS, 'feDisplacementMap');
      disp.setAttribute('in', 'SourceGraphic');
      disp.setAttribute('in2', 'dispMap');
      disp.setAttribute('scale', String(scale));
      disp.setAttribute('xChannelSelector', 'R');
      disp.setAttribute('yChannelSelector', 'G');
      filter.appendChild(disp);
    }

    defs.appendChild(filter);
    var ref = 'url(#' + id + ')';
    dropOldestFilter();
    filterCache.set(key, ref);
    return ref;
  }

  function addMapImage(mapUrl, filter) {
    var feImg = document.createElementNS(SVG_NS, 'feImage');
    feImg.setAttribute('href', mapUrl);
    feImg.setAttributeNS(XLINK_NS, 'xlink:href', mapUrl);
    feImg.setAttribute('preserveAspectRatio', 'none');
    feImg.setAttribute('result', 'dispMap');
    filter.appendChild(feImg);
  }

  function addChromaChannels(scale, filter) {
    var mkChannel = function (s, matrix, outName) {
      var d = document.createElementNS(SVG_NS, 'feDisplacementMap');
      d.setAttribute('in', 'SourceGraphic');
      d.setAttribute('in2', 'dispMap');
      d.setAttribute('scale', String(s));
      d.setAttribute('xChannelSelector', 'R');
      d.setAttribute('yChannelSelector', 'G');
      d.setAttribute('result', outName + '_d');
      filter.appendChild(d);

      var cm = document.createElementNS(SVG_NS, 'feColorMatrix');
      cm.setAttribute('in', outName + '_d');
      cm.setAttribute('type', 'matrix');
      cm.setAttribute('values', matrix);
      cm.setAttribute('result', outName);
      filter.appendChild(cm);
    };
    mkChannel((scale * 0.86).toFixed(1), '1 0 0 0 0  0 0 0 0 0  0 0 0 0 0  0 0 0 1 0', 'chR');
    mkChannel((scale * 1.00).toFixed(1), '0 0 0 0 0  0 1 0 0 0  0 0 0 0 0  0 0 0 1 0', 'chG');
    mkChannel((scale * 1.14).toFixed(1), '0 0 0 0 0  0 0 0 0 0  0 0 1 0 0  0 0 0 1 0', 'chB');

    var b1 = document.createElementNS(SVG_NS, 'feBlend');
    b1.setAttribute('in', 'chR'); b1.setAttribute('in2', 'chG'); b1.setAttribute('mode', 'screen'); b1.setAttribute('result', 'chRG');
    filter.appendChild(b1);

    var b2 = document.createElementNS(SVG_NS, 'feBlend');
    b2.setAttribute('in', 'chRG'); b2.setAttribute('in2', 'chB'); b2.setAttribute('mode', 'screen');
    filter.appendChild(b2);
  }

  function dropOldestFilter() {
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
  }

  // Exact Ui.java:151-159 piecewise glass blend (opaque -> medium -> crystal high)
  function glassBlend(opaque, medium, high) {
    var t = currentGlassT;
    return t >= 0.5 ? lerp(medium, high, (t - 0.5) * 2) : lerp(opaque, medium, t * 2);
  }

  function wantsOpticalRefraction(el) {
    if (!el) return false;
    return el.id === 'mini-player'
      || el.id === 'remote-cd-pill'
      || el.classList.contains('glass-menu')
      || el.classList.contains('tab-lens')
      || el.hasAttribute('data-pg-refract');
  }

  function applySurfaceFilter(el) {
    if (!el || !el.isConnected) return;
    if (plainGlass()) {
      if (el._pgFilterKey) { el._pgFilterKey = ''; el.style.removeProperty('--pg-filter'); }
      return;
    }
    if (el.classList.contains('is-hidden') || el.offsetWidth < 12 || el.offsetHeight < 12) return;
    var isMini = el.id === 'mini-player';
    if (!wantsOpticalRefraction(el)) {
      var chromeBlur = currentGlassT >= 0.5 ? lerp(6.0, 2.5, (currentGlassT - 0.5) * 2) : 6.0;
      var chromeFilter = 'blur(' + chromeBlur.toFixed(1) + 'px) saturate(1.42)';
      if (el._pgFilterKey !== chromeFilter) {
        el._pgFilterKey = chromeFilter;
        el.style.setProperty('--pg-filter', chromeFilter);
      }
      return;
    }
    var optics = opticsOf(el);
    if (!optics) return;
    var text = filterText(optics.ref, optics.blur, optics.sat);
    if (el._pgFilterKey !== text) {
      el._pgFilterKey = text;
      el.style.setProperty('--pg-filter', text);
    }
  }

  function plainGlass() { return currentStyle === 'g' || document.documentElement.getAttribute('data-glass-off') === '1'; }

  function filterText(ref, blur, sat) { return ref + ' blur(' + blur.toFixed(1) + 'px) saturate(' + sat + ')'; }

  /** What makes this surface's glass: its refraction filter, blur (px) and saturation; null while it has no size. */
  function opticsOf(el) {
    var rect = el.getBoundingClientRect();
    if (rect.width < 12 || rect.height < 12) return null;
    var style = getComputedStyle(el);
    var rad = parseFloat(style.borderTopLeftRadius) || Math.min(rect.width, rect.height) * 0.5;
    var isMini = el.id === 'mini-player';
    // Exact liquid-glass-web order: refract crisp pixels FIRST via url(#pg), THEN gentle blur + vibrance saturate!
    var blurPx = currentGlassT >= 0.5
      ? lerp(isMini ? 3.2 : 4.2, isMini ? 1.2 : 1.8, (currentGlassT - 0.5) * 2)
      : (isMini ? 3.2 : 4.2);
    var sat = isMini ? 1.70 : 1.42;
    var scale = Math.round(lerp(16, 26, clamp(currentGlassT + 0.25, 0, 1)));
    return { ref: getOpticalFilter(rect.width, rect.height, rad, scale, false), blur: blurPx, sat: sat };
  }

  /**
   * Glass for a copy of `el` that changes size: returns a function that sets it, from exactly el's own glass (k = 0)
   * to a heavier blur (k = 1). The refraction map stretches with the copy, so nothing is rebuilt per frame.
   */
  Glass.growFrom = function (el) {
    var optics = plainGlass() ? null : opticsOf(el);
    return function (copy, k) {
      if (optics) copy.style.setProperty('--pg-filter', filterText(optics.ref, lerp(optics.blur, 22, k), optics.sat));
    };
  };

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
      if (document.querySelector('.tab-lens')) {
        var lensChroma = getOpticalFilter(84, 38, 19, 26, true);
        if (lensChroma) root.style.setProperty('--pg-lens-filter', lensChroma + ' saturate(1.75)');
      }
    }

    if (window.Player && window.Player.refreshStyleCache) window.Player.refreshStyleCache();
    requestAnimationFrame(Glass.refreshAll);
  };

  // =========================================================================
  // Exact Dock.java Draggable Refracting Tab Lens (Spring X + Width + Lift + Velocity Stretch)
  // =========================================================================
  Glass.bindTabDock = function (dockEl, lensEl, onSelectTab) {
    var lens = { dockEl: dockEl, lensEl: lensEl, onSelectTab: onSelectTab };
    if (!lens.dockEl || !lens.lensEl) return { moveTo: function () {} };
    Glass.attachSurface(lens.dockEl);

    lens.xSpring = new Spring(420, 0.72, 0.2);
    lens.wSpring = new Spring(420, 0.76, 0.2);
    lens.liftSpring = new Spring(560, 0.78, 0.002);
    lens.stretchSpring = new Spring(320, 0.65, 0.002);
    lens.liftSpring.snap(0);
    lens.stretchSpring.snap(0);

    lens.rafId = 0; lens.lastTime = 0; lens.dragging = false; lens.activeTab = 'home';
    lens.startX = 0; lens.prevX = 0; lens.moved = false;

    lens.dockEl.addEventListener('pointerdown', function (e) {
      if (e.button !== 0 || e.target.closest('.dock-side-btn')) return;
      lens.dragging = true; lens.moved = false; lens.startX = lens.prevX = e.clientX;
      lens.liftSpring.target = 1;
      lens.lensEl.classList.add('is-lifted');
      wakeLens(lens);
      try { lens.dockEl.setPointerCapture(e.pointerId); } catch (_) {}
    });

    lens.dockEl.addEventListener('pointermove', function (e) {
      return dragLens(lens, e);
    });

    lens.dockEl.addEventListener('pointerup', function (e) { endLensDrag(lens, e); });
    lens.dockEl.addEventListener('pointercancel', function (e) { endLensDrag(lens, e); });
    window.addEventListener('resize', function () { moveLens(lens, lens.activeTab, true); });
    setTimeout(function () { moveLens(lens, lens.activeTab, true); }, 40);
    return { moveTo: function (key, immediate) { moveLens(lens, key, immediate); } };
  };

  function dragLens(lens, e) {
    if (!lens.dragging) return;
    var vx = e.clientX - lens.prevX;
    lens.prevX = e.clientX;
    if (Math.abs(e.clientX - lens.startX) > 4) lens.moved = true;
    if (!lens.moved) return;
    var dockRect = lens.dockEl.getBoundingClientRect();
    var hitTab = lensTabAt(lens, e.clientX);
    var w = hitTab ? hitTab.offsetWidth : 74;
    var firstTab = lensTabs(lens)[0];
    var minX = firstTab ? firstTab.offsetLeft : 46;
    var maxX = Math.max(minX, dockRect.width - w - 5);
    lens.xSpring.target = clamp(e.clientX - dockRect.left - w * 0.5, minX, maxX);
    lens.wSpring.target = w;
    lens.stretchSpring.target = clamp(vx * 0.012, -0.16, 0.16);
    wakeLens(lens);
  }

  function endLensDrag(lens, e) {
    if (!lens.dragging) return;
    lens.dragging = false;
    lens.liftSpring.target = 0;
    lens.stretchSpring.target = 0;
    lens.lensEl.classList.remove('is-lifted');
    var hitTab = lensTabAt(lens, e.clientX);
    var key = hitTab ? hitTab.getAttribute('data-tab') : lens.activeTab;
    if (key && lens.onSelectTab) lens.onSelectTab(key);
    moveLens(lens, key || lens.activeTab, false);
  }

  function lensTabAt(lens, cx) {
    var dockRect = lens.dockEl.getBoundingClientRect();
    var rel = cx - dockRect.left;
    var list = lensTabs(lens), best = list[0], bestD = Infinity;
    for (var i = 0; i < list.length; i++) {
      var dist = Math.abs(rel - (list[i].offsetLeft + list[i].offsetWidth * 0.5));
      if (dist < bestD) { bestD = dist; best = list[i]; }
    }
    return best;
  }

  function moveLens(lens, key, immediate) {
    lens.activeTab = key;
    var r = lensRect(lens, key);
    if (immediate) {
      lens.xSpring.snap(r.x); lens.wSpring.snap(r.w);
      lens.lensEl.style.width = r.w + 'px';
      lens.lensEl.style.transform = 'translate3d(' + (r.x - 4) + 'px,0,0)';
    } else {
      lens.xSpring.target = r.x; lens.wSpring.target = r.w;
      wakeLens(lens);
    }
  }

  function wakeLens(lens) { if (!lens.rafId) lens.rafId = requestAnimationFrame(function (now) { renderLens(lens, now); }); }

  function renderLens(lens, now) {
    var dt = lens.lastTime ? Math.min(0.032, (now - lens.lastTime) / 1000) : 0.016;
    lens.lastTime = now;
    var a = lens.xSpring.step(dt), b = lens.wSpring.step(dt), c = lens.liftSpring.step(dt), d = lens.stretchSpring.step(dt);

    var lift = clamp(lens.liftSpring.value, 0, 1.2);
    var stretch = clamp(lens.stretchSpring.value, -0.18, 0.18);
    var sx = 1 + lift * 0.12 + Math.abs(stretch);
    var sy = 1 + lift * 0.10 - Math.abs(stretch) * 0.45;

    lens.lensEl.style.width = Math.max(36, lens.wSpring.value).toFixed(1) + 'px';
    lens.lensEl.style.transform = 'translate3d(' + (lens.xSpring.value - 4).toFixed(1) + 'px,0,0) scale(' + sx.toFixed(3) + ',' + sy.toFixed(3) + ')';

    if (a || b || c || d || lens.dragging) lens.rafId = requestAnimationFrame(function (now) { renderLens(lens, now); });
    else { lens.rafId = 0; lens.lastTime = 0; }
  }

  function lensRect(lens, key) {
    var list = lensTabs(lens);
    var el = list.find(function (b) { return b.getAttribute('data-tab') === key; }) || list[0];
    return el ? { x: el.offsetLeft, w: el.offsetWidth } : { x: 48, w: 72 };
  }

  function lensTabs(lens) { return Array.prototype.slice.call(lens.dockEl.querySelectorAll('.tab-item')); }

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
    hidePortal(portal);
  };

  function makeDiv(className) {
    var div = document.createElement('div');
    div.className = className;
    return div;
  }

  function showEmptyPortal(portal) {
    portal.innerHTML = '';
    portal.classList.add('is-active');
    portal.setAttribute('aria-hidden', 'false');
  }

  function hidePortal(portal) {
    portal.classList.remove('is-active');
    portal.setAttribute('aria-hidden', 'true');
    portal.innerHTML = '';
  }

  Glass.menu = function (anchorOrPoint, items, opts) {
    var morph = {};
    if (activeCloser) { var previous = activeCloser; activeCloser = null; previous(true); }
    morph.myGen = ++portalGen;
    cancelActiveMenuRaf();
    morph.portal = document.getElementById('glass-portal');
    if (!morph.portal || !items || !items.length) return;
    showEmptyPortal(morph.portal);

    var backdrop = makeDiv('glass-backdrop is-clear is-open');
    morph.portal.appendChild(backdrop);

    // Resolve anchor rect & optional source pill element
    morph.pill = (opts && opts.pill) || null;   // B1E9: the whole pill turns into the menu, and back
    var sourceEl = (anchorOrPoint && anchorOrPoint.nodeType === 1) ? anchorOrPoint : null;
    morph.headerPill = morph.pill || (sourceEl && sourceEl.closest('.header-actions'));
    var morphSource = morph.pill || (currentStyle === 'a' && morph.headerPill) ? morph.headerPill : sourceEl;
    morph.aRect = anchorRect(morphSource, anchorOrPoint);

    // Build menu droplet container
    morph.menu = makeDiv('glass-menu-morph pg-surface');
    morph.inner = makeDiv('glass-menu-inner');

    morph.closing = false;
    morph.closer = function (immediate) { dismissMenu(morph, immediate); };
    activeCloser = morph.closer;
    backdrop.addEventListener('click', function () { dismissMenu(morph, false); });

    fillMenu(morph, items, opts);

    placeMenu(morph, opts);
    Glass.attachSurface(morph.menu);

    if (morph.pill) addPillGhost(morph);
    if (morph.pill || (currentStyle === 'a' && morph.headerPill)) {
      morph.headerPill.style.visibility = 'hidden';
      activeHeaderRestore = function () { restoreHeaderPill(morph); };
    }

    startMenu(morph);
  };

  function dismissMenu(morph, immediate) {
    if (morph.closing && !immediate) return;
    morph.closing = true;
    if (activeCloser === morph.closer) activeCloser = null;
    if (immediate) {
      if (morph.myGen === portalGen) {
        cancelActiveMenuRaf();
        restoreHeaderPill(morph);
        hidePortal(morph.portal);
      } else {
        restoreHeaderPill(morph);
      }
      return;
    }
    morph.pSpring.stiffness = 380;
    morph.pSpring.dampingRatio = 0.90;
    morph.pSpring.target = 0;
    wakeMenu(morph);
  }

  function wakeMenu(morph) { if (!menuRaf) menuRaf = requestAnimationFrame(function (now) { stepMenu(morph, now); }); }

  function stepMenu(morph, now) {
    if (morph.myGen !== portalGen) {
      menuRaf = 0;
      restoreHeaderPill(morph);
      return;
    }
    var dt = morph.prevT ? Math.min(0.032, (now - morph.prevT) / 1000) : 0.016;
    morph.prevT = now;
    var moving = morph.pSpring.step(dt);
    var v = morph.pSpring.value;

    if (morph.pill) {
      growFromPill(morph, v);
    } else if (currentStyle === 'g') {
      // Exact GlassMenu.java:193-212: One UI 9.5 clean corner-anchored scale 0.78 -> 1.0
      growFromCorner(morph.menu, morph.inner, morph.below, morph.alignRight, morph.tRect, v);
    } else {
      // Exact GlassMenu.java:214-236: Gather into droplet -> Swell into menu with travel stretch!
      growFromDroplet(morph.headerPill, morph.aRect, morph.menu, morph.inner, morph.tRect, v);
    }

    if (moving) {
      menuRaf = requestAnimationFrame(function (now) { stepMenu(morph, now); });
    } else {
      menuRaf = 0; morph.prevT = 0;
      if (morph.closing) {
        restoreHeaderPill(morph);
        if (morph.myGen === portalGen) {
          hidePortal(morph.portal);
        }
      } else {
        Glass.attachSurface(morph.menu);
      }
    }
  }

  function fillMenu(morph, items, opts) {
    var anyCheck = items.some(function (item) { return item && typeof item === 'object' && (item.checked || item.checkable); });
    // B1A1 rich card menu: square tiles on top (like / share …), icon-left rows with a second line
    if (opts && opts.tiles && opts.tiles.length) {
      morph.menu.classList.add('is-rich');
      addMenuTiles(opts, morph.inner, function (immediate) { dismissMenu(morph, immediate); });
    }
    var rich = !!(opts && opts.tiles);
    items.forEach(function (item) {
      return addMenuRow(morph.inner, function (immediate) { dismissMenu(morph, immediate); }, anyCheck, rich, item);
    });
    morph.menu.appendChild(morph.inner);
    morph.portal.appendChild(morph.menu);
  }

  function startMenu(morph) {
    // Exact GlassMenu.java:127-128 Spring(260, 0.68) for A-style wobble, Spring(320, 0.78) for G-style
    morph.pSpring = new Spring(currentStyle === 'g' ? 320 : 260, currentStyle === 'g' ? 0.78 : 0.68, 0.002);
    morph.pSpring.snap(0);
    morph.pSpring.target = 1;

    morph.prevT = 0;
    wakeMenu(morph);
  }

  /** Where the menu grows out of: the pressed button, the pressed point, or the top right corner. */
  function anchorRect(morphSource, anchorOrPoint) {
    if (morphSource) {
      var rect = morphSource.getBoundingClientRect();
      return { left: rect.left, top: rect.top, right: rect.right, bottom: rect.bottom, width: rect.width, height: rect.height, cx: rect.left + rect.width * 0.5, cy: rect.top + rect.height * 0.5 };
    } else if (anchorOrPoint && typeof anchorOrPoint.x === 'number') {
      return { left: anchorOrPoint.x - 16, top: anchorOrPoint.y - 16, right: anchorOrPoint.x + 16, bottom: anchorOrPoint.y + 16, width: 32, height: 32, cx: anchorOrPoint.x, cy: anchorOrPoint.y };
    } else {
      return { left: window.innerWidth - 100, top: 20, right: window.innerWidth - 20, bottom: 64, width: 80, height: 44, cx: window.innerWidth - 60, cy: 42 };
    }
  }

  function placeMenu(morph, opts) {
    // Measure natural target rect & apply optical refraction from frame 1 (GlassMenu.java:91-95)
    var tw = Math.max(216, Math.min(opts && opts.width ? opts.width : 286, morph.menu.offsetWidth || 240));
    var th = morph.menu.offsetHeight || 180;
    // B1A2: a long menu (e.g. 15 lyrics sources) scrolls inside the window instead of running off the top
    var maxH = window.innerHeight - 24;
    if (th > maxH) {
      th = maxH;
      morph.inner.style.maxHeight = maxH + 'px';
      morph.inner.style.overflowY = 'auto';
      morph.inner.style.overscrollBehavior = 'contain';
    }
    morph.below = morph.aRect.cy < window.innerHeight * 0.58;
    morph.alignRight = morph.aRect.cx > window.innerWidth * 0.5;
    var tl = morph.alignRight ? Math.min(morph.aRect.right, window.innerWidth - 14) - tw : Math.max(morph.aRect.left, 14);
    tl = clamp(tl, 12, window.innerWidth - 12 - tw);
    var tt = morph.below ? morph.aRect.top : (morph.aRect.bottom - th);
    tt = clamp(tt, 12, window.innerHeight - 12 - th);
    if (morph.pill) tl = clamp(morph.aRect.cx - tw / 2, 12, window.innerWidth - 12 - tw);
    morph.tRect = { left: tl, top: tt, width: tw, height: th, cx: tl + tw * 0.5, cy: tt + th * 0.5 };
  }

  function restoreHeaderPill(morph) {
    if (morph.headerPill) morph.headerPill.style.visibility = '';
  }

  function addMenuTiles(opts, inner, dismiss) {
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

  function addMenuRow(inner, dismiss, anyCheck, rich, item) {
    if (item === '-' || item.sep) {
      var sep = document.createElement('div'); sep.className = 'gm-sep';
      inner.appendChild(sep); return;
    }
    var button = document.createElement('button');
    button.className = 'gm-item' + (item.danger ? ' is-danger' : '') + (anyCheck ? ' has-check' : '');
    var ckHtml = anyCheck ? ('<span class="gm-check' + (item.checked ? ' is-on' : '') + '">' + (item.checked ? window.Icons.svg('check') : '') + '</span>') : '';
    if (rich) {
      button.className += ' gm-rich';
      button.innerHTML = (item.icon ? window.Icons.svg(item.icon) : '<span></span>') + '<span class="gm-lbl">' + escapeHtml(item.label || '')
        + (item.sub ? '<small>' + escapeHtml(item.sub) + '</small>' : '') + '</span>';
    } else
    button.innerHTML = ckHtml + '<span class="gm-lbl">' + escapeHtml(item.label || '') + '</span>' + (item.icon ? window.Icons.svg(item.icon) : '');
    button.addEventListener('click', function () {
      dismiss(false);
      if (typeof item.onClick === 'function') setTimeout(item.onClick, 140);
    });
    inner.appendChild(button);
  }

  function growFromCorner(menu, inner, below, alignRight, tRect, v) {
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
  }

  /** A copy of the pill's buttons fades out inside the growing menu. */
  function addPillGhost(morph) {
    var ghost = morph.ghost = makeDiv('gm-ghost dt-pick');
    ghost.innerHTML = morph.pill.innerHTML;
    ghost.style.width = morph.aRect.width + 'px';
    ghost.setAttribute('aria-hidden', 'true');
    morph.menu.appendChild(ghost);
    morph.pillTint = getComputedStyle(morph.pill).backgroundColor;
  }

  function growFromPill(morph, v) {
    var a = morph.aRect, t = morph.tRect, menu = morph.menu, k = clamp(v, 0, 1.14);
    var w = lerp(a.width, t.width, k), h = lerp(a.height, t.height, k);
    menu.style.left = (lerp(a.cx, t.cx, k) - w / 2).toFixed(1) + 'px';
    menu.style.top = (lerp(a.cy, t.cy, k) - h / 2).toFixed(1) + 'px';
    menu.style.width = w.toFixed(1) + 'px';
    menu.style.height = h.toFixed(1) + 'px';
    menu.style.borderRadius = lerp(a.height / 2, 22, clamp(v, 0, 1)).toFixed(1) + 'px';
    menu.style.background = v < 0.995 || morph.closing
      ? 'color-mix(in srgb, var(--glass-bg) ' + (clamp(v / 0.7, 0, 1) * 100).toFixed(1) + '%, ' + morph.pillTint + ')' : '';
    // when the chosen action ended the picking there is no pill to go back to
    var gone = morph.closing && !(morph.pill.isConnected && morph.pill.offsetParent);
    menu.style.opacity = gone ? clamp(v / 0.5, 0, 1).toFixed(3) : '1';
    morph.ghost.style.opacity = gone ? '0' : (1 - clamp(v / 0.4, 0, 1)).toFixed(3);
    var shown = clamp((v - 0.42) / 0.5, 0, 1);
    morph.inner.style.opacity = shown.toFixed(3);
    morph.inner.style.transform = 'scale(' + lerp(0.94, 1, shown).toFixed(3) + ')';
  }

  function growFromDroplet(headerPill, aRect, menu, inner, tRect, v) {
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

  function makeSheetBox(title) {
    var sheet = document.createElement('div');
    sheet.className = 'glass-sheet pg-surface';
    if (title) {
      var h = document.createElement('h3'); h.className = 'gs-title'; h.textContent = title;
      sheet.appendChild(h);
    }
    return sheet;
  }

  function raiseSheet(myGen, backdrop, sheet) {
    if (myGen !== portalGen) return;
    backdrop.classList.add('is-open');
    sheet.classList.add('is-open');
    Glass.attachSurface(sheet);
  }

  Glass.sheet = function (title, buildBodyFn, onClose) {
    if (activeCloser) { var previous = activeCloser; activeCloser = null; previous(true); }
    var myGen = ++portalGen;
    cancelActiveMenuRaf();
    var portal = document.getElementById('glass-portal');
    if (!portal) return;
    showEmptyPortal(portal);

    var backdrop = makeDiv('glass-backdrop');
    portal.appendChild(backdrop);

    var sheet = makeSheetBox(title);
    var body = document.createElement('div');
    sheet.appendChild(body);
    portal.appendChild(sheet);
    var closedOnce = false;

    function close(immediate) {
      if (activeCloser === close) activeCloser = null;
      if (!closedOnce) {
        closedOnce = true;
        if (typeof onClose === 'function') { try { onClose(); } catch (_) {} }
      }
      if (immediate) {
        if (myGen === portalGen) {
          hidePortal(portal);
        }
        return;
      }
      backdrop.classList.remove('is-open');
      sheet.classList.remove('is-open');
      setTimeout(function () {
        if (myGen === portalGen && !activeCloser) {
          hidePortal(portal);
        }
      }, 240);
    }
    activeCloser = close;
    backdrop.addEventListener('click', function () { close(false); });
    if (typeof buildBodyFn === 'function') buildBodyFn(body, function () { close(false); });

    requestAnimationFrame(function () { raiseSheet(myGen, backdrop, sheet); });
  };

  function makeToggleButton(checked) {
    var button = document.createElement('button');
    button.type = 'button';
    button.className = 'l-toggle' + (checked ? ' is-on' : '');
    button.setAttribute('role', 'switch');
    button.setAttribute('aria-checked', checked ? 'true' : 'false');
    button.innerHTML = '<div class="l-toggle-thumb"></div>';
    return button;
  }

  // True Kyant0 LiquidToggle (draggable + translucent clear refracting bubble on press!)
  Glass.toggle = function (checked, onChange) {
    var button = makeToggleButton(checked);

    function flip(next) {
      checked = next;
      button.classList.toggle('is-on', checked);
      button.setAttribute('aria-checked', checked ? 'true' : 'false');
      if (typeof onChange === 'function') onChange(checked);
    }

    var startX = 0, dragging = false, dragged = false;
    button.addEventListener('pointerdown', function (e) {
      e.stopPropagation();
      dragging = true; dragged = false; startX = e.clientX;
      button.classList.add('is-pressing');
      try { button.setPointerCapture(e.pointerId); } catch (_) {}
    });
    button.addEventListener('pointermove', function (e) {
      if (!dragging) return;
      var dx = e.clientX - startX;
      if (Math.abs(dx) > 6) {
        dragged = true;
        var next = dx > 0;
        if (next !== checked) flip(next);
      }
    });
    var end = function (e) {
      if (!dragging) return;
      dragging = false;
      button.classList.remove('is-pressing');
      if (!dragged) flip(!checked);
    };
    button.addEventListener('pointerup', end);
    button.addEventListener('pointercancel', end);
    return button;
  };

  function escapeHtml(s) {
    return String(s).replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;');
  }

  window.Glass = Glass;
})();
