#!/usr/bin/env python3
"""Build a source-only ZIP from an explicit file set. No checkout data,
generated configuration, machine-local paths, keystores or APKs."""
import hashlib
from pathlib import Path
import stat
import sys
import zipfile

ROOT = Path(__file__).resolve().parents[1]
NAME = "YandexMusicBLD-0.1.0"
COMMON = [
    ".gitattributes", ".gitignore", "LICENSE", "announcement-v2.json", "build.sh", "README.md", "PARITY.md", "CHANGELOG.md",
    "docs/brand/cover.webp", "docs/brand/android.webp",
    "docs/brand/home.webp", "docs/brand/player.webp", "docs/brand/signal.webp", "docs/brand/release-0.1.0.webp",
    "docs/screens/home.png", "docs/screens/player.png", "docs/screens/signal.png",
    "android/AndroidManifest.xml", "android/bridge.c", "android/res/drawable/alpha.webp",
    "android/assets/Manrope.ttf", "android/assets/update-wave.png", "android/assets/update-digits.png", "android/assets/wave.agsl", "tools/paths.json", "tests/clang",
]
GLOBS = [
    "android/res/anim/*.xml", "android/res/drawable-nodpi/alpha_version.png", "android/res/drawable-nodpi/station_light.png",
    "android/java/*.java", "android/assets/*.txt", "android/res/values*/*.xml", "android/res/drawable/*.xml", "android/res/mipmap-anydpi-*/*.xml", "blood/*.blood",
    "tests/compare.html", "tests/*.py", "tests/*.sh", "tests/*.c", "tests/*.java", "tests/java/*.java",
    "tools/*.py", "docs/*.md", "docs/*.svg", "docs/*.example.json",
]

def archive(out):
    files={ROOT/rel for rel in COMMON}
    for pattern in GLOBS:files.update(ROOT.glob(pattern))
    out.parent.mkdir(exist_ok=True,parents=True)
    records=[]
    with zipfile.ZipFile(out,"w",compression=zipfile.ZIP_DEFLATED,compresslevel=9) as z:
        def add(path,blob,mode=0o644):
            entry=zipfile.ZipInfo(NAME+"/"+path,(2026,1,1,0,0,0))
            entry.create_system=3
            entry.external_attr=(stat.S_IFREG|mode)<<16
            z.writestr(entry,blob,compress_type=zipfile.ZIP_DEFLATED,compresslevel=9)
        for file in sorted(files):
            assert file.is_file() and not file.is_symlink() and file.resolve()==file, file
            assert file.name not in ("ApiConfig.java","R.java","local.properties"),file
            blob=file.read_bytes()
            assert b"-----BEGIN PRIVATE KEY" not in blob or file.name=="source.py"
            rel=file.relative_to(ROOT).as_posix()
            executable=file.suffix==".sh" or rel in {"tests/clang","tools/clang26.py"}
            add(rel,blob,0o755 if executable else 0o644)
            records.append(hashlib.sha256(blob).hexdigest()+"  "+rel)
        add("SOURCE-SHA256SUMS",("\n".join(records)+"\n").encode())
    with zipfile.ZipFile(out) as z:
        assert z.testzip() is None
        print(len(files),"source files,",len(z.namelist()),"entries,",out.stat().st_size,"bytes")

if __name__=="__main__":
    archive(Path(sys.argv[1]) if len(sys.argv)>1 else ROOT/"build"/(NAME+"-source.zip"))
