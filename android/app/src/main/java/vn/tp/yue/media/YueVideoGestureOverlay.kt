package vn.tp.yue.media

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Build
import android.text.TextUtils
import android.util.LruCache
import android.view.GestureDetector
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewOutlineProvider
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import vn.tp.yue.R
import vn.tp.yue.data.YuePrefsClient
import vn.tp.yue.ui.YueIcons
import vn.tp.yue.ui.YueMotion
import vn.tp.yue.ui.YueTheme
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Yue Pro Fullscreen Player Overlay — 3-tier calm hierarchy inspired by YouTube / Netflix / VLC /
 * MX Player / NextPlayer, crafted natively in Yue's own palette & motion language:
 * - Top bar: Exit (back), Title + Channel/Host/Quality, MX-style Clock & Battery, PiP, Lock, Download.
 * - Center transport: Prev, Rewind 10s, Play/Pause (with buffering spinner), Forward 10s, Next.
 * - Bottom bar: YuePlayerScrubber (48dp hit zone, 3->6dp, buffer, chapters, A-B, heatmap, 0.25x fine scrub)
 *   above elapsed/total + chapter title, [1.0x], [CC], [Settings], and universal [Exit Fullscreen].
 * - Vertical edge glass pill gauges for brightness & volume; top-center Hold-2x pill; theme-aware options sheet.
 */
