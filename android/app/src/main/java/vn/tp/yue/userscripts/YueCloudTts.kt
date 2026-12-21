package vn.tp.yue.userscripts

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import vn.tp.yue.ui.YueLocaleHelper
import org.json.JSONObject
import java.io.File
import java.lang.ref.WeakReference
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicLong

/**
 * Free cloud TTS middle tier for the GM_tts chain (ported from upstream YueAiVoiceEngine):
 * Google Translate `translate_tts` — no API key, no token cost — used when the Edge Neural
 * engine stalls or fails, before falling back to the on-device Android TTS engine.
 *
 * Speaks through [MediaPlayer] and reports the same `__yueGmRuntime.onTtsEvent`
 * (start/done/error) contract as [YueEdgeTts] so userscripts need no changes.
 * Word-timing events are not produced (the endpoint has none); scripts already tolerate that.
 */
object YueCloudTts {

    private val main = Handler(Looper.getMainLooper())
    private val uidCounter = AtomicLong()

    @Volatile private var activeUid: String = ""
    @Volatile private var player: MediaPlayer? = null
    @Volatile private var worker: Thread? = null
    @Volatile private var activeRef: WeakReference<WebView>? = null

    private val VIET_RE = Regex("[àáạảãâầấậẩẫăằắặẳẵèéẹẻẽêềếệểễìíịỉĩòóọỏõôồốộổỗơờớợởỡùúụủũưừứựửữỳýỵỷỹđÀÁẠẢÃÂẦẤẬẨẪĂẰẮẶẲẴÈÉẸẺẼÊỀẾỆỂỄÌÍỊỈĨÒÓỌỎÕÔỒỐỘỔỖƠỜỚỢỞỠÙÚỤỦŨƯỪỨỰỬỮỲÝỴỶỸĐ]")
    private val CJK_RE = Regex("[\\u4E00-\\u9FFF]")
    private val EN_WORDS_RE = Regex("^[A-Za-z0-9\\s.,!?'\"\\-:;/()]+$")

    fun isSpeaking(): Boolean = activeUid.isNotEmpty()

    fun stop(tabId: Int = -1) {
        val uid = activeUid
        if (uid.isEmpty()) return
        activeUid = ""
        val ref = activeRef
        activeRef = null
        runCatching { player?.stop() }
        runCatching { worker?.interrupt() }
        dispatch(ref?.get(), uid, "done", "")
    }

    /**
     * Speaks [text] chunk-by-chunk through translate_tts. [uid] is the utterance id the
     * userscript tracks; events are dispatched to [wv]. On total failure returns false so
     * the caller can fall back to the device TTS engine.
     */
    fun speak(ctx: Context, wv: WebView?, text: String, rate: Float, pitch: Float, uid: String, onFinished: (ok: Boolean) -> Unit) {
        val appCtx = ctx.applicationContext
        val clean = text.trim()
        if (clean.isEmpty()) {
            dispatch(wv, uid, "done", "")
            onFinished(true)
            return
        }
        stopInternal()
        val localUid = "cloud_${uidCounter.incrementAndGet()}"
        activeUid = localUid
        activeRef = WeakReference(wv)
        YueTtsController.acquireFocus(appCtx)
        val chunks = splitForCloudTts(clean)
        val lang = pickCloudLang(appCtx, clean)
        if (chunks.isEmpty()) {
            activeUid = ""
            onFinished(false)
            return
        }
        val ref = WeakReference(wv)
        worker = Thread({
            var allOk = true
            for (idx in chunks.indices) {
                if (activeUid != localUid || Thread.currentThread().isInterrupted) {
                    allOk = false
                    break
                }
                val chunk = chunks[idx]
                val tmpFile = File(appCtx.cacheDir, "ruby_tts_${localUid}_$idx.mp3")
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
                    if (tmpFile.length() < 256L || activeUid != localUid || Thread.currentThread().isInterrupted) {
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
                    if (activeUid != localUid || Thread.currentThread().isInterrupted) {
                        allOk = false
                        break
                    }
                    player = mp
                    if (idx == 0) dispatch(ref.get(), uid, "start", "")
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
                    if (player === mp) player = null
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
                if (activeUid != localUid) return@post
                activeUid = ""
                activeRef = null
                if (allOk) {
                    dispatch(ref.get(), uid, "done", "")
                }
                YueTtsController.releaseFocusIfIdle()
                onFinished(allOk)
            }
        }, "RubyCloudTts").apply { isDaemon = true }
        worker?.start()
    }

    private fun stopInternal() {
        val uid = activeUid
        activeUid = ""
        val ref = activeRef
        activeRef = null
        runCatching { player?.stop() }
        runCatching { worker?.interrupt() }
        if (uid.isNotEmpty()) dispatch(ref?.get(), uid, "done", "")
    }

    internal fun shouldSpeakVietnamese(ctx: Context?, text: String): Boolean {
        if (VIET_RE.containsMatchIn(text)) return true
        if (CJK_RE.containsMatchIn(text)) return false
        val appIsVi = ctx?.let { YueLocaleHelper.activeLanguageCode(it) == YueLocaleHelper.LANG_VI } == true
        return appIsVi && !EN_WORDS_RE.matches(text.trim())
    }

    private fun pickCloudLang(ctx: Context, text: String): String = when {
        CJK_RE.containsMatchIn(text) && !VIET_RE.containsMatchIn(text) -> "zh-CN"
        shouldSpeakVietnamese(ctx, text) -> "vi"
        else -> "en"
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
            if (splitAt <= start) splitAt = endLimit
            val part = trimmed.substring(start, splitAt).trim()
            if (part.isNotEmpty()) result.add(part)
            start = splitAt
        }
        return result
    }

    private fun dispatch(wv: WebView?, uid: String, state: String, data: String) {
        if (wv == null) return
        val qId = JSONObject.quote(uid)
        val qState = JSONObject.quote(state)
        val qData = JSONObject.quote(data)
        main.post {
            wv.evaluateJavascript(
                "if(window.__yueGmRuntime && window.__yueGmRuntime.onTtsEvent)window.__yueGmRuntime.onTtsEvent($qId,$qState,$qData);",
                null
            )
        }
    }
}
