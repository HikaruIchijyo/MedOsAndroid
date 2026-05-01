#!/usr/bin/env python3
"""
MedOS startup status server.
Serves a live browser status page on port 4321 while backend + frontend start up.
Shuts itself down ~35 s after both services are healthy (after auto-redirect fires).
"""
import http.server
import json
import os
import socket
import threading
import time
from pathlib import Path

PORT = 4321
APP_DIR = Path(__file__).parent
LAN_IP = os.environ.get("MEDOS_LAN_IP", "localhost")

# ── HTML status page ──────────────────────────────────────────────────────────
HTML = r"""<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="UTF-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<title>MedOS — Starting</title>
<style>
*{margin:0;padding:0;box-sizing:border-box}
body{background:#07090f;color:#cbd5e1;font-family:'SF Mono',Consolas,'Courier New',monospace;
  min-height:100vh;display:flex;flex-direction:column;align-items:center;
  justify-content:center;padding:2rem;gap:0}
.brand{display:flex;align-items:baseline;gap:0.5rem;margin-bottom:0.35rem}
.logo{font-size:1.9rem;font-weight:700;letter-spacing:0.08em;
  background:linear-gradient(135deg,#60a5fa,#818cf8);-webkit-background-clip:text;
  -webkit-text-fill-color:transparent;background-clip:text}
.version{font-size:0.75rem;color:#334155;letter-spacing:0.05em}
.tagline{font-size:0.78rem;color:#334155;margin-bottom:2.5rem;letter-spacing:0.03em}
.cards{display:flex;flex-direction:column;gap:1rem;width:100%;max-width:600px}
.card{background:#0d1117;border:1px solid #1e293b;border-radius:10px;
  padding:1rem 1.25rem;transition:border-color .3s}
.card.card-ready{border-color:#166534}
.card.card-error{border-color:#7f1d1d}
.card-head{display:flex;align-items:center;gap:0.65rem;margin-bottom:0.55rem}
.dot{width:9px;height:9px;border-radius:50%;flex-shrink:0;transition:background .4s}
.dot-wait{background:#1e293b;animation:blink 2s ease-in-out infinite}
.dot-boot{background:#d97706;animation:blink 0.7s ease-in-out infinite}
.dot-up  {background:#22c55e}
.dot-err {background:#ef4444}
@keyframes blink{0%,100%{opacity:1}50%{opacity:.25}}
.svc-name{font-size:0.85rem;font-weight:600;color:#94a3b8;letter-spacing:0.04em}
.svc-badge{margin-left:auto;font-size:0.7rem;color:#334155;letter-spacing:0.03em}
.svc-badge.badge-up{color:#4ade80}
.svc-badge.badge-err{color:#f87171}
.log-box{font-size:0.68rem;line-height:1.65;color:#334155;
  display:flex;flex-direction:column;gap:1px;min-height:1.65em}
.line{white-space:pre;overflow:hidden;text-overflow:ellipsis}
.line-ok{color:#4ade80}.line-warn{color:#fbbf24}.line-err{color:#f87171}
.line-info{color:#475569}

.ready-box{display:none;flex-direction:column;align-items:center;gap:0.85rem;
  margin-top:2rem;width:100%;max-width:600px;animation:fadein .5s ease}
.ready-box.show{display:flex}
@keyframes fadein{from{opacity:0;transform:translateY(8px)}to{opacity:1;transform:none}}
.open-btn{display:inline-flex;align-items:center;gap:0.5rem;background:#1d4ed8;
  color:#fff;font-family:inherit;font-size:0.95rem;font-weight:600;
  padding:0.75rem 2rem;border-radius:8px;border:none;cursor:pointer;
  text-decoration:none;transition:background .2s,transform .1s}
.open-btn:hover{background:#2563eb;transform:translateY(-1px)}
.app-url{font-size:0.78rem;color:#3b82f6;letter-spacing:0.02em}
.countdown{font-size:0.72rem;color:#334155}
.divider{width:100%;max-width:600px;height:1px;background:#0f172a;margin:2.5rem 0 0}
.hint{font-size:0.68rem;color:#1e293b;margin-top:0.75rem}
</style>
</head>
<body>
<div class="brand"><span class="logo">MedOS</span><span class="version">v1</span></div>
<div class="tagline">Clinical Intelligence Platform &nbsp;·&nbsp; Starting up…</div>

<div class="cards">
  <div class="card" id="card-be">
    <div class="card-head">
      <div class="dot dot-wait" id="dot-be"></div>
      <span class="svc-name">Backend &nbsp;<span style="color:#334155;font-weight:400">FastAPI · :8002</span></span>
      <span class="svc-badge" id="badge-be">waiting</span>
    </div>
    <div class="log-box" id="log-be"><span class="line line-info">—</span></div>
  </div>
  <div class="card" id="card-fe">
    <div class="card-head">
      <div class="dot dot-wait" id="dot-fe"></div>
      <span class="svc-name">Frontend &nbsp;<span style="color:#334155;font-weight:400">Next.js · :3000</span></span>
      <span class="svc-badge" id="badge-fe">waiting</span>
    </div>
    <div class="log-box" id="log-fe"><span class="line line-info">—</span></div>
  </div>
</div>

<div class="ready-box" id="ready-box">
  <a class="open-btn" id="open-btn" href="#">Open MedOS &rarr;</a>
  <span class="app-url" id="app-url"></span>
  <span class="countdown" id="countdown"></span>
</div>

<div class="divider"></div>
<div class="hint">Logs: app\backend.log &nbsp;·&nbsp; app\frontend.log &nbsp;·&nbsp; This window closes automatically.</div>

<script>
let launched = false, timer = null;

function esc(s){return s.replace(/&/g,'&amp;').replace(/</g,'&lt;').replace(/>/g,'&gt;')}

function lineClass(s){
  const l=s.toLowerCase();
  if(/error|fatal|failed|exception|heap out/.test(l)) return 'line-err';
  if(/warn/.test(l)) return 'line-warn';
  if(/ready|started|complete|running|✓|▲/.test(l)) return 'line-ok';
  return 'line-info';
}

function applyService(id, d){
  const dot=document.getElementById('dot-'+id);
  const badge=document.getElementById('badge-'+id);
  const card=document.getElementById('card-'+id);
  const log=document.getElementById('log-'+id);

  dot.className='dot '+(d.state==='ready'?'dot-up':d.state==='error'?'dot-err':d.state==='loading'?'dot-boot':'dot-wait');
  badge.textContent=d.label;
  badge.className='svc-badge'+(d.state==='ready'?' badge-up':d.state==='error'?' badge-err':'');
  card.className='card'+(d.state==='ready'?' card-ready':d.state==='error'?' card-error':'');

  if(d.lines && d.lines.length){
    log.innerHTML=d.lines.map(l=>`<span class="line ${lineClass(l)}">${esc(l)}</span>`).join('');
  }
}

function startCountdown(url){
  let n=6;
  const el=document.getElementById('countdown');
  timer=setInterval(()=>{
    n--;
    el.textContent='Opening in '+n+'s…';
    if(n<=0){clearInterval(timer);window.location.href=url;}
  },1000);
  el.textContent='Opening in '+n+'s…';
}

async function poll(){
  try{
    const r=await fetch('/api/status');
    if(!r.ok) throw new Error();
    const d=await r.json();
    applyService('be',d.backend);
    applyService('fe',d.frontend);

    if(d.ready && !launched){
      launched=true;
      const box=document.getElementById('ready-box');
      const btn=document.getElementById('open-btn');
      const url=document.getElementById('app-url');
      btn.href=d.app_url;
      url.textContent=d.app_url;
      box.classList.add('show');
      startCountdown(d.app_url);
      return; // stop polling
    }
  }catch(e){}
  if(!launched) setTimeout(poll,600);
}

poll();
</script>
</body>
</html>
"""


