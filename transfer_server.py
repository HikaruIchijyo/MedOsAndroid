"""
MedOS LAN Transfer Server.

Run on the OLD computer. It serves the portable project payload over HTTP:
source code, setup scripts, app assets, offline data, models, and backend .env.
It excludes generated dependency folders, browser profiles, logs, build output,
rebuildable backend indexes, and books unless explicitly requested.
"""

import html as html_lib
import http.server
import json
import os
import socket
import urllib.parse
from pathlib import Path

PORT = int(os.environ.get("MEDOS_TRANSFER_PORT", "9876"))
ROOT = Path(__file__).resolve().parent
INCLUDE_BOOKS = os.environ.get("MEDOS_TRANSFER_INCLUDE_BOOKS", "").strip().lower() in {
    "1",
    "true",
    "yes",
}

EXCLUDE_DIRS = {
    ".git",
    ".venv",
    "venv",
    "node_modules",
    ".next",
    "__pycache__",
    ".idea",
    ".claude",
    ".pytest_cache",
    ".mypy_cache",
    "test-results",
    "archive",
    "vectorstore",
}
EXCLUDE_EXTS = {
    ".log",
    ".pid",
    ".err",
    ".pyc",
    ".pyo",
    ".tmp",
    ".sqlite3",
    ".sqlite3-shm",
    ".sqlite3-wal",
}
EXCLUDE_DATA_TRANSIENT_EXTS = {".sqlite-shm", ".sqlite-wal"}


def _rel(path: Path) -> str:
    return path.relative_to(ROOT).as_posix()


def _excluded_dir(path: Path) -> bool:
    rel = _rel(path)
    name = path.name
    if name in EXCLUDE_DIRS:
        return True
    if name.startswith(".chrome-qbank") or name.startswith(".edge-qbank"):
        return True
    if not INCLUDE_BOOKS and (rel == "data/books" or rel.startswith("data/books/")):
        return True
    return False


def _excluded_file(path: Path) -> bool:
    rel = _rel(path)
    suffix = path.suffix.lower()
    if suffix in EXCLUDE_EXTS:
        # app/backend/*.sqlite3 are rebuildable indexes. Keep real databases
        # under data/ by only applying this rule outside data/.
        return not rel.startswith("data/")
    if rel.startswith("data/") and suffix in EXCLUDE_DATA_TRANSIENT_EXTS:
        return True
    return False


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
        root_path = Path(root)
        dirs[:] = [d for d in dirs if not _excluded_dir(root_path / d)]

        for f in filenames:
            path = root_path / f
            if _excluded_file(path):
                continue

            files.append({"path": _rel(path), "size": path.stat().st_size})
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
            rows += (
                f"<tr><td>{html_lib.escape(f['path'])}</td>"
                f"<td>{fmt_size(f['size'])}</td></tr>\n"
            )
        if len(manifest) > 80:
            rows += f'<tr><td colspan="2"><em>... and {len(manifest)-80} more</em></td></tr>\n'

        books_note = (
            "Books are included in this transfer."
            if INCLUDE_BOOKS
            else "Books are excluded. Add them later under data\\books or update LIBRARY_PATH."
        )

        html_body = f"""<!DOCTYPE html><html><head><meta charset="utf-8">
<title>MedOS Transfer</title><style>
body{{font-family:system-ui;background:#1a1a2e;color:#e0e0e0;max-width:820px;margin:40px auto;padding:20px}}
h1{{color:#00d4ff}}
.box{{background:#16213e;padding:20px;border-radius:12px;margin:20px 0}}
.cmd{{background:#0f0f23;padding:14px;border-radius:8px;font-family:monospace;color:#00ff88;margin:10px 0;user-select:all}}
table{{width:100%;border-collapse:collapse;margin:20px 0}}
th,td{{padding:6px 12px;text-align:left;border-bottom:1px solid #333}}
th{{color:#00d4ff}}
</style></head><body>
<h1>MedOS Transfer Server</h1>
<div class="box">
<p><strong>{len(manifest)}</strong> files &middot; <strong>{fmt_size(total)}</strong></p>
<p>{html_lib.escape(books_note)}</p>
<p>On the <em>new</em> computer, create an empty <strong>MedOS</strong> folder, open PowerShell inside it, and run:</p>
<div class="cmd">Invoke-WebRequest -Uri http://{ip}:{PORT}/TRANSFER_PULL.ps1 -OutFile TRANSFER_PULL.ps1; .\\TRANSFER_PULL.ps1 -From {ip}</div>
</div>
<h2>File list</h2>
<table><tr><th>Path</th><th>Size</th></tr>
{rows}</table></body></html>"""
        body = html_body.encode()
        self.send_response(200)
        self.send_header("Content-Type", "text/html; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self._write_body(body)

    def _serve_manifest(self):
        body = json.dumps(build_manifest(), indent=2).encode()
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self._write_body(body)

    def _serve_file(self, rel_path):
        file_path = self._resolve(rel_path)
        if not file_path:
            self.send_error(404, f"Not found: {rel_path}")
            return

        # Enforce exclusions to prevent auth/permission bypass for sensitive directories
        if _excluded_file(file_path):
            self.send_error(403, "Forbidden")
            return

        curr = file_path.parent
        while True:
            if _excluded_dir(curr):
                self.send_error(403, "Forbidden")
                return
            if curr == ROOT:
                break
            curr = curr.parent

        file_size = file_path.stat().st_size
        start, end = 0, file_size - 1

        rng = self.headers.get("Range")
        if rng:
            try:
                s, e = rng.strip().split("=")[1].split("-")
                start = int(s)
                end = min(int(e), file_size - 1) if e else file_size - 1
                if start < 0 or start >= file_size or end < start:
                    raise ValueError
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
            rel_path = rel_path.replace("\\", "/")
            if rel_path.startswith("/") or "\0" in rel_path:
                return None
            candidate = (ROOT / rel_path).resolve()
            try:
                candidate.relative_to(ROOT)
            except ValueError:
                return None
        except Exception:
            return None
        
        if candidate.is_file():
            return candidate
        return None

    def _write_body(self, body: bytes):
        try:
            self.wfile.write(body)
        except (BrokenPipeError, ConnectionResetError, ConnectionAbortedError):
            return

    def log_message(self, fmt, *args):
        pass


def main():
    ip = get_lan_ip()
    manifest = build_manifest()
    total = sum(f["size"] for f in manifest)

    print()
    print("=" * 60)
    print("  MedOS LAN Transfer Server")
    print("=" * 60)
    print(f"  Files : {len(manifest)}")
    print(f"  Size  : {fmt_size(total)}")
    print(f"  Books : {'included' if INCLUDE_BOOKS else 'excluded'}")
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
