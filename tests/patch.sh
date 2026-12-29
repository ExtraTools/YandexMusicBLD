#!/usr/bin/env bash
set -euo pipefail
export PATH="$ANDROID_HOME/build-tools/35.0.0:$PATH"
cd "$(dirname "$0")/.."
old=${1:?pass a signed build N APK}
new=${2:?pass a signed build N+1 APK}
o=build/patch-test
mkdir -p "$o"
python3 tools/make-patch.py "$old" "$new" "$o/test.ympatch"
base=$(aapt dump badging "$old" | sed -n "s/.*versionCode='\([0-9]*\)'.*/\1/p")
javac --release 11 -d "$o" tests/PatchTest.java android/java/UpdatePatch.java
java -cp "$o" app.local.yandexmusicbld.PatchTest "$old" "$o/test.ympatch" "$new" "$base"
