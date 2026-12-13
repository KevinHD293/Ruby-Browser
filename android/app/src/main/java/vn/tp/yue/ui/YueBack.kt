package vn.tp.yue.ui

import android.app.Activity
import android.app.Dialog
import android.os.Build
import android.window.BackEvent
import android.window.OnBackAnimationCallback
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher

/**
 * Predictive back for plain Activities and Dialogs (no AndroidX), Android 13+.
 *
 * The callback is only registered while the screen has something of its own to go back to
 * ([Handler.canHandle]); otherwise none is registered, so Android plays its own predictive
 * animation (back to home / to the previous screen). Call [Registration.refresh] whenever that
 * answer may change. Below Android 13 the old onBackPressed path keeps working unchanged.
 */
object YueBack {

    interface Handler {
        fun canHandle(): Boolean
        /** Finger went down on [fromLeftEdge] side (Android 14+ only). */
        fun onStart(fromLeftEdge: Boolean) {}
        /** 0..1 as the back swipe advances (Android 14+ only). */
        fun onProgress(progress: Float) {}
        fun onCancel() {}
        /** Back committed (swipe released past the threshold, or a back key press). */
        fun onBack()
    }

    class Registration internal constructor(
        private val dispatcher: () -> OnBackInvokedDispatcher?,
        private val handler: Handler
    ) {
        private var registered = false
        private val callback: Any? = when {
            Build.VERSION.SDK_INT >= 34 -> object : OnBackAnimationCallback {
                override fun onBackStarted(backEvent: BackEvent) {
                    handler.onStart(backEvent.swipeEdge == BackEvent.EDGE_LEFT)
                }
                override fun onBackProgressed(backEvent: BackEvent) {
                    handler.onProgress(backEvent.progress)
                }
                override fun onBackCancelled() = handler.onCancel()
                override fun onBackInvoked() {
                    handler.onBack()
                    refresh()
                }
            }
            Build.VERSION.SDK_INT >= 33 -> OnBackInvokedCallback {
                handler.onBack()
                refresh()
            }
            else -> null
        }

        fun refresh() {
            if (Build.VERSION.SDK_INT < 33) return
            val want = runCatching { handler.canHandle() }.getOrDefault(false)
            if (want == registered) return
            val d = dispatcher() ?: return
            val cb = callback as? OnBackInvokedCallback ?: return
            if (want) d.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, cb)
            else d.unregisterOnBackInvokedCallback(cb)
            registered = want
        }

        fun release() {
            if (Build.VERSION.SDK_INT < 33 || !registered) return
            val cb = callback as? OnBackInvokedCallback ?: return
            runCatching { dispatcher()?.unregisterOnBackInvokedCallback(cb) }
            registered = false
        }
    }

    fun register(activity: Activity, handler: Handler): Registration =
        Registration({ if (Build.VERSION.SDK_INT >= 33) activity.onBackInvokedDispatcher else null }, handler)
            .also { it.refresh() }

    fun register(dialog: Dialog, handler: Handler): Registration =
        Registration({ if (Build.VERSION.SDK_INT >= 33) dialog.onBackInvokedDispatcher else null }, handler)
            .also { it.refresh() }
}
