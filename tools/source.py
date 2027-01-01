#!/usr/bin/env python3
"""Build a source-only ZIP from an explicit file set. No checkout data,
generated configuration, machine-local paths, keystores or APKs."""
import hashlib
import os
from pathlib import Path
import re
import stat
import sys
import tempfile
import zipfile
from history import current_version, installed_base

ROOT = Path(__file__).resolve().parents[1]
COMMON = [
    ".gitattributes", ".gitignore", "LICENSE", "announcement-v2.json", "build.sh", "README.md", "PARITY.md", "CHANGELOG.md",
    "docs/brand/sound-0.2.1.webp", "docs/screens/player-0.2.1.png", "docs/screens/signal-0.2.1.png",
    "docs/brand/fix2-0.2.0.webp", "docs/brand/fix-0.2.0.webp", "docs/brand/pc-0.2.0.webp", "docs/brand/cover-0.1.3.webp", "docs/brand/release-0.1.3.webp",
    "docs/brand/cover-0.1.2f1.webp", "docs/brand/release-0.1.2f1.webp",
    "docs/brand/cover-0.1.2.webp", "docs/brand/release-0.1.2.webp", "docs/brand/android-0.1.2.webp",
    "docs/screens/home.png", "docs/screens/player.png", "docs/screens/signal.png",
    "android/flac.c", "blood/flac_mp4.h",
    "android/AndroidManifest.xml", "android/bridge.c", "android/pulse.c", "android/res/drawable-nodpi/bld_sun.webp", "android/res/drawable-nodpi/bld_logo.png",
    "android/res/drawable-nodpi/alpha_bld.webp",
    "android/assets/Manrope.ttf", "android/assets/update-wave.png", "android/assets/pulse-chrome.webp", "android/assets/pulse.frag", "android/assets/wave.agsl", "tools/paths.json", "tests/clang",
]
GLOBS = [
    "android/assets/update/*/*.webp",
    "android/res/anim/*.xml", "android/res/drawable-nodpi/station_light.png",
    "android/java/*.java", "android/assets/*.txt", "android/res/values*/*.xml", "android/res/drawable/*.xml", "android/res/mipmap-anydpi-*/*.xml", "blood/*.blood",
    "tests/compare.html", "tests/*.py", "tests/*.sh", "tests/*.c", "tests/*.java", "tests/java/*.java", "tests/clock/*.java",
    "desktop/README.md", "desktop/build.py", "desktop/blood/*.blood",
    "desktop/assets/fallback.ufz", "desktop/assets/OFL-Unifont.txt",
    "desktop/assets/*.png", "desktop/assets/*.ico", "desktop/assets/**/*.svg",
    "desktop/src/**/*.c", "desktop/src/**/*.h", "desktop/src/audio/THIRD_PARTY.audio.txt",
    "desktop/src/audio/tests/README.md", "desktop/src/audio/tests/*.sh", "desktop/src/audio/tests/*.py",
    "desktop/vendor/LICENSE", "desktop/vendor/*.h",
    "desktop/tools/*.py", "desktop/tools/*.c", "desktop/tools/*.md",
    "desktop/tests/**/*.py", "desktop/tests/**/*.c", "desktop/tests/**/*.h",
    "desktop/tests/**/*.sh", "desktop/tests/**/*.md",
    "desktop/packaging/**/*.py", "desktop/packaging/**/*.md", "desktop/packaging/**/*.sh",
    "desktop/packaging/linux/PORTABLE.txt", "desktop/packaging/windows/*.rc",
    "desktop/packaging/windows/*.nsi", "desktop/packaging/windows/*.manifest",
    "server/mcp/*.py", "server/mcp/README.md", "server/mcp/codex.example.toml",
    "server/recovery/*.py", "server/recovery/README.md",
    "server/updates/*.py", "server/updates/README.md",
    "server/receive.py", "server/test_receive.py", "server/README.md",
    "server/install.py", "server/systemd/*.service", "server/systemd/*.timer", "server/test_install.py",
    "tools/*.py", "tools/ReleaseSilk.java", "docs/*.md", "docs/*.svg", "docs/*.example.json",
]

