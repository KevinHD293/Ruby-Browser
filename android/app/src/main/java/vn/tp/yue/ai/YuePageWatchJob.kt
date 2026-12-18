package vn.tp.yue.ai

import android.app.job.JobParameters
import android.app.job.JobService

/** Background check for [YuePageWatch]; pages are read the same way A Yue reads them. */
class YuePageWatchJob : JobService() {

    @Volatile private var worker: Thread? = null

    override fun onStartJob(params: JobParameters): Boolean {
        if (YuePageWatch.list(this).isEmpty()) {
            YuePageWatch.cancelJob(this)
            return false
        }
        worker = Thread {
            try {
                YueReaderClient(this).use { reader ->
                    YuePageWatch.runDue(this) { url -> YueAgentTools.readPageText(url, reader, 25_000L) }
                }
            } finally {
                jobFinished(params, false)
            }
        }.apply {
            name = "yue-page-watch"
            start()
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        worker?.interrupt()
        return true
    }
}
