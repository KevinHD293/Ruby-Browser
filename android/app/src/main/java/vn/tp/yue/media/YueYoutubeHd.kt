package vn.tp.yue.media

import android.content.Context
import android.net.ConnectivityManager
import vn.tp.yue.data.YuePrefsClient
import java.util.Locale

/**
 * YouTube auto-HD helper: seeds `yt-player-quality` and calls `setPlaybackQualityRange` once per
 * video (respects any manual quality choice the user makes afterwards).
 * Default cap: 1080p on Wi-Fi, 720p on metered mobile data (unless "Highest" is chosen).
 */
object YueYoutubeHd {

    private val CAPS = intArrayOf(0, 720, 1080, 4320)
    const val DEFAULT_INDEX = 3
    private const val METERED_CAP = 720

    fun effectiveCap(choiceIndex: Int, metered: Boolean): Int {
        val i = choiceIndex.coerceIn(0, CAPS.lastIndex)
        val cap = CAPS[i]
        if (cap == 0) return 0
        return if (metered && i != CAPS.lastIndex) minOf(cap, METERED_CAP) else cap
    }

    fun isMetered(ctx: Context): Boolean = runCatching {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        cm?.isActiveNetworkMetered ?: true
    }.getOrDefault(true)

    fun isYoutubePage(url: String?): Boolean {
        if (url == null) return false
        val u = url.lowercase(Locale.ROOT)
        return u.startsWith("https://m.youtube.com/") || u.startsWith("https://www.youtube.com/") ||
            u.startsWith("https://youtube.com/") || u.startsWith("https://music.youtube.com/")
    }

    fun pageScript(ctx: Context): String {
        val choice = YuePrefsClient.getInt(ctx, YuePrefsClient.KEY_YOUTUBE_QUALITY, DEFAULT_INDEX)
        val cap = effectiveCap(choice, isMetered(ctx))
        return if (cap <= 0) "" else buildScript(cap)
    }

    /**
     * Starts at the highest available quality <= [cap] (up to 8K 4320p).
     * Automatically steps down one quality tier when playback stalls/buffers >= 3.2s or errors,
     * and pauses stepping once the user picks a quality manually (`__yueHd.markManual()`).
     */
    fun buildScript(cap: Int): String =
        "(function(){var W=window;if(W.__yueHd){W.__yueHd.setCap($cap);return;}" +
            "var hd={cap:$cap,done:'',vid:'',tries:0,manual:false,curQ:'',avail:[],stallTimer:null,lastStepMs:0};W.__yueHd=hd;" +
            "var ORDER=['highres','hd4320','hd2880','hd2160','hd1440','hd1080','hd720','large','medium','small','tiny'];" +
            "var H={highres:4320,hd4320:4320,hd2880:2880,hd2160:2160,hd1440:1440,hd1080:1080,hd720:720,large:480,medium:360,small:240,tiny:144};" +
            "function pick(av){for(var i=0;i<ORDER.length;i++){var q=ORDER[i];if(av.indexOf(q)>=0&&H[q]<=hd.cap)return q;}return null;}" +
            "function seed(h){try{var n=Date.now(),c=Math.min(h||hd.cap,4320);" +
            "localStorage.setItem('yt-player-quality',JSON.stringify({data:JSON.stringify({quality:c,previousQuality:c})," +
            "expiration:n+31536000000,creation:n}));}catch(e){}}" +
            "function player(){return document.getElementById('movie_player');}" +
            "function vid(p){try{var d=p&&p.getVideoData&&p.getVideoData();return d&&d.video_id||location.href;}catch(e){return location.href;}}" +
            "function setQ(p,q){try{if(p.setPlaybackQualityRange)p.setPlaybackQualityRange(q,q);if(p.setPlaybackQuality)p.setPlaybackQuality(q);hd.curQ=q;}catch(e){}}" +
            "function clearStall(){if(hd.stallTimer){clearTimeout(hd.stallTimer);hd.stallTimer=null;}}" +
            "function stepDown(){try{clearStall();if(hd.manual)return;var now=Date.now();if(now-hd.lastStepMs<6000)return;" +
            "var p=player();if(!p)return;var av=hd.avail.length?hd.avail:(p.getAvailableQualityLevels&&p.getAvailableQualityLevels()||[]);" +
            "var curIdx=ORDER.indexOf(hd.curQ);if(curIdx<0)curIdx=0;" +
            "for(var i=curIdx+1;i<ORDER.length;i++){var nq=ORDER[i];if(H[nq]<360)break;if(av.indexOf(nq)>=0){hd.lastStepMs=now;setQ(p,nq);seed(H[nq]);break;}}" +
            "}catch(e){}}" +
            "function armStall(v){clearStall();if(hd.manual||!v||v.paused||v.ended)return;" +
            "hd.stallTimer=setTimeout(function(){if(!v.paused&&!v.ended&&v.readyState<3)stepDown();},3200);}" +
            "function apply(){try{var p=player();if(!p||!p.getAvailableQualityLevels)return;var id=vid(p);" +
            "if(id!==hd.vid){hd.vid=id;hd.manual=false;hd.done='';hd.curQ='';hd.avail=[];clearStall();}" +
            "if(hd.done===id||hd.manual)return;" +
            "var av=p.getAvailableQualityLevels()||[];if(!av.length)return;hd.avail=av;var q=pick(av);if(!q){hd.done=id;return;}" +
            "setQ(p,q);hd.done=id;}catch(e){}}" +
            "function soon(){hd.tries=0;(function t(){apply();if(++hd.tries<8&&hd.done!==vid(player()||{}))setTimeout(t,700);})();}" +
            "hd.setCap=function(c){if(c!==hd.cap){hd.cap=c;hd.done='';hd.manual=false;seed(c);}soon();};" +
            "hd.markManual=function(){hd.manual=true;clearStall();};" +
            "seed(hd.cap);document.addEventListener('loadedmetadata',soon,true);" +
            "document.addEventListener('playing',function(){clearStall();apply();},true);" +
            "document.addEventListener('canplay',clearStall,true);" +
            "document.addEventListener('waiting',function(ev){if(ev&&ev.target&&ev.target.tagName==='VIDEO')armStall(ev.target);},true);" +
            "document.addEventListener('stalled',function(ev){if(ev&&ev.target&&ev.target.tagName==='VIDEO')armStall(ev.target);},true);" +
            "document.addEventListener('error',function(ev){if(ev&&ev.target&&ev.target.tagName==='VIDEO')stepDown();},true);" +
            "W.addEventListener('yt-navigate-finish',soon);" +
            "W.addEventListener('state-navigateend',soon);soon();})();"
}
