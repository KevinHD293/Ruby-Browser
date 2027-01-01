package vn.tp.yue.car

import android.os.Bundle
import com.google.android.apps.auto.sdk.CarActivity
import com.google.android.gms.car.input.InputManager

/**
 * Legacy Android Auto projection entry (pre-Car-App-Library "old school" path,
 * same mechanism as CarWeb/AABrowser). Hosted by [YueCarService] on head units
 * that still accept CATEGORY_PROJECTION services — e.g. older AA builds.
 */
class YueCarActivityAuto : CarActivity() {

    private lateinit var screen: YueCarScreen

    override fun onCreate(bundle: Bundle?) {
        super.onCreate(bundle)
        screen = YueCarScreen(this, carInputManager())
        setContentView(screen)
    }

    /**
     * The phone IME cannot render on the virtual display hosting this CarActivity,
     * so text input must go through the car projection's own InputManager —
     * exposed (obfuscated) as CarActivity's superclass method.
     */
    private fun carInputManager(): InputManager? = try {
        (this as com.google.android.gms.car.c).a()
    } catch (_: Throwable) {
        null
    }

    override fun onStart() {
        super.onStart()
        screen.onResume()
    }

    override fun onPause() {
        screen.onPause()
        super.onPause()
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
