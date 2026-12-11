"""RetroRadio playlist editor for Windows.

A small local web application:
- reads the analyzer's progress databases into a cached catalogue;
- searches tracks by title, game and platform;
- previews tracks through a 100 MB LRU disk cache;
- edits one or more playlists and exports playlists.json for GitHub.
"""
import argparse
import contextlib
import json
import os
import pathlib
import re
import shutil
import sqlite3
import sys
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
import webbrowser
from html import unescape
from http import HTTPStatus
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

from lxml import html as lxml_html

APP_NAME = "RetroRadioPlaylistEditor"
DEFAULT_CACHE_MB = 100
MAX_JSON = 8 * 1024 * 1024
MAX_TRACK_BYTES = 40 * 1024 * 1024
USER_AGENT = "RetroRadio/0.1 (playlist editor)"
HOST = "https://www.vizzed.com"
URL_SAFE = "/:?#[]@!$&'()*+,;=%~"


def encode_url(url):
    """Percent-encode non-ASCII characters so the Android client can open the URL."""
    if not url:
        return url
    return urllib.parse.quote(url, safe=URL_SAFE)


def resource_path(*parts):
    base = pathlib.Path(getattr(sys, "_MEIPASS", pathlib.Path(__file__).resolve().parent))
    return base.joinpath(*parts)


def slug(value, fallback):
    text = "".join(ch.lower() if ch.isalnum() else "-" for ch in value).strip("-")
    while "--" in text:
        text = text.replace("--", "-")
    return text or fallback


class Data:
    def __init__(self, directory, cache_mb):
        self.directory = pathlib.Path(directory)
        self.directory.mkdir(parents=True, exist_ok=True)
        self.config_path = self.directory / "config.json"
        self.catalog_path = self.directory / "catalog.sqlite"
        self.playlists_path = self.directory / "playlists.json"
        self.cache_dir = self.directory / "audio-cache"
        self.cache_dir.mkdir(exist_ok=True)
        self.lock = threading.RLock()
        self.catalog = Catalog(self.catalog_path)
        self.cache = AudioCache(self.catalog, self.cache_dir, cache_mb)
        self.config = self.load_config()

    def load_config(self):
        try:
            data = json.loads(self.config_path.read_text(encoding="utf-8"))
            if not isinstance(data, dict):
                data = {}
        except (OSError, json.JSONDecodeError):
            data = {}
        data.setdefault("results", "")
        data.setdefault("cache_mb", DEFAULT_CACHE_MB)
        return data

    def save_config(self):
        self.config_path.write_text(json.dumps(self.config, ensure_ascii=False, indent=2) + "\n",
                                    encoding="utf-8")

    def playlists(self):
        try:
            data = json.loads(self.playlists_path.read_text(encoding="utf-8"))
            if isinstance(data, dict) and isinstance(data.get("playlists"), list):
                return data
        except (OSError, json.JSONDecodeError):
            pass
        return {"version": 1, "playlists": []}

    def save_playlists(self, data):
        for playlist in data.get("playlists", []):
            if not isinstance(playlist, dict):
                continue
            playlist["cover"] = encode_url(playlist.get("cover", ""))
            for track in playlist.get("tracks", []):
                if isinstance(track, dict):
                    track["audio"] = encode_url(track.get("audio", ""))
                    track["artwork"] = encode_url(track.get("artwork", ""))
        self.playlists_path.write_text(json.dumps(data, ensure_ascii=False, indent=2) + "\n",
                                       encoding="utf-8")
        return data


