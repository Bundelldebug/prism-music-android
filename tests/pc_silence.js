// Silence around songs (B1E5), and what the quality badge says (the words of B1E4, back since B1E9). Needs quieta/b/c.wav in window.__quietDir.
(async () => {
  const wait = ms => new Promise(r => setTimeout(r, ms)), P = window.Player, L = window.LocalMusic, out = { bad: [], log: [] };
  const near = (what, got, want, by) => { out.log.push(what + ' ' + got); if (!(Math.abs(got - want) <= by)) out.bad.push(what + ': ' + got + ' instead of ' + want); };
  const same = (what, a, b) => { if (JSON.stringify(a) !== JSON.stringify(b)) out.bad.push(what + ': ' + JSON.stringify(a) + ' / ' + JSON.stringify(b)); };
  same('rule', [L.quietBounds(180000, 2000, 170000), L.quietBounds(180000, 500, 179800), L.quietBounds(12000, 4000, 9000)],
    [{ start: 1920, end: 170250 }, { start: 0, end: 0 }, { start: 0, end: 0 }]);
  const dsp0 = window.Bridge.prefs.dsp; window.Bridge.prefs.dsp = { enabled: true };
  const b = t => { const r = window.DSP.evaluateHiRes(t, null); return [r.label, r.spec, r.grade]; };
  same('opus', b({ source: 'ytm' }), ['HI-RES+', 'OPUS · 24bit / 48kHz', 'lossy']);
  same('mp3', b({ source: 'local', codec: 'MP3', bits: 16, sampleRate: 44100, bitrate: 320 }), ['HI-RES ASSIST', 'MP3 · 320kbps · 16bit / 44.1kHz', 'lossy']);
  same('cd', b({ source: 'local', codec: 'FLAC', lossless: true, bits: 16, sampleRate: 44100 }), ['LOSSLESS', 'FLAC · 16bit / 44.1kHz', 'lossless']);
  same('hires', b({ source: 'local', codec: 'FLAC', lossless: true, bits: 24, sampleRate: 96000 }), ['HI-RES ULTRA', 'FLAC · 24bit / 96kHz', 'hires']);
  window.Bridge.prefs.dsp = dsp0;
  const p = window.Bridge.prefs, kept = [p.skipSilence, p.gapless, p.crossfade, p.shuffle, p.repeat, p.volume, p.autoplay];
  const raw = await window.Bridge.invoke('lib.scan', { folders: [window.__quietDir], rescan: true });
  const list = raw.tracks || raw, songs = ['quieta', 'quietb', 'quietc'].map(n => L.normalizeTrack(list.find(t => (t.path || '').includes(n))));
  p.shuffle = false; p.repeat = 0; p.volume = 0; p.autoplay = false; L.setVolume(0);
  const watch = async (until, ms) => { const t0 = performance.now(); while (performance.now() - t0 < ms) { if (until()) return performance.now() - t0; await wait(20); } return -1; };
  const run = async (gapless, fade, repeat) => {
    p.skipSilence = true; p.gapless = gapless; p.crossfade = fade; p.repeat = repeat || 0;
    const tag = gapless + '/' + fade + '/' + (repeat || 0) + ' ';
    P.playQueue(songs, 0, 'test');
    await watch(() => P.currentTrack.id === songs[0].id && P.posMs > 1500, 4000);
    near(tag + 'starts at', P.posMs, 2100, 500);
    P.seek(12500); await wait(150);
    const took = await watch(() => repeat === 2 ? P.posMs < 5000 : P.currentTrack.id === songs[1].id, 7000);
    near(tag + 'ends after', took, 1600 - fade * 1000, 700);
    await wait(500);
    near(tag + 'next at', P.posMs, repeat === 2 ? 2400 : 1950 + fade * 100, 700);
  };
  await run(true, 0); await run(false, 0); await run(true, 1); await run(true, 0, 2);
  p.repeat = 0; p.gapless = true; p.crossfade = 0;
  P.playQueue([songs[0]], 0, 'test'); await wait(700); P.seek(13500); await wait(2200);
  same('stops at the end of the queue', P.isPlaying, false);
  P.togglePlay(); await wait(1200); near('plays again from', P.posMs, 3000, 900);
  p.skipSilence = false; P.playQueue(songs, 0, 'test'); await wait(900); near('off', P.posMs, 700, 700);
  P.pause && P.pause();
  [p.skipSilence, p.gapless, p.crossfade, p.shuffle, p.repeat, p.volume, p.autoplay] = kept;
  return out;
})()
