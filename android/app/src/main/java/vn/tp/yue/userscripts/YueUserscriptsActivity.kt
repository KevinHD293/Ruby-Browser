package vn.tp.yue.userscripts

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.LinearLayout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import vn.tp.yue.R
import vn.tp.yue.core.WindowInsetsControllerCompat
import vn.tp.yue.data.YuePrefsClient
import vn.tp.yue.nativecore.YueNative
import vn.tp.yue.ui.YueDialogs
import vn.tp.yue.ui.YueIcons
import vn.tp.yue.ui.YueLocaleHelper
import vn.tp.yue.ui.YueTheme
import vn.tp.yue.ui.YueToast

/**
 * Fullscreen Yue Extensions Management shell for standalone entry points (Menu / Page status).
 * Delegates rendering to [YueUserscriptsPage] so [vn.tp.yue.ui.YueSettingsActivity] shares the exact same UI.
 */
class YueUserscriptsActivity : Activity() {

    private val activityScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var palette: YueTheme.Palette
    private lateinit var page: YueUserscriptsPage

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(YueLocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        palette = YueTheme.resolve(this, false)
        YueTheme.applySystemBars(this, palette)

        val activeUrl = intent.getStringExtra(EXTRA_ACTIVE_URL).orEmpty()
        val activeTabId = intent.getIntExtra(EXTRA_ACTIVE_TAB_ID, -1)

        val rootCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(palette.bg)
        }
        WindowInsetsControllerCompat.applySystemInsets(rootCol, applyTop = true, applyBottom = true)

        val listCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val hPad = YueTheme.dp(this@YueUserscriptsActivity, 16f)
            setPadding(hPad, YueTheme.dp(this@YueUserscriptsActivity, 4f), hPad, YueTheme.dp(this@YueUserscriptsActivity, 24f))
        }
        page = YueUserscriptsPage(
            act = this,
            palette = palette,
            scope = activityScope,
            listCol = listCol,
            activeUrl = activeUrl,
            activeTabId = activeTabId,
            embeddedSearch = false,
            onChanged = { setResult(RESULT_OK) }
        )

        rootCol.addView(YueTheme.buildPageHeader(
            this,
            palette,
            getString(R.string.extensions_title),
            { finish() },
            page.buildHeaderActions()
        ))

        val (searchRow, _) = YueTheme.buildSearchBar(this, palette, getString(R.string.extensions_search_hint)) { q ->
            page.setSearchQuery(q)
        }
        rootCol.addView(searchRow)
        rootCol.addView(YueTheme.createScrollView(this, listCol, maxWidthDp = 680f), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(rootCol)
        page.render()
    }

    override fun onResume() {
        super.onResume()
        val live = YueTheme.resolve(this, false)
        if (live != palette) {
            recreate()
            return
        }
        YueTheme.applySystemBars(this, palette)
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        val live = YueTheme.resolve(this, false, newConfig.uiMode)
        if (live != palette) recreate()
    }

    override fun onDestroy() {
        activityScope.cancel()
        super.onDestroy()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (::page.isInitialized) page.handleActivityResult(requestCode, resultCode, data)
    }

    companion object {
        const val EXTRA_ACTIVE_URL = "ext_active_url"
        const val EXTRA_ACTIVE_TAB_ID = "ext_active_tab_id"

        fun promptInstallFromUrl(
            activity: Activity,
            scriptUrl: String,
            scope: CoroutineScope,
            palette: YueTheme.Palette = YueTheme.resolve(activity, false),
            onInstalled: (() -> Unit)? = null
        ) {
            val normalizedUrl = UserscriptAssetStore.normalizeScriptUrl(scriptUrl)
            if (!normalizedUrl.startsWith("https://") || YueNative.nativeIsLoopbackOrPrivate(normalizedUrl)) {
                YueToast.show(activity, activity.getString(R.string.extensions_invalid_script), YueToast.Kind.ERROR)
                return
            }
            YueToast.show(activity, activity.getString(R.string.loading))
            scope.launch {
                val prepared = withContext(Dispatchers.IO) {
                    val raw = UserscriptAssetStore.fetchScriptText(normalizedUrl) ?: return@withContext null
                    val meta = YueNative.parseUserscriptMeta(raw) ?: return@withContext null
                    if (!meta.hasHeader && !raw.contains("==UserScript==")) return@withContext null
                    val deps = UserscriptAssetStore.prepareAndCacheDependencies(activity, meta)
                    val existing = UserscriptAssetStore.findMatchingInstalledScript(
                        YuePrefsClient.loadUserscripts(activity),
                        meta,
                        normalizedUrl
                    )
                    Triple(raw, meta, deps) to existing
                }
                if (activity.isFinishing || activity.isDestroyed) return@launch
                if (prepared == null) {
                    YueToast.show(activity, activity.getString(R.string.extensions_invalid_script), YueToast.Kind.ERROR)
                    return@launch
                }
                val (triple, existing) = prepared
                val (raw, meta, deps) = triple
                val title = meta.name.ifBlank { Uri.parse(normalizedUrl).lastPathSegment ?: "Extension" }
                val baseBody = if (existing != null) {
                    val oldVer = existing.version.ifBlank { "1.0" }
                    val newVer = meta.version.ifBlank { "1.0" }
                    if (oldVer == newVer) {
                        activity.getString(
                            R.string.extensions_update_same_confirm,
                            title,
                            newVer,
                            meta.description.ifBlank { normalizedUrl }
                        )
                    } else {
                        activity.getString(
                            R.string.extensions_update_confirm,
                            title,
                            oldVer,
                            newVer,
                            meta.description.ifBlank { normalizedUrl }
                        )
                    }
                } else {
                    activity.getString(
                        R.string.extensions_install_body,
                        title,
                        meta.version.ifBlank { "1.0" },
                        meta.description.ifBlank { normalizedUrl }
                    )
                }
                val warns = buildList {
                    if (deps.failedRequires.isNotEmpty()) {
                        add(activity.getString(R.string.extensions_requires_warn, deps.failedRequires.size))
                    }
                    if (deps.failedResources.isNotEmpty()) {
                        add(activity.getString(R.string.extensions_resources_warn, deps.failedResources.size))
                    }
                }
                val msg = if (warns.isNotEmpty()) "$baseBody\n\n${warns.joinToString("\n")}" else baseBody

                YueDialogs.showConfirm(
                    ctx = activity,
                    title = activity.getString(R.string.extensions_install_title),
                    message = msg,
                    positiveText = activity.getString(R.string.install_now),
                    negativeText = activity.getString(R.string.cancel),
                    iconPath = YueIcons.CODE_SCRIPT,
                    palette = palette,
                    onPositive = {
                        val entry = UserscriptAssetStore.buildEntryFromParsed(
                            existingId = existing?.id ?: 0L,
                            meta = meta,
                            rawCode = raw,
                            sourceUrl = normalizedUrl,
                            metaJson = deps.metaJson,
                            enabled = true
                        )
                        scope.launch {
                            withContext(Dispatchers.IO) {
                                YuePrefsClient.saveUserscript(activity, entry)
                                YueUserscriptEngine.invalidate()
                                UserscriptAssetStore.pruneUnusedAssets(
                                    activity,
                                    YuePrefsClient.loadUserscripts(activity)
                                )
                            }
                            if (!activity.isFinishing && !activity.isDestroyed) {
                                YueToast.show(activity, activity.getString(R.string.extensions_saved, title), YueToast.Kind.SUCCESS)
                                onInstalled?.invoke()
                            }
                        }
                    }
                )
            }
        }
    }
}
