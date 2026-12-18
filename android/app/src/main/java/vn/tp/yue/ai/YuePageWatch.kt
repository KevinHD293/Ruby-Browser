package vn.tp.yue.ai

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import vn.tp.yue.R
import vn.tp.yue.core.YueBrowserActivity
import vn.tp.yue.data.YueDbHelper
import java.text.Normalizer
import java.util.Locale

/**
 * "Báo anh khi trang này có chương mới": Yue rereads a page every few hours in the background and
 * notifies only when new text shows up (or new text with the user's keyword). No AI request is made.
 *
 * A page is kept as the hashes of its text lines. Lines that change on every visit (times like
 * "5 phút trước", view counters) are ignored, and a check where most of the page differs is taken
 * as a layout change rather than news.
 */
object YuePageWatch {

    data class Watch(
        val id: Long,
        val url: String,
        val title: String,
        val keyword: String,
        val everyHours: Int,
        val lastCheckMs: Long,
        val lastChangeMs: Long,
        val lastChangeText: String,
        val failCount: Int
    )

    /** What one check found; [newLines] are the lines worth telling the user about. */
    data class Diff(val baseline: Boolean, val newLines: List<String>, val relayout: Boolean)

    const val CHANNEL = "ayue_page_watch"
    const val MAX_WATCHES = 20
    private const val JOB_ID = 0x5A7C
    private const val NOTIF_BASE = 0x5A1000
    private const val MAX_LINES = 600
    private const val MAX_PER_RUN = 6
    private const val MIN_LINE = 16
    private const val RELAYOUT_SHARE = 0.7

    private val SPLIT_RE = Regex("\\n+|(?<=[.!?…])\\s+")
    private val NOISE_RE = Regex(
        "(?i)(\\d+\\s*(giây|phút|giờ|ngày|tuần|tháng|năm)\\s*trước|\\d+\\s*(seconds?|minutes?|mins?|hours?|days?|weeks?)\\s*ago|vừa xong|just now|" +
            "lượt xem|lượt thích|bình luận|views?|likes?|comments?|followers?|người theo dõi|đang xem|online|©|copyright)"
    )

    fun add(ctx: Context, url: String, title: String, keyword: String, everyHours: Int, firstText: String?): Watch? {
        if (list(ctx).size >= MAX_WATCHES) return null
        val hours = everyHours.coerceIn(1, 24)
        val now = System.currentTimeMillis()
        val cv = ContentValues().apply {
            put("url", url)
            put("title", title.take(120))
            put("keyword", keyword.trim().take(60))
            put("every_hours", hours)
            put("line_hashes", firstText?.let { encode(hashes(lines(it))) }.orEmpty())
            put("last_check_ms", if (firstText != null) now else 0L)
            put("created_ms", now)
        }
        val id = db(ctx).writableDatabase.insert("page_watches", null, cv)
        if (id <= 0) return null
        scheduleJob(ctx)
        return get(ctx, id)
    }

    fun list(ctx: Context): List<Watch> = query(ctx, null, null)

    fun get(ctx: Context, id: Long): Watch? = query(ctx, "id = ?", arrayOf(id.toString())).firstOrNull()

    fun findByUrl(ctx: Context, url: String): Watch? = query(ctx, "url = ?", arrayOf(url)).firstOrNull()

    fun remove(ctx: Context, id: Long): Boolean {
        val ok = db(ctx).writableDatabase.delete("page_watches", "id = ?", arrayOf(id.toString())) > 0
        if (list(ctx).isEmpty()) cancelJob(ctx)
        return ok
    }

    private fun query(ctx: Context, where: String?, args: Array<String>?): List<Watch> {
        val out = ArrayList<Watch>()
        db(ctx).readableDatabase.query(
            "page_watches",
            arrayOf("id", "url", "title", "keyword", "every_hours", "last_check_ms", "last_change_ms", "last_change_text", "fail_count"),
            where, args, null, null, "created_ms ASC"
        ).use { c ->
            while (c.moveToNext()) {
                out.add(Watch(c.getLong(0), c.getString(1), c.getString(2), c.getString(3), c.getInt(4), c.getLong(5), c.getLong(6), c.getString(7), c.getInt(8)))
            }
        }
        return out
    }

    // region diff (pure, unit-tested)

    fun lines(text: String): List<String> =
        text.split(SPLIT_RE).asSequence()
            .map { it.replace(Regex("\\s+"), " ").trim() }
            .filter { it.length >= MIN_LINE && !NOISE_RE.containsMatchIn(it) }
            .distinct()
            .take(MAX_LINES)
            .toList()

