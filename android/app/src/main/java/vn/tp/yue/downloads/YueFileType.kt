package vn.tp.yue.downloads

import java.io.File
import java.io.FileInputStream
import java.nio.charset.StandardCharsets
import java.util.Locale

/**
 * Magic-byte & Content-Type file type detector so downloaded files keep the right extension
 * even when served with generic names or `application/octet-stream`.
 * Pure Kotlin (no Android deps) for fast JVM unit tests.
 */
object YueFileType {

    private val extByMime = HashMap<String, String>()
    private val mimeByExt = HashMap<String, String>()

    private fun put(mime: String, ext: String, vararg more: String) {
        extByMime[mime] = ext
        if (!mimeByExt.containsKey(ext)) mimeByExt[ext] = mime
        for (e in more) {
            if (e.startsWith(".")) {
                if (!mimeByExt.containsKey(e)) mimeByExt[e] = mime
            } else if (!extByMime.containsKey(e)) {
                extByMime[e] = ext
            }
        }
    }

    init {
        put("image/jpeg", ".jpg", ".jpeg", ".jpe", ".jfif", "image/jpg", "image/pjpeg")
        put("image/png", ".png", "image/apng", "image/x-png")
        put("image/gif", ".gif")
        put("image/webp", ".webp")
        put("image/avif", ".avif")
        put("image/heic", ".heic", "image/heif", ".heif")
        put("image/bmp", ".bmp", "image/x-ms-bmp")
        put("image/svg+xml", ".svg")
        put("image/x-icon", ".ico", "image/vnd.microsoft.icon")
        put("image/tiff", ".tiff", ".tif")
        put("video/mp4", ".mp4", ".m4v")
        put("video/webm", ".webm")
        put("video/x-matroska", ".mkv")
        put("video/quicktime", ".mov")
        put("video/3gpp", ".3gp")
        put("video/mp2t", ".ts")
        put("video/x-msvideo", ".avi")
        put("video/x-flv", ".flv")
        put("audio/mpeg", ".mp3", "audio/mp3")
        put("audio/mp4", ".m4a", "audio/x-m4a", "audio/aac-mp4")
        put("audio/aac", ".aac")
        put("audio/ogg", ".ogg", ".oga")
        put("audio/opus", ".opus")
        put("audio/flac", ".flac", "audio/x-flac")
        put("audio/wav", ".wav", "audio/x-wav", "audio/wave", "audio/vnd.wave")
        put("audio/webm", ".weba")
        put("application/pdf", ".pdf")
        put("application/zip", ".zip", "application/x-zip-compressed")
        put("application/vnd.android.package-archive", ".apk")
        put("application/x-rar-compressed", ".rar", "application/vnd.rar")
        put("application/x-7z-compressed", ".7z")
        put("application/gzip", ".gz", "application/x-gzip")
        put("application/epub+zip", ".epub")
        put("application/json", ".json")
        put("application/msword", ".doc")
        put("application/vnd.openxmlformats-officedocument.wordprocessingml.document", ".docx")
        put("application/vnd.ms-excel", ".xls")
        put("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", ".xlsx")
        put("application/vnd.ms-powerpoint", ".ppt")
        put("application/vnd.openxmlformats-officedocument.presentationml.presentation", ".pptx")
        put("text/plain", ".txt")
        put("text/csv", ".csv")
        put("text/html", ".html", ".htm")
        put("application/vnd.apple.mpegurl", ".m3u8", "application/x-mpegurl", "audio/mpegurl")
    }

    fun cleanMime(header: String?): String? {
        if (header == null) return null
        val m = header.substringBefore(';').trim().lowercase(Locale.ROOT)
        if (m.isEmpty() || m.indexOf('/') <= 0 || m == "application/octet-stream" ||
            m == "binary/octet-stream" || m == "application/download" ||
            m == "application/force-download" || m == "application/x-download" ||
            m.endsWith("/*")
        ) return null
        return m
    }

    fun extForMime(mime: String?): String? = cleanMime(mime)?.let { extByMime[it] }

    fun mimeForName(name: String?): String? = extOf(name)?.let { mimeByExt[it] }

