package com.spektra.android

import android.hardware.camera2.CaptureRequest
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.text.TextStyle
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
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.drawText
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
            Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0xFFFFE6BF).copy(alpha = 0.06f)))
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
            .background(if (on) CamSkin.orange.copy(alpha = 0.9f) else Color(0xFFFFE6BF).copy(alpha = 0.06f))
            .border(
                1.dp,
                if (on) Color.Transparent else Color(0xFFFFE6BF).copy(alpha = 0.08f),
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
    onRefresh: () -> Unit,
) {
    val back = lenses.filter { it.facing == android.hardware.camera2.CameraCharacteristics.LENS_FACING_BACK }
    val front = lenses.filter { it.facing != android.hardware.camera2.CameraCharacteristics.LENS_FACING_BACK }
    CamPageFrame(
        title = "镜头",
        subtitle = "已检测到 ${lenses.size} 颗镜头 · 后摄 ${back.size} 颗 / 前摄 ${front.size} 颗",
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
                        .background(if (on) CamSkin.orange.copy(alpha = 0.13f) else Color(0xFFFFE6BF).copy(alpha = 0.035f))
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

        val ctx = LocalContext.current
        var customId by remember { mutableStateOf("") }
        Spacer(Modifier.height(8.dp))
        Text("手动添加镜头 ID（数字，部分机型把镜头藏在系统列表外）",
            color = CamSkin.inkFaint, fontSize = 8.5.sp)
        Spacer(Modifier.height(4.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            BasicTextField(
                value = customId,
                onValueChange = { customId = it.filter { c -> c.isDigit() }.take(3) },
                singleLine = true,
                textStyle = TextStyle(color = CamSkin.ink, fontSize = 11.sp),
                modifier = Modifier.weight(1f)
                    .clip(RoundedCornerShape(8.dp))
                    .background(CamSkin.keyFace)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
            )
            Spacer(Modifier.width(6.dp))
            Box(
                Modifier.clip(RoundedCornerShape(8.dp)).background(CamSkin.orange)
                    .iosTap { if (CamProbe.addCustomLensId(ctx, customId)) { customId = ""; onRefresh() } }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            ) {
                Text("加入", color = CamSkin.bodyInk, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            "恢复被禁用的镜头",
            color = CamSkin.amber, fontSize = 9.sp,
            modifier = Modifier.iosTap {
                CamProbe.clearBlacklist(ctx)
                onRefresh()
            },
        )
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
                    ) else UnsupportedRuler("快门", "当前镜头不支持手动快门", onClose = onBack)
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
                    ) else UnsupportedRuler("感光度", "当前镜头不支持手动 ISO", onClose = onBack)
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
            // [r148.2] 和主界面读数杆同一套：1px 基线 + 短刻度 + 2dp 琥珀
            // 已走段 + 3×16dp 游标。原来这条 3dp 粗轨 + 一颗双层圆点，是
            // 全仓最后一种"音量推子"的画法，和别处刚统一的刻度尺对不上。
            val cy = size.height / 2f
            val t = ((value - range.start) / span).coerceIn(0f, 1f)
            val kx = size.width * t
            drawLine(Dv.separator, Offset(0f, cy), Offset(size.width, cy), 1.dp.toPx())
            val n = (steps + 1).coerceIn(1, 24)
            for (i in 0..n) {
                val x = size.width * i / n
                val hh = 2.5.dp.toPx()
                drawLine(Dv.separator, Offset(x, cy - hh), Offset(x, cy + hh), 1.dp.toPx())
            }
            drawLine(Dv.accent, Offset(0f, cy), Offset(kx, cy), 2.dp.toPx(), cap = StrokeCap.Round)
            drawRoundRect(
                color = Dv.accent,
                topLeft = Offset(kx - 1.5.dp.toPx(), cy - 8.dp.toPx()),
                size = GeomSize(3.dp.toPx(), 16.dp.toPx()),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(1.5.dp.toPx()),
            )
        }
    }
}

