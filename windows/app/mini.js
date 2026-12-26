/* ==========================================================================
   B1C5 — small window that stays above other apps: cover, title, controls
   ========================================================================== */
(function () {
  'use strict';

  var root = null, timer = 0, active = false, busy = false, shown = {};

  function button(name, icon, label, onClick) {
    var b = document.createElement('button');
    b.className = 'mw-btn mw-' + name;
    b.title = label;
    b.setAttribute('aria-label', label);
    b.innerHTML = window.Icons.svg(icon);
    b.onclick = onClick;
    return b;
  }

  function build() {
    root = document.createElement('div');
    root.id = 'mini-window';
    root.innerHTML = '<div class="mw-art"><img alt="" draggable="false"><span>' + window.Icons.svg('music') + '</span></div>'
      + '<div class="mw-meta"><div class="mw-title"></div><div class="mw-artist"></div></div>'
      + '<div class="mw-buttons"></div><div class="mw-bar"><i></i></div>';
    var P = window.Player, box = root.querySelector('.mw-buttons');
    box.appendChild(button('prev', 'prev', L('이전 곡'), function () { P.prev(); }));
    box.appendChild(button('play', 'play', L('재생 · 일시정지'), function () { P.togglePlay(); setTimeout(sync, 60); }));
    box.appendChild(button('next', 'next', L('다음 곡'), function () { P.next(); }));
    box.appendChild(button('back', 'expand', L('원래 창으로 (Esc)'), function () { set(false); }));
    root.querySelector('.mw-bar').onclick = function (e) {
      var r = this.getBoundingClientRect();
      if (P.durMs) P.seek(P.durMs * Math.max(0, Math.min(1, (e.clientX - r.left) / r.width)));
      sync();
    };
    bindDrag();
    document.body.appendChild(root);
  }

  function bindDrag() {
    var dragging = false, queued = false;
    function send(what) { window.Bridge.invoke(what).catch(function () {}); }
    root.addEventListener('pointerdown', function (e) {
      if (e.button !== 0 || e.target.closest('button, .mw-bar')) return;
      dragging = true;
      root.setPointerCapture(e.pointerId);
      send('win.drag');
    });
    root.addEventListener('pointermove', function () {
      if (!dragging || queued) return;
      queued = true;
      requestAnimationFrame(function () { queued = false; if (dragging) send('win.dragMove'); });
    });
    function end() { if (dragging) { dragging = false; send('win.dragEnd'); } }
    root.addEventListener('pointerup', end);
    root.addEventListener('pointercancel', end);
    root.addEventListener('dblclick', function (e) { if (!e.target.closest('button, .mw-bar')) set(false); });
  }

  /** Writes only what changed. */
  function put(key, value, write) { if (shown[key] !== value) { shown[key] = value; write(value); } }

  function sync() {
    if (!active) return;
    var P = window.Player, t = P.currentTrack;
    put('title', t ? t.title : L('재생 중인 곡 없음'), function (v) { root.querySelector('.mw-title').textContent = v; });
    put('artist', t ? (t.artist || '') : '', function (v) { root.querySelector('.mw-artist').textContent = v; });
    put('art', (t && t.art) || '', function (v) {
      var img = root.querySelector('img');
      img.style.display = v ? '' : 'none';
      img.onerror = function () { img.style.display = 'none'; };
      if (v) img.src = v; else img.removeAttribute('src');
    });
    put('playing', !!P.isPlaying, function (v) { root.querySelector('.mw-play').innerHTML = window.Icons.svg(v ? 'pause' : 'play'); });
    put('at', P.durMs ? Math.round(Math.min(1, P.posMs / P.durMs) * 500) / 500 : 0, function (v) { root.querySelector('.mw-bar i').style.transform = 'scaleX(' + v + ')'; });
  }

  function tick() {
    clearTimeout(timer);
    if (!active) return;
    if (!document.hidden && !window.__prismWinHidden) sync();
    timer = setTimeout(tick, 300);
  }

  function set(on) {
    if (busy || on === active) return Promise.resolve(active);
    busy = true;
    if (on) window.Player.closeNowPlaying();
    return window.Bridge.invoke('win.mini', { on: on }).then(function (ok) {
      if (ok === false) return;
      if (!root) build();
      active = on;
      shown = {};
      document.documentElement.classList.toggle('mini-window', on);
      if (on) tick(); else clearTimeout(timer);
    }).catch(function () { window.Bridge.toast(L('미니 창을 열지 못했어요')); }).then(function () { busy = false; return active; });
  }

  // a page that was reloaded starts in the full window
  window.Bridge.invoke('win.mini', { on: false }).catch(function () {});

  window.MiniWindow = { set: set, toggle: function () { return set(!active); }, get active() { return active; } };
})();
