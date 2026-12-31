#!/usr/bin/env bash
# A/B operation counts on the host. Pass an unpacked, unmodified 0.1.1 source
# tree. Both runs use the same local fixtures. No APK, device or service.
set -euo pipefail
if [[ $# != 1 || ! -f $1/android/java/RangeFile.java ]]; then
    echo "Usage: $0 /path/to/0.1.1-source" >&2
    exit 2
fi
before=$(cd "$1" && pwd)
cd "$(dirname "$0")/.."
dest=$(mktemp -d "${TMPDIR:-/tmp}/bld-ab.XXXXXXXX")
trap 'rm -rf -- "$dest"' EXIT
for mode in baseline current; do
    echo "== $mode =="
    root=$PWD
    args=()
    if [[ $mode == baseline ]]; then root=$before;args=(--baseline "$before");fi
    out="$dest/$mode"
    mkdir -p "$out"
    javac --release 11 -encoding UTF-8 -d "$out" tests/{DownloadResumeBench,RangeTrafficTest}.java \
        "$root/tests/DownloadTest.java" "$root"/android/java/{DownloadFile,RangeFile,AudioHeader}.java
    java -Djava.io.tmpdir="$dest" -cp "$out" app.local.yandexmusicbld.RangeTrafficTest --measure
    java -Djava.io.tmpdir="$dest" -cp "$out" app.local.yandexmusicbld.DownloadResumeBench "$mode"
    for suite in stream-pipeline art-pipeline list-rows queue-pipeline; do
        bash "tests/$suite.sh" "${args[@]}"
    done
done
