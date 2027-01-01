#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
dest=$(mktemp -d "${TMPDIR:-/tmp}/bld-prefs.XXXXXXXX")
trap 'rm -rf -- "$dest"' EXIT
jar=${ANDROID_JAR:-${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}/platforms/android-35/android.jar}
javac --release 11 -cp "$jar" -d "$dest" tests/LargePreferencesTest.java android/java/{LargePreferences,PreferenceDefaults,TrackKey}.java
java -cp "$dest:$jar" app.local.yandexmusicbld.LargePreferencesTest
