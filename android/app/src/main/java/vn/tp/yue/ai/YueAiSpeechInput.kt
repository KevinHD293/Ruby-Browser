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
import java.io.ByteArrayOutputStream
import java.util.Locale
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
        private const val READY_WATCHDOG_MS = 650L
    }

    private var recognizer: SpeechRecognizer? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private var pendingStartTask: Runnable? = null
    private var readyWatchdogTask: Runnable? = null
    private var focusRequest: AudioFocusRequest? = null
    private var preferDirectAudioRecord = false
    private var recognizerReady = false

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
        cancelTimers()
        val hadExisting = recognizer != null
        destroyRecognizer()
        val langTag = if (Locale.getDefault().language.equals("vi", ignoreCase = true)) "vi-VN" else "en-US"

        if (preferDirectAudioRecord && hasCloudSttKey()) {
            startDirectAudioRecord(langTag, fallbackRequestCode)
            return
        }

        if (hadExisting) {
            val r = Runnable {
                pendingStartTask = null
                startRecognizerWithWatchdog(langTag, fallbackRequestCode, micPermissionCode)
            }
            pendingStartTask = r
            mainHandler.postDelayed(r, 90L)
        } else {
            startRecognizerWithWatchdog(langTag, fallbackRequestCode, micPermissionCode)
        }
    }

    private fun hasCloudSttKey(): Boolean =
        YueAiKeyStore.hasAnyKey(activity, AiProvider.GROQ) || YueAiKeyStore.hasAnyKey(activity, AiProvider.GEMINI)

    private fun startRecognizerWithWatchdog(langTag: String, fallbackRequestCode: Int, micPermissionCode: Int) {
        if (activity.isFinishing || activity.isDestroyed) return
        if (!SpeechRecognizer.isRecognitionAvailable(activity)) {
            fallbackToDirectOrIntent(langTag, fallbackRequestCode)
            return
        }
        runCatching {
            recognizerReady = false
            acquireAudioFocus()
            val sr = SpeechRecognizer.createSpeechRecognizer(activity)
            sr.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    recognizerReady = true
                    cancelWatchdog()
                    Log.d(TAG, "System SpeechRecognizer ready")
                }
                override fun onBeginningOfSpeech() {
                    recognizerReady = true
                    cancelWatchdog()
                }
                override fun onRmsChanged(rmsdB: Float) {
                    if (!recognizerReady) {
                        recognizerReady = true
                        cancelWatchdog()
                    }
                    onRmsLevel(rmsdB)
                }
                override fun onBufferReceived(buffer: ByteArray?) {}
                override fun onEndOfSpeech() {
                    setListening(false)
                }
                override fun onError(error: Int) {
                    cancelWatchdog()
                    setListening(false)
                    destroyRecognizer()
                    abandonAudioFocus()
                    Log.w(TAG, "SpeechRecognizer error=$error ready=$recognizerReady")
                    when (error) {
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> requestMicPermission(micPermissionCode)
                        SpeechRecognizer.ERROR_NO_MATCH,
                        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> onErrorMsg(activity.getString(R.string.ai_voice_no_match))
                        else -> fallbackToDirectOrIntent(langTag, fallbackRequestCode)
                    }
                }
                override fun onResults(results: Bundle?) {
                    cancelWatchdog()
                    setListening(false)
                    destroyRecognizer()
                    abandonAudioFocus()
                    val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()
                    if (text.isNotEmpty()) {
                        runCatching { activity.window.decorView.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP) }
                        onResultText(text)
                    }
                }
                override fun onPartialResults(partialResults: Bundle?) {
                    val partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()
                    if (partial.isNotEmpty()) onPartialText(partial)
                }
                override fun onEvent(eventType: Int, params: Bundle?) {}
            })
            recognizer = sr
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, langTag)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, activity.packageName)
            }
            runCatching { activity.window.decorView.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP) }
            setListening(true)
            sr.startListening(intent)

            // Watchdog catches OEM PowerGenie freezing background RecognitionService before onReadyForSpeech
            val wd = Runnable {
                readyWatchdogTask = null
                if (!recognizerReady && isListening && recordJob == null) {
                    Log.w(TAG, "SpeechRecognizer frozen before onReadyForSpeech; switching to direct AudioRecord")
                    preferDirectAudioRecord = true
                    destroyRecognizer()
                    setListening(false)
                    abandonAudioFocus()
                    fallbackToDirectOrIntent(langTag, fallbackRequestCode)
                }
            }
            readyWatchdogTask = wd
            mainHandler.postDelayed(wd, READY_WATCHDOG_MS)
        }.onFailure {
            abandonAudioFocus()
            fallbackToDirectOrIntent(langTag, fallbackRequestCode)
        }
    }

    private fun fallbackToDirectOrIntent(langTag: String, fallbackRequestCode: Int) {
        if (hasMicPermission() && hasCloudSttKey()) {
            startDirectAudioRecord(langTag, fallbackRequestCode)
        } else {
            launchFallbackIntent(langTag, fallbackRequestCode)
        }
    }

    @SuppressLint("MissingPermission")
    private fun startDirectAudioRecord(langTag: String, fallbackRequestCode: Int) {
        if (!hasMicPermission()) return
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
                        setListening(false)
                        abandonAudioFocus()
                        launchFallbackIntent(langTag, fallbackRequestCode)
                    }
                    return@launch
                }
                recorder.startRecording()
                Log.d(TAG, "Direct AudioRecord started (16kHz PCM)")

                val frame = ShortArray(800) // ~50ms chunks at 16kHz
                val byteBuf = ByteArray(frame.size * 2)
                val startMs = System.currentTimeMillis()
                var lastVoiceMs = startMs
                var noiseFloor = 260.0
                var chunkCount = 0

                while (!stopDirectRequested && !activity.isFinishing && !activity.isDestroyed) {
                    val readCount = recorder.read(frame, 0, frame.size)
                    if (readCount <= 0) continue
                    var sumSq = 0.0
                    var peak = 0
                    for (i in 0 until readCount) {
                        val s = frame[i].toInt()
                        if (kotlin.math.abs(s) > peak) peak = kotlin.math.abs(s)
                        sumSq += (s * s).toDouble()
                        byteBuf[i * 2] = (s and 0xFF).toByte()
                        byteBuf[i * 2 + 1] = ((s ushr 8) and 0xFF).toByte()
                    }
                    pcmOut.write(byteBuf, 0, readCount * 2)
                    val rms = sqrt(sumSq / readCount)
                    chunkCount++
                    if (chunkCount <= 4 && !hadSpeech) {
                        noiseFloor = (noiseFloor * 0.6 + rms * 0.4).coerceIn(180.0, 900.0)
                    }
                    val rmsDb = (10.0 * log10((rms / 32768.0).coerceAtLeast(1e-5)) + 42.0).toFloat().coerceIn(-2f, 12f)
                    mainHandler.post { onRmsLevel(rmsDb) }

                    val now = System.currentTimeMillis()
                    val speechThreshold = (noiseFloor * 1.9).coerceAtLeast(420.0)
                    if (rms > speechThreshold || peak > 1400) {
                        hadSpeech = true
                        lastVoiceMs = now
                    }
                    val elapsed = now - startMs
                    if (hadSpeech && now - lastVoiceMs >= 850L && elapsed >= 1000L) break
                    if (!hadSpeech && elapsed >= 5500L) break
                    if (elapsed >= 15000L) break
                }
            } catch (e: Exception) {
                Log.w(TAG, "AudioRecord error: ${e.message}")
            } finally {
                runCatching { recorder?.stop() }
                runCatching { recorder?.release() }
                abandonAudioFocus()
                mainHandler.post { setListening(false) }
            }

            if (!hadSpeech || pcmOut.size() < 3200) {
                mainHandler.post { onErrorMsg(activity.getString(R.string.ai_voice_no_match)) }
                return@launch
            }

            val wav = encodeWav(pcmOut.toByteArray())
            val transcript = runCatching { YueAiClient.transcribeAudio(activity, wav, langTag) }.getOrDefault("")
            mainHandler.post {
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
        cancelTimers()
        stopDirectRequested = true
        setListening(false)
        runCatching { recognizer?.stopListening() }
        abandonAudioFocus()
    }

    fun handleActivityResult(requestCode: Int, expectedCode: Int, resultCode: Int, data: Intent?): Boolean {
        if (requestCode != expectedCode) return false
        if (resultCode == Activity.RESULT_OK) {
            val text = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim().orEmpty()
            if (text.isNotEmpty()) onResultText(text)
        }
        return true
    }

    fun release() {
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

    private fun launchFallbackIntent(langTag: String, requestCode: Int) {
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, langTag)
        }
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
