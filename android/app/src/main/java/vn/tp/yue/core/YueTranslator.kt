package vn.tp.yue.core

import android.content.Context
import org.json.JSONArray
import vn.tp.yue.data.YuePrefsClient
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale

/**
 * Lightweight Chrome-style in-place WebView DOM translator backed by dual Google Translate
 * `translate_a/t` endpoints (primary `gtx`, fallback `clients5` dict-chrome-ex with 60s cooldown).
 * Uses repeated `q=` form parameters for exact JSON array alignment (zero marker drift).
 */
object YueTranslator {
    data class LangOption(val code: String, val label: String)

    val LANGUAGES = listOf(
        LangOption("vi", "Tiếng Việt"),
        LangOption("en", "English"),
        LangOption("zh-CN", "Chinese (zh-CN)"),
        LangOption("zh-TW", "Chinese Traditional (zh-TW)"),
        LangOption("ja", "Japanese (ja)"),
        LangOption("ko", "Korean (ko)"),
        LangOption("fr", "Français"),
        LangOption("de", "Deutsch"),
        LangOption("es", "Español"),
        LangOption("ru", "Русский"),
        LangOption("th", "Thai (th)"),
        LangOption("id", "Bahasa Indonesia")
    )

    private const val ENDPOINT_PRIMARY = "https://translate.googleapis.com/translate_a/t?client=gtx&dj=0"
    private const val ENDPOINT_FALLBACK = "https://clients5.google.com/translate_a/t?client=dict-chrome-ex"
    private const val COOLDOWN_MS = 60_000L
    private const val MAX_SPLIT_DEPTH = 4

    @Volatile private var primaryBlockedUntilMs = 0L

    fun sameLanguage(detected: String?, target: String?): Boolean {
        if (detected.isNullOrBlank() || target.isNullOrBlank()) return false
        val a = detected.trim().lowercase(Locale.ROOT)
        val b = target.trim().lowercase(Locale.ROOT)
        if (a == b) return true
        if (a.startsWith("zh") || b.startsWith("zh")) return false
        return a.substringBefore('-') == b.substringBefore('-')
    }

    fun defaultTargetLang(ctx: Context): String {
        val saved = YuePrefsClient.getString(ctx, YuePrefsClient.KEY_TRANSLATE_LANG, "")
        if (saved.isNotEmpty() && LANGUAGES.any { it.code == saved }) return saved
        val appLang = YuePrefsClient.getString(ctx, YuePrefsClient.KEY_LANGUAGE, "system")
        return when {
            appLang == "vi" -> "vi"
            appLang == "en" -> "en"
            ctx.resources.configuration.locales[0]?.language == "vi" -> "vi"
            else -> "en"
        }
    }

    fun defaultSourceLang(ctx: Context): String {
        val saved = YuePrefsClient.getString(ctx, YuePrefsClient.KEY_TRANSLATE_SOURCE_LANG, "auto")
        return if (saved == "auto" || LANGUAGES.any { it.code == saved }) saved else "auto"
    }

    fun isNeverTranslateHost(ctx: Context, host: String): Boolean {
        if (host.isBlank()) return false
        val raw = YuePrefsClient.getString(ctx, YuePrefsClient.KEY_TRANSLATE_NEVER_HOSTS, "")
        return raw.split('\n').any { it.equals(host, ignoreCase = true) }
    }

    fun setNeverTranslateHost(ctx: Context, host: String, never: Boolean) {
        if (host.isBlank()) return
        val set = YuePrefsClient.getString(ctx, YuePrefsClient.KEY_TRANSLATE_NEVER_HOSTS, "")
            .split('\n')
            .map { it.trim().lowercase() }
            .filter { it.isNotEmpty() }
            .toMutableSet()
        if (never) set.add(host.lowercase()) else set.remove(host.lowercase())
        YuePrefsClient.putString(ctx, YuePrefsClient.KEY_TRANSLATE_NEVER_HOSTS, set.joinToString("\n"))
    }

    fun labelFor(code: String): String =
        if (code == "auto") "Auto" else (LANGUAGES.firstOrNull { it.code == code }?.label ?: code.uppercase())

    /**
     * Parses a `translate_a/t` JSON response (`"text"` or `["text", "lang"]` array elements).
     * Pure JVM so unit tests verify single-item and multi-item shapes cleanly.
     */
    fun parseResponse(body: String, expected: Int, detectedLangOut: Array<String?>? = null): List<String> {
        val arr = JSONArray(body.trim())
        val out = ArrayList<String>(expected)
        if (expected == 1 && arr.length() == 2 && arr.opt(0) is String && arr.opt(1) is String) {
            val maybeLang = arr.getString(1)
            if (maybeLang.length <= 6 && maybeLang.matches(Regex("[a-zA-Z-]+"))) {
                if (detectedLangOut != null && detectedLangOut.isNotEmpty() && detectedLangOut[0] == null) {
                    detectedLangOut[0] = maybeLang
                }
                out += arr.getString(0)
                return out
            }
        }
        for (i in 0 until arr.length()) {
            val item = arr.opt(i)
            if (item is JSONArray) {
                out += item.optString(0, "")
                if (detectedLangOut != null && detectedLangOut.isNotEmpty() && detectedLangOut[0] == null && item.length() > 1) {
                    item.optString(1, "").takeIf { it.isNotEmpty() }?.let { detectedLangOut[0] = it }
                }
            } else {
                out += item?.toString().orEmpty()
            }
        }
        return out
    }

