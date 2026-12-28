package vn.tp.yue.media

import android.os.Build
import vn.tp.yue.core.UserAgentManager
import vn.tp.yue.downloads.DownloadCoordinator
import vn.tp.yue.downloads.YueNetRetry
import vn.tp.yue.nativecore.YueNative
import vn.tp.yue.core.YueNetBypass
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.regex.Pattern

/**
 * Unified Facebook / Instagram / Threads reel & video picker:
 * - Decodes base64 JSON `efg=` labels (`xpv_asset_id`, `video_id`, `duration_s`, `bitrate`, `vencode_tag`)
 * - Matches the exact playing reel instead of preloaded feed videos
 * - For Facebook, fetches desktop reel page (cookieless first, then cookies if <3 video qualities)
 * - Gates AV1 muxing to SDK >= 34 and drops VP9 for MP4 compatibility
 */
object YueMetaMedia {

    private const val B64 = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"

    data class Item(
        val url: String,
        var tag: String = "",
        var asset: String = "",
        var videoId: String = "",
        var seconds: Long = -1L,
        var bitrate: Long = 0L
    ) {
        fun isAudio(): Boolean = tag.contains("audio")
        fun isWhole(): Boolean = tag.contains("progressive")

        fun height(): Int {
            val m = HEIGHT_RX.matcher(tag)
            return if (m.find()) (m.group(1) ?: m.group(2))?.toIntOrNull() ?: 0 else 0
        }

        fun codecRank(): Int = when {
            tag.contains("av1") -> 0
            tag.contains("vp9") -> 1
            else -> 2
        }
    }

    data class Pick(val video: Item, val audio: Item?, val files: List<Item>)

    data class Choice(
        val video: Item,
        val audio: Item?,
        val height: Int,
        val bytes: Long,
        val codec: String,
        val mute: Boolean
    ) {
        fun label(): String = buildString {
            append(if (height > 0) "${height}p" else "Original")
            if (bytes > 0L) append(" \u2022 ").append(DownloadCoordinator.formatSize(bytes))
            if (codec.isNotEmpty()) append(" \u2022 ").append(codec)
            if (mute) append(" \u2022 muted")
        }
    }

    fun isMediaUrl(url: String?): Boolean {
        if (url == null || !url.contains(".mp4", ignoreCase = true)) return false
        val host = YueNative.nativeExtractHost(url).lowercase(Locale.ROOT)
        return host.endsWith(".fbcdn.net") || host.endsWith(".cdninstagram.com") || host == "fbcdn.net" || host == "cdninstagram.com"
    }

    fun isPage(url: String?): Boolean {
        val host = YueNative.nativeExtractHost(url.orEmpty()).lowercase(Locale.ROOT)
        val domains = arrayOf("facebook.com", "instagram.com", "threads.net", "threads.com", "fb.watch")
        return domains.any { host == it || host.endsWith(".$it") }
    }

    fun stripByteRange(url: String): String {
        val q = url.indexOf('?')
        if (q < 0) return url
        val base = url.substring(0, q)
        val kept = url.substring(q + 1).split('&').filter { p ->
            val k = p.substringBefore('=').lowercase(Locale.ROOT)
            k != "bytestart" && k != "byteend"
        }
        return if (kept.isEmpty()) base else "$base?${kept.joinToString("&")}"
    }

    fun decodeBase64(s: String): ByteArray {
        val out = ByteArrayOutputStream()
        var bits = 0
        var n = 0
        for (ch in s) {
            val v = B64.indexOf(ch)
            if (v < 0) throw IllegalArgumentException("not base64")
            bits = (bits shl 6) or v
            n += 6
            if (n >= 8) {
                n -= 8
                out.write((bits shr n) and 0xFF)
            }
        }
        return out.toByteArray()
    }

    fun read(raw: String?): Item? {
        if (!isMediaUrl(raw)) return null
        val url = stripByteRange(raw!!)
        val at = url.indexOf("efg=")
        if (at < 0) return null
        val end = url.indexOf('&', at).let { if (it < 0) url.length else it }
        val encoded = url.substring(at + 4, end)
            .replace("%3D", "", ignoreCase = true)
            .replace("%2B", "+", ignoreCase = true)
            .replace("%2F", "/", ignoreCase = true)
            .replace('-', '+')
            .replace('_', '/')
            .replace("=", "")
        val item = Item(url)
        try {
            val json = String(decodeBase64(encoded), StandardCharsets.UTF_8)
            item.tag = jsonField(json, "vencode_tag").lowercase(Locale.ROOT)
            item.asset = jsonField(json, "xpv_asset_id")
            item.videoId = jsonField(json, "video_id")
            item.seconds = jsonField(json, "duration_s").toLongOrNull() ?: -1L
            item.bitrate = jsonField(json, "bitrate").toLongOrNull() ?: 0L
        } catch (_: RuntimeException) {
            return null
        }
        if (item.asset.isEmpty()) item.asset = item.videoId
        return item.takeIf { it.tag.isNotEmpty() }
    }

