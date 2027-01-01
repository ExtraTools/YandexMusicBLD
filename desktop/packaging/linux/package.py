#!/usr/bin/env python3
"""Build a relocatable Linux directory and a Debian package from one trusted Blood dist."""
import argparse
import gzip
import hashlib
import os
from pathlib import Path
import re
import shutil
import struct
import subprocess
import sys
import tarfile
import tempfile

HERE = Path(__file__).resolve().parent
APP = 'yamusic-bld'
APP_ID = 'io.github.ExtraTools.YandexMusicBLD'
DESKTOP = APP_ID + '.desktop'
ICON = APP_ID + '.png'
ENV = {'LC_ALL':'C', 'PATH':'/usr/bin:/bin'}
EXE = Path('usr/lib')/APP
LINK = Path('usr/bin')/APP
SHORTCUT = Path('usr/share/applications')/DESKTOP
LAUNCHER = '''[Desktop Entry]
Type=Application
Name=Yandex Music BLD
Name[ru]=Яндекс Музыка BLD
Comment=Music player for desktop
Comment[ru]=Музыкальный плеер для компьютера
Exec=yamusic-bld
TryExec=yamusic-bld
Icon=io.github.ExtraTools.YandexMusicBLD
StartupWMClass=YandexMusicBLD
Terminal=false
StartupNotify=false
Categories=AudioVideo;Audio;Music;Player;
Keywords=music;audio;player;
Keywords[ru]=музыка;аудио;плеер;
'''


def need(ok, message):
    if not ok:
        raise ValueError(message)


def tool(*args):
    return subprocess.check_output(args,env=ENV,stderr=subprocess.STDOUT,text=True)


def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def elf(path):
    """Check trusted build outputs only. ldd may execute untrusted binaries."""
    with path.open('rb') as binary:
        header=binary.read(64)
    need(header[:7]==b'\x7fELF\x02\x01\x01' and len(header)==64 and
         struct.unpack_from('<HH',header,16)==(3,62),'Expected x86_64 ELF PIE')
    ph=tool('readelf','-W','-l',path)
    need('[Requesting program interpreter: /lib64/ld-linux-x86-64.so.2]' in ph,
         'Unexpected ELF interpreter')
    need(not re.search(r'GNU_STACK.*RWE',ph),'Executable stack')
    dyn=tool('readelf','-W','-d',path)
    need(not re.search(r'\((?:RPATH|RUNPATH|AUDIT|DEPAUDIT|FILTER|AUXILIARY)\)',dyn),'Unexpected dynamic paths')
    libs=set(re.findall(r'\(NEEDED\).*?\[([^]]+)\]',dyn))
    required={'libc.so.6','libX11.so.6','libcrypto.so.3','libcurl.so.4'}
    allowed=required|{'ld-linux-x86-64.so.2','libm.so.6','libpthread.so.0','libdl.so.2','librt.so.1'}
    need(required<=libs<=allowed,'Unexpected dependency list: '+', '.join(sorted(libs)))
    info=tool('readelf','-W','--version-info',path)
    need('CURL_OPENSSL_4' in info and 'OPENSSL_3.0.0' in info,'Unexpected curl / OpenSSL ABI')
    versions=re.findall(r'Name: GLIBC_([0-9.]+)',info)
    need(versions and not re.search(r'Name: GLIBC_PRIVATE',info),'Unknown glibc version')
    minimum=max(tuple(map(int,v.split('.'))) for v in versions)
    if 'GLIBC_ABI_DT_RELR' in info or '(RELR)' in dyn:
        minimum=max(minimum,(2,36))
    linkage=tool('ldd','-r',path)
    need('not found' not in linkage and 'undefined symbol' not in linkage and
         'not a dynamic executable' not in linkage,'Unresolved dependencies\n'+linkage)
    for dependency in re.findall(r'=>\s+(/[^\s]+)',linkage):
        need(str(Path(dependency).resolve()).startswith(('/usr/lib/','/lib/','/lib64/','/usr/lib64/')),
             'Library outside system directories: '+dependency)
    return '.'.join(map(str,minimum)),libs


def write(path, data, mode=0o644):
    path.parent.mkdir(parents=True,exist_ok=True)
    path.write_bytes(data.encode() if isinstance(data,str) else data)
    path.chmod(mode)


def files(root):
    return {p.relative_to(root):sha(p) for p in root.rglob('*') if p.is_file() and not p.is_symlink()}


