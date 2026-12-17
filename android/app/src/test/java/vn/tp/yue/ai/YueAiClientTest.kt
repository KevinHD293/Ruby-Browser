package vn.tp.yue.ai

import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.util.Collections

/** Runs the real client and Rust core against a local server that imitates provider failures. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class YueAiClientTest {
    private class Reply(val code: Int, val body: String, val cut: Boolean = false)

    private val ctx get() = RuntimeEnvironment.getApplication()
    private val requests = Collections.synchronizedList(ArrayList<Pair<String, JSONObject>>())
    private lateinit var server: ServerSocket
    @Volatile private var failure: Throwable? = null
    private var handler: (model: String, body: JSONObject, n: Int) -> Reply = { _, _, _ -> Reply(500, "") }

    private val gemDaily = """{"error":{"code":429,"details":[{"violations":[{"quotaId":"GenerateRequestsPerDayPerProjectPerModel-FreeTier","quotaValue":"20"}]}]}}"""

    @Before fun start() {
        server = ServerSocket(0, 20, InetAddress.getByName("127.0.0.1"))
        Thread {
            while (!server.isClosed) {
                val socket = runCatching { server.accept() }.getOrNull() ?: break
                Thread { runCatching { socket.use {
                    val input = it.getInputStream()
                    val path = line(input).split(' ').getOrElse(1) { "/" }
                    var length = 0
                    while (true) {
                        val h = line(input)
                        if (h.isEmpty()) break
                        if (h.startsWith("content-length:", true)) length = h.substringAfter(':').trim().toInt()
                    }
                    val body = JSONObject(String(input.readNBytes(length)).ifBlank { "{}" })
                    val model = if (path.contains("/models/")) path.substringAfter("/models/").substringBefore(":") else body.optString("model")
                    requests.add(model to body)
                    val r = runCatching { handler(model, body, requests.size) }
                        .getOrElse { t -> failure = t; Reply(500, "") }
                    val bytes = r.body.toByteArray()
                    // A declared length longer than the body makes the client see a broken connection.
                    val declared = bytes.size + if (r.cut) 500 else 0
                    it.getOutputStream().apply {
                        write("HTTP/1.1 ${r.code} X\r\nContent-Length: $declared\r\nConnection: close\r\n\r\n".toByteArray())
                        write(bytes)
                        flush()
                    }
                } } }.start()
            }
        }.apply { isDaemon = true }.start()
        val base = "http://127.0.0.1:${server.localPort}"
        YueAiClient.baseUrlOf = { base }
        for (p in listOf("yue_ai_quota", "yue_ai_prefs", "yue_ai_models")) ctx.getSharedPreferences(p, 0).edit().clear().commit()
        YueAiQuota.resetForTest()
        YueAiKeyStore.setRawKeys(ctx, AiProvider.GEMINI, "gem-key")
        YueAiKeyStore.setRawKeys(ctx, AiProvider.GROQ, "groq-key")
    }

    @After fun stop() {
        server.close()
        YueAiClient.baseUrlOf = { it.defaultBaseUrl }
        failure?.let { throw it }
    }

    private fun line(input: InputStream): String {
        val sb = StringBuilder()
        while (true) {
            val c = input.read()
            if (c < 0 || c == '\n'.code) break
            if (c != '\r'.code) sb.append(c.toChar())
        }
        return sb.toString()
    }

    private fun gem(text: String, finish: String? = "STOP") = "data: " + JSONObject("""{"candidates":[{"content":{"parts":[{"text":""}]}}]}""").also {
        val c = it.getJSONArray("candidates").getJSONObject(0)
        c.getJSONObject("content").getJSONArray("parts").getJSONObject(0).put("text", text)
        if (finish != null) c.put("finishReason", finish)
    } + "\n\n"

    private fun gemCall(name: String, args: String) =
        """data: {"candidates":[{"content":{"parts":[{"functionCall":{"id":"c1","name":"$name","args":$args},"thoughtSignature":"sig"}]},"finishReason":"STOP"}]}""" + "\n\n"

    private fun oai(text: String) = """data: {"choices":[{"delta":{"content":"$text"},"finish_reason":"stop"}]}""" + "\n\ndata: [DONE]\n\n"

    private fun ask(q: String, history: List<AiMessage> = emptyList(), tools: Boolean = true): String {
        val seen = StringBuilder()
        val out = runBlocking {
            YueAiClient.streamAgentChat(ctx, q, history, "SYS", enableTools = tools, callbacks = YueAiClient.StreamCallbacks(onDelta = { seen.append(it) }))
        }
        assertEquals("streamed text must equal the result", out, seen.toString().trim())
        return out
    }

    private fun models() = requests.map { it.first }

    @Test fun quickQuestionCostsOneRequest() {
        handler = { _, _, _ -> Reply(200, gem("Chào anh")) }
        assertEquals("Chào anh", ask("chào em"))
        assertEquals(listOf("gemini-3.5-flash-lite"), models())
        val gen = requests[0].second.getJSONObject("generationConfig")
        assertEquals("minimal", gen.getJSONObject("thinkingConfig").getString("thinkingLevel"))
        assertFalse(gen.has("temperature"))
    }

    @Test fun dailyLimitIsRememberedAcrossMessagesAndRestart() {
        handler = { m, _, _ -> if (m.startsWith("gemini")) Reply(429, gemDaily) else Reply(200, oai("Groq đây")) }
        assertEquals("Groq đây", ask("chào em"))
        assertEquals(3, models().count { it.startsWith("gemini") })
        requests.clear()
        YueAiQuota.resetForTest()
        assertEquals("Groq đây", ask("chào em lần nữa"))
        // The one Gemini-hosted model not tried yet may be probed; known-exhausted ones may not.
        assertTrue(models().toString(), models().none { it == "gemini-3.5-flash-lite" || it == "gemini-3.1-flash-lite" || it == "gemini-3.6-flash" })
    }

    @Test fun everythingLimitedReportsResetTimeWithoutCalling() {
        handler = { _, _, _ -> Reply(429, gemDaily) }
        runCatching { ask("chào em") }
        repeat(3) { runCatching { ask("chào em") } }
        requests.clear()
        val e = runCatching { ask("chào em") }.exceptionOrNull() as YueAiClient.AiException
        assertEquals(429, e.statusCode)
        assertTrue(e.resumeAtMs > System.currentTimeMillis())
        assertEquals(0, requests.size)
    }

    @Test fun failoverAfterToolKeepsResultAndDoesNotRerun() {
        handler = { m, body, n ->
            when {
                n == 1 -> Reply(200, gemCall("save_memory", """{"key":"mau","value":"xanh"}"""))
                m.startsWith("gem") -> Reply(503, "overloaded")
                else -> {
                    assertTrue(body.toString(), body.getJSONArray("messages").toString().contains("save_memory"))
                    Reply(200, oai("Đã nhớ màu xanh"))
                }
            }
        }
        assertEquals("Đã nhớ màu xanh", ask("nhớ giúp anh thích màu xanh"))
        assertEquals(1, YueAiRepository(ctx).listMemories().count { it.first == "mau" })
    }

    @Test fun brokenStreamContinuesWithoutRepeating() {
        handler = { _, body, n ->
            if (n == 1) Reply(200, gem("Một hai ba ", null), cut = true)
            else {
                val turns = body.getJSONArray("contents")
                assertTrue(turns.toString().contains("Một hai ba"))
                assertEquals("user", turns.getJSONObject(turns.length() - 1).getString("role"))
                Reply(200, gem("bốn năm"))
            }
        }
        assertEquals("Một hai ba bốn năm", ask("đếm đi"))
        assertEquals(2, requests.size)
    }

    @Test fun cutOffAnswerIsContinued() {
        handler = { _, _, n -> Reply(200, if (n == 1) gem("phần một, ", "MAX_TOKENS") else gem("phần hai")) }
        assertEquals("phần một, phần hai", ask("kể chuyện đi"))
    }

    @Test fun signatureReplayedOnlyToSameModel() {
        handler = { _, body, n ->
            if (n == 1) Reply(200, gemCall("recall_past_chats", """{"keyword":"abc"}"""))
            else {
                assertTrue(body.toString().contains("\"thoughtSignature\":\"sig\""))
                assertTrue(body.toString().contains("functionResponse"))
                Reply(200, gem("xong"))
            }
        }
        assertEquals("xong", ask("hôm trước mình nói gì"))
        assertEquals(1, models().distinct().size)
    }

    @Test fun badKeyMovesToNextServiceAtOnce() {
        handler = { m, _, _ -> if (m.startsWith("gem")) Reply(400, """{"error":{"message":"API key not valid."}}""") else Reply(200, oai("ok")) }
        assertEquals("ok", ask("chào em"))
        assertEquals(1, models().count { it.startsWith("gem") })
    }

    @Test fun connectionTestStopsAtBadKey() {
        handler = { _, _, _ -> Reply(400, """{"error":{"message":"API key not valid."}}""") }
        val e = runBlocking { YueAiClient.testConnection(ctx, AiProvider.GEMINI) }.exceptionOrNull() as YueAiClient.AiException
        assertEquals(401, e.statusCode)
        assertEquals(1, requests.size)
    }

    @Test fun lastStepAlwaysAnswers() {
        handler = { _, body, _ ->
            val none = body.optJSONObject("toolConfig")?.toString().orEmpty().contains("NONE")
            Reply(200, if (none) gem("Kết luận") else gemCall("recall_past_chats", """{"keyword":"x${requests.size}"}"""))
        }
        assertEquals("Kết luận", ask("tra giúp anh"))
        assertEquals(5, requests.size)
    }

    @Test fun slowStrongModelIsSkippedThenRested() {
        handler = { m, _, _ ->
            if (m == "gemini-4-hydrogen") Thread.sleep(9_000)
            Reply(200, gem("từ $m"))
        }
        val t = System.currentTimeMillis()
        assertEquals("từ gemini-3-flash-preview", ask("viết code python đọc file csv"))
        assertTrue(System.currentTimeMillis() - t < 8_800)
        requests.clear()
        assertEquals("từ gemini-3-flash-preview", ask("viết code python đọc file json"))
        assertEquals(listOf("gemini-3-flash-preview"), models())
    }

    @Test fun busyModelsAreRetriedWhenNothingElseIsOpen() {
        YueAiKeyStore.setRawKeys(ctx, AiProvider.GROQ, "")
        handler = { _, _, _ -> Reply(503, "overloaded") }
        repeat(2) { runCatching { ask("chào em") } }
        handler = { _, _, _ -> Reply(200, gem("ổn rồi")) }
        assertEquals("ổn rồi", ask("chào em"))
    }

    @Test fun skillsMatchWholeWordsOnly() {
        val repo = YueAiRepository(ctx).apply { seedDefaultSkillsIfEmpty() }
        fun names(q: String) = repo.matchSkills(q).map { it.name }
        for (q in listOf("tình hình thế giới", "máy tính nào tốt", "dịch giúp anh câu này", "tin tức gần đây", "học tiếng Trung bắt đầu từ đâu"))
            assertEquals(q, emptyList<String>(), names(q))
        assertTrue("smart_math_code_helper" in names("tính toán giúp anh 15% của 2 triệu"))
        assertTrue("multi_source_research" in names("so sánh Honor Magic 9 và iPhone 18"))
        assertTrue("yoyo_screen_translator" in names("nhờ YOYO mở đèn pin"))
    }

    @Test fun longPageKeepsTheAnswer() {
        val filler = "Đây là đoạn văn không liên quan gì tới câu hỏi đang cần. ".repeat(600)
        val page = "Mở đầu bài viết. $filler Giá vé tàu Thống Nhất dịp Tết là 1.250.000 đồng. $filler"
        val out = YuePageText.select(page, "giá vé tàu Thống Nhất", 6_000)
        assertTrue(out.length <= 6_100)
        assertTrue(out.startsWith("Mở đầu bài viết") && out.contains("1.250.000"))
        assertEquals("ngắn", YuePageText.select(" ngắn ", "x", 100))
    }

    @Test fun newsFeedIsParsed() {
        val xml = "<rss><title>x</title><item><title>Giá vàng &amp; tỷ giá 17/12 - Báo A</title><link>https://news.google.com/rss/articles/1</link><pubDate>Thu, 17 Dec 2026 01:00:00 GMT</pubDate></item><item><title>bad</title><link>javascript:1</link></item></rss>"
        val r = YueAgentTools.parseNewsRss(xml).single()
        assertEquals("Giá vàng & tỷ giá 17/12 - Báo A", r.getString("title"))
        assertEquals("Thu, 17 Dec 2026 01:00:00", r.getString("date"))
        assertTrue(YueAgentTools.parseNewsRss("<html>challenge</html>").isEmpty())
    }

    @Test fun silentAudioCostsOneRequest() {
        YueAiKeyStore.setRawKeys(ctx, AiProvider.GROQ, "")
        handler = { _, _, _ -> Reply(200, """{"candidates":[{"content":{"parts":[{"text":""}]}}]}""") }
        assertEquals("", runBlocking { YueAiClient.transcribeAudio(ctx, ByteArray(4000), "vi-VN") })
        assertEquals(listOf("gemini-transcribe-1"), models())
    }

    @Test fun groqRequestFitsItsMinuteLimit() {
        YueAiKeyStore.setRawKeys(ctx, AiProvider.GEMINI, "")
        handler = { _, _, _ -> Reply(200, oai("ok")) }
        val h = (1..12).flatMap { listOf(AiMessage(0, 1, "user", "câu hỏi $it"), AiMessage(0, 1, "assistant", "trả lời ".repeat(300))) }
        ask("chào em", h)
        val body = requests.single().second
        assertTrue("size=${body.toString().length}", body.toString().length < 14_000)
        assertFalse("tools must not be described twice", body.getJSONArray("messages").toString().contains("<tool_call>"))
    }
}