    private fun jsonField(json: String, name: String): String {
        val m = Pattern.compile("\"$name\"\\s*:\\s*(?:\"([^\"]*)\"|(\\d+))").matcher(json)
        return if (!m.find()) "" else m.group(1) ?: m.group(2).orEmpty()
    }

    private fun fits(it: Item, seconds: Double): Boolean =
        it.seconds >= 0L && kotlin.math.abs(it.seconds - kotlin.math.floor(seconds)) <= 1.5

    fun pick(
        src: String,
        seconds: Double,
        ids: List<String>,
        pageUrls: List<String>,
        seen: List<String>
    ): Pick? {
        val all = ArrayList<Item>()
        for (u in seen) read(u)?.let(all::add)
        for (u in pageUrls) read(u)?.let(all::add)
        val own = read(src)
        var asset = own?.asset.orEmpty()
        if (own != null) all.add(own)
        if (asset.isEmpty()) {
            for (it in all) {
                if (it.videoId.isNotEmpty() && it.videoId in ids) {
                    if (seconds <= 0.0 || fits(it, seconds)) {
                        asset = it.asset
                        break
                    }
                }
            }
        }
        if (asset.isEmpty() && seconds > 0.0) {
            for (it in all) {
                if (it.asset.isNotEmpty() && fits(it, seconds)) {
                    if (asset.isNotEmpty() && asset != it.asset) return null
                    asset = it.asset
                }
            }
        }
        return if (asset.isEmpty()) null else buildPickForAsset(asset, all)
    }

    private fun buildPickForAsset(asset: String, all: List<Item>): Pick? {
        var whole: Item? = null
        var pic: Item? = null
        var snd: Item? = null
        val files = ArrayList<Item>()
        val paths = HashSet<String>()
        for (it in all) {
            if (it.asset != asset) continue
            val path = it.url.substringBefore(".mp4")
            if (paths.add(path)) files += it
            when {
                it.isAudio() -> if (snd == null || it.bitrate > snd.bitrate) snd = it
                it.isWhole() -> if (whole == null || it.height() > whole.height()) whole = it
                else -> if (pic == null || it.codecRank() > pic.codecRank() ||
                    (it.codecRank() == pic.codecRank() && it.bitrate > pic.bitrate)
                ) pic = it
            }
        }
        return when {
            whole != null -> Pick(whole, null, files)
            pic != null -> Pick(pic, snd, files)
            else -> null
        }
    }

    fun addressesIn(page: String): List<String> {
        val out = ArrayList<String>()
        val m = MP4_IN_PAGE_RX.matcher(page)
        while (m.find()) {
            val u = m.group().split(Regex("(?i)\\\\+u003c"))[0]
                .replace(Regex("\\\\+u0026"), "&")
                .replace(Regex("\\\\+u0025"), "%")
                .replace("&amp;", "&")
                .replace("\\", "")
            if (isMediaUrl(u)) out += u
        }
        return out
    }

    fun canMergeCodec(codec: String, sdk: Int): Boolean {
        val c = codec.lowercase(Locale.ROOT)
        return when {
            c.startsWith("vp09") || c.startsWith("vp9") -> false
            c.startsWith("av01") || c.startsWith("av1") -> sdk >= 34
            else -> true
        }
    }

