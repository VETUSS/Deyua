package com.spektra.android

import android.hardware.camera2.CaptureRequest
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size as GeomSize
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.roundToInt
import java.util.Locale

/**
 * 相机的次级页面。
 *
 * 参考机的那块壳上只有取景窗、两根滚花滑块、一颗快门和几颗键 —— 参数全在"别处"。
 * 所以这里不做浮层、不做抽屉：**点开就是另一页**，整页换掉，回来时取景器还在原位。
 *
 *  · [FilmPage]     胶片 / 相纸（带色卡）
 *  · [LensPage]     这台机器上到底有哪几颗镜头
 *  · [ProPage]      快门 / 感光 / 对焦 / 白平衡 / 曝光补偿
 *  · [AdjustPage]   冲洗参数（进查找表）
 *  · [SettingsPage] 输出、取景辅助、方向、厂商私有开关
 */

// ================================================================ 页框

@Composable
fun CamPageFrame(
    title: String,
    subtitle: String? = null,
    onBack: () -> Unit,
    trailing: @Composable (RowScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(
        Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    0f to CamSkin.bodyHi,
                    0.10f to CamSkin.body,
                    1f to CamSkin.bodyInk,
                )
            )
    ) {
        Column(Modifier.fillMaxSize().padding(horizontal = 26.dp, vertical = 14.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                RoundKey("‹", 36.dp, glyphSize = 20.sp) { onBack() }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        title, color = CamSkin.ink, fontSize = 15.sp,
                        fontWeight = FontWeight.Black, letterSpacing = 2.2.sp,
                    )
                    if (subtitle != null) {
                        Text(
                            subtitle, color = CamSkin.inkFaint, fontSize = 9.sp,
                            lineHeight = 13.sp, maxLines = 2,
                        )
                    }
                }
                trailing?.let { it() }
            }
            Spacer(Modifier.height(10.dp))
            Box(Modifier.fillMaxWidth().height(1.dp).background(Color.White.copy(alpha = 0.06f)))
            Spacer(Modifier.height(8.dp))
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                content = content,
            )
        }
    }
    DvBackHandler { onBack() }
}

@Composable
fun PageSection(title: String, note: String? = null) {
    Spacer(Modifier.height(16.dp))
    Label(title, CamSkin.amber.copy(alpha = 0.85f), 9f, 1.6f)
    if (note != null) {
        Text(
            note, color = CamSkin.inkFaint, fontSize = 8.5.sp, lineHeight = 12.sp,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
    Spacer(Modifier.height(6.dp))
}

@Composable
fun PageChip(text: String, on: Boolean, enabled: Boolean = true, onClick: () -> Unit) {
    val ctx = LocalContext.current
    Box(
        Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (on) CamSkin.orange.copy(alpha = 0.9f) else Color.White.copy(alpha = 0.06f))
            .border(
                1.dp,
                if (on) Color.Transparent else Color.White.copy(alpha = 0.08f),
                RoundedCornerShape(8.dp),
            )
            .iosTap(enabled = enabled, haptic = false, onClick = { Feel.tap(ctx); onClick() })
            .padding(horizontal = 11.dp, vertical = 6.dp)
    ) {
        Text(
            text,
            color = when {
                !enabled -> CamSkin.inkFaint.copy(alpha = 0.5f)
                on -> Color(0xFF1A1008)
                else -> CamSkin.inkDim
            },
            fontSize = 10.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium, maxLines = 1,
        )
    }
}

@Composable
fun PageRow(title: String, note: String?, trailing: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = CamSkin.ink, fontSize = 11.5.sp)
            if (note != null) Text(note, color = CamSkin.inkFaint, fontSize = 8.5.sp, lineHeight = 11.5.sp)
        }
        trailing()
    }
}

// ================================================================ 镜头

/**
 * 全机镜头表。
 *
 * 这一页列的是 `cameraIdList` + 厂商隐藏 id 之后**所有真的能开**的镜头，按朝向分组，
 * 而不是"当前这一面"。以前它只收当前朝向的列表，于是站在前摄点进来只看到一颗，
 * 用户自然以为"这台机器只检测到一颗镜头"—— 而后摄那三颗（超广角/主摄/长焦）明明在。
 *
 * 倍率直接用 [Lens.intrinsicZoom]：它建表时就按**同朝向**的 1× 归一过了，
 * 不需要外面再传一个 base 进来（传错一次，全表倍率就全歪）。
 */
