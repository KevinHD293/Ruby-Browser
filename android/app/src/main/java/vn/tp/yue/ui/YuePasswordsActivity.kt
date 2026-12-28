package vn.tp.yue.ui

import android.app.Activity
import android.app.KeyguardManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import vn.tp.yue.R
import vn.tp.yue.core.WindowInsetsControllerCompat
import vn.tp.yue.data.YuePasswordVault
import vn.tp.yue.data.YuePrefsClient

class YuePasswordsActivity : Activity() {

    private lateinit var palette: YueTheme.Palette
    private lateinit var rootCol: LinearLayout
    private lateinit var listCol: LinearLayout
    private var cardsCol: LinearLayout? = null
    private var sessionUnlocked = false
    private var pendingRevealId: Long = -1L
    private var pendingActionAfterUnlock: (() -> Unit)? = null
    private var searchQuery: String = ""
    private var selectedDupPolicy = YuePasswordVault.DuplicatePolicy.SKIP_EXISTING
    private var activeSensitiveDialog: android.app.Dialog? = null

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(YueLocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
        palette = YueTheme.resolve(this, false)
        YueTheme.applySystemBars(this, palette)

        rootCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(palette.bg)
        }
        WindowInsetsControllerCompat.applySystemInsets(rootCol, applyTop = true, applyBottom = true)

