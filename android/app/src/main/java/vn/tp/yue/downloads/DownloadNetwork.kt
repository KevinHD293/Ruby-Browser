package vn.tp.yue.downloads

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import vn.tp.yue.R
import vn.tp.yue.YueApp
import vn.tp.yue.data.YuePrefsClient
import java.io.IOException
import java.net.ConnectException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/**
 * Why a download stopped, and when the network lets it go on.
 *
 * Error codes are stored on the download record as `ERR_* + httpStatus * 100`, so the list can say
 * "server refused (error 404)" without another column.
 */
object DownloadNetwork {

    const val ERR_NONE = 0
    const val ERR_NETWORK = 1
    const val ERR_NO_SPACE = 2
    const val ERR_LINK_EXPIRED = 3
    const val ERR_SERVER = 4
    const val ERR_CHANGED = 5
    const val ERR_BG_LIMIT = 6
    const val ERR_SAVE = 7
    const val ERR_UNKNOWN = 9
    /** Status reason for STATUS_WAITING: the download waits for Wi-Fi because of the Wi-Fi only setting. */
    const val WAIT_WIFI = 11

    private const val JOB_ID = 0x59_4E_45_54 // "YNET"
    private const val NOTIF_NETWORK_BACK = 9390
    const val ACTION_RESUME_WAITING = "vn.tp.yue.downloads.RESUME_WAITING"

    fun base(code: Int): Int = code % 100
    fun http(code: Int): Int = code / 100

    /** Which of two errors says more: a full disk beats a dead link beats a flaky network. */
    fun stronger(a: Int, b: Int): Int = if (rank(base(b)) > rank(base(a))) b else a

    private fun rank(base: Int): Int = when (base) {
        ERR_NO_SPACE -> 7
        ERR_LINK_EXPIRED -> 6
        ERR_CHANGED -> 5
        ERR_SAVE -> 4
        ERR_SERVER -> 3
        ERR_NETWORK -> 2
        ERR_UNKNOWN -> 1
        else -> 0
    }

    fun fromHttp(code: Int): Int = when (code) {
        401, 403, 410 -> ERR_LINK_EXPIRED + code * 100
        412, 416 -> ERR_CHANGED + code * 100
        408, 429, 502, 503, 504 -> ERR_NETWORK + code * 100
        in 400..599 -> ERR_SERVER + code * 100
        else -> ERR_NONE
    }

    fun fromException(e: Throwable): Int {
        val msg = (e.message ?: "") + " " + (e.cause?.message ?: "")
        return when {
            msg.contains("ENOSPC") || msg.contains("No space left", ignoreCase = true) -> ERR_NO_SPACE
            e is UnknownHostException || e is ConnectException || e is SocketTimeoutException ||
                e is SocketException || e is SSLException -> ERR_NETWORK
            e is IOException -> ERR_NETWORK
            else -> ERR_UNKNOWN
        }
    }

    fun reasonText(ctx: Context, code: Int): String = when (base(code)) {
        ERR_NETWORK -> ctx.getString(R.string.download_err_network)
        ERR_NO_SPACE -> ctx.getString(R.string.download_err_no_space)
        ERR_LINK_EXPIRED -> when (http(code)) {
            403 -> ctx.getString(R.string.download_err_forbidden)
            401 -> ctx.getString(R.string.download_err_auth)
            else -> ctx.getString(R.string.download_err_link_expired)
        }
        ERR_SERVER -> if (http(code) > 0) ctx.getString(R.string.download_err_server_code, http(code)) else ctx.getString(R.string.download_err_server)
        ERR_CHANGED -> ctx.getString(R.string.download_err_changed)
        ERR_BG_LIMIT -> ctx.getString(R.string.download_err_bg_limit)
        ERR_SAVE -> ctx.getString(R.string.download_err_save)
        WAIT_WIFI -> ctx.getString(R.string.download_status_wait_wifi)
        else -> ctx.getString(R.string.download_failed)
    }

