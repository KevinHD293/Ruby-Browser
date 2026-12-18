package vn.tp.yue.ai

import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import kotlin.math.PI
import kotlin.math.floor
import kotlin.math.sin

/**
 * Vietnamese lunar calendar (UTC+7), after Ho Ngoc Duc's published algorithm.
 * Pure arithmetic, no tables: solar <-> lunar dates, can chi, solar terms and
 * auspicious hours, so A Yue never has to guess them.
 */
object YueLunar {

    private const val TZ = 7.0

    data class LunarDate(val day: Int, val month: Int, val year: Int, val leap: Boolean)

    private val CAN = arrayOf("Giáp", "Ất", "Bính", "Đinh", "Mậu", "Kỷ", "Canh", "Tân", "Nhâm", "Quý")
    private val CHI = arrayOf("Tý", "Sửu", "Dần", "Mão", "Thìn", "Tỵ", "Ngọ", "Mùi", "Thân", "Dậu", "Tuất", "Hợi")
    private val TIET_KHI = arrayOf(
        "Xuân phân", "Thanh minh", "Cốc vũ", "Lập hạ", "Tiểu mãn", "Mang chủng",
        "Hạ chí", "Tiểu thử", "Đại thử", "Lập thu", "Xử thử", "Bạch lộ",
        "Thu phân", "Hàn lộ", "Sương giáng", "Lập đông", "Tiểu tuyết", "Đại tuyết",
        "Đông chí", "Tiểu hàn", "Đại hàn", "Lập xuân", "Vũ thủy", "Kinh trập"
    )
    private val GIO_HOANG_DAO = arrayOf(
        "110100101100", "001101001011", "110011010010",
        "101100110100", "001011001101", "010010110011"
    )
    private val THU = arrayOf("Chủ nhật", "Thứ hai", "Thứ ba", "Thứ tư", "Thứ năm", "Thứ sáu", "Thứ bảy")

    fun jdFromDate(dd: Int, mm: Int, yy: Int): Int {
        val a = (14 - mm) / 12
        val y = yy + 4800 - a
        val m = mm + 12 * a - 3
        var jd = dd + (153 * m + 2) / 5 + 365 * y + y / 4 - y / 100 + y / 400 - 32045
        if (jd < 2299161) jd = dd + (153 * m + 2) / 5 + 365 * y + y / 4 - 32083
        return jd
    }

    fun jdToDate(jd: Int): Triple<Int, Int, Int> {
        val b: Int
        val c: Int
        if (jd > 2299160) {
            val a = jd + 32044
            b = (4 * a + 3) / 146097
            c = a - b * 146097 / 4
        } else {
            b = 0
            c = jd + 32082
        }
        val d = (4 * c + 3) / 1461
        val e = c - 1461 * d / 4
        val m = (5 * e + 2) / 153
        val day = e - (153 * m + 2) / 5 + 1
        val month = m + 3 - 12 * (m / 10)
        val year = b * 100 + d - 4800 + m / 10
        return Triple(day, month, year)
    }

    private fun newMoon(k: Int): Double {
        val t = k / 1236.85
        val t2 = t * t
        val t3 = t2 * t
        val dr = PI / 180
        var jd1 = 2415020.75933 + 29.53058868 * k + 0.0001178 * t2 - 0.000000155 * t3
        jd1 += 0.00033 * sin((166.56 + 132.87 * t - 0.009173 * t2) * dr)
        val m = 359.2242 + 29.10535608 * k - 0.0000333 * t2 - 0.00000347 * t3
        val mpr = 306.0253 + 385.81691806 * k + 0.0107306 * t2 + 0.00001236 * t3
        val f = 21.2964 + 390.67050646 * k - 0.0016528 * t2 - 0.00000239 * t3
        var c1 = (0.1734 - 0.000393 * t) * sin(m * dr) + 0.0021 * sin(2 * dr * m)
        c1 = c1 - 0.4068 * sin(mpr * dr) + 0.0161 * sin(dr * 2 * mpr)
        c1 = c1 - 0.0004 * sin(dr * 3 * mpr)
        c1 = c1 + 0.0104 * sin(dr * 2 * f) - 0.0051 * sin(dr * (m + mpr))
        c1 = c1 - 0.0074 * sin(dr * (m - mpr)) + 0.0004 * sin(dr * (2 * f + m))
        c1 = c1 - 0.0004 * sin(dr * (2 * f - m)) - 0.0006 * sin(dr * (2 * f + mpr))
        c1 = c1 + 0.0010 * sin(dr * (2 * f - mpr)) + 0.0005 * sin(dr * (2 * mpr + m))
        val deltaT = if (t < -11) {
            0.001 + 0.000839 * t + 0.0002261 * t2 - 0.00000845 * t3 - 0.000000081 * t * t3
        } else {
            -0.000278 + 0.000265 * t + 0.000262 * t2
        }
        return jd1 + c1 - deltaT
    }

