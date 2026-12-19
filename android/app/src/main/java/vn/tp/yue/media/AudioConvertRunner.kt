package vn.tp.yue.media

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import vn.tp.yue.R
import vn.tp.yue.data.YuePrefsClient
import vn.tp.yue.downloads.DownloadCoordinator
import vn.tp.yue.ui.YueToast
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Background runner for extracting `.m4a` audio tracks and converting downloaded media to `.mp3`.
 * Publishes finished files to `Music/Yue` and registers them inside Yue's Downloads list.
 */
object AudioConvertRunner {

    private const val CHANNEL_ID = "yue_media_convert"
    private val exec = Executors.newSingleThreadExecutor()
    private val notifSeq = AtomicInteger(8200)
    private val mainHandler = Handler(Looper.getMainLooper())

    fun extractM4aFromUri(
        ctx: Context,
        inputUri: Uri,
        sourceFilename: String,
        incognito: Boolean = false,
        onDone: (() -> Unit)? = null
    ) {
        val app = ctx.applicationContext
        val outName = MediaAudioTool.replaceExtension(sourceFilename, "m4a")
        val notifId = notifSeq.incrementAndGet()
        ensureChannel(app)
        mainHandler.post { YueToast.show(app, app.getString(R.string.media_convert_started)) }
        exec.execute {
            val tmpOut = File(app.cacheDir, "conv_${System.currentTimeMillis()}.m4a")
            try {
                val res = MediaAudioTool.extractAudioToM4a(app, inputUri, tmpOut) { pct ->
                    postProgress(app, notifId, outName, pct)
                }
                when (res.status) {
                    MediaAudioTool.Status.OK -> {
                        publishResult(app, notifId, tmpOut, outName, "audio/mp4", incognito, onDone)
                    }
                    MediaAudioTool.Status.NO_AUDIO_TRACK -> {
                        cancelNotif(app, notifId)
                        mainHandler.post { YueToast.show(app, app.getString(R.string.media_convert_no_audio), YueToast.Kind.ERROR) }
                    }
                    MediaAudioTool.Status.UNSUPPORTED_CONTAINER -> {
                        cancelNotif(app, notifId)
                        mainHandler.post { YueToast.show(app, app.getString(R.string.media_convert_unsupported), YueToast.Kind.ERROR) }
                    }
                    MediaAudioTool.Status.FAILED -> {
                        cancelNotif(app, notifId)
                        mainHandler.post { YueToast.show(app, app.getString(R.string.media_convert_failed), YueToast.Kind.ERROR) }
                    }
                }
            } finally {
                runCatching { if (tmpOut.exists()) tmpOut.delete() }
            }
        }
    }

    fun convertToMp3FromUri(
        ctx: Context,
        inputUri: Uri,
        sourceFilename: String,
        bitrateKbps: Int = Mp3Transcoder.DEFAULT_BITRATE_KBPS,
        incognito: Boolean = false,
        onDone: (() -> Unit)? = null
    ) {
        val app = ctx.applicationContext
        val outName = MediaAudioTool.replaceExtension(sourceFilename, "mp3")
        val notifId = notifSeq.incrementAndGet()
        ensureChannel(app)
        mainHandler.post { YueToast.show(app, app.getString(R.string.media_convert_started)) }
        exec.execute {
            val tmpOut = File(app.cacheDir, "conv_${System.currentTimeMillis()}.mp3")
            try {
                val res = Mp3Transcoder.convertToMp3(app, inputUri, tmpOut, bitrateKbps) { pct ->
                    postProgress(app, notifId, outName, pct)
                }
                handleMp3Result(app, notifId, tmpOut, outName, res, incognito, onDone)
            } finally {
                runCatching { if (tmpOut.exists()) tmpOut.delete() }
            }
        }
    }

    fun remuxOpusFromUri(
        ctx: Context,
        inputUri: Uri,
        sourceFilename: String,
        incognito: Boolean = false,
        onDone: (() -> Unit)? = null
    ) {
        val app = ctx.applicationContext
        val outName = MediaAudioTool.replaceExtension(sourceFilename, "opus")
        val title = outName.substringBeforeLast('.')
        val notifId = notifSeq.incrementAndGet()
        ensureChannel(app)
        mainHandler.post { YueToast.show(app, app.getString(R.string.media_convert_started)) }
        exec.execute {
            val tmpOut = File(app.cacheDir, "conv_${System.currentTimeMillis()}.opus")
            try {
                val res = OpusOggMuxer.remuxWebmToOggOpus(app, inputUri, tmpOut, title) { pct ->
                    postProgress(app, notifId, outName, pct)
                }
                when (res.status) {
                    OpusOggMuxer.Status.OK -> publishResult(app, notifId, tmpOut, outName, "audio/opus", incognito, onDone)
                    OpusOggMuxer.Status.NOT_OPUS -> {
                        cancelNotif(app, notifId)
                        mainHandler.post { YueToast.show(app, app.getString(R.string.media_convert_not_opus), YueToast.Kind.ERROR) }
                    }
                    OpusOggMuxer.Status.FAILED -> {
                        cancelNotif(app, notifId)
                        mainHandler.post { YueToast.show(app, app.getString(R.string.media_convert_failed), YueToast.Kind.ERROR) }
                    }
                }
            } finally {
                runCatching { if (tmpOut.exists()) tmpOut.delete() }
            }
        }
    }

