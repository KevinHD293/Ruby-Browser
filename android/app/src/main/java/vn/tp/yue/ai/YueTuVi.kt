package vn.tp.yue.ai

import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale

/**
 * Pure Kotlin Tu Vi Dau So & Tu Tru Engine (14 Chinh Tinh x 12 Cung + Cuc + Han Nam):
 * Exact textbook placement computed locally (0 LLM tokens), returned to `tu_vi_chart`.
 */
object YueTuVi {

    private val CUNG_NAMES = arrayOf(
        "M\u1EC7nh", "Ph\u1EE5 M\u1EABu", "Ph\u00FAc \u0110\u1EE9c", "\u0110i\u1EC1n Tr\u1EA1ch",
        "Quan L\u1ED9c", "N\u00F4 B\u1ED9c", "Thi\u00EAn Di", "T\u1EADt \u00C1ch",
        "T\u00E0i B\u1EA1ch", "T\u1EED T\u1EE9c", "Phu Th\u00EA", "Huynh \u0110\u1EC7"
    )
    private val TU_VI_RING = listOf(
        0 to "T\u1EED Vi", -1 to "Thi\u00EAn C\u01A1", -3 to "Th\u00E1i D\u01B0\u01A1ng",
        -4 to "V\u0169 Kh\u00FAc", -5 to "Thi\u00EAn \u0110\u1ED3ng", -8 to "Li\u00EAm Trinh"
    )
    private val THIEN_PHU_RING = listOf(
        0 to "Thi\u00EAn Ph\u1EE7", 1 to "Th\u00E1i \u00C2m", 2 to "Tham Lang",
        3 to "C\u1EF1 M\u00F4n", 4 to "Thi\u00EAn T\u01B0\u1EDBng", 5 to "Thi\u00EAn L\u01B0\u01A1ng",
        6 to "Th\u1EA5t S\u00E1t", 10 to "Ph\u00E1 Qu\u00E2n"
    )
    private val HOANG_OC_NAMES = arrayOf(
        "Nh\u1EA5t Ki\u1EBFt", "Nh\u00EC Nghi", "Tam \u0110\u1ECBa S\u00E1t",
        "T\u1EE9 T\u1EA5n T\u00E0i", "Ng\u0169 Th\u1ECD T\u1EED", "L\u1EE5c Hoang \u1ED0c"
    )

