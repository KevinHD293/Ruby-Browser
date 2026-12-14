package vn.tp.yue.data

import vn.tp.yue.nativecore.YueNative
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

/** Yue Hub, the Cloudflare worker that serves the store catalog, quick-fix rules and encrypted backups. */
object YueHub {
    const val BASE_URL = "https://yue-hub-worker.tichphong.workers.dev"

    /** A small HTTPS GET with a size cap; null on any failure. */
    fun fetchText(path: String, maxBytes: Int = 512 * 1024): String? {
        val url = BASE_URL + path
        if (YueNative.nativeIsLoopbackOrPrivate(url)) return null
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 15_000
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", "YueBrowser/1.0")
            }
            if (conn.responseCode != 200) return null
            val out = ByteArrayOutputStream()
            val buf = ByteArray(8192)
            conn.inputStream.use { inp ->
                while (true) {
                    val n = inp.read(buf)
                    if (n <= 0) break
                    out.write(buf, 0, n)
                    if (out.size() > maxBytes) return null
                }
            }
            out.toString("UTF-8")
        } catch (_: Exception) {
            null
        } finally {
            conn?.disconnect()
        }
    }
}