class Catalog:
    def __init__(self, path):
        self.path = pathlib.Path(path)
        self.lock = threading.RLock()
        self.ready = False

    def build(self, results):
        results = pathlib.Path(results)
        if not results.is_dir():
            raise ValueError("Папка Results не найдена")
        sources = sorted(results.rglob("progress.sqlite"))
        if not sources:
            raise ValueError("В папке не найдены progress.sqlite. Укажите папку Results анализатора.")
        tracks = {}
        for source in sources:
            try:
                uri = source.resolve().as_uri() + "?mode=ro"
                with contextlib.closing(sqlite3.connect(uri, uri=True, timeout=15)) as db:
                    rows = db.execute("select id,url,title,seconds from catalogue").fetchall()
            except sqlite3.Error as error:
                print(f"skip {source}: {error}", file=sys.stderr)
                continue
            for track_id, url, title, seconds in rows:
                parsed = urllib.parse.urlsplit(url or "")
                parts = parsed.path.split("/")
                if (parsed.scheme != "https" or parsed.hostname not in ("www.vizzed.com", "vizzed.com")
                        or len(parts) < 6 or parts[1] != "videogames" or parts[3] != "music"):
                    continue
                platform = parts[2]
                game = urllib.parse.unquote(parts[4])
                if not game:
                    continue
                tracks[str(track_id)] = (
                    str(track_id), title or "", game, platform, max(0, int(seconds or 0)), url,
                    f"https://www.vizzed.com/videogames/{platform}/screenshot/"
                    f"{urllib.parse.quote(game, safe='')}-1.png")
        if not tracks:
            raise ValueError("В каталогах не найдено ни одного трека Vizzed")

        old_ratings = {}
        preserved = []
        built_platforms = {row[3] for row in tracks.values()}
        if self.path.is_file():
            try:
                with contextlib.closing(sqlite3.connect(self.path)) as db:
                    old_ratings = dict(db.execute("select track_id,rating from ratings"))
                    preserved = [row for row in db.execute(
                        "select id,title,game,platform,seconds,audio,artwork from tracks")
                        if row[3] not in built_platforms]
            except sqlite3.Error:
                pass
            # Keep platforms that are absent from Results (for example fetched
            # from Vizzed or built by an older analyzer run) instead of losing them.
            for row in preserved:
                tracks.setdefault(row[0], row)

        temporary = self.path.with_suffix(".tmp")
        if temporary.exists():
            temporary.unlink()
        with contextlib.closing(sqlite3.connect(temporary)) as db:
            db.execute("""create table tracks(
                id text primary key, title text not null, game text not null, platform text not null,
                seconds integer not null, audio text not null, artwork text not null)""")
            db.executemany("insert into tracks values (?,?,?,?,?,?,?)", tracks.values())
            db.execute("create index tracks_platform on tracks(platform)")
            db.execute("create index tracks_game on tracks(game)")
            db.execute("create index tracks_title on tracks(title)")
            db.execute("create table ratings(track_id text primary key, rating real not null, updated text not null)")
            db.executemany("insert into ratings values (?,?,?)",
                           [(track_id, rating, time.strftime("%Y-%m-%d %H:%M:%S"))
                            for track_id, rating in old_ratings.items() if track_id in tracks])
            db.execute("create table meta(key text primary key, value text not null)")
            db.executemany("insert into meta values (?,?)", [
                ("built_at", time.strftime("%Y-%m-%d %H:%M:%S")),
                ("results", str(results.resolve())),
                ("tracks", str(len(tracks))),
            ])
            db.commit()
        with self.lock:
            if self.path.exists():
                self.path.unlink()
            temporary.replace(self.path)
            self.ready = False
        return self.stats()

    def available(self):
        return self.path.is_file()

    def _ensure_schema(self):
        if self.ready or not self.available():
            return
        with self.lock, contextlib.closing(sqlite3.connect(self.path)) as db:
            db.execute("create table if not exists ratings(track_id text primary key, rating real not null, updated text not null)")
            db.commit()
        self.ready = True

    def stats(self):
        if not self.available():
            return {"tracks": 0, "games": 0, "platforms": 0, "builtAt": "", "results": ""}
        with self.lock, contextlib.closing(sqlite3.connect(self.path)) as db:
            tracks = db.execute("select count(*) from tracks").fetchone()[0]
            games = db.execute("select count(distinct game) from tracks").fetchone()[0]
            platforms = db.execute("select count(distinct platform) from tracks").fetchone()[0]
            meta = dict(db.execute("select key,value from meta").fetchall())
        return {"tracks": tracks, "games": games, "platforms": platforms,
                "builtAt": meta.get("built_at", ""), "results": meta.get("results", "")}

    def platforms(self):
        if not self.available():
            return []
        with self.lock, contextlib.closing(sqlite3.connect(self.path)) as db:
            return [{"id": row[0], "tracks": row[1]} for row in
                    db.execute("select platform,count(*) from tracks group by platform order by platform")]

    FETCH_DELAY = 0.15
    FETCH_MAX_PAGES = 1000

    def fetch_platform(self, platform):
        """Download the Vizzed song list for one platform that Results does not cover yet."""
        if not re.fullmatch(r"[a-z0-9]{2,10}", platform):
            raise ValueError("Неверный код платформы")
        if not self.available():
            raise ValueError("Сначала соберите каталог из папки Results")
        tracks = self._fetch_platform(platform)
        if not tracks:
            raise ValueError("Vizzed не отдал треки, совместимые с приложением")
        with self.lock, contextlib.closing(sqlite3.connect(self.path)) as db:
            db.executemany("insert or replace into tracks values (?,?,?,?,?,?,?)", tracks.values())
            db.commit()
        return {"platform": platform, "tracks": len(tracks)}

    def _fetch_platform(self, platform):
        tracks = {}
        page, pages = 1, 1
        while page <= pages and page <= self.FETCH_MAX_PAGES:
            query = {"system": platform, "minduration": 31, "order": "duration", "p": page}
            url = HOST + "/videogamemusic/song.php?" + urllib.parse.urlencode(query)
            source = ""
            for attempt in range(3):
                try:
                    request = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
                    with urllib.request.urlopen(request, timeout=30) as response:
                        source = response.read().decode("utf-8", errors="replace")
                    break
                except OSError as error:
                    if attempt == 2:
                        raise ValueError(f"Vizzed: {error}") from error
                    time.sleep(2 ** attempt)
            document = lxml_html.fromstring(source)
            if page == 1:
                if re.search(r"\bNo Songs Found\b", source, re.I):
                    return {}
                match = re.search(r"Page\s+(\d+)/(\d+)", document.text_content())
                pages = int(match[2]) if match else 1
            durations = {}
            for row in document.xpath(
                    '//*[contains(concat(" ",normalize-space(@class)," ")," song-row ")]'):
                links = row.xpath('.//*[contains(@class,"song-col2")]/a/@href')
                cells = row.xpath('.//*[contains(@class,"song-col6")]')
                if not links or not cells:
                    continue
                match = re.search(r"[?&]id=(\d+)", links[0])
                parts = cells[0].text_content().strip().split(":")
                if match and all(part.isdecimal() for part in parts):
                    durations[int(match[1])] = sum(
                        int(part) * 60 ** i for i, part in enumerate(parts[::-1]))
            for item in document.xpath('//*[@data-mp3 and @data-share]'):
                match = re.search(r"[?&]id=(\d+)", item.get("data-share", ""))
                audio = encode_url(urllib.parse.urljoin(HOST, item.get("data-mp3", "")))
                parsed = urllib.parse.urlsplit(audio)
                if (not match or parsed.hostname not in ("www.vizzed.com", "vizzed.com")
                        or parsed.scheme != "https"
                        or not parsed.path.startswith(f"/videogames/{platform}/")
                        or not parsed.path.lower().endswith(".mp3")):
                    continue
                parts = parsed.path.split("/")
                if len(parts) < 6:
                    continue
                seconds = durations.get(int(match[1]), 0)
                if seconds < 31:
                    continue
                game = urllib.parse.unquote(parts[4])
                if not game:
                    continue
                track_id = match[1]
                title = re.sub(r"</?vt>", "", item.get("data-title", "")).strip()
                tracks[track_id] = (
                    track_id, unescape(title), game, platform, seconds, audio,
                    f"https://www.vizzed.com/videogames/{platform}/screenshot/"
                    f"{urllib.parse.quote(game, safe='')}-1.png")
            page += 1
            if page <= pages:
                time.sleep(self.FETCH_DELAY)
        return tracks

    def search(self, query, platform, game, offset, limit, sort="alpha"):
        if not self.available():
            return {"tracks": [], "total": 0}
        self._ensure_schema()
        where, args = [], []
        terms = [term for term in query.lower().split() if term]
        for term in terms:
            where.append("(lower(t.title) like ? or lower(t.game) like ?)")
            args.extend([f"%{term}%", f"%{term}%"])
        if platform:
            where.append("t.platform=?")
            args.append(platform)
        if game:
            where.append("t.game=?")
            args.append(game)
        clause = " where " + " and ".join(where) if where else ""
        order = ("coalesce(r.rating,-1) desc, t.title collate nocase"
                 if sort == "popular" else "t.title collate nocase")
        with self.lock, contextlib.closing(sqlite3.connect(self.path)) as db:
            total = db.execute("select count(*) from tracks t" + clause, args).fetchone()[0]
            rows = db.execute("select t.id,t.title,t.game,t.platform,t.seconds,t.audio,t.artwork,"
                              "coalesce(r.rating,-1) from tracks t left join ratings r "
                              "on r.track_id=t.id" + clause + " order by " + order + " limit ? offset ?",
                              (*args, limit, offset)).fetchall()
        keys = ("id", "title", "game", "platform", "seconds", "audio", "artwork", "rating")
        tracks = []
        for row in rows:
            item = dict(zip(keys, row))
            item["rating"] = item["rating"] if item["rating"] >= 0 else ""
            tracks.append(item)
        return {"tracks": tracks, "total": total}

    def ensure_ratings(self, game, platform):
        self._ensure_schema()
        with self.lock, contextlib.closing(sqlite3.connect(self.path)) as db:
            missing = db.execute(
                "select count(*) from tracks t left join ratings r on r.track_id=t.id "
                "where t.game=? and t.platform=? and r.track_id is null",
                (game, platform)).fetchone()[0]
            if missing == 0:
                return False
            ids = {row[0] for row in db.execute(
                "select id from tracks where game=? and platform=?", (game, platform))}
        found, complete = self._fetch_ratings(game, platform)
        now = time.strftime("%Y-%m-%d %H:%M:%S")
        rows = [(track_id, rating, now) for track_id, rating in found.items() if track_id in ids]
        if complete:
            for track_id in ids:
                if track_id not in found:
                    rows.append((track_id, 0.0, now))
        if not rows:
            return False
        with self.lock, contextlib.closing(sqlite3.connect(self.path)) as db:
            db.executemany("insert or replace into ratings values (?,?,?)", rows)
            db.commit()
        return True

    def _fetch_ratings(self, game, platform):
        params = {"system": platform, "games": game}
        found = {}
        page, pages = 1, 1
        while page <= pages and page <= 100:
            query = dict(params)
            if page > 1:
                query["p"] = page
            url = HOST + "/videogamemusic/song.php?" + urllib.parse.urlencode(query)
            request = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
            try:
                with urllib.request.urlopen(request, timeout=25) as response:
                    source = response.read().decode("utf-8", errors="replace")
            except OSError as error:
                raise RuntimeError(f"Vizzed: {error}") from error
            document = lxml_html.fromstring(source)
            if page == 1:
                match = re.search(r"Page\s+(\d+)/(\d+)", document.text_content())
                pages = int(match.group(2)) if match else 1
            rows = document.xpath('//*[contains(concat(" ",normalize-space(@class)," ")," song-row ")]')
            if not rows:
                break
            for row in rows:
                links = row.xpath('.//*[contains(@class,"song-col2")]/a/@href')
                ratings = row.xpath('.//*[contains(@class,"song-col7")]/text()')
                if not links or not ratings:
                    continue
                match = re.search(r"[?&]id=(\d+)", links[0])
                if not match:
                    continue
                try:
                    rating = float(str(ratings[0]).strip().replace(",", "."))
                except ValueError:
                    continue
                if 0 <= rating <= 5:
                    found[match.group(1)] = rating
            page += 1
        return found, page > pages

    def games(self, query, platform, offset, limit):
        if not self.available():
            return {"games": [], "total": 0}
        where, args = [], []
        for term in [term for term in query.lower().split() if term]:
            where.append("lower(game) like ?")
            args.append(f"%{term}%")
        if platform:
            where.append("platform=?")
            args.append(platform)
        clause = " where " + " and ".join(where) if where else ""
        grouped = " group by platform, game"
        with self.lock, contextlib.closing(sqlite3.connect(self.path)) as db:
            total = db.execute("select count(*) from (select 1 from tracks" + clause
                               + grouped + ")", args).fetchone()[0]
            rows = db.execute("select platform,game,count(*) from tracks" + clause + grouped
                              + " order by game collate nocase, platform limit ? offset ?",
                              (*args, limit, offset)).fetchall()
        return {"games": [{"platform": row[0], "game": row[1], "tracks": row[2]}
                          for row in rows], "total": total}

    def track(self, track_id):
        if not self.available():
            return None
        with self.lock, contextlib.closing(sqlite3.connect(self.path)) as db:
            row = db.execute("select id,title,game,platform,seconds,audio,artwork from tracks where id=?",
                             (str(track_id),)).fetchone()
        if not row:
            return None
        keys = ("id", "title", "game", "platform", "seconds", "audio", "artwork")
        return dict(zip(keys, row))


