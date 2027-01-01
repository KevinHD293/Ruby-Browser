package vn.tp.yue.car

import android.content.Context
import android.view.View
import android.webkit.WebView

/**
 * WebView that can keep reporting VISIBLE to Chromium while the car activity
 * window is hidden on the head unit.
 *
 * Switching apps on Android Auto hides the projection window, which makes
 * Chromium mark the WebContents hidden and suspend the media pipeline —
 * killing even audio for <video> elements. While car media is playing we keep
 * reporting VISIBLE so the pipeline stays alive; video frames simply have no
 * surface to draw to and are dropped, while audio continues on the car speakers.
 */
class YueCarWebView(context: Context) : WebView(context) {

    @Volatile
    var keepMediaAliveWhenHidden = false

    private var lastVisibility = View.VISIBLE

    override fun onWindowVisibilityChanged(visibility: Int) {
        lastVisibility = visibility
        super.onWindowVisibilityChanged(effectiveVisibility(visibility))
    }

    /** Re-report the current visibility — needed when [keepMediaAliveWhenHidden]
     *  flips while the window is already hidden (no new callback will arrive). */
    fun reassertVisibility() {
        onWindowVisibilityChanged(lastVisibility)
    }

    private fun effectiveVisibility(visibility: Int): Int =
        if (keepMediaAliveWhenHidden && visibility != View.VISIBLE) {
            View.VISIBLE
        } else {
            visibility
        }
}
