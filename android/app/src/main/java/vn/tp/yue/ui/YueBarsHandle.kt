package vn.tp.yue.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.os.Build
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import vn.tp.yue.data.YuePrefsClient
import kotlin.math.abs

/**
 * Compact edge handle shown while toolbars are in "Fully hidden" mode.
 * Tap or swipe inward to bring toolbars back; drag vertically to reposition (persisted).
 * Uses Yue's own palette styling (no VeloGlass).
 */
class YueBarsHandle(
    context: Context,
    private val onCallBars: () -> Unit
) : View(context) {

    private val dp = resources.displayMetrics.density
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 0.8f * dp
    }
    private val inkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * dp
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val pillRect = RectF()
    private val chevron = Path()
    private var leftHanded = false
    private var downX = 0f
    private var downY = 0f
    private var startShift = 0f
    private var dragging = false
    private var called = false
    private var watched: View? = null

    private val restRunnable = Runnable {
        animate().alpha(RESTING_ALPHA).setDuration(180L).start()
    }

    private val layoutFollow = OnLayoutChangeListener { _, _, t, _, b, _, ot, _, ob ->
        if (b - t != ob - ot) applySavedY(b - t)
    }

    init {
        isClickable = true
        isFocusable = true
        alpha = RESTING_ALPHA
        contentDescription = "Show toolbar"
    }

    fun style(palette: YueTheme.Palette, left: Boolean) {
        fillPaint.color = YueTheme.withAlpha(palette.surface, if (palette.isDark) 216 else 224)
        strokePaint.color = YueTheme.withAlpha(palette.divider, if (palette.isDark) 150 else 130)
        inkPaint.color = palette.textPrimary
        if (leftHanded != left) {
            leftHanded = left
            if (layoutParams != null) layoutParams = makeLayoutParams()
        }
        updateShape()
        invalidate()
    }

    fun makeLayoutParams(): FrameLayout.LayoutParams = FrameLayout.LayoutParams(
        (WIDE_DP * dp).toInt(),
        (TALL_DP * dp).toInt(),
        Gravity.TOP or (if (leftHanded) Gravity.START else Gravity.END)
    )

    fun comeIn() {
        animate().cancel()
        alpha = 1f
        translationX = (if (leftHanded) -1f else 1f) * 18f * dp
        animate().translationX(0f).setDuration(180L).start()
        restSoon()
    }

    private fun restSoon() {
        removeCallbacks(restRunnable)
        postDelayed(restRunnable, 2_000L)
    }

    private fun applySavedY(parentH: Int) {
        if (dragging || parentH <= 0) return
        val saved = YuePrefsClient.getString(context, YuePrefsClient.KEY_BARS_HANDLE_Y, "0.68").toFloatOrNull() ?: 0.68f
        translationY = computeShift(saved, parentH, (TALL_DP * dp).toInt())
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        watched = parent as? View
        watched?.addOnLayoutChangeListener(layoutFollow)
        watched?.let { applySavedY(it.height) }
    }

    override fun onDetachedFromWindow() {
        watched?.removeOnLayoutChangeListener(layoutFollow)
        watched = null
        removeCallbacks(restRunnable)
        animate().cancel()
        dragging = false
        super.onDetachedFromWindow()
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        updateShape()
        if (Build.VERSION.SDK_INT >= 29) {
            systemGestureExclusionRects = listOf(Rect(0, 0, r - l, b - t))
        }
    }

    private fun updateShape() {
        val w = width.toFloat()
        val h = height.toFloat()
        val out = 18f * dp
        val half = 24f * dp
        pillRect.set(if (leftHanded) -out else w - out, h / 2f - half, if (leftHanded) out else w + out, h / 2f + half)
        val dir = if (leftHanded) 1f else -1f
        val cx = if (leftHanded) 8.5f * dp else w - 8.5f * dp
        chevron.rewind()
        chevron.moveTo(cx - dir * 2f * dp, h / 2f - 4.5f * dp)
        chevron.lineTo(cx + dir * 2f * dp, h / 2f)
        chevron.lineTo(cx - dir * 2f * dp, h / 2f + 4.5f * dp)
    }

    override fun onDraw(canvas: Canvas) {
        val r = 24f * dp
        canvas.drawRoundRect(pillRect, r, r, fillPaint)
        canvas.drawRoundRect(pillRect, r, r, strokePaint)
        canvas.drawPath(chevron, inkPaint)
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        val dx = ev.rawX - downX
        val dy = ev.rawY - downY
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.rawX
                downY = ev.rawY
                startShift = translationY
                dragging = false
                called = false
                removeCallbacks(restRunnable)
                animate().cancel()
                translationX = 0f
                alpha = 1f
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val inward = if (leftHanded) dx else -dx
                val minInward = maxOf(slop.toFloat(), 22f * dp)
                if (!dragging && !called && inward > minInward && abs(dx) > abs(dy) * 1.35f) {
                    called = true
                    post(onCallBars)
                } else if (!called && (dragging || abs(dy) > slop)) {
                    dragging = true
                    val ph = (parent as? View)?.height ?: return true
                    val maxFree = (ph - height).coerceAtLeast(1)
                    translationY = computeShift((startShift + dy) / maxFree.toFloat(), ph, height)
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (dragging) {
                    val ph = (parent as? View)?.height ?: 1
                    if (abs(translationY - startShift) > 2f * dp) {
                        val frac = (translationY / (ph - height).coerceAtLeast(1).toFloat()).coerceIn(0.08f, 0.92f)
                        YuePrefsClient.putString(context, YuePrefsClient.KEY_BARS_HANDLE_Y, frac.toString())
                    }
                } else if (!called) {
                    performClick()
                }
                dragging = false
                restSoon()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                dragging = false
                restSoon()
                return true
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        post(onCallBars)
        return true
    }

    companion object {
        private const val WIDE_DP = 34
        private const val TALL_DP = 76
        private const val RESTING_ALPHA = 0.55f

        fun computeShift(place: Float, parentH: Int, ownH: Int): Float {
            val free = (parentH - ownH).coerceAtLeast(0).toFloat()
            return (free * place).coerceIn(free * 0.08f, free * 0.92f)
        }
    }
}
