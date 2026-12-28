package vn.tp.yue.ui

import java.util.Locale

/**
 * Keeps bottom-pinned web UI (`position: fixed/sticky` chat bars, buy buttons, footers) and
 * end-of-page scroll padding clear of Yue's bottom toolbar without resizing the WebView mid-scroll.
 */
object YuePageBottomFit {

    private const val JS = "(function(strip,full,wide){try{" +
        "var W=window,D=document,R=D.documentElement,L=W.__yueLift;" +
        "if(!L){L=W.__yueLift={a:[],c:0,h:0,on:false,pads:[]};" +
        "L.set=function(on,ms){L.on=on;" +
        "L.a=L.a.filter(function(o){return o.e.isConnected;});" +
        "L.a.forEach(function(o){var y=o.e.style,g=getComputedStyle(o.e),was=g.translate;" +
        "if(o.up&&y.getPropertyValue('translate')!==o.s)o.up=false;" +
        "if(on===!!o.up)return;" +
        "if(on){if(!was||/\\(/.test(was))return;var t=was==='none'?['0px']:was.split(' ');" +
        "o.v=y.getPropertyValue('translate');o.p=y.getPropertyPriority('translate');" +
        "y.setProperty('translate',t[0]+' calc('+(t[1]||'0px')+' - '+L.c+'px)','important');" +
        "o.s=y.getPropertyValue('translate');}" +
        "else if(o.v)y.setProperty('translate',o.v,o.p);else y.removeProperty('translate');" +
        "o.up=on;" +
        "if(ms>0&&o.e.animate)o.e.animate([{translate:was},{translate:g.translate}]," +
        "{duration:ms,easing:'cubic-bezier(.2,0,0,1)'});});};" +
        "L.safe=function(e){if(!L.known.has(e))L.known.set(e,L.free(e));return L.known.get(e);};" +
        "L.free=function(e){var g=getComputedStyle(e);if(/paint|layout|strict|content/.test(g.contain)" +
        "||g.transform!=='none'||g.filter!=='none'||g.perspective!=='none')return true;" +
        "var k=e.getElementsByTagName('*'),i=0;if(k.length>1500)return false;" +
        "for(;i<k.length;i++){var p=getComputedStyle(k[i]).position;" +
        "if(p==='fixed')return false;if(p==='absolute'&&g.position==='static'){" +
        "var q=k[i].parentElement;while(q!==e&&getComputedStyle(q).position==='static')q=q.parentElement;" +
        "if(q===e)return false;}}return true;};" +
        "L.pad=function(e){var o=null;L.pads.forEach(function(p){if(p.e===e)o=p;});" +
        "if(o&&o.c===L.c&&e.style.getPropertyValue('padding-bottom')===o.s)return o.grew;" +
        "if(!o){o={e:e};L.pads.push(o);}else if(e.style.getPropertyValue('padding-bottom')===o.s)" +
        "e.style.removeProperty('padding-bottom');" +
        "var k=e===D.body?(D.scrollingElement||R):e,was=k.scrollHeight," +
        "end=k.scrollTop>0&&was-k.clientHeight-k.scrollTop<2;" +
        "e.style.setProperty('padding-bottom','calc('+getComputedStyle(e).paddingBottom+' + '+L.c+'px)','important');" +
        "o.s=e.style.getPropertyValue('padding-bottom');o.c=L.c;o.grew=k.scrollHeight>was;" +
        "if(end&&k!==R&&k!==D.body)k.scrollTop=k.scrollHeight;" +
        "return o.grew;};" +
        "L.unpad=function(e){L.pads=L.pads.filter(function(p){if(p.e!==e)return true;" +
        "if(e.style.getPropertyValue('padding-bottom')===p.s)e.style.removeProperty('padding-bottom');return false;});};" +
        "L.room=function(){if(L.pads.some(function(p){return p.page&&p.c===L.c&&p.e.isConnected" +
        "&&p.e.style.getPropertyValue('padding-bottom')===p.s;}))return;" +
        "var r=D.scrollingElement||R,last=D.body&&D.body.lastElementChild;" +
        "while(last&&(!last.offsetHeight||/fixed|absolute|sticky/.test(getComputedStyle(last).position)))" +
        "last=last.previousElementSibling;" +
        "[R,D.body,last].some(function(e){if(!e)return false;L.unpad(e);var was=r.scrollHeight;L.pad(e);" +
        "if(r.scrollHeight<=was){L.unpad(e);return false;}" +
        "L.pads[L.pads.length-1].page=true;return true;});};" +
        "L.look=function(){var h=R.clientHeight,w=R.clientWidth,c=L.c,r=D.scrollingElement||R,S=null,found=[];L.known=new Map();" +
        "L.a=L.a.filter(function(o){if(L.safe(o.e))return true;var y=o.e.style;" +
        "if(o.up&&y.getPropertyValue('translate')===o.s){" +
        "if(o.v)y.setProperty('translate',o.v,o.p);else y.removeProperty('translate');}return false;});" +
        "function at(x,y,edge){var e=D.elementFromPoint(x,y),best=null,pinned=false;" +
        "while(e&&e.shadowRoot){var q=e.shadowRoot.elementFromPoint(x,y);if(!q||q===e)break;e=q;}" +
        "for(;e&&e!==D.body&&e!==R;" +
        "e=e.assignedSlot||e.parentElement||(e.getRootNode&&e.getRootNode().host)){" +
        "var t=getComputedStyle(e);" +
        "if(/auto|scroll/.test(t.overflowY)&&e.scrollHeight-e.clientHeight>100&&e.clientHeight>h/2){" +
        "S=S||e;if(!pinned)best=null;break;}" +
        "var fix=/fixed|sticky/.test(t.position);" +
        "var b=e.getBoundingClientRect();" +
        "if(b.height<h/2&&b.top<=y&&b.bottom>=y&&(fix||!pinned)&&L.safe(e)){best=e;pinned=pinned||fix;}" +
        "else if(fix)pinned=true;}" +
        "if(edge&&best)found.push({e:best,pin:pinned});}" +
        "[h-2,h-c/2,h-c+2].forEach(function(y){[.06,.3,.5,.7,.94].forEach(function(x){at(w*x,y,true);});});" +
        "var mine=0;L.pads.forEach(function(p){if(p.page&&p.e.isConnected)mine=c;});" +
        "var over=r.scrollHeight-mine-h,flows=over>100;" +
        "if(!flows&&!S)at(w/2,h/2,false);if(!flows&&!S)at(w/2,h/4,false);" +
        "var app=!flows&&(!!S||over<=1&&found.length>0);" +
        "if(app)L.pads.slice().forEach(function(p){if(p.page)L.unpad(p.e);});else L.room();" +
        "if(app&&S){var inner=null;found.concat(L.a).forEach(function(f){" +
        "if(f.e!==S&&S.contains(f.e))inner=f.e;});" +
        "if(!inner)L.pad(S);else{L.unpad(S);if(inner.previousElementSibling)L.pad(inner.previousElementSibling);}}" +
        "found.forEach(function(f){if((f.pin||app)&&!L.a.some(function(o){return o.e.contains(f.e);}))" +
        "L.a.push({e:f.e});});};" +
        "W.addEventListener('resize',function(){var k=R.clientHeight-L.h;L.h+=k;if(!L.c)return;" +
        "if(Math.abs(k-L.c)<=2)L.set(true,0);else if(Math.abs(k+L.c)<=2)L.set(false,0);});" +
        "var wait=0;new MutationObserver(function(){if(!L.on||wait)return;wait=setTimeout(function(){wait=0;" +
        "if(L.on){L.look();L.set(true,0);}},400);}).observe(D,{childList:true,subtree:true});}" +
        "var h=R.clientHeight,k=R.clientWidth/wide,c=strip*k,s=Math.abs(h-full*k)<c/2;" +
        "if(!s||Math.abs(c-L.c)>2){L.set(false,0);L.a=[];}" +
        "L.h=h;if(Math.abs(c-L.c)>.5)L.c=c;L.look();if(s)L.set(true,0);" +
        "}catch(e){}return 0;})"

    fun js(stripPx: Int, fullPx: Int, widePx: Int): String =
        JS + String.format(Locale.US, "(%d,%d,%d)", stripPx.coerceAtLeast(0), fullPx.coerceAtLeast(1), widePx.coerceAtLeast(1))

    fun liftJs(lift: Boolean, ms: Long): String =
        "(function(L){if(L){${if (lift) "L.look();" else ""}L.set($lift,$ms);}})(window.__yueLift)"
}
