#!/usr/bin/env python3
"""Compare the names referenced by the final DEX, including libraries, with
Android's local SDK database. A reference alone does not prove execution,
so review each new call site and its SDK_INT guard before shipping."""
import os,struct,sys,zipfile
from pathlib import Path
import xml.etree.ElementTree as ET

def refs(dex):
    def u32(at):return struct.unpack_from('<I',dex,at)[0]
    def u16(at):return struct.unpack_from('<H',dex,at)[0]
    def table(offset,width):
        start=u32(offset+4)
        return range(start,start+u32(offset)*width,width)
    def string(at):
        while dex[at]&128:at+=1
        start=at+1
        return dex[start:dex.index(b'\0',start)].decode('utf-8','replace')
    names=[string(u32(at)) for at in table(56,4)]
    types=[names[u32(at)] for at in table(64,4)]
    def signature(at):
        result=types[u32(at+4)]
        args=u32(at+8)
        return '('+(''.join(types[u16(args+4+i*2)] for i in range(u32(args))) if args else '')+')'+result
    protos=[signature(at) for at in table(72,12)]
    used={(name[1:-1],'') for name in types if name.startswith('L')}
    for at in table(80,8):
        used.add((types[u16(at)][1:-1],names[u32(at+4)]))
    for at in table(88,8):
        name=names[u32(at+4)]+protos[u16(at+2)]
        used.add((types[u16(at)][1:-1],name))
    return used

def scan(apk):
    db=Path(os.environ['ANDROID_HOME'])/'platforms/android-35/data/api-versions.xml'
    with zipfile.ZipFile(apk) as z:
        used=refs(z.read('classes.dex'))
    targets={name for name,method in used}
    reports=set()
    for _,typ in ET.iterparse(db,events=('end',)):
        if typ.tag!='class':continue
        name=typ.get('name')
        if name in targets:
            since=int(typ.get('since','1'))
            if since>26:reports.add((since,name,''))
            for prop in typ:
                if prop.tag not in ('method','field'):continue
                level=int(prop.get('since',since))
                member=prop.get('name')
                if level>26 and (name,member) in used:reports.add((level,name,member))
        typ.clear()
    print(f'{len(used)} DEX references, {len(reports)} post-26 references to review')
    for api,name,method in sorted(reports):
        print(f'{api:2}  {name}  {method}')

if __name__=='__main__':scan(sys.argv[1])
