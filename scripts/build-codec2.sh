#!/usr/bin/env bash
# SPDX-License-Identifier: MIT
# Copyright (c) 2026 johnmeissner (rf-atak-plugin)
#
# Builds Codec2 (LGPL-2.1, https://github.com/drowe67/codec2) for the plugins, from its pinned release.
#
#   scripts/build-codec2.sh android OUT   static libcodec2.a per ABI for the ATAK plugin's JNI library
#                                         (needs ANDROID_NDK_HOME or ANDROID_NDK_ROOT, a host C compiler, cmake)
#   scripts/build-codec2.sh mingw OUT     libcodec2.dll for the WinTAK plugin (in an MSYS2 MINGW64 shell)
set -euo pipefail

CODEC2_TAG=1.2.0
CODEC2_URL=https://github.com/drowe67/codec2
what=${1:?android or mingw}
out=$(mkdir -p "${2:?output directory}" && cd "$2" && pwd)
work=${CODEC2_WORK:-$PWD/build/codec2}
src=$work/src
mkdir -p "$work"
if [ ! -f "$src/CMakeLists.txt" ]; then
  git clone --quiet --depth 1 --branch "$CODEC2_TAG" "$CODEC2_URL" "$src"
fi

case $what in
  android)
    ndk=${ANDROID_NDK_HOME:-${ANDROID_NDK_ROOT:-${ANDROID_NDK_LATEST_HOME:-}}}
    [ -n "$ndk" ] && [ -f "$ndk/build/cmake/android.toolchain.cmake" ] || { echo "no NDK (set ANDROID_NDK_HOME)" >&2; exit 1; }
    for abi in ${CODEC2_ABIS:-arm64-v8a armeabi-v7a x86_64}; do
      b=$work/android-$abi
      cmake -S "$src" -B "$b" -DCMAKE_TOOLCHAIN_FILE="$ndk/build/cmake/android.toolchain.cmake" \
        -DANDROID_ABI="$abi" -DANDROID_PLATFORM=android-26 -DCMAKE_BUILD_TYPE=Release \
        -DBUILD_SHARED_LIBS=OFF -DCMAKE_POSITION_INDEPENDENT_CODE=ON -DUNITTEST=OFF -DLPCNET=OFF >/dev/null
      cmake --build "$b" --target codec2 -j"$(nproc)"
      mkdir -p "$out/$abi/lib" "$out/$abi/include/codec2"
      cp "$b/src/libcodec2.a" "$out/$abi/lib/"
      cp "$src"/src/*.h "$out/$abi/include/codec2/"
      cp "$b/codec2/version.h" "$out/$abi/include/codec2/"
      echo "codec2 $CODEC2_TAG for $abi: $(du -h "$out/$abi/lib/libcodec2.a" | cut -f1)"
    done
    ;;
  mingw)
    b=$work/mingw
    cmake -S "$src" -B "$b" -G "MSYS Makefiles" -DCMAKE_BUILD_TYPE=Release -DBUILD_SHARED_LIBS=ON -DUNITTEST=OFF \
      -DLPCNET=OFF -DCMAKE_SHARED_LINKER_FLAGS="-static-libgcc -static" >/dev/null
    cmake --build "$b" --target codec2 -j"$(nproc)"
    dll=$(find "$b" -name 'libcodec2*.dll' | head -1)
    [ -n "$dll" ] || { echo "no libcodec2.dll built" >&2; exit 1; }
    cp "$dll" "$out/libcodec2.dll"
    echo "codec2 $CODEC2_TAG: $out/libcodec2.dll"
    if command -v objdump >/dev/null; then
      echo "imports:"; objdump -p "$out/libcodec2.dll" | sed -n 's/^\s*DLL Name: /  /p'
    fi
    ;;
  *) echo "android or mingw" >&2; exit 2 ;;
esac
cp "$src/COPYING" "$out/CODEC2-LICENSE.txt"
