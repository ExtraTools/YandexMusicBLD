#!/bin/sh
# Blood 0.0.26 enables DT_RELR on Linux. Override just that flag to retain
# PIE, RELRO and immediate binding on targets predating glibc 2.36.
set -eu
for arg do
    if [ "$arg" = "-Wl,-z,pack-relative-relocs" ]; then
        set -- "$@" -Wl,-z,nopack-relative-relocs
        break
    fi
done
exec "${BLD_CLANG:-clang}" "$@"
