package vn.tp.yue.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YueTranslatorTest {

    @Test
    fun supportsTwelveLanguagesIncludingZhTwAndId() {
        val codes = YueTranslator.LANGUAGES.map { it.code }.toSet()
        assertEquals(12, codes.size)
        assertTrue("zh-TW" in codes)
        assertTrue("id" in codes)
    }

    @Test
    fun parsesSingleAndBatchTranslateATResponses() {
        val lang = arrayOfNulls<String>(1)
        val single = YueTranslator.parseResponse("[\"Xin chào\",\"en\"]", 1, lang)
        assertEquals(listOf("Xin chào"), single)
        assertEquals("en", lang[0])

        val lang2 = arrayOfNulls<String>(1)
        val batch = YueTranslator.parseResponse("[[\"Chào\",\"en\"],[\"Tạm biệt\",\"en\"]]", 2, lang2)
        assertEquals(listOf("Chào", "Tạm biệt"), batch)
        assertEquals("en", lang2[0])
    }

    @Test
    fun sameLanguageHandlesSubtagsAndChineseVariants() {
        assertTrue(YueTranslator.sameLanguage("en-US", "en"))
        assertTrue(YueTranslator.sameLanguage("vi", "vi-VN"))
        assertFalse(YueTranslator.sameLanguage("zh-CN", "zh-TW"))
        assertFalse(YueTranslator.sameLanguage("ja", "vi"))
    }

    @Test
    fun guessesRealTextLanguage() {
        assertEquals("vi", YueTranslator.guessTextLanguage("Đây là một đoạn văn bản tiếng Việt rất tự nhiên với nhiều dấu thanh điệu để kiểm tra nhận diện."))
        assertEquals("ja", YueTranslator.guessTextLanguage("これは日本語のテスト文章です。正しく言語を判定できるか確認しています。"))
        assertEquals("zh-CN", YueTranslator.guessTextLanguage("这是一段用于测试语言检测功能的中文示例文本，包含足够多的汉字字符。"))
    }
}
