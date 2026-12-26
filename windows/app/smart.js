/* ==========================================================================
   Prism PC Smart Playlists (smart.js) — B1B4
   Playlists of the music on this PC that fill themselves from rules (artist,
   album, title, when added, play count, last played, length). Play counts come
   from the recap history. Four are built in; the user's own are stored as
   'smart_playlists'. Same rules and built-ins as the Android app.
   ========================================================================== */
(function () {
  'use strict';

  var DAY = 86400000;
  var own = [];

  var FIELDS = [
    ['artist', L('아티스트')], ['album', L('앨범')], ['title', L('제목')], ['genre', L('장르')], ['year', L('연도')], ['added', L('추가한 날')],
    ['plays', L('재생 횟수')], ['played', L('마지막 재생')], ['length', L('길이')], ['quality', L('음질')], ['folder', L('폴더')]
  ];
  var SORTS = [
    ['plays', L('많이 들은 순')], ['recent', L('최근 들은 순')], ['oldest', L('오래 안 들은 순')], ['added', L('최근 추가 순')],
    ['title', L('제목 순')], ['artist', L('아티스트 순')], ['album', L('앨범 순')],
    ['longest', L('긴 곡부터')], ['shortest', L('짧은 곡부터')], ['random', L('무작위 (매일 바뀜)')]
  ];
  var LIMITS = [0, 25, 50, 100, 250];

  function builtins() {
    return [
      { id: 'top', name: L('많이 들은 곡'), builtin: true, all: true, sort: 'plays', limit: 50, icon: 'heart',
        rules: [{ f: 'plays', o: 'gte', v: '3' }, { f: 'played', o: 'within', v: '60' }] },
      { id: 'new', name: L('최근 추가한 곡'), builtin: true, all: true, sort: 'added', limit: 100, icon: 'clock',
        rules: [{ f: 'added', o: 'within', v: '30' }] },
      { id: 'forgotten', name: L('한동안 안 들은 곡'), builtin: true, all: true, sort: 'plays', limit: 50, icon: 'recap',
        rules: [{ f: 'plays', o: 'gte', v: '3' }, { f: 'played', o: 'before', v: '60' }] },
      { id: 'unplayed', name: L('아직 안 들은 곡'), builtin: true, all: true, sort: 'random', limit: 100, icon: 'sparkle',
        rules: [{ f: 'played', o: 'never', v: '' }] }
    ];
  }

  function load() {
    return window.Bridge.invoke('store.read', { name: 'smart_playlists', fallback: '[]' }).then(function (raw) {
      try { var l = JSON.parse(raw || '[]'); own = Array.isArray(l) ? l : []; } catch (_) { own = []; }
      return own;
    }).catch(function () { return own; });
  }

  function save() {
    window.Bridge.invoke('store.write', { name: 'smart_playlists', data: JSON.stringify(own) }).catch(function () {});
  }

  function all() { return builtins().concat(own); }
  function get(id) { return all().find(function (p) { return p.id === id; }) || null; }

  function put(p) {
    if (p.builtin) return p;
    if (!p.id) p.id = 'u' + Date.now().toString(36);
    var i = own.findIndex(function (x) { return x.id === p.id; });
    if (i >= 0) own[i] = p; else own.push(p);
    save();
    return p;
  }

  function remove(id) { own = own.filter(function (x) { return x.id !== id; }); save(); }

  /** Deletes a playlist from its page; the message can take it back (B1C8). */
  function removeWithUndo(p) {
    var at = own.indexOf(p);
    remove(p.id);
    window.App.popView();
    window.Bridge.toast('"' + p.name + L('" 플레이리스트를 삭제했어요'), 0, { label: L('되돌리기'), onClick: function () {
      if (get(p.id)) return;
      own.splice(Math.max(0, at), 0, p);
      save();
      window.App.renderAfterUndo();
    } });
  }

  // ------------------------------------------------------------------ evaluation
  /** id → {plays, last} from the recap history. */
  function stats() {
    var out = {};
    var list = (window.Recap && window.Recap.events) || [];
    list.forEach(function (e) {
      if (!e || !e.id) return;
      var s = out[e.id] || (out[e.id] = { plays: 0, last: 0 });
      s.plays++;
      if (e.ts > s.last) s.last = e.ts;
    });
    return out;
  }

  function num(v) { var n = parseInt(String(v || '').trim(), 10); return isFinite(n) && n > 0 ? n : 0; }

  function text(rule, value) {
    var v = String(value || '').toLowerCase().trim(), q = String(rule.v || '').toLowerCase().trim();
    if (!q) return true;
    if (rule.o === 'not_contains') return v.indexOf(q) < 0;
    if (rule.o === 'is') return v === q;
    return v.indexOf(q) >= 0;
  }

  function test(rule, t, st, now) {
    var plays = st ? st.plays : 0, last = st ? st.last : 0, n = num(rule.v);
    switch (rule.f) {
      case 'title': return text(rule, t.title);
      case 'artist': return text(rule, t.artist);
      case 'album': return text(rule, t.album);
      case 'added':
        if (!t.added) return false;
        return rule.o === 'before' ? now - t.added > n * DAY : now - t.added <= n * DAY;
      case 'genre': return text(rule, t.genre);
      case 'folder': return text(rule, t.folder);
      case 'year': return t.year > 0 && (rule.o === 'lte' ? t.year <= n : t.year >= n);
      case 'quality': return !!t.lossless === (rule.o !== 'lossy');
      case 'plays': return rule.o === 'lte' ? plays <= n : plays >= n;
      case 'played':
        if (rule.o === 'never') return plays === 0;
        if (!last) return rule.o === 'before' && plays > 0;
        return rule.o === 'before' ? now - last > n * DAY : now - last <= n * DAY;
      case 'length':
        var min = Math.floor(Number(t.duration || 0) / 60000);
        return rule.o === 'lte' ? min <= n : min >= n;
      default: return false;
    }
  }

  function matches(p, t, st, now) {
    if (!p.rules || !p.rules.length) return true;
    for (var i = 0; i < p.rules.length; i++) {
      var ok = test(p.rules[i], t, st[t.id], now);
      if (p.all !== false && !ok) return false;
      if (p.all === false && ok) return true;
    }
    return p.all !== false;
  }

  function seeded(seed) {
    var x = seed || 1;
    return function () { x = (x * 1103515245 + 12345) & 0x7fffffff; return x / 0x7fffffff; };
  }

  function hash(s) { var h = 0; for (var i = 0; i < s.length; i++) h = (h * 31 + s.charCodeAt(i)) | 0; return h; }

  function evaluate(p, library, st, now) {
    library = library || window.LocalMusic.tracks;
    st = st || stats();
    now = now || Date.now();
    var out = library.filter(function (t) { return matches(p, t, st, now); });
    var lastOf = function (t) { return st[t.id] ? st[t.id].last : 0; };
    var playsOf = function (t) { return st[t.id] ? st[t.id].plays : 0; };
    switch (p.sort) {
      case 'recent': out.sort(function (a, b) { return lastOf(b) - lastOf(a); }); break;
      case 'added': out.sort(function (a, b) { return (b.added || 0) - (a.added || 0); }); break;
      case 'title': out.sort(function (a, b) { return a.title.localeCompare(b.title); }); break;
      case 'artist': out.sort(function (a, b) { return a.artist.localeCompare(b.artist); }); break;
      case 'album': out.sort(function (a, b) {
        return a.album.localeCompare(b.album) || a.albumArtist.localeCompare(b.albumArtist) || window.LocalMusic.albumOrder(a, b);
      }); break;
      case 'oldest': out.sort(function (a, b) { return lastOf(a) - lastOf(b); }); break;
      case 'longest': out.sort(function (a, b) { return (b.duration || 0) - (a.duration || 0); }); break;
      case 'shortest': out.sort(function (a, b) { return (a.duration || 0) - (b.duration || 0); }); break;
      case 'random':
        var rnd = seeded(hash(String(p.id)) ^ Math.floor(now / DAY));
        for (var i = out.length - 1; i > 0; i--) { var j = Math.floor(rnd() * (i + 1)); var tmp = out[i]; out[i] = out[j]; out[j] = tmp; }
        break;
      default: out.sort(function (a, b) { return (playsOf(b) - playsOf(a)) || (lastOf(b) - lastOf(a)); });
    }
    return p.limit > 0 ? out.slice(0, p.limit) : out;
  }

  // ------------------------------------------------------------------ words
  function fieldName(f) { var x = FIELDS.find(function (a) { return a[0] === f; }); return x ? x[1] : f; }
  function sortName(s) { var x = SORTS.find(function (a) { return a[0] === s; }); return x ? x[1] : s; }
  function limitName(l) { return l > 0 ? Ln(l, L('곡')) : L('제한 없음'); }

  function ops(f) {
    if (f === 'added') return ['within', 'before'];
    if (f === 'quality') return ['lossless', 'lossy'];
    if (f === 'plays' || f === 'length' || f === 'year') return ['gte', 'lte'];
    if (f === 'played') return ['within', 'before', 'never'];
    return ['contains', 'not_contains', 'is'];
  }

  function defaultValue(f) { return f === 'added' || f === 'played' ? '30' : f === 'plays' ? '3' : f === 'length' ? '4' : f === 'year' ? '2020' : ''; }
  function isText(f) { return /^(title|artist|album|genre|folder)$/.test(f); }

  function opName(r) {
    var n = num(r.v);
    switch (r.f) {
      case 'added': return r.o === 'before' ? n + L('일보다 전') : L('최근 ') + n + L('일 안');
      case 'plays': return r.o === 'lte' ? n + L('번 이하') : n + L('번 이상');
      case 'year': return r.o === 'lte' ? n + L('년 이전') : n + L('년 이후');
      case 'quality': return r.o === 'lossy' ? L('손실 압축') : L('무손실');
      case 'length': return r.o === 'lte' ? n + L('분 이하') : n + L('분 이상');
      case 'played': return r.o === 'never' ? L('한 번도 안 들음') : r.o === 'before' ? n + L('일 넘게 안 들음') : L('최근 ') + n + L('일 안');
      default: return r.o === 'not_contains' ? L('포함 안 함') : r.o === 'is' ? L('일치') : L('포함');
    }
  }

  function describe(r) { return fieldName(r.f) + ' · ' + opName(r) + (isText(r.f) ? ' · ' + (r.v || '…') : ''); }

  function describeAll(p) {
    return (p.rules || []).map(describe).join(p.all === false ? ' / ' : ' · ') + '\n' + sortName(p.sort) + ' · ' + limitName(p.limit || 0);
  }

  // ------------------------------------------------------------------ views
  function esc(s) { return String(s == null ? '' : s).replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;').replace(/"/g, '&quot;'); }

  /** The smart playlist as a card item for shelves (cover: its first song). */
  function cardItem(p, songs) {
    return { id: 'smart:' + p.id, kind: 'smart', title: p.name, name: p.name, art: songs[0] ? songs[0].art : '', count: songs.length };
  }

  function renderList(container) {
    container.innerHTML = '';
    var wrap = document.createElement('div');
    wrap.className = 'smart-page';
    var head = document.createElement('div');
    head.className = 'smart-head';
    head.innerHTML = L('<div class="smart-h1">스마트 플레이리스트</div>');
    var add = document.createElement('button');
    add.className = 'btn btn-primary';
    add.textContent = L('새 스마트 플레이리스트');
    add.onclick = function () { openEditor(null); };
    head.appendChild(add);
    wrap.appendChild(head);
    var st = stats(), now = Date.now();
    var grid = document.createElement('div');
    grid.className = 'smart-grid';
    all().forEach(function (p) {
      var songs = evaluate(p, null, st, now);
      var card = document.createElement('button');
      card.className = 'smart-card';
      card.innerHTML = '<div class="smart-art">' + (songs[0] && songs[0].art ? '<img src="' + esc(songs[0].art) + '" alt="">' : window.Icons.svg(p.icon || 'music')) + '</div>'
        + '<div class="smart-name">' + esc(p.name) + '</div>'
        + '<div class="smart-sub">' + Ln(songs.length, L('곡 · ')) + (p.builtin ? L('기본 제공') : L('규칙 ') + (p.rules || []).length + L('개')) + '</div>';
      window.Pages.attachCardMenu(card, cardItem(p, songs));
      card.onclick = function () { window.App.pushView('smart', { id: p.id, name: p.name }); };
      grid.appendChild(card);
    });
    wrap.appendChild(grid);
    container.appendChild(wrap);
  }

  function renderDetail(container, params) {
    var p = get(params.id);
    if (!p) { window.App.popView(); return; }
    var songs = evaluate(p);
    var page = window.Detail.open(container, {
      kind: L('스마트 플레이리스트'), title: p.name, sub: describeAll(p).replace('\n', ' — '), phIcon: p.icon || 'music',
      art: songs[0] && songs[0].art, ctxLabel: p.name,
      addIcon: p.builtin ? 'plus' : 'edit', addTitle: p.builtin ? L('내 것으로 복사') : L('규칙 편집'),
      onAdd: function () { openEditor(p.builtin ? copyOf(p) : p, container, params); },
      moreMenu: function () {
        var items = [];
        if (p.builtin) items.push({ icon: 'plus', label: L('내 것으로 복사'), onClick: function () { openEditor(copyOf(p), container, params); } });
        else items.push({ icon: 'edit', label: L('규칙 편집'), onClick: function () { openEditor(p, container, params); } });
        if (songs.length && window.Transfer) items.push({ icon: 'share', label: L('다른 서비스로 옮기기'), onClick: function () { window.Transfer.start(p.name, songs); } });
        if (songs.length) items.push({ icon: 'unified', label: L('공용 플레이리스트로 저장'), onClick: function () {
          var made = window.Unified.create(p.name, '');   // the songs of right now; it no longer changes with the rules
          window.Unified.addTracks(made.id, songs, true);
          window.App.pushView('unified', { id: made.id });
        } });
        if (!p.builtin) items.push({ icon: 'trash', label: L('삭제'), danger: true, onClick: function () { removeWithUndo(p); } });
        return items;
      }
    });
    page.setTracks(songs, true);
  }

  function copyOf(p) {
    var c = JSON.parse(JSON.stringify(p));
    delete c.builtin;
    c.id = '';
    return c;
  }

  /** Editing a smart playlist in a sheet: name, all/any, rules, order and size, with the live count. */
  function openEditor(src, container, params) {
    var d = src ? JSON.parse(JSON.stringify(src)) : { id: '', name: L('내 스마트 플레이리스트'), all: true, sort: 'plays', limit: 0, rules: [{ f: 'plays', o: 'gte', v: '3' }] };
    window.Glass.sheet(d.id ? L('규칙 편집') : L('새 스마트 플레이리스트'), function (body, close) {
      body.classList.add('smart-editor');
      function paint() {
        body.innerHTML = '';
        var name = document.createElement('input');
        name.className = 'field-input';
        name.value = d.name;
        name.oninput = function () { d.name = name.value; };
        body.appendChild(name);
        body.appendChild(selectRow(L('곡이 맞아야 하는 규칙'), [['all', L('모든 규칙')], ['any', L('하나 이상')]], d.all === false ? 'any' : 'all', function (v) { d.all = v === 'all'; paint(); }));
        d.rules.forEach(function (r, i) { body.appendChild(ruleRow(r, i)); });
        var addRule = document.createElement('button');
        addRule.className = 'btn btn-soft smart-add-rule';
        addRule.textContent = L('+ 규칙 추가');
        addRule.onclick = function () { d.rules.push({ f: 'artist', o: 'contains', v: '' }); paint(); };
        body.appendChild(addRule);
        body.appendChild(selectRow(L('정렬'), SORTS, d.sort, function (v) { d.sort = v; paint(); }));
        body.appendChild(selectRow(L('곡 수'), LIMITS.map(function (l) { return [String(l), limitName(l)]; }), String(d.limit || 0), function (v) { d.limit = Number(v); paint(); }));
        var count = document.createElement('div');
        count.className = 'smart-count';
        count.textContent = L('지금 ') + Ln(evaluate(d).length, L('곡이 맞아요'));
        body.appendChild(count);
        var row = document.createElement('div');
        row.className = 'smart-actions';
        var cancel = document.createElement('button'); cancel.className = 'btn btn-soft'; cancel.textContent = L('취소'); cancel.onclick = close;
        var ok = document.createElement('button'); ok.className = 'btn btn-primary'; ok.textContent = L('저장');
        ok.onclick = function () {
          if (!String(d.name || '').trim()) return;
          d.name = d.name.trim();
          var saved = put(d);
          close();
          if (src && src.id && container) renderDetail(container, params);
          else window.App.pushView('smart', { id: saved.id, name: saved.name });
        };
        row.appendChild(cancel); row.appendChild(ok);
        body.appendChild(row);
      }

      function ruleRow(r, i) {
        var line = document.createElement('div');
        line.className = 'smart-rule';
        line.appendChild(select(FIELDS, r.f, function (v) { r.f = v; r.o = ops(v)[0]; r.v = defaultValue(v); paint(); }));
        line.appendChild(select(ops(r.f).map(function (o) { return [o, opName({ f: r.f, o: o, v: r.v || defaultValue(r.f) })]; }), r.o, function (v) { r.o = v; paint(); }));
        if (r.o !== 'never' && r.f !== 'quality') {
          var val = document.createElement('input');
          val.className = 'field-input smart-val';
          val.value = r.v;
          if (!isText(r.f)) { val.type = 'number'; val.min = '0'; }
          val.onchange = function () { r.v = val.value.trim(); paint(); };
          line.appendChild(val);
        }
        var del = document.createElement('button');
        del.className = 'smart-del';
        del.title = L('이 규칙 삭제');
        del.innerHTML = window.Icons.svg('close');
        del.onclick = function () { d.rules.splice(i, 1); paint(); };
        line.appendChild(del);
        return line;
      }

      function select(options, value, onPick) {
        var s = document.createElement('select');
        s.className = 'field-input smart-select';
        options.forEach(function (o) { var op = document.createElement('option'); op.value = o[0]; op.textContent = o[1]; if (o[0] === value) op.selected = true; s.appendChild(op); });
        s.onchange = function () { onPick(s.value); };
        return s;
      }

      function selectRow(label, options, value, onPick) {
        var row = document.createElement('label');
        row.className = 'smart-row';
        var t = document.createElement('span'); t.textContent = label;
        row.appendChild(t);
        row.appendChild(select(options, value, onPick));
        return row;
      }

      paint();
    });
  }

  window.Smart = {
    load: load,
    all: all,
    get: get,
    put: put,
    remove: remove,
    stats: stats,
    evaluate: evaluate,
    cardItem: cardItem,
    renderList: renderList,
    renderDetail: renderDetail,
    openEditor: openEditor,
    describe: describe
  };
})();
