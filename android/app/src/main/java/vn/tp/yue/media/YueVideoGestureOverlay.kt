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
        fun onToggleRotation()
        fun onPip()
        fun hasDownloads(): Boolean
        fun onDownload()
        fun onSetRate(rate: Float)
        fun onHoldFastPlay(active: Boolean)
        fun onSetFill(fill: Boolean)
    }

    var gesturesEnabled = true

    private val touchSlop = ViewConfiguration.get(activity).scaledTouchSlop.coerceAtLeast(YueTheme.dp(activity, 14f))
    private val longPressMs = 450L
    private val hudTv: TextView = YueTheme.text(activity, "", 15f, Color.WHITE, medium = true).apply {
        gravity = Gravity.CENTER
        background = YueTheme.rounded(Color.parseColor("#B8121418"), 20f, activity)
        setPadding(YueTheme.dp(activity, 18f), YueTheme.dp(activity, 10f), YueTheme.dp(activity, 18f), YueTheme.dp(activity, 10f))
        visibility = GONE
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
    private var holdArmed = false
    private var lockTouchToButton = false
    private val audioMgr = activity.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    private var videoView: View? = null
    private var locked = false
    private var fill = false
    private var speedIndex = SPEEDS.indexOf(1f)

    private val hideHudRunnable = Runnable { hudTv.visibility = GONE }
    private val hideControlsRunnable = Runnable { setControlsShown(false) }
    private val holdRunnable = Runnable { startHold() }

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
        addView(downloadBtn)
    }
    private val lockBtn: ImageView = iconButton(YueIcons.LOCK, R.string.fs_ctrl_lock) { toggleLock() }.apply {
        background = YueTheme.rounded(Color.parseColor("#8C121418"), 24f, activity)
        layoutParams = LayoutParams(YueTheme.dp(activity, 46f), YueTheme.dp(activity, 46f))
    }

    init {
        val m = YueTheme.dp(activity, 12f)
        controlsLayer.addView(topBar, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END).apply {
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
        addView(controlsLayer, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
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

    /** Show the page's fullscreen view under the control layer. */
    fun showVideo(view: View) {
        videoView?.let { if (it.parent === this) removeView(it) }
        (view.parent as? android.view.ViewGroup)?.removeView(view)
        videoView = view
        addView(view, 0, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        resetSessionState()
        controlsLayer.requestApplyInsets()
        setControlsShown(true)
    }

    fun clearVideo() {
        videoView?.let { if (it.parent === this) removeView(it) }
        videoView = null
        if (mode == Mode.HOLD) host.onHoldFastPlay(false)
        resetSessionState()
        controlsLayer.visibility = GONE
        controlsLayer.alpha = 0f
        hudTv.visibility = GONE
    }

    private fun resetSessionState() {
        removeCallbacks(holdRunnable)
        removeCallbacks(hideControlsRunnable)
        mode = Mode.NONE
        holdArmed = false
        locked = false
        fill = false
        speedIndex = SPEEDS.indexOf(1f)
        speedBtn.text = speedLabel(1f)
        lockBtn.setImageDrawable(YueIcons.stroke(activity, YueIcons.LOCK, Color.WHITE, 21f))
        lockBtn.contentDescription = activity.getString(R.string.fs_ctrl_lock)
        topBar.visibility = VISIBLE
    }

    // ---- Controls visibility -------------------------------------------------------------------

    private fun setControlsShown(show: Boolean) {
        removeCallbacks(hideControlsRunnable)
        if (show) {
            if (videoView == null) return
            topBar.visibility = if (locked) GONE else VISIBLE
            downloadBtn.visibility = if (host.hasDownloads()) VISIBLE else GONE
            controlsLayer.bringToFront()
            hudTv.bringToFront()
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
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                mode = Mode.NONE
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
        if (!inSafeBand(startX, startY)) return false
        val dx = ev.x - startX
        val dy = ev.y - startY
        if (abs(dx) > touchSlop && abs(dx) > abs(dy) * 1.5f) {
            mode = Mode.SEEK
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
                        if (ev.pointerCount >= 2) pinchScale = spacing(ev) / pinchStartDist
                    }
                    MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        if (ev.actionMasked != MotionEvent.ACTION_CANCEL) {
                            val nextFill = when {
                                pinchScale >= 1.12f -> true
                                pinchScale <= 0.89f -> false
                                else -> fill
                            }
                            if (nextFill != fill) {
                                fill = nextFill
                                host.onSetFill(fill)
                                showHud(activity.getString(if (fill) R.string.fs_hud_fill else R.string.fs_hud_fit), 800L)
                            }
                        }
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
                    startX = ev.x
                    startY = ev.y
                    pendingSeekSec = 0
                    return true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!gesturesEnabled || !detectAndStartGesture(ev, width.coerceAtLeast(1), height.coerceAtLeast(1))) {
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
                        val dx = ev.x - startX
                        pendingSeekSec = ((dx / w) * 60f).toInt().coerceIn(-90, 90)
                        val sign = if (pendingSeekSec >= 0) "+" else ""
                        showHud("$sign${pendingSeekSec}s", 0L)
                    }
                    else -> {}
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (mode == Mode.SEEK && pendingSeekSec != 0 && ev.actionMasked == MotionEvent.ACTION_UP) {
                    host.onSeekBySeconds(pendingSeekSec)
                }
                mode = Mode.NONE
                postDelayed(hideHudRunnable, 650L)
            }
        }
        return true
    }

    /** [autoHideMs] 0 keeps the HUD up until the gesture ends. */
    private fun showHud(text: String, autoHideMs: Long) {
        if (hudTv.parent !== this) {
            (hudTv.parent as? android.view.ViewGroup)?.removeView(hudTv)
            addView(hudTv, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER))
        }
        hudTv.bringToFront()
        hudTv.text = text
        hudTv.visibility = VISIBLE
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
