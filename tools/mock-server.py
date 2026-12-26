#!/usr/bin/env python3
"""Fake server implementing BACKEND.md, for working on the app without the real one.

    ./tools/mock-server.py            # listens on localhost:8099
    adb reverse tcp:8099 tcp:8099     # lets the phone reach it

Then build the debug app against it:

    ./gradlew :app:installDebug -Patboard.serverUrl=http://localhost:8099

Made-up departures; stop 9999 always answers 503 so error handling can be seen.
"""
import json
import sys
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import unquote

STOPS = [
    {"code": "7001", "name": "Britomart Station", "lat": -36.8442, "lon": 174.7677},
    {"code": "1060", "name": "Ōtāhuhu Station", "lat": -36.9469, "lon": 174.8330},
    {"code": "9999", "name": "Broken Stop", "lat": -36.85, "lon": 174.76},
]
ETAG = '"mock-1"'
ROUTES = [("NX1", "Hibiscus Coast Station", 7, 40), ("25B", "City via Ponsonby Rd", 11, -20),
          ("70", "Botany", 13, None), ("NX2", "Albany Station", 17, 95)]


def departures(now):
    out = []
    for route, headsign, every, delay in ROUTES:
        step = every * 60
        for n in range(now // step - 1, now // step + 120 // every):
            due = n * step
            cancelled = route == "NX2" and n % 2 == 0
            live = delay is not None and not cancelled and due - now < 3000
            out.append({"trip_id": f"{route}-{n}", "route": route, "headsign": headsign, "scheduled": due,
                        "expected": due + delay if live else None, "cancelled": cancelled})
    return [d for d in out if (d["expected"] or d["scheduled"]) >= now - 30]


class Handler(BaseHTTPRequestHandler):
    def reply(self, code, body=None, **headers):
        self.send_response(code)
        data = b"" if body is None else json.dumps(body, ensure_ascii=False).encode()
        for k, v in headers.items():
            self.send_header(k.replace("_", "-"), v)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def do_GET(self):
        parts = [unquote(p) for p in self.path.split("?")[0].strip("/").split("/")]
        if parts == ["v1", "stops"]:
            if self.headers.get("If-None-Match") == ETAG:
                return self.reply(304, ETag=ETAG)
            return self.reply(200, {"stops": STOPS}, ETag=ETAG)
        if len(parts) == 4 and parts[:2] == ["v1", "stops"] and parts[3] == "departures":
            if parts[2] == "9999":
                return self.reply(503, {"error": "unavailable"}, Retry_After="45")
            if any(s["code"] == parts[2] for s in STOPS):
                now = int(time.time())
                return self.reply(200, {"stop": parts[2], "generated_at": now, "departures": departures(now)},
                                  Cache_Control="public, max-age=15")
        self.reply(404, {"error": "not found"})


if __name__ == "__main__":
    port = int(sys.argv[1]) if len(sys.argv) > 1 else 8099
    print(f"Mock server on http://localhost:{port}", flush=True)
    ThreadingHTTPServer(("127.0.0.1", port), Handler).serve_forever()
