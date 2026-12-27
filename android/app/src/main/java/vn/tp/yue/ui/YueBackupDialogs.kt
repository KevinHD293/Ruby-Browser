package vn.tp.yue.ui

import android.content.Context
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import vn.tp.yue.R
import vn.tp.yue.data.YueBackupManager

/**
 * Theme-matched dialogs for selective Backup & Restore (`yue_backup_v2` JSON & encrypted `.yuebak`).
 */
internal object YueBackupDialogs {

    fun showExportDialog(
        ctx: Context,
        palette: YueTheme.Palette,
        counts: YueBackupManager.CurrentCounts,
        onConfirm: (YueBackupManager.BackupOptions) -> Unit
    ) {
        val body = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(ctx).apply {
            isVerticalScrollBarEnabled = false
            addView(body)
        }

        val cbSettings = check(ctx, palette, ctx.getString(R.string.backup_cat_settings), true)
        val cbAiSettings = check(ctx, palette, ctx.getString(R.string.backup_cat_ai_settings), true)
        val cbBookmarks = check(ctx, palette, ctx.getString(R.string.backup_cat_bookmarks, counts.bookmarks), true)
        val cbSites = check(ctx, palette, ctx.getString(R.string.backup_cat_sites_rules), true)
        val cbExt = check(ctx, palette, ctx.getString(R.string.backup_cat_extensions, counts.extensions), true)
        val cbAiData = check(ctx, palette, ctx.getString(R.string.backup_cat_ai_data, counts.aiData), true)
        val cbHistory = check(ctx, palette, ctx.getString(R.string.backup_cat_history, counts.history), false)
        val cbAiChats = check(ctx, palette, ctx.getString(R.string.backup_cat_ai_chats, counts.aiChats), false)
        val cbTabs = check(ctx, palette, ctx.getString(R.string.backup_cat_tabs, counts.tabs), false)

        listOf(cbSettings, cbAiSettings, cbBookmarks, cbSites, cbExt, cbAiData, cbHistory, cbAiChats, cbTabs)
            .forEach { body.addView(it) }

        val divider = View(ctx).apply {
            setBackgroundColor(palette.divider)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1).apply {
                topMargin = YueTheme.dp(ctx, 8f)
                bottomMargin = YueTheme.dp(ctx, 8f)
            }
        }
        body.addView(divider)

