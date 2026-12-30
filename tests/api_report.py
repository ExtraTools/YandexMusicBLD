#!/usr/bin/env python3
"""Compare the names referenced by the final DEX, including libraries, with
Android's local SDK database. A reference alone does not prove execution,
so review each new call site and its SDK_INT guard before shipping."""
import os,struct,sys,zipfile
from functools import lru_cache
from pathlib import Path
import xml.etree.ElementTree as ET

def refs(dex,classes=None):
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
    fields=[(types[u16(at)][1:-1],names[u32(at+4)]) for at in table(80,8)]
    methods=[(types[u16(at)][1:-1],names[u32(at+4)]+protos[u16(at+2)]) for at in table(88,8)]
    used.update(fields)
    used.update(methods)
    if classes is None:return used

    def uleb(at):
        value=0
        for shift in range(0,35,7):
            part=dex[at];at+=1
            value|=(part&127)<<shift
            if part<128:return value,at
        raise ValueError('invalid DEX ULEB128')

    # A reference to a method on a custom View can resolve in Android.
    # Stop at an actual app/library override. DEX class_data stores four
    # independently delta-encoded lists of field and method declarations.
    for at in table(96,32):
        owner=types[u32(at)][1:-1]
        base,interfaces,data=u32(at+8),u32(at+12),u32(at+24)
        parents=[] if base==0xffffffff else [(types[base][1:-1],1)]
        if interfaces:
            for i in range(u32(interfaces)):
                parents.append((types[u16(interfaces+4+2*i)][1:-1],1))
        members={'':1}
        if data:
            counts=[]
            for _ in range(4):
                count,data=uleb(data)
                counts.append(count)
            for count,items in zip(counts,(fields,fields,methods,methods)):
                index=0
                for _ in range(count):
                    delta,data=uleb(data)
                    index+=delta
                    _,data=uleb(data) # access flags
                    if items is methods:_,data=uleb(data) # code offset
                    members[items[index][1]]=1
        classes[owner]=members,parents
    return used

def newer_apis(db,used,classes):
    # A parent can be absent from the DEX type table. Retain the graph
    # for the whole SDK, but only signatures that the DEX actually uses.
    wanted={member for _,member in used}
    for _,typ in ET.iterparse(db,events=('end',)):
        if typ.tag!='class':continue
        name=typ.get('name')
        since=int(typ.get('since','1'))
        members={'':since}
        parents=[]
        for prop in typ:
            member=prop.get('name')
            if prop.tag in ('extends','implements'):
                parents.append((member,int(prop.get('since',since))))
            elif prop.tag in ('method','field') and member in wanted:
                members[member]=int(prop.get('since',since))
        classes[name]=members,parents
        typ.clear()

    @lru_cache(maxsize=None)
    def level(owner,member):
        if owner not in classes:return 0
        members,parents=classes[owner]
        if member in members:return members[member]
        if member.startswith('<'):return 0
        # MediaPlayer only implements AudioRouting from API 28, even
        # though the interface itself declared setPreferredDevice in 24.
        first=0
        for parent,edge in parents:
            api=level(parent,member)
            if api:
                candidate=max(api,edge,members[''])
                first=min(first,candidate) if first else candidate
        return first

    reports=set()
    for owner,member in used:
        api=level(owner,member)
        if api>26:reports.add((api,owner,member))
    return reports

def scan(apk):
    db=Path(os.environ['ANDROID_HOME'])/'platforms/android-35/data/api-versions.xml'
    classes={}
    with zipfile.ZipFile(apk) as z:
        used=refs(z.read('classes.dex'),classes)
    reports=newer_apis(db,used,classes)
    print(f'{len(used)} DEX references, {len(reports)} post-26 references to review')
    for api,name,method in sorted(reports):
        print(f'{api:2}  {name}  {method}')

if __name__=='__main__':scan(sys.argv[1])
