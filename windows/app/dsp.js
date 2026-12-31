/* ==========================================================================
   Prism PC Bit-Perfect Assist & 10-Band EQ Web Audio Engine (dsp.js)
   1:1 parity with Android BitPerfect.java, NpuAudio.java & Eq.java:
   - 5 Profiles: natural, studio, vocal, air, custom
   - 6 Independent Tuning Sliders: strength, air(8-20k), dyn, vocal, bass, space
   - Harmonics (off/studio/crystal/warm), Oversampling Filter (sharp/slow/min)
   - ReplayGain headroom, Crossfeed, Mono downmix, Channel Balance (-100..+100)
   - Soft Limiter (-0.8 dBFS) + Press-and-Hold A/B Bypass
   - 10-Band EQ with exact 9 Android Eq.java presets + live frequency curve
   ========================================================================== */
(function () {
  'use strict';

  var EQ_FREQS = [31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000];
  var EQ_PRESETS = [
    { name: L('기본(플랫)'),   bands: [0, 0, 0, 0, 0, 0, 0, 0, 0, 0] },
    { name: L('저음 강조'),    bands: [6, 5, 4, 2, 0, 0, 0, 0, 0, 0] },
    { name: L('고음 강조'),    bands: [0, 0, 0, 0, 0, 1, 2, 4, 5, 6] },
    { name: L('보컬'),        bands: [-2, -2, -1, 1, 3, 4, 3, 1, 0, -1] },
    { name: L('록'),          bands: [5, 4, 2, 0, -1, -1, 1, 3, 4, 5] },
    { name: L('팝'),          bands: [-1, 0, 2, 4, 4, 2, 0, -1, -1, -1] },
    { name: L('재즈'),        bands: [3, 2, 1, 2, -1, -1, 0, 1, 2, 3] },
    { name: L('클래식'),      bands: [4, 3, 2, 1, -1, -1, 0, 2, 3, 4] },
    { name: L('일렉트로닉'),   bands: [5, 4, 1, 0, -2, 1, 0, 2, 4, 5] }
  ];

  // Exact Android NpuAudio profiles -> sets the 6 tuning sliders!
  var PROFILES = {
    natural: { name: L('내추럴'),         strength: 65, air: 50, dyn: 40, vocal: 45, bass: 45, space: 35 },
    studio:  { name: L('스튜디오 마스터'), strength: 80, air: 68, dyn: 60, vocal: 55, bass: 50, space: 48 },
    vocal:   { name: L('보컬 클리어'),     strength: 78, air: 52, dyn: 45, vocal: 85, bass: 35, space: 42 },
    air:     { name: L('하이레즈 에어'),   strength: 88, air: 92, dyn: 58, vocal: 54, bass: 48, space: 72 },
    custom:  { name: L('사용자 지정'),     strength: 75, air: 55, dyn: 45, vocal: 50, bass: 45, space: 40 }
  };

  var VOICE_FREQS = [32, 64, 125, 250, 500, 1000, 2000, 3200, 5000, 8000, 12000, 16000];

  var ctx = null;
  var srcNode = null;
  var busNode = null;
  /** B1B4: every <audio> that plays through the chain, each with its own gain (crossfade). */
  var feeds = [];
  var knownEls = [];
  var suspendTimer = 0;
  var voiceFilters = [];
  var eqFilters = [];
  var shaper = null;
  var comp = null;
  var stage = null;
  var panner = null;
  var limiter = null;
  var bypassActive = false;

  function needsGraph(dsp) {
    if (!dsp) return false;
    var cf = Number((window.Bridge && window.Bridge.prefs && window.Bridge.prefs.crossfade) || 0);
    if (cf > 0) return true;
    if (dsp.bitPerfect || bypassActive) return false;
    return !!(dsp.enabled || dsp.eqEnabled || dsp.replayGain || dsp.mono || dsp.crossfeed || Math.abs(Number(dsp.balance || 0)) > 0);
  }

  function rememberEl(el) {
    if (el && knownEls.indexOf(el) < 0) knownEls.push(el);
  }

  function cancelSuspend() {
    if (suspendTimer) { clearTimeout(suspendTimer); suspendTimer = 0; }
    if (ctx && ctx.state === 'suspended') ctx.resume().catch(function () {});
  }

  function suspendIdle() {
    if (!ctx || suspendTimer) return;
    suspendTimer = setTimeout(function () {
      suspendTimer = 0;
      if (!ctx || ctx.state !== 'running') return;
      var anyPlaying = knownEls.some(function (el) { return el && !el.paused && !el.ended; });
      if (!anyPlaying) ctx.suspend().catch(function () {});
    }, 2000);
  }

  /** One filter per band, each feeding the next: shelves at both ends, peaks between. */
  function chainPeaks(freqs, q, input) {
    var from = input;
    return freqs.map(function (f, i) {
      var b = ctx.createBiquadFilter();
      b.type = i === 0 ? 'lowshelf' : (i === freqs.length - 1 ? 'highshelf' : 'peaking');
      b.frequency.value = f;
      b.Q.value = q;
      b.gain.value = 0;
      from.connect(b);
      from = b;
      return b;
    });
  }

  /** The element's own source and gain into the chain (made once per element). */
  function feedFor(el) {
    if (!ctx || !el) return null;
    for (var i = 0; i < feeds.length; i++) if (feeds[i].el === el) return feeds[i];
    var f = { el: el, src: ctx.createMediaElementSource(el), gain: ctx.createGain() };
    f.src.connect(f.gain);
    f.gain.connect(busNode);
    feeds.push(f);
    return f;
  }

  /** GainNode of an element already attached, or null (no Web Audio yet). */
  function elementGain(el) {
    var f = ctx ? feedFor(el) : null;
    return f ? f.gain : null;
  }

  /**
   * Left and right on their way out. Crossfeed: each ear also hears the other side's low notes, a little later and
   * quieter, while its own lows step back by as much. Mono: both sides carry the half of each.
   */
  function makeStage(input) {
    var entry = ctx.createGain(), split = ctx.createChannelSplitter(2), merge = ctx.createChannelMerger(2);
    entry.channelCount = 2;                    // a mono file has to reach both sides too
    entry.channelCountMode = 'explicit';
    input.connect(entry);
    entry.connect(split);
    stage = { out: merge, shelf: [], own: [], feed: [], other: [] };
    [0, 1].forEach(function (side) {
      var shelf = ctx.createBiquadFilter(), own = ctx.createGain();
      shelf.type = 'lowshelf';
      shelf.frequency.value = 700;
      shelf.gain.value = 0;
      split.connect(shelf, side);
      shelf.connect(own);
      own.connect(merge, 0, side);
      var low = ctx.createBiquadFilter(), late = ctx.createDelay(0.01), feed = ctx.createGain(), other = ctx.createGain();
      low.type = 'lowpass';
      low.frequency.value = 700;
      low.Q.value = -3;
      late.delayTime.value = 0.0003;
      feed.gain.value = 0;
      split.connect(low, side);
      low.connect(late);
      late.connect(feed);
      feed.connect(merge, 0, 1 - side);
      other.gain.value = 0;
      split.connect(other, side);
      other.connect(merge, 0, 1 - side);
      stage.shelf.push(shelf);
      stage.own.push(own);
      stage.feed.push(feed);
      stage.other.push(other);
    });
    return merge;
  }

  function setStage(mono, crossfeed) {
    var to = function (list, value) { list.forEach(function (n) { n.gain.setTargetAtTime(value, ctx.currentTime, 0.02); }); };
    crossfeed = crossfeed && !mono;
    to(stage.shelf, crossfeed ? -3.5 : 0);
    to(stage.own, mono ? 0.5 : 1);
    to(stage.feed, crossfeed ? 0.33 : 0);
    to(stage.other, mono ? 0.5 : 0);
  }

  function makeLimiter() {
    var brake = ctx.createDynamicsCompressor();
    brake.threshold.value = -0.8;
    brake.knee.value = 4;
    brake.ratio.value = 18;
    brake.attack.value = 0.002;
    brake.release.value = 0.08;
    return brake;
  }

  function ensureContext(audioEl) {
    rememberEl(audioEl);
    cancelSuspend();
    var dsp = window.Bridge && window.Bridge.prefs && window.Bridge.prefs.dsp;
    // Lazy graph creation: leave <audio> on the native OS mixer path when no DSP/EQ/crossfade is active
    if (!ctx && !needsGraph(dsp)) return;
    if (ctx) {
      if (ctx.state === 'suspended') ctx.resume().catch(function () {});
      feedFor(audioEl);
      return;
    }
    var AC = window.AudioContext || window.webkitAudioContext;
    if (!AC || !audioEl) return;
    ctx = new AC();
    busNode = ctx.createGain();
    srcNode = busNode;
    knownEls.forEach(feedFor);

    voiceFilters = chainPeaks(VOICE_FREQS, 1.15, srcNode);
    eqFilters = chainPeaks(EQ_FREQS, 1.4, voiceFilters[voiceFilters.length - 1]);
    var chain = eqFilters[eqFilters.length - 1];

    shaper = ctx.createWaveShaper();
    shaper.oversample = 'none';
    chain.connect(shaper);
    chain = shaper;

    comp = ctx.createDynamicsCompressor();
    chain.connect(comp);
    chain = comp;

    chain = makeStage(chain);

    panner = ctx.createStereoPanner();
    chain.connect(panner);
    chain = panner;

    limiter = makeLimiter();
    chain.connect(limiter);
    limiter.connect(ctx.destination);

    applySettings();
  }

  // Computes the 12-band voicing gains directly from the 6 tuning sliders + oversampling filter rolloff!
  function computeVoicingGains(dsp) {
    var st = (Number(dsp.strength || 0) / 100);
    var bass = (Number(dsp.bass || 0) - 40) / 15;       // -2.6..+4 dB
    var vocal = (Number(dsp.vocal || 0) - 40) / 16;     // -2.5..+3.7 dB
    var air = (Number(dsp.air || 0) - 35) / 14;         // -2.5..+4.6 dB
    var space = (Number(dsp.space || 0) - 30) / 28;     // subtle presence/air width
    var filt = dsp.filter || 'sharp';
    var roll = filt === 'slow' ? -0.9 : (filt === 'min' ? 0.45 : 0);
    var sib = dsp.sibilanceSmooth !== false ? 1 : 0;

    var raw = [
      bass * 0.95,               // 32
      bass * 0.85,               // 64
      bass * 0.42,               // 125
      -0.25 + vocal * 0.15,      // 250
      vocal * 0.45,              // 500
      vocal * 0.85,              // 1k
      vocal * 0.92 + space * 0.2,// 2k
      vocal * 0.55 + space * 0.35,// 3.2k
      air * 0.48 + space * 0.35 - sib * 1.15, // 5k gentle sibilance ease
      air * 0.82 + roll * 0.3 - sib * 1.65,   // 8k de-ess notch
      air * 1.0 + roll * 0.6,    // 12k
      air * 0.92 + roll          // 16k
    ];
    return raw.map(function (g) { return Math.max(-8, Math.min(8, g * st)); });
  }

  function makeHarmonicCurve(mode, strengthPct) {
    var n = 2048;
    var curve = new Float32Array(n);
    var k = Math.max(0, Math.min(1, Number(strengthPct || 0) / 120));
    for (var i = 0; i < n; i++) {
      var x = (i * 2) / n - 1;
      if (mode === 'off' || k < 0.01) curve[i] = x;
      else if (mode === 'warm') curve[i] = Math.tanh(x * (1 + k * 0.95)) / Math.tanh(1 + k * 0.95) + k * 0.04 * (x * x - 0.33);
      else if (mode === 'crystal') curve[i] = x + k * 0.08 * (x * x * x - x);
      else curve[i] = Math.tanh(x * (1 + k * 0.52)) / Math.tanh(1 + k * 0.52);
      if (curve[i] > 1) curve[i] = 1;
      if (curve[i] < -1) curve[i] = -1;
    }
    return curve;
  }

  var leveling = false;

  function applySettings() {
    var dsp = window.Bridge.prefs.dsp;
    // Update leveling flag even before Web Audio graph exists
    leveling = !(!!dsp.bitPerfect || bypassActive) && !!dsp.replayGain;
    if (!ctx) {
      if (needsGraph(dsp) && knownEls.length) {
        ensureContext(knownEls[0]);
        return;
      }
      if (window.LocalMusic && window.LocalMusic.relevel) window.LocalMusic.relevel();
      return;
    }

    var bpBypass = !!dsp.bitPerfect || bypassActive;
    var active = !!dsp.enabled && !bpBypass;
    var gains = computeVoicingGains(dsp);

    voiceFilters.forEach(function (b, i) {
      b.gain.setTargetAtTime(active ? gains[i] : 0, ctx.currentTime, 0.02);
    });

    var eqOn = !!dsp.eqEnabled && !bpBypass;
    eqFilters.forEach(function (b, i) {
      var g = eqOn ? Number((dsp.eqBands && dsp.eqBands[i]) || 0) : 0;
      b.gain.setTargetAtTime(Math.max(-12, Math.min(12, g)), ctx.currentTime, 0.02);
    });

    applyOutputStage(dsp, bpBypass, active, eqOn);
  }

  function applyOutputStage(dsp, bpBypass, active, eqOn) {
    if (shaper) {
      var hMode = active ? (dsp.harmonicMode || 'studio') : 'off';
      shaper.oversample = hMode === 'off' ? 'none' : '2x';
      shaper.curve = makeHarmonicCurve(hMode, active ? dsp.strength : 0);
    }

    if (comp) {
      var dyn = active ? Math.max(0, Math.min(1, Number(dsp.dyn || 0) / 100)) : 0;
      comp.threshold.setTargetAtTime(dyn > 0.02 ? (-6 - dyn * 18) : 0, ctx.currentTime, 0.02);
      comp.ratio.setTargetAtTime(dyn > 0.02 ? (1.2 + dyn * 2.8) : 1, ctx.currentTime, 0.02);
      comp.knee.value = 18;
      comp.attack.value = 0.015;
      comp.release.value = 0.16;
    }

    // B1B8: volume leveling is per song, on the song's own gain
    leveling = !bpBypass && !!dsp.replayGain;
    if (window.LocalMusic && window.LocalMusic.relevel) window.LocalMusic.relevel();

    if (stage) setStage(!!dsp.mono && !bpBypass, !!dsp.crossfeed && !bpBypass);

    if (panner) {
      var bal = !bpBypass ? Math.max(-1, Math.min(1, Number(dsp.balance || 0) / 100)) : 0;
      panner.pan.setTargetAtTime(bal, ctx.currentTime, 0.02);
    }

    if (limiter) {
      var limOn = (active || eqOn) && dsp.limiter !== false;
      limiter.threshold.setTargetAtTime(limOn ? -0.8 : 0, ctx.currentTime, 0.02);
      limiter.ratio.setTargetAtTime(limOn ? 18 : 1, ctx.currentTime, 0.02);
    }
  }

  function applyProfile(key) {
    var pr = PROFILES[key];
    var dsp = window.Bridge.prefs.dsp;
    dsp.profile = key;
    if (pr && key !== 'custom') {
      dsp.strength = pr.strength;
      dsp.air = pr.air;
      dsp.dyn = pr.dyn;
      dsp.vocal = pr.vocal;
      dsp.bass = pr.bass;
      dsp.space = pr.space;
    }
    window.Bridge.savePrefs();
    applySettings();
  }

  function applyEqPreset(index) {
    var pr = EQ_PRESETS[index];
    if (!pr) return;
    var dsp = window.Bridge.prefs.dsp;
    dsp.eqPreset = index;
    dsp.eqBands = pr.bands.slice();
    dsp.eqEnabled = true;
    window.Bridge.savePrefs();
    applySettings();
  }

  function setBypass(on) { bypassActive = !!on; applySettings(); }

  function drawCurve(canvas) {
    if (!canvas) return;
    var dpr = window.devicePixelRatio || 1;
    var w = canvas.clientWidth || 480;
    var h = canvas.clientHeight || 144;
    if (canvas.width !== Math.round(w * dpr) || canvas.height !== Math.round(h * dpr)) {
      canvas.width = Math.round(w * dpr); canvas.height = Math.round(h * dpr);
    }
    var g = canvas.getContext('2d');
    g.save();
    g.scale(dpr, dpr);
    g.clearRect(0, 0, w, h);

    var dsp = window.Bridge.prefs.dsp;
    var bpBypass = !!dsp.bitPerfect || bypassActive;
    var active = !!dsp.enabled && !bpBypass;
    var eqOn = !!dsp.eqEnabled && !bpBypass;
    var gains = active ? computeVoicingGains(dsp) : null;

    var accent = getComputedStyle(document.documentElement).getPropertyValue('--accent').trim() || '#E92D44';
    var isDark = document.documentElement.getAttribute('data-theme') === 'dark';

    drawGridLines(w, h, g, isDark);

    var pts = [], steps = 96;
    var minLog = Math.log10(20), maxLog = Math.log10(20000);
    fillCurvePoints(w, h, dsp, eqOn, gains, pts, steps, minLog, maxLog);

    strokeCurve(h, g, accent, pts);

    drawFreqLabels(w, h, g, isDark, minLog, maxLog);
    g.restore();
  }

  function drawGridLines(w, h, g, isDark) {
    g.strokeStyle = isDark ? 'rgba(255,255,255,0.08)' : 'rgba(15,20,34,0.08)';
    g.lineWidth = 1;
    [-6, 0, 6].forEach(function (db) {
      var y = h * 0.5 - (db / 14) * (h * 0.44);
      g.beginPath(); g.moveTo(0, y); g.lineTo(w, y); g.stroke();
    });
  }

  function fillCurvePoints(w, h, d, eqOn, gains, pts, steps, minLog, maxLog) {
    for (var i = 0; i <= steps; i++) {
      var frac = i / steps;
      var freq = Math.pow(10, minLog + frac * (maxLog - minLog));
      var dbSum = 0;
      if (gains) {
        for (var vi = 0; vi < VOICE_FREQS.length; vi++) {
          var dist = Math.log2(freq / VOICE_FREQS[vi]);
          dbSum += gains[vi] * Math.exp(-dist * dist * 1.45);
        }
      }
      if (eqOn && d.eqBands) {
        for (var ei = 0; ei < EQ_FREQS.length; ei++) {
          var ed = Math.log2(freq / EQ_FREQS[ei]);
          dbSum += Number(d.eqBands[ei] || 0) * Math.exp(-ed * ed * 1.8);
        }
      }
      dbSum = Math.max(-13, Math.min(13, dbSum));
      pts.push({ x: frac * w, y: h * 0.5 - (dbSum / 14) * (h * 0.44) });
    }
  }

  function strokeCurve(h, g, accent, pts) {
    var strokeCol = bypassActive ? '#ff9f0a' : accent;
    var grad = g.createLinearGradient(0, 0, 0, h);
    grad.addColorStop(0, strokeCol + '40');
    grad.addColorStop(1, strokeCol + '03');
    g.beginPath();
    g.moveTo(pts[0].x, h * 0.5);
    pts.forEach(function (p) { g.lineTo(p.x, p.y); });
    g.lineTo(pts[pts.length - 1].x, h * 0.5);
    g.closePath();
    g.fillStyle = grad;
    g.fill();

    g.beginPath();
    pts.forEach(function (p, index) { if (index === 0) g.moveTo(p.x, p.y); else g.lineTo(p.x, p.y); });
    g.strokeStyle = strokeCol;
    g.lineWidth = 2.6;
    g.lineJoin = 'round';
    g.stroke();
  }

  function drawFreqLabels(w, h, g, isDark, minLog, maxLog) {
    g.fillStyle = isDark ? 'rgba(255,255,255,0.42)' : 'rgba(15,20,34,0.45)';
    g.font = '600 10px Segoe UI, sans-serif';
    [32, 125, 500, 2000, 8000, 16000].forEach(function (f) {
      var lx = ((Math.log10(f) - minLog) / (maxLog - minLog)) * w;
      g.fillText(f >= 1000 ? (f / 1000) + 'k' : String(f), Math.max(4, Math.min(w - 24, lx - 10)), h - 6);
    });
  }

  function isSpeakerDevice(device) {
    if (!device) return false;
    var k = String(device.kind || '').toLowerCase();
    var nm = String(device.name || '').toLowerCase();
    var ic = window.Icons && window.Icons.deviceIconForName ? window.Icons.deviceIconForName(nm, k) : '';
    if (k === 'speaker' || k === 'hdmi') return true;
    if (ic === 'speaker' || ic === 'pebble' || ic === 'pebbleRgb' || ic === 'pebbleNova'
      || ic === 'edifierClassic' || ic === 'edifierAngled' || ic === 'edifierMonitor'
      || ic === 'edifierG2000' || ic === 'displayAudio') return true;
    return nm.indexOf('speaker') >= 0 || nm.indexOf('스피커') >= 0 || nm.indexOf('pebble') >= 0 || nm.indexOf('edifier') >= 0;
  }

  /** "24bit / 96kHz", leaving out what is not known. */
  function resolution(bits, rate) {
    return [bits > 0 ? bits + 'bit' : '', rate > 0 ? khzText(rate) : ''].filter(Boolean).join(' / ');
  }

  /** B1E5: what the song itself is. Effects and outputs can't add what an MP3, AAC or Opus file has lost. */
  function sourceOf(t) {
    var codec = String(t.codec || t.ext || (t.source === 'spotify' ? 'AAC' : (t.source === 'ytm' ? 'OPUS' : ''))).toUpperCase();
    var lossless = !!t.lossless || codec === 'FLAC' || codec === 'WAV' || codec === 'ALAC';
    var bits = lossless ? Number(t.bits || t.bitDepth || 0) : 0;   // lossy files have no bit depth; 0 is unknown
    var rate = Number(t.sampleRate || (codec === 'OPUS' ? 48000 : 0));   // Opus always decodes to 48 kHz
    var kbps = Math.round(Number(t.bitrate || 0) / (t.bitrate > 5000 ? 1000 : 1));
    var hires = lossless && bits > 16 && (rate >= 48000 || !rate) || lossless && rate >= 88200;
    return { codec: codec, lossless: lossless, bits: bits, rate: rate, kbps: kbps, hires: hires,
      spec: [codec, !lossless && kbps > 0 ? kbps + 'kbps' : '', resolution(bits, rate)].filter(Boolean).join(' · ') };
  }

  /** The badge: what the assist, the output and the song make together. grade says what the song file itself is. */
  function evaluateHiRes(track, device) {
    if (!track) return { tier: 'none', label: '', spec: '', grade: 'lossy' };
    var d = (window.Bridge && window.Bridge.prefs && window.Bridge.prefs.dsp) || {};
    var assistOn = d.enabled !== false && !bypassActive;
    var isBp = !!d.bitPerfect && !bypassActive;
    var src = sourceOf(track);
    var grade = src.hires ? 'hires' : (src.lossless ? 'lossless' : 'lossy');
    // what the player puts out: the song's own depth, 16 bit for a decoded lossy file, 24 bit where the assist works on a stream
    var streamed = track.source === 'spotify' || track.source === 'ytm';
    var bits = src.bits || (assistOn && streamed ? 24 : 16);
    var cfgRate = Number(d.sampleRate || 0);
    var rate = Math.max(cfgRate, src.rate || (streamed && !cfgRate ? 48000 : 0));
    var max = src.codec === 'TIDAL MAX' && !rate;   // the stream's own rate is not told before it plays
    var conds = (assistOn ? 1 : 0) + (bits > 16 ? 1 : 0) + (rate >= 96000 || max ? 1 : 0);
    var tier = 'none', label = '';
    if (isBp || (isSpeakerDevice(device) && !bypassActive) || conds >= 3 || (src.lossless && bits >= 24 && (rate >= 176400 || max))) {
      tier = 'master';
      label = isBp ? 'BIT-PERFECT ULTRA' : 'HI-RES ULTRA';
    } else if (conds === 2 || (src.lossless && bits >= 24 && rate >= 88200)) {
      tier = 'blue';
      label = 'HI-RES+';
    } else if (conds === 1 || src.lossless) {
      tier = 'gold';
      label = src.lossless ? 'LOSSLESS' : 'HI-RES ASSIST';
    }
    var spec = [src.codec, tier === 'gold' && !src.lossless && src.kbps ? src.kbps + 'kbps' : '', resolution(bits, rate)].filter(Boolean).join(' · ');
    return { tier: tier, label: label, spec: tier === 'none' ? '' : spec, grade: grade };
  }

  function khzText(rate) { return String(Math.round(rate / 100) / 10) + 'kHz'; }

  window.DSP = {
    EQ_FREQS: EQ_FREQS,
    EQ_PRESETS: EQ_PRESETS,
    PROFILES: PROFILES,
    attachAudio: ensureContext,
    cancelSuspend: cancelSuspend,
    suspendIdle: suspendIdle,
    elementGain: elementGain,
    get leveling() { return leveling; },
    get context() { return ctx; },
    apply: applySettings,
    applyProfile: applyProfile,
    applyEqPreset: applyEqPreset,
    setBypass: setBypass,
    isBypassed: function () { return bypassActive; },
    drawCurve: drawCurve,
    evaluateHiRes: evaluateHiRes,
    sourceOf: sourceOf
  };
})();