    private fun newMoonDay(k: Int): Int = floor(newMoon(k) + 0.5 + TZ / 24).toInt()

    /** Sun's ecliptic longitude in radians, 0..2PI. */
    private fun sunLongitude(jdn: Double): Double {
        val t = (jdn - 2451545.0) / 36525
        val t2 = t * t
        val dr = PI / 180
        val m = 357.52910 + 35999.05030 * t - 0.0001559 * t2 - 0.00000048 * t * t2
        val l0 = 280.46645 + 36000.76983 * t + 0.0003032 * t2
        var dl = (1.914600 - 0.004817 * t - 0.000014 * t2) * sin(dr * m)
        dl += (0.019993 - 0.000101 * t) * sin(dr * 2 * m) + 0.000290 * sin(dr * 3 * m)
        var l = (l0 + dl) * dr
        l -= PI * 2 * floor(l / (PI * 2))
        return l
    }

    private fun sunSector(dayNumber: Int): Int =
        floor(sunLongitude(dayNumber - 0.5 - TZ / 24) / PI * 6).toInt()

    private fun lunarMonth11(yy: Int): Int {
        val off = jdFromDate(31, 12, yy) - 2415021
        val k = floor(off / 29.530588853).toInt()
        var nm = newMoonDay(k)
        if (sunSector(nm) >= 9) nm = newMoonDay(k - 1)
        return nm
    }

    private fun leapMonthOffset(a11: Int): Int {
        val k = floor((a11 - 2415021.076998695) / 29.530588853 + 0.5).toInt()
        var last: Int
        var i = 1
        var arc = sunSector(newMoonDay(k + i))
        do {
            last = arc
            i++
            arc = sunSector(newMoonDay(k + i))
        } while (arc != last && i < 14)
        return i - 1
    }

    fun solarToLunar(dd: Int, mm: Int, yy: Int): LunarDate {
        val dayNumber = jdFromDate(dd, mm, yy)
        val k = floor((dayNumber - 2415021.076998695) / 29.530588853).toInt()
        var monthStart = newMoonDay(k + 1)
        if (monthStart > dayNumber) monthStart = newMoonDay(k)
        var a11 = lunarMonth11(yy)
        var b11 = a11
        var lunarYear: Int
        if (a11 >= monthStart) {
            lunarYear = yy
            a11 = lunarMonth11(yy - 1)
        } else {
            lunarYear = yy + 1
            b11 = lunarMonth11(yy + 1)
        }
        val lunarDay = dayNumber - monthStart + 1
        val diff = (monthStart - a11) / 29
        var leap = false
        var lunarMonth = diff + 11
        if (b11 - a11 > 365) {
            val leapDiff = leapMonthOffset(a11)
            if (diff >= leapDiff) {
                lunarMonth = diff + 10
                if (diff == leapDiff) leap = true
            }
        }
        if (lunarMonth > 12) lunarMonth -= 12
        if (lunarMonth >= 11 && diff < 4) lunarYear -= 1
        return LunarDate(lunarDay, lunarMonth, lunarYear, leap)
    }

