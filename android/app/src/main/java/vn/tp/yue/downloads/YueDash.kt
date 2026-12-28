package vn.tp.yue.downloads

import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import java.io.IOException
import java.io.StringReader
import java.net.URI
import java.util.Locale
import java.util.regex.Pattern
import javax.xml.parsers.DocumentBuilderFactory

/**
 * Minimal VOD DASH (.mpd) parser turning SegmentTemplate / SegmentTimeline / SegmentList
 * into segment playlists for Yue's downloader & MediaMuxer. Rejects live (`dynamic`) and DRM streams.
 */
object YueDash {

    const val WHOLE_FILE = -2L
    private const val MAX_SEGMENTS = 20_000

    data class Segment(val url: String, val index: Int, val rangeStart: Long = -1L, val rangeLen: Long = -1L)

    data class Track(
        val initUrl: String?,
        val initRange: LongArray?,
        val segments: List<Segment>,
        val durationSec: Double,
        val height: Int,
        val bandwidth: Long,
        val codecs: String
    )

    data class ParsedMpd(val video: Track, val audio: Track?)

    data class Quality(val height: Int, val videoBandwidth: Long, val totalBandwidth: Long, val codecs: String)

    fun looksLike(text: String?): Boolean {
        if (text == null) return false
        val at = text.indexOf("<MPD")
        return at in 0 until 1024
    }

    fun isMpdUrl(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val path = url.substringBefore('#').substringBefore('?').lowercase(Locale.ROOT)
        return path.endsWith(".mpd")
    }

    @Throws(IOException::class)
    private fun readDoc(text: String): Element {
        if (text.contains("<!DOCTYPE", ignoreCase = true) || text.contains("<!ENTITY", ignoreCase = true)) {
            throw IOException("Unsafe DASH manifest")
        }
        return try {
            val dbf = DocumentBuilderFactory.newInstance().apply {
                isNamespaceAware = false
                isExpandEntityReferences = false
            }
            dbf.newDocumentBuilder().parse(InputSource(StringReader(text.trim()))).documentElement
        } catch (e: Exception) {
            throw IOException("Broken DASH manifest", e)
        }
    }

    @Throws(IOException::class)
    private fun longestPeriod(mpd: Element): Pair<Element, Double> {
        var period: Element? = null
        var secs = 0.0
        val periods = kids(mpd, "Period")
        for (p in periods) {
            var d = seconds(p.getAttribute("duration"))
            if (d <= 0.0 && periods.size == 1) d = seconds(mpd.getAttribute("mediaPresentationDuration"))
            if (period == null || d > secs) {
                period = p
                secs = d
            }
        }
        return (period ?: throw IOException("DASH manifest without a Period")) to secs
    }

    @Throws(IOException::class)
    fun qualities(text: String): List<Quality> {
        val (period, _) = longestPeriod(readDoc(text))
        val soundBw = best(period, "audio", 0L)?.second?.getAttribute("bandwidth")?.let { number(it, 0L) } ?: 0L
        val out = ArrayList<Quality>()
        for (set in kids(period, "AdaptationSet")) {
            for (rep in kids(set, "Representation")) {
                if (isKind(set, rep, "video")) {
                    val bw = number(rep.getAttribute("bandwidth"), 0L)
                    out += Quality(shortSide(set, rep), bw, bw + soundBw, attr(rep, set, "codecs"))
                }
            }
        }
        return out.sortedWith(compareByDescending<Quality> { it.height }.thenByDescending { it.totalBandwidth })
            .distinctBy { if (it.height > 0) it.height else it.videoBandwidth.toInt() }
    }

    @Throws(IOException::class)
    fun parse(mpdUrl: String, text: String, wantedBandwidth: Long = 0L): ParsedMpd {
        val mpd = readDoc(text)
        if (mpd.getAttribute("type").equals("dynamic", ignoreCase = true)) {
            throw YueNetRetry.UserMessageError("LIVE_STREAM")
        }
        var base = resolveUri(mpdUrl, baseOf(mpd))
        val (period, secs) = longestPeriod(mpd)
        base = resolveUri(base, baseOf(period))
        val v = best(period, "video", wantedBandwidth) ?: throw IOException("DASH manifest without video")
        val a = best(period, "audio", 0L)
        for (pick in listOfNotNull(v, a)) {
            if (kids(pick.first, "ContentProtection").isNotEmpty() || kids(pick.second, "ContentProtection").isNotEmpty()) {
                throw YueNetRetry.UserMessageError("DRM_PROTECTED")
            }
        }
        return ParsedMpd(buildTrack(base, period, v, secs), a?.let { buildTrack(base, period, it, secs) })
    }

