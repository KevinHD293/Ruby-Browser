package vn.tp.yue.car

import android.app.PendingIntent
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.support.v4.media.MediaBrowserCompat
import android.support.v4.media.MediaDescriptionCompat
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.media.MediaBrowserServiceCompat
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import vn.tp.yue.R
import vn.tp.yue.media.MediaPlaybackService

/**
 * Media browser endpoint for Android Auto / Automotive head units.
 *
 * Two entry surfaces share this service:
 *  - Legacy projection path: AA probes the CAR_LAUNCHER component as a
 *    MediaBrowser for its player card (see [YueCarService] binder forwarding).
 *  - Parked-app path: AA lists this service directly as a media app.
 *
 * The browse tree exposes:
 *  - "Now playing": mirrors the live [MediaPlaybackService] session — tapping
 *    toggles play/pause and the session shows transport controls + artwork.
 *  - "Open Ruby Browser": launches the car browser activity.
 */
class YueCarMediaService : MediaBrowserServiceCompat() {

    private var session: MediaSessionCompat? = null
    private val handler = Handler(Looper.getMainLooper())
    private val artworkExecutor = Executors.newSingleThreadExecutor()
    private var artworkUrl = ""
    private var artworkBitmap: Bitmap? = null

    private val refresher = object : Runnable {
        override fun run() {
            publishNowPlaying()
            handler.postDelayed(this, REFRESH_MS)
        }
    }

