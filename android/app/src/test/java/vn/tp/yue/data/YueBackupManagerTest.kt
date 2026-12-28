package vn.tp.yue.data

import android.app.Application
import android.util.Base64
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import vn.tp.yue.ai.AiModelTier
import vn.tp.yue.ai.AiPersona
import vn.tp.yue.ai.AiProvider
import vn.tp.yue.ai.YueAgentMacros
import vn.tp.yue.ai.YueAiKeyStore
import vn.tp.yue.ai.YueAiRepository
import vn.tp.yue.ai.YueDailyBrief
import vn.tp.yue.ai.YuePageWatch
import vn.tp.yue.ai.YueReminders
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class YueBackupManagerTest {

    private lateinit var ctx: Application

    @Before
    fun setUp() {
        ctx = RuntimeEnvironment.getApplication()
        Robolectric.buildContentProvider(YueDataProvider::class.java).create(YueDataProvider.AUTHORITY)
    }

    @Test
    fun v2ExportAndRestoreCoversSettingsAiHistoryFoldersAndExcludesSecrets() {
        runBlocking {
        // Seed browser settings (including device-local keys & bypass hosts)
        YuePrefsClient.putString(ctx, YuePrefsClient.KEY_SEARCH_ENGINE, "duckduckgo")
        YuePrefsClient.putInt(ctx, YuePrefsClient.KEY_TEXT_ZOOM, 125)
        YuePrefsClient.putLong(ctx, YuePrefsClient.KEY_SHIELDS_TOTAL_BLOCKED, 777L)
        YuePrefsClient.putLong(ctx, YuePrefsClient.KEY_SHIELDS_LAST_UPDATE_MS, 123456L)
        YuePrefsClient.putString(ctx, YuePrefsClient.KEY_ISP_BYPASS_HOSTS, ".rou.video")

        // Seed A Yue settings + API key (API key must NEVER appear in plain JSON)
        YueAiKeyStore.setProvider(ctx, AiProvider.GROQ)
        YueAiKeyStore.setTier(ctx, AiModelTier.SMART)
        YueAiKeyStore.setPersona(ctx, AiPersona.A_YUE)
        YueAiKeyStore.setUserCallName(ctx, "Minh")
        YueAiKeyStore.setCustomPrompt(ctx, "Tra loi ngan gon")
        YueAiKeyStore.setVoiceEngine(ctx, "edge")
        YueAiKeyStore.setVoiceRateOffset(ctx, 1.15f)
        YueAiKeyStore.setRawKeys(ctx, AiProvider.GROQ, "gsk_super_secret_test_key")
        YueDailyBrief.setSchedule(ctx, true, 6, 30)

        // Seed folders, bookmarks (with order), history (with timestamp), AI data, chats, tabs
        YuePrefsClient.saveBookmarkFolder(ctx, "", "EmptyFolder", 0)
        YuePrefsClient.saveBookmarkFolder(ctx, "", "Work", 1)
        YuePrefsClient.saveBookmark(ctx, "", "https://a.example", "Site A", folder = "Work", favorite = true)
        YuePrefsClient.saveBookmark(ctx, "", "https://b.example", "Site B", folder = "Work")
        YuePrefsClient.reorderBookmarks(ctx, listOf("https://b.example", "https://a.example"))

        val tVisit = 1_700_000_000_000L
        YuePrefsClient.importHistory(ctx, listOf(YuePrefsClient.HistoryEntry("https://hist.example", "Hist", tVisit)))
        YuePrefsClient.saveTabs(ctx, listOf("https://tab1.example"), listOf("Tab 1"), 0)

        val repo = YueAiRepository(ctx)
        repo.saveMemory("coffee", "ca phe den")
        repo.saveSkill("my_skill", "test skill", "Do something useful")
        repo.setSkillEnabled("my_skill", false)
        val rem = YueReminders.add(ctx, "Bao cao sang", System.currentTimeMillis() + 86_400_000L, "ai_daily", "tom tat tin")!!
        YueReminders.setPaused(ctx, rem.id, true)
        YuePageWatch.add(ctx, "https://watch.example/p", "Watch", "chuong", 6, null)
        YueAgentMacros.saveCustom(ctx, "ngu", listOf("tat den pin"))
        val sessId = repo.createSession("Phien 1", "a_yue", "groq", "llama")
        repo.appendMessage(sessId, "user", "xin chao")
        repo.appendMessage(sessId, "assistant", "chao anh")

        // 1) Plain export WITHOUT history -> must NOT leak KEY_ISP_BYPASS_HOSTS or API key or device-local keys
        val noHistJson = YueBackupManager.buildBackupJson(ctx, YueBackupManager.BackupOptions(includeHistory = false))
        val settingsNoHist = noHistJson.getJSONObject("settings")
        assertFalse(settingsNoHist.has(YuePrefsClient.KEY_ISP_BYPASS_HOSTS))
        assertFalse(settingsNoHist.has(YuePrefsClient.KEY_SHIELDS_TOTAL_BLOCKED))
        assertFalse(settingsNoHist.has(YuePrefsClient.KEY_SHIELDS_LAST_UPDATE_MS))
        assertFalse(noHistJson.toString().contains("gsk_super_secret_test_key"))
        assertFalse(noHistJson.has("ai_keys_plain"))
        assertFalse(noHistJson.has("cookies_snap"))

        // 2) Full v2 plain export WITH history, chats, tabs
        val fullOpts = YueBackupManager.BackupOptions(includeHistory = true, includeAiChats = true, includeTabs = true)
        val fullJson = YueBackupManager.buildBackupJson(ctx, fullOpts)
        assertEquals(YueBackupManager.FORMAT_V2, fullJson.getString("format"))
        assertEquals(".rou.video", fullJson.getJSONObject("settings").getString(YuePrefsClient.KEY_ISP_BYPASS_HOSTS))
        assertEquals("Minh", fullJson.getJSONObject("ai_settings").getString("user_call_name"))
        assertEquals(6, fullJson.getJSONObject("daily_brief").getInt("hour"))
        assertEquals(1, fullJson.getJSONArray("history").length())
        assertEquals(tVisit, fullJson.getJSONArray("history").getJSONObject(0).getLong("visited_ms"))
        assertFalse(fullJson.toString().contains("gsk_super_secret_test_key"))

        // Wipe local state before restoring
        YuePrefsClient.putString(ctx, YuePrefsClient.KEY_SEARCH_ENGINE, "google")
        YuePrefsClient.putInt(ctx, YuePrefsClient.KEY_TEXT_ZOOM, 100)
        YuePrefsClient.putLong(ctx, YuePrefsClient.KEY_SHIELDS_TOTAL_BLOCKED, 999L)
        YueAiKeyStore.setUserCallName(ctx, "")
        YueDailyBrief.setSchedule(ctx, false, 7, 0)
        YuePrefsClient.clearHistory(ctx)
        YuePrefsClient.deleteBookmark(ctx, "https://a.example")
        YuePrefsClient.deleteBookmark(ctx, "https://b.example")
        YuePrefsClient.deleteBookmarkFolder(ctx, "EmptyFolder")
        YuePrefsClient.deleteBookmarkFolder(ctx, "Work")
        repo.clearMemories()
        repo.deleteSkill("my_skill")
        YueReminders.cancel(ctx, rem.id)
        YuePageWatch.list(ctx).forEach { YuePageWatch.remove(ctx, it.id) }
        repo.listSessions(50).forEach { repo.deleteSession(it.id) }

        // Restore and assert every category came back intact (and device-local counter was untouched!)
        val res = YueBackupManager.applyBackupJson(ctx, fullJson, fullOpts, allowSensitive = false)
        assertTrue(res.ok)
        assertTrue(res.needsRecreate || res.count > 0)
        assertEquals("duckduckgo", YuePrefsClient.getString(ctx, YuePrefsClient.KEY_SEARCH_ENGINE, "google"))
        assertEquals(125, YuePrefsClient.getInt(ctx, YuePrefsClient.KEY_TEXT_ZOOM, 100))
        assertEquals(999L, YuePrefsClient.getLong(ctx, YuePrefsClient.KEY_SHIELDS_TOTAL_BLOCKED, 0L))
        assertEquals("Minh", YueAiKeyStore.getUserCallName(ctx))
        assertEquals("edge", YueAiKeyStore.getVoiceEngine(ctx))
        assertEquals(true, YueDailyBrief.isEnabled(ctx))
        assertEquals(6 to 30, YueDailyBrief.getTime(ctx))
        assertTrue("EmptyFolder" in YuePrefsClient.loadBookmarkFolders(ctx))
        val bms = YuePrefsClient.loadBookmarks(ctx)
        assertEquals(listOf("https://b.example", "https://a.example"), bms.map { it.url })
        val hist = YuePrefsClient.loadHistory(ctx, 50)
        assertEquals(1, hist.size)
        assertEquals(tVisit, hist[0].visitedMs)
        assertEquals("ca phe den", repo.listMemories(10).firstOrNull { it.first == "coffee" }?.second)
        val restoredSkill = repo.listSkills(64, includeDisabled = true).firstOrNull { it.name == "my_skill" }
        assertNotNull(restoredSkill)
        assertFalse(restoredSkill!!.enabled)
        val restoredRem = YueReminders.list(ctx).firstOrNull { it.text == "Bao cao sang" }
        assertNotNull(restoredRem)
        assertTrue(YueReminders.getMeta(ctx, restoredRem!!.id).paused)
        assertEquals(1, YuePageWatch.list(ctx).size)
        assertEquals(1, repo.listSessions(10).size)
        assertEquals(2, repo.getMessages(repo.listSessions(10).first().id).size)
        assertEquals(listOf("https://tab1.example"), YuePrefsClient.loadTabs(ctx).urls)

        // Cleanup
        YueReminders.cancel(ctx, restoredRem.id)
        YuePageWatch.list(ctx).forEach { YuePageWatch.remove(ctx, it.id) }
        }
    }

    @Test
    fun plainRestoreRejectsSpoofedSensitiveFieldsAndSkipsExpiredOneTimeReminders() {
        runBlocking {
            val now = System.currentTimeMillis()
            val fakeDb = ByteArray(128)
            val magic = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)
            System.arraycopy(magic, 0, fakeDb, 0, magic.size)
            val spoofed = JSONObject()
                .put("format", YueBackupManager.FORMAT_V2)
                .put("ai_keys_plain", JSONObject().put("groq", "gsk_spoofed_should_ignore"))
                .put("cookies_snap", JSONObject().put("db_b64", Base64.encodeToString(fakeDb, Base64.NO_WRAP)).put("webview_version", "130.0"))
                .put("ai_reminders", JSONArray()
                    .put(JSONObject().put("text", "Qua han 1 lan").put("due_ms", now - 86_400_000L).put("repeat_rule", ""))
                    .put(JSONObject().put("text", "Qua han hang ngay").put("due_ms", now - 86_400_000L).put("repeat_rule", "ai_daily").put("ai_prompt", "tin"))
                )
            val opts = YueBackupManager.BackupOptions(includeApiKeys = true, includeCookies = true, includeAiData = true)
            val blockedRes = YueBackupManager.applyBackupJson(ctx, spoofed, opts, allowSensitive = false)
            assertEquals(0, blockedRes.restoredApiKeys)
            assertFalse(blockedRes.restoredCookies)
            assertFalse(YueCookieBackup.hasStagedRestore(ctx))
            val rems = YueReminders.list(ctx)
            assertFalse(rems.any { it.text == "Qua han 1 lan" })
            val recurring = rems.firstOrNull { it.text == "Qua han hang ngay" }
            assertNotNull(recurring)
            assertTrue(recurring!!.dueMs > now)
            YueReminders.cancel(ctx, recurring.id)

            // When decrypted (allowSensitive = true), API keys are restored & re-sealed on this device
            val allowedRes = YueBackupManager.applyBackupJson(ctx, spoofed, opts, allowSensitive = true)
            assertEquals(1, allowedRes.restoredApiKeys)
            assertEquals("gsk_spoofed_should_ignore", YueAiKeyStore.getRawKeys(ctx, AiProvider.GROQ))
            assertTrue(allowedRes.restoredCookies)
            YueCookieBackup.applyStagedIfPresent(ctx)
            File(ctx.applicationInfo.dataDir, "app_webview/Default/Cookies").delete()
            // Clean up shared singleton DB state so sibling tests start hermetic
            for (r in YueReminders.list(ctx)) YueReminders.cancel(ctx, r.id)
            YueAiKeyStore.setRawKeys(ctx, AiProvider.GROQ, "")
        }
    }

    @Test
    fun importsLegacyV1BackupCleanly() {
        runBlocking {
            val v1 = JSONObject()
                .put("format", "yue_backup_v1")
                .put("settings", JSONObject().put(YuePrefsClient.KEY_SEARCH_ENGINE, "bing"))
                .put("bookmarks", JSONArray().put(JSONObject().put("url", "https://legacy.example").put("title", "Legacy")))
            val res = YueBackupManager.applyBackupJson(ctx, v1, YueBackupManager.BackupOptions())
            assertTrue(res.ok)
            assertEquals("bing", YuePrefsClient.getString(ctx, YuePrefsClient.KEY_SEARCH_ENGINE, "google"))
            assertTrue(YuePrefsClient.loadBookmarks(ctx).any { it.url == "https://legacy.example" })
        }
    }

    @Test
    fun gzipAndCookieStagingValidatePayloadProperly() {
        val sample = "hello yue backup".toByteArray(Charsets.UTF_8)
        val gz = YueBackupManager.gzipBytes(sample)
        assertEquals("hello yue backup", String(YueBackupManager.gunzipBytesBounded(gz)!!, Charsets.UTF_8))
        assertNull(YueBackupManager.gunzipBytesBounded(byteArrayOf(1, 2, 3)))

        // Reject invalid non-SQLite cookie blobs
        val badB64 = Base64.encodeToString("not a sqlite file".toByteArray(), Base64.NO_WRAP)
        assertFalse(YueCookieBackup.stageRestore(ctx, badB64, "130.0.0.0"))
        assertFalse(YueCookieBackup.hasStagedRestore(ctx))

        // Accept valid SQLite magic header & swap on simulated cold start
        val fakeDb = ByteArray(128)
        val magic = "SQLite format 3\u0000".toByteArray(Charsets.US_ASCII)
        System.arraycopy(magic, 0, fakeDb, 0, magic.size)
        val goodB64 = Base64.encodeToString(fakeDb, Base64.NO_WRAP)
        assertTrue(YueCookieBackup.stageRestore(ctx, goodB64, "130.0.0.0"))
        assertTrue(YueCookieBackup.hasStagedRestore(ctx))
        assertTrue(YueCookieBackup.applyStagedIfPresent(ctx))
        assertFalse(YueCookieBackup.hasStagedRestore(ctx))
        val target = File(ctx.applicationInfo.dataDir, "app_webview/Default/Cookies")
        assertTrue(target.isFile)
        assertEquals(128L, target.length())
        target.delete()
    }

    @Test
    fun importsHardenedHtmlBookmarksWithSingleAndUnquotedHrefsAndEntities() {
        val html = """
            <!DOCTYPE NETSCAPE-Bookmark-file-1>
            <DL><p>
                <DT><H3>Dev &amp; Tools</H3>
                <DL><p>
                    <DT><A HREF='https://single.example.com/a?x=1&amp;y=2'>It&#39;s&nbsp;Single&apos;s</A>
                    <DT><A HREF=https://unquoted.example.com/b>Unquoted &#x27;Test&#x27;</A>
                    <DT><A HREF="javascript:alert(1)">BadJS</A>
                </DL><p>
            </DL><p>
        """.trimIndent()
        val f = File(ctx.cacheDir, "test_bm.html").apply { writeText(html, Charsets.UTF_8) }
        val count = YueBackupManager.importBookmarksHtml(ctx, android.net.Uri.fromFile(f))
        f.delete()
        assertEquals(2, count)
        val bms = YuePrefsClient.loadBookmarks(ctx)
        assertTrue(bms.any { it.url == "https://single.example.com/a?x=1&y=2" && it.title.contains("It's Single's") && it.folder == "Dev & Tools" })
        assertTrue(bms.any { it.url == "https://unquoted.example.com/b" && it.title.contains("Unquoted 'Test'") })
        assertFalse(bms.any { it.url.startsWith("javascript:") })
    }
}
