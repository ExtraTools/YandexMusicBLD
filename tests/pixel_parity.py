#!/usr/bin/env python3
"""Compare the unscaled mobile RS and BLD fixture renders pixel by pixel.

Each PNG must have its original resolution. Never register the images, drop
background pixels, truncate an edge, hide the name or exempt placeholders.
An exact match requires equality in all four channels at every coordinate.
"""
import argparse
import hashlib
import io
import json
from pathlib import Path
import re
import sys

import numpy as np
from PIL import Image

FRAME = re.compile(r"rs-([1-9][0-9]*)-([a-zA-Z0-9-]+)\.png\Z")


def png(path):
    data = path.read_bytes()
    with Image.open(io.BytesIO(data)) as image:
        if image.format != 'PNG' or getattr(image, 'n_frames', 1) != 1:
            raise ValueError(f'not a static PNG: {path}')
        return np.array(image.convert('RGBA'), dtype=np.uint8), hashlib.sha256(data).hexdigest()


def measure(a, b):
    if a.shape != b.shape or len(a.shape) != 3 or a.shape[2] != 4:
        raise ValueError(f'incompatible renders {a.shape} and {b.shape}')
    h, w, _ = a.shape
    d = np.abs(a.astype(np.int16) - b.astype(np.int16))
    delta = d.max(axis=2)
    hist = np.bincount(delta.ravel(), minlength=256)
    count = int(w*h - hist[0])
    diff = np.nonzero(delta)
    bounds = None if not count else [int(diff[1].min()), int(diff[0].min()),
                                     int(diff[1].max())+1, int(diff[0].max())+1]
    result = dict(width=w, height=h, total=w*h, changed=count, exact=w*h-count,
                  changedPercent=round(100*count/(w*h), 6), maximum=int(delta.max()),
                  maeRGB=round(float(d[:, :, :3].mean()), 6),
                  alphaChanged=int(np.count_nonzero(d[:, :, 3])), bounds=bounds,
                  over16=int(hist[17:].sum()), over64=int(hist[65:].sum()),
                  histogram=hist.tolist())
    return result, delta


def tiles(delta, side=32):
    # Sort areas by mean max-channel error to quickly locate a moved label
    # or a wrong icon even if the entire background differs by one level.
    h, w = delta.shape
    out = []
    for y in range(0, h, side):
        for x in range(0, w, side):
            t = delta[y:y+side, x:x+side]
            if t.any():
                out.append((int(x), int(y), t.shape[1], t.shape[0],
                            round(float(t.mean()), 4), int(np.count_nonzero(t))))
    return sorted(out, key=lambda a: (-a[4], -a[5]))[:12]


def run(reference, candidate, dest):
    dest.mkdir(exist_ok=True, parents=True)
    records, missing = [], []
    for path in sorted(candidate.glob('rs-*.png')):
        match = FRAME.fullmatch(path.name)
        if not match:
            raise ValueError(f'unexpected frame name {path.name}')
        actual, actual_hash = png(path)
        h, w = actual.shape[:2]
        if w != int(match[1]):
            raise ValueError(f'inconsistent viewport {path.name}: {w}x{h}')
        key = f'{w}-{h}-{match[2]}'
        ref = reference/(key+'.png')
        if not ref.is_file():
            missing.append(key)
            continue
        expected, expected_hash = png(ref)
        stats, delta = measure(expected, actual)
        stats.update(id=key, scene=match[2], rs=expected_hash, bld=actual_hash,
                     highestErrorTiles=tiles(delta))
        records.append(stats)
        # One byte per coordinate. Zero means identical, 1..255 the largest
        # absolute RGBA deviation. No image processing or lossy compression.
        Image.fromarray(delta.astype(np.uint8)).save(dest/(key+'.png'))
    if not records:
        raise ValueError('no corresponding RS/BLD frames')
    summary = {k:sum(r[k] for r in records) for k in ('total','exact','changed','over16','over64','alphaChanged')}
    summary.update(frames=len(records),identical=sum(r['changed']==0 for r in records),
                   absent=len(missing),changedPercent=round(100*summary['changed']/summary['total'],6))
    report = dict(summary=summary, missingReference=missing, frames=records)
    (dest/'report.json').write_text(json.dumps(report,indent=2,ensure_ascii=False)+'\n')
    print(json.dumps(summary))
    if missing:
        print('Missing RS:', ', '.join(missing))
    return report


if __name__ == '__main__':
    args = argparse.ArgumentParser(description=__doc__)
    args.add_argument('reference', type=Path)
    args.add_argument('candidate', type=Path)
    args.add_argument('out', type=Path)
    args.add_argument('--require-all', action='store_true', help='fail on a missing reference')
    args.add_argument('--exact', action='store_true', help='fail on even a one-channel, one-pixel difference')
    opt = args.parse_args()
    if opt.out.resolve() in (opt.reference.resolve(), opt.candidate.resolve()):
        sys.exit('output must be separate from both inputs')
    report = run(opt.reference, opt.candidate, opt.out)
    if (opt.require_all or opt.exact) and report['missingReference']:
        sys.exit(2)
    if opt.exact and report['summary']['changed']:
        sys.exit(1)
