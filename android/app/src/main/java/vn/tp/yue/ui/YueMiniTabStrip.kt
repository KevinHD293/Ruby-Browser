package vn.tp.yue.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import vn.tp.yue.R
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * Velo-style tab strip: pulling the toolbar away from its screen edge lifts a row of
 * tab preview cards out of the bar. Sliding the finger sideways picks a tab (the whole
 * screen width maps onto the tab list), releasing opens it. A short flick leaves the
 * strip open in tap mode: tap a card to open it, tap the dimmed page to close.
 *
 * Ruby addition: in tap mode a vertical swipe-up starting on a card closes that tab.
 *
 * One view drawing everything; added to the root only while open.
 */
class YueMiniTabStrip(context: Context, private val host: Host) : View(context) {

    interface Host {
        fun count(): Int
        fun active(): Int
        fun thumbnail(index: Int): Bitmap?
        fun isNtp(index: Int): Boolean
        fun label(index: Int): String
        fun pageBackground(): Int
        fun accent(): Int
        fun isDark(): Boolean
        fun select(index: Int)
        fun closeTab(index: Int)
        fun newTab()
        fun onStripClosed()
    }

    private val density = resources.displayMetrics.density
    private val cardW = 96f * density
    private val imgH = cardW * 338f / 270f
    private val cardH = imgH + 26f * density
    private val gap = 10f * density
    private val margin = 16f * density

