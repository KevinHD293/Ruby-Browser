package vn.tp.yue.media

import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import org.json.JSONArray
import org.json.JSONObject
import vn.tp.yue.downloads.DownloadCoordinator
import java.net.URI
import java.util.Locale

/**
 * Dedicated Facebook / Reels / Watch media extractor (0 KB Rust bloat).
 * - Scans Relay/Comet SSR `<script>` blocks (up to 1.6 MB) and buffered `/api/graphql/` payloads.
 * - Extracts both progressive HD/SD URLs and paired DASH (`dash_manifest` / `dash_manifest_xml_string`)
 *   video+audio streams so 1080p/720p downloads keep full audio via `recordDash`.
 * - Prioritizes the active video/reel ID from the URL over background feed previews.
 * - Provides a strict `fbcdn.net`-only `stripFbByteRange()` fallback helper for chunked 206 URLs.
 */
object FacebookExtractor {

    data class FbVideo(
        val url: String,
        val width: Int = 0,
        val height: Int = 0,
        val bandwidth: Long = 0L,
        val codecs: String = "",
        val label: String = ""
    )

    data class DashPair(
        val videos: List<FbVideo>,
        val audioUrl: String
    )

    data class FbMediaCandidate(
        val url: String,
        val audioUrl: String = "",
        val width: Int = 0,
        val height: Int = 0,
        val durationSec: Double = 0.0,
        val title: String = "",
        val thumbUrl: String = "",
        val qualityTag: String = "",
        val priority: Int = 85,
        val matchesActiveVideo: Boolean = false
    )

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    private val REEL_PATH_RX = Regex("/reels?/(\\d{6,25})")
    private val VIDEOS_PATH_RX = Regex("/videos/(?:[^/]+/)?(\\d{6,25})")
    private val WATCH_PATH_RX = Regex("/watch/(\\d{6,25})")
    private val NON_VIDEO_EXT_RX = Regex("\\.(jpg|jpeg|png|webp|gif|avif|svg|js|css|woff2?|ico)$", RegexOption.IGNORE_CASE)

    private val PROGRESSIVE_KEY_SPECS: List<Pair<Regex, Pair<String, Int>>> = listOf(
        Regex("\"playable_url_quality_hd\"\\s*:\\s*\"(https?:[^\"]+)\"") to ("HD" to 92),
        Regex("\"browser_native_hd_url\"\\s*:\\s*\"(https?:[^\"]+)\"") to ("HD" to 92),
        Regex("\"hd_src_no_ratelimit\"\\s*:\\s*\"(https?:[^\"]+)\"") to ("HD" to 91),
        Regex("\"hd_src\"\\s*:\\s*\"(https?:[^\"]+)\"") to ("HD" to 90),
        Regex("\"progressive_url\"\\s*:\\s*\"(https?:[^\"]+)\"") to ("MP4" to 89),
        Regex("\"playable_url\"\\s*:\\s*\"(https?:[^\"]+)\"") to ("SD" to 86),
        Regex("\"browser_native_sd_url\"\\s*:\\s*\"(https?:[^\"]+)\"") to ("SD" to 85),
        Regex("\"sd_src_no_ratelimit\"\\s*:\\s*\"(https?:[^\"]+)\"") to ("SD" to 85),
        Regex("\"sd_src\"\\s*:\\s*\"(https?:[^\"]+)\"") to ("SD" to 84)
    )

    private val DASH_MANIFEST_RX = Regex("\"(?:dash_manifest|dash_manifest_xml_string)\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])+)\"")
    private val ADAPTATION_RX = Regex("<AdaptationSet\\b([^>]*)>([\\s\\S]*?)</AdaptationSet>", RegexOption.IGNORE_CASE)
    private val REPRESENTATION_RX = Regex("<Representation\\b([^>]*)>([\\s\\S]*?)</Representation>", RegexOption.IGNORE_CASE)
    private val BASE_URL_RX = Regex("<BaseURL[^>]*>([\\s\\S]*?)</BaseURL>", RegexOption.IGNORE_CASE)
    private val DURATION_MS_RX = Regex("\"playable_duration_in_ms\"\\s*:\\s*(\\d+)")
    private val DURATION_SEC_RX = Regex("\"length_in_second\"\\s*:\\s*(\\d+(?:\\.\\d+)?)")
    private val ATTR_RX = Regex("([A-Za-z0-9:_-]+)\\s*=\\s*\"([^\"]*)\"")
    private val MPD_DURATION_RX = Regex("mediaPresentationDuration\\s*=\\s*\"PT(?:(\\d+)H)?(?:(\\d+)M)?(?:(\\d+(?:\\.\\d+)?)S)?\"", RegexOption.IGNORE_CASE)

