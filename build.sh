#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
root=$PWD
: "$ANDROID_HOME" "$ANDROID_NDK_HOME"
bt=$ANDROID_HOME/build-tools/35.0.0
sdk=$ANDROID_HOME/platforms/android-35/android.jar
abi=arm64-v8a
triple=aarch64
mode=${1:-phone}
case "$mode" in
    phone|emulator|qa|qa-arm64) ;;
    *) echo "Use ./build.sh [phone|emulator|qa|qa-arm64]" >&2; exit 2 ;;
esac
unset BLOOD_CC
if [[ ${1:-} == emulator || ${1:-} == qa ]]; then
    abi=x86_64; triple=x86_64
    export XDG_CACHE_HOME=$root/build/emu-cache BLOOD_CC=$root/tests/clang
else
    export XDG_CACHE_HOME=${BLD_ARM_CACHE:-$root/build/arm-cache} BLOOD_CC=$root/tools/clang26.py
fi
o=$root/build/$abi
if [[ $mode == qa-arm64 ]];then o=$root/build/qa-$abi; fi
lib=$o/lib/$abi
mkdir -p "$lib" "$o"/{classes,gen,dex}
if [[ $abi == arm64-v8a ]];then (cd blood && blood check && blood test); fi
(cd blood && blood build --target android-arm64 --emit cdylib --emit-header "$o/bld.h" -o "$lib/libbld.so")
c=$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin
"$c/$triple-linux-android26-clang" -shared -fPIC -O2 -Wl,-z,max-page-size=16384 -Wl,--no-undefined -Wl,-soname,libgate.so -I"$o" android/bridge.c android/pulse.c android/flac.c -L"$lib" -lbld -o "$lib/libgate.so"
"$c/llvm-readelf" -h "$lib/libbld.so"|grep -i "$(if [[ $abi == arm64-v8a ]];then echo AArch64;else echo X86-64;fi)" || { file "$lib/libbld.so"; exit 1; }
"$bt/aapt2" compile --dir android/res -o "$o/res.zip"
receiver=()
if [[ -n ${BLD_DIAGNOSTICS_PAIR_FILE:-} ]]; then
    # Keep the operator's endpoint outside source archives. Never carry a
    # previous build's endpoint into an unconfigured APK.
    mkdir -p "$o/receiver/values"
    python3 tools/diagnostics_pair.py "$BLD_DIAGNOSTICS_PAIR_FILE" "$o/receiver/values/diagnostics.xml"
    "$bt/aapt2" compile "$o/receiver/values/diagnostics.xml" -o "$o/receiver.zip"
    receiver=(-R "$o/receiver.zip")
