package vn.tp.yue.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class YueAiVoiceEngineTest {

    @Test
    fun splitForCloudTtsHandlesBlankAndShortInputs() {
        assertTrue(YueAiVoiceEngine.splitForCloudTts("   \n\t  ").isEmpty())
        val shortText = "Xin chào, hôm nay thời tiết Hà Nội khá mát mẻ."
        assertEquals(listOf(shortText), YueAiVoiceEngine.splitForCloudTts(shortText))
    }

    @Test
    fun splitForCloudTtsSplitsLongVietnameseParagraphWithinLimit() {
        val text = "Hôm nay trời nắng nhẹ, nhiệt độ khoảng hai mươi tám độ. " +
            "Buổi chiều có thể có mưa rào thoáng qua ở một vài khu vực, bạn nhớ mang theo ô nhé! " +
            "Ngoài ra lịch nhắc lúc ba giờ chiều đã được A Yue lưu lại đầy đủ và sẵn sàng thông báo đúng giờ. " +
            "Nếu cần mở Nhạc Quán hoặc tìm thông tin mới nhất trên trình duyệt, cứ nói với mình bất cứ lúc nào."

        val chunks = YueAiVoiceEngine.splitForCloudTts(text, maxChars = 180)
        assertTrue("Expected multiple chunks, got ${chunks.size}", chunks.size >= 2)
        assertTrue(chunks.all { it.isNotBlank() && it.length <= 180 })
        val rejoined = chunks.joinToString(" ").replace(Regex("\\s+"), " ").trim()
        assertEquals(text.replace(Regex("\\s+"), " ").trim(), rejoined)
    }

    @Test
    fun splitForCloudTtsHardCutsUnspacedText() {
        val longToken = "a".repeat(250)
        val chunks = YueAiVoiceEngine.splitForCloudTts(longToken, maxChars = 180)
        assertEquals(2, chunks.size)
        assertEquals(180, chunks[0].length)
        assertEquals(70, chunks[1].length)
        assertEquals(longToken, chunks.joinToString(""))
    }
}
