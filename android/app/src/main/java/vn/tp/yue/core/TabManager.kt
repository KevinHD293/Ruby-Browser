package vn.tp.yue.core

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.ViewGroup
import android.webkit.WebView
import java.util.concurrent.atomic.AtomicInteger

/**
 * Multi-tab state manager with:
 * - Lazy WebView instantiation
 * - LRU background tab hibernation (MAX_LIVE_WEBVIEWS = 4, looping cleanly)
 * - Safe process-global `pauseTimers()` / `resumeTimers()` state tracking (never permanently frozen!)
 * - Safe RGB_565 thumbnail lifecycle (never recycles bitmaps while attached to TabSwitcher ImageViews)
 */
class TabManager(
    private val incognito: Boolean
) {
    data class BrowserTab(
        val id: Int,
        var url: String = "yue://newtab",
        var title: String = "",
        var webView: WebView? = null,
        var desktopMode: Boolean = false,
        var manualDesktopOverride: Boolean? = null,
        var progress: Int = 100,
        var isLoading: Boolean = false,
        var sslBypassedHost: String = "",
        var isMediaPlaying: Boolean = false,
        var lastMediaPlayingMs: Long = 0L,
        var isVideoPlaying: Boolean = false,
        var lastVideoPlayingMs: Long = 0L,
        var lastUsedSeq: Long = 0L,
        var lastUsedAtMs: Long = System.currentTimeMillis(),
        var thumbnail: Bitmap? = null,
        var themeColor: Int? = null,
        var savedStateBundle: android.os.Bundle? = null,
        var translateActive: Boolean = false,
        var translateShowOriginal: Boolean = false,
        var translateFailed: Boolean = false,
        var findActive: Boolean = false,
        var findQuery: String = "",
        var loadErrorDesc: String? = null,
        /** Address already reloaded once for a blocked part, so a page never reloads in a loop. */
        var bypassReloadedUrl: String = "",
        var pendingFoldBackParentId: Int = -1,
        /** Non-empty while a hidden non-anchor JS popup is probed: reveal only if it lands on an auth/OAuth URL. */
        var probePopupOnlyAuthHost: String = "",
        /** Address of the page that opened this window; only meaningful until its own first page loads. */
        var openerUrl: String = "",
        /** Snapshot of the link the person just tapped in the opener tab when this window was created. */
        var openerLinkTapUrl: String = "",
        var openerLinkTapMs: Long = 0L,
        /** Auto-scroll (read-aloud style page scroll) is running in this tab's page. */
        var autoScrollOn: Boolean = false,
        /** When the person last tapped a player in this tab, 0 once they tapped something else. */
        @Volatile var playerTapMs: Long = 0L,
        /** The page now in this tab has a player. */
        var playerSeen: Boolean = false,
        /** The visible link the person just tapped, and when. */
        var linkTapUrl: String = "",
        var linkTapMs: Long = 0L,
        /** That link opens in this tab rather than in a new one. */
        var linkTapHere: Boolean = false,
        var needsRendererReload: Boolean = false,
        var inlineVideoBottomCss: Int = 0
    ) {
        val isNtp: Boolean get() = url.equals("yue://newtab", ignoreCase = true) || url.isBlank()
        // A Yue Voice read-aloud session counts as media: the page must keep running in the background
        // so it can queue the next paragraph while the screen is locked.
        fun isMediaProtected(): Boolean = isMediaPlaying || (System.currentTimeMillis() - lastMediaPlayingMs) < 15_000L ||
            vn.tp.yue.userscripts.YueReadingSession.isActiveFor(id)
        fun justTappedLink(url: String): Boolean = linkTapUrl.isNotEmpty() && linkTapUrl == url &&
            System.currentTimeMillis() - linkTapMs < YuePlayerGuard.LINK_MS
        fun isVideoProtected(): Boolean = isVideoPlaying || (System.currentTimeMillis() - lastVideoPlayingMs) < 5_000L
    }

    private val idGen = AtomicInteger(1)
    private var seqCounter = 0L
    val tabs: MutableList<BrowserTab> = mutableListOf()
    var activeIndex: Int = 0
        private set

    @Volatile
    private var timersFrozen = false

    fun activeTab(): BrowserTab? = tabs.getOrNull(activeIndex)

    fun findTabById(id: Int): BrowserTab? = tabs.firstOrNull { it.id == id }

    fun createTab(url: String = "yue://newtab", title: String = "", makeActive: Boolean = true): BrowserTab {
        val tab = BrowserTab(
            id = idGen.getAndIncrement(),
            url = url,
            title = title,
            lastUsedSeq = ++seqCounter
        )
        tabs.add(tab)
        if (makeActive) {
            activeIndex = tabs.lastIndex
        }
        return tab
    }

    /** Re-inserts a previously closed tab at [index] (clamped) and makes it active. */
    fun restoreTabAt(index: Int, url: String, title: String): BrowserTab {
        val tab = BrowserTab(
            id = idGen.getAndIncrement(),
            url = url,
            title = title,
            lastUsedSeq = ++seqCounter
        )
        val i = index.coerceIn(0, tabs.size)
        tabs.add(i, tab)
        activeIndex = i
        return tab
    }

    fun selectTab(index: Int): BrowserTab? {
        if (index !in tabs.indices) return null
        val prev = activeTab()
        if (prev != null && prev.id != tabs[index].id) {
            if (!prev.isMediaPlaying) {
                prev.webView?.onPause()
            }
        }
        activeIndex = index
        val next = tabs[index]
        next.lastUsedSeq = ++seqCounter
        next.lastUsedAtMs = System.currentTimeMillis()
        next.webView?.onResume()
        ensureTimersResumed()
        return next
    }

    /**
     * Fixes Velo1's index-shift bug: properly decrements activeIndex when closing a tab before it.
     */
    fun closeTabAt(index: Int, onWebViewDestroy: (BrowserTab) -> Unit): BrowserTab? {
        if (index !in tabs.indices) return null
        val removed = tabs.removeAt(index)
        destroyTabWebView(removed, onWebViewDestroy)
        removed.thumbnail = null

        if (tabs.isEmpty()) {
            activeIndex = 0
            return null
        }
        activeIndex = when {
            index < activeIndex -> (activeIndex - 1).coerceAtLeast(0)
            activeIndex >= tabs.size -> tabs.lastIndex
            else -> activeIndex
        }
        val active = tabs[activeIndex]
        active.lastUsedSeq = ++seqCounter
        active.webView?.onResume()
        ensureTimersResumed()
        return active
    }

    fun closeAllTabs(onWebViewDestroy: (BrowserTab) -> Unit) {
        for (t in tabs) {
            destroyTabWebView(t, onWebViewDestroy)
            t.thumbnail = null
        }
        tabs.clear()
        activeIndex = 0
    }

    fun destroyTabWebView(tab: BrowserTab, onWebViewDestroy: (BrowserTab) -> Unit) =
        destroyTabWebView(tab, false, onWebViewDestroy)

    fun destroyTabWebView(
        tab: BrowserTab,
        saveState: Boolean,
        onWebViewDestroy: (BrowserTab) -> Unit
    ) {
        val wv = tab.webView ?: return
        if (saveState && !tab.isNtp) {
            try {
                val bundle = android.os.Bundle()
                wv.saveState(bundle)
                if (!bundle.isEmpty) {
                    tab.savedStateBundle = bundle
                }
            } catch (_: Exception) {
            }
        } else {
            tab.savedStateBundle = null
        }
        onWebViewDestroy(tab)
        tab.webView = null
        (wv.parent as? ViewGroup)?.removeView(wv)
        wv.stopLoading()
        wv.onPause()
        wv.destroy()
    }

    /**
     * Loops until live WebView count <= [maxLive] (skipping active, loading, or media-protected tabs).
     */
    fun hibernateExcessBackgroundTabs(maxLive: Int = MAX_LIVE_WEBVIEWS, onWebViewDestroy: (BrowserTab) -> Unit) {
        val cap = maxLive.coerceAtLeast(1)
        while (true) {
            val liveTabs = tabs.filter { it.webView != null }
            if (liveTabs.size <= cap) return
            val victim = liveTabs
                .filterIndexed { _, t ->
                    t.id != activeTab()?.id && !t.isLoading && !t.isMediaProtected()
                }
                .minByOrNull { it.lastUsedSeq }
                ?: return
            destroyTabWebView(victim, true, onWebViewDestroy)
        }
    }

    fun hibernateExcessBackgroundTabs(onWebViewDestroy: (BrowserTab) -> Unit) =
        hibernateExcessBackgroundTabs(MAX_LIVE_WEBVIEWS, onWebViewDestroy)

    fun hibernateIdleBackgroundTabs(nowMs: Long = System.currentTimeMillis(), onWebViewDestroy: (BrowserTab) -> Unit) {
        val activeId = activeTab()?.id
        for (t in tabs.toList()) {
            if (YueMemoryGuard.shouldSleepIdleTab(
                    active = t.id == activeId,
                    live = t.webView != null,
                    protectedMedia = t.isLoading || t.isMediaProtected(),
                    lastUsedAtMs = t.lastUsedAtMs,
                    nowMs = nowMs
                )
            ) {
                destroyTabWebView(t, true, onWebViewDestroy)
            }
        }
    }

    fun captureThumbnail(tab: BrowserTab) {
        val wv = tab.webView ?: return
        if (wv.width < 64 || wv.height < 64) return
        try {
            val thumbW = 240
            val thumbH = 300
            val bmp = Bitmap.createBitmap(thumbW, thumbH, Bitmap.Config.RGB_565)
            val canvas = Canvas(bmp)
            val scale = thumbW.toFloat() / wv.width.toFloat()
            canvas.scale(scale, scale)
            wv.draw(canvas)
            // Let GC release old bitmap safely — never call .recycle() while ImageViews may hold a ref!
            tab.thumbnail = bmp
        } catch (_: RuntimeException) {
            // Skip snapshot if surface not ready
        }
    }

    fun hasAnyMediaPlaying(): Boolean = tabs.any { it.isMediaProtected() }

    fun pauseAllNonMediaWebViews(freezeTimersIfIdle: Boolean) {
        var anyLive: WebView? = null
        for (t in tabs) {
            val wv = t.webView ?: continue
            anyLive = wv
            if (!t.isMediaProtected()) {
                wv.onPause()
            }
        }
        if (freezeTimersIfIdle && !hasAnyMediaPlaying() && anyLive != null) {
            anyLive.pauseTimers()
            timersFrozen = true
        }
    }

    /**
     * Fixes Velo1's permanently-frozen timer bug: only clears `timersFrozen` once an actual WebView
     * executes `resumeTimers()`, and also resumes immediately whenever a brand new WebView is attached.
     */
    fun ensureTimersResumed(newlyCreatedWv: WebView? = null) {
        if (!timersFrozen) return
        val target = newlyCreatedWv ?: tabs.firstOrNull { it.webView != null }?.webView ?: return
        target.resumeTimers()
        timersFrozen = false
    }

    companion object {
        const val MAX_LIVE_WEBVIEWS = 4
    }
}
