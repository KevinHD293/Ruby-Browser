package vn.tp.yue.car

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import vn.tp.yue.R
import vn.tp.yue.data.YuePrefsClient
import vn.tp.yue.ui.YueIcons
import vn.tp.yue.ui.YueTheme

/**
 * Android Auto / Automotive head-unit entry point.
 *
 * Single-tab, car-optimized WebView surfaced to Android Auto through the
 * parked-app manifest declarations (appCategory=game + CAR_LAUNCHER +
 * automotive_app_desc). AA locks interactive use while the vehicle is moving;
 * a manual "Passenger mode" toggle lets a passenger keep using it (same model
 * as CarWeb). Driving state is approximated with GPS speed because the head
 * unit does not expose UX restrictions to plain activities.
 */
class YueCarActivity : Activity() {

    private lateinit var palette: YueTheme.Palette
    private lateinit var webView: WebView
    private lateinit var urlField: EditText
    private lateinit var backBtn: ImageView
    private lateinit var fwdBtn: ImageView
    private lateinit var reloadBtn: ImageView
    private lateinit var passengerBtn: ImageView
    private lateinit var drivingOverlay: View
    private lateinit var rootView: ViewGroup

    private var passengerMode = false
    private var driving = false
    private var fastFixCount = 0
    private var locationManager: LocationManager? = null
    private var fullscreenView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null

    private val playerGuardJs: String by lazy {
        try {
            assets.open("js/player_guard.js").bufferedReader().use { it.readText() }
        } catch (_: Exception) {
            ""
        }
    }

    private val ytAdShieldJs: String by lazy {
        try {
            assets.open("js/yt_ad_shield.js").bufferedReader().use { it.readText() }
        } catch (_: Exception) {
            ""
        }
    }

