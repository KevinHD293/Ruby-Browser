(function () {
  'use strict';
  if (window.__yuePlayerGuard) return;
  if (location.protocol !== 'http:' && location.protocol !== 'https:') return;
  Object.defineProperty(window, '__yuePlayerGuard', { value: true });

  // For WINDOW_MS after a tap on a player the page may not open windows, click links by script or
  // send forms to another site. A tap on a link the person can see ends that window at once.
  // The native side (YuePlayerGuard.kt) covers what a page script cannot: moving the tab itself.
  var WINDOW_MS = 10000;
  var PLAYER = 'video,.jwplayer,.jw-wrapper,.artplayer-app,.dplayer,.video-js,.plyr,.html5-video-player,.flowplayer,.clappr-player,.fluid_video_wrapper';
  var CONTROLS = '.jw-controls,.jw-controlbar,.dplayer-controller,.art-controls,.vjs-control-bar,.plyr__controls,.ytp-chrome-bottom,.ytp-chrome-top,.ytp-chrome-controls';
  var POSTER = /(^|[\s_-])(player|play|video|poster|trailer|embed|movie)/i;
  var SECOND = /^(com|co|net|org|gov|edu|ac|io|info|name|biz|pro)$/;
  var AUTH = /^(accounts\.google\.com|appleid\.apple\.com|login\.microsoftonline\.com|login\.live\.com|id\.zalo\.me|oauth\.zaloapp\.com|oauth\.telegram\.org)$/;

  var channel = window.__yueChannel;
  var isTop = window.top === window;
  var tapAt = 0;
  var playerSeen = false;
  var linkHref = '';
  var linkTapAt = 0;
  var lastSent = '';
  var lastSentAt = 0;
  var removed = new WeakSet();
  var evProto = Event.prototype;

  function post(obj) {
    try { channel.postMessage(JSON.stringify(obj)); } catch (_) {}
  }

  function setTap(on, href, here) {
    tapAt = on ? Date.now() : 0;
    if (on || (!playerSeen && document.querySelector(PLAYER))) playerSeen = true;
    linkHref = href || '';
    linkTapAt = href ? Date.now() : 0;
    // One tap raises several events: tell the browser once.
    var key = (on ? '1' : '0') + (href || '');
    if (key === lastSent && Date.now() - lastSentAt < 400) return;
    lastSent = key;
    lastSentAt = Date.now();
    post({ type: 'PLAYER_TAP', on: !!on, href: href || '', here: !!here, seen: playerSeen });
  }

  function guarding() {
    return !window.__yueShieldsDisabled && !window.__yuePopupsOk && tapAt > 0 && Date.now() - tapAt < WINDOW_MS;
  }

  // On a page with a player a tap on a link opens that link and nothing else with it.
  // Even without a player, a tap on a real link may not also spawn a cross-site popup.
  function isExtra(url) {
    if (!linkHref || Date.now() - linkTapAt > 2500 || window.__yueShieldsDisabled || window.__yuePopupsOk) return false;
    var u = parse(url || '');
    if (playerSeen) return !u || u.href !== linkHref;
    if (!u || !/^https?:$/.test(u.protocol) || isAuth(u.href)) return false;
    var l = parse(linkHref);
    return outward(u.href) && (!l || siteOf(u.hostname) !== siteOf(l.hostname));
  }

  function siteOf(host) {
    if (/^[\d.]+$/.test(host) || host.charAt(0) === '[') return host;
    var p = host.split('.');
    if (p.length <= 2) return host;
    return p.slice(p[p.length - 1].length === 2 && SECOND.test(p[p.length - 2]) ? -3 : -2).join('.');
  }

  function parse(u) {
    try { return new URL(String(u), document.baseURI); } catch (_) { return null; }
  }

  function outward(u) {
    var t = parse(u);
    return !!t && /^https?:$/.test(t.protocol) && siteOf(t.hostname) !== siteOf(location.hostname);
  }

  function isAuth(u) {
    var t = parse(u);
    if (!t) return false;
    return AUTH.test(t.hostname) || (t.hostname === 'github.com' && t.pathname.indexOf('/login/oauth') === 0) ||
      (siteOf(t.hostname) === 'facebook.com' && (t.pathname.indexOf('dialog/oauth') >= 0 || t.pathname.indexOf('/login') === 0));
  }

  function contains(r, x, y) {
    return x >= r.left && x <= r.right && y >= r.top && y <= r.bottom;
  }

  function frameShaped(r) {
    return r.width >= 200 && r.height >= 110 && r.width / r.height >= 1.2 && r.width / r.height <= 2.6;
  }

  function mediaAt(x, y) {
    var list = document.querySelectorAll('video,iframe');
    for (var i = 0; i < list.length; i++) {
      var r = list[i].getBoundingClientRect();
      if (!contains(r, x, y)) continue;
      if (list[i].tagName === 'VIDEO' ? (r.width >= 160 && r.height >= 90) : frameShaped(r)) return list[i];
    }
    return null;
  }

  // The picture with a play button that sites show before the player exists.
  function posterAt(t) {
    for (var d = 0; d < 6 && t && t.nodeType === 1 && t !== document.body; d++, t = t.parentElement) {
      var id = (typeof t.id === 'string' ? t.id : '') + ' ' + (t.getAttribute('class') || '');
      if (POSTER.test(id)) {
        var r = t.getBoundingClientRect();
        if (frameShaped(r) && r.width >= Math.min(240, innerWidth * 0.6)) return t;
      }
    }
    return null;
  }

  function isPlayerFrame() {
    if (isTop || !frameShaped({ width: innerWidth, height: innerHeight })) return false;
    if (document.querySelector('iframe,' + PLAYER)) return true;
    return !document.body || (document.body.innerText || '').length < 400;
  }

  function covers(el, media) {
    var a = el.getBoundingClientRect(), b = media.getBoundingClientRect();
    var w = Math.min(a.right, b.right) - Math.max(a.left, b.left);
    var h = Math.min(a.bottom, b.bottom) - Math.max(a.top, b.top);
    return w > 0 && h > 0 && w * h >= b.width * b.height * 0.5;
  }

  function seeThrough(el) {
    for (var n = el, d = 0; n && n.nodeType === 1 && d < 4; n = n.parentElement, d++) {
      if (parseFloat(getComputedStyle(n).opacity) <= 0.05) return true;
    }
    return false;
  }

  function hasContent(el) {
    if (seeThrough(el)) return false;
    if ((el.innerText || '').trim()) return true;
    var bg = getComputedStyle(el).backgroundImage;
    if (bg && bg !== 'none') return true;
    var pics = el.querySelectorAll('img,svg,picture,video,canvas');
    for (var i = 0; i < pics.length; i++) {
      var r = pics[i].getBoundingClientRect();
      // A 1x1 picture stretched over the player is not something to look at.
      if (r.width >= 12 && r.height >= 12 && !seeThrough(pics[i]) &&
        !(pics[i].tagName === 'IMG' && pics[i].complete && pics[i].naturalWidth <= 2)) return true;
    }
    return false;
  }

  function linkAt(t) {
    var a = t.closest ? t.closest('a[href],area[href]') : null;
    if (!a) return null;
    var u = parse(a.href);
    // "#" is a button dressed as a link.
    return u && /^https?:$/.test(u.protocol) && u.href.split('#')[0] !== location.href.split('#')[0] ? a : null;
  }

  function isRealLink(a, media) {
    return hasContent(a) && !(media && outward(a.href) && covers(a, media));
  }

  // The invisible sheet laid over the player (or the page) to catch the first tap.
  function adSheet(t, x, y, media) {
    for (var d = 0, el = t; d < 5 && el && el.nodeType === 1 && el !== document.body && el !== document.documentElement; d++, el = el.parentElement) {
      if (el.matches(PLAYER) || el.closest(CONTROLS)) return null;
      if (el.querySelector('video,button,input,select,textarea,[role="button"],[role="slider"]')) return null;
      var a = el.tagName === 'A' ? linkAt(el) : null;
      var r = el.getBoundingClientRect();
      if (a) {
        if (media && outward(a.href) && covers(a, media)) return a;
        if (!hasContent(a) && (media || (outward(a.href) && r.width >= innerWidth * 0.45 && r.height >= innerHeight * 0.35))) return a;
        return null;
      }
      if (!media || el.tagName === 'IFRAME' || !contains(r, x, y)) continue;
      var cs = getComputedStyle(el);
      if (cs.position !== 'absolute' && cs.position !== 'fixed') continue;
      if ((el.innerText || '').trim() || (cs.backgroundImage && cs.backgroundImage !== 'none')) continue;
      var clear = parseFloat(cs.opacity) <= 0.05 || cs.backgroundColor === 'transparent' || /,\s*0(\.0\d*)?\)$/.test(cs.backgroundColor);
      if (!clear || el.closest(PLAYER)) continue;
      // Players have their own clear layer for tap-to-pause; an ad sheet sits outside the player.
      if (cs.position === 'fixed' || el.parentElement === document.body || (parseInt(cs.zIndex, 10) || 0) >= 1000) return el;
    }
    return null;
  }

  function removeSheet(el) {
    removed.add(el);
    try { el.style.setProperty('pointer-events', 'none', 'important'); } catch (_) {}
  }

  function inRemoved(t) {
    for (; t && t.nodeType === 1; t = t.parentElement) if (removed.has(t)) return true;
    return false;
  }

  // Ad scripts listen on the whole page and cancel the tap, so the video needs a second one.
  // Listeners on the player itself keep full control of the event.
  function keepTap(ev) {
    ['preventDefault', 'stopPropagation', 'stopImmediatePropagation'].forEach(function (name) {
      try {
        Object.defineProperty(ev, name, {
          configurable: true,
          value: function () {
            var c = ev.currentTarget;
            if (ev.eventPhase === 1 && (c === window || c === document || c === document.documentElement || c === document.body)) return;
            return evProto[name].call(ev);
          }
        });
      } catch (_) {}
    });
  }

  function stop(ev, cancel) {
    evProto.stopImmediatePropagation.call(ev);
    if (cancel && ev.cancelable) evProto.preventDefault.call(ev);
  }

  function pointOf(ev) {
    var p = (ev.touches && ev.touches[0]) || (ev.changedTouches && ev.changedTouches[0]) || ev;
    return { x: p.clientX || 0, y: p.clientY || 0 };
  }

  function onDown(ev) {
    if (!ev.isTrusted || window.__yueShieldsDisabled) return;
    var t = ev.target;
    if (!t || t.nodeType !== 1) return;
    try {
      if (inRemoved(t)) { setTap(true); stop(ev); return; }
      var p = pointOf(ev);
      var media = mediaAt(p.x, p.y);
      var zone = media || posterAt(t);
      for (var i = 0; i < 4; i++) {
        var sheet = adSheet(t, p.x, p.y, zone);
        if (!sheet) break;
        removeSheet(sheet);
        zone = zone || sheet;
        var below = document.elementFromPoint(p.x, p.y);
        if (!below || below === t) break;
        t = below;
      }
      if (inRemoved(ev.target)) { setTap(true); stop(ev); return; }
      var a = linkAt(t);
      if (a && isRealLink(a, media)) { setTap(false, a.href, isTop && !leavesTab(a)); return; }
      if (zone || t.closest(PLAYER) || isPlayerFrame()) {
        setTap(true);
        keepTap(ev);
      } else {
        setTap(false);
      }
    } catch (_) {}
  }

  function onUp(ev) {
    if (!ev.isTrusted || !guarding()) return;
    if (inRemoved(ev.target)) stop(ev); else keepTap(ev);
  }

  function onClick(ev) {
    var t = ev.target;
    if (!t || t.nodeType !== 1) return;
    try {
      var a = linkAt(t);
      if (!ev.isTrusted) {
        if (a && blockLink(a)) stop(ev, true);
        return;
      }
      if (!guarding()) return;
      if (inRemoved(t)) {
        // The tap still landed on the sheet: hand it to what is underneath.
        stop(ev, true);
        var p = pointOf(ev), below = document.elementFromPoint(p.x, p.y);
        if (below && !inRemoved(below) && below.click) below.click();
        return;
      }
      // A link that slid under the finger between touch and click.
      if (a && (outward(a.href) || /^_blank$/i.test(a.target)) && !isRealLink(a, mediaAt(ev.clientX, ev.clientY))) {
        stop(ev, true);
        post({ type: 'PLAYER_BLOCK', kind: 'window', url: a.href });
        return;
      }
      keepTap(ev);
    } catch (_) {}
  }

  function leavesTab(a) {
    return !!a.target && !/^_(self|top|parent)$/i.test(a.target);
  }

  function leaves(url, target) {
    var name = (target || '').toLowerCase();
    return (name && name !== '_self' && name !== window.name.toLowerCase() && !(isTop && (name === '_top' || name === '_parent'))) || outward(url);
  }

  function blockLink(a) {
    if (!a.href || a.hasAttribute('download') || !leaves(a.href, a.target) || isAuth(a.href)) return false;
    if (!/^https?:/i.test(a.href)) return false;
    if (!guarding() && !isExtra(a.href)) return false;
    post({ type: 'PLAYER_BLOCK', kind: 'window', url: a.href });
    return true;
  }

  ['touchstart', 'pointerdown', 'mousedown'].forEach(function (n) { window.addEventListener(n, onDown, { capture: true, passive: true }); });
  ['touchend', 'pointerup', 'mouseup'].forEach(function (n) { window.addEventListener(n, onUp, true); });
  window.addEventListener('click', onClick, true);

  // Links that never enter the page do not reach the click listener above.
  try {
    var linkProto = HTMLAnchorElement.prototype;
    var origClick = HTMLElement.prototype.click;
    var origDispatch = EventTarget.prototype.dispatchEvent;
    linkProto.click = function click() {
      if (blockLink(this)) return;
      return origClick.call(this);
    };
    linkProto.dispatchEvent = function dispatchEvent(ev) {
      if (ev && ev.type === 'click' && blockLink(this)) return false;
      return origDispatch.call(this, ev);
    };
  } catch (_) {}

  function blockForm(f, button) {
    if (!guarding()) return false;
    var act = (button && button.hasAttribute('formaction') && button.formAction) || f.getAttribute('action') || location.href;
    if (!leaves(act, (button && button.formTarget) || f.getAttribute('target')) || isAuth(act)) return false;
    post({ type: 'PLAYER_BLOCK', kind: 'form', url: (parse(act) || {}).href || '' });
    return true;
  }
  try {
    var formProto = HTMLFormElement.prototype;
    var origSubmit = formProto.submit;
    formProto.submit = function submit() {
      if (blockForm(this)) return;
      return origSubmit.call(this);
    };
    window.addEventListener('submit', function (ev) {
      if (ev.target && ev.target.tagName === 'FORM' && blockForm(ev.target, ev.submitter)) stop(ev, true);
    }, true);
  } catch (_) {}

  // Looks like an open window, so the ad script does not try again another way.
  function fakeWindow() {
    var nop = function () {};
    return {
      closed: false, opener: null, name: '', focus: nop, blur: nop, close: nop, postMessage: nop,
      moveTo: nop, resizeTo: nop, addEventListener: nop, removeEventListener: nop,
      location: { href: 'about:blank', assign: nop, replace: nop, reload: nop },
      document: { write: nop, writeln: nop, open: nop, close: nop, body: null }
    };
  }
  try {
    var origOpen = window.open;
    window.open = function open(url, name) {
      var self = /^_(self|top|parent)$/i.test(name || '');
      if ((guarding() || isExtra(url)) && !isAuth(url || '') && (!self || outward(url))) {
        var u = url ? parse(url) : null;
        post({ type: 'PLAYER_BLOCK', kind: 'window', url: u && /^https?:$/.test(u.protocol) ? u.href : '' });
        return fakeWindow();
      }
      return origOpen.apply(this, arguments);
    };
  } catch (_) {}
})();
