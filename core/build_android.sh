#!/bin/sh
# Cross-build for the AYN Thor (arm64-v8a, Android 13 = API 33).
# Needs ANDROID_NDK_HOME pointing at an NDK (r26 or newer).
set -e
: "${ANDROID_NDK_HOME:?set ANDROID_NDK_HOME to your NDK folder}"
ABI="${ABI:-arm64-v8a}"
API="${API:-33}"
HERE="$(cd "$(dirname "$0")" && pwd)"
cmake -S "$HERE" -B "$HERE/build-android-$ABI" \
  -DCMAKE_TOOLCHAIN_FILE="$ANDROID_NDK_HOME/build/cmake/android.toolchain.cmake" \
  -DANDROID_ABI="$ABI" -DANDROID_PLATFORM="android-$API" -DCMAKE_BUILD_TYPE=Release
cmake --build "$HERE/build-android-$ABI" -j
echo "Built: $HERE/build-android-$ABI/libfreeintv_libretro.so and headless_runner"
