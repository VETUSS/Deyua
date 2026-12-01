#!/usr/bin/env bash
# build-android-engine.sh -- 用 Android NDK 交叉编译 Spektrafilm 引擎为 C ABI .so
#
# 产物: out/android/<abi>/spektrafilm_engine.so + engine 资源(vulkan/*.spv 平台中立)
# 用法: ./build-android-engine.sh [abi...]   默认 arm64-v8a x86_64
set -euo pipefail
here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
root="$(cd "$here/.." && pwd)"
up="$root/upstream"
deps="$up/build/deps"

NDK="${ANDROID_NDK_HOME:-${ANDROID_NDK_ROOT:-}}"
if [[ -z "$NDK" || ! -f "$NDK/build/cmake/android.toolchain.cmake" ]]; then
  # 尝试自动定位
  for cand in "$root"/*/android-ndk-* "$HOME"/android-ndk-* /opt/android-ndk-*; do
    if [[ -d "$cand" && -f "$cand/build/cmake/android.toolchain.cmake" ]]; then NDK="$cand"; break; fi
  done
fi
[[ -f "$NDK/build/cmake/android.toolchain.cmake" ]] || { echo "无法定位 NDK（设置 ANDROID_NDK_HOME）" >&2; exit 1; }
echo "NDK = $NDK"

# glslang 用 host 工具（SPIR-V 平台中立）
command -v glslangValidator >/dev/null || { echo "需要 host glslangValidator" >&2; exit 1; }
GLSLANG="$(command -v glslangValidator)"

abis="${*:-arm64-v8a x86_64}"
api="${ANDROID_PLATFORM_LEVEL:-24}"
for abi in $abis; do
  b="$root/build/android-$abi"
  echo "==== 交叉编译 $abi (API $api) ===="
  cmake -S "$up" -B "$b" -G Ninja \
    -DCMAKE_BUILD_TYPE=Release \
    -DCMAKE_TOOLCHAIN_FILE="$NDK/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI="$abi" -DANDROID_PLATFORM="android-$api" \
    -DANDROID_STL=c++_static \
    -DSPEKTRALAB_BUILD_NATIVE_RAW=ON \
    -DSPEKTRALAB_BUILD_TEST_DLL=ON \
    -DSPEKTRALAB_REQUIRE_VULKAN=ON \
    -DSPEKTRALAB_GLSLANG="$GLSLANG" \
    -DSPEKTRALAB_LIBRAW_SOURCE="$deps/LibRaw-0.22.2" \
    -DSPEKTRALAB_VULKAN_HEADERS="$deps/Vulkan-Headers/include" \
    2>&1 | tail -6
  ninja -C "$b" spektralab_engine_shared 2>&1 | tail -6

  out="$root/out/android/$abi"
  mkdir -p "$out"
  cp "$b/engine/spektrafilm_engine.so" "$out/"
  # 平台中立资源：SPIR-V + 胶片/相纸 profile + sRGB.icc
  cp -r "$b/engine/resources" "$out/engine"
  echo "-> $out/spektrafilm_engine.so ($(du -h "$out/spektrafilm_engine.so" | cut -f1))"
done
echo "完成"
