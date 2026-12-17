"""Test pages that imitate the tricks ad scripts play on the first tap of a video player.

    ffmpeg -f lavfi -i testsrc=size=640x360:rate=15:duration=40 -c:v libx264 -pix_fmt yuv420p v.mp4
    python3 scripts/player_guard_test_server.py v.mp4
    adb reverse tcp:8098 tcp:8098

Open http://10.0.2.2:8099/?t=<case> in the emulator and tap the video. Nothing may reach /ad
(every hit is printed) and the video must start on that first tap. Cases: see CASES, plus poster and frame.
/chal imitates a Cloudflare check page (Yue's scripts must be absent), /deny a plain 403 page.
"""
import sys,time,threading
from http.server import ThreadingHTTPServer,BaseHTTPRequestHandler
from urllib.parse import urlparse,parse_qs
AD="http://ad.localtest.me:8098/ad"
V=open(sys.argv[1],'rb').read()
VID='<video id=v src=/v.mp4 playsinline preload=auto style="width:100%;height:100%"></video><div id=pb style="position:absolute;left:40%;top:35%;width:20%;height:30%;background:#fffc">PLAY</div>'
CASES={
'tabunder':"document.addEventListener('click',()=>{window.open(location.href+'&copy=1');setTimeout(()=>{location.href=AD},300)});",
'delay':"document.addEventListener('click',()=>{setTimeout(()=>{location.href=AD},3000)},{once:true});",
'pop':"document.addEventListener('click',()=>{location.href='/pop?url='+encodeURIComponent(AD)});",
'go':"document.addEventListener('click',()=>{location.href='/go?x='+encodeURIComponent(AD)});",
'synth':"document.addEventListener('click',()=>{var a=document.createElement('a');a.href=AD;a.target='_blank';a.click();var b=document.createElement('a');b.href=AD;document.body.appendChild(b);b.dispatchEvent(new MouseEvent('click',{bubbles:true,cancelable:true}))});",
'post':"document.addEventListener('click',()=>{var f=document.createElement('form');f.method='post';f.action=AD;document.body.appendChild(f);HTMLFormElement.prototype.submit.call(f)});",
'rawpost':"document.addEventListener('click',()=>{var i=document.createElement('iframe');document.body.appendChild(i);var f=document.createElement('form');f.method='post';f.action=AD;document.body.appendChild(f);i.contentWindow.HTMLFormElement.prototype.submit.call(f)});",
'rawopen':"document.addEventListener('click',()=>{var i=document.createElement('iframe');document.body.appendChild(i);i.contentWindow.open(AD)});",
'sheet':"var a=document.createElement('a');a.href=AD;a.target='_blank';a.style.cssText='position:absolute;inset:0;z-index:99999';document.getElementById('box').appendChild(a);",
'divsheet':"var a=document.createElement('div');a.style.cssText='position:fixed;inset:0;z-index:2147483647';a.onclick=()=>{window.open(AD);a.remove()};document.body.appendChild(a);",
'swallow':"['touchstart','touchend','click'].forEach(n=>document.addEventListener(n,e=>{if(window.done)return;e.preventDefault();e.stopImmediatePropagation();if(n!='touchstart'){window.done=1;window.open(AD)}},{capture:true,passive:false}));",
'plain':"",
}
def page(t):
    box=VID; js=CASES.get(t,''); extra=''
    if t=='poster':
        box='<div class="movie-poster" id=po style="width:100%;height:100%;background:#357">BAM DE XEM</div>'
        js="po.onclick=()=>{window.open(AD);box.innerHTML='<video id=v src=/v.mp4 playsinline style=\"width:100%\"></video>';document.getElementById('v').play()};"
    if t=='frame': box='<iframe src="http://10.0.2.2:8098/embed" allow="autoplay" style="width:100%;height:100%;border:0"></iframe>'
    return f'''<!doctype html><meta name=viewport content="width=device-width,initial-scale=1"><title>{t}</title><body style="margin:0;font:18px sans-serif">
<div id=box style="position:relative;width:100%;height:220px;background:#222">{box}</div>
<p>Case {t}</p><p style="margin:30px"><a id=out href="https://example.com/" target=_blank style="font-size:26px">REAL LINK OUT</a></p>
<p style="margin:30px"><a href="/?t=plain&next=1" style="font-size:26px">NEXT EPISODE</a></p>
<script>var AD="{AD}?t={t}";var $v=()=>document.getElementById('v');
var pb=document.getElementById('pb');if(pb){{document.getElementById('box').addEventListener('click',e=>{{var v=$v();v.paused?v.play():v.pause()}});$v().onplay=()=>pb.remove()}}
setInterval(()=>{{var v=$v();navigator.sendBeacon('/state?t={t}&p='+(v&&!v.paused&&v.currentTime>0?1:0))}},700);
{js}</script>'''
class H(BaseHTTPRequestHandler):
    def log_message(s,*a): pass
    def out(s,c,b,ct='text/html; charset=utf-8',**h):
        s.send_response(c); s.send_header('Content-Type',ct); s.send_header('Content-Length',str(len(b)))
        for k,v in h.items(): s.send_header(k.replace('_','-'),v)
        s.end_headers(); s.wfile.write(b)
    def do_GET(s): s.h()
    def do_POST(s):
        s.rfile.read(int(s.headers.get('content-length') or 0)); s.h()
    def h(s):
        u=urlparse(s.path); q={k:v[0] for k,v in parse_qs(u.query).items()}
        if u.path=='/state': S[q['t']]=q['p'] if S.get(q['t'])!='1' else '1'; return s.out(204,b'')
        if u.path=='/ad' : L.append((s.command,s.path)); print('AD',s.command,s.path,flush=True); return s.out(200,b'<h1 style="color:red">AD PAGE</h1>')
        if u.path in('/pop','/go'): print('DOOR',s.path,flush=True); return s.out(302,b'',Location=q.get('url') or q['x'])
        if u.path=='/res': b=repr((L[:],dict(S))).encode(); L.clear(); S.clear(); return s.out(200,b)
        if u.path=='/v.mp4':
            r=s.headers.get('Range')
            if r:
                a,_,e=r[6:].partition('-'); a=int(a); e=int(e) if e else len(V)-1
                return s.out(206,V[a:e+1],'video/mp4',Accept_Ranges='bytes',Content_Range=f'bytes {a}-{e}/{len(V)}')
            return s.out(200,V,'video/mp4',Accept_Ranges='bytes')
        if u.path=='/embed': return s.out(200,(f'<body style="margin:0">{VID}<script>var v=document.getElementById("v");document.addEventListener("click",()=>{{v.play();window.open("{AD}?t=frame");setTimeout(()=>{{top.location="{AD}?t=frametop"}},200)}});v.onplay=()=>pb.remove();setInterval(()=>{{fetch("/state?t=frame&p="+(v.paused?0:1),{{method:"POST"}})}},700)</script>').encode())
        if u.path=='/chal': return s.out(403,CH,cf_mitigated='challenge')
        if u.path=='/deny': return s.out(403,DN)
        if u.path=='/': return s.out(200,page(q.get('t','plain')).encode())
        s.out(404,b'')