    fun extOf(name: String?): String? {
        if (name == null) return null
        val slash = maxOf(name.lastIndexOf('/'), name.lastIndexOf('\\'))
        val dot = name.lastIndexOf('.')
        if (dot <= slash + 1 || dot == name.length - 1 || name.length - dot > 8) return null
        val e = name.substring(dot).lowercase(Locale.ROOT)
        for (i in 1 until e.length) {
            val c = e[i]
            if (c !in 'a'..'z' && c !in '0'..'9') return null
        }
        return e
    }

    fun sniff(b: ByteArray?, rawLen: Int = b?.size ?: 0): String? {
        if (b == null) return null
        val len = minOf(rawLen, b.size)
        if (len < 4) return null
        if (u(b, 0) == 0xFF && u(b, 1) == 0xD8 && u(b, 2) == 0xFF) return "image/jpeg"
        if (u(b, 0) == 0x89 && isAscii(b, len, 1, "PNG")) return "image/png"
        if (isAscii(b, len, 0, "GIF8")) return "image/gif"
        if (isAscii(b, len, 0, "RIFF") && isAscii(b, len, 8, "WEBP")) return "image/webp"
        if (isAscii(b, len, 0, "RIFF") && isAscii(b, len, 8, "WAVE")) return "audio/wav"
        if (isAscii(b, len, 0, "RIFF") && isAscii(b, len, 8, "AVI ")) return "video/x-msvideo"
        if (isAscii(b, len, 0, "BM") && len >= 14 && u(b, 6) == 0 && u(b, 7) == 0 && u(b, 8) == 0 && u(b, 9) == 0) {
            return "image/bmp"
        }
        if (u(b, 0) == 0 && u(b, 1) == 0 && u(b, 2) == 1 && u(b, 3) == 0) return "image/x-icon"
        if ((isAscii(b, len, 0, "II") && u(b, 2) == 42 && u(b, 3) == 0) ||
            (isAscii(b, len, 0, "MM") && u(b, 2) == 0 && u(b, 3) == 42)
        ) return "image/tiff"
        if (isAscii(b, len, 0, "%PDF")) return "application/pdf"
        if (isAscii(b, len, 4, "ftyp") && len >= 12) return ftyp(String(b, 8, 4, StandardCharsets.ISO_8859_1))
        if (u(b, 0) == 0x1A && u(b, 1) == 0x45 && u(b, 2) == 0xDF && u(b, 3) == 0xA3) {
            return if (indexOfAscii(b, len, "webm") >= 0) "video/webm" else "video/x-matroska"
        }
        if (isAscii(b, len, 0, "ID3")) return "audio/mpeg"
        if (u(b, 0) == 0xFF && (u(b, 1) and 0xF6) == 0xF0) return "audio/aac"
        if (u(b, 0) == 0xFF && (u(b, 1) and 0xE0) == 0xE0 && (u(b, 1) and 0x06) != 0 &&
            (u(b, 1) and 0x18) != 0x08 && (u(b, 2) shr 4) != 0 && (u(b, 2) shr 4) != 0x0F &&
            ((u(b, 2) shr 2) and 3) != 3
        ) return "audio/mpeg"
        if (isAscii(b, len, 0, "OggS")) return if (indexOfAscii(b, len, "OpusHead") >= 0) "audio/opus" else "audio/ogg"
        if (isAscii(b, len, 0, "fLaC")) return "audio/flac"
        if (isAscii(b, len, 0, "FLV")) return "video/x-flv"
        if (u(b, 0) == 0x47 && len >= 189 && u(b, 188) == 0x47) return "video/mp2t"
        if (isAscii(b, len, 0, "PK") && u(b, 2) == 3 && u(b, 3) == 4) return "application/zip"
        if (isAscii(b, len, 0, "Rar!")) return "application/x-rar-compressed"
        if (u(b, 0) == '7'.code && u(b, 1) == 'z'.code && u(b, 2) == 0xBC && u(b, 3) == 0xAF) return "application/x-7z-compressed"
        if (u(b, 0) == 0x1F && u(b, 1) == 0x8B) return "application/gzip"
        if (isAscii(b, len, 0, "#EXTM3U")) return "application/vnd.apple.mpegurl"
        val head = String(b, 0, minOf(len, 512), StandardCharsets.ISO_8859_1).trim().lowercase(Locale.ROOT)
        if (head.startsWith("<svg") || (head.startsWith("<?xml") && head.contains("<svg"))) return "image/svg+xml"
        if (head.startsWith("<!doctype html") || head.startsWith("<html")) return "text/html"
        return null
    }

