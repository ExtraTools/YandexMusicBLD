#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
dest=build/pulse
mkdir -p "$dest/host"
jdk=${JAVA_HOME:-$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")")}
cc -O2 -Wall -Wextra -Werror -fPIC -shared -I"$jdk/include" -I"$jdk/include/linux" android/pulse.c -o "$dest/host/libgate.so"
javac --release 11 -d "$dest" tests/{PulseSpectrumTest,PulseFieldTest,FramePacerTest}.java android/java/{PulseSpectrum,PulseField,PulseMotion,FramePacer}.java
for suite in PulseSpectrumTest PulseFieldTest FramePacerTest; do
    java -Djava.library.path="$dest/host" -cp "$dest" "app.local.yandexmusicbld.$suite"
done
