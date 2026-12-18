package vn.tp.yue.ai

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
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
    private var lastSpokenText: String = ""
    private var edgeWatchdog: Runnable? = null
    @Volatile
    private var cloudPlayer: MediaPlayer? = null
    @Volatile
    private var cloudThread: Thread? = null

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
        for (i in text.indices) {
            val c = text[i]
            if (c == '\n' && i >= 6) return i + 1
            if ((c == '.' || c == '?' || c == '!') && i >= 10) {
                val next = text.getOrNull(i + 1)
                if (next == null || next.isWhitespace()) return i + 1
            }
            if (i >= 140 && c.isWhitespace()) return i + 1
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

        val preferEdge = YueAiKeyStore.getVoiceEngine(appCtx) == "edge"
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

    private fun speakWithEdge(text: String) {
        val voice = pickEdgeVoice(text)
        val uid = "ayue_${uidCounter.incrementAndGet()}"
        activeUid = uid
        YueEdgeTts.speak(appCtx, -1, null, text, voice, 1.04f, 1.0f, uid)
        val peek = queue.peekFirst()
        if (peek != null) {
            YueEdgeTts.prefetch(peek, pickEdgeVoice(peek), 1.04f, 1.0f)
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
        shouldSpeakVietnamese(text) -> "vi-VN-HoaiMyNeural"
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

    companion object {
        private const val GOOGLE_TTS_PKG = "com.google.android.tts"
        private val VIET_RE = Regex("[àáạảãâầấậẩẫăằắặẳẵèéẹẻẽêềếệểễìíịỉĩòóọỏõôồốộổỗơờớợởỡùúụủũưừứựửữỳýỵỷỹđÀÁẠẢÃÂẦẤẬẨẪĂẰẮẶẲẴÈÉẸẺẼÊỀẾỆỂỄÌÍỊỈĨÒÓỌỎÕÔỒỐỘỔỖƠỜỚỢỞỠÙÚỤỦŨƯỪỨỰỬỮỲÝỴỶỸĐ]")
        private val CJK_RE = Regex("[\\u4E00-\\u9FFF]")
        private val EN_WORDS_RE = Regex("^[A-Za-z0-9\\s.,!?'\"\\-:;/()]+$")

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