    /** Blocking lossless remux used by YueDownloadService when a `.opus` download arrives in a WebM wrapper. */
    fun remuxOpusAndPublish(
        app: Context,
        srcFile: File,
        sourceFilename: String
    ): Triple<Uri, Long, String>? {
        val outName = MediaAudioTool.replaceExtension(sourceFilename, "opus")
        val title = outName.substringBeforeLast('.')
        val tmpOut = File(app.cacheDir, "remux_${System.currentTimeMillis()}.opus")
        return try {
            val res = OpusOggMuxer.remuxWebmToOggOpus(srcFile, tmpOut, title)
            if (res.status == OpusOggMuxer.Status.OK && tmpOut.exists()) {
                val exported = DownloadCoordinator.exportAudioFileToMusic(app, tmpOut, outName, "audio/opus")
                if (exported != null) {
                    mainHandler.post {
                        YueToast.show(app, app.getString(R.string.media_convert_done, exported.third), YueToast.Kind.SUCCESS)
                    }
                }
                exported
            } else {
                null
            }
        } finally {
            runCatching { if (tmpOut.exists()) tmpOut.delete() }
        }
    }

    /** Blocking helper used by YueDownloadService when `EXTRA_CONVERT_MP3` is set on a downloaded file. */
    fun convertFileToMp3AndPublish(
        app: Context,
        srcFile: File,
        sourceFilename: String,
        incognito: Boolean
    ): Triple<Uri, Long, String>? {
        val outName = MediaAudioTool.replaceExtension(sourceFilename, "mp3")
        val notifId = notifSeq.incrementAndGet()
        ensureChannel(app)
        val tmpOut = File(app.cacheDir, "conv_${System.currentTimeMillis()}.mp3")
        return try {
            val res = Mp3Transcoder.convertToMp3(srcFile, tmpOut, Mp3Transcoder.DEFAULT_BITRATE_KBPS) { pct ->
                postProgress(app, notifId, outName, pct)
            }
            if (res.status == Mp3Transcoder.Status.OK && tmpOut.exists()) {
                val exported = DownloadCoordinator.exportAudioFileToMusic(app, tmpOut, outName, "audio/mpeg")
                cancelNotif(app, notifId)
                if (exported != null) {
                    val (_, _, finalName) = exported
                    mainHandler.post {
                        YueToast.show(app, app.getString(R.string.media_convert_done, finalName), YueToast.Kind.SUCCESS)
                    }
                }
                exported
            } else {
                cancelNotif(app, notifId)
                mainHandler.post { YueToast.show(app, app.getString(R.string.media_convert_failed), YueToast.Kind.ERROR) }
                null
            }
        } finally {
            runCatching { if (tmpOut.exists()) tmpOut.delete() }
        }
    }

    private fun handleMp3Result(
        app: Context,
        notifId: Int,
        tmpOut: File,
        outName: String,
        res: Mp3Transcoder.ConvertResult,
        incognito: Boolean,
        onDone: (() -> Unit)?
    ) {
        when (res.status) {
            Mp3Transcoder.Status.OK -> publishResult(app, notifId, tmpOut, outName, "audio/mpeg", incognito, onDone)
            Mp3Transcoder.Status.NO_AUDIO_TRACK -> {
                cancelNotif(app, notifId)
                mainHandler.post { YueToast.show(app, app.getString(R.string.media_convert_no_audio), YueToast.Kind.ERROR) }
            }
            Mp3Transcoder.Status.CANCELLED -> cancelNotif(app, notifId)
            Mp3Transcoder.Status.UNSUPPORTED_CODEC, Mp3Transcoder.Status.FAILED -> {
                cancelNotif(app, notifId)
                mainHandler.post { YueToast.show(app, app.getString(R.string.media_convert_failed), YueToast.Kind.ERROR) }
            }
        }
    }

    private fun publishResult(
        app: Context,
        notifId: Int,
        tmpOut: File,
        outName: String,
        mime: String,
        incognito: Boolean,
        onDone: (() -> Unit)?
    ) {
        val exported = DownloadCoordinator.exportAudioFileToMusic(app, tmpOut, outName, mime)
        cancelNotif(app, notifId)
        if (exported == null) {
            mainHandler.post { YueToast.show(app, app.getString(R.string.media_convert_failed), YueToast.Kind.ERROR) }
            return
        }
        val (uri, bytes, finalName) = exported
        val rec = YuePrefsClient.DownloadRecord(
            externalId = System.currentTimeMillis(),
            filename = finalName,
            url = "",
            localUri = uri.toString(),
            mimeType = mime,
            totalBytes = bytes,
            downloadedBytes = bytes,
            status = DownloadCoordinator.STATUS_COMPLETED,
            isHls = false
        )
        DownloadCoordinator.recordOrUpsert(app, rec, incognito)
        mainHandler.post {
            YueToast.show(app, app.getString(R.string.media_convert_done, finalName), YueToast.Kind.SUCCESS)
            onDone?.invoke()
        }
    }

    private fun ensureChannel(ctx: Context) {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, ctx.getString(R.string.downloads), NotificationManager.IMPORTANCE_LOW)
                )
            }
        }
    }

    private fun postProgress(ctx: Context, notifId: Int, name: String, pct: Int) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val builder = if (Build.VERSION.SDK_INT >= 26) {
            android.app.Notification.Builder(ctx, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            android.app.Notification.Builder(ctx)
        }
        builder.setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(name)
            .setContentText(ctx.getString(R.string.media_convert_progress, pct))
            .setProgress(100, pct, false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
        runCatching { nm.notify(notifId, builder.build()) }
    }

    private fun cancelNotif(ctx: Context, notifId: Int) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        runCatching { nm.cancel(notifId) }
    }
}
