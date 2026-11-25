# Deyva / Spektra Android 本地构建根目录

> `test/r148` 分支另附测试版完整源码与安装包，见 `test-builds/README.md`。
> 该分支不是 Release，`origin/main` 不受影响。

从 `C:/Users/Administrator/WorkBuddy/2026-11-03-00-39-14/deyva_src` + `C:/Android` 整体迁移而来。
所有源码、工具链、产物都在 D 盘，不再依赖 C 盘。

## 目录

| 路径 | 内容 | 大小 |
|---|---|---|
| `D:/xm/deyva_src/` | 项目源码（upstream 引擎 + android 壳） | ~800 MB |
| `D:/xm/deyva_src/build/` | CMake/Ninja 构建目录（每 ABI 一个，可随时删） | ~130 MB |
| `D:/xm/deyva_src/upstream/build/deps/` | LibRaw / Vulkan-Headers 依赖，**不要删** | 44 MB |
| `D:/xm/toolchain/ndk/android-ndk-r27c/` | Android NDK r27c | 2.3 GB |
| `D:/xm/toolchain/sdk/` | Android SDK（cmake 3.22.1 / build-tools 34.0.0 / platform-tools） | 320 MB |
| `D:/xm/toolchain/jdk17/` | Microsoft JDK 17（sdkmanager/apksigner 必需） | 303 MB |
| `D:/xm/toolchain/glslang/` | GLSL → SPIR-V 编译器 | 68 MB |
| `D:/xm/toolchain/cmdline-tools/` | sdkmanager | 147 MB |
| `D:/xm/work/` | 构建/打包脚本 + debug.keystore + 基础 APK | 30 MB |
| `D:/xm/out/` | 编译日志与出包产物 | — |

## 三条命令

```bash
# 1) 环境变量（每个新 shell 都要 source 一次）
source /d/xm/work/setenv.sh

# 2) 编译引擎（两个 ABI 各来一次；--clean 用于彻底重配）
bash /d/xm/work/build.sh arm64-v8a
bash /d/xm/work/build.sh x86_64
# 增量重编只会动改过的 .cpp，几秒钟

# 3) 出包（替换 .so → zipalign → 签名 → 校验 .so 对齐）
bash /d/xm/work/pack.sh v0.8.99-foo --require 0.1.0-deyva.893
# 产物：D:/xm/out/Deyva-v0.8.99-foo.apk
```

## 两个必须知道的坑

1. **`.so` 必须 ZIP_STORED + 4096 对齐**。manifest 是 `extractNativeLibs=false`，
   压缩或未对齐都会导致 `INSTALL_FAILED_INVALID_APK`。
   `repack.py` 负责 STORED，`pack.sh` 里的 `zipalign -p -f 4` 负责对齐，脚本末尾会自查。

2. **路径风格**。原生工具（cmake/ninja/java/apksigner/glslang）只认 `D:/xm/...`；
   `PATH` 里必须写 POSIX 形式的 `/d/xm/...`，因为 `D:/xm` 里的冒号会截断 PATH。
   `setenv.sh` 已经按这个规则分开了。

## 重新全量编译的注意点

`build\` 下的 CMake 缓存记录的是**绝对路径**。如果把项目再搬一次位置，
必须加 `--clean`（或直接删 `build\android-*`）重新 configure，否则 ninja 会找不到旧路径。

## 出包脚本演进

- `repack.py` —— 通用版，参数化 `--apk / --out / --arm / --x86 / --require / --forbid`
- `pack.sh`   —— 一条龙：repack → zipalign → apksigner → 对齐校验
- 基础包 `work\base\Deyva-v0.8.89-debug.apk`（原厂包，只换引擎 .so，不动 DEX）

## 改 Kotlin/Compose 界面时的出包路径（Gradle）

改 `deyva_src/android/app/src/main/java/...` 里的 UI 代码时，不要再走 `pack.sh`（那条路只换引擎 `.so`、
不动 DEX）。走 Gradle 全量编译：

```bash
source /d/xm/work/setenv.sh
export GRADLE_USER_HOME=/d/xm/toolchain/gradle-home   # 依赖缓存也留在 D 盘

cd /d/xm/deyva_src/android
/d/xm/toolchain/gradle/gradle-8.7/bin/gradle assembleDebug --offline
# 首次 3~4 分钟，改动后增量 35~45 秒
# 产物：app/build/outputs/apk/debug/app-debug.apk（AGP 已用 debug.keystore 签过）
```

要发出去的那个包，**必须重新 zipalign 再签**（AGP 出的包 `.so` 不一定 4096 对齐）：

```bash
source /d/xm/work/setenv.sh
cd /d/xm
cp deyva_src/android/app/build/outputs/apk/debug/app-debug.apk out/unsigned.apk
zipalign -p -f 4 out/unsigned.apk out/aligned.apk          # -p = .so 按 4KB 页对齐
apksigner.bat sign --ks work/debug.keystore --ks-pass pass:android --key-pass pass:android \
  --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled true \
  --out out/Deyva-v0.8.xx.apk out/aligned.apk