L=[];S={}
PROBE='''<pre id=o style="font-size:15px;white-space:pre-wrap"></pre><script>%s
function nat(f){return /\\[native code\\]/.test(Function.prototype.toString.call(f))}
function rep(w,n){var k=Object.getOwnPropertyNames(w).filter(x=>/yue/i.test(x));return n+' open:'+nat(w.open)+' xhr:'+nat(w.XMLHttpRequest.prototype.open)+' fetch:'+nat(w.fetch)+' pause:'+nat(w.HTMLMediaElement.prototype.pause)+' click:'+nat(w.HTMLAnchorElement.prototype.click)+' globals:'+k.join(',')+'\\n'}
window.onload=()=>setTimeout(()=>{var t='status '+performance.getEntriesByType('navigation')[0].responseStatus+'\\n'+rep(window,'top');var i=document.createElement('iframe');document.body.appendChild(i);t+=rep(i.contentWindow,'blank');o.textContent=t},1500)</script>'''
CH=(PROBE%'window._cf_chl_opt={cType:"managed"};').encode(); DN=(PROBE%'').encode()
for p in(8098,):threading.Thread(target=ThreadingHTTPServer(('127.0.0.1',p),H).serve_forever,daemon=True).start()
ThreadingHTTPServer(('127.0.0.1',8099),H).serve_forever()
