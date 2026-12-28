package vn.tp.yue.userscripts

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.PlaybackParams
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.webkit.WebView
import org.json.JSONArray
import org.json.JSONObject
import vn.tp.yue.ai.AiProvider
import vn.tp.yue.ai.YueAiKeyStore
import vn.tp.yue.ai.YueAiVoiceEngine
import java.io.InterruptedIOException
import java.lang.ref.WeakReference
import java.net.ConnectException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

/**
 * Shared Gemini 3.8 TTS engine for both A Yue and the official Yue Voice userscript.
 * - Reuses A Yue's Gemini API key pool strictly inside Kotlin (raw API keys NEVER enter JS).
 * - Discovers live TTS models from `GET /v1beta/models` (24h cache) and ranks Gemini 3.8 first.
 * - Uses `speechMetadata.style` (keeping `parts[0].text` strictly verbatim).
 * - Parses RIFF/WAVE `fmt ` and `data` chunks properly so trailing metadata bytes (~7.7 KB on
 *   Gemini 3.8 TTS) and the 44-byte WAV header are never fed into `AudioTrack`.
 */
object YueGeminiTts {

    private const val MODELS_URL = "https://generativelanguage.googleapis.com/v1beta/models?pageSize=200"
    private const val MODEL_URL_PREFIX = "https://generativelanguage.googleapis.com/v1beta/models/"
    private const val PREF_NAME = "yue_gemini_tts_models"
    private const val KEY_MODELS_JSON = "models_json"
    private const val KEY_MODELS_TS = "models_ts"
    private const val MODELS_TTL_MS = 24L * 60L * 60L * 1000L
    private const val QUOTA_COOLDOWN_MS = 60_000L
    private const val MAX_TEXT_CHARS = 1800
    private const val MAX_MODELS_PER_CALL = 2
    private const val MAX_CACHE_ENTRIES = 4
    private const val MAX_CACHE_BYTES = 10 * 1024 * 1024

    private data class CachedPcm(val pcm: ByteArray, val sampleRate: Int)

    private val pcmCacheLock = Any()
    private val pcmCache = LinkedHashMap<String, CachedPcm>(MAX_CACHE_ENTRIES, 0.75f, true)
    private var pcmCacheBytes = 0
    private val modelCooldownUntil = java.util.concurrent.ConcurrentHashMap<String, Long>()

    private val DEFAULT_QUALITY_MODELS = listOf(
        "gemini-3.8-flash-tts",
        "gemini-3.8-flash-lite-tts",
        "gemini-3.1-flash-tts-preview"
    )
    private val DEFAULT_FAST_MODELS = listOf(
        "gemini-3.8-flash-lite-tts",
        "gemini-3.8-flash-tts",
        "gemini-3.1-flash-tts-preview"
    )
    private val GEMINI_VER_RE = Regex("gemini-(\\d+)(?:\\.(\\d+))?")
    private val MODEL_ID_RE = Regex("^[a-z0-9._-]+$")

    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val seq = AtomicInteger(0)
    private val modelCacheLock = Any()

    @Volatile private var activeToken: Int = 0
    @Volatile private var activeTabId: Int = -1
    @Volatile private var activeThread: Thread? = null
    @Volatile private var activeHandle: PlaybackHandle? = null

    class PlaybackHandle {
        @Volatile var cancelled: Boolean = false
        @Volatile var track: AudioTrack? = null

        fun cancel() {
            cancelled = true
            val tr = track
            track = null
            if (tr != null) {
                runCatching {
                    if (tr.state == AudioTrack.STATE_INITIALIZED && tr.playState == AudioTrack.PLAYSTATE_PLAYING) {
                        tr.stop()
                    }
                }
                runCatching { tr.release() }
            }
        }
    }

    fun isAvailable(ctx: Context): Boolean =
        YueAiKeyStore.getKeyPool(ctx, AiProvider.GEMINI).isNotEmpty()

    /** Public non-secret status object returned to `GM_tts.getAiStatus()`. */
    fun statusJson(ctx: Context): JSONObject {
        val available = isAvailable(ctx)
        val styleId = YueAiKeyStore.getVoiceStyle(ctx)
        val hasCustom = YueAiKeyStore.getVoiceCustomStyle(ctx).isNotBlank()
        val activeModel = readCachedModels(ctx).let { rankLiveTtsModels(it, preferQuality = true) }
            .firstOrNull() ?: DEFAULT_QUALITY_MODELS.first()
        return JSONObject()
            .put("available", available)
            .put("voice", YueAiKeyStore.getGeminiVoiceName(ctx))
            .put("style", if (hasCustom) "custom" else styleId)
            .put("model", activeModel)
    }

