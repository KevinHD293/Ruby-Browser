package vn.tp.yue.media

import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * Lightweight YouTube Innertube player extractor (0 external deps, ported from Nhạc Quán):
 * fetches visitorData + tries VISIONOS / ANDROID_VR / IOS direct-URL clients (no cipher / PO Token)
 * so Yue's downloader & DASH muxer can save YouTube videos in 360p–1080p MP4.
 */
object YouTubeExtractor {

    private val exec = Executors.newSingleThreadExecutor()
    private val inFlight = ConcurrentHashMap.newKeySet<String>()

    const val UA_VISIONOS = "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15"
    const val UA_ANDROID_VR = "com.google.android.apps.youtube.vr.oculus/1.60.19 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip"
    const val UA_IOS = "com.google.ios.youtube/21.20.1 (iPhone17,2; U; CPU iOS 18_4_1 like Mac OS X;)"

    private const val SIGNATURE_TIMESTAMP = 20732
    private const val VISITOR_TTL_MS = 12L * 3600L * 1000L

    @Volatile private var cachedVisitorData: String? = null
    @Volatile private var cachedVisitorAtMs: Long = 0L

    private data class ClientTarget(
        val clientName: String,
        val clientVersion: String,
        val ua: String,
        val endpointTemplate: String,
        val origin: String? = null,
        val referer: String? = null,
        val apiFormatV2: Boolean = false,
        val iosDevice: Boolean = false
    )

    const val UA_IOS_PRODUCER = "com.google.ios.youtube.producer/0.01 (iPhone17,2; U; CPU iOS 18_4_1 like Mac OS X;)"
    const val UA_TVHTML5 = "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/Version"

    private val lastErrors = java.util.concurrent.ConcurrentHashMap<Int, String>()
    @Volatile private var cachedSts: Int = SIGNATURE_TIMESTAMP

    fun lastErrorForTab(tabId: Int): String = lastErrors[tabId].orEmpty()

    private val TARGETS = listOf(
        ClientTarget(
            clientName = "VISIONOS",
            clientVersion = "1.02",
            ua = UA_VISIONOS,
            endpointTemplate = "https://www.youtube.com/youtubei/v1/player",
            origin = "https://www.youtube.com",
            referer = "https://www.youtube.com"
        ),
        ClientTarget(
            clientName = "IOS_PRODUCER",
            clientVersion = "0.01",
            ua = UA_IOS_PRODUCER,
            endpointTemplate = "https://youtubei.googleapis.com/youtubei/v1/player?prettyPrint=false",
            apiFormatV2 = true,
            iosDevice = true
        ),
        ClientTarget(
            clientName = "ANDROID_VR",
            clientVersion = "1.60.19",
            ua = UA_ANDROID_VR,
            endpointTemplate = "https://www.youtube.com/youtubei/v1/player?prettyPrint=false"
        ),
        ClientTarget(
            clientName = "IOS",
            clientVersion = "21.20.1",
            ua = UA_IOS,
            endpointTemplate = "https://youtubei.googleapis.com/youtubei/v1/player?prettyPrint=false&t=abcdefghijkl&id={}",
            apiFormatV2 = true,
            iosDevice = true
        ),
        ClientTarget(
            clientName = "TVHTML5",
            clientVersion = "7.20250312.16.00",
            ua = UA_TVHTML5,
            endpointTemplate = "https://www.youtube.com/youtubei/v1/player?prettyPrint=false",
            origin = "https://www.youtube.com",
            referer = "https://www.youtube.com/tv"
        )
    )

    fun resolveDownloadHeaders(url: String, defaultUa: String, defaultReferer: String): Pair<String, String> {
        if (!url.contains(".googlevideo.com/videoplayback", ignoreCase = true)) {
            return defaultUa to defaultReferer
        }
        return when {
            url.contains("c=VISIONOS", ignoreCase = true) ||
                url.contains("c=EgVo2aDSNQ", ignoreCase = true) -> UA_VISIONOS to "https://www.youtube.com/"
            url.contains("c=IOS", ignoreCase = true) -> UA_IOS to ""
            url.contains("c=ANDROID_VR", ignoreCase = true) -> UA_ANDROID_VR to ""
            else -> UA_VISIONOS to "https://www.youtube.com/"
        }
    }

