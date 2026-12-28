package vn.tp.yue.data

import android.content.Context
import android.net.Uri
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import vn.tp.yue.ai.AiProvider
import vn.tp.yue.ai.YueAgentMacros
import vn.tp.yue.ai.YueAiKeyStore
import vn.tp.yue.ai.YueAiRepository
import vn.tp.yue.ai.YueDailyBrief
import vn.tp.yue.ai.YuePageWatch
import vn.tp.yue.ai.YueReminders
import vn.tp.yue.core.YueNetBypass
import vn.tp.yue.nativecore.YueNative
import vn.tp.yue.shields.ShieldsManager
import vn.tp.yue.ui.YueThemeEngine
import vn.tp.yue.userscripts.UserscriptAssetStore
import vn.tp.yue.userscripts.YueUserscriptEngine
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * Portable Backup/Restore for Yue Browser:
 * - Plain JSON (`yue_backup_v2`, backward-compatible with `yue_backup_v1`): settings, A Yue settings
 *   (no API keys), bookmarks/folders/order, shortcuts, site rules, filter states, userscripts, macros,
 *   and optional history, A Yue data/chats, and open tabs.
 * - Encrypted container (`YUEB1`, `.yuebak`): gzipped JSON v2 protected by PBKDF2-HMAC-SHA256 +
 *   ChaCha20-Poly1305 (Rust `ring`), optionally carrying A Yue API keys (re-sealed per device
 *   `ANDROID_ID`) and a staged WebView Cookie DB snapshot.
 * - Netscape Bookmarks (`.html`) import/export via Android SAF.
 */
object YueBackupManager {

    const val FORMAT_V2 = "yue_backup_v2"
    const val MAGIC_ENCRYPTED = "YUEB1"
    const val MIN_PASSWORD_LEN = 6
    private const val MAX_DECOMPRESSED_BYTES = 32 * 1024 * 1024

    /** Device-specific keys that should never overwrite another phone's local counters/hardware tuning. */
    internal val DEVICE_LOCAL_KEYS: Set<String> = setOf(
        YuePrefsClient.KEY_NTP_WALLPAPER,
        YuePrefsClient.KEY_SHIELDS_SNAPSHOT_VER,
        YuePrefsClient.KEY_SHIELDS_TOTAL_BLOCKED,
        YuePrefsClient.KEY_SHIELDS_LAST_UPDATE_MS,
        YuePrefsClient.KEY_SHIELDS_GENERATION,
        YuePrefsClient.KEY_GLASS_AUTO_TIER,
        YuePrefsClient.KEY_GLASS_AUTO_VER,
        YuePrefsClient.KEY_OTA_LAST_CHECK_MS,
        YuePrefsClient.KEY_OTA_IGNORED_TAG,
        YuePrefsClient.KEY_ONBOARDING_DONE
    )

    private val AI_PREFS = "yue_ai_prefs"
    private val DAILY_BRIEF_PREFS = "yue_ai_daily_brief"
    private val AUDIO_ROUTE_PREFS = "yue_audio_route"
    private val AUDIO_ROUTE_SPEAKER_KEY = "speaker_devices"

    private val AI_STRING_PREFS = listOf(
        "ai_provider", "ai_tier", "ai_persona", "user_call_name", "ai_custom_prompt",
        "ai_custom_base_url", "ai_assist_launch_mode", "ai_voice_engine", "ai_voice_style",
        "ai_voice_edge_id", "ai_voice_gemini_name", "ai_voice_device_name",
        "ai_voice_custom_style", "ai_stt_mode"
    )
    private val AI_BOOL_PREFS = listOf(
        "ai_search_grounding", "ai_auto_voice_reply", "ai_always_speak_text",
        "ai_continuous_voice_v2", "ai_floating_overlay", "ai_browser_fab",
        "ai_browser_fab_right", "ai_cross_failover"
    )
    private val AI_FLOAT_PREFS = listOf(
        "ai_voice_rate_offset", "ai_voice_pitch_offset", "ai_browser_fab_y_ratio"
    )

    data class BackupOptions(
        val includeSettings: Boolean = true,
        val includeAiSettings: Boolean = true,
        val includeBookmarks: Boolean = true,
        val includeSitesAndRules: Boolean = true,
        val includeExtensions: Boolean = true,
        val includeAiData: Boolean = true,
        val includeHistory: Boolean = false,
        val includeAiChats: Boolean = false,
        val includeTabs: Boolean = false,
        val includeApiKeys: Boolean = false,
        val includeCookies: Boolean = false,
        val mergeCustomRules: Boolean = true,
        val encryptPassword: String? = null
    )

    data class BackupPreview(
        val ok: Boolean,
        val encrypted: Boolean = false,
        val wrongPassword: Boolean = false,
        val format: String = "",
        val exportedMs: Long = 0L,
        val hasSettings: Boolean = false,
        val settingsCount: Int = 0,
        val hasAiSettings: Boolean = false,
        val bookmarksCount: Int = 0,
        val foldersCount: Int = 0,
        val shortcutsCount: Int = 0,
        val siteRulesCount: Int = 0,
        val extensionsCount: Int = 0,
        val macrosCount: Int = 0,
        val aiMemoriesCount: Int = 0,
        val aiSkillsCount: Int = 0,
        val aiRemindersCount: Int = 0,
        val watchesCount: Int = 0,
        val historyCount: Int = 0,
        val aiChatsCount: Int = 0,
        val tabsCount: Int = 0,
        val hasApiKeys: Boolean = false,
        val hasCookies: Boolean = false,
        val cookieWebViewVersion: String = ""
    )

    data class ExportResult(
        val ok: Boolean,
        val count: Int = 0,
        val cookieSkipped: Boolean = false
    )

    data class RestoreResult(
        val ok: Boolean,
        val count: Int = 0,
        val wrongPassword: Boolean = false,
        val needsRestartForCookies: Boolean = false,
        val cookieVersionMismatch: Boolean = false,
        val needsRecreate: Boolean = false,
        val needsSubscriptionRefresh: Boolean = false,
        val restoredApiKeys: Int = 0,
        val restoredCookies: Boolean = false
    )

    data class CurrentCounts(
        val bookmarks: Int,
        val history: Int,
        val extensions: Int,
        val aiChats: Int,
        val aiData: Int,
        val tabs: Int
    )

    fun readCurrentCounts(ctx: Context): CurrentCounts {
        val repo = YueAiRepository(ctx)
        val aiData = repo.listMemories(200).size +
            repo.listSkills(200, includeDisabled = true).count { it.source == YueAiRepository.SOURCE_USER } +
            YueReminders.list(ctx).size +
            YuePageWatch.list(ctx).size
        return CurrentCounts(
            bookmarks = YuePrefsClient.loadBookmarks(ctx).size,
            history = YuePrefsClient.loadHistory(ctx, 500).size,
            extensions = YuePrefsClient.loadUserscripts(ctx).size,
            aiChats = repo.listSessions(200).size,
            aiData = aiData,
            tabs = YuePrefsClient.loadTabs(ctx).urls.count { !it.startsWith("yue://") && it.isNotBlank() }
        )
    }

