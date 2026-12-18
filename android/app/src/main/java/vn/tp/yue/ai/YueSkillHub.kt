package vn.tp.yue.ai

import android.content.Context
import android.util.Base64
import org.json.JSONObject
import vn.tp.yue.data.YueHub
import java.security.KeyFactory
import java.security.PublicKey
import java.security.Signature
import java.security.spec.X509EncodedKeySpec

/**
 * A Yue's skill catalog on Yue Hub (`/ai-skills.json`), so skills improve between app releases.
 *
 * The catalog is signed with the maintainer's P-256 key (see `scripts/sign_ai_skills.py`); a copy
 * that fails the signature, is older than the one already applied, or breaks the size rules is
 * ignored. Skills are instructions only: they can use the tools A Yue already has, and the tools
 * still ask before anything sensitive.
 */
object YueSkillHub {

    data class CatalogSkill(
        val skill: YueAiRepository.AiSkill,
        val titleVi: String,
        val titleEn: String,
        val summaryVi: String,
        val summaryEn: String,
        /** Installed for everyone; otherwise listed in the catalog for the user to add. */
        val auto: Boolean
    ) {
        fun title(isVi: Boolean) = (if (isVi) titleVi else titleEn).ifBlank { skill.name }
        fun summary(isVi: Boolean) = if (isVi) summaryVi else summaryEn
    }

    data class Catalog(val revision: Int, val skills: List<CatalogSkill>, val withdraw: List<String>)

    private const val PATH = "/ai-skills.json"
    private const val PREFS = "yue_ai_skill_hub"
    private const val K_PAYLOAD = "payload"
    private const val K_REVISION = "revision"
    private const val K_CHECKED = "checked_ms"
    private const val K_OK = "last_ok"
    private const val K_APP_UPDATE_MS = "app_update_ms"
    private const val FRESH_MS = 12 * 60 * 60 * 1000L
    private const val RETRY_MS = 60 * 60 * 1000L

    const val MAX_PAYLOAD = 96 * 1024
    const val MAX_SKILLS = 40
    const val MAX_TRIGGERS = 300
    const val MAX_INSTRUCTIONS = 2400
    private val NAME_RE = Regex("^[a-z0-9_]{3,48}$")

    /** X.509 SubjectPublicKeyInfo of the catalog signing key (P-256). */
    private const val PUBLIC_KEY_B64 =
        "MFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAEx9HgItkGr4yk6N5qJVABVJxDTjU0xc1zAxt8mSD8e/gcddJtfc3TD9shUOzq+6BX1YWeHL6nRBcixEqcKiiR2Q=="

    private val publicKey: PublicKey by lazy { decodeKey(PUBLIC_KEY_B64) }