    /** Detects likely language from raw page text when HTML `lang` attribute is absent/wrong. */
    fun guessTextLanguage(sample: String?): String {
        if (sample.isNullOrBlank() || sample.length < 20) return ""
        val s = sample.take(3000)
        val vi = s.count { it in "\u0103\u00e2\u0111\u00ea\u00f4\u01a1\u01b0\u1ea0\u1ef9" || it in '\u1ea0'..'\u1ef9' }
        if (vi.toDouble() / s.length > 0.025) return "vi"
        val cjk = s.count { it in '\u4e00'..'\u9fff' }
        val jp = s.count { it in '\u3040'..'\u30ff' }
        val ko = s.count { it in '\uac00'..'\ud7af' }
        val th = s.count { it in '\u0e00'..'\u0e7f' }
        val cyr = s.count { it in '\u0400'..'\u04ff' }
        return when {
            jp >= 6 -> "ja"
            ko >= 6 -> "ko"
            cjk >= 8 -> "zh-CN"
            th >= 8 -> "th"
            cyr >= 8 -> "ru"
            else -> ""
        }
    }

    fun translateBatch(
        items: List<Pair<Int, String>>,
        targetLang: String,
        sourceLang: String = "auto"
    ): List<Pair<Int, String>> = translateRecursive(items, targetLang, sourceLang.ifBlank { "auto" }, 0)

    private fun translateRecursive(
        items: List<Pair<Int, String>>,
        targetLang: String,
        sourceLang: String,
        depth: Int
    ): List<Pair<Int, String>> {
        if (items.isEmpty()) return emptyList()
        val parsed = requestOnce(items.map { it.second }, targetLang, sourceLang)
        if (parsed != null && parsed.size == items.size) {
            return items.indices.map { pos ->
                val (nodeIdx, orig) = items[pos]
                val lead = orig.takeWhile { it.isWhitespace() }
                val trail = orig.takeLastWhile { it.isWhitespace() }
                nodeIdx to "$lead${parsed[pos]}$trail"
            }
        }
        if (items.size <= 1 || depth >= MAX_SPLIT_DEPTH) return emptyList()
        val mid = items.size / 2
        return translateRecursive(items.subList(0, mid), targetLang, sourceLang, depth + 1) +
            translateRecursive(items.subList(mid, items.size), targetLang, sourceLang, depth + 1)
    }

    private fun requestOnce(texts: List<String>, targetLang: String, sourceLang: String): List<String>? {
        val now = System.currentTimeMillis()
        val tryPrimaryFirst = now >= primaryBlockedUntilMs
        val order = if (tryPrimaryFirst) listOf(ENDPOINT_PRIMARY, ENDPOINT_FALLBACK) else listOf(ENDPOINT_FALLBACK, ENDPOINT_PRIMARY)
        val formBytes = texts.joinToString("&") { t ->
            "q=" + URLEncoder.encode(t.replace('\r', ' ').trim(), "UTF-8")
        }.toByteArray(Charsets.UTF_8)
        val qs = "&sl=${URLEncoder.encode(sourceLang, "UTF-8")}&tl=${URLEncoder.encode(targetLang, "UTF-8")}"

        for (base in order) {
            var conn: HttpURLConnection? = null
            try {
                conn = (URL("$base$qs").openConnection() as HttpURLConnection).apply {
                    connectTimeout = 6_000
                    readTimeout = 8_000
                    requestMethod = "POST"
                    doOutput = true
                    useCaches = false
                    instanceFollowRedirects = false
                    setFixedLengthStreamingMode(formBytes.size)
                    setRequestProperty("Content-Type", "application/x-www-form-urlencoded; charset=UTF-8")
                    setRequestProperty("User-Agent", "Mozilla/5.0")
                }
                conn.outputStream.use { it.write(formBytes) }
                val code = conn.responseCode
                if (code == 429 || code == 302 || code == 301) {
                    if (base == ENDPOINT_PRIMARY) primaryBlockedUntilMs = System.currentTimeMillis() + COOLDOWN_MS
                    continue
                }
                if (code != 200) continue
                val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val res = parseResponse(body, texts.size)
                if (res.size == texts.size) return res
            } catch (_: Exception) {
                continue
            } finally {
                conn?.disconnect()
            }
        }
        return null
    }
}
