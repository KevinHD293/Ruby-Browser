package vn.tp.yue.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class FacebookExtractorTest {

    @Test
    fun detectsFacebookHostsAndVideoIds() {
        assertTrue(FacebookExtractor.isFacebookHost("https://www.facebook.com/reel/1234567890"))
        assertTrue(FacebookExtractor.isFacebookHost("https://m.facebook.com/watch/?v=9876543210"))
        assertTrue(FacebookExtractor.isFacebookHost("https://fb.watch/abcXYZ123/"))
        assertFalse(FacebookExtractor.isFacebookHost("https://youtube.com/watch?v=1234567890"))

        assertEquals("1234567890", FacebookExtractor.extractVideoId("https://www.facebook.com/reel/1234567890"))
        assertEquals("9876543210", FacebookExtractor.extractVideoId("https://m.facebook.com/watch/?v=9876543210&ref=sharing"))
        assertEquals("5556667778", FacebookExtractor.extractVideoId("https://www.facebook.com/somepage/videos/my-slug/5556667778/"))
        assertEquals("1112223334", FacebookExtractor.extractVideoId("https://www.facebook.com/watch/1112223334/"))
        assertNull(FacebookExtractor.extractVideoId("https://fb.watch/abcXYZ123/"))
    }

    @Test
    fun stripsByteRangeOnlyOnFbcdnVideoUrls() {
        val raw = "https://video-hkg4-1.xx.fbcdn.net/o1/v/t2/f2/m69/clip.mp4?_nc_cat=1&bytestart=0&byteend=524287&oh=00_Abc&oe=6789ABCD"
        assertEquals(
            "https://video-hkg4-1.xx.fbcdn.net/o1/v/t2/f2/m69/clip.mp4?_nc_cat=1&oh=00_Abc&oe=6789ABCD",
            FacebookExtractor.stripFbByteRange(raw)
        )
        assertEquals(
            "https://video.fsgn5-1.fna.fbcdn.net/v/t42/clip.mp4",
            FacebookExtractor.stripFbByteRange("https://video.fsgn5-1.fna.fbcdn.net/v/t42/clip.mp4?bytestart=512&byteend=1024")
        )
        // Must never alter non-fbcdn CDNs, image assets, or already-clean URLs
        assertNull(FacebookExtractor.stripFbByteRange("https://rr1---sn-a.googlevideo.com/videoplayback?bytestart=0&byteend=100"))
        assertNull(FacebookExtractor.stripFbByteRange("https://scontent.xx.fbcdn.net/v/t39/photo.jpg?bytestart=0&byteend=100"))
        assertNull(FacebookExtractor.stripFbByteRange("https://video.xx.fbcdn.net/v/t42/clip.mp4?_nc_cat=1&oh=00_Abc"))
    }

    @Test
    fun parsesRelayProgressiveLegacyAndEscapedUrls() {
        val payload = """
            {"video_id":"1000000001","playable_duration_in_ms":42000,
             "playable_url_quality_hd":"https:\/\/video.xx.fbcdn.net\/hd1.mp4?_nc_cat=1\u0026oh=aa",
             "playable_url":"https:\/\/video.xx.fbcdn.net\/sd1.mp4?_nc_cat=1\u0026oh=bb",
             "videoDeliveryResponseResult":{"progressive_urls":[
               {"progressive_url":"https:\/\/video.xx.fbcdn.net\/prog_hd.mp4?_nc_cat=1\u0026oh=cc","metadata":{"quality":"HD"}}
             ]}}
            {"id":"2000000002","hd_src":"https:\/\/video.xx.fbcdn.net\/other_hd.mp4","sd_src":"https:\/\/video.xx.fbcdn.net\/other_sd.mp4"}
        """.trimIndent()

        // Active video ID filters out unrelated feed preview (2000000002)
        val activeOnly = FacebookExtractor.parseFbPayloadJson(payload, activeVideoId = "1000000001", pageTitle = "Clip Hay")
        assertTrue(activeOnly.isNotEmpty())
        assertTrue(activeOnly.none { it.url.contains("other_") })
        assertTrue(activeOnly.any { it.url == "https://video.xx.fbcdn.net/hd1.mp4?_nc_cat=1&oh=aa" && it.priority == 92 })
        assertTrue(activeOnly.any { it.url == "https://video.xx.fbcdn.net/prog_hd.mp4?_nc_cat=1&oh=cc" && it.priority == 92 })
        assertEquals(42.0, activeOnly.first().durationSec, 0.01)

        // Legacy hd_src / sd_src extracted cleanly when no active ID filter matches
        val legacyOnly = FacebookExtractor.parseFbPayloadJson(
            """{"hd_src":"https:\/\/video.xx.fbcdn.net\/leg_hd.mp4","sd_src_no_ratelimit":"https:\/\/video.xx.fbcdn.net\/leg_sd.mp4"}"""
        )
        assertEquals(2, legacyOnly.size)
        assertEquals("https://video.xx.fbcdn.net/leg_hd.mp4", legacyOnly[0].url)
        assertEquals("https://video.xx.fbcdn.net/leg_sd.mp4", legacyOnly[1].url)
    }

    @Test
    fun parsesEscapedDashManifestAndPairsBestH264WithAacAudio() {
        val mpd = """
            <?xml version="1.0"?>
            <MPD mediaPresentationDuration="PT1M15.5S">
              <Period>
                <AdaptationSet contentType="video" mimeType="video/mp4">
                  <Representation width="1920" height="1080" bandwidth="2500000" codecs="vp09.00.40.08">
                    <BaseURL>https://video.xx.fbcdn.net/v1080_vp9.mp4?oh=1&amp;oe=2</BaseURL>
                  </Representation>
                  <Representation width="1920" height="1080" bandwidth="2100000" codecs="avc1.640028">
                    <BaseURL>https://video.xx.fbcdn.net/v1080_avc.mp4?oh=1&amp;oe=2</BaseURL>
                  </Representation>
                  <Representation width="1280" height="720" bandwidth="1200000" codecs="avc1.4d401f">
                    <BaseURL>https://video.xx.fbcdn.net/v720_avc.mp4?oh=1&amp;oe=2</BaseURL>
                  </Representation>
                </AdaptationSet>
                <AdaptationSet contentType="audio" mimeType="audio/mp4">
                  <Representation bandwidth="64000" codecs="opus">
                    <BaseURL>https://video.xx.fbcdn.net/a_opus.mp4?oh=3</BaseURL>
                  </Representation>
                  <Representation bandwidth="128000" codecs="mp4a.40.5">
                    <BaseURL>https://video.xx.fbcdn.net/a_aac.mp4?oh=4&amp;oe=5</BaseURL>
                  </Representation>
                </AdaptationSet>
              </Period>
            </MPD>
        """.trimIndent()
        val pair = FacebookExtractor.parseDashManifest(mpd)
        assertNotNull(pair)
        assertEquals("https://video.xx.fbcdn.net/a_aac.mp4?oh=4&oe=5", pair!!.audioUrl)
        assertEquals(2, pair.videos.size)
        assertEquals(1080, pair.videos[0].height)
        assertEquals("https://video.xx.fbcdn.net/v1080_avc.mp4?oh=1&oe=2", pair.videos[0].url)
        assertEquals(720, pair.videos[1].height)

        val escapedJson = org.json.JSONObject()
            .put("dash_manifest_xml_string", mpd)
            .toString()
        val cands = FacebookExtractor.parseFbPayloadJson(escapedJson)
        assertEquals(2, cands.size)
        assertEquals(95, cands[0].priority)
        assertEquals(1080, cands[0].height)
        assertEquals(75.5, cands[0].durationSec, 0.01)
        assertEquals("https://video.xx.fbcdn.net/a_aac.mp4?oh=4&oe=5", cands[0].audioUrl)
    }

    @Test
    fun supportsInstagramThreadsAndEfgDecoding() {
        assertTrue(YueMetaMedia.isPage("https://www.instagram.com/reel/Cxyz12345/"))
        assertTrue(YueMetaMedia.isPage("https://www.threads.net/@user/post/ABC123"))
        assertTrue(YueMetaMedia.isPage("https://www.threads.com/@user/post/ABC123"))
        assertTrue(YueMetaMedia.isMediaUrl("https://scontent.cdninstagram.com/v/t50/reel.mp4"))
        val efgJson = """{"xpv_asset_id":998877,"duration_s":24,"bitrate":850000,"vencode_tag":"dash_r2evevp9-r1gen2vp9_q90"}"""
        val b64 = java.util.Base64.getEncoder().encodeToString(efgJson.toByteArray(Charsets.UTF_8))
        val meta = YueMetaMedia.read("https://scontent.cdninstagram.com/v.mp4?efg=$b64")
        assertNotNull(meta)
        assertEquals("998877", meta!!.asset)
        assertEquals(24L, meta.seconds)
        assertEquals(850000L, meta.bitrate)
    }
}
