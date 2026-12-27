// ==UserScript==
// @name         Yue Voice — Đọc truyện và báo
// @namespace    https://doccosau.github.io/Yue-Browser/
// @version      1.5.1
// @description  Đọc to truyện chữ và bài báo trên mọi trang web. Hỗ trợ Gemini AI (dùng thẳng key từ A Yue, không cần nhập lại), giọng Microsoft Edge miễn phí (Hoài My, Nam Minh và hàng trăm giọng khác) hoặc giọng có sẵn trên máy. Tự sang chương mới, hẹn giờ tắt, tô sáng đoạn và từng từ đang đọc.
// @author       Yue Browser Official Team
// @icon         data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAGAAAABgCAYAAADimHc4AAABpUlEQVR42u3d0VFCMRBGYcnQhEVIYfIilfhkYzZhGdiAM1yEZP/cfOeZgd092SyBMBze3j+uLyijKQEBBIAAAkAAASCAABBAAAggAAQQAAIIAAEEgAAC0IfjTMF+f31ufuzpfJkip0PytZR7Cj6rkEgBzyx8uogoAT0LnyoiQsDIwqeJaCsXP+H128rJJ8RRsgU9kvCWLaP3808t4D/FeaQoo18vWkD1QSrxIBf5UUSv5BMPY8M6YMvqG1mglHjaisUfMcxjBCQWP0lC+Qyo3pd3fRK+tXpShuKtOHp2wVTfB2yU/vNHgV9T422rr/7qLmiJya40D1rF6p94e1vjJLwSbYU2T45PB+ytA/a6//fK75je3hXv60/ny7CFZAtaaQjPsj2NjLPtObkZ4msVwadKqIi/Va2cNAlV8RvCq52EQQABIIAAEEAACCCAABBAAAggACXEX85NvlirAwgAAWaAmRHRAffeepvtBxq94m8VScz+A41nxt9GJzH79fRnx3/wV4beBREAAggAAQSAAAJAAAEggAAQQAAIIAAEEAACCEAffgFNXZ5Ngy12ZwAAAABJRU5ErkJggg==
// @match        https://*/*
// @match        http://*/*
// @run-at       document-idle
// @noframes
// @grant        GM_tts
// @grant        GM_getValue
// @grant        GM_setValue
// @grant        GM_deleteValue
// @grant        GM_registerMenuCommand
// @grant        GM_addStyle
// ==/UserScript==

