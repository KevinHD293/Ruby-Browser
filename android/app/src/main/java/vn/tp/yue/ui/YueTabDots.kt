package vn.tp.yue.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import android.view.animation.DecelerateInterpolator
import kotlin.math.max
import kotlin.math.min

/**
 * Port of Velo's CapsuleBar.TabDots: small position dots under the omnibox address.
 * One dot per tab (windowed to [MAX_DOTS]), the current tab's dot is elongated.
 * When the active tab changes the long dot flows to the new position.
 */
class YueTabDots(context: Context) : View(context) {

    companion object {
        private const val MAX_DOTS = 5
    }

    private val density = resources.displayMetrics.density
    private val dot = 5f * density
    private val longDot = 13f * density
    private val gap = 3f * density

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()

    private var count = 1
    private var active = 0
    private var onColor = 0
    private var offColor = 0

    private var anim: ValueAnimator? = null
    private var animFrom = -1
    private var animTo = -1
    private var animFrac = 1f
    private var swipeTarget = -1
    private var swipeFrac = 0f

    fun setColors(on: Int, off: Int) {
        if (on != onColor || off != offColor) {
            onColor = on
            offColor = off
            invalidate()
        }
    }

    fun set(tabCount: Int, activeIndex: Int) {
        val c = max(1, tabCount)
        val a = min(c - 1, max(0, activeIndex))
        val resized = visibleCount(c) != visibleCount(count)
        if (c == count && a == active && anim == null) return
        val oldActive = active
        count = c
        active = a
        swipeTarget = -1
        swipeFrac = 0f
        if (resized) requestLayout()
        if (a != oldActive && oldActive >= 0 && oldActive < c) {
            startFlow(oldActive, a)
        } else {
            anim?.cancel()
            anim = null
            invalidate()
        }
    }

    private fun startFlow(from: Int, to: Int) {
        anim?.cancel()
        animFrom = from
        animTo = to
        animFrac = 0f
        anim = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 220L
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                animFrac = it.animatedValue as Float
                invalidate()
            }
            start()
        }
    }

    /** During a tab-carousel swipe: the long dot flows toward [target] by [frac] 0..1. */
    fun setSwipe(target: Int, frac: Float) {
        val f = max(0f, min(1f, frac))
        val t = if (target >= 0 && target < count) target else -1
        if (t != swipeTarget || f != swipeFrac) {
            swipeTarget = t
            swipeFrac = if (t < 0) 0f else f
            invalidate()
        }
    }

    private fun visibleCount(c: Int) = min(c, MAX_DOTS)

    private fun windowStart(): Int {
        val n = visibleCount(count)
        if (count <= n) return 0
        return min(max(active - n / 2, 0), count - n)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val n = visibleCount(count)
        val w = (longDot + (n - 1) * dot + (n - 1) * gap).toInt() + paddingLeft + paddingRight
        val h = dot.toInt() + paddingTop + paddingBottom
        setMeasuredDimension(resolveSize(w, widthMeasureSpec), resolveSize(h, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        val n = visibleCount(count)
        val start = windowStart()
        var x = paddingLeft.toFloat()
        val top = paddingTop.toFloat()
        val extra = longDot - dot
        for (k in 0 until n) {
            val i = start + k
            val grow = when {
                swipeTarget >= 0 && i == active -> 1f - swipeFrac
                swipeTarget >= 0 && i == swipeTarget -> swipeFrac
                anim != null && i == animFrom -> 1f - animFrac
                anim != null && i == animTo -> animFrac
                i == active -> 1f
                else -> 0f
            }
            val w = dot + extra * grow
            val edge = count > n && ((k == 0 && start > 0) || (k == n - 1 && start + n < count))
            val inset = if (edge && grow == 0f) dot * 0.2f else 0f
            rect.set(x + inset, top + inset, x + w - inset, top + dot - inset)
            paint.color = mix(offColor, onColor, grow)
            canvas.drawRoundRect(rect, dot / 2f, dot / 2f, paint)
            x += w + gap
        }
    }

    private fun mix(a: Int, b: Int, t: Float): Int {
        val u = max(0f, min(1f, t))
        val ar = (a shr 16) and 0xFF; val ag = (a shr 8) and 0xFF; val ab = a and 0xFF
        val br = (b shr 16) and 0xFF; val bg = (b shr 8) and 0xFF; val bb = b and 0xFF
        return (255 shl 24) or
            (((ar + (br - ar) * u).toInt().coerceIn(0, 255)) shl 16) or
            (((ag + (bg - ag) * u).toInt().coerceIn(0, 255)) shl 8) or
            ((ab + (bb - ab) * u).toInt().coerceIn(0, 255))
    }
}