@Composable
fun AdjustPage(cfg: CamCfg, onBack: () -> Unit) {
    CamPageFrame(
        title = "冲洗",
        subtitle = "以下参数写入查找表，取景器实时显示成片效果",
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

// ================================================================ 胶片选择（r155）

/**
 * 一支胶片的包装外观（r155）。
 *
 * 真实胶卷的盒子各不相同：Portra 是奶油黄、Gold 是亮金带红、Ektar 是深蓝、
 * Superia 是绿、Velvia 是黑盒绿标、Tri-X 黑白、CineStill 黑盒红标、电影卷橙盒。
 * 这里把这些辨识特征画出来 —— 每支胶片有它自己的样子，不是同一个盒子换颜色。
 */
private data class FilmPackage(
    val body: Color,        // 盒身底色
    val band: Color,        // 标签主色带
    val band2: Color,       // 第二条色带（对比色）
    val ink: Color,         // 印在色带上的字/线
    val style: Int,         // 0 横带 1 竖带 2 斜角 3 大字
    val code: String,       // 包装上的短代号（如 400 / G / E100）
)

private fun filmPackage(id: String, label: String): FilmPackage {
    // 从型号名里抓出 400 / 800 / 100 这类数字，画在胶卷标签上当"速度"。
    // 同一系列（如 Portra）靠它区分 —— 400 和 800 不再是一个模子。
    val speed = Regex("(1600|3200|800|400|200|160|125|100f|100|64|50)").find(label)?.value
        ?: Regex("_(1600|3200|800|400|200|160|125|100|64|50)(?:_|$)").find(id)?.value
        ?: ""
    fun withSpeed(base: FilmPackage) = if (speed.isEmpty()) base else base.copy(code = speed)
    // [r171.9.96] 保留每支胶片独有的真实包装版式，色值统一压进暗房暖调区间：
    // 奶油黄 / 琥珀金 / 赭红 / 橄榄绿 / 暖炭，避免冷蓝与高饱和色块破坏整体温度。
    // 黑白银盐：暖炭盒 + 象牙 / 赭红，型号数字很大
    if (isBwFilm(id)) return withSpeed(when {
        id.contains("tri_x") || id.contains("trix") -> FilmPackage(
            Color(0xFF1C1612), Color(0xFFEDE0CC), Color(0xFFB94A36), Color(0xFF1A120C), 3, "400")
        id.contains("hp5") -> FilmPackage(
            Color(0xFF1C1612), Color(0xFFE2D4BC), Color(0xFFAE3F2D), Color(0xFF1A120C), 3, "HP5")
        id.contains("tmax") -> FilmPackage(
            Color(0xFF201914), Color(0xFFD6CCBC), Color(0xFF7A5A3C), Color(0xFF1A120C), 3, "TM")
        else -> FilmPackage(
            Color(0xFF1C1612), Color(0xFFE2D4BC), Color(0xFF947C63), Color(0xFF1A120C), 3, "BW")
    })
    // 电影卷 / Vision：琥珀橙盒 + 深焙斜条
    if (id == "kodak_2383" || id == "kodak_2393" || id.startsWith("kodak_vision3") ||
        id.startsWith("fujifilm_eterna") || id.startsWith("fujifilm_f_64d"))
        return withSpeed(FilmPackage(Color(0xFFC8702A), Color(0xFFE8A24D), Color(0xFF2C1C10), Color(0xFF1A1208), 2, "V3"))
    // CineStill：暖炭盒 + 赭红竖标
    if (id.startsWith("cinestill"))
        return withSpeed(FilmPackage(Color(0xFF17110D), Color(0xFFC44A32), Color(0xFFEDE0CC), Color(0xFFFFF4E4), 1, "CS"))
    // 反转片：暖炭盒 + 品牌色标
    if (id.startsWith("fujifilm_velvia")) return withSpeed(FilmPackage(
        Color(0xFF17120E), Color(0xFF5B8C4A), Color(0xFFDFB44C), Color(0xFFFFF4E4), 2, "V"))
    if (id.startsWith("fujifilm_provia")) return withSpeed(FilmPackage(
        Color(0xFF17120E), Color(0xFF6E8A8E), Color(0xFFEDE0CC), Color(0xFFFFF4E4), 2, "P"))
    if (id.startsWith("kodak_ektachrome") || id.startsWith("kodak_kodachrome")) return withSpeed(FilmPackage(
        Color(0xFF17120E), Color(0xFF5C8086), Color(0xFFDFB44C), Color(0xFFFFF4E4), 2, "E"))
    // Kodak 负片：按系列分
    if (id.contains("portra")) return withSpeed(FilmPackage(
        Color(0xFFE9D6A4), Color(0xFFB48B52), Color(0xFF6E4E2E), Color(0xFF2E1E0E), 0, "P"))
    if (id.contains("gold") || id.contains("ultramax")) return withSpeed(FilmPackage(
        Color(0xFFE5AE32), Color(0xFFBE4830), Color(0xFFF0D98A), Color(0xFFFFF4E4), 1, "G"))
    if (id.contains("ektar")) return withSpeed(FilmPackage(
        Color(0xFF24485E), Color(0xFF78A2A6), Color(0xFFEDE0CC), Color(0xFF12242E), 0, "E100"))
    if (id.contains("supra") || id.contains("vrga")) return withSpeed(FilmPackage(
        Color(0xFF2A1E16), Color(0xFFB94730), Color(0xFFEDE0CC), Color(0xFFFFF4E4), 1, "S"))
    if (id.startsWith("kodak")) return withSpeed(FilmPackage(
        Color(0xFFDEC04E), Color(0xFFB4452C), Color(0xFFEDE0CC), Color(0xFF2A1C0E), 0, "K"))
    // Fujifilm 负片：深橄榄绿盒
    if (id.startsWith("fujifilm")) return withSpeed(FilmPackage(
        Color(0xFF33704A), Color(0xFFEDE0CC), Color(0xFFBE4830), Color(0xFF12291A), 0, "F"))
    return withSpeed(FilmPackage(Color(0xFFC9A227), Color(0xFF8C6A1E), Color(0xFFEDE0CC), Color(0xFF2A1C0E), 0, "—"))
}

/** 判断底色明暗，给包装上的印字自动选深焙 / 象牙色，保证对比度。 */
private fun Color.isDarkFilm(): Boolean {
    val r = (red * 255).toInt(); val g = (green * 255).toInt(); val b = (blue * 255).toInt()
    return (r * 299 + g * 587 + b * 114) / 1000 < 138
}

/**
 * 半拟物胶片盒体（r171.9.96）：每支胶片专属的版式色带 + 暖光纸盒厚度 +
 * 顶部黄铜卷轴柄 + 底部片门齿孔。主界面胶片卡、相机选片页、引擎二胶片卡共用，
 * 不再是「一张白卡 + 一道细线」。
 */
private fun DrawScope.drawFilmBoxBody(pkg: FilmPackage, withSpool: Boolean = true) {
    val w = size.width; val h = size.height
    if (w <= 0f || h <= 0f) return
    val r = androidx.compose.ui.geometry.CornerRadius(minOf(w, h) * 0.075f)
    val px = 1.dp.toPx()
    val bodyBrush = Brush.verticalGradient(
        0f to lift(pkg.body, 0.14f),
        0.45f to pkg.body,
        1f to sink(pkg.body, 0.15f),
    )
    drawRoundRect(bodyBrush, topLeft = Offset.Zero, size = GeomSize(w, h), cornerRadius = r)

    val bandBrush = Brush.verticalGradient(
        0f to lift(pkg.band, 0.10f),
        1f to sink(pkg.band, 0.09f),
    )
    val spoolH = if (withSpool) h * 0.075f else 0f
    val top = spoolH + h * 0.06f
    val bodyH = h - top - h * 0.10f
    when (pkg.style) {
        0 -> { // 横带（Portra / Kodak / Fuji）
            drawRect(bandBrush, topLeft = Offset(0f, top + bodyH * 0.22f),
                size = GeomSize(w, bodyH * 0.50f))
            drawRect(pkg.band2, topLeft = Offset(0f, top + bodyH * 0.72f),
                size = GeomSize(w, bodyH * 0.10f))
        }
        1 -> { // 竖带（Gold / CineStill / Supra）
            drawRect(bandBrush, topLeft = Offset(0f, top),
                size = GeomSize(w * 0.50f, bodyH * 0.88f))
            drawRect(pkg.band2, topLeft = Offset(w * 0.50f, top),
                size = GeomSize(w * 0.11f, bodyH * 0.88f))
        }
        2 -> { // 斜带（Vision / Velvia / Ektachrome）
            drawRect(bandBrush, topLeft = Offset(0f, top + bodyH * 0.20f),
                size = GeomSize(w, bodyH * 0.52f))
            drawLine(pkg.band2, Offset(0f, top + bodyH * 0.78f),
                Offset(w, top + bodyH * 0.44f), strokeWidth = bodyH * 0.10f)
        }
        else -> { // 黑白大字（Tri-X / HP5 / T-Max）
            drawRect(bandBrush, topLeft = Offset(0f, top + bodyH * 0.14f),
                size = GeomSize(w, bodyH * 0.58f))
            drawRect(pkg.band2, topLeft = Offset(0f, top + bodyH * 0.74f),
                size = GeomSize(w, bodyH * 0.11f))
        }
    }

    // 盒体上下受光与内沿：纸盒有厚度，不是平涂色块
    drawRoundRect(
        brush = Brush.verticalGradient(
            0f to Color(0xFFFFF3DF).copy(alpha = 0.34f),
            0.35f to Color.Transparent,
            1f to Color(0xFF2A1405).copy(alpha = 0.26f),
        ),
        topLeft = Offset(px * 0.5f, px * 0.5f),
        size = GeomSize(w - px, h - px), cornerRadius = r,
        style = Stroke(width = px),
    )
    drawRoundRect(
        Color(0xFFFFF3DF).copy(alpha = 0.12f),
        topLeft = Offset(px * 1.6f, px * 1.6f),
        size = GeomSize(w - px * 3.2f, h - px * 3.2f),
        cornerRadius = androidx.compose.ui.geometry.CornerRadius((r.x - px * 1.6f).coerceAtLeast(0f)),
        style = Stroke(width = 0.6.dp.toPx()),
    )

    // 顶部卷轴柄：一小截黄铜，交代「这是一卷胶片」
    if (withSpool) {
        val sw = w * 0.18f
        val sx = (w - sw) / 2f
        drawRoundRect(
            brush = Brush.verticalGradient(
                0f to Color(0xFFF1D7A2),
                0.5f to Color(0xFFC79A5B),
                1f to Color(0xFF8A5E2C),
            ),
            topLeft = Offset(sx, 0f), size = GeomSize(sw, spoolH + 1.dp.toPx()),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(1.5.dp.toPx()),
        )
    }
    // 底部片门齿孔：细小圆角方孔
    val pitch = 6.dp.toPx()
    val n = (w / pitch).toInt().coerceIn(4, 10)
    val holeW = minOf(2.4.dp.toPx(), pitch * 0.44f)
    val startX = (w - (n - 1) * (pitch - holeW) - holeW) / 2f
    val hy = h - 3.2.dp.toPx()
    for (i in 0 until n) {
        val hx = startX + i * (pitch - holeW)
        drawRoundRect(
            Color(0xFF2A1405).copy(alpha = 0.42f),
            topLeft = Offset(hx, hy), size = GeomSize(holeW, holeW),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(holeW * 0.25f),
        )
    }
}

/**
 * 24dp 的胶卷小图标，给底部那颗胶片圆键用（r155 / r171.9.96）。
 * 画的是当前这支胶片的真实包装色带，一眼可辨是哪一卷。
 */
@Composable
fun FilmBoxIcon(id: String, modifier: Modifier = Modifier) {
    val pkg = filmPackage(id, "")
    Canvas(modifier) {
        drawFilmBoxBody(pkg, withSpool = true)
    }
}

/**
 * 一支胶片的包装盒画面（r157 / r171.9.96），主界面空状态与引擎二胶片卡复用。
 * 和相机选片页同一个 [filmPackage] 数据源 —— 每支胶片一眼分得开。
 */
@Composable
fun FilmPackageArt(id: String, modifier: Modifier = Modifier, showSpeed: Boolean = true) {
    val pkg = filmPackage(id, "")
    val speed = Regex("(?<!\\d)(50|100|160|200|400|800|1600|3200)(?!\\d)").find(id)?.value ?: ""
    val mark = speed.ifEmpty { if (id.contains("endura")) "E" else if (id.contains("crystal")) "CA" else "P" }
    val brandText = when {
        id.startsWith("fujifilm") -> "FUJIFILM"
        isBwFilm(id) -> "B&W"
        id.contains("endura") || id.contains("crystal") -> "PAPER"
        id.startsWith("cinestill") -> "CINESTILL"
        else -> "KODAK"
    }
    val bandInk = if (pkg.band.isDarkFilm()) Color(0xFFFFF4E4) else Color(0xFF2A1C10)
    Box(modifier) {
        Canvas(Modifier.fillMaxSize()) { drawFilmBoxBody(pkg, withSpool = true) }
        Text(brandText, color = bandInk, fontSize = 7.sp, fontWeight = FontWeight.Black,
            letterSpacing = 1.sp, maxLines = 1,
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 10.dp))
        if (showSpeed) {
            Text(mark, color = bandInk, fontSize = 21.sp, fontWeight = FontWeight.Black,
                fontFamily = Dv.mono, maxLines = 1,
                modifier = Modifier.align(Alignment.Center))
        }
    }
}

@Composable
private fun FilmCartridge(id: String, label: String, selected: Boolean, onClick: () -> Unit) {
    val ctx = LocalContext.current
    val speed = Regex("(?<!\\d)(50|100|160|200|400|800|1600|3200)(?!\\d)").find(label)?.value ?: ""
    val model = label.replace(Regex("\\s*(·.*|ISO\\s*\\d+|\\d{2,4})$"), "").trim()
        .replace(Regex("\\s+"), " ").take(16).uppercase()
    val brand = when {
        id.startsWith("cinestill") -> "CS"
        isBwFilm(id) -> "BW"
        id.startsWith("fujifilm") -> "FUJI"
        id == "kodak_2383" || id == "kodak_2393" || id.startsWith("kodak_vision3") ||
        id.startsWith("fujifilm_eterna") -> "VISION"
        else -> "KODAK"
    }
    // [r171.9.96] 恢复并升级每支胶片专属包装：盒身色、色带版式、卷轴柄、齿孔
    // 与半拟物受光，全部暖调；文字用标准 Compose Text 叠层，自动收缩不溢出。
    val pkg = filmPackage(id, label)
    val bandInk = if (pkg.band.isDarkFilm()) Color(0xFFFFF4E4) else Color(0xFF2A1C10)
    val brandLabel = when (brand) {
        "CS" -> "CINESTILL"
        "BW" -> "B&W"
        "FUJI" -> "FUJIFILM"
        "VISION" -> "VISION"
        else -> "KODAK"
    }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .width(112.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(if (selected) Color(0xFFE9A444).copy(alpha = 0.12f)
                        else Color(0xFFFFF3DF).copy(alpha = 0.04f))
            .border(
                if (selected) 2.dp else 1.dp,
                if (selected) Color(0xFFE9A444) else Color(0xFFFFE6BF).copy(alpha = 0.12f),
                RoundedCornerShape(12.dp),
            )
            .iosTap(haptic = false) { Feel.tap(ctx); onClick() }
            .padding(vertical = 9.dp, horizontal = 6.dp),
    ) {
        Box(Modifier.fillMaxWidth().height(64.dp)) {
            Canvas(Modifier.fillMaxSize()) { drawFilmBoxBody(pkg, withSpool = true) }
            Text(
                brandLabel, color = bandInk, fontSize = 6.5.sp, fontWeight = FontWeight.Black,
                letterSpacing = 0.8.sp, maxLines = 1,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 8.dp),
            )
            Text(
                speed.ifEmpty { pkg.code }, color = bandInk, fontSize = 22.sp,
                fontWeight = FontWeight.Black, fontFamily = Dv.mono,
                maxLines = 1, modifier = Modifier.align(Alignment.Center),
            )
            Text(
                model.take(14), color = bandInk.copy(alpha = 0.85f), fontSize = 6.5.sp,
                fontWeight = FontWeight.Bold, letterSpacing = 0.3.sp, maxLines = 1,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 4.dp),
            )
        }
        Spacer(Modifier.height(5.dp))
        Text(
            label, color = if (selected) Color(0xFFF2B75E) else CamSkin.ink,
            fontSize = 10.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
        )
    }
}

