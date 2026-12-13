// ==UserScript==
// @name         Yue EQ — Âm thanh loa ngoài Honor
// @namespace    https://doccosau.github.io/Yue-Browser/
// @version      1.1.1
// @description  Chỉnh âm thanh cho video và nhạc trên mọi trang web. Gồm 5 preset 10 băng tần cho loa ngoài, Psycho Bass làm dày tiếng trầm, Âm vòm 3D với 14 kiểu không gian, Bù âm lượng và bộ chống rè đỉnh True Peak.
// @author       Yue Browser Official Team
// @icon         data:image/png;base64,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
// @match        https://*/*
// @match        http://*/*
// @run-at       document-start
// @grant        GM_getValue
// @grant        GM_setValue
// @grant        GM_registerMenuCommand
// ==/UserScript==

(function () {
  'use strict';

  var AC = window.AudioContext || window.webkitAudioContext;
  if (!AC || typeof HTMLMediaElement === 'undefined') return;
  if (window.__yueEqLoaded) return;
  window.__yueEqLoaded = true;

  var IS_TOP = window === window.top;
  var MSG_TAG = '__yueEq';

  // ─────────────────────────────────────────────────────────────────────────
  // DSP constants — 1:1 port of Nhạc Quán (vn.io.nhacquan.media.audiofx + nq-engine)
  // ─────────────────────────────────────────────────────────────────────────

  // EQPresets.ISO_10_BAND_FREQS_HZ
  var ISO_FREQS = [31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000];
  // EQPresets.buildSoftwarePeqFiltersJson: qFactor = 1.414, filterType = PK, gain clamp ±15 dB
  var PEQ_Q = 1.414;
  var PEQ_GAIN_LIMIT = 15;
  // nq-engine dsp/dynamics.rs: LimiterSettings::default_protect + LIMITER_ATTACK_MS
  var LIMITER_CEILING_DB = -0.8;
  var LIMITER_ATTACK_S = 0.0005;
  var LIMITER_RELEASE_S = 0.08;
  // nq-engine dsp/psycho_bass.rs
  var PB_SUB_LPF_HZ = 110;
  var PB_HARM_HPF_HZ = 65;
  var PB_HARM_LPF_HZ = 250;
  var PB_FILTER_Q = 0.707;
  // AppLocalCache: setting_psycho_bass_strength default 0.72, clamp 0.1..1.0; speaker Psycho Bass default ON
  var PB_DEFAULT_STRENGTH = 0.72;
  // Android BassBoost (AOSP EffectBundle): level = 15 * strength / 1000 dB, centred at 90 Hz
  var BB_CENTRE_HZ = 90;
  var BB_Q = 0.8;

  // EQPresets.SPEAKER_TUNING_PRESETS (MagicOS 11 reference), unchanged
  var PRESETS = [
    {
      id: 'flat', nameVi: 'Nguyên Âm', nameZh: '原声', sub: 'Âm thanh gốc',
      desc: 'Âm thanh gốc, không chỉnh sửa',
      bands: [0, 0, 0, 0, 0, 0, 0, 0, 0, 0], bassBoost: 0
    },
    {
      id: 'honor_shock_bass', nameVi: 'Trầm Lực', nameZh: '震低音', sub: 'Gia lực 62–250 Hz',
      desc: 'Gia lực sub-bass 62–250 Hz, kiểm soát 31 Hz chống rè loa ngoài',
      bands: [2, 7, 9, 9, 6, -1, 0, 0, 2, 0], bassBoost: 400
    },
    {
      id: 'honor_clear_vocal', nameVi: 'Thanh Ca', nameZh: '清人声', sub: 'Rõ giọng 1–8 kHz',
      desc: 'Nổi bật dải trung-cao 1–8 kHz, tách bạch giọng hát trên loa di động',
      bands: [-3, 0, 3, 0, 0, 4, 7, 6, 7, 4], bassBoost: 0
    },
    {
      id: 'honor_bright_treble', nameVi: 'Linh Tiêu', nameZh: '清高音', sub: 'Thoáng cao 4–16 kHz',
      desc: 'Mở rộng dải cao 4–16 kHz, tăng độ thoáng và chi tiết nhạc cụ',
      bands: [-2, -2, 0, -2, 0, 0, 0, 3, 6, 8], bassBoost: 0
    },
    {
      id: 'honor_dynamic_bgm', nameVi: 'Hòa Tấu', nameZh: '动氛围', sub: 'V-shape giàu lực',
      desc: 'Cân bằng V-shape 250 Hz & 8–16 kHz giàu năng lượng cho loa ngoài',
      bands: [0, 0, 1, 8, 6, 2, -2, 2, 6, 8], bassBoost: 250
    },
    {
      id: 'honor_audiobook', nameVi: 'Đàm Thoại', nameZh: '有声书', sub: 'Rõ lời 1–4 kHz',
      desc: 'Tập trung dải ngôn ngữ 1–4 kHz, cắt ù nền giúp nghe rõ lời',
      bands: [-4, -2, -2, 2, 4, 7, 8, 6, 5, -1], bassBoost: 0
    }
  ];
  var CUSTOM_ID = 'custom';

  // AudioEffectManager.setLoudnessGain options (LoudnessEnhancer target gain, mB)
  var LOUDNESS_OPTIONS_MB = [250, 450, 700, 1000];
  var LOUDNESS_DEFAULT_ON_MB = 450;
  var LOUDNESS_MAX_MB = 1200;
  // GlobalAudioFx::new → dynamics.set_limiter(true, 0.0, −0.8, 80.0)
  var TP_RELEASE_MS = 80;

  // android.media.audiofx.Equalizer (AOSP EffectBundle): 5 bands, Q 0.96
  var AOSP_EQ_FREQS = [60, 230, 910, 3600, 14000];
  var AOSP_EQ_Q = 0.96;
  // Virtualizer strength 1000 → side (L−R) lift above SIDE_HPF_HZ, keeps the bass centred
  var VIRT_MAX_SIDE = 0.6;
  var VIRT_SIDE_HPF_HZ = 180;

  // android.media.audiofx.PresetReverb.PRESET_* rooms, rendered as procedural stereo IRs
  // (generateRoomImpulseSamples from Nhạc Quán's Web Audio engine)
  var REVERBS = [
    { id: 0, name: 'Tắt' },
    { id: 1, name: 'Phòng nhỏ', dur: 0.6, decay: 3.4, preMs: 6, damp: 0.45, wet: 0.16, seed: 104729 },
    { id: 2, name: 'Phòng vừa', dur: 0.9, decay: 3.2, preMs: 10, damp: 0.42, wet: 0.18, seed: 1299709 },
    { id: 3, name: 'Phòng lớn', dur: 1.4, decay: 3.0, preMs: 16, damp: 0.40, wet: 0.2, seed: 15485863 },
    { id: 4, name: 'Sảnh vừa', dur: 1.8, decay: 2.8, preMs: 22, damp: 0.5, wet: 0.22, seed: 32452843 },
    { id: 5, name: 'Sảnh lớn', dur: 2.4, decay: 2.6, preMs: 30, damp: 0.55, wet: 0.24, seed: 49979687 },
    { id: 6, name: 'Tấm vang', dur: 1.3, decay: 3.0, preMs: 2, damp: 0.2, wet: 0.2, seed: 67867967 }
  ];

  function findReverb(id) {
    for (var i = 0; i < REVERBS.length; i++) if (REVERBS[i].id === id) return REVERBS[i];
    return REVERBS[0];
  }

  // SpatialPresets (Nhạc Quán Android): virtualizer 0–1000, PresetReverb, BassBoost 0–1000,
  // 5-band EQ in mB. Values unchanged; Yue shows its own names instead of vendor trademarks.
  var SPATIAL_GROUPS = [
    { id: 'music', name: 'Âm nhạc' },
    { id: 'cinema', name: 'Phim & game' },
    { id: 'voice', name: 'Giọng & chi tiết' }
  ];
  var SPATIAL_PRESETS = [
    { id: 'dolby_music', group: 'music', name: 'Âm nhạc', sub: 'Cân bằng, sống động', virt: 700, reverb: 4, bass: 500, eq: [500, 100, -100, 150, 450] },
    { id: 'dolby_classic', group: 'music', name: 'Cổ điển', sub: 'Tự nhiên, tinh tế', virt: 500, reverb: 6, bass: 250, eq: [300, 150, 0, 100, 350] },
    { id: 'mi_dynamic', group: 'music', name: 'Mạnh mẽ', sub: 'Năng động, bass mạnh', virt: 800, reverb: 2, bass: 700, eq: [700, 300, 0, 300, 600] },
    { id: 'mi_vocal', group: 'music', name: 'Giọng hát', sub: 'Giọng rõ ràng, ấm', virt: 400, reverb: 1, bass: 300, eq: [200, -100, 150, 350, 200] },
    { id: 'mi_rock', group: 'music', name: 'Rock', sub: 'Guitar mạnh, trống chắc', virt: 600, reverb: 2, bass: 600, eq: [500, 200, -100, 400, 500] },
    { id: 'mi_pop', group: 'music', name: 'Pop', sub: 'Sáng, bắt tai', virt: 550, reverb: 4, bass: 450, eq: [400, 100, 50, 300, 400] },
    { id: 'dolby_video', group: 'cinema', name: 'Phim ảnh', sub: 'Điện ảnh, hoành tráng', virt: 900, reverb: 5, bass: 600, eq: [600, 200, 100, 200, 400] },
    { id: 'dts_movie', group: 'cinema', name: 'Rạp phim', sub: 'Trầm sâu, thoại rõ', virt: 900, reverb: 5, bass: 650, eq: [600, 150, 200, 300, 400] },
    { id: 'dts_surround', group: 'cinema', name: 'Bao quanh', sub: 'Vòm ảo, rộng mở', virt: 1000, reverb: 4, bass: 500, eq: [400, 100, 0, 250, 500] },
    { id: 'sony_s_force', group: 'cinema', name: 'Vòm phía trước', sub: 'Âm trường rộng trước mặt', virt: 950, reverb: 4, bass: 500, eq: [500, 200, -100, 300, 500] },
    { id: 'dts_game', group: 'cinema', name: 'Trò chơi', sub: 'Định vị rõ, nghe bước chân', virt: 1000, reverb: 3, bass: 400, eq: [300, -50, 200, 400, 350] },
    { id: 'dolby_voice', group: 'voice', name: 'Podcast', sub: 'Hội thoại rõ ràng', virt: 400, reverb: 1, bass: 200, eq: [100, -150, 300, 400, 200] },
    { id: 'sony_clearaudio', group: 'voice', name: 'Rõ nét', sub: 'Cân bằng, nhiều chi tiết', virt: 300, reverb: 1, bass: 400, eq: [300, 100, 0, 200, 500] },
    { id: 'sony_dsee_hx', group: 'voice', name: 'Sáng cao', sub: 'Nâng dải cao, ít vang', virt: 100, reverb: 0, bass: 200, eq: [0, 0, 100, 400, 800] }
  ];
  var SPATIAL_DEFAULT_ID = 'dolby_music';

  function findSpatial(id) {
    for (var i = 0; i < SPATIAL_PRESETS.length; i++) if (SPATIAL_PRESETS[i].id === id) return SPATIAL_PRESETS[i];
    return null;
  }

  function findPreset(id) {
    for (var i = 0; i < PRESETS.length; i++) if (PRESETS[i].id === id) return PRESETS[i];
    return null;
  }

  // ─────────────────────────────────────────────────────────────────────────
  // Settings
  // ─────────────────────────────────────────────────────────────────────────

  function initPref(key, fallback) {
    var val = GM_getValue(key, undefined);
    if (val === undefined || val === null) {
      GM_setValue(key, fallback);
      return fallback;
    }
    return val;
  }

  function clamp(v, lo, hi) { return Math.min(hi, Math.max(lo, v)); }

  function parseBands(raw) {
    var arr = null;
    try { arr = typeof raw === 'string' ? JSON.parse(raw) : raw; } catch (_) {}
    var out = [];
    for (var i = 0; i < ISO_FREQS.length; i++) {
      var v = arr && isFinite(parseFloat(arr[i])) ? parseFloat(arr[i]) : 0;
      out.push(clamp(v, -PEQ_GAIN_LIMIT, PEQ_GAIN_LIMIT));
    }
    return out;
  }

  function readSettingsFromStore() {
    var strength = parseFloat(initPref('psycho_bass_strength', String(PB_DEFAULT_STRENGTH)));
    var presetId = String(initPref('eq_preset', 'honor_shock_bass'));
    if (presetId !== CUSTOM_ID && !findPreset(presetId)) presetId = 'honor_shock_bass';
    var spatialId = String(initPref('spatial_preset', SPATIAL_DEFAULT_ID));
    var sp = findSpatial(spatialId);
    if (!sp) { spatialId = SPATIAL_DEFAULT_ID; sp = findSpatial(spatialId); }
    var width = parseInt(initPref('spatial_width', String(sp.virt)), 10);
    var reverb = parseInt(initPref('spatial_reverb', String(sp.reverb)), 10);
    var loud = parseInt(initPref('loudness_gain_mb', '0'), 10);
    return {
      enabled: !!initPref('eq_enabled', true),
      preset: presetId,
      customBands: parseBands(initPref('eq_custom_bands', '[0,0,0,0,0,0,0,0,0,0]')),
      psychoBass: !!initPref('psycho_bass_enabled', true),
      psychoStrength: clamp(isFinite(strength) ? strength : PB_DEFAULT_STRENGTH, 0.1, 1.0),
      showFab: !!initPref('show_fab_button', true),
      disabledSites: String(initPref('disabled_sites', '')),
      limiter: !!initPref('limiter_enabled', true),
      loudnessMb: clamp(isFinite(loud) ? loud : 0, 0, LOUDNESS_MAX_MB),
      spatial: !!initPref('spatial_enabled', false),
      spatialPreset: spatialId,
      spatialWidth: clamp(isFinite(width) ? width : sp.virt, 0, 1000),
      spatialReverb: findReverb(isFinite(reverb) ? reverb : sp.reverb).id
    };
  }

  var settings = readSettingsFromStore();

  var remoteTopHost = '';

  function topHost() {
    if (remoteTopHost) return remoteTopHost;
    try { return window.top.location.hostname; } catch (_) {}
    try {
      if (document.referrer) return new URL(document.referrer).hostname;
    } catch (_) {}
    return location.hostname;
  }

  function siteList() {
    return settings.disabledSites.split(',').map(function (s) { return s.trim(); }).filter(Boolean);
  }

  function isSiteDisabled() {
    return siteList().indexOf(topHost()) !== -1;
  }

  function persist(key, value) {
    GM_setValue(key, value);
  }

  // ─────────────────────────────────────────────────────────────────────────
  // Effective DSP parameters (same rules as AudioEffectManager + nq-engine)
  // ─────────────────────────────────────────────────────────────────────────

  function activeBands() {
    if (settings.preset === CUSTOM_ID) return settings.customBands.slice();
    var p = findPreset(settings.preset);
    return (p ? p.bands : PRESETS[0].bands).slice();
  }

  function activeBassBoostStrength() {
    if (settings.preset === CUSTOM_ID) return 0;
    var p = findPreset(settings.preset);
    return p ? p.bassBoost : 0;
  }

  // biquad.rs calculate_preamp_gain: -(max positive band gain), else 0
  function preampDb(bands) {
    var maxBoost = 0;
    for (var i = 0; i < bands.length; i++) if (bands[i] > maxBoost) maxBoost = bands[i];
    return maxBoost > 0 ? -maxBoost : 0;
  }

  // AOSP EffectBundle BassSetStrength: BE_EffectLevel = (15 * strength) / 1000 (integer)
  function bassBoostDb(strength) {
    return Math.floor((15 * strength) / 1000);
  }

  function isBypassed() {
    return !settings.enabled || isSiteDisabled();
  }

  // AudioEffectManager.applySpatialPreset: 3D replaces the software PEQ with the preset's
  // 5-band Equalizer curve + BassBoost, and adds Virtualizer + PresetReverb.
  function spatialActive() {
    return settings.spatial && !!findSpatial(settings.spatialPreset);
  }

  function activeSpatialEqDb() {
    if (!spatialActive()) return [0, 0, 0, 0, 0];
    return findSpatial(settings.spatialPreset).eq.map(function (mb) { return mb / 100; });
  }

  function effectivePeqBands() {
    return spatialActive() ? [0, 0, 0, 0, 0, 0, 0, 0, 0, 0] : activeBands();
  }

  function effectiveBassBoostStrength() {
    return spatialActive() ? findSpatial(settings.spatialPreset).bass : activeBassBoostStrength();
  }

  function effectivePreampDb() {
    // biquad.rs calculate_preamp_gain on whichever EQ curve is active; BassBoost peaks go to the limiter.
    return preampDb(spatialActive() ? activeSpatialEqDb() : activeBands());
  }

  // RBJ peaking magnitude (identical to nq-engine compute_biquad_coeffs PK and Web Audio 'peaking')
  function peakingDb(f, f0, gainDb, q, fs) {
    if (!gainDb) return 0;
    var A = Math.pow(10, gainDb / 40);
    var w0 = 2 * Math.PI * f0 / fs;
    var alpha = Math.sin(w0) / (2 * q);
    var cw = Math.cos(w0);
    var b0 = 1 + alpha * A, b1 = -2 * cw, b2 = 1 - alpha * A;
    var a0 = 1 + alpha / A, a1 = -2 * cw, a2 = 1 - alpha / A;
    var w = 2 * Math.PI * f / fs;
    var c1 = Math.cos(w), s1 = Math.sin(w), c2 = Math.cos(2 * w), s2 = Math.sin(2 * w);
    var nr = b0 + b1 * c1 + b2 * c2, ni = -(b1 * s1 + b2 * s2);
    var dr = a0 + a1 * c1 + a2 * c2, di = -(a1 * s1 + a2 * s2);
    return 10 * Math.log10((nr * nr + ni * ni) / (dr * dr + di * di));
  }

  function responseDb(f, bands, bbDb, spatialEq) {
    var fs = 48000;
    var sum = 0;
    for (var i = 0; i < ISO_FREQS.length; i++) sum += peakingDb(f, ISO_FREQS[i], bands[i], PEQ_Q, fs);
    if (spatialEq) for (var j = 0; j < AOSP_EQ_FREQS.length; j++) sum += peakingDb(f, AOSP_EQ_FREQS[j], spatialEq[j], AOSP_EQ_Q, fs);
    sum += peakingDb(f, BB_CENTRE_HZ, bbDb, BB_Q, fs);
    return sum;
  }

  // ─────────────────────────────────────────────────────────────────────────
  // True-peak limiter (AudioWorklet). Same law as nq-engine DynamicsChain::process_limiter_frame
  // (linked stereo, 0.5 ms attack, 80 ms release, −0.8 dB ceiling, input gain, hard clamp),
  // but the detector also checks 4× oversampled inter-sample peaks (BS.1770 true peak);
  // the audio is delayed by the interpolator's group delay so detection lines up.
  // Kept ASCII-only: it is shipped to the worklet as a module URL.
  // ─────────────────────────────────────────────────────────────────────────

  var TP_PROCESSOR = 'yue-true-peak-limiter';

  function truePeakWorkletSource() {
    var body = function () {
      var PHASES = 4, TAPS = 12, N = PHASES * TAPS, DELAY = 6;
      var poly = [];
      (function () {
        // Centred on an integer sample so the phases sit at 0, 1/4, 1/2, 3/4 (as in BS.1770).
        var mid = PHASES * DELAY;
        var h = new Float64Array(N);
        for (var i = 0; i < N; i++) {
          var t = (i - mid) / PHASES;
          var sinc = Math.abs(t) < 1e-9 ? 1 : Math.sin(Math.PI * t) / (Math.PI * t);
          var w = 0.5 + 0.5 * Math.cos(Math.PI * (i - mid) / (mid + 1));
          h[i] = sinc * w;
        }
        for (var p = 0; p < PHASES; p++) {
          var c = new Float32Array(TAPS), s = 0;
          for (var k = 0; k < TAPS; k++) { c[k] = h[p + PHASES * k]; s += c[k]; }
          for (var k2 = 0; k2 < TAPS; k2++) c[k2] /= s;
          poly.push(c);
        }
      })();
      function coeff(ms) { return Math.exp(-1 / (Math.max(0.1, ms) / 1000 * sampleRate)); }
      function lin(db) { return Math.pow(10, db / 20); }

      class YueTruePeakLimiter extends AudioWorkletProcessor {
        constructor() {
          super();
          this.enabled = true;
          this.ceiling = lin(-0.8);
          this.inGain = 1;
          this.attack = coeff(0.5);
          this.release = coeff(80);
          this.gain = 1;
          this.hist = [new Float32Array(TAPS), new Float32Array(TAPS)];
          this.pos = 0;
          // Lookahead: the audio waits ~1 ms behind the detector and the detected peak is held
          // that long, so the gain is already down when the peak reaches the output.
          this.look = DELAY + Math.round(sampleRate * 0.001);
          this.dly = [new Float32Array(this.look + 1), new Float32Array(this.look + 1)];
          this.dpos = 0;
          this.held = 0;
          this.holdLeft = 0;
          this.reportEvery = Math.round(sampleRate / 10);
          this.count = 0;
          this.minGain = 1;
          this.maxPeak = 0;
          var self = this;
          this.port.onmessage = function (e) {
            var d = e.data || {};
            if (typeof d.enabled === 'boolean') self.enabled = d.enabled;
            if (typeof d.ceilingDb === 'number') self.ceiling = lin(Math.min(0, Math.max(-12, d.ceilingDb)));
            if (typeof d.inputGainDb === 'number') self.inGain = lin(Math.min(12, Math.max(0, d.inputGainDb)));
            if (typeof d.releaseMs === 'number') self.release = coeff(Math.min(300, Math.max(20, d.releaseMs)));
            if (!self.enabled) { self.gain = 1; self.held = 0; self.holdLeft = 0; }
          };
        }

        process(inputs, outputs) {
          var input = inputs[0];
          var output = outputs[0];
          var frames = output[0].length;
          var chans = Math.min(2, output.length);
          var hist = this.hist;
          var dlen = this.look + 1;
          for (var n = 0; n < frames; n++) {
            var pos = (this.pos + 1) % TAPS;
            this.pos = pos;
            var dpos = (this.dpos + 1) % dlen;
            this.dpos = dpos;
            var peak = 0;
            var ch;
            for (ch = 0; ch < chans; ch++) {
              var src = input.length ? input[Math.min(ch, input.length - 1)] : null;
              var x = src ? src[n] * this.inGain : 0;
              var hb = hist[ch];
              hb[pos] = x;
              this.dly[ch][dpos] = x;
              if (!this.enabled) continue;
              for (var p = 0; p < PHASES; p++) {
                var c = poly[p], acc = 0;
                for (var k = 0; k < TAPS; k++) acc += c[k] * hb[(pos - k + TAPS) % TAPS];
                if (acc < 0) acc = -acc;
                if (acc > peak) peak = acc;
              }
              var a = hb[(pos - DELAY + TAPS) % TAPS];
              if (a < 0) a = -a;
              if (a > peak) peak = a;
            }
            if (this.enabled) {
              if (peak >= this.held) {
                this.held = peak;
                this.holdLeft = this.look;
              } else if (this.holdLeft > 0) {
                this.holdLeft--;
              } else {
                this.held = peak;
              }
              var desired = this.held > this.ceiling && this.held > 1e-6 ? this.ceiling / this.held : 1;
              var k1 = desired < this.gain ? this.attack : this.release;
              this.gain = k1 * this.gain + (1 - k1) * desired;
              if (peak > this.maxPeak) this.maxPeak = peak;
              if (this.gain < this.minGain) this.minGain = this.gain;
            }
            for (ch = 0; ch < chans; ch++) {
              var y = this.dly[ch][(dpos + 1) % dlen];
              if (this.enabled) {
                y *= this.gain;
                if (y > 1) y = 1; else if (y < -1) y = -1;
              }
              output[ch][n] = y;
            }
          }
          this.count += frames;
          if (this.count >= this.reportEvery) {
            this.port.postMessage({ grDb: 20 * Math.log10(Math.max(1e-6, this.minGain)), peakDb: 20 * Math.log10(Math.max(1e-6, this.maxPeak)) });
            this.count = 0;
            this.minGain = 1;
            this.maxPeak = 0;
          }
          return true;
        }
      }
      registerProcessor('yue-true-peak-limiter', YueTruePeakLimiter);
    };
    return '(' + body.toString() + ')();';
  }

  // ─────────────────────────────────────────────────────────────────────────
  // Audio graph
  //   media → preamp → 10× PK(Q 1.414) → 3D 5-band EQ → [dry + PsychoBass wet] → BassBoost(90 Hz)
  //         → 3D widener → [dry + room reverb] → loudness gain → true-peak limiter(−0.8 dB) → destination
  // ─────────────────────────────────────────────────────────────────────────

  var engine = null;
  var hooked = new WeakMap();
  var hookedList = [];
  var skippedCount = 0;
  var skippedSeen = new WeakSet();
  var pendingWhileSuspended = [];

  function dbToLin(db) { return Math.pow(10, db / 20); }

  // WaveShaper curve: tanh(d·x + 0.25·(d·x)²), d = 1 + 3·strength (psycho_bass.rs)
  function buildPsychoCurve(strength) {
    var n = 4096;
    var curve = new Float32Array(n);
    var drive = 1 + 3 * strength;
    for (var i = 0; i < n; i++) {
      var x = (i / (n - 1)) * 2 - 1;
      var dx = x * drive;
      curve[i] = Math.tanh(dx + 0.25 * dx * dx);
    }
    return curve;
  }

  // Procedural stereo room IR (generateRoomImpulseSamples, Nhạc Quán Web Audio engine)
  function buildRoomImpulse(ctx, rv) {
    var sr = ctx.sampleRate;
    var length = Math.max(1, Math.floor(sr * rv.dur));
    var left = new Float32Array(length);
    var right = new Float32Array(length);
    var pre = Math.floor((rv.preMs / 1000) * sr);
    var seed = rv.seed >>> 0;
    function noise() {
      seed = (Math.imul(seed, 1664525) + 1013904223) >>> 0;
      return (seed / 0xffffffff) * 2 - 1;
    }
    var lpL = 0, lpR = 0, a = 1 - rv.damp;
    for (var i = pre; i < length; i++) {
      var prog = (i - pre) / Math.max(1, length - pre);
      var env = Math.pow(1 - prog, rv.decay);
      lpL += a * (noise() * env - lpL);
      lpR += a * (noise() * env - lpR);
      left[i] = lpL * 0.5;
      right[i] = lpR * 0.5;
    }
    [8, 15, 24, 37, 51].forEach(function (ms, idx) {
      var s = pre + Math.floor((ms / 1000) * sr);
      if (s < length) {
        var amp = 0.28 * Math.pow(0.72, idx);
        left[s] += idx % 2 === 0 ? amp : amp * 0.65;
        right[s] += idx % 2 === 1 ? amp : amp * 0.65;
      }
    });
    var buf = ctx.createBuffer(2, length, sr);
    buf.getChannelData(0).set(left);
    buf.getChannelData(1).set(right);
    return buf;
  }

  function createEngine() {
    var ctx;
    try { ctx = new AC({ latencyHint: 'playback' }); } catch (_) {
      try { ctx = new AC(); } catch (e) { return null; }
    }

    var input = ctx.createGain();
    var preamp = ctx.createGain();
    input.connect(preamp);

    var peq = [];
    var prev = preamp;
    for (var i = 0; i < ISO_FREQS.length; i++) {
      var f = ctx.createBiquadFilter();
      f.type = 'peaking';
      f.frequency.value = ISO_FREQS[i];
      f.Q.value = PEQ_Q;
      f.gain.value = 0;
      prev.connect(f);
      prev = f;
      peq.push(f);
    }

    // 3D: AOSP 5-band Equalizer curve of the spatial preset (flat when 3D is off)
    var speq = [];
    for (var s = 0; s < AOSP_EQ_FREQS.length; s++) {
      var sf = ctx.createBiquadFilter();
      sf.type = 'peaking';
      sf.frequency.value = AOSP_EQ_FREQS[s];
      sf.Q.value = AOSP_EQ_Q;
      sf.gain.value = 0;
      prev.connect(sf);
      prev = sf;
      speq.push(sf);
    }

    var sum = ctx.createGain();
    prev.connect(sum); // dry path

    var pbSub = ctx.createBiquadFilter();
    pbSub.type = 'lowpass';
    pbSub.frequency.value = PB_SUB_LPF_HZ;
    pbSub.Q.value = PB_FILTER_Q;
    var pbShaper = ctx.createWaveShaper();
    pbShaper.oversample = 'none';
    var pbHpf = ctx.createBiquadFilter();
    pbHpf.type = 'highpass';
    pbHpf.frequency.value = PB_HARM_HPF_HZ;
    pbHpf.Q.value = PB_FILTER_Q;
    var pbLpf = ctx.createBiquadFilter();
    pbLpf.type = 'lowpass';
    pbLpf.frequency.value = PB_HARM_LPF_HZ;
    pbLpf.Q.value = PB_FILTER_Q;
    var pbWet = ctx.createGain();
    pbWet.gain.value = 0;
    prev.connect(pbSub);
    pbSub.connect(pbShaper);
    pbShaper.connect(pbHpf);
    pbHpf.connect(pbLpf);
    pbLpf.connect(pbWet);
    pbWet.connect(sum);

    var bassBoost = ctx.createBiquadFilter();
    bassBoost.type = 'peaking';
    bassBoost.frequency.value = BB_CENTRE_HZ;
    bassBoost.Q.value = BB_Q;
    bassBoost.gain.value = 0;
    sum.connect(bassBoost);

    // 3D: Virtualizer as a mid/side widener. Mono sources are upmixed first so both
    // channels always carry signal. L' = L + w·HP(L−R), R' = R − w·HP(L−R).
    var stereo = ctx.createGain();
    stereo.channelCount = 2;
    stereo.channelCountMode = 'explicit';
    stereo.channelInterpretation = 'speakers';
    bassBoost.connect(stereo);
    var split = ctx.createChannelSplitter(2);
    var merge = ctx.createChannelMerger(2);
    stereo.connect(split);
    split.connect(merge, 0, 0);
    split.connect(merge, 1, 1);
    var side = ctx.createGain();
    var invR = ctx.createGain();
    invR.gain.value = -1;
    split.connect(side, 0);
    split.connect(invR, 1);
    invR.connect(side);
    var sideHp = ctx.createBiquadFilter();
    sideHp.type = 'highpass';
    sideHp.frequency.value = VIRT_SIDE_HPF_HZ;
    sideHp.Q.value = 0.707;
    side.connect(sideHp);
    var width = ctx.createGain();
    width.gain.value = 0;
    sideHp.connect(width);
    width.connect(merge, 0, 0);
    var widthInv = ctx.createGain();
    widthInv.gain.value = -1;
    width.connect(widthInv);
    widthInv.connect(merge, 0, 1);

    // 3D: PresetReverb as a parallel convolution room
    var mix = ctx.createGain();
    var dry = ctx.createGain();
    merge.connect(dry);
    dry.connect(mix);
    var convolver = ctx.createConvolver();
    var wet = ctx.createGain();
    wet.gain.value = 0;
    convolver.connect(wet);
    wet.connect(mix);

    // LoudnessEnhancer target gain, then the limiter
    var loudness = ctx.createGain();
    mix.connect(loudness);

    // Fallback limiter (no AudioWorklet): DynamicsCompressor at the same ceiling
    var limiter = ctx.createDynamicsCompressor();
    limiter.knee.value = 0;
    limiter.ratio.value = 20;
    limiter.attack.value = LIMITER_ATTACK_S;
    limiter.release.value = LIMITER_RELEASE_S;
    limiter.threshold.value = LIMITER_CEILING_DB;
    loudness.connect(limiter);

    // DynamicsCompressorNode adds automatic makeup gain; undo it so the limiter only limits.
    var makeup = ctx.createGain();
    limiter.connect(makeup);
    makeup.connect(ctx.destination);

    var eng = {
      ctx: ctx, input: input, preamp: preamp, peq: peq, speq: speq, pbWet: pbWet, pbShaper: pbShaper,
      bassBoost: bassBoost, width: width, merge: merge, dry: dry, convolver: convolver, wet: wet,
      reverbId: 0, reverbLinked: false, loudness: loudness,
      limiter: limiter, makeup: makeup, tp: null, tpState: 'loading', meter: null, curveStrength: -1
    };

    ctx.onstatechange = function () {
      if (ctx.state === 'running') {
        flushPending();
      } else if (ctx.state !== 'closed' && anyHookedPlaying()) {
        ctx.resume().catch(function () {});
      }
    };
    loadTruePeak(eng);
    return eng;
  }

  // Swap the fallback limiter for the true-peak worklet once its module loads.
  // Pages whose CSP forbids blob:/data: modules keep the fallback.
  function loadTruePeak(eng) {
    var ctx = eng.ctx;
    if (!ctx.audioWorklet || typeof AudioWorkletNode === 'undefined') {
      eng.tpState = 'fallback';
      return;
    }
    var src = truePeakWorkletSource();
    var urls = [];
    try { urls.push(URL.createObjectURL(new Blob([src], { type: 'application/javascript' }))); } catch (_) {}
    try { urls.push('data:application/javascript;base64,' + btoa(src)); } catch (_) {}
    function attempt(i) {
      if (i >= urls.length) {
        eng.tpState = 'fallback';
        updateMeterUi();
        return;
      }
      ctx.audioWorklet.addModule(urls[i]).then(function () {
        if (/^blob:/.test(urls[i])) { try { URL.revokeObjectURL(urls[i]); } catch (_) {} }
        var node = new AudioWorkletNode(ctx, TP_PROCESSOR, {
          numberOfInputs: 1, numberOfOutputs: 1, outputChannelCount: [2],
          channelCount: 2, channelCountMode: 'explicit', channelInterpretation: 'speakers'
        });
        node.port.onmessage = function (e) {
          eng.meter = e.data;
          updateMeterUi();
        };
        eng.loudness.disconnect();
        eng.loudness.connect(node);
        node.connect(ctx.destination);
        try { eng.makeup.disconnect(); } catch (_) {}
        eng.tp = node;
        eng.tpState = 'worklet';
        applyEngine();
        updateMeterUi();
      }).catch(function () { attempt(i + 1); });
    }
    attempt(0);
  }

  // Spec makeup gain: (1 / curve(1.0))^0.6, with curve(0 dBFS) = threshold + (0 - threshold) / ratio
  function compressorMakeupLin(thresholdDb, ratio) {
    var fullRangeDb = thresholdDb + (0 - thresholdDb) / ratio;
    return Math.pow(1 / dbToLin(fullRangeDb), 0.6);
  }

  function setReverb(id) {
    if (!engine) return;
    var rv = findReverb(id);
    var t = engine.ctx.currentTime;
    if (rv.id === 0) {
      engine.wet.gain.setTargetAtTime(0, t, 0.05);
      engine.dry.gain.setTargetAtTime(1, t, 0.05);
      if (engine.reverbLinked) {
        try { engine.merge.disconnect(engine.convolver); } catch (_) {}
        engine.reverbLinked = false;
      }
      return;
    }
    if (engine.reverbId !== rv.id) {
      try { engine.convolver.buffer = buildRoomImpulse(engine.ctx, rv); } catch (_) { return; }
      engine.reverbId = rv.id;
    }
    if (!engine.reverbLinked) {
      engine.merge.connect(engine.convolver);
      engine.reverbLinked = true;
    }
    engine.wet.gain.setTargetAtTime(rv.wet, t, 0.05);
    engine.dry.gain.setTargetAtTime(1 - rv.wet * 0.35, t, 0.05);
  }

  function applyEngine() {
    if (!engine) return;
    var ctx = engine.ctx;
    var t = ctx.currentTime;
    var ramp = 0.03;
    function setP(param, v) {
      try {
        param.cancelScheduledValues(t);
        param.setValueAtTime(param.value, t);
        param.linearRampToValueAtTime(v, t + ramp);
      } catch (_) { param.value = v; }
    }
    function setLimiter(on, inputGainDb) {
      setP(engine.loudness.gain, dbToLin(inputGainDb));
      if (engine.tp) {
        engine.tp.port.postMessage({ enabled: on, ceilingDb: LIMITER_CEILING_DB, inputGainDb: 0, releaseMs: TP_RELEASE_MS });
        return;
      }
      engine.limiter.threshold.value = on ? LIMITER_CEILING_DB : 0;
      engine.limiter.ratio.value = on ? 20 : 1;
      setP(engine.makeup.gain, on ? 1 / compressorMakeupLin(LIMITER_CEILING_DB, 20) : 1);
    }

    if (isBypassed()) {
      setP(engine.preamp.gain, 1);
      for (var i = 0; i < engine.peq.length; i++) setP(engine.peq[i].gain, 0);
      for (var k = 0; k < engine.speq.length; k++) setP(engine.speq[k].gain, 0);
      setP(engine.pbWet.gain, 0);
      setP(engine.bassBoost.gain, 0);
      setP(engine.width.gain, 0);
      setReverb(0);
      setLimiter(false, 0);
      return;
    }

    var bands = effectivePeqBands();
    setP(engine.preamp.gain, dbToLin(effectivePreampDb()));
    for (var j = 0; j < engine.peq.length; j++) setP(engine.peq[j].gain, bands[j]);
    var seq = activeSpatialEqDb();
    for (var m = 0; m < engine.speq.length; m++) setP(engine.speq[m].gain, seq[m]);

    if (settings.psychoBass) {
      if (engine.curveStrength !== settings.psychoStrength) {
        engine.pbShaper.curve = buildPsychoCurve(settings.psychoStrength);
        engine.curveStrength = settings.psychoStrength;
      }
      setP(engine.pbWet.gain, 0.45 * settings.psychoStrength);
    } else {
      setP(engine.pbWet.gain, 0);
    }

    setP(engine.bassBoost.gain, bassBoostDb(effectiveBassBoostStrength()));

    var on3d = spatialActive();
    setP(engine.width.gain, on3d ? VIRT_MAX_SIDE * settings.spatialWidth / 1000 : 0);
    setReverb(on3d ? settings.spatialReverb : 0);

    setLimiter(settings.limiter, settings.loudnessMb / 100);
  }

  // ─────────────────────────────────────────────────────────────────────────
  // Media capture
  // ─────────────────────────────────────────────────────────────────────────

  function mediaUrl(el) {
    if (el.currentSrc) return el.currentSrc;
    if (el.src) return el.src;
    var s = el.querySelector && el.querySelector('source[src]');
    return s ? s.src : '';
  }

  // Cross-origin media without CORS would be muted by Web Audio; only hook safe sources.
  function isSafeSource(el) {
    if (el.srcObject) return true;
    var raw = mediaUrl(el);
    if (!raw) return false;
    var u;
    try { u = new URL(raw, location.href); } catch (_) { return false; }
    if (u.protocol === 'blob:' || u.protocol === 'data:') return true;
    if (u.origin === location.origin) return true;
    if (el.crossOrigin === 'anonymous' || el.crossOrigin === 'use-credentials') return true;
    return false;
  }

  function anyHookedPlaying() {
    for (var i = 0; i < hookedList.length; i++) {
      var el = hookedList[i];
      if (el && !el.paused && !el.ended) return true;
    }
    return false;
  }

  function connectNow(el) {
    if (hooked.has(el)) return;
    try {
      var node = engine.ctx.createMediaElementSource(el);
      node.connect(engine.input);
      hooked.set(el, node);
      hookedList.push(el);
      reportStatus();
    } catch (_) {
      // Already attached to another graph by the page itself: leave it alone.
      hooked.set(el, null);
    }
  }

  function flushPending() {
    var list = pendingWhileSuspended;
    pendingWhileSuspended = [];
    for (var i = 0; i < list.length; i++) {
      var el = list[i];
      if (el && !hooked.has(el) && isSafeSource(el)) connectNow(el);
    }
  }

  function tryHook(el) {
    if (!el || hooked.has(el)) return;
    if (isBypassed() && !engine) return; // never build a graph we do not need
    if (!isSafeSource(el)) {
      if (!skippedSeen.has(el)) {
        skippedSeen.add(el);
        skippedCount++;
        reportStatus();
      }
      return;
    }
    if (!engine) {
      engine = createEngine();
      if (!engine) return;
      applyEngine();
    }
    // Only route through Web Audio once the context really runs; otherwise the media would go silent.
    if (engine.ctx.state === 'running') {
      connectNow(el);
      return;
    }
    if (pendingWhileSuspended.indexOf(el) === -1) pendingWhileSuspended.push(el);
    engine.ctx.resume().then(function () {
      if (engine.ctx.state === 'running') flushPending();
    }).catch(function () {});
  }

  var nativePlay = HTMLMediaElement.prototype.play;
  HTMLMediaElement.prototype.play = function () {
    try { tryHook(this); } catch (_) {}
    return nativePlay.apply(this, arguments);
  };

  document.addEventListener('play', function (e) {
    var t = e.target;
    if (t instanceof HTMLMediaElement) tryHook(t);
  }, true);

  function onUserGesture() {
    if (engine && engine.ctx.state !== 'running' && engine.ctx.state !== 'closed') {
      engine.ctx.resume().catch(function () {});
    }
  }
  window.addEventListener('pointerdown', onUserGesture, true);
  window.addEventListener('touchend', onUserGesture, true);
  window.addEventListener('keydown', onUserGesture, true);

  document.addEventListener('visibilitychange', function () {
    if (engine && engine.ctx.state !== 'running' && engine.ctx.state !== 'closed' && anyHookedPlaying()) {
      engine.ctx.resume().catch(function () {});
    }
  });

  function scanExistingMedia() {
    var list = document.querySelectorAll('video, audio');
    for (var i = 0; i < list.length; i++) {
      if (!list[i].paused) tryHook(list[i]);
    }
  }

  // ─────────────────────────────────────────────────────────────────────────
  // Frame sync: top frame owns the UI, iframes (embedded players) follow it.
  // ─────────────────────────────────────────────────────────────────────────

  var frameStatus = new Map();

  function snapshot() {
    return {
      enabled: settings.enabled,
      preset: settings.preset,
      customBands: settings.customBands.slice(),
      psychoBass: settings.psychoBass,
      psychoStrength: settings.psychoStrength,
      disabledSites: settings.disabledSites,
      limiter: settings.limiter,
      loudnessMb: settings.loudnessMb,
      spatial: settings.spatial,
      spatialPreset: settings.spatialPreset,
      spatialWidth: settings.spatialWidth,
      spatialReverb: settings.spatialReverb,
      topHost: topHost()
    };
  }

  function forwardToChildren(payload) {
    for (var i = 0; i < window.frames.length; i++) {
      try { window.frames[i].postMessage(payload, '*'); } catch (_) {}
    }
  }

  function broadcastSettings() {
    forwardToChildren({ __yueEq: 1, type: 'settings', s: snapshot() });
  }

  function adoptRemoteSettings(s) {
    if (!s || typeof s !== 'object') return;
    if (typeof s.enabled === 'boolean') settings.enabled = s.enabled;
    if (typeof s.preset === 'string' && (s.preset === CUSTOM_ID || findPreset(s.preset))) settings.preset = s.preset;
    if (Array.isArray(s.customBands)) settings.customBands = parseBands(s.customBands);
    if (typeof s.psychoBass === 'boolean') settings.psychoBass = s.psychoBass;
    if (typeof s.psychoStrength === 'number' && isFinite(s.psychoStrength)) settings.psychoStrength = clamp(s.psychoStrength, 0.1, 1.0);
    if (typeof s.disabledSites === 'string') settings.disabledSites = s.disabledSites;
    if (typeof s.limiter === 'boolean') settings.limiter = s.limiter;
    if (typeof s.loudnessMb === 'number' && isFinite(s.loudnessMb)) settings.loudnessMb = clamp(s.loudnessMb, 0, LOUDNESS_MAX_MB);
    if (typeof s.spatial === 'boolean') settings.spatial = s.spatial;
    if (typeof s.spatialPreset === 'string' && findSpatial(s.spatialPreset)) settings.spatialPreset = s.spatialPreset;
    if (typeof s.spatialWidth === 'number' && isFinite(s.spatialWidth)) settings.spatialWidth = clamp(s.spatialWidth, 0, 1000);
    if (typeof s.spatialReverb === 'number') settings.spatialReverb = findReverb(s.spatialReverb).id;
    if (typeof s.topHost === 'string' && s.topHost) remoteTopHost = s.topHost;
    applyEngine();
  }

  function reportStatus() {
    if (IS_TOP) {
      updateStatusUi();
      return;
    }
    try {
      window.top.postMessage({ __yueEq: 1, type: 'status', hooked: hookedList.length, skipped: skippedCount }, '*');
    } catch (_) {}
  }

  window.addEventListener('message', function (e) {
    var d = e.data;
    if (!d || d[MSG_TAG] !== 1) return;
    if (d.type === 'settings' && !IS_TOP && e.source === window.parent) {
      adoptRemoteSettings(d.s);
      forwardToChildren(d);
    } else if (d.type === 'hello' && IS_TOP && e.source) {
      try { e.source.postMessage({ __yueEq: 1, type: 'settings', s: snapshot() }, '*'); } catch (_) {}
    } else if (d.type === 'status' && IS_TOP && e.source) {
      frameStatus.set(e.source, {
        hooked: Math.max(0, d.hooked | 0),
        skipped: Math.max(0, d.skipped | 0)
      });
      updateStatusUi();
    }
  });

  if (!IS_TOP) {
    try { window.top.postMessage({ __yueEq: 1, type: 'hello' }, '*'); } catch (_) {}
  }

  function totals() {
    var h = hookedList.length;
    var s = skippedCount;
    frameStatus.forEach(function (v, win) {
      if (win && win.closed) return;
      h += v.hooked;
      s += v.skipped;
    });
    return { hooked: h, skipped: s };
  }

  function onSettingsChanged() {
    applyEngine();
    broadcastSettings();
    if (!isBypassed()) scanExistingMedia();
    renderSheet();
    updateFab();
  }

  // ─────────────────────────────────────────────────────────────────────────
  // UI (top frame only)
  // ─────────────────────────────────────────────────────────────────────────

  if (!IS_TOP) {
    document.addEventListener('DOMContentLoaded', scanExistingMedia);
    return;
  }

  // Yue design tokens (vn.tp.yue.ui.YueTheme). Yue may pass the live palette via GM_info.yueTheme;
  // otherwise fall back to Yue's default "Theo hệ thống" palettes with the Thiên Thanh accent.
  var YUE_FALLBACK = {
    followSystem: true,
    light: { bg: '#F4F6F8', surface: '#FFFFFF', pillBg: '#ECEFF2', divider: '#E2E6EB', textPrimary: '#1A1D21', textSecondary: '#636B75', accent: '#1A6E7A', accentSoft: '#E2F2F4', isDark: false },
    dark: { bg: '#141619', surface: '#20242A', pillBg: '#292E36', divider: '#333942', textPrimary: '#EDF0F4', textSecondary: '#9AA3AE', accent: '#7BD1D8', accentSoft: '#173A3F', isDark: true }
  };
  var HEX_RE = /^#[0-9a-fA-F]{6}$/;
  var TOKEN_KEYS = ['bg', 'surface', 'pillBg', 'divider', 'textPrimary', 'textSecondary', 'accent', 'accentSoft'];

  function validPalette(p) {
    if (!p || typeof p !== 'object') return false;
    for (var i = 0; i < TOKEN_KEYS.length; i++) if (!HEX_RE.test(String(p[TOKEN_KEYS[i]] || ''))) return false;
    return true;
  }

  function yueThemeSource() {
    var t = null;
    try { t = GM_info && GM_info.yueTheme; } catch (_) {}
    if (t && validPalette(t.light) && validPalette(t.dark)) return t;
    return YUE_FALLBACK;
  }

  var themeSrc = yueThemeSource();
  var darkMq = window.matchMedia ? window.matchMedia('(prefers-color-scheme: dark)') : null;

  function currentPalette() {
    if (themeSrc.followSystem) return darkMq && darkMq.matches ? themeSrc.dark : themeSrc.light;
    return themeSrc.active === 'dark' ? themeSrc.dark : themeSrc.light;
  }

  function hexRgb(hex) {
    var n = parseInt(hex.slice(1), 16);
    return [(n >> 16) & 255, (n >> 8) & 255, n & 255];
  }
  function rgba(hex, alpha255) {
    var c = hexRgb(hex);
    return 'rgba(' + c[0] + ',' + c[1] + ',' + c[2] + ',' + (alpha255 / 255).toFixed(3) + ')';
  }
  // YueTheme.contrastOn: perceived brightness >= 0.54 → dark ink, else white
  function contrastOn(hex) {
    var c = hexRgb(hex);
    var b = (0.299 * c[0] + 0.587 * c[1] + 0.114 * c[2]) / 255;
    return b >= 0.54 ? '#11161C' : '#FFFFFF';
  }

  function paletteVars(p) {
    var dark = p.isDark === true || p.isDark === 'true';
    return [
      '--y-bg:' + p.bg, '--y-surface:' + p.surface, '--y-pill:' + p.pillBg, '--y-divider:' + p.divider,
      '--y-text:' + p.textPrimary, '--y-sub:' + p.textSecondary, '--y-accent:' + p.accent, '--y-accent-soft:' + p.accentSoft,
      '--y-on-accent:' + contrastOn(p.accent),
      // YueTheme.tintSwitch
      '--y-sw-track-on:' + rgba(p.accent, 118),
      '--y-sw-thumb-off:' + (dark ? '#D4DBE4' : '#FFFFFF'),
      '--y-sw-track-off:' + rgba(p.textSecondary, dark ? 82 : 68),
      '--y-sheet-border:' + (dark ? p.divider : 'transparent'),
      '--y-ripple:' + (dark ? 'rgba(255,255,255,0.15)' : 'rgba(0,0,0,0.086)'),
      '--y-grid:' + rgba(p.textSecondary, 46),
      '--y-curve-fill:' + rgba(p.accent, 30)
    ].join(';');
  }

  var CSS = [
    ':host { all: initial; }',
    '* { box-sizing: border-box; -webkit-tap-highlight-color: transparent; }',
    '.root { font-family: Roboto, "Google Sans", "Noto Sans", system-ui, sans-serif; color: var(--y-text); font-size: 13.5px; line-height: 1.35; -webkit-font-smoothing: antialiased; }',
    // Floating entry button
    '.fab { position: fixed; right: 16px; bottom: 142px; z-index: 2147483640; width: 46px; height: 46px; border-radius: 16px; background: var(--y-surface); color: var(--y-accent); border: 0.8px solid var(--y-divider); box-shadow: 0 6px 18px rgba(0,0,0,0.18); display: none; align-items: center; justify-content: center; cursor: pointer; padding: 0; }',
    '.fab.is-off { color: var(--y-sub); }',
    // createBottomDialog
    '.scrim { position: fixed; inset: 0; z-index: 2147483647; background: rgba(0,0,0,0.48); display: flex; align-items: flex-end; justify-content: center; padding: 0 10px 10px; animation: y-fade 0.18s ease-out; }',
    '.sheet { width: 100%; max-width: 520px; max-height: 80vh; display: flex; flex-direction: column; background: var(--y-surface); border: 0.8px solid var(--y-sheet-border); border-radius: 24px; box-shadow: 0 10px 28px rgba(0,0,0,0.22); padding: 10px 0 12px; overflow: hidden; animation: y-rise 0.22s cubic-bezier(0.2, 0.8, 0.2, 1); }',
    '.handle { width: 36px; height: 4px; border-radius: 3px; background: var(--y-divider); margin: 0 auto 10px; flex-shrink: 0; }',
    '.scroll { overflow-y: auto; padding: 0 16px 4px; overscroll-behavior: contain; }',
    '@keyframes y-fade { from { opacity: 0; } to { opacity: 1; } }',
    '@keyframes y-rise { from { transform: translateY(24px); opacity: 0.6; } to { transform: none; opacity: 1; } }',
    // Header (showExtensionCustomSettingsSheet)
    '.head { display: flex; align-items: center; gap: 10px; padding-bottom: 12px; }',
    '.head-ic { width: 36px; height: 36px; border-radius: 11px; background: var(--y-accent-soft); color: var(--y-accent); display: flex; align-items: center; justify-content: center; flex-shrink: 0; }',
    '.head-tx { flex: 1; min-width: 0; }',
    '.title { font-size: 15.5px; font-weight: 500; color: var(--y-text); white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }',
    '.subtitle { font-size: 11.5px; color: var(--y-sub); margin-top: 1px; }',
    '.sec { font-size: 12px; font-weight: 500; color: var(--y-sub); padding: 6px 0 6px; }',
    '.box { background: var(--y-pill); border-radius: 16px; padding: 10px 12px 10px 14px; margin-bottom: 8px; }',
    '.status { background: var(--y-pill); border-radius: 14px; padding: 12px 14px; font-size: 13px; color: var(--y-sub); margin-bottom: 10px; }',
    '.note { font-size: 11.5px; color: var(--y-sub); line-height: 1.45; }',
    '.row { display: flex; align-items: center; justify-content: space-between; gap: 12px; min-height: 32px; }',
    '.row + .row { margin-top: 4px; }',
    '.row-label { font-size: 13.5px; color: var(--y-text); font-weight: 500; }',
    // Presets
    '.grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 8px; margin-bottom: 8px; }',
    '.preset { position: relative; text-align: left; border: none; background: var(--y-pill); color: var(--y-text); border-radius: 16px; padding: 10px 12px; cursor: pointer; font: inherit; overflow: hidden; }',
    '.preset:active { background-image: linear-gradient(var(--y-ripple), var(--y-ripple)); }',
    '.preset.is-on { background: var(--y-accent-soft); }',
    '.preset .pn { display: block; font-size: 13.5px; font-weight: 500; color: var(--y-text); padding-right: 18px; }',
    '.preset.is-on .pn { color: var(--y-accent); }',
    '.preset .ps { display: block; font-size: 11.5px; color: var(--y-sub); margin-top: 2px; }',
    '.preset .ck { position: absolute; top: 9px; right: 9px; color: var(--y-accent); display: none; }',
    '.preset.is-on .ck { display: block; }',
    // Curve
    '.curve { display: block; width: 100%; height: 112px; }',
    '.meta { display: flex; justify-content: space-between; gap: 8px; font-size: 11px; color: var(--y-sub); font-variant-numeric: tabular-nums; margin-top: 4px; }',
    // Android DeviceDefault Switch tinted like YueTheme.tintSwitch
    '.sw { -webkit-appearance: none; appearance: none; position: relative; width: 38px; height: 24px; margin: 0; flex-shrink: 0; cursor: pointer; background: none; border: none; outline: none; }',
    '.sw::before { content: ""; position: absolute; left: 2px; right: 2px; top: 5px; height: 14px; border-radius: 7px; background: var(--y-sw-track-off); transition: background 0.15s; }',
    '.sw::after { content: ""; position: absolute; left: 0; top: 2px; width: 20px; height: 20px; border-radius: 50%; background: var(--y-sw-thumb-off); box-shadow: 0 1px 3px rgba(0,0,0,0.32); transition: transform 0.15s, background 0.15s; }',
    '.sw:checked::before { background: var(--y-sw-track-on); }',
    '.sw:checked::after { background: var(--y-accent); transform: translateX(18px); }',
    '.sw:disabled { opacity: 0.4; }',
    // Android SeekBar tinted like YueTheme.tintSeekBar
    '.sk { -webkit-appearance: none; appearance: none; width: 100%; height: 28px; margin: 0; background: transparent; cursor: pointer; --p: 50%; }',
    '.sk::-webkit-slider-runnable-track { height: 2px; border-radius: 1px; background: linear-gradient(to right, var(--y-accent) var(--p), var(--y-divider) var(--p)); }',
    '.sk::-webkit-slider-thumb { -webkit-appearance: none; width: 16px; height: 16px; margin-top: -7px; border-radius: 50%; background: var(--y-accent); border: none; }',
    '.sk:active::-webkit-slider-thumb { box-shadow: 0 0 0 9px var(--y-accent-soft); }',
    '.sk:disabled { opacity: 0.4; }',
    '.band { display: grid; grid-template-columns: 54px 1fr 52px; align-items: center; gap: 8px; font-size: 12px; color: var(--y-sub); font-variant-numeric: tabular-nums; }',
    '.band .bv { text-align: right; color: var(--y-text); }',
    // Buttons (YueTheme.ripple pills)
    '.btn { border: none; border-radius: 14px; padding: 9px 14px; font: inherit; font-size: 13px; font-weight: 500; cursor: pointer; background: var(--y-surface); color: var(--y-text); }',
    '.btn:active { background-image: linear-gradient(var(--y-ripple), var(--y-ripple)); }',
    '.dim.is-bypassed, .dim2.is-off { opacity: 0.45; pointer-events: none; }',
    // Choice chips (Yue pill buttons)
    '.chips { display: flex; flex-wrap: wrap; gap: 6px; margin: 6px 0 8px; }',
    '.chip { border: none; border-radius: 999px; padding: 7px 12px; font: inherit; font-size: 12.5px; font-weight: 500; cursor: pointer; background: var(--y-surface); color: var(--y-text); }',
    '.chip:active { background-image: linear-gradient(var(--y-ripple), var(--y-ripple)); }',
    '.chip.is-on { background: var(--y-accent); color: var(--y-on-accent); }',
    '.chip:disabled { opacity: 0.4; }',
    '.box .grid .preset { background: var(--y-surface); }',
    '.box .grid .preset.is-on { background: var(--y-accent-soft); }',
    '.meter { font-size: 11.5px; color: var(--y-sub); font-variant-numeric: tabular-nums; margin-top: 4px; }'
  ].join('\n');

  // YueIcons (Lucide 24×24, stroke 1.65)
  var ICON_SLIDERS = 'M4 6.5H10M14 6.5H20M10 4.5V8.5M4 12H14M18 12H20M14 10V14M4 17.5H7M11 17.5H20M7 15.5V19.5';
  var ICON_CHECK = 'M5 12.5L9.5 17L19 7.5';
  var SVG_NS = 'http://www.w3.org/2000/svg';

  function svgEl(tag, attrs) {
    var n = document.createElementNS(SVG_NS, tag);
    for (var k in attrs) n.setAttribute(k, attrs[k]);
    return n;
  }

  function yueIcon(path, size) {
    var svg = svgEl('svg', { width: String(size), height: String(size), viewBox: '0 0 24 24', fill: 'none', stroke: 'currentColor', 'stroke-width': '1.65', 'stroke-linecap': 'round', 'stroke-linejoin': 'round' });
    svg.appendChild(svgEl('path', { d: path }));
    return svg;
  }

  function el(tag, cls, text) {
    var n = document.createElement(tag);
    if (cls) n.className = cls;
    if (text !== undefined) n.textContent = text;
    return n;
  }

  var ui = { host: null, root: null, fab: null, scrim: null, scroll: null, status: null, meter: null, spatialGroup: null };

  function ensureHost() {
    if (ui.host && ui.host.isConnected) return true;
    var parent = document.body || document.documentElement;
    if (!parent) return false;
    var host = document.createElement('yue-eq-ui');
    host.style.cssText = 'all: initial; position: static;';
    var shadow = host.attachShadow({ mode: 'closed' });
    var style = document.createElement('style');
    style.textContent = CSS;
    shadow.appendChild(style);
    var root = el('div', 'root');
    shadow.appendChild(root);
    parent.appendChild(host);
    ui.host = host;
    ui.root = root;
    applyPalette();
    return true;
  }

  function applyPalette() {
    if (ui.root) ui.root.style.cssText = paletteVars(currentPalette());
  }

  if (darkMq && themeSrc.followSystem) {
    var onScheme = function () { applyPalette(); if (ui.scrim) renderSheet(); };
    if (darkMq.addEventListener) darkMq.addEventListener('change', onScheme);
    else if (darkMq.addListener) darkMq.addListener(onScheme);
  }

  function buildCurve(bands, bbDb, spatialEq) {
    var W = 320, H = 112;
    var samples = [];
    var peakAbs = 0;
    for (var i = 0; i <= 120; i++) {
      var fq = 20 * Math.pow(1000, i / 120);
      var db = responseDb(fq, bands, bbDb, spatialEq);
      samples.push([fq, db]);
      if (Math.abs(db) > peakAbs) peakAbs = Math.abs(db);
    }
    var range = Math.max(12, Math.ceil(peakAbs + 2));
    function xOf(f) { return (Math.log(f / 20) / Math.log(1000)) * W; }
    function yOf(d) { return H / 2 - (clamp(d, -range, range) / range) * (H / 2 - 6); }
    var svg = svgEl('svg', { 'class': 'curve', viewBox: '0 0 ' + W + ' ' + H, preserveAspectRatio: 'none' });
    ISO_FREQS.forEach(function (f) {
      svg.appendChild(svgEl('line', { x1: xOf(f), x2: xOf(f), y1: 0, y2: H, stroke: 'var(--y-grid)', 'stroke-width': '0.6', 'vector-effect': 'non-scaling-stroke' }));
    });
    svg.appendChild(svgEl('line', { x1: 0, x2: W, y1: yOf(0), y2: yOf(0), stroke: 'var(--y-grid)', 'stroke-width': '1', 'vector-effect': 'non-scaling-stroke' }));
    var pts = samples.map(function (s) { return xOf(s[0]).toFixed(1) + ',' + yOf(s[1]).toFixed(1); });
    svg.appendChild(svgEl('polygon', { points: '0,' + yOf(0).toFixed(1) + ' ' + pts.join(' ') + ' ' + W + ',' + yOf(0).toFixed(1), fill: 'var(--y-curve-fill)', stroke: 'none' }));
    svg.appendChild(svgEl('polyline', { points: pts.join(' '), fill: 'none', stroke: 'var(--y-accent)', 'stroke-width': '2', 'stroke-linejoin': 'round', 'stroke-linecap': 'round', 'vector-effect': 'non-scaling-stroke' }));
    return svg;
  }

  function fmtDb(v) {
    var r = Math.round(v * 10) / 10;
    return (r > 0 ? '+' : r < 0 ? '−' : '') + Math.abs(r) + ' dB';
  }

  function fmtHz(f) { return f >= 1000 ? (f / 1000) + ' kHz' : f + ' Hz'; }

  function statusText() {
    if (!settings.enabled) return 'Yue EQ đang tắt. Âm thanh trên trang được phát nguyên gốc.';
    if (isSiteDisabled()) return 'Yue EQ đang tắt trên ' + topHost() + '.';
    var t = totals();
    var parts = [];
    if (t.hooked > 0) parts.push('Đang xử lý ' + t.hooked + ' nguồn âm thanh');
    else parts.push('Chưa có nguồn âm thanh nào đang phát. Hãy phát video hoặc nhạc trên trang');
    if (t.skipped > 0) parts.push(t.skipped + ' nguồn bị bỏ qua vì phát từ tên miền khác không cho phép xử lý âm thanh (để tránh mất tiếng)');
    return parts.join(' · ') + '.';
  }

  function updateStatusUi() {
    if (ui.status) ui.status.textContent = statusText();
    updateFab();
  }

  function makeSwitch(checked, label, onChange) {
    var cb = el('input', 'sw');
    cb.type = 'checkbox';
    cb.checked = checked;
    cb.setAttribute('aria-label', label);
    cb.addEventListener('change', function () { onChange(cb.checked); });
    return cb;
  }

  function switchRow(parent, label, checked, onChange) {
    var row = el('label', 'row');
    row.appendChild(el('span', 'row-label', label));
    row.appendChild(makeSwitch(checked, label, onChange));
    parent.appendChild(row);
  }

  function makeSeek(min, max, step, value, onInput, onCommit) {
    var inp = el('input', 'sk');
    inp.type = 'range';
    inp.min = String(min);
    inp.max = String(max);
    inp.step = String(step);
    inp.value = String(value);
    function paint() {
      var pct = ((parseFloat(inp.value) - min) / (max - min)) * 100;
      inp.style.setProperty('--p', pct.toFixed(2) + '%');
    }
    paint();
    inp.addEventListener('input', function () { paint(); onInput(parseFloat(inp.value)); });
    if (onCommit) inp.addEventListener('change', function () { onCommit(parseFloat(inp.value)); });
    return inp;
  }

  function chip(label, on, onClick) {
    var b = el('button', 'chip' + (on ? ' is-on' : ''), label);
    b.type = 'button';
    b.setAttribute('aria-pressed', on ? 'true' : 'false');
    b.addEventListener('click', onClick);
    return b;
  }

  function applySpatialPreset(sp) {
    // AudioEffectManager.applySpatialPreset: preset sets Virtualizer, Reverb and enables 3D
    settings.spatial = true;
    settings.spatialPreset = sp.id;
    settings.spatialWidth = sp.virt;
    settings.spatialReverb = sp.reverb;
    persist('spatial_enabled', true);
    persist('spatial_preset', sp.id);
    persist('spatial_width', String(sp.virt));
    persist('spatial_reverb', String(sp.reverb));
    onSettingsChanged();
  }

  function renderSpatial(parent) {
    parent.appendChild(el('div', 'sec', 'Âm vòm 3D'));
    var box = el('div', 'box');
    switchRow(box, 'Không gian âm vòm 3D', settings.spatial, function (v) {
      settings.spatial = v;
      persist('spatial_enabled', v);
      onSettingsChanged();
    });
    var cur = findSpatial(settings.spatialPreset) || findSpatial(SPATIAL_DEFAULT_ID);
    if (!ui.spatialGroup) ui.spatialGroup = cur.group;
    var inner = el('div', 'dim2' + (settings.spatial ? '' : ' is-off'));
    var chips = el('div', 'chips');
    SPATIAL_GROUPS.forEach(function (g) {
      chips.appendChild(chip(g.name, ui.spatialGroup === g.id, function () {
        ui.spatialGroup = g.id;
        renderSheet();
      }));
    });
    inner.appendChild(chips);
    var grid = el('div', 'grid');
    SPATIAL_PRESETS.filter(function (p) { return p.group === ui.spatialGroup; }).forEach(function (p) {
      var on = settings.spatialPreset === p.id;
      var b = el('button', 'preset' + (on ? ' is-on' : ''));
      b.type = 'button';
      b.setAttribute('aria-pressed', on ? 'true' : 'false');
      b.appendChild(el('span', 'pn', p.name));
      b.appendChild(el('span', 'ps', p.sub));
      var ck = el('span', 'ck');
      ck.appendChild(yueIcon(ICON_CHECK, 16));
      b.appendChild(ck);
      b.addEventListener('click', function () { applySpatialPreset(p); });
      grid.appendChild(b);
    });
    inner.appendChild(grid);

    var wRow = el('div', 'band');
    wRow.appendChild(el('span', '', 'Độ rộng'));
    var wVal = el('span', 'bv', Math.round(settings.spatialWidth / 10) + '%');
    wRow.appendChild(makeSeek(0, 1000, 10, settings.spatialWidth, function (v) {
      settings.spatialWidth = clamp(v, 0, 1000);
      wVal.textContent = Math.round(settings.spatialWidth / 10) + '%';
      applyEngine();
      broadcastSettings();
    }, function () {
      persist('spatial_width', String(settings.spatialWidth));
    }));
    wRow.appendChild(wVal);
    inner.appendChild(wRow);

    var rvLabel = el('div', 'note', 'Không gian vang');
    rvLabel.style.marginTop = '6px';
    inner.appendChild(rvLabel);
    var rvChips = el('div', 'chips');
    REVERBS.forEach(function (rv) {
      rvChips.appendChild(chip(rv.name, settings.spatialReverb === rv.id, function () {
        settings.spatialReverb = rv.id;
        persist('spatial_reverb', String(rv.id));
        onSettingsChanged();
      }));
    });
    inner.appendChild(rvChips);
    inner.appendChild(el('div', 'note', 'Mở rộng âm trường stereo, thêm độ vang và độ sâu tiếng trầm. Nghe rõ nhất bằng tai nghe hoặc khi cầm ngang máy. Âm thanh mono sẽ không rộng thêm.'));
    box.appendChild(inner);
    parent.appendChild(box);
  }

  function renderLoudness(parent) {
    parent.appendChild(el('div', 'sec', 'Âm lượng & chống rè'));
    var box = el('div', 'box');
    var loudOn = settings.loudnessMb > 0;
    switchRow(box, 'Bù âm lượng' + (loudOn ? ' (+' + (settings.loudnessMb / 100) + ' dB)' : ''), loudOn, function (v) {
      settings.loudnessMb = v ? LOUDNESS_DEFAULT_ON_MB : 0;
      persist('loudness_gain_mb', String(settings.loudnessMb));
      onSettingsChanged();
    });
    var chips = el('div', 'chips');
    LOUDNESS_OPTIONS_MB.forEach(function (mb) {
      var c = chip('+' + (mb / 100) + ' dB', settings.loudnessMb === mb, function () {
        settings.loudnessMb = mb;
        persist('loudness_gain_mb', String(mb));
        onSettingsChanged();
      });
      c.disabled = !loudOn;
      chips.appendChild(c);
    });
    box.appendChild(chips);
    var ln = el('div', 'note', 'Kéo âm lượng lên đều hơn cho video hoặc bản thu nhỏ tiếng. Bộ chống rè đỉnh giữ cho tiếng không bị vỡ khi tăng.');
    ln.style.marginBottom = '8px';
    box.appendChild(ln);

    switchRow(box, 'Chống rè đỉnh (True Peak)', settings.limiter, function (v) {
      settings.limiter = v;
      persist('limiter_enabled', v);
      onSettingsChanged();
    });
    box.appendChild(el('div', 'note', 'Ngưỡng an toàn −0,8 dB, dò cả đỉnh nằm giữa các mẫu (lấy mẫu 4×) để chặn vỡ tiếng khi tăng bass, EQ hoặc âm lượng.'));
    ui.meter = el('div', 'meter');
    box.appendChild(ui.meter);
    updateMeterUi();
    parent.appendChild(box);
  }

  function updateMeterUi() {
    if (typeof ui === 'undefined' || !ui || !ui.meter) return;
    var txt;
    if (!engine) txt = 'Chưa có âm thanh đi qua bộ xử lý.';
    else if (engine.tpState === 'loading') txt = 'Đang khởi động bộ chống rè…';
    else if (engine.tpState === 'fallback') txt = 'Trang này chặn bộ xử lý true peak, đang dùng bộ giới hạn dự phòng.';
    else if (!settings.limiter || isBypassed()) txt = 'Bộ chống rè đang tắt.';
    else {
      var m = engine.meter;
      if (!m || m.peakDb < -90) txt = 'True peak 4× đang hoạt động.';
      else {
        var gr = Math.round(-m.grDb * 10) / 10;
        txt = 'Đỉnh vào ' + fmtDb(m.peakDb).replace(' dB', ' dBTP') + ' · ' + (gr >= 0.1 ? 'đang giảm ' + gr + ' dB' : 'không cần giảm');
      }
    }
    if (ui.meter.textContent !== txt) ui.meter.textContent = txt;
  }

  function renderSheet() {
    if (!ui.scroll) return;
    var col = ui.scroll;
    var scrollTop = col.scrollTop;
    while (col.firstChild) col.removeChild(col.firstChild);

    // Header
    var head = el('div', 'head');
    var ic = el('div', 'head-ic');
    ic.appendChild(yueIcon(ICON_SLIDERS, 20));
    head.appendChild(ic);
    var tx = el('div', 'head-tx');
    tx.appendChild(el('div', 'title', 'Yue EQ'));
    tx.appendChild(el('div', 'subtitle', 'Âm thanh loa ngoài · ' + topHost()));
    head.appendChild(tx);
    head.appendChild(makeSwitch(settings.enabled, 'Bật Yue EQ', function (v) {
      settings.enabled = v;
      persist('eq_enabled', v);
      onSettingsChanged();
    }));
    col.appendChild(head);

    ui.status = el('div', 'status', statusText());
    col.appendChild(ui.status);

    var dim = el('div', 'dim' + (isBypassed() ? ' is-bypassed' : ''));
    col.appendChild(dim);

    // Response curve
    var bands = effectivePeqBands();
    var bb = bassBoostDb(effectiveBassBoostStrength());
    var on3d = spatialActive();
    var curveBox = el('div', 'box');
    curveBox.appendChild(buildCurve(bands, bb, on3d ? activeSpatialEqDb() : null));
    var meta = el('div', 'meta');
    meta.appendChild(el('span', '', '20 Hz'));
    meta.appendChild(el('span', '', 'Khuếch đại đầu vào ' + fmtDb(effectivePreampDb()) + (bb ? ' · Bass Boost ' + fmtDb(bb) : '') + (on3d ? ' · Vòm 3D' : '')));
    meta.appendChild(el('span', '', '20 kHz'));
    curveBox.appendChild(meta);
    dim.appendChild(curveBox);

    // Presets
    dim.appendChild(el('div', 'sec', 'Preset loa ngoài'));
    if (on3d) {
      var n3d = el('div', 'note', 'Âm vòm 3D đang bật nên dùng đường cong EQ riêng của preset 3D. Tắt Âm vòm 3D để dùng lại preset loa ngoài.');
      n3d.style.padding = '0 2px 6px';
      dim.appendChild(n3d);
    }
    var eqWrap = el('div', 'dim2' + (on3d ? ' is-off' : ''));
    dim.appendChild(eqWrap);
    var grid = el('div', 'grid');
    PRESETS.concat([{ id: CUSTOM_ID, nameVi: 'Tùy chỉnh', sub: '10 băng tự chỉnh', desc: '' }]).forEach(function (p) {
      var on = settings.preset === p.id;
      var b = el('button', 'preset' + (on ? ' is-on' : ''));
      b.type = 'button';
      b.setAttribute('aria-pressed', on ? 'true' : 'false');
      b.appendChild(el('span', 'pn', p.nameVi));
      b.appendChild(el('span', 'ps', p.sub));
      var ck = el('span', 'ck');
      ck.appendChild(yueIcon(ICON_CHECK, 16));
      b.appendChild(ck);
      b.addEventListener('click', function () {
        if (settings.preset === p.id) return;
        settings.preset = p.id;
        persist('eq_preset', p.id);
        onSettingsChanged();
      });
      grid.appendChild(b);
    });
    eqWrap.appendChild(grid);
    var active = findPreset(settings.preset);
    if (active && active.desc) {
      var descBox = el('div', 'note', active.desc);
      descBox.style.padding = '0 2px 6px';
      eqWrap.appendChild(descBox);
    }

    // Custom 10-band
    if (settings.preset === CUSTOM_ID) {
      var customBox = el('div', 'box');
      ISO_FREQS.forEach(function (f, idx) {
        var row = el('div', 'band');
        row.appendChild(el('span', '', fmtHz(f)));
        var val = el('span', 'bv', fmtDb(settings.customBands[idx]));
        row.appendChild(makeSeek(-PEQ_GAIN_LIMIT, PEQ_GAIN_LIMIT, 0.5, settings.customBands[idx], function (v) {
          settings.customBands[idx] = v;
          val.textContent = fmtDb(v);
          applyEngine();
          broadcastSettings();
        }, function () {
          persist('eq_custom_bands', JSON.stringify(settings.customBands));
          renderSheet();
        }));
        row.appendChild(val);
        customBox.appendChild(row);
      });
      var resetRow = el('div', 'row');
      resetRow.style.marginTop = '6px';
      resetRow.appendChild(el('span', 'note', 'Khuếch đại đầu vào tự giảm theo băng tăng cao nhất để chống vỡ tiếng.'));
      var resetBtn = el('button', 'btn', 'Đặt lại');
      resetBtn.type = 'button';
      resetBtn.addEventListener('click', function () {
        settings.customBands = [0, 0, 0, 0, 0, 0, 0, 0, 0, 0];
        persist('eq_custom_bands', JSON.stringify(settings.customBands));
        onSettingsChanged();
      });
      resetRow.appendChild(resetBtn);
      customBox.appendChild(resetRow);
      eqWrap.appendChild(customBox);
    }

    // Psycho Bass
    dim.appendChild(el('div', 'sec', 'Psycho Bass'));
    var pbBox = el('div', 'box');
    switchRow(pbBox, 'Tạo hài âm trầm cho loa nhỏ', settings.psychoBass, function (v) {
      settings.psychoBass = v;
      persist('psycho_bass_enabled', v);
      onSettingsChanged();
    });
    var pbRow = el('div', 'band');
    pbRow.appendChild(el('span', '', 'Độ mạnh'));
    var pbVal = el('span', 'bv', Math.round(settings.psychoStrength * 100) + '%');
    var pbSeek = makeSeek(0.1, 1, 0.01, settings.psychoStrength, function (v) {
      settings.psychoStrength = clamp(v, 0.1, 1.0);
      pbVal.textContent = Math.round(settings.psychoStrength * 100) + '%';
      applyEngine();
      broadcastSettings();
    }, function () {
      persist('psycho_bass_strength', String(settings.psychoStrength));
    });
    pbSeek.disabled = !settings.psychoBass;
    pbRow.appendChild(pbSeek);
    pbRow.appendChild(pbVal);
    pbBox.appendChild(pbRow);
    pbBox.appendChild(el('div', 'note', 'Tách dải dưới 110 Hz, tạo hài âm bậc 2–3 rồi trộn lại ở 65–250 Hz để loa điện thoại nghe ra tiếng trầm.'));
    dim.appendChild(pbBox);

    renderSpatial(dim);
    renderLoudness(dim);

    // This site
    col.appendChild(el('div', 'sec', 'Trang này'));
    var siteBox = el('div', 'box');
    switchRow(siteBox, 'Tắt EQ trên trang này', isSiteDisabled(), function (v) {
      var list = siteList().filter(function (h) { return h !== topHost(); });
      if (v) list.push(topHost());
      settings.disabledSites = list.join(',');
      persist('disabled_sites', settings.disabledSites);
      onSettingsChanged();
    });
    switchRow(siteBox, 'Hiện nút EQ nổi khi có âm thanh', settings.showFab, function (v) {
      settings.showFab = v;
      persist('show_fab_button', v);
      updateFab();
    });
    var siteNote = el('div', 'note', 'Nếu trang bị mất tiếng sau khi bật EQ, hãy tắt EQ cho trang đó rồi tải lại trang.');
    siteNote.style.marginTop = '4px';
    siteBox.appendChild(siteNote);
    col.appendChild(siteBox);

    var about = el('div', 'note', 'Yue EQ được tối ưu cho trải nghiệm xem video và nghe nhạc trực tuyến ngay trên trình duyệt. Để thưởng thức âm thanh ở chất lượng cao nhất, bạn có thể dùng Nhạc Quán Neo – Tịch Phong Nhạc Quán, ứng dụng nghe nhạc chuyên dụng cùng thuộc hệ sinh thái Tịch Phong Thiên Sơn (夕风天山) với Yue Browser.');
    about.style.padding = '6px 2px 2px';
    col.appendChild(about);

    col.scrollTop = scrollTop;
  }

  function openSheet() {
    if (ui.scrim || !ensureHost()) return;
    var scrim = el('div', 'scrim');
    var sheet = el('div', 'sheet');
    sheet.setAttribute('role', 'dialog');
    sheet.setAttribute('aria-label', 'Yue EQ');
    sheet.appendChild(el('div', 'handle'));
    var scroll = el('div', 'scroll');
    sheet.appendChild(scroll);
    scrim.appendChild(sheet);
    scrim.addEventListener('click', function (e) { if (e.target === scrim) closeSheet(); });
    ui.root.appendChild(scrim);
    ui.scrim = scrim;
    ui.scroll = scroll;
    renderSheet();
  }

  function closeSheet() {
    if (ui.scrim && ui.scrim.parentNode) ui.scrim.parentNode.removeChild(ui.scrim);
    ui.scrim = null;
    ui.scroll = null;
    ui.status = null;
    ui.meter = null;
  }

  document.addEventListener('keydown', function (e) {
    if (e.key === 'Escape' && ui.scrim) closeSheet();
  }, true);

  function ensureFab() {
    if (ui.fab) return;
    if (!ensureHost()) return;
    var fab = el('button', 'fab');
    fab.type = 'button';
    fab.setAttribute('aria-label', 'Mở Yue EQ');
    fab.appendChild(yueIcon(ICON_SLIDERS, 22));
    fab.addEventListener('click', openSheet);
    ui.root.appendChild(fab);
    ui.fab = fab;
  }

  function updateFab() {
    var t = totals();
    var want = settings.showFab && (t.hooked > 0 || t.skipped > 0);
    if (want) ensureFab();
    if (!ui.fab) return;
    ui.fab.style.display = want ? 'flex' : 'none';
    ui.fab.classList.toggle('is-off', isBypassed());
  }

  function toggleEnabled() {
    settings.enabled = !settings.enabled;
    persist('eq_enabled', settings.enabled);
    onSettingsChanged();
  }

  GM_registerMenuCommand('Mở bộ chỉnh âm Yue EQ', openSheet);
  GM_registerMenuCommand('Bật / Tắt Yue EQ', toggleEnabled);

  function onReady() {
    scanExistingMedia();
    updateFab();
  }
  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', onReady);
  else onReady();
})();