    /** Quickly checks whether a SAF URI begins with the `YUEB1` encrypted container header. */
    fun isEncryptedUri(ctx: Context, uri: Uri): Boolean = runCatching {
        ctx.contentResolver.openInputStream(uri)?.use { inp ->
            val hdr = ByteArray(5)
            val n = inp.read(hdr)
            n == 5 && String(hdr, Charsets.US_ASCII) == MAGIC_ENCRYPTED
        } ?: false
    }.getOrDefault(false)

    suspend fun exportBackup(ctx: Context, uri: Uri, options: BackupOptions): ExportResult =
        withContext(Dispatchers.IO) {
            val pw = options.encryptPassword?.takeIf { it.length >= MIN_PASSWORD_LEN }
            val wantCookies = options.includeCookies && pw != null
            val cookieSnap = if (wantCookies) YueCookieBackup.snapshotCookies(ctx) else null
            val root = buildBackupJson(ctx, options, cookieSnap, allowApiKeys = pw != null)
            val rawBytes = root.toString().toByteArray(Charsets.UTF_8)
            val payload = if (pw != null) {
                val gz = gzipBytes(rawBytes)
                val enc = YueNative.nativeEncryptBackup(gz, pw)
                if (enc.isEmpty()) return@withContext ExportResult(ok = false)
                enc
            } else {
                // Pretty-print plain JSON for readability.
                root.toString(2).toByteArray(Charsets.UTF_8)
            }
            val ok = runCatching {
                val os = ctx.contentResolver.openOutputStream(uri, "wt")
                    ?: ctx.contentResolver.openOutputStream(uri)
                    ?: return@runCatching false
                os.use { it.write(payload) }
                true
            }.getOrDefault(false)
            ExportResult(ok = ok, count = countExportedItems(root), cookieSkipped = wantCookies && cookieSnap == null)
        }

    fun exportBackupJson(ctx: Context, uri: Uri): Boolean = kotlinx.coroutines.runBlocking {
        exportBackup(ctx, uri, BackupOptions()).ok
    }

    internal fun buildBackupJson(
        ctx: Context,
        options: BackupOptions,
        cookieSnap: YueCookieBackup.CookieSnapshot? = null,
        allowApiKeys: Boolean = false
    ): JSONObject {
        val root = JSONObject()
        root.put("format", FORMAT_V2)
        root.put("exported_ms", System.currentTimeMillis())
        root.put("app_sdk", Build.VERSION.SDK_INT)

        if (options.includeSettings) {
            val settingsObj = JSONObject()
            for ((k, v) in YuePrefsClient.getAllSettings(ctx)) {
                if (k in DEVICE_LOCAL_KEYS) continue
                // Never leak visited blocked-site hosts unless user explicitly includes browsing history.
                if (k == YuePrefsClient.KEY_ISP_BYPASS_HOSTS && !options.includeHistory) continue
                settingsObj.put(k, v)
            }
            root.put("settings", settingsObj)
        }

        if (options.includeAiSettings) {
            root.put("ai_settings", exportAiSettings(ctx))
            root.put("daily_brief", exportDailyBrief(ctx))
            root.put("audio_route", exportAudioRoute(ctx))
        }

        // API keys are strictly forbidden in plain JSON; only allowed inside encrypted YUEB1 containers.
        if (options.includeApiKeys && allowApiKeys) {
            val keysObj = JSONObject()
            for (p in AiProvider.entries) {
                val raw = YueAiKeyStore.getRawKeys(ctx, p)
                if (raw.isNotBlank()) keysObj.put(p.id, raw)
            }
            if (keysObj.length() > 0) root.put("ai_keys_plain", keysObj)
        }

        if (options.includeBookmarks) {
            val foldersArr = JSONArray()
            val folders = YuePrefsClient.loadBookmarkFolders(ctx)
            folders.forEachIndexed { idx, name ->
                foldersArr.put(JSONObject().put("name", name).put("position", idx))
            }
            root.put("bookmark_folders", foldersArr)

            val bmArr = JSONArray()
            YuePrefsClient.loadBookmarks(ctx).forEachIndexed { idx, bm ->
                bmArr.put(JSONObject().apply {
                    put("url", bm.url)
                    put("title", bm.title)
                    if (bm.folder.isNotEmpty()) put("folder", bm.folder)
                    if (bm.favorite) put("favorite", true)
                    if (bm.readLater) put("readLater", true)
                    put("position", idx)
                })
            }
            root.put("bookmarks", bmArr)

            val scArr = JSONArray()
            for (sc in YuePrefsClient.loadShortcuts(ctx)) {
                scArr.put(JSONObject().apply {
                    put("title", sc.title)
                    put("url", sc.url)
                })
            }
            root.put("shortcuts", scArr)
        }

        if (options.includeSitesAndRules) {
            val siteArr = JSONArray()
            for (rec in YuePrefsClient.loadAllSiteSettings(ctx)) {
                siteArr.put(JSONObject().apply {
                    put("host", rec.host)
                    put("shields_disabled", rec.setting.shieldsDisabled)
                    put("custom_ua", rec.setting.customUa)
                    put("allow_external_app", rec.setting.allowExternalApp)
                    put("block_js", rec.setting.blockJs)
                    put("allow_popups", rec.setting.allowPopups)
                    put("remember_desktop", rec.setting.rememberDesktop)
                    put("allow_location", rec.setting.allowLocation)
                })
            }
            root.put("site_settings", siteArr)

            val customSubs = JSONArray()
            val builtinStates = JSONArray()
            for (s in YuePrefsClient.loadSubscriptions(ctx)) {
                if (s.builtin) {
                    builtinStates.put(JSONObject().put("url", s.url).put("enabled", s.enabled))
                } else {
                    customSubs.put(JSONObject().apply {
                        put("name", s.name)
                        put("url", s.url)
                        put("enabled", s.enabled)
                    })
                }
            }
            root.put("custom_subscriptions", customSubs)
            root.put("builtin_subscription_states", builtinStates)
            root.put("custom_rules", ShieldsManager.readCustomRules(ctx))
        }

        if (options.includeExtensions) {
            val extArr = JSONArray()
            for (u in YuePrefsClient.loadUserscripts(ctx)) {
                extArr.put(JSONObject().apply {
                    put("name", u.name)
                    put("version", u.version)
                    put("description", u.description)
                    put("match_rules", u.matchRules)
                    put("include_rules", u.includeRules)
                    put("exclude_rules", u.excludeRules)
                    put("run_at", u.runAt)
                    put("code", u.code)
                    put("source_url", u.sourceUrl)
                    put("enabled", u.enabled)
                    put("namespace", u.namespace)
                    put("author", u.author)
                    put("update_url", u.updateUrl)
                    put("meta_json", u.metaJson)
                })
            }
            root.put("extensions", extArr)
        }

        if (options.includeAiData) {
            val macroArr = JSONArray()
            for (m in YueAgentMacros.listCustom(ctx)) {
                macroArr.put(JSONObject().apply {
                    put("id", m.id)
                    put("name", m.name)
                    put("steps", JSONArray(m.steps))
                })
            }
            root.put("custom_macros", macroArr)

            val repo = YueAiRepository(ctx)
            val memArr = JSONArray()
            for ((k, v) in repo.listMemories(200)) {
                memArr.put(JSONObject().put("k", k).put("v", v))
            }
            root.put("ai_memory", memArr)

            val userSkills = JSONArray()
            val skillStates = JSONArray()
            for (sk in repo.listSkills(200, includeDisabled = true)) {
                skillStates.put(JSONObject().put("name", sk.name).put("enabled", sk.enabled))
                if (sk.source == YueAiRepository.SOURCE_USER) {
                    userSkills.put(JSONObject().apply {
                        put("name", sk.name)
                        put("trigger_keywords", sk.triggerKeywords)
                        put("instructions", sk.instructions)
                        put("enabled", sk.enabled)
                    })
                }
            }
            root.put("ai_skills", userSkills)
            root.put("ai_skill_states", skillStates)
            val removedSkills = ctx.applicationContext
                .getSharedPreferences("yue_ai_repo_meta", Context.MODE_PRIVATE)
                .getStringSet("removed_skill_names", emptySet()).orEmpty()
            if (removedSkills.isNotEmpty()) {
                root.put("ai_removed_skills", JSONArray(removedSkills.toList()))
            }

            val remArr = JSONArray()
            for (r in YueReminders.list(ctx)) {
                val meta = YueReminders.getMeta(ctx, r.id)
                remArr.put(JSONObject().apply {
                    put("text", r.text)
                    put("due_ms", r.dueMs)
                    put("repeat_rule", r.repeatRule)
                    put("ai_prompt", r.aiPrompt)
                    put("paused", meta.paused)
                })
            }
            root.put("ai_reminders", remArr)

            val watchArr = JSONArray()
            for (w in YuePageWatch.list(ctx)) {
                watchArr.put(JSONObject().apply {
                    put("url", w.url)
                    put("title", w.title)
                    put("keyword", w.keyword)
                    put("every_hours", w.everyHours)
                })
            }
            root.put("page_watches", watchArr)
        }

        if (options.includeHistory) {
            val histArr = JSONArray()
            for (h in YuePrefsClient.loadHistory(ctx, 500)) {
                histArr.put(JSONObject().apply {
                    put("url", h.url)
                    put("title", h.title)
                    put("visited_ms", h.visitedMs)
                })
            }
            root.put("history", histArr)
        }

        if (options.includeAiChats) {
            val repo = YueAiRepository(ctx)
            val chatArr = JSONArray()
            for (sess in repo.listSessions(200)) {
                val msgsArr = JSONArray()
                for (m in repo.getMessages(sess.id)) {
                    msgsArr.put(JSONObject().apply {
                        put("role", m.role)
                        put("content", m.content)
                        if (m.attachedUrl.isNotEmpty()) put("attached_url", m.attachedUrl)
                        if (m.attachedTitle.isNotEmpty()) put("attached_title", m.attachedTitle)
                        if (m.cardsJson.isNotEmpty()) put("cards_json", m.cardsJson)
                    })
                }
                chatArr.put(JSONObject().apply {
                    put("title", sess.title)
                    put("persona_id", sess.personaId)
                    put("provider", sess.providerId)
                    put("model", sess.model)
                    put("created_ms", sess.createdMs)
                    put("messages", msgsArr)
                })
            }
            root.put("ai_chats", chatArr)
        }

        if (options.includeTabs) {
            val saved = YuePrefsClient.loadTabs(ctx)
            val tabsArr = JSONArray()
            saved.urls.forEachIndexed { idx, u ->
                if (u.isNotBlank() && !u.startsWith("yue://")) {
                    tabsArr.put(JSONObject().apply {
                        put("url", u)
                        put("title", saved.titles.getOrElse(idx) { u })
                    })
                }
            }
            root.put("tabs", tabsArr)
            root.put("tabs_active_index", saved.activeIndex.coerceAtLeast(0))
        }

        if (cookieSnap != null && allowApiKeys) {
            root.put(
                "cookies_snap",
                JSONObject()
                    .put("db_b64", cookieSnap.dbBase64)
                    .put("webview_version", cookieSnap.webViewVersion)
                    .put("size", cookieSnap.sizeBytes)
            )
        }
        return root
    }