    private val scrim = Paint()
    private val card = Paint(Paint.ANTI_ALIAS_FLAG)
    private val img = Paint(Paint.FILTER_BITMAP_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.2f * density
    }
    private val label = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 11.5f * density
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }
    private val hint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 20f * density
        textAlign = Paint.Align.CENTER
    }
    private val cardPath = Path()
    private val imgPath = Path()
    private val matrix = Matrix()
    private val rubyMark = (context.getDrawable(R.drawable.ruby_mark)?.mutate())

    private var labels = arrayOf<String>()
    private var thumbs = arrayOf<Bitmap?>()
    private var ntpFlags = booleanArrayOf()
    private var count = 0
    private var selected = -1
    /** Up from a bottom bar (-1) or down from a top bar (+1). */
    private var direction = -1
    /** View y of the bar edge the strip grows from. */
    private var anchorY = 0f
    private var scroll = 0f
    private var appear = 0f
    private var closing = false
    private var phaseStart = 0L
    private var phaseFrom = 0f
    private var scrubbing = false
    private var openX = 0f
    private var movedSinceOpen = false
    private var tapMode = false
    private var downX = 0f
    private var downY = 0f
    private var downOnCards = false
    private var downPlus = false
    private var downIndex = -1
    private var gestureMode = 0 // 0 none, 1 scrub, 2 close-drag
    private var dragIndex = -1
    private var dragDy = 0f
    private var dragLastY = 0f
    private var dragLastT = 0L
    private var dragVelY = 0f // px/ms, positive = moving up
    private var dragScale = 1f
    private var liftArmed = false
    // Velo TabStrip dismiss: the closed card keeps flying as a ghost while the
    // remaining cards collapse into its slot; the tab closes when both finish.
    private var ghostOn = false
    private var ghostThumb: Bitmap? = null
    private var ghostLabel = ""
    private var ghostNtp = false
    private var ghostX = 0f
    private var ghostFromDy = 0f
    private var ghostDy = 0f
    private var ghostToDy = 0f
    private var ghostStart = 0L
    private var collapseFrom = -1
    private var collapseStart = 0L
    private var collapse = 0f
    private var pendingClose = -1
    private var hintText = ""
    private var cardBg = 0
    private var accentColor = 0

    init {
        isClickable = true
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        val r = 14f * density
        cardPath.addRoundRect(0f, 0f, cardW, cardH, r, r, Path.Direction.CW)
        imgPath.addRoundRect(
            0f, 0f, cardW, imgH,
            floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f), Path.Direction.CW
        )
    }

    fun setColors(dark: Boolean, accent: Int, bg: Int) {
        cardBg = if (dark) 0xFF1E222B.toInt() else 0xFFFFFFFF.toInt()
        label.setColor(if (dark) 0xFFE8ECF4.toInt() else 0xFF1A1F2B.toInt())
        hint.setColor(0xE6FFFFFF.toInt())
        ring.setColor(accent)
        accentColor = accent
        card.color = cardBg
        scrim.setColor(0xFF000000.toInt())
        rubyMark?.setTint(accent)
        rubyMark?.alpha = 255
    }

    fun isOpen(): Boolean = parent != null && !closing
    fun isScrubbing(): Boolean = scrubbing

    /** Opens over [parent], growing from the bar edge at window y [anchorY] in [direction]. */
    fun open(parent: android.widget.FrameLayout, anchorY: Float, direction: Int, fingerX: Float) {
        if (host.count() <= 0) return
        reloadData()
        selected = max(0, min(count - 1, host.active()))
        this.direction = direction
        val loc = IntArray(2)
        parent.getLocationInWindow(loc)
        this.anchorY = anchorY - loc[1]
        openX = fingerX
        scrubbing = true
        movedSinceOpen = false
        tapMode = false
        closing = false
        gestureMode = 0
        dragIndex = -1
        dragDy = 0f
        ghostOn = false
        ghostThumb = null
        collapseFrom = -1
        collapse = 0f
        pendingClose = -1
        liftArmed = false
        hintText = "Rê để chọn tab · thả tay để mở"
        if (parent !== parentView) {
            (parentView?.parent as? android.view.ViewGroup)?.removeView(this)
            parentView = parent
            parent.addView(this, android.view.ViewGroup.LayoutParams(
                android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                android.view.ViewGroup.LayoutParams.MATCH_PARENT))
        }
        scroll = targetScroll(width)
        appear = 0f
        startPhase(false)
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
    }

    private var parentView: android.view.View? = null

    /** Reloads labels/thumbnails/count without closing (after a card was closed). */
    fun refreshData() {
        if (parent == null) return
        reloadData()
        selected = max(0, min(count - 1, host.active()))
        invalidate()
    }

    /** Closes; [pick] >= 0 opens that tab once the strip is gone. */
    fun close(pick: Int) {
        if (parent == null || closing) return
        closing = true
        scrubbing = false
        if (pick >= 0) {
            host.select(pick)
        }
        startPhase(true)
    }

    /** Removes at once (layout change, pause, fullscreen video). */
    fun dismissNow() {
        removeCallbacks(tick)
        closing = false
        scrubbing = false
        val was = parent != null
        (parent as? android.view.ViewGroup)?.removeView(this)
        parentView = null
        labels = arrayOf()
        thumbs = arrayOf()
        ntpFlags = booleanArrayOf()
        count = 0
        if (was) host.onStripClosed()
    }

    private fun reloadData() {
        count = host.count()
        labels = Array(count) { i ->
            val l = host.label(i)
            TextUtils.ellipsize(l ?: "", label, cardW - 12f * density, TextUtils.TruncateAt.END).toString()
        }
        thumbs = Array(count) { i -> host.thumbnail(i)?.takeIf { !it.isRecycled } }
        ntpFlags = BooleanArray(count) { i -> host.isNtp(i) }
    }

    private fun startPhase(out: Boolean) {
        phaseStart = android.os.SystemClock.uptimeMillis()
        phaseFrom = appear
        removeCallbacks(tick)
        if (!android.animation.ValueAnimator.areAnimatorsEnabled()) {
            appear = if (out) 0f else 1f
            if (out) {
                dismissNow()
                return
            }
            invalidate()
            return
        }
        postOnAnimation(tick)
    }

    private val tick = Runnable { frame() }

    private fun frame() {
        if (parent == null) return
        val t = android.os.SystemClock.uptimeMillis() - phaseStart
        var again = false
        if (closing) {
            val f = min(1f, t / OUT_MS)
            appear = phaseFrom * (1f - f * f)
            if (f >= 1f) {
                dismissNow()
                return
            }
            again = true
        } else if (appear < 1f) {
            val f = min(1f, t / IN_MS)
            val e = 1f - (1f - f) * (1f - f) * (1f - f)
            appear = phaseFrom + (1f - phaseFrom) * e
            again = f < 1f
        }
        // Velo TabStrip: the dismissed card flies off as a ghost (ease-in) while
        // the cards after it collapse into the gap (ease-out); the tab itself is
        // closed once both animations are done.
        val now = android.os.SystemClock.uptimeMillis()
        if (ghostOn) {
            val f = min(1f, (now - ghostStart) / GHOST_MS)
            ghostDy = ghostFromDy + (ghostToDy - ghostFromDy) * f * f
            if (f >= 1f) {
                ghostOn = false
                ghostThumb = null
            }
            again = true
        }
        if (collapseFrom >= 0) {
            val f = min(1f, (now - collapseStart) / COLLAPSE_MS)
            collapse = (1f - f) * (1f - f) * (1f - f)
            if (f >= 1f) {
                collapseFrom = -1
                collapse = 0f
            }
            again = true
        }
        if (pendingClose >= 0 && !ghostOn && collapseFrom < 0) {
            val idx = pendingClose
            pendingClose = -1
            host.closeTab(idx)
            refreshData()
            again = true
        }
        val want = targetScroll(width)
        val d = want - scroll
        if (abs(d) > 0.5f) {
            scroll += d * 0.28f
            again = true
        } else {
            scroll = want
        }
        invalidate()
        if (again && isAttachedToWindow) postOnAnimation(tick)
    }

    private fun kick() {
        removeCallbacks(tick)
        if (isAttachedToWindow) postOnAnimation(tick)
    }

    // ------------------------------------------------------------------ geometry

    private fun rowWidth() = (count + 1) * cardW + count * gap

    private fun targetScroll(w: Int): Float {
        val row = rowWidth()
        if (row + 2 * margin <= w) return -(w - row) / 2f
        val centre = selected * (cardW + gap) + cardW / 2f
        val s = centre - w / 2f
        return max(-margin, min(row + margin - w, s))
    }

    private fun rowTop(): Float {
        val lift = (1f - appear) * 24f * density
        val off = 14f * density
        return if (direction < 0) anchorY - off - cardH + lift else anchorY + off - lift
    }

    private fun slotIndexAt(x: Float, y: Float): Int {
        val top = rowTop()
        if (y < top - 12f * density || y > top + cardH + 12f * density) return -1
        val rx = x + scroll
        if (rx < 0f) return -1
        val i = (rx / (cardW + gap)).toInt()
        if (i > count || rx - i * (cardW + gap) > cardW) return -1
        return i
    }

    private fun cardAt(x: Float, y: Float): Int = slotIndexAt(x, y).takeIf { it in 0 until count } ?: -1
    private fun plusAt(x: Float, y: Float): Boolean = slotIndexAt(x, y) == count

    // ------------------------------------------------------------------ scrub (same finger that opened it)

    fun scrubTo(x: Float) {
        if (!scrubbing || count == 0) return
        if (abs(x - openX) > 16f * density) movedSinceOpen = true
        if (!movedSinceOpen) return
        val w = width
        // Slot `count` is the trailing "+" card: scrubbing onto it opens a new tab.
        setSelected(stripSlotForX(x - margin, max(1f, w - 2 * margin), count))
    }

    fun endScrub(cancelled: Boolean) {
        if (!scrubbing) return
        scrubbing = false
        if (cancelled) {
            close(-1)
        } else if (movedSinceOpen) {
            if (selected >= count) {
                host.newTab()
                close(-1)
            } else {
                close(selected)
            }
        } else {
            tapMode = true
            hintText = "Chạm để mở tab · vuốt lên thẻ để đóng"
            invalidate()
        }
    }

    private fun setSelected(i: Int) {
        // `count` is the trailing "+" (new tab) slot while scrubbing.
        if (i != selected && i in 0..count) {
            selected = i
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            kick()
        }
    }

    // ------------------------------------------------------------------ touch (tap mode + card close)

    override fun onTouchEvent(ev: MotionEvent): Boolean {
        if (closing || pendingClose >= 0) return true
        if (!tapMode) return true // the opening gesture is fed via scrubTo / endScrub
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = ev.x
                downY = ev.y
                val i = cardAt(ev.x, ev.y)
                downOnCards = i >= 0
                downPlus = plusAt(ev.x, ev.y)
                downIndex = i
                gestureMode = 0
                dragDy = 0f
                dragScale = 1f
                dragVelY = 0f
                liftArmed = false
                dragLastY = ev.y
                dragLastT = ev.eventTime
                if (i >= 0) setSelected(i)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = ev.x - downX
                val up = downY - ev.y
                when (gestureMode) {
                    0 -> {
                        if (downIndex >= 0 && up > density * 14f && up > abs(dx) * 1.4f) {
                            gestureMode = 2
                            dragIndex = downIndex
                        } else if (downOnCards && abs(dx) > 12f * density) {
                            gestureMode = 1
                        }
                    }
                    1 -> setSelected(stripIndexForX(ev.x - margin, max(1f, width - 2 * margin), count))
                    2 -> {
                        val now = ev.eventTime
                        val dt = (now - dragLastT).coerceAtLeast(1L)
                        val inst = (dragLastY - ev.y) / dt
                        dragVelY = dragVelY * 0.65f + inst * 0.35f
                        dragLastY = ev.y
                        dragLastT = now
                        dragDy = max(0f, downY - ev.y)
                        val armed = dragDy >= cardH * 0.33f
                        if (armed != liftArmed) {
                            liftArmed = armed
                            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        }
                        invalidate()
                    }
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                if (gestureMode == 2) {
                    if (dragIndex >= 0 && dismissOnRelease(dragDy, dragVelY * 1000f)) {
                        dismissCard(dragIndex)
                    } else {
                        animateDragBack()
                        gestureMode = 0
                        dragScale = 1f
                    }
                } else {
                    val still = abs(ev.x - downX) < 12f * density && abs(ev.y - downY) < 12f * density
                    when {
                        downPlus && still -> {
                            host.newTab()
                            close(-1)
                        }
                        downOnCards -> close(selected.takeIf { it in 0 until count } ?: -1)
                        still -> close(-1)
                    }
                    gestureMode = 0
                }
                downIndex = -1
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                if (gestureMode == 2) animateDragBack()
                gestureMode = 0
                dragIndex = -1
                dragDy = 0f
                dragScale = 1f
                liftArmed = false
                downIndex = -1
                downPlus = false
                return true
            }
            else -> return true
        }
    }

    private val IN_MS = 220f
    private val OUT_MS = 160f
    private val GHOST_MS = 200f
    private val COLLAPSE_MS = 220f
    private val flingPx get() = density * 650f // px/s, Velo stripDismissOnRelease

    /** Velo stripDismissOnRelease: [dy] upward px so far, [velY] px/s (positive = up). */
    private fun dismissOnRelease(dy: Float, velY: Float): Boolean {
        if (cardH <= 0f) return false
        if (dy >= cardH * 0.33f) {
            return velY == 0f || velY > 0f || abs(velY) < flingPx
        }
        return dy > cardH * 0.12f && abs(velY) >= flingPx && velY > 0f
    }

    /**
     * Velo dismissCard: the card leaves the row at once and keeps flying upward as a
     * ghost (ease-in, fade by distance); the cards after it slide into the gap
     * (ease-out). [pendingClose] fires host.closeTab once both are done.
     */
    private fun dismissCard(index: Int) {
        if (index < 0 || index >= count) {
            gestureMode = 0
            dragIndex = -1
            dragDy = 0f
            return
        }
        ghostThumb = thumbs.getOrNull(index)
        ghostLabel = labels.getOrNull(index) ?: ""
        ghostNtp = ntpFlags.getOrNull(index) == true
        ghostX = index * (cardW + gap) - scroll
        ghostFromDy = dragDy
        ghostDy = dragDy
        ghostToDy = height + cardH
        ghostStart = android.os.SystemClock.uptimeMillis()
        ghostOn = true
        val nl = ArrayList<String>(count - 1)
        val nt = ArrayList<Bitmap?>(count - 1)
        val nf = BooleanArray(count - 1)
        var w = 0
        for (i in 0 until count) {
            if (i == index) continue
            nl.add(labels[i])
            nt.add(thumbs[i])
            nf[w] = ntpFlags[i]
            w++
        }
        labels = nl.toTypedArray()
        thumbs = nt.toTypedArray()
        ntpFlags = nf
        count--
        selected = when {
            count <= 0 -> -1
            else -> {
                var s = selected
                if (s > index) s--
                s.coerceIn(0, count - 1)
            }
        }
        collapseFrom = index
        collapseStart = android.os.SystemClock.uptimeMillis()
        collapse = 1f
        pendingClose = index
        gestureMode = 0
        dragIndex = -1
        dragDy = 0f
        dragScale = 1f
        liftArmed = false
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        kick()
    }

    /** Springs the dragged card back to its place. */
    private fun animateDragBack() {
        val idx = dragIndex
        val from = dragDy
        if (idx < 0 || from <= 0f) {
            dragIndex = -1
            dragDy = 0f
            invalidate()
            return
        }
        val start = android.os.SystemClock.uptimeMillis()
        val tickBack = object : Runnable {
            override fun run() {
                val f = min(1f, (android.os.SystemClock.uptimeMillis() - start) / 160f)
                dragDy = from * (1f - f) * (1f - f)
                if (f >= 1f) {
                    dragIndex = -1
                    dragDy = 0f
                    dragScale = 1f
                }
                invalidate()
                if (f < 1f && dragIndex == idx && isAttachedToWindow) postOnAnimation(this)
            }
        }
        postOnAnimation(tickBack)
    }

    // ------------------------------------------------------------------ drawing

    override fun onDraw(canvas: Canvas) {
        if (count == 0 && !ghostOn) return
        scrim.alpha = (0x73 * appear).toInt()
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), scrim)
        val top = rowTop()
        val a = (255 * min(1f, appear * 1.4f)).toInt()
        card.alpha = a
        img.alpha = a
        label.alpha = a
        val bg = host.pageBackground()
        for (i in 0 until count) {
            var left = i * (cardW + gap) - scroll
            if (collapseFrom >= 0 && i >= collapseFrom) left += collapse * (cardW + gap)
            if (left > width || left + cardW < 0f) continue
            val sel = i == selected
            // Ruby: a card being swipe-closed flies up and fades (Velo stripDragAlpha)
            var dy = 0f
            var cardAlpha = 1f
            if (i == dragIndex && dragDy > 0f) {
                dy = -dragDy
                cardAlpha = 1f - min(1f, dragDy / cardH) * 0.65f
                dragScale = (1f - dragDy / (cardH * 4f)).coerceIn(0.88f, 1f)
            }
            val save = canvas.save()
            canvas.translate(left, top)
            if (dy != 0f) canvas.translate(0f, dy)
            val s = (if (sel) 1.08f else 0.96f) * dragScale
            canvas.scale(s, s, cardW / 2f, if (direction < 0) cardH else 0f)
            canvas.save()
            val pa = (a * cardAlpha).toInt()
            card.alpha = pa
            img.alpha = pa
            label.alpha = pa
            canvas.drawPath(cardPath, card)
            canvas.save()
            canvas.clipPath(imgPath)
            val c = card.color
            card.color = bg
            canvas.drawRect(0f, 0f, cardW, imgH, card)
            card.color = c
            val b = thumbs[i]
            if (b != null && b.width > 0) {
                val k = cardW / b.width
                matrix.setScale(k, k)
                canvas.drawBitmap(b, matrix, img)
            } else if (ntpFlags[i]) {
                rubyMark?.let { m ->
                    val mw = cardW * 0.3f
                    val mh = mw * 228f / 204f
                    m.setBounds(
                        ((cardW - mw) / 2).toInt(), ((imgH - mh) / 2).toInt(),
                        ((cardW + mw) / 2).toInt(), ((imgH + mh) / 2).toInt()
                    )
                    m.draw(canvas)
                }
            } else {
                // site initial fallback
                val letter = labels.getOrNull(i)?.firstOrNull()?.uppercaseChar()?.toString() ?: "?"
                val tp = TextPaint(label).apply { textAlign = Paint.Align.CENTER }
                tp.color = accentColor
                canvas.drawText(letter, cardW / 2f, imgH / 2f + 8f * density, tp)
            }
            canvas.restore()
            canvas.drawText(labels[i], cardW / 2f, imgH + 17f * density, label)
            if (sel) {
                ring.alpha = pa
                canvas.drawPath(cardPath, ring)
            }
            canvas.restoreToCount(save)
        }
        // Trailing "+" card: quick new tab (slides with the collapse too)
        var plusLeft = count * (cardW + gap) - scroll
        if (collapseFrom >= 0) plusLeft += collapse * (cardW + gap)
        if (plusLeft <= width && plusLeft + cardW >= 0f) {
            val save = canvas.save()
            canvas.translate(plusLeft, top)
            val s = 0.96f
            canvas.scale(s, s, cardW / 2f, if (direction < 0) cardH else 0f)
            canvas.save()
            card.alpha = a
            img.alpha = a
            label.alpha = a
            canvas.drawPath(cardPath, card)
            canvas.save()
            canvas.clipPath(imgPath)
            val c = card.color
            card.color = bg
            canvas.drawRect(0f, 0f, cardW, imgH, card)
            card.color = c
            val plus = TextPaint(label).apply {
                textSize = 30f * density
                color = accentColor
                textAlign = Paint.Align.CENTER
            }
            canvas.drawText("+", cardW / 2f, imgH / 2f + 10f * density, plus)
            canvas.restore()
            if (selected == count) {
                ring.alpha = a
                canvas.drawPath(cardPath, ring)
            }
            canvas.restoreToCount(save)
        }
        // Velo ghost: the dismissed card keeps flying up and fading after leaving the row.
        if (ghostOn) {
            val gAlpha = (a * (1f - min(1f, ghostDy / cardH) * 0.65f)).toInt()
            val save = canvas.save()
            canvas.translate(ghostX, top - ghostDy)
            canvas.scale(0.96f, 0.96f, cardW / 2f, if (direction < 0) cardH else 0f)
            canvas.save()
            card.alpha = gAlpha
            img.alpha = gAlpha
            label.alpha = gAlpha
            canvas.drawPath(cardPath, card)
            canvas.save()
            canvas.clipPath(imgPath)
            val c = card.color
            card.color = bg
            canvas.drawRect(0f, 0f, cardW, imgH, card)
            card.color = c
            val b = ghostThumb
            if (b != null && b.width > 0 && !b.isRecycled) {
                val k = cardW / b.width
                matrix.setScale(k, k)
                canvas.drawBitmap(b, matrix, img)
            } else if (ghostNtp) {
                rubyMark?.let { m ->
                    val mw = cardW * 0.3f
                    val mh = mw * 228f / 204f
                    m.setBounds(
                        ((cardW - mw) / 2).toInt(), ((imgH - mh) / 2).toInt(),
                        ((cardW + mw) / 2).toInt(), ((imgH + mh) / 2).toInt()
                    )
                    m.draw(canvas)
                }
            } else {
                val letter = ghostLabel.firstOrNull()?.uppercaseChar()?.toString() ?: "?"
                val tp = TextPaint(label).apply { textAlign = Paint.Align.CENTER }
                tp.color = accentColor
                canvas.drawText(letter, cardW / 2f, imgH / 2f + 8f * density, tp)
            }
            canvas.restore()
            canvas.drawText(ghostLabel, cardW / 2f, imgH + 17f * density, label)
            canvas.restoreToCount(save)
            canvas.restoreToCount(save)
        }
        hint.alpha = (0xE6 * appear).toInt()
        val hy = if (direction < 0) top - 26f * density else top + cardH + 40f * density
        canvas.drawText(hintText, width / 2f, hy, hint)
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        removeCallbacks(tick)
    }

    companion object {
        /** Tab strip scrubbing: finger x across the strip width picks a tab (clamped). */
        fun stripIndexForX(x: Float, width: Float, count: Int): Int {
            if (count <= 0) return -1
            if (width <= 0f) return 0
            val i = floor(max(0f, min(width - 0.001f, x)) / width * count).toInt()
            return max(0, min(count - 1, i))
        }

        /** Scrub mapping with the trailing "+" card included: returns 0..count (count = new tab). */
        fun stripSlotForX(x: Float, width: Float, count: Int): Int {
            if (count <= 0) return -1
            if (width <= 0f) return 0
            val i = floor(max(0f, min(width - 0.001f, x)) / width * (count + 1)).toInt()
            return max(0, min(count, i))
        }
    }
}
