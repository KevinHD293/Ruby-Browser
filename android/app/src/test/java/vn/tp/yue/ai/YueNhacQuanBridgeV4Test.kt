package vn.tp.yue.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class YueNhacQuanBridgeV4Test {

    @Test
    fun parsesV4ZeroTokenCommandsCleanly() {
        assertEquals("play_artist", YueNhacQuanCommand.parse("phát nhạc của Châu Thâm")?.action)
        assertEquals("Châu Thâm", YueNhacQuanCommand.parse("phát nhạc của Châu Thâm")?.query)

        assertEquals("play_album", YueNhacQuanCommand.parse("mở album Sơn Hà")?.action)
        assertEquals("play_show", YueNhacQuanCommand.parse("phát OST Trần Tình Lệnh")?.action)
        assertEquals("play_channel", YueNhacQuanCommand.parse("mở kênh Tiết Khí")?.action)

        assertEquals("radio_scene", YueNhacQuanCommand.parse("đổi đài sang đêm khuya")?.action)
        assertEquals("meditation_combo", YueNhacQuanCommand.parse("bật âm cảnh thiền Đêm Mưa Hiền")?.action)
        assertEquals("meditation_channel", YueNhacQuanCommand.parse("mở tiếng mưa")?.action)
        assertEquals("iptv_play", YueNhacQuanCommand.parse("mở kênh IPTV VTV1")?.action)
        assertEquals("connect_handoff", YueNhacQuanCommand.parse("chuyển nhạc sang máy khác")?.action)

        val biOn = YueNhacQuanCommand.parse("bật lời song ngữ")
        assertNotNull(biOn)
        assertEquals("app_setting", biOn!!.action)
        assertEquals("bilingual_lyrics", biOn.source)
        assertEquals("on", biOn.query)

        val biOff = YueNhacQuanCommand.parse("tắt lời bài hát song ngữ")
        assertEquals("app_setting", biOff?.action)
        assertEquals("bilingual_lyrics", biOff?.source)
        assertEquals("off", biOff?.query)

        val statusLyric = YueNhacQuanCommand.parse("bật lời thanh trạng thái")
        assertEquals("status_bar_lyric", statusLyric?.source)
        assertEquals("on", statusLyric?.query)

        val petHide = YueNhacQuanCommand.parse("ẩn tiểu miêu")
        assertEquals("pet", petHide?.source)
        assertEquals("off", petHide?.query)

        val lufs = YueNhacQuanCommand.parse("đặt âm lượng -14 lufs")
        assertEquals("target_lufs", lufs?.source)
        assertEquals("-14", lufs?.query)

        assertEquals("set_eq", YueNhacQuanCommand.parse("bật slow reverb")?.action)
        assertEquals("set_eq", YueNhacQuanCommand.parse("chậm sâu vang")?.action)
        assertEquals("set_eq", YueNhacQuanCommand.parse("thanh nhanh")?.action)
        assertEquals("nguyên bản", YueNhacQuanCommand.parse("tắt biến tấu")?.query)

        assertEquals("navigate", YueNhacQuanCommand.parse("mở shorts")?.action)
        assertEquals("shorts", YueNhacQuanCommand.parse("mở shorts")?.query)
        assertEquals("settings/skins", YueNhacQuanCommand.parse("mở kho skin")?.query)
        assertEquals("settings/hwa", YueNhacQuanCommand.parse("mở bluetooth hwa")?.query)
        assertEquals("settings/tpus", YueNhacQuanCommand.parse("mở cài đặt tpus")?.query)
        assertEquals("settings/sessions", YueNhacQuanCommand.parse("mở phiên thiết bị")?.query)
        assertEquals("settings/widgets", YueNhacQuanCommand.parse("mở kho widget")?.query)
        assertEquals("member", YueNhacQuanCommand.parse("mở trung tâm hội viên")?.query)

        assertEquals("profile_info", YueNhacQuanCommand.parse("xem tu vi Nhạc Quán")?.action)
        assertEquals("tarot", YueNhacQuanCommand.parse("gieo quẻ nhạc hôm nay")?.action)
        assertEquals("download_video", YueNhacQuanCommand.parse("tải video Xích Linh")?.action)
    }

    @Test
    fun selectsNhacQuanToolsForNewV4Keywords() {
        for (q in listOf("mở shorts", "bật slow reverb", "tắt lời song ngữ", "mở kho skin Thủy Kính", "chỉnh bluetooth HWA", "tải video vào Tàng Ảnh")) {
            val groups = YueAgentTools.selectRelevantGroups(q)
            assertEquals("Expected NHAC_QUAN tool group for: $q", true, YueAgentTools.ToolGroup.NHAC_QUAN in groups)
        }
    }
}
