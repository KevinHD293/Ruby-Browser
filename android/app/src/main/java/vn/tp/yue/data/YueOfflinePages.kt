package vn.tp.yue.data

import android.app.Activity
import android.content.Context
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.webkit.WebView
import android.widget.ImageView
import android.widget.LinearLayout
import vn.tp.yue.R
import vn.tp.yue.nativecore.YueNative
import vn.tp.yue.ui.YueDialogs
import vn.tp.yue.ui.YueIcons
import vn.tp.yue.ui.YueTheme
import vn.tp.yue.ui.YueToast
import java.io.File
import java.nio.charset.StandardCharsets
import java.text.Normalizer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Private offline web archive (`.mht`) library stored under `files/offline_pages/`.
 * Strictly path-jailed via [isOfflineUrl] so normal WebView tabs keep `allowFileAccess = false`.
 */
object YueOfflinePages {

    const val DIR = "offline_pages"
    private const val INDEX = "index.tsv"

    data class Entry(val file: String, val title: String, val url: String, val timeMs: Long)

    fun safeName(title: String?): String {
        val raw = title?.trim().orEmpty().replace('đ', 'd').replace('Đ', 'D')
        val norm = Normalizer.normalize(raw, Normalizer.Form.NFD)
        val sb = StringBuilder()
        for (c in norm) {
            if (sb.length >= 60) break
            when {
                c in 'a'..'z' || c in 'A'..'Z' || c in '0'..'9' -> sb.append(c)
                Character.getType(c) == Character.NON_SPACING_MARK.toInt() -> continue
                sb.isNotEmpty() && sb.last() != '_' -> sb.append('_')
            }
        }
        while (sb.isNotEmpty() && sb.last() == '_') sb.deleteCharAt(sb.length - 1)
        return if (sb.isNotEmpty()) sb.toString() else "page"
    }

    private fun clean(s: String?): String =
        s?.replace('\t', ' ')?.replace('\n', ' ')?.replace('\r', ' ').orEmpty()

    internal fun parseIndex(text: String?): MutableList<Entry> {
        val out = ArrayList<Entry>()
        if (text.isNullOrEmpty()) return out
        for (line in text.split('\n')) {
            val p = line.split('\t')
            if (p.size < 4 || p[0].isEmpty() || p[0].contains('/') || p[0].contains('\\') || p[0].contains("..")) continue
            val t = p[3].trim().toLongOrNull() ?: continue
            out += Entry(p[0], p[1], p[2], t)
        }
        return out
    }

    /** True ONLY for direct `.mht` children inside `dirPath` (no `..`, no nested subdirs). */
    fun isOfflineUrl(dirPath: String?, url: String?): Boolean {
        if (dirPath.isNullOrEmpty() || url.isNullOrEmpty() || !url.startsWith("file://")) return false
        var path = url.removePrefix("file://").substringBefore('?').substringBefore('#')
        val prefix = if (dirPath.endsWith('/')) dirPath else "$dirPath/"
        return path.startsWith(prefix) && !path.contains("..") && !path.contains('\\') &&
            path.endsWith(".mht") && path.indexOf('/', prefix.length) < 0
    }

    fun dir(ctx: Context): File = File(ctx.filesDir, DIR).apply { if (!isDirectory) mkdirs() }

    fun isOfflineUrl(ctx: Context, url: String?): Boolean =
        url != null && url.startsWith("file://") && isOfflineUrl(dir(ctx).absolutePath, url)

    @Synchronized
    fun list(ctx: Context): List<Entry> {
        val d = dir(ctx)
        val idx = File(d, INDEX)
        val raw = runCatching { if (idx.isFile) idx.readText(StandardCharsets.UTF_8) else "" }.getOrDefault("")
        return parseIndex(raw).filter { File(d, it.file).isFile }.sortedByDescending { it.timeMs }
    }

    @Synchronized
    private fun writeIndex(ctx: Context, entries: List<Entry>) {
        val body = entries.joinToString("\n") { "${clean(it.file)}\t${clean(it.title)}\t${clean(it.url)}\t${it.timeMs}" }
        runCatching { File(dir(ctx), INDEX).writeText(body, StandardCharsets.UTF_8) }
    }

