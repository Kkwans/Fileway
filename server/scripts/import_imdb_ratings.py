#!/usr/bin/env python3
import argparse
import gzip
import json
import urllib.request
from pathlib import Path

DEFAULT_URL = "https://datasets.imdbws.com/title.ratings.tsv.gz"


def main() -> None:
    parser = argparse.ArgumentParser(description="Build the offline IMDb rating index")
    parser.add_argument("output", type=Path)
    parser.add_argument("--imdb-ids", type=Path, required=True)
    parser.add_argument("--url", default=DEFAULT_URL)
    args = parser.parse_args()

    ids = {line.strip().lower() for line in args.imdb_ids.read_text(encoding="utf-8").splitlines() if line.strip()}
    request = urllib.request.Request(args.url, headers={"User-Agent": "FilewayMetadataResearch/1.0"})
    count = 0
    with urllib.request.urlopen(request, timeout=120) as response, gzip.GzipFile(fileobj=response) as source, args.output.open("w", encoding="utf-8") as target:
        source.readline()
        for raw in source:
            parts = raw.decode("utf-8").rstrip("\n").split("\t")
            if len(parts) != 3 or parts[0].lower() not in ids:
                continue
            row = {"imdb": parts[0].lower(), "rating": float(parts[1]), "votes": int(parts[2])}
            target.write(json.dumps(row, separators=(",", ":")) + "\n")
            count += 1
    print(f"wrote {count} ratings to {args.output}")


if __name__ == "__main__":
    main()
