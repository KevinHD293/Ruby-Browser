package vn.tp.yue.media

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import vn.tp.yue.core.YueNetBypass
import vn.tp.yue.data.YuePrefsClient
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.Locale

/**
 * Lightweight, privacy-first YouTube enhancements (zero external deps, zero legacy JS bridge):
 * - Local 0-network tweaks: auto-dismiss "Continue watching?" pause popup, hide "Open App" nag banner,
 *   optional Hide Shorts shelves, Hide Comments, Hide Recommendations/Feed, Force Original Audio
 *   (anti AI auto-dub), Remember Playback Speed, and Shorts-to-Watch URL rewrite.
 * - Optional SponsorBlock: uses SHA-256 4-char hash prefix k-anonymity lookup on `sponsor.ajay.app`
 *   so the server never learns which video ID is being watched.
 * - Optional Return YouTube Dislike (default OFF): fetched only when explicitly enabled.
 */
object YueYoutubeTweaks {

    data class SponsorSegment(val start: Double, val end: Double, val category: String)

    private val SHORTS_RX = Regex("^(https?://(?:m|www)\\.youtube\\.com|https?://youtube\\.com)/shorts/([A-Za-z0-9_-]{8,16})(?:[/?#].*)?$", RegexOption.IGNORE_CASE)

    /** Rewrites `youtube.com/shorts/<id>` into standard `/watch?v=<id>` player URL, preserving subdomain. */
    fun rewriteShortsToWatchUrl(url: String?): String? {
        if (url.isNullOrBlank()) return null
        val m = SHORTS_RX.matchEntire(url) ?: return null
        return "${m.groupValues[1]}/watch?v=${m.groupValues[2]}"
    }

    fun buildLocalTweaksScript(ctx: Context): String {
        val autoContinue = YuePrefsClient.getBool(ctx, YuePrefsClient.KEY_YT_AUTO_CONTINUE, true)
        val hideBanner = YuePrefsClient.getBool(ctx, YuePrefsClient.KEY_YT_HIDE_APP_BANNER, true)
        val hideShorts = YuePrefsClient.getBool(ctx, YuePrefsClient.KEY_YT_HIDE_SHORTS, false)
        val hideComments = YuePrefsClient.getBool(ctx, YuePrefsClient.KEY_YT_HIDE_COMMENTS, false)
        val hideRecs = YuePrefsClient.getBool(ctx, YuePrefsClient.KEY_YT_HIDE_RECS, false)
        val originalAudio = YuePrefsClient.getBool(ctx, YuePrefsClient.KEY_YT_ORIGINAL_AUDIO, false)
        val rememberSpeed = YuePrefsClient.getBool(ctx, YuePrefsClient.KEY_YT_REMEMBER_SPEED, false)
        val savedSpeed = YuePrefsClient.getString(ctx, YuePrefsClient.KEY_YT_SAVED_SPEED, "1.0")
            .toFloatOrNull()?.coerceIn(0.25f, 4f) ?: 1f
        return buildLocalTweaksJs(
            autoContinue = autoContinue,
            hideBanner = hideBanner,
            hideShorts = hideShorts,
            hideComments = hideComments,
            hideRecs = hideRecs,
            originalAudio = originalAudio,
            rememberSpeed = rememberSpeed,
            savedSpeed = savedSpeed
        )
    }

