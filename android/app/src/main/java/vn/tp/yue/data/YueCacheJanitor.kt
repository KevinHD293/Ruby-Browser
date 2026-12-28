package vn.tp.yue.data

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.webkit.WebStorage
import android.webkit.WebView
import vn.tp.yue.downloads.YueDownloadTarget
import vn.tp.yue.nativecore.YueNative
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Smart background cache janitor (runs at most every 12h when app settles in background):
 * 1. Prunes stale download/OTA temp files (>6h / >24h) including `noBackupFilesDir/downloads`.
 * 2. Clears HTTP WebView cache ONLY when it exceeds the free-space-adaptive cap (48 / 128 / 256 MB)
 *    and no media is currently playing.
 * 3. Clears site storage >= 25 MB unused for >45 days, while always protecting cookies, open tabs,
 *    bookmarks, shortcuts, and Google/YouTube origins.
 */
object YueCacheJanitor {

    private const val PREFS = "yue_cache_janitor"
    private const val K_ENABLED = "enabled"
    private const val K_LAST_RUN = "last_run_ms"
    private const val K_FREED_TOTAL = "freed_total"

    const val MB = 1024L * 1024L
    const val GB = 1024L * MB
    const val RUN_EVERY_MS = 12L * 3600L * 1000L
    const val TEMP_MIN_AGE_MS = 6L * 3600L * 1000L
    const val OTA_MIN_AGE_MS = 24L * 3600L * 1000L
    const val SITE_MIN_USAGE = 25L * MB
    const val SITE_IDLE_MS = 45L * 24L * 3600L * 1000L

