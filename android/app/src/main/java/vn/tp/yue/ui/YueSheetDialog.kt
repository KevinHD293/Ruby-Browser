package vn.tp.yue.ui

import android.animation.ValueAnimator
import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Color
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import kotlin.math.abs

/**
 * Dialog with Yue's panel motion:
 *  - bottom sheet: rises a short way while fading in; follows the finger when dragged down
 *    (from the handle, or anywhere once its content is scrolled to the top) and closes past
 *    30 % or on a fling; predictive back shrinks it toward the bottom edge;
 *  - centred dialog: grows from 94 % while fading in.
 * The scrim is drawn inside the dialog window (no window-attribute updates per frame) and the
 * screen behind recedes and blurs ([YueMotion.recede]) in step with the panel.
 */
class YueSheetDialog(context: Context, private val bottomSheet: Boolean) :
    Dialog(context, android.R.style.Theme_Translucent_NoTitleBar) {

    private val scrimMax = 0.48f
    private var scrim: View? = null
    private var panel: View? = null
    private var scroller: View? = null
    private var backdrop: View? = null
    private var anim: ValueAnimator? = null
    private var shown = 0f
    private var closing = false
    private var backReg: YueBack.Registration? = null

    /** [scrimView] fills the window (its background becomes the dim), [panelView] is the card. */
    fun attach(scrimView: View, panelView: View, scrollingChild: View? = null) {
        scrim = scrimView
        panel = panelView
        scroller = scrollingChild
        if (bottomSheet && panelView is ViewGroup) installDrag(panelView)
    }

    private fun hostActivity(): Activity? {
        var c: Context? = context
        while (c is ContextWrapper) {
            if (c is Activity) return c
            c = c.baseContext
        }
        return null
    }

    override fun onStart() {
        super.onStart()
        if (shown > 0f || closing) return
        backdrop = hostActivity()?.findViewById<ViewGroup>(android.R.id.content)?.getChildAt(0)
        setShown(0f)
        val p = panel ?: return
        // Wait for the first layout so the glide distance matches the panel's real height.
        p.post {
            anim?.cancel()
            anim = YueMotion.animate(0f, 1f, YueMotion.ENTER_MS, YueMotion.DECELERATE) { setShown(it) }
        }
        backReg = YueBack.register(this, object : YueBack.Handler {
            override fun canHandle() = isShowing && !closing
            override fun onStart(fromLeftEdge: Boolean) { anim?.cancel() }
            override fun onProgress(progress: Float) = backPeek(progress)
            override fun onCancel() {
                anim?.cancel()
                val pv = panel ?: return
                val s0 = pv.scaleX
                val y0 = pv.translationY
                anim = YueMotion.animate(0f, 1f, 220L, YueMotion.STANDARD) { t ->
                    val sc = s0 + (1f - s0) * t
                    pv.scaleX = sc
                    pv.scaleY = sc
                    pv.translationY = y0 * (1f - t)
                    scrim?.setBackgroundColor(Color.argb((255 * scrimMax * (0.6f + 0.4f * t)).toInt(), 0, 0, 0))
                    YueMotion.recede(backdrop, 0.6f + 0.4f * t)
                }
            }
            override fun onBack() {
                if (isCancelableCompat()) cancel()
            }
        })
    }

    private var cancelableFlag = true

    override fun setCancelable(flag: Boolean) {
        cancelableFlag = flag
        super.setCancelable(flag)
    }

    private fun isCancelableCompat(): Boolean = cancelableFlag

    /** 0 = gone, 1 = fully shown. */
    private fun setShown(v: Float) {
        shown = v
        val p = panel
        if (p != null) {
            p.alpha = (v * 1.6f).coerceIn(0f, 1f)
            if (bottomSheet) {
                p.translationY = (1f - v) * p.height.coerceAtLeast(1) * 0.25f
            } else {
                val s = 0.94f + 0.06f * v
                p.scaleX = s
                p.scaleY = s
                p.translationY = (1f - v) * YueTheme.dpF(context, 16f)
            }
        }
        scrim?.setBackgroundColor(Color.argb((255 * scrimMax * v).toInt().coerceIn(0, 255), 0, 0, 0))
        YueMotion.recede(backdrop, v)
    }

    private fun backPeek(progress: Float) {
        val p = panel ?: return
        val k = progress.coerceIn(0f, 1f)
        val s = 1f - 0.1f * k
        p.scaleX = s
        p.scaleY = s
        if (bottomSheet) p.translationY = YueTheme.dpF(context, 24f) * k
        scrim?.setBackgroundColor(Color.argb((255 * scrimMax * (1f - 0.4f * k)).toInt(), 0, 0, 0))
        YueMotion.recede(backdrop, 1f - 0.4f * k)
    }

    override fun dismiss() {
        val act = hostActivity()
        if (closing) return
        if (!isShowing || act == null || act.isFinishing || act.isDestroyed || panel == null) {
            YueMotion.recede(backdrop, 0f)
            backReg?.release()
            super.dismiss()
            return
        }
        closing = true
        backReg?.release()
        anim?.cancel()
        val p = panel!!
        val startY = p.translationY
        val startScale = p.scaleX
        val startShown = shown
        val h = p.height.coerceAtLeast(1).toFloat()
        anim = YueMotion.animate(0f, 1f, YueMotion.EXIT_MS, YueMotion.ACCELERATE, onEnd = {
            YueMotion.recede(backdrop, 0f)
            runCatching { super.dismiss() }
        }) { t ->
            val v = startShown * (1f - t)
            shown = v
            p.alpha = (v * 1.6f).coerceIn(0f, 1f)
            if (bottomSheet) {
                p.translationY = startY + (h * 0.3f - startY).coerceAtLeast(0f) * t
            } else {
                val s = startScale + (0.94f - startScale) * t
                p.scaleX = s
                p.scaleY = s
            }
            scrim?.setBackgroundColor(Color.argb((255 * scrimMax * v).toInt().coerceIn(0, 255), 0, 0, 0))
            YueMotion.recede(backdrop, v)
        }
    }

    // ── drag to dismiss (bottom sheets) ──────────────────────────────────────

    /**
     * Card layout for bottom sheets: steals a downward drag from its children (buttons, grids,
     * the list once scrolled to the top) and hands it to the dialog, so the sheet can be pulled
     * down from anywhere, like Material sheets.
     */
    class DragLinearLayout(context: Context) : android.widget.LinearLayout(context) {
        internal var owner: YueSheetDialog? = null
        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean =
            owner?.dragIntercept(ev) ?: super.onInterceptTouchEvent(ev)
        override fun onTouchEvent(ev: MotionEvent): Boolean =
            owner?.dragTouch(ev) ?: super.onTouchEvent(ev)
    }

    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val flingPx = YueTheme.dpF(context, 1100f)
    private var downX = 0f
    private var downY = 0f
    private var dragging = false
    private var vt: VelocityTracker? = null

    private fun installDrag(group: ViewGroup) {
        (group as? DragLinearLayout)?.owner = this
    }

    private fun canStart(dy: Float, dx: Float): Boolean {
        if (closing || dy < slop || abs(dy) < abs(dx) * 1.2f) return false
        val sc = scroller
        return sc == null || !sc.canScrollVertically(-1)
    }

    private fun begin(ev: MotionEvent) {
        downX = ev.rawX
        downY = ev.rawY
        dragging = false
        vt?.recycle()
        vt = VelocityTracker.obtain().also { it.addMovement(ev) }
    }

    internal fun dragIntercept(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> begin(ev)
            MotionEvent.ACTION_MOVE -> {
                vt?.addMovement(ev)
                if (!dragging && canStart(ev.rawY - downY, ev.rawX - downX)) {
                    dragging = true
                    anim?.cancel()
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (!dragging) { vt?.recycle(); vt = null }
        }
        return dragging
    }

    internal fun dragTouch(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> begin(ev)
            MotionEvent.ACTION_MOVE -> {
                vt?.addMovement(ev)
                if (!dragging && canStart(ev.rawY - downY, ev.rawX - downX)) {
                    dragging = true
                    anim?.cancel()
                }
                if (dragging) track(ev)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                vt?.addMovement(ev)
                if (dragging) release() else { vt?.recycle(); vt = null }
            }
        }
        return true // the card swallows taps on its empty parts (never reaching the scrim)
    }

    private fun track(ev: MotionEvent) {
        val pv = panel ?: return
        val dy = (ev.rawY - downY - slop).coerceAtLeast(0f)
        pv.translationY = dy
        val h = pv.height.coerceAtLeast(1).toFloat()
        val v = (1f - dy / h).coerceIn(0f, 1f)
        shown = v
        scrim?.setBackgroundColor(Color.argb((255 * scrimMax * v).toInt(), 0, 0, 0))
        YueMotion.recede(backdrop, v)
    }

    private fun release() {
        val pv = panel ?: return
        vt?.computeCurrentVelocity(1000)
        val vy = vt?.yVelocity ?: 0f
        vt?.recycle(); vt = null
        dragging = false
        val h = pv.height.coerceAtLeast(1).toFloat()
        if ((pv.translationY > h * 0.3f || vy > flingPx) && cancelableFlag) {
            cancel()
            return
        }
        anim?.cancel()
        val from = pv.translationY
        val fromShown = shown
        anim = YueMotion.animate(0f, 1f, 260L, YueMotion.STANDARD) { t ->
            pv.translationY = from * (1f - t)
            val v = fromShown + (1f - fromShown) * t
            shown = v
            scrim?.setBackgroundColor(Color.argb((255 * scrimMax * v).toInt(), 0, 0, 0))
            YueMotion.recede(backdrop, v)
        }
    }
}
