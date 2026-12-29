#!/usr/bin/env bash
set -eu
cd "$(dirname "$0")/.."
abi=$(adb shell getprop ro.product.cpu.abi |tr -d '\r')
case "$abi" in
arm64-v8a) triple=aarch64;;
x86_64) triple=x86_64;;
*) exit 2;;
esac
o=build/$abi
"$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/linux-x86_64/bin/$triple-linux-android26-clang" -I"$o" tests/device.c -L"$o/lib/$abi" -lbld -o "$o/bld-check"
adb shell 'mkdir -p /data/local/tmp/bld-test'
adb push "$o/bld-check" "$o/lib/$abi/libbld.so" /data/local/tmp/bld-test/
adb shell 'cd /data/local/tmp/bld-test;chmod 700 bld-check; LD_LIBRARY_PATH=$PWD ./bld-check'
