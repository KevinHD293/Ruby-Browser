package vn.tp.yue.shields

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Switch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import vn.tp.yue.R
import vn.tp.yue.core.YueNavigationLog
import vn.tp.yue.core.YuePlayerGuard
import vn.tp.yue.data.YuePrefsClient
import vn.tp.yue.dns.YueDnsVpnService
import vn.tp.yue.nativecore.YueNative
import vn.tp.yue.ui.YueDialogs
import vn.tp.yue.ui.YueIcons
import vn.tp.yue.ui.YueIllustrations
import vn.tp.yue.ui.YueTheme
import vn.tp.yue.ui.YueToast
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Reusable Adblock Shields Manager body shared by [YueShieldsActivity] and
 * [vn.tp.yue.ui.YueSettingsActivity]'s two-pane wide layout.
 */
class YueShieldsPage(
    private val act: Activity,
    private val palette: YueTheme.Palette,
    private val scope: CoroutineScope,
    private val bodyCol: LinearLayout,
    private val onChanged: () -> Unit = {}
) {

    private var navLogOpen = false

    fun buildHeaderAction(): View =
        YueTheme.text(act, act.getString(R.string.shields_update_now), 12.5f, palette.accent, medium = true).apply {
            background = YueTheme.ripple(act, palette.accentSoft, 16f, palette.isDark)
            setPadding(
                YueTheme.dp(act, 12f),
                YueTheme.dp(act, 8f),
                YueTheme.dp(act, 12f),
                YueTheme.dp(act, 8f)
            )
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setOnClickListener { triggerSyncNow() }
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
                    background = YueIllustrations.heroIllustration(act, YueIllustrations.HeroType.SHIELDS, palette)
                },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, YueTheme.dp(act, 104f))
            )
        }
        bodyCol.addView(bannerCard)

        val blocked = YuePrefsClient.getLong(act, YuePrefsClient.KEY_SHIELDS_TOTAL_BLOCKED, 0L)
        val heroCard = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = YueTheme.rounded(YueTheme.settingsCard(palette), 20f, act)
            setPadding(
                YueTheme.dp(act, 16f),
                YueTheme.dp(act, 16f),
                YueTheme.dp(act, 16f),
                YueTheme.dp(act, 16f)
            )
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = YueTheme.dp(act, 12f)
            }
            addView(
                ImageView(act).apply {
                    scaleType = ImageView.ScaleType.CENTER
                    setImageDrawable(YueIcons.stroke(act, YueIcons.SHIELD, palette.accent, 24f))
                    background = YueTheme.rounded(palette.accentSoft, 14f, act)
                },
                LinearLayout.LayoutParams(YueTheme.dp(act, 46f), YueTheme.dp(act, 46f))
            )
            val info = LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(YueTheme.dp(act, 14f), 0, 0, 0)
                addView(YueTheme.text(act, act.getString(R.string.shields_summary_blocked, blocked), 20f, palette.accent, medium = true))
                addView(YueTheme.text(act, act.getString(R.string.shields), 12f, palette.textSecondary))
            }
            addView(info)
        }
        bodyCol.addView(heroCard)
        bodyCol.addView(buildStatsCard())

        val togglesCard = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = YueTheme.rounded(YueTheme.settingsCard(palette), 20f, act)
            clipToOutline = true
            setPadding(
                YueTheme.dp(act, 16f),
                YueTheme.dp(act, 4f),
                YueTheme.dp(act, 16f),
                YueTheme.dp(act, 4f)
            )
        }
        addToggleTo(togglesCard, act.getString(R.string.shields), YuePrefsClient.getBool(act, YuePrefsClient.KEY_SHIELDS_ENABLED, true)) {
            YuePrefsClient.putBool(act, YuePrefsClient.KEY_SHIELDS_ENABLED, it)
            ShieldsManager.invalidateCaches(act)
            YuePrefsClient.bumpShieldsGeneration(act)
            YueDnsVpnService.applyNativeOptions(act)
            onChanged()
        }
        addToggleTo(togglesCard, act.getString(R.string.shields_aggressive), YuePrefsClient.getBool(act, YuePrefsClient.KEY_SHIELDS_AGGRESSIVE, false)) { checked ->
            YuePrefsClient.putBool(act, YuePrefsClient.KEY_SHIELDS_AGGRESSIVE, checked)
            ShieldsManager.invalidateCaches(act)
            val subs = YuePrefsClient.loadSubscriptions(act)
            for (s in subs) {
                if (s.url.contains("easyprivacy") || s.url.contains("filters/17.txt") || s.url.contains("annoyances")) {
                    YuePrefsClient.toggleSubscription(act, s.id, checked)
                }
            }
            afterListsChanged()
        }
        addToggleTo(togglesCard, act.getString(R.string.shields_cookie_notices), YuePrefsClient.getBool(act, YuePrefsClient.KEY_SHIELDS_COOKIE_BLOCK, true)) { checked ->
            YuePrefsClient.putBool(act, YuePrefsClient.KEY_SHIELDS_COOKIE_BLOCK, checked)
            val subs = YuePrefsClient.loadSubscriptions(act)
            for (s in subs) {
                if (s.url.contains("cookiemonster") || s.url.contains("filters/18.txt") || s.name.contains("Cookie", ignoreCase = true)) {
                    YuePrefsClient.toggleSubscription(act, s.id, checked)
                }
            }
            afterListsChanged()
        }
        addToggleTo(togglesCard, act.getString(R.string.shields_clean_urls), YuePrefsClient.getBool(act, YuePrefsClient.KEY_SHIELDS_CLEAN_URLS, true)) {
            YuePrefsClient.putBool(act, YuePrefsClient.KEY_SHIELDS_CLEAN_URLS, it)
        }
        addToggleTo(togglesCard, act.getString(R.string.shields_uncloak), YuePrefsClient.getBool(act, YuePrefsClient.KEY_SHIELDS_UNCLOAK, true)) {
            YuePrefsClient.putBool(act, YuePrefsClient.KEY_SHIELDS_UNCLOAK, it)
            YueDnsVpnService.applyNativeOptions(act)
        }
        bodyCol.addView(togglesCard)
        bodyCol.addView(YueTheme.text(act, act.getString(R.string.shields_uncloak_desc), 12f, palette.textSecondary).apply {
            setPadding(YueTheme.dp(act, 8f), YueTheme.dp(act, 6f), YueTheme.dp(act, 8f), 0)
        })

        bodyCol.addView(buildNavigationLogCard())

        // Custom Filter List Subscriptions section
        val subHeader = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, YueTheme.dp(act, 18f), 0, YueTheme.dp(act, 8f))
        }
        subHeader.addView(
            YueTheme.text(act, act.getString(R.string.shields_custom_lists), 15f, palette.textPrimary, medium = true),
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        subHeader.addView(YueTheme.text(act, "+ ${act.getString(R.string.add)}", 12.5f, palette.accent, medium = true).apply {
            background = YueTheme.ripple(act, palette.accentSoft, 14f, palette.isDark)
            setPadding(YueTheme.dp(act, 10f), YueTheme.dp(act, 6f), YueTheme.dp(act, 10f), YueTheme.dp(act, 6f))
            setOnClickListener { showAddSubscriptionDialog() }
        })
        bodyCol.addView(subHeader)

        val subs = YuePrefsClient.loadSubscriptions(act)
        for (sub in subs) {
            val row = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = YueTheme.rounded(YueTheme.settingsCard(palette), 20f, act)
                clipToOutline = true
                setPadding(
                    YueTheme.dp(act, 14f),
                    YueTheme.dp(act, 11f),
                    YueTheme.dp(act, 12f),
                    YueTheme.dp(act, 11f)
                )
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = YueTheme.dp(act, 8f)
                }
            }
            val info = LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                addView(YueTheme.text(act, sub.name, 13.5f, palette.textPrimary, medium = true))
                val metaText = if (sub.ruleCount > 0) {
                    act.getString(R.string.shields_sub_meta, sub.ruleCount, YueNative.nativeExtractHost(sub.url))
                } else {
                    sub.url
                }
                addView(YueTheme.text(act, metaText, 11.5f, palette.textSecondary).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                })
            }
            row.addView(info, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            if (!sub.builtin) {
                row.addView(ImageView(act).apply {
                    scaleType = ImageView.ScaleType.CENTER
                    contentDescription = act.getString(R.string.delete)
                    setImageDrawable(YueIcons.stroke(act, YueIcons.TRASH, palette.danger, 18f))
                    background = YueTheme.ripple(act, Color.TRANSPARENT, 22f, palette.isDark)
                    layoutParams = LinearLayout.LayoutParams(YueTheme.dp(act, 44f), YueTheme.dp(act, 44f))
                    setOnClickListener {
                        YuePrefsClient.deleteSubscription(act, sub.id)
                        ShieldsManager.deleteSubscriptionFile(act, sub.id)
                        scope.launch(Dispatchers.IO) { ShieldsManager.rebuildFromAllSourcesSync(act) }
                        render()
                    }
                })
            }
            row.addView(Switch(act).apply {
                isChecked = sub.enabled
                YueTheme.tintSwitch(this, palette)
                setOnCheckedChangeListener { _, checked ->
                    YuePrefsClient.toggleSubscription(act, sub.id, checked)
                    afterListsChanged(rerender = false)
                }
            })
            bodyCol.addView(row)
        }

        // Manual Custom Rules Editor + Import/Export `.txt`
        val rulesHeader = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, YueTheme.dp(act, 18f), 0, YueTheme.dp(act, 8f))
        }
        rulesHeader.addView(
            YueTheme.text(act, act.getString(R.string.shields_custom_rules), 15f, palette.textPrimary, medium = true),
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        rulesHeader.addView(smallChip(act.getString(R.string.shields_import_txt)) { importTxtViaSaf() })
        rulesHeader.addView(View(act), LinearLayout.LayoutParams(YueTheme.dp(act, 6f), 1))
        rulesHeader.addView(smallChip(act.getString(R.string.shields_export_txt)) { exportTxtViaSaf() })
        bodyCol.addView(rulesHeader)

        val rulesEt = YueDialogs.styledEditText(
            ctx = act,
            palette = palette,
            hint = "||ads.example.com^\nexample.com##.popup-banner",
            initialValue = ShieldsManager.readCustomRules(act),
            singleLine = false,
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
        ).apply {
            background = YueTheme.rounded(YueTheme.settingsCard(palette), 14f, act, palette.divider, 1f)
            minLines = 5
            gravity = Gravity.TOP or Gravity.START
            textSize = 12.5f
        }
        bodyCol.addView(rulesEt, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        val saveBtn = YueTheme.text(act, act.getString(R.string.save), 14f, palette.accent, medium = true).apply {
            gravity = Gravity.CENTER
            background = YueTheme.ripple(act, palette.accentSoft, 14f, palette.isDark)
            setPadding(0, YueTheme.dp(act, 12f), 0, YueTheme.dp(act, 12f))
            setOnClickListener {
                val txt = rulesEt.text?.toString() ?: ""
                scope.launch {
                    val count = ShieldsManager.saveCustomRulesAndRebuild(act, txt)
                    YueToast.show(act, "${act.getString(R.string.save)} ($count)")
                }
            }
        }
        bodyCol.addView(saveBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = YueTheme.dp(act, 10f)
        })
    }

    private fun afterListsChanged(rerender: Boolean = true) {
        scope.launch(Dispatchers.IO) {
            val missing = ShieldsManager.hasMissingEnabledList(act)
            if (!missing) ShieldsManager.rebuildFromAllSourcesSync(act)
            launch(Dispatchers.Main) {
                if (missing) triggerSyncNow() else if (rerender && !act.isFinishing) render()
            }
        }
    }

    private fun buildNavigationLogCard(): View {
        fun dp(v: Float) = YueTheme.dp(act, v)
        val entries = YueNavigationLog.recent()
        val card = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = YueTheme.rounded(YueTheme.settingsCard(palette), 20f, act)
            setPadding(dp(16f), dp(14f), dp(16f), dp(14f))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = dp(12f)
            }
        }
        val head = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(
            YueTheme.text(act, act.getString(R.string.nav_log_title), 15f, palette.textPrimary, medium = true),
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        if (navLogOpen && entries.isNotEmpty()) {
            head.addView(smallChip(act.getString(R.string.nav_log_clear)) { YueNavigationLog.clear(); render() })
            head.addView(View(act), LinearLayout.LayoutParams(dp(6f), 1))
        }
        head.addView(smallChip(act.getString(if (navLogOpen) R.string.nav_log_hide else R.string.nav_log_show)) {
            navLogOpen = !navLogOpen
            render()
        })
        card.addView(head)
        card.addView(YueTheme.text(act, act.getString(R.string.nav_log_desc), 12f, palette.textSecondary).apply {
            setPadding(0, dp(4f), 0, 0)
        })
        if (!navLogOpen) return card
        if (entries.isEmpty()) {
            card.addView(YueTheme.text(act, act.getString(R.string.nav_log_empty), 12.5f, palette.textSecondary).apply {
                setPadding(0, dp(10f), 0, 0)
            })
            return card
        }
        val clock = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
        for (e in entries) {
            val kind = act.getString(
                when (e.kind) {
                    YueNavigationLog.Kind.PAGE -> R.string.nav_log_page
                    YueNavigationLog.Kind.WINDOW -> R.string.nav_log_window
                    YueNavigationLog.Kind.FORM -> R.string.nav_log_form
                }
            )
            val verdict = act.getString(
                when (e.blocked) {
                    null -> R.string.nav_log_opened
                    YuePlayerGuard.Reason.PLAYER -> R.string.nav_log_blocked_player
                    YuePlayerGuard.Reason.FILTER -> R.string.nav_log_blocked_filter
                }
            )
            card.addView(LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(10f), 0, 0)
                addView(YueTheme.text(act, e.url.ifBlank { act.getString(R.string.nav_log_unknown) }, 12.5f, palette.textPrimary).apply {
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                })
                addView(
                    YueTheme.text(
                        act,
                        act.getString(R.string.nav_log_meta, clock.format(Date(e.atMs)), kind, verdict),
                        11.5f,
                        if (e.blocked != null) palette.danger else palette.textSecondary
                    )
                )
            })
        }
        return card
    }

    private fun buildStatsCard(): View {
        val snap = ShieldsStats.load(act)
        val card = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = YueTheme.rounded(YueTheme.settingsCard(palette), 20f, act)
            setPadding(
                YueTheme.dp(act, 16f),
                YueTheme.dp(act, 14f),
                YueTheme.dp(act, 16f),
                YueTheme.dp(act, 14f)
            )
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = YueTheme.dp(act, 12f)
            }
        }
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val cal = Calendar.getInstance()
        val last7 = (6 downTo 0).map { back ->
            val c = cal.clone() as Calendar
            c.add(Calendar.DAY_OF_YEAR, -back)
            val key = fmt.format(c.time)
            c to (snap.days.firstOrNull { it.first == key }?.second ?: 0L)
        }
        val today = last7.last().second
        val week = last7.sumOf { it.second }
        val head = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(
            YueTheme.text(act, act.getString(R.string.shields_stats_title), 15f, palette.textPrimary, medium = true),
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        head.addView(smallChip(act.getString(R.string.shields_stats_reset)) {
            ShieldsStats.reset(act)
            render()
        })
        card.addView(head)
        val uncloaked = runCatching { YueNative.nativeDnsUncloakedCount() }.getOrDefault(0L)
        card.addView(
            YueTheme.text(
                act,
                act.getString(R.string.shields_stats_summary, today, week) +
                    (if (uncloaked > 0) " - " + act.getString(R.string.shields_stats_uncloaked, uncloaked) else ""),
                12.5f,
                palette.textSecondary
            ).apply {
                setPadding(0, YueTheme.dp(act, 4f), 0, YueTheme.dp(act, 10f))
            }
        )
        val maxV = (last7.maxOfOrNull { it.second } ?: 0L).coerceAtLeast(1L)
        val bars = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
        }
        val dayFmt = SimpleDateFormat("EEE", Locale.getDefault())
        for ((c, v) in last7) {
            val col = LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL or Gravity.BOTTOM
            }
            val h = (56f * v / maxV).coerceAtLeast(if (v > 0) 4f else 2f)
            col.addView(
                View(act).apply {
                    background = YueTheme.rounded(if (v > 0) palette.accent else palette.divider, 4f, act)
                },
                LinearLayout.LayoutParams(YueTheme.dp(act, 14f), YueTheme.dp(act, h))
            )
            col.addView(YueTheme.text(act, dayFmt.format(c.time), 10.5f, palette.textSecondary).apply {
                setPadding(0, YueTheme.dp(act, 4f), 0, 0)
            })
            bars.addView(col, LinearLayout.LayoutParams(0, YueTheme.dp(act, 80f), 1f))
        }
        card.addView(bars)
        fun topList(titleRes: Int, items: List<Pair<String, Long>>) {
            if (items.isEmpty()) return
            card.addView(YueTheme.text(act, act.getString(titleRes), 13f, palette.textPrimary, medium = true).apply {
                setPadding(0, YueTheme.dp(act, 12f), 0, YueTheme.dp(act, 4f))
            })
            for ((name, n) in items.take(5)) {
                card.addView(LinearLayout(act).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, YueTheme.dp(act, 2f), 0, YueTheme.dp(act, 2f))
                    addView(
                        YueTheme.text(act, name, 12.5f, palette.textSecondary).apply {
                            maxLines = 1
                            ellipsize = TextUtils.TruncateAt.MIDDLE
                        },
                        LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    )
                    addView(YueTheme.text(act, n.toString(), 12.5f, palette.accent, medium = true))
                })
            }
        }
        topList(R.string.shields_stats_top_hosts, snap.topHosts)
        topList(R.string.shields_stats_top_sites, snap.topSites)
        return card
    }

    private fun smallChip(label: String, click: () -> Unit): View =
        YueTheme.text(act, label, 12f, palette.textPrimary, medium = true).apply {
            background = YueTheme.ripple(act, palette.pillBg, 12f, palette.isDark)
            setPadding(YueTheme.dp(act, 10f), YueTheme.dp(act, 5f), YueTheme.dp(act, 10f), YueTheme.dp(act, 5f))
            setOnClickListener { click() }
        }

    private fun addToggleTo(card: LinearLayout, title: String, checked: Boolean, onToggle: (Boolean) -> Unit) {
        if (card.childCount > 0) {
            card.addView(View(act).apply {
                setBackgroundColor(palette.divider)
                alpha = 0.55f
                layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1)
            })
        }
        lateinit var sw: Switch
        val row = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = YueTheme.ripple(act, Color.TRANSPARENT, 14f, palette.isDark)
            setPadding(0, YueTheme.dp(act, 10f), 0, YueTheme.dp(act, 10f))
            addView(
                YueTheme.text(act, title, 14.5f, palette.textPrimary, medium = true),
                LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            )
            sw = Switch(act).apply {
                isChecked = checked
                YueTheme.tintSwitch(this, palette)
                setOnCheckedChangeListener { _, isChecked -> onToggle(isChecked) }
            }
            addView(sw)
            setOnClickListener { sw.toggle() }
        }
        card.addView(row)
    }

    private fun showAddSubscriptionDialog() {
        YueDialogs.showDualInput(
            ctx = act,
            title = act.getString(R.string.shields_add_list_url),
            hint1 = act.getString(R.string.shortcut_title),
            val1 = "",
            hint2 = "https://.../filters.txt",
            val2 = "",
            positiveText = act.getString(R.string.add),
            iconPath = YueIcons.SHIELD,
            palette = palette
        ) { rawName, rawUrl ->
            val n = rawName.trim()
            val u = rawUrl.trim()
            if (u.startsWith("https://") && !YueNative.nativeIsLoopbackOrPrivate(u)) {
                YuePrefsClient.upsertSubscription(act, n.ifBlank { YueNative.nativeExtractHost(u) }, u, true)
                render()
                triggerSyncNow()
            } else {
                YueToast.show(act, act.getString(R.string.export_failed), YueToast.Kind.ERROR)
            }
        }
    }

    private fun triggerSyncNow() {
        YueToast.show(act, act.getString(R.string.shields_update_now))
        scope.launch {
            val (sources, total) = ShieldsManager.updateAllSubscriptionsAndRebuild(act)
            if (!act.isFinishing && !act.isDestroyed) {
                YueToast.show(act, act.getString(R.string.shields_sync_done, sources, total), YueToast.Kind.SUCCESS)
                render()
                onChanged()
            }
        }
    }

    private fun importTxtViaSaf() {
        val i = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "text/*"
        }
        act.startActivityForResult(i, REQ_IMPORT)
    }

    private fun exportTxtViaSaf() {
        val i = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "text/plain"
            putExtra(Intent.EXTRA_TITLE, "ruby_custom_rules.txt")
        }
        act.startActivityForResult(i, REQ_EXPORT)
    }

    fun handleActivityResult(requestCode: Int, resultCode: Int, data: Intent?): Boolean {
        if (requestCode != REQ_IMPORT && requestCode != REQ_EXPORT) return false
        if (resultCode != Activity.RESULT_OK) return true
        val uri: Uri = data?.data ?: return true
        when (requestCode) {
            REQ_IMPORT -> {
                val txt = try {
                    act.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText().take(2 * 1024 * 1024) }
                } catch (_: Exception) {
                    null
                } ?: return true
                scope.launch {
                    val merged = ShieldsManager.readCustomRules(act) + "\n" + txt
                    ShieldsManager.saveCustomRulesAndRebuild(act, merged)
                    if (!act.isFinishing && !act.isDestroyed) render()
                }
            }
            REQ_EXPORT -> {
                try {
                    act.contentResolver.openOutputStream(uri)?.use {
                        it.write(ShieldsManager.readCustomRules(act).toByteArray(Charsets.UTF_8))
                    }
                    YueToast.show(act, act.getString(R.string.save))
                } catch (_: Exception) {
                }
            }
        }
        return true
    }

    companion object {
        const val REQ_IMPORT = 9301
        const val REQ_EXPORT = 9302
    }
}
