#!/usr/bin/env python3
"""Build a compact, offline copy of Android release notes from CHANGELOG.md."""
from pathlib import Path
import re
import sys
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parents[1]
GH = 'https://github.com/ExtraTools/YandexMusicBLD/releases/tag/'
ANDROID = '{http://schemas.android.com/apk/res/android}'
PART = r'(?:0|[1-9][0-9]{0,3})'
NUMBER = rf'{PART}\.{PART}\.{PART}'
VERSION = re.compile(rf'^## \[({NUMBER})\]\(([^)]+)\)$')
TAG = re.compile(rf'v({NUMBER})-build([1-9][0-9]{{0,8}})')

def records(text):
    rows = []
    for line in text.splitlines():
        if line.startswith('## '):
            match = VERSION.fullmatch(line)
            if not match or match.group(1) == '0.0.0':
                raise ValueError(f'Bad version heading: {line}')
            version, url = match.groups()
            tag = TAG.fullmatch(url.removeprefix(GH)) if url.startswith(GH) else None
            if not tag or tag.group(1) != version:
                raise ValueError(f'Wrong channel or tag for {version}')
            code = int(tag.group(2))
            if rows and (rows[-1][1] <= code or tuple(map(int, rows[-1][0].split('.'))) <= tuple(map(int, version.split('.')))):
                raise ValueError('Versions and build numbers must be unique and newest first')
            rows.append((version,code,[]))
        elif line.startswith('- '):
            bullet=line[2:].replace('**','').strip()
            if not rows or not bullet or '•' in bullet or '\t' in bullet or '<' in bullet:
                raise ValueError('Invalid release note')
            rows[-1][2].append(bullet)
    if not rows or not all(0 < len(' • '.join(x[2]).encode()) <= 3000 for x in rows):
        raise ValueError('Each release needs 1–3000 bytes of readable notes')
    return rows

def current_version():
    manifest = ET.parse(ROOT / 'android/AndroidManifest.xml').getroot()
    return manifest.get(ANDROID+'versionName'), int(manifest.get(ANDROID+'versionCode'))

def write(path):
    data = records((ROOT / 'CHANGELOG.md').read_text(encoding='utf-8'))
    installed, build = current_version()
    # A closed test uses the release's notes, but shows its actual installed
    # name in the timeline. Public GitHub tags keep their numeric format.
    if (re.sub(r'cbt[1-9][0-9]?$', '', installed), build) != data[0][:2]:
        raise ValueError('Newest release must match AndroidManifest.xml')
    data[0] = (installed, build, data[0][2])
    path.write_text(''.join(f'{v}\t{code}\t{" • ".join(notes)}\n' for v,code,notes in data),encoding='utf-8')

if __name__ == '__main__':
    if sys.argv[1:] == ['--version']:
        print(current_version()[0])
    else:
        write(Path(sys.argv[1]))
