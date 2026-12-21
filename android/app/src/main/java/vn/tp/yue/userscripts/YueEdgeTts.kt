package vn.tp.yue.userscripts

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import org.json.JSONArray
import org.json.JSONObject
import vn.tp.yue.nativecore.YueNative
import java.io.File
import java.lang.ref.WeakReference
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt

/**
 * Yue Edge TTS: Microsoft Edge "Read Aloud" voices synthesised by the Rust engine in
 * libyue_core (WebSocket + MP3 decode) and played here with AudioTrack.
 *
 * - A chunk of text becomes a [Clip]: PCM that grows while the service streams it, plus word
 *   timings. The last few clips are kept, so the next paragraph can be prefetched while the
 *   current one plays and pause → resume replays without asking the service again.
 * - Word events are released when the AudioTrack playback head reaches them (real timings
 *   from the service, never estimated).
 * - Nothing read aloud is logged or stored on disk; only the public voice list is cached.
 */
object YueEdgeTts {

    private const val MAX_CLIPS = 3
    private const val ATTEMPTS = 4

    private class Word(val offset: Long, val text: String)

    private class Clip(val key: String) {
        val lock = Object()
        val pcm = ArrayList<ShortArray>()
        var samples = 0L
        var sampleRate = 24_000
        val words = ArrayList<Word>()
        var finished = false
        var error: String? = null
        val taskId = nextTask.incrementAndGet()
        @Volatile var abandoned = false
    }

    private val nextTask = AtomicLong(System.nanoTime() and 0xFFFFFFFL)
    private val synthPool = Executors.newFixedThreadPool(2) { r -> Thread(r, "YueEdgeSynth").apply { isDaemon = true } }
    private val clips = LinkedHashMap<String, Clip>()
    private val main = Handler(Looper.getMainLooper())

    private class Playback(val uid: String, val tabId: Int, val wv: WeakReference<WebView>, val clip: Clip) {
        @Volatile var stopped = false
        var track: AudioTrack? = null
    }

    @Volatile private var current: Playback? = null

    /**
     * Optional hooks for the native fallback chain (Edge → cloud → device TTS):
     * [eventTap] observes lifecycle events (start/done/error) before they reach the page;
     * [errorInterceptor] may claim an "error" event (return true) so the page never sees it
     * and the chain can substitute another engine for the same utterance id.
     */
    @Volatile var eventTap: ((uid: String, state: String) -> Unit)? = null
    @Volatile var errorInterceptor: ((uid: String) -> Boolean)? = null

    fun isAvailable(): Boolean = YueNative.ensureLoaded()

    private fun prosodyRate(rate: Float): String {
        val pct = ((rate.coerceIn(0.4f, 3.0f) - 1f) * 100f).roundToInt().coerceIn(-60, 200)
        return if (pct >= 0) "+$pct%" else "$pct%"
    }

    private fun prosodyPitch(pitch: Float): String {
        val hz = ((pitch.coerceIn(0.5f, 2.0f) - 1f) * 50f).roundToInt().coerceIn(-50, 50)
        return if (hz >= 0) "+${hz}Hz" else "${hz}Hz"
    }

    private fun keyOf(text: String, voice: String, rate: String, pitch: String) = "$voice|$rate|$pitch|$text"

    /** Starts (or reuses) synthesis of one chunk. */
    private fun clipFor(text: String, voice: String, rate: Float, pitch: Float): Clip {
        val r = prosodyRate(rate)
        val p = prosodyPitch(pitch)
        val key = keyOf(text, voice, r, p)
        synchronized(clips) {
            clips[key]?.let { c ->
                if (c.error == null) {
                    clips.remove(key)
                    clips[key] = c // most recently used
                    return c
                }
                clips.remove(key)
            }
            val clip = Clip(key)
            clips[key] = clip
            while (clips.size > MAX_CLIPS) {
                val oldest = clips.entries.first()
                val playing = current?.clip
                if (oldest.value === playing) break
                clips.remove(oldest.key)
                oldest.value.abandoned = true
                YueNative.nativeEdgeCancel(oldest.value.taskId)
            }
            synthPool.execute { synthesize(clip, text, voice, r, p) }
            return clip
        }
    }