@Composable
fun LensPage(
    lenses: List<Lens>,
    current: Lens?,
    onPick: (Lens) -> Unit,
    onBack: () -> Unit,
) {
    val back = lenses.filter { it.facing == android.hardware.camera2.CameraCharacteristics.LENS_FACING_BACK }
    val front = lenses.filter { it.facing != android.hardware.camera2.CameraCharacteristics.LENS_FACING_BACK }
    CamPageFrame(
        title = "镜头",
        subtitle = "这台机器上报了 ${lenses.size} 颗 · 后摄 ${back.size} 颗 / 前摄 ${front.size} 颗",
        onBack = onBack,
    ) {
        @Composable
        fun section(title: String, list: List<Lens>) {
            if (list.isEmpty()) return
            Text(
                title, color = CamSkin.inkFaint, fontSize = 8.5.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(start = 4.dp, top = 2.dp, bottom = 5.dp),
            )
            list.forEach { l ->
                val on = current?.key == l.key
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(11.dp))
                        .background(if (on) CamSkin.orange.copy(alpha = 0.13f) else Color.White.copy(alpha = 0.035f))
                        .iosTap(haptic = true) { onPick(l) }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        CamOpticsLabels.zoomLabel(l.intrinsicZoom),
                        color = if (on) CamSkin.amber else CamSkin.ink,
                        fontSize = 17.sp, fontWeight = FontWeight.Black,
                        modifier = Modifier.width(60.dp),
                    )
                    Column(Modifier.weight(1f)) {
                        Text(
                            "${l.role.text} · ${l.equivText} · ${l.apertureText}",
                            color = if (on) CamSkin.amber else CamSkin.ink,
                            fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            "焦距 ${l.focalText} · ISO ${l.isoRange.first}–${l.isoRange.last}" +
                                l.jpegSizes.firstOrNull()?.let {
                                    " · 最高 ${"%.1f".format(it.width.toLong() * it.height / 1e6)}MP"
                                }.orEmpty() +
                                (if (l.manualFocus) " · 可手动对焦" else "") +
                                (if (l.hasFlash) " · 有闪光灯" else ""),
                            color = CamSkin.inkFaint, fontSize = 8.5.sp,
                        )
                    }
                    if (on) {
                        Box(
                            Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(CamSkin.orange)
                                .padding(horizontal = 7.dp, vertical = 3.dp)
                        ) {
                            Text("使用中", color = Color(0xFF1A1008), fontSize = 8.5.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
                Spacer(Modifier.height(5.dp))
            }
            Spacer(Modifier.height(9.dp))
        }
        section("后置", back)
        section("前置", front)
        Spacer(Modifier.height(12.dp))
    }
}

// ================================================================ 专业模式

/**
 * PRO 一页：五个参数竖排，点哪个在右边展开那把尺。
 *
 * 横屏使用时左右分栏 —— 左边选参数、右边拧刻度，手不用来回跑。
 */
@Composable
fun ProPage(
    caps: CamCaps?,
    ev: Int,
    iso: Int,
    shutterNs: Long,
    diopter: Float,
    awbMode: Int,
    manualIso: Boolean,
    manualShutter: Boolean,
    manualFocus: Boolean,
    onEv: (Int) -> Unit,
    onIso: (Int) -> Unit,
    onShutter: (Long) -> Unit,
    onFocus: (Float) -> Unit,
    onAwb: (Int) -> Unit,
    onAutoIso: () -> Unit,
    onAutoShutter: () -> Unit,
    onAutoFocus: () -> Unit,
    onBack: () -> Unit,
) {
    var open by remember { mutableStateOf(CamParam.Ev) }
    val evStep = caps?.evStep ?: (1f / 3f)

    CamPageFrame(
        title = "专业模式",
        subtitle = "点左边一项，右边就是那一项的刻度尺",
        onBack = onBack,
    ) {
        Row(Modifier.fillMaxWidth()) {
            // ---- 左：五项 ----
            Column(Modifier.width(190.dp)) {
                @Composable
                fun row(p: CamParam, value: String, manual: Boolean, supported: Boolean) {
                    val on = p == open
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(9.dp))
                            .background(if (on) CamSkin.orange.copy(alpha = 0.14f) else Color.Transparent)
                            .iosTap(haptic = true) { open = p }
                            .padding(horizontal = 10.dp, vertical = 9.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(p.short, color = if (on) CamSkin.amber else CamSkin.inkDim, fontSize = 10.sp)
                            Spacer(Modifier.weight(1f))
                            Text(
                                if (supported) value else "—",
                                color = when {
                                    !supported -> CamSkin.inkFaint.copy(alpha = 0.5f)
                                    manual -> CamSkin.amber
                                    else -> CamSkin.ink
                                },
                                fontSize = 12.5.sp, fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
                row(CamParam.Ev, CamRulerSpec.evLabel(ev.toFloat(), evStep), ev != 0, true)
                row(
                    CamParam.Shutter,
                    CamRulerSpec.shutterLabel(shutterNs.toFloat()),
                    manualShutter, caps?.manualSensor == true,
                )
                row(CamParam.Iso, iso.toString(), manualIso, caps?.manualSensor == true)
                row(CamParam.Focus, CamRulerSpec.focusLabel(diopter), manualFocus, caps?.manualFocus == true)
                row(
                    CamParam.Awb,
                    CamRulerSpec.awbPresets.firstOrNull { it.first == awbMode }?.second ?: "自动",
                    awbMode != CaptureRequest.CONTROL_AWB_MODE_AUTO, true,
                )
            }
            Spacer(Modifier.width(16.dp))
            // ---- 右：刻度尺 ----
            Box(Modifier.weight(1f)) {
                when (open) {
                    CamParam.Ev -> CamRuler(
                        title = "曝光补偿",
                        values = (caps?.evRange ?: (-6..6)).map { it.toFloat() },
                        label = { CamRulerSpec.evLabel(it, evStep) },
                        selected = ev.toFloat(),
                        onSelect = { onEv(it.toInt()) },
                        onClose = onBack,
                        hint = "整体提亮或压暗，不改变景深与噪点",
                        onAuto = { onEv(0) },
                        autoActive = ev == 0,
                    )
                    CamParam.Shutter -> if (caps?.manualSensor == true) CamRuler(
                        title = "快门",
                        values = CamRulerSpec.shutterValues(caps.shutterRange),
                        label = { CamRulerSpec.shutterLabel(it) },
                        selected = shutterNs.toFloat(),
                        onSelect = { onShutter(it.toLong()) },
                        onClose = onBack,
                        hint = "越慢越亮，但手抖会糊",
                        onAuto = onAutoShutter,
                        autoActive = !manualShutter,
                    ) else UnsupportedRuler("快门", "这颗镜头没有开放手动快门（HAL 未声明 MANUAL_SENSOR）", onClose = onBack)
                    CamParam.Iso -> if (caps?.manualSensor == true) CamRuler(
                        title = "感光度",
                        values = CamRulerSpec.isoValues(caps.isoRange),
                        label = { CamRulerSpec.isoLabel(it) },
                        selected = iso.toFloat(),
                        onSelect = { onIso(it.toInt()) },
                        onClose = onBack,
                        hint = "越高越亮，噪点也越多",
                        onAuto = onAutoIso,
                        autoActive = !manualIso,
                    ) else UnsupportedRuler("感光度", "这颗镜头没有开放手动 ISO（HAL 未声明 MANUAL_SENSOR）", onClose = onBack)
                    CamParam.Focus -> if (caps?.manualFocus == true) CamRuler(
                        title = "对焦",
                        values = CamRulerSpec.focusValues(caps.minFocusDiopter),
                        label = { CamRulerSpec.focusLabel(it) },
                        selected = diopter,
                        onSelect = { onFocus(it) },
                        onClose = onBack,
                        hint = "拖到某个距离就固定住，不会再被自动对焦抢走",
                        onAuto = onAutoFocus,
                        autoActive = !manualFocus,
                    ) else UnsupportedRuler("对焦", "这颗镜头是固定焦点", onClose = onBack)
                    CamParam.Awb -> CamRuler(
                        title = "白平衡",
                        values = CamRulerSpec.awbPresets.indices.map { it.toFloat() },
                        label = { CamRulerSpec.awbPresets[it.toInt()].second },
                        selected = CamRulerSpec.awbPresets.indexOfFirst { it.first == awbMode }
                            .coerceAtLeast(0).toFloat(),
                        onSelect = { onAwb(CamRulerSpec.awbPresets[it.toInt()].first) },
                        onClose = onBack,
                        hint = "日光灯偏绿、阴天偏蓝 —— 选对场景颜色才正",
                        onAuto = { onAwb(CaptureRequest.CONTROL_AWB_MODE_AUTO) },
                        autoActive = awbMode == CaptureRequest.CONTROL_AWB_MODE_AUTO,
                    )
                }
            }
        }
        Spacer(Modifier.height(20.dp))
    }
}

// ================================================================ 冲洗

@Composable
fun PageSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    fmt: (Float) -> String,
    onChange: (Float) -> Unit,
) {
    val span = range.endInclusive - range.start
    val step = if (steps > 0) span / (steps + 1) else 0f
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, color = CamSkin.inkDim, fontSize = 10.5.sp)
            Spacer(Modifier.weight(1f))
            Mono(fmt(value), CamSkin.amber, 10f)
        }
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(26.dp)
                .pointerInput(range, steps) {
                    fun emit(x: Float) {
                        val f = (x / size.width.toFloat()).coerceIn(0f, 1f)
                        var v = range.start + f * span
                        if (step > 0f) v = range.start + (Math.round((v - range.start) / step) * step)
                        onChange(v.coerceIn(range.start, range.endInclusive))
                    }
                    detectTapGestures { emit(it.x) }
                }
                .pointerInput(range, steps) {
                    detectHorizontalDragGestures { change, _ ->
                        val f = (change.position.x / size.width.toFloat()).coerceIn(0f, 1f)
                        var v = range.start + f * span
                        if (step > 0f) v = range.start + (Math.round((v - range.start) / step) * step)
                        onChange(v.coerceIn(range.start, range.endInclusive))
                    }
                }
        ) {
            val cy = size.height / 2f
            val t = ((value - range.start) / span).coerceIn(0f, 1f)
            val kx = size.width * t
            drawLine(Color.White.copy(alpha = 0.10f), Offset(0f, cy), Offset(size.width, cy), 3.dp.toPx(), cap = StrokeCap.Round)
            drawLine(CamSkin.orange, Offset(0f, cy), Offset(kx, cy), 3.dp.toPx(), cap = StrokeCap.Round)
            drawCircle(CamSkin.paper, radius = 7.dp.toPx(), center = Offset(kx, cy))
            drawCircle(CamSkin.orange, radius = 3.5.dp.toPx(), center = Offset(kx, cy))
        }
    }
}

