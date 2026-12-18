package vn.tp.yue.ai

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YueLunarTest {

    @Test
    fun tetDates() {
        assertEquals(YueLunar.LunarDate(1, 1, 2026, false), YueLunar.solarToLunar(17, 2, 2026))
        assertEquals(YueLunar.LunarDate(1, 1, 2025, false), YueLunar.solarToLunar(29, 1, 2025))
        assertEquals(YueLunar.LunarDate(1, 1, 2024, false), YueLunar.solarToLunar(10, 2, 2024))
        // Vietnam (UTC+7) differs from China here: 21/01/1985, 17/02/2007 and 02/02/2030.
        for ((d, m, y) in listOf(Triple(21, 1, 1985), Triple(17, 2, 2007), Triple(6, 2, 2027), Triple(26, 1, 2028), Triple(2, 2, 2030))) {
            assertEquals(YueLunar.LunarDate(1, 1, y, false), YueLunar.solarToLunar(d, m, y))
        }
        assertEquals("Bính Ngọ", YueLunar.yearCanChi(2026))
        assertEquals("Canh Dần", YueLunar.monthCanChi(1, 2026))
    }

    @Test
    fun leapMonths() {
        assertEquals(YueLunar.LunarDate(1, 6, 2025, true), YueLunar.solarToLunar(25, 7, 2025))
        assertEquals(YueLunar.LunarDate(1, 2, 2023, true), YueLunar.solarToLunar(22, 3, 2023))
        assertEquals(Triple(25, 7, 2025), YueLunar.lunarToSolar(1, 6, 2025, true))
        assertNull(YueLunar.lunarToSolar(1, 3, 2026, true))
    }

    @Test
    fun lunarToSolarRoundTrip() {
        assertEquals(Triple(20, 2, 2027), YueLunar.lunarToSolar(15, 1, 2027, false))
        assertEquals(Triple(17, 2, 2026), YueLunar.lunarToSolar(1, 1, 2026, false))
    }

    @Test
    fun dayCanChiAndTerms() {
        assertEquals("Mậu Ngọ", YueLunar.dayCanChi(YueLunar.jdFromDate(1, 1, 2000)))
        assertEquals("Đông chí", YueLunar.solarTerm(YueLunar.jdFromDate(25, 12, 2026)))
        assertEquals("Lập xuân", YueLunar.solarTerm(YueLunar.jdFromDate(10, 2, 2026)))
        assertEquals(6, YueLunar.auspiciousHours(YueLunar.jdFromDate(18, 12, 2026)).size)
    }

    @Test
    fun tool() {
        val r = YueAgentTools.lunarCalendar(JSONObject().put("date", "15/1/2027").put("calendar", "lunar")).json
        assertTrue(r.optBoolean("ok"))
        assertEquals("20/02/2027", r.getString("solar"))
        val s = YueAgentTools.lunarCalendar(JSONObject().put("date", "2026-02-17")).json
        assertEquals("1/1 năm Bính Ngọ", s.getString("lunar"))
        assertEquals("Thứ ba", s.getString("weekday"))
        assertFalse(YueAgentTools.lunarCalendar(JSONObject().put("date", "31/02/2026")).json.optBoolean("ok"))
        assertTrue(YueAgentTools.lunarCalendar(JSONObject()).json.optBoolean("ok"))
    }
}
