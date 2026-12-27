package vn.tp.yue.nativecore

import android.util.Log

/**
 * Thin JNI facade into `libyue_core.so` (single Rust native library).
 */
object YueNative {
    private const val TAG = "YueNative"

    @Volatile
    private var loaded = false

    @JvmStatic
    fun ensureLoaded(): Boolean {
        if (loaded) return true
        synchronized(this) {
            if (loaded) return true
            return try {
                System.loadLibrary("yue_core")
                loaded = true
                true
            } catch (t: UnsatisfiedLinkError) {
                Log.e(TAG, "Failed to load libyue_core.so", t)
                false
            }
        }
    }

    init {
        ensureLoaded()
    }

    @JvmStatic external fun nativeCoreVersion(): String
    @JvmStatic external fun nativeClassifyInput(raw: String, searchTemplate: String): String
    @JvmStatic external fun nativeExtractHost(raw: String): String
    @JvmStatic external fun nativeExtractOrigin(raw: String): String
    @JvmStatic external fun nativeExtractRegistrableDomain(raw: String): String
    @JvmStatic external fun nativeIsLoopbackOrPrivate(raw: String): Boolean
    @JvmStatic external fun nativeStripTrackingParams(raw: String): String
    @JvmStatic external fun nativeExtractIntentFallbackUrl(intentUri: String): String
    @JvmStatic external fun nativeSanitizeQrPayload(raw: String): String
    @JvmStatic external fun nativeFormatDisplayHost(raw: String): String
    @JvmStatic external fun nativeDecodeQrLuma(luma: ByteArray, width: Int, height: Int, rowStride: Int): String
    @JvmStatic external fun nativeClassifyMediaResource(
        url: String,
        secFetchDest: String,
        acceptHeader: String,
        contentType: String,
        confirmedHls: Boolean
    ): String

    @JvmStatic external fun nativeAdblockLoadSnapshot(data: ByteArray): Boolean
    @JvmStatic external fun nativeAdblockCompileRules(rulesText: String): Int
    @JvmStatic external fun nativeAdblockCompileCustomRules(rulesText: String): Int
    @JvmStatic external fun nativeAdblockCompileFilterSets(trustedText: String, untrustedText: String): Int
    @JvmStatic external fun nativeAdblockSerializeSnapshot(): ByteArray
    @JvmStatic external fun nativeAdblockCheckRequest(url: String, sourceUrl: String, requestType: String): String
    @JvmStatic external fun nativeAdblockGetCosmeticCss(pageUrl: String): String
    @JvmStatic external fun nativeAdblockGetScriptlets(pageUrl: String): String
    @JvmStatic external fun nativeAdblockGetCosmeticBundle(pageUrl: String): String
    @JvmStatic external fun nativeAdblockCountValidRules(rulesText: String): Int

    @JvmStatic external fun nativeDnsStartTunnel(
        tunFd: Int,
        provider: String,
        customUrl: String,
        vpnService: Any
    ): Boolean
    @JvmStatic external fun nativeDnsStopTunnel()
    @JvmStatic external fun nativeDnsIsTunnelRunning(): Boolean
    @JvmStatic external fun nativeDnsNotifyNetworkChanged()
    @JvmStatic external fun nativeDnsGetStats(): String
    @JvmStatic external fun nativeDnsTestProvider(provider: String, customUrl: String): String
    @JvmStatic external fun nativeDnsSetOptions(fallback: Boolean, log: Boolean)
    @JvmStatic external fun nativeDnsQueryLog(): String
    @JvmStatic external fun nativeDnsClearLog()
    @JvmStatic external fun nativeDnsSetUncloak(on: Boolean)
    @JvmStatic external fun nativeDnsUncloakedCount(): Long

    interface HlsProgressCallback {
        /** After each segment: [segmentsDone] of [segmentsTotal] are in the file, [bytesWritten] long. */
        fun onProgress(percent: Int, bytesWritten: Long, segmentsDone: Int, segmentsTotal: Int)
    }

    /** Port of the local proxy for blocked sites, 0 when it could not start. [hosts]: one per line. */
    @JvmStatic external fun nativeBypassStart(provider: String, customUrl: String, hosts: String): Int
    /** "DNS", "NAME", "OK" or "DOWN"; takes up to a few seconds. */
    @JvmStatic external fun nativeBypassDiagnose(host: String): String

