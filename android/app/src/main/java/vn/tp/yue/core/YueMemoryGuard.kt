package vn.tp.yue.core

import android.content.ComponentCallbacks2

/**
 * RAM-adaptive live WebView tab budget, Android 14+ free-memory polling, and 30-min idle tab sleep.
 * Pure Kotlin (no Android context needed) so every threshold is JVM unit-tested.
 */
class YueMemoryGuard {

    private var pressureBudget: Int = Int.MAX_VALUE
    private var pressureUntilMs: Long = 0L

    @Synchronized
    fun onTrim(level: Int, normalMax: Int, nowMs: Long): Int {
        val b = liveTabBudget(level, normalMax)
        if (b < normalMax) {
            pressureBudget = minOf(effectiveBudgetLocked(normalMax, nowMs), b)
            pressureUntilMs = nowMs + PRESSURE_HOLD_MS
        }
        return effectiveBudgetLocked(normalMax, nowMs)
    }

    @Synchronized
    fun effectiveBudget(normalMax: Int, nowMs: Long): Int = effectiveBudgetLocked(normalMax, nowMs)

    private fun effectiveBudgetLocked(normalMax: Int, nowMs: Long): Int {
        if (nowMs >= pressureUntilMs) {
            pressureBudget = Int.MAX_VALUE
            return normalMax
        }
        return minOf(normalMax, pressureBudget)
    }

    companion object {
        const val PRESSURE_HOLD_MS = 90_000L
        const val CHECK_MIN_MS = 5_000L
        const val TAB_IDLE_SLEEP_MS = 30L * 60L * 1000L

        fun normalLiveTabs(totalMemBytes: Long, lowRam: Boolean, heapClassMb: Int): Int {
            val gb = totalMemBytes.toDouble() / (1L shl 30).toDouble()
            return when {
                lowRam || gb < 4.5 -> 2
                gb < 6.5 -> 3
                heapClassMb >= 256 -> 6
                else -> 4
            }
        }

        fun pressureLevel(availMem: Long, threshold: Long, lowMemory: Boolean): Int {
            if (lowMemory) return ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL
            return if (threshold > 0L && availMem < threshold + threshold / 2L) {
                ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW
            } else 0
        }

        fun liveTabBudget(level: Int, normalMax: Int): Int {
            val max = maxOf(1, normalMax)
            return when (level) {
                ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE -> maxOf(2, max - 1)
                ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW,
                ComponentCallbacks2.TRIM_MEMORY_BACKGROUND -> minOf(max, 2)
                ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL,
                ComponentCallbacks2.TRIM_MEMORY_MODERATE,
                ComponentCallbacks2.TRIM_MEMORY_COMPLETE -> 1
                else -> max
            }
        }

        fun shouldDropThumbnails(level: Int): Boolean =
            level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL || level >= ComponentCallbacks2.TRIM_MEMORY_MODERATE

        fun shouldSleepIdleTab(active: Boolean, live: Boolean, protectedMedia: Boolean, lastUsedAtMs: Long, nowMs: Long): Boolean {
            if (active || !live || protectedMedia || lastUsedAtMs <= 0L) return false
            return (nowMs - lastUsedAtMs) >= TAB_IDLE_SLEEP_MS
        }
    }
}
