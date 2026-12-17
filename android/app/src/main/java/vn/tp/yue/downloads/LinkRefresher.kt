package vn.tp.yue.downloads

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import vn.tp.yue.R
import vn.tp.yue.core.UserAgentManager
import vn.tp.yue.core.YueBrowserActivity
import vn.tp.yue.data.YuePrefsClient
import vn.tp.yue.nativecore.YueNative
import vn.tp.yue.ui.YueToast
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Gets a fresh link for a download whose signed link expired (XHS, TikTok, Facebook…).
 *
 * Yue opens the source page again; every media link the page then loads is checked against the
 * stopped download by its exact size. The first one that matches takes over the download, which
 * goes on from the bytes already saved.
 */
object LinkRefresher {

    private data class Pending(
        val taskId: Long,
        val totalBytes: Long,
        val pageUrl: String,
        val filename: String,
        val startedMs: Long
    )

    private const val WINDOW_MS = 5L * 60_000L
    private const val MAX_CANDIDATES = 40

    @Volatile private var pending: Pending? = null
    @Volatile private var appCtx: Context? = null
    private val tried = ConcurrentHashMap.newKeySet<String>()
    private val exec = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    /** Only downloads with a known size and saved bytes can be matched and resumed. */
    fun canRefresh(rec: YuePrefsClient.DownloadRecord): Boolean =
        !rec.isHls && rec.totalBytes > 0L && rec.refererUrl.startsWith("http") &&
            (rec.status == DownloadCoordinator.STATUS_FAILED || rec.status == DownloadCoordinator.STATUS_PAUSED)

    fun start(ctx: Context, rec: YuePrefsClient.DownloadRecord) {
        val app = ctx.applicationContext
        appCtx = app
        tried.clear()
        val p = Pending(rec.externalId, rec.totalBytes, rec.refererUrl, rec.filename, System.currentTimeMillis())
        pending = p
        ctx.startActivity(
            Intent(Intent.ACTION_VIEW, Uri.parse(rec.refererUrl))
                .setClass(ctx, YueBrowserActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
        YueToast.show(app, app.getString(R.string.download_refresh_hint), YueToast.Kind.INFO, long = true)
        main.postDelayed({
            if (pending === p) {
                pending = null
                YueToast.show(app, app.getString(R.string.download_refresh_not_found, p.filename), YueToast.Kind.ERROR, long = true)
            }
        }, WINDOW_MS)
    }

    /** Called by the media sniffer for every media link a page loads, duplicates included. */
    fun onSniffed(url: String, pageUrl: String) {
        val p = pending ?: return
        val ctx = appCtx ?: return
        if (System.currentTimeMillis() - p.startedMs > WINDOW_MS) { pending = null; return }
        if (!url.startsWith("http") || tried.size >= MAX_CANDIDATES || !tried.add(url)) return
        exec.execute {
            if (pending !== p) return@execute
            val size = probeTotal(ctx, url, pageUrl.ifBlank { p.pageUrl })
            if (size == p.totalBytes && pending === p) {
                pending = null
                rebind(ctx, p, url)
            }
        }
    }

    /** Exact size of the file behind [url], from a one-byte range request; -1 when unknown. */
    private fun probeTotal(ctx: Context, url: String, referer: String): Long {
        var current = url
        repeat(6) {
            var conn: HttpURLConnection? = null
            try {
                conn = (vn.tp.yue.core.YueNetBypass.open(URL(current)) as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    connectTimeout = 8_000
                    readTimeout = 8_000
                    setRequestProperty("User-Agent", UserAgentManager.cleanMobileUserAgent(ctx))
                    setRequestProperty("Range", "bytes=0-0")
                    if (referer.isNotEmpty()) setRequestProperty("Referer", referer)
                    if (current.startsWith("https://") &&
                        YueNative.nativeExtractOrigin(current) == YueNative.nativeExtractOrigin(referer)
                    ) {
                        CookieManager.getInstance().getCookie(current)?.takeIf { it.isNotEmpty() }?.let { setRequestProperty("Cookie", it) }
                    }
                }
                val code = conn.responseCode
                if (code in 301..308) {
                    val loc = conn.getHeaderField("Location").orEmpty()
                    if (loc.isEmpty()) return -1L
                    current = URL(URL(current), loc).toString()
                    return@repeat
                }
                return when (code) {
                    206 -> conn.getHeaderField("Content-Range").orEmpty().substringAfterLast('/', "").toLongOrNull() ?: -1L
                    200 -> if (Build.VERSION.SDK_INT >= 24) conn.contentLengthLong else conn.contentLength.toLong()
                    else -> -1L
                }
            } catch (_: Exception) {
                return -1L
            } finally {
                conn?.disconnect()
            }
        }
        return -1L
    }

    /** Points the stopped download at [newUrl] and resumes it from the saved bytes. */
    private fun rebind(ctx: Context, p: Pending, newUrl: String) {
        val rec = DownloadCoordinator.findRecordById(ctx, p.taskId) ?: return
        if (rec.partPath.isNotEmpty()) {
            // Segment table: total, validator, url, segments. The old validator belongs to the old
            // link, so drop it rather than risk a full-file answer to a validated range.
            val meta = YueDownloadService.metaFileFor(ctx, File(rec.partPath))
            runCatching {
                if (meta.isFile) {
                    val lines = meta.readLines(Charsets.UTF_8).toMutableList()
                    if (lines.size >= 4) {
                        lines[1] = ""
                        lines[2] = newUrl.replace('\n', ' ')
                        meta.writeText(lines.joinToString("\n", postfix = "\n"), Charsets.UTF_8)
                    }
                }
            }
        }
        main.post {
            DownloadCoordinator.resumeOrRetryDownload(ctx, rec.copy(url = newUrl, errorCode = 0))
            YueToast.show(ctx, ctx.getString(R.string.download_refresh_found, p.filename), YueToast.Kind.DOWNLOAD)
        }
    }
}
