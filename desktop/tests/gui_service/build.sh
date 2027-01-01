#!/usr/bin/env bash
set -eu
umask 077
. "$(dirname "$0")/dev-env.sh"
mkdir -p "$(dirname "$TEST_OUT")"
TEMP_PARENT=$(dirname "$TEST_OUT")
TMPDIR=$TEMP_PARENT python3 "$HERE/prepare.py" "$SOURCE" "$TEST_OUT" "$@"
mkdir -p "$HOME" "$TMPDIR" "$XDG_CACHE_HOME" "$XDG_CONFIG_HOME" "$XDG_DATA_HOME" "$XDG_STATE_HOME"
cd "$TEST_OUT/source/desktop"
nice -n 12 python3 build.py linux --dev --skip-assets
nm -D --undefined-only "$DIST/bld-gui-tests-only" >"$TEST_OUT/imports.txt"
if grep -Eq 'curl_easy_perform|curl_multi_perform|secret_password_store' "$TEST_OUT/imports.txt";then echo 'Unexpected production backend';exit 1;fi