class AudioCache:
    def __init__(self, catalog, directory, limit_mb):
        self.catalog = catalog
        self.directory = pathlib.Path(directory)
        self.directory.mkdir(exist_ok=True)
        self.limit = max(10, int(limit_mb)) * 1024 * 1024
        self.lock = threading.Lock()

    def ensure(self, track_id):
        track_id = str(track_id)
        if not track_id.isdigit():
            raise ValueError("Bad track id")
        target = self.directory / f"{track_id}.mp3"
        with self.lock:
            if target.is_file() and target.stat().st_size > 0:
                os.utime(target, None)
                return target
            track = self.catalog.track(track_id)
            if not track:
                raise ValueError("Track not found")
            temporary = target.with_suffix(".part")
            request = urllib.request.Request(encode_url(track["audio"]),
                                             headers={"User-Agent": USER_AGENT})
            with urllib.request.urlopen(request, timeout=40) as response, temporary.open("wb") as out:
                total = 0
                while True:
                    chunk = response.read(65536)
                    if not chunk:
                        break
                    total += len(chunk)
                    if total > MAX_TRACK_BYTES:
                        raise ValueError("Track is too large")
                    out.write(chunk)
            if temporary.stat().st_size == 0:
                raise ValueError("Empty audio file")
            temporary.replace(target)
            os.utime(target, None)
            self.evict(target)
            return target

    def evict(self, keep):
        files = [path for path in self.directory.glob("*.mp3") if path.is_file()]
        total = sum(path.stat().st_size for path in files)
        for path in sorted(files, key=lambda item: item.stat().st_mtime):
            if total <= self.limit:
                break
            if path == keep:
                continue
            size = path.stat().st_size
            try:
                path.unlink()
                total -= size
            except OSError:
                pass


