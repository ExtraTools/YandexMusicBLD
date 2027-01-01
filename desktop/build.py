#!/usr/bin/env python3
"""Build a native Blood executable from the shared BLD modules + desktop UI."""
import argparse,hashlib,os,re,shutil,subprocess,sys
from concurrent.futures import ThreadPoolExecutor
from pathlib import Path
here=Path(__file__).resolve().parent
os.chdir(here)
cli=argparse.ArgumentParser()
cli.add_argument("target",choices=["linux","windows"])
cli.add_argument("--check",action="store_true")
cli.add_argument("--test",action="store_true")
cli.add_argument("--native",action="store_true",help="Compile adapters only")
cli.add_argument("--dev",action="store_true")
cli.add_argument("--skip-assets",action="store_true")
args=cli.parse_args()
target=args.target
win=target=="windows"
build=Path(os.environ.get("BLD_OUT",here.parent/"build"/"desktop")).resolve()/target
pkg=build/"pkg";obj=build/"obj";dist=build/"dist"
lib=pkg/"lib"/target
for directory in (pkg,obj,lib,dist):directory.mkdir(parents=True,exist_ok=True)
env=os.environ.copy()
env.setdefault("BLOOD_CPU","generic")
env.setdefault("BLOOD_JOBS","2")
env.setdefault("RS_ROOT",str(here.parent.parent/"YandereMusic"))
def run(cmd,cwd=here):
    try:subprocess.run(cmd,cwd=cwd,check=True,env=env)
    except subprocess.CalledProcessError as e:raise SystemExit(e.returncode)
def put(path,text):
    if not path.exists() or path.read_text()!=text:path.write_text(text)
def insert_once(text,anchor,replacement):
    if text.count(anchor)!=1:raise RuntimeError("Review core ABI near "+anchor)
    return text.replace(anchor,replacement)
sources={p.name:p for d in [here.parent/"blood",here/"blood"] for p in d.glob("*.blood")}
for old in pkg.glob("*.blood"):
    if old.name not in sources:old.unlink()
for name,src in sources.items():
    text=src.read_text()
    if win and name=="package.blood":
        # Blood requires SemVer for its temporary Windows VERSIONINFO. Only
        # the staged manifest gets +N. link.py embeds our full x.y.z.N PE resource.
        text=re.sub(r'(?m)^([ \t]*version:[ \t]*"[0-9]+\.[0-9]+\.[0-9]+)\.([0-9]+)"',r'\1+\2"',text,count=1)
    if name=="main.blood":
        anchor='        "request" => plan(s),'
        text=insert_once(text,anchor,'        "pc.read" => pcRead(mut s),\n        "pc.ids" => pcIds(s),\n'+anchor)
    if name=="catalog.blood":
        anchor='fn readCatalog(kind:str, data:[u8]) -> str fails { std.json.Bad } {'
        text=insert_once(text,anchor,anchor+'\n    if kind.starts_with("pc.") { return pcProjection(kind,data) }')
        anchor='        let info = v.field("downloadInfo")?'
        assert text.count(anchor)==1
        text=text.replace(anchor,anchor+"""
        let protocol=stringField(info,"transport")
        if (protocol!="" && protocol!="raw") || stringField(info,"key")!="" || (info.bool_or("encrypted",false) ?? true) { return "" }""")
    put(pkg/name,text)
if args.check:
    run(["blood","check"],cwd=pkg)
    sys.exit(0)
cc=env.get("CC","clang")
flags=["-std=gnu11","-O2","-DNDEBUG","-ffunction-sections","-fdata-sections","-fno-strict-aliasing","-fno-math-errno",
       "-Ivendor","-Isrc","-Isrc/audio","-Isrc/service","-DBLD_MONOLITHIC=1"]
