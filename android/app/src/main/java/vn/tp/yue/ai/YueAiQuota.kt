package vn.tp.yue.ai

import android.content.Context
import org.json.JSONObject
import java.security.MessageDigest
import java.util.Calendar
import java.util.TimeZone

enum class AiBlockScope { SLOT, KEY, MODEL }

enum class AiBlockKind { MINUTE, DAY, BUSY, DEAD_MODEL, BAD_KEY }

data class AiBlock(val scope: AiBlockScope, val kind: AiBlockKind, val untilMs: Long, val dailyLimit: Int = 0)

/**
 * Pure quota bookkeeping: which key+model is exhausted, until when, and how much was used today.
 * Keys are only ever stored as a short SHA-256 tag.
 */
class AiQuotaLedger(private val now: () -> Long = System::currentTimeMillis) {
    private data class Usage(var day: Long, var requests: Int, var tokens: Long)

    private val blocks = HashMap<String, Pair<Long, AiBlockKind>>()
    private val usage = HashMap<String, Usage>()
    private val limits = HashMap<String, Int>()
    private val strikes = HashMap<String, Int>()

    private fun keyTag(provider: AiProvider, key: String) = "${provider.id}:${hash(key)}"
    private fun slotId(provider: AiProvider, key: String, model: String) = "${keyTag(provider, key)}|$model"
    private fun modelId(provider: AiProvider, model: String) = "${provider.id}|$model"

    @Synchronized
    fun blockedUntil(provider: AiProvider, key: String, model: String): Long {
        val t = now()
        return listOf(slotId(provider, key, model), keyTag(provider, key), modelId(provider, model))
            .maxOf { blocks[it]?.first?.takeIf { until -> until > t } ?: 0L }
    }

    @Synchronized
    fun blockKind(provider: AiProvider, key: String, model: String): AiBlockKind? {
        val t = now()
        return listOf(keyTag(provider, key), modelId(provider, model), slotId(provider, key, model))
            .mapNotNull { blocks[it] }.filter { it.first > t }.maxByOrNull { it.first }?.second
    }

    @Synchronized
    fun apply(provider: AiProvider, key: String, model: String, block: AiBlock) {
        val id = when (block.scope) {
            AiBlockScope.SLOT -> slotId(provider, key, model)
            AiBlockScope.KEY -> keyTag(provider, key)
            AiBlockScope.MODEL -> modelId(provider, model)
        }
        blocks[id] = block.untilMs to block.kind
        if (block.dailyLimit > 0) limits[slotId(provider, key, model)] = block.dailyLimit
    }

    /**
     * Rests an overloaded or slow model. Repeat offenders rest longer so one question pays for the
     * discovery, not every question; lite models are the safety net and always come back quickly.
     */
    @Synchronized
    fun markBusy(provider: AiProvider, key: String, model: String, slow: Boolean) {
        val id = slotId(provider, key, model)
        val n = (strikes[id] ?: 0) + if (slow) 3 else 1
        strikes[id] = n
        val rest = if (YueAiRouter.isLite(model)) BUSY_STEPS[0] else BUSY_STEPS[(n - 1).coerceAtMost(BUSY_STEPS.lastIndex)]
        blocks[id] = (now() + rest) to AiBlockKind.BUSY
    }

    /** A re-saved key gets a fresh try instead of inheriting an old "bad key" verdict; real limits stay. */
    @Synchronized
    fun clearBadKey(provider: AiProvider, key: String) {
        val id = keyTag(provider, key)
        if (blocks[id]?.second == AiBlockKind.BAD_KEY) blocks.remove(id)
    }

    @Synchronized
    fun recordRequest(provider: AiProvider, key: String, model: String) {
        current(provider, slotId(provider, key, model)).requests++
    }

    @Synchronized
    fun recordSuccess(provider: AiProvider, key: String, model: String, tokens: Long, dailyLimit: Int) {
        val id = slotId(provider, key, model)
        current(provider, id).tokens += tokens
        if (dailyLimit > 0) limits[id] = dailyLimit
        blocks.remove(id)
        strikes.remove(id)
    }

    @Synchronized
    fun requestsToday(provider: AiProvider, key: String, model: String): Int =
        current(provider, slotId(provider, key, model)).requests

    @Synchronized
    fun dailyLimit(provider: AiProvider, key: String, model: String): Int =
        limits[slotId(provider, key, model)] ?: 0

