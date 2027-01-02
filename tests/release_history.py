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
        self.assertEqual([(r[0],int(r[1])) for r in rows], [('0.2.1.2',23),('0.2.1.1',22),('0.2.1',21),('0.2.0.2',20),('0.2.0.1',19),('0.2.0',18),('0.1.3',17),('0.1.2f1',16),('0.1.2',15),('0.1.1',14),('0.1.0',2)])
        self.assertEqual([r[3] for r in rows], ['android','android','all','android','all','pc'] + ['android'] * 5)
        self.assertTrue(all('<!--' not in r[2] and 'https://' not in r[2] for r in rows))
        old = history.preview_records(self.text, '0.1.1', '0.1.1', 14)
        self.assertEqual([r[1] for r in old], [13,12,11,10,9,8,6,5,4,3])
        self.assertEqual(old[0][0], '0.1.1cbt10p1')
        self.assertIn('Номер CBT5 пропущен', ' '.join(old[5][2]))
        self.assertNotIn('CBT5', rows[0][2])
        self.assertNotIn('CBT5', rows[-1][2])
        self.assertEqual(len(set(row[0] for row in rows)), len(rows))
        self.assertNotIn('0.1.1cbt5', [row[0] for row in rows])

    def test_platform_blocks_and_legacy_notes(self):
        for scope in ('android', 'pc', 'all'):
            block = f"<!-- bld:{scope} -->\n- **Новые функции**\n<!-- /bld:{scope} -->"
            text = self.changelog('0.2.0F2', '0.1.2f1').replace('- Test', block + '\n- Footer', 1)
            rows = history.records(text)
            self.assertEqual(rows[0], ('0.2.0F2', 2, ['Новые функции'], scope))
            self.assertEqual(rows[1], ('0.1.2f1', 1, ['Test'], 'android'))

    def test_invalid_platform_blocks_rejected(self):
        for body in ('<!-- bld:pc -->\n- Test', '<!-- bld:unknown -->',
                     '<!-- bld:pc -->\n- Test\n<!-- /bld:all -->',
                     '<!-- bld:pc -->\n<!-- bld:android -->', '<!-- /bld:pc -->'):
            with self.subTest(body=body), self.assertRaises(ValueError):
                history.records(self.changelog('0.2.0').replace('- Test',body))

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

    @staticmethod
    def changelog(*versions):
        return ''.join(f'## [{v}]({history.GH}v{v}-build{len(versions)-i})\n- Test\n'
                       for i, v in enumerate(versions))

    def test_four_parts_and_stable_suffixes(self):
        names = ('9999.9999.9999.9999z999', '0.1.3', '0.1.2.10', '0.1.2.2a1',
                 '0.1.2.1', '0.1.2F10', '0.1.2f2', '0.1.2f1', '0.1.2f', '0.1.2', '0.0.0.1')
        self.assertEqual([r[0] for r in history.records(self.changelog(*names))], list(names))
        for name in names:
            self.assertEqual(history.installed_base(name), name)
        self.assertEqual(history.installed_base('0.1.2cbt10p1'), '0.1.2')

    def test_explicit_fix_aliases(self):
        for tag,code in [('fix',1),('FIX1',1),('Fix2',2),('fIx999',999)]:
            self.assertEqual(history.stable_rank('0.2.1'+tag),history.stable_rank(f'0.2.1.{code}'))
        names = ('0.2.1FIX2','0.2.1fix','0.2.1f1','0.2.1')
        self.assertEqual([r[0] for r in history.records(self.changelog(*names))],list(names))
        for bad in ('0.0.0fix','0.2.1.1fix','0.2.1fix0','0.2.1Fix01','0.2.1FIX1000'):
            with self.assertRaises(ValueError):
                history.stable_rank(bad)

    def test_duplicate_and_reversed_order(self):
        for names in [('0.1.2', '0.1.2.0'), ('0.1.2F1', '0.1.2f1'), ('0.1.2f2', '0.1.2f10')]:
            with self.subTest(names=names), self.assertRaises(ValueError):
                history.records(self.changelog(*names))

    def test_invalid_stable_versions(self):
        for name in ('0.0.0f1', '0.0.0.0', '0.1.2.01', '0.1.2.10000', '0.1.2.1.1',
                     '0.1.2f0', '0.1.2f01', '0.1.2ff1', '0.1.2f1000', '0.1.2cbt1'):
            with self.subTest(name=name), self.assertRaises(ValueError):
                history.records(self.changelog(name))

    def test_bad_installed_suffix(self):
        for version in ('0.1.2cbt10p0', '0.1.2cbt10p01', '0.1.2cbt10p', '0.1.2f1cbt1', '0.1.2.1cbt1', '0.1.2cbt10p1p2'):
            with self.subTest(version=version), patch.object(history, 'current_version', return_value=(version, 16)):
                with self.assertRaises(ValueError):
                    history.write(None)


if __name__ == '__main__':
    unittest.main()
