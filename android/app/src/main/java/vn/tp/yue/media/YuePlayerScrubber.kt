package vn.tp.yue.media

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import vn.tp.yue.ui.YueMotion
import vn.tp.yue.ui.YueTheme
import kotlin.math.abs

/**
 * Pro mobile video scrubber drawn with Canvas:
 * - 48dp invisible touch target (easy for thumbs in landscape)
 * - Slim 3dp resting track that smoothly expands to 6dp while scrubbing
 * - 3 visual layers: track, real buffered range, active `palette.accent` progress
 * - Optional chapter tick gaps, A-B repeat highlight band, and subtle heatmap curve
 * - VLC/NextPlayer-style vertical slide-off fine scrubbing (0.25x sensitivity)
 */
class YuePlayerScrubber(context: Context) : View(context) {

    interface Listener {
        fun onScrubStart()
        fun onScrubChange(progressFrac: Float, thumbX: Float, fineMode: Boolean)
        fun onScrubEnd(progressFrac: Float, cancelled: Boolean)
    }

    var listener: Listener? = null

    private val dp = resources.displayMetrics.density
    private var accentColor = 0xFF7BD1D8.toInt()
    private var progressFrac = 0f
    private var bufferedFrac = 0f
    private var durationMs = 0L
    private var chapters: List<YueVideoChapter> = emptyList()
    private var heatmap: FloatArray = FloatArray(0)
    private var abStartFrac = -1f
    private var abEndFrac = -1f

    private var dragging = false
    private var fineMode = false
    private var downY = 0f
    private var lastRawX = 0f
    private var lastChapterTickIdx = -1
    private var expand = 0f // 0 = resting (3dp), 1 = active (6dp)
    private var expandAnim: ValueAnimator? = null

