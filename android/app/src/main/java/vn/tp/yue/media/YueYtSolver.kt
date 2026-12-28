package vn.tp.yue.media

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Solves YouTube `signatureCipher` ("sig") and throttling ("n") challenges using the bundled
 * public-domain `yt-dlp/ejs` solver (`assets/ytsolver/{core,lib}.min.js`) inside an isolated
 * hidden WebView backed strictly by `WebViewCompat.addWebMessageListener` (zero legacy JS bridge injection).
 *
 * Preprocessed AST snippets are cached per player version in `cacheDir/ytplayer/PLAYER_ID.pre`.
 */
object YueYtSolver {

    private const val SOLVER_HOST = "https://yue-solver.invalid"
    private val PLAYER_ID_RX = Regex("player\\\\?/([0-9a-fA-F]{8})\\\\?/")
    private val STS_RX = Regex("(?:signatureTimestamp|sts)\\s*:\\s*(\\d{5,8})")

    private val SOLVER_PAGE = """
        <!DOCTYPE html><html><head><meta charset="utf-8">
        <script src="lib.js"></script>
        <script>
        function require(n){var l=(lib&&lib.lib)?lib.lib:lib;var r=l[n];if(!r)throw 'Missing library: '+n;return r;}
        if(typeof structuredClone!=='function'){window.structuredClone=function(x){return JSON.parse(JSON.stringify(x));};}
        </script>
        <script src="core.js"></script>
        <script>
        window.__yueSolveAsync=function(reqs,isPre){
          var path=isPre?'pre.txt':'player.txt';
          fetch(path).then(function(r){if(!r.ok)throw 'HTTP '+r.status;return r.text();}).then(function(txt){
            var arg=isPre?{type:'preprocessed',preprocessed_player:txt,requests:reqs}
                         :{type:'player',player:txt,requests:reqs,output_preprocessed:true};
            var res=JSON.stringify(jsc.default(arg));
            if(window.__yueYtOut&&window.__yueYtOut.postMessage){window.__yueYtOut.postMessage(res);}
          }).catch(function(e){
            if(window.__yueYtOut&&window.__yueYtOut.postMessage){window.__yueYtOut.postMessage(JSON.stringify({type:'error',error:String(e)}));}
          });
        };
        </script></head><body></body></html>
    """.trimIndent()

    data class SolveResult(val sigMap: Map<String, String>, val nMap: Map<String, String>)

    fun playerIdFrom(iframeApi: String?): String? =
        iframeApi?.let { PLAYER_ID_RX.find(it)?.groupValues?.get(1) }

    fun stsFrom(playerJs: String?): Int =
        playerJs?.let { STS_RX.find(it)?.groupValues?.get(1)?.toIntOrNull() } ?: -1