    fun isFacebookHost(url: String): Boolean {
        val host = runCatching { URI(url).host?.lowercase(Locale.ROOT).orEmpty() }.getOrDefault("")
        return host == "facebook.com" || host.endsWith(".facebook.com") ||
            host == "fb.watch" || host.endsWith(".fb.watch") ||
            host == "fb.com" || host.endsWith(".fb.com")
    }

    fun extractVideoId(pageUrl: String): String? {
        if (!isFacebookHost(pageUrl)) return null
        val uri = runCatching { URI(pageUrl) }.getOrNull() ?: return null
        val query = uri.rawQuery.orEmpty()
        if (query.isNotEmpty()) {
            for (pair in query.split('&')) {
                val eq = pair.indexOf('=')
                if (eq > 0 && pair.substring(0, eq) == "v") {
                    val v = pair.substring(eq + 1)
                    if (v.length in 6..25 && v.all { it.isDigit() }) return v
                }
            }
        }
        val path = uri.rawPath.orEmpty()
        return REEL_PATH_RX.find(path)?.groupValues?.getOrNull(1)
            ?: VIDEOS_PATH_RX.find(path)?.groupValues?.getOrNull(1)
            ?: WATCH_PATH_RX.find(path)?.groupValues?.getOrNull(1)
    }

    /**
     * Strips `bytestart` and `byteend` query parameters strictly on `fbcdn.net` video/audio URLs.
     * Returns `null` for non-`fbcdn.net` hosts, images/static assets, or already-clean URLs.
     */
    fun stripFbByteRange(url: String): String? {
        val trimmed = url.trim()
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return null
        if (scheme != "http" && scheme != "https") return null
        val host = uri.host?.lowercase(Locale.ROOT) ?: return null
        if (host != "fbcdn.net" && !host.endsWith(".fbcdn.net")) return null
        val path = uri.rawPath.orEmpty()
        if (NON_VIDEO_EXT_RX.containsMatchIn(path)) return null
        val rawQuery = uri.rawQuery ?: return null
        var removed = false
        val kept = rawQuery.split('&').filter { part ->
            val key = part.substringBefore('=').lowercase(Locale.ROOT)
            if (key == "bytestart" || key == "byteend") {
                removed = true
                false
            } else {
                part.isNotEmpty()
            }
        }
        if (!removed) return null
        val base = trimmed.substringBefore('?')
        val frag = uri.rawFragment?.let { "#$it" }.orEmpty()
        return if (kept.isEmpty()) "$base$frag" else "$base?${kept.joinToString("&")}$frag"
    }

    fun unescapeFbString(raw: String): String {
        if (raw.isEmpty()) return ""
        val decoded = runCatching {
            JSONObject("{\"v\":\"$raw\"}").getString("v")
        }.getOrElse {
            raw
                .replace("\\\\/", "/")
                .replace("\\/", "/")
                .replace(Regex("\\\\u002f", RegexOption.IGNORE_CASE), "/")
                .replace(Regex("\\\\u0026", RegexOption.IGNORE_CASE), "&")
                .replace(Regex("\\\\u0025", RegexOption.IGNORE_CASE), "%")
                .replace(Regex("\\\\u003c", RegexOption.IGNORE_CASE), "<")
                .replace(Regex("\\\\u003e", RegexOption.IGNORE_CASE), ">")
                .replace(Regex("\\\\u003d", RegexOption.IGNORE_CASE), "=")
                .replace("\\\"", "\"")
                .replace("\\n", "\n")
                .replace("\\r", "\r")
                .replace("\\t", "\t")
        }
        return decoded
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .trim()
    }

