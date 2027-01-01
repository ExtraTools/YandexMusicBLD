#!/usr/bin/env python3
"""Use our resources and static MSVC CRT with Blood 0.0.26 for Windows x64."""
import os
from pathlib import Path
import sys

cc = os.environ.get("BLD_CLANG", "clang")
args = sys.argv[1:]
if "--target=x86_64-pc-windows-msvc" in args and "-Wl,/MANIFEST:NO" in args:
    if not args[0].startswith("@"):
        raise SystemExit("Expected a Blood linker response file")
    rsp = Path(args[0][1:])
    lines = rsp.read_text().splitlines()
    embedded = [i for i, line in enumerate(lines) if line.rstrip('"').endswith("blood-embed.res")]
    if len(embedded) != 1:
        raise SystemExit("Expected one Blood default manifest and version resource")
    resource = Path(os.environ["BLD_WINDOWS_RES"]).resolve(strict=True)
    lines[embedded[0]] = f'"{resource}"'
    rsp.write_text("\n".join(lines)+"\n")
    if os.environ.get("BLD_DYNAMIC_CRT") != "1":
        args = [a for a in args if a not in ("-Wl,/NODEFAULTLIB:libcmt", "-lmsvcrt", "-lucrt", "-lvcruntime", "-fms-runtime-lib=dll")]
        args.extend(["-fms-runtime-lib=static", "-llibcmt", "-llibucrt", "-llibvcruntime"])
os.execvp(cc, [cc, *args])
