#!/usr/bin/env python3
"""Build a reproducible operator ZIP which Python can also run directly."""
from pathlib import Path
import hashlib
import sys
import zipfile


def build(dest):
    root=Path(__file__).resolve().parent
    with zipfile.ZipFile(dest,'x') as out:
        for name,path in [
                ('__main__.py',root/'connect.py'),
                ('bld_mcp.py',root/'bld_mcp.py'),
                ('bld_updates.py',root.parent/'updates/bld_updates.py'),
                ('README.md',root/'README.md')]:
            data=path.read_bytes()
            if name.endswith('.py'):
                compile(data,name,'exec')
            info=zipfile.ZipInfo(name,(2027,1,1,0,0,0))
            info.external_attr=0o100644<<16
            out.writestr(info,data,compress_type=zipfile.ZIP_DEFLATED,compresslevel=9)
    print(hashlib.sha256(dest.read_bytes()).hexdigest(),dest.name,sep='  ')


if __name__=='__main__':
    build(Path(sys.argv[1]))
