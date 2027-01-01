#!/usr/bin/env bash
# Run in a new directory. No files in the caller's music library are accessed.
set -eu
dir="$(cd "$(dirname "$0")" && pwd)"
target="${1:-linux}"
out="${OUT:-$dir/../build/$target}"
out="$(cd "$out" && pwd)"
work="$(mktemp -d "${TMPDIR:-/tmp}/bld-audio.XXXXXXXX")"
trap 'rm -rf "$work"' EXIT
cd "$work"
bash "$dir/fixtures.sh"
case "$target" in
    linux)
        bash "$dir/output.sh" "$out/check"
        # The decoder test publishes chunks of synthetic tracks through the
        # real feed API. Four-second sections have distinct, known pitches.
        for fmt in mp3 flac; do
            args=()
            if [ "$fmt" = mp3 ]; then args=(-c:a libmp3lame -b:a 256k); fi
            ffmpeg -loglevel error -nostdin -filter_threads 1 -f lavfi \
                -i 'aevalsrc=sin(2*PI*t*(400+400*floor(t/4)))*0.4:s=48000:d=32' \
                -ac 2 -threads 1 "${args[@]}" "tone.$fmt"
        done
        timeout 10 "$out/stream" --file tone.mp3
        bash "$dir/output.sh" --stream timeout 45 "$out/stream" tone.mp3 tone.flac
        ;;
    windows)
        : "${WINEPREFIX:?Supply an isolated 64-bit Wine test prefix}"
        bash "$dir/output.sh" env -u TMPDIR "${WINE:-wine}" "$out/check.exe" ;;
    *) exit 1 ;;
esac
