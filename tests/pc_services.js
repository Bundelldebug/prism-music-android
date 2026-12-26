// Spotify and TIDAL calls with made-up answers (9.5 B1E7): pages, renewals, the volume of other devices, signing out.
(async () => {
  const bad = [], check = (ok, what) => { if (!ok) bad.push(what); }, wait = (ms) => new Promise((r) => setTimeout(r, ms));
  const real = window.Bridge.invoke, calls = [];
  let refuse = 0;
  const clientId = window.Bridge.prefs.spotifyClientId;
  const song = (n) => ({ type: 'tracks', id: String(n), attributes: { title: 'T' + n, duration: 'PT3M' }, relationships: {} });
  const refs = (from, n) => Array.from({ length: n }, (_, i) => ({ type: 'tracks', id: String(from + i) }));
  const spTrack = (n) => ({ track: { id: 's' + n, name: 'S' + n, artists: [], album: { id: 'a', name: 'A', images: [] }, duration_ms: 1 } });
  window.Bridge.invoke = function (method, args) {
    const answer = (o) => Promise.resolve({ status: 200, body: JSON.stringify(o) });
    if (method === 'tidal.api') {
      calls.push(args.path);
      if (args.path.startsWith('/playlists/p1?')) return answer({ data: { type: 'playlists', id: 'p1', attributes: { name: 'P' }, relationships: { items: { data: refs(1, 20), links: { next: '/playlists/p1/relationships/items?page%5Bcursor%5D=x' } } } }, included: refs(1, 20).map((r) => song(+r.id)) });
      if (args.path.includes('cursor%5D=x')) return answer({ data: refs(21, 20), included: refs(21, 20).map((r) => song(+r.id)), links: { next: '/playlists/p1/relationships/items?page%5Bcursor%5D=y&include=items' } });
      if (args.path.includes('cursor%5D=y')) return answer({ data: refs(41, 3), included: refs(41, 3).map((r) => song(+r.id)), links: {} });
      return answer({ data: [] });
    }
    if (method === 'spotify.api') {
      calls.push(args.method + ' ' + args.path);
      if (args.path === '/me/player/devices' && refuse-- > 0) return Promise.resolve({ status: 401, body: '{}' });
      if (args.path === '/me/player/devices') return answer({ devices: [{ id: 'd' }] });
      if (args.path === '/playlists/big') return answer({ id: 'big', name: 'Big', images: [], items: { total: 3, items: [spTrack(1), spTrack(2)], next: 'https://api.spotify.com/v1/playlists/big/items?offset=2&limit=2' } });
      if (args.path.startsWith('/playlists/big/items?')) return answer({ items: [spTrack(3)], next: null });
      return answer({});
    }
    if (method === 'vault.get') return Promise.resolve(/exp$/.test(args.key) ? String(Date.now() + 3600000) : 'made-up');
    if (method === 'auth.reset') return Promise.resolve(true);
    if (method === 'sys.openExternal') { calls.push(args.url); return Promise.resolve(true); }
    if (method.startsWith('spotify.sdk') || method.startsWith('tidal.')) return Promise.resolve(true);
    if (method === 'spotify.tokenReq') return answer({ access_token: 'x', refresh_token: 'y', expires_in: 3600 });
    if (method === 'vault.set' || method === 'spotify.sdkStop' || method === 'spotify.sdkCmd') { calls.push(method + ' ' + (args && args.cmd || '')); return Promise.resolve(true); }
    return real.apply(this, arguments);
  };
  try {
    if (window.Tidal.isConnected() || window.Spotify.isConnected()) return { bad: ['signed in, not checked'] };
    await window.Tidal.init();
    const early = [];
    const list = await window.Tidal.getPlaylist('p1', (p) => early.push(p.tracks.length));
    check(early.join() === '20', 'first songs shown early ' + early);
    check(list.tracks.length === 43 && list.tracks[42].title === 'T43', 'tidal pages ' + list.tracks.length);
    // the last TIDAL home is there at once and goes away with the account
    const album = (n) => ({ kind: 'album', id: 'tidal:a' + n, rawId: 'a' + n, source: 'tidal', title: 'Kept ' + n, artist: 'K', art: '' });
    localStorage.setItem('prism_tidal_home', JSON.stringify({ albums: [album(1), album(2)], playlists: [], tracks: [], artists: [], recommendedAlbums: [album(3)], recommendedPlaylists: [], recommendedTracks: [] }));
    const source = window.Bridge.prefs.source, box = document.createElement('div'); document.getElementById('stage').prepend(box);
    window.Bridge.prefs.source = 'tidal'; window.Pages.renderHome(box);
    check(/Kept 3/.test(box.textContent), 'kept home not shown at once');
    await wait(400); window.Bridge.prefs.source = source; box.remove();
    // sign in with made-up answers
    await window.Spotify.startLogin('test');
    window.Bridge.emit('auth.callback', { code: 'c', state: new URL(calls.find((c) => c.includes('authorize'))).searchParams.get('state') });
    await wait(500);
    check(window.Spotify.isConnected(), 'not signed in');
    refuse = 1;
    check((await window.Spotify.getDevices()).length === 1, 'no renewal after 401');
    calls.length = 0;
    check((await window.Spotify.getPlaylist('big')).tracks.length === 3, 'playlist pages');
    await window.Spotify.addTracksToPlaylist('big', ['spotify:track:z']);
    calls.length = 0;
    await window.Spotify.getPlaylist('big');
    check(calls.some((c) => c.includes('offset=2')), 'old second page after adding ' + calls);
    calls.length = 0;
    window.Spotify.setVolume(0.4); await wait(300);
    check(!calls.some((c) => c.includes('volume')), 'volume of another device ' + calls);
    window.Spotify.activeDeviceId = 'speaker';
    for (let i = 0; i < 9; i++) window.Spotify.setVolume(i / 10);
    await wait(500);
    check(calls.filter((c) => c.includes('volume')).join() === 'PUT /me/player/volume?volume_percent=80&device_id=speaker', 'speaker volume ' + calls);
    localStorage.setItem('prism_sp_home', '{"v":1}');
    await window.Spotify.logout();
    check(!localStorage.getItem('prism_sp_home') && localStorage.getItem('prism_sp_loc_ver'), 'kept after signing out');
    localStorage.setItem('prism_tidal_home', '{}');
    await window.Tidal.logout();
    check(!localStorage.getItem('prism_tidal_home'), 'TIDAL home kept after signing out');
  } finally { window.Bridge.invoke = real; window.Bridge.prefs.spotifyClientId = clientId; window.Bridge.savePrefs(); }
  return { bad };
})();
