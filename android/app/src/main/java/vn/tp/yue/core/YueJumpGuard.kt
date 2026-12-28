package vn.tp.yue.core

import android.webkit.WebView
import vn.tp.yue.nativecore.YueNative

/**
 * Non-player tap-hijack protection: catches click-hijacking scripts that redirect a user's tap
 * to an unrelated external app scheme (`shopee://`, `intent://`) or cross-site ad domain
 * without the user having tapped a matching link.
 */
object YueJumpGuard {

    private val OAUTH_HOSTS = setOf(
        "accounts.google.com", "accounts.youtube.com", "appleid.apple.com",
        "login.microsoftonline.com", "login.live.com", "id.zalo.me",
        "oauth.zaloapp.com", "oauth.telegram.org"
    )

    fun isTrustedOAuthUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val host = YueNative.nativeExtractHost(url).lowercase()
        if (host in OAUTH_HOSTS) return true
        val lower = url.lowercase()
        return (host == "github.com" && lower.contains("/login")) ||
            ((host == "facebook.com" || host.endsWith(".facebook.com")) &&
                (lower.contains("/dialog/oauth") || lower.contains("/login.php"))) ||
            host == "auth0.com" || host.endsWith(".auth0.com")
    }

    fun isTapHijack(
        tapOnThisPage: Boolean,
        hitType: Int,
        tappedLinkUrl: String?,
        pageUrl: String?,
        targetUrl: String?
    ): Boolean {
        if (!tapOnThisPage || targetUrl.isNullOrBlank() || hitType == WebView.HitTestResult.EDIT_TEXT_TYPE) {
            return false
        }
        val target = targetUrl.trim()
        val link = tappedLinkUrl?.trim().orEmpty()
        val pageHost = YueNative.nativeExtractHost(pageUrl.orEmpty()).lowercase()
        if (target.isEmpty() || pageHost.isEmpty()) return false
        val isWeb = target.startsWith("https://", ignoreCase = true) || target.startsWith("http://", ignoreCase = true)
        if (!isWeb) {
            val colon = target.indexOf(':')
            return colon > 0 && !link.startsWith(target.substring(0, colon + 1), ignoreCase = true)
        }
        if (isTrustedOAuthUrl(target) || isTrustedOAuthUrl(pageUrl)) return false
        val destHost = YueNative.nativeExtractHost(target).lowercase()
        if (destHost.isEmpty() || YuePlayerGuard.sameSite(pageHost, destHost)) return false
        val webLink = link.startsWith("https://", ignoreCase = true) || link.startsWith("http://", ignoreCase = true)
        val linkHost = if (webLink) YueNative.nativeExtractHost(link).lowercase() else ""
        return linkHost.isEmpty() || !YuePlayerGuard.sameSite(linkHost, destHost)
    }
}
