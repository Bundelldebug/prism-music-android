// B1E8: long lists only keep the rows around the visible part. Checks that everything still points at the right song.
// Run in a test copy of the app (made-up songs, nothing is saved): node ../tools/cdp.js <port> tests/pc_long_lists.js
(async () => {
  const wait = ms => new Promise(r => setTimeout(r, ms)), bad = [], is = (n, a, b) => { if (a !== b) bad.push(n + ': ' + a + ' ≠ ' + b); };
  const song = i => ({ id: 'local:long' + i, source: 'local', title: 'Song ' + String(i).padStart(4, '0'), artist: 'Singer ' + i % 7, album: 'A', duration: 100000 + i });
  const all = Array.from({ length: 1500 }, (_, i) => song(i)), stage = document.getElementById('stage');
  const host = document.createElement('div'); stage.prepend(host);
  const queued = window.Player.playQueue; let call = null; window.Player.playQueue = (list, i) => { call = { n: list.length, title: list[i].title }; };
  const rows = () => [...host.querySelectorAll('.dt-list .t-row')], title = r => r.querySelector('.t-title').textContent;
  const atTop = () => { const y = stage.getBoundingClientRect().top + 200; return rows().find(r => r.getBoundingClientRect().bottom > y); };
  const page = window.Detail.open(host, { title: 'long', source: 'local', id: 'qa-long', kind: 'QA' });
  const grown = async (n, done) => { page.setTracks(all.slice(0, n), done); await wait(250); };
  await grown(50); is('first page', rows().length, 50);
  const width = rows()[0].getBoundingClientRect().width;
  const early = rows()[3];
  await grown(150); early.click(); is('early row plays the longer list', call.n, 150); is('early row', call.title, 'Song 0003');
  stage.scrollTop = 1500; await wait(120); const seen = title(atTop());
  await grown(900); is('stays in place', title(atTop()), seen); if (rows().length > 120) bad.push('rows ' + rows().length);
  is('same width', rows()[0].getBoundingClientRect().width, width);
  await grown(1500, true);
  stage.scrollTop = stage.scrollHeight; await wait(150); is('last row', title(rows().at(-1)), 'Song 1499');
  stage.scrollTop = 40000; await wait(150);
  const list = rows().map(title), start = +list[0].slice(5); list.forEach((t, i) => is('order', t, 'Song ' + String(start + i).padStart(4, '0')));
  const mid = atTop(); mid.click(); is('click', call.title, title(mid)); is('click list', call.n, 1500);
  page.startPicking(); mid.click(); is('picked one', page.picked.size, 1); is('mark', mid.classList.contains('is-picked'), true);
  stage.scrollTop = 60000; await wait(150); const far = atTop();
  far.dispatchEvent(new MouseEvent('click', { bubbles: true, cancelable: true, shiftKey: true }));
  is('picked a run', page.picked.size, +title(far).slice(5) - +title(mid).slice(5) + 1);
  stage.scrollTop = 50000; await wait(150); is('marks on new rows', rows().every(r => r.classList.contains('is-picked')), true);
  page.pickAll(); is('all', page.picked.size, 1500); page.endPicking(); is('no marks', host.querySelectorAll('.is-picked').length, 0);
  page.reversed = true; page.arrange(); await wait(200); stage.scrollTop = 0; await wait(150); is('reversed', title(rows()[0]), 'Song 1499'); page.reversed = false;
  page.filter = 'Song 012'; page.arrange(); await wait(200); is('search', rows().length, 12); is('search first', title(rows()[0]), 'Song 0012'); is('no leftovers', host.querySelectorAll('.row-space').length, 0);
  page.filter = ''; page.arrange(); await wait(200); is('back', title(rows()[0]), 'Song 0000');
  window.Player.playQueue = queued; host.remove(); stage.scrollTop = 0;
  return { bad };
})()
