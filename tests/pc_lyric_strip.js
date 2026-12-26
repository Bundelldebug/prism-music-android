// The one-line lyrics say "loading" only until the sources have answered. Run with tools/prism-loop/pc-dev.ps1 and tools/cdp.js.
(async () => {
  const wait = ms => new Promise(r => setTimeout(r, ms)), L = window.L, Ly = window.Lyrics, out = { bad: [] };
  const real = [Ly.fetch, Ly.cachedNow], songs = window.LocalMusic.tracks.slice(0, 3);
  const answers = [['none', () => Promise.resolve(null), L('가사가 없는 곡입니다.')], ['error', () => Promise.reject(new Error('net')), L('가사가 없는 곡입니다.')], ['waiting', () => new Promise(() => {}), L('로딩중...')]];
  Ly.cachedNow = () => null;
  for (let i = 0; i < answers.length; i++) {
    Ly.fetch = answers[i][1];
    window.Player.playQueue(songs, i, 'test'); await wait(500);
    window.Player.openNowPlaying('queue'); await wait(900);
    const text = document.querySelector('#np-lyr-strip .np-lyr-line').textContent.trim();
    if (text !== answers[i][2]) out.bad.push(answers[i][0] + ': ' + text);
  }
  [Ly.fetch, Ly.cachedNow] = real;
  return out;
})()
