# REPO_MAP — SpektraLab 上游源码审查（Android 移植用）

审查时间：2026-10-28
上游：JamesQiu2005/SpektraLab @ main（GPL-3.0），clone 于 spektra-android/upstream/

## 仓库结构
| 目录 | 内容 |
|---|---|
| engine/ | **跨平台渲染引擎**（C++20，非 macOS 专属）：src/core + src/pipeline + src/gpu/vulkan_gpu.cpp + src/shaders/vulkan/*.comp |
| engine/host/ | spektralab-host 进程（framed JSON 协议，Tauri 桌面端通信层；Android 可不复用，直接走 C ABI） |
| desktop/ | Tauri 桌面壳（Windows/Linux 桌面 UI） |
| windows_UI/ | Qt/QML Windows UI（非必须） |
| modern_UI/ | macOS SwiftUI 界面（UI 功能清单来源） |
| PRD/ | 产品需求文档 |
| license/ | GPL-3.0、CC BY-SA 4.0 等许可文本 |

## 引擎模块（engine/）
- spektralab_core（STATIC）：src/core/*，纯 C++ 便携（colour/cam16/curves/spectral/printing/params/json…）
- spektralab_pipeline（OBJECT）：src/pipeline/engine.cpp pipeline.cpp blur.cpp scene_latitude.cpp；Apple 分支加 overscan.cpp，非 Apple 用 overscan_port.cpp；contrast_mask.cpp 两端共用（r34 起 GCD 换成 parallel_for.hpp）
- spektralab_engine（STATIC）：core + pipeline + src/gpu/vulkan_gpu.cpp + volk
- **spektralab_engine_shared（SHARED，输出名 spektrafilm_engine）**：C ABI 共享库 ← Android 交叉编译目标
- 资源：resources/（28+ 胶片/相纸 profile、print LUTs、sRGB.icc）+ SPIR-V（vulkan/*.spv，glslang 构建期编译、平台中立）
- 测试：ctest（spk_vulkan_smoke/_pointwise/_resample/_transfer/_geometry/_lut_di/_raw_*）+ tests/host_smoke.py

## 依赖（engine/setup-deps.sh 拉取，全部 pin 且可再分发）
| 依赖 | 版本 | 许可 | 用途 |
|---|---|---|---|
| LibRaw | 0.22.2 | LGPL-2.1 | RAW 解码（编入引擎） |
| Vulkan-Headers | vulkan-sdk-1.4.341.0 | Apache-2.0 OR MIT | 编译期头 |
| volk | third_party/volk | MIT | 运行时加载 libvulkan |
| stb (image/write/truetype) | vendored | 公有域/MIT | 图像编解码、字形 |

## C ABI（include/spektrafilm/spk_engine.h — Android JNI 对接面）
核心流程：
1. `spk_engine_create(resources_dir, NULL)` → engine；Vulkan 后端 device 传 NULL，从 resources_dir/vulkan 加载 SPIR-V
2. `spk_open(engine, spk_image*, params_delta_json, &out_json)` → session
3. `spk_set_params(session, delta_json, &out_json)` / `spk_get_params`
4. `spk_solve(session, "exposure"|"filter_pack"|"both", &out_json)`
5. `spk_render(session, tier, spk_result*)` / `spk_reprint(...)`；tier="live"|"preview"|"full"；rgba16 在 spk_result
6. `spk_result_free` / `spk_session_release` / `spk_string_free`
- 全部 noexcept；错误 = 负 spk_status + spk_last_error；参数全程 JSON（schema 版本 1）
- spk_capabilities / spk_params_schema / spk_memory_report 返回 JSON
- 取消：spk_cancel(session, progress_id) / spk_progress（跨线程安全）

## 构建（非 Apple）
- 脚本：engine/build-linux.sh（本地 x86_64）、engine/build-windows-cross.sh
- 手动：cmake -S . -B build/<t> -G Ninja -DCMAKE_BUILD_TYPE=Release \
  -DSPEKTRALAB_BUILD_NATIVE_RAW=ON -DSPEKTRALAB_BUILD_HOST=ON \
  -DSPEKTRALAB_REQUIRE_VULKAN=ON -DSPEKTRALAB_STATIC_RUNTIME=ON \
  [-DSPEKTRALAB_BUILD_TEST_DLL=ON -DBUILD_TESTING=ON]
- glslang 编译 shaders → SPIR-V（平台中立，Android 复用）
- lavapipe（mesa-vulkan-drivers）作 CPU Vulkan 设备测试

## 关键结论
1. Metal→Vulkan 移植已完成（src/gpu/vulkan_gpu.cpp + GLSL 450 compute kernels），无需重写 shader。
2. Android 策略：NDK 交叉编译 spektralab_engine_shared → libspektrafilm_engine.so（arm64-v8a + x86_64），SPIR-V 用构建机 glslang 编译产物，volk 加载 Android 系统 libvulkan.so；JNI 封装 C ABI；UI 用 Compose 复刻 iOS 截图。
3. Vulkan 尚未移植的 5 个进阶功能（PORT_PLAN.md）：对比掩码、场景宽容度、Cineon DI、过扫描/片边、日期后背 → MVP 排除。
4. 渲染验证基线：同一 RAW 在 lavapipe（本机）与 Android Vulkan 之间做像素对拍；上游已有 rgba16 输出与 render-fixed 测试约定（render-parity 3e-5 全幅）。
