package vn.tp.yue.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import kotlin.math.cos
import kotlin.math.sin

/**
 * Lightweight Canvas vector pattern renderer for .yth themes (0 KB image assets in APK).
 * Renders crisp, resolution-independent cultural motifs on NTP and toolbar surfaces.
 */
class YueThemePatternDrawable(
    private val ctx: Context,
    private val palette: YueTheme.Palette,
    private val pattern: String,
    private val patternAlpha: Int = 36,
    private val baseDrawable: Drawable? = null
) : Drawable() {

    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val path = Path()
    private val rect = RectF()
    private var cachedPrismW = -1f
    private var cachedPrismH = -1f
    private var cachedPrismCol = 0
    private var cachedPrismShader: LinearGradient? = null
    private var cachedInkH = -1f
    private var cachedInkAccent = 0
    private var cachedInkSec = 0
    private val cachedInkShaders = arrayOfNulls<LinearGradient>(4)

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.isEmpty) return
        if (baseDrawable != null) {
            baseDrawable.bounds = b
            baseDrawable.draw(canvas)
        } else {
            fillPaint.color = palette.bg
            canvas.drawRect(b, fillPaint)
        }

        val w = b.width().toFloat()
        val h = b.height().toFloat()
        val dp = ctx.resources.displayMetrics.density
        val alpha = patternAlpha.coerceIn(10, 120)
        val accentTint = YueTheme.withAlpha(palette.accent, alpha)
        val secondaryTint = YueTheme.withAlpha(palette.textSecondary, (alpha * 0.7f).toInt().coerceAtLeast(8))

        when (pattern) {
            "jade-cloud" -> drawJadeClouds(canvas, w, h, dp, accentTint, secondaryTint)
            "ink-mountain" -> drawInkMountains(canvas, w, h, dp, accentTint, secondaryTint)
            "imperial-frame" -> drawImperialFrame(canvas, w, h, dp, accentTint, secondaryTint)
            "crimson-seal" -> drawCrimsonSeal(canvas, w, h, dp, accentTint, secondaryTint)
            "starlight-mist" -> drawStarlightMist(canvas, w, h, dp, accentTint, secondaryTint)
            "zen-ripple" -> drawZenRipple(canvas, w, h, dp, accentTint, secondaryTint)
            "tet-blossom" -> drawTetBlossom(canvas, w, h, dp, accentTint, secondaryTint)
            "lunar-orbit" -> drawLunarOrbit(canvas, w, h, dp, accentTint, secondaryTint)
            "prism-sheen" -> drawPrismSheen(canvas, w, h, dp, accentTint)
        }
    }

    private fun drawJadeClouds(c: Canvas, w: Float, h: Float, dp: Float, accent: Int, sec: Int) {
        // 1. Bamboo stalks & leaves on right edge (Xanh Co Phong)
        strokePaint.color = sec
        strokePaint.strokeWidth = 1.5f * dp
        val bx = w * 0.90f
        var y = h * 0.12f
        val seg = 46f * dp
        while (y < h * 0.85f) {
            c.drawLine(bx, y, bx - 2f * dp, y + seg - 4f * dp, strokePaint)
            c.drawLine(bx - 5f * dp, y + seg - 2f * dp, bx + 4f * dp, y + seg - 2f * dp, strokePaint)
            y += seg
        }
        fillPaint.color = accent
        fun leaf(lx: Float, ly: Float, angleDeg: Float, len: Float) {
            c.save()
            c.translate(lx, ly)
            c.rotate(angleDeg)
            path.reset()
            path.moveTo(0f, 0f)
            path.quadTo(len * 0.5f, -len * 0.22f, len, 0f)
            path.quadTo(len * 0.5f, len * 0.22f, 0f, 0f)
            c.drawPath(path, fillPaint)
            c.restore()
        }
        leaf(bx - 2f * dp, h * 0.22f, -148f, 24f * dp)
        leaf(bx - 2f * dp, h * 0.23f, -122f, 18f * dp)
        leaf(bx - 2f * dp, h * 0.54f, -155f, 22f * dp)

        // 2. Classic Tuong Van auspicious clouds + Jade Bi-disc
        strokePaint.color = accent
        strokePaint.strokeWidth = 1.5f * dp
        fun cloud(cx: Float, cy: Float, s: Float) {
            path.reset()
            path.moveTo(cx - 44f * s, cy + 4f * s)
            path.cubicTo(cx - 44f * s, cy - 16f * s, cx - 20f * s, cy - 22f * s, cx - 8f * s, cy - 10f * s)
            path.cubicTo(cx + 2f * s, cy - 28f * s, cx + 28f * s, cy - 22f * s, cx + 32f * s, cy - 6f * s)
            path.cubicTo(cx + 46f * s, cy - 6f * s, cx + 48f * s, cy + 8f * s, cx + 34f * s, cy + 8f * s)
            path.lineTo(cx - 28f * s, cy + 8f * s)
            path.quadTo(cx - 38f * s, cy + 16f * s, cx - 26f * s, cy + 18f * s)
            c.drawPath(path, strokePaint)
        }
        cloud(w * 0.20f, h * 0.16f, dp * 0.85f)
        cloud(w * 0.24f, h * 0.84f, dp * 1.05f)
        strokePaint.color = sec
        c.drawCircle(w * 0.18f, h * 0.48f, 26f * dp, strokePaint)
        c.drawCircle(w * 0.18f, h * 0.48f, 10f * dp, strokePaint)
    }

    private fun drawInkMountains(c: Canvas, w: Float, h: Float, dp: Float, accent: Int, sec: Int) {
        // 4-layer misty Shan Shui mountains + crescent moon + distant cranes
        val layers = listOf(
            Triple(0.66f, 0.20f, sec),
            Triple(0.74f, 0.17f, accent),
            Triple(0.82f, 0.13f, YueTheme.withAlpha(palette.textSecondary, 34)),
            Triple(0.90f, 0.09f, YueTheme.withAlpha(palette.textPrimary, 26))
        )
        if (cachedInkH != h || cachedInkAccent != accent || cachedInkSec != sec) {
            cachedInkH = h
            cachedInkAccent = accent
            cachedInkSec = sec
            layers.forEachIndexed { idx, (baseY, amp, col) ->
                cachedInkShaders[idx] = LinearGradient(0f, h * (baseY - amp), 0f, h * (baseY + 0.18f), col, 0x00000000, Shader.TileMode.CLAMP)
            }
        }
        layers.forEachIndexed { idx, (baseY, amp, _) ->
            path.reset()
            path.moveTo(0f, h)
            path.lineTo(0f, h * baseY)
            val peaks = 3 + idx
            val step = w / peaks
            for (i in 0 until peaks) {
                val x1 = i * step + step * 0.45f
                val y1 = h * (baseY - amp * if ((i + idx) % 2 == 0) 1.0f else 0.58f)
                val x2 = (i + 1) * step
                val y2 = h * (baseY - amp * 0.18f)
                path.quadTo(x1, y1, x2, y2)
            }
            path.lineTo(w, h)
            path.close()
            fillPaint.shader = cachedInkShaders[idx]
            c.drawPath(path, fillPaint)
            fillPaint.shader = null
        }
        // Crescent moon & tiny flying cranes
        strokePaint.color = accent
        strokePaint.strokeWidth = 1.4f * dp
        c.drawCircle(w * 0.80f, h * 0.16f, 22f * dp, strokePaint)
        strokePaint.color = sec
        strokePaint.strokeWidth = 1.1f * dp
        fun crane(cx: Float, cy: Float, s: Float) {
            path.reset()
            path.moveTo(cx - 10f * s, cy + 2f * s)
            path.quadTo(cx - 5f * s, cy - 4f * s, cx, cy)
            path.quadTo(cx + 5f * s, cy - 4f * s, cx + 10f * s, cy + 2f * s)
            c.drawPath(path, strokePaint)
        }
        crane(w * 0.62f, h * 0.22f, dp)
        crane(w * 0.68f, h * 0.25f, dp * 0.75f)
    }

    private fun drawImperialFrame(c: Canvas, w: Float, h: Float, dp: Float, accent: Int, sec: Int) {
        // Imperial Hoi Van meander corners + circular longevity medallion
        strokePaint.color = accent
        strokePaint.strokeWidth = 1.4f * dp
        val m = 14f * dp
        val arm = 34f * dp
        val in1 = 8f * dp
        val in2 = 16f * dp
        fun corner(sx: Float, sy: Float, dx: Float, dy: Float) {
            path.reset()
            path.moveTo(sx, sy + dy * arm)
            path.lineTo(sx, sy)
            path.lineTo(sx + dx * arm, sy)
            path.lineTo(sx + dx * arm, sy + dy * in1)
            path.lineTo(sx + dx * in1, sy + dy * in1)
            path.lineTo(sx + dx * in1, sy + dy * (arm - in1))
            c.drawPath(path, strokePaint)
            c.drawRect(
                minOf(sx + dx * in2, sx + dx * (in2 + 8f * dp)),
                minOf(sy + dy * in2, sy + dy * (in2 + 8f * dp)),
                maxOf(sx + dx * in2, sx + dx * (in2 + 8f * dp)),
                maxOf(sy + dy * in2, sy + dy * (in2 + 8f * dp)),
                strokePaint
            )
        }
        corner(m, m, 1f, 1f)
        corner(w - m, m, -1f, 1f)
        corner(m, h - m, 1f, -1f)
        corner(w - m, h - m, -1f, -1f)

        strokePaint.color = sec
        strokePaint.strokeWidth = 1.1f * dp
        val cx = w * 0.5f
        val cy = h * 0.86f
        c.drawCircle(cx, cy, 26f * dp, strokePaint)
        c.drawCircle(cx, cy, 18f * dp, strokePaint)
        c.drawRect(cx - 6f * dp, cy - 6f * dp, cx + 6f * dp, cy + 6f * dp, strokePaint)
    }

    private fun drawCrimsonSeal(c: Canvas, w: Float, h: Float, dp: Float, accent: Int, sec: Int) {
        // Woven brocade lattice + double-frame antique cinnabar seal + jade tassel
        strokePaint.color = sec
        strokePaint.strokeWidth = 0.85f * dp
        val step = 42f * dp
        var x = -h
        while (x < w + h) {
            c.drawLine(x, 0f, x + h * 0.5f, h, strokePaint)
            c.drawLine(x + h * 0.5f, 0f, x, h, strokePaint)
            x += step
        }
        strokePaint.color = accent
        strokePaint.strokeWidth = 1.8f * dp
        val size = 46f * dp
        rect.set(w - size - 20f * dp, h - size - 24f * dp, w - 20f * dp, h - 24f * dp)
        c.drawRoundRect(rect, 8f * dp, 8f * dp, strokePaint)
        rect.inset(6f * dp, 6f * dp)
        strokePaint.strokeWidth = 1.1f * dp
        c.drawRoundRect(rect, 4f * dp, 4f * dp, strokePaint)
        c.drawLine(rect.left + 5f * dp, rect.centerY(), rect.right - 5f * dp, rect.centerY(), strokePaint)
        c.drawLine(rect.centerX(), rect.top + 5f * dp, rect.centerX(), rect.bottom - 5f * dp, strokePaint)
        c.drawLine(rect.centerX(), rect.bottom + 6f * dp, rect.centerX(), rect.bottom + 20f * dp, strokePaint)
    }

    private fun drawStarlightMist(c: Canvas, w: Float, h: Float, dp: Float, accent: Int, sec: Int) {
        // Dreamy crescent moon + 4-point twinkling stars + soft mist arcs
        strokePaint.color = sec
        strokePaint.strokeWidth = 1.2f * dp
        rect.set(w * 0.58f, h * 0.08f, w * 0.92f, h * 0.24f)
        c.drawArc(rect, 20f, 160f, false, strokePaint)
        rect.set(w * 0.08f, h * 0.72f, w * 0.44f, h * 0.90f)
        c.drawArc(rect, 190f, 150f, false, strokePaint)

        fillPaint.color = accent
        val pts = floatArrayOf(
            0.14f, 0.14f, 0.84f, 0.18f, 0.24f, 0.36f, 0.74f, 0.42f,
            0.16f, 0.76f, 0.86f, 0.72f, 0.48f, 0.88f, 0.62f, 0.12f
        )
        for (i in pts.indices step 2) {
            val cx = w * pts[i]
            val cy = h * pts[i + 1]
            val r = (5f + (i % 4)) * dp
            path.reset()
            path.moveTo(cx, cy - r)
            path.quadTo(cx, cy, cx + r, cy)
            path.quadTo(cx, cy, cx, cy + r)
            path.quadTo(cx, cy, cx - r, cy)
            path.quadTo(cx, cy, cx, cy - r)
            c.drawPath(path, fillPaint)
        }
    }

    private fun drawZenRipple(c: Canvas, w: Float, h: Float, dp: Float, accent: Int, sec: Int) {
        // Zen Enso brush arc + calm water ripples
        strokePaint.color = accent
        strokePaint.strokeWidth = 2.6f * dp
        val rEnso = 74f * dp
        rect.set(w * 0.5f - rEnso, h * 0.28f - rEnso, w * 0.5f + rEnso, h * 0.28f + rEnso)
        c.drawArc(rect, 35f, 295f, false, strokePaint)

        strokePaint.strokeWidth = 1.15f * dp
        val cx = w * 0.5f
        val cy = h * 0.88f
        for (i in 1..6) {
            strokePaint.color = if (i % 2 == 1) accent else sec
            c.drawCircle(cx, cy, i * 38f * dp, strokePaint)
        }
    }

    private fun drawTetBlossom(c: Canvas, w: Float, h: Float, dp: Float, accent: Int, sec: Int) {
        // Two-tier gnarled plum blossom branch + 5-petal flowers with stamens + lantern motif
        strokePaint.color = sec
        strokePaint.strokeWidth = 2f * dp
        path.reset()
        path.moveTo(w, h * 0.08f)
        path.quadTo(w * 0.80f, h * 0.15f, w * 0.64f, h * 0.11f)
        path.moveTo(w * 0.82f, h * 0.13f)
        path.quadTo(w * 0.78f, h * 0.21f, w * 0.70f, h * 0.24f)
        c.drawPath(path, strokePaint)

        fun blossom(cx: Float, cy: Float, r: Float, col: Int) {
            fillPaint.color = col
            for (k in 0 until 5) {
                val a = Math.toRadians((k * 72 - 18).toDouble())
                val px = cx + (cos(a) * r).toFloat()
                val py = cy + (sin(a) * r).toFloat()
                c.drawCircle(px, py, r * 0.62f, fillPaint)
            }
            fillPaint.color = sec
            c.drawCircle(cx, cy, r * 0.28f, fillPaint)
        }
        blossom(w * 0.64f, h * 0.11f, 8f * dp, accent)
        blossom(w * 0.86f, h * 0.13f, 6.5f * dp, accent)
        blossom(w * 0.70f, h * 0.24f, 6f * dp, accent)
        blossom(w * 0.16f, h * 0.22f, 5f * dp, sec)
        blossom(w * 0.26f, h * 0.80f, 5.5f * dp, sec)

        // Traditional corner lantern
        strokePaint.color = accent
        strokePaint.strokeWidth = 1.2f * dp
        val lx = w * 0.12f
        val ly = h * 0.12f
        c.drawLine(lx, 0f, lx, ly - 14f * dp, strokePaint)
        rect.set(lx - 11f * dp, ly - 14f * dp, lx + 11f * dp, ly + 12f * dp)
        c.drawRoundRect(rect, 9f * dp, 9f * dp, strokePaint)
        c.drawLine(lx, ly + 12f * dp, lx, ly + 24f * dp, strokePaint)
    }

    private fun drawLunarOrbit(c: Canvas, w: Float, h: Float, dp: Float, accent: Int, sec: Int) {
        // Tich Phong Dark: celestial eclipse rings + crescent + subtle star dots
        strokePaint.color = accent
        strokePaint.strokeWidth = 1.3f * dp
        val cx = w * 0.5f
        val cy = h * 0.34f
        c.drawCircle(cx, cy, 114f * dp, strokePaint)
        strokePaint.color = sec
        c.drawCircle(cx, cy, 162f * dp, strokePaint)
        c.drawCircle(cx, cy, 210f * dp, strokePaint)
        fillPaint.color = accent
        c.drawCircle(cx + 114f * dp * 0.707f, cy - 114f * dp * 0.707f, 4.2f * dp, fillPaint)
        c.drawCircle(cx - 162f * dp * 0.6f, cy + 162f * dp * 0.8f, 3f * dp, fillPaint)
    }

    private fun drawPrismSheen(c: Canvas, w: Float, h: Float, dp: Float, accent: Int) {
        val sh = if (cachedPrismShader != null && w == cachedPrismW && h == cachedPrismH && accent == cachedPrismCol) {
            cachedPrismShader
        } else {
            LinearGradient(
                0f, 0f, w, h,
                intArrayOf(accent, 0x00FFFFFF, YueTheme.withAlpha(0xFFFFFFFF.toInt(), 28), 0x00FFFFFF),
                floatArrayOf(0f, 0.35f, 0.65f, 1f),
                Shader.TileMode.CLAMP
            ).also {
                cachedPrismW = w
                cachedPrismH = h
                cachedPrismCol = accent
                cachedPrismShader = it
            }
        }
        fillPaint.shader = sh
        c.drawRect(0f, 0f, w, h, fillPaint)
        fillPaint.shader = null
    }

    override fun setAlpha(alpha: Int) {
        strokePaint.alpha = alpha
        fillPaint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        strokePaint.colorFilter = colorFilter
        fillPaint.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
