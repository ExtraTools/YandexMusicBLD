#!/usr/bin/env bash
# Run after build.py linux. Keep the rendering for optional visual inspection.
set -euo pipefail
cd "$(dirname "$0")/../.."
d="$BLD_OUT/linux"
dest=$(mktemp -d)
trap 'rm -rf -- "$dest"' EXIT
clang -std=gnu17 -O1 -g -Isrc -Ivendor -I"$d/libwebp-1.6.0" \
  tests/gui_service/render-test.c "$d"/obj/webp_*.o -ldl -lm -o "$dest/verify"
ffmpeg -v error -i "$d/dist/assets/bld_logo.png" -frames:v 1 -filter_threads 1 -vf 'format=rgb24' "$dest/cover.webp"
"$dest/verify" "$d/dist" "$d/runs.ppm" "$dest/cover.webp"
