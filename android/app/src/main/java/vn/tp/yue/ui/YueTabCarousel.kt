package vn.tp.yue.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.view.View
import android.view.ViewOutlineProvider
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Port of Velo's TabCarousel: a horizontal swipe on the toolbar carries the page 1:1 under the
 * finger while the neighbour tab's last preview slides in beside it. On release a spring (seeded
 * with the finger's velocity) either lands the neighbour or springs back. The omnibox capsule
 * follows via [Host.onProgress].
 */
class YueTabCarousel(
    private val ctx: Context,
    private val host: Host
) {

    interface Host {
        /** The page area (moves with the finger). */
        fun viewport(): View?
        fun activeIndex(): Int
        fun tabCount(): Int
        /** Last preview of a tab, or null. Never recycled by the screen. */
        fun thumbnail(index: Int): Bitmap?
        /** Colour under a preview (theme page background). */
        fun pageBackground(): Int
        fun onCarouselActive(active: Boolean)
        fun prewarm(index: Int)
        fun unprewarm(index: Int)
        /** Switch to [index] now, covered by its preview. */
        fun commit(index: Int)
        /** Swiping past the last tab opens a new tab instead of switching. */
        fun openNewTab()
        /** Every frame: neighbour index (-1 none) and how far it has come in, 0..1. */
        fun onProgress(target: Int, fraction: Float)
    }

    companion object {
        private const val CAROUSEL_SCALE_DROP = 0.06f
        private const val CAROUSEL_SCALE_EDGE = 0.12f
        private const val CAROUSEL_GAP_DP = 12f
        private const val CAROUSEL_COMMIT = 0.40f
        private const val CAROUSEL_FLING_DP_S = 600f
        private const val CAROUSEL_PREWARM = 0.35f
        private const val CAROUSEL_RUBBER_LIMIT = 0.15f
        private const val SPRING_STIFFNESS = 380f
        private const val SPRING_DAMPING_RATIO = 0.85f
        private const val SPRING_MAX_DT = 1f / 30f
    }

    private val density = ctx.resources.displayMetrics.density
    private val peek = Peek()
    private val spring = FloatArray(2)
    private val frame = object : Runnable {
        override fun run() = step()
    }

    private var dragging = false
    private var animating = false
    private var visual = false
    private var commitOnRest = false
    private var target = -1
    private var prewarmed = -1
    private var side = 0
    private var offset = 0f
    private var travel = 1f
    private var springTo = 0f
    private var springFromAbove = false
    private var lastFrameNanos = 0L
    private var overlayHost: View? = null
    private var movedView: View? = null
    private var savedOutline: ViewOutlineProvider? = null
    private var savedClip = false
    private var outlineRadius = 0f
    private var pastCommit = false

    fun isBusy(): Boolean = dragging || animating

    // ------------------------------------------------------------------ gesture

    /** A swipe begins. A spring still running from the last swipe is finished at once. */
    fun begin() {
        if (animating) finishNow()
        val vp = host.viewport()
        dragging = true
        target = -1
        offset = 0f
        side = 0
        pastCommit = false
        visual = vp != null && vp.width > 0
        travel = if (vp != null && vp.width > 0) vp.width + CAROUSEL_GAP_DP * density else 1f
        if (visual) {
            vp!!.animate().cancel()
            movedView = vp
            savedOutline = vp.outlineProvider
            savedClip = vp.clipToOutline
            outlineRadius = 0f
            vp.outlineProvider = rounded
            vp.clipToOutline = true
            (vp.parent as? View)?.let { parent ->
                overlayHost = parent
                parent.overlay.add(peek)
            }
            host.onCarouselActive(true)
        }
    }

    /** The finger is [dx] px from where the swipe started. */
    fun drag(dx: Float) {
        if (!dragging) return
        val t = swipeTargetIndex(host.activeIndex(), host.tabCount(), dx)
        if (t != target) {
            if (prewarmed >= 0 && prewarmed != t) {
                host.unprewarm(prewarmed)
                prewarmed = -1
            }
            target = t
            if (t >= 0) {
                host.viewport()?.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
            }
            peek.setBitmap(if (t in 0 until host.tabCount()) host.thumbnail(t) else null, host.pageBackground())
        }
        side = if (dx < 0f) 1 else -1
        val x: Float
        if (t < 0) {
            val w = host.viewport()?.width?.toFloat() ?: 0f
            x = rubberBand(dx, w * CAROUSEL_RUBBER_LIMIT)
        } else {
            x = max(-travel, min(travel, dx))
        }
        offset = x
        val past = t >= 0 && abs(x) >= CAROUSEL_COMMIT * travel
        if (past != pastCommit) {
            pastCommit = past
            if (past) host.viewport()?.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
        }
        apply()
    }

    /**
     * The finger lifted ([cancelled] = the gesture was taken away). [vx] in px/s.
     * Returns true when the swipe goes on to the neighbour tab.
     */
    fun release(vx: Float, cancelled: Boolean): Boolean {
        if (!dragging) return false
        dragging = false
        val commit = !cancelled && carouselCommits(offset, vx, travel,
            CAROUSEL_FLING_DP_S * density, target >= 0)
        if (!visual) {
            val t = target
            reset()
            if (commit) commitTarget(t)
            return commit
        }
        commitOnRest = commit
        springTo = if (commit) -side * travel else 0f
        val maxV = 8000f * density
        spring[0] = offset
        spring[1] = max(-maxV, min(maxV, vx))
        springFromAbove = offset > springTo
        if (offset == springTo) {
            animating = true
            finishNow()
            return commit
        }
        if (commit && prewarmed != target && target in 0 until host.tabCount()) {
            host.prewarm(target)
            prewarmed = target
        }
        animating = true
        lastFrameNanos = System.nanoTime()
        host.viewport()?.postOnAnimation(frame) ?: finishNow()
        return commit
    }

    /** Ends a running spring at its destination right now. */
    fun finishNow() {
        if (!animating) return
        animating = false
        host.viewport()?.removeCallbacks(frame)
        if (commitOnRest && target >= 0) {
            val t = target
            prewarmed = -1
            commitTarget(t)
            reset()
        } else {
            reset()
        }
    }

    /** Drops any carousel state without switching. */
    fun abort() {
        if (!dragging && !animating) return
        dragging = false
        animating = false
        host.viewport()?.removeCallbacks(frame)
        reset()
    }

    // ------------------------------------------------------------------ frames

    private fun step() {
        if (!animating) return
        val now = System.nanoTime()
        val dt = ((now - lastFrameNanos) / 1e9f)
        lastFrameNanos = now
        springStep(spring, springTo, SPRING_STIFFNESS, SPRING_DAMPING_RATIO, dt)
        val hitBound = carouselClamp(spring, springTo, springFromAbove, travel)
        offset = spring[0]
        apply()
        if (hitBound || springSettled(spring[0], spring[1], springTo)) {
            finishNow()
            return
        }
        val vp = host.viewport()
        if (vp != null && vp.isAttachedToWindow) {
            vp.postOnAnimation(frame)
        } else {
            finishNow()
        }
    }

    private fun apply() {
        val p = min(1f, abs(offset) / travel)
        if (visual) {
            val vp = host.viewport()
            if (vp != null) {
                val s = carouselScale(p)
                vp.translationX = offset
                vp.scaleX = s
                vp.scaleY = s
                val r = 18f * density * min(1f, (1f - s) / CAROUSEL_SCALE_DROP)
                if (abs(r - outlineRadius) > 0.5f) {
                    outlineRadius = r
                    vp.invalidateOutline()
                }
                if (target >= 0) {
                    val left = vp.left + offset + side * travel
                    peek.setFrame(left, vp.top + vp.translationY, vp.width.toFloat(), vp.height.toFloat(), s, outlineRadius)
                } else {
                    peek.hide()
                }
            }
        }
        if (target in 0 until host.tabCount() && p >= CAROUSEL_PREWARM && prewarmed != target) {
            host.prewarm(target)
            prewarmed = target
        }
        host.onProgress(if (visual) target else -1, if (visual && target >= 0) p else 0f)
    }

    private fun reset() {
        movedView?.let { vp ->
            vp.translationX = 0f
            vp.scaleX = 1f
            vp.scaleY = 1f
            vp.outlineProvider = savedOutline
            vp.clipToOutline = savedClip
            vp.invalidateOutline()
        }
        movedView = null
        savedOutline = null
        overlayHost?.overlay?.remove(peek)
        overlayHost = null
        peek.setBitmap(null, 0)
        if (prewarmed >= 0 && prewarmed != host.activeIndex()) host.unprewarm(prewarmed)
        prewarmed = -1
        if (visual) host.onCarouselActive(false)
        visual = false
        target = -1
        offset = 0f
        side = 0
        host.onProgress(-1, 0f)
    }

    private val rounded = object : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) {
            outline.setRoundRect(0, 0, view.width, view.height, outlineRadius)
        }
    }

    // ------------------------------------------------------------------ spring math (VeloMotionSpec)

    private fun carouselScale(progress: Float): Float {
        val p = max(0f, min(1f, abs(progress)))
        val edge = CAROUSEL_SCALE_EDGE
        val bump = min(1f, min(p / edge, (1f - p) / edge))
        return 1f - CAROUSEL_SCALE_DROP * max(0f, bump)
    }

    private fun rubberBand(dx: Float, limitPx: Float): Float {
        if (limitPx <= 0f || dx == 0f) return 0f
        val a = abs(dx)
        val r = limitPx * (1f - 1f / (a * 0.55f / limitPx + 1f))
        return if (dx < 0f) -r else r
    }

    private fun carouselCommits(offsetPx: Float, velocityPxS: Float, travelPx: Float,
                                flingMinPxS: Float, hasTarget: Boolean): Boolean {
        if (!hasTarget || travelPx <= 0f || offsetPx == 0f) return false
        val flungBack = abs(velocityPxS) >= flingMinPxS &&
            (if (velocityPxS < 0) 1 else -1) != (if (offsetPx < 0) 1 else -1)
        if (flungBack) return false
        val flungOn = abs(velocityPxS) >= flingMinPxS &&
            (if (velocityPxS < 0) 1 else -1) == (if (offsetPx < 0) 1 else -1)
        return flungOn || abs(offsetPx) >= CAROUSEL_COMMIT * travelPx
    }

    private fun springStep(state: FloatArray, target: Float, stiffness: Float, dampingRatio: Float, dt: Float) {
        val h = max(0f, min(SPRING_MAX_DT, dt))
        if (h == 0f) return
        val n = ceil(h / (1f / 240f)).toInt()
        val sh = h / n
        val c = 2f * dampingRatio * sqrt(stiffness)
        repeat(n) {
            val a = -stiffness * (state[0] - target) - c * state[1]
            state[1] += a * sh
            state[0] += state[1] * sh
        }
    }

    private fun carouselClamp(state: FloatArray, target: Float, startedAbove: Boolean, travel: Float): Boolean {
        if ((if (startedAbove) state[0] <= target else state[0] >= target)) {
            state[0] = target
            state[1] = 0f
            return true
        }
        if (state[0] > travel || state[0] < -travel) {
            state[0] = max(-travel, min(travel, state[0]))
            state[1] = 0f
        }
        return false
    }

    private fun springSettled(x: Float, v: Float, target: Float): Boolean =
        abs(x - target) < 0.5f && abs(v) < 30f

    /** [target] may be the "new tab" sentinel ([host.tabCount]) when swiping past the last tab. */
    private fun commitTarget(t: Int) {
        if (t >= host.tabCount()) host.openNewTab() else host.commit(t)
    }

    private fun swipeTargetIndex(active: Int, count: Int, dx: Float): Int {
        val t = if (dx < 0) active + 1 else active - 1
        // Swiping on toward the next tab at the last tab targets a new tab (sentinel = count).
        return if (t in 0 until count) t else if (t == count) count else -1
    }

    // ------------------------------------------------------------------ neighbour preview

    /** The neighbour tab: its preview at the page's width (top aligned) on the page colour, rounded. */
    private inner class Peek : Drawable() {
        private val bg = Paint(Paint.ANTI_ALIAS_FLAG)
        private val img = Paint(Paint.FILTER_BITMAP_FLAG)
        private val matrix = Matrix()
        private val clip = Path()
        private var bitmap: Bitmap? = null
        private var shown = false
        private var left = 0f
        private var top = 0f
        private var w = 0f
        private var h = 0f
        private var scale = 1f
        private var radius = -1f

        fun setBitmap(b: Bitmap?, background: Int) {
            bitmap = b?.takeIf { !it.isRecycled }
            bg.color = background
            radius = -1f
            invalidateSelf()
        }

        fun hide() {
            if (shown) {
                shown = false
                invalidateSelf()
            }
        }

        fun setFrame(left: Float, top: Float, w: Float, h: Float, scale: Float, radius: Float) {
            val sizeChanged = w != this.w || h != this.h
            this.left = left
            this.top = top
            this.w = w
            this.h = h
            this.scale = scale
            shown = true
            if (sizeChanged || abs(radius - this.radius) > 0.5f) {
                this.radius = radius
                clip.reset()
                clip.addRoundRect(RectF(0f, 0f, w, h), radius, radius, Path.Direction.CW)
            }
            bitmap?.let {
                if (it.width > 0) {
                    val s = w / it.width
                    matrix.setScale(s, s)
                }
            }
            setBounds(
                kotlin.math.round(left - w).toInt(), kotlin.math.round(top).toInt(),
                kotlin.math.round(left + 2 * w).toInt(), kotlin.math.round(top + h).toInt()
            )
            invalidateSelf()
        }

        override fun draw(canvas: Canvas) {
            if (!shown || w <= 0f || h <= 0f) return
            val save = canvas.save()
            canvas.translate(left, top)
            canvas.scale(scale, scale, w / 2f, h / 2f)
            canvas.clipPath(clip)
            canvas.drawRect(0f, 0f, w, h, bg)
            bitmap?.let {
                if (!it.isRecycled) canvas.drawBitmap(it, matrix, img)
            }
            canvas.restoreToCount(save)
        }

        override fun setAlpha(alpha: Int) {
            bg.alpha = alpha
            img.alpha = alpha
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            img.colorFilter = colorFilter
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }
}
