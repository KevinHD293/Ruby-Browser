package vn.tp.yue.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class YueScreenTranslatorTest {

    @Test
    fun parseBlocksHandlesValidJsonAndSortsTopToBottom() {
        val raw = """
            {"blocks":[
              {"box":[300,100,360,800],"src":"确认付款","t":"Xác nhận thanh toán"},
              {"box":[50,40,120,500],"src":"设置","t":"Cài đặt"}
            ]}
        """.trimIndent()
        val res = YueScreenTranslator.parseBlocks(raw)
        assertTrue(res.summary.isEmpty())
        assertEquals(2, res.blocks.size)
        assertEquals("Cài đặt", res.blocks[0].text)
        assertEquals("设置", res.blocks[0].src)
        assertEquals("Xác nhận thanh toán", res.blocks[1].text)
    }

    @Test
    fun parseBlocksStripsCodeFencesAndDeduplicatesOverlaps() {
        val raw = """
            ```json
            [
              {"box_2d":[-10,20,1050,500],"original":"打开","vi":"Mở"},
              {"box_2d":[0,22,1000,498],"original":"打开","translation":"Mở ngay"},
              {"box_2d":[400,400,300,500],"t":"Invalid box"}
            ]
            ```
        """.trimIndent()
        val res = YueScreenTranslator.parseBlocks(raw)
        assertEquals(1, res.blocks.size)
        val b = res.blocks[0]
        assertEquals(0, b.ymin)
        assertEquals(20, b.xmin)
        assertEquals(1000, b.ymax)
        assertEquals(500, b.xmax)
        assertEquals("Mở", b.text)
    }

    @Test
    fun parseBlocksHandlesEmptyListAndPlainTextFallback() {
        val emptyJson = YueScreenTranslator.parseBlocks("""{"blocks":[]}""")
        assertTrue(emptyJson.blocks.isEmpty())
        assertTrue(emptyJson.summary.isEmpty())

        val fallback = YueScreenTranslator.parseBlocks("Tiêu đề trang: Cài đặt hệ thống\nNút xanh: Xác nhận")
        assertTrue(fallback.blocks.isEmpty())
        assertTrue(fallback.summary.contains("Xác nhận"))
    }
}
