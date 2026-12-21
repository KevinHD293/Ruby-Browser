package vn.tp.yue.media

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.abs

/**
 * Lossless audio extractor (0 KB APK bloat) using Android's built-in MediaExtractor + MediaMuxer.
 * Copies AAC / MP4-compatible audio tracks directly into `.m4a` without re-encoding.
 */
object MediaAudioTool {

    enum class Status {
        OK,
        NO_AUDIO_TRACK,
        UNSUPPORTED_CONTAINER,
        FAILED
    }

    data class ExtractResult(
        val status: Status,
        val outputFile: File? = null,
        val durationUs: Long = 0L,
        val message: String = ""
    )

    private val MP4_SAFE_AUDIO_MIMES = setOf(
        MediaFormat.MIMETYPE_AUDIO_AAC,
        "audio/mp4a-latm",
        MediaFormat.MIMETYPE_AUDIO_MPEG
    )

    private val CONVERTIBLE_VIDEO_EXTS = setOf("mp4", "m4v", "mkv", "mov", "webm", "3gp", "ts")
    private val CONVERTIBLE_AUDIO_EXTS = setOf("m4a", "opus", "webm", "ogg", "oga", "aac", "flac", "wav")

    fun canExtractM4a(filename: String): Boolean {
        val ext = filename.substringAfterLast('.', "").lowercase()
        return ext in CONVERTIBLE_VIDEO_EXTS && ext != "webm"
    }

    fun canConvertToMp3(filename: String): Boolean {
        val ext = filename.substringAfterLast('.', "").lowercase()
        return ext in CONVERTIBLE_VIDEO_EXTS || ext in CONVERTIBLE_AUDIO_EXTS
    }

    fun replaceExtension(filename: String, newExt: String): String {
        val cleanExt = newExt.trimStart('.').lowercase().ifBlank { "m4a" }
        val dot = filename.lastIndexOf('.')
        val stem = if (dot > 0) filename.substring(0, dot) else filename
        val safeStem = vn.tp.yue.downloads.DownloadCoordinator.sanitizeFileName(stem.ifBlank { "yue_audio" }.take(120))
        return "$safeStem.$cleanExt"
    }

    fun isMp4CompatibleAudioMime(mime: String?): Boolean {
        if (mime.isNullOrBlank()) return false
        return mime.lowercase() in MP4_SAFE_AUDIO_MIMES
    }

    fun extractAudioToM4a(
        ctx: Context,
        inputUri: Uri,
        outFile: File,
        onProgress: ((Int) -> Unit)? = null
    ): ExtractResult = extractInternal(outFile, onProgress) { ext ->
        ext.setDataSource(ctx, inputUri, null)
    }

    fun extractAudioToM4a(
        inputFile: File,
        outFile: File,
        onProgress: ((Int) -> Unit)? = null
    ): ExtractResult = extractInternal(outFile, onProgress) { ext ->
        ext.setDataSource(inputFile.absolutePath)
    }

    private fun extractInternal(
        outFile: File,
        onProgress: ((Int) -> Unit)?,
        bindSource: (MediaExtractor) -> Unit
    ): ExtractResult {
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        var muxStarted = false
        var lastPct = -1
        try {
            bindSource(extractor)
            var audioIdx = -1
            var audioFmt: MediaFormat? = null
            var audioMime = ""
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME)?.lowercase().orEmpty()
                if (mime.startsWith("audio/")) {
                    audioIdx = i
                    audioFmt = fmt
                    audioMime = mime
                    break
                }
            }
            if (audioIdx < 0 || audioFmt == null) {
                return ExtractResult(Status.NO_AUDIO_TRACK, message = "No audio track")
            }
            if (!isMp4CompatibleAudioMime(audioMime)) {
                return ExtractResult(
                    Status.UNSUPPORTED_CONTAINER,
                    message = "Audio codec $audioMime requires MP3 conversion"
                )
            }

            extractor.selectTrack(audioIdx)
            val durationUs = if (audioFmt.containsKey(MediaFormat.KEY_DURATION)) {
                audioFmt.getLong(MediaFormat.KEY_DURATION)
            } else 0L
            val isAac = audioMime == MediaFormat.MIMETYPE_AUDIO_AAC || audioMime == "audio/mp4a-latm"
            val sampleRate = if (audioFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                audioFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            } else 0

            outFile.parentFile?.mkdirs()
            if (outFile.exists()) outFile.delete()
            muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val outTrack = muxer.addTrack(audioFmt)
            muxer.start()
            muxStarted = true

