package vn.tp.yue.ai

import kotlinx.coroutines.runBlocking
import org.junit.Assume.assumeTrue
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Manual check against the real free services. Skipped unless YUE_TEST_GEMINI or YUE_TEST_OPENROUTER
 * is set in the environment; each run spends real free quota.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class YueAiLiveTest {
    private val ctx get() = RuntimeEnvironment.getApplication()
    private val gemini = System.getenv("YUE_TEST_GEMINI").orEmpty()
    private val openRouter = System.getenv("YUE_TEST_OPENROUTER").orEmpty()

    @Before fun keys() {
        java.util.Locale.setDefault(java.util.Locale("vi", "VN"))
        YueAiQuota.resetForTest()
        YueAiClient.baseUrlOf = { it.defaultBaseUrl }
    }

    private fun turn(label: String, q: String, history: List<AiMessage> = emptyList()): String {
        val t = System.currentTimeMillis()
        var first = 0L
        val route = ArrayList<String>()
        val tools = ArrayList<String>()
        val system = YueAiEcosystemKnowledge.buildSystemPrompt(ctx, q)
        val out = runBlocking {
            runCatching {
                YueAiClient.streamAgentChat(ctx, q, history, system, callbacks = YueAiClient.StreamCallbacks(
                    onDelta = { if (first == 0L) first = System.currentTimeMillis() - t },
                    onModelSelected = { route.add(it) },
                    onToolStatus = { if (it.isNotBlank()) tools.add(it) }
                ))
            }.getOrElse { "ERROR $it" }
        }
        println("LIVE|$label|first=${first}ms total=${System.currentTimeMillis() - t}ms|models=$route|status=$tools|Q: $q\nLIVE>${out.replace("\n", "\nLIVE>")}")
        return out
    }

    @Test fun gemini() {
        assumeTrue(gemini.isNotBlank())
        YueAiKeyStore.setRawKeys(ctx, AiProvider.GEMINI, gemini)
        val h = ArrayList<AiMessage>()
        val answers = ArrayList<String>()
        for (q in listOf(
            "chào em",
            "giá vàng SJC hôm nay bao nhiêu",
            "tổng thống Mỹ hiện tại là ai",
            "thời tiết Đà Lạt ngày mai",
            "viết code python đọc file csv rồi tính trung bình cột giá, bỏ qua dòng lỗi",
            "sửa đoạn trên để đọc được file nhiều GB",
            "so sánh xe điện và xe xăng cho người đi 30km mỗi ngày",
            "nhớ giúp anh là anh thích uống cà phê đen"
        )) {
            val a = turn("gemini", q, h)
            answers.add(a)
            h.add(AiMessage(0, 1, "user", q))
            h.add(AiMessage(0, 1, "assistant", a))
        }
        assertTrue(answers.none { it.isBlank() || it.startsWith("ERROR") })
    }

    /** YUE_TEST_WAV and YUE_TEST_JPG point at local sample files. */
    @Test fun voiceAndImage() {
        assumeTrue(gemini.isNotBlank() && System.getenv("YUE_TEST_WAV") != null)
        YueAiKeyStore.setRawKeys(ctx, AiProvider.GEMINI, gemini)
        val t = System.currentTimeMillis()
        val heard = runBlocking { YueAiClient.transcribeAudio(ctx, java.io.File(System.getenv("YUE_TEST_WAV")).readBytes(), "vi-VN") }
        println("LIVE|voice|${System.currentTimeMillis() - t}ms|$heard")
        val img = java.util.Base64.getEncoder().encodeToString(java.io.File(System.getenv("YUE_TEST_JPG")).readBytes())
        val seen = runBlocking {
            YueAiClient.streamAgentChat(ctx, "ảnh này có gì, đọc chữ trong ảnh", emptyList(), YueAiEcosystemKnowledge.buildSystemPrompt(ctx, "ảnh này có gì"), imageBase64 = img, callbacks = YueAiClient.StreamCallbacks(onDelta = {}))
        }
        println("LIVE|image|${System.currentTimeMillis() - t}ms|${seen.replace('\n', ' ')}")
        assertTrue(heard.isNotBlank() && seen.isNotBlank())
    }

    @Test fun openRouter() {
        assumeTrue(openRouter.isNotBlank())
        YueAiKeyStore.setRawKeys(ctx, AiProvider.OPENROUTER, openRouter)
        val answers = listOf("thời tiết Đà Lạt ngày mai", "viết hàm kotlin kiểm tra số nguyên tố").map { turn("openrouter", it) }
        assertTrue(answers.none { it.isBlank() || it.startsWith("ERROR") })
    }
}