    suspend fun inspectBackup(ctx: Context, uri: Uri, password: String? = null): BackupPreview =
        withContext(Dispatchers.IO) {
            val bytes = readUriBytes(ctx, uri) ?: return@withContext BackupPreview(ok = false)
            val isEnc = bytes.size >= 5 && String(bytes, 0, 5, Charsets.US_ASCII) == MAGIC_ENCRYPTED
            if (isEnc && password.isNullOrEmpty()) {
                return@withContext BackupPreview(ok = true, encrypted = true)
            }
            val root = decodeBackupRoot(bytes, password)
                ?: return@withContext BackupPreview(ok = false, encrypted = isEnc, wrongPassword = isEnc)
            BackupPreview(
                ok = true,
                encrypted = isEnc,
                format = root.optString("format", ""),
                exportedMs = root.optLong("exported_ms", 0L),
                hasSettings = (root.optJSONObject("settings")?.length() ?: 0) > 0,
                settingsCount = root.optJSONObject("settings")?.length() ?: 0,
                hasAiSettings = (root.optJSONObject("ai_settings")?.length() ?: 0) > 0 ||
                    root.optJSONObject("daily_brief") != null ||
                    root.optJSONObject("audio_route") != null,
                bookmarksCount = root.optJSONArray("bookmarks")?.length() ?: 0,
                foldersCount = root.optJSONArray("bookmark_folders")?.length() ?: 0,
                shortcutsCount = root.optJSONArray("shortcuts")?.length() ?: 0,
                siteRulesCount = (root.optJSONArray("site_settings")?.length() ?: 0) +
                    (root.optJSONArray("custom_subscriptions")?.length() ?: 0) +
                    (if (root.optString("custom_rules", "").isNotBlank()) 1 else 0),
                extensionsCount = root.optJSONArray("extensions")?.length() ?: 0,
                macrosCount = root.optJSONArray("custom_macros")?.length() ?: 0,
                aiMemoriesCount = root.optJSONArray("ai_memory")?.length() ?: 0,
                aiSkillsCount = root.optJSONArray("ai_skills")?.length() ?: 0,
                aiRemindersCount = root.optJSONArray("ai_reminders")?.length() ?: 0,
                watchesCount = root.optJSONArray("page_watches")?.length() ?: 0,
                historyCount = root.optJSONArray("history")?.length() ?: 0,
                aiChatsCount = root.optJSONArray("ai_chats")?.length() ?: 0,
                tabsCount = root.optJSONArray("tabs")?.length() ?: 0,
                hasApiKeys = (root.optJSONObject("ai_keys_plain")?.length() ?: 0) > 0,
                hasCookies = root.optJSONObject("cookies_snap")?.optString("db_b64", "")?.isNotBlank() == true,
                cookieWebViewVersion = root.optJSONObject("cookies_snap")?.optString("webview_version", "").orEmpty()
            )
        }

