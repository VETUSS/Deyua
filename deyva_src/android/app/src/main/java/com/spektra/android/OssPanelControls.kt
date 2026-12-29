package com.spektra.android

import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hinnka.mycamera.ml.DepthEstimator
import com.hinnka.mycamera.processor.DepthBokehProcessor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

/** 深度分析进度共享态：舞台不显示，只挂在「01 · 深度估计」的模型选择下方。 */
object DepthProgressUi {
    var busy by mutableStateOf(false)
    var progress by mutableStateOf(0f)
}

/**
 * 开源组件控制面板共享块（r171.9.100）。
 *
 * 同一套控件同时挂在三处：
 *   · 「更多 → 开源组件」独立页
 *   · 引擎一「影调」页末尾的「开源实验室」分组
 *   · 引擎二「调校 → 调色 → 开源」子页
 *
 * 三处共享同一份 [OssState]（持久化）与 [FotufilmCfg]（Shitsukan 8 项参数），
 * 任何一处改动都立刻联动预览、导出与运行层，不出现「面板有选项、画面没反应」。
 */
@Composable
fun OssPanelBlocks(
    st: OssState,
    onState: (OssState) -> Unit,
    modifier: Modifier = Modifier,
    fotuCfg: FotufilmCfg? = null,
    onFotuCfg: ((FotufilmCfg) -> Unit)? = null,
    onApplyPaper: (ExternalPaper) -> Unit = {},
    onJumpToFoto: (() -> Unit)? = null,
    status: (String) -> Unit = {},
    showLicense: Boolean = false,
    compact: Boolean = false,
    libraryRev: Int = 0,
    onLibraryChange: (() -> Unit)? = null,
    onDepthBokehRefresh: (() -> Unit)? = null,
) {
    val ctx = LocalContext.current
    val birds = remember { BirdSpectra.load(ctx) }
    var imports by remember { mutableStateOf(SpectralImports.list(ctx)) }
    var papers by remember { mutableStateOf(ExternalPaperStore.list(ctx)) }
    var depthStatus by remember { mutableStateOf(DepthBokehProcessor.modelStatus()) }
    val scope = rememberCoroutineScope()

    // 任一处面板导入/删除光谱或相纸包，三处面板与主界面同步列表
    LaunchedEffect(libraryRev) {
        imports = SpectralImports.list(ctx)
        papers = ExternalPaperStore.list(ctx)
    }

    fun libraryChanged() {
        OssLibrary.bump()
        imports = SpectralImports.list(ctx)
        papers = ExternalPaperStore.list(ctx)
        onLibraryChange?.invoke()
    }

    // 拖动过程中不逐帧写盘，松手时按最新状态落盘一次
    var latest by remember { mutableStateOf(st) }
    LaunchedEffect(st) { latest = st }

    fun syncRuntime(next: OssState) {
        OssFont.mode.value = next.fontMode
        FotoFilmDiffusion.shitsukanAllowed = next.shitsukan
        DepthBokehProcessor.preferredModel = OssPrefs.depthModelAsset(next.depthModel)
        // 关闭开源总开关时，若引擎二当前正选着 Shitsukan 柔光，自动退回「关闭」，
        // 避免下拉框停在一个已被禁用且不再计算的选项上。
        if (!next.shitsukan && fotuCfg?.diffusionFamily == "shitsukan") {
            onFotuCfg?.invoke(fotuCfg.copy(diffusionFamily = "none"))
        }
    }

    fun set(persist: Boolean = true, block: (OssState) -> OssState) {
        val next = block(latest)
        latest = next
        if (persist) OssPrefs.save(ctx, next)
        syncRuntime(next)
        onState(next)
    }

    // 冷启动时同步一次运行层，避免只改了 SharedPreferences 但计算层仍是默认值
    LaunchedEffect(st.fontMode, st.shitsukan, st.depthModel) { syncRuntime(st) }

    val importSpectrum = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            val text = ctx.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            val name = uri.lastPathSegment?.substringBeforeLast('.') ?: "spectrum"
            if (text != null) {
                val e = SpectralImports.importText(ctx, name, text)
                libraryChanged()
                if (e != null) {
                    val idx = imports.indexOfFirst { it.name == name }.coerceAtLeast(0)
                    set { it.copy(spectralImport = true, importedIndex = idx) }
                }
                status(if (e != null) "已导入光谱：$name" else "光谱需至少 8 个波段（波长,反射率）")
            }
        }.onFailure { status("光谱导入失败：${it.message ?: "读取错误"}") }
    }

    val importPaper = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        runCatching {
            val text = ctx.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            val p = if (text != null) ExternalPaperStore.importText(ctx, text) else null
            libraryChanged()
            if (p != null) {
                set { it.copy(paperEnabled = true, selectedPaperId = p.id) }
                onApplyPaper(p)
            }
            status(if (p != null) "已导入相纸包：${p.name}" else "相纸包格式无效")
        }.onFailure { status("相纸包导入失败：${it.message ?: "读取错误"}") }
    }

    val exportPaper = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val chosen = papers.firstOrNull { it.id == st.selectedPaperId } ?: papers.firstOrNull()
        val text = if (chosen != null) ExternalPaperStore.exportText(ctx, chosen.id) else null
        if (text != null) {
            runCatching {
                ctx.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray(Charsets.UTF_8)) }
                status("已导出相纸包：${chosen!!.name}")
            }.onFailure { status("导出失败") }
        }
    }

    Column(modifier) {
        // ============================================================ 01 深度估计
        OssSection("01 · 深度估计", "MiDaS + Depth Anything V2 Small / Base · Apache-2.0 / CC-BY-NC-4.0", compact) {
            OssText("模型选择", Dv.label1, 14.sp, FontWeight.Medium)
            OssText("三款模型均已内置随包，无需联网；Base 精度更高但 CPU 单张需数十秒，仅自用。切换后深度缓存分开，虚化立即按新模型重算。", Dv.label3, 11.sp)
            Spacer(Modifier.height(8.dp))
            OssChips(
                listOf(
                    "MiDaS（17 MB）" to OssPrefs.DEPTH_MIDAS,
                    "V2 Small（99 MB）" to OssPrefs.DEPTH_ANYTHING_V2,
                    "V2 Base（371 MB）" to OssPrefs.DEPTH_ANYTHING_V2_BASE,
                ),
                st.depthModel,
            ) { v ->
                depthStatus = "切换中…（${OssPrefs.depthModelAsset(v).let { DepthBokehProcessor.modelLabel(it) }}）"
                set { it.copy(depthModel = v) }
                scope.launch(Dispatchers.IO) {
                    DepthBokehProcessor.warmup(ctx.applicationContext)
                    val s = DepthBokehProcessor.modelStatus()
                    withContext(Dispatchers.Main) {
                        depthStatus = s
                        onDepthBokehRefresh?.invoke()
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            val baseMissing = st.depthModel == OssPrefs.DEPTH_ANYTHING_V2_BASE &&
                !BaseModelStore.isReady(ctx)
            OssText(
                if (baseMissing) "运行态：未导入 Base 模型包 · 请在「关于」中导入（371 MB）"
                else "运行态：$depthStatus",
                if (baseMissing || !depthStatus.startsWith("就绪")) Dv.accentText else Dv.label3, 11.sp
            )
            // 常驻分析进度条：紧贴模型选择与「启用照片深度虚化」之间，
            // 不随加载状态切换显隐，避免布局上下跳动；也不占舞台画面。
            Spacer(Modifier.height(6.dp))
            DeyvaNixieProgress(DepthProgressUi.progress)
            Spacer(Modifier.height(8.dp))
            OssRow(
                "启用照片深度虚化",
                "用所选深度模型对当前照片做光学虚化；与点选对焦相互独立",
                st.depthBokeh,
            ) { v -> set { it.copy(depthBokeh = v) } }
            Spacer(Modifier.height(6.dp))
            OssAction("立即加载并检查模型") {
                depthStatus = "加载中…（${DepthBokehProcessor.modelLabel(
                    OssPrefs.depthModelAsset(st.depthModel)
                )}，首次需数秒）"
                scope.launch(Dispatchers.IO) {
                    DepthBokehProcessor.warmup(ctx.applicationContext)
                    val s = DepthBokehProcessor.modelStatus()
                    withContext(Dispatchers.Main) { depthStatus = s }
                }
            }
            Spacer(Modifier.height(8.dp))
            if (st.depthBokeh) {
                OssRow(
                    "点选对焦",
                    "开启后在照片上点击任意物体，即在该处分析深度并虚化背景；也可拖动准星微调",
                    st.depthTapFocus,
                ) { v ->
                    set { it.copy(depthTapFocus = v) }
                    if (v) onDepthBokehRefresh?.invoke()
                }
                val focusDepth = DepthBokehProcessor.lastFocusDepth
                OssText(
                    "当前焦点  (%.2f, %.2f)   ·   相对深度 %s".format(
                        Locale.US, st.depthFocusX, st.depthFocusY,
                        if (focusDepth == null) "待测" else "%.2f".format(Locale.US, focusDepth)
                    ),
                    Dv.label2, 11.sp,
                )
                Spacer(Modifier.height(4.dp))
                OssSlider("光圈 f/", st.depthAperture, 1.4f..16f, 0.2f, 2.8f,
                    "f/%.1f".format(Locale.US, st.depthAperture),
                    { v -> set(persist = false) { it.copy(depthAperture = v) } },
                    { OssPrefs.save(ctx, latest); onDepthBokehRefresh?.invoke() })
                OssSlider("对焦横坐标", st.depthFocusX, 0f..1f, 0.02f, 0.5f,
                    "%.2f".format(Locale.US, st.depthFocusX),
                    { v -> set(persist = false) { it.copy(depthFocusX = v) } },
                    { OssPrefs.save(ctx, latest); onDepthBokehRefresh?.invoke() })
                OssSlider("对焦纵坐标", st.depthFocusY, 0f..1f, 0.02f, 0.5f,
                    "%.2f".format(Locale.US, st.depthFocusY),
                    { v -> set(persist = false) { it.copy(depthFocusY = v) } },
                    { OssPrefs.save(ctx, latest); onDepthBokehRefresh?.invoke() })
                OssAction("重新计算深度虚化") { onDepthBokehRefresh?.invoke() }
            }
        }

        // ============================================================ 02 柔光配方
        OssSection("02 · 柔光配方", "Shitsukan Diffusion Kit 1.0.2 · MIT", compact) {
            OssRow(
                "启用 Shitsukan 柔光",
                "4-tap 场景线性 Bloom + HighlightExtract + ProMistVeil；打开即套到引擎二柔光镜组",
                st.shitsukan,
            ) { v ->
                set { it.copy(shitsukan = v) }
                if (v && fotuCfg != null && onFotuCfg != null && fotuCfg.diffusionFamily != "shitsukan") {
                    onFotuCfg(fotuCfg.copy(
                        diffusionFamily = "shitsukan",
                        diffusionGrade = 0.19f,
                        diffusionStrength = fotuCfg.diffusionStrength.coerceAtLeast(0.5f),
                    ))
                }
            }
            if (st.shitsukan) {
                Spacer(Modifier.height(6.dp))
                if (fotuCfg != null && onFotuCfg != null) {
                    val c = fotuCfg
                    val setC: (FotufilmCfg) -> Unit = { onFotuCfg(it) }
                    OssText("Shitsukan 配方 · 8 项参数（与「镜头 · 柔光镜组」同步）", Dv.label2, 12.sp)
                    // 范围与上游 DCTL DEFINE_UI_PARAMS 逐项一致
                    OssSlider("高光阈值", c.shitsukanThreshold, 0f..2.0f, 0.01f, 0.70f,
                        "%.2f".format(Locale.US, c.shitsukanThreshold),
                        { v -> setC(c.copy(shitsukanThreshold = v)) }, {})
                    OssSlider("阈值柔度", c.shitsukanSoftness, 0.001f..1.0f, 0.001f, 0.20f,
                        "%.3f".format(Locale.US, c.shitsukanSoftness),
                        { v -> setC(c.copy(shitsukanSoftness = v)) }, {})
                    OssSlider("四级光晕", c.shitsukanBloomGain, 0f..4.0f, 0.01f, 1.00f,
                        "%.2f×".format(Locale.US, c.shitsukanBloomGain),
                        { v -> setC(c.copy(shitsukanBloomGain = v)) }, {})
                    OssSlider("光晕半径", c.shitsukanRadius, 0.4f..3.0f, 0.05f, 1.00f,
                        "%.2f×".format(Locale.US, c.shitsukanRadius),
                        { v -> setC(c.copy(shitsukanRadius = v)) }, {})
                    OssSlider("薄雾", c.shitsukanVeil, 0f..0.5f, 0.001f, 0.08f,
                        "%.3f".format(Locale.US, c.shitsukanVeil),
                        { v -> setC(c.copy(shitsukanVeil = v)) }, {})
                    OssSlider("黑位抑制", c.shitsukanBlackSuppress, 0f..1f, 0.01f, 0.80f,
                        "%.2f".format(Locale.US, c.shitsukanBlackSuppress),
                        { v -> setC(c.copy(shitsukanBlackSuppress = v)) }, {})
                    OssSlider("高光起点", c.shitsukanHighlightStart, 0f..2.0f, 0.01f, 0.65f,
                        "%.2f".format(Locale.US, c.shitsukanHighlightStart),
                        { v -> setC(c.copy(shitsukanHighlightStart = v)) }, {})
                    OssSlider("高光去饱和", c.shitsukanDesat, 0f..1f, 0.01f, 0.35f,
                        "%.2f".format(Locale.US, c.shitsukanDesat),
                        { v -> setC(c.copy(shitsukanDesat = v)) }, {})
                }
                if (onJumpToFoto != null) {
                    Spacer(Modifier.height(6.dp))
                    OssAction("前往「调校 · 镜头 · 柔光镜组」选择 Shitsukan") { onJumpToFoto() }
                }
            }
        }

        // ============================================================ 03 光谱色卡
        OssSection("03 · 光谱色卡", "BirdColorBase · MIT · 32 条真实羽毛反射谱", compact) {
            OssRow("鸟类光谱染色", "在 Oklab 内按真实反射谱染色，保持明度", st.bird) { v -> set { it.copy(bird = v) } }
            if (st.bird) {
                Spacer(Modifier.height(8.dp))
                OssText("选择光谱样本", Dv.label2, 12.sp)
                Spacer(Modifier.height(6.dp))
                Column(Modifier.horizontalScroll(rememberScrollState())) {
                    birds.chunked(16).forEachIndexed { rowIdx, row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            row.forEachIndexed { idx, b ->
                                val global = rowIdx * 16 + idx
                                val selected = st.birdIndex == global
                                Box(
                                    Modifier.size(38.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(Color(b.swatch))
                                        .then(
                                            if (selected) Modifier.background(Dv.accent.copy(alpha = 0.25f))
                                            else Modifier
                                        )
                                        .iosTap(pressScale = 0.92f, haptic = true) {
                                            set { it.copy(birdIndex = global) }
                                        },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (selected) {
                                        Text("✓", color = Dv.accentInk, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                    }
                }
                val cur = birds.getOrNull(st.birdIndex.coerceIn(0, birds.lastIndex))
                if (cur != null) {
                    OssText(cur.name, Dv.label1, 12.sp, maxLines = 1)
                }
                OssSlider("染色浓度", st.birdStrength, 0f..1f, 0.05f, 0.35f,
                    "%.2f".format(Locale.US, st.birdStrength),
                    { v -> set(persist = false) { it.copy(birdStrength = v) } },
                    { OssPrefs.save(ctx, latest) })
                OssRow("肤色保护", "抑制橙红肤色区的光谱染色", st.skinProtect) { v -> set { it.copy(skinProtect = v) } }
            }
        }

        // ============================================================ 04 Oklab
        OssSection("04 · Oklab 调色", "Oklab · Björn Ottosson · MIT / 公有领域", compact) {
            OssRow("Oklab L / C / h 调色", "按感知明度、彩度、色相分离调整", st.oklab) { v -> set { it.copy(oklab = v) } }
            if (st.oklab) {
                OssSlider("明度 L", st.oklabL, -0.20f..0.20f, 0.01f, 0f,
                    "%+.2f".format(Locale.US, st.oklabL),
                    { v -> set(persist = false) { it.copy(oklabL = v) } },
                    { OssPrefs.save(ctx, latest) })
                OssSlider("彩度 C", st.oklabC, 0.40f..1.80f, 0.05f, 1f,
                    "%.2f×".format(Locale.US, st.oklabC),
                    { v -> set(persist = false) { it.copy(oklabC = v) } },
                    { OssPrefs.save(ctx, latest) })
                OssSlider("色相 h", st.oklabH, -180f..180f, 5f, 0f,
                    "%+.0f°".format(st.oklabH),
                    { v -> set(persist = false) { it.copy(oklabH = v) } },
                    { OssPrefs.save(ctx, latest) })
            }
        }

        // ============================================================ 05 标准光源
        OssSection("05 · 标准光源", "CIE · CC BY-SA 4.0 参考数据 / 解析拟合", compact) {
            OssRow("光源白平衡", "按所选光源的 Bradford 色适应校正到 D65 参考白", st.illuminant != "none") { v ->
                set { it.copy(illuminant = if (v) "A" else "none") }
            }
            if (st.illuminant != "none") {
                OssChips(listOf("D50（日光）" to "D50", "A（钨丝）" to "A", "F11（荧光）" to "F11", "D65（参考白·无校正）" to "D65"),
                    st.illuminant) { v -> set { it.copy(illuminant = v) } }
                OssSlider("补偿强度", st.illuminantStrength, 0f..1f, 0.05f, 0.5f,
                    "%.2f".format(Locale.US, st.illuminantStrength),
                    { v -> set(persist = false) { it.copy(illuminantStrength = v) } },
                    { OssPrefs.save(ctx, latest) })
            }
        }

        // ============================================================ 06 仪表字体
        OssSection("06 · 仪表字体", "Barlow Semi Condensed + Glow Sans SC Condensed · OFL 1.1", compact) {
            OssRow("启用开源窄体", "Barlow 管读数 · Glow Sans 窄体管中文",
                st.fontMode == OssPrefs.FONT_BARLOW_GLOW) { v ->
                set { it.copy(fontMode = if (v) OssPrefs.FONT_BARLOW_GLOW else OssPrefs.FONT_DEFAULT) }
            }
        }

        // ============================================================ 07 外部相纸包
        OssSection("07 · 外部相纸包", "ExternalPaperContainer · MIT", compact) {
            OssRow("启用相纸包", "导入 / 应用 / 分享自定义相纸与光谱参数", st.paperEnabled) { v ->
                set { it.copy(paperEnabled = v) }
            }
            if (st.paperEnabled) {
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OssAction("导入 .paper", Modifier.weight(1f)) { importPaper.launch(arrayOf("application/json", "*/*")) }
                    OssAction("导出当前", Modifier.weight(1f)) { exportPaper.launch("deyva-paper.json") }
                }
                papers.forEach { p ->
                    Spacer(Modifier.height(6.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.weight(1f)) {
                            OssRow(p.name, "${p.filmId} · ${p.printId} · ${"%.1f".format(Locale.US, p.exposureEv)} EV",
                                st.selectedPaperId == p.id) { v ->
                                set { it.copy(selectedPaperId = if (v) p.id else "") }
                                if (v) onApplyPaper(p)
                            }
                        }
                        Spacer(Modifier.width(8.dp))
                        OssText("删除", Dv.red, 11.sp,
                            modifier = Modifier.iosTap {
                                ExternalPaperStore.delete(ctx, p.id)
                                libraryChanged()
                                if (st.selectedPaperId == p.id) set { it.copy(selectedPaperId = "") }
                            })
                    }
                }
                if (papers.isEmpty()) {
                    OssText("尚无相纸包：导入 JSON 清单后即可在此选用。", Dv.label3, 11.sp)
                }
            }
        }

        // ============================================================ 08 自定义光谱库
        OssSection("08 · 自定义光谱库", "USGS / NIST / Dorin / Munsell / UEF 光谱表", compact) {
            OssRow("启用导入光谱", "把外部反射谱作为染色目标", st.spectralImport) { v ->
                set { it.copy(spectralImport = v) }
            }
            if (st.spectralImport) {
                Spacer(Modifier.height(6.dp))
                OssAction("导入 CSV / JSON 光谱（波长,反射率）") {
                    importSpectrum.launch(arrayOf("text/csv", "text/plain", "application/json", "*/*"))
                }
                if (imports.isNotEmpty()) {
                    OssText("点选一条作为染色目标：", Dv.label3, 11.sp)
                }
                imports.forEachIndexed { idx, sp ->
                    Spacer(Modifier.height(4.dp))
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        val chosen = st.importedIndex == idx
                        OssText(if (chosen) "● ${sp.name}" else sp.name,
                            if (chosen) Dv.accentText else Dv.label2, 12.sp,
                            modifier = Modifier.weight(1f).iosTap { set { it.copy(importedIndex = idx) } },
                            maxLines = 1)
                        OssText("${sp.bands.size} 段", Dv.label3, 11.sp)
                        Spacer(Modifier.width(8.dp))
                        OssText("删除", Dv.red, 11.sp,
                            modifier = Modifier.iosTap {
                                SpectralImports.delete(ctx, sp.name)
                                libraryChanged()
                                set { it.copy(importedIndex = 0) }
                            })
                    }
                }
            }
        }

        // ============================================================ 09 许可署名
        if (showLicense) {
            OssSection("09 · 许可与署名", "全部随包附带，详见 assets/notices/", compact) {
                listOf(
                    "Depth Anything V2 Small — Apache-2.0",
                    "Depth Anything V2 Base — CC BY-NC 4.0（仅非商业自用）",
                    "Shitsukan Diffusion Kit 1.0.2 — MIT",
                    "BirdColorBase — MIT",
                    "Oklab — MIT / Public Domain",
                    "Barlow / Glow Sans SC Condensed — OFL 1.1",
                    "ExternalPaperContainer — MIT",
                    "CIE 参考数据 — CC BY-SA 4.0 · 已改用解析拟合",
                ).forEach { OssText("· $it", Dv.label3, 11.sp) }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

// ================================================================ 共享 UI 原子

@Composable
private fun OssSection(title: String, subtitle: String, compact: Boolean, content: @Composable ColumnScope.() -> Unit) {
    Spacer(Modifier.height(if (compact) 8.dp else 12.dp))
    OssText(title, Dv.label1, if (compact) 14.sp else 15.sp, FontWeight.SemiBold)
    OssText(subtitle, Dv.label3, 11.sp)
    Spacer(Modifier.height(6.dp))
    OssCard(content = content)
}

/**
 * [第 9 轮 P0-4] 开源实验室分组容器：透明底透出 skin_panel_body 机身颗粒与光带，
 * 1dp track α0.55 细框、4dp 圆角，无独立纸纹/颗粒层、无投影、无 panelRaised 填色。
 * 「模型选择」卡从此不再是夜里高 +34 级的灰白橡皮膏。
 */
@Composable
private fun OssCard(content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(4.dp)
    Column(
        Modifier.fillMaxWidth()
            .border(1.dp, Dv.track.copy(alpha = 0.55f), shape)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        content = content,
    )
}

@Composable
private fun OssText(
    text: String, color: androidx.compose.ui.graphics.Color, size: androidx.compose.ui.unit.TextUnit,
    fontWeight: FontWeight? = null, modifier: Modifier = Modifier, maxLines: Int = Int.MAX_VALUE,
) {
    Text(text, color = color, fontSize = size, fontWeight = fontWeight, modifier = modifier,
        maxLines = maxLines, overflow = TextOverflow.Ellipsis, lineHeight = (size.value * 1.35f).sp)
}

@Composable
private fun OssRow(title: String, note: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            OssText(title, Dv.label1, 14.sp, FontWeight.Medium)
            OssText(note, Dv.label3, 11.sp)
        }
        Spacer(Modifier.width(10.dp))
        DvToggle(checked, onChange, desc = title)
    }
}

@Composable
private fun OssChips(options: List<Pair<String, String>>, selected: String, onSelect: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEach { (label, value) ->
            DvChip(label, selected = selected == value, onClick = { onSelect(value) })
        }
    }
}

@Composable
private fun OssSlider(
    label: String, value: Float, range: ClosedFloatingPointRange<Float>,
    step: Float, default: Float, display: String,
    onChange: (Float) -> Unit, onCommit: () -> Unit,
) {
    Spacer(Modifier.height(6.dp))
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        OssText(label, Dv.label2, 12.sp, modifier = Modifier.weight(1f))
        DotReadout(display)
    }
    TickerSlider(value, onChange, onCommit, range, step, step * 5, false, default, compact = true)
}

@Composable
private fun OssAction(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier.heightIn(min = 38.dp).fillMaxWidth()
            .border(1.dp, Dv.track.copy(alpha = 0.55f), RoundedCornerShape(4.dp))
            .iosTap(pressScale = 0.97f, haptic = true, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        OssText(label, Dv.accentText, 12.sp, FontWeight.Medium, maxLines = 2)
    }
}