    @Synchronized
    fun requestsToday(provider: AiProvider): Int {
        val day = dayIndex(provider, now())
        return usage.filter { it.key.startsWith("${provider.id}:") && it.value.day == day }.values.sumOf { it.requests }
    }

    fun isRunningLow(provider: AiProvider, key: String, model: String): Boolean {
        val limit = dailyLimit(provider, key, model)
        return limit > 0 && requestsToday(provider, key, model) >= limit * 8 / 10
    }

    private fun current(provider: AiProvider, id: String): Usage {
        val day = dayIndex(provider, now())
        val u = usage.getOrPut(id) { Usage(day, 0, 0L) }
        if (u.day != day) {
            u.day = day
            u.requests = 0
            u.tokens = 0L
        }
        return u
    }

    @Synchronized
    fun toJson(): String {
        val t = now()
        val b = JSONObject()
        for ((k, v) in blocks) if (v.first > t) b.put(k, JSONObject().put("u", v.first).put("k", v.second.name))
        val u = JSONObject()
        for ((k, v) in usage) {
            if (v.requests > 0) u.put(k, JSONObject().put("d", v.day).put("r", v.requests).put("t", v.tokens))
        }
        val l = JSONObject()
        for ((k, v) in limits) l.put(k, v)
        return JSONObject().put("blocks", b).put("usage", u).put("limits", l).toString()
    }

    @Synchronized
    fun loadJson(raw: String) {
        val root = runCatching { JSONObject(raw) }.getOrNull() ?: return
        root.optJSONObject("blocks")?.let { o ->
            for (k in o.keys()) {
                val e = o.optJSONObject(k) ?: continue
                val kind = AiBlockKind.entries.firstOrNull { it.name == e.optString("k") } ?: continue
                blocks[k] = e.optLong("u") to kind
            }
        }
        root.optJSONObject("usage")?.let { o ->
            for (k in o.keys()) {
                val e = o.optJSONObject(k) ?: continue
                usage[k] = Usage(e.optLong("d"), e.optInt("r"), e.optLong("t"))
            }
        }
        root.optJSONObject("limits")?.let { o -> for (k in o.keys()) limits[k] = o.optInt(k) }
    }

