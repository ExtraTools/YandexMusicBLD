#!/usr/bin/env python3
"""Import the supplied BLD Sun 06 mobile mark, wordmark and Android layers."""
import argparse
from pathlib import Path
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[1] / 'android/res'
DENSITIES = {'mdpi': 108, 'hdpi': 162, 'xhdpi': 216, 'xxhdpi': 324, 'xxxhdpi': 432}
VARIANT = '06-blue-pulse'


def images():
    yield 'WebP/' + VARIANT + '.webp', 'drawable-nodpi/bld_sun.webp', (512, 512)
    yield 'BLD/' + VARIANT + '.png', 'drawable-nodpi/bld_logo.png', (1080, 384)
    for density, size in DENSITIES.items():
        name = f'mipmap-{density}/ic_bld_foreground.png'
        yield f'Android/{VARIANT}/res/' + name, name, (size, size)


def validate(name, blob, size):
    if name.endswith('.webp'):
        if (blob[:4] != b'RIFF' or blob[8:16] != b'WEBPVP8X'
                or int.from_bytes(blob[4:8], 'little') != len(blob)-8
                or blob[20] & 0x12 != 0x10):
            raise ValueError(f'Expected a transparent WebP for {name}')
        dims = tuple(int.from_bytes(blob[i:i+3], 'little') + 1 for i in (24, 27))
    else:
        if blob[:8] != b'\x89PNG\r\n\x1a\n' or blob[12:16] != b'IHDR':
            raise ValueError(f'Expected a PNG for {name}')
        dims = tuple(int.from_bytes(blob[i:i+4], 'big') for i in (16, 20))
    if dims != size:
        raise ValueError(f'Bad size for {name}: {dims}')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    group = parser.add_mutually_exclusive_group(required=True)
    group.add_argument('source', nargs='?', type=Path)
    group.add_argument('--check', action='store_true')
    args = parser.parse_args()
    if args.source:
        staged = {}
        with ZipFile(args.source) as z:
            for src, name, size in images():
                info = z.getinfo(src)
                if info.file_size > 1024*1024:
                    raise ValueError(src)
                data = z.read(info)
                validate(name, data, size)
                staged[ROOT/name] = data
        for path, data in staged.items():
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(data)
    for _, name, size in images():
        validate(name, (ROOT/name).read_bytes(), size)
    print(f'PASS BLD Sun {VARIANT}, 2 marks and {len(DENSITIES)} launcher densities')


if __name__ == '__main__':
    main()
