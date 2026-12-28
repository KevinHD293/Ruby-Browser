package vn.tp.yue.media

/**
 * Pure background playback keep-alive policy:
 * - Keeps the foreground service alive for a 90s grace period across pauses/ads/track switches
 * - Uses a 10-minute renewable WakeLock lease renewed only while audio is actually active
 */
object YueMediaKeepAlive {
    const val PAUSE_GRACE_MS = 90_000L
    const val WAKE_LEASE_MS = 10L * 60L * 1000L
    const val WAKE_RENEW_MS = 3L * 60L * 1000L

    fun inPauseGrace(lastPlayingAtMs: Long, nowMs: Long): Boolean =
        lastPlayingAtMs > 0L && nowMs >= lastPlayingAtMs && (nowMs - lastPlayingAtMs) < PAUSE_GRACE_MS

    fun shouldTakeLock(held: Boolean, leasedBefore: Boolean, soundActive: Boolean): Boolean =
        !held && (!leasedBefore || soundActive)
}