    suspend fun importBackup(
        ctx: Context,
        uri: Uri,
        options: BackupOptions,
        password: String? = null
    ): RestoreResult = withContext(Dispatchers.IO) {
        val bytes = readUriBytes(ctx, uri) ?: return@withContext RestoreResult(ok = false)
        val isEnc = bytes.size >= 5 && String(bytes, 0, 5, Charsets.US_ASCII) == MAGIC_ENCRYPTED
        val root = decodeBackupRoot(bytes, password)
            ?: return@withContext RestoreResult(ok = false, wrongPassword = isEnc)
        applyBackupJson(ctx, root, options, allowSensitive = isEnc)
    }

    suspend fun importBackupJson(ctx: Context, uri: Uri): Pair<Boolean, Int> {
        val res = importBackup(ctx, uri, BackupOptions(includeHistory = true, includeAiChats = true, includeTabs = true))
        return res.ok to res.count
    }

    internal suspend fun applyBackupJson(
        ctx: Context,
        root: JSONObject,
        options: BackupOptions,
        allowSensitive: Boolean = false
    ): RestoreResult = withContext(Dispatchers.IO) {
        if (!root.optString("format", "").startsWith("yue_backup")) {
            return@withContext RestoreResult(ok = false)
        }
        var count = 0
        var needsRecreate = false
        var needsSubRefresh = false
        var restoredApiKeys = 0
        var restoredCookies = false
        var cookieMismatch = false

        val oldLang = YuePrefsClient.getString(ctx, YuePrefsClient.KEY_LANGUAGE, "system")
        val oldTheme = YuePrefsClient.getInt(ctx, YuePrefsClient.KEY_THEME_MODE, 0)
        val oldAccent = YuePrefsClient.getInt(ctx, YuePrefsClient.KEY_ACCENT_PALETTE, 0)
        val oldDnsEnabled = YuePrefsClient.getBool(ctx, YuePrefsClient.KEY_DNS_ENABLED, false)
        val oldDnsProvider = YuePrefsClient.getString(ctx, YuePrefsClient.KEY_DNS_PROVIDER, "auto")
        val oldDnsCustom = YuePrefsClient.getString(ctx, YuePrefsClient.KEY_DNS_CUSTOM_URL, "")

        if (options.includeSettings) {
            val settingsObj = root.optJSONObject("settings")
            if (settingsObj != null) {
                val keys = settingsObj.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    if (k in DEVICE_LOCAL_KEYS) continue
                    if (k == YuePrefsClient.KEY_ISP_BYPASS_HOSTS && !options.includeHistory) continue
                    val v = settingsObj.optString(k, "")
                    if (k == YuePrefsClient.KEY_ACTIVE_THEME_ID && v.isNotEmpty() && !YueThemeEngine.isInstalled(ctx, v)) {
                        continue
                    }
                    YuePrefsClient.putString(ctx, k, v)
                    count++
                }
            }
            if (YuePrefsClient.getString(ctx, YuePrefsClient.KEY_LANGUAGE, "system") != oldLang ||
                YuePrefsClient.getInt(ctx, YuePrefsClient.KEY_THEME_MODE, 0) != oldTheme ||
                YuePrefsClient.getInt(ctx, YuePrefsClient.KEY_ACCENT_PALETTE, 0) != oldAccent
            ) {
                needsRecreate = true
            }
        }

        if (options.includeAiSettings) {
            root.optJSONObject("ai_settings")?.let { count += importAiSettings(ctx, it) }
            root.optJSONObject("daily_brief")?.let { count += importDailyBrief(ctx, it) }
            root.optJSONObject("audio_route")?.let { count += importAudioRoute(ctx, it) }
        }

        if (options.includeApiKeys && allowSensitive) {
            val keysObj = root.optJSONObject("ai_keys_plain")
            if (keysObj != null) {
                val it = keysObj.keys()
                while (it.hasNext()) {
                    val id = it.next()
                    val prov = AiProvider.entries.firstOrNull { p -> p.id == id } ?: continue
                    val raw = keysObj.optString(id, "").trim()
                    if (raw.isNotEmpty()) {
                        YueAiKeyStore.setRawKeys(ctx, prov, raw)
                        restoredApiKeys++
                        count++
                    }
                }
            }
        }

        if (options.includeBookmarks) {
            val foldersArr = root.optJSONArray("bookmark_folders")
            if (foldersArr != null) {
                for (i in 0 until foldersArr.length()) {
                    val o = foldersArr.optJSONObject(i) ?: continue
                    val name = o.optString("name", "").trim()
                    if (name.isNotEmpty()) {
                        YuePrefsClient.saveBookmarkFolder(ctx, "", name, o.optInt("position", i))
                        count++
                    }
                }
            }
            val bmArr = root.optJSONArray("bookmarks")
            if (bmArr != null) {
                val orderedUrls = ArrayList<String>()
                for (i in 0 until bmArr.length()) {
                    val o = bmArr.optJSONObject(i) ?: continue
                    val u = o.optString("url", "")
                    if (u.startsWith("http://") || u.startsWith("https://")) {
                        YuePrefsClient.saveBookmark(
                            ctx, u, u, o.optString("title", u),
                            folder = o.optString("folder", "").takeIf { it.isNotEmpty() },
                            favorite = o.optBoolean("favorite", false)
                        )
                        if (o.optBoolean("favorite", false)) YuePrefsClient.setBookmarkMeta(ctx, u, favorite = true)
                        if (o.optBoolean("readLater", false)) YuePrefsClient.setBookmarkMeta(ctx, u, readLater = true)
                        orderedUrls.add(u)
                        count++
                    }
                }
                if (orderedUrls.isNotEmpty()) {
                    YuePrefsClient.reorderBookmarks(ctx, orderedUrls)
                }
            }
            val scArr = root.optJSONArray("shortcuts")
            if (scArr != null && scArr.length() > 0) {
                val list = ArrayList<Pair<String, String>>()
                for (i in 0 until scArr.length()) {
                    val o = scArr.optJSONObject(i) ?: continue
                    val u = o.optString("url", "").trim()
                    if (u.isNotEmpty()) list.add(o.optString("title", u) to u)
                }
                if (list.isNotEmpty()) {
                    YuePrefsClient.replaceShortcuts(ctx, list)
                    count += list.size
                }
            }
        }

