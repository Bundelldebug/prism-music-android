/* Prism for Windows: long lists only keep the rows around the visible part (9.5 B1E8). Every row of a list has the same height. */
(function () {
  'use strict';

  /**
   * o.scroller scrolls, o.box holds the rows (its other children stay above them), o.make(i) builds row i,
   * o.count rows of about o.height px, o.tag is the element used for the empty space ('div' or 'tr').
   */
  function RowWindow(o) {
    this.o = o;
    this.height = o.height;
    this.rows = new Map();
    this.above = this.space();
    this.below = this.space();
    o.box.appendChild(this.above);
    o.box.appendChild(this.below);
    var self = this;
    this.onScroll = function () { self.update(); };
    o.scroller.addEventListener('scroll', this.onScroll, { passive: true });
    if (o.scrollTo) { this.below.style.height = o.count * o.height + 'px'; o.scroller.scrollTop = o.scrollTo; } // a list drawn again stays where it was
    this.watch = new ResizeObserver(this.onScroll); // also when a hidden list is shown
    this.watch.observe(o.scroller);
    this.update();
  }

  RowWindow.prototype.space = function () {
    var el = document.createElement(this.o.tag || 'div');
    el.setAttribute('aria-hidden', 'true');
    el.className = 'row-space';
    return el;
  };

  /** The rows a list this long needs now: everything visible and about a screen more on both sides. */
  RowWindow.prototype.range = function () {
    var view = this.o.scroller.clientHeight;
    if (!view) return { from: 0, to: Math.min(this.o.count, 16) };
    var top = this.o.scroller.getBoundingClientRect().top - this.above.getBoundingClientRect().top;
    var more = Math.max(400, view * 0.8);
    var from = Math.floor((top - more) / this.height), to = Math.ceil((top + view + more) / this.height);
    from = Math.max(0, Math.min(this.o.count - 1, from));
    return { from: from, to: Math.max(from, Math.min(this.o.count, to)) };
  };

  RowWindow.prototype.update = function () {
    if (!this.o.box.isConnected && this.shown) { this.stop(); return; }
    var want = this.range();
    if (this.shown && want.from >= this.shown.from && want.to <= this.shown.to && want.to - want.from > (this.shown.to - this.shown.from) * 0.6) return;
    if (this.keepAll && this.shown) want = { from: Math.min(want.from, this.shown.from), to: Math.max(want.to, this.shown.to) };
    this.show(want);
    if (this.measure()) { want = this.range(); if (!this.keepAll) this.show(want); }
  };

  RowWindow.prototype.show = function (want) {
    var rows = this.rows, box = this.o.box, i;
    rows.forEach(function (el, at) { if (at < want.from || at >= want.to) { el.remove(); rows.delete(at); } });
    var next = this.below;
    for (i = want.to - 1; i >= want.from; i--) {
      var el = rows.get(i);
      if (!el) { el = this.o.make(i); rows.set(i, el); box.insertBefore(el, next); }
      next = el;
    }
    this.shown = want;
    this.above.style.height = want.from * this.height + 'px';
    this.below.style.height = (this.o.count - want.to) * this.height + 'px';
  };

  /** The real height of a row, once there are two to compare. True if it was not the expected one. */
  RowWindow.prototype.measure = function () {
    if (!this.shown || this.shown.to - this.shown.from < 2) return false;
    var a = this.rows.get(this.shown.from), b = this.rows.get(this.shown.to - 1);
    var real = (b.getBoundingClientRect().top - a.getBoundingClientRect().top) / (this.shown.to - 1 - this.shown.from);
    if (!(real > 8) || Math.abs(real - this.height) < 0.2) return false;
    this.height = real;
    return true;
  };

  /** Where row i starts, seen from the top of the visible part. */
  RowWindow.prototype.topOf = function (i) {
    return this.above.getBoundingClientRect().top - this.o.scroller.getBoundingClientRect().top + i * this.height;
  };

  /** The same list with more rows at its end. */
  RowWindow.prototype.grow = function (count) {
    this.o.count = count;
    this.below.style.height = Math.max(0, count - this.shown.to) * this.height + 'px';
    this.show(this.range());
  };

  RowWindow.prototype.stop = function () {
    this.o.scroller.removeEventListener('scroll', this.onScroll);
    this.watch.disconnect();
  };

  window.RowWindow = RowWindow;
})();
