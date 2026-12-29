#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
dest=build/unit
mkdir -p "$dest"
javac --release 11 -d "$dest" tests/{DownloadTest,RangeTest,CacheTest,FontCheck}.java android/java/{RangeFile,AudioHeader,DownloadFile,CacheFiles,TrackKey,FontContainer}.java
java -cp "$dest" app.local.yandexmusicbld.DownloadTest
java -cp "$dest" app.local.yandexmusicbld.RangeTest
java -cp "$dest" app.local.yandexmusicbld.CacheTest
java -cp "$dest" app.local.yandexmusicbld.FontCheck "$@"
