package vn.tp.yue.core

/**
 * Native half of the player guard (the page half is `js/player_guard.js`).
 *
 * Streaming sites turn the first tap on "play" into an ad: they open a window, push the original tab
 * to another site, or do both at once. For [WINDOW_MS] after a tap on a player nothing in the page may
 * do that. A tap on a link the person can see ends the window at once, so normal browsing is unaffected.
 *
 * Pure decisions only, no Android types, so they are covered by unit tests.
 */
object YuePlayerGuard {
    const val WINDOW_MS = 10_000L

    /** How long a tap on a visible link vouches for the address it points to. */
    const val LINK_MS = 2_500L

    enum class Reason { PLAYER, FILTER }

    private val SECOND_LEVEL = setOf("com", "co", "net", "org", "gov", "edu", "ac", "io", "info", "name", "biz", "pro")
    private val AUTH_HOSTS = setOf(
        "accounts.google.com", "appleid.apple.com", "login.microsoftonline.com", "login.live.com",
        "id.zalo.me", "oauth.zaloapp.com", "oauth.telegram.org"
    )

    /** Registrable part of a host, good enough to tell "same site" from "another site". */
    fun siteOf(host: String): String {
        val h = host.lowercase().trimEnd('.')
        if (h.startsWith("[") || (h.isNotEmpty() && h.all { it.isDigit() || it == '.' })) return h
        val parts = h.split('.')
        if (parts.size <= 2) return h
        val keep = if (parts.last().length == 2 && parts[parts.size - 2] in SECOND_LEVEL) 3 else 2
        return parts.takeLast(keep).joinToString(".")
    }

    fun sameSite(a: String, b: String): Boolean = siteOf(YuePageGuard.hostOf(a)) == siteOf(YuePageGuard.hostOf(b))

    /** Sign-in pages and human checks really do open from a player page. Matched on the host, never on the query. */
    fun isTrustedTarget(url: String): Boolean {
        if (YuePageGuard.isCheckUrl(url)) return true
        val host = YuePageGuard.hostOf(url)
        if (host in AUTH_HOSTS) return true
        val path = url.substringAfter("://", "").substringAfter('/', "").substringBefore('?')
        return (host == "github.com" && path.startsWith("login/oauth")) ||
            (siteOf(host) == "facebook.com" && (path.contains("dialog/oauth") || path.startsWith("login")))
    }

    /** "/pop?url=..." style pages: same-site doors that only forward to an ad. */
    fun isPopDoor(url: String): Boolean {
        val rest = url.substringAfter("://", "").substringAfter('/', "").substringBefore('#')
        val query = rest.substringAfter('?', "")
        if (query.isEmpty()) return false
        val last = rest.substringBefore('?').trimEnd('/').substringAfterLast('/').lowercase()
            .removeSuffix(".php").removeSuffix(".html")
        if (last !in POP_NAMES) return false
        return query.split('&').any { p -> p.substringBefore('=').lowercase() in POP_PARAMS }
    }

    private val POP_NAMES = setOf("pop", "popup", "popunder", "pop-under", "popads", "popad", "clickunder")
    private val POP_PARAMS = setOf("url", "u", "to", "link", "target", "redirect", "go")

    /**
     * Loader of the large pop-under networks. The domain changes every few days, the path does not:
     * `/ab/cd/ef/abcdef<26 hex>.js` (the folders repeat the first six digits) and `/<32 hex>/invoke.js`.
     */
    fun isPopScript(url: String): Boolean {
        val path = "/" + url.substringAfter("://", "").substringAfter('/', "").substringBefore('?').substringBefore('#')
        if (!path.endsWith(".js")) return false
        POP_FOLDERS.matchEntire(path)?.let { m ->
            return m.groupValues[4].startsWith(m.groupValues[1] + m.groupValues[2] + m.groupValues[3])
        }
        return POP_INVOKE.matches(path)
    }

    private val POP_FOLDERS = Regex("/([0-9a-f]{2})/([0-9a-f]{2})/([0-9a-f]{2})/([0-9a-f]{32})\\.js")
    private val POP_INVOKE = Regex("/[0-9a-f]{32}/invoke\\.js")

    /** Whether the page [source] may take its tab to [target], [sinceTap] ms after the last player tap. */
    fun blocksNavigation(source: String, target: String, sinceTap: Long): Boolean =
        sinceTap in 0 until WINDOW_MS && isWeb(source) && isWeb(target) &&
            !sameSite(source, target) && !isTrustedTarget(target)

    /**
     * On a page with a player, a tap on a visible link goes to that link: a script that sends the tab
     * to a third site in the same moment is refused. [link] is the address of the tapped link.
     */
    fun blocksLinkSwap(source: String, link: String, target: String, sinceTap: Long): Boolean =
        link.isNotEmpty() && target != link && !sameSite(link, target) && blocksNavigation(source, target, sinceTap) &&
            sinceTap < LINK_MS

    /**
     * A new window opened right after a tap on a visible link should go to that link (or same site),
     * never to an unrelated third-party site.
     */
    fun blocksExtraWindow(source: String, link: String, target: String, sinceLinkTap: Long): Boolean =
        sinceLinkTap in 0 until LINK_MS &&
            link.isNotEmpty() && isWeb(source) && isWeb(link) && isWeb(target) &&
            !sameSite(source, target) && !sameSite(link, target) && !isTrustedTarget(target)

    private fun isWeb(u: String): Boolean = u.startsWith("http://", true) || u.startsWith("https://", true)
}

/** Recent page changes and windows, for the Shields screen. Memory only, gone when the app stops. */
object YueNavigationLog {
    enum class Kind { PAGE, WINDOW, FORM }

    data class Entry(val atMs: Long, val kind: Kind, val from: String, val url: String, val blocked: YuePlayerGuard.Reason?)

    private const val MAX = 60
    private val items = ArrayDeque<Entry>()

    @Synchronized
    fun add(kind: Kind, from: String, url: String, blocked: YuePlayerGuard.Reason? = null) {
        val now = System.currentTimeMillis()
        // The page and the browser can both report one attempt.
        items.lastOrNull()?.let { if (it.url == url && it.blocked == blocked && now - it.atMs < 1_500L) return }
        if (items.size >= MAX) items.removeFirst()
        items.addLast(Entry(now, kind, from.take(300), url.take(600), blocked))
    }

    @Synchronized
    fun recent(): List<Entry> = items.toList().asReversed()

    @Synchronized
    fun clear() = items.clear()
}
