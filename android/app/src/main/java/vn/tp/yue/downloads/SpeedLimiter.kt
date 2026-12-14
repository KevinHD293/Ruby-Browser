package vn.tp.yue.downloads

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import vn.tp.yue.data.YuePrefsClient

/**
 * One speed cap shared by every running download, applied only on metered (mobile) data.
 * Readers call [take] after each read; it sleeps just long enough to keep the total under the cap.
 */
object SpeedLimiter {

    /** Choices offered in Settings, bytes per second; 0 is no limit. */
    val CHOICES = longArrayOf(0L, 512L * 1024, 1024L * 1024, 2L * 1024 * 1024, 5L * 1024 * 1024)

    @Volatile private var bytesPerSec = 0L
    private val lock = Object()
    /** When the bytes handed out so far are "paid for", in nanoTime. */
    private var paidUntilNs = 0L

    /** Reads the setting and the network; call on start and whenever the network changes. */
    fun refresh(ctx: Context) {
        val cap = YuePrefsClient.getLong(ctx, YuePrefsClient.KEY_DOWNLOAD_MOBILE_LIMIT, 0L)
        bytesPerSec = if (cap > 0L && isMetered(ctx)) cap else 0L
    }

    fun take(bytes: Int) {
        val rate = bytesPerSec
        if (rate <= 0L || bytes <= 0) return
        val waitNs: Long
        synchronized(lock) {
            val now = System.nanoTime()
            // Unused time is not saved up beyond a short burst.
            if (paidUntilNs < now - 200_000_000L) paidUntilNs = now - 200_000_000L
            paidUntilNs += bytes * 1_000_000_000L / rate
            waitNs = paidUntilNs - now
        }
        if (waitNs > 1_000_000L) {
            try {
                Thread.sleep(waitNs / 1_000_000L, (waitNs % 1_000_000L).toInt())
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
    }

    private fun isMetered(ctx: Context): Boolean {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val caps = runCatching { cm.getNetworkCapabilities(cm.activeNetwork) }.getOrNull() ?: return false
        return !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }
}
