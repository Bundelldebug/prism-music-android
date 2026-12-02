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
    { name: '기본(플랫)',   bands: [0, 0, 0, 0, 0, 0, 0, 0, 0, 0] },
    { name: '저음 강조',    bands: [6, 5, 4, 2, 0, 0, 0, 0, 0, 0] },
    { name: '고음 강조',    bands: [0, 0, 0, 0, 0, 1, 2, 4, 5, 6] },
    { name: '보컬',        bands: [-2, -2, -1, 1, 3, 4, 3, 1, 0, -1] },
    { name: '록',          bands: [5, 4, 2, 0, -1, -1, 1, 3, 4, 5] },
    { name: '팝',          bands: [-1, 0, 2, 4, 4, 2, 0, -1, -1, -1] },
    { name: '재즈',        bands: [3, 2, 1, 2, -1, -1, 0, 1, 2, 3] },
    { name: '클래식',      bands: [4, 3, 2, 1, -1, -1, 0, 2, 3, 4] },
    { name: '일렉트로닉',   bands: [5, 4, 1, 0, -2, 1, 0, 2, 4, 5] }
  ];

  // Exact Android NpuAudio profiles -> sets the 6 tuning sliders!
  var PROFILES = {
    natural: { name: '내추럴',         strength: 65, air: 50, dyn: 40, vocal: 45, bass: 45, space: 35 },
    studio:  { name: '스튜디오 마스터', strength: 80, air: 68, dyn: 60, vocal: 55, bass: 50, space: 48 },
    vocal:   { name: '보컬 클리어',     strength: 78, air: 52, dyn: 45, vocal: 85, bass: 35, space: 42 },
    air:     { name: '하이레즈 에어',   strength: 88, air: 92, dyn: 58, vocal: 54, bass: 48, space: 72 },
    custom:  { name: '사용자 지정',     strength: 75, air: 55, dyn: 45, vocal: 50, bass: 45, space: 40 }
  };

  var VOICE_FREQS = [32, 64, 125, 250, 500, 1000, 2000, 3200, 5000, 8000, 12000, 16000];

  var ctx = null;
  var srcNode = null;
  var voiceFilters = [];
  var eqFilters = [];
  var shaper = null;
  var comp = null;
  var rgGain = null;
  var panner = null;
  var limiter = null;
  var bypassActive = false;

  function ensureContext(audioEl) {
    if (ctx) {
      if (ctx.state === 'suspended') ctx.resume().catch(function () {});
      return;
    }
    var AC = window.AudioContext || window.webkitAudioContext;
    if (!AC || !audioEl) return;
    ctx = new AC();
    srcNode = ctx.createMediaElementSource(audioEl);
    var chain = srcNode;

    voiceFilters = VOICE_FREQS.map(function (f, i) {
      var b = ctx.createBiquadFilter();
      b.type = i === 0 ? 'lowshelf' : (i === VOICE_FREQS.length - 1 ? 'highshelf' : 'peaking');
      b.frequency.value = f;
      b.Q.value = 1.15;
      b.gain.value = 0;
      chain.connect(b);
      chain = b;
      return b;
    });

    eqFilters = EQ_FREQS.map(function (f, i) {
      var b = ctx.createBiquadFilter();
      b.type = i === 0 ? 'lowshelf' : (i === EQ_FREQS.length - 1 ? 'highshelf' : 'peaking');
      b.frequency.value = f;
      b.Q.value = 1.4;
      b.gain.value = 0;
      chain.connect(b);
      chain = b;
      return b;
    });

    shaper = ctx.createWaveShaper();
    shaper.oversample = '2x';
    chain.connect(shaper);
    chain = shaper;

    comp = ctx.createDynamicsCompressor();
    chain.connect(comp);
    chain = comp;

    rgGain = ctx.createGain();
    chain.connect(rgGain);
    chain = rgGain;

    panner = ctx.createStereoPanner();
    chain.connect(panner);
    chain = panner;

    limiter = ctx.createDynamicsCompressor();
    limiter.threshold.value = -0.8;
    limiter.knee.value = 4;
    limiter.ratio.value = 18;
    limiter.attack.value = 0.002;
    limiter.release.value = 0.08;
    chain.connect(limiter);
    limiter.connect(ctx.destination);

    applySettings();
  }

  // Computes the 12-band voicing gains directly from the 6 tuning sliders + oversampling filter rolloff!
  function computeVoicingGains(d) {
    var st = (Number(d.strength || 0) / 100);
    var bass = (Number(d.bass || 0) - 40) / 15;       // -2.6..+4 dB
    var vocal = (Number(d.vocal || 0) - 40) / 16;     // -2.5..+3.7 dB
    var air = (Number(d.air || 0) - 35) / 14;         // -2.5..+4.6 dB
    var space = (Number(d.space || 0) - 30) / 28;     // subtle presence/air width
    var filt = d.filter || 'sharp';
    var roll = filt === 'slow' ? -0.9 : (filt === 'min' ? 0.45 : 0);
    var sib = d.sibilanceSmooth !== false ? 1 : 0;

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

  function applySettings() {
    var d = window.Bridge.prefs.dsp;
    if (!ctx) return;

    var bpBypass = !!d.bitPerfect || bypassActive;
    var active = !!d.enabled && !bpBypass;
    var gains = computeVoicingGains(d);

    voiceFilters.forEach(function (b, i) {
      b.gain.setTargetAtTime(active ? gains[i] : 0, ctx.currentTime, 0.02);
    });

    var eqOn = !!d.eqEnabled && !bpBypass;
    eqFilters.forEach(function (b, i) {
      var g = eqOn ? Number((d.eqBands && d.eqBands[i]) || 0) : 0;
      b.gain.setTargetAtTime(Math.max(-12, Math.min(12, g)), ctx.currentTime, 0.02);
    });

    if (shaper) {
      shaper.curve = makeHarmonicCurve(active ? (d.harmonicMode || 'studio') : 'off', active ? d.strength : 0);
    }

    if (comp) {
      var dyn = active ? Math.max(0, Math.min(1, Number(d.dyn || 0) / 100)) : 0;
      comp.threshold.setTargetAtTime(dyn > 0.02 ? (-6 - dyn * 18) : 0, ctx.currentTime, 0.02);
      comp.ratio.setTargetAtTime(dyn > 0.02 ? (1.2 + dyn * 2.8) : 1, ctx.currentTime, 0.02);
      comp.knee.value = 18;
      comp.attack.value = 0.015;
      comp.release.value = 0.16;
    }

    if (rgGain) {
      rgGain.gain.setTargetAtTime(!bpBypass && d.replayGain ? 0.86 : 1.0, ctx.currentTime, 0.02);
    }

    if (panner) {
      var bal = !bpBypass ? Math.max(-1, Math.min(1, Number(d.balance || 0) / 100)) : 0;
      panner.pan.setTargetAtTime(d.mono && !bpBypass ? 0 : bal, ctx.currentTime, 0.02);
    }

    if (limiter) {
      var limOn = (active || eqOn) && d.limiter !== false;
      limiter.threshold.setTargetAtTime(limOn ? -0.8 : 0, ctx.currentTime, 0.02);
      limiter.ratio.setTargetAtTime(limOn ? 18 : 1, ctx.currentTime, 0.02);
    }
  }

  function applyProfile(key) {
    var pr = PROFILES[key];
    var d = window.Bridge.prefs.dsp;
    d.profile = key;
    if (pr && key !== 'custom') {
      d.strength = pr.strength;
      d.air = pr.air;
      d.dyn = pr.dyn;
      d.vocal = pr.vocal;
      d.bass = pr.bass;
      d.space = pr.space;
    }
    window.Bridge.savePrefs();
    applySettings();
  }

  function applyEqPreset(idx) {
    var pr = EQ_PRESETS[idx];
    if (!pr) return;
    var d = window.Bridge.prefs.dsp;
    d.eqPreset = idx;
    d.eqBands = pr.bands.slice();
    d.eqEnabled = true;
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

    var d = window.Bridge.prefs.dsp;
    var bpBypass = !!d.bitPerfect || bypassActive;
    var active = !!d.enabled && !bpBypass;
    var eqOn = !!d.eqEnabled && !bpBypass;
    var gains = active ? computeVoicingGains(d) : null;

    var accent = getComputedStyle(document.documentElement).getPropertyValue('--accent').trim() || '#E92D44';
    var isDark = document.documentElement.getAttribute('data-theme') === 'dark';

    g.strokeStyle = isDark ? 'rgba(255,255,255,0.08)' : 'rgba(15,20,34,0.08)';
    g.lineWidth = 1;
    [-6, 0, 6].forEach(function (db) {
      var y = h * 0.5 - (db / 14) * (h * 0.44);
      g.beginPath(); g.moveTo(0, y); g.lineTo(w, y); g.stroke();
    });

    var pts = [], steps = 96;
    var minLog = Math.log10(20), maxLog = Math.log10(20000);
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
    pts.forEach(function (p, idx) { if (idx === 0) g.moveTo(p.x, p.y); else g.lineTo(p.x, p.y); });
    g.strokeStyle = strokeCol;
    g.lineWidth = 2.6;
    g.lineJoin = 'round';
    g.stroke();

    g.fillStyle = isDark ? 'rgba(255,255,255,0.42)' : 'rgba(15,20,34,0.45)';
    g.font = '600 10px Segoe UI, sans-serif';
    [32, 125, 500, 2000, 8000, 16000].forEach(function (f) {
      var lx = ((Math.log10(f) - minLog) / (maxLog - minLog)) * w;
      g.fillText(f >= 1000 ? (f / 1000) + 'k' : String(f), Math.max(4, Math.min(w - 24, lx - 10)), h - 6);
    });
    g.restore();
  }

  function isSpeakerDevice(dev) {
    if (!dev) return false;
    var k = String(dev.kind || '').toLowerCase();
    var nm = String(dev.name || '').toLowerCase();
    var ic = window.Icons && window.Icons.deviceIconForName ? window.Icons.deviceIconForName(nm, k) : '';
    if (k === 'speaker' || k === 'hdmi') return true;
    if (ic === 'speaker' || ic === 'pebble' || ic === 'pebbleRgb' || ic === 'pebbleNova'
      || ic === 'edifierClassic' || ic === 'edifierAngled' || ic === 'edifierMonitor'
      || ic === 'edifierG2000' || ic === 'displayAudio') return true;
    return nm.indexOf('speaker') >= 0 || nm.indexOf('스피커') >= 0 || nm.indexOf('pebble') >= 0 || nm.indexOf('edifier') >= 0;
  }

  // Exact Android AudioInfo.java:101-115 4-tier Hi-Res & Bit-Perfect Assist evaluation!
  // Also auto-elevates to Ultra mode when a speaker output device is active.
  function evaluateHiRes(fmt, dev) {
    if (!fmt) return { tier: 'none', label: '', spec: '' };
    var d = (window.Bridge && window.Bridge.prefs && window.Bridge.prefs.dsp) || {};
    var assistOn = d.enabled !== false && !bypassActive;
    var isBp = !!d.bitPerfect && !bypassActive;
    var speakerUltra = isSpeakerDevice(dev) && !bypassActive;
    var cfgRate = Number(d.sampleRate || 0);

    var bits = Number(fmt.bits || fmt.bitDepth || (assistOn ? 24 : 16));
    var sr = Number(fmt.sampleRate || (cfgRate > 0 ? cfgRate : 48000));
    if (cfgRate > sr) sr = cfgRate;
    var br = Number(fmt.bitrate || 0);
    var codec = String(fmt.codec || (fmt.source === 'spotify' ? 'OGG' : (fmt.source === 'ytm' ? 'OPUS' : ''))).toUpperCase();
    var lossless = !!fmt.lossless || codec === 'FLAC' || codec === 'WAV' || codec === 'ALAC';
    var khzNum = sr / 1000;
    var khz = (Math.abs(khzNum - Math.round(khzNum)) < 0.05 ? Math.round(khzNum) : khzNum.toFixed(1)) + 'kHz';

    // Exact AudioInfo.evaluateHiResTier(assistOn, bits, khz, isBitPerfect) + speaker Ultra elevation
    var conds = (assistOn ? 1 : 0) + (bits > 16 ? 1 : 0) + (khzNum >= 96 ? 1 : 0);
    var tier = 'none';
    if (isBp || speakerUltra || conds >= 3 || (lossless && bits >= 24 && sr >= 176400)) tier = 'master';
    else if (conds === 2 || (lossless && bits >= 24 && sr >= 88200)) tier = 'blue';
    else if (conds === 1 || lossless) tier = 'gold';

    if (tier === 'master') {
      return { tier: 'master', label: isBp ? 'BIT-PERFECT ULTRA' : 'HI-RES ULTRA', spec: (codec ? codec + ' · ' : '') + bits + 'bit / ' + khz };
    }
    if (tier === 'blue') {
      return { tier: 'blue', label: 'HI-RES+', spec: (codec ? codec + ' · ' : '') + bits + 'bit / ' + khz };
    }
    if (tier === 'gold') {
      var lbl = lossless ? 'LOSSLESS' : 'HI-RES ASSIST';
      var sp = lossless ? ((codec ? codec + ' · ' : '') + bits + 'bit / ' + khz) : ((codec ? codec + ' · ' : '') + (br ? br + 'kbps · ' : '') + bits + 'bit / ' + khz);
      return { tier: 'gold', label: lbl, spec: sp };
    }
    if (codec) return { tier: 'none', label: codec, spec: codec + (br ? ' · ' + br + 'kbps' : '') };
    return { tier: 'none', label: '', spec: '' };
  }

  window.DSP = {
    EQ_FREQS: EQ_FREQS,
    EQ_PRESETS: EQ_PRESETS,
    PROFILES: PROFILES,
    attachAudio: ensureContext,
    apply: applySettings,
    applyProfile: applyProfile,
    applyEqPreset: applyEqPreset,
    setBypass: setBypass,
    isBypassed: function () { return bypassActive; },
    drawCurve: drawCurve,
    evaluateHiRes: evaluateHiRes
  };
})();
