package vn.tp.yue.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.LinearLayout
import android.widget.TextView
import vn.tp.yue.R
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * 3-in-1 Animated Thinking Indicator for A Yue ("Tich Phong Nguyet Anh x Hermes Multi-Step"):
 * - Canvas floating crescent moon with breathing halo, 2 orbiting stars, and soft Tich Phong wind wave
 * - Live current status + collapsible Hermes multi-step trail (`step1 -> step2 -> ...`)
 */
class YueLunarThinkingView(
    ctx: Context,
    private val palette: YueTheme.Palette
) : LinearLayout(ctx) {

    private var phase = 0f
    private val steps = ArrayList<String>(4)
    private val glyph = MoonCanvas(ctx)
    private val maxTextW = (ctx.resources.displayMetrics.widthPixels * 0.62f).toInt()
    private val titleTv = TextView(ctx).apply {
        text = ctx.getString(R.string.ai_thinking)
        setTextColor(palette.accent)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        setTypeface(typeface, Typeface.BOLD)
        maxWidth = maxTextW
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
    }
    private val trailTv = TextView(ctx).apply {
        visibility = View.GONE
        setTextColor(palette.textSecondary)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        maxWidth = maxTextW
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
    }
    private val anim = ValueAnimator.ofFloat(0f, (2.0 * PI).toFloat()).apply {
        duration = 2600L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            phase = it.animatedValue as Float
            glyph.invalidate()
        }
    }

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, YueTheme.dp(ctx, 2f), YueTheme.dp(ctx, 4f), YueTheme.dp(ctx, 2f))
        val size = YueTheme.dp(ctx, 36f)
        addView(glyph, LayoutParams(size, size).apply { marginEnd = YueTheme.dp(ctx, 8f) })
        val col = LinearLayout(ctx).apply {
            orientation = VERTICAL
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
        }
        col.addView(titleTv)
        col.addView(trailTv)
        addView(col)
    }

    fun setStatus(label: String) {
        val clean = label.trim()
        if (clean.isEmpty()) return
        titleTv.text = clean
        val compact = clean.removeSuffix("...").removeSuffix("\u2026").trim()
        if (compact.isNotEmpty() && steps.lastOrNull() != compact) {
            if (steps.size >= 4) steps.removeAt(0)
            steps.add(compact)
            if (steps.size >= 2) {
                trailTv.text = steps.joinToString(" -> ")
                trailTv.visibility = View.VISIBLE
            }
        }
    }

    fun stop() {
        anim.cancel()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (visibility == View.VISIBLE && !anim.isRunning) anim.start()
    }

    override fun onVisibilityChanged(changedView: View, visibility: Int) {
        super.onVisibilityChanged(changedView, visibility)
        if (visibility == View.VISIBLE && isAttachedToWindow) {
            if (!anim.isRunning) anim.start()
        } else {
            anim.cancel()
        }
    }

    override fun onDetachedFromWindow() {
        anim.cancel()
        super.onDetachedFromWindow()
    }

    private inner class MoonCanvas(ctx: Context) : View(ctx) {
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        private val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = YueTheme.dpF(ctx, 1.5f)
        }
        private val path = Path()
        private val d = ctx.resources.displayMetrics.density

        override fun onDraw(canvas: Canvas) {
            val cx = width * 0.5f
            val cy = height * 0.46f
            val breath = 0.5f + 0.5f * sin(phase)

            // 1. Soft breathing halo
            fill.color = YueTheme.withAlpha(palette.accent, (22 + 34 * breath).toInt())
            canvas.drawCircle(cx, cy, 13.5f * d + 2.2f * d * breath, fill)

            // 2. Floating crescent moon (vertical sine bobbing)
            val bob = sin(phase * 1.0f) * 2.0f * d
            val mx = cx - 0.5f * d
            val my = cy + bob
            val mr = 7.4f * d
            fill.color = palette.accent
            path.reset()
            path.moveTo(mx + 0.25f * mr, my - mr)
            path.cubicTo(mx - mr * 1.08f, my - mr * 0.6f, mx - mr * 1.08f, my + mr * 0.6f, mx + 0.25f * mr, my + mr)
            path.cubicTo(mx - mr * 0.42f, my + mr * 0.55f, mx - mr * 0.42f, my - mr * 0.55f, mx + 0.25f * mr, my - mr)
            path.close()
            canvas.drawPath(path, fill)

            // 3. Two orbiting mini stars
            drawStar(canvas, cx + cos(phase) * 12.2f * d, cy + sin(phase) * 8.2f * d, 2.1f * d, (145 + 110 * breath).toInt())
            val p2 = phase + PI.toFloat()
            drawStar(canvas, cx + cos(p2) * 11.4f * d, cy + sin(p2) * 7.6f * d, 1.5f * d, (145 + 110 * (1f - breath)).toInt())

            // 4. Gentle Tich Phong wind ribbon beneath
            val wy = height * 0.84f
            val shift = cos(phase) * 1.8f * d
            wavePaint.color = YueTheme.withAlpha(palette.accent, (105 + 85 * breath).toInt())
            path.reset()
            path.moveTo(cx - 10f * d, wy)
            path.quadTo(cx - 2f * d, wy - 2.3f * d + shift, cx + 10f * d, wy - 1.2f * d - shift * 0.5f)
            canvas.drawPath(path, wavePaint)
        }

        private fun drawStar(canvas: Canvas, sx: Float, sy: Float, r: Float, alpha: Int) {
            fill.color = YueTheme.withAlpha(palette.accent, alpha)
            path.reset()
            path.moveTo(sx, sy - r)
            path.quadTo(sx, sy, sx + r, sy)
            path.quadTo(sx, sy, sx, sy + r)
            path.quadTo(sx, sy, sx - r, sy)
            path.quadTo(sx, sy, sx, sy - r)
            path.close()
            canvas.drawPath(path, fill)
        }
    }
}
