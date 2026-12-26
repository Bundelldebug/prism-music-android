// B1F1: all releases of a Spotify artist, not only the first ten of each kind (answers are made up here).
(async () => {
  const wait = ms => new Promise(r => setTimeout(r, ms)), out = { bad: [] }, asked = [];
  const same = (what, a, b) => { if (JSON.stringify(a) !== JSON.stringify(b)) out.bad.push(what + ': ' + JSON.stringify(a) + ' / ' + JSON.stringify(b)); };
  const real = window.Bridge.invoke, clientId = window.Bridge.prefs.spotifyClientId;
  const totals = { album: 23, single: 47, compilation: 3, appears_on: 120 };
  const answer = (o, status) => Promise.resolve({ status: status || 200, body: JSON.stringify(o), retryAfter: 1 });
  let cut = 2, state = '';
  window.Bridge.invoke = (method, args) => {
    if (method === 'spotify.tokenReq') return answer({ access_token: 'x', refresh_token: 'y', expires_in: 3600 });
    if (method === 'vault.set') return Promise.resolve(true);
    const login = /[?&]state=([^&]+)/.exec(JSON.stringify(args || {}));
    if (login && /authorize/.test(JSON.stringify(args))) { state = decodeURIComponent(login[1].replace(/["}].*/, '')); return Promise.resolve(true); }
    if (method.startsWith('spotify.sdk')) return Promise.resolve(true);
    if (method !== 'spotify.api') return real(method, args);
    const m = args.path.match(/^\/artists\/many\/albums\?include_groups=(\w+)&limit=10(?:&offset=(\d+))?$/);
    if (args.path === '/artists/many') return answer({ id: 'many', name: 'Many', images: [] });
    if (!m) return answer({ items: [], tracks: { items: [] } });
    const group = m[1], off = Number(m[2] || 0), items = [];
    if (group === 'single' && off === 20 && cut-- > 0) return answer({}, 429);   // a pause halfway
    asked.push(group + off);
    for (let i = off; i < Math.min(totals[group], off + 10); i++) {
      const n = group === 'album' && i === 3 ? 2 : i;   // one album twice, for two regions
      items.push({ id: group + i, name: group === 'single' && !i ? 'album 0' : group + ' ' + n, release_date: (2099 - n) + '-01-01', total_tracks: group === 'single' ? 1 : 9, artists: [{ id: 'many', name: 'Many' }], images: [] });
    }
    return answer({ items, total: totals[group] });
  };
  try {
    if (window.Spotify.isConnected()) return { bad: ['signed in, not checked'] };
    await window.Spotify.startLogin('test');
    window.Bridge.emit('auth.callback', { code: 'c', state });
    await wait(500);
    window.App.pushView('artist', { source: 'spotify', rawId: 'many', name: 'Many' });
    for (let i = 0; i < 100 && !asked.includes('appears_on40'); i++) await wait(200);
    await wait(500);
    const shelves = Array.from(document.querySelectorAll('.sec-block')).filter(s => s.offsetParent && s.querySelector('.card-rail .m-card'));
    same('shelves', shelves.map(s => s.querySelector('.sec-title').textContent + ' ' + s.querySelectorAll('.m-card').length),
      ['앨범 22', '싱글 및 EP 47', '컴필레이션 3', '참여 앨범 50'].map(t => t.replace(/^(.*) (\d+)$/, (_, n, c) => window.L(n) + ' ' + c)));
    same('stops at 50', asked.includes('appears_on50'), false);
    same('arrows', shelves[1] && shelves[1].querySelector('.sec-tools').classList.contains('is-hidden'), false);
    out.shot = await new Promise(r => setTimeout(() => r(shelves.length), 50));
    window.App.pushView('home', {}); await window.Spotify.logout();
  } finally { window.Bridge.invoke = real; window.Bridge.prefs.spotifyClientId = clientId; window.Bridge.savePrefs(); }
  return out;
})()