    fun parseDashManifest(xmlRaw: String): DashPair? {
        val xml = if (xmlRaw.contains("\\u003", ignoreCase = true) || xmlRaw.contains("\\/")) {
            unescapeFbString(xmlRaw)
        } else {
            xmlRaw.replace("&amp;", "&")
        }
        if (!xml.contains("<AdaptationSet", ignoreCase = true) && !xml.contains("<Representation", ignoreCase = true)) {
            return null
        }

        val videos = ArrayList<FbVideo>()
        var bestAudioUrl = ""
        var bestAudioScore = -1L

        fun consumeRep(isAudioSet: Boolean, isVideoSet: Boolean, attrsStr: String, body: String) {
            val attrs = parseAttrs(attrsStr)
            val baseRaw = BASE_URL_RX.find(body)?.groupValues?.getOrNull(1)?.trim() ?: return
            val url = baseRaw.replace("&amp;", "&").replace("\\/", "/").trim()
            if (!url.startsWith("https://") && !url.startsWith("http://")) return
            val mime = attrs["mimetype"].orEmpty().lowercase(Locale.ROOT)
            val codecs = attrs["codecs"].orEmpty().lowercase(Locale.ROOT)
            val bw = attrs["bandwidth"]?.toLongOrNull() ?: 0L
            val isAudio = isAudioSet || mime.startsWith("audio/") || codecs.startsWith("mp4a") || codecs.startsWith("opus")
            val isVideo = isVideoSet || mime.startsWith("video/") || (!isAudio && (attrs["height"]?.toIntOrNull() ?: 0) > 0)
            if (isAudio) {
                val codecBonus = if (codecs.startsWith("mp4a") || mime.contains("mp4")) 100_000_000L else 0L
                val score = codecBonus + bw
                if (score > bestAudioScore) {
                    bestAudioScore = score
                    bestAudioUrl = url
                }
            } else if (isVideo) {
                videos.add(
                    FbVideo(
                        url = url,
                        width = attrs["width"]?.toIntOrNull() ?: 0,
                        height = attrs["height"]?.toIntOrNull() ?: 0,
                        bandwidth = bw,
                        codecs = codecs,
                        label = attrs["fbqualitylabel"].orEmpty().ifBlank { attrs["fbqualityclass"].orEmpty() }
                    )
                )
            }
        }

        val sets = ADAPTATION_RX.findAll(xml).toList()
        if (sets.isNotEmpty()) {
            for (s in sets) {
                val sAttrs = parseAttrs(s.groupValues[1])
                val sMime = sAttrs["mimetype"].orEmpty().lowercase(Locale.ROOT)
                val sType = sAttrs["contenttype"].orEmpty().lowercase(Locale.ROOT)
                val isAudioSet = sType == "audio" || sMime.startsWith("audio/")
                val isVideoSet = sType == "video" || sMime.startsWith("video/")
                for (r in REPRESENTATION_RX.findAll(s.groupValues[2])) {
                    consumeRep(isAudioSet, isVideoSet, r.groupValues[1], r.groupValues[2])
                }
            }
        } else {
            for (r in REPRESENTATION_RX.findAll(xml)) {
                consumeRep(isAudioSet = false, isVideoSet = false, attrsStr = r.groupValues[1], body = r.groupValues[2])
            }
        }

        if (videos.isEmpty() || bestAudioUrl.isEmpty()) return null

        // Keep one best video per height, preferring H.264 (`avc`) for universal Android playback.
        val byHeight = LinkedHashMap<Int, FbVideo>()
        for (v in videos) {
            val hKey = if (v.height > 0) v.height else v.width
            val cur = byHeight[hKey]
            val rank = codecRank(v.codecs)
            val curRank = cur?.let { codecRank(it.codecs) } ?: -1
            if (cur == null || rank > curRank || (rank == curRank && v.bandwidth > cur.bandwidth)) {
                byHeight[hKey] = v
            }
        }
        val sorted = byHeight.values.sortedWith(compareByDescending<FbVideo> { it.height }.thenByDescending { it.bandwidth })
        return DashPair(sorted, bestAudioUrl)
    }

