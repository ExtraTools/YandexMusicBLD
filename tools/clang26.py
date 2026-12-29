#!/usr/bin/env python3
"""Use the Android 8 linker ABI for the production ARM64 library.

The Blood 0.0.26 SDK emits Android 28 compiler and linker invocations. With
a default NDK 30 link this enables RELR entries unknown to Oreo's loader.
Select the lower API level on every NDK invocation, without modifying LLVM
IR or the target architecture. An APK check rejects incompatible headers.
"""
import os
import sys
from pathlib import Path

clang=Path(os.environ["ANDROID_NDK_HOME"])/"toolchains/llvm/prebuilt/linux-x86_64/bin/clang"
args=["--target=aarch64-unknown-linux-android26" if a=="--target=aarch64-unknown-linux-android28" else a
      for a in sys.argv[1:]]
os.execv(clang,[str(clang),*args])