    @JvmStatic external fun nativeHlsDownloadToFd(
        taskId: Long,
        playlistUrl: String,
        refererUrl: String,
        cookie: String,
        userAgent: String,
        outFd: Int,
        /** Segments already in the file and the bytes they took; 0, 0 for a fresh download. */
        resumeSegments: Int,
        resumeBytes: Long,
        progressCallback: HlsProgressCallback?
    ): String
    @JvmStatic external fun nativeHlsInspectMaster(
        playlistUrl: String,
        refererUrl: String,
        cookie: String,
        userAgent: String
    ): String
    @JvmStatic external fun nativeHlsCancel(taskId: Long)

    /** Receives Yue Edge TTS output while [nativeEdgeSynthesize] runs (on the calling thread). */
    interface EdgeTtsCallback {
        /** Mono 16-bit PCM. Return false to stop synthesis. */
        fun onPcm(samples: ShortArray, sampleRate: Int): Boolean
        fun onWord(offsetSamples: Long, durationSamples: Long, text: String)
    }

    /** Blocks while synthesising. Returns "OK" or "ERR\t<code>\t<detail>". */
    @JvmStatic external fun nativeEdgeSynthesize(
        taskId: Long,
        text: String,
        voice: String,
        rate: String,
        pitch: String,
        maxAttempts: Int,
        callback: EdgeTtsCallback
    ): String
    @JvmStatic external fun nativeEdgeCancel(taskId: Long)
    /** "url\nHeader: value\n..." for the Edge voice list. */
    @JvmStatic external fun nativeEdgeVoicesRequest(): String

    data class HlsVariant(
        val label: String,
        val bandwidth: Long,
        val videoUrl: String,
        val audioUrl: String
    )

    fun inspectHlsMaster(
        playlistUrl: String,
        refererUrl: String,
        cookie: String,
        userAgent: String
    ): List<HlsVariant> {
        val raw = nativeHlsInspectMaster(playlistUrl, refererUrl, cookie, userAgent)
        if (raw.isBlank() || raw == "SINGLE") return emptyList()
        return raw.lineSequence()
            .filter { it.isNotBlank() }
            .mapNotNull { line ->
                val p = line.split('\t')
                if (p.size < 3) null
                else HlsVariant(
                    label = p[0],
                    bandwidth = p[1].toLongOrNull() ?: 0L,
                    videoUrl = p[2],
                    audioUrl = p.getOrElse(3) { "" }
                )
            }
            .toList()
    }
    @JvmStatic external fun nativeUserscriptParseMeta(scriptText: String): String
    @JvmStatic external fun nativeUserscriptMatchUrl(
        url: String,
        matchLines: String,
        includeLines: String,
        excludeLines: String
    ): Boolean

    data class SanitizedQr(val isUrl: Boolean, val value: String)

    data class SniffedMediaMeta(
        val category: Int, // 1=VIDEO, 2=AUDIO, 3=IMAGE, 4=OTHER
        val badge: String,
        val priority: Int,
        val filename: String
    )

    data class UserscriptMeta(
        val name: String,
        val version: String,
        val description: String,
        val runAtStart: Boolean,
        val matches: String,
        val includes: String,
        val excludes: String,
        val runAt: String = if (runAtStart) "document-start" else "document-end",
        val namespace: String = "",
        val author: String = "",
        val homepageUrl: String = "",
        val updateUrl: String = "",
        val grants: List<String> = emptyList(),
        val requires: List<String> = emptyList(),
        val resources: List<Pair<String, String>> = emptyList(),
        val connects: List<String> = emptyList(),
        val noframes: Boolean = false,
        val unwrap: Boolean = false,
        val hasHeader: Boolean = false
    )

