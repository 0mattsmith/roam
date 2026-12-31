#!/usr/bin/env python3
"""
A pretend phone: the web interface in a browser, with no phone.

Serves the real assets out of :feature:webui, unchanged, over a made-up
library, and answers the way RoamWebServer does -- the 401 that puts the gate
up, ids as strings, and audio in SHORT 206s whatever range was asked for,
because that is the behaviour a media element is most likely to trip on. The
audio is a tone per song, made here, so playback, seeking, trims and moving on
to the next track can all be tried.

This exists because of a bug a phone was a terrible way to find: a class rule
out-specified [hidden], the PIN was accepted, and the gate stayed up over the
unlocked page. From the outside, an Unlock button that did nothing.

Usage, from the repo root:
    python3 tools/webui-preview.py [port]     then open the address, PIN 4817
"""

from __future__ import annotations

import io
import json
import math
import os
import re
import struct
import sys
import urllib.parse
import wave
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

ASSETS = "feature/webui/src/main/assets/web"
PIN = "4817"
PIECE = 64 * 1024  # Tiny, so even a ten second tone takes several.
BIG = -8646911284551352000  # Real ids are 64-bit hashes; a number would round.
TYPES = {"js": "application/javascript", "css": "text/css", "svg": "image/svg+xml",
         "png": "image/png", "html": "text/html", "webmanifest": "application/manifest+json"}

SHELF = [
    ("The Lanterns", [("Harbour Lights", 1994, 11), ("Second Winter", 1997, 9)]),
    ("Mara Quill", [("Paper Rooms", 2003, 10)]),
    ("Northbound", [("Signals (Deluxe)", 1985, 14), ("Glass Weather", 1988, 8), ("Exit Music for Nobody in Particular", 1991, 10)]),
    ("Various Artists", [("Now Playing 90s", 1999, 12)]),
] + [(f"Band {i:02d}", [(f"Record {i:02d}", 1970 + i, 6)]) for i in range(1, 60)]

artists, albums, songs = [], [], []
for name, records in SHELF:
    a = {"id": str(BIG + len(artists)), "name": name, "albumCount": len(records),
         "trackCount": sum(r[2] for r in records)}
    artists.append(a)
    for title, year, n in records:
        al = {"id": str(BIG + 1000 + len(albums)), "title": title, "artist": name, "year": year,
              "trackCount": n, "_artist": a["id"]}
        albums.append(al)
        for t in range(1, n + 1):
            deluxe = "Deluxe" in title
            s = {"id": str(BIG + 5000 + len(songs)), "title": f"Song {t} of {title}",
                 "artist": f"Guest {t}" if name == "Various Artists" else name,
                 "album": title, "albumId": al["id"], "albumArtist": name,
                 "discs": 2 if deluxe else 1, "discNo": (2 if t > 8 else 1) if deluxe else 1,
                 "trackNo": t - 8 if deluxe and t > 8 else t, "durationMs": 10000, "loved": t == 2 and year < 2000}
            if t == 3:  # Trimmed at both ends: plays for four seconds.
                s |= {"startMs": 3000, "endMs": 7000}
            songs.append(s)

COUNTS = {"needs-look": 41, "no-year": 180, "no-genre": 263, "no-cover": 12, "frozen": 4,
          "missing": 0}  # Zero on purpose: a finished job must still render.
left_log: list[dict] = []


def tone(index: int) -> bytes:
    out, rate = io.BytesIO(), 16000
    with wave.open(out, "wb") as w:
        w.setnchannels(1); w.setsampwidth(2); w.setframerate(rate)
        hz = 220 * 2 ** ((index % 12) / 12)
        w.writeframes(b"".join(struct.pack("<h", int(6000 * math.sin(2 * math.pi * hz * i / rate)))
                               for i in range(rate * 10)))
    return out.getvalue()


