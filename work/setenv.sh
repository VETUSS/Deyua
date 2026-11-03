#!/usr/bin/env bash
# setenv.sh -- Deyva Android NDK build environment (Windows / Git Bash)
# Root: D:/xm  (project + toolchain all live on D:, nothing on C:)
#
# NOTE: native Windows tools (sdkmanager/cmake/ninja/apksigner/glslang/java)
# do NOT understand POSIX /d/xm paths; use D:/xm Windows-style paths for them.
export XM_ROOT='D:/xm'
export JAVA_HOME="$XM_ROOT/toolchain/jdk17/jdk-17.0.13+11"
export ANDROID_HOME="$XM_ROOT/toolchain/sdk"
export ANDROID_SDK_ROOT="$ANDROID_HOME"
export ANDROID_NDK_HOME="$XM_ROOT/toolchain/ndk/android-ndk-r27c"
export ANDROID_NDK_ROOT="$ANDROID_NDK_HOME"
export SPEKTRALAB_GLSLANG="$XM_ROOT/toolchain/glslang/bin/glslang.exe"
# PATH must use POSIX /d/... form (a ':' inside D:/... breaks the colon-separated PATH).
# Arguments passed TO native tools (cmake/ninja/glslang/sdkmanager) still use D:/...
XM=/d/xm
export PATH="$XM/toolchain/jdk17/jdk-17.0.13+11/bin:$XM/toolchain/cmdline-tools/latest/bin:$XM/toolchain/ndk/android-ndk-r27c/prebuilt/windows-x86_64/bin:$XM/toolchain/sdk/cmake/3.22.1/bin:$XM/toolchain/sdk/build-tools/34.0.0:$XM/toolchain/sdk/platform-tools:$PATH"
echo "[setenv] root=$XM_ROOT"
echo "[setenv] JAVA_HOME=$JAVA_HOME"
echo "[setenv] ANDROID_HOME=$ANDROID_HOME"
echo "[setenv] ANDROID_NDK_HOME=$ANDROID_NDK_HOME"
echo "[setenv] glslang=$SPEKTRALAB_GLSLANG"
