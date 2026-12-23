package vn.tp.yue.car

import android.content.Intent
import android.os.Bundle
import android.support.v4.media.MediaBrowserCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.media.MediaBrowserServiceCompat

/**
 * Minimal media browser endpoint for Android Auto's legacy projection path.
 *
 * AA connects to a CAR_LAUNCHER/projection app both as a car app AND as a
 * MediaBrowser (for the "now playing" player card). Without a service answering
 * MediaBrowserService binds the app can be ignored during car-app enumeration.
 * This service satisfies that bind; Ruby's real playback keeps using the
 * framework MediaSession in MediaPlaybackService.
 */
class YueCarMediaService : MediaBrowserServiceCompat() {

    private var session: MediaSessionCompat? = null

    override fun onCreate() {
        super.onCreate()
        val playbackState = PlaybackStateCompat.Builder()
            .setActions(PlaybackStateCompat.ACTION_PLAY_PAUSE or PlaybackStateCompat.ACTION_PLAY or PlaybackStateCompat.ACTION_PAUSE)
            .setState(PlaybackStateCompat.STATE_NONE, 0, 1.0f)
            .build()
        session = MediaSessionCompat(this, "YueCarMedia").apply {
            setPlaybackState(playbackState)
            setActive(true)
        }
        sessionToken = session!!.sessionToken
    }

    override fun onGetRoot(clientPackageName: String, clientUid: Int, rootHints: Bundle?): BrowserRoot? =
        BrowserRoot(MEDIA_ID_ROOT, null)

    override fun onLoadChildren(parentMediaId: String, result: Result<MutableList<MediaBrowserCompat.MediaItem>>) {
        result.sendResult(mutableListOf())
    }

    override fun onDestroy() {
        session?.release()
        session = null
        super.onDestroy()
    }

    companion object {
        const val MEDIA_ID_ROOT = "root"
    }
}
