package vn.tp.yue.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import vn.tp.yue.downloads.DownloadHeaders
import vn.tp.yue.downloads.GoogleVideoChunker

class YueYoutubeEnhancementsTest {

    @Test
    fun signedCdnHeadersAndContentRangeParsing() {
        assertTrue(DownloadHeaders.isOneShotProxyUrl("https://dlpanda.com/download?token=abc"))
        assertTrue(DownloadHeaders.isOneShotProxyUrl("https://snaptik.app/abc"))
        assertFalse(DownloadHeaders.isOneShotProxyUrl("https://video.fbcdn.net/v/t42/clip.mp4?oh=123&oe=456"))
        assertFalse(DownloadHeaders.isOneShotProxyUrl("https://upos-sz-mirror.bilivideo.com/x.m4s?sign=1"))
        assertTrue(DownloadHeaders.isSensitiveOrSignedUrl("https://video.fbcdn.net/v/t42/clip.mp4?oh=123&oe=456"))

        assertEquals(52_428_800L, DownloadHeaders.parseContentRangeTotal("bytes 0-1048575/52428800"))
        assertEquals(11L, DownloadHeaders.parseContentRangeTotal("bytes 0-10/11"))
        assertEquals(-1L, DownloadHeaders.parseContentRangeTotal("bytes */100".replace("100", "*")))
        assertEquals(-1L, DownloadHeaders.parseContentRangeTotal(null))
    }

    @Test
    fun googleVideoChunkerParsesClenAndBuildsContiguousRanges() {
        val u = "https://rr3---sn-abc.googlevideo.com/videoplayback?expire=1&clen=20000000&range=0-100&itag=137"
        assertTrue(GoogleVideoChunker.isGoogleVideoPlayback(u))
        assertFalse(GoogleVideoChunker.isGoogleVideoPlayback("https://example.com/file.mp4"))
        assertEquals(20_000_000L, GoogleVideoChunker.parseClen(u))

        val ranged = GoogleVideoChunker.withRangeQuery(u, 1024L, 2048L)
        assertTrue(ranged.contains("range=1024-2048"))
        assertFalse(ranged.contains("range=0-100"))

        val chunks = GoogleVideoChunker.buildChunks(20_000_000L, 8_000_000L)
        assertEquals(3, chunks.size)
        assertEquals(0L, chunks[0].start)
        assertEquals(7_999_999L, chunks[0].end)
        assertEquals(8_000_000L, chunks[1].start)
        assertEquals(15_999_999L, chunks[1].end)
        assertEquals(16_000_000L, chunks[2].start)
        assertEquals(19_999_999L, chunks[2].end)
    }

    @Test
    fun sponsorBlockHashPrefixAndParsingWorkPrivately() {
        val prefix = YueYoutubeTweaks.sponsorBlockPrefixHash("dQw4w9WgXcQ")
        assertEquals(4, prefix.length)
        assertTrue(prefix.all { it in '0'..'9' || it in 'a'..'f' })

        val sample = """
            [
              {"videoID":"otherVideo1","segments":[{"segment":[1.0,10.0],"category":"sponsor"}]},
              {"videoID":"dQw4w9WgXcQ","segments":[
                {"segment":[12.5,35.2],"category":"sponsor"},
                {"segment":[5.0,5.2],"category":"intro"}
              ]}
            ]
        """.trimIndent()
        val parsed = YueYoutubeTweaks.parseSponsorSegmentsJson(sample, "dQw4w9WgXcQ")
        assertEquals(1, parsed.size)
        assertEquals("sponsor", parsed[0].category)
        assertEquals(12.5, parsed[0].start, 0.001)
        assertEquals(35.2, parsed[0].end, 0.001)
    }

    @Test
    fun rydFormattingAndLocalTweaksJs() {
        assertEquals("950", YueYoutubeTweaks.formatCompactCount(950))
        assertEquals("1.2K", YueYoutubeTweaks.formatCompactCount(1200))
        assertEquals("3M", YueYoutubeTweaks.formatCompactCount(3_000_000))

        val js = YueYoutubeTweaks.buildLocalTweaksJs(autoContinue = true, hideBanner = true, hideShorts = true)
        assertTrue(js.contains("ytm-reel-shelf-renderer"))
        assertTrue(js.contains("continue watching"))
        assertTrue(js.contains("ytm-open-app-button"))
    }