def check_path(file):
    rel=file.relative_to(ROOT).as_posix()
    if file.is_symlink() or not file.is_file() or file.resolve()!=file:
        raise ValueError(f"Expected a regular source file without symlinks: {rel}")
    if file.name in {"ApiConfig.java","R.java","local.properties"}:
        raise ValueError(f"Generated file in source tree: {rel}")
    if "\\" in rel or not rel.isprintable():
        raise ValueError(f"Unsafe archive path: {rel!r}")

# Validate the manifest before history.current_version opens it.
check_path(ROOT/"android/AndroidManifest.xml")
version=current_version()[0]
installed_base(version or "")
NAME="YandexMusicBLD-"+version
PRIVATE_KEY=re.compile(rb"-----BEGIN (?:[A-Z0-9-]+ )*PRIVATE KEY")

def read_source(file):
    # Pin each directory while opening its child. A file replaced after
    # preflight must not redirect a read outside the checkout.
    flags=os.O_RDONLY|os.O_NOFOLLOW
    directory=os.open(ROOT,flags|os.O_DIRECTORY)
    try:
        for part in file.relative_to(ROOT).parts[:-1]:
            child=os.open(part,flags|os.O_DIRECTORY,dir_fd=directory)
            os.close(directory)
            directory=child
        fd=os.open(file.name,flags|os.O_NONBLOCK,dir_fd=directory)
    finally:
        os.close(directory)
    with os.fdopen(fd,"rb") as stream:
        if not stat.S_ISREG(os.fstat(fd).st_mode):
            raise ValueError(f"Not a regular source file: {file}")
        blob=stream.read()
    if PRIVATE_KEY.search(blob):
        raise ValueError(f"Private key in source file: {file}")
    return blob

def write_zip(out,files):
    with zipfile.ZipFile(out,"w",compression=zipfile.ZIP_DEFLATED,compresslevel=9) as z:
        def add(path,blob,mode=0o644):
            entry=zipfile.ZipInfo(NAME+"/"+path,(2026,1,1,0,0,0))
            entry.create_system=3
            entry.external_attr=(stat.S_IFREG|mode)<<16
            z.writestr(entry,blob,compress_type=zipfile.ZIP_DEFLATED,compresslevel=9)
        records=[]
        for file in files:
            blob=read_source(file)
            rel=file.relative_to(ROOT).as_posix()
            executable=file.suffix==".sh" or rel in {"tests/clang","tools/clang26.py","desktop/build.py","desktop/packaging/windows/link.py","server/updates/bld_updates.py"}
            add(rel,blob,0o755 if executable else 0o644)
            records.append(hashlib.sha256(blob).hexdigest()+"  "+rel)
        add("SOURCE-SHA256SUMS",("\n".join(records)+"\n").encode())

def archive(out):
    files={ROOT/rel for rel in COMMON}
    for pattern in GLOBS:files.update(ROOT.glob(pattern))
    files=sorted(files)
    for file in files:check_path(file)
    if out.is_symlink() or out.resolve() in files:
        raise ValueError(f"Unsafe archive destination: {out}")
    out.parent.mkdir(exist_ok=True,parents=True)
    # Keep a previous good archive until the replacement passes CRC checks.
    with tempfile.TemporaryDirectory(dir=out.parent,prefix=".source-") as work:
        staged=Path(work)/"source.zip"
        write_zip(staged,files)
        with zipfile.ZipFile(staged) as z:
            count=len(z.namelist())
            if count!=len(files)+1 or z.testzip() is not None:
                raise ValueError("Incomplete or corrupt source archive")
        size=staged.stat().st_size
        os.replace(staged,out)
    print(len(files),"source files,",count,"entries,",size,"bytes")

if __name__=="__main__":
    archive(Path(sys.argv[1]) if len(sys.argv)>1 else ROOT/"build"/(NAME+"-source.zip"))
