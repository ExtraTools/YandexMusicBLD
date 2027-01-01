"""Generate the PE icon, metadata and DPI-aware Windows manifest."""
from pathlib import Path
import re
import subprocess
import sys
import shutil

root = Path(__file__).resolve().parent
version = sys.argv[1]
if not re.fullmatch(r"[0-9]{1,4}\.[0-9]{1,4}\.[0-9]{1,4}",version):
    raise SystemExit("Expected a version in x.y.z format")
out = Path(sys.argv[3]).resolve()
out.mkdir(parents=True,exist_ok=True)
shutil.copyfile(sys.argv[2],out / "bld.ico")
(out / "app.manifest").write_text((root/"win32.manifest").read_text().replace("@VERSION@",version+".0"))
(out / "version.h").write_text('#define BLD_NUMERIC '+version.replace(".",",")+',0\n#define BLD_TEXT "'+version+'"\n')
(out / "win32.rc").write_bytes((root/"win32.rc").read_bytes())
subprocess.run(["llvm-rc", "/c", "65001", "/fo", "app.res", "win32.rc"],cwd=out,check=True)
