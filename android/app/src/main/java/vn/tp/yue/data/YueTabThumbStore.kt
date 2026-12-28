package vn.tp.yue.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Handler
import android.os.Looper
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.Executors

/**
 * Disk-backed tab preview thumbnails (`files/tab_thumbs`, RGB_565 JPEG) for normal tabs only.
 * Incognito tabs NEVER write previews to disk.
 */
object YueTabThumbStore {

    private const val DIR = "tab_thumbs"
    private const val QUALITY = 72
    private val io = Executors.newSingleThreadExecutor { r -> Thread(r, "YueTabThumbIo").apply { isDaemon = true } }
    private val main = Handler(Looper.getMainLooper())

    fun safeName(id: String?): String? {
        if (id.isNullOrEmpty()) return null
        val sb = StringBuilder(id.length)
        for (c in id) {
            if (sb.length >= 64) break
            if (c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' || c == '-' || c == '_') sb.append(c)
        }
        return sb.toString().takeIf { it.isNotEmpty() }
    }

    private fun dir(ctx: Context): File? {
        val d = File(ctx.filesDir, DIR)
        return if (d.isDirectory || d.mkdirs()) d else null
    }

    fun saveThumb(ctx: Context, tabKey: String, bmp: Bitmap?, incognito: Boolean) {
        if (incognito || bmp == null || bmp.isRecycled) return
        val stem = safeName(tabKey) ?: return
        val copy = runCatching { bmp.copy(Bitmap.Config.RGB_565, false) }.getOrNull() ?: return
        val app = ctx.applicationContext
        io.execute {
            val d = dir(app) ?: run { copy.recycle(); return@execute }
            val tmp = File(d, "$stem.t.jpg.tmp")
            val out = File(d, "$stem.t.jpg")
            runCatching {
                FileOutputStream(tmp).use { fos -> copy.compress(Bitmap.CompressFormat.JPEG, QUALITY, fos) }
                tmp.renameTo(out)
            }.onFailure { runCatching { tmp.delete() } }
            copy.recycle()
        }
    }

    fun loadThumbs(ctx: Context, tabKeys: List<String>, onLoaded: (String, Bitmap) -> Unit) {
        if (tabKeys.isEmpty()) return
        val app = ctx.applicationContext
        io.execute {
            val d = File(app.filesDir, DIR)
            if (!d.isDirectory) return@execute
            for (k in tabKeys) {
                val stem = safeName(k) ?: continue
                val f = File(d, "$stem.t.jpg")
                if (!f.isFile) continue
                val opts = BitmapFactory.Options().apply {
                    inPreferredConfig = if (Build.VERSION.SDK_INT >= 26) Bitmap.Config.RGB_565 else Bitmap.Config.ARGB_8888
                }
                val bmp = runCatching { BitmapFactory.decodeFile(f.absolutePath, opts) }.getOrNull() ?: continue
                main.post { onLoaded(k, bmp) }
            }
        }
    }

    fun prune(ctx: Context, liveKeys: Collection<String>) {
        val keep = liveKeys.mapNotNullTo(HashSet()) { safeName(it) }
        val app = ctx.applicationContext
        io.execute {
            val d = File(app.filesDir, DIR)
            d.listFiles()?.forEach { f ->
                val stem = f.name.substringBefore('.')
                if (stem !in keep) runCatching { f.delete() }
            }
        }
    }

    fun keyFor(url: String, tabId: Int): String = "t_${tabId}_${Integer.toHexString(url.hashCode())}"
}
