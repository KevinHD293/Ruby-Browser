package vn.tp.yue.shields

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.LinearLayout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import vn.tp.yue.R
import vn.tp.yue.core.WindowInsetsControllerCompat
import vn.tp.yue.ui.YueLocaleHelper
import vn.tp.yue.ui.YueTheme

/**
 * Fullscreen Adblock Shields Manager shell for standalone entry points (Menu / Site Controls).
 * Delegates rendering to [YueShieldsPage] so [vn.tp.yue.ui.YueSettingsActivity] shares the exact same UI.
 */
class YueShieldsActivity : Activity() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var palette: YueTheme.Palette
    private lateinit var bodyCol: LinearLayout
    private lateinit var page: YueShieldsPage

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

        bodyCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val hPad = YueTheme.dp(this@YueShieldsActivity, 16f)
            setPadding(hPad, YueTheme.dp(this@YueShieldsActivity, 4f), hPad, YueTheme.dp(this@YueShieldsActivity, 24f))
        }
        page = YueShieldsPage(this, palette, scope, bodyCol) { setResult(RESULT_OK) }

        root.addView(YueTheme.buildPageHeader(this, palette, getString(R.string.shields), { finish() }, listOf(page.buildHeaderAction())))
        root.addView(YueTheme.createScrollView(this, bodyCol, maxWidthDp = 680f), LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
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

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
