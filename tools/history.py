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
TRIPLE = rf'{PART}\.{PART}\.{PART}'
NUMBER = rf'{TRIPLE}(?:\.{PART})?'
LETTER = r'[A-Za-z]'
SERIAL = r'[1-9][0-9]{0,2}'
FIX = rf'[Ff][Ii][Xx](?:{SERIAL})?'
STABLE = rf'(?:{NUMBER}(?:{LETTER}(?:{SERIAL})?)?|{TRIPLE}{FIX})'
STABLE_PARTS = re.compile(rf'({NUMBER})(?:({LETTER})({SERIAL})?)?')
BETA = r'cbt[1-9][0-9]?(?:p[1-9][0-9]?)?'
VERSION = re.compile(rf'^## \[({STABLE})\]\(([^)]+)\)$')
TAG = re.compile(rf'v({STABLE})-build([1-9][0-9]{{0,8}})')
PREVIEW = re.compile(rf'^### \[({TRIPLE})({BETA})\]\(([^)]+)\)$')

def stable_rank(version):
    """Match the Android client's numeric comparison and case-insensitive suffix."""
    word = re.fullmatch(rf'({TRIPLE})[Ff][Ii][Xx]({SERIAL})?', version)
    if word and word[1] != '0.0.0':
        version = word[1] + '.' + (word[2] or '1')
    match = STABLE_PARTS.fullmatch(version)
    if not match:
        raise ValueError(f'Bad version: {version}')
    number, letter, serial = match.groups()
    parts = tuple(map(int, number.split('.')))
    if not any(parts):
        raise ValueError('All-zero version')
    return parts + (0,) * (4 - len(parts)) + ((letter or '').lower(), int(serial or 0))

def installed_base(version):
    preview = re.fullmatch(rf'({TRIPLE}){BETA}', version)
    base = preview[1] if preview else version
    stable_rank(base)
    return base

SCOPE = re.compile(r'<!-- (/?)bld:(android|pc|all) -->')

def records(text):
    """Read one platform block per release, or legacy unmarked Android notes."""
    scope = None
    closed = False
    rows = []
    previous_rank = None
    for line in text.splitlines():
        if line.startswith('## '):
            if scope and not closed:
                raise ValueError(f'Unclosed {scope} release notes')
            scope, closed = None, False
            match = VERSION.fullmatch(line)
            if not match:
                raise ValueError(f'Bad version heading: {line}')
            version, url = match.groups()
            tag = TAG.fullmatch(url.removeprefix(GH)) if url.startswith(GH) else None
            if not tag or tag.group(1) != version:
                raise ValueError(f'Wrong channel or tag for {version}')
            code = int(tag.group(2))
            rank = stable_rank(version)
            if rows and (rows[-1][1] <= code or previous_rank <= rank):
                raise ValueError('Versions and build numbers must be unique and newest first')
            previous_rank = rank
            rows.append((version, code, [], 'android'))
        elif line.strip().startswith(('<!-- bld:', '<!-- /bld:')):
            marker = SCOPE.fullmatch(line.strip())
            if not rows or not marker or closed:
                raise ValueError(f'Invalid platform marker: {line}')
            end, name = marker.groups()
            if end:
                if scope != name:
                    raise ValueError(f'Unmatched platform marker: {line}')
                closed = True
            else:
                if scope:
                    raise ValueError(f'Duplicate platform marker: {line}')
                scope = name
                rows[-1] = (version, code, [], scope)
        elif not closed and line.startswith('- '):
            bullet=line[2:].replace('**','').strip()
            if not rows or not bullet or '•' in bullet or '\t' in bullet or '<' in bullet:
                raise ValueError('Invalid release note')
            rows[-1][2].append(bullet)
    if scope and not closed:
        raise ValueError(f'Unclosed {scope} release notes')
    if not rows or not all(0 < len(' • '.join(x[2]).encode()) <= 3000 for x in rows):
        raise ValueError('Each release needs 1–3000 bytes of readable notes')
    return rows

def preview_records(text, base, installed, build):
    # Keep the 0.1.1 test cycle visible for this release only. Preview
    # rows are local notes, never install candidates or download URLs.
    if base != '0.1.1':
        return []
    rows = []
    active = False
    for line in text.splitlines():
        if line.startswith('#'):
            active = False
            match = PREVIEW.fullmatch(line)
            if not match or match[1] != base:
                continue
            name, url = match[1] + match[2], match[3]
            tag = re.fullmatch(re.escape(GH + 'v' + name) + r'-build([1-9][0-9]{0,8})', url)
            if not tag:
                raise ValueError(f'Bad CBT link for {name}')
            code = int(tag[1])
            if code >= build or name == installed or any(r[0] == name for r in rows) or rows and code >= rows[-1][1]:
                raise ValueError(f'Invalid CBT order for {name}')
            rows.append((name, code, []))
            active = True
        elif active and line.startswith('* '):
            note = line[2:].replace('**', '').strip()
            if not note or any(c in note for c in ('•', '\t', '<')):
                raise ValueError('Invalid CBT note')
            rows[-1][2].append(note)
    if not all(0 < len(' • '.join(notes).encode()) <= 3000 for _, _, notes in rows):
        raise ValueError('Each CBT needs 1–3000 bytes of readable notes')
    return rows

def current_version():
    manifest = ET.parse(ROOT / 'android/AndroidManifest.xml').getroot()
    return manifest.get(ANDROID+'versionName'), int(manifest.get(ANDROID+'versionCode'))

def write(path):
    text = (ROOT / 'CHANGELOG.md').read_text(encoding='utf-8')
    data = records(text)
    installed, build = current_version()
    # A closed test uses the release's notes, but shows its actual installed
    # name in the timeline. Stable suffixes remain part of the version.
    base = installed_base(installed)
    if (base, build) != data[0][:2]:
        raise ValueError('Newest release must match AndroidManifest.xml')
    data[0] = (installed, build, *data[0][2:])
    data[1:1] = [(*row, 'android') for row in preview_records(text, base, installed, build)]
    if any(a[1] <= b[1] for a, b in zip(data, data[1:])):
        raise ValueError('History must be in descending build order')
    path.write_text(''.join(f'{v}\t{code}\t{" • ".join(notes)}\t{scope}\n' for v,code,notes,scope in data),encoding='utf-8')

if __name__ == '__main__':
    if sys.argv[1:] == ['--version']:
        print(current_version()[0])
    else:
        write(Path(sys.argv[1]))
