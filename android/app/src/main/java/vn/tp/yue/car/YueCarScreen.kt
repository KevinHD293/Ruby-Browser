package vn.tp.yue.car

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.net.Uri
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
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
import vn.tp.yue.R
import vn.tp.yue.data.YuePrefsClient
import vn.tp.yue.ui.YueIcons
import vn.tp.yue.ui.YueTheme

/**
 * Shared car-mode screen: single-tab WebView + dock + driving lock overlay.
 * Used by both the parked-app Activity (newer AA/AAOS) and the legacy
 * CarActivity projection path (older head units).
 */
class YueCarScreen(context: Context) : LinearLayout(context) {

    /** Invoked when the page wants to open a non-http(s) URI (intent://, market://…). */
    var onOpenExternal: ((Uri) -> Unit)? = null

    lateinit var webView: WebView
        private set
    private val palette = YueTheme.resolve(context, false)
    private lateinit var urlField: EditText
    private lateinit var passengerBtn: ImageView
    private lateinit var drivingOverlay: View
    private var rootView: ViewGroup = this
    private var fullscreenView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null
    private var vehicleMoving = false
    private val drivingListener: (Boolean) -> Unit = { moving ->
        vehicleMoving = moving
        applyDrivingState()
    }

    private val playerGuardJs: String by lazy {
        try {
            context.assets.open("js/player_guard.js").bufferedReader().use { it.readText() }
        } catch (_: Exception) {
            ""
        }
    }

    private val ytAdShieldJs: String by lazy {
        try {
            context.assets.open("js/yt_ad_shield.js").bufferedReader().use { it.readText() }
        } catch (_: Exception) {
            ""
        }
    }

    init {
        orientation = VERTICAL
        setBackgroundColor(palette.pillBg)
        buildContent()
        setupWebView()
        webView.loadUrl("https://www.youtube.com")
    }

    private fun buildContent() {
        val content = FrameLayout(context)
        webView = WebView(context)
        content.addView(webView, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        drivingOverlay = buildDrivingOverlay()
        content.addView(drivingOverlay, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        addView(content, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        addView(buildDock(), LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, YueTheme.dp(context, 58f)))
        refreshPassengerBtn()
    }

    private fun iconBtn(path: String, desc: String, onClick: () -> Unit): ImageView {
        return ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(context, path, palette.textPrimary, 22f))
            contentDescription = desc
            background = YueTheme.ripple(context, Color.TRANSPARENT, 12f, palette.isDark)
            setPadding(YueTheme.dp(context, 10f), 0, YueTheme.dp(context, 10f), 0)
            setOnClickListener { onClick() }
        }
    }

    private fun buildDock(): View {
        val dock = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(YueTheme.settingsCard(palette))
            setPadding(YueTheme.dp(context, 8f), YueTheme.dp(context, 6f),
                YueTheme.dp(context, 8f), YueTheme.dp(context, 6f))
        }

        fun nav(path: String, desc: String, action: () -> Unit) =
            iconBtn(path, desc, action).also {
                dock.addView(it, LinearLayout.LayoutParams(
                    YueTheme.dp(context, 44f), YueTheme.dp(context, 44f)))
            }

        nav(YueIcons.BACK, context.getString(R.string.car_back)) { webView.goBack() }
        nav(YueIcons.FORWARD, context.getString(R.string.car_forward)) { webView.goForward() }
        nav(YueIcons.RELOAD, context.getString(R.string.car_reload)) { webView.reload() }
        nav(YueIcons.HOME, context.getString(R.string.car_home)) {
            urlField.setText("")
            webView.loadUrl("https://www.youtube.com")
        }

