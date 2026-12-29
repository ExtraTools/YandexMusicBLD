#!/usr/bin/env python3
"""Bundle the lossless reference, device frames and the audit in a local viewer."""
from pathlib import Path
import argparse
import base64
import hashlib
import json
import re
from PIL import Image


def data(path, expected=None):
    raw=path.read_bytes()
    if expected and hashlib.sha256(raw).hexdigest()!=expected:
        raise ValueError(f'frame changed after the audit: {path}')
    return base64.b64encode(raw).decode('ascii')


def build(rs, android, maps, file, label):
    audit=json.loads((maps/'report.json').read_text())
    for item in audit['frames']:
        name=item['id']
        if not re.fullmatch(r'\d+-\d+-[a-zA-Z0-9-]+',name):
            raise ValueError('bad frame id')
        item['a']=data(rs/(name+'.png'),item['rs'])
        item['b']=data(android/('rs-%d-%s.png'%(item['width'],item['scene'])),item['bld'])
        with Image.open(maps/(name+'.png')) as im:
            if im.mode!='L' or im.histogram()!=item['histogram']:
                raise ValueError('bad difference map')
        item['d']=data(maps/(name+'.png'))
    audit['context']=label
    content=json.dumps(audit,ensure_ascii=False,separators=(',',':')).replace('<','\\u003c')
    template=Path(__file__).with_name('compare.html').read_text()
    if template.count('/*REPORT*/')!=1:
        raise ValueError('invalid viewer')
    file.write_text(template.replace('/*REPORT*/',content))
    print('%s (%s frames, %.2f MB)'%(file.name, len(audit['frames']),file.stat().st_size/1e6))


if __name__=='__main__':
    args=argparse.ArgumentParser(description=__doc__)
    for argument in ('rs','android','maps','html'):
        args.add_argument(argument,type=Path)
    args.add_argument('--context',required=True)
    opt=args.parse_args()
    build(opt.rs,opt.android,opt.maps,opt.html,opt.context)