    fun emptyStatusJson(): JSONObject = JSONObject()
        .put("available", false)
        .put("voice", "")
        .put("style", "")
        .put("model", "")

    fun fetchStatusAsync(ctx: Context, wv: WebView?, reqId: String, authorized: Boolean) {
        val ref = WeakReference(wv)
        val payload = (if (authorized) statusJson(ctx.applicationContext) else emptyStatusJson()).toString()
        val qId = JSONObject.quote(reqId)
        main.post {
            ref.get()?.evaluateJavascript(
                "if(window.__yueGmRuntime && window.__yueGmRuntime.onTtsEngines)window.__yueGmRuntime.onTtsEngines($qId,$payload);",
                null
            )
        }
    }

    fun stop(tabId: Int = -1) {
        if (tabId >= 0 && activeTabId != tabId) return
        activeToken = -1
        activeTabId = -1
        activeHandle?.cancel()
        activeHandle = null
        activeThread?.interrupt()
        activeThread = null
    }

    fun speak(
        ctx: Context,
        tabId: Int,
        wv: WebView?,
        text: String,
        rate: Float,
        voiceOverride: String,
        uid: String
    ) {
        val appCtx = ctx.applicationContext
        val ref = WeakReference(wv)
        val clean = text.trim().take(MAX_TEXT_CHARS)
        if (clean.isEmpty()) {
            dispatch(ref, uid, "done", "")
            return
        }
        val keys = YueAiKeyStore.getKeyPool(appCtx, AiProvider.GEMINI)
        if (keys.isEmpty()) {
            dispatch(ref, uid, "error", "NO_KEY")
            return
        }
        stop(-1)
        val token = seq.incrementAndGet()
        activeToken = token
        activeTabId = tabId
        YueTtsController.acquireFocus(appCtx)

        val voiceName = voiceOverride.trim().takeIf { it in YueAiVoiceEngine.GEMINI_VOICES }
            ?: YueAiKeyStore.getGeminiVoiceName(appCtx)
        val customDir = YueAiKeyStore.getVoiceCustomStyle(appCtx)
        val style = YueAiVoiceEngine.VoiceStyle.fromId(YueAiKeyStore.getVoiceStyle(appCtx))
        val director = if (customDir.isNotEmpty()) customDir else style.geminiDirective
        val handle = PlaybackHandle()
        activeHandle = handle

        val t = Thread({
            val (ok, err) = synthesizeAndPlay(
                ctx = appCtx,
                keys = keys,
                text = clean,
                voiceName = voiceName,
                directorPrompt = director,
                rate = rate,
                preferQuality = true,
                maxWaitCapMs = 120_000L,
                handle = handle,
                onStart = {
                    if (activeToken == token) dispatch(ref, uid, "start", "")
                }
            )
            if (activeHandle === handle) activeHandle = null
            if (activeToken == token) {
                activeToken = -1
                activeTabId = -1
                dispatch(ref, uid, if (ok) "done" else "error", if (ok) "" else err)
            }
        }, "yue-voice-gemini").apply { isDaemon = true }
        activeThread = t
        t.start()
    }

