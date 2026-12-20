"""Synthetic fileway cinema read fixture. Loopback only; never use a real account."""
import argparse
import base64
from contextlib import contextmanager
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import secrets
import struct
import sys
from threading import Event, Thread
import zlib


ROOT = "/api/media-library/v1"
LIBRARY = "fixture-films"
COLLECTION = "fixture-collection"
MOVIES = {
    "aurora": ("穿过极昼后那座看不见尽头的海岸线", "Beyond the Daylight", 2024, 8.6),
    "night": ("午夜列车", "Midnight Train", 2021, 7.8),
}
USERNAME = "cinema-fixture"
USER_ID = 7
CONTINUE_MS = 3_700_000
DURATION_MS = 10_000_000
PLOT = "港口的灯熄灭后，旅人循着潮水找到一条从未画在地图上的航线。"


def item_path(item_id):
    return f"{ROOT}/libraries/{LIBRARY}/items/{item_id}"


def art_path(item_id, kind):
    return f"{item_path(item_id)}/artwork/{item_id}-{kind}"


def _png(width, height, bright):
    """Small self-generated gradient + horizon, RGB PNG, no third-party assets."""
    def chunk(tag, data):
        return struct.pack(">I", len(data)) + tag + data + struct.pack(">I", zlib.crc32(tag + data))

    warm, dark = ((202, 150, 101), (35, 52, 69)) if bright else ((57, 92, 129), (8, 15, 30))
    pixels = bytearray()
    for y in range(height):
        pixels.append(0)
        for x in range(width):
            # The bright side of the banner deliberately reaches behind the title.
            ridge = (x * 37 // width + x * x * 65 // (width * width)) % 72
            sky = y < height * (0.53 + ridge / 650)
            light = max(0, 103 - abs(x * 135 // width - (38 if bright else 106)) - y * 48 // height)
            # An extended sunlit bank behind the title must cross the production
            # upper-tail veil threshold, not merely be brighter on average.
            glare_x = max(0, min(100, 310 - x * 540 // width))
            glare_y = max(0, min(100, 252 - y * 470 // height))
            glare = min(glare_x, glare_y) if bright and sky else 0
            for hi, lo, highlight in zip(warm, dark, (246, 222, 192)):
                base = lo + (hi - lo) * light // (118 if sky else 215)
                pixels.append(base + (highlight - base) * glare // 100)
    header = struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0)
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", header) + chunk(b"IDAT", zlib.compress(pixels)) + chunk(b"IEND", b"")


def _card(item_id, metadata_state="ready"):
    title, original, year, score = MOVIES[item_id]
    def artwork(kind):
        return {"assetId": f"{item_id}-{kind}", "endpoint": art_path(item_id, kind)}
    return {
        "ref": {"libraryId": LIBRARY, "itemId": item_id}, "structureKind": "movie",
        "title": title, "originalTitle": original, "year": year, "primaryRating": {"value": score},
        "contentCategories": ["冒险", "剧情"], "availability": "available", "metadataState": metadata_state,
        "duration": {"seconds": DURATION_MS // 1000},
        "canActions": {"play": True, "resume": True},
        "artwork": artwork("poster"), "backdrop": artwork("backdrop"),
        "officialCollection": {"id": COLLECTION, "name": "合成海岸与夜行"},
    }


def _variant(item_id):
    return {"itemId": item_id, "variantId": "fixture-cut", "editionId": "fixture-edition",
            "bindingId": f"{item_id}-binding", "sourceFileId": f"{item_id}-file", "fileRevision": 1,
            "identityEpoch": 1, "weakIdentity": False, "displayName": "仅供预览的合成影片.mkv",
            "durationSeconds": DURATION_MS // 1000, "availability": "available", "isDefault": True}


def _row(name, cards=None):
    row = {"id": name, "state": "ready", "endpoint": f"{ROOT}/home/rows/{name}"}
    if name == "continue":
        row["continuing"] = [{"card": cards[0], "variant": _variant("aurora"), "revision": "a" * 43,
                              "positionMs": CONTINUE_MS, "durationMs": DURATION_MS}]
    else:
        row["items"] = cards
    return row


class _Fixture(ThreadingHTTPServer):
    def __init__(self, initially_online):
        self.username = USERNAME
        self.password = secrets.token_urlsafe(18)
        payload = json.dumps({"user": {"id": USER_ID}, "fixture": secrets.token_hex(12)}).encode()
        # This is a parser fixture, not a signed security token.
        self.token = "fixture." + base64.urlsafe_b64encode(payload).decode().rstrip("=") + ".synthetic"
        self.metadata_online = Event()
        self.set_metadata_online(initially_online)
        self.artwork = {
            art_path(item, kind): _png(*size, bright=(item == "aurora"))
            for item in MOVIES
            for kind, size in (("backdrop", (960, 540)), ("poster", (240, 360)))
        }
        super().__init__(("127.0.0.1", 0), _Handler)

    @property
    def address(self):
        return f"http://127.0.0.1:{self.server_port}"

    def set_metadata_online(self, online=True):
        if online:
            self.metadata_online.set()
        else:
            self.metadata_online.clear()


class _Handler(BaseHTTPRequestHandler):
    def setup(self):
        self.request.settimeout(3)
        super().setup()

    def log_message(self, *unused):
        pass  # Do not capture request history, local profiles or headers.

    def _send(self, status, content=b"", content_type="application/json"):
        self.send_response(status)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(content)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(content)

    def _json(self, value):
        self._send(200, json.dumps(value, ensure_ascii=False).encode("utf-8"))

    def _valid(self):
        return self.headers.get_all("Host") == [f"127.0.0.1:{self.server.server_port}"]

    def _authorized(self):
        return self.headers.get_all("X-Auth") == [self.server.token]

    def _login_body(self):
        lengths = self.headers.get_all("Content-Length", [])
        if (len(lengths) != 1 or not lengths[0].isascii() or not lengths[0].isdecimal()
                or len(lengths[0]) > 4 or not 0 < int(lengths[0]) <= 1024
                or self.headers.get("Transfer-Encoding") is not None
                or self.headers.get_content_type() != "application/json"):
            return None
        try:
            return json.loads(self.rfile.read(int(lengths[0])))
        except (UnicodeError, ValueError):
            return None

    def do_POST(self):
        if not self._valid():
            return self._send(400)
        if self.path != "/api/login":
            return self._send(405)
        body = self._login_body()
        expected = {"username": self.server.username, "password": self.server.password, "recaptcha": ""}
        if body != expected:
            return self._send(401)
        self._send(200, self.server.token.encode("ascii"), "text/plain")

    def do_GET(self):
        if not self._valid():
            return self._send(400)
        if not self._authorized():
            return self._send(401)
        path = self.path
        if path == f"/api/users/{USER_ID}":
            return self._json({"id": USER_ID, "username": "影视合成验收", "perm": {"download": False, "admin": False}})
        if path == "/api/client-capabilities":
            return self._json({"authMethod": "json", "catalogWatchProgressV1": True})
        if path in ("/api/resources/", "/api/resources/?metadata=1"):
            return self._json({"wirePath": "/", "path": "/", "name": "", "isDir": True, "size": 0, "items": []})
        if path in self.server.artwork:
            return self._send(200, self.server.artwork[path], "image/png")

        cards = [_card(item) for item in MOVIES]
        if path == f"{ROOT}/home":
            return self._json({"state": "ready", "libraries": [{"id": LIBRARY, "name": "合成电影库"}],
                               "capabilities": {"localCatalog": True, "collections": True, "watchState": True},
                               "hero": _row("hero", cards),
                               "rows": [_row("continue", cards), _row("recently-added", cards)]})
        for row in ("hero", "continue", "recently-added"):
            if path == f"{ROOT}/home/rows/{row}":
                return self._json(_row(row, cards))
        if path in (f"{ROOT}/catalog/collections/{COLLECTION}/works?libraryId={LIBRARY}&limit=48",
                    f"{ROOT}/catalog/items?limit=48&sort=id&libraryId={LIBRARY}"):
            return self._json({"pageState": "ready", "hasMore": False, "items": cards})
        for item_id in MOVIES:
            if path == item_path(item_id):
                online = item_id != "aurora" or self.server.metadata_online.is_set()
                data = {"pageState": "ready" if online else "partial_metadata",
                        "item": {"libraryId": LIBRARY, "id": item_id},
                        "card": _card(item_id, "ready" if online else "offline"),
                        "credits": []}
                if online:
                    data["fields"] = {"plot": {"values": [PLOT], "explicitClear": False}}
                return self._json(data)
            if path == item_path(item_id) + "/variants?limit=100&includeUnavailable=true":
                return self._json({"items": [_variant(item_id)]})
        self._send(404)


@contextmanager
def cinema_fixture(*, initially_online=False):
    """Own the process-local disposable server; no files or global settings touched."""
    with _Fixture(initially_online) as server:
        worker = Thread(target=server.serve_forever, kwargs={"poll_interval": 0.05}, daemon=True)
        worker.start()
        try:
            yield server
        finally:
            server.shutdown()
            worker.join()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--metadata-online", action="store_true")
    args = parser.parse_args()
    with cinema_fixture(initially_online=args.metadata_online) as fixture:
        # Only generated credentials for this process; do not save them in test receipts.
        print(json.dumps({"address": fixture.address, "username": fixture.username, "password": fixture.password}),
              flush=True)
        # State-control is process-local through stdin, never a privileged HTTP endpoint.
        for line in sys.stdin:
            command = line.strip()
            if command == "quit":
                break
            if command in ("online", "offline"):
                fixture.set_metadata_online(command == "online")
                print(json.dumps({"metadata": command}), flush=True)


if __name__ == "__main__":
    main()