class Handler(BaseHTTPRequestHandler):
    server_version = "RetroRadioPlaylist/1.0"

    @property
    def data(self):
        return self.server.data

    def log_message(self, fmt, *args):
        print(f"{self.address_string()} {fmt % args}", flush=True)

    def send_json(self, value, status=HTTPStatus.OK):
        raw = json.dumps(value, ensure_ascii=False).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(raw)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(raw)

    def send_error_json(self, message, status=HTTPStatus.BAD_REQUEST):
        self.send_json({"error": message}, status)

    def read_json(self):
        length = int(self.headers.get("Content-Length", "0"))
        if length <= 0 or length > MAX_JSON:
            raise ValueError("Bad request size")
        return json.loads(self.rfile.read(length).decode("utf-8"))

    def do_GET(self):
        parsed = urllib.parse.urlsplit(self.path)
        path = parsed.path
        query = urllib.parse.parse_qs(parsed.query)
        try:
            if path == "/":
                self.serve_file("index.html", "text/html; charset=utf-8")
            elif path in ("/app.js", "/style.css"):
                self.serve_file(path[1:], "text/javascript; charset=utf-8"
                                if path.endswith(".js") else "text/css; charset=utf-8")
            elif path == "/api/state":
                self.send_json({
                    "catalog": self.data.catalog.stats(),
                    "platforms": self.data.catalog.platforms(),
                    "results": self.data.config.get("results", ""),
                    "cacheMb": self.data.config.get("cache_mb", DEFAULT_CACHE_MB),
                    "cacheBytes": sum(p.stat().st_size for p in self.data.cache.directory.glob("*.mp3")),
                })
            elif path == "/api/tracks":
                game = query.get("game", [""])[0]
                platform = query.get("platform", [""])[0]
                sort = query.get("sort", ["alpha"])[0]
                warning = ""
                if game and sort == "popular":
                    try:
                        self.data.catalog.ensure_ratings(game, platform)
                    except RuntimeError as error:
                        warning = str(error)
                result = self.data.catalog.search(
                    query.get("q", [""])[0], platform, game,
                    max(0, int(query.get("offset", ["0"])[0])),
                    min(250, max(1, int(query.get("limit", ["100"])[0]))), sort)
                if warning:
                    result["warning"] = warning
                self.send_json(result)
            elif path == "/api/games":
                self.send_json(self.data.catalog.games(
                    query.get("q", [""])[0], query.get("platform", [""])[0],
                    max(0, int(query.get("offset", ["0"])[0])),
                    min(500, max(1, int(query.get("limit", ["100"])[0])))))
            elif path == "/api/playlists":
                self.send_json(self.data.playlists())
            elif path == "/api/playlists/download":
                raw = json.dumps(self.data.playlists(), ensure_ascii=False, indent=2).encode("utf-8")
                self.send_response(HTTPStatus.OK)
                self.send_header("Content-Type", "application/json; charset=utf-8")
                self.send_header("Content-Disposition", 'attachment; filename="playlists.json"')
                self.send_header("Content-Length", str(len(raw)))
                self.end_headers()
                self.wfile.write(raw)
            elif path == "/media":
                self.serve_media(query.get("id", [""])[0])
            elif path == "/favicon.ico":
                self.send_response(HTTPStatus.NO_CONTENT)
                self.end_headers()
            else:
                self.send_error_json("Not found", HTTPStatus.NOT_FOUND)
        except (ValueError, OSError, urllib.error.URLError) as error:
            self.send_error_json(str(error), HTTPStatus.BAD_REQUEST)

    def do_POST(self):
        path = urllib.parse.urlsplit(self.path).path
        try:
            payload = self.read_json()
            if path == "/api/catalog/rebuild":
                results = str(payload.get("results", "")).strip()
                if not results:
                    raise ValueError("Укажите папку Results")
                stats = self.data.catalog.build(results)
                self.data.config["results"] = results
                self.data.save_config()
                self.send_json({"catalog": stats, "platforms": self.data.catalog.platforms()})
            elif path == "/api/platform/fetch":
                platform = str(payload.get("platform", "")).strip().lower()
                self.send_json(self.data.catalog.fetch_platform(platform))
            elif path == "/api/playlists":
                data = payload
                if not isinstance(data.get("playlists"), list):
                    raise ValueError("Нет массива playlists")
                self.data.save_playlists(data)
                self.send_json(data)
            elif path == "/api/config":
                if "cache_mb" in payload:
                    self.data.config["cache_mb"] = max(10, min(2000, int(payload["cache_mb"])))
                    self.data.cache.limit = self.data.config["cache_mb"] * 1024 * 1024
                self.data.save_config()
                self.send_json({"cacheMb": self.data.config["cache_mb"]})
            else:
                self.send_error_json("Not found", HTTPStatus.NOT_FOUND)
        except (ValueError, OSError, RuntimeError, json.JSONDecodeError) as error:
            self.send_error_json(str(error), HTTPStatus.BAD_REQUEST)

    def serve_file(self, name, content_type):
        path = resource_path("web", name)
        if not path.is_file():
            self.send_error_json("Missing interface file", HTTPStatus.NOT_FOUND)
            return
        raw = path.read_bytes()
        self.send_response(HTTPStatus.OK)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(raw)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(raw)

    def serve_media(self, track_id):
        path = self.data.cache.ensure(track_id)
        size = path.stat().st_size
        start, end, status = 0, size - 1, HTTPStatus.OK
        header = self.headers.get("Range", "")
        if header.startswith("bytes="):
            part = header[6:].split(",", 1)[0]
            first, _, last = part.partition("-")
            try:
                if first:
                    start = int(first)
                    end = min(int(last), size - 1) if last else size - 1
                elif last:
                    start = max(0, size - int(last))
                if start > end or start >= size:
                    self.send_response(HTTPStatus.REQUESTED_RANGE_NOT_SATISFIABLE)
                    self.send_header("Content-Range", f"bytes */{size}")
                    self.end_headers()
                    return
                status = HTTPStatus.PARTIAL_CONTENT
            except ValueError:
                start, end, status = 0, size - 1, HTTPStatus.OK
        self.send_response(status)
        self.send_header("Content-Type", "audio/mpeg")
        self.send_header("Accept-Ranges", "bytes")
        self.send_header("Content-Length", str(end - start + 1))
        if status == HTTPStatus.PARTIAL_CONTENT:
            self.send_header("Content-Range", f"bytes {start}-{end}/{size}")
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        if self.command == "HEAD":
            return
        with path.open("rb") as stream:
            stream.seek(start)
            remaining = end - start + 1
            while remaining > 0:
                chunk = stream.read(min(65536, remaining))
                if not chunk:
                    break
                self.wfile.write(chunk)
                remaining -= len(chunk)

    def do_HEAD(self):
        self.do_GET()