    fun extractVideoId(pageUrl: String): String? {
        val uri = runCatching { Uri.parse(pageUrl) }.getOrNull() ?: return null
        val host = uri.host?.lowercase() ?: return null
        if (host == "youtu.be") {
            return uri.pathSegments.firstOrNull()?.takeIf { it.length in 6..20 }
        }
        if (host != "youtube.com" && !host.endsWith(".youtube.com")) return null
        uri.getQueryParameter("v")?.takeIf { it.length in 6..20 }?.let { return it }
        val segs = uri.pathSegments
        if (segs.size >= 2 && (segs[0] == "shorts" || segs[0] == "live" || segs[0] == "embed")) {
            return segs[1].takeIf { it.length in 6..20 }
        }
        return null
    }

    fun probeAsync(tabId: Int, pageUrl: String, registry: MediaSnifferRegistry, ctx: android.content.Context? = null) {
        val videoId = extractVideoId(pageUrl) ?: return
        val key = "$tabId:$videoId"
        if (!inFlight.add(key)) return
        val appCtx = ctx?.applicationContext
        exec.execute {
            try {
                lastErrors.remove(tabId)
                var visitorData = getOrFetchVisitorData(forceRefresh = false)
                var root: JSONObject? = null
                var playErr = ""
                for (attempt in 0..1) {
                    if (attempt == 1) {
                        visitorData = getOrFetchVisitorData(forceRefresh = true)
                    }
                    for (target in TARGETS) {
                        val candidate = fetchPlayer(videoId, target, visitorData) ?: continue
                        val ps = candidate.optJSONObject("playabilityStatus")
                        val status = ps?.optString("status", "").orEmpty()
                        if (status.isNotEmpty() && status != "OK" && playErr.isEmpty()) {
                            playErr = ps?.optString("reason", status).orEmpty()
                        }
                        if (appCtx != null) {
                            solveCiphersIfNeeded(appCtx, candidate)
                        }
                        val sampleUrl = firstDirectAudioOrVideoUrl(candidate) ?: continue
                        if (probeStreamAccessible(sampleUrl, target)) {
                            root = candidate
                            break
                        }
                    }
                    if (root != null) break
                }
                if (root == null) {
                    if (playErr.isNotEmpty()) lastErrors[tabId] = playErr
                    return@execute
                }

                val sd = root.optJSONObject("streamingData") ?: return@execute
                val vd = root.optJSONObject("videoDetails")
                val title = vd?.optString("title", "").orEmpty()
                val dur = vd?.optString("lengthSeconds", "0")?.toDoubleOrNull() ?: 0.0
                val thumb = vd?.optJSONObject("thumbnail")?.optJSONArray("thumbnails")?.let { arr ->
                    if (arr.length() > 0) arr.optJSONObject(arr.length() - 1)?.optString("url", "").orEmpty() else ""
                }.orEmpty()
                if (title.isNotEmpty() || thumb.isNotEmpty()) {
                    registry.setPageMeta(tabId, thumb, title)
                }

                // 1. Progressive MP4 (video + audio in 1 file)
                val formats = sd.optJSONArray("formats")
                if (formats != null) {
                    for (i in 0 until formats.length()) {
                        val f = formats.optJSONObject(i) ?: continue
                        val url = f.optString("url", "")
                        if (!url.startsWith("http")) continue
                        registry.record(
                            tabId = tabId,
                            pageUrl = pageUrl,
                            url = url,
                            contentType = "video/mp4",
                            thumbUrl = thumb,
                            title = title,
                            width = f.optInt("width", 0),
                            height = f.optInt("height", 0),
                            durationSec = dur,
                            fromExtractor = true
                        )
                    }
                }

                // 2. Adaptive DASH (best M4A audio + best Opus audio + best MP4 video per height up to 8K 4320p)
                val adaptive = sd.optJSONArray("adaptiveFormats") ?: return@execute
                val picked = selectAdaptiveStreams(adaptive, allowAv1 = android.os.Build.VERSION.SDK_INT >= 29)
                val bestAudioUrl = picked.bestM4a?.url.orEmpty()

                picked.bestM4a?.let { a ->
                    registry.recordAudio(
                        tabId = tabId,
                        pageUrl = pageUrl,
                        url = a.url,
                        badge = "M4A",
                        ext = "m4a",
                        contentType = "audio/mp4",
                        title = title,
                        thumbUrl = thumb,
                        durationSec = dur,
                        bitrateKbps = a.bitrateKbps,
                        priority = 93
                    )
                }
                picked.bestOpus?.let { a ->
                    registry.recordAudio(
                        tabId = tabId,
                        pageUrl = pageUrl,
                        url = a.url,
                        badge = "OPUS",
                        ext = "opus",
                        contentType = "audio/opus",
                        title = title,
                        thumbUrl = thumb,
                        durationSec = dur,
                        bitrateKbps = a.bitrateKbps,
                        priority = 92
                    )
                }

                if (bestAudioUrl.isNotEmpty()) {
                    for ((h, vf) in picked.bestVideoByHeight) {
                        val vUrl = vf.optString("url", "")
                        if (vUrl.isEmpty()) continue
                        registry.recordDash(
                            tabId = tabId,
                            pageUrl = pageUrl,
                            url = vUrl,
                            audioUrl = bestAudioUrl,
                            title = title,
                            width = vf.optInt("width", 0),
                            height = h,
                            durationSec = dur
                        )
                    }
                }
            } catch (_: Exception) {
            } finally {
                inFlight.remove(key)
            }
        }
    }

