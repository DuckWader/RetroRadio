"""Build the preview index from committed analyzer results and cached Vizzed Popular pages."""
import argparse
import struct
import json
import re
import sqlite3
from html.parser import HTMLParser
from pathlib import Path
from urllib.parse import unquote, urlsplit
import numpy as np


FEATURE_COUNT = 68


class PopularSongs(HTMLParser):
    def __init__(self):
        super().__init__()
        self.ids = []
        self.games = set()

    def handle_starttag(self, tag, attrs):
        attrs = dict(attrs)
        share = attrs.get("data-share", "")
        match = re.search(r"[?&]id=(\d+)", share)
        if match:
            self.ids.append(int(match[1]))
            parts = urlsplit(attrs.get("data-mp3", "")).path.split("/")
            if len(parts) > 4 and parts[1] == "videogames" and parts[3] == "music":
                self.games.add((parts[2], unquote(parts[4])))


def database(path):
    return sqlite3.connect(path.resolve().as_uri() + "?mode=ro", uri=True)


def read_system(results, platform):
    directory = results if platform == "gen" else results / platform
    stem = "Genesis" if platform == "gen" else platform
    with database(directory / (stem + "-over-30s.sqlite")) as db:
        features = db.execute("select track_id, vector from features order by track_id").fetchall()
    for _, vector in features:
        if len(vector) != FEATURE_COUNT * 4:
            raise ValueError(
                f"{directory.name}: old {len(vector) // 4}-number feature format instead of {FEATURE_COUNT}. "
                "Run analyzer.py again to rebuild the features.")
    with database(directory / "progress.sqlite") as db:
        catalogue = {i: (url, title, duration) for i, url, title, duration in db.execute("select * from catalogue")}
    return features, catalogue