        val encRow = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, YueTheme.dp(ctx, 4f), 0, YueTheme.dp(ctx, 4f))
        }
        encRow.addView(
            YueTheme.text(ctx, ctx.getString(R.string.backup_encrypt_toggle), 13.5f, palette.textPrimary, medium = true),
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        val encSwitch = Switch(ctx).apply { isChecked = false }
        encRow.addView(encSwitch)
        body.addView(encRow)

        val encBox = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        val pw1 = YueDialogs.styledEditText(
            ctx, palette,
            ctx.getString(R.string.backup_password_hint),
            "",
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        )
        val pw2 = YueDialogs.styledEditText(
            ctx, palette,
            ctx.getString(R.string.backup_password_confirm_hint),
            "",
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        )
        encBox.addView(pw1, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = YueTheme.dp(ctx, 6f)
            bottomMargin = YueTheme.dp(ctx, 6f)
        })
        encBox.addView(pw2, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = YueTheme.dp(ctx, 6f)
        })
        val cbApiKeys = check(ctx, palette, ctx.getString(R.string.backup_cat_api_keys), false)
        val cbCookies = check(ctx, palette, ctx.getString(R.string.backup_cat_cookies), false)
        val cookieNote = YueTheme.text(ctx, ctx.getString(R.string.backup_cookie_warn), 11.5f, palette.textSecondary).apply {
            setPadding(YueTheme.dp(ctx, 6f), 0, YueTheme.dp(ctx, 6f), YueTheme.dp(ctx, 4f))
        }
        encBox.addView(cbApiKeys)
        encBox.addView(cbCookies)
        encBox.addView(cookieNote)
        body.addView(encBox)

        val plainNote = YueTheme.text(ctx, ctx.getString(R.string.backup_plain_note), 11.5f, palette.textSecondary).apply {
            setPadding(0, YueTheme.dp(ctx, 4f), 0, 0)
        }
        body.addView(plainNote)

        encSwitch.setOnCheckedChangeListener { _, on ->
            encBox.visibility = if (on) View.VISIBLE else View.GONE
            plainNote.visibility = if (on) View.GONE else View.VISIBLE
            if (!on) {
                cbApiKeys.isChecked = false
                cbCookies.isChecked = false
            }
        }

        YueDialogs.showStyledDialog(
            ctx = ctx,
            palette = palette,
            title = ctx.getString(R.string.backup_export_title),
            subtitle = ctx.getString(R.string.backup_pick_subtitle),
            iconPath = YueIcons.BACKUP,
            body = scroll,
            actions = listOf(
                YueDialogs.DialogAction(ctx.getString(R.string.cancel), YueDialogs.ActionRole.SECONDARY),
                YueDialogs.DialogAction(ctx.getString(R.string.backup_choose_save), YueDialogs.ActionRole.PRIMARY, dismissOnClick = true) {
                    val enc = encSwitch.isChecked
                    val p1 = pw1.text?.toString().orEmpty()
                    val p2 = pw2.text?.toString().orEmpty()
                    if (enc) {
                        if (p1.length < YueBackupManager.MIN_PASSWORD_LEN) {
                            YueToast.show(ctx, ctx.getString(R.string.backup_password_short, YueBackupManager.MIN_PASSWORD_LEN), YueToast.Kind.ERROR)
                            return@DialogAction
                        }
                        if (p1 != p2) {
                            YueToast.show(ctx, ctx.getString(R.string.backup_password_mismatch), YueToast.Kind.ERROR)
                            return@DialogAction
                        }
                    }
                    val opts = YueBackupManager.BackupOptions(
                        includeSettings = cbSettings.isChecked,
                        includeAiSettings = cbAiSettings.isChecked,
                        includeBookmarks = cbBookmarks.isChecked,
                        includeSitesAndRules = cbSites.isChecked,
                        includeExtensions = cbExt.isChecked,
                        includeAiData = cbAiData.isChecked,
                        includeHistory = cbHistory.isChecked,
                        includeAiChats = cbAiChats.isChecked,
                        includeTabs = cbTabs.isChecked,
                        includeApiKeys = enc && cbApiKeys.isChecked,
                        includeCookies = enc && cbCookies.isChecked,
                        encryptPassword = if (enc) p1 else null
                    )
                    val anyPicked = opts.includeSettings || opts.includeAiSettings || opts.includeBookmarks ||
                        opts.includeSitesAndRules || opts.includeExtensions || opts.includeAiData ||
                        opts.includeHistory || opts.includeAiChats || opts.includeTabs ||
                        opts.includeApiKeys || opts.includeCookies
                    if (!anyPicked) {
                        YueToast.show(ctx, ctx.getString(R.string.backup_pick_none), YueToast.Kind.ERROR)
                        return@DialogAction
                    }
                    onConfirm(opts)
                }
            )
        )
    }

    fun showPasswordPrompt(
        ctx: Context,
        palette: YueTheme.Palette,
        onSubmit: (String) -> Unit
    ) {
        val et = YueDialogs.styledEditText(
            ctx, palette,
            ctx.getString(R.string.backup_password_hint),
            "",
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        ).apply { requestFocus() }
        YueDialogs.showStyledDialog(
            ctx = ctx,
            palette = palette,
            title = ctx.getString(R.string.backup_unlock_title),
            subtitle = ctx.getString(R.string.backup_unlock_sub),
            iconPath = YueIcons.LOCK,
            body = et,
            actions = listOf(
                YueDialogs.DialogAction(ctx.getString(R.string.cancel), YueDialogs.ActionRole.SECONDARY),
                YueDialogs.DialogAction(ctx.getString(R.string.backup_unlock_btn), YueDialogs.ActionRole.PRIMARY) {
                    val pw = et.text?.toString().orEmpty()
                    if (pw.isNotEmpty()) onSubmit(pw)
                }
            )
        )
    }

    fun showRestorePreviewDialog(
        ctx: Context,
        palette: YueTheme.Palette,
        preview: YueBackupManager.BackupPreview,
        onConfirm: (YueBackupManager.BackupOptions) -> Unit
    ) {
        val body = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(ctx).apply {
            isVerticalScrollBarEnabled = false
            addView(body)
        }

        val cbSettings = if (preview.hasSettings) check(ctx, palette, ctx.getString(R.string.backup_cat_settings) + " (${preview.settingsCount})", true).also { body.addView(it) } else null
        val cbAiSettings = if (preview.hasAiSettings) check(ctx, palette, ctx.getString(R.string.backup_cat_ai_settings), true).also { body.addView(it) } else null
        val cbBookmarks = if (preview.bookmarksCount > 0 || preview.foldersCount > 0 || preview.shortcutsCount > 0) {
            check(ctx, palette, ctx.getString(R.string.backup_cat_bookmarks, preview.bookmarksCount), true).also { body.addView(it) }
        } else null
        val cbSites = if (preview.siteRulesCount > 0) check(ctx, palette, ctx.getString(R.string.backup_cat_sites_rules), true).also { body.addView(it) } else null
        val cbMerge = if (cbSites != null) check(ctx, palette, ctx.getString(R.string.backup_merge_rules), true).also { body.addView(it) } else null
        val cbExt = if (preview.extensionsCount > 0) check(ctx, palette, ctx.getString(R.string.backup_cat_extensions, preview.extensionsCount), true).also { body.addView(it) } else null
        val aiDataTotal = preview.macrosCount + preview.aiMemoriesCount + preview.aiSkillsCount + preview.aiRemindersCount + preview.watchesCount
        val cbAiData = if (aiDataTotal > 0) check(ctx, palette, ctx.getString(R.string.backup_cat_ai_data, aiDataTotal), true).also { body.addView(it) } else null
        val cbHistory = if (preview.historyCount > 0) check(ctx, palette, ctx.getString(R.string.backup_cat_history, preview.historyCount), true).also { body.addView(it) } else null
        val cbAiChats = if (preview.aiChatsCount > 0) check(ctx, palette, ctx.getString(R.string.backup_cat_ai_chats, preview.aiChatsCount), true).also { body.addView(it) } else null
        val cbTabs = if (preview.tabsCount > 0) check(ctx, palette, ctx.getString(R.string.backup_cat_tabs, preview.tabsCount), false).also { body.addView(it) } else null
        val cbApiKeys = if (preview.hasApiKeys) check(ctx, palette, ctx.getString(R.string.backup_cat_api_keys), true).also { body.addView(it) } else null
        val cbCookies = if (preview.hasCookies) check(ctx, palette, ctx.getString(R.string.backup_cat_cookies), false).also { body.addView(it) } else null

        if (preview.hasCookies) {
            body.addView(YueTheme.text(ctx, ctx.getString(R.string.backup_cookie_warn), 11.5f, palette.textSecondary).apply {
                setPadding(YueTheme.dp(ctx, 6f), YueTheme.dp(ctx, 2f), YueTheme.dp(ctx, 6f), 0)
            })
        }

        val tag = if (preview.encrypted) ctx.getString(R.string.backup_format_encrypted) else preview.format.ifBlank { "yue_backup" }
        val subtitle = if (preview.exportedMs > 0L) {
            val fmt = java.text.SimpleDateFormat("dd/MM/yyyy HH:mm", java.util.Locale.getDefault())
            "$tag \u2022 ${fmt.format(java.util.Date(preview.exportedMs))}"
        } else tag
        YueDialogs.showStyledDialog(
            ctx = ctx,
            palette = palette,
            title = ctx.getString(R.string.backup_import_title),
            subtitle = subtitle,
            iconPath = YueIcons.IMPORT,
            body = scroll,
            actions = listOf(
                YueDialogs.DialogAction(ctx.getString(R.string.cancel), YueDialogs.ActionRole.SECONDARY),
                YueDialogs.DialogAction(ctx.getString(R.string.backup_restore_btn), YueDialogs.ActionRole.PRIMARY) {
                    val opts = YueBackupManager.BackupOptions(
                        includeSettings = cbSettings?.isChecked == true,
                        includeAiSettings = cbAiSettings?.isChecked == true,
                        includeBookmarks = cbBookmarks?.isChecked == true,
                        includeSitesAndRules = cbSites?.isChecked == true,
                        includeExtensions = cbExt?.isChecked == true,
                        includeAiData = cbAiData?.isChecked == true,
                        includeHistory = cbHistory?.isChecked == true,
                        includeAiChats = cbAiChats?.isChecked == true,
                        includeTabs = cbTabs?.isChecked == true,
                        includeApiKeys = cbApiKeys?.isChecked == true,
                        includeCookies = cbCookies?.isChecked == true,
                        mergeCustomRules = cbMerge?.isChecked != false
                    )
                    onConfirm(opts)
                }
            )
        )
    }

    private fun check(ctx: Context, palette: YueTheme.Palette, label: String, checked: Boolean): CheckBox =
        CheckBox(ctx).apply {
            text = label
            isChecked = checked
            setTextColor(palette.textPrimary)
            textSize = 13.5f
            setPadding(YueTheme.dp(ctx, 4f), YueTheme.dp(ctx, 4f), YueTheme.dp(ctx, 4f), YueTheme.dp(ctx, 4f))
        }
}
