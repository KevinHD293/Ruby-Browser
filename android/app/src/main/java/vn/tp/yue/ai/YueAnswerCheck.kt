package vn.tp.yue.ai

import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.TreeMap
import java.util.regex.Pattern

/**
 * Local zero-cost answer verification for A Yue:
 * - Inserts `[n]` citations at passages backed by Gemini `groundingSupports`
 * - Compares figures in the answer against fetched tool/search facts
 * - Marks sentences containing unsupported figures with ` (chưa kiểm chứng)` / ` (unverified)`
 * - Detects queries requiring fresh live sources (`mustHaveSource`)
 */
object YueAnswerCheck {

    const val UNVERIFIED_VI = " (chưa kiểm chứng)"
    const val UNVERIFIED_EN = " (unverified)"

    private const val MAX_PAIRS = 60
    private val CITE_RX = Pattern.compile("\\[\\d{1,2}(?:\\s*,\\s*\\d{1,2})*\\]")
    private val DATE_TIME_RX = Pattern.compile(
        "\\b\\d{1,2}:\\d{2}(?::\\d{2})?\\b|\\b\\d{1,4}[/-]\\d{1,2}(?:[/-]\\d{1,4})?\\b|\\b\\d{1,2}h\\d{0,2}\\b" +
            "|(?i:ngày|tháng|năm|quý|lúc)\\s+\\d{1,4}(?:[/-]\\d{1,4}){0,2}\\b"
    )
    private val NUMBER_RX = Pattern.compile(
        "(?<![\\p{L}\\d])\\d[\\d.,]*(?:\\s*(?i:nghìn|ngàn|triệu|tỷ|tỉ|k|tr)\\b)?",
        Pattern.UNICODE_CASE
    )
    private val LIVE_TOPIC_RX = Regex(
        "(?i)(giá vàng|sjc|doji|pnj|giá xăng|petrolimex|tỷ giá|usd/vnd|vnindex|vn-index|chứng khoán|" +
            "cổ phiếu|bitcoin|btc|eth|crypto|binance|tin nóng|hôm nay giá|mới nhất|lãi suất ngân hàng|luật mới|nghị định)"
    )

    fun mustHaveSource(prompt: String?): Boolean = !prompt.isNullOrBlank() && LIVE_TOPIC_RX.containsMatchIn(prompt)

    /** Adds `[n]` marks after passages cited in Gemini `groundingMetadata` JSON. */
    fun citeFromGrounding(text: String, groundingObj: JSONObject?, sources: MutableList<Pair<String, String>>): String {
        val chunks = groundingObj?.optJSONArray("groundingChunks") ?: return text
        val supports = groundingObj.optJSONArray("groundingSupports") ?: return text
        val at = TreeMap<Int, MutableList<Int>>()
        var next = sources.size + 1
        for (i in 0 until supports.length()) {
            val s = supports.optJSONObject(i) ?: continue
            val seg = s.optJSONObject("segment") ?: continue
            val end = segmentEnd(text, seg)
            val idxs = s.optJSONArray("groundingChunkIndices") ?: continue
            if (end < 0) continue
            for (j in 0 until idxs.length()) {
                val cIdx = idxs.optInt(j, -1)
                if (cIdx !in 0 until chunks.length()) continue
                val web = chunks.optJSONObject(cIdx)?.optJSONObject("web") ?: continue
                val uri = web.optString("uri", "").takeIf { it.startsWith("http") } ?: continue
                val title = web.optString("title", uri).take(80)
                val existingPos = sources.indexOfFirst { it.second == uri }
                val num = if (existingPos >= 0) existingPos + 1 else {
                    sources += ("[$next] $title" to uri)
                    next++
                }
                val list = at.getOrPut(end) { ArrayList() }
                if (num !in list) list += num
            }
        }
        val sb = StringBuilder(text)
        for (pos in at.descendingKeySet()) {
            val mark = buildString {
                append(' ')
                for (n in at[pos]!!) append('[').append(n).append(']')
            }
            sb.insert(pos.coerceIn(0, sb.length), mark)
        }
        return sb.toString()
    }

    internal fun segmentEnd(text: String, seg: JSONObject): Int {
        val part = seg.optString("text", "").trim()
        val byByte = if (seg.has("endIndex")) charIndexForUtf8Byte(text, seg.optInt("endIndex", -1)) else -1
        var end = -1
        if (part.isNotEmpty()) {
            var idx = text.indexOf(part)
            while (idx >= 0) {
                val x = idx + part.length
                if (end < 0 || (byByte >= 0 && kotlin.math.abs(x - byByte) < kotlin.math.abs(end - byByte))) end = x
                idx = text.indexOf(part, idx + 1)
            }
            if (end < 0) return -1
        } else {
            end = byByte
        }
        while (end in 1 until text.length && text[end] == '*') end++
        return end
    }

    private fun charIndexForUtf8Byte(text: String, targetBytes: Int): Int {
        if (targetBytes < 0) return -1
        var bytes = 0
        var i = 0
        while (i < text.length) {
            if (bytes >= targetBytes) return i
            val cp = text.codePointAt(i)
            bytes += String(Character.toChars(cp)).toByteArray(StandardCharsets.UTF_8).size
            i += Character.charCount(cp)
        }
        return text.length
    }

