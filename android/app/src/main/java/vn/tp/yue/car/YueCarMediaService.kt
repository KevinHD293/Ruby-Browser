package vn.tp.yue.car

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import android.support.v4.media.MediaBrowserCompat
import android.support.v4.media.MediaDescriptionCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.media.MediaBrowserServiceCompat
import vn.tp.yue.R

/**
 * Minimal media browser endpoint for Android Auto's legacy projection path.
 *
 * AA connects to a CAR_LAUNCHER/projection app both as a car app AND as a
 * MediaBrowser (for the "now playing" player card). Without a service answering
 * MediaBrowserService binds the app can be ignored during car-app enumeration.
 *
 * The browse tree exposes a single "Open Ruby" item: AA lists this service as a
 * media app, so an empty tree would show "no items". Selecting it launches the
 * car browser activity.
 */
class YueCarMediaService : MediaBrowserServiceCompat() {

    private var session: MediaSessionCompat? = null

    override fun onCreate() {
        super.onCreate()
        val playbackState = PlaybackStateCompat.Builder()
            .setActions(
                PlaybackStateCompat.ACTION_PLAY_PAUSE or
                    PlaybackStateCompat.ACTION_PLAY or
                    PlaybackStateCompat.ACTION_PAUSE or
                    PlaybackStateCompat.ACTION_PLAY_FROM_MEDIA_ID
            )
            .setState(PlaybackStateCompat.STATE_NONE, 0, 1.0f)
            .build()
        session = MediaSessionCompat(this, "YueCarMedia").apply {
            setPlaybackState(playbackState)
            setSessionActivity(
                PendingIntent.getActivity(
                    this@YueCarMediaService, 0,
                    Intent(this@YueCarMediaService, YueCarActivity::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            )
            setCallback(object : MediaSessionCompat.Callback() {
                override fun onPlayFromMediaId(mediaId: String?, extras: Bundle?) {
                    if (mediaId == MEDIA_ID_OPEN_BROWSER) {
                        startActivity(
                            Intent(this@YueCarMediaService, YueCarActivity::class.java)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                    }
                }
            })
            setActive(true)
        }
        sessionToken = session!!.sessionToken
    }

    override fun onGetRoot(clientPackageName: String, clientUid: Int, rootHints: Bundle?): BrowserRoot? =
        BrowserRoot(MEDIA_ID_ROOT, null)

    override fun onLoadChildren(parentMediaId: String, result: Result<MutableList<MediaBrowserCompat.MediaItem>>) {
        if (parentMediaId != MEDIA_ID_ROOT) {
            result.sendResult(mutableListOf())
            return
        }
        val item = MediaBrowserCompat.MediaItem(
            MediaDescriptionCompat.Builder()
                .setMediaId(MEDIA_ID_OPEN_BROWSER)
                .setTitle(getString(R.string.car_open_browser))
                .setDescription(getString(R.string.app_name))
                .build(),
            MediaBrowserCompat.MediaItem.FLAG_PLAYABLE
        )
        result.sendResult(mutableListOf(item))
    }

    override fun onDestroy() {
        session?.release()
        session = null
        super.onDestroy()
    }

    companion object {
        const val MEDIA_ID_ROOT = "root"
        const val MEDIA_ID_OPEN_BROWSER = "open_car_browser"
    }
}
