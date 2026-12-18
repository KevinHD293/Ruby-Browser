package vn.tp.yue.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

class YueVietnameseAsrHelperTest {

    @Test
    fun phoneticNormalizationFixesEcosystemAndDomainTerms() {
        assertEquals(
            "mở bài mới nhất trên Nhạc Quán",
            YueVietnameseAsrHelper.normalizeVietnameseTranscript("mở bài mới nhất trên nhạc quấn")
        )
        assertEquals(
            "A Yue hỏi YOYO mở Chiếu Âm giúp anh",
            YueVietnameseAsrHelper.normalizeVietnameseTranscript("a duê hỏi yô yô mở chiếu ầm giúp anh")
        )
        assertEquals(
            "chỉnh playlist của Tịch Phong",
            YueVietnameseAsrHelper.normalizeVietnameseTranscript("chỉnh play list của tích phong")
        )
    }

    @Test
    fun selectBestCandidatePrefersAccentedVietnameseAndDomainMatch() {
        val candidates = listOf(
            "mo bai moi nhat tren nhac quan",
            "mở bài mới nhất trên nhạc quấn"
        )
        val best = YueVietnameseAsrHelper.selectBestCandidate(candidates, floatArrayOf(0.85f, 0.82f), isVi = true)
        assertEquals("mở bài mới nhất trên Nhạc Quán", best)
    }

    @Test
    fun normalizePcm16AmplifiesQuietSpeechWithoutClipping() {
        val quiet = ByteArray(8)
        val inBuf = ByteBuffer.wrap(quiet).order(ByteOrder.LITTLE_ENDIAN)
        inBuf.putShort(0, 1500)
        inBuf.putShort(2, -1500)
        inBuf.putShort(4, 3000)
        inBuf.putShort(6, -3000)

        val amplified = YueVietnameseAsrHelper.normalizePcm16(quiet)
        val outBuf = ByteBuffer.wrap(amplified).order(ByteOrder.LITTLE_ENDIAN)
        val peak = (0 until 4).maxOf { abs(outBuf.getShort(it * 2).toInt()) }
        assertTrue("Expected gain boost > 10000, got $peak", peak in 12000..25000)

        val silence = ByteArray(8)
        val untouched = YueVietnameseAsrHelper.normalizePcm16(silence)
        val sBuf = ByteBuffer.wrap(untouched).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(0, sBuf.getShort(0).toInt())
    }

    @Test
    fun whisperSilenceHallucinationsAreDropped() {
        assertEquals(
            "",
            YueVietnameseAsrHelper.sanitizeCloudTranscript("Hãy subscribe cho kênh Ghiền Mì Gõ để không bỏ lỡ những video hấp dẫn.")
        )
        assertEquals(
            "",
            YueVietnameseAsrHelper.sanitizeCloudTranscript("Cảm ơn các bạn đã theo dõi và hẹn gặp lại!")
        )
        assertEquals(
            "",
            YueVietnameseAsrHelper.sanitizeCloudTranscript("Thanks for watching!")
        )
        assertEquals(
            "mở bài mới nhất trên Nhạc Quán",
            YueVietnameseAsrHelper.sanitizeCloudTranscript("mở bài mới nhất trên nhạc quấn")
        )
    }
}