class YueVideoGestureOverlay(
    private val activity: Activity,
    private val host: Host
) : FrameLayout(activity) {

    interface Host {
        fun onSeekBySeconds(seconds: Int)
        fun onSeekToSeconds(seconds: Long)
        fun onRequestSeekPreview()
        fun onTogglePlayPause()
        fun getPlaybackPositionMs(): Pair<Long, Long>
        fun queryLivePlaybackMs(onResult: (Long, Long) -> Unit) {
            val p = getPlaybackPositionMs()
            onResult(p.first, p.second)
        }
        fun queryLiveSnapshot(onResult: (posMs: Long, durMs: Long, bufEndMs: Long, buffering: Boolean, muted: Boolean, loop: Boolean, rate: Float) -> Unit) {
            queryLivePlaybackMs { p, d -> onResult(p, d, 0L, false, false, false, -1f) }
        }
        fun onToggleRotation()
        fun onPip()
        fun hasDownloads(): Boolean
        fun onDownload()
        fun showNhacQuanButton(): Boolean = false
        fun onOpenNhacQuan() {}
        fun onSetRate(rate: Float)
        fun onHoldFastPlay(active: Boolean)
        fun onSetCueSafe(safe: Boolean)
        fun onSetFitMode(mode: Int) {}
        fun onExitFullscreen() {}
        fun onToggleCaptions() {}
        fun onSelectCaptionTrack(index: Int) {}
        fun onSetCaptionStyle(sizeIdx: Int, bgEnabled: Boolean) {}
        fun onSetQuality(qualityId: String) {}
        fun onSelectAudioTrack(trackId: String) {}
        fun onRequestPlayerMeta() {}
        fun onSetLoop(loop: Boolean) {}
        fun onSetMuted(muted: Boolean) {}
        fun onPrevVideo() {}
        fun onNextVideo() {}
        fun onCaptureSnapshot() {}
        fun onShareTimestamp(posSec: Long) {}
        fun onSetAutoRotate(enabled: Boolean) {}
        fun isAutoRotateEnabled(): Boolean = true
        fun onSetGesturesEnabled(enabled: Boolean) {}
        fun onSetNativeUi(useNative: Boolean) {}
        fun onBackgroundAudio()
        fun onOpenEq()
        fun onSleepTimerExpired()
    }

    var gesturesEnabled = true

    private val touchSlop = ViewConfiguration.get(activity).scaledTouchSlop.coerceAtLeast(YueTheme.dp(activity, 14f))
    private val longPressMs = 450L
    private var palette: YueTheme.Palette = YueTheme.resolve(activity, false)
    private val audioMgr = activity.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    // ---- Runtime playback & UI state ----
    private var videoView: View? = null
    private var videoW = 16
    private var videoH = 9
    private var currentTitle = ""
    private var currentSub = ""
    private var currentHost = ""
    private var playerMeta = YuePlayerMeta()
    private var isPlaying = true
    private var isBuffering = false
    private var isMuted = false
    private var isLoop = false
    private var livePosMs = 0L
    private var liveDurMs = 0L
    private var liveBufEndMs = 0L
    private var currentRate = 1f
    private var fitMode = 0
    private var fill = false
    private var ccSizeIdx = YuePrefsClient.getInt(activity, KEY_FS_CC_SIZE, 1).coerceIn(0, 3)
    private var ccBgEnabled = YuePrefsClient.getBool(activity, KEY_FS_CC_BG, true)
    private var abStartMs = -1L
    private var abEndMs = -1L
    private var sleepTimerMin = 0 // 0=off, -1=end of video, >0=minutes
    private var sleepTimerEndsAtMs = 0L
    private var useNativeUi = false
    private var locked = false
    private var lockTouchToButton = false
    private var userDraggingSeekBar = false
    private var scrubStartPosMs = 0L
    private var pendingSeekSec = 0
    private var seekBasePosMs = 0L
    private var seekDurMs = 0L
    private var showRemainingTime = false
    private var lastScrubTargetMs = 0L
    private var lastScrubDurMs = 0L
    private var holdArmed = false
    private var pinchStartDist = 0f
    private var pinchScale = 1f
    private var pinchEndedThisTouch = false
    private var startX = 0f
    private var startY = 0f
    private var startBrightness = 0.5f
    private var startVolume = 0
    private var maxVolume = 15
    private var doubleTapAccumSec = 0
    private var tickActive = false
    private var downOnControl = false
    private var mode = Mode.NONE

    private enum class Mode { NONE, BRIGHTNESS, VOLUME, SEEK, HOLD, PINCH, LOCKED }

    // Storyboard cache
    private var storyboardSpec = ""
    private val storyboardSheets = LruCache<String, Bitmap>(4)
    @Volatile private var storyboardFetching = ""
    private val sbExec = Executors.newSingleThreadExecutor()

    private val clockFmt = SimpleDateFormat("HH:mm", Locale.getDefault())

    // ---- Edge HUD & Double-tap ripple ----
    private val edgeHud = YuePlayerEdgeHud(activity)

    private class DoubleTapArcView(ctx: Context) : View(ctx) {
        private var isLeft = true
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x2EFFFFFF
            style = Paint.Style.FILL
        }
        private val oval = RectF()

        fun flash(left: Boolean) {
            isLeft = left
            invalidate()
            animate().cancel()
            alpha = 1f
            visibility = VISIBLE
            animate().alpha(0f).setDuration(420L)
                .setInterpolator(YueMotion.SILK_GLIDE)
                .withEndAction { visibility = GONE }.start()
        }

        override fun onDraw(canvas: Canvas) {
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val arcW = w * 0.44f
            if (isLeft) oval.set(-arcW * 0.45f, -h * 0.12f, arcW, h * 1.12f)
            else oval.set(w - arcW, -h * 0.12f, w + arcW * 0.45f, h * 1.12f)
            canvas.drawOval(oval, paint)
        }
    }

    private val doubleTapArc = DoubleTapArcView(activity).apply { visibility = GONE }

    // ---- Floating Seek Preview Card (clamped above scrubber thumb or centered during horizontal drag) ----
    private val previewImg = ImageView(activity).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        background = YueTheme.rounded(0x33FFFFFF, 10f, activity)
        clipToOutline = true
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, outline: Outline) {
                outline.setRoundRect(0, 0, v.width, v.height, YueTheme.dpF(activity, 10f))
            }
        }
        visibility = GONE
    }
    private val previewTimeTv = YueTheme.text(activity, "", 12.5f, Color.WHITE, medium = true).apply {
        gravity = Gravity.CENTER
    }
    private val previewSubTv = YueTheme.text(activity, "", 10.5f, Color.parseColor("#C8FFFFFF")).apply {
        gravity = Gravity.CENTER
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        visibility = GONE
    }
    private val previewCard = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        val p = YueTheme.dp(activity, 6f)
        setPadding(p, p, p, YueTheme.dp(activity, 7f))
        visibility = GONE
        addView(previewImg, LinearLayout.LayoutParams(YueTheme.dp(activity, 156f), YueTheme.dp(activity, 88f)).apply {
            bottomMargin = YueTheme.dp(activity, 5f)
        })
        addView(previewTimeTv)
        addView(previewSubTv)
    }

    // Small centered toast HUD for quick confirmations (speed, fit mode, lock, double-tap badge)
    private val hudIcon = ImageView(activity).apply {
        scaleType = ImageView.ScaleType.CENTER
        visibility = GONE
    }
    private val hudTv = YueTheme.text(activity, "", 13.5f, Color.WHITE, medium = true).apply {
        gravity = Gravity.CENTER
    }
    private val hudToast = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        setPadding(YueTheme.dp(activity, 16f), YueTheme.dp(activity, 9f), YueTheme.dp(activity, 16f), YueTheme.dp(activity, 9f))
        visibility = GONE
        addView(hudIcon, LinearLayout.LayoutParams(YueTheme.dp(activity, 18f), YueTheme.dp(activity, 18f)).apply {
            marginEnd = YueTheme.dp(activity, 6f)
        })
        addView(hudTv)
    }

    // ---- 3-Tier Control Layer ----
    private val controlsLayer = FrameLayout(activity)
    private val topScrim = View(activity)
    private val bottomScrim = View(activity)

    // Top bar (calm, airy, floating icons without bulky pill wrappers; MX-style clock + battery on landscape)
    private val exitTopBtn = iconBtn(YueIcons.BACK, R.string.fs_ctrl_exit, 21f) {
        tapFeedback(it)
        host.onExitFullscreen()
    }
    private val titleTv = YueTheme.text(activity, "", 14.5f, Color.WHITE, medium = true).apply {
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        setShadowLayer(8f, 0f, 1.5f, Color.parseColor("#E6000000"))
    }
    private val subTv = YueTheme.text(activity, "", 11.5f, Color.parseColor("#CCF0F4F8")).apply {
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        setShadowLayer(6f, 0f, 1f, Color.parseColor("#D9000000"))
        visibility = GONE
    }
    private val titleCol = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(YueTheme.dp(activity, 6f), 0, YueTheme.dp(activity, 8f), 0)
        addView(titleTv)
        addView(subTv)
    }
    private val clockBatteryTv = YueTheme.text(activity, "", 11.5f, Color.parseColor("#D9FFFFFF"), medium = true).apply {
        setPadding(YueTheme.dp(activity, 6f), 0, YueTheme.dp(activity, 6f), 0)
        setShadowLayer(5f, 0f, 1f, Color.parseColor("#CC000000"))
        fontFeatureSettings = "tnum"
    }
    private val pipTopBtn = iconBtn(YueIcons.PIP, R.string.fs_ctrl_pip, 20f) { tapFeedback(it); host.onPip() }
    private val dlTopBtn = iconBtn(YueIcons.DOWNLOAD, R.string.fs_ctrl_download, 20f) { tapFeedback(it); host.onDownload() }
    private val topRow = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        addView(exitTopBtn)
        addView(titleCol, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        addView(clockBatteryTv)
        addView(pipTopBtn)
        addView(dlTopBtn)
    }

    // Center transport cluster
    private val prevBtn = circleBtn(YueIcons.PREV_TRACK, R.string.fs_ctrl_prev, 44f, 20f) {
        tapFeedback(it)
        host.onPrevVideo()
        bumpControls()
    }.apply { visibility = GONE }
    private val rewBtn = makeSkip10Button(isForward = false) {
        tapFeedback(it)
        host.onSeekBySeconds(-10)
        showDoubleTapFeedback(left = true, delta = -10)
        bumpControls()
    }
    private val playPauseIcon = ImageView(activity).apply {
        scaleType = ImageView.ScaleType.CENTER
    }
    private val bufferSpinner = ProgressBar(activity).apply {
        isIndeterminate = true
        visibility = GONE
    }
    private val playPauseBtn = FrameLayout(activity).apply {
        isClickable = true
        isFocusable = true
        val sz = YueTheme.dp(activity, 68f)
        layoutParams = LinearLayout.LayoutParams(sz, sz)
        addView(playPauseIcon, LayoutParams(sz, sz, Gravity.CENTER))
        addView(bufferSpinner, LayoutParams(YueTheme.dp(activity, 34f), YueTheme.dp(activity, 34f), Gravity.CENTER))
        setOnClickListener {
            tapFeedback(this)
            togglePlayPauseUi()
            bumpControls()
        }
    }
    private val fwdBtn = makeSkip10Button(isForward = true) {
        tapFeedback(it)
        host.onSeekBySeconds(10)
        showDoubleTapFeedback(left = false, delta = 10)
        bumpControls()
    }
    private val nextBtn = circleBtn(YueIcons.NEXT_TRACK, R.string.fs_ctrl_next, 44f, 20f) {
        tapFeedback(it)
        host.onNextVideo()
        bumpControls()
    }.apply { visibility = GONE }
    private val centerRow = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        val gap = YueTheme.dp(activity, 22f)
        addView(prevBtn, LinearLayout.LayoutParams(YueTheme.dp(activity, 44f), YueTheme.dp(activity, 44f)).apply { marginEnd = gap })
        addView(rewBtn)
        addView(playPauseBtn, LinearLayout.LayoutParams(YueTheme.dp(activity, 68f), YueTheme.dp(activity, 68f)).apply {
            marginStart = YueTheme.dp(activity, 30f)
            marginEnd = YueTheme.dp(activity, 30f)
        })
        addView(fwdBtn)
        addView(nextBtn, LinearLayout.LayoutParams(YueTheme.dp(activity, 44f), YueTheme.dp(activity, 44f)).apply { marginStart = gap })
    }

    // Bottom bar (2-row symmetrical thumb zone: [cur -- scrubber -- dur/rem] above [Lock Rotate Mute | 1.0x CC Options ExitFS])
    private val scrubber: YuePlayerScrubber = YuePlayerScrubber(activity).apply {
        listener = object : YuePlayerScrubber.Listener {
            override fun onScrubStart() {
                userDraggingSeekBar = true
                removeCallbacks(hideControlsRunnable)
                scrubStartPosMs = livePosMs
                host.queryLiveSnapshot { p, d, b, _, _, _, _ ->
                    if (p >= 0L) {
                        livePosMs = p
                        if (userDraggingSeekBar) scrubStartPosMs = p
                    }
                    if (d > 0L) liveDurMs = d
                    if (b > 0L) liveBufEndMs = b
                }
            }

            override fun onScrubChange(progressFrac: Float, thumbX: Float, fineMode: Boolean) {
                if (liveDurMs <= 0L) return
                val targetMs = (progressFrac.toDouble() * liveDurMs.toDouble()).toLong().coerceIn(0L, liveDurMs)
                val deltaSec = ((targetMs - scrubStartPosMs) / 1000L).toInt()
                timeCurTv.text = formatMs(targetMs)
                timeDurTv.text = if (showRemainingTime) "-${formatMs((liveDurMs - targetMs).coerceAtLeast(0L))}" else formatMs(liveDurMs)
                val sub = when {
                    fineMode -> activity.getString(R.string.fs_fine_scrub)
                    else -> chapterTitleAt(targetMs / 1000L)
                }
                val sLoc = IntArray(2)
                val pLoc = IntArray(2)
                this@apply.getLocationOnScreen(sLoc)
                this@YueVideoGestureOverlay.getLocationOnScreen(pLoc)
                val anchorX = (sLoc[0] - pLoc[0]) + thumbX
                showPreviewCard(targetMs, deltaSec, sub, anchorX = anchorX, aboveBottomBar = true)
                maybeShowStoryboardThumb(targetMs, liveDurMs)
            }

            override fun onScrubEnd(progressFrac: Float, cancelled: Boolean) {
                userDraggingSeekBar = false
                hidePreviewCardSoon(220L)
                if (!cancelled && liveDurMs > 0L) {
                    val targetMs = (progressFrac.toDouble() * liveDurMs.toDouble()).toLong().coerceIn(0L, liveDurMs)
                    val deltaSec = ((targetMs - scrubStartPosMs) / 1000L).toInt()
                    if (deltaSec != 0) {
                        host.onSeekBySeconds(deltaSec)
                        livePosMs = targetMs
                    }
                }
                updateTimeRow()
                bumpControls()
            }
        }
    }
    private val chapterTv = YueTheme.text(activity, "", 11.5f, Color.parseColor("#E0F2F7"), medium = true).apply {
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        setPadding(YueTheme.dp(activity, 12f), 0, YueTheme.dp(activity, 12f), YueTheme.dp(activity, 2f))
        setShadowLayer(4f, 0f, 1f, Color.parseColor("#CC000000"))
        visibility = GONE
        setOnClickListener { openOptionsSheet(focusSpeed = false) }
    }
    private val timeCurTv = YueTheme.text(activity, "00:00", 12f, Color.WHITE, medium = true).apply {
        setShadowLayer(4f, 0f, 1f, Color.parseColor("#CC000000"))
        fontFeatureSettings = "tnum"
        gravity = Gravity.END or Gravity.CENTER_VERTICAL
        minWidth = YueTheme.dp(activity, 44f)
    }
    private val timeDurTv = YueTheme.text(activity, "00:00", 12f, Color.parseColor("#D6FFFFFF"), medium = true).apply {
        setShadowLayer(4f, 0f, 1f, Color.parseColor("#CC000000"))
        fontFeatureSettings = "tnum"
        gravity = Gravity.START or Gravity.CENTER_VERTICAL
        minWidth = YueTheme.dp(activity, 44f)
        setOnClickListener {
            tapFeedback(it)
            showRemainingTime = !showRemainingTime
            updateTimeRow()
            bumpControls()
        }
    }
    private val scrubberRow = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(YueTheme.dp(activity, 8f), 0, YueTheme.dp(activity, 8f), 0)
        addView(timeCurTv, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            marginEnd = YueTheme.dp(activity, 4f)
        })
        addView(scrubber, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        addView(timeDurTv, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            marginStart = YueTheme.dp(activity, 4f)
        })
    }
    private val lockBotBtn = iconBtn(YueIcons.UNLOCK, R.string.fs_ctrl_lock, 19f) {
        tapFeedback(it)
        toggleLock()
    }
    private val rotateBotBtn = iconBtn(YueIcons.ROTATE, R.string.fs_ctrl_rotate, 19f) {
        tapFeedback(it)
        host.onToggleRotation()
        bumpControls()
    }
    private val muteBotBtn = iconBtn(YueIcons.VOLUME, R.string.fs_ctrl_mute, 19.5f) {
        tapFeedback(it)
        isMuted = !isMuted
        renderMuteButton()
        host.onSetMuted(isMuted)
        showToast(activity.getString(if (isMuted) R.string.fs_hud_muted else R.string.fs_hud_unmuted), 800L)
        bumpControls()
    }
    private val speedChip = YueTheme.text(activity, "1.0x", 11.5f, Color.WHITE, medium = true).apply {
        gravity = Gravity.CENTER
        setPadding(YueTheme.dp(activity, 10f), YueTheme.dp(activity, 5f), YueTheme.dp(activity, 10f), YueTheme.dp(activity, 5f))
        setOnClickListener {
            tapFeedback(it)
            openOptionsSheet(focusSpeed = true)
        }
    }
    private val ccChip = YueTheme.text(activity, "CC", 11.5f, Color.WHITE, medium = true).apply {
        gravity = Gravity.CENTER
        contentDescription = activity.getString(R.string.fs_ctrl_cc)
        setPadding(YueTheme.dp(activity, 10f), YueTheme.dp(activity, 5f), YueTheme.dp(activity, 10f), YueTheme.dp(activity, 5f))
        setOnClickListener {
            tapFeedback(it)
            host.onToggleCaptions()
            postDelayed({ host.onRequestPlayerMeta() }, 200L)
            showToast(activity.getString(R.string.fs_hud_cc_toggle), 800L)
            bumpControls()
        }
    }
    private val settingsBotBtn = iconBtn(YueIcons.SLIDERS, R.string.fs_ctrl_options, 19.5f) {
        tapFeedback(it)
        openOptionsSheet(focusSpeed = false)
    }
    private val fsExitBotBtn = iconBtn(YueIcons.FS_EXIT, R.string.fs_ctrl_exit, 20.5f) {
        tapFeedback(it)
        host.onExitFullscreen()
    }
    private val bottomControlsRow = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(YueTheme.dp(activity, 6f), 0, YueTheme.dp(activity, 6f), YueTheme.dp(activity, 2f))
        addView(lockBotBtn)
        addView(rotateBotBtn)
        addView(muteBotBtn)
        addView(View(activity), LinearLayout.LayoutParams(0, 1, 1f))
        addView(speedChip, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            marginEnd = YueTheme.dp(activity, 6f)
        })
        addView(ccChip, LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
            marginEnd = YueTheme.dp(activity, 2f)
        })
        addView(settingsBotBtn)
        addView(fsExitBotBtn)
    }
    private val bottomCol = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(YueTheme.dp(activity, 8f), 0, YueTheme.dp(activity, 8f), YueTheme.dp(activity, 8f))
        addView(chapterTv, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(scrubberRow, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(bottomControlsRow, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    // Minimal locked pill (shown on left edge ONLY when screen is locked)
    private val lockFloatingPill = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        val p = YueTheme.dp(activity, 6f)
        setPadding(p, p, YueTheme.dp(activity, 12f), p)
        visibility = GONE
        addView(ImageView(activity).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(activity, YueIcons.LOCK, Color.WHITE, 19f))
        }, LinearLayout.LayoutParams(YueTheme.dp(activity, 32f), YueTheme.dp(activity, 32f)))
        addView(YueTheme.text(activity, activity.getString(R.string.fs_ctrl_unlock), 12f, Color.WHITE, medium = true).apply {
            setPadding(YueTheme.dp(activity, 4f), 0, 0, 0)
        })
        setOnClickListener {
            tapFeedback(this)
            toggleLock()
        }
    }

    // Minimal escape pill shown ONLY when the user switched to site-native UI
    private val nativeModePill = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        val p = YueTheme.dp(activity, 4f)
        setPadding(p, p, YueTheme.dp(activity, 12f), p)
        visibility = GONE
        addView(circleBtn(YueIcons.BACK, R.string.fs_ctrl_exit, 34f, 17f) {
            tapFeedback(it)
            host.onExitFullscreen()
        })
        addView(YueTheme.text(activity, activity.getString(R.string.fs_ctrl_yue_ui), 12f, Color.WHITE, medium = true).apply {
            setPadding(YueTheme.dp(activity, 8f), 0, YueTheme.dp(activity, 2f), 0)
            setOnClickListener {
                tapFeedback(it)
                setNativeUiMode(false, notify = true)
            }
        })
    }

    // Unified Yue-themed Options Sheet
    private val optionsSheet = YuePlayerOptionsSheet(activity, object : YuePlayerOptionsSheet.Callbacks {
        override fun onSelectQuality(qualityId: String) {
            host.onSetQuality(qualityId)
            showToast(if (qualityId == "auto") activity.getString(R.string.fs_opt_quality_auto) else qualityId, 900L)
        }
        override fun onSelectAudioTrack(trackId: String) {
            host.onSelectAudioTrack(trackId)
            val lbl = playerMeta.audioTracks.firstOrNull { it.id == trackId }?.label.orEmpty()
            if (lbl.isNotBlank()) showToast(lbl, 950L)
            postDelayed({ host.onRequestPlayerMeta() }, 300L)
        }
        override fun onOpenNativeQuality() {
            setNativeUiMode(true, notify = true)
        }
        override fun onSelectSpeed(rate: Float) {
            currentRate = rate
            speedChip.text = speedLabel(rate)
            host.onSetRate(rate)
        }
        override fun onSelectFitMode(mode: Int) {
            fitMode = mode
            fill = mode == 1
            host.onSetFitMode(mode)
            val lbl = when (mode) {
                1 -> R.string.fs_fit_fill
                2 -> R.string.fs_fit_stretch
                3 -> R.string.fs_fit_16_9
                4 -> R.string.fs_fit_4_3
                5 -> R.string.fs_fit_21_9
                else -> R.string.fs_fit_contain
            }
            showToast(activity.getString(lbl), 850L)
        }
        override fun onToggleCaptions() {
            host.onToggleCaptions()
            postDelayed({ host.onRequestPlayerMeta() }, 200L)
        }
        override fun onSelectCaptionTrack(index: Int) {
            host.onSelectCaptionTrack(index)
            postDelayed({ host.onRequestPlayerMeta() }, 200L)
        }
        override fun onSetCaptionStyle(sizeIdx: Int, bgEnabled: Boolean) {
            ccSizeIdx = sizeIdx.coerceIn(0, 3)
            ccBgEnabled = bgEnabled
            YuePrefsClient.putInt(activity, KEY_FS_CC_SIZE, ccSizeIdx)
            YuePrefsClient.putBool(activity, KEY_FS_CC_BG, ccBgEnabled)
            host.onSetCaptionStyle(ccSizeIdx, ccBgEnabled)
        }
        override fun onSetLoop(loop: Boolean) {
            isLoop = loop
            host.onSetLoop(loop)
            showToast(activity.getString(if (loop) R.string.fs_hud_loop_on else R.string.fs_hud_loop_off), 850L)
        }
        override fun onSetAbPoint(isStart: Boolean) {
            if (isStart) {
                abStartMs = livePosMs.coerceAtLeast(0L)
                if (abEndMs in 0..abStartMs) abEndMs = -1L
                showToast("A: ${formatMs(abStartMs)}", 900L)
            } else if (abStartMs >= 0L && livePosMs > abStartMs + 500L) {
                abEndMs = livePosMs
                showToast("B: ${formatMs(abEndMs)}", 900L)
            } else {
                abStartMs = (livePosMs - 5_000L).coerceAtLeast(0L)
                abEndMs = livePosMs
                showToast("A-B: ${formatMs(abStartMs)} - ${formatMs(abEndMs)}", 1000L)
            }
            scrubber.setAbRepeat(abStartMs, abEndMs)
        }
        override fun onClearAb() {
            abStartMs = -1L
            abEndMs = -1L
            scrubber.setAbRepeat(-1L, -1L)
        }
        override fun onSeekChapter(startSec: Long) {
            host.onSeekToSeconds(startSec)
            livePosMs = startSec * 1000L
            updateTimeRow()
        }
        override fun onSetMuted(muted: Boolean) {
            isMuted = muted
            renderMuteButton()
            host.onSetMuted(muted)
            showToast(activity.getString(if (muted) R.string.fs_hud_muted else R.string.fs_hud_unmuted), 850L)
        }
        override fun onOpenEq() = host.onOpenEq()
        override fun onBackgroundAudio() = host.onBackgroundAudio()
        override fun onSetSleepTimer(minutes: Int) {
            setSleepTimer(minutes)
        }
        override fun onCaptureSnapshot() = host.onCaptureSnapshot()
        override fun onShareTimestamp() = host.onShareTimestamp((livePosMs / 1000L).coerceAtLeast(0L))
        override fun onDownload() = host.onDownload()
        override fun onOpenNhacQuan() = host.onOpenNhacQuan()
        override fun onRotate() = host.onToggleRotation()
        override fun onSetAutoRotate(enabled: Boolean) = host.onSetAutoRotate(enabled)
        override fun onSetGesturesEnabled(enabled: Boolean) {
            gesturesEnabled = enabled
            host.onSetGesturesEnabled(enabled)
        }
        override fun onUseNativeUi() = setNativeUiMode(true, notify = true)
        override fun onDismissed() {
            if (videoView != null && !useNativeUi && !locked) bumpControls()
        }
    })

    // ---- Runnables ----
    private val hideToastRunnable = Runnable { hudToast.visibility = GONE }
    private val hidePreviewRunnable = Runnable { previewCard.visibility = GONE }
    private val hideControlsRunnable = Runnable { setControlsShown(false) }
    private val holdRunnable = Runnable { startHold() }
    private val clearDoubleTapRunnable = Runnable { doubleTapAccumSec = 0 }
    private val sleepTimerRunnable = Runnable {
        sleepTimerMin = 0
        host.onSleepTimerExpired()
        showToast(activity.getString(R.string.fs_sleep_timer_done), 1600L)
    }
    private val tickRunnable = object : Runnable {
        override fun run() {
            if (!tickActive || videoView == null || useNativeUi) {
                tickActive = false
                return
            }
            if (controlsLayer.visibility == VISIBLE && !locked) {
                updateClockAndBattery()
            }
            if (!userDraggingSeekBar) {
                host.queryLiveSnapshot { p, d, b, bfg, muted, loop, rate ->
                    if (videoView == null) return@queryLiveSnapshot
                    if (p >= 0L) livePosMs = p
                    if (d > 0L) liveDurMs = d
                    if (b >= 0L) liveBufEndMs = b
                    isMuted = muted
                    renderMuteButton()
                    isLoop = loop
                    if (rate in 0.25f..4f && mode != Mode.HOLD) {
                        currentRate = rate
                        speedChip.text = speedLabel(rate)
                    }
                    setBuffering(bfg)
                    if (!userDraggingSeekBar) updateTimeRow()
                    // A-B repeat enforcement
                    if (abStartMs >= 0L && abEndMs > abStartMs && livePosMs >= abEndMs) {
                        host.onSeekToSeconds(abStartMs / 1000L)
                        livePosMs = abStartMs
                    }
                    // End-of-video sleep timer
                    if (sleepTimerMin == -1 && liveDurMs > 2_000L && livePosMs >= liveDurMs - 1_200L) {
                        sleepTimerMin = 0
                        host.onSleepTimerExpired()
                        showToast(activity.getString(R.string.fs_sleep_timer_done), 1600L)
                    }
                }
            }
            postDelayed(this, if (abEndMs > 0L || sleepTimerMin == -1) 500L else 1000L)
        }
    }

    private val doubleTapDetector = GestureDetector(
        activity,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                if (videoView == null || useNativeUi || optionsSheet.visibility == VISIBLE) return false
                if (locked) {
                    pulseLockPill()
                    return true
                }
                if (isAnyControlHit(e)) return false
                setControlsShown(controlsLayer.visibility != VISIBLE)
                return true
            }

            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (!gesturesEnabled || locked || videoView == null || useNativeUi || optionsSheet.visibility == VISIBLE) return false
                if (isAnyControlHit(e)) return false
                val w = width.coerceAtLeast(1).toFloat()
                if (e.x in (w * 0.36f)..(w * 0.64f)) {
                    cancelHoldTimer()
                    togglePlayPauseUi()
                    performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                    return true
                }
                val delta = if (e.x < w * 0.36f) -10 else 10
                cancelHoldTimer()
                host.onSeekBySeconds(delta)
                showDoubleTapFeedback(left = delta < 0, delta = delta)
                performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
                return true
            }
        }
    )

    init {
        val m = YueTheme.dp(activity, 12f)
        controlsLayer.addView(topScrim, LayoutParams(LayoutParams.MATCH_PARENT, YueTheme.dp(activity, 116f), Gravity.TOP))
        controlsLayer.addView(bottomScrim, LayoutParams(LayoutParams.MATCH_PARENT, YueTheme.dp(activity, 134f), Gravity.BOTTOM))
        controlsLayer.addView(topRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.TOP).apply {
            setMargins(m, YueTheme.dp(activity, 8f), m, 0)
        })
        controlsLayer.addView(centerRow, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        controlsLayer.addView(bottomCol, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM).apply {
            setMargins(YueTheme.dp(activity, 4f), 0, YueTheme.dp(activity, 4f), YueTheme.dp(activity, 2f))
        })
        controlsLayer.visibility = GONE
        controlsLayer.alpha = 0f
        controlsLayer.setOnApplyWindowInsetsListener { v, insets ->
            var l = 0; var t = 0; var r = 0; var b = 0
            if (Build.VERSION.SDK_INT >= 30) {
                val c = insets.getInsets(WindowInsets.Type.displayCutout())
                l = c.left; t = c.top; r = c.right; b = c.bottom
            } else if (Build.VERSION.SDK_INT >= 28) {
                insets.displayCutout?.let { dc ->
                    l = dc.safeInsetLeft; t = dc.safeInsetTop; r = dc.safeInsetRight; b = dc.safeInsetBottom
                }
            }
            v.setPadding(l, t, r, b)
            nativeModePill.translationY = t.toFloat()
            lockFloatingPill.translationX = l.toFloat()
            insets
        }

        addView(doubleTapArc, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(controlsLayer, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(edgeHud, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(previewCard, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.START))
        addView(hudToast, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        addView(lockFloatingPill, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM or Gravity.START).apply {
            marginStart = YueTheme.dp(activity, 16f)
            bottomMargin = YueTheme.dp(activity, 16f)
        })
        addView(nativeModePill, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
            topMargin = YueTheme.dp(activity, 10f)
        })
        addView(optionsSheet, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        applyPalette(palette)
        adaptForOrientation(resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        adaptForOrientation(newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE)
    }

    private fun adaptForOrientation(landscape: Boolean) {
        clockBatteryTv.visibility = if (landscape) VISIBLE else GONE
        muteBotBtn.visibility = if (landscape) VISIBLE else GONE
        val centerGap = YueTheme.dp(activity, if (landscape) 34f else 22f)
        (playPauseBtn.layoutParams as? LinearLayout.LayoutParams)?.let {
            it.marginStart = centerGap
            it.marginEnd = centerGap
            playPauseBtn.layoutParams = it
        }
    }

    fun applyPalette(newPalette: YueTheme.Palette) {
        palette = newPalette
        val accentDark = YuePlayerPalette.accentOnDark(palette.accent)
        val tintBase = YuePlayerPalette.obsidianGlass(palette, 255)
        val pillFill = YueTheme.withAlpha(tintBase, 208)
        val accentRim = YueTheme.withAlpha(accentDark, 108)
        val softRim = Color.parseColor("#30FFFFFF")

        topScrim.background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(YueTheme.withAlpha(tintBase, 224), YueTheme.withAlpha(tintBase, 112), Color.TRANSPARENT)
        )
        bottomScrim.background = GradientDrawable(
            GradientDrawable.Orientation.BOTTOM_TOP,
            intArrayOf(YueTheme.withAlpha(tintBase, 228), YueTheme.withAlpha(tintBase, 122), Color.TRANSPARENT)
        )
        rewBtn.background = YueTheme.rounded(pillFill, 26f, activity, softRim, 0.85f)
        fwdBtn.background = YueTheme.rounded(pillFill, 26f, activity, softRim, 0.85f)
        prevBtn.background = YueTheme.rounded(pillFill, 22f, activity, softRim, 0.85f)
        nextBtn.background = YueTheme.rounded(pillFill, 22f, activity, softRim, 0.85f)
        playPauseBtn.background = YueTheme.rounded(YueTheme.withAlpha(tintBase, 218), 34f, activity, accentRim, 1.35f)
        bufferSpinner.indeterminateTintList = ColorStateList.valueOf(accentDark)
        previewCard.background = YueTheme.rounded(YueTheme.withAlpha(tintBase, 236), 14f, activity, accentRim, 1.0f)
        hudToast.background = YueTheme.rounded(YueTheme.withAlpha(tintBase, 228), 18f, activity, accentRim, 0.9f)
        lockFloatingPill.background = YueTheme.rounded(pillFill, 22f, activity, accentRim, 1.0f)
        nativeModePill.background = YueTheme.rounded(pillFill, 22f, activity, accentRim, 1.0f)
        speedChip.background = YueTheme.rounded(Color.parseColor("#2EFFFFFF"), 12f, activity, softRim, 0.7f)
        updateCcChipStyle()
        renderMuteButton()
        scrubber.applyPalette(palette)
        edgeHud.applyPalette(palette)
        optionsSheet.applyPalette(palette)
        renderPlayPauseIcon()
    }

    // ---- External state updates from YueBrowserActivity ----

    fun setYouTubeMeta(spec: String, heatmap: FloatArray) {
        if (spec.isNotBlank()) storyboardSpec = spec
        scrubber.setHeatmap(heatmap)
    }

    fun setPlayerMeta(meta: YuePlayerMeta) {
        playerMeta = meta
        scrubber.setChapters(meta.chapters)
        prevBtn.visibility = if (meta.hasPrev) VISIBLE else GONE
        nextBtn.visibility = if (meta.hasNext) VISIBLE else GONE
        updateCcChipStyle()
        updateSubtitleLine()
        updateTimeRow()
        if (optionsSheet.visibility == VISIBLE) {
            optionsSheet.updateMeta(meta)
        }
    }

    fun updateSeekPreview(bmp: Bitmap) {
        if (videoView == null) {
            bmp.recycle()
            return
        }
        previewImg.setImageBitmap(bmp)
        if (mode == Mode.SEEK || userDraggingSeekBar) {
            previewImg.visibility = VISIBLE
        }
    }

    fun updatePlaybackState(
        title: String,
        artistOrChannel: String,
        hostLabel: String,
        posMs: Long,
        durMs: Long,
        bufEndMs: Long,
        playing: Boolean,
        buffering: Boolean,
        muted: Boolean,
        loop: Boolean,
        rate: Float = -1f
    ) {
        if (title.isNotBlank() && title != currentTitle) {
            currentTitle = title
            titleTv.text = title
        }
        if (artistOrChannel.isNotBlank()) currentSub = artistOrChannel
        if (hostLabel.isNotBlank()) currentHost = hostLabel
        updateSubtitleLine()
        if (isPlaying != playing) {
            isPlaying = playing
            renderPlayPauseIcon()
        }
        setBuffering(buffering)
        isMuted = muted
        renderMuteButton()
        isLoop = loop
        if (rate in 0.25f..4f && mode != Mode.HOLD) {
            currentRate = rate
            speedChip.text = speedLabel(rate)
        }
        if (posMs >= 0L) livePosMs = posMs
        if (durMs > 0L) liveDurMs = durMs
        if (bufEndMs >= 0L) liveBufEndMs = bufEndMs
        if (!userDraggingSeekBar) updateTimeRow()
    }

    fun setVideoAspect(w: Int, h: Int) {
        if (w > 0 && h > 0) {
            videoW = w
            videoH = h
            updateSubtitleLine()
            if (fill) applyVideoFill(true, animate = false)
        }
    }

    // ---- Video lifecycle ----

    fun showVideo(view: View) {
        videoView?.let {
            it.animate().cancel()
            it.scaleX = 1f
            it.scaleY = 1f
            if (it.parent === this) removeView(it)
        }
        (view.parent as? android.view.ViewGroup)?.removeView(view)
        view.scaleX = 1f
        view.scaleY = 1f
        videoView = view
        addView(view, 0, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        resetSessionState()
        controlsLayer.requestApplyInsets()
        updateClockAndBattery()
        adaptForOrientation(resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE)
        setControlsShown(true)
        postDelayed({
            if (videoView != null) {
                host.onRequestPlayerMeta()
                host.onSetCaptionStyle(ccSizeIdx, ccBgEnabled)
            }
        }, 350L)
    }

    fun clearVideo() {
        stopTick()
        removeCallbacks(sleepTimerRunnable)
        optionsSheet.visibility = GONE
        videoView?.let {
            it.animate().cancel()
            it.scaleX = 1f
            it.scaleY = 1f
            if (it.parent === this) removeView(it)
        }
        videoView = null
        if (mode == Mode.HOLD) host.onHoldFastPlay(false)
        resetSessionState()
        controlsLayer.visibility = GONE
        controlsLayer.alpha = 0f
        lockFloatingPill.visibility = GONE
        nativeModePill.visibility = GONE
        previewCard.visibility = GONE
        previewImg.setImageDrawable(null)
        previewImg.visibility = GONE
        hudToast.visibility = GONE
        storyboardSpec = ""
        storyboardFetching = ""
        playerMeta = YuePlayerMeta()
        scrubber.setHeatmap(FloatArray(0))
        scrubber.setChapters(emptyList())
        scrubber.setAbRepeat(-1L, -1L)
        currentTitle = ""
        currentSub = ""
        titleTv.text = ""
        subTv.text = ""
        livePosMs = 0L
        liveDurMs = 0L
        liveBufEndMs = 0L
        abStartMs = -1L
        abEndMs = -1L
        sleepTimerMin = 0
        sleepTimerEndsAtMs = 0L
        userDraggingSeekBar = false
    }

    private fun resetSessionState() {
        removeCallbacks(holdRunnable)
        removeCallbacks(hideControlsRunnable)
        removeCallbacks(hidePreviewRunnable)
        stopTick()
        mode = Mode.NONE
        pinchEndedThisTouch = false
        holdArmed = false
        locked = false
        useNativeUi = false
        fill = false
        fitMode = 0
        currentRate = 1f
        speedChip.text = "1.0x"
        isPlaying = true
        isBuffering = false
        renderPlayPauseIcon()
        lockFloatingPill.visibility = GONE
        nativeModePill.visibility = GONE
        edgeHud.showHoldSpeed(false)
    }

    fun isOptionsOpen(): Boolean = optionsSheet.visibility == VISIBLE

    fun dismissOptions(): Boolean {
        if (optionsSheet.visibility == VISIBLE) {
            optionsSheet.dismiss()
            return true
        }
        return false
    }

    // ---- Controls visibility ----

    private fun setControlsShown(show: Boolean) {
        removeCallbacks(hideControlsRunnable)
        if (useNativeUi || locked) {
            controlsLayer.visibility = GONE
            if (useNativeUi) {
                nativeModePill.visibility = VISIBLE
                nativeModePill.bringToFront()
            } else {
                lockFloatingPill.visibility = VISIBLE
                lockFloatingPill.bringToFront()
            }
            return
        }
        if (show) {
            if (videoView == null) return
            updateClockAndBattery()
            controlsLayer.bringToFront()
            edgeHud.bringToFront()
            previewCard.bringToFront()
            hudToast.bringToFront()
            optionsSheet.bringToFront()
            if (controlsLayer.visibility != VISIBLE) {
                controlsLayer.visibility = VISIBLE
                controlsLayer.animate().cancel()
                controlsLayer.animate().alpha(1f).setDuration(220L)
                    .setInterpolator(YueMotion.SILK_GLIDE).withLayer().start()
                topRow.translationY = -YueTheme.dpF(activity, 8f)
                topRow.animate().cancel()
                topRow.animate().translationY(0f).setDuration(240L).setInterpolator(YueMotion.SILK_GLIDE).start()
                bottomCol.translationY = YueTheme.dpF(activity, 10f)
                bottomCol.animate().cancel()
                bottomCol.animate().translationY(0f).setDuration(240L).setInterpolator(YueMotion.SILK_GLIDE).start()
            }
            startTick()
            if (!userDraggingSeekBar && optionsSheet.visibility != VISIBLE) {
                postDelayed(hideControlsRunnable, CONTROLS_TIMEOUT_MS)
            }
        } else if (controlsLayer.visibility == VISIBLE && !userDraggingSeekBar && optionsSheet.visibility != VISIBLE) {
            if (abEndMs <= 0L && sleepTimerMin != -1) stopTick()
            controlsLayer.animate().cancel()
            controlsLayer.animate().alpha(0f).setDuration(170L)
                .setInterpolator(YueMotion.ACCELERATE).withLayer()
                .withEndAction { controlsLayer.visibility = GONE }.start()
        }
    }

    private fun bumpControls() = setControlsShown(true)

    private fun openOptionsSheet(focusSpeed: Boolean) {
        removeCallbacks(hideControlsRunnable)
        host.onRequestPlayerMeta()
        val sleepRem = if (sleepTimerMin > 0 && sleepTimerEndsAtMs > 0L) {
            (((sleepTimerEndsAtMs - System.currentTimeMillis()) + 59_999L) / 60_000L).toInt().coerceAtLeast(1)
        } else 0
        val snap = YuePlayerOptionsSheet.Snapshot(
            meta = playerMeta,
            speed = currentRate,
            fitMode = fitMode,
            loop = isLoop,
            muted = isMuted,
            ccSizeIdx = ccSizeIdx,
            ccBgEnabled = ccBgEnabled,
            sleepTimerMin = sleepTimerMin,
            sleepRemainingMin = sleepRem,
            autoRotateEnabled = host.isAutoRotateEnabled(),
            gesturesEnabled = gesturesEnabled,
            abStartMs = abStartMs,
            abEndMs = abEndMs,
            posMs = livePosMs,
            durMs = liveDurMs,
            bufEndMs = liveBufEndMs,
            videoW = videoW,
            videoH = videoH,
            hostLabel = currentHost,
            showNhacQuan = host.showNhacQuanButton()
        )
        optionsSheet.bringToFront()
        optionsSheet.show(snap, focusSpeed = focusSpeed)
    }

    private fun toggleLock() {
        locked = !locked
        if (locked) {
            controlsLayer.visibility = GONE
            controlsLayer.alpha = 0f
            lockFloatingPill.visibility = VISIBLE
            lockFloatingPill.bringToFront()
            showToast(activity.getString(R.string.fs_hud_locked), 1000L)
        } else {
            lockFloatingPill.visibility = GONE
            showToast(activity.getString(R.string.fs_hud_unlocked), 850L)
            setControlsShown(true)
        }
    }

    private fun pulseLockPill() {
        lockFloatingPill.visibility = VISIBLE
        lockFloatingPill.bringToFront()
        lockFloatingPill.animate().cancel()
        lockFloatingPill.scaleX = 0.94f
        lockFloatingPill.scaleY = 0.94f
        lockFloatingPill.animate().scaleX(1f).scaleY(1f).setDuration(220L).setInterpolator(YueMotion.SOFT_SPRING).start()
        showToast(activity.getString(R.string.fs_hud_tap_unlock), 850L)
    }

    private fun setNativeUiMode(native: Boolean, notify: Boolean) {
        useNativeUi = native
        if (native) {
            stopTick()
            removeCallbacks(hideControlsRunnable)
            controlsLayer.visibility = GONE
            controlsLayer.alpha = 0f
            nativeModePill.visibility = VISIBLE
            nativeModePill.alpha = 0f
            nativeModePill.animate().alpha(1f).setDuration(180L).setInterpolator(YueMotion.SILK_GLIDE).start()
            nativeModePill.bringToFront()
            if (notify) showToast(activity.getString(R.string.fs_hud_native_ui), 1100L)
        } else {
            nativeModePill.animate().cancel()
            nativeModePill.visibility = GONE
            if (notify) showToast(activity.getString(R.string.fs_hud_yue_ui), 900L)
            setControlsShown(true)
        }
        if (notify) host.onSetNativeUi(native)
    }

    private fun setSleepTimer(minutes: Int) {
        removeCallbacks(sleepTimerRunnable)
        sleepTimerMin = minutes
        when {
            minutes > 0 -> {
                sleepTimerEndsAtMs = System.currentTimeMillis() + minutes * 60_000L
                postDelayed(sleepTimerRunnable, minutes * 60_000L)
                showToast(activity.getString(R.string.fs_sleep_timer_on, minutes), 1000L)
            }
            minutes == -1 -> {
                sleepTimerEndsAtMs = 0L
                startTick()
                showToast(activity.getString(R.string.fs_opt_timer_end), 1000L)
            }
            else -> {
                sleepTimerEndsAtMs = 0L
                showToast(activity.getString(R.string.fs_sleep_timer_off), 900L)
            }
        }
    }

    // ---- Touch handling ----

    private fun isOnView(v: View, ev: MotionEvent): Boolean {
        if (v.visibility != VISIBLE) return false
        if (v !== nativeModePill && v !== lockFloatingPill && v !== optionsSheet && controlsLayer.visibility != VISIBLE) return false
        val loc = IntArray(2)
        val self = IntArray(2)
        v.getLocationOnScreen(loc)
        getLocationOnScreen(self)
        val x = ev.x + self[0]
        val y = ev.y + self[1]
        return x >= loc[0] && x <= loc[0] + v.width && y >= loc[1] && y <= loc[1] + v.height
    }

    private fun isAnyControlHit(ev: MotionEvent): Boolean =
        isOnView(nativeModePill, ev) ||
            isOnView(lockFloatingPill, ev) ||
            isOnView(topRow, ev) ||
            isOnView(centerRow, ev) ||
            isOnView(bottomCol, ev)

    override fun requestDisallowInterceptTouchEvent(disallowIntercept: Boolean) {
        if (gesturesEnabled && !locked && !useNativeUi && !userDraggingSeekBar && optionsSheet.visibility != VISIBLE && disallowIntercept) return
        super.requestDisallowInterceptTouchEvent(disallowIntercept)
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (videoView == null) return false
        if (optionsSheet.visibility == VISIBLE) return false
        if (useNativeUi) return false
        if (locked) {
            if (ev.actionMasked == MotionEvent.ACTION_DOWN) lockTouchToButton = isOnView(lockFloatingPill, ev)
            if (lockTouchToButton) {
                if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) lockTouchToButton = false
                return false
            }
            mode = Mode.LOCKED
            return true
        }
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            downOnControl = isAnyControlHit(ev)
        }
        if (!downOnControl && doubleTapDetector.onTouchEvent(ev)) {
            return true
        }
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                mode = Mode.NONE
                pinchEndedThisTouch = false
                startX = ev.x
                startY = ev.y
                pendingSeekSec = 0
                holdArmed = false
                removeCallbacks(holdRunnable)
                if (!downOnControl && gesturesEnabled && inSafeBand(ev.x, ev.y)) {
                    holdArmed = true
                    postDelayed(holdRunnable, longPressMs)
                }
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                cancelHoldTimer()
                if (!downOnControl && gesturesEnabled && ev.pointerCount == 2) {
                    startPinch(ev)
                    return true
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (mode == Mode.HOLD) return true
                if (ev.pointerCount > 1 || downOnControl || userDraggingSeekBar) return false
                if (abs(ev.x - startX) > touchSlop || abs(ev.y - startY) > touchSlop) cancelHoldTimer()
                if (gesturesEnabled && detectAndStartGesture(ev, width.coerceAtLeast(1))) return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                cancelHoldTimer()
                downOnControl = false
                if (mode == Mode.HOLD) {
                    endHold()
                    return true
                }
            }
        }
        return false
    }

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_POINTER_DOWN && ev.pointerCount == 2 &&
            gesturesEnabled && !locked && !useNativeUi && mode != Mode.PINCH && mode != Mode.LOCKED
        ) {
            cancelHoldTimer()
            pendingSeekSec = 0
            startPinch(ev)
            return true
        }
        when (mode) {
            Mode.LOCKED -> {
                if (ev.actionMasked == MotionEvent.ACTION_DOWN) pulseLockPill()
                if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) mode = Mode.NONE
                return true
            }
            Mode.HOLD -> {
                if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) endHold()
                return true
            }
            Mode.PINCH -> {
                when (ev.actionMasked) {
                    MotionEvent.ACTION_MOVE -> {
                        if (ev.pointerCount >= 2) {
                            pinchScale = spacing(ev) / pinchStartDist
                            val nextFill = when {
                                pinchScale >= 1.12f -> true
                                pinchScale <= 0.89f -> false
                                else -> fill
                            }
                            if (nextFill != fill) {
                                fill = nextFill
                                fitMode = if (fill) 1 else 0
                                applyVideoFill(fill, animate = true)
                                host.onSetCueSafe(fill)
                                showToast(activity.getString(if (fill) R.string.fs_hud_fill else R.string.fs_hud_fit), 800L)
                            }
                        }
                    }
                    MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        pinchEndedThisTouch = true
                        mode = Mode.NONE
                    }
                }
                return true
            }
            else -> {}
        }
        if (mode == Mode.NONE) {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    pinchEndedThisTouch = false
                    startX = ev.x
                    startY = ev.y
                    pendingSeekSec = 0
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (pinchEndedThisTouch || ev.pointerCount > 1 || !gesturesEnabled || !detectAndStartGesture(ev, width.coerceAtLeast(1))) {
                        return true
                    }
                }
                else -> return super.onTouchEvent(ev)
            }
        }
        val h = height.coerceAtLeast(1).toFloat()
        val w = width.coerceAtLeast(1).toFloat()
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                when (mode) {
                    Mode.BRIGHTNESS -> {
                        val delta = (startY - ev.y) / (h * 0.65f)
                        val next = (startBrightness + delta).coerceIn(0.04f, 1f)
                        val lp = activity.window.attributes
                        lp.screenBrightness = next
                        activity.window.attributes = lp
                        edgeHud.showBrightness(next)
                    }
                    Mode.VOLUME -> {
                        val delta = (startY - ev.y) / (h * 0.6f)
                        val nextVol = (startVolume + delta * maxVolume).toInt().coerceIn(0, maxVolume)
                        audioMgr?.setStreamVolume(AudioManager.STREAM_MUSIC, nextVol, 0)
                        edgeHud.showVolume(nextVol.toFloat() / maxVolume.toFloat())
                    }
                    Mode.SEEK -> {
                        val rawDx = ev.x - startX
                        val effectiveDx = if (abs(rawDx) > touchSlop) rawDx - kotlin.math.sign(rawDx) * touchSlop else 0f
                        val maxRangeSec = if (seekDurMs >= 20L * 60_000L) {
                            ((seekDurMs / 1000L) * 0.04f).toInt().coerceIn(90, 300)
                        } else 90
                        pendingSeekSec = ((effectiveDx / (w * 0.75f)) * maxRangeSec.toFloat()).toInt().coerceIn(-maxRangeSec, maxRangeSec)
                        if (seekDurMs > 0L) {
                            val targetMs = (seekBasePosMs + pendingSeekSec * 1000L).coerceIn(0L, seekDurMs)
                            showPreviewCard(targetMs, pendingSeekSec, chapterTitleAt(targetMs / 1000L), anchorX = -1f, aboveBottomBar = false)
                            maybeShowStoryboardThumb(targetMs, seekDurMs)
                        } else {
                            val sign = if (pendingSeekSec >= 0) "+" else ""
                            showToast("$sign${pendingSeekSec}s", 0L)
                        }
                    }
                    else -> {}
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (mode == Mode.BRIGHTNESS || mode == Mode.VOLUME) edgeHud.hideGaugeSoon()
                if (mode == Mode.SEEK) {
                    hidePreviewCardSoon(350L)
                    if (pendingSeekSec != 0 && ev.actionMasked == MotionEvent.ACTION_UP) {
                        host.onSeekBySeconds(pendingSeekSec)
                    }
                }
                mode = Mode.NONE
                postDelayed(hideToastRunnable, 550L)
            }
        }
        return true
    }

    private fun detectAndStartGesture(ev: MotionEvent, w: Int): Boolean {
        if (pinchEndedThisTouch || ev.pointerCount > 1) return false
        if (!inSafeBand(startX, startY)) return false
        val dx = ev.x - startX
        val dy = ev.y - startY
        if (abs(dx) > touchSlop && abs(dx) > abs(dy) * 1.5f) {
            mode = Mode.SEEK
            pendingSeekSec = 0
            val (posMs, durMs) = host.getPlaybackPositionMs()
            seekBasePosMs = posMs.coerceAtLeast(0L)
            seekDurMs = durMs.coerceAtLeast(0L)
            host.queryLiveSnapshot { p, d, b, _, _, _, _ ->
                if (mode == Mode.SEEK) {
                    if (p > 0L || (d > 0L && seekBasePosMs == 0L)) seekBasePosMs = p.coerceAtLeast(0L)
                    if (d > 0L) seekDurMs = d
                    if (b >= 0L) liveBufEndMs = b
                }
            }
            host.onRequestSeekPreview()
            return true
        }
        if (abs(dy) > touchSlop && abs(dy) > abs(dx) * 1.5f) {
            mode = if (startX < w * 0.5f) Mode.BRIGHTNESS else Mode.VOLUME
            if (mode == Mode.BRIGHTNESS) {
                val b = activity.window.attributes.screenBrightness
                startBrightness = if (b < 0f) 0.5f else b.coerceIn(0.05f, 1f)
            } else {
                maxVolume = audioMgr?.getStreamMaxVolume(AudioManager.STREAM_MUSIC)?.coerceAtLeast(1) ?: 15
                startVolume = audioMgr?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 5
            }
            return true
        }
        return false
    }

    private fun inSafeBand(x: Float, y: Float): Boolean {
        val w = width.coerceAtLeast(1)
        val h = height.coerceAtLeast(1)
        return y in (h * 0.14f)..(h * 0.84f) && x in (w * 0.06f)..(w * 0.94f)
    }

    private fun startHold() {
        if (!holdArmed || locked || useNativeUi || videoView == null) return
        holdArmed = false
        mode = Mode.HOLD
        parent?.requestDisallowInterceptTouchEvent(true)
        host.onHoldFastPlay(true)
        setControlsShown(false)
        edgeHud.showHoldSpeed(true, "2.0x")
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
    }

    private fun endHold() {
        mode = Mode.NONE
        host.onHoldFastPlay(false)
        edgeHud.showHoldSpeed(false)
    }

    private fun cancelHoldTimer() {
        if (holdArmed) {
            holdArmed = false
            removeCallbacks(holdRunnable)
        }
    }

    private fun startPinch(ev: MotionEvent) {
        mode = Mode.PINCH
        pinchStartDist = spacing(ev).coerceAtLeast(1f)
        pinchScale = 1f
    }

    private fun spacing(ev: MotionEvent): Float =
        if (ev.pointerCount < 2) 0f else hypot(ev.getX(0) - ev.getX(1), ev.getY(0) - ev.getY(1))

    // ---- Rendering helpers ----

    private fun renderPlayPauseIcon() {
        val icon = if (isPlaying) YueIcons.PAUSE else YueIcons.PLAY
        val desc = if (isPlaying) R.string.fs_ctrl_pause else R.string.fs_ctrl_play
        playPauseIcon.setImageDrawable(YueIcons.stroke(activity, icon, Color.WHITE, 26f))
        playPauseBtn.contentDescription = activity.getString(desc)
    }

    private fun togglePlayPauseUi() {
        isPlaying = !isPlaying
        renderPlayPauseIcon()
        host.onTogglePlayPause()
    }

    private fun setBuffering(bfg: Boolean) {
        if (isBuffering == bfg) return
        isBuffering = bfg
        bufferSpinner.visibility = if (bfg) VISIBLE else GONE
        playPauseIcon.alpha = if (bfg) 0.25f else 1f
    }

    private fun updateCcChipStyle() {
        val on = playerMeta.captionsEnabled
        val accentDark = YuePlayerPalette.accentOnDark(palette.accent)
        val fill = if (on) accentDark else Color.parseColor("#2EFFFFFF")
        val stroke = if (on) accentDark else Color.parseColor("#30FFFFFF")
        ccChip.background = YueTheme.rounded(fill, 12f, activity, stroke, 0.8f)
        ccChip.setTextColor(if (on) YuePlayerPalette.inkOnAccent(accentDark) else Color.WHITE)
    }

    private fun renderMuteButton() {
        val icon = if (isMuted) YueIcons.MUTE else YueIcons.VOLUME
        val tint = if (isMuted) YuePlayerPalette.accentOnDark(palette.accent) else Color.WHITE
        muteBotBtn.setImageDrawable(YueIcons.stroke(activity, icon, tint, 19.5f))
    }

    private fun formatHeightBadge(h: Int): String = when {
        h >= 4320 -> "8K (${h}p)"
        h >= 2880 -> "5K (${h}p)"
        h >= 2160 -> "4K (${h}p)"
        h >= 1440 -> "2K (${h}p)"
        h > 0 -> "${h}p"
        else -> ""
    }

    private fun updateSubtitleLine() {
        val qLabel = playerMeta.qualities.firstOrNull { it.id == playerMeta.activeQuality }?.label
            ?: formatHeightBadge(videoH)
        val primarySource = currentSub.takeIf { it.isNotBlank() && !it.equals(currentHost, true) }
            ?: currentHost.takeIf { it.isNotBlank() }
        val parts = listOfNotNull(primarySource, qLabel.takeIf { it.isNotBlank() })
        val line = parts.joinToString(" \u2022 ")
        subTv.text = line
        subTv.visibility = if (line.isNotBlank()) VISIBLE else GONE
    }

    private fun updateTimeRow() {
        timeCurTv.text = formatMs(livePosMs)
        timeDurTv.text = when {
            liveDurMs <= 0L -> "--:--"
            showRemainingTime -> "-${formatMs((liveDurMs - livePosMs).coerceAtLeast(0L))}"
            else -> formatMs(liveDurMs)
        }
        scrubber.setState(livePosMs, liveDurMs, liveBufEndMs)
        val ch = chapterTitleAt(livePosMs / 1000L)
        if (ch.isNotBlank()) {
            chapterTv.text = "\u2022 $ch"
            chapterTv.visibility = VISIBLE
        } else {
            chapterTv.visibility = GONE
        }
    }

    private fun updateClockAndBattery() {
        val time = clockFmt.format(Date())
        val batStr = runCatching {
            val bm = activity.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val lvl = bm?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
            val scale = bm?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
            if (lvl >= 0 && scale > 0) "${(lvl * 100) / scale}%" else ""
        }.getOrDefault("")
        clockBatteryTv.text = if (batStr.isNotBlank()) "$time  \u2022  $batStr" else time
    }

    private fun chapterTitleAt(sec: Long): String {
        val list = playerMeta.chapters
        if (list.isEmpty()) return ""
        return list.lastOrNull { it.startSec <= sec }?.title.orEmpty()
    }

    private fun showPreviewCard(targetMs: Long, deltaSec: Int, sub: String, anchorX: Float, aboveBottomBar: Boolean) {
        removeCallbacks(hidePreviewRunnable)
        val sign = if (deltaSec >= 0) "+" else ""
        previewTimeTv.text = if (deltaSec != 0) "${formatMs(targetMs)}  ($sign${deltaSec}s)" else formatMs(targetMs)
        if (sub.isNotBlank()) {
            previewSubTv.text = sub
            previewSubTv.visibility = VISIBLE
        } else {
            previewSubTv.visibility = GONE
        }
        val cardW = previewCard.width.takeIf { it > 0 } ?: YueTheme.dp(activity, 170f)
        val parentW = width.coerceAtLeast(1)
        val lp = (previewCard.layoutParams as LayoutParams).apply {
            if (aboveBottomBar) {
                gravity = Gravity.BOTTOM or Gravity.START
                val safeX = (anchorX - cardW * 0.5f).toInt().coerceIn(YueTheme.dp(activity, 12f), (parentW - cardW - YueTheme.dp(activity, 12f)).coerceAtLeast(YueTheme.dp(activity, 12f)))
                setMargins(safeX, 0, 0, YueTheme.dp(activity, 104f))
            } else {
                gravity = Gravity.CENTER
                setMargins(0, 0, 0, 0)
            }
        }
        previewCard.layoutParams = lp
        previewCard.visibility = VISIBLE
        previewCard.bringToFront()
    }

    private fun hidePreviewCardSoon(delayMs: Long) {
        removeCallbacks(hidePreviewRunnable)
        postDelayed(hidePreviewRunnable, delayMs)
    }

    private fun showDoubleTapFeedback(left: Boolean, delta: Int) {
        doubleTapAccumSec = if ((doubleTapAccumSec > 0 && delta > 0) || (doubleTapAccumSec < 0 && delta < 0)) {
            doubleTapAccumSec + delta
        } else delta
        removeCallbacks(clearDoubleTapRunnable)
        postDelayed(clearDoubleTapRunnable, 850L)
        doubleTapArc.bringToFront()
        doubleTapArc.flash(left)
        val label = "${abs(doubleTapAccumSec)}s"
        showToast(
            label, 700L,
            if (left) Gravity.CENTER_VERTICAL or Gravity.START else Gravity.CENTER_VERTICAL or Gravity.END,
            iconPath = if (left) YueIcons.REWIND_10 else YueIcons.FORWARD_10
        )
    }

    private fun showToast(text: String, autoHideMs: Long, gravity: Int = Gravity.CENTER, iconPath: String? = null) {
        val m = YueTheme.dp(activity, 36f)
        hudToast.layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, gravity).apply {
            setMargins(m, m, m, m)
        }
        if (iconPath != null) {
            hudIcon.setImageDrawable(YueIcons.stroke(activity, iconPath, YuePlayerPalette.accentOnDark(palette.accent), 16f))
            hudIcon.visibility = VISIBLE
        } else {
            hudIcon.visibility = GONE
        }
        hudTv.text = text
        hudToast.visibility = VISIBLE
        hudToast.bringToFront()
        removeCallbacks(hideToastRunnable)
        if (autoHideMs > 0L) postDelayed(hideToastRunnable, autoHideMs)
    }

    private fun startTick() {
        if (tickActive) return
        tickActive = true
        removeCallbacks(tickRunnable)
        post(tickRunnable)
    }

    private fun stopTick() {
        tickActive = false
        removeCallbacks(tickRunnable)
    }

    private fun makeSkip10Button(isForward: Boolean, click: (View) -> Unit): FrameLayout = FrameLayout(activity).apply {
        isClickable = true
        isFocusable = true
        val sz = YueTheme.dp(activity, 52f)
        layoutParams = LinearLayout.LayoutParams(sz, sz)
        contentDescription = activity.getString(if (isForward) R.string.fs_ctrl_forward else R.string.fs_ctrl_rewind)
        addView(ImageView(activity).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(activity, if (isForward) YueIcons.SKIP_FWD_10 else YueIcons.SKIP_BACK_10, Color.WHITE, 28f, 1.6f))
        }, LayoutParams(sz, sz, Gravity.CENTER))
        addView(YueTheme.text(activity, "10", 8.5f, Color.WHITE, medium = true).apply {
            gravity = Gravity.CENTER
            translationY = YueTheme.dpF(activity, 1.2f)
        }, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        setOnClickListener { click(this) }
    }

    private fun circleBtn(path: String, descRes: Int, sizeDp: Float, iconDp: Float, click: (View) -> Unit): ImageView = ImageView(activity).apply {
        scaleType = ImageView.ScaleType.CENTER
        setImageDrawable(YueIcons.stroke(activity, path, Color.WHITE, iconDp))
        contentDescription = activity.getString(descRes)
        val sz = YueTheme.dp(activity, sizeDp)
        layoutParams = LinearLayout.LayoutParams(sz, sz)
        setOnClickListener { click(this) }
    }

    private fun iconBtn(path: String, descRes: Int, iconDp: Float = 19.5f, click: (View) -> Unit): ImageView = ImageView(activity).apply {
        scaleType = ImageView.ScaleType.CENTER
        setImageDrawable(YueIcons.stroke(activity, path, Color.WHITE, iconDp))
        background = YueTheme.ripple(activity, Color.TRANSPARENT, 20f, true)
        contentDescription = activity.getString(descRes)
        layoutParams = LinearLayout.LayoutParams(YueTheme.dp(activity, 40f), YueTheme.dp(activity, 40f))
        setOnClickListener { click(this) }
    }

    private fun tapFeedback(v: View) {
        v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
        v.animate().cancel()
        v.scaleX = 0.88f
        v.scaleY = 0.88f
        v.animate().scaleX(1f).scaleY(1f).setDuration(220L).setInterpolator(YueMotion.SOFT_SPRING).start()
    }

    private fun computeFillScale(): Float {
        val vw = width.toFloat()
        val vh = height.toFloat()
        if (vw <= 0f || vh <= 0f || videoW <= 0 || videoH <= 0) return 1.22f
        val sr = vw / vh
        val vr = videoW.toFloat() / videoH.toFloat()
        return (if (sr > vr) sr / vr else vr / sr).coerceIn(1.10f, 1.85f)
    }

    private fun applyVideoFill(filled: Boolean, animate: Boolean = true) {
        val v = videoView ?: return
        val target = if (filled) computeFillScale() else 1f
        v.animate().cancel()
        if (animate) v.animate().scaleX(target).scaleY(target).setDuration(220L).setInterpolator(YueMotion.SILK_GLIDE).start()
        else { v.scaleX = target; v.scaleY = target }
    }

    private fun blendColor(c1: Int, c2: Int, ratio: Float): Int {
        val r = (Color.red(c1) * (1f - ratio) + Color.red(c2) * ratio).toInt().coerceIn(0, 255)
        val g = (Color.green(c1) * (1f - ratio) + Color.green(c2) * ratio).toInt().coerceIn(0, 255)
        val b = (Color.blue(c1) * (1f - ratio) + Color.blue(c2) * ratio).toInt().coerceIn(0, 255)
        return Color.rgb(r, g, b)
    }

    private fun maybeShowStoryboardThumb(targetMs: Long, durMs: Long) {
        lastScrubTargetMs = targetMs
        lastScrubDurMs = durMs
        if (storyboardSpec.isBlank() || durMs <= 0L) return
        val parsed = parseStoryboardSpec(storyboardSpec, durMs) ?: return
        val idx = ((targetMs.toDouble() / durMs.toDouble()) * parsed.count).toInt().coerceIn(0, (parsed.count - 1).coerceAtLeast(0))
        val perSheet = parsed.cols * parsed.rows
        if (perSheet <= 0) return
        val sheetIdx = idx / perSheet
        val cell = idx % perSheet
        val col = cell % parsed.cols
        val row = cell / parsed.cols
        val sheetUrl = parsed.urlTemplate.replace("\$M", sheetIdx.toString())
        val cached = storyboardSheets.get(sheetUrl)
        if (cached != null && !cached.isRecycled) {
            val cw = (cached.width / parsed.cols).coerceAtLeast(1)
            val ch = (cached.height / parsed.rows).coerceAtLeast(1)
            val x = (col * cw).coerceIn(0, (cached.width - cw).coerceAtLeast(0))
            val y = (row * ch).coerceIn(0, (cached.height - ch).coerceAtLeast(0))
            runCatching {
                previewImg.setImageBitmap(Bitmap.createBitmap(cached, x, y, cw, ch))
                previewImg.visibility = VISIBLE
            }
            return
        }
        if (storyboardFetching == sheetUrl) return
        storyboardFetching = sheetUrl
        sbExec.execute {
            val bmp = runCatching {
                val conn = (URL(sheetUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 4000
                    readTimeout = 5000
                    setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/131.0.0.0 Mobile Safari/537.36")
                }
                try {
                    if (conn.responseCode in 200..299) conn.inputStream.use { BitmapFactory.decodeStream(it) } else null
                } finally {
                    conn.disconnect()
                }
            }.getOrNull()
            if (bmp != null) storyboardSheets.put(sheetUrl, bmp)
            post {
                if (storyboardFetching == sheetUrl) storyboardFetching = ""
                if (bmp != null && (mode == Mode.SEEK || userDraggingSeekBar)) {
                    maybeShowStoryboardThumb(lastScrubTargetMs, lastScrubDurMs)
                }
            }
        }
    }

    private data class StoryboardLevel(val urlTemplate: String, val cols: Int, val rows: Int, val count: Int)

    private fun parseStoryboardSpec(spec: String, durMs: Long): StoryboardLevel? {
        val parts = spec.split('|')
        if (parts.size < 2) return null
        val base = parts[0]
        val levelIdx = (parts.size - 1).coerceAtLeast(1)
        val seg = parts[levelIdx].split('#')
        if (seg.size < 8) return null
        val cols = seg[3].toIntOrNull()?.coerceAtLeast(1) ?: return null
        val rows = seg[4].toIntOrNull()?.coerceAtLeast(1) ?: return null
        val rawCount = seg[2].toIntOrNull() ?: 0
        val count = if (rawCount > 0) rawCount else ((durMs / 1000L) / 5L).toInt().coerceAtLeast(1)
        val tmpl = base.replace("\$L", (levelIdx - 1).toString()).replace("\$N", seg[6]) +
            (if (base.contains('?')) "&sigh=${seg[7]}" else "?sigh=${seg[7]}")
        return StoryboardLevel(tmpl, cols, rows, count)
    }

    private fun formatMs(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val h = totalSec / 3600L
        val m = (totalSec % 3600L) / 60L
        val s = totalSec % 60L
        return if (h > 0) String.format("%d:%02d:%02d", h, m, s) else String.format("%02d:%02d", m, s)
    }

    private fun speedLabel(rate: Float): String {
        val r = kotlin.math.round(rate * 100f) / 100f
        return if (r == r.toInt().toFloat()) "${r.toInt()}.0x" else "${r}x"
    }

    companion object {
        private const val CONTROLS_TIMEOUT_MS = 3500L
        private const val KEY_FS_CC_SIZE = "fs_cc_size"
        private const val KEY_FS_CC_BG = "fs_cc_bg"
    }
}
