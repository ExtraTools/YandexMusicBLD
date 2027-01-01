#!/usr/bin/env bash
# No service or account required. Work only inside a fresh temporary profile.
set -euo pipefail
umask 077
here=$(cd "$(dirname "$0")" && pwd)
src=$(cd "$here/../../src" && pwd)
work=$(mktemp -d)
trap 'rm -rf -- "$work"' EXIT
cd "$work"
# The Windows test uses the same fixtures, but calls the Win32 copy and
# append implementation. Use a disposable Wine prefix as in the audio tests.
case "${1:-linux}" in
  windows)
    : "${SDK:?Set SDK to an unpacked xwin SDK directory}"
    : "${WINEPREFIX:?Supply an isolated 64-bit Wine test prefix}"
    clang --target=x86_64-pc-windows-msvc -std=gnu17 -O1 -emit-llvm -D_CRT_SECURE_NO_WARNINGS \
        -ffunction-sections -fdata-sections -I"$src" -I"$src/service" \
        -idirafter "$SDK/crt/include" -idirafter "$SDK/sdk/include/ucrt" \
        -idirafter "$SDK/sdk/include/um" -idirafter "$SDK/sdk/include/shared" \
        -idirafter "$SDK/sdk/include/winrt" -c "$here/saved-library.c" -o test.bc
    # host.c is shared with the window and audio bindings. Discard the
    # unrelated entry points before COFF symbol resolution.
    opt -passes=internalize,globaldce -internalize-public-api-list=main test.bc -o save.bc
    clang --target=x86_64-pc-windows-msvc -c save.bc -o save.obj
    "${LLD_LINK:-lld-link}" /subsystem:console /opt:ref /opt:icf \
        "/libpath:$SDK/crt/lib/x86_64" "/libpath:$SDK/sdk/lib/um/x86_64" \
        "/libpath:$SDK/sdk/lib/ucrt/x86_64" save.obj kernel32.lib libcmt.lib \
        libvcruntime.lib libucrt.lib /out:saved-library.exe
    env -u TMPDIR "${WINE:-wine}" "$work/saved-library.exe"
    exit 0 ;;
  linux) ;;
  *) echo "Use linux or windows" >&2; exit 1 ;;
esac
clang -std=gnu17 -Wall -Wextra -Werror -Wno-unused-function -O1 -g \
   -ffunction-sections -fdata-sections -Wl,--gc-sections -I"$src" -I"$src/service" \
   "$here/saved-library.c" -o saved-library
./saved-library