    private fun synthesize(clip: Clip, text: String, voice: String, rate: String, pitch: String) {
        val result = try {
            YueNative.nativeEdgeSynthesize(clip.taskId, text, voice, rate, pitch, ATTEMPTS, object : YueNative.EdgeTtsCallback {
                override fun onPcm(samples: ShortArray, sampleRate: Int): Boolean {
                    if (clip.abandoned) return false
                    synchronized(clip.lock) {
                        clip.sampleRate = sampleRate
                        clip.pcm.add(samples)
                        clip.samples += samples.size
                        clip.lock.notifyAll()
                    }
                    return true
                }

                override fun onWord(offsetSamples: Long, durationSamples: Long, text: String) {
                    synchronized(clip.lock) { clip.words.add(Word(offsetSamples, text)) }
                }
            })
        } catch (t: Throwable) {
            "ERR\tinternal\t${t.javaClass.simpleName}"
        }
        synchronized(clip.lock) {
            if (result != "OK") {
                val parts = result.split('\t')
                clip.error = parts.getOrNull(1)?.ifBlank { null } ?: "internal"
            }
            clip.finished = true
            clip.lock.notifyAll()
        }
        if (clip.error != null) {
            synchronized(clips) { if (clips[clip.key] === clip) clips.remove(clip.key) }
        }
    }

    fun prefetch(text: String, voice: String, rate: Float, pitch: Float) {
        val clean = text.trim()
        if (clean.isEmpty() || voice.isBlank() || !isAvailable()) return
        clipFor(clean, voice, rate, pitch)
    }

    fun speak(ctx: Context, tabId: Int, wv: WebView?, text: String, voice: String, rate: Float, pitch: Float, uid: String) {
        val ref = WeakReference<WebView>(wv)
        val clean = text.trim()
        if (clean.isEmpty()) {
            dispatch(ref, uid, "done", "")
            return
        }
        if (!isAvailable()) {
            dispatch(ref, uid, "error", "edge:unavailable")
            return
        }
        stopPlayback()
        val clip = clipFor(clean, voice, rate, pitch)
        val pb = Playback(uid, tabId, ref, clip)
        current = pb
        YueTtsController.acquireFocus(ctx)
        Thread({ play(pb) }, "YueEdgePlay").apply { isDaemon = true }.start()
    }

    private fun play(pb: Playback) {
        val clip = pb.clip
        var track: AudioTrack? = null
        var written = 0L
        var chunkIdx = 0
        var wordIdx = 0
        var started = false
        try {
            while (!pb.stopped) {
                var next: ShortArray? = null
                var done: Boolean
                var err: String?
                synchronized(clip.lock) {
                    if (chunkIdx < clip.pcm.size) next = clip.pcm[chunkIdx]
                    done = clip.finished
                    err = clip.error
                    if (next == null && !done) clip.lock.wait(40)
                }
                val block = next
                if (block != null) {
                    if (track == null) {
                        track = buildTrack(clip.sampleRate)
                        pb.track = track
                        track.play()
                    }
                    if (!started) {
                        started = true
                        dispatch(pb.wv, pb.uid, "start", "")
                    }
                    var off = 0
                    while (off < block.size && !pb.stopped) {
                        val n = minOf(2400, block.size - off)
                        val w = track.write(block, off, n)
                        if (w <= 0) break
                        off += w
                        wordIdx = releaseWords(pb, track, wordIdx)
                    }
                    written += block.size
                    chunkIdx++
                    continue
                }
                if (!done) {
                    if (track != null) wordIdx = releaseWords(pb, track, wordIdx)
                    continue
                }
                if (err != null) {
                    // If part of the chunk arrived, let it finish speaking before reporting.
                    if (written > 0) drain(pb, track, written, wordIdx)
                    finish(pb, track)
                    val suppressed = errorInterceptor?.invoke(pb.uid) == true
                    if (!pb.stopped && !suppressed) dispatch(pb.wv, pb.uid, "error", "edge:$err")
                    return
                }
                drain(pb, track, written, wordIdx)
                finish(pb, track)
                if (!pb.stopped) {
                    if (!started) dispatch(pb.wv, pb.uid, "start", "")
                    dispatch(pb.wv, pb.uid, "done", "")
                }
                return
            }
        } catch (_: InterruptedException) {
        } catch (t: Throwable) {
            if (!pb.stopped && errorInterceptor?.invoke(pb.uid) != true) dispatch(pb.wv, pb.uid, "error", "edge:playback")
        }
        finish(pb, track)
    }

    /** Plays out what is buffered, still releasing word events on time. */
    private fun drain(pb: Playback, track: AudioTrack?, written: Long, startWord: Int) {
        val t = track ?: return
        var wordIdx = startWord
        val deadline = System.currentTimeMillis() + written * 1000L / pb.clip.sampleRate + 2_000L
        while (!pb.stopped && System.currentTimeMillis() < deadline) {
            wordIdx = releaseWords(pb, t, wordIdx)
            if ((t.playbackHeadPosition.toLong() and 0xFFFFFFFFL) >= written) break
            Thread.sleep(30)
        }
    }

    private fun releaseWords(pb: Playback, track: AudioTrack, from: Int): Int {
        val head = track.playbackHeadPosition.toLong() and 0xFFFFFFFFL
        var i = from
        while (true) {
            val w = synchronized(pb.clip.lock) { pb.clip.words.getOrNull(i) } ?: break
            if (w.offset > head) break
            dispatch(pb.wv, pb.uid, "word", w.text)
            i++
        }
        return i
    }