@Composable
fun AdjustPage(cfg: CamCfg, onBack: () -> Unit) {
    CamPageFrame(
        title = "冲洗",
        subtitle = "这几项都进查找表 —— 改完取景器里就是成片的样子",
        onBack = onBack,
    ) {
        // ---- 总闸 ----
        //
        // 用户的原话是"画面好像是带了滤镜"。它确实是：取景器里一直叠着这一卷的
        // 查找表 + 光晕 + 颗粒 + 暗角。这里给一个**总开关**，一按就直通 ——
        // 想看清底片本身（或交给主界面去冲洗）时不用逐条拖回 0。
        PageSection("取景滤镜")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PageChip("按胶片显示", cfg.previewFilter) { cfg.previewFilter = true }
            PageChip("直通（不套滤镜）", !cfg.previewFilter) { cfg.previewFilter = false }
        }
        Text(
            if (cfg.previewFilter) "取景器里就是这一卷冲出来的样子；下面各条都能微调。"
            else "取景器只显示底片本身，颗粒/光晕/暗角全部关掉。拍照和冲洗不受影响。",
            color = CamSkin.inkFaint, fontSize = 9.sp, lineHeight = 13.sp,
            modifier = Modifier.padding(top = 5.dp),
        )

        PageSection("显影")
        PageSlider("增感 / 减感", cfg.look.pushEv, -1f..2f, 5,
            { if (abs(it) < 0.05f) "标准" else String.format(Locale.US, "%+.1f EV", it) }
        ) { cfg.look = cfg.look.copy(pushEv = it) }
        PageSlider("密度曲线", cfg.look.gamma, 0.85f..1.20f, 6,
            { String.format(Locale.US, "γ %.2f", it) }
        ) { cfg.look = cfg.look.copy(gamma = it) }
        PageSlider("CC 品红 ↔ 绿", cfg.look.ccM, -18f..18f, 11,
            { if (abs(it) < 0.2f) "中性" else String.format(Locale.US, "%+.0f M", it) }
        ) { cfg.look = cfg.look.copy(ccM = it) }
        PageSlider("CC 黄 ↔ 蓝", cfg.look.ccY, -18f..18f, 11,
            { if (abs(it) < 0.2f) "中性" else String.format(Locale.US, "%+.0f Y", it) }
        ) { cfg.look = cfg.look.copy(ccY = it) }

        PageSection("取景质感", "不属于查找表的部分：光在乳剂层里横向散射的样子")
        PageSlider("胶片强度", cfg.mix, 0f..1f, 10, { "${(it * 100).roundToInt()}%" }) { cfg.mix = it }
        PageSlider("颗粒", cfg.grain, 0f..0.08f, 8, { "${(it / 0.08f * 100).roundToInt()}%" }) { cfg.grain = it }
        PageSlider("光晕", cfg.halation, 0f..1f, 10, { "${(it * 100).roundToInt()}%" }) { cfg.halation = it }
        PageSlider("眩光", cfg.glow, 0f..1f, 10, { "${(it * 100).roundToInt()}%" }) { cfg.glow = it }
        PageSlider("暗角", cfg.vignette, 0f..1f, 10, { "${(it * 100).roundToInt()}%" }) { cfg.vignette = it }

        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            PageChip("全部复位", false) {
                cfg.look = CamLut.CamLook()
                cfg.mix = 1f; cfg.grain = 0.022f; cfg.halation = 0.35f
                cfg.glow = 0.18f; cfg.vignette = 0.16f
            }
        }
        Spacer(Modifier.height(24.dp))
    }
}

