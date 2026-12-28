package vn.tp.yue.media

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import vn.tp.yue.ui.YueIcons
import vn.tp.yue.ui.YueMotion
import vn.tp.yue.ui.YueTheme

/**
 * Minimalist edge gesture gauges matching IINA / NextPlayer / Yue aesthetics:
 * - Vertical frosted glass pill on left edge (brightness) or right edge (volume)
 * - Never covers the actor's face in the center of the frame
 * - Compact top-center capsule for hold-to-2x speed
 */
class YuePlayerEdgeHud(private val context: Context) : FrameLayout(context) {

    private var accentColor = 0xFF7BD1D8.toInt()
    private var pillBg = 0xCC101319.toInt()
    private var pillRim = 0x447BD1D8.toInt()

    private val gaugeIcon = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER
    }
    private val barTrack = FrameLayout(context).apply {
        background = YueTheme.rounded(0x38FFFFFF, 3f, context)
    }
    private val barFill = View(context).apply {
        background = YueTheme.rounded(accentColor, 3f, context)
    }
    private val pctTv = YueTheme.text(context, "50%", 10.5f, Color.WHITE, medium = true).apply {
        gravity = Gravity.CENTER
        maxLines = 1
        isSingleLine = true
        minWidth = YueTheme.dp(context, 34f)
    }
    private val gaugePill = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        val hp = YueTheme.dp(context, 8f)
        val vp = YueTheme.dp(context, 12f)
        setPadding(hp, vp, hp, vp)
        visibility = GONE
        alpha = 0f
    }

    private val holdPill = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(YueTheme.dp(context, 12f), YueTheme.dp(context, 6f), YueTheme.dp(context, 14f), YueTheme.dp(context, 6f))
        visibility = GONE
        alpha = 0f
    }
    private val holdIcon = ImageView(context).apply {
        scaleType = ImageView.ScaleType.CENTER
    }
    private val holdTv = YueTheme.text(context, "2.0x", 12.5f, Color.WHITE, medium = true)

    private val hideGaugeRunnable = Runnable {
        gaugePill.animate().cancel()
        gaugePill.animate().alpha(0f).setDuration(180L).setInterpolator(YueMotion.ACCELERATE)
            .withEndAction { gaugePill.visibility = GONE }.start()
    }

    private val trackH = YueTheme.dp(context, 112f)

    init {
        isClickable = false
        isFocusable = false
        barTrack.addView(barFill, LayoutParams(YueTheme.dp(context, 5f), 0, Gravity.BOTTOM))
        gaugePill.addView(gaugeIcon, LinearLayout.LayoutParams(YueTheme.dp(context, 22f), YueTheme.dp(context, 22f)).apply {
            bottomMargin = YueTheme.dp(context, 8f)
        })
        gaugePill.addView(barTrack, LinearLayout.LayoutParams(YueTheme.dp(context, 5f), trackH).apply {
            bottomMargin = YueTheme.dp(context, 8f)
        })
        gaugePill.addView(pctTv)
        addView(gaugePill, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER_VERTICAL or Gravity.START))

        holdPill.addView(holdIcon, LinearLayout.LayoutParams(YueTheme.dp(context, 18f), YueTheme.dp(context, 18f)).apply {
            marginEnd = YueTheme.dp(context, 6f)
        })
        holdPill.addView(holdTv)
        addView(holdPill, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
            topMargin = YueTheme.dp(context, 16f)
        })
    }

    fun applyPalette(palette: YueTheme.Palette) {
        accentColor = YuePlayerPalette.accentOnDark(palette.accent)
        pillBg = YuePlayerPalette.obsidianGlass(palette, 224)
        pillRim = YueTheme.withAlpha(accentColor, 88)
        gaugePill.background = YueTheme.rounded(pillBg, 22f, context, pillRim, 0.9f)
        holdPill.background = YueTheme.rounded(pillBg, 18f, context, pillRim, 1.0f)
        barFill.background = YueTheme.rounded(accentColor, 3f, context)
        holdIcon.setImageDrawable(YueIcons.stroke(context, YueIcons.FORWARD_10, accentColor, 15f))
    }

    fun showBrightness(fraction: Float) = showGauge(isLeft = true, iconPath = YueIcons.SUN, fraction = fraction)

    fun showVolume(fraction: Float) {
        val icon = if (fraction <= 0.005f) YueIcons.MUTE else YueIcons.VOLUME
        showGauge(isLeft = false, iconPath = icon, fraction = fraction)
    }

    private fun showGauge(isLeft: Boolean, iconPath: String, fraction: Float) {
        removeCallbacks(hideGaugeRunnable)
        val f = fraction.coerceIn(0f, 1f)
        val lp = (gaugePill.layoutParams as LayoutParams).apply {
            gravity = Gravity.CENTER_VERTICAL or (if (isLeft) Gravity.END else Gravity.START)
            val mx = YueTheme.dp(context, 24f)
            setMargins(mx, 0, mx, 0)
        }
        gaugePill.layoutParams = lp
        gaugeIcon.setImageDrawable(YueIcons.stroke(context, iconPath, accentColor, 19f))
        val fillLp = (barFill.layoutParams as LayoutParams).apply {
            height = (trackH * f).toInt().coerceAtLeast(if (f > 0f) YueTheme.dp(context, 4f) else 0)
        }
        barFill.layoutParams = fillLp
        pctTv.text = "${(f * 100f).toInt()}%"
        if (gaugePill.visibility != VISIBLE) {
            gaugePill.visibility = VISIBLE
            gaugePill.animate().cancel()
            gaugePill.animate().alpha(1f).setDuration(140L).setInterpolator(YueMotion.SILK_GLIDE).start()
        } else {
            gaugePill.alpha = 1f
        }
    }

    fun hideGaugeSoon(delayMs: Long = 520L) {
        removeCallbacks(hideGaugeRunnable)
        postDelayed(hideGaugeRunnable, delayMs)
    }

    fun showHoldSpeed(active: Boolean, label: String = "2.0x") {
        holdPill.animate().cancel()
        if (active) {
            holdTv.text = label
            if (holdPill.visibility != VISIBLE) {
                holdPill.visibility = VISIBLE
                holdPill.alpha = 0f
                holdPill.translationY = -YueTheme.dpF(context, 6f)
            }
            holdPill.animate().alpha(1f).translationY(0f).setDuration(180L).setInterpolator(YueMotion.SILK_GLIDE).start()
        } else if (holdPill.visibility == VISIBLE) {
            holdPill.animate().alpha(0f).translationY(-YueTheme.dpF(context, 6f)).setDuration(150L)
                .setInterpolator(YueMotion.ACCELERATE).withEndAction { holdPill.visibility = GONE }.start()
        }
    }
}
