#!/usr/bin/env bash
# Real Linux journal/HTTPS code against server.receive, no network beyond lo.
set -euo pipefail
umask 077
here=$(cd "$(dirname "$0")" && pwd)
src=$(cd "$here/../../src" && pwd)
work=$(mktemp -d)
trap 'rm -rf -- "$work"' EXIT
cd "$work"
clang -std=gnu17 -Wall -Wextra -Werror -Wno-unused-function -O1 -g \
  -ffunction-sections -fdata-sections -Wl,--gc-sections -DBLD_MONOLITHIC=1 -I"$src" -I"$src/service" \
  "$here/journal.c" "$src"/{host,journal}.c "$src"/service/{service,abi}.c \
  -lcurl -lcrypto -ldl -lpthread -lz -o journal
unshare -rUn bash -ce 'ip link set lo up;exec python3 -B "$1"' -- "$here/diagnostics.py"
