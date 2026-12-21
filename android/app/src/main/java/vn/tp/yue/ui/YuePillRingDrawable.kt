package vn.tp.yue.ui

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PathMeasure
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.Drawable
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Port of Velo's `CapsuleBar.Ring`: a stroke that traces the omnibox pill's stadium
 * outline, filled up to [fraction] (page-load progress), with a glowing head dot.
 * The shield "heat" drops from PlayFxSpec are intentionally omitted.
 */
class YuePillRingDrawable(private val density: Float) : Drawable() {

    companion object {
        private fun withAlpha(c: Int, a: Int) = (c and 0x00FFFFFF) or ((a.coerceIn(0, 255)) shl 24)

        private fun mix(a: Int, b: Int, t: Float): Int {
            val u = max(0f, min(1f, t))
            val ar = (a shr 16) and 0xFF; val ag = (a shr 8) and 0xFF; val ab = a and 0xFF
            val br = (b shr 16) and 0xFF; val bg = (b shr 8) and 0xFF; val bb = b and 0xFF
            return (255 shl 24) or
                (((ar + (br - ar) * u).roundToInt().coerceIn(0, 255)) shl 16) or
                (((ag + (bg - ag) * u).roundToInt().coerceIn(0, 255)) shl 8) or
                ((ab + (bb - ab) * u).roundToInt().coerceIn(0, 255))
        }

        /** Port of VeloMotionSpec.photonTone — page theme color -> vivid ring tone. */
        fun photonTone(color: Int, accent: Int, dark: Boolean): Int {
            if (color == 0) return accent
            val r = ((color shr 16) and 0xFF) / 255f
            val g = ((color shr 8) and 0xFF) / 255f
            val b = (color and 0xFF) / 255f
            val maxC = max(r, max(g, b))
            val minC = maxC - min(r, min(g, b))
            if (minC < 0.06f) return accent
            val h = when {
                maxC == r -> ((g - b) / minC) % 6f
                maxC == g -> ((b - r) / minC) + 2f
                else -> ((r - g) / minC) + 4f
            }
            var hue = h * 60f
            if (hue < 0f) hue += 360f
            val sat = max(0.35f, min(0.85f, if (maxC <= 0f) 0f else minC / maxC))
            val light = if (dark) max(0.82f, maxC) else max(0.5f, min(0.8f, maxC))
            val c = sat * light
            val x = (1f - abs(((hue / 60f) % 2f) - 1f)) * c
            val m = light - c
            var rC = 0f; var gC = 0f; var bC = 0f
            when {
                hue < 60f -> { rC = c; gC = x }
                hue < 120f -> { rC = x; gC = c }
                hue < 180f -> { gC = c; bC = x }
                hue < 240f -> { gC = x; bC = c }
                hue < 300f -> { rC = x; bC = c }
                else -> { rC = c; bC = x }
            }
            return ((rC + m).roundToInt().coerceIn(0, 255) shl 16) or
                (0xFF shl 24) or
                ((gC + m).roundToInt().coerceIn(0, 255) shl 8) or
                (bC + m).roundToInt().coerceIn(0, 255)
        }
    }

    private val body = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeWidth = density * 2f
    }
    private val halo = Paint(Paint.ANTI_ALIAS_FLAG)
    private val core = Paint(Paint.ANTI_ALIAS_FLAG)
    private val outline = Path()
    private val shown = Path()
    private val measure = PathMeasure()
    private val arc = RectF()
    private val head = FloatArray(2)

    private var length = 0f
    private var fraction = 0f
    private var baseColor = 0
    private var alphaValue = 255

    fun setColor(c: Int) {
        if (c == baseColor) return
        baseColor = c
        applyInk()
    }

    fun setFraction(f: Float) {
        val v = max(0f, min(1f, f))
        if (v == fraction) return
        fraction = v
        rebuild()
        invalidateSelf()
    }

    private fun applyInk() {
        val ink = baseColor
        body.color = withAlpha(ink, 230)
        halo.color = withAlpha(ink, 89)
        core.color = mix(ink, Color.WHITE, 0.7f)
        body.alpha = (alphaValue * 230) / 255
        invalidateSelf()
    }

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        val sw = body.strokeWidth / 2f
        val f = bounds.left + sw
        val f2 = bounds.top + sw
        val f3 = bounds.right - sw
        val f4 = bounds.bottom - sw
        outline.reset()
        shown.reset()
        length = 0f
        val w = f3 - f
        if (w < 4f) return
        val h = f4 - f2
        if (h < 4f) return
        val r = min(h / 2f, w / 2f)
        val midY = (f2 + f4) / 2f
        outline.moveTo(f, midY)
        outline.lineTo(f, f2 + r)
        val d = 2f * r
        outline.arcTo(RectF(f, f2, f + d, f2 + d), 180f, 90f, false)
        outline.lineTo(f3 - r, f2)
        outline.arcTo(RectF(f3 - d, f2, f3, f2 + d), 270f, 90f, false)
        outline.lineTo(f3, f4 - r)
        outline.arcTo(RectF(f3 - d, f4 - d, f3, f4), 0f, 90f, false)
        outline.lineTo(f + r, f4)
        outline.arcTo(RectF(f, f4 - d, f + d, f4), 90f, 90f, false)
        outline.lineTo(f, midY)
        measure.setPath(outline, false)
        length = measure.length
        rebuild()
    }

    private fun rebuild() {
        shown.reset()
        if (length <= 0f || fraction <= 0f) return
        val f = length * fraction
        measure.getSegment(0f, f, shown, true)
        shown.rLineTo(0f, 0f)
        measure.getPosTan(min(f, length), head, null)
    }

    override fun draw(canvas: Canvas) {
        if (fraction <= 0f || length <= 0f) return
        canvas.drawPath(shown, body)
        canvas.drawCircle(head[0], head[1], density * 3.6f, halo)
        canvas.drawCircle(head[0], head[1], density * 1.7f, core)
    }

    override fun setAlpha(alpha: Int) {
        alphaValue = alpha
        applyInk()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        body.colorFilter = colorFilter
        halo.colorFilter = colorFilter
        core.colorFilter = colorFilter
    }

    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