    internal data class AudioStream(val url: String, val bitrateBps: Int, val mime: String) {
        val bitrateKbps: Int get() = (bitrateBps + 500) / 1000
    }

    internal data class AdaptivePick(
        val bestM4a: AudioStream?,
        val bestOpus: AudioStream?,
        val bestVideoByHeight: Map<Int, JSONObject>
    )

    /**
     * Selects best M4A/Opus audio and one MP4 video stream per height (240p..4320p / 8K).
     * Prefers H.264 (`avc1`) up to 1080p for universal playback; accepts `av01` (AV1, API 29+)
     * and `hev1`/`hvc1` (HEVC) so 2K (1440p), 4K (2160p), 5K (2880p), and 8K (4320p) MP4 downloads work!
     */
    internal fun selectAdaptiveStreams(adaptive: JSONArray, allowAv1: Boolean = true): AdaptivePick {
        var bestM4a: AudioStream? = null
        var bestOpus: AudioStream? = null
        val bestVideoByHeight = LinkedHashMap<Int, JSONObject>()
        val bestCodecRank = HashMap<Int, Int>()

        for (i in 0 until adaptive.length()) {
            val f = adaptive.optJSONObject(i) ?: continue
            val url = f.optString("url", "")
            if (!url.startsWith("http")) continue
            val mime = f.optString("mimeType", "").lowercase()
            val br = f.optInt("bitrate", 0)
            if (mime.startsWith("audio/mp4")) {
                if (bestM4a == null || br > bestM4a.bitrateBps) {
                    bestM4a = AudioStream(url, br, "audio/mp4")
                }
            } else if (mime.startsWith("audio/webm") && (mime.contains("opus") || !mime.contains("vorbis"))) {
                if (bestOpus == null || br > bestOpus.bitrateBps) {
                    bestOpus = AudioStream(url, br, "audio/webm")
                }
            } else if (mime.startsWith("video/mp4")) {
                val rank = when {
                    mime.contains("avc1") -> 3
                    mime.contains("hev1") || mime.contains("hvc1") -> 2
                    allowAv1 && mime.contains("av01") -> 1
                    else -> 0
                }
                if (rank == 0) continue
                val h = f.optInt("height", 0)
                if (h in 240..4320) {
                    val prevRank = bestCodecRank[h] ?: 0
                    val prev = bestVideoByHeight[h]
                    if (prev == null || rank > prevRank || (rank == prevRank && br > prev.optInt("bitrate", 0))) {
                        bestVideoByHeight[h] = f
                        bestCodecRank[h] = rank
                    }
                }
            }
        }
        return AdaptivePick(bestM4a, bestOpus, bestVideoByHeight)
    }

