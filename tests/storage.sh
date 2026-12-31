#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
dest=build/unit
mkdir -p "$dest"
javac --release 11 -d "$dest" tests/{DownloadTest,RangeTest,RangeTrafficTest,RangeIntegrityTest,PrefetchNetworkTest,CacheTest,FontCheck,MediaRequestTest,WorkersTest,BodyTest,ProgressClockTest}.java android/java/{RangeFile,PrefetchNetwork,AudioHeader,DownloadFile,CacheFiles,TrackKey,FontContainer,MediaRequest,Workers,PendingEvents,BoundedBody,ProgressClock}.java
java -cp "$dest" app.local.yandexmusicbld.DownloadTest
java -cp "$dest" app.local.yandexmusicbld.RangeTest
java -cp "$dest" app.local.yandexmusicbld.RangeTrafficTest
java -cp "$dest" app.local.yandexmusicbld.RangeIntegrityTest
java -cp "$dest" app.local.yandexmusicbld.PrefetchNetworkTest
java -cp "$dest" app.local.yandexmusicbld.CacheTest
java -cp "$dest" app.local.yandexmusicbld.MediaRequestTest
java -cp "$dest" app.local.yandexmusicbld.WorkersTest
java -cp "$dest" app.local.yandexmusicbld.BodyTest
java -cp "$dest" app.local.yandexmusicbld.ProgressClockTest
java -cp "$dest" app.local.yandexmusicbld.FontCheck "$@"
