#!/usr/bin/env bash
set -eu
umask 077
. "$(dirname "$0")/dev-env.sh"
test -f "$TEST_OUT/.offline-bld"
mkdir -p "$HOME" "$TMPDIR" "$XDG_CACHE_HOME" "$XDG_CONFIG_HOME" "$XDG_DATA_HOME" "$XDG_STATE_HOME"
cd "$TEST_OUT/source/desktop/src/service"
l="$TEST_OUT/unit-blood"
mkdir -p "$l/source"
for file in "$TEST_OUT/source/blood/"*.blood; do
    name=${file##*/}
    if [ "$name" = package.blood ];then
        cp "$file" "$l/source/"
    else
        cp "$TEST_OUT/build/linux/pkg/$name" "$l/source/"
    fi
done
cp "$TEST_OUT/build/linux/pkg/pc.blood" "$l/source/"
(cd "$l/source"; blood build --offline --emit cdylib --emit-header "$l/bld.h" -o "$l/libbld.so")
clang -std=gnu17 -Wall -Wextra -Werror -Wno-unused-function -O1 -DBLD_TEST=1 -DBLD_GUI_FIXTURE=1 -I. -I"$l" "$HERE/fixture-test.c" abi.c media.c service.c storage.c transport.c platform_linux.c fixture_backend.c -L"$l" -Wl,-rpath,"$l" -lbld -lcurl -lcrypto -ldl -lpthread -o "$TEST_OUT/fixture-test"
dir=$(mktemp -d "$TMPDIR/test.XXXXXX")
"$TEST_OUT/fixture-test" "$dir"