    /** Decrypts `signatureCipher` and `n` throttling parameters in one batched `YueYtSolver` call when needed. */
    private fun solveCiphersIfNeeded(ctx: android.content.Context, root: JSONObject) {
        val sd = root.optJSONObject("streamingData") ?: return
        val lists = listOfNotNull(sd.optJSONArray("formats"), sd.optJSONArray("adaptiveFormats"))
        val sigs = LinkedHashSet<String>()
        val ns = LinkedHashSet<String>()
        data class Entry(val obj: JSONObject, val rawUrl: String, val sp: String, val sig: String, val n: String)
        val entries = ArrayList<Entry>()
        for (arr in lists) {
            for (i in 0 until arr.length()) {
                val f = arr.optJSONObject(i) ?: continue
                var u = f.optString("url", "")
                var sp = "signature"
                var s = ""
                if (u.isEmpty()) {
                    val cipher = f.optString("signatureCipher", f.optString("cipher", ""))
                    if (cipher.isEmpty()) continue
                    val parsed = parseQueryMap(cipher)
                    u = parsed["url"].orEmpty()
                    sp = parsed["sp"].orEmpty().ifBlank { "signature" }
                    s = parsed["s"].orEmpty()
                    if (u.isEmpty()) continue
                    if (s.isNotEmpty()) sigs.add(s)
                }
                val nVal = runCatching { Uri.parse(u).getQueryParameter("n").orEmpty() }.getOrDefault("")
                if (nVal.isNotEmpty()) ns.add(nVal)
                if (s.isNotEmpty() || nVal.isNotEmpty()) {
                    entries.add(Entry(f, u, sp, s, nVal))
                }
            }
        }
        if (entries.isEmpty()) return
        val playerId = YueYtSolver.fetchCurrentPlayerId() ?: return
        val playerFile = YueYtSolver.fetchOrCachePlayer(ctx, playerId) ?: return
        val parsedSts = YueYtSolver.stsFrom(runCatching { playerFile.readText() }.getOrNull())
        if (parsedSts > 0) cachedSts = parsedSts
        val solved = YueYtSolver.solve(ctx, playerFile, sigs.toList(), ns.toList()) ?: return
        for (e in entries) {
            var outUrl = e.rawUrl
            if (e.sig.isNotEmpty()) {
                val dec = solved.sigMap[e.sig] ?: continue
                outUrl = appendOrReplaceQuery(outUrl, e.sp, dec)
            }
            if (e.n.isNotEmpty()) {
                solved.nMap[e.n]?.let { fixedN -> outUrl = appendOrReplaceQuery(outUrl, "n", fixedN) }
            }
            e.obj.put("url", outUrl)
        }
    }

    private fun parseQueryMap(qs: String): Map<String, String> {
        val map = HashMap<String, String>()
        for (part in qs.split('&')) {
            val idx = part.indexOf('=')
            if (idx <= 0) continue
            val k = runCatching { java.net.URLDecoder.decode(part.substring(0, idx), "UTF-8") }.getOrDefault("")
            val v = runCatching { java.net.URLDecoder.decode(part.substring(idx + 1), "UTF-8") }.getOrDefault("")
            if (k.isNotEmpty()) map[k] = v
        }
        return map
    }

    private fun appendOrReplaceQuery(url: String, key: String, value: String): String {
        val enc = runCatching { java.net.URLEncoder.encode(value, "UTF-8") }.getOrDefault(value)
        val rx = Regex("([?&])${Regex.escape(key)}=[^&]*")
        return if (rx.containsMatchIn(url)) {
            url.replace(rx, "$1$key=$enc")
        } else {
            val sep = if (url.contains('?')) "&" else "?"
            "$url$sep$key=$enc"
        }
    }

    private fun firstDirectAudioOrVideoUrl(root: JSONObject): String? {
        val sd = root.optJSONObject("streamingData") ?: return null
        val ad = sd.optJSONArray("adaptiveFormats")
        if (ad != null) {
            for (i in 0 until ad.length()) {
                val f = ad.optJSONObject(i) ?: continue
                val u = f.optString("url", "")
                if (u.startsWith("http") && f.optString("mimeType", "").startsWith("audio/", ignoreCase = true)) {
                    return u
                }
            }
        }
        val fmts = sd.optJSONArray("formats")
        if (fmts != null) {
            for (i in 0 until fmts.length()) {
                val u = fmts.optJSONObject(i)?.optString("url", "").orEmpty()
                if (u.startsWith("http")) return u
            }
        }
        return null
    }

    /** Verifies a candidate stream actually returns 200/206 before surfacing it (skips 403-gated clients). */
    private fun probeStreamAccessible(url: String, target: ClientTarget): Boolean {
        var conn: HttpURLConnection? = null
        return try {
            val base = (vn.tp.yue.core.YueNetBypass.open(URL(url)) as HttpURLConnection)
            conn = base.apply {
                requestMethod = "GET"
                connectTimeout = 4_000
                readTimeout = 4_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", target.ua)
                setRequestProperty("Accept", "*/*")
                setRequestProperty("Range", "bytes=0-1")
                target.referer?.let { setRequestProperty("Referer", if (it.endsWith('/')) it else "$it/") }
            }
            val code = conn.responseCode
            val cl = conn.getHeaderField("Content-Range")?.substringAfterLast('/')?.toLongOrNull() ?: conn.contentLengthLong
            (code == HttpURLConnection.HTTP_OK || code == HttpURLConnection.HTTP_PARTIAL) && cl != 0L
        } catch (_: Exception) {
            false
        } finally {
            conn?.disconnect()
        }
    }