    companion object {
        private const val MINUTE = 60_000L
        private const val DAY = 24 * 60 * MINUTE
        private val BUSY_STEPS = longArrayOf(45_000L, 3 * MINUTE, 10 * MINUTE, 30 * MINUTE)

        private val DAILY_RE = Regex("(?i)(per[\\s_-]?day|\\bTPD\\b|\\bRPD\\b|daily)")
        private val RETRY_DELAY_RE = Regex("\"retryDelay\"\\s*:\\s*\"([0-9.]+)s\"")
        private val TRY_AGAIN_RE = Regex("(?i)try again in\\s+(?:(\\d+)h)?(?:(\\d+)m(?!s))?(?:([0-9.]+)(ms|s))?")
        private val QUOTA_VALUE_RE = Regex("\"quotaValue\"\\s*:\\s*\"?(\\d+)")
        private val ZERO_LIMIT_RE = Regex("(?i)limit:\\s*0\\b")
        private val BAD_KEY_RE = Regex("(?i)(api key not valid|api_key_invalid|api key expired|invalid api key)")
        private val DEAD_MODEL_RE = Regex(
            "(?i)(decommissioned|model_not_found|no longer (?:available|supported)|does not exist|is not found for api version|not supported for generatecontent|unknown model|invalid model)"
        )

        private fun hash(key: String): String =
            MessageDigest.getInstance("SHA-256").digest(key.toByteArray())
                .take(5).joinToString("") { "%02x".format(it) }

        /** Gemini resets at midnight Pacific; the other services count in UTC days. */
        private fun zoneOf(provider: AiProvider): TimeZone =
            TimeZone.getTimeZone(if (provider == AiProvider.GEMINI) "America/Los_Angeles" else "UTC")

        fun nextResetMs(provider: AiProvider, nowMs: Long): Long = Calendar.getInstance(zoneOf(provider)).apply {
            timeInMillis = nowMs
            add(Calendar.DAY_OF_YEAR, 1)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis

        private fun dayIndex(provider: AiProvider, nowMs: Long): Long =
            Math.floorDiv(nowMs + zoneOf(provider).getOffset(nowMs), DAY)

        /** Server-provided wait in ms, or null when the response carries none. */
        fun parseWaitMs(headers: Map<String, String>, body: String, nowMs: Long): Long? {
            headers["retry-after"]?.trim()?.toDoubleOrNull()?.let { return (it * 1000).toLong() }
            RETRY_DELAY_RE.find(body)?.let { m -> m.groupValues[1].toDoubleOrNull()?.let { return (it * 1000).toLong() } }
            TRY_AGAIN_RE.find(body)?.let { m ->
                val h = m.groupValues[1].toLongOrNull() ?: 0L
                val min = m.groupValues[2].toLongOrNull() ?: 0L
                val v = m.groupValues[3].toDoubleOrNull() ?: 0.0
                val tail = if (m.groupValues[4] == "ms") v else v * 1000
                val total = h * 60 * MINUTE + min * MINUTE + tail.toLong()
                if (total > 0) return total
            }
            val reset = headers["x-ratelimit-reset"]?.trim()?.toLongOrNull()
            // OpenRouter sends an epoch in milliseconds; ignore anything that is not plausibly one.
            if (reset != null && reset > nowMs && reset - nowMs < 2 * DAY) return reset - nowMs
            return null
        }

        /** Maps one failed response to a block, or null when the failure says nothing about quota or availability. */
        fun classify(
            provider: AiProvider,
            code: Int,
            headers: Map<String, String>,
            body: String,
            nowMs: Long
        ): AiBlock? {
            fun block(scope: AiBlockScope, kind: AiBlockKind, waitMs: Long, limit: Int = 0) =
                AiBlock(scope, kind, nowMs + waitMs, limit)

            return when {
                code == 401 || (code == 400 && BAD_KEY_RE.containsMatchIn(body)) ->
                    block(AiBlockScope.KEY, AiBlockKind.BAD_KEY, 10 * MINUTE)
                // NVIDIA and Groq answer 403 when only this model is closed to the account.
                code == 403 && (provider == AiProvider.NVIDIA || body.contains("model", ignoreCase = true)) ->
                    block(AiBlockScope.SLOT, AiBlockKind.DEAD_MODEL, DAY)
                code == 403 -> block(AiBlockScope.KEY, AiBlockKind.BAD_KEY, 10 * MINUTE)
                code == 402 -> block(AiBlockScope.KEY, AiBlockKind.DAY, DAY)
                code == 404 && body.contains("No endpoints", ignoreCase = true) ->
                    block(AiBlockScope.SLOT, AiBlockKind.BUSY, 30 * MINUTE)
                code == 404 || code == 410 || (code == 400 && DEAD_MODEL_RE.containsMatchIn(body)) ->
                    block(AiBlockScope.MODEL, AiBlockKind.DEAD_MODEL, DAY)
                code == 429 -> {
                    val scope = if (body.contains("free-models-per", ignoreCase = true)) AiBlockScope.KEY else AiBlockScope.SLOT
                    val wait = parseWaitMs(headers, body, nowMs)
                    when {
                        ZERO_LIMIT_RE.containsMatchIn(body) -> block(scope, AiBlockKind.DAY, DAY)
                        DAILY_RE.containsMatchIn(body) -> {
                            // Gemini attaches a misleading short retryDelay to daily errors, so use its reset time.
                            val until = if (wait != null && provider != AiProvider.GEMINI) nowMs + wait
                            else nextResetMs(provider, nowMs)
                            val limit = QUOTA_VALUE_RE.find(body)?.groupValues?.get(1)?.toIntOrNull() ?: 0
                            AiBlock(scope, AiBlockKind.DAY, until, limit)
                        }
                        else -> block(scope, AiBlockKind.MINUTE, (wait ?: MINUTE).coerceIn(2_000L, 60 * MINUTE))
                    }
                }
                code == 408 || code in 500..599 -> block(AiBlockScope.SLOT, AiBlockKind.BUSY, 45_000L)
                else -> null
            }
        }
    }
}

/** Process-wide ledger persisted in app-private preferences so limits survive an app restart. */
object YueAiQuota {
    private const val PREF = "yue_ai_quota"
    private const val K_STATE = "state"

    @Volatile private var cached: AiQuotaLedger? = null

    fun ledger(ctx: Context): AiQuotaLedger = cached ?: synchronized(this) {
        cached ?: AiQuotaLedger().also {
            it.loadJson(prefs(ctx).getString(K_STATE, "").orEmpty())
            cached = it
        }
    }

    fun persist(ctx: Context) {
        val l = cached ?: return
        prefs(ctx).edit().putString(K_STATE, l.toJson()).apply()
    }

    internal fun resetForTest() {
        cached = null
    }

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)
}
