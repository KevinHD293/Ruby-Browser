package vn.tp.yue.userscripts

import java.util.Locale
import java.util.regex.Pattern

/**
 * Vietnamese spoken-prosody normalizer, 3-endpoint Google `translate_tts` rotation,
 * and safe MP3 trailing-silence frame trimmer (0 extra dependencies).
 */
object YueGoogleTtsUtils {

    val ENDPOINTS = arrayOf(
        "https://translate.googleapis.com/translate_tts?ie=UTF-8&client=gtx&tl=",
        "https://translate.google.com/translate_tts?ie=UTF-8&client=tw-ob&tl=",
        "https://clients5.google.com/translate_tts?ie=UTF-8&client=dict-chrome-ex&tl="
    )

    private const val WB_L = "(?<![\\p{L}\\p{N}])"
    private const val WB_R = "(?![\\p{L}\\p{N}])"
    private val LEADING_BULLETS = Pattern.compile("(?m)^\\s*[\\u2022\\u25AA\\u25AB\\u25B8\\u25BA\\u25C6\\u25C7\\u25CB\\u25CF\\u2192\\u21D2\\u00BB\\u203A]+\\s*")
    private val LEADING_DASH = Pattern.compile("(?m)^\\s*[-\\u2013\\u2014]+\\s+")
    private val MULTI_DOTS = Pattern.compile("\\.{2,}")
    private val SPACED_RANGE = Pattern.compile("(\\d+)\\s+[-\\u2013]\\s+(\\d+)")
    private val SPACED_DASH = Pattern.compile("\\s+[-\\u2013\\u2014]+\\s+")
    private val MULTI_SPACE = Pattern.compile("[ \\t\\x0B\\f\\r]+")
    private val VI_RULES = listOf(
        Pattern.compile("(?i)${WB_L}PGS\\.?\\s*TS\\.(?=\\s|$)") to "Phó giáo sư, Tiến sĩ",
        Pattern.compile("(?i)${WB_L}GS\\.?\\s*TS\\.(?=\\s|$)") to "Giáo sư, Tiến sĩ",
        Pattern.compile("${WB_L}PGS\\.(?=\\s|$)") to "Phó giáo sư",
        Pattern.compile("${WB_L}GS\\.(?=\\s|$)") to "Giáo sư",
        Pattern.compile("${WB_L}ThS\\.(?=\\s|$)") to "Thạc sĩ",
        Pattern.compile("${WB_L}TS\\.\\s+(?=\\p{Lu})") to "Tiến sĩ ",
        Pattern.compile("${WB_L}BS\\.\\s+(?=\\p{Lu})") to "Bác sĩ ",
        Pattern.compile("(?i)${WB_L}TP\\.\\s*HCM$WB_R") to "Thành phố Hồ Chí Minh",
        Pattern.compile("(?i)${WB_L}TP\\.\\s+(?=\\p{Lu})") to "Thành phố ",
        Pattern.compile("${WB_L}ĐH\\s+(?=\\p{Lu})") to "Đại học ",
        Pattern.compile("${WB_L}UBND$WB_R") to "Ủy ban nhân dân",
        Pattern.compile("${WB_L}HĐND$WB_R") to "Hội đồng nhân dân",
        Pattern.compile("${WB_L}ĐBQH$WB_R") to "Đại biểu Quốc hội",
        Pattern.compile("${WB_L}TAND$WB_R") to "Tòa án nhân dân",
        Pattern.compile("${WB_L}VKSND$WB_R") to "Viện kiểm sát nhân dân",
        Pattern.compile("${WB_L}THPT$WB_R") to "Trung học phổ thông",
        Pattern.compile("${WB_L}THCS$WB_R") to "Trung học cơ sở",
        Pattern.compile("(?i)${WB_L}v\\.v(\\.|\\u2026)+") to "vân vân."
    )

    fun normalizeForSpeech(text: String?, lang: String = "vi", ensureTerminalPunct: Boolean = false): String {
        if (text.isNullOrBlank()) return ""
        var s = LEADING_BULLETS.matcher(text).replaceAll("")
        s = LEADING_DASH.matcher(s).replaceAll("")
        s = MULTI_DOTS.matcher(s).replaceAll("\u2026")
        if (lang.isEmpty() || lang.lowercase(Locale.ROOT).startsWith("vi")) {
            for ((rx, rep) in VI_RULES) s = rx.matcher(s).replaceAll(rep)
            s = SPACED_RANGE.matcher(s).replaceAll("$1 đến $2")
        }
        s = SPACED_DASH.matcher(s).replaceAll(", ")
        s = MULTI_SPACE.matcher(s).replaceAll(" ").trim()
        if (ensureTerminalPunct && s.isNotEmpty()) {
            val last = s.last()
            if (last.isLetterOrDigit() || last == ')' || last == ']' || last == '"' || last == '\u201D') s += "."
        }
        return s
    }

    /** Trims trailing MPEG-2 Layer III silent frames (~192 bytes each at 24kHz/64kbps), keeping 2 guard frames. */
    fun trimMp3Silence(mp3: ByteArray, frameSize: Int = 192): ByteArray {
        if (mp3.size < frameSize * 6) return mp3
        var end = mp3.size
        var silentFrames = 0
        while (end >= frameSize * 4) {
            val off = end - frameSize
            if ((mp3[off].toInt() and 0xFF) != 0xFF) break
            var zeroBody = 0
            for (i in (off + 20) until end) {
                val v = mp3[i].toInt() and 0xFF
                if (v == 0 || v == 0x55 || v == 0xAA) zeroBody++
            }
            val bodyLen = frameSize - 20
            if (zeroBody > (bodyLen * 9) / 10) {
                silentFrames++
                end -= frameSize
            } else {
                break
            }
        }
        if (silentFrames <= 2) return mp3
        val keptEnd = (end + frameSize * 2).coerceAtMost(mp3.size)
        return mp3.copyOf(keptEnd)
    }
}