(function () {
  'use strict';

  if (typeof GM_tts === 'undefined' || !GM_tts || typeof GM_tts.speak !== 'function') {
    return;
  }

  function initPref(key, fallback) {
    var val = GM_getValue(key, undefined);
    if (val === undefined || val === null) {
      GM_setValue(key, fallback);
      return fallback;
    }
    return val;
  }

  function clamp(v, lo, hi) { return Math.min(hi, Math.max(lo, v)); }

  // ─────────────────────────────────────────────────────────────────────────
  // Settings (also editable in Yue's Extension Custom Settings sheet)
  // ─────────────────────────────────────────────────────────────────────────

  var SPEEDS = [1.0, 1.25, 1.5, 1.75, 2.0];

  // Voices checked against the live Edge list; used before the list loads and for "Tự động".
  var EDGE_AUTO_VOICES = {
    vi: 'vi-VN-HoaiMyNeural',
    zh: 'zh-CN-XiaoxiaoNeural',
    en: 'en-US-JennyNeural'
  };
  var EDGE_MULTILINGUAL = 'en-US-EmmaMultilingualNeural';
  var VOICE_NAMES = { HoaiMy: 'Hoài My', NamMinh: 'Nam Minh' };

  function getRate() {
    var r = parseFloat(initPref('tts_rate', '1.0'));
    return isFinite(r) ? clamp(r, 0.6, 2.2) : 1.0;
  }
  function getPitch() {
    var p = parseFloat(initPref('tts_pitch', '1.0'));
    return isFinite(p) ? clamp(p, 0.6, 1.6) : 1.0;
  }
  // Yue builds with the native Edge engine expose GM_tts.prefetch.
  function edgeSupported() { return typeof GM_tts.prefetch === 'function' && typeof GM_tts.getEdgeVoices === 'function'; }
  // Yue builds sharing A Yue's Gemini API key expose GM_tts.getAiStatus (raw key never enters JS).
  function aiSupported() { return typeof GM_tts.getAiStatus === 'function'; }
  function getEngine() {
    var e = String(initPref('voice_engine', edgeSupported() ? 'edge' : 'android'));
    if (e === 'azure') { e = 'edge'; GM_setValue('voice_engine', e); }
    if (e === 'gemini' && aiSupported()) return 'gemini';
    return e === 'edge' && edgeSupported() ? 'edge' : 'android';
  }
  function aiActive() { return getEngine() === 'gemini' && !!(sheetState.aiStatus && sheetState.aiStatus.available); }
  function getAndroidVoice() { return String(initPref('android_voice', '')); }
  function getEdgeVoicePref() {
    var v = String(initPref('edge_voice', 'auto'));
    return v === 'auto' || /^[A-Za-z0-9_-]{3,80}$/.test(v) ? v : 'auto';
  }
  function getEdgeFavs() {
    try {
      var list = JSON.parse(String(initPref('edge_favorites', '[]')));
      return Array.isArray(list) ? list.filter(function (x) { return /^[A-Za-z0-9_-]{3,80}$/.test(String(x)); }).slice(0, 24) : [];
    } catch (_) { return []; }
  }
  function setEdgeFavs(list) { GM_setValue('edge_favorites', JSON.stringify(list.slice(0, 24))); }
  function getEdgeFallback() { return !!initPref('edge_fallback_device', false); }
  function getWordHighlight() { return !!initPref('highlight_word', true); }
  function getAutoNext() { return !!initPref('auto_next_chapter', true); }
  function getHighlight() { return !!initPref('highlight_paragraph', true); }
  function getShowFab() { return !!initPref('show_fab_button', true); }
  function getSkipJunk() { return !!initPref('skip_junk_lines', true); }
  function getSleepMinutes() {
    var m = parseInt(initPref('sleep_minutes', '0'), 10);
    return isFinite(m) && m >= 0 ? m : 0;
  }

  function edgeActive() { return getEngine() === 'edge'; }

  // Edge pays per request (and each new request may need retries): send it longer chunks.
  function chunkTargetLen() {
    return edgeActive() ? 600 : 260;
  }

  var state = {
    playing: false,
    paused: false,
    chunks: [],
    index: 0,
    activeEl: null,
    sleepTimerId: null,
    missingWarned: false,
    notice: '',
    edgeError: '',      // last Edge failure; reading pauses until the user retries
    wordCursor: 0       // where the next spoken word is searched for in the paragraph text
  };

  var NOVEL_SELECTORS = [
    '#chapter-c', '.chapter-c', '#chapter-content', '.chapter-content',
    '.reading-content', '#content-chapter', '.box-chap', '#vungdoc',
    '.truyen', '#story-content', '.novel-content'
  ];
  var JUNK_LINE_RE = /^(bạn đang đọc truyện tại|nguồn:|chúc bạn đọc truyện|quảng cáo|advertisement|comment|bình luận|chia sẻ bài viết|ảnh:|photo:)/i;

  function isVisible(el) {
    if (!el || el.nodeType !== 1) return false;
    var st = window.getComputedStyle(el);
    return st && st.display !== 'none' && st.visibility !== 'hidden';
  }

  function findContentRoot() {
    for (var i = 0; i < NOVEL_SELECTORS.length; i++) {
      var found = document.querySelector(NOVEL_SELECTORS[i]);
      if (found && (found.innerText || '').trim().length > 260) {
        return { el: found, isNovel: true };
      }
    }
    var bestArticle = null;
    var bestArticleLen = 350;
    var articles = document.querySelectorAll('article, [role="main"], main, .fck_detail');
    for (var a = 0; a < articles.length; a++) {
      var alen = (articles[a].innerText || '').trim().length;
      if (alen > bestArticleLen) {
        bestArticleLen = alen;
        bestArticle = articles[a];
      }
    }
    if (bestArticle) return { el: bestArticle, isNovel: false };

    var candidates = document.querySelectorAll('div, section');
    var best = null;
    var bestLen = 350;
    for (var j = 0; j < candidates.length; j++) {
      var c = candidates[j];
      if (c.closest('nav, header, footer, aside')) continue;
      var ps = c.querySelectorAll(':scope > p');
      if (ps.length < 3) continue;
      var sum = 0;
      for (var k = 0; k < ps.length; k++) sum += (ps[k].innerText || '').trim().length;
      if (sum > bestLen) {
        bestLen = sum;
        best = c;
      }
    }
    return best ? { el: best, isNovel: false } : null;
  }

  function splitSentences(text, targetLen) {
    var clean = text.replace(/\s+/g, ' ').trim();
    if (!clean) return [];
    if (clean.length <= targetLen) return [clean];
    var parts = clean.split(/(?<=[.!?\u2026;])\s+/);
    var out = [];
    var buf = '';
    for (var i = 0; i < parts.length; i++) {
      var p = parts[i].trim();
      if (!p) continue;
      if (buf && (buf.length + 1 + p.length) > targetLen) {
        out.push(buf);
        buf = p;
      } else {
        buf = buf ? (buf + ' ' + p) : p;
      }
    }
    if (buf) out.push(buf);
    return out;
  }

  function extractChunks(rootInfo) {
    if (!rootInfo || !rootInfo.el) return [];
    var root = rootInfo.el;
    var blocks = root.querySelectorAll('p, h1, h2, h3, li, blockquote');
    var chunks = [];
    var skipJunk = getSkipJunk();

    var isEdge = edgeActive();
    var targetLen = chunkTargetLen();
    function pushText(txt, el) {
      // Keep the opening Edge chunk short (~180 chars) so cold starts speak 2-3x faster,
      // while subsequent chunks use the longer 600-char target to minimise HTTP roundtrips.
      var segs = splitSentences(txt, (isEdge && chunks.length === 0) ? 180 : targetLen);
      for (var s = 0; s < segs.length; s++) chunks.push({ text: segs[s], el: el });
    }

    if (blocks.length >= 3) {
      for (var i = 0; i < blocks.length; i++) {
        var b = blocks[i];
        if (!isVisible(b) || b.closest('nav, footer, .comment, .comments, .related, .ads, [class*="ad-"]')) continue;
        var txt = (b.innerText || '').trim();
        if (txt.length < 4 || (skipJunk && JUNK_LINE_RE.test(txt))) continue;
        pushText(txt, b);
      }
    }
    if (chunks.length < 2) {
      var lines = (root.innerText || '').split(/\n+/);
      for (var l = 0; l < lines.length; l++) {
        var line = lines[l].trim();
        if (line.length < 4 || (skipJunk && JUNK_LINE_RE.test(line))) continue;
        pushText(line, root);
      }
    }
    return chunks;
  }

  function clearHighlight() {
    if (state.activeEl) {
      state.activeEl.classList.remove('yue-tts-active');
      state.activeEl = null;
    }
  }

  function highlightChunk(chunk) {
    clearHighlight();
    if (!getHighlight() || !chunk || !chunk.el) return;
    chunk.el.classList.add('yue-tts-active');
    state.activeEl = chunk.el;
    try { chunk.el.scrollIntoView({ behavior: 'smooth', block: 'center' }); } catch (_) {}
  }

  function detectLang() {
    var lang = (document.documentElement.lang || '').trim();
    return lang || 'vi-VN';
  }

  function findNextChapterLink() {
    var selectors = ['a#next_chap', 'a.next_chap', 'a.btn-next', 'a[rel="next"]', '.next a'];
    for (var i = 0; i < selectors.length; i++) {
      var el = document.querySelector(selectors[i]);
      if (el && el.href && !el.classList.contains('disabled')) return el.href;
    }
    var links = document.querySelectorAll('a[href]');
    var nextRe = /^(chương\s*(sau|tiếp|kế)|tiếp\s*theo|next(\s*chapter)?|>>|›)$/i;
    for (var j = 0; j < links.length; j++) {
      var a = links[j];
      var t = (a.innerText || '').trim();
      if (nextRe.test(t) && a.href && a.href.indexOf('javascript:') !== 0) return a.href;
    }
    return null;
  }


  // ─────────────────────────────────────────────────────────────────────────
  // Microsoft Edge voices (Yue's native engine: online, unofficial, no key)
  // ─────────────────────────────────────────────────────────────────────────

  // Language of a piece of text from its script, falling back to the page language.
  function textLang(text) {
    var t = String(text || '');
    if (/[぀-ヿ]/.test(t)) return 'ja';
    if (/[가-힯]/.test(t)) return 'ko';
    if (/[一-鿿]/.test(t)) return 'zh';
    if (/[ăâđêôơưạảấầẩẫậắằẳẵặẹẻẽếềểễệỉịọỏốồổỗộớờởỡợụủứừửữựỳỵỷỹ]/i.test(t)) return 'vi';
    var page = detectLang().slice(0, 2).toLowerCase();
    if (/[a-z]/i.test(t) && page !== 'vi') return page || 'en';
    return page || 'vi';
  }

  var edgeVoiceList = null; // [{name, lang, gender, label}] once loaded

  function edgeVoiceFor(text) {
    var pref = getEdgeVoicePref();
    if (pref !== 'auto') return pref;
    var lang = textLang(text);
    if (EDGE_AUTO_VOICES[lang]) return EDGE_AUTO_VOICES[lang];
    if (edgeVoiceList) {
      for (var i = 0; i < edgeVoiceList.length; i++) {
        if (String(edgeVoiceList[i].lang || '').toLowerCase().indexOf(lang + '-') === 0) return edgeVoiceList[i].name;
      }
    }
    return EDGE_MULTILINGUAL;
  }

  function voiceShort(id) {
    var parts = String(id || '').split('-');
    var base = (parts.slice(2).join('-') || id).replace(/(Multilingual)?Neural$/, '');
    return VOICE_NAMES[base] || base;
  }

  function edgeOpts(voice) {
    return { engine: 'edge', voice: voice, rate: getRate(), pitch: getPitch() };
  }

  var EDGE_ERRORS = {
    network: 'Không kết nối được tới máy chủ giọng đọc Microsoft',
    timeout: 'Máy chủ giọng đọc Microsoft phản hồi quá lâu',
    no_audio: 'Microsoft không trả về âm thanh cho đoạn này',
    rejected: 'Microsoft đang chặn yêu cầu từ Yue, cần cập nhật Yue',
    protocol: 'Máy chủ Microsoft trả về dữ liệu lạ',
    unavailable: 'Bản Yue này chưa có bộ đọc Edge'
  };

  function edgeErrorText(err) {
    var code = String(err || '').replace(/^edge:/, '');
    return EDGE_ERRORS[code] || 'Giọng Microsoft đang lỗi';
  }

  // ── Word highlight (CSS Custom Highlight API: the page DOM is never modified) ──
  var wordHL = (function () {
    try { return typeof Highlight === 'function' && window.CSS && CSS.highlights ? new Highlight() : null; } catch (_) { return null; }
  })();
  if (wordHL) { try { CSS.highlights.set('yue-tts-word', wordHL); } catch (_) { wordHL = null; } }

  function clearWord() {
    if (wordHL) { try { wordHL.clear(); } catch (_) {} }
  }

  // Text nodes of el with their start offsets in the concatenated text.
  function textMap(el) {
    var nodes = [];
    var text = '';
    var walker = document.createTreeWalker(el, NodeFilter.SHOW_TEXT);
    var n;
    while ((n = walker.nextNode())) {
      nodes.push({ node: n, start: text.length });
      text += n.data;
    }
    return { nodes: nodes, text: text, lower: text.toLowerCase() };
  }

  function rangeAt(map, start, len) {
    var r = document.createRange();
    var set = 0;
    for (var i = 0; i < map.nodes.length; i++) {
      var nd = map.nodes[i];
      var end = nd.start + nd.node.data.length;
      if (!set && start < end) { r.setStart(nd.node, start - nd.start); set = 1; }
      if (set && start + len <= end) { r.setEnd(nd.node, start + len - nd.start); return r; }
    }
    return null;
  }

  // Called when a chunk starts: place the cursor at the chunk inside its paragraph.
  function startWordTracking(chunk) {
    clearWord();
    state.wordMap = null;
    state.wordCursor = 0;
    if (!wordHL || !getWordHighlight() || !chunk || !chunk.el || !edgeActive()) return;
    var map = textMap(chunk.el);
    var head = chunk.text.slice(0, 24).toLowerCase();
    var at = head ? map.lower.replace(/\s+/g, ' ').indexOf(head) : -1;
    // Map the whitespace-collapsed position back to the raw text.
    if (at > 0) {
      var raw = 0;
      var col = 0;
      while (raw < map.lower.length && col < at) {
        if (/\s/.test(map.lower[raw])) { while (raw < map.lower.length && /\s/.test(map.lower[raw])) raw++; col++; }
        else { raw++; col++; }
      }
      at = raw;
    }
    state.wordMap = map;
    state.wordCursor = Math.max(0, at);
  }

  function onSpokenWord(word) {
    var map = state.wordMap;
    if (!map || !wordHL) return;
    var w = String(word || '').toLowerCase().trim();
    if (!w) return;
    var at = map.lower.indexOf(w, state.wordCursor);
    // Words the page writes differently (numbers, abbreviations) are skipped, not guessed.
    if (at < 0 || at - state.wordCursor > 240) return;
    var r = rangeAt(map, at, w.length);
    if (!r) return;
    state.wordCursor = at + w.length;
    try {
      wordHL.clear();
      wordHL.add(r);
    } catch (_) {}
  }

  function speakAndroid(text, callbacks) {
    GM_tts.speak(text, {
      rate: getRate(),
      pitch: getPitch(),
      lang: detectLang(),
      voice: getAndroidVoice(),
      onStart: callbacks.onStart,
      onDone: callbacks.onDone,
      onMissingVoice: callbacks.onMissingVoice,
      onError: callbacks.onError
    });
  }

  function setNotice(text) {
    state.notice = text || '';
    renderPlayer();
  }

  function speakEdge(idx, callbacks) {
    var chunk = state.chunks[idx];
    startWordTracking(chunk);
    var o = edgeOpts(edgeVoiceFor(chunk.text));
    o.onStart = callbacks.onStart;
    o.onDone = callbacks.onDone;
    o.onWord = onSpokenWord;
    o.onError = function (err) {
      if (!state.playing || state.paused || state.index !== idx) return;
      clearWord();
      var msg = edgeErrorText(err);
      if (getEdgeFallback()) {
        setNotice(msg + '. Đang đọc tạm bằng giọng của máy.');
        speakAndroid(chunk.text, callbacks);
        return;
      }
      // Stop here and let the user retry instead of skipping paragraphs.
      state.paused = true;
      state.edgeError = msg;
      setNotice(msg + '.');
      publishSession();
    };
    GM_tts.speak(chunk.text, o);
    // Synthesise the next two paragraphs in parallel while this one plays.
    for (var p = 1; p <= 2; p++) {
      var next = state.chunks[idx + p];
      if (next) GM_tts.prefetch(next.text, edgeOpts(edgeVoiceFor(next.text)));
    }
  }

  var GEMINI_BATCH_TARGET = 1250;
  function buildGeminiBatch(startIdx) {
    var parts = [];
    var total = 0;
    var endIdx = startIdx;
    for (var i = startIdx; i < state.chunks.length; i++) {
      var t = String((state.chunks[i] && state.chunks[i].text) || '').trim();
      if (!t) { endIdx = i; continue; }
      if (parts.length > 0 && total + t.length + 2 > GEMINI_BATCH_TARGET) break;
      parts.push(t);
      total += t.length + (parts.length > 1 ? 2 : 0);
      endIdx = i;
      if (total >= GEMINI_BATCH_TARGET) break;
    }
    return { text: parts.join('\n\n'), endIdx: endIdx };
  }

  function speakGemini(idx, callbacks) {
    var chunk = state.chunks[idx];
    var batch = buildGeminiBatch(idx);
    state.geminiBatchEnd = batch.endIdx;
    GM_tts.speak(batch.text || chunk.text, {
      engine: 'gemini',
      rate: getRate(),
      voice: (sheetState.aiStatus && sheetState.aiStatus.voice) || '',
      onStart: callbacks.onStart,
      onDone: function () {
        if (callbacks.onBatchDone) callbacks.onBatchDone(batch.endIdx);
        else callbacks.onDone();
      },
      onError: function (err) {
        if (!state.playing || state.paused || state.index !== idx) return;
        state.geminiBatchEnd = idx;
        if (getEdgeFallback()) {
          if (edgeSupported()) {
            setNotice('Gemini AI đang bận (' + (err || 'lỗi') + '). Đang đọc tạm bằng Microsoft Edge.');
            speakEdge(idx, callbacks);
          } else {
            setNotice('Gemini AI đang bận (' + (err || 'lỗi') + '). Đang đọc tạm bằng giọng của máy.');
            speakAndroid(chunk.text, callbacks);
          }
          return;
        }
        state.paused = true;
        state.edgeError = 'Gemini AI: ' + (err || 'không phản hồi');
        setNotice(state.edgeError + '.');
        publishSession();
      }
    });
  }

  function speakChunk(idx, callbacks) {
    if (getEngine() === 'gemini' && aiActive()) speakGemini(idx, callbacks);
    else if (edgeActive()) speakEdge(idx, callbacks);
    else speakAndroid(state.chunks[idx].text, callbacks);
  }

  // ─────────────────────────────────────────────────────────────────────────
  // Reading flow
  // ─────────────────────────────────────────────────────────────────────────

  function armSleepTimer() {
    if (state.sleepTimerId) {
      clearTimeout(state.sleepTimerId);
      state.sleepTimerId = null;
    }
    var mins = getSleepMinutes();
    if (mins > 0) state.sleepTimerId = setTimeout(stopReading, mins * 60000);
  }

  function speakAt(idx) {
    if (idx < 0 || idx >= state.chunks.length) {
      if (getAutoNext()) {
        var nextHref = findNextChapterLink();
        if (nextHref) {
          try { sessionStorage.setItem('yue_voice_autonext', String(Date.now())); } catch (_) {}
          stopReading();
          window.location.href = nextHref;
          return;
        }
      }
      stopReading();
      return;
    }
    GM_tts.stop();
    clearWord();
    state.playing = true;
    state.paused = false;
    state.edgeError = '';
    if (state.notice && edgeActive() && !getEdgeFallback()) state.notice = '';
    state.index = idx;
    highlightChunk(state.chunks[idx]);
    renderPlayer();
    publishSession();

    speakChunk(idx, {
      onDone: function () {
        if (state.playing && !state.paused && state.index === idx) speakAt(idx + 1);
      },
      onBatchDone: function (endIdx) {
        if (state.playing && !state.paused && state.index === idx) speakAt(Math.max(idx, endIdx) + 1);
      },
      onMissingVoice: function () {
        if (!state.missingWarned) {
          state.missingWarned = true;
          setNotice('Máy chưa có giọng tiếng Việt. Mở Cài đặt giọng đọc để tải hoặc đổi bộ đọc.');
        }
      },
      onError: function () {
        if (state.playing && !state.paused && state.index === idx) speakAt(idx + 1);
      }
    });
  }

  // System media controls / status bar island (Magic Capsule, HyperIsland, Now Bar, Fluid Cloud,
  // Origin Island, lock screen, Bluetooth). Older Yue builds lack these GM_tts methods: skip quietly.
  function publishSession() {
    if (typeof GM_tts.setSession !== 'function' || !state.playing) return;
    GM_tts.setSession({
      title: (document.title || location.hostname || 'Yue Voice').trim(),
      index: state.index,
      total: state.chunks.length,
      playing: !state.paused
    });
  }

  function endSession() {
    if (typeof GM_tts.endSession === 'function') GM_tts.endSession();
  }

  function onRemoteControl(action, value) {
    if (!state.playing) return;
    if (action === 'toggle') togglePause();
    else if (action === 'play') { if (state.paused) togglePause(); }
    else if (action === 'pause') { if (!state.paused) togglePause(); }
    else if (action === 'next') {
      var jump = (getEngine() === 'gemini' && aiActive() && typeof state.geminiBatchEnd === 'number')
        ? Math.max(state.index, state.geminiBatchEnd) + 1 : state.index + 1;
      if (jump < state.chunks.length) speakAt(jump);
    }
    else if (action === 'prev') speakAt(Math.max(0, state.index - 1));
    else if (action === 'seek') speakAt(Math.max(0, Math.min(state.chunks.length - 1, value | 0)));
    else if (action === 'stop') stopReading();
  }

  if (typeof GM_tts.onControl === 'function') GM_tts.onControl(onRemoteControl);

  function togglePause() {
    if (!state.playing) return;
    if (state.paused) {
      // Edge keeps the synthesised paragraph, so resuming does not ask Microsoft again.
      speakAt(state.index);
    } else {
      state.paused = true;
      GM_tts.stop();
      clearWord();
      renderPlayer();
      publishSession();
    }
  }

  function startReading() {
    var rootInfo = findContentRoot();
    var chunks = extractChunks(rootInfo);
    if (!chunks.length) {
      toast('Không tìm thấy nội dung bài viết hoặc chương truyện để đọc trên trang này.');
      return;
    }
    state.chunks = chunks;
    state.notice = '';
    armSleepTimer();
    speakAt(0);
  }

  function stopReading() {
    if (state.playing) endSession();
    state.playing = false;
    state.paused = false;
    if (state.sleepTimerId) {
      clearTimeout(state.sleepTimerId);
      state.sleepTimerId = null;
    }
    clearHighlight();
    clearWord();
    GM_tts.stop();
    state.notice = '';
    state.edgeError = '';
    renderPlayer();
  }

  function restartCurrent() {
    if (state.playing && !state.paused) speakAt(state.index);
  }

  // ─────────────────────────────────────────────────────────────────────────
  // Yue design tokens (vn.tp.yue.ui.YueTheme) — live palette from GM_info.yueTheme,
  // otherwise Yue's default "Theo hệ thống" palettes with the Thiên Thanh accent.
  // ─────────────────────────────────────────────────────────────────────────

  var YUE_FALLBACK = {
    followSystem: true,
    light: { bg: '#F4F6F8', surface: '#FFFFFF', pillBg: '#ECEFF2', divider: '#E2E6EB', textPrimary: '#1A1D21', textSecondary: '#636B75', accent: '#1A6E7A', accentSoft: '#E2F2F4', danger: '#D93025', isDark: false },
    dark: { bg: '#141619', surface: '#20242A', pillBg: '#292E36', divider: '#333942', textPrimary: '#EDF0F4', textSecondary: '#9AA3AE', accent: '#7BD1D8', accentSoft: '#173A3F', danger: '#F28B82', isDark: true }
  };
  var HEX_RE = /^#[0-9a-fA-F]{6}$/;
  var TOKEN_KEYS = ['bg', 'surface', 'pillBg', 'divider', 'textPrimary', 'textSecondary', 'accent', 'accentSoft'];

  function validPalette(p) {
    if (!p || typeof p !== 'object') return false;
    for (var i = 0; i < TOKEN_KEYS.length; i++) if (!HEX_RE.test(String(p[TOKEN_KEYS[i]] || ''))) return false;
    return true;
  }

  var themeSrc = (function () {
    var t = null;
    try { t = GM_info && GM_info.yueTheme; } catch (_) {}
    return t && validPalette(t.light) && validPalette(t.dark) ? t : YUE_FALLBACK;
  })();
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
  function contrastOn(hex) {
    var c = hexRgb(hex);
    return (0.299 * c[0] + 0.587 * c[1] + 0.114 * c[2]) / 255 >= 0.54 ? '#11161C' : '#FFFFFF';
  }

  function paletteVars(p) {
    var dark = p.isDark === true || p.isDark === 'true';
    var danger = HEX_RE.test(String(p.danger || '')) ? p.danger : (dark ? '#F28B82' : '#D93025');
    return [
      '--y-bg:' + p.bg, '--y-surface:' + p.surface, '--y-pill:' + p.pillBg, '--y-divider:' + p.divider,
      '--y-text:' + p.textPrimary, '--y-sub:' + p.textSecondary, '--y-accent:' + p.accent, '--y-accent-soft:' + p.accentSoft,
      '--y-on-accent:' + contrastOn(p.accent), '--y-danger:' + danger,
      '--y-sw-track-on:' + rgba(p.accent, 118),
      '--y-sw-thumb-off:' + (dark ? '#D4DBE4' : '#FFFFFF'),
      '--y-sw-track-off:' + rgba(p.textSecondary, dark ? 82 : 68),
      '--y-sheet-border:' + (dark ? p.divider : 'transparent'),
      '--y-ripple:' + (dark ? 'rgba(255,255,255,0.15)' : 'rgba(0,0,0,0.086)')
    ].join(';');
  }

  var CSS = [
    ':host { all: initial; }',
    '* { box-sizing: border-box; -webkit-tap-highlight-color: transparent; }',
    '.root { font-family: Roboto, "Google Sans", "Noto Sans", system-ui, sans-serif; color: var(--y-text); font-size: 13.5px; line-height: 1.35; -webkit-font-smoothing: antialiased; }',
    'button { font: inherit; }',
    // Floating entry button
    '.fab { position: fixed; right: 16px; bottom: 86px; z-index: 2147483640; width: 46px; height: 46px; border-radius: 16px; background: var(--y-surface); color: var(--y-accent); border: 0.8px solid var(--y-divider); box-shadow: 0 6px 18px rgba(0,0,0,0.18); display: flex; align-items: center; justify-content: center; cursor: pointer; padding: 0; }',
    // Player bar
    '.player { position: fixed; left: 10px; right: 10px; bottom: 10px; z-index: 2147483644; max-width: 520px; margin: 0 auto; background: var(--y-surface); border: 0.8px solid var(--y-sheet-border); border-radius: 20px; box-shadow: 0 10px 28px rgba(0,0,0,0.22); padding: 12px 12px 10px 14px; animation: y-rise 0.22s cubic-bezier(0.2, 0.8, 0.2, 1); }',
    '.p-top { display: flex; align-items: center; gap: 10px; }',
    '.p-ic { width: 36px; height: 36px; border-radius: 11px; background: var(--y-accent-soft); color: var(--y-accent); display: flex; align-items: center; justify-content: center; flex-shrink: 0; }',
    '.p-tx { flex: 1; min-width: 0; }',
    '.p-title { font-size: 13.5px; font-weight: 500; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }',
    '.p-sub { font-size: 11.5px; color: var(--y-sub); font-variant-numeric: tabular-nums; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }',
    '.p-notice { margin-top: 8px; font-size: 11.5px; line-height: 1.4; color: var(--y-sub); background: var(--y-pill); border-radius: 12px; padding: 7px 10px; }',
    '.p-ctl { display: flex; align-items: center; gap: 6px; margin-top: 10px; }',
    '.ib { width: 40px; height: 40px; flex-shrink: 0; border: none; border-radius: 12px; background: var(--y-pill); color: var(--y-text); display: flex; align-items: center; justify-content: center; cursor: pointer; padding: 0; }',
    '.ib:active, .btn:active, .tile:active { background-image: linear-gradient(var(--y-ripple), var(--y-ripple)); }',
    '.ib.main { flex: 1; width: auto; background: var(--y-accent); color: var(--y-on-accent); }',
    '.ib.speed { width: auto; padding: 0 10px; font-size: 12.5px; font-weight: 500; font-variant-numeric: tabular-nums; }',
    '.ib.ghost { background: transparent; color: var(--y-sub); width: 32px; height: 32px; }',
    // Sheet (createBottomDialog)
    '.scrim { position: fixed; inset: 0; z-index: 2147483647; background: rgba(0,0,0,0.48); display: flex; align-items: flex-end; justify-content: center; padding: 0 10px 10px; animation: y-fade 0.18s ease-out; }',
    '.sheet { width: 100%; max-width: 520px; max-height: 80vh; display: flex; flex-direction: column; background: var(--y-surface); border: 0.8px solid var(--y-sheet-border); border-radius: 24px; box-shadow: 0 10px 28px rgba(0,0,0,0.22); padding: 10px 0 12px; overflow: hidden; animation: y-rise 0.22s cubic-bezier(0.2, 0.8, 0.2, 1); }',
    '.handle { width: 36px; height: 4px; border-radius: 3px; background: var(--y-divider); margin: 0 auto 10px; flex-shrink: 0; }',
    '.scroll { overflow-y: auto; padding: 0 16px 4px; overscroll-behavior: contain; }',
    '@keyframes y-fade { from { opacity: 0; } to { opacity: 1; } }',
    '@keyframes y-rise { from { transform: translateY(24px); opacity: 0.6; } to { transform: none; opacity: 1; } }',
    '.head { display: flex; align-items: center; gap: 10px; padding-bottom: 12px; }',
    '.head-ic { width: 36px; height: 36px; border-radius: 11px; background: var(--y-accent-soft); color: var(--y-accent); display: flex; align-items: center; justify-content: center; flex-shrink: 0; }',
    '.head-tx { flex: 1; min-width: 0; }',
    '.title { font-size: 15.5px; font-weight: 500; }',
    '.subtitle { font-size: 11.5px; color: var(--y-sub); margin-top: 1px; }',
    '.sec { font-size: 12px; font-weight: 500; color: var(--y-sub); padding: 6px 0 6px; }',
    '.box { background: var(--y-pill); border-radius: 16px; padding: 10px 12px 10px 14px; margin-bottom: 8px; }',
    '.note { font-size: 11.5px; color: var(--y-sub); line-height: 1.45; }',
    '.note.err { color: var(--y-danger); }',
    '.note.ok { color: var(--y-accent); }',
    '.row { display: flex; align-items: center; justify-content: space-between; gap: 12px; min-height: 34px; }',
    '.row + .row { margin-top: 4px; }',
    '.row-label { font-size: 13.5px; font-weight: 500; }',
    '.row-val { font-size: 12px; color: var(--y-sub); text-align: right; }',
    '.stack > * + * { margin-top: 8px; }',
    // Choice tiles
    '.grid { display: grid; grid-template-columns: repeat(2, minmax(0, 1fr)); gap: 8px; margin-bottom: 8px; }',
    '.tile { position: relative; text-align: left; border: none; background: var(--y-pill); color: var(--y-text); border-radius: 16px; padding: 10px 12px; cursor: pointer; overflow: hidden; }',
    '.box .tile { background: var(--y-surface); }',
    '.tile.is-on, .box .tile.is-on { background: var(--y-accent-soft); }',
    '.tile .tn { display: block; font-size: 13.5px; font-weight: 500; padding-right: 18px; }',
    '.tile.is-on .tn { color: var(--y-accent); }',
    '.tile .ts { display: block; font-size: 11.5px; color: var(--y-sub); margin-top: 2px; }',
    '.tile .ck { position: absolute; top: 9px; right: 9px; color: var(--y-accent); display: none; }',
    '.tile.is-on .ck { display: block; }',
    // Inputs (YueDialogs text input: pill field radius 14)
    '.field { display: flex; align-items: center; gap: 6px; background: var(--y-surface); border-radius: 14px; padding: 0 6px 0 12px; min-height: 42px; }',
    '.field-text { flex: 1; min-width: 0; color: var(--y-text); font-size: 13.5px; padding: 10px 0; }',
    '.field input, .field select { flex: 1; min-width: 0; border: none; outline: none; background: transparent; color: var(--y-text); font: inherit; font-size: 13.5px; padding: 10px 0; -webkit-appearance: none; appearance: none; }',
    '.field select { padding-right: 22px; background-image: linear-gradient(45deg, transparent 50%, var(--y-sub) 50%), linear-gradient(135deg, var(--y-sub) 50%, transparent 50%); background-position: calc(100% - 12px) 50%, calc(100% - 7px) 50%; background-size: 5px 5px, 5px 5px; background-repeat: no-repeat; }',
    '.field option { color: #1A1D21; background: #FFFFFF; }',
    '.field-label { font-size: 12px; color: var(--y-sub); margin: 2px 0 6px 2px; }',
    // Buttons
    '.btn { border: none; border-radius: 14px; padding: 10px 14px; font-size: 13px; font-weight: 500; cursor: pointer; background: var(--y-surface); color: var(--y-text); }',
    '.btn.primary { background: var(--y-accent); color: var(--y-on-accent); width: 100%; padding: 11px 14px; font-size: 13.5px; }',
    '.btn.link { background: transparent; color: var(--y-accent); padding: 6px 4px; }',
    '.btns { display: flex; gap: 8px; flex-wrap: wrap; }',
    '.btns .btn { flex: 1; }',
    '.steps { margin: 6px 0 2px; padding-left: 18px; font-size: 12.5px; line-height: 1.5; color: var(--y-text); }',
    '.steps li + li { margin-top: 4px; }',
    '.steps b { font-weight: 500; }',
    // Switch / SeekBar (YueTheme.tintSwitch / tintSeekBar)
    '.sw { -webkit-appearance: none; appearance: none; position: relative; width: 38px; height: 24px; margin: 0; flex-shrink: 0; cursor: pointer; background: none; border: none; outline: none; }',
    '.sw::before { content: ""; position: absolute; left: 2px; right: 2px; top: 5px; height: 14px; border-radius: 7px; background: var(--y-sw-track-off); transition: background 0.15s; }',
    '.sw::after { content: ""; position: absolute; left: 0; top: 2px; width: 20px; height: 20px; border-radius: 50%; background: var(--y-sw-thumb-off); box-shadow: 0 1px 3px rgba(0,0,0,0.32); transition: transform 0.15s, background 0.15s; }',
    '.sw:checked::before { background: var(--y-sw-track-on); }',
    '.sw:checked::after { background: var(--y-accent); transform: translateX(18px); }',
    '.sk { -webkit-appearance: none; appearance: none; width: 100%; height: 28px; margin: 0; background: transparent; cursor: pointer; --p: 50%; }',
    '.sk::-webkit-slider-runnable-track { height: 2px; border-radius: 1px; background: linear-gradient(to right, var(--y-accent) var(--p), var(--y-divider) var(--p)); }',
    '.sk::-webkit-slider-thumb { -webkit-appearance: none; width: 16px; height: 16px; margin-top: -7px; border-radius: 50%; background: var(--y-accent); border: none; }',
    '.sk:active::-webkit-slider-thumb { box-shadow: 0 0 0 9px var(--y-accent-soft); }',
    '.band { display: grid; grid-template-columns: 64px 1fr 48px; align-items: center; gap: 8px; font-size: 12px; color: var(--y-sub); font-variant-numeric: tabular-nums; }',
    '.band .bv { text-align: right; color: var(--y-text); }',
    // Toast
    '.toast { position: fixed; left: 50%; bottom: 150px; transform: translateX(-50%); z-index: 2147483647; max-width: 86vw; background: var(--y-text); color: var(--y-surface); border-radius: 14px; padding: 10px 14px; font-size: 13px; box-shadow: 0 6px 18px rgba(0,0,0,0.25); animation: y-fade 0.18s ease-out; }'
  ].join('\n');

  // YueIcons (Lucide 24×24, stroke 1.65)
  var ICON = {
    headphones: 'M4 13.5V12A8 8 0 0 1 20 12V13.5M4 13.5H6.8A1.2 1.2 0 0 1 8 14.7V18.3A1.2 1.2 0 0 1 6.8 19.5H5.5A1.5 1.5 0 0 1 4 18ZM17.2 13.5H20V18A1.5 1.5 0 0 1 18.5 19.5H17.2A1.2 1.2 0 0 1 16 18.3V14.7A1.2 1.2 0 0 1 17.2 13.5Z',
    play: 'M7 5.5L19 12L7 18.5Z',
    pause: 'M7 5H10V19H7ZM14 5H17V19H14Z',
    back: 'M15 18L9 12L15 6',
    forward: 'M9 18L15 12L9 6',
    settings: 'M12 8.5A3.5 3.5 0 1 0 12 15.5A3.5 3.5 0 1 0 12 8.5M12 2.5V4.8M12 19.2V21.5M5.3 5.3L6.9 6.9M17.1 17.1L18.7 18.7M2.5 12H4.8M19.2 12H21.5M5.3 18.7L6.9 17.1M17.1 6.9L18.7 5.3',
    close: 'M18 6L6 18M6 6L18 18',
    check: 'M5 12.5L9.5 17L19 7.5'
  };
  var SVG_NS = 'http://www.w3.org/2000/svg';

  function icon(name, size, filled) {
    var svg = document.createElementNS(SVG_NS, 'svg');
    svg.setAttribute('width', String(size));
    svg.setAttribute('height', String(size));
    svg.setAttribute('viewBox', '0 0 24 24');
    svg.setAttribute('fill', filled ? 'currentColor' : 'none');
    svg.setAttribute('stroke', 'currentColor');
    svg.setAttribute('stroke-width', filled ? '1.2' : '1.65');
    svg.setAttribute('stroke-linecap', 'round');
    svg.setAttribute('stroke-linejoin', 'round');
    var path = document.createElementNS(SVG_NS, 'path');
    path.setAttribute('d', ICON[name]);
    svg.appendChild(path);
    return svg;
  }

  function el(tag, cls, text) {
    var n = document.createElement(tag);
    if (cls) n.className = cls;
    if (text !== undefined) n.textContent = text;
    return n;
  }

  function iconBtn(cls, name, label, onClick, filled) {
    var b = el('button', 'ib ' + (cls || ''));
    b.type = 'button';
    b.setAttribute('aria-label', label);
    b.appendChild(icon(name, 20, filled));
    b.addEventListener('click', onClick);
    return b;
  }

  var ui = { host: null, root: null, fab: null, player: null, scrim: null, scroll: null, toastTimer: null };

  function ensureHost() {
    if (ui.host && ui.host.isConnected) return true;
    if (!document.body) return false;
    var host = document.createElement('yue-voice-ui');
    host.style.cssText = 'all: initial; position: static;';
    var shadow = host.attachShadow({ mode: 'closed' });
    var style = document.createElement('style');
    style.textContent = CSS;
    shadow.appendChild(style);
    var root = el('div', 'root');
    shadow.appendChild(root);
    document.body.appendChild(host);
    ui.host = host;
    ui.root = root;
    applyPalette();
    return true;
  }

  // Paragraph highlight lives in the page itself
  var highlightStyle = GM_addStyle('');
  function applyPalette() {
    var p = currentPalette();
    if (ui.root) ui.root.style.cssText = paletteVars(p);
    var css = '.yue-tts-active { background: ' + rgba(p.accent, p.isDark ? 56 : 34) + ' !important; border-radius: 8px; box-shadow: 0 0 0 4px ' + rgba(p.accent, p.isDark ? 56 : 34) + ' !important; transition: background 0.25s ease; }'
      + ' ::highlight(yue-tts-word) { background-color: ' + rgba(p.accent, p.isDark ? 150 : 110) + '; color: inherit; }';
    if (highlightStyle && 'textContent' in highlightStyle) highlightStyle.textContent = css;
    else GM_addStyle(css);
  }

  if (darkMq && themeSrc.followSystem) {
    var onScheme = function () { applyPalette(); };
    if (darkMq.addEventListener) darkMq.addEventListener('change', onScheme);
    else if (darkMq.addListener) darkMq.addListener(onScheme);
  }

  function toast(text) {
    if (!ensureHost()) return;
    var t = el('div', 'toast', text);
    ui.root.appendChild(t);
    clearTimeout(ui.toastTimer);
    ui.toastTimer = setTimeout(function () { if (t.parentNode) t.parentNode.removeChild(t); }, 3200);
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
      inp.style.setProperty('--p', (((parseFloat(inp.value) - min) / (max - min)) * 100).toFixed(2) + '%');
    }
    paint();
    inp.addEventListener('input', function () { paint(); onInput(parseFloat(inp.value)); });
    if (onCommit) inp.addEventListener('change', function () { onCommit(parseFloat(inp.value)); });
    return inp;
  }

  function makeSelect(options, value, onChange) {
    var wrap = el('div', 'field');
    var sel = el('select');
    options.forEach(function (o) {
      var opt = el('option', '', o.label);
      opt.value = o.value;
      sel.appendChild(opt);
    });
    sel.value = value;
    sel.addEventListener('change', function () { onChange(sel.value); });
    wrap.appendChild(sel);
    return { wrap: wrap, select: sel };
  }

  function tile(name, sub, on, onClick) {
    var b = el('button', 'tile' + (on ? ' is-on' : ''));
    b.type = 'button';
    b.setAttribute('aria-pressed', on ? 'true' : 'false');
    b.appendChild(el('span', 'tn', name));
    b.appendChild(el('span', 'ts', sub));
    var ck = el('span', 'ck');
    ck.appendChild(icon('check', 16));
    b.appendChild(ck);
    b.addEventListener('click', onClick);
    return b;
  }

  function fmtRate(r) { return r.toFixed(2).replace(/0$/, '').replace(/\.$/, '.0') + 'x'; }

  function engineLabel() {
    if (getEngine() === 'gemini' && aiActive()) {
      var gv = (sheetState.aiStatus && sheetState.aiStatus.voice) || 'A Yue';
      return 'Gemini AI · ' + gv;
    }
    if (!edgeActive()) return 'Giọng của máy';
    var pref = getEdgeVoicePref();
    if (pref !== 'auto') return 'Microsoft · ' + voiceShort(pref);
    var chunk = state.playing ? state.chunks[state.index] : null;
    return 'Microsoft · ' + (chunk ? voiceShort(edgeVoiceFor(chunk.text)) : 'tự chọn giọng');
  }

  // ── Player bar ──────────────────────────────────────────────────────────

  function renderPlayer() {
    if (!state.playing) {
      if (ui.player && ui.player.parentNode) ui.player.parentNode.removeChild(ui.player);
      ui.player = null;
      updateFab();
      return;
    }
    if (!ensureHost()) return;
    var p = ui.player;
    if (!p) {
      p = el('div', 'player');
      p.setAttribute('role', 'region');
      p.setAttribute('aria-label', 'Yue Voice');
      ui.root.appendChild(p);
      ui.player = p;
    }
    while (p.firstChild) p.removeChild(p.firstChild);

    var top = el('div', 'p-top');
    var ic = el('div', 'p-ic');
    ic.appendChild(icon('headphones', 20));
    top.appendChild(ic);
    var tx = el('div', 'p-tx');
    tx.appendChild(el('div', 'p-title', (document.title || 'Yue Voice').trim()));
    tx.appendChild(el('div', 'p-sub', 'Đoạn ' + (state.index + 1) + ' / ' + state.chunks.length + ' · ' + engineLabel()));
    top.appendChild(tx);
    top.appendChild(iconBtn('ghost', 'close', 'Dừng đọc', stopReading));
    p.appendChild(top);

    if (state.notice) {
      var nt = el('div', 'p-notice', state.notice);
      if (state.edgeError) {
        var acts = el('div', 'btns');
        acts.style.marginTop = '8px';
        var retry = el('button', 'btn', 'Thử lại');
        retry.type = 'button';
        retry.addEventListener('click', function () { speakAt(state.index); });
        acts.appendChild(retry);
        var dev = el('button', 'btn', 'Đọc bằng giọng máy');
        dev.type = 'button';
        dev.addEventListener('click', function () {
          GM_setValue('voice_engine', 'android');
          state.notice = '';
          speakAt(state.index);
        });
        acts.appendChild(dev);
        nt.appendChild(acts);
      }
      p.appendChild(nt);
    }

    var ctl = el('div', 'p-ctl');
    ctl.appendChild(iconBtn('', 'back', 'Đoạn trước', function () { if (state.index > 0) speakAt(state.index - 1); }));
    ctl.appendChild(iconBtn('main', state.paused ? 'play' : 'pause', state.paused ? 'Tiếp tục' : 'Tạm dừng', togglePause, true));
    ctl.appendChild(iconBtn('', 'forward', 'Đoạn sau', function () { if (state.index + 1 < state.chunks.length) speakAt(state.index + 1); }));
    var speed = el('button', 'ib speed', fmtRate(getRate()));
    speed.type = 'button';
    speed.setAttribute('aria-label', 'Đổi tốc độ đọc');
    speed.addEventListener('click', function () {
      var cur = getRate();
      var next = SPEEDS[0];
      for (var i = 0; i < SPEEDS.length; i++) {
        if (Math.abs(SPEEDS[i] - cur) < 0.05) { next = SPEEDS[(i + 1) % SPEEDS.length]; break; }
      }
      GM_setValue('tts_rate', String(next));
      renderPlayer();
      restartCurrent();
    });
    ctl.appendChild(speed);
    ctl.appendChild(iconBtn('', 'settings', 'Cài đặt Yue Voice', openSettings));
    p.appendChild(ctl);
    updateFab();
  }

  // ── Settings sheet ──────────────────────────────────────────────────────

  var sheetState = { engineInfo: null, voices: null, aiStatus: null, aiLoading: false, edgeLang: '', edgeQuery: '', edgeLoading: false, edgeFailed: false };

  function loadAiStatus(cb) {
    if (!aiSupported() || sheetState.aiLoading) return;
    sheetState.aiLoading = true;
    GM_tts.getAiStatus(function (info) {
      sheetState.aiLoading = false;
      sheetState.aiStatus = info || { available: false };
      if (cb) cb(sheetState.aiStatus);
      renderSettings();
      renderPlayer();
    });
  }

  if (aiSupported()) {
    setTimeout(function () { loadAiStatus(); }, 250);
  }

  function renderSettings() {
    if (!ui.scroll) return;
    var col = ui.scroll;
    var scrollTop = col.scrollTop;
    while (col.firstChild) col.removeChild(col.firstChild);

    var head = el('div', 'head');
    var hic = el('div', 'head-ic');
    hic.appendChild(icon('headphones', 20));
    head.appendChild(hic);
    var htx = el('div', 'head-tx');
    htx.appendChild(el('div', 'title', 'Yue Voice'));
    htx.appendChild(el('div', 'subtitle', 'Đọc truyện & báo · ' + engineLabel()));
    head.appendChild(htx);
    col.appendChild(head);

    // Engine choice
    col.appendChild(el('div', 'sec', 'Giọng đọc'));
    var grid = el('div', 'grid');
    if (aiSupported()) {
      if (!sheetState.aiStatus && !sheetState.aiLoading) loadAiStatus();
      var aiOk = !!(sheetState.aiStatus && sheetState.aiStatus.available);
      var aiSub = aiOk ? ('Dùng key từ A Yue · ' + (sheetState.aiStatus.voice || 'Gemini')) : 'Nhập key Gemini ở A Yue';
      grid.appendChild(tile('Gemini AI (A Yue)', aiSub, getEngine() === 'gemini', function () {
        if (!aiOk) {
          toast('Hãy nhập API key Gemini trong Cài đặt A Yue trước — Yue Voice sẽ tự dùng luôn.');
          loadAiStatus();
          return;
        }
        GM_setValue('voice_engine', 'gemini');
        renderSettings();
        renderPlayer();
        restartCurrent();
      }));
    }
    grid.appendChild(tile('Microsoft Edge', edgeSupported() ? 'Miễn phí · cần mạng' : 'Cần cập nhật Yue', edgeActive(), function () {
      if (!edgeSupported()) {
        toast('Hãy cập nhật Yue lên bản mới để dùng giọng Microsoft Edge.');
        return;
      }
      GM_setValue('voice_engine', 'edge');
      renderSettings();
      renderPlayer();
      restartCurrent();
    }));
    grid.appendChild(tile('Giọng của máy', 'Miễn phí · không cần mạng', getEngine() === 'android', function () {
      GM_setValue('voice_engine', 'android');
      renderSettings();
      renderPlayer();
      restartCurrent();
    }));
    col.appendChild(grid);

    if (getEngine() === 'gemini') renderAiBox(col);
    else if (edgeActive()) renderEdgeBox(col);
    else renderAndroidBox(col);

    var testBtn = el('button', 'btn primary', 'Nghe thử');
    testBtn.type = 'button';
    testBtn.addEventListener('click', function () { previewVoice(testBtn); });
    col.appendChild(testBtn);

    // Speed & pitch
    col.appendChild(el('div', 'sec', 'Tốc độ & cao độ'));
    var tune = el('div', 'box');
    var rateRow = el('div', 'band');
    rateRow.appendChild(el('span', '', 'Tốc độ'));
    var rateVal = el('span', 'bv', fmtRate(getRate()));
    rateRow.appendChild(makeSeek(0.6, 2.2, 0.05, getRate(), function (v) {
      GM_setValue('tts_rate', String(v));
      rateVal.textContent = fmtRate(v);
    }, function () { renderPlayer(); restartCurrent(); }));
    rateRow.appendChild(rateVal);
    tune.appendChild(rateRow);
    var pitchRow = el('div', 'band');
    pitchRow.appendChild(el('span', '', 'Cao độ'));
    var pitchVal = el('span', 'bv', getPitch().toFixed(2));
    pitchRow.appendChild(makeSeek(0.6, 1.6, 0.05, getPitch(), function (v) {
      GM_setValue('tts_pitch', String(v));
      pitchVal.textContent = v.toFixed(2);
    }, function () { restartCurrent(); }));
    pitchRow.appendChild(pitchVal);
    tune.appendChild(pitchRow);
    col.appendChild(tune);

    // Reading behaviour
    col.appendChild(el('div', 'sec', 'Khi đọc'));
    var opt = el('div', 'box');
    switchRow(opt, 'Tự chuyển chương tiếp theo', getAutoNext(), function (v) { GM_setValue('auto_next_chapter', v); });
    switchRow(opt, 'Tô sáng đoạn đang đọc', getHighlight(), function (v) {
      GM_setValue('highlight_paragraph', v);
      if (!v) clearHighlight();
    });
    switchRow(opt, 'Bỏ qua dòng quảng cáo, chú thích', getSkipJunk(), function (v) { GM_setValue('skip_junk_lines', v); });
    switchRow(opt, 'Hiện nút tai nghe nổi', getShowFab(), function (v) { GM_setValue('show_fab_button', v); updateFab(); });
    var sleepRow = el('div', 'row');
    sleepRow.appendChild(el('span', 'row-label', 'Hẹn giờ tắt'));
    var sleep = makeSelect([0, 15, 30, 45, 60, 90].map(function (m) {
      return { value: String(m), label: m === 0 ? 'Không' : (m + ' phút') };
    }), String(getSleepMinutes()), function (v) {
      GM_setValue('sleep_minutes', v);
      if (state.playing) armSleepTimer();
    });
    sleep.wrap.style.minWidth = '128px';
    sleepRow.appendChild(sleep.wrap);
    opt.appendChild(sleepRow);
    col.appendChild(opt);

    col.scrollTop = scrollTop;
  }

  function renderAndroidBox(col) {
    var box = el('div', 'box stack');

    var engRow = el('div', 'row');
    var engTx = el('div');
    engTx.appendChild(el('div', 'row-label', 'Bộ đọc của máy'));
    var info = sheetState.engineInfo;
    engTx.appendChild(el('div', 'note', info ? (info.activeLabel || info.activeEngine || 'Không rõ') : 'Đang kiểm tra...'));
    engRow.appendChild(engTx);
    var changeBtn = el('button', 'btn', 'Đổi bộ đọc');
    changeBtn.type = 'button';
    changeBtn.addEventListener('click', function () {
      if (typeof GM_tts.openEngineSettings === 'function') GM_tts.openEngineSettings();
      else GM_tts.openVoiceSettings();
      sheetState.engineInfo = null;
      sheetState.voices = null;
    });
    engRow.appendChild(changeBtn);
    box.appendChild(engRow);

    var voices = sheetState.voices;
    var viCount = 0;
    var opts = [{ value: '', label: 'Tự chọn theo ngôn ngữ trang' }];
    if (voices) {
      var vi = voices.filter(function (v) { return (v.lang || '').toLowerCase().indexOf('vi') === 0; });
      viCount = vi.length;
      vi.forEach(function (v, i) {
        opts.push({ value: v.name, label: 'Tiếng Việt ' + (i + 1) + (v.network ? ' · cần mạng' : ' · ngoại tuyến') });
      });
    }
    box.appendChild(el('div', 'field-label', 'Giọng tiếng Việt'));
    var sel = makeSelect(opts, getAndroidVoice(), function (v) {
      GM_setValue('android_voice', v);
      restartCurrent();
    });
    box.appendChild(sel.wrap);
    if (voices) {
      if (viCount) {
        box.appendChild(el('div', 'note', 'Có ' + viCount + ' giọng tiếng Việt trên máy.'));
      } else {
        box.appendChild(el('div', 'note err', 'Bộ đọc này chưa có giọng tiếng Việt. Hãy tải giọng, hoặc đổi sang bộ đọc khác.'));
        var dl = el('button', 'btn', 'Tải giọng tiếng Việt');
        dl.type = 'button';
        dl.addEventListener('click', function () { GM_tts.openVoiceSettings(); sheetState.voices = null; });
        box.appendChild(dl);
      }
    }
    col.appendChild(box);

    if (!info && typeof GM_tts.getEngineInfo === 'function') {
      GM_tts.getEngineInfo(function (i) { sheetState.engineInfo = i || {}; renderSettings(); });
    } else if (!info) {
      sheetState.engineInfo = { activeLabel: 'Mặc định của Android' };
    }
    if (!voices && typeof GM_tts.getVoices === 'function') {
      GM_tts.getVoices(function (list) { sheetState.voices = Array.isArray(list) ? list : []; renderSettings(); });
    }
  }

  var EDGE_LANGS = [
    { value: 'vi', label: 'Tiếng Việt' },
    { value: 'zh', label: 'Tiếng Trung' },
    { value: 'en', label: 'Tiếng Anh' },
    { value: 'ja', label: 'Tiếng Nhật' },
    { value: 'ko', label: 'Tiếng Hàn' },
    { value: 'fav', label: 'Giọng yêu thích' },
    { value: 'all', label: 'Tất cả ngôn ngữ' }
  ];

  function genderLabel(g) {
    g = String(g || '').toLowerCase();
    return g === 'female' ? 'Nữ' : (g === 'male' ? 'Nam' : '');
  }

  function loadEdgeVoices() {
    if (sheetState.edgeLoading || edgeVoiceList) return;
    sheetState.edgeLoading = true;
    GM_tts.getEdgeVoices(function (list) {
      sheetState.edgeLoading = false;
      if (Array.isArray(list) && list.length) {
        edgeVoiceList = list.filter(function (v) { return v && /^[A-Za-z0-9_-]{3,80}$/.test(String(v.name)); });
        sheetState.edgeFailed = false;
      } else {
        sheetState.edgeFailed = true;
      }
      renderSettings();
    });
  }

  function renderEdgeVoices(holder) {
    while (holder.firstChild) holder.removeChild(holder.firstChild);
    var pref = getEdgeVoicePref();
    var favs = getEdgeFavs();
    var lang = sheetState.edgeLang;
    var q = String(sheetState.edgeQuery || '').trim().toLowerCase();
    var grid = el('div', 'grid');
    grid.style.marginBottom = '0';

    if (!q && lang !== 'fav') {
      grid.appendChild(tile('Tự động', 'Theo ngôn ngữ của đoạn đang đọc', pref === 'auto', function () { pickEdgeVoice('auto'); }));
    }
    var list = edgeVoiceList || Object.keys(EDGE_AUTO_VOICES).map(function (k) {
      var id = EDGE_AUTO_VOICES[k];
      return { name: id, lang: id.slice(0, 5), gender: '' };
    });
    var shown = 0;
    for (var i = 0; i < list.length && shown < 40; i++) {
      var v = list[i];
      var vlang = String(v.lang || '').toLowerCase();
      if (lang === 'fav' && favs.indexOf(v.name) < 0) continue;
      if (lang !== 'fav' && lang !== 'all' && vlang.indexOf(lang + '-') !== 0) continue;
      var name = voiceShort(v.name);
      if (q && (name + ' ' + v.name + ' ' + (v.label || '')).toLowerCase().indexOf(q) < 0) continue;
      var sub = [v.lang, genderLabel(v.gender)].filter(Boolean).join(' · ') + (favs.indexOf(v.name) >= 0 ? ' · ★' : '');
      grid.appendChild(tile(name, sub, pref === v.name, (function (id) { return function () { pickEdgeVoice(id); }; })(v.name)));
      shown++;
    }
    holder.appendChild(grid);
    if (!shown) {
      holder.appendChild(el('div', 'note', lang === 'fav' ? 'Chưa có giọng yêu thích. Chọn một giọng rồi bật "Thêm vào yêu thích".' : 'Không có giọng phù hợp.'));
    }
  }

  function pickEdgeVoice(id) {
    GM_setValue('edge_voice', id);
    renderSettings();
    renderPlayer();
    restartCurrent();
  }

  function renderAiBox(col) {
    var box = el('div', 'box stack');
    var st = sheetState.aiStatus || {};
    var styleNames = {
      tich_phong: 'Tịch Phong (dịu dàng cổ phong)',
      tvb_south: 'Lồng tiếng miền Nam (HK / Trung)',
      natural: 'Tự nhiên',
      cheerful: 'Tươi sáng',
      storyteller: 'Kể chuyện đêm khuya',
      brisk: 'Nhanh gọn',
      custom: 'Tùy chỉnh trong A Yue'
    };
    var styleTxt = styleNames[st.style] || st.style || 'Mặc định A Yue';
    box.appendChild(el('div', 'note', 'Đang dùng trực tiếp API key Gemini đã nhập ở A Yue (không cần nhập lại, key không bao giờ lộ ra trang web).'));
    box.appendChild(el('div', 'row-val', 'Giọng: ' + (st.voice || 'Aoede') + ' · Phong cách: ' + styleTxt));
    switchRow(box, 'Lỗi mạng/hết lượt thì đọc tạm bằng Edge hoặc giọng máy', getEdgeFallback(), function (v) {
      GM_setValue('edge_fallback_device', v);
    });
    box.appendChild(el('div', 'note', 'Đổi giọng, phong cách lồng tiếng (vd: Lồng tiếng miền Nam HK/Trung) hoặc prompt riêng ngay trong Cài đặt A Yue → Giọng nói.'));
    col.appendChild(box);
  }

  function renderEdgeBox(col) {
    var box = el('div', 'box stack');
    if (!sheetState.edgeLang) {
      var pref = getEdgeVoicePref();
      sheetState.edgeLang = pref !== 'auto' ? pref.slice(0, 2).toLowerCase() : textLang(document.title + ' ' + ((readable && readable.el && readable.el.innerText) || '').slice(0, 400));
      if (!EDGE_LANGS.some(function (l) { return l.value === sheetState.edgeLang; })) sheetState.edgeLang = 'all';
    }

    box.appendChild(el('div', 'field-label', 'Ngôn ngữ giọng'));
    var langSel = makeSelect(EDGE_LANGS, sheetState.edgeLang, function (v) {
      sheetState.edgeLang = v;
      renderEdgeVoices(holder);
    });
    box.appendChild(langSel.wrap);

    var search = el('div', 'field');
    var input = el('input');
    input.type = 'search';
    input.placeholder = 'Tìm giọng (ví dụ: Hoài My, Xiaoxiao)';
    input.value = sheetState.edgeQuery || '';
    input.addEventListener('input', function () {
      sheetState.edgeQuery = input.value;
      renderEdgeVoices(holder);
    });
    search.appendChild(input);
    box.appendChild(search);

    var holder = el('div');
    box.appendChild(holder);
    renderEdgeVoices(holder);

    if (sheetState.edgeLoading) box.appendChild(el('div', 'note', 'Đang tải danh sách giọng từ Microsoft...'));
    else if (sheetState.edgeFailed) box.appendChild(el('div', 'note err', 'Không tải được danh sách giọng. Hãy kiểm tra mạng rồi mở lại cài đặt.'));

    var cur = getEdgeVoicePref();
    if (cur !== 'auto') {
      var favs = getEdgeFavs();
      switchRow(box, 'Thêm ' + voiceShort(cur) + ' vào yêu thích', favs.indexOf(cur) >= 0, function (on) {
        var list = getEdgeFavs().filter(function (x) { return x !== cur; });
        if (on) list.unshift(cur);
        setEdgeFavs(list);
        renderSettings();
      });
    }
    switchRow(box, 'Tô sáng từng từ đang đọc', getWordHighlight(), function (v) {
      GM_setValue('highlight_word', v);
      if (!v) clearWord();
    });
    switchRow(box, 'Lỗi mạng thì đọc tạm bằng giọng máy', getEdgeFallback(), function (v) { GM_setValue('edge_fallback_device', v); });
    box.appendChild(el('div', 'note', 'Giọng Microsoft Edge là dịch vụ trực tuyến miễn phí nhưng không chính thức: cần Internet, có lúc chậm hoặc ngừng hoạt động. Yue chỉ gửi đoạn văn đang đọc tới Microsoft, không lưu lại nội dung.'));
    col.appendChild(box);

    if (!edgeVoiceList) loadEdgeVoices();
  }

  var PREVIEW_TEXTS = {
    vi: 'Xin chào, đây là giọng đọc của trình duyệt Yue. Chúc bạn nghe truyện vui vẻ.',
    zh: '你好，这是 Yue 浏览器的朗读声音，祝你听书愉快。',
    ja: 'こんにちは、Yue ブラウザの読み上げ音声です。',
    ko: '안녕하세요, Yue 브라우저의 읽기 음성입니다.',
    en: 'Hello, this is the Yue browser reading voice. Enjoy your stories.'
  };

  function previewVoice(btn) {
    var label = 'Nghe thử';
    btn.textContent = 'Đang phát...';
    function done() { btn.textContent = label; }
    if (state.playing && !state.paused) togglePause();
    GM_tts.stop();
    if (getEngine() === 'gemini' && aiActive()) {
      GM_tts.speak(PREVIEW_TEXTS.vi, {
        engine: 'gemini',
        rate: getRate(),
        voice: (sheetState.aiStatus && sheetState.aiStatus.voice) || '',
        onDone: done,
        onError: function (err) { btn.textContent = 'Gemini AI: ' + (err || 'lỗi'); setTimeout(done, 4000); }
      });
      return;
    }
    if (edgeActive()) {
      var pref = getEdgeVoicePref();
      var lang = pref === 'auto' ? (sheetState.edgeLang || 'vi') : pref.slice(0, 2).toLowerCase();
      var text = PREVIEW_TEXTS[lang] || PREVIEW_TEXTS.en;
      var o = edgeOpts(pref === 'auto' ? edgeVoiceFor(text) : pref);
      o.onDone = done;
      o.onError = function (err) { btn.textContent = edgeErrorText(err); setTimeout(done, 4000); };
      GM_tts.speak(text, o);
      return;
    }
    speakAndroid(PREVIEW_TEXTS.vi, {
      onDone: done,
      onError: function () { btn.textContent = 'Không đọc được, hãy kiểm tra bộ đọc'; },
      onMissingVoice: function () { btn.textContent = 'Máy chưa có giọng tiếng Việt'; }
    });
  }

  function openSettings() {
    if (ui.scrim || !ensureHost()) return;
    sheetState.engineInfo = null;
    sheetState.voices = null;
    sheetState.edgeLang = '';
    sheetState.edgeQuery = '';
    sheetState.edgeFailed = false;
    var scrim = el('div', 'scrim');
    var sheet = el('div', 'sheet');
    sheet.setAttribute('role', 'dialog');
    sheet.setAttribute('aria-label', 'Cài đặt Yue Voice');
    sheet.appendChild(el('div', 'handle'));
    var scroll = el('div', 'scroll');
    sheet.appendChild(scroll);
    scrim.appendChild(sheet);
    scrim.addEventListener('click', function (e) { if (e.target === scrim) closeSettings(); });
    ui.root.appendChild(scrim);
    ui.scrim = scrim;
    ui.scroll = scroll;
    renderSettings();
  }

  function closeSettings() {
    if (ui.scrim && ui.scrim.parentNode) ui.scrim.parentNode.removeChild(ui.scrim);
    ui.scrim = null;
    ui.scroll = null;
    renderPlayer();
  }

  document.addEventListener('keydown', function (e) {
    if (e.key === 'Escape' && ui.scrim) closeSettings();
  }, true);

  // When the user comes back from Android's TTS settings, refresh engine/voice info.
  document.addEventListener('visibilitychange', function () {
    if (document.visibilityState === 'visible' && ui.scrim && getEngine() === 'android') {
      sheetState.engineInfo = null;
      sheetState.voices = null;
      renderSettings();
    }
  });

  // ── Floating button ─────────────────────────────────────────────────────

  var readable = null;

  function updateFab() {
    var want = getShowFab() && !!readable && !state.playing;
    if (want && !ui.fab && ensureHost()) {
      var fab = el('button', 'fab');
      fab.type = 'button';
      fab.setAttribute('aria-label', 'Đọc trang này');
      fab.appendChild(icon('headphones', 22));
      fab.addEventListener('click', startReading);
      ui.root.appendChild(fab);
      ui.fab = fab;
    }
    if (ui.fab) ui.fab.style.display = want ? 'flex' : 'none';
  }

  // ─────────────────────────────────────────────────────────────────────────
  // Boot
  // ─────────────────────────────────────────────────────────────────────────

  GM_registerMenuCommand('Đọc trang này ngay', startReading);
  GM_registerMenuCommand('Cài đặt giọng & Tùy chỉnh', openSettings);
  GM_registerMenuCommand('Dừng đọc', stopReading);

  // Retired Gemini and Azure engines: wipe their stored keys and options.
  ['tts_engine', 'gemini_api_key', 'gemini_model', 'gemini_voice', 'azure_key', 'azure_region', 'azure_voice'].forEach(function (k) {
    if (GM_getValue(k, undefined) !== undefined) GM_deleteValue(k);
  });

  // Seed defaults so Yue's toolbar custom-settings sheet lists them
  getEngine();
  getRate();
  getPitch();
  getEdgeVoicePref();
  getEdgeFallback();
  getWordHighlight();
  getAutoNext();
  getHighlight();
  getShowFab();
  getSkipJunk();
  getSleepMinutes();

  applyPalette();
  readable = findContentRoot();
  updateFab();

  // Warm the Edge TTS clip cache in the background on novel pages so Play starts instantly.
  if (readable && readable.isNovel && edgeActive() && edgeSupported()) {
    setTimeout(function () {
      if (state.playing) return;
      var initial = extractChunks(readable);
      for (var i = 0; i < Math.min(2, initial.length); i++) {
        GM_tts.prefetch(initial[i].text, edgeOpts(edgeVoiceFor(initial[i].text)));
      }
    }, 250);
  }

  window.addEventListener('pagehide', function () {
    GM_tts.stop();
  });

  try {
    var ts = Number(sessionStorage.getItem('yue_voice_autonext') || 0);
    if (ts && (Date.now() - ts) < 20000) {
      sessionStorage.removeItem('yue_voice_autonext');
      setTimeout(startReading, 600);
    }
  } catch (_) {}
})();
