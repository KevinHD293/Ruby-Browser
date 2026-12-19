package vn.tp.yue.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import vn.tp.yue.R
import vn.tp.yue.core.WindowInsetsControllerCompat
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Native Yue Theme Store ("Kho Theme Yue") + Installed Theme Manager + .yth Theme Builder.
 * Fetches official Nhạc Quán & Honor Liquid Glass themes from Yue Hub Cloudflare Worker (`/themes.json`).
 */
class YueThemeStoreActivity : Activity() {

    private data class RemoteTheme(
        val id: String,
        val name: String,
        val author: String,
        val version: String,
        val category: String,
        val description: String,
        val isDark: Boolean,
        val honorLiquidGlass: Boolean,
        val bgColor: Int,
        val toolbarColor: Int,
        val accentColor: Int,
        val downloadUrl: String,
        val payloadJson: String
    )

    private val activityScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var palette: YueTheme.Palette
    private lateinit var rootCol: LinearLayout
    private lateinit var listCol: LinearLayout
    private lateinit var searchEt: EditText
    private lateinit var clearSearchBtn: ImageView

    private var remoteThemes: List<RemoteTheme> = emptyList()
    private var activeTab: Int = TAB_DISCOVER
    private var searchQuery: String = ""
    private var filterCat: String = "all"
    private var isFetching: Boolean = false
    private var isInstalling: Boolean = false
    private var fetchJob: Job? = null
    private var lastScreenWidthDp: Int = 0

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(YueLocaleHelper.wrap(newBase))
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(STATE_ACTIVE_TAB, activeTab)
        outState.putString(STATE_FILTER_CAT, filterCat)
        outState.putString(STATE_SEARCH_QUERY, searchQuery)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) {
            activeTab = savedInstanceState.getInt(STATE_ACTIVE_TAB, TAB_DISCOVER)
            filterCat = savedInstanceState.getString(STATE_FILTER_CAT, "all") ?: "all"
            searchQuery = savedInstanceState.getString(STATE_SEARCH_QUERY, "") ?: ""
        }
        palette = YueTheme.resolve(this, false)
        lastScreenWidthDp = YueTheme.screenWidthDp(this)
        YueTheme.applySystemBars(this, palette)

        rootCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val skin = YueThemeEngine.activeSkin(this@YueThemeStoreActivity)
            val wpBg = YueThemeEngine.createThemeWallpaperDrawable(
                this@YueThemeStoreActivity,
                palette,
                skin,
                veilColor = palette.bg,
                veilAlpha = if (palette.isDark) 110 else 124
            )
            if (wpBg != null) {
                background = wpBg
            } else {
                val pat = skin?.pattern.orEmpty()
                if (pat.isNotEmpty()) {
                    background = YueThemePatternDrawable(
                        this@YueThemeStoreActivity,
                        palette,
                        pat,
                        ((skin?.patternAlpha ?: 36) * 0.45f).toInt().coerceIn(8, 22)
                    )
                } else {
                    setBackgroundColor(palette.bg)
                }
            }
        }
        WindowInsetsControllerCompat.applySystemInsets(rootCol, applyTop = true, applyBottom = true)

        val importBtn = headerIconBtn(YueIcons.IMPORT, getString(R.string.theme_import_yth)) {
            openYthFilePicker()
        }
        val createBtn = headerIconBtn(YueIcons.PLUS, getString(R.string.theme_builder_title)) {
            showThemeBuilderDialog()
        }
        val reloadBtn = headerIconBtn(YueIcons.RELOAD, getString(R.string.reload)) {
            loadCatalog(forceRefresh = true)
        }

        rootCol.addView(
            YueTheme.buildPageHeader(
                ctx = this,
                palette = palette,
                title = getString(R.string.theme_store_title),
                onBack = { finish() },
                rightActions = listOf(importBtn, createBtn, reloadBtn)
            )
        )
        rootCol.addView(View(this).apply {
            setBackgroundColor(palette.divider)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1)
        })

        listCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = YueTheme.dp(this@YueThemeStoreActivity, 16f)
            setPadding(pad, YueTheme.dp(this@YueThemeStoreActivity, 12f), pad, YueTheme.dp(this@YueThemeStoreActivity, 28f))
        }

        val searchBox = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = YueTheme.rounded(palette.pillBg, 14f, this@YueThemeStoreActivity)
            setPadding(YueTheme.dp(this@YueThemeStoreActivity, 12f), 0, YueTheme.dp(this@YueThemeStoreActivity, 6f), 0)
            layoutParams = LinearLayout.LayoutParams(
                YueTheme.responsiveWidthPx(this@YueThemeStoreActivity, 1040f),
                YueTheme.dp(this@YueThemeStoreActivity, 44f)
            ).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                setMargins(
                    YueTheme.dp(this@YueThemeStoreActivity, 16f),
                    YueTheme.dp(this@YueThemeStoreActivity, 10f),
                    YueTheme.dp(this@YueThemeStoreActivity, 16f),
                    YueTheme.dp(this@YueThemeStoreActivity, 4f)
                )
            }
        }
        searchBox.addView(ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(this@YueThemeStoreActivity, YueIcons.SEARCH, palette.textSecondary, 17f))
        }, LinearLayout.LayoutParams(YueTheme.dp(this, 28f), YueTheme.dp(this, 28f)))

        searchEt = EditText(this).apply {
            hint = getString(R.string.theme_search_hint)
            setTextColor(palette.textPrimary)
            setHintTextColor(palette.textSecondary)
            textSize = 14f
            background = null
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            if (searchQuery.isNotEmpty()) {
                setText(searchQuery)
            }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    val next = s?.toString().orEmpty().trim()
                    if (next != searchQuery) {
                        searchQuery = next
                        clearSearchBtn.visibility = if (next.isEmpty()) View.GONE else View.VISIBLE
                        renderAll()
                    }
                }
            })
            setOnEditorActionListener { _, _, _ ->
                searchQuery = text?.toString().orEmpty().trim()
                clearSearchBtn.visibility = if (searchQuery.isEmpty()) View.GONE else View.VISIBLE
                renderAll()
                true
            }
        }
        clearSearchBtn = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = getString(R.string.cancel)
            setImageDrawable(YueIcons.stroke(this@YueThemeStoreActivity, YueIcons.CLOSE, palette.textSecondary, 16f))
            background = YueTheme.ripple(this@YueThemeStoreActivity, Color.TRANSPARENT, 16f, palette.isDark)
            visibility = if (searchQuery.isEmpty()) View.GONE else View.VISIBLE
            setOnClickListener { searchEt.setText("") }
        }
        searchBox.addView(searchEt, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        searchBox.addView(clearSearchBtn, LinearLayout.LayoutParams(YueTheme.dp(this, 32f), YueTheme.dp(this, 32f)))
        rootCol.addView(searchBox)
        rootCol.addView(YueTheme.createScrollView(this, listCol, maxWidthDp = 1040f),
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        setContentView(rootCol)
        loadCatalog(forceRefresh = false)
        renderAll()
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        val live = YueTheme.resolve(this, false, newConfig.uiMode)
        if (live != palette) {
            recreate()
            return
        }
        if (newConfig.screenWidthDp != lastScreenWidthDp) {
            lastScreenWidthDp = newConfig.screenWidthDp
            renderAll()
        }
    }

    override fun onResume() {
        super.onResume()
        val live = YueTheme.resolve(this, false)
        if (live != palette) {
            palette = live
            recreate()
        } else {
            renderAll()
        }
    }

    override fun onDestroy() {
        fetchJob?.cancel()
        activityScope.cancel()
        super.onDestroy()
    }

    private fun headerIconBtn(icon: String, desc: String, onClick: () -> Unit): ImageView =
        ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = desc
            setImageDrawable(YueIcons.stroke(this@YueThemeStoreActivity, icon, palette.textPrimary, 19f))
            background = YueTheme.ripple(this@YueThemeStoreActivity, Color.TRANSPARENT, 20f, palette.isDark)
            layoutParams = LinearLayout.LayoutParams(YueTheme.dp(this@YueThemeStoreActivity, 40f), YueTheme.dp(this@YueThemeStoreActivity, 40f))
            setOnClickListener { onClick() }
        }

    private fun openYthFilePicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        try {
            startActivityForResult(intent, REQ_PICK_YTH)
        } catch (_: Throwable) {
            YueToast.show(this, getString(R.string.theme_import_failed))
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_PICK_YTH && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            importYthUri(uri)
        } else if (requestCode == REQ_DETAIL && resultCode == RESULT_OK) {
            // Refresh Store UI & propagate RESULT_OK back to Settings/Browser when a theme is applied or updated from Detail.
            setResult(RESULT_OK)
            recreate()
        }
    }

    private fun importYthUri(uri: Uri) {
        activityScope.launch {
            val hintName = uri.lastPathSegment?.substringAfterLast('/') ?: "custom.yth"
            val res = withContext(Dispatchers.IO) {
                contentResolver.openInputStream(uri)?.use { stream ->
                    YueThemeEngine.installFromStream(this@YueThemeStoreActivity, stream, hintName)
                } ?: Result.failure(IllegalStateException("Cannot open stream"))
            }
            res.onSuccess { skin ->
                YueThemeEngine.setActiveThemeId(this@YueThemeStoreActivity, skin.id)
                activeTab = TAB_INSTALLED
                setResult(RESULT_OK)
                YueToast.show(this@YueThemeStoreActivity, getString(R.string.theme_applied_toast, skin.name))
                recreate()
            }.onFailure {
                YueToast.show(this@YueThemeStoreActivity, getString(R.string.theme_import_failed))
            }
        }
    }

    private fun loadCatalog(forceRefresh: Boolean) {
        fetchJob?.cancel()
        isFetching = true
        renderAll()
        fetchJob = activityScope.launch {
            val cacheFile = File(filesDir, "themes_catalog_cache.json")
            if (!forceRefresh && cacheFile.exists() && System.currentTimeMillis() - cacheFile.lastModified() < 30 * 60 * 1000L) {
                val cached = withContext(Dispatchers.IO) { parseCatalog(cacheFile.readText(Charsets.UTF_8)) }
                if (cached.isNotEmpty()) {
                    remoteThemes = cached
                    isFetching = false
                    renderAll()
                    return@launch
                }
            }
            val body = withContext(Dispatchers.IO) {
                runCatching {
                    val conn = (URL(THEMES_API_URL).openConnection() as HttpURLConnection).apply {
                        connectTimeout = 8000
                        readTimeout = 8000
                        setRequestProperty("Accept", "application/json")
                    }
                    try {
                        if (conn.responseCode in 200..299) {
                            conn.inputStream.bufferedReader(Charsets.UTF_8).readText()
                        } else null
                    } finally {
                        conn.disconnect()
                    }
                }.getOrNull()
            }
            if (!body.isNullOrEmpty()) {
                val parsed = parseCatalog(body)
                if (parsed.isNotEmpty()) {
                    remoteThemes = parsed
                    withContext(Dispatchers.IO) { runCatching { cacheFile.writeText(body, Charsets.UTF_8) } }
                }
            } else if (cacheFile.exists()) {
                remoteThemes = withContext(Dispatchers.IO) { parseCatalog(cacheFile.readText(Charsets.UTF_8)) }
            }
            isFetching = false
            renderAll()
        }
    }

    private fun parseCatalog(raw: String): List<RemoteTheme> {
        val out = ArrayList<RemoteTheme>()
        val root = runCatching { JSONObject(raw) }.getOrNull() ?: return out
        val arr = root.optJSONArray("items") ?: JSONArray()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val c = o.optJSONObject("colors") ?: JSONObject()
            val payload = o.optJSONObject("payload")?.toString(2).orEmpty()
            out.add(
                RemoteTheme(
                    id = o.optString("id"),
                    name = o.optString("name"),
                    author = o.optString("author", YueThemeEngine.OFFICIAL_AUTHOR),
                    version = o.optString("version", "1.0.0"),
                    category = o.optString("category", "nhacquan"),
                    description = o.optString("description"),
                    isDark = o.optBoolean("isDark", false),
                    honorLiquidGlass = o.optBoolean("honorLiquidGlass", false),
                    bgColor = YueThemeEngine.parseColorHex(c.optString("bg"), 0xFFF8FAFC.toInt()),
                    toolbarColor = YueThemeEngine.parseColorHex(c.optString("toolbarBg"), 0xFFFFFFFF.toInt()),
                    accentColor = YueThemeEngine.parseColorHex(c.optString("accent"), 0xFF0D9488.toInt()),
                    downloadUrl = o.optString("downloadUrl"),
                    payloadJson = payload
                )
            )
        }
        return out
    }

    private fun renderAll() {
        listCol.removeAllViews()
        val activeId = YueThemeEngine.activeThemeId(this)
        val activeSkin = YueThemeEngine.activeSkin(this)
        val installed = YueThemeEngine.listInstalled(this)
        val remoteById = remoteThemes.associateBy { it.id }
        val updateCount = installed.count { item ->
            val remote = remoteById[item.id]
            remote != null && remote.version.isNotEmpty() && remote.version != item.version
        }

        // 1. Active Theme Hero Card with live swatch preview
        val useLivePalette = activeSkin == null || activeSkin.useBaseUiColors
        val activeBg = if (useLivePalette) palette.bg else activeSkin!!.palette.bg
        val activeToolbar = if (useLivePalette) palette.toolbarBg else activeSkin!!.palette.toolbarBg
        val activeAccent = if (useLivePalette) palette.accent else activeSkin!!.palette.accent
        val statusCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = YueTheme.rounded(palette.surface, 16f, this@YueThemeStoreActivity, palette.divider, 0.8f)
            setPadding(
                YueTheme.dp(this@YueThemeStoreActivity, 14f),
                YueTheme.dp(this@YueThemeStoreActivity, 12f),
                YueTheme.dp(this@YueThemeStoreActivity, 14f),
                YueTheme.dp(this@YueThemeStoreActivity, 12f)
            )
        }
        statusCard.addView(
            buildSwatchBadge(activeBg, activeToolbar, activeAccent),
            LinearLayout.LayoutParams(YueTheme.dp(this, 48f), YueTheme.dp(this, 48f)).apply {
                marginEnd = YueTheme.dp(this@YueThemeStoreActivity, 12f)
            }
        )
        val statusInfo = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        statusInfo.addView(YueTheme.text(this, getString(R.string.theme_active_label), 11f, palette.accent, medium = true))
        val activeTitle = activeSkin?.name ?: getString(R.string.theme_default_tich_phong)
        val activeSub = if (activeSkin != null) "${activeSkin.author} • v${activeSkin.version}" else getString(R.string.theme_default_tich_phong_desc)
        statusInfo.addView(YueTheme.text(this, activeTitle, 15.5f, palette.textPrimary, medium = true).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        statusInfo.addView(YueTheme.text(this, activeSub, 12f, palette.textSecondary).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        statusCard.addView(statusInfo, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        if (activeId.isNotEmpty()) {
            val resetBtn = YueTheme.text(this, getString(R.string.theme_reset_default), 12f, palette.accent, medium = true).apply {
                background = YueTheme.ripple(this@YueThemeStoreActivity, palette.accentSoft, 12f, palette.isDark)
                setPadding(YueTheme.dp(this@YueThemeStoreActivity, 11f), YueTheme.dp(this@YueThemeStoreActivity, 7f),
                    YueTheme.dp(this@YueThemeStoreActivity, 11f), YueTheme.dp(this@YueThemeStoreActivity, 7f))
                setOnClickListener {
                    YueThemeEngine.resetToDefault(this@YueThemeStoreActivity)
                    setResult(RESULT_OK)
                    YueToast.show(this@YueThemeStoreActivity, getString(R.string.theme_applied_toast, getString(R.string.theme_default_tich_phong)))
                    recreate()
                }
            }
            statusCard.addView(resetBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginStart = YueTheme.dp(this@YueThemeStoreActivity, 8f)
            })
        }
        listCol.addView(statusCard)

        // 2. Segmented 2-Tab Bar (Khám phá | Đã cài) — prevents duplicate theme lists
        val installedLabel = if (installed.isEmpty()) {
            getString(R.string.theme_tab_installed_empty)
        } else {
            getString(R.string.theme_tab_installed, installed.size)
        }
        val tabBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = YueTheme.rounded(palette.pillBg, 14f, this@YueThemeStoreActivity, palette.divider, 0.6f)
            val pad = YueTheme.dp(this@YueThemeStoreActivity, 4f)
            setPadding(pad, pad, pad, pad)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = YueTheme.dp(this@YueThemeStoreActivity, 12f)
                bottomMargin = YueTheme.dp(this@YueThemeStoreActivity, 12f)
            }
        }
        tabBar.addView(
            buildSegmentedTab(
                label = getString(R.string.theme_tab_discover),
                selected = activeTab == TAB_DISCOVER,
                showDot = false
            ) {
                if (activeTab != TAB_DISCOVER) {
                    activeTab = TAB_DISCOVER
                    renderAll()
                }
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        tabBar.addView(
            buildSegmentedTab(
                label = installedLabel,
                selected = activeTab == TAB_INSTALLED,
                showDot = updateCount > 0
            ) {
                if (activeTab != TAB_INSTALLED) {
                    activeTab = TAB_INSTALLED
                    renderAll()
                }
            },
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        listCol.addView(tabBar)

        val cols = when {
            YueTheme.screenWidthDp(this) >= 960 -> 3
            YueTheme.isWideScreen(this) -> 2
            else -> 1
        }

        if (activeTab == TAB_DISCOVER) {
            renderDiscoverTab(activeId, updateCount, cols)
        } else {
            renderInstalledTab(activeId, installed, remoteById, cols)
        }
    }

    private fun buildSegmentedTab(label: String, selected: Boolean, showDot: Boolean, onClick: () -> Unit): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            background = if (selected) {
                YueTheme.ripple(this@YueThemeStoreActivity, palette.surface, 11f, palette.isDark)
            } else {
                YueTheme.ripple(this@YueThemeStoreActivity, Color.TRANSPARENT, 11f, palette.isDark)
            }
            setPadding(
                YueTheme.dp(this@YueThemeStoreActivity, 10f),
                YueTheme.dp(this@YueThemeStoreActivity, 9f),
                YueTheme.dp(this@YueThemeStoreActivity, 10f),
                YueTheme.dp(this@YueThemeStoreActivity, 9f)
            )
            addView(YueTheme.text(this@YueThemeStoreActivity, label, 13f, if (selected) palette.accent else palette.textSecondary, medium = selected).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            if (showDot) {
                addView(View(this@YueThemeStoreActivity).apply {
                    background = YueTheme.rounded(palette.accent, 3f, this@YueThemeStoreActivity)
                }, LinearLayout.LayoutParams(YueTheme.dp(this@YueThemeStoreActivity, 6f), YueTheme.dp(this@YueThemeStoreActivity, 6f)).apply {
                    marginStart = YueTheme.dp(this@YueThemeStoreActivity, 6f)
                })
            }
            setOnClickListener { onClick() }
        }
    }

    private fun renderDiscoverTab(activeId: String, updateCount: Int, cols: Int) {
        if (updateCount > 0) {
            val updateBanner = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = YueTheme.ripple(this@YueThemeStoreActivity, palette.accentSoft, 12f, palette.isDark)
                setPadding(
                    YueTheme.dp(this@YueThemeStoreActivity, 12f),
                    YueTheme.dp(this@YueThemeStoreActivity, 9f),
                    YueTheme.dp(this@YueThemeStoreActivity, 12f),
                    YueTheme.dp(this@YueThemeStoreActivity, 9f)
                )
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = YueTheme.dp(this@YueThemeStoreActivity, 10f)
                }
                setOnClickListener {
                    activeTab = TAB_INSTALLED
                    renderAll()
                }
            }
            updateBanner.addView(ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER
                setImageDrawable(YueIcons.stroke(this@YueThemeStoreActivity, YueIcons.DOWNLOAD, palette.accent, 16f))
            }, LinearLayout.LayoutParams(YueTheme.dp(this, 24f), YueTheme.dp(this, 24f)).apply {
                marginEnd = YueTheme.dp(this@YueThemeStoreActivity, 8f)
            })
            updateBanner.addView(YueTheme.text(this, getString(R.string.theme_updates_available, updateCount), 12.5f, palette.accent, medium = true),
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            updateBanner.addView(ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER
                setImageDrawable(YueIcons.stroke(this@YueThemeStoreActivity, YueIcons.CHEVRON_RIGHT, palette.accent, 15f))
            }, LinearLayout.LayoutParams(YueTheme.dp(this, 20f), YueTheme.dp(this, 20f)))
            listCol.addView(updateBanner)
        }

        val chipRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, YueTheme.dp(this@YueThemeStoreActivity, 10f))
        }
        val filters = listOf(
            "all" to getString(R.string.theme_filter_all),
            "nhacquan" to "Tịch Phong",
            "honor" to getString(R.string.theme_cat_frosted_glass),
            "dark" to getString(R.string.theme_dark)
        )
        for ((key, label) in filters) {
            val sel = filterCat == key
            val chip = YueTheme.text(this, label, 12f, if (sel) palette.accent else palette.textSecondary, medium = sel).apply {
                background = YueTheme.ripple(
                    this@YueThemeStoreActivity,
                    if (sel) palette.accentSoft else palette.pillBg,
                    14f,
                    palette.isDark
                )
                setPadding(
                    YueTheme.dp(this@YueThemeStoreActivity, 12f),
                    YueTheme.dp(this@YueThemeStoreActivity, 6f),
                    YueTheme.dp(this@YueThemeStoreActivity, 12f),
                    YueTheme.dp(this@YueThemeStoreActivity, 6f)
                )
                setOnClickListener {
                    filterCat = key
                    renderAll()
                }
            }
            chipRow.addView(chip, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = YueTheme.dp(this@YueThemeStoreActivity, 8f)
            })
        }
        listCol.addView(HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(chipRow)
        })

        if (isFetching && remoteThemes.isEmpty()) {
            listCol.addView(ProgressBar(this).apply {
                layoutParams = LinearLayout.LayoutParams(YueTheme.dp(this@YueThemeStoreActivity, 32f), YueTheme.dp(this@YueThemeStoreActivity, 32f)).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    topMargin = YueTheme.dp(this@YueThemeStoreActivity, 20f)
                }
            })
            return
        }

        val q = searchQuery.lowercase()
        val filtered = remoteThemes.filter { t ->
            val matchCat = when (filterCat) {
                "nhacquan" -> t.category == "nhacquan"
                "honor" -> t.honorLiquidGlass || t.category == "honor"
                "dark" -> t.isDark
                else -> true
            }
            val matchQ = q.isEmpty() || t.name.lowercase().contains(q) || t.description.lowercase().contains(q) || t.author.lowercase().contains(q)
            matchCat && matchQ
        }

        if (filtered.isEmpty()) {
            listCol.addView(YueTheme.text(this, getString(R.string.theme_store_empty), 13.5f, palette.textSecondary).apply {
                setPadding(0, YueTheme.dp(this@YueThemeStoreActivity, 16f), 0, 0)
            })
            return
        }

        addCardGrid(
            filtered.map { t -> buildRemoteCard(t, isActive = t.id == activeId, isInstalled = YueThemeEngine.isInstalled(this, t.id)) },
            cols
        )
    }

    private fun renderInstalledTab(
        activeId: String,
        installed: List<YueThemeEngine.InstalledThemeMeta>,
        remoteById: Map<String, RemoteTheme>,
        cols: Int
    ) {
        val q = searchQuery.lowercase()
        val cards = ArrayList<View>()

        val defaultTitle = getString(R.string.theme_default_tich_phong)
        val defaultDesc = getString(R.string.theme_default_tich_phong_desc)
        if (q.isEmpty() || defaultTitle.lowercase().contains(q) || defaultDesc.lowercase().contains(q)) {
            cards.add(buildDefaultThemeCard(isActive = activeId.isEmpty()))
        }

        val filteredInstalled = installed
            .filter { item ->
                q.isEmpty() || item.name.lowercase().contains(q) ||
                    item.author.lowercase().contains(q) || item.description.lowercase().contains(q)
            }
            .sortedWith(
                compareByDescending<YueThemeEngine.InstalledThemeMeta> { it.id == activeId }
                    .thenByDescending { item ->
                        val remote = remoteById[item.id]
                        remote != null && remote.version.isNotEmpty() && remote.version != item.version
                    }
                    .thenBy { it.name.lowercase() }
            )

        for (item in filteredInstalled) {
            cards.add(buildInstalledCard(item, isActive = item.id == activeId, remoteMatch = remoteById[item.id]))
        }

        if (cards.isEmpty()) {
            listCol.addView(YueTheme.text(this, getString(R.string.theme_store_empty), 13.5f, palette.textSecondary).apply {
                setPadding(0, YueTheme.dp(this@YueThemeStoreActivity, 16f), 0, 0)
            })
            return
        }

        addCardGrid(cards, cols)

        if (installed.isEmpty() && q.isEmpty()) {
            val emptyBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                background = YueTheme.rounded(palette.surface, 16f, this@YueThemeStoreActivity, palette.divider, 0.8f)
                setPadding(
                    YueTheme.dp(this@YueThemeStoreActivity, 18f),
                    YueTheme.dp(this@YueThemeStoreActivity, 18f),
                    YueTheme.dp(this@YueThemeStoreActivity, 18f),
                    YueTheme.dp(this@YueThemeStoreActivity, 18f)
                )
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = YueTheme.dp(this@YueThemeStoreActivity, 8f)
                }
            }
            emptyBox.addView(YueTheme.text(this, getString(R.string.theme_installed_empty_hint), 13f, palette.textSecondary).apply {
                gravity = Gravity.CENTER
                setPadding(0, 0, 0, YueTheme.dp(this@YueThemeStoreActivity, 12f))
            })
            emptyBox.addView(YueTheme.text(this, getString(R.string.theme_browse_discover), 13f, palette.accent, medium = true).apply {
                background = YueTheme.ripple(this@YueThemeStoreActivity, palette.accentSoft, 12f, palette.isDark)
                setPadding(
                    YueTheme.dp(this@YueThemeStoreActivity, 16f),
                    YueTheme.dp(this@YueThemeStoreActivity, 9f),
                    YueTheme.dp(this@YueThemeStoreActivity, 16f),
                    YueTheme.dp(this@YueThemeStoreActivity, 9f)
                )
                setOnClickListener {
                    activeTab = TAB_DISCOVER
                    renderAll()
                }
            })
            listCol.addView(emptyBox)
        }
    }

    private fun addCardGrid(cards: List<View>, cols: Int) {
        if (cols <= 1) {
            for (card in cards) {
                listCol.addView(card)
            }
            return
        }
        val gap = YueTheme.dp(this, 10f)
        var i = 0
        while (i < cards.size) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = gap }
            }
            val rowCount = minOf(cols, cards.size - i)
            val cardHeight = if (rowCount == 1) LinearLayout.LayoutParams.WRAP_CONTENT else LinearLayout.LayoutParams.MATCH_PARENT
            val spacerHeight = if (rowCount == 1) 1 else LinearLayout.LayoutParams.MATCH_PARENT
            for (c in 0 until cols) {
                if (i + c < cards.size) {
                    val card = cards[i + c]
                    row.addView(card, LinearLayout.LayoutParams(0, cardHeight, 1f).apply {
                        if (c > 0) marginStart = gap / 2
                        if (c < cols - 1) marginEnd = gap / 2
                    })
                } else {
                    row.addView(View(this), LinearLayout.LayoutParams(0, spacerHeight, 1f).apply {
                        if (c > 0) marginStart = gap / 2
                        if (c < cols - 1) marginEnd = gap / 2
                    })
                }
            }
            listCol.addView(row)
            i += cols
        }
    }

    private fun buildSwatchBadge(bg: Int, toolbar: Int, accent: Int): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = YueTheme.rounded(bg, 12f, this@YueThemeStoreActivity, palette.divider, 1f)
            setPadding(YueTheme.dp(this@YueThemeStoreActivity, 5f), YueTheme.dp(this@YueThemeStoreActivity, 5f),
                YueTheme.dp(this@YueThemeStoreActivity, 5f), YueTheme.dp(this@YueThemeStoreActivity, 5f))
            addView(View(this@YueThemeStoreActivity).apply {
                background = YueTheme.rounded(toolbar, 5f, this@YueThemeStoreActivity)
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, YueTheme.dp(this@YueThemeStoreActivity, 12f)))
            addView(View(this@YueThemeStoreActivity).apply {
                background = YueTheme.rounded(accent, 6f, this@YueThemeStoreActivity)
            }, LinearLayout.LayoutParams(YueTheme.dp(this@YueThemeStoreActivity, 22f), YueTheme.dp(this@YueThemeStoreActivity, 8f)).apply {
                topMargin = YueTheme.dp(this@YueThemeStoreActivity, 6f)
            })
        }
    }

    private fun buildDefaultThemeCard(isActive: Boolean): LinearLayout {
        val defBg = if (palette.isDark) 0xFF0B1114.toInt() else 0xFFF7FAF9.toInt()
        val defToolbar = if (palette.isDark) 0xFF131D22.toInt() else 0xFFFFFFFF.toInt()
        val defAccent = 0xFF0D9488.toInt()

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = YueTheme.rounded(
                palette.surface,
                16f,
                this@YueThemeStoreActivity,
                if (isActive) palette.accent else palette.divider,
                if (isActive) 1.4f else 0.8f
            )
            setPadding(
                YueTheme.dp(this@YueThemeStoreActivity, 12f),
                YueTheme.dp(this@YueThemeStoreActivity, 12f),
                YueTheme.dp(this@YueThemeStoreActivity, 12f),
                YueTheme.dp(this@YueThemeStoreActivity, 12f)
            )
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = YueTheme.dp(this@YueThemeStoreActivity, 10f)
            }
            setOnClickListener {
                if (!isActive) {
                    YueThemeEngine.resetToDefault(this@YueThemeStoreActivity)
                    setResult(RESULT_OK)
                    YueToast.show(this@YueThemeStoreActivity, getString(R.string.theme_applied_toast, getString(R.string.theme_default_tich_phong)))
                    recreate()
                }
            }
        }
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        topRow.addView(
            buildSwatchBadge(defBg, defToolbar, defAccent),
            LinearLayout.LayoutParams(YueTheme.dp(this, 48f), YueTheme.dp(this, 48f)).apply {
                marginEnd = YueTheme.dp(this@YueThemeStoreActivity, 12f)
            }
        )
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleRow.addView(YueTheme.text(this, getString(R.string.theme_default_tich_phong), 14.5f, palette.textPrimary, medium = true).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        titleRow.addView(ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(this@YueThemeStoreActivity, YueIcons.CHECK_CIRCLE, palette.accent, 14f))
        }, LinearLayout.LayoutParams(YueTheme.dp(this, 18f), YueTheme.dp(this, 18f)).apply {
            marginStart = YueTheme.dp(this@YueThemeStoreActivity, 4f)
        })
        col.addView(titleRow)
        col.addView(YueTheme.text(this, YueThemeEngine.OFFICIAL_AUTHOR, 11.5f, palette.textSecondary).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        col.addView(YueTheme.text(this, getString(R.string.theme_default_tich_phong_desc), 12f, palette.textSecondary).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, YueTheme.dp(this@YueThemeStoreActivity, 2f), 0, 0)
        })
        topRow.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        val actionBtn = YueTheme.text(
            this,
            getString(if (isActive) R.string.theme_active_badge else R.string.theme_apply),
            12.5f,
            if (isActive) palette.textSecondary else palette.accent,
            medium = true
        ).apply {
            background = YueTheme.ripple(
                this@YueThemeStoreActivity,
                if (isActive) palette.pillBg else palette.accentSoft,
                12f,
                palette.isDark
            )
            setPadding(
                YueTheme.dp(this@YueThemeStoreActivity, 12f),
                YueTheme.dp(this@YueThemeStoreActivity, 8f),
                YueTheme.dp(this@YueThemeStoreActivity, 12f),
                YueTheme.dp(this@YueThemeStoreActivity, 8f)
            )
            setOnClickListener {
                if (!isActive) {
                    YueThemeEngine.resetToDefault(this@YueThemeStoreActivity)
                    setResult(RESULT_OK)
                    YueToast.show(this@YueThemeStoreActivity, getString(R.string.theme_applied_toast, getString(R.string.theme_default_tich_phong)))
                    recreate()
                }
            }
        }
        topRow.addView(actionBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            marginStart = YueTheme.dp(this@YueThemeStoreActivity, 8f)
        })
        card.addView(topRow)
        return card
    }

    private fun buildInstalledCard(
        item: YueThemeEngine.InstalledThemeMeta,
        isActive: Boolean,
        remoteMatch: RemoteTheme?
    ): LinearLayout {
        val hasUpdate = remoteMatch != null && remoteMatch.version.isNotEmpty() && remoteMatch.version != item.version
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = YueTheme.rounded(
                palette.surface,
                16f,
                this@YueThemeStoreActivity,
                if (isActive) palette.accent else palette.divider,
                if (isActive) 1.4f else 0.8f
            )
            setPadding(
                YueTheme.dp(this@YueThemeStoreActivity, 12f),
                YueTheme.dp(this@YueThemeStoreActivity, 12f),
                YueTheme.dp(this@YueThemeStoreActivity, 12f),
                YueTheme.dp(this@YueThemeStoreActivity, 8f)
            )
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = YueTheme.dp(this@YueThemeStoreActivity, 10f)
            }
            setOnClickListener {
                if (remoteMatch != null) {
                    openRemoteDetail(remoteMatch)
                } else if (!isActive) {
                    YueThemeEngine.setActiveThemeId(this@YueThemeStoreActivity, item.id)
                    setResult(RESULT_OK)
                    YueToast.show(this@YueThemeStoreActivity, getString(R.string.theme_applied_toast, item.name))
                    recreate()
                }
            }
        }

        // Top row: swatch + title/author/version + primary action pill
        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        topRow.addView(
            buildSwatchBadge(item.bgColor, item.surfaceColor, item.accentColor),
            LinearLayout.LayoutParams(YueTheme.dp(this, 48f), YueTheme.dp(this, 48f)).apply {
                marginEnd = YueTheme.dp(this@YueThemeStoreActivity, 12f)
            }
        )

        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleRow.addView(YueTheme.text(this, item.name, 14.5f, palette.textPrimary, medium = true).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        if (item.author == YueThemeEngine.OFFICIAL_AUTHOR) {
            titleRow.addView(ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER
                setImageDrawable(YueIcons.stroke(this@YueThemeStoreActivity, YueIcons.CHECK_CIRCLE, palette.accent, 14f))
            }, LinearLayout.LayoutParams(YueTheme.dp(this, 18f), YueTheme.dp(this, 18f)).apply {
                marginStart = YueTheme.dp(this@YueThemeStoreActivity, 4f)
            })
        }
        col.addView(titleRow)
        col.addView(YueTheme.text(this, "v${item.version} • ${item.author}", 12f, palette.textSecondary).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        topRow.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        val actionLabel = when {
            hasUpdate -> getString(R.string.theme_update)
            isActive -> getString(R.string.theme_active_badge)
            else -> getString(R.string.theme_apply)
        }
        val actionBtn = YueTheme.text(
            this,
            actionLabel,
            12.5f,
            if (isActive && !hasUpdate) palette.textSecondary else palette.accent,
            medium = true
        ).apply {
            background = YueTheme.ripple(
                this@YueThemeStoreActivity,
                if (isActive && !hasUpdate) palette.pillBg else palette.accentSoft,
                12f,
                palette.isDark
            )
            setPadding(
                YueTheme.dp(this@YueThemeStoreActivity, 12f),
                YueTheme.dp(this@YueThemeStoreActivity, 8f),
                YueTheme.dp(this@YueThemeStoreActivity, 12f),
                YueTheme.dp(this@YueThemeStoreActivity, 8f)
            )
            setOnClickListener {
                if (remoteMatch != null && hasUpdate) {
                    installAndApplyRemote(remoteMatch, forceDownload = true)
                } else if (!isActive) {
                    YueThemeEngine.setActiveThemeId(this@YueThemeStoreActivity, item.id)
                    setResult(RESULT_OK)
                    YueToast.show(this@YueThemeStoreActivity, getString(R.string.theme_applied_toast, item.name))
                    recreate()
                }
            }
        }
        topRow.addView(actionBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            marginStart = YueTheme.dp(this@YueThemeStoreActivity, 8f)
        })
        card.addView(topRow)

        // Spacer so bottom utility strip aligns evenly across 2-/3-column grid rows
        card.addView(View(this), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        // Bottom hairline + utility strip (metadata tag + Export .yth + Delete confirm)
        card.addView(View(this).apply {
            setBackgroundColor(palette.divider)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply {
                topMargin = YueTheme.dp(this@YueThemeStoreActivity, 10f)
                bottomMargin = YueTheme.dp(this@YueThemeStoreActivity, 6f)
            }
        })

        val utilityRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val tagRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val tagText = when {
            remoteMatch == null -> getString(R.string.theme_custom_badge)
            item.honorLiquidGlass -> getString(R.string.theme_cat_frosted_glass)
            else -> ""
        }
        if (tagText.isNotEmpty()) {
            tagRow.addView(YueTheme.text(this, tagText, 11f, palette.textSecondary, medium = true).apply {
                background = YueTheme.rounded(palette.pillBg, 8f, this@YueThemeStoreActivity)
                setPadding(
                    YueTheme.dp(this@YueThemeStoreActivity, 8f),
                    YueTheme.dp(this@YueThemeStoreActivity, 4f),
                    YueTheme.dp(this@YueThemeStoreActivity, 8f),
                    YueTheme.dp(this@YueThemeStoreActivity, 4f)
                )
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
        }
        utilityRow.addView(tagRow, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        val exportBtn = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = getString(R.string.theme_export_yth)
            setImageDrawable(YueIcons.stroke(this@YueThemeStoreActivity, YueIcons.EXPORT, palette.textSecondary, 17f))
            background = YueTheme.ripple(this@YueThemeStoreActivity, Color.TRANSPARENT, 16f, palette.isDark)
            setOnClickListener { exportThemeToDownloads(item.id, item.name) }
        }
        utilityRow.addView(exportBtn, LinearLayout.LayoutParams(YueTheme.dp(this, 34f), YueTheme.dp(this, 34f)))

        val delBtn = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = getString(R.string.delete)
            setImageDrawable(YueIcons.stroke(this@YueThemeStoreActivity, YueIcons.TRASH, palette.danger, 17f))
            background = YueTheme.ripple(this@YueThemeStoreActivity, Color.TRANSPARENT, 16f, palette.isDark)
            setOnClickListener { confirmUninstallTheme(item) }
        }
        utilityRow.addView(delBtn, LinearLayout.LayoutParams(YueTheme.dp(this, 34f), YueTheme.dp(this, 34f)).apply {
            marginStart = YueTheme.dp(this@YueThemeStoreActivity, 4f)
        })
        card.addView(utilityRow)
        return card
    }

    private fun confirmUninstallTheme(item: YueThemeEngine.InstalledThemeMeta) {
        YueDialogs.showConfirm(
            ctx = this,
            title = getString(R.string.delete),
            message = getString(R.string.theme_delete_confirm, item.name),
            positiveText = getString(R.string.delete),
            negativeText = getString(R.string.cancel),
            iconPath = YueIcons.TRASH,
            danger = true,
            palette = palette,
            onPositive = {
                YueThemeEngine.uninstall(this@YueThemeStoreActivity, item.id)
                setResult(RESULT_OK)
                recreate()
            }
        )
    }

    private fun openRemoteDetail(t: RemoteTheme) {
        startActivityForResult(
            YueThemeDetailActivity.createIntent(
                ctx = this,
                id = t.id,
                name = t.name,
                author = t.author,
                version = t.version,
                description = t.description,
                isDark = t.isDark,
                honorLiquidGlass = t.honorLiquidGlass,
                bgColor = t.bgColor,
                toolbarColor = t.toolbarColor,
                accentColor = t.accentColor,
                downloadUrl = t.downloadUrl,
                payloadJson = t.payloadJson
            ),
            REQ_DETAIL
        )
    }

    private fun buildRemoteCard(t: RemoteTheme, isActive: Boolean, isInstalled: Boolean): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = YueTheme.rounded(
                palette.surface,
                16f,
                this@YueThemeStoreActivity,
                if (isActive) palette.accent else palette.divider,
                if (isActive) 1.4f else 0.8f
            )
            setPadding(
                YueTheme.dp(this@YueThemeStoreActivity, 12f),
                YueTheme.dp(this@YueThemeStoreActivity, 12f),
                YueTheme.dp(this@YueThemeStoreActivity, 12f),
                YueTheme.dp(this@YueThemeStoreActivity, 12f)
            )
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = YueTheme.dp(this@YueThemeStoreActivity, 10f)
            }
            setOnClickListener { openRemoteDetail(t) }
        }

        card.addView(buildSwatchBadge(t.bgColor, t.toolbarColor, t.accentColor),
            LinearLayout.LayoutParams(YueTheme.dp(this, 48f), YueTheme.dp(this, 48f)).apply {
                marginEnd = YueTheme.dp(this@YueThemeStoreActivity, 12f)
            })

        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleRow.addView(YueTheme.text(this, t.name, 14.5f, palette.textPrimary, medium = true).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        if (t.author == YueThemeEngine.OFFICIAL_AUTHOR) {
            titleRow.addView(ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER
                setImageDrawable(YueIcons.stroke(this@YueThemeStoreActivity, YueIcons.CHECK_CIRCLE, palette.accent, 14f))
            }, LinearLayout.LayoutParams(YueTheme.dp(this, 18f), YueTheme.dp(this, 18f)).apply {
                marginStart = YueTheme.dp(this@YueThemeStoreActivity, 4f)
            })
        }
        col.addView(titleRow)
        val metaRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        metaRow.addView(YueTheme.text(this, t.author, 11.5f, palette.textSecondary).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        if (isInstalled && !isActive) {
            metaRow.addView(YueTheme.text(this, " • " + getString(R.string.theme_installed_badge), 11.5f, palette.accent, medium = true).apply {
                maxLines = 1
            })
        }
        col.addView(metaRow)
        if (t.description.isNotEmpty()) {
            col.addView(YueTheme.text(this, t.description, 12f, palette.textSecondary).apply {
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, YueTheme.dp(this@YueThemeStoreActivity, 2f), 0, 0)
            })
        }
        card.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        val installedVer = if (isInstalled) YueThemeEngine.getInstalledVersion(this, t.id) else ""
        val hasUpdate = isInstalled && t.version.isNotEmpty() && installedVer != t.version
        val actionLabel = when {
            hasUpdate -> getString(R.string.theme_update)
            isActive -> getString(R.string.theme_active_badge)
            isInstalled -> getString(R.string.theme_apply)
            else -> getString(R.string.theme_install)
        }
        val btn = YueTheme.text(
            this,
            actionLabel,
            12.5f,
            if (isActive && !hasUpdate) palette.textSecondary else palette.accent,
            medium = true
        ).apply {
            background = YueTheme.ripple(
                this@YueThemeStoreActivity,
                if (isActive && !hasUpdate) palette.pillBg else palette.accentSoft,
                12f,
                palette.isDark
            )
            setPadding(
                YueTheme.dp(this@YueThemeStoreActivity, 12f),
                YueTheme.dp(this@YueThemeStoreActivity, 8f),
                YueTheme.dp(this@YueThemeStoreActivity, 12f),
                YueTheme.dp(this@YueThemeStoreActivity, 8f)
            )
            setOnClickListener {
                if (isActive && !hasUpdate) return@setOnClickListener
                installAndApplyRemote(t, forceDownload = hasUpdate)
            }
        }
        card.addView(btn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            marginStart = YueTheme.dp(this@YueThemeStoreActivity, 8f)
        })
        return card
    }

    private fun installAndApplyRemote(t: RemoteTheme, forceDownload: Boolean = false) {
        if (isInstalling) return
        if (!forceDownload && YueThemeEngine.isInstalled(this, t.id)) {
            YueThemeEngine.setActiveThemeId(this, t.id)
            setResult(RESULT_OK)
            YueToast.show(this, getString(R.string.theme_applied_toast, t.name))
            recreate()
            return
        }
        isInstalling = true
        activityScope.launch {
            val res = withContext(Dispatchers.IO) {
                var installed: Result<YueThemeEngine.ThemeSkin>? = null
                if (t.downloadUrl.startsWith("https://")) {
                    val urlWithVer = if (t.version.isNotEmpty() && !t.downloadUrl.contains("?")) {
                        "${t.downloadUrl}?v=${Uri.encode(t.version)}"
                    } else t.downloadUrl
                    installed = runCatching {
                        val conn = (URL(urlWithVer).openConnection() as HttpURLConnection).apply {
                            connectTimeout = 10000
                            readTimeout = 15000
                            useCaches = false
                            instanceFollowRedirects = true
                            setRequestProperty("User-Agent", "YueBrowser")
                            setRequestProperty("Cache-Control", "no-cache")
                        }
                        try {
                            if (conn.responseCode in 200..299) {
                                conn.inputStream.use { stream ->
                                    YueThemeEngine.installFromStream(this@YueThemeStoreActivity, stream, "${t.id}.yth")
                                }
                            } else null
                        } finally {
                            conn.disconnect()
                        }
                    }.getOrNull()
                }
                installed ?: if (t.payloadJson.isNotBlank()) {
                    YueThemeEngine.installFromJsonText(this@YueThemeStoreActivity, t.payloadJson, t.id)
                } else {
                    Result.failure(IllegalStateException("Theme download failed"))
                }
            }
            isInstalling = false
            res.onSuccess { skin ->
                YueThemeEngine.setActiveThemeId(this@YueThemeStoreActivity, skin.id)
                setResult(RESULT_OK)
                YueToast.show(this@YueThemeStoreActivity, getString(R.string.theme_applied_toast, skin.name))
                recreate()
            }.onFailure {
                YueToast.show(this@YueThemeStoreActivity, getString(R.string.theme_import_failed))
            }
        }
    }

    private fun exportThemeToDownloads(id: String, name: String) {
        val json = YueThemeEngine.exportThemeJson(this, id) ?: return
        val safeName = name.lowercase().replace(Regex("[^a-z0-9_-]"), "-").trim('-').ifEmpty { id }
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "Yue")
        runCatching {
            dir.mkdirs()
            val out = File(dir, "$safeName.yth")
            out.writeText(json, Charsets.UTF_8)
            YueToast.show(this, getString(R.string.theme_exported_toast, out.name))
        }.onFailure {
            YueToast.show(this, getString(R.string.theme_import_failed))
        }
    }

    private fun showThemeBuilderDialog() {
        var isDark = palette.isDark
        var bg = palette.bg
        var toolbar = palette.toolbarBg
        var accent = palette.accent
        var honorGlass = false

        val nameEt = EditText(this).apply {
            hint = getString(R.string.theme_builder_name_hint)
            setTextColor(palette.textPrimary)
            setHintTextColor(palette.textSecondary)
        }
        val bgEt = EditText(this).apply {
            setText(String.format("#%06X", 0xFFFFFF and bg))
            setTextColor(palette.textPrimary)
        }
        val tbEt = EditText(this).apply {
            setText(String.format("#%06X", 0xFFFFFF and toolbar))
            setTextColor(palette.textPrimary)
        }
        val acEt = EditText(this).apply {
            setText(String.format("#%06X", 0xFFFFFF and accent))
            setTextColor(palette.textPrimary)
        }

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = YueTheme.dp(this@YueThemeStoreActivity, 16f)
            setPadding(pad, YueTheme.dp(this@YueThemeStoreActivity, 8f), pad, YueTheme.dp(this@YueThemeStoreActivity, 8f))
            addView(YueTheme.text(this@YueThemeStoreActivity, getString(R.string.theme_builder_name), 12f, palette.textSecondary))
            addView(nameEt)
            addView(YueTheme.text(this@YueThemeStoreActivity, getString(R.string.theme_builder_bg), 12f, palette.textSecondary))
            addView(bgEt)
            addView(YueTheme.text(this@YueThemeStoreActivity, getString(R.string.theme_builder_toolbar), 12f, palette.textSecondary))
            addView(tbEt)
            addView(YueTheme.text(this@YueThemeStoreActivity, getString(R.string.theme_builder_accent), 12f, palette.textSecondary))
            addView(acEt)
        }

        val darkToggle = YueTheme.text(this, getString(R.string.theme_dark) + ": " + getString(if (isDark) R.string.status_on else R.string.status_off),
            13f, palette.accent, medium = true).apply {
            setPadding(0, YueTheme.dp(this@YueThemeStoreActivity, 10f), 0, YueTheme.dp(this@YueThemeStoreActivity, 6f))
            setOnClickListener {
                isDark = !isDark
                text = getString(R.string.theme_dark) + ": " + getString(if (isDark) R.string.status_on else R.string.status_off)
            }
        }
        box.addView(darkToggle)

        val glassLabel = getString(R.string.theme_cat_frosted_glass)
        val glassToggle = YueTheme.text(this, "$glassLabel: " + getString(R.string.status_off),
            13f, palette.accent, medium = true).apply {
            setPadding(0, YueTheme.dp(this@YueThemeStoreActivity, 4f), 0, YueTheme.dp(this@YueThemeStoreActivity, 6f))
            setOnClickListener {
                honorGlass = !honorGlass
                text = "$glassLabel: " + getString(if (honorGlass) R.string.status_on else R.string.status_off)
            }
        }
        box.addView(glassToggle)

        YueDialogs.showStyledDialog(
            ctx = this,
            palette = palette,
            title = getString(R.string.theme_builder_title),
            body = box,
            actions = listOf(
                YueDialogs.DialogAction(getString(R.string.cancel), YueDialogs.ActionRole.SECONDARY),
                YueDialogs.DialogAction(getString(R.string.theme_apply), YueDialogs.ActionRole.PRIMARY) {
                    val nm = nameEt.text?.toString().orEmpty().trim().ifEmpty { "My Yue Theme" }
                    bg = YueThemeEngine.parseColorHex(bgEt.text?.toString().orEmpty(), bg)
                    toolbar = YueThemeEngine.parseColorHex(tbEt.text?.toString().orEmpty(), toolbar)
                    accent = YueThemeEngine.parseColorHex(acEt.text?.toString().orEmpty(), accent)
                    val pill = YueThemeEngine.blendColor(toolbar, if (isDark) Color.WHITE else Color.BLACK, 0.08f)
                    val id = "custom-${System.currentTimeMillis()}"
                    val json = YueThemeEngine.buildThemeJson(
                        id = id,
                        name = nm,
                        author = "Yue User",
                        description = "Custom .yth theme",
                        isDark = isDark,
                        bg = bg,
                        toolbarBg = toolbar,
                        surface = toolbar,
                        pillBg = pill,
                        accent = accent,
                        honorLiquidGlass = honorGlass,
                        toolbarAlpha = if (honorGlass) 204 else 255,
                        blurRadius = if (honorGlass) 36 else 0
                    )
                    YueThemeEngine.installFromJsonText(this, json, id).onSuccess { skin ->
                        YueThemeEngine.setActiveThemeId(this, skin.id)
                        activeTab = TAB_INSTALLED
                        setResult(RESULT_OK)
                        YueToast.show(this, getString(R.string.theme_applied_toast, skin.name))
                        recreate()
                    }
                }
            )
        )
    }

    companion object {
        private const val THEMES_API_URL = "https://yue-hub-worker.tichphong.workers.dev/themes.json"
        private const val REQ_PICK_YTH = 4101
        private const val REQ_DETAIL = 4102
        private const val TAB_DISCOVER = 0
        private const val TAB_INSTALLED = 1
        private const val STATE_ACTIVE_TAB = "state_active_tab"
        private const val STATE_FILTER_CAT = "state_filter_cat"
        private const val STATE_SEARCH_QUERY = "state_search_query"
    }
}
