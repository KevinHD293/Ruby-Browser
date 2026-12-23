package vn.tp.yue.car

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager

/**
 * Parked-app entry for newer Android Auto / Android Automotive head units
 * (manifest: appCategory=game + CAR_LAUNCHER). Hosts [YueCarScreen].
 */
class YueCarActivity : Activity() {

    private lateinit var screen: YueCarScreen

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        screen = YueCarScreen(this).apply {
            onOpenExternal = { uri ->
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, uri))
                } catch (_: Exception) {
                }
            }
        }
        setContentView(screen)
    }

    override fun onResume() {
        super.onResume()
        screen.onResume()
    }

    override fun onPause() {
        screen.onPause()
        super.onPause()
    }

    override fun onBackPressed() {
        if (screen.isFullscreen()) {
            screen.hideFullscreen()
            return
        }
        if (!screen.goBack()) super.onBackPressed()
    }

    override fun onDestroy() {
        screen.destroy()
        super.onDestroy()
    }
}
