#!/usr/bin/env bash
# Run offline checks on the actual native archive supplied to Blood.
set -euo pipefail
desktop="$(cd "$(dirname "$0")/../.." && pwd)"
archive="$(realpath "${1:?Pass the path to pkg/lib/linux/libnative.a}")"
work="$(mktemp -d "${TMPDIR:-/tmp}/bld-linux.XXXXXXXX")"
trap 'python3 -c "import shutil,sys; shutil.rmtree(sys.argv[1])" "$work"' EXIT
cd "$work"
mkdir home data cache
export HOME="$work/home"
cat >service.c <<'C'
#include <stdio.h>
#include "bld_service.h"
int main(int argc,char **argv){
    if(argc!=3 || bld_create(NULL)) return 1;
    BldOptions opt={.data_dir=argv[1],.cache_dir=argv[2]};
    BldService *s=bld_create(&opt);
    if(!s || bld_http_status(s)!=0) return 1;
    bld_cancel(s);
    bld_destroy(s);
    puts("PASS bld_create, bld_http_status, bld_cancel, bld_destroy");
    return 0;
}
C
"${CC:-cc}" -std=gnu11 -I"$desktop/src/service" -Wl,--gc-sections service.c "$archive" \
    -l:libX11.so.6 -l:libcurl.so.4 -l:libcrypto.so.3 -lm -ldl -pthread -o check-service
env -i HOME="$HOME" LANG=C.UTF-8 PATH=/usr/bin:/bin ./check-service "$work/data" "$work/cache"
audio="$desktop/src/audio/tests"
"${CC:-cc}" -std=gnu11 -Wl,--gc-sections "$audio/check.c" "$archive" -lm -ldl -pthread -o check-audio
bash "$audio/fixtures.sh"
bash "$audio/output.sh" env -u LD_LIBRARY_PATH -u LD_PRELOAD -u PULSE_MODULE_PATH PATH=/usr/bin:/bin ./check-audio