class Phone(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def log_message(self, *args): pass

    def send(self, status, body, kind="application/json", headers=()):
        if not isinstance(body, bytes):
            body = json.dumps(body).encode()
        self.send_response(status)
        self.send_header("Content-Type", kind)
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        for k, v in headers:
            self.send_header(k, v)
        self.end_headers()
        self.wfile.write(body)

    def let_in(self):
        if f"roam_pin={PIN}" in (self.headers.get("Cookie") or ""):
            return True
        self.send(401, {"error": "PIN required"})
        return False

    def do_POST(self):
        size = int(self.headers.get("Content-Length") or 0)
        form = {k: v[0] for k, v in urllib.parse.parse_qs(self.rfile.read(size).decode()).items()}
        if self.path == "/api/pin":
            if form.get("pin") != PIN:
                return self.send(403, {"error": "Wrong PIN"})
            return self.send(200, {"ok": True}, headers=[("Set-Cookie", f"roam_pin={PIN}; Path=/; HttpOnly; SameSite=Strict")])
        if not self.let_in():
            return
        m = re.match(r"^/api/track/(-?\d+)/(loved|left)$", self.path)
        if not m:
            return self.send(404, {"error": "No such thing"})
        for s in songs:
            if s["id"] == m[1]:
                if m[2] == "loved":
                    s["loved"] = form.get("loved") == "1"
                else:
                    left_log.append({"title": s["title"], **form})
                    print("left:", s["title"], form, flush=True)
        self.send(200, {"ok": True})

    def do_GET(self):
        url = urllib.parse.urlparse(self.path)
        q = {k: v[0] for k, v in urllib.parse.parse_qs(url.query).items()}
        if not url.path.startswith("/api/"):
            name = url.path.strip("/") or "index.html"
            path = os.path.join(ASSETS, os.path.basename(name))
            if not os.path.isfile(path):
                return self.send(404, {"error": "No such file"})
            return self.send(200, open(path, "rb").read(), TYPES.get(name.rsplit(".", 1)[-1], "application/octet-stream"))
        if not self.let_in():
            return
        rest = url.path[5:]
        lists = {"artists": artists, "albums": albums, "songs": songs,
                 "loved": [s for s in songs if s["loved"]]}
        if rest in lists:
            rows, at, n = lists[rest], int(q.get("offset", 0)), int(q.get("limit", 50))
            if q.get("sort") == "title":
                rows = sorted(rows, key=lambda r: r["title"])
            return self.send(200, {"rows": rows[at:at + n], "more": len(rows) > at + n})
        if rest == "counts":
            return self.send(200, {"counts": COUNTS, "library": {"tracks": len(songs)}})
        if rest == "_left":
            return self.send(200, left_log)
        if rest == "search":
            t = q.get("q", "").lower()
            a = [x for x in artists if t in x["name"].lower()]
            b = [x for x in albums if t in (x["title"] + x["artist"]).lower()]
            c = [x for x in songs if t in (x["title"] + x["artist"]).lower()]
            return self.send(200, {"artists": a[:60], "albums": b[:60], "songs": c[:60],
                                   "artistCount": len(a), "albumCount": len(b), "songCount": len(c)})
        if m := re.match(r"^artist/(-?\d+)$", rest):
            a = next((x for x in artists if x["id"] == m[1]), None)
            return self.send(200, {"artist": a, "albums": [x for x in albums if x["_artist"] == m[1]],
                                   "appearsOn": []}) if a else self.send(404, {"error": "Not in the library"})
        if m := re.match(r"^album/(-?\d+)$", rest):
            a = next((x for x in albums if x["id"] == m[1]), None)
            return self.send(200, {"album": a, "songs": [x for x in songs if x["albumId"] == m[1]]}) \
                if a else self.send(404, {"error": "Not in the library"})
        if rest.startswith("play/"):
            who = rest.split("/")[-1]
            name = next((x["name"] for x in artists if x["id"] == who), None)
            rows = [s for s in songs if s["artist"] == name] if name else \
                lists["loved"] if who == "loved" else songs[::-7]
            return self.send(200, {"rows": rows, "more": False})
        if m := re.match(r"^stream/(-?\d+)$", rest):
            index = next((i for i, s in enumerate(songs) if s["id"] == m[1]), None)
            if index is None:
                return self.send(416, {"error": "Nothing there to play"})
            data = tone(index)
            r = re.match(r"bytes=(\d+)-(\d*)", self.headers.get("Range") or "bytes=0-")
            first = int(r[1])
            if first >= len(data):
                return self.send(416, {"error": "Nothing there to play"})
            last = min(int(r[2] or len(data)), len(data) - 1, first + PIECE - 1)
            return self.send(206, data[first:last + 1], "audio/wav",
                             [("Accept-Ranges", "bytes"), ("Content-Range", f"bytes {first}-{last}/{len(data)}")])
        if m := re.match(r"^job/([a-z-]+)$", rest):
            n = COUNTS.get(m[1], 0)
            is_albums = m[1] == "no-cover"
            rows = [{**x, "folderPath": f"{x['artist']}/{x['title']}"} for x in albums] if is_albums else \
                [{**s, "tagState": ("PATH_INFERRED", "OK", "FAILED")[i % 3]} for i, s in enumerate(songs)]
            at = int(q.get("offset", 0))
            return self.send(200, {"job": m[1], "kind": "albums" if is_albums else "tracks", "total": n,
                                   "offset": at, "rows": rows[at:min(n, at + int(q.get("limit", 50)))]})
        self.send(404, {"error": "No such thing"})


if __name__ == "__main__":
    if not os.path.isdir(ASSETS):
        sys.exit(f"webui-preview: run me from the repo root ({ASSETS} not found)")
    port = int(sys.argv[1]) if len(sys.argv) > 1 and sys.argv[1].isdigit() else 8090
    print(f"webui-preview: http://localhost:{port}  PIN {PIN}  (Ctrl+C to stop)", flush=True)
    ThreadingHTTPServer(("127.0.0.1", port), Phone).serve_forever()
