#!/usr/bin/env bash
# build.sh <abi> [--clean]  -- cross-compile spektrafilm_engine.so for the given ABI
#   bash build.sh arm64-v8a             incremental (keeps the CMake cache)
#   bash build.sh arm64-v8a --clean     wipe the build dir first (needed after a path move)
set -euo pipefail
source /d/xm/work/setenv.sh
ABI="${1:-arm64-v8a}"
CLEAN="${2:-}"
UP='D:/xm/deyva_src/upstream'
B="D:/xm/deyva_src/build/android-${ABI}"
DEPS="$UP/build/deps"
NDK="$ANDROID_NDK_HOME"

echo "[build $ABI] UP=$UP"
if [ "$CLEAN" = "--clean" ]; then
  echo "[build $ABI] wiping $B"
  rm -rf "$B"
fi

cmake -S "$UP" -B "$B" -G Ninja \
  -DCMAKE_BUILD_TYPE=Release \
  -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" \
  -DANDROID_ABI="$ABI" -DANDROID_PLATFORM=android-24 \
  -DANDROID_STL=c++_static -DBUILD_TESTING=OFF \
  -DSPEKTRALAB_BUILD_NATIVE_RAW=ON -DSPEKTRALAB_BUILD_TEST_DLL=ON \
  -DSPEKTRALAB_BUILD_DESKTOP=OFF -DSPEKTRALAB_REQUIRE_VULKAN=ON \
  -DSPEKTRALAB_GLSLANG="$SPEKTRALAB_GLSLANG" \
  -DSPEKTRALAB_LIBRAW_SOURCE="$DEPS/LibRaw-0.22.2" \
  -DSPEKTRALAB_VULKAN_HEADERS="$DEPS/Vulkan-Headers/include"

ninja -C "$B" spektralab_engine_shared
ls -la "$B/engine/spektrafilm_engine.so"
