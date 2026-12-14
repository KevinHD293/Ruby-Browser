package vn.tp.yue.shields

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * What Shields blocked: per day (30 days), which tracker/ad hosts, and on which sites.
 * Normal windows only; kept in filesDir/shields/stats.json and merged in small batches.
 */
object ShieldsStats {
    private const val KEEP_DAYS = 30
    private const val KEEP_HOSTS = 300

    private val pendingHosts = ConcurrentHashMap<String, AtomicInteger>()
    private val pendingSites = ConcurrentHashMap<String, AtomicInteger>()
    private val pendingToday = AtomicInteger(0)
    private val lock = Any()

    data class Snapshot(
        val days: List<Pair<String, Long>>,
        val topHosts: List<Pair<String, Long>>,
        val topSites: List<Pair<String, Long>>
    )

    private fun file(ctx: Context) = File(ctx.filesDir, "shields/stats.json")
    private fun today() = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    fun record(reqHost: String, pageHost: String) {
        val h = reqHost.lowercase().removePrefix("www.")
        if (h.isNotEmpty()) pendingHosts.computeIfAbsent(h) { AtomicInteger(0) }.incrementAndGet()
        val p = pageHost.lowercase().removePrefix("www.")
        if (p.isNotEmpty()) pendingSites.computeIfAbsent(p) { AtomicInteger(0) }.incrementAndGet()
        pendingToday.incrementAndGet()
    }

    /** Merges what was counted since the last call into the file. Call off the main thread. */
    fun flush(ctx: Context) {
        val n = pendingToday.getAndSet(0)
        if (n == 0) return
        val hosts = drain(pendingHosts)
        val sites = drain(pendingSites)
        synchronized(lock) {
            val root = read(ctx)
            val days = root.optJSONObject("days") ?: JSONObject()
            val day = today()
            days.put(day, days.optLong(day) + n)
            root.put("days", trim(days, KEEP_DAYS, byKey = true))
            root.put("hosts", trim(merge(root.optJSONObject("hosts"), hosts), KEEP_HOSTS, byKey = false))
            root.put("sites", trim(merge(root.optJSONObject("sites"), sites), KEEP_HOSTS, byKey = false))
            runCatching {
                val f = file(ctx).apply { parentFile?.mkdirs() }
                val tmp = File(f.parentFile, "stats.json.tmp")
                tmp.writeText(root.toString(), Charsets.UTF_8)
                tmp.renameTo(f)
            }
        }
    }

    fun load(ctx: Context): Snapshot {
        flush(ctx)
        val root = synchronized(lock) { read(ctx) }
        fun pairs(o: JSONObject?): List<Pair<String, Long>> =
            o?.keys()?.asSequence()?.map { it to o.optLong(it) }?.toList().orEmpty()
        return Snapshot(
            days = pairs(root.optJSONObject("days")).sortedBy { it.first },
            topHosts = pairs(root.optJSONObject("hosts")).sortedByDescending { it.second }.take(10),
            topSites = pairs(root.optJSONObject("sites")).sortedByDescending { it.second }.take(10)
        )
    }

    fun reset(ctx: Context) {
        pendingHosts.clear()
        pendingSites.clear()
        pendingToday.set(0)
        synchronized(lock) { file(ctx).delete() }
    }

    private fun read(ctx: Context): JSONObject = runCatching {
        val f = file(ctx)
        if (f.isFile) JSONObject(f.readText(Charsets.UTF_8)) else JSONObject()
    }.getOrDefault(JSONObject())

    private fun drain(m: ConcurrentHashMap<String, AtomicInteger>): Map<String, Int> {
        val out = HashMap<String, Int>()
        for (k in m.keys.toList()) {
            val v = m.remove(k)?.get() ?: 0
            if (v > 0) out[k] = v
        }
        return out
    }

    private fun merge(base: JSONObject?, add: Map<String, Int>): JSONObject {
        val o = base ?: JSONObject()
        for ((k, v) in add) o.put(k, o.optLong(k) + v)
        return o
    }

    /** Keeps the newest days (byKey) or the biggest counts. */
    private fun trim(o: JSONObject, keep: Int, byKey: Boolean): JSONObject {
        val all = o.keys().asSequence().map { it to o.optLong(it) }.toList()
        if (all.size <= keep) return o
        val kept = if (byKey) all.sortedByDescending { it.first }.take(keep) else all.sortedByDescending { it.second }.take(keep)
        return JSONObject().apply { kept.forEach { put(it.first, it.second) } }
    }
}
