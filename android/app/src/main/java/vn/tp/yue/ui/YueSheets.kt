package vn.tp.yue.ui

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.webkit.CookieManager
import android.webkit.WebStorage
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import vn.tp.yue.R
import vn.tp.yue.core.ExternalAppLauncher
import vn.tp.yue.core.UserAgentManager
import vn.tp.yue.core.WindowInsetsControllerCompat
import vn.tp.yue.data.YuePrefsClient
import vn.tp.yue.nativecore.YueNative
import vn.tp.yue.shields.ShieldsManager

/**
 * Enterprise MagicOS 11 × Via × Brave Floating Bottom Sheets:
 * - Standardized 4x4 Bottom Menu with crisp corner numeric badge pills & direct Settings deep-links
 * - Modern MagicOS 11 User-Agent Selector Sheet (replaces legacy AlertDialog)
 * - SVG-illustrated Bookmarks, History & Site Info sheets with consistent floating 24dp card geometry
 */
object YueSheets {

    const val MENU_STYLE_VIA_PAGER = 0
    const val MENU_STYLE_COLLAPSIBLE = 1
    const val MENU_STYLE_FULL = 2

    data class MenuActions(
        val canGoBack: Boolean,
        val canGoForward: Boolean,
        val isBookmarked: Boolean,
        val desktopMode: Boolean,
        val bgPlayEnabled: Boolean,
        val translateActive: Boolean = false,
        val shieldsEnabled: Boolean = true,
        val mediaCount: Int,
        val blockedCount: Int,
        val activeExtensionsCount: Int = 0,
        val installedExtensionsCount: Int = 0,
        val currentTabId: Int = -1,
        val currentUrl: String = "",
        val closedTabTitle: String? = null,
        val onRequestSiteHint: (((YueSiteCardHints.Hint) -> Unit) -> Unit)? = null,
        val onReopenClosedTab: () -> Unit = {},
        val onOpenOfflinePages: () -> Unit = {},
        val onBack: () -> Unit,
        val onForward: () -> Unit,
        val onReload: () -> Unit,
        val onNewTab: () -> Unit,
        val onIncognito: () -> Unit,
        val onBookmarkToggle: () -> Unit,
        val onBookmarks: () -> Unit,
        val onHistory: () -> Unit,
        val onDownloads: () -> Unit,
        val onMediaSniffer: () -> Unit,
        val onQrScanner: () -> Unit,
        val onViewSource: () -> Unit,
        val onUserAgent: () -> Unit,
        val onDesktopToggle: () -> Unit,
        val onTranslate: () -> Unit,
        val onFindInPage: () -> Unit,
        val onShields: () -> Unit,
        val onElementBlocker: () -> Unit,
        val onSecureDns: () -> Unit,
        val onBgPlayToggle: () -> Unit,
        val onBgPlaySettings: () -> Unit,
        val onStorageSettings: () -> Unit,
        val onLayoutPreset: () -> Unit,
        val onSettings: () -> Unit,
        val onCopyLink: () -> Unit,
        val onShare: () -> Unit,
        val onReaderMode: () -> Unit,
        val onReadLater: () -> Unit = {},
        val onBookmarkOptions: () -> Unit = {},
        val onExportSheet: () -> Unit,
        val onTextZoom: () -> Unit,
        val onExtensions: () -> Unit,
        val onRubyVoice: () -> Unit = {},
        val onRubyVoiceSettings: () -> Unit = {},
        val rubyVoiceEnabled: Boolean = true,
        val onInvokeMenuCommand: (String) -> Unit = {},
        val onOpenExtensionDetail: (YuePrefsClient.UserscriptEntry) -> Unit = {},
        val onWebConsole: () -> Unit,
        val autoScrollActive: Boolean = false,
        val onAutoScroll: () -> Unit = {},
        val onAutoScrollSpeed: () -> Unit = {},
        val audioDspActive: Boolean = false,
        val onAudioDsp: () -> Unit = {}
    )

