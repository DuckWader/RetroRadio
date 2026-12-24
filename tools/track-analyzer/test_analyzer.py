import contextlib
import io
import pathlib
import sqlite3
import sys
import tempfile
import unittest
import urllib.error
from unittest.mock import patch

import analyzer


class AllPlatformsTests(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory()
        self.addCleanup(self.temporary.cleanup)
        self.results = pathlib.Path(self.temporary.name)
        self.platforms = {key: analyzer.platforms[key] for key in ('gen', '32x', 'nes')}
        self.visited = []
        self.analysed = []
        self.output = io.StringIO()
        self.vector = bytes(analyzer.feature_count * 4)
        self.rows = {
            'gen': [(key, f'https://example.invalid/gen/{key}.mp3', f'Track {key}', 60)
                    for key in range(100, 133)],
            '32x': [(200, 'https://example.invalid/32x/200.mp3', '32X track', 60)],
            'nes': [(300, 'https://example.invalid/nes/300.mp3', 'NES track', 60)],
        }
        self.stack = contextlib.ExitStack()
        self.addCleanup(self.stack.close)
        self.stack.enter_context(patch.object(analyzer, 'results', self.results))
        self.stack.enter_context(patch.object(analyzer, 'platforms', self.platforms))
        self.stack.enter_context(patch.object(analyzer, 'install_ffmpeg'))
        self.stack.enter_context(patch.object(analyzer.ssl, 'create_default_context'))
        self.stack.enter_context(contextlib.redirect_stdout(self.output))
        analyzer.stopping.clear()
        self.addCleanup(analyzer.stopping.clear)
        # Resume an existing Mega Drive catalogue with one saved feature.
        with contextlib.closing(analyzer.open_catalogue(self.results)) as db:
            analyzer.save_page(db, 31, 89, 1, (33, 1, self.rows['gen']))
        with contextlib.closing(sqlite3.connect(self.results / 'Genesis-over-30s.sqlite')) as out, out:
            out.execute('CREATE TABLE features (track_id INTEGER PRIMARY KEY, vector BLOB NOT NULL)')
            out.execute(f'PRAGMA user_version={analyzer.feature_version}')
            out.execute('INSERT INTO features VALUES (?, ?)', (100, self.vector))

    def collect(self, db, platform, ranges):
        self.visited.append(platform)
        rows = self.rows[platform]
        analyzer.save_page(db, 31, 89, 1, (len(rows), 1, rows))
        return {(31, 89): len(rows)}, True

    def analyse(self, track):
        self.analysed.append(track[0])
        if '/gen/' in track[1]:
            raise urllib.error.HTTPError(track[1], 404, 'Not Found', {}, None)
        return track[0], self.vector

    def launch(self, arguments):
        with patch.object(sys, 'argv', ['analyzer.py', *arguments]), \
                patch('builtins.input', return_value='1'), \
                patch.object(analyzer, 'collect', side_effect=self.collect), \
                patch.object(analyzer, 'analyse', side_effect=self.analyse):
            analyzer.main()

    def assert_other_platforms_saved(self):
        self.assertEqual(list(self.platforms), self.visited)
        for platform, key in [('32x', 200), ('nes', 300)]:
            with contextlib.closing(sqlite3.connect(self.results / platform / f'{platform}-over-30s.sqlite')) as out:
                self.assertEqual([(key, self.vector)], out.execute('SELECT * FROM features').fetchall())
        with contextlib.closing(sqlite3.connect(self.results / 'Genesis-over-30s.sqlite')) as out:
            self.assertEqual([(100, self.vector)], out.execute('SELECT * FROM features').fetchall())
        with contextlib.closing(sqlite3.connect(self.results / 'progress.sqlite')) as db:
            self.assertGreaterEqual(db.execute('SELECT count(*) FROM failures').fetchone()[0], 24)
        self.assertNotIn(100, self.analysed)
        self.assertIn('Платформа 3/3', self.output.getvalue())

    def test_menu_continues_after_24_mega_drive_404_errors(self):
        self.launch([])
        self.assert_other_platforms_saved()

    def test_cli_continues_after_24_mega_drive_404_errors(self):
        self.launch(['--platform', 'all'])
        self.assert_other_platforms_saved()

    def test_completed_mega_drive_is_skipped(self):
        with contextlib.closing(sqlite3.connect(self.results / 'Genesis-over-30s.sqlite')) as out, out:
            out.executemany('INSERT OR IGNORE INTO features VALUES (?, ?)',
                            [(row[0], self.vector) for row in self.rows['gen']])
        self.launch(['--platform', 'all'])
        self.assertEqual(list(self.platforms), self.visited)
        self.assertEqual([200, 300], self.analysed)

    def test_ctrl_c_stops_all_platforms(self):
        with patch.object(sys, 'argv', ['analyzer.py', '--platform', 'all']), \
                patch.object(analyzer, 'collect', side_effect=KeyboardInterrupt) as collect:
            analyzer.main()
        self.assertEqual(1, collect.call_count)
        self.assertTrue(analyzer.stopping.is_set())
        self.assertFalse((self.results / '32x').exists())
        self.assertTrue((self.results / 'Genesis-over-30s.csv').is_file())


class HelperTests(unittest.TestCase):
    def test_normalize_url_encodes_raw_percent_and_hash(self):
        raw = 'https://www.vizzed.com/videogames/snes/music/Yuu%20Yuu%20Hakusho/Toguro%20100%%20[Yuu%20Yuu%20Hakusho].mp3'
        self.assertEqual(
            analyzer.normalize_url(raw),
            'https://www.vizzed.com/videogames/snes/music/Yuu%20Yuu%20Hakusho/Toguro%20100%25%20%5BYuu%20Yuu%20Hakusho%5D.mp3')
        raw_hash = 'https://www.vizzed.com/videogames/amiga/music/Warp/In-Game%20BGM%20#4%20[Warp%20(Amiga)].mp3'
        self.assertEqual(
            analyzer.normalize_url(raw_hash),
            'https://www.vizzed.com/videogames/amiga/music/Warp/In-Game%20BGM%20%234%20%5BWarp%20(Amiga)%5D.mp3')
        self.assertEqual(
            analyzer.normalize_url('https://www.vizzed.net/32x/music/Darxide/Sound%20Test.mp3'),
            'https://www.vizzed.com/videogames/32x/music/Darxide/Sound%20Test.mp3')

    def test_id3_audio_offset(self):
        header = b'ID3\x03\x00\x00\x00\x00\x00\x14' + b'\x00' * 20
        self.assertEqual(analyzer.id3_audio_offset(header), 30)
        self.assertEqual(analyzer.id3_audio_offset(header + b'\xff\xfb'), 30)
        self.assertEqual(analyzer.id3_audio_offset(b'not id3 data'), 0)

    def test_recovery_markers_keep_legacy_date_marker(self):
        self.assertEqual(analyzer.recovery_marker('date', 7), -7)
        self.assertNotEqual(analyzer.recovery_marker('title', 7), -7)
        self.assertNotEqual(analyzer.recovery_marker('title', 7), analyzer.recovery_marker('score', 7))

    def test_recover_missing_links_tries_multiple_orders(self):
        with tempfile.TemporaryDirectory() as temporary:
            work = pathlib.Path(temporary)
            with contextlib.closing(analyzer.open_catalogue(work)) as db:
                with db:
                    db.execute("INSERT INTO meta VALUES ('primary_order', 'duration')")
                    db.execute("INSERT INTO catalogue VALUES (1, 'https://www.vizzed.com/videogames/gen/music/a.mp3', 'A', 60)")
                    db.execute("INSERT INTO pages VALUES (31, 89, 1, 100)")
                    db.execute("INSERT INTO pages VALUES (31, 89, -1, 100)")
                    db.execute("INSERT INTO pages VALUES (31, 89, -2, 100)")
                calls = []

                def fake_page(platform, low, high, page, order):
                    calls.append((order, page))
                    track_id = 1000 + len(calls)
                    return 100, 2, [(track_id, f'https://www.vizzed.com/videogames/gen/music/{track_id}.mp3', 'T', 60)]

                with patch.object(analyzer, 'catalogue_page', side_effect=fake_page):
                    found = analyzer.recover_missing_links(db, 'gen', {(31, 89): 100})
                self.assertTrue(found)
                orders = {order for order, _ in calls}
                self.assertNotIn('date', orders)
                self.assertIn('title', orders)
                self.assertIn('score', orders)
                markers = {row[0] for row in db.execute('SELECT page FROM pages WHERE low=31 AND high=89')}
                self.assertIn(analyzer.recovery_marker('title', 1), markers)

    def test_analyse_skips_large_id3_tag(self):
        tag_end = 3_000_000
        header = bytearray(b'ID3\x03\x00\x00\x00\x00\x00\x00')
        size = tag_end - 10
        header[6] = (size >> 21) & 0x7f
        header[7] = (size >> 14) & 0x7f
        header[8] = (size >> 7) & 0x7f
        header[9] = size & 0x7f
        calls = []

        def fetch(url, byte_limit, start=0):
            calls.append((start, byte_limit))
            if start == 0:
                return bytes(header) + b'\x00' * (150 - len(header)), 206
            return b'\x00' * 1024, 206

        def decode(audio):
            if audio[:3] == b'ID3':
                return analyzer.np.zeros(0, dtype='<f4')
            return analyzer.np.zeros(analyzer.window_seconds * analyzer.rate, dtype='<f4')

        with patch.object(analyzer, 'fetch_audio', side_effect=fetch), \
                patch.object(analyzer, 'decode_audio', side_effect=decode), \
                patch.object(analyzer, 'descriptors', return_value=b'vector') as descriptors:
            result = analyzer.analyse((1, 'https://www.vizzed.com/videogames/ds/music/Game/1.mp3', 'Track', 150))
        self.assertEqual(result, (1, b'vector'))
        self.assertEqual(calls[0], (0, analyzer.download_sizes[0]))
        self.assertEqual(calls[1][0], tag_end)
        descriptors.assert_called_once()


if __name__ == '__main__':
    unittest.main()
