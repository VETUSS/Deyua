# 素材索引（ASSETS.md）

> AI 只能使用本文件登记的素材。禁止凭记忆编造图标名、字体名或资源路径，禁止用 emoji 当图标。

## 图标

### Material Symbols（推荐，Android 原生）
- 依赖：`implementation("dev.vicart:compose-material-symbols:1.1.8")`
- 用法：`MaterialSymbol.Outlined(icon = "home", ...)`
- 风格：Outlined（默认），线宽通过 `weight` 调
- 备选：从 Google Fonts 的 Android 标签页下载 Material Symbols Vector Drawable XML 放入 `app/src/main/res/drawable/`
- 注意：旧的 `material-icons-extended` 已被官方弃用，不要用

### Lucide（更中性的线性风格）
- 依赖：`implementation("io.github.crazy-unicooorn:lucide-icons-compose:1.91.0-1")`
- 用法：`Icon(LucideIcons.Package, contentDescription = ...)`
- 风格：线性，全局线宽用 `LocalLucideIconConfig` 统一（如 1.5f）

### 选库规则
- 追求 Android 原生观感 / 需要动态取色 → Material Symbols
- 追求跨平台一致、更克制的线性风格 → Lucide
- 一个项目内只选一种，不混用

## 字体

- 本地打包：字体文件放 `app/src/main/res/font/`，用 `FontFamily` 引用
- 中文：思源黑体（正文）；衬线中文（如思源宋体）用于铭牌蚀刻感
- 仪表读数（EV/ISO/快门/焦段/AF）：等宽字体，如 IBM Plex Mono / Roboto Mono
- 铭牌 display：蚀刻/衬线感字体（呼应 Halide Ambrotype）；无现成字体时用衬线中文替代并标注设计决策
- 禁止用系统默认字体作为"设计决策"；字族必须由 `DESIGN.md` 指定

## 胶片 Look 资产（表达层，非 UI 颜色）

- 3D LUT：`.cube` 文件放 `app/src/main/res/raw/`；风格参考 Deakins / Wes Anderson / 富士 Classic Chrome / Classic Negative / 柯达 Portra / 500T
- 模拟参数：颗粒(grain)、halation、MTF、漏光、色彩偏移——作为 Look 数据，不写死成 UI 颜色
- 日期戳/边框：胶片表达层资源，取景器默认态不显示（见 `design/camera-style-brief.md`）
- 禁止用 emoji 或纯色块冒充胶片预览；用真实样张截图

## 图片

- 真实摄影图：Unsplash / Pexels（免费可商用）
- 产品截图：用真实 UI 截图，不用随机图库照片
- 本地资源放 `app/src/main/res/drawable/` 或 `drawable-nodpi/`
- 禁止用低质量占位图 / AI 生成糊图充当正式素材

## 动效

- Lottie：JSON 放 `app/src/main/res/raw/`
- Rive：`.riv` 文件放 `app/src/main/res/raw/`
- Compose 原生动画：按 `compose-animations` skill 选择 API
- 所有动效需尊重系统 reduce motion 设置

## 资源目录约定

```
app/src/main/res/
├── drawable/     # 图标 vector、图片
├── font/         # 字体
└── raw/          # Lottie / Rive
```

## 登记新素材

新增素材时在此文件追加一条：路径 + 用途 + 授权/来源。未登记的素材 AI 不得使用。
