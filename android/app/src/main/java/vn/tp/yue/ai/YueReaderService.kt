package vn.tp.yue.ai

import android.annotation.SuppressLint
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.Process
import android.os.SystemClock
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONObject
import org.json.JSONTokener
import vn.tp.yue.nativecore.YueNative
import java.io.ByteArrayInputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

/**
 * Read-only hidden browser for pages that need JavaScript. Runs in `:reader` with its own WebView data
 * directory, so it never sees the user's cookies or logins, and the process exits when unbound.
 */
class YueReaderService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private val open = HashSet<WebView>()

    private val messenger = Messenger(object : Handler(Looper.getMainLooper()) {
        override fun handleMessage(msg: Message) {
            val replyTo = msg.replyTo ?: return
            val id = msg.arg1
            load(msg.data.getString("url").orEmpty(), msg.data.getLong("timeout", 10_000L)) { result ->
                runCatching { replyTo.send(Message.obtain(null, 0, id, 0).apply { data = result }) }
            }
        }
    })

    override fun onBind(intent: Intent?): IBinder? = if (Build.VERSION.SDK_INT >= 28) messenger.binder else null

    @SuppressLint("SetJavaScriptEnabled")
    private fun load(url: String, timeoutMs: Long, done: (Bundle) -> Unit) {
        if (!isAllowed(url)) return done(Bundle())
        val wv = runCatching { WebView(this) }.getOrNull() ?: return done(Bundle())
        open.add(wv)
        val deadline = SystemClock.elapsedRealtime() + timeoutMs
        var best = Bundle()
        var finished = false
        fun finish() {
            if (finished) return
            finished = true
            open.remove(wv)
            wv.stopLoading()
            // Posted because this may run inside one of the WebView's own callbacks.
            main.post { wv.destroy() }
            done(best)
        }
        // Google News links hop to the publisher by script; only the final address is needed from here.
        val resolveOnly = isNewsHop(url)
        fun leftHop(to: String): Boolean {
            if (!resolveOnly || finished || isNewsHop(to) || !isAllowed(to) || GOOGLE_HOST_RE.containsMatchIn(to)) return false
            best = Bundle().apply { putString("url", to) }
            finish()
            return true
        }
        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            loadsImagesAutomatically = false
            blockNetworkImage = true
            mediaPlaybackRequiresUserGesture = true
            allowFileAccess = false
            allowContentAccess = false
            setGeolocationEnabled(false)
            setSupportMultipleWindows(false)
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
        }
        wv.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                !isAllowed(request.url.toString()) || (request.isForMainFrame && leftHop(request.url.toString()))

            override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
                val u = request.url.toString()
                val embedded = !request.isForMainFrame && request.requestHeaders["Accept"].orEmpty().startsWith("text/html")
                val drop = embedded || AD_HOST_RE.containsMatchIn(u) || (u.startsWith("http") && !isAllowed(u))
                return if (drop) WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0))) else null
            }

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                view.tag = null
                leftHop(url)
            }
        }
        // Pages that render lazily need a real viewport even though nothing is shown.
        val d = resources.displayMetrics.density
        wv.layout(0, 0, (412 * d).toInt(), (2400 * d).toInt())
        wv.loadUrl(url)

        // Not tied to evaluateJavascript: a busy page may never answer it.
        main.postDelayed({ finish() }, timeoutMs)
        var steady = 0
        fun poll() {
            if (finished) return
            wv.evaluateJavascript(EXTRACT_JS) { raw ->
                if (finished) return@evaluateJavascript
                val o = runCatching { JSONObject(JSONTokener(raw).nextValue() as String) }.getOrNull()
                val text = o?.optString("t").orEmpty()
                val at = o?.optString("u").orEmpty()
                if (text.isNotBlank() && isAllowed(at)) {
                    // Ad-heavy pages may never report 100%, so a long text that stopped growing is enough.
                    val before = wv.tag as? Int ?: 0
                    val stable = before > 0 && abs(text.length - before) <= before / 30
                    steady = if (stable) steady + 1 else 0
                    val settled = stable && (text.length >= 1_500 || (wv.progress == 100 && (text.length >= 500 || steady >= 4)))
                    wv.tag = text.length
                    best = Bundle().apply {
                        putString("text", text)
                        putString("title", o?.optString("n").orEmpty())
                        putString("url", at)
                    }
                    if (settled) return@evaluateJavascript finish()
                }
                if (SystemClock.elapsedRealtime() < deadline) main.postDelayed({ poll() }, 500L)
            }
        }
        if (!resolveOnly) main.postDelayed({ poll() }, 900L)
    }

    private fun isAllowed(url: String): Boolean =
        (url.startsWith("https://") || url.startsWith("http://")) && !YueNative.nativeIsLoopbackOrPrivate(url)

    override fun onDestroy() {
        open.forEach { runCatching { it.destroy() } }
        open.clear()
        runCatching {
            CookieManager.getInstance().removeAllCookies(null)
            CookieManager.getInstance().flush()
        }
        super.onDestroy()
        // Frees the renderer memory right away; nothing else lives in this process.
        Process.killProcess(Process.myPid())
    }

    companion object {
        const val PROCESS_SUFFIX = ":reader"
        private val GOOGLE_HOST_RE = Regex("^https?://([^/]*\\.)?(google\\.[a-z.]+|gstatic\\.com)/")
        fun isNewsHop(url: String) = url.startsWith("https://news.google.com/")
        private val AD_HOST_RE = Regex("//[^/]*(doubleclick|googlesyndication|googletagmanager|google-analytics|adservice|facebook\\.net|criteo|taboola|outbrain|admicro|adsrvr|amazon-adsystem)[^/]*/")
        private const val EXTRACT_JS =
            "(function(){try{var e=document.querySelector('article')||document.querySelector('main');" +
                "var t=e&&e.innerText||'';if(t.length<600&&document.body)t=document.body.innerText||'';" +
                "return JSON.stringify({t:t.slice(0,30000),u:location.href,n:document.title});}catch(x){return '';}})()"
    }
}

