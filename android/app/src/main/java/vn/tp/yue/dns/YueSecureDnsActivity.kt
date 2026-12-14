package vn.tp.yue.dns

import vn.tp.yue.ui.YueToast

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import vn.tp.yue.R
import vn.tp.yue.core.WindowInsetsControllerCompat
import vn.tp.yue.data.YuePrefsClient
import vn.tp.yue.nativecore.YueNative
import vn.tp.yue.ui.YueDialogs
import vn.tp.yue.ui.YueIcons
import vn.tp.yue.ui.YueIllustrations
import vn.tp.yue.ui.YueLocaleHelper
import vn.tp.yue.ui.YueTheme

/**
 * Secure DNS (DoH/DoT IPv4+IPv6) Settings Activity.
 */
class YueSecureDnsActivity : Activity() {

    private lateinit var palette: YueTheme.Palette
    private lateinit var enableSwitch: Switch
    private lateinit var customUrlEt: EditText
    private lateinit var privateDnsBanner: LinearLayout
    private lateinit var privateDnsTitleTv: android.widget.TextView
    private var syncingSwitch: Boolean = false

    private val providers = listOf(
        "auto" to "Cloudflare (1.1.1.1)",
        "google" to "Google (8.8.8.8)",
        "adguard" to "AdGuard DNS",
        "quad9" to "Quad9 (9.9.9.9)",
        "opendns" to "OpenDNS",
        "cleanbrowsing" to "CleanBrowsing",
        "custom" to "Custom"
    )

    /** Latest speed test per provider key: ms, or -1 when it did not answer. */
    private val latency = HashMap<String, Long>()
    private var rebuildProvidersRef: (() -> Unit)? = null

    private fun isValidCustomDohUrl(raw: String): Boolean {
        val u = raw.trim()
        if (u.startsWith("tls://")) {
            val host = u.removePrefix("tls://").substringBefore('/').substringBefore('?')
            return host.isNotBlank() && !YueNative.nativeIsLoopbackOrPrivate("https://$host/")
        }
        if (!u.startsWith("https://") || YueNative.nativeIsLoopbackOrPrivate(u)) return false
        return try {
            val parsed = java.net.URI(u)
            !parsed.host.isNullOrBlank()
        } catch (_: Exception) {
            false
        }
    }

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(YueLocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        palette = YueTheme.resolve(this, false)
        YueTheme.applySystemBars(this, palette)

        val canvasBg = YueTheme.settingsCanvas(palette)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(canvasBg)
        }
        WindowInsetsControllerCompat.applySystemInsets(root, applyTop = true, applyBottom = true)

