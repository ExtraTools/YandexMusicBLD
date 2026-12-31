"""Release notes are packaged offline and must never offer an APK for a CBT."""
from pathlib import Path
import sys
import tempfile
import unittest
from unittest.mock import patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from tools import history


class HistoryTests(unittest.TestCase):
    def setUp(self):
        self.text = (history.ROOT / 'CHANGELOG.md').read_text(encoding='utf-8')

    def test_release_order_and_stable_notes(self):
        with tempfile.TemporaryDirectory() as tmp:
            out = Path(tmp) / 'notes'
            history.write(out)
            rows = [line.split('\t') for line in out.read_text(encoding='utf-8').splitlines()]
        self.assertEqual([(r[0],int(r[1])) for r in rows], [('0.1.2',15),('0.1.1',14),('0.1.0',2)])
        old = history.preview_records(self.text, '0.1.1', '0.1.1', 14)
        self.assertEqual([r[1] for r in old], [13,12,11,10,9,8,6,5,4,3])
        self.assertEqual(old[0][0], '0.1.1cbt10p1')
        self.assertIn('Номер CBT5 пропущен', ' '.join(old[5][2]))
        self.assertNotIn('CBT5', rows[0][2])
        self.assertNotIn('CBT5', rows[-1][2])
        self.assertEqual(len(set(row[0] for row in rows)), len(rows))
        self.assertNotIn('0.1.1cbt5', [row[0] for row in rows])

    def test_preview_history_expires_next_cycle(self):
        self.assertFalse(history.preview_records(self.text, '0.1.2', '0.1.2', 15))

    def test_bad_previews_rejected(self):
        for old, new in [('cbt10-build12','cbt10-build13'),
                         ('cbt10-build12','cbt11-build12'),
                         ('cbt10-build12','cbt10-build01'),
                         ('cbt10p1-build13','cbt10p1-build14'),
                         ('Номер CBT5 пропущен', 'bad\tnote')]:
            with self.subTest(old=old, new=new), self.assertRaises(ValueError):
                history.preview_records(self.text.replace(old, new), '0.1.1', '0.1.1', 14)

    def test_not_a_hotfix(self):
        for version in ('0.1.2cbt10p0', '0.1.2cbt10p01', '0.1.2cbt10p', '0.1.2p1', '0.1.2cbt10p1p2'):
            with self.subTest(version=version), patch.object(history, 'current_version', return_value=(version, 15)):
                with self.assertRaises(ValueError):
                    history.write(None)


if __name__ == '__main__':
    unittest.main()
