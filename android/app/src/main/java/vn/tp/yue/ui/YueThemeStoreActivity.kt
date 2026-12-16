package vn.tp.yue.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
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

    private var remoteThemes: List<RemoteTheme> = emptyList()
    private var searchQuery: String = ""
    private var filterCat: String = "all"
    private var isFetching: Boolean = false
    private var fetchJob: Job? = null

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(YueLocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        palette = YueTheme.resolve(this, false)
        YueTheme.applySystemBars(this, palette)

        rootCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(palette.bg)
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
            setPadding(YueTheme.dp(this@YueThemeStoreActivity, 12f), 0, YueTheme.dp(this@YueThemeStoreActivity, 8f), 0)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                YueTheme.dp(this@YueThemeStoreActivity, 44f)
            ).apply {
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
            setOnEditorActionListener { _, _, _ ->
                searchQuery = text?.toString().orEmpty().trim()
                renderAll()
                true
            }
        }
        searchBox.addView(searchEt, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        rootCol.addView(searchBox)
        rootCol.addView(YueTheme.createScrollView(this, listCol, maxWidthDp = 680f),
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        setContentView(rootCol)
        loadCatalog(forceRefresh = false)
        renderAll()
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
            if (!forceRefresh && cacheFile.exists() && System.currentTimeMillis() - cacheFile.lastModified() < 6 * 3600 * 1000L) {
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

        // 1. Active Theme Status Card (Tịch Phong default vs Custom .yth)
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
        val statusInfo = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        statusInfo.addView(YueTheme.text(this, getString(R.string.theme_active_label), 11.5f, palette.accent, medium = true))
        val activeTitle = activeSkin?.name ?: getString(R.string.theme_default_tich_phong)
        val activeSub = if (activeSkin != null) "${activeSkin.author} • v${activeSkin.version}" else getString(R.string.theme_default_tich_phong_desc)
        statusInfo.addView(YueTheme.text(this, activeTitle, 15.5f, palette.textPrimary, medium = true))
        statusInfo.addView(YueTheme.text(this, activeSub, 12.5f, palette.textSecondary))
        statusCard.addView(statusInfo, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        if (activeId.isNotEmpty()) {
            val resetBtn = YueTheme.text(this, getString(R.string.theme_reset_default), 12.5f, palette.accent, medium = true).apply {
                background = YueTheme.ripple(this@YueThemeStoreActivity, palette.accentSoft, 12f, palette.isDark)
                setPadding(YueTheme.dp(this@YueThemeStoreActivity, 12f), YueTheme.dp(this@YueThemeStoreActivity, 8f),
                    YueTheme.dp(this@YueThemeStoreActivity, 12f), YueTheme.dp(this@YueThemeStoreActivity, 8f))
                setOnClickListener {
                    YueThemeEngine.resetToDefault(this@YueThemeStoreActivity)
                    setResult(RESULT_OK)
                    YueToast.show(this@YueThemeStoreActivity, getString(R.string.theme_applied_toast, getString(R.string.theme_default_tich_phong)))
                    recreate()
                }
            }
            statusCard.addView(resetBtn)
        }
        listCol.addView(statusCard)

        // 2. Installed Themes Section
        val installed = YueThemeEngine.listInstalled(this)
        if (installed.isNotEmpty()) {
            listCol.addView(sectionTitle(getString(R.string.theme_installed_section)))
            for (item in installed) {
                listCol.addView(buildInstalledRow(item, isActive = item.id == activeId))
            }
        }

        // 3. Filter Chips
        listCol.addView(sectionTitle(getString(R.string.theme_store_catalog)))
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
        listCol.addView(chipRow)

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

        for (t in filtered) {
            listCol.addView(buildRemoteCard(t, isActive = t.id == activeId, isInstalled = YueThemeEngine.isInstalled(this, t.id)))
        }
    }

    private fun sectionTitle(title: String): View =
        YueTheme.text(this, title, 12.5f, palette.accent, medium = true).apply {
            setPadding(
                YueTheme.dp(this@YueThemeStoreActivity, 2f),
                YueTheme.dp(this@YueThemeStoreActivity, 16f),
                0,
                YueTheme.dp(this@YueThemeStoreActivity, 8f)
            )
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

    private fun buildInstalledRow(item: YueThemeEngine.InstalledThemeMeta, isActive: Boolean): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = YueTheme.rounded(
                palette.surface,
                14f,
                this@YueThemeStoreActivity,
                if (isActive) palette.accent else palette.divider,
                if (isActive) 1.4f else 0.8f
            )
            setPadding(
                YueTheme.dp(this@YueThemeStoreActivity, 12f),
                YueTheme.dp(this@YueThemeStoreActivity, 10f),
                YueTheme.dp(this@YueThemeStoreActivity, 10f),
                YueTheme.dp(this@YueThemeStoreActivity, 10f)
            )
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = YueTheme.dp(this@YueThemeStoreActivity, 8f)
            }
            setOnClickListener {
                YueThemeEngine.setActiveThemeId(this@YueThemeStoreActivity, item.id)
                setResult(RESULT_OK)
                YueToast.show(this@YueThemeStoreActivity, getString(R.string.theme_applied_toast, item.name))
                recreate()
            }
        }
        card.addView(buildSwatchBadge(item.bgColor, item.surfaceColor, item.accentColor),
            LinearLayout.LayoutParams(YueTheme.dp(this, 44f), YueTheme.dp(this, 44f)).apply {
                marginEnd = YueTheme.dp(this@YueThemeStoreActivity, 12f)
            })

        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(YueTheme.text(this, item.name, 14.5f, palette.textPrimary, medium = true).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        col.addView(YueTheme.text(this, "${item.author} • v${item.version}", 12f, palette.textSecondary).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        card.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        val exportBtn = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = getString(R.string.theme_export_yth)
            setImageDrawable(YueIcons.stroke(this@YueThemeStoreActivity, YueIcons.EXPORT, palette.textSecondary, 17f))
            background = YueTheme.ripple(this@YueThemeStoreActivity, Color.TRANSPARENT, 16f, palette.isDark)
            setOnClickListener { exportThemeToDownloads(item.id, item.name) }
        }
        card.addView(exportBtn, LinearLayout.LayoutParams(YueTheme.dp(this, 36f), YueTheme.dp(this, 36f)))

        val delBtn = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = getString(R.string.delete)
            setImageDrawable(YueIcons.stroke(this@YueThemeStoreActivity, YueIcons.TRASH, palette.danger, 17f))
            background = YueTheme.ripple(this@YueThemeStoreActivity, Color.TRANSPARENT, 16f, palette.isDark)
            setOnClickListener {
                YueThemeEngine.uninstall(this@YueThemeStoreActivity, item.id)
                setResult(RESULT_OK)
                recreate()
            }
        }
        card.addView(delBtn, LinearLayout.LayoutParams(YueTheme.dp(this, 36f), YueTheme.dp(this, 36f)))
        return card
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
            setOnClickListener {
                startActivityForResult(
                    YueThemeDetailActivity.createIntent(
                        ctx = this@YueThemeStoreActivity,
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
        col.addView(YueTheme.text(this, t.author, 11.5f, palette.textSecondary).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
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
                installAndApplyRemote(t, forceDownload = hasUpdate)
            }
        }
        card.addView(btn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            marginStart = YueTheme.dp(this@YueThemeStoreActivity, 8f)
        })
        return card
    }

    private fun installAndApplyRemote(t: RemoteTheme, forceDownload: Boolean = false) {
        if (!forceDownload && YueThemeEngine.isInstalled(this, t.id)) {
            YueThemeEngine.setActiveThemeId(this, t.id)
            setResult(RESULT_OK)
            YueToast.show(this, getString(R.string.theme_applied_toast, t.name))
            recreate()
            return
        }
        activityScope.launch {
            val res = withContext(Dispatchers.IO) {
                var installed: Result<YueThemeEngine.ThemeSkin>? = null
                if (t.downloadUrl.startsWith("https://")) {
                    installed = runCatching {
                        val conn = (URL(t.downloadUrl).openConnection() as HttpURLConnection).apply {
                            connectTimeout = 10000
                            readTimeout = 15000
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
                installed ?: YueThemeEngine.installFromJsonText(this@YueThemeStoreActivity, t.payloadJson, t.id)
            }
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
    }
}
