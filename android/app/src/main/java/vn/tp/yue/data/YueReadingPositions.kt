package vn.tp.yue.data

import android.content.Context
import android.content.SharedPreferences

/**
 * Remembers reading scroll position (permille of document height) per URL for 30 days (max 300).
 * Normal tabs only; strips fragments and common tracking query parameters.
 */
object YueReadingPositions {

    private const val PREFS = "yue_reading_positions"
    const val MAX_ITEMS = 300
    const val MAX_AGE_MS = 30L * 24L * 3600L * 1000L
    const val MIN_PERMILLE = 60
    const val MAX_PERMILLE = 985

    fun key(url: String?): String? {
        if (url == null) return null
        var u = url.trim().substringBefore('#')
        if ((!u.startsWith("http://") && !u.startsWith("https://")) || u.length > 1500) return null
        val q = u.indexOf('?')
        if (q >= 0) {
            val kept = u.substring(q + 1).split('&').filter { p ->
                val n = p.substringBefore('=')
                p.isNotEmpty() && !n.startsWith("utm_") && n != "fbclid" && n != "gclid" && n != "t"
            }
            u = if (kept.isEmpty()) u.substring(0, q) else "${u.substring(0, q)}?${kept.joinToString("&")}"
        }
        return u
    }

    fun encode(permille: Int, timeMs: Long): String = "${permille.coerceIn(0, 1000)}|$timeMs"

    fun decode(v: String?): LongArray? {
        val bar = v?.indexOf('|') ?: -1
        if (bar <= 0) return null
        val p = v!!.substring(0, bar).toLongOrNull() ?: return null
        val t = v.substring(bar + 1).toLongOrNull() ?: return null
        return longArrayOf(p, t)
    }

    fun worthResuming(permille: Int, savedAtMs: Long, nowMs: Long): Boolean =
        permille in MIN_PERMILLE..MAX_PERMILLE && savedAtMs > 0L && nowMs >= savedAtMs && (nowMs - savedAtMs) <= MAX_AGE_MS

    private fun prefs(ctx: Context): SharedPreferences =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun save(ctx: Context, url: String?, permille: Int) {
        val k = key(url) ?: return
        if (permille < 0) return
        val p = prefs(ctx)
        val ed = p.edit()
        if (permille < MIN_PERMILLE) {
            ed.remove(k)
        } else {
            ed.putString(k, encode(permille.coerceAtMost(1000), System.currentTimeMillis()))
        }
        val all = p.all
        if (all.size > MAX_ITEMS) {
            var oldestKey: String? = null
            var oldestAt = Long.MAX_VALUE
            for ((ek, ev) in all) {
                val at = decode(ev?.toString())?.getOrNull(1) ?: 0L
                if (at < oldestAt) { oldestAt = at; oldestKey = ek }
            }
            if (oldestKey != null && oldestKey != k) ed.remove(oldestKey)
        }
        ed.apply()
    }

    fun lookup(ctx: Context, url: String?): Int {
        val k = key(url) ?: return -1
        val d = decode(prefs(ctx).getString(k, null)) ?: return -1
        return if (worthResuming(d[0].toInt(), d[1], System.currentTimeMillis())) d[0].toInt() else -1
    }

    fun clearAll(ctx: Context) {
        prefs(ctx).edit().clear().apply()
    }

    fun resumeScript(permille: Int): String {
        val frac = permille.coerceIn(0, 1000) / 1000f
        return "(function(f){var n=0;function go(){try{var se=document.scrollingElement||document.documentElement;" +
            "var ih=window.innerHeight||0,sh=se.scrollHeight-ih;" +
            "if((window.scrollY||se.scrollTop||0)>ih*0.3)return;" +
            "if(sh<ih*0.5){if(++n<6)setTimeout(go,400);return;}" +
            "window.scrollTo(0,Math.round(sh*f));}catch(e){}}setTimeout(go,300);})($frac);"
    }
}