        if (options.includeSitesAndRules) {
            val siteArr = root.optJSONArray("site_settings")
            if (siteArr != null) {
                for (i in 0 until siteArr.length()) {
                    val o = siteArr.optJSONObject(i) ?: continue
                    val host = o.optString("host", "")
                    if (host.isEmpty()) continue
                    YuePrefsClient.setSiteShieldsDisabled(ctx, host, o.optBoolean("shields_disabled", false))
                    YuePrefsClient.setSiteCustomUa(ctx, host, o.optString("custom_ua", ""))
                    YuePrefsClient.setSiteExternalAppPolicy(ctx, host, o.optInt("allow_external_app", 0))
                    YuePrefsClient.setSiteBlockJs(ctx, host, o.optInt("block_js", 0))
                    YuePrefsClient.setSiteAllowPopups(ctx, host, o.optInt("allow_popups", 0))
                    YuePrefsClient.setSiteRememberDesktop(ctx, host, o.optInt("remember_desktop", 0))
                    YuePrefsClient.setSiteAllowLocation(ctx, host, o.optInt("allow_location", 0))
                    count++
                }
            }
            val builtinStates = root.optJSONArray("builtin_subscription_states")
            if (builtinStates != null) {
                for (i in 0 until builtinStates.length()) {
                    val o = builtinStates.optJSONObject(i) ?: continue
                    val u = o.optString("url", "")
                    if (u.isNotEmpty()) {
                        YuePrefsClient.setSubscriptionEnabledByUrl(ctx, u, o.optBoolean("enabled", true))
                        count++
                    }
                }
            }
            val subArr = root.optJSONArray("custom_subscriptions")
            if (subArr != null && subArr.length() > 0) {
                for (i in 0 until subArr.length()) {
                    val o = subArr.optJSONObject(i) ?: continue
                    val u = o.optString("url", "")
                    if (u.startsWith("https://") || u.startsWith("http://")) {
                        YuePrefsClient.upsertSubscription(ctx, o.optString("name", u), u, o.optBoolean("enabled", true))
                        needsSubRefresh = true
                        count++
                    }
                }
            }
            val incomingRules = root.optString("custom_rules", "")
            if (incomingRules.isNotBlank()) {
                val finalRules = if (options.mergeCustomRules) {
                    val existing = ShieldsManager.readCustomRules(ctx).lines().map { it.trim() }.filter { it.isNotEmpty() }
                    val extra = incomingRules.lines().map { it.trim() }.filter { it.isNotEmpty() }
                    (existing + extra).distinct().joinToString("\n")
                } else {
                    incomingRules
                }
                ShieldsManager.saveCustomRulesAndRebuild(ctx, finalRules)
                count++
            }
        }

        if (options.includeExtensions) {
            val extArr = root.optJSONArray("extensions")
            if (extArr != null) {
                val existingScripts = YuePrefsClient.loadUserscripts(ctx)
                val contentKeys = existingScripts.map { "${it.name}|${it.code.hashCode()}|${it.code}" }.toHashSet()
                for (i in 0 until extArr.length()) {
                    val o = extArr.optJSONObject(i) ?: continue
                    val code = o.optString("code", "")
                    if (code.isBlank()) continue
                    val srcUrl = o.optString("source_url", "")
                    val meta = YueNative.parseUserscriptMeta(code)
                        ?: YueNative.UserscriptMeta(
                            name = o.optString("name", "Script"),
                            version = o.optString("version", "1.0"),
                            description = o.optString("description", ""),
                            runAtStart = o.optString("run_at", "document-end") == "document-start",
                            matches = o.optString("match_rules", "*://*/*"),
                            includes = o.optString("include_rules", ""),
                            excludes = o.optString("exclude_rules", ""),
                            runAt = o.optString("run_at", "document-end"),
                            namespace = o.optString("namespace", ""),
                            author = o.optString("author", ""),
                            updateUrl = o.optString("update_url", "")
                        )
                    val name = o.optString("name", meta.name).ifBlank { meta.name }
                    val cKey = "$name|${code.hashCode()}|$code"
                    val matched = UserscriptAssetStore.findMatchingInstalledScript(existingScripts, meta, srcUrl)
                    val existingId = matched?.id ?: 0L
                    if (existingId == 0L && cKey in contentKeys) continue
                    // Reuse saved meta_json offline; avoid stalling restore with network fetches.
                    val savedMetaJson = o.optString("meta_json", "{}").takeIf { it.startsWith("{") } ?: "{}"
                    YuePrefsClient.saveUserscript(
                        ctx,
                        YuePrefsClient.UserscriptEntry(
                            id = existingId,
                            name = name,
                            version = o.optString("version", meta.version),
                            description = o.optString("description", meta.description),
                            matchRules = o.optString("match_rules", meta.matches.ifBlank { "*://*/*" }),
                            includeRules = o.optString("include_rules", meta.includes),
                            excludeRules = o.optString("exclude_rules", meta.excludes),
                            runAt = o.optString("run_at", meta.runAt),
                            code = code,
                            sourceUrl = srcUrl,
                            enabled = o.optBoolean("enabled", true),
                            namespace = o.optString("namespace", meta.namespace),
                            author = o.optString("author", meta.author),
                            updateUrl = o.optString("update_url", meta.updateUrl),
                            metaJson = savedMetaJson
                        )
                    )
                    contentKeys.add(cKey)
                    count++
                }
                YueUserscriptEngine.invalidate()
            }
        }

