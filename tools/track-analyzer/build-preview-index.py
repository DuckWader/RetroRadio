"""Build the recommendation index from analyzer results and cached Vizzed Popular pages.

The index stores the analyser's 68-number sound profile for every track, quantised
to int16, plus the track metadata. The Android app computes cosine similarity at
run time, so the file grows linearly with the number of tracks instead of storing
neighbour tables for every pair of platforms.
"""
import argparse
import struct
import json
import re
import sqlite3
from html.parser import HTMLParser
from pathlib import Path
from urllib.parse import quote, unquote, urlsplit
import numpy as np


FEATURE_COUNT = 68
FEATURE_SCALE = 3000


def normalize_url(raw):
    raw = (raw or "").strip()
    match = re.match(r"^(https?)://([^/]+)(/.*)?$", raw, re.I)
    if not match:
        return raw
    scheme, hostname, path = match.groups()
    scheme = "https" if scheme.lower() == "http" else scheme.lower()
    hostname = hostname.lower()
    path = path or "/"
    path = quote(unquote(path), safe="/:@!$&'()*+,;=-._~")
    if hostname in ("www.vizzed.net", "vizzed.net"):
        hostname = "www.vizzed.com"
        if not path.startswith("/videogames/"):
            path = "/videogames" + path
    elif hostname in ("www.vizzed.com", "vizzed.com"):
        hostname = "www.vizzed.com"
        if not path.startswith("/videogames/") and re.match(r"^/[^/]+/", path):
            path = "/videogames" + path
    return f"{scheme}://{hostname}{path}"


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
            url = normalize_url(url)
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
        print(platform, len(features), "tracks,", len(pool), "popular games", flush=True)
    x = np.stack(vectors)
    # Bands and chroma are already fractions. MFCCs are signed and can have large
    # outliers, so compress them before standardisation.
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
    # Cosine similarity needs unit vectors. Euclidean neighbour lists rank almost
    # identically, because normalisation only removes the row-length term.
    x /= np.maximum(np.linalg.norm(x, axis=1, keepdims=True), 1e-6)
    # A game vector is the average sound of its tracks, re-normalised.
    game_vectors = np.empty((len(games), FEATURE_COUNT), dtype="<f4")
    for game, indices in enumerate(groups):
        game_vectors[game] = x[indices].mean(0)
    game_vectors /= np.maximum(np.linalg.norm(game_vectors, axis=1, keepdims=True), 1e-6)
    save_playback_index(output.with_name("beta-radio.bin"), games, game_platforms, rows, game_vectors, x)
    data = dict(games=games, gamePlatforms=game_platforms, popular=sorted(popular))
    payload = json.dumps(data, ensure_ascii=True, separators=(",", ":"))
    output.write_text("window.MegaCatalog=" + payload + ";\n", encoding="utf-8")
    output.with_suffix(".json").write_text(payload + "\n", encoding="utf-8")
    print(len(rows), "tracks,", len(games), "games,", len(popular), "popular games", flush=True)


def save_playback_index(path, games, systems, rows, game_vectors, vectors):
    with path.open("wb") as stream:
        def string(value):
            raw = value.encode("utf-8")
            stream.write(struct.pack(">I", len(raw)) + raw)
        stream.write(struct.pack(">5I", 2, len(games), len(rows), FEATURE_COUNT, FEATURE_SCALE))
        for game, system in zip(games, systems):
            string(game)
            string(system)
        for track_id, title, game, seconds, url in rows:
            string(track_id)
            string(title)
            stream.write(struct.pack(">2I", game, seconds))
            string(url)
        quantised = np.rint(np.clip(game_vectors, -1, 1) * FEATURE_SCALE).astype("<i2")
        stream.write(quantised.tobytes())
        quantised = np.rint(np.clip(vectors, -1, 1) * FEATURE_SCALE).astype("<i2")
        stream.write(quantised.tobytes())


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