    fun parseUserscriptMeta(code: String): UserscriptMeta? {
        val raw = nativeUserscriptParseMeta(code)
        if (raw.isEmpty()) return null
        val p = raw.split('\t')
        if (p.size < 7) return null
        val runAt = p.getOrElse(3) { "document-end" }.let { v ->
            when (v) {
                "1" -> "document-start"
                "0", "" -> "document-end"
                else -> v
            }
        }
        val flags = p.getOrElse(15) { "" }.split(',').map { it.trim() }.toSet()
        val resources = p.getOrElse(13) { "" }
            .lines()
            .mapNotNull { line ->
                val idx = line.indexOf(' ')
                if (idx > 0 && idx < line.length - 1) {
                    line.substring(0, idx).trim() to line.substring(idx + 1).trim()
                } else null
            }
        return UserscriptMeta(
            name = p[0].ifBlank { "Script" },
            version = p[1].ifBlank { "1.0" },
            description = p[2],
            runAtStart = runAt == "document-start",
            matches = p[4],
            includes = p[5],
            excludes = p[6],
            runAt = runAt,
            namespace = p.getOrElse(7) { "" },
            author = p.getOrElse(8) { "" },
            homepageUrl = p.getOrElse(9) { "" },
            updateUrl = p.getOrElse(10) { "" },
            grants = p.getOrElse(11) { "" }.lines().map { it.trim() }.filter { it.isNotEmpty() },
            requires = p.getOrElse(12) { "" }.lines().map { it.trim() }.filter { it.isNotEmpty() },
            resources = resources,
            connects = p.getOrElse(14) { "" }.lines().map { it.trim() }.filter { it.isNotEmpty() },
            noframes = "noframes" in flags,
            unwrap = "unwrap" in flags,
            hasHeader = p.getOrElse(16) { "0" } == "1"
        )
    }

    fun parseQrPayload(raw: String): SanitizedQr {
        val res = nativeSanitizeQrPayload(raw)
        val nl = res.indexOf('\n')
        if (nl < 0) return SanitizedQr(false, raw.trim())
        return SanitizedQr(res.substring(0, nl) == "URL", res.substring(nl + 1))
    }

    fun classifyMedia(
        url: String,
        secFetchDest: String = "",
        acceptHeader: String = "",
        contentType: String = "",
        confirmedHls: Boolean = false
    ): SniffedMediaMeta? {
        val tsv = nativeClassifyMediaResource(url, secFetchDest, acceptHeader, contentType, confirmedHls)
        if (tsv.isEmpty()) return null
        val p = tsv.split('\t')
        if (p.size < 4) return null
        return SniffedMediaMeta(
            category = p[0].toIntOrNull() ?: return null,
            badge = p[1],
            priority = p[2].toIntOrNull() ?: 1,
            filename = p[3]
        )
    }

    @JvmStatic external fun nativeAiSealSecret(plain: String, installSalt: String): String
    @JvmStatic external fun nativeAiUnsealSecret(sealed: String, installSalt: String): String
    @JvmStatic external fun nativeEncryptBackup(plain: ByteArray, password: String): ByteArray
    @JvmStatic external fun nativeDecryptBackup(blob: ByteArray, password: String): ByteArray
    @JvmStatic external fun nativeAiParseSseDelta(provider: String, jsonStr: String): String
    @JvmStatic external fun nativeAiCleanForSpeech(raw: String): String
    @JvmStatic external fun nativeAiCompressContext(raw: String, maxChars: Int): String
    @JvmStatic external fun nativeAiMatchesEcosystem(query: String): Boolean
    @JvmStatic external fun nativeAiEvalMath(expr: String): String
    @JvmStatic external fun nativeAiParseSseEvent(provider: String, jsonStr: String): String
    @JvmStatic external fun nativeAiHtmlToCleanText(html: String, maxChars: Int): String
    @JvmStatic external fun nativeAiExtractXmlToolCalls(text: String): String
    @JvmStatic external fun nativeAiRankCandidates(query: String, candidatesJson: String, limit: Int): String
    @JvmStatic external fun nativeLameInit(sampleRate: Int, channels: Int, bitrateKbps: Int): Long
    @JvmStatic external fun nativeLameEncodeInterleaved(handle: Long, pcm: ByteArray, pcmBytes: Int, outMp3: ByteArray): Int
    @JvmStatic external fun nativeLameFlush(handle: Long, outMp3: ByteArray): Int
    @JvmStatic external fun nativeLameClose(handle: Long)
}