    /**
     * Parses raw Facebook HTML/Relay JSON or `/api/graphql/` response text into ranked download candidates.
     * Safe to invoke from JVM unit tests.
     */
    fun parseFbPayloadJson(
        text: String,
        activeVideoId: String? = null,
        pageTitle: String = "",
        pageThumb: String = ""
    ): List<FbMediaCandidate> {
        if (text.length < 30) return emptyList()
        val results = LinkedHashMap<String, FbMediaCandidate>()
        val cleanTitle = pageTitle.trim().take(140)
        val cleanThumb = pageThumb.trim().takeIf { it.startsWith("http") }.orEmpty()

        val videoIdAnchors = if (!activeVideoId.isNullOrBlank()) {
            Regex("\"video_id\"\\s*:\\s*\"(\\d{6,25})\"").findAll(text)
                .map { it.range.first to it.groupValues[1] }.toList()
        } else {
            emptyList()
        }
        val activeRanges = if (!activeVideoId.isNullOrBlank()) {
            Regex("\"(?:video_id|id)\"\\s*:\\s*\"${Regex.escape(activeVideoId)}\"")
                .findAll(text).map { it.range.first }.toList()
        } else {
            emptyList()
        }
        val nearbyObjIdRx = Regex("\"id\"\\s*:\\s*\"(\\d{6,25})\"")
        val nestedOwnerHintRx = Regex("\"(?:owner|actor|author|page|user|feedback)\"\\s*:\\s*\\{[^{}]{0,40}$")

        fun nearActiveId(pos: Int): Boolean {
            if (activeVideoId.isNullOrBlank()) return false
            // Nearest preceding video_id owns this stream if it sits within the video object window.
            val prevVid = videoIdAnchors.lastOrNull { it.first <= pos && pos - it.first <= 16_000 }
            if (prevVid != null && prevVid.second != activeVideoId) return false
            // Direct sibling objects like {"id":"2000000002","hd_src":"..."} override an earlier anchor.
            val lookbackStart = (pos - 180).coerceAtLeast(0)
            val lookback = text.substring(lookbackStart, pos)
            val localId = nearbyObjIdRx.findAll(lookback).lastOrNull()
            if (localId != null) {
                val beforeLocal = lookback.substring(0, localId.range.first)
                if (!nestedOwnerHintRx.containsMatchIn(beforeLocal) && localId.groupValues[1] != activeVideoId) {
                    return false
                }
            }
            return activeRanges.any { anchor -> pos >= anchor - 4_000 && pos <= anchor + 16_000 }
        }

        fun durationNear(pos: Int): Double {
            val start = (pos - 3_500).coerceAtLeast(0)
            val end = (pos + 3_500).coerceAtMost(text.length)
            val slice = text.substring(start, end)
            DURATION_MS_RX.find(slice)?.groupValues?.getOrNull(1)?.toDoubleOrNull()?.let { ms ->
                if (ms in 500.0..360_000_000.0) return ms / 1000.0
            }
            DURATION_SEC_RX.find(slice)?.groupValues?.getOrNull(1)?.toDoubleOrNull()?.let { sec ->
                if (sec in 0.5..360_000.0) return sec
            }
            return 0.0
        }

        fun putCandidate(c: FbMediaCandidate) {
            val prev = results[c.url]
            if (prev == null || c.priority > prev.priority || (c.priority == prev.priority && c.height > prev.height) ||
                (c.matchesActiveVideo && !prev.matchesActiveVideo)
            ) {
                results[c.url] = c.copy(
                    durationSec = if (c.durationSec > 0) c.durationSec else prev?.durationSec ?: 0.0,
                    title = c.title.ifBlank { prev?.title.orEmpty() },
                    thumbUrl = c.thumbUrl.ifBlank { prev?.thumbUrl.orEmpty() },
                    matchesActiveVideo = c.matchesActiveVideo || prev?.matchesActiveVideo == true
                )
            }
        }

        // 1. DASH manifests (separate video + AAC audio -> full HD with sound!)
        for (m in DASH_MANIFEST_RX.findAll(text)) {
            val decodedXml = unescapeFbString(m.groupValues[1])
            val dash = parseDashManifest(decodedXml) ?: continue
            val mpdDur = parseMpdDurationSec(decodedXml).takeIf { it > 0.0 } ?: durationNear(m.range.first)
            val active = nearActiveId(m.range.first)
            for (v in dash.videos) {
                putCandidate(
                    FbMediaCandidate(
                        url = v.url,
                        audioUrl = dash.audioUrl,
                        width = v.width,
                        height = v.height,
                        durationSec = mpdDur,
                        title = cleanTitle,
                        thumbUrl = cleanThumb,
                        qualityTag = if (v.height > 0) "${v.height}p" else v.label.ifBlank { "HD" },
                        priority = 95,
                        matchesActiveVideo = active
                    )
                )
            }
        }

        // 2. Progressive URLs (HD/SD single-file MP4)
        for ((rx, spec) in PROGRESSIVE_KEY_SPECS) {
            val (defaultTag, basePrio) = spec
            for (m in rx.findAll(text)) {
                val url = unescapeFbString(m.groupValues[1])
                if (!url.startsWith("https://") && !url.startsWith("http://")) continue
                if (url.contains("facebook.com/tr", ignoreCase = true)) continue
                val ctxStart = (m.range.first - 200).coerceAtLeast(0)
                val ctxEnd = (m.range.last + 200).coerceAtMost(text.length)
                val near = text.substring(ctxStart, ctxEnd)
                val isHd = defaultTag == "HD" || Regex("\"quality\"\\s*:\\s*\"HD\"", RegexOption.IGNORE_CASE).containsMatchIn(near)
                val tag = if (isHd) "HD" else defaultTag
                val prio = if (defaultTag == "MP4" && isHd) 92 else basePrio
                putCandidate(
                    FbMediaCandidate(
                        url = url,
                        durationSec = durationNear(m.range.first),
                        title = cleanTitle,
                        thumbUrl = cleanThumb,
                        qualityTag = tag,
                        priority = prio,
                        matchesActiveVideo = nearActiveId(m.range.first)
                    )
                )
            }
        }

        val list = results.values.toList()
        val hasActiveMatch = list.any { it.matchesActiveVideo }
        val filtered = if (hasActiveMatch) list.filter { it.matchesActiveVideo } else list
        return filtered.sortedWith(
            compareByDescending<FbMediaCandidate> { it.priority }
                .thenByDescending { it.height }
                .thenByDescending { it.audioUrl.isNotEmpty() }
        ).take(40)
    }

