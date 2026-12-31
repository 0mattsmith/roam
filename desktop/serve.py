#!/usr/bin/env python3
"""
Runs the desktop Roam in a browser: the web interface's own screens, with the
library read straight from Drive instead of through the phone.

    python desktop/serve.py               then open http://localhost:8091

A file in desktop/web wins over one of the same name in the phone's web assets,
which is the whole of how the two versions differ. See docs/DESKTOP.md.

Not `python -m http.server`, because that takes file types from the Windows
registry, where .js is often text/plain, and a browser will not run that.
"""
import os
import sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

HERE = os.path.dirname(os.path.abspath(__file__))
PLACES = [os.path.join(HERE, "web"),
          os.path.join(HERE, "..", "feature", "webui", "src", "main", "assets", "web")]
TYPES = {"html": "text/html", "js": "text/javascript", "css": "text/css", "svg": "image/svg+xml",
         "png": "image/png", "webmanifest": "application/manifest+json"}
PORT = 8091


class Page(BaseHTTPRequestHandler):
    def do_GET(self):
        name = os.path.basename(self.path.split("?")[0]) or "index.html"
        path = next((p for p in (os.path.join(d, name) for d in PLACES) if os.path.isfile(p)), None)
        body = open(path, "rb").read() if path else b"No such file"
        self.send_response(200 if path else 404)
        self.send_header("Content-Type", TYPES.get(name.rsplit(".", 1)[-1], "application/octet-stream"))
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, *args):
        pass


class Server(ThreadingHTTPServer):
    # On Windows this flag lets a second server share a port that is taken, and
    # the first one goes on answering: the page then comes from whatever was
    # left running. Elsewhere it only means a quick restart works.
    allow_reuse_address = os.name != "nt"


if __name__ == "__main__":
    try:
        server = Server(("127.0.0.1", PORT), Page)
    except OSError:
        sys.exit(f"Port {PORT} is taken. Another server is still running: close its window, then try again.")
    print(f"Open http://localhost:{PORT}  (Ctrl+C to stop)", flush=True)
    server.serve_forever()
