package vn.tp.yue.car

import android.os.Bundle
import com.google.android.apps.auto.sdk.CarActivity

/**
 * Legacy Android Auto projection entry (pre-Car-App-Library "old school" path,
 * same mechanism as CarWeb/AABrowser). Hosted by [YueCarService] on head units
 * that still accept CATEGORY_PROJECTION services — e.g. older AA builds.
 */
class YueCarActivityAuto : CarActivity() {

    private lateinit var screen: YueCarScreen

    override fun onCreate(bundle: Bundle?) {
        super.onCreate(bundle)
        screen = YueCarScreen(this)
        setContentView(screen)
    }

    override fun onStart() {
        super.onStart()
        screen.onResume()
    }

    override fun onStop() {
        screen.onPause()
        super.onStop()
    }

    override fun onDestroy() {
        if (::screen.isInitialized) screen.destroy()
        super.onDestroy()
    }

    override fun onBackPressed() {
        if (screen.isFullscreen()) {
            screen.hideFullscreen()
            return
        }
        if (!screen.goBack()) super.onBackPressed()
    }
}
