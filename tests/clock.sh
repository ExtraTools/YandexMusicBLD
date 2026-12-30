#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
dest=${CLOCK_TEST_DIR:-build/unit-clock}
mkdir -p "$dest"
javac --release 11 -d "$dest" tests/clock/*.java android/java/{PlayTiming,TraceLine}.java
java -cp "$dest" app.local.yandexmusicbld.PlayTimingTest