        val addBtn = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = getString(R.string.passwords_add_title)
            setImageDrawable(YueIcons.stroke(this@YuePasswordsActivity, YueIcons.PLUS, palette.accent, 21f))
            background = YueTheme.ripple(this@YuePasswordsActivity, palette.accentSoft, 22f, palette.isDark)
            layoutParams = LinearLayout.LayoutParams(YueTheme.dp(this@YuePasswordsActivity, 44f), YueTheme.dp(this@YuePasswordsActivity, 44f))
            setOnClickListener { showAddOrEditLoginDialog() }
        }
        val clearBtn = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER
            contentDescription = getString(R.string.clear_all)
            setImageDrawable(YueIcons.stroke(this@YuePasswordsActivity, YueIcons.TRASH, palette.danger, 19f))
            background = YueTheme.ripple(this@YuePasswordsActivity, android.graphics.Color.TRANSPARENT, 22f, palette.isDark)
            layoutParams = LinearLayout.LayoutParams(YueTheme.dp(this@YuePasswordsActivity, 44f), YueTheme.dp(this@YuePasswordsActivity, 44f)).apply {
                marginStart = YueTheme.dp(this@YuePasswordsActivity, 4f)
            }
            setOnClickListener {
                if (YuePrefsClient.loadCredentials(this@YuePasswordsActivity).isEmpty()) {
                    YueToast.show(this@YuePasswordsActivity, getString(R.string.passwords_empty))
                    return@setOnClickListener
                }
                requestUnlockThenRunAction {
                    YueDialogs.showConfirm(
                        ctx = this@YuePasswordsActivity,
                        title = getString(R.string.passwords_clear_title),
                        message = "",
                        positiveText = getString(R.string.delete),
                        negativeText = getString(R.string.cancel),
                        iconPath = YueIcons.TRASH,
                        danger = true,
                        palette = palette,
                        onPositive = {
                            YuePrefsClient.clearCredentials(this@YuePasswordsActivity)
                            reloadList()
                        }
                    )
                }
            }
        }
        rootCol.addView(YueTheme.buildPageHeader(this, palette, getString(R.string.passwords_title), { finish() }, listOf(addBtn, clearBtn)))

        listCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val hPad = YueTheme.dp(this@YuePasswordsActivity, 16f)
            setPadding(hPad, YueTheme.dp(this@YuePasswordsActivity, 4f), hPad, YueTheme.dp(this@YuePasswordsActivity, 24f))
        }
        rootCol.addView(YueTheme.createScrollView(this, listCol, maxWidthDp = 960f), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(rootCol)
        reloadList()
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
        if (live != palette) {
            recreate()
            return
        }
        reloadList()
    }

    override fun onPause() {
        super.onPause()
        sessionUnlocked = false
        activeSensitiveDialog?.dismiss()
        activeSensitiveDialog = null
    }

    override fun onDestroy() {
        activeSensitiveDialog?.dismiss()
        activeSensitiveDialog = null
        super.onDestroy()
    }

    override fun onStop() {
        super.onStop()
        sessionUnlocked = false
    }

    @Suppress("DEPRECATION")
    private fun requestUnlockThenRunAction(action: () -> Unit) {
        if (sessionUnlocked) {
            action()
            return
        }
        val km = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        if (km != null && km.isDeviceSecure) {
            val intent = km.createConfirmDeviceCredentialIntent(
                getString(R.string.passwords_title),
                getString(R.string.passwords_unlock_desc)
            )
            if (intent == null) {
                YueToast.show(this, getString(R.string.passwords_auth_failed), YueToast.Kind.ERROR)
                return
            }
            pendingRevealId = -1L
            pendingActionAfterUnlock = action
            try {
                startActivityForResult(intent, REQ_CONFIRM_DEVICE)
            } catch (_: Exception) {
                pendingActionAfterUnlock = null
                YueToast.show(this, getString(R.string.passwords_auth_failed), YueToast.Kind.ERROR)
            }
            return
        }
        sessionUnlocked = true
        action()
    }

    @Suppress("DEPRECATION")
    private fun requestUnlockThenRun(credId: Long) {
        if (sessionUnlocked) {
            showCredentialDetail(credId)
            return
        }
        val km = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        if (km != null && km.isDeviceSecure) {
            val intent = km.createConfirmDeviceCredentialIntent(
                getString(R.string.passwords_title),
                getString(R.string.passwords_unlock_desc)
            )
            if (intent == null) {
                YueToast.show(this, getString(R.string.passwords_auth_failed), YueToast.Kind.ERROR)
                return
            }
            pendingRevealId = credId
            pendingActionAfterUnlock = null
            try {
                startActivityForResult(intent, REQ_CONFIRM_DEVICE)
            } catch (_: Exception) {
                pendingRevealId = -1L
                YueToast.show(this, getString(R.string.passwords_auth_failed), YueToast.Kind.ERROR)
            }
            return
        }
        sessionUnlocked = true
        showCredentialDetail(credId)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            REQ_CONFIRM_DEVICE -> {
                if (resultCode == RESULT_OK) {
                    sessionUnlocked = true
                    val id = pendingRevealId
                    val act = pendingActionAfterUnlock
                    pendingRevealId = -1L
                    pendingActionAfterUnlock = null
                    if (id > 0L) showCredentialDetail(id)
                    else act?.invoke()
                } else {
                    pendingRevealId = -1L
                    pendingActionAfterUnlock = null
                }
            }
            REQ_IMPORT_CSV -> if (resultCode == RESULT_OK) {
                val uri = data?.data ?: return
                handleCsvImport(uri)
            }
            REQ_EXPORT_CSV -> if (resultCode == RESULT_OK) {
                val uri = data?.data ?: return
                handleCsvExport(uri)
            }
        }
    }

    private fun showAddOrEditLoginDialog(
        existing: YuePrefsClient.CredentialEntry? = null,
        existingPlain: String = ""
    ) {
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val hostEt = YueDialogs.styledEditText(
            this, palette, getString(R.string.passwords_website_hint), existing?.host.orEmpty(),
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        )
        val userEt = YueDialogs.styledEditText(
            this, palette, getString(R.string.username_label), existing?.username.orEmpty(),
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
        )
        val passEt = YueDialogs.styledEditText(
            this, palette, getString(R.string.passwords_password_hint), existingPlain,
            inputType = InputType.TYPE_CLASS_TEXT or if (existing != null) InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD else InputType.TYPE_TEXT_VARIATION_PASSWORD
        )
        val lp = { bottomDp: Float ->
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = YueTheme.dp(this@YuePasswordsActivity, bottomDp)
            }
        }
        col.addView(hostEt, lp(8f))
        col.addView(userEt, lp(8f))
        col.addView(passEt, lp(8f))
        if (existing == null) hostEt.requestFocus() else passEt.requestFocus()

        val genBtn = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = YueTheme.ripple(this@YuePasswordsActivity, palette.accentSoft, 12f, palette.isDark)
            setPadding(YueTheme.dp(this@YuePasswordsActivity, 12f), YueTheme.dp(this@YuePasswordsActivity, 9f),
                YueTheme.dp(this@YuePasswordsActivity, 12f), YueTheme.dp(this@YuePasswordsActivity, 9f))
            addView(YueIcons.iconView(this@YuePasswordsActivity, YueIcons.FLASH, palette.accent, 15f, 20f))
            addView(YueTheme.text(this@YuePasswordsActivity, getString(R.string.passwords_generate_strong), 13f, palette.accent, medium = true).apply {
                setPadding(YueTheme.dp(this@YuePasswordsActivity, 6f), 0, 0, 0)
            })
            setOnClickListener {
                val strong = YuePasswordVault.generateStrongPassword(16)
                passEt.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                passEt.setText(strong)
                passEt.setSelection(strong.length)
            }
        }
        col.addView(genBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        activeSensitiveDialog?.dismiss()
        var dialogRef: android.app.Dialog? = null
        dialogRef = YueDialogs.showStyledDialog(
            ctx = this,
            palette = palette,
            title = getString(if (existing != null) R.string.passwords_edit_title else R.string.passwords_add_title),
            iconPath = YueIcons.KEY,
            body = col,
            actions = listOf(
                YueDialogs.DialogAction(getString(R.string.cancel), YueDialogs.ActionRole.SECONDARY),
                YueDialogs.DialogAction(getString(R.string.save), YueDialogs.ActionRole.PRIMARY, dismissOnClick = false) {
                    val host = hostEt.text?.toString()?.trim().orEmpty()
                    val user = userEt.text?.toString()?.trim().orEmpty()
                    val pass = passEt.text?.toString().orEmpty()
                    val oldHost = existing?.host?.lowercase()
                    val newHost = YuePasswordVault.extractCleanHost(host)
                    if (newHost.isEmpty() || user.isEmpty() || pass.isEmpty()) {
                        YueToast.show(this, getString(R.string.passwords_fields_required), YueToast.Kind.ERROR)
                        return@DialogAction
                    }
                    if (existing != null && (oldHost != newHost || existing.username != user)) {
                        YuePrefsClient.deleteCredential(this, existing.id)
                    }
                    val useBio = Build.VERSION.SDK_INT >= 28 &&
                        YuePrefsClient.getBool(this, YuePrefsClient.KEY_VAULT_BIOMETRIC_CRYPTO, false) &&
                        YuePasswordVault.isBiometricCryptoAvailable(this)
                    if (useBio) {
                        val encCipher = YuePasswordVault.prepareBiometricEncryptCipher()
                        if (encCipher != null) {
                            promptBiometricCipher(
                                title = getString(R.string.passwords_bio_crypto_title),
                                cipher = encCipher,
                                onSuccess = { unlocked ->
                                    if (YuePasswordVault.saveLogin(this, host, user, pass, unlocked)) {
                                        YueToast.show(this, getString(R.string.passwords_saved_ok), YueToast.Kind.SUCCESS)
                                        reloadList()
                                        dialogRef?.dismiss()
                                        activeSensitiveDialog = null
                                    }
                                }
                            )
                            return@DialogAction
                        }
                    }
                    if (YuePasswordVault.saveLogin(this, host, user, pass)) {
                        YueToast.show(this, getString(R.string.passwords_saved_ok), YueToast.Kind.SUCCESS)
                        reloadList()
                        dialogRef?.dismiss()
                        activeSensitiveDialog = null
                    }
                }
            )
        )
        activeSensitiveDialog = dialogRef
    }

    private fun launchCsvImport() {
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        body.addView(YueTheme.text(this, getString(R.string.passwords_import_guide_body), 13.5f, palette.textSecondary).apply {
            setLineSpacing(YueTheme.dpF(this@YuePasswordsActivity, 2f), 1.15f)
            setPadding(0, 0, 0, YueTheme.dp(this@YuePasswordsActivity, 12f))
        })

        val policyBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = YueTheme.rounded(palette.bg, 14f, this@YuePasswordsActivity, palette.divider, 0.8f)
            clipToOutline = true
        }
        fun renderPolicyOptions() {
            policyBox.removeAllViews()
            val opts = listOf(
                YuePasswordVault.DuplicatePolicy.SKIP_EXISTING to getString(R.string.passwords_dup_policy_skip),
                YuePasswordVault.DuplicatePolicy.OVERWRITE to getString(R.string.passwords_dup_policy_overwrite)
            )
            opts.forEachIndexed { idx, (pol, label) ->
                val selected = pol == selectedDupPolicy
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = YueTheme.ripple(this@YuePasswordsActivity, if (selected) palette.accentSoft else palette.bg, 0f, palette.isDark)
                    setPadding(YueTheme.dp(this@YuePasswordsActivity, 12f), YueTheme.dp(this@YuePasswordsActivity, 11f),
                        YueTheme.dp(this@YuePasswordsActivity, 12f), YueTheme.dp(this@YuePasswordsActivity, 11f))
                    setOnClickListener {
                        selectedDupPolicy = pol
                        renderPolicyOptions()
                    }
                }
                row.addView(YueIcons.iconView(
                    this,
                    if (selected) YueIcons.CHECK_CIRCLE else YueIcons.INFO,
                    if (selected) palette.accent else palette.textSecondary,
                    18f, 24f
                ))
                row.addView(YueTheme.text(this, label, 13.5f, if (selected) palette.accent else palette.textPrimary, medium = selected).apply {
                    setPadding(YueTheme.dp(this@YuePasswordsActivity, 8f), 0, 0, 0)
                }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                policyBox.addView(row)
                if (idx == 0) {
                    policyBox.addView(View(this).apply { setBackgroundColor(palette.divider) },
                        LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1))
                }
            }
        }
        renderPolicyOptions()
        body.addView(policyBox)

        YueDialogs.showStyledDialog(
            ctx = this,
            palette = palette,
            title = getString(R.string.passwords_import_guide_title),
            iconPath = YueIcons.IMPORT,
            body = body,
            actions = listOf(
                YueDialogs.DialogAction(getString(R.string.cancel), YueDialogs.ActionRole.SECONDARY),
                YueDialogs.DialogAction(getString(R.string.passwords_choose_file), YueDialogs.ActionRole.PRIMARY) {
                    val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "*/*"
                        putExtra(
                            Intent.EXTRA_MIME_TYPES,
                            arrayOf(
                                "text/csv",
                                "text/comma-separated-values",
                                "application/csv",
                                "application/json",
                                "text/json",
                                "text/xml",
                                "application/xml",
                                "text/plain"
                            )
                        )
                    }
                    try {
                        startActivityForResult(intent, REQ_IMPORT_CSV)
                    } catch (_: Exception) {
                    }
                }
            )
        )
    }

    private fun handleCsvImport(uri: Uri) {
        val prog = YueDialogs.showProgress(this, getString(R.string.passwords_importing), YueIcons.IMPORT, palette)
        val policy = selectedDupPolicy
        Thread {
            var tooLarge = false
            val text = try {
                contentResolver.openInputStream(uri)?.use { stream ->
                    val maxBytes = 6 * 1024 * 1024
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(16 * 1024)
                    var total = 0
                    while (true) {
                        val n = stream.read(buf)
                        if (n <= 0) break
                        total += n
                        if (total > maxBytes) {
                            tooLarge = true
                            return@use ""
                        }
                        out.write(buf, 0, n)
                    }
                    String(out.toByteArray(), Charsets.UTF_8)
                }.orEmpty()
            } catch (_: Exception) {
                ""
            }
            if (tooLarge) {
                runOnUiThread {
                    prog.dismiss()
                    if (!isFinishing && !isDestroyed) {
                        YueToast.show(this, getString(R.string.passwords_import_too_large), YueToast.Kind.ERROR)
                    }
                }
                return@Thread
            }
            val result = if (text.isNotEmpty()) {
                YuePasswordVault.importThirdPartyFile(this, text, policy) { pct ->
                    runOnUiThread { prog.update(pct) }
                }
            } else {
                YuePasswordVault.CsvImportResult(0, 0)
            }
            runOnUiThread {
                prog.dismiss()
                if (!isFinishing && !isDestroyed) {
                    if (result.errorCode == 1) {
                        YueDialogs.showConfirm(
                            ctx = this,
                            title = getString(R.string.passwords_import_guide_title),
                            message = getString(R.string.passwords_import_encrypted_json),
                            positiveText = getString(R.string.done),
                            negativeText = getString(R.string.cancel),
                            iconPath = YueIcons.WARN,
                            palette = palette,
                            onPositive = {}
                        )
                    } else {
                        val msg = if (result.imported > 0) {
                            getString(R.string.passwords_import_result, result.imported, result.skipped)
                        } else {
                            getString(R.string.passwords_import_empty)
                        }
                        YueToast.show(this, msg, long = true)
                    }
                    reloadList()
                }
            }
        }.start()
    }

    private fun requestExportWithUnlock() {
        val items = YuePrefsClient.loadCredentials(this)
        if (items.isEmpty()) {
            YueToast.show(this, getString(R.string.passwords_empty))
            return
        }
        requestUnlockThenRunAction {
            YueDialogs.showConfirm(
                ctx = this,
                title = getString(R.string.passwords_export_csv),
                message = getString(R.string.passwords_export_warn),
                positiveText = getString(R.string.passwords_export_csv),
                negativeText = getString(R.string.cancel),
                iconPath = YueIcons.EXPORT,
                danger = true,
                palette = palette,
                onPositive = {
                    val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                        addCategory(Intent.CATEGORY_OPENABLE)
                        type = "text/csv"
                        putExtra(Intent.EXTRA_TITLE, "Ruby passwords.csv")
                    }
                    try {
                        startActivityForResult(intent, REQ_EXPORT_CSV)
                    } catch (_: Exception) {
                    }
                }
            )
        }
    }

    private fun handleCsvExport(uri: Uri) {
        Thread {
            val (count, csv) = YuePasswordVault.exportCsv(this)
            val ok = try {
                contentResolver.openOutputStream(uri)?.use { out ->
                    out.write(csv.toByteArray(Charsets.UTF_8))
                }
                true
            } catch (_: Exception) {
                false
            }
            runOnUiThread {
                if (!isFinishing && !isDestroyed && ok) {
                    YueToast.show(this, getString(R.string.passwords_export_done, count), YueToast.Kind.SUCCESS)
                }
            }
        }.start()
    }

    private fun openSystemAutofillSettings() {
        try {
            startActivity(Intent(Settings.ACTION_SETTINGS))
            YueToast.show(this, getString(R.string.passwords_autofill_unavailable), long = true)
        } catch (_: Exception) {
            YueToast.show(this, getString(R.string.passwords_autofill_unavailable))
        }
    }

    private fun promptBiometricCipher(
        title: String,
        cipher: javax.crypto.Cipher,
        onSuccess: (javax.crypto.Cipher) -> Unit
    ) {
        if (Build.VERSION.SDK_INT < 28) {
            YueToast.show(this, getString(R.string.passwords_auth_failed), YueToast.Kind.ERROR)
            return
        }
        val builder = android.hardware.biometrics.BiometricPrompt.Builder(this)
            .setTitle(title)
            .setSubtitle(getString(R.string.passwords_unlock_desc))
        if (Build.VERSION.SDK_INT >= 30) {
            builder.setAllowedAuthenticators(
                android.hardware.biometrics.BiometricManager.Authenticators.BIOMETRIC_STRONG or
                    android.hardware.biometrics.BiometricManager.Authenticators.DEVICE_CREDENTIAL
            )
        } else {
            builder.setNegativeButton(getString(R.string.cancel), mainExecutor) { _, _ -> }
        }
        val ok = runCatching {
            builder.build().authenticate(
                android.hardware.biometrics.BiometricPrompt.CryptoObject(cipher),
                android.os.CancellationSignal(),
                mainExecutor,
                object : android.hardware.biometrics.BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(result: android.hardware.biometrics.BiometricPrompt.AuthenticationResult) {
                        val unlocked = result.cryptoObject?.cipher ?: return
                        onSuccess(unlocked)
                    }
                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                        YueToast.show(this@YuePasswordsActivity, getString(R.string.passwords_auth_failed), YueToast.Kind.ERROR)
                    }
                }
            )
        }.isSuccess
        if (!ok) {
            YueToast.show(this, getString(R.string.passwords_auth_failed), YueToast.Kind.ERROR)
        }
    }

    private fun showCredentialDetail(credId: Long) {
        val entry = YuePrefsClient.loadCredentials(this).firstOrNull { it.id == credId } ?: return
        if (Build.VERSION.SDK_INT >= 28 && entry.passwordEnc.startsWith("v3:")) {
            val decCipher = YuePasswordVault.prepareBiometricDecryptCipher(entry)
            if (decCipher != null) {
                promptBiometricCipher(entry.host, decCipher) { unlocked ->
                    showCredentialDetailWithPlain(entry, YuePasswordVault.decryptEntry(entry, unlocked))
                }
                return
            }
            YueToast.show(this, getString(R.string.passwords_auth_failed), YueToast.Kind.ERROR)
            return
        }
        showCredentialDetailWithPlain(entry, YuePasswordVault.decryptEntry(entry))
    }

    private fun showCredentialDetailWithPlain(entry: YuePrefsClient.CredentialEntry, plain: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager

        fun copyText(label: String, value: String, sensitive: Boolean) {
            val clip = ClipData.newPlainText(label, value)
            if (sensitive && Build.VERSION.SDK_INT >= 33) {
                clip.description.extras = android.os.PersistableBundle().apply {
                    putBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE, true)
                }
            }
            cm?.setPrimaryClip(clip)
            YueToast.show(this, getString(R.string.copied_article), YueToast.Kind.SUCCESS)
        }

        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val infoBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = YueTheme.rounded(palette.bg, 14f, this@YuePasswordsActivity, palette.divider, 0.8f)
            setPadding(YueTheme.dp(this@YuePasswordsActivity, 12f), YueTheme.dp(this@YuePasswordsActivity, 10f),
                YueTheme.dp(this@YuePasswordsActivity, 12f), YueTheme.dp(this@YuePasswordsActivity, 10f))
        }
        infoBox.addView(YueTheme.text(this, getString(R.string.username_label), 11.5f, palette.textSecondary))
        infoBox.addView(YueTheme.text(this, entry.username, 14.5f, palette.textPrimary, medium = true).apply {
            setTextIsSelectable(true)
            setPadding(0, YueTheme.dp(this@YuePasswordsActivity, 2f), 0, YueTheme.dp(this@YuePasswordsActivity, 10f))
        })
        infoBox.addView(YueTheme.text(this, getString(R.string.password_label), 11.5f, palette.textSecondary))
        infoBox.addView(YueTheme.text(this, plain, 14.5f, palette.textPrimary, medium = true).apply {
            setTextIsSelectable(true)
            setPadding(0, YueTheme.dp(this@YuePasswordsActivity, 2f), 0, 0)
        })
        body.addView(infoBox, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = YueTheme.dp(this@YuePasswordsActivity, 10f)
        })

        val copyRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fun makeCopyPill(iconPath: String, label: String, onClick: () -> Unit): LinearLayout {
            return LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                background = YueTheme.ripple(this@YuePasswordsActivity, palette.accentSoft, 12f, palette.isDark)
                setPadding(YueTheme.dp(this@YuePasswordsActivity, 10f), YueTheme.dp(this@YuePasswordsActivity, 9f),
                    YueTheme.dp(this@YuePasswordsActivity, 10f), YueTheme.dp(this@YuePasswordsActivity, 9f))
                addView(YueIcons.iconView(this@YuePasswordsActivity, iconPath, palette.accent, 15f, 18f))
                addView(YueTheme.text(this@YuePasswordsActivity, label, 12.5f, palette.accent, medium = true).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                    setPadding(YueTheme.dp(this@YuePasswordsActivity, 5f), 0, 0, 0)
                })
                setOnClickListener { onClick() }
            }
        }
        copyRow.addView(makeCopyPill(YueIcons.PERSON, getString(R.string.passwords_copy_user)) {
            copyText(entry.host, entry.username, false)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            marginEnd = YueTheme.dp(this@YuePasswordsActivity, 8f)
        })
        copyRow.addView(makeCopyPill(YueIcons.COPY, getString(R.string.copy_password)) {
            copyText(entry.host, plain, true)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        body.addView(copyRow)

        activeSensitiveDialog?.dismiss()
        activeSensitiveDialog = YueDialogs.showStyledDialog(
            ctx = this,
            palette = palette,
            title = entry.host,
            iconPath = YueIcons.KEY,
            body = body,
            actions = listOf(
                YueDialogs.DialogAction(getString(R.string.delete), YueDialogs.ActionRole.DANGER) {
                    YuePrefsClient.deleteCredential(this, entry.id)
                    reloadList()
                },
                YueDialogs.DialogAction(getString(R.string.passwords_edit_title), YueDialogs.ActionRole.SECONDARY) {
                    showAddOrEditLoginDialog(entry, plain)
                },
                YueDialogs.DialogAction(getString(R.string.close), YueDialogs.ActionRole.PRIMARY)
            )
        )
    }

    private fun autofillModeLabel(mode: Int): String = when (mode) {
        YuePasswordVault.AUTOFILL_YUE_ONLY -> getString(R.string.passwords_mode_yue)
        YuePasswordVault.AUTOFILL_THIRD_PARTY_ONLY -> getString(R.string.passwords_mode_third_party)
        else -> getString(R.string.passwords_mode_hybrid)
    }

    private fun reloadList() {
        listCol.removeAllViews()

        val bannerCard = LinearLayout(this).apply {
            background = YueTheme.rounded(YueTheme.settingsCard(palette), 20f, this@YuePasswordsActivity)
            clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = YueTheme.dp(this@YuePasswordsActivity, 10f)
            }
            addView(View(this@YuePasswordsActivity).apply {
                background = YueIllustrations.heroIllustration(this@YuePasswordsActivity, YueIllustrations.HeroType.PASSWORDS, palette)
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, YueTheme.dp(this@YuePasswordsActivity, 104f)))
        }
        listCol.addView(bannerCard)

        // 3-Mode Autofill & Save Selector Card
        val curMode = YuePasswordVault.getAutofillMode(this)
        val modeCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = YueTheme.ripple(this@YuePasswordsActivity, palette.surface, 20f, palette.isDark)
            clipToOutline = true
            setPadding(YueTheme.dp(this@YuePasswordsActivity, 14f), YueTheme.dp(this@YuePasswordsActivity, 12f),
                YueTheme.dp(this@YuePasswordsActivity, 12f), YueTheme.dp(this@YuePasswordsActivity, 12f))
            setOnClickListener {
                val opts = listOf(
                    getString(R.string.passwords_mode_yue),
                    getString(R.string.passwords_mode_hybrid),
                    getString(R.string.passwords_mode_third_party)
                )
                YueDialogs.showSingleChoice(
                    ctx = this@YuePasswordsActivity,
                    title = getString(R.string.passwords_mode_title),
                    options = opts,
                    selectedIndex = curMode,
                    iconPath = YueIcons.KEY,
                    palette = palette
                ) { which ->
                    YuePasswordVault.setAutofillMode(this@YuePasswordsActivity, which)
                    reloadList()
                }
            }
        }
        modeCard.addView(YueIcons.iconView(this, YueIcons.KEY, palette.accent, 19f, 30f))
        val mCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(YueTheme.dp(this@YuePasswordsActivity, 10f), 0, YueTheme.dp(this@YuePasswordsActivity, 6f), 0)
        }
        mCol.addView(YueTheme.text(this, getString(R.string.passwords_mode_title), 14.5f, palette.textPrimary, medium = true))
        mCol.addView(YueTheme.text(this, autofillModeLabel(curMode), 12f, palette.accent))
        modeCard.addView(mCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        modeCard.addView(YueIcons.iconView(this, YueIcons.CHEVRON_RIGHT, palette.textSecondary, 16f, 24f))
        listCol.addView(modeCard, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = YueTheme.dp(this@YuePasswordsActivity, 10f)
        })

        if (Build.VERSION.SDK_INT >= 28 && YuePasswordVault.isBiometricCryptoAvailable(this)) {
            val bioOn = YuePrefsClient.getBool(this, YuePrefsClient.KEY_VAULT_BIOMETRIC_CRYPTO, false)
            val bioCard = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = YueTheme.rounded(palette.surface, 20f, this@YuePasswordsActivity)
                setPadding(YueTheme.dp(this@YuePasswordsActivity, 14f), YueTheme.dp(this@YuePasswordsActivity, 10f),
                    YueTheme.dp(this@YuePasswordsActivity, 12f), YueTheme.dp(this@YuePasswordsActivity, 10f))
            }
            bioCard.addView(YueIcons.iconView(this, YueIcons.SHIELD, palette.accent, 18f, 28f))
            val bCol = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(YueTheme.dp(this@YuePasswordsActivity, 10f), 0, YueTheme.dp(this@YuePasswordsActivity, 8f), 0)
                addView(YueTheme.text(this@YuePasswordsActivity, getString(R.string.passwords_bio_crypto_title), 13.5f, palette.textPrimary, medium = true))
                addView(YueTheme.text(this@YuePasswordsActivity, getString(R.string.passwords_bio_crypto_desc), 11.5f, palette.textSecondary))
            }
            bioCard.addView(bCol, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            val bioSw = android.widget.Switch(this).apply {
                isChecked = bioOn
                YueTheme.tintSwitch(this, palette)
                setOnCheckedChangeListener { _, checked ->
                    YuePrefsClient.putBool(this@YuePasswordsActivity, YuePrefsClient.KEY_VAULT_BIOMETRIC_CRYPTO, checked)
                    YueToast.show(
                        this@YuePasswordsActivity,
                        getString(if (checked) R.string.passwords_bio_crypto_enabled else R.string.passwords_bio_crypto_disabled),
                        YueToast.Kind.SUCCESS
                    )
                }
            }
            bioCard.addView(bioSw)
            listCol.addView(bioCard, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = YueTheme.dp(this@YuePasswordsActivity, 10f)
            })
        }

        // 3rd-party Import / Export / System Autofill card
        val toolsCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = YueTheme.rounded(palette.surface, 20f, this@YuePasswordsActivity)
            clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = YueTheme.dp(this@YuePasswordsActivity, 12f)
            }
        }
        fun addToolActionRow(iconPath: String, title: String, sub: String, addDivider: Boolean, onClick: () -> Unit) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = YueTheme.ripple(this@YuePasswordsActivity, palette.surface, 0f, palette.isDark)
                setPadding(YueTheme.dp(this@YuePasswordsActivity, 14f), YueTheme.dp(this@YuePasswordsActivity, 12f),
                    YueTheme.dp(this@YuePasswordsActivity, 12f), YueTheme.dp(this@YuePasswordsActivity, 12f))
                setOnClickListener { onClick() }
            }
            row.addView(YueIcons.iconView(this, iconPath, palette.accent, 19f, 30f))
            val tc = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(YueTheme.dp(this@YuePasswordsActivity, 10f), 0, YueTheme.dp(this@YuePasswordsActivity, 6f), 0)
            }
            tc.addView(YueTheme.text(this, title, 14.5f, palette.textPrimary, medium = true))
            if (sub.isNotEmpty()) {
                tc.addView(YueTheme.text(this, sub, 12f, palette.textSecondary))
            }
            row.addView(tc, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            row.addView(YueIcons.iconView(this, YueIcons.CHEVRON_RIGHT, palette.textSecondary, 16f, 24f))
            toolsCard.addView(row)
            if (addDivider) {
                toolsCard.addView(View(this).apply { setBackgroundColor(palette.divider) },
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply {
                        marginStart = YueTheme.dp(this@YuePasswordsActivity, 54f)
                    })
            }
        }
        addToolActionRow(YueIcons.IMPORT, getString(R.string.passwords_import_csv), getString(R.string.passwords_import_desc), true) {
            launchCsvImport()
        }
        addToolActionRow(YueIcons.EXPORT, getString(R.string.passwords_export_csv), "", true) {
            requestExportWithUnlock()
        }
        addToolActionRow(YueIcons.SLIDERS, getString(R.string.passwords_autofill_service), getString(R.string.passwords_autofill_service_desc), false) {
            openSystemAutofillSettings()
        }
        listCol.addView(toolsCard)

        val allItems = YuePrefsClient.loadCredentials(this)
        if (allItems.isNotEmpty()) {
            val (searchRow, _) = YueTheme.buildSearchBar(this, palette, getString(R.string.passwords_search_hint), searchQuery) { q ->
                searchQuery = q.trim()
                renderFilteredCards(allItems)
            }
            (searchRow.layoutParams as? LinearLayout.LayoutParams)?.apply {
                leftMargin = 0
                rightMargin = 0
                bottomMargin = YueTheme.dp(this@YuePasswordsActivity, 10f)
            }
            listCol.addView(searchRow)
        }

        val container = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        cardsCol = container
        listCol.addView(container)
        renderFilteredCards(allItems)
    }

    private fun renderFilteredCards(allItems: List<YuePrefsClient.CredentialEntry>) {
        val container = cardsCol ?: return
        container.removeAllViews()
        val q = searchQuery.lowercase()
        val filtered = if (q.isEmpty()) allItems else allItems.filter {
            it.host.lowercase().contains(q) || it.username.lowercase().contains(q)
        }
        if (filtered.isEmpty()) {
            val emptyBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                background = YueTheme.rounded(YueTheme.settingsCard(palette), 20f, this@YuePasswordsActivity)
                setPadding(YueTheme.dp(this@YuePasswordsActivity, 20f), YueTheme.dp(this@YuePasswordsActivity, 22f), YueTheme.dp(this@YuePasswordsActivity, 20f), YueTheme.dp(this@YuePasswordsActivity, 26f))
            }
            emptyBox.addView(View(this).apply {
                background = YueIllustrations.heroIllustration(this@YuePasswordsActivity, YueIllustrations.HeroType.PASSWORDS, palette)
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, YueTheme.dp(this, 96f)))
            val emptyMsg = if (allItems.isNotEmpty() && q.isNotEmpty()) getString(R.string.search_no_results) else getString(R.string.passwords_empty)
            emptyBox.addView(YueTheme.text(this, emptyMsg, 14f, palette.textSecondary).apply {
                gravity = Gravity.CENTER
                setPadding(0, YueTheme.dp(this@YuePasswordsActivity, 10f), 0, 0)
            })
            container.addView(emptyBox)
            return
        }

        val cards = ArrayList<View>(filtered.size)
        for (item in filtered) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = YueTheme.ripple(this@YuePasswordsActivity, palette.surface, 14f, palette.isDark)
                setPadding(YueTheme.dp(this@YuePasswordsActivity, 14f), YueTheme.dp(this@YuePasswordsActivity, 12f), YueTheme.dp(this@YuePasswordsActivity, 12f), YueTheme.dp(this@YuePasswordsActivity, 12f))
                setOnClickListener { requestUnlockThenRun(item.id) }
            }
            card.addView(YueIcons.iconView(this, YueIcons.KEY, palette.accent, 19f, 30f))
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(YueTheme.dp(this@YuePasswordsActivity, 10f), 0, 0, 0)
            }
            col.addView(YueTheme.text(this, item.host, 14.5f, palette.textPrimary, medium = true).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            col.addView(YueTheme.text(this, item.username, 12.5f, palette.textSecondary).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            })
            card.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            card.addView(YueIcons.iconView(this, YueIcons.CHEVRON_RIGHT, palette.textSecondary, 16f, 24f))
            cards.add(card)
        }
        val cols = if (YueTheme.isWideScreen(this)) 2 else 1
        val gap = YueTheme.dp(this, 10f)
        if (cols <= 1) {
            for (c in cards) {
                container.addView(c, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = YueTheme.dp(this@YuePasswordsActivity, 8f)
                })
            }
        } else {
            var idx = 0
            while (idx < cards.size) {
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        bottomMargin = gap
                    }
                }
                val rowCount = minOf(cols, cards.size - idx)
                val cardHeight = if (rowCount == 1) LinearLayout.LayoutParams.WRAP_CONTENT else LinearLayout.LayoutParams.MATCH_PARENT
                val spacerHeight = if (rowCount == 1) 1 else LinearLayout.LayoutParams.MATCH_PARENT
                for (c in 0 until cols) {
                    if (idx + c < cards.size) {
                        row.addView(cards[idx + c], LinearLayout.LayoutParams(0, cardHeight, 1f).apply {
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
                container.addView(row)
                idx += cols
            }
        }
    }

    companion object {
        private const val REQ_CONFIRM_DEVICE = 4901
        private const val REQ_IMPORT_CSV = 4902
        private const val REQ_EXPORT_CSV = 4903
    }
}