        urlField = EditText(context).apply {
            hint = context.getString(R.string.car_url_hint)
            setHintTextColor(palette.textSecondary)
            setTextColor(palette.textPrimary)
            textSize = 13f
            inputType = InputType.TYPE_TEXT_VARIATION_URI or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_GO
            background = YueTheme.rounded(palette.pillBg, 18f, context)
            setPadding(YueTheme.dp(context, 14f), 0, YueTheme.dp(context, 14f), 0)
            layoutParams = LinearLayout.LayoutParams(0, YueTheme.dp(context, 40f), 1f).apply {
                marginStart = YueTheme.dp(context, 8f)
                marginEnd = YueTheme.dp(context, 8f)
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

        passengerBtn = iconBtn(YueIcons.PERSON, context.getString(R.string.car_passenger_mode)) {
            togglePassengerMode()
        }
        dock.addView(passengerBtn, LinearLayout.LayoutParams(
            YueTheme.dp(context, 44f), YueTheme.dp(context, 44f)))
        return dock
    }

    private fun buildDrivingOverlay(): View {
        val overlay = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setBackgroundColor(0xF20B0B0F.toInt())
            visibility = View.GONE
            isClickable = true
        }
        overlay.addView(YueTheme.text(context, context.getString(R.string.car_driving_title), 20f,
            palette.textPrimary, medium = true))
        overlay.addView(YueTheme.text(context, context.getString(R.string.car_driving_body), 14f,
            palette.textSecondary).apply {
            gravity = Gravity.CENTER
            setPadding(0, YueTheme.dp(context, 10f), 0, YueTheme.dp(context, 18f))
        })
        overlay.addView(TextView(context).apply {
            text = context.getString(R.string.car_enable_passenger)
            textSize = 15f
            setTextColor(YueTheme.onAccent(palette))
            gravity = Gravity.CENTER
            background = YueTheme.ripple(context, palette.accent, 14f, palette.isDark)
            setPadding(YueTheme.dp(context, 22f), YueTheme.dp(context, 11f),
                YueTheme.dp(context, 22f), YueTheme.dp(context, 11f))
            setOnClickListener {
                YuePrefsClient.putBool(context, YuePrefsClient.KEY_CAR_PASSENGER_MODE, true)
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
                val handler = onOpenExternal
                return if (handler != null) {
                    handler(url)
                    true
                } else false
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
        val now = !YuePrefsClient.getBool(context, YuePrefsClient.KEY_CAR_PASSENGER_MODE, false)
        YuePrefsClient.putBool(context, YuePrefsClient.KEY_CAR_PASSENGER_MODE, now)
        refreshPassengerBtn()
        applyDrivingState()
    }

    private fun refreshPassengerBtn() {
        val on = YuePrefsClient.getBool(context, YuePrefsClient.KEY_CAR_PASSENGER_MODE, false)
        passengerBtn?.setImageDrawable(
            YueIcons.stroke(context, YueIcons.PERSON,
                if (on) palette.accent else palette.textPrimary, 22f))
        passengerBtn?.alpha = if (on) 1f else 0.55f
    }

    private fun passengerMode(): Boolean =
        YuePrefsClient.getBool(context, YuePrefsClient.KEY_CAR_PASSENGER_MODE, false)

    private fun applyDrivingState() {
        val blocked = vehicleMoving && !passengerMode()
        drivingOverlay.visibility = if (blocked) View.VISIBLE else View.GONE
        if (blocked) pauseAllMedia()
    }

    private fun pauseAllMedia() {
        webView.evaluateJavascript(
            "document.querySelectorAll('video').forEach(function(v){try{v.pause()}catch(e){}});" +
                "document.querySelectorAll('audio').forEach(function(a){try{a.pause()}catch(e){}});",
            null)
    }

    fun goBack(): Boolean {
        if (webView.canGoBack()) {
            webView.goBack()
            return true
        }
        return false
    }

    fun hideFullscreen() {
        fullscreenView?.let { rootView.removeView(it) }
        customViewCallback?.onCustomViewHidden()
        fullscreenView = null
        customViewCallback = null
    }

    fun isFullscreen(): Boolean = fullscreenView != null

    fun destroy() {
        CarDrivingState.removeListener(drivingListener)
        webView.stopLoading()
        webView.webChromeClient = null
        webView.destroy()
    }

    fun onResume() {
        CarDrivingState.addListener(drivingListener)
        CarDrivingState.acquire(context)
        refreshPassengerBtn()
        applyDrivingState()
    }

    fun onPause() {
        CarDrivingState.release()
    }
}
