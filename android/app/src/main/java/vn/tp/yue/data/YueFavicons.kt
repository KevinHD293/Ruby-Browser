package vn.tp.yue.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import vn.tp.yue.nativecore.YueNative
import java.io.File
import java.io.FileOutputStream

/**
 * Small site icons kept on disk (filesDir/favicons/<host>.png) so bookmarks and the new tab
 * page can show them. Saved only from normal tabs; incognito never writes here.
 */
object YueFavicons {
    private const val MAX_PX = 64
    private val mem = object : LruCache<String, Bitmap>(64) {}
    private val missing = HashSet<String>()

    private fun dir(ctx: Context) = File(ctx.filesDir, "favicons")

    private fun keyFor(url: String): String {
        val host = runCatching { YueNative.nativeExtractHost(url) }.getOrDefault("").lowercase().removePrefix("www.")
        return host.replace(Regex("[^a-z0-9.\\-]"), "_").take(120)
    }

    fun save(ctx: Context, url: String, icon: Bitmap?) {
        if (icon == null || icon.width < 8) return
        val key = keyFor(url).ifEmpty { return }
        val scaled = if (icon.width > MAX_PX || icon.height > MAX_PX) {
            Bitmap.createScaledBitmap(icon, MAX_PX, MAX_PX, true)
        } else icon
        val prev = mem.get(key)
        // Pages send the icon more than once; skip a rewrite when the size did not change.
        if (prev != null && prev.width == scaled.width && prev.height == scaled.height) return
        mem.put(key, scaled)
        synchronized(missing) { missing.remove(key) }
        val app = ctx.applicationContext
        Thread {
            runCatching {
                val d = dir(app).apply { mkdirs() }
                val tmp = File(d, "$key.tmp")
                FileOutputStream(tmp).use { scaled.compress(Bitmap.CompressFormat.PNG, 100, it) }
                tmp.renameTo(File(d, "$key.png"))
            }
        }.start()
    }

    /** Reads from memory or disk; null when the site has no saved icon. */
    fun load(ctx: Context, url: String): Bitmap? {
        val key = keyFor(url).ifEmpty { return null }
        mem.get(key)?.let { return it }
        synchronized(missing) { if (key in missing) return null }
        val f = File(dir(ctx), "$key.png")
        val bmp = if (f.isFile) runCatching { BitmapFactory.decodeFile(f.absolutePath) }.getOrNull() else null
        if (bmp != null) mem.put(key, bmp) else synchronized(missing) { missing.add(key) }
        return bmp
    }

    /** Drops icons of sites that are neither bookmarks nor shortcuts (used when history is cleared). */
    fun pruneExcept(ctx: Context, keepUrls: Collection<String>) {
        val keep = keepUrls.map { keyFor(it) }.toHashSet()
        mem.evictAll()
        synchronized(missing) { missing.clear() }
        dir(ctx).listFiles()?.forEach { f -> if (f.name.removeSuffix(".png") !in keep) f.delete() }
    }

    fun clearAll(ctx: Context) {
        mem.evictAll()
        synchronized(missing) { missing.clear() }
        dir(ctx).listFiles()?.forEach { it.delete() }
    }
}
