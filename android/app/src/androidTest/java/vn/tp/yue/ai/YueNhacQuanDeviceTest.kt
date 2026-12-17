package vn.tp.yue.ai

import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/**
 * Drives the real Nhạc Quán app through the bridge, with the same sentences a user types.
 * Needs Nhạc Quán (bridge version 2) installed and a network connection; skipped otherwise.
 * Playlists it creates are deleted again.
 */
class YueNhacQuanDeviceTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext

    @Before fun needsNhacQuan() {
        assumeTrue(YueEcosystemBridge.isNhacQuanBridgeReady(ctx))
    }

    private fun say(text: String): String {
        val t0 = System.currentTimeMillis()
        val r = YueLocalActionRouter.tryHandle(ctx, text)
        val reply = (r as? YueLocalActionRouter.RouteResult.Handled)?.replyText ?: "(chuyển cho AI)"
        Log.i("YueNhacQuanTest", "$text => ${reply.replace('\n', ' ').take(260)} [${System.currentTimeMillis() - t0} ms]")
        return reply
    }

    private fun status() = YueEcosystemBridge.getStatus(ctx).rawJson

    @Test fun catalogFirstThenAsksBeforeChieuAm() {
        val played = say("phát bài Xích Linh")
        assertTrue(played, played.contains("Xích Linh"))
        assertTrue(status().toString(), status().optString("title").contains("Xích Linh"))
        val before = status().optString("songId")
        val missing = say("phát bài Lạc Trôi")
        assertTrue(missing, missing.contains("chưa có") && missing.contains("Chiếu Âm"))
        assertEquals("keeps playing the old song", before, status().optString("songId"))
        val yes = say("ừ tìm đi")
        assertTrue(yes, yes.contains("Chiếu Âm"))
        assertFalse(before == status().optString("songId"))
    }

    @Test fun queueAndTransport() {
        say("phát bài Xích Linh")
        val first = status().optString("songId")
        val next = say("bài tiếp")
        val now = status().optString("songId")
        assertFalse("moved on", now == first)
        assertTrue(next, next.contains(status().optString("title")))
        say("bài trước")
        assertEquals(first, status().optString("songId"))
        val size = status().optInt("queueSize")
        assertTrue(say("thêm bài Đại Ngư vào hàng chờ").contains("hàng chờ"))
        assertTrue(status().optInt("queueSize") >= size)
        say("phát bài Đại Ngư tiếp theo")
        assertTrue(say("xem hàng chờ").contains("Đại Ngư"))
        say("phát bài số 2")
        assertEquals(2, status().optInt("queueIndex"))
        say("tạm dừng")
        assertFalse(status().optBoolean("isPlaying"))
        say("tiếp tục")
        say("tua tới 1:00")
        assertTrue(status().toString(), status().optInt("positionSec") in 58..75)
        say("tua tới 20 giây")
    }

    @Test fun favoritesAreSetNotFlipped() {
        say("phát bài Xích Linh")
        say("bỏ thích bài này")
        say("thả tim bài này")
        assertTrue(status().optBoolean("isFavorite"))
        assertTrue(say("thả tim bài này").contains("đã có sẵn"))
        assertTrue(status().optBoolean("isFavorite"))
        say("bỏ thích bài này")
        assertFalse(status().optBoolean("isFavorite"))
    }

    @Test fun playlistLifecycleWithConfirmation() {
        say("phát bài Xích Linh")
        assertTrue(say("tạo playlist tên Thử Cầu Nối").contains("Đã tạo"))
        assertTrue(say("thêm bài này vào playlist Thử Cầu Nối").contains("Đã thêm \"Xích Linh"))
        assertTrue(say("thêm bài Đại Ngư vào playlist Thử Cầu Nối").contains("Đã thêm"))
        assertTrue(say("đổi tên playlist Thử Cầu Nối thành Thử Cầu Mới").contains("Đã đổi tên"))
        assertTrue(say("phát playlist Thử Cầu Mới").contains("2 bài"))
        assertTrue(say("xóa bài Đại Ngư khỏi playlist Thử Cầu Mới").contains("Đã bỏ"))
        assertTrue(say("xóa playlist Thử Cầu Mới").contains("đồng ý"))
        assertTrue(say("thôi").contains("giữ nguyên"))
        assertTrue(say("xem playlist của anh").contains("Thử Cầu Mới"))
        say("xóa playlist Thử Cầu Mới")
        assertTrue(say("đồng ý").contains("Đã xóa"))
        assertFalse(say("xem playlist của anh").contains("Thử Cầu Mới"))
    }

    @Test fun soundTimerLyricsAndScreens() {
        say("phát bài Xích Linh")
        say("chỉnh tốc độ phát 1.25")
        assertEquals(1.25, status().optDouble("speed"), 0.01)
        say("tốc độ phát bình thường")
        say("chỉnh âm lượng nhạc còn 40%")
        assertTrue(status().optInt("volumePercent") in 33..47)
        assertTrue(say("tắt nhạc sau 30 phút").contains("30 phút"))
        assertTrue(status().optInt("sleepTimerMinutesLeft") in 29..30)
        say("tắt nhạc khi hết bài này")
        say("hủy hẹn giờ tắt nhạc")
        assertFalse(status().has("sleepTimerMinutesLeft"))
        for (c in listOf("tăng bass lên 70%", "bật 432hz", "tắt 432hz", "bật cân bằng âm lượng", "chỉnh eq 3, 2, 0, -1, 4", "chỉnh eq tai nghe Sony WH-1000XM5", "chỉnh eq cổ cầm", "tắt hiệu ứng", "đặt lại hiệu ứng âm thanh", "bật trộn bài", "tắt trộn bài", "bật chuyển bài mượt 5 giây", "tắt chuyển bài mượt")) say(c)
        Log.i("YueNhacQuanTest", "status ${status()}")
        say("xem lời bài này")
        for (s in listOf("hàng chờ", "request", "gieo quẻ", "phòng bếp", "nghệ sĩ Châu Thâm"))
            Log.i("YueNhacQuanTest", "navigate $s => " + YueEcosystemBridge.openNhacQuanScreen(ctx, s).let { "${it.ok} ${it.message}" })
    }

    /** Takes about 80 seconds: one minute of music, ten seconds of fade-out, then silence. */
    @Test fun sleepTimerReallyStopsTheMusic() {
        say("phat bai xich linh")
        assertTrue(status().toString(), status().optBoolean("isPlaying"))
        assertTrue(say("tat nhac sau 1 phut").contains("1 phút"))
        Thread.sleep(40_000)
        assertTrue("still playing before time", status().optBoolean("isPlaying"))
        Thread.sleep(38_000)
        assertFalse("stopped", status().optBoolean("isPlaying"))
        assertFalse(status().has("sleepTimerMinutesLeft"))
    }

    @Test fun triAmRemembersTheConversation() {
        for (q in listOf("gợi ý 3 bài của Châu Thâm", "bài thứ 2 nói về điều gì", "đổi cho anh bài khác")) {
            val out = YueEcosystemBridge.askTriAm(ctx, q, autoPlay = false)
            Log.i("YueNhacQuanTest", "Tri Âm: $q => ${out.ok} ${out.message.replace('\n', ' ').take(420)}")
            assertTrue(out.message, out.ok)
        }
    }
}
