"""Repack GNU Unifont 16.0.04 (OFL 1.1) for offline last-resort rendering.
Input: https://unifoundry.com/pub/unifont/unifont-16.0.04/font-builds/unifont-16.0.04.hex.gz
"""
import gzip
import hashlib
from pathlib import Path
import sys
import zlib

data = Path(sys.argv[1]).read_bytes()
if hashlib.sha256(data).hexdigest() != 'f9c8c7802453f47be02677176aeac2342ee96d354fad7a26cedcce48e68e1d9f':
    raise ValueError('Unexpected font')
atlas = bytearray(65536 * 33)
for line in gzip.decompress(data).decode('ascii').splitlines():
    point, bitmap = line.split(':')
    pos = 33 * int(point, 16)
    raster = bytes.fromhex(bitmap)
    assert pos < len(atlas) and len(raster) in (16, 32)
    atlas[pos] = len(raster) // 2
    atlas[pos+1:pos+1+len(raster)] = raster
(Path(__file__).resolve().parents[1] / 'assets' / 'fallback.ufz').write_bytes(zlib.compress(atlas, 9))