    internal fun buildLocalTweaksJs(
        autoContinue: Boolean,
        hideBanner: Boolean,
        hideShorts: Boolean,
        hideComments: Boolean = false,
        hideRecs: Boolean = false,
        originalAudio: Boolean = false,
        rememberSpeed: Boolean = false,
        savedSpeed: Float = 1f
    ): String {
        val css = StringBuilder()
        if (hideBanner) {
            css.append(
                ".mobile-topbar-header-endpoint a[href*=\"intent:\"],ytm-promoted-sparkles-web-renderer,"
                    + "ytm-mealbar-promo-renderer,ytm-upsell-dialog-renderer,"
                    + ".smart-banner-wrapper,ytm-open-app-button,.open-app-button,"
                    + "a[aria-label*=\"Mở ứng dụng\" i],button[aria-label*=\"Mở ứng dụng\" i],"
                    + "a[aria-label*=\"Open app\" i],button[aria-label*=\"Open app\" i],"
                    + "a.mobile-topbar-header-sign-in-button[href*=\"play.google.com\"]{display:none!important;}"
            )
        }
        if (hideShorts) {
            css.append(
                "ytm-reel-shelf-renderer,ytd-reel-shelf-renderer,ytd-rich-shelf-renderer[is-shorts],"
                    + "ytm-rich-section-renderer:has(a[href*=\"/shorts/\"]),"
                    + "ytm-video-with-context-renderer:has(a[href*=\"/shorts/\"]),"
                    + "ytm-pivot-bar-item-renderer:has(.pivot-shorts){display:none!important;}"
            )
        }
        if (hideComments) {
            css.append(
                "ytm-item-section-renderer[section-identifier=\"comment-item-section\"],"
                    + "ytm-comments-entry-point-header-renderer,#comments,ytd-comments{display:none!important;}"
            )
        }
        if (hideRecs) {
            css.append(
                "ytm-item-section-renderer[section-identifier=\"related-items\"],"
                    + "ytm-watch-next-secondary-results-renderer,"
                    + "ytm-single-column-watch-next-results-renderer ytm-item-section-renderer:not([section-identifier=\"comment-item-section\"]),"
                    + "ytm-browse[page-subtype=\"home\"] ytm-rich-grid-renderer,"
                    + "ytd-browse[page-subtype=\"home\"] #contents,#related{display:none!important;}"
            )
        }
        val cssEsc = JSONObject.quote(css.toString())
        val spd = savedSpeed.coerceIn(0.25f, 4f)
        return "(function(){try{" +
            "var id='__yue_yt_tweaks_css',el=document.getElementById(id),css=$cssEsc;" +
            "if(css){if(!el){el=document.createElement('style');el.id=id;(document.head||document.documentElement).appendChild(el);}el.textContent=css;}" +
            "else if(el&&el.parentNode){el.parentNode.removeChild(el);}" +
            "window.__yueYtAutoContinue=${if (autoContinue) "true" else "false"};" +
            "window.__yueYtOrigAudio=${if (originalAudio) "true" else "false"};" +
            "window.__yueRememberSpeed=${if (rememberSpeed) "true" else "false"};" +
            "window.__yueSavedSpeed=$spd;" +
            "if(!window.__yueYtContHook){window.__yueYtContHook=1;" +
            "setInterval(function(){try{" +
            "if(!window.__yueYtAutoContinue)return;" +
            "var dlg=document.querySelector('yt-confirm-dialog-renderer,ytm-confirm-dialog-renderer,tp-yt-paper-dialog');" +
            "if(!dlg||dlg.offsetParent===null)return;" +
            "var txt=(dlg.textContent||'').toLowerCase();" +
            "if(txt.indexOf('continue watching')>=0||txt.indexOf('tiếp tục xem')>=0||txt.indexOf('video paused')>=0||txt.indexOf('tạm dừng')>=0){" +
            "var btn=dlg.querySelector('#confirm-button button,button[aria-label*=\"Yes\" i],button[aria-label*=\"Có\" i],.cbox button,.yt-spec-button-shape-next--filled');" +
            "if(btn)btn.click();" +
            "var v=document.querySelector('video');if(v&&v.paused)v.play().catch(function(){});" +
            "}}catch(_){}},2000);}" +
            "function tryOrigAudio(){try{if(!window.__yueYtOrigAudio||window.__yueManualAudio)return;" +
            "var mp=document.getElementById('movie_player')||document.querySelector('.html5-video-player');" +
            "if(!mp||typeof mp.getAvailableAudioTracks!=='function'||typeof mp.setAudioTrack!=='function')return;" +
            "var ats=mp.getAvailableAudioTracks()||[];if(ats.length<2)return;" +
            "var cur=(typeof mp.getAudioTrack==='function')?mp.getAudioTrack():null;" +
            "var target=null;for(var i=0;i<ats.length;i++){var t=ats[i];var info=(t.getLanguageInfo&&t.getLanguageInfo())||{};" +
            "var nm=String(info.name||t.displayName||t.label||'');" +
            "var isDub=!!(t.isAutoDubbed||/auto.?dub|lồng tiếng tự động|dubbed/i.test(nm));" +
            "if(!isDub&&(t.isDefault||t.is_original||/original|gốc|native/i.test(nm))){target=t;break;}}" +
            "if(target&&target!==cur)mp.setAudioTrack(target);}catch(_){}}" +
            "if(window.__yueYtOrigAudio){var ot=0;(function poll(){tryOrigAudio();if(++ot<8)setTimeout(poll,900);})();}" +
            "if(window.__yueRememberSpeed&&isFinite(window.__yueSavedSpeed)&&window.__yueSavedSpeed>=0.25){" +
            "var applySpd=function(){try{var v=document.querySelector('video');if(v&&Math.abs(v.playbackRate-window.__yueSavedSpeed)>0.02)v.playbackRate=window.__yueSavedSpeed;}catch(_){}};" +
            "applySpd();if(!window.__yueSpdHook){window.__yueSpdHook=1;document.addEventListener('loadedmetadata',applySpd,true);document.addEventListener('playing',applySpd,true);}}" +
            "}catch(_){}})();"
    }

