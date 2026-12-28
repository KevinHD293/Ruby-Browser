package vn.tp.yue.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YueReadingWatchingTest {

    @Test
    fun readingPositionsStripsTrackingAndChecksTtl() {
        val k = YueReadingPositions.key("https://example.com/post?a=1&utm_source=fb&fbclid=xyz#top")
        assertEquals("https://example.com/post?a=1", k)
        val now = 10_000_000_000L
        assertTrue(YueReadingPositions.worthResuming(300, now - 1000L, now))
        assertFalse(YueReadingPositions.worthResuming(20, now - 1000L, now))
        assertFalse(YueReadingPositions.worthResuming(995, now - 1000L, now))
        assertFalse(YueReadingPositions.worthResuming(500, now - YueReadingPositions.MAX_AGE_MS - 1L, now))
        val enc = YueReadingPositions.encode(420, now)
        val dec = YueReadingPositions.decode(enc)
        assertNotNull(dec)
        assertEquals(420L, dec!![0])
    }

    @Test
    fun continueWatchingClassifiesAndBuildsResumeUrl() {
        assertEquals("dQw4w9WgXcQ", YueContinueWatching.youtubeId("https://m.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertNull(YueContinueWatching.youtubeId("https://m.youtube.com/shorts/dQw4w9WgXcQ"))
        assertEquals(0, YueContinueWatching.classify(10.0, 600.0))
        assertEquals(1, YueContinueWatching.classify(120.0, 600.0))
        assertEquals(-1, YueContinueWatching.classify(580.0, 600.0))

        val entry = YueContinueWatching.Entry("yt:dQw4w9WgXcQ", "https://youtube.com/watch?v=dQw4w9WgXcQ", "Test", 120, 600, 1000L)
        assertEquals("https://m.youtube.com/watch?v=dQw4w9WgXcQ&t=117s", YueContinueWatching.resumeUrl(entry))
    }

    @Test
    fun siteRulesStepAndMapHelpers() {
        assertEquals(70, YueSiteRules.clampZoom(50))
        assertEquals(200, YueSiteRules.clampZoom(250))
        assertEquals(110, YueSiteRules.stepZoom(100, 1))
        assertEquals(90, YueSiteRules.stepZoom(100, -1))
        assertTrue(YueSiteRules.effectiveDark(true, false))
        assertFalse(YueSiteRules.effectiveDark(false, true))
        assertTrue(YueSiteRules.effectiveDark(null, true))
    }
}
