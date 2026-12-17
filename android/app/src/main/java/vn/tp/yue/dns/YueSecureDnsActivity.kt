package vn.tp.yue.dns

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.LinearLayout
import vn.tp.yue.R
import vn.tp.yue.core.WindowInsetsControllerCompat
import vn.tp.yue.ui.YueLocaleHelper
import vn.tp.yue.ui.YueTheme

/**
 * Fullscreen Secure DNS (DoH/DoT IPv4+IPv6) Settings shell for standalone entry points.
 * Delegates rendering to [YueSecureDnsPage] so [vn.tp.yue.ui.YueSettingsActivity] shares the exact same UI.
 */
class YueSecureDnsActivity : Activity() {

    private lateinit var palette: YueTheme.Palette
    private lateinit var page: YueSecureDnsPage

    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(YueLocaleHelper.wrap(newBase))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        palette = YueTheme.resolve(this, false)
        YueTheme.applySystemBars(this, palette)

        val canvasBg = YueTheme.settingsCanvas(palette)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(canvasBg)
        }
        WindowInsetsControllerCompat.applySystemInsets(root, applyTop = true, applyBottom = true)

        root.addView(YueTheme.buildPageHeader(this, palette, getString(R.string.secure_dns), { finish() }))

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val hPad = YueTheme.dp(this@YueSecureDnsActivity, 16f)
            setPadding(hPad, YueTheme.dp(this@YueSecureDnsActivity, 4f), hPad, YueTheme.dp(this@YueSecureDnsActivity, 24f))
        }
        root.addView(YueTheme.createScrollView(this, body, maxWidthDp = 680f), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)

        page = YueSecureDnsPage(this, palette, body)
        page.render()
    }

    override fun onResume() {
        super.onResume()
        val live = YueTheme.resolve(this, false)
        if (live != palette) {
            recreate()
            return
        }
        YueTheme.applySystemBars(this, palette)
        if (::page.isInitialized) page.onResume()
    }

    override fun onPause() {
        if (::page.isInitialized) page.onPause()
        super.onPause()
    }

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        val live = YueTheme.resolve(this, false, newConfig.uiMode)
        if (live != palette) recreate()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (::page.isInitialized) page.handleActivityResult(requestCode, resultCode, data)
    }
}