# ── Helpers ──────────────────────────────────────────────────────────────────

def is_up(port: int) -> bool:
    try:
        s = socket.create_connection(("127.0.0.1", port), timeout=1.0)
        s.close()
        return True
    except OSError:
        return False


def tail(path: Path, n: int = 6) -> list[str]:
    try:
        text = path.read_text(encoding="utf-8", errors="replace").strip()
        lines = [l for l in text.splitlines() if l.strip()]
        return lines[-n:]
    except Exception:
        return []


def get_status() -> dict:
    be_up = is_up(8002)
    fe_up = is_up(3000)

    be_lines = tail(APP_DIR / "backend.log") or tail(APP_DIR / "backend.err")
    fe_lines = tail(APP_DIR / "frontend.log") or tail(APP_DIR / "frontend.err")

    def svc(up: bool, lines: list[str]) -> dict:
        if up:
            return {"state": "ready", "label": "running", "ready": True, "lines": lines}
        has_err = any("error" in l.lower() or "fatal" in l.lower() or "heap out" in l.lower()
                      for l in lines)
        if has_err:
            return {"state": "error", "label": "error", "ready": False, "lines": lines}
        if lines:
            return {"state": "loading", "label": "starting…", "ready": False, "lines": lines}
        return {"state": "waiting", "label": "waiting", "ready": False, "lines": []}

    return {
        "backend": svc(be_up, be_lines),
        "frontend": svc(fe_up, fe_lines),
        "ready": be_up and fe_up,
        "app_url": f"http://{LAN_IP}:3000",
    }


# ── HTTP handler ──────────────────────────────────────────────────────────────

_stop = threading.Event()


class Handler(http.server.BaseHTTPRequestHandler):
    def log_message(self, *_):
        pass  # silence access log

    def do_GET(self):
        if self.path in ("/", "/index.html"):
            body = HTML.encode()
            self.send_response(200)
            self.send_header("Content-Type", "text/html; charset=utf-8")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)

        elif self.path == "/api/status":
            data = get_status()
            body = json.dumps(data).encode()
            self.send_response(200)
            self.send_header("Content-Type", "application/json")
            self.send_header("Cache-Control", "no-cache")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)

        else:
            self.send_response(404)
            self.end_headers()


def _watcher():
    """Shut down ~35 s after both services are healthy (time for browser redirect)."""
    while not _stop.is_set():
        if get_status()["ready"]:
            time.sleep(35)
            _stop.set()
            return
        time.sleep(1)


# ── Entry point ───────────────────────────────────────────────────────────────

if __name__ == "__main__":
    srv = http.server.HTTPServer(("127.0.0.1", PORT), Handler)
    srv.timeout = 0.5
    threading.Thread(target=_watcher, daemon=True).start()
    while not _stop.is_set():
        srv.handle_request()
    srv.server_close()
