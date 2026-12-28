package vn.tp.yue.downloads

import java.io.IOException

/**
 * Download retry patience policy: keeps resuming across transient drops and Wi-Fi↔4G handoffs
 * for up to [patienceMs] (5 min) since the last real progress (>= 128 KB or a finished segment),
 * while failing final HTTP errors (404, 403, 410, …) after [FINAL_TRIES] attempts.
 */
class YueNetRetry(
    var patienceMs: Long = DEFAULT_PATIENCE_MS,
    var stepMs: Long = DEFAULT_STEP_MS
) {
    class Stopped : IOException("Cancelled")
    class HttpError(val code: Int, text: String = "HTTP $code") : IOException(text)
    class UserMessageError(text: String) : IOException(text)

    private var sinceNs = System.nanoTime()
    private var bytes = 0L
    private var failures = 0
    private var finals = 0

    fun gained(n: Long) {
        bytes += n
        if (bytes >= REAL_PROGRESS_BYTES) fresh()
    }

    fun fresh() {
        bytes = 0L
        failures = 0
        finals = 0
        sinceNs = System.nanoTime()
    }

    @Throws(IOException::class)
    fun waitOrThrow(e: IOException, isStopped: () -> Boolean) {
        check(isStopped)
        if (e is UserMessageError || e is Stopped) throw e
        failures++
        if (isFinal(e) && ++finals >= FINAL_TRIES) throw e
        if ((System.nanoTime() - sinceNs) / 1_000_000L >= patienceMs) throw e
        var left = minOf(8_000L, stepMs * failures)
        while (left > 0L) {
            val nap = minOf(300L, left)
            try {
                Thread.sleep(nap)
            } catch (ie: InterruptedException) {
                Thread.currentThread().interrupt()
                throw IOException("Stopped", ie)
            }
            left -= nap
            check(isStopped)
        }
    }

    companion object {
        const val DEFAULT_PATIENCE_MS = 5L * 60_000L
        const val DEFAULT_STEP_MS = 700L
        const val FINAL_TRIES = 3
        private const val REAL_PROGRESS_BYTES = 128L * 1024L

        fun check(isStopped: () -> Boolean) {
            if (isStopped()) throw Stopped()
        }

        fun isRetryableHttp(code: Int): Boolean =
            code == 408 || code == 425 || code == 429 || code == 500 || code == 502 || code == 503 || code == 504

        fun isRedirectRefreshable(code: Int): Boolean =
            code == 401 || code == 403 || code == 404 || code == 410

        fun isFinal(e: IOException): Boolean = e is HttpError && !isRetryableHttp(e.code)
    }
}
