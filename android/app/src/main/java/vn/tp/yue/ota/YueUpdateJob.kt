package vn.tp.yue.ota

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import vn.tp.yue.R
import vn.tp.yue.core.YueBrowserActivity
import vn.tp.yue.data.YuePrefsClient
import java.util.concurrent.Executors

/**
 * Periodic 12h background OTA checker via JobScheduler (preserving Yue's SHA-256 cert pinning).
 * Shows a quiet notification when a newer signed release is available.
 */
class YueUpdateJob : JobService() {

    private val exec = Executors.newSingleThreadExecutor { r -> Thread(r, "YueUpdateJob").apply { isDaemon = true } }

    override fun onStartJob(params: JobParameters): Boolean {
        val app = applicationContext
        if (!YuePrefsClient.getBool(app, YuePrefsClient.KEY_OTA_AUTO_CHECK, true)) {
            jobFinished(params, false)
            return false
        }
        exec.execute {
            try {
                val out = YueOtaUpdater.checkLatestRelease(app)
                if (out is YueOtaUpdater.CheckOutcome.UpdateAvailable) {
                    val ignored = YuePrefsClient.getString(app, YuePrefsClient.KEY_OTA_IGNORED_TAG, "")
                    if (ignored != out.release.tagName) {
                        notifyUpdate(app, out.release.tagName)
                    }
                }
            } catch (_: Throwable) {
            } finally {
                jobFinished(params, false)
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean = false

    private fun notifyUpdate(ctx: Context, tagName: String) {
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (Build.VERSION.SDK_INT >= 26) {
            val ch = NotificationChannel(CH_OTA, ctx.getString(R.string.ota_update_available, tagName), NotificationManager.IMPORTANCE_LOW)
            nm.createNotificationChannel(ch)
        }
        val pi = PendingIntent.getActivity(
            ctx,
            NOTIF_ID,
            Intent(ctx, YueBrowserActivity::class.java).apply { addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP) },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val nb = if (Build.VERSION.SDK_INT >= 26) android.app.Notification.Builder(ctx, CH_OTA)
        else @Suppress("DEPRECATION") android.app.Notification.Builder(ctx)
        nb.setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(ctx.getString(R.string.ota_update_available, tagName))
            .setContentText(ctx.getString(R.string.ota_tap_to_check))
            .setAutoCancel(true)
            .setContentIntent(pi)
        nm.notify(NOTIF_ID, nb.build())
    }

    companion object {
        private const val JOB_ID = 1270
        private const val EVERY_MS = 12L * 3600L * 1000L
        private const val CH_OTA = "yue_ota_updates"
        private const val NOTIF_ID = 9410

        fun schedule(ctx: Context) {
            val js = ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
            runCatching {
                if (js.getPendingJob(JOB_ID) != null) return
                val b = JobInfo.Builder(JOB_ID, ComponentName(ctx, YueUpdateJob::class.java))
                    .setPeriodic(EVERY_MS, EVERY_MS / 2L)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPersisted(true)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    b.setRequiresBatteryNotLow(true)
                }
                js.schedule(b.build())
            }
        }
    }
}
