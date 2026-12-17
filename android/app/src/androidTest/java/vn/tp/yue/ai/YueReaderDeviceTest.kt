package vn.tp.yue.ai

import android.os.SystemClock
import android.util.Log
import android.webkit.CookieManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Needs a device or emulator with internet: the hidden reader uses a real WebView in its own process. */
@RunWith(AndroidJUnit4::class)
class YueReaderDeviceTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private fun log(s: String) = Log.i("YueReaderTest", s)

    private fun read(url: String, ms: Long = 15_000L): YueReaderClient.Page? {
        val t = SystemClock.elapsedRealtime()
        val p = YueReaderClient(ctx).use { it.read(url, ms) }
        log("$url -> ${SystemClock.elapsedRealtime() - t}ms url=${p?.url} len=${p?.text?.length} | ${p?.text?.take(160)?.replace('\n', ' ')}")
        return p
    }

    @Test fun readsScriptedPage() {
        assertTrue(read("https://quotes.toscrape.com/js/")!!.text.contains("Einstein"))
    }

    @Test fun doesNotSeeBrowserCookies() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            CookieManager.getInstance().setCookie("https://httpbin.org", "yue_secret=1; path=/")
            CookieManager.getInstance().flush()
        }
        val page = read("https://httpbin.org/cookies")
        assertTrue(page != null)
        assertFalse(page!!.text.contains("yue_secret"))
    }

    @Test fun refusesPrivateAndLocalUrls() {
        assertNull(read("http://192.168.1.1/", 4_000L))
        assertNull(read("file:///etc/hosts", 4_000L))
    }

    @Test fun researchReadsSeveralSources() {
        for (q in listOf("giá vàng SJC hôm nay mua vào bán ra", "Honor Magic 9 giá bao nhiêu")) {
            val t = SystemClock.elapsedRealtime()
            val r = YueAgentTools.execute(ctx, YueAgentTools.ToolCall("1", "research", """{"question":"$q"}""")).json
            log("research '$q' ${SystemClock.elapsedRealtime() - t}ms read=${r.optInt("pages_read")} chars=${r.toString().length}")
            val s = r.optJSONArray("sources")
            for (i in 0 until (s?.length() ?: 0)) s!!.getJSONObject(i).let {
                log("  [${it.optInt("n")}] ${it.optString("title").take(70)} | ${it.optString("url").take(80)} | ${it.optString("text").take(220).replace('\n', ' ')}")
            }
            assertTrue(r.optInt("pages_read") >= 1)
        }
    }
}