    /** Returns the first 4 lowercase hex characters of SHA-256(videoId) for SponsorBlock k-anonymity. */
    fun sponsorBlockPrefixHash(videoId: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(videoId.toByteArray(Charsets.UTF_8))
        return String.format(Locale.ROOT, "%02x%02x", digest[0].toInt() and 0xFF, digest[1].toInt() and 0xFF)
    }

    /** Blocking IO call: run strictly on Dispatchers.IO. */
    fun fetchSponsorSegments(videoId: String): List<SponsorSegment> {
        if (!Regex("^[A-Za-z0-9_-]{8,16}$").matches(videoId)) return emptyList()
        val prefix = sponsorBlockPrefixHash(videoId)
        val cats = "%5B%22sponsor%22,%22intro%22,%22outro%22,%22selfpromo%22,%22interaction%22%5D"
        val url = "https://sponsor.ajay.app/api/skipSegments/$prefix?categories=$cats"
        var conn: HttpURLConnection? = null
        return try {
            conn = (YueNetBypass.open(URL(url)) as HttpURLConnection).apply {
                connectTimeout = 5_000
                readTimeout = 6_000
                setRequestProperty("Accept", "application/json")
            }
            if (conn.responseCode !in 200..299) return emptyList()
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            parseSponsorSegmentsJson(body, videoId)
        } catch (_: Exception) {
            emptyList()
        } finally {
            conn?.disconnect()
        }
    }

