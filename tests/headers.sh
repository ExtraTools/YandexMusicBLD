#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
dest=build/unit
mkdir -p "$dest/audio"
javac --release 11 -d "$dest" tests/HeadersTest.java android/java/AudioHeader.java
cd "$dest/audio"
audio() { ffmpeg -y -nostdin -loglevel error -f lavfi -i "sine=frequency=250:sample_rate=44100:duration=1.5" -ac 2 "$@"; }
audio test.wav
audio test.mp3
audio test.flac
audio test.aac
audio -c:a aac test.m4a
audio -c:a flac -strict experimental test-flac.mp4
audio -c:a flac -strict experimental -movflags faststart test-fast.mp4
audio -c:a libvorbis test.ogg
audio -c:a libopus test.opus
java -cp .. app.local.yandexmusicbld.HeadersTest \
  test.wav=WAV=44100 test.mp3=MP3=44100 test.flac=FLAC=44100 test.aac=AAC=44100 test.m4a=AAC=44100 \
  test-flac.mp4=FLAC=44100 test-fast.mp4=FLAC=44100 test.ogg=OGG=44100 test.opus=OPUS=48000