    private val locationListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            // ~16 km/h sustained for 3 fixes (~3s) counts as driving.
            if (location.hasSpeed() && location.speed >= 4.5f) {
                fastFixCount++
            } else {
                fastFixCount = 0
            }
            val nowDriving = fastFixCount >= 3
            if (nowDriving != driving) {
                driving = nowDriving
                runOnUiThread { applyDrivingState() }
            }
        }

        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) {}
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        palette = YueTheme.resolve(this, false)
        passengerMode = YuePrefsClient.getBool(this, YuePrefsClient.KEY_CAR_PASSENGER_MODE, false)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        buildUi()
        setupWebView()
        webView.loadUrl("https://www.youtube.com")
    }

    @SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(palette.pillBg)
        }
        rootView = root

        val content = FrameLayout(this)
        webView = WebView(this)
        content.addView(webView, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        drivingOverlay = buildDrivingOverlay()
        content.addView(drivingOverlay, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        root.addView(content, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        root.addView(buildDock(), LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, YueTheme.dp(this, 58f)))
        setContentView(root)
        applyDrivingState()
    }

    private fun iconBtn(path: String, desc: String, onClick: () -> Unit): ImageView {
        return ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(this@YueCarActivity, path, palette.textPrimary, 22f))
            contentDescription = desc
            background = YueTheme.ripple(this@YueCarActivity, Color.TRANSPARENT, 12f, palette.isDark)
            setPadding(YueTheme.dp(this@YueCarActivity, 10f), 0, YueTheme.dp(this@YueCarActivity, 10f), 0)
            setOnClickListener { onClick() }
        }
    }

    private fun buildDock(): View {
        val dock = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(YueTheme.settingsCard(palette))
            setPadding(YueTheme.dp(this@YueCarActivity, 8f), YueTheme.dp(this@YueCarActivity, 6f),
                YueTheme.dp(this@YueCarActivity, 8f), YueTheme.dp(this@YueCarActivity, 6f))
        }

        backBtn = iconBtn(YueIcons.BACK, getString(R.string.car_back)) { webView.goBack() }
        fwdBtn = iconBtn(YueIcons.FORWARD, getString(R.string.car_forward)) { webView.goForward() }
        reloadBtn = iconBtn(YueIcons.RELOAD, getString(R.string.car_reload)) { webView.reload() }
        val homeBtn = iconBtn(YueIcons.HOME, getString(R.string.car_home)) {
            urlField.setText("")
            webView.loadUrl("https://www.youtube.com")
        }
        passengerBtn = iconBtn(YueIcons.PERSON, getString(R.string.car_passenger_mode)) {
            togglePassengerMode()
        }

        listOf(backBtn, fwdBtn, reloadBtn, homeBtn).forEach {
            dock.addView(it, LinearLayout.LayoutParams(
                YueTheme.dp(this, 44f), YueTheme.dp(this, 44f)))
        }

        urlField = EditText(this).apply {
            hint = getString(R.string.car_url_hint)
            setHintTextColor(palette.textSecondary)
            setTextColor(palette.textPrimary)
            textSize = 13f
            inputType = InputType.TYPE_TEXT_VARIATION_URI or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_GO
            background = YueTheme.rounded(palette.pillBg, 18f, this@YueCarActivity)
            setPadding(YueTheme.dp(this@YueCarActivity, 14f), 0, YueTheme.dp(this@YueCarActivity, 14f), 0)
            layoutParams = LinearLayout.LayoutParams(0, YueTheme.dp(this@YueCarActivity, 40f), 1f).apply {
                marginStart = YueTheme.dp(this@YueCarActivity, 8f)
                marginEnd = YueTheme.dp(this@YueCarActivity, 8f)
            }
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_GO) {
                    loadTypedUrl()
                    clearFocus()
                    true
                } else false
            }
        }
        dock.addView(urlField)

        dock.addView(passengerBtn, LinearLayout.LayoutParams(
            YueTheme.dp(this, 44f), YueTheme.dp(this, 44f)))
        refreshPassengerBtn()
        return dock
    }

    private fun buildDrivingOverlay(): View {
        val overlay = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(0xF20B0B0F.toInt())
            visibility = View.GONE
            isClickable = true
        }
        overlay.addView(YueTheme.text(this, getString(R.string.car_driving_title), 20f,
            palette.textPrimary, medium = true))
        overlay.addView(YueTheme.text(this, getString(R.string.car_driving_body), 14f,
            palette.textSecondary).apply {
            gravity = Gravity.CENTER
            setPadding(0, YueTheme.dp(this@YueCarActivity, 10f), 0, YueTheme.dp(this@YueCarActivity, 18f))
        })
        overlay.addView(TextView(this).apply {
            text = getString(R.string.car_enable_passenger)
            textSize = 15f
            setTextColor(YueTheme.onAccent(palette))
            gravity = Gravity.CENTER
            background = YueTheme.ripple(this@YueCarActivity, palette.accent, 14f, palette.isDark)
            setPadding(YueTheme.dp(this@YueCarActivity, 22f), YueTheme.dp(this@YueCarActivity, 11f),
                YueTheme.dp(this@YueCarActivity, 22f), YueTheme.dp(this@YueCarActivity, 11f))
            setOnClickListener {
                YuePrefsClient.putBool(this@YueCarActivity, YuePrefsClient.KEY_CAR_PASSENGER_MODE, true)
                passengerMode = true
                refreshPassengerBtn()
                applyDrivingState()
            }
        })
        return overlay
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun setupWebView() {
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = true
            mediaPlaybackRequiresUserGesture = false
            loadWithOverviewMode = true
            useWideViewPort = true
            builtInZoomControls = false
            displayZoomControls = false
            javaScriptCanOpenWindowsAutomatically = true
        }
        webView.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url ?: return false
                if (url.scheme == "http" || url.scheme == "https") return false
                return try {
                    startActivity(Intent(Intent.ACTION_VIEW, url))
                    true
                } catch (_: Exception) {
                    false
                }
            }

        }
        if (playerGuardJs.isNotEmpty()) {
            try {
                androidx.webkit.WebViewCompat.addDocumentStartJavaScript(
                    webView,
                    vn.tp.yue.core.YuePageGuard.wrap("window.__yueInitBgPlay=false;\n$playerGuardJs"),
                    setOf("*"))
            } catch (_: RuntimeException) {}
        }
        if (ytAdShieldJs.isNotEmpty()) {
            try {
                androidx.webkit.WebViewCompat.addDocumentStartJavaScript(
                    webView, ytAdShieldJs,
                    setOf("https://m.youtube.com", "https://www.youtube.com",
                        "https://youtube.com", "https://music.youtube.com"))
            } catch (_: RuntimeException) {}
        }
        webView.webChromeClient = object : WebChromeClient() {
            override fun onShowCustomView(view: View, callback: CustomViewCallback) {
                if (fullscreenView != null) {
                    callback.onCustomViewHidden()
                    return
                }
                fullscreenView = view
                customViewCallback = callback
                rootView.addView(view, ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                view.bringToFront()
            }

            override fun onHideCustomView() {
                hideFullscreen()
            }
        }
    }

    private fun loadTypedUrl() {
        val raw = urlField.text?.toString()?.trim().orEmpty()
        if (raw.isEmpty()) return
        val url = when {
            raw.startsWith("http://") || raw.startsWith("https://") -> raw
            raw.contains(".") && !raw.contains(" ") -> "https://$raw"
            else -> "https://www.google.com/search?q=" + Uri.encode(raw)
        }
        urlField.setText("")
        webView.loadUrl(url)
    }

    private fun togglePassengerMode() {
        passengerMode = !passengerMode
        YuePrefsClient.putBool(this, YuePrefsClient.KEY_CAR_PASSENGER_MODE, passengerMode)
        refreshPassengerBtn()
        applyDrivingState()
    }

    private fun refreshPassengerBtn() {
        val color = if (passengerMode) palette.accent else palette.textPrimary
        passengerBtn.setImageDrawable(
            YueIcons.stroke(this, YueIcons.PERSON, color, 22f))
        passengerBtn.alpha = if (passengerMode) 1f else 0.55f
    }

    private fun applyDrivingState() {
        val blocked = driving && !passengerMode
        drivingOverlay.visibility = if (blocked) View.VISIBLE else View.GONE
        if (blocked) pauseAllMedia()
    }

    private fun pauseAllMedia() {
        webView.evaluateJavascript(
            "document.querySelectorAll('video').forEach(function(v){try{v.pause()}catch(e){}});" +
                "document.querySelectorAll('audio').forEach(function(a){try{a.pause()}catch(e){}});",
            null)
    }

    private fun startLocationWatch() {
        val lm = getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return
        locationManager = lm
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION)
            != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION), 1)
            return
        }
        try {
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000L, 0f, locationListener)
            lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 3000L, 0f, locationListener)
        } catch (_: SecurityException) {
        } catch (_: IllegalArgumentException) {
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>,
                                           grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 1 && grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            startLocationWatch()
        }
    }

    override fun onResume() {
        super.onResume()
        passengerMode = YuePrefsClient.getBool(this, YuePrefsClient.KEY_CAR_PASSENGER_MODE, false)
        refreshPassengerBtn()
        startLocationWatch()
    }

    override fun onPause() {
        super.onPause()
        locationManager?.removeUpdates(locationListener)
    }

    override fun onBackPressed() {
        if (fullscreenView != null) {
            hideFullscreen()
            return
        }
        if (webView.canGoBack()) webView.goBack() else super.onBackPressed()
    }

    private fun hideFullscreen() {
        fullscreenView?.let { rootView.removeView(it) }
        customViewCallback?.onCustomViewHidden()
        fullscreenView = null
        customViewCallback = null
    }

    override fun onDestroy() {
        locationManager?.removeUpdates(locationListener)
        webView.stopLoading()
        webView.webChromeClient = null
        webView.destroy()
        super.onDestroy()
    }
}
