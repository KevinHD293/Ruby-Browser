package vn.tp.yue.media

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import vn.tp.yue.nativecore.YueNative
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer

/**
 * Lightweight on-device MP3 encoder (default 192 kbps CBR):
 * Android MediaExtractor + MediaCodec decodes AAC / Opus / Vorbis / FLAC / WAV / MP4 to 16-bit PCM,
 * then streams PCM chunks through vendored `libmp3lame` (LGPL-2.0+) inside `libyue_core.so`.
 */
object Mp3Transcoder {

    const val DEFAULT_BITRATE_KBPS = 192

    enum class Status {
        OK,
        NO_AUDIO_TRACK,
        UNSUPPORTED_CODEC,
        CANCELLED,
        FAILED
    }

    data class ConvertResult(
        val status: Status,
        val outputFile: File? = null,
        val bytesWritten: Long = 0L,
        val message: String = ""
    )

    fun convertToMp3(
        ctx: Context,
        inputUri: Uri,
        outFile: File,
        bitrateKbps: Int = DEFAULT_BITRATE_KBPS,
        isCancelled: () -> Boolean = { false },
        onProgress: ((Int) -> Unit)? = null
    ): ConvertResult = convertInternal(outFile, bitrateKbps, isCancelled, onProgress) { ext ->
        ext.setDataSource(ctx, inputUri, null)
    }

    fun convertToMp3(
        inputFile: File,
        outFile: File,
        bitrateKbps: Int = DEFAULT_BITRATE_KBPS,
        isCancelled: () -> Boolean = { false },
        onProgress: ((Int) -> Unit)? = null
    ): ConvertResult = convertInternal(outFile, bitrateKbps, isCancelled, onProgress) { ext ->
        ext.setDataSource(inputFile.absolutePath)
    }

    private fun convertInternal(
        outFile: File,
        bitrateKbps: Int,
        isCancelled: () -> Boolean,
        onProgress: ((Int) -> Unit)?,
        bindSource: (MediaExtractor) -> Unit
    ): ConvertResult {
        val extractor = MediaExtractor()
        var decoder: MediaCodec? = null
        var decoderStarted = false
        var lameHandle = 0L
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
                return ConvertResult(Status.NO_AUDIO_TRACK, message = "No audio track")
            }

            extractor.selectTrack(audioIdx)
            val durationUs = if (audioFmt.containsKey(MediaFormat.KEY_DURATION)) {
                audioFmt.getLong(MediaFormat.KEY_DURATION)
            } else 0L
            var sampleRate = if (audioFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                audioFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            } else 44_100
            var channels = if (audioFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                audioFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            } else 2

            decoder = try {
                MediaCodec.createDecoderByType(audioMime)
            } catch (e: Exception) {
                return ConvertResult(Status.UNSUPPORTED_CODEC, message = "Unsupported audio codec: $audioMime")
            }
            decoder.configure(audioFmt, null, null, 0)
            decoder.start()
            decoderStarted = true

            outFile.parentFile?.mkdirs()
            if (outFile.exists()) outFile.delete()

            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var totalBytes = 0L
            var pcmScratch = ByteArray(16 * 1024)
            var mp3Scratch = ByteArray(32 * 1024)
            var downmixScratch = ByteArray(0)