class Server(ThreadingHTTPServer):
    daemon_threads = True
    allow_reuse_address = True

    def __init__(self, address, data):
        self.data = data
        super().__init__(address, Handler)


def find_results(start):
    bases = [pathlib.Path(start).resolve(), pathlib.Path.cwd().resolve()]
    bases.extend(pathlib.Path(start).resolve().parents[:4])
    bases.extend(pathlib.Path.cwd().resolve().parents[:4])
    seen = set()
    best, best_count = None, 0
    for base in bases:
        candidates = [
            base / "Results",
            base / "track-analyzer" / "Results",
            base / "tools" / "track-analyzer" / "Results",
        ]
        candidates.extend(base.glob("build/track-analyzer-*/RetroRadio-Analyzer/Results"))
        for candidate in candidates:
            try:
                key = candidate.resolve()
            except OSError:
                continue
            if key in seen:
                continue
            seen.add(key)
            if not candidate.is_dir():
                continue
            count = sum(1 for _ in candidate.rglob("progress.sqlite"))
            if count > best_count:
                best, best_count = candidate, count
    return best


def configure_console():
    if os.name == "nt":
        try:
            import ctypes
            ctypes.windll.kernel32.SetConsoleOutputCP(65001)
            ctypes.windll.kernel32.SetConsoleCP(65001)
        except Exception:
            pass
    for stream in (sys.stdout, sys.stderr):
        if stream is not None and hasattr(stream, "reconfigure"):
            try:
                stream.reconfigure(encoding="utf-8", errors="replace")
            except Exception:
                pass