        if (options.includeAiData) {
            val macroArr = root.optJSONArray("custom_macros")
            if (macroArr != null) {
                for (i in 0 until macroArr.length()) {
                    val o = macroArr.optJSONObject(i) ?: continue
                    val name = o.optString("name", "").trim()
                    val stepsArr = o.optJSONArray("steps") ?: continue
                    val steps = buildList {
                        for (j in 0 until stepsArr.length()) {
                            val s = stepsArr.optString(j).trim()
                            if (s.isNotEmpty()) add(s)
                        }
                    }
                    if (name.isNotEmpty() && steps.isNotEmpty()) {
                        YueAgentMacros.saveCustom(ctx, name, steps)
                        count++
                    }
                }
            }

            val repo = YueAiRepository(ctx)
            val memArr = root.optJSONArray("ai_memory")
            if (memArr != null) {
                for (i in 0 until memArr.length()) {
                    val o = memArr.optJSONObject(i) ?: continue
                    val k = o.optString("k", "").trim()
                    val v = o.optString("v", "").trim()
                    if (k.isNotEmpty() && v.isNotEmpty()) {
                        repo.saveMemory(k, v)
                        count++
                    }
                }
            }
            val skillsArr = root.optJSONArray("ai_skills")
            if (skillsArr != null) {
                for (i in 0 until skillsArr.length()) {
                    val o = skillsArr.optJSONObject(i) ?: continue
                    val name = o.optString("name", "").trim()
                    val instr = o.optString("instructions", "").trim()
                    if (name.isNotEmpty() && instr.isNotEmpty()) {
                        repo.saveSkill(name, o.optString("trigger_keywords", ""), instr)
                        repo.setSkillEnabled(name, o.optBoolean("enabled", true))
                        count++
                    }
                }
            }
            val skillStates = root.optJSONArray("ai_skill_states")
            if (skillStates != null) {
                for (i in 0 until skillStates.length()) {
                    val o = skillStates.optJSONObject(i) ?: continue
                    val name = o.optString("name", "").trim()
                    if (name.isNotEmpty()) {
                        repo.setSkillEnabled(name, o.optBoolean("enabled", true))
                    }
                }
            }
            val removedArr = root.optJSONArray("ai_removed_skills")
            if (removedArr != null && removedArr.length() > 0) {
                val sp = ctx.applicationContext.getSharedPreferences("yue_ai_repo_meta", Context.MODE_PRIVATE)
                val merged = sp.getStringSet("removed_skill_names", emptySet()).orEmpty().toMutableSet()
                for (i in 0 until removedArr.length()) {
                    val name = removedArr.optString(i, "").trim()
                    if (name.isNotEmpty()) merged.add(name)
                }
                sp.edit().putStringSet("removed_skill_names", merged).apply()
            }

            val remArr = root.optJSONArray("ai_reminders")
            if (remArr != null) {
                val existing = YueReminders.list(ctx).map { Triple(it.text, it.aiPrompt, it.repeatRule) }.toHashSet()
                val now = System.currentTimeMillis()
                for (i in 0 until remArr.length()) {
                    val o = remArr.optJSONObject(i) ?: continue
                    val text = o.optString("text", "").trim()
                    val aiPrompt = o.optString("ai_prompt", "").trim()
                    val rep = o.optString("repeat_rule", "").trim()
                    if (text.isEmpty()) continue
                    val sig = Triple(text, aiPrompt, rep)
                    if (sig in existing) continue
                    var dueMs = o.optLong("due_ms", now + 3_600_000L)
                    if (dueMs <= now) {
                        if (rep.isEmpty()) continue
                        dueMs = YueReminders.nextRepeatDueMs(dueMs, rep, now) ?: (now + 3_600_000L)
                    }
                    val saved = YueReminders.add(ctx, text, dueMs, rep, aiPrompt)
                    if (saved != null) {
                        if (o.optBoolean("paused", false)) YueReminders.setPaused(ctx, saved.id, true)
                        existing.add(sig)
                        count++
                    }
                }
            }

            val watchArr = root.optJSONArray("page_watches")
            if (watchArr != null) {
                for (i in 0 until watchArr.length()) {
                    val o = watchArr.optJSONObject(i) ?: continue
                    val u = o.optString("url", "").trim()
                    if (!u.startsWith("http://") && !u.startsWith("https://")) continue
                    if (YuePageWatch.findByUrl(ctx, u) != null) continue
                    val added = YuePageWatch.add(
                        ctx = ctx,
                        url = u,
                        title = o.optString("title", ""),
                        keyword = o.optString("keyword", ""),
                        everyHours = o.optInt("every_hours", 3),
                        firstText = null
                    )
                    if (added != null) count++
                }
            }
        }

        if (options.includeHistory) {
            val histArr = root.optJSONArray("history")
            if (histArr != null) {
                val entries = ArrayList<YuePrefsClient.HistoryEntry>(histArr.length())
                for (i in 0 until histArr.length()) {
                    val o = histArr.optJSONObject(i) ?: continue
                    val u = o.optString("url", "").trim()
                    if (u.startsWith("http://") || u.startsWith("https://")) {
                        entries.add(
                            YuePrefsClient.HistoryEntry(
                                url = u,
                                title = o.optString("title", u),
                                visitedMs = o.optLong("visited_ms", 0L)
                            )
                        )
                    }
                }
                count += YuePrefsClient.importHistory(ctx, entries)
            }
        }

        if (options.includeAiChats) {
            val chatArr = root.optJSONArray("ai_chats")
            if (chatArr != null) {
                val repo = YueAiRepository(ctx)
                val existingSigs = repo.listSessions(200).map { it.title to it.createdMs }.toHashSet()
                for (i in 0 until chatArr.length()) {
                    val o = chatArr.optJSONObject(i) ?: continue
                    val title = o.optString("title", "").trim().ifBlank { "A Yue" }
                    val createdMs = o.optLong("created_ms", 0L)
                    if ((title to createdMs) in existingSigs) continue
                    val msgs = o.optJSONArray("messages") ?: continue
                    val newId = repo.createSession(
                        title = title,
                        personaId = o.optString("persona_id", "a_yue"),
                        providerId = o.optString("provider", "gemini"),
                        model = o.optString("model", "")
                    )
                    for (j in 0 until msgs.length()) {
                        val m = msgs.optJSONObject(j) ?: continue
                        repo.appendMessage(
                            sessionId = newId,
                            role = m.optString("role", "user"),
                            content = m.optString("content", ""),
                            attachedUrl = m.optString("attached_url", ""),
                            attachedTitle = m.optString("attached_title", ""),
                            cardsJson = m.optString("cards_json", "")
                        )
                    }
                    count++
                }
            }
        }

        if (options.includeTabs) {
            val tabsArr = root.optJSONArray("tabs")
            if (tabsArr != null && tabsArr.length() > 0) {
                val urls = ArrayList<String>()
                val titles = ArrayList<String>()
                for (i in 0 until tabsArr.length()) {
                    val o = tabsArr.optJSONObject(i) ?: continue
                    val u = o.optString("url", "").trim()
                    if (u.startsWith("http://") || u.startsWith("https://")) {
                        urls.add(u)
                        titles.add(o.optString("title", u))
                    }
                }
                if (urls.isNotEmpty()) {
                    val idx = root.optInt("tabs_active_index", 0).coerceIn(0, urls.lastIndex)
                    YuePrefsClient.saveTabs(ctx, urls, titles, idx)
                    count += urls.size
                }
            }
        }

        if (options.includeCookies && allowSensitive) {
            val snap = root.optJSONObject("cookies_snap")
            val b64 = snap?.optString("db_b64", "").orEmpty()
            val srcVer = snap?.optString("webview_version", "").orEmpty()
            if (b64.isNotBlank() && YueCookieBackup.stageRestore(ctx, b64, srcVer)) {
                restoredCookies = true
                cookieMismatch = YueCookieBackup.isVersionMismatch(ctx, srcVer)
                count++
            }
        }

        // Apply live state immediately so restored settings take effect without waiting for restart.
        runCatching { YueThemeEngine.invalidateCache() }
        runCatching { YueNetBypass.sync(ctx) }
        runCatching { YuePrefsClient.bumpShieldsGeneration(ctx) }
        runCatching { YueReminders.rescheduleAll(ctx) }
        if (options.includeSettings) {
            val dnsEnabled = YuePrefsClient.getBool(ctx, YuePrefsClient.KEY_DNS_ENABLED, false)
            val dnsProvider = YuePrefsClient.getString(ctx, YuePrefsClient.KEY_DNS_PROVIDER, "auto")
            val dnsCustom = YuePrefsClient.getString(ctx, YuePrefsClient.KEY_DNS_CUSTOM_URL, "")
            if (dnsEnabled != oldDnsEnabled || dnsProvider != oldDnsProvider || dnsCustom != oldDnsCustom) {
                runCatching {
                    if (dnsEnabled) vn.tp.yue.dns.YueDnsVpnService.ensureStartedIfForeground(ctx)
                    else vn.tp.yue.dns.YueDnsVpnService.stopCleanly(ctx)
                }
            }
        }
        if (options.includeAiData && YuePageWatch.list(ctx).isNotEmpty()) {
            runCatching { YuePageWatch.scheduleJob(ctx) }
        }

