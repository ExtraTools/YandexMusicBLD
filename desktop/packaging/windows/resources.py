"""Generate the PE icon, metadata and DPI-aware Windows manifest."""
from pathlib import Path
from release_id import release_id
import subprocess
import sys
import shutil

root = Path(__file__).resolve().parent
version = sys.argv[1]
numeric = release_id(version).numeric
out = Path(sys.argv[3]).resolve()
out.mkdir(parents=True,exist_ok=True)
shutil.copyfile(sys.argv[2],out / "bld.ico")
(out / "app.manifest").write_text((root/"win32.manifest").read_text().replace("@VERSION@",numeric))
(out / "version.h").write_text('#define BLD_NUMERIC '+numeric.replace(".",",")+'\n#define BLD_TEXT "'+version+'"\n')
(out / "win32.rc").write_bytes((root/"win32.rc").read_bytes())
subprocess.run(["llvm-rc", "/c", "65001", "/fo", "app.res", "win32.rc"],cwd=out,check=True)
