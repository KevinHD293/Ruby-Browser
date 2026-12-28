package vn.tp.yue.ui

import android.content.Context
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import kotlin.math.abs

/**
 * Interactive 1:1 horizontal tab swipe & vertical strip-pull controller for Yue toolbars.
 */
class YueToolbarSwipeController(
    private val ctx: Context,
    private val host: Host
) {
    interface Host {
        fun swipeAllowed(): Boolean
        fun isIgnoredArea(rawX: Float, rawY: Float): Boolean = false
        fun topBar(): View?
        fun bottomBar(): View?
        fun viewport(): View?
        fun activeIndex(): Int
        fun tabCount(): Int
        fun cancelChildren(ev: MotionEvent)
        fun onSwitchTabDelta(delta: Int)
        fun onOpenTabStrip(fromTopBar: Boolean, rawX: Float, rawY: Float)
        fun onStripScrub(rawX: Float, rawY: Float)
        fun onStripEnd(cancelled: Boolean)
    }

    private var candidate = false
    private var mode = MODE_NONE
    private var downX = 0f
    private var downY = 0f
    private var dragOriginX = 0f
    private var fromTopBar = false
    private var velocity: VelocityTracker? = null
    private val loc = IntArray(2)

    private fun dp(v: Float): Float = YueTheme.dpF(ctx, v)

    private fun isInsideShown(v: View?, rawX: Float, rawY: Float): Boolean {
        if (v == null || !v.isShown || v.width == 0 || v.height == 0) return false
        v.getLocationOnScreen(loc)
        return rawX >= loc[0] && rawX < loc[0] + v.width && rawY >= loc[1] && rawY < loc[1] + v.height
    }

    private fun releaseVelocity() {
        velocity?.recycle()
        velocity = null
    }

    private fun settleViewportHome() {
        val vp = host.viewport() ?: return
        vp.animate().cancel()
        vp.animate()
            .translationX(0f)
            .scaleX(1f)
            .scaleY(1f)
            .alpha(1f)
            .setDuration(260L)
            .setInterpolator(YueMotion.SOFT_SPRING)
            .withLayer()
            .start()
    }

    fun abort() {
        if (mode == MODE_CAROUSEL) {
            settleViewportHome()
        } else if (mode == MODE_STRIP) {
            host.onStripEnd(cancelled = true)
        }
        mode = MODE_NONE
        candidate = false
        releaseVelocity()
    }

    fun onTouch(ev: MotionEvent): Boolean {
        val action = ev.actionMasked
        if (action == MotionEvent.ACTION_DOWN) {
            mode = MODE_NONE
            releaseVelocity()
            val rx = ev.rawX
            val ry = ev.rawY
            val onTop = isInsideShown(host.topBar(), rx, ry)
            val onBot = !onTop && isInsideShown(host.bottomBar(), rx, ry)
            candidate = (onTop || onBot) && host.swipeAllowed() && !host.isIgnoredArea(rx, ry)
            if (candidate) {
                fromTopBar = onTop
                downX = rx
                downY = ry
                dragOriginX = rx
                velocity = VelocityTracker.obtain().also { it.addMovement(ev) }
            }
            return false
        }
        if (!candidate) return false
        velocity?.addMovement(ev)
        val rx = ev.rawX
        val ry = ev.rawY
        val dx = rx - downX
        val dy = ry - downY
        if (action == MotionEvent.ACTION_POINTER_DOWN) {
            val was = mode != MODE_NONE
            abort()
            return was
        }
        if (action == MotionEvent.ACTION_MOVE) {
            if (mode == MODE_NONE) {
                val slop = dp(14f)
                val awayDir = if (fromTopBar) 1f else -1f
                if (dy * awayDir > dp(26f) && abs(dy) > abs(dx) * 1.45f) {
                    mode = MODE_STRIP
                    host.cancelChildren(ev)
                    host.onOpenTabStrip(fromTopBar, downX, downY)
                    return true
                }
                if (abs(dy) > dp(22f) && abs(dy) > abs(dx) * 1.1f) {
                    candidate = false
                    releaseVelocity()
                    return false
                }
                if (abs(dx) > slop && abs(dx) > abs(dy) * 1.35f && host.tabCount() > 1) {
                    mode = MODE_CAROUSEL
                    host.cancelChildren(ev)
                    host.viewport()?.animate()?.cancel()
                    dragOriginX = rx
                } else {
                    return false
                }
            }
            if (mode == MODE_STRIP) {
                host.onStripScrub(rx, ry)
                return true
            }
            val vp = host.viewport()
            val curDx = rx - dragOriginX
            val w = (vp?.width ?: 1080).coerceAtLeast(1).toFloat()
            val canGo = (curDx < 0f && host.activeIndex() < host.tabCount() - 1) ||
                (curDx > 0f && host.activeIndex() > 0)
            val tx = if (canGo) curDx * 0.88f else YueMotion.rubberBand(curDx, w * 0.24f)
            val progress = (abs(tx) / (w * 0.45f)).coerceIn(0f, 1f)
            vp?.apply {
                translationX = tx
                scaleX = 1f - 0.022f * progress
                scaleY = 1f - 0.022f * progress
                alpha = 1f - (if (canGo) 0.16f else 0.05f) * progress
            }
            return true
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            val was = mode
            candidate = false
            mode = MODE_NONE
            val vx = velocity?.let {
                it.computeCurrentVelocity(1000)
                it.xVelocity
            } ?: 0f
            releaseVelocity()
            if (was == MODE_NONE) return false
            if (was == MODE_STRIP) {
                host.onStripEnd(action == MotionEvent.ACTION_CANCEL)
                return true
            }
            val vp = host.viewport()
            val w = (vp?.width ?: 1080).coerceAtLeast(1).toFloat()
            val curDx = rx - dragOriginX
            val flickCommit = abs(vx) > dp(520f) && abs(curDx) > dp(22f)
            val distCommit = abs(curDx) > w * 0.24f
            val commit = action != MotionEvent.ACTION_CANCEL && (distCommit || flickCommit)
            val dirRaw = if (flickCommit) vx else curDx
            val delta = if (dirRaw < 0f) 1 else -1
            val targetIdx = host.activeIndex() + delta
            if (commit && targetIdx in 0 until host.tabCount() && vp != null) {
                vp.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                val outX = (if (delta > 0) -1f else 1f) * (w * 0.18f).coerceAtMost(dp(160f))
                vp.animate().cancel()
                vp.animate()
                    .translationX(outX)
                    .alpha(0.68f)
                    .scaleX(0.985f)
                    .scaleY(0.985f)
                    .setDuration(105L)
                    .setInterpolator(YueMotion.ACCELERATE)
                    .withLayer()
                    .withEndAction {
                        host.onSwitchTabDelta(delta)
                    }
                    .start()
            } else {
                settleViewportHome()
            }
            return true
        }
        return mode != MODE_NONE
    }

    companion object {
        private const val MODE_NONE = 0
        private const val MODE_CAROUSEL = 1
        private const val MODE_STRIP = 2
    }
}
