package vn.tp.yue.media

import vn.tp.yue.nativecore.YueNative
import java.util.concurrent.ConcurrentHashMap

/**
 * Strictly per-tab Multi-Media Sniffer Registry (Via-style):
 * - Stores up to 150 deduplicated items per tab (Video/HLS/DASH, Audio, Images, Subtitles/Docs)
 * - Resets cleanly on navigation or SPA URL change
 * - Zero cross-tab or Incognito global leakage (no `latestGlobal`!)
 */
class MediaSnifferRegistry {

    data class MediaItem(
        val url: String,
        val category: Int, // 1=VIDEO, 2=AUDIO, 3=IMAGE, 4=OTHER
        val badge: String,
        val priority: Int,
        val filename: String,
        val pageUrl: String,
        val isHls: Boolean,
        val capturedAtMs: Long = System.currentTimeMillis(),
        /** The video's own cover (poster, og:image, JSON-LD thumbnail); blank when the page gave none. */
        val thumbUrl: String = "",
        val title: String = "",
        val width: Int = 0,
        val height: Int = 0,
        val durationSec: Double = 0.0,
        val contentType: String = "",
        /** Separate audio track to merge in (DASH pages such as Bilibili); blank for whole files. */
        val audioUrl: String = "",
        /** Audio bitrate in kbps when known from an extractor (e.g. YouTube adaptiveFormats). */
        val bitrateKbps: Int = 0
    )

    /** Cover and title of the page itself, the fallback for links that came without their own. */
    data class PageMeta(val thumbUrl: String, val title: String)

    private val byTab = ConcurrentHashMap<Int, LinkedHashMap<String, MediaItem>>()
    private val pageMeta = ConcurrentHashMap<Int, PageMeta>()

    fun setPageMeta(tabId: Int, thumbUrl: String, title: String) {
        if (thumbUrl.isBlank() && title.isBlank()) return
        val old = pageMeta[tabId]
        pageMeta[tabId] = PageMeta(thumbUrl.ifBlank { old?.thumbUrl.orEmpty() }, title.ifBlank { old?.title.orEmpty() })
    }

    fun pageMetaFor(tabId: Int): PageMeta? = pageMeta[tabId]

    @Volatile
    var onChangedListener: ((Int) -> Unit)? = null

    fun record(
        tabId: Int,
        pageUrl: String,
        url: String,
        secFetchDest: String = "",
        acceptHeader: String = "",
        contentType: String = "",
        confirmedHls: Boolean = false,
        thumbUrl: String = "",
        title: String = "",
        width: Int = 0,
        height: Int = 0,
        durationSec: Double = 0.0,
        fromExtractor: Boolean = false
    ): Boolean {
        if (!fromExtractor && url.contains(".googlevideo.com/videoplayback", ignoreCase = true)) return false
        if (SniffRules.shouldIgnore(pageUrl, url, durationSec)) return false
        val meta = YueNative.classifyMedia(url, secFetchDest, acceptHeader, contentType, confirmedHls) ?: return false
        // A download waiting for a fresh link checks every media link the page loads, repeats included.
        if (meta.category != 3 && meta.badge != "HLS") vn.tp.yue.downloads.LinkRefresher.onSniffed(url, pageUrl)
        val map = byTab.computeIfAbsent(tabId) { LinkedHashMap() }
        synchronized(map) {
            val existing = map[url]
            if (existing != null && existing.priority >= meta.priority) {
                // Same link seen again: keep the better details (a cover or size often comes later).
                val merged = existing.copy(
                    thumbUrl = existing.thumbUrl.ifBlank { thumbUrl },
                    title = existing.title.ifBlank { title },
                    width = if (existing.width > 0) existing.width else width,
                    height = if (existing.height > 0) existing.height else height,
                    durationSec = if (existing.durationSec > 0) existing.durationSec else durationSec,
                    contentType = existing.contentType.ifBlank { contentType }
                )
                if (merged == existing) return false
                map[url] = merged
                onChangedListener?.invoke(tabId)
                return false
            }
            map[url] = MediaItem(
                url = url,
                category = meta.category,
                badge = meta.badge,
                priority = meta.priority,
                filename = meta.filename,
                pageUrl = pageUrl,
                isHls = meta.badge == "HLS" || confirmedHls,
                thumbUrl = thumbUrl.ifBlank { existing?.thumbUrl.orEmpty() },
                title = title.ifBlank { existing?.title.orEmpty() },
                width = width,
                height = height,
                durationSec = durationSec,
                contentType = contentType
            )
            while (map.size > MAX_PER_TAB) {
                val oldestKey = map.entries.firstOrNull()?.key ?: break
                map.remove(oldestKey)
            }
        }
        onChangedListener?.invoke(tabId)
        return true
    }

