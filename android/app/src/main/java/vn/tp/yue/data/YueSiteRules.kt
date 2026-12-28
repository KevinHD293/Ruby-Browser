package vn.tp.yue.data

import android.content.Context
import android.content.SharedPreferences
import vn.tp.yue.core.YuePlayerGuard
import vn.tp.yue.nativecore.YueNative

/**
 * Per-registrable-domain browser rules persisted across sessions (normal mode only).
 * Incognito keeps changes strictly in memory for the current session.
 * Covers: `textZoom` (70-200%), `darkOverride`, `alwaysTranslate`, and opt-in `stripXRequestedWith`.
 */
object YueSiteRules {

    private const val PREFS = "yue_site_rules"
    private const val K_ZOOM = "zoom_map"
    private const val K_DARK = "dark_map"
    private const val K_ALWAYS_TR = "always_tr_set"
    private const val K_STRIP_XRW = "strip_xrw_set"
    const val MAX_SITES = 500
    const val ZOOM_MIN = 70
    const val ZOOM_MAX = 200
    const val ZOOM_STEP = 10

    private var zoomMap: MutableMap<String, Int>? = null
    private var darkMap: MutableMap<String, Int>? = null
    private var alwaysTrSet: MutableSet<String>? = null
    private var stripXrwSet: MutableSet<String>? = null

    fun siteKey(url: String?): String {
        if (url == null || (!url.startsWith("http://", true) && !url.startsWith("https://", true))) return ""
        val host = YueNative.nativeExtractHost(url).lowercase()
        if (host.isEmpty()) return ""
        return YuePlayerGuard.siteOf(host)
    }

    fun clampZoom(z: Int): Int = z.coerceIn(ZOOM_MIN, ZOOM_MAX)

    fun stepZoom(cur: Int, dir: Int): Int {
        val base = Math.round(cur / ZOOM_STEP.toFloat()) * ZOOM_STEP
        return clampZoom(base + if (dir > 0) ZOOM_STEP else -ZOOM_STEP)
    }

    private fun prefs(ctx: Context): SharedPreferences =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @Synchronized
    private fun ensureLoaded(ctx: Context?) {
        if (zoomMap != null && darkMap != null && alwaysTrSet != null && stripXrwSet != null) return
        if (ctx == null) {
            if (zoomMap == null) zoomMap = HashMap()
            if (darkMap == null) darkMap = HashMap()
            if (alwaysTrSet == null) alwaysTrSet = HashSet()
            if (stripXrwSet == null) stripXrwSet = HashSet()
            return
        }
        val p = prefs(ctx)
        if (zoomMap == null) zoomMap = parseIntMap(p.getStringSet(K_ZOOM, emptySet()))
        if (darkMap == null) darkMap = parseIntMap(p.getStringSet(K_DARK, emptySet()))
        if (alwaysTrSet == null) alwaysTrSet = HashSet(p.getStringSet(K_ALWAYS_TR, emptySet()).orEmpty())
        if (stripXrwSet == null) stripXrwSet = HashSet(p.getStringSet(K_STRIP_XRW, emptySet()).orEmpty())
    }

    fun textZoom(ctx: Context?, url: String?): Int {
        ensureLoaded(ctx)
        val k = siteKey(url)
        return if (k.isEmpty()) 100 else clampZoom(zoomMap?.get(k) ?: 100)
    }

    fun setTextZoom(ctx: Context?, url: String?, value: Int, incognito: Boolean = false) {
        ensureLoaded(ctx)
        val k = siteKey(url)
        if (k.isEmpty()) return
        val m = zoomMap!!
        if (value == 100) m.remove(k)
        else if (m.size < MAX_SITES || k in m) m[k] = clampZoom(value)
        if (!incognito && ctx != null) prefs(ctx).edit().putStringSet(K_ZOOM, encodeIntMap(m)).apply()
    }