    @Synchronized
    fun delete(ctx: Context, entry: Entry) {
        val d = dir(ctx)
        runCatching { File(d, entry.file).delete() }
        val idx = File(d, INDEX)
        val raw = runCatching { if (idx.isFile) idx.readText(StandardCharsets.UTF_8) else "" }.getOrDefault("")
        writeIndex(ctx, parseIndex(raw).filter { it.file != entry.file })
    }

    fun saveOffline(act: Activity, wv: WebView, title: String, url: String) {
        val app = act.applicationContext
        val now = System.currentTimeMillis()
        val name = "${safeName(title)}_$now.mht"
        val target = File(dir(app), name)
        runCatching {
            wv.saveWebArchive(target.absolutePath, false) { saved ->
                if (saved == null || !target.isFile || target.length() == 0L) {
                    runCatching { target.delete() }
                    YueToast.show(act, act.getString(R.string.offline_save_failed), YueToast.Kind.ERROR)
                    return@saveWebArchive
                }
                synchronized(YueOfflinePages) {
                    val idx = File(dir(app), INDEX)
                    val raw = runCatching { if (idx.isFile) idx.readText(StandardCharsets.UTF_8) else "" }.getOrDefault("")
                    val all = parseIndex(raw)
                    all += Entry(name, title.ifBlank { url }, url, now)
                    writeIndex(app, all)
                }
                YueToast.show(act, act.getString(R.string.offline_saved_ok), YueToast.Kind.SUCCESS)
            }
        }.onFailure {
            YueToast.show(act, act.getString(R.string.offline_save_failed), YueToast.Kind.ERROR)
        }
    }

    fun showSavedList(act: Activity, palette: YueTheme.Palette, onOpen: (File) -> Unit) {
        val entries = list(act)
        val col = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        var dlgRef: android.app.Dialog? = null
        if (entries.isEmpty()) {
            col.addView(YueTheme.text(act, act.getString(R.string.offline_pages_empty), 13.5f, palette.textSecondary).apply {
                setPadding(0, YueTheme.dp(act, 8f), 0, YueTheme.dp(act, 8f))
            })
        } else {
            val fmt = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.ROOT)
            for (e in entries) {
                val row = LinearLayout(act).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = YueTheme.ripple(act, palette.bg, 12f, palette.isDark)
                    setPadding(YueTheme.dp(act, 10f), YueTheme.dp(act, 8f), 0, YueTheme.dp(act, 8f))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = YueTheme.dp(act, 6f) }
                }
                val textCol = LinearLayout(act).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(YueTheme.text(act, e.title, 13.5f, palette.textPrimary, medium = true).apply {
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    })
                    addView(YueTheme.text(act, "${fmt.format(Date(e.timeMs))} \u2022 ${YueNative.nativeExtractHost(e.url)}", 11.5f, palette.textSecondary).apply {
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    })
                }
                row.addView(textCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                val delBtn = ImageView(act).apply {
                    scaleType = ImageView.ScaleType.CENTER
                    setImageDrawable(YueIcons.stroke(act, YueIcons.TRASH, palette.textSecondary, 17f))
                    background = YueTheme.ripple(act, 0, 20f, palette.isDark)
                    setOnClickListener {
                        delete(act, e)
                        col.removeView(row)
                    }
                }
                row.addView(delBtn, LinearLayout.LayoutParams(YueTheme.dp(act, 40f), YueTheme.dp(act, 40f)))
                row.setOnClickListener {
                    dlgRef?.dismiss()
                    onOpen(File(dir(act), e.file))
                }
                col.addView(row)
            }
        }
        val body = YueTheme.createScrollView(act, col)
        dlgRef = YueDialogs.showStyledDialog(
            ctx = act,
            palette = palette,
            title = act.getString(R.string.offline_pages_title),
            iconPath = YueIcons.BOOKMARK,
            asBottomSheet = true,
            body = body,
            actions = listOf(YueDialogs.DialogAction(act.getString(R.string.close), YueDialogs.ActionRole.SECONDARY))
        )
    }
}
