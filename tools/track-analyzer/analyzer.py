import argparse
import concurrent.futures as futures
from contextlib import closing
import csv
import html
import msvcrt
import pathlib
import random
import re
import sqlite3
import ssl
import subprocess
import sys
import threading
import time
import urllib.error
import urllib.parse
import urllib.request

import numpy as np
from lxml import html as lxml_html


base = pathlib.Path(sys.executable if getattr(sys, 'frozen', False) else __file__).resolve().parent
results = base / 'Results'
ffmpeg = base / 'ffmpeg.exe'
platforms = {
    'gen': 'Sega Genesis / Mega Drive', '32x': 'Sega 32X', '3do': '3DO', '3ds': 'Nintendo 3DS',
    'amiga': 'Amiga', 'c64': 'Commodore 64', 'dc': 'Dreamcast', 'ds': 'Nintendo DS', 'fds': 'Famicom Disk System',
    'gb': 'Game Boy', 'gba': 'Game Boy Advance', 'gbc': 'Game Boy Color', 'gc': 'GameCube', 'gg': 'Game Gear',
    'mame': 'Arcade', 'movie': 'Movie', 'n64': 'Nintendo 64', 'nes': 'NES', 'ng': 'Neo Geo', 'ngcd': 'Neo Geo CD',
    'pc': 'Windows', 'pcfx': 'PC-FX', 'psx': 'PlayStation', 'ps2': 'PlayStation 2', 'ps3': 'PlayStation 3',
    'ps4': 'PlayStation 4', 'psp': 'PSP', 'psvita': 'PlayStation Vita', 'scd': 'Sega CD', 'sms': 'Sega Master System',
    'snes': 'Super Nintendo', 'ss': 'Sega Saturn', 'steam': 'Steam', 'switch': 'Nintendo Switch',
    'tg': 'TurboGrafx-16', 'tgcd': 'TurboGrafx-CD', 'wii': 'Wii', 'wiiu': 'Wii U', 'x360': 'Xbox 360',
    'xb': 'Xbox', 'xb1': 'Xbox One', 'xs': 'Xbox Series X|S',
}
duration_ranges = [(31, 89), (90, 149), (150, 239), (240, 359), (360, 599), (600, None)]
host = 'https://www.vizzed.com'
rate = 16000
window_seconds = 10
window = 1024
hop = 256
download_sizes = (1_500_000, 3_000_000, 6_000_000, 12_000_000)
feature_version = 3
primary_order = 'date'
recovery_orders = ('date', 'title', 'score', 'rating')
recovery_page_stride = 100000
frequency = np.fft.rfftfreq(window, 1 / rate)
hann = np.hanning(window)
band_edges = np.geomspace(35, rate / 2 + 1, 17)
bands = [(frequency >= a) & (frequency < b) for a, b in zip(band_edges, band_edges[1:])]
pitched = frequency >= 55
classes = np.round(69 + 12 * np.log2(frequency[pitched] / 440)).astype(int) % 12
lags = np.arange(round(60 * rate / (hop * 200)), round(60 * rate / (hop * 55)) + 1)