def build(results, platforms, output):
    rows, games, game_platforms, groups, vectors = [], [], [], [], []
    game_indices, track_ids = {}, set()
    popular = set()
    for platform, pages in platforms.items():
        features, catalogue = read_system(results, platform)
        if not features:
            continue
        game_by_id = {}
        for i, vector in features:
            url, title, duration = catalogue[i]
            path = urlsplit(url)
            if i in track_ids or path.scheme != "https" or path.hostname != "www.vizzed.com" or not path.path.startswith(f"/videogames/{platform}/music/"):
                raise ValueError(f"Unexpected track ID or URL: {platform} {i}")
            track_ids.add(i)
            name = unquote(path.path.split("/")[4])
            key = (platform, name)
            if key not in game_indices:
                game_indices[key] = len(games)
                games.append(name)
                game_platforms.append(platform)
                groups.append([])
            game = game_indices[key]
            groups[game].append(len(rows))
            game_by_id[i] = game
            rows.append([str(i), title, game, duration, url.split("/music/", 1)[1]])
            vectors.append(np.frombuffer(vector, dtype="<f4"))
        pool = set()
        for page in pages:
            parser = PopularSongs()
            parser.feed(page.read_text(encoding="utf-8", errors="replace"))
            pool.update(game_by_id[i] for i in parser.ids if i in game_by_id)
            pool.update(game_indices[key] for key in parser.games if key[0] == platform and key in game_indices)
        if len(pool) < 10:
            # Small or partially downloaded catalogs may have few chart matches.
            # Fill remaining onboarding slots with games that already have playable tracks.
            ranked = sorted(set(game_by_id.values()) - pool, key=lambda g: (-len(groups[g]), games[g]))
            pool.update(ranked[:10-len(pool)])
        popular.update(pool)
        print(platform, len(features), "tracks,", len(pool), "popular games")
    x = np.stack(vectors)
    # Bands and chroma are already fractions. MFCCs are signed and can have large
    # outliers, so compress them before global standardisation.
    x[:, :28] = np.sqrt(np.clip(x[:, :28], 0, None))
    x[:, 28:54] = np.tanh(x[:, 28:54] / 2.0)
    x[:, 54:60] = np.log1p(np.maximum(x[:, 54:60], 0))
    bpm = x[:, 62].copy()
    x[:, 60] = np.log1p(100 * np.maximum(x[:, 60], 0))
    x[:, 61] = np.log1p(np.maximum(x[:, 61], 0))
    x[:, 62] = np.where(bpm > 0, np.log2(np.maximum(bpm, 1)), 0)
    x[:, 63] = np.log1p(100 * np.maximum(x[:, 63], 0))
    x[:, 64] = np.log1p(100 * np.maximum(x[:, 64], 0))
    x[:, 65] = np.log1p(np.maximum(x[:, 65], 0))
    x[:, 66] = np.log1p(np.maximum(x[:, 66], 0))
    x[:, 67] = np.clip(x[:, 67], 0, 1)
    x = np.nan_to_num(x, nan=0.0, posinf=0.0, neginf=0.0)
    x = (x - x.mean(0)) / np.maximum(x.std(0), 1e-4)
    x = np.clip(x, -6, 6)
    weights = np.concatenate([
        np.full(16, .25 / 16),
        np.full(12, .10 / 12),
        np.full(13, .30 / 13),
        np.full(13, .15 / 13),
        np.full(6, .10 / 6),
        np.asarray([.02, .02, .03, .01, .01, .01, .01, .01]),
    ])
    assert len(weights) == FEATURE_COUNT
    x *= np.sqrt(weights)
    assert np.isfinite(x).all()
    norm = (x*x).sum(1)
    track_platforms = np.array([game_platforms[row[2]] for row in rows])
    pools = [np.flatnonzero(track_platforms == platform) for platform in dict.fromkeys(game_platforms)]
    def closest(distance, per_platform):
        # Keep acoustic matches even when a different console dominates the global top.
        matches = []
        for pool in pools:
            count = min(per_platform, len(pool))
            subset = distance[:, pool]
            indices = np.argpartition(subset, count-1, axis=1)[:, :count]
            matches.append(pool[indices])
        candidates = np.concatenate(matches, axis=1)
        scores = np.take_along_axis(distance, candidates, axis=1)
        return np.take_along_axis(candidates, scores.argsort(axis=1), axis=1)
    # Keep the Android lookup tables within the original three-console budget.
    track_limit = min(128, max(1,384 // len(pools)))
    game_limit = min(256, max(1,768 // len(pools)))
    width = sum(min(track_limit,len(pool)) for pool in pools)
    neighbors = np.empty((len(x), width), dtype="<u2" if len(x)<=65536 else "<u4")
    game_matches = []
    def distances(indices):
        return norm[indices,None] + norm[None,:] - 2 * (x[indices] @ x.T)
    for start in range(0, len(x), 96):
        part = slice(start, min(len(x), start+96))
        dist = distances(part)
        neighbors[part] = closest(dist, track_limit)
    for indices in groups:
        distance = distances(indices)
        count = min(3,len(indices))
        score = np.partition(distance,count-1,axis=0)[:count].mean(0)
        game_matches.append(closest(score[None,:], game_limit)[0].tolist())
    save_playback_index(output.with_name("beta-radio.bin"), games, game_platforms, rows, game_matches, neighbors)
    data = dict(games=games, gamePlatforms=game_platforms, popular=sorted(popular))
    payload = json.dumps(data, ensure_ascii=True, separators=(",", ":"))
    output.write_text("window.MegaCatalog=" + payload + ";\n", encoding="utf-8")
    output.with_suffix(".json").write_text(payload + "\n", encoding="utf-8")
    print(len(rows), "tracks,", len(games), "games,",len(popular),"popular games")


def save_playback_index(path, games, systems, rows, game_matches, neighbors):
    with path.open("wb") as stream:
        def string(value):
            raw = value.encode("utf-8")
            stream.write(struct.pack(">I", len(raw)) + raw)
        stream.write(struct.pack(">6I", 1, len(games), len(rows), len(game_matches[0]), neighbors.shape[1], neighbors.itemsize))
        for game, system in zip(games, systems):
            string(game)
            string(system)
        for track_id, title, game, seconds, url in rows:
            string(track_id)
            string(title)
            stream.write(struct.pack(">2I", game, seconds))
            string(url)
        stream.write(np.asarray(game_matches, dtype=neighbors.dtype).tobytes())
        stream.write(neighbors.tobytes())


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("results", type=Path)
    parser.add_argument("output", type=Path)
    parser.add_argument("pages", nargs="*", type=Path)
    parser.add_argument("--add", action="append", nargs="+", default=[], metavar="SYSTEM_OR_PAGE")
    parser.add_argument("--discover", type=Path, metavar="PAGES_DIR",
                        help="include analyzer result directories with features, using SYSTEM-popular-*.html")
    args = parser.parse_args()
    systems = {"gen": args.pages}
    for system, *pages in args.add:
        if not system.isalnum() or not pages or system in systems:
            parser.error("--add requires a distinct system and its Popular pages")
        systems[system] = list(map(Path, pages))
    if args.discover:
        for folder in sorted(args.results.iterdir()):
            code = folder.name
            if code not in systems and (folder / (code+"-over-30s.sqlite")).is_file() and (folder/"progress.sqlite").is_file():
                systems[code] = sorted(args.discover.glob(code+"-popular-*.html"))
    build(args.results,systems,args.output)
