# Deyva 测试分支安装包（test/r148）

这个目录只存放**测试构建**，不是 GitHub Release，也不是正式版。

## 当前包

| 项目 | 值 |
|---|---|
| 文件 | `Deyva-v0.8.232-r148.apk` |
| 版本 | `0.8.232-r148` |
| versionCode | `1099` |
| 大小 | `32,580,022` 字节 |
| SHA-256 | `f25c0bec91fb97aa10d26a1929576b602ab23db956ca11098dd3fa6635130621` |
| 签名证书 | `bd5b1581425b953da52ab9550bf5149c52c30277a36d8358443cb0fa358c8236` |
| 构建时间 | 2026-11-25 |

这个 APK 是从本分支当前源码重新编译、zipalign（`-p -f 4`，所有 `.so` 4KB 对齐）后用正式证书签名得到的，和分支里的代码一致。

## 安装

直接下载 APK 安装即可。若手机上的版本比 `1099` 新，先卸载再装。

注意：应用内自动更新会检查 `VETUSS/Deyua` 的 latest Release。装上这个测试包后如果提示更新到正式版，选择忽略即可；测试分支本身不会发布 Release。

## 这个分支里的“完整代码”包含什么

- `deyva_src/`：Android 工程、Kotlin/Compose 源码、胶片 profile、字体、着色器与预编译 `.so`
- `deyva_src/engine/`：实际用于编引擎 `.so` 的 C++/GLSL 源码（从本机 `engine_work` 复制，去掉了构建缓存）
- `engine_android/CMakeLists.txt` + `exports.map`：引擎的 Android 交叉编译入口，已改为优先使用分支内 `deyva_src/engine/`
- `test-builds/`：本测试包与说明

工具链（NDK、SDK、JDK、Gradle、Vulkan Headers、glslang）体积大且不随源码分发；如果要从源码重编引擎，请用 `-DVK_INC=... -DGLSLANG=...` 指向本机依赖。只安装测试包不需要这些。