zipalign -c -p -v 4 out/Deyva-v0.8.xx.apk | grep '\.so'     # 每行都要 (OK)
apksigner.bat verify -v out/Deyva-v0.8.xx.apk             # Verifies + v2/v3 true
```

**顺序不能颠倒**：zipalign 必须放在 apksigner **之前**，签完再 zipalign 会把签名废掉。
另外 `.so` 是否对齐要看**数据偏移**（`zipalign -c -v` 打印的那些数字），不是本地头偏移 ——
直接用 `zipalign -c -p -v 4` 判断才准，`Verification succesful` 才是真的过。

### Gradle 相关的两个坑

1. **不要在 `deyva_src/android` 里用 `./gradlew`** —— 仓库没有 wrapper。用
   `/d/xm/toolchain/gradle/gradle-8.7/bin/gradle`，`GRADLE_USER_HOME` 指到 D 盘。
2. **AGP 会自己想去下 NDK 25.1**（默认值），会再吃掉 1G。`app/build.gradle.kts` 里已经写死
   `ndkVersion = "27.2.12479018"`，而这个目录是 `toolchain/ndk/android-ndk-r27c` 的 Junction，
   别删；换 NDK 版本时记得同步改这里和 Junction。

## 改 C++ 引擎（overscan / 渲染管线）时的出包路径

引擎 `.so` 是**预编译**的，`app/src/main/cpp/CMakeLists.txt` 只是 `IMPORTED` 它（只编
`jni_bridge` 和 `jni_raw`）。要改引擎代码，必须重编 `spektrafilm_engine.so`：

```bash
# 项目里已有配好的构建目录（android-24 / Release / SPEKTRALAB_BUILD_TEST_DLL=ON），
# 增量重编只要几秒~一分钟：
/d/xm/toolchain/sdk/cmake/3.22.1/bin/cmake.exe \
  --build /d/xm/deyva_src/build/android-arm64-v8a --target spektralab_engine_shared -j 8
/d/xm/toolchain/sdk/cmake/3.22.1/bin/cmake.exe \
  --build /d/xm/deyva_src/build/android-x86_64     --target spektralab_engine_shared -j 8

cp /d/xm/deyva_src/build/android-arm64-v8a/engine/spektrafilm_engine.so \
   /d/xm/deyva_src/android/app/src/main/jniLibs/arm64-v8a/
cp /d/xm/deyva_src/build/android-x86_64/engine/spektrafilm_engine.so \
   /d/xm/deyva_src/android/app/src/main/jniLibs/x86_64/
# 然后照上面的 Gradle 路径重打包（AGP 会自动 strip 出包）
```

要点：

- **着色器不在 `.so` 里**。SPIR-V 在 `app/src/main/assets/engine/`，由引擎按 `resourcesDir`
  运行时加载；只改 C++ 不用动它，改 `.comp` 才要重跑 glslang 并同步 assets。
- 产物名是 `spektrafilm_engine.so`（`PREFIX ""`），不是 `lib*.so`。
- 从零配置时（新机器）：
  `-DCMAKE_TOOLCHAIN_FILE=toolchain/ndk/android-ndk-r27c/build/cmake/android.toolchain.cmake
   -DANDROID_PLATFORM=android-24 -DSPEKTRALAB_BUILD_TEST_DLL=ON
   -DSPEKTRALAB_VULKAN_HEADERS=deyva_src/upstream/build/deps/Vulkan-Headers/include
   -DSPEKTRALAB_GLSLANG=toolchain/glslang/bin/glslang.exe`，源目录是 `deyva_src/upstream`
   （顶层那个 `CMakeLists.txt`，引擎目录自己没有 `project()`，单独 configure 会报错）。
- 验证「包里的引擎就是新编的」：比 `.text` 的 SHA-256（AGP 会 strip 掉调试信息，整包 hash 不可比）：
  `llvm-readelf -SW lib/arm64-v8a/spektrafilm_engine.so` 取 `.text` 的 offset/size 再切出来 hash。
- 同一份源码在两台机器/两个目录编出来，`.text` 长度相同但 hash 不同是正常的 ——
  assert 里的绝对路径字符串长度不同，`.rodata` 挪了位置，ADRP 页偏移跟着变。