    /** Null when the lunar date does not exist (e.g. a leap month that year does not have). */
    fun lunarToSolar(day: Int, month: Int, year: Int, leap: Boolean): Triple<Int, Int, Int>? {
        if (day !in 1..30 || month !in 1..12) return null
        val a11: Int
        val b11: Int
        if (month < 11) {
            a11 = lunarMonth11(year - 1)
            b11 = lunarMonth11(year)
        } else {
            a11 = lunarMonth11(year)
            b11 = lunarMonth11(year + 1)
        }
        var off = month - 11
        if (off < 0) off += 12
        if (b11 - a11 > 365) {
            val leapOff = leapMonthOffset(a11)
            var leapMonth = leapOff - 2
            if (leapMonth < 0) leapMonth += 12
            if (leap && month != leapMonth) return null
            if (leap || off >= leapOff) off += 1
        } else if (leap) {
            return null
        }
        val k = floor(0.5 + (a11 - 2415021.076998695) / 29.530588853).toInt()
        val monthStart = newMoonDay(k + off)
        val result = jdToDate(monthStart + day - 1)
        // Day 30 in a 29-day month spills into the next month.
        val back = solarToLunar(result.first, result.second, result.third)
        if (back.day != day || back.month != month || back.leap != leap) return null
        return result
    }

    fun yearCanChi(lunarYear: Int): String = CAN[(lunarYear + 6) % 10] + " " + CHI[(lunarYear + 8) % 12]

    fun monthCanChi(lunarMonth: Int, lunarYear: Int): String =
        CAN[(lunarYear * 12 + lunarMonth + 3) % 10] + " " + CHI[(lunarMonth + 1) % 12]

    fun dayCanChi(jd: Int): String = CAN[(jd + 9) % 10] + " " + CHI[(jd + 1) % 12]

    /** Solar term in effect on this day. */
    fun solarTerm(jd: Int): String {
        val idx = floor(sunLongitude(jd + 1 - 0.5 - TZ / 24) / PI * 12).toInt().coerceIn(0, 23)
        return TIET_KHI[idx]
    }

    fun auspiciousHours(jd: Int): List<String> {
        val pattern = GIO_HOANG_DAO[((jd + 1) % 12) % 6]
        val out = ArrayList<String>(6)
        for (i in 0 until 12) {
            if (pattern[i] == '1') {
                val start = (i * 2 + 23) % 24
                val end = (i * 2 + 1) % 24
                out.add("${CHI[i]} ($start-${end}h)")
            }
        }
        return out
    }

    fun formatLunar(l: LunarDate): String =
        "${l.day}/${l.month}${if (l.leap) " (nhuận)" else ""} năm ${yearCanChi(l.year)}"

    /** One line for the system prompt: today's lunar date. */
    fun todayLine(nowMillis: Long = System.currentTimeMillis()): String {
        val c = Calendar.getInstance()
        c.timeInMillis = nowMillis
        val d = c.get(Calendar.DAY_OF_MONTH)
        val m = c.get(Calendar.MONTH) + 1
        val y = c.get(Calendar.YEAR)
        val l = solarToLunar(d, m, y)
        val jd = jdFromDate(d, m, y)
        return "Âm lịch hôm nay: ${formatLunar(l)}, ngày ${dayCanChi(jd)}, tiết ${solarTerm(jd)}."
    }

    /** Full description of one solar day, the `lunar_calendar` tool's answer. */
    fun describe(dd: Int, mm: Int, yy: Int): JSONObject {
        val jd = jdFromDate(dd, mm, yy)
        val l = solarToLunar(dd, mm, yy)
        val weekday = THU[(jd + 1) % 7]
        return JSONObject()
            .put("solar", String.format("%02d/%02d/%04d", dd, mm, yy))
            .put("weekday", weekday)
            .put("lunar", formatLunar(l))
            .put("lunar_day", l.day)
            .put("lunar_month", l.month)
            .put("lunar_leap_month", l.leap)
            .put("lunar_year", l.year)
            .put("year_can_chi", yearCanChi(l.year))
            .put("month_can_chi", monthCanChi(l.month, l.year))
            .put("day_can_chi", dayCanChi(jd))
            .put("solar_term", solarTerm(jd))
            .put("auspicious_hours", JSONArray(auspiciousHours(jd)))
    }
}