/**
 * 相机底部的胶片浮现面板（r154）。
 *
 * 用户不要单独一页 —— 点取景器右下那颗胶片圆键，这块就从底下浮上来，
 * 占操作台那么大的地方；挑一支胶卷，立刻回到快门，取景器已经换成那支的样子。
 * 相纸不在这里选：按胶片的官方推荐自动配，冲洗时再改。
 */
@Composable
fun FilmPickerSheet(
    currentFilm: String,
    onPick: (String, Int) -> Unit,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    var scope by remember { mutableStateOf(0) } // 0=仅下一张 1=装整卷
    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0xFF0A0502).copy(alpha = 0.55f))
            .iosTap(haptic = false) { onDismiss() },
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                .background(Color(0xFF211913))
                .border(1.dp, Color(0xFFFFDDA8).copy(alpha = 0.10f), RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                .iosTap(haptic = false) { /* 吃掉点击，别穿透到背景关闭 */ }
                .padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 16.dp),
        ) {
            // 标题行
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("胶片", color = CamSkin.ink, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(8.dp))
                Text(
                    "当前 " + (FILM_VARIANTS.firstOrNull { it.id == currentFilm }?.label ?: currentFilm),
                    color = CamSkin.inkFaint, fontSize = 9.5.sp,
                )
                Spacer(Modifier.weight(1f))
                PageChip("仅这张", scope == 0) { scope = 0 }
                Spacer(Modifier.width(5.dp))
                PageChip("整卷", scope == 1) { scope = 1 }
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier.size(28.dp).clip(RoundedCornerShape(14.dp))
                        .background(Color(0xFFFFE6BF).copy(alpha = 0.08f))
                        .iosTap(haptic = false) { onDismiss() },
                    contentAlignment = Alignment.Center,
                ) { Text("×", color = CamSkin.inkDim, fontSize = 16.sp) }
            }
            Spacer(Modifier.height(10.dp))
            Text(
                if (scope == 0) "点胶片即时生效，可连续点几支比较 · 拍完这张自动回本卷" else "点胶片即时生效，可连续点几支比较 · 整卷都用它",
                color = CamSkin.inkFaint, fontSize = 9.sp,
            )
            Spacer(Modifier.height(6.dp))
            // 胶卷卡片：按品牌分组，横向滚动
            Column(Modifier.height(240.dp).verticalScroll(rememberScrollState())) {
                FILM_GROUPS.forEach { g ->
                    Label(g.name, CamSkin.amber.copy(alpha = 0.85f), 9f, 1.4f)
                    Spacer(Modifier.height(4.dp))
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.horizontalScroll(rememberScrollState()).padding(bottom = 8.dp),
                    ) {
                        g.variants.forEach { v ->
                            FilmCartridge(v.id, v.label, v.id == currentFilm) {
                                // 相纸自动配推荐值（用户不在这里选），只回传胶片+作用域
                                onPick(v.id, scope)
                            }
                        }
                    }
                }
            }
        }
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
    onBurst: () -> Unit,
    burstCount: Int,
    stackMode: Int,
    stackCount: Int,
    virtualAperture: Float,
    onStackMode: (Int) -> Unit,
    onStackCount: (Int) -> Unit,
    onVirtualAperture: (Float) -> Unit,
    livePhoto: Boolean,
    onLivePhoto: (Boolean) -> Unit,
    volumeKeyAction: Int,
    saveGps: Boolean,
    onVolumeKeyAction: (Int) -> Unit,
    onSaveGps: (Boolean) -> Unit,
    onBackup: () -> Unit,
    onRestore: () -> Unit,
    dcpNames: List<String>,
    dcpSelected: String?,
    onImportDcp: () -> Unit,
    onSelectDcp: (String?) -> Unit,
    onBack: () -> Unit,
) {
    CamPageFrame(
        title = "设置",
        subtitle = "以下参数由设备实际能力决定",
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

        PageSection("计算摄影", "多帧对齐融合：降噪/细节增强/多重曝光在快门后汇总成一张，不逐张进卷")
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PageChip("关", stackMode == Computational.OFF) { onStackMode(Computational.OFF) }
            PageChip("降噪", stackMode == Computational.DENOISE) { onStackMode(Computational.DENOISE) }
            PageChip("细节增强", stackMode == Computational.SUPER_RES) { onStackMode(Computational.SUPER_RES) }
            PageChip("多重曝光", stackMode == Computational.MULTI_EXPOSURE) {
                onStackMode(Computational.MULTI_EXPOSURE)
            }
        }
        if (stackMode != Computational.OFF) {
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PageChip("$stackCount 帧", false) {
                    onStackCount(if (stackCount >= 10) 2 else stackCount + 1)
                }
            }
        }
        // 纯高速连拍：和多帧共用同一个 burst 通道，放在这里避免再开一个重复分区。
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PageChip(
                if (burstCount > 0) "停止连拍 $burstCount" else "高速连拍 10 张",
                burstCount > 0,
            ) { onBurst() }
        }

        PageSection("虚拟光圈", "按对焦距离模拟焦外渐虚；f 值越小越虚，0 = 关闭")
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(0f, 2f, 2.8f, 4f, 5.6f).forEach { f ->
                PageChip(if (f == 0f) "关" else "f/${f.toInt()}", virtualAperture == f) {
                    onVirtualAperture(f)
                }
            }
        }

        PageSection("实况照片", "按快门前后各取一小段取景帧，封进 JPEG；HEIF 与计算摄影叠加时自动跳过")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PageChip("实况 ${if (livePhoto) "开" else "关"}", livePhoto) { onLivePhoto(!livePhoto) }
        }

        PageSection("备份", "只备份相机与实验偏好，不含胶卷和照片")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PageChip("备份设置", false) { onBackup() }
            PageChip("还原设置", false) { onRestore() }
        }

        PageSection("操作", "音量键与位置只影响本机拍照；位置只写进 JPEG EXIF")
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("原样" to 0, "快门" to 1, "曝光" to 2, "变焦" to 3).forEach { (label, v) ->
                PageChip(label, volumeKeyAction == v) { onVolumeKeyAction(v) }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PageChip("位置 ${if (saveGps) "写入" else "不写"}", saveGps) { onSaveGps(!saveGps) }
        }

        PageSection("相机色彩配置 DCP", "只作用于取景预览；导入的 DCP 不会随 APK 分发")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PageChip("导入 DCP", false) { onImportDcp() }
            PageChip("关闭", dcpSelected == null) { onSelectDcp(null) }
        }
        dcpNames.forEach { name ->
            PageChip(name.removeSuffix(".dcp").take(18), dcpSelected == name) { onSelectDcp(name) }
        }

        PageSection("画幅与像素", "取景器按所选比例出流；画面只做等比裁切，永远不会变形")
        val ratios = listOf(4f / 3f, 16f / 9f, 1f, 65f / 24f, 21f / 9f)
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
                if (mpOptions.isEmpty()) "正在读取可用拍摄尺寸…"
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
                !heifOk -> "超过 16MP 时 HEIF 不可用：全尺寸解码占用内存过高"
                else -> "HEIF 体积约为 JPEG 的一半，画质相同"
            },
            color = CamSkin.inkFaint, fontSize = 8.5.sp, lineHeight = 11.5.sp,
            modifier = Modifier.padding(top = 4.dp),
        )

        PageSection(
            "RAW（DNG）",
            "每次拍摄额外保存一份原始 DNG，包含曝光与校正参数，可供其他软件按 RAW 处理。",
        )
        PageRow(
            if (rawCapable) "拍照时同时存 RAW" else "当前设备不支持 RAW",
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
        val ctx = LocalContext.current
        PageRow("机械声", "开关、拨盘、快门都有声音，并与震动同步") {
            DvToggle(checked = sound, onChange = { onSound(it); Feel.toggle(ctx) })
        }

        PageSection(
            "取景方向 · 后置",
            "取景方向由系统自动判定，仅个别机型需要手动校正。",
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
        PageSection("镜像", "只影响取景画面，已保存照片不受影响。两档是异或：只开一个才翻转")
        PageRow("前置镜像", "默认开：前置像照镜子那样。多数手机出厂就是这个行为") {
            DvToggle(checked = cfg.mirrorFront, onChange = { cfg.mirrorFront = it })
        }
        PageRow("取景额外翻转", "当前后摄都左右颠倒、且方向校正救不回来时再开") {
            DvToggle(checked = cfg.mirrorPreview, onChange = { cfg.mirrorPreview = it })
        }

        PageSection("照片方向", "仅影响已保存照片；拍摄时按传感器与屏幕角度实时校正")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(0, 90, 180, 270).forEach { v ->
                PageChip(if (v == 0) "自动" else "$v°", cfg.photoRot == v) { cfg.photoRot = v }
            }
        }

        PageSection("输出")
        PageRow("保存到系统相册", "关闭后仅保存在应用内") {
            DvToggle(checked = cfg.saveGallery, onChange = { cfg.saveGallery = it })
        }
        PageRow("JPEG 质量", "底片是冲洗的输入，越高越保留影调余量；100 体积最大") {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(85, 90, 95, 100).forEach { q ->
                    PageChip("$q", cfg.quality == q) { cfg.quality = q }
                }
            }
        }

        PageSection("厂商参数 · ${CamVendor.label}", "HAL 私有的开关，按实际探测结果给")
        if (tweaks.isEmpty()) {
            Text("未检测到可调节的厂商私有接口", color = CamSkin.inkFaint, fontSize = 9.sp)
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
        PageRow("取景滤镜", "关闭后取景器直通，不套用查找表、光晕、颗粒与暗角") {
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
