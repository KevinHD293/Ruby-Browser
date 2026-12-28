package vn.tp.yue.ui

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.ActivityManager
import android.content.Context
import android.graphics.Outline
import android.graphics.RenderEffect
import android.graphics.Shader
import android.os.Build
import android.os.PowerManager
import android.view.View
import android.view.ViewOutlineProvider
import android.view.animation.PathInterpolator

/**
 * Yue's motion language, shared with Nhạc Quán: panels glide a short way while fading in, the
 * layer behind softly recedes (shrinks a little, blurs), everything follows the finger and
 * settles on an emphasized curve. Only GPU layer properties are animated; blur is skipped on
 * phones that would pay for it (Android < 12, ≤ 4 GB RAM, low-RAM devices, battery saver).
 */
object YueMotion {
    /** Material 3 emphasized decelerate: things arriving. */
    val DECELERATE = PathInterpolator(0.05f, 0.7f, 0.1f, 1f)
    /** Material 3 emphasized accelerate: things leaving. */
    val ACCELERATE = PathInterpolator(0.3f, 0f, 0.8f, 0.15f)
    /** Material 3 standard: settling back. */
    val STANDARD = PathInterpolator(0.2f, 0f, 0f, 1f)
    /** Yue Silk Glide: long, weightless deceleration inspired by ink settling on misted paper. */
    val SILK_GLIDE = PathInterpolator(0.16f, 1f, 0.3f, 1f)
    /** Softly damped spring (zero harsh bounce): releasing a swiped card, tab, or edge handle. */
    val SOFT_SPRING = android.animation.TimeInterpolator { t ->
        if (t >= 1f) 1f else {
            val x = t.toDouble()
            (1.0 - Math.exp(-8.6 * x) * (Math.cos(4.2 * x) + 1.45 * Math.sin(4.2 * x))).toFloat().coerceIn(0f, 1.04f)
        }
    }

    /** Damped spring with one soft overshoot: the A Yue sheet landing. Ends at rest when t = 1. */
    val SPRING = android.animation.TimeInterpolator { t ->
        if (t >= 1f) 1f else {
            val x = t.toDouble()
            (1.0 - Math.exp(-7.2 * x) * (Math.cos(6.4 * x) + 1.125 * Math.sin(6.4 * x))).toFloat()
        }
    }

    const val ENTER_MS = 360L
    const val EXIT_MS = 220L

    /** Smooth asymptotic resistance for over-swipes (never hits a hard wall). */
    fun rubberBand(delta: Float, limit: Float): Float {
        if (limit <= 0f) return 0f
        val d = kotlin.math.abs(delta)
        val sign = if (delta < 0f) -1f else 1f
        return sign * ((d * limit * 0.55f) / (limit * 0.55f + d))
    }

    /** Continuous GPU-layer handoff when switching tabs ([direction]: +1 next, -1 prev). */
    fun tabTransition(view: View, direction: Int) {
        val w = view.width.coerceAtLeast(1).toFloat()
        val dir = if (direction >= 0) 1f else -1f
        view.animate().cancel()
        view.alpha = 0.72f
        view.scaleX = 0.985f
        view.scaleY = 0.985f
        view.translationX = dir * (w * 0.10f).coerceAtMost(YueTheme.dpF(view.context, 96f))
        view.animate()
            .alpha(1f)
            .scaleX(1f)
            .scaleY(1f)
            .translationX(0f)
            .setDuration(290L)
            .setInterpolator(SILK_GLIDE)
            .withLayer()
            .start()
    }

    @Volatile private var blurCache: Boolean? = null

    fun allowBlur(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
        val power = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        if (power?.isPowerSaveMode == true) return false
        blurCache?.let { return it }
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val mem = ActivityManager.MemoryInfo().also { am?.getMemoryInfo(it) }
        val ok = am != null && !am.isLowRamDevice && mem.totalMem > 4_500_000_000L
        blurCache = ok
        return ok
    }

