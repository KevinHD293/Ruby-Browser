package vn.tp.yue.ui

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Transient floating bar at the bottom of the browser offering a single 1-tap action
 * (e.g., undo closed tab, override blocked jump, open via Secure DNS).
 */
class YueUndoBar(
    private val ctx: Context,
    private val parent: FrameLayout,
    private val bottomMarginProvider: () -> Int
) {
    private var barView: View? = null
    private var timeoutRunnable: Runnable? = null

    fun show(
        message: String,
        actionLabel: String,
        durationMs: Long = DEFAULT_MS,
        action: () -> Unit
    ) {
        hide(animate = false)
        val bar = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            setPadding(YueTheme.dp(ctx, 16f), YueTheme.dp(ctx, 6f), YueTheme.dp(ctx, 6f), YueTheme.dp(ctx, 6f))
            minimumHeight = YueTheme.dp(ctx, 48f)
            elevation = YueTheme.dpF(ctx, 8f)
            background = YueTheme.rounded(0xF025282E.toInt(), 14f, ctx, 0x33FFFFFF, 0.6f)
        }
        val msgTv = YueTheme.text(ctx, message, 13.5f, 0xFFF1F3F4.toInt()).apply {
            maxLines = 2
        }
        bar.addView(msgTv, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val actTv: TextView = YueTheme.text(ctx, actionLabel, 13.5f, 0xFF8AB4F8.toInt(), medium = true).apply {
            gravity = Gravity.CENTER
            setPadding(YueTheme.dp(ctx, 14f), 0, YueTheme.dp(ctx, 14f), 0)
            background = YueTheme.ripple(ctx, Color.TRANSPARENT, 12f, dark = true)
            setOnClickListener {
                hide(animate = false)
                action()
            }
        }
        bar.addView(actTv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, YueTheme.dp(ctx, 40f)))
        val lp = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM
        ).apply {
            leftMargin = YueTheme.dp(ctx, 12f)
            rightMargin = YueTheme.dp(ctx, 12f)
            bottomMargin = bottomMarginProvider()
        }
        parent.addView(bar, lp)
        barView = bar
        bar.alpha = 0f
        bar.translationY = YueTheme.dpF(ctx, 12f)
        bar.animate().alpha(1f).translationY(0f).setDuration(180L).start()

        val r = Runnable { hide(animate = true) }
        timeoutRunnable = r
        parent.postDelayed(r, durationMs)
    }

    fun hide(animate: Boolean = false) {
        timeoutRunnable?.let { parent.removeCallbacks(it) }
        timeoutRunnable = null
        val b = barView ?: return
        barView = null
        if (animate) {
            b.animate().alpha(0f).translationY(YueTheme.dpF(ctx, 12f)).setDuration(150L).withEndAction {
                parent.removeView(b)
            }.start()
        } else {
            parent.removeView(b)
        }
    }

    companion object {
        const val DEFAULT_MS = 5_000L
    }
}
