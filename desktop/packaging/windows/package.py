"""Build and validate a Windows portable ZIP and per-user NSIS installer."""
from pathlib import Path
import hashlib, re, struct, subprocess, sys, tempfile, zipfile
from PIL import Image

root=Path(__file__).resolve().parent
version,build=sys.argv[1:3]
stage,out,rc=map(lambda p:Path(p).resolve(),sys.argv[3:6])
if not re.fullmatch(r"(?:0|[1-9][0-9]{0,3})(?:\.(?:0|[1-9][0-9]{0,3})){2,3}",version) or not re.fullmatch(r"[0-9]+",build):
    raise SystemExit("Invalid version or build")
out.mkdir(parents=True,exist_ok=True)
exe="YandexMusicBLD.exe"
stem=f"YandexMusicBLD-{version}-Windows-x64"
portable=out/(stem+"-Portable.zip")
setup=out/(stem+"-Setup.exe")
def pe(path):
    d=path.read_bytes()
    if d[:2]!=b'MZ':raise ValueError(path)
    off=struct.unpack_from("<I",d,60)[0]
    if d[off:off+6]!=b'PE\0\0d\x86' or struct.unpack_from("<H",d,off+24)[0]!=523 or struct.unpack_from("<H",d,off+92)[0]!=2:
        raise ValueError(f"{path} is not a Windows x64 GUI executable")
    return d
app=pe(stage/exe)
for s in (exe,"OriginalFilename","ProductVersion",version,"ExtraTools"):
    if (s+"\0").encode("utf-16le") not in app:
        raise ValueError(f"Missing version resource {s}")
paths=[Path(exe)]
for name in ("assets","licenses"):
    files=sorted(p.relative_to(stage) for p in (stage/name).rglob("*") if p.is_file())
    if not files:raise ValueError(name)
    paths.extend(files)
for p in sorted(stage.glob("*.dll")):
    paths.append(Path(p.name))
for name in ("vcruntime140.dll","vcruntime140_1.dll","msvcp140.dll"):
    if name.encode() in app.lower() and name not in {p.name.lower() for p in paths}:
        raise ValueError(f"Missing app-local runtime {name}")
for p in paths:
    if (stage/p).is_symlink() or not (stage/p).resolve().is_relative_to(stage) or not re.fullmatch(r"[a-zA-Z0-9._+/ -]+",str(p)):
        raise ValueError(p)
if len(set(str(p).casefold() for p in paths))!=len(paths):raise ValueError("Windows name collision")
def win(p):return str(p).replace("/","\\")
dirs=sorted(set(d for p in paths for d in p.parents if d!=Path('.')))
def macro(name,entries):
    return [f"!macro {name} OP"]+['    !insertmacro ${OP} "'+win(p)+'"' for p in entries]+["!macroend"]
lines=macro("EachFile",paths)+macro("EachDir",dirs)+macro("ReverseDir",reversed(dirs))+["!macro Extract"]
for folder in [Path("."),*dirs]:
    tail="" if folder==Path(".") else "\\"+win(folder)
    lines.append('    SetOutPath "$2\\new'+tail+'"')
    lines.append('    IfErrors cleanup')
    for p in paths:
        if p.parent==folder:lines.append('    File "${STAGE}\\'+win(p)+'"')
lines.append("!macroend")
size=sum((stage/p).stat().st_size for p in paths)
with tempfile.TemporaryDirectory(prefix="nsis-",dir=out) as tmp:
    work=Path(tmp)
    (work/"files.nsh").write_text("\n".join(lines)+"\n")
    art=Image.new("RGB",(164,314),(18,18,20))
    with Image.open(rc/"bld.ico") as im:
        sun=im.convert("RGBA").resize((152,152),Image.Resampling.LANCZOS)
        art.paste(sun,(6,74),sun)
    art.save(work/"sun.bmp")
    numeric=version if version.count(".")==3 else version+".0"
    label={"0.2.0.1":"0.2.0 FIX","0.2.0.2":"0.2.0 FIX2"}.get(version,version)
    defines=dict(NUMERIC=numeric,DISPLAY=label,STAGE=stage,WORK=work,PACKAGE=setup,ICON=rc/"bld.ico",VERSION=version,BUILD=build,SIZE_KB=(size+1023)//1024)
    subprocess.run(["makensis","-V2","-INPUTCHARSET","UTF8",*[f"-D{k}={v}" for k,v in defines.items()],str(root/"installer.nsi")],check=True)
pe(setup)
with zipfile.ZipFile(portable,"w",zipfile.ZIP_DEFLATED,compresslevel=9) as z:
    for p in paths:z.write(stage/p,"YandexMusicBLD/"+p.as_posix())
with zipfile.ZipFile(portable) as z:
    if z.testzip() is not None:raise ValueError("ZIP checksum failure")
for p in (setup,portable):
    digest=hashlib.sha256(p.read_bytes()).hexdigest()
    p.with_suffix(p.suffix+".sha256").write_text(digest+"  "+p.name+"\n",encoding="ascii")
    print(p,p.stat().st_size,digest)
