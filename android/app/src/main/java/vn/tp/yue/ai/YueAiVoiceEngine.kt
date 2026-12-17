package vn.tp.yue.ai

import android.content.Context
import android.media.AudioAttributes
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import vn.tp.yue.nativecore.YueNative
import vn.tp.yue.userscripts.YueEdgeTts
import vn.tp.yue.userscripts.YueTtsController
import java.util.ArrayDeque
import java.util.Locale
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
    private var edgeUnavailableUntilMs = 0L
    private var lastSpokenText: String = ""
    private var edgeWatchdog: Runnable? = null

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
                    edgeUnavailableUntilMs = System.currentTimeMillis() + 120_000L
                    val failedText = lastSpokenText
                    activeUid = ""
                    if (failedText.isNotEmpty()) {
                        speakWithAndroidTts(failedText)
                    } else {
                        onSentenceFinished()
                    }
                }
            }
        }
    }

    init {
        YueEdgeTts.nativeListener = edgeListener
        androidTts = TextToSpeech(appCtx) { status ->
            main.post {
                androidTtsReady = status == TextToSpeech.SUCCESS
                if (androidTtsReady) {
                    androidTts?.let { configureAndroidTts(it) }
                }
            }
        }
    }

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
        YueEdgeTts.stop(-1)
        runCatching { androidTts?.stop() }
        YueTtsController.releaseFocusIfIdle()
        if (isSpeaking) {
            isSpeaking = false
            onSpeakingChanged(false)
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
            if ((c == '.' || c == '?' || c == '!') && i >= 12) {
                val next = text.getOrNull(i + 1)
                if (next == null || next.isWhitespace()) return i + 1
            }
            if (i >= 180 && c.isWhitespace()) return i + 1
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
        val useEdge = preferEdge && YueEdgeTts.isAvailable() && System.currentTimeMillis() > edgeUnavailableUntilMs
        if (useEdge) {
            val voice = pickEdgeVoice(next)
            val uid = "ayue_${uidCounter.incrementAndGet()}"
            activeUid = uid
            YueEdgeTts.speak(appCtx, -1, null, next, voice, 1.04f, 1.0f, uid)
            val peek = queue.peekFirst()
            if (peek != null) {
                YueEdgeTts.prefetch(peek, pickEdgeVoice(peek), 1.04f, 1.0f)
            }
            // 1.8s watchdog: if Edge TTS stalls, switch this sentence immediately to device TTS
            val wd = Runnable {
                if (activeUid == uid && isSpeaking) {
                    activeUid = ""
                    YueEdgeTts.stop(-1)
                    edgeUnavailableUntilMs = System.currentTimeMillis() + 60_000L
                    speakWithAndroidTts(next)
                }
            }
            edgeWatchdog = wd
            main.postDelayed(wd, 1800L)
        } else {
            speakWithAndroidTts(next)
        }
    }

    private fun onSentenceFinished() {
        main.post {
            activeUid = ""
            playNext()
        }
    }

    private fun speakWithAndroidTts(text: String) {
        YueTtsController.acquireFocus(appCtx)
        val tts = androidTts
        if (tts == null) {
            androidTts = TextToSpeech(appCtx) { status ->
                main.post {
                    androidTtsReady = status == TextToSpeech.SUCCESS
                    if (androidTtsReady) {
                        configureAndroidTts(androidTts!!)
                        enqueueAndroidUtterance(androidTts!!, text)
                    } else {
                        onSentenceFinished()
                    }
                }
            }
            return
        }
        if (androidTtsReady) {
            enqueueAndroidUtterance(tts, text)
        } else {
            onSentenceFinished()
        }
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
        val uid = "ayue_sys_${uidCounter.incrementAndGet()}"
        activeUid = uid
        val locale = if (VIET_RE.containsMatchIn(text)) Locale("vi", "VN") else Locale.US
        runCatching { tts.language = locale }
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, uid)
    }

    private fun pickEdgeVoice(text: String): String =
        if (VIET_RE.containsMatchIn(text)) "vi-VN-HoaiMyNeural" else "en-US-JennyNeural"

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
        private val VIET_RE = Regex("[àáạảãâầấậẩẫăằắặẳẵèéẹẻẽêềếệểễìíịỉĩòóọỏõôồốộổỗơờớợởỡùúụủũưừứựửữỳýỵỷỹđÀÁẠẢÃÂẦẤẬẨẪĂẰẮẶẲẴÈÉẸẺẼÊỀẾỆỂỄÌÍỊỈĨÒÓỌỎÕÔỒỐỘỔỖƠỜỚỢỞỠÙÚỤỦŨƯỪỨỰỬỮỲÝỴỶỸĐ]")
    }
}