    fun choices(
        pick: Pick,
        videoId: String,
        pageUrl: String,
        mobileUa: String,
        incognito: Boolean
    ): List<Choice> {
        var cur = pick
        val host = YueNative.nativeExtractHost(pageUrl).lowercase(Locale.ROOT)
        if (videoId.isNotEmpty() && (host == "facebook.com" || host.endsWith(".facebook.com"))) {
            val desktopReel = "https://www.facebook.com/reel/$videoId"
            val maxTurns = if (incognito) 1 else 2
            var turn = 0
            while (turn < maxTurns && cur.files.count { !it.isAudio() } < 3) {
                runCatching {
                    val ck = if (turn == 0) null else YueMediaProbe.cookieFor(desktopReel)
                    val html = fetchDesktopPage(desktopReel, UserAgentManager.desktopUserAgentFromMobile(mobileUa), ck)
                    val extra = addressesIn(html).mapNotNull { read(it) }
                    buildPickForAsset(cur.video.asset, cur.files + extra)?.let { cur = it }
                }
                turn++
            }
        }
        val infos = YueMediaProbe.look(cur.files.map { it.url }, { pageUrl }, mobileUa, incognito)
        return arrange(cur, infos, Build.VERSION.SDK_INT)
    }

    fun arrange(pick: Pick, infos: List<YueMediaProbe.Info>, sdk: Int): List<Choice> {
        val known = infos.associateBy { it.url }
        val sound = pick.files.filter { it.isAudio() && known[it.url]?.dead != true }.maxByOrNull { it.bitrate }
        val soundBytes = sound?.let { known[it.url]?.bytes?.coerceAtLeast(0L) } ?: 0L
        val all = ArrayList<Choice>()
        var commonMaxH = 0
        for (it in pick.files) {
            val info = known[it.url]
            if (it.isAudio() || info?.dead == true) continue
            val codec = info?.codec?.takeIf { c -> c.isNotEmpty() }
                ?: when (it.codecRank()) { 0 -> "av01"; 1 -> "vp09"; else -> "" }
            val rare = codec == "av01" || codec == "vp09"
            val ownAudio = if (it.isWhole()) null else sound
            if (ownAudio != null && !canMergeCodec(codec, sdk)) continue
            val h = if ((info?.height ?: 0) > 0) info!!.height else it.height()
            val bytes = if (info == null || info.bytes <= 0L) -1L else info.bytes + (if (ownAudio == null) 0L else soundBytes)
            val labelCodec = when (codec) { "av01" -> "AV1"; "vp09" -> "VP9"; else -> "" }
            all += Choice(it, ownAudio, h, bytes, labelCodec, ownAudio == null && !it.isWhole())
            if (!rare && h > commonMaxH) commonMaxH = h
        }
        val sorted = all.sortedWith(
            compareByDescending<Choice> { it.height }
                .thenBy { it.codec.isNotEmpty() }
                .thenByDescending { it.video.isWhole() }
                .thenByDescending { it.bytes }
        )
        val out = ArrayList<Choice>()
        for (c in sorted) {
            val better = c.codec.isEmpty() || c.height > commonMaxH
            if (better && (out.isEmpty() || out.last().height != c.height)) out += c
        }
        if (out.isEmpty()) out += Choice(pick.video, pick.audio, pick.video.height(), -1L, "", false)
        return out
    }

    @Throws(IOException::class)
    private fun fetchDesktopPage(url: String, ua: String, cookie: String?): String {
        val conn = (YueNetBypass.open(URL(url)) as HttpURLConnection)
        try {
            conn.connectTimeout = 6_000
            conn.readTimeout = 6_000
            conn.setRequestProperty("User-Agent", ua)
            conn.setRequestProperty("Accept", "text/html")
            conn.setRequestProperty("Sec-Fetch-Mode", "navigate")
            conn.setRequestProperty("Sec-Fetch-Dest", "document")
            conn.setRequestProperty("Sec-Fetch-Site", "none")
            if (!cookie.isNullOrEmpty()) conn.setRequestProperty("Cookie", cookie)
            if (conn.responseCode != 200) throw YueNetRetry.HttpError(conn.responseCode)
            val until = System.nanoTime() + 8_000_000_000L
            val out = ByteArrayOutputStream(256 * 1024)
            conn.inputStream.use { inp ->
                val buf = ByteArray(32 * 1024)
                while (out.size() < 4 * 1024 * 1024 && System.nanoTime() < until) {
                    val r = inp.read(buf)
                    if (r <= 0) break
                    out.write(buf, 0, r)
                }
            }
            return out.toString("UTF-8")
        } finally {
            conn.disconnect()
        }
    }

    private val HEIGHT_RX = Pattern.compile("\\.(\\d{3,4})\\.|_(\\d{3,4})p")
    private val MP4_IN_PAGE_RX = Pattern.compile("https:(?:\\\\*/){2}[^\"'<>\\s]*?\\.mp4[^\"'<>\\s]*")
}
