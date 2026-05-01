"""
MedOS LAN Transfer Server (Full Repo)
Run on the OLD computer to serve the entire codebase, data, and models.
Safely excludes machine-specific folders (.venv, node_modules, etc).
"""

import http.server
import json
import os
import socket
import urllib.parse
from pathlib import Path

PORT = 9876
ROOT = Path(__file__).resolve().parent

EXCLUDE_DIRS = {
    ".git", ".venv", "venv", "node_modules", ".next", 
    "__pycache__", ".idea", ".claude", "test-results", "archive"
}
EXCLUDE_EXTS = {".log", ".pid", ".err", ".pyc", ".pyo"}


def get_lan_ip():
    try:
        s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        s.connect(("8.8.8.8", 80))
        ip = s.getsockname()[0]
        s.close()
        return ip
    except Exception:
        return "127.0.0.1"


def build_manifest():
    files = []
    for root, dirs, filenames in os.walk(ROOT):
        # Prevent traversal into excluded directories
        dirs[:] = [d for d in dirs if d not in EXCLUDE_DIRS and not d.startswith(".chrome-qbank") and not d.startswith(".edge-qbank")]
        
        root_path = Path(root)
        for f in filenames:
            path = root_path / f
            if path.suffix in EXCLUDE_EXTS:
                continue
            
            rel = path.relative_to(ROOT).as_posix()
            files.append({"path": rel, "size": path.stat().st_size})
    return files


def fmt_size(n):
    for unit in ("B", "KB", "MB", "GB", "TB"):
        if abs(n) < 1024:
            return f"{n:.1f} {unit}"
        n /= 1024
    return f"{n:.1f} PB"


class TransferHandler(http.server.BaseHTTPRequestHandler):

    def do_GET(self):
        path = urllib.parse.unquote(urllib.parse.urlparse(self.path).path).lstrip("/")
        if path in ("", "index.html"):
            self._serve_index()
        elif path == "manifest.json":
            self._serve_manifest()
        elif path.startswith("download/"):
            self._serve_file(path[9:])
        # Shortcut to easily fetch the pull script directly from the root URL
        elif path == "TRANSFER_PULL.ps1":
            self._serve_file("TRANSFER_PULL.ps1")
        else:
            self.send_error(404)

    def _serve_index(self):
        manifest = build_manifest()
        total = sum(f["size"] for f in manifest)
        ip = get_lan_ip()
        rows = ""
        for f in manifest[:80]:
            rows += f'<tr><td>{f["path"]}</td><td>{fmt_size(f["size"])}</td></tr>\n'
        if len(manifest) > 80:
            rows += f'<tr><td colspan="2"><em>… and {len(manifest)-80} more</em></td></tr>\n'

        html = f"""<!DOCTYPE html><html><head><meta charset="utf-8">
<title>MedOS Transfer</title><style>
body{{font-family:system-ui;background:#1a1a2e;color:#e0e0e0;max-width:820px;margin:40px auto;padding:20px}}
h1{{color:#00d4ff}}
.box{{background:#16213e;padding:20px;border-radius:12px;margin:20px 0}}
.cmd{{background:#0f0f23;padding:14px;border-radius:8px;font-family:monospace;color:#00ff88;margin:10px 0;user-select:all}}
table{{width:100%;border-collapse:collapse;margin:20px 0}}
th,td{{padding:6px 12px;text-align:left;border-bottom:1px solid #333}}
th{{color:#00d4ff}}
</style></head><body>
<h1>&#128230; MedOS Transfer Server</h1>
<div class="box">
<p><strong>{len(manifest)}</strong> files &middot; <strong>{fmt_size(total)}</strong></p>
<p>On the <em>new</em> computer, create an empty <strong>MedOS</strong> folder, open PowerShell inside it, and run:</p>
<div class="cmd">Invoke-WebRequest -Uri http://{ip}:{PORT}/TRANSFER_PULL.ps1 -OutFile TRANSFER_PULL.ps1; .\\TRANSFER_PULL.ps1 -From {ip}</div>
</div>
<h2>File list</h2>
<table><tr><th>Path</th><th>Size</th></tr>
{rows}</table></body></html>"""
        body = html.encode()
        self.send_response(200)
        self.send_header("Content-Type", "text/html; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def _serve_manifest(self):
        body = json.dumps(build_manifest(), indent=2).encode()
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def _serve_file(self, rel_path):
        file_path = self._resolve(rel_path)
        if not file_path:
            self.send_error(404, f"Not found: {rel_path}")
            return

        file_size = file_path.stat().st_size
        start, end = 0, file_size - 1

        rng = self.headers.get("Range")
        if rng:
            try:
                s, e = rng.strip().split("=")[1].split("-")
                start = int(s)
                end = int(e) if e else file_size - 1
            except Exception:
                self.send_error(416)
                return
            self.send_response(206)
            self.send_header("Content-Range", f"bytes {start}-{end}/{file_size}")
            self.send_header("Content-Length", str(end - start + 1))
        else:
            self.send_response(200)
            self.send_header("Content-Length", str(file_size))

        self.send_header("Content-Type", "application/octet-stream")
        self.send_header("Accept-Ranges", "bytes")
        self.end_headers()

        with open(file_path, "rb") as f:
            f.seek(start)
            remaining = end - start + 1
            while remaining > 0:
                chunk = f.read(min(1048576, remaining))
                if not chunk:
                    break
                try:
                    self.wfile.write(chunk)
                except (BrokenPipeError, ConnectionResetError, ConnectionAbortedError):
                    return
                remaining -= len(chunk)

    def _resolve(self, rel_path):
        try:
            candidate = (ROOT / rel_path).resolve()
            if ROOT not in candidate.parents and candidate != ROOT / rel_path:
                return None
        except Exception:
            return None
        
        if candidate.is_file():
            return candidate
        return None

    def log_message(self, fmt, *args):
        pass


def main():
    ip = get_lan_ip()
    manifest = build_manifest()
    total = sum(f["size"] for f in manifest)

    print()
    print("=" * 60)
    print("  MedOS LAN Transfer Server (Full Repo Mode)")
    print("=" * 60)
    print(f"  Files : {len(manifest)}")
    print(f"  Size  : {fmt_size(total)}")
    print()
    print(f"  Status page : http://{ip}:{PORT}")
    print()
    print(f"  On the NEW computer, create an empty folder, open PowerShell, and run:")
    print(f"  Invoke-WebRequest -Uri http://{ip}:{PORT}/TRANSFER_PULL.ps1 -OutFile TRANSFER_PULL.ps1; .\\TRANSFER_PULL.ps1 -From {ip}")
    print()
    print("  Ctrl+C to stop.")
    print("=" * 60)
    print()

    srv = http.server.HTTPServer(("0.0.0.0", PORT), TransferHandler)
    try:
        srv.serve_forever()
    except KeyboardInterrupt:
        print("\n  Stopped.")
        srv.server_close()


if __name__ == "__main__":
    main()
