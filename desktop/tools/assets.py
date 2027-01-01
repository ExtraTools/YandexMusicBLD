#!/usr/bin/env python3
"""Stage resources from the same artwork as the phone build. No downloads."""
from pathlib import Path
from subprocess import run
from shutil import copyfile
from concurrent.futures import ThreadPoolExecutor
import os,sys
root=Path(__file__).resolve().parents[1]
android=root.parent/"android"/"assets"
source=root/"assets"
dest=Path(sys.argv[1]).resolve()
assets=dest/"assets"
lic=dest/"licenses"
for item in [assets/"icons",assets/"digits",lic]: item.mkdir(parents=True,exist_ok=True)
def fresh(path,*sources):
    return path.is_file() and all(path.stat().st_mtime_ns>i.stat().st_mtime_ns for i in sources)
def copy(src,dst):
    if not fresh(dst,src): copyfile(src,dst)
for name in ["bld_logo.png","bld_sun.png"]: copy(source/name,assets/name)
copy(source/"fallback.ufz",assets/"fallback.ufz")
copy(source/"OFL-Unifont.txt",lic/"OFL-Unifont.txt")
copy(source/"update-silk.png",assets/"silk.png")
for n in ["OFL.txt","Blood-notices.txt","LICENSE-Blood.txt","GPL-3.0.txt","UNICODE-LICENSE.txt"]: copy(android/n,lic/n)
copy(root/"vendor"/"LICENSE",lic/"stb.txt")
for n in (500,700,800):
    original=android/"Manrope.ttf"
    out=assets/f"Manrope-{n}.ttf"
    if not fresh(out,original,Path(__file__)):
        from fontTools.ttLib import TTFont
        from fontTools.varLib.instancer import instantiateVariableFont
        font=instantiateVariableFont(TTFont(original,recalcTimestamp=False),{"wght":n},updateFontNames=True)
        assert font["OS/2"].usWeightClass==n and {0x41,0x429,0x451}<=set(font.getBestCmap())
        font.recalcTimestamp=False
        font.save(out)
icons=root/"tools"/"icons.c"
exe=dest.parent/"svg-tool"
if not fresh(exe,icons):
    run([os.environ.get("HOST_CC","cc"),str(icons),"-o",str(exe),"-l:librsvg-2.so.2","-l:libcairo.so.2","-l:libgobject-2.0.so.0"],check=True)
args=[]
for svg in sorted((source/"icons").glob("*.svg")):
    out=assets/"icons"/(svg.stem+".png")
    if not fresh(out,svg,exe): args.extend([str(svg),str(out)])
if args: run([str(exe)]+args,check=True)
def digit(image):
    prefix="" if image.stem in ("alpha-star","dot") else image.parent.name+"-"
    out=assets/"digits"/(prefix+image.stem+".png")
    if not fresh(out,image,Path(__file__)):
        run(["ffmpeg","-v","error","-nostdin","-y","-threads","1","-i",str(image),"-frames:v","1","-filter_threads","1","-vf","scale=-1:176:flags=lanczos,format=rgba","-compression_level","9","-threads","1",str(out)],check=True)
with ThreadPoolExecutor(max_workers=2) as pool:
    list(pool.map(digit,sorted((android/"update").glob("*/*.webp"))))