    fun decodeKey(b64: String): PublicKey =
        KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(Base64.decode(b64, Base64.DEFAULT)))

    /** Checks the envelope `{payload, sig}` and returns the parsed catalog, or null when anything is off. */
    fun verify(envelope: String, key: PublicKey = publicKey): Catalog? = runCatching {
        val env = JSONObject(envelope)
        val payload = env.getString("payload")
        if (payload.length > MAX_PAYLOAD) return null
        val sig = Base64.decode(env.getString("sig"), Base64.DEFAULT)
        val ok = Signature.getInstance("SHA256withECDSA").run {
            initVerify(key)
            update(payload.toByteArray(Charsets.UTF_8))
            verify(sig)
        }
        if (!ok) return null
        parse(payload)
    }.getOrNull()

    private fun parse(payload: String): Catalog? {
        val root = JSONObject(payload)
        if (root.optInt("schema") != 1) return null
        val revision = root.optInt("revision")
        if (revision <= 0) return null
        val arr = root.optJSONArray("skills") ?: return null
        if (arr.length() > MAX_SKILLS) return null
        val skills = ArrayList<CatalogSkill>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val name = o.optString("name")
            val version = o.optInt("version")
            val triggers = o.optString("triggers").trim()
            val instructions = o.optString("instructions").trim()
            if (!NAME_RE.matches(name) || version <= 0 || instructions.isEmpty()) return null
            if (triggers.length > MAX_TRIGGERS || instructions.length > MAX_INSTRUCTIONS) return null
            val title = o.optJSONObject("title") ?: JSONObject()
            val summary = o.optJSONObject("summary") ?: JSONObject()
            skills.add(
                CatalogSkill(
                    YueAiRepository.AiSkill(name, triggers, instructions, YueAiRepository.SOURCE_HUB, version),
                    title.optString("vi").take(60), title.optString("en").take(60),
                    summary.optString("vi").take(200), summary.optString("en").take(200),
                    o.optBoolean("auto", true)
                )
            )
        }
        if (skills.map { it.skill.name }.toSet().size != skills.size) return null
        val withdraw = root.optJSONArray("withdraw")?.let { w -> (0 until w.length()).map { w.optString(it) }.filter { NAME_RE.matches(it) } }.orEmpty()
        return Catalog(revision, skills, withdraw)
    }

    /** The last verified catalog, for the skill manager's "more skills" list. */
    fun cached(ctx: Context): Catalog? {
        val p = prefs(ctx).getString(K_PAYLOAD, null) ?: return null
        return runCatching { parse(p) }.getOrNull()
    }

    fun lastCheckOk(ctx: Context): Boolean = prefs(ctx).getBoolean(K_OK, false)

    private fun appUpdateTime(ctx: Context): Long = runCatching {
        ctx.packageManager.getPackageInfo(ctx.packageName, 0).lastUpdateTime
    }.getOrDefault(0L)

    private fun hasRetiredLinks(payload: String?): Boolean = payload != null && (
        payload.contains("thienluan.tichphongthienson.info.vn", ignoreCase = true) ||
            payload.contains("thienmenh.tichphongthienson.info.vn", ignoreCase = true)
        )

    /** Network; call off the main thread. */
    fun refreshIfStale(ctx: Context) {
        val p = prefs(ctx)
        val force = appUpdateTime(ctx) != p.getLong(K_APP_UPDATE_MS, 0L) || hasRetiredLinks(p.getString(K_PAYLOAD, null))
        val wait = if (p.getBoolean(K_OK, false)) FRESH_MS else RETRY_MS
        if (!force && System.currentTimeMillis() - p.getLong(K_CHECKED, 0L) < wait) return
        refresh(ctx)
    }

    /** Fetches, verifies and applies the catalog. Returns the number of skills added or updated, or -1 on failure. */
    fun refresh(ctx: Context): Int {
        val p = prefs(ctx)
        val raw = YueHub.fetchText(PATH, maxBytes = MAX_PAYLOAD * 2)
        val catalog = raw?.let { verify(it) }
        val updateMs = appUpdateTime(ctx)
        p.edit().putLong(K_CHECKED, System.currentTimeMillis()).putBoolean(K_OK, catalog != null).apply()
        if (catalog == null) return -1
        // Never step back to an older catalog, whoever serves it.
        if (catalog.revision < p.getInt(K_REVISION, 0)) {
            p.edit().putLong(K_APP_UPDATE_MS, updateMs).apply()
            return 0
        }
        val changed = apply(ctx, catalog)
        p.edit()
            .putString(K_PAYLOAD, JSONObject(raw).getString("payload"))
            .putInt(K_REVISION, catalog.revision)
            .putLong(K_APP_UPDATE_MS, updateMs)
            .apply()
        return changed
    }

    fun apply(ctx: Context, catalog: Catalog): Int {
        val repo = YueAiRepository(ctx)
        repo.seedDefaultSkillsIfEmpty()
        var changed = 0
        for (name in catalog.withdraw) repo.withdrawHubSkill(name)
        for (c in catalog.skills) {
            // Optional skills update in place once the user has added them.
            if (!c.auto && !repo.hasSkill(c.skill.name)) continue
            if (repo.applyHubSkill(c.skill)) changed++
        }
        return changed
    }

    /** Adds an optional catalog skill the user picked. */
    fun install(ctx: Context, c: CatalogSkill): Boolean = YueAiRepository(ctx).applyHubSkill(c.skill, install = true)

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
