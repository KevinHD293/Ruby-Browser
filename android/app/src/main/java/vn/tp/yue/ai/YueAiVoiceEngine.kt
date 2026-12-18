package vn.tp.yue.ai

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import vn.tp.yue.nativecore.YueNative
import vn.tp.yue.ui.YueLocaleHelper
import vn.tp.yue.userscripts.YueEdgeTts
import vn.tp.yue.userscripts.YueTtsController
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.ArrayDeque
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

/**
 * Low-latency sentence-level streaming TTS engine for A Yue:
 * - Strict FIFO main-handler ordering (zero stop/start race conditions)
 * - Supports instant device TextToSpeech ("device", <300ms) or Edge Neural ("edge") with 1.8s fallback watchdog
 * - Proper AudioFocus + AudioAttributes(USAGE_MEDIA, CONTENT_TYPE_SPEECH) so MagicOS/OEM ROMs never duck/mute it
 */
class YueAiVoiceEngine(
    private val context: Context,
    private val onSpeakingChanged: (Boolean) -> Unit = {},
    private val onAllDone: () -> Unit = {}
) {
    private val appCtx = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private val queue = ArrayDeque<String>()
    private val streamBuf = StringBuilder()
    private val uidCounter = AtomicInteger(0)

    private var activeUid: String = ""
    private var streamFinished = true
    private var isSpeaking = false
    private var androidTts: TextToSpeech? = null
    private var androidTtsReady = false
    private var androidTtsHasVi = false
    private var triedGoogleTts = false
    private var pendingAndroidText: String? = null
    private var edgeUnavailableUntilMs = 0L
    private var geminiUnavailableUntilMs = 0L
    private var lastSpokenText: String = ""
    private var edgeWatchdog: Runnable? = null
    @Volatile
    private var cloudPlayer: MediaPlayer? = null
    @Volatile
    private var cloudThread: Thread? = null
    @Volatile
    private var geminiTrack: AudioTrack? = null
    @Volatile
    private var geminiThread: Thread? = null

    private val edgeListener: (String, String, String) -> Unit = { uid, state, _ ->
        if (uid == activeUid) {
            when (state) {
                "start" -> cancelEdgeWatchdog()
                "done" -> {
                    cancelEdgeWatchdog()
                    onSentenceFinished()
                }
                "error" -> {
                    cancelEdgeWatchdog()
                    val failedText = lastSpokenText
                    activeUid = ""
                    handleEdgeFailure(failedText)
                }
            }
        }
    }

    init {
        YueEdgeTts.nativeListener = edgeListener
        initAndroidTts(null)
    }

    private fun initAndroidTts(enginePkg: String?) {
        val cb = TextToSpeech.OnInitListener { status ->
            main.post {
                if (status != TextToSpeech.SUCCESS) {
                    if (!triedGoogleTts && enginePkg != GOOGLE_TTS_PKG) {
                        triedGoogleTts = true
                        runCatching { androidTts?.shutdown() }
                        initAndroidTts(GOOGLE_TTS_PKG)
                        return@post
                    }
                    androidTtsReady = false
                    androidTtsHasVi = false
                    val pending = pendingAndroidText
                    pendingAndroidText = null
                    if (pending != null) {
                        if (shouldSpeakVietnamese(pending)) {
                            if (YueEdgeTts.isAvailable() && System.currentTimeMillis() > edgeUnavailableUntilMs) {
                                speakWithEdge(pending)
                            } else {
                                speakWithCloudFallback(pending)
                            }
                        } else {
                            onSentenceFinished()
                        }
                    }
                    return@post
                }
                val tts = androidTts ?: return@post
                configureAndroidTts(tts)
                val viOk = isVietnameseAvailable(tts)
                if (!viOk && !triedGoogleTts && enginePkg != GOOGLE_TTS_PKG) {
                    val hasGoogle = runCatching { tts.engines.any { it.name == GOOGLE_TTS_PKG } }.getOrDefault(false)
                    if (hasGoogle) {
                        triedGoogleTts = true
                        runCatching { tts.shutdown() }
                        initAndroidTts(GOOGLE_TTS_PKG)
                        return@post
                    }
                }
                androidTtsReady = true
                androidTtsHasVi = viOk
                val pending = pendingAndroidText
                pendingAndroidText = null
                if (pending != null) {
                    if (shouldSpeakVietnamese(pending) && !viOk) {
                        if (YueEdgeTts.isAvailable() && System.currentTimeMillis() > edgeUnavailableUntilMs) {
                            speakWithEdge(pending)
                        } else {
                            speakWithCloudFallback(pending)
                        }
                    } else {
                        enqueueAndroidUtterance(tts, pending)
                    }
                }
            }
        }
        androidTts = if (enginePkg != null) TextToSpeech(appCtx, cb, enginePkg) else TextToSpeech(appCtx, cb)
    }

    private fun isVietnameseAvailable(tts: TextToSpeech): Boolean = runCatching {
        val avail = tts.isLanguageAvailable(Locale("vi", "VN"))
        avail >= TextToSpeech.LANG_AVAILABLE
    }.getOrDefault(false)

    fun startStreamingSession() {
        main.post {
            stopInternal()
            streamFinished = false
        }
    }

    fun feedStreamingDelta(delta: String) {
        if (delta.isEmpty()) return
        main.post {
            streamBuf.append(delta)
            extractCompletedSentences(flushAll = false)
        }
    }

    fun finishStreamingSession() {
        main.post {
            streamFinished = true
            extractCompletedSentences(flushAll = true)
            if (!isSpeaking && queue.isEmpty()) {
                onAllDone()
            }
        }
    }

    fun speakMessage(text: String) {
        main.post {
            stopInternal()
            streamFinished = true
            streamBuf.append(text)
            extractCompletedSentences(flushAll = true)
        }
    }

    fun stopSpeaking() {
        main.post { stopInternal() }
    }

    private fun stopInternal() {
        cancelEdgeWatchdog()
        queue.clear()
        streamBuf.setLength(0)
        streamFinished = true
        activeUid = ""
        lastSpokenText = ""
        pendingAndroidText = null
        YueEdgeTts.stop(-1)
        stopCloudInternal()
        stopGeminiInternal()
        runCatching { androidTts?.stop() }
        YueTtsController.releaseFocusIfIdle()
        if (isSpeaking) {
            isSpeaking = false
            onSpeakingChanged(false)
        }
    }

    private fun stopCloudInternal() {
        cloudThread?.interrupt()
        cloudThread = null
        val mp = cloudPlayer
        cloudPlayer = null
        if (mp != null) {
            runCatching {
                if (mp.isPlaying) mp.stop()
            }
            runCatching { mp.release() }
        }
    }

    private fun stopGeminiInternal() {
        geminiThread?.interrupt()
        geminiThread = null
        val tr = geminiTrack
        geminiTrack = null
        if (tr != null) {
            runCatching {
                if (tr.state == AudioTrack.STATE_INITIALIZED && tr.playState == AudioTrack.PLAYSTATE_PLAYING) {
                    tr.stop()
                }
            }
            runCatching { tr.release() }
        }
    }

    fun release() {
        main.post {
            stopInternal()
            if (YueEdgeTts.nativeListener === edgeListener) {
                YueEdgeTts.nativeListener = null
            }
            runCatching { androidTts?.shutdown() }
            androidTts = null
            androidTtsReady = false
            runCatching {
                appCtx.cacheDir.listFiles { f -> f.name.startsWith("ayue_tts_") && f.name.endsWith(".mp3") }
                    ?.forEach { it.delete() }
            }
        }
    }

    private fun cancelEdgeWatchdog() {
        edgeWatchdog?.let { main.removeCallbacks(it) }
        edgeWatchdog = null
    }

    private fun extractCompletedSentences(flushAll: Boolean) {
        while (true) {
            val raw = streamBuf.toString()
            if (raw.isBlank()) {
                if (flushAll) streamBuf.setLength(0)
                break
            }
            val splitIdx = findSentenceBoundary(raw, flushAll)
            if (splitIdx <= 0) break
            val sentence = cleanForSpeech(raw.substring(0, splitIdx))
            streamBuf.delete(0, splitIdx)
            if (sentence.isNotEmpty()) {
                queue.addLast(sentence)
            }
        }
        if (!isSpeaking && queue.isNotEmpty()) {
            playNext()
        }
    }

    private fun findSentenceBoundary(text: String, flushAll: Boolean): Int {
        val isGemini = YueAiKeyStore.getVoiceEngine(appCtx) == "gemini"
        val maxLen = if (isGemini) 280 else 140
        val minPunct = if (isGemini) 40 else 10
        for (i in text.indices) {
            val c = text[i]
            if (c == '\n' && i >= 6) return i + 1
            if ((c == '.' || c == '?' || c == '!') && i >= minPunct) {
                val next = text.getOrNull(i + 1)
                if (next == null || next.isWhitespace()) return i + 1
            }
            if (i >= maxLen && c.isWhitespace()) return i + 1
        }
        return if (flushAll) text.length else -1
    }

    private fun playNext() {
        cancelEdgeWatchdog()
        val next = queue.pollFirst()
        if (next == null) {
            isSpeaking = false
            activeUid = ""
            lastSpokenText = ""
            YueTtsController.releaseFocusIfIdle()
            onSpeakingChanged(false)
            if (streamFinished) onAllDone()
            return
        }
        isSpeaking = true
        lastSpokenText = next
        onSpeakingChanged(true)

        val engine = YueAiKeyStore.getVoiceEngine(appCtx)
        val geminiKeys = if (engine == "gemini") YueAiKeyStore.getKeyPool(appCtx, AiProvider.GEMINI) else emptyList()
        if (engine == "gemini" && geminiKeys.isNotEmpty() && System.currentTimeMillis() > geminiUnavailableUntilMs) {
            speakWithGeminiTts(next, geminiKeys)
            return
        }

        val preferEdge = engine == "edge" || engine == "gemini"
        val wantsVi = shouldSpeakVietnamese(next)
        val needEdgeForVi = wantsVi && androidTtsReady && !androidTtsHasVi
        val useEdge = (preferEdge || needEdgeForVi) && YueEdgeTts.isAvailable() && System.currentTimeMillis() > edgeUnavailableUntilMs
        if (useEdge) {
            speakWithEdge(next)
        } else if (needEdgeForVi) {
            speakWithCloudFallback(next)
        } else {
            speakWithAndroidTts(next)
        }
    }

    private fun currentProsody(sentence: String): Pair<Float, Float> = computeProsody(
        styleId = YueAiKeyStore.getVoiceStyle(appCtx),
        rateOffset = YueAiKeyStore.getVoiceRateOffset(appCtx),
        pitchOffset = YueAiKeyStore.getVoicePitchOffset(appCtx),
        sentence = sentence
    )

    private fun speakWithGeminiTts(text: String, keys: List<String>) {
        stopGeminiInternal()
        val uid = "ayue_gem_${uidCounter.incrementAndGet()}"
        activeUid = uid
        YueTtsController.acquireFocus(appCtx)

        val style = VoiceStyle.fromId(YueAiKeyStore.getVoiceStyle(appCtx))
        val customDir = YueAiKeyStore.getVoiceCustomStyle(appCtx)
        val director = if (customDir.isNotEmpty()) "$customDir:" else style.geminiDirective
        val voiceName = YueAiKeyStore.getGeminiVoiceName(appCtx)
        val rateOffset = YueAiKeyStore.getVoiceRateOffset(appCtx)
        val payloadStr = buildGeminiTtsPayload(text, voiceName, director).toString()

        val t = Thread({
            var spokenOk = false
            for (key in keys) {
                if (activeUid != uid || Thread.currentThread().isInterrupted) break
                var conn: HttpURLConnection? = null
                var track: AudioTrack? = null
                try {
                    val endpoint = "https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash-preview-tts:generateContent"
                    conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                        requestMethod = "POST"
                        doOutput = true
                        connectTimeout = 5000
                        readTimeout = 15000
                        setRequestProperty("Content-Type", "application/json")
                        setRequestProperty("x-goog-api-key", key)
                    }
                    conn.outputStream.use { it.write(payloadStr.toByteArray(Charsets.UTF_8)) }
                    if (conn.responseCode != HttpURLConnection.HTTP_OK) {
                        continue
                    }
                    val respText = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    val root = JSONObject(respText)
                    val parts = root.optJSONArray("candidates")?.optJSONObject(0)
                        ?.optJSONObject("content")?.optJSONArray("parts") ?: continue
                    var audioB64 = ""
                    var mimeType = "audio/L16;codec=pcm;rate=24000"
                    for (pIdx in 0 until parts.length()) {
                        val inline = parts.optJSONObject(pIdx)?.optJSONObject("inlineData") ?: continue
                        val d = inline.optString("data")
                        if (d.isNotBlank()) {
                            audioB64 = d
                            val m = inline.optString("mimeType")
                            if (m.isNotBlank()) mimeType = m
                            break
                        }
                    }
                    if (audioB64.isEmpty()) continue
                    val pcm = Base64.decode(audioB64, Base64.DEFAULT)
                    if (pcm.size < 64 || activeUid != uid || Thread.currentThread().isInterrupted) continue
                    val sampleRate = parsePcmSampleRate(mimeType)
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
                    if (track.state != AudioTrack.STATE_INITIALIZED) continue
                    if (rateOffset != 1.0f && Build.VERSION.SDK_INT >= 23) {
                        runCatching {
                            track.playbackParams = PlaybackParams().setSpeed(rateOffset.coerceIn(0.75f, 1.40f))
                        }
                    }
                    if (activeUid != uid || Thread.currentThread().isInterrupted) break
                    geminiTrack = track
                    track.play()
                    var off = 0
                    while (off < pcm.size && activeUid == uid && !Thread.currentThread().isInterrupted) {
                        val len = minOf(4096, pcm.size - off)
                        val written = track.write(pcm, off, len)
                        if (written <= 0) break
                        off += written
                    }
                    val totalFrames = (pcm.size / 2).toLong()
                    val maxWaitMs = System.currentTimeMillis() + ((totalFrames * 1000L / sampleRate) + 900L).coerceAtMost(25_000L)
                    while (activeUid == uid && !Thread.currentThread().isInterrupted &&
                        track.playbackHeadPosition.toLong() < totalFrames - 256 &&
                        System.currentTimeMillis() < maxWaitMs
                    ) {
                        Thread.sleep(30L)
                    }
                    spokenOk = activeUid == uid && !Thread.currentThread().isInterrupted
                    if (spokenOk) break
                } catch (_: InterruptedException) {
                    break
                } catch (_: Exception) {
                    // Try next Gemini key before falling back
                } finally {
                    runCatching { conn?.disconnect() }
                    if (geminiTrack === track) geminiTrack = null
                    runCatching {
                        if (track != null && track.state == AudioTrack.STATE_INITIALIZED && track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                            track.stop()
                        }
                    }
                    runCatching { track?.release() }
                }
            }
            main.post {
                if (activeUid != uid) return@post
                if (spokenOk) {
                    onSentenceFinished()
                } else {
                    geminiUnavailableUntilMs = System.currentTimeMillis() + 45_000L
                    if (YueEdgeTts.isAvailable() && System.currentTimeMillis() > edgeUnavailableUntilMs) {
                        speakWithEdge(text)
                    } else if (shouldSpeakVietnamese(text) && (!androidTtsReady || !androidTtsHasVi)) {
                        speakWithCloudFallback(text)
                    } else {
                        speakWithAndroidTts(text)
                    }
                }
            }
        }, "ayue-gemini-tts").apply { isDaemon = true }
        geminiThread = t
        t.start()
    }

    private fun speakWithEdge(text: String) {
        val voice = pickEdgeVoice(text)
        val (rate, pitch) = currentProsody(text)
        val uid = "ayue_${uidCounter.incrementAndGet()}"
        activeUid = uid
        YueEdgeTts.speak(appCtx, -1, null, text, voice, rate, pitch, uid)
        val peek = queue.peekFirst()
        if (peek != null) {
            val (pRate, pPitch) = currentProsody(peek)
            YueEdgeTts.prefetch(peek, pickEdgeVoice(peek), pRate, pPitch)
        }
        // Fail over to free cloud / device TTS quickly if Edge stalls past 1.6s.
        val wd = Runnable {
            if (activeUid == uid && isSpeaking) {
                activeUid = ""
                YueEdgeTts.stop(-1)
                handleEdgeFailure(text)
            }
        }
        edgeWatchdog = wd
        main.postDelayed(wd, 1600L)
    }

    private fun handleEdgeFailure(failedText: String) {
        edgeUnavailableUntilMs = System.currentTimeMillis() + 30_000L
        if (failedText.isBlank()) {
            onSentenceFinished()
            return
        }
        speakWithCloudFallback(failedText)
    }

    private fun pickCloudLang(text: String): String = when {
        CJK_RE.containsMatchIn(text) && !VIET_RE.containsMatchIn(text) -> "zh-CN"
        shouldSpeakVietnamese(text) -> "vi"
        else -> "en"
    }

    private fun speakWithCloudFallback(text: String) {
        stopCloudInternal()
        val uid = "ayue_cloud_${uidCounter.incrementAndGet()}"
        activeUid = uid
        YueTtsController.acquireFocus(appCtx)
        val chunks = splitForCloudTts(text)
        val lang = pickCloudLang(text)
        if (chunks.isEmpty()) {
            onSentenceFinished()
            return
        }
        val t = Thread({
            var allOk = true
            for (idx in chunks.indices) {
                if (activeUid != uid || Thread.currentThread().isInterrupted) {
                    allOk = false
                    break
                }
                val chunk = chunks[idx]
                val tmpFile = File(appCtx.cacheDir, "ayue_tts_${uid}_$idx.mp3")
                var conn: HttpURLConnection? = null
                var mp: MediaPlayer? = null
                try {
                    val encoded = URLEncoder.encode(chunk, "UTF-8")
                    val urlStr = "https://translate.google.com/translate_tts?ie=UTF-8&client=tw-ob&tl=$lang&q=$encoded"
                    conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                        requestMethod = "GET"
                        connectTimeout = 2500
                        readTimeout = 4000
                        setRequestProperty("User-Agent", "Mozilla/5.0")
                    }
                    if (conn.responseCode != HttpURLConnection.HTTP_OK) {
                        allOk = false
                        break
                    }
                    conn.inputStream.use { input ->
                        tmpFile.outputStream().use { out -> input.copyTo(out) }
                    }
                    if (tmpFile.length() < 256L || activeUid != uid || Thread.currentThread().isInterrupted) {
                        allOk = false
                        break
                    }
                    val latch = CountDownLatch(1)
                    var playOk = true
                    mp = MediaPlayer().apply {
                        setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                .build()
                        )
                        setDataSource(tmpFile.absolutePath)
                        setOnCompletionListener { latch.countDown() }
                        setOnErrorListener { _, _, _ ->
                            playOk = false
                            latch.countDown()
                            true
                        }
                        prepare()
                    }
                    if (activeUid != uid || Thread.currentThread().isInterrupted) {
                        allOk = false
                        break
                    }
                    cloudPlayer = mp
                    if (Build.VERSION.SDK_INT >= 23) {
                        val (rate, pitch) = currentProsody(chunk)
                        runCatching {
                            mp.playbackParams = PlaybackParams()
                                .setSpeed(rate.coerceIn(0.75f, 1.5f))
                                .setPitch(pitch.coerceIn(0.85f, 1.2f))
                        }
                    }
                    mp.start()
                    latch.await()
                    if (!playOk) {
                        allOk = false
                        break
                    }
                } catch (_: InterruptedException) {
                    allOk = false
                    break
                } catch (_: Exception) {
                    allOk = false
                    break
                } finally {
                    runCatching { conn?.disconnect() }
                    if (cloudPlayer === mp) cloudPlayer = null
                    runCatching {
                        if (mp != null) {
                            if (mp.isPlaying) mp.stop()
                            mp.release()
                        }
                    }
                    runCatching { tmpFile.delete() }
                }
            }
            main.post {
                if (activeUid != uid) return@post
                if (!allOk && (!shouldSpeakVietnamese(text) || androidTtsHasVi)) {
                    speakWithAndroidTts(text)
                } else {
                    onSentenceFinished()
                }
            }
        }, "ayue-cloud-tts").apply { isDaemon = true }
        cloudThread = t
        t.start()
    }

    private fun onSentenceFinished() {
        main.post {
            activeUid = ""
            playNext()
        }
    }

    private fun speakWithAndroidTts(text: String) {
        val wantsVi = shouldSpeakVietnamese(text)
        if (androidTtsReady && wantsVi && !androidTtsHasVi) {
            if (YueEdgeTts.isAvailable() && System.currentTimeMillis() > edgeUnavailableUntilMs) {
                speakWithEdge(text)
            } else {
                speakWithCloudFallback(text)
            }
            return
        }
        YueTtsController.acquireFocus(appCtx)
        val tts = androidTts
        if (tts == null || !androidTtsReady) {
            pendingAndroidText = text
            if (tts == null) initAndroidTts(null)
            return
        }
        enqueueAndroidUtterance(tts, text)
    }

    private fun configureAndroidTts(tts: TextToSpeech) {
        runCatching {
            tts.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
        }
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) {
                if (utteranceId == activeUid) onSentenceFinished()
            }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                if (utteranceId == activeUid) onSentenceFinished()
            }
        })
    }

    private fun enqueueAndroidUtterance(tts: TextToSpeech, text: String) {
        val wantsVi = shouldSpeakVietnamese(text)
        val locale = if (wantsVi) Locale("vi", "VN") else Locale.US
        val res = runCatching { tts.setLanguage(locale) }.getOrDefault(TextToSpeech.LANG_NOT_SUPPORTED)
        if (wantsVi && res < TextToSpeech.LANG_AVAILABLE) {
            androidTtsHasVi = false
            if (YueEdgeTts.isAvailable() && System.currentTimeMillis() > edgeUnavailableUntilMs) {
                speakWithEdge(text)
            } else {
                speakWithCloudFallback(text)
            }
            return
        }
        val (rate, pitch) = currentProsody(text)
        runCatching {
            tts.setSpeechRate(rate)
            tts.setPitch(pitch)
            if (wantsVi) {
                val chosen = YueAiKeyStore.getDeviceVoiceName(appCtx)
                if (chosen.isNotBlank()) {
                    tts.voices?.firstOrNull { it.name == chosen }?.let { tts.voice = it }
                }
            }
        }
        val uid = "ayue_sys_${uidCounter.incrementAndGet()}"
        activeUid = uid
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, uid)
    }

    private fun shouldSpeakVietnamese(text: String): Boolean {
        if (VIET_RE.containsMatchIn(text)) return true
        if (CJK_RE.containsMatchIn(text)) return false
        val appIsVi = YueLocaleHelper.activeLanguageCode(appCtx) == YueLocaleHelper.LANG_VI
        return appIsVi && !EN_WORDS_RE.matches(text.trim())
    }

    private fun pickEdgeVoice(text: String): String = when {
        CJK_RE.containsMatchIn(text) && !VIET_RE.containsMatchIn(text) -> "zh-CN-XiaoxiaoNeural"
        shouldSpeakVietnamese(text) -> YueAiKeyStore.getEdgeVoiceId(appCtx)
        else -> "en-US-JennyNeural"
    }

    private fun cleanForSpeech(raw: String): String {
        if (YueNative.ensureLoaded()) {
            return YueNative.nativeAiCleanForSpeech(raw)
        }
        return raw
            .replace(Regex("```[\\s\\S]*?```"), " đoạn mã. ")
            .replace(Regex("\\[([^\\]]+)]\\([^)]+\\)"), "$1")
            .replace(Regex("[*_`#>~]"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    enum class VoiceStyle(
        val id: String,
        val baseRate: Float,
        val basePitch: Float,
        val geminiDirective: String
    ) {
        TICH_PHONG(
            "tich_phong",
            0.96f,
            0.97f,
            "\u0110\u1ECDc b\u1EB1ng ti\u1EBFng Vi\u1EC7t t\u1EF1 nhi\u00EAn, gi\u1ECDng nh\u1EB9 nh\u00E0ng, \u1EA5m \u00E1p, khoan thai v\u00E0 thanh nh\u00E3 ki\u1EC3u c\u1ED5 phong, ng\u1EAFt ngh\u1EC9 truy\u1EC1n c\u1EA3m:"
        ),
        NATURAL(
            "natural",
            1.04f,
            1.00f,
            "\u0110\u1ECDc b\u1EB1ng ti\u1EBFng Vi\u1EC7t t\u1EF1 nhi\u00EAn, r\u00F5 r\u00E0ng, nh\u1EA5n nh\u00E1 g\u1EA7n g\u0169i nh\u01B0 \u0111ang tr\u00F2 chuy\u1EC7n:"
        ),
        CHEERFUL(
            "cheerful",
            1.08f,
            1.06f,
            "\u0110\u1ECDc b\u1EB1ng ti\u1EBFng Vi\u1EC7t v\u1EDBi gi\u1ECDng t\u01B0\u01A1i s\u00E1ng, n\u0103ng l\u01B0\u1EE3ng t\u00EDch c\u1EF1c, nh\u1EA5n nh\u00E1 sinh \u0111\u1ED9ng v\u00E0 th\u00E2n thi\u1EC7n:"
        ),
        STORYTELLER(
            "storyteller",
            0.90f,
            0.93f,
            "\u0110\u1ECDc di\u1EC5n c\u1EA3m b\u1EB1ng ti\u1EBFng Vi\u1EC7t nh\u01B0 di\u1EC5n vi\u00EAn l\u1ED3ng ti\u1EBFng k\u1EC3 chuy\u1EC7n \u0111\u00EAm khuya, ch\u1EADm r\u00E3i, s\u00E2u l\u1EAFng, nh\u1EA5n nh\u00E1 r\u00F5 nh\u1ECBp c\u1EA3m x\u00FAc:"
        ),
        BRISK(
            "brisk",
            1.16f,
            1.02f,
            "\u0110\u1ECDc b\u1EB1ng ti\u1EBFng Vi\u1EC7t d\u1EE9t kho\u00E1t, r\u00E0nh m\u1EA1ch, t\u1ED1c \u0111\u1ED9 nhanh g\u1ECDn nh\u01B0 tr\u1EE3 l\u00FD chuy\u00EAn nghi\u1EC7p:"
        );

        companion object {
            fun fromId(id: String): VoiceStyle = entries.firstOrNull { it.id == id } ?: TICH_PHONG
        }
    }

    companion object {
        private const val GOOGLE_TTS_PKG = "com.google.android.tts"
        private val VIET_RE = Regex("[àáạảãâầấậẩẫăằắặẳẵèéẹẻẽêềếệểễìíịỉĩòóọỏõôồốộổỗơờớợởỡùúụủũưừứựửữỳýỵỷỹđÀÁẠẢÃÂẦẤẬẨẪĂẰẮẶẲẴÈÉẸẺẼÊỀẾỆỂỄÌÍỊỈĨÒÓỌỎÕÔỒỐỘỔỖƠỜỚỢỞỠÙÚỤỦŨƯỪỨỰỬỮỲÝỴỶỸĐ]")
        private val CJK_RE = Regex("[\\u4E00-\\u9FFF]")
        private val EN_WORDS_RE = Regex("^[A-Za-z0-9\\s.,!?'\"\\-:;/()]+$")
        private val PCM_RATE_RE = Regex("rate=(\\d+)")

        val EDGE_VI_VOICES: List<String> = listOf("vi-VN-HoaiMyNeural", "vi-VN-NamMinhNeural")
        val GEMINI_VOICES: List<String> = listOf("Aoede", "Kore", "Leda", "Zephyr", "Puck", "Charon", "Fenrir")

        internal fun computeProsody(
            styleId: String,
            rateOffset: Float,
            pitchOffset: Float,
            sentence: String
        ): Pair<Float, Float> {
            val style = VoiceStyle.fromId(styleId)
            var rate = style.baseRate * rateOffset
            var pitch = style.basePitch * pitchOffset
            val trimmed = sentence.trim()
            if (trimmed.endsWith("?")) {
                pitch += 0.04f
                rate *= 0.99f
            } else if (trimmed.endsWith("!")) {
                pitch += 0.05f
                rate *= 1.04f
            }
            if (trimmed.contains("...") || trimmed.contains("\u2026") || trimmed.contains("\u2014")) {
                rate *= 0.93f
                pitch -= 0.02f
            }
            return rate.coerceIn(0.65f, 1.65f) to pitch.coerceIn(0.75f, 1.35f)
        }

        internal fun buildGeminiTtsPayload(text: String, voiceName: String, directorPrompt: String): JSONObject =
            JSONObject()
                .put(
                    "contents",
                    JSONArray().put(
                        JSONObject().put(
                            "parts",
                            JSONArray().put(
                                JSONObject().put("text", "$directorPrompt\n\"$text\"")
                            )
                        )
                    )
                )
                .put(
                    "generationConfig",
                    JSONObject()
                        .put("responseModalities", JSONArray().put("AUDIO"))
                        .put(
                            "speechConfig",
                            JSONObject().put(
                                "voiceConfig",
                                JSONObject().put(
                                    "prebuiltVoiceConfig",
                                    JSONObject().put("voiceName", voiceName)
                                )
                            )
                        )
                )

        internal fun parsePcmSampleRate(mimeType: String): Int =
            PCM_RATE_RE.find(mimeType)?.groupValues?.getOrNull(1)?.toIntOrNull()?.coerceIn(8000, 48000) ?: 24000

        fun listVietnameseDeviceVoices(ctx: Context, onResult: (List<Pair<String, String>>) -> Unit) {
            val appCtx = ctx.applicationContext
            val mainHandler = Handler(Looper.getMainLooper())
            var probeRef: TextToSpeech? = null
            fun collectAndFinish(tts: TextToSpeech?) {
                val voices = runCatching {
                    tts?.voices.orEmpty()
                        .filter { it.locale.language.equals("vi", ignoreCase = true) }
                        .sortedWith(compareBy<android.speech.tts.Voice> { it.isNetworkConnectionRequired }.thenByDescending { it.quality }.thenBy { it.name })
                        .map { v ->
                            val tag = if (v.isNetworkConnectionRequired) "Online" else "Offline"
                            val code = v.name.removePrefix("vi-vn-x-").removePrefix("vi-VN-").replace("-local", "").replace("-network", "")
                            v.name to "$code ($tag)"
                        }
                        .distinctBy { it.first }
                }.getOrDefault(emptyList())
                runCatching { tts?.shutdown() }
                onResult(voices)
            }
            probeRef = TextToSpeech(appCtx) { status ->
                mainHandler.post {
                    val tts = probeRef
                    if (status != TextToSpeech.SUCCESS || tts == null) {
                        collectAndFinish(tts)
                        return@post
                    }
                    val hasGoogle = runCatching { tts.engines.any { it.name == GOOGLE_TTS_PKG } }.getOrDefault(false)
                    val curDefault = runCatching { tts.defaultEngine }.getOrDefault("")
                    if (hasGoogle && curDefault != GOOGLE_TTS_PKG) {
                        runCatching { tts.shutdown() }
                        var gRef: TextToSpeech? = null
                        gRef = TextToSpeech(appCtx, { gStatus ->
                            mainHandler.post {
                                if (gStatus == TextToSpeech.SUCCESS) collectAndFinish(gRef)
                                else {
                                    runCatching { gRef?.shutdown() }
                                    onResult(emptyList())
                                }
                            }
                        }, GOOGLE_TTS_PKG)
                    } else {
                        collectAndFinish(tts)
                    }
                }
            }
        }

        internal fun splitForCloudTts(text: String, maxChars: Int = 180): List<String> {
            val trimmed = text.trim()
            if (trimmed.isEmpty()) return emptyList()
            val limit = maxChars.coerceAtLeast(20)
            if (trimmed.length <= limit) return listOf(trimmed)
            val result = ArrayList<String>()
            var start = 0
            while (start < trimmed.length) {
                while (start < trimmed.length && trimmed[start].isWhitespace()) start++
                if (start >= trimmed.length) break
                val remaining = trimmed.length - start
                if (remaining <= limit) {
                    val tail = trimmed.substring(start).trim()
                    if (tail.isNotEmpty()) result.add(tail)
                    break
                }
                val endLimit = start + limit
                var splitAt = -1
                for (i in endLimit downTo start + (limit / 3).coerceAtLeast(1)) {
                    val c = trimmed[i - 1]
                    if (c == '.' || c == '?' || c == '!' || c == '\n') {
                        splitAt = i
                        break
                    }
                }
                if (splitAt <= start) {
                    for (i in endLimit downTo start + (limit / 3).coerceAtLeast(1)) {
                        val c = trimmed[i - 1]
                        if (c == ',' || c == ';' || c == ':') {
                            splitAt = i
                            break
                        }
                    }
                }
                if (splitAt <= start) {
                    for (i in endLimit downTo start + 1) {
                        if (trimmed[i - 1].isWhitespace()) {
                            splitAt = i
                            break
                        }
                    }
                }
                if (splitAt <= start) {
                    splitAt = endLimit
                }
                val part = trimmed.substring(start, splitAt).trim()
                if (part.isNotEmpty()) result.add(part)
                start = splitAt
            }
            return result
        }

        fun checkVietnameseTtsStatus(ctx: Context, onResult: (hasVi: Boolean, hasGoogleTts: Boolean) -> Unit) {
            val appCtx = ctx.applicationContext
            val mainHandler = Handler(Looper.getMainLooper())
            val viLocale = Locale("vi", "VN")
            var probeRef: TextToSpeech? = null
            probeRef = TextToSpeech(appCtx) { status ->
                mainHandler.post {
                    val tts = probeRef
                    if (status != TextToSpeech.SUCCESS || tts == null) {
                        runCatching { tts?.shutdown() }
                        onResult(false, false)
                        return@post
                    }
                    val hasGoogle = runCatching { tts.engines.any { it.name == GOOGLE_TTS_PKG } }.getOrDefault(false)
                    val defaultVi = runCatching { tts.isLanguageAvailable(viLocale) >= TextToSpeech.LANG_AVAILABLE }.getOrDefault(false)
                    runCatching { tts.shutdown() }
                    if (defaultVi || !hasGoogle) {
                        onResult(defaultVi, hasGoogle)
                        return@post
                    }
                    var googleRef: TextToSpeech? = null
                    googleRef = TextToSpeech(appCtx, { gStatus ->
                        mainHandler.post {
                            val gTts = googleRef
                            val googleVi = if (gStatus == TextToSpeech.SUCCESS && gTts != null) {
                                runCatching { gTts.isLanguageAvailable(viLocale) >= TextToSpeech.LANG_AVAILABLE }.getOrDefault(false)
                            } else {
                                false
                            }
                            runCatching { gTts?.shutdown() }
                            onResult(googleVi, true)
                        }
                    }, GOOGLE_TTS_PKG)
                }
            }
        }
    }
}
