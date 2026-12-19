package vn.tp.yue.downloads

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.os.StatFs
import android.provider.MediaStore
import android.webkit.CookieManager
import vn.tp.yue.R
import vn.tp.yue.core.UserAgentManager
import vn.tp.yue.data.YuePrefsClient
import vn.tp.yue.nativecore.YueNative
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Chromium/Via-grade Background Download ForegroundService (`foregroundServiceType="dataSync"`):
 * - Multi-thread HTTP Range acceleration (1 / 4 / 8 connections) via lock-free FileChannel positional writes
 * - True Pause / Resume across both single-stream and multi-segment downloads (persisted `.part` + `.meta`)
 * - Redirect chain following (same-origin HTTPS-only cookies, scheme guard)
 * - Runs Rust HLS `.m3u8` downloads under ForegroundService protection
 * - Real-time progress notifications with Pause/Cancel & click-to-open completion notifications
 */
class YueDownloadService : Service() {

    private data class SegState(
        val start: Long,
        @Volatile var cur: Long,
        /** Moves down when a free thread takes over the second half of this range. */
        @Volatile var end: Long
    ) {
        /** A thread is working on it (not saved). */
        @Volatile var claimed: Boolean = false
    }

    private class TaskControl(
        val taskId: Long,
        val url: String,
        val filename: String,
        val refererUrl: String,
        val mimeType: String,
        val incognito: Boolean,
        val isHls: Boolean,
        @Volatile var partPath: String,
        val audioUrl: String = "",
        val audioOnly: Boolean = false,
        val userAgent: String = "",
        val convertToMp3: Boolean = false,
        @Volatile var resolvedName: String = "",
        @Volatile var resolvedMime: String = "",
        @Volatile var resolvedTotal: Long = 0L,
        val cancelFlag: AtomicBoolean = AtomicBoolean(false),
        @Volatile var pauseRequested: Boolean = false,
        @Volatile var cancelRequested: Boolean = false,
        /** Strongest DownloadNetwork.ERR_* seen in this run. */
        @Volatile var error: Int = 0,
        /** Parked until the network allows it; no thread runs for it meanwhile. */
        @Volatile var waiting: Boolean = false,
        @Volatile var waitReason: Int = 0,
        @Volatile var waitSinceMs: Long = 0L,
        /** Stop the running transfer and park it (Wi-Fi only and the phone moved to mobile data). */
        @Volatile var waitRequested: Boolean = false,
        /** Paused because Android's daily background limit for this service ran out. */
        @Volatile var bgLimited: Boolean = false,
        /** Bumped each time a parked download starts again, so the old run never ends the new one. */
        @Volatile var runId: Int = 0
    ) {
        fun note(code: Int) { if (code != 0) error = DownloadNetwork.stronger(error, code) }
    }