        RestoreResult(
            ok = true,
            count = count,
            needsRestartForCookies = restoredCookies,
            cookieVersionMismatch = cookieMismatch,
            needsRecreate = needsRecreate,
            needsSubscriptionRefresh = needsSubRefresh,
            restoredApiKeys = restoredApiKeys,
            restoredCookies = restoredCookies
        )
    }

    private fun exportAiSettings(ctx: Context): JSONObject {
        val sp = ctx.applicationContext.getSharedPreferences(AI_PREFS, Context.MODE_PRIVATE)
        val out = JSONObject()
        for (k in AI_STRING_PREFS) {
            if (sp.contains(k)) out.put(k, sp.getString(k, ""))
        }
        for (k in AI_BOOL_PREFS) {
            if (sp.contains(k)) out.put(k, sp.getBoolean(k, false))
        }
        for (k in AI_FLOAT_PREFS) {
            if (sp.contains(k)) out.put(k, sp.getFloat(k, 1.0f).toDouble())
        }
        val models = JSONObject()
        for (p in AiProvider.entries) {
            val m = YueAiKeyStore.getCustomModel(ctx, p)
            if (m.isNotBlank()) models.put(p.id, m)
        }
        if (models.length() > 0) out.put("custom_models", models)
        return out
    }

    private fun importAiSettings(ctx: Context, obj: JSONObject): Int {
        val sp = ctx.applicationContext.getSharedPreferences(AI_PREFS, Context.MODE_PRIVATE)
        val ed = sp.edit()
        var count = 0
        for (k in AI_STRING_PREFS) {
            if (obj.has(k)) {
                ed.putString(k, obj.optString(k, ""))
                count++
            }
        }
        for (k in AI_BOOL_PREFS) {
            if (obj.has(k)) {
                ed.putBoolean(k, obj.optBoolean(k, false))
                count++
            }
        }
        for (k in AI_FLOAT_PREFS) {
            if (obj.has(k)) {
                ed.putFloat(k, obj.optDouble(k, 1.0).toFloat())
                count++
            }
        }
        ed.apply()
        val models = obj.optJSONObject("custom_models")
        if (models != null) {
            val it = models.keys()
            while (it.hasNext()) {
                val id = it.next()
                val prov = AiProvider.entries.firstOrNull { p -> p.id == id } ?: continue
                YueAiKeyStore.setCustomModel(ctx, prov, models.optString(id, ""))
                count++
            }
        }
        return count
    }

    private fun exportDailyBrief(ctx: Context): JSONObject {
        val (h, m) = YueDailyBrief.getTime(ctx)
        return JSONObject()
            .put("enabled", YueDailyBrief.isEnabled(ctx))
            .put("hour", h)
            .put("minute", m)
    }

    private fun importDailyBrief(ctx: Context, obj: JSONObject): Int {
        val enabled = obj.optBoolean("enabled", false)
        val h = obj.optInt("hour", 7).coerceIn(0, 23)
        val m = obj.optInt("minute", 0).coerceIn(0, 59)
        YueDailyBrief.setSchedule(ctx, enabled, h, m)
        return 1
    }

    private fun exportAudioRoute(ctx: Context): JSONObject {
        val sp = ctx.applicationContext.getSharedPreferences(AUDIO_ROUTE_PREFS, Context.MODE_PRIVATE)
        val set = sp.getStringSet(AUDIO_ROUTE_SPEAKER_KEY, emptySet()).orEmpty()
        return JSONObject().put(AUDIO_ROUTE_SPEAKER_KEY, JSONArray(set.toList()))
    }

    private fun importAudioRoute(ctx: Context, obj: JSONObject): Int {
        val arr = obj.optJSONArray(AUDIO_ROUTE_SPEAKER_KEY) ?: return 0
        val set = HashSet<String>()
        for (i in 0 until arr.length()) {
            val v = arr.optString(i, "").trim()
            if (v.isNotEmpty()) set.add(v)
        }
        ctx.applicationContext.getSharedPreferences(AUDIO_ROUTE_PREFS, Context.MODE_PRIVATE)
            .edit().putStringSet(AUDIO_ROUTE_SPEAKER_KEY, set).apply()
        return set.size
    }

    private fun countExportedItems(root: JSONObject): Int {
        var total = 0
        total += root.optJSONObject("settings")?.length() ?: 0
        total += if (root.optJSONObject("ai_settings") != null) 1 else 0
        total += if (root.optJSONObject("daily_brief") != null) 1 else 0
        total += if (root.optJSONObject("audio_route") != null) 1 else 0
        total += root.optJSONArray("bookmarks")?.length() ?: 0
        total += root.optJSONArray("bookmark_folders")?.length() ?: 0
        total += root.optJSONArray("shortcuts")?.length() ?: 0
        total += root.optJSONArray("site_settings")?.length() ?: 0
        total += root.optJSONArray("custom_subscriptions")?.length() ?: 0
        total += root.optJSONArray("builtin_subscription_states")?.length() ?: 0
        total += if (root.optString("custom_rules", "").isNotBlank()) 1 else 0
        total += root.optJSONArray("extensions")?.length() ?: 0
        total += root.optJSONArray("custom_macros")?.length() ?: 0
        total += root.optJSONArray("ai_memory")?.length() ?: 0
        total += root.optJSONArray("ai_skills")?.length() ?: 0
        total += root.optJSONArray("ai_skill_states")?.length() ?: 0
        total += root.optJSONArray("ai_reminders")?.length() ?: 0
        total += root.optJSONArray("page_watches")?.length() ?: 0
        total += root.optJSONArray("history")?.length() ?: 0
        total += root.optJSONArray("ai_chats")?.length() ?: 0
        total += root.optJSONArray("tabs")?.length() ?: 0
        total += root.optJSONObject("ai_keys_plain")?.length() ?: 0
        total += if (root.optJSONObject("cookies_snap") != null) 1 else 0
        return total
    }

    private fun readUriBytes(ctx: Context, uri: Uri): ByteArray? = runCatching {
        ctx.contentResolver.openInputStream(uri)?.use { inp ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(16_384)
            while (true) {
                val n = inp.read(buf)
                if (n <= 0) break
                out.write(buf, 0, n)
                if (out.size() > MAX_DECOMPRESSED_BYTES) return null
            }
            out.toByteArray()
        }
    }.getOrNull()

    private fun decodeBackupRoot(bytes: ByteArray, password: String?): JSONObject? {
        if (bytes.isEmpty()) return null
        val isEnc = bytes.size >= 5 && String(bytes, 0, 5, Charsets.US_ASCII) == MAGIC_ENCRYPTED
        val jsonBytes = if (isEnc) {
            if (password.isNullOrEmpty()) return null
            val gz = YueNative.nativeDecryptBackup(bytes, password)
            if (gz.isEmpty()) return null
            gunzipBytesBounded(gz) ?: return null
        } else {
            bytes
        }
        return runCatching {
            val obj = JSONObject(String(jsonBytes, Charsets.UTF_8))
            if (obj.optString("format", "").startsWith("yue_backup")) obj else null
        }.getOrNull()
    }

    internal fun gzipBytes(raw: ByteArray): ByteArray {
        val bos = ByteArrayOutputStream()
        GZIPOutputStream(bos).use { it.write(raw) }
        return bos.toByteArray()
    }

    internal fun gunzipBytesBounded(gz: ByteArray): ByteArray? = runCatching {
        val bos = ByteArrayOutputStream()
        val buf = ByteArray(16_384)
        GZIPInputStream(ByteArrayInputStream(gz)).use { inp ->
            while (true) {
                val n = inp.read(buf)
                if (n <= 0) break
                bos.write(buf, 0, n)
                if (bos.size() > MAX_DECOMPRESSED_BYTES) return null
            }
        }
        bos.toByteArray()
    }.getOrNull()

    /**
     * Netscape bookmark file, the format every browser reads. Favorites go in the toolbar folder
     * (Chrome's "Bookmarks bar"), each Yue folder becomes an H3 folder.
     */
    fun exportBookmarksHtml(ctx: Context, uri: Uri): Boolean = runCatching {
        val list = YuePrefsClient.loadBookmarks(ctx)
        val html = buildString {
            append("<!DOCTYPE NETSCAPE-Bookmark-file-1>\n")
            append("<META HTTP-EQUIV=\"Content-Type\" CONTENT=\"text/html; charset=UTF-8\">\n")
            append("<TITLE>Bookmarks</TITLE>\n<H1>Bookmarks</H1>\n<DL><p>\n")
            fun link(bm: YuePrefsClient.BookmarkEntry, indent: String) {
                append(indent).append("<DT><A HREF=\"").append(escapeHtml(bm.url)).append("\">")
                append(escapeHtml(bm.title.ifBlank { bm.url })).append("</A>\n")
            }
            fun group(items: List<YuePrefsClient.BookmarkEntry>, indent: String) {
                for ((folder, inFolder) in items.filter { it.folder.isNotEmpty() }.groupBy { it.folder }) {
                    append(indent).append("<DT><H3>").append(escapeHtml(folder)).append("</H3>\n")
                    append(indent).append("<DL><p>\n")
                    inFolder.forEach { link(it, "$indent    ") }
                    append(indent).append("</DL><p>\n")
                }
                items.filter { it.folder.isEmpty() }.forEach { link(it, indent) }
            }
            val favs = list.filter { it.favorite }
            if (favs.isNotEmpty()) {
                append("    <DT><H3 PERSONAL_TOOLBAR_FOLDER=\"true\">Favorites</H3>\n    <DL><p>\n")
                group(favs, "        ")
                append("    </DL><p>\n")
            }
            group(list.filter { !it.favorite }, "    ")
            append("</DL><p>\n")
        }
        val os = ctx.contentResolver.openOutputStream(uri, "wt")
            ?: ctx.contentResolver.openOutputStream(uri)
            ?: return@runCatching false
        os.bufferedWriter(Charsets.UTF_8).use { it.write(html) }
        true
    }.getOrDefault(false)

    /**
     * Reads Chrome, Firefox, Edge and Yue bookmark files. Links in the toolbar folder become
     * favorites; a link takes the name of the closest folder around it (Yue folders are flat).
     */
    fun importBookmarksHtml(ctx: Context, uri: Uri): Int {
        val raw = runCatching {
            val maxBytes = 8 * 1024 * 1024
            ctx.contentResolver.openInputStream(uri)?.use { stream ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var total = 0
                while (true) {
                    val n = stream.read(buf)
                    if (n <= 0) break
                    total += n
                    if (total > maxBytes) return@use ""
                    out.write(buf, 0, n)
                }
                String(out.toByteArray(), Charsets.UTF_8)
            } ?: ""
        }.getOrDefault("")
        if (raw.isBlank()) return 0
        val token = Regex(
            "<H3([^>]*)>(.*?)</H3>|<A\\s+([^>]*)>(.*?)</A>|<DL\\b[^>]*>|</DL\\s*>",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        val hrefRe = Regex("HREF\\s*=\\s*(?:\"([^\"]+)\"|'([^']+)'|([^\\s>]+))", RegexOption.IGNORE_CASE)
        data class Level(val name: String, val toolbar: Boolean)
        val stack = ArrayList<Level?>()
        var pending: Level? = null
        var imported = 0
        for (m in token.findAll(raw)) {
            if (imported >= 10_000) break
            val t = m.value
            when {
                t.startsWith("<H3", ignoreCase = true) -> {
                    val attrs = m.groupValues[1]
                    val name = unescapeHtml(m.groupValues[2].replace(Regex("<[^>]+>"), "").trim())
                        .filter { it >= ' ' }
                        .take(120)
                    pending = Level(name, attrs.contains("PERSONAL_TOOLBAR_FOLDER", ignoreCase = true))
                }
                t.startsWith("<DL", ignoreCase = true) -> {
                    stack.add(pending)
                    pending = null
                }
                t.startsWith("</DL", ignoreCase = true) -> if (stack.isNotEmpty()) stack.removeAt(stack.size - 1)
                else -> {
                    val hm = hrefRe.find(m.groupValues[3]) ?: continue
                    val rawHref = hm.groupValues[1].ifEmpty { hm.groupValues[2].ifEmpty { hm.groupValues[3] } }
                    val href = unescapeHtml(rawHref).filter { it >= ' ' }.trim()
                    if (href.length > 4096) continue
                    if (!href.startsWith("http://", ignoreCase = true) && !href.startsWith("https://", ignoreCase = true)) continue
                    val title = unescapeHtml(m.groupValues[4].replace(Regex("<[^>]+>"), "").trim())
                        .filter { it >= ' ' }
                        .take(300)
                    val levels = stack.filterNotNull()
                    val favorite = levels.any { it.toolbar }
                    val folder = levels.lastOrNull { !it.toolbar }?.name.orEmpty()
                    YuePrefsClient.saveBookmark(ctx, href, href, title.ifBlank { href }, folder = folder.ifEmpty { null }, favorite = favorite)
                    if (favorite) YuePrefsClient.setBookmarkMeta(ctx, href, favorite = true)
                    imported++
                }
            }
        }
        return imported
    }

    private fun escapeHtml(s: String): String = s
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")

    private fun unescapeHtml(s: String): String {
        val numeric = Regex("&#(x[0-9a-fA-F]+|\\d+);").replace(s) { mr ->
            val code = if (mr.groupValues[1].startsWith("x", ignoreCase = true)) {
                mr.groupValues[1].substring(1).toIntOrNull(16)
            } else {
                mr.groupValues[1].toIntOrNull(10)
            }
            if (code != null && code in 32..0x10FFFF) String(Character.toChars(code)) else mr.value
        }
        return numeric
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&nbsp;", " ")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&amp;", "&")
    }
}
