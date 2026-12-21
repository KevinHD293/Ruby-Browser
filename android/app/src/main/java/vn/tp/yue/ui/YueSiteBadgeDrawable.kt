package vn.tp.yue.ui

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import kotlin.math.max
import kotlin.math.min

/**
 * Circular site badge for the omnibox — port of Velo's `CapsuleBar.Badge`:
 * - With a favicon: light disc (white on light bars, slate on dark bars), the favicon
 *   fitted inside at 70% of the radius via a bitmap shader, plus a hairline ring.
 * - Without a favicon: the site's first letter on a disc coloured by host hash
 *   (VeloMotionSpec.badgeColor palette).
 */
class YueSiteBadgeDrawable(
    private val icon: Bitmap?,
    private val letter: String,
    private val discColor: Int,
    private val darkChrome: Boolean,
    private val density: Float = 1f
) : Drawable() {

    companion object {
        /** VeloMotionSpec.badgeColor — 8-tone palette picked by host hash. */
        private val BADGE_COLORS = intArrayOf(
            0xFF5B7CFA.toInt(), 0xFF2AA876.toInt(), 0xFFE0614F.toInt(), 0xFF8E63E8.toInt(),
            0xFFE59A2F.toInt(), 0xFF2E9BC8.toInt(), 0xFFD2558B.toInt(), 0xFF5F8F3A.toInt()
        )

        fun colorFor(host: String): Int {
            var h = 0
            for (c in host) h = h * 31 + c.code
            return BADGE_COLORS[(h and Int.MAX_VALUE) % BADGE_COLORS.size]
        }

        /** VeloMotionSpec.badgeLetter — first letter/digit, www./m./mobile. stripped. */
        fun letterFor(host: String): String {
            var s = host.lowercase()
            for (p in listOf("www.", "m.", "mobile.")) {
                if (s.startsWith(p) && s.length > p.length) s = s.substring(p.length)
            }
            for (c in s) {
                if (c.isLetterOrDigit()) return c.uppercase()
            }
            return "?"
        }
    }

    private val hasIcon = icon != null && !icon.isRecycled
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = density * 0.8f
        color = if (darkChrome) 0x33FFFFFF else 0x1F000000
    }
    private val letterPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }
    private val shader: BitmapShader? = if (hasIcon) {
        BitmapShader(icon!!, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).also { iconPaint.shader = it }
    } else null
    private val matrix = Matrix()
    private val textBounds = Rect()

    init {
        fill.color = if (hasIcon) {
            if (darkChrome) 0xFF2A2F3B.toInt() else Color.WHITE
        } else {
            discColor
        }
    }

    override fun onBoundsChange(bounds: Rect) {
        super.onBoundsChange(bounds)
        val minDim = min(bounds.width(), bounds.height()).toFloat()
        letterPaint.textSize = minDim * 0.46f
        val bmp = if (hasIcon) icon else null
        val sh = shader
        if (bmp != null && sh != null && minDim > 0f) {
            val scale = (minDim * 0.7f) / max(bmp.width, bmp.height)
            matrix.setScale(scale, scale)
            matrix.postTranslate(
                bounds.exactCenterX() - (bmp.width * scale) / 2f,
                bounds.exactCenterY() - (bmp.height * scale) / 2f
            )
            sh.setLocalMatrix(matrix)
        }
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.isEmpty) return
        val cx = b.exactCenterX()
        val cy = b.exactCenterY()
        val r = min(b.width(), b.height()) / 2f
        if (r <= 0f) return
        canvas.drawCircle(cx, cy, r, fill)
        if (hasIcon) {
            canvas.drawCircle(cx, cy, r * 0.7f, iconPaint)
            canvas.drawCircle(cx, cy, r - ringPaint.strokeWidth / 2f, ringPaint)
        } else {
            letterPaint.getTextBounds(letter, 0, letter.length, textBounds)
            canvas.drawText(letter, cx, cy - textBounds.exactCenterY(), letterPaint)
        }
    }

    override fun setAlpha(alpha: Int) {
        fill.alpha = alpha
        iconPaint.alpha = alpha
        ringPaint.alpha = alpha
        letterPaint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        fill.colorFilter = colorFilter
        iconPaint.colorFilter = colorFilter
        ringPaint.colorFilter = colorFilter
        letterPaint.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = android.graphics.PixelFormat.TRANSLUCENT
}
