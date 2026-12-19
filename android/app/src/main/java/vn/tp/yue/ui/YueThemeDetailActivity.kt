package vn.tp.yue.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import vn.tp.yue.R
import vn.tp.yue.core.WindowInsetsControllerCompat
import java.net.HttpURLConnection
import java.net.URL

/**
 * Detail screen for a theme in Kho Theme Yue, including live color preview,
 * Honor Liquid Glass SDK compatibility status, and 1-tap Install / Apply.
 */
class YueThemeDetailActivity : Activity() {

    private val activityScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var isInstalling = false
    private lateinit var palette: YueTheme.Palette

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(YueLocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        palette = YueTheme.resolve(this, false)
        YueTheme.applySystemBars(this, palette)

        val id = intent.getStringExtra(EXTRA_ID).orEmpty()
        val name = intent.getStringExtra(EXTRA_NAME).orEmpty()
        val author = intent.getStringExtra(EXTRA_AUTHOR).orEmpty()
        val version = intent.getStringExtra(EXTRA_VERSION).orEmpty()
        val description = intent.getStringExtra(EXTRA_DESC).orEmpty()
        val isDark = intent.getBooleanExtra(EXTRA_DARK, false)
        val honorGlass = intent.getBooleanExtra(EXTRA_HONOR_GLASS, false)
        val bgColor = intent.getIntExtra(EXTRA_BG, 0xFFF8FAFC.toInt())
        val tbColor = intent.getIntExtra(EXTRA_TOOLBAR, 0xFFFFFFFF.toInt())
        val acColor = intent.getIntExtra(EXTRA_ACCENT, 0xFF0D9488.toInt())
        val downloadUrl = intent.getStringExtra(EXTRA_URL).orEmpty()
        val payloadJson = intent.getStringExtra(EXTRA_PAYLOAD).orEmpty()

        val rootCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val skin = YueThemeEngine.activeSkin(this@YueThemeDetailActivity)
            val wpBg = YueThemeEngine.createThemeWallpaperDrawable(
                this@YueThemeDetailActivity,
                palette,
                skin,
                veilColor = palette.bg,
                veilAlpha = if (palette.isDark) 110 else 124
            )
            if (wpBg != null) background = wpBg else setBackgroundColor(palette.bg)
        }
        WindowInsetsControllerCompat.applySystemInsets(rootCol, applyTop = true, applyBottom = true)

