package vn.tp.yue.media

import android.content.Context
import org.json.JSONObject
import vn.tp.yue.data.YueHub
import java.io.File
import java.util.regex.Pattern

/**
 * Per-site rules for the media sniffer, fetched from Yue Hub (`/sniff-rules.json`) so a site
 * that changes can be handled without an app release. A copy ships in assets for first start
 * and offline use.
 *
 * Each site entry: `hosts` (page hosts, `*` for every page), `ignore` (regexes on the media
 * link: never listed), `minDurationSec` (shorter clips are not listed when the length is known)
 * and `referer` (`page`, the default, `origin` or `none`) for the download requests.
 */
object SniffRules {
    private class Site(
        val hosts: List<String>,
        val ignore: List<Pattern>,
        val minDurationSec: Double,
        val referer: String
    )

    @Volatile private var sites: List<Site> = emptyList()
    @Volatile private var started = false
    private const val CACHE_NAME = "hub/sniff_rules.json"
    private const val REFRESH_MS = 12L * 60L * 60L * 1000L

    fun init(ctx: Context, allowNetwork: Boolean) {
        if (started) return
        started = true
        val app = ctx.applicationContext
        Thread({
            val cache = File(app.filesDir, CACHE_NAME)
            val local = runCatching { cache.takeIf { it.isFile }?.readText() }.getOrNull()
                ?: runCatching { app.assets.open("sniff_rules.json").use { it.readBytes().toString(Charsets.UTF_8) } }.getOrNull()
            local?.let { parse(it)?.let { s -> sites = s } }
            if (!allowNetwork) return@Thread
            if (cache.isFile && System.currentTimeMillis() - cache.lastModified() < REFRESH_MS) return@Thread
            val fresh = YueHub.fetchText("/sniff-rules.json") ?: return@Thread
            val parsed = parse(fresh) ?: return@Thread
            sites = parsed
            runCatching {
                cache.parentFile?.mkdirs()
                val tmp = File(cache.parentFile, "${cache.name}.tmp")
                tmp.writeText(fresh)
                tmp.renameTo(cache)
            }
        }, "YueSniffRules").apply { isDaemon = true; start() }
    }

    private fun parse(text: String): List<Site>? = runCatching {
        val root = JSONObject(text)
        if (root.optInt("schema") != 1) return null
        val arr = root.optJSONArray("sites") ?: return null
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val hosts = o.optJSONArray("hosts")?.let { h -> (0 until h.length()).map { h.optString(it).lowercase() } }.orEmpty()
            if (hosts.isEmpty()) return@mapNotNull null
            // A pattern Java cannot read is skipped alone, the rest of the rule still applies.
            val ignore = o.optJSONArray("ignore")?.let { a ->
                (0 until a.length()).mapNotNull { runCatching { Pattern.compile(a.optString(it), Pattern.CASE_INSENSITIVE) }.getOrNull() }
            }.orEmpty()
            Site(hosts, ignore, o.optDouble("minDurationSec", 0.0).takeIf { !it.isNaN() } ?: 0.0, o.optString("referer", "page"))
        }
    }.getOrNull()

    private fun hostOf(url: String): String =
        runCatching { java.net.URI(url).host?.lowercase() }.getOrNull().orEmpty()

    private fun matching(pageUrl: String): List<Site> {
        val list = sites
        if (list.isEmpty()) return emptyList()
        val host = hostOf(pageUrl)
        return list.filter { s -> s.hosts.any { it == "*" || (host.isNotEmpty() && (host == it || host.endsWith(".$it"))) } }
    }

    /** True when the sniffer should leave [mediaUrl] out of the page's list. */
    fun shouldIgnore(pageUrl: String, mediaUrl: String, durationSec: Double): Boolean {
        for (s in matching(pageUrl)) {
            if (s.ignore.any { it.matcher(mediaUrl).find() }) return true
            if (s.minDurationSec > 0 && durationSec > 0 && durationSec < s.minDurationSec) return true
        }
        return false
    }

    /** The Referer header a download sends, given the page it came from. */
    fun refererHeader(pageUrl: String): String {
        if (pageUrl.isEmpty()) return pageUrl
        val mode = matching(pageUrl).firstOrNull { it.referer != "page" }?.referer ?: return pageUrl
        return when (mode) {
            "none" -> ""
            "origin" -> runCatching { java.net.URI(pageUrl).let { "${it.scheme}://${it.rawAuthority}/" } }.getOrDefault(pageUrl)
            else -> pageUrl
        }
    }
}
