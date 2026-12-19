package vn.tp.yue.media

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.random.Random

/**
 * Lossless WebM/Matroska-Opus -> Ogg/Opus (`.opus`) remuxer (0 KB external deps).
 * Implements RFC 3533 (Ogg framing + CRC-32) and RFC 7845 (OpusHead + OpusTags) so
 * Android music players scan and seek YouTube Opus audio natively without re-encoding.
 */
object OpusOggMuxer {

    enum class Status {
        OK,
        NOT_OPUS,
        FAILED
    }

    data class RemuxResult(
        val status: Status,
        val outputFile: File? = null,
        val totalSamples48k: Long = 0L,
        val message: String = ""
    )

    private const val MAX_PACKET_SIZE = 256 * 1024
    private const val TARGET_PAGE_BYTES = 4096
    private const val MAX_PACKETS_PER_PAGE = 50
    private const val DEFAULT_PRE_SKIP = 312

    private val OGG_CRC_TABLE = IntArray(256) { idx ->
        var r = idx shl 24
        repeat(8) {
            r = if ((r and 0x80000000.toInt()) != 0) (r shl 1) xor 0x04C11DB7 else r shl 1
        }
        r
    }

    /** True when the file starts with EBML/Matroska/WebM magic bytes (`1A 45 DF A3`). */
    fun isEbmlContainer(file: File): Boolean {
        if (!file.exists() || file.length() < 4L) return false
        return runCatching {
            val h = ByteArray(4)
            FileInputStream(file).use { it.read(h) == 4 } &&
                (h[0].toInt() and 0xFF) == 0x1A &&
                (h[1].toInt() and 0xFF) == 0x45 &&
                (h[2].toInt() and 0xFF) == 0xDF &&
                (h[3].toInt() and 0xFF) == 0xA3
        }.getOrDefault(false)
    }

    fun isOggContainer(file: File): Boolean {
        if (!file.exists() || file.length() < 4L) return false
        return runCatching {
            val h = ByteArray(4)
            FileInputStream(file).use { it.read(h) == 4 } &&
                h[0] == 'O'.code.toByte() &&
                h[1] == 'g'.code.toByte() &&
                h[2] == 'g'.code.toByte() &&
                h[3] == 'S'.code.toByte()
        }.getOrDefault(false)
    }

    /** RFC 3533 Ogg CRC-32 (polynomial 0x04C11DB7, MSB-first, init 0, no xor-out). */
    internal fun oggCrc32(data: ByteArray, offset: Int = 0, length: Int = data.size - offset): Int {
        var crc = 0
        val end = offset + length
        for (i in offset until end) {
            val b = data[i].toInt() and 0xFF
            crc = (crc shl 8) xor OGG_CRC_TABLE[((crc ushr 24) xor b) and 0xFF]
        }
        return crc
    }

    /** RFC 6716 Section 3.1 exact Opus packet duration in 48 kHz samples. */
    internal fun opusPacketDuration48k(packet: ByteArray, length: Int = packet.size): Int {
        if (length <= 0) return 0
        val toc = packet[0].toInt() and 0xFF
        val config = (toc ushr 3) and 0x1F
        val code = toc and 0x03
        val frameSamples = when {
            config < 12 -> when (config and 0x03) {
                0 -> 480
                1 -> 960
                2 -> 1920
                else -> 2880
            }
            config < 16 -> if ((config and 0x01) == 0) 480 else 960
            else -> when (config and 0x03) {
                0 -> 120
                1 -> 240
                2 -> 480
                else -> 960
            }
        }
        val frameCount = when (code) {
            0 -> 1
            1, 2 -> 2
            else -> if (length >= 2) (packet[1].toInt() and 0x3F).coerceAtLeast(1) else 1
        }
        return frameSamples * frameCount
    }

    internal fun buildOpusHead(csd0: ByteArray?, channels: Int, sampleRate: Int, codecDelayNs: Long): ByteArray {
        if (csd0 != null && csd0.size >= 19 &&
            csd0.copyOfRange(0, 8).toString(Charsets.US_ASCII) == "OpusHead"
        ) {
            return csd0.copyOf()
        }
        val ch = channels.coerceIn(1, 2)
        val sr = sampleRate.takeIf { it > 0 } ?: 48_000
        val preSkip = if (codecDelayNs > 0L) {
            ((codecDelayNs * 48_000L) / 1_000_000_000L).toInt().coerceIn(0, 65535)
        } else DEFAULT_PRE_SKIP
        val buf = ByteBuffer.allocate(19).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("OpusHead".toByteArray(Charsets.US_ASCII))
        buf.put(1.toByte()) // version
        buf.put(ch.toByte())
        buf.putShort(preSkip.toShort())
        buf.putInt(sr)
        buf.putShort(0.toShort()) // output gain
        buf.put(0.toByte()) // channel mapping family 0 (mono/stereo)
        return buf.array()
    }

