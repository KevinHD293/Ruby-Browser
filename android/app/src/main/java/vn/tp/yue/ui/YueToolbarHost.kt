package vn.tp.yue.ui

import android.content.Context
import android.graphics.Color
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import vn.tp.yue.R
import vn.tp.yue.core.TabManager
import kotlin.math.abs

/**
 * Multi-layout Toolbar Host supporting all 6 non-overlapping modern browser presets:
 * - TICH_PHONG_ZEN (5): floating 50dp rounded bottom dock (26dp pill radius, maximizing viewport)
 * - VIA_CLASSIC (0): compact 54dp single-row bottom bar (Back/Home · 40dp Omnibox · Tab · Menu)
 * - CHROME_MODERN (1): 54dp top address bar (Home · 40dp Omnibox · Tab · Menu)
 * - BRAVE_COMPACT (2): split dual-bar (54dp full-width Omnibox with active Shield badge + 48dp 5-button bottom nav)
 * - FIREFOX_CLEAN (3): dual bottom cluster (48dp full-width Omnibox above 46dp 5-button nav bar, empty top)
 * - VIVALDI_TABS (4): 36dp top horizontal Tab Strip + 54dp top address bar
 */
class YueToolbarHost(
    context: Context,
    private val callbacks: Callbacks
) {
    interface Callbacks {
        fun onBackClicked()
        fun onForwardClicked()
        fun onHomeClicked()
        fun onOmniboxClicked()
        fun onSecurityBadgeClicked()
        fun onPipChipClicked()
        fun onReloadOrStopClicked()
        fun onTabSwitcherClicked()
        fun onTabSwitcherLongClicked()
        fun onSelectTabIndex(index: Int)
        fun onCloseTabIndex(index: Int)
        fun onNewTabClicked()
        fun onMenuClicked(anchor: View)
        fun onMenuLongClicked()
        fun onHomeLongClicked()
        fun onBackLongClicked()
        fun onCopyCurrentUrl()
        /** Horizontal swipe on a toolbar row begins (finger moved past slop). */
        fun onSwipeCarouselBegin()
        /** Finger drag during a carousel swipe; [dx] px from gesture start (slop-adjusted). */
        fun onSwipeCarouselDrag(dx: Float)
        /** Finger released/cancelled; [vx] px/s. */
        fun onSwipeCarouselEnd(dx: Float, vx: Float, cancelled: Boolean)
    }

    val topSlot = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    val bottomSlot = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    var onScrollHiddenChanged: ((Boolean) -> Unit)? = null
    private var scrollHidden = false

    fun isScrollHidden(): Boolean = scrollHidden

    private var preset: BrowserLayoutPreset = BrowserLayoutPreset.DEFAULT

    /** In these presets the Back button turns into Home when there is no history to go back to. */
    fun backDoublesAsHome(): Boolean =
        preset == BrowserLayoutPreset.VIA_CLASSIC || preset == BrowserLayoutPreset.TICH_PHONG_ZEN
    private var palette: YueTheme.Palette = YueTheme.resolve(context, false)

    private var backBtn: ImageView? = null
    private var fwdBtn: ImageView? = null
    private var homeBtn: ImageView? = null
    private var addressTv: TextView? = null
    private var addressGhostTv: TextView? = null
    private var addressHolder: FrameLayout? = null
    private var tabDots: YueTabDots? = null
    private var siteBadge: ImageView? = null
    private var pipChipBtn: ImageView? = null
    private var reloadBtn: ImageView? = null
    private var tabCountTv: TextView? = null
    private var menuBtn: ImageView? = null
    private var progressFill: View? = null
    private var progressTrack: FrameLayout? = null
    private var pillRing: YuePillRingDrawable? = null
    private var pillRingView: View? = null
    private var tabStripScroll: HorizontalScrollView? = null
    private var tabStripRow: LinearLayout? = null

    private var swipeStartX = 0f
    private var swipeStartY = 0f

    /** Set by the activity before a tab switch; consumed by the next [updateState]. +/-1 = slide direction. */
    var pendingAddressSlideDir = 0
    private var lastShownHost = ""
    private var badgeTag = ""
    private var swipePreviewActive = false

    fun rebuild(ctx: Context, newPreset: BrowserLayoutPreset, newPalette: YueTheme.Palette) {
        preset = newPreset
        palette = newPalette
        topSlot.removeAllViews()
        bottomSlot.removeAllViews()
        backBtn = null
        fwdBtn = null
        homeBtn = null
        addressTv = null
        addressGhostTv = null
        addressHolder = null
        tabDots = null
        siteBadge = null
        pipChipBtn = null
        reloadBtn = null
        tabCountTv = null
        menuBtn = null
        pillRing = null
        pillRingView = null
        tabStripScroll = null
        tabStripRow = null

        val skin = YueThemeEngine.activeSkin(ctx)
        val isLiquidGlass = skin?.honorLiquidGlass != false
        val tbAlpha = skin?.toolbarAlpha ?: 255
        val tbBgColor = if (tbAlpha < 255) YueTheme.withAlpha(palette.toolbarBg, tbAlpha) else palette.toolbarBg

        fun applySlotSurface(slot: View, floating: Boolean = false) {
            HonorLiquidGlassCompat.clearGlass(slot)
            if (floating) {
                slot.setBackgroundColor(Color.TRANSPARENT)
                return
            }
            if (isLiquidGlass) {
                HonorLiquidGlassCompat.applyToolbarGlass(
                    ctx = ctx,
                    target = slot,
                    baseColor = palette.toolbarBg,
                    isDark = palette.isDark,
                    alpha = skin?.toolbarAlpha ?: 204,
                    cornerRadiusDp = 16f,
                    blurRadius = 24,
                    style = HonorLiquidGlassCompat.styleFor(skin)
                )
            } else {
                val pat = skin?.pattern.orEmpty()
                if (pat.isNotEmpty()) {
                    slot.background = YueThemePatternDrawable(
                        ctx,
                        palette,
                        pat,
                        ((skin?.patternAlpha ?: 36) * 0.45f).toInt().coerceIn(8, 20),
                        android.graphics.drawable.ColorDrawable(tbBgColor)
                    )
                } else {
                    slot.setBackgroundColor(tbBgColor)
                }
            }
        }

        val progress = buildProgressBar(ctx)

        when (preset) {
            BrowserLayoutPreset.VIA_CLASSIC -> {
                applySlotSurface(bottomSlot)
                bottomSlot.addView(buildDivider(ctx))
                bottomSlot.addView(progress)
                bottomSlot.addView(buildSingleRowBar(ctx, bottomStyle = true, floating = false))
            }
            BrowserLayoutPreset.CHROME_MODERN -> {
                applySlotSurface(topSlot)
                topSlot.addView(buildSingleRowBar(ctx, bottomStyle = false, floating = false))
                topSlot.addView(progress)
                topSlot.addView(buildDivider(ctx))
            }
            BrowserLayoutPreset.BRAVE_COMPACT -> {
                applySlotSurface(topSlot)
                topSlot.addView(buildFullWidthOmniboxRow(ctx, heightDp = 54f, pillHeightDp = 40f))
                topSlot.addView(progress)
                topSlot.addView(buildDivider(ctx))
                applySlotSurface(bottomSlot)
                bottomSlot.addView(buildDivider(ctx))
                bottomSlot.addView(buildBraveBottomNav(ctx, heightDp = 48f))
            }
            BrowserLayoutPreset.FIREFOX_CLEAN -> {
                applySlotSurface(bottomSlot)
                bottomSlot.addView(buildDivider(ctx))
                bottomSlot.addView(progress)
                bottomSlot.addView(buildFullWidthOmniboxRow(ctx, heightDp = 48f, pillHeightDp = 38f))
                bottomSlot.addView(buildDivider(ctx))
                bottomSlot.addView(buildBraveBottomNav(ctx, heightDp = 46f))
            }
            BrowserLayoutPreset.VIVALDI_TABS -> {
                applySlotSurface(topSlot)
                topSlot.addView(buildVivaldiTabStrip(ctx))
                topSlot.addView(buildDivider(ctx))
                topSlot.addView(buildSingleRowBar(ctx, bottomStyle = false, floating = false))
                topSlot.addView(progress)
                topSlot.addView(buildDivider(ctx))
            }
            BrowserLayoutPreset.TICH_PHONG_ZEN -> {
                applySlotSurface(bottomSlot, floating = true)
                val bar = buildSingleRowBar(ctx, bottomStyle = true, floating = true)
                val wrappedBar = if (isLiquidGlass) {
                    HonorLiquidGlassCompat.wrapWithVisualEffectLayout(ctx, bar, 26f, palette.isDark).also { w ->
                        if (w !== bar) {
                            w.layoutParams = bar.layoutParams
                            bar.layoutParams = FrameLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT
                            )
                        }
                    }
                } else bar
                bottomSlot.addView(wrappedBar)
                val zenProg = progress.apply {
                    (layoutParams as? LinearLayout.LayoutParams)?.apply {
                        leftMargin = YueTheme.dp(ctx, 28f)
                        rightMargin = YueTheme.dp(ctx, 28f)
                        bottomMargin = YueTheme.dp(ctx, 2f)
                    }
                    visibility = View.GONE
                }
                bottomSlot.addView(zenProg, 0)
            }
        }
    }

    private fun buildVivaldiTabStrip(ctx: Context): LinearLayout {
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(YueTheme.dp(ctx, 6f), YueTheme.dp(ctx, 4f), YueTheme.dp(ctx, 6f), YueTheme.dp(ctx, 2f))
        }
        tabStripRow = row
        val hScroll = HorizontalScrollView(ctx).apply {
            isHorizontalScrollBarEnabled = false
            addView(row)
        }
        tabStripScroll = hScroll
        val addBtn = ImageView(ctx).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(ctx, YueIcons.PLUS, palette.textSecondary, 16f))
            background = YueTheme.ripple(ctx, Color.TRANSPARENT, 14f, palette.isDark)
            layoutParams = LinearLayout.LayoutParams(YueTheme.dp(ctx, 36f), YueTheme.dp(ctx, 36f))
            setOnClickListener { callbacks.onNewTabClicked() }
        }
        val isGlass = YueThemeEngine.activeSkin(ctx)?.honorLiquidGlass != false
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(if (isGlass) Color.TRANSPARENT else palette.toolbarBg)
            addView(hScroll, LinearLayout.LayoutParams(0, YueTheme.dp(ctx, 36f), 1f))
            addView(addBtn)
        }
    }

    fun updateTabStrip(ctx: Context, tabs: List<TabManager.BrowserTab>, activeIndex: Int) {
        val row = tabStripRow ?: return
        row.removeAllViews()
        var activeView: View? = null
        val canClose = tabs.size > 1
        tabs.forEachIndexed { idx, tab ->
            val isActive = idx == activeIndex
            val label = tab.title.ifBlank { if (tab.isNtp) ctx.getString(R.string.new_tab) else tab.url }.take(18)
            val pill = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = YueTheme.ripple(ctx, if (isActive) palette.accentSoft else palette.pillBg, 12f, palette.isDark)
                setPadding(
                    YueTheme.dp(ctx, 10f),
                    YueTheme.dp(ctx, 4f),
                    YueTheme.dp(ctx, if (canClose) 5f else 10f),
                    YueTheme.dp(ctx, 4f)
                )
                setOnClickListener { callbacks.onSelectTabIndex(idx) }
            }
            pill.addView(YueTheme.text(ctx, label, 11.5f, if (isActive) palette.accent else palette.textSecondary, medium = isActive).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            if (canClose) {
                pill.addView(ImageView(ctx).apply {
                    scaleType = ImageView.ScaleType.CENTER
                    setImageDrawable(YueIcons.stroke(ctx, YueIcons.CLOSE, if (isActive) palette.accent else palette.textSecondary, 11.5f))
                    contentDescription = ctx.getString(R.string.close)
                    background = YueTheme.ripple(ctx, Color.TRANSPARENT, 13f, palette.isDark)
                    setOnClickListener { callbacks.onCloseTabIndex(idx) }
                }, LinearLayout.LayoutParams(YueTheme.dp(ctx, 26f), YueTheme.dp(ctx, 26f)).apply {
                    marginStart = YueTheme.dp(ctx, 2f)
                })
            }
            if (isActive) activeView = pill
            row.addView(pill, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = YueTheme.dp(ctx, 6f)
            })
        }
        val scroll = tabStripScroll ?: return
        val target = activeView ?: return
        scroll.post {
            val maxScroll = (row.width - scroll.width).coerceAtLeast(0)
            val goal = (target.left - (scroll.width - target.width) / 2).coerceIn(0, maxScroll)
            scroll.smoothScrollTo(goal, 0)
        }
    }

    private fun buildProgressBar(ctx: Context): FrameLayout {
        val fill = View(ctx).apply { setBackgroundColor(palette.accent) }
        val track = FrameLayout(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, YueTheme.dp(ctx, 2f))
            addView(fill, FrameLayout.LayoutParams(0, FrameLayout.LayoutParams.MATCH_PARENT))
            visibility = View.INVISIBLE
        }
        progressFill = fill
        progressTrack = track
        return track
    }

    private fun buildDivider(ctx: Context): View = View(ctx).apply {
        setBackgroundColor(palette.divider)
        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1)
    }

    private fun buildSingleRowBar(ctx: Context, bottomStyle: Boolean, floating: Boolean): LinearLayout {
        val heightDp = if (floating) 50f else 54f
        val bar = createSwipeToolbarRow(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val hPad = YueTheme.dp(ctx, if (floating) 8f else 6f)
            setPadding(hPad, 0, hPad, 0)
            if (floating) {
                val skin = YueThemeEngine.activeSkin(ctx)
                if (skin?.honorLiquidGlass != false) {
                    // Ruby Zen: solid frosted-mist bar (same drawable family as the sheets)
                    // — no live-backdrop machinery, always reads as frosted glass.
                    background = HonorLiquidGlassCompat.makeFrostMistDrawable(
                        ctx = ctx,
                        baseColor = palette.toolbarBg,
                        accentColor = YueTheme.accentColor(ctx, palette.isDark),
                        cornerRadiusDp = 26f,
                        isDark = palette.isDark,
                        opacity = if (palette.isDark) 0.72f else 0.80f,
                        withStroke = true
                    )
                } else {
                    val pillFill = YueTheme.withAlpha(palette.toolbarBg, if (palette.isDark) 235 else 242)
                    background = YueTheme.rounded(pillFill, 26f, ctx, palette.divider, 0.85f)
                }
                elevation = YueTheme.dpF(ctx, 10f)
            }
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, YueTheme.dp(ctx, heightDp)).apply {
                if (floating) {
                    val m = YueTheme.dp(ctx, 14f)
                    setMargins(m, YueTheme.dp(ctx, 2f), m, YueTheme.dp(ctx, 10f))
                }
            }
        }

        if (bottomStyle) {
            backBtn = makeIconBtn(ctx, YueIcons.BACK, ctx.getString(R.string.back), { callbacks.onBackLongClicked() }) { callbacks.onBackClicked() }
            bar.addView(backBtn)
        } else {
            if (preset == BrowserLayoutPreset.VIVALDI_TABS && YueTheme.isWideScreen(ctx)) {
                backBtn = makeIconBtn(ctx, YueIcons.BACK, ctx.getString(R.string.back), { callbacks.onBackLongClicked() }) { callbacks.onBackClicked() }
                bar.addView(backBtn)
                fwdBtn = makeIconBtn(ctx, YueIcons.FORWARD, ctx.getString(R.string.forward)) { callbacks.onForwardClicked() }
                bar.addView(fwdBtn)
            }
            homeBtn = makeIconBtn(ctx, YueIcons.HOME, ctx.getString(R.string.home), { callbacks.onHomeLongClicked() }) { callbacks.onHomeClicked() }
            bar.addView(homeBtn)
        }

        val pillH = if (floating) 36f else 40f
        bar.addView(buildOmniboxPill(ctx, compact = floating), LinearLayout.LayoutParams(0, YueTheme.dp(ctx, pillH), 1f).apply {
            marginStart = YueTheme.dp(ctx, 4f)
            marginEnd = YueTheme.dp(ctx, 4f)
        })

        bar.addView(buildTabCounterBtn(ctx))
        val menuIcon = if (bottomStyle) YueIcons.MENU else YueIcons.MORE_VERT
        menuBtn = makeIconBtn(ctx, menuIcon, ctx.getString(R.string.settings), { callbacks.onMenuLongClicked() }) { v -> callbacks.onMenuClicked(v) }
        // Keep the trailing menu glyph off the screen edge (it read as cramped against it).
        (menuBtn?.layoutParams as? LinearLayout.LayoutParams)?.marginEnd = YueTheme.dp(ctx, 4f)
        bar.addView(menuBtn)
        return bar
    }

    private fun buildFullWidthOmniboxRow(ctx: Context, heightDp: Float, pillHeightDp: Float): LinearLayout {
        val bar = createSwipeToolbarRow(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, YueTheme.dp(ctx, heightDp))
            setPadding(YueTheme.dp(ctx, 10f), 0, YueTheme.dp(ctx, 10f), 0)
        }
        bar.addView(buildOmniboxPill(ctx, compact = false), LinearLayout.LayoutParams(0, YueTheme.dp(ctx, pillHeightDp), 1f))
        return bar
    }

    private fun buildBraveBottomNav(ctx: Context, heightDp: Float = 48f): LinearLayout {
        val nav = createSwipeToolbarRow(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, YueTheme.dp(ctx, heightDp))
        }
        fun slot(v: View) = nav.addView(v, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        backBtn = makeIconBtn(ctx, YueIcons.BACK, ctx.getString(R.string.back), { callbacks.onBackLongClicked() }) { callbacks.onBackClicked() }
        fwdBtn = makeIconBtn(ctx, YueIcons.FORWARD, ctx.getString(R.string.forward)) { callbacks.onForwardClicked() }
        homeBtn = makeIconBtn(ctx, YueIcons.HOME, ctx.getString(R.string.home), { callbacks.onHomeLongClicked() }) { callbacks.onHomeClicked() }
        menuBtn = makeIconBtn(ctx, YueIcons.MENU, ctx.getString(R.string.settings), { callbacks.onMenuLongClicked() }) { v -> callbacks.onMenuClicked(v) }
        slot(backBtn!!)
        slot(fwdBtn!!)
        slot(homeBtn!!)
        slot(buildTabCounterBtn(ctx))
        slot(menuBtn!!)
        return nav
    }

    private fun buildOmniboxPill(ctx: Context, compact: Boolean): View {
        val skin = YueThemeEngine.activeSkin(ctx)
        val radius = skin?.pillRadiusDp ?: if (compact) 18f else 20f
        val pill = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            if (skin?.honorLiquidGlass != false) {
                if (compact) {
                    // Ruby Zen: the URL field floats as an opaque pill over the frosted bar.
                    background = YueTheme.rounded(palette.surface, radius, ctx, palette.divider, 1.2f)
                    clipToOutline = true
                } else {
                    background = HonorLiquidGlassCompat.glassButtonDrawable(ctx, radius, palette.isDark)
                    if (android.os.Build.VERSION.SDK_INT >= 23) {
                        foreground = HonorLiquidGlassCompat.rimDrawable(ctx, radius)
                    }
                }
            } else {
                background = YueTheme.rounded(palette.pillBg, radius, ctx)
            }
            setPadding(YueTheme.dp(ctx, 6f), 0, YueTheme.dp(ctx, 4f), 0)
        }
        addressTv = YueTheme.text(ctx, ctx.getString(R.string.omnibox_hint), 14.5f, palette.textSecondary).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            includeFontPadding = false
            setPadding(YueTheme.dp(ctx, 4f), 0, YueTheme.dp(ctx, 4f), 0)
            setOnClickListener { callbacks.onOmniboxClicked() }
            setOnLongClickListener {
                callbacks.onCopyCurrentUrl()
                true
            }
        }
        // Ghost text + holder: during a tab switch the outgoing host slides out while the
        // incoming one slides in from the side (Velo capsule behaviour).
        val ghost = YueTheme.text(ctx, "", 14.5f, palette.textSecondary).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            includeFontPadding = false
            setPadding(YueTheme.dp(ctx, 4f), 0, YueTheme.dp(ctx, 4f), 0)
            visibility = View.INVISIBLE
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        addressGhostTv = ghost
        val holder = FrameLayout(ctx).apply {
            clipChildren = true
            addView(addressTv!!, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER_VERTICAL))
            addView(ghost, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER_VERTICAL))
        }
        addressHolder = holder
        val dots = YueTabDots(ctx).apply {
            setColors(palette.accent, YueTheme.withAlpha(palette.textSecondary, 90))
            setPadding(0, YueTheme.dp(ctx, 2f), 0, 0)
            visibility = View.GONE
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        tabDots = dots
        // Velo omniboxTextHolder column: wrap-height text block + dots 4dp below,
        // centred as a unit inside the pill (was: holder stretched, dots pinned low).
        val addressBox = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL or Gravity.CENTER_VERTICAL
            setPadding(YueTheme.dp(ctx, 6f), 0, YueTheme.dp(ctx, 4f), 0)
            addView(holder, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            addView(dots, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                // Align the dots' left edge with the address text (4dp TextView padding).
                gravity = Gravity.START
                marginStart = YueTheme.dp(ctx, 4f)
                topMargin = YueTheme.dp(ctx, 4f)
            })
        }
        pipChipBtn = ImageView(ctx).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(ctx, YueIcons.PIP, palette.accent, 16f))
            background = YueTheme.ripple(ctx, palette.accentSoft, 12f, palette.isDark)
            contentDescription = ctx.getString(R.string.pip_enter)
            visibility = View.GONE
            setOnClickListener { callbacks.onPipChipClicked() }
        }
        reloadBtn = ImageView(ctx).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(ctx, YueIcons.RELOAD, palette.textSecondary, 16f))
            background = YueTheme.ripple(ctx, Color.TRANSPARENT, 16f, palette.isDark)
            layoutParams = LinearLayout.LayoutParams(YueTheme.dp(ctx, 32f), YueTheme.dp(ctx, 32f))
            setOnClickListener { callbacks.onReloadOrStopClicked() }
        }

        // Velo siteInfoBtn: 32dp slot; the drawable area shrinks via padding depending on
        // content type (Badge -> 4dp, vector glyphs -> 7dp), matching CapsuleBar metrics.
        siteBadge = ImageView(ctx).apply {
            scaleType = ImageView.ScaleType.CENTER
            layoutParams = LinearLayout.LayoutParams(YueTheme.dp(ctx, 32f), YueTheme.dp(ctx, 32f)).apply {
                marginStart = YueTheme.dp(ctx, 1f)
                marginEnd = YueTheme.dp(ctx, 1f)
            }
            background = YueTheme.ripple(ctx, Color.TRANSPARENT, 16f, palette.isDark)
            setOnClickListener { callbacks.onSecurityBadgeClicked() }
            visibility = View.GONE
        }

        pill.addView(siteBadge)
        pill.addView(addressBox, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        pill.addView(pipChipBtn, LinearLayout.LayoutParams(YueTheme.dp(ctx, 28f), YueTheme.dp(ctx, 26f)).apply {
            marginEnd = YueTheme.dp(ctx, 4f)
        })
        pill.addView(reloadBtn)
        val content: View = if (skin?.honorLiquidGlass != false) {
            HonorLiquidGlassCompat.wrapWithVisualEffectLayout(ctx, pill, radius, palette.isDark)
        } else {
            pill
        }
        // Velo capsuleFrame: the load-progress ring is overlaid on the whole pill and
        // traces its outline, tinted by the page's theme color.
        val ring = YuePillRingDrawable(ctx.resources.displayMetrics.density).apply { setColor(palette.accent) }
        pillRing = ring
        val ringView = View(ctx).apply {
            background = ring
            isClickable = false
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        pillRingView = ringView
        return FrameLayout(ctx).apply {
            addView(content, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(ringView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
    }

    private fun buildTabCounterBtn(ctx: Context): FrameLayout {
        val box = YueTheme.text(ctx, "1", 11f, palette.textPrimary, medium = true).apply {
            gravity = Gravity.CENTER
            background = YueTheme.rounded(Color.TRANSPARENT, 5.5f, ctx, palette.textPrimary, 1.55f)
        }
        tabCountTv = box
        return FrameLayout(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(YueTheme.dp(ctx, 44f), YueTheme.dp(ctx, 48f))
            background = YueTheme.ripple(ctx, Color.TRANSPARENT, 22f, palette.isDark)
            addView(box, FrameLayout.LayoutParams(YueTheme.dp(ctx, 20f), YueTheme.dp(ctx, 20f), Gravity.CENTER))
            setOnClickListener { callbacks.onTabSwitcherClicked() }
            setOnLongClickListener {
                callbacks.onTabSwitcherLongClicked()
                true
            }
        }
    }

    private fun makeIconBtn(
        ctx: Context,
        iconPath: String,
        desc: String,
        onLongClick: (() -> Unit)? = null,
        onClick: (View) -> Unit
    ): ImageView {
        return ImageView(ctx).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(ctx, iconPath, palette.textPrimary, 20f))
            background = YueTheme.ripple(ctx, Color.TRANSPARENT, 20f, palette.isDark)
            contentDescription = desc
            layoutParams = LinearLayout.LayoutParams(YueTheme.dp(ctx, 44f), YueTheme.dp(ctx, 46f))
            setOnClickListener { onClick(this) }
            if (onLongClick != null) {
                setOnLongClickListener {
                    onLongClick()
                    true
                }
            }
        }
    }

    /**
     * Live omnibox preview while the tab carousel is dragged (Velo capsule):
     * the outgoing host slides toward -[direction], the neighbour's host slides in from +[direction].
     */
    fun onTabSwipePreview(targetIndex: Int, targetHost: String, fraction: Float, direction: Int) {
        val tv = addressTv ?: return
        val ghost = addressGhostTv ?: return
        val holder = addressHolder ?: return
        if (holder.width <= 0) return
        swipePreviewActive = true
        val w = holder.width * 0.6f
        val f = fraction.coerceIn(0f, 1f)
        if (ghost.text?.toString() != targetHost) ghost.text = targetHost
        ghost.setTextColor(palette.textPrimary)
        ghost.visibility = View.VISIBLE
        tv.translationX = -direction * f * w
        tv.alpha = 1f - f
        ghost.translationX = direction * (1f - f) * w
        ghost.alpha = f
        tabDots?.setSwipe(targetIndex, f)
    }

    fun clearTabSwipePreview() {
        tabDots?.setSwipe(-1, 0f)
        if (!swipePreviewActive) return
        swipePreviewActive = false
        addressTv?.let {
            it.translationX = 0f
            it.alpha = 1f
        }
        addressGhostTv?.let {
            it.visibility = View.INVISIBLE
            it.translationX = 0f
            it.alpha = 1f
        }
    }

    /** Forces the site badge to reload its favicon on the next [updateState]. */
    fun refreshSiteBadge() {
        badgeTag = ""
    }

    fun setScrollHidden(hidden: Boolean) {
        if (scrollHidden == hidden) return
        scrollHidden = hidden
        val topTarget = if (hidden && topSlot.childCount > 0) {
            -(topSlot.height + YueTheme.dp(topSlot.context, 24f)).toFloat().coerceAtLeast(YueTheme.dpF(topSlot.context, 100f))
        } else 0f
        val botTarget = if (hidden && bottomSlot.childCount > 0) {
            val extra = YueTheme.dp(bottomSlot.context, 36f)
            (bottomSlot.height + extra).toFloat().coerceAtLeast(YueTheme.dpF(bottomSlot.context, 120f))
        } else 0f
        val dur = if (hidden) 240L else 280L
        val interp = if (hidden) YueMotion.STANDARD else YueMotion.DECELERATE
        topSlot.animate().cancel()
        bottomSlot.animate().cancel()
        topSlot.animate().translationY(topTarget).setDuration(dur).setInterpolator(interp).withLayer().start()
        val botAnim = bottomSlot.animate().translationY(botTarget).setDuration(dur).setInterpolator(interp).withLayer()
        if (preset == BrowserLayoutPreset.TICH_PHONG_ZEN) {
            botAnim.alpha(if (hidden) 0f else 1f)
        } else {
            bottomSlot.alpha = 1f
        }
        botAnim.start()
        onScrollHiddenChanged?.invoke(hidden)
    }

    fun resetScrollVisibility() {
        val wasHidden = scrollHidden
        scrollHidden = false
        topSlot.animate().cancel()
        bottomSlot.animate().cancel()
        topSlot.translationY = 0f
        topSlot.alpha = 1f
        bottomSlot.translationY = 0f
        bottomSlot.alpha = 1f
        if (wasHidden) onScrollHiddenChanged?.invoke(false)
    }

    private fun createSwipeToolbarRow(ctx: Context): LinearLayout {
        // Velo ToolbarSwipeController constants: horizontal swipe starts at 10dp past touch slop,
        // axis ratio 1.2 keeps it from stealing vertical scrolls.
        val swipeStartDp = YueTheme.dp(ctx, 10f)
        val axisRatio = 1.2f
        return object : LinearLayout(ctx) {
            private var downX = 0f
            private var downY = 0f
            private var dragging = false
            private var tracker: VelocityTracker? = null

            override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = ev.x
                        downY = ev.y
                        dragging = false
                        tracker?.recycle()
                        tracker = VelocityTracker.obtain().apply { addMovement(ev) }
                    }
                    MotionEvent.ACTION_MOVE -> {
                        tracker?.addMovement(ev)
                        val dx = ev.x - downX
                        val dy = ev.y - downY
                        if (!dragging && abs(dx) > swipeStartDp && abs(dx) > abs(dy) * axisRatio) {
                            dragging = true
                            // start from here so the page does not jump by the slop
                            downX += if (dx > 0) swipeStartDp else -swipeStartDp
                            callbacks.onSwipeCarouselBegin()
                            return true
                        }
                        if (abs(dy) > swipeStartDp * 2f && abs(dy) > abs(dx)) {
                            tracker?.recycle()
                            tracker = null
                        }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        if (!dragging) {
                            tracker?.recycle()
                            tracker = null
                        }
                    }
                }
                return dragging || super.onInterceptTouchEvent(ev)
            }

            override fun onTouchEvent(ev: MotionEvent): Boolean {
                when (ev.actionMasked) {
                    MotionEvent.ACTION_MOVE -> {
                        tracker?.addMovement(ev)
                        callbacks.onSwipeCarouselDrag(ev.x - downX)
                        return true
                    }
                    MotionEvent.ACTION_UP -> {
                        val dx = ev.x - downX
                        val vx = tracker?.let {
                            it.addMovement(ev)
                            it.computeCurrentVelocity(1000)
                            it.xVelocity
                        } ?: 0f
                        tracker?.recycle()
                        tracker = null
                        dragging = false
                        callbacks.onSwipeCarouselEnd(dx, vx, false)
                        return true
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        tracker?.recycle()
                        tracker = null
                        dragging = false
                        callbacks.onSwipeCarouselEnd(ev.x - downX, 0f, true)
                        return true
                    }
                }
                return super.onTouchEvent(ev)
            }
        }
    }

    fun updateState(
        ctx: Context,
        displayHost: String,
        isNtp: Boolean,
        isHttps: Boolean,
        sslBypassed: Boolean,
        isLoading: Boolean,
        progress: Int,
        tabCount: Int,
        canGoBack: Boolean,
        canGoForward: Boolean,
        videoPlaying: Boolean = false,
        shieldsActive: Boolean = false,
        activeIndex: Int = 0,
        pageUrl: String = "",
        pageColor: Int = 0
    ) {
        val newText = if (isNtp || displayHost.isEmpty()) ctx.getString(R.string.omnibox_hint) else displayHost
        val newColor = if (isNtp) palette.textSecondary else palette.textPrimary
        val tv = addressTv
        val ghost = addressGhostTv
        val holder = addressHolder
        val slideDir = pendingAddressSlideDir
        pendingAddressSlideDir = 0
        if (slideDir != 0 && tv != null && ghost != null && holder != null &&
            holder.width > 0 && lastShownHost.isNotEmpty() && newText != lastShownHost
        ) {
            // Tab switch: outgoing host slides out, incoming host slides in (Velo capsule).
            val w = holder.width * 0.6f
            tv.animate().cancel()
            ghost.animate().cancel()
            ghost.text = newText
            ghost.setTextColor(newColor)
            ghost.visibility = View.VISIBLE
            ghost.translationX = slideDir * w
            ghost.alpha = 0f
            tv.translationX = 0f
            tv.alpha = 1f
            tv.animate().translationX(-slideDir * w).alpha(0f).setDuration(160).withEndAction {
                tv.text = newText
                tv.setTextColor(newColor)
                tv.translationX = 0f
                tv.alpha = 1f
            }.start()
            ghost.animate().translationX(0f).alpha(1f).setDuration(200).setStartDelay(40).withEndAction {
                ghost.visibility = View.INVISIBLE
                ghost.translationX = 0f
                ghost.alpha = 1f
            }.start()
        } else {
            tv?.apply {
                text = newText
                setTextColor(newColor)
                if (!swipePreviewActive) {
                    translationX = 0f
                    alpha = 1f
                }
            }
            ghost?.apply {
                if (!swipePreviewActive) {
                    visibility = View.INVISIBLE
                    translationX = 0f
                    alpha = 1f
                }
            }
        }
        lastShownHost = newText
        reloadBtn?.apply {
            visibility = if (isNtp) View.GONE else View.VISIBLE
            setImageDrawable(YueIcons.stroke(ctx, if (isLoading) YueIcons.CLOSE else YueIcons.RELOAD, palette.textSecondary, 17f))
        }
        pipChipBtn?.visibility = if (videoPlaying && !isNtp) View.VISIBLE else View.GONE
        tabCountTv?.text = if (tabCount > 99) "99+" else tabCount.toString()
        tabDots?.let { dots ->
            if (!swipePreviewActive) dots.set(tabCount, activeIndex)
            val show = tabCount > 1
            dots.visibility = if (show) View.VISIBLE else View.GONE
            dots.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                if (show) LinearLayout.LayoutParams.WRAP_CONTENT else 0
            ).apply {
                gravity = Gravity.START
                marginStart = YueTheme.dp(ctx, 4f)
                topMargin = if (show) YueTheme.dp(ctx, 4f) else 0
            }
        }
        siteBadge?.let { badge ->
            // Port of VeloBrowserActivity.updateSiteBadge: NTP -> search glyph, plain http ->
            // warning glyph, non-web -> info glyph, https -> circular Badge (favicon or letter).
            val padVector = YueTheme.dp(ctx, 7f)
            val padBadge = YueTheme.dp(ctx, 4f)
            fun showVector(path: String, tint: Int, key: String) {
                if (badgeTag != key) {
                    badgeTag = key
                    badge.setImageDrawable(YueIcons.stroke(ctx, path, tint, 17f))
                    badge.setPadding(padVector, padVector, padVector, padVector)
                }
                badge.visibility = View.VISIBLE
            }
            val isWeb = pageUrl.startsWith("http")
            when {
                isNtp -> showVector(YueIcons.SEARCH, palette.textSecondary, "ntp")
                !isWeb -> showVector(YueIcons.INFO, palette.textSecondary, "info:$displayHost")
                pageUrl.startsWith("http://") ->
                    showVector(YueIcons.WARN, palette.danger, "warn:$displayHost")
                displayHost.isEmpty() ->
                    showVector(YueIcons.INFO, palette.textSecondary, "info:$displayHost")
                else -> {
                    badge.visibility = View.VISIBLE
                    val key = "fav:$displayHost"
                    if (badgeTag != key) {
                        badgeTag = key
                        val letter = YueSiteBadgeDrawable.letterFor(displayHost)
                        val disc = YueSiteBadgeDrawable.colorFor(displayHost)
                        val dark = palette.isDark
                        val dens = ctx.resources.displayMetrics.density
                        badge.setImageDrawable(YueSiteBadgeDrawable(null, letter, disc, dark, dens))
                        badge.setPadding(padBadge, padBadge, padBadge, padBadge)
                        val appCtx = ctx.applicationContext
                        badge.post {
                            Thread {
                                val bmp = vn.tp.yue.data.YueFavicons.load(appCtx, pageUrl)
                                badge.post {
                                    if (badgeTag == key && badge.isAttachedToWindow) {
                                        badge.setImageDrawable(YueSiteBadgeDrawable(bmp, letter, disc, dark, dens))
                                    }
                                }
                            }.start()
                        }
                    }
                }
            }
        }
        backBtn?.apply {
            val showHomeWhenCantBack = backDoublesAsHome()
            val path = if (showHomeWhenCantBack && !canGoBack) YueIcons.HOME else YueIcons.BACK
            setImageDrawable(YueIcons.stroke(ctx, path, palette.textPrimary, 20f))
            alpha = if (canGoBack || showHomeWhenCantBack) 1f else 0.35f
        }
        fwdBtn?.alpha = if (canGoForward) 1f else 0.35f

        // The straight progress bar is gone: load progress is the ring around the pill.
        progressTrack?.visibility = View.GONE

        // Velo capsule ring: page-load progress traced around the omnibox pill,
        // tinted by the page theme color (photonTone) or the accent color.
        pillRing?.let { ring ->
            val show = isLoading && progress in 1..99
            pillRingView?.visibility = if (show) View.VISIBLE else View.INVISIBLE
            ring.setColor(
                if (pageColor != 0) YuePillRingDrawable.photonTone(pageColor, palette.accent, palette.isDark)
                else palette.accent
            )
            ring.setFraction(if (show) progress / 100f else 0f)
        }
    }
}
