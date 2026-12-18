package vn.tp.yue.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable

/**
 * Pure Hardware-Accelerated SVG Vector Illustration & Layout Wireframe Engine (0 KB PNG bloat!):
 * - Renders live theme-aware Mini Smartphone Wireframes for all 6 Browser UI Layout presets
 * - Renders cohesive Tịch Phong × Lunar × MagicOS 11 SVG Hero Illustrations for every Settings
 *   sub-page and empty state sheet.
 */
object YueIllustrations {

    enum class HeroType {
        APPEARANCE,
        NEW_TAB,
        GESTURES,
        BROWSING,
        LANGUAGE,
        PRIVACY,
        MEDIA,
        STORAGE,
        SHIELDS,
        DNS,
        EXTENSIONS,
        PASSWORDS,
        BOOKMARKS,
        HISTORY,
        DOWNLOADS,
        SOURCE,
        READER
    }

    /**
     * Draws a crisp live-colored Mini Smartphone SVG Wireframe illustrating the exact bar/tab
     * anatomy of each of the 6 BrowserLayoutPresets.
     */
    fun layoutWireframe(
        ctx: Context,
        preset: BrowserLayoutPreset,
        palette: YueTheme.Palette,
        selected: Boolean
    ): Drawable {
        val wPx = YueTheme.dp(ctx, 64f)
        val hPx = YueTheme.dp(ctx, 92f)
        val rPhone = YueTheme.dpF(ctx, 11f)
        val rPill = YueTheme.dpF(ctx, 4f)
        val strokeW = YueTheme.dpF(ctx, if (selected) 1.8f else 1.1f)
        val pad = YueTheme.dpF(ctx, 4.5f)

        val shellBg = palette.bg
        val frameStroke = if (selected) palette.accent else palette.divider
        val barFill = if (selected) palette.accent else palette.textSecondary
        val barSoft = if (selected) palette.accentSoft else palette.pillBg
        val contentLine = YueTheme.withAlpha(palette.textSecondary, if (palette.isDark) 55 else 42)
        val accentTint = YueTheme.withAlpha(palette.accent, if (selected) 235 else 155)

        return object : Drawable() {
            private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
            private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = strokeW
            }
            private val rect = RectF()

            override fun draw(canvas: Canvas) {
                val b = bounds
                val ox = b.left + (b.width() - wPx) * 0.5f
                val oy = b.top + (b.height() - hPx) * 0.5f
                val w = wPx.toFloat()
                val h = hPx.toFloat()

                canvas.save()
                canvas.translate(ox, oy)

                // 1. Phone body shell
                rect.set(strokeW, strokeW, w - strokeW, h - strokeW)
                fillPaint.color = shellBg
                canvas.drawRoundRect(rect, rPhone, rPhone, fillPaint)
                strokePaint.color = frameStroke
                canvas.drawRoundRect(rect, rPhone, rPhone, strokePaint)

                // Subtle status notch dot
                fillPaint.color = contentLine
                canvas.drawCircle(w * 0.5f, pad + YueTheme.dpF(ctx, 2.5f), YueTheme.dpF(ctx, 1.5f), fillPaint)

                // Helper to draw subtle mock page content lines
                fun drawContentLines(topY: Float) {
                    fillPaint.color = contentLine
                    rect.set(pad * 2.2f, topY, w * 0.68f, topY + YueTheme.dpF(ctx, 3.5f))
                    canvas.drawRoundRect(rect, 3f, 3f, fillPaint)
                    rect.set(pad * 2.2f, topY + YueTheme.dpF(ctx, 7f), w - pad * 2.2f, topY + YueTheme.dpF(ctx, 10f))
                    canvas.drawRoundRect(rect, 3f, 3f, fillPaint)
                    rect.set(pad * 2.2f, topY + YueTheme.dpF(ctx, 13.5f), w * 0.80f, topY + YueTheme.dpF(ctx, 16.5f))
                    canvas.drawRoundRect(rect, 3f, 3f, fillPaint)
                }

                // Helper to draw omnibox pill bar
                fun drawBar(y: Float, barH: Float, floating: Boolean, showShield: Boolean = false, fullWidthPill: Boolean = false) {
                    val inset = if (floating) pad * 2.0f else pad * 1.15f
                    rect.set(inset, y, w - inset, y + barH)
                    fillPaint.color = if (floating) barFill else barSoft
                    canvas.drawRoundRect(rect, if (floating) barH * 0.5f else rPill, if (floating) barH * 0.5f else rPill, fillPaint)
                    if (!floating) {
                        // Inner address pill
                        fillPaint.color = accentTint
                        val pillInset = inset + YueTheme.dpF(ctx, if (fullWidthPill) 3f else 7f)
                        rect.set(pillInset, y + YueTheme.dpF(ctx, 2.5f), w - pillInset, y + barH - YueTheme.dpF(ctx, 2.5f))
                        canvas.drawRoundRect(rect, barH * 0.4f, barH * 0.4f, fillPaint)
                    }
                    if (showShield) {
                        fillPaint.color = if (selected) YueTheme.contrastOn(palette.accent) else palette.accent
                        canvas.drawCircle(inset + YueTheme.dpF(ctx, if (fullWidthPill) 7f else 11f), y + barH * 0.5f, YueTheme.dpF(ctx, 1.8f), fillPaint)
                    }
                }

                val barH = YueTheme.dpF(ctx, 11f)
                val topY = pad + YueTheme.dpF(ctx, 7f)
                val botY = h - pad - barH - YueTheme.dpF(ctx, 2.5f)

                when (preset) {
                    BrowserLayoutPreset.VIA_CLASSIC -> {
                        drawContentLines(topY + YueTheme.dpF(ctx, 12f))
                        drawBar(botY, barH, floating = false)
                    }
                    BrowserLayoutPreset.CHROME_MODERN -> {
                        drawBar(topY, barH, floating = false)
                        drawContentLines(topY + barH + YueTheme.dpF(ctx, 12f))
                    }
                    BrowserLayoutPreset.BRAVE_COMPACT -> {
                        drawBar(topY, barH, floating = false, showShield = true, fullWidthPill = true)
                        drawContentLines(topY + barH + YueTheme.dpF(ctx, 10f))
                        // 5-icon bottom nav strip
                        fillPaint.color = barSoft
                        rect.set(pad * 1.15f, botY + YueTheme.dpF(ctx, 2f), w - pad * 1.15f, botY + barH)
                        canvas.drawRoundRect(rect, rPill, rPill, fillPaint)
                        fillPaint.color = accentTint
                        val dotY = botY + YueTheme.dpF(ctx, 6.5f)
                        for (k in 0..4) {
                            val dotX = pad * 2.3f + k * ((w - pad * 4.6f) / 4f)
                            canvas.drawCircle(dotX, dotY, YueTheme.dpF(ctx, 1.4f), fillPaint)
                        }
                    }
                    BrowserLayoutPreset.FIREFOX_CLEAN -> {
                        // Two-row bottom cluster: Omnibox above + 5-button nav below, clean top!
                        drawContentLines(topY + YueTheme.dpF(ctx, 10f))
                        val navH = YueTheme.dpF(ctx, 8.5f)
                        val navY = h - pad - navH - YueTheme.dpF(ctx, 2f)
                        val addrY = navY - barH - YueTheme.dpF(ctx, 2.5f)
                        drawBar(addrY, barH, floating = false, fullWidthPill = true)
                        fillPaint.color = barSoft
                        rect.set(pad * 1.15f, navY, w - pad * 1.15f, navY + navH)
                        canvas.drawRoundRect(rect, rPill, rPill, fillPaint)
                        fillPaint.color = accentTint
                        val dotY = navY + navH * 0.5f
                        for (k in 0..4) {
                            val dotX = pad * 2.3f + k * ((w - pad * 4.6f) / 4f)
                            canvas.drawCircle(dotX, dotY, YueTheme.dpF(ctx, 1.35f), fillPaint)
                        }
                    }
                    BrowserLayoutPreset.VIVALDI_TABS -> {
                        // Top horizontal tab chips strip
                        val chipY = topY
                        val chipH = YueTheme.dpF(ctx, 6.5f)
                        fillPaint.color = accentTint
                        rect.set(pad * 1.3f, chipY, w * 0.48f, chipY + chipH)
                        canvas.drawRoundRect(rect, 4f, 4f, fillPaint)
                        fillPaint.color = barSoft
                        rect.set(w * 0.52f, chipY, w - pad * 1.3f, chipY + chipH)
                        canvas.drawRoundRect(rect, 4f, 4f, fillPaint)
                        drawBar(chipY + chipH + YueTheme.dpF(ctx, 2.5f), barH, floating = false)
                        drawContentLines(chipY + chipH + barH + YueTheme.dpF(ctx, 10f))
                    }
                    BrowserLayoutPreset.TICH_PHONG_ZEN -> {
                        drawContentLines(topY + YueTheme.dpF(ctx, 14f))
                        // Floating rounded dock capsule
                        drawBar(botY - YueTheme.dpF(ctx, 2f), barH - YueTheme.dpF(ctx, 1f), floating = true)
                    }
                }

                canvas.restore()
            }

            override fun setAlpha(alpha: Int) {}
            override fun setColorFilter(cf: ColorFilter?) {}
            override fun getIntrinsicWidth(): Int = wPx
            override fun getIntrinsicHeight(): Int = hPx
            @Deprecated("Deprecated in Java")
            override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
        }
    }

    /**
     * Draws a crisp live-colored Mini Smartphone SVG Wireframe illustrating the 4 Tab Switcher modes:
     * 0 = 2-column grid, 1 = vertical cards, 2 = horizontal deck, 3 = compact list.
     */
    fun tabViewWireframe(
        ctx: Context,
        mode: Int,
        palette: YueTheme.Palette,
        selected: Boolean
    ): Drawable {
        val wPx = YueTheme.dp(ctx, 64f)
        val hPx = YueTheme.dp(ctx, 92f)
        val rPhone = YueTheme.dpF(ctx, 11f)
        val strokeW = YueTheme.dpF(ctx, if (selected) 1.8f else 1.1f)
        val pad = YueTheme.dpF(ctx, 4.5f)

        val shellBg = palette.bg
        val frameStroke = if (selected) palette.accent else palette.divider
        val cardFill = palette.surface
        val headerAccent = YueTheme.withAlpha(palette.accent, if (selected) 235 else 155)
        val softFill = if (selected) palette.accentSoft else palette.pillBg
        val lineCol = YueTheme.withAlpha(palette.textSecondary, if (palette.isDark) 70 else 55)

        return object : Drawable() {
            private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
            private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = strokeW
            }
            private val rect = RectF()

            override fun draw(canvas: Canvas) {
                val b = bounds
                val ox = b.left + (b.width() - wPx) * 0.5f
                val oy = b.top + (b.height() - hPx) * 0.5f
                val w = wPx.toFloat()
                val h = hPx.toFloat()
                canvas.save()
                canvas.translate(ox, oy)

                rect.set(strokeW, strokeW, w - strokeW, h - strokeW)
                fillPaint.color = shellBg
                canvas.drawRoundRect(rect, rPhone, rPhone, fillPaint)
                strokePaint.color = frameStroke
                canvas.drawRoundRect(rect, rPhone, rPhone, strokePaint)

                // Segmented Normal/Incognito pill at top
                val topY = pad + YueTheme.dpF(ctx, 4f)
                val segH = YueTheme.dpF(ctx, 6.5f)
                fillPaint.color = softFill
                rect.set(pad * 1.6f, topY, w - pad * 1.6f, topY + segH)
                canvas.drawRoundRect(rect, segH * 0.5f, segH * 0.5f, fillPaint)

                val bodyTop = topY + segH + YueTheme.dpF(ctx, 4f)
                val dockH = YueTheme.dpF(ctx, 7.5f)
                val dockY = h - pad - dockH - YueTheme.dpF(ctx, 2.5f)
                val bodyBot = dockY - YueTheme.dpF(ctx, 4f)
                val innerL = pad * 1.5f
                val innerR = w - pad * 1.5f
                val rCard = YueTheme.dpF(ctx, 4f)

                when (mode) {
                    1 -> { // Vertical stack cards
                        val cardH = (bodyBot - bodyTop - YueTheme.dpF(ctx, 4f)) * 0.52f
                        for (idx in 0..1) {
                            val cy = bodyTop + idx * (cardH + YueTheme.dpF(ctx, 4f))
                            rect.set(innerL, cy, innerR, cy + cardH)
                            fillPaint.color = cardFill
                            canvas.drawRoundRect(rect, rCard, rCard, fillPaint)
                            fillPaint.color = if (idx == 0) headerAccent else softFill
                            rect.set(innerL, cy, innerR, cy + YueTheme.dpF(ctx, 5.5f))
                            canvas.drawRoundRect(rect, rCard, rCard, fillPaint)
                        }
                    }
                    2 -> { // Horizontal deck
                        val midW = (innerR - innerL) * 0.64f
                        val cx = (innerL + innerR) * 0.5f
                        val sideW = YueTheme.dpF(ctx, 6f)
                        val sidePadY = YueTheme.dpF(ctx, 5f)
                        fillPaint.color = softFill
                        rect.set(innerL, bodyTop + sidePadY, innerL + sideW, bodyBot - sidePadY)
                        canvas.drawRoundRect(rect, rCard * 0.8f, rCard * 0.8f, fillPaint)
                        rect.set(innerR - sideW, bodyTop + sidePadY, innerR, bodyBot - sidePadY)
                        canvas.drawRoundRect(rect, rCard * 0.8f, rCard * 0.8f, fillPaint)

                        rect.set(cx - midW * 0.5f, bodyTop + YueTheme.dpF(ctx, 1f), cx + midW * 0.5f, bodyBot - YueTheme.dpF(ctx, 1f))
                        fillPaint.color = cardFill
                        canvas.drawRoundRect(rect, rCard, rCard, fillPaint)
                        fillPaint.color = headerAccent
                        rect.set(cx - midW * 0.5f, bodyTop + YueTheme.dpF(ctx, 1f), cx + midW * 0.5f, bodyTop + YueTheme.dpF(ctx, 7f))
                        canvas.drawRoundRect(rect, rCard, rCard, fillPaint)
                    }
                    3 -> { // Compact list
                        val rowH = YueTheme.dpF(ctx, 10f)
                        val gap = YueTheme.dpF(ctx, 3f)
                        for (idx in 0..3) {
                            val ry = bodyTop + idx * (rowH + gap)
                            if (ry + rowH > bodyBot) break
                            rect.set(innerL, ry, innerR, ry + rowH)
                            fillPaint.color = if (idx == 0) softFill else cardFill
                            canvas.drawRoundRect(rect, rCard * 0.8f, rCard * 0.8f, fillPaint)
                            fillPaint.color = if (idx == 0) headerAccent else lineCol
                            rect.set(innerL + YueTheme.dpF(ctx, 3f), ry + YueTheme.dpF(ctx, 2.5f), innerL + YueTheme.dpF(ctx, 8f), ry + rowH - YueTheme.dpF(ctx, 2.5f))
                            canvas.drawRoundRect(rect, 2f, 2f, fillPaint)
                            rect.set(innerL + YueTheme.dpF(ctx, 11f), ry + YueTheme.dpF(ctx, 3.8f), innerR - YueTheme.dpF(ctx, 5f), ry + rowH - YueTheme.dpF(ctx, 3.8f))
                            canvas.drawRoundRect(rect, 2f, 2f, fillPaint)
                        }
                    }
                    else -> { // 0: 2-column grid
                        val gap = YueTheme.dpF(ctx, 3.5f)
                        val colW = (innerR - innerL - gap) * 0.5f
                        val rowH = (bodyBot - bodyTop - gap) * 0.5f
                        for (r in 0..1) {
                            for (c in 0..1) {
                                val lx = innerL + c * (colW + gap)
                                val ty = bodyTop + r * (rowH + gap)
                                rect.set(lx, ty, lx + colW, ty + rowH)
                                fillPaint.color = cardFill
                                canvas.drawRoundRect(rect, rCard, rCard, fillPaint)
                                fillPaint.color = if (r == 0 && c == 0) headerAccent else softFill
                                rect.set(lx, ty, lx + colW, ty + YueTheme.dpF(ctx, 5f))
                                canvas.drawRoundRect(rect, rCard, rCard, fillPaint)
                            }
                        }
                    }
                }

                // Bottom floating dock
                fillPaint.color = headerAccent
                rect.set(pad * 2.2f, dockY, w - pad * 2.2f, dockY + dockH)
                canvas.drawRoundRect(rect, dockH * 0.5f, dockH * 0.5f, fillPaint)

                canvas.restore()
            }

            override fun setAlpha(alpha: Int) {}
            override fun setColorFilter(cf: ColorFilter?) {}
            override fun getIntrinsicWidth(): Int = wPx
            override fun getIntrinsicHeight(): Int = hPx
            @Deprecated("Deprecated in Java")
            override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
        }
    }

    /**
     * Draws a crisp MagicOS 11 × Tịch Phong Lunar SVG Hero Illustration banner for Settings sub-pages
     * and empty states (0 KB raster assets, adapts instantly to all 6 themes & 5 Cổ Phong accents).
     */
    fun heroIllustration(ctx: Context, type: HeroType, palette: YueTheme.Palette): Drawable {
        val hPx = YueTheme.dp(ctx, 96f)
        val iconSize = YueTheme.dp(ctx, 30f)
        val accent = palette.accent
        val softFill = palette.accentSoft
        val subtleRing = YueTheme.withAlpha(accent, if (palette.isDark) 52 else 36)
        val glowCenter = YueTheme.withAlpha(accent, if (palette.isDark) 44 else 30)
        val cardSurface = YueTheme.settingsCard(palette)

        val mainIconPath = when (type) {
            HeroType.APPEARANCE -> YueIcons.LAYOUT
            HeroType.GESTURES -> YueIcons.GESTURE
            HeroType.NEW_TAB -> YueIcons.HOME
            HeroType.BROWSING -> YueIcons.SEARCH
            HeroType.LANGUAGE -> YueIcons.LANGUAGE
            HeroType.PRIVACY -> YueIcons.SHIELD
            HeroType.MEDIA -> YueIcons.HEADPHONES
            HeroType.STORAGE -> YueIcons.STORAGE
            HeroType.SHIELDS -> YueIcons.SHIELD
            HeroType.DNS -> YueIcons.DNS
            HeroType.EXTENSIONS -> YueIcons.CODE_SCRIPT
            HeroType.PASSWORDS -> YueIcons.KEY
            HeroType.BOOKMARKS -> YueIcons.BOOKMARK
            HeroType.HISTORY -> YueIcons.HISTORY
            HeroType.DOWNLOADS -> YueIcons.DOWNLOAD
            HeroType.SOURCE -> YueIcons.CODE
            HeroType.READER -> YueIcons.BOOK_OPEN
        }
        val sideLeftPath = when (type) {
            HeroType.APPEARANCE -> YueIcons.IMAGE
            HeroType.GESTURES -> YueIcons.YUE_WIND
            HeroType.NEW_TAB -> YueIcons.IMAGE
            HeroType.BROWSING -> YueIcons.DESKTOP
            HeroType.LANGUAGE -> YueIcons.CODE
            HeroType.PRIVACY -> YueIcons.LOCK
            HeroType.MEDIA -> YueIcons.PIP
            HeroType.STORAGE -> YueIcons.DOWNLOAD
            HeroType.SHIELDS -> YueIcons.CODE
            HeroType.DNS -> YueIcons.SHIELD
            HeroType.EXTENSIONS -> YueIcons.TERMINAL
            HeroType.PASSWORDS -> YueIcons.LOCK
            HeroType.BOOKMARKS -> YueIcons.BOOK_OPEN
            HeroType.HISTORY -> YueIcons.CLOCK
            HeroType.DOWNLOADS -> YueIcons.STORAGE
            HeroType.SOURCE -> YueIcons.TERMINAL
            HeroType.READER -> YueIcons.TEXT_SIZE
        }
        val sideRightPath = when (type) {
            HeroType.APPEARANCE -> YueIcons.SETTINGS
            HeroType.GESTURES -> YueIcons.FORWARD
            HeroType.NEW_TAB -> YueIcons.BOOKMARK
            HeroType.BROWSING -> YueIcons.EXTERNAL
            HeroType.LANGUAGE -> YueIcons.CHECK
            HeroType.PRIVACY -> YueIcons.DNS
            HeroType.MEDIA -> YueIcons.VIDEO
            HeroType.STORAGE -> YueIcons.TRASH
            HeroType.SHIELDS -> YueIcons.LOCK
            HeroType.DNS -> YueIcons.LOCK
            HeroType.EXTENSIONS -> YueIcons.SLIDERS
            HeroType.PASSWORDS -> YueIcons.SHIELD
            HeroType.BOOKMARKS -> YueIcons.EXPORT
            HeroType.HISTORY -> YueIcons.SEARCH
            HeroType.DOWNLOADS -> YueIcons.VIDEO
            HeroType.SOURCE -> YueIcons.SEARCH
            HeroType.READER -> YueIcons.LANGUAGE
        }

        val mainDrawable = YueIcons.stroke(ctx, mainIconPath, accent, 28f, 1.85f)
        val leftDrawable = YueIcons.stroke(ctx, sideLeftPath, palette.textSecondary, 16f, 1.55f)
        val rightDrawable = YueIcons.stroke(ctx, sideRightPath, palette.textSecondary, 16f, 1.55f)
        val moonPath = SvgPathParser.parseToPath(YueIcons.YUE_MOON, YueTheme.dpF(ctx, 18f) / 24f)

        return object : Drawable() {
            private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
            private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = YueTheme.dpF(ctx, 1f)
            }
            private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
            private val rect = RectF()
            private var cachedW = -1

            override fun draw(canvas: Canvas) {
                val b = bounds
                val w = b.width().toFloat()
                val h = b.height().toFloat()
                if (w <= 0f || h <= 0f) return
                val cx = b.left + w * 0.5f
                val cy = b.top + h * 0.5f

                // Soft radial lunar mist
                if (cachedW != b.width()) {
                    cachedW = b.width()
                    glowPaint.shader = RadialGradient(
                        cx, cy, h * 0.95f,
                        intArrayOf(glowCenter, Color.TRANSPARENT),
                        floatArrayOf(0f, 1f),
                        Shader.TileMode.CLAMP
                    )
                }
                canvas.drawCircle(cx, cy, h * 0.95f, glowPaint)

                // Concentric lunar orbital rings
                strokePaint.color = subtleRing
                canvas.drawCircle(cx, cy, YueTheme.dpF(ctx, 34f), strokePaint)
                canvas.drawCircle(cx, cy, YueTheme.dpF(ctx, 54f), strokePaint)

                // Tiny floating lunar accent dots along orbit
                fillPaint.color = YueTheme.withAlpha(accent, 140)
                canvas.drawCircle(cx - YueTheme.dpF(ctx, 46f), cy - YueTheme.dpF(ctx, 20f), YueTheme.dpF(ctx, 2.5f), fillPaint)
                canvas.drawCircle(cx + YueTheme.dpF(ctx, 49f), cy + YueTheme.dpF(ctx, 16f), YueTheme.dpF(ctx, 2f), fillPaint)

                // Delicate crescent moon watermark at upper-right orbit
                canvas.save()
                canvas.translate(cx + YueTheme.dpF(ctx, 40f), cy - YueTheme.dpF(ctx, 34f))
                fillPaint.color = YueTheme.withAlpha(accent, if (palette.isDark) 70 else 55)
                canvas.drawPath(moonPath, fillPaint)
                canvas.restore()

                // Left & right satellite squircle badges
                val satHalf = YueTheme.dpF(ctx, 17f)
                val satOffset = YueTheme.dpF(ctx, 72f)
                val satRadius = YueTheme.dpF(ctx, 11f)
                for (dir in intArrayOf(-1, 1)) {
                    val sx = cx + dir * satOffset
                    val sy = cy + dir * YueTheme.dpF(ctx, 5f)
                    rect.set(sx - satHalf, sy - satHalf, sx + satHalf, sy + satHalf)
                    fillPaint.color = cardSurface
                    canvas.drawRoundRect(rect, satRadius, satRadius, fillPaint)
                    strokePaint.color = palette.divider
                    canvas.drawRoundRect(rect, satRadius, satRadius, strokePaint)
                    val d = if (dir < 0) leftDrawable else rightDrawable
                    val half = d.intrinsicWidth / 2
                    d.setBounds((sx - half).toInt(), (sy - half).toInt(), (sx + half).toInt(), (sy + half).toInt())
                    d.draw(canvas)
                }

                // Center hero squircle medallion
                val medHalf = YueTheme.dpF(ctx, 28f)
                val medRadius = YueTheme.dpF(ctx, 18f)
                rect.set(cx - medHalf, cy - medHalf, cx + medHalf, cy + medHalf)
                fillPaint.color = softFill
                canvas.drawRoundRect(rect, medRadius, medRadius, fillPaint)
                strokePaint.color = YueTheme.withAlpha(accent, if (palette.isDark) 110 else 75)
                canvas.drawRoundRect(rect, medRadius, medRadius, strokePaint)

                val mHalf = iconSize / 2
                mainDrawable.setBounds((cx - mHalf).toInt(), (cy - mHalf).toInt(), (cx + mHalf).toInt(), (cy + mHalf).toInt())
                mainDrawable.draw(canvas)
            }

            override fun setAlpha(alpha: Int) {}
            override fun setColorFilter(cf: ColorFilter?) {}
            override fun getIntrinsicHeight(): Int = hPx
            @Deprecated("Deprecated in Java")
            override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
        }
    }

    /**
     * Subtle atmospheric backdrop tint for A Yue's Smart Brief Weather Card,
     * preserving high contrast on Light, Dark, AMOLED, and custom .yth skins.
     */
    fun weatherCardBackground(
        ctx: Context,
        wmoCode: Int,
        isNight: Boolean,
        palette: YueTheme.Palette,
        radiusDp: Float
    ): Drawable {
        val moodTint = when {
            wmoCode in 95..99 -> 0xFF7B61FF.toInt() // Lightning indigo
            wmoCode in 51..67 || wmoCode in 80..82 -> 0xFF3B9EFF.toInt() // Rain azure
            wmoCode in 71..86 -> 0xFF7FD4FF.toInt() // Snow frost
            isNight -> 0xFF4D77C9.toInt() // Night lunar blue
            wmoCode == 0 || wmoCode == 1 -> 0xFFFFB23F.toInt() // Clear sun warm amber
            else -> palette.accent
        }
        val base = palette.pillBg
        val startTint = YueTheme.withAlpha(moodTint, if (palette.isDark) 42 else 28)
        val endTint = YueTheme.withAlpha(base, if (palette.isDark) 235 else 245)
        val gd = android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
            intArrayOf(blendOver(base, startTint), endTint)
        ).apply {
            cornerRadius = YueTheme.dpF(ctx, radiusDp)
            setStroke(
                YueTheme.dp(ctx, 1f).coerceAtLeast(1),
                YueTheme.withAlpha(moodTint, if (palette.isDark) 88 else 58)
            )
        }
        val mask = YueTheme.rounded(Color.WHITE, radiusDp, ctx)
        val rippleColor = android.content.res.ColorStateList.valueOf(if (palette.isDark) 0x22FFFFFF else 0x16000000)
        return android.graphics.drawable.RippleDrawable(rippleColor, gd, mask)
    }

    /** Subtle frosted-tint gradient card with hairline border, optionally wrapped in ripple. */
    fun tintedCardBackground(
        ctx: Context,
        tintColor: Int,
        palette: YueTheme.Palette,
        radiusDp: Float = 18f,
        ripple: Boolean = true
    ): Drawable {
        val base = palette.pillBg
        val startTint = YueTheme.withAlpha(tintColor, if (palette.isDark) 40 else 24)
        val endTint = YueTheme.withAlpha(base, if (palette.isDark) 240 else 248)
        val gd = android.graphics.drawable.GradientDrawable(
            android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
            intArrayOf(blendOver(base, startTint), endTint)
        ).apply {
            cornerRadius = YueTheme.dpF(ctx, radiusDp)
            setStroke(
                YueTheme.dp(ctx, 1f).coerceAtLeast(1),
                YueTheme.withAlpha(tintColor, if (palette.isDark) 82 else 54)
            )
        }
        if (!ripple) return gd
        val mask = YueTheme.rounded(Color.WHITE, radiusDp, ctx)
        val rippleColor = android.content.res.ColorStateList.valueOf(if (palette.isDark) 0x22FFFFFF else 0x14000000)
        return android.graphics.drawable.RippleDrawable(rippleColor, gd, mask)
    }

    /**
     * Pure hardware-accelerated vector weather illustration (sun, lunar crescent + stars,
     * layered clouds, mist, rain streaks, snow, and thunderstorm bolt — 0 KB bitmap bloat).
     */
    fun weatherIcon(
        ctx: Context,
        wmoCode: Int,
        isNight: Boolean,
        palette: YueTheme.Palette,
        sizeDp: Float = 46f
    ): Drawable {
        val px = YueTheme.dp(ctx, sizeDp).coerceAtLeast(36)
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        val cloudTop = if (palette.isDark) 0xFFF2F6FC.toInt() else 0xFFFFFFFF.toInt()
        val cloudBot = if (palette.isDark) 0xFFC5D2E6.toInt() else 0xFFDCE6F4.toInt()
        val darkCloudTop = if (palette.isDark) 0xFF9EB0CC.toInt() else 0xFFBAC8DF.toInt()
        val darkCloudBot = if (palette.isDark) 0xFF6B7E9D.toInt() else 0xFF8EA1BE.toInt()
        val rect = RectF()
        val boltPath = android.graphics.Path()
        val moonPath = android.graphics.Path()

        fun drawSun(canvas: Canvas, cx: Float, cy: Float, r: Float) {
            fillPaint.shader = RadialGradient(
                cx, cy, r * 2.15f,
                intArrayOf(0x66FFB830, 0x00FFB830),
                floatArrayOf(0.15f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, r * 2.15f, fillPaint)
            fillPaint.shader = android.graphics.LinearGradient(
                cx - r, cy - r, cx + r, cy + r,
                0xFFFFD84D.toInt(), 0xFFFF9500.toInt(),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, r, fillPaint)
            fillPaint.shader = null

            strokePaint.color = 0xFFFFC13B.toInt()
            strokePaint.strokeWidth = r * 0.22f
            for (i in 0 until 8) {
                val ang = i * (Math.PI / 4.0)
                val cosA = kotlin.math.cos(ang).toFloat()
                val sinA = kotlin.math.sin(ang).toFloat()
                canvas.drawLine(
                    cx + cosA * (r * 1.28f),
                    cy + sinA * (r * 1.28f),
                    cx + cosA * (r * 1.62f),
                    cy + sinA * (r * 1.62f),
                    strokePaint
                )
            }
        }

        fun drawMoon(canvas: Canvas, cx: Float, cy: Float, r: Float) {
            fillPaint.shader = RadialGradient(
                cx, cy, r * 2.2f,
                intArrayOf(0x557EA8FF, 0x007EA8FF),
                floatArrayOf(0.15f, 1f),
                Shader.TileMode.CLAMP
            )
            canvas.drawCircle(cx, cy, r * 2.2f, fillPaint)
            fillPaint.shader = null

            val outer = SvgPathParser.parseToPath("M13.2 3.4A8.2 8.2 0 1 0 19.6 17.1A6.6 6.6 0 1 1 13.2 3.4Z", (r * 2.4f) / 24f)
            moonPath.set(outer)
            canvas.save()
            canvas.translate(cx - r * 1.15f, cy - r * 1.18f)
            fillPaint.shader = android.graphics.LinearGradient(
                0f, 0f, r * 2.2f, r * 2.2f,
                0xFFFFF3C4.toInt(), 0xFF9AC5FF.toInt(),
                Shader.TileMode.CLAMP
            )
            canvas.drawPath(moonPath, fillPaint)
            fillPaint.shader = null
            canvas.restore()

            fillPaint.color = 0xFFFFE799.toInt()
            canvas.drawCircle(cx + r * 0.95f, cy - r * 0.65f, r * 0.14f, fillPaint)
            canvas.drawCircle(cx + r * 0.55f, cy + r * 0.72f, r * 0.10f, fillPaint)
        }

        fun drawCloud(canvas: Canvas, cx: Float, cy: Float, w: Float, top: Int, bot: Int) {
            val h = w * 0.58f
            val baseY = cy + h * 0.34f
            fillPaint.shader = android.graphics.LinearGradient(
                cx, cy - h * 0.48f, cx, baseY,
                top, bot,
                Shader.TileMode.CLAMP
            )
            val rLeft = w * 0.22f
            val rMid = w * 0.27f
            val rRight = w * 0.19f
            canvas.drawCircle(cx - w * 0.20f, baseY - rLeft * 0.95f, rLeft, fillPaint)
            canvas.drawCircle(cx + w * 0.02f, baseY - rMid * 1.15f, rMid, fillPaint)
            canvas.drawCircle(cx + w * 0.26f, baseY - rRight * 0.92f, rRight, fillPaint)
            rect.set(cx - w * 0.43f, baseY - h * 0.42f, cx + w * 0.45f, baseY)
            canvas.drawRoundRect(rect, h * 0.22f, h * 0.22f, fillPaint)
            fillPaint.shader = null
        }

        fun drawRain(canvas: Canvas, cx: Float, yStart: Float, count: Int, spanW: Float, dropLen: Float) {
            strokePaint.color = 0xFF4FB6FF.toInt()
            strokePaint.strokeWidth = px * 0.055f
            val step = spanW / (count + 1)
            for (i in 1..count) {
                val x = cx - spanW * 0.5f + step * i
                canvas.drawLine(x, yStart, x - dropLen * 0.38f, yStart + dropLen, strokePaint)
            }
        }

        return object : Drawable() {
            override fun draw(canvas: Canvas) {
                val b = bounds
                val ox = b.left + (b.width() - px) * 0.5f
                val oy = b.top + (b.height() - px) * 0.5f
                val s = px.toFloat()
                canvas.save()
                canvas.translate(ox, oy)
                when (wmoCode) {
                    0 -> {
                        if (isNight) drawMoon(canvas, s * 0.50f, s * 0.50f, s * 0.27f)
                        else drawSun(canvas, s * 0.50f, s * 0.50f, s * 0.24f)
                    }
                    1, 2, -1 -> {
                        if (isNight) drawMoon(canvas, s * 0.65f, s * 0.34f, s * 0.19f)
                        else drawSun(canvas, s * 0.66f, s * 0.33f, s * 0.17f)
                        drawCloud(canvas, s * 0.45f, s * 0.57f, s * 0.64f, cloudTop, cloudBot)
                    }
                    3 -> {
                        drawCloud(canvas, s * 0.58f, s * 0.41f, s * 0.54f, darkCloudTop, darkCloudBot)
                        drawCloud(canvas, s * 0.44f, s * 0.58f, s * 0.66f, cloudTop, cloudBot)
                    }
                    45, 48 -> {
                        drawCloud(canvas, s * 0.50f, s * 0.42f, s * 0.62f, cloudTop, cloudBot)
                        strokePaint.color = YueTheme.withAlpha(darkCloudBot, 215)
                        strokePaint.strokeWidth = s * 0.06f
                        canvas.drawLine(s * 0.20f, s * 0.69f, s * 0.80f, s * 0.69f, strokePaint)
                        canvas.drawLine(s * 0.27f, s * 0.82f, s * 0.73f, s * 0.82f, strokePaint)
                    }
                    51, 53, 55, 56, 57, 61, 63, 65, 66, 67, 80, 81, 82 -> {
                        drawCloud(canvas, s * 0.50f, s * 0.41f, s * 0.66f, darkCloudTop, darkCloudBot)
                        val heavy = wmoCode in setOf(65, 66, 67, 82)
                        drawRain(canvas, s * 0.50f, s * 0.65f, if (heavy) 4 else 3, s * 0.52f, s * 0.18f)
                    }
                    71, 73, 75, 77, 85, 86 -> {
                        drawCloud(canvas, s * 0.50f, s * 0.41f, s * 0.66f, cloudTop, cloudBot)
                        fillPaint.color = 0xFF9BE1FF.toInt()
                        val rSnow = s * 0.042f
                        canvas.drawCircle(s * 0.34f, s * 0.72f, rSnow, fillPaint)
                        canvas.drawCircle(s * 0.50f, s * 0.79f, rSnow, fillPaint)
                        canvas.drawCircle(s * 0.66f, s * 0.72f, rSnow, fillPaint)
                    }
                    95, 96, 99 -> {
                        drawCloud(canvas, s * 0.50f, s * 0.38f, s * 0.66f, darkCloudTop, darkCloudBot)
                        drawRain(canvas, s * 0.36f, s * 0.64f, 2, s * 0.28f, s * 0.16f)
                        boltPath.reset()
                        boltPath.moveTo(s * 0.55f, s * 0.55f)
                        boltPath.lineTo(s * 0.44f, s * 0.73f)
                        boltPath.lineTo(s * 0.54f, s * 0.73f)
                        boltPath.lineTo(s * 0.46f, s * 0.90f)
                        boltPath.lineTo(s * 0.65f, s * 0.68f)
                        boltPath.lineTo(s * 0.54f, s * 0.68f)
                        boltPath.close()
                        fillPaint.color = 0xFFFFC933.toInt()
                        canvas.drawPath(boltPath, fillPaint)
                    }
                    else -> {
                        if (isNight) drawMoon(canvas, s * 0.64f, s * 0.34f, s * 0.18f)
                        else drawSun(canvas, s * 0.65f, s * 0.33f, s * 0.17f)
                        drawCloud(canvas, s * 0.46f, s * 0.57f, s * 0.62f, cloudTop, cloudBot)
                    }
                }
                canvas.restore()
            }

            override fun setAlpha(alpha: Int) {}
            override fun setColorFilter(cf: ColorFilter?) {}
            override fun getIntrinsicWidth(): Int = px
            override fun getIntrinsicHeight(): Int = px
            @Deprecated("Deprecated in Java")
            override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
        }
    }

    private fun blendOver(base: Int, overlay: Int): Int {
        val a = Color.alpha(overlay) / 255f
        val inv = 1f - a
        val r = (Color.red(base) * inv + Color.red(overlay) * a).toInt().coerceIn(0, 255)
        val g = (Color.green(base) * inv + Color.green(overlay) * a).toInt().coerceIn(0, 255)
        val b = (Color.blue(base) * inv + Color.blue(overlay) * a).toInt().coerceIn(0, 255)
        return Color.rgb(r, g, b)
    }
}
