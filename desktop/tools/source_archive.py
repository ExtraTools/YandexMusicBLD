"""Read a pinned source tarball from an offline path or the compiler cache."""
from pathlib import Path
import hashlib
import io
import os
import tarfile
import urllib.request


def source_archive(build, package, url, sha256, variable):
    cache = build.parent / (package+'.tar.gz')
    archive = Path(os.environ.get(variable,cache))
    if archive.is_file():
        blob = archive.read_bytes()
    elif archive == cache:
        with urllib.request.urlopen(url,timeout=45) as response:
            blob = response.read(8*1024*1024)
    else:
        raise FileNotFoundError(archive)
    if hashlib.sha256(blob).hexdigest() != sha256:
        raise ValueError(f'Unexpected SHA-256 for {package}')
    if not cache.exists():
        tmp = cache.with_suffix(f'.{os.getpid()}.part')
        tmp.write_bytes(blob)
        tmp.replace(cache)
    return tarfile.open(fileobj=io.BytesIO(blob),mode='r:gz')


def zlib_encoder(build):
    package='zlib-1.3.2'
    url=f'https://zlib.net/fossils/{package}.tar.gz'
    sha='bb329a0a2cd0274d05519d61c667c062e06990d72e125ee2dfa8de64f0119d16'
    root=build/package
    root.mkdir(exist_ok=True)
    names=('LICENSE zlib.h zconf.h zutil.h deflate.h trees.h crc32.h gzguts.h '
           'zutil.c deflate.c trees.c crc32.c adler32.c').split()
    with source_archive(build,package,url,sha,'BLD_ZLIB_ARCHIVE') as tar:
        for name in names:
            data=tar.extractfile(f'{package}/{name}').read()
            dst=root/name
            if not dst.exists() or dst.read_bytes()!=data:
                dst.write_bytes(data)
    return root,[root/name for name in names if name.endswith('.c')]