    fun fold(s: String): String =
        Normalizer.normalize(s.lowercase(Locale.ROOT), Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .replace('đ', 'd')

    /** 64-bit FNV-1a of the folded line. */
    fun hash(line: String): Long {
        var h = -0x340d631b7bdddcdbL
        for (ch in fold(line)) {
            h = h xor ch.code.toLong()
            h *= 0x100000001b3L
        }
        return h
    }

    fun hashes(lines: List<String>): List<Long> = lines.map { hash(it) }

    fun encode(h: List<Long>): String = h.joinToString(",") { java.lang.Long.toHexString(it) }

    fun decode(s: String): Set<Long> =
        if (s.isBlank()) emptySet() else s.split(',').mapNotNull { runCatching { java.lang.Long.parseUnsignedLong(it, 16) }.getOrNull() }.toSet()

    fun diff(old: Set<Long>, current: List<String>, keyword: String): Diff {
        if (old.isEmpty()) return Diff(baseline = true, newLines = emptyList(), relayout = false)
        if (current.isEmpty()) return Diff(false, emptyList(), false)
        val fresh = current.filter { hash(it) !in old }
        if (fresh.size > current.size * RELAYOUT_SHARE && current.size >= 8) return Diff(false, emptyList(), relayout = true)
        val k = fold(keyword.trim())
        val worth = if (k.isNotEmpty()) fresh.filter { fold(it).contains(k) } else fresh
        if (k.isEmpty() && worth.sumOf { it.length } < 40) return Diff(false, emptyList(), false)
        return Diff(false, worth, false)
    }

    // endregion

    /** Runs in [YuePageWatchJob]; reads the pages that are due and notifies about changes. */
    fun runDue(ctx: Context, reader: (String) -> String?) {
        val now = System.currentTimeMillis()
        val due = list(ctx)
            .filter { now - it.lastCheckMs >= it.everyHours * 3_600_000L - 5 * 60_000L }
            .sortedBy { it.lastCheckMs }
            .take(MAX_PER_RUN)
        for (w in due) {
            val text = runCatching { reader(w.url) }.getOrNull()
            val cv = ContentValues().apply { put("last_check_ms", System.currentTimeMillis()) }
            if (text.isNullOrBlank()) {
                cv.put("fail_count", w.failCount + 1)
            } else {
                val cur = lines(text)
                val old = decode(loadHashes(ctx, w.id))
                val d = diff(old, cur, w.keyword)
                cv.put("fail_count", 0)
                // The stored page always follows the latest read, so a change is reported once.
                if (cur.isNotEmpty()) cv.put("line_hashes", encode(hashes(cur)))
                if (d.newLines.isNotEmpty()) {
                    val summary = d.newLines.first().take(200)
                    cv.put("last_change_ms", System.currentTimeMillis())
                    cv.put("last_change_text", summary)
                    notifyChange(ctx, w, d.newLines)
                }
            }
            db(ctx).writableDatabase.update("page_watches", cv, "id = ?", arrayOf(w.id.toString()))
        }
    }

    private fun loadHashes(ctx: Context, id: Long): String =
        db(ctx).readableDatabase.rawQuery("SELECT line_hashes FROM page_watches WHERE id = ?", arrayOf(id.toString())).use { c ->
            if (c.moveToFirst()) c.getString(0) else ""
        }

    private fun notifyChange(ctx: Context, w: Watch, newLines: List<String>) {
        ensureChannel(ctx)
        val name = w.title.ifBlank { Uri.parse(w.url).host ?: w.url }
        val open = PendingIntent.getActivity(
            ctx, NOTIF_BASE + w.id.toInt(),
            Intent(ctx, YueBrowserActivity::class.java).apply {
                action = Intent.ACTION_VIEW
                data = Uri.parse(w.url)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val body = newLines.take(4).joinToString("\n") { "• " + it.take(160) }
        @Suppress("DEPRECATION")
        val b = if (Build.VERSION.SDK_INT >= 26) android.app.Notification.Builder(ctx, CHANNEL) else android.app.Notification.Builder(ctx)
        b.setSmallIcon(R.drawable.ic_stat_yue)
            .setContentTitle(ctx.getString(R.string.ai_watch_changed, name))
            .setContentText(newLines.first().take(160))
            .setStyle(android.app.Notification.BigTextStyle().bigText(body))
            .setContentIntent(open)
            .setAutoCancel(true)
        runCatching { ctx.getSystemService(NotificationManager::class.java).notify(NOTIF_BASE + w.id.toInt(), b.build()) }
    }

    private fun ensureChannel(ctx: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) != null) return
        nm.createNotificationChannel(NotificationChannel(CHANNEL, ctx.getString(R.string.ai_watch_channel), NotificationManager.IMPORTANCE_DEFAULT))
    }

    /** Hourly while any page is watched; each watch keeps its own interval. Needs a network. */
    fun scheduleJob(ctx: Context) {
        val js = ctx.getSystemService(JobScheduler::class.java) ?: return
        if (js.getPendingJob(JOB_ID) != null) return
        val info = JobInfo.Builder(JOB_ID, ComponentName(ctx, YuePageWatchJob::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
            .setPeriodic(60 * 60_000L)
            .setPersisted(true)
            .build()
        runCatching { js.schedule(info) }
    }

    fun cancelJob(ctx: Context) {
        ctx.getSystemService(JobScheduler::class.java)?.cancel(JOB_ID)
    }

    @Volatile private var helper: YueDbHelper? = null
    private fun db(ctx: Context): YueDbHelper =
        helper ?: synchronized(this) { helper ?: YueDbHelper(ctx.applicationContext).also { helper = it } }
}