    /** Adaptive multi-pass probe on page load / SPA navigation: stops once video media is captured. */
    fun scheduleProbe(
        tabId: Int,
        webView: WebView?,
        pageUrl: String,
        registry: MediaSnifferRegistry,
        isAlive: () -> Boolean
    ) {
        if (webView == null || !isFacebookHost(pageUrl)) return
        val delays = longArrayOf(300L, 1200L, 2800L)
        for ((idx, delay) in delays.withIndex()) {
            mainHandler.postDelayed({
                if (!isAlive() || webView.url != pageUrl) return@postDelayed
                if (idx > 0 && registry.listForTab(tabId, categoryFilter = 1).any { it.priority >= 84 }) {
                    return@postDelayed
                }
                probeWebView(tabId, webView, pageUrl, registry)
            }, delay)
        }
    }

    fun probeWebView(tabId: Int, webView: WebView?, pageUrl: String, registry: MediaSnifferRegistry) {
        if (webView == null || !isFacebookHost(pageUrl)) return
        val activeId = extractVideoId(pageUrl).orEmpty()
        // Do NOT wrap in YuePageGuard.wrap() — that discards the return value. Check _cf_chl_opt inline.
        val js = """
            (function(){
              try {
                if (window._cf_chl_opt) return "";
                var out = { href: location.href || "", title: document.title || "", thumb: "", chunks: [] };
                var og = document.querySelector('meta[property="og:image"], meta[property="og:image:url"]');
                if (og) out.thumb = og.getAttribute('content') || "";
                var rx = /"(?:playable_url_quality_hd|browser_native_hd_url|hd_src_no_ratelimit|hd_src|progressive_url|playable_url|browser_native_sd_url|sd_src_no_ratelimit|sd_src|dash_manifest|dash_manifest_xml_string)"\s*:\s*"(?:\\.|[^"\\])+"/g;
                var idRx = /"(?:video_id|id)"\s*:\s*"(\d{6,25})"/g;
                var durRx = /"(?:playable_duration_in_ms|length_in_second)"\s*:\s*(\d+(?:\.\d+)?)/g;
                var seen = 0;
                function scanText(txt) {
                  if (!txt || txt.length < 40 || txt.length > 3200000 || seen >= 12) return;
                  if (txt.indexOf('playable_url') < 0 && txt.indexOf('progressive_url') < 0 &&
                      txt.indexOf('browser_native_') < 0 && txt.indexOf('dash_manifest') < 0 &&
                      txt.indexOf('hd_src') < 0 && txt.indexOf('sd_src') < 0) return;
                  var parts = [];
                  rx.lastIndex = 0;
                  var m;
                  while ((m = rx.exec(txt)) !== null && parts.length < 24) {
                    var s = Math.max(0, m.index - 220);
                    var e = Math.min(txt.length, m.index + m[0].length + 220);
                    var ctxSlice = txt.slice(s, e);
                    if (m[0].length < 120000) {
                      var idNear = "";
                      idRx.lastIndex = 0;
                      var winBack = txt.slice(Math.max(0, m.index - 4000), m.index);
                      var im;
                      while ((im = idRx.exec(winBack)) !== null) {
                        if (im[1] === "$activeId") { idNear = im[1]; break; }
                        idNear = im[1]; // keep nearest preceding id only (never grab next video/author id ahead!)
                      }
                      parts.push((idNear ? '"video_id":"' + idNear + '",' : '') + m[0] + ',' + (ctxSlice.match(durRx) || []).slice(0, 1).join(''));
                    }
                  }
                  if (parts.length) {
                    out.chunks.push(parts.join('\n'));
                    seen++;
                  }
                }
                var scripts = document.querySelectorAll('script:not([src])');
                for (var i = 0; i < scripts.length && seen < 12; i++) {
                  scanText(scripts[i].textContent || "");
                }
                if (Array.isArray(window.__yueFbMediaHits)) {
                  for (var j = 0; j < window.__yueFbMediaHits.length && seen < 16; j++) {
                    scanText(String(window.__yueFbMediaHits[j] || ""));
                  }
                }
                return JSON.stringify(out);
              } catch (_) { return ""; }
            })();
        """.trimIndent()
        webView.evaluateJavascript(js) { raw ->
            if (raw.isNullOrBlank() || raw == "null" || raw == "\"\"") return@evaluateJavascript
            runCatching {
                val jsonStr = JSONObject("{\"v\":$raw}").getString("v")
                if (jsonStr.isBlank()) return@runCatching
                val obj = JSONObject(jsonStr)
                val href = obj.optString("href", pageUrl).ifBlank { pageUrl }
                val effectiveId = extractVideoId(href) ?: activeId.ifBlank { null }
                val title = obj.optString("title", "").trim()
                    .replace(Regex("\\s*[|\\-]\\s*Facebook\\s*$", RegexOption.IGNORE_CASE), "")
                    .trim()
                val thumb = obj.optString("thumb", "").trim()
                val chunks = obj.optJSONArray("chunks") ?: JSONArray()
                val combined = buildString {
                    for (i in 0 until chunks.length()) {
                        append(chunks.optString(i))
                        append('\n')
                    }
                }
                if (combined.isBlank()) return@runCatching
                val candidates = parseFbPayloadJson(combined, effectiveId, title, thumb)
                recordCandidates(tabId, pageUrl, candidates, registry)
            }
        }
    }

