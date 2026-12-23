package vn.tp.yue.car

import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.util.Log
import androidx.media.MediaBrowserServiceCompat
import com.google.android.apps.auto.sdk.CarActivity
import com.google.android.apps.auto.sdk.CarActivityService
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Legacy projection service: makes Ruby appear in Android Auto app lists on
 * head units / AA versions that enumerate CATEGORY_PROJECTION services
 * (the "old school" trick used by CarWeb and the original AABrowser).
 *
 * Also forwards MediaBrowserService binds to [YueCarMediaService], the same
 * way CarWeb's CarService does — AA probes the projection component as a
 * media browser for its player card.
 */
class YueCarService : CarActivityService() {

    private val mediaReady = CountDownLatch(1)

    @Volatile
    private var mediaBinder: IBinder? = null
    private var mediaBound = false

    private val mediaConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            mediaBinder = service
            mediaReady.countDown()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            mediaBinder = null
        }
    }

    private val mediaForward = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            mediaReady.await(MEDIA_WAIT_MS, TimeUnit.MILLISECONDS)
            val target = mediaBinder
            if (target == null) {
                Log.w(TAG, "Media service not available")
                return false
            }
            return target.transact(code, data, reply, flags)
        }
    }

    override fun getCarActivity(): Class<out CarActivity> =
        YueCarActivityAuto::class.java

    override fun onBind(intent: Intent?): IBinder? {
        if (intent?.action != MediaBrowserServiceCompat.SERVICE_INTERFACE) return super.onBind(intent)
        if (!mediaBound) {
            val media = Intent(MediaBrowserServiceCompat.SERVICE_INTERFACE)
                .setComponent(ComponentName(this, YueCarMediaService::class.java))
            mediaBound = bindService(media, mediaConnection, BIND_AUTO_CREATE)
        }
        return mediaForward
    }

    override fun onUnbind(intent: Intent?): Boolean =
        if (intent?.action == MediaBrowserServiceCompat.SERVICE_INTERFACE) false else super.onUnbind(intent)

    override fun onDestroy() {
        if (mediaBound) unbindService(mediaConnection)
        mediaBound = false
        super.onDestroy()
    }

    companion object {
        private const val TAG = "YueCarService"
        private const val MEDIA_WAIT_MS = 5_000L
    }
}
