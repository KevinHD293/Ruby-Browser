package vn.tp.yue.ai

import android.content.ContentValues
import android.content.Context
import vn.tp.yue.data.YueDbHelper
import java.text.Normalizer
import java.util.Locale

/**
 * SQLite-backed persistence for A Yue multi-session chat history.
 */
class YueAiRepository(context: Context) {
    private val appCtx = context.applicationContext
    private val dbHelper = YueDbHelper(appCtx)

    fun createSession(
        title: String,
        personaId: String,
        providerId: String,
        model: String = ""
    ): Long {
        val now = System.currentTimeMillis()
        val cv = ContentValues().apply {
            put("title", title.take(80).ifBlank { "A Yue" })
            put("persona_id", personaId)
            put("provider", providerId)
            put("model", model)
            put("created_ms", now)
            put("updated_ms", now)
        }
        return dbHelper.writableDatabase.insert("ai_sessions", null, cv)
    }

    fun listSessions(limit: Int = 40): List<AiSession> {
        val out = ArrayList<AiSession>()
        dbHelper.readableDatabase.rawQuery(
            "SELECT id, title, persona_id, provider, model, created_ms, updated_ms FROM ai_sessions ORDER BY updated_ms DESC LIMIT ?",
            arrayOf(limit.toString())
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    AiSession(
                        id = c.getLong(0),
                        title = c.getString(1),
                        personaId = c.getString(2),
                        providerId = c.getString(3),
                        model = c.getString(4),
                        createdMs = c.getLong(5),
                        updatedMs = c.getLong(6)
                    )
                )
            }
        }
        return out
    }

    fun renameSession(sessionId: Long, title: String) {
        val clean = title.trim().take(80)
        if (clean.isEmpty()) return
        val cv = ContentValues().apply {
            put("title", clean)
            put("updated_ms", System.currentTimeMillis())
        }
        dbHelper.writableDatabase.update("ai_sessions", cv, "id = ?", arrayOf(sessionId.toString()))
    }

    fun deleteSession(sessionId: Long) {
        val db = dbHelper.writableDatabase
        db.delete("ai_messages", "session_id = ?", arrayOf(sessionId.toString()))
        db.delete("ai_sessions", "id = ?", arrayOf(sessionId.toString()))
        summaryPrefs().edit().remove("text_$sessionId").remove("upto_$sessionId").apply()
    }

    fun appendMessage(
        sessionId: Long,
        role: String,
        content: String,
        attachedUrl: String = "",
        attachedTitle: String = "",
        cardsJson: String = ""
    ): Long {
        val now = System.currentTimeMillis()
        val db = dbHelper.writableDatabase
        val cv = ContentValues().apply {
            put("session_id", sessionId)
            put("role", role)
            put("content", content)
            put("attached_url", attachedUrl)
            put("attached_title", attachedTitle)
            put("cards_json", cardsJson)
            put("created_ms", now)
        }
        val msgId = db.insert("ai_messages", null, cv)
        val scv = ContentValues().apply { put("updated_ms", now) }
        db.update("ai_sessions", scv, "id = ?", arrayOf(sessionId.toString()))
        return msgId
    }

    fun updateMessageContent(msgId: Long, newContent: String) {
        if (msgId <= 0L) return
        dbHelper.writableDatabase.update(
            "ai_messages",
            ContentValues().apply { put("content", newContent) },
            "id = ?",
            arrayOf(msgId.toString())
        )
    }

    fun getMessages(sessionId: Long): List<AiMessage> {
        val out = ArrayList<AiMessage>()
        dbHelper.readableDatabase.rawQuery(
            "SELECT id, session_id, role, content, attached_url, attached_title, created_ms, cards_json FROM ai_messages WHERE session_id = ? ORDER BY id ASC",
            arrayOf(sessionId.toString())
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    AiMessage(
                        id = c.getLong(0),
                        sessionId = c.getLong(1),
                        role = c.getString(2),
                        content = c.getString(3),
                        attachedUrl = c.getString(4),
                        attachedTitle = c.getString(5),
                        createdMs = c.getLong(6),
                        cardsJson = c.getString(7)
                    )
                )
            }
        }
        return out
    }

    fun saveMemory(key: String, value: String) {
        val cleanK = key.trim().take(60)
        val cleanV = value.trim().take(240)
        if (cleanK.isEmpty() || cleanV.isEmpty()) return
        val cv = ContentValues().apply {
            put("k", cleanK)
            put("v", cleanV)
            put("updated_ms", System.currentTimeMillis())
        }
        dbHelper.writableDatabase.insertWithOnConflict("ai_memory", null, cv, android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun listMemories(limit: Int = 24): List<Pair<String, String>> {
        val out = ArrayList<Pair<String, String>>()
        dbHelper.readableDatabase.rawQuery(
            "SELECT k, v FROM ai_memory ORDER BY updated_ms DESC LIMIT ?",
            arrayOf(limit.toString())
        ).use { c ->
            while (c.moveToNext()) {
                out.add(c.getString(0) to c.getString(1))
            }
        }
        return out
    }

    fun deleteMemory(key: String) {
        dbHelper.writableDatabase.delete("ai_memory", "k = ?", arrayOf(key))
    }

    fun clearMemories() {
        dbHelper.writableDatabase.delete("ai_memory", null, null)
    }

    /** [source] is `builtin` (shipped in the APK), `hub` (from the signed Yue Hub catalog) or `user` (taught by the user). */
    data class AiSkill(
        val name: String,
        val triggerKeywords: String,
        val instructions: String,
        val source: String = SOURCE_USER,
        val version: Int = 0,
        val enabled: Boolean = true
    )

    /** A skill the user (or A Yue on their request) writes is theirs: catalog updates never touch it. */
    fun saveSkill(name: String, triggerKeywords: String, instructions: String) {
        val cleanName = name.trim().take(60)
        val cleanInstr = instructions.trim().take(500)
        if (cleanName.isEmpty() || cleanInstr.isEmpty()) return
        val cv = ContentValues().apply {
            put("name", cleanName)
            put("trigger_keywords", triggerKeywords.trim().take(200))
            put("instructions", cleanInstr)
            put("updated_ms", System.currentTimeMillis())
            put("source", SOURCE_USER)
            put("version", 0)
            put("enabled", 1)
        }
        dbHelper.writableDatabase.insertWithOnConflict("ai_skills", null, cv, android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE)
        forgetRemovedSkill(cleanName)
    }

    /** Enabled skills only, unless [includeDisabled]; the manager sheet shows every one. */
    fun listSkills(limit: Int = 24, includeDisabled: Boolean = false): List<AiSkill> {
        val out = ArrayList<AiSkill>()
        dbHelper.readableDatabase.rawQuery(
            "SELECT name, trigger_keywords, instructions, source, version, enabled FROM ai_skills" +
                (if (includeDisabled) "" else " WHERE enabled = 1") +
                " ORDER BY updated_ms DESC LIMIT ?",
            arrayOf(limit.toString())
        ).use { c ->
            while (c.moveToNext()) {
                out.add(AiSkill(c.getString(0), c.getString(1), c.getString(2), c.getString(3), c.getInt(4), c.getInt(5) == 1))
            }
        }
        return out
    }

    fun setSkillEnabled(name: String, enabled: Boolean) {
        val cv = ContentValues().apply { put("enabled", if (enabled) 1 else 0) }
        dbHelper.writableDatabase.update("ai_skills", cv, "name = ?", arrayOf(name))
    }

    /**
     * Applies one skill from the signed Yue Hub catalog. A skill the user wrote under the same name
     * is left alone, and so is a catalog skill the user deleted, unless [install] says they asked for it now.
     * Returns true when the row was added or changed.
     */
    fun applyHubSkill(skill: AiSkill, install: Boolean = false): Boolean {
        val db = dbHelper.writableDatabase
        val existing = db.rawQuery("SELECT source, version FROM ai_skills WHERE name = ?", arrayOf(skill.name)).use { c ->
            if (c.moveToFirst()) c.getString(0) to c.getInt(1) else null
        }
        if (existing == null && !install && skill.name in removedSkills()) return false
        if (existing != null && existing.first == SOURCE_USER) return false
        if (existing != null && existing.second >= skill.version) return false
        val cv = ContentValues().apply {
            put("name", skill.name)
            put("trigger_keywords", skill.triggerKeywords)
            put("instructions", skill.instructions)
            put("updated_ms", System.currentTimeMillis())
            put("source", SOURCE_HUB)
            put("version", skill.version)
        }
        if (existing == null) {
            cv.put("enabled", 1)
            db.insert("ai_skills", null, cv)
        } else {
            db.update("ai_skills", cv, "name = ?", arrayOf(skill.name))
        }
        forgetRemovedSkill(skill.name)
        return true
    }

    /** Catalog withdrawals remove only skills that still come from the catalog or the APK. */
    fun withdrawHubSkill(name: String) {
        dbHelper.writableDatabase.delete("ai_skills", "name = ? AND source != ?", arrayOf(name, SOURCE_USER))
    }

    fun hasSkill(name: String): Boolean =
        dbHelper.readableDatabase.rawQuery("SELECT 1 FROM ai_skills WHERE name = ?", arrayOf(name)).use { it.moveToFirst() }

    private fun removedSkills(): Set<String> =
        appCtx.getSharedPreferences(PREF_META, Context.MODE_PRIVATE).getStringSet(K_REMOVED_SKILLS, emptySet()) ?: emptySet()

    private fun forgetRemovedSkill(name: String) {
        val cur = removedSkills()
        if (name !in cur) return
        appCtx.getSharedPreferences(PREF_META, Context.MODE_PRIVATE).edit().putStringSet(K_REMOVED_SKILLS, cur - name).apply()
    }

    fun matchSkills(query: String): List<AiSkill> {
        // Whole words only, so a short trigger never fires from inside a longer word.
        val normQ = " " + normalizeText(query).replace(NON_WORD_RE, " ").trim() + " "
        if (normQ.isBlank()) return emptyList()
        val scored = ArrayList<Pair<Int, AiSkill>>()
        for (sk in listSkills(64)) {
            val triggers = sk.triggerKeywords.split(',', ';').map { normalizeText(it) }.filter { it.length >= 2 }
            var score = 0
            for (t in triggers) {
                if (normQ.contains(" $t ")) score += if (t.contains(' ')) 3 else 2
            }
            if (normQ.contains(" " + normalizeText(sk.name) + " ")) score += 2
            if (score > 0) scored.add(score to sk)
        }
        return scored.sortedByDescending { it.first }.map { it.second }.take(2)
    }

    fun getUserDisplayName(): String {
        val explicit = YueAiKeyStore.getUserCallName(appCtx)
        if (explicit.isNotEmpty()) return explicit
        val mems = listMemories()
        val nameKeys = setOf("ten_nguoi_dung", "ten", "name", "user_name", "xung_ho", "ten_ban")
        val match = mems.firstOrNull { normalizeText(it.first) in nameKeys } ?: return ""
        return match.second.trim().take(28)
    }

    fun clearStoredUserNames() {
        val nameKeys = setOf("ten_nguoi_dung", "ten", "name", "user_name", "xung_ho", "ten_ban")
        for ((k, _) in listMemories()) {
            if (normalizeText(k) in nameKeys) {
                deleteMemory(k)
            }
        }
    }

    fun getSkillByName(name: String): AiSkill? {
        val norm = normalizeText(name)
        return listSkills(64).firstOrNull { normalizeText(it.name) == norm || normalizeText(it.name).contains(norm) }
    }

    /** Level-0 Progressive Disclosure index (~150 tokens) so the model knows what skills can be lazy-loaded via `load_skill`. */
    fun skillIndexBlock(): String {
        val skills = listSkills(32)
        if (skills.isEmpty()) return ""
        return skills.joinToString(", ") { it.name }
    }

    /** Seeds 12 high-value assistant skills on first launch and upgrades built-in skills cleanly without overwriting user edits. */
    fun seedDefaultSkillsIfEmpty() {
        val count = dbHelper.readableDatabase.rawQuery("SELECT COUNT(*) FROM ai_skills", null).use { c ->
            if (c.moveToFirst()) c.getInt(0) else 0
        }
        val metaPrefs = appCtx.getSharedPreferences(PREF_META, Context.MODE_PRIVATE)
        val savedVer = metaPrefs.getInt(K_BUILTIN_SKILLS_VER, 0)
        if (count > 0 && savedVer >= BUILTIN_SKILLS_VERSION) return
        val now = System.currentTimeMillis()
        val defaults = listOf(
            AiSkill(
                "multi_source_research",
                "nghien cuu, tim hieu ky, kiem chung, doi chieu, nen mua, so sanh, tong hop nguon, research",
                "Goi `research` mot lan voi cau hoi day du (them alt_query bang tieng Anh neu chu de quoc te). Tra loi: ket luan truoc, sau do cac y chinh, moi so lieu kem [so nguon]; neu cac nguon mau thuan thi neu ro; cuoi bai liet ke nguon voi link. Nguon nao chi co tieu de thi khong suy dien them."
            ),
            AiSkill(
                "yue_browser_expert",
                "yue browser, trinh duyet yue, yue, a yue, tich phong, yueui, yue eq, yue voice, theme yth, kinh mo, frosted glass, shields, tinh nang yue, nang cap yue, changelog, nhat ky thay doi, bo cuc yue, kho giao dien, kho tien ich, trinh duyet nay",
                "QUY TAC CUNG: TUYET DOI KHONG goi `web_search` cho cau hoi ve Yue Browser, A Yue hay He sinh thai Tich Phong Thien Son (tranh nham voi thu vien GUI 'yue' hay du an trung ten tren mang). Chi tra loi dua tren tri thuc noi bo chinh thuc: Yue Browser la trinh duyet Android sieu nhe (~6 MB) loi Kotlin + Rust (libyue_core), zero telemetry, phat trien boi Tich Phong (doccosau) tai https://yue.tichphongthienson.info.vn. Giao dien & Theme: 6 bo cuc thanh cong cu tu an (Yue UI Thanh noi, Thanh day gon, Thanh tren chuan, Hai tang doi xung, Cum kep duoi day, Thanh tab ngang), Kinh mo Frosted Glass (RenderNode/AGSL), he thong Theme .yth (JSON/ZIP + WebP) & Kho giao dien Cloudflare Worker, mac dinh YueUI Theme + 8 theme Tich Phong Co Phong (Xanh Co Phong, Thuy Mac Son Thuy, Cung Dinh Hoang Kim, Do Tram, Tim Mong Mo, Zen, Tet Nguyen Dan, Tich Phong Dark), ho tro Tablet/May gap >= 600dp. Media & Tien ich (.user.js): Tai YouTube 360p-1080p MP4 & gop DASH 1 cham, trinh phat video native (vuot tua co thumbnail, phong tran GPU, nghe nen + hen gio tat, PiP); Yue Voice (Microsoft Edge Neural TTS mien phi >300 giong, tu doi giong theo ngon ngu, to sang tung tu, dao dong Magic Capsule/HyperIsland/Now Bar); Yue EQ (10 bang tan, Psycho Bass, LUFS, 14 kieu am vom 3D, tu nhan loa ngoai vs tai nghe/DAC). Bao mat & Tro ly: Yue Shields (AdGuard Base + EasyList, CNAME uncloak, chan nhay trang khi bam play, khong chen script vao trang xac minh Cloudflare/captcha), mo trang bi nha mang chan (hoi nguoi dung truoc), DNS DoH/DoT (nhat ky 300 truy van), tai da luong 4-8 luong + HLS/DASH, Dau trang thu muc & Doc offline, Kho mat khau AES-256-GCM, tuy chon giu/dong tab dang mo khi xoa du lieu, tai lieu SDK developers.html, va Tro ly A Yue (nghien cuu nhieu nguon co dan nguon, nhac viec, theo doi trang va bao khi trang thay doi, kho ky nang tu cap nhat tu Yue Hub, tu dinh vi thoi tiet, cau noi 2 chieu Tich Phong Nhac Quan, cau noi dich YOYO Honor, pool nhieu nha cung cap AI)."
            ),
            AiSkill(
                "morning_briefing",
                "chao buoi sang, ban tin sang, hom nay co gi, ke hoach hom nay",
                "Tom tat dau ngay trong 4 muc ngan gon: (1) Ngay gio hien tai, (2) Goi `get_current_location_weather` truoc de lay vi tri & thoi tiet truc tiep (chi dung `web_search` khi can tin tuc chung), (3) Nhac lich trinh hoac ghi nho ca nhan, (4) Goi y nhac sang tren Nhac Quan."
            ),
            AiSkill(
                "yoyo_screen_translator",
                "dich man hinh, dich anh man hinh, translate screen, yoyo, tieng trung tren man hinh, chup man hinh",
                "Khi co anh man hinh hoac van ban tren man hinh can dich: (1) Dich toan bo noi dung nhin thay sang tieng Viet tu nhien (ho tro Trung, Anh, Nhat, Han...), giu dung thu tu tu tren xuong duoi, bo qua thanh trang thai gio/pin; (2) Neu la giao dien app, menu cai dat hoac thong bao loi (dac biet YOYO/app Trung Quoc), giai thich ngan gon tac dung tung nut bam quan trong; (3) Neu user muon nho YOYO, dich sang tieng Trung gian the qua handoff_assistant."
            ),
            AiSkill(
                "deep_article_analyst",
                "tom tat, y chinh, phan tich bai, kiem chung, doc sau",
                "Doc noi dung trang dang mo hoac dung `web_search` + `fetch_page_text` roi trinh bay ro: (1) 3 luan diem cot loi, (2) So lieu/diem can luu y, (3) Ket luan hanh dong kem link nguon."
            ),
            AiSkill(
                "voice_rambler_polisher",
                "nhan sep, viet mail, soan tin, soan bai, viet lai, chinh van",
                "Chuan hoa loi noi nhap/nhieu tu dem thanh van ban chuyen nghiep dung ngu canh: xuat 1 ban chinh lich su de dung ngay + 1 ban rut gon, dong thoi goi tool `prepare_call_or_sms` hoac `device_action(email)` neu co nguoi nhan."
            ),
            AiSkill(
                "focus_sleep_ritual",
                "lam viec tap trung, ngu ngon, thu gian, hoc bai, nghi thuc",
                "Thuc thi chuoi thu gian tron goi bang `nhacquan_bridge`: uu tien chinh EQ (Sao Truc / Thien Dinh / Dem Khuya), phat nhac Co Phong hoac Toa Thien, va dat `sleep_timer` 30-45 phut khi ngu ngon."
            ),
            AiSkill(
                "cophong_curator",
                "tao playlist, lap playlist, tuyen tap, goi y nhac, co phong, tri am",
                "Phan biet ro: tao/goi y playlist -> `ask_triam` (save_playlist=true); phat bai trong kho -> `play_song`; YouTube/MV -> chi dung `chieu_am_search` khi user noi ro Chieu Am/YouTube/MV; kho ca nhan -> `vault_play`."
            ),
            AiSkill(
                "browser_power_pilot",
                "luu dau trang, an danh, doc to bai, chan quang cao, shields, tab moi",
                "Dung `browser_control` de luu trang hien tai vao dau trang, mo tab moi/an danh, bat tat Shields hoac ho tro doc noi dung tab."
            ),
            AiSkill(
                "smart_math_code_helper",
                "tinh toan, phep tinh, tinh giup, quy doi, loi code, debug, toi uu ham, thuat toan",
                "Phep tinh toan hoc/don vi co ban uu tien tra loi chinh xac tuc thi; voi code/debug/kien truc thi phan tich nguyen nhan goc truoc roi dua doan ma sach se co giai thich ngan."
            ),
            AiSkill(
                "cross_app_navigator",
                "chi duong, quan nao gan day, cho nao gan day, dat bao thuc, hen gio, cai dat may, wifi, bluetooth",
                "Ket hop `web_search` khi hoi review dia diem roi mo Google Maps (`device_action`), hoac mo thang hen gio, bao thuc, lich va bang cai dat he thong."
            ),
            AiSkill(
                "recall_companion",
                "hom truoc, lan truoc, da noi gi, nho lai, quen mat",
                "Kiem tra kho `ai_memory` va chu dong goi `recall_past_chats` de doi chieu ngu canh cac phien tro chuyen cu, giu mach hoi thoai xuyen suot."
            )
        )
        val upgradeNames = setOf("yue_browser_expert", "morning_briefing", "yoyo_screen_translator")
        val db = dbHelper.writableDatabase
        if (count > 0 && savedVer < BUILTIN_SKILLS_VERSION) {
            db.execSQL(
                "DELETE FROM ai_skills WHERE source != ? AND (LOWER(instructions) LIKE '%thienluan.tichphongthienson.info.vn%' OR LOWER(instructions) LIKE '%thienmenh.tichphongthienson.info.vn%')",
                arrayOf(SOURCE_USER)
            )
        }
        if (count > 0 && savedVer < 4) {
            // Rows seeded before v4 have no source; built-in names go back to the catalog so it can update them.
            val names = defaults.map { it.name }
            db.execSQL(
                "UPDATE ai_skills SET source = '$SOURCE_BUILTIN' WHERE source = '$SOURCE_USER' AND name IN (${names.joinToString(",") { "?" }})",
                names.toTypedArray()
            )
        }
        for (sk in defaults) {
            val cv = ContentValues().apply {
                put("name", sk.name)
                put("trigger_keywords", sk.triggerKeywords)
                put("instructions", sk.instructions)
                put("updated_ms", now)
                put("source", SOURCE_BUILTIN)
            }
            val oldTriggers = V2_TRIGGERS[sk.name]
            if (count > 0 && savedVer == 2) {
                // Existing installs: add what is new and fix untouched triggers; edits and deletions stay.
                if (sk.name == "multi_source_research") db.insertWithOnConflict("ai_skills", null, cv, android.database.sqlite.SQLiteDatabase.CONFLICT_IGNORE)
                else if (oldTriggers != null) db.update("ai_skills", cv, "name = ? AND trigger_keywords = ?", arrayOf(sk.name, oldTriggers))
                continue
            }
            val strategy = if (count > 0 && savedVer < BUILTIN_SKILLS_VERSION && sk.name in upgradeNames) {
                android.database.sqlite.SQLiteDatabase.CONFLICT_REPLACE
            } else {
                android.database.sqlite.SQLiteDatabase.CONFLICT_IGNORE
            }
            db.insertWithOnConflict("ai_skills", null, cv, strategy)
        }
        metaPrefs.edit().putInt(K_BUILTIN_SKILLS_VER, BUILTIN_SKILLS_VERSION).apply()
    }

    /** Zero-token passive extractor saving clear user preferences/identity facts automatically. */
    fun extractAndSavePassiveMemories(rawPrompt: String) {
        val text = rawPrompt.trim()
        if (text.length < 8 || text.length > 260) return
        val rules = listOf(
            Regex("(?i)(?:tên (?:anh|tôi|em|mình) là|gọi (?:anh|tôi|mình) là)\\s+([\\p{L}0-9 ]{2,28})[,\\.!?]?") to "ten_nguoi_dung",
            Regex("(?i)(?:anh|tôi|mình) thích (?:nghe |uống |làm |đọc )?([^,\\.!?]{3,60})") to "so_thich",
            Regex("(?i)(?:anh|tôi|mình) hay (?:dùng|nghe|làm việc|ngủ)\\s+([^,\\.!?]{3,60})") to "thoi_quen"
        )
        for ((re, key) in rules) {
            val m = re.find(text) ?: continue
            val valStr = m.groupValues[1].trim()
            if (valStr.isNotEmpty() && !valStr.contains("gì", ignoreCase = true) && !valStr.contains("nào", ignoreCase = true)) {
                saveMemory(key, valStr)
            }
        }
    }

    /** AI-written summary of the older part of a chat, or "" when the chat is still short. */
    fun storedSummary(sessionId: Long): String =
        summaryPrefs().getString("text_$sessionId", "").orEmpty()

    /**
     * Refreshes the stored summary once enough new messages piled up. Costs one light request roughly
     * every [SUMMARY_EVERY] messages, and is skipped while quota is tight.
     */
    suspend fun refreshSummaryIfNeeded(sessionId: Long) {
        val all = getMessages(sessionId).filter { it.role == "user" || it.role == "assistant" }
        val done = summaryPrefs().getInt("upto_$sessionId", 0)
        val target = all.size - SUMMARY_KEEP_RECENT
        if (target - done < SUMMARY_EVERY || !YueAiClient.hasSpareQuota(appCtx)) return
        val body = all.subList(done, target).joinToString("\n") {
            (if (it.role == "user") "Người dùng: " else "A Yue: ") + it.content.take(900)
        }
        val previous = storedSummary(sessionId)
        val text = YueAiClient.quickComplete(
            appCtx,
            prompt = (if (previous.isBlank()) "" else "Tóm tắt trước đó:\n$previous\n\n") + "Đoạn mới:\n$body",
            systemPrompt = "Gộp thành bản tóm tắt tối đa 12 gạch đầu dòng bằng ngôn ngữ của người dùng: chủ đề, quyết định, số liệu, tên riêng, yêu cầu còn dang dở. Chỉ xuất bản tóm tắt."
        )
        if (text.isBlank()) return
        summaryPrefs().edit().putString("text_$sessionId", text.take(3_000)).putInt("upto_$sessionId", target).apply()
    }

    private fun summaryPrefs() = appCtx.getSharedPreferences("yue_ai_summaries", Context.MODE_PRIVATE)

    private fun normalizeText(s: String): String =
        Normalizer.normalize(s.lowercase(Locale.ROOT), Normalizer.Form.NFD)
            .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
            .replace('đ', 'd')
            .replace(Regex("\\s+"), " ")
            .trim()

    /** Remembered, so a catalog update does not bring the skill back. */
    fun deleteSkill(name: String) {
        dbHelper.writableDatabase.delete("ai_skills", "name = ?", arrayOf(name))
        appCtx.getSharedPreferences(PREF_META, Context.MODE_PRIVATE).edit().putStringSet(K_REMOVED_SKILLS, removedSkills() + name).apply()
    }

    fun recallMessages(keyword: String, excludeSessionId: Long, limit: Int = 6): List<Pair<String, String>> {
        val q = keyword.trim()
        val recent = ArrayList<Pair<String, String>>()
        dbHelper.readableDatabase.rawQuery(
            "SELECT s.title, m.role || ': ' || m.content FROM ai_messages m JOIN ai_sessions s ON m.session_id = s.id WHERE m.role != 'notice' AND m.session_id != ? ORDER BY m.created_ms DESC LIMIT 120",
            arrayOf(excludeSessionId.toString())
        ).use { c ->
            while (c.moveToNext()) {
                val title = c.getString(0).orEmpty()
                val body = c.getString(1).orEmpty()
                if (body.isNotBlank()) recent.add(title to body)
            }
        }
        if (recent.isEmpty()) return emptyList()
        if (q.isNotEmpty() && vn.tp.yue.nativecore.YueNative.ensureLoaded()) {
            val arr = org.json.JSONArray()
            for (i in recent.indices) {
                arr.put(
                    org.json.JSONObject()
                        .put("i", i)
                        .put("t", recent[i].first)
                        .put("b", recent[i].second.take(360))
                )
            }
            val rankedRaw = vn.tp.yue.nativecore.YueNative.nativeAiRankCandidates(q, arr.toString(), limit)
            val rankedIdx = runCatching { org.json.JSONArray(rankedRaw) }.getOrNull()
            if (rankedIdx != null && rankedIdx.length() > 0) {
                val out = ArrayList<Pair<String, String>>(rankedIdx.length())
                for (k in 0 until rankedIdx.length()) {
                    val idx = rankedIdx.optInt(k, -1)
                    if (idx in recent.indices) {
                        val item = recent[idx]
                        out.add(item.first to item.second.take(320))
                    }
                }
                if (out.isNotEmpty()) return out
            }
        }
        val clean = "%$q%"
        val out = ArrayList<Pair<String, String>>()
        dbHelper.readableDatabase.rawQuery(
            "SELECT s.title, m.role || ': ' || m.content FROM ai_messages m JOIN ai_sessions s ON m.session_id = s.id WHERE m.role != 'notice' AND m.session_id != ? AND m.content LIKE ? ORDER BY m.created_ms DESC LIMIT ?",
            arrayOf(excludeSessionId.toString(), clean, limit.toString())
        ).use { c ->
            while (c.moveToNext()) {
                out.add(c.getString(0) to c.getString(1).take(320))
            }
        }
        return out
    }

    /** Zero-token local pattern counter: suggests saving a personal skill on the 3rd similar request. */
    fun recordPromptPatternAndSuggestSkill(prompt: String, alreadyMatched: Boolean): String? {
        val clean = prompt.trim()
        if (alreadyMatched || clean.length < 20 || clean.length > 180) return null
        val norm = Normalizer.normalize(clean.lowercase(Locale.ROOT), Normalizer.Form.NFD)
            .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
            .replace(Regex("[\\u0111\\u0110]"), "d")
        val stop = setOf("anh", "em", "toi", "minh", "ban", "cho", "giup", "voi", "cua", "nay", "nhe", "nha", "duoc", "khong", "the", "nao", "la", "gi", "va", "hay", "hay", "cac")
        val words = norm.split(NON_WORD_RE).filter { it.length >= 2 && it !in stop }.distinct().take(4)
        if (words.size < 3) return null
        val sig = words.take(3).sorted().joinToString("_")
        val prefs = appCtx.getSharedPreferences(PREF_PATTERN, Context.MODE_PRIVATE)
        if (prefs.getBoolean("done_$sig", false)) return null
        val count = prefs.getInt("cnt_$sig", 0) + 1
        if (count >= 3) {
            prefs.edit().putInt("cnt_$sig", count).putBoolean("done_$sig", true).apply()
            return clean.take(90)
        }
        prefs.edit().putInt("cnt_$sig", count).apply()
        return null
    }

    companion object {
        private const val PREF_META = "yue_ai_repo_meta"
        private const val PREF_PATTERN = "yue_ai_skill_patterns"
        private const val K_BUILTIN_SKILLS_VER = "builtin_skills_version"
        private const val K_REMOVED_SKILLS = "removed_skill_names"
        const val SOURCE_BUILTIN = "builtin"
        const val SOURCE_HUB = "hub"
        const val SOURCE_USER = "user"
        private const val BUILTIN_SKILLS_VERSION = 6
        private val NON_WORD_RE = Regex("[^\\p{L}\\p{N}]+")

        /** Triggers shipped in version 2 that were too broad. */
        private val V2_TRIGGERS = mapOf(
            "yoyo_screen_translator" to "dich man hinh, dich giup, dich cau nay, yoyo noi gi, tieng trung",
            "smart_math_code_helper" to "tinh, quy doi, ty gia, loi code, debug, toi uu ham, thuat toan",
            "cross_app_navigator" to "chi duong, gan day, dat bao thuc, hen gio, cai dat, wifi, bluetooth",
            "recall_companion" to "hom truoc, lan truoc, da noi, nho lai, quen mat"
        )
        private const val SUMMARY_KEEP_RECENT = 8
        private const val SUMMARY_EVERY = 12
    }
}
