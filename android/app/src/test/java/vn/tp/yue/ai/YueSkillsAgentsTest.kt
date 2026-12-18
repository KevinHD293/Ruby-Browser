package vn.tp.yue.ai

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.util.Base64
import org.robolectric.RuntimeEnvironment
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import vn.tp.yue.data.YueDbHelper
import java.io.File
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.util.Calendar

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class YueSkillsAgentsTest {

    private val ctx: Context get() = RuntimeEnvironment.getApplication()

    private val testKeys: KeyPair by lazy {
        KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
    }

    private fun envelope(payload: String, keys: KeyPair = testKeys): String {
        val sig = Signature.getInstance("SHA256withECDSA").run {
            initSign(keys.private)
            update(payload.toByteArray(Charsets.UTF_8))
            sign()
        }
        return JSONObject().put("payload", payload).put("sig", Base64.encodeToString(sig, Base64.NO_WRAP)).toString()
    }

    private fun skillJson(name: String, version: Int = 1, auto: Boolean = true, instr: String = "Do $name") =
        JSONObject().put("name", name).put("version", version).put("auto", auto)
            .put("triggers", "kw_$name").put("instructions", instr)
            .put("title", JSONObject().put("vi", "T $name").put("en", "T $name"))
            .put("summary", JSONObject().put("vi", "S").put("en", "S"))

    private fun payload(revision: Int, vararg skills: JSONObject, withdraw: List<String> = emptyList()) =
        JSONObject().put("schema", 1).put("revision", revision).put("skills", JSONArray(skills.toList()))
            .put("withdraw", JSONArray(withdraw)).toString()

    // region signature

    @Test
    fun publishedCatalogVerifiesWithTheAppKey() {
        val file = File("../../cloudflare-worker/rules/ai-skills.json")
        val catalog = YueSkillHub.verify(file.readText())
        assertNotNull("the signed catalog in the repo must verify with the key built into the app", catalog)
        assertTrue(catalog!!.revision >= 1)
        assertTrue(catalog.skills.any { it.skill.name == "reminder_keeper" && it.auto })
        assertTrue(catalog.skills.any { !it.auto })
    }

    @Test
    fun tamperedOrForeignCatalogIsRejected() {
        val text = File("../../cloudflare-worker/rules/ai-skills.json").readText()
        val env = JSONObject(text)
        val tampered = JSONObject(text).put("payload", env.getString("payload").replace("reminder", "remindeX"))
        assertNull(YueSkillHub.verify(tampered.toString()))
        // Signed by someone else: fine for their key, refused by the app's.
        val foreign = envelope(payload(9, skillJson("evil_skill")))
        assertNull(YueSkillHub.verify(foreign))
        assertNotNull(YueSkillHub.verify(foreign, testKeys.public))
    }

    @Test
    fun ruleBreakingCatalogIsRejectedEvenWhenSigned() {
        val k = testKeys.public
        assertNull(YueSkillHub.verify(envelope(payload(1, skillJson("Bad Name"))), k))
        assertNull(YueSkillHub.verify(envelope(payload(1, skillJson("ok_name", version = 0))), k))
        assertNull(YueSkillHub.verify(envelope(payload(1, skillJson("ok_name", instr = "x".repeat(YueSkillHub.MAX_INSTRUCTIONS + 1)))), k))
        assertNull(YueSkillHub.verify(envelope(payload(1, skillJson("dup_one"), skillJson("dup_one"))), k))
        assertNull(YueSkillHub.verify(envelope(payload(0, skillJson("ok_name"))), k))
        assertNotNull(YueSkillHub.verify(envelope(payload(1, skillJson("ok_name"))), k))
    }

    // endregion

    // region merge rules

    @Test
    fun catalogUpdatesBuiltinsButNeverUserSkillsOrDeletedOnes() {
        val repo = YueAiRepository(ctx)
        repo.seedDefaultSkillsIfEmpty()
        val builtin = repo.listSkills(64).first { it.name == "yue_browser_expert" }
        assertEquals(YueAiRepository.SOURCE_BUILTIN, builtin.source)

        repo.saveSkill("my_flow", "pho bo", "user text")
        repo.deleteSkill("morning_briefing")

        val catalog = YueSkillHub.verify(
            envelope(
                payload(
                    2,
                    skillJson("yue_browser_expert", version = 2, instr = "hub text"),
                    skillJson("my_flow", version = 5, instr = "hub would overwrite"),
                    skillJson("morning_briefing", version = 3, instr = "back again?"),
                    skillJson("new_auto"),
                    skillJson("optional_one", auto = false)
                )
            ),
            testKeys.public
        )!!
        val changed = YueSkillHub.apply(ctx, catalog)
        assertEquals(2, changed) // yue_browser_expert + new_auto

        val all = repo.listSkills(64, includeDisabled = true).associateBy { it.name }
        assertEquals("hub text", all.getValue("yue_browser_expert").instructions)
        assertEquals(YueAiRepository.SOURCE_HUB, all.getValue("yue_browser_expert").source)
        assertEquals("user text", all.getValue("my_flow").instructions)
        assertFalse("a skill the user deleted stays deleted", "morning_briefing" in all)
        assertTrue("new_auto" in all)
        assertFalse("optional skills wait for the user", "optional_one" in all)

        // Same or lower version: no change.
        assertEquals(0, YueSkillHub.apply(ctx, catalog))

        // The user adds the optional one, and may bring back the deleted one.
        assertTrue(YueSkillHub.install(ctx, catalog.skills.first { it.skill.name == "optional_one" }))
        assertTrue(YueSkillHub.install(ctx, catalog.skills.first { it.skill.name == "morning_briefing" }))
        assertTrue(repo.hasSkill("optional_one") && repo.hasSkill("morning_briefing"))

        // Withdrawal removes catalog skills only.
        YueSkillHub.apply(ctx, YueSkillHub.Catalog(3, emptyList(), listOf("new_auto", "my_flow")))
        assertFalse(repo.hasSkill("new_auto"))
        assertTrue(repo.hasSkill("my_flow"))
    }

    @Test
    fun disabledSkillsAreNotUsed() {
        val repo = YueAiRepository(ctx)
        repo.saveSkill("noodle_guide", "pho bo", "Cook pho")
        assertTrue(repo.matchSkills("nau pho bo the nao").any { it.name == "noodle_guide" })
        repo.setSkillEnabled("noodle_guide", false)
        assertTrue(repo.matchSkills("nau pho bo the nao").none { it.name == "noodle_guide" })
        assertTrue(repo.listSkills(64, includeDisabled = true).any { it.name == "noodle_guide" && !it.enabled })
    }

    @Test
    fun databaseFromVersion13Upgrades() {
        val name = "yue_browser.db"
        ctx.deleteDatabase(name)
        val f = ctx.getDatabasePath(name).apply { parentFile?.mkdirs() }
        SQLiteDatabase.openOrCreateDatabase(f, null).use { db ->
            db.execSQL("CREATE TABLE ai_skills (name TEXT PRIMARY KEY NOT NULL, trigger_keywords TEXT NOT NULL, instructions TEXT NOT NULL, updated_ms INTEGER NOT NULL)")
            db.execSQL("INSERT INTO ai_skills VALUES ('yue_browser_expert', 'yue', 'old', 1)")
            db.execSQL("INSERT INTO ai_skills VALUES ('taught', 'abc', 'mine', 2)")
            db.version = 13
        }
        YueDbHelper(ctx).use { h ->
            val db = h.writableDatabase
            val cols = db.rawQuery("PRAGMA table_info(ai_skills)", null).use { c -> buildSet { while (c.moveToNext()) add(c.getString(1)) } }
            assertTrue(cols.containsAll(listOf("source", "version", "enabled")))
            db.rawQuery("SELECT COUNT(*) FROM ai_reminders", null).use { assertTrue(it.moveToFirst()) }
            db.rawQuery("SELECT COUNT(*) FROM page_watches", null).use { assertTrue(it.moveToFirst()) }
        }
        val repo = YueAiRepository(ctx)
        repo.seedDefaultSkillsIfEmpty()
        val all = repo.listSkills(64, includeDisabled = true).associateBy { it.name }
        assertEquals(YueAiRepository.SOURCE_BUILTIN, all.getValue("yue_browser_expert").source)
        assertEquals(YueAiRepository.SOURCE_USER, all.getValue("taught").source)
    }

    // endregion

    // region reminders

    @Test
    fun parsesReminderTimes() {
        val now = Calendar.getInstance().apply { set(2026, Calendar.DECEMBER, 18, 16, 30, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis
        fun hm(ms: Long) = Calendar.getInstance().apply { timeInMillis = ms }.let { "${it.get(Calendar.DAY_OF_MONTH)} ${it.get(Calendar.HOUR_OF_DAY)}:${it.get(Calendar.MINUTE)}" }
        assertEquals("19 15:0", hm(YueAgentScheduling.parseAt("2026-12-19 15:00", now)!!))
        assertEquals("19 15:0", hm(YueAgentScheduling.parseAt("2026-12-19T15:00:00", now)!!))
        assertEquals("19 15:0", hm(YueAgentScheduling.parseAt("19/12/2026 15:00", now)!!))
        assertEquals("18 20:0", hm(YueAgentScheduling.parseAt("20:00", now)!!))
        assertEquals("19 8:0", hm(YueAgentScheduling.parseAt("8h00", now)!!)) // passed today, so tomorrow
        assertNull(YueAgentScheduling.parseAt("chiều mai", now))
        assertNull(YueAgentScheduling.parseAt("2026-02-30 10:00", now))
    }

    @Test
    fun reminderToolAddsListsAndCancels() {
        val add = YueAgentScheduling.reminder(ctx, JSONObject().put("action", "add").put("text", "Gọi khách").put("in_minutes", 30))
        assertTrue(add.json.toString(), add.json.getBoolean("ok"))
        assertEquals("reminder", add.card?.kind)
        val past = YueAgentScheduling.reminder(ctx, JSONObject().put("action", "add").put("text", "x").put("at", "2020-01-01 10:00"))
        assertFalse(past.json.getBoolean("ok"))
        val noTime = YueAgentScheduling.reminder(ctx, JSONObject().put("action", "add").put("text", "x"))
        assertFalse(noTime.json.getBoolean("ok"))
        val list = YueAgentScheduling.reminder(ctx, JSONObject().put("action", "list"))
        assertEquals(1, list.json.getInt("count"))
        val id = list.json.getJSONArray("reminders").getJSONObject(0).getLong("id")
        YueReminders.snooze(ctx, id, 5)
        assertTrue(YueReminders.get(ctx, id)!!.dueMs > System.currentTimeMillis())
        assertTrue(YueAgentScheduling.reminder(ctx, JSONObject().put("action", "cancel").put("id", id)).json.getBoolean("ok"))
        assertEquals(0, YueReminders.list(ctx).size)
    }

    // endregion

    // region page watch

    private val page1 = """
        Truyện Nguyệt Hạ
        Chương 127: Gió thu thổi qua mái hiên cũ.
        Chương 128: Đêm trăng tĩnh lặng bên hồ.
        Cập nhật 5 phút trước
        12.345 lượt xem
        Bản quyền thuộc về tác giả và nhóm dịch truyện.
    """.trimIndent()

    @Test
    fun watchDiffFindsNewTextAndIgnoresNoise() {
        val old = YuePageWatch.hashes(YuePageWatch.lines(page1)).toSet()
        val noisy = page1.replace("5 phút trước", "1 phút trước").replace("12.345", "12.400")
        assertTrue(YuePageWatch.diff(old, YuePageWatch.lines(noisy), "").newLines.isEmpty())

        val newChapter = page1 + "\nChương 129: Người lữ khách dừng chân bên cầu đá."
        val d = YuePageWatch.diff(old, YuePageWatch.lines(newChapter), "")
        assertEquals(listOf("Chương 129: Người lữ khách dừng chân bên cầu đá."), d.newLines)
        // Keyword without diacritics still matches.
        assertEquals(1, YuePageWatch.diff(old, YuePageWatch.lines(newChapter), "chuong").newLines.size)
        assertTrue(YuePageWatch.diff(old, YuePageWatch.lines(newChapter), "còn hàng").newLines.isEmpty())

        assertTrue(YuePageWatch.diff(emptySet(), YuePageWatch.lines(page1), "").baseline)
    }

    @Test
    fun watchDiffTreatsAWhollyDifferentPageAsLayout() {
        val old = YuePageWatch.hashes(YuePageWatch.lines((1..10).joinToString("\n") { "Dòng nội dung số $it của trang cũ" })).toSet()
        val other = (1..10).joinToString("\n") { "Một bố cục hoàn toàn khác, dòng $it" }
        val d = YuePageWatch.diff(old, YuePageWatch.lines(other), "")
        assertTrue(d.relayout)
        assertTrue(d.newLines.isEmpty())
    }

    @Test
    fun hashesSurviveStorage() {
        val h = YuePageWatch.hashes(YuePageWatch.lines(page1))
        assertEquals(h.toSet(), YuePageWatch.decode(YuePageWatch.encode(h)))
    }

    // endregion

    @Test
    fun publishedSkillsMatchTheRightQuestions() {
        val repo = YueAiRepository(ctx)
        repo.seedDefaultSkillsIfEmpty()
        val catalog = YueSkillHub.verify(File("../../cloudflare-worker/rules/ai-skills.json").readText())!!
        YueSkillHub.apply(ctx, catalog)
        fun top(q: String) = repo.matchSkills(q).map { it.name }
        assertEquals("honor_notifications", top("Honor của em Zalo không báo, thông báo trễ quá").firstOrNull())
        assertTrue(top("máy Honor nội địa có cài được CH Play không").contains("honor_china_rom"))
        assertTrue(top("Magic 6 tụt pin nhanh và nóng máy").contains("honor_battery_heat"))
        assertTrue(top("rằm tháng giêng năm nay là ngày mấy dương lịch").contains("lunar_calendar_helper"))
        assertTrue(top("ngày giỗ ông 12/3 âm lịch").contains("lunar_calendar_helper"))
        assertTrue(top("so sánh giá iPhone 17 trên Shopee với Thế Giới Di Động").contains("smart_shopping"))
        assertTrue(top("tải TichPhong Share ở đâu").contains("tich_phong_ecosystem"))
        // Everyday words must not pull these skills in.
        val quiet = setOf("lunar_calendar_helper", "honor_china_rom")
        for (q in listOf("bây giờ là mấy giờ", "máy 8GB RAM có đủ không", "dịch câu này sang tiếng Việt", "Gemini với ChatGPT cái nào hay")) {
            assertTrue("$q -> ${top(q)}", top(q).none { it in quiet })
        }
    }
}