        root.addView(YueTheme.buildPageHeader(this, palette, getString(R.string.secure_dns), { finish() }))

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val hPad = YueTheme.dp(this@YueSecureDnsActivity, 16f)
            setPadding(hPad, YueTheme.dp(this@YueSecureDnsActivity, 4f), hPad, YueTheme.dp(this@YueSecureDnsActivity, 24f))
        }

        val bannerCard = LinearLayout(this).apply {
            background = YueTheme.rounded(YueTheme.settingsCard(palette), 20f, this@YueSecureDnsActivity)
            clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = YueTheme.dp(this@YueSecureDnsActivity, 10f)
            }
            addView(View(this@YueSecureDnsActivity).apply {
                background = YueIllustrations.heroIllustration(this@YueSecureDnsActivity, YueIllustrations.HeroType.DNS, palette)
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, YueTheme.dp(this@YueSecureDnsActivity, 104f)))
        }
        body.addView(bannerCard)

        val toggleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = YueTheme.rounded(YueTheme.settingsCard(palette), 20f, this@YueSecureDnsActivity)
            clipToOutline = true
            setPadding(YueTheme.dp(this@YueSecureDnsActivity, 16f), YueTheme.dp(this@YueSecureDnsActivity, 13f),
                YueTheme.dp(this@YueSecureDnsActivity, 14f), YueTheme.dp(this@YueSecureDnsActivity, 13f))
        }
        val infoCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(YueTheme.text(this@YueSecureDnsActivity, getString(R.string.secure_dns), 15f, palette.textPrimary, medium = true))
            addView(YueTheme.text(this@YueSecureDnsActivity, getString(R.string.dns_foreground_note), 12f, palette.textSecondary))
        }
        toggleRow.addView(infoCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        enableSwitch = Switch(this).apply {
            isChecked = YuePrefsClient.getBool(this@YueSecureDnsActivity, YuePrefsClient.KEY_DNS_ENABLED, false)
            YueTheme.tintSwitch(this, palette)
            setOnCheckedChangeListener { _, checked -> onToggleDns(checked) }
        }
        toggleRow.addView(enableSwitch)
        toggleRow.setOnClickListener { enableSwitch.toggle() }
        body.addView(toggleRow)

        statusTv = YueTheme.text(this, "", 12.5f, palette.textSecondary).apply {
            setPadding(YueTheme.dp(this@YueSecureDnsActivity, 6f), YueTheme.dp(this@YueSecureDnsActivity, 10f), 0, 0)
        }
        body.addView(statusTv)

        privateDnsBanner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = YueTheme.rounded(YueTheme.withAlpha(palette.danger, if (palette.isDark) 34 else 20), 14f, this@YueSecureDnsActivity, YueTheme.withAlpha(palette.danger, 120), 1f)
            setPadding(YueTheme.dp(this@YueSecureDnsActivity, 14f), YueTheme.dp(this@YueSecureDnsActivity, 12f),
                YueTheme.dp(this@YueSecureDnsActivity, 14f), YueTheme.dp(this@YueSecureDnsActivity, 12f))
            visibility = View.GONE
        }
        privateDnsTitleTv = YueTheme.text(this, "", 13f, palette.danger, medium = true)
        privateDnsBanner.addView(privateDnsTitleTv)
        privateDnsBanner.addView(YueTheme.text(this, getString(R.string.dns_private_conflict_desc), 12f, palette.textSecondary).apply {
            setPadding(0, YueTheme.dp(this@YueSecureDnsActivity, 4f), 0, YueTheme.dp(this@YueSecureDnsActivity, 10f))
        })
        privateDnsBanner.addView(YueTheme.text(this, getString(R.string.dns_open_system_settings), 12.5f, palette.danger, medium = true).apply {
            gravity = Gravity.CENTER
            background = YueTheme.ripple(this@YueSecureDnsActivity, YueTheme.withAlpha(palette.danger, if (palette.isDark) 52 else 28), 10f, palette.isDark)
            setPadding(0, YueTheme.dp(this@YueSecureDnsActivity, 8f), 0, YueTheme.dp(this@YueSecureDnsActivity, 8f))
            setOnClickListener { openSystemPrivateDnsSettings() }
        })
        body.addView(privateDnsBanner, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = YueTheme.dp(this@YueSecureDnsActivity, 10f)
        })
        val testBtn = YueTheme.text(this, getString(R.string.dns_test), 13.5f, palette.accent, medium = true).apply {
            gravity = Gravity.CENTER
            background = YueTheme.ripple(this@YueSecureDnsActivity, palette.accentSoft, 14f, palette.isDark)
            setPadding(0, YueTheme.dp(this@YueSecureDnsActivity, 10f), 0, YueTheme.dp(this@YueSecureDnsActivity, 10f))
            setOnClickListener { runProviderTest() }
        }
        body.addView(testBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = YueTheme.dp(this@YueSecureDnsActivity, 10f)
        })

        var curProvider = YuePrefsClient.getString(this, YuePrefsClient.KEY_DNS_PROVIDER, "auto")
        val providersCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = YueTheme.rounded(YueTheme.settingsCard(palette), 20f, this@YueSecureDnsActivity)
            clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = YueTheme.dp(this@YueSecureDnsActivity, 12f)
                bottomMargin = YueTheme.dp(this@YueSecureDnsActivity, 12f)
            }
        }
        lateinit var rebuildProviders: () -> Unit
        rebuildProviders = {
            providersCard.removeAllViews()
            providers.forEachIndexed { idx, (key, label) ->
                if (idx > 0) {
                    providersCard.addView(View(this).apply {
                        setBackgroundColor(palette.divider)
                        alpha = 0.5f
                        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply {
                            marginStart = YueTheme.dp(this@YueSecureDnsActivity, 16f)
                            marginEnd = YueTheme.dp(this@YueSecureDnsActivity, 16f)
                        }
                    })
                }
                val selected = key == curProvider
                val displayLabel = if (key == "custom") getString(R.string.dns_custom_url) else label
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = YueTheme.ripple(this@YueSecureDnsActivity, android.graphics.Color.TRANSPARENT, 0f, palette.isDark)
                    setPadding(
                        YueTheme.dp(this@YueSecureDnsActivity, 16f),
                        YueTheme.dp(this@YueSecureDnsActivity, 13f),
                        YueTheme.dp(this@YueSecureDnsActivity, 16f),
                        YueTheme.dp(this@YueSecureDnsActivity, 13f)
                    )
                    addView(
                        YueTheme.text(
                            this@YueSecureDnsActivity,
                            displayLabel,
                            14.5f,
                            if (selected) palette.accent else palette.textPrimary,
                            medium = selected
                        ),
                        LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    )
                    latency[key]?.let { ms ->
                        addView(YueTheme.text(
                            this@YueSecureDnsActivity,
                            if (ms >= 0) getString(R.string.dns_latency_ms, ms) else getString(R.string.dns_latency_fail),
                            12.5f,
                            when {
                                ms < 0 -> palette.danger
                                ms <= 80 -> palette.accent
                                else -> palette.textSecondary
                            }
                        ).apply { setPadding(0, 0, YueTheme.dp(this@YueSecureDnsActivity, 8f), 0) })
                    }
                    if (selected) {
                        addView(YueIcons.iconView(this@YueSecureDnsActivity, YueIcons.CHECK, palette.accent, 19f, 24f))
                    }
                    setOnClickListener {
                        curProvider = key
                        YuePrefsClient.putString(this@YueSecureDnsActivity, YuePrefsClient.KEY_DNS_PROVIDER, key)
                        customUrlEt.visibility = if (key == "custom") View.VISIBLE else View.GONE
                        if (key == "custom") {
                            val curCustom = customUrlEt.text?.toString()?.trim().orEmpty()
                            if (isValidCustomDohUrl(curCustom)) {
                                YuePrefsClient.putString(this@YueSecureDnsActivity, YuePrefsClient.KEY_DNS_CUSTOM_URL, curCustom)
                            }
                        }
                        rebuildProviders()
                        if (enableSwitch.isChecked) YueDnsVpnService.ensureStartedIfForeground(this@YueSecureDnsActivity)
                    }
                }
                providersCard.addView(row)
            }
        }
        rebuildProviders()
        rebuildProvidersRef = rebuildProviders
        body.addView(providersCard)

        customUrlEt = YueDialogs.styledEditText(
            ctx = this,
            palette = palette,
            hint = getString(R.string.dns_custom_hint),
            initialValue = YuePrefsClient.getString(this@YueSecureDnsActivity, YuePrefsClient.KEY_DNS_CUSTOM_URL, "https://doh.familyshield.opendns.com/dns-query"),
            singleLine = true,
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        ).apply {
            background = YueTheme.rounded(YueTheme.settingsCard(palette), 14f, this@YueSecureDnsActivity, palette.divider, 1f)
            visibility = if (curProvider == "custom") View.VISIBLE else View.GONE
        }
        body.addView(customUrlEt)

        val saveBtn = YueTheme.text(this, getString(R.string.save), 14f, palette.accent, medium = true).apply {
            gravity = Gravity.CENTER
            background = YueTheme.ripple(this@YueSecureDnsActivity, palette.accentSoft, 14f, palette.isDark)
            setPadding(0, YueTheme.dp(this@YueSecureDnsActivity, 12f), 0, YueTheme.dp(this@YueSecureDnsActivity, 12f))
            setOnClickListener {
                val chosen = YuePrefsClient.getString(this@YueSecureDnsActivity, YuePrefsClient.KEY_DNS_PROVIDER, "auto")
                val u = customUrlEt.text?.toString()?.trim().orEmpty()
                if (chosen == "custom" && !isValidCustomDohUrl(u)) {
                    YueToast.show(this@YueSecureDnsActivity, getString(R.string.dns_test_fail), YueToast.Kind.ERROR)
                    return@setOnClickListener
                }
                if (u.isNotEmpty()) {
                    YuePrefsClient.putString(this@YueSecureDnsActivity, YuePrefsClient.KEY_DNS_CUSTOM_URL, u)
                }
                if (enableSwitch.isChecked) YueDnsVpnService.ensureStartedIfForeground(this@YueSecureDnsActivity)
                YueToast.show(this@YueSecureDnsActivity, getString(R.string.save))
            }
        }
        body.addView(saveBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = YueTheme.dp(this@YueSecureDnsActivity, 12f)
        })

        body.addView(buildOptionsCard(), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = YueTheme.dp(this@YueSecureDnsActivity, 14f)
        })

        root.addView(YueTheme.createScrollView(this, body, maxWidthDp = 680f), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
    }

    private fun buildOptionsCard(): LinearLayout {
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = YueTheme.rounded(YueTheme.settingsCard(palette), 20f, this@YueSecureDnsActivity)
            clipToOutline = true
        }
        fun divider() = View(this).apply {
            setBackgroundColor(palette.divider)
            alpha = 0.5f
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply {
                marginStart = YueTheme.dp(this@YueSecureDnsActivity, 16f)
                marginEnd = YueTheme.dp(this@YueSecureDnsActivity, 16f)
            }
        }
        fun row(title: String, desc: String, trailing: View?, onClick: () -> Unit): LinearLayout = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = YueTheme.ripple(this@YueSecureDnsActivity, android.graphics.Color.TRANSPARENT, 0f, palette.isDark)
            setPadding(YueTheme.dp(this@YueSecureDnsActivity, 16f), YueTheme.dp(this@YueSecureDnsActivity, 13f),
                YueTheme.dp(this@YueSecureDnsActivity, 14f), YueTheme.dp(this@YueSecureDnsActivity, 13f))
            addView(LinearLayout(this@YueSecureDnsActivity).apply {
                orientation = LinearLayout.VERTICAL
                addView(YueTheme.text(this@YueSecureDnsActivity, title, 14.5f, palette.textPrimary, medium = true))
                addView(YueTheme.text(this@YueSecureDnsActivity, desc, 12f, palette.textSecondary).apply {
                    setPadding(0, YueTheme.dp(this@YueSecureDnsActivity, 2f), 0, 0)
                })
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            if (trailing != null) addView(trailing)
            setOnClickListener { onClick() }
        }
        fun optionSwitch(key: String, def: Boolean): Switch = Switch(this).apply {
            isChecked = YuePrefsClient.getBool(this@YueSecureDnsActivity, key, def)
            YueTheme.tintSwitch(this, palette)
            setOnCheckedChangeListener { _, checked ->
                YuePrefsClient.putBool(this@YueSecureDnsActivity, key, checked)
                YueDnsVpnService.applyNativeOptions(this@YueSecureDnsActivity)
                // The backup resolver is picked when the tunnel starts.
                if (key == YuePrefsClient.KEY_DNS_FALLBACK && enableSwitch.isChecked) {
                    YueDnsVpnService.ensureStartedIfForeground(this@YueSecureDnsActivity)
                }
            }
        }
        val fbSwitch = optionSwitch(YuePrefsClient.KEY_DNS_FALLBACK, true)
        card.addView(row(getString(R.string.dns_fallback_title), getString(R.string.dns_fallback_desc), fbSwitch) { fbSwitch.toggle() })
        card.addView(divider())
        val logSwitch = optionSwitch(YuePrefsClient.KEY_DNS_QUERY_LOG, false)
        card.addView(row(getString(R.string.dns_log_title), getString(R.string.dns_log_desc), logSwitch) { logSwitch.toggle() })
        card.addView(divider())
        card.addView(row(getString(R.string.dns_log_view), getString(R.string.dns_log_view_desc),
            YueIcons.iconView(this, YueIcons.CHEVRON_RIGHT, palette.textSecondary, 18f, 24f)) { showQueryLog() })
        return card
    }

    private fun showQueryLog() {
        val raw = runCatching { YueNative.nativeDnsQueryLog() }.getOrDefault("")
        val lines = raw.lineSequence().filter { it.isNotBlank() }.toList()
        val fmt = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.getDefault())
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        if (lines.isEmpty()) {
            val enabled = YuePrefsClient.getBool(this, YuePrefsClient.KEY_DNS_QUERY_LOG, false)
            col.addView(YueTheme.text(this, getString(if (enabled) R.string.dns_log_empty else R.string.dns_log_off), 13f, palette.textSecondary).apply {
                setPadding(0, YueTheme.dp(this@YueSecureDnsActivity, 6f), 0, YueTheme.dp(this@YueSecureDnsActivity, 6f))
            })
        }
        for (line in lines) {
            val p = line.split('\t')
            if (p.size < 5) continue
            val status = p[3]
            val (label, color) = when (status) {
                "blocked" -> getString(R.string.dns_log_blocked) to palette.danger
                "nx" -> getString(R.string.dns_log_nx) to palette.textSecondary
                "err" -> getString(R.string.dns_log_err) to palette.danger
                else -> "${p[4]} ms" to palette.accent
            }
            col.addView(LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, YueTheme.dp(this@YueSecureDnsActivity, 5f), 0, YueTheme.dp(this@YueSecureDnsActivity, 5f))
                addView(LinearLayout(this@YueSecureDnsActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(YueTheme.text(this@YueSecureDnsActivity, p[1].ifEmpty { "?" }, 13f, palette.textPrimary).apply {
                        maxLines = 1
                        ellipsize = android.text.TextUtils.TruncateAt.MIDDLE
                    })
                    val t = p[0].toLongOrNull()?.let { fmt.format(java.util.Date(it)) } ?: ""
                    addView(YueTheme.text(this@YueSecureDnsActivity, "$t · ${p[2]}", 11f, palette.textSecondary))
                }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                addView(YueTheme.text(this@YueSecureDnsActivity, label, 12f, color, medium = status != "ok"))
            })
        }
        val scroll = android.widget.ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            addView(col)
        }
        val maxH = (resources.displayMetrics.heightPixels * 0.55f).toInt()
        val frame = object : android.widget.FrameLayout(this) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(maxH, MeasureSpec.AT_MOST))
            }
        }.apply { addView(scroll) }
        YueDialogs.showStyledDialog(
            ctx = this,
            palette = palette,
            title = getString(R.string.dns_log_title),
            subtitle = getString(R.string.dns_log_count, lines.size),
            iconPath = YueIcons.DNS,
            asBottomSheet = true,
            body = frame,
            actions = listOf(
                YueDialogs.DialogAction(getString(R.string.dns_log_clear)) { runCatching { YueNative.nativeDnsClearLog() } },
                YueDialogs.DialogAction(getString(R.string.done), YueDialogs.ActionRole.PRIMARY)
            )
        )
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        val live = YueTheme.resolve(this, false, newConfig.uiMode)
        if (live != palette) recreate()
    }

    private fun onToggleDns(enabled: Boolean) {
        if (syncingSwitch) return
        if (!enabled) {
            YuePrefsClient.putBool(this, YuePrefsClient.KEY_DNS_ENABLED, false)
            YueDnsVpnService.stopCleanly(this)
            refreshStatusSoon()
            return
        }
        val provider = YuePrefsClient.getString(this, YuePrefsClient.KEY_DNS_PROVIDER, "auto")
        if (provider == "custom") {
            val u = customUrlEt.text?.toString()?.trim().orEmpty()
            if (!isValidCustomDohUrl(u)) {
                syncingSwitch = true
                enableSwitch.isChecked = false
                syncingSwitch = false
                YueToast.show(this, getString(R.string.dns_test_fail), YueToast.Kind.ERROR)
                return
            }
            YuePrefsClient.putString(this, YuePrefsClient.KEY_DNS_CUSTOM_URL, u)
        }
        val strictHost = YueDnsVpnService.getStrictPrivateDnsHost(this)
        if (strictHost != null) {
            YueDialogs.showConfirm(
                ctx = this,
                title = getString(R.string.dns_private_conflict_title, strictHost),
                message = getString(R.string.dns_private_conflict_desc),
                positiveText = getString(R.string.dns_open_system_settings),
                negativeText = getString(R.string.dns_enable_anyway),
                iconPath = YueIcons.DNS,
                palette = palette,
                onPositive = {
                    enableSwitch.isChecked = false
                    openSystemPrivateDnsSettings()
                },
                onNegative = {
                    proceedEnableDnsVpn()
                },
                onCancel = {
                    enableSwitch.isChecked = false
                }
            )
            return
        }
        proceedEnableDnsVpn()
    }

    private fun proceedEnableDnsVpn() {
        val consent = try { VpnService.prepare(this) } catch (_: RuntimeException) { null }
        if (consent != null) {
            startActivityForResult(consent, REQ_VPN_CONSENT)
        } else {
            YuePrefsClient.putBool(this, YuePrefsClient.KEY_DNS_ENABLED, true)
            YueDnsVpnService.ensureStartedIfForeground(this)
            refreshStatusSoon()
        }
    }

    private fun openSystemPrivateDnsSettings() {
        for (action in listOf("android.settings.PRIVATE_DNS_SETTINGS", Settings.ACTION_WIRELESS_SETTINGS, Settings.ACTION_SETTINGS)) {
            try {
                startActivity(Intent(action))
                return
            } catch (_: Exception) {
            }
        }
    }

    private lateinit var statusTv: android.widget.TextView
    private val uiHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private val statusTicker = object : Runnable {
        override fun run() {
            renderStatus()
            uiHandler.postDelayed(this, 1500L)
        }
    }

    override fun onResume() {
        super.onResume()
        val live = YueTheme.resolve(this, false)
        if (live != palette) {
            recreate()
            return
        }
        YueTheme.applySystemBars(this, palette)
        uiHandler.post(statusTicker)
    }

    override fun onPause() {
        uiHandler.removeCallbacks(statusTicker)
        super.onPause()
    }

    private fun refreshStatusSoon() {
        renderStatus()
        uiHandler.postDelayed({ renderStatus() }, 200L)
        uiHandler.postDelayed({ renderStatus() }, 700L)
    }

    private fun renderStatus() {
        if (!::statusTv.isInitialized) return
        val enabled = YuePrefsClient.getBool(this, YuePrefsClient.KEY_DNS_ENABLED, false)
        if (::enableSwitch.isInitialized && enableSwitch.isChecked != enabled) {
            syncingSwitch = true
            enableSwitch.isChecked = enabled
            syncingSwitch = false
        }
        val running = YueDnsVpnService.RUNNING.get() && YueNative.nativeDnsIsTunnelRunning()
        if (YueDnsVpnService.RUNNING.get() && !running) {
            YueDnsVpnService.RUNNING.set(false)
        }
        val stats = try { YueNative.nativeDnsGetStats().split('\t') } catch (_: Throwable) { listOf("0", "0") }
        val ok = stats.getOrNull(0) ?: "0"
        val fail = stats.getOrNull(1) ?: "0"
        val viaBackup = stats.getOrNull(2)?.toLongOrNull() ?: 0L
        statusTv.text = when {
            !enabled -> getString(R.string.dns_status_off)
            running -> getString(R.string.dns_status_running, ok, fail) +
                (if (viaBackup > 0) " " + getString(R.string.dns_status_fallback, viaBackup.toString()) else "")
            else -> getString(R.string.dns_status_failed)
        }
        statusTv.setTextColor(if (enabled && !running) palette.danger else palette.textSecondary)

        if (::privateDnsBanner.isInitialized) {
            val strictHost = YueDnsVpnService.getStrictPrivateDnsHost(this)
            if (strictHost != null) {
                privateDnsTitleTv.text = getString(R.string.dns_private_conflict_title, strictHost)
                privateDnsBanner.visibility = View.VISIBLE
            } else {
                privateDnsBanner.visibility = View.GONE
            }
        }
    }

    /** Times every provider at once (custom only when its URL is valid) and shows the result on each row. */
    private fun runProviderTest() {
        val provider = YuePrefsClient.getString(this, YuePrefsClient.KEY_DNS_PROVIDER, "auto")
        val custom = customUrlEt.text?.toString()?.trim() ?: ""
        val keys = providers.map { it.first }.filter { it != "custom" || isValidCustomDohUrl(custom) }
        YueToast.show(this, getString(R.string.dns_testing))
        latency.clear()
        val left = java.util.concurrent.atomic.AtomicInteger(keys.size)
        for (key in keys) {
            Thread {
                // Two tries, keep the faster, so one slow handshake does not decide the result.
                fun once(): Long {
                    val res = try { YueNative.nativeDnsTestProvider(key, custom) } catch (_: Throwable) { "ERR" }
                    return if (res.startsWith("OK\t")) res.substringAfter('\t').toLongOrNull() ?: -1L else -1L
                }
                val a = once()
                val b = if (a >= 0) once() else -1L
                val ms = listOf(a, b).filter { it >= 0 }.minOrNull() ?: -1L
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    latency[key] = ms
                    rebuildProvidersRef?.invoke()
                    if (left.decrementAndGet() == 0) {
                        val mine = latency[provider] ?: -1L
                        val fastest = latency.filter { it.value >= 0 }.minByOrNull { it.value }
                        val label = providers.firstOrNull { it.first == fastest?.key }?.second.orEmpty()
                        val msg = when {
                            fastest == null -> getString(R.string.dns_test_fail)
                            mine >= 0 -> getString(R.string.dns_test_ok, mine.toString()) +
                                (if (fastest.key != provider) " · " + getString(R.string.dns_fastest, label, fastest.value) else "")
                            else -> getString(R.string.dns_test_fail) + " · " + getString(R.string.dns_fastest, label, fastest.value)
                        }
                        YueToast.show(this, msg, long = true)
                    }
                }
            }.start()
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_VPN_CONSENT) {
            if (resultCode == RESULT_OK) {
                YuePrefsClient.putBool(this, YuePrefsClient.KEY_DNS_ENABLED, true)
                YueDnsVpnService.ensureStartedIfForeground(this)
                refreshStatusSoon()
            } else {
                YuePrefsClient.putBool(this, YuePrefsClient.KEY_DNS_ENABLED, false)
                enableSwitch.isChecked = false
            }
        }
    }

    companion object {
        private const val REQ_VPN_CONSENT = 4701
    }
}