def mel_filterbank(n_mels=26):
    def hz_to_mel(hz):
        return 2595.0 * np.log10(1.0 + hz / 700.0)

    def mel_to_hz(mel):
        return 700.0 * (10.0 ** (mel / 2595.0) - 1.0)

    points = np.linspace(hz_to_mel(20), hz_to_mel(rate / 2), n_mels + 2)
    bins = np.clip(np.floor((window + 1) * mel_to_hz(points) / rate).astype(int), 0, window // 2)
    positions = np.arange(window // 2 + 1)
    filters = np.zeros((n_mels, window // 2 + 1), dtype=np.float32)
    for index in range(n_mels):
        left, center, right = bins[index], max(bins[index + 1], bins[index] + 1), max(bins[index + 2], bins[index + 1] + 1)
        filters[index] = np.maximum(0, np.minimum((positions - left) / (center - left),
                                                  (right - positions) / (right - center)))
    return filters


mel_filters = mel_filterbank()
dct = np.cos(np.pi / 26 * (np.arange(13)[:, None] * (np.arange(26)[None, :] + .5))) * np.sqrt(2 / 26)
contrast_edges = np.geomspace(60, rate / 2 + 1, 7)
contrast_bands = [(frequency >= a) & (frequency < b) for a, b in zip(contrast_edges, contrast_edges[1:])]
feature_names = ([f'band_{i + 1:02}' for i in range(16)] + [f'chroma_{i}' for i in range(12)]
                 + [f'mfcc_mean_{i}' for i in range(13)] + [f'mfcc_std_{i}' for i in range(13)]
                 + [f'contrast_{i + 1}' for i in range(6)]
                 + ['громкость_rms', 'центроид_гц', 'темп_bpm', 'динамика_rms', 'плоскость',
                    'rolloff_85', 'частота_атак', 'уверенность_темпа'])
feature_count = len(feature_names)
bpm_index = 62
confidence_index = 67
starts = threading.Condition()
stopping = threading.Event()
next_start = 0.0
not_before = 0.0


def get(url, byte_limit=None, byte_start=0):
    global next_start, not_before
    with starts:
        while not stopping.is_set():
            delay = max(next_start, not_before) - time.monotonic()
            if delay <= 0:
                break
            starts.wait(min(1, delay))
        if stopping.is_set():
            raise OSError('Остановлено')
        next_start = time.monotonic() + .13
    headers = {'User-Agent': 'RetroRadio audio feature test'}
    if byte_limit is not None:
        headers['Range'] = f'bytes={byte_start}-{byte_start + byte_limit - 1}'
    try:
        with urllib.request.urlopen(urllib.request.Request(url, headers=headers), timeout=45) as response:
            return response.read() if byte_limit is None else response.read(byte_limit), response.status
    except urllib.error.HTTPError as error:
        if error.code in (429, 503):
            retry = error.headers.get('Retry-After', '')
            with starts:
                not_before = max(not_before, time.monotonic() + (max(60, int(retry)) if retry.isdecimal() else 60))
                starts.notify_all()
        raise


def normalize_url(raw):
    raw = (raw or '').strip()
    if not raw:
        return ''
    if raw.startswith('//'):
        raw = 'https:' + raw
    elif not re.match(r'^[a-zA-Z][a-zA-Z0-9+.-]*://', raw):
        raw = urllib.parse.urljoin(host + '/', raw)
    match = re.match(r'^(https?)://([^/]+)(/.*)?$', raw, re.I)
    if not match:
        return raw
    scheme, hostname, path = match.groups()
    scheme = 'https' if scheme.lower() == 'http' else scheme.lower()
    hostname = hostname.lower()
    path = path or '/'
    # Vizzed's data-mp3 attributes contain raw '#', '%' and spaces in filenames.
    # Decode existing escapes, then encode everything that is not a safe path character.
    path = urllib.parse.quote(urllib.parse.unquote(path), safe="/:@!$&'()*+,;=-._~")
    if hostname in ('www.vizzed.net', 'vizzed.net'):
        hostname = 'www.vizzed.com'
        if not path.startswith('/videogames/'):
            path = '/videogames' + path
    elif hostname in ('www.vizzed.com', 'vizzed.com'):
        hostname = 'www.vizzed.com'
        if not path.startswith('/videogames/') and re.match(r'^/[^/]+/', path):
            path = '/videogames' + path
    return f'{scheme}://{hostname}{path}'


def id3_audio_offset(data):
    if len(data) < 10 or data[:3] != b'ID3':
        return 0
    if any(byte & 0x80 for byte in data[6:10]):
        return 0
    size = ((data[6] & 0x7f) << 21) | ((data[7] & 0x7f) << 14) | ((data[8] & 0x7f) << 7) | (data[9] & 0x7f)
    return 10 + size + (10 if data[5] & 0x10 else 0)


def fetch_audio(url, size, start=0):
    last = None
    for attempt in range(4):
        if stopping.is_set():
            raise OSError('Остановлено')
        try:
            return get(url, size, start)
        except urllib.error.HTTPError as error:
            if error.code in (400, 404, 410, 416) or (400 <= error.code < 500 and error.code not in (408, 429)):
                raise
            last = error
        except OSError as error:
            last = error
        if attempt == 3:
            break
        if stopping.wait(min(15.0, 1.5 * (2 ** attempt))):
            raise OSError('Остановлено')
    raise last if last is not None else OSError('Загрузка MP3 не удалась')


def catalogue_page(platform, low, high, page, order=primary_order):
    query = {'system': platform, 'minduration': low, 'order': order, 'p': page}
    if high is not None:
        query['maxduration'] = high
    for retry in range(4):
        try:
            payload, _ = get(host + '/videogamemusic/song.php?' + urllib.parse.urlencode(query))
            source = payload.decode('utf-8', errors='replace')
            counts = re.search(r'([\d,]+) Songs? Found', source)
            pager = re.search(r'Page\s+(\d+)/(\d+)', source)
            if page == 1 and (re.search(r'\bNo Songs Found\b', source, re.I) or counts and int(counts[1].replace(',', '')) == 0):
                return 0, 0, []
            if not counts or (pager and int(pager[1]) != page) or (not pager and page != 1):
                raise ValueError(f'Unexpected page {low}:{high}:{page}')
            root = lxml_html.fromstring(source)
            durations = {}
            for row in root.xpath('//*[contains(concat(" ",normalize-space(@class)," ")," song-row ")]'):
                ids = row.xpath('.//*[contains(@class,"song-col2")]/a/@href')
                cells = row.xpath('.//*[contains(@class,"song-col6")]')
                if not ids or not cells:
                    continue
                key = re.search(r'[?&]id=(\d+)', ids[0])
                duration = cells[0].text_content().strip().split(':')
                if key and all(part.isdecimal() for part in duration):
                    durations[int(key[1])] = sum(int(part) * 60**i for i, part in enumerate(duration[::-1]))
            rows = []
            for item in root.xpath('//*[@data-mp3 and @data-share]'):
                key = re.search(r'[?&]id=(\d+)', item.get('data-share', ''))
                raw = item.get('data-mp3', '').strip()
                url = normalize_url(raw if re.match(r'^https?://', raw, re.I) else urllib.parse.urljoin(host + '/', raw))
                parsed = urllib.parse.urlsplit(url)
                if (not key or parsed.hostname not in ('www.vizzed.com', 'vizzed.com') or parsed.scheme != 'https'
                        or not parsed.path.startswith(f'/videogames/{platform}/') or not parsed.path.lower().endswith('.mp3')):
                    continue
                track_id = int(key[1])
                duration = durations.get(track_id, 0)
                if duration <= 0:
                    duration = high if high is not None else low
                if duration < low or (high is not None and duration > high):
                    continue
                title = re.sub(r'</?vt>', '', item.get('data-title', '')).strip()
                rows.append((track_id, url, html.unescape(title), duration))
            total = int(counts[1].replace(',', ''))
            return total, int(pager[2]) if pager else (total + 49) // 50, rows
        except (OSError, ValueError):
            if retry == 3 or stopping.wait(2 ** (retry + 1)):
                raise


def window_descriptors(samples):
    if len(samples) < window:
        samples = np.pad(samples, (0, window - len(samples)))
    frames = np.lib.stride_tricks.sliding_window_view(samples, window)[::hop]
    if len(frames) == 0:
        frames = samples[:window][None, :]
    power = abs(np.fft.rfft(frames * hann)) ** 2
    average = power.mean(axis=0)
    total = max(float(average.sum()), 1e-12)
    energy_bands = [average[band].sum() / total for band in bands]
    chroma = np.bincount(classes, weights=average[pitched], minlength=12)
    chroma /= max(float(chroma.sum()), 1e-12)

    log_mel = np.log(power @ mel_filters.T + 1e-10)
    mfcc = log_mel @ dct.T
    mfcc_mean = mfcc.mean(axis=0)
    mfcc_std = mfcc.std(axis=0)

    contrast = []
    for band in contrast_bands:
        subset = power[:, band]
        peak = np.percentile(subset, 90, axis=1)
        valley = np.percentile(subset, 10, axis=1)
        contrast.append(float(np.mean(10 * np.log10((peak + 1e-10) / (valley + 1e-10)))))

    energy = np.sqrt(np.mean(frames * frames, axis=1))
    spectral_flux = np.maximum(np.diff(np.sqrt(power), axis=0), 0).mean(axis=1)
    if len(spectral_flux) < 2:
        spectral_flux = np.zeros(1)
    flux = spectral_flux - spectral_flux.mean()
    variance = max(float(np.dot(flux, flux) / max(1, len(flux))), 1e-12)
    autocorrelation = np.asarray([
        np.dot(flux[:-lag], flux[lag:]) / max(1, len(flux) - lag) for lag in lags]) / variance
    best = int(np.argmax(autocorrelation))
    peak = float(autocorrelation[best])
    bpm = 60 * rate / (hop * lags[best])
    neighbours = np.concatenate((autocorrelation[max(0, best - 2):best],
                                 autocorrelation[best + 1:best + 3]))
    baseline = float(np.max(neighbours)) if len(neighbours) else -1
    prominence = float(np.clip((peak - baseline) / (abs(peak) + 1e-6), 0, 1))
    strength = float(np.clip((peak - .08) / .22, 0, 1))
    confidence = prominence * strength if peak > 0 else 0

    flatness = float(np.mean(np.exp(np.mean(np.log(power + 1e-10), axis=1))
                             / (np.mean(power, axis=1) + 1e-10)))
    cumulative = np.cumsum(power, axis=1)
    threshold = .85 * cumulative[:, -1:]
    rolloff = float(np.mean(frequency[np.argmax(cumulative >= threshold, axis=1)]))
    onset_threshold = float(np.mean(spectral_flux) + np.std(spectral_flux))
    onset_rate = float(np.sum(spectral_flux > onset_threshold) / (len(samples) / rate))

    vector = np.asarray([
        *energy_bands, *chroma, *mfcc_mean, *mfcc_std, *contrast,
        np.sqrt(np.mean(samples * samples)), np.dot(average, frequency) / total,
        bpm, np.quantile(energy, .9) - np.quantile(energy, .1), flatness, rolloff,
        onset_rate, confidence], dtype='<f4')
    if len(vector) != feature_count or not np.isfinite(vector).all():
        raise ValueError('Invalid analysis vector')
    return vector


def select_windows(samples):
    size = window_seconds * rate
    if len(samples) <= size:
        return [samples]
    latest = len(samples) - size
    points = sorted({int(latest * fraction) for fraction in (.12, .38, .62, .86)})
    squares = np.concatenate(([0.0], np.cumsum(samples.astype(np.float64) ** 2)))
    levels = np.asarray([np.sqrt(max(squares[start + size] - squares[start], 0) / size)
                         for start in points])
    median = float(np.median(levels))
    keep = [start for start, level in zip(points, levels) if level >= max(.002, .2 * median)]
    if not keep:
        keep = [points[int(np.argmax(levels))]]
    if len(keep) > 3:
        strongest = np.argsort(levels)[::-1][:3]
        keep = sorted(points[index] for index in strongest)
    return [samples[start:start + size] for start in keep]


def descriptors(windows):
    vectors = np.stack([window_descriptors(samples) for samples in windows])
    vector = vectors.mean(axis=0)
    confidence = float(np.clip(vectors[:, confidence_index].mean(), 0, 1))
    weights = vectors[:, confidence_index]
    bpm = (float(np.average(vectors[:, bpm_index], weights=weights))
           if float(weights.sum()) > 1e-9 else float(vectors[:, bpm_index].mean()))
    if confidence < .15:
        bpm = 0
    vector[bpm_index] = bpm
    vector[confidence_index] = confidence
    if not np.isfinite(vector).all():
        raise ValueError('Invalid analysis vector')
    return vector.tobytes()


def decode_audio(audio):
    try:
        decoded = subprocess.run([str(ffmpeg), '-v', 'error', '-threads', '1', '-i', 'pipe:0',
                                  '-ac', '1', '-ar', str(rate), '-f', 'f32le', 'pipe:1'], input=audio,
                                 capture_output=True, timeout=60, creationflags=subprocess.CREATE_NO_WINDOW)
    except (OSError, subprocess.SubprocessError) as error:
        raise OSError(f'Запуск FFmpeg: {error}') from error
    return np.frombuffer(decoded.stdout, dtype='<f4')


def enough(samples):
    return len(samples) >= window_seconds * rate


def analyse(track):
    track_id, url, title, duration = track
    url = normalize_url(url)
    decoded_seconds = 0
    first_size = download_sizes[0]
    try:
        audio, _ = fetch_audio(url, first_size)
    except OSError as error:
        raise OSError(f'Загрузка MP3: {error}') from error
    samples = decode_audio(audio)
    decoded_seconds = len(samples) / rate
    if enough(samples):
        return track_id, descriptors(select_windows(samples))
    tag_end = id3_audio_offset(audio)
    if tag_end > 0 and tag_end >= len(audio) - 512:
        try:
            chunk, _ = fetch_audio(url, 2_500_000, tag_end)
            chunk_samples = decode_audio(chunk)
            decoded_seconds = max(decoded_seconds, len(chunk_samples) / rate)
            if enough(chunk_samples):
                return track_id, descriptors(select_windows(chunk_samples))
        except OSError:
            pass
    for size in download_sizes[1:]:
        try:
            larger, _ = fetch_audio(url, size)
        except OSError as error:
            raise OSError(f'Загрузка MP3: {error}') from error
        samples = decode_audio(larger)
        decoded_seconds = max(decoded_seconds, len(samples) / rate)
        if enough(samples):
            return track_id, descriptors(select_windows(samples))
        if len(larger) < size:
            break
    if not stopping.is_set():
        try:
            full, _ = fetch_audio(url, None)
            samples = decode_audio(full)
            decoded_seconds = max(decoded_seconds, len(samples) / rate)
            if enough(samples):
                return track_id, descriptors(select_windows(samples))
        except OSError:
            pass
    raise ValueError(f'Only {decoded_seconds:.1f}s decoded from {duration}s: {title}')


def open_catalogue(work):
    db = sqlite3.connect(work / 'progress.sqlite')
    db.execute('CREATE TABLE IF NOT EXISTS catalogue (id INTEGER PRIMARY KEY, url TEXT, title TEXT, seconds INTEGER)')
    db.execute('CREATE TABLE IF NOT EXISTS pages (low INTEGER, high INTEGER NOT NULL, page INTEGER, total INTEGER, PRIMARY KEY(low,high,page))')
    db.execute('CREATE TABLE IF NOT EXISTS failures (id INTEGER PRIMARY KEY, message TEXT)')
    db.execute('CREATE TABLE IF NOT EXISTS meta (key TEXT PRIMARY KEY, value TEXT)')
    return db


def save_page(db, low, high, page, result):
    total, pages, tracks = result
    with db:
        db.executemany('INSERT OR IGNORE INTO catalogue VALUES (?,?,?,?)', tracks)
        db.execute('INSERT OR REPLACE INTO pages VALUES (?,?,?,?)', (low, high or 0, page, total))
    return total, pages


def primary_order_of(db):
    row = db.execute("SELECT value FROM meta WHERE key='primary_order'").fetchone()
    return row[0] if row is not None else primary_order


def ensure_primary_order(db):
    row = db.execute("SELECT value FROM meta WHERE key='primary_order'").fetchone()
    if row is not None:
        return row[0]
    existing = db.execute('SELECT 1 FROM pages LIMIT 1').fetchone()
    order = 'duration' if existing else primary_order
    with db:
        db.execute("INSERT OR REPLACE INTO meta VALUES ('primary_order', ?)", (order,))
    return order


def catalogue_ranges(db, platform, low, high, order):
    cached = db.execute('SELECT total FROM pages WHERE low=? AND high=? AND page=1', (low, high or 0)).fetchone()
    if cached is None:
        total, pages = save_page(db, low, high, 1, catalogue_page(platform, low, high, 1, order))
    else:
        total = cached[0]
        pages = (total + 49) // 50
    if pages <= 100:
        yield (low, high), total, pages
    elif high is None or high > low:
        split = (low + high) // 2 if high is not None else low * 2
        yield from catalogue_ranges(db, platform, low, split, order)
        yield from catalogue_ranges(db, platform, split + 1, high, order)
    else:
        print(f'Каталог ограничивает диапазон {low} сек. первыми 100 страницами.', flush=True)
        yield (low, high), total, 100


def collect(db, platform, ranges):
    order = primary_order_of(db)
    jobs = []
    totals = {}
    for lower, upper in ranges:
        for (low, high), total, pages in catalogue_ranges(db, platform, lower, upper, order):
            totals[low, high] = total
            jobs.extend((low, high, page) for page in range(2, pages + 1))
    recorded = set(db.execute('SELECT low,high,page FROM pages'))
    jobs = [j for j in jobs if (j[0], j[1] or 0, j[2]) not in recorded]
    failed = []
    checked = 0
    if jobs:
        print(f'Читаю каталог · проверено 0/{len(jobs)} страниц.', flush=True)
    pool = futures.ThreadPoolExecutor(max_workers=4)
    try:
        for offset in range(0, len(jobs), 12):
            pending = {pool.submit(catalogue_page, platform, job[0], job[1], job[2], order): job
                       for job in jobs[offset:offset + 12]}
            while pending:
                ready, _ = futures.wait(pending, timeout=5, return_when=futures.FIRST_COMPLETED)
                for task in ready:
                    job = pending.pop(task)
                    checked += 1
                    try:
                        save_page(db, *job, task.result())
                    except (OSError, ValueError):
                        failed.append(job)
                if not ready or checked % 10 == 0 or checked == len(jobs):
                    print(f'Читаю каталог · проверено {checked}/{len(jobs)} страниц · ошибок {len(failed)}.', flush=True)
            if len(failed) >= 12 and len(failed) >= checked / 2:
                break
    finally:
        pool.shutdown(wait=False, cancel_futures=True)
    actual = db.execute('SELECT count(*) FROM catalogue').fetchone()[0]
    print(f'Найдено ссылок на MP3: {actual} из {sum(totals.values())}', flush=True)
    return totals, not failed


def recovery_marker(order, page):
    index = recovery_orders.index(order)
    return -page if index == 0 else -(index * recovery_page_stride + page)


def recover_missing_links(db, platform, totals):
    # Sorting by duration produces many ties, so Vizzed repeats/misses entries between pages.
    # Try several orderings and remember completed pages for every ordering in the pages table.
    found = []
    primary = primary_order_of(db)
    orders = [order for order in recovery_orders if order != primary]
    pool = futures.ThreadPoolExecutor(max_workers=4)
    try:
        for (low, high), total in totals.items():
            bounds = low, high or 10**9
            linked = db.execute('SELECT count(*) FROM catalogue WHERE seconds BETWEEN ? AND ?', bounds).fetchone()[0]
            if linked >= total:
                continue
            pages = min(100, (total + 49) // 50)
            for order in orders:
                if linked >= total:
                    break
                todo = []
                for page in range(1, pages + 1):
                    marker = recovery_marker(order, page)
                    if not db.execute('SELECT 1 FROM pages WHERE low=? AND high=? AND page=?',
                                      (low, high or 0, marker)).fetchone():
                        todo.append((page, marker))
                if not todo:
                    continue
                before = linked
                fetched = 0
                print(f'Ищу оставшиеся ссылки · от {low} сек. · порядок {order} · страниц {len(todo)} · не хватает {total - linked}.', flush=True)
                for offset in range(0, len(todo), 12):
                    if linked >= total:
                        break
                    chunk = todo[offset:offset + 12]
                    pending = {pool.submit(catalogue_page, platform, low, high, page, order): (page, marker)
                               for page, marker in chunk}
                    for task in futures.as_completed(pending):
                        page, marker = pending[task]
                        try:
                            result = task.result()
                        except (OSError, ValueError):
                            print('Сайт не отдал страницу. Её можно проверить при следующем запуске.', flush=True)
                            continue
                        fetched += 1
                        for track in result[2]:
                            if not db.execute('SELECT 1 FROM catalogue WHERE id=?', (track[0],)).fetchone():
                                found.append(track)
                        save_page(db, low, high, marker, result)
                    linked = db.execute('SELECT count(*) FROM catalogue WHERE seconds BETWEEN ? AND ?', bounds).fetchone()[0]
                if len(todo) == pages and linked <= before:
                    break
    finally:
        pool.shutdown(wait=False, cancel_futures=True)
    return found


def elapsed_text(seconds):
    hours, rest = divmod(int(seconds), 3600)
    minutes, seconds = divmod(rest, 60)
    return f'{hours:02}:{minutes:02}:{seconds:02}'


def status(db, out, expected):
    saved = out.execute('SELECT count(*) FROM features').fetchone()[0]
    linked = db.execute('SELECT count(*) FROM catalogue').fetchone()[0]
    errors = db.execute('SELECT count(*) FROM failures').fetchone()[0]
    total = max(expected, linked, saved)
    return saved, total, errors, max(0, total - linked)


def report(db, out, expected, completed=0, started=None, other_saved=0):
    saved, total, errors, missing = status(db, out, expected)
    speed = completed / max(1, time.monotonic() - started) if started is not None else 0
    pending = max(0, total - saved)
    eta = elapsed_text(max(0, pending - missing) / speed) if speed else '—'
    print(f'Готово {saved}/{total}  |  Осталось {pending}  |  Ошибок {errors}  |  Без ссылки {missing}'
          f'  |  {speed * 60:.0f} треков/мин  |  До конца {eta}  |  Всего по платформам {other_saved + saved}', flush=True)


def export_csv(db, out, work, stem):
    metadata = {row[0]: row[1:] for row in db.execute('SELECT id,title,seconds FROM catalogue')}
    columns = ['id', 'название', 'длительность_сек', *feature_names]
    reports = [(f'{stem}.csv', columns,
                ([key, *metadata.get(key, ('', '')),
                  *[format(value, '.8g').replace('.', ',') for value in np.frombuffer(blob, dtype='<f4')]]
                 for key, blob in out.execute('SELECT track_id,vector FROM features ORDER BY track_id'))),
               ('Ошибки.csv', ['id', 'название', 'ошибка'],
                ([key, metadata.get(key, ('', ''))[0], error]
                 for key, error in db.execute('SELECT id,message FROM failures ORDER BY id')))]
    for filename, header, rows in reports:
        target = work / filename
        pending = target.with_suffix('.tmp')
        try:
            with pending.open('w', encoding='utf-8-sig', newline='') as stream:
                writer = csv.writer(stream, delimiter=';')
                writer.writerow(header)
                for row in rows:
                    for index in (1, 2) if filename == 'Ошибки.csv' else (1,):
                        if row[index].lstrip().startswith(('=', '+', '-', '@')):
                            row[index] = "'" + row[index]
                    writer.writerow(row)
            pending.replace(target)
        except OSError as error:
            print(f'Закройте {filename} в Excel для обновления. {error}', flush=True)


def run_audio(db, out, tracks, workers, expected, work, stem, other_saved):
    started = time.monotonic()
    saved = set(row[0] for row in out.execute('SELECT track_id FROM features'))
    tracks = [track for track in tracks if track[0] not in saved]
    completed = 0
    consecutive_failures = 0
    failure_printed = False
    interrupted = False
    last_export = started
    last_report = 0
    pool = futures.ThreadPoolExecutor(max_workers=workers)
    try:
        items = iter(tracks)
        pending = {pool.submit(analyse, item): item for item in [next(items, None) for _ in range(workers)] if item is not None}
        while pending:
            ready, _ = futures.wait(pending, timeout=1, return_when=futures.FIRST_COMPLETED)
            for task in ready:
                item = pending.pop(task)
                try:
                    key, vector = task.result()
                    out.execute('INSERT OR REPLACE INTO features VALUES (?,?)', (key, vector))
                    db.execute('DELETE FROM failures WHERE id=?', (key,))
                    completed += 1
                    consecutive_failures = 0
                    failure_printed = False
                except (OSError, ValueError, subprocess.SubprocessError) as error:
                    message = str(error)
                    db.execute('INSERT OR REPLACE INTO failures VALUES (?,?)', (item[0], message))
                    if not failure_printed:
                        print(f'Трек {item[0]} · {message}', flush=True)
                        failure_printed = True
                    permanent = ('HTTP Error 404' in message or 'HTTP Error 400' in message
                                 or 'HTTP Error 410' in message or message.startswith('Only '))
                    if not permanent:
                        consecutive_failures += 1
                if consecutive_failures == 24:
                    print('Слишком много ошибок подряд на этой платформе. Прогресс сохранён, можно запустить снова.', flush=True)
                    interrupted = True
                    items = iter(())
                if item := next(items, None):
                    pending[pool.submit(analyse, item)] = item
            if ready:
                out.commit()
                db.commit()
            now = time.monotonic()
            if (ready and (not pending or now - last_report >= 3)) or (not ready and now - last_report >= 10):
                report(db, out, expected, completed, started, other_saved)
                last_report = now
            if time.monotonic() - last_export >= 30:
                export_csv(db, out, work, stem)
                last_export = time.monotonic()
    finally:
        pool.shutdown(wait=False, cancel_futures=True)
        out.commit()
        db.commit()
    return not interrupted


def install_ffmpeg():
    global ffmpeg
    for candidate in (base / 'ffmpeg.exe', results / 'ffmpeg.exe'):
        if candidate.is_file():
            subprocess.run([str(candidate), '-version'], capture_output=True, check=True, timeout=15,
                           creationflags=subprocess.CREATE_NO_WINDOW)
            ffmpeg = candidate
            return
    raise FileNotFoundError('Положите ffmpeg.exe из FFmpeg Essentials для Windows x64 рядом с программой или в Results')


def platform_files(platform):
    if platform == 'gen':
        return results, 'Genesis-over-30s'
    return results / platform, f'{platform}-over-30s'


def platform_stats():
    stats = {}
    for platform in platforms:
        work, stem = platform_files(platform)
        data = work / f'{stem}.sqlite'
        progress = work / 'progress.sqlite'
        saved = 0
        linked = 0
        errors = 0
        expected = 0
        if data.is_file():
            with closing(sqlite3.connect(data)) as db:
                saved = db.execute('SELECT count(*) FROM features').fetchone()[0]
        if progress.is_file():
            with closing(sqlite3.connect(progress)) as db:
                linked = db.execute('SELECT count(*) FROM catalogue').fetchone()[0]
                errors = db.execute('SELECT count(*) FROM failures').fetchone()[0]
                ranges = [(31, 89), (90, 149), (150, None)] if platform == 'gen' else duration_ranges
                for low, high in ranges:
                    row = db.execute('SELECT total FROM pages WHERE low=? AND high=? AND page=1', (low, high or 0)).fetchone()
                    if row is not None:
                        expected += row[0]
        total = max(expected, saved, linked)
        stats[platform] = saved, total, errors, max(0, total - linked)
    return stats


def export_stats(show=False):
    stats = platform_stats()
    total = tuple(map(sum, zip(*stats.values())))
    try:
        target = results / 'Статистика.csv'
        temporary = target.with_suffix('.tmp')
        with temporary.open('w', encoding='utf-8-sig', newline='') as stream:
            writer = csv.writer(stream, delimiter=';')
            writer.writerow(['код', 'платформа', 'готово', 'известно треков', 'осталось', 'ошибки', 'без ссылки'])
            for platform, (saved, known, errors, missing) in stats.items():
                writer.writerow([platform, platforms[platform], saved, known, known - saved, errors, missing])
            saved, known, errors, missing = total
            writer.writerow(['', 'Все платформы', saved, known, known - saved, errors, missing])
        temporary.replace(target)
    except OSError as error:
        print(f'Не удалось обновить Статистика.csv. {error}', flush=True)
    if show:
        print(f'Всего обработано {total[0]} треков · осталось по загруженным каталогам {total[1] - total[0]}', flush=True)
        for platform, (saved, known, errors, missing) in stats.items():
            print(f'  {platforms[platform]}: {saved}/{known}' if known else f'  {platforms[platform]}: 0, каталог ещё не загружен')
    return stats


def choose_platforms():
    while True:
        print('1. Все платформы\n2. Одна платформа\n3. Статистика\n0. Выход')
        choice = input('Выбор: ').strip()
        if choice == '0':
            return []
        if choice == '1':
            return list(platforms)
        if choice == '3':
            export_stats(show=True)
        if choice != '2':
            continue
        keys = list(platforms)
        stats = platform_stats()
        for index, platform in enumerate(keys, 1):
            print(f'{index:2}. {platforms[platform]} · готово {stats[platform][0]}')
        choice = input('Номер платформы (0 — назад): ').strip()
        if choice.isdecimal() and 1 <= int(choice) <= len(keys):
            return [keys[int(choice) - 1]]


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument('--export', action='store_true', help='выгрузить CSV без загрузки и анализа треков')
    parser.add_argument('--platform', choices=['all', *platforms], help='запустить выбранную платформу без меню')
    parser.add_argument('--check-decoder', action='store_true', help=argparse.SUPPRESS)
    parser.add_argument('--check-track', type=int, help=argparse.SUPPRESS)
    args = parser.parse_args()
    if args.check_decoder:
        install_ffmpeg()
        print(ffmpeg)
        return
    if args.check_track is not None:
        install_ffmpeg()
        work, _ = platform_files(args.platform or 'gen')
        with closing(sqlite3.connect(work / 'progress.sqlite')) as db:
            track = db.execute('SELECT id,url,title,seconds FROM catalogue WHERE id=?', (args.check_track,)).fetchone()
        if track is None:
            raise ValueError('Трек отсутствует в сохранённом каталоге')
        key, vector = analyse(track)
        print(f'{key}: получено {len(vector)} байт характеристик')
        return
    results.mkdir(exist_ok=True)
    print('RetroRadio · Анализатор музыки Vizzed · 1.7', flush=True)
    with (results / 'analyzer.lock').open('a+b') as lock:
        lock.seek(0)
        try:
            msvcrt.locking(lock.fileno(), msvcrt.LK_NBLCK, 1)
        except OSError:
            print('Анализатор уже запущен для этой папки.', flush=True)
            return
        try:
            stats = export_stats()
            selected = (list(platforms) if args.platform == 'all' else [args.platform]) if args.platform else (
                [platform for platform in platforms if (platform_files(platform)[0] / 'progress.sqlite').is_file()]
                if args.export else choose_platforms())
            if selected and not args.export:
                install_ffmpeg()
                try:
                    ssl.create_default_context()
                except OSError as error:
                    raise OSError(f'Не удалось подготовить HTTPS: {error}') from error
            for index, platform in enumerate(selected, 1):
                print(f'\nПлатформа {index}/{len(selected)} · {platforms[platform]}', flush=True)
                other_saved = sum(row[0] for code, row in stats.items() if code != platform)
                if not run(args, platform, other_saved):
                    break
                stats = export_stats()
            if selected:
                export_stats(show=True)
        except (KeyboardInterrupt, EOFError):
            stopping.set()
            print('\nОстановлено. Готовые записи сохранены.', flush=True)
        except (OSError, ValueError, subprocess.SubprocessError) as error:
            print(f'Работа прервана ({type(error).__name__}): {error}', flush=True)


def run(args, platform, other_saved):
    work, stem = platform_files(platform)
    work.mkdir(parents=True, exist_ok=True)
    ranges = [(31, 89), (90, 149), (150, None)] if platform == 'gen' else duration_ranges
    print(f'\n{platforms[platform]}', flush=True)
    db = open_catalogue(work)
    ensure_primary_order(db)
    out = sqlite3.connect(work / f'{stem}.sqlite')
    out.execute('CREATE TABLE IF NOT EXISTS features (track_id INTEGER PRIMARY KEY, vector BLOB NOT NULL)')
    if not args.export:
        version = out.execute('PRAGMA user_version').fetchone()[0]
        if version != feature_version:
            old = out.execute('SELECT count(*) FROM features').fetchone()[0]
            if old:
                print(f'Формат характеристик обновлён: {old} старых записей будут пересчитаны.', flush=True)
            out.execute('DELETE FROM features')
            out.execute(f'PRAGMA user_version={feature_version}')
    out.commit()
    expected = sum(row[0] for low, high in ranges for row in
                   db.execute('SELECT total FROM pages WHERE low=? AND high=? AND page=1', (low, high or 0)))
    report(db, out, expected, other_saved=other_saved)
    try:
        if args.export:
            return True
        print('Треки длиннее 30 секунд. Анализирую несколько фрагментов каждого трека. Ctrl+C — остановить.', flush=True)
        totals, catalogue_complete = collect(db, platform, ranges)
        expected = sum(totals.values())
        tracks = db.execute('SELECT id,url,title,seconds FROM catalogue ORDER BY id').fetchall()
        random.Random(613).shuffle(tracks)
        audio_complete = True
        if len(tracks) > out.execute('SELECT count(*) FROM features').fetchone()[0]:
            print('Начинаю анализ доступных треков.', flush=True)
            audio_complete = run_audio(db, out, tracks, 6, expected, work, stem, other_saved)
        if catalogue_complete and audio_complete and len(tracks) < expected:
            found = recover_missing_links(db, platform, totals)
            if found:
                audio_complete = run_audio(db, out, found, 6, expected, work, stem, other_saved)
        # A platform's error limit must not stop the remaining selected platforms.
        # Only an explicit user interruption returns False to the outer loop.
        return True
    except KeyboardInterrupt:
        stopping.set()
        print('\nОстановлено. При следующем запуске готовые записи будут пропущены.', flush=True)
        return False
    except (OSError, ValueError, RuntimeError, subprocess.SubprocessError) as error:
        print(f'Работа прервана ({type(error).__name__}): {error}', flush=True)
        return True
    finally:
        export_csv(db, out, work, stem)
        report(db, out, expected, other_saved=other_saved)
        export_stats()
        print(f'Таблица и база сохранены в {work}', flush=True)
        out.close()
        db.close()


if __name__ == '__main__':
    if sys.stdout is not None and hasattr(sys.stdout, 'reconfigure'):
        sys.stdout.reconfigure(errors='replace')
    main()
