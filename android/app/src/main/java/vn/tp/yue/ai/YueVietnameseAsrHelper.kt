package vn.tp.yue.ai

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Pure Kotlin Vietnamese speech recognition helper:
 * - Zero-token phonetic correction for common Vietnamese ASR misrecognitions & ecosystem names.
 * - Multi-candidate rescoring across Android SpeechRecognizer N-best hypotheses.
 * - Safe 16-bit PCM gain normalization before Cloud STT upload.
 */
object YueVietnameseAsrHelper {

    val BIASING_STRINGS: ArrayList<String> = arrayListOf(
        "A Yue",
        "Yue Browser",
        "Nhạc Quán",
        "Tịch Phong Nhạc Quán",
        "Chiếu Âm",
        "Tri Âm",
        "Tri Âm Đạo Sĩ",
        "Tàng thư",
        "Tịch Phong",
        "YOYO",
        "Yue EQ",
        "YouTube",
        "playlist",
        "thời tiết",
        "lịch âm",
        "bài mới nhất",
        "bảng xếp hạng",
        "Google Drive",
        "Telegram"
    )

    private data class ReplacementRule(val pattern: Regex, val replacement: String)

    private val PHONETIC_RULES: List<ReplacementRule> = listOf(
        ReplacementRule(
            Regex("(?iu)(?<![\\p{L}])(a\\s*duê|a\\s*dê|a\\s*uê|ai\\s*uê|á\\s*duê|a\\s*diu|a\\s*giu|a\\s*iu|a\\s*yue|ayue)(?![\\p{L}])"),
            "A Yue"
        ),
        ReplacementRule(
            Regex("(?iu)(?<![\\p{L}])(nhạc\\s*quấn|nhạc\\s*quân|nhặt\\s*quán|nhạc\\s*quảng|nhạc\\s*quán)(?![\\p{L}])"),
            "Nhạc Quán"
        ),
        ReplacementRule(
            Regex("(?iu)(?<![\\p{L}])(chiếu\\s*ầm|chiêu\\s*âm|chiếu\\s*ăn|chiếu\\s*ấm|chiếu\\s*âm)(?![\\p{L}])"),
            "Chiếu Âm"
        ),
        ReplacementRule(
            Regex("(?iu)(?<![\\p{L}])(tích\\s*phong|thích\\s*phong|tịch\\s*phông|tịch\\s*phong)(?![\\p{L}])"),
            "Tịch Phong"
        ),
        ReplacementRule(
            Regex("(?iu)(?<![\\p{L}])(tri\\s*ầm|trí\\s*âm|tri\\s*âm)(?![\\p{L}])"),
            "Tri Âm"
        ),
        ReplacementRule(
            Regex("(?iu)(?<![\\p{L}])(tàng\\s*thứ|tàn\\s*thư|tàng\\s*thưa|tàng\\s*thư)(?![\\p{L}])"),
            "Tàng thư"
        ),
        ReplacementRule(
            Regex("(?iu)(?<![\\p{L}])(yô\\s*yô|dô\\s*dô|giô\\s*giô|yo\\s*yo|yoyo)(?![\\p{L}])"),
            "YOYO"
        ),
        ReplacementRule(
            Regex("(?iu)(?<![\\p{L}])(play\\s+list|pờ\\s*lây\\s*lít|bờ\\s*lây\\s*lít)(?![\\p{L}])"),
            "playlist"
        ),
        ReplacementRule(
            Regex("(?iu)(?<![\\p{L}])(iu\\s*túp|du\\s*túp|diu\\s*túp|iu\\s*tu\\s*bi)(?![\\p{L}])"),
            "YouTube"
        ),
        ReplacementRule(
            Regex("(?iu)(?<![\\p{L}])(gú\\s*gồ|gu\\s*gồ)(?![\\p{L}])"),
            "Google"
        )
    )

    private val VI_DIACRITIC_RE = Regex("[àáảãạăằắẳẵặâầấẩẫậèéẻẽẹêềếểễệìíỉĩịòóỏõọôồốổỗộơờớởỡợùúủũụưừứửữựỳýỷỹỵđĐÀÁẢÃẠĂẰẮẲẴẶÂẦẤẨẪẬÈÉẺẼẸÊỀẾỂỄỆÌÍỈĨỊÒÓỎÕỌÔỒỐỔỖỘƠỜỚỞỠỢÙÚỦŨỤƯỪỨỬỮỰỲÝỶỸỴ]")