    fun createBottomDialog(act: Activity, palette: YueTheme.Palette, content: View): Dialog? {
        if (act.isFinishing || act.isDestroyed) return null
        val dialog = YueSheetDialog(act, bottomSheet = true)
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE)
        dialog.setCancelable(true)
        dialog.setCanceledOnTouchOutside(true)
        val outer = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            clipChildren = false
            clipToPadding = false
            val m = YueTheme.dp(act, 10f)
            setPadding(m, 0, m, m)
            setOnClickListener { dialog.dismiss() }
        }
        val cardBg = YueTheme.settingsCard(palette)
        val wrapRadiusPx = YueTheme.dpF(act, 24f)
        val wrap = YueSheetDialog.DragLinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            isFocusable = true
            val skin = YueThemeEngine.activeSkin(act)
            val isGlass = skin?.honorLiquidGlass != false
            if (!HonorLiquidGlassCompat.applyDialogCardGlass(act, this, cardBg, palette.isDark, 24f)) {
                val wpBg = YueThemeEngine.createThemeWallpaperDrawable(
                    act,
                    palette,
                    skin,
                    veilColor = cardBg,
                    veilAlpha = if (palette.isDark) 132 else 146,
                    cornerRadiusDp = 24f,
                    strokeColor = if (palette.isDark) palette.divider else 0,
                    strokeDp = if (palette.isDark) 0.8f else 0f
                )
                val base = YueTheme.rounded(
                    cardBg,
                    24f,
                    act,
                    if (palette.isDark) palette.divider else 0,
                    if (palette.isDark) 0.8f else 0f
                )
                val pat = skin?.pattern.orEmpty()
                background = when {
                    wpBg != null -> wpBg
                    pat.isNotEmpty() -> YueThemePatternDrawable(act, palette, pat, ((skin?.patternAlpha ?: 36) * 0.55f).toInt().coerceIn(10, 26), base)
                    else -> base
                }
            }
            clipToOutline = true
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(view: View, outline: android.graphics.Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, wrapRadiusPx)
                }
            }
            elevation = YueTheme.dpF(act, 10f)
            setPadding(0, YueTheme.dp(act, 10f), 0, YueTheme.dp(act, 12f))
            layoutParams = LinearLayout.LayoutParams(
                YueTheme.responsiveWidthPx(act, 520f),
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        val handle = View(act).apply {
            background = YueTheme.rounded(palette.divider, 3f, act)
            layoutParams = LinearLayout.LayoutParams(YueTheme.dp(act, 36f), YueTheme.dp(act, 4f)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                bottomMargin = YueTheme.dp(act, 10f)
            }
        }
        wrap.addView(handle)
        val scrollWrap = YueTheme.createScrollView(act, content)
        wrap.addView(scrollWrap, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))
        val clampHeight = {
            val screenH = act.resources.displayMetrics.heightPixels
            val maxH = (screenH * 0.80f)
                .toInt()
                .coerceAtLeast(YueTheme.dp(act, 260f))
            val contentH = content.measuredHeight
            val targetH = if (contentH > maxH) maxH else LinearLayout.LayoutParams.WRAP_CONTENT
            val lp = scrollWrap.layoutParams as LinearLayout.LayoutParams
            if (lp.height != targetH) {
                scrollWrap.layoutParams = lp.apply { height = targetH }
            }
        }
        content.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> clampHeight() }
        scrollWrap.post(clampHeight)
        outer.addView(wrap)
        WindowInsetsControllerCompat.applySystemInsets(outer, applyTop = false, applyBottom = true)
        dialog.setContentView(outer)
        dialog.attach(outer, wrap, scrollWrap)
        dialog.window?.apply {
            decorView.setPadding(0, 0, 0, 0)
            decorView.setBackgroundColor(Color.TRANSPARENT)
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            // Dim is drawn by YueSheetDialog in step with the panel (no window dim)
            clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            setGravity(Gravity.BOTTOM)
            setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            HonorLiquidGlassCompat.applyWindowGlassIfSupported(this, YueThemeEngine.activeSkin(act)?.honorLiquidGlass != false, 26)
        }
        dialog.show()
        return dialog
    }

    fun showBottomMenu(act: Activity, palette: YueTheme.Palette, actions: MenuActions) {
        if (act.isFinishing || act.isDestroyed) return
        val grid = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            val p = YueTheme.dp(act, 12f)
            setPadding(p, 0, p, YueTheme.dp(act, 2f))
        }
        var dialog: Dialog? = null
        var showCustomizeToolsRef: (() -> Unit)? = null

        val menuSkin = YueThemeEngine.activeSkin(act)
        val isGlassMenu = menuSkin?.honorLiquidGlass != false
        val isFrostMistMenu = isGlassMenu && menuSkin?.useBaseUiColors == true
        // Compact SiteCardMenu header (host monogram, security badge, blocked count, offline library shortcut)
        val curHost = if (actions.currentUrl.startsWith("http")) YueNative.nativeExtractHost(actions.currentUrl) else ""
        if (curHost.isNotEmpty() || !actions.closedTabTitle.isNullOrBlank()) {
            val headerCard = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = when {
                    isFrostMistMenu -> HonorLiquidGlassCompat.frostMistButtonDrawable(act, palette.surface, 16f, palette.isDark)
                    isGlassMenu -> HonorLiquidGlassCompat.glassButtonDrawable(act, 16f, palette.isDark)
                    else -> YueTheme.rounded(palette.pillBg, 16f, act)
                }
                setPadding(YueTheme.dp(act, 12f), YueTheme.dp(act, 8f), YueTheme.dp(act, 10f), YueTheme.dp(act, 8f))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = YueTheme.dp(act, 8f) }
            }
            if (curHost.isNotEmpty()) {
                val mono = curHost.removePrefix("www.").removePrefix("m.").firstOrNull()?.uppercaseChar()?.toString() ?: "Y"
                headerCard.addView(YueTheme.text(act, mono, 13.5f, palette.accent, medium = true).apply {
                    gravity = Gravity.CENTER
                    background = YueTheme.rounded(palette.accentSoft, 10f, act)
                }, LinearLayout.LayoutParams(YueTheme.dp(act, 30f), YueTheme.dp(act, 30f)))
                val isHttps = actions.currentUrl.startsWith("https://", ignoreCase = true)
                val infoCol = LinearLayout(act).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(YueTheme.dp(act, 10f), 0, YueTheme.dp(act, 6f), 0)
                    addView(YueTheme.text(act, curHost, 13f, palette.textPrimary, medium = true).apply {
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    })
                    val status = (if (isHttps) "HTTPS" else "HTTP") +
                        if (actions.blockedCount > 0) " \u2022 ${act.getString(R.string.shields_summary_blocked, actions.blockedCount.toLong())}" else ""
                    addView(YueTheme.text(act, status, 11f, if (isHttps) palette.textSecondary else palette.danger).apply {
                        maxLines = 1
                    })
                }
                headerCard.addView(infoCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                headerCard.addView(YueTheme.text(act, act.getString(R.string.menu_customize_tools), 11.5f, palette.textSecondary, medium = true).apply {
                    background = YueTheme.ripple(act, palette.pillBg, 10f, palette.isDark)
                    setPadding(YueTheme.dp(act, 8f), YueTheme.dp(act, 5f), YueTheme.dp(act, 8f), YueTheme.dp(act, 5f))
                    setOnClickListener {
                        dialog?.dismiss()
                        showCustomizeToolsRef?.invoke()
                    }
                }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = YueTheme.dp(act, 4f)
                })
                headerCard.addView(YueTheme.text(act, act.getString(R.string.menu_offline_short), 11.5f, palette.accent, medium = true).apply {
                    background = YueTheme.ripple(act, palette.accentSoft, 10f, palette.isDark)
                    setPadding(YueTheme.dp(act, 9f), YueTheme.dp(act, 5f), YueTheme.dp(act, 9f), YueTheme.dp(act, 5f))
                    setOnClickListener {
                        dialog?.dismiss()
                        actions.onOpenOfflinePages()
                    }
                })
            } else if (!actions.closedTabTitle.isNullOrBlank()) {
                headerCard.addView(YueTheme.text(act, act.getString(R.string.menu_hint_reopen, actions.closedTabTitle), 12.5f, palette.textPrimary).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                headerCard.addView(YueTheme.text(act, act.getString(R.string.menu_reopen_action), 12f, palette.accent, medium = true).apply {
                    setPadding(YueTheme.dp(act, 10f), YueTheme.dp(act, 4f), YueTheme.dp(act, 6f), YueTheme.dp(act, 4f))
                    setOnClickListener {
                        dialog?.dismiss()
                        actions.onReopenClosedTab()
                    }
                })
            }
            grid.addView(headerCard)
        }
        val hintPill = YueTheme.text(act, "", 12f, palette.accent, medium = true).apply {
            visibility = View.GONE
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            background = YueTheme.ripple(act, palette.accentSoft, 14f, palette.isDark)
            setPadding(YueTheme.dp(act, 12f), YueTheme.dp(act, 8f), YueTheme.dp(act, 12f), YueTheme.dp(act, 8f))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = YueTheme.dp(act, 8f) }
        }
        grid.addView(hintPill)
        if (ExternalAppLauncher.isYoutubeUrl(actions.currentUrl) && ExternalAppLauncher.isNhacQuanInstalled(act)) {
            grid.addView(YueTheme.text(act, act.getString(R.string.open_in_nhac_quan), 12.5f, palette.accent, medium = true).apply {
                gravity = Gravity.CENTER_VERTICAL
                background = YueTheme.ripple(act, palette.accentSoft, 14f, palette.isDark)
                setPadding(YueTheme.dp(act, 12f), YueTheme.dp(act, 9f), YueTheme.dp(act, 12f), YueTheme.dp(act, 9f))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = YueTheme.dp(act, 8f) }
                setOnClickListener {
                    dialog?.dismiss()
                    if (!ExternalAppLauncher.openInNhacQuan(act, actions.currentUrl)) {
                        YueToast.show(act, act.getString(R.string.open_in_nhac_quan_fail), YueToast.Kind.ERROR)
                    }
                }
            })
        }
        actions.onRequestSiteHint?.invoke { hint ->
            if (act.isFinishing || act.isDestroyed || dialog?.isShowing != true) return@invoke
            val (label, action) = when (hint.kind) {
                YueSiteCardHints.HINT_MEDIA -> act.getString(R.string.menu_hint_media) to actions.onMediaSniffer
                YueSiteCardHints.HINT_TRANSLATE -> act.getString(R.string.menu_hint_translate, hint.lang.uppercase()) to actions.onTranslate
                YueSiteCardHints.HINT_READER -> act.getString(R.string.menu_hint_reader, hint.minutes) to actions.onReaderMode
                YueSiteCardHints.HINT_REOPEN -> act.getString(R.string.menu_hint_reopen, hint.closedTitle) to actions.onReopenClosedTab
                else -> return@invoke
            }
            if (hint.kind == YueSiteCardHints.HINT_REOPEN && curHost.isEmpty()) return@invoke
            hintPill.text = label
            hintPill.visibility = View.VISIBLE
            hintPill.setOnClickListener {
                dialog?.dismiss()
                action()
            }
        }
        val enabledScripts = YuePrefsClient.loadUserscripts(act)
            .filter { it.enabled && !vn.tp.yue.userscripts.YueBuiltinUserscripts.isBuiltinEntry(it) }
        if (enabledScripts.isNotEmpty()) {
            val extBox = LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                background = when {
                    isFrostMistMenu -> HonorLiquidGlassCompat.frostMistButtonDrawable(act, palette.surface, 18f, palette.isDark)
                    isGlassMenu -> HonorLiquidGlassCompat.glassButtonDrawable(act, 18f, palette.isDark)
                    else -> YueTheme.rounded(palette.pillBg, 18f, act)
                }
                setPadding(YueTheme.dp(act, 10f), YueTheme.dp(act, 8f), YueTheme.dp(act, 10f), YueTheme.dp(act, 8f))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = YueTheme.dp(act, 10f)
                }
            }
            val extHeader = YueTheme.text(
                act,
                act.getString(R.string.extensions_title),
                11.5f,
                palette.textSecondary,
                medium = true
            ).apply {
                gravity = Gravity.CENTER
                setPadding(0, 0, 0, YueTheme.dp(act, 6f))
            }
            extBox.addView(extHeader)

            val extScroll = HorizontalScrollView(act).apply {
                isHorizontalScrollBarEnabled = false
                isHorizontalFadingEdgeEnabled = true
                setFadingEdgeLength(YueTheme.dp(act, 20f))
                isFillViewport = true
                overScrollMode = View.OVER_SCROLL_NEVER
                val extSlop = android.view.ViewConfiguration.get(act).scaledTouchSlop
                var extDownX = 0f
                var extDownY = 0f
                var extLockH = false
                setOnTouchListener { v, ev ->
                    when (ev.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            extDownX = ev.rawX
                            extDownY = ev.rawY
                            extLockH = false
                        }
                        MotionEvent.ACTION_MOVE -> {
                            val dx = kotlin.math.abs(ev.rawX - extDownX)
                            val dy = kotlin.math.abs(ev.rawY - extDownY)
                            if (!extLockH && dx > extSlop && dx > dy * 1.25f) {
                                extLockH = true
                                v.parent?.requestDisallowInterceptTouchEvent(true)
                            }
                        }
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                            extLockH = false
                            v.parent?.requestDisallowInterceptTouchEvent(false)
                        }
                    }
                    false
                }
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            }
            val extRow = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
            }
            val allTabCmds = if (actions.currentTabId > 0) {
                vn.tp.yue.userscripts.YueUserscriptEngine.getTabMenuCommands(actions.currentTabId)
            } else emptyList()
            val accentPool = if (palette.isDark) {
                intArrayOf(0xFF56B4BC.toInt(), 0xFFE27160.toInt(), 0xFF68B881.toInt(), 0xFFDDA059.toInt(), 0xFFA38ECC.toInt())
            } else {
                intArrayOf(0xFF2D6A70.toInt(), 0xFFB64838.toInt(), 0xFF396146.toInt(), 0xFFA66A2D.toInt(), 0xFF5D4C7A.toInt())
            }

            for (script in enabledScripts) {
                val cmds = allTabCmds.filter { it.scriptId == script.id }
                val gmMap = vn.tp.yue.userscripts.YueUserscriptEngine.getGmStoreSnapshot(act, script.id)
                val hasCustomUi = cmds.isNotEmpty() || gmMap.isNotEmpty()
                val tint = accentPool[(script.name.hashCode() and 0x7FFFFFFF) % accentPool.size]
                val tintSoft = (tint and 0x00FFFFFF) or 0x22000000

                val item = LinearLayout(act).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    background = YueTheme.ripple(act, Color.TRANSPARENT, 12f, palette.isDark)
                    setPadding(YueTheme.dp(act, 6f), YueTheme.dp(act, 4f), YueTheme.dp(act, 6f), YueTheme.dp(act, 4f))
                    layoutParams = LinearLayout.LayoutParams(YueTheme.dp(act, 66f), LinearLayout.LayoutParams.WRAP_CONTENT)

                    val box = FrameLayout(act).apply {
                        layoutParams = LinearLayout.LayoutParams(YueTheme.dp(act, 38f), YueTheme.dp(act, 38f))
                    }
                    val iconImg = ImageView(act).apply {
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        background = YueTheme.rounded(tintSoft, 12f, act)
                        clipToOutline = true
                        setPadding(YueTheme.dp(act, 6f), YueTheme.dp(act, 6f), YueTheme.dp(act, 6f), YueTheme.dp(act, 6f))
                    }
                    val cachedBmp = vn.tp.yue.userscripts.UserscriptAssetStore.loadCachedIconBitmap(act, script.code)
                    if (cachedBmp != null) {
                        iconImg.setImageBitmap(cachedBmp)
                        box.addView(iconImg, FrameLayout.LayoutParams(YueTheme.dp(act, 38f), YueTheme.dp(act, 38f)))
                    } else {
                        val iconPath = pickExtensionIconPath(script.name, script.description)
                        val fallbackView: View = if (iconPath != null) {
                            YueIcons.iconView(act, iconPath, tint, 18f, 38f).apply {
                                background = YueTheme.rounded(tintSoft, 12f, act)
                            }
                        } else {
                            val ch = script.name.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "Y"
                            YueTheme.text(act, ch, 15.5f, tint, medium = true).apply {
                                gravity = Gravity.CENTER
                                background = YueTheme.rounded(tintSoft, 12f, act)
                            }
                        }
                        box.addView(fallbackView, FrameLayout.LayoutParams(YueTheme.dp(act, 38f), YueTheme.dp(act, 38f)))
                        vn.tp.yue.userscripts.UserscriptAssetStore.prefetchIconAsync(act, script.code) { bmp ->
                            if (!act.isFinishing && !act.isDestroyed && dialog?.isShowing == true) {
                                fallbackView.visibility = View.GONE
                                iconImg.setImageBitmap(bmp)
                                if (iconImg.parent == null) {
                                    box.addView(iconImg, 0, FrameLayout.LayoutParams(YueTheme.dp(act, 38f), YueTheme.dp(act, 38f)))
                                }
                            }
                        }
                    }
                    if (hasCustomUi) {
                        box.addView(View(act).apply {
                            background = YueTheme.rounded(palette.accent, 4f, act)
                        }, FrameLayout.LayoutParams(YueTheme.dp(act, 7f), YueTheme.dp(act, 7f), Gravity.TOP or Gravity.END).apply {
                            topMargin = YueTheme.dp(act, 3f)
                            marginEnd = YueTheme.dp(act, 3f)
                        })
                    }
                    addView(box)
                    addView(YueTheme.text(act, script.name, 10.5f, palette.textPrimary).apply {
                        gravity = Gravity.CENTER
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        setPadding(0, YueTheme.dp(act, 3f), 0, 0)
                    })
                    setOnClickListener {
                        dialog?.dismiss()
                        if (!hasCustomUi) {
                            YueToast.show(act, act.getString(R.string.extensions_no_custom_ui))
                        } else {
                            showExtensionCustomSettingsSheet(
                                act = act,
                                palette = palette,
                                script = script,
                                commands = cmds,
                                gmStore = gmMap,
                                onInvokeMenuCommand = actions.onInvokeMenuCommand,
                                onOpenDetail = actions.onOpenExtensionDetail
                            )
                        }
                    }
                }
                extRow.addView(item)
            }
            extScroll.addView(extRow)
            extBox.addView(extScroll)
            grid.addView(extBox)
        }

        // MagicOS 11 / Via / Brave Quick-Action Top Pill Strip (Back · Forward · Reload · Bookmark · New Tab)
        val quickStrip = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = when {
                isFrostMistMenu -> HonorLiquidGlassCompat.frostMistButtonDrawable(act, palette.surface, 18f, palette.isDark)
                isGlassMenu -> HonorLiquidGlassCompat.glassButtonDrawable(act, 18f, palette.isDark)
                else -> YueTheme.rounded(palette.pillBg, 18f, act)
            }
            setPadding(YueTheme.dp(act, 4f), YueTheme.dp(act, 3f), YueTheme.dp(act, 4f), YueTheme.dp(act, 3f))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = YueTheme.dp(act, 10f)
            }
        }
        fun addQuickIcon(path: String, enabled: Boolean, active: Boolean, desc: String, onLong: (() -> Unit)? = null, click: () -> Unit) {
            val tint = when {
                active -> palette.accent
                enabled -> palette.textPrimary
                else -> palette.textSecondary
            }
            val btn = ImageView(act).apply {
                scaleType = ImageView.ScaleType.CENTER
                setImageDrawable(YueIcons.stroke(act, path, tint, 19.5f))
                background = YueTheme.ripple(act, if (active) palette.accentSoft else Color.TRANSPARENT, 14f, palette.isDark)
                alpha = if (enabled || active) 1f else 0.35f
                contentDescription = desc
                setOnClickListener {
                    dialog?.dismiss()
                    click()
                }
                if (onLong != null) {
                    setOnLongClickListener {
                        dialog?.dismiss()
                        onLong()
                        true
                    }
                }
            }
            quickStrip.addView(btn, LinearLayout.LayoutParams(0, YueTheme.dp(act, 42f), 1f))
        }
        addQuickIcon(YueIcons.BACK, actions.canGoBack, false, act.getString(R.string.back), click = actions.onBack)
        addQuickIcon(YueIcons.FORWARD, actions.canGoForward, false, act.getString(R.string.forward), click = actions.onForward)
        addQuickIcon(YueIcons.RELOAD, true, false, act.getString(R.string.reload), click = actions.onReload)
        addQuickIcon(YueIcons.COPY, true, false, act.getString(R.string.copy_link), onLong = actions.onShare, click = actions.onCopyLink)
        addQuickIcon(YueIcons.BOOKMARK, true, actions.isBookmarked, act.getString(R.string.bookmarks), onLong = actions.onBookmarkOptions, click = actions.onBookmarkToggle)
        addQuickIcon(YueIcons.PLUS, true, true, act.getString(R.string.new_tab), click = actions.onNewTab)
        grid.addView(quickStrip)

        data class Tile(
            val id: String,
            val icon: String,
            val label: String,
            val active: Boolean = false,
            val badgeCount: Int = 0,
            val customDrawable: android.graphics.drawable.Drawable? = null,
            val onLongClick: (() -> Unit)? = null,
            val click: () -> Unit
        )

        // Ordered intentionally: first 8 = Core Daily Tools (Page 1 / Collapsed), rest = Pro Power Tools (Page 2 / Expanded)
        val rawAllTiles = listOf(
            Tile("bookmarks", YueIcons.BOOKMARK, act.getString(R.string.bookmarks), actions.isBookmarked, click = actions.onBookmarks),
            Tile("history", YueIcons.HISTORY, act.getString(R.string.history), click = actions.onHistory),
            Tile("downloads", YueIcons.DOWNLOAD, act.getString(R.string.downloads), onLongClick = actions.onStorageSettings, click = actions.onDownloads),
            Tile("media", YueIcons.VIDEO, act.getString(R.string.menu_media_short), actions.mediaCount > 0, badgeCount = actions.mediaCount, click = actions.onMediaSniffer),
            Tile("qr", YueIcons.QR, act.getString(R.string.qr_scanner), click = actions.onQrScanner),
            Tile("incognito", YueIcons.INCOGNITO, act.getString(R.string.incognito_tab), click = actions.onIncognito),
            Tile("shields", YueIcons.SHIELD, act.getString(R.string.menu_shields_short), actions.shieldsEnabled, badgeCount = actions.blockedCount, click = actions.onShields),
            Tile("settings", YueIcons.SETTINGS, act.getString(R.string.settings), onLongClick = actions.onLayoutPreset, click = actions.onSettings),
            Tile("reader", YueIcons.BOOK_OPEN, act.getString(R.string.menu_reader_short), onLongClick = actions.onReadLater, click = actions.onReaderMode),
            Tile("export", YueIcons.EXPORT, act.getString(R.string.menu_export_short), onLongClick = actions.onShare, click = actions.onExportSheet),
            Tile("zoom", YueIcons.TEXT_SIZE, act.getString(R.string.menu_zoom_short), click = actions.onTextZoom),
            Tile("dns", YueIcons.DNS, act.getString(R.string.menu_dns_short), click = actions.onSecureDns),
            Tile("bgplay", YueIcons.HEADPHONES, act.getString(R.string.menu_bg_play_short), actions.bgPlayEnabled, onLongClick = actions.onBgPlaySettings, click = actions.onBgPlayToggle),
            Tile("desktop", YueIcons.DESKTOP, act.getString(R.string.menu_desktop_short), actions.desktopMode, click = actions.onDesktopToggle),
            Tile("translate", YueIcons.TRANSLATE, act.getString(R.string.translate_page), actions.translateActive, click = actions.onTranslate),
            Tile("find", YueIcons.FIND, act.getString(R.string.menu_find_short), click = actions.onFindInPage),
            Tile("source", YueIcons.CODE, act.getString(R.string.menu_source_short), onLongClick = actions.onWebConsole, click = actions.onViewSource),
            Tile("ua", YueIcons.EXTERNAL, act.getString(R.string.menu_ua_short), click = actions.onUserAgent),
            Tile("blocker", YueIcons.WARN, act.getString(R.string.menu_blocker_short), click = actions.onElementBlocker),
            Tile("extensions", YueIcons.CODE_SCRIPT, act.getString(R.string.menu_extensions_short), actions.activeExtensionsCount > 0, badgeCount = actions.activeExtensionsCount, click = actions.onExtensions),
            Tile(
                "ruby_voice",
                YueIcons.AUDIO,
                act.getString(R.string.menu_ruby_voice),
                active = actions.rubyVoiceEnabled,
                onLongClick = actions.onRubyVoiceSettings,
                click = actions.onRubyVoice
            ),
            Tile("autoscroll", YueIcons.PLAY, act.getString(R.string.menu_autoscroll), active = actions.autoScrollActive, onLongClick = actions.onAutoScrollSpeed, click = actions.onAutoScroll),
            Tile("eqdsp", YueIcons.EQUALIZER, act.getString(R.string.menu_eq), active = actions.audioDspActive, click = actions.onAudioDsp)
        )

        val savedOrder = YuePrefsClient.getString(act, YuePrefsClient.KEY_MENU_TOOL_ORDER, "")
            .split(',').map { it.trim() }.filter { it.isNotEmpty() }
        val hiddenSet = YuePrefsClient.getString(act, YuePrefsClient.KEY_MENU_HIDDEN_TOOLS, "")
            .split(',').map { it.trim() }.filter { it.isNotEmpty() && it != "settings" }.toSet()
        val orderedAllTiles = if (savedOrder.isEmpty()) rawAllTiles else {
            val byId = rawAllTiles.associateBy { it.id }
            val head = savedOrder.mapNotNull { byId[it] }
            val tail = rawAllTiles.filter { it.id !in savedOrder }
            head + tail
        }
        // Ruby: in-sheet reorder mode (tap "Sắp xếp" pill, then tap two tiles to swap).
        val orderIds = orderedAllTiles.map { it.id }.toMutableList()
        var reorderMode = false
        var selectedTileKey: String? = null
        lateinit var rebuildTilesContent: () -> Unit

        fun splitVisibleTiles(): Pair<List<Tile>, List<Tile>> {
            val byId = rawAllTiles.associateBy { it.id }
            val vis = orderIds.mapNotNull { byId[it] }.filter { it.id !in hiddenSet }
            return vis.take(8) to vis.drop(8)
        }

        fun persistToolOrder() {
            YuePrefsClient.putString(act, YuePrefsClient.KEY_MENU_TOOL_ORDER, orderIds.joinToString(","))
        }

        fun handleReorderTap(id: String) {
            val sel = selectedTileKey
            if (sel == null || sel == id) {
                selectedTileKey = if (sel == null) id else null
                rebuildTilesContent()
                return
            }
            val i = orderIds.indexOf(sel)
            val j = orderIds.indexOf(id)
            if (i >= 0 && j >= 0) {
                val tmp = orderIds[i]; orderIds[i] = orderIds[j]; orderIds[j] = tmp
                persistToolOrder()
            }
            selectedTileKey = null
            rebuildTilesContent()
        }

        showCustomizeToolsRef = {
            val orderList = orderedAllTiles.map { it.id }.toMutableList()
            val hid = hiddenSet.toMutableSet()
            val byId = rawAllTiles.associateBy { it.id }
            val bodyCol = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
            lateinit var renderEditor: () -> Unit
            renderEditor = {
                bodyCol.removeAllViews()
                orderList.forEachIndexed { idx, id ->
                    val t = byId[id] ?: return@forEachIndexed
                    val row = LinearLayout(act).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(YueTheme.dp(act, 4f), YueTheme.dp(act, 4f), YueTheme.dp(act, 4f), YueTheme.dp(act, 4f))
                    }
                    row.addView(YueIcons.iconView(act, t.icon, palette.textPrimary, 17f, 24f))
                    row.addView(YueTheme.text(act, t.label, 13.5f, palette.textPrimary).apply {
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                        setPadding(YueTheme.dp(act, 10f), 0, YueTheme.dp(act, 6f), 0)
                    }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                    val upBtn = ImageView(act).apply {
                        scaleType = ImageView.ScaleType.CENTER
                        setImageDrawable(YueIcons.stroke(act, YueIcons.CHEVRON_UP, palette.textSecondary, 16f))
                        background = YueTheme.ripple(act, Color.TRANSPARENT, 12f, palette.isDark)
                        contentDescription = act.getString(R.string.menu_move_up)
                        alpha = if (idx > 0) 1f else 0.3f
                        isEnabled = idx > 0
                        setOnClickListener {
                            val tmp = orderList[idx - 1]
                            orderList[idx - 1] = orderList[idx]
                            orderList[idx] = tmp
                            renderEditor()
                        }
                    }
                    val dnBtn = ImageView(act).apply {
                        scaleType = ImageView.ScaleType.CENTER
                        setImageDrawable(YueIcons.stroke(act, YueIcons.CHEVRON_DOWN, palette.textSecondary, 16f))
                        background = YueTheme.ripple(act, Color.TRANSPARENT, 12f, palette.isDark)
                        contentDescription = act.getString(R.string.menu_move_down)
                        alpha = if (idx < orderList.lastIndex) 1f else 0.3f
                        isEnabled = idx < orderList.lastIndex
                        setOnClickListener {
                            val tmp = orderList[idx + 1]
                            orderList[idx + 1] = orderList[idx]
                            orderList[idx] = tmp
                            renderEditor()
                        }
                    }
                    val sw = Switch(act).apply {
                        isChecked = id !in hid
                        isEnabled = id != "settings"
                        YueTheme.tintSwitch(this, palette)
                        contentDescription = act.getString(if (isChecked) R.string.menu_tool_shown else R.string.menu_tool_hidden)
                        setOnCheckedChangeListener { _, checked ->
                            if (id == "settings") return@setOnCheckedChangeListener
                            if (checked) hid.remove(id) else hid.add(id)
                        }
                    }
                    row.addView(upBtn, LinearLayout.LayoutParams(YueTheme.dp(act, 32f), YueTheme.dp(act, 32f)))
                    row.addView(dnBtn, LinearLayout.LayoutParams(YueTheme.dp(act, 32f), YueTheme.dp(act, 32f)))
                    row.addView(sw)
                    bodyCol.addView(row)
                }
            }
            renderEditor()
            val scroll = YueTheme.createScrollView(act, bodyCol)
            val dlg = YueDialogs.showStyledDialog(
                ctx = act,
                palette = palette,
                title = act.getString(R.string.menu_customize_tools),
                iconPath = YueIcons.SLIDERS,
                asBottomSheet = true,
                body = scroll,
                actions = listOf(
                    YueDialogs.DialogAction(act.getString(R.string.menu_tools_reset), YueDialogs.ActionRole.SECONDARY) {
                        YuePrefsClient.putString(act, YuePrefsClient.KEY_MENU_TOOL_ORDER, "")
                        YuePrefsClient.putString(act, YuePrefsClient.KEY_MENU_HIDDEN_TOOLS, "")
                        showBottomMenu(act, palette, actions)
                    },
                    YueDialogs.DialogAction(act.getString(R.string.save), YueDialogs.ActionRole.PRIMARY) {
                        YuePrefsClient.putString(act, YuePrefsClient.KEY_MENU_TOOL_ORDER, orderList.joinToString(","))
                        YuePrefsClient.putString(act, YuePrefsClient.KEY_MENU_HIDDEN_TOOLS, hid.joinToString(","))
                        showBottomMenu(act, palette, actions)
                    }
                )
            )
            scroll.post {
                val maxH = (act.resources.displayMetrics.heightPixels * 0.50f).toInt()
                val lp = scroll.layoutParams as? LinearLayout.LayoutParams
                if (lp != null && scroll.height > maxH) {
                    scroll.layoutParams = lp.apply { height = maxH }
                }
            }
            dlg?.setOnCancelListener {}
        }

        fun buildTileGrid(list: List<Tile>, columns: Int = 4): LinearLayout {
            val container = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
            val slotW = if (columns >= 5) 48f else 54f
            val slotH = if (columns >= 5) 46f else 50f
            val boxDp = if (columns >= 5) 42f else 46f
            val iconDp = if (columns >= 5) 18f else 20f
            val labelSp = if (columns >= 5) 10.5f else 11.5f
            var i = 0
            while (i < list.size) {
                val row = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
                for (c in 0 until columns) {
                    if (i + c < list.size) {
                        val t = list[i + c]
                        val cell = LinearLayout(act).apply {
                            orientation = LinearLayout.VERTICAL
                            gravity = Gravity.CENTER_HORIZONTAL
                            background = if (reorderMode && t.id == selectedTileKey) {
                                YueTheme.rounded(palette.accentSoft, 14f, act)
                            } else {
                                YueTheme.ripple(act, Color.TRANSPARENT, 14f, palette.isDark)
                            }
                            setPadding(YueTheme.dp(act, 2f), YueTheme.dp(act, 7f), YueTheme.dp(act, 2f), YueTheme.dp(act, 7f))

                            val icTint = if (t.active) palette.accent else palette.textPrimary
                            val icBg = if (t.active) palette.accentSoft else palette.pillBg

                            val iconSlot = FrameLayout(act).apply {
                                layoutParams = LinearLayout.LayoutParams(YueTheme.dp(act, slotW), YueTheme.dp(act, slotH))
                            }
                            val tileBox = ImageView(act).apply {
                                scaleType = ImageView.ScaleType.CENTER
                                setImageDrawable(t.customDrawable ?: YueIcons.stroke(act, t.icon, icTint, iconDp))
                                background = when {
                                    isFrostMistMenu && !t.active -> HonorLiquidGlassCompat.frostMistButtonDrawable(act, palette.surface, 15f, palette.isDark)
                                    isGlassMenu && !t.active -> HonorLiquidGlassCompat.glassButtonDrawable(act, 15f, palette.isDark)
                                    else -> YueTheme.rounded(icBg, 15f, act)
                                }
                                if (isGlassMenu && !isFrostMistMenu && android.os.Build.VERSION.SDK_INT >= 23) {
                                    foreground = HonorLiquidGlassCompat.rimDrawable(act, 15f)
                                }
                            }
                            iconSlot.addView(tileBox, FrameLayout.LayoutParams(
                                YueTheme.dp(act, boxDp),
                                YueTheme.dp(act, boxDp),
                                Gravity.CENTER
                            ))

                            if (t.badgeCount > 0) {
                                val badgeText = if (t.badgeCount > 99) "99+" else t.badgeCount.toString()
                                val badgeTv = YueTheme.text(act, badgeText, 9.5f, YueTheme.onAccent(palette), medium = true).apply {
                                    gravity = Gravity.CENTER
                                    background = YueTheme.rounded(palette.accent, 8f, act, YueTheme.settingsCard(palette), 1.5f)
                                    setPadding(YueTheme.dp(act, 5f), YueTheme.dp(act, 1f), YueTheme.dp(act, 5f), YueTheme.dp(act, 1f))
                                    minWidth = YueTheme.dp(act, 18f)
                                }
                                iconSlot.addView(badgeTv, FrameLayout.LayoutParams(
                                    FrameLayout.LayoutParams.WRAP_CONTENT,
                                    FrameLayout.LayoutParams.WRAP_CONTENT,
                                    Gravity.TOP or Gravity.END
                                ))
                            }

                            addView(iconSlot)
                            addView(YueTheme.text(act, t.label, labelSp, if (t.active) palette.accent else palette.textPrimary, medium = t.active).apply {
                                gravity = Gravity.CENTER
                                maxLines = 1
                                ellipsize = TextUtils.TruncateAt.END
                                setPadding(YueTheme.dp(act, 2f), YueTheme.dp(act, 4f), YueTheme.dp(act, 2f), 0)
                            })
                            setOnClickListener {
                                if (reorderMode) {
                                    handleReorderTap(t.id)
                                } else {
                                    dialog?.dismiss()
                                    t.click()
                                }
                            }
                            if (t.onLongClick != null) {
                                setOnLongClickListener {
                                    if (reorderMode) return@setOnLongClickListener true
                                    dialog?.dismiss()
                                    t.onLongClick.invoke()
                                    true
                                }
                            }
                        }
                        row.addView(cell, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                    } else {
                        row.addView(View(act), LinearLayout.LayoutParams(0, 1, 1f))
                    }
                }
                container.addView(row)
                i += columns
            }
            return container
        }

        // Ruby: reorder affordance — tap the pill to enter reorder mode, then tap two tiles to swap.
        val reorderHint = YueTheme.text(act, act.getString(R.string.menu_reorder_hint), 11f, palette.textSecondary).apply {
            gravity = Gravity.CENTER
            visibility = View.GONE
            setPadding(0, YueTheme.dp(act, 2f), 0, YueTheme.dp(act, 6f))
        }
        val editLabel = YueTheme.text(act, act.getString(R.string.bm_reorder), 12f, palette.accent, medium = true)
        val editIcon = ImageView(act).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(act, YueIcons.DRAG, palette.accent, 15f))
        }
        val editPill = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = when {
                isFrostMistMenu -> HonorLiquidGlassCompat.frostMistButtonDrawable(act, palette.surface, 14f, palette.isDark)
                isGlassMenu -> HonorLiquidGlassCompat.glassButtonDrawable(act, 14f, palette.isDark)
                else -> YueTheme.ripple(act, palette.pillBg, 14f, palette.isDark)
            }
            setPadding(YueTheme.dp(act, 12f), YueTheme.dp(act, 5f), YueTheme.dp(act, 12f), YueTheme.dp(act, 5f))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = Gravity.END
                topMargin = YueTheme.dp(act, 2f)
                bottomMargin = YueTheme.dp(act, 4f)
            }
            addView(editIcon, LinearLayout.LayoutParams(YueTheme.dp(act, 16f), YueTheme.dp(act, 16f)).apply {
                marginEnd = YueTheme.dp(act, 5f)
            })
            addView(editLabel)
            setOnClickListener {
                reorderMode = !reorderMode
                if (!reorderMode) {
                    selectedTileKey = null
                    persistToolOrder()
                }
                reorderHint.visibility = if (reorderMode) View.VISIBLE else View.GONE
                editLabel.text = act.getString(if (reorderMode) R.string.done else R.string.bm_reorder)
                editIcon.setImageDrawable(
                    YueIcons.stroke(act, if (reorderMode) YueIcons.CHECK else YueIcons.DRAG, palette.accent, 15f)
                )
                rebuildTilesContent()
            }
        }
        val editRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            addView(editPill)
        }
        val tilesHost = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        grid.addView(editRow)
        grid.addView(reorderHint)
        grid.addView(tilesHost)

        val menuStyle = YuePrefsClient.getInt(act, YuePrefsClient.KEY_MENU_STYLE, MENU_STYLE_COLLAPSIBLE)
        fun renderTilesByStyle(coreTiles: List<Tile>, proTiles: List<Tile>) {
            when (menuStyle) {
            MENU_STYLE_FULL -> {
                tilesHost.addView(buildTileGrid(coreTiles + proTiles))
            }
            MENU_STYLE_COLLAPSIBLE -> {
                tilesHost.addView(buildTileGrid(coreTiles))
                val extraBox = buildTileGrid(proTiles).apply { visibility = View.GONE }
                tilesHost.addView(extraBox)

                var expanded = false
                val toggleLabel = YueTheme.text(act, act.getString(R.string.menu_expand_more), 12f, palette.textSecondary, medium = true)
                val toggleChevron = ImageView(act).apply {
                    scaleType = ImageView.ScaleType.CENTER
                    setImageDrawable(YueIcons.stroke(act, YueIcons.CHEVRON_DOWN, palette.textSecondary, 15f))
                }
                val togglePill = LinearLayout(act).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER
                    background = when {
                        isFrostMistMenu -> HonorLiquidGlassCompat.frostMistButtonDrawable(act, palette.surface, 14f, palette.isDark)
                        isGlassMenu -> HonorLiquidGlassCompat.glassButtonDrawable(act, 14f, palette.isDark)
                        else -> YueTheme.ripple(act, palette.pillBg, 14f, palette.isDark)
                    }
                    setPadding(YueTheme.dp(act, 14f), YueTheme.dp(act, 6f), YueTheme.dp(act, 12f), YueTheme.dp(act, 6f))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply {
                        gravity = Gravity.CENTER_HORIZONTAL
                        topMargin = YueTheme.dp(act, 6f)
                        bottomMargin = YueTheme.dp(act, 2f)
                    }
                    addView(toggleLabel)
                    addView(toggleChevron, LinearLayout.LayoutParams(YueTheme.dp(act, 18f), YueTheme.dp(act, 18f)).apply {
                        marginStart = YueTheme.dp(act, 4f)
                    })
                    setOnClickListener {
                        expanded = !expanded
                        extraBox.visibility = if (expanded) View.VISIBLE else View.GONE
                        toggleLabel.text = act.getString(if (expanded) R.string.menu_collapse else R.string.menu_expand_more)
                        toggleChevron.setImageDrawable(
                            YueIcons.stroke(act, if (expanded) YueIcons.CHEVRON_UP else YueIcons.CHEVRON_DOWN, palette.textSecondary, 15f)
                        )
                    }
                }
                tilesHost.addView(togglePill)
            }
            else -> {
                // Default: Via-style sleek 2-page Horizontal Snap Pager (balanced 10 + 10 tools)
                val allTiles = coreTiles + proTiles
                val pagerFirst = allTiles.take(10)
                val pagerSecond = allTiles.drop(10)
                val pageWidth = (YueTheme.responsiveDialogWidthPx(act, 520f) - YueTheme.dp(act, 44f))
                    .coerceAtLeast(YueTheme.dp(act, 260f))
                val pagesRow = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
                pagesRow.addView(buildTileGrid(pagerFirst, columns = 5), LinearLayout.LayoutParams(pageWidth, LinearLayout.LayoutParams.WRAP_CONTENT))
                pagesRow.addView(buildTileGrid(pagerSecond, columns = 5), LinearLayout.LayoutParams(pageWidth, LinearLayout.LayoutParams.WRAP_CONTENT))

                val dot1 = View(act)
                val dot2 = View(act)
                val tabCoreTv = YueTheme.text(act, act.getString(R.string.menu_page_core), 11.5f, palette.accent, medium = true)
                val tabProTv = YueTheme.text(act, act.getString(R.string.menu_page_tools), 11.5f, palette.textSecondary, medium = false)
                var currentPage = 0

                fun updateIndicator(page: Int) {
                    currentPage = page
                    val wActive = YueTheme.dp(act, 18f)
                    val wIdle = YueTheme.dp(act, 6f)
                    val hDot = YueTheme.dp(act, 5f)
                    dot1.background = YueTheme.rounded(if (page == 0) palette.accent else palette.divider, 3f, act)
                    dot1.layoutParams = LinearLayout.LayoutParams(if (page == 0) wActive else wIdle, hDot).apply {
                        marginEnd = YueTheme.dp(act, 5f)
                    }
                    dot2.background = YueTheme.rounded(if (page == 1) palette.accent else palette.divider, 3f, act)
                    dot2.layoutParams = LinearLayout.LayoutParams(if (page == 1) wActive else wIdle, hDot)
                    tabCoreTv.setTextColor(if (page == 0) palette.accent else palette.textSecondary)
                    tabProTv.setTextColor(if (page == 1) palette.accent else palette.textSecondary)
                }

                var touchStartX = 0f
                var touchStartY = 0f
                var pagerVt: android.view.VelocityTracker? = null
                val pagerSlop = android.view.ViewConfiguration.get(act).scaledTouchSlop
                val pagerFlingPx = YueTheme.dpF(act, 650f)
                val pager = object : HorizontalScrollView(act) {
                    private var lockH = false
                    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
                        when (ev.actionMasked) {
                            MotionEvent.ACTION_DOWN -> {
                                touchStartX = ev.rawX
                                touchStartY = ev.rawY
                                lockH = false
                                pagerVt?.recycle()
                                pagerVt = android.view.VelocityTracker.obtain().also { it.addMovement(ev) }
                            }
                            MotionEvent.ACTION_MOVE -> {
                                pagerVt?.addMovement(ev)
                                val dx = kotlin.math.abs(ev.rawX - touchStartX)
                                val dy = kotlin.math.abs(ev.rawY - touchStartY)
                                if (!lockH && dx > pagerSlop && dx > dy * 1.25f) {
                                    lockH = true
                                    parent?.requestDisallowInterceptTouchEvent(true)
                                }
                            }
                            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                                lockH = false
                                parent?.requestDisallowInterceptTouchEvent(false)
                            }
                        }
                        return super.onInterceptTouchEvent(ev)
                    }

                    override fun fling(velocityX: Int) {
                        // Snap handled cleanly on release via VelocityTracker.
                    }

                    override fun onTouchEvent(ev: MotionEvent): Boolean {
                        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
                            touchStartX = ev.rawX
                            touchStartY = ev.rawY
                            lockH = false
                            pagerVt?.recycle()
                            pagerVt = android.view.VelocityTracker.obtain().also { it.addMovement(ev) }
                        } else {
                            pagerVt?.addMovement(ev)
                        }
                        if (ev.actionMasked == MotionEvent.ACTION_MOVE && !lockH) {
                            val dx = kotlin.math.abs(ev.rawX - touchStartX)
                            val dy = kotlin.math.abs(ev.rawY - touchStartY)
                            if (dx > pagerSlop && dx > dy * 1.25f) {
                                lockH = true
                                parent?.requestDisallowInterceptTouchEvent(true)
                            }
                        }
                        val handled = super.onTouchEvent(ev)
                        if (ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) {
                            val vx = pagerVt?.let { it.computeCurrentVelocity(1000); it.xVelocity } ?: 0f
                            pagerVt?.recycle()
                            pagerVt = null
                            lockH = false
                            parent?.requestDisallowInterceptTouchEvent(false)
                            val dx = ev.rawX - touchStartX
                            val threshold = pageWidth * 0.18f
                            val target = if (ev.actionMasked == MotionEvent.ACTION_CANCEL) {
                                if (scrollX > pageWidth / 2) 1 else 0
                            } else when {
                                vx < -pagerFlingPx || dx < -threshold -> 1
                                vx > pagerFlingPx || dx > threshold -> 0
                                scrollX > pageWidth / 2 -> 1
                                else -> 0
                            }
                            post {
                                smoothScrollTo(target * pageWidth, 0)
                                updateIndicator(target)
                            }
                        }
                        return handled
                    }
                }.apply {
                    isHorizontalScrollBarEnabled = false
                    overScrollMode = View.OVER_SCROLL_NEVER
                    addView(pagesRow)
                }
                tilesHost.addView(pager, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

                // Interactive MagicOS 11 Page Indicator Bar (tap label or dots to flip pages smoothly)
                val indicatorRow = LinearLayout(act).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER
                    setPadding(0, YueTheme.dp(act, 6f), 0, YueTheme.dp(act, 2f))
                }
                tabCoreTv.apply {
                    setPadding(YueTheme.dp(act, 10f), YueTheme.dp(act, 4f), YueTheme.dp(act, 10f), YueTheme.dp(act, 4f))
                    setOnClickListener {
                        pager.smoothScrollTo(0, 0)
                        updateIndicator(0)
                    }
                }
                tabProTv.apply {
                    setPadding(YueTheme.dp(act, 10f), YueTheme.dp(act, 4f), YueTheme.dp(act, 10f), YueTheme.dp(act, 4f))
                    setOnClickListener {
                        pager.smoothScrollTo(pageWidth, 0)
                        updateIndicator(1)
                    }
                }
                val dotsWrap = LinearLayout(act).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER
                    setPadding(YueTheme.dp(act, 6f), 0, YueTheme.dp(act, 6f), 0)
                    addView(dot1)
                    addView(dot2)
                    setOnClickListener {
                        val next = if (currentPage == 0) 1 else 0
                        pager.smoothScrollTo(next * pageWidth, 0)
                        updateIndicator(next)
                    }
                }
                indicatorRow.addView(tabCoreTv)
                indicatorRow.addView(dotsWrap)
                indicatorRow.addView(tabProTv)
                updateIndicator(0)
                tilesHost.addView(indicatorRow)
            }
        }
        }

        rebuildTilesContent = {
            tilesHost.removeAllViews()
            val (coreTiles, proTiles) = splitVisibleTiles()
            renderTilesByStyle(coreTiles, proTiles)
        }
        rebuildTilesContent()

        dialog = createBottomDialog(act, palette, grid)
    }

    fun showExtensionsQuickSheet(
        act: Activity,
        palette: YueTheme.Palette,
        pageUrl: String,
        tabId: Int,
        onInvokeMenuCommand: (String) -> Unit,
        onReloadPage: () -> Unit,
        onOpenDetail: (YuePrefsClient.UserscriptEntry) -> Unit,
        onOpenManager: () -> Unit,
        onOpenStore: () -> Unit
    ) {
        val isWeb = pageUrl.startsWith("http://") || pageUrl.startsWith("https://")
        // Built-in scripts are hidden here; they surface as dedicated toolbar tiles instead.
        val allScripts = YuePrefsClient.loadUserscripts(act)
            .filter { !vn.tp.yue.userscripts.YueBuiltinUserscripts.isBuiltinEntry(it) }
        val matchingHere = if (isWeb) {
            allScripts.filter { YueNative.nativeUserscriptMatchUrl(pageUrl, it.matchRules, it.includeRules, it.excludeRules) }
        } else emptyList()
        val statusMap = vn.tp.yue.userscripts.YueUserscriptEngine.getTabStatuses(tabId)
        val menuCommands = vn.tp.yue.userscripts.YueUserscriptEngine.getTabMenuCommands(tabId)

        var dialog: Dialog? = null
        var showCustomizeToolsRef: (() -> Unit)? = null
        val col = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            val hPad = YueTheme.dp(act, 16f)
            setPadding(hPad, 0, hPad, YueTheme.dp(act, 4f))
        }

        val host = if (isWeb) YueNative.nativeExtractHost(pageUrl).ifBlank { pageUrl } else ""
        val headerTitle = if (host.isNotEmpty()) {
            act.getString(R.string.extensions_quick_title_host, host)
        } else {
            act.getString(R.string.extensions_title)
        }
        val headerRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, YueTheme.dp(act, 10f))
            addView(YueIcons.iconView(act, YueIcons.CODE_SCRIPT, palette.accent, 20f, 36f).apply {
                background = YueTheme.rounded(palette.accentSoft, 11f, act)
            })
            addView(YueTheme.text(act, headerTitle, 15.5f, palette.textPrimary, medium = true).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(YueTheme.dp(act, 10f), 0, 0, 0)
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        }
        col.addView(headerRow)

        val reloadRow = YueTheme.text(act, act.getString(R.string.extensions_quick_reload_btn), 13f, YueTheme.onAccent(palette), medium = true).apply {
            gravity = Gravity.CENTER
            background = YueTheme.ripple(act, palette.accent, 14f, palette.isDark)
            setPadding(YueTheme.dp(act, 14f), YueTheme.dp(act, 10f), YueTheme.dp(act, 14f), YueTheme.dp(act, 10f))
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = YueTheme.dp(act, 10f)
            }
            setOnClickListener {
                dialog?.dismiss()
                onReloadPage()
            }
        }

        val listBox = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        if (matchingHere.isEmpty()) {
            listBox.addView(YueTheme.text(act, act.getString(R.string.extensions_quick_none_here), 13f, palette.textSecondary).apply {
                background = YueTheme.rounded(palette.pillBg, 14f, act)
                setPadding(YueTheme.dp(act, 14f), YueTheme.dp(act, 14f), YueTheme.dp(act, 14f), YueTheme.dp(act, 14f))
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = YueTheme.dp(act, 10f)
                }
            })
        } else {
            for (script in matchingHere) {
                val card = LinearLayout(act).apply {
                    orientation = LinearLayout.VERTICAL
                    background = YueTheme.rounded(palette.pillBg, 16f, act)
                    setPadding(YueTheme.dp(act, 14f), YueTheme.dp(act, 10f), YueTheme.dp(act, 12f), YueTheme.dp(act, 10f))
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = YueTheme.dp(act, 8f)
                    }
                }
                val row = LinearLayout(act).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                val infoCol = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
                val cleanVer = script.version.trim().let { if (it.startsWith("v", true)) it else "v$it" }
                infoCol.addView(YueTheme.text(act, "${script.name}  $cleanVer", 13.5f, palette.textPrimary, medium = true).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
                val st = statusMap[script.id]
                val (stLabel, stColor) = when {
                    !script.enabled -> act.getString(R.string.status_off) to palette.textSecondary
                    st == null -> act.getString(R.string.extensions_status_pending) to palette.textSecondary
                    st.ok -> act.getString(R.string.extensions_status_running) to palette.accent
                    else -> act.getString(R.string.extensions_status_error, st.errorMessage) to palette.danger
                }
                val stTv = YueTheme.text(act, stLabel, 11.5f, stColor, medium = st?.ok == true).apply {
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                }
                infoCol.addView(stTv)
                infoCol.setOnClickListener {
                    dialog?.dismiss()
                    onOpenDetail(script)
                }
                row.addView(infoCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                row.addView(Switch(act).apply {
                    isChecked = script.enabled
                    YueTheme.tintSwitch(this, palette)
                    setOnCheckedChangeListener { _, checked ->
                        YuePrefsClient.toggleUserscript(act, script.id, checked)
                        vn.tp.yue.userscripts.YueUserscriptEngine.invalidate()
                        stTv.text = act.getString(if (checked) R.string.extensions_status_pending else R.string.status_off)
                        stTv.setTextColor(palette.textSecondary)
                        reloadRow.visibility = View.VISIBLE
                    }
                })
                card.addView(row)

                val cmds = menuCommands.filter { it.scriptId == script.id }
                if (cmds.isNotEmpty()) {
                    val cmdStrip = LinearLayout(act).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(0, YueTheme.dp(act, 6f), 0, 0)
                    }
                    for (cmd in cmds) {
                        cmdStrip.addView(YueTheme.text(act, cmd.caption, 12.5f, palette.accent, medium = true).apply {
                            background = YueTheme.ripple(act, palette.accentSoft, 10f, palette.isDark)
                            setPadding(YueTheme.dp(act, 10f), YueTheme.dp(act, 6f), YueTheme.dp(act, 10f), YueTheme.dp(act, 6f))
                            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                                topMargin = YueTheme.dp(act, 4f)
                            }
                            setOnClickListener {
                                dialog?.dismiss()
                                onInvokeMenuCommand(cmd.cmdId)
                            }
                        })
                    }
                    card.addView(cmdStrip)
                }
                listBox.addView(card)
            }
        }
        col.addView(listBox, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        col.addView(reloadRow)

        val btnRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, YueTheme.dp(act, 4f), 0, 0)
        }
        btnRow.addView(YueTheme.text(act, act.getString(R.string.extensions_quick_manage_all, allScripts.size), 13.5f, YueTheme.onAccent(palette), medium = true).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            background = YueTheme.ripple(act, palette.accent, 14f, palette.isDark)
            setPadding(YueTheme.dp(act, 12f), YueTheme.dp(act, 11f), YueTheme.dp(act, 12f), YueTheme.dp(act, 11f))
            setOnClickListener {
                dialog?.dismiss()
                onOpenManager()
            }
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = YueTheme.dp(act, 8f)
        })
        btnRow.addView(YueTheme.text(act, act.getString(R.string.extensions_find_btn), 13.5f, palette.textPrimary, medium = true).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            background = YueTheme.ripple(act, palette.pillBg, 14f, palette.isDark)
            setPadding(YueTheme.dp(act, 12f), YueTheme.dp(act, 11f), YueTheme.dp(act, 12f), YueTheme.dp(act, 11f))
            setOnClickListener {
                dialog?.dismiss()
                onOpenStore()
            }
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        col.addView(btnRow)

        dialog = createBottomDialog(act, palette, col)
    }

    fun showExtensionCustomSettingsSheet(
        act: Activity,
        palette: YueTheme.Palette,
        script: YuePrefsClient.UserscriptEntry,
        commands: List<vn.tp.yue.userscripts.YueUserscriptEngine.RegisteredMenuCommand>,
        gmStore: Map<String, String>,
        onInvokeMenuCommand: (String) -> Unit,
        onOpenDetail: (YuePrefsClient.UserscriptEntry) -> Unit
    ) {
        if (act.isFinishing || act.isDestroyed) return
        var dialog: Dialog? = null
        var showCustomizeToolsRef: (() -> Unit)? = null
        val col = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            val hPad = YueTheme.dp(act, 16f)
            setPadding(hPad, 0, hPad, YueTheme.dp(act, 6f))
        }

        val cleanVer = script.version.trim().let { if (it.startsWith("v", true)) it else "v$it" }
        val headerRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, YueTheme.dp(act, 12f))
            val cachedBmp = vn.tp.yue.userscripts.UserscriptAssetStore.loadCachedIconBitmap(act, script.code)
            if (cachedBmp != null) {
                addView(ImageView(act).apply {
                    scaleType = ImageView.ScaleType.CENTER_CROP
                    setImageBitmap(cachedBmp)
                    background = YueTheme.rounded(palette.accentSoft, 11f, act)
                    clipToOutline = true
                    setPadding(YueTheme.dp(act, 5f), YueTheme.dp(act, 5f), YueTheme.dp(act, 5f), YueTheme.dp(act, 5f))
                }, LinearLayout.LayoutParams(YueTheme.dp(act, 36f), YueTheme.dp(act, 36f)))
            } else {
                addView(YueIcons.iconView(act, YueIcons.CODE_SCRIPT, palette.accent, 20f, 36f).apply {
                    background = YueTheme.rounded(palette.accentSoft, 11f, act)
                })
            }
            val titleCol = LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(YueTheme.dp(act, 10f), 0, YueTheme.dp(act, 8f), 0)
                val nameLine = LinearLayout(act).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    addView(YueTheme.text(act, script.name, 15.5f, palette.textPrimary, medium = true).apply {
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                    if (isOfficialExtension(script.author, script.sourceUrl, script.namespace)) {
                        addView(createVerifiedBadgeView(act, palette, script.name, 18f).apply {
                            setPadding(YueTheme.dp(act, 6f), 0, 0, 0)
                        })
                    }
                }
                addView(nameLine)
                addView(YueTheme.text(act, cleanVer, 11.5f, palette.textSecondary))
            }
            addView(titleCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(YueTheme.text(act, act.getString(R.string.extensions_open_detail), 12.5f, palette.accent, medium = true).apply {
                background = YueTheme.ripple(act, palette.accentSoft, 12f, palette.isDark)
                setPadding(YueTheme.dp(act, 12f), YueTheme.dp(act, 7f), YueTheme.dp(act, 12f), YueTheme.dp(act, 7f))
                setOnClickListener {
                    dialog?.dismiss()
                    onOpenDetail(script)
                }
            })
        }
        col.addView(headerRow)

        val bodyCol = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }

        if (commands.isNotEmpty()) {
            val sortedCmds = commands.sortedBy { it.cmdId.substringAfterLast('_').toIntOrNull() ?: 0 }
            bodyCol.addView(YueTheme.text(act, act.getString(R.string.extensions_menu_commands_title), 12f, palette.textSecondary, medium = true).apply {
                setPadding(0, 0, 0, YueTheme.dp(act, 6f))
            })
            for (cmd in sortedCmds) {
                bodyCol.addView(YueTheme.text(act, cmd.caption, 13.5f, palette.accent, medium = true).apply {
                    background = YueTheme.ripple(act, palette.accentSoft, 14f, palette.isDark)
                    setPadding(YueTheme.dp(act, 14f), YueTheme.dp(act, 11f), YueTheme.dp(act, 14f), YueTheme.dp(act, 11f))
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = YueTheme.dp(act, 8f)
                    }
                    setOnClickListener {
                        dialog?.dismiss()
                        onInvokeMenuCommand(cmd.cmdId)
                    }
                })
            }
        }

        if (gmStore.isNotEmpty()) {
            val collapseByDefault = commands.isNotEmpty()
            val prefsContainer = LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                visibility = if (collapseByDefault) View.GONE else View.VISIBLE
            }
            if (collapseByDefault) {
                var prefsExpanded = false
                val chevron = ImageView(act).apply {
                    scaleType = ImageView.ScaleType.CENTER
                    setImageDrawable(YueIcons.stroke(act, YueIcons.CHEVRON_DOWN, palette.textSecondary, 15f))
                }
                val toggleRow = LinearLayout(act).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = YueTheme.ripple(act, palette.pillBg, 14f, palette.isDark)
                    setPadding(YueTheme.dp(act, 14f), YueTheme.dp(act, 10f), YueTheme.dp(act, 12f), YueTheme.dp(act, 10f))
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = YueTheme.dp(act, 2f)
                        bottomMargin = YueTheme.dp(act, 6f)
                    }
                    addView(YueTheme.text(act, "${act.getString(R.string.extensions_saved_prefs_title)} (${gmStore.size})", 12.5f, palette.textSecondary, medium = true),
                        LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                    addView(chevron, LinearLayout.LayoutParams(YueTheme.dp(act, 18f), YueTheme.dp(act, 18f)))
                    setOnClickListener {
                        prefsExpanded = !prefsExpanded
                        prefsContainer.visibility = if (prefsExpanded) View.VISIBLE else View.GONE
                        chevron.setImageDrawable(YueIcons.stroke(act, if (prefsExpanded) YueIcons.CHEVRON_UP else YueIcons.CHEVRON_DOWN, palette.textSecondary, 15f))
                    }
                }
                bodyCol.addView(toggleRow)
            } else {
                bodyCol.addView(YueTheme.text(act, act.getString(R.string.extensions_saved_prefs_title), 12f, palette.textSecondary, medium = true).apply {
                    setPadding(0, 0, 0, YueTheme.dp(act, 6f))
                })
            }
            bodyCol.addView(prefsContainer)
            for ((k, rawEncoded) in gmStore) {
                val trimmed = rawEncoded.trim()
                val row = LinearLayout(act).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = YueTheme.rounded(palette.pillBg, 14f, act)
                    setPadding(YueTheme.dp(act, 14f), YueTheme.dp(act, 10f), YueTheme.dp(act, 12f), YueTheme.dp(act, 10f))
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = YueTheme.dp(act, 8f)
                    }
                }
                val isBool = trimmed == "true" || trimmed == "false"
                val displayVal = when {
                    trimmed.startsWith("\"") && trimmed.endsWith("\"") && trimmed.length >= 2 ->
                        runCatching { org.json.JSONTokener(trimmed).nextValue()?.toString() ?: trimmed }.getOrDefault(trimmed)
                    else -> trimmed
                }
                val infoCol = LinearLayout(act).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(YueTheme.text(act, k, 13f, palette.textPrimary, medium = true).apply {
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    })
                    if (!isBool) {
                        addView(YueTheme.text(act, displayVal, 11.5f, palette.textSecondary).apply {
                            maxLines = 2
                            ellipsize = TextUtils.TruncateAt.END
                        })
                    }
                }
                row.addView(infoCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                if (isBool) {
                    row.addView(Switch(act).apply {
                        isChecked = trimmed == "true"
                        YueTheme.tintSwitch(this, palette)
                        setOnCheckedChangeListener { _, checked ->
                            vn.tp.yue.userscripts.YueUserscriptEngine.saveGmValue(act, script.id, k, if (checked) "true" else "false")
                            YueToast.show(act, act.getString(R.string.extensions_reload_notice))
                        }
                    })
                } else {
                    row.setOnClickListener {
                        var editDlg: Dialog? = null
                        val editCol = LinearLayout(act).apply {
                            orientation = LinearLayout.VERTICAL
                            val pad = YueTheme.dp(act, 16f)
                            setPadding(pad, 0, pad, YueTheme.dp(act, 6f))
                        }
                        editCol.addView(YueTheme.text(act, k, 15f, palette.textPrimary, medium = true).apply {
                            setPadding(0, 0, 0, YueTheme.dp(act, 10f))
                        })
                        val input = EditText(act).apply {
                            setText(displayVal)
                            setTextColor(palette.textPrimary)
                            setHintTextColor(palette.textSecondary)
                            textSize = 14f
                            background = YueTheme.rounded(palette.pillBg, 14f, act)
                            setPadding(YueTheme.dp(act, 14f), YueTheme.dp(act, 12f), YueTheme.dp(act, 14f), YueTheme.dp(act, 12f))
                            layoutParams = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.MATCH_PARENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT
                            ).apply {
                                bottomMargin = YueTheme.dp(act, 14f)
                            }
                        }
                        editCol.addView(input)

                        val btnRow = LinearLayout(act).apply {
                            orientation = LinearLayout.HORIZONTAL
                            gravity = Gravity.END
                        }
                        btnRow.addView(YueTheme.text(act, act.getString(android.R.string.cancel), 13.5f, palette.textSecondary, medium = true).apply {
                            gravity = Gravity.CENTER
                            background = YueTheme.ripple(act, palette.pillBg, 14f, palette.isDark)
                            setPadding(YueTheme.dp(act, 16f), YueTheme.dp(act, 10f), YueTheme.dp(act, 16f), YueTheme.dp(act, 10f))
                            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                                marginEnd = YueTheme.dp(act, 8f)
                            }
                            setOnClickListener { editDlg?.dismiss() }
                        })
                        btnRow.addView(YueTheme.text(act, act.getString(android.R.string.ok), 13.5f, YueTheme.onAccent(palette), medium = true).apply {
                            gravity = Gravity.CENTER
                            background = YueTheme.ripple(act, palette.accent, 14f, palette.isDark)
                            setPadding(YueTheme.dp(act, 16f), YueTheme.dp(act, 10f), YueTheme.dp(act, 16f), YueTheme.dp(act, 10f))
                            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                            setOnClickListener {
                                val rawText = input.text?.toString() ?: ""
                                val nextEncoded = when {
                                    rawText == "true" || rawText == "false" || rawText == "null" -> rawText
                                    rawText.toDoubleOrNull() != null -> rawText
                                    (rawText.startsWith("{") && rawText.endsWith("}")) ||
                                        (rawText.startsWith("[") && rawText.endsWith("]")) -> rawText
                                    else -> org.json.JSONObject.quote(rawText)
                                }
                                vn.tp.yue.userscripts.YueUserscriptEngine.saveGmValue(act, script.id, k, nextEncoded)
                                YueToast.show(act, act.getString(R.string.extensions_reload_notice))
                                editDlg?.dismiss()
                                dialog?.dismiss()
                            }
                        })
                        editCol.addView(btnRow)
                        editDlg = createBottomDialog(act, palette, editCol)
                    }
                }
                prefsContainer.addView(row)
            }

            prefsContainer.addView(YueTheme.text(act, act.getString(R.string.extensions_reset_prefs), 13f, palette.danger, medium = true).apply {
                gravity = Gravity.CENTER
                background = YueTheme.ripple(act, palette.pillBg, 14f, palette.isDark)
                setPadding(YueTheme.dp(act, 12f), YueTheme.dp(act, 10f), YueTheme.dp(act, 12f), YueTheme.dp(act, 10f))
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = YueTheme.dp(act, 2f)
                }
                setOnClickListener {
                    vn.tp.yue.userscripts.YueUserscriptEngine.clearGmStore(act, script.id)
                    YueToast.show(act, act.getString(R.string.extensions_reload_notice))
                    dialog?.dismiss()
                }
            })
        }

        val scroller = ScrollView(act).apply {
            isVerticalScrollBarEnabled = false
            addView(bodyCol)
        }
        col.addView(scroller, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        dialog = createBottomDialog(act, palette, col)
    }

    fun showSiteInfoSheet(
        act: Activity,
        palette: YueTheme.Palette,
        url: String,
        sslBypassed: Boolean,
        incognito: Boolean,
        onCopyUrl: () -> Unit = {},
        onShareUrl: () -> Unit = {},
        onShowQr: () -> Unit = {},
        onOpenSiteControls: () -> Unit = {},
        blockedOnPage: Int = -1,
        onHideElement: (() -> Unit)? = null,
        onSiteSettingsChanged: () -> Unit
    ) {
        if (act.isFinishing || act.isDestroyed) return
        val host = YueNative.nativeExtractHost(url)
        val isInternal = url.startsWith("yue://") || url.startsWith("about:") || host.isEmpty()
        val col = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            val p = YueTheme.dp(act, 18f)
            setPadding(p, YueTheme.dp(act, 4f), p, YueTheme.dp(act, 10f))
        }
        val statusText = when {
            isInternal -> act.getString(R.string.site_internal)
            sslBypassed || !url.startsWith("https://") -> act.getString(R.string.site_insecure)
            else -> act.getString(R.string.site_secure)
        }
        val statusRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val statusIcon = if (sslBypassed || (!isInternal && !url.startsWith("https://"))) YueIcons.WARN else YueIcons.LOCK
        val statusTint = if (sslBypassed || (!isInternal && !url.startsWith("https://"))) palette.danger else palette.accent
        statusRow.addView(ImageView(act).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(act, statusIcon, statusTint, 18f))
            background = YueTheme.rounded(
                if (statusTint == palette.danger) YueTheme.withAlpha(palette.danger, 28) else palette.accentSoft,
                10f, act
            )
        }, LinearLayout.LayoutParams(YueTheme.dp(act, 34f), YueTheme.dp(act, 34f)))
        val titleCol = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(YueTheme.dp(act, 12f), 0, 0, 0)
            addView(YueTheme.text(act, statusText, 15.5f, if (statusTint == palette.danger) palette.danger else palette.textPrimary, medium = true))
            addView(YueTheme.text(act, url, 11.5f, palette.textSecondary).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.MIDDLE
            })
        }
        statusRow.addView(titleCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        col.addView(statusRow)

        var dialog: Dialog? = null
        var showCustomizeToolsRef: (() -> Unit)? = null
        if (!isInternal) {
            val quickLinkBar = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, YueTheme.dp(act, 12f), 0, YueTheme.dp(act, 4f))
            }
            fun linkPill(icon: String, labelRes: Int, onClick: () -> Unit): LinearLayout {
                return LinearLayout(act).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER
                    background = YueTheme.ripple(act, palette.pillBg, 14f, palette.isDark)
                    setPadding(YueTheme.dp(act, 10f), YueTheme.dp(act, 9f), YueTheme.dp(act, 10f), YueTheme.dp(act, 9f))
                    addView(YueIcons.iconView(act, icon, palette.accent, 16f, 20f))
                    addView(YueTheme.text(act, act.getString(labelRes), 12.5f, palette.textPrimary, medium = true).apply {
                        maxLines = 1
                        setPadding(YueTheme.dp(act, 5f), 0, 0, 0)
                    })
                    setOnClickListener {
                        dialog?.dismiss()
                        onClick()
                    }
                }
            }
            quickLinkBar.addView(linkPill(YueIcons.COPY, R.string.copy_short, onCopyUrl),
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = YueTheme.dp(act, 6f) })
            quickLinkBar.addView(linkPill(YueIcons.SHARE, R.string.share_short, onShareUrl),
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = YueTheme.dp(act, 6f) })
            quickLinkBar.addView(linkPill(YueIcons.QR, R.string.qr_short, onShowQr),
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            col.addView(quickLinkBar)

            col.addView(View(act).apply {
                setBackgroundColor(palette.divider)
                alpha = 0.55f
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply {
                    topMargin = YueTheme.dp(act, 8f)
                    bottomMargin = YueTheme.dp(act, 6f)
                }
            })
            val siteSetting = YuePrefsClient.getSiteSetting(act, host)
            val shieldRow = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, YueTheme.dp(act, 8f), 0, YueTheme.dp(act, 8f))
            }
            shieldRow.addView(LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                addView(YueTheme.text(act, act.getString(R.string.shields_on_site, host), 14f, palette.textPrimary, medium = true))
                if (blockedOnPage >= 0 && !siteSetting.shieldsDisabled) {
                    addView(YueTheme.text(act, act.getString(R.string.shields_blocked_on_page, blockedOnPage), 12f, palette.textSecondary).apply {
                        setPadding(0, YueTheme.dp(act, 2f), 0, 0)
                    })
                }
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            val sw = Switch(act).apply {
                isChecked = !siteSetting.shieldsDisabled
                YueTheme.tintSwitch(this, palette)
                setOnCheckedChangeListener { _, checked ->
                    YuePrefsClient.setSiteShieldsDisabled(act, host, !checked)
                    ShieldsManager.invalidateCaches(act)
                    onSiteSettingsChanged()
                }
            }
            shieldRow.background = YueTheme.ripple(act, Color.TRANSPARENT, 12f, palette.isDark)
            shieldRow.setOnClickListener { sw.toggle() }
            shieldRow.addView(sw)
            col.addView(shieldRow)

            if (onHideElement != null && !siteSetting.shieldsDisabled) {
                col.addView(makeActionRow(act, palette, YueIcons.WARN, act.getString(R.string.shields_hide_element)) {
                    dialog?.dismiss()
                    onHideElement()
                })
            }

            // Granular Site Controls + Cookie Viewer/Editor
            col.addView(makeActionRow(act, palette, YueIcons.SLIDERS, act.getString(R.string.site_controls_title)) {
                dialog?.dismiss()
                onOpenSiteControls()
            })

            // Open current URL directly in Nhac Quan when viewing YouTube
            if (ExternalAppLauncher.isYoutubeUrl(url) && ExternalAppLauncher.isNhacQuanInstalled(act)) {
                col.addView(makeActionRow(act, palette, YueIcons.VIDEO, act.getString(R.string.open_in_nhac_quan)) {
                    dialog?.dismiss()
                    if (!ExternalAppLauncher.openInNhacQuan(act, url)) {
                        YueToast.show(act, act.getString(R.string.open_in_nhac_quan_fail), YueToast.Kind.ERROR)
                    }
                })
            }

            col.addView(makeActionRow(act, palette, YueIcons.EXTERNAL, act.getString(R.string.open_in_external_app)) {
                dialog?.dismiss()
                if (!ExternalAppLauncher.openUrlInNativeApp(act, url)) {
                    YueToast.show(act, act.getString(R.string.ext_app_not_found), YueToast.Kind.ERROR)
                }
            })

            // Per-site User-Agent override button
            col.addView(makeActionRow(act, palette, YueIcons.DESKTOP, act.getString(R.string.ua_site_override, host)) {
                dialog?.dismiss()
                showUserAgentDialog(act, host, palette = palette, onChanged = onSiteSettingsChanged)
            })

            // Clear site cookies (including Secure/Subpath properly)
            col.addView(makeActionRow(act, palette, YueIcons.TRASH, act.getString(R.string.clear_site_data)) {
                clearSiteData(url, host)
                YueToast.show(act, act.getString(R.string.site_data_cleared, host), YueToast.Kind.SUCCESS)
                dialog?.dismiss()
                onSiteSettingsChanged()
            })
        }
        dialog = createBottomDialog(act, palette, col)
    }

    /**
     * Enterprise MagicOS 11 Floating User-Agent Selector Sheet (replaces legacy AlertDialog),
     * with crisp SVG checkmarks, inline custom UA editor, and direct Settings link.
     */
    fun showUserAgentDialog(
        act: Activity,
        hostForOverride: String?,
        palette: YueTheme.Palette = YueTheme.resolve(act, false),
        incognito: Boolean = false,
        onOpenSettings: (() -> Unit)? = null,
        onChanged: () -> Unit
    ) {
        if (act.isFinishing || act.isDestroyed) return
        val col = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(YueTheme.dp(act, 16f), YueTheme.dp(act, 2f), YueTheme.dp(act, 16f), YueTheme.dp(act, 6f))
        }
        var dialog: Dialog? = null
        var showCustomizeToolsRef: (() -> Unit)? = null

        val currentKey = if (hostForOverride.isNullOrEmpty()) {
            if (incognito && !UserAgentManager.incognitoPreset.isNullOrEmpty()) {
                UserAgentManager.incognitoPreset!!
            } else {
                YuePrefsClient.getString(act, YuePrefsClient.KEY_UA_PRESET, UserAgentManager.PRESET_DEFAULT)
            }
        } else {
            val ov = YuePrefsClient.getSiteSetting(act, hostForOverride).customUa
            when {
                ov.isEmpty() -> UserAgentManager.PRESET_DEFAULT
                ov in listOf(UserAgentManager.PRESET_DESKTOP, UserAgentManager.PRESET_IPHONE, UserAgentManager.PRESET_ANDROID_RAW) -> ov
                else -> UserAgentManager.PRESET_CUSTOM
            }
        }

        // Header
        val title = if (hostForOverride.isNullOrEmpty()) act.getString(R.string.user_agent) else act.getString(R.string.ua_site_override, hostForOverride)
        val subtitle = if (hostForOverride.isNullOrEmpty()) act.getString(R.string.ua_apply_global) else act.getString(R.string.ua_apply_site, hostForOverride)
        col.addView(YueTheme.text(act, title, 16.5f, palette.textPrimary, medium = true))
        col.addView(YueTheme.text(act, subtitle, 12f, palette.textSecondary).apply {
            setPadding(0, YueTheme.dp(act, 2f), 0, YueTheme.dp(act, 12f))
        })

        val options = listOf(
            UserAgentManager.PRESET_DEFAULT to act.getString(R.string.ua_default),
            UserAgentManager.PRESET_DESKTOP to act.getString(R.string.ua_desktop),
            UserAgentManager.PRESET_IPHONE to act.getString(R.string.ua_iphone),
            UserAgentManager.PRESET_ANDROID_RAW to act.getString(R.string.ua_android_raw),
            UserAgentManager.PRESET_CUSTOM to act.getString(R.string.ua_custom)
        )

        val listBox = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = YueTheme.rounded(palette.bg, 16f, act)
            clipToOutline = true
        }

        val customEditorBox = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            visibility = if (currentKey == UserAgentManager.PRESET_CUSTOM) View.VISIBLE else View.GONE
            setPadding(0, YueTheme.dp(act, 10f), 0, 0)
        }
        val customInput = YueDialogs.styledEditText(
            ctx = act,
            palette = palette,
            hint = act.getString(R.string.ua_custom_hint),
            initialValue = if (hostForOverride.isNullOrEmpty()) {
                if (incognito && !UserAgentManager.incognitoCustomUa.isNullOrEmpty()) {
                    UserAgentManager.incognitoCustomUa!!
                } else {
                    YuePrefsClient.getString(act, YuePrefsClient.KEY_UA_CUSTOM, "")
                }
            } else {
                YuePrefsClient.getSiteSetting(act, hostForOverride).customUa
            }
        )
        val saveCustomBtn = YueTheme.text(act, act.getString(R.string.save), 13.5f, palette.accent, medium = true).apply {
            gravity = Gravity.CENTER
            background = YueTheme.ripple(act, palette.accentSoft, 14f, palette.isDark)
            setPadding(0, YueTheme.dp(act, 10f), 0, YueTheme.dp(act, 10f))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = YueTheme.dp(act, 8f)
            }
            setOnClickListener {
                val raw = customInput.text?.toString()?.trim() ?: ""
                if (hostForOverride.isNullOrEmpty()) {
                    if (incognito) {
                        UserAgentManager.incognitoPreset = UserAgentManager.PRESET_CUSTOM
                        UserAgentManager.incognitoCustomUa = raw
                    } else {
                        YuePrefsClient.putString(act, YuePrefsClient.KEY_UA_PRESET, UserAgentManager.PRESET_CUSTOM)
                        YuePrefsClient.putString(act, YuePrefsClient.KEY_UA_CUSTOM, raw)
                    }
                } else {
                    YuePrefsClient.setSiteCustomUa(act, hostForOverride, raw)
                }
                dialog?.dismiss()
                onChanged()
            }
        }
        customEditorBox.addView(customInput)
        customEditorBox.addView(saveCustomBtn)

        options.forEachIndexed { idx, (key, label) ->
            if (idx > 0) {
                listBox.addView(View(act).apply {
                    setBackgroundColor(palette.divider)
                    alpha = 0.5f
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply {
                        marginStart = YueTheme.dp(act, 14f)
                        marginEnd = YueTheme.dp(act, 14f)
                    }
                })
            }
            val selected = key == currentKey
            val row = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = YueTheme.ripple(act, Color.TRANSPARENT, 0f, palette.isDark)
                setPadding(YueTheme.dp(act, 14f), YueTheme.dp(act, 12f), YueTheme.dp(act, 14f), YueTheme.dp(act, 12f))
                addView(YueTheme.text(act, label, 14f, if (selected) palette.accent else palette.textPrimary, medium = selected),
                    LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                if (selected) {
                    addView(ImageView(act).apply {
                        scaleType = ImageView.ScaleType.CENTER
                        setImageDrawable(YueIcons.stroke(act, YueIcons.CHECK, palette.accent, 18f, 2f))
                    }, LinearLayout.LayoutParams(YueTheme.dp(act, 22f), YueTheme.dp(act, 22f)))
                }
                setOnClickListener {
                    if (key == UserAgentManager.PRESET_CUSTOM) {
                        customEditorBox.visibility = View.VISIBLE
                        customInput.requestFocus()
                    } else {
                        if (hostForOverride.isNullOrEmpty()) {
                            if (incognito) {
                                UserAgentManager.incognitoPreset = key
                            } else {
                                YuePrefsClient.putString(act, YuePrefsClient.KEY_UA_PRESET, key)
                            }
                        } else {
                            YuePrefsClient.setSiteCustomUa(act, hostForOverride, if (key == UserAgentManager.PRESET_DEFAULT) "" else key)
                        }
                        dialog?.dismiss()
                        onChanged()
                    }
                }
            }
            listBox.addView(row)
        }
        col.addView(listBox)
        col.addView(customEditorBox)

        if (onOpenSettings != null) {
            col.addView(makeSettingsFooterLink(act, palette) {
                dialog?.dismiss()
                onOpenSettings()
            })
        }
        dialog = createBottomDialog(act, palette, col)
    }

    /**
     * Live MagicOS 11 Homepage Customization Bottom Sheet — toggle any NTP element ON/OFF
     * and watch the Homepage update in real time behind the sheet!
     */
    fun showNtpCustomizeSheet(
        act: Activity,
        palette: YueTheme.Palette,
        onChanged: () -> Unit,
        onOpenAppearanceSettings: () -> Unit
    ) {
        if (act.isFinishing || act.isDestroyed) return
        val col = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(YueTheme.dp(act, 16f), YueTheme.dp(act, 2f), YueTheme.dp(act, 16f), YueTheme.dp(act, 6f))
        }
        var dialog: Dialog? = null
        var showCustomizeToolsRef: (() -> Unit)? = null
        col.addView(YueTheme.text(act, act.getString(R.string.ntp_customize), 16.5f, palette.textPrimary, medium = true))
        col.addView(YueTheme.text(act, act.getString(R.string.ntp_customize_desc), 12f, palette.textSecondary).apply {
            setPadding(0, YueTheme.dp(act, 2f), 0, YueTheme.dp(act, 12f))
        })

        val card = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = YueTheme.rounded(palette.bg, 16f, act)
            clipToOutline = true
        }
        val toggles = listOf(
            Triple(YuePrefsClient.KEY_NTP_SHOW_LOGO, R.string.ntp_show_logo, R.string.ntp_show_logo_desc),
            Triple(YuePrefsClient.KEY_NTP_SHOW_SEARCH, R.string.ntp_show_search, R.string.ntp_show_search_desc),
            Triple(YuePrefsClient.KEY_NTP_SHOW_SHORTCUTS, R.string.ntp_show_shortcuts, R.string.ntp_show_shortcuts_desc),
            Triple(YuePrefsClient.KEY_NTP_SHOW_TELEMETRY, R.string.ntp_show_telemetry, R.string.ntp_show_telemetry_desc),
            Triple(YuePrefsClient.KEY_NTP_SHOW_HALO, R.string.ntp_show_halo, R.string.ntp_show_halo_desc)
        )
        toggles.forEachIndexed { idx, (key, titleRes, descRes) ->
            if (idx > 0) {
                card.addView(View(act).apply {
                    setBackgroundColor(palette.divider)
                    alpha = 0.5f
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply {
                        marginStart = YueTheme.dp(act, 14f)
                        marginEnd = YueTheme.dp(act, 14f)
                    }
                })
            }
            val row = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = YueTheme.ripple(act, Color.TRANSPARENT, 0f, palette.isDark)
                setPadding(YueTheme.dp(act, 14f), YueTheme.dp(act, 10f), YueTheme.dp(act, 12f), YueTheme.dp(act, 10f))
                val info = LinearLayout(act).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(YueTheme.text(act, act.getString(titleRes), 14f, palette.textPrimary, medium = true))
                    addView(YueTheme.text(act, act.getString(descRes), 11.5f, palette.textSecondary))
                }
                addView(info, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                val sw = Switch(act).apply {
                    isChecked = YuePrefsClient.getBool(act, key, true)
                    YueTheme.tintSwitch(this, palette)
                    setOnCheckedChangeListener { _, checked ->
                        YuePrefsClient.putBool(act, key, checked)
                        onChanged()
                    }
                }
                addView(sw)
                setOnClickListener { sw.toggle() }
            }
            card.addView(row)
        }
        col.addView(card)
        col.addView(makeSettingsFooterLink(act, palette) {
            dialog?.dismiss()
            onOpenAppearanceSettings()
        })
        dialog = createBottomDialog(act, palette, col)
    }

    private fun makeSettingsFooterLink(act: Activity, palette: YueTheme.Palette, onClick: () -> Unit): LinearLayout {
        return LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = YueTheme.ripple(act, palette.pillBg, 14f, palette.isDark)
            setPadding(YueTheme.dp(act, 14f), YueTheme.dp(act, 11f), YueTheme.dp(act, 12f), YueTheme.dp(act, 11f))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = YueTheme.dp(act, 10f)
            }
            addView(ImageView(act).apply {
                scaleType = ImageView.ScaleType.CENTER
                setImageDrawable(YueIcons.stroke(act, YueIcons.SETTINGS, palette.accent, 17f))
            }, LinearLayout.LayoutParams(YueTheme.dp(act, 22f), YueTheme.dp(act, 22f)))
            addView(YueTheme.text(act, act.getString(R.string.sheet_open_in_settings), 13f, palette.accent, medium = true).apply {
                setPadding(YueTheme.dp(act, 10f), 0, 0, 0)
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(ImageView(act).apply {
                scaleType = ImageView.ScaleType.CENTER
                setImageDrawable(YueIcons.stroke(act, YueIcons.CHEVRON_RIGHT, palette.accent, 15f))
            }, LinearLayout.LayoutParams(YueTheme.dp(act, 18f), YueTheme.dp(act, 18f)))
            setOnClickListener { onClick() }
        }
    }

    private fun makeActionRow(act: Activity, palette: YueTheme.Palette, icon: String, label: String, onClick: () -> Unit): LinearLayout {
        return LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = YueTheme.ripple(act, Color.TRANSPARENT, 12f, palette.isDark)
            setPadding(YueTheme.dp(act, 4f), YueTheme.dp(act, 11f), YueTheme.dp(act, 4f), YueTheme.dp(act, 11f))
            addView(ImageView(act).apply {
                scaleType = ImageView.ScaleType.CENTER
                setImageDrawable(YueIcons.stroke(act, icon, palette.textSecondary, 18.5f))
            }, LinearLayout.LayoutParams(YueTheme.dp(act, 26f), YueTheme.dp(act, 26f)))
            addView(YueTheme.text(act, label, 14f, palette.textPrimary).apply {
                setPadding(YueTheme.dp(act, 12f), 0, 0, 0)
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(ImageView(act).apply {
                scaleType = ImageView.ScaleType.CENTER
                setImageDrawable(YueIcons.stroke(act, YueIcons.CHEVRON_RIGHT, palette.textSecondary, 15f))
                alpha = 0.55f
            }, LinearLayout.LayoutParams(YueTheme.dp(act, 18f), YueTheme.dp(act, 18f)))
            setOnClickListener { onClick() }
        }
    }

    private fun makeUrlRow(act: Activity, palette: YueTheme.Palette, iconPath: String, title: String, url: String, onClick: () -> Unit): LinearLayout {
        return LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = YueTheme.ripple(act, Color.TRANSPARENT, 0f, palette.isDark)
            setPadding(YueTheme.dp(act, 16f), YueTheme.dp(act, 10f), YueTheme.dp(act, 16f), YueTheme.dp(act, 10f))
            addView(ImageView(act).apply {
                scaleType = ImageView.ScaleType.CENTER
                setImageDrawable(YueIcons.stroke(act, iconPath, palette.accent, 16f))
                background = YueTheme.rounded(palette.accentSoft, 10f, act)
            }, LinearLayout.LayoutParams(YueTheme.dp(act, 34f), YueTheme.dp(act, 34f)))
            val col = LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(YueTheme.dp(act, 12f), 0, 0, 0)
                addView(YueTheme.text(act, title.ifBlank { url }, 14f, palette.textPrimary, medium = true).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
                addView(YueTheme.text(act, url, 11.5f, palette.textSecondary).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
            }
            addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            setOnClickListener { onClick() }
        }
    }

    private fun clearSiteData(url: String, host: String) {
        val origin = YueNative.nativeExtractOrigin(url)
        if (origin.isNotEmpty()) {
            WebStorage.getInstance().deleteOrigin(origin)
        }
        val cm = CookieManager.getInstance()
        val existing = cm.getCookie(url) ?: return
        val secureSuffix = if (url.startsWith("https://")) "; Secure" else ""
        for (pair in existing.split(';')) {
            val name = pair.substringBefore('=').trim()
            if (name.isEmpty()) continue
            cm.setCookie(url, "$name=; Max-Age=0; Path=/$secureSuffix")
            cm.setCookie(url, "$name=; Max-Age=0; Path=/; Domain=$host$secureSuffix")
            cm.setCookie(url, "$name=; Max-Age=0; Path=/; Domain=.$host$secureSuffix")
        }
        cm.flush()
    }

    fun showExportSheet(
        act: Activity,
        palette: YueTheme.Palette,
        onShare: () -> Unit,
        onCopy: () -> Unit,
        onQr: () -> Unit,
        onPdf: () -> Unit,
        onOfflineMht: () -> Unit,
        onShotVisible: () -> Unit,
        onShotFull: () -> Unit,
        onAddToHomeScreen: () -> Unit,
        onWebConsole: () -> Unit,
        onOpenNhacQuan: (() -> Unit)? = null
    ) {
        if (act.isFinishing || act.isDestroyed) return
        val col = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(YueTheme.dp(act, 16f), YueTheme.dp(act, 2f), YueTheme.dp(act, 16f), YueTheme.dp(act, 8f))
        }
        var dialog: Dialog? = null
        var showCustomizeToolsRef: (() -> Unit)? = null
        col.addView(YueTheme.text(act, act.getString(R.string.export_sheet_title), 16.5f, palette.textPrimary, medium = true))
        col.addView(YueTheme.text(act, act.getString(R.string.export_sheet_sub), 12f, palette.textSecondary).apply {
            setPadding(0, YueTheme.dp(act, 2f), 0, YueTheme.dp(act, 10f))
        })
        fun row(icon: String, labelRes: Int, action: () -> Unit) {
            col.addView(makeActionRow(act, palette, icon, act.getString(labelRes)) {
                dialog?.dismiss()
                action()
            })
        }
        if (onOpenNhacQuan != null) {
            col.addView(makeActionRow(act, palette, YueIcons.VIDEO, act.getString(R.string.open_in_nhac_quan)) {
                dialog?.dismiss()
                onOpenNhacQuan()
            })
        }
        row(YueIcons.SHARE, R.string.share_link, onShare)
        row(YueIcons.COPY, R.string.copy_link, onCopy)
        row(YueIcons.QR, R.string.qr_share_title, onQr)
        row(YueIcons.EXPORT, R.string.export_pdf, onPdf)
        row(YueIcons.DOWNLOAD, R.string.save_offline_mht, onOfflineMht)
        row(YueIcons.IMAGE, R.string.capture_screenshot, onShotVisible)
        row(YueIcons.LAYOUT, R.string.capture_full_page, onShotFull)
        row(YueIcons.PLUS, R.string.add_to_home_screen, onAddToHomeScreen)
        row(YueIcons.TERMINAL, R.string.web_inspector_console, onWebConsole)
        dialog = createBottomDialog(act, palette, col)
    }

    fun showTextZoomSheet(
        act: Activity,
        palette: YueTheme.Palette,
        currentZoom: Int,
        onDismiss: (() -> Unit)? = null,
        onZoomChanged: (Int) -> Unit
    ) {
        if (act.isFinishing || act.isDestroyed) return
        var zoom = currentZoom.coerceIn(50, 200)
        val col = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(YueTheme.dp(act, 18f), YueTheme.dp(act, 4f), YueTheme.dp(act, 18f), YueTheme.dp(act, 10f))
        }
        val topRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        topRow.addView(YueTheme.text(act, act.getString(R.string.text_zoom_title), 16.5f, palette.textPrimary, medium = true),
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val valTv = YueTheme.text(act, "$zoom%", 15f, palette.accent, medium = true)
        topRow.addView(valTv)
        col.addView(topRow)

        val seek = android.widget.SeekBar(act).apply {
            max = 150 // 50..200 step 1
            progress = zoom - 50
            YueTheme.tintSeekBar(this, palette)
            setPadding(0, YueTheme.dp(act, 14f), 0, YueTheme.dp(act, 12f))
            setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: android.widget.SeekBar?, p: Int, fromUser: Boolean) {
                    val v = ((50 + p) / 5) * 5
                    if (v != zoom) {
                        zoom = v
                        valTv.text = "$zoom%"
                        onZoomChanged(zoom)
                    }
                }
                override fun onStartTrackingTouch(sb: android.widget.SeekBar?) {}
                override fun onStopTrackingTouch(sb: android.widget.SeekBar?) {}
            })
        }
        col.addView(seek)

        val presetsRow = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
        for (pct in listOf(85, 100, 115, 130, 150)) {
            val chip = YueTheme.text(act, "$pct%", 13f, palette.textPrimary, medium = true).apply {
                gravity = Gravity.CENTER
                background = YueTheme.ripple(act, palette.pillBg, 14f, palette.isDark)
                setPadding(0, YueTheme.dp(act, 8f), 0, YueTheme.dp(act, 8f))
                setOnClickListener {
                    zoom = pct
                    seek.progress = pct - 50
                    valTv.text = "$pct%"
                    onZoomChanged(pct)
                }
            }
            presetsRow.addView(chip, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = if (pct != 150) YueTheme.dp(act, 6f) else 0
            })
        }
        col.addView(presetsRow)
        val dlg = createBottomDialog(act, palette, col)
        dlg?.setOnDismissListener { onDismiss?.invoke() }
    }

    fun isOfficialExtension(author: String, sourceUrl: String, namespace: String = ""): Boolean {
        val u = sourceUrl.trim().lowercase(java.util.Locale.ROOT)
        if (u.startsWith("https://raw.githubusercontent.com/doccosau/yue-browser/") ||
            u.startsWith("https://github.com/doccosau/yue-browser/") ||
            u.startsWith("https://doccosau.github.io/yue-browser/")
        ) return true
        val a = author.trim()
        val ns = namespace.trim().lowercase(java.util.Locale.ROOT)
        return a.equals("Yue Browser Official Team", ignoreCase = true) &&
            (ns.isEmpty() || ns.startsWith("https://doccosau.github.io/yue-browser"))
    }

    fun createVerifiedBadgeView(act: Activity, palette: YueTheme.Palette, scriptName: String, sizeDp: Float = 18f): View {
        val wrap = FrameLayout(act).apply {
            val sz = YueTheme.dp(act, sizeDp)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            val circle = ImageView(act).apply {
                scaleType = ImageView.ScaleType.CENTER
                setImageDrawable(YueIcons.stroke(act, YueIcons.CHECK, Color.WHITE, sizeDp * 0.62f))
                background = YueTheme.rounded(0xFF1D9BF0.toInt(), sizeDp / 2f, act)
                contentDescription = act.getString(R.string.extensions_official_badge_title)
            }
            addView(circle, FrameLayout.LayoutParams(sz, sz, Gravity.CENTER))
            setOnClickListener {
                showOfficialExtensionDialog(act, palette, scriptName)
            }
        }
        return wrap
    }

    fun showOfficialExtensionDialog(act: Activity, palette: YueTheme.Palette, scriptName: String) {
        if (act.isFinishing || act.isDestroyed) return
        var dlg: Dialog? = null
        val col = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            val pad = YueTheme.dp(act, 20f)
            setPadding(pad, YueTheme.dp(act, 8f), pad, YueTheme.dp(act, 8f))
        }
        val badge = ImageView(act).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(act, YueIcons.CHECK, Color.WHITE, 26f))
            background = YueTheme.rounded(0xFF1D9BF0.toInt(), 24f, act)
        }
        col.addView(badge, LinearLayout.LayoutParams(YueTheme.dp(act, 48f), YueTheme.dp(act, 48f)).apply {
            bottomMargin = YueTheme.dp(act, 12f)
        })
        col.addView(YueTheme.text(act, act.getString(R.string.extensions_official_badge_title), 16.5f, palette.textPrimary, medium = true).apply {
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, YueTheme.dp(act, 6f))
        })
        if (scriptName.isNotBlank()) {
            col.addView(YueTheme.text(act, scriptName, 13.5f, palette.accent, medium = true).apply {
                gravity = Gravity.CENTER
                setPadding(0, 0, 0, YueTheme.dp(act, 8f))
            })
        }
        col.addView(YueTheme.text(act, act.getString(R.string.extensions_official_badge_desc), 13.5f, palette.textSecondary).apply {
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, YueTheme.dp(act, 16f))
        })
        col.addView(YueTheme.text(act, act.getString(android.R.string.ok), 14f, YueTheme.onAccent(palette), medium = true).apply {
            gravity = Gravity.CENTER
            background = YueTheme.ripple(act, palette.accent, 14f, palette.isDark)
            setPadding(YueTheme.dp(act, 16f), YueTheme.dp(act, 11f), YueTheme.dp(act, 16f), YueTheme.dp(act, 11f))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            setOnClickListener { dlg?.dismiss() }
        })
        dlg = createBottomDialog(act, palette, col)
    }

    private fun pickExtensionIconPath(name: String, desc: String): String? {
        val text = "$name $desc".lowercase(java.util.Locale.ROOT)
        return when {
            "ad" in text || "block" in text || "sponsor" in text || "chặn" in text -> YueIcons.SHIELD
            "video" in text || "youtube" in text || "pip" in text || "player" in text -> YueIcons.VIDEO
            "audio" in text || "music" in text || "nhạc" in text -> YueIcons.AUDIO
            "dark" in text || "night" in text || "tối" in text || "moon" in text -> YueIcons.YUE_MOON
            "download" in text || "tải" in text || "save" in text -> YueIcons.DOWNLOAD
            "read" in text || "novel" in text || "truyện" in text || "book" in text -> YueIcons.BOOK_OPEN
            "translate" in text || "dịch" in text -> YueIcons.TRANSLATE
            "fast" in text || "speed" in text || "boost" in text -> YueIcons.FLASH
            else -> null
        }
    }
}
