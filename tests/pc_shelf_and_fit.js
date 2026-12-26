// B1E6: a home shelf makes a queue of songs only, lengths come later, songs that fit a shared playlist.
// Run with tools/prism-loop/pc-dev.ps1 and tools/cdp.js (temporary data only).
(async () => {
  const wait = ms => new Promise(r => setTimeout(r, ms)), out = { bad: [] }, Y = window.YouTubeMusic, U = window.Unified;
  const same = (what, a, b) => { if (JSON.stringify(a) !== JSON.stringify(b)) out.bad.push(what + ': ' + JSON.stringify(a) + ' / ' + JSON.stringify(b)); };
  // a playlist row whose menu could play a song is a playlist; a song row is a song
  const col = (text, nav) => ({ musicResponsiveListItemFlexColumnRenderer: { text: { runs: [{ text, navigationEndpoint: nav }] } } });
  const menu = { items: [{ navigationEndpoint: { watchEndpoint: { videoId: 'aaaaaaaaaaa' } } }] };
  same('mix', Y.parseRow({ flexColumns: [col('My mix')], menu, navigationEndpoint: { browseEndpoint: { browseId: 'VLRDTMAK' } } }).kind, 'playlist');
  same('song', Y.parseRow({ flexColumns: [col('Song', { watchEndpoint: { videoId: 'aaaaaaaaaaa' } })], menu }).kind, 'track');
  const panel = (videoId, len) => ({ playlistPanelVideoRenderer: { videoId, title: { runs: [{ text: 'T' }] }, longBylineText: { runs: [{ text: 'A • B • 2024' }] }, lengthText: len && { runs: [{ text: len }] } } });
  const answer = { queueDatas: [{ content: panel('aaaaaaaaaaa', '4:25') }, { content: panel('bbbbbbbbbbb') }] };
  same('lengths', Y.readLengths(answer), { aaaaaaaaaaa: 265000 });
  const mix = Y.readRadio(answer);
  same('radio', [mix.length, mix[0].artist, mix[0].album, mix[0].duration], [2, 'A', 'B', 265000]);
  // rules of the suggestions, on this PC's own songs
  const all = window.LocalMusic.tracks, list = all.slice(0, 5), t0 = performance.now();
  const fit = window.LocalMusic.fitting(all.length > 40 ? all.slice(0, 400) : list, 30);
  out.library = all.length; out.fitMs = Math.round(performance.now() - t0); out.fit = fit.length;
  const pl = U.create('B1E6 check', ''), id = (pl && pl.id) || pl;
  try {
    U.addTracks(id, list, true);
    window.App.pushView('unified', { id }); await wait(1200);
    const box = document.querySelector('.dt-suggest');
    if (!box) { out.bad.push('no suggestions box'); return out; }
    out.shown = box.classList.contains('is-hidden') ? 0 : box.querySelectorAll('.t-row').length;
    if (out.shown) {
      const title = box.querySelector('.t-title').textContent, n = U.get(id).tracks.length;
      box.querySelector('.t-more-btn').click(); await wait(500);
      same('added', [U.get(id).tracks.length, U.get(id).tracks[n].title], [n + 1, title]);
      same('in the list', document.querySelectorAll('.dt-page > .dt-list .t-row').length, n + 1);
      box.querySelector('.dt-suggest-head button').click(); await wait(500);
      out.after = box.querySelectorAll('.t-row').length;
      box.scrollIntoView({ block: 'center' }); await wait(300);
    }
    if (window.__keep) return out;
  } finally { if (!window.__keep) { (U.remove || U.delete || U.deletePlaylist)(id); window.App.popView(); } }
  return out;
})()