    /** Runs whole downloads; its size follows the "downloads at once" setting, the rest wait in line. */
    private val queueExecutor = java.util.concurrent.ThreadPoolExecutor(
        3, 3, 30L, java.util.concurrent.TimeUnit.SECONDS, java.util.concurrent.LinkedBlockingQueue()
    ).apply { allowCoreThreadTimeOut(true) }
    private val segmentPool = Executors.newCachedThreadPool()
    private val activeTasks = ConcurrentHashMap<Long, TaskControl>()
    private val handler = Handler(Looper.getMainLooper())
    private var wakeLock: PowerManager.WakeLock? = null
    @Volatile
    private var lastNotifUpdateMs = 0L
    private var netCallback: ConnectivityManager.NetworkCallback? = null
    private val waitCheck = object : Runnable {
        override fun run() { checkWaitingTimeout() }
    }

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        ensureChannels()
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Yue:DownloadService").apply {
            setReferenceCounted(false)
        }
        registerNetworkCallback()
    }

    private fun registerNetworkCallback() {
        val cm = getSystemService(CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) { handler.post { onNetworkChanged() } }
            override fun onLost(network: Network) { handler.post { onNetworkChanged() } }
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) { handler.post { onNetworkChanged() } }
        }
        if (runCatching { cm.registerDefaultNetworkCallback(cb) }.isSuccess) netCallback = cb
    }

    /** Resumes parked downloads when the network allows them; parks running ones when Wi-Fi only forbids them. */
    private fun onNetworkChanged() {
        SpeedLimiter.refresh(this)
        val block = DownloadNetwork.blockReason(this)
        if (block == DownloadNetwork.ERR_NONE) {
            for (ctrl in activeTasks.values) if (ctrl.waiting) resumeParked(ctrl)
        } else if (block == DownloadNetwork.WAIT_WIFI) {
            for (ctrl in activeTasks.values) {
                if (!ctrl.waiting && !ctrl.cancelFlag.get()) {
                    ctrl.waitRequested = true
                    ctrl.cancelFlag.set(true)
                    if (ctrl.isHls) {
                        YueNative.nativeHlsCancel(ctrl.taskId)
                        YueNative.nativeHlsCancel(ctrl.taskId - 10_000_000L)
                    }
                }
            }
        }
    }

    private fun runTask(ctrl: TaskControl) {
        applyConcurrency()
        SpeedLimiter.refresh(this)
        queueExecutor.execute {
            when {
                ctrl.isHls -> executeHlsTask(ctrl)
                ctrl.audioUrl.isNotEmpty() -> executeDashTask(ctrl)
                else -> executeHttpTask(ctrl)
            }
        }
    }

    private fun applyConcurrency() {
        val n = YuePrefsClient.getInt(applicationContext, YuePrefsClient.KEY_DOWNLOAD_CONCURRENT, 3).coerceIn(1, 5)
        if (queueExecutor.maximumPoolSize == n) return
        // Grow the ceiling first, shrink the floor first: core may never exceed max.
        if (n > queueExecutor.maximumPoolSize) {
            queueExecutor.maximumPoolSize = n
            queueExecutor.corePoolSize = n
        } else {
            queueExecutor.corePoolSize = n
            queueExecutor.maximumPoolSize = n
        }
    }

    private fun resumeParked(ctrl: TaskControl) {
        if (!ctrl.waiting) return
        ctrl.waiting = false
        ctrl.waitRequested = false
        ctrl.pauseRequested = false
        ctrl.error = 0
        ctrl.cancelFlag.set(false)
        ctrl.runId++
        DownloadNetwork.cancelNetworkBackNotification(this)
        DownloadCoordinator.updateLiveProgress(
            ctrl.taskId,
            DownloadCoordinator.LiveProgress(0, 0L, 0L, 0L, DownloadCoordinator.STATUS_QUEUED, ctrl.filename, ctrl.mimeType)
        )
        acquireWakeLock()
        refreshProgressNotification(force = true)
        runTask(ctrl)
    }

    /**
     * Parks a download until the network allows it. Called from the task thread as its last step;
     * the task stays in [activeTasks] so the service keeps it, and [onNetworkChanged] starts it again.
     */
    private fun park(ctrl: TaskControl, reason: Int, record: YuePrefsClient.DownloadRecord) {
        ctrl.waitReason = reason
        ctrl.waitSinceMs = System.currentTimeMillis()
        ctrl.waiting = true
        DownloadCoordinator.removeLiveProgress(ctrl.taskId)
        DownloadCoordinator.recordOrUpsert(
            applicationContext,
            record.copy(status = DownloadCoordinator.STATUS_WAITING, errorCode = reason),
            ctrl.incognito
        )
        handler.post {
            refreshProgressNotification(force = true)
            if (activeTasks.values.all { it.waiting }) releaseWakeLock()
            handler.removeCallbacks(waitCheck)
            handler.postDelayed(waitCheck, WAIT_CHECK_MS)
            // The network may have come back while the transfer was winding down.
            if (DownloadNetwork.blockReason(this) == DownloadNetwork.ERR_NONE) resumeParked(ctrl)
        }
    }

    /**
     * A foreground service should not sit idle for long: after [WAIT_MAX_MS] with only parked
     * downloads, hand them to JobScheduler and stop. They stay "waiting" in the list.
     */
    private fun checkWaitingTimeout() {
        val tasks = activeTasks.values.toList()
        if (tasks.isEmpty() || tasks.any { !it.waiting }) return
        val oldest = tasks.minOf { it.waitSinceMs }
        if (System.currentTimeMillis() - oldest < WAIT_MAX_MS) {
            handler.postDelayed(waitCheck, WAIT_CHECK_MS)
            return
        }
        for (t in tasks) {
            activeTasks.remove(t.taskId)
            cancelTaskProgressNotif(t.taskId)
            val rec = DownloadCoordinator.findRecordById(applicationContext, t.taskId)
            postPausedOrFailedNotification(
                t.taskId, rec?.filename ?: t.filename, rec?.totalBytes ?: 0L, rec?.downloadedBytes ?: 0L,
                isFailed = false, statusOverride = DownloadNetwork.waitText(this, t.waitReason)
            )
        }
        DownloadNetwork.scheduleNetworkJob(applicationContext)
        releaseWakeLock()
        stopForegroundCompat()
        stopSelf()
    }

    /** Pause or cancel a parked download directly: no thread is running for it. */
    private fun stopParked(ctrl: TaskControl, cancel: Boolean) {
        activeTasks.remove(ctrl.taskId)
        cancelTaskProgressNotif(ctrl.taskId)
        if (cancel) {
            if (ctrl.partPath.isNotEmpty()) cleanupPartFiles(File(ctrl.partPath))
            DownloadCoordinator.deleteRecord(applicationContext, ctrl.taskId)
        } else {
            DownloadCoordinator.findRecordById(applicationContext, ctrl.taskId)?.let {
                DownloadCoordinator.recordOrUpsert(applicationContext, it.copy(status = DownloadCoordinator.STATUS_PAUSED, errorCode = 0), ctrl.incognito)
            }
        }
        finishTask(ctrl.taskId)
    }

    /**
     * Android 15 limits dataSync foreground services to about 6 hours a day. When the limit is hit,
     * pause everything (keeping what is saved) and stop, or Android would crash the app.
     */
    override fun onTimeout(startId: Int, fgsType: Int) {
        for (ctrl in activeTasks.values.toList()) {
            if (ctrl.waiting) {
                activeTasks.remove(ctrl.taskId)
                DownloadCoordinator.findRecordById(applicationContext, ctrl.taskId)?.let {
                    DownloadCoordinator.recordOrUpsert(
                        applicationContext,
                        it.copy(status = DownloadCoordinator.STATUS_PAUSED, errorCode = DownloadNetwork.ERR_BG_LIMIT),
                        ctrl.incognito
                    )
                }
            } else {
                ctrl.bgLimited = true
                ctrl.pauseRequested = true
                ctrl.cancelFlag.set(true)
                if (ctrl.isHls) {
                    YueNative.nativeHlsCancel(ctrl.taskId)
                    YueNative.nativeHlsCancel(ctrl.taskId - 10_000_000L)
                }
            }
        }
        handler.postDelayed({
            releaseWakeLock()
            stopForegroundCompat()
            stopSelf()
        }, 1_500L)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val taskId = intent.getLongExtra(EXTRA_TASK_ID, 0L)
                val url = intent.getStringExtra(EXTRA_URL).orEmpty()
                val filename = intent.getStringExtra(EXTRA_FILENAME).orEmpty()
                val referer = intent.getStringExtra(EXTRA_REFERER).orEmpty()
                val mime = intent.getStringExtra(EXTRA_MIME).orEmpty()
                val incognito = intent.getBooleanExtra(EXTRA_INCOGNITO, false)
                val isHls = intent.getBooleanExtra(EXTRA_IS_HLS, false)
                val partPath = intent.getStringExtra(EXTRA_PART_PATH).orEmpty()
                val audioUrl = intent.getStringExtra(EXTRA_AUDIO_URL).orEmpty()
                val audioOnly = intent.getBooleanExtra(EXTRA_AUDIO_ONLY, false)
                val userAgent = intent.getStringExtra(EXTRA_UA).orEmpty()
                val convertToMp3 = intent.getBooleanExtra(EXTRA_CONVERT_MP3, false)
                activeTasks[taskId]?.let { parked ->
                    if (!parked.waiting) return@let
                    if (DownloadNetwork.blockReason(this) == DownloadNetwork.ERR_NONE) {
                        resumeParked(parked)
                    } else {
                        // Still offline: the caller marked it queued, put it back to waiting.
                        DownloadCoordinator.findRecordById(applicationContext, taskId)?.let {
                            DownloadCoordinator.recordOrUpsert(
                                applicationContext,
                                it.copy(status = DownloadCoordinator.STATUS_WAITING, errorCode = parked.waitReason),
                                parked.incognito
                            )
                        }
                    }
                }
                if (taskId != 0L && url.isNotEmpty() && !activeTasks.containsKey(taskId)) {
                    cancelTaskStateNotif(taskId)
                    val ctrl = TaskControl(taskId, url, filename, referer, mime, incognito, isHls, partPath, audioUrl, audioOnly, userAgent, convertToMp3)
                    activeTasks[taskId] = ctrl
                    acquireWakeLock()
                    DownloadCoordinator.updateLiveProgress(
                        taskId,
                        DownloadCoordinator.LiveProgress(0, 0L, 0L, 0L, DownloadCoordinator.STATUS_QUEUED, filename, mime)
                    )
                    promoteForeground(buildTaskProgressNotification(ctrl))
                    runTask(ctrl)
                }
            }
            ACTION_PAUSE -> {
                val taskId = intent.getLongExtra(EXTRA_TASK_ID, 0L)
                activeTasks[taskId]?.let { ctrl ->
                    if (ctrl.waiting) { stopParked(ctrl, cancel = false); return@let }
                    ctrl.pauseRequested = true
                    ctrl.cancelFlag.set(true)
                    if (ctrl.isHls) {
                        YueNative.nativeHlsCancel(taskId)
                        YueNative.nativeHlsCancel(taskId - 10_000_000L)
                    }
                }
            }
            ACTION_CANCEL -> {
                val taskId = intent.getLongExtra(EXTRA_TASK_ID, 0L)
                cancelTaskStateNotif(taskId)
                val ctrl = activeTasks[taskId]
                if (ctrl != null && ctrl.waiting) {
                    stopParked(ctrl, cancel = true)
                } else if (ctrl != null) {
                    ctrl.cancelRequested = true
                    ctrl.cancelFlag.set(true)
                    if (ctrl.isHls) {
                        YueNative.nativeHlsCancel(taskId)
                        YueNative.nativeHlsCancel(taskId - 10_000_000L)
                    }
                } else {
                    val partPath = intent.getStringExtra(EXTRA_PART_PATH).orEmpty().ifEmpty {
                        DownloadCoordinator.findRecordById(applicationContext, taskId)?.partPath.orEmpty()
                    }
                    if (partPath.isNotEmpty()) cleanupPartFiles(File(partPath))
                    DownloadCoordinator.deleteRecord(applicationContext, taskId)
                    DownloadCoordinator.removeLiveProgress(taskId)
                    if (activeTasks.isEmpty()) stopSelf()
                }
            }
            ACTION_PAUSE_ALL -> {
                for (ctrl in activeTasks.values.toList()) {
                    if (ctrl.waiting) { stopParked(ctrl, cancel = false); continue }
                    ctrl.pauseRequested = true
                    ctrl.cancelFlag.set(true)
                    if (ctrl.isHls) {
                        YueNative.nativeHlsCancel(ctrl.taskId)
                        YueNative.nativeHlsCancel(ctrl.taskId - 10_000_000L)
                    }
                }
            }
            ACTION_CANCEL_ALL -> {
                for (ctrl in activeTasks.values.toList()) {
                    if (ctrl.waiting) { stopParked(ctrl, cancel = true); continue }
                    ctrl.cancelRequested = true
                    ctrl.cancelFlag.set(true)
                    if (ctrl.isHls) {
                        YueNative.nativeHlsCancel(ctrl.taskId)
                        YueNative.nativeHlsCancel(ctrl.taskId - 10_000_000L)
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun executeHttpTask(ctrl: TaskControl) {
        val privatePart = File(DownloadCoordinator.partDir(this), "dl_${ctrl.taskId}.part")
        var partFile = File(ctrl.partPath.ifEmpty { privatePart.absolutePath })
        if (DirectStore.isDirect(this, partFile) && !partFile.exists()) {
            // The unfinished file in Download is gone (removed by the user or expired): start over privately.
            runCatching { metaFileFor(this, partFile).delete() }
            partFile = privatePart
            ctrl.partPath = privatePart.absolutePath
        }
        partFile.parentFile?.mkdirs()
        var metaFile = metaFileFor(this, partFile)
        val ua = ctrl.userAgent.ifBlank { UserAgentManager.cleanMobileUserAgent(applicationContext) }

        var resolvedUrl = ctrl.url
        var finalName = ctrl.filename
        var finalMime = ctrl.mimeType.ifBlank { "application/octet-stream" }
        var totalBytes = 0L
        var acceptRanges = false
        var etag = ""
        var savedSegments: List<SegState>? = null

        var activeSegs: List<SegState>? = null
        fun recordNow(status: Int, code: Int = 0) = YuePrefsClient.DownloadRecord(
            ctrl.taskId, finalName, ctrl.url, "", finalMime,
            totalBytes, currentDownloadedBytes(partFile, activeSegs), status, false, ctrl.refererUrl, partFile.absolutePath,
            errorCode = code
        )
        // Offline (or Wi-Fi only on mobile data): park it, or fail with the reason.
        fun failOrPark() {
            // Park only when the network is really gone: a server that keeps dropping us while
            // the phone is online would otherwise be retried forever.
            val block = DownloadNetwork.blockReason(this)
            val code = if (ctrl.error != 0) ctrl.error else DownloadNetwork.ERR_UNKNOWN
            if (block != DownloadNetwork.ERR_NONE) {
                park(ctrl, block, recordNow(DownloadCoordinator.STATUS_WAITING))
                return
            }
            // Remove empty MediaStore .pending ghost files on permanent failure so Download/ stays clean.
            val curBytes = currentDownloadedBytes(partFile, activeSegs)
            if (curBytes == 0L && DirectStore.isDirect(this, partFile)) {
                cleanupPartFiles(partFile)
            }
            val rec = recordNow(DownloadCoordinator.STATUS_FAILED, code).let {
                if (curBytes == 0L && !partFile.exists()) it.copy(partPath = "") else it
            }
            DownloadCoordinator.recordOrUpsert(applicationContext, rec, ctrl.incognito)
            postPausedOrFailedNotification(ctrl.taskId, finalName, totalBytes, rec.downloadedBytes, isFailed = true, errorCode = code)
        }

        val myRun = ctrl.runId
        try {
            ctrl.error = 0
            val block = DownloadNetwork.blockReason(this)
            if (block != DownloadNetwork.ERR_NONE) {
                park(ctrl, block, recordNow(DownloadCoordinator.STATUS_WAITING))
                return
            }
            DownloadCoordinator.updateLiveProgress(
                ctrl.taskId,
                DownloadCoordinator.LiveProgress(0, partFile.length(), 0L, 0L, DownloadCoordinator.STATUS_RUNNING, finalName, finalMime)
            )
            DownloadCoordinator.recordOrUpsert(
                applicationContext,
                YuePrefsClient.DownloadRecord(
                    ctrl.taskId, finalName, ctrl.url, "", finalMime,
                    0L, partFile.length(), DownloadCoordinator.STATUS_RUNNING, false, ctrl.refererUrl, partFile.absolutePath
                ),
                ctrl.incognito
            )
            refreshProgressNotification(force = true)

            // Restore saved resume metadata if available
            val loadedMeta = readMeta(metaFile)
            if (loadedMeta != null && partFile.exists()) {
                resolvedUrl = loadedMeta.finalUrl.ifBlank { ctrl.url }
                totalBytes = loadedMeta.totalBytes
                etag = loadedMeta.etag
                savedSegments = loadedMeta.segments
                acceptRanges = loadedMeta.segments.isNotEmpty()
            } else if (!DownloadHeaders.isSensitiveOrSignedUrl(ctrl.url)) {
                // Probe clean static files for size/Accept-Ranges; skip HEAD on signed/proxy URLs so tokens aren't burned.
                val probe = probeRemote(ctrl.url, ctrl.refererUrl, ctrl.incognito, ua)
                if (probe != null) {
                    resolvedUrl = probe.finalUrl
                    totalBytes = probe.totalBytes
                    acceptRanges = probe.acceptRanges
                    etag = probe.etag
                    if (probe.mimeType.isNotBlank() && probe.mimeType != "application/octet-stream") {
                        finalMime = probe.mimeType
                    }
                    val noExt = !finalName.contains('.') || finalName == "yue_download"
                    if (probe.suggestedName.isNotBlank() && (finalName.endsWith(".bin", ignoreCase = true) || noExt)) {
                        finalName = probe.suggestedName
                    }
                }
            }

            if (!partFile.exists() && savedSegments == null && !DirectStore.isDirect(this, partFile)) {
                // A fresh download goes straight into Download, so it is never copied at the end.
                DirectStore.create(applicationContext, finalName, finalMime)?.let { direct ->
                    runCatching { metaFile.delete() }
                    partFile = direct
                    metaFile = metaFileFor(this, direct)
                    // A resume after a pause or a network wait must find this file, not the old path.
                    ctrl.partPath = direct.absolutePath
                    DownloadCoordinator.recordOrUpsert(applicationContext, recordNow(DownloadCoordinator.STATUS_RUNNING), ctrl.incognito)
                }
            }

            if (totalBytes > 0L) {
                // A private .part is copied into Downloads at the end, so both copies exist for a moment.
                val direct = DirectStore.isDirect(this, partFile)
                val alreadyHave = currentDownloadedBytes(partFile, savedSegments).coerceIn(0L, totalBytes)
                val need = (totalBytes - alreadyHave) + (if (direct) 0L else totalBytes) + 16L * 1024L * 1024L
                val avail = runCatching { StatFs(partFile.parentFile!!.absolutePath).availableBytes }.getOrDefault(Long.MAX_VALUE)
                if (avail < need) {
                    ctrl.note(DownloadNetwork.ERR_NO_SPACE)
                    throw IOException(getString(R.string.download_no_space))
                }
            }

            val maxThreads = YuePrefsClient.getInt(applicationContext, YuePrefsClient.KEY_DOWNLOAD_THREADS, 4).coerceIn(1, 8)
            activeSegs = savedSegments
            var success = false
            var rangedProgressKept = false

            if (acceptRanges && totalBytes >= MULTI_THRESHOLD_BYTES && (maxThreads > 1 || savedSegments != null)) {
                // Copy-on-write: threads split ranges while progress is read from other threads.
                val segs = java.util.concurrent.CopyOnWriteArrayList(savedSegments ?: buildInitialSegments(totalBytes, maxThreads))
                activeSegs = segs
                success = runMultiSegmentDownload(ctrl, resolvedUrl, finalName, finalMime, partFile, metaFile, totalBytes, etag, ua, segs, maxThreads)
                if (!success && !ctrl.cancelFlag.get()) {
                    if (currentDownloadedBytes(partFile, segs) > 0L) {
                        // Ranges work but the network kept dropping: keep the segments so Retry resumes
                        // where it stopped instead of starting a large file again from zero.
                        rangedProgressKept = true
                    } else {
                        // Ranges never worked: remove the sparse pre-allocated file so the single-stream
                        // fallback never mistakes zero holes for data.
                        if (DirectStore.isDirect(this, partFile)) {
                            runCatching { RandomAccessFile(partFile, "rw").use { it.setLength(0L) } }
                            runCatching { metaFile.delete() }
                        } else {
                            cleanupPartFiles(partFile)
                        }
                        activeSegs = null
                    }
                }
            }

            if (!success && !rangedProgressKept && !ctrl.cancelFlag.get()) {
                // Clean fallback to reliable single HTTP stream with smart header-profile ladder
                success = runSingleStreamDownload(ctrl, resolvedUrl, finalName, finalMime, partFile, metaFile, totalBytes, acceptRanges, etag, ua)
                if (ctrl.resolvedName.isNotBlank()) finalName = ctrl.resolvedName
                if (ctrl.resolvedMime.isNotBlank()) finalMime = ctrl.resolvedMime
                if (ctrl.resolvedTotal > 0L) totalBytes = ctrl.resolvedTotal
            }

            if (ctrl.cancelRequested) {
                cleanupPartFiles(partFile)
                DownloadCoordinator.deleteRecord(applicationContext, ctrl.taskId)
                cancelTaskProgressNotif(ctrl.taskId)
                return
            }

            if (ctrl.waitRequested && !ctrl.pauseRequested) {
                park(ctrl, DownloadNetwork.WAIT_WIFI, recordNow(DownloadCoordinator.STATUS_WAITING))
                return
            }

            if (ctrl.pauseRequested) {
                val code = if (ctrl.bgLimited) DownloadNetwork.ERR_BG_LIMIT else 0
                val rec = recordNow(DownloadCoordinator.STATUS_PAUSED, code)
                DownloadCoordinator.recordOrUpsert(applicationContext, rec, ctrl.incognito)
                postPausedOrFailedNotification(
                    ctrl.taskId, finalName, totalBytes, rec.downloadedBytes, isFailed = false,
                    statusOverride = if (code != 0) DownloadNetwork.reasonText(this, code) else null
                )
                return
            }

            if (success && partFile.exists() && (totalBytes == 0L || partFile.length() > 0L)) {
                val (thumbPath, thumbBmp) = DownloadCoordinator.makeThumb(applicationContext, ctrl.taskId, partFile, finalName, finalMime, ctrl.incognito)
                val direct = DirectStore.isDirect(this, partFile)
                val wantsOpus = finalName.endsWith(".opus", ignoreCase = true) ||
                    ctrl.mimeType.equals("audio/opus", ignoreCase = true)
                val mp3Out = if (ctrl.convertToMp3) {
                    vn.tp.yue.media.AudioConvertRunner.convertFileToMp3AndPublish(
                        applicationContext, partFile, finalName, ctrl.incognito
                    )
                } else null
                val opusOut = if (mp3Out == null && wantsOpus && vn.tp.yue.media.OpusOggMuxer.isEbmlContainer(partFile)) {
                    vn.tp.yue.media.AudioConvertRunner.remuxOpusAndPublish(applicationContext, partFile, finalName)
                } else null
                val outMimeFinal = when {
                    mp3Out != null -> "audio/mpeg"
                    opusOut != null -> "audio/opus"
                    else -> finalMime
                }
                val exported = mp3Out ?: opusOut ?: if (direct) {
                    DirectStore.publish(applicationContext, partFile)
                } else {
                    DownloadCoordinator.exportCompletedPartFile(applicationContext, partFile, finalName, finalMime)
                }
                if (exported != null) {
                    if (mp3Out != null || opusOut != null) {
                        cleanupPartFiles(partFile)
                    } else if (direct) {
                        runCatching { metaFile.delete() }
                    } else {
                        cleanupPartFiles(partFile)
                    }
                    val writtenBytes = exported.second
                    DownloadCoordinator.recordOrUpsert(
                        applicationContext,
                        YuePrefsClient.DownloadRecord(
                            ctrl.taskId, exported.third, ctrl.url, exported.first.toString(), outMimeFinal,
                            writtenBytes, writtenBytes, DownloadCoordinator.STATUS_COMPLETED, false, ctrl.refererUrl, "",
                            thumbPath = thumbPath
                        ),
                        ctrl.incognito
                    )
                    cancelTaskProgressNotif(ctrl.taskId)
                    DownloadCoordinator.postCompletedNotification(applicationContext, ctrl.taskId, exported.third, exported.first, outMimeFinal, thumbBmp)
                    return
                }
                ctrl.note(DownloadNetwork.ERR_SAVE)
            }

            failOrPark()
        } catch (e: Exception) {
            if (!ctrl.cancelRequested && !ctrl.pauseRequested) {
                ctrl.note(DownloadNetwork.fromException(e))
                failOrPark()
            }
        } finally {
            if (!ctrl.waiting && ctrl.runId == myRun) finishTask(ctrl.taskId)
        }
    }

    private fun runMultiSegmentDownload(
        ctrl: TaskControl,
        urlStr: String,
        filename: String,
        mime: String,
        partFile: File,
        metaFile: File,
        totalBytes: Long,
        etag: String,
        ua: String,
        segments: java.util.concurrent.CopyOnWriteArrayList<SegState>,
        threads: Int
    ): Boolean {
        return try {
            RandomAccessFile(partFile, "rw").use { raf ->
                if (raf.length() != totalBytes) raf.setLength(totalBytes)
                val channel = raf.channel
                val doneSum = AtomicLong(segments.sumOf { (it.cur - it.start).coerceAtLeast(0L) })
                val lastSpeedSampleBytes = AtomicLong(doneSum.get())
                val lastSpeedSampleMs = AtomicLong(System.currentTimeMillis())
                val lastSpeedBps = AtomicLong(0L)
                val lastMetaWriteMs = AtomicLong(0L)
                val metaLock = Any()
                if (segments.none { it.cur <= it.end }) return true
                segments.forEach { it.claimed = false }

                // Next range for a free thread: an unclaimed one, else the second half of the
                // range with the most left. The split point stays far ahead of the reader there,
                // so the two never write the same bytes.
                fun claimNext(): SegState? = synchronized(metaLock) {
                    segments.firstOrNull { !it.claimed && it.cur <= it.end }?.let {
                        it.claimed = true
                        return@synchronized it
                    }
                    if (segments.size >= MAX_SEGMENTS) return@synchronized null
                    val victim = segments.filter { it.claimed && it.cur <= it.end }
                        .maxByOrNull { it.end - it.cur } ?: return@synchronized null
                    val left = victim.end - victim.cur + 1L
                    if (left < MIN_SPLIT_BYTES) return@synchronized null
                    val mid = victim.cur + left / 2L
                    val piece = SegState(mid, mid, victim.end).also { it.claimed = true }
                    victim.end = mid - 1L
                    segments.add(segments.indexOf(victim) + 1, piece)
                    piece
                }

                // Threads with nothing left to take simply stop.
                val workers = threads.coerceIn(1, 8)
                val latch = CountDownLatch(workers)

                repeat(workers) {
                    segmentPool.execute {
                        try {
                            while (!ctrl.cancelFlag.get()) {
                                val seg = claimNext() ?: break
                                var ok = false
                                var attempt = 0
                                var rounds = 0
                                while (attempt < MAX_ATTEMPTS && rounds < MAX_ROUNDS && !ok && !ctrl.cancelFlag.get()) {
                                    attempt++
                                    rounds++
                                    val before = seg.cur
                                    ok = downloadSegmentIntoChannel(
                                        ctrl, urlStr, ua, etag, seg, segments, channel, totalBytes,
                                        doneSum, lastSpeedSampleBytes, lastSpeedSampleMs, lastSpeedBps,
                                        lastMetaWriteMs, metaLock, metaFile, filename, mime
                                    )
                                    if (!ok && seg.cur > before) attempt = 0
                                    if (!ok && offline()) { ctrl.note(DownloadNetwork.ERR_NETWORK); break }
                                    if (!ok && hopeless(ctrl)) break
                                    if (!ok && !ctrl.cancelFlag.get()) backoff(ctrl, attempt)
                                }
                                if (!ok) {
                                    // Leave the range for another thread; this one stops.
                                    synchronized(metaLock) { seg.claimed = false }
                                    break
                                }
                            }
                        } finally {
                            latch.countDown()
                        }
                    }
                }
                latch.await()
                channel.force(true)
                synchronized(metaLock) { writeMeta(metaFile, urlStr, totalBytes, etag, segments) }
                !ctrl.cancelFlag.get() && segments.all { it.cur > it.end }
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun downloadSegmentIntoChannel(
        ctrl: TaskControl,
        urlStr: String,
        ua: String,
        etag: String,
        seg: SegState,
        allSegments: List<SegState>,
        channel: FileChannel,
        totalBytes: Long,
        doneSum: AtomicLong,
        lastSpeedBytes: AtomicLong,
        lastSpeedMs: AtomicLong,
        lastSpeedBps: AtomicLong,
        lastMetaMs: AtomicLong,
        metaLock: Any,
        metaFile: File,
        filename: String,
        mime: String
    ): Boolean {
        var conn: HttpURLConnection? = null
        return try {
            val rangeHeader = "bytes=${seg.cur}-${seg.end}"
            conn = openRedirectAware(urlStr, ctrl.refererUrl, ctrl.incognito, ua, "GET", rangeHeader, etag, ctrl) ?: return false
            if (conn.responseCode != HttpURLConnection.HTTP_PARTIAL) {
                // A full 200 to a validated range means the file on the server is no longer the same.
                if (conn.responseCode == HttpURLConnection.HTTP_OK && etag.isNotEmpty() && !etag.startsWith("W/") && seg.cur > seg.start) {
                    ctrl.note(DownloadNetwork.ERR_CHANGED)
                }
                return false
            }
            val buf = ByteArray(64 * 1024)
            conn.inputStream.use { input ->
                while (!ctrl.cancelFlag.get() && seg.cur <= seg.end) {
                    val maxRead = ((seg.end - seg.cur) + 1L).coerceAtMost(buf.size.toLong()).toInt()
                    val n = input.read(buf, 0, maxRead)
                    if (n <= 0) break
                    val bb = ByteBuffer.wrap(buf, 0, n)
                    var writeOffset = seg.cur
                    synchronized(channel) {
                        while (bb.hasRemaining()) {
                            val written = channel.write(bb, writeOffset)
                            writeOffset += written
                        }
                    }
                    seg.cur += n
                    SpeedLimiter.take(n)
                    val totalDone = doneSum.addAndGet(n.toLong())
                    reportProgressTick(
                        ctrl.taskId, totalDone, totalBytes, filename, mime,
                        lastSpeedBytes, lastSpeedMs, lastSpeedBps
                    )
                    val now = System.currentTimeMillis()
                    if (now - lastMetaMs.get() >= 1_500L) {
                        synchronized(metaLock) {
                            if (now - lastMetaMs.get() >= 1_500L) {
                                lastMetaMs.set(now)
                                writeMeta(metaFile, urlStr, totalBytes, etag, allSegments)
                            }
                        }
                    }
                }
            }
            seg.cur > seg.end
        } catch (e: Exception) {
            ctrl.note(DownloadNetwork.fromException(e))
            false
        } finally {
            conn?.disconnect()
        }
    }

    private fun runSingleStreamDownload(
        ctrl: TaskControl,
        urlStr: String,
        filename: String,
        mime: String,
        partFile: File,
        metaFile: File,
        knownTotal: Long,
        canResume: Boolean,
        etag: String,
        ua: String,
        reportProgress: Boolean = true
    ): Boolean {
        if (metaFile.exists()) metaFile.delete()
        if (knownTotal > 0L && canResume && partFile.exists() && partFile.length() >= knownTotal) {
            return true
        }
        val cleanMobileUa = UserAgentManager.cleanMobileUserAgent(applicationContext)
        val ruleRef = vn.tp.yue.media.SniffRules.refererHeader(ctrl.refererUrl)
        val profiles = DownloadHeaders.buildHeaderProfiles(urlStr, ctrl.refererUrl, ua, cleanMobileUa, ruleRef)
            .ifEmpty { listOf(DownloadHeaders.HeaderProfile("default", ruleRef, "", ua)) }

        var profileIdx = 0
        var allowRange = true
        var attempt = 0
        var rounds = 0
        var lastCode = 0
        var sawUnexpectedHtml = false
        while (!ctrl.cancelFlag.get() && rounds < MAX_ROUNDS) {
            attempt++
            rounds++
            val before = if (partFile.exists()) partFile.length() else 0L
            val profile = profiles[profileIdx]
            val outcome = singleStreamOnce(
                ctrl, urlStr, filename, mime, partFile, knownTotal,
                canResume && allowRange, etag, profile, reportProgress
            )
            if (outcome.ok) {
                ctrl.error = 0
                return true
            }
            if (outcome.httpCode >= 400) lastCode = outcome.httpCode
            if (outcome.unexpectedHtml) sawUnexpectedHtml = true

            // Immediate header-profile fallback for 400/401/403/405/416 or HTML error/challenge pages
            val existingNow = if (partFile.exists()) partFile.length() else 0L
            val tryDropRange = existingNow == 0L && allowRange &&
                (outcome.httpCode == 400 || outcome.httpCode == 403 || outcome.httpCode == 416)
            if (tryDropRange) {
                allowRange = false
                attempt = 0
                continue
            }
            if ((DownloadHeaders.shouldRetryWithNextProfile(outcome.httpCode) || outcome.unexpectedHtml) &&
                profileIdx + 1 < profiles.size
            ) {
                profileIdx++
                allowRange = true
                attempt = 0
                continue
            }

            // Without ranges a retry starts again from zero, so progress only counts when it is kept.
            if (canResume && partFile.length() > before) attempt = 0
            if (attempt >= MAX_ATTEMPTS) break
            // Offline: retrying is pointless, the download is parked until the network is back.
            if (offline()) { ctrl.note(DownloadNetwork.ERR_NETWORK); return false }
            if (hopeless(ctrl)) break
            if (!ctrl.cancelFlag.get()) backoff(ctrl, attempt)
        }
        if (lastCode >= 400) ctrl.note(DownloadNetwork.fromHttp(lastCode))
        else if (sawUnexpectedHtml && ctrl.error == 0) ctrl.note(DownloadNetwork.ERR_SERVER)
        return false
    }

    private data class StreamOutcome(
        val ok: Boolean,
        val httpCode: Int = 0,
        val unexpectedHtml: Boolean = false
    )

    private fun singleStreamOnce(
        ctrl: TaskControl,
        urlStr: String,
        filename: String,
        mime: String,
        partFile: File,
        knownTotal: Long,
        canResume: Boolean,
        etag: String,
        profile: DownloadHeaders.HeaderProfile,
        reportProgress: Boolean = true
    ): StreamOutcome {
        var existing = if (canResume && partFile.exists()) partFile.length() else 0L
        if (knownTotal > 0L && existing >= knownTotal) {
            return StreamOutcome(true)
        }
        var conn: HttpURLConnection? = null
        return try {
            val rangeHdr = if (existing > 0L) "bytes=$existing-" else null
            val res = openRedirectAwareWithCode(
                urlStr = urlStr,
                referer = profile.referer,
                incognito = ctrl.incognito,
                ua = profile.userAgent,
                method = "GET",
                rangeHeader = rangeHdr,
                ifRange = etag,
                ctrl = ctrl,
                origin = profile.origin,
                useRawReferer = true,
                recordHttpError = false
            )
            conn = res.conn ?: return StreamOutcome(false, httpCode = res.code)
            val code = conn.responseCode
            if (code !in 200..299) return StreamOutcome(false, httpCode = code)
            val ctRaw = conn.contentType?.substringBefore(';')?.trim().orEmpty()
            if (DownloadHeaders.isUnexpectedHtml(filename, mime, ctRaw)) {
                return StreamOutcome(false, httpCode = code, unexpectedHtml = true)
            }

            val finalUrl = conn.url?.toString() ?: urlStr
            val cd = conn.getHeaderField("Content-Disposition").orEmpty()
            val effMime = if (ctRaw.isNotBlank() && ctRaw != "application/octet-stream") {
                ctRaw.also { ctrl.resolvedMime = it }
            } else mime
            val noExt = !filename.contains('.') || filename == "yue_download"
            val suggested = DownloadCoordinator.resolveSmartFileName(finalUrl, cd, effMime, "")
            val effName = if (suggested.isNotBlank() && (cd.isNotBlank() || filename.endsWith(".bin", ignoreCase = true) || noExt)) {
                suggested.also { ctrl.resolvedName = it }
            } else filename

            val append = (code == HttpURLConnection.HTTP_PARTIAL && existing > 0L)
            if (!append) existing = 0L

            val contentLen = conn.contentLengthLongCompat()
            val total = when {
                append && contentLen > 0L -> existing + contentLen
                contentLen > 0L -> contentLen
                knownTotal > 0L -> knownTotal
                else -> 0L
            }
            if (total > 0L) ctrl.resolvedTotal = total
            val done = AtomicLong(existing)
            val lastSpeedBytes = AtomicLong(existing)
            val lastSpeedMs = AtomicLong(System.currentTimeMillis())
            val lastSpeedBps = AtomicLong(0L)

            val buf = ByteArray(64 * 1024)
            FileOutputStream(partFile, append).use { out ->
                conn.inputStream.use { input ->
                    while (!ctrl.cancelFlag.get()) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        out.write(buf, 0, n)
                        SpeedLimiter.take(n)
                        val curDone = done.addAndGet(n.toLong())
                        if (reportProgress) {
                            reportProgressTick(ctrl.taskId, curDone, total, effName, effMime, lastSpeedBytes, lastSpeedMs, lastSpeedBps)
                        }
                    }
                }
                out.flush()
            }
            val ok = !ctrl.cancelFlag.get() && (total <= 0L || done.get() >= total)
            StreamOutcome(ok, httpCode = code)
        } catch (e: Exception) {
            ctrl.note(DownloadNetwork.fromException(e))
            StreamOutcome(false)
        } finally {
            conn?.disconnect()
        }
    }

    /**
     * Video and audio as two whole files (DASH pages such as Bilibili): fetch both with resume,
     * then merge them into one MP4. A pause, a network wait or Retry picks up both files again.
     */
    private fun executeDashTask(ctrl: TaskControl) {
        val app = applicationContext
        val dir = DownloadCoordinator.partDir(app)
        val vPart = File(dir, "dash_${ctrl.taskId}_v.part")
        val aPart = File(dir, "dash_${ctrl.taskId}_a.part")
        val muxed = File(dir, "dash_${ctrl.taskId}_mux.mp4")
        val name = ctrl.filename.substringBeforeLast('.').ifBlank { "yue_video" } + ".mp4"
        val mime = "video/mp4"
        val ua = UserAgentManager.cleanMobileUserAgent(app)
        val myRun = ctrl.runId
        var dropTemps = false
        fun saved() = vPart.length() + aPart.length()
        fun record(status: Int, code: Int = 0) = YuePrefsClient.DownloadRecord(
            ctrl.taskId, name, ctrl.url, "", mime, 0L, saved(), status, false, ctrl.refererUrl, "", errorCode = code
        )
        try {
            ctrl.error = 0
            DownloadCoordinator.saveDashAudio(app, ctrl.taskId, ctrl.audioUrl)
            val block = DownloadNetwork.blockReason(this)
            if (block != DownloadNetwork.ERR_NONE) {
                park(ctrl, block, record(DownloadCoordinator.STATUS_WAITING))
                return
            }
            DownloadCoordinator.updateLiveProgress(
                ctrl.taskId, DownloadCoordinator.LiveProgress(0, saved(), 0L, 0L, DownloadCoordinator.STATUS_RUNNING, name, mime)
            )
            DownloadCoordinator.recordOrUpsert(app, record(DownloadCoordinator.STATUS_RUNNING), ctrl.incognito)
            refreshProgressNotification(force = true)

            val maxThreads = YuePrefsClient.getInt(applicationContext, YuePrefsClient.KEY_DOWNLOAD_THREADS, 4).coerceIn(1, 8)
            fun downloadDashPart(url: String, part: File, reportProgress: Boolean): Boolean {
                if (ctrl.cancelFlag.get()) return false
                val probe = probeRemote(url, ctrl.refererUrl, ctrl.incognito, ua) ?: return false
                val meta = File(dir, "${part.name}.meta")
                val isGoogleVideo = url.contains(".googlevideo.com/", ignoreCase = true)
                if (isGoogleVideo && meta.exists()) {
                    // Clean up any pre-allocated multi-segment temp from an earlier attempt.
                    part.delete()
                    meta.delete()
                }
                val loadedSegs = if (!isGoogleVideo) readMeta(meta)?.segments?.takeIf { it.isNotEmpty() } else null
                if (loadedSegs != null && loadedSegs.all { it.cur > it.end } && part.length() == probe.totalBytes) return true
                if (loadedSegs == null && probe.totalBytes > 0L && part.length() == probe.totalBytes) return true
                if (probe.totalBytes > 0L && part.length() > probe.totalBytes) {
                    part.delete()
                    meta.delete()
                }
                var partOk = false
                var keptRanged = false
                if (!isGoogleVideo && probe.acceptRanges && probe.totalBytes >= MULTI_THRESHOLD_BYTES && (maxThreads > 1 || loadedSegs != null)) {
                    val segs = java.util.concurrent.CopyOnWriteArrayList(loadedSegs ?: buildInitialSegments(probe.totalBytes, maxThreads))
                    partOk = runMultiSegmentDownload(
                        ctrl, probe.finalUrl, name, mime, part, meta, probe.totalBytes, probe.etag, ua, segs, maxThreads
                    )
                    if (!partOk && !ctrl.cancelFlag.get()) {
                        if (segs.sumOf { (it.cur - it.start).coerceAtLeast(0L) } > 0L) {
                            keptRanged = true
                        } else {
                            part.delete()
                            meta.delete()
                        }
                    }
                }
                if (!partOk && !keptRanged && !ctrl.cancelFlag.get()) {
                    partOk = runSingleStreamDownload(
                        ctrl, probe.finalUrl, name, mime, part, meta, probe.totalBytes, probe.acceptRanges, probe.etag, ua, reportProgress
                    )
                }
                return partOk
            }

            // Download video and audio concurrently: 2x faster and avoids YouTube multi-range 403 drops.
            val audioOk = java.util.concurrent.atomic.AtomicBoolean(false)
            val audioThread = Thread({
                audioOk.set(downloadDashPart(ctrl.audioUrl, aPart, reportProgress = false))
            }, "yue-dash-audio-${ctrl.taskId}").apply { start() }
            val videoOk = downloadDashPart(ctrl.url, vPart, reportProgress = true)
            runCatching { audioThread.join() }
            val ok = videoOk && audioOk.get()

            if (ctrl.cancelRequested) {
                dropTemps = true
                DownloadCoordinator.deleteRecord(app, ctrl.taskId)
                cancelTaskProgressNotif(ctrl.taskId)
                return
            }
            if (ctrl.waitRequested && !ctrl.pauseRequested) {
                park(ctrl, DownloadNetwork.WAIT_WIFI, record(DownloadCoordinator.STATUS_WAITING))
                return
            }
            if (ctrl.pauseRequested) {
                val code = if (ctrl.bgLimited) DownloadNetwork.ERR_BG_LIMIT else 0
                DownloadCoordinator.recordOrUpsert(app, record(DownloadCoordinator.STATUS_PAUSED, code), ctrl.incognito)
                postPausedOrFailedNotification(
                    ctrl.taskId, name, 0L, saved(), isFailed = false,
                    statusOverride = if (code != 0) DownloadNetwork.reasonText(this, code) else null
                )
                return
            }
            val merged = ok && runCatching { muxHlsStreamsToMp4(vPart, aPart, muxed, false) }.getOrDefault(false) &&
                muxed.length() > 0L
            if (!merged) {
                if (ok) ctrl.note(DownloadNetwork.ERR_SAVE)
                val blockNow = DownloadNetwork.blockReason(this)
                if (blockNow != DownloadNetwork.ERR_NONE) {
                    park(ctrl, blockNow, record(DownloadCoordinator.STATUS_WAITING))
                } else {
                    val code = if (ctrl.error != 0) ctrl.error else DownloadNetwork.ERR_UNKNOWN
                    DownloadCoordinator.recordOrUpsert(app, record(DownloadCoordinator.STATUS_FAILED, code), ctrl.incognito)
                    postPausedOrFailedNotification(ctrl.taskId, name, 0L, saved(), isFailed = true, errorCode = code)
                }
                return
            }
            val (thumbPath, thumbBmp) = DownloadCoordinator.makeThumb(app, ctrl.taskId, muxed, name, mime, ctrl.incognito)
            val exported = DownloadCoordinator.exportCompletedPartFile(app, muxed, name, mime)
            if (exported == null) {
                ctrl.note(DownloadNetwork.ERR_SAVE)
                DownloadCoordinator.recordOrUpsert(app, record(DownloadCoordinator.STATUS_FAILED, DownloadNetwork.ERR_SAVE), ctrl.incognito)
                postPausedOrFailedNotification(ctrl.taskId, name, 0L, saved(), isFailed = true, errorCode = DownloadNetwork.ERR_SAVE)
                return
            }
            dropTemps = true
            val (finalUri, writtenBytes, cleanName) = exported
            DownloadCoordinator.recordOrUpsert(
                app,
                YuePrefsClient.DownloadRecord(
                    ctrl.taskId, cleanName, ctrl.url, finalUri.toString(), mime,
                    writtenBytes, writtenBytes, DownloadCoordinator.STATUS_COMPLETED, false, ctrl.refererUrl, "",
                    thumbPath = thumbPath
                ),
                ctrl.incognito
            )
            cancelTaskProgressNotif(ctrl.taskId)
            DownloadCoordinator.postCompletedNotification(app, ctrl.taskId, cleanName, finalUri, mime, thumbBmp)
        } catch (e: Exception) {
            if (!ctrl.cancelRequested) {
                ctrl.note(DownloadNetwork.fromException(e))
                DownloadCoordinator.recordOrUpsert(app, record(DownloadCoordinator.STATUS_FAILED, ctrl.error), ctrl.incognito)
                postPausedOrFailedNotification(ctrl.taskId, name, 0L, saved(), isFailed = true, errorCode = ctrl.error)
            } else {
                dropTemps = true
            }
        } finally {
            runCatching { muxed.delete() }
            if (dropTemps) DownloadCoordinator.clearDashTemps(app, ctrl.taskId)
            if (!ctrl.waiting && ctrl.runId == myRun) finishTask(ctrl.taskId)
        }
    }

    private fun executeHlsTask(ctrl: TaskControl) {
        val app = applicationContext
        val tmpPrimary = HlsResumeState.primaryFile(app, ctrl.taskId)
        val tmpAudio = if (ctrl.audioUrl.isNotEmpty() && !ctrl.audioOnly) HlsResumeState.audioFile(app, ctrl.taskId) else null
        val tmpMuxed = HlsResumeState.muxFile(app, ctrl.taskId)

        val baseName = ctrl.filename.substringBeforeLast('.').ifBlank { "yue_video_${System.currentTimeMillis()}" }
        val initialExt = if (ctrl.audioOnly) "m4a" else "mp4"
        val initialName = "$baseName.$initialExt"
        val initialMime = if (ctrl.audioOnly) "audio/mp4" else "video/mp4"

        // Temp files stay for a pause, a network wait or a failure, so the next run resumes.
        var dropTemps = false
        val myRun = ctrl.runId
        try {
            ctrl.error = 0
            if (DownloadNetwork.blockReason(this) != DownloadNetwork.ERR_NONE) {
                hlsFailOrPark(ctrl, initialName, initialMime)
                return
            }
            val state = HlsResumeState.forTask(app, ctrl.taskId, ctrl.audioUrl, ctrl.audioOnly)
            val savedBytes = state.videoBytes + state.audioBytes
            DownloadCoordinator.updateLiveProgress(
                ctrl.taskId,
                DownloadCoordinator.LiveProgress(0, savedBytes, 0L, 0L, DownloadCoordinator.STATUS_RUNNING, initialName, initialMime)
            )
            DownloadCoordinator.recordOrUpsert(
                app,
                YuePrefsClient.DownloadRecord(
                    ctrl.taskId, initialName, ctrl.url, "", initialMime,
                    0L, savedBytes, DownloadCoordinator.STATUS_RUNNING, true, ctrl.refererUrl, ""
                ),
                ctrl.incognito
            )
            refreshProgressNotification(force = true)

            val cookie = if (!ctrl.incognito && ctrl.url.startsWith("https://")) {
                CookieManager.getInstance().getCookie(ctrl.url)?.takeIf { it.isNotEmpty() }
                    ?: CookieManager.getInstance().getCookie(ctrl.refererUrl).orEmpty()
            } else ""
            val ua = UserAgentManager.cleanMobileUserAgent(app)
            val hasSepAudio = tmpAudio != null

            // Stopped by the user: a pause keeps what was fetched, a cancel drops it.
            // Wi-Fi only on mobile data: wait for Wi-Fi with what was fetched.
            fun stoppedByUser(bytes: Long): Boolean {
                if (ctrl.waitRequested && !ctrl.pauseRequested && !ctrl.cancelRequested) {
                    park(ctrl, DownloadNetwork.WAIT_WIFI, YuePrefsClient.DownloadRecord(
                        ctrl.taskId, initialName, ctrl.url, "", initialMime,
                        0L, bytes, DownloadCoordinator.STATUS_WAITING, true, ctrl.refererUrl, ""
                    ))
                    return true
                }
                if (ctrl.cancelRequested) {
                    dropTemps = true
                    DownloadCoordinator.deleteRecord(app, ctrl.taskId)
                    cancelTaskProgressNotif(ctrl.taskId)
                    return true
                }
                if (ctrl.pauseRequested) {
                    val code = if (ctrl.bgLimited) DownloadNetwork.ERR_BG_LIMIT else 0
                    DownloadCoordinator.recordOrUpsert(
                        app,
                        YuePrefsClient.DownloadRecord(
                            ctrl.taskId, initialName, ctrl.url, "", initialMime,
                            0L, bytes, DownloadCoordinator.STATUS_PAUSED, true, ctrl.refererUrl, "", errorCode = code
                        ),
                        ctrl.incognito
                    )
                    postPausedOrFailedNotification(
                        ctrl.taskId, initialName, 0L, bytes, isFailed = false,
                        statusOverride = if (code != 0) DownloadNetwork.reasonText(this, code) else null
                    )
                    return true
                }
                return false
            }

            var isFmp4 = state.videoFmp4
            if (!(state.videoDone && tmpPrimary.length() >= state.videoBytes && state.videoBytes > 0L)) {
                if (!tmpPrimary.exists()) tmpPrimary.createNewFile()
                val primaryPfd = ParcelFileDescriptor.open(tmpPrimary, ParcelFileDescriptor.MODE_READ_WRITE)
                val resPrimary = try {
                    YueNative.nativeHlsDownloadToFd(
                        ctrl.taskId, ctrl.url, vn.tp.yue.media.SniffRules.refererHeader(ctrl.refererUrl), cookie, ua, primaryPfd.fd,
                        state.videoSegs, state.videoBytes,
                        object : YueNative.HlsProgressCallback {
                            override fun onProgress(percent: Int, bytesWritten: Long, segmentsDone: Int, segmentsTotal: Int) {
                                state.videoSegs = segmentsDone
                                state.videoBytes = bytesWritten
                                state.save()
                                val uiPct = if (hasSepAudio) (percent * 80) / 100 else percent
                                DownloadCoordinator.updateLiveProgress(
                                    ctrl.taskId,
                                    DownloadCoordinator.LiveProgress(uiPct, bytesWritten, 0L, 0L, DownloadCoordinator.STATUS_RUNNING, initialName, initialMime)
                                )
                                refreshProgressNotification(force = false)
                            }
                        }
                    )
                } finally {
                    runCatching { primaryPfd.close() }
                }
                if (stoppedByUser(state.videoBytes)) return
                if (!resPrimary.startsWith("OK\t")) {
                    hlsFailOrPark(ctrl, initialName, initialMime, state.videoBytes)
                    return
                }
                isFmp4 = resPrimary.split('\t').getOrNull(2) == "1"
                state.videoDone = true
                state.videoFmp4 = isFmp4
                state.videoBytes = tmpPrimary.length()
                state.save()
            }
            var audioDownloaded = false

            if (tmpAudio != null && !ctrl.cancelFlag.get()) {
                val audCookie = if (!ctrl.incognito && ctrl.audioUrl.startsWith("https://")) {
                    CookieManager.getInstance().getCookie(ctrl.audioUrl)?.takeIf { it.isNotEmpty() } ?: cookie
                } else ""
                if (!tmpAudio.exists()) tmpAudio.createNewFile()
                val audPfd = ParcelFileDescriptor.open(tmpAudio, ParcelFileDescriptor.MODE_READ_WRITE)
                val resAudio = try {
                    YueNative.nativeHlsDownloadToFd(
                        ctrl.taskId - 10_000_000L, ctrl.audioUrl, vn.tp.yue.media.SniffRules.refererHeader(ctrl.refererUrl), audCookie, ua, audPfd.fd,
                        state.audioSegs, state.audioBytes,
                        object : YueNative.HlsProgressCallback {
                            override fun onProgress(percent: Int, bytesWritten: Long, segmentsDone: Int, segmentsTotal: Int) {
                                state.audioSegs = segmentsDone
                                state.audioBytes = bytesWritten
                                state.save()
                                val uiPct = 80 + ((percent * 18) / 100)
                                DownloadCoordinator.updateLiveProgress(
                                    ctrl.taskId,
                                    DownloadCoordinator.LiveProgress(uiPct, state.videoBytes + bytesWritten, 0L, 0L, DownloadCoordinator.STATUS_RUNNING, initialName, initialMime)
                                )
                                refreshProgressNotification(force = false)
                            }
                        }
                    )
                } finally {
                    runCatching { audPfd.close() }
                }
                if (stoppedByUser(state.videoBytes + state.audioBytes)) return
                audioDownloaded = resAudio.startsWith("OK\t") && tmpAudio.length() > 0L
                if (!audioDownloaded && DownloadNetwork.blockReason(this) != DownloadNetwork.ERR_NONE) {
                    // The audio track stopped because the network went: wait and finish it, rather
                    // than saving a silent video.
                    hlsFailOrPark(ctrl, initialName, initialMime, state.videoBytes + state.audioBytes)
                    return
                }
            }

            // Remux with Android's built-in MediaExtractor + MediaMuxer:
            // - Combines separate video + audio HLS tracks into 1 playable .mp4
            // - Cleanly remuxes compatible .ts streams into .mp4, or saves true .ts extension if raw TS
            val muxOk = try {
                muxHlsStreamsToMp4(tmpPrimary, if (audioDownloaded) tmpAudio else null, tmpMuxed, ctrl.audioOnly)
            } catch (_: Throwable) {
                false
            }

            val (uploadFile, finalOutName, finalOutMime) = when {
                muxOk && tmpMuxed.exists() && tmpMuxed.length() > 0L ->
                    Triple(tmpMuxed, "$baseName.${if (ctrl.audioOnly) "m4a" else "mp4"}", initialMime)
                ctrl.audioOnly ->
                    Triple(tmpPrimary, "$baseName.${if (isFmp4) "m4a" else "ts"}", if (isFmp4) "audio/mp4" else "video/mp2t")
                isFmp4 ->
                    Triple(tmpPrimary, "$baseName.mp4", "video/mp4")
                else ->
                    Triple(tmpPrimary, "$baseName.ts", "video/mp2t")
            }

            val (thumbPath, thumbBmp) = DownloadCoordinator.makeThumb(app, ctrl.taskId, uploadFile, finalOutName, finalOutMime, ctrl.incognito)
            val mp3Out = if (ctrl.convertToMp3) {
                vn.tp.yue.media.AudioConvertRunner.convertFileToMp3AndPublish(app, uploadFile, finalOutName, ctrl.incognito)
            } else null
            val outMimeHls = if (mp3Out != null) "audio/mpeg" else finalOutMime
            val exported = mp3Out ?: DownloadCoordinator.exportCompletedPartFile(app, uploadFile, finalOutName, finalOutMime)
            if (exported != null) {
                dropTemps = true
                val (finalUri, writtenBytes, cleanName) = exported
                DownloadCoordinator.recordOrUpsert(
                    app,
                    YuePrefsClient.DownloadRecord(
                        ctrl.taskId, cleanName, ctrl.url, finalUri.toString(), outMimeHls,
                        writtenBytes, writtenBytes, DownloadCoordinator.STATUS_COMPLETED, true, ctrl.refererUrl, "",
                        thumbPath = thumbPath
                    ),
                    ctrl.incognito
                )
                cancelTaskProgressNotif(ctrl.taskId)
                DownloadCoordinator.postCompletedNotification(app, ctrl.taskId, cleanName, finalUri, outMimeHls, thumbBmp)
            } else {
                ctrl.note(DownloadNetwork.ERR_SAVE)
                hlsFailOrPark(ctrl, initialName, initialMime, state.videoBytes + state.audioBytes)
            }
        } catch (e: Exception) {
            if (!ctrl.cancelRequested) {
                ctrl.note(DownloadNetwork.fromException(e))
                hlsFailOrPark(ctrl, initialName, initialMime)
            } else {
                dropTemps = true
            }
        } finally {
            runCatching { tmpMuxed.delete() }
            if (dropTemps) HlsResumeState.clear(app, ctrl.taskId)
            if (!ctrl.waiting && ctrl.runId == myRun) finishTask(ctrl.taskId)
        }
    }

    /** Offline: wait and resume from the last whole segment. Otherwise fail with the reason (Retry resumes too). */
    private fun hlsFailOrPark(ctrl: TaskControl, name: String, mime: String, bytes: Long = 0L) {
        val rec = YuePrefsClient.DownloadRecord(
            ctrl.taskId, name, ctrl.url, "", mime, 0L, bytes, DownloadCoordinator.STATUS_FAILED, true, ctrl.refererUrl, ""
        )
        val block = DownloadNetwork.blockReason(this)
        if (block != DownloadNetwork.ERR_NONE) {
            park(ctrl, block, rec)
            return
        }
        val code = if (ctrl.error != 0) ctrl.error else DownloadNetwork.ERR_UNKNOWN
        DownloadCoordinator.recordOrUpsert(applicationContext, rec.copy(errorCode = code), ctrl.incognito)
        postPausedOrFailedNotification(ctrl.taskId, name, 0L, bytes, isFailed = true, errorCode = code)
    }

    private fun muxHlsStreamsToMp4(primaryFile: File, separateAudioFile: File?, outFile: File, audioOnly: Boolean): Boolean {
        val sources = ArrayList<Triple<MediaExtractor, Int, MediaFormat>>()
        val muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var muxStarted = false
        try {
            if (!audioOnly) {
                val vExt = MediaExtractor().apply { setDataSource(primaryFile.absolutePath) }
                var vIdx = -1
                var aInPrimaryIdx = -1
                for (i in 0 until vExt.trackCount) {
                    val fmt = vExt.getTrackFormat(i)
                    val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                    if (vIdx < 0 && mime.startsWith("video/")) {
                        vExt.selectTrack(i)
                        vIdx = muxer.addTrack(fmt)
                        sources.add(Triple(vExt, vIdx, fmt))
                    } else if (separateAudioFile == null && aInPrimaryIdx < 0 && mime.startsWith("audio/")) {
                        val aExtSame = MediaExtractor().apply {
                            setDataSource(primaryFile.absolutePath)
                            selectTrack(i)
                        }
                        aInPrimaryIdx = muxer.addTrack(fmt)
                        sources.add(Triple(aExtSame, aInPrimaryIdx, fmt))
                    }
                }
                if (vIdx < 0) {
                    runCatching { vExt.release() }
                    return false
                }
            }
            val audSrcFile = separateAudioFile ?: if (audioOnly) primaryFile else null
            if (audSrcFile != null && audSrcFile.exists()) {
                val aExt = MediaExtractor().apply { setDataSource(audSrcFile.absolutePath) }
                var addedAudio = false
                for (i in 0 until aExt.trackCount) {
                    val fmt = aExt.getTrackFormat(i)
                    val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                    if (mime.startsWith("audio/")) {
                        aExt.selectTrack(i)
                        val trackId = muxer.addTrack(fmt)
                        sources.add(Triple(aExt, trackId, fmt))
                        addedAudio = true
                        break
                    }
                }
                if (!addedAudio) runCatching { aExt.release() }
            }
            if (sources.isEmpty()) return false
            muxer.start()
            muxStarted = true
            val bufSize = 1024 * 1024
            val buf = ByteBuffer.allocate(bufSize)
            val info = MediaCodec.BufferInfo()
            for ((ext, outTrack, fmt) in sources) {
                val isVideo = fmt.getString(MediaFormat.KEY_MIME).orEmpty().startsWith("video/")
                val isAac = fmt.getString(MediaFormat.KEY_MIME) == MediaFormat.MIMETYPE_AUDIO_AAC
                val sampleRate = if (fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) else 0
                var lastPtsUs = -1L
                val adtsClock = AdtsClock()
                while (true) {
                    buf.clear()
                    val sampleSize = ext.readSampleData(buf, 0)
                    if (sampleSize < 0) break
                    val rawPts = ext.sampleTime
                    val sf = ext.sampleFlags
                    @Suppress("DEPRECATION")
                    var mf = 0
                    if ((sf and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) mf = mf or MediaCodec.BUFFER_FLAG_KEY_FRAME
                    if ((sf and MediaExtractor.SAMPLE_FLAG_PARTIAL_FRAME) != 0) mf = mf or MediaCodec.BUFFER_FLAG_PARTIAL_FRAME
                    if (isAac && sampleRate > 0 && sampleSize >= 7 && isAdts(buf, 0)) {
                        // MPEG-TS hands over whole PES packets: several ADTS frames, headers included.
                        // MP4 needs one raw frame per sample, so split and strip them.
                        lastPtsUs = writeAdtsFrames(muxer, outTrack, buf, sampleSize, rawPts, sampleRate, lastPtsUs, info, adtsClock)
                    } else {
                        // Video keeps its own times (B-frames run backwards in decode order);
                        // audio is only nudged forward if a stream repeats a time.
                        val pts = if (!isVideo && rawPts <= lastPtsUs) lastPtsUs + 1L else rawPts
                        lastPtsUs = maxOf(lastPtsUs, pts)
                        info.offset = 0
                        info.size = sampleSize
                        info.presentationTimeUs = pts
                        info.flags = mf
                        muxer.writeSampleData(outTrack, buf, info)
                    }
                    ext.advance()
                }
            }
            return true
        } finally {
            for ((ext, _, _) in sources) runCatching { ext.release() }
            if (muxStarted) runCatching { muxer.stop() }
            runCatching { muxer.release() }
        }
    }

    private fun isAdts(b: ByteBuffer, at: Int): Boolean =
        (b.get(at).toInt() and 0xFF) == 0xFF && (b.get(at + 1).toInt() and 0xF6) == 0xF0

    /**
     * Running time of split AAC frames. Packet times from MPEG-TS are rounded to 90 kHz and land a
     * little before the frames already counted, which the MP4 writer rejects; so frames are timed
     * from the first packet at exactly 1024 samples each, and only a real jump in the stream
     * (over 100 ms either way) takes the packet's own time again.
     */
    private class AdtsClock {
        var baseUs = Long.MIN_VALUE
        var frames = 0L
    }

    /** Writes each ADTS frame in [buf] as its own raw AAC sample; returns the last time used. */
    private fun writeAdtsFrames(
        muxer: MediaMuxer, track: Int, buf: ByteBuffer, size: Int, packetPtsUs: Long,
        sampleRate: Int, lastPts: Long, info: MediaCodec.BufferInfo, clock: AdtsClock
    ): Long {
        fun timeOf(frames: Long) = clock.baseUs + (frames * 1024L * 1_000_000L + sampleRate / 2) / sampleRate
        if (clock.baseUs == Long.MIN_VALUE || kotlin.math.abs(packetPtsUs - timeOf(clock.frames)) > 100_000L) {
            clock.baseUs = packetPtsUs
            clock.frames = 0L
        }
        var pos = 0
        var last = lastPts
        while (pos + 7 <= size && isAdts(buf, pos)) {
            val b3 = buf.get(pos + 3).toInt() and 0xFF
            val b4 = buf.get(pos + 4).toInt() and 0xFF
            val b5 = buf.get(pos + 5).toInt() and 0xFF
            val b6 = buf.get(pos + 6).toInt() and 0xFF
            val frameLen = ((b3 and 0x03) shl 11) or (b4 shl 3) or ((b5 and 0xE0) shr 5)
            val header = if ((buf.get(pos + 1).toInt() and 0x01) == 0) 9 else 7
            if (frameLen <= header || pos + frameLen > size) break
            val pts = timeOf(clock.frames)
            val t = if (pts <= last) last + 1L else pts
            info.offset = pos + header
            info.size = frameLen - header
            info.presentationTimeUs = t
            info.flags = MediaCodec.BUFFER_FLAG_KEY_FRAME
            muxer.writeSampleData(track, buf, info)
            last = t
            clock.frames += (b6 and 0x03) + 1
            pos += frameLen
        }
        return last
    }

    private fun reportProgressTick(
        taskId: Long,
        done: Long,
        total: Long,
        filename: String,
        mime: String,
        lastSpeedBytes: AtomicLong,
        lastSpeedMs: AtomicLong,
        lastSpeedBps: AtomicLong
    ) {
        val now = System.currentTimeMillis()
        val dt = now - lastSpeedMs.get()
        if (dt >= 650L) {
            val prevBytes = lastSpeedBytes.getAndSet(done)
            lastSpeedMs.set(now)
            val delta = (done - prevBytes).coerceAtLeast(0L)
            lastSpeedBps.set((delta * 1000L) / dt.coerceAtLeast(1L))
        }
        val pct = if (total > 0L) ((done * 100L) / total).toInt().coerceIn(0, 100) else 0
        DownloadCoordinator.updateLiveProgress(
            taskId,
            DownloadCoordinator.LiveProgress(pct, done, total, lastSpeedBps.get(), DownloadCoordinator.STATUS_RUNNING, filename, mime)
        )
        refreshProgressNotification(force = false)
    }

    private fun finishTask(taskId: Long) {
        activeTasks.remove(taskId)
        DownloadCoordinator.removeLiveProgress(taskId)
        if (activeTasks.isEmpty()) {
            releaseWakeLock()
            stopForegroundCompat()
            stopSelf()
        } else {
            refreshProgressNotification(force = true)
        }
    }

    private fun refreshProgressNotification(force: Boolean) {
        val now = System.currentTimeMillis()
        if (!force && now - lastNotifUpdateMs < 700L) return
        lastNotifUpdateMs = now
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        val tasks = activeTasks.values.toList()
        if (tasks.isEmpty()) return
        val primary = tasks.first()
        nm.cancel(taskNotifId(primary.taskId))
        nm.notify(NOTIF_PROGRESS_ID, buildTaskProgressNotification(primary))
        for (i in 1 until tasks.size) {
            val t = tasks[i]
            nm.notify(taskNotifId(t.taskId), buildTaskProgressNotification(t))
        }
    }

    private fun taskNotifId(taskId: Long): Int = NOTIF_TASK_BASE + ((taskId and 0x3FFF).toInt())

    private fun cancelTaskProgressNotif(taskId: Long) {
        try {
            val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(taskNotifId(taskId))
        } catch (_: RuntimeException) {
        }
    }

    private fun cancelTaskStateNotif(taskId: Long) {
        try {
            val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            nm.cancel(NOTIF_STATE_BASE + ((taskId and 0x3FFF).toInt()))
        } catch (_: RuntimeException) {
        }
    }

    private fun buildTaskProgressNotification(ctrl: TaskControl?): Notification {
        val live = ctrl?.let { DownloadCoordinator.activeProgress[it.taskId] }
        val title = ctrl?.filename ?: getString(R.string.downloads)
        val pct = live?.percent ?: 0
        val speedText = if ((live?.speedBps ?: 0L) > 0L) " \u2022 ${DownloadCoordinator.formatSpeed(live!!.speedBps)}" else ""
        val etaText = if (live != null) {
            val eta = DownloadCoordinator.formatEta(live.totalBytes, live.downloadedBytes, live.speedBps)
            if (eta.isNotEmpty()) " \u2022 $eta" else ""
        } else ""
        val sizeText = DownloadCoordinator.formatSize(live?.downloadedBytes ?: 0L)
        val sub = when {
            ctrl?.waiting == true -> DownloadNetwork.waitText(this, ctrl.waitReason)
            live?.status == DownloadCoordinator.STATUS_QUEUED -> getString(R.string.download_status_queued)
            ctrl?.isHls == true -> getString(R.string.download_hls_merging, pct) + (if (sizeText != "0 B") " \u2022 $sizeText" else "")
            (live?.totalBytes ?: 0L) > 0L -> "$pct% \u2022 $sizeText / ${DownloadCoordinator.formatSize(live!!.totalBytes)}$speedText$etaText"
            live != null && live.downloadedBytes > 0L -> "$sizeText$speedText"
            else -> getString(R.string.download_started)
        }

        val openPi = PendingIntent.getActivity(
            this,
            51,
            Intent(this, YueDownloadsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CH_PROGRESS) else @Suppress("DEPRECATION") Notification.Builder(this)
        builder.setSmallIcon(R.drawable.ic_stat_yue)
            .setContentTitle(title)
            .setContentText(sub)
            .setContentIntent(openPi)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(100, pct, (live?.totalBytes ?: 0L) <= 0L && (live?.percent ?: 0) == 0)
        if (Build.VERSION.SDK_INT >= 31) {
            builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        }
        // Status bar island (Live Updates): chip shows the percentage once the size is known.
        vn.tp.yue.core.YueLiveUpdate.promote(this, builder, if ((live?.totalBytes ?: 0L) > 0L) "$pct%" else null)

        val reqBase = ((ctrl?.taskId ?: 0L) and 0x1FFF).toInt() * 4
        if (ctrl != null) {
            val pausePi = PendingIntent.getBroadcast(
                this,
                300 + reqBase,
                Intent(this, DownloadActionReceiver::class.java).apply {
                    action = ACTION_PAUSE
                    putExtra(EXTRA_TASK_ID, ctrl.taskId)
                },
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            builder.addAction(Notification.Action.Builder(null, getString(R.string.download_action_pause), pausePi).build())
        }
        if (ctrl != null) {
            val cancelPi = PendingIntent.getBroadcast(
                this,
                301 + reqBase,
                Intent(this, DownloadActionReceiver::class.java).apply {
                    action = ACTION_CANCEL
                    putExtra(EXTRA_TASK_ID, ctrl.taskId)
                    putExtra(EXTRA_PART_PATH, ctrl.partPath)
                },
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )
            builder.addAction(Notification.Action.Builder(null, getString(R.string.cancel), cancelPi).build())
        }
        return builder.build()
    }

    private fun postPausedOrFailedNotification(
        taskId: Long,
        filename: String,
        totalBytes: Long,
        downloadedBytes: Long,
        isFailed: Boolean,
        errorCode: Int = 0,
        statusOverride: String? = null
    ) {
        cancelTaskProgressNotif(taskId)
        if (isFailed) DownloadCoordinator.showFailedToast(this, filename, errorCode)
        val pct = if (totalBytes > 0L) ((downloadedBytes * 100L) / totalBytes).toInt().coerceIn(0, 100) else 0
        val sizeNote = if (downloadedBytes > 0L && totalBytes > 0L) {
            " ($pct% \u2022 ${DownloadCoordinator.formatSize(downloadedBytes)} / ${DownloadCoordinator.formatSize(totalBytes)})"
        } else ""
        val statusText = if (statusOverride != null) {
            statusOverride + sizeNote
        } else if (isFailed) {
            (if (errorCode != 0) DownloadNetwork.reasonText(this, errorCode) else getString(R.string.download_failed)) + sizeNote
        } else if (downloadedBytes > 0L) {
            "${getString(R.string.download_status_paused)} ($pct% \u2022 ${DownloadCoordinator.formatSize(downloadedBytes)})"
        } else {
            getString(R.string.download_status_paused)
        }
        val openPi = PendingIntent.getActivity(
            this,
            51,
            Intent(this, YueDownloadsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val reqBase = ((taskId and 0x1FFF).toInt()) * 4
        val resumePi = PendingIntent.getBroadcast(
            this,
            302 + reqBase,
            Intent(this, DownloadActionReceiver::class.java).apply {
                action = ACTION_RESUME
                putExtra(EXTRA_TASK_ID, taskId)
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val cancelPi = PendingIntent.getBroadcast(
            this,
            303 + reqBase,
            Intent(this, DownloadActionReceiver::class.java).apply {
                action = ACTION_CANCEL
                putExtra(EXTRA_TASK_ID, taskId)
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CH_PROGRESS) else @Suppress("DEPRECATION") Notification.Builder(this)
        val notif = builder
            .setSmallIcon(R.drawable.ic_stat_yue)
            .setContentTitle(filename)
            .setContentText(statusText)
            .setContentIntent(openPi)
            .setOngoing(false)
            .setAutoCancel(false)
            .setProgress(100, pct, false)
            .addAction(
                Notification.Action.Builder(
                    null,
                    getString(if (isFailed) R.string.download_action_retry else R.string.download_action_resume),
                    resumePi
                ).build()
            )
            .addAction(Notification.Action.Builder(null, getString(R.string.cancel), cancelPi).build())
            .build()
        try {
            val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIF_STATE_BASE + ((taskId and 0x3FFF).toInt()), notif)
        } catch (_: RuntimeException) {
        }
    }

    private fun promoteForeground(notif: Notification) {
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(NOTIF_PROGRESS_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else {
                startForeground(NOTIF_PROGRESS_ID, notif)
            }
        } catch (_: RuntimeException) {
        }
    }

    @Suppress("DEPRECATION")
    private fun stopForegroundCompat() {
        try {
            if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE) else stopForeground(true)
            val nm = getSystemService(NOTIFICATION_SERVICE) as? NotificationManager
            nm?.cancel(NOTIF_PROGRESS_ID)
        } catch (_: RuntimeException) {
        }
    }

    private fun ensureChannels() {
        if (Build.VERSION.SDK_INT >= 26) {
            val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(
                NotificationChannel(CH_PROGRESS, getString(R.string.download_notif_channel), NotificationManager.IMPORTANCE_LOW).apply {
                    setShowBadge(false)
                }
            )
            nm.createNotificationChannel(
                NotificationChannel(CH_COMPLETE, getString(R.string.download_notif_complete), NotificationManager.IMPORTANCE_DEFAULT).apply {
                    setShowBadge(true)
                }
            )
        }
    }

    private fun acquireWakeLock() {
        try {
            if (wakeLock?.isHeld == false) wakeLock?.acquire(2 * 60 * 60 * 1000L)
        } catch (_: RuntimeException) {
        }
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: RuntimeException) {
        }
    }

    override fun onDestroy() {
        handler.removeCallbacks(waitCheck)
        netCallback?.let { cb ->
            runCatching { (getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager).unregisterNetworkCallback(cb) }
        }
        netCallback = null
        isRunning = false
        releaseWakeLock()
        queueExecutor.shutdownNow()
        segmentPool.shutdownNow()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private data class ProbeResult(
        val finalUrl: String,
        val totalBytes: Long,
        val acceptRanges: Boolean,
        val etag: String,
        val mimeType: String,
        val suggestedName: String
    )

    private data class LoadedMeta(
        val finalUrl: String,
        val totalBytes: Long,
        val etag: String,
        val segments: List<SegState>
    )

    private data class ConnResult(val conn: HttpURLConnection?, val code: Int)

    private fun probeRemote(urlStr: String, referer: String, incognito: Boolean, ua: String): ProbeResult? {
        // HEAD only: never send a Range probe that could consume one-time tokens or poison ctrl.error.
        val conn = openRedirectAware(urlStr, referer, incognito, ua, "HEAD", null, "") ?: return null
        return try {
            val code = conn.responseCode
            if (code !in 200..299) return null
            val finalUrl = conn.url?.toString() ?: urlStr
            val contentRange = conn.getHeaderField("Content-Range").orEmpty()
            val totalFromRange = contentRange.substringAfterLast('/', "").toLongOrNull() ?: -1L
            val cl = conn.contentLengthLongCompat()
            val total = if (totalFromRange > 0L) totalFromRange else if (cl > 0L) cl else 0L
            val acceptRanges = code == HttpURLConnection.HTTP_PARTIAL ||
                conn.getHeaderField("Accept-Ranges").orEmpty().contains("bytes", ignoreCase = true)
            val etag = conn.getHeaderField("ETag").orEmpty().ifBlank { conn.getHeaderField("Last-Modified").orEmpty() }
            val ct = conn.contentType?.substringBefore(';')?.trim().orEmpty()
            val cd = conn.getHeaderField("Content-Disposition").orEmpty()
            val suggested = DownloadCoordinator.resolveSmartFileName(finalUrl, cd, ct, "")
            ProbeResult(finalUrl, total, acceptRanges, etag, ct, suggested)
        } catch (_: Exception) {
            null
        } finally {
            conn.disconnect()
        }
    }

    private fun openRedirectAware(
        urlStr: String,
        referer: String,
        incognito: Boolean,
        ua: String,
        method: String,
        rangeHeader: String?,
        ifRange: String,
        ctrl: TaskControl? = null
    ): HttpURLConnection? = openRedirectAwareWithCode(
        urlStr = urlStr,
        referer = referer,
        incognito = incognito,
        ua = ua,
        method = method,
        rangeHeader = rangeHeader,
        ifRange = ifRange,
        ctrl = ctrl
    ).conn

    private fun openRedirectAwareWithCode(
        urlStr: String,
        referer: String,
        incognito: Boolean,
        ua: String,
        method: String,
        rangeHeader: String?,
        ifRange: String,
        ctrl: TaskControl? = null,
        origin: String = "",
        useRawReferer: Boolean = false,
        recordHttpError: Boolean = true
    ): ConnResult {
        var current = urlStr
        var redirects = 0
        while (redirects < 8) {
            if (!current.startsWith("https://") && !current.startsWith("http://")) return ConnResult(null, 0)
            val baseRef = if (useRawReferer) referer else vn.tp.yue.media.SniffRules.refererHeader(referer)
            val conn = (vn.tp.yue.core.YueNetBypass.open(URL(current)) as HttpURLConnection).apply {
                instanceFollowRedirects = false
                requestMethod = method
                connectTimeout = 15_000
                readTimeout = 25_000
                val (effUa, effRef) = vn.tp.yue.media.YouTubeExtractor.resolveDownloadHeaders(
                    current, ua, baseRef
                )
                setRequestProperty("User-Agent", effUa)
                setRequestProperty("Accept", "*/*")
                setRequestProperty("Accept-Language", "vi-VN,vi;q=0.9,en-US;q=0.8,en;q=0.7")
                if (effRef.isNotEmpty()) setRequestProperty("Referer", effRef)
                if (origin.isNotEmpty()) setRequestProperty("Origin", origin)
                // CookieManager only returns cookies scoped to `current`'s own domain/path, matching WebView.
                if (!incognito && current.startsWith("https://") &&
                    !current.contains(".googlevideo.com/videoplayback", ignoreCase = true)
                ) {
                    CookieManager.getInstance().getCookie(current)?.takeIf { it.isNotEmpty() }?.let {
                        setRequestProperty("Cookie", it)
                    }
                }
                if (!rangeHeader.isNullOrEmpty()) {
                    setRequestProperty("Range", rangeHeader)
                    if (ifRange.isNotEmpty() && !ifRange.startsWith("W/")) setRequestProperty("If-Range", ifRange)
                }
            }
            val code = try { conn.responseCode } catch (e: Exception) {
                ctrl?.note(DownloadNetwork.fromException(e))
                conn.disconnect()
                return ConnResult(null, 0)
            }
            if (code >= 400) {
                if (recordHttpError) ctrl?.note(DownloadNetwork.fromHttp(code))
                if (code !in 301..308) return ConnResult(conn, code)
            }
            if (code in listOf(301, 302, 303, 307, 308)) {
                val loc = conn.getHeaderField("Location").orEmpty()
                conn.disconnect()
                if (loc.isEmpty()) return ConnResult(null, code)
                current = URL(URL(current), loc).toString()
                redirects++
                continue
            }
            return ConnResult(conn, code)
        }
        return ConnResult(null, 0)
    }

    private fun HttpURLConnection.contentLengthLongCompat(): Long =
        if (Build.VERSION.SDK_INT >= 24) contentLengthLong else contentLength.toLong()

    private fun buildInitialSegments(totalBytes: Long, count: Int): List<SegState> {
        val n = count.coerceIn(1, 8)
        val chunk = totalBytes / n
        val out = ArrayList<SegState>(n)
        var pos = 0L
        for (i in 0 until n) {
            val end = if (i == n - 1) totalBytes - 1L else (pos + chunk - 1L)
            out.add(SegState(pos, pos, end))
            pos = end + 1L
        }
        return out
    }

    private fun writeMeta(metaFile: File, finalUrl: String, total: Long, etag: String, segs: List<SegState>) {
        // Persist full segment table safely; ignore single-segment helper pass when caller already holds all
        val existing = if (segs.size == 1 && metaFile.exists()) readMeta(metaFile) else null
        val list = if (existing != null && existing.segments.size > 1) {
            val one = segs.first()
            existing.segments.map { if (it.start == one.start) one else it }
        } else segs
        try {
            val lines = StringBuilder()
            lines.append(total).append('\n')
                .append(etag.replace('\n', ' ')).append('\n')
                .append(finalUrl.replace('\n', ' ')).append('\n')
            for (s in list) {
                lines.append(s.start).append(',').append(s.cur).append(',').append(s.end).append('\n')
            }
            metaFile.writeText(lines.toString(), Charsets.UTF_8)
        } catch (_: Exception) {
        }
    }

    private fun readMeta(metaFile: File): LoadedMeta? {
        if (!metaFile.isFile) return null
        return try {
            val lines = metaFile.readLines(Charsets.UTF_8)
            if (lines.size < 4) return null
            val total = lines[0].toLongOrNull() ?: return null
            val etag = lines[1]
            val finalUrl = lines[2]
            val segs = lines.drop(3).mapNotNull { l ->
                val p = l.split(',')
                if (p.size != 3) null
                else SegState(p[0].toLong(), p[1].toLong(), p[2].toLong())
            }
            if (segs.isEmpty()) null else LoadedMeta(finalUrl, total, etag, segs)
        } catch (_: Exception) {
            null
        }
    }

    private fun currentDownloadedBytes(partFile: File, segs: List<SegState>?): Long {
        if (segs != null && segs.isNotEmpty()) {
            return segs.sumOf { (it.cur - it.start).coerceAtLeast(0L) }
        }
        return if (partFile.exists()) partFile.length() else 0L
    }

    private fun cleanupPartFiles(partFile: File) = cleanupPartFilesStatic(this, partFile)

    private fun offline(): Boolean = DownloadNetwork.blockReason(this) != DownloadNetwork.ERR_NONE

    /** Errors that another try cannot fix: stop at once and tell the user. */
    private fun hopeless(ctrl: TaskControl): Boolean = when (DownloadNetwork.base(ctrl.error)) {
        DownloadNetwork.ERR_LINK_EXPIRED, DownloadNetwork.ERR_CHANGED, DownloadNetwork.ERR_NO_SPACE -> true
        else -> false
    }

    /** Waits 1, 2, 4, 8, 15 s between tries; returns at once when the task is paused or cancelled. */
    private fun backoff(ctrl: TaskControl, attempt: Int) {
        val until = System.currentTimeMillis() + (1_000L shl (attempt - 1).coerceIn(0, 4)).coerceAtMost(15_000L)
        while (!ctrl.cancelFlag.get() && System.currentTimeMillis() < until) {
            try { Thread.sleep(200L) } catch (_: InterruptedException) { return }
        }
    }

    companion object {
        private const val CH_PROGRESS = "yue_downloads"
        private const val CH_COMPLETE = "yue_downloads_done"
        private const val NOTIF_PROGRESS_ID = 9101
        private const val NOTIF_TASK_BASE = 9120
        const val NOTIF_STATE_BASE = 9300
        private const val NOTIF_COMPLETE_BASE = 9200
        private const val MULTI_THRESHOLD_BYTES = 2L * 1024L * 1024L
        /** A range is split only when this much is left, so each half is worth a new connection. */
        private const val MIN_SPLIT_BYTES = 4L * 1024L * 1024L
        private const val MAX_SEGMENTS = 64
        /** How long the service waits in the foreground for the network before handing over to JobScheduler. */
        private const val WAIT_MAX_MS = 10L * 60_000L
        private const val WAIT_CHECK_MS = 30_000L
        /** Failed tries in a row before giving up; a try that saved data resets the count. */
        private const val MAX_ATTEMPTS = 6
        /** Hard cap on tries for one segment or stream, so a link that trickles cannot loop forever. */
        private const val MAX_ROUNDS = 60


        const val ACTION_START = "vn.tp.yue.downloads.START"
        const val ACTION_PAUSE = "vn.tp.yue.downloads.PAUSE"
        const val ACTION_RESUME = "vn.tp.yue.downloads.RESUME"
        const val ACTION_CANCEL = "vn.tp.yue.downloads.CANCEL"
        const val ACTION_PAUSE_ALL = "vn.tp.yue.downloads.PAUSE_ALL"
        const val ACTION_CANCEL_ALL = "vn.tp.yue.downloads.CANCEL_ALL"

        const val EXTRA_TASK_ID = "task_id"
        const val EXTRA_URL = "url"
        const val EXTRA_FILENAME = "filename"
        const val EXTRA_REFERER = "referer"
        const val EXTRA_MIME = "mime"
        const val EXTRA_INCOGNITO = "incognito"
        const val EXTRA_IS_HLS = "is_hls"
        const val EXTRA_PART_PATH = "part_path"
        const val EXTRA_AUDIO_URL = "audio_url"
        const val EXTRA_AUDIO_ONLY = "audio_only"
        const val EXTRA_UA = "user_agent"
        const val EXTRA_CONVERT_MP3 = "convert_mp3"

        @Volatile
        var isRunning: Boolean = false
            private set

        fun cleanupPartFilesStatic(ctx: Context, partFile: File) {
            if (DirectStore.isDirect(ctx, partFile)) DirectStore.delete(ctx, partFile) else runCatching { partFile.delete() }
            runCatching { metaFileFor(ctx, partFile).delete() }
        }

        /**
         * Segment table for a download. Next to an app-private .part; for a direct download in
         * shared storage it stays in app storage, named after the file's path.
         */
        fun metaFileFor(ctx: Context, partFile: File): File =
            if (DirectStore.isDirect(ctx, partFile)) {
                File(DownloadCoordinator.partDir(ctx), "ms_${Integer.toHexString(partFile.absolutePath.hashCode())}.meta")
            } else {
                File(partFile.parentFile, "${partFile.name}.meta")
            }
    }
}

/** Handles notification actions safely even when YueDownloadService is stopped in the background (Android 8+). */
class DownloadActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val appCtx = context.applicationContext
        if (action == DownloadNetwork.ACTION_RESUME_WAITING) {
            // Tapped on the "network is back" notification: starting the service is allowed now.
            val pending = goAsync()
            Thread {
                try { DownloadNetwork.resumeWaiting(appCtx, fromUser = true) } finally { pending.finish() }
            }.start()
            return
        }
        val taskId = intent.getLongExtra(YueDownloadService.EXTRA_TASK_ID, 0L)
        if (taskId == 0L) return
        val nm = appCtx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        nm?.cancel(YueDownloadService.NOTIF_STATE_BASE + ((taskId and 0x3FFF).toInt()))

        when (action) {
            YueDownloadService.ACTION_PAUSE -> {
                if (YueDownloadService.isRunning) {
                    runCatching {
                        appCtx.startService(Intent(appCtx, YueDownloadService::class.java).apply {
                            this.action = action
                            putExtra(YueDownloadService.EXTRA_TASK_ID, taskId)
                        })
                    }
                }
            }
            YueDownloadService.ACTION_RESUME -> {
                val rec = DownloadCoordinator.findRecordById(appCtx, taskId)
                if (rec != null) {
                    DownloadCoordinator.resumeOrRetryDownload(appCtx, rec)
                }
            }
            YueDownloadService.ACTION_CANCEL -> {
                if (YueDownloadService.isRunning) {
                    runCatching {
                        appCtx.startService(Intent(appCtx, YueDownloadService::class.java).apply {
                            this.action = action
                            putExtra(YueDownloadService.EXTRA_TASK_ID, taskId)
                            putExtra(YueDownloadService.EXTRA_PART_PATH, intent.getStringExtra(YueDownloadService.EXTRA_PART_PATH).orEmpty())
                        })
                    }
                } else {
                    val partPath = intent.getStringExtra(YueDownloadService.EXTRA_PART_PATH).orEmpty().ifEmpty {
                        DownloadCoordinator.findRecordById(appCtx, taskId)?.partPath.orEmpty()
                    }
                    if (partPath.isNotEmpty()) YueDownloadService.cleanupPartFilesStatic(context, File(partPath))
                    DownloadCoordinator.deleteRecord(appCtx, taskId)
                    DownloadCoordinator.removeLiveProgress(taskId)
                }
            }
        }
    }
}