    fun fetchCurrentPlayerId(): String? = runCatching {
        val conn = (vn.tp.yue.core.YueNetBypass.open(URL("https://www.youtube.com/iframe_api")) as HttpURLConnection).apply {
            connectTimeout = 6_000
            readTimeout = 8_000
            setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/143.0 Mobile Safari/537.36")
        }
        try {
            if (conn.responseCode != 200) return@runCatching null
            playerIdFrom(conn.inputStream.bufferedReader().use { it.readText() })
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    fun fetchOrCachePlayer(ctx: Context, playerId: String): File? {
        val dir = File(ctx.cacheDir, "ytplayer").apply { mkdirs() }
        val dest = File(dir, "${playerId}_tcl.js")
        if (dest.isFile && dest.length() > 100_000L) return dest
        dir.listFiles()?.forEach { old -> if (old.name != dest.name && old.name != "${dest.name}.pre") old.delete() }
        val urls = listOf(
            "https://www.youtube.com/s/player/$playerId/tv-player-ias-tcl.vflset/tv-player-ias-tcl.js",
            "https://www.youtube.com/s/player/$playerId/player_ias_tcl.vflset/en_US/base.js"
        )
        for (u in urls) {
            val ok = runCatching {
                val conn = (vn.tp.yue.core.YueNetBypass.open(URL(u)) as HttpURLConnection).apply {
                    connectTimeout = 10_000
                    readTimeout = 25_000
                    setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/143.0 Mobile Safari/537.36")
                }
                try {
                    if (conn.responseCode != 200) return@runCatching false
                    val tmp = File(dir, "$playerId.part")
                    var total = 0L
                    conn.inputStream.use { inp ->
                        FileOutputStream(tmp).use { out ->
                            val buf = ByteArray(32 * 1024)
                            while (true) {
                                val n = inp.read(buf)
                                if (n <= 0) break
                                total += n
                                if (total > 20L * 1024L * 1024L) return@runCatching false
                                out.write(buf, 0, n)
                            }
                        }
                    }
                    tmp.renameTo(dest)
                } finally {
                    conn.disconnect()
                }
            }.getOrDefault(false)
            if (ok && dest.isFile) return dest
        }
        return null
    }

    fun solve(ctx: Context, playerFile: File, sigs: List<String>, ns: List<String>, timeoutMs: Long = 15_000L): SolveResult? {
        if (sigs.isEmpty() && ns.isEmpty()) return SolveResult(emptyMap(), emptyMap())
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) return null
        val preFile = File(playerFile.parentFile, "${playerFile.name}.pre")
        if (preFile.isFile && preFile.length() > 256L) {
            runInWebView(ctx, playerFile, preFile, sigs, ns, usePre = true, timeoutMs)?.let { return it }
            preFile.delete()
        }
        return runInWebView(ctx, playerFile, preFile, sigs, ns, usePre = false, timeoutMs)
    }

    internal fun parseOutput(rawJson: String): Pair<SolveResult, String?>? {
        return runCatching {
            val root = JSONObject(rawJson)
            if (root.optString("type") != "result") return null
            val responses = root.optJSONArray("responses") ?: return null
            if (responses.length() != 2) return null
            val sigMap = HashMap<String, String>()
            val nMap = HashMap<String, String>()
            for (k in 0..1) {
                val r = responses.optJSONObject(k) ?: continue
                if (r.optString("type") != "result") continue
                val data = r.optJSONObject("data") ?: continue
                val dest = if (k == 0) sigMap else nMap
                data.keys().forEach { key ->
                    val v = data.optString(key, "")
                    if (v.isNotEmpty()) dest[key] = v
                }
            }
            val pre = root.optString("preprocessed_player", "").takeIf { it.isNotEmpty() }
            SolveResult(sigMap, nMap) to pre
        }.getOrNull()
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun runInWebView(
        ctx: Context,
        playerFile: File,
        preFile: File,
        sigs: List<String>,
        ns: List<String>,
        usePre: Boolean,
        timeoutMs: Long
    ): SolveResult? {
        val app = ctx.applicationContext
        val done = CountDownLatch(1)
        val out = arrayOfNulls<String>(1)
        val holder = arrayOfNulls<WebView>(1)
        val main = Handler(Looper.getMainLooper())
        val reqs = JSONArray().apply {
            put(JSONObject().put("type", "sig").put("challenges", JSONArray(sigs)))
            put(JSONObject().put("type", "n").put("challenges", JSONArray(ns)))
        }.toString()
        val call = "window.__yueSolveAsync($reqs,${if (usePre) "true" else "false"})"
        main.post {
            runCatching {
                val wv = WebView(app)
                holder[0] = wv
                wv.settings.apply {
                    javaScriptEnabled = true
                    allowFileAccess = false
                    allowContentAccess = false
                    blockNetworkImage = true
                }
                WebViewCompat.addWebMessageListener(
                    wv,
                    "__yueYtOut",
                    setOf(SOLVER_HOST)
                ) { _, message, sourceOrigin, isMainFrame, _ ->
                    if (isMainFrame && sourceOrigin.toString() == SOLVER_HOST) {
                        out[0] = message.data
                        done.countDown()
                    }
                }
                wv.webViewClient = object : WebViewClient() {
                    private var started = false
                    override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? =
                        serveAsset(app, request.url.toString(), playerFile, preFile)

                    override fun onPageFinished(view: WebView, url: String) {
                        if (started) return
                        started = true
                        view.evaluateJavascript(call, null)
                    }
                }
                wv.loadDataWithBaseURL("$SOLVER_HOST/", SOLVER_PAGE, "text/html", "utf-8", null)
            }.onFailure { done.countDown() }
        }
        try {
            done.await(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        main.post {
            holder[0]?.let { wv ->
                runCatching {
                    wv.stopLoading()
                    wv.destroy()
                }
            }
        }
        val raw = out[0] ?: return null
        val (result, pre) = parseOutput(raw) ?: return null
        if (!usePre && !pre.isNullOrEmpty()) {
            runCatching {
                val tmp = File(preFile.parentFile, "${preFile.name}.tmp")
                tmp.writeText(pre, Charsets.UTF_8)
                tmp.renameTo(preFile)
            }
        }
        return result
    }

    private fun serveAsset(ctx: Context, url: String, playerFile: File, preFile: File): WebResourceResponse? = runCatching {
        when {
            url.endsWith("/lib.js") ->
                WebResourceResponse("application/javascript", "utf-8", ctx.assets.open("ytsolver/lib.min.js"))
            url.endsWith("/core.js") ->
                WebResourceResponse("application/javascript", "utf-8", ctx.assets.open("ytsolver/core.min.js"))
            url.endsWith("/player.txt") && playerFile.isFile ->
                WebResourceResponse("text/plain", "utf-8", FileInputStream(playerFile))
            url.endsWith("/pre.txt") && preFile.isFile ->
                WebResourceResponse("text/plain", "utf-8", FileInputStream(preFile))
            else ->
                WebResourceResponse("text/plain", "utf-8", 404, "Not Found", emptyMap(), ByteArrayInputStream(ByteArray(0)))
        }
    }.getOrNull()
}
