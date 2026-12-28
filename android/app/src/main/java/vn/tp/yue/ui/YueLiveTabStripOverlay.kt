package vn.tp.yue.ui

import android.content.Context
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import vn.tp.yue.R
import vn.tp.yue.nativecore.YueNative

/**
 * Floating live tab strip shown when scrubbing vertically away from the top or bottom toolbar.
 * Drag horizontally to highlight a tab; drag further away past the close threshold to close it on release.
 */
class YueLiveTabStripOverlay(
    private val ctx: Context,
    private val onSwitch: (Int) -> Unit,
    private val onClose: (Int) -> Unit
) : FrameLayout(ctx) {

    data class TabChip(val title: String, val url: String, val isActive: Boolean)

    private var palette: YueTheme.Palette = YueTheme.resolve(ctx, false)
    private val scrollView = HorizontalScrollView(ctx).apply {
        isHorizontalScrollBarEnabled = false
        overScrollMode = View.OVER_SCROLL_NEVER
    }
    private val cardRow = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    private val hintTv = YueTheme.text(ctx, "", 11.5f, palette.textSecondary, medium = true).apply {
        gravity = Gravity.CENTER
        visibility = View.GONE
    }
    private val panel = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
    }

    private val chipViews = ArrayList<LinearLayout>()
    private var selectedIndex = 0
    private var startIndex = 0
    private var closeArmed = false
    private var fromTop = false
    private var anchorX = 0f
    private var anchorY = 0f
    private var activeTabCount = 0

    init {
        visibility = View.GONE
        isClickable = false
        isFocusable = false
        scrollView.addView(cardRow)
        panel.addView(scrollView, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        panel.addView(hintTv, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = YueTheme.dp(ctx, 4f)
        })
        addView(panel, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    fun show(tabs: List<TabChip>, activeIdx: Int, fromTopBar: Boolean, startX: Float, startY: Float, p: YueTheme.Palette) {
        if (tabs.isEmpty()) return
        palette = p
        fromTop = fromTopBar
        anchorX = startX
        anchorY = startY
        startIndex = activeIdx.coerceIn(0, tabs.lastIndex)
        selectedIndex = startIndex
        activeTabCount = tabs.size
        closeArmed = false

        val padH = YueTheme.dp(ctx, 10f)
        val padV = YueTheme.dp(ctx, 10f)
        panel.background = YueTheme.rounded(palette.surface, 20f, ctx, palette.divider, 0.9f)
        panel.elevation = YueTheme.dpF(ctx, 10f)
        panel.setPadding(padH, padV, padH, padV)

        val lp = (panel.layoutParams as LayoutParams).apply {
            gravity = if (fromTopBar) Gravity.TOP else Gravity.BOTTOM
            val margin = YueTheme.dp(ctx, 12f)
            setMargins(margin, if (fromTopBar) YueTheme.dp(ctx, 64f) else 0, margin, if (fromTopBar) 0 else YueTheme.dp(ctx, 72f))
        }
        panel.layoutParams = lp

        cardRow.removeAllViews()
        chipViews.clear()
        val cardW = YueTheme.dp(ctx, 118f)
        val cardGap = YueTheme.dp(ctx, 8f)
        for ((idx, item) in tabs.withIndex()) {
            val shortHost = if (item.url.startsWith("yue://")) "Yue" else YueNative.nativeExtractHost(item.url).removePrefix("www.").ifBlank { item.url }
            val card = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(YueTheme.dp(ctx, 10f), YueTheme.dp(ctx, 8f), YueTheme.dp(ctx, 10f), YueTheme.dp(ctx, 8f))
                addView(YueTheme.text(ctx, item.title.ifBlank { shortHost }, 12f, palette.textPrimary, medium = true).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
                addView(YueTheme.text(ctx, shortHost, 10.5f, palette.textSecondary).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
            }
            chipViews.add(card)
            cardRow.addView(card, LinearLayout.LayoutParams(cardW, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                if (idx < tabs.lastIndex) marginEnd = cardGap
            })
        }
        updateHighlights()
        alpha = 0f
        translationY = YueTheme.dpF(ctx, if (fromTopBar) -14f else 14f)
        scaleX = 0.96f
        scaleY = 0.96f
        visibility = View.VISIBLE
        animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f)
            .setDuration(190L).setInterpolator(YueMotion.SILK_GLIDE).withLayer().start()
        post { centerOnSelected() }
    }

    fun scrub(rawX: Float, rawY: Float) {
        if (visibility != View.VISIBLE || chipViews.isEmpty()) return
        val away = if (fromTop) rawY - anchorY else anchorY - rawY
        val armClose = away > YueTheme.dpF(ctx, 112f)
        // Relative delta scrubbing (52dp per tab) so 15+ tabs never jump wildly under a tiny finger move.
        val stepPx = YueTheme.dpF(ctx, 52f)
        val deltaSteps = ((rawX - anchorX) / stepPx).toInt()
        val nextIdx = (startIndex + deltaSteps).coerceIn(0, chipViews.lastIndex)
        if (nextIdx != selectedIndex || armClose != closeArmed) {
            selectedIndex = nextIdx
            closeArmed = armClose
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            updateHighlights()
            centerOnSelected()
        }
    }

    fun end(cancelled: Boolean) {
        if (visibility != View.VISIBLE) return
        val idx = selectedIndex
        val shouldClose = !cancelled && closeArmed && activeTabCount > 0
        val shouldSwitch = !cancelled && !closeArmed && idx in 0 until activeTabCount
        animate().cancel()
        animate().alpha(0f).scaleX(0.96f).scaleY(0.96f)
            .translationY(YueTheme.dpF(ctx, if (fromTop) -10f else 10f))
            .setDuration(150L).setInterpolator(YueMotion.ACCELERATE).withLayer()
            .withEndAction {
                visibility = View.GONE
                translationY = 0f
                scaleX = 1f
                scaleY = 1f
            }.start()
        if (shouldClose) onClose(idx)
        else if (shouldSwitch) onSwitch(idx)
    }

    private fun centerOnSelected() {
        val target = chipViews.getOrNull(selectedIndex) ?: return
        val scrollX = (target.left + target.width / 2) - scrollView.width / 2
        scrollView.smoothScrollTo(scrollX.coerceAtLeast(0), 0)
    }

    private fun updateHighlights() {
        hintTv.visibility = if (closeArmed) View.VISIBLE else View.GONE
        if (closeArmed) {
            hintTv.text = ctx.getString(R.string.tab_strip_release_close)
            hintTv.setTextColor(palette.danger)
        }
        for ((idx, card) in chipViews.withIndex()) {
            val isSel = idx == selectedIndex
            val bg = when {
                isSel && closeArmed -> YueTheme.withAlpha(palette.danger, if (palette.isDark) 60 else 28)
                isSel -> palette.accentSoft
                else -> palette.pillBg
            }
            val border = when {
                isSel && closeArmed -> palette.danger
                isSel -> palette.accent
                else -> palette.divider
            }
            card.background = YueTheme.rounded(bg, 12f, ctx, border, if (isSel) 1.5f else 0.7f)
            card.animate().cancel()
            val sc = if (isSel) 1.04f else 0.97f
            card.animate().scaleX(sc).scaleY(sc).alpha(if (isSel) 1f else 0.78f)
                .setDuration(140L).setInterpolator(YueMotion.SILK_GLIDE).start()
            val titleTv = card.getChildAt(0) as? TextView
            titleTv?.setTextColor(
                when {
                    isSel && closeArmed -> palette.danger
                    isSel -> palette.accent
                    else -> palette.textPrimary
                }
            )
        }
    }
}