    override fun onCreate() {
        super.onCreate()
        session = MediaSessionCompat(this, "YueCarMedia").apply {
            setCallback(object : MediaSessionCompat.Callback() {
                override fun onPlay() = sendCmd("PLAY")
                override fun onPause() = sendCmd("PAUSE")
                override fun onSkipToNext() = sendCmd("NEXT")
                override fun onSkipToPrevious() = sendCmd("PREV")
                override fun onFastForward() = sendCmd("SEEK_BY", 10)
                override fun onRewind() = sendCmd("SEEK_BY", -10)
                override fun onSeekTo(pos: Long) = sendCmd("SEEK_TO", (pos / 1000L).toInt())
                override fun onStop() = sendCmd("STOP_SESSION")
                override fun onPlayFromMediaId(mediaId: String?, extras: Bundle?) {
                    when (mediaId) {
                        MEDIA_ID_OPEN_BROWSER -> startActivity(
                            Intent(this@YueCarMediaService, YueCarActivity::class.java)
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        )
                        MEDIA_ID_NOW_PLAYING -> sendCmd("TOGGLE")
                    }
                }
            })
            setSessionActivity(
                PendingIntent.getActivity(
                    this@YueCarMediaService, 0,
                    Intent(this@YueCarMediaService, YueCarActivity::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
            )
            isActive = true
        }
        sessionToken = session!!.sessionToken
        publishNowPlaying()
        handler.postDelayed(refresher, REFRESH_MS)
    }

    private fun sendCmd(cmd: String, arg: Int = 0) {
        val np = MediaPlaybackService.nowPlaying
        MediaPlaybackService.remoteCommand(cmd, arg, np?.isIncognito == true)
    }

    /** Mirror the live playback snapshot into this session so AA's player card
     *  and transport controls reflect (and control) what Ruby is actually playing. */
    private fun publishNowPlaying() {
        val s = session ?: return
        val np = MediaPlaybackService.nowPlaying
        val now = SystemClock.elapsedRealtime()

        val actions = PlaybackStateCompat.ACTION_PLAY_PAUSE or
            PlaybackStateCompat.ACTION_PLAY or
            PlaybackStateCompat.ACTION_PAUSE or
            PlaybackStateCompat.ACTION_SKIP_TO_NEXT or
            PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS or
            PlaybackStateCompat.ACTION_FAST_FORWARD or
            PlaybackStateCompat.ACTION_REWIND or
            PlaybackStateCompat.ACTION_SEEK_TO or
            PlaybackStateCompat.ACTION_PLAY_FROM_MEDIA_ID

        val state = if (np == null) {
            PlaybackStateCompat.Builder()
                .setActions(actions)
                .setState(PlaybackStateCompat.STATE_NONE, 0, 1.0f)
                .build()
        } else {
            val position = if (np.playing && np.positionUpdatedAtElapsed > 0L) {
                np.positionMs + ((now - np.positionUpdatedAtElapsed) * np.playbackRate).toLong()
            } else {
                np.positionMs
            }
            PlaybackStateCompat.Builder()
                .setActions(actions)
                .setState(
                    if (np.playing) PlaybackStateCompat.STATE_PLAYING else PlaybackStateCompat.STATE_PAUSED,
                    position.coerceAtLeast(0L),
                    if (np.playing) np.playbackRate else 0.0f
                )
                .build()
        }
        s.setPlaybackState(state)

        val title = np?.title?.takeIf { it.isNotBlank() }
            ?: getString(R.string.app_name)
        val artist = np?.artist?.takeIf { it.isNotBlank() }
            ?: np?.siteHost?.takeIf { it.isNotBlank() }
            ?: ""
        val artUrl = np?.artworkUrl ?: ""
        if (artUrl != artworkUrl) {
            artworkUrl = artUrl
            artworkBitmap = null
            if (artUrl.isNotBlank()) fetchArtwork(artUrl)
        }
        val metaBuilder = MediaMetadataCompat.Builder()
            .putString(MediaMetadataCompat.METADATA_KEY_TITLE, title)
            .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, artist)
            .putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_TITLE, title)
            .putLong(MediaMetadataCompat.METADATA_KEY_DURATION, np?.durationMs ?: 0L)
        artworkBitmap?.let { metaBuilder.putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, it) }
        s.setMetadata(metaBuilder.build())
    }

    private fun fetchArtwork(url: String) {
        artworkExecutor.execute {
            val bmp = try {
                val conn = URL(url).openConnection() as HttpURLConnection
                conn.connectTimeout = 5000
                conn.readTimeout = 5000
                conn.instanceFollowRedirects = true
                conn.connect()
                if (conn.responseCode !in 200..299) return@execute
                val bytes = conn.inputStream.readBytes()
                conn.disconnect()
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            } catch (_: Exception) {
                null
            } ?: return@execute
            artworkBitmap = bmp
            handler.post { publishNowPlaying() }
        }
    }

    override fun onGetRoot(clientPackageName: String, clientUid: Int, rootHints: Bundle?): BrowserRoot? =
        BrowserRoot(MEDIA_ID_ROOT, null)

    override fun onLoadChildren(parentMediaId: String, result: Result<MutableList<MediaBrowserCompat.MediaItem>>) {
        if (parentMediaId != MEDIA_ID_ROOT) {
            result.sendResult(mutableListOf())
            return
        }
        val items = mutableListOf<MediaBrowserCompat.MediaItem>()

        val np = MediaPlaybackService.nowPlaying
        val nowTitle = np?.title?.takeIf { it.isNotBlank() }
        items += MediaBrowserCompat.MediaItem(
            MediaDescriptionCompat.Builder()
                .setMediaId(MEDIA_ID_NOW_PLAYING)
                .setTitle(nowTitle ?: getString(R.string.media_now_playing))
                .setDescription(getString(R.string.app_name))
                .build(),
            MediaBrowserCompat.MediaItem.FLAG_PLAYABLE
        )

        items += MediaBrowserCompat.MediaItem(
            MediaDescriptionCompat.Builder()
                .setMediaId(MEDIA_ID_OPEN_BROWSER)
                .setTitle(getString(R.string.car_open_browser))
                .setDescription(getString(R.string.app_name))
                .build(),
            MediaBrowserCompat.MediaItem.FLAG_PLAYABLE
        )
        result.sendResult(items)
    }

    override fun onDestroy() {
        handler.removeCallbacks(refresher)
        artworkExecutor.shutdownNow()
        session?.isActive = false
        session?.release()
        session = null
        super.onDestroy()
    }

    companion object {
        private const val REFRESH_MS = 1_000L
        const val MEDIA_ID_ROOT = "root"
        const val MEDIA_ID_OPEN_BROWSER = "open_car_browser"
        const val MEDIA_ID_NOW_PLAYING = "now_playing"
    }
}