    /** Status line for a download parked by the network. */
    fun waitText(ctx: Context, reason: Int): String =
        ctx.getString(if (reason == WAIT_WIFI) R.string.download_status_wait_wifi else R.string.download_status_wait_network)

    fun wifiOnly(ctx: Context): Boolean = YuePrefsClient.getBool(ctx, YuePrefsClient.KEY_DOWNLOAD_WIFI_ONLY, false)

    /** ERR_NONE when downloads may run now, ERR_NETWORK when offline, WAIT_WIFI when only metered data is up. */
    fun blockReason(ctx: Context): Int {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return ERR_NONE
        val caps = try {
            cm.getNetworkCapabilities(cm.activeNetwork)
        } catch (_: RuntimeException) {
            return ERR_NONE
        } ?: return ERR_NETWORK
        if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return ERR_NETWORK
        if (wifiOnly(ctx) && !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)) return WAIT_WIFI
        return ERR_NONE
    }

    /** Wakes the app when the right network is back, after the download service has stopped waiting. */
    fun scheduleNetworkJob(ctx: Context) {
        val js = ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
        val info = JobInfo.Builder(JOB_ID, ComponentName(ctx, DownloadNetworkJobService::class.java))
            .setRequiredNetworkType(if (wifiOnly(ctx)) JobInfo.NETWORK_TYPE_UNMETERED else JobInfo.NETWORK_TYPE_ANY)
            .build()
        runCatching { js.schedule(info) }
    }

    fun waitingRecords(ctx: Context): List<YuePrefsClient.DownloadRecord> =
        YuePrefsClient.loadDownloads(ctx).filter { it.status == DownloadCoordinator.STATUS_WAITING }

    /**
     * Resumes downloads that wait for the network, when the network allows it.
     * [fromUser] is true when Yue is in front or the user tapped a notification: only then may the
     * download service be started; otherwise a notification offers to continue.
     * Call off the main thread.
     */
    fun resumeWaiting(ctx: Context, fromUser: Boolean) {
        val appCtx = ctx.applicationContext
        val waiting = waitingRecords(appCtx)
        if (waiting.isEmpty()) return
        if (blockReason(appCtx) != ERR_NONE) {
            scheduleNetworkJob(appCtx)
            return
        }
        if (fromUser || YueApp.isAnyProcessForeground(appCtx) || YueDownloadService.isRunning) {
            cancelNetworkBackNotification(appCtx)
            for (rec in waiting) DownloadCoordinator.resumeOrRetryDownload(appCtx, rec)
        } else {
            postNetworkBackNotification(appCtx, waiting.size)
        }
    }

    private fun postNetworkBackNotification(ctx: Context, count: Int) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val resumePi = PendingIntent.getBroadcast(
            ctx, 390,
            Intent(ctx, DownloadActionReceiver::class.java).setAction(ACTION_RESUME_WAITING),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val openPi = PendingIntent.getActivity(
            ctx, 391,
            Intent(ctx, YueDownloadsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(ctx, "yue_downloads") else @Suppress("DEPRECATION") Notification.Builder(ctx)
        val notif = builder
            .setSmallIcon(R.drawable.ic_stat_yue)
            .setContentTitle(ctx.getString(R.string.download_network_back_title))
            .setContentText(ctx.getString(R.string.download_network_back_text, count))
            .setContentIntent(openPi)
            .setAutoCancel(true)
            .addAction(Notification.Action.Builder(null, ctx.getString(R.string.download_action_resume), resumePi).build())
            .build()
        runCatching { nm.notify(NOTIF_NETWORK_BACK, notif) }
    }

    fun cancelNetworkBackNotification(ctx: Context) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        runCatching { nm.cancel(NOTIF_NETWORK_BACK) }
    }
}

/** Runs when JobScheduler sees the network the waiting downloads need. */
class DownloadNetworkJobService : JobService() {
    override fun onStartJob(params: JobParameters?): Boolean {
        Thread {
            runCatching { DownloadNetwork.resumeWaiting(applicationContext, fromUser = false) }
            jobFinished(params, false)
        }.start()
        return true
    }

    override fun onStopJob(params: JobParameters?): Boolean = true
}
