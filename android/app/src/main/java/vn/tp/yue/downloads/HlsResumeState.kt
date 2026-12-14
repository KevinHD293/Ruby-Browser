package vn.tp.yue.downloads

import android.content.Context
import java.io.File

/**
 * Where an HLS download stopped, kept next to its temp files so a pause, a network wait or
 * Retry carries on from the last whole segment instead of starting over.
 */
class HlsResumeState private constructor(private val file: File) {
    var audioUrl: String = ""
    var audioOnly: Boolean = false
    /** Segments done and bytes they wrote, video (or the only track) then separate audio. */
    var videoSegs: Int = 0
    var videoBytes: Long = 0L
    var videoDone: Boolean = false
    var videoFmp4: Boolean = false
    var audioSegs: Int = 0
    var audioBytes: Long = 0L

    fun save() {
        runCatching {
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(
                listOf(
                    "audio=$audioUrl".replace('\n', ' '),
                    "audioOnly=${if (audioOnly) 1 else 0}",
                    "v=$videoSegs,$videoBytes,${if (videoDone) 1 else 0},${if (videoFmp4) 1 else 0}",
                    "a=$audioSegs,$audioBytes"
                ).joinToString("\n"),
                Charsets.UTF_8
            )
            tmp.renameTo(file)
        }
    }

    companion object {
        fun primaryFile(ctx: Context, taskId: Long) = File(DownloadCoordinator.partDir(ctx), "hls_${taskId}_v.tmp")
        fun audioFile(ctx: Context, taskId: Long) = File(DownloadCoordinator.partDir(ctx), "hls_${taskId}_a.tmp")
        fun muxFile(ctx: Context, taskId: Long) = File(DownloadCoordinator.partDir(ctx), "hls_${taskId}_mux.mp4")
        private fun stateFile(ctx: Context, taskId: Long) = File(DownloadCoordinator.partDir(ctx), "hls_${taskId}.state")

        fun load(ctx: Context, taskId: Long): HlsResumeState? {
            val f = stateFile(ctx, taskId)
            if (!f.isFile) return null
            return runCatching {
                val st = HlsResumeState(f)
                for (line in f.readLines(Charsets.UTF_8)) {
                    val k = line.substringBefore('=')
                    val v = line.substringAfter('=', "")
                    when (k) {
                        "audio" -> st.audioUrl = v
                        "audioOnly" -> st.audioOnly = v == "1"
                        "v" -> v.split(',').let {
                            st.videoSegs = it.getOrNull(0)?.toIntOrNull() ?: 0
                            st.videoBytes = it.getOrNull(1)?.toLongOrNull() ?: 0L
                            st.videoDone = it.getOrNull(2) == "1"
                            st.videoFmp4 = it.getOrNull(3) == "1"
                        }
                        "a" -> v.split(',').let {
                            st.audioSegs = it.getOrNull(0)?.toIntOrNull() ?: 0
                            st.audioBytes = it.getOrNull(1)?.toLongOrNull() ?: 0L
                        }
                    }
                }
                st
            }.getOrNull()
        }

        /** Saved state for the task, or a fresh one for these tracks (dropping stale temp files). */
        fun forTask(ctx: Context, taskId: Long, audioUrl: String, audioOnly: Boolean): HlsResumeState {
            load(ctx, taskId)?.takeIf { it.audioUrl == audioUrl && it.audioOnly == audioOnly }?.let { return it }
            clear(ctx, taskId)
            return HlsResumeState(stateFile(ctx, taskId)).apply {
                this.audioUrl = audioUrl
                this.audioOnly = audioOnly
                save()
            }
        }

        fun clear(ctx: Context, taskId: Long) {
            for (f in listOf(primaryFile(ctx, taskId), audioFile(ctx, taskId), muxFile(ctx, taskId), stateFile(ctx, taskId))) {
                runCatching { f.delete() }
            }
        }

        /** Temp files of HLS and DASH downloads no record points at any more. */
        fun pruneOrphans(ctx: Context, liveIds: Set<Long>) {
            // DASH downloads keep their two tracks the same way (dash_<id>_v.part, ...).
            val re = Regex("^(?:hls|dash)_(-?\\d+)(_v\\.tmp|_a\\.tmp|_mux\\.mp4|\\.state|_v\\.part|_a\\.part|_v\\.part\\.meta|_a\\.part\\.meta|\\.audio)$")
            DownloadCoordinator.partDir(ctx).listFiles()?.forEach { f ->
                val id = re.find(f.name)?.groupValues?.get(1)?.toLongOrNull() ?: return@forEach
                if (id !in liveIds) runCatching { f.delete() }
            }
        }
    }
}
