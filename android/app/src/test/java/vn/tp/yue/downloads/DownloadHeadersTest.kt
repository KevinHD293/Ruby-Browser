package vn.tp.yue.downloads

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import vn.tp.yue.R

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class DownloadHeadersTest {

    private val ctx: Context get() = RuntimeEnvironment.getApplication()

    @Test
    fun detectsSensitiveAndSignedUrls() {
        assertTrue(DownloadHeaders.isSensitiveOrSignedUrl("https://dlpanda.com/xiaohongshu?url=abc"))
        assertTrue(DownloadHeaders.isSensitiveOrSignedUrl("https://sns-video-bd.xhscdn.com/stream/110/259/01e5a1b2c3.mp4"))
        assertTrue(DownloadHeaders.isSensitiveOrSignedUrl("https://example.com/file.mp4?token=abc123"))
        assertTrue(DownloadHeaders.isSensitiveOrSignedUrl("https://example.com/file.mp4?Expires=1800000000&Signature=xyz"))
        assertTrue(DownloadHeaders.isSensitiveOrSignedUrl("https://example.com/api/download?id=42"))
        assertFalse(DownloadHeaders.isSensitiveOrSignedUrl("https://releases.example.com/app-v1.0.zip"))
    }

    @Test
    fun buildsOptimalHeaderLadderForDlpandaXhsCdn() {
        val profiles = DownloadHeaders.buildHeaderProfiles(
            url = "https://sns-video-bd.xhscdn.com/stream/110/259/video.mp4",
            pageUrl = "https://dlpanda.com/xiaohongshu?url=https://xhslink.com/abc",
            tabUa = "Mozilla/5.0 Desktop",
            mobileUa = "Mozilla/5.0 Mobile",
            ruleReferer = "https://dlpanda.com/xiaohongshu?url=https://xhslink.com/abc"
        )
        assertTrue(profiles.size >= 5)
        // Must try Xiaohongshu platform referer and empty referer BEFORE dlpanda's cross-origin referer
        assertEquals("platform_referer", profiles[0].label)
        assertEquals("https://www.xiaohongshu.com/", profiles[0].referer)
        assertEquals("no_referer", profiles[1].label)
        assertEquals("", profiles[1].referer)
        assertTrue(profiles.any { it.label == "page_origin" && it.origin == "https://dlpanda.com" })
        assertTrue(profiles.any { it.label == "mobile_no_referer" && it.userAgent == "Mozilla/5.0 Mobile" })
    }

    @Test
    fun detectsUnexpectedHtmlResponsesForMediaDownloads() {
        assertTrue(DownloadHeaders.isUnexpectedHtml("video.mp4", "video/mp4", "text/html; charset=utf-8"))
        assertTrue(DownloadHeaders.isUnexpectedHtml("archive.zip", "application/octet-stream", "text/html"))
        assertTrue(DownloadHeaders.isUnexpectedHtml("dl", "video/mp4", "application/xhtml+xml"))
        assertFalse(DownloadHeaders.isUnexpectedHtml("page.html", "text/html", "text/html"))
        assertFalse(DownloadHeaders.isUnexpectedHtml("video.mp4", "video/mp4", "video/mp4"))
        assertFalse(DownloadHeaders.isUnexpectedHtml("video.mp4", "video/mp4", "application/octet-stream"))
    }

    @Test
    fun distinguishes403And401And410ErrorMessages() {
        val code403 = DownloadNetwork.fromHttp(403)
        val code401 = DownloadNetwork.fromHttp(401)
        val code410 = DownloadNetwork.fromHttp(410)
        assertEquals(DownloadNetwork.ERR_LINK_EXPIRED, DownloadNetwork.base(code403))
        assertEquals(DownloadNetwork.ERR_LINK_EXPIRED, DownloadNetwork.base(code401))
        assertEquals(DownloadNetwork.ERR_LINK_EXPIRED, DownloadNetwork.base(code410))
        assertEquals(ctx.getString(R.string.download_err_forbidden), DownloadNetwork.reasonText(ctx, code403))
        assertEquals(ctx.getString(R.string.download_err_auth), DownloadNetwork.reasonText(ctx, code401))
        assertEquals(ctx.getString(R.string.download_err_link_expired), DownloadNetwork.reasonText(ctx, code410))
    }
}