    private fun recordCandidates(
        tabId: Int,
        pageUrl: String,
        candidates: List<FbMediaCandidate>,
        registry: MediaSnifferRegistry
    ) {
        if (candidates.isEmpty()) return
        for (c in candidates) {
            if (c.audioUrl.isNotEmpty()) {
                registry.recordDash(
                    tabId = tabId,
                    pageUrl = pageUrl,
                    url = c.url,
                    audioUrl = c.audioUrl,
                    title = c.title,
                    width = c.width,
                    height = c.height,
                    durationSec = c.durationSec
                )
            } else {
                val base = DownloadCoordinator.sanitizeFileName(
                    c.title.ifBlank { "facebook_${c.qualityTag.lowercase(Locale.ROOT)}" }.take(90)
                )
                registry.recordExtracted(
                    tabId = tabId,
                    item = MediaSnifferRegistry.MediaItem(
                        url = c.url,
                        category = 1,
                        badge = c.qualityTag.ifBlank { "MP4" },
                        priority = c.priority,
                        filename = "$base.mp4",
                        pageUrl = pageUrl,
                        isHls = false,
                        thumbUrl = c.thumbUrl,
                        title = c.title,
                        width = c.width,
                        height = c.height,
                        durationSec = c.durationSec,
                        contentType = "video/mp4"
                    )
                )
            }
        }
    }

    private fun parseAttrs(attrsStr: String): Map<String, String> {
        val map = HashMap<String, String>()
        for (m in ATTR_RX.findAll(attrsStr)) {
            map[m.groupValues[1].lowercase(Locale.ROOT)] = m.groupValues[2]
        }
        return map
    }

    private fun codecRank(codecs: String): Int = when {
        codecs.startsWith("avc") -> 3
        codecs.startsWith("hev") || codecs.startsWith("hvc") -> 2
        else -> 1
    }

    private fun parseMpdDurationSec(xml: String): Double {
        val m = MPD_DURATION_RX.find(xml) ?: return 0.0
        val h = m.groupValues[1].toDoubleOrNull() ?: 0.0
        val min = m.groupValues[2].toDoubleOrNull() ?: 0.0
        val sec = m.groupValues[3].toDoubleOrNull() ?: 0.0
        return h * 3600.0 + min * 60.0 + sec
    }
}
