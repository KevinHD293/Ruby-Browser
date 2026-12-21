package vn.tp.yue.dns

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.net.VpnService
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import vn.tp.yue.R
import vn.tp.yue.core.YueNetBypass
import vn.tp.yue.data.YuePrefsClient
import vn.tp.yue.nativecore.YueNative
import vn.tp.yue.ui.YueDialogs
import vn.tp.yue.ui.YueIcons
import vn.tp.yue.ui.YueIllustrations
import vn.tp.yue.ui.YueTheme
import vn.tp.yue.ui.YueToast
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

/**
 * Reusable Secure DNS (DoH/DoT IPv4+IPv6) Settings body shared by [YueSecureDnsActivity]
 * and [vn.tp.yue.ui.YueSettingsActivity]'s two-pane wide layout.
 */
class YueSecureDnsPage(
    private val act: Activity,
    private val palette: YueTheme.Palette,
    private val bodyCol: LinearLayout,
    private val onChanged: () -> Unit = {}
) {

    private lateinit var enableSwitch: Switch
    private lateinit var customUrlEt: EditText
    private lateinit var privateDnsBanner: LinearLayout
    private lateinit var privateDnsTitleTv: TextView
    private lateinit var statusTv: TextView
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

    private val latency = HashMap<String, Long>()
    private var rebuildProvidersRef: (() -> Unit)? = null
    private val uiHandler = Handler(Looper.getMainLooper())
    private val statusTicker = object : Runnable {
        override fun run() {
            renderStatus()
            uiHandler.postDelayed(this, 1500L)
        }
    }

    private fun isValidCustomDohUrl(raw: String): Boolean {
        val u = raw.trim()
        if (u.startsWith("tls://")) {
            val host = u.removePrefix("tls://").substringBefore('/').substringBefore('?')
            return host.isNotBlank() && !YueNative.nativeIsLoopbackOrPrivate("https://$host/")
        }
        if (!u.startsWith("https://") || YueNative.nativeIsLoopbackOrPrivate(u)) return false
        return try {
            val parsed = URI(u)
            !parsed.host.isNullOrBlank()
        } catch (_: Exception) {
            false
        }
    }

    fun render() {
        bodyCol.removeAllViews()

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
                    background = YueIllustrations.heroIllustration(act, YueIllustrations.HeroType.DNS, palette)
                },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, YueTheme.dp(act, 104f))
            )
        }
        bodyCol.addView(bannerCard)

        val toggleRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = YueTheme.rounded(YueTheme.settingsCard(palette), 20f, act)
            clipToOutline = true
            setPadding(
                YueTheme.dp(act, 16f),
                YueTheme.dp(act, 13f),
                YueTheme.dp(act, 14f),
                YueTheme.dp(act, 13f)
            )
        }
        val infoCol = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            addView(YueTheme.text(act, act.getString(R.string.secure_dns), 15f, palette.textPrimary, medium = true))
            addView(YueTheme.text(act, act.getString(R.string.dns_foreground_note), 12f, palette.textSecondary))
        }
        toggleRow.addView(infoCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        enableSwitch = Switch(act).apply {
            isChecked = YuePrefsClient.getBool(act, YuePrefsClient.KEY_DNS_ENABLED, false)
            YueTheme.tintSwitch(this, palette)
            setOnCheckedChangeListener { _, checked -> onToggleDns(checked) }
        }
        toggleRow.addView(enableSwitch)
        toggleRow.setOnClickListener { enableSwitch.toggle() }
        bodyCol.addView(toggleRow)

        statusTv = YueTheme.text(act, "", 12.5f, palette.textSecondary).apply {
            setPadding(YueTheme.dp(act, 6f), YueTheme.dp(act, 10f), 0, 0)
        }
        bodyCol.addView(statusTv)

        privateDnsBanner = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = YueTheme.rounded(
                YueTheme.withAlpha(palette.danger, if (palette.isDark) 34 else 20),
                14f,
                act,
                YueTheme.withAlpha(palette.danger, 120),
                1f
            )
            setPadding(
                YueTheme.dp(act, 14f),
                YueTheme.dp(act, 12f),
                YueTheme.dp(act, 14f),
                YueTheme.dp(act, 12f)
            )
            visibility = View.GONE
        }
        privateDnsTitleTv = YueTheme.text(act, "", 13f, palette.danger, medium = true)
        privateDnsBanner.addView(privateDnsTitleTv)
        privateDnsBanner.addView(YueTheme.text(act, act.getString(R.string.dns_private_conflict_desc), 12f, palette.textSecondary).apply {
            setPadding(0, YueTheme.dp(act, 4f), 0, YueTheme.dp(act, 10f))
        })
        privateDnsBanner.addView(YueTheme.text(act, act.getString(R.string.dns_open_system_settings), 12.5f, palette.danger, medium = true).apply {
            gravity = Gravity.CENTER
            background = YueTheme.ripple(act, YueTheme.withAlpha(palette.danger, if (palette.isDark) 52 else 28), 10f, palette.isDark)
            setPadding(0, YueTheme.dp(act, 8f), 0, YueTheme.dp(act, 8f))
            setOnClickListener { openSystemPrivateDnsSettings() }
        })
        bodyCol.addView(privateDnsBanner, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = YueTheme.dp(act, 10f)
        })

        val testBtn = YueTheme.text(act, act.getString(R.string.dns_test), 13.5f, palette.accent, medium = true).apply {
            gravity = Gravity.CENTER
            background = YueTheme.ripple(act, palette.accentSoft, 14f, palette.isDark)
            setPadding(0, YueTheme.dp(act, 10f), 0, YueTheme.dp(act, 10f))
            setOnClickListener { runProviderTest() }
        }
        bodyCol.addView(testBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = YueTheme.dp(act, 10f)
        })

        var curProvider = YuePrefsClient.getString(act, YuePrefsClient.KEY_DNS_PROVIDER, "auto")
        val providersCard = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = YueTheme.rounded(YueTheme.settingsCard(palette), 20f, act)
            clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = YueTheme.dp(act, 12f)
                bottomMargin = YueTheme.dp(act, 12f)
            }
        }
        lateinit var rebuildProviders: () -> Unit
        rebuildProviders = {
            providersCard.removeAllViews()
            providers.forEachIndexed { idx, (key, label) ->
                if (idx > 0) {
                    providersCard.addView(View(act).apply {
                        setBackgroundColor(palette.divider)
                        alpha = 0.5f
                        layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply {
                            marginStart = YueTheme.dp(act, 16f)
                            marginEnd = YueTheme.dp(act, 16f)
                        }
                    })
                }
                val selected = key == curProvider
                val displayLabel = if (key == "custom") act.getString(R.string.dns_custom_url) else label
                val row = LinearLayout(act).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = YueTheme.ripple(act, Color.TRANSPARENT, 0f, palette.isDark)
                    setPadding(
                        YueTheme.dp(act, 16f),
                        YueTheme.dp(act, 13f),
                        YueTheme.dp(act, 16f),
                        YueTheme.dp(act, 13f)
                    )
                    addView(
                        YueTheme.text(
                            act,
                            displayLabel,
                            14.5f,
                            if (selected) palette.accent else palette.textPrimary,
                            medium = selected
                        ),
                        LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    )
                    latency[key]?.let { ms ->
                        addView(
                            YueTheme.text(
                                act,
                                if (ms >= 0) act.getString(R.string.dns_latency_ms, ms) else act.getString(R.string.dns_latency_fail),
                                12.5f,
                                when {
                                    ms < 0 -> palette.danger
                                    ms <= 80 -> palette.accent
                                    else -> palette.textSecondary
                                }
                            ).apply { setPadding(0, 0, YueTheme.dp(act, 8f), 0) }
                        )
                    }
                    if (selected) {
                        addView(YueIcons.iconView(act, YueIcons.CHECK, palette.accent, 19f, 24f))
                    }
                    setOnClickListener {
                        curProvider = key
                        YuePrefsClient.putString(act, YuePrefsClient.KEY_DNS_PROVIDER, key)
                        customUrlEt.visibility = if (key == "custom") View.VISIBLE else View.GONE
                        if (key == "custom") {
                            val curCustom = customUrlEt.text?.toString()?.trim().orEmpty()
                            if (isValidCustomDohUrl(curCustom)) {
                                YuePrefsClient.putString(act, YuePrefsClient.KEY_DNS_CUSTOM_URL, curCustom)
                            }
                        }
                        rebuildProviders()
                        onChanged()
                        if (enableSwitch.isChecked) YueDnsVpnService.ensureStartedIfForeground(act)
                    }
                }
                providersCard.addView(row)
            }
        }
        rebuildProviders()
        rebuildProvidersRef = rebuildProviders
        bodyCol.addView(providersCard)

        customUrlEt = YueDialogs.styledEditText(
            ctx = act,
            palette = palette,
            hint = act.getString(R.string.dns_custom_hint),
            initialValue = YuePrefsClient.getString(
                act,
                YuePrefsClient.KEY_DNS_CUSTOM_URL,
                "https://doh.familyshield.opendns.com/dns-query"
            ),
            singleLine = true,
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        ).apply {
            background = YueTheme.rounded(YueTheme.settingsCard(palette), 14f, act, palette.divider, 1f)
            visibility = if (curProvider == "custom") View.VISIBLE else View.GONE
        }
        bodyCol.addView(customUrlEt)

        val saveBtn = YueTheme.text(act, act.getString(R.string.save), 14f, palette.accent, medium = true).apply {
            gravity = Gravity.CENTER
            background = YueTheme.ripple(act, palette.accentSoft, 14f, palette.isDark)
            setPadding(0, YueTheme.dp(act, 12f), 0, YueTheme.dp(act, 12f))
            setOnClickListener {
                val chosen = YuePrefsClient.getString(act, YuePrefsClient.KEY_DNS_PROVIDER, "auto")
                val u = customUrlEt.text?.toString()?.trim().orEmpty()
                if (chosen == "custom" && !isValidCustomDohUrl(u)) {
                    YueToast.show(act, act.getString(R.string.dns_test_fail), YueToast.Kind.ERROR)
                    return@setOnClickListener
                }
                if (u.isNotEmpty()) {
                    YuePrefsClient.putString(act, YuePrefsClient.KEY_DNS_CUSTOM_URL, u)
                }
                if (enableSwitch.isChecked) YueDnsVpnService.ensureStartedIfForeground(act)
                onChanged()
                YueToast.show(act, act.getString(R.string.save))
            }
        }
        bodyCol.addView(saveBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = YueTheme.dp(act, 12f)
        })

        bodyCol.addView(buildOptionsCard(), LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = YueTheme.dp(act, 14f)
        })

        onResume()
    }

    private fun buildOptionsCard(): LinearLayout {
        val card = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = YueTheme.rounded(YueTheme.settingsCard(palette), 20f, act)
            clipToOutline = true
        }
        fun divider() = View(act).apply {
            setBackgroundColor(palette.divider)
            alpha = 0.5f
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply {
                marginStart = YueTheme.dp(act, 16f)
                marginEnd = YueTheme.dp(act, 16f)
            }
        }
        fun row(title: String, desc: String, trailing: View?, onClick: () -> Unit): LinearLayout = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = YueTheme.ripple(act, Color.TRANSPARENT, 0f, palette.isDark)
            setPadding(
                YueTheme.dp(act, 16f),
                YueTheme.dp(act, 13f),
                YueTheme.dp(act, 14f),
                YueTheme.dp(act, 13f)
            )
            addView(LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                addView(YueTheme.text(act, title, 14.5f, palette.textPrimary, medium = true))
                addView(YueTheme.text(act, desc, 12f, palette.textSecondary).apply {
                    setPadding(0, YueTheme.dp(act, 2f), 0, 0)
                })
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            if (trailing != null) addView(trailing)
            setOnClickListener { onClick() }
        }
        fun optionSwitch(key: String, def: Boolean): Switch = Switch(act).apply {
            isChecked = YuePrefsClient.getBool(act, key, def)
            YueTheme.tintSwitch(this, palette)
            setOnCheckedChangeListener { _, checked ->
                YuePrefsClient.putBool(act, key, checked)
                YueDnsVpnService.applyNativeOptions(act)
                if (key == YuePrefsClient.KEY_DNS_FALLBACK && enableSwitch.isChecked) {
                    YueDnsVpnService.ensureStartedIfForeground(act)
                }
            }
        }
        val unblockSwitch = Switch(act).apply {
            isChecked = YueNetBypass.state(act) == YueNetBypass.STATE_ON
            YueTheme.tintSwitch(this, palette)
            setOnCheckedChangeListener { _, checked ->
                YueNetBypass.setState(
                    act,
                    if (checked) YueNetBypass.STATE_ON else YueNetBypass.STATE_OFF
                )
            }
        }
        card.addView(row(act.getString(R.string.unblock_isp_title), act.getString(R.string.unblock_isp_desc), unblockSwitch) { unblockSwitch.toggle() })
        card.addView(divider())
        val fbSwitch = optionSwitch(YuePrefsClient.KEY_DNS_FALLBACK, true)
        card.addView(row(act.getString(R.string.dns_fallback_title), act.getString(R.string.dns_fallback_desc), fbSwitch) { fbSwitch.toggle() })
        card.addView(divider())
        val logSwitch = optionSwitch(YuePrefsClient.KEY_DNS_QUERY_LOG, false)
        card.addView(row(act.getString(R.string.dns_log_title), act.getString(R.string.dns_log_desc), logSwitch) { logSwitch.toggle() })
        card.addView(divider())
        card.addView(
            row(
                act.getString(R.string.dns_log_view),
                act.getString(R.string.dns_log_view_desc),
                YueIcons.iconView(act, YueIcons.CHEVRON_RIGHT, palette.textSecondary, 18f, 24f)
            ) { showQueryLog() }
        )
        return card
    }

    private fun showQueryLog() {
        val raw = runCatching { YueNative.nativeDnsQueryLog() }.getOrDefault("")
        val lines = raw.lineSequence().filter { it.isNotBlank() }.toList()
        val fmt = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
        val col = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        if (lines.isEmpty()) {
            val enabled = YuePrefsClient.getBool(act, YuePrefsClient.KEY_DNS_QUERY_LOG, false)
            col.addView(YueTheme.text(act, act.getString(if (enabled) R.string.dns_log_empty else R.string.dns_log_off), 13f, palette.textSecondary).apply {
                setPadding(0, YueTheme.dp(act, 6f), 0, YueTheme.dp(act, 6f))
            })
        }
        for (line in lines) {
            val p = line.split('\t')
            if (p.size < 5) continue
            val status = p[3]
            val (label, color) = when (status) {
                "blocked" -> act.getString(R.string.dns_log_blocked) to palette.danger
                "cname" -> act.getString(R.string.dns_log_cname) to palette.danger
                "nx" -> act.getString(R.string.dns_log_nx) to palette.textSecondary
                "err" -> act.getString(R.string.dns_log_err) to palette.danger
                else -> "${p[4]} ms" to palette.accent
            }
            col.addView(LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, YueTheme.dp(act, 5f), 0, YueTheme.dp(act, 5f))
                addView(LinearLayout(act).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(YueTheme.text(act, p[1].ifEmpty { "?" }, 13f, palette.textPrimary).apply {
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.MIDDLE
                    })
                    val t = p[0].toLongOrNull()?.let { fmt.format(Date(it)) } ?: ""
                    addView(YueTheme.text(act, "$t - ${p[2]}", 11f, palette.textSecondary))
                }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                addView(YueTheme.text(act, label, 12f, color, medium = status != "ok"))
            })
        }
        val scroll = ScrollView(act).apply {
            isVerticalScrollBarEnabled = false
            addView(col)
        }
        YueDialogs.showStyledDialog(
            ctx = act,
            palette = palette,
            title = act.getString(R.string.dns_log_title),
            subtitle = act.getString(R.string.dns_log_count, lines.size),
            iconPath = YueIcons.DNS,
            asBottomSheet = true,
            body = scroll,
            actions = listOf(
                YueDialogs.DialogAction(act.getString(R.string.dns_log_clear)) { runCatching { YueNative.nativeDnsClearLog() } },
                YueDialogs.DialogAction(act.getString(R.string.done), YueDialogs.ActionRole.PRIMARY)
            )
        )
    }

    private fun onToggleDns(enabled: Boolean) {
        if (syncingSwitch) return
        if (!enabled) {
            YuePrefsClient.putBool(act, YuePrefsClient.KEY_DNS_ENABLED, false)
            YueDnsVpnService.stopCleanly(act)
            refreshStatusSoon()
            onChanged()
            return
        }
        val provider = YuePrefsClient.getString(act, YuePrefsClient.KEY_DNS_PROVIDER, "auto")
        if (provider == "custom") {
            val u = customUrlEt.text?.toString()?.trim().orEmpty()
            if (!isValidCustomDohUrl(u)) {
                syncingSwitch = true
                enableSwitch.isChecked = false
                syncingSwitch = false
                YueToast.show(act, act.getString(R.string.dns_test_fail), YueToast.Kind.ERROR)
                return
            }
            YuePrefsClient.putString(act, YuePrefsClient.KEY_DNS_CUSTOM_URL, u)
        }
        val strictHost = YueDnsVpnService.getStrictPrivateDnsHost(act)
        if (strictHost != null) {
            YueDialogs.showConfirm(
                ctx = act,
                title = act.getString(R.string.dns_private_conflict_title, strictHost),
                message = act.getString(R.string.dns_private_conflict_desc),
                positiveText = act.getString(R.string.dns_open_system_settings),
                negativeText = act.getString(R.string.dns_enable_anyway),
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
        val consent = try {
            VpnService.prepare(act)
        } catch (_: RuntimeException) {
            null
        }
        if (consent != null) {
            act.startActivityForResult(consent, REQ_VPN_CONSENT)
        } else {
            YuePrefsClient.putBool(act, YuePrefsClient.KEY_DNS_ENABLED, true)
            YueDnsVpnService.ensureStartedIfForeground(act)
            refreshStatusSoon()
            onChanged()
        }
    }

    private fun openSystemPrivateDnsSettings() {
        for (action in listOf("android.settings.PRIVATE_DNS_SETTINGS", Settings.ACTION_WIRELESS_SETTINGS, Settings.ACTION_SETTINGS)) {
            try {
                act.startActivity(Intent(action))
                return
            } catch (_: Exception) {
            }
        }
    }

    fun onResume() {
        uiHandler.removeCallbacks(statusTicker)
        uiHandler.post(statusTicker)
    }

    fun onPause() {
        uiHandler.removeCallbacksAndMessages(null)
    }

    private fun refreshStatusSoon() {
        renderStatus()
        uiHandler.postDelayed({ renderStatus() }, 200L)
        uiHandler.postDelayed({ renderStatus() }, 700L)
    }

    private fun renderStatus() {
        if (!::statusTv.isInitialized) return
        val enabled = YuePrefsClient.getBool(act, YuePrefsClient.KEY_DNS_ENABLED, false)
        if (::enableSwitch.isInitialized && enableSwitch.isChecked != enabled) {
            syncingSwitch = true
            enableSwitch.isChecked = enabled
            syncingSwitch = false
        }
        val running = YueDnsVpnService.RUNNING.get() && YueNative.nativeDnsIsTunnelRunning()
        if (YueDnsVpnService.RUNNING.get() && !running) {
            YueDnsVpnService.RUNNING.set(false)
        }
        val stats = try {
            YueNative.nativeDnsGetStats().split('\t')
        } catch (_: Throwable) {
            listOf("0", "0")
        }
        val ok = stats.getOrNull(0) ?: "0"
        val fail = stats.getOrNull(1) ?: "0"
        val viaBackup = stats.getOrNull(2)?.toLongOrNull() ?: 0L
        statusTv.text = when {
            !enabled -> act.getString(R.string.dns_status_off)
            running -> act.getString(R.string.dns_status_running, ok, fail) +
                (if (viaBackup > 0) " " + act.getString(R.string.dns_status_fallback, viaBackup.toString()) else "")
            else -> act.getString(R.string.dns_status_failed)
        }
        statusTv.setTextColor(if (enabled && !running) palette.danger else palette.textSecondary)

        if (::privateDnsBanner.isInitialized) {
            val strictHost = YueDnsVpnService.getStrictPrivateDnsHost(act)
            if (strictHost != null) {
                privateDnsTitleTv.text = act.getString(R.string.dns_private_conflict_title, strictHost)
                privateDnsBanner.visibility = View.VISIBLE
            } else {
                privateDnsBanner.visibility = View.GONE
            }
        }
    }

    private fun runProviderTest() {
        val provider = YuePrefsClient.getString(act, YuePrefsClient.KEY_DNS_PROVIDER, "auto")
        val custom = customUrlEt.text?.toString()?.trim() ?: ""
        val keys = providers.map { it.first }.filter { it != "custom" || isValidCustomDohUrl(custom) }
        YueToast.show(act, act.getString(R.string.dns_testing))
        latency.clear()
        val left = AtomicInteger(keys.size)
        for (key in keys) {
            Thread {
                fun once(): Long {
                    val res = try {
                        YueNative.nativeDnsTestProvider(key, custom)
                    } catch (_: Throwable) {
                        "ERR"
                    }
                    return if (res.startsWith("OK\t")) res.substringAfter('\t').toLongOrNull() ?: -1L else -1L
                }
                val a = once()
                val b = if (a >= 0) once() else -1L
                val ms = listOf(a, b).filter { it >= 0 }.minOrNull() ?: -1L
                act.runOnUiThread {
                    if (act.isFinishing || act.isDestroyed) return@runOnUiThread
                    latency[key] = ms
                    rebuildProvidersRef?.invoke()
                    if (left.decrementAndGet() == 0) {
                        val mine = latency[provider] ?: -1L
                        val fastest = latency.filter { it.value >= 0 }.minByOrNull { it.value }
                        val label = providers.firstOrNull { it.first == fastest?.key }?.second.orEmpty()
                        val msg = when {
                            fastest == null -> act.getString(R.string.dns_test_fail)
                            mine >= 0 -> act.getString(R.string.dns_test_ok, mine.toString()) +
                                (if (fastest.key != provider) " - " + act.getString(R.string.dns_fastest, label, fastest.value) else "")
                            else -> act.getString(R.string.dns_test_fail) + " - " + act.getString(R.string.dns_fastest, label, fastest.value)
                        }
                        YueToast.show(act, msg, long = true)
                    }
                }
            }.start()
        }
    }

    fun handleActivityResult(requestCode: Int, resultCode: Int, data: Intent?): Boolean {
        if (requestCode != REQ_VPN_CONSENT) return false
        if (resultCode == Activity.RESULT_OK) {
            YuePrefsClient.putBool(act, YuePrefsClient.KEY_DNS_ENABLED, true)
            YueDnsVpnService.ensureStartedIfForeground(act)
            refreshStatusSoon()
            onChanged()
        } else {
            YuePrefsClient.putBool(act, YuePrefsClient.KEY_DNS_ENABLED, false)
            if (::enableSwitch.isInitialized) enableSwitch.isChecked = false
            onChanged()
        }
        return true
    }

    companion object {
        const val REQ_VPN_CONSENT = 9311
    }
}
