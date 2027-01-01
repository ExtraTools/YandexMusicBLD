#!/usr/bin/env bash
# Build the two objects as a static library and link a small integration test.
# OUT=... bash tests/build.sh linux
# SDK=... OUT=... CC=clang AR=llvm-ar LLD_LINK=lld-link bash tests/build.sh windows
set -eu
src="$(cd "$(dirname "$0")/.." && pwd)"
target="${1:-linux}"
out="${OUT:-$src/build/$target}"
mkdir -p "$out"
flags=(-std=gnu11 -O2 -DNDEBUG -ffunction-sections -fdata-sections -fno-strict-aliasing)
case "$target" in
    linux) cc="${CC:-cc}"; ar="${AR:-ar}"; ext=o; lib=libpc_audio.a ;;
    windows)
        : "${SDK:?Set SDK to an unpacked xwin SDK directory}"
        cc="${CC:-clang}"; ar="${AR:-llvm-ar}"; ext=obj; lib=pc_audio.lib
        # Clang's own intrinsic headers must precede MSVC's.
        flags+=(--target=x86_64-pc-windows-msvc -D_CRT_SECURE_NO_WARNINGS
            -idirafter "$SDK/crt/include" -idirafter "$SDK/sdk/include/ucrt"
            -idirafter "$SDK/sdk/include/um" -idirafter "$SDK/sdk/include/shared"
            -idirafter "$SDK/sdk/include/winrt")
        ;;
    *) echo "Use linux or windows" >&2; exit 1 ;;
esac
for unit in pc_audio pc_probe tests/check; do
    "$cc" "${flags[@]}" -c "$src/$unit.c" -o "$out/${unit##*/}.$ext"
done
"$ar" rcs "$out/$lib" "$out/pc_audio.$ext" "$out/pc_probe.$ext"
if [ "$target" = linux ]; then
    "$cc" -Wl,--gc-sections -s "$out/check.o" "$out/$lib" -pthread -lm -ldl -o "$out/check"
    # Test drivers never enter libpc_audio.a or the desktop package.
    "$cc" "${flags[@]}" "$src/tests/stream.c" "$out/$lib" -pthread -lm -ldl -o "$out/stream"
else
    "${LLD_LINK:-lld-link}" /subsystem:console /opt:ref /opt:icf \
        "/libpath:$SDK/crt/lib/x86_64" "/libpath:$SDK/sdk/lib/um/x86_64" \
        "/libpath:$SDK/sdk/lib/ucrt/x86_64" "$out/check.obj" "$out/$lib" \
        kernel32.lib libcmt.lib libvcruntime.lib libucrt.lib "/out:$out/check.exe"
fi
