#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
dest=$(mktemp -d "${TMPDIR:-/tmp}/bld-upload.XXXXXXXX")
trap 'rm -rf -- "$dest"' EXIT
javac --release 11 -d "$dest" tests/ReportUploadTest.java android/java/ReportUpload.java
java -Xmx32m -Djava.io.tmpdir="$dest" -cp "$dest" app.local.yandexmusicbld.ReportUploadTest
