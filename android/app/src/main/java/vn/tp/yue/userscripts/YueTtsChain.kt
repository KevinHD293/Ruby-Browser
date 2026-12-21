package vn.tp.yue.userscripts

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import java.lang.ref.WeakReference

/**
 * Three-tier read-aloud chain for the GM_tts "edge" path (ported from upstream
 * YueAiVoiceEngine v1.1.5):
 *
 *   1. Edge Neural TTS (vi-VN-HoaiMyNeural via libyue_core) — best quality, word timings.
 *   2. Free cloud `translate_tts` middle tier ([YueCloudTts]) when Edge stalls >1.6 s
 *      or reports an error — the page keeps the same utterance id, so the switch is
 *      seamless (no error event is forwarded).
 *   3. On-device Android TTS ([YueTtsController]) when the cloud tier also fails.
 *
 * Only one utterance is tracked at a time, matching how userscripts drive GM_tts.
 */
object YueTtsChain {

    private const val EDGE_WATCHDOG_MS = 1600L

    private val main = Handler(Looper.getMainLooper())

    private class Pending(
        val ctx: Context,
        val tabId: Int,
        val wv: WeakReference<WebView>,
        val text: String,
        val voice: String,
        val rate: Float,
        val pitch: Float,
        val lang: String,
        val uid: String
    )

    @Volatile private var pending: Pending? = null
    @Volatile private var edgeStarted = false
    private var watchdog: Runnable? = null
    private var hooksInstalled = false

    fun speakEdge(ctx: Context, tabId: Int, wv: WebView?, text: String, voice: String, rate: Float, pitch: Float, lang: String, uid: String) {
        installHooks()
        cancelWatchdog()
        pending = Pending(ctx.applicationContext, tabId, WeakReference(wv), text, voice, rate, pitch, lang, uid)
        edgeStarted = false
        YueEdgeTts.speak(ctx, tabId, wv, text, voice, rate, pitch, uid)
        val wd = Runnable {
            val p = pending
            if (p != null && p.uid == uid && !edgeStarted && YueEdgeTts.isCurrentUid(uid)) {
                // Edge accepted the job but produced no audio in time — bail to cloud.
                YueEdgeTts.stopIfCurrent(uid)
                goCloud(p)
            }
        }
        watchdog = wd
        main.postDelayed(wd, EDGE_WATCHDOG_MS)
    }

    fun cancel(tabId: Int = -1) {
        cancelWatchdog()
        pending = null
        edgeStarted = false
    }

    private fun installHooks() {
        if (hooksInstalled) return
        hooksInstalled = true
        YueEdgeTts.eventTap = tap@{ uid, state ->
            val p = pending
            if (p == null || p.uid != uid) return@tap
            when (state) {
                "start" -> {
                    edgeStarted = true
                    cancelWatchdog()
                }
                "done" -> {
                    cancelWatchdog()
                    pending = null
                }
            }
        }
        YueEdgeTts.errorInterceptor = intercept@{ uid ->
            val p = pending
            if (p == null || p.uid != uid) return@intercept false
            cancelWatchdog()
            pending = null
            goCloud(p)
            true
        }
    }

    private fun goCloud(p: Pending) {
        YueCloudTts.speak(p.ctx, p.wv.get(), p.text, p.rate, p.pitch, p.uid) { ok ->
            if (!ok) {
                // Cloud tier failed — last resort is the on-device engine.
                YueTtsController.speak(p.ctx, p.tabId, p.wv.get(), p.text, p.rate, p.pitch, p.lang, p.voice, p.uid)
            }
        }
    }

    private fun cancelWatchdog() {
        watchdog?.let { main.removeCallbacks(it) }
        watchdog = null
    }
}