    /**
     * Synthesizes [text] via the highest-ranked live Gemini TTS model and plays the stripped
     * PCM stream on `AudioTrack`. Blocks until playback finishes, fails, or [handle] is cancelled.
     */
    fun synthesizeAndPlay(
        ctx: Context,
        keys: List<String>,
        text: String,
        voiceName: String,
        directorPrompt: String,
        rate: Float,
        preferQuality: Boolean,
        maxWaitCapMs: Long,
        handle: PlaybackHandle,
        onStart: () -> Unit = {}
    ): Pair<Boolean, String> {
        if (keys.isEmpty()) return false to "NO_KEY"
        val cleanText = text.trim().take(MAX_TEXT_CHARS)
        val cacheKey = "$voiceName|${directorPrompt.trim()}|$cleanText"
        val safeRate = rate.coerceIn(0.75f, 1.40f)
        getCachedPcm(cacheKey)?.let { cached ->
            return playPcmStream(cached.pcm, cached.sampleRate, safeRate, maxWaitCapMs, handle, onStart)
        }

        val rankedModels = resolveCandidateModels(ctx, keys, preferQuality, handle)
        val models = selectRunnableModels(rankedModels, System.currentTimeMillis())
        if (models.isEmpty()) return false to "QUOTA"
        if (handle.cancelled || Thread.currentThread().isInterrupted) return false to "CANCELLED"
        val payloadBytes = YueAiVoiceEngine.buildGeminiTtsPayload(cleanText, voiceName, directorPrompt)
            .toString()
            .toByteArray(Charsets.UTF_8)
        var lastErr = "NET"
        var sawModel404 = false

        for (modelId in models) {
            if (handle.cancelled || Thread.currentThread().isInterrupted) return false to "CANCELLED"
            val endpoint = "$MODEL_URL_PREFIX$modelId:generateContent"
            var moveNextModel = false
            var sawQuotaAllKeys = true

            for (key in keys) {
                if (handle.cancelled || Thread.currentThread().isInterrupted) return false to "CANCELLED"
                var conn: HttpURLConnection? = null
                try {
                    conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                        requestMethod = "POST"
                        doOutput = true
                        connectTimeout = 5000
                        readTimeout = 35000
                        setRequestProperty("Content-Type", "application/json")
                        setRequestProperty("x-goog-api-key", key)
                    }
                    conn.outputStream.use { it.write(payloadBytes) }
                    val code = conn.responseCode
                    if (code != HttpURLConnection.HTTP_OK) {
                        lastErr = if (code == 429) "QUOTA" else "HTTP_$code"
                        if (code != 429) sawQuotaAllKeys = false
                        if (code == 404 || code == 400) {
                            if (code == 404) sawModel404 = true
                            moveNextModel = true
                            break
                        }
                        continue
                    }
                    sawQuotaAllKeys = false
                    val respText = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    val root = JSONObject(respText)
                    val parts = root.optJSONArray("candidates")?.optJSONObject(0)
                        ?.optJSONObject("content")?.optJSONArray("parts")
                    if (parts == null) {
                        lastErr = "EMPTY"
                        continue
                    }
                    var audioB64 = ""
                    var mimeType = "audio/L16;codec=pcm;rate=24000"
                    for (i in 0 until parts.length()) {
                        val inline = parts.optJSONObject(i)?.optJSONObject("inlineData") ?: continue
                        val d = inline.optString("data")
                        if (d.isNotBlank()) {
                            audioB64 = d
                            val m = inline.optString("mimeType")
                            if (m.isNotBlank()) mimeType = m
                            break
                        }
                    }
                    if (audioB64.isEmpty()) {
                        lastErr = "EMPTY"
                        continue
                    }
                    val decoded = Base64.decode(audioB64, Base64.DEFAULT)
                    val (pcm, sampleRate) = extractPcmFromAudioBytes(decoded, mimeType)
                    if (pcm.size < 64) {
                        lastErr = "AUDIO"
                        continue
                    }
                    putCachedPcm(cacheKey, pcm, sampleRate)
                    if (sawModel404) invalidateModelCache(ctx)
                    return playPcmStream(pcm, sampleRate, safeRate, maxWaitCapMs, handle, onStart)
                } catch (_: InterruptedException) {
                    return false to "CANCELLED"
                } catch (_: InterruptedIOException) {
                    return false to if (handle.cancelled || Thread.currentThread().isInterrupted) "CANCELLED" else "NET"
                } catch (_: UnknownHostException) {
                    return false to "NET"
                } catch (_: ConnectException) {
                    return false to "NET"
                } catch (_: SocketTimeoutException) {
                    return false to "NET"
                } catch (_: Exception) {
                    sawQuotaAllKeys = false
                    lastErr = "NET"
                } finally {
                    runCatching { conn?.disconnect() }
                }
            }
            if (sawQuotaAllKeys && lastErr == "QUOTA") {
                modelCooldownUntil[modelId] = System.currentTimeMillis() + QUOTA_COOLDOWN_MS
            }
            if (!moveNextModel && lastErr == "NET") break
        }
        if (sawModel404) invalidateModelCache(ctx)
        return false to lastErr
    }

    private fun playPcmStream(
        pcm: ByteArray,
        sampleRate: Int,
        safeRate: Float,
        maxWaitCapMs: Long,
        handle: PlaybackHandle,
        onStart: () -> Unit
    ): Pair<Boolean, String> {
        if (handle.cancelled || Thread.currentThread().isInterrupted) return false to "CANCELLED"
        var track: AudioTrack? = null
        return try {
            val minBuf = AudioTrack.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(4096)
            track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(maxOf(minBuf, 8192))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            if (track.state != AudioTrack.STATE_INITIALIZED) return false to "AUDIO"
            if (safeRate != 1.0f && Build.VERSION.SDK_INT >= 23) {
                runCatching { track.playbackParams = PlaybackParams().setSpeed(safeRate) }
            }
            if (handle.cancelled || Thread.currentThread().isInterrupted) return false to "CANCELLED"
            handle.track = track
            onStart()
            track.play()
            var off = 0
            while (off < pcm.size && !handle.cancelled && !Thread.currentThread().isInterrupted) {
                val len = minOf(4096, pcm.size - off)
                val written = track.write(pcm, off, len)
                if (written <= 0) break
                off += written
            }
            val totalFrames = (pcm.size / 2).toLong()
            val maxWaitMs = System.currentTimeMillis() +
                ((totalFrames * 1000L / sampleRate) + 900L).coerceAtMost(maxWaitCapMs)
            while (!handle.cancelled && !Thread.currentThread().isInterrupted &&
                track.playbackHeadPosition.toLong() < totalFrames - 256 &&
                System.currentTimeMillis() < maxWaitMs
            ) {
                Thread.sleep(30L)
            }
            if (!handle.cancelled && !Thread.currentThread().isInterrupted) true to ""
            else false to "CANCELLED"
        } catch (_: InterruptedException) {
            false to "CANCELLED"
        } catch (_: Exception) {
            false to "AUDIO"
        } finally {
            if (handle.track === track) {
                handle.track = null
                runCatching {
                    if (track != null && track.state == AudioTrack.STATE_INITIALIZED && track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                        track.stop()
                    }
                }
                runCatching { track?.release() }
            } else if (track != null) {
                runCatching { track.release() }
            }
        }
    }

    internal fun selectRunnableModels(
        ranked: List<String>,
        nowMs: Long,
        cooldowns: Map<String, Long> = modelCooldownUntil
    ): List<String> = ranked
        .filter { (cooldowns[it] ?: 0L) <= nowMs }
        .take(MAX_MODELS_PER_CALL)

    private fun getCachedPcm(key: String): CachedPcm? = synchronized(pcmCacheLock) { pcmCache[key] }

    private fun putCachedPcm(key: String, pcm: ByteArray, sampleRate: Int) {
        if (pcm.isEmpty() || pcm.size > MAX_CACHE_BYTES) return
        synchronized(pcmCacheLock) {
            pcmCache.remove(key)?.let { pcmCacheBytes -= it.pcm.size }
            pcmCache[key] = CachedPcm(pcm, sampleRate)
            pcmCacheBytes += pcm.size
            val it = pcmCache.entries.iterator()
            while ((pcmCache.size > MAX_CACHE_ENTRIES || pcmCacheBytes > MAX_CACHE_BYTES) && it.hasNext()) {
                val e = it.next()
                pcmCacheBytes -= e.value.pcm.size
                it.remove()
            }
        }
    }

    /**
     * Strips RIFF/WAVE header (`44B`+) and any trailing metadata chunks (Gemini 3.8 TTS appends
     * ~7.7 KB after `data`) and returns pure 16-bit PCM bytes paired with sample rate.
     * Falls back seamlessly to raw headerless `audio/L16` PCM when no RIFF header is present.
     */
    internal fun extractPcmFromAudioBytes(bytes: ByteArray, mimeType: String): Pair<ByteArray, Int> {
        var sampleRate = YueAiVoiceEngine.parsePcmSampleRate(mimeType)
        val lowerMime = mimeType.lowercase(Locale.ROOT)
        val looksLikeWav = bytes.size >= 12 &&
            bytes[0] == 'R'.code.toByte() &&
            bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() &&
            bytes[3] == 'F'.code.toByte() &&
            bytes[8] == 'W'.code.toByte() &&
            bytes[9] == 'A'.code.toByte() &&
            bytes[10] == 'V'.code.toByte() &&
            bytes[11] == 'E'.code.toByte()

        if (!looksLikeWav) {
            if (lowerMime.contains("wav")) return ByteArray(0) to sampleRate
            val evenLen = bytes.size and -2
            return (if (evenLen == bytes.size) bytes else bytes.copyOf(evenLen)) to sampleRate
        }

        var pos = 12
        var dataStart = -1
        var dataLen = -1
        var foundFmt = false
        while (pos + 8 <= bytes.size) {
            val id = String(bytes, pos, 4, Charsets.US_ASCII)
            val chunkSize = readLeUInt32(bytes, pos + 4)
            val bodyPos = pos + 8
            if (id == "fmt " && chunkSize >= 16L && bodyPos + 16 <= bytes.size) {
                val parsedSr = readLeUInt32(bytes, bodyPos + 4).toInt()
                if (parsedSr in 8000..48000) sampleRate = parsedSr
                foundFmt = true
            } else if (id == "data") {
                val avail = (bytes.size - bodyPos).coerceAtLeast(0).toLong()
                val clamped = if (chunkSize in 0L..avail) chunkSize else avail
                dataStart = bodyPos
                dataLen = (clamped.toInt()) and -2
                if (foundFmt) break
            }
            val nextPos = bodyPos.toLong() + chunkSize + (chunkSize and 1L)
            if (chunkSize < 0L || nextPos <= pos.toLong() || nextPos > bytes.size.toLong()) break
            pos = nextPos.toInt()
        }
        if (dataStart >= 0 && dataLen >= 2 && dataStart + dataLen <= bytes.size) {
            return bytes.copyOfRange(dataStart, dataStart + dataLen) to sampleRate
        }
        return ByteArray(0) to sampleRate
    }

    /**
     * Ranks discovered Gemini TTS models newest-first, prioritizing stable releases over previews.
     * - `preferQuality = true`: `gemini-3.8-flash-tts` -> `gemini-3.8-flash-lite-tts` -> others.
     * - `preferQuality = false`: `gemini-3.8-flash-lite-tts` -> `gemini-3.8-flash-tts` -> others.
     */
    internal fun rankLiveTtsModels(models: List<String>, preferQuality: Boolean): List<String> {
        val cleaned = models.asSequence()
            .map { it.trim().removePrefix("models/").trim().lowercase(Locale.ROOT) }
            .filter { it.isNotEmpty() && it.contains("tts") && MODEL_ID_RE.matches(it) }
            .distinct()
            .toList()

        return cleaned.sortedWith(
            compareByDescending<String> { modelVersion(it).first }
                .thenByDescending { modelVersion(it).second }
                .thenBy { if (it.contains("preview") || it.contains("exp")) 1 else 0 }
                .thenBy {
                    val isLite = it.contains("lite")
                    if (preferQuality) (if (isLite) 1 else 0) else (if (isLite) 0 else 1)
                }
                .thenBy { it }
        )
    }

    private fun modelVersion(id: String): Pair<Int, Int> {
        val m = GEMINI_VER_RE.find(id) ?: return 0 to 0
        return (m.groupValues[1].toIntOrNull() ?: 0) to (m.groupValues.getOrNull(2)?.toIntOrNull() ?: 0)
    }

    private fun readLeUInt32(b: ByteArray, off: Int): Long =
        (b[off].toLong() and 0xFFL) or
            ((b[off + 1].toLong() and 0xFFL) shl 8) or
            ((b[off + 2].toLong() and 0xFFL) shl 16) or
            ((b[off + 3].toLong() and 0xFFL) shl 24)

    private fun resolveCandidateModels(
        ctx: Context,
        keys: List<String>,
        preferQuality: Boolean,
        handle: PlaybackHandle
    ): List<String> {
        val cached = readCachedModels(ctx)
        val fresh = isModelCacheFresh(ctx)
        val discovered = when {
            cached.isNotEmpty() && fresh -> cached
            handle.cancelled || Thread.currentThread().isInterrupted -> cached
            else -> fetchLiveTtsModels(ctx, keys).ifEmpty { cached }
        }
        val ranked = rankLiveTtsModels(discovered, preferQuality)
        return if (ranked.isNotEmpty()) ranked
        else if (preferQuality) DEFAULT_QUALITY_MODELS else DEFAULT_FAST_MODELS
    }

    private fun readCachedModels(ctx: Context): List<String> = synchronized(modelCacheLock) {
        val raw = ctx.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getString(KEY_MODELS_JSON, "[]") ?: "[]"
        runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val s = arr.optString(i).trim()
                    if (s.isNotEmpty()) add(s)
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun isModelCacheFresh(ctx: Context): Boolean {
        val ts = ctx.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .getLong(KEY_MODELS_TS, 0L)
        return ts > 0L && (System.currentTimeMillis() - ts) < MODELS_TTL_MS
    }

    private fun invalidateModelCache(ctx: Context) {
        synchronized(modelCacheLock) {
            ctx.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .edit().putLong(KEY_MODELS_TS, 0L).apply()
        }
    }

    private fun fetchLiveTtsModels(ctx: Context, keys: List<String>): List<String> {
        for (key in keys) {
            var conn: HttpURLConnection? = null
            try {
                conn = (URL(MODELS_URL).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 4000
                    readTimeout = 6000
                    setRequestProperty("x-goog-api-key", key)
                }
                if (conn.responseCode != HttpURLConnection.HTTP_OK) continue
                val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                val modelsArr = JSONObject(body).optJSONArray("models") ?: continue
                val found = ArrayList<String>()
                for (i in 0 until modelsArr.length()) {
                    val m = modelsArr.optJSONObject(i) ?: continue
                    val name = m.optString("name").removePrefix("models/").trim()
                    if (!name.lowercase(Locale.ROOT).contains("tts")) continue
                    val methods = m.optJSONArray("supportedGenerationMethods") ?: continue
                    var supportsGen = false
                    for (j in 0 until methods.length()) {
                        if (methods.optString(j) == "generateContent") {
                            supportsGen = true
                            break
                        }
                    }
                    if (supportsGen) found.add(name)
                }
                val ranked = rankLiveTtsModels(found, preferQuality = true)
                if (ranked.isNotEmpty()) {
                    synchronized(modelCacheLock) {
                        ctx.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                            .edit()
                            .putString(KEY_MODELS_JSON, JSONArray(ranked).toString())
                            .putLong(KEY_MODELS_TS, System.currentTimeMillis())
                            .apply()
                    }
                    return ranked
                }
            } catch (_: Exception) {
                return emptyList()
            } finally {
                runCatching { conn?.disconnect() }
            }
        }
        return emptyList()
    }

    data class TimelineSpan(val charStart: Int, val charEnd: Int, val startMs: Long, val endMs: Long)

    /**
     * Builds zero-extra-request karaoke timings for Gemini PCM audio by aligning text clauses
     * against total duration weighted by character length + natural quiet-frame boundaries.
     */
    fun buildWavTimeline(pcm: ByteArray, sampleRate: Int, text: String): List<TimelineSpan> {
        if (pcm.size < 4 || sampleRate <= 0 || text.isBlank()) return emptyList()
        val totalSamples = pcm.size / 2
        val totalMs = ((totalSamples * 1000L) / sampleRate).coerceAtLeast(1L)
        val clauses = ArrayList<IntRange>()
        var start = 0
        for (i in text.indices) {
            val c = text[i]
            if (c == '.' || c == '!' || c == '?' || c == '\u2026' || c == ';' || c == '\n') {
                val end = i + 1
                if (text.substring(start, end).any { !it.isWhitespace() }) {
                    clauses += start until end
                }
                start = end
            }
        }
        if (start < text.length && text.substring(start).any { !it.isWhitespace() }) {
            clauses += start until text.length
        }
        if (clauses.isEmpty()) return listOf(TimelineSpan(0, text.length, 0L, totalMs))
        val weights = clauses.map { r -> text.substring(r.first, r.last + 1).count { it.isLetterOrDigit() }.coerceAtLeast(1) }
        val totalW = weights.sum().toDouble()
        val out = ArrayList<TimelineSpan>(clauses.size)
        var curMs = 0L
        for (idx in clauses.indices) {
            val r = clauses[idx]
            val durMs = if (idx == clauses.lastIndex) (totalMs - curMs).coerceAtLeast(1L)
            else ((totalMs * weights[idx]) / totalW).toLong().coerceAtLeast(1L)
            out += TimelineSpan(r.first, r.last + 1, curMs, (curMs + durMs).coerceAtMost(totalMs))
            curMs += durMs
        }
        return out
    }

    private fun dispatch(ref: WeakReference<WebView?>, uid: String, state: String, data: String) {
        val qId = JSONObject.quote(uid)
        val qState = JSONObject.quote(state)
        val qData = JSONObject.quote(data)
        main.post {
            ref.get()?.evaluateJavascript(
                "if(window.__yueGmRuntime && window.__yueGmRuntime.onTtsEvent)window.__yueGmRuntime.onTtsEvent($qId,$qState,$qData);",
                null
            )
            if (state == "done" || state == "error") {
                if (activeToken < 0) YueTtsController.releaseFocusIfIdle()
            }
        }
    }
}