    /**
     * A video stream the page listed with its own audio track ([audioUrl]). Such links (.m4s)
     * are not whole files to the link classifier, so they are recorded as they are.
     */
    fun recordDash(
        tabId: Int, pageUrl: String, url: String, audioUrl: String,
        title: String, width: Int, height: Int, durationSec: Double
    ): Boolean {
        if (SniffRules.shouldIgnore(pageUrl, url, durationSec)) return false
        val map = byTab.computeIfAbsent(tabId) { LinkedHashMap() }
        synchronized(map) {
            if (map.containsKey(url)) return false
            val base = vn.tp.yue.downloads.DownloadCoordinator.sanitizeFileName(title.ifBlank { "video_${height}p" }.take(90))
            map[url] = MediaItem(
                url = url, category = 1, badge = "MP4", priority = 95, filename = "$base.mp4",
                pageUrl = pageUrl, isHls = false, title = title, width = width, height = height,
                durationSec = durationSec, contentType = "video/mp4", audioUrl = audioUrl
            )
            while (map.size > MAX_PER_TAB) {
                val oldestKey = map.entries.firstOrNull()?.key ?: break
                map.remove(oldestKey)
            }
        }
        onChangedListener?.invoke(tabId)
        return true
    }

    /**
     * Standalone audio stream reported directly by a page extractor (e.g. YouTube M4A/Opus).
     * Keeps the exact container badge, extension, and bitrate without relying on URL heuristics.
     */
    fun recordAudio(
        tabId: Int,
        pageUrl: String,
        url: String,
        badge: String,
        ext: String,
        contentType: String,
        title: String,
        thumbUrl: String = "",
        durationSec: Double = 0.0,
        bitrateKbps: Int = 0,
        priority: Int = 92
    ): Boolean {
        if (SniffRules.shouldIgnore(pageUrl, url, durationSec)) return false
        val map = byTab.computeIfAbsent(tabId) { LinkedHashMap() }
        synchronized(map) {
            if (map.containsKey(url)) return false
            // Deduplicate identical audio streams across repeated extractor runs (e.g. YouTube rotating URL params).
            val dupKey = map.values.firstOrNull {
                it.category == 2 && it.badge == badge &&
                    it.bitrateKbps == bitrateKbps &&
                    kotlin.math.abs(it.durationSec - durationSec) < 2.0 &&
                    it.pageUrl == pageUrl
            }
            if (dupKey != null) return false
            val base = vn.tp.yue.downloads.DownloadCoordinator.sanitizeFileName(
                title.ifBlank { "audio_${badge.lowercase()}" }.take(90)
            )
            map[url] = MediaItem(
                url = url,
                category = 2,
                badge = badge,
                priority = priority,
                filename = "$base.$ext",
                pageUrl = pageUrl,
                isHls = false,
                thumbUrl = thumbUrl,
                title = title,
                durationSec = durationSec,
                contentType = contentType,
                bitrateKbps = bitrateKbps
            )
            while (map.size > MAX_PER_TAB) {
                val oldestKey = map.entries.firstOrNull()?.key ?: break
                map.remove(oldestKey)
            }
        }
        onChangedListener?.invoke(tabId)
        return true
    }

    /** Records an already-classified item from a dedicated site extractor (e.g. XHS). */
    fun recordExtracted(tabId: Int, item: MediaItem): Boolean {
        if (SniffRules.shouldIgnore(item.pageUrl, item.url, item.durationSec)) return false
        val map = byTab.computeIfAbsent(tabId) { LinkedHashMap() }
        synchronized(map) {
            val existing = map[item.url]
            if (existing != null && existing.priority >= item.priority) return false
            map[item.url] = item
            while (map.size > MAX_PER_TAB) {
                val oldestKey = map.entries.firstOrNull()?.key ?: break
                map.remove(oldestKey)
            }
        }
        onChangedListener?.invoke(tabId)
        return true
    }

    fun listForTab(tabId: Int, categoryFilter: Int = 0): List<MediaItem> {
        val map = byTab[tabId] ?: return emptyList()
        synchronized(map) {
            return map.values
                .filter { categoryFilter == 0 || it.category == categoryFilter }
                .sortedWith(compareByDescending<MediaItem> { it.priority }.thenByDescending { it.capturedAtMs })
        }
    }

    fun countForTab(tabId: Int): Int {
        val map = byTab[tabId] ?: return 0
        synchronized(map) { return map.size }
    }

    fun clearTab(tabId: Int) {
        byTab.remove(tabId)
        pageMeta.remove(tabId)
        onChangedListener?.invoke(tabId)
    }

    companion object {
        private const val MAX_PER_TAB = 150
    }
}
