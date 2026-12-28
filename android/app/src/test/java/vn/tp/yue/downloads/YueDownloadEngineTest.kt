package vn.tp.yue.downloads

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import vn.tp.yue.media.YueMediaProbe
import vn.tp.yue.media.YueYoutubeHd

class YueDownloadEngineTest {

    @Test
    fun fileTypeSniffsMagicBytesAndFixesExtensions() {
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte())
        assertEquals("image/jpeg", YueFileType.sniff(jpeg))
        assertEquals("photo.jpg", YueFileType.fixName("photo.bin", "application/octet-stream", "image/jpeg"))
        assertEquals("archive.apk", YueFileType.fixName("archive.apk", "application/zip", "application/zip"))
        assertEquals("doc.pdf", YueFileType.fixName("doc", null, YueFileType.sniff("%PDF-1.7".toByteArray())))
        val png = byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte())
        assertEquals("image/png", YueFileType.sniff(png))
        val flac = "fLaC0000".toByteArray()
        assertEquals("audio/flac", YueFileType.sniff(flac))
        assertNull(YueFileType.cleanMime("application/octet-stream"))
    }

    @Test
    fun netRetryHonorsFinalTriesAndStopped() {
        val retry = YueNetRetry(patienceMs = 5_000L, stepMs = 1L)
        var threwFinal = false
        for (i in 1..YueNetRetry.FINAL_TRIES) {
            try {
                retry.waitOrThrow(YueNetRetry.HttpError(404)) { false }
            } catch (_: YueNetRetry.HttpError) {
                threwFinal = true
            }
        }
        assertTrue(threwFinal)
        var threwStopped = false
        try {
            retry.waitOrThrow(YueNetRetry.HttpError(503)) { true }
        } catch (_: YueNetRetry.Stopped) {
            threwStopped = true
        }
        assertTrue(threwStopped)
    }

    @Test
    fun dashParsesSegmentTemplateAndRejectsLiveOrDrm() {
        val vod = """
            <MPD type="static" mediaPresentationDuration="PT10S">
              <Period duration="PT10S">
                <AdaptationSet mimeType="video/mp4">
                  <Representation id="v720" bandwidth="1500000" width="1280" height="720" codecs="avc1.4d401f">
                    <SegmentTemplate timescale="1" duration="5" startNumber="1" initialization="init.mp4" media="seg_${'$'}Number%03d${'$'}.m4s"/>
                  </Representation>
                </AdaptationSet>
                <AdaptationSet mimeType="audio/mp4">
                  <Representation id="a128" bandwidth="128000" codecs="mp4a.40.2">
                    <SegmentTemplate timescale="1" duration="5" startNumber="1" initialization="ainit.mp4" media="aseg_${'$'}Number${'$'}.m4s"/>
                  </Representation>
                </AdaptationSet>
              </Period>
            </MPD>
        """.trimIndent()
        assertTrue(YueDash.looksLike(vod))
        val parsed = YueDash.parse("https://cdn.example/video/manifest.mpd", vod)
        assertEquals(720, parsed.video.height)
        assertEquals(2, parsed.video.segments.size)
        assertEquals("https://cdn.example/video/seg_001.m4s", parsed.video.segments[0].url)
        assertNotNull(parsed.audio)
        assertEquals(1, YueDash.qualities(vod).size)

        val live = """<MPD type="dynamic"><Period><AdaptationSet mimeType="video/mp4"><Representation id="1" bandwidth="100"/></AdaptationSet></Period></MPD>"""
        var sawLive = false
        try { YueDash.parse("https://x/live.mpd", live) } catch (e: YueNetRetry.UserMessageError) { sawLive = e.message == "LIVE_STREAM" }
        assertTrue(sawLive)

        val drm = """<MPD type="static" mediaPresentationDuration="PT5S"><Period><AdaptationSet mimeType="video/mp4"><ContentProtection schemeIdUri="urn:mpeg:dash:mp4protection:2011"/><Representation id="1" bandwidth="100"/></AdaptationSet></Period></MPD>"""
        var sawDrm = false
        try { YueDash.parse("https://x/drm.mpd", drm) } catch (e: YueNetRetry.UserMessageError) { sawDrm = e.message == "DRM_PROTECTED" }
        assertTrue(sawDrm)
    }

    @Test
    fun mediaProbeSortsNowPlayingFirstAndHidesDeadLinks() {
        val dead = YueMediaProbe.Info("https://cdn/dead.mp4", false, bytes = 99999L, dead = true)
        val ad = YueMediaProbe.Info("https://cdn/ad.mp4", false, bytes = 500_000L, seconds = 15.0)
        val film = YueMediaProbe.Info("https://cdn/film.mp4", false, bytes = 100_000L, seconds = 600.0)
        val sorted = YueMediaProbe.sort(listOf(dead, ad, film), preferred = "", playingSeconds = 602.0)
        assertEquals(2, sorted.size)
        assertEquals(film.url, sorted[0].url)
    }

    @Test
    fun youtubeHdRespectsMeteredCap() {
        assertEquals(0, YueYoutubeHd.effectiveCap(0, metered = false))
        assertEquals(1080, YueYoutubeHd.effectiveCap(2, metered = false))
        assertEquals(720, YueYoutubeHd.effectiveCap(2, metered = true))
        assertEquals(4320, YueYoutubeHd.effectiveCap(3, metered = true))
    }

    @Test
    fun metaMediaDecodesEfgAndGatesCodecs() {
        val b64 = "eyJ2ZW5jb2RlX3RhZyI6ImRhc2hfaDI2NC1iYXNpYy1nZW4yXzcyMHAiLCJ4cHZfYXNzZXRfaWQiOiIxMjM0NSIsImR1cmF0aW9uX3MiOjQ1LCJiaXRyYXRlIjo5MDAwMDB9"
        val dec = String(vn.tp.yue.media.YueMetaMedia.decodeBase64(b64), Charsets.UTF_8)
        assertTrue(dec.contains("12345"))
        assertFalse(vn.tp.yue.media.YueMetaMedia.canMergeCodec("vp09", 35))
        assertFalse(vn.tp.yue.media.YueMetaMedia.canMergeCodec("av01", 33))
        assertTrue(vn.tp.yue.media.YueMetaMedia.canMergeCodec("av01", 34))
        assertTrue(vn.tp.yue.media.YueMetaMedia.canMergeCodec("avc1", 28))
    }
}
