// Forgetting plays, a sleep time of one's own (9.5 B1E7). Only with temporary data: it replaces the play history.
(async () => {
  const bad = [], wait = (ms) => new Promise((r) => setTimeout(r, ms));
  const check = (ok, what) => { if (!ok) bad.push(what); };
  const rows = () => [...document.querySelectorAll('.history-page .t-row')].map((r) => r.querySelector('.t-title').textContent);
  const now = Date.now(), play = (id, ago) => ({ ts: now - ago, id, source: 'spotify', title: 'Song ' + id, artist: 'A' + id, duration: 200000 });
  const old = window.Recap.events.slice();
  const put = (list) => window.Recap.events.splice(0, Infinity, ...list);
  put([play('a', 9000), play('b', 8000), play('a', 7000), play('a', 86400000 * 2)]);
  window.App.navigate('history'); await wait(400);
  check(rows().join() === 'Song a,Song b,Song a,Song a', 'rows ' + rows());
  const menu = async (n, label) => {
    document.querySelectorAll('.history-page .t-more-btn')[n].click(); await wait(450);
    const item = [...document.querySelectorAll('.gm-item')].find((b) => b.textContent.includes(L(label)));
    check(item, 'no menu entry ' + label);
    if (item) item.click();
    await wait(450);
  };
  await menu(0, '재생 기록에서 지우기');
  check(rows().length === 3 && window.Recap.events.length === 3, 'one play ' + rows());
  [...document.querySelectorAll('.toast-action')].pop().click(); await wait(300);
  check(rows().length === 4, 'undo one ' + rows());
  await menu(0, '이 곡의 기록 모두 지우기');
  check(rows().join() === 'Song b', 'whole song ' + rows());
  const stored = JSON.parse(await window.Bridge.invoke('store.read', { name: 'recap_history', fallback: '[]' }));
  check(stored.length === 1, 'stored ' + stored.length);
  [...document.querySelectorAll('.toast-action')].pop().click(); await wait(300);
  check(window.Recap.events.map((e) => e.id).join() === 'a,a,b,a', 'order ' + window.Recap.events.map((e) => e.id));
  // the song's menu elsewhere does not offer it
  await menu(1, '취침 타이머');
  const own = document.querySelector('.sleep-own');
  check(own, 'no own time');
  if (own) {
    const [h, m] = own.querySelectorAll('input');
    h.value = '2'; m.value = '15';
    if (window.__keepOpen) return { bad };
    own.querySelector('button').click(); await wait(400);
    check(window.Bridge.prefs.sleepCustom === 135, 'kept ' + window.Bridge.prefs.sleepCustom);
    check(document.querySelector('#toast-host').textContent.includes('135'), 'toast');
  }
  put(old);
  return { bad };
})();