    private fun getOrFetchVisitorData(forceRefresh: Boolean = false): String? {
        val now = System.currentTimeMillis()
        val cached = cachedVisitorData
        if (!forceRefresh && !cached.isNullOrEmpty() && (now - cachedVisitorAtMs) < VISITOR_TTL_MS) {
            return cached
        }
        var conn: HttpURLConnection? = null
        return try {
            val payload = JSONObject().put(
                "context",
                JSONObject().put(
                    "client",
                    JSONObject().apply {
                        put("clientName", "VISIONOS")
                        put("clientVersion", "1.02")
                        put("userAgent", UA_VISIONOS)
                        put("hl", "vi")
                        put("gl", "VN")
                    }
                )
            ).toString().toByteArray(Charsets.UTF_8)

            conn = (vn.tp.yue.core.YueNetBypass.open(URL("https://www.youtube.com/youtubei/v1/visitor_id")) as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 8_000
                readTimeout = 10_000
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("User-Agent", UA_VISIONOS)
            }
            conn.outputStream.use { it.write(payload) }
            if (conn.responseCode != 200) return null
            val body = readBody(conn) ?: return null
            val token = JSONObject(body).optJSONObject("responseContext")?.optString("visitorData", "").orEmpty()
            if (token.length >= 20) {
                cachedVisitorData = token
                cachedVisitorAtMs = now
                token
            } else null
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    private fun fetchPlayer(videoId: String, target: ClientTarget, visitorData: String?): JSONObject? {
        var conn: HttpURLConnection? = null
        return try {
            val clientObj = JSONObject().apply {
                put("clientName", target.clientName)
                put("clientVersion", target.clientVersion)
                put("userAgent", target.ua)
                put("hl", "vi")
                put("gl", "VN")
                put("utcOffsetMinutes", 420)
                if (!visitorData.isNullOrEmpty()) put("visitorData", visitorData)
                if (target.iosDevice) {
                    put("deviceMake", "Apple")
                    put("deviceModel", "iPhone17,2")
                    put("osName", "iPhone")
                    put("osVersion", "18.4.1")
                    put("platform", "MOBILE")
                }
            }
            val payload = JSONObject().apply {
                put("videoId", videoId)
                put("contentCheckOk", true)
                put("racyCheckOk", true)
                put("context", JSONObject().put("client", clientObj))
                put(
                    "playbackContext",
                    JSONObject().put(
                        "contentPlaybackContext",
                        JSONObject().put("signatureTimestamp", cachedSts)
                    )
                )
            }.toString().toByteArray(Charsets.UTF_8)

            val endpoint = target.endpointTemplate.replace("{}", videoId)
            conn = (vn.tp.yue.core.YueNetBypass.open(URL(endpoint)) as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 7_000
                readTimeout = 9_000
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("User-Agent", target.ua)
                if (!visitorData.isNullOrEmpty()) setRequestProperty("X-Goog-Visitor-Id", visitorData)
                target.origin?.let { setRequestProperty("Origin", it) }
                target.referer?.let { setRequestProperty("Referer", it) }
                if (target.apiFormatV2) setRequestProperty("X-Goog-Api-Format-Version", "2")
                if (target.clientName == "TVHTML5") {
                    val ck = runCatching { android.webkit.CookieManager.getInstance().getCookie("https://www.youtube.com") }.getOrNull().orEmpty()
                    if (ck.isNotEmpty()) {
                        setRequestProperty("Cookie", ck)
                        sapisidHashHeader(ck, target.origin ?: "https://www.youtube.com")?.let {
                            setRequestProperty("Authorization", it)
                        }
                    }
                }
            }
            conn.outputStream.use { it.write(payload) }
            if (conn.responseCode != 200) return null
            val body = readBody(conn) ?: return null
            val obj = JSONObject(body)
            if (obj.optJSONObject("streamingData") != null) obj else null
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }

    internal fun sapisidHashHeader(cookie: String, origin: String): String? {
        val sapisid = cookie.split(';')
            .map { it.trim() }
            .firstOrNull { it.startsWith("SAPISID=") || it.startsWith("__Secure-3PAPISID=") }
            ?.substringAfter('=')
            ?.takeIf { it.isNotBlank() } ?: return null
        val ts = System.currentTimeMillis() / 1000L
        val digest = java.security.MessageDigest.getInstance("SHA-1")
            .digest("$ts $sapisid $origin".toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        return "SAPISIDHASH ${ts}_$digest"
    }

    private fun readBody(conn: HttpURLConnection): String? {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        conn.inputStream.use { inp ->
            while (true) {
                val n = inp.read(buf)
                if (n <= 0) break
                out.write(buf, 0, n)
                if (out.size() > 2 * 1024 * 1024) return null
            }
        }
        return out.toString("UTF-8")
    }
}
