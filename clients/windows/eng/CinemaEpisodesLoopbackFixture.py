"""Extra synthetic series for cinema detail resize/focus; loopback + read only."""
import argparse
from contextlib import contextmanager
import json
import sys
from threading import Thread

import CinemaLoopbackFixture as films


SERIES_LIBRARY = "fixture-series"
SERIES = "tide-archive"
SEASON = "tide-season-1"
ORDER = "tide-story-order"
EPISODES = 16
LAST = 11
DURATION_MS = 2_400_000
POSITION_MS = 912_000
PLOT = (
    "每次潮水退去，镇上的灯塔都会留下一张没有落款的纸。"
    "守夜人和修船师用旧档案拼起岛民失去的记忆，却发现最后一页写着自己的名字。"
    "他们沿着灯光留下的顺序重新调查，海岸、时间与目击者的故事逐渐交错。"
    "这是一段仅供合成界面验收的长简介，用来区分短窗口中的两行概览和完整简介。"
)
CREDITS = ({"name": "合成演员甲", "role": "守夜人"}, {"name": "合成演员乙", "role": "修船师"})


def series_path(item):
    return f"{films.ROOT}/libraries/{SERIES_LIBRARY}/items/{item}"


def episode_id(number):
    return f"{SERIES}-ep-{number:02d}"


def _artwork(item, role):
    asset = f"{item}-{role}"
    return {"assetId": asset, "endpoint": f"{series_path(item)}/artwork/{asset}"}


def _item(item, kind, title, can_play=False, resume=False):
    return {"ref": {"libraryId": SERIES_LIBRARY, "itemId": item}, "structureKind": kind,
            "title": title, "availability": "available", "metadataState": "ready",
            "canActions": {"play": can_play, "resume": resume}}


def _series():
    return {**_item(SERIES, "series", "潮汐档案", resume=True), "year": 2026,
            "contentCategories": ["剧情", "悬疑"], "episodes": {"available": EPISODES},
            "artwork": _artwork(SERIES, "poster")}


def _episode(number):
    item = episode_id(number)
    title = "灯塔熄灭之前的那场长雨" if number == LAST else f"潮汐线索 {number:02d}"
    # Each identity has an authorized still endpoint, while the fixture can reuse
    # a single synthetic photograph. Every tile has art so the case isn't text-first.
    return {**_item(item, "episode", title, can_play=True, resume=(number == LAST)),
            "duration": {"seconds": DURATION_MS // 1000}, "backdrop": _artwork(item, "still")}


def _episode_page():
    return {"pageState": "ready", "hasMore": False, "orderId": ORDER, "revision": "1",
            "items": [{"episodeId": episode_id(n), "seasonId": SEASON, "seasonNumber": 1,
                       "episodeNumber": n, "orderId": ORDER, "card": _episode(n),
                       "progress": POSITION_MS / DURATION_MS if n == LAST else None}
                      for n in range(1, EPISODES + 1)]}


def _seasons():
    return {"pageState": "ready", "hasMore": False, "orderId": ORDER, "revision": "1",
            "items": [{"seasonId": SEASON, "orderId": ORDER, "number": 1, "label": "第 1 季",
                       "card": _item(SEASON, "season", "潮汐档案 · 第 1 季")}]}


def _continuing(cards):
    row = films._row("continue", cards)
    card = _episode(LAST)
    item = episode_id(LAST)
    variant = {**films._variant(item), "variantId": "episode-fixture-cut",
               "durationSeconds": DURATION_MS // 1000, "displayName": "合成剧集第 11 集.mkv"}
    row["continuing"].append({"card": card, "variant": variant, "revision": "b" * 43,
                              "displayTitle": f"潮汐档案 · 第 {LAST} 集 · {card['title']}",
                              "positionMs": POSITION_MS, "durationMs": DURATION_MS})
    return row


class _EpisodesFixture(films._Fixture):
    def __init__(self, initially_online, *, resume_parent_matches=True):
        super().__init__(initially_online)
        self.resume_parent_matches = resume_parent_matches
        self.RequestHandlerClass = _EpisodesHandler
        poster = films._png(240, 360, bright=False)
        still = films._png(320, 180, bright=False)
        self.artwork[_artwork(SERIES, "poster")["endpoint"]] = poster
        for n in range(1, EPISODES + 1):
            self.artwork[_artwork(episode_id(n), "still")["endpoint"]] = still


class _EpisodesHandler(films._Handler):
    def do_GET(self):
        if self._valid() and self._authorized() and self._episodes():
            return
        # Original auth errors, image responses, film catalogue and state travel
        # through the original read-only handler, including rejection of writes.
        return super().do_GET()

    def _episodes(self):
        path = self.path
        root = films.ROOT
        if path in (f"{root}/home", f"{root}/home/rows/continue"):
            cards = [films._card(item) for item in films.MOVIES]
            continuing = _continuing(cards)
            if path.endswith("/continue"):
                self._json(continuing)
            else:
                self._json({"state": "ready", "libraries": [{"id": films.LIBRARY, "name": "合成电影库"},
                                                            {"id": SERIES_LIBRARY, "name": "合成剧集库"}],
                            "capabilities": {"localCatalog": True, "collections": True, "watchState": True},
                            "hero": films._row("hero", cards),
                            "rows": [continuing, films._row("recently-added", cards)]})
        elif path == f"{root}/catalog/items?limit=48&sort=id&libraryId={SERIES_LIBRARY}":
            self._json({"pageState": "ready", "hasMore": False, "items": [_series()]})
        elif path == series_path(SERIES):
            self._json({"pageState": "ready", "item": {"libraryId": SERIES_LIBRARY, "id": SERIES, "kind": "series"},
                        "card": _series(), "credits": list(CREDITS),
                        "fields": {"plot": {"values": [PLOT], "explicitClear": False}}})
        elif path == series_path(SERIES) + "/seasons?limit=100":
            self._json(_seasons())
        elif path == series_path(SERIES) + f"/episodes?seasonId={SEASON}&limit=100&orderId={ORDER}":
            self._json(_episode_page())
        elif path == series_path(episode_id(LAST)):
            # SeriesCheckpointAsync must verify the real parent binding. Do not
            # implement playback, variants, mutation or synthetic route wildcards.
            item = episode_id(LAST)
            self._json({"pageState": "ready", "item": {"libraryId": SERIES_LIBRARY, "id": item,
                                                      "kind": "episode",
                                                      "parentId": SEASON if self.server.resume_parent_matches else "other-season"},
                        "card": _episode(LAST)})
        else:
            return False
        return True


@contextmanager
def episodes_fixture(*, initially_online=False, resume_parent_matches=True):
    """Yield one isolated service. Parent mismatch is an in-process test input only."""
    with _EpisodesFixture(initially_online, resume_parent_matches=resume_parent_matches) as server:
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
    with episodes_fixture(initially_online=args.metadata_online) as fixture:
        print(json.dumps({"address": fixture.address, "username": fixture.username, "password": fixture.password}),
              flush=True)
        for line in sys.stdin:
            command = line.strip()
            if command == "quit":
                break
            if command in ("online", "offline"):
                fixture.set_metadata_online(command == "online")
                print(json.dumps({"metadata": command}), flush=True)


if __name__ == "__main__":
    main()