            BufferedOutputStream(FileOutputStream(outFile), 32 * 1024).use { out ->
                while (!outputDone) {
                    if (isCancelled()) {
                        return ConvertResult(Status.CANCELLED, message = "Cancelled")
                    }
                    if (!inputDone) {
                        val inIdx = decoder.dequeueInputBuffer(10_000L)
                        if (inIdx >= 0) {
                            val inBuf = decoder.getInputBuffer(inIdx)
                            if (inBuf != null) {
                                inBuf.clear()
                                val sampleSize = extractor.readSampleData(inBuf, 0)
                                if (sampleSize < 0) {
                                    decoder.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                    inputDone = true
                                } else {
                                    val pts = extractor.sampleTime.coerceAtLeast(0L)
                                    decoder.queueInputBuffer(inIdx, 0, sampleSize, pts, 0)
                                    extractor.advance()
                                }
                            }
                        }
                    }

                    val outIdx = decoder.dequeueOutputBuffer(info, 10_000L)
                    when {
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val of = decoder.outputFormat
                            if (of.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                                sampleRate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            }
                            if (of.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                                channels = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            }
                            if (lameHandle == 0L) {
                                val encCh = channels.coerceIn(1, 2)
                                lameHandle = YueNative.nativeLameInit(sampleRate, encCh, bitrateKbps)
                                if (lameHandle == 0L) {
                                    return ConvertResult(Status.FAILED, message = "MP3 encoder init failed")
                                }
                            }
                        }
                        outIdx >= 0 -> {
                            val outBuf: ByteBuffer? = decoder.getOutputBuffer(outIdx)
                            if (outBuf != null && info.size > 0) {
                                if (lameHandle == 0L) {
                                    val encCh = channels.coerceIn(1, 2)
                                    lameHandle = YueNative.nativeLameInit(sampleRate, encCh, bitrateKbps)
                                    if (lameHandle == 0L) {
                                        return ConvertResult(Status.FAILED, message = "MP3 encoder init failed")
                                    }
                                }
                                outBuf.position(info.offset)
                                outBuf.limit(info.offset + info.size)
                                if (pcmScratch.size < info.size) {
                                    pcmScratch = ByteArray(info.size)
                                }
                                outBuf.get(pcmScratch, 0, info.size)

                                val feedBytes: ByteArray
                                val feedLen: Int
                                if (channels > 2) {
                                    val frameSize = channels * 2
                                    val frames = info.size / frameSize
                                    val needed = frames * 4
                                    if (downmixScratch.size < needed) downmixScratch = ByteArray(needed)
                                    for (f in 0 until frames) {
                                        val src = f * frameSize
                                        val dst = f * 4
                                        downmixScratch[dst] = pcmScratch[src]
                                        downmixScratch[dst + 1] = pcmScratch[src + 1]
                                        downmixScratch[dst + 2] = pcmScratch[src + 2]
                                        downmixScratch[dst + 3] = pcmScratch[src + 3]
                                    }
                                    feedBytes = downmixScratch
                                    feedLen = needed
                                } else {
                                    feedBytes = pcmScratch
                                    feedLen = info.size
                                }

                                val neededOut = (feedLen * 5) / 4 + 7200
                                if (mp3Scratch.size < neededOut) {
                                    mp3Scratch = ByteArray(neededOut)
                                }
                                val written = YueNative.nativeLameEncodeInterleaved(lameHandle, feedBytes, feedLen, mp3Scratch)
                                if (written < 0) {
                                    return ConvertResult(Status.FAILED, message = "MP3 encode error $written")
                                }
                                if (written > 0) {
                                    out.write(mp3Scratch, 0, written)
                                    totalBytes += written
                                }
                            }
                            decoder.releaseOutputBuffer(outIdx, false)
                            if (durationUs > 0L && onProgress != null) {
                                val pct = ((info.presentationTimeUs * 100L) / durationUs).toInt().coerceIn(0, 99)
                                if (pct != lastPct) {
                                    lastPct = pct
                                    onProgress(pct)
                                }
                            }
                            if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                outputDone = true
                            }
                        }
                    }
                }

                if (lameHandle != 0L) {
                    val flushed = YueNative.nativeLameFlush(lameHandle, mp3Scratch)
                    if (flushed > 0) {
                        out.write(mp3Scratch, 0, flushed)
                        totalBytes += flushed
                    }
                }
                out.flush()
            }

            if (totalBytes <= 0L) {
                runCatching { if (outFile.exists()) outFile.delete() }
                return ConvertResult(Status.NO_AUDIO_TRACK, message = "Empty encoded output")
            }
            onProgress?.invoke(100)
            return ConvertResult(Status.OK, outputFile = outFile, bytesWritten = totalBytes)
        } catch (e: Exception) {
            runCatching { if (outFile.exists()) outFile.delete() }
            return ConvertResult(Status.FAILED, message = e.message ?: "Convert failed")
        } finally {
            if (lameHandle != 0L) runCatching { YueNative.nativeLameClose(lameHandle) }
            if (decoderStarted) runCatching { decoder?.stop() }
            runCatching { decoder?.release() }
            runCatching { extractor.release() }
        }
    }
}
