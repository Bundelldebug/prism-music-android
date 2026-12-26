/* B1D6: a few lines of the lyrics as a picture with the cover, to copy or save. */
(function () {
  'use strict';
  var MAX_LINES = 5, WIDTH = 1080, PAD = 88, COVER = 168;

  function clip(g, text, room) {
    if (g.measureText(text).width <= room) return text;
    while (text && g.measureText(text + '…').width > room) text = Array.from(text).slice(0, -1).join('');
    return text + '…';
  }

  /** Breaks at spaces; a word longer than the line, and Japanese, break anywhere. */
  function wrap(g, text, room) {
    var out = [], line = '';
    text.split(/(\s+)/).forEach(function (word) {
      if (g.measureText(line + word).width <= room) { line += word; return; }
      if (line.trim()) out.push(line.trim());
      line = word.trim() ? word : '';
      while (g.measureText(line).width > room) {
        var part = '', letters = Array.from(line);
        while (letters.length && g.measureText(part + letters[0]).width <= room) part += letters.shift();
        out.push(part);
        line = letters.join('');
      }
    });
    if (line.trim()) out.push(line.trim());
    return out;
  }

  function toneOf(image) {
    var hue = 262, sat = 40;
    try {
      var c = document.createElement('canvas');
      c.width = c.height = 4;
      var g = c.getContext('2d');
      g.drawImage(image, 0, 0, 4, 4);
      var px = g.getImageData(0, 0, 4, 4).data, best = -1;
      for (var i = 0; i < px.length; i += 4) {
        var r = px[i], gr = px[i + 1], b = px[i + 2], max = Math.max(r, gr, b), d = max - Math.min(r, gr, b), s = max ? d / max : 0;
        if (s <= best) continue;
        best = s;
        hue = !d ? 0 : max === r ? ((gr - b) / d + 6) % 6 * 60 : max === gr ? ((b - r) / d + 2) * 60 : ((r - gr) / d + 4) * 60;
        sat = Math.min(45, s * 60);
      }
    } catch (_) {}
    return 'hsl(' + Math.round(hue) + ',' + Math.round(sat) + '%,25%)';   // white stays readable on every hue
  }

  /** The picture: cover, title and artist above the lines, on one dark tone of the cover. */
  function render(track, image, words) {
    var c = document.createElement('canvas'), g = c.getContext('2d');
    var family = getComputedStyle(document.body).fontFamily, inner = WIDTH - PAD * 2, step = 84;
    var big = '800 62px ' + family;
    g.font = big;
    var lines = [];
    words.forEach(function (w) { lines = lines.concat(wrap(g, w, inner)); });
    var top = PAD + COVER + 72;
    c.width = WIDTH;
    c.height = Math.max(WIDTH, top + lines.length * step + 150 + PAD);
    g.fillStyle = image ? toneOf(image) : 'hsl(262,30%,25%)';
    g.fillRect(0, 0, c.width, c.height);
    g.save();
    g.beginPath();
    g.roundRect(PAD, PAD, COVER, COVER, 28);
    g.fillStyle = 'rgba(255,255,255,.15)';
    g.fill();
    if (image) {
      g.clip();
      var side = Math.min(image.naturalWidth, image.naturalHeight);
      g.drawImage(image, (image.naturalWidth - side) / 2, (image.naturalHeight - side) / 2, side, side, PAD, PAD, COVER, COVER);
    }
    g.restore();
    var x = PAD + COVER + 36, room = WIDTH - PAD - x;
    g.fillStyle = '#fff';
    g.font = '700 42px ' + family;
    g.fillText(clip(g, track.title || '', room), x, PAD + 76);
    g.fillStyle = 'rgba(255,255,255,.8)';
    g.font = '500 36px ' + family;
    g.fillText(clip(g, window.LocalMusic.knownArtist(track.artist), room), x, PAD + 128);
    g.fillStyle = '#fff';
    g.font = big;
    lines.forEach(function (line, i) { g.fillText(line, PAD, top + 58 + i * step); });
    g.fillStyle = 'rgba(255,255,255,.6)';
    g.font = '600 30px ' + family;
    g.fillText(document.title, PAD, c.height - PAD);
    return c;
  }

  function loadCover(url) {
    return new Promise(function (done) {
      if (!url) { done(null); return; }
      var image = new Image();
      image.crossOrigin = 'anonymous';   // a picture without permission would lock the canvas
      image.onload = function () { done(image); };
      image.onerror = function () { done(null); };
      image.src = url;
    });
  }

  /** `at`: the line object that starts chosen (default: the first one with words). */
  function open(track, at) {
    if (!track) return;
    window.Lyrics.fetch(track).then(function (data) {
      var lines = (data && !data.instrumental && data.lines || []).filter(function (l) { return !l.interlude && String(l.text || '').trim() && l.text.trim() !== '♪'; });
      if (!lines.length) { window.Bridge.toast(L('가사가 없는 곡입니다.')); return; }
      var first = at ? lines.findIndex(function (l) { return l.t === at.t && l.text === at.text; }) : 0;
      show(track, lines.map(function (l) { return l.text.trim(); }), Math.max(0, first));
    });
  }

  function show(track, lines, first) {
    var chosen = new Set([first]), cover = null, canvas = null;
    window.Glass.sheet(L('가사 이미지로 공유'), function (body, close) {
      var preview = document.createElement('div'), hint = document.createElement('div'), list = document.createElement('div'), bar = document.createElement('div');
      preview.className = 'lc-preview';
      hint.className = 'lc-hint';
      hint.textContent = L('이미지에 넣을 가사를 5줄까지 고르세요');
      list.className = 'lc-list';
      bar.className = 'lc-bar';
      var rows = lines.map(function (text, i) {
        var row = document.createElement('button');
        row.type = 'button';
        row.className = 'lc-line';
        row.textContent = text;
        row.onclick = function () {
          if (chosen.has(i)) { if (chosen.size > 1) chosen.delete(i); }
          else if (chosen.size < MAX_LINES) chosen.add(i);
          else { window.Bridge.toast(L('5줄까지만 고를 수 있어요')); return; }
          sync();
        };
        list.appendChild(row);
        return row;
      });
      function sync() {
        rows.forEach(function (row, i) { row.classList.toggle('is-on', chosen.has(i)); row.setAttribute('aria-pressed', String(chosen.has(i))); });
        canvas = render(track, cover, lines.filter(function (_, i) { return chosen.has(i); }));
        preview.innerHTML = '';
        preview.appendChild(canvas);
      }
      function button(label, primary, run) {
        var b = document.createElement('button');
        b.type = 'button';
        b.className = 'btn ' + (primary ? 'btn-primary' : 'btn-soft');
        b.textContent = label;
        b.onclick = run;
        bar.appendChild(b);
      }
      button(L('이미지 저장'), false, function () {
        var name = [window.LocalMusic.knownArtist(track.artist), track.title].filter(Boolean).join(' - ') || 'lyrics';
        window.Bridge.invoke('image.save', { name: name, data: canvas.toDataURL('image/png').split(',')[1] }).then(function (r) {
          if (r && r.ok) { window.Bridge.toast(L('이미지를 저장했어요')); close(); }
        }).catch(function () { window.Bridge.toast(L('이미지를 저장하지 못했어요')); });
      });
      button(L('이미지 복사'), true, function () {
        var picture = new Promise(function (done) { canvas.toBlob(done, 'image/png'); });
        navigator.clipboard.write([new ClipboardItem({ 'image/png': picture })])
          .then(function () { window.Bridge.toast(L('이미지를 복사했어요')); close(); })
          .catch(function () { window.Bridge.toast(L('복사하지 못했어요')); });
      });
      [preview, hint, list, bar].forEach(function (e) { body.appendChild(e); });
      sync();
      setTimeout(function () { list.scrollTop = Math.max(0, rows[first].offsetTop - list.offsetTop - 60); }, 0);
      loadCover(track.art).then(function (image) { if (image) { cover = image; sync(); } });
    });
  }

  window.LyricsCard = { open: open, render: render };
})();
