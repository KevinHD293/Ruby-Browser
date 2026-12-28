package vn.tp.yue.data

import android.content.Context
import android.content.SharedPreferences
import java.util.Locale

/**
 * Tracks half-watched long videos (>= 3 min, >= 30s watched, 14-day TTL, max 8)
 * for the optional "Continue Watching" shelf on the New Tab Page (normal mode only).
 */
object YueContinueWatching {

    private const val PREFS = "yue_continue_watching"
    private const val K_LIST = "list_v1"
    const val MAX_ITEMS = 8
    const val MIN_DURATION_S = 180.0
    const val MIN_WATCHED_S = 30.0
    const val END_MARGIN_S = 60.0
    const val MAX_AGE_MS = 14L * 24L * 3600L * 1000L

    data class Entry(
        val key: String,
        val url: String,
        val title: String,
        val positionS: Int,
        val durationS: Int,
        val updatedMs: Long
    ) {
        fun progress(): Float = if (durationS > 0) (positionS / durationS.toFloat()).coerceIn(0f, 1f) else 0f
    }

    fun youtubeId(url: String?): String? {
        if (url == null) return null
        val u = url.lowercase(Locale.ROOT)
        if ((!u.contains("youtube.com/") && !u.contains("youtu.be/")) || u.contains("/shorts/")) return null
        val raw = when {
            "?v=" in url -> url.substringAfter("?v=")
            "&v=" in url -> url.substringAfter("&v=")
            "youtu.be/" in u -> url.substring(u.indexOf("youtu.be/") + 9)
            "/embed/" in u -> url.substring(u.indexOf("/embed/") + 7)
            "/live/" in u -> url.substring(u.indexOf("/live/") + 6)
            else -> return null
        }
        val id = raw.takeWhile { it.isLetterOrDigit() || it == '-' || it == '_' }.take(16)
        return id.takeIf { it.length >= 6 }
    }

    fun key(url: String?): String? = youtubeId(url)?.let { "yt:$it" } ?: YueReadingPositions.key(url)

    /** -1: finished (remove) · 0: ignore · 1: keep. */
    fun classify(posS: Double, durS: Double): Int {
        if (durS < MIN_DURATION_S || posS < 0.0) return 0
        if (posS > durS - END_MARGIN_S) return -1
        return if (posS >= MIN_WATCHED_S) 1 else 0
    }

    fun resumeUrl(e: Entry): String {
        val id = youtubeId(e.url) ?: return e.url
        return "https://m.youtube.com/watch?v=$id&t=${(e.positionS - 3).coerceAtLeast(0)}s"
    }

    fun apply(cur: List<Entry>, pageUrl: String, title: String, posS: Double, durS: Double, nowMs: Long): List<Entry>? {
        val k = key(pageUrl) ?: return null
        val kind = classify(posS, durS)
        val old = cur.firstOrNull { it.key == k }
        if (kind == 0 || (kind == -1 && old == null)) return null
        if (kind == 1 && old != null && kotlin.math.abs(old.positionS - posS) < 15.0 && (nowMs - old.updatedMs) < 20_000L) {
            return null
        }
        val out = ArrayList<Entry>(cur.size + 1)
        if (kind == 1) {
            out += Entry(k, pageUrl, title.trim().ifEmpty { old?.title.orEmpty() }, posS.toInt(), durS.toInt(), nowMs)
        }
        for (e in cur) {
            if (e.key != k && (nowMs - e.updatedMs) <= MAX_AGE_MS && out.size < MAX_ITEMS) out += e
        }
        return out
    }

    private fun clean(s: String): String =
        s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ').trim().take(160)

    internal fun encode(list: List<Entry>): String =
        list.joinToString("\n") { "${clean(it.key)}\t${clean(it.url)}\t${clean(it.title)}\t${it.positionS}\t${it.durationS}\t${it.updatedMs}" }

    internal fun decode(raw: String?): List<Entry> {
        if (raw.isNullOrEmpty()) return emptyList()
        val out = ArrayList<Entry>()
        for (line in raw.split('\n')) {
            val p = line.split('\t')
            if (p.size < 6 || p[0].isEmpty() || p[1].isEmpty()) continue
            val pos = p[3].toIntOrNull() ?: continue
            val dur = p[4].toIntOrNull() ?: continue
            val upd = p[5].toLongOrNull() ?: continue
            out += Entry(p[0], p[1], p[2], pos, dur, upd)
        }
        return out
    }

    private fun prefs(ctx: Context): SharedPreferences =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun list(ctx: Context): List<Entry> {
        val now = System.currentTimeMillis()
        return decode(prefs(ctx).getString(K_LIST, "")).filter { (now - it.updatedMs) <= MAX_AGE_MS }
    }

    fun record(ctx: Context, pageUrl: String, title: String, posS: Double, durS: Double) {
        val next = apply(list(ctx), pageUrl, title, posS, durS, System.currentTimeMillis()) ?: return
        prefs(ctx).edit().putString(K_LIST, encode(next)).apply()
    }

    fun remove(ctx: Context, key: String) {
        val kept = list(ctx).filter { it.key != key }
        prefs(ctx).edit().putString(K_LIST, encode(kept)).apply()
    }

    fun clearAll(ctx: Context) {
        prefs(ctx).edit().clear().apply()
    }
}