    /** The layer behind a panel: shrinks by 3 % and blurs up to 16 dp as [progress] goes 0 → 1. */
    fun recede(view: View?, progress: Float) {
        view ?: return
        val p = progress.coerceIn(0f, 1f)
        val s = 1f - 0.03f * p
        view.scaleX = s
        view.scaleY = s
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val r = YueTheme.dpF(view.context, 16f) * p
            view.setRenderEffect(
                if (r > 0.5f && allowBlur(view.context)) RenderEffect.createBlurEffect(r, r, Shader.TileMode.CLAMP) else null
            )
        }
    }

    fun animate(from: Float, to: Float, duration: Long, interp: android.animation.TimeInterpolator, onEnd: (() -> Unit)? = null, onUpdate: (Float) -> Unit): ValueAnimator =
        ValueAnimator.ofFloat(from, to).apply {
            this.duration = duration
            interpolator = interp
            addUpdateListener { onUpdate(it.animatedValue as Float) }
            if (onEnd != null) {
                addListener(object : AnimatorListenerAdapter() {
                    private var cancelled = false
                    override fun onAnimationCancel(animation: Animator) { cancelled = true }
                    override fun onAnimationEnd(animation: Animator) { if (!cancelled) onEnd() }
                })
            }
            start()
        }

    /** Full-screen overlay (tab switcher, omnibox): fades in while settling from a slight zoom. */
    fun overlayIn(view: View, fromScale: Float = 1.04f, fromDy: Float = 0f) {
        view.animate().cancel()
        view.alpha = 0f
        view.scaleX = fromScale
        view.scaleY = fromScale
        view.translationY = fromDy
        view.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f)
            .setDuration(ENTER_MS).setInterpolator(DECELERATE).withLayer().start()
    }

    fun overlayOut(view: View, toScale: Float = 1.04f, toDy: Float = 0f, end: () -> Unit) {
        view.animate().cancel()
        view.animate().alpha(0f).scaleX(toScale).scaleY(toScale).translationY(toDy)
            .setDuration(EXIT_MS).setInterpolator(ACCELERATE).withLayer()
            .withEndAction {
                end()
                view.alpha = 1f
                view.scaleX = 1f
                view.scaleY = 1f
                view.translationY = 0f
            }.start()
    }

    /** Bar sliding in from its edge (find bar, translate bar). [fromTop] = comes down from above. */
    fun barIn(view: View, fromTop: Boolean) {
        view.animate().cancel()
        view.alpha = 0f
        view.translationY = YueTheme.dpF(view.context, if (fromTop) -12f else 12f)
        view.animate().alpha(1f).translationY(0f).setDuration(280L).setInterpolator(DECELERATE).start()
    }

    /** Page content cross-fade after a navigation inside a screen (settings sub-pages). */
    fun contentIn(view: View, direction: Int) {
        view.animate().cancel()
        view.alpha = 0f
        view.translationX = direction * view.width * 0.08f
        view.animate().alpha(1f).translationX(0f).setDuration(320L).setInterpolator(DECELERATE).start()
    }

    /**
     * Predictive back / edge swipe on a page: the page shrinks, rounds its corners and shifts
     * toward the swipe while the finger moves; on release it either leaves (and the next page
     * fades in) or springs back. Same shape as Android's in-app predictive back.
     */
    class PageSwipe(private val content: View) {
        private var anim: ValueAnimator? = null
        private var edge = 1 // 1 = from the left edge (content moves right), -1 = from the right
        private var last = 0f
        private val radiusMax = YueTheme.dpF(content.context, 28f)
        private var radius = 0f
        private val outline = object : ViewOutlineProvider() {
            override fun getOutline(view: View, o: Outline) {
                o.setRoundRect(0, 0, view.width, view.height, radius)
            }
        }

        fun start(fromLeftEdge: Boolean) {
            anim?.cancel()
            edge = if (fromLeftEdge) 1 else -1
            content.outlineProvider = outline
            content.clipToOutline = true
        }

        fun progress(p: Float) {
            last = p.coerceIn(0f, 1f)
            apply(last)
        }

        private fun apply(p: Float) {
            val s = 1f - 0.08f * p
            content.scaleX = s
            content.scaleY = s
            content.translationX = edge * YueTheme.dpF(content.context, 28f) * p
            radius = radiusMax * (p * 3f).coerceAtMost(1f)
            content.invalidateOutline()
        }

        fun cancel() {
            anim?.cancel()
            anim = animate(last, 0f, 300L, SOFT_SPRING, onEnd = { reset() }) { apply(it) }
        }

        /** The back action runs once the old page has slid away; the new one then glides in. */
        fun commit(action: () -> Unit) {
            anim?.cancel()
            val from = last
            val w = content.width.toFloat().coerceAtLeast(1f)
            anim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 155L
                interpolator = ACCELERATE
                addUpdateListener {
                    val t = it.animatedValue as Float
                    apply(from + (1f - from) * t * 0.45f)
                    content.translationX = edge * (YueTheme.dpF(content.context, 28f) + w * 0.14f * t)
                    content.alpha = 1f - 0.85f * t
                }
                addListener(object : AnimatorListenerAdapter() {
                    private var cancelled = false
                    override fun onAnimationCancel(animation: Animator) {
                        cancelled = true
                        reset()
                    }
                    override fun onAnimationEnd(animation: Animator) {
                        if (cancelled) return
                        action()
                        content.translationX = -edge * w * 0.07f
                        content.scaleX = 0.975f
                        content.scaleY = 0.975f
                        content.alpha = 0.28f
                        radius = 0f
                        content.invalidateOutline()
                        content.animate().cancel()
                        content.animate().alpha(1f).translationX(0f).scaleX(1f).scaleY(1f)
                            .setDuration(320L).setInterpolator(SILK_GLIDE).withLayer()
                            .withEndAction { reset() }.start()
                    }
                })
                start()
            }
        }

        fun reset() {
            content.scaleX = 1f
            content.scaleY = 1f
            content.translationX = 0f
            content.alpha = 1f
            radius = 0f
            content.clipToOutline = false
            content.outlineProvider = ViewOutlineProvider.BACKGROUND
            last = 0f
        }
    }
}
