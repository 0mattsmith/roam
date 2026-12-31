#!/usr/bin/env python3
"""
Can the web app live without the phone? Serves the page that finds out.

It signs in to Google in the browser, finds some songs on Drive and plays them
straight from there, timing everything. READ-ONLY: the scope it asks for cannot
change a file. Nothing leaves the browser except requests to Google.

    python tools/drive-test/serve.py      then open http://localhost:8091

A server of its own rather than `python -m http.server`, because that takes
file types from the Windows registry, where .js is often text/plain -- and a
browser will not run a service worker served as that.
"""
import os
from functools import partial
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer


class Page(SimpleHTTPRequestHandler):
    extensions_map = {".html": "text/html", ".js": "text/javascript", "": "application/octet-stream"}

    def end_headers(self):
        self.send_header("Cache-Control", "no-store")
        super().end_headers()

    def log_message(self, *args):
        pass


if __name__ == "__main__":
    here = os.path.dirname(os.path.abspath(__file__))
    print("Open http://localhost:8091  (Ctrl+C to stop)", flush=True)
    ThreadingHTTPServer(("127.0.0.1", 8091), partial(Page, directory=here)).serve_forever()