    fun unknownNumbers(answer: String, facts: String): List<String> {
        val known = ArrayList<Double>()
        for (t in extractNumbers(facts)) known.addAll(parseValues(t))
        val out = ArrayList<String>()
        for (t in extractNumbers(answer)) {
            if (!isTrivial(t) && !isSupported(t, known) && t !in out) out += t
        }
        return out
    }

    private fun extractNumbers(text: String): List<String> {
        val cleaned = DATE_TIME_RX.matcher(CITE_RX.matcher(text).replaceAll(" ")).replaceAll(" ")
            .replace("**", "")
            .replace(Regex("(?m)^\\s*\\d{1,2}[.)]\\s"), " ")
        val out = ArrayList<String>()
        val m = NUMBER_RX.matcher(cleaned)
        while (m.find()) out += m.group().trimEnd('.', ',').trim()
        return out
    }

    private fun isTrivial(token: String): Boolean = token.matches(Regex("\\d{1,2}")) && (token.toIntOrNull() ?: 99) <= 12

    fun parseValues(token: String): List<Double> {
        val out = ArrayList<Double>()
        var t = token.lowercase(Locale.ROOT).trim()
        var unit = 1.0
        val um = Pattern.compile("\\s*(nghìn|ngàn|k|triệu|tr|tỷ|tỉ)$").matcher(t)
        if (um.find()) {
            val w = um.group(1).orEmpty()
            unit = when {
                w.startsWith("tr") -> 1e6
                w == "tỷ" || w == "tỉ" -> 1e9
                else -> 1e3
            }
            t = t.substring(0, um.start())
        }
        t = t.trimEnd('.', ',')
        val seps = t.count { it == '.' || it == ',' }
        if (seps == 0) {
            t.toDoubleOrNull()?.let { out += it * unit }
            return out
        }
        val last = maxOf(t.lastIndexOf('.'), t.lastIndexOf(','))
        val groups = t.matches(Regex("\\d{1,3}(?:[.,]\\d{3})+"))
        if (groups) t.replace(".", "").replace(",", "").toDoubleOrNull()?.let { out += it * unit }
        val both = '.' in t && ',' in t
        if (!groups || seps == 1 || both) {
            val norm = t.substring(0, last).replace(".", "").replace(",", "") + "." + t.substring(last + 1)
            norm.toDoubleOrNull()?.let { out += it * unit }
        }
        return out
    }

    private fun near(a: Double, b: Double, rel: Double): Boolean =
        kotlin.math.abs(a - b) <= maxOf(1e-9, kotlin.math.abs(b) * rel)

    private fun isSupported(token: String, known: List<Double>): Boolean {
        val rounded = token.lastOrNull()?.isLetter() == true
        for (v in parseValues(token)) {
            for (k in known) {
                if (near(v, k, if (rounded) 0.006 else 0.0005) || kotlin.math.abs(v - Math.rint(k)) < 1e-9 ||
                    near(v, k * 1e3, 0.0005) || near(v, k * 1e6, 0.0005) ||
                    near(v, k * 10.0, 0.0005) || near(v, k / 10.0, 0.0005)
                ) return true
            }
            val n = minOf(MAX_PAIRS, known.size)
            for (i in 0 until n) {
                for (j in 0 until n) {
                    val a = known[i]
                    val b = known[j]
                    if (i != j && a > b && (near(v, a - b, 0.0005) ||
                            (b > 0 && v < 100 && kotlin.math.abs(v - (a - b) / b * 100.0) < 0.06))
                    ) return true
                    if (i <= j && (near(v, a * b, 0.0005) || near(v, a + b, 0.0005))) return true
                }
            }
        }
        return false
    }

    fun markUnsourced(
        text: String,
        facts: String,
        trustCites: Boolean,
        isVi: Boolean,
        unknownOut: MutableList<String> = ArrayList()
    ): String {
        val tag = if (isVi) UNVERIFIED_VI else UNVERIFIED_EN
        val sentRx = Pattern.compile(".+?(?:[.!?…](?:\\*\\*)?(?:\\s*\\[\\d{1,2}\\])*(?=\\s)|$)")
        val lines = text.split('\n')
        val out = StringBuilder(text.length + 64)
        for ((li, line) in lines.withIndex()) {
            if (li > 0) out.append('\n')
            val m = sentRx.matcher(line)
            var from = 0
            while (m.find()) {
                out.append(line, from, m.start()).append(m.group())
                from = m.end()
                val s = m.group()
                if (s.trimEnd().endsWith('?') || extractNumbers(s).none { !isTrivial(it) }) continue
                if (trustCites && CITE_RX.matcher(s).find()) continue
                val bad = unknownNumbers(s, facts)
                if (bad.isNotEmpty()) {
                    out.append(tag)
                    for (x in bad) if (x !in unknownOut) unknownOut += x
                }
            }
            out.append(line.substring(from))
        }
        return out.toString()
    }
}