    private val DOMAIN_HINT_RE = Regex(
        "(?iu)(a yue|nhạc quán|chiếu âm|tri âm|tịch phong|yoyo|tàng thư|playlist|thời tiết|lịch âm|bài mới nhất|bảng xếp hạng)"
    )

    private val HALLUCINATION_RULES: List<Regex> = listOf(
        Regex("(?iu)(ghiền\\s*mì\\s*gõ|ghien\\s*mi\\s*go)"),
        Regex("(?iu)(hãy\\s+subscribe|subscribe\\s+cho\\s+kênh|đăng\\s+ký\\s+kênh|không\\s+bỏ\\s+lỡ\\s+những\\s+video)"),
        Regex("(?iu)cảm\\s+ơn\\s+(?:các\\s+bạn|quý\\s+vị|mọi\\s+người)\\s+đã\\s+(?:theo\\s+dõi|xem)"),
        Regex("(?iu)hẹn\\s+gặp\\s+lại\\s+(?:các\\s+bạn|quý\\s+vị|mọi\\s+người)\\s+trong\\s+những\\s+video"),
        Regex("(?iu)(lala\\s*school|la\\s+la\\s+school|fap\\s*tv)"),
        Regex("(?iu)^(?:thank(?:s|\\s+you)\\s+for\\s+watching|please\\s+subscribe|subtitles?\\s+by\\b.*|amara\\.org)[.!?\\s]*$")
    )

    fun isWhisperHallucination(raw: String): Boolean {
        val clean = raw.trim().replace(Regex("\\s+"), " ")
        if (clean.isEmpty()) return false
        return HALLUCINATION_RULES.any { it.containsMatchIn(clean) }
    }

    fun sanitizeCloudTranscript(raw: String): String {
        val trimmed = raw.trim().trim('"', '\'')
        if (trimmed.isEmpty() || isWhisperHallucination(trimmed)) return ""
        return normalizeVietnameseTranscript(trimmed)
    }

    fun normalizeVietnameseTranscript(raw: String): String {
        var out = raw.trim().replace(Regex("\\s+"), " ")
        if (out.isEmpty()) return ""
        for (rule in PHONETIC_RULES) {
            out = rule.pattern.replace(out, rule.replacement)
        }
        return out.replace(Regex("\\s+"), " ").trim()
    }

    fun selectBestCandidate(
        candidates: List<String>,
        confidenceScores: FloatArray?,
        isVi: Boolean
    ): String {
        if (candidates.isEmpty()) return ""
        var bestText = ""
        var bestScore = Float.NEGATIVE_INFINITY
        for ((idx, raw) in candidates.withIndex()) {
            val cleaned = normalizeVietnameseTranscript(raw)
            if (cleaned.isEmpty()) continue
            val rawConf = confidenceScores?.getOrNull(idx)
            var score = if (rawConf != null && rawConf >= 0f) {
                rawConf
            } else {
                (1.0f - idx * 0.08f).coerceAtLeast(0.2f)
            }
            if (isVi) {
                if (VI_DIACRITIC_RE.containsMatchIn(cleaned)) {
                    score += 0.14f
                } else {
                    score -= 0.12f
                }
            }
            if (DOMAIN_HINT_RE.containsMatchIn(cleaned.lowercase(Locale.ROOT))) {
                score += 0.12f
            }
            if (score > bestScore) {
                bestScore = score
                bestText = cleaned
            }
        }
        return bestText.ifEmpty { normalizeVietnameseTranscript(candidates.firstOrNull().orEmpty()) }
    }

    /** Amplifies quiet 16-bit LE mono PCM up to ~75% peak without clipping; leaves silence untouched. */
    fun normalizePcm16(pcm: ByteArray): ByteArray {
        if (pcm.size < 4) return pcm
        val sampleCount = pcm.size / 2
        val inBuf = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN)
        var maxAbs = 0
        for (i in 0 until sampleCount) {
            val a = abs(inBuf.getShort(i * 2).toInt())
            if (a > maxAbs) maxAbs = a
        }
        if (maxAbs < 250 || maxAbs >= 24000) return pcm
        val gain = (24500f / maxAbs.toFloat()).coerceIn(1.0f, 4.5f)
        if (gain <= 1.08f) return pcm

        val out = ByteArray(pcm.size)
        val outBuf = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until sampleCount) {
            val s = inBuf.getShort(i * 2).toInt()
            val scaled = (s * gain).roundToInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            outBuf.putShort(i * 2, scaled.toShort())
        }
        return out
    }
}