    private fun buildTrack(rate: Int): AudioTrack {
        val min = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val size = maxOf(min * 2, rate / 5 * 2) // ~200 ms
        return AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(rate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(size)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
    }

    private fun finish(pb: Playback, track: AudioTrack?) {
        runCatching { track?.pause() }
        runCatching { track?.flush() }
        runCatching { track?.release() }
        pb.track = null
        if (current === pb) current = null
    }

    private fun stopPlayback() {
        val pb = current ?: return
        pb.stopped = true
        current = null
        runCatching { pb.track?.pause() }
        runCatching { pb.track?.flush() }
    }

    /** Stops playback. Synthesis already under way keeps filling the cache (cheap resume). */
    fun stop(tabId: Int = -1) {
        val pb = current ?: return
        if (tabId > 0 && pb.tabId != tabId) return
        stopPlayback()
    }

    fun isSpeaking(): Boolean = current != null

    fun isCurrentUid(uid: String): Boolean = current?.uid == uid

    /** Stops playback only when [uid] owns the current playback; returns whether it did. */
    fun stopIfCurrent(uid: String): Boolean {
        val pb = current ?: return false
        if (pb.uid != uid) return false
        stopPlayback()
        return true
    }

    // --- Voice list ---

    private const val VOICES_FILE = "edge_voices.json"
    private const val VOICES_TTL_MS = 24L * 60 * 60 * 1000

    fun fetchVoicesAsync(ctx: Context, wv: WebView?, reqId: String) {
        if (wv == null || reqId.isEmpty()) return
        val appCtx = ctx.applicationContext
        val ref = WeakReference<WebView>(wv)
        synthPool.execute {
            val list = runCatching { loadVoices(appCtx) }.getOrNull()
            val payload = list?.toString() ?: "null"
            val qId = JSONObject.quote(reqId)
            main.post {
                ref.get()?.evaluateJavascript(
                    "if(window.__yueGmRuntime && window.__yueGmRuntime.onTtsVoices)window.__yueGmRuntime.onTtsVoices($qId,$payload);",
                    null
                )
            }
        }
    }

    private fun loadVoices(ctx: Context): JSONArray {
        val cache = File(ctx.cacheDir, VOICES_FILE)
        if (cache.isFile && System.currentTimeMillis() - cache.lastModified() < VOICES_TTL_MS) {
            runCatching { return JSONArray(cache.readText()) }
        }
        val fresh = runCatching { downloadVoices() }.getOrNull()
        if (fresh != null && fresh.length() > 0) {
            runCatching { cache.writeText(fresh.toString()) }
            return fresh
        }
        // Offline: an outdated list is better than none.
        if (cache.isFile) runCatching { return JSONArray(cache.readText()) }
        throw IllegalStateException("voice list unavailable")
    }

    private fun downloadVoices(): JSONArray {
        if (!isAvailable()) throw IllegalStateException("native")
        val lines = YueNative.nativeEdgeVoicesRequest().split('\n')
        val conn = URL(lines.first()).openConnection() as HttpURLConnection
        try {
            conn.connectTimeout = 10_000
            conn.readTimeout = 15_000
            for (h in lines.drop(1)) {
                val i = h.indexOf(": ")
                if (i > 0) conn.setRequestProperty(h.substring(0, i), h.substring(i + 2))
            }
            if (conn.responseCode != 200) throw IllegalStateException("HTTP ${conn.responseCode}")
            val raw = JSONArray(conn.inputStream.bufferedReader().use { it.readText() })
            val out = JSONArray()
            for (i in 0 until raw.length()) {
                val v = raw.optJSONObject(i) ?: continue
                val name = v.optString("ShortName")
                if (name.isEmpty()) continue
                out.put(JSONObject().apply {
                    put("name", name)
                    put("lang", v.optString("Locale"))
                    put("gender", v.optString("Gender"))
                    put("label", v.optString("FriendlyName"))
                    put("network", true)
                })
            }
            return out
        } finally {
            conn.disconnect()
        }
    }

    private fun dispatch(ref: WeakReference<WebView>, uid: String, state: String, data: String) {
        if (state != "word") eventTap?.invoke(uid, state)
        val qId = JSONObject.quote(uid)
        val qState = JSONObject.quote(state)
        val qData = JSONObject.quote(data)
        main.post {
            ref.get()?.evaluateJavascript(
                "if(window.__yueGmRuntime && window.__yueGmRuntime.onTtsEvent)window.__yueGmRuntime.onTtsEvent($qId,$qState,$qData);",
                null
            )
            if (state == "done" || state == "error") {
                if (current == null) YueTtsController.releaseFocusIfIdle()
            }
        }
    }
}
