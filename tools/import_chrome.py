#!/usr/bin/env python3
"""Import the exact mobile WebPs needed for the native version header.

Run `python3 tools/import_chrome.py BLD-Mobile.zip BLD-Alpha-8.zip` to replace the set or
`python3 tools/import_chrome.py --check` to check a source checkout.
"""
from pathlib import Path
import argparse
import zipfile

ROOT = Path(__file__).resolve().parents[1] / 'android/assets/update'
TINTS = ('yellow', 'green', 'red', 'green-pulse', 'red-pulse')
WIDTHS = dict(zip('0123456789', (272,164,269,266,287,269,273,266,268,273)))
MARKS = {'dot':104, 'alpha-star':576}
BRAND = ROOT.parents[1] / 'res/drawable-nodpi/alpha_bld.webp'
UPDATE_MARK = 'yellow/alpha-star.webp'


def files():
    for tint in TINTS:
        for digit, width in WIDTHS.items():
            yield f'{tint}/{digit}.webp', width
    for name, width in MARKS.items():
        yield f'yellow/{name}.webp', width


def valid(name, width, data):
    if (len(data) < 30 or data[:4] != b'RIFF' or data[8:16] != b'WEBPVP8X'
            or int.from_bytes(data[4:8], 'little') != len(data)-8
            or data[20]&0x12 != 0x10
            or int.from_bytes(data[24:27], 'little') != width-1
            or int.from_bytes(data[27:30], 'little') != 383):
        raise ValueError(f'Unexpected format or dimensions for {name}')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    group = parser.add_mutually_exclusive_group(required=True)
    group.add_argument('source', nargs='?', type=Path)
    group.add_argument('--check', action='store_true')
    parser.add_argument('alpha', nargs='?', type=Path)
    args = parser.parse_args()
    if bool(args.source) != bool(args.alpha):
        parser.error('Supply both BLD-Mobile.zip and BLD-Alpha-8.zip, or use --check')
    if args.source:
        def read(z, member, width):
            item = z.getinfo('WebP/'+member)
            if item.file_size > 1024*1024:
                raise ValueError(member)
            blob = z.read(item)
            valid(member, width, blob)
            return blob
        with zipfile.ZipFile(args.source) as z, zipfile.ZipFile(args.alpha) as alpha:
            subset = {ROOT/name: read(z, name, width)
                      for name, width in files() if name != UPDATE_MARK}
            subset[ROOT/UPDATE_MARK] = read(alpha, '01-yellow.webp', 576)
            subset[BRAND] = read(alpha, '03-red.webp', 576)
        for target, blob in subset.items():
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_bytes(blob)
    expected = dict(files())
    if set(expected) != {p.relative_to(ROOT).as_posix() for p in ROOT.rglob('*.webp')}:
        raise ValueError('Missing or additional version images')
    total = 0
    for name, width in expected.items():
        blob = (ROOT/name).read_bytes()
        valid(name, width, blob)
        total += len(blob)
    brand = BRAND.read_bytes()
    valid(BRAND.name, 576, brand)
    if brand == (ROOT/UPDATE_MARK).read_bytes():
        raise ValueError('Home and updates marks must differ')
    print(f'{len(expected)} update images and 1 brand mark, {total+len(brand)} bytes')


if __name__ == '__main__':
    main()
