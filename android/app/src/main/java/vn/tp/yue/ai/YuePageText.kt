package vn.tp.yue.ai

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import vn.tp.yue.nativecore.YueNative

/** Fits long page text into a prompt: everything when it fits, otherwise the parts that answer the question. */
object YuePageText {
    private const val CHUNK = 900

    private val WHOLE_PAGE_RE = Regex(
        "(?i)(?<![\\p{L}])(tóm tắt|tom tat|ý chính|y chinh|tổng hợp|dịch|dich|phân tích|phan tich|đánh giá|nói gì|noi gi|nội dung|noi dung|" +
            "câu hỏi ôn|trắc nghiệm|summari[sz]e|translate|key points|quiz)(?![\\p{L}])"
    )

    /** Gemini takes long prompts for free; the other free services have small per-minute token limits. */
    fun isRoomy(ctx: Context): Boolean = AiProvider.GEMINI in YueAiKeyStore.getConfiguredPoolProviders(ctx)

    fun forQuestion(ctx: Context, text: String, question: String): String {
        if (!isRoomy(ctx)) return select(text, question, 6_000)
        return if (WHOLE_PAGE_RE.containsMatchIn(question)) headAndTail(clean(text), 40_000) else select(text, question, 14_000)
    }

    /** Keeps the opening plus the best matching passages, in page order. */
    fun select(text: String, question: String, budget: Int): String {
        val body = clean(text)
        if (body.length <= budget) return body
        val chunks = chunk(body)
        val keep = sortedSetOf(0)
        val ranked = runCatching {
            val candidates = JSONArray()
            for ((i, c) in chunks.withIndex()) candidates.put(JSONObject().put("i", i).put("t", "").put("b", c))
            JSONArray(YueNative.nativeAiRankCandidates(question, candidates.toString(), chunks.size))
        }.getOrDefault(JSONArray())
        val order = (0 until ranked.length()).map { ranked.optInt(it, -1) }.filter { it in chunks.indices } + chunks.indices
        var used = chunks[0].length
        for (i in order) {
            if (i in keep) continue
            if (used + chunks[i].length > budget) break
            keep.add(i)
            used += chunks[i].length
        }
        val out = StringBuilder()
        var last = -1
        for (i in keep) {
            if (last >= 0) out.append(if (i == last + 1) " " else "\n[...]\n")
            out.append(chunks[i])
            last = i
        }
        return out.toString()
    }

    private fun headAndTail(body: String, budget: Int): String =
        if (body.length <= budget) body
        else body.take(budget * 7 / 10) + "\n[...]\n" + body.takeLast(budget * 3 / 10)

    private fun clean(text: String): String = text.replace(Regex("\\s+"), " ").trim()

    private fun chunk(body: String): List<String> {
        val out = ArrayList<String>()
        var start = 0
        while (start < body.length) {
            var end = minOf(start + CHUNK, body.length)
            if (end < body.length) {
                val stop = body.lastIndexOf(". ", end)
                val space = body.lastIndexOf(' ', end)
                end = if (stop > start + CHUNK / 2) stop + 1 else if (space > start) space else end
            }
            out.add(body.substring(start, end).trim())
            start = end
        }
        return out
    }
}