def prepare(dist, target):
    need(not dist.is_symlink() and dist.is_dir(),'Expected a real dist directory')
    for item in (APP,'assets','licenses'):
        path=dist/item
        need(not path.is_symlink(),'Symlinks not allowed in dist')
        if item==APP:
            need(path.is_file() and os.access(path,os.X_OK),'Missing executable yamusic-bld')
            write(target/item,path.read_bytes(),0o755)
            continue
        need(path.is_dir(),f'Missing {item}')
        for file in sorted(path.rglob('*')):
            need(not file.is_symlink(),f'Unexpected symlink {file}')
            if file.is_dir():
                continue
            suffixes=('.ttf','.png','.ufz') if item=='assets' else ('.txt',)
            need(file.is_file() and file.suffix in suffixes and file.stat().st_size>0 and
                 all(re.fullmatch(r'[A-Za-z0-9][A-Za-z0-9._-]*',p) for p in file.relative_to(dist).parts),
                 f'Unexpected resource {file}')
            write(target/file.relative_to(dist),file.read_bytes())
    for item in ('fallback.ufz','bld_sun.png','bld_logo.png','silk.png','Manrope-500.ttf','Manrope-700.ttf','Manrope-800.ttf'):
        need((target/'assets'/item).is_file(),'Missing '+item)
    for folder in ('icons','digits'):
        need(any((target/'assets'/folder).glob('*.png')),'Missing '+folder)
    for item in ('OFL-Unifont.txt','THIRD_PARTY.audio.txt','stb.txt','OFL.txt','GPL-3.0.txt','LICENSE-Blood.txt',
                 'Blood-notices.txt','UNICODE-LICENSE.txt'):
        need((target/'licenses'/item).is_file(),'Missing licence '+item)
    icon=target/'assets/bld_sun.png'
    content=icon.read_bytes()
    need(content[:8]==b'\x89PNG\r\n\x1a\n' and struct.unpack_from('>II',content,16)==(512,512),'Invalid 512px icon')
    source=HERE.parent.parent/'assets/bld_sun.png'
    if source.is_file():
        need(content==source.read_bytes(),'Stale bld_sun.png, regenerate the assets')
    return elf(target/APP)


def tarball(src,archive,epoch):
    with archive.open('wb') as out,gzip.GzipFile(filename='',fileobj=out,mode='wb',mtime=epoch) as gz:
        with tarfile.open(fileobj=gz,mode='w',format=tarfile.GNU_FORMAT) as tar:
            for p in [src,*sorted(src.rglob('*'))]:
                entry=tar.gettarinfo(str(p),arcname=p.relative_to(src.parent).as_posix())
                entry.uid=entry.gid=0
                entry.uname=entry.gname='root'
                entry.mtime=epoch
                entry.mode=0o755 if p.is_dir() or p==src/APP else 0o644
                if p.is_dir():
                    tar.addfile(entry)
                else:
                    with p.open('rb') as f:
                        tar.addfile(entry,f)