def main():
    configure_console()
    parser = argparse.ArgumentParser(description="RetroRadio playlist editor")
    parser.add_argument("--port", type=int, default=0)
    parser.add_argument("--no-browser", action="store_true")
    parser.add_argument("--results", type=pathlib.Path)
    parser.add_argument("--data-dir", type=pathlib.Path)
    parser.add_argument("--cache-mb", type=int, default=DEFAULT_CACHE_MB)
    args = parser.parse_args()

    local = pathlib.Path(os.environ.get("LOCALAPPDATA", pathlib.Path.home())) / APP_NAME
    data = Data(args.data_dir or local, args.cache_mb)
    if args.results:
        data.config["results"] = str(args.results)
        data.save_config()
    if not data.catalog.available():
        configured = str(data.config.get("results", "")).strip()
        results = args.results or (pathlib.Path(configured) if configured else None)
        if not results or not results.is_dir():
            results = find_results(pathlib.Path(__file__).resolve().parent) or results
        if results and pathlib.Path(results).is_dir():
            try:
                data.catalog.build(results)
                data.config["results"] = str(results)
                data.save_config()
            except ValueError as error:
                print("Catalog build failed. Open settings in the editor and check the Results path.", flush=True)

    server = Server(("127.0.0.1", args.port), data)
    url = f"http://127.0.0.1:{server.server_address[1]}/"
    print(f"RetroRadio playlist editor: {url}", flush=True)
    print("Close this window to stop the editor.", flush=True)
    if not args.no_browser:
        threading.Timer(.6, lambda: webbrowser.open(url)).start()
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        server.server_close()


if __name__ == "__main__":
    main()