    fun darkOverride(ctx: Context?, url: String?): Boolean? {
        ensureLoaded(ctx)
        val k = siteKey(url)
        if (k.isEmpty()) return null
        val v = darkMap?.get(k) ?: return null
        return v != 0
    }

    fun effectiveDark(override: Boolean?, global: Boolean): Boolean = override ?: global

    fun setDark(ctx: Context?, url: String?, on: Boolean, global: Boolean, incognito: Boolean = false) {
        ensureLoaded(ctx)
        val k = siteKey(url)
        if (k.isEmpty()) return
        val m = darkMap!!
        if (on == global) m.remove(k)
        else if (m.size < MAX_SITES || k in m) m[k] = if (on) 1 else 0
        if (!incognito && ctx != null) prefs(ctx).edit().putStringSet(K_DARK, encodeIntMap(m)).apply()
    }

    fun isAlwaysTranslate(ctx: Context?, url: String?): Boolean {
        ensureLoaded(ctx)
        val k = siteKey(url)
        return k.isNotEmpty() && k in alwaysTrSet!!
    }

    fun setAlwaysTranslate(ctx: Context?, url: String?, on: Boolean, incognito: Boolean = false) {
        ensureLoaded(ctx)
        val k = siteKey(url)
        if (k.isEmpty()) return
        val s = alwaysTrSet!!
        val changed = if (on) (s.size < MAX_SITES && s.add(k)) else s.remove(k)
        if (changed && !incognito && ctx != null) prefs(ctx).edit().putStringSet(K_ALWAYS_TR, HashSet(s)).apply()
    }

    /** Opt-in per-site X-Requested-With stripping (e.g. for STV error 4005). Default OFF. */
    fun isStripXRequestedWith(ctx: Context?, urlOrHost: String?): Boolean {
        ensureLoaded(ctx)
        val raw = urlOrHost?.trim().orEmpty()
        if (raw.isEmpty()) return false
        val k = if ("://" in raw) siteKey(raw) else YuePlayerGuard.siteOf(raw.lowercase())
        return k.isNotEmpty() && k in stripXrwSet!!
    }

    fun setStripXRequestedWith(ctx: Context?, url: String?, on: Boolean, incognito: Boolean = false) {
        ensureLoaded(ctx)
        val k = siteKey(url)
        if (k.isEmpty()) return
        val s = stripXrwSet!!
        val changed = if (on) (s.size < MAX_SITES && s.add(k)) else s.remove(k)
        if (changed && !incognito && ctx != null) prefs(ctx).edit().putStringSet(K_STRIP_XRW, HashSet(s)).apply()
    }

    @Synchronized
    fun count(ctx: Context?): Int {
        ensureLoaded(ctx)
        val keys = HashSet<String>()
        keys.addAll(zoomMap!!.keys)
        keys.addAll(darkMap!!.keys)
        keys.addAll(alwaysTrSet!!)
        keys.addAll(stripXrwSet!!)
        return keys.size
    }

    @Synchronized
    fun clearAll(ctx: Context?) {
        zoomMap = HashMap()
        darkMap = HashMap()
        alwaysTrSet = HashSet()
        stripXrwSet = HashSet()
        ctx?.let { prefs(it).edit().clear().apply() }
    }

    @Synchronized
    internal fun resetForTest() {
        zoomMap = HashMap()
        darkMap = HashMap()
        alwaysTrSet = HashSet()
        stripXrwSet = HashSet()
    }

    internal fun parseIntMap(entries: Set<String>?): MutableMap<String, Int> {
        val out = HashMap<String, Int>()
        entries?.forEach { e ->
            val eq = e.lastIndexOf('=')
            if (eq > 0) e.substring(eq + 1).toIntOrNull()?.let { out[e.substring(0, eq)] = it }
        }
        return out
    }

    internal fun encodeIntMap(m: Map<String, Int>): Set<String> =
        m.entries.mapTo(HashSet()) { "${it.key}=${it.value}" }
}