        rootCol.addView(
            YueTheme.buildPageHeader(
                ctx = this,
                palette = palette,
                title = name,
                onBack = { finish() }
            )
        )
        rootCol.addView(View(this).apply {
            setBackgroundColor(palette.divider)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1)
        })

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = YueTheme.dp(this@YueThemeDetailActivity, 16f)
            setPadding(pad, pad, pad, YueTheme.dp(this@YueThemeDetailActivity, 28f))
        }

        // Mini Browser Preview Mockup
        val preview = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = YueTheme.rounded(bgColor, 18f, this@YueThemeDetailActivity, palette.divider, 1f)
            setPadding(
                YueTheme.dp(this@YueThemeDetailActivity, 14f),
                YueTheme.dp(this@YueThemeDetailActivity, 14f),
                YueTheme.dp(this@YueThemeDetailActivity, 14f),
                YueTheme.dp(this@YueThemeDetailActivity, 14f)
            )
        }
        val barPreview = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = YueTheme.rounded(tbColor, 12f, this@YueThemeDetailActivity)
            setPadding(
                YueTheme.dp(this@YueThemeDetailActivity, 12f),
                YueTheme.dp(this@YueThemeDetailActivity, 10f),
                YueTheme.dp(this@YueThemeDetailActivity, 12f),
                YueTheme.dp(this@YueThemeDetailActivity, 10f)
            )
        }
        barPreview.addView(View(this).apply {
            background = YueTheme.rounded(acColor, 6f, this@YueThemeDetailActivity)
        }, LinearLayout.LayoutParams(YueTheme.dp(this, 12f), YueTheme.dp(this, 12f)).apply {
            marginEnd = YueTheme.dp(this@YueThemeDetailActivity, 8f)
        })
        barPreview.addView(YueTheme.text(this, "yue.browser", 13f, if (isDark) 0xFFF1F5F9.toInt() else 0xFF0F172A.toInt(), medium = true))
        preview.addView(barPreview)
        preview.addView(View(this).apply {
            background = YueTheme.rounded(acColor, 10f, this@YueThemeDetailActivity)
        }, LinearLayout.LayoutParams(YueTheme.dp(this, 96f), YueTheme.dp(this, 28f)).apply {
            topMargin = YueTheme.dp(this@YueThemeDetailActivity, 14f)
        })
        content.addView(preview)

        // Author + Official Verified Badge
        val authorRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, YueTheme.dp(this@YueThemeDetailActivity, 14f), 0, YueTheme.dp(this@YueThemeDetailActivity, 6f))
        }
        authorRow.addView(YueTheme.text(this, "$author • v$version", 13.5f, palette.textPrimary, medium = true))
        if (author == YueThemeEngine.OFFICIAL_AUTHOR) {
            authorRow.addView(ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER
                setImageDrawable(YueIcons.stroke(this@YueThemeDetailActivity, YueIcons.CHECK_CIRCLE, palette.accent, 15f))
            }, LinearLayout.LayoutParams(YueTheme.dp(this, 20f), YueTheme.dp(this, 20f)).apply {
                marginStart = YueTheme.dp(this@YueThemeDetailActivity, 6f)
            })
        }
        content.addView(authorRow)

        if (description.isNotEmpty()) {
            content.addView(YueTheme.text(this, description, 13.5f, palette.textSecondary).apply {
                setPadding(0, 0, 0, YueTheme.dp(this@YueThemeDetailActivity, 12f))
            })
        }

        if (honorGlass) {
            val cap = HonorLiquidGlassCompat.probe(this)
            val capText = if (cap.supportsHardwareBlur) {
                getString(R.string.theme_honor_sdk_ready)
            } else {
                getString(R.string.theme_honor_sdk_fallback)
            }
            val capCard = YueTheme.text(this, capText, 12.5f, palette.accent, medium = true).apply {
                background = YueTheme.rounded(palette.accentSoft, 12f, this@YueThemeDetailActivity)
                setPadding(
                    YueTheme.dp(this@YueThemeDetailActivity, 12f),
                    YueTheme.dp(this@YueThemeDetailActivity, 10f),
                    YueTheme.dp(this@YueThemeDetailActivity, 12f),
                    YueTheme.dp(this@YueThemeDetailActivity, 10f)
                )
            }
            content.addView(capCard, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = YueTheme.dp(this@YueThemeDetailActivity, 14f)
            })
        }

        val isActive = YueThemeEngine.activeThemeId(this) == id
        val btnText = when {
            isActive -> getString(R.string.theme_active_badge)
            YueThemeEngine.isInstalled(this, id) -> getString(R.string.theme_apply)
            else -> getString(R.string.theme_install_apply)
        }
        val actionBtn = YueTheme.text(this, btnText, 14.5f, Color.WHITE, medium = true).apply {
            gravity = Gravity.CENTER
            background = YueTheme.ripple(this@YueThemeDetailActivity, palette.accent, 14f, true)
            setPadding(0, YueTheme.dp(this@YueThemeDetailActivity, 13f), 0, YueTheme.dp(this@YueThemeDetailActivity, 13f))
            setOnClickListener {
                installAndApply(id, name, downloadUrl, payloadJson)
            }
        }
        content.addView(actionBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        if (YueThemeEngine.isInstalled(this, id)) {
            val updateBtn = YueTheme.text(this, getString(R.string.theme_update), 14f, palette.accent, medium = true).apply {
                gravity = Gravity.CENTER
                background = YueTheme.ripple(this@YueThemeDetailActivity, palette.accentSoft, 14f, palette.isDark)
                setPadding(0, YueTheme.dp(this@YueThemeDetailActivity, 12f), 0, YueTheme.dp(this@YueThemeDetailActivity, 12f))
                setOnClickListener {
                    installAndApply(id, name, downloadUrl, payloadJson, forceDownload = true)
                }
            }
            content.addView(updateBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = YueTheme.dp(this@YueThemeDetailActivity, 10f)
            })
        }

        rootCol.addView(YueTheme.createScrollView(this, content, maxWidthDp = 640f),
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(rootCol)
    }

    override fun onDestroy() {
        activityScope.cancel()
        super.onDestroy()
    }

    private fun installAndApply(
        id: String,
        name: String,
        downloadUrl: String,
        payloadJson: String,
        forceDownload: Boolean = false
    ) {
        if (isInstalling) return
        if (!forceDownload && YueThemeEngine.isInstalled(this, id)) {
            YueThemeEngine.setActiveThemeId(this, id)
            setResult(RESULT_OK)
            YueToast.show(this, getString(R.string.theme_applied_toast, name))
            finish()
            return
        }
        isInstalling = true
        activityScope.launch {
            val res = withContext(Dispatchers.IO) {
                var installed: Result<YueThemeEngine.ThemeSkin>? = null
                if (downloadUrl.startsWith("https://")) {
                    val ver = intent.getStringExtra(EXTRA_VERSION).orEmpty()
                    val urlWithVer = if (ver.isNotEmpty() && !downloadUrl.contains("?")) {
                        "$downloadUrl?v=${android.net.Uri.encode(ver)}"
                    } else downloadUrl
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
                                    YueThemeEngine.installFromStream(this@YueThemeDetailActivity, stream, "$id.yth")
                                }
                            } else null
                        } finally {
                            conn.disconnect()
                        }
                    }.getOrNull()
                }
                installed ?: if (payloadJson.isNotBlank()) {
                    YueThemeEngine.installFromJsonText(this@YueThemeDetailActivity, payloadJson, id)
                } else {
                    Result.failure(IllegalStateException("Theme download failed"))
                }
            }
            isInstalling = false
            res.onSuccess { skin ->
                YueThemeEngine.setActiveThemeId(this@YueThemeDetailActivity, skin.id)
                setResult(RESULT_OK)
                YueToast.show(this@YueThemeDetailActivity, getString(R.string.theme_applied_toast, skin.name))
                finish()
            }.onFailure {
                YueToast.show(this@YueThemeDetailActivity, getString(R.string.theme_import_failed))
            }
        }
    }

    companion object {
        private const val EXTRA_ID = "id"
        private const val EXTRA_NAME = "name"
        private const val EXTRA_AUTHOR = "author"
        private const val EXTRA_VERSION = "version"
        private const val EXTRA_DESC = "desc"
        private const val EXTRA_DARK = "dark"
        private const val EXTRA_HONOR_GLASS = "honor_glass"
        private const val EXTRA_BG = "bg"
        private const val EXTRA_TOOLBAR = "toolbar"
        private const val EXTRA_ACCENT = "accent"
        private const val EXTRA_URL = "url"
        private const val EXTRA_PAYLOAD = "payload"

        fun createIntent(
            ctx: Context,
            id: String,
            name: String,
            author: String,
            version: String,
            description: String,
            isDark: Boolean,
            honorLiquidGlass: Boolean,
            bgColor: Int,
            toolbarColor: Int,
            accentColor: Int,
            downloadUrl: String,
            payloadJson: String
        ): Intent = Intent(ctx, YueThemeDetailActivity::class.java).apply {
            putExtra(EXTRA_ID, id)
            putExtra(EXTRA_NAME, name)
            putExtra(EXTRA_AUTHOR, author)
            putExtra(EXTRA_VERSION, version)
            putExtra(EXTRA_DESC, description)
            putExtra(EXTRA_DARK, isDark)
            putExtra(EXTRA_HONOR_GLASS, honorLiquidGlass)
            putExtra(EXTRA_BG, bgColor)
            putExtra(EXTRA_TOOLBAR, toolbarColor)
            putExtra(EXTRA_ACCENT, accentColor)
            putExtra(EXTRA_URL, downloadUrl)
            putExtra(EXTRA_PAYLOAD, payloadJson)
        }
    }
}