    internal fun buildOpusTags(vendor: String = "Yue Browser", title: String = ""): ByteArray {
        val vendorBytes = vendor.toByteArray(Charsets.UTF_8)
        val comments = ArrayList<ByteArray>(1)
        if (title.isNotBlank()) {
            comments.add("TITLE=${title.trim()}".toByteArray(Charsets.UTF_8))
        }
        val out = ByteArrayOutputStream(20 + vendorBytes.size + comments.sumOf { 4 + it.size })
        val hdr = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN)
        out.write("OpusTags".toByteArray(Charsets.US_ASCII))
        hdr.putInt(0, vendorBytes.size)
        out.write(hdr.array())
        out.write(vendorBytes)
        hdr.putInt(0, comments.size)
        out.write(hdr.array())
        for (c in comments) {
            hdr.putInt(0, c.size)
            out.write(hdr.array())
            out.write(c)
        }
        return out.toByteArray()
    }

    fun remuxWebmToOggOpus(
        ctx: Context,
        inputUri: Uri,
        outFile: File,
        title: String = "",
        onProgress: ((Int) -> Unit)? = null
    ): RemuxResult = remuxInternal(outFile, title, onProgress) { ext ->
        ext.setDataSource(ctx, inputUri, null)
    }

    fun remuxWebmToOggOpus(
        inputFile: File,
        outFile: File,
        title: String = "",
        onProgress: ((Int) -> Unit)? = null
    ): RemuxResult = remuxInternal(outFile, title, onProgress) { ext ->
        ext.setDataSource(inputFile.absolutePath)
    }

    private fun remuxInternal(
        outFile: File,
        title: String,
        onProgress: ((Int) -> Unit)?,
        bindSource: (MediaExtractor) -> Unit
    ): RemuxResult {
        val extractor = MediaExtractor()
        try {
            bindSource(extractor)
            var audioIdx = -1
            var audioFmt: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME)?.lowercase().orEmpty()
                if (mime == MediaFormat.MIMETYPE_AUDIO_OPUS || mime == "audio/opus") {
                    audioIdx = i
                    audioFmt = fmt
                    break
                }
            }
            if (audioIdx < 0 || audioFmt == null) {
                return RemuxResult(Status.NOT_OPUS, message = "Track is not Opus")
            }

            extractor.selectTrack(audioIdx)
            val channels = if (audioFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                audioFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            } else 2
            val sampleRate = if (audioFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                audioFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            } else 48_000
            val durationUs = if (audioFmt.containsKey(MediaFormat.KEY_DURATION)) {
                audioFmt.getLong(MediaFormat.KEY_DURATION)
            } else 0L

            val csd0 = readCsdBytes(audioFmt, "csd-0")
            val csd1 = readCsdBytes(audioFmt, "csd-1")
            val codecDelayNs = if (csd1 != null && csd1.size >= 8) {
                ByteBuffer.wrap(csd1, 0, 8).order(ByteOrder.LITTLE_ENDIAN).long
            } else 0L

            outFile.parentFile?.mkdirs()
            if (outFile.exists()) outFile.delete()

            val serial = Random.nextInt()
            val sampleBuf = ByteBuffer.allocate(MAX_PACKET_SIZE)
            var totalSamples48k = 0L
            var lastPct = -1

            BufferedOutputStream(FileOutputStream(outFile), 64 * 1024).use { out ->
                val writer = OggWriter(out, serial)
                // Page 0: OpusHead (BOS)
                writer.writeSinglePacketPage(
                    packet = buildOpusHead(csd0, channels, sampleRate, codecDelayNs),
                    granulePos = 0L,
                    bos = true,
                    eos = false
                )
                // Page 1: OpusTags
                writer.writeSinglePacketPage(
                    packet = buildOpusTags(title = title),
                    granulePos = 0L,
                    bos = false,
                    eos = false
                )

                var pendingPacket: ByteArray? = null
                var pendingGranule = 0L

                while (true) {
                    sampleBuf.clear()
                    val size = extractor.readSampleData(sampleBuf, 0)
                    if (size < 0) break
                    if (size == 0) {
                        extractor.advance()
                        continue
                    }
                    val pkt = ByteArray(size)
                    sampleBuf.get(pkt, 0, size)
                    val ptsUs = extractor.sampleTime.coerceAtLeast(0L)
                    val dur48k = opusPacketDuration48k(pkt, size).toLong().coerceAtLeast(120L)
                    totalSamples48k += dur48k

                    if (pendingPacket != null) {
                        writer.addAudioPacket(pendingPacket, pendingGranule, eos = false)
                    }
                    pendingPacket = pkt
                    pendingGranule = totalSamples48k

                    if (durationUs > 0L && onProgress != null) {
                        val pct = ((ptsUs * 100L) / durationUs).toInt().coerceIn(0, 99)
                        if (pct != lastPct) {
                            lastPct = pct
                            onProgress(pct)
                        }
                    }
                    extractor.advance()
                }

                if (pendingPacket == null) {
                    runCatching { if (outFile.exists()) outFile.delete() }
                    return RemuxResult(Status.FAILED, message = "No Opus packets found")
                }
                writer.addAudioPacket(pendingPacket, pendingGranule, eos = true)
                writer.flush(eos = true, granuleFallback = pendingGranule)
                out.flush()
            }

            onProgress?.invoke(100)
            return RemuxResult(Status.OK, outputFile = outFile, totalSamples48k = totalSamples48k)
        } catch (e: Exception) {
            runCatching { if (outFile.exists()) outFile.delete() }
            return RemuxResult(Status.FAILED, message = e.message ?: "Remux failed")
        } finally {
            runCatching { extractor.release() }
        }
    }

    private fun readCsdBytes(fmt: MediaFormat, key: String): ByteArray? {
        if (!fmt.containsKey(key)) return null
        val bb = fmt.getByteBuffer(key) ?: return null
        val dup = bb.duplicate()
        val arr = ByteArray(dup.remaining())
        dup.get(arr)
        return arr
    }

    internal class OggWriter(private val out: OutputStream, private val serial: Int) {
        private var pageSeq = 0
        private val segTable = ArrayList<Byte>(255)
        private val body = ByteArrayOutputStream(TARGET_PAGE_BYTES + 1024)
        private var packetsInPage = 0
        private var pageGranule = -1L

        fun writeSinglePacketPage(packet: ByteArray, granulePos: Long, bos: Boolean, eos: Boolean) {
            writePacketAcrossPages(packet, granulePos, bos, eos, forceFlush = true)
        }

        fun addAudioPacket(packet: ByteArray, granulePos: Long, eos: Boolean) {
            val needLaces = (packet.size / 255) + 1
            if (packetsInPage > 0 &&
                (segTable.size + needLaces > 255 ||
                    body.size() + packet.size > TARGET_PAGE_BYTES ||
                    packetsInPage >= MAX_PACKETS_PER_PAGE)
            ) {
                flush(eos = false, granuleFallback = pageGranule)
            }
            writePacketAcrossPages(packet, granulePos, bos = false, eos = eos, forceFlush = eos)
        }

        private fun writePacketAcrossPages(
            packet: ByteArray,
            granulePos: Long,
            bos: Boolean,
            eos: Boolean,
            forceFlush: Boolean
        ) {
            var offset = 0
            var continuation = false
            while (true) {
                val remaining = packet.size - offset
                val availLaces = 255 - segTable.size
                if (availLaces <= 0) {
                    flush(eos = false, granuleFallback = pageGranule, bos = bos, continuation = continuation)
                    continuation = true
                    continue
                }
                val maxChunk = availLaces * 255
                if (remaining < maxChunk) {
                    var rem = remaining
                    while (rem >= 255) {
                        segTable.add(255.toByte())
                        rem -= 255
                    }
                    segTable.add(rem.toByte())
                    body.write(packet, offset, remaining)
                    packetsInPage++
                    pageGranule = granulePos
                    if (forceFlush || eos) {
                        flush(eos = eos, granuleFallback = pageGranule, bos = bos, continuation = continuation)
                    }
                    break
                } else {
                    // Exact multiple of 255 fills remaining segments; packet continues on next page.
                    val take = (availLaces - 1) * 255
                    if (take > 0) {
                        repeat(availLaces - 1) { segTable.add(255.toByte()) }
                        body.write(packet, offset, take)
                        offset += take
                    }
                    flush(eos = false, granuleFallback = -1L, bos = bos, continuation = continuation)
                    continuation = true
                }
            }
        }

        fun flush(
            eos: Boolean,
            granuleFallback: Long,
            bos: Boolean = false,
            continuation: Boolean = false
        ) {
            if (segTable.isEmpty()) return
            val payload = body.toByteArray()
            val headerSize = 27 + segTable.size
            val page = ByteArray(headerSize + payload.size)
            val bb = ByteBuffer.wrap(page).order(ByteOrder.LITTLE_ENDIAN)
            bb.put('O'.code.toByte())
            bb.put('g'.code.toByte())
            bb.put('g'.code.toByte())
            bb.put('S'.code.toByte())
            bb.put(0.toByte()) // version
            var flags = 0
            if (continuation) flags = flags or 0x01
            if (bos) flags = flags or 0x02
            if (eos) flags = flags or 0x04
            bb.put(flags.toByte())
            bb.putLong(if (pageGranule >= 0L) pageGranule else granuleFallback)
            bb.putInt(serial)
            bb.putInt(pageSeq++)
            bb.putInt(0) // CRC placeholder
            bb.put(segTable.size.toByte())
            for (l in segTable) bb.put(l)
            bb.put(payload)

            val crc = oggCrc32(page)
            bb.putInt(22, crc)
            out.write(page)

            segTable.clear()
            body.reset()
            packetsInPage = 0
            pageGranule = -1L
        }
    }
}