if win:
    sdk=Path(os.environ["SDK"])
    flags+=["--target=x86_64-pc-windows-msvc","-fms-runtime-lib=static","-DUNICODE","-D_UNICODE",
            "-D_WIN32_WINNT=0x0A00","-D_CRT_SECURE_NO_WARNINGS=1"]
    for folder in ("crt/include","sdk/include/ucrt","sdk/include/shared","sdk/include/um"):
        flags+=["-idirafter",str(sdk/folder)]
    env["LIB"]=";".join(str(sdk/s) for s in ["crt/lib/x86_64","sdk/lib/um/x86_64","sdk/lib/ucrt/x86_64"])
else:
    flags+=["-fPIC","-pthread",*os.environ.get("BLD_X11_CFLAGS","").split()]
files=[p for p in sorted(Path("src").glob("*.c")) if p.name!=("x11.c" if win else "win32.c")]
files+=sorted(Path("src/audio").glob("*.c"))
files += [p for p in sorted(Path("src/service").glob("*.c")) if p.name!=("platform_linux.c" if win else "platform_windows.c")]
def digest(path):
    return hashlib.sha256(path.read_bytes()).digest()
fingerprint=hashlib.sha256(repr([cc,flags]).encode())
def headers(source):
    if source.parent.name=="audio":
        return [*Path("src/audio").rglob("*.h"), *Path("src/audio/third_party").glob("*.c")]
    if source.parent.name=="service":
        return list(Path("src/service").glob("*.h"))
    return [*Path("src").glob("*.h"), *Path("src/audio").glob("*.h"), *Path("src/service").glob("*.h"), *Path("vendor").glob("*.h")]
def compile_c(source):
    out=obj/(source.stem+(".obj" if win else ".o"))
    state=out.with_suffix(".stamp")
    key=fingerprint.hexdigest()+digest(source).hex()+hashlib.sha256(b"".join(digest(p) for p in sorted(headers(source)))).hexdigest()
    if not out.exists() or not state.exists() or state.read_text()!=key:
        run([cc,*flags,"-c",str(source),"-o",str(out)])
        put(state,key)
    return out
with ThreadPoolExecutor(max_workers=2) as pool:
    objects=list(pool.map(compile_c,files))
keys=obj/("bld_keys.obj" if win else "bld_keys.o")
run([sys.executable,"tools/keys.py",cc,*flags,"-o",str(keys)])
objects.append(keys)
archive=lib/("native.lib" if win else "libnative.a")
tmp=archive.with_suffix(archive.suffix+".tmp")
if tmp.exists():tmp.unlink()
run(["llvm-ar","rcs",str(tmp),*map(str,objects)])
if not archive.exists() or digest(archive)!=digest(tmp):tmp.replace(archive)
else:tmp.unlink()
if args.native:sys.exit(0)
if args.test:
    run(["blood","test"],cwd=pkg)
    sys.exit(0)
if not args.skip_assets:
    run([sys.executable,"tools/assets.py",str(dist)])
    shutil.copyfile("src/audio/THIRD_PARTY.audio.txt",dist/"licenses"/"THIRD_PARTY.audio.txt")
binpath=dist/("YandexMusicBLD.exe" if win else "yamusic-bld")
cmd=["blood","build","--offline"]
if win:
    res=build/"rc";res.mkdir(exist_ok=True)
    run([sys.executable,"packaging/windows/resources.py","0.2.0.1",str(here/"assets"/"bld.ico"),str(res)])
    env["BLOOD_CC"]=env["BLOOD_RELEASE_CC"]=str(here/"packaging/windows/link.py")
    env["BLD_WINDOWS_RES"]=str(res/"app.res")
    env["BLD_CLANG"]=shutil.which(cc)
    cmd+=["--target","x86_64-pc-windows-msvc"]
else:
    env["BLOOD_CC"]=env["BLOOD_RELEASE_CC"]=str(here/"packaging/linux/link.sh")
    env["BLD_CLANG"]=shutil.which(cc)
cmd+=["--opt","1" if args.dev else "s","-o",str(binpath)]
run(cmd,cwd=pkg)
if not win and not args.dev:run(["strip","--strip-unneeded",str(binpath)])
print(binpath, binpath.stat().st_size, "bytes")
