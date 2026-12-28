package vn.tp.yue.ui

import vn.tp.yue.core.YueTranslator
import java.util.Locale

/**
 * Pure contextual hint picker for Yue's bottom menu (playing media, foreign language, long article,
 * recently closed tab).
 */
object YueSiteCardHints {

    const val HINT_NONE = 0
    const val HINT_MEDIA = 1
    const val HINT_TRANSLATE = 2
    const val HINT_READER = 3
    const val HINT_REOPEN = 4

    const val READER_MIN_WORDS = 700
    const val WORDS_PER_MIN = 220

    data class Hint(val kind: Int, val lang: String = "", val minutes: Int = 0, val closedTitle: String = "")

    const val PROBE_JS = "(function(){try{" +
        "var m=0,ms=document.querySelectorAll('video,audio');" +
        "for(var i=0;i<ms.length&&i<40;i++){var e=ms[i];if(!e.paused&&!e.ended&&e.readyState>2){m=1;break;}}" +
        "var root=document.querySelector('article')||document.querySelector('main')||document.body;" +
        "var ps=root?root.querySelectorAll('p'):[],t='',n=0;" +
        "for(var j=0;j<ps.length&&j<400;j++){var s=(ps[j].textContent||'').trim();if(s.length>40){t+=s+' ';n++;}}" +
        "if(t.length>300000)t=t.substring(0,300000);" +
        "var w=n>=3?(t.match(/\\S+/g)||[]).length:0;" +
        "var lang=((document.documentElement.getAttribute('lang')||'').trim().toLowerCase());" +
        "var smp=t.substring(0,3000);if(smp.length<200&&document.body)smp=(document.body.innerText||'').substring(0,3000);" +
        "var vi=(smp.match(/[\\u0103\\u00e2\\u0111\\u00ea\\u00f4\\u01a1\\u01b0\\u1ea0-\\u1ef9]/gi)||[]).length;" +
        "if(smp.length>=200&&vi/smp.length>0.02)lang='vi';" +
        "return lang.replace(/[|]/g,'')+'|'+w+'|'+m;}catch(x){return '';}})()"

    fun chooseHint(
        probeRaw: String?,
        onWebPage: Boolean,
        translated: Boolean,
        targetLang: String,
        closedTitle: String?
    ): Hint {
        if (onWebPage && !probeRaw.isNullOrBlank()) {
            val cleaned = probeRaw.trim().removeSurrounding("\"")
            val p = cleaned.split('|')
            if (p.size == 3) {
                val lang = p[0].trim()
                val words = p[1].trim().toIntOrNull() ?: 0
                val media = p[2].trim() == "1"
                if (media) return Hint(HINT_MEDIA)
                if (!translated && lang.isNotEmpty() && !YueTranslator.sameLanguage(lang, targetLang) &&
                    !(lang.startsWith("zh", true) && targetLang.lowercase(Locale.ROOT).startsWith("zh"))
                ) {
                    return Hint(HINT_TRANSLATE, lang = lang)
                }
                if (words >= READER_MIN_WORDS) {
                    return Hint(HINT_READER, minutes = maxOf(1, Math.round(words / WORDS_PER_MIN.toFloat())))
                }
            }
        }
        if (!closedTitle.isNullOrBlank()) return Hint(HINT_REOPEN, closedTitle = closedTitle)
        return Hint(HINT_NONE)
    }
}
