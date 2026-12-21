package vn.tp.yue.ui

import android.app.Activity
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import vn.tp.yue.R
import vn.tp.yue.media.YueAudioDsp
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** Compact XEQ-style equalizer sheet: enable switch, band count, presets, GEQ strip. */
object YueAudioDspSheet {

    fun show(act: Activity, palette: YueTheme.Palette) {
        if (act.isFinishing || act.isDestroyed) return
        val st = YueAudioDsp.getState(act)
        lateinit var geqView: GeqView
        val col = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            val p = YueTheme.dp(act, 16f)
            setPadding(p, 0, p, 0)
        }

        val summaryTv = YueTheme.text(act, "", 12f, palette.textSecondary).apply {
            setPadding(0, YueTheme.dp(act, 2f), 0, YueTheme.dp(act, 12f))
        }
        fun refreshSummary() {
            summaryTv.text = if (st.enabled) {
                act.getString(
                    R.string.eq_summary_on,
                    YueAudioDsp.presetDisplayName(act, st.preset),
                    YueAudioDsp.freqsForBandMode(st.bandMode).size
                )
            } else {
                act.getString(R.string.eq_summary_off)
            }
        }
        refreshSummary()

        // ---- header: title + master switch
        val header = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(YueTheme.text(act, act.getString(R.string.eq_title), 17f, palette.textPrimary, medium = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        val sw = Switch(act).apply { isChecked = st.enabled }
        YueTheme.tintSwitch(sw, palette)
        sw.setOnCheckedChangeListener { _, checked ->
            st.enabled = checked
            YueAudioDsp.updateState(act, st)
            refreshSummary()
        }
        header.addView(sw)
        col.addView(header)
        col.addView(summaryTv)

        // ---- band count chips
        col.addView(sectionLabel(act, palette, act.getString(R.string.eq_bands)))
        val bandRow = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
        val bandChips = mutableListOf<TextView>()
        for (mode in intArrayOf(5, 10, 13, 21)) {
            val chip = chipView(act, palette, mode.toString())
            chip.setOnClickListener {
                YueAudioDsp.setBandMode(st, mode)
                YueAudioDsp.updateState(act, st)
                geqView.setState(st)
                bandChips.forEach { c -> styleChip(c, palette, c.text.toString().toIntOrNull() == st.bandMode) }
                refreshSummary()
            }
            bandChips.add(chip)
            bandRow.addView(chip, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (mode != 21) marginEnd = YueTheme.dp(act, 8f)
            })
        }
        col.addView(bandRow)
        bandChips.forEach { c -> styleChip(c, palette, c.text.toString().toIntOrNull() == st.bandMode) }
        col.addView(spacer(act, 14))

        // ---- presets grid (3 columns)
        col.addView(sectionLabel(act, palette, act.getString(R.string.eq_presets)))
        val presetBox = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        val presetChips = mutableListOf<Pair<String, TextView>>()
        YueAudioDsp.PRESET_IDS.forEachIndexed { i, id ->
            val name = YueAudioDsp.presetDisplayName(act, id)
            val chip = chipView(act, palette, name)
            chip.maxLines = 1
            chip.setOnClickListener {
                YueAudioDsp.applyPreset(st, id)
                YueAudioDsp.updateState(act, st)
                geqView.setState(st)
                presetChips.forEach { (pid, v) -> styleChip(v, palette, pid == st.preset) }
                refreshSummary()
            }
            presetChips.add(id to chip)
            val rowIndex = i / 3
            val colIndex = i % 3
            while (presetBox.childCount <= rowIndex) {
                presetBox.addView(LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL })
            }
            val row = presetBox.getChildAt(rowIndex) as LinearLayout
            row.addView(chip, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                setMargins(
                    if (colIndex == 0) 0 else YueTheme.dp(act, 6f),
                    YueTheme.dp(act, 5f),
                    if (colIndex == 2) 0 else YueTheme.dp(act, 6f),
                    YueTheme.dp(act, 5f)
                )
            })
        }
        presetChips.forEach { (pid, v) -> styleChip(v, palette, pid == st.preset) }
        col.addView(presetBox)
        col.addView(spacer(act, 14))

        // ---- GEQ strip
        col.addView(sectionLabel(act, palette, act.getString(R.string.eq_freq)))
        geqView = GeqView(act, palette).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                YueTheme.dp(act, 150f)
            ).apply { bottomMargin = YueTheme.dp(act, 4f) }
            setState(st)
            onGainChanged = { idx, db ->
                YueAudioDsp.setGainAt(st, idx, db)
                YueAudioDsp.updateState(act, st)
                presetChips.forEach { (pid, v) -> styleChip(v, palette, pid == st.preset) }
                refreshSummary()
            }
        }
        col.addView(geqView)
        col.addView(YueTheme.text(
            act,
            act.getString(R.string.eq_hint),
            11f,
            palette.textSecondary
        ).apply { setPadding(0, YueTheme.dp(act, 8f), 0, 0) })

        YueSheets.createBottomDialog(act, palette, col)
    }

    private fun sectionLabel(act: Activity, palette: YueTheme.Palette, title: String): TextView =
        YueTheme.text(act, title, 12f, palette.textSecondary, medium = true).apply {
            setPadding(0, 0, 0, YueTheme.dp(act, 8f))
        }

    private fun spacer(act: Activity, dp: Int): View = View(act).apply {
        layoutParams = LinearLayout.LayoutParams(1, YueTheme.dp(act, dp.toFloat()))
    }

    private fun chipView(act: Activity, palette: YueTheme.Palette, label: String): TextView =
        YueTheme.text(act, label, 11f, palette.textPrimary, medium = true).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            val p = YueTheme.dp(act, 4f)
            setPadding(p, YueTheme.dp(act, 8f), p, YueTheme.dp(act, 8f))
            background = YueTheme.ripple(act, palette.pillBg, 12f, palette.isDark, palette.divider, 1f)
        }

    private fun styleChip(tv: TextView, palette: YueTheme.Palette, selected: Boolean) {
        val act = tv.context
        tv.setTextColor(if (selected) YueTheme.onAccent(palette) else palette.textPrimary)
        tv.background = if (selected) {
            YueTheme.rounded(palette.accent, 12f, act)
        } else {
            YueTheme.ripple(act, palette.pillBg, 12f, palette.isDark, palette.divider, 1f)
        }
    }

    /** Log-spaced GEQ strip: drag a bar vertically to set ±10 dB gain. */
    private class GeqView(
        context: android.content.Context,
        private val palette: YueTheme.Palette
    ) : View(context) {

        private var state = YueAudioDsp.State()
        var onGainChanged: ((Int, Float) -> Unit)? = null

        private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val zeroPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.divider
            strokeWidth = 1.5f
        }
        private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.divider
            alpha = 90
        }
        private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.textSecondary
            textSize = YueTheme.dpF(context, 8f)
            textAlign = Paint.Align.CENTER
        }
        private val valuePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.accent
            textSize = YueTheme.dpF(context, 10f)
            textAlign = Paint.Align.CENTER
            isFakeBoldText = true
        }
        private val freqPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = palette.textSecondary
            textSize = YueTheme.dpF(context, 8.5f)
            textAlign = Paint.Align.CENTER
        }

        private var dragIndex = -1
        private var selectedIndex = -1
        private var labelArr: Array<String> = YueAudioDsp.labelsForBandMode(10)

        fun setState(st: YueAudioDsp.State) {
            state = st.copy()
            labelArr = YueAudioDsp.labelsForBandMode(st.bandMode)
            if (selectedIndex >= state.gains.size) selectedIndex = -1
            invalidate()
        }

        private val gainLimit = 10f

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val n = state.gains.size
            if (n == 0) return
            val w = width.toFloat()
            val h = height.toFloat()
            val topPad = YueTheme.dpF(context, 16f)
            val bottomPad = YueTheme.dpF(context, 20f)
            val plotTop = topPad
            val plotBottom = h - bottomPad
            val midY = (plotTop + plotBottom) / 2f
            val halfH = (plotBottom - plotTop) / 2f
            val slot = w / n
            val barW = min(slot * 0.5f, YueTheme.dpF(context, 18f))

            // ±10 dB bounds + 0 dB center
            canvas.drawLine(0f, plotTop, w, plotTop, gridPaint)
            canvas.drawLine(0f, plotBottom, w, plotBottom, gridPaint)
            canvas.drawLine(0f, midY, w, midY, zeroPaint)

            val gains = YueAudioDsp.effectiveGains(state)
            for (i in 0 until n) {
                val cx = slot * (i + 0.5f)
                val g = gains[i]
                val y = midY - (g / gainLimit) * halfH
                val top = min(y, midY)
                val bottom = max(y, midY)
                barPaint.color = if (i == dragIndex || i == selectedIndex) palette.accent
                else if (abs(g) < 0.05f) palette.divider
                else palette.accent.copyAlpha(if (palette.isDark) 150 else 190)
                val rect = RectF(cx - barW / 2f, top, cx + barW / 2f, bottom)
                val radius = barW / 2f
                if (bottom - top < 2f) {
                    canvas.drawRect(rect, barPaint)
                } else {
                    canvas.drawRoundRect(rect, radius, radius, barPaint)
                }
            }

            // freq labels (skip some on dense modes)
            val step = if (n > 13) 2 else 1
            for (i in 0 until n) {
                if (i % step != 0 && i != n - 1) continue
                val cx = slot * (i + 0.5f)
                val label = labelArr.getOrElse(i) { "" }
                canvas.drawText(label, cx, h - YueTheme.dpF(context, 6f), freqPaint)
            }

            // value bubble for selected/dragged band
            val vi = if (dragIndex >= 0) dragIndex else selectedIndex
            if (vi in 0 until n) {
                val cx = slot * (vi + 0.5f)
                val g = gains[vi]
                val text = String.format("%+.1f", g)
                canvas.drawText(text, cx, plotTop - YueTheme.dpF(context, 2f), valuePaint)
            }
        }

        override fun onTouchEvent(event: MotionEvent): Boolean {
            val n = state.gains.size
            if (n == 0) return false
            val slot = width.toFloat() / n
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dragIndex = (event.x / slot).toInt().coerceIn(0, n - 1)
                    selectedIndex = dragIndex
                    applyY(event.y)
                    parent?.requestDisallowInterceptTouchEvent(true)
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (dragIndex >= 0) {
                        // allow slight horizontal drift to pick nearest band
                        dragIndex = (event.x / slot).toInt().coerceIn(0, n - 1)
                        applyY(event.y)
                        return true
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    dragIndex = -1
                    invalidate()
                    parent?.requestDisallowInterceptTouchEvent(false)
                    return true
                }
            }
            return true
        }

        private fun applyY(y: Float) {
            val plotTop = YueTheme.dpF(context, 16f)
            val plotBottom = height - YueTheme.dpF(context, 20f)
            val midY = (plotTop + plotBottom) / 2f
            val halfH = (plotBottom - plotTop) / 2f
            val db = ((midY - y) / halfH * gainLimit).coerceIn(-gainLimit, gainLimit)
            val snapped = kotlin.math.round(db * 10f) / 10f
            val idx = dragIndex
            if (idx >= 0 && abs(state.gains[idx] - snapped) > 0.001f) {
                onGainChanged?.invoke(idx, snapped)
                state.gains[idx] = snapped
                state.preset = "custom"
                invalidate()
            }
        }
    }

    private fun Int.copyAlpha(a: Int): Int = Color.argb(a, Color.red(this), Color.green(this), Color.blue(this))
}
