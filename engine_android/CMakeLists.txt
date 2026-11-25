cmake_minimum_required(VERSION 3.22)
project(spk_android C CXX)

# Android 交叉编译入口：把 /d/xm/engine_work（Deyva 的 port 版引擎 + 从上游 2.4.2
# 补齐的 core 文件）编成 libspektrafilm_engine.so。
#
# 基线选择：pipeline 侧坚持用 Deyva 的 overscan_port.cpp（2776 行，含齿孔网格、
# leak、边码、各画幅几何）——上游 2.4.2 把非 Apple 分支换成 windows_unported.cpp
# 的桩，换过去片边会全废。core 侧用完整 20 个 cpp，否则 diffusion_psf / scan_hdr
# 这些上一代 .so 里有的能力会缺符号。

# 引擎源码随 test/r148 分支一起分发，放在 deyva_src/engine/。
# 本机仍可按 D:/xm 布局直接编；其他机器用 -DVK_INC=... -DGLSLANG=... 指定依赖。
set(ENGINE ${CMAKE_CURRENT_SOURCE_DIR}/../deyva_src/engine)
if(NOT DEFINED VK_INC OR VK_INC STREQUAL "")
    if(EXISTS "D:/xm/deyva_src/upstream/build/deps/Vulkan-Headers/include")
        set(VK_INC "D:/xm/deyva_src/upstream/build/deps/Vulkan-Headers/include")
    else()
        set(VK_INC "${CMAKE_CURRENT_SOURCE_DIR}/deps/Vulkan-Headers/include")
    endif()
endif()
if(NOT DEFINED GLSLANG OR GLSLANG STREQUAL "")
    if(EXISTS "D:/xm/toolchain/glslang/bin/glslang.exe")
        set(GLSLANG "D:/xm/toolchain/glslang/bin/glslang.exe")
    else()
        find_program(GLSLANG NAMES glslang REQUIRED)
    endif()
endif()

set(CMAKE_CXX_STANDARD 20)
set(CMAKE_CXX_STANDARD_REQUIRED ON)
set(CMAKE_POSITION_INDEPENDENT_CODE ON)

add_library(spk_core STATIC
    ${ENGINE}/src/core/blob.cpp
    ${ENGINE}/src/core/cam16.cpp
    ${ENGINE}/src/core/colour.cpp
    ${ENGINE}/src/core/curves.cpp
    ${ENGINE}/src/core/digital_intermediate.cpp
    # [r98] 柔光镜的 PSF 表（core/diffusion_psf）。以前这个文件只被 Apple 侧
    # 的 lens.cpp 引用，Windows/Android 的 pipeline 里没有它，所以编不编都一样；
    # 现在 node_lens_blur 要调 diffusion::build_psf，必须进来。
    ${ENGINE}/src/core/diffusion_psf.cpp
    ${ENGINE}/src/core/hanatos.cpp
    ${ENGINE}/src/core/json.cpp
    ${ENGINE}/src/core/latitude_fit.cpp
    ${ENGINE}/src/core/numeric.cpp
    ${ENGINE}/src/core/params.cpp
    ${ENGINE}/src/core/print_lut.cpp
    ${ENGINE}/src/core/printing.cpp
    ${ENGINE}/src/core/profile.cpp
    ${ENGINE}/src/core/setup_cache.cpp
    ${ENGINE}/src/core/spectral.cpp
)
target_include_directories(spk_core PUBLIC ${ENGINE}/src/core)

add_library(spk_volk STATIC ${ENGINE}/third_party/volk/volk.c)
set_target_properties(spk_volk PROPERTIES LINKER_LANGUAGE C)
target_include_directories(spk_volk PUBLIC ${ENGINE}/third_party/volk ${VK_INC})
target_link_libraries(spk_volk PUBLIC dl)

add_library(spektrafilm_engine SHARED
    ${ENGINE}/src/pipeline/blur.cpp
    ${ENGINE}/src/pipeline/engine.cpp
    ${ENGINE}/src/pipeline/pipeline.cpp
    ${ENGINE}/src/pipeline/scene_latitude.cpp
    ${ENGINE}/src/pipeline/overscan_port.cpp
    ${ENGINE}/src/pipeline/contrast_mask.cpp
    ${ENGINE}/src/gpu/vulkan_gpu.cpp
)
target_include_directories(spektrafilm_engine PRIVATE
    ${ENGINE}/include ${ENGINE}/src ${VK_INC})
target_link_libraries(spektrafilm_engine PRIVATE spk_core spk_volk android log)
target_compile_options(spektrafilm_engine PRIVATE -fexceptions)

# [r98] 不加这一行就是"点开就闪退"的直接原因。
#
# CMake 的 SHARED 目标默认产出 `libspektrafilm_engine.so`，并把 SONAME 也写成
# `libspektrafilm_engine.so`。但工程里这个文件从头到尾都叫 `spektrafilm_engine.so`
# （`app/src/main/cpp/CMakeLists.txt` 的 IMPORTED_LOCATION 就是这个名字）：
#
#   · 链接 libjni_bridge.so 时，链接器把引擎的 SONAME 写进 NEEDED，
#     于是 jni_bridge 变成 NEEDED `libspektrafilm_engine.so`；
#   · 运行时 System.loadLibrary("jni_bridge") 让 linker 到 nativeLibraryDir
#     找 `libspektrafilm_engine.so` —— 目录里只有 `spektrafilm_engine.so`，
#     名字差一个 lib 前缀，找不到，dlopen 失败；
#   · 失败发生在 `SpektraEngine.Companion.init` 的 System.loadLibrary 里，
#     没有 try/catch，抛出 ExceptionInInitializerError，进程当场结束。
#
# 所以这里必须把前缀去掉、SONAME 显式钉成 `spektrafilm_engine.so`，
# 让产物名、SONAME、NEEDED、IMPORTED_LOCATION 四者完全一致（与 r96 及以前相同）。
set_target_properties(spektrafilm_engine PROPERTIES
    PREFIX ""
    OUTPUT_NAME "spektrafilm_engine")
target_link_options(spektrafilm_engine PRIVATE
    -Wl,-soname,spektrafilm_engine.so
    -Wl,--version-script=${CMAKE_CURRENT_SOURCE_DIR}/exports.map)

set(SPV_DIR ${CMAKE_CURRENT_BINARY_DIR}/spv)
file(MAKE_DIRECTORY ${SPV_DIR})
file(GLOB VK_KERNELS ${ENGINE}/src/shaders/vulkan/*.comp)
file(GLOB VK_GLSL    ${ENGINE}/src/shaders/vulkan/*.glsl)
foreach(src ${VK_KERNELS})
    get_filename_component(name ${src} NAME_WE)
    add_custom_command(OUTPUT ${SPV_DIR}/${name}.spv
        COMMAND ${GLSLANG} -V --target-env vulkan1.0
                "-I${ENGINE}/src/shaders/vulkan" -o ${SPV_DIR}/${name}.spv ${src}
        DEPENDS ${src} ${VK_GLSL}
        VERBATIM)
    list(APPEND SPV_OUT ${SPV_DIR}/${name}.spv)
endforeach()
add_custom_target(spk_spv DEPENDS ${SPV_OUT})
