(function () {
  'use strict';
  if (window.__yueDocStartBooted) return;
  window.__yueDocStartBooted = true;

  var isTop = (window.top === window.self);
  var bgEnabled = (typeof window.__yueInitBgPlay === 'boolean') ? window.__yueInitBgPlay : false;
  var bgGuardUntil = 0;
  var inBackground = false;
  var pipGuard = false;
  var lastUserTapMs = 0;
  var lastPlayingMs = 0;
  var lastTimeSyncMs = 0;
  var lastAutoResumeMs = 0;
  var stopSuppressUntil = 0;
  var userPausedExplicitly = false;
  var titleMutatedOnSpa = false;
  var lastObservedHref = location.href;
  var activeMedia = null;
  var fsPipActive = false;
  var pipSheet = null;
  var pipStyleEl = null;
  var lastPipTarget = null;
  var seenMediaUrls = Object.create(null);

  function post(obj) {
    try {
      if (window.__yueChannel && typeof window.__yueChannel.postMessage === 'function') {
        window.__yueChannel.postMessage(JSON.stringify(obj));
      }
    } catch (_) {}
  }

  // 1. Document-Start Page Visibility & Focus Shield (only spoof on tabs actually playing or in 90s grace!)
  var lastActiveMediaCheckMs = 0;
  var lastActiveMediaResult = false;
  function hasActiveMediaElement() {
    if (activeMedia && activeMedia.isConnected && !activeMedia.paused && !activeMedia.ended) return true;
    var now = Date.now();
    if (now - lastActiveMediaCheckMs < 400) return lastActiveMediaResult;
    lastActiveMediaCheckMs = now;
    var found = false;
    try {
      // Fast query only (never run deep 400-node Shadow DOM walk on every document.hidden read).
      var list = document.querySelectorAll('video, audio');
      for (var i = 0; i < list.length; i++) {
        if (!list[i].paused && !list[i].ended) { found = true; break; }
      }
    } catch (_) {}
    lastActiveMediaResult = found;
    return found;
  }

  function shouldSpoofVisible() {
    return fsPipActive || (bgEnabled && (hasActiveMediaElement() || (lastPlayingMs > 0 && (Date.now() - lastPlayingMs) < 90000)));
  }

  var origHiddenDesc = Object.getOwnPropertyDescriptor(Document.prototype, 'hidden');
  var origWebkitHiddenDesc = Object.getOwnPropertyDescriptor(Document.prototype, 'webkitHidden');
  var origVisDesc = Object.getOwnPropertyDescriptor(Document.prototype, 'visibilityState');
  var origWebkitVisDesc = Object.getOwnPropertyDescriptor(Document.prototype, 'webkitVisibilityState');
  var origHasFocus = Document.prototype.hasFocus;

  try {
    Object.defineProperty(Document.prototype, 'hidden', {
      configurable: true,
      get: function () { return shouldSpoofVisible() ? false : (origHiddenDesc && origHiddenDesc.get ? origHiddenDesc.get.call(this) : false); }
    });
    Object.defineProperty(Document.prototype, 'webkitHidden', {
      configurable: true,
      get: function () { return shouldSpoofVisible() ? false : (origWebkitHiddenDesc && origWebkitHiddenDesc.get ? origWebkitHiddenDesc.get.call(this) : false); }
    });
    Object.defineProperty(Document.prototype, 'visibilityState', {
      configurable: true,
      get: function () { return shouldSpoofVisible() ? 'visible' : (origVisDesc && origVisDesc.get ? origVisDesc.get.call(this) : 'visible'); }
    });
    Object.defineProperty(Document.prototype, 'webkitVisibilityState', {
      configurable: true,
      get: function () { return shouldSpoofVisible() ? 'visible' : (origWebkitVisDesc && origWebkitVisDesc.get ? origWebkitVisDesc.get.call(this) : 'visible'); }
    });
    if (typeof origHasFocus === 'function') {
      Document.prototype.hasFocus = function () {
        return shouldSpoofVisible() ? true : origHasFocus.call(this);
      };
    }
  } catch (_) {}

  // 1b. Intercept HTMLMediaElement.prototype.pause so YouTube's anti-PiP / anti-background JS
  // CANNOT pause the hardware VP9/H264 decoder every 250ms (eliminates the 3Hz PiP & BG audio stutter!).
  var origMediaPause = HTMLMediaElement.prototype.pause;
  try {
    HTMLMediaElement.prototype.pause = function () {
      var now = Date.now();
      var recentTap = (now - lastUserTapMs) <= 850;
      var protectedMode = bgEnabled && (fsPipActive || pipGuard || inBackground || now <= bgGuardUntil);
      if (protectedMode && !userPausedExplicitly && !recentTap && !this.ended && this === activeMedia) {
        // Silently absorb site-initiated anti-PiP/anti-background pause before it stalls AudioTrack/MediaCodec!
        return;
      }
      return origMediaPause.apply(this, arguments);
    };
  } catch (_) {}

  function armBgGuardAndResume() {
    var el = findTargetMedia();
    var recentlyPlaying = (Date.now() - lastPlayingMs) < 5000;
    if (!bgEnabled || userPausedExplicitly) return;
    if (!el && !recentlyPlaying) return;
    bgGuardUntil = Math.max(bgGuardUntil, Date.now() + 5000);
    if (el && el.paused && recentlyPlaying && !el.ended) {
      setTimeout(function () {
        try {
          var cur = findTargetMedia();
          if (cur && cur.paused && !cur.ended && !userPausedExplicitly && bgEnabled) {
            cur.play().catch(function () {});
          }
        } catch (_) {}
      }, 120);
    }
  }

  function blockWhenProtected(ev) {
    if (shouldSpoofVisible()) {
      armBgGuardAndResume();
      ev.stopImmediatePropagation();
    }
  }
  document.addEventListener('visibilitychange', blockWhenProtected, true);
  document.addEventListener('webkitvisibilitychange', blockWhenProtected, true);
  window.addEventListener('pagehide', blockWhenProtected, true);
  document.addEventListener('freeze', blockWhenProtected, true);
  window.addEventListener('blur', function (ev) {
    if (fsPipActive || (bgEnabled && ((activeMedia && !activeMedia.paused) || (Date.now() - lastPlayingMs) < 4000))) {
      armBgGuardAndResume();
      ev.stopImmediatePropagation();
    }
  }, true);

  // Track real intentional in-viewport taps (NEVER count bottom/side OS app-switch gesture swipes!)
  function isInsideSafeViewport(ev) {
    var x = typeof ev.clientX === 'number' ? ev.clientX : -1;
    var y = typeof ev.clientY === 'number' ? ev.clientY : -1;
    if (ev.changedTouches && ev.changedTouches.length) {
      x = ev.changedTouches[0].clientX;
      y = ev.changedTouches[0].clientY;
    }
    if (x < 0 || y < 0) return true;
    var w = window.innerWidth || 360;
    var h = window.innerHeight || 640;
    return x > 24 && x < (w - 24) && y > 36 && y < (h - 52);
  }
  var lastInlineTapEmitMs = 0;
  function isPlayerTap(ev) {
    try {
      var t = ev && ev.target;
      if (t && t.closest && t.closest('video, .jwplayer, .artplayer-app, .dplayer, .video-js, .plyr, #player, ytm-player, .html5-video-player')) {
        return true;
      }
      var touch = (ev.changedTouches && ev.changedTouches[0]) || ev;
      var x = typeof touch.clientX === 'number' ? touch.clientX : -1;
      var y = typeof touch.clientY === 'number' ? touch.clientY : -1;
      if (x >= 0 && y >= 0) {
        var vids = vidsForTap();
        for (var i = 0; i < vids.length; i++) {
          var r = vids[i].getBoundingClientRect();
          if (r.width >= 120 && r.height >= 80 && x >= r.left && x <= r.right && y >= r.top && y <= r.bottom) {
            return true;
          }
        }
      }
    } catch (_) {}
    return false;
  }
  function onTrustedTap(ev) {
    if (ev && ev.isTrusted && isInsideSafeViewport(ev)) {
      var now = Date.now();
      lastUserTapMs = now;
      if ((ev.type === 'click' || ev.type === 'touchend') && (now - lastInlineTapEmitMs) > 250 && isPlayerTap(ev)) {
        lastInlineTapEmitMs = now;
        post({ type: 'INLINE_PLAYER_TAP' });
      }
    }
  }
  function onGestureCancelled() {
    lastUserTapMs = 0;
  }
  window.addEventListener('click', onTrustedTap, true);
  window.addEventListener('touchend', onTrustedTap, true);
  window.addEventListener('pointerup', onTrustedTap, true);
  window.addEventListener('keydown', function (ev) { if (ev && ev.isTrusted) lastUserTapMs = Date.now(); }, true);
  window.addEventListener('touchcancel', onGestureCancelled, true);
  window.addEventListener('pointercancel', onGestureCancelled, true);

  // 2. Capture navigator.mediaSession metadata for Lock Screen / Magic Capsule / Bluetooth notification
  var metaUrl = '';
  var metaTitle = '';
  var metaArtist = '';
  var metaArtwork = '';

  function absUrl(u) {
    if (!u || typeof u !== 'string') return '';
    u = u.trim();
    if (!u || u.startsWith('data:') || u.startsWith('blob:')) return '';
    try { return new URL(u, location.href).href; } catch (_) { return u; }
  }

  function emitTopMeta() {
    if (!isTop) return;
    post({
      type: 'TOP_MEDIA_META',
      title: collectTitle(),
      artist: collectArtist(),
      artwork: collectArtwork(),
      host: location.hostname || ''
    });
  }

  try {
    if (navigator.mediaSession) {
      var origDesc = Object.getOwnPropertyDescriptor(Object.getPrototypeOf(navigator.mediaSession), 'metadata');
      if (origDesc && origDesc.set) {
        Object.defineProperty(navigator.mediaSession, 'metadata', {
          configurable: true,
          get: function () { return origDesc.get ? origDesc.get.call(this) : null; },
          set: function (val) {
            if (val) {
              metaUrl = location.href;
              metaTitle = val.title || '';
              metaArtist = val.artist || val.album || '';
              metaArtwork = '';
              if (val.artwork && val.artwork.length) {
                for (var ai = val.artwork.length - 1; ai >= 0; ai--) {
                  var cand = absUrl(val.artwork[ai] && val.artwork[ai].src);
                  if (cand) { metaArtwork = cand; break; }
                }
              }
            }
            origDesc.set.call(this, val);
            if (isTop) emitTopMeta();
            if (activeMedia && !activeMedia.paused) notifyMediaState(true, activeMedia);
          }
        });
      }
    }
  } catch (_) {}

  function hasFreshMeta() {
    return metaUrl && metaUrl === location.href;
  }

  function collectTitle() {
    if (hasFreshMeta() && metaTitle) return metaTitle;
    if (titleMutatedOnSpa && document.title) return document.title;
    var og = document.querySelector('meta[property="og:title"]');
    return document.title || (og && og.content) || location.hostname;
  }

  function collectArtist() {
    if (hasFreshMeta() && metaArtist) return metaArtist;
    var ch = document.querySelector(
      'ytm-slim-owner-renderer .slim-owner-channel-name,' +
      'ytm-slim-owner-renderer .slim-owner-icon-and-title,' +
      'ytd-channel-name #text, ytd-channel-name a, [itemprop="author"]'
    );
    return (ch && ch.textContent ? ch.textContent.trim() : '') || location.hostname;
  }

  function extractYoutubeThumbUrl() {
    var host = (location.hostname || '').toLowerCase();
    if (!host.endsWith('youtube.com') && host !== 'youtu.be') return '';
    try {
      var u = new URL(location.href);
      var vid = u.searchParams.get('v');
      if (!vid && host === 'youtu.be') {
        vid = u.pathname.replace(/^\/+/, '').split('/')[0];
      }
      if (!vid) {
        var m = u.pathname.match(/\/(?:shorts|live|embed)\/([A-Za-z0-9_-]{6,})/);
        if (m) vid = m[1];
      }
      if (vid && /^[A-Za-z0-9_-]{6,}$/.test(vid)) {
        return 'https://i.ytimg.com/vi/' + vid + '/hqdefault.jpg';
      }
    } catch (_) {}
    return '';
  }

  function collectArtwork() {
    if (hasFreshMeta() && metaArtwork) return metaArtwork;
    var ytThumb = extractYoutubeThumbUrl();
    if (ytThumb) return ytThumb;
    var cover = document.querySelector('.vinyl img, .cover img, .album img, img[class*="cover" i], img[class*="vinyl" i]');
    if (cover && cover.src) {
      var cu = absUrl(cover.src);
      if (cu) return cu;
    }
    var og = document.querySelector('meta[property="og:image"], link[rel="image_src"]');
    var ogUrl = og ? absUrl(og.content || og.href || '') : '';
    if (ogUrl) return ogUrl;
    var ico = document.querySelector('link[rel="apple-touch-icon"], link[rel~="icon"]');
    return ico ? absUrl(ico.href || '') : '';
  }

  if (isTop) {
    try {
      var lastTopTitle = document.title;
      var syncTopMeta = function () {
        if (location.href !== lastObservedHref) {
          lastObservedHref = location.href;
          titleMutatedOnSpa = false;
        }
        if (document.title && document.title !== lastTopTitle) {
          lastTopTitle = document.title;
          titleMutatedOnSpa = true;
          metaUrl = '';
          metaTitle = '';
          emitTopMeta();
        }
      };
      var tObserver = new MutationObserver(syncTopMeta);
      var observeTitle = function () {
        var tEl = document.querySelector('title');
        if (tEl) tObserver.observe(tEl, { childList: true, characterData: true, subtree: true });
      };
      if (document.head) observeTitle();
      else document.addEventListener('DOMContentLoaded', observeTitle, { once: true });
      window.addEventListener('popstate', function () { setTimeout(emitTopMeta, 150); });
    } catch (_) {}
  }

  function bestMediaUrl(el) {
    if (!el) return '';
    var src = el.currentSrc || el.src || '';
    if (src && !src.startsWith('blob:')) return src;
    var s = el.querySelector && el.querySelector('source[src]');
    return (s && s.src && !s.src.startsWith('blob:')) ? s.src : '';
  }

  function notifyMediaState(playing, el, isSeeked) {
    var dur = (el && isFinite(el.duration) && el.duration > 0) ? Math.floor(el.duration * 1000) : 0;
    var pos = (el && isFinite(el.currentTime)) ? Math.floor(el.currentTime * 1000) : 0;
    var isVideo = el && el.tagName === 'VIDEO';
    var w = isVideo ? (el.videoWidth || 0) : 0;
    var h = isVideo ? (el.videoHeight || 0) : 0;
    var vb = 0;
    if (isVideo && el.getBoundingClientRect) {
      try {
        var r = el.getBoundingClientRect();
        if (r && r.height > 40 && r.bottom > 0) vb = Math.round(r.bottom);
      } catch (_) {}
    }
    var bufEndMs = 0;
    try {
      if (el && el.buffered && el.buffered.length > 0 && isFinite(el.currentTime)) {
        for (var bi = 0; bi < el.buffered.length; bi++) {
          if (el.buffered.start(bi) <= el.currentTime + 0.5) {
            bufEndMs = Math.max(bufEndMs, Math.floor(el.buffered.end(bi) * 1000));
          }
        }
      }
    } catch (_) {}
    var isBuffering = !!(el && !el.paused && !el.ended && el.readyState < 3);
    post({
      type: 'MEDIA_STATE',
      isTop: isTop,
      playing: !!playing,
      isVideo: !!isVideo,
      seeked: !!isSeeked,
      title: collectTitle(),
      artist: collectArtist(),
      artwork: collectArtwork(),
      durationMs: dur,
      positionMs: pos,
      bufferedEndMs: bufEndMs,
      buffering: isBuffering,
      muted: !!(el && el.muted),
      loop: !!(el && el.loop),
      rate: (el && isFinite(el.playbackRate) && el.playbackRate > 0) ? el.playbackRate : 1,
      videoW: w,
      videoH: h,
      videoBottomCss: vb,
      src: bestMediaUrl(el)
    });
  }

  // 2b. Shadow-DOM piercing media discovery (Velo collectAllVideos port):
  // querySelectorAll never enters shadow roots, so web-component players were invisible.
  function deepQueryAll(sel, root, out, depth) {
    out = out || [];
    depth = depth || 0;
    if (!root || depth > 6) return out;
    try {
      var els = root.querySelectorAll(sel);
      for (var i = 0; i < els.length; i++) out.push(els[i]);
    } catch (_) {}
    try {
      var all = root.querySelectorAll('*');
      for (var j = 0; j < all.length; j++) {
        if (all[j].shadowRoot) deepQueryAll(sel, all[j].shadowRoot, out, depth + 1);
      }
    } catch (_) {}
    return out;
  }
  function deepMediaAll(sel, root) { return deepQueryAll(sel, root || document, [], 0); }
  var tapVidCache = null, tapVidCacheT = 0;
  function vidsForTap() {
    var n = Date.now();
    if (tapVidCache && n - tapVidCacheT < 1500) return tapVidCache;
    tapVidCache = deepMediaAll('video');
    tapVidCacheT = n;
    return tapVidCache;
  }

  // Media events are not composed: they never cross a shadow boundary, so elements found
  // inside shadow roots need their own listeners (light-DOM dupes are harmless).
  function bindMediaDeep(el) {
    if (!el || el.__yueBound) return;
    el.__yueBound = 1;
    el.addEventListener('play', function () {
      activeMedia = el; userPausedExplicitly = false; lastPlayingMs = Date.now();
      notifyMediaState(true, el);
      var src = bestMediaUrl(el);
      if (src) reportSniffed(src, el.tagName === 'VIDEO' ? 'video' : 'audio', false);
    });
    el.addEventListener('playing', function () {
      activeMedia = el; userPausedExplicitly = false; lastPlayingMs = Date.now();
      notifyMediaState(true, el);
    });
    el.addEventListener('timeupdate', function () {
      if (el.paused) return;
      activeMedia = el;
      var now = Date.now(); lastPlayingMs = now;
      if (now - lastTimeSyncMs >= 3000) { lastTimeSyncMs = now; notifyMediaState(true, el, false); }
    });
    el.addEventListener('seeked', function () {
      lastTimeSyncMs = Date.now();
      notifyMediaState(!el.paused, el, true);
    });
    el.addEventListener('pause', function () {
      var now = Date.now();
      var recentTap = (now - lastUserTapMs) <= 850;
      var protectedMode = bgEnabled && (fsPipActive || inBackground || now <= bgGuardUntil);
      if (protectedMode && !recentTap && !userPausedExplicitly && !el.ended && (now - lastAutoResumeMs) > 900) {
        lastAutoResumeMs = now;
        setTimeout(function () {
          try {
            if (el.paused && !el.ended && !userPausedExplicitly && bgEnabled) el.play().catch(function () {});
          } catch (_) {}
        }, 120);
        return;
      }
      if (Date.now() < stopSuppressUntil) return;
      notifyMediaState(false, el);
    });
    el.addEventListener('ended', function () {
      if (Date.now() < stopSuppressUntil) return;
      notifyMediaState(false, el);
    });
  }
  function scanMediaDeep() {
    try {
      var els = deepMediaAll('video,audio');
      for (var i = 0; i < els.length; i++) bindMediaDeep(els[i]);
    } catch (_) {}
  }
  function kickMediaScan() { scanMediaDeep(); }
  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', kickMediaScan);
  else kickMediaScan();
  window.addEventListener('load', kickMediaScan);
  setInterval(kickMediaScan, 3000);

  // Background watchdog: recovers media paused by native audio-focus loss
  // (another app grabbing AUDIOFOCUS) or aggressive site scripts while the app
  // is away. The one-shot pause handler above fires while focus is still held
  // by the other app, so play() fails silently — this retries until it succeeds.
  setInterval(function () {
    try {
      if (!bgEnabled || userPausedExplicitly) return;
      var el = findTargetMedia();
      if (!el || !el.paused || el.ended) return;
      var protectedMode = fsPipActive || inBackground || pipGuard || (Date.now() <= bgGuardUntil);
      if (!protectedMode) return;
      if ((Date.now() - lastAutoResumeMs) < 1800) return;
      lastAutoResumeMs = Date.now();
      el.play().catch(function () {});
    } catch (_) {}
  }, 2000);

  // 3. Listen to BOTH <video> and <audio> events (main frame + iframes!)
  function isMediaEl(el) {
    return el && (el.tagName === 'VIDEO' || el.tagName === 'AUDIO');
  }

  document.addEventListener('play', function (ev) {
    var t = ev.target;
    if (!isMediaEl(t)) return;
    activeMedia = t;
    userPausedExplicitly = false;
    lastPlayingMs = Date.now();
    notifyMediaState(true, t);
    var src = bestMediaUrl(t);
    if (src) reportSniffed(src, t.tagName === 'VIDEO' ? 'video' : 'audio', false);
  }, true);

  document.addEventListener('playing', function (ev) {
    var t = ev.target;
    if (!isMediaEl(t)) return;
    activeMedia = t;
    userPausedExplicitly = false;
    lastPlayingMs = Date.now();
    notifyMediaState(true, t);
  }, true);

  document.addEventListener('waiting', function (ev) {
    var t = ev.target;
    if (!isMediaEl(t) || t.paused) return;
    notifyMediaState(true, t);
  }, true);

  document.addEventListener('canplay', function (ev) {
    var t = ev.target;
    if (!isMediaEl(t) || t.paused) return;
    notifyMediaState(true, t);
  }, true);

  document.addEventListener('timeupdate', function (ev) {
    var t = ev.target;
    if (!isMediaEl(t) || t.paused) return;
    activeMedia = t;
    var now = Date.now();
    lastPlayingMs = now;
    if (now - lastTimeSyncMs >= 3000) {
      lastTimeSyncMs = now;
      notifyMediaState(true, t, false);
    }
  }, true);

  document.addEventListener('seeked', function (ev) {
    var t = ev.target;
    if (!isMediaEl(t)) return;
    lastTimeSyncMs = Date.now();
    notifyMediaState(!t.paused, t, true);
  }, true);

  document.addEventListener('pause', function (ev) {
    var t = ev.target;
    if (!isMediaEl(t)) return;
    var now = Date.now();
    var recentTap = (now - lastUserTapMs) <= 850;
    var protectedMode = bgEnabled && (fsPipActive || inBackground || now <= bgGuardUntil);
    // Rate-limited Smart Auto-Resume Guard (max 1 resume attempt per 900ms — NEVER stutters in a tight loop!)
    if (protectedMode && !recentTap && !userPausedExplicitly && !t.ended && (now - lastAutoResumeMs) > 900) {
      lastAutoResumeMs = now;
      setTimeout(function () {
        try {
          if (t.paused && !t.ended && !userPausedExplicitly && bgEnabled) {
            t.play().catch(function () {});
          }
        } catch (_) {}
      }, 120);
      return;
    }
    if (Date.now() < stopSuppressUntil) return;
    notifyMediaState(false, t);
  }, true);

  document.addEventListener('ended', function (ev) {
    var t = ev.target;
    if (!isMediaEl(t)) return;
    if (Date.now() < stopSuppressUntil) return;
    notifyMediaState(false, t);
  }, true);

  // Forward control commands from top frame to child iframes (strictly require ev.source === window.top)
  window.addEventListener('message', function (ev) {
    try {
      if (window.parent && window.parent !== window && ev.source !== window.parent && ev.source !== window.top) return;
      var d = ev.data;
      if (d && d.__yueFwd === 1 && typeof window.__yueControl === 'function') {
        window.__yueControl(d.cmd, d.arg, true);
      }
    } catch (_) {}
  });

  function isLikelyHlsPath(u) {
    try {
      var p = new URL(u, location.href).pathname.toLowerCase();
      return /\.m3u8$/i.test(p);
    } catch (_) { return false; }
  }

  function isLikelyResourceMediaPath(u) {
    try {
      var p = new URL(u, location.href).pathname.toLowerCase();
      return /\.(mp4|m3u8|mpd|webm|mp3|m4a|flac|ogg|vtt|srt)$/i.test(p);
    } catch (_) { return false; }
  }

  // 4. Disguised HLS (#EXTM3U) & Multi-Media Sniffer (deduplicated fetch/XHR wrappers)
  function metaContent(sel) {
    var m = document.querySelector(sel);
    return m ? (m.getAttribute('content') || m.getAttribute('href') || '') : '';
  }

  // The page's own cover and title: the fallback thumbnail and name for what it plays.
  function pageMeta() {
    var thumb = metaContent('meta[property="og:image"], meta[property="og:image:url"], meta[name="twitter:image"], link[rel="image_src"]');
    var title = metaContent('meta[property="og:title"], meta[name="twitter:title"]') || document.title || '';
    return { thumb: thumb ? (absUrl(thumb) || '') : '', title: String(title).trim().slice(0, 160) };
  }

  function reportSniffed(url, hintType, confirmedHls, extra) {
    if (!url || typeof url !== 'string') return;
    if (!url.startsWith('http://') && !url.startsWith('https://')) {
      try { url = new URL(url, location.href).href; } catch (_) { return; }
    }
    extra = extra || {};
    // Once without details and once more when a cover or size turns up later.
    var key = (confirmedHls ? 'H:' : 'M:') + (extra.thumb || extra.w ? 'D:' : '') + url;
    if (seenMediaUrls[key]) return;
    seenMediaUrls[key] = 1;
    var pm = pageMeta();
    post({
      type: 'SNIFF_MEDIA',
      url: url,
      hintType: hintType || '',
      confirmedHls: !!confirmedHls,
      ct: extra.ct || '',
      thumb: extra.thumb ? (absUrl(extra.thumb) || '') : '',
      title: extra.title || '',
      w: extra.w || 0,
      h: extra.h || 0,
      dur: extra.dur || 0,
      audio: extra.audio ? (absUrl(extra.audio) || '') : '',
      dash: extra.dash ? 1 : 0,
      pageThumb: pm.thumb,
      pageTitle: pm.title
    });
  }

  // A response that says it is audio or video is media, whatever its link looks like.
  // Range answers (206) are usually MSE segments; for fbcdn.net we strip bytestart/byteend
  // as a low-priority fallback when JSON/DASH extraction hasn't surfaced a clean URL.
  function isFacebookPageHost() {
    var h = (location.hostname || '').toLowerCase();
    return h === 'facebook.com' || h.endsWith('.facebook.com') ||
      h === 'fb.watch' || h.endsWith('.fb.watch') || h === 'fb.com' || h.endsWith('.fb.com');
  }

  function stripFbByteRange(url) {
    try {
      var u = new URL(url, location.href);
      var h = (u.hostname || '').toLowerCase();
      if (h !== 'fbcdn.net' && !h.endsWith('.fbcdn.net')) return '';
      if (/\.(jpg|jpeg|png|webp|gif|avif|svg|js|css|woff2?|ico)$/i.test(u.pathname || '')) return '';
      if (!u.searchParams.has('bytestart') && !u.searchParams.has('byteend')) return '';
      u.searchParams.delete('bytestart');
      u.searchParams.delete('byteend');
      return u.href;
    } catch (_) { return ''; }
  }

  function reportByType(url, ct, status) {
    if (!url) return;
    ct = (ct || '').toLowerCase();
    if (status === 206) {
      var cleanFb = stripFbByteRange(url);
      if (cleanFb && (ct.indexOf('video/') === 0 || ct.indexOf('audio/') === 0)) {
        reportSniffed(cleanFb, ct.indexOf('audio/') === 0 ? 'audio' : 'video', false, { ct: ct.split(';')[0] });
      }
      return;
    }
    if (ct.indexOf('video/') === 0 || ct.indexOf('audio/') === 0 || ct.indexOf('dash+xml') >= 0) {
      reportSniffed(url, ct.indexOf('audio/') === 0 ? 'audio' : 'video', false, { ct: ct.split(';')[0] });
    }
  }

  function unescapeFbJsonStr(raw) {
    try { return JSON.parse('"' + raw + '"').replace(/&amp;/g, '&'); } catch (_) {}
    return String(raw || '')
      .replace(/\\\\\//g, '/').replace(/\\\//g, '/')
      .replace(/\\u002F/gi, '/').replace(/\\u0026/gi, '&').replace(/\\u0025/gi, '%')
      .replace(/\\u003C/gi, '<').replace(/\\u003E/gi, '>').replace(/\\u003D/gi, '=')
      .replace(/\\"/g, '"').replace(/&amp;/g, '&');
  }

  function parseFbDashAndReport(xmlStr, title) {
    if (!xmlStr || (xmlStr.indexOf('<AdaptationSet') < 0 && xmlStr.indexOf('<Representation') < 0)) return 0;
    var count = 0;
    var dur = 0;
    var dm = /mediaPresentationDuration="([^"]+)"/i.exec(xmlStr);
    if (dm) dur = isoDurationSec(dm[1]);
    var setRx = /<AdaptationSet\b([^>]*)>([\s\S]*?)<\/AdaptationSet>/gi;
    var repRx = /<Representation\b([^>]*)>([\s\S]*?)<\/Representation>/gi;
    var baseRx = /<BaseURL[^>]*>([\s\S]*?)<\/BaseURL>/i;
    var videos = [];
    var bestAudio = '';
    var bestAudioScore = -1;
    function readAttr(s, name) {
      var m = new RegExp(name + '\\s*=\\s*"([^"]*)"', 'i').exec(s || '');
      return m ? m[1] : '';
    }
    function consumeRep(isAudSet, isVidSet, attrs, body) {
      var bm = baseRx.exec(body || '');
      if (!bm) return;
      var u = unescapeFbJsonStr(bm[1].trim());
      if (u.indexOf('http') !== 0) return;
      var mime = readAttr(attrs, 'mimeType').toLowerCase();
      var codecs = readAttr(attrs, 'codecs').toLowerCase();
      var bw = Number(readAttr(attrs, 'bandwidth')) || 0;
      var w = Number(readAttr(attrs, 'width')) || 0;
      var h = Number(readAttr(attrs, 'height')) || 0;
      var isAud = isAudSet || mime.indexOf('audio/') === 0 || codecs.indexOf('mp4a') === 0 || codecs.indexOf('opus') === 0;
      var isVid = isVidSet || mime.indexOf('video/') === 0 || (!isAud && h > 0);
      if (isAud) {
        var score = ((codecs.indexOf('mp4a') === 0 || mime.indexOf('mp4') >= 0) ? 100000000 : 0) + bw;
        if (score > bestAudioScore) { bestAudioScore = score; bestAudio = u; }
      } else if (isVid) {
        var rank = codecs.indexOf('avc') === 0 ? 3 : ((codecs.indexOf('hev') === 0 || codecs.indexOf('hvc') === 0) ? 2 : 1);
        videos.push({ url: u, w: w, h: h, bw: bw, rank: rank });
      }
    }
    var sm;
    var foundSet = false;
    while ((sm = setRx.exec(xmlStr)) !== null) {
      foundSet = true;
      var sMime = readAttr(sm[1], 'mimeType').toLowerCase();
      var sType = readAttr(sm[1], 'contentType').toLowerCase();
      var isAudS = sType === 'audio' || sMime.indexOf('audio/') === 0;
      var isVidS = sType === 'video' || sMime.indexOf('video/') === 0;
      repRx.lastIndex = 0;
      var rm;
      while ((rm = repRx.exec(sm[2])) !== null) consumeRep(isAudS, isVidS, rm[1], rm[2]);
    }
    if (!foundSet) {
      repRx.lastIndex = 0;
      var rm2;
      while ((rm2 = repRx.exec(xmlStr)) !== null) consumeRep(false, false, rm2[1], rm2[2]);
    }
    if (!videos.length || !bestAudio) return 0;
    var byH = {};
    for (var i = 0; i < videos.length; i++) {
      var v = videos[i];
      var key = v.h || v.w || 0;
      var cur = byH[key];
      if (!cur || v.rank > cur.rank || (v.rank === cur.rank && v.bw > cur.bw)) byH[key] = v;
    }
    for (var k in byH) {
      var e = byH[k];
      reportSniffed(e.url, 'video', false, { ct: 'video/mp4', w: e.w, h: e.h, dur: dur, title: title, audio: bestAudio, dash: 1 });
      count++;
    }
    return count;
  }

  function scanFbPayloadText(txt, title) {
    if (!txt || txt.length < 40 || txt.length > 3200000) return 0;
    if (txt.indexOf('playable_url') < 0 && txt.indexOf('progressive_url') < 0 &&
        txt.indexOf('browser_native_') < 0 && txt.indexOf('dash_manifest') < 0 &&
        txt.indexOf('hd_src') < 0 && txt.indexOf('sd_src') < 0) return 0;
    var found = 0;
    var cleanTitle = String(title || document.title || '').replace(/\s*[|\-]\s*Facebook\s*$/i, '').trim().slice(0, 140);
    // Keep a small ring buffer for FacebookExtractor.probeWebView() when GraphQL lands asynchronously.
    try {
      if (!Array.isArray(window.__yueFbMediaHits)) window.__yueFbMediaHits = [];
      var snippetRx = /"(?:playable_url_quality_hd|browser_native_hd_url|hd_src_no_ratelimit|hd_src|progressive_url|playable_url|browser_native_sd_url|sd_src_no_ratelimit|sd_src|dash_manifest|dash_manifest_xml_string)"\s*:\s*"(?:\\.|[^"\\])+"/g;
      var snippets = [];
      var sm;
      while ((sm = snippetRx.exec(txt)) !== null && snippets.length < 24) {
        if (sm[0].length < 120000) snippets.push(sm[0]);
      }
      if (snippets.length) {
        window.__yueFbMediaHits.unshift(snippets.join('\n'));
        if (window.__yueFbMediaHits.length > 8) window.__yueFbMediaHits.length = 8;
      }
    } catch (_) {}
    var dashRx = /"(?:dash_manifest|dash_manifest_xml_string)"\s*:\s*"((?:\\.|[^"\\])+)"/g;
    var dm;
    while ((dm = dashRx.exec(txt)) !== null && found < 60) {
      found += parseFbDashAndReport(unescapeFbJsonStr(dm[1]), cleanTitle);
    }
    var fbVidRx = /"(?:playable_url_quality_hd|browser_native_hd_url|hd_src_no_ratelimit|hd_src|progressive_url|playable_url|browser_native_sd_url|sd_src_no_ratelimit|sd_src)"\s*:\s*"(https?:[^"]+)"/g;
    var vm;
    while ((vm = fbVidRx.exec(txt)) !== null && found < 60) {
      var u = unescapeFbJsonStr(vm[1]);
      if (u.indexOf('http') === 0 && u.indexOf('facebook.com/tr') < 0) {
        reportSniffed(u, 'video', isLikelyHlsPath(u), { title: cleanTitle });
        found++;
      }
    }
    return found;
  }

  function isBiliPlayUrl(u) {
    if (!u) return false;
    var l = String(u).toLowerCase();
    return l.indexOf('/x/player/wbi/playurl') >= 0 ||
      l.indexOf('/x/player/playurl') >= 0 ||
      l.indexOf('/intl/gateway/web/playurl') >= 0;
  }

  function scanBiliPlayUrlJson(txt) {
    try {
      var j = JSON.parse(txt);
      var dash = j && ((j.data && (j.data.dash || (j.data.playurl && j.data.playurl.dash))) ||
        (j.result && j.result.dash) || j.dash);
      if (dash && dash.video && dash.video.length) probeDashObject(dash);
    } catch (_) {}
  }

  function isFbGraphqlUrl(u) {
    if (!u || !isFacebookPageHost()) return false;
    var lower = String(u).toLowerCase();
    return lower.indexOf('/api/graphql') >= 0 || lower.indexOf('/video/playback') >= 0;
  }

  function isoDurationSec(v) {
    var m = /^P(?:T)?(?:(\d+)H)?(?:(\d+)M)?(?:(\d+(?:\.\d+)?)S)?$/i.exec(String(v || ''));
    if (!m) return 0;
    return (Number(m[1] || 0) * 3600) + (Number(m[2] || 0) * 60) + Number(m[3] || 0);
  }

  // og:video, twitter:player:stream and JSON-LD VideoObject: many sites list the real file here
  // even when the player itself streams through a blob.
  // Bilibili-style DASH: the page keeps every quality in window.__playinfo__, video and audio as
  // separate whole files. Report each video quality with the best audio so both can be merged.
  function probePlatformMedia() {
    var h = (location.hostname || '').toLowerCase();
    var isTarget = h.indexOf('facebook.com') >= 0 || h.indexOf('fb.watch') >= 0 ||
      h.indexOf('instagram.com') >= 0 || h.indexOf('threads.net') >= 0 || h.indexOf('threads.com') >= 0 ||
      h.indexOf('tiktok.com') >= 0 || h.indexOf('douyin.com') >= 0 ||
      h.indexOf('xiaohongshu.com') >= 0 || h.indexOf('xhslink.com') >= 0 || h.indexOf('rednote') >= 0 ||
      h.indexOf('weibo.com') >= 0 || h.indexOf('kuaishou.com') >= 0 ||
      h.indexOf('pinterest.') >= 0 || h.indexOf('reddit.com') >= 0 ||
      h.indexOf('vimeo.com') >= 0 || h.indexOf('dailymotion.com') >= 0 ||
      h.indexOf('soundcloud.com') >= 0 || h.indexOf('bandcamp.com') >= 0 ||
      h.indexOf('zingmp3.vn') >= 0 || h.indexOf('nhaccuatui.com') >= 0;
    if (!isTarget) return;
    if (isFacebookPageHost()) {
      var fbScripts = document.querySelectorAll('script:not([src])');
      var fbSeen = 0;
      for (var fi = 0; fi < fbScripts.length && fbSeen < 60; fi++) {
        fbSeen += scanFbPayloadText(fbScripts[fi].textContent || '', document.title || '');
      }
      return;
    }
    var vidRx = /"(?:playable_url_quality_hd|playable_url|browser_native_hd_url|browser_native_sd_url|video_url|playAddr|downloadAddr|masterUrl|originUrl|mp4_url|hls_url|fallback_url|stream_url)"\s*:\s*"(https?:[^"]+)"/g;
    var audRx = /"(?:audio_url|mp3_url|m4a_url|flac_url|track_url|320|128)"\s*:\s*"(https?:[^"]+)"/g;
    var imgRx = /"(?:urlDefault|urlPre|origin_url|display_url)"\s*:\s*"(https?:[^"]+)"/g;
    var scripts = document.querySelectorAll('script:not([src])');
    var seen = 0;
    for (var i = 0; i < scripts.length && seen < 20; i++) {
      var txt = scripts[i].textContent || '';
      if (txt.length < 40 || txt.length > 450000) continue;
      var scan = function (rx, hint) {
        rx.lastIndex = 0;
        var m;
        while ((m = rx.exec(txt)) !== null && seen < 20) {
          var raw = m[1].replace(/\\u002F/gi, '/').replace(/\\u0026/gi, '&').replace(/\\\//g, '/');
          if (raw.indexOf('http') === 0) {
            reportSniffed(raw, hint, isLikelyHlsPath(raw), { title: document.title || '' });
            seen++;
          }
        }
      };
      if (txt.indexOf('playable_url') >= 0 || txt.indexOf('video_url') >= 0 ||
          txt.indexOf('browser_native_') >= 0 || txt.indexOf('playAddr') >= 0 ||
          txt.indexOf('masterUrl') >= 0 || txt.indexOf('originUrl') >= 0 ||
          txt.indexOf('fallback_url') >= 0 || txt.indexOf('mp4_url') >= 0 ||
          txt.indexOf('hls_url') >= 0) {
        scan(vidRx, 'video');
      }
      if (txt.indexOf('audio_url') >= 0 || txt.indexOf('mp3_url') >= 0 ||
          txt.indexOf('m4a_url') >= 0 || txt.indexOf('"320"') >= 0 || txt.indexOf('"128"') >= 0) {
        scan(audRx, 'audio');
      }
      if (txt.indexOf('urlDefault') >= 0 || txt.indexOf('display_url') >= 0 || txt.indexOf('origin_url') >= 0) {
        scan(imgRx, 'image');
      }
    }
  }

  function probeDashObject(dash) {
    if (!dash || !dash.video || !dash.video.length) return;
    function urlOf(t) { return t && (t.baseUrl || t.base_url || (t.backupUrl && t.backupUrl[0]) || (t.backup_url && t.backup_url[0]) || ''); }
    var audios = (dash.audio || []).concat(dash.flac && dash.flac.audio ? [dash.flac.audio] : []);
    var bestAudio = '';
    var bestBw = -1;
    for (var a = 0; a < audios.length; a++) {
      var au = urlOf(audios[a]);
      var ac = String(audios[a].codecs || '').toLowerCase();
      // Skip FLAC & Dolby (ac-3/ec-3) so MP4 muxing never produces silent output.
      if (au && ac.indexOf('flac') < 0 && ac.indexOf('ac-3') < 0 && ac.indexOf('ec-3') < 0 && (audios[a].bandwidth || 0) > bestBw) {
        bestBw = audios[a].bandwidth || 0;
        bestAudio = au;
      }
    }
    if (!bestAudio) return;
    // One stream per height, H.264 first: it plays everywhere, HEVC/AV1 only on some phones.
    var byHeight = {};
    for (var i = 0; i < dash.video.length; i++) {
      var v = dash.video[i];
      var u = urlOf(v);
      if (!u) continue;
      var c = String(v.codecs || '');
      var rank = c.indexOf('avc') === 0 ? 3 : (c.indexOf('hev') === 0 || c.indexOf('hvc') === 0 ? 2 : 1);
      var h = v.height || 0;
      var cur = byHeight[h];
      if (!cur || rank > cur.rank || (rank === cur.rank && (v.bandwidth || 0) > cur.bw)) {
        byHeight[h] = { url: u, rank: rank, bw: v.bandwidth || 0, w: v.width || 0, h: h };
      }
    }
    var title = (document.querySelector('h1') && document.querySelector('h1').textContent || document.title || '').trim();
    title = title.replace(/_哔哩哔哩_bilibili$/, '').replace(/[_\-|]\s*bilibili.*$/i, '').trim();
    var dur = dash.duration || 0;
    for (var k in byHeight) {
      var e = byHeight[k];
      reportSniffed(e.url, 'video', false, { ct: 'video/mp4', w: e.w, h: e.h, dur: dur, title: title, audio: bestAudio, dash: 1 });
    }
  }

  function probeDashPlayinfo() {
    var info = window.__playinfo__;
    var dash = info && ((info.data && info.data.dash) || info.dash || (info.result && info.result.dash));
    if (dash) { probeDashObject(dash); return; }
    // Mobile Bilibili (m.bilibili.com) stores readyVideoUrl / dash inside window.__INITIAL_STATE__
    try {
      var st = window.__INITIAL_STATE__;
      if (!st) return;
      var vd = (st.video && st.video.viewInfo) || st.videoData || (st.reduxAsyncConnect && st.reduxAsyncConnect.videoInfo) || {};
      var bTitle = (vd.title || document.title || '').replace(/_哔哩哔哩_bilibili$/, '').replace(/[_\-|]\s*bilibili.*$/i, '').trim();
      var rUrl = st.readyVideoUrl || (st.playUrl && (st.playUrl.url || (st.playUrl.durl && st.playUrl.durl[0] && st.playUrl.durl[0].url))) ||
        (vd.readyVideoUrl) || '';
      if (rUrl && /^https?:/.test(rUrl)) {
        reportSniffed(rUrl, 'video', isLikelyHlsPath(rUrl), {
          ct: 'video/mp4', dur: st.readyDuration || vd.duration || 0, title: bTitle
        });
      }
      var pui = st.video && st.video.playUrlInfo;
      var puiList = Array.isArray(pui) ? pui : (pui && Array.isArray(pui.durl) ? pui.durl : (pui && pui.url ? [pui] : []));
      for (var pi = 0; pi < puiList.length; pi++) {
        var pe = puiList[pi];
        var pu = pe && (pe.url || (pe.backup_url && pe.backup_url[0]));
        if (pu && /^https?:/.test(pu)) {
          reportSniffed(pu, 'video', isLikelyHlsPath(pu), {
            ct: 'video/mp4', dur: pe.length ? pe.length / 1000 : (vd.duration || 0), title: bTitle
          });
        }
      }
      var stDash = (st.playInfo && st.playInfo.dash) || (st.video && (st.video.dash || (pui && pui.dash)));
      if (stDash && stDash.video && stDash.video.length) probeDashObject(stDash);
    } catch (_) {}
  }

  function probeMetaMedia() {
    var pm = pageMeta();
    var tags = document.querySelectorAll('meta[property="og:video"], meta[property="og:video:url"], meta[property="og:video:secure_url"], meta[name="twitter:player:stream"], meta[property="og:audio"]');
    for (var i = 0; i < tags.length; i++) {
      var u = absUrl(tags[i].getAttribute('content') || '');
      if (u && /^https?:/.test(u)) {
        var isAudio = (tags[i].getAttribute('property') || '') === 'og:audio';
        reportSniffed(u, isAudio ? 'audio' : 'video', isLikelyHlsPath(u), { thumb: pm.thumb, title: pm.title });
      }
    }
    var lds = document.querySelectorAll('script[type="application/ld+json"]');
    for (var j = 0; j < lds.length && j < 12; j++) {
      var data;
      try { data = JSON.parse(lds[j].textContent || ''); } catch (_) { continue; }
      var queue = [data];
      var guard = 0;
      while (queue.length && guard++ < 200) {
        var o = queue.shift();
        if (!o || typeof o !== 'object') continue;
        if (Array.isArray(o)) { for (var a = 0; a < o.length; a++) queue.push(o[a]); continue; }
        if (o['@graph']) queue.push(o['@graph']);
        if (o.video) queue.push(o.video);
        var type = String(o['@type'] || '');
        if (/VideoObject|AudioObject/i.test(type) && typeof o.contentUrl === 'string') {
          var cu = absUrl(o.contentUrl);
          var th = o.thumbnailUrl;
          if (Array.isArray(th)) th = th[0];
          if (th && typeof th === 'object') th = th.url || th.contentUrl || '';
          if (cu && /^https?:/.test(cu)) {
            reportSniffed(cu, /Audio/i.test(type) ? 'audio' : 'video', isLikelyHlsPath(cu), {
              thumb: typeof th === 'string' ? th : pm.thumb,
              title: String(o.name || pm.title || '').slice(0, 160),
              w: Number(o.width) || 0,
              h: Number(o.height) || 0,
              dur: isoDurationSec(o.duration)
            });
          }
        }
      }
    }
  }

  try {
    var origFetch = window.fetch;
    if (typeof origFetch === 'function') {
      window.fetch = function () {
        var args = arguments;
        var reqUrl = (typeof args[0] === 'string') ? args[0] : (args[0] && args[0].url ? args[0].url : '');
        var p = origFetch.apply(this, args);
        if (reqUrl) {
          p.then(function (resp) {
            try {
              var ct = ((resp.headers && resp.headers.get('content-type')) || '').toLowerCase();
              reportByType(resp.url || reqUrl, ct, resp.status);
              if (ct.indexOf('mpegurl') >= 0 || isLikelyHlsPath(reqUrl)) {
                resp.clone().text().then(function (txt) {
                  if (txt && txt.trimStart().startsWith('#EXTM3U')) {
                    reportSniffed(resp.url || reqUrl, 'video', true);
                  }
                }).catch(function () {});
              } else if (isFbGraphqlUrl(resp.url || reqUrl) && (ct.indexOf('json') >= 0 || ct.indexOf('javascript') >= 0 || ct.indexOf('text/') >= 0)) {
                resp.clone().text().then(function (txt) {
                  if (txt && txt.length <= 3200000) scanFbPayloadText(txt, document.title || '');
                }).catch(function () {});
              } else if (isBiliPlayUrl(resp.url || reqUrl) && ct.indexOf('json') >= 0) {
                resp.clone().text().then(function (txt) {
                  if (txt && txt.length <= 2000000) scanBiliPlayUrlJson(txt);
                }).catch(function () {});
              }
            } catch (_) {}
          }).catch(function () {});
        }
        return p;
      };
    }
  } catch (_) {}

  try {
    var origOpen = XMLHttpRequest.prototype.open;
    XMLHttpRequest.prototype.open = function (method, url) {
      this.__yueUrl = typeof url === 'string' ? url : '';
      if (!this.__yueHooked) {
        this.__yueHooked = true;
        this.addEventListener('load', function () {
          try {
            reportByType(this.responseURL || this.__yueUrl, this.getResponseHeader('content-type'), this.status);
          } catch (_) {}
          try {
            if (!this.responseType || this.responseType === 'text') {
              var txt = this.responseText;
              if (txt && txt.length >= 7 && txt.trimStart().startsWith('#EXTM3U')) {
                reportSniffed(this.responseURL || this.__yueUrl, 'video', true);
              } else if (txt && txt.length <= 3200000 && isFbGraphqlUrl(this.responseURL || this.__yueUrl)) {
                scanFbPayloadText(txt, document.title || '');
              } else if (txt && txt.length <= 2000000 && isBiliPlayUrl(this.responseURL || this.__yueUrl)) {
                scanBiliPlayUrlJson(txt);
              }
            }
          } catch (_) {}
        });
      }
      return origOpen.apply(this, arguments);
    };
  } catch (_) {}

  // Hook URL.createObjectURL(Blob) to capture inline #EXTM3U playlists created dynamically in JS.
  try {
    if (window.URL && typeof URL.createObjectURL === 'function') {
      var origCou = URL.createObjectURL;
      URL.createObjectURL = function (b) {
        var u = origCou.apply(this, arguments);
        try {
          if (b instanceof Blob && b.size > 20 && b.size < 4000000 && (!b.type || /mpegurl|text/i.test(b.type)) && b.text) {
            b.slice(0, 7).text().then(function (h) {
              if (h === '#EXTM3U') {
                b.text().then(function (t) {
                  post({ type: 'INLINE_HLS_TEXT', text: t, pageUrl: location.href });
                }).catch(function () {});
              }
            }).catch(function () {});
          }
        } catch (_) {}
        return u;
      };
    }
  } catch (_) {}

  function probeAllDomMedia() {
    var els = deepMediaAll('video, audio, source');
    for (var i = 0; i < els.length; i++) {
      var u = els[i].currentSrc || els[i].src || '';
      if (u && (u.startsWith('http://') || u.startsWith('https://'))) {
        var hint = els[i].tagName === 'AUDIO' ? 'audio' : 'video';
        // A <source> carries no poster or size: read them from its <video>.
        var media = els[i].tagName === 'SOURCE' ? els[i].parentElement : els[i];
        var ex = {};
        if (media && media.tagName === 'VIDEO') {
          ex.thumb = media.getAttribute('poster') || '';
          ex.w = media.videoWidth || 0;
          ex.h = media.videoHeight || 0;
        }
        if (media && isFinite(media.duration) && media.duration > 0) ex.dur = media.duration;
        reportSniffed(u, hint, isLikelyHlsPath(u), ex);
      }
    }
    try { probeMetaMedia(); } catch (_) {}
    try { probeDashPlayinfo(); } catch (_) {}
    try { probePlatformMedia(); } catch (_) {}
    var imgs = document.querySelectorAll('img');
    var imgCount = 0;
    for (var j = 0; j < imgs.length && imgCount < 35; j++) {
      var im = imgs[j];
      var lazy = im.getAttribute('data-original') || im.getAttribute('data-src') || im.getAttribute('data-lazy-src') || '';
      var imgUrl = lazy || im.currentSrc || im.src || '';
      if (im.srcset) {
        var parts = im.srcset.split(',');
        var lastPart = parts[parts.length - 1].trim().split(/\s+/)[0];
        if (lastPart && lastPart.indexOf('http') === 0) imgUrl = lastPart;
      }
      var rect = im.getBoundingClientRect ? im.getBoundingClientRect() : null;
      var bigEnough = (im.naturalWidth >= 240 && im.naturalHeight >= 180) || (rect && rect.width >= 200 && rect.height >= 160);
      if (bigEnough && imgUrl && imgUrl.startsWith('http')) {
        reportSniffed(imgUrl, 'image', false);
        imgCount++;
      }
    }
    try {
      var perf = performance.getEntriesByType('resource');
      for (var k = 0; k < perf.length; k++) {
        var n = perf[k].name || '';
        if (isLikelyResourceMediaPath(n)) {
          reportSniffed(n, '', isLikelyHlsPath(n));
        }
      }
    } catch (_) {}
  }

  // 5. Black-Screen-Proof Zero-Overlay Video PiP Isolation
  // (NEVER injects an opaque black div over document.body which could cover YouTube's stacking context!)
  function setFsPipClean(active, resume) {
    if (!active) {
      fsPipActive = false;
      lastPipTarget = null;
      var oldMarked = document.querySelectorAll('[data-yue-pip-target],[data-yue-pip-chain]');
      for (var i = 0; i < oldMarked.length; i++) {
        oldMarked[i].removeAttribute('data-yue-pip-target');
        oldMarked[i].removeAttribute('data-yue-pip-chain');
      }
      if (pipSheet && document.adoptedStyleSheets) {
        try {
          document.adoptedStyleSheets = document.adoptedStyleSheets.filter(function (s) { return s !== pipSheet; });
        } catch (_) {}
      }
      if (pipStyleEl && pipStyleEl.parentNode) pipStyleEl.parentNode.removeChild(pipStyleEl);
      pipStyleEl = null;
      return;
    }

    var target = (activeMedia && activeMedia.isConnected && activeMedia.tagName === 'VIDEO')
      ? activeMedia
      : null;
    if (!target) {
      var vids = deepMediaAll('video');
      var bestArea = 0;
      for (var vi = 0; vi < vids.length; vi++) {
        var v = vids[vi];
        var rect = v.getBoundingClientRect ? v.getBoundingClientRect() : null;
        var area = rect ? (rect.width * rect.height) : ((v.videoWidth || 0) * (v.videoHeight || 0));
        if (!v.paused && area > 0) { target = v; break; }
        if (area > bestArea) { bestArea = area; target = v; }
      }
    }
    if (!target && isTop) {
      var iframes = document.querySelectorAll('iframe');
      var bestIfArea = 0;
      for (var ii = 0; ii < iframes.length; ii++) {
        var ifr = iframes[ii];
        var r = ifr.getBoundingClientRect ? ifr.getBoundingClientRect() : null;
        var a = r ? (r.width * r.height) : 0;
        if (a > bestIfArea && r.width >= 160 && r.height >= 90) {
          bestIfArea = a;
          target = ifr;
        }
      }
    }
    if (!target) return;
    if (fsPipActive && lastPipTarget === target) {
      if (resume && target.tagName === 'VIDEO' && target.paused && !userPausedExplicitly) {
        try { target.play().catch(function () {}); } catch (_) {}
      }
      return;
    }

    fsPipActive = true;
    lastPipTarget = target;
    target.setAttribute('data-yue-pip-target', '1');
    var cur = target.parentNode || target.host;
    while (cur) {
      if (cur.nodeType === 1 && cur !== document.documentElement && cur !== document.body) {
        cur.setAttribute('data-yue-pip-chain', '1');
      }
      cur = cur.parentNode || cur.host || null;
    }

    var css = 'html,body{background:#000!important;overflow:hidden!important;}'
      + 'ytm-mobile-topbar-renderer,ytm-pivot-bar-renderer,#header-bar,.watch-below-the-player,.ytp-chrome-top,.ytp-chrome-bottom{display:none!important;}'
      + '[data-yue-pip-chain]{transform:none!important;filter:none!important;isolation:auto!important;clip-path:none!important;overflow:visible!important;z-index:2147483647!important;}'
      + '[data-yue-pip-target]{position:fixed!important;inset:0!important;width:100vw!important;height:100vh!important;max-width:100vw!important;max-height:100vh!important;object-fit:contain!important;background:#000!important;z-index:2147483647!important;border:0!important;}';
    var applied = false;
    try {
      if (typeof CSSStyleSheet !== 'undefined' && document.adoptedStyleSheets) {
        if (!pipSheet) pipSheet = new CSSStyleSheet();
        pipSheet.replaceSync(css);
        if (document.adoptedStyleSheets.indexOf(pipSheet) < 0) {
          document.adoptedStyleSheets = document.adoptedStyleSheets.concat([pipSheet]);
        }
        applied = true;
      }
    } catch (_) {}
    if (!applied && !pipStyleEl) {
      pipStyleEl = document.createElement('style');
      pipStyleEl.textContent = css;
      (document.head || document.documentElement).appendChild(pipStyleEl);
    }
    if (resume && target.tagName === 'VIDEO' && target.paused && !userPausedExplicitly) {
      try { target.play().catch(function () {}); } catch (_) {}
    }
  }

  // 5b. Fullscreen / inline video discovery across Shadow DOM and same-origin iframes (fixes vkvideo.ru & custom players).
  function deepQueryAllVideos(root, depth, out) {
    if (!out) out = [];
    if (!root || (depth || 0) > 6 || out.length > 64) return out;
    try {
      if (root.tagName === 'VIDEO') out.push(root);
      if (root.querySelectorAll) {
        var vs = root.querySelectorAll('video');
        for (var i = 0; i < vs.length; i++) out.push(vs[i]);
        var all = root.querySelectorAll('*');
        var lim = Math.min(all.length, 400);
        for (var j = 0; j < lim; j++) {
          var el = all[j];
          if (el.shadowRoot) deepQueryAllVideos(el.shadowRoot, (depth || 0) + 1, out);
          if (el.tagName === 'IFRAME') {
            try {
              if (el.contentDocument) deepQueryAllVideos(el.contentDocument, (depth || 0) + 1, out);
            } catch (_) {}
          }
        }
      }
    } catch (_) {}
    return out;
  }

  function scoreVideoCandidate(v) {
    if (!v) return -1;
    var b = v.getBoundingClientRect ? v.getBoundingClientRect() : { width: 0, height: 0 };
    if (b.width < 4 && b.height < 4 && v.paused && (v.currentTime || 0) === 0) return -1;
    var area = Math.max(1, b.width * b.height) + ((v.videoWidth || 0) * (v.videoHeight || 0) * 0.01);
    if (!v.paused && !v.ended) area *= 8;
    else if ((v.currentTime || 0) > 0 || v.readyState >= 2) area *= 2;
    if (!v.muted && (v.volume || 0) > 0) area *= 1.5;
    if (isFinite(v.duration) && v.duration > 0) area *= 1.2;
    return area;
  }

  function fullscreenVideo() {
    var fe = document.fullscreenElement || document.webkitFullscreenElement;
    var vids = [];
    if (fe) {
      if (fe.tagName === 'VIDEO') return fe;
      deepQueryAllVideos(fe, 0, vids);
    }
    if (!vids.length) return null;
    var best = null;
    var bestScore = -1;
    for (var i = 0; i < vids.length; i++) {
      var sc = scoreVideoCandidate(vids[i]);
      if (sc > bestScore) { bestScore = sc; best = vids[i]; }
    }
    return best;
  }

  // Cross-platform now-playing snapshot (used by MediaSnifferSheet & live seek start).
  window.__yueNowPlaying = function () {
    var v = fullscreenVideo() || findTargetMedia();
    if (!v || v.tagName !== 'VIDEO') return JSON.stringify({ src: '', cur: 0, dur: 0, w: 0, h: 0, href: location.href });
    return JSON.stringify({
      src: v.currentSrc || v.src || '',
      cur: isFinite(v.currentTime) ? Math.round(v.currentTime * 1000) : 0,
      dur: isFinite(v.duration) && v.duration > 0 ? Math.round(v.duration * 1000) : 0,
      w: v.videoWidth || 0,
      h: v.videoHeight || 0,
      href: location.href
    });
  };

  window.__yueSeekSnapshot = function () {
    var v = fullscreenVideo() || findTargetMedia();
    if (!v || !isFinite(v.currentTime)) return '';
    var d = (isFinite(v.duration) && v.duration > 0) ? Math.round(v.duration * 1000) : 0;
    var bufEnd = 0;
    try {
      if (v.buffered && v.buffered.length > 0) {
        for (var i = 0; i < v.buffered.length; i++) {
          if (v.buffered.start(i) <= v.currentTime + 0.5) {
            bufEnd = Math.max(bufEnd, Math.round(v.buffered.end(i) * 1000));
          }
        }
      }
    } catch (_) {}
    var bfg = (!v.paused && !v.ended && v.readyState < 3) ? 1 : 0;
    var r = (isFinite(v.playbackRate) && v.playbackRate > 0) ? v.playbackRate : 1;
    return Math.round(v.currentTime * 1000) + ',' + d + ',' + bufEnd + ',' + bfg + ',' + (v.muted ? 1 : 0) + ',' + (v.loop ? 1 : 0) + ',' + r;
  };

  var fsMetaWaitEl = null;
  function reportFullscreenVideo() {
    var v = fullscreenVideo();
    if (!v) return;
    if (v.videoWidth > 0 && v.videoHeight > 0) {
      post({ type: 'FS_VIDEO', w: v.videoWidth, h: v.videoHeight });
      return;
    }
    if (fsMetaWaitEl === v) return;
    fsMetaWaitEl = v;
    var onMeta = function () {
      v.removeEventListener('loadedmetadata', onMeta);
      if (fsMetaWaitEl === v) fsMetaWaitEl = null;
      if (fullscreenVideo() === v) reportFullscreenVideo();
    };
    v.addEventListener('loadedmetadata', onMeta);
  }

  // Fill / aspect modes: save the page's exact inline values before modifying anything, and size
  // using explicit viewport px/vw/vh so players with collapsed aspect wrappers (like m.youtube.com)
  // never turn black.
  var FIT_PROPS = ['object-fit', 'width', 'height', 'max-width', 'max-height', 'left', 'top', 'right', 'bottom', 'transform', 'position', 'margin', 'aspect-ratio', 'z-index'];
  var fitEl = null;
  var fitSaved = null;
  var fitCurrentMode = 0;
  function clearFill() {
    fitCurrentMode = 0;
    if (!fitEl) return;
    try {
      for (var i = 0; i < FIT_PROPS.length; i++) {
        var prop = FIT_PROPS[i];
        var prev = fitSaved && fitSaved[prop];
        if (prev && prev[0]) fitEl.style.setProperty(prop, prev[0], prev[1]);
        else fitEl.style.removeProperty(prop);
      }
    } catch (_) {}
    fitEl = null;
    fitSaved = null;
  }
  function saveFitTarget(v) {
    if (fitEl !== v) {
      clearFill();
      fitSaved = {};
      for (var i = 0; i < FIT_PROPS.length; i++) {
        var prop = FIT_PROPS[i];
        fitSaved[prop] = [v.style.getPropertyValue(prop), v.style.getPropertyPriority(prop)];
      }
      fitEl = v;
    }
  }
  function setFill(on) {
    applyFitMode(on ? 1 : 0);
  }

  var cueSafeEl = null;
  function setCueSafe(on) {
    if (!on) {
      if (cueSafeEl && cueSafeEl.parentNode) cueSafeEl.parentNode.removeChild(cueSafeEl);
      cueSafeEl = null;
      return;
    }
    if (!cueSafeEl) {
      cueSafeEl = document.createElement('style');
      cueSafeEl.id = '__yueCueSafe';
      cueSafeEl.textContent =
        'video::cue{line:-3 !important;}' +
        '.ytp-caption-window-container,.vjs-text-track-display,.jw-captions{bottom:12% !important;}';
      (document.head || document.documentElement).appendChild(cueSafeEl);
    }
  }

  var holdEl = null;
  var holdPrevRate = 1;
  var preferredRate = 1;
  var preferredRateHref = location.href;
  function isShortsPath() {
    try { return /\/shorts(\/|$|\?)/i.test(location.pathname || ''); } catch (_) { return false; }
  }
  function setHoldFast(on) {
    if (on) {
      if (isShortsPath()) return;
      var v = fullscreenVideo();
      if (!v || holdEl) return;
      holdEl = v;
      holdPrevRate = v.playbackRate || 1;
      try { v.playbackRate = 2; } catch (_) {}
    } else if (holdEl) {
      try { holdEl.playbackRate = holdPrevRate; } catch (_) {}
      holdEl = null;
    }
  }
  function resetHoldAndCheckSpa() {
    if (holdEl) setHoldFast(false);
    if (location.href !== preferredRateHref) {
      preferredRateHref = location.href;
      window.__yueManualAudio = false;
      if (window.__yueRememberSpeed && isFinite(window.__yueSavedSpeed) && window.__yueSavedSpeed >= 0.25) {
        preferredRate = window.__yueSavedSpeed;
      } else {
        preferredRate = 1;
      }
    }
  }
  window.addEventListener('touchend', function () { if (holdEl) setHoldFast(false); }, { passive: true, capture: true });
  window.addEventListener('touchcancel', function () { if (holdEl) setHoldFast(false); }, { passive: true, capture: true });
  window.addEventListener('visibilitychange', function () { if (document.hidden && holdEl) setHoldFast(false); }, true);
  document.addEventListener('loadstart', resetHoldAndCheckSpa, true);
  document.addEventListener('emptied', function () { if (holdEl) setHoldFast(false); }, true);

  var fsUiStyleEl = null;
  var fsUiHideWanted = false;
  function applyFsUiStyle(on) {
    try {
      var inFs = !!(document.fullscreenElement || document.webkitFullscreenElement);
      var shouldHide = !!(on && inFs);
      if (shouldHide) {
        if (!fsUiStyleEl) {
          fsUiStyleEl = document.createElement('style');
          fsUiStyleEl.id = '__yue_fs_ui_hide';
          fsUiStyleEl.textContent =
            'ytm-player-controls,.player-controls-content,.player-controls-background,'
            + '.player-controls-top,.player-controls-bottom,.player-controls-middle,'
            + '.fullscreen-recommendations-wrapper,ytm-fullscreen-recommendations-renderer,'
            + 'ytm-endscreen-renderer,.ytp-chrome-top,.ytp-chrome-bottom,.ytp-gradient-top,'
            + '.ytp-gradient-bottom,.ytp-pause-overlay,.ytp-ce-element,.ytp-endscreen-content,'
            + '.ytp-bezel,.bpx-player-control-wrap,.bpx-player-control-bottom,.squirtle-video-controls,.bpx-player-top-wrap,.mplayer-controls-wrapper,'
            + '.videoplayer_controls,.videoplayer_title,.vjs-control-bar,.vjs-big-play-button,'
            + '.plyr__controls,.jw-controls,.jw-controlbar,.art-bottom,.art-control,'
            + '.dplayer-controller,.dplayer-controller-mask{opacity:0!important;pointer-events:none!important;visibility:hidden!important;}'
            + '.ytp-caption-window-container,.ytm-caption-window-container{bottom:94px!important;top:auto!important;left:0!important;right:0!important;width:100%!important;display:flex!important;justify-content:center!important;pointer-events:none!important;}'
            + '.ytp-caption-window-container .caption-window,.ytm-caption-window-container .caption-window{position:relative!important;top:auto!important;bottom:auto!important;left:auto!important;right:auto!important;transform:none!important;margin:0 auto!important;max-width:78vw!important;width:auto!important;text-align:center!important;pointer-events:none!important;}'
            + 'video::-webkit-media-controls{display:none!important;opacity:0!important;}';
          (document.head || document.documentElement).appendChild(fsUiStyleEl);
        }
        if (!ccStyleEl) applyCaptionStyle(ccSavedSizeIdx, ccSavedBgOn);
        var fv = fullscreenVideo();
        if (fv && fv.hasAttribute && fv.hasAttribute('controls')) {
          fv.setAttribute('data-yue-had-controls', '1');
          fv.removeAttribute('controls');
        }
      } else {
        if (fsUiStyleEl && fsUiStyleEl.parentNode) fsUiStyleEl.parentNode.removeChild(fsUiStyleEl);
        fsUiStyleEl = null;
        var saved = document.querySelectorAll('video[data-yue-had-controls="1"]');
        for (var i = 0; i < saved.length; i++) {
          saved[i].setAttribute('controls', '');
          saved[i].removeAttribute('data-yue-had-controls');
        }
      }
    } catch (_) {}
  }

  function toggleCaptions() {
    try {
      var btn = document.querySelector(
        '.ytp-subtitles-button,ytm-closed-captioning-button button,button.player-captions-button,.icon-subtitles,'
        + 'button[aria-label*="subtitles" i],button[aria-label*="captions" i],'
        + 'button[aria-label*="phụ đề" i],.vjs-captions-button,.plyr__control[data-plyr="captions"]'
      );
      if (btn && typeof btn.click === 'function') {
        btn.click();
        return;
      }
      var v = fullscreenVideo() || findTargetMedia();
      if (v && v.textTracks && v.textTracks.length) {
        var anyShowing = false;
        for (var i = 0; i < v.textTracks.length; i++) {
          if (v.textTracks[i].mode === 'showing') anyShowing = true;
        }
        for (var j = 0; j < v.textTracks.length; j++) {
          v.textTracks[j].mode = anyShowing ? 'hidden' : 'showing';
        }
      }
    } catch (_) {}
  }

  var onFsChange = function () {
    if (!(document.fullscreenElement || document.webkitFullscreenElement)) {
      clearFill();
      setCueSafe(false);
      setHoldFast(false);
      applyFsUiStyle(false);
      fsUiHideWanted = false;
      return;
    }
    if (fsUiHideWanted) applyFsUiStyle(true);
    setTimeout(reportFullscreenVideo, 0);
  };
  document.addEventListener('fullscreenchange', onFsChange, true);
  document.addEventListener('webkitfullscreenchange', onFsChange, true);
  // Next video in a playlist while still fullscreen: report the new shape and keep user speed.
  document.addEventListener('loadedmetadata', function (ev) {
    var t = ev && ev.target;
    if (t && t.tagName === 'VIDEO' && fullscreenVideo() === t) {
      if (preferredRate !== 1) {
        try { t.playbackRate = preferredRate; } catch (_) {}
      }
      reportFullscreenVideo();
    }
  }, true);

  // 6. Control API invoked exclusively from Kotlin via evaluateJavascript
  function findTargetMedia() {
    if (activeMedia && activeMedia.isConnected && !activeMedia.paused && !activeMedia.ended) return activeMedia;
    var best = null;
    var bestScore = -1;
    var vids = deepQueryAllVideos(document, 0, []);
    for (var i = 0; i < vids.length; i++) {
      var sc = scoreVideoCandidate(vids[i]);
      if (sc > bestScore) { bestScore = sc; best = vids[i]; }
    }
    if (best) return best;
    if (activeMedia && activeMedia.isConnected) return activeMedia;
    return document.querySelector('audio') || null;
  }

  var ccStyleEl = null;
  var ccSavedSizeIdx = 1;
  var ccSavedBgOn = true;
  function applyCaptionStyle(sizeIdx, bgOn) {
    try {
      ccSavedSizeIdx = Math.max(0, Math.min(3, Number(sizeIdx) || 1));
      ccSavedBgOn = bgOn !== false;
      var sizes = ['11.5px', '13.5px', '16.5px', '20px'];
      var sz = sizes[ccSavedSizeIdx];
      var bgCss = ccSavedBgOn ? 'rgba(10,12,16,0.68)' : 'transparent';
      if (!ccStyleEl) {
        ccStyleEl = document.createElement('style');
        ccStyleEl.id = '__yue_cc_style';
        (document.head || document.documentElement).appendChild(ccStyleEl);
      }
      ccStyleEl.textContent =
        '::cue,.ytp-caption-segment,.captions-text,.caption-visual-line,.ytm-caption-window-container span{'
        + 'font-size:' + sz + '!important;line-height:1.32!important;background-color:' + bgCss + '!important;'
        + 'border-radius:4px!important;padding:1px 6px!important;'
        + 'text-shadow:0 1px 3px rgba(0,0,0,0.92)!important;}';
    } catch (_) {}
  }

  function formatYtQuality(q) {
    var map = {
      highres: '8K (4320p)', hd4320: '8K (4320p)', hd2880: '5K (2880p)',
      hd2160: '4K (2160p)', hd1440: '2K (1440p)', hd1080: '1080p',
      hd720: '720p', large: '480p', medium: '360p', small: '240p', tiny: '144p', auto: 'Auto'
    };
    return map[q] || q;
  }

  function probePlayerMeta() {
    try {
      var qualities = [];
      var activeQuality = '';
      var qualitySource = '';
      var v = fullscreenVideo() || findTargetMedia();
      var mp = document.getElementById('movie_player') || document.querySelector('.html5-video-player');
      function heightToYtId(h) {
        if (h >= 4320) return 'highres';
        if (h >= 2880) return 'hd2880';
        if (h >= 2160) return 'hd2160';
        if (h >= 1440) return 'hd1440';
        if (h >= 1080) return 'hd1080';
        if (h >= 720) return 'hd720';
        if (h >= 480) return 'large';
        if (h >= 360) return 'medium';
        if (h >= 240) return 'small';
        return 'tiny';
      }
      var liveH = (v && v.videoHeight) ? v.videoHeight : 0;
      if (mp && typeof mp.getAvailableQualityLevels === 'function') {
        var lvls = mp.getAvailableQualityLevels() || [];
        if (lvls.length) {
          qualitySource = 'youtube';
          activeQuality = (typeof mp.getPlaybackQuality === 'function') ? String(mp.getPlaybackQuality() || '') : '';
          if (!activeQuality || activeQuality === 'unknown') activeQuality = liveH > 0 ? heightToYtId(liveH) : '';
          for (var qi = 0; qi < lvls.length; qi++) {
            var qid = String(lvls[qi]);
            qualities.push({ id: qid, label: formatYtQuality(qid), active: qid === activeQuality });
          }
        }
      }
      var pr = null;
      try {
        if (mp && typeof mp.getPlayerResponse === 'function') pr = mp.getPlayerResponse();
        if (!pr || !pr.streamingData) pr = window.ytInitialPlayerResponse || null;
      } catch (_) {}
      // Fallback when m.youtube.com returns empty getAvailableQualityLevels(): read heights from playerResponse.
      if (!qualities.length && pr && pr.streamingData) {
        var seenH = Object.create(null);
        var lists = [pr.streamingData.adaptiveFormats || [], pr.streamingData.formats || []];
        for (var li = 0; li < lists.length; li++) {
          for (var fi = 0; fi < lists[li].length; fi++) {
            var fm = lists[li][fi];
            if (!fm || !(fm.height > 0)) continue;
            var mime = String(fm.mimeType || '').toLowerCase();
            if (mime && mime.indexOf('video/') !== 0) continue;
            seenH[fm.height] = 1;
          }
        }
        var heights = Object.keys(seenH).map(Number).sort(function (a, b) { return b - a; });
        if (heights.length) {
          qualitySource = 'youtube';
          activeQuality = liveH > 0 ? heightToYtId(liveH) : heightToYtId(heights[0]);
          for (var hi2 = 0; hi2 < heights.length; hi2++) {
            var qid2 = heightToYtId(heights[hi2]);
            var dup = false;
            for (var di = 0; di < qualities.length; di++) { if (qualities[di].id === qid2) dup = true; }
            if (!dup) qualities.push({ id: qid2, label: formatYtQuality(qid2), active: qid2 === activeQuality });
          }
          qualities.push({ id: 'auto', label: 'Auto', active: false });
        }
      }
      var chapters = [];
      var init = window.ytInitialData;
      if (init && Array.isArray(init.engagementPanels)) {
        for (var pi = 0; pi < init.engagementPanels.length; pi++) {
          var panel = init.engagementPanels[pi] && init.engagementPanels[pi].engagementPanelSectionListRenderer;
          var mlr = panel && panel.content && panel.content.macroMarkersListRenderer;
          if (!mlr || !Array.isArray(mlr.contents)) continue;
          for (var ci = 0; ci < mlr.contents.length && chapters.length < 24; ci++) {
            var item = mlr.contents[ci] && mlr.contents[ci].macroMarkersListItemRenderer;
            if (!item) continue;
            var t = (item.title && (item.title.simpleText || (item.title.runs && item.title.runs[0] && item.title.runs[0].text))) || '';
            var sec = item.onTap && item.onTap.watchEndpoint && Number(item.onTap.watchEndpoint.startTimeSeconds);
            if (t && isFinite(sec) && sec >= 0) chapters.push({ title: String(t), startSec: Math.floor(sec) });
          }
        }
      }
      var captions = [];
      var ccOn = false;
      if (v && v.textTracks && v.textTracks.length) {
        for (var ti = 0; ti < v.textTracks.length; ti++) {
          var tr = v.textTracks[ti];
          if (tr.kind === 'metadata') continue;
          var on = tr.mode === 'showing';
          if (on) ccOn = true;
          captions.push({ index: ti, label: String(tr.label || tr.language || ('CC ' + (ti + 1))), lang: String(tr.language || ''), active: on });
        }
      }
      if (!ccOn) {
        var ccBtnEl = document.querySelector('.ytp-subtitles-button,ytm-closed-captioning-button button');
        if (ccBtnEl && ccBtnEl.getAttribute('aria-pressed') === 'true') ccOn = true;
      }
      var audioTracks = [];
      try {
        if (mp && typeof mp.getAvailableAudioTracks === 'function') {
          var ats = mp.getAvailableAudioTracks() || [];
          var curAt = (typeof mp.getAudioTrack === 'function') ? mp.getAudioTrack() : null;
          var curAtInfo = (curAt && typeof curAt.getLanguageInfo === 'function') ? curAt.getLanguageInfo() : null;
          var curAtId = (curAtInfo && curAtInfo.id) || (curAt && curAt.id) || '';
          if (ats.length > 1) {
            for (var ai = 0; ai < ats.length && ai < 24; ai++) {
              var trA = ats[ai];
              var infoA = (trA && typeof trA.getLanguageInfo === 'function') ? (trA.getLanguageInfo() || {}) : {};
              var aid = String(infoA.id || trA.id || ai);
              var aname = String(infoA.name || trA.displayName || trA.label || aid);
              var isOrig = !!(trA.isDefault || trA.is_original || /original|gốc|native/i.test(aname));
              var isDub = !!(trA.isAutoDubbed || /auto.?dub|lồng tiếng tự động|dubbed/i.test(aname));
              var act = (curAt && trA === curAt) || (curAtId && aid === String(curAtId));
              audioTracks.push({ id: aid, label: aname, isOriginal: isOrig, isAutoDubbed: isDub, active: !!act });
            }
          }
        }
        if (audioTracks.length < 2 && pr && pr.streamingData && Array.isArray(pr.streamingData.adaptiveFormats)) {
          var seenA = Object.create(null);
          var afs = pr.streamingData.adaptiveFormats;
          for (var ai2 = 0; ai2 < afs.length; ai2++) {
            var at = afs[ai2] && afs[ai2].audioTrack;
            if (!at || !at.id || seenA[at.id]) continue;
            seenA[at.id] = 1;
            var lblA = String(at.displayName || at.id);
            audioTracks.push({
              id: String(at.id),
              label: lblA,
              isOriginal: !!(at.audioIsDefault || /original|gốc|native/i.test(lblA)),
              isAutoDubbed: /auto.?dub|lồng tiếng tự động|dubbed/i.test(lblA),
              active: !!at.audioIsDefault
            });
          }
          if (audioTracks.length < 2) audioTracks = [];
        }
        if (audioTracks.length < 2 && v && v.audioTracks && v.audioTracks.length > 1) {
          for (var hi = 0; hi < v.audioTracks.length && hi < 16; hi++) {
            var htr = v.audioTracks[hi];
            audioTracks.push({
              id: String(htr.id || hi),
              label: String(htr.label || htr.language || ('Track ' + (hi + 1))),
              isOriginal: hi === 0,
              isAutoDubbed: false,
              active: !!htr.enabled
            });
          }
        }
      } catch (_) {}
      var hasPrev = !!document.querySelector('.ytp-prev-button:not([aria-disabled="true"]),[data-action="prev"],.prev-btn,.btn-prev');
      var hasNext = !!document.querySelector('.ytp-next-button:not([aria-disabled="true"]),[data-action="next"],.next-btn,.btn-next');
      post({
        type: 'PLAYER_META',
        qualities: qualities,
        activeQuality: activeQuality,
        qualitySource: qualitySource,
        chapters: chapters,
        captions: captions,
        audioTracks: audioTracks,
        ccOn: ccOn,
        hasPrev: hasPrev,
        hasNext: hasNext
      });
    } catch (_) {}
  }

  function setQuality(qid) {
    try {
      if (window.__yueHd && typeof window.__yueHd.markManual === 'function') window.__yueHd.markManual();
      var hMap = { highres: 4320, hd4320: 4320, hd2880: 2880, hd2160: 2160, hd1440: 1440, hd1080: 1080, hd720: 720, large: 480, medium: 360, small: 240, tiny: 144 };
      var targetH = hMap[qid] || 0;
      if (targetH > 0) {
        try {
          var n = Date.now();
          localStorage.setItem('yt-player-quality', JSON.stringify({
            data: JSON.stringify({ quality: targetH, previousQuality: targetH }),
            expiration: n + 31536000000, creation: n
          }));
        } catch (_) {}
      }
      var mp = document.getElementById('movie_player') || document.querySelector('.html5-video-player');
      if (mp && typeof mp.setPlaybackQualityRange === 'function') {
        if (qid === 'auto') {
          mp.setPlaybackQualityRange('tiny', 'highres');
        } else {
          mp.setPlaybackQualityRange(qid, qid);
          if (typeof mp.setPlaybackQuality === 'function') mp.setPlaybackQuality(qid);
        }
        setTimeout(probePlayerMeta, 250);
        return;
      }
      var items = document.querySelectorAll('.bpx-player-ctrl-setting-menu-item,.quality-option,.menu-item');
      for (var i = 0; i < items.length; i++) {
        if (String(items[i].textContent || '').toUpperCase().indexOf(String(qid).toUpperCase()) >= 0) {
          items[i].click();
          return;
        }
      }
    } catch (_) {}
  }

  function captureVideoFrame() {
    try {
      var v = fullscreenVideo() || findTargetMedia();
      if (!v || !v.videoWidth || !v.videoHeight) { post({ type: 'FRAME_CAPTURED', img: '' }); return; }
      var c = document.createElement('canvas');
      var scale = Math.min(1, 1920 / Math.max(v.videoWidth, v.videoHeight));
      c.width = Math.max(1, Math.round(v.videoWidth * scale));
      c.height = Math.max(1, Math.round(v.videoHeight * scale));
      var ctx = c.getContext('2d');
      ctx.drawImage(v, 0, 0, c.width, c.height);
      post({ type: 'FRAME_CAPTURED', img: c.toDataURL('image/jpeg', 0.92) });
    } catch (_) {
      post({ type: 'FRAME_CAPTURED', img: '' });
    }
  }

  function applyFitMode(mode) {
    var m = Number(mode) || 0;
    var v = fullscreenVideo() || findTargetMedia();
    if (!v || m === 0) { clearFill(); return; }
    saveFitTarget(v);
    fitCurrentMode = m;
    v.style.setProperty('position', 'fixed', 'important');
    v.style.setProperty('max-width', 'none', 'important');
    v.style.setProperty('max-height', 'none', 'important');
    v.style.setProperty('margin', '0', 'important');
    v.style.setProperty('right', 'auto', 'important');
    v.style.setProperty('bottom', 'auto', 'important');
    v.style.setProperty('aspect-ratio', 'auto', 'important');
    v.style.setProperty('z-index', '1', 'important');
    if (m === 1 || m === 2) {
      v.style.setProperty('object-fit', m === 1 ? 'cover' : 'fill', 'important');
      v.style.setProperty('left', '0', 'important');
      v.style.setProperty('top', '0', 'important');
      v.style.setProperty('width', '100vw', 'important');
      v.style.setProperty('height', '100vh', 'important');
      v.style.setProperty('transform', 'none', 'important');
      return;
    }
    var vw = window.innerWidth || document.documentElement.clientWidth || 1280;
    var vh = window.innerHeight || document.documentElement.clientHeight || 720;
    var targetAr = m === 3 ? (16 / 9) : (m === 4 ? (4 / 3) : (21 / 9));
    var boxW = vw;
    var boxH = Math.round(vw / targetAr);
    if (boxH > vh) { boxH = vh; boxW = Math.round(vh * targetAr); }
    v.style.setProperty('object-fit', 'fill', 'important');
    v.style.setProperty('left', '50%', 'important');
    v.style.setProperty('top', '50%', 'important');
    v.style.setProperty('width', boxW + 'px', 'important');
    v.style.setProperty('height', boxH + 'px', 'important');
    v.style.setProperty('transform', 'translate(-50%, -50%)', 'important');
  }
  window.addEventListener('resize', function () {
    if (fitCurrentMode > 0) applyFitMode(fitCurrentMode);
  }, { passive: true });

  function probeYouTubeMeta() {
    try {
      var pr = window.ytInitialPlayerResponse || null;
      var mp = document.getElementById('movie_player');
      if (mp && typeof mp.getPlayerResponse === 'function') {
        var livePr = mp.getPlayerResponse();
        if (livePr && livePr.storyboards) pr = livePr;
      }
      var sb = '';
      if (pr && pr.storyboards && pr.storyboards.playerStoryboardSpecRenderer) {
        sb = String(pr.storyboards.playerStoryboardSpecRenderer.spec || '');
      }
      var hm = [];
      var init = window.ytInitialData;
      var str = '';
      if (init && init.frameworkUpdates) {
        try { str = JSON.stringify(init.frameworkUpdates); } catch (_) {}
      }
      if (str && str.indexOf('heatMarkers') >= 0) {
        var rx = /"intensityScoreNormalized"\s*:\s*([0-9.]+)/g;
        var m;
        while ((m = rx.exec(str)) !== null && hm.length < 120) {
          var val = Number(m[1]);
          if (isFinite(val)) hm.push(Math.max(0, Math.min(1, val)));
        }
      }
      if (sb || hm.length >= 10) {
        post({ type: 'YT_META', sb: sb, hm: hm });
      }
    } catch (_) {}
  }

  function asBool(v) {
    return v === true || v === 'true' || v === 1;
  }

  var previewCanvas = null;
  var lastPreviewAt = 0;
  function captureSeekPreview(v, immediate) {
    if (!v || v.tagName !== 'VIDEO' || !(v.videoWidth > 0 && v.videoHeight > 0)) return;
    var sendFrame = function () {
      var now = Date.now();
      if (!immediate && (now - lastPreviewAt) < 85) return;
      lastPreviewAt = now;
      try {
        if (!previewCanvas) previewCanvas = document.createElement('canvas');
        var w = 240;
        var h = Math.max(72, Math.round((v.videoHeight / v.videoWidth) * w));
        if (previewCanvas.width !== w || previewCanvas.height !== h) {
          previewCanvas.width = w;
          previewCanvas.height = h;
        }
        var ctx = previewCanvas.getContext('2d');
        if (!ctx) return;
        ctx.drawImage(v, 0, 0, w, h);
        var url = previewCanvas.toDataURL('image/jpeg', 0.72);
        if (url && url.length > 64) post({ type: 'FS_PREVIEW', img: url });
      } catch (_) {}
    };
    if (immediate) {
      sendFrame();
      return;
    }
    var onSeeked = function () {
      v.removeEventListener('seeked', onSeeked);
      sendFrame();
    };
    v.addEventListener('seeked', onSeeked);
    setTimeout(sendFrame, 85);
  }

  window.__yueControl = function (cmd, arg, fromFwd) {
    // Forward recursively to child iframes (supports nested vkvideo.ru / video_ext.php embeds).
    if (window.frames && window.frames.length) {
      for (var f = 0; f < window.frames.length; f++) {
        try { window.frames[f].postMessage({ __yueFwd: 1, cmd: cmd, arg: arg }, '*'); } catch (_) {}
      }
    }
    var el = findTargetMedia();
    switch (cmd) {
      case 'SET_BG': bgEnabled = asBool(arg); break;
      case 'ENTER_FG':
        inBackground = false;
        pipGuard = false;
        break;
      case 'SET_PIP_GUARD':
        pipGuard = asBool(arg);
        break;
      case 'ENTER_BG_WINDOW':
        inBackground = true;
        armBgGuardAndResume();
        break;
      case 'PLAY':
        userPausedExplicitly = false;
        if (el) { try { el.play().catch(function () {}); } catch (_) {} }
        break;
      case 'PAUSE':
        userPausedExplicitly = true;
        if (arg === 'stop') stopSuppressUntil = Date.now() + 1200;
        if (el) { try { origMediaPause.call(el); } catch (_) {} }
        break;
      case 'TOGGLE':
        if (el) {
          if (el.paused) {
            userPausedExplicitly = false;
            try { el.play().catch(function () {}); } catch (_) {}
          } else {
            userPausedExplicitly = true;
            try { origMediaPause.call(el); } catch (_) {}
          }
        }
        break;
      case 'SEEK_BY':
        var seekEl = fullscreenVideo() || el;
        // Only seek elements owned by this document so same-origin iframes (reached via __yueFwd) never double-seek.
        if (seekEl && seekEl.ownerDocument === document && isFinite(seekEl.currentTime)) {
          var nextT = Math.max(0, seekEl.currentTime + (Number(arg) || 0));
          if (isFinite(seekEl.duration) && seekEl.duration > 0) nextT = Math.min(Math.max(0, seekEl.duration - 0.3), nextT);
          seekEl.currentTime = nextT;
        }
        break;
      case 'SEEK_TO':
        var seekToEl = fullscreenVideo() || el;
        if (seekToEl && seekToEl.ownerDocument === document && isFinite(seekToEl.currentTime)) {
          var targetT = Math.max(0, Number(arg) || 0);
          if (isFinite(seekToEl.duration) && seekToEl.duration > 0) targetT = Math.min(Math.max(0, seekToEl.duration - 0.3), targetT);
          seekToEl.currentTime = targetT;
          captureSeekPreview(seekToEl, false);
        }
        break;
      case 'SEEK_PREVIEW':
        var pvEl = fullscreenVideo() || el;
        if (pvEl) captureSeekPreview(pvEl, true);
        break;
      case 'NEXT':
        var nextBtn = document.querySelector('.ytp-next-button, button[aria-label*="Next"], button[aria-label*="Tiếp"], button[aria-label*="Sau"], button[title*="Next"], button[title*="Tiếp"], [data-action="next"], .next-btn, .btn-next');
        if (nextBtn) nextBtn.click();
        break;
      case 'PREV':
        var prevBtn = document.querySelector('.ytp-prev-button, button[aria-label*="Previous"], button[aria-label*="Trước"], button[title*="Prev"], button[title*="Trước"], [data-action="prev"], .prev-btn, .btn-prev');
        if (prevBtn) prevBtn.click();
        break;
      case 'PROBE_MEDIA':
        probeAllDomMedia();
        break;
      case 'RESET_SNIFF_CACHE':
        seenMediaUrls = Object.create(null);
        break;
      case 'FS_PIP':
        setFsPipClean(!!(arg && arg.active), !!(arg && arg.resume));
        break;
      case 'FS_INFO':
        reportFullscreenVideo();
        break;
      case 'SET_RATE':
        var rv = fullscreenVideo() || el;
        var rate = Number(arg);
        if (rv && isFinite(rate) && rate >= 0.25 && rate <= 4) {
          preferredRate = rate;
          try { rv.playbackRate = rate; } catch (_) {}
          if (holdEl === rv) holdPrevRate = rate;
        }
        break;
      case 'HOLD_RATE':
        setHoldFast(asBool(arg));
        break;
      case 'SET_FIT':
        setCueSafe(asBool(arg));
        break;
      case 'FIT_MODE':
        applyFitMode(Number(arg) || 0);
        break;
      case 'PROBE_YT_META':
        probeYouTubeMeta();
        break;
      case 'FS_UI_HIDE':
        fsUiHideWanted = asBool(arg);
        applyFsUiStyle(fsUiHideWanted);
        break;
      case 'TOGGLE_CC':
        toggleCaptions();
        break;
      case 'SET_CC_TRACK':
        var vt = fullscreenVideo() || el;
        var ti = Number(arg);
        if (vt && vt.textTracks) {
          for (var k = 0; k < vt.textTracks.length; k++) {
            vt.textTracks[k].mode = (k === ti) ? 'showing' : 'hidden';
          }
        }
        setTimeout(probePlayerMeta, 120);
        break;
      case 'SET_CC_STYLE':
        if (arg && typeof arg === 'object') applyCaptionStyle(arg.size, !!arg.bg);
        break;
      case 'GET_PLAYER_META':
        probePlayerMeta();
        break;
      case 'SET_QUALITY':
        setQuality(String(arg || ''));
        break;
      case 'SET_AUDIO_TRACK':
        try {
          window.__yueManualAudio = true;
          var targetAid = String(arg || '');
          var amp = document.getElementById('movie_player') || document.querySelector('.html5-video-player');
          if (amp && typeof amp.getAvailableAudioTracks === 'function' && typeof amp.setAudioTrack === 'function') {
            var listA = amp.getAvailableAudioTracks() || [];
            for (var li = 0; li < listA.length; li++) {
              var cand = listA[li];
              var ci = (cand && typeof cand.getLanguageInfo === 'function') ? (cand.getLanguageInfo() || {}) : {};
              var cid = String(ci.id || cand.id || li);
              if (cid === targetAid) {
                amp.setAudioTrack(cand);
                break;
              }
            }
          } else {
            var av = fullscreenVideo() || el;
            if (av && av.audioTracks && av.audioTracks.length) {
              for (var vi = 0; vi < av.audioTracks.length; vi++) {
                var vat = av.audioTracks[vi];
                vat.enabled = (String(vat.id || vi) === targetAid);
              }
            }
          }
          setTimeout(probePlayerMeta, 250);
        } catch (_) {}
        break;
      case 'SET_LOOP':
        var le = fullscreenVideo() || el;
        if (le) { le.loop = asBool(arg); notifyMediaState(!le.paused, le); }
        break;
      case 'SET_MUTE':
        var me = fullscreenVideo() || el;
        if (me) { me.muted = asBool(arg); notifyMediaState(!me.paused, me); }
        break;
      case 'CAPTURE_FRAME':
        captureVideoFrame();
        break;
      case 'REQ_FULLSCREEN':
        var feTarget = findTargetMedia();
        if (feTarget) {
          var pWrap = feTarget.closest('#movie_player,.html5-video-player,.bpx-player-container,.video-js,.plyr,.jwplayer,.dplayer,.artplayer-app') || feTarget;
          try {
            if (pWrap.requestFullscreen) pWrap.requestFullscreen().catch(function () { if (feTarget.requestFullscreen) feTarget.requestFullscreen(); });
            else if (pWrap.webkitRequestFullscreen) pWrap.webkitRequestFullscreen();
            else if (feTarget.webkitEnterFullscreen) feTarget.webkitEnterFullscreen();
          } catch (_) {}
        }
        break;
    }
  };
})();