    @Test
    fun youtubeExtractorUnlocks2k4k8kMp4AndPrefersH264At1080p() {
        val adaptive = org.json.JSONArray()
            .put(org.json.JSONObject().put("url", "https://rr1.googlevideo.com/a").put("mimeType", "audio/mp4; codecs=\"mp4a.40.2\"").put("bitrate", 128000))
            .put(org.json.JSONObject().put("url", "https://rr1.googlevideo.com/v1080av1").put("mimeType", "video/mp4; codecs=\"av01.0.08M.08\"").put("height", 1080).put("bitrate", 2000000))
            .put(org.json.JSONObject().put("url", "https://rr1.googlevideo.com/v1080h264").put("mimeType", "video/mp4; codecs=\"avc1.640028\"").put("height", 1080).put("bitrate", 1500000))
            .put(org.json.JSONObject().put("url", "https://rr1.googlevideo.com/v1440av1").put("mimeType", "video/mp4; codecs=\"av01.0.12M.08\"").put("height", 1440).put("bitrate", 5000000))
            .put(org.json.JSONObject().put("url", "https://rr1.googlevideo.com/v2160av1").put("mimeType", "video/mp4; codecs=\"av01.0.12M.08\"").put("height", 2160).put("bitrate", 12000000))
            .put(org.json.JSONObject().put("url", "https://rr1.googlevideo.com/v4320av1").put("mimeType", "video/mp4; codecs=\"av01.0.16M.08\"").put("height", 4320).put("bitrate", 25000000))
            .put(org.json.JSONObject().put("url", "https://rr1.googlevideo.com/v2160vp9").put("mimeType", "video/webm; codecs=\"vp9\"").put("height", 2160).put("bitrate", 15000000))

        val picked = YouTubeExtractor.selectAdaptiveStreams(adaptive, allowAv1 = true)
        assertEquals("https://rr1.googlevideo.com/v1080h264", picked.bestVideoByHeight[1080]?.optString("url"))
        assertEquals("https://rr1.googlevideo.com/v1440av1", picked.bestVideoByHeight[1440]?.optString("url"))
        assertEquals("https://rr1.googlevideo.com/v2160av1", picked.bestVideoByHeight[2160]?.optString("url"))
        assertEquals("https://rr1.googlevideo.com/v4320av1", picked.bestVideoByHeight[4320]?.optString("url"))

        val legacy = YouTubeExtractor.selectAdaptiveStreams(adaptive, allowAv1 = false)
        assertEquals("https://rr1.googlevideo.com/v1080h264", legacy.bestVideoByHeight[1080]?.optString("url"))
        assertFalse(legacy.bestVideoByHeight.containsKey(4320))
    }

    @Test
    fun youtubeHdDefaultsHighestWithAdaptiveStepDown() {
        assertEquals(3, YueYoutubeHd.DEFAULT_INDEX)
        assertEquals(4320, YueYoutubeHd.effectiveCap(YueYoutubeHd.DEFAULT_INDEX, metered = false))
        assertEquals(4320, YueYoutubeHd.effectiveCap(YueYoutubeHd.DEFAULT_INDEX, metered = true))
        val js = YueYoutubeHd.buildScript(4320)
        assertTrue(js.contains("stepDown"))
        assertTrue(js.contains("markManual"))
        assertTrue(js.contains("hd4320"))
    }

    @Test
    fun shortsRewriteAndExtraYouTubeTweaksWork() {
        assertEquals(
            "https://m.youtube.com/watch?v=dQw4w9WgXcQ",
            YueYoutubeTweaks.rewriteShortsToWatchUrl("https://m.youtube.com/shorts/dQw4w9WgXcQ?feature=share")
        )
        assertEquals(
            "https://www.youtube.com/watch?v=abcDEF12345",
            YueYoutubeTweaks.rewriteShortsToWatchUrl("https://www.youtube.com/shorts/abcDEF12345")
        )
        assertEquals(null, YueYoutubeTweaks.rewriteShortsToWatchUrl("https://m.youtube.com/watch?v=dQw4w9WgXcQ"))

        val js = YueYoutubeTweaks.buildLocalTweaksJs(
            autoContinue = true,
            hideBanner = true,
            hideShorts = true,
            hideComments = true,
            hideRecs = true,
            originalAudio = true,
            rememberSpeed = true,
            savedSpeed = 1.5f
        )
        assertTrue(js.contains("comment-item-section"))
        assertTrue(js.contains("related-items"))
        assertTrue(js.contains("tryOrigAudio"))
        assertTrue(js.contains("window.__yueSavedSpeed=1.5"))
    }
}
