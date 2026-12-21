package vn.tp.yue.userscripts

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import vn.tp.yue.R
import vn.tp.yue.data.YuePrefsClient
import vn.tp.yue.nativecore.YueNative
import vn.tp.yue.ui.YueDialogs
import vn.tp.yue.ui.YueIcons
import vn.tp.yue.ui.YueIllustrations
import vn.tp.yue.ui.YueSheets
import vn.tp.yue.ui.YueTheme
import vn.tp.yue.ui.YueToast

/**
 * Reusable Yue Extensions Management body shared by [YueUserscriptsActivity] and
 * [vn.tp.yue.ui.YueSettingsActivity]'s two-pane wide layout.
 */
class YueUserscriptsPage(
    private val act: Activity,
    private val palette: YueTheme.Palette,
    private val scope: CoroutineScope,
    private val listCol: LinearLayout,
    private val activeUrl: String = "",
    private val activeTabId: Int = -1,
    private val embeddedSearch: Boolean = false,
    private val onChanged: () -> Unit = {}
) {

    private var lastSearchQuery: String = ""
    private var isCheckingAllUpdates: Boolean = false
    private lateinit var itemsCol: LinearLayout

    fun buildHeaderActions(): List<View> {
        val findBtn = ImageView(act).apply {
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = act.getString(R.string.extensions_find_btn)
            setImageDrawable(YueIcons.stroke(act, YueIcons.SEARCH, palette.textPrimary, 20f))
            background = YueTheme.ripple(act, Color.TRANSPARENT, 22f, palette.isDark)
            layoutParams = LinearLayout.LayoutParams(YueTheme.dp(act, 42f), YueTheme.dp(act, 42f))
            setOnClickListener { openExtensionsStore() }
        }
        val updateAllBtn = ImageView(act).apply {
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = act.getString(R.string.extensions_check_all_updates)
            setImageDrawable(YueIcons.stroke(act, YueIcons.RELOAD, palette.textPrimary, 19f))
            background = YueTheme.ripple(act, Color.TRANSPARENT, 22f, palette.isDark)
            layoutParams = LinearLayout.LayoutParams(YueTheme.dp(act, 42f), YueTheme.dp(act, 42f)).apply {
                marginStart = YueTheme.dp(act, 2f)
            }
            setOnClickListener { checkAllUpdates() }
        }
        val installBtn = ImageView(act).apply {
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = act.getString(R.string.extensions_install_btn)
            setImageDrawable(YueIcons.stroke(act, YueIcons.PLUS, palette.accent, 21f))
            background = YueTheme.ripple(act, palette.accentSoft, 22f, palette.isDark)
            layoutParams = LinearLayout.LayoutParams(YueTheme.dp(act, 42f), YueTheme.dp(act, 42f)).apply {
                marginStart = YueTheme.dp(act, 4f)
            }
            setOnClickListener { showInstallOptionsMenu() }
        }
        return listOf(findBtn, updateAllBtn, installBtn)
    }

    fun render() {
        listCol.removeAllViews()
        if (embeddedSearch) {
            val (searchRow, _) = YueTheme.buildSearchBar(act, palette, act.getString(R.string.extensions_search_hint)) { q ->
                lastSearchQuery = q
                reload(lastSearchQuery)
            }
            (searchRow.layoutParams as? LinearLayout.LayoutParams)?.apply {
                leftMargin = 0
                rightMargin = 0
                topMargin = 0
                bottomMargin = YueTheme.dp(act, 10f)
            }
            listCol.addView(searchRow)
        }
        itemsCol = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        listCol.addView(itemsCol, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))
        reload(lastSearchQuery)
    }

    fun setSearchQuery(q: String) {
        lastSearchQuery = q
        reload(lastSearchQuery)
    }

    fun reload(query: String = lastSearchQuery) {
        if (!::itemsCol.isInitialized) return
        itemsCol.removeAllViews()

        val bannerCard = LinearLayout(act).apply {
            background = YueTheme.rounded(YueTheme.settingsCard(palette), 20f, act)
            clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = YueTheme.dp(act, 10f)
            }
            addView(
                View(act).apply {
                    background = YueIllustrations.heroIllustration(act, YueIllustrations.HeroType.EXTENSIONS, palette)
                },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, YueTheme.dp(act, 104f))
            )
        }
        itemsCol.addView(bannerCard)
        itemsCol.addView(YueTheme.text(act, act.getString(R.string.extensions_desc), 12.5f, palette.textSecondary).apply {
            setPadding(YueTheme.dp(act, 4f), 0, 0, YueTheme.dp(act, 10f))
        })
        itemsCol.addView(
            buildActionStrip(),
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = YueTheme.dp(act, 12f)
            }
        )

        // Built-in scripts (e.g. Ruby Voice) are default Ruby features driven from the
        // toolbar menu, so they are not listed in the extensions manager.
        val allItems = YuePrefsClient.loadUserscripts(act)
            .filter { !YueBuiltinUserscripts.isBuiltin(it.sourceUrl) }
        val q = query.trim()
        val items = if (q.isEmpty()) allItems else allItems.filter {
            it.name.contains(q, ignoreCase = true) ||
                it.description.contains(q, ignoreCase = true) ||
                it.matchRules.contains(q, ignoreCase = true) ||
                it.includeRules.contains(q, ignoreCase = true)
        }
        if (items.isEmpty()) {
            val emptyBox = LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                background = YueTheme.rounded(YueTheme.settingsCard(palette), 20f, act)
                setPadding(
                    YueTheme.dp(act, 20f),
                    YueTheme.dp(act, 22f),
                    YueTheme.dp(act, 20f),
                    YueTheme.dp(act, 24f)
                )
            }
            emptyBox.addView(
                View(act).apply {
                    background = YueIllustrations.heroIllustration(act, YueIllustrations.HeroType.EXTENSIONS, palette)
                },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, YueTheme.dp(act, 92f))
            )
            val emptyMsg = if (allItems.isNotEmpty() && q.isNotEmpty()) {
                act.getString(R.string.search_no_results)
            } else {
                act.getString(R.string.extensions_empty)
            }
            emptyBox.addView(YueTheme.text(act, emptyMsg, 14f, palette.textSecondary).apply {
                gravity = Gravity.CENTER
                setPadding(0, YueTheme.dp(act, 10f), 0, 0)
            })
            itemsCol.addView(emptyBox)
            return
        }

        val isWebActive = activeUrl.startsWith("http://") || activeUrl.startsWith("https://")
        val tabStatusMap = if (activeTabId >= 0) YueUserscriptEngine.getTabStatuses(activeTabId) else emptyMap()
        val matchingHere = if (isWebActive) {
            items.filter { YueNative.nativeUserscriptMatchUrl(activeUrl, it.matchRules, it.includeRules, it.excludeRules) }
        } else emptyList()

        if (isWebActive && matchingHere.isNotEmpty()) {
            val host = YueNative.nativeExtractHost(activeUrl).ifBlank { activeUrl }
            itemsCol.addView(YueTheme.text(act, act.getString(R.string.extensions_section_active_here, host), 12.5f, palette.accent, medium = true).apply {
                setPadding(YueTheme.dp(act, 4f), 0, 0, YueTheme.dp(act, 8f))
            })
            for (item in matchingHere) {
                itemsCol.addView(
                    buildScriptCard(item, tabStatusMap[item.id], showSiteStatus = true),
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = YueTheme.dp(act, 10f)
                    }
                )
            }
        }

        val enabledCount = allItems.count { it.enabled }
        itemsCol.addView(YueTheme.text(act, act.getString(R.string.extensions_section_all, enabledCount, allItems.size), 12.5f, palette.textSecondary, medium = true).apply {
            setPadding(
                YueTheme.dp(act, 4f),
                if (matchingHere.isNotEmpty()) YueTheme.dp(act, 6f) else 0,
                0,
                YueTheme.dp(act, 8f)
            )
        })
        for (item in items) {
            itemsCol.addView(
                buildScriptCard(item, tabStatusMap[item.id], showSiteStatus = false),
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = YueTheme.dp(act, 10f)
                }
            )
        }
    }

    private fun buildScriptCard(
        item: YuePrefsClient.UserscriptEntry,
        runStatus: YueUserscriptEngine.ScriptRunStatus?,
        showSiteStatus: Boolean
    ): LinearLayout {
        val card = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = YueTheme.ripple(act, YueTheme.settingsCard(palette), 20f, palette.isDark)
            clipToOutline = true
            setPadding(
                YueTheme.dp(act, 16f),
                YueTheme.dp(act, 13f),
                YueTheme.dp(act, 14f),
                YueTheme.dp(act, 13f)
            )
            setOnClickListener { openExtensionDetail(item, runStatus) }
        }
        val top = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val titleCol = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        val cleanVer = item.version.trim().let { if (it.startsWith("v", true)) it else "v$it" }
        val titleLine = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(
                YueTheme.text(act, "${item.name}  $cleanVer", 14.5f, palette.textPrimary, medium = true).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                },
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            )
            if (YueSheets.isOfficialExtension(item.author, item.sourceUrl, item.namespace)) {
                addView(YueSheets.createVerifiedBadgeView(act, palette, item.name, 17f).apply {
                    setPadding(YueTheme.dp(act, 6f), 0, 0, 0)
                })
            }
        }
        titleCol.addView(titleLine)
        val patternPreview = item.matchRules.lines().firstOrNull { it.isNotBlank() }
            ?: item.includeRules.lines().firstOrNull { it.isNotBlank() }
            ?: "*://*/*"
        val sub = buildString {
            append(item.description.ifBlank { patternPreview })
            val parsedMeta = UserscriptAssetStore.parseMetaJson(item.metaJson)
            if (parsedMeta.requires.isNotEmpty()) {
                append(" \u2022 ")
                append(act.getString(R.string.extensions_requires_badge, parsedMeta.requires.size))
            }
        }
        titleCol.addView(YueTheme.text(act, sub, 12f, palette.textSecondary).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        })

        var badgeTv: TextView? = null
        if (showSiteStatus) {
            val (badgeText, badgeFg, badgeBg) = when {
                !item.enabled -> Triple(act.getString(R.string.status_off), palette.textSecondary, palette.pillBg)
                runStatus == null -> Triple(act.getString(R.string.extensions_status_pending), palette.textSecondary, palette.pillBg)
                runStatus.ok -> Triple(act.getString(R.string.extensions_status_running), palette.accent, palette.accentSoft)
                else -> Triple(
                    act.getString(R.string.extensions_status_error, runStatus.errorMessage),
                    palette.danger,
                    YueTheme.withAlpha(palette.danger, 28)
                )
            }
            badgeTv = YueTheme.text(act, badgeText, 11f, badgeFg, medium = true).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                background = YueTheme.rounded(badgeBg, 8f, act)
                setPadding(YueTheme.dp(act, 8f), YueTheme.dp(act, 2f), YueTheme.dp(act, 8f), YueTheme.dp(act, 2f))
            }
            titleCol.addView(LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, YueTheme.dp(act, 6f), 0, 0)
                addView(badgeTv)
            })
        }

        top.addView(titleCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        val sw = Switch(act).apply {
            isChecked = item.enabled
            YueTheme.tintSwitch(this, palette)
            setOnCheckedChangeListener { _, checked ->
                YuePrefsClient.toggleUserscript(act, item.id, checked)
                YueUserscriptEngine.invalidate()
                onChanged()
                badgeTv?.apply {
                    text = act.getString(if (checked) R.string.extensions_status_pending else R.string.status_off)
                    setTextColor(palette.textSecondary)
                    background = YueTheme.rounded(palette.pillBg, 8f, act)
                }
            }
        }
        top.addView(sw)
        card.addView(top)

        val actionsScroll = HorizontalScrollView(act).apply {
            isHorizontalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            setPadding(0, YueTheme.dp(act, 8f), 0, 0)
        }
        val actions = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        fun pill(label: String, color: Int, onClick: () -> Unit): TextView =
            YueTheme.text(act, label, 11.5f, color, medium = true).apply {
                maxLines = 1
                background = YueTheme.ripple(act, palette.pillBg, 10f, palette.isDark)
                setPadding(YueTheme.dp(act, 10f), YueTheme.dp(act, 5f), YueTheme.dp(act, 10f), YueTheme.dp(act, 5f))
                setOnClickListener { onClick() }
            }

        val remoteUrl = item.updateUrl.ifBlank { item.sourceUrl }
        if (remoteUrl.startsWith("https://")) {
            actions.addView(
                pill(act.getString(R.string.extensions_check_updates), palette.accent) {
                    YueUserscriptsActivity.promptInstallFromUrl(act, remoteUrl, scope, palette) {
                        onChanged()
                        reload()
                    }
                },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = YueTheme.dp(act, 6f)
                }
            )
        }
        if (!YueUserscriptEngine.isGmStoreEmpty(act, item.id)) {
            lateinit var clearPill: TextView
            clearPill = pill(act.getString(R.string.extensions_clear_data), palette.textSecondary) {
                YueDialogs.showConfirm(
                    ctx = act,
                    title = act.getString(R.string.extensions_clear_data),
                    message = act.getString(R.string.extensions_clear_data_confirm, item.name),
                    positiveText = act.getString(R.string.extensions_clear_data),
                    negativeText = act.getString(R.string.cancel),
                    danger = true,
                    iconPath = YueIcons.TRASH,
                    palette = palette,
                    onPositive = {
                        YueUserscriptEngine.clearGmStore(act, item.id)
                        clearPill.visibility = View.GONE
                        YueToast.show(act, act.getString(R.string.extensions_data_cleared, item.name), YueToast.Kind.SUCCESS)
                    }
                )
            }
            actions.addView(
                clearPill,
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    marginEnd = YueTheme.dp(act, 6f)
                }
            )
        }
        actions.addView(
            pill(act.getString(R.string.edit), palette.textPrimary) { showEditorDialog(item) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = YueTheme.dp(act, 6f)
            }
        )
        if (!YueBuiltinUserscripts.isBuiltin(item.sourceUrl)) {
            actions.addView(pill(act.getString(R.string.delete), palette.danger) {
                YueDialogs.showConfirm(
                    ctx = act,
                    title = act.getString(R.string.delete),
                    message = act.getString(R.string.extensions_delete_confirm, item.name),
                    positiveText = act.getString(R.string.delete),
                    negativeText = act.getString(R.string.cancel),
                    danger = true,
                    iconPath = YueIcons.TRASH,
                    palette = palette,
                    onPositive = {
                        YuePrefsClient.deleteUserscript(act, item.id)
                        YueUserscriptEngine.clearGmStore(act, item.id)
                        YueUserscriptEngine.invalidate()
                        scope.launch(Dispatchers.IO) {
                            UserscriptAssetStore.pruneUnusedAssets(act, YuePrefsClient.loadUserscripts(act))
                        }
                        onChanged()
                        reload()
                    }
                )
            })
        }
        actionsScroll.addView(actions)
        card.addView(actionsScroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        return card
    }

    private fun buildActionStrip(): LinearLayout {
        val row = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        fun ctaBtn(icon: String, label: String, primary: Boolean, onClick: () -> Unit): LinearLayout {
            val bg = if (primary) palette.accent else YueTheme.settingsCard(palette)
            val fg = if (primary) YueTheme.onAccent(palette) else palette.textPrimary
            return LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                background = YueTheme.ripple(act, bg, 16f, palette.isDark)
                if (!primary) {
                    foreground = YueTheme.rounded(Color.TRANSPARENT, 16f, act, palette.divider, 0.9f)
                }
                setPadding(YueTheme.dp(act, 12f), YueTheme.dp(act, 12f), YueTheme.dp(act, 12f), YueTheme.dp(act, 12f))
                addView(YueIcons.iconView(act, icon, fg, 17f, 20f))
                addView(YueTheme.text(act, label, 13.5f, fg, medium = true).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(YueTheme.dp(act, 7f), 0, 0, 0)
                })
                setOnClickListener { onClick() }
            }
        }
        row.addView(
            ctaBtn(YueIcons.SEARCH, act.getString(R.string.extensions_find_btn), primary = true) {
                openExtensionsStore()
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = YueTheme.dp(act, 8f)
            }
        )
        row.addView(
            ctaBtn(YueIcons.IMPORT, act.getString(R.string.extensions_install_btn), primary = false) {
                showInstallOptionsMenu()
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        return row
    }

    private fun showInstallOptionsMenu() {
        YueDialogs.showActionMenu(
            ctx = act,
            title = act.getString(R.string.extensions_install_btn),
            iconPath = YueIcons.CODE_SCRIPT,
            palette = palette,
            items = listOf(
                YueDialogs.MenuItem(act.getString(R.string.extensions_install_url), YueIcons.EXTERNAL) {
                    promptUrlInstall()
                },
                YueDialogs.MenuItem(act.getString(R.string.extensions_install_file), YueIcons.IMPORT) {
                    openFilePicker()
                },
                YueDialogs.MenuItem(act.getString(R.string.extensions_new), YueIcons.PLUS) {
                    showEditorDialog(null)
                }
            )
        )
    }

    private fun promptUrlInstall() {
        YueDialogs.showTextInput(
            ctx = act,
            title = act.getString(R.string.extensions_install_url),
            hint = act.getString(R.string.extensions_install_url_hint),
            message = act.getString(R.string.extensions_install_url_desc),
            positiveText = act.getString(R.string.install_now),
            negativeText = act.getString(R.string.cancel),
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI,
            iconPath = YueIcons.CODE_SCRIPT,
            palette = palette
        ) { rawUrl ->
            val u = rawUrl.trim()
            if (u.isNotEmpty()) {
                YueUserscriptsActivity.promptInstallFromUrl(act, u, scope, palette) {
                    onChanged()
                    reload()
                }
            }
        }
    }

    private fun openExtensionsStore() {
        try {
            act.startActivityForResult(Intent(act, YueExtensionsStoreActivity::class.java), REQ_STORE_BROWSE)
        } catch (_: Exception) {
        }
    }

    private fun openExtensionDetail(
        item: YuePrefsClient.UserscriptEntry,
        runStatus: YueUserscriptEngine.ScriptRunStatus? = null
    ) {
        val parsedMeta = UserscriptAssetStore.parseMetaJson(item.metaJson)
        val intent = Intent(act, YueExtensionDetailActivity::class.java).apply {
            putExtra(YueExtensionDetailActivity.EXTRA_NAME, item.name)
            putExtra(YueExtensionDetailActivity.EXTRA_VERSION, item.version)
            putExtra(YueExtensionDetailActivity.EXTRA_DESCRIPTION, item.description)
            putExtra(YueExtensionDetailActivity.EXTRA_AUTHOR, item.author)
            putExtra(YueExtensionDetailActivity.EXTRA_MATCH, item.matchRules)
            putExtra(YueExtensionDetailActivity.EXTRA_HOME_URL, parsedMeta.homepageUrl)
            putExtra(YueExtensionDetailActivity.EXTRA_CODE_URL, item.sourceUrl)
            putExtra(YueExtensionDetailActivity.EXTRA_INSTALLED_ID, item.id)
            if (runStatus != null && !runStatus.ok && runStatus.errorMessage.isNotBlank()) {
                putExtra(YueExtensionDetailActivity.EXTRA_LAST_ERROR, runStatus.errorMessage)
            }
        }
        try {
            act.startActivityForResult(intent, REQ_DETAIL_OPEN)
        } catch (_: Exception) {
        }
    }

    private fun openFilePicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        try {
            act.startActivityForResult(intent, REQ_PICK_SCRIPT)
        } catch (_: Exception) {
        }
    }

    fun handleActivityResult(requestCode: Int, resultCode: Int, data: Intent?): Boolean {
        if (requestCode != REQ_PICK_SCRIPT && requestCode != REQ_STORE_BROWSE && requestCode != REQ_DETAIL_OPEN) {
            return false
        }
        if ((requestCode == REQ_STORE_BROWSE || requestCode == REQ_DETAIL_OPEN) && resultCode == Activity.RESULT_OK) {
            onChanged()
            reload()
            return true
        }
        if (requestCode == REQ_PICK_SCRIPT && resultCode == Activity.RESULT_OK) {
            val uri: Uri = data?.data ?: return true
            val raw = runCatching {
                act.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText().take(2 * 1024 * 1024) } ?: ""
            }.getOrDefault("")
            if (raw.isBlank()) {
                YueToast.show(act, act.getString(R.string.export_failed), YueToast.Kind.ERROR)
                return true
            }
            saveRawScript(raw, existingId = 0L, sourceUrl = "")
        }
        return true
    }

    private fun saveRawScript(rawCode: String, existingId: Long, sourceUrl: String = "") {
        val parsedQuick = YueNative.parseUserscriptMeta(rawCode)
        if (parsedQuick == null || (!parsedQuick.hasHeader && !rawCode.contains("==UserScript=="))) {
            YueToast.show(act, act.getString(R.string.extensions_invalid_script), YueToast.Kind.ERROR)
            return
        }
        YueToast.show(act, act.getString(R.string.loading))
        val safeSourceUrl = if (sourceUrl.startsWith("https://")) sourceUrl else ""
        scope.launch {
            val (entryName, failedCount) = withContext(Dispatchers.IO) {
                val deps = UserscriptAssetStore.prepareAndCacheDependencies(act, parsedQuick)
                val existingList = YuePrefsClient.loadUserscripts(act)
                val targetId = if (existingId > 0L) {
                    existingId
                } else {
                    UserscriptAssetStore.findMatchingInstalledScript(existingList, parsedQuick, safeSourceUrl)?.id ?: 0L
                }
                val entry = UserscriptAssetStore.buildEntryFromParsed(
                    existingId = targetId,
                    meta = parsedQuick,
                    rawCode = rawCode,
                    sourceUrl = safeSourceUrl,
                    metaJson = deps.metaJson,
                    enabled = true
                )
                YuePrefsClient.saveUserscript(act, entry)
                YueUserscriptEngine.invalidate()
                UserscriptAssetStore.pruneUnusedAssets(act, YuePrefsClient.loadUserscripts(act))
                entry.name to (deps.failedRequires.size + deps.failedResources.size)
            }
            if (act.isFinishing || act.isDestroyed) return@launch
            if (failedCount > 0) {
                YueToast.show(act, act.getString(R.string.extensions_requires_warn, failedCount), long = true)
            } else {
                YueToast.show(act, act.getString(R.string.extensions_saved, entryName), YueToast.Kind.SUCCESS)
            }
            onChanged()
            reload()
        }
    }

    private fun checkAllUpdates() {
        if (isCheckingAllUpdates) return
        isCheckingAllUpdates = true
        YueToast.show(act, act.getString(R.string.extensions_updating_all))
        scope.launch {
            val (hasRemote, updatedCount, failedDepsCount) = withContext(Dispatchers.IO) {
                val remoteScripts = YuePrefsClient.loadUserscripts(act).filter {
                    it.updateUrl.startsWith("https://") || it.sourceUrl.startsWith("https://")
                }
                if (remoteScripts.isEmpty()) return@withContext Triple(false, 0, 0)
                var count = 0
                var depWarn = 0
                for (existing in remoteScripts) {
                    val resolved = UserscriptAssetStore.resolveUpdateScriptPayload(existing) ?: continue
                    val (raw, meta) = resolved
                    if (meta.version == existing.version && raw.trim() == existing.code.trim()) continue
                    val deps = UserscriptAssetStore.prepareAndCacheDependencies(act, meta)
                    depWarn += deps.failedRequires.size + deps.failedResources.size
                    val updatedEntry = UserscriptAssetStore.buildEntryFromParsed(
                        existingId = existing.id,
                        meta = meta,
                        rawCode = raw,
                        sourceUrl = existing.sourceUrl.ifBlank { existing.updateUrl },
                        metaJson = deps.metaJson,
                        enabled = existing.enabled
                    )
                    YuePrefsClient.saveUserscript(act, updatedEntry)
                    count++
                }
                if (count > 0) {
                    YueUserscriptEngine.invalidate()
                    UserscriptAssetStore.pruneUnusedAssets(act, YuePrefsClient.loadUserscripts(act))
                }
                Triple(true, count, depWarn)
            }
            isCheckingAllUpdates = false
            if (act.isFinishing || act.isDestroyed) return@launch
            if (!hasRemote || updatedCount == 0) {
                YueToast.show(act, act.getString(R.string.extensions_up_to_date), YueToast.Kind.SUCCESS)
            } else {
                val toastText = if (failedDepsCount > 0) {
                    "${act.getString(R.string.extensions_updated_count, updatedCount)} (${act.getString(R.string.extensions_requires_warn, failedDepsCount)})"
                } else {
                    act.getString(R.string.extensions_updated_count, updatedCount)
                }
                YueToast.show(act, toastText)
                onChanged()
                reload()
            }
        }
    }

    private fun showEditorDialog(existing: YuePrefsClient.UserscriptEntry?) {
        val sample = existing?.code ?: """
            // ==UserScript==
            // @name        My Extension
            // @version     1.0
            // @match       https://*/*
            // @run-at      document-end
            // ==/UserScript==
            (function() {
              // code
            })();
        """.trimIndent()
        val et = YueDialogs.styledEditText(
            act,
            palette,
            hint = "",
            initialValue = sample,
            singleLine = false,
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        ).apply {
            minLines = 10
            maxLines = 16
            textSize = 12.5f
            gravity = Gravity.TOP or Gravity.START
            requestFocus()
        }
        YueDialogs.showStyledDialog(
            ctx = act,
            palette = palette,
            title = act.getString(if (existing == null) R.string.extensions_new else R.string.edit),
            iconPath = YueIcons.CODE_SCRIPT,
            body = et,
            actions = listOf(
                YueDialogs.DialogAction(act.getString(R.string.cancel), YueDialogs.ActionRole.SECONDARY),
                YueDialogs.DialogAction(act.getString(R.string.save), YueDialogs.ActionRole.PRIMARY) {
                    val raw = et.text?.toString() ?: ""
                    if (raw.isNotBlank()) saveRawScript(raw, existing?.id ?: 0L, existing?.sourceUrl ?: "")
                }
            )
        )
    }

    companion object {
        const val REQ_PICK_SCRIPT = 9321
        const val REQ_STORE_BROWSE = 9322
        const val REQ_DETAIL_OPEN = 9323
    }
}