/** One short-lived connection to [YueReaderService]; safe to share between reading threads. */
class YueReaderClient(private val ctx: Context) : AutoCloseable {
    class Page(val title: String, val url: String, val text: String)

    private val ready = CountDownLatch(1)
    private val ids = AtomicInteger()
    private val waiting = ConcurrentHashMap<Int, LinkedBlockingQueue<Bundle>>()
    @Volatile private var remote: Messenger? = null

    private val replies = Messenger(object : Handler(Looper.getMainLooper()) {
        override fun handleMessage(msg: Message) {
            waiting.remove(msg.arg1)?.offer(msg.data)
        }
    })

    private val connection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            remote = service?.let { Messenger(it) }
            ready.countDown()
        }

        override fun onNullBinding(name: ComponentName?) = ready.countDown()

        override fun onServiceDisconnected(name: ComponentName?) {
            remote = null
            waiting.values.forEach { it.offer(Bundle()) }
            waiting.clear()
        }
    }

    private val bound: Boolean by lazy {
        Build.VERSION.SDK_INT >= 28 && runCatching {
            ctx.applicationContext.bindService(Intent(ctx, YueReaderService::class.java), connection, Context.BIND_AUTO_CREATE)
        }.getOrDefault(false)
    }
    @Volatile private var used = false

    /** Blocking; call off the main thread. Null when nothing loaded in time. A Google News link comes back as the publisher address without text. */
    fun read(url: String, timeoutMs: Long): Page? {
        used = true
        if (timeoutMs < 1_500L || !bound || !ready.await(minOf(4_000L, timeoutMs), TimeUnit.MILLISECONDS)) return null
        val target = remote ?: return null
        val id = ids.incrementAndGet()
        val box = LinkedBlockingQueue<Bundle>(1)
        waiting[id] = box
        val sent = runCatching {
            target.send(Message.obtain(null, 0, id, 0).apply {
                replyTo = replies
                data = Bundle().apply {
                    putString("url", url)
                    putLong("timeout", timeoutMs)
                }
            })
        }.isSuccess
        val b = if (sent) box.poll(timeoutMs + 1_000L, TimeUnit.MILLISECONDS) else null
        waiting.remove(id)
        val finalUrl = b?.getString("url").orEmpty()
        return if (finalUrl.isBlank()) null else Page(b?.getString("title").orEmpty(), finalUrl, b?.getString("text").orEmpty())
    }

    override fun close() {
        if (used && bound) runCatching { ctx.applicationContext.unbindService(connection) }
    }
}
