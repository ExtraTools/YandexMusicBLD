#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
: "${ANDROID_SERIAL:?use an isolated test emulator}"
[[ "$ANDROID_SERIAL" == emulator-* ]] && [[ $(adb shell getprop ro.product.cpu.abi |tr -d '\r') == x86_64 ]] || exit 2
if adb shell wm size | grep -q '^Override'; then
    echo "The test won't change an existing size override." >&2
    exit 3
fi
[[ $(adb shell wm density |tr -d '\r') == 'Physical density: 320' ]] || { echo 'Run on a clean 320dpi AVD' >&2;exit 4; }
trap 'adb shell wm size reset' EXIT
adb shell wm size 640x1136
SCREENS_DIR=small bash tests/visual.sh "$@"
cp build/visual-report.txt build/small-report.txt

