package vn.tp.yue.car

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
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
import androidx.core.content.ContextCompat
import org.json.JSONObject
import vn.tp.yue.R
import vn.tp.yue.data.YuePrefsClient
import vn.tp.yue.media.MediaPlaybackService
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
    private lateinit var dockView: View
    private lateinit var dockToggle: ImageView
    private lateinit var contentView: View
    private var rootView: ViewGroup = this
    private var fullscreenView: View? = null
    private var customViewCallback: WebChromeClient.CustomViewCallback? = null
    private var dockVisible = true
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

    private val bgPlayBridgeJs: String by lazy {
        try {
            context.assets.open("js/bg_play_bridge.js").bufferedReader().use { it.readText() }
        } catch (_: Exception) {
            ""
        }
    }

    @Volatile
    private var carMediaPlaying = false

    private val mediaCmdReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            // Only handle transport commands while the car surface owns playback —
            // otherwise the main browser's tabs are the rightful target.
            if (MediaPlaybackService.nowPlaying?.source != MediaPlaybackService.SOURCE_CAR) return
            val cmd = intent?.getStringExtra(MediaPlaybackService.EXTRA_CMD) ?: return
            val arg = intent.getIntExtra(MediaPlaybackService.EXTRA_ARG, 0)
            sendControl(cmd, arg)
        }
    }

    init {
        orientation = VERTICAL
        setBackgroundColor(palette.pillBg)
        buildContent()
        setupWebView()
        try {
            ContextCompat.registerReceiver(
                context, mediaCmdReceiver,
                IntentFilter(MediaPlaybackService.ACTION_REMOTE_MEDIA_CMD),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
        } catch (_: Exception) {}
        webView.loadUrl("https://www.youtube.com")
    }

    private fun buildContent() {
        val content = FrameLayout(context)
        contentView = content
        webView = WebView(context)
        content.addView(webView, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        dockToggle = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER
            setImageDrawable(YueIcons.stroke(context, YueIcons.DESKTOP, palette.textPrimary, 20f))
            contentDescription = context.getString(R.string.car_toggle_dock)
            background = YueTheme.rounded(palette.pillBg, 12f, context)
            alpha = 0.75f
            setPadding(YueTheme.dp(context, 8f), YueTheme.dp(context, 8f),
                YueTheme.dp(context, 8f), YueTheme.dp(context, 8f))
            setOnClickListener { toggleDock() }
        }
        content.addView(dockToggle, FrameLayout.LayoutParams(
            YueTheme.dp(context, 40f), YueTheme.dp(context, 40f), Gravity.BOTTOM or Gravity.END).apply {
            bottomMargin = YueTheme.dp(context, 10f)
            marginEnd = YueTheme.dp(context, 10f)
        })

        drivingOverlay = buildDrivingOverlay()
        content.addView(drivingOverlay, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        addView(content, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))

        dockView = buildDock()
        addView(dockView, LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, YueTheme.dp(context, 58f)))
        refreshPassengerBtn()
    }

    private fun toggleDock() {
        dockVisible = !dockVisible
        dockView.visibility = if (dockVisible) View.VISIBLE else View.GONE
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

            override fun onPageFinished(view: WebView, url: String) {
                android.util.Log.d("YueCarScreen", "pageFinished: $url")
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: android.webkit.WebResourceError) {
                android.util.Log.w("YueCarScreen", "loadError ${request?.url}: ${error?.description}")
            }
        }
        val bgPlay = YuePrefsClient.getBool(context, YuePrefsClient.KEY_BG_PLAY, true)
        if (playerGuardJs.isNotEmpty()) {
            try {
                androidx.webkit.WebViewCompat.addDocumentStartJavaScript(
                    webView,
                    vn.tp.yue.core.YuePageGuard.wrap("window.__yueInitBgPlay=$bgPlay;\n$playerGuardJs"),
                    setOf("*"))
            } catch (_: RuntimeException) {}
        }
        // Same anti-pause machinery as the main browser: spoofs page visibility while
        // media plays, retries play() after audio-focus loss, keeps the session alive.
        if (bgPlayBridgeJs.isNotEmpty()) {
            try {
                androidx.webkit.WebViewCompat.addDocumentStartJavaScript(
                    webView,
                    vn.tp.yue.core.YuePageGuard.wrap("window.__yueInitBgPlay=$bgPlay;\n$bgPlayBridgeJs"),
                    setOf("*"))
            } catch (_: RuntimeException) {}
        }
        if (androidx.webkit.WebViewFeature.isFeatureSupported(
                androidx.webkit.WebViewFeature.WEB_MESSAGE_LISTENER)) {
            try {
                androidx.webkit.WebViewCompat.addWebMessageListener(
                    webView, "__yueChannel", setOf("*")) { _, message, _, isMainFrame, _ ->
                    if (!isMainFrame) return@addWebMessageListener
                    val raw = message.data ?: return@addWebMessageListener
                    handleBridgeMessage(raw)
                }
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
                // Hide everything else so the video gets the whole surface —
                // the LinearLayout root would otherwise keep the dock visible.
                contentView.visibility = View.GONE
                dockView.visibility = View.GONE
                rootView.addView(view, ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                view.bringToFront()
            }

            override fun onHideCustomView() {
                hideFullscreen()
            }
        }
    }

    private fun sendControl(cmd: String, arg: Int = 0) {
        val argExpr = when (cmd) {
            "SEEK_BY", "SEEK_TO" -> arg.toString()
            "SET_RATE" -> arg.toString()
            else -> "null"
        }
        webView.post {
            webView.evaluateJavascript(
                "if(window.__yueControl){window.__yueControl('$cmd',$argExpr);}", null)
        }
    }

    /** Minimal MEDIA_STATE handler: mirrors playback into MediaPlaybackService so the
     *  foreground service (wakelock/wifi/session) keeps the car WebView alive and AA /
     *  lockscreen controls drive this WebView. */
    private fun handleBridgeMessage(rawJson: String) {
        val obj = try {
            JSONObject(rawJson)
        } catch (_: Exception) {
            return
        }
        if (obj.optString("type") != "MEDIA_STATE") return
        val playing = obj.optBoolean("playing", false)
        carMediaPlaying = playing
        val host = runCatching { Uri.parse(webView.url).host.orEmpty() }.getOrDefault("")
        MediaPlaybackService.updateOrStart(
            context,
            title = obj.optString("title").ifBlank { webView.title ?: "" },
            artist = obj.optString("artist"),
            siteHost = host,
            artworkUrl = obj.optString("artwork"),
            playing = playing,
            durationMs = obj.optLong("durationMs", 0L),
            positionMs = obj.optLong("positionMs", 0L),
            isIncognito = false,
            playbackRate = obj.optDouble("rate", 1.0).toFloat().coerceIn(0.25f, 4.0f),
            source = MediaPlaybackService.SOURCE_CAR
        )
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
        contentView.visibility = View.VISIBLE
        dockView.visibility = if (dockVisible) View.VISIBLE else View.GONE
    }

    fun isFullscreen(): Boolean = fullscreenView != null

    fun destroy() {
        try {
            context.unregisterReceiver(mediaCmdReceiver)
        } catch (_: Exception) {}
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
        sendControl("ENTER_FG")
        webView.onResume()
    }

    fun onPause() {
        // Arm the bridge's background watchdog so playback survives the AA app switch;
        // it auto-resumes if Chromium suspends the media pipeline while hidden.
        // NB: deliberately no webView.onPause() — pausing would freeze the JS watchdog.
        if (carMediaPlaying) sendControl("ENTER_BG_WINDOW")
        CarDrivingState.release()
    }
}
