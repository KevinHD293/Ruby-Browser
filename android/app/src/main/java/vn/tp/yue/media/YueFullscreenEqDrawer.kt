package vn.tp.yue.media

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import vn.tp.yue.R
import vn.tp.yue.ui.YueIcons
import vn.tp.yue.ui.YueMotion
import vn.tp.yue.ui.YueTheme

/**
 * Half-screen right-side slide-in drawer rendered directly inside fullscreen video,
 * exposing all Yue EQ controls (10-band EQ, presets, Psycho Bass, LUFS smart volume,
 * loudness boost, limiter, 3D surround & reverb) or an install/enable prompt when missing.
 */
class YueFullscreenEqDrawer(
    private val context: Context,
    private val callbacks: Callbacks
) : FrameLayout(context) {

    enum class EqStatus { READY, NOT_INSTALLED, DISABLED_OR_OLD }

    interface Callbacks {
        fun onApplyPatch(patch: JSONObject)
        fun onOpenStore()
        fun onOpenManager()
        fun onDismissed()
    }

    private val scrim = View(context).apply {
        setBackgroundColor(Color.parseColor("#66000000"))
        setOnClickListener { dismiss() }
    }

    private val panel = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        val r = YueTheme.dpF(context, 20f)
        background = GradientDrawable().apply {
            setColor(Color.parseColor("#EB121418"))
            cornerRadii = floatArrayOf(r, r, 0f, 0f, 0f, 0f, r, r)
            setStroke(YueTheme.dp(context, 1f), Color.parseColor("#22FFFFFF"))
        }
        isClickable = true
        isFocusable = true
    }

    private val bodyCol = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        val p = YueTheme.dp(context, 14f)
        setPadding(p, YueTheme.dp(context, 8f), p, YueTheme.dp(context, 20f))
    }

    private val scrollView = ScrollView(context).apply {
        isVerticalScrollBarEnabled = false
        addView(bodyCol, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    private var palette: YueTheme.Palette = YueTheme.resolve(context, false)
    private var currentState: JSONObject? = null
    private var suppressPatch = false

    init {
        visibility = GONE
        addView(scrim, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(panel, LayoutParams(drawerWidthPx(), LayoutParams.MATCH_PARENT, Gravity.END))
        applyPalette(palette)
    }

    fun applyPalette(newPalette: YueTheme.Palette) {
        palette = newPalette
        val rad = YueTheme.dpF(context, 22f)
        val rim = YueTheme.withAlpha(YuePlayerPalette.accentOnDark(palette.accent), 72)
        panel.background = GradientDrawable().apply {
            setColor(YuePlayerPalette.obsidianGlass(palette, 238))
            cornerRadii = floatArrayOf(rad, rad, 0f, 0f, 0f, 0f, rad, rad)
            setStroke(YueTheme.dp(context, 1f), rim)
        }
    }

    private fun drawerWidthPx(): Int {
        val parentW = if (width > 0) width else resources.displayMetrics.widthPixels
        return (parentW * 0.50f).toInt().coerceIn(YueTheme.dp(context, 280f), YueTheme.dp(context, 430f))
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w > 0) {
            val lp = panel.layoutParams as? LayoutParams ?: return
            val targetW = drawerWidthPx()
            if (lp.width != targetW) {
                lp.width = targetW
                panel.layoutParams = lp
            }
        }
    }

    fun show(status: EqStatus, state: JSONObject?) {
        currentState = state
        panel.removeAllViews()
        bodyCol.removeAllViews()

        panel.addView(buildHeader(status, state))
        if (status == EqStatus.READY && state != null) {
            buildFullControls(state)
            panel.addView(scrollView, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        } else {
            buildUnavailableState(status)
            panel.addView(scrollView, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        }

        val w = drawerWidthPx()
        (panel.layoutParams as? LayoutParams)?.let { lp ->
            if (lp.width != w) {
                lp.width = w
                panel.layoutParams = lp
            }
        }
        visibility = VISIBLE
        bringToFront()
        scrim.animate().cancel()
        panel.animate().cancel()
        scrim.alpha = 0f
        panel.translationX = w.toFloat()
        post {
            if (visibility != VISIBLE) return@post
            val actualW = panel.width.takeIf { it > 0 }?.toFloat() ?: w.toFloat()
            panel.translationX = actualW
            scrim.animate().alpha(1f).setDuration(240L).setInterpolator(YueMotion.DECELERATE).start()
            panel.animate().translationX(0f).setDuration(260L).setInterpolator(YueMotion.DECELERATE).start()
        }
    }

    fun dismiss() {
        if (visibility != VISIBLE) return
        val w = drawerWidthPx().toFloat()
        scrim.animate().cancel()
        panel.animate().cancel()
        scrim.animate().alpha(0f).setDuration(180L).setInterpolator(YueMotion.ACCELERATE).start()
        panel.animate().translationX(w).setDuration(200L).setInterpolator(YueMotion.ACCELERATE)
            .withEndAction {
                visibility = GONE
                callbacks.onDismissed()
            }.start()
    }

    private fun buildHeader(status: EqStatus, state: JSONObject?): LinearLayout {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(YueTheme.dp(context, 14f), YueTheme.dp(context, 12f), YueTheme.dp(context, 10f), YueTheme.dp(context, 10f))
        }
        val icon = ImageView(context).apply {
            setImageDrawable(YueIcons.stroke(context, YueIcons.SLIDERS, YuePlayerPalette.accentOnDark(palette.accent), 19f))
        }
        val title = YueTheme.text(context, "Yue EQ", 16f, Color.WHITE, medium = true)
        row.addView(icon, LinearLayout.LayoutParams(YueTheme.dp(context, 22f), YueTheme.dp(context, 22f)).apply {
            marginEnd = YueTheme.dp(context, 8f)
        })
        row.addView(title, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

        if (status == EqStatus.READY && state != null) {
            val masterSwitch = Switch(context).apply {
                isChecked = state.optBoolean("enabled", true)
                YueTheme.tintSwitch(this, palette.copy(accent = YuePlayerPalette.accentOnDark(palette.accent)))
                setOnCheckedChangeListener { _, checked ->
                    if (!suppressPatch) sendPatch("enabled" to checked)
                }
            }
            row.addView(masterSwitch)
        }
        val closeBtn = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(context, YueIcons.CLOSE, Color.parseColor("#CCFFFFFF"), 18f))
            background = YueTheme.ripple(context, Color.TRANSPARENT, 18f, true)
            setOnClickListener { dismiss() }
        }
        row.addView(closeBtn, LinearLayout.LayoutParams(YueTheme.dp(context, 36f), YueTheme.dp(context, 36f)))
        return row
    }

    private fun buildUnavailableState(status: EqStatus) {
        val isMissing = status == EqStatus.NOT_INSTALLED
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(YueTheme.dp(context, 8f), YueTheme.dp(context, 24f), YueTheme.dp(context, 8f), YueTheme.dp(context, 12f))
        }
        val accentDark = YuePlayerPalette.accentOnDark(palette.accent)
        val hero = ImageView(context).apply {
            setImageDrawable(YueIcons.stroke(context, YueIcons.HEADPHONES, accentDark, 36f))
        }
        val title = YueTheme.text(
            context,
            context.getString(if (isMissing) R.string.fs_eq_missing_title else R.string.fs_eq_disabled_title),
            15f, Color.WHITE, medium = true
        ).apply { gravity = Gravity.CENTER }
        val desc = YueTheme.text(
            context,
            context.getString(if (isMissing) R.string.fs_eq_missing_desc else R.string.fs_eq_disabled_desc),
            12.5f, Color.parseColor("#B3FFFFFF")
        ).apply { gravity = Gravity.CENTER }
        val cta = YueTheme.text(
            context,
            context.getString(if (isMissing) R.string.fs_eq_open_store else R.string.fs_eq_open_manager),
            13.5f, YuePlayerPalette.inkOnAccent(accentDark), medium = true
        ).apply {
            gravity = Gravity.CENTER
            background = YueTheme.rounded(accentDark, 18f, context)
            setPadding(YueTheme.dp(context, 18f), YueTheme.dp(context, 10f), YueTheme.dp(context, 18f), YueTheme.dp(context, 10f))
            setOnClickListener {
                dismiss()
                if (isMissing) callbacks.onOpenStore() else callbacks.onOpenManager()
            }
        }
        box.addView(hero, LinearLayout.LayoutParams(YueTheme.dp(context, 48f), YueTheme.dp(context, 48f)))
        box.addView(title, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            topMargin = YueTheme.dp(context, 12f)
        })
        box.addView(desc, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            topMargin = YueTheme.dp(context, 6f)
        })
        box.addView(cta, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            topMargin = YueTheme.dp(context, 16f)
        })
        bodyCol.addView(box)
    }

    private fun buildFullControls(state: JSONObject) {
        val presetId = state.optString("preset", "honor_shock_bass")
        val bandsArr = state.optJSONArray("customBands") ?: JSONArray()
        val currentBands = DoubleArray(10) { idx -> bandsArr.optDouble(idx, 0.0) }

        // 1. Presets
        addSectionTitle("Preset âm thanh")
        lateinit var bandSeekBars: List<SeekBar>
        lateinit var bandValueTvs: List<TextView>
        val presetViews = mutableMapOf<String, TextView>()
        val presetScroll = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
        val presetRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        for ((id, label, presetBands) in EQ_PRESETS) {
            val chip = makeChip(label, active = presetId == id)
            presetViews[id] = chip
            chip.setOnClickListener {
                presetViews.forEach { (k, v) -> styleChip(v, k == id) }
                sendPatch("preset" to id)
                if (presetBands != null) {
                    suppressPatch = true
                    for (i in 0 until 10) {
                        val db = presetBands[i]
                        bandSeekBars[i].progress = dbToProgress(db)
                        bandValueTvs[i].text = formatDb(db)
                    }
                    suppressPatch = false
                }
            }
            presetRow.addView(chip, chipParams())
        }
        presetScroll.addView(presetRow)
        bodyCol.addView(presetScroll)

        // 2. 10-band EQ
        addSectionTitle("10 dải tần (31 Hz – 16 kHz)")
        val activeBands = presetBandsFor(presetId, currentBands)
        val tmpBars = mutableListOf<SeekBar>()
        val tmpTvs = mutableListOf<TextView>()
        for (i in 0 until 10) {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, YueTheme.dp(context, 2f), 0, YueTheme.dp(context, 2f))
            }
            val freqTv = YueTheme.text(context, BAND_LABELS[i], 11.5f, Color.parseColor("#B3FFFFFF"), medium = true)
            val valTv = YueTheme.text(context, formatDb(activeBands[i]), 11.5f, Color.WHITE, medium = true).apply {
                gravity = Gravity.END
            }
            val bar = SeekBar(context).apply {
                max = 300 // -15.0 .. +15.0 in 0.1 dB steps
                progress = dbToProgress(activeBands[i])
                YueTheme.tintSeekBar(this, palette.copy(accent = YuePlayerPalette.accentOnDark(palette.accent)))
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                        val db = (p - 150) / 10.0
                        valTv.text = formatDb(db)
                        if (fromUser && !suppressPatch) {
                            currentBands[i] = db
                            presetViews.forEach { (k, v) -> styleChip(v, k == "custom") }
                            val arr = JSONArray()
                            for (b in currentBands) arr.put(b)
                            sendPatch("preset" to "custom", "customBands" to arr)
                        }
                    }
                    override fun onStartTrackingTouch(sb: SeekBar?) {}
                    override fun onStopTrackingTouch(sb: SeekBar?) {}
                })
            }
            tmpBars += bar
            tmpTvs += valTv
            row.addView(freqTv, LinearLayout.LayoutParams(YueTheme.dp(context, 42f), LayoutParams.WRAP_CONTENT))
            row.addView(bar, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            row.addView(valTv, LinearLayout.LayoutParams(YueTheme.dp(context, 52f), LayoutParams.WRAP_CONTENT))
            bodyCol.addView(row)
        }
        bandSeekBars = tmpBars
        bandValueTvs = tmpTvs

        // 3. Loa & Bass
        addSectionTitle("Loa ngoài & Âm trầm")
        addSwitchRow("Psycho Bass (dày tiếng trầm)", state.optBoolean("psychoBass", true)) {
            sendPatch("psychoBass" to it)
        }
        addSliderRow(
            "Cường độ Psycho Bass",
            ((state.optDouble("psychoStrength", 0.72) * 100).toInt()).coerceIn(10, 100),
            minVal = 10, maxVal = 100, unit = "%"
        ) { pct ->
            sendPatch("psychoStrength" to (pct / 100.0))
        }
        addSwitchRow("Tự nhận tai nghe / DAC (giữ âm thuần)", state.optBoolean("routeAware", true)) {
            sendPatch("routeAware" to it)
        }

        // 4. Âm lượng & Bảo vệ
        addSectionTitle("Âm lượng & Chống rè")
        addSwitchRow("Âm lượng thông minh (LUFS)", state.optBoolean("smartVolume", true)) {
            sendPatch("smartVolume" to it)
        }
        addSwitchRow("Bù trầm bổng khi nghe nhỏ", state.optBoolean("lowVolumeComp", true)) {
            sendPatch("lowVolumeComp" to it)
        }
        addSwitchRow("Bộ chống rè đỉnh True Peak", state.optBoolean("limiter", true)) {
            sendPatch("limiter" to it)
        }
        val loudCur = state.optInt("loudnessMb", 0)
        val loudChipViews = mutableMapOf<Int, TextView>()
        val loudScroll = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
        val loudRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        for ((mb, label) in LOUDNESS_OPTS) {
            val chip = makeChip(label, active = loudCur == mb)
            loudChipViews[mb] = chip
            chip.setOnClickListener {
                loudChipViews.forEach { (k, v) -> styleChip(v, k == mb) }
                sendPatch("loudnessMb" to mb)
            }
            loudRow.addView(chip, chipParams())
        }
        loudScroll.addView(loudRow)
        bodyCol.addView(loudScroll)

        // 5. Âm vòm 3D
        addSectionTitle("Âm vòm 3D & Phòng vang")
        addSwitchRow("Bật Âm vòm 3D", state.optBoolean("spatial", false)) {
            sendPatch("spatial" to it)
        }
        val spCur = state.optString("spatialPreset", "dolby_video")
        val spViews = mutableMapOf<String, TextView>()
        val spScroll = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
        val spRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        for ((id, label) in SPATIAL_PRESETS) {
            val chip = makeChip(label, active = spCur == id)
            spViews[id] = chip
            chip.setOnClickListener {
                spViews.forEach { (k, v) -> styleChip(v, k == id) }
                sendPatch("spatial" to true, "spatialPreset" to id)
            }
            spRow.addView(chip, chipParams())
        }
        spScroll.addView(spRow)
        bodyCol.addView(spScroll)

        addSliderRow(
            "Độ rộng không gian",
            (state.optInt("spatialWidth", 700) / 10).coerceIn(0, 100),
            minVal = 0, maxVal = 100, unit = "%"
        ) { pct ->
            sendPatch("spatialWidth" to pct * 10)
        }

        val revCur = state.optInt("spatialReverb", 0)
        val revViews = mutableMapOf<Int, TextView>()
        val revScroll = HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false }
        val revRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        for ((id, label) in REVERBS) {
            val chip = makeChip(label, active = revCur == id)
            revViews[id] = chip
            chip.setOnClickListener {
                revViews.forEach { (k, v) -> styleChip(v, k == id) }
                sendPatch("spatialReverb" to id)
            }
            revRow.addView(chip, chipParams())
        }
        revScroll.addView(revRow)
        bodyCol.addView(revScroll)

        // 6. Tắt riêng cho trang này
        val host = state.optString("topHost", "")
        if (host.isNotEmpty()) {
            val list = state.optString("disabledSites", "")
                .split(',').map { it.trim() }.filter { it.isNotEmpty() }.toMutableSet()
            addSectionTitle("Trang hiện tại ($host)")
            addSwitchRow("Tắt Yue EQ riêng trên trang này", list.contains(host)) { off ->
                if (off) list.add(host) else list.remove(host)
                sendPatch("disabledSites" to list.joinToString(","))
            }
        }
    }

    private fun addSectionTitle(text: String) {
        val tv = YueTheme.text(context, text, 12f, YuePlayerPalette.accentOnDark(palette.accent), medium = true)
        bodyCol.addView(tv, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            topMargin = YueTheme.dp(context, 12f)
            bottomMargin = YueTheme.dp(context, 6f)
        })
    }

    private fun addSwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, YueTheme.dp(context, 4f), 0, YueTheme.dp(context, 4f))
        }
        val tv = YueTheme.text(context, label, 13f, Color.WHITE)
        val sw = Switch(context).apply {
            isChecked = checked
            YueTheme.tintSwitch(this, palette.copy(accent = YuePlayerPalette.accentOnDark(palette.accent)))
            setOnCheckedChangeListener { _, isChecked ->
                if (!suppressPatch) onChange(isChecked)
            }
        }
        row.addView(tv, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        row.addView(sw)
        bodyCol.addView(row)
    }

    private fun addSliderRow(label: String, initial: Int, minVal: Int, maxVal: Int, unit: String, onChange: (Int) -> Unit) {
        val wrap = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, YueTheme.dp(context, 4f), 0, YueTheme.dp(context, 4f))
        }
        val top = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        val titleTv = YueTheme.text(context, label, 12.5f, Color.parseColor("#CCFFFFFF"))
        val valTv = YueTheme.text(context, "$initial$unit", 12.5f, Color.WHITE, medium = true)
        top.addView(titleTv, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        top.addView(valTv)
        val bar = SeekBar(context).apply {
            max = (maxVal - minVal).coerceAtLeast(1)
            progress = (initial - minVal).coerceIn(0, max)
            YueTheme.tintSeekBar(this, palette)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    val v = minVal + p
                    valTv.text = "$v$unit"
                    if (fromUser && !suppressPatch) onChange(v)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        wrap.addView(top)
        wrap.addView(bar)
        bodyCol.addView(wrap)
    }

    private fun makeChip(label: String, active: Boolean): TextView =
        YueTheme.text(context, label, 12f, Color.WHITE, medium = true).apply {
            setPadding(YueTheme.dp(context, 12f), YueTheme.dp(context, 6f), YueTheme.dp(context, 12f), YueTheme.dp(context, 6f))
            styleChip(this, active)
        }

    private fun styleChip(tv: TextView, active: Boolean) {
        val accentDark = YuePlayerPalette.accentOnDark(palette.accent)
        tv.background = YueTheme.rounded(
            if (active) accentDark else Color.parseColor("#1DFFFFFF"),
            16f, context,
            if (active) accentDark else Color.parseColor("#18FFFFFF"), 0.8f
        )
        tv.setTextColor(if (active) YuePlayerPalette.inkOnAccent(accentDark) else Color.parseColor("#ECFFFFFF"))
    }

    private fun chipParams() = LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
        marginEnd = YueTheme.dp(context, 6f)
        bottomMargin = YueTheme.dp(context, 4f)
    }

    private fun sendPatch(vararg pairs: Pair<String, Any>) {
        val obj = JSONObject()
        for ((k, v) in pairs) obj.put(k, v)
        callbacks.onApplyPatch(obj)
    }

    private fun dbToProgress(db: Double): Int = ((db * 10.0).toInt() + 150).coerceIn(0, 300)

    private fun formatDb(db: Double): String {
        val rounded = kotlin.math.round(db * 10.0) / 10.0
        val sign = if (rounded > 0) "+" else ""
        return "$sign${rounded} dB"
    }

    private fun presetBandsFor(presetId: String, custom: DoubleArray): DoubleArray =
        EQ_PRESETS.firstOrNull { it.first == presetId }?.third ?: custom

    companion object {
        private val BAND_LABELS = arrayOf("31", "62", "125", "250", "500", "1k", "2k", "4k", "8k", "16k")

        private val EQ_PRESETS: List<Triple<String, String, DoubleArray?>> = listOf(
            Triple("auto", "Tự động", doubleArrayOf(2.0, 7.0, 9.0, 9.0, 6.0, -1.0, 0.0, 0.0, 2.0, 0.0)),
            Triple("flat", "Nguyên Âm", doubleArrayOf(0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0, 0.0)),
            Triple("honor_shock_bass", "Trầm Lực", doubleArrayOf(2.0, 7.0, 9.0, 9.0, 6.0, -1.0, 0.0, 0.0, 2.0, 0.0)),
            Triple("honor_clear_vocal", "Thanh Ca", doubleArrayOf(-3.0, 0.0, 3.0, 0.0, 0.0, 4.0, 7.0, 6.0, 7.0, 4.0)),
            Triple("honor_bright_treble", "Linh Tiêu", doubleArrayOf(-2.0, -2.0, 0.0, -2.0, 0.0, 0.0, 0.0, 3.0, 6.0, 8.0)),
            Triple("honor_dynamic_bgm", "Hòa Tấu", doubleArrayOf(0.0, 0.0, 1.0, 8.0, 6.0, 2.0, -2.0, 2.0, 6.0, 8.0)),
            Triple("honor_audiobook", "Đàm Thoại", doubleArrayOf(-4.0, -2.0, -2.0, 2.0, 4.0, 7.0, 8.0, 6.0, 5.0, -1.0)),
            Triple("custom", "Tùy chỉnh", null)
        )

        private val LOUDNESS_OPTS = listOf(
            0 to "Tăng âm: Tắt",
            250 to "+2.5 dB",
            450 to "+4.5 dB",
            700 to "+7 dB",
            1000 to "+10 dB"
        )

        private val SPATIAL_PRESETS = listOf(
            "dolby_music" to "Âm nhạc",
            "dolby_video" to "Phim ảnh",
            "dts_movie" to "Rạp phim",
            "dts_surround" to "Bao quanh",
            "sony_s_force" to "Vòm phía trước",
            "mi_dynamic" to "Mạnh mẽ",
            "mi_vocal" to "Giọng hát",
            "mi_rock" to "Rock",
            "mi_pop" to "Pop",
            "dolby_classic" to "Cổ điển",
            "dts_game" to "Trò chơi",
            "dolby_voice" to "Podcast",
            "sony_clearaudio" to "Rõ nét",
            "sony_dsee_hx" to "Sáng cao"
        )

        private val REVERBS = listOf(
            0 to "Vang: Tắt",
            1 to "Phòng nhỏ",
            2 to "Phòng vừa",
            3 to "Phòng lớn",
            4 to "Sảnh vừa",
            5 to "Sảnh lớn",
            6 to "Tấm vang"
        )
    }
}
