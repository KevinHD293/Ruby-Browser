package vn.tp.yue.downloads

import android.content.ContentValues
import android.content.Context
import android.media.MediaMuxer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import java.io.File
import java.io.IOException

/**
 * Direct MediaStore Downloads target (`IS_PENDING=1`) for HLS/DASH muxing so a finished video
 * writes straight into the shared Download folder (1x disk instead of temp + copy).
 */
class YueDownloadTarget private constructor(
    private val ctx: Context,
    private val uri: Uri?,
    private val pfd: ParcelFileDescriptor?,
    val fallbackFile: File?
) {
    fun muxer(): MediaMuxer {
        val fd = pfd
        return if (fd != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            MediaMuxer(fd.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        } else {
            MediaMuxer(fallbackFile!!.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        }
    }

    fun length(): Long = pfd?.statSize ?: fallbackFile?.length() ?: 0L

    fun finish(): String {
        val fd = pfd ?: return fallbackFile!!.absolutePath
        fd.close()
        val done = ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }
        ctx.contentResolver.update(uri!!, done, null, null)
        return uri.toString()
    }

    fun discard() {
        val fd = pfd
        if (fd == null) {
            runCatching { fallbackFile?.delete() }
            return
        }
        runCatching { fd.close() }
        runCatching { ctx.contentResolver.delete(uri!!, null, null) }
    }

    companion object {
        @Throws(IOException::class)
        fun create(ctx: Context, name: String, mime: String): YueDownloadTarget {
            val safeName = DownloadCoordinator.sanitizeFileName(name)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val cv = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, safeName)
                    put(MediaStore.Downloads.MIME_TYPE, mime.ifBlank { "video/mp4" })
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val u = runCatching {
                    ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv)
                }.getOrNull()
                if (u != null) {
                    val fd = try {
                        ctx.contentResolver.openFileDescriptor(u, "rw")
                    } catch (e: Exception) {
                        runCatching { ctx.contentResolver.delete(u, null, null) }
                        null
                    }
                    if (fd != null) return YueDownloadTarget(ctx, u, fd, null)
                    runCatching { ctx.contentResolver.delete(u, null, null) }
                }
            }
            val dir = workDir(ctx)
            var out = File(dir, safeName)
            if (out.exists()) {
                val dot = safeName.lastIndexOf('.')
                val stem = if (dot > 0) safeName.substring(0, dot) else safeName
                val ext = if (dot > 0) safeName.substring(dot) else ""
                var idx = 1
                while (out.exists() && idx < 500) {
                    out = File(dir, "$stem ($idx)$ext")
                    idx++
                }
            }
            return YueDownloadTarget(ctx, null, null, out)
        }

        /** Private non-backed-up staging folder for temp video/audio pieces. */
        fun workDir(ctx: Context): File {
            val base = ctx.noBackupFilesDir ?: ctx.filesDir
            return File(base, "downloads").apply { mkdirs() }
        }
    }
}
