import importlib.util
import json
from pathlib import Path
import struct
import unittest
import http.client
from urllib.parse import urlsplit
import zlib


SOURCE = Path(__file__).resolve().parents[1] / "CinemaLoopbackFixture.py"
SPEC = importlib.util.spec_from_file_location("cinema_fixture", SOURCE)
API = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(API)


class CinemaLoopbackFixtureTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.life = API.cinema_fixture()
        cls.server = cls.life.__enter__()
        cls.addClassCleanup(cls.life.__exit__, None, None, None)
        status, cls.token, mime = cls.send(
            "POST", "/api/login", json.dumps({"username": cls.server.username,
                                             "password": cls.server.password, "recaptcha": ""}),
            {"Content-Type": "application/json"},
        )
        assert status == 200 and mime == "text/plain"

    @classmethod
    def send(cls, method, path, body=None, headers=None):
        addr = urlsplit(cls.server.address)
        assert addr.hostname == "127.0.0.1"
        conn = http.client.HTTPConnection(addr.hostname, addr.port, timeout=5)
        try:
            conn.request(method, path, body, headers or {})
            response = conn.getresponse()
            return response.status, response.read(), response.headers.get_content_type()
        finally:
            conn.close()

    def get(self, path):
        status, data, mime = self.send("GET", path, headers={"X-Auth": self.token.decode()})
        self.assertEqual(status, 200)
        self.assertEqual(mime, "application/json")
        return json.loads(data)

    def test_authenticated_loopback_only_and_no_http_state_control(self):
        self.assertEqual(self.server.server_address[0], "127.0.0.1")
        path = API.ROOT + "/home"
        for headers, status in [
            ({}, 401), ({"X-Auth": "not-this-run"}, 401),
            ({"Host": "somewhere-else.invalid", "X-Auth": self.token.decode()}, 400),
        ]:
            self.assertEqual(self.send("GET", path, headers=headers)[0], status)
        self.assertEqual(self.send("POST", "/api/login", "{}", {"Content-Type": "application/json"})[0], 401)
        self.assertEqual(self.send("POST", API.item_path("aurora"), headers={"X-Auth": self.token.decode()})[0], 405)
        self.assertEqual(self.send("GET", "/api/login", headers={"X-Auth": self.token.decode()})[0], 404)
        self.assertFalse(self.get("/api/users/7")["perm"]["download"])
        self.assertEqual(self.get("/api/client-capabilities")["authMethod"], "json")
        self.assertTrue(self.get("/api/resources/")["isDir"])

    def test_hero_rail_collection_and_resume_data_have_same_exact_identities(self):
        home = self.get(API.ROOT + "/home")
        self.assertEqual(home["state"], "ready")
        heroes = home["hero"]["items"]
        self.assertEqual(len(heroes), 2)
        self.assertGreater(len(heroes[0]["title"]), 12)
        self.assertEqual(self.get(home["hero"]["endpoint"]), home["hero"])
        continue_row = home["rows"][0]
        self.assertEqual(self.get(continue_row["endpoint"]), continue_row)
        [entry] = continue_row["continuing"]
        self.assertEqual(entry["card"]["ref"], heroes[0]["ref"])
        self.assertEqual(entry["variant"]["itemId"], heroes[0]["ref"]["itemId"])
        self.assertEqual(entry["positionMs"] * 100, entry["durationMs"] * 37)
        self.assertEqual(len(entry["revision"]), 43)
        self.assertFalse(entry["variant"]["weakIdentity"])
        collection = heroes[0]["officialCollection"]["id"]
        library = home["libraries"][0]["id"]
        page = self.get(f"{API.ROOT}/catalog/collections/{collection}/works?libraryId={library}&limit=48")
        self.assertEqual(page, {"pageState": "ready", "hasMore": False, "items": heroes})
        variants = self.get(API.item_path("aurora") + "/variants?limit=100&includeUnavailable=true")
        self.assertEqual(variants["items"], [entry["variant"]])

    def test_artwork_is_valid_rgb_with_landscape_portrait_and_brightness_difference(self):
        def luminance(path, width, height):
            status, body, mime = self.send("GET", path, headers={"X-Auth": self.token.decode()})
            self.assertEqual((status, mime), (200, "image/png"))
            self.assertEqual(body[:8], bytes.fromhex("89504e470d0a1a0a"))
            pos, compressed = 8, b""
            while pos < len(body):
                size = struct.unpack_from(">I", body, pos)[0]
                tag = body[pos+4:pos+8]
                data = body[pos+8:pos+8+size]
                check = struct.unpack_from(">I", body, pos+8+size)[0]
                self.assertEqual(check, zlib.crc32(tag + data))
                if tag == b"IHDR":
                    self.assertEqual(struct.unpack(">IIBBBBB", data), (width, height, 8, 2, 0, 0, 0))
                if tag == b"IDAT":
                    compressed += data
                pos += 12 + size
            pixels = zlib.decompress(compressed)
            self.assertEqual(len(pixels), (3 * width + 1) * height)
            return sum(pixels) / len(pixels)
        self.assertGreater(luminance(API.art_path("aurora", "backdrop"), 960, 540),
                           2 * luminance(API.art_path("night", "backdrop"), 960, 540))
        for item in API.MOVIES:
            self.assertGreater(luminance(API.art_path(item, "poster"), 240, 360), 0)

    def test_bright_banner_covers_upper_tail_veil_not_just_a_higher_mean(self):
        # Deterministic box samples at the native 48×32 swatch dimensions;
        # this regression check does not simulate WIC interpolation or itself prove UI.
        def sample(item_id):
            status, body, mime = self.send("GET", API.art_path(item_id, "backdrop"),
                                           headers={"X-Auth": self.token.decode()})
            self.assertEqual((status, mime), (200, "image/png"))
            w, h = struct.unpack_from(">II", body, 16)
            chunks, offset = [], 8
            while offset < len(body):
                n, kind = struct.unpack_from(">I4s", body, offset)
                if kind == b"IDAT":
                    chunks.append(body[offset + 8:offset + 8 + n])
                offset += 12 + n
            rows = zlib.decompress(b"".join(chunks))
            swatch = []
            for row in range(32):
                y0, y1 = row * h // 32, (row + 1) * h // 32
                for col in range(48):
                    x0, x1 = col * w // 48, (col + 1) * w // 48
                    count, total = (x1 - x0) * (y1 - y0), 0
                    for y in range(y0, y1):
                        for x in range(x0, x1):
                            i = y * (3 * w + 1) + 1 + x * 3
                            r, g, b = rows[i:i + 3]
                            total += (54 * r + 183 * g + 19 * b) >> 8
                    swatch.append(total // count)
            return swatch

        bright, dark = sample("aurora"), sample("night")
        # .30 veil threshold rounds to a 160 luma bin. Keep a wide sampling margin.
        self.assertGreaterEqual(sum(value >= 176 for value in bright), 185)
        self.assertEqual(sum(value >= 160 for value in dark), 0)
        self.assertGreaterEqual(sum(bright[row * 48 + col] < 130
                                    for row in range(32) for col in range(30, 48)), 500)

    def test_recovery_is_explicit_not_consumed_by_hero_synopsis_reads(self):
        item = API.item_path("aurora")
        other = API.item_path("night")
        try:
            for _ in range(3):
                offline = self.get(item)
                self.assertEqual((offline["pageState"], offline["card"]["metadataState"]),
                                 ("partial_metadata", "offline"))
                self.assertNotIn("fields", offline)
                self.assertTrue(offline["card"]["canActions"]["play"])
            self.assertEqual(self.get(other)["pageState"], "ready")
            self.server.set_metadata_online()
            online = self.get(item)
            self.assertEqual(online["pageState"], "ready")
            self.assertEqual(online["fields"]["plot"]["values"], [API.PLOT])
            self.assertEqual(online["item"], offline["item"])
            self.assertEqual(online["card"]["ref"], offline["card"]["ref"])
        finally:
            self.server.set_metadata_online(False)


if __name__ == "__main__":
    unittest.main()