    private val baseTrackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x48FFFFFF
        style = Paint.Style.FILL
    }
    private val bufferPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x7AFFFFFF
        style = Paint.Style.FILL
    }
    private val activePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = accentColor
        style = Paint.Style.FILL
    }
    private val abPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x66FFFFFF
        style = Paint.Style.FILL
    }
    private val chapterTickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xD90B0E14.toInt()
        style = Paint.Style.FILL
    }
    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = accentColor
        style = Paint.Style.FILL
    }
    private val thumbHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = YueTheme.withAlpha(accentColor, 64)
        style = Paint.Style.FILL
    }
    private val heatFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val heatStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0x78FFFFFF
        style = Paint.Style.STROKE
        strokeWidth = 1.2f * dp
        strokeCap = Paint.Cap.ROUND
    }
    private val heatFillPath = Path()
    private val heatStrokePath = Path()
    private var lastHeatH = -1f

    init {
        isClickable = true
        isFocusable = true
    }

    fun applyPalette(palette: YueTheme.Palette) {
        accentColor = YuePlayerPalette.accentOnDark(palette.accent)
        activePaint.color = accentColor
        thumbPaint.color = accentColor
        thumbHaloPaint.color = YueTheme.withAlpha(accentColor, 76)
        abPaint.color = YueTheme.withAlpha(accentColor, 118)
        invalidate()
    }

    fun setState(posMs: Long, durMs: Long, bufEndMs: Long) {
        durationMs = durMs.coerceAtLeast(0L)
        if (!dragging) {
            progressFrac = if (durationMs > 0L) (posMs.toDouble() / durationMs.toDouble()).toFloat().coerceIn(0f, 1f) else 0f
        }
        bufferedFrac = if (durationMs > 0L && bufEndMs > 0L) (bufEndMs.toDouble() / durationMs.toDouble()).toFloat().coerceIn(0f, 1f) else 0f
        invalidate()
    }

    fun setChapters(list: List<YueVideoChapter>) {
        chapters = list
        invalidate()
    }

    fun setHeatmap(data: FloatArray) {
        heatmap = data
        invalidate()
    }

    fun setAbRepeat(startMs: Long, endMs: Long) {
        if (durationMs > 0L && startMs >= 0L) {
            abStartFrac = (startMs.toDouble() / durationMs.toDouble()).toFloat().coerceIn(0f, 1f)
            abEndFrac = if (endMs > startMs) (endMs.toDouble() / durationMs.toDouble()).toFloat().coerceIn(0f, 1f) else -1f
        } else {
            abStartFrac = -1f
            abEndFrac = -1f
        }
        invalidate()
    }

    fun currentThumbX(): Float {
        val pad = 10f * dp
        val usable = (width - pad * 2f).coerceAtLeast(1f)
        return pad + usable * progressFrac
    }

    private fun animateExpand(target: Float) {
        expandAnim?.cancel()
        expandAnim = YueMotion.animate(expand, target, 160L, YueMotion.SILK_GLIDE) {
            expand = it
            invalidate()
        }
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val desiredH = (44f * dp).toInt()
        setMeasuredDimension(getDefaultSize(suggestedMinimumWidth, widthMeasureSpec), resolveSize(desiredH, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val pad = 10f * dp
        val usable = (w - pad * 2f).coerceAtLeast(1f)
        val trackH = (3f + 3f * expand) * dp
        val cy = h - 14f * dp
        val top = cy - trackH * 0.5f
        val bot = cy + trackH * 0.5f
        val r = trackH * 0.5f

        // Subtle Most-Replayed heatmap above track when real data exists (fades stronger while scrubbing)
        if (heatmap.size >= 8) {
            val amp = (11f + 9f * expand) * dp
            val baseY = top - 2.5f * dp
            if (lastHeatH != amp + baseY) {
                lastHeatH = amp + baseY
                heatFillPaint.shader = LinearGradient(
                    0f, baseY - amp, 0f, baseY,
                    0x55FFFFFF, 0x05FFFFFF, Shader.TileMode.CLAMP
                )
            }
            heatFillPath.reset()
            heatStrokePath.reset()
            val n = heatmap.size
            val step = usable / (n - 1).coerceAtLeast(1)
            var px = pad
            var py = baseY - heatmap[0].coerceIn(0f, 1f) * amp
            heatFillPath.moveTo(px, baseY)
            heatFillPath.lineTo(px, py)
            heatStrokePath.moveTo(px, py)
            for (i in 1 until n) {
                val x = pad + i * step
                val y = baseY - heatmap[i].coerceIn(0f, 1f) * amp
                val mx = (px + x) * 0.5f
                heatFillPath.cubicTo(mx, py, mx, y, x, y)
                heatStrokePath.cubicTo(mx, py, mx, y, x, y)
                px = x
                py = y
            }
            heatFillPath.lineTo(px, baseY)
            heatFillPath.close()
            val alpha = (95 + (145 * expand)).toInt().coerceIn(0, 255)
            heatFillPaint.alpha = alpha
            heatStrokePaint.alpha = (alpha * 0.85f).toInt()
            canvas.drawPath(heatFillPath, heatFillPaint)
            canvas.drawPath(heatStrokePath, heatStrokePaint)
        }

        // 1. Base track
        canvas.drawRoundRect(pad, top, pad + usable, bot, r, r, baseTrackPaint)
        // 2. Buffered track
        if (bufferedFrac > 0.002f) {
            canvas.drawRoundRect(pad, top, pad + usable * bufferedFrac, bot, r, r, bufferPaint)
        }
        // 3. A-B repeat range highlight
        if (abStartFrac >= 0f) {
            val ax = pad + usable * abStartFrac
            val bx = if (abEndFrac > abStartFrac) pad + usable * abEndFrac else ax + 3f * dp
            canvas.drawRoundRect(ax, top - 1f * dp, bx, bot + 1f * dp, r, r, abPaint)
        }
        // 4. Active progress track
        val thumbX = pad + usable * progressFrac
        if (progressFrac > 0.001f) {
            canvas.drawRoundRect(pad, top, thumbX.coerceAtLeast(pad + r), bot, r, r, activePaint)
        }
        // 5. Chapter marker gaps
        if (durationMs > 0L && chapters.size >= 2) {
            val tickW = 2f * dp
            for (ch in chapters) {
                if (ch.startSec <= 0L) continue
                val f = (ch.startSec * 1000.0 / durationMs.toDouble()).toFloat()
                if (f in 0.01f..0.99f) {
                    val tx = pad + usable * f
                    canvas.drawRect(tx - tickW * 0.5f, top - 0.5f * dp, tx + tickW * 0.5f, bot + 0.5f * dp, chapterTickPaint)
                }
            }
        }
        // 6. Thumb + subtle accent halo while dragging
        if (expand > 0.05f) {
            canvas.drawCircle(thumbX, cy, (9f + 5f * expand) * dp, thumbHaloPaint)
        }
        val thumbR = (6f + 2.5f * expand) * dp
        canvas.drawCircle(thumbX, cy, thumbR, thumbPaint)
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (durationMs <= 0L) return false
        val pad = 10f * dp
        val usable = (width - pad * 2f).coerceAtLeast(1f)
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                dragging = true
                fineMode = false
                downY = ev.rawY
                lastRawX = ev.rawX
                lastChapterTickIdx = -1
                progressFrac = ((ev.x - pad) / usable).coerceIn(0f, 1f)
                animateExpand(1f)
                listener?.onScrubStart()
                listener?.onScrubChange(progressFrac, currentThumbX(), false)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!dragging) return false
                val liftPx = downY - ev.rawY
                val wantFine = liftPx > 52f * dp
                if (wantFine != fineMode) {
                    fineMode = wantFine
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                }
                val dx = ev.rawX - lastRawX
                lastRawX = ev.rawX
                progressFrac = if (fineMode) {
                    (progressFrac + (dx / usable) * 0.25f).coerceIn(0f, 1f)
                } else {
                    ((ev.x - pad) / usable).coerceIn(0f, 1f)
                }
                if (chapters.size >= 2) {
                    val curSec = ((progressFrac * durationMs) / 1000L).toLong()
                    val chIdx = chapters.indexOfLast { it.startSec <= curSec }
                    if (chIdx != lastChapterTickIdx && chIdx >= 0 && lastChapterTickIdx >= 0) {
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    }
                    lastChapterTickIdx = chIdx
                }
                invalidate()
                listener?.onScrubChange(progressFrac, currentThumbX(), fineMode)
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!dragging) return false
                dragging = false
                val cancelled = ev.actionMasked == MotionEvent.ACTION_CANCEL
                fineMode = false
                parent?.requestDisallowInterceptTouchEvent(false)
                animateExpand(0f)
                listener?.onScrubEnd(progressFrac, cancelled)
                return true
            }
        }
        return super.onTouchEvent(ev)
    }
}
