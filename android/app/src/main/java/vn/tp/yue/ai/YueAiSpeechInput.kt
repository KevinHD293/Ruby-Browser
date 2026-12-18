package vn.tp.yue.ai

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import android.view.HapticFeedbackConstants
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import vn.tp.yue.R
import vn.tp.yue.ui.YueLocaleHelper
import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * Dual-Engine Speech Input for A Yue:
 * 1. Tries Android SpeechRecognizer with a 900ms onReadyForSpeech watchdog.
 * 2. Automatically switches to Direct Foreground AudioRecord (16kHz PCM -> WAV + VAD + live RMS)
 *    paired with Groq Whisper / Gemini STT whenever Honor/OEM PowerGenie freezes background
 *    SpeechRecognizer services (exact BSN-AN00 failure mode).
 */
class YueAiSpeechInput(
    private val activity: Activity,
    private val onListeningChanged: (Boolean) -> Unit,
    private val onRmsLevel: (Float) -> Unit = {},
    private val onPartialText: (String) -> Unit = {},
    private val onResultText: (String) -> Unit,
    private val onErrorMsg: (String) -> Unit
) {
    companion object {
        private const val TAG = "YueAiSpeechInput"
        private const val SAMPLE_RATE = 16000
        private const val READY_WATCHDOG_MS = 450L
        @Volatile
        private var preferDirectAudioRecord = false
    }

    private var recognizer: SpeechRecognizer? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val sessionGen = AtomicInteger(0)
    private var pendingStartTask: Runnable? = null
    private var readyWatchdogTask: Runnable? = null
    private var partialSilenceTask: Runnable? = null
    private var endFinalizeTask: Runnable? = null
    private var hardTimeoutTask: Runnable? = null
    private var focusRequest: AudioFocusRequest? = null
    private var recognizerReady = false
    private var lastPartialText = ""

    private val ioScope = CoroutineScope(Dispatchers.IO)
    private var recordJob: Job? = null
    @Volatile
    private var stopDirectRequested = false

    var isListening: Boolean = false
        private set

    fun hasMicPermission(): Boolean =
        activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    fun requestMicPermission(requestCode: Int) {
        activity.requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), requestCode)
    }

    fun start(fallbackRequestCode: Int, micPermissionCode: Int = 9201) {
        if (isListening) {
            stop()
            return
        }
        if (!hasMicPermission()) {
            requestMicPermission(micPermissionCode)
            return
        }
        val sid = sessionGen.incrementAndGet()
        cancelTimers()
        lastPartialText = ""
        val hadExisting = recognizer != null
        destroyRecognizer()
        val appLang = YueLocaleHelper.activeLanguageCode(activity)
        val langTag = if (appLang == YueLocaleHelper.LANG_VI) "vi-VN" else "en-US"
        val wantAiStt = YueAiKeyStore.getSttMode(activity) == YueAiKeyStore.STT_MODE_AI

        if ((wantAiStt || preferDirectAudioRecord) && hasCloudSttKey()) {
            startDirectAudioRecord(langTag, fallbackRequestCode, sid)
            return
        }

        if (hadExisting) {
            val r = Runnable {
                pendingStartTask = null
                if (sid == sessionGen.get()) {
                    startRecognizerWithWatchdog(langTag, fallbackRequestCode, micPermissionCode, sid)
                }
            }
            pendingStartTask = r
            mainHandler.postDelayed(r, 90L)
        } else {
            startRecognizerWithWatchdog(langTag, fallbackRequestCode, micPermissionCode, sid)
        }
    }

    private fun hasCloudSttKey(): Boolean =
        YueAiKeyStore.hasAnyKey(activity, AiProvider.GROQ) || YueAiKeyStore.hasAnyKey(activity, AiProvider.GEMINI)

    private fun startRecognizerWithWatchdog(langTag: String, fallbackRequestCode: Int, micPermissionCode: Int, sid: Int) {
        if (activity.isFinishing || activity.isDestroyed || sid != sessionGen.get()) return
        if (!SpeechRecognizer.isRecognitionAvailable(activity)) {
            fallbackToDirectOrIntent(langTag, fallbackRequestCode, sid)
            return
        }
        runCatching {
            recognizerReady = false
            lastPartialText = ""
            acquireAudioFocus()
            val sr = SpeechRecognizer.createSpeechRecognizer(activity)
            sr.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    if (sid != sessionGen.get()) return
                    recognizerReady = true
                    cancelWatchdog()
                    scheduleHardTimeout(sid)
                    Log.d(TAG, "System SpeechRecognizer ready")
                }
                override fun onBeginningOfSpeech() {
                    if (sid != sessionGen.get()) return
                    recognizerReady = true
                    cancelWatchdog()
                    scheduleHardTimeout(sid)
                }
                override fun onRmsChanged(rmsdB: Float) {
                    if (sid != sessionGen.get()) return
                    if (!recognizerReady) {
                        recognizerReady = true
                        cancelWatchdog()
                        scheduleHardTimeout(sid)
                    }
                    onRmsLevel(rmsdB)
                }
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {
                    if (sid != sessionGen.get()) return
                    setListening(false)
                    partialSilenceTask?.let { mainHandler.removeCallbacks(it) }
                    partialSilenceTask = null
                    scheduleEndFinalize(sid, 1600L, reportNoMatch = true)
                }
                override fun onError(error: Int) {
                    if (sid != sessionGen.get()) return
                    val partial = lastPartialText
                    sessionGen.incrementAndGet()
                    cancelTimers()
                    setListening(false)
                    destroyRecognizer()
                    abandonAudioFocus()
                    Log.w(TAG, "SpeechRecognizer error=$error ready=$recognizerReady")
                    when (error) {
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> requestMicPermission(micPermissionCode)
                        SpeechRecognizer.ERROR_NO_MATCH,
                        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> {
                            if (partial.isNotBlank()) {
                                runCatching { activity.window.decorView.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP) }
                                onResultText(partial)
                            } else {
                                onErrorMsg(activity.getString(R.string.ai_voice_no_match))
                            }
                        }
                        else -> {
                            val nextSid = sessionGen.incrementAndGet()
                            fallbackToDirectOrIntent(langTag, fallbackRequestCode, nextSid)
                        }
                    }
                }
                override fun onResults(results: Bundle?) {
                    if (sid != sessionGen.get()) return
                    val partial = lastPartialText
                    sessionGen.incrementAndGet()
                    cancelTimers()
                    setListening(false)
                    destroyRecognizer()
                    abandonAudioFocus()
                    val list = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                    val scores = results?.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES)
                    val isVi = langTag.startsWith("vi", ignoreCase = true)
                    val text = YueVietnameseAsrHelper.selectBestCandidate(list, scores, isVi)
                        .ifBlank { partial }
                    if (text.isNotEmpty()) {
                        runCatching { activity.window.decorView.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP) }
                        onResultText(text)
                    } else {
                        onErrorMsg(activity.getString(R.string.ai_voice_no_match))
                    }
                }
                override fun onPartialResults(partialResults: Bundle?) {
                    if (sid != sessionGen.get()) return
                    val raw = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()
                    if (raw.isNotEmpty()) {
                        val norm = YueVietnameseAsrHelper.normalizeVietnameseTranscript(raw)
                        lastPartialText = norm
                        onPartialText(norm)
                        resetPartialSilenceTimer(sid)
                    }
                }
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
            recognizer = sr
            val intent = buildSpeechIntent(langTag, includePartial = true)
            runCatching { activity.window.decorView.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP) }
            setListening(true)
            sr.startListening(intent)

            // Watchdog catches OEM PowerGenie freezing background RecognitionService before onReadyForSpeech
            val wd = Runnable {
                readyWatchdogTask = null
                if (sid != sessionGen.get()) return@Runnable
                if (!recognizerReady && isListening && recordJob?.isActive != true) {
                    Log.w(TAG, "SpeechRecognizer frozen before onReadyForSpeech; switching to direct AudioRecord")
                    preferDirectAudioRecord = true
                    destroyRecognizer()
                    setListening(false)
                    abandonAudioFocus()
                    fallbackToDirectOrIntent(langTag, fallbackRequestCode, sid)
                }
            }
            readyWatchdogTask = wd
            mainHandler.postDelayed(wd, READY_WATCHDOG_MS)
        }.onFailure {
            abandonAudioFocus()
            fallbackToDirectOrIntent(langTag, fallbackRequestCode, sid)
        }
    }

    private fun scheduleHardTimeout(sid: Int) {
        if (hardTimeoutTask != null) return
        val task = Runnable {
            hardTimeoutTask = null
            finalizeFromPartialOrEmpty(sid, reportNoMatch = true)
        }
        hardTimeoutTask = task
        mainHandler.postDelayed(task, 10_000L)
    }

    private fun resetPartialSilenceTimer(sid: Int) {
        partialSilenceTask?.let { mainHandler.removeCallbacks(it) }
        val task = Runnable {
            partialSilenceTask = null
            if (sid != sessionGen.get()) return@Runnable
            runCatching { recognizer?.stopListening() }
            scheduleEndFinalize(sid, 950L, reportNoMatch = false)
        }
        partialSilenceTask = task
        mainHandler.postDelayed(task, 1150L)
    }

    private fun scheduleEndFinalize(sid: Int, delayMs: Long, reportNoMatch: Boolean) {
        endFinalizeTask?.let { mainHandler.removeCallbacks(it) }
        val task = Runnable {
            endFinalizeTask = null
            finalizeFromPartialOrEmpty(sid, reportNoMatch)
        }
        endFinalizeTask = task
        mainHandler.postDelayed(task, delayMs)
    }

    private fun finalizeFromPartialOrEmpty(sid: Int, reportNoMatch: Boolean) {
        if (sid != sessionGen.get()) return
        val partial = lastPartialText
        sessionGen.incrementAndGet()
        cancelTimers()
        setListening(false)
        destroyRecognizer()
        abandonAudioFocus()
        if (partial.isNotBlank()) {
            runCatching { activity.window.decorView.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP) }
            onResultText(partial)
        } else if (reportNoMatch) {
            onErrorMsg(activity.getString(R.string.ai_voice_no_match))
        }
    }

    private fun fallbackToDirectOrIntent(langTag: String, fallbackRequestCode: Int, sid: Int) {
        if (sid != sessionGen.get()) return
        if (hasMicPermission() && hasCloudSttKey()) {
            startDirectAudioRecord(langTag, fallbackRequestCode, sid)
        } else {
            launchFallbackIntent(langTag, fallbackRequestCode)
        }
    }

    @SuppressLint("MissingPermission")
    private fun startDirectAudioRecord(langTag: String, fallbackRequestCode: Int, sid: Int) {
        if (!hasMicPermission() || sid != sessionGen.get()) return
        stopDirectRequested = false
        recordJob?.cancel()
        acquireAudioFocus()
        runCatching { activity.window.decorView.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP) }
        setListening(true)

        recordJob = ioScope.launch {
            val minBuf = AudioRecord.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(3200)
            var recorder: AudioRecord? = null
            val pcmOut = ByteArrayOutputStream()
            var hadSpeech = false
            var firstVoiceByteOffset = -1
            var lastVoiceByteOffset = 0
            try {
                recorder = AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf * 2
                )
                if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                    mainHandler.post {
                        if (sid == sessionGen.get()) {
                            setListening(false)
                            abandonAudioFocus()
                            launchFallbackIntent(langTag, fallbackRequestCode)
                        }
                    }
                    return@launch
                }
                recorder.startRecording()
                Log.d(TAG, "Direct AudioRecord started (16kHz PCM)")

                val frame = ShortArray(800) // ~50ms chunks at 16kHz
                val byteBuf = ByteArray(frame.size * 2)
                val startMs = System.currentTimeMillis()
                var lastVoiceMs = startMs
                var noiseFloor = 220.0
                var peakSpeechRms = 0.0
                var chunkCount = 0
                var voiceChunks = 0

                while (!stopDirectRequested && sid == sessionGen.get() && !activity.isFinishing && !activity.isDestroyed) {
                    val readCount = recorder.read(frame, 0, frame.size)
                    if (readCount <= 0) continue
                    var sumSq = 0.0
                    for (i in 0 until readCount) {
                        val s = frame[i].toInt()
                        sumSq += (s * s).toDouble()
                        byteBuf[i * 2] = (s and 0xFF).toByte()
                        byteBuf[i * 2 + 1] = ((s ushr 8) and 0xFF).toByte()
                    }
                    pcmOut.write(byteBuf, 0, readCount * 2)
                    val rms = sqrt(sumSq / readCount)
                    chunkCount++
                    if (chunkCount <= 4 && !hadSpeech) {
                        noiseFloor = (noiseFloor * 0.6 + rms * 0.4).coerceIn(120.0, 650.0)
                    }
                    val rmsDb = (10.0 * log10((rms / 32768.0).coerceAtLeast(1e-5)) + 42.0).toFloat().coerceIn(-2f, 12f)
                    mainHandler.post { if (sid == sessionGen.get()) onRmsLevel(rmsDb) }

                    val now = System.currentTimeMillis()
                    val startThresh = (noiseFloor * 1.75).coerceAtLeast(300.0)
                    val holdThresh = maxOf(noiseFloor * 1.85, peakSpeechRms * 0.28, 300.0)
                    val isSpeechFrame = rms > (if (hadSpeech) holdThresh else startThresh)
                    if (isSpeechFrame) {
                        if (rms > peakSpeechRms) peakSpeechRms = rms
                        if (firstVoiceByteOffset < 0) {
                            firstVoiceByteOffset = (pcmOut.size() - readCount * 2).coerceAtLeast(0)
                        }
                        lastVoiceByteOffset = pcmOut.size()
                        voiceChunks++
                        if (voiceChunks >= 2) hadSpeech = true
                        lastVoiceMs = now
                    } else if (!hadSpeech) {
                        noiseFloor = (noiseFloor * 0.88 + rms * 0.12).coerceIn(120.0, 650.0)
                    }
                    val elapsed = now - startMs
                    if (hadSpeech && now - lastVoiceMs >= 650L && elapsed >= 700L) break
                    if (!hadSpeech && elapsed >= 4200L) break
                    if (elapsed >= 12000L) break
                }
            } catch (e: Exception) {
                Log.w(TAG, "AudioRecord error: ${e.message}")
            } finally {
                runCatching { recorder?.stop() }
                runCatching { recorder?.release() }
                abandonAudioFocus()
                mainHandler.post {
                    if (sid == sessionGen.get()) {
                        recordJob = null
                        setListening(false)
                    }
                }
            }

            if (sid != sessionGen.get()) return@launch
            if (!hadSpeech || pcmOut.size() < 3200) {
                mainHandler.post {
                    if (sid == sessionGen.get()) onErrorMsg(activity.getString(R.string.ai_voice_no_match))
                }
                return@launch
            }

            val rawPcm = pcmOut.toByteArray()
            val trimmedPcm = if (firstVoiceByteOffset >= 0 && lastVoiceByteOffset > firstVoiceByteOffset) {
                val padBytes = 8000 // ~250ms at 16kHz 16-bit mono
                val trimStart = ((firstVoiceByteOffset - padBytes).coerceIn(0, rawPcm.size)) and 1.inv()
                val trimEnd = ((lastVoiceByteOffset + padBytes).coerceIn(trimStart, rawPcm.size)) and 1.inv()
                if (trimEnd - trimStart >= 3200) rawPcm.copyOfRange(trimStart, trimEnd) else rawPcm
            } else {
                rawPcm
            }
            val normalizedPcm = YueVietnameseAsrHelper.normalizePcm16(trimmedPcm)
            val wav = encodeWav(normalizedPcm)
            val rawTranscript = runCatching { YueAiClient.transcribeAudio(activity, wav, langTag) }.getOrDefault("")
            val transcript = YueVietnameseAsrHelper.sanitizeCloudTranscript(rawTranscript)
            mainHandler.post {
                if (sid != sessionGen.get()) return@post
                if (transcript.isNotBlank()) {
                    runCatching { activity.window.decorView.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP) }
                    onResultText(transcript)
                } else {
                    onErrorMsg(activity.getString(R.string.ai_voice_no_match))
                }
            }
        }
    }

    private fun encodeWav(pcm: ByteArray): ByteArray {
        val totalLen = 44 + pcm.size
        val dataLen = pcm.size
        val riffLen = 36 + dataLen
        val byteRate = SAMPLE_RATE * 2
        val out = ByteArrayOutputStream(totalLen)
        out.write("RIFF".toByteArray(Charsets.US_ASCII))
        out.write(intLe(riffLen))
        out.write("WAVEfmt ".toByteArray(Charsets.US_ASCII))
        out.write(intLe(16))
        out.write(shortLe(1))
        out.write(shortLe(1))
        out.write(intLe(SAMPLE_RATE))
        out.write(intLe(byteRate))
        out.write(shortLe(2))
        out.write(shortLe(16))
        out.write("data".toByteArray(Charsets.US_ASCII))
        out.write(intLe(dataLen))
        out.write(pcm)
        return out.toByteArray()
    }

    private fun intLe(v: Int): ByteArray = byteArrayOf(
        (v and 0xFF).toByte(),
        ((v ushr 8) and 0xFF).toByte(),
        ((v ushr 16) and 0xFF).toByte(),
        ((v ushr 24) and 0xFF).toByte()
    )

    private fun shortLe(v: Int): ByteArray = byteArrayOf(
        (v and 0xFF).toByte(),
        ((v ushr 8) and 0xFF).toByte()
    )

    fun stop() {
        sessionGen.incrementAndGet()
        cancelTimers()
        stopDirectRequested = true
        setListening(false)
        runCatching { recognizer?.stopListening() }
        abandonAudioFocus()
    }

    fun handleActivityResult(requestCode: Int, expectedCode: Int, resultCode: Int, data: Intent?): Boolean {
        if (requestCode != expectedCode) return false
        if (resultCode == Activity.RESULT_OK) {
            val list = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS).orEmpty()
            val isVi = YueLocaleHelper.activeLanguageCode(activity) == YueLocaleHelper.LANG_VI
            val text = YueVietnameseAsrHelper.selectBestCandidate(list, null, isVi)
            if (text.isNotEmpty()) onResultText(text)
        }
        return true
    }

    fun release() {
        sessionGen.incrementAndGet()
        cancelTimers()
        stopDirectRequested = true
        recordJob?.cancel()
        recordJob = null
        setListening(false)
        destroyRecognizer()
        abandonAudioFocus()
    }

    private fun cancelTimers() {
        pendingStartTask?.let { mainHandler.removeCallbacks(it) }
        pendingStartTask = null
        cancelWatchdog()
        partialSilenceTask?.let { mainHandler.removeCallbacks(it) }
        partialSilenceTask = null
        endFinalizeTask?.let { mainHandler.removeCallbacks(it) }
        endFinalizeTask = null
        hardTimeoutTask?.let { mainHandler.removeCallbacks(it) }
        hardTimeoutTask = null
    }

    private fun cancelWatchdog() {
        readyWatchdogTask?.let { mainHandler.removeCallbacks(it) }
        readyWatchdogTask = null
    }

    private fun destroyRecognizer() {
        runCatching { recognizer?.cancel() }
        runCatching { recognizer?.destroy() }
        recognizer = null
    }

    @Suppress("DEPRECATION")
    private fun acquireAudioFocus() {
        val am = activity.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANT)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .build()
            focusRequest = req
            am.requestAudioFocus(req)
        } else {
            am.requestAudioFocus(null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
        }
    }

    @Suppress("DEPRECATION")
    private fun abandonAudioFocus() {
        val am = activity.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focusRequest?.let { runCatching { am.abandonAudioFocusRequest(it) } }
            focusRequest = null
        } else {
            runCatching { am.abandonAudioFocus(null) }
        }
    }

    private fun buildSpeechIntent(langTag: String, includePartial: Boolean): Intent =
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, langTag)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, langTag)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            if (includePartial) {
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, activity.packageName)
            }
            if (Build.VERSION.SDK_INT >= 33 && langTag.startsWith("vi", ignoreCase = true)) {
                putStringArrayListExtra(RecognizerIntent.EXTRA_BIASING_STRINGS, YueVietnameseAsrHelper.BIASING_STRINGS)
            }
        }

    private fun launchFallbackIntent(langTag: String, requestCode: Int) {
        val intent = buildSpeechIntent(langTag, includePartial = false)
        if (intent.resolveActivity(activity.packageManager) != null) {
            @Suppress("DEPRECATION")
            activity.startActivityForResult(intent, requestCode)
        } else {
            onErrorMsg(activity.getString(R.string.ai_voice_unavailable))
        }
    }

    private fun setListening(active: Boolean) {
        if (isListening != active) {
            isListening = active
            onListeningChanged(active)
        }
    }
}
