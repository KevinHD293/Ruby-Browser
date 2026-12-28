package vn.tp.yue.downloads

import java.net.URI

/**
 * Pure JVM helper for YouTube `googlevideo.com/videoplayback` parallel chunk downloads.
 * Reads `clen=` directly (zero HEAD probe) and builds bounded `&range=start-end` slices (~8 MB)
 * so YouTube CDN serves chunks at full line speed instead of pacing one open-ended stream.
 */
internal object GoogleVideoChunker {
    const val DEFAULT_CHUNK_BYTES = 8L * 1024L * 1024L

    fun isGoogleVideoPlayback(url: String): Boolean =
        url.contains(".googlevideo.com/videoplayback", ignoreCase = true)

    fun parseClen(url: String): Long {
        val raw = queryParam(url, "clen") ?: return 0L
        return raw.toLongOrNull()?.takeIf { it > 0L } ?: 0L
    }

    fun withRangeQuery(url: String, start: Long, end: Long): String {
        val safeStart = start.coerceAtLeast(0L)
        val safeEnd = end.coerceAtLeast(safeStart)
        val qIdx = url.indexOf('?')
        if (qIdx < 0) return "$url?range=$safeStart-$safeEnd"
        val base = url.substring(0, qIdx)
        val fragIdx = url.indexOf('#', qIdx + 1)
        val query = if (fragIdx >= 0) url.substring(qIdx + 1, fragIdx) else url.substring(qIdx + 1)
        val frag = if (fragIdx >= 0) url.substring(fragIdx) else ""
        val kept = query.split('&').filter { it.isNotEmpty() && !it.startsWith("range=", ignoreCase = true) }
        val joined = (kept + "range=$safeStart-$safeEnd").joinToString("&")
        return "$base?$joined$frag"
    }

    fun buildChunks(totalBytes: Long, chunkBytes: Long = DEFAULT_CHUNK_BYTES): List<YueDownloadService.SegState> {
        if (totalBytes <= 0L) return emptyList()
        val step = chunkBytes.coerceAtLeast(256L * 1024L)
        val out = ArrayList<YueDownloadService.SegState>(((totalBytes + step - 1L) / step).toInt())
        var pos = 0L
        while (pos < totalBytes) {
            val end = minOf(pos + step - 1L, totalBytes - 1L)
            out += YueDownloadService.SegState(pos, pos, end)
            pos = end + 1L
        }
        return out
    }

    private fun queryParam(url: String, name: String): String? {
        val q = runCatching { URI(url).rawQuery }.getOrNull() ?: url.substringAfter('?', "").substringBefore('#')
        if (q.isEmpty()) return null
        val prefix = "$name="
        for (part in q.split('&')) {
            if (part.startsWith(prefix, ignoreCase = true)) return part.substring(prefix.length)
        }
        return null
    }
}