    private fun ftyp(brand: String): String {
        val br = brand.lowercase(Locale.ROOT).trim()
        return when {
            br.startsWith("avif") || br.startsWith("avis") -> "image/avif"
            br.startsWith("hei") || br.startsWith("mif1") || br.startsWith("msf1") || br.startsWith("hev") -> "image/heic"
            br.startsWith("m4a") || br.startsWith("m4b") || br.startsWith("f4a") -> "audio/mp4"
            br.startsWith("qt") -> "video/quicktime"
            br.startsWith("3gp") || br.startsWith("3g2") -> "video/3gpp"
            else -> "video/mp4"
        }
    }

    fun sameFormat(a: String?, b: String?): Boolean {
        if (a == null || b == null) return false
        val ea = extByMime[a]
        val eb = extByMime[b]
        return a == b || (ea != null && ea == eb)
    }

    fun isPlaceholderExt(ext: String?): Boolean = ext == null || ext in PLACEHOLDER_EXTS

    private val PLACEHOLDER_EXTS = setOf(
        ".bin", ".tmp", ".dat", ".php", ".asp", ".aspx", ".jsp", ".cgi", ".do", ".action",
        ".htm", ".html", ".download", ".file", ".image", ".img", ".media", ".m3u8", ".mpd"
    )

    fun isMedia(mime: String?): Boolean =
        mime != null && (mime.startsWith("image/") || mime.startsWith("video/") || mime.startsWith("audio/") || mime == "application/pdf")

    fun fixName(rawName: String?, headerMime: String?, sniffed: String?): String {
        val name = if (rawName.isNullOrBlank()) "yue_download" else rawName
        val cur = extOf(name)
        val curMime = cur?.let { mimeByExt[it] }
        val proven = sniffed != null && sniffed != "text/html"
        val want = (if (proven) sniffed else cleanMime(headerMime)) ?: sniffed
        if (want == null || extByMime[want] == null) return name
        if (curMime != null && sameFormat(curMime, want)) return name
        val curKnown = curMime != null && !isPlaceholderExt(cur)
        if (proven) {
            if (curKnown && want == "application/zip" && !isMedia(curMime)) return name
        } else if (curKnown && !(isMedia(want) && isMedia(curMime))) {
            return name
        } else if (cur != null && curMime == null && !isMedia(want)) {
            return name
        }
        val base = if (cur != null && (curMime != null || isPlaceholderExt(cur))) {
            name.substring(0, name.length - cur.length)
        } else name
        return (if (base.isBlank()) "yue_download" else base) + extByMime[want]!!
    }

    fun head(f: File, n: Int = 1024): ByteArray {
        val buf = ByteArray(n)
        var got = 0
        try {
            FileInputStream(f).use { inp ->
                while (got < n) {
                    val r = inp.read(buf, got, n - got)
                    if (r < 0) break
                    got += r
                }
            }
        } catch (_: Exception) {
            got = 0
        }
        return buf.copyOf(got)
    }

    fun fixNameForFile(name: String, f: File, headerMime: String? = null): String {
        val h = head(f, 1024)
        return fixName(name, headerMime, sniff(h, h.size))
    }

    fun mimeOr(name: String?, fallback: String): String = mimeForName(name) ?: fallback

    private fun u(b: ByteArray, i: Int): Int = if (i < b.size) b[i].toInt() and 0xFF else -1

    private fun isAscii(b: ByteArray, len: Int, off: Int, s: String): Boolean {
        if (off + s.length > len) return false
        for (i in s.indices) if ((b[off + i].toInt() and 0xFF) != s[i].code) return false
        return true
    }

    private fun indexOfAscii(b: ByteArray, len: Int, s: String): Int {
        val max = minOf(len, 4096) - s.length
        outer@ for (i in 0..max) {
            for (j in s.indices) if ((b[i + j].toInt() and 0xFF) != s[j].code) continue@outer
            return i
        }
        return -1
    }
}
