// B1E4: choosing several songs in the queue. Run with tools/prism-loop/pc-dev.ps1 and tools/cdp.js.
(async () => {
  const wait = ms => new Promise(r => setTimeout(r, ms)), P = window.Player, out = { bad: [] };
  const $ = id => document.getElementById(id);
  const same = (what, a, b) => { if (JSON.stringify(a) !== JSON.stringify(b)) out.bad.push(what + ': ' + JSON.stringify(a) + ' / ' + JSON.stringify(b)); };
  const songs = window.LocalMusic.tracks.slice(0, 7);
  window.Bridge.prefs.shuffle = false;
  P.playQueue(songs, 2, 'test'); await wait(700);
  P.openNowPlaying('queue'); await wait(900);
  const rows = () => [...document.querySelectorAll('#np-queue-panel .q-item')], titles = () => rows().map(r => r.querySelector('.q-title').textContent);
  const click = (i, shiftKey) => rows()[i].dispatchEvent(new MouseEvent('click', { bubbles: true, shiftKey }));
  const menu = async text => { document.querySelector('#np-q-pickbar [data-pick=more]').click(); await wait(500);
    const e = [...document.querySelectorAll('body *')].filter(x => !x.children.length && x.textContent.trim() === text && x.getBoundingClientRect().width).pop(); if (!e) { out.bad.push('no menu entry ' + text); return; } e.click(); await wait(700); };
  const t = titles(), marked = () => rows().map((r, i) => r.classList.contains('is-picked') ? i : -1).filter(i => i >= 0);
  $('np-q-pick').click(); await wait(200);
  click(2); same('playing song', marked(), []);
  click(0); click(4); click(6, true); same('shift', marked(), [0, 4, 5, 6]);
  click(5); same('toggle', marked(), [0, 4, 6]);
  out.count = $('np-q-pickbar').querySelector('span').textContent;
  same('still playing', rows().findIndex(r => r.classList.contains('is-current')), 2);
  if (window.__stopHere) return out;
  await menu(window.L('다음에 재생'));
  same('play next', titles(), [t[1], t[2], t[0], t[4], t[6], t[3], t[5]]);
  same('current', rows().findIndex(r => r.classList.contains('is-current')), 1);
  same('ended', [$('np-q-pickbar').classList.contains('is-hidden'), marked().length], [true, 0]);
  const b = titles();
  $('np-q-pick').click(); click(0); click(3); await menu(window.L('대기열에서 제거'));
  same('removed', titles(), b.filter((_, i) => i !== 0 && i !== 3));
  const undo = [...document.querySelectorAll('button')].filter(x => x.textContent.trim() === window.L('되돌리기')).pop();
  if (undo) undo.click(); else out.bad.push('no undo'); await wait(300);
  same('undo', titles(), b);
  $('np-q-pick').click(); document.querySelector('#np-q-pickbar [data-pick=all]').click(); same('all', marked(), [2, 3, 4, 5, 6]);
  $('np-bp-lyrics').click(); await wait(300); same('left the queue', $('np-q-pickbar').classList.contains('is-hidden'), true);
  same('singular', [Ln(1, window.L('곡')), Ln(2, window.L('곡'))], ['1' + window.L('곡').replace(/^( [a-z]+)s\b/, '$1'), '2' + window.L('곡')]);
  P.openNowPlaying('queue'); $('np-q-pick').click(); click(3); click(4); await wait(300);
  return out;
})()
