"""Reproducible, source-only Ubuntu installer. Certificates exist only on the target VPS."""
import argparse
import hashlib
from pathlib import Path
import tempfile
import zipfile

SERVER = Path(__file__).resolve().parents[1] / 'server'


def build(path):
    names = {
        'server/receive.py': 'receive.py',
        'server/test_receive.py': 'test_receive.py',
        'server/test_install.py': 'test_install.py',
        'server/install.py': 'install.py',
        'server/README.md': 'README.md',
        'server/bld-diagnostics.service': 'systemd/bld-diagnostics.service',
        'server/bld-diagnostics-clean.service': 'systemd/bld-diagnostics-clean.service',
        'server/bld-diagnostics-clean.timer': 'systemd/bld-diagnostics-clean.timer'
    }
    with tempfile.TemporaryDirectory(dir=path.parent) as tmp:
        staged = Path(tmp)/'installer.pyz'
        with zipfile.ZipFile(staged,'w') as archive:
            entry=b'from server.install import cli\ncli()\n'
            runner=zipfile.ZipInfo('__main__.py',(2026,1,1,0,0,0))
            runner.external_attr=0o100644 << 16
            archive.writestr(runner,entry)
            for dest, name in sorted({**names, 'server/__init__.py':None}.items()):
                body=(SERVER/name).read_bytes() if name else b''
                if b'PRIVATE KEY-----' in body:
                    raise ValueError('Refusing to include private key')
                if dest.endswith('.py'):
                    compile(body,dest,'exec')
                item=zipfile.ZipInfo(dest,(2026,1,1,0,0,0))
                item.external_attr=0o100644 << 16
                archive.writestr(item,body,compress_type=zipfile.ZIP_DEFLATED,compresslevel=9)
        with zipfile.ZipFile(staged) as archive:
            if archive.testzip() is not None or len(archive.namelist())!=len(names)+2:
                raise ValueError('Bad package')
        staged.chmod(0o644)
        staged.replace(path)
    print(hashlib.sha256(path.read_bytes()).hexdigest(), path.name)


if __name__=='__main__':
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument('output',type=Path)
    build(p.parse_args().output)