fi
manifest=android/AndroidManifest.xml
# Always link a fresh asset tree. Incremental builds must not retain retired
# artwork or include fixtures previously generated for another mode.
assets=$(mktemp -d "$o/link-assets.XXXXXXXX")
trap 'find "$assets" -depth -delete' EXIT
extra_sources=()
if [[ $mode == qa || $mode == qa-arm64 ]]; then
    manifest=$o/manifest/AndroidManifest.xml
    mkdir -p "$o/manifest"
    sed -e '/android.permission.INTERNET/d' -e 's/<application /<application android:testOnly="true" android:debuggable="true" /' \
        -e 's@</application>@<provider android:name=".Tones" android:authorities="app.local.yandexmusicbld.qa" android:exported="false"/></application><instrumentation android:name=".Smoke" android:targetPackage="app.local.yandexmusicbld"/>@' android/AndroidManifest.xml >"$manifest"
    extra_sources=(tests/java/*.java)
    fixtures=$o/test-assets
    mkdir -p "$fixtures"
    for extension in mp3 m4a flac;do
        if [[ ! -s $fixtures/test.$extension ]]; then
            ffmpeg -y -hide_banner -loglevel error -f lavfi -i 'sine=frequency=250:sample_rate=44100:duration=45' -af 'volume=0.005' -ac 2 "$fixtures/test.$extension"
        fi
        cp "$fixtures/test.$extension" "$assets/"
    done
    # New ffmpeg versions can otherwise produce 32-bit FLAC, which older
    # Android extractors cannot decode. Exercise both service bit depths.
    for bits in 16 24; do
        sample=s16
        if [[ $bits == 24 ]]; then sample=s32; fi
        ffmpeg -y -nostdin -loglevel error -f lavfi -i 'sine=frequency=445:sample_rate=44100:duration=12' \
            -af 'volume=0.005' -ac 2 -c:a flac -sample_fmt "$sample" -bits_per_raw_sample "$bits" \
            -strict experimental -movflags faststart -f mp4 "$assets/test.flac-mp4-$bits"
    done
fi
cp -R android/assets/. "$assets"
python3 tools/history.py "$assets/release-notes.txt"
"$bt/aapt2" link -I "$sdk" --manifest "$manifest" --java "$o/gen" -A "$assets" -o "$o/base.apk" "$o/res.zip" "${receiver[@]}"
find "$o/classes" -name '*.class' -delete
sources=(android/java/*.java)
if [[ $mode == qa || $mode == qa-arm64 ]]; then
    python3 tests/fixture-code.py "$o"
    mapfile -t sources < <(find android/java -name '*.java' ! -name Net.java)
    sources+=("$o/fixture/Net.java")
else
    python3 tools/client.py "$o/gen"
fi
python3 tools/deps.py > "$o/jars"
mapfile -t libs < "$o/jars"
classpath="$(paste -sd: "$o/jars")"
javac --release 11 -encoding UTF-8 -classpath "$sdk:$classpath" -d "$o/classes" "${sources[@]}" $(find "$o/gen" -name '*.java') "${extra_sources[@]}"
jar cf "$o/program.jar" -C "$o/classes" .
"$bt/d8" --min-api 26 --release --lib "$sdk" --output "$o/dex" "$o/program.jar" "${libs[@]}"
python3 - "$o" "$abi" <<'PY'
import sys,zipfile
from pathlib import Path
o=Path(sys.argv[1])
# Match aapt2's fixed timestamps. Local clocks and umask must not produce
# different APK signatures or patch inputs for identical binaries.
with zipfile.ZipFile(o/"base.apk","a") as z:
    def add(name,content,compressed=False):
        entry=zipfile.ZipInfo(name,(1980,1,1,0,0,0))
        entry.create_system=3
        entry.external_attr=0o100644<<16
        entry.compress_type=zipfile.ZIP_DEFLATED if compressed else zipfile.ZIP_STORED
        z.writestr(entry,content)
    add("META-INF/services/org.slf4j.spi.SLF4JServiceProvider",b"org.slf4j.nop.NOPServiceProvider\n")
    add("classes.dex",(o/"dex/classes.dex").read_bytes(),True)
    for name in ("libgate.so","libbld.so"):
        path=Path("lib")/sys.argv[2]/name
        add(path.as_posix(),(o/path).read_bytes())
PY
"$bt/zipalign" -P 16 -f 4 "$o/base.apk" "$o/aligned.apk"
sign=${BLD_SIGNING_DIR:-"$HOME/.local/share/yandexmusicbld-test"}
if [[ -n ${BLD_SIGNING_DIR:-} && ( ! -s "$sign/alpha.p12" || ! -s "$sign/pw" ) ]];then
    echo "Expected existing alpha.p12 and pw in BLD_SIGNING_DIR" >&2
    exit 3
fi
umask 077
mkdir -p "$sign"
if [[ ! -f $sign/alpha.p12 ]];then
    python3 -c 'import secrets;print(secrets.token_hex(32))' > "$sign/pw"
    keytool -genkeypair -storetype PKCS12 -keystore "$sign/alpha.p12" -storepass:file "$sign/pw" -alias bld-test -keyalg RSA -keysize 3072 -validity 3650 -dname "CN=YandexMusicBLD Local Test" >/dev/null
fi
apk="$o/YandexMusicBLD-$(python3 tools/history.py --version)-$abi.apk"
"$bt/apksigner" sign --ks "$sign/alpha.p12" --ks-pass file:"$sign/pw" --out "$apk" "$o/aligned.apk"
"$bt/apksigner" verify "$apk"
"$bt/zipalign" -c -P 16 4 "$apk"
ls -lh "$apk"

