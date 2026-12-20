"""Contract and localhost tests for the separate cinema episode resize fixture."""
import http.client
import json
from pathlib import Path
import struct
import sys
import unittest
from urllib.parse import urlsplit


sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import CinemaEpisodesLoopbackFixture as api
import CinemaLoopbackFixture as films


def send(server, method, path, body=None, headers=None):
    target = urlsplit(server.address)
    if target.hostname != "127.0.0.1" or target.scheme != "http":
        raise ValueError("Tests only use a private fixture on 127.0.0.1")
    conn = http.client.HTTPConnection(target.hostname, target.port, timeout=5)
    try:
        conn.request(method, path, body, headers or {})
        reply = conn.getresponse()
        return reply.status, reply.read(), reply.headers.get_content_type()
    finally:
        conn.close()


def login(server):
    status, token, mime = send(server, "POST", "/api/login",
                              json.dumps({"username": server.username, "password": server.password, "recaptcha": ""}),
                              {"Content-Type": "application/json"})
    if (status, mime) != (200, "text/plain"):
        raise AssertionError("isolated fixture login failed")
    return {"X-Auth": token.decode("ascii")}


class CinemaEpisodeLoopbackTests(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.life = api.episodes_fixture()
        cls.server = cls.life.__enter__()
        cls.addClassCleanup(cls.life.__exit__, None, None, None)
        cls.headers = login(cls.server)
        cls.films_life = films.cinema_fixture()
        cls.film_server = cls.films_life.__enter__()
        cls.addClassCleanup(cls.films_life.__exit__, None, None, None)
        cls.film_headers = login(cls.film_server)

    def get(self, path):
        status, data, mime = send(self.server, "GET", path, headers=self.headers)
        self.assertEqual((status, mime), (200, "application/json"))
        return json.loads(data)

    def test_original_movie_home_hero_library_and_auth_contract_is_preserved(self):
        original_home_path = films.ROOT + "/home"
        _, body, _ = send(self.film_server, "GET", original_home_path, headers=self.film_headers)
        original = json.loads(body)
        extended = self.get(original_home_path)
        self.assertEqual(extended["hero"], original["hero"])
        self.assertEqual(extended["rows"][1:], original["rows"][1:])
        self.assertEqual(extended["rows"][0]["continuing"][:1], original["rows"][0]["continuing"])
        self.assertEqual(extended["libraries"][:1], original["libraries"])
        self.assertEqual(self.get(extended["rows"][0]["endpoint"]), extended["rows"][0])
        path = f"{films.ROOT}/catalog/items?limit=48&sort=id&libraryId={films.LIBRARY}"
        self.assertEqual(self.get(path)["items"], original["hero"]["items"])
        for stable in ("/api/resources/", "/api/client-capabilities", f"/api/users/{films.USER_ID}",
                       films.item_path("aurora"), films.item_path("night")):
            self.assertEqual(self.get(stable), json.loads(send(self.film_server, "GET", stable, headers=self.film_headers)[1]))

    def test_episode_cards_support_artwork_vs_numbers_and_cross_preview_boundary(self):
        library_page = self.get(f"{films.ROOT}/catalog/items?limit=48&sort=id&libraryId={api.SERIES_LIBRARY}")
        [series] = library_page["items"]
        self.assertEqual(series["ref"], {"libraryId": api.SERIES_LIBRARY, "itemId": api.SERIES})
        detail = self.get(api.series_path(api.SERIES))
        self.assertEqual(detail["card"], series)
        self.assertEqual(detail["card"]["episodes"]["available"], api.EPISODES)
        self.assertEqual(len(detail["credits"]), 2)
        self.assertGreater(len(detail["fields"]["plot"]["values"][0]), 100)
        [season] = self.get(api.series_path(api.SERIES) + "/seasons?limit=100")["items"]
        episode_route = api.series_path(api.SERIES) + f"/episodes?seasonId={season['seasonId']}&limit=100&orderId={season['orderId']}"
        page = self.get(episode_route)
        self.assertFalse(page["hasMore"])
        self.assertEqual(page["orderId"], api.ORDER)
        self.assertEqual([row["episodeNumber"] for row in page["items"]], list(range(1, api.EPISODES + 1)))
        self.assertGreater(api.EPISODES, 12)
        self.assertTrue(all(row["card"]["canActions"]["play"] and row["card"]["backdrop"] and row["seasonId"] == season["seasonId"]
                            for row in page["items"]))
        # App overview with credits uses one row; test geometry itself is not a native run.
        self.assertGreater(api.LAST, 4)
        self.assertLessEqual(api.LAST, 12)

    def test_late_resume_matches_episode_detail_parent_and_exact_continuation_identity(self):
        home = self.get(f"{films.ROOT}/home")
        entry = home["rows"][0]["continuing"][1]
        item = api.episode_id(api.LAST)
        detail = self.get(api.series_path(item))
        self.assertEqual(detail["item"], {"libraryId": api.SERIES_LIBRARY, "id": item, "parentId": api.SEASON, "kind": "episode"})
        self.assertEqual(entry["card"]["ref"], detail["card"]["ref"])
        self.assertEqual(entry["card"]["structureKind"], "episode")
        self.assertEqual(entry["variant"]["itemId"], item)
        self.assertFalse(entry["variant"]["weakIdentity"])
        self.assertEqual(len(entry["revision"]), 43)
        self.assertEqual(entry["positionMs"] * 100, entry["durationMs"] * 38)

    def test_separate_wrong_parent_can_be_injected_without_changing_home(self):
        path = api.series_path(api.episode_id(api.LAST))
        home = self.get(f"{films.ROOT}/home")
        with api.episodes_fixture(resume_parent_matches=False) as wrong:
            headers = login(wrong)
            status, body, _ = send(wrong, "GET", path, headers=headers)
            self.assertEqual(status, 200)
            self.assertNotEqual(json.loads(body)["item"]["parentId"], api.SEASON)
            _, body, _ = send(wrong, "GET", f"{films.ROOT}/home", headers=headers)
            self.assertEqual(json.loads(body), home)
        self.assertEqual(self.get(path)["item"]["parentId"], api.SEASON)

    def test_image_identities_and_no_unintended_playback_mutations_or_foreign_host(self):
        self.assertEqual(self.server.server_address[0], "127.0.0.1")
        series_path = api.series_path(api.SERIES)
        detail = self.get(series_path)
        for art, expected in [(detail["card"]["artwork"], (240, 360)),
                              (self.get(api.series_path(api.episode_id(api.LAST)))["card"]["backdrop"], (320, 180))]:
            status, png, mime = send(self.server, "GET", art["endpoint"], headers=self.headers)
            self.assertEqual((status, mime), (200, "image/png"))
            self.assertEqual(png[:8], b"\x89PNG\r\n\x1a\n")
            self.assertEqual(struct.unpack(">II", png[16:24]), expected)
            self.assertTrue(art["endpoint"].endswith("/artwork/" + art["assetId"]))
        self.assertEqual(send(self.server, "GET", series_path)[0], 401)
        self.assertEqual(send(self.server, "GET", series_path, headers={**self.headers, "Host": "invalid.local"})[0], 400)
        self.assertEqual(send(self.server, "POST", series_path, headers=self.headers)[0], 405)
        self.assertEqual(send(self.server, "GET", series_path + "/variants?limit=100&includeUnavailable=true", headers=self.headers)[0], 404)
        self.assertEqual(send(self.server, "GET", series_path + f"/episodes?seasonId={api.SEASON}&limit=100&orderId=wrong",
                              headers=self.headers)[0], 404)


if __name__ == "__main__":
    unittest.main()
