"""Build playlists.json from a small source file and analyzer progress databases.

Source format:
{
  "version": 1,
  "playlists": [
    {"id": "mega-best", "title": "...", "description": "...", "tracks": [123, 456]}
  ]
}

Track IDs can be taken from Results/Genesis-over-30s.csv.
"""
import argparse
import json
import pathlib
import sqlite3
import sys
from urllib.parse import quote, unquote, urlsplit


def load_catalogue(results):
    tracks = {}
    for progress in sorted(results.rglob("progress.sqlite")):
        try:
            with sqlite3.connect(progress) as db:
                for track_id, url, title, seconds in db.execute(
                        "select id, url, title, seconds from catalogue"):
                    tracks[int(track_id)] = (url, title, int(seconds))
        except sqlite3.Error as error:
            print(f"Пропускаю {progress}: {error}", file=sys.stderr)
    return tracks


def track_record(track_id, catalogue):
    url, title, seconds = catalogue[track_id]
    parsed = urlsplit(url)
    parts = parsed.path.split("/")
    if parsed.scheme != "https" or parsed.hostname not in ("www.vizzed.com", "vizzed.com"):
        raise ValueError("not a Vizzed URL")
    if len(parts) < 6 or parts[1] != "videogames" or parts[3] != "music":
        raise ValueError("unexpected track path")
    platform = parts[2]
    game = unquote(parts[4])
    artwork = f"https://www.vizzed.com/videogames/{platform}/screenshot/{quote(game, safe='')}-1.png"
    return {
        "id": str(track_id),
        "title": title,
        "game": game,
        "gameId": "",
        "platform": platform,
        "artist": "",
        "seconds": seconds,
        "audio": url,
        "artwork": artwork,
        "rating": "",
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source", type=pathlib.Path, required=True)
    parser.add_argument("--results", type=pathlib.Path, default=pathlib.Path("Results"))
    parser.add_argument("--output", type=pathlib.Path, default=pathlib.Path("playlists.json"))
    parser.add_argument("--version", type=int)
    args = parser.parse_args()

    data = json.loads(args.source.read_text(encoding="utf-8"))
    source_playlists = data.get("playlists") or []
    if not isinstance(source_playlists, list):
        parser.error("в source должен быть массив playlists")
    catalogue = load_catalogue(args.results)
    if not catalogue:
        parser.error(f"не найдены progress.sqlite в {args.results}")

    missing = set()
    result = []
    for index, source in enumerate(source_playlists):
        if not isinstance(source, dict):
            continue
        tracks = []
        for item in source.get("tracks") or []:
            try:
                track_id = int(item)
            except (TypeError, ValueError):
                missing.add(str(item))
                continue
            if track_id not in catalogue:
                missing.add(str(track_id))
                continue
            try:
                tracks.append(track_record(track_id, catalogue))
            except ValueError as error:
                print(f"Трек {track_id}: {error}", file=sys.stderr)
                missing.add(str(track_id))
        if not tracks:
            print(f"Подборка {source.get('title', index)} пустая, пропускаю.", file=sys.stderr)
            continue
        result.append({
            "id": str(source.get("id") or f"playlist-{index}"),
            "title": str(source.get("title") or "Подборка"),
            "description": str(source.get("description") or ""),
            "cover": str(source.get("cover") or tracks[0]["artwork"]),
            "tracks": tracks,
        })

    output = {
        "version": int(args.version if args.version is not None else data.get("version", 1)),
        "playlists": result,
    }
    args.output.write_text(json.dumps(output, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(f"Готово: {len(result)} подборок, {sum(len(p['tracks']) for p in result)} треков -> {args.output}")
    if missing:
        print(f"Не найдены или пропущены ID: {', '.join(sorted(missing))}", file=sys.stderr)
    return 0


if __name__ == "__main__":
    if sys.stdout is not None and hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(errors="replace")
    sys.exit(main())