// ================================================================ 设置

@Composable
fun SettingsPage(
    cfg: CamCfg,
    caps: CamCaps?,
    previewInfo: String,
    tweaks: List<CamVendor.Tweak>,
    enabledTweaks: Set<String>,
    rollCount: Int,
    rollFrames: Int,
    curRoll: FilmRoll?,
    /** 这颗镜头能不能真出 RAW（否则开关是灰的，理由写在下面一行）。 */
    rawCapable: Boolean,
    onToggleTweak: (String, Boolean) -> Unit,
    sound: Boolean,
    onSound: (Boolean) -> Unit,
    onRolls: () -> Unit,
    onAdjust: () -> Unit,
    onLens: () -> Unit,
    onBack: () -> Unit,
) {
    CamPageFrame(
        title = "设置",
        subtitle = "每一项都来自这台机器真实上报的能力",
        onBack = onBack,
    ) {
        PageSection("镜头")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PageChip("选择镜头", false) { onLens() }
            Text(
                "$previewInfo · 传感器 ${caps?.sensorOrientation ?: 90}°",
                color = CamSkin.inkFaint, fontSize = 9.sp,
                modifier = Modifier.align(Alignment.CenterVertically),
            )
        }

        PageSection("画幅与像素", "取景器按所选比例出流；画面只做等比裁切，永远不会变形")
        val ratios = listOf(4f / 3f, 16f / 9f, 1f)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ratios.forEach { r ->
                PageChip(CamOpticsLabels.aspectLabel(r), abs(cfg.aspect - r) < 0.02f) { cfg.aspect = r }
            }
        }
        Spacer(Modifier.height(8.dp))
        val mpOptions = remember(caps?.captureSizes, cfg.aspect) {
            val out = ArrayList<Int>()
            val at = caps?.captureSizes.orEmpty().filter {
                abs(it.width.toFloat() / it.height - cfg.aspect) / cfg.aspect < 0.03f
            }
            for (s in at) {
                val mp = ((s.width.toLong() * s.height) / 1_000_000L).toInt()
                if (out.none { abs(it - mp) <= 1 }) out += mp
            }
            out.sorted().takeLast(7).reversed()
        }
        if (mpOptions.isNotEmpty()) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                // 第一档永远是"最高"：默认就选它。相机不该在用户不知情时悄悄把
                // 五千万像素压成一千二百万 —— 那正是上一版的毛病。
                PageChip("最高", cfg.maxMp == 0) { cfg.maxMp = 0 }
                mpOptions.take(4).forEach { mp ->
                    PageChip("${mp}MP", cfg.maxMp == mp) { cfg.maxMp = mp }
                }
            }
            Spacer(Modifier.height(6.dp))
            Text(
                if (mpOptions.isEmpty()) "正在读取这台机器能出的尺寸…"
                else "最高 = 这颗 sensor 能出的最大尺寸（${mpOptions.first()}MP）",
                color = CamSkin.inkFaint, fontSize = 8.5.sp, lineHeight = 11.5.sp,
            )
            Spacer(Modifier.height(8.dp))
        }
        val heifOk = HeifExport.available && (cfg.maxMp == 0 || cfg.maxMp <= 16)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PageChip("JPEG", !cfg.heif) { cfg.heif = false }
            PageChip("HEIF", cfg.heif, enabled = heifOk) { cfg.heif = true }
        }
        Text(
            when {
                !HeifExport.available -> "本机没有 HEVC 编码器，只能用 JPEG"
                !heifOk -> "超过 16MP 时 HEIF 关闭：编码要先整张解码，48MP 会吃掉两百多兆内存"
                else -> "HEIF 体积约为 JPEG 的一半，画质相同"
            },
            color = CamSkin.inkFaint, fontSize = 8.5.sp, lineHeight = 11.5.sp,
            modifier = Modifier.padding(top = 4.dp),
        )

        PageSection(
            "RAW（DNG）",
            "开着的时候，每次快门除了 JPEG 之外再写一份真正的 DNG：传感器原始的 Bayer 数据，" +
                "连同黑电平、白电平、中性色矩阵、当次曝光的 ISO / 快门 / 镜头暗角校正一起封进文件。" +
                "它不是「把 JPEG 改个后缀」—— 拿去给别的软件也能当 RAW 解。",
        )
        PageRow(
            if (rawCapable) "拍照时同时存 RAW" else "这台机器不出 RAW",
            if (rawCapable) "多占约 20–30MB 一张；DNG 走传感器全幅，不受画幅裁切影响"
            else "HAL 没有声明 RAW 能力，或这颗镜头给不出 RAW_SENSOR 尺寸",
        ) {
            DvToggle(checked = cfg.raw && rawCapable, enabled = rawCapable, onChange = { cfg.raw = it })
        }

        PageSection("取景辅助")
        PageRow("网格", "三分线构图，或更密的九宫") {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("关", "三分", "九宫").forEachIndexed { i, t ->
                    PageChip(t, cfg.grid == i) { cfg.grid = i }
                }
            }
        }
        PageRow("水平仪", "端平时中间那条线会变亮；按屏幕方向判，不按机身竖横") {
            DvToggle(checked = cfg.level, onChange = { cfg.level = it })
        }
        PageRow(
            "长焦防果冻",
            "预览时请求更高帧率，HAL 会换到读出更快的 sensor 模式，斜切减半。" +
                "50 Hz 灯光下若出现横带，关掉它。",
        ) {
            DvToggle(checked = cfg.teleSmooth, onChange = { cfg.teleSmooth = it })
        }
        PageRow("定时", "按下快门后倒数") {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(0, 3, 10).forEach { t ->
                    PageChip(if (t == 0) "关" else "${t}s", cfg.timer == t) { cfg.timer = t }
                }
            }
        }
        PageRow("前置镜像", "只影响取景，存下来的照片不镜像") {
            DvToggle(checked = cfg.mirrorFront, onChange = { cfg.mirrorFront = it })
        }
        val ctx = LocalContext.current
        PageRow("机械声", "开关、拨盘、快门都有声音，并与震动同步") {
            DvToggle(checked = sound, onChange = { onSound(it); Feel.toggle(ctx) })
        }

        PageSection(
            "取景方向 · 后置",
            "画面姿态由 SurfaceTexture 的变换矩阵决定（HAL 给的旋转与镜像全在里面）。" +
                "正常情况下「自动」就是对的；只有极少数机型给错，才用下面几档硬拧。",
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(-1, 0, 90, 180, 270).forEach { v ->
                PageChip(if (v < 0) "自动" else "$v°", cfg.orientRear == v) { cfg.orientRear = v }
            }
        }
        // 前后摄各一份：这类错通常只出在一颗镜头上。共用一份时，为修前摄拧的
        // 180° 会把本来正确的后摄一起拧歪。
        Spacer(Modifier.height(10.dp))
        PageSection(
            "取景方向 · 前置",
            "前置单独一份。若前置画面上下颠倒，且「自动」也救不回来，就在这里补 180°。",
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(-1, 0, 90, 180, 270).forEach { v ->
                PageChip(if (v < 0) "自动" else "$v°", cfg.orientFront == v) { cfg.orientFront = v }
            }
        }
        Spacer(Modifier.height(8.dp))
        PageRow("取景镜像", "左右颠倒时打开（与 180° 组合可覆盖全部翻转）") {
            DvToggle(checked = cfg.mirrorPreview, onChange = { cfg.mirrorPreview = it })
        }

        PageSection("照片方向", "只影响存下来的照片。拍照时按「传感器角度 − 屏幕旋转」实时计算")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(0, 90, 180, 270).forEach { v ->
                PageChip(if (v == 0) "自动" else "$v°", cfg.photoRot == v) { cfg.photoRot = v }
            }
        }

        PageSection("输出")
        PageRow("保存到系统相册", "关掉则只留在应用内（底片模式）") {
            DvToggle(checked = cfg.saveGallery, onChange = { cfg.saveGallery = it })
        }

        PageSection("厂商参数 · ${CamVendor.label}", "HAL 私有的开关，按实际探测结果给")
        if (tweaks.isEmpty()) {
            Text("这台机器没有探测到可调的私有接口", color = CamSkin.inkFaint, fontSize = 9.sp)
        } else {
            for (t in tweaks) {
                PageRow(t.name, t.hint) {
                    DvToggle(checked = t.id in enabledTweaks, onChange = { onToggleTweak(t.id, it) })
                }
            }
        }

        PageSection("胶卷", "相机拍的每一张都落进卷里。一卷一支胶片、一个张数，拍满自动换下一卷")
        PageRow(
            "当前这一卷",
            if (curRoll != null) {
                "${curRoll.name} · ${curRoll.stockLabel} · ${curRoll.count}/${curRoll.capacity} 张"
            } else "所有卷都拍满了，下一次快门自动装新卷",
        ) {
            PageChip("打开柜子", false) { onRolls() }
        }
        PageRow("共 ${rollCount} 卷 · 底片 ${rollFrames} 张", "随时可以打开任一卷挑照片冲洗，不必等拍完") {
            Text("—", color = CamSkin.inkFaint, fontSize = 10.sp)
        }
        PageRow("每卷张数", "135 标准卷是 36 张；拍得少可以选 12/24。改完只影响新装的卷") {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(12, 24, 36).forEach { n ->
                    PageChip("$n", cfg.rollLen == n) { cfg.rollLen = n }
                }
            }
        }

        PageSection(
            "底片（为冲洗引擎）",
            "开着的时候，相机不在机内做锐化和强降噪：边缘不预加光晕、纹理不被抹平。" +
                "冲洗引擎要的是尽量中立的输入，它自己会按胶片的密度曲线和光谱响应去成像。" +
                "关掉则回到相机厂那套「讨喜」的输出。",
        )
        PageRow("底片中立", "轻锐化 / 不涂抹降噪 / 高质量色差校正 / 场景与特效关") {
            DvToggle(checked = cfg.engineFit, onChange = {
                cfg.engineFit = it
                Feel.toggle(ctx)
            })
        }

        PageSection("取景外观", "只影响取景器的查找表；成片的影调在主界面调")
        PageRow("取景滤镜", "关掉就是直通：不套查找表，也不加光晕 / 颗粒 / 暗角") {
            DvToggle(checked = cfg.previewFilter, onChange = {
                cfg.previewFilter = it
                Feel.toggle(ctx)
            })
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PageChip("取景冲洗参数", false) { onAdjust() }
        }
        Spacer(Modifier.height(28.dp))
    }
}

/** 色卡用的 IntArray(ARGB) → Compose Color 列表。 */
private fun IntArray.toColors(): List<Color> = List(size) { Color(this[it]) }
