package vn.tp.yue.media

import android.content.Context
import android.webkit.WebView
import androidx.webkit.WebViewCompat
import androidx.webkit.WebViewFeature
import java.util.concurrent.ConcurrentHashMap
import org.json.JSONObject
import vn.tp.yue.core.TabManager
import vn.tp.yue.data.YuePrefsClient
import vn.tp.yue.downloads.DownloadCoordinator
import vn.tp.yue.nativecore.YueNative

/**
 * Coordinates Brave-grade Background Playback + Via Media Sniffer over androidx.webkit
 * `addDocumentStartJavaScript` + `addWebMessageListener` (modern origin-verified WebMessage channel).
 */
class BackgroundMediaController(
    private val context: Context,
    private val snifferRegistry: MediaSnifferRegistry,
    private val callbacks: Callbacks,
    private val isIncognito: Boolean = false
) {
    interface Callbacks {
        fun onMediaStateUpdated(tab: TabManager.BrowserTab, playing: Boolean, isVideo: Boolean, videoW: Int, videoH: Int)
        fun onSniffedMediaAdded(tab: TabManager.BrowserTab)
        fun onElementBlockedSelector(host: String, selector: String)
        fun onTranslateMessage(tab: TabManager.BrowserTab, type: String, payload: JSONObject)
        fun onCredentialSubmitted(tab: TabManager.BrowserTab, host: String, username: String, password: String)
        fun onAutofillFocus(tab: TabManager.BrowserTab, host: String, hasPwd: Boolean)
        /** Size of the video that is fullscreen in [tab] (any frame). */
        fun onFullscreenVideoSize(tab: TabManager.BrowserTab, videoW: Int, videoH: Int) {}
        /** Captured frame data URL during seek scrub in fullscreen. */
        fun onFullscreenVideoPreview(tab: TabManager.BrowserTab, dataUrl: String) {}
        /** YouTube storyboard spec + Most Replayed heatmap intensities. */
        fun onYouTubeVideoMeta(tab: TabManager.BrowserTab, storyboardSpec: String, heatmap: FloatArray) {}
        /** Rich player metadata: qualities, chapters, caption tracks, prev/next availability. */
        fun onPlayerMeta(tab: TabManager.BrowserTab, meta: YuePlayerMeta) {}
        /** Captured snapshot frame from `<video>` canvas (`""` if tainted/protected). */
        fun onVideoFrameCaptured(tab: TabManager.BrowserTab, dataUrl: String) {}
        /** User tapped on an inline video player: reveal the inline pill toolbar temporarily. */
        fun onInlinePlayerTap(tab: TabManager.BrowserTab) {}
        /** Current active tab ID so background media tabs cannot hijack MediaSession from the active tab. */
        fun activeTabId(): Int = -1
        /** A tap landed on a player ([on]) or elsewhere; [href] is the visible link under it, if any, [here] when it opens in this tab. */
        fun onPlayerGuardTap(tab: TabManager.BrowserTab, on: Boolean, href: String, here: Boolean, pageHasPlayer: Boolean) {}
        /** The page tried to leave ([isForm]) or open a window right after a tap on the player. */
        fun onPlayerGuardBlocked(tab: TabManager.BrowserTab, url: String, isForm: Boolean) {}
    }

    data class TopPageMediaMeta(
        val title: String,
        val artist: String,
        val artworkUrl: String
    )

    data class ActiveMediaMeta(
        val tabId: Int,
        val title: String,
        val artist: String,
        val siteHost: String,
        val artworkUrl: String,
        val playing: Boolean,
        val durationMs: Long,
        val positionMs: Long,
        val videoW: Int,
        val videoH: Int,
        val rate: Float = 1f,
        val bufferedEndMs: Long = 0L,
        val buffering: Boolean = false,
        val muted: Boolean = false,
        val loop: Boolean = false
    )

    private val topMetaMap = ConcurrentHashMap<Int, TopPageMediaMeta>()

    @Volatile
    var latestMedia: ActiveMediaMeta? = null
        private set

    fun clearTabMeta(tabId: Int) {
        topMetaMap.remove(tabId)
    }

    private val docStartJs: String by lazy {
        context.assets.open("js/bg_play_bridge.js").bufferedReader().use { it.readText() }
            .let(vn.tp.yue.core.YuePageGuard::wrap)
    }

    fun attachToWebView(wv: WebView, tab: TabManager.BrowserTab) {
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_MESSAGE_LISTENER)) {
            WebViewCompat.addWebMessageListener(
                wv,
                "__yueChannel",
                setOf("*")
            ) { _, message, sourceOrigin, isMainFrame, _ ->
                val payload = message.data ?: return@addWebMessageListener
                handleMessage(tab, sourceOrigin.toString(), payload, isMainFrame)
            }
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            WebViewCompat.addDocumentStartJavaScript(wv, docStartJs, setOf("*"))
        }
    }

    fun injectFallbackIfNeeded(wv: WebView) {
        if (!WebViewFeature.isFeatureSupported(WebViewFeature.DOCUMENT_START_SCRIPT)) {
            wv.evaluateJavascript(docStartJs, null)
        }
        val bgOn = YuePrefsClient.getBool(context, YuePrefsClient.KEY_BG_PLAY, true)
        sendControl(wv, "SET_BG", if (bgOn) "true" else "false")
    }

    fun sendControl(wv: WebView?, cmd: String, jsArgExpr: String = "null") {
        wv ?: return
        wv.post {
            wv.evaluateJavascript(
                "if(window.__yueControl){window.__yueControl('$cmd',$jsArgExpr);}",
                null
            )
        }
    }

    fun onAppEnteringBackground(activeTab: TabManager.BrowserTab?) {
        val bgOn = YuePrefsClient.getBool(context, YuePrefsClient.KEY_BG_PLAY, true)
        if (!bgOn) return
        val tab = activeTab ?: return
        val meta = latestMedia
        if (vn.tp.yue.userscripts.YueReadingSession.isActiveFor(tab.id)) {
            // Keep the page alive for the read-aloud script; its session already owns the notification.
            sendControl(tab.webView, "ENTER_BG_WINDOW")
            return
        }
        if (tab.isMediaProtected() || (meta != null && meta.tabId == tab.id && meta.playing)) {
            sendControl(tab.webView, "ENTER_BG_WINDOW")
            MediaPlaybackService.updateOrStart(
                context,
                title = meta?.title?.ifBlank { tab.title } ?: tab.title,
                artist = meta?.artist ?: YueNative.nativeExtractHost(tab.url),
                siteHost = meta?.siteHost ?: YueNative.nativeExtractHost(tab.url),
                artworkUrl = if (isIncognito) "" else meta?.artworkUrl ?: "",
                playing = true,
                durationMs = meta?.durationMs ?: 0L,
                positionMs = meta?.positionMs ?: 0L,
                isIncognito = isIncognito
            )
        }
    }

    private fun isNhacQuanHost(host: String): Boolean =
        host == "nhacquan.io.vn" || host.endsWith(".nhacquan.io.vn")

    private fun looksLikeYoutubeString(value: String): Boolean {
        val v = value.trim().lowercase()
        return v == "youtube" || v == "youtu.be" || v == "youtube.com" || v.endsWith(".youtube.com")
    }

    private fun handleMessage(tab: TabManager.BrowserTab, origin: String, rawJson: String, isMainFrame: Boolean) {
        val obj = try {
            JSONObject(rawJson)
        } catch (_: Exception) {
            return
        }
        when (obj.optString("type")) {
            "INLINE_HLS_TEXT" -> {
                val text = obj.optString("text", "")
                val pageUrl = obj.optString("pageUrl", tab.url)
                if (text.startsWith("#EXTM3U") && text.length < 4_000_000) {
                    val dir = java.io.File(context.noBackupFilesDir ?: context.filesDir, "downloads").apply { mkdirs() }
                    val f = java.io.File(dir, "inline_${(pageUrl + text.length).hashCode().toUInt()}.m3u8")
                    runCatching { f.writeText(text, Charsets.UTF_8) }
                    val name = vn.tp.yue.downloads.DownloadCoordinator.sanitizeFileName(tab.title.ifBlank { "stream" }.take(80)) + ".mp4"
                    val added = snifferRegistry.recordExtracted(
                        tab.id,
                        MediaSnifferRegistry.MediaItem(
                            url = "file://${f.absolutePath}",
                            category = 1,
                            badge = "HLS",
                            priority = 90,
                            filename = name,
                            pageUrl = pageUrl,
                            isHls = true,
                            contentType = "application/vnd.apple.mpegurl"
                        )
                    )
                    if (added) callbacks.onSniffedMediaAdded(tab)
                }
            }
            "TOP_MEDIA_META" -> {
                if (!isMainFrame) return
                val t = obj.optString("title", "").trim()
                val a = obj.optString("artist", "").trim()
                val art = obj.optString("artwork", "").trim()
                val prev = topMetaMap[tab.id]
                val updated = TopPageMediaMeta(
                    title = t.ifBlank { prev?.title ?: "" },
                    artist = a.ifBlank { prev?.artist ?: "" },
                    artworkUrl = art.ifBlank { prev?.artworkUrl ?: "" }
                )
                topMetaMap[tab.id] = updated
                val cur = latestMedia
                if (cur != null && cur.tabId == tab.id && MediaPlaybackService.isSessionActiveInProcess() &&
                    YuePrefsClient.getBool(context, YuePrefsClient.KEY_BG_PLAY, true)
                ) {
                    val pageHost = YueNative.nativeExtractHost(tab.url).lowercase()
                    val nhacQuan = isNhacQuanHost(pageHost)
                    val title = if (nhacQuan) updated.title.ifBlank { cur.title } else cur.title
                    val cleanArtist = if (nhacQuan && looksLikeYoutubeString(updated.artist)) "" else updated.artist
                    val artist = if (nhacQuan) {
                        if (cleanArtist.isNotBlank() && !cleanArtist.equals(pageHost, true)) "$cleanArtist \u2022 $pageHost" else pageHost
                    } else {
                        cleanArtist.ifBlank { cur.artist }
                    }
                    val artwork = if (isIncognito) "" else updated.artworkUrl.ifBlank { cur.artworkUrl }
                    latestMedia = cur.copy(title = title, artist = artist, siteHost = pageHost, artworkUrl = artwork)
                    MediaPlaybackService.updateOrStart(context, title, artist, pageHost, artwork, cur.playing, cur.durationMs, cur.positionMs, isIncognito = isIncognito)
                }
            }
            "MEDIA_STATE" -> {
                val playing = obj.optBoolean("playing", false)
                val isVideo = obj.optBoolean("isVideo", false)
                val rawTitle = obj.optString("title", "").trim()
                val rawArtist = obj.optString("artist", "").trim()
                val rawArtwork = obj.optString("artwork", "").trim()
                val dur = obj.optLong("durationMs", 0L)
                val pos = obj.optLong("positionMs", 0L)
                val vw = obj.optInt("videoW", 16)
                val vh = obj.optInt("videoH", 9)

                val pageHost = YueNative.nativeExtractHost(tab.url).lowercase()
                val nhacQuan = isNhacQuanHost(pageHost)
                val topMeta = if (isMainFrame) {
                    val merged = TopPageMediaMeta(
                        title = rawTitle.ifBlank { topMetaMap[tab.id]?.title ?: "" },
                        artist = if (nhacQuan && looksLikeYoutubeString(rawArtist)) "" else rawArtist.ifBlank { topMetaMap[tab.id]?.artist ?: "" },
                        artworkUrl = rawArtwork.ifBlank { topMetaMap[tab.id]?.artworkUrl ?: "" }
                    )
                    topMetaMap[tab.id] = merged
                    merged
                } else {
                    topMetaMap[tab.id]
                }

                val title = when {
                    nhacQuan -> topMeta?.title?.takeIf { it.isNotBlank() }
                        ?: tab.title.takeIf { it.isNotBlank() && !looksLikeYoutubeString(it) }
                        ?: rawTitle.takeIf { it.isNotBlank() && !looksLikeYoutubeString(it) }
                        ?: pageHost
                    isMainFrame && rawTitle.isNotEmpty() -> rawTitle
                    else -> tab.title.ifBlank { rawTitle }
                }

                val cleanArtist = if (nhacQuan) {
                    val candidate = topMeta?.artist?.takeIf { it.isNotBlank() } ?: if (isMainFrame) rawArtist else ""
                    if (looksLikeYoutubeString(candidate)) "" else candidate
                } else {
                    if (!isMainFrame && !pageHost.endsWith("youtube.com") && looksLikeYoutubeString(rawArtist)) "" else rawArtist
                }

                val artist = if (nhacQuan) {
                    if (cleanArtist.isNotEmpty() && !cleanArtist.equals(pageHost, true) && !cleanArtist.contains(pageHost, true)) {
                        "$cleanArtist \u2022 $pageHost"
                    } else {
                        pageHost
                    }
                } else {
                    cleanArtist.ifBlank { pageHost }
                }

                val artworkUrl = if (isIncognito) {
                    ""
                } else if (nhacQuan) {
                    topMeta?.artworkUrl?.takeIf { it.isNotBlank() } ?: rawArtwork
                } else {
                    rawArtwork.ifBlank { topMeta?.artworkUrl ?: "" }
                }

                tab.isMediaPlaying = playing
                val realVideo = isVideo && vw >= 120 && vh >= 80
                tab.isVideoPlaying = playing && realVideo
                if (realVideo) {
                    val vb = obj.optInt("videoBottomCss", 0)
                    if (vb > 0) tab.inlineVideoBottomCss = vb
                }
                if (playing) {
                    tab.lastMediaPlayingMs = System.currentTimeMillis()
                    if (realVideo) {
                        tab.lastVideoPlayingMs = System.currentTimeMillis()
                    }
                }
                val prevLatest = latestMedia
                val activeId = callbacks.activeTabId()
                val prevIsActivePlaying = prevLatest != null && prevLatest.playing &&
                    prevLatest.tabId != tab.id && prevLatest.tabId == activeId
                val isCurrentPlayingOwner = !prevIsActivePlaying &&
                    (prevLatest == null || !prevLatest.playing || prevLatest.tabId == tab.id || tab.id == activeId || playing)
                val safePos = if (pos == 0L && prevLatest?.tabId == tab.id && prevLatest.positionMs > 5_000L && !obj.optBoolean("seeked", false)) {
                    prevLatest.positionMs
                } else pos
                val playbackRate = obj.optDouble("rate", 1.0).toFloat().coerceIn(0.25f, 4.0f)
                val bufferedEndMs = obj.optLong("bufferedEndMs", 0L).coerceAtLeast(0L)
                val buffering = obj.optBoolean("buffering", false)
                val muted = obj.optBoolean("muted", false)
                val loop = obj.optBoolean("loop", false)
                if (isCurrentPlayingOwner) {
                    latestMedia = ActiveMediaMeta(
                        tab.id, title, artist, pageHost, artworkUrl, playing, dur, safePos, vw, vh,
                        rate = playbackRate, bufferedEndMs = bufferedEndMs, buffering = buffering, muted = muted, loop = loop
                    )
                }
                callbacks.onMediaStateUpdated(tab, playing, realVideo, vw, vh)

                val bgOn = YuePrefsClient.getBool(context, YuePrefsClient.KEY_BG_PLAY, true)
                val forceSeek = obj.optBoolean("seeked", false)
                if (!isIncognito && realVideo && dur >= 180_000L && safePos >= 30_000L && tab.url.startsWith("http")) {
                    vn.tp.yue.data.YueContinueWatching.record(context, tab.url, title, safePos / 1000.0, dur / 1000.0)
                }
                if (vn.tp.yue.userscripts.YueReadingSession.isActiveFor(tab.id)) {
                    // Read-aloud audio (e.g. Azure voice) plays through a page <audio>; the reading
                    // session already owns the media notification, so do not overwrite it.
                } else if (bgOn && playing && isCurrentPlayingOwner) {
                    MediaPlaybackService.updateOrStart(context, title, artist, pageHost, artworkUrl, true, dur, safePos, isIncognito = isIncognito, forcePositionPush = forceSeek, playbackRate = playbackRate)
                } else if (!playing && latestMedia?.tabId == tab.id && MediaPlaybackService.isSessionActiveInProcess()) {
                    MediaPlaybackService.updateOrStart(context, title, artist, pageHost, artworkUrl, false, dur, safePos, isIncognito = isIncognito, forcePositionPush = forceSeek, playbackRate = playbackRate)
                }
            }
            "FS_VIDEO" -> {
                val w = obj.optInt("w", 0)
                val h = obj.optInt("h", 0)
                if (w in 1..16384 && h in 1..16384) callbacks.onFullscreenVideoSize(tab, w, h)
            }
            "FS_PREVIEW" -> {
                val img = obj.optString("img", "")
                if (img.startsWith("data:image/")) callbacks.onFullscreenVideoPreview(tab, img)
            }
            "YT_META" -> {
                val sb = obj.optString("sb", "")
                val arr = obj.optJSONArray("hm")
                val hm = if (arr != null && arr.length() >= 10) {
                    FloatArray(arr.length()) { i -> arr.optDouble(i, 0.0).toFloat().coerceIn(0f, 1f) }
                } else FloatArray(0)
                callbacks.onYouTubeVideoMeta(tab, sb, hm)
            }
            "PLAYER_META" -> {
                val qArr = obj.optJSONArray("qualities")
                val qualities = ArrayList<YueQualityOption>()
                if (qArr != null) {
                    for (i in 0 until qArr.length().coerceAtMost(16)) {
                        val o = qArr.optJSONObject(i) ?: continue
                        val id = o.optString("id", "")
                        if (id.isNotEmpty()) qualities += YueQualityOption(id, o.optString("label", id), o.optBoolean("active", false))
                    }
                }
                val cArr = obj.optJSONArray("chapters")
                val chapters = ArrayList<YueVideoChapter>()
                if (cArr != null) {
                    for (i in 0 until cArr.length().coerceAtMost(32)) {
                        val o = cArr.optJSONObject(i) ?: continue
                        val ct = o.optString("title", "").take(120)
                        val sec = o.optLong("startSec", -1L)
                        if (ct.isNotEmpty() && sec >= 0L) chapters += YueVideoChapter(ct, sec)
                    }
                }
                val tArr = obj.optJSONArray("captions")
                val captions = ArrayList<YueCaptionTrack>()
                if (tArr != null) {
                    for (i in 0 until tArr.length().coerceAtMost(24)) {
                        val o = tArr.optJSONObject(i) ?: continue
                        captions += YueCaptionTrack(
                            index = o.optInt("index", i),
                            label = o.optString("label", "").take(60),
                            lang = o.optString("lang", "").take(16),
                            isActive = o.optBoolean("active", false)
                        )
                    }
                }
                val aArr = obj.optJSONArray("audioTracks")
                val audioTracks = ArrayList<YueAudioTrackOption>()
                if (aArr != null) {
                    for (i in 0 until aArr.length().coerceAtMost(24)) {
                        val o = aArr.optJSONObject(i) ?: continue
                        val aid = o.optString("id", "")
                        if (aid.isNotEmpty()) {
                            audioTracks += YueAudioTrackOption(
                                id = aid,
                                label = o.optString("label", aid).take(80),
                                isOriginal = o.optBoolean("isOriginal", false),
                                isAutoDubbed = o.optBoolean("isAutoDubbed", false),
                                isActive = o.optBoolean("active", false)
                            )
                        }
                    }
                }
                callbacks.onPlayerMeta(
                    tab,
                    YuePlayerMeta(
                        qualities = qualities,
                        activeQuality = obj.optString("activeQuality", ""),
                        chapters = chapters,
                        captions = captions,
                        audioTracks = audioTracks,
                        captionsEnabled = obj.optBoolean("ccOn", false),
                        hasPrev = obj.optBoolean("hasPrev", false),
                        hasNext = obj.optBoolean("hasNext", false),
                        qualitySource = obj.optString("qualitySource", "")
                    )
                )
            }
            "FRAME_CAPTURED" -> {
                callbacks.onVideoFrameCaptured(tab, obj.optString("img", ""))
            }
            "INLINE_PLAYER_TAP" -> callbacks.onInlinePlayerTap(tab)
            "PLAYER_TAP" -> callbacks.onPlayerGuardTap(
                tab, obj.optBoolean("on", false), obj.optString("href", "").take(4096),
                obj.optBoolean("here", false), obj.optBoolean("seen", false)
            )
            "PLAYER_BLOCK" -> callbacks.onPlayerGuardBlocked(
                tab,
                obj.optString("url", "").take(4096).takeIf { it.startsWith("http://") || it.startsWith("https://") }.orEmpty(),
                isForm = obj.optString("kind") == "form"
            )
            "SNIFF_MEDIA" -> {
                val url = obj.optString("url", "")
                val hint = obj.optString("hintType", "")
                val hls = obj.optBoolean("confirmedHls", false)
                if (url.isNotEmpty()) {
                    if (isMainFrame) {
                        snifferRegistry.setPageMeta(tab.id, obj.optString("pageThumb", "").take(2048), obj.optString("pageTitle", "").take(200))
                    }
                    val audioUrl = obj.optString("audio", "").take(4096)
                    val added = if (obj.optInt("dash", 0) == 1 && audioUrl.startsWith("http") && url.startsWith("http")) {
                        snifferRegistry.recordDash(
                            tabId = tab.id, pageUrl = tab.url, url = url, audioUrl = audioUrl,
                            title = obj.optString("title", "").take(200),
                            width = obj.optInt("w", 0).coerceIn(0, 16384),
                            height = obj.optInt("h", 0).coerceIn(0, 16384),
                            durationSec = obj.optDouble("dur", 0.0).takeIf { it.isFinite() && it > 0 && it < 360_000 } ?: 0.0
                        )
                    } else snifferRegistry.record(
                        tabId = tab.id,
                        pageUrl = tab.url,
                        url = url,
                        secFetchDest = hint,
                        contentType = obj.optString("ct", "").take(100),
                        confirmedHls = hls,
                        thumbUrl = obj.optString("thumb", "").take(2048).takeIf { it.startsWith("http") }.orEmpty(),
                        title = obj.optString("title", "").take(200),
                        width = obj.optInt("w", 0).coerceIn(0, 16384),
                        height = obj.optInt("h", 0).coerceIn(0, 16384),
                        durationSec = obj.optDouble("dur", 0.0).takeIf { it.isFinite() && it > 0 && it < 360_000 } ?: 0.0
                    )
                    if (added) callbacks.onSniffedMediaAdded(tab)
                }
            }
            "ELEMENT_PICKED" -> {
                if (!isMainFrame) return
                val host = obj.optString("host", "")
                val sel = obj.optString("selector", "")
                if (host.isNotEmpty() && sel.isNotEmpty()) {
                    callbacks.onElementBlockedSelector(host, sel)
                }
            }
            "TRANSLATE_BATCH", "TRANSLATE_PROGRESS", "TRANSLATE_DONE" -> {
                if (!isMainFrame) return
                callbacks.onTranslateMessage(tab, obj.optString("type"), obj)
            }
            "CREDENTIAL_SUBMIT" -> {
                if (!isMainFrame) return
                val originUri = try { android.net.Uri.parse(origin) } catch (_: Exception) { null } ?: return
                if (!originUri.scheme.equals("https", ignoreCase = true)) return
                val verifiedHost = originUri.host?.lowercase() ?: return
                val user = obj.optString("username", "")
                val pwd = obj.optString("password", "")
                if (verifiedHost.isNotEmpty() && user.isNotEmpty() && pwd.isNotEmpty()) {
                    callbacks.onCredentialSubmitted(tab, verifiedHost, user, pwd)
                }
            }
            "AUTOFILL_FOCUS" -> {
                if (!isMainFrame) return
                val originUri = try { android.net.Uri.parse(origin) } catch (_: Exception) { null } ?: return
                if (!originUri.scheme.equals("https", ignoreCase = true)) return
                val verifiedHost = originUri.host?.lowercase() ?: return
                val hasPwd = obj.optBoolean("hasPwd", false)
                if (verifiedHost.isNotEmpty()) {
                    callbacks.onAutofillFocus(tab, verifiedHost, hasPwd)
                }
            }
            "BLOB_CHUNK" -> {
                val transferId = obj.optString("transferId", "")
                if (transferId.isNotEmpty()) {
                    DownloadCoordinator.handleBlobChunk(
                        ctx = context,
                        transferId = transferId,
                        filename = obj.optString("filename", "download"),
                        mimeType = obj.optString("mimeType", ""),
                        pageUrl = tab.url,
                        base64Chunk = obj.optString("chunk", ""),
                        isDone = obj.optBoolean("done", false),
                        isError = obj.optBoolean("error", false),
                        incognito = isIncognito
                    )
                }
            }
            else -> {
                if (vn.tp.yue.userscripts.YueUserscriptEngine.handleChannelMessage(
                        context, tab, tab.webView, obj.optString("type"), obj, isIncognito, isMainFrame,
                        sourceOrigin = origin
                    )
                ) {
                    return
                }
            }
        }
    }
}
