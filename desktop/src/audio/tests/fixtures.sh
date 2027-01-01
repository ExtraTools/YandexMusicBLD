#!/usr/bin/env bash
set -eu
ffmpeg -loglevel error -nostdin -y -f lavfi -i color=red:s=16x16 -frames:v 1 -threads 1 cover.png
for spec in '50 48000 wav pcm_s16le' '840 44100 mp3 libmp3lame' '9000 48000 flac flac' '50 44100 ogg libvorbis'; do
    read -r hz rate ext encoder <<<"$spec"
    args=()
    if [ "$ext" = mp3 ] || [ "$ext" = flac ]; then
        args=(-i cover.png -map 0:a -map 1:v -c:v copy -disposition:v attached_pic)
    fi
    ffmpeg -loglevel error -nostdin -y -f lavfi -i "sine=frequency=$hz:sample_rate=$rate:duration=2" \
        "${args[@]}" -c:a "$encoder" -ac 2 -threads 1 -metadata title="Мелодия 🎵" -metadata artist="Лето" "тест.$ext"
done
ffmpeg -loglevel error -nostdin -y -i тест.mp3 -i cover.png -map 0:a -map 1:v -c copy -disposition:v attached_pic -id3v2_version 3 v23.mp3
printf 'ID3\004\000\000\177\177\177\177' >bad.mp3
: >empty.wav
python3 - <<'PY'
from pathlib import Path
from struct import pack
b=Path("тест.mp3").read_bytes()
off=10+sum(x<<(7*i) for i,x in enumerate(reversed(b[6:10])))
def item(key,value,kind=0):
    return pack('<II',len(value),kind)+key+b'\0'+value
tags=(item(b'Title','Мелодия 🎵'.encode())+item(b'Artist','Лето'.encode())+
      item(b'Cover Art (Front)',b'cover.png\0'+Path('cover.png').read_bytes(),2))
Path("ape.mp3").write_bytes(b[off:]+tags+b'APETAGEX'+pack('<IIII8x',2000,len(tags)+32,3,0))
PY