    fun buildChart(
        dd: Int,
        mm: Int,
        yy: Int,
        isLunar: Boolean = false,
        leap: Boolean = false,
        hour: Int = 12,
        gender: String = "",
        viewYear: Int = Calendar.getInstance().get(Calendar.YEAR)
    ): JSONObject {
        val solar = if (isLunar) {
            YueLunar.lunarToSolar(dd, mm, yy, leap)
                ?: return JSONObject().put("ok", false).put("error", "Invalid lunar birth date")
        } else {
            if (YueLunar.jdToDate(YueLunar.jdFromDate(dd, mm, yy)) != Triple(dd, mm, yy)) {
                return JSONObject().put("ok", false).put("error", "Invalid solar birth date")
            }
            Triple(dd, mm, yy)
        }
        val jd = YueLunar.jdFromDate(solar.first, solar.second, solar.third)
        val lunar = YueLunar.solarToLunar(solar.first, solar.second, solar.third)
        val (yCan, yChi) = YueLunar.yearCanChiIdx(lunar.year)
        val (mCan, mChi) = YueLunar.monthCanChiIdx(lunar.month, lunar.year)
        val (dCan, dChi) = YueLunar.dayCanChiIdx(jd)
        val h = hour.coerceIn(0, 23)
        val hChi = ((h + 1) / 2) % 12
        val hCan = ((dCan % 5) * 2 + hChi) % 10

        val (banMenh, menhElem) = YueLunar.napAm(yCan, yChi)
        val menhChi = ((2 + (lunar.month - 1) - hChi) % 12 + 12) % 12
        val thanChi = (2 + (lunar.month - 1) + hChi) % 12

        // Ngu Ho Don gives Can of Cung Menh -> Nap Am determines Ngu Hanh Cuc (2,3,4,5,6).
        val danCan = ((yCan % 5) * 2 + 2) % 10
        val menhCan = (danCan + (menhChi - 2 + 12) % 12) % 10
        val cucElem = YueLunar.napAm(menhCan, menhChi).second
        val (cucNum, cucName) = when (cucElem) {
            "Th\u1EE7y" -> 2 to "Th\u1EE7y Nh\u1ECB C\u1EE5c"
            "M\u1ED9c" -> 3 to "M\u1ED9c Tam C\u1EE5c"
            "Kim" -> 4 to "Kim T\u1EE9 C\u1EE5c"
            "Th\u1ED5" -> 5 to "Th\u1ED5 Ng\u0169 C\u1EE5c"
            else -> 6 to "H\u1ECFa L\u1EE5c C\u1EE5c"
        }

        // Textbook Tu Vi & Thien Phu placement for 14 Chinh Tinh across 12 Chi positions.
        var k = 0
        while ((lunar.day + k) % cucNum != 0) k++
        val q = (lunar.day + k) / cucNum
        val base = (2 + q - 1) % 12
        val tuViChi = if (k % 2 == 1) ((base - k) % 12 + 12) % 12 else (base + k) % 12
        val thienPhuChi = (4 - tuViChi + 12) % 12

        val starsAtChi = Array(12) { ArrayList<String>(3) }
        for ((off, name) in TU_VI_RING) {
            starsAtChi[((tuViChi + off) % 12 + 12) % 12].add(name)
        }
        for ((off, name) in THIEN_PHU_RING) {
            starsAtChi[(thienPhuChi + off) % 12].add(name)
        }

        val palaces = JSONArray()
        for (i in 0 until 12) {
            val chi = (menhChi + i) % 12
            palaces.put(
                JSONObject()
                    .put("cung", CUNG_NAMES[i])
                    .put("chi", YueLunar.chiName(chi))
                    .put("is_than", chi == thanChi)
                    .put("stars", JSONArray(starsAtChi[chi]))
            )
        }

        val han = computeAnnualHan(lunar.year, yChi, viewYear, gender)
        val tuTru = JSONObject()
            .put("year", "${YueLunar.canName(yCan)} ${YueLunar.chiName(yChi)}")
            .put("month", "${YueLunar.canName(mCan)} ${YueLunar.chiName(mChi)}")
            .put("day", "${YueLunar.canName(dCan)} ${YueLunar.chiName(dChi)}")
            .put("hour", "${YueLunar.canName(hCan)} ${YueLunar.chiName(hChi)}")

        val thanCungName = CUNG_NAMES[(thanChi - menhChi + 12) % 12]
        return JSONObject()
            .put("ok", true)
            .put("solar_birth", String.format(Locale.US, "%02d/%02d/%04d", solar.first, solar.second, solar.third))
            .put("lunar_birth", YueLunar.formatLunar(lunar))
            .put("birth_hour", h)
            .put("gender", gender.ifBlank { "chung" })
            .put("ban_menh", banMenh)
            .put("menh_element", menhElem)
            .put("cuc", cucName)
            .put("cuc_num", cucNum)
            .put("menh_chi", YueLunar.chiName(menhChi))
            .put("than_chi", YueLunar.chiName(thanChi))
            .put("than_cung", thanCungName)
            .put("tu_vi_chi", YueLunar.chiName(tuViChi))
            .put("menh_stars", JSONArray(starsAtChi[menhChi]))
            .put("tu_tru", tuTru)
            .put("palaces", palaces)
            .put("han_nam", han)
    }

    private fun computeAnnualHan(birthLunarYear: Int, birthChi: Int, viewYear: Int, gender: String): JSONObject {
        val vChi = YueLunar.yearCanChiIdx(viewYear).second
        val tuoiMu = (viewYear - birthLunarYear + 1).coerceAtLeast(1)
        val tamTaiBad = when (birthChi) {
            8, 0, 4 -> setOf(2, 3, 4)   // Than-Ty-Thin -> Dan-Mao-Thin
            2, 6, 10 -> setOf(8, 9, 10) // Dan-Ngo-Tuat -> Than-Dau-Tuat
            5, 9, 1 -> setOf(11, 0, 1)  // Ty-Dau-Suu -> Hoi-Ty-Suu
            else -> setOf(5, 6, 7)      // Hoi-Mao-Mui -> Ty-Ngo-Mui
        }
        val kimLauRem = tuoiMu % 9
        val kimLauBad = kimLauRem in setOf(1, 3, 6, 8)
        val hoangOcIdx = ((tuoiMu / 10 - 1) + (tuoiMu % 10)) % 6
        val safeHo = (hoangOcIdx + 6) % 6
        val thaiTue = when ((vChi - birthChi + 12) % 12) {
            0 -> "Tr\u1EF1c Th\u00E1i Tu\u1EBF"
            6 -> "Xung Th\u00E1i Tu\u1EBF"
            3, 9 -> "H\u00ECnh/H\u1EA1i Th\u00E1i Tu\u1EBF"
            else -> "B\u00ECnh h\u00F2a"
        }
        return JSONObject()
            .put("view_year", viewYear)
            .put("year_can_chi", YueLunar.yearCanChi(viewYear))
            .put("tuoi_mu", tuoiMu)
            .put("tam_tai", vChi in tamTaiBad)
            .put("kim_lau", kimLauBad)
            .put("hoang_oc", HOANG_OC_NAMES[safeHo])
            .put("hoang_oc_good", safeHo in setOf(0, 1, 3))
            .put("thai_tue", thaiTue)
            .put("gender", gender)
    }
}