def deb(src,out,work,version,build,glibc,epoch):
    base=work/'package'
    for name in files(src):
        if name.parts[0] in ('assets','licenses') or name==Path(APP):
            write(base/EXE/name,(src/name).read_bytes(),0o755 if name==Path(APP) else 0o644)
    link=base/LINK
    link.parent.mkdir(parents=True)
    link.symlink_to('../lib/yamusic-bld/yamusic-bld')
    write(base/SHORTCUT,LAUNCHER)
    if shutil.which('desktop-file-validate',path=ENV['PATH']):
        tool('desktop-file-validate',base/SHORTCUT)
    icon=base/'usr/share/icons/hicolor/512x512/apps'/ICON
    write(icon,(src/'assets/bld_sun.png').read_bytes())
    write(base/'usr/share/doc'/APP/'copyright',
          'YandexMusicBLD — https://github.com/ExtraTools/YandexMusicBLD\n'
          'GPL-3.0. See /usr/share/common-licenses/GPL-3 and /usr/lib/yamusic-bld/licenses/ '
          'for the full license text and third-party notices.\n')
    size=sum((p.stat().st_size+1023)//1024 if p.is_file() and not p.is_symlink() else 1 for p in base.rglob('*'))
    write(base/'DEBIAN/control',f'''Package: {APP}
Version: {version}-{build}
Architecture: amd64
Maintainer: ExtraTools <ExtraTools@users.noreply.github.com>
Section: sound
Priority: optional
Installed-Size: {size}
Depends: libc6 (>= {glibc}), libx11-6, libcurl4t64 | libcurl4, libssl3t64 | libssl3, ca-certificates, libpulse0 | libasound2t64 | libasound2
Recommends: libsecret-1-0, xdg-utils, zenity | kdialog
Suggests: xwayland, gnome-keyring
Homepage: https://github.com/ExtraTools/YandexMusicBLD
Description: Yandex Music BLD desktop player
 Native Blood client for Linux with X11 or XWayland and local audio playback.
''')
    for p in [base,*base.rglob('*')]:
        if p.is_dir():
            p.chmod(0o755)
        os.utime(p,(epoch,epoch),follow_symlinks=False)
    env={**ENV,'SOURCE_DATE_EPOCH':str(epoch),'TMPDIR':str(work),'DPKG_DEB_THREADS_MAX':'1'}
    subprocess.run(['dpkg-deb','--build','--root-owner-group','-Zxz','-z6',base,out],env=env,check=True)
    need(tool('dpkg-deb','--field',out,'Architecture').strip()=='amd64' and
         tool('dpkg-deb','--field',out,'Version').strip()==f'{version}-{build}','Wrong DEB metadata')
    extracted=work/'deb'
    tool('dpkg-deb','--extract',out,extracted)
    need(files(extracted)=={p:v for p,v in files(base).items() if p.parts[0]!='DEBIAN'},'DEB content mismatch')
    need((extracted/LINK).resolve()==(extracted/EXE/APP).resolve() and os.access(extracted/LINK,os.X_OK),
         'Invalid executable link')
    need((extracted/SHORTCUT).read_text()==LAUNCHER and (extracted/icon.relative_to(base)).read_bytes()==(src/'assets/bld_sun.png').read_bytes(),
         'Invalid desktop integration')
    return extracted/LINK


def unpack_tar(archive,work,src):
    target=work/'tar'
    with tarfile.open(archive,'r:gz') as tar:
        for i in tar:
            rel=Path(i.name)
            need((i.isdir() or i.isfile()) and not rel.is_absolute() and rel.parts[0]==src.name and
                 '..' not in rel.parts and not (i.uid or i.gid),'Invalid tar entry')
            if i.isfile():
                with tar.extractfile(i) as stream:
                    write(target/rel,stream.read(),i.mode)
    folder=target/src.name
    need(files(folder)==files(src) and os.access(folder/APP,os.X_OK),'Archive content mismatch')
    return folder/APP


def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('version')
    parser.add_argument('build')
    parser.add_argument('dist',type=Path)
    parser.add_argument('out',type=Path)
    parser.add_argument('--smoke',action='store_true',help='Start both extracted copies with Xvfb')
    args=parser.parse_args()
    version,build=args.version,args.build
    need(re.fullmatch(r'(?:0|[1-9][0-9]{0,3})(?:[.](?:0|[1-9][0-9]{0,3})){2}(?:[Ff][Ii][Xx](?:[1-9][0-9]{0,2})?|(?:[.](?:0|[1-9][0-9]{0,3}))?(?:[A-Za-z](?:[1-9][0-9]{0,2})?)?)',version)
         and re.fullmatch(r'[1-9][0-9]{0,8}',build),'Invalid version or build')
    epoch=int(os.environ.get('SOURCE_DATE_EPOCH','1767225600'))
    out=args.out.resolve()
    out.mkdir(parents=True,exist_ok=True)
    stem=f'YandexMusicBLD-{version}-Linux-x86_64'
    with tempfile.TemporaryDirectory(dir=out,prefix='.bld-package-') as tmp:
        work=Path(tmp)
        stage=work/stem
        glibc,libs=prepare(args.dist.absolute(),stage)
        print('ELF x86_64, glibc >=',glibc,', '.join(sorted(libs)),flush=True)
        write(stage/'README.txt',(HERE/'PORTABLE.txt').read_text().replace('@GLIBC@',glibc))
        write(stage/'shortcut.py',(HERE/'shortcut.py').read_bytes())
        portable=work/(stem+'.tar.gz')
        package=work/f'{APP}_{version}-{build}_amd64.deb'
        tarball(stage,portable,epoch)
        binaries=[unpack_tar(portable,work,stage),deb(stage,package,work,version,build,glibc,epoch)]
        for exe in binaries:
            need(elf(exe)==(glibc,libs),'Different ELF metadata after unpacking')
        if args.smoke:
            subprocess.run(['xvfb-run','-a','-s','-screen 0 1600x1000x24 -nolisten tcp',
                            sys.executable,HERE/'smoke.py',*binaries],cwd=work,check=True,timeout=60)
        for file in (portable,package):
            file.chmod(0o644)
            file.replace(out/file.name)
            print(file.name,(out/file.name).stat().st_size,sha(out/file.name))


if __name__=='__main__':
    try:
        main()
    except subprocess.CalledProcessError as e:
        if e.stdout:
            print(e.stdout,file=sys.stderr)
        raise
