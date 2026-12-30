#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
dest=build/unit-version-digits
mkdir -p "$dest"
javac --release 11 -d "$dest" tests/ReleaseDigitsTest.java android/java/ReleaseDigits.java
java -cp "$dest" app.local.yandexmusicbld.ReleaseDigitsTest
