package vn.tp.yue.media

import android.app.Activity
import android.content.Context
import android.graphics.Color
import android.media.AudioManager
import android.os.Build
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import vn.tp.yue.R
import vn.tp.yue.ui.YueIcons
import vn.tp.yue.ui.YueTheme
import kotlin.math.abs
import kotlin.math.hypot

/**
 * Container for a page's fullscreen video, with a Cốc Cốc-style layer on top:
 * - Swipes: left edge brightness, right edge volume, horizontal seek (unchanged).
 * - Touch and hold: play at 2x while held.
 * - Pinch out / in: fill the screen / fit the whole frame.
 * - Buttons that fade in on touch: speed, rotate, picture-in-picture, download; a lock on the
 *   left edge blocks every touch (no accidental taps while lying down) until it is tapped again.
 * The page's own controls keep working: the layer only takes a touch once it is clearly a gesture.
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
        fun onToggleRotation()
        fun onPip()
        fun hasDownloads(): Boolean
        fun onDownload()
        fun onSetRate(rate: Float)
        fun onHoldFastPlay(active: Boolean)
        fun onSetCueSafe(safe: Boolean)
        fun onBackgroundAudio()
        fun onOpenEq()
        fun onSleepTimerExpired()
    }

    var gesturesEnabled = true

    private val touchSlop = ViewConfiguration.get(activity).scaledTouchSlop.coerceAtLeast(YueTheme.dp(activity, 14f))
    private val longPressMs = 450L
    private val hudTv: TextView = YueTheme.text(activity, "", 14f, Color.WHITE, medium = true).apply {
        gravity = Gravity.CENTER
    }
    private val hudPreviewImg = ImageView(activity).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        background = YueTheme.rounded(Color.parseColor("#33FFFFFF"), 12f, activity)
        clipToOutline = true
        outlineProvider = object : android.view.ViewOutlineProvider() {
            override fun getOutline(view: View, outline: android.graphics.Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, YueTheme.dpF(activity, 12f))
            }
        }
        visibility = GONE
    }
    private class SeekWaveformView(ctx: Context) : View(ctx) {
        var progress = 0f
            set(value) {
                val next = value.coerceIn(0f, 1f)
                if (field != next) {
                    field = next
                    invalidate()
                }
            }
        private val samples = floatArrayOf(
            0.16f, 0.28f, 0.44f, 0.30f, 0.62f, 0.85f, 0.56f, 0.34f,
            0.52f, 0.78f, 0.46f, 0.24f, 0.58f, 0.92f, 0.68f, 0.32f,
            0.48f, 0.76f, 0.54f, 0.28f, 0.72f, 0.88f, 0.42f, 0.22f
        )
        private val fillPath = android.graphics.Path()
        private val strokePath = android.graphics.Path()
        private val fillPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.FILL
        }
        private val strokePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#B3FFFFFF")
            style = android.graphics.Paint.Style.STROKE
            strokeWidth = YueTheme.dpF(ctx, 1.4f)
            strokeCap = android.graphics.Paint.Cap.ROUND
        }
        private val trackDimPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#44FFFFFF")
            style = android.graphics.Paint.Style.STROKE
            strokeWidth = YueTheme.dpF(ctx, 2.2f)
            strokeCap = android.graphics.Paint.Cap.ROUND
        }
        private val trackActivePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#FF0033")
            style = android.graphics.Paint.Style.STROKE
            strokeWidth = YueTheme.dpF(ctx, 2.5f)
            strokeCap = android.graphics.Paint.Cap.ROUND
        }
        private val thumbPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#FF0033")
            style = android.graphics.Paint.Style.FILL
        }
        private var lastGradH = -1f

        override fun onDraw(canvas: android.graphics.Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val padX = YueTheme.dpF(context, 4f)
            val usableW = (w - padX * 2f).coerceAtLeast(1f)
            val baseY = h - YueTheme.dpF(context, 5f)
            val maxAmp = (h - YueTheme.dpF(context, 9f)).coerceAtLeast(4f)

            if (lastGradH != h) {
                lastGradH = h
                fillPaint.shader = android.graphics.LinearGradient(
                    0f, baseY - maxAmp, 0f, baseY,
                    Color.parseColor("#66FFFFFF"), Color.parseColor("#0DFFFFFF"),
                    android.graphics.Shader.TileMode.CLAMP
                )
            }

            fillPath.reset()
            strokePath.reset()
            val n = samples.size
            val step = usableW / (n - 1).coerceAtLeast(1)
            var prevX = padX
            var prevY = baseY - samples[0] * maxAmp
            fillPath.moveTo(prevX, baseY)
            fillPath.lineTo(prevX, prevY)
            strokePath.moveTo(prevX, prevY)
            for (i in 1 until n) {
                val x = padX + i * step
                val y = baseY - samples[i] * maxAmp
                val midX = (prevX + x) * 0.5f
                fillPath.cubicTo(midX, prevY, midX, y, x, y)
                strokePath.cubicTo(midX, prevY, midX, y, x, y)
                prevX = x
                prevY = y
            }
            fillPath.lineTo(prevX, baseY)
            fillPath.close()

            canvas.drawPath(fillPath, fillPaint)
            canvas.drawPath(strokePath, strokePaint)

            val thumbX = padX + usableW * progress
            canvas.drawLine(padX, baseY, padX + usableW, baseY, trackDimPaint)
            canvas.drawLine(padX, baseY, thumbX, baseY, trackActivePaint)
            canvas.drawCircle(thumbX, baseY, YueTheme.dpF(context, 4.2f), thumbPaint)
        }
    }
    private class DoubleTapArcView(ctx: Context) : View(ctx) {
        private var isLeft = true
        private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#2EFFFFFF")
            style = android.graphics.Paint.Style.FILL
        }
        private val oval = android.graphics.RectF()

        fun flash(left: Boolean) {
            isLeft = left
            invalidate()
            animate().cancel()
            alpha = 1f
            visibility = VISIBLE
            animate().alpha(0f).setDuration(450L)
                .setInterpolator(vn.tp.yue.ui.YueMotion.STANDARD)
                .withEndAction { visibility = GONE }.start()
        }

        override fun onDraw(canvas: android.graphics.Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return
            val arcW = w * 0.44f
            if (isLeft) {
                oval.set(-arcW * 0.45f, -h * 0.12f, arcW, h * 1.12f)
            } else {
                oval.set(w - arcW, -h * 0.12f, w + arcW * 0.45f, h * 1.12f)
            }
            canvas.drawOval(oval, paint)
        }
    }
    private val doubleTapArc = DoubleTapArcView(activity).apply { visibility = GONE }
    private val hudWaveform = SeekWaveformView(activity).apply { visibility = GONE }
    private val hudBox = LinearLayout(activity).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        background = YueTheme.rounded(Color.parseColor("#D6121418"), 18f, activity)
        setPadding(YueTheme.dp(activity, 14f), YueTheme.dp(activity, 10f), YueTheme.dp(activity, 14f), YueTheme.dp(activity, 10f))
        visibility = GONE
        addView(hudPreviewImg, LinearLayout.LayoutParams(YueTheme.dp(activity, 168f), YueTheme.dp(activity, 94f)).apply {
            bottomMargin = YueTheme.dp(activity, 8f)
        })
        addView(hudWaveform, LinearLayout.LayoutParams(YueTheme.dp(activity, 168f), YueTheme.dp(activity, 26f)).apply {
            bottomMargin = YueTheme.dp(activity, 6f)
        })
        addView(hudTv)
    }

    private enum class Mode { NONE, BRIGHTNESS, VOLUME, SEEK, HOLD, PINCH, LOCKED }

    private var mode = Mode.NONE
    private var startX = 0f
    private var startY = 0f
    private var startBrightness = 0.5f
    private var startVolume = 0
    private var maxVolume = 15
    private var pendingSeekSec = 0
    private var pinchStartDist = 0f
    private var pinchScale = 1f
    private var pinchEndedThisTouch = false
    private var holdArmed = false
    private var lockTouchToButton = false
    private var doubleTapAccumSec = 0
    private val clearDoubleTapRunnable = Runnable { doubleTapAccumSec = 0 }
    private val doubleTapDetector = android.view.GestureDetector(
        activity,
        object : android.view.GestureDetector.SimpleOnGestureListener() {
            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (!gesturesEnabled || locked || videoView == null) return false
                if (isOnView(topBar, e) || isOnView(lockBtn, e)) return false
                val w = width.coerceAtLeast(1).toFloat()
                if (e.x in (w * 0.38f)..(w * 0.62f)) {
                    cancelHoldTimer()
                    host.onTogglePlayPause()
                    performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
                    return true
                }
                val delta = if (e.x < w * 0.38f) -10 else 10
                cancelHoldTimer()
                host.onSeekBySeconds(delta)
                doubleTapAccumSec = if ((doubleTapAccumSec > 0 && delta > 0) || (doubleTapAccumSec < 0 && delta < 0)) {
                    doubleTapAccumSec + delta
                } else {
                    delta
                }
                removeCallbacks(clearDoubleTapRunnable)
                postDelayed(clearDoubleTapRunnable, 850L)
                val label = if (doubleTapAccumSec < 0) "« ${abs(doubleTapAccumSec)}s" else "${doubleTapAccumSec}s »"
                val grav = if (delta < 0) Gravity.CENTER_VERTICAL or Gravity.START else Gravity.CENTER_VERTICAL or Gravity.END
                doubleTapArc.bringToFront()
                doubleTapArc.flash(left = delta < 0)
                showHud(label, 750L, grav)
                performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
                return true
            }
        }
    )
    private val audioMgr = activity.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    private var videoView: View? = null
    private var videoW = 16
    private var videoH = 9
    private var locked = false
    private var fill = false
    private var speedIndex = SPEEDS.indexOf(1f)
    private var seekBasePosMs = 0L
    private var seekDurMs = 0L
    private var lastLiveScrubMs = 0L
    private var sleepTimerMin = 0

    private val hideHudRunnable = Runnable { hudBox.visibility = GONE }
    private val hideControlsRunnable = Runnable { setControlsShown(false) }
    private val holdRunnable = Runnable { startHold() }
    private val sleepTimerRunnable = Runnable {
        sleepTimerMin = 0
        timerBtn.setImageDrawable(YueIcons.stroke(activity, YueIcons.CLOCK, Color.WHITE, 21f))
        host.onSleepTimerExpired()
        showHud(activity.getString(R.string.fs_sleep_timer_done), 1600L)
    }

    // ---- Control layer -------------------------------------------------------------------------

    /** Full-size, not clickable: touches outside the buttons fall through to the video. */
    private val controlsLayer = FrameLayout(activity)

    private val speedBtn: TextView = YueTheme.text(activity, speedLabel(1f), 13f, Color.WHITE, medium = true).apply {
        gravity = Gravity.CENTER
        minWidth = YueTheme.dp(activity, 46f)
        background = YueTheme.ripple(activity, Color.TRANSPARENT, 21f, true)
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, YueTheme.dp(activity, 42f))
        setOnClickListener {
            speedIndex = (speedIndex + 1) % SPEEDS.size
            val rate = SPEEDS[speedIndex]
            text = speedLabel(rate)
            host.onSetRate(rate)
            showHud(speedLabel(rate), 700L)
            bumpControls()
        }
    }
    private val rotateBtn = iconButton(YueIcons.ROTATE, R.string.fs_ctrl_rotate) { host.onToggleRotation(); bumpControls() }
    private val pipBtn = iconButton(YueIcons.PIP, R.string.fs_ctrl_pip) { host.onPip() }
    private val bgAudioBtn = iconButton(YueIcons.HEADPHONES, R.string.fs_ctrl_bg_audio) { host.onBackgroundAudio() }
    private val timerBtn = iconButton(YueIcons.CLOCK, R.string.fs_ctrl_timer) { cycleSleepTimer(); bumpControls() }
    private val eqBtn = iconButton(YueIcons.SLIDERS, R.string.fs_ctrl_eq) { host.onOpenEq() }
    private val downloadBtn = iconButton(YueIcons.DOWNLOAD, R.string.fs_ctrl_download) { host.onDownload() }
    private val topBar = LinearLayout(activity).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        background = YueTheme.rounded(Color.parseColor("#8C121418"), 24f, activity)
        val p = YueTheme.dp(activity, 4f)
        setPadding(p, 0, p, 0)
        addView(speedBtn)
        addView(rotateBtn)
        addView(pipBtn)
        addView(bgAudioBtn)
        addView(timerBtn)
        addView(eqBtn)
        addView(downloadBtn)
    }
    private val lockBtn: ImageView = iconButton(YueIcons.LOCK, R.string.fs_ctrl_lock) { toggleLock() }.apply {
        background = YueTheme.rounded(Color.parseColor("#8C121418"), 24f, activity)
        layoutParams = LayoutParams(YueTheme.dp(activity, 46f), YueTheme.dp(activity, 46f))
    }

    init {
        val m = YueTheme.dp(activity, 12f)
        controlsLayer.addView(topBar, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
            setMargins(m, m, m, m)
        })
        controlsLayer.addView(lockBtn, LayoutParams(YueTheme.dp(activity, 46f), YueTheme.dp(activity, 46f), Gravity.CENTER_VERTICAL or Gravity.START).apply {
            setMargins(m, m, m, m)
        })
        controlsLayer.visibility = GONE
        controlsLayer.alpha = 0f
        // Keep the buttons clear of the camera cutout and rounded corners.
        controlsLayer.setOnApplyWindowInsetsListener { v, insets ->
            var l = 0
            var t = 0
            var r = 0
            var b = 0
            if (Build.VERSION.SDK_INT >= 30) {
                val c = insets.getInsets(WindowInsets.Type.displayCutout())
                l = c.left; t = c.top; r = c.right; b = c.bottom
            } else if (Build.VERSION.SDK_INT >= 28) {
                insets.displayCutout?.let { dc ->
                    l = dc.safeInsetLeft; t = dc.safeInsetTop; r = dc.safeInsetRight; b = dc.safeInsetBottom
                }
            }
            v.setPadding(l, t, r, b)
            insets
        }
        addView(doubleTapArc, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(controlsLayer, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    private fun cycleSleepTimer() {
        removeCallbacks(sleepTimerRunnable)
        sleepTimerMin = when (sleepTimerMin) {
            0 -> 15
            15 -> 30
            30 -> 60
            else -> 0
        }
        if (sleepTimerMin > 0) {
            postDelayed(sleepTimerRunnable, sleepTimerMin * 60_000L)
            timerBtn.setImageDrawable(YueIcons.stroke(activity, YueIcons.CLOCK, Color.parseColor("#64B5F6"), 21f))
            showHud(activity.getString(R.string.fs_sleep_timer_on, sleepTimerMin), 1200L)
        } else {
            timerBtn.setImageDrawable(YueIcons.stroke(activity, YueIcons.CLOCK, Color.WHITE, 21f))
            showHud(activity.getString(R.string.fs_sleep_timer_off), 1000L)
        }
    }

    private fun iconButton(path: String, descRes: Int, click: () -> Unit): ImageView = ImageView(activity).apply {
        scaleType = ImageView.ScaleType.CENTER
        setImageDrawable(YueIcons.stroke(activity, path, Color.WHITE, 21f))
        background = YueTheme.ripple(activity, Color.TRANSPARENT, 21f, true)
        contentDescription = activity.getString(descRes)
        layoutParams = LinearLayout.LayoutParams(YueTheme.dp(activity, 42f), YueTheme.dp(activity, 42f))
        setOnClickListener { click() }
    }

    // ---- Video lifecycle -----------------------------------------------------------------------

    fun updateSeekPreview(bmp: android.graphics.Bitmap) {
        if (videoView == null) {
            bmp.recycle()
            return
        }
        val wasGone = hudPreviewImg.visibility != VISIBLE
        hudPreviewImg.setImageBitmap(bmp)
        if (mode == Mode.SEEK && hudBox.visibility == VISIBLE) {
            if (wasGone) {
                hudPreviewImg.alpha = 0f
                hudPreviewImg.visibility = VISIBLE
                hudPreviewImg.animate().alpha(1f).setDuration(120L)
                    .setInterpolator(vn.tp.yue.ui.YueMotion.DECELERATE).start()
            }
        }
    }

    fun setVideoAspect(w: Int, h: Int) {
        if (w > 0 && h > 0) {
            videoW = w
            videoH = h
            if (fill) applyVideoFill(true, animate = false)
        }
    }

    private fun computeFillScale(): Float {
        val vw = width.toFloat()
        val vh = height.toFloat()
        if (vw <= 0f || vh <= 0f || videoW <= 0 || videoH <= 0) return 1.22f
        val screenRatio = vw / vh
        val videoRatio = videoW.toFloat() / videoH.toFloat()
        val ratio = if (screenRatio > videoRatio) screenRatio / videoRatio else videoRatio / screenRatio
        return ratio.coerceIn(1.10f, 1.85f)
    }

    private fun applyVideoFill(filled: Boolean, animate: Boolean = true) {
        val v = videoView ?: return
        val target = if (filled) computeFillScale() else 1f
        v.animate().cancel()
        if (animate) {
            v.animate().scaleX(target).scaleY(target).setDuration(220L)
                .setInterpolator(vn.tp.yue.ui.YueMotion.DECELERATE).start()
        } else {
            v.scaleX = target
            v.scaleY = target
        }
    }

    /** Show the page's fullscreen view under the control layer. */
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
        hudPreviewImg.setImageDrawable(null)
        hudPreviewImg.visibility = GONE
        controlsLayer.requestApplyInsets()
        setControlsShown(true)
    }

    fun clearVideo() {
        removeCallbacks(sleepTimerRunnable)
        sleepTimerMin = 0
        timerBtn.setImageDrawable(YueIcons.stroke(activity, YueIcons.CLOCK, Color.WHITE, 21f))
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
        hudPreviewImg.setImageDrawable(null)
        hudPreviewImg.visibility = GONE
        hudBox.visibility = GONE
    }

    private fun resetSessionState() {
        removeCallbacks(holdRunnable)
        removeCallbacks(hideControlsRunnable)
        mode = Mode.NONE
        pinchEndedThisTouch = false
        holdArmed = false
        locked = false
        fill = false
        speedIndex = SPEEDS.indexOf(1f)
        speedBtn.text = speedLabel(1f)
        lockBtn.setImageDrawable(YueIcons.stroke(activity, YueIcons.UNLOCK, Color.WHITE, 21f))
        lockBtn.contentDescription = activity.getString(R.string.fs_ctrl_lock)
        topBar.visibility = VISIBLE
    }

    // ---- Controls visibility -------------------------------------------------------------------

    private fun setControlsShown(show: Boolean) {
        removeCallbacks(hideControlsRunnable)
        if (show) {
            if (videoView == null) return
            topBar.visibility = if (locked) GONE else VISIBLE
            downloadBtn.visibility = VISIBLE
            controlsLayer.bringToFront()
            hudBox.bringToFront()
            if (controlsLayer.visibility != VISIBLE) {
                controlsLayer.visibility = VISIBLE
                controlsLayer.animate().cancel()
                controlsLayer.animate().alpha(1f).setDuration(160L).start()
            }
            postDelayed(hideControlsRunnable, CONTROLS_TIMEOUT_MS)
        } else if (controlsLayer.visibility == VISIBLE) {
            controlsLayer.animate().cancel()
            controlsLayer.animate().alpha(0f).setDuration(200L).withEndAction {
                controlsLayer.visibility = GONE
            }.start()
        }
    }

    private fun bumpControls() = setControlsShown(true)

    private fun toggleLock() {
        locked = !locked
        lockBtn.setImageDrawable(YueIcons.stroke(activity, if (locked) YueIcons.LOCK else YueIcons.UNLOCK, Color.WHITE, 21f))
        lockBtn.contentDescription = activity.getString(if (locked) R.string.fs_ctrl_unlock else R.string.fs_ctrl_lock)
        showHud(activity.getString(if (locked) R.string.fs_hud_locked else R.string.fs_hud_unlocked), 900L)
        setControlsShown(true)
    }

    private fun isOnView(v: View, ev: MotionEvent): Boolean {
        if (v.visibility != VISIBLE || controlsLayer.visibility != VISIBLE) return false
        val loc = IntArray(2)
        val self = IntArray(2)
        v.getLocationOnScreen(loc)
        getLocationOnScreen(self)
        val x = ev.x + self[0]
        val y = ev.y + self[1]
        return x >= loc[0] && x <= loc[0] + v.width && y >= loc[1] && y <= loc[1] + v.height
    }

    // ---- Touch handling ------------------------------------------------------------------------

    override fun requestDisallowInterceptTouchEvent(disallowIntercept: Boolean) {
        // Keep overlay interception working even when Chromium's fullscreen video claims touch events.
        if (gesturesEnabled && !locked && disallowIntercept) return
        super.requestDisallowInterceptTouchEvent(disallowIntercept)
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (videoView == null) return false
        if (locked) {
            // Everything is blocked except the lock button itself, for the whole touch.
            if (ev.actionMasked == MotionEvent.ACTION_DOWN) lockTouchToButton = isOnView(lockBtn, ev)
            if (lockTouchToButton) {
                if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) lockTouchToButton = false
                return false
            }
            mode = Mode.LOCKED
            return true
        }
        if (doubleTapDetector.onTouchEvent(ev)) {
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
                val onButtons = isOnView(topBar, ev) || isOnView(lockBtn, ev)
                if (!onButtons) {
                    setControlsShown(true)
                    if (gesturesEnabled && inSafeBand(ev.x, ev.y)) {
                        holdArmed = true
                        postDelayed(holdRunnable, longPressMs)
                    }
                }
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                cancelHoldTimer()
                if (gesturesEnabled && ev.pointerCount == 2) {
                    startPinch(ev)
                    return true
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (mode == Mode.HOLD) return true
                if (ev.pointerCount > 1) return false
                if (abs(ev.x - startX) > touchSlop || abs(ev.y - startY) > touchSlop) cancelHoldTimer()
                if (gesturesEnabled && detectAndStartGesture(ev, width.coerceAtLeast(1), height.coerceAtLeast(1))) return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                cancelHoldTimer()
                if (mode == Mode.HOLD) {
                    endHold()
                    return true
                }
            }
        }
        return false
    }

    private fun inSafeBand(x: Float, y: Float): Boolean {
        val w = width.coerceAtLeast(1)
        val h = height.coerceAtLeast(1)
        return y in (h * 0.14f)..(h * 0.84f) && x in (w * 0.07f)..(w * 0.93f)
    }

    private fun cancelHoldTimer() {
        if (holdArmed) {
            holdArmed = false
            removeCallbacks(holdRunnable)
        }
    }

    private fun startHold() {
        if (!holdArmed || locked || videoView == null) return
        holdArmed = false
        mode = Mode.HOLD
        // Take the gesture from the page now, so a still finger does not become a page tap.
        parent?.requestDisallowInterceptTouchEvent(true)
        host.onHoldFastPlay(true)
        setControlsShown(false)
        showHud(activity.getString(R.string.fs_hud_hold_fast), 0L)
        performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
    }

    private fun endHold() {
        mode = Mode.NONE
        host.onHoldFastPlay(false)
        removeCallbacks(hideHudRunnable)
        postDelayed(hideHudRunnable, 300L)
    }

    private fun startPinch(ev: MotionEvent) {
        mode = Mode.PINCH
        pinchStartDist = spacing(ev).coerceAtLeast(1f)
        pinchScale = 1f
    }

    private fun spacing(ev: MotionEvent): Float =
        if (ev.pointerCount < 2) 0f else hypot(ev.getX(0) - ev.getX(1), ev.getY(0) - ev.getY(1))

    private fun detectAndStartGesture(ev: MotionEvent, w: Int, h: Int): Boolean {
        if (pinchEndedThisTouch || ev.pointerCount > 1) return false
        if (!inSafeBand(startX, startY)) return false
        val dx = ev.x - startX
        val dy = ev.y - startY
        if (abs(dx) > touchSlop && abs(dx) > abs(dy) * 1.5f) {
            mode = Mode.SEEK
            val (posMs, durMs) = host.getPlaybackPositionMs()
            seekBasePosMs = posMs.coerceAtLeast(0L)
            seekDurMs = durMs.coerceAtLeast(0L)
            lastLiveScrubMs = 0L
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

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_POINTER_DOWN && ev.pointerCount == 2 &&
            gesturesEnabled && !locked && mode != Mode.PINCH && mode != Mode.LOCKED
        ) {
            cancelHoldTimer()
            pendingSeekSec = 0
            startPinch(ev)
            return true
        }
        when (mode) {
            Mode.LOCKED -> {
                if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
                    setControlsShown(true)
                    showHud(activity.getString(R.string.fs_hud_locked), 700L)
                }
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
                                applyVideoFill(fill, animate = true)
                                host.onSetCueSafe(fill)
                                showHud(activity.getString(if (fill) R.string.fs_hud_fill else R.string.fs_hud_fit), 800L)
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
                    if (pinchEndedThisTouch || ev.pointerCount > 1 || !gesturesEnabled || !detectAndStartGesture(ev, width.coerceAtLeast(1), height.coerceAtLeast(1))) {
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
                removeCallbacks(hideHudRunnable)
                when (mode) {
                    Mode.BRIGHTNESS -> {
                        val delta = (startY - ev.y) / (h * 0.65f)
                        val next = (startBrightness + delta).coerceIn(0.04f, 1f)
                        val lp = activity.window.attributes
                        lp.screenBrightness = next
                        activity.window.attributes = lp
                        showHud("${activity.getString(R.string.hud_brightness)} ${(next * 100).toInt()}%", 0L)
                    }
                    Mode.VOLUME -> {
                        val delta = (startY - ev.y) / (h * 0.6f)
                        val nextVol = (startVolume + delta * maxVolume).toInt().coerceIn(0, maxVolume)
                        audioMgr?.setStreamVolume(AudioManager.STREAM_MUSIC, nextVol, 0)
                        val pct = ((nextVol * 100f) / maxVolume).toInt()
                        showHud("${activity.getString(R.string.hud_volume)} $pct%", 0L)
                    }
                    Mode.SEEK -> {
                        val rawDx = ev.x - startX
                        val effectiveDx = if (abs(rawDx) > touchSlop) rawDx - kotlin.math.sign(rawDx) * touchSlop else 0f
                        val maxRangeSec = if (seekDurMs >= 20L * 60_000L) {
                            ((seekDurMs / 1000L) * 0.04f).toInt().coerceIn(90, 300)
                        } else 90
                        pendingSeekSec = ((effectiveDx / (w * 0.75f)) * maxRangeSec.toFloat()).toInt().coerceIn(-maxRangeSec, maxRangeSec)
                        val sign = if (pendingSeekSec >= 0) "+" else ""
                        if (seekDurMs > 0L) {
                            val targetMs = (seekBasePosMs + pendingSeekSec * 1000L).coerceIn(0L, seekDurMs)
                            val frac = (targetMs.toFloat() / seekDurMs.toFloat()).coerceIn(0f, 1f)
                            showHud("${formatMs(targetMs)} / ${formatMs(seekDurMs)}  ($sign${pendingSeekSec}s)", 0L, Gravity.CENTER, frac)
                            val now = android.os.SystemClock.uptimeMillis()
                            if (now - lastLiveScrubMs >= 200L) {
                                lastLiveScrubMs = now
                                host.onSeekToSeconds(targetMs / 1000L)
                            }
                        } else {
                            showHud("$sign${pendingSeekSec}s", 0L)
                        }
                    }
                    else -> {}
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (mode == Mode.SEEK && pendingSeekSec != 0 && ev.actionMasked == MotionEvent.ACTION_UP) {
                    if (seekDurMs > 0L) {
                        val targetMs = (seekBasePosMs + pendingSeekSec * 1000L).coerceIn(0L, seekDurMs)
                        host.onSeekToSeconds(targetMs / 1000L)
                    } else {
                        host.onSeekBySeconds(pendingSeekSec)
                    }
                }
                mode = Mode.NONE
                postDelayed(hideHudRunnable, 650L)
            }
        }
        return true
    }

    private fun formatMs(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val h = totalSec / 3600L
        val m = (totalSec % 3600L) / 60L
        val s = totalSec % 60L
        return if (h > 0) String.format("%d:%02d:%02d", h, m, s) else String.format("%02d:%02d", m, s)
    }

    /** [autoHideMs] 0 keeps the HUD up until the gesture ends. */
    private fun showHud(text: String, autoHideMs: Long, gravity: Int = Gravity.CENTER, progressFrac: Float = -1f) {
        val margin = YueTheme.dp(activity, 28f)
        val lp = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, gravity).apply {
            setMargins(margin, margin, margin, margin)
        }
        if (hudBox.parent !== this) {
            (hudBox.parent as? android.view.ViewGroup)?.removeView(hudBox)
            addView(hudBox, lp)
        } else {
            hudBox.layoutParams = lp
        }
        hudBox.bringToFront()
        hudTv.text = text
        if (progressFrac in 0f..1f) {
            hudWaveform.progress = progressFrac
            hudWaveform.visibility = VISIBLE
            if (hudPreviewImg.drawable != null) hudPreviewImg.visibility = VISIBLE
        } else {
            hudWaveform.visibility = GONE
            hudPreviewImg.visibility = GONE
        }
        hudBox.visibility = VISIBLE
        removeCallbacks(hideHudRunnable)
        if (autoHideMs > 0) postDelayed(hideHudRunnable, autoHideMs)
    }

    private fun speedLabel(rate: Float): String =
        if (rate == rate.toInt().toFloat()) "${rate.toInt()}x" else "${rate}x"

    companion object {
        private val SPEEDS = floatArrayOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 2f).toList()
        private const val CONTROLS_TIMEOUT_MS = 3000L
    }
}
