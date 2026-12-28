package vn.tp.yue.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import vn.tp.yue.ai.YueAnswerCheck
import vn.tp.yue.data.YueCacheJanitor
import vn.tp.yue.data.YueOfflinePages
import vn.tp.yue.media.YueMediaKeepAlive
import vn.tp.yue.media.YueYtSolver
import vn.tp.yue.ui.YueSiteCardHints
import vn.tp.yue.userscripts.YueGeminiTts
import vn.tp.yue.userscripts.YueGoogleTtsUtils

class YueCoreFeaturesTest {

    @Test
    fun memoryGuardScalesWithRamAndSleepsIdleTabs() {
        val gb = 1L shl 30
        assertEquals(2, YueMemoryGuard.normalLiveTabs(4 * gb, lowRam = false, heapClassMb = 192))
        assertEquals(3, YueMemoryGuard.normalLiveTabs(6 * gb, lowRam = false, heapClassMb = 256))
        assertEquals(6, YueMemoryGuard.normalLiveTabs(8 * gb, lowRam = false, heapClassMb = 256))
        assertTrue(YueMemoryGuard.shouldSleepIdleTab(false, true, false, 1000L, 1000L + YueMemoryGuard.TAB_IDLE_SLEEP_MS))
        assertFalse(YueMemoryGuard.shouldSleepIdleTab(false, true, true, 1000L, 1000L + YueMemoryGuard.TAB_IDLE_SLEEP_MS))
    }

    @Test
    fun blockCheckDetectsDnsPoisoning() {
        assertTrue(YueBlockCheck.isBogusIpv4("0.0.0.0"))
        assertTrue(YueBlockCheck.isBogusIpv4("127.0.0.1"))
        assertFalse(YueBlockCheck.isBogusIpv4("104.21.10.20"))
        assertEquals(YueBlockCheck.DNS_BLOCKED, YueBlockCheck.verdict(emptyList(), "104.21.10.20"))
        assertEquals(YueBlockCheck.DNS_BLOCKED, YueBlockCheck.verdict(listOf("127.0.0.1"), "104.21.10.20"))
        assertEquals(YueBlockCheck.SAME, YueBlockCheck.verdict(listOf("1.1.1.1"), "104.21.10.20"))
        assertTrue(YueBlockCheck.worthChecking(-2))
    }

    @Test
    fun offlinePagesStrictlyJailsPath() {
        assertTrue(YueOfflinePages.isOfflineUrl("/data/files/offline_pages", "file:///data/files/offline_pages/test_1.mht"))
        assertFalse(YueOfflinePages.isOfflineUrl("/data/files/offline_pages", "file:///data/files/offline_pages/../secret.mht"))
        assertFalse(YueOfflinePages.isOfflineUrl("/data/files/offline_pages", "file:///data/files/offline_pages/sub/a.mht"))
        assertFalse(YueOfflinePages.isOfflineUrl("/data/files/offline_pages", "file:///etc/passwd"))
        assertEquals("Da_Nang_2026", YueOfflinePages.safeName("Đà Nẵng 2026!"))
    }

    @Test
    fun cacheJanitorCapsAndProtectsKeepHosts() {
        assertEquals(48L * YueCacheJanitor.MB, YueCacheJanitor.capBytes(500L * YueCacheJanitor.MB))
        assertEquals(128L * YueCacheJanitor.MB, YueCacheJanitor.capBytes(2L * YueCacheJanitor.GB))
        assertEquals(256L * YueCacheJanitor.MB, YueCacheJanitor.capBytes(10L * YueCacheJanitor.GB))
        assertTrue(YueCacheJanitor.isStaleTemp("dash_123_v.part", YueCacheJanitor.TEMP_MIN_AGE_MS + 1L))
        assertFalse(YueCacheJanitor.shouldClearSite("www.google.com", 90L * YueCacheJanitor.MB, 0L, 1_000_000L, emptySet()))
    }

    @Test
    fun answerCheckFlagsUnsupportedFiguresAndLiveTopics() {
        assertTrue(YueAnswerCheck.mustHaveSource("Giá vàng SJC hôm nay bao nhiêu?"))
        assertFalse(YueAnswerCheck.mustHaveSource("Cách nấu phở bò"))
        val bad = YueAnswerCheck.unknownNumbers("Giá vàng là 99.5 triệu đồng", "Giá niêm yết 88.0 triệu")
        assertTrue("99.5 triệu" in bad)
        val marked = YueAnswerCheck.markUnsourced("Giá vàng là 99.5 triệu đồng.", "Giá niêm yết 88.0 triệu", trustCites = false, isVi = true)
        assertTrue(marked.contains(YueAnswerCheck.UNVERIFIED_VI))
    }

    @Test
    fun googleTtsNormalizesVietnameseAndTrimsSilence() {
        val norm = YueGoogleTtsUtils.normalizeForSpeech("PGS.TS. Nguyễn Văn A công tác tại UBND TP.HCM", "vi", true)
        assertTrue(norm.contains("Phó giáo sư, Tiến sĩ"))
        assertTrue(norm.contains("Ủy ban nhân dân"))
        assertTrue(norm.contains("Thành phố Hồ Chí Minh"))
        assertTrue(norm.endsWith("."))

        val frame = 192
        val mp3 = ByteArray(frame * 8)
        for (i in 0 until 3 * frame) mp3[i] = 0x12
        for (i in 3 until 8) mp3[i * frame] = 0xFF.toByte()
        val trimmed = YueGoogleTtsUtils.trimMp3Silence(mp3, frame)
        assertTrue(trimmed.size < mp3.size)
    }

    @Test
    fun ytSolverParsesOutputAndGeminiWavTimelineWorks() {
        val raw = """{"type":"result","responses":[{"type":"result","data":{"s1":"dec1"}},{"type":"result","data":{"n1":"fix1"}}],"preprocessed_player":"pre_ast"}"""
        val parsed = YueYtSolver.parseOutput(raw)
        assertNotNull(parsed)
        assertEquals("dec1", parsed!!.first.sigMap["s1"])
        assertEquals("fix1", parsed.first.nMap["n1"])
        assertEquals("pre_ast", parsed.second)
        assertEquals("abcd1234", YueYtSolver.playerIdFrom("https://www.youtube.com/s/player/abcd1234/base.js"))

        val pcm = ByteArray(24_000 * 2 * 2) // 2s mono 16-bit
        val spans = YueGeminiTts.buildWavTimeline(pcm, 24_000, "Xin chào bạn. Hôm nay trời rất đẹp.")
        assertEquals(2, spans.size)
        assertEquals(2000L, spans.last().endMs)
    }

    @Test
    fun siteCardHintsAndMediaKeepAlive() {
        assertEquals(YueSiteCardHints.HINT_MEDIA, YueSiteCardHints.chooseHint("\"en|900|1\"", true, false, "vi", null).kind)
        assertEquals(YueSiteCardHints.HINT_TRANSLATE, YueSiteCardHints.chooseHint("\"en|100|0\"", true, false, "vi", null).kind)
        assertEquals(YueSiteCardHints.HINT_READER, YueSiteCardHints.chooseHint("\"vi|900|0\"", true, false, "vi", null).kind)
        assertEquals(YueSiteCardHints.HINT_REOPEN, YueSiteCardHints.chooseHint("", false, false, "vi", "Old Tab").kind)
        assertTrue(YueMediaKeepAlive.inPauseGrace(1_000L, 60_000L))
        assertFalse(YueMediaKeepAlive.inPauseGrace(1_000L, 100_000L))
    }
}