    private fun isKind(set: Element, rep: Element, kind: String): Boolean =
        (attr(rep, set, "mimeType") + " " + set.getAttribute("contentType")).contains(kind, ignoreCase = true)

    private fun shortSide(set: Element, rep: Element): Int {
        val h = number(attr(rep, set, "height"), 0L)
        val w = number(attr(rep, set, "width"), h)
        return minOf(h, w).toInt().coerceAtLeast(0)
    }

    private fun best(period: Element, kind: String, wanted: Long): Pair<Element, Element>? {
        var out: Pair<Element, Element>? = null
        var bestScore = -1L
        for (set in kids(period, "AdaptationSet")) {
            for (rep in kids(set, "Representation")) {
                if (!isKind(set, rep, kind)) continue
                val codec = attr(rep, set, "codecs").lowercase(Locale.ROOT)
                val skipDolby = kind == "audio" && (codec.startsWith("ac-3") || codec.startsWith("ec-3") || codec.startsWith("ac-4"))
                val common = !skipDolby && (codec.isEmpty() || codec.startsWith("avc") || codec.startsWith("hvc") ||
                    codec.startsWith("hev") || codec.startsWith("mp4a"))
                val bw = number(rep.getAttribute("bandwidth"), 0L)
                val score = (if (wanted > 0L && bw == wanted) 1L shl 52 else 0L) +
                    (if (common) 1L shl 50 else 0L) +
                    number(attr(rep, set, "height"), 0L) * (1L shl 32) + bw
                if (score > bestScore) {
                    bestScore = score
                    out = set to rep
                }
            }
        }
        return out
    }

    @Throws(IOException::class)
    private fun buildTrack(periodBase: String, period: Element, pick: Pair<Element, Element>, seconds: Double): Track {
        val (set, rep) = pick
        val base = resolveUri(resolveUri(periodBase, baseOf(set)), baseOf(rep))
        val segs = ArrayList<Segment>()
        var initUrl: String? = null
        var initRange: LongArray? = null
        val levels = arrayOf(rep, set, period)
        val tpl = first(levels, "SegmentTemplate")
        val list = first(levels, "SegmentList")
        if (tpl != null) {
            val media = inherited(levels, "SegmentTemplate", "media")
            val initTpl = inherited(levels, "SegmentTemplate", "initialization")
            val scale = maxOf(1L, number(inherited(levels, "SegmentTemplate", "timescale"), 1L))
            var num = number(inherited(levels, "SegmentTemplate", "startNumber"), 1L)
            initUrl = if (initTpl.isEmpty()) null else resolveUri(base, fill(initTpl, rep, 0L, 0L))
            var timeline: Element? = null
            for (l in levels) {
                val t = kid(l, "SegmentTemplate")
                if (timeline == null && t != null) timeline = kid(t, "SegmentTimeline")
            }
            if (timeline != null) {
                var time = 0L
                val runs = kids(timeline, "S")
                for (i in runs.indices) {
                    val s = runs[i]
                    time = number(s.getAttribute("t"), time)
                    val d = maxOf(1L, number(s.getAttribute("d"), 1L))
                    var repeat = number(s.getAttribute("r"), 0L)
                    if (repeat < 0L) {
                        val until = if (i + 1 < runs.size) number(runs[i + 1].getAttribute("t"), time) else (seconds * scale).toLong()
                        repeat = maxOf(0L, (until - time + d - 1L) / d - 1L)
                    }
                    var k = 0L
                    while (k <= repeat && segs.size < MAX_SEGMENTS) {
                        addSeg(segs, base, fill(media, rep, num++, time), -1L, -1L)
                        time += d
                        k++
                    }
                }
            } else {
                val d = number(inherited(levels, "SegmentTemplate", "duration"), 0L)
                if (d <= 0L || seconds <= 0.0) throw IOException("DASH template without duration")
                val n = minOf(MAX_SEGMENTS.toLong(), kotlin.math.ceil(seconds * scale / d - 0.001).toLong())
                for (k in 0L until n) addSeg(segs, base, fill(media, rep, num + k, k * d), -1L, -1L)
            }
        } else if (list != null) {
            kid(list, "Initialization")?.let { inp ->
                initUrl = if (inp.getAttribute("sourceURL").isEmpty()) base else resolveUri(base, inp.getAttribute("sourceURL"))
                initRange = parseRange(inp.getAttribute("range"))
            }
            for (u in kids(list, "SegmentURL")) {
                val r = parseRange(u.getAttribute("mediaRange"))
                addSeg(segs, base, u.getAttribute("media"), r?.get(0) ?: -1L, r?.get(1) ?: -1L)
            }
        } else {
            addSeg(segs, base, "", WHOLE_FILE, -1L)
        }
        if (segs.isEmpty()) throw IOException("DASH manifest without segments")
        return Track(initUrl, initRange, segs, seconds, shortSide(set, rep), number(rep.getAttribute("bandwidth"), 0L), attr(rep, set, "codecs"))
    }

