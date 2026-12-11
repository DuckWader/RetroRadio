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


if __name__ == '__main__':
    unittest.main()
