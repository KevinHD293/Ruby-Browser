package vn.tp.yue.ui

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.PI
import kotlin.math.sin

/**
 * YOYO / Gemini style animated accent glow edge & real-time 7-bar RMS voice waveform,
 * tinted with YueTheme's active palette.
 */
class YueAssistantGlowView(context: Context) : View(context) {

    enum class Mode { IDLE, LISTENING, THINKING, SPEAKING }

    private var mode = Mode.IDLE
    private var accentColor = 0xFF1E6CE5.toInt()
    private var secondaryColor = 0xFF64B5F6.toInt()
    private var phase = 0f
    private var rmsTarget = 0f
    private var rmsSmooth = 0f
    private var introBurstUntilMs = 0L

    private var lastHaloW = -1f
    private var lastHaloH = -1f
    private var lastHaloAlpha = -1
    private var lastHaloAccent = 0

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }

    private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = 2000L
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            phase = it.animatedFraction
            rmsSmooth += (rmsTarget - rmsSmooth) * 0.25f
            if (mode == Mode.IDLE && System.currentTimeMillis() >= introBurstUntilMs) {
                it.cancel()
            }
            invalidate()
        }
    }

    fun setPalette(palette: YueTheme.Palette) {
        accentColor = palette.accent
        secondaryColor = blendWithWhite(palette.accent, if (palette.isDark) 0.44f else 0.28f)
        lastHaloAccent = 0
        invalidate()
    }

    fun triggerIntroPulse() {
        introBurstUntilMs = System.currentTimeMillis() + 1850L
        if (!animator.isStarted) animator.start()
        invalidate()
    }

    fun setMode(newMode: Mode) {
        if (mode == newMode) return
        mode = newMode
        if (mode == Mode.IDLE) {
            rmsTarget = 0f
            rmsSmooth = 0f
            if (System.currentTimeMillis() >= introBurstUntilMs) {
                animator.cancel()
            }
        } else if (!animator.isStarted) {
            animator.start()
        }
        invalidate()
    }

    fun updateRmsDb(rmsdB: Float) {
        // SpeechRecognizer rmsdB typically spans -2 to 10 dB
        rmsTarget = ((rmsdB + 2f) / 12f).coerceIn(0.08f, 1f)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (mode != Mode.IDLE || System.currentTimeMillis() < introBurstUntilMs) {
            if (!animator.isStarted) animator.start()
        }
    }

    override fun onDetachedFromWindow() {
        animator.cancel()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val now = System.currentTimeMillis()
        val introProgress = ((introBurstUntilMs - now) / 1850f).coerceIn(0f, 1f)
        val isActive = mode != Mode.IDLE

        // Soft upper halo bloom cached unless geometry, alpha, or accent changed
        val haloAlpha = when {
            introProgress > 0f -> (78f * introProgress).toInt()
            isActive -> 52
            else -> 18
        }
        if (w != lastHaloW || h != lastHaloH || haloAlpha != lastHaloAlpha || accentColor != lastHaloAccent) {
            lastHaloW = w
            lastHaloH = h
            lastHaloAlpha = haloAlpha
            lastHaloAccent = accentColor
            haloPaint.shader = LinearGradient(
                0f, 0f, 0f, h,
                intArrayOf(YueTheme.withAlpha(accentColor, haloAlpha), Color.TRANSPARENT),
                null,
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, w, h, haloPaint)

        // Luminous top sweeping ribbon anchored to YueTheme accent palette
        val shift = w * phase
        glowPaint.shader = if (introProgress > 0f || isActive) {
            LinearGradient(
                shift - w * 0.55f, 0f, shift + w * 0.55f, 0f,
                intArrayOf(Color.TRANSPARENT, accentColor, secondaryColor, accentColor, Color.TRANSPARENT),
                floatArrayOf(0f, 0.24f, 0.5f, 0.76f, 1f),
                Shader.TileMode.MIRROR
            )
        } else {
            LinearGradient(
                0f, 0f, w, 0f,
                intArrayOf(Color.TRANSPARENT, accentColor, secondaryColor, accentColor, Color.TRANSPARENT),
                floatArrayOf(0f, 0.2f, 0.5f, 0.8f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        val strokeDp = when {
            introProgress > 0f -> 2.2f + 1.8f * introProgress
            isActive -> 3.2f
            else -> 1.8f
        }
        glowPaint.strokeWidth = YueTheme.dpF(context, strokeDp)
        glowPaint.alpha = when {
            introProgress > 0f -> (175 + (80 * introProgress).toInt()).coerceIn(0, 255)
            isActive -> 248
            else -> 145
        }
        val lineY = glowPaint.strokeWidth * 0.5f
        canvas.drawLine(0f, lineY, w, lineY, glowPaint)

        // Draw live 7-bar audio wave when listening or speaking
        if (mode == Mode.LISTENING || mode == Mode.SPEAKING) {
            val barCount = 7
            val barW = YueTheme.dpF(context, 4f)
            val gap = YueTheme.dpF(context, 5.5f)
            val totalW = barCount * barW + (barCount - 1) * gap
            val startX = (w - totalW) * 0.5f
            val centerY = h * 0.58f
            val maxBarH = (h - YueTheme.dpF(context, 8f)).coerceAtLeast(barW * 2f)
            val amp = if (mode == Mode.LISTENING) rmsSmooth.coerceAtLeast(0.18f) else 0.55f

            for (i in 0 until barCount) {
                val wave = sin((phase * 2.0 * PI) + i * 0.85).toFloat()
                val centerBias = 1f - (kotlin.math.abs(i - 3) * 0.14f)
                val barH = (maxBarH * (0.28f + 0.72f * amp * kotlin.math.abs(wave)) * centerBias)
                    .coerceIn(barW, maxBarH)
                val left = startX + i * (barW + gap)
                barPaint.color = if (i % 2 == 0) accentColor else secondaryColor
                canvas.drawRoundRect(
                    left,
                    centerY - barH * 0.5f,
                    left + barW,
                    centerY + barH * 0.5f,
                    barW * 0.5f,
                    barW * 0.5f,
                    barPaint
                )
            }
        }
    }

    private fun blendWithWhite(color: Int, ratio: Float): Int {
        val r = (Color.red(color) + (255 - Color.red(color)) * ratio).toInt().coerceIn(0, 255)
        val g = (Color.green(color) + (255 - Color.green(color)) * ratio).toInt().coerceIn(0, 255)
        val b = (Color.blue(color) + (255 - Color.blue(color)) * ratio).toInt().coerceIn(0, 255)
        return Color.rgb(r, g, b)
    }
}
