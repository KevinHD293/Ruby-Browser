package vn.tp.yue.core

import vn.tp.yue.nativecore.YueNative

/**
 * Injects an inline red `role="alert"` warning under focused password or credit-card fields
 * on unencrypted `http://` pages (excluding localhost/loopback).
 */
object YueInsecureField {

    fun applies(url: String?): Boolean {
        if (url == null || !url.startsWith("http://", ignoreCase = true)) return false
        val h = YueNative.nativeExtractHost(url).lowercase()
        if (h.isEmpty()) return false
        return h != "localhost" && !h.startsWith("127.") && h != "[::1]" && h != "::1"
    }

    fun js(isVi: Boolean): String {
        val pwMsg = if (isVi) {
            "Kh\\u00f4ng an to\\u00e0n: \\u0111\\u1eebng nh\\u1eadp m\\u1eadt kh\\u1ea9u \\u1edf \\u0111\\u00e2y. Trang n\\u00e0y kh\\u00f4ng m\\u00e3 ho\\u00e1 (http)."
        } else {
            "Not secure: avoid entering passwords here. This page is not encrypted (http)."
        }
        val ccMsg = if (isVi) {
            "Kh\\u00f4ng an to\\u00e0n: \\u0111\\u1eebng nh\\u1eadp s\\u1ed1 th\\u1ebb \\u1edf \\u0111\\u00e2y. Trang n\\u00e0y kh\\u00f4ng m\\u00e3 ho\\u00e1 (http)."
        } else {
            "Not secure: avoid entering card numbers here. This page is not encrypted (http)."
        }
        return "(function(){try{if(window.__yueInsec||location.protocol!=='http:')return;window.__yueInsec=1;" +
            "var box=null,cur=null;" +
            "function kind(t){if(!t||t.tagName!=='INPUT')return 0;var ty=(t.type||'').toLowerCase();" +
            "if(ty==='password')t.__yuePw=1;if(t.__yuePw)return 1;" +
            "if(/^(hidden|checkbox|radio|submit|button|file|range|color|image|reset|search|email)$/.test(ty))return 0;" +
            "var ac=(t.getAttribute('autocomplete')||'').toLowerCase();if(/(^|\\s)cc-(number|csc|exp)/.test(ac))return 2;" +
            "var s=((t.name||'')+' '+(t.id||'')+' '+(t.placeholder||'')+' '+(t.getAttribute('aria-label')||'')).toLowerCase();" +
            "return /card[\\s_-]?(number|num|no)\\b|cc[\\s_-]?(number|num)|cardnumber|credit[\\s_-]?card|\\b(cvv|cvc)2?\\b|s\\u1ed1 th\\u1ebb|so[\\s_-]?the\\b/.test(s)?2:0;}" +
            "function hide(){if(box&&box.parentNode)box.parentNode.removeChild(box);box=null;cur=null;}" +
            "function place(){if(!box||!cur)return;if(!cur.isConnected){hide();return;}var r=cur.getBoundingClientRect();" +
            "var w=Math.max(220,Math.min(r.width,360)),vw=document.documentElement.clientWidth||innerWidth;" +
            "var x=Math.max(8,Math.min(r.left,vw-w-8));box.style.width=w+'px';" +
            "box.style.left=(x+pageXOffset)+'px';box.style.top=(r.bottom+pageYOffset+6)+'px';}" +
            "function show(t,k){hide();cur=t;box=document.createElement('div');box.setAttribute('role','alert');" +
            "box.id='__yue_insecure';var s=box.style;" +
            "var css={position:'absolute',zIndex:'2147483647',boxSizing:'border-box',padding:'10px 12px',borderRadius:'10px'," +
            "background:'#C62828',color:'#fff',font:'600 13px/1.4 sans-serif',textAlign:'left',margin:'0',pointerEvents:'none'," +
            "boxShadow:'0 4px 14px rgba(0,0,0,.35)'};for(var p in css)s[p]=css[p];" +
            "box.textContent=k===1?'$pwMsg':'$ccMsg';" +
            "(document.body||document.documentElement).appendChild(box);place();}" +
            "function chk(t){var k=kind(t);if(k){if(t!==cur)show(t,k);else place();}else hide();}" +
            "addEventListener('focusin',function(e){chk(e.target);},true);" +
            "addEventListener('focusout',function(){setTimeout(function(){if(document.activeElement!==cur)hide();},0);},true);" +
            "addEventListener('resize',place,true);addEventListener('scroll',place,true);" +
            "chk(document.activeElement);}catch(e){}})()"
    }
}
