#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
dest=build/unit-logs
mkdir -p "$dest"
javac --release 11 -d "$dest" tests/LogTest.java android/java/{LogStore,TraceLine,LogEvent,LogExport}.java
java -cp "$dest" app.local.yandexmusicbld.LogTest
