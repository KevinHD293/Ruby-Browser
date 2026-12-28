package vn.tp.yue.ui

import android.content.Context
import android.graphics.Color
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import vn.tp.yue.R
import vn.tp.yue.core.TabManager
import vn.tp.yue.data.YuePrefsClient
import vn.tp.yue.nativecore.YueNative
import kotlin.math.abs

/**
 * Yue One-Handed Multi-Mode Tab Switcher:
 * - Clear 2-segment header switcher: [ Normal | Incognito ] + separated Close All action
 * - Floating Yue UI Bottom Dock: [ View Mode (SVG Picker) | + New Tab | Done ]
 * - 4 visual modes (2-Column Grid, Vertical Cards, Horizontal Deck, Compact List) with
 *   auto-scroll to active tab, domain labels, unified card radii, and swipe-to-close.
 */
class YueTabSwitcherView(
    context: Context,
    private val incognito: Boolean,
    private val callbacks: Callbacks
) : LinearLayout(context) {

    interface Callbacks {
        fun onNewTab()
        fun onSwitchIncognito()
        fun onSelectTab(index: Int)
        fun onCloseTab(index: Int)
        fun onCloseAllTabs()
        fun onDismiss()
    }

    private var palette = YueTheme.resolve(context, incognito)
    private val headerRow = LinearLayout(context)
    private val contentHost = FrameLayout(context)
    private val bottomDockHost = LinearLayout(context)
    private var currentTabs: List<TabManager.BrowserTab> = emptyList()
    private var currentActiveIndex: Int = 0
    private var swipeClosing: Boolean = false
    private var tabSearchQuery: String = ""
    private val searchRow = LinearLayout(context)

    init {
        orientation = VERTICAL
        visibility = View.GONE
        isClickable = true
        isFocusable = true
        addView(headerRow)
        addView(searchRow)
        addView(contentHost, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        addView(bottomDockHost)
    }

    private var hiding = false

    fun show(newPalette: YueTheme.Palette, tabs: List<TabManager.BrowserTab>, activeIndex: Int) {
        val wasVisible = visibility == View.VISIBLE && !hiding
        hiding = false
        swipeClosing = false
        palette = newPalette
        currentTabs = tabs
        currentActiveIndex = activeIndex
        val canvasBg = YueTheme.settingsCanvas(palette)
        val activeSkin = if (incognito) null else YueThemeEngine.activeSkin(context)
        val wpBg = YueThemeEngine.createThemeWallpaperDrawable(
            context,
            palette,
            activeSkin,
            veilColor = canvasBg,
            veilAlpha = if (palette.isDark) 104 else 112
        )
        if (wpBg != null) {
            background = wpBg
        } else {
            val tintedWash = blendColors(canvasBg, palette.accent, if (palette.isDark) 0.14f else 0.08f)
            val bgGrad = android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(tintedWash, canvasBg, canvasBg)
            )
            val moonWatermark = YueIcons.brandEmblem(
                context,
                palette.accent,
                168f
            ).apply {
                alpha = if (palette.isDark) 20 else 15
            }
            background = android.graphics.drawable.LayerDrawable(arrayOf(bgGrad, moonWatermark)).apply {
                setLayerGravity(1, Gravity.TOP or Gravity.END)
                setLayerInset(1, 0, YueTheme.dp(context, 42f), YueTheme.dp(context, -22f), 0)
            }
        }
        visibility = View.VISIBLE
        tabSearchQuery = ""
        renderHeader(tabs.size)
        renderSearchBox(tabs.size)
        if (!incognito) {
            val missing = tabs.filter { it.thumbnail == null && !it.isNtp }
                .associateBy { vn.tp.yue.data.YueTabThumbStore.keyFor(it.url, it.id) }
            if (missing.isNotEmpty()) {
                vn.tp.yue.data.YueTabThumbStore.loadThumbs(context, missing.keys.toList()) { key, bmp ->
                    val target = missing[key] ?: return@loadThumbs
                    if (target.thumbnail == null) {
                        target.thumbnail = bmp
                        if (visibility == View.VISIBLE && !hiding) renderTabsByMode()
                    }
                }
            }
        }
        renderTabsByMode()
        renderBottomDock()
        // Zooms out of the page into the tab overview (only when it was not already open)
        if (!wasVisible) YueMotion.overlayIn(this, fromScale = 1.06f)
    }

    fun hide() {
        if (visibility != View.VISIBLE) {
            finishHide()
            return
        }
        if (hiding) return
        hiding = true
        // …and zooms back into the chosen page
        YueMotion.overlayOut(this, toScale = 1.06f) {
            if (hiding) finishHide()
        }
    }

    private fun finishHide() {
        hiding = false
        swipeClosing = false
        contentHost.removeAllViews()
        currentTabs = emptyList()
        visibility = View.GONE
    }

    private fun currentMode(): Int =
        YuePrefsClient.getInt(context, YuePrefsClient.KEY_TAB_VIEW_MODE, MODE_GRID).coerceIn(0, 3)

    private fun renderHeader(count: Int) {
        headerRow.removeAllViews()
        headerRow.orientation = HORIZONTAL
        headerRow.gravity = Gravity.CENTER_VERTICAL
        headerRow.setBackgroundColor(Color.TRANSPARENT)
        headerRow.setPadding(
            YueTheme.dp(context, 14f),
            YueTheme.dp(context, 10f),
            YueTheme.dp(context, 10f),
            YueTheme.dp(context, 8f)
        )

        val segWrap = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = YueTheme.rounded(palette.pillBg, 21f, context, palette.divider, 0.8f)
            val p = YueTheme.dp(context, 3f)
            setPadding(p, p, p, p)
        }

        fun makeSegment(
            iconPath: String,
            label: String,
            active: Boolean,
            onClick: () -> Unit
        ): LinearLayout {
            val segFill = if (active) YueTheme.settingsCard(palette) else Color.TRANSPARENT
            val fg = if (active) palette.accent else palette.textSecondary
            val segRadiusPx = YueTheme.dpF(context, 18f)
            return LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER
                background = YueTheme.ripple(context, segFill, 18f, palette.isDark)
                outlineProvider = object : android.view.ViewOutlineProvider() {
                    override fun getOutline(view: View, outline: android.graphics.Outline) {
                        outline.setRoundRect(0, 0, view.width, view.height, segRadiusPx)
                    }
                }
                if (active) elevation = YueTheme.dpF(context, 1.5f)
                setPadding(YueTheme.dp(context, 10f), YueTheme.dp(context, 8f), YueTheme.dp(context, 10f), YueTheme.dp(context, 8f))
                addView(YueIcons.iconView(context, iconPath, fg, 16f, 20f))
                addView(YueTheme.text(context, label, 13f, fg, medium = active).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(YueTheme.dp(context, 6f), 0, 0, 0)
                })
                setOnClickListener { if (!active) onClick() }
            }
        }

        val normalLabel = if (!incognito) {
            context.getString(R.string.tabs_normal, count)
        } else {
            context.getString(R.string.tabs_normal_short)
        }
        val incogLabel = if (incognito) {
            context.getString(R.string.tabs_incognito, count)
        } else {
            context.getString(R.string.tabs_incognito_short)
        }

        val normalSeg = makeSegment(YueIcons.LAYOUT, normalLabel, !incognito) {
            hide()
            callbacks.onSwitchIncognito()
        }
        val incogSeg = makeSegment(YueIcons.INCOGNITO, incogLabel, incognito) {
            hide()
            callbacks.onSwitchIncognito()
        }
        segWrap.addView(normalSeg, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        segWrap.addView(incogSeg, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

        val closeAllBtn = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(context, YueIcons.TRASH, palette.danger, 19f))
            background = YueTheme.ripple(context, Color.TRANSPARENT, 22f, palette.isDark)
            contentDescription = context.getString(R.string.close_all_tabs)
            layoutParams = LayoutParams(YueTheme.dp(context, 44f), YueTheme.dp(context, 44f)).apply {
                marginStart = YueTheme.dp(context, 8f)
            }
            setOnClickListener {
                YueDialogs.showConfirm(
                    ctx = context,
                    title = context.getString(R.string.close_all_tabs),
                    message = context.getString(R.string.confirm_close_all_tabs),
                    positiveText = context.getString(R.string.close_all_tabs),
                    negativeText = context.getString(R.string.cancel),
                    iconPath = YueIcons.TRASH,
                    danger = true,
                    palette = palette,
                    onPositive = {
                        hide()
                        callbacks.onCloseAllTabs()
                    }
                )
            }
        }

        headerRow.addView(segWrap, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        headerRow.addView(closeAllBtn)
    }

    private fun renderBottomDock() {
        bottomDockHost.removeAllViews()
        bottomDockHost.orientation = VERTICAL
        bottomDockHost.gravity = Gravity.CENTER_HORIZONTAL
        bottomDockHost.setBackgroundColor(Color.TRANSPARENT)
        bottomDockHost.setPadding(
            YueTheme.dp(context, 16f),
            YueTheme.dp(context, 6f),
            YueTheme.dp(context, 16f),
            YueTheme.dp(context, 10f)
        )

        val dockFill = YueTheme.withAlpha(palette.toolbarBg, if (palette.isDark) 240 else 248)
        val dock = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val tsSkin = YueThemeEngine.activeSkin(context)
            if (!HonorLiquidGlassCompat.applyGlassIfActive(context, this, dockFill, palette.isDark, 26f, HonorLiquidGlassCompat.styleFor(tsSkin))) {
                background = YueTheme.rounded(dockFill, 26f, context, palette.divider, 0.85f)
            }
            elevation = YueTheme.dpF(context, 8f)
            val hp = YueTheme.dp(context, 7f)
            setPadding(hp, YueTheme.dp(context, 5f), hp, YueTheme.dp(context, 5f))
        }

        val viewModeBtn = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(context, YueIcons.LAYOUT, palette.textPrimary, 20f))
            background = YueTheme.ripple(context, Color.TRANSPARENT, 22f, palette.isDark)
            contentDescription = context.getString(R.string.tab_view_mode_title)
            layoutParams = LayoutParams(YueTheme.dp(context, 44f), YueTheme.dp(context, 44f))
            setOnClickListener { showViewModePicker() }
        }

        val onAccentColor = YueTheme.onAccent(palette)
        val newTabBtn = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER
            background = YueTheme.ripple(context, palette.accent, 21f, palette.isDark)
            setPadding(YueTheme.dp(context, 16f), 0, YueTheme.dp(context, 18f), 0)
            layoutParams = LayoutParams(0, YueTheme.dp(context, 42f), 1f).apply {
                marginStart = YueTheme.dp(context, 8f)
                marginEnd = YueTheme.dp(context, 8f)
            }
            addView(YueIcons.iconView(context, YueIcons.PLUS, onAccentColor, 18f, 20f))
            addView(YueTheme.text(context, context.getString(R.string.new_tab), 14f, onAccentColor, medium = true).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(YueTheme.dp(context, 6f), 0, 0, 0)
            })
            setOnClickListener {
                hide()
                callbacks.onNewTab()
            }
        }

        val doneBtn = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(context, YueIcons.CHECK, palette.textPrimary, 21f, 2f))
            background = YueTheme.ripple(context, Color.TRANSPARENT, 22f, palette.isDark)
            contentDescription = context.getString(R.string.done)
            layoutParams = LayoutParams(YueTheme.dp(context, 44f), YueTheme.dp(context, 44f))
            setOnClickListener {
                hide()
                callbacks.onDismiss()
            }
        }

        dock.addView(viewModeBtn)
        dock.addView(newTabBtn)
        dock.addView(doneBtn)
        bottomDockHost.addView(dock, LayoutParams(YueTheme.responsiveWidthPx(context, 460f), LayoutParams.WRAP_CONTENT))
    }

    private fun showViewModePicker() {
        val modes = listOf(
            MODE_GRID to context.getString(R.string.tab_view_grid),
            MODE_VERTICAL_CARDS to context.getString(R.string.tab_view_vertical),
            MODE_HORIZONTAL to context.getString(R.string.tab_view_horizontal),
            MODE_COMPACT_LIST to context.getString(R.string.tab_view_list)
        )
        val cur = currentMode()
        var dlg: android.app.Dialog? = null
        val col = LinearLayout(context).apply { orientation = VERTICAL }
        val gap = YueTheme.dp(context, 10f)
        var i = 0
        while (i < modes.size) {
            val row = LinearLayout(context).apply {
                orientation = HORIZONTAL
                layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                    if (i + 2 < modes.size) bottomMargin = gap
                }
            }
            for (c in 0..1) {
                val (modeId, label) = modes[i + c]
                val sel = modeId == cur
                val card = LinearLayout(context).apply {
                    orientation = VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    background = YueTheme.ripple(
                        context,
                        if (sel) palette.accentSoft else palette.pillBg,
                        16f,
                        palette.isDark,
                        if (sel) palette.accent else palette.divider,
                        if (sel) 1.8f else 0.8f
                    )
                    setPadding(YueTheme.dp(context, 10f), YueTheme.dp(context, 12f), YueTheme.dp(context, 10f), YueTheme.dp(context, 10f))
                    addView(ImageView(context).apply {
                        scaleType = ImageView.ScaleType.CENTER
                        setImageDrawable(YueIllustrations.tabViewWireframe(context, modeId, palette, sel))
                    }, LayoutParams(YueTheme.dp(context, 68f), YueTheme.dp(context, 94f)))
                    addView(YueTheme.text(context, label, 12.5f, if (sel) palette.accent else palette.textPrimary, medium = true).apply {
                        gravity = Gravity.CENTER
                        maxLines = 2
                        ellipsize = TextUtils.TruncateAt.END
                        setPadding(0, YueTheme.dp(context, 8f), 0, 0)
                    })
                    setOnClickListener {
                        dlg?.dismiss()
                        YuePrefsClient.putInt(context, YuePrefsClient.KEY_TAB_VIEW_MODE, modeId)
                        renderTabsByMode()
                    }
                }
                row.addView(card, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (c == 0) marginEnd = gap / 2 else marginStart = gap / 2
                })
            }
            col.addView(row)
            i += 2
        }
        dlg = YueDialogs.showStyledDialog(
            ctx = context,
            palette = palette,
            title = context.getString(R.string.tab_view_mode_title),
            iconPath = YueIcons.LAYOUT,
            asBottomSheet = true,
            body = col
        )
    }

    private fun renderTabsByMode() {
        contentHost.removeAllViews()
        when (currentMode()) {
            MODE_VERTICAL_CARDS -> renderVerticalCards()
            MODE_HORIZONTAL -> renderHorizontalCarousel()
            MODE_COMPACT_LIST -> renderCompactList()
            else -> renderGrid()
        }
    }

    private fun foldDiacritics(s: String): String {
        val raw = s.replace('đ', 'd').replace('Đ', 'D').lowercase()
        val nfd = java.text.Normalizer.normalize(raw, java.text.Normalizer.Form.NFD)
        return nfd.filter { Character.getType(it) != Character.NON_SPACING_MARK.toInt() }
    }

    private fun filteredTabEntries(): List<Pair<Int, TabManager.BrowserTab>> {
        val q = foldDiacritics(tabSearchQuery.trim())
        if (q.isEmpty()) return currentTabs.mapIndexed { idx, t -> idx to t }
        return currentTabs.mapIndexedNotNull { idx, t ->
            val hay = foldDiacritics("${t.title} ${t.url}")
            if (hay.contains(q)) idx to t else null
        }
    }

    private fun renderSearchBox(tabCount: Int) {
        searchRow.removeAllViews()
        if (tabCount < 4) {
            searchRow.visibility = View.GONE
            return
        }
        searchRow.visibility = View.VISIBLE
        searchRow.orientation = HORIZONTAL
        searchRow.setPadding(YueTheme.dp(context, 14f), 0, YueTheme.dp(context, 14f), YueTheme.dp(context, 6f))
        val input = android.widget.EditText(context).apply {
            hint = context.getString(R.string.tab_search_hint)
            setText(tabSearchQuery)
            setHintTextColor(palette.textSecondary)
            setTextColor(palette.textPrimary)
            textSize = 13.5f
            isSingleLine = true
            background = YueTheme.rounded(palette.pillBg, 16f, context, palette.divider, 0.7f)
            setPadding(YueTheme.dp(context, 14f), YueTheme.dp(context, 8f), YueTheme.dp(context, 14f), YueTheme.dp(context, 8f))
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: android.text.Editable?) {
                    tabSearchQuery = s?.toString().orEmpty()
                    renderTabsByMode()
                }
            })
        }
        searchRow.addView(input, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
    }

    private fun renderGrid() {
        val pad = YueTheme.dp(context, 14f)
        val gridCol = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(pad, YueTheme.dp(context, 6f), pad, YueTheme.dp(context, 16f))
        }
        val gap = YueTheme.dp(context, 12f)
        val cols = when {
            YueTheme.isExpandedScreen(context) -> 4
            YueTheme.isWideScreen(context) -> 3
            else -> 2
        }
        val entries = filteredTabEntries()
        val colW = ((context.resources.displayMetrics.widthPixels - pad * 2 - gap * (cols - 1)) / cols.toFloat()).coerceAtLeast(120f)
        val cardH = (colW * 1.35f).toInt().coerceIn(YueTheme.dp(context, 196f), YueTheme.dp(context, 275f))
        var i = 0
        while (i < entries.size) {
            val row = LinearLayout(context).apply {
                orientation = HORIZONTAL
                setPadding(0, 0, 0, gap)
            }
            for (c in 0 until cols) {
                val pos = i + c
                val cell: View = if (pos < entries.size) {
                    val (realIdx, tab) = entries[pos]
                    buildPreviewCard(tab, realIdx, realIdx == currentActiveIndex, showHost = true, cornerDp = 20f)
                } else {
                    View(context)
                }
                row.addView(cell, LayoutParams(0, if (pos < entries.size) cardH else 1, 1f).apply {
                    if (c > 0) marginStart = gap / 2
                    if (c < cols - 1) marginEnd = gap / 2
                })
            }
            gridCol.addView(row)
            i += cols
        }
        val scroll = YueTheme.createScrollView(context, gridCol).apply {
            post {
                val activeRow = currentActiveIndex.coerceAtLeast(0) / cols
                val y = (activeRow * (cardH + gap) - gap).coerceAtLeast(0)
                scrollTo(0, y)
            }
        }
        contentHost.addView(scroll, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
        ))
    }

    private fun renderVerticalCards() {
        val listCol = LinearLayout(context).apply {
            orientation = VERTICAL
            val hPad = YueTheme.dp(context, 16f)
            setPadding(hPad, YueTheme.dp(context, 8f), hPad, YueTheme.dp(context, 18f))
        }
        val cardH = YueTheme.dp(context, 162f)
        val gap = YueTheme.dp(context, 12f)
        val swipeW = (context.resources.displayMetrics.widthPixels - YueTheme.dp(context, 32f)).coerceAtLeast(1)
        currentTabs.forEachIndexed { idx, tab ->
            val card = buildPreviewCard(tab, idx, idx == currentActiveIndex, showHost = true, cornerDp = 20f)
            attachSwipeHorizontalToClose(card, idx, swipeW)
            listCol.addView(card, LayoutParams(LayoutParams.MATCH_PARENT, cardH).apply {
                bottomMargin = gap
            })
        }
        val scroll = YueTheme.createScrollView(context, listCol, maxWidthDp = 620f).apply {
            post {
                val y = (currentActiveIndex * (cardH + gap) - gap).coerceAtLeast(0)
                scrollTo(0, y)
            }
        }
        contentHost.addView(scroll, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
        ))
    }

    private fun renderHorizontalCarousel() {
        val metrics = context.resources.displayMetrics
        val isLandscape = metrics.widthPixels > metrics.heightPixels
        val cardW = (metrics.widthPixels * if (isLandscape) 0.38f else 0.66f).toInt().coerceAtLeast(YueTheme.dp(context, 200f))
        val maxSafeH = (metrics.heightPixels * 0.50f).toInt().coerceAtLeast(YueTheme.dp(context, 180f))
        val cardH = (metrics.heightPixels * 0.46f).toInt().coerceAtMost(maxSafeH)
        val gap = YueTheme.dp(context, 14f)
        val step = cardW + gap
        val sidePad = ((metrics.widthPixels - cardW) / 2).coerceAtLeast(YueTheme.dp(context, 22f))
        val row = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(sidePad, YueTheme.dp(context, 12f), sidePad, YueTheme.dp(context, 12f))
        }
        val cards = mutableListOf<View>()
        currentTabs.forEachIndexed { idx, tab ->
            val card = buildPreviewCard(tab, idx, idx == currentActiveIndex, showHost = true, cornerDp = 22f)
            attachSwipeUpToClose(card, idx, cardH)
            cards.add(card)
            row.addView(card, LayoutParams(cardW, cardH).apply {
                marginEnd = if (idx < currentTabs.lastIndex) gap else 0
            })
        }

        fun updateDeckTransforms(scrollX: Int) {
            for (i in cards.indices) {
                val v = cards[i]
                val dist = abs(i * step - scrollX).toFloat() / step.coerceAtLeast(1)
                val clamped = dist.coerceIn(0f, 1.4f)
                val scale = 1.0f - (clamped * 0.085f).coerceAtMost(0.11f)
                v.scaleX = scale
                v.scaleY = scale
                v.alpha = 1.0f - (clamped * 0.14f).coerceAtMost(0.20f)
            }
        }

        val hScroll = object : HorizontalScrollView(context) {
            private var pendingFling = false
            override fun fling(velocityX: Int) {
                val maxIdx = currentTabs.lastIndex.coerceAtLeast(0)
                val target = when {
                    velocityX > 420 -> kotlin.math.ceil((scrollX + step * 0.12f) / step.toDouble()).toInt().coerceIn(0, maxIdx)
                    velocityX < -420 -> kotlin.math.floor((scrollX - step * 0.12f) / step.toDouble()).toInt().coerceIn(0, maxIdx)
                    else -> ((scrollX + step / 2) / step).coerceIn(0, maxIdx)
                }
                pendingFling = true
                post { smoothScrollTo(target * step, 0) }
            }

            override fun onTouchEvent(ev: MotionEvent): Boolean {
                if (ev.actionMasked == MotionEvent.ACTION_DOWN) pendingFling = false
                val handled = super.onTouchEvent(ev)
                if ((ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) && !pendingFling) {
                    val nearest = ((scrollX + step / 2) / step).coerceIn(0, currentTabs.lastIndex.coerceAtLeast(0))
                    post { smoothScrollTo(nearest * step, 0) }
                }
                return handled
            }
        }.apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(row)
            viewTreeObserver.addOnScrollChangedListener { updateDeckTransforms(scrollX) }
            post {
                val targetX = (currentActiveIndex * step).coerceAtLeast(0)
                scrollTo(targetX, 0)
                updateDeckTransforms(targetX)
            }
        }
        contentHost.addView(hScroll, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
        ))
    }

    private fun attachSwipeUpToClose(card: View, index: Int, cardH: Int) {
        val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        val closeThreshold = YueTheme.dpF(context, 92f)
        val flickVelPx = YueTheme.dpF(context, 900f)
        var downX = 0f
        var downY = 0f
        var dragStartY = 0f
        var dragging = false
        var vt: android.view.VelocityTracker? = null
        fun releaseVt() { vt?.recycle(); vt = null }
        card.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.rawX
                    downY = ev.rawY
                    dragStartY = ev.rawY
                    dragging = false
                    releaseVt()
                    vt = android.view.VelocityTracker.obtain().also { it.addMovement(ev) }
                    v.animate().cancel()
                }
                MotionEvent.ACTION_POINTER_DOWN -> {
                    if (dragging) {
                        dragging = false
                        v.parent?.requestDisallowInterceptTouchEvent(false)
                        v.animate().translationY(0f).alpha(1f).setDuration(240L).setInterpolator(YueMotion.SOFT_SPRING).start()
                    }
                    releaseVt()
                }
                MotionEvent.ACTION_MOVE -> {
                    vt?.addMovement(ev)
                    val dx = ev.rawX - downX
                    val dy = ev.rawY - downY
                    if (!dragging && dy < -touchSlop && abs(dy) > abs(dx) * 1.25f) {
                        dragging = true
                        dragStartY = ev.rawY
                        v.isPressed = false
                        v.jumpDrawablesToCurrentState()
                        v.parent?.requestDisallowInterceptTouchEvent(true)
                    }
                    if (dragging) {
                        val pull = ev.rawY - dragStartY
                        val disp = if (pull <= 0f) pull else YueMotion.rubberBand(pull, cardH * 0.25f)
                        v.translationY = disp
                        v.alpha = (1f - abs(disp.coerceAtMost(0f)) / (cardH * 0.72f)).coerceIn(0.25f, 1f)
                        return@setOnTouchListener true
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    vt?.addMovement(ev)
                    val vy = vt?.let { it.computeCurrentVelocity(1000); it.yVelocity } ?: 0f
                    releaseVt()
                    if (dragging) {
                        dragging = false
                        v.isPressed = false
                        v.parent?.requestDisallowInterceptTouchEvent(false)
                        val shouldClose = !swipeClosing && ev.actionMasked == MotionEvent.ACTION_UP &&
                            (v.translationY < -closeThreshold || (vy < -flickVelPx && v.translationY < -touchSlop))
                        if (shouldClose) {
                            swipeClosing = true
                            v.animate()
                                .translationY(-cardH * 0.85f)
                                .alpha(0f)
                                .setDuration(180L)
                                .setInterpolator(YueMotion.ACCELERATE)
                                .withEndAction {
                                    swipeClosing = false
                                    callbacks.onCloseTab(index)
                                }
                                .start()
                        } else {
                            v.animate().translationY(0f).alpha(1f).setDuration(260L).setInterpolator(YueMotion.SOFT_SPRING).start()
                        }
                        return@setOnTouchListener true
                    }
                }
            }
            false
        }
    }

    private fun attachSwipeHorizontalToClose(view: View, index: Int, viewW: Int) {
        val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
        val closeThreshold = YueTheme.dpF(context, 108f)
        val flickVelPx = YueTheme.dpF(context, 950f)
        var downX = 0f
        var downY = 0f
        var dragStartX = 0f
        var dragging = false
        var vt: android.view.VelocityTracker? = null
        fun releaseVt() { vt?.recycle(); vt = null }
        view.setOnTouchListener { v, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.rawX
                    downY = ev.rawY
                    dragStartX = ev.rawX
                    dragging = false
                    releaseVt()
                    vt = android.view.VelocityTracker.obtain().also { it.addMovement(ev) }
                    v.animate().cancel()
                }
                MotionEvent.ACTION_POINTER_DOWN -> {
                    if (dragging) {
                        dragging = false
                        v.parent?.requestDisallowInterceptTouchEvent(false)
                        v.animate().translationX(0f).alpha(1f).setDuration(240L).setInterpolator(YueMotion.SOFT_SPRING).start()
                    }
                    releaseVt()
                }
                MotionEvent.ACTION_MOVE -> {
                    vt?.addMovement(ev)
                    val dx = ev.rawX - downX
                    val dy = ev.rawY - downY
                    if (!dragging && abs(dx) > touchSlop && abs(dx) > abs(dy) * 1.35f) {
                        dragging = true
                        dragStartX = ev.rawX
                        v.isPressed = false
                        v.jumpDrawablesToCurrentState()
                        v.parent?.requestDisallowInterceptTouchEvent(true)
                    }
                    if (dragging) {
                        val disp = ev.rawX - dragStartX
                        v.translationX = disp
                        v.alpha = (1f - abs(disp) / (viewW * 0.78f)).coerceIn(0.2f, 1f)
                        return@setOnTouchListener true
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    vt?.addMovement(ev)
                    val vx = vt?.let { it.computeCurrentVelocity(1000); it.xVelocity } ?: 0f
                    releaseVt()
                    if (dragging) {
                        dragging = false
                        v.isPressed = false
                        v.parent?.requestDisallowInterceptTouchEvent(false)
                        val shouldClose = !swipeClosing && ev.actionMasked == MotionEvent.ACTION_UP &&
                            (abs(v.translationX) > closeThreshold || (abs(vx) > flickVelPx && abs(v.translationX) > touchSlop))
                        if (shouldClose) {
                            swipeClosing = true
                            val dir = if (abs(vx) > flickVelPx) (if (vx >= 0f) 1f else -1f) else (if (v.translationX >= 0f) 1f else -1f)
                            v.animate()
                                .translationX(dir * viewW * 0.9f)
                                .alpha(0f)
                                .setDuration(175L)
                                .setInterpolator(YueMotion.ACCELERATE)
                                .withEndAction {
                                    swipeClosing = false
                                    callbacks.onCloseTab(index)
                                }
                                .start()
                        } else {
                            v.animate().translationX(0f).alpha(1f).setDuration(260L).setInterpolator(YueMotion.SOFT_SPRING).start()
                        }
                        return@setOnTouchListener true
                    }
                }
            }
            false
        }
    }

    private fun renderCompactList() {
        val col = LinearLayout(context).apply {
            orientation = VERTICAL
            val hPad = YueTheme.dp(context, 16f)
            setPadding(hPad, YueTheme.dp(context, 6f), hPad, YueTheme.dp(context, 18f))
        }
        val cardBg = YueTheme.settingsCard(palette)
        val swipeW = (context.resources.displayMetrics.widthPixels - YueTheme.dp(context, 32f)).coerceAtLeast(1)
        val approxRowStep = YueTheme.dp(context, 70f)
        currentTabs.forEachIndexed { idx, tab ->
            val isActive = idx == currentActiveIndex
            val strokeColor = if (isActive) palette.accent else palette.divider
            val strokeDp = if (isActive) 2.5f else 1.25f
            val rowCard = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = YueTheme.ripple(context, cardBg, 14f, palette.isDark)
                foreground = YueTheme.rounded(Color.TRANSPARENT, 14f, context, strokeColor, strokeDp)
                clipToOutline = true
                setPadding(YueTheme.dp(context, 12f), YueTheme.dp(context, 10f), YueTheme.dp(context, 6f), YueTheme.dp(context, 10f))
                setOnClickListener {
                    hide()
                    callbacks.onSelectTab(idx)
                }
            }
            attachSwipeHorizontalToClose(rowCard, idx, swipeW)

            val badge = ImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = YueTheme.rounded(if (isActive) palette.accentSoft else palette.pillBg, 12f, context)
                clipToOutline = true
                val bmp = tab.thumbnail
                when {
                    bmp != null && !bmp.isRecycled -> setImageBitmap(bmp)
                    tab.isNtp -> {
                        scaleType = ImageView.ScaleType.CENTER
                        setImageDrawable(YueIcons.brandEmblem(context, palette.accent, 22f))
                    }
                    else -> {
                        scaleType = ImageView.ScaleType.CENTER
                        setImageDrawable(YueIcons.stroke(context, YueIcons.LANGUAGE, if (isActive) palette.accent else palette.textSecondary, 18f))
                    }
                }
            }
            rowCard.addView(badge, LayoutParams(YueTheme.dp(context, 42f), YueTheme.dp(context, 42f)))

            val textCol = LinearLayout(context).apply {
                orientation = VERTICAL
                setPadding(YueTheme.dp(context, 12f), 0, YueTheme.dp(context, 6f), 0)
            }
            val titleText = tab.title.ifBlank { if (tab.isNtp) context.getString(R.string.new_tab) else tab.url }
            val subText = if (tab.isNtp) "yue://newtab" else YueNative.nativeExtractHost(tab.url).ifEmpty { tab.url }
            textCol.addView(YueTheme.text(context, titleText, 14f, if (isActive) palette.accent else palette.textPrimary, medium = true).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            textCol.addView(YueTheme.text(context, subText, 12f, palette.textSecondary).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            rowCard.addView(textCol, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

            val closeBtn = ImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER
                contentDescription = context.getString(R.string.close)
                setImageDrawable(YueIcons.stroke(context, YueIcons.CLOSE, palette.textSecondary, 16f))
                background = YueTheme.ripple(context, Color.TRANSPARENT, 20f, palette.isDark)
                layoutParams = LayoutParams(YueTheme.dp(context, 40f), YueTheme.dp(context, 40f))
                setOnClickListener { callbacks.onCloseTab(idx) }
            }
            rowCard.addView(closeBtn)

            col.addView(rowCard, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = YueTheme.dp(context, 8f)
            })
        }
        val scroll = YueTheme.createScrollView(context, col, maxWidthDp = 620f).apply {
            post {
                val y = (currentActiveIndex * approxRowStep - approxRowStep).coerceAtLeast(0)
                scrollTo(0, y)
            }
        }
        contentHost.addView(scroll, FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT
        ))
    }

    private fun blendColors(base: Int, tint: Int, ratio: Float): Int {
        val t = ratio.coerceIn(0f, 1f)
        val inv = 1f - t
        val r = (Color.red(base) * inv + Color.red(tint) * t).toInt()
        val g = (Color.green(base) * inv + Color.green(tint) * t).toInt()
        val b = (Color.blue(base) * inv + Color.blue(tint) * t).toInt()
        return Color.rgb(r, g, b)
    }

    private fun buildPreviewCard(
        tab: TabManager.BrowserTab,
        index: Int,
        isActive: Boolean,
        showHost: Boolean,
        cornerDp: Float = 18f
    ): LinearLayout {
        val cardSurface = YueTheme.settingsCard(palette)
        val frameFill = if (isActive) {
            palette.accent
        } else {
            blendColors(cardSurface, palette.accent, if (palette.isDark) 0.16f else 0.10f)
        }
        val frameStroke = if (isActive) palette.accent else blendColors(palette.divider, palette.accent, 0.22f)
        val frameStrokeDp = if (isActive) 0f else 0.9f
        val headerFg = if (isActive) YueTheme.onAccent(palette) else palette.textPrimary
        val subFg = if (isActive) YueTheme.withAlpha(headerFg, 200) else palette.textSecondary
        val badgeBg = if (isActive) YueTheme.withAlpha(headerFg, 38) else palette.accentSoft
        val badgeFg = if (isActive) headerFg else palette.accent
        val closeBg = if (isActive) {
            YueTheme.withAlpha(headerFg, 34)
        } else {
            YueTheme.withAlpha(palette.textPrimary, if (palette.isDark) 24 else 14)
        }

        val framePad = YueTheme.dp(context, 4f)
        val cornerPx = YueTheme.dpF(context, cornerDp)
        val card = LinearLayout(context).apply {
            orientation = VERTICAL
            background = YueTheme.rounded(frameFill, cornerDp, context, frameStroke, frameStrokeDp)
            clipToOutline = true
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(view: View, outline: android.graphics.Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, cornerPx)
                }
            }
            setPadding(framePad, 0, framePad, framePad)
            elevation = 0f
        }
        val titleRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(YueTheme.dp(context, 6f), YueTheme.dp(context, 6f), YueTheme.dp(context, 4f), YueTheme.dp(context, 6f))
        }
        val titleText = tab.title.ifBlank { if (tab.isNtp) context.getString(R.string.new_tab) else tab.url }
        val siteBadge = if (tab.isNtp) {
            YueIcons.iconView(context, YueIcons.YUE_MOON, badgeFg, 13f, 24f).apply {
                background = YueTheme.rounded(badgeBg, 8f, context)
            }
        } else {
            YueTheme.text(context, titleText.take(1).uppercase(), 11.5f, badgeFg, medium = true).apply {
                gravity = Gravity.CENTER
                background = YueTheme.rounded(badgeBg, 8f, context)
                layoutParams = LayoutParams(YueTheme.dp(context, 24f), YueTheme.dp(context, 24f))
            }
        }
        titleRow.addView(siteBadge)

        val titleCol = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(YueTheme.dp(context, 7f), 0, YueTheme.dp(context, 5f), 0)
        }
        val isSleeping = !isActive && tab.webView == null && !tab.isNtp
        val titleLine = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleLine.addView(YueTheme.text(context, titleText, 12.5f, headerFg, medium = true).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        if (isSleeping) {
            titleLine.addView(YueTheme.text(context, context.getString(R.string.tab_badge_sleeping), 9.5f, palette.textSecondary, medium = true).apply {
                background = YueTheme.rounded(palette.pillBg, 6f, context)
                setPadding(YueTheme.dp(context, 5f), YueTheme.dp(context, 1.5f), YueTheme.dp(context, 5f), YueTheme.dp(context, 1.5f))
                maxLines = 1
            }, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                marginStart = YueTheme.dp(context, 4f)
            })
        }
        titleCol.addView(titleLine)
        if (showHost) {
            val sub = if (tab.isNtp) "yue://newtab" else YueNative.nativeExtractHost(tab.url).ifEmpty { tab.url }
            titleCol.addView(YueTheme.text(context, sub, 10f, subFg).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
        }
        titleRow.addView(titleCol, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

        val closeBtn = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = context.getString(R.string.close)
            setImageDrawable(YueIcons.stroke(context, YueIcons.CLOSE, headerFg, 13f))
            background = YueTheme.ripple(context, closeBg, 13f, palette.isDark || isActive)
            layoutParams = LayoutParams(YueTheme.dp(context, 26f), YueTheme.dp(context, 26f))
            setOnClickListener { callbacks.onCloseTab(index) }
        }
        titleRow.addView(closeBtn)
        card.addView(titleRow)

        val innerCornerDp = (cornerDp - 5f).coerceAtLeast(12f)
        val innerCornerPx = YueTheme.dpF(context, innerCornerDp)
        val previewBg = YueTheme.settingsCanvas(palette)
        val preview = FrameLayout(context).apply {
            background = YueTheme.rounded(previewBg, innerCornerDp, context)
            clipToOutline = true
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(view: View, outline: android.graphics.Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, innerCornerPx)
                }
            }
        }
        val bmp = tab.thumbnail
        if (bmp != null && !bmp.isRecycled) {
            preview.addView(ImageView(context).apply {
                setImageBitmap(bmp)
                scaleType = ImageView.ScaleType.CENTER_CROP
            }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        } else if (tab.isNtp) {
            preview.addView(View(context).apply {
                background = android.graphics.drawable.GradientDrawable(
                    android.graphics.drawable.GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(YueTheme.withAlpha(palette.accent, if (palette.isDark) 32 else 18), Color.TRANSPARENT)
                )
            }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            preview.addView(ImageView(context).apply {
                scaleType = ImageView.ScaleType.CENTER
                setImageDrawable(YueIcons.brandEmblem(context, palette.accent, 38f))
            }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        } else {
            val placeholder = LinearLayout(context).apply {
                orientation = VERTICAL
                gravity = Gravity.CENTER
            }
            val monogram = YueTheme.text(
                context,
                titleText.take(1).uppercase(),
                20f,
                palette.accent,
                medium = true
            ).apply {
                gravity = Gravity.CENTER
                background = YueTheme.rounded(palette.accentSoft, 24f, context)
            }
            placeholder.addView(monogram, LayoutParams(YueTheme.dp(context, 48f), YueTheme.dp(context, 48f)))
            preview.addView(placeholder, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        }
        card.addView(preview, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))
        card.setOnClickListener {
            hide()
            callbacks.onSelectTab(index)
        }
        return card
    }

    companion object {
        const val MODE_GRID = 0
        const val MODE_VERTICAL_CARDS = 1
        const val MODE_HORIZONTAL = 2
        const val MODE_COMPACT_LIST = 3
    }
}
