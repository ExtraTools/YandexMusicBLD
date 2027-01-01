"""Keep the installer, Windows properties and in-app release history consistent."""
from pathlib import Path
import sys
import unittest

sys.path.insert(0,str(Path(__file__).resolve().parents[2]/"packaging/windows"))
from release_id import release_id


class Versions(unittest.TestCase):
    def test_build_numbers(self):
        for tag,numeric,staged,label in [
            ("0.2.1","0.2.1.0","0.2.1","0.2.1"),
            ("0.2.1.0","0.2.1.0","0.2.1+0","0.2.1.0"),
            ("0.2.1.1","0.2.1.1","0.2.1+1","0.2.1 FIX"),
            ("0.2.1.12","0.2.1.12","0.2.1+12","0.2.1 FIX12"),
            ("0.2.1fix","0.2.1.1","0.2.1+1","0.2.1 FIX"),
            ("0.2.1FiX1","0.2.1.1","0.2.1+1","0.2.1 FIX"),
            ("0.2.1FIX2","0.2.1.2","0.2.1+2","0.2.1 FIX2"),
            ("0.2.1f1","0.2.1.0","0.2.1+f1","0.2.1 F1"),
            ("0.2.1.2B7","0.2.1.2","0.2.1+2B7","0.2.1.2 B7"),
        ]:
            self.assertEqual(release_id(tag),(numeric,staged,label))

    def test_invalid(self):
        for tag in ("0.0.0","0.0.0fix","0.2.1.1fix","0.2.1fix03","0.2.1fix0","0.2.01","0.2.1f0","0.2.1.02","0.2.1x1000","0.2.1.3.4","0.2.1\n"):
            with self.assertRaises(ValueError):
                release_id(tag)


if __name__=="__main__":
    unittest.main()