    private fun addSeg(segs: MutableList<Segment>, base: String, ref: String?, start: Long, len: Long) {
        val u = if (ref.isNullOrEmpty()) base else resolveUri(base, ref)
        if (u.isNotEmpty() && segs.size < MAX_SEGMENTS) segs += Segment(u, segs.size, start, len)
    }

    fun fill(tpl: String, id: String, bandwidth: String, number: Long, time: Long): String {
        val out = StringBuilder()
        var i = 0
        while (i < tpl.length) {
            val a = tpl.indexOf('$', i)
            val b = if (a < 0) -1 else tpl.indexOf('$', a + 1)
            if (b < 0) return out.append(tpl.substring(i)).toString()
            out.append(tpl, i, a)
            var name = tpl.substring(a + 1, b)
            var width = 0
            val pc = name.indexOf('%')
            if (pc >= 0) {
                width = number(name.substring(pc + 1).replace(Regex("[^0-9]"), ""), 0L).toInt()
                name = name.substring(0, pc)
            }
            val v = when (name) {
                "RepresentationID" -> id
                "Bandwidth" -> bandwidth
                "Number" -> number.toString()
                "Time" -> time.toString()
                "" -> "$"
                else -> ""
            }
            repeat(maxOf(0, width - v.length)) { out.append('0') }
            out.append(v)
            i = b + 1
        }
        return out.toString()
    }

    private fun fill(tpl: String, rep: Element, num: Long, time: Long): String =
        fill(tpl, rep.getAttribute("id"), rep.getAttribute("bandwidth"), num, time)

    fun seconds(iso: String?): Double {
        val m = ISO_DUR_RX.matcher(iso?.trim().orEmpty())
        if (!m.matches()) return 0.0
        val units = doubleArrayOf(86400.0, 3600.0, 60.0, 1.0)
        var out = 0.0
        for (i in 0..3) {
            val g = m.group(i + 1) ?: continue
            out += (g.toDoubleOrNull() ?: return 0.0) * units[i]
        }
        return out
    }

    fun resolveUri(base: String, ref: String): String {
        if (ref.isEmpty()) return base
        if (ref.startsWith("http://") || ref.startsWith("https://")) return ref
        return runCatching { URI(base).resolve(ref).toString() }.getOrDefault(ref)
    }

    private fun parseRange(v: String): LongArray? {
        val dash = v.indexOf('-')
        if (dash <= 0) return null
        val a = number(v.substring(0, dash), -1L)
        val b = number(v.substring(dash + 1), -1L)
        return if (a >= 0L && b >= a) longArrayOf(a, b - a + 1L) else null
    }

    private fun number(v: String, fallback: Long): Long = v.trim().toLongOrNull() ?: fallback
    private fun baseOf(e: Element): String = kid(e, "BaseURL")?.textContent?.trim().orEmpty()
    private fun attr(rep: Element, set: Element, name: String): String =
        rep.getAttribute(name).ifEmpty { set.getAttribute(name) }

    private fun first(levels: Array<Element>, name: String): Element? = levels.firstNotNullOfOrNull { kid(it, name) }
    private fun inherited(levels: Array<Element>, name: String, attrName: String): String {
        for (l in levels) {
            val k = kid(l, name) ?: continue
            val v = k.getAttribute(attrName)
            if (v.isNotEmpty()) return v
        }
        return ""
    }

    private fun kid(e: Element, name: String): Element? = kids(e, name).firstOrNull()
    private fun kids(e: Element, name: String): List<Element> {
        val out = ArrayList<Element>()
        var n: Node? = e.firstChild
        while (n != null) {
            if (n is Element) {
                val tag = n.nodeName
                if (tag.substring(tag.indexOf(':') + 1) == name) out += n
            }
            n = n.nextSibling
        }
        return out
    }

    private val ISO_DUR_RX = Pattern.compile("P(?:([0-9.]+)D)?(?:T(?:([0-9.]+)H)?(?:([0-9.]+)M)?(?:([0-9.]+)S)?)?")
}
