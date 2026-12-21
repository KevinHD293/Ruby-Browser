package vn.tp.yue.core

/**
 * Keeps Yue's injected scripts out of "are you human" checks (Cloudflare, Turnstile, hCaptcha,
 * reCAPTCHA, Arkose, DataDome). Those pages inspect the JavaScript environment, and the patches Yue
 * needs elsewhere (background play, XHR bridge, player guard...) make them loop or fail.
 * The check itself is left alone: the visitor still passes it as in any other browser.
 *
 * Every script handed to `addDocumentStartJavaScript` goes through [wrap]:
 *  - frame or page served by a check provider, or an empty frame it created: never runs;
 *  - page answered with 403 / 429 / 503, which may be a check: waits for the markup, then runs
 *    unless the markup is a check;
 *  - everything else: runs at once, as before.
 */
object YuePageGuard {

    /** Providers whose own pages and frames stay untouched (suffix match on the host). */
    private val CHECK_HOSTS = listOf(
        "challenges.cloudflare.com",
        "hcaptcha.com",
        "recaptcha.net",
        "arkoselabs.com",
        "funcaptcha.com",
        "captcha-delivery.com"
    )

    fun isCheckUrl(url: String): Boolean {
        val rest = url.substringAfter("://", "")
        if (rest.isEmpty()) return false
        val host = hostOf(url)
        if (CHECK_HOSTS.any { host == it || host.endsWith(".$it") }) return true
        val path = "/" + rest.substringAfter('/', "").substringBefore('?').substringBefore('#')
        if (path.startsWith("/cdn-cgi/challenge-platform/")) return true
        return path.startsWith("/recaptcha/") && (host.endsWith(".google.com") || host.endsWith(".gstatic.com"))
    }

    fun hostOf(url: String): String =
        url.substringAfter("://", "").substringBefore('/').substringBefore('?').substringBefore('#')
            .substringAfterLast('@').let { if (it.startsWith("[")) it.substringBefore(']') + "]" else it.substringBefore(':') }
            .lowercase().trimEnd('.')

    private val prelude: String by lazy {
        val hosts = CHECK_HOSTS.joinToString("|") { it.replace(".", "\\.") }
        """
  var w = window, n = 0;
  try { while (w !== w.parent && /^(about|blob|data):/.test(w.location.protocol) && n++ < 8 && w.parent.location.href) w = w.parent; } catch (_) {}
  try {
    var h = w.location.hostname;
    if (/(^|\.)($hosts)$/.test(h)) return;
    if (/(^|\.)(google|gstatic)\.com$/.test(h) && w.location.pathname.indexOf('/recaptcha/') === 0) return;
    if (w._cf_chl_opt) return;
  } catch (_) {}
  var st = 0;
  try { var nav = performance.getEntriesByType('navigation')[0]; st = (nav && nav.responseStatus) || 0; } catch (_) {}
  if (st !== 403 && st !== 429 && st !== 503) { yueRun(); return; }
  function late() {
    if (window._cf_chl_opt || document.querySelector('script[src*="/cdn-cgi/challenge-platform/"][src*="orchestrate"],script[src*="captcha-delivery.com"],iframe[src*="captcha-delivery.com"]')) return;
    yueRun();
  }
  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', late, { once: true });
  else late();
"""
    }

    /** [js] as a self-contained script that stays away from check pages. */
    fun wrap(js: String): String =
        if (js.isBlank()) js else "(function () {\n  function yueRun() {\n$js\n  }$prelude})();"
}
