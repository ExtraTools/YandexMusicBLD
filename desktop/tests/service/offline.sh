#!/usr/bin/env bash
# Run after fixture-test.sh with the same isolated BLD_DEV_OUT.
set -euo pipefail
umask 077
. "$(dirname "$0")/../gui_service/dev-env.sh"
test -f "$TEST_OUT/.offline-bld"
l="$TEST_OUT/unit-blood"
test -f "$l/libbld.so"
work=$(mktemp -d "$TMPDIR/transport.XXXXXXXX")
trap 'rm -rf -- "$work"' EXIT
cd "$SOURCE/src/service"
clang -std=gnu17 -Wall -Wextra -Werror -Wno-unused-function -O1 -DBLD_TEST=1 -I. -I"$l" \
    "$SOURCE/tests/service/offline.c" abi.c media.c service.c storage.c transport.c platform_linux.c \
    -L"$l" -Wl,-rpath,"$l" -lbld -lcurl -lcrypto -ldl -lpthread -o "$work/offline"
cd "$work"
mkdir fixtures state
cp "$BLD_GUI_FILES/sound-0.flac" fixtures/tone.flac
cp "$BLD_GUI_FILES/sound-1.mp3" fixtures/tone.mp3
ffmpeg -v error -nostdin -threads 1 -filter_threads 1 -i "$BLD_GUI_FILES/cover-0.png" -frames:v 1 -threads 1 fixtures/test.jpg
for mode in front late; do
    flags=()
    if [ "$mode" = front ]; then flags=(-movflags faststart); fi
    ffmpeg -v error -nostdin -i fixtures/tone.flac -map 0:a:0 -c:a copy -strict experimental "${flags[@]}" "fixtures/$mode.mp4"
done
head -c -128 fixtures/front.mp4 > fixtures/short.mp4
export BLD_TEST_DIR="$work/state"
unshare -rUn ./offline
for file in fixtures/tone.flac front.flac late.flac; do
    ffmpeg -v error -xerror -nostdin -i "$file" -map 0:a:0 -c:a pcm_s32le -f hash -hash sha256 - > "$file.pcm"
done
cmp fixtures/tone.flac.pcm front.flac.pcm
cmp fixtures/tone.flac.pcm late.flac.pcm
test -z "$(find state -name '*.part' -print -quit)"
echo "PASS decoded PCM matches both indexes, no abandoned partial files"