    private val ALWAYS_KEEP = arrayOf("google.com", "youtube.com", "gstatic.com", "googleusercontent.com")
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "YueCacheJanitor").apply { isDaemon = true } }
    private val main by lazy { Handler(Looper.getMainLooper()) }

    data class Report(
        var httpCache: Long = 0L,
        var cap: Long = 128L * MB,
        var freeSpace: Long = 0L,
        var siteData: Long = 0L,
        var freed: Long = 0L,
        var sitesCleared: Int = 0,
        var httpCleared: Boolean = false
    )

    fun capBytes(freeBytes: Long): Long = when {
        freeBytes < GB -> 48L * MB
        freeBytes < 4L * GB -> 128L * MB
        else -> 256L * MB
    }

    fun isDue(lastRunMs: Long, nowMs: Long): Boolean =
        lastRunMs <= 0L || (nowMs - lastRunMs) >= RUN_EVERY_MS || nowMs < lastRunMs

    fun isStaleTemp(name: String?, ageMs: Long): Boolean {
        if (name == null) return false
        if (name.endsWith(".apk") && name.contains("update", ignoreCase = true)) return ageMs >= OTA_MIN_AGE_MS
        val isTemp = name.startsWith("dash_") || name.startsWith("mpd_") || name.startsWith("inline_") ||
            name.startsWith("hls_") || name.startsWith("yt_") || name.endsWith(".tmp")
        return isTemp && ageMs >= TEMP_MIN_AGE_MS
    }

    fun isKept(host: String?, keepHosts: Set<String>): Boolean {
        if (host.isNullOrBlank()) return true
        val h = host.lowercase(Locale.ROOT)
        if (ALWAYS_KEEP.any { h == it || h.endsWith(".$it") }) return true
        return keepHosts.any { k ->
            val kl = k.lowercase(Locale.ROOT)
            h == kl || h.endsWith(".$kl") || kl.endsWith(".$h")
        }
    }

    fun shouldClearSite(host: String?, usage: Long, lastVisitMs: Long, nowMs: Long, keepHosts: Set<String>): Boolean {
        if (host.isNullOrBlank() || usage < SITE_MIN_USAGE || isKept(host, keepHosts)) return false
        return lastVisitMs <= 0L || (nowMs - lastVisitMs) >= SITE_IDLE_MS
    }

    fun formatBytes(b: Long): String {
        if (b < GB) return "${maxOf(0L, Math.round(b / MB.toDouble()))} MB"
        val tenth = Math.round((b / GB.toDouble()) * 10.0)
        return "${tenth / 10}" + if (tenth % 10 != 0L) ".${tenth % 10} GB" else " GB"
    }

    private fun prefs(ctx: Context): SharedPreferences =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isEnabled(ctx: Context): Boolean = prefs(ctx).getBoolean(K_ENABLED, true)
    fun setEnabled(ctx: Context, on: Boolean) { prefs(ctx).edit().putBoolean(K_ENABLED, on).apply() }
    fun freedTotal(ctx: Context): Long = prefs(ctx).getLong(K_FREED_TOTAL, 0L)

    fun dirSize(f: File?): Long {
        if (f == null || !f.exists()) return 0L
        if (f.isFile) return f.length()
        return f.listFiles()?.sumOf { dirSize(it) } ?: 0L
    }

    fun httpCacheBytes(ctx: Context): Long {
        val c = ctx.cacheDir
        return dirSize(File(c, "WebView")) + dirSize(File(c, "org.chromium.android_webview"))
    }

    fun measure(ctx: Context, onDone: (Report) -> Unit) {
        val app = ctx.applicationContext
        io.execute {
            val r = Report().apply {
                httpCache = httpCacheBytes(app)
                freeSpace = runCatching { app.cacheDir.usableSpace }.getOrDefault(0L)
                cap = capBytes(freeSpace)
            }
            main.post {
                runCatching {
                    WebStorage.getInstance().getOrigins { origins ->
                        r.siteData = origins?.values?.sumOf { o ->
                            (o as? WebStorage.Origin)?.usage?.coerceAtLeast(0L) ?: 0L
                        } ?: 0L
                        onDone(r)
                    }
                }.onFailure { onDone(r) }
            }
        }
    }

    fun runIfDue(
        ctx: Context,
        webView: WebView?,
        mediaBusy: Boolean,
        openHosts: Set<String> = emptySet(),
        force: Boolean = false,
        onDone: ((Report) -> Unit)? = null
    ) {
        val app = ctx.applicationContext
        val now = System.currentTimeMillis()
        if (!force && (!isEnabled(app) || !isDue(prefs(app).getLong(K_LAST_RUN, 0L), now))) return
        prefs(app).edit().putLong(K_LAST_RUN, now).apply()
        io.execute {
            val r = Report()
            r.freed += pruneStaleTemps(app, now)
            r.httpCache = httpCacheBytes(app)
            r.freeSpace = runCatching { app.cacheDir.usableSpace }.getOrDefault(0L)
            r.cap = capBytes(r.freeSpace)
            val keep = HashSet<String>(openHosts)
            runCatching { YuePrefsClient.loadBookmarks(app).forEach { keep += YueNative.nativeExtractHost(it.url) } }
            runCatching { YuePrefsClient.loadShortcuts(app).forEach { keep += YueNative.nativeExtractHost(it.url) } }
            runCatching { YuePrefsClient.loadTabs(app).urls.forEach { keep += YueNative.nativeExtractHost(it) } }
            val visits = buildVisitsMap(app, now)
            main.post {
                if ((force || r.httpCache > r.cap) && !mediaBusy && webView != null) {
                    runCatching {
                        webView.clearCache(true)
                        r.freed += r.httpCache
                        r.httpCleared = true
                    }
                }
                runCatching {
                    WebStorage.getInstance().getOrigins { origins ->
                        var remaining = 0L
                        origins?.values?.forEach { o ->
                            val orig = o as? WebStorage.Origin ?: return@forEach
                            val usage = orig.usage.coerceAtLeast(0L)
                            val h = YueNative.nativeExtractHost(orig.origin)
                            if (visits != null && shouldClearSite(h, usage, visits[h] ?: 0L, now, keep)) {
                                WebStorage.getInstance().deleteOrigin(orig.origin)
                                r.freed += usage
                                r.sitesCleared++
                            } else {
                                remaining += usage
                            }
                        }
                        r.siteData = remaining
                        finish(app, r, onDone)
                    }
                }.onFailure { finish(app, r, onDone) }
            }
        }
    }

    private fun pruneStaleTemps(ctx: Context, nowMs: Long): Long {
        var freed = 0L
        val dirs = listOf(ctx.cacheDir, File(ctx.cacheDir, "ota"), YueDownloadTarget.workDir(ctx))
        for (d in dirs) {
            d.listFiles()?.forEach { f ->
                if (f.isFile && isStaleTemp(f.name, nowMs - f.lastModified())) {
                    val len = f.length()
                    if (f.delete()) freed += len
                }
            }
        }
        return freed
    }

    private fun buildVisitsMap(ctx: Context, nowMs: Long): Map<String, Long>? = runCatching {
        val hist = YuePrefsClient.loadHistory(ctx, limit = 500)
        if (hist.isEmpty()) return null
        val oldest = hist.minOf { it.visitedMs }
        if (oldest <= 0L || (nowMs - oldest) < SITE_IDLE_MS) return null
        val out = HashMap<String, Long>()
        for (h in hist) {
            val host = YueNative.nativeExtractHost(h.url)
            if (host.isNotEmpty() && h.visitedMs > (out[host] ?: 0L)) out[host] = h.visitedMs
        }
        out
    }.getOrNull()

    private fun finish(app: Context, r: Report, onDone: ((Report) -> Unit)?) {
        val p = prefs(app)
        p.edit().putLong(K_FREED_TOTAL, p.getLong(K_FREED_TOTAL, 0L) + r.freed).apply()
        onDone?.invoke(r)
    }
}
