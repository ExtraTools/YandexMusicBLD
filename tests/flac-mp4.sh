#!/usr/bin/env bash
# Linux, JDK 11+, cc, ffmpeg. No credentials or Android SDK required.
set -euo pipefail
cd "$(dirname "$0")/.."
dest=$(mktemp -d "${TMPDIR:-/tmp}/bld-flac.XXXXXXXX")
trap 'rm -rf -- "$dest"' EXIT
jdk=${JAVA_HOME:-$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")")}
cat > "$dest/MediaDataSource.java" <<'JAVA'
package android.media;
import java.io.*;
public abstract class MediaDataSource implements Closeable {
    public abstract int readAt(long at,byte[] buf,int off,int size)throws IOException;
    public abstract long getSize()throws IOException;
}
JAVA
cc -std=c17 -O2 -Wall -Wextra -Werror -fPIC -shared -I"$jdk/include" -I"$jdk/include/linux" android/flac.c -o "$dest/flac.so"
javac --release 11 -d "$dest" "$dest/MediaDataSource.java" android/java/FlacMp4.java tests/FlacMp4Test.java
pcm() {
    ffmpeg -nostdin -loglevel error -xerror -i "$1" -map 0:a:0 -c:a pcm_s32le -f hash -hash sha256 -
}
compare_flac() {
    java -cp "$dest" app.local.yandexmusicbld.FlacMp4Test "$dest/flac.so" "$1" "$dest/audio.flac" "${@:2}"
    pcm "$1" > "$dest/input.hash"
    pcm "$dest/audio.flac" > "$dest/output.hash"
    cmp "$dest/input.hash" "$dest/output.hash"
}
for encoding in 16 24; do
    opts=(-sample_fmt s16 -movflags faststart)
    if [[ $encoding == 24 ]]; then opts=(-sample_fmt s32); fi
    # Interleave a second track to exercise discontiguous stsc/stco spans.
    ffmpeg -nostdin -v error -y -f lavfi -i 'sine=frequency=445:sample_rate=44100:duration=6' \
        -f lavfi -i 'sine=frequency=220:sample_rate=44100:duration=6' -map 0:a -map 1:a -ac 2 \
        -c:a flac "${opts[@]}" -bits_per_raw_sample "$encoding" -strict experimental "$dest/input.mp4"
    compare_flac "$dest/input.mp4" check-points
    echo "PASS: $encoding-bit FLAC, short reads, random seeks, truncation and identical decoded PCM"
done
for track in "$@"; do compare_flac "$track"; echo 'PASS: additional track'; done