            val buf = ByteBuffer.allocate(1024 * 1024)
            val info = MediaCodec.BufferInfo()
            var lastPtsUs = -1L
            val adtsClock = AdtsClock()
            var writtenSamples = 0

            while (true) {
                buf.clear()
                val sampleSize = extractor.readSampleData(buf, 0)
                if (sampleSize < 0) break
                val rawPts = extractor.sampleTime.coerceAtLeast(0L)
                val sf = extractor.sampleFlags
                @Suppress("DEPRECATION")
                var mf = 0
                if ((sf and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) mf = mf or MediaCodec.BUFFER_FLAG_KEY_FRAME
                if ((sf and MediaExtractor.SAMPLE_FLAG_PARTIAL_FRAME) != 0) mf = mf or MediaCodec.BUFFER_FLAG_PARTIAL_FRAME

                if (isAac && sampleRate > 0 && sampleSize >= 7 && isAdts(buf, 0)) {
                    lastPtsUs = writeAdtsFrames(muxer, outTrack, buf, sampleSize, rawPts, sampleRate, lastPtsUs, info, adtsClock)
                } else {
                    val pts = if (rawPts <= lastPtsUs) lastPtsUs + 1L else rawPts
                    lastPtsUs = pts
                    info.offset = 0
                    info.size = sampleSize
                    info.presentationTimeUs = pts
                    info.flags = mf
                    muxer.writeSampleData(outTrack, buf, info)
                }
                writtenSamples++
                if (durationUs > 0L && onProgress != null) {
                    val pct = ((rawPts * 100L) / durationUs).toInt().coerceIn(0, 99)
                    if (pct != lastPct) {
                        lastPct = pct
                        onProgress(pct)
                    }
                }
                extractor.advance()
            }
            if (writtenSamples == 0) {
                return ExtractResult(Status.NO_AUDIO_TRACK, message = "Empty audio track")
            }
            onProgress?.invoke(100)
            return ExtractResult(Status.OK, outputFile = outFile, durationUs = durationUs)
        } catch (e: Exception) {
            runCatching { if (outFile.exists()) outFile.delete() }
            return ExtractResult(Status.FAILED, message = e.message ?: "Extract failed")
        } finally {
            runCatching { extractor.release() }
            if (muxStarted) runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
        }
    }

    private fun isAdts(b: ByteBuffer, at: Int): Boolean =
        (b.get(at).toInt() and 0xFF) == 0xFF && (b.get(at + 1).toInt() and 0xF6) == 0xF0

    private class AdtsClock {
        var baseUs = Long.MIN_VALUE
        var frames = 0L
    }

    private fun writeAdtsFrames(
        muxer: MediaMuxer,
        track: Int,
        buf: ByteBuffer,
        size: Int,
        packetPtsUs: Long,
        sampleRate: Int,
        lastPts: Long,
        info: MediaCodec.BufferInfo,
        clock: AdtsClock
    ): Long {
        fun timeOf(frames: Long) = clock.baseUs + (frames * 1024L * 1_000_000L + sampleRate / 2) / sampleRate
        if (clock.baseUs == Long.MIN_VALUE || abs(packetPtsUs - timeOf(clock.frames)) > 100_000L) {
            clock.baseUs = packetPtsUs
            clock.frames = 0L
        }
        var pos = 0
        var last = lastPts
        while (pos + 7 <= size && isAdts(buf, pos)) {
            val b3 = buf.get(pos + 3).toInt() and 0xFF
            val b4 = buf.get(pos + 4).toInt() and 0xFF
            val b5 = buf.get(pos + 5).toInt() and 0xFF
            val b6 = buf.get(pos + 6).toInt() and 0xFF
            val frameLen = ((b3 and 0x03) shl 11) or (b4 shl 3) or ((b5 and 0xE0) shr 5)
            val header = if ((buf.get(pos + 1).toInt() and 0x01) == 0) 9 else 7
            if (frameLen <= header || pos + frameLen > size) break
            val pts = timeOf(clock.frames)
            val t = if (pts <= last) last + 1L else pts
            info.offset = pos + header
            info.size = frameLen - header
            info.presentationTimeUs = t
            info.flags = MediaCodec.BUFFER_FLAG_KEY_FRAME
            muxer.writeSampleData(track, buf, info)
            last = t
            clock.frames += (b6 and 0x03) + 1
            pos += frameLen
        }
        return last
    }
}