    internal fun parseSponsorSegmentsJson(body: String, videoId: String): List<SponsorSegment> {
        val out = ArrayList<SponsorSegment>()
        val arr = JSONArray(body)
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            if (item.optString("videoID") != videoId) continue
            val segs = item.optJSONArray("segments") ?: continue
            for (j in 0 until segs.length()) {
                val s = segs.optJSONObject(j) ?: continue
                val pair = s.optJSONArray("segment") ?: continue
                if (pair.length() < 2) continue
                val start = pair.optDouble(0, -1.0)
                val end = pair.optDouble(1, -1.0)
                val cat = s.optString("category", "sponsor")
                if (start >= 0.0 && end > start + 0.8) {
                    out += SponsorSegment(start, end, cat)
                }
            }
        }
        return out
    }

    fun buildSponsorSkipScript(videoId: String, segments: List<SponsorSegment>, skippedLabelPrefix: String): String {
        val arr = JSONArray()
        for (s in segments) {
            arr.put(JSONObject().put("s", s.start).put("e", s.end).put("c", s.category))
        }
        val vidEsc = JSONObject.quote(videoId)
        val lblEsc = JSONObject.quote(skippedLabelPrefix)
        return "(function(){try{" +
            "window.__yueSbVid=$vidEsc;window.__yueSbSegs=$arr;window.__yueSbLast=-1;" +
            "function showSb(cat){try{var t=document.getElementById('__yue_sb_toast');if(!t){t=document.createElement('div');t.id='__yue_sb_toast';" +
            "t.style.cssText='position:fixed;top:64px;right:14px;z-index:2147483640;padding:6px 12px;border-radius:16px;background:rgba(14,19,26,0.9);color:#fff;font:500 12px sans-serif;border:1px solid rgba(123,209,216,0.5);pointer-events:none;transition:opacity .25s';" +
            "(document.body||document.documentElement).appendChild(t);}t.textContent=$lblEsc.replace('%1\$s',cat);t.style.opacity='1';" +
            "clearTimeout(window.__yueSbTimer);window.__yueSbTimer=setTimeout(function(){t.style.opacity='0';},2000);}catch(_){}}" +
            "if(!window.__yueSbHook){window.__yueSbHook=1;" +
            "document.addEventListener('timeupdate',function(ev){try{" +
            "var v=ev.target;if(!v||v.tagName!=='VIDEO'||!window.__yueSbSegs||!window.__yueSbSegs.length)return;" +
            "var cur=v.currentTime;if(!isFinite(cur))return;" +
            "for(var i=0;i<window.__yueSbSegs.length;i++){var seg=window.__yueSbSegs[i];" +
            "if(cur>=seg.s&&cur<seg.e-0.5&&Math.abs(window.__yueSbLast-seg.s)>1){" +
            "window.__yueSbLast=seg.s;v.currentTime=seg.e;showSb(seg.c);break;}}" +
            "}catch(_){}},true);}" +
            "}catch(_){}})();"
    }

    /** Blocking IO call: run strictly on Dispatchers.IO and ONLY when KEY_YT_RYD is true. */
    fun fetchRydDislikes(videoId: String): Long {
        if (!Regex("^[A-Za-z0-9_-]{8,16}$").matches(videoId)) return -1L
        val url = "https://returnyoutubedislikeapi.com/votes?videoId=$videoId"
        var conn: HttpURLConnection? = null
        return try {
            conn = (YueNetBypass.open(URL(url)) as HttpURLConnection).apply {
                connectTimeout = 5_000
                readTimeout = 6_000
                setRequestProperty("Accept", "application/json")
            }
            if (conn.responseCode !in 200..299) return -1L
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            JSONObject(body).optLong("dislikes", -1L)
        } catch (_: Exception) {
            -1L
        } finally {
            conn?.disconnect()
        }
    }

    fun formatCompactCount(n: Long): String = when {
        n >= 1_000_000L -> String.format(Locale.ROOT, "%.1fM", n / 1_000_000.0).replace(".0M", "M")
        n >= 1_000L -> String.format(Locale.ROOT, "%.1fK", n / 1_000.0).replace(".0K", "K")
        n >= 0L -> n.toString()
        else -> ""
    }

    fun buildRydBadgeScript(videoId: String, dislikeLabel: String): String {
        val lblEsc = JSONObject.quote(dislikeLabel)
        val vidEsc = JSONObject.quote(videoId)
        return "(function(){try{" +
            "if(location.href.indexOf($vidEsc)<0)return;" +
            "var b=document.querySelector('dislike-button-view-model button,ytm-segmented-like-dislike-button-renderer button:last-of-type,button[aria-label*=\"dislike\" i],button[aria-label*=\"không thích\" i]');" +
            "if(!b)return;var tag=b.querySelector('.__yue_ryd');" +
            "if(!tag){tag=document.createElement('span');tag.className='__yue_ryd';tag.style.cssText='margin-left:4px;font-size:12px;font-weight:500;opacity:.92;';b.appendChild(tag);}" +
            "tag.textContent=$lblEsc;" +
            "}catch(_){}})();"
    }
}
