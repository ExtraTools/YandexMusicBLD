#!/usr/bin/env bash
# Linux x86_64. Run from an isolated Wine prefix with no live sessions.
set -euo pipefail
here=$(cd "$(dirname "$0")" && pwd)
source_dir=$(cd "${1:?Use the desktop source directory as argument 1}/src/service" && pwd)
sdk=${SDK:?Set SDK to an xwin directory with crt and sdk subfolders}
: "${WINEPREFIX:?Set a dedicated test prefix}"
: "${WINELOADER:?Set WINELOADER to wine64}"
work=$(mktemp -d)
trap 'rm -rf -- "$work"' EXIT
cd "$work"
mkdir build runtime home
export HOME="$PWD/home"
export LIB="$sdk/crt/lib/x86_64;$sdk/sdk/lib/um/x86_64;$sdk/sdk/lib/ucrt/x86_64"
options=(--target=x86_64-pc-windows-msvc -O2 -fms-runtime-lib=static -DUNICODE -D_UNICODE -D_WIN32_WINNT=0x0A00
    -ffunction-sections -fdata-sections -DBLD_MONOLITHIC=1 -D_CRT_SECURE_NO_WARNINGS=1 -Wno-deprecated-declarations
    -isystem "$sdk/crt/include" -isystem "$sdk/sdk/include/ucrt" -isystem "$sdk/sdk/include/shared" -isystem "$sdk/sdk/include/um"
    -Wall -Wextra -Werror -I"$source_dir")
"${CC:-clang}" "${options[@]}" -fuse-ld=lld "$here/test.c" "$source_dir/abi.c" \
    -ladvapi32 -luser32 -lkernel32 -lcrypt32 -lbcrypt -lshell32 -lwinhttp -Xlinker /OPT:REF -o build/test.exe
export WINEDEBUG='-all,err+all' TMPDIR="$PWD/runtime"
unshare -rUn bash -ce 'ip link set lo up;exec dbus-run-session -- xvfb-run -a -n 289 -s "-screen 0 1280x800x24 -nolisten tcp" python3 -u "$1"' -- "$here/loopback.py"
