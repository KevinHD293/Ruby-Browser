package vn.tp.yue.ui

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import vn.tp.yue.R
import vn.tp.yue.ai.AiModelTier
import vn.tp.yue.ai.AiPersona
import vn.tp.yue.ai.AiProvider
import vn.tp.yue.ai.YueAiClient
import vn.tp.yue.ai.YueAiKeyStore
import vn.tp.yue.ai.YueAiRepository
import vn.tp.yue.ai.YueWeatherHelper
import vn.tp.yue.core.YueBrowserActivity

/**
 * Native A Yue AI sub-screen embedded directly inside YueSettingsActivity:
 * follows Yue's MagicOS 11 x Tich Phong design language (settingsCard, 1px inset dividers,
 * 34dp icon badges, tintSwitch, auto-save on interaction, collapsible advanced options,
 * and clean modal sheets for Memories & Skills).
 */
object YueAiSettingsPage {

    fun render(
        act: Activity,
        listCol: LinearLayout,
        palette: YueTheme.Palette,
        uiScope: CoroutineScope,
        onRefresh: () -> Unit
    ) {
        val repo = YueAiRepository(act)
        repo.seedDefaultSkillsIfEmpty()

        var selectedProvider = YueAiKeyStore.getProvider(act)
        var selectedTier = YueAiKeyStore.getTier(act)
        var selectedPersona = YueAiKeyStore.getPersona(act)
        var selectedVoiceEngine = YueAiKeyStore.getVoiceEngine(act)
        var advancedOpen = false
        var suppressFieldWatcher = false

        fun EditText.onTextChangedAutoSave(block: (String) -> Unit) {
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    if (!suppressFieldWatcher) block(s?.toString().orEmpty())
                }
            })
        }

        lateinit var poolSummaryTv: TextView
        lateinit var usageTv: TextView
        lateinit var keysInput: EditText
        lateinit var customUrlInput: EditText
        lateinit var customModelInput: EditText
        lateinit var advancedBox: LinearLayout
        lateinit var customPromptGroup: LinearLayout
        lateinit var customPromptInput: EditText
        lateinit var userCallNameInput: EditText
        lateinit var getKeyBtn: TextView
        lateinit var testStatusTv: TextView
        lateinit var tierDescTv: TextView
        lateinit var personaDescTv: TextView

        val providerChips = LinkedHashMap<AiProvider, TextView>()
        val tierChips = LinkedHashMap<AiModelTier, TextView>()
        val personaChips = LinkedHashMap<AiPersona, TextView>()
        val voiceChips = LinkedHashMap<String, TextView>()

        fun dp(v: Float): Int = YueTheme.dp(act, v)

        fun addSectionHeader(label: String) {
            listCol.addView(YueTheme.text(act, label.uppercase(), 11.5f, palette.textSecondary, medium = true).apply {
                letterSpacing = 0.08f
                setPadding(dp(12f), dp(10f), dp(12f), dp(6f))
            })
        }

        fun startCard(): LinearLayout {
            val isGlass = YueThemeEngine.activeSkin(act)?.honorLiquidGlass == true
            return LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                if (isGlass) {
                    val fill = YueTheme.withAlpha(YueTheme.settingsCard(palette), if (palette.isDark) 156 else 176)
                    background = YueTheme.rounded(fill, 20f, act)
                    if (Build.VERSION.SDK_INT >= 23) {
                        foreground = HonorLiquidGlassCompat.rimDrawable(act, 20f)
                    }
                } else {
                    background = YueTheme.rounded(YueTheme.settingsCard(palette), 20f, act)
                }
                clipToOutline = true
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(if (isGlass) 12f else 10f) }
            }
        }

        fun appendDividerRow(card: LinearLayout, row: View, insetStartDp: Float = 16f) {
            if (card.childCount > 0) {
                card.addView(View(act).apply {
                    setBackgroundColor(palette.divider)
                    alpha = 0.55f
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply {
                        marginStart = dp(insetStartDp)
                        marginEnd = dp(16f)
                    }
                })
            }
            card.addView(row)
        }

        fun iconBadge(iconPath: String): ImageView = ImageView(act).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(act, iconPath, palette.accent, 18f))
            background = YueTheme.rounded(palette.accentSoft, 10f, act)
            layoutParams = LinearLayout.LayoutParams(dp(34f), dp(34f))
        }

        fun buildSwitchRow(icon: String, title: String, subtitle: String, checked: Boolean, onToggle: (Boolean) -> Unit): LinearLayout {
            lateinit var sw: Switch
            return LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = YueTheme.ripple(act, Color.TRANSPARENT, 0f, palette.isDark)
                setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
                addView(iconBadge(icon))
                val col = LinearLayout(act).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(13f), 0, dp(10f), 0)
                    addView(YueTheme.text(act, title, 14.5f, palette.textPrimary, medium = true))
                    if (subtitle.isNotEmpty()) {
                        addView(YueTheme.text(act, subtitle, 12f, palette.textSecondary).apply {
                            setPadding(0, dp(2f), 0, 0)
                        })
                    }
                }
                addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                sw = Switch(act).apply {
                    isChecked = checked
                    YueTheme.tintSwitch(this, palette)
                    setOnCheckedChangeListener { _, isChecked -> onToggle(isChecked) }
                }
                addView(sw)
                setOnClickListener { sw.toggle() }
            }
        }

        fun buildNavRow(icon: String, title: String, subtitle: String, onClick: () -> Unit): LinearLayout =
            LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = YueTheme.ripple(act, Color.TRANSPARENT, 0f, palette.isDark)
                setPadding(dp(14f), dp(13f), dp(14f), dp(13f))
                addView(iconBadge(icon))
                val col = LinearLayout(act).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(13f), 0, dp(8f), 0)
                    addView(YueTheme.text(act, title, 14.5f, palette.textPrimary, medium = true))
                    if (subtitle.isNotEmpty()) {
                        addView(YueTheme.text(act, subtitle, 12f, palette.textSecondary).apply {
                            maxLines = 2
                            ellipsize = TextUtils.TruncateAt.END
                            setPadding(0, dp(2f), 0, 0)
                        })
                    }
                }
                addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                addView(ImageView(act).apply {
                    scaleType = ImageView.ScaleType.CENTER
                    setImageDrawable(YueIcons.stroke(act, YueIcons.CHEVRON_RIGHT, palette.textSecondary, 16f))
                    alpha = 0.55f
                }, LinearLayout.LayoutParams(dp(20f), dp(20f)))
                setOnClickListener { onClick() }
            }

        fun styleChip(tv: TextView, selected: Boolean, hasDot: Boolean = false) {
            tv.setTextColor(if (selected) Color.WHITE else if (hasDot) palette.accent else palette.textPrimary)
            tv.setTypeface(null, if (selected || hasDot) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
            tv.background = YueTheme.ripple(act, if (selected) palette.accent else palette.pillBg, 14f, palette.isDark)
        }

        fun buildChip(label: String, onClick: () -> Unit): TextView = TextView(act).apply {
            text = label
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.8f)
            setPadding(dp(12f), dp(7f), dp(12f), dp(7f))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(8f)
            }
            setOnClickListener { onClick() }
        }

        fun buildField(hintText: String, minLines: Int = 1): EditText = EditText(act).apply {
            hint = hintText
            setTextColor(palette.textPrimary)
            setHintTextColor(palette.textSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.8f)
            background = YueTheme.rounded(palette.pillBg, 12f, act)
            setPadding(dp(12f), dp(10f), dp(12f), dp(10f))
            if (minLines <= 1) {
                setSingleLine(true)
            } else {
                setMinLines(minLines)
                maxLines = 5
                gravity = Gravity.TOP or Gravity.START
            }
        }

        fun refreshUsage() {
            usageTv.text = YueAiUsageText.build(act)
            usageTv.visibility = if (usageTv.text.isEmpty()) View.GONE else View.VISIBLE
        }

        fun refreshPoolSummary() {
            val active = AiProvider.entries.filter {
                if (it == AiProvider.CUSTOM) YueAiKeyStore.getCustomBaseUrl(act).isNotBlank()
                else YueAiKeyStore.hasAnyKey(act, it)
            }
            poolSummaryTv.text = if (active.isEmpty()) {
                act.getString(R.string.ai_pool_none)
            } else {
                act.getString(R.string.ai_pool_active_count, active.joinToString(", ") { it.displayName })
            }
            refreshUsage()
        }

        fun persistFields() {
            YueAiKeyStore.setProvider(act, selectedProvider)
            YueAiKeyStore.setRawKeys(act, selectedProvider, keysInput.text.toString())
            YueAiKeyStore.setCustomBaseUrl(act, customUrlInput.text.toString())
            YueAiKeyStore.setCustomModel(act, customModelInput.text.toString())
            YueAiKeyStore.setTier(act, selectedTier)
            YueAiKeyStore.setPersona(act, selectedPersona)
            YueAiKeyStore.setCustomPrompt(act, customPromptInput.text.toString())
            val callNameRaw = userCallNameInput.text.toString()
            YueAiKeyStore.setUserCallName(act, callNameRaw)
            if (callNameRaw.trim().isEmpty()) repo.clearStoredUserNames()
            YueAiKeyStore.setVoiceEngine(act, selectedVoiceEngine)
            refreshPoolSummary()
        }

        fun refreshVisualState() {
            for ((p, tv) in providerChips) {
                val hasKey = if (p == AiProvider.CUSTOM) YueAiKeyStore.getCustomBaseUrl(act).isNotBlank() else YueAiKeyStore.hasAnyKey(act, p)
                styleChip(tv, p == selectedProvider, hasDot = hasKey)
            }
            for ((t, tv) in tierChips) styleChip(tv, t == selectedTier)
            for ((ps, tv) in personaChips) styleChip(tv, ps == selectedPersona)
            for ((eng, tv) in voiceChips) styleChip(tv, eng == selectedVoiceEngine)

            tierDescTv.text = when (selectedTier) {
                AiModelTier.AUTO -> act.getString(R.string.ai_tier_auto_desc)
                AiModelTier.FAST -> act.getString(R.string.ai_tier_fast_desc)
                AiModelTier.SMART -> act.getString(R.string.ai_tier_smart_desc)
            }
            personaDescTv.visibility = if (selectedPersona == AiPersona.A_YUE) View.VISIBLE else View.GONE
            customPromptGroup.visibility = if (selectedPersona == AiPersona.CUSTOM) View.VISIBLE else View.GONE
            customUrlInput.visibility = if (selectedProvider == AiProvider.CUSTOM) View.VISIBLE else View.GONE
            getKeyBtn.visibility = if (selectedProvider.keyHelpUrl.isNotBlank()) View.VISIBLE else View.GONE
            refreshPoolSummary()
        }

        // 1. AI Engine & Multi-Service Key Pool
        addSectionHeader(act.getString(R.string.ai_sec_engine))
        val engineCard = startCard()

        val statusBlock = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16f), dp(14f), dp(16f), dp(10f))
        }
        poolSummaryTv = YueTheme.text(act, "", 13f, palette.accent, medium = true)
        statusBlock.addView(poolSummaryTv)
        usageTv = YueTheme.text(act, "", 12f, palette.textSecondary).apply { setPadding(0, dp(6f), 0, 0) }
        statusBlock.addView(usageTv)
        statusBlock.addView(YueTheme.text(act, act.getString(R.string.ai_free_tier_note), 11.8f, palette.textSecondary).apply {
            setPadding(0, dp(6f), 0, 0)
        })
        appendDividerRow(engineCard, statusBlock)

        appendDividerRow(
            engineCard,
            buildSwitchRow(
                YueIcons.FLASH,
                act.getString(R.string.ai_cross_failover_toggle),
                act.getString(R.string.ai_cross_failover_sub),
                YueAiKeyStore.isCrossProviderFailover(act)
            ) { checked -> YueAiKeyStore.setCrossProviderFailover(act, checked) }
        )

        val keyEditorBlock = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16f), dp(12f), dp(16f), dp(14f))
        }
        keyEditorBlock.addView(YueTheme.text(act, act.getString(R.string.ai_provider_label), 12.5f, palette.textSecondary, medium = true))
        val providerRow = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
        for (p in AiProvider.entries) {
            val chip = buildChip(p.displayName) {
                YueAiKeyStore.setRawKeys(act, selectedProvider, keysInput.text.toString())
                selectedProvider = p
                YueAiKeyStore.setProvider(act, p)
                suppressFieldWatcher = true
                keysInput.setText(YueAiKeyStore.getRawKeys(act, p))
                suppressFieldWatcher = false
                refreshVisualState()
            }
            providerChips[p] = chip
            providerRow.addView(chip)
        }
        keyEditorBlock.addView(HorizontalScrollView(act).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, dp(8f), 0, dp(10f))
            addView(providerRow)
        })

        keysInput = buildField(act.getString(R.string.ai_api_keys_hint), minLines = 2).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            setText(YueAiKeyStore.getRawKeys(act, selectedProvider))
            onTextChangedAutoSave { raw ->
                YueAiKeyStore.setRawKeys(act, selectedProvider, raw)
                refreshPoolSummary()
                val hasKey = raw.trim().isNotEmpty()
                providerChips[selectedProvider]?.let { styleChip(it, selected = true, hasDot = hasKey) }
            }
        }
        keyEditorBlock.addView(keysInput)

        val btnRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(10f), 0, 0)
        }
        val saveKeysBtn = TextView(act).apply {
            text = act.getString(R.string.ai_save_keys_now)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.8f)
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(dp(12f), dp(8f), dp(12f), dp(8f))
            background = YueTheme.ripple(act, palette.accent, 12f, palette.isDark)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(8f)
            }
            setOnClickListener {
                persistFields()
                refreshVisualState()
                YueToast.show(act, act.getString(R.string.ai_saved_toast), YueToast.Kind.SUCCESS)
            }
        }
        getKeyBtn = TextView(act).apply {
            text = act.getString(R.string.ai_get_free_key)
            setTextColor(palette.accent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.8f)
            setPadding(dp(11f), dp(8f), dp(11f), dp(8f))
            background = YueTheme.ripple(act, palette.accentSoft, 12f, palette.isDark)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(8f)
            }
            setOnClickListener {
                val url = selectedProvider.keyHelpUrl
                if (url.isNotBlank()) {
                    act.startActivity(Intent(act, YueBrowserActivity::class.java).apply {
                        action = Intent.ACTION_VIEW
                        data = Uri.parse(url)
                    })
                }
            }
        }
        val testOneBtn = TextView(act).apply {
            text = act.getString(R.string.ai_test_connection)
            setTextColor(palette.textPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.8f)
            setPadding(dp(11f), dp(8f), dp(11f), dp(8f))
            background = YueTheme.ripple(act, palette.pillBg, 12f, palette.isDark)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                marginEnd = dp(8f)
            }
            setOnClickListener {
                persistFields()
                testStatusTv.visibility = View.VISIBLE
                testStatusTv.setTextColor(palette.textSecondary)
                testStatusTv.text = act.getString(R.string.ai_testing_connection)
                uiScope.launch {
                    val res = YueAiClient.testConnection(act, selectedProvider)
                    res.onSuccess { modelUsed ->
                        testStatusTv.setTextColor(palette.accent)
                        testStatusTv.text = act.getString(R.string.ai_test_ok, modelUsed)
                    }.onFailure { err ->
                        testStatusTv.setTextColor(palette.danger)
                        val msg = YueAiErrorText.describe(act, err)
                        testStatusTv.text = act.getString(R.string.ai_test_fail, msg)
                    }
                    refreshUsage()
                }
            }
        }
        val testPoolBtn = TextView(act).apply {
            text = act.getString(R.string.ai_test_all_pool)
            setTextColor(palette.accent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.8f)
            setPadding(dp(11f), dp(8f), dp(11f), dp(8f))
            background = YueTheme.ripple(act, palette.accentSoft, 12f, palette.isDark)
            setOnClickListener {
                persistFields()
                testStatusTv.visibility = View.VISIBLE
                testStatusTv.setTextColor(palette.textSecondary)
                testStatusTv.text = act.getString(R.string.ai_testing_connection)
                uiScope.launch {
                    val results = YueAiClient.testAllConfiguredProviders(act)
                    if (results.isEmpty()) {
                        testStatusTv.setTextColor(palette.danger)
                        testStatusTv.text = act.getString(R.string.ai_err_no_key)
                        return@launch
                    }
                    testStatusTv.setTextColor(palette.textPrimary)
                    testStatusTv.text = results.joinToString("\n") { (p, res) ->
                        if (res.isSuccess) "${p.displayName}: OK (${res.getOrNull()})"
                        else "${p.displayName}: ${res.exceptionOrNull()?.let { YueAiErrorText.describe(act, it) } ?: "ERR"}"
                    }
                    refreshUsage()
                }
            }
        }
        btnRow.addView(saveKeysBtn)
        btnRow.addView(getKeyBtn)
        btnRow.addView(testOneBtn)
        btnRow.addView(testPoolBtn)
        keyEditorBlock.addView(HorizontalScrollView(act).apply {
            isHorizontalScrollBarEnabled = false
            addView(btnRow)
        })

        testStatusTv = TextView(act).apply {
            visibility = View.GONE
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setPadding(0, dp(8f), 0, 0)
        }
        keyEditorBlock.addView(testStatusTv)
        appendDividerRow(engineCard, keyEditorBlock)

        // Collapsible Advanced Model / URL section
        val advToggle = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = YueTheme.ripple(act, Color.TRANSPARENT, 0f, palette.isDark)
            setPadding(dp(16f), dp(12f), dp(16f), dp(12f))
        }
        val advCol = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        advCol.addView(YueTheme.text(act, act.getString(R.string.ai_advanced_toggle), 13.5f, palette.textPrimary, medium = true))
        advCol.addView(YueTheme.text(act, act.getString(R.string.ai_advanced_sub), 11.8f, palette.textSecondary))
        val advChevron = ImageView(act).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(act, YueIcons.CHEVRON_DOWN, palette.textSecondary, 16f))
        }
        advToggle.addView(advCol)
        advToggle.addView(advChevron, LinearLayout.LayoutParams(dp(20f), dp(20f)))
        appendDividerRow(engineCard, advToggle)

        advancedBox = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setPadding(dp(16f), 0, dp(16f), dp(14f))
        }
        customUrlInput = buildField("https://your-endpoint/v1").apply {
            setText(YueAiKeyStore.getCustomBaseUrl(act))
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8f)
            }
            onTextChangedAutoSave { raw ->
                YueAiKeyStore.setCustomBaseUrl(act, raw)
                refreshPoolSummary()
            }
        }
        customModelInput = buildField(act.getString(R.string.ai_custom_model_label)).apply {
            setText(YueAiKeyStore.getCustomModel(act))
            onTextChangedAutoSave { raw -> YueAiKeyStore.setCustomModel(act, raw) }
        }
        advancedBox.addView(customUrlInput)
        advancedBox.addView(customModelInput)
        engineCard.addView(advancedBox)
        advToggle.setOnClickListener {
            advancedOpen = !advancedOpen
            advancedBox.visibility = if (advancedOpen) View.VISIBLE else View.GONE
            advChevron.setImageDrawable(YueIcons.stroke(act, if (advancedOpen) YueIcons.CHEVRON_UP else YueIcons.CHEVRON_DOWN, palette.textSecondary, 16f))
        }
        listCol.addView(engineCard)

        // 2. Intelligence & Personality Card
        addSectionHeader(act.getString(R.string.ai_sec_intelligence))
        val intelCard = startCard()

        val tierBlock = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16f), dp(14f), dp(16f), dp(12f))
        }
        tierBlock.addView(YueTheme.text(act, act.getString(R.string.ai_tier_label), 13.5f, palette.textPrimary, medium = true))
        val tierRow = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
        val tierLabels = mapOf(
            AiModelTier.AUTO to act.getString(R.string.ai_tier_auto),
            AiModelTier.FAST to act.getString(R.string.ai_tier_fast),
            AiModelTier.SMART to act.getString(R.string.ai_tier_smart)
        )
        for (t in AiModelTier.entries) {
            val chip = buildChip(tierLabels[t] ?: t.id) {
                selectedTier = t
                YueAiKeyStore.setTier(act, t)
                refreshVisualState()
            }
            tierChips[t] = chip
            tierRow.addView(chip)
        }
        tierBlock.addView(HorizontalScrollView(act).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, dp(8f), 0, dp(6f))
            addView(tierRow)
        })
        tierDescTv = YueTheme.text(act, "", 12f, palette.textSecondary)
        tierBlock.addView(tierDescTv)
        appendDividerRow(intelCard, tierBlock)

        val personaBlock = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16f), dp(12f), dp(16f), dp(14f))
        }
        personaBlock.addView(YueTheme.text(act, act.getString(R.string.ai_persona_label), 13.5f, palette.textPrimary, medium = true))
        val personaRow = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
        val personaLabels = mapOf(
            AiPersona.A_YUE to act.getString(R.string.ai_persona_ayue),
            AiPersona.TICH_PHONG_DAO_SI to act.getString(R.string.ai_persona_daosi),
            AiPersona.SUMMARIZE_TRANSLATE to act.getString(R.string.ai_persona_summarize),
            AiPersona.CODING to act.getString(R.string.ai_persona_coding),
            AiPersona.CUSTOM to act.getString(R.string.ai_persona_custom)
        )
        for (ps in listOf(AiPersona.A_YUE, AiPersona.TICH_PHONG_DAO_SI, AiPersona.SUMMARIZE_TRANSLATE, AiPersona.CODING, AiPersona.CUSTOM)) {
            val chip = buildChip(personaLabels[ps] ?: ps.id) {
                selectedPersona = ps
                YueAiKeyStore.setPersona(act, ps)
                refreshVisualState()
            }
            personaChips[ps] = chip
            personaRow.addView(chip)
        }
        personaBlock.addView(HorizontalScrollView(act).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, dp(8f), 0, dp(4f))
            addView(personaRow)
        })
        personaDescTv = YueTheme.text(act, act.getString(R.string.ai_persona_ayue_desc), 12f, palette.textSecondary).apply {
            setPadding(0, dp(4f), 0, 0)
        }
        personaBlock.addView(personaDescTv)

        customPromptGroup = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(8f), 0, 0)
        }
        customPromptInput = buildField(act.getString(R.string.ai_custom_prompt_hint), minLines = 3).apply {
            setText(YueAiKeyStore.getCustomPrompt(act))
            onTextChangedAutoSave { raw -> YueAiKeyStore.setCustomPrompt(act, raw) }
        }
        customPromptGroup.addView(customPromptInput)
        customPromptGroup.addView(TextView(act).apply {
            text = act.getString(R.string.ai_save_settings)
            setTextColor(palette.accent)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTypeface(null, android.graphics.Typeface.BOLD)
            setPadding(0, dp(8f), 0, 0)
            setOnClickListener {
                persistFields()
                YueToast.show(act, act.getString(R.string.ai_saved_toast), YueToast.Kind.SUCCESS)
            }
        })
        personaBlock.addView(customPromptGroup)
        appendDividerRow(intelCard, personaBlock)

        val userNameBlock = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16f), dp(12f), dp(16f), dp(14f))
        }
        userNameBlock.addView(YueTheme.text(act, act.getString(R.string.ai_user_call_name_label), 13.5f, palette.textPrimary, medium = true))
        userNameBlock.addView(YueTheme.text(act, act.getString(R.string.ai_user_call_name_sub), 12f, palette.textSecondary).apply {
            setPadding(0, dp(2f), 0, 0)
        })
        userCallNameInput = buildField(act.getString(R.string.ai_user_call_name_hint)).apply {
            setText(YueAiKeyStore.getUserCallName(act).ifBlank { repo.getUserDisplayName() })
            onTextChangedAutoSave { raw ->
                YueAiKeyStore.setUserCallName(act, raw)
                if (raw.trim().isEmpty()) repo.clearStoredUserNames()
            }
        }
        userNameBlock.addView(userCallNameInput)
        appendDividerRow(intelCard, userNameBlock)
        listCol.addView(intelCard)

        // 3. Voice, Overlay & System Card
        addSectionHeader(act.getString(R.string.ai_sec_voice_system))
        val voiceCard = startCard()

        val voiceBlock = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16f), dp(14f), dp(16f), dp(10f))
        }
        voiceBlock.addView(YueTheme.text(act, act.getString(R.string.ai_voice_engine_label), 13.5f, palette.textPrimary, medium = true))
        val voiceRow = LinearLayout(act).apply { orientation = LinearLayout.HORIZONTAL }
        for ((engId, engLabel) in listOf(
            "device" to act.getString(R.string.ai_voice_engine_device),
            "edge" to act.getString(R.string.ai_voice_engine_edge)
        )) {
            val chip = buildChip(engLabel) {
                selectedVoiceEngine = engId
                YueAiKeyStore.setVoiceEngine(act, engId)
                refreshVisualState()
            }
            voiceChips[engId] = chip
            voiceRow.addView(chip)
        }
        voiceBlock.addView(HorizontalScrollView(act).apply {
            isHorizontalScrollBarEnabled = false
            setPadding(0, dp(8f), 0, 0)
            addView(voiceRow)
        })
        appendDividerRow(voiceCard, voiceBlock)

        appendDividerRow(
            voiceCard,
            buildSwitchRow(
                YueIcons.VOLUME,
                act.getString(R.string.ai_always_speak_text),
                act.getString(R.string.ai_always_speak_text_sub),
                YueAiKeyStore.isAlwaysSpeakTextReplies(act)
            ) { checked -> YueAiKeyStore.setAlwaysSpeakTextReplies(act, checked) }
        )
        appendDividerRow(
            voiceCard,
            buildSwitchRow(
                YueIcons.MIC,
                act.getString(R.string.ai_continuous_voice),
                "",
                YueAiKeyStore.isContinuousVoice(act)
            ) { checked -> YueAiKeyStore.setContinuousVoice(act, checked) }
        )
        appendDividerRow(
            voiceCard,
            buildSwitchRow(
                YueIcons.AI_SPARK,
                act.getString(R.string.ai_floating_overlay_toggle),
                "",
                YueAiKeyStore.isFloatingOverlayMode(act)
            ) { checked -> YueAiKeyStore.setFloatingOverlayMode(act, checked) }
        )
        appendDividerRow(
            voiceCard,
            buildSwitchRow(
                YueIcons.YUE_STAR,
                act.getString(R.string.ai_browser_fab_toggle),
                "",
                YueAiKeyStore.isBrowserFloatingButtonEnabled(act)
            ) { checked -> YueAiKeyStore.setBrowserFloatingButtonEnabled(act, checked) }
        )
        appendDividerRow(
            voiceCard,
            buildNavRow(
                YueIcons.EXTERNAL,
                act.getString(R.string.ai_pin_shortcut),
                act.getString(R.string.ai_pin_shortcut_sub)
            ) { pinAyueHomeShortcut(act) }
        )
        appendDividerRow(
            voiceCard,
            buildNavRow(
                YueIcons.SETTINGS,
                act.getString(R.string.ai_set_default_assistant),
                act.getString(R.string.ai_set_default_assistant_sub)
            ) { openDefaultAssistantSettings(act) }
        )
        val locGranted = YueWeatherHelper.hasLocationPermission(act)
        val locEnabled = YueWeatherHelper.isLocationServiceEnabled(act)
        val locOk = locGranted && locEnabled
        val locSubRes = when {
            !locGranted -> R.string.ai_location_perm_off
            !locEnabled -> R.string.ai_location_gps_off_sub
            else -> R.string.ai_location_perm_on
        }
        appendDividerRow(
            voiceCard,
            buildNavRow(
                if (locOk) YueIcons.CHECK_CIRCLE else YueIcons.WARN,
                act.getString(R.string.ai_location_perm_title),
                act.getString(locSubRes)
            ) {
                when {
                    !YueWeatherHelper.hasLocationPermission(act) -> {
                        val noRationale = !act.shouldShowRequestPermissionRationale(android.Manifest.permission.ACCESS_COARSE_LOCATION) &&
                            !act.shouldShowRequestPermissionRationale(android.Manifest.permission.ACCESS_FINE_LOCATION)
                        if (YueWeatherHelper.wasLocationPrompted(act) && noRationale) {
                            YueToast.show(act, act.getString(R.string.ai_location_open_settings_toast))
                            runCatching {
                                act.startActivity(
                                    Intent(
                                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                        Uri.fromParts("package", act.packageName, null)
                                    )
                                )
                            }
                        } else {
                            YueWeatherHelper.markLocationPrompted(act)
                            act.requestPermissions(
                                arrayOf(
                                    android.Manifest.permission.ACCESS_COARSE_LOCATION,
                                    android.Manifest.permission.ACCESS_FINE_LOCATION
                                ),
                                YueSettingsActivity.REQ_AI_LOCATION_PERM
                            )
                        }
                    }
                    !YueWeatherHelper.isLocationServiceEnabled(act) -> {
                        runCatching { act.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }
                    }
                    else -> {
                        YueToast.show(act, act.getString(R.string.ai_weather_relocating))
                        Thread {
                            YueWeatherHelper.refreshIfStale(act.applicationContext, forceRefresh = true)
                        }.start()
                    }
                }
            }
        )
        val assistActive = Settings.Secure.getString(act.contentResolver, "voice_interaction_service").orEmpty().contains(act.packageName)
        val assistStatus = act.getString(if (assistActive) R.string.ai_assist_status_on else R.string.ai_assist_status_off)
        appendDividerRow(
            voiceCard,
            buildNavRow(
                YueIcons.SHIELD,
                act.getString(R.string.ai_screen_context_perm),
                act.getString(R.string.ai_screen_context_perm_sub, assistStatus)
            ) { openDefaultAssistantSettings(act) }
        )
        listCol.addView(voiceCard)

        // 4. Memory & Skills Card (Clean modal sheets)
        addSectionHeader(act.getString(R.string.ai_sec_memory_skills))
        val msCard = startCard()
        val memCount = repo.listMemories().size
        val skillCount = repo.listSkills(32).size
        appendDividerRow(
            msCard,
            buildNavRow(
                YueIcons.BOOK_OPEN,
                act.getString(R.string.ai_memory_title),
                act.getString(R.string.ai_memory_count_sub, memCount)
            ) {
                YueAiDialogs.showMemoryManagerSheet(act, palette, repo) { onRefresh() }
            }
        )
        appendDividerRow(
            msCard,
            buildNavRow(
                YueIcons.CODE_SCRIPT,
                act.getString(R.string.ai_skills_title),
                act.getString(R.string.ai_skills_count_sub, skillCount)
            ) {
                YueAiDialogs.showSkillsManagerSheet(act, palette, repo) { onRefresh() }
            }
        )
        listCol.addView(msCard)

        refreshVisualState()
    }

    private fun openDefaultAssistantSettings(act: Activity) {
        val intents = listOf(
            Intent(Settings.ACTION_VOICE_INPUT_SETTINGS),
            Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS),
            Intent(Settings.ACTION_SETTINGS)
        )
        for (i in intents) {
            if (i.resolveActivity(act.packageManager) != null) {
                act.startActivity(i)
                return
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun pinAyueHomeShortcut(act: Activity) {
        val launchIntent = Intent(act, YueAiChatActivity::class.java).apply {
            action = Intent.ACTION_ASSIST
            putExtra(YueAiChatActivity.EXTRA_OVERLAY_MODE, true)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        val size = 192
        val bmp = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(bmp)
        val d = androidx.core.content.ContextCompat.getDrawable(act, R.drawable.ic_ayue_shortcut)
        if (d != null) {
            d.setBounds(0, 0, size, size)
            d.draw(c)
        }
        val label = act.getString(R.string.ai_shortcut_short)
        val longLabel = act.getString(R.string.ai_shortcut_long)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val sm = act.getSystemService(android.content.pm.ShortcutManager::class.java)
            if (sm != null && sm.isRequestPinShortcutSupported) {
                val info = android.content.pm.ShortcutInfo.Builder(act, "yue_ayue_home")
                    .setShortLabel(label)
                    .setLongLabel(longLabel)
                    .setIcon(android.graphics.drawable.Icon.createWithBitmap(bmp))
                    .setIntent(launchIntent)
                    .build()
                sm.requestPinShortcut(info, null)
                YueToast.show(act, act.getString(R.string.ai_pin_shortcut_done), YueToast.Kind.SUCCESS)
                return
            }
            YueToast.show(act, act.getString(R.string.ai_pin_shortcut_unsupported), YueToast.Kind.INFO)
        } else {
            val addIntent = Intent("com.android.launcher.action.INSTALL_SHORTCUT").apply {
                putExtra(Intent.EXTRA_SHORTCUT_INTENT, launchIntent)
                putExtra(Intent.EXTRA_SHORTCUT_NAME, label)
                putExtra(Intent.EXTRA_SHORTCUT_ICON, bmp)
            }
            act.sendBroadcast(addIntent)
            YueToast.show(act, act.getString(R.string.ai_pin_shortcut_done), YueToast.Kind.SUCCESS)
        }
    }
}
