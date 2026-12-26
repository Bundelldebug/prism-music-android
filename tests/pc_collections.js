// Opens an album and a playlist of every service with made-up answers and checks that the songs stay on screen,
// and that an error shows only when nothing came. Run with tools/prism-loop/pc-dev.ps1 and tools/cdp.js.
(async () => {
  const wait = ms => new Promise(r => setTimeout(r, ms)), A = window.App, stage = document.getElementById('stage'), out = { bad: [], checked: 0 };
  const song = (src, i) => ({ id: src + ':t' + i, rawId: 't' + i, source: src, title: 'Track ' + i, artist: 'Someone', album: 'Made up', duration: 180000, art: '' });
  const list = src => ({ id: src + ':x1', rawId: 'x1', source: src, title: 'Made up', name: 'Made up', artist: 'Someone', art: '', tracks: [song(src, 1), song(src, 2)] });
  const services = { spotify: [window.Spotify, 'getAlbum', 'getPlaylist'], tidal: [window.Tidal, 'getAlbum', 'getPlaylist'], ytm: [window.YouTubeMusic, 'getAlbumOrPlaylist', 'getAlbumOrPlaylist'] };
  const answers = { songs: src => Promise.resolve(list(src)), nothing: () => Promise.resolve(null), broken: () => Promise.reject(new Error('net')) };
  for (const src of Object.keys(services)) for (const view of ['album', 'playlist']) for (const kind of Object.keys(answers)) {
    const svc = services[src][0], name = services[src][view === 'album' ? 1 : 2], real = svc[name];
    svc[name] = () => answers[kind](src);
    A.navigate('home'); await wait(150);
    A.pushView(view, { source: src, rawId: 'x1', id: 'x1', name: 'Made up' }); await wait(450);
    const rows = stage.querySelectorAll('.t-row[data-track-id^="' + src + '"]').length, error = !!stage.querySelector('.empty-title');
    const right = kind === 'songs' ? rows === 2 && !error : error;
    out.checked++;
    if (!right) out.bad.push([src, view, kind, 'rows ' + rows, 'error ' + error].join(' '));
    svc[name] = real;
  }
  A.setSource('local'); A.navigate('albums'); await wait(400);
  const card = stage.querySelector('.m-card');
  if (card) { card.click(); await wait(700); out.checked++; if (!stage.querySelector('.t-row') || stage.querySelector('.empty-title')) out.bad.push('local album'); }
  return out;
})()
