# BUILD_ENV — SpektraLab Android 移植环境记录

记录时间：2026-10-28（豆包云电脑，Linux）

## 机器规格
- OS: Linux（Ubuntu 22.04 系，gcc 11.4.0-1ubuntu1~22.04.3）
- CPU: 2 核，x86_64
- 内存: 3.9 GiB 总，可用约 3.4 GiB（无 swap）→ Gradle 需小内存配置
- 磁盘: overlay 9.8 G 总 / 9.7 G 可用（SDK+NDK 约 5-6GB，需留意剩余空间）

## 基础工具
| 工具 | 版本 | 状态 |
|---|---|---|
| git | 2.34.1 | ✅ |
| cmake | 3.22.1 | ✅ |
| ninja | 1.10.1 | ✅ |
| gcc/g++ | 11.4.0 | ✅ |
| make | 4.3 | ✅ |
| java | openjdk 11.0.32 | ✅ |
| python3 | 3.12.11 | ✅ |
| curl/wget | 可用 | ✅ |
| clang | 缺失 | 无关（NDK 自带） |

## Android 工具链（初始缺失，待安装）
- ANDROID_HOME / ANDROID_SDK_ROOT：未设置
- sdkmanager / adb / gradle：缺失
- 计划：下载 commandline-tools（153MB，dl.google.com 200 可达）+ NDK r27（可达），sdkmanager 装 platform/android-XX + build-tools；Gradle 需独立下载（dl.google.com 服务不可达时走腾讯/清华镜像，tuna 200 可达）

## 网络
| 目标 | 结果 |
|---|---|
| github.com | 200（git clone 成功） |
| raw.githubusercontent.com | 301（可用） |
| api.github.com | curl 403（缺 UA；web_fetch 可达） |
| dl.google.com | 连接可达；具体文件 commandlinetools=200、NDK r27=206 |
| mirrors.tuna.tsinghua.edu.cn | 200 |
| mirrors.cloud.tencent.com/AndroidSDK | 400（需具体路径） |

## 上游源码
- 已 clone：`spektra-android/upstream/`（JamesQiu2005/SpektraLab，main 分支，724 文件）
- 关键结构：engine/（跨平台 C++ + Vulkan 后端 + spektralab-host）、windows_UI/（Qt/QML Windows UI）、desktop/（Tauri）、modern_UI/（macOS SwiftUI）、PRD/

## 重大结论（2026-10-28 审查）
上游 main 分支已自带完整 Vulkan 后端（src/gpu/vulkan_gpu.cpp + src/shaders/vulkan/*.comp GLSL 450 compute），
Metal→Vulkan 移植已完成。engine/CMakeLists.txt 提供：
- spektralab_core（静态，纯 C++ 便携）
- spektralab_pipeline（object）
- spektralab_engine（静态库 core+pipeline+vulkan_gpu+volk）
- **spektralab_engine_shared（SHARED C ABI 库，输出名 spektrafilm_engine）← Android 交叉编译目标**
- SPIR-V 由 glslang 构建期编译、平台中立，Android 直接复用
依赖均 pin 且可再分发：LibRaw 0.22.2(LGPL)、Vulkan-Headers、volk(MIT)、stb。

### Vulkan 尚未移植的 5 个进阶功能（PORT_PLAN.md）
对比掩码、场景宽容度、Cineon DI、过扫描/片边、日期后背 → MVP 不做，聚焦核心渲染。

## 依赖安装（本地 x86_64 验证构建所需）
Ubuntu 22.04: apt 需补 glslang-tools、libvulkan1、mesa-vulkan-drivers（lavapipe CPU 设备）
