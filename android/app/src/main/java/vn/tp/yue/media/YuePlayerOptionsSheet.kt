package vn.tp.yue.media

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import vn.tp.yue.R
import vn.tp.yue.ui.YueIcons
import vn.tp.yue.ui.YueMotion
import vn.tp.yue.ui.YueTheme
import kotlin.math.abs

/**
 * Calm, progressive-disclosure Yue Pro Player options sheet (YouTube / VLC / NextPlayer / Bilibili pattern):
 * - Smoked obsidian glass (`YuePlayerPalette.obsidianGlass`) so Light theme never washes out contrast.
 * - Main screen: compact 2x4 Quick Action Tiles + clean single-line value rows.
 * - Every sub-page is purposefully structured for 1-glance scanning (zero clipped horizontal chip bars!):
 *   Quality (radio list), Speed (stepper + slider + 3x3 grid), Captions (Switch + radio tracks + 4-col size bar),
 *   Aspect (2x3 grid), A-B (loop Switch + summary pill + dual buttons), Timer (2x3 grid), Chapters, Display (2x2 stats card).
 */
class YuePlayerOptionsSheet(
    private val context: Context,
    private val callbacks: Callbacks
) : FrameLayout(context) {

    enum class Page { MAIN, QUALITY, SPEED, CAPTIONS, AUDIO_TRACKS, ASPECT, CHAPTERS, AB, TIMER, DISPLAY }

    data class Snapshot(
        val meta: YuePlayerMeta,
        val speed: Float,
        val fitMode: Int,
        val loop: Boolean,
        val muted: Boolean,
        val ccSizeIdx: Int,
        val ccBgEnabled: Boolean,
        val sleepTimerMin: Int, // 0=off, -1=end of video, >0=minutes
        val sleepRemainingMin: Int, // live remaining minutes when sleepTimerMin > 0
        val autoRotateEnabled: Boolean,
        val gesturesEnabled: Boolean,
        val abStartMs: Long,
        val abEndMs: Long,
        val posMs: Long,
        val durMs: Long,
        val bufEndMs: Long,
        val videoW: Int,
        val videoH: Int,
        val hostLabel: String,
        val showNhacQuan: Boolean = false
    )

    interface Callbacks {
        fun onSelectQuality(qualityId: String)
        fun onSelectAudioTrack(trackId: String) {}
        fun onOpenNativeQuality()
        fun onSelectSpeed(rate: Float)
        fun onSelectFitMode(mode: Int)
        fun onToggleCaptions()
        fun onSelectCaptionTrack(index: Int)
        fun onSetCaptionStyle(sizeIdx: Int, bgEnabled: Boolean)
        fun onSetLoop(loop: Boolean)
        fun onSetAbPoint(isStart: Boolean)
        fun onClearAb()
        fun onSeekChapter(startSec: Long)
        fun onSetMuted(muted: Boolean)
        fun onOpenEq()
        fun onBackgroundAudio()
        fun onSetSleepTimer(minutes: Int)
        fun onCaptureSnapshot()
        fun onShareTimestamp()
        fun onDownload()
        fun onOpenNhacQuan() {}
        fun onRotate()
        fun onSetAutoRotate(enabled: Boolean)
        fun onSetGesturesEnabled(enabled: Boolean)
        fun onUseNativeUi()
        fun onDismissed()
    }

    private var palette: YueTheme.Palette = YueTheme.resolve(context, false)
    private var accentOnDark: Int = YuePlayerPalette.accentOnDark(palette.accent)
    private var isLandscapeSheet = true
    private var currentSnap: Snapshot? = null
    private var currentPage: Page = Page.MAIN

    private val scrim = View(context).apply {
        setBackgroundColor(Color.parseColor("#66000000"))
        setOnClickListener { dismiss() }
    }

    private val panel = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        isClickable = true
        isFocusable = true
    }

    private val bodyCol = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        val hp = YueTheme.dp(context, 14f)
        setPadding(hp, YueTheme.dp(context, 4f), hp, YueTheme.dp(context, 18f))
    }

    private val scrollView = ScrollView(context).apply {
        isVerticalScrollBarEnabled = false
        overScrollMode = OVER_SCROLL_NEVER
        addView(bodyCol, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    init {
        visibility = GONE
        addView(scrim, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(panel, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        applyPalette(palette)
    }

    fun applyPalette(newPalette: YueTheme.Palette) {
        palette = newPalette
        accentOnDark = YuePlayerPalette.accentOnDark(palette.accent)
        updatePanelChrome()
    }

    private fun updatePanelChrome() {
        val rad = YueTheme.dpF(context, 22f)
        panel.background = GradientDrawable().apply {
            setColor(YuePlayerPalette.obsidianGlass(palette, 238))
            cornerRadii = if (isLandscapeSheet) {
                floatArrayOf(rad, rad, 0f, 0f, 0f, 0f, rad, rad)
            } else {
                floatArrayOf(rad, rad, rad, rad, 0f, 0f, 0f, 0f)
            }
            setStroke(YueTheme.dp(context, 1f), YueTheme.withAlpha(accentOnDark, 72))
        }
    }

    private fun panelSize(): Pair<Int, Int> {
        val w = if (width > 0) width else resources.displayMetrics.widthPixels
        val h = if (height > 0) height else resources.displayMetrics.heightPixels
        isLandscapeSheet = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE || w > h
        return if (isLandscapeSheet) {
            (w * 0.42f).toInt().coerceIn(YueTheme.dp(context, 300f), YueTheme.dp(context, 396f)) to LayoutParams.MATCH_PARENT
        } else {
            LayoutParams.MATCH_PARENT to (h * 0.62f).toInt().coerceIn(YueTheme.dp(context, 320f), YueTheme.dp(context, 520f))
        }
    }

    fun show(snap: Snapshot, focusSpeed: Boolean = false) {
        currentSnap = snap
        currentPage = if (focusSpeed) Page.SPEED else Page.MAIN
        val (pw, ph) = panelSize()
        panel.layoutParams = LayoutParams(pw, ph, if (isLandscapeSheet) Gravity.END else Gravity.BOTTOM)
        updatePanelChrome()
        renderPage(animateSub = false)

        visibility = VISIBLE
        bringToFront()
        scrim.animate().cancel()
        panel.animate().cancel()
        scrim.alpha = 0f
        if (isLandscapeSheet) {
            panel.translationX = pw.toFloat()
            panel.translationY = 0f
        } else {
            panel.translationX = 0f
            panel.translationY = ph.toFloat()
        }
        post {
            if (visibility != VISIBLE) return@post
            scrim.animate().alpha(1f).setDuration(220L).setInterpolator(YueMotion.SILK_GLIDE).start()
            panel.animate().translationX(0f).translationY(0f).setDuration(260L).setInterpolator(YueMotion.SILK_GLIDE).start()
        }
    }

    fun updateMeta(meta: YuePlayerMeta) {
        val snap = currentSnap ?: return
        currentSnap = snap.copy(meta = meta)
        if (visibility == VISIBLE && currentPage in setOf(Page.MAIN, Page.QUALITY, Page.CAPTIONS, Page.AUDIO_TRACKS, Page.CHAPTERS)) {
            renderPage(animateSub = false)
        }
    }

    fun dismiss() {
        if (visibility != VISIBLE) return
        val (pw, ph) = panelSize()
        scrim.animate().cancel()
        panel.animate().cancel()
        scrim.animate().alpha(0f).setDuration(170L).setInterpolator(YueMotion.ACCELERATE).start()
        val anim = panel.animate().setDuration(190L).setInterpolator(YueMotion.ACCELERATE)
        if (isLandscapeSheet) anim.translationX(pw.toFloat()) else anim.translationY(ph.toFloat())
        anim.withEndAction {
            visibility = GONE
            currentPage = Page.MAIN
            callbacks.onDismissed()
        }.start()
    }

    private fun navigateTo(page: Page) {
        currentPage = page
        renderPage(animateSub = true)
    }

    private fun renderPage(animateSub: Boolean) {
        val snap = currentSnap ?: return
        panel.removeAllViews()
        bodyCol.removeAllViews()
        panel.addView(buildHeader(pageTitle(currentPage), showBack = currentPage != Page.MAIN))
        when (currentPage) {
            Page.MAIN -> buildMainPage(snap)
            Page.QUALITY -> buildQualityPage(snap)
            Page.SPEED -> buildSpeedPage(snap)
            Page.CAPTIONS -> buildCaptionsPage(snap)
            Page.AUDIO_TRACKS -> buildAudioTracksPage(snap)
            Page.ASPECT -> buildAspectPage(snap)
            Page.CHAPTERS -> buildChaptersPage(snap)
            Page.AB -> buildAbPage(snap)
            Page.TIMER -> buildTimerPage(snap)
            Page.DISPLAY -> buildDisplayPage(snap)
        }
        panel.addView(scrollView, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        scrollView.scrollTo(0, 0)
        if (animateSub) {
            bodyCol.alpha = 0f
            bodyCol.translationX = YueTheme.dpF(context, if (currentPage == Page.MAIN) -14f else 14f)
            bodyCol.animate().cancel()
            bodyCol.animate().alpha(1f).translationX(0f).setDuration(190L).setInterpolator(YueMotion.SILK_GLIDE).start()
        }
    }

    private fun pageTitle(page: Page): String = when (page) {
        Page.MAIN -> context.getString(R.string.fs_opt_title)
        Page.QUALITY -> context.getString(R.string.fs_opt_quality)
        Page.SPEED -> context.getString(R.string.fs_opt_speed)
        Page.CAPTIONS -> context.getString(R.string.fs_opt_captions)
        Page.AUDIO_TRACKS -> context.getString(R.string.fs_opt_audio_track)
        Page.ASPECT -> context.getString(R.string.fs_opt_aspect)
        Page.CHAPTERS -> context.getString(R.string.fs_opt_chapters)
        Page.AB -> context.getString(R.string.fs_opt_ab)
        Page.TIMER -> context.getString(R.string.fs_opt_timer)
        Page.DISPLAY -> context.getString(R.string.fs_opt_display)
    }

    private fun buildHeader(titleText: String, showBack: Boolean): LinearLayout {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(YueTheme.dp(context, 10f), YueTheme.dp(context, 10f), YueTheme.dp(context, 10f), YueTheme.dp(context, 6f))
        }
        row.addView(ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            val icon = if (showBack) YueIcons.BACK else YueIcons.SLIDERS
            val tint = if (showBack) Color.WHITE else accentOnDark
            setImageDrawable(YueIcons.stroke(context, icon, tint, 19f))
            if (showBack) {
                background = YueTheme.ripple(context, Color.TRANSPARENT, 18f, true)
                setOnClickListener { navigateTo(Page.MAIN) }
            }
        }, LinearLayout.LayoutParams(YueTheme.dp(context, 36f), YueTheme.dp(context, 36f)).apply {
            marginEnd = YueTheme.dp(context, 4f)
        })
        row.addView(
            YueTheme.text(context, titleText, 15.5f, Color.WHITE, medium = true).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            },
            LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        )
        row.addView(ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(context, YueIcons.CLOSE, Color.parseColor("#CCFFFFFF"), 18f))
            background = YueTheme.ripple(context, Color.TRANSPARENT, 18f, true)
            contentDescription = context.getString(R.string.close)
            setOnClickListener { dismiss() }
        }, LinearLayout.LayoutParams(YueTheme.dp(context, 36f), YueTheme.dp(context, 36f)))
        return row
    }

    // ---- MAIN PAGE (compact 2x4 quick tiles + single-line value rows) ----

    private fun buildMainPage(snap: Snapshot) {
        val gap = YueTheme.dp(context, 6f)
        val gridRow1 = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        gridRow1.addView(makeTile(YueIcons.LOOP, R.string.fs_tile_loop, active = snap.loop) {
            val next = !snap.loop
            currentSnap = snap.copy(loop = next)
            callbacks.onSetLoop(next)
            renderPage(animateSub = false)
        }, tileLp(gap))
        gridRow1.addView(makeTile(YueIcons.HEADPHONES, R.string.fs_tile_bg, active = false) {
            dismiss()
            callbacks.onBackgroundAudio()
        }, tileLp(gap))
        gridRow1.addView(makeTile(YueIcons.CAMERA, R.string.fs_tile_snap, active = false) {
            dismiss()
            callbacks.onCaptureSnapshot()
        }, tileLp(gap))
        gridRow1.addView(makeTile(YueIcons.SHARE, R.string.fs_tile_share, active = false) {
            dismiss()
            callbacks.onShareTimestamp()
        }, tileLp(0))
        bodyCol.addView(gridRow1, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            topMargin = YueTheme.dp(context, 2f)
            bottomMargin = gap
        })

        val gridRow2 = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        gridRow2.addView(makeTile(YueIcons.SLIDERS, R.string.fs_tile_eq, active = false) {
            dismiss()
            callbacks.onOpenEq()
        }, tileLp(gap))
        gridRow2.addView(makeTile(YueIcons.ROTATE, R.string.fs_tile_rotate, active = false) {
            callbacks.onRotate()
        }, tileLp(gap))
        gridRow2.addView(makeTile(if (snap.muted) YueIcons.MUTE else YueIcons.VOLUME, R.string.fs_tile_mute, active = snap.muted) {
            val next = !snap.muted
            currentSnap = snap.copy(muted = next)
            callbacks.onSetMuted(next)
            renderPage(animateSub = false)
        }, tileLp(gap))
        gridRow2.addView(makeTile(YueIcons.DOWNLOAD, R.string.fs_tile_dl, active = false) {
            dismiss()
            callbacks.onDownload()
        }, tileLp(0))
        bodyCol.addView(gridRow2, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = YueTheme.dp(context, 8f)
        })

        bodyCol.addView(divider())

        val qVal = snap.meta.qualities.firstOrNull { it.isActive || it.id == snap.meta.activeQuality }?.label
            ?: when {
                snap.videoH >= 4320 -> "8K (${snap.videoH}p)"
                snap.videoH >= 2880 -> "5K (${snap.videoH}p)"
                snap.videoH >= 2160 -> "4K (${snap.videoH}p)"
                snap.videoH >= 1440 -> "2K (${snap.videoH}p)"
                snap.videoH > 0 -> "${snap.videoH}p"
                else -> context.getString(R.string.fs_opt_quality_auto)
            }
        addNavRow(YueIcons.VIDEO, context.getString(R.string.fs_opt_quality), qVal) { navigateTo(Page.QUALITY) }
        addNavRow(YueIcons.FLASH, context.getString(R.string.fs_opt_speed), speedLabel(snap.speed)) { navigateTo(Page.SPEED) }

        val ccVal = if (snap.meta.captionsEnabled) {
            "${context.getString(R.string.fs_opt_on)} \u2022 ${ccSizeLabel(snap.ccSizeIdx)}"
        } else {
            context.getString(R.string.fs_opt_timer_off)
        }
        addNavRow(YueIcons.LANGUAGE, context.getString(R.string.fs_opt_captions), ccVal, highlight = snap.meta.captionsEnabled) {
            navigateTo(Page.CAPTIONS)
        }
        if (snap.meta.audioTracks.size >= 2) {
            val activeAt = snap.meta.audioTracks.firstOrNull { it.isActive } ?: snap.meta.audioTracks.first()
            val atLabel = formatAudioTrackLabel(activeAt)
            addNavRow(YueIcons.HEADPHONES, context.getString(R.string.fs_opt_audio_track), atLabel, highlight = activeAt.isAutoDubbed) {
                navigateTo(Page.AUDIO_TRACKS)
            }
        }
        addNavRow(YueIcons.LAYOUT, context.getString(R.string.fs_opt_aspect), fitModeLabel(snap.fitMode)) {
            navigateTo(Page.ASPECT)
        }
        if (snap.meta.chapters.isNotEmpty()) {
            val curSec = snap.posMs / 1000L
            val idx = (snap.meta.chapters.indexOfLast { it.startSec <= curSec }.coerceAtLeast(0)) + 1
            addNavRow(YueIcons.BOOK_OPEN, context.getString(R.string.fs_opt_chapters), "$idx / ${snap.meta.chapters.size}") {
                navigateTo(Page.CHAPTERS)
            }
        }
        val abVal = when {
            snap.abStartMs >= 0L && snap.abEndMs > snap.abStartMs -> "${fmtMs(snap.abStartMs)}-${fmtMs(snap.abEndMs)}"
            snap.abStartMs >= 0L -> "A: ${fmtMs(snap.abStartMs)}"
            else -> context.getString(R.string.fs_opt_timer_off)
        }
        addNavRow(YueIcons.LOOP, context.getString(R.string.fs_opt_ab), abVal, highlight = snap.abStartMs >= 0L) {
            navigateTo(Page.AB)
        }
        val timerVal = when {
            snap.sleepTimerMin == -1 -> context.getString(R.string.fs_opt_timer_end)
            snap.sleepTimerMin > 0 -> "${snap.sleepRemainingMin.coerceAtLeast(1)}m"
            else -> context.getString(R.string.fs_opt_timer_off)
        }
        addNavRow(YueIcons.CLOCK, context.getString(R.string.fs_opt_timer), timerVal, highlight = snap.sleepTimerMin != 0) {
            navigateTo(Page.TIMER)
        }
        addNavRow(YueIcons.GESTURE, context.getString(R.string.fs_opt_display), "") { navigateTo(Page.DISPLAY) }
        if (snap.showNhacQuan) {
            bodyCol.addView(divider())
            addActionRow(YueIcons.EXTERNAL, context.getString(R.string.open_in_nhac_quan), null, highlight = true) {
                dismiss()
                callbacks.onOpenNhacQuan()
            }
        }
    }

    // ---- SUB-PAGES (clean, scannable, zero clipped horizontal bars) ----

    private fun buildQualityPage(snap: Snapshot) {
        if (snap.meta.qualities.isNotEmpty()) {
            for (q in snap.meta.qualities) {
                val active = q.isActive || (snap.meta.activeQuality.isNotEmpty() && q.id == snap.meta.activeQuality)
                addRadioRow(q.label, active) {
                    dismiss()
                    callbacks.onSelectQuality(q.id)
                }
            }
            bodyCol.addView(divider())
        }
        addActionRow(
            YueIcons.EXTERNAL,
            context.getString(R.string.fs_opt_quality_native),
            null,
            sub = if (snap.videoH > 0) "${snap.videoW}x${snap.videoH}" else null
        ) {
            dismiss()
            callbacks.onOpenNativeQuality()
        }
    }

    private fun buildSpeedPage(snap: Snapshot) {
        var curSpeed = snap.speed.coerceIn(0.25f, 3f)
        val presets = floatArrayOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f, 3f)
        val chips = mutableMapOf<Float, TextView>()
        val readoutTv = YueTheme.text(context, speedLabel(curSpeed), 18f, accentOnDark, medium = true).apply {
            gravity = Gravity.CENTER
            fontFeatureSettings = "tnum"
        }
        val resetTv = YueTheme.text(context, context.getString(R.string.fs_opt_reset), 11.5f, Color.parseColor("#C8FFFFFF"), medium = true).apply {
            setPadding(YueTheme.dp(context, 10f), YueTheme.dp(context, 5f), YueTheme.dp(context, 10f), YueTheme.dp(context, 5f))
            background = YueTheme.rounded(Color.parseColor("#1DFFFFFF"), 12f, context, Color.parseColor("#22FFFFFF"), 0.8f)
            visibility = if (abs(curSpeed - 1f) >= 0.02f) VISIBLE else INVISIBLE
        }
        lateinit var slider: SeekBar
        fun applySpeed(r: Float, fromSlider: Boolean = false) {
            curSpeed = r.coerceIn(0.25f, 3f)
            currentSnap = currentSnap?.copy(speed = curSpeed)
            readoutTv.text = speedLabel(curSpeed)
            resetTv.visibility = if (abs(curSpeed - 1f) >= 0.02f) VISIBLE else INVISIBLE
            if (!fromSlider) slider.progress = ((curSpeed * 100f).toInt() - 25).coerceIn(0, 275)
            chips.forEach { (k, v) -> stylePill(v, abs(k - curSpeed) < 0.02f) }
            callbacks.onSelectSpeed(curSpeed)
        }
        resetTv.setOnClickListener { applySpeed(1f) }

        val topCtrl = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, YueTheme.dp(context, 2f), 0, YueTheme.dp(context, 6f))
            addView(makeStepperPill(YueIcons.MINUS) { applySpeed((kotlin.math.round((curSpeed - 0.25f) * 4f) / 4f)) })
            addView(readoutTv, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            addView(makeStepperPill(YueIcons.PLUS) { applySpeed((kotlin.math.round((curSpeed + 0.25f) * 4f) / 4f)) })
        }
        bodyCol.addView(topCtrl)

        slider = SeekBar(context).apply {
            max = 275
            progress = ((curSpeed * 100f).toInt() - 25).coerceIn(0, 275)
            YueTheme.tintSeekBar(this, palette.copy(accent = accentOnDark))
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                    if (fromUser) applySpeed((25 + p) / 100f, fromSlider = true)
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        bodyCol.addView(slider, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = YueTheme.dp(context, 10f)
        })

        addPillGrid(presets.size, cols = 3, vGapDp = 6f, hGapDp = 6f) { idx ->
            val r = presets[idx]
            val lbl = if (r == 1f) context.getString(R.string.fs_opt_speed_normal) else speedLabel(r)
            makePill(lbl, abs(curSpeed - r) < 0.02f) { applySpeed(r) }.also { chips[r] = it }
        }
        bodyCol.addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER
            setPadding(0, YueTheme.dp(context, 8f), 0, 0)
            addView(resetTv)
        })
    }

    private fun buildCaptionsPage(snap: Snapshot) {
        var ccOn = snap.meta.captionsEnabled
        var curSize = snap.ccSizeIdx
        var curBg = snap.ccBgEnabled
        addSwitchRow(context.getString(R.string.fs_opt_captions), ccOn) { checked ->
            if (checked != ccOn) {
                ccOn = checked
                currentSnap = currentSnap?.copy(meta = snap.meta.copy(captionsEnabled = checked))
                callbacks.onToggleCaptions()
            }
        }
        if (snap.meta.captions.isNotEmpty()) {
            bodyCol.addView(divider())
            addSectionLabel(context.getString(R.string.fs_ctrl_cc))
            addRadioRow(context.getString(R.string.fs_opt_timer_off), !ccOn) {
                ccOn = false
                currentSnap = currentSnap?.copy(meta = snap.meta.copy(captionsEnabled = false))
                callbacks.onSelectCaptionTrack(-1)
                renderPage(animateSub = false)
            }
            for (tr in snap.meta.captions) {
                addRadioRow(tr.label.ifBlank { tr.lang }, tr.isActive && ccOn) {
                    ccOn = true
                    currentSnap = currentSnap?.copy(meta = snap.meta.copy(captionsEnabled = true))
                    callbacks.onSelectCaptionTrack(tr.index)
                    renderPage(animateSub = false)
                }
            }
        }
        bodyCol.addView(divider())
        addSectionLabel(context.getString(R.string.fs_opt_cc_size))
        val sizes = listOf(0 to R.string.fs_cc_small, 1 to R.string.fs_cc_medium, 2 to R.string.fs_cc_large, 3 to R.string.fs_cc_xlarge)
        val sizePills = mutableMapOf<Int, TextView>()
        val segBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            background = YueTheme.rounded(Color.parseColor("#14FFFFFF"), 14f, context, Color.parseColor("#18FFFFFF"), 0.8f)
            val p = YueTheme.dp(context, 3f)
            setPadding(p, p, p, p)
        }
        for ((idx, res) in sizes) {
            val active = curSize == idx
            val tv = YueTheme.text(context, context.getString(res), 12f, Color.WHITE, medium = active).apply {
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(YueTheme.dp(context, 4f), YueTheme.dp(context, 8f), YueTheme.dp(context, 4f), YueTheme.dp(context, 8f))
                styleSegItem(this, active)
                setOnClickListener {
                    curSize = idx
                    currentSnap = currentSnap?.copy(ccSizeIdx = idx)
                    sizePills.forEach { (k, v) -> styleSegItem(v, k == idx) }
                    callbacks.onSetCaptionStyle(curSize, curBg)
                }
            }
            sizePills[idx] = tv
            segBar.addView(tv, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        }
        bodyCol.addView(segBar, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = YueTheme.dp(context, 8f)
        })
        addSwitchRow(context.getString(R.string.fs_opt_cc_bg), curBg) { on ->
            curBg = on
            currentSnap = currentSnap?.copy(ccBgEnabled = on)
            callbacks.onSetCaptionStyle(curSize, curBg)
        }
    }

    private fun buildAudioTracksPage(snap: Snapshot) {
        for (tr in snap.meta.audioTracks) {
            addRadioRow(formatAudioTrackLabel(tr), tr.isActive) {
                dismiss()
                callbacks.onSelectAudioTrack(tr.id)
            }
        }
    }

    private fun formatAudioTrackLabel(tr: YueAudioTrackOption): String {
        val tag = when {
            tr.isAutoDubbed && !tr.label.contains("AI", true) && !tr.label.contains("dub", true) &&
                !tr.label.contains("lồng tiếng", true) -> context.getString(R.string.fs_audio_ai_dub)
            tr.isOriginal && !tr.label.contains("original", true) && !tr.label.contains("gốc", true) ->
                context.getString(R.string.fs_audio_original)
            else -> ""
        }
        return if (tag.isNotBlank()) "${tr.label} ($tag)" else tr.label
    }

    private fun buildAspectPage(snap: Snapshot) {
        val modes = listOf(
            0 to R.string.fs_fit_contain,
            1 to R.string.fs_fit_fill,
            2 to R.string.fs_fit_stretch,
            3 to R.string.fs_fit_16_9,
            4 to R.string.fs_fit_4_3,
            5 to R.string.fs_fit_21_9
        )
        val pills = mutableMapOf<Int, TextView>()
        bodyCol.addView(View(context), LinearLayout.LayoutParams(1, YueTheme.dp(context, 6f)))
        addPillGrid(modes.size, cols = 3, vGapDp = 8f, hGapDp = 6f) { idx ->
            val (m, res) = modes[idx]
            makePill(context.getString(res), snap.fitMode == m, tall = true) {
                currentSnap = currentSnap?.copy(fitMode = m)
                pills.forEach { (k, v) -> stylePill(v, k == m) }
                callbacks.onSelectFitMode(m)
            }.also { pills[m] = it }
        }
    }

    private fun buildChaptersPage(snap: Snapshot) {
        val curSec = snap.posMs / 1000L
        val activeIdx = snap.meta.chapters.indexOfLast { it.startSec <= curSec }.coerceAtLeast(0)
        for ((i, ch) in snap.meta.chapters.withIndex().take(40)) {
            val active = i == activeIdx
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = YueTheme.ripple(
                    context,
                    if (active) YueTheme.withAlpha(accentOnDark, 36) else Color.TRANSPARENT,
                    12f, true
                )
                setPadding(YueTheme.dp(context, 8f), YueTheme.dp(context, 8f), YueTheme.dp(context, 6f), YueTheme.dp(context, 8f))
                setOnClickListener {
                    callbacks.onSeekChapter(ch.startSec)
                    dismiss()
                }
            }
            val dot = View(context).apply {
                background = YueTheme.rounded(if (active) accentOnDark else Color.parseColor("#44FFFFFF"), 4f, context)
            }
            row.addView(dot, LinearLayout.LayoutParams(YueTheme.dp(context, 6f), YueTheme.dp(context, 6f)).apply {
                marginEnd = YueTheme.dp(context, 10f)
            })
            row.addView(YueTheme.text(context, ch.title, 13f, if (active) accentOnDark else Color.WHITE, medium = active).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            row.addView(YueTheme.text(context, fmtMs(ch.startSec * 1000L), 11f, if (active) YuePlayerPalette.inkOnAccent(accentOnDark) else Color.parseColor("#D9FFFFFF"), medium = true).apply {
                fontFeatureSettings = "tnum"
                background = YueTheme.rounded(if (active) accentOnDark else Color.parseColor("#1DFFFFFF"), 10f, context)
                setPadding(YueTheme.dp(context, 8f), YueTheme.dp(context, 3f), YueTheme.dp(context, 8f), YueTheme.dp(context, 3f))
            }, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                marginStart = YueTheme.dp(context, 8f)
            })
            bodyCol.addView(row)
        }
    }

    private fun buildAbPage(snap: Snapshot) {
        addSwitchRow(context.getString(R.string.fs_opt_loop), snap.loop) {
            currentSnap = currentSnap?.copy(loop = it)
            callbacks.onSetLoop(it)
        }
        bodyCol.addView(divider())
        val aText = if (snap.abStartMs >= 0L) fmtMs(snap.abStartMs) else "--:--"
        val bText = if (snap.abEndMs >= 0L) fmtMs(snap.abEndMs) else "--:--"
        val summaryCard = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = YueTheme.rounded(Color.parseColor("#14FFFFFF"), 14f, context, Color.parseColor("#1AFFFFFF"), 0.8f)
            setPadding(YueTheme.dp(context, 12f), YueTheme.dp(context, 11f), YueTheme.dp(context, 12f), YueTheme.dp(context, 11f))
            addView(YueTheme.text(context, "A: $aText", 13.5f, if (snap.abStartMs >= 0L) accentOnDark else Color.parseColor("#B8FFFFFF"), medium = true).apply {
                fontFeatureSettings = "tnum"
            })
            addView(YueTheme.text(context, "   \u2022   ", 12f, Color.parseColor("#66FFFFFF")))
            addView(YueTheme.text(context, "B: $bText", 13.5f, if (snap.abEndMs >= 0L) accentOnDark else Color.parseColor("#B8FFFFFF"), medium = true).apply {
                fontFeatureSettings = "tnum"
            })
        }
        bodyCol.addView(summaryCard, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            topMargin = YueTheme.dp(context, 6f)
            bottomMargin = YueTheme.dp(context, 10f)
        })
        val gap = YueTheme.dp(context, 8f)
        val btnRow = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        btnRow.addView(makePill(context.getString(R.string.fs_ab_set_a), snap.abStartMs >= 0L, tall = true) {
            callbacks.onSetAbPoint(true)
            dismiss()
        }, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = gap })
        btnRow.addView(makePill(context.getString(R.string.fs_ab_set_b), snap.abEndMs >= 0L, tall = true) {
            callbacks.onSetAbPoint(false)
            dismiss()
        }, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        bodyCol.addView(btnRow)
        if (snap.abStartMs >= 0L || snap.abEndMs >= 0L) {
            bodyCol.addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER
                setPadding(0, YueTheme.dp(context, 10f), 0, 0)
                addView(YueTheme.text(context, context.getString(R.string.fs_ab_clear), 12.5f, Color.parseColor("#D9FFFFFF"), medium = true).apply {
                    background = YueTheme.rounded(Color.parseColor("#1DFFFFFF"), 14f, context, Color.parseColor("#24FFFFFF"), 0.8f)
                    setPadding(YueTheme.dp(context, 18f), YueTheme.dp(context, 7f), YueTheme.dp(context, 18f), YueTheme.dp(context, 7f))
                    setOnClickListener {
                        callbacks.onClearAb()
                        dismiss()
                    }
                })
            })
        }
    }

    private fun buildTimerPage(snap: Snapshot) {
        if (snap.sleepTimerMin > 0) {
            bodyCol.addView(YueTheme.text(context, "${snap.sleepRemainingMin.coerceAtLeast(1)}m", 13f, accentOnDark, medium = true).apply {
                gravity = Gravity.CENTER
                setPadding(0, YueTheme.dp(context, 2f), 0, YueTheme.dp(context, 8f))
            })
        } else {
            bodyCol.addView(View(context), LinearLayout.LayoutParams(1, YueTheme.dp(context, 6f)))
        }
        val opts = listOf(
            0 to context.getString(R.string.fs_opt_timer_off),
            15 to "15m",
            30 to "30m",
            45 to "45m",
            60 to "60m",
            -1 to context.getString(R.string.fs_opt_timer_end)
        )
        addPillGrid(opts.size, cols = 3, vGapDp = 8f, hGapDp = 6f) { idx ->
            val (m, lbl) = opts[idx]
            makePill(lbl, snap.sleepTimerMin == m, tall = true) {
                currentSnap = currentSnap?.copy(sleepTimerMin = m, sleepRemainingMin = if (m > 0) m else 0)
                callbacks.onSetSleepTimer(m)
                dismiss()
            }
        }
    }

    private fun buildDisplayPage(snap: Snapshot) {
        addActionRow(YueIcons.ROTATE, context.getString(R.string.fs_ctrl_rotate), null) { callbacks.onRotate() }
        addSwitchRow(context.getString(R.string.fs_auto_rotate_title), snap.autoRotateEnabled) {
            currentSnap = currentSnap?.copy(autoRotateEnabled = it)
            callbacks.onSetAutoRotate(it)
        }
        addSwitchRow(context.getString(R.string.video_gestures_title), snap.gesturesEnabled) {
            currentSnap = currentSnap?.copy(gesturesEnabled = it)
            callbacks.onSetGesturesEnabled(it)
        }
        addActionRow(
            YueIcons.EXTERNAL,
            context.getString(R.string.fs_ctrl_native_ui),
            null,
            sub = context.getString(R.string.fs_opt_native_desc)
        ) {
            dismiss()
            callbacks.onUseNativeUi()
        }
        bodyCol.addView(divider())
        addSectionLabel(context.getString(R.string.fs_opt_stats))
        val res = if (snap.videoW > 0 && snap.videoH > 0) "${snap.videoW}x${snap.videoH}" else "--"
        val bufSec = if (snap.bufEndMs > snap.posMs) "${(snap.bufEndMs - snap.posMs) / 1000L}s" else "0s"
        val hostStr = snap.hostLabel.ifBlank { "--" }
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = YueTheme.rounded(Color.parseColor("#12FFFFFF"), 14f, context, Color.parseColor("#18FFFFFF"), 0.8f)
            setPadding(YueTheme.dp(context, 12f), YueTheme.dp(context, 10f), YueTheme.dp(context, 12f), YueTheme.dp(context, 10f))
        }
        fun statPair(k1: String, v1: String, k2: String, v2: String) = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            fun cell(k: String, v: String) = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(YueTheme.text(context, k, 10.5f, Color.parseColor("#8EFFFFFF")))
                addView(YueTheme.text(context, v, 12.5f, Color.WHITE, medium = true).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    fontFeatureSettings = "tnum"
                })
            }
            addView(cell(k1, v1), LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            addView(cell(k2, v2), LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        }
        card.addView(statPair("Video", res, "Buffer", bufSec), LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = YueTheme.dp(context, 8f)
        })
        card.addView(statPair("Speed", speedLabel(snap.speed) + if (snap.loop) " (loop)" else "", "Host", hostStr))
        bodyCol.addView(card)
    }

    // ---- Shared compact primitives ----

    private fun makeTile(iconPath: String, labelRes: Int, active: Boolean, onClick: () -> Unit): LinearLayout {
        val fill = if (active) YueTheme.withAlpha(accentOnDark, 56) else Color.parseColor("#18FFFFFF")
        val stroke = if (active) YueTheme.withAlpha(accentOnDark, 150) else Color.parseColor("#14FFFFFF")
        val tint = if (active) accentOnDark else Color.parseColor("#E6FFFFFF")
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = YueTheme.rounded(fill, 14f, context, stroke, 0.85f)
            setPadding(YueTheme.dp(context, 4f), YueTheme.dp(context, 8f), YueTheme.dp(context, 4f), YueTheme.dp(context, 7f))
            setOnClickListener { onClick() }
            addView(ImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER
                setImageDrawable(YueIcons.stroke(context, iconPath, tint, 18.5f))
            }, LinearLayout.LayoutParams(YueTheme.dp(context, 24f), YueTheme.dp(context, 24f)).apply {
                bottomMargin = YueTheme.dp(context, 4f)
            })
            addView(YueTheme.text(context, context.getString(labelRes), 10.5f, tint, medium = active).apply {
                gravity = Gravity.CENTER
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
        }
    }

    private fun tileLp(endMarginPx: Int) = LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
        marginEnd = endMarginPx
    }

    private fun divider() = View(context).apply {
        setBackgroundColor(Color.parseColor("#1CFFFFFF"))
        layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, YueTheme.dp(context, 1f)).apply {
            topMargin = YueTheme.dp(context, 4f)
            bottomMargin = YueTheme.dp(context, 4f)
        }
    }

    private fun addRadioRow(label: String, active: Boolean, onClick: () -> Unit) {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = YueTheme.ripple(
                context,
                if (active) YueTheme.withAlpha(accentOnDark, 38) else Color.TRANSPARENT,
                12f, true
            )
            setPadding(YueTheme.dp(context, 10f), YueTheme.dp(context, 9f), YueTheme.dp(context, 10f), YueTheme.dp(context, 9f))
            setOnClickListener { onClick() }
        }
        row.addView(YueTheme.text(context, label, 13.5f, if (active) accentOnDark else Color.WHITE, medium = active).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        if (active) {
            row.addView(ImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER
                setImageDrawable(YueIcons.stroke(context, YueIcons.CHECK, accentOnDark, 18f))
            }, LinearLayout.LayoutParams(YueTheme.dp(context, 22f), YueTheme.dp(context, 22f)))
        } else {
            row.addView(View(context).apply {
                background = YueTheme.rounded(Color.TRANSPARENT, 9f, context, Color.parseColor("#38FFFFFF"), 1.2f)
            }, LinearLayout.LayoutParams(YueTheme.dp(context, 16f), YueTheme.dp(context, 16f)).apply {
                marginEnd = YueTheme.dp(context, 3f)
            })
        }
        bodyCol.addView(row)
    }

    private fun addNavRow(iconPath: String, label: String, value: String, highlight: Boolean = false, onClick: () -> Unit) {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = YueTheme.ripple(context, Color.TRANSPARENT, 12f, true)
            setPadding(YueTheme.dp(context, 6f), YueTheme.dp(context, 8f), YueTheme.dp(context, 4f), YueTheme.dp(context, 8f))
            setOnClickListener { onClick() }
        }
        row.addView(ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(context, iconPath, if (highlight) accentOnDark else Color.parseColor("#D9FFFFFF"), 18f))
        }, LinearLayout.LayoutParams(YueTheme.dp(context, 24f), YueTheme.dp(context, 24f)).apply {
            marginEnd = YueTheme.dp(context, 10f)
        })
        row.addView(YueTheme.text(context, label, 13.5f, Color.WHITE).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        if (value.isNotBlank()) {
            row.addView(YueTheme.text(context, value, 12f, if (highlight) accentOnDark else Color.parseColor("#A8FFFFFF"), medium = highlight).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                maxWidth = YueTheme.dp(context, 132f)
                setPadding(YueTheme.dp(context, 8f), 0, YueTheme.dp(context, 2f), 0)
            })
        }
        row.addView(ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(context, YueIcons.CHEVRON_RIGHT, Color.parseColor("#80FFFFFF"), 15f))
        }, LinearLayout.LayoutParams(YueTheme.dp(context, 18f), YueTheme.dp(context, 18f)))
        bodyCol.addView(row)
    }

    private fun addSectionLabel(text: String) {
        bodyCol.addView(YueTheme.text(context, text, 11.5f, accentOnDark, medium = true),
            LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = YueTheme.dp(context, 6f)
                bottomMargin = YueTheme.dp(context, 6f)
            })
    }

    private fun addSwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(YueTheme.dp(context, 4f), YueTheme.dp(context, 6f), 0, YueTheme.dp(context, 6f))
        }
        row.addView(YueTheme.text(context, label, 13.5f, Color.WHITE).apply { maxLines = 2 },
            LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        row.addView(Switch(context).apply {
            isChecked = checked
            YueTheme.tintSwitch(this, palette.copy(accent = accentOnDark))
            setOnCheckedChangeListener { _, isChecked -> onChange(isChecked) }
        })
        bodyCol.addView(row)
    }

    private fun addActionRow(
        iconPath: String,
        label: String,
        trailing: String?,
        sub: String? = null,
        highlight: Boolean = false,
        onClick: () -> Unit
    ) {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = YueTheme.ripple(
                context,
                if (highlight) YueTheme.withAlpha(accentOnDark, 38) else Color.TRANSPARENT,
                12f, true
            )
            setPadding(YueTheme.dp(context, 8f), YueTheme.dp(context, 9f), YueTheme.dp(context, 8f), YueTheme.dp(context, 9f))
            setOnClickListener { onClick() }
        }
        row.addView(ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(context, iconPath, if (highlight) accentOnDark else Color.parseColor("#D9FFFFFF"), 18f))
        }, LinearLayout.LayoutParams(YueTheme.dp(context, 24f), YueTheme.dp(context, 24f)).apply {
            marginEnd = YueTheme.dp(context, 10f)
        })
        val textCol = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        textCol.addView(YueTheme.text(context, label, 13.5f, if (highlight) accentOnDark else Color.WHITE, medium = highlight).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        if (!sub.isNullOrBlank()) {
            textCol.addView(YueTheme.text(context, sub, 11f, Color.parseColor("#A6FFFFFF")).apply { maxLines = 2 })
        }
        row.addView(textCol, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        if (!trailing.isNullOrBlank()) {
            row.addView(YueTheme.text(context, trailing, 11.5f, if (highlight) accentOnDark else Color.parseColor("#B8FFFFFF"), medium = true).apply {
                setPadding(YueTheme.dp(context, 8f), 0, 0, 0)
            })
        }
        bodyCol.addView(row)
    }

    private fun addPillGrid(count: Int, cols: Int, vGapDp: Float, hGapDp: Float, builder: (Int) -> View) {
        val hGap = YueTheme.dp(context, hGapDp)
        val vGap = YueTheme.dp(context, vGapDp)
        var i = 0
        while (i < count) {
            val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
            for (c in 0 until cols) {
                val end = if (c < cols - 1) hGap else 0
                if (i < count) {
                    row.addView(builder(i), LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginEnd = end
                    })
                    i++
                } else {
                    row.addView(View(context), LinearLayout.LayoutParams(0, 1, 1f).apply { marginEnd = end })
                }
            }
            bodyCol.addView(row, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                if (i < count) bottomMargin = vGap
            })
        }
    }

    private fun makeStepperPill(iconPath: String, onClick: () -> Unit): ImageView =
        ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(context, iconPath, Color.WHITE, 18f))
            background = YueTheme.rounded(Color.parseColor("#1DFFFFFF"), 14f, context, Color.parseColor("#24FFFFFF"), 0.8f)
            layoutParams = LinearLayout.LayoutParams(YueTheme.dp(context, 42f), YueTheme.dp(context, 34f))
            setOnClickListener { onClick() }
        }

    private fun makePill(label: String, active: Boolean, tall: Boolean = false, onClick: () -> Unit): TextView =
        YueTheme.text(context, label, 12.5f, Color.WHITE, medium = active).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            val vp = YueTheme.dp(context, if (tall) 12f else 9f)
            setPadding(YueTheme.dp(context, 6f), vp, YueTheme.dp(context, 6f), vp)
            stylePill(this, active)
            setOnClickListener { onClick() }
        }

    private fun stylePill(tv: TextView, active: Boolean) {
        val fill = if (active) accentOnDark else Color.parseColor("#19FFFFFF")
        val stroke = if (active) accentOnDark else Color.parseColor("#18FFFFFF")
        tv.background = YueTheme.rounded(fill, 14f, context, stroke, 0.8f)
        tv.setTextColor(if (active) YuePlayerPalette.inkOnAccent(accentOnDark) else Color.parseColor("#ECFFFFFF"))
    }

    private fun styleSegItem(tv: TextView, active: Boolean) {
        tv.background = if (active) YueTheme.rounded(accentOnDark, 11f, context) else null
        tv.setTextColor(if (active) YuePlayerPalette.inkOnAccent(accentOnDark) else Color.parseColor("#D9FFFFFF"))
    }

    private fun ccSizeLabel(idx: Int): String = context.getString(
        when (idx) {
            0 -> R.string.fs_cc_small
            2 -> R.string.fs_cc_large
            3 -> R.string.fs_cc_xlarge
            else -> R.string.fs_cc_medium
        }
    )

    private fun fitModeLabel(mode: Int): String = context.getString(
        when (mode) {
            1 -> R.string.fs_fit_fill
            2 -> R.string.fs_fit_stretch
            3 -> R.string.fs_fit_16_9
            4 -> R.string.fs_fit_4_3
            5 -> R.string.fs_fit_21_9
            else -> R.string.fs_fit_contain
        }
    )

    private fun speedLabel(rate: Float): String {
        val rounded = kotlin.math.round(rate * 100f) / 100f
        return if (rounded == rounded.toInt().toFloat()) "${rounded.toInt()}.0x" else "${rounded}x"
    }

    private fun fmtMs(ms: Long): String {
        val s = (ms / 1000L).coerceAtLeast(0L)
        val h = s / 3600L
        val m = (s % 3600L) / 60L
        val sec = s % 60L
        return if (h > 0) String.format("%d:%02d:%02d", h, m, sec) else String.format("%02d:%02d", m, sec)
    }
}
