package vn.tp.yue.core

import android.content.Context
import android.os.Build
import android.webkit.WebView
import java.io.File
import java.io.FileOutputStream
import java.io.PrintWriter
import java.io.StringWriter
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * On-device crash black box (`files/crash/last.txt` + rolling `handled.txt`).
 * Nothing ever leaves the phone unless the user explicitly taps Share.
 */
object YueCrashLog {

    private const val DIR = "crash"
    private const val LAST = "last.txt"
    private const val HANDLED = "handled.txt"
    private const val HANDLED_MAX_BYTES = 24 * 1024L

    @Volatile private var dir: File? = null
    @Volatile private var header: String = ""

    fun install(ctx: Context) {
        if (dir != null) return
        val app = ctx.applicationContext ?: ctx
        val d = File(app.filesDir, DIR)
        if (!d.isDirectory && !d.mkdirs()) return
        dir = d
        header = buildHeader(app)
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching {
                write(File(d, LAST), format("CRASH", t.name, e), append = false)
            }
            prev?.uncaughtException(t, e)
        }
    }

    fun recordHandled(where: String, e: Throwable) {
        val d = dir ?: return
        val f = File(d, HANDLED)
        write(f, format("HANDLED", where, e), append = f.length() < HANDLED_MAX_BYTES)
    }

    fun takePendingReport(ctx: Context): String? {
        val d = dir ?: File(ctx.filesDir, DIR)
        val f = File(d, LAST)
        if (!f.isFile || f.length() == 0L) return null
        var text = runCatching { f.readText(StandardCharsets.UTF_8) }.getOrDefault("")
        val h = File(d, HANDLED)
        if (h.isFile && h.length() > 0L) {
            text += "\n\n--- recent background errors ---\n" + runCatching { h.readText(StandardCharsets.UTF_8) }.getOrDefault("")
        }
        val shown = File(d, "last-shown.txt")
        runCatching { if (shown.exists()) shown.delete() }
        if (!f.renameTo(shown)) runCatching { f.delete() }
        return text.takeIf { it.isNotBlank() }
    }

    private fun format(kind: String, where: String, e: Throwable): String {
        val sw = StringWriter()
        val pw = PrintWriter(sw)
        pw.println("=== $kind ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT).format(Date())} thread=$where")
        pw.println(header)
        e.printStackTrace(pw)
        pw.flush()
        val s = sw.toString()
        return if (s.length > 16_000) s.substring(0, 16_000) + "\n..." else s
    }

    private fun buildHeader(ctx: Context): String = buildString {
        runCatching {
            val pi = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
            @Suppress("DEPRECATION")
            append("Ruby ${pi.versionName} (${if (Build.VERSION.SDK_INT >= 28) pi.longVersionCode else pi.versionCode.toLong()})")
        }.onFailure { append("Ruby ?") }
        append(" | ${Build.MANUFACTURER} ${Build.MODEL} | Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        if (Build.VERSION.SDK_INT >= 26) {
            runCatching {
                WebView.getCurrentWebViewPackage()?.let { append(" | WebView ${it.versionName}") }
            }
        }
    }

    private fun write(f: File, text: String, append: Boolean) {
        runCatching {
            FileOutputStream(f, append).use { out ->
                out.write(text.toByteArray(StandardCharsets.UTF_8))
                out.write('\n'.code)
            }
        }
    }
}
