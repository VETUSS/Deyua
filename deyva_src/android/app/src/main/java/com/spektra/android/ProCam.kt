package com.spektra.android

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

/**
 * 取景界面（r138）。
 *
 * 这一版把机内相机从「一台横着拿的塑料小机器」换成了**竖屏的测光/取景台**：
 * 上半是取景卡（圆角、投影、发丝内沿），卡上压着两层读数 —— 左上曝光四参数
 * 加一条直方图，卡底是快门/光圈选择器；下半是操作台，四排：画幅与白平衡、
 * 两根可拖的刻度轨、三颗圆键、底部分段。
 *
 * ## 为什么要有「皮肤」
 *
 * 同一套版，两层色。浅色是纸（米白、发丝边、投影浅），深色是机背（近黑、
 * 白 8% 描边、发光弱）。两套不是把颜色反一下：浅色靠**阴影**分层次，深色靠
 * **描边**分层次 —— 深色界面加阴影只会糊成一团黑。所以 [CamLook] 把
 * 「这个底色上该用什么来分层」也一起带上了（[CamLook.cardEdge] 与 [CamLook.shadowTint]）。
 *
 * ## 渲染
 *
 * 用户明确说过「可以加重渲染，不用在乎 app 大小」，所以这里没有走省事的平涂：
 * 取景卡是两层投影（大范围环境光 + 近距接触影）、每个面板都有内沿高光与外沿发丝、
 * 刻度轨的游标是带辉光的琥珀色、快门键按下时投影同时收小。全部是实时画的，
 * 没有一张位图。
 */
class CamLook(
    val dark: Boolean,
    val page: Color,
    val card: Color,
    val sunken: Color,
    val edge: Color,
    val ink: Color,
    val ink2: Color,
    val ink3: Color,
    val amber: Color,
    val glass: Color,
    val glassEdge: Color,
    val glassInk: Color,
    val glassInk2: Color,
    val histogramWell: Color,
    val histInk: Color,
    val shadowTint: Color,
    /**
     * 压在取景画面上的**读数**玻璃（r139）。
     *
     * 比 [glass] 更透一档：这块片子在画面正中偏上，太实等于拿一块板把构图挡住。
     * 透明之后靠三样东西保可读性 —— 顶亮底暗的一层膜、一圈发丝边、字自带
     * 一层 1.5dp 的暗影（见 [CamReadout]）。玻璃感不靠不透明度，靠边和膜。
     */
    val hud: Color,
    val hudEdge: Color,
)

/** 相纸：银盐暖白、焙褐字、赭色发丝边、暖投影。 */
val CamLight = CamLook(
    dark = false,
    // [r171.9.95] 与 Dv 银盐相纸同步：把 r94 抽掉的温度还给相机页
    page = Color(0xFFF3E9D9),      // 银盐相纸
    card = Color(0xFFFBF3E6),
    sunken = Color(0xFFE9DAC3),
    edge = Color(0x266B4A2B),
    ink = Color(0xFF2A1C12),
    ink2 = Color(0xFF5C4634),
    ink3 = Color(0xFF755A43),
    amber = Color(0xFF8A4708),     // 深琥珀（AA 5.4:1）
    glass = Color(0xE8F3E9D9),
    glassEdge = Color(0x406B4A2B),
    glassInk = Color(0xFF2A1C12),
    glassInk2 = Color(0xFF5C4634),
    histogramWell = Color(0xFFE9DAC3),
    histInk = Color(0xFF2A1C12),
    shadowTint = Color(0x244A2E16),
    hud = Color(0xA6F3E9D9),
    hudEdge = Color(0x406B4A2B),
)

/** 机背：暖炭片基、钨丝光描边、安全灯琥珀。 */
val CamDark = CamLook(
    dark = true,
    page = Color(0xFF15100C),      // 暖炭片基
    card = Color(0xFF211913),
    sunken = Color(0xFF18110C),
    edge = Color(0x26FFDDA8),
    ink = Color(0xFFF7EDE0),
    ink2 = Color(0xFFD4BEAA),
    ink3 = Color(0xFFAD937C),
    amber = Color(0xFFE9A444),     // 暗房安全灯琥珀
    glass = Color(0x8C15100C),
    glassEdge = Color(0x26FFDDA8),
    glassInk = Color(0xFFF7EDE0),
    glassInk2 = Color(0xB0F7EDE0),
    histogramWell = Color(0x400A0502),
    histInk = Color(0xFFFFF1D6),
    shadowTint = Color(0xE60A0502),
    hud = Color(0x5E15100C),
    hudEdge = Color(0x26FFDDA8),
)

// ================================================================ 取景卡

/**
 * 取景卡：一块挖出来的玻璃。
 *
 * 三层：大范围环境影（24dp，很远很淡）+ 近距接触影（3dp，很实）+ 1dp 内沿。
 * 少一层就会露馅：只有大投影时卡片像漂着，只有接触影时像贴纸。
 */
@Composable
fun CamFinder(look: CamLook, modifier: Modifier, content: @Composable BoxScope.() -> Unit) {
    val shape = RoundedCornerShape(28.dp)
    Box(
        modifier
            .shadow(
                elevation = if (look.dark) 18.dp else 22.dp,
                shape = shape, clip = false,
                ambientColor = look.shadowTint, spotColor = look.shadowTint,
            )
            .shadow(
                elevation = 2.dp, shape = shape, clip = false,
                ambientColor = look.shadowTint, spotColor = look.shadowTint,
            )
            // [r171.9.92] 日光态补一圈 1px 暖灰外沿：黑取景面压在米白纸上时，
            // 单靠投影边界太硬，发丝边把它收成一块嵌进去的玻璃。
            .then(if (look.dark) Modifier
                  else Modifier.border(1.dp, Color(0x2E000000), shape))
            .clip(shape)
            .background(Color(0xFF050506)),
    ) {
        content()
        // 内沿：一圈 1dp 的白，只在深色底上读得出"这块玻璃被切过边"。
        Box(
            Modifier.matchParentSize().drawWithContent {
                drawContent()
                val w = 1.dp.toPx()
                drawRoundRect(
                    color = if (look.dark) Color(0xFFFFF1D6).copy(alpha = 0.10f)
                    else Color(0xFFFFF1D6).copy(alpha = 0.38f),
                    topLeft = Offset(w / 2f, w / 2f),
                    size = Size(size.width - w, size.height - w),
                    cornerRadius = CornerRadius(27.dp.toPx()),
                    style = Stroke(w),
                )
            }
        )
    }
}

/** 压在取景画面上的浮层卡片（曝光读数、测光键）。 */
@Composable
fun CamOverlayCard(
    look: CamLook,
    modifier: Modifier = Modifier,
    radius: Dp = 15.dp,
    fill: Color = look.glass,
    edge: Color = look.glassEdge,
    content: @Composable BoxScope.() -> Unit,
) {
    val shape = RoundedCornerShape(radius)
    Box(modifier.clip(shape).background(fill)) {
        // 顶亮底暗的一层膜：真玻璃浮在画面上时，上沿总比下沿亮一档。
        // 读数卡更透之后，这层膜还要负责"把字和画面隔开一点点"。
        Box(
            Modifier.matchParentSize().background(
                Brush.verticalGradient(
                    listOf(Color(0xFFFFF1D6).copy(alpha = if (look.dark) 0.10f else 0.24f), Color.Transparent),
                )
            )
        )
        content()
        Box(
            Modifier.matchParentSize().drawWithContent {
                drawContent()
                val w = 1.dp.toPx()
                drawRoundRect(
                    color = edge,
                    topLeft = Offset(w / 2f, w / 2f),
                    size = Size(size.width - w, size.height - w),
                    cornerRadius = CornerRadius((radius.value - 0.5f).dp.toPx()),
                    style = Stroke(w),
                )
            }
        )
    }
}

// ================================================================ 直方图

/**
 * 亮度直方图。
 *
 * 画的是**面积**，不是一排柱子：柱子读得出分布，面积读得出"糊在中间"还是
 * "两头都到"。填充用垂直渐变（顶亮底透），再压一条 40% 的实心，边界才不发虚。
 */
@Composable
fun CamHistogram(bins: IntArray, look: CamLook, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        if (bins.isEmpty() || size.width <= 0f) return@Canvas
        val n = bins.size
        val maxV = (bins.maxOrNull() ?: 0).coerceAtLeast(1).toFloat()
        // 1/3 刻线：读阴影/中间调/高光用，不画网格也能看出三段。
        listOf(0.25f, 0.5f, 0.75f).forEach { f ->
            drawLine(
                color = look.histInk.copy(alpha = 0.09f),
                start = Offset(size.width * f, 0f),
                end = Offset(size.width * f, size.height),
                strokeWidth = 0.7.dp.toPx(),
            )
        }
        val p = Path().apply {
            moveTo(0f, size.height)
            for (i in 0 until n) {
                val v = bins[i] / maxV
                // 0.06 的底噪：全黑的画面也留一条基线，不然这块地方看着像没画
                val h = (size.height * (0.06f + v * 0.94f)).coerceIn(0f, size.height)
                val x = size.width * i / (n - 1).coerceAtLeast(1)
                // 用二次曲线连点：直方图的高频噪声不该被读成折线图
                if (i == 0) lineTo(x, size.height - h) else {
                    val px = size.width * (i - 0.5f) / (n - 1).coerceAtLeast(1)
                    quadraticTo(px, size.height - h, x, size.height - h)
                }
            }
            lineTo(size.width, size.height)
            close()
        }
        drawPath(
            p,
            Brush.verticalGradient(
                listOf(
                    look.histInk.copy(alpha = 0.96f),
                    look.histInk.copy(alpha = 0.48f),
                )
            ),
        )
        drawPath(p, look.histInk.copy(alpha = 0.40f), style = Stroke(0.8.dp.toPx()))
    }
}

// ================================================================ 读数

/**
 * 一小格读数：上面 7sp 的字距拉开的标签，下面 13.5sp 的值。
 *
 * r139 起**整格居中**。旧版是左对齐 + 每格自己定宽，于是四格并排时每列的
 * 起点都不一样：`f/1.8` 和 `1/6400` 左缘对齐，但 `ISO` 那列却从上一列的
 * 右边界开始，眼睛看到的是一排长短不齐的线。改成等宽 + 居中之后，四格自动
 * 排成一张 2×2 的表。
 */
@Composable
fun CamReadout(
    label: String,
    value: String,
    look: CamLook,
    modifier: Modifier = Modifier,
    width: Dp = 58.dp,
    hot: Boolean = false,
) {
    Column(modifier.width(width), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            label,
            color = look.glassInk2,
            fontSize = 7.sp,
            fontWeight = FontWeight.Medium,
            letterSpacing = 0.9.sp,
            maxLines = 1,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
        Spacer(Modifier.height(2.dp))
        Text(
            value,
            color = if (hot) look.amber else look.glassInk,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.SemiBold,
            // 玻璃更透之后，浅色画面上白字会发糊；1.5dp 的暗影把字从画面里
            // 拔出来，又不会像描边那样显脏。
            style = TextStyle(
                fontFeatureSettings = Dv.TABULAR,
                shadow = if (look.dark) {
                    androidx.compose.ui.graphics.Shadow(
                        Color(0xFF140A03).copy(alpha = 0.55f),
                        Offset(0f, 0.5f),
                        blurRadius = 3f,
                    )
                } else {
                    androidx.compose.ui.graphics.Shadow(
                        Color(0xFFFFF1D6).copy(alpha = 0.7f),
                        Offset(0f, 0.5f),
                        blurRadius = 3f,
                    )
                },
            ),
            maxLines = 1,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

// ================================================================ 测光模式键

/**
 * 取景卡右上角那颗：**测光模式**（r139）。
 *
 * 上一版这颗是"AE/AF 锁定"，标签写「中央重点」—— 但第三排左边那颗也是锁定，
 * 两颗键做同一件事，而"中央重点"四个字看起来像在说测光模式却又不能换模式。
 *
 * 现在它只做测光：矩阵 / 中央 / 点测，点一下轮一档。锁定全部交给第三排左边那颗。
 * 三档在引擎侧是真的有区别（AE 区域 全画面 / 55% / 16%，见 CamEngine.setMeterMode），
 * 不是换了个字。
 */
@Composable
fun CamMeterModeKey(mode: Int, look: CamLook, onClick: () -> Unit) {
    // 只写两个字。上一版写"矩阵测光 / 中央测光 / 点测光"四个字塞进 62dp，
    // 7.5sp 还带字距，挤成一排糊字 —— 圆键里放不下第四个汉字。
    // "矩阵 / 中央 / 点测"是相机上的通用叫法，两个字反而更快认。
    val label = when (mode) {
        1 -> "中央"
        2 -> "点测"
        else -> "矩阵"
    }
    // 只有点测/中央（真的在"挑一块"）时给一点琥珀，矩阵是默认状态，保持中性
    val ink = if (mode == 0) look.glassInk else look.amber
    CamOverlayCard(look, Modifier.size(width = 58.dp, height = 50.dp), radius = 14.dp) {
        Column(
            Modifier.fillMaxSize().iosTap(pressScale = 0.94f, pressDim = 0.7f, haptic = true, onClick = onClick),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            ProGlyph(ProIcon.Meter, ink, Modifier.size(16.dp))
            Spacer(Modifier.height(3.dp))
            Text(
                label,
                color = ink,
                fontSize = 8.5.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.6.sp,
                maxLines = 1,
            )
        }
    }
}

// ================================================================ 快门选择器

/**
 * 卡底那条：中间是当前快门（大、白底、描边），两边是前后一档（小、灰）。
 *
 * 中间那格原来上面一行写的是**光圈**（f/1.8）。手机镜头的光圈是固定的，那个数字
 * 既不能调也不会变 —— 占着卡上最贵的一格只是装饰。r139 换成**曝光补偿 EV**：
 * 它是卡面上最该随时看见的一个数（手动时变琥珀），点整格仍然是"快门回自动"。
 */
@Composable
fun CamZoomStrip(
    look: CamLook,
    labels: List<String>,
    current: Int,
    onPick: (Int) -> Unit,
) {
    // r161：像原相机那样把焦段**列出来**（0.5× / 1× / 2× …），点哪个切哪个 ——
    // 不再是"按一下动一下"的读数。档多时横向滚动，当前那枚琥珀实心。
    Row(
        Modifier
            .horizontalScroll(rememberScrollState())
            // [r171.9.93] 焦段槽走机加工凹槽，档位键走微拉丝 + 琥珀铭牌
            .instrumentWell(16.dp, base = look.hud, depth = 0.10f)
            .border(1.dp, look.hudEdge, RoundedCornerShape(16.dp))
            .padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        labels.forEachIndexed { k, lab ->
            val on = k == current
            Box(
                Modifier
                    .height(28.dp)
                    .width(if (lab.length > 3) 46.dp else 38.dp)
                    .clip(RoundedCornerShape(11.dp))
                    .background(if (on) look.amber else Color.Transparent)
                    .then(if (on) Modifier.machinedOverlay(11.dp, grain = false) else Modifier)
                    .iosTap(haptic = false) { onPick(k) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    lab, color = if (on) Color(0xFF14140F) else look.ink,
                    fontSize = 11.sp, fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                    style = TextStyle(fontFeatureSettings = Dv.TABULAR), maxLines = 1,
                )
            }
        }
    }
}

@Composable
fun CamShutterSelector(
    look: CamLook,
    ev: String,
    evManual: Boolean,
    shutter: String,
    prev: String?,
    next: String?,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onAuto: () -> Unit,
) {
    // r159：取景卡底部不再铺三格快门轮 + EV 副行 —— 那套信息在操作台第二排
    // 和底部"ISO·快门"里各有一份，取景卡上再放一遍就是三处重复，还压住画面。
    // 这里只留一枚小读数：快门值 + 手动时的一个琥珀点，点一下回自动。
    val shape = RoundedCornerShape(9.dp)
    Box(
        Modifier
            .height(30.dp)
            .width(88.dp)
            .shadow(4.dp, shape, clip = false, ambientColor = look.shadowTint, spotColor = look.shadowTint)
            .clip(shape)
            .background(Color(0xF7F5EFFF))
            .border(1.dp, Color(0xFFFFF1D6).copy(alpha = 0.9f), shape)
            .machinedOverlay(9.dp)
            .iosTap(pressScale = 0.96f, pressDim = 0.9f, haptic = true, onClick = onAuto),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                shutter, color = Color(0xFF14140F), fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                style = TextStyle(fontFeatureSettings = Dv.TABULAR), maxLines = 1,
            )
            if (evManual) {
                Spacer(Modifier.width(4.dp))
                Box(Modifier.size(4.dp).clip(CircleShape).background(Color(0xFFB4700F)))
            }
        }
    }
}

@Composable
private fun ShutterNeighbor(text: String?, look: CamLook, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.fillMaxHeight().iosTap(pressDim = 0.4f, onClick = onClick).padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text ?: "·",
            color = look.glassInk2, fontSize = 11.sp,
            style = TextStyle(fontFeatureSettings = Dv.TABULAR),
        )
    }
}

/** 取景卡两个下角的取景框角标。 */
@Composable
fun CamBrackets(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val arm = 15.dp.toPx()
        val w = 1.4.dp.toPx()
        val c = color
        // 左下
        drawLine(c, Offset(0f, size.height - arm), Offset(0f, size.height), w)
        drawLine(c, Offset(0f, size.height), Offset(arm, size.height), w)
        // 右下
        drawLine(c, Offset(size.width, size.height - arm), Offset(size.width, size.height), w)
        drawLine(c, Offset(size.width, size.height), Offset(size.width - arm, size.height), w)
    }
}

// ================================================================ 操作台零件

/** 圆角胶囊键（画幅、白平衡）。 */
@Composable
fun CamPillKey(
    look: CamLook,
    modifier: Modifier = Modifier,
    on: Boolean = false,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    val shape = RoundedCornerShape(50)
    var pressed by remember { mutableStateOf(false) }
    Box(
        modifier
            // 立体感三件套（r142，照参考图）：外投影 + 上亮下暗的渐变 + 顶部一道
            // 高光弧。少任何一件，键就"贴"在底上 —— 参考图里每颗键都是浮起来的。
            .shadow(
                elevation = if (look.dark) 7.dp else 5.dp, shape = shape, clip = false,
                ambientColor = look.shadowTint, spotColor = look.shadowTint,
            )
            .clip(shape)
            .background(Brush.verticalGradient(domeFill(look, on)))
            .border(1.dp, if (on) look.amber.copy(alpha = 0.7f) else rimInk(look), shape)
            // [r171.9.93] 追加机加工微拉丝 + 内沿倒角 + 按压受光翻转
            .machinedOverlay(50.dp, pressed = pressed)
            .iosTap(pressScale = 0.95f, pressDim = 0.8f, haptic = true,
                onPressedChange = { pressed = it }, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        // r158.1：**胶囊里不画任何高光弧**。渐变(domeFill)+描边(rimInk)+投影已经
        // 把"浮起来"表达完了，再叠一道弧在窄胶囊上就是一条横穿文字的白线 ——
        // 用户两次报的就是它。圆键(CamRoundKey)留弧，那是"磨过的金属边"。
        content()
    }
}

/** 圆键（闪光、翻转、胶片）。 */
@Composable
fun CamRoundKey(
    look: CamLook,
    size: Dp,
    on: Boolean = false,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    var pressed by remember { mutableStateOf(false) }
    Box(
        Modifier
            .size(size)
            .shadow(
                elevation = if (look.dark) 9.dp else 6.dp, shape = CircleShape, clip = false,
                ambientColor = look.shadowTint, spotColor = look.shadowTint,
            )
            .clip(CircleShape)
            .background(Brush.verticalGradient(domeFill(look, on)))
            .border(1.dp, if (on) look.amber.copy(alpha = 0.7f) else rimInk(look), CircleShape)
            // [r171.9.93] 同心机加工内刻环 + 微拉丝 + 按压材质翻转
            .machinedOverlay(100.dp, pressed = pressed)
            .iosTap(pressScale = 0.93f, pressDim = 0.8f, haptic = true,
                onPressedChange = { pressed = it }, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        // 顶部高光弧：圆键的"磨过的边"
        Box(
            Modifier.matchParentSize().drawWithContent {
                drawContent()
                drawArc(
                    color = Color(0xFFFFF1D6).copy(alpha = if (look.dark) 0.16f else 0.55f),
                    startAngle = 195f, sweepAngle = 150f, useCenter = false,
                    topLeft = Offset(1.dp.toPx(), 1.dp.toPx()),
                    size = Size(this.size.width - 2.dp.toPx(), this.size.height - 2.dp.toPx()),
                    style = Stroke(1.dp.toPx(), cap = StrokeCap.Round),
                )
            }
        )
        content()
    }
}

/**
 * 键面的渐变：上亮下暗。参考图上每一颗键的顶边都亮一档、底边压一档，
 * 这是"凸面"最省事的表达；平涂的背景无论加多少投影都还是"贴纸"。
 */
private fun domeFill(look: CamLook, on: Boolean): List<Color> = if (look.dark) {
    if (on) listOf(Color(0xFF463425), Color(0xFF241A12))
    else listOf(Color(0xFF36271C), Color(0xFF1A120C))
} else {
    // [r171.9.92] 日光键面降白：原 #FFFFFF 在米白页面上刺眼，改纸白阶梯
    if (on) listOf(Color(0xFFFBF3E6), Color(0xFFEBDCC4))
    else listOf(Color(0xFFF8EEDD), Color(0xFFEDE0CB))
}

/** 键的描边：深色用白 13%；日光用暖灰发丝（白描边在柔白键面上等于没有）。 */
private fun rimInk(look: CamLook): Color =
    if (look.dark) Color(0xFFFFF1D6).copy(alpha = 0.13f) else Color(0x2E6B4726)

/**
 * 档位格 —— 三格步进器（r142）。
 *
 * ## 为什么把转盘扔掉
 *
 * 前几版一直在做"能滑的轮子"（先是三格字、再是滑动窗口、再是连续游标）：
 * 手势是对的，但它要求**精确拖** —— 手指要在 34dp 的格子里走准，还得记住每格
 * 对应的档。用户的原话是「很反人类」。轮子适合手感，不适合在 5 寸屏上选一个
 * 确定的值。
 *
 * 这一版回到相机本来的做法：**左一格 / 当前 / 右一格**（和取景卡底下那条
 * 快门选择器同一个语汇）。用法只有三件事：
 *
 *   · 点左 / 右那两格 = 退一档 / 进一档（按下就生效，不用等抬手）；
 *   · 按住不放 = 每 90ms 继续走一档（长列表不用点二十下）；
 *   · 点中间那个数 = 回第 0 档（A / 自动）。
 *
 * 想快还能横扫：在整格上左右拖，14dp 一档（不显示任何滑动动画，数字直接换）。
 *
 * 样式照参考图：格子是一条深色内嵌条，当前值**琥珀色 + 单位后缀**（"28 MM"），
 * 两侧是灰的小字，下面一排点表示在整段范围里的位置（当前那点变琥珀并升高）。
 */
@Composable
fun CamRailRow(
    look: CamLook,
    labels: List<String>,
    index: Int,
    caption: String,
    onIndex: (Int) -> Unit,
    modifier: Modifier = Modifier,
    unit: String? = null,
    /** 长按回调（焦段曾用它弹镜头列表；r162 起焦段改走 fineTune）。 */
    onLongPress: (() -> Unit)? = null,
    /** r162：只有焦段轨开长按微调浮层，其余轨长按什么都不做。 */
    fineTune: Boolean = false,
) {
    val n = labels.size
    val i = index.coerceIn(0, (n - 1).coerceAtLeast(0))
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val idxNow = androidx.compose.runtime.rememberUpdatedState(i)
    val nNow = androidx.compose.runtime.rememberUpdatedState(n)
    val onIndexNow = androidx.compose.runtime.rememberUpdatedState(onIndex)
    val longPressNow = androidx.compose.runtime.rememberUpdatedState(onLongPress)
    val u = unit ?: caption

    // r160：拖动游标（连续档位）。null = 没在拖，画在整档 i 上；
    // 非 null = 手指正按着，RailDots 直接画这个连续值 —— 不经过弹簧、不吸附，
    // 这是"跟手"的关键（旧版过弹簧，字永远慢手指几十毫秒）。
    var dragPos by remember { mutableFloatStateOf(Float.NaN) }
    val dragging = !dragPos.isNaN()
    // 长按中间值 → 弹微调浮层（没有专用 onLongPress 的轨用它）
    var fineOpen by remember { mutableStateOf(false) }
    var pointerMoved by remember { mutableStateOf(false) }

    // 按住连发（左右箭头区，保留为拖动的单点替代）。
    var hold by remember { mutableIntStateOf(0) }
    var holdAt by remember { mutableLongStateOf(0L) }
    fun step(dir: Int) {
        val target = (idxNow.value + dir).coerceIn(0, (nNow.value - 1).coerceAtLeast(0))
        if (target != idxNow.value) { onIndexNow.value(target); Feel.detent(ctx) }
    }
    val stepRef = rememberUpdatedState<(Int) -> Unit> { d -> step(d) }
    LaunchedEffect(Unit) {
        while (true) {
            kotlinx.coroutines.delay(80)
            val now = android.os.SystemClock.uptimeMillis()
            val held = now - holdAt
            if (hold != 0 && held > 6000) hold = 0
            if (hold != 0 && held > 420) stepRef.value(hold)
            // r161.2：长按检测放在这里（独立协程），不在 pointerInput 的
            // awaitPointerEvent 循环里 —— down 时立即跳档会触发重组，
            // 手势循环里的轮询可能丢事件，长按就永远触发不了。
            if (fineTune && holdAt != 0L && hold == 0 && held > 480 && !fineOpen &&
                !pointerMoved) {
                fineOpen = true; Feel.detent(ctx)
            }
        }
    }

    // 显示值：拖动时读 dragPos（连续的），否则读整档 i。
    val shownIdx = if (dragging) dragPos.roundToInt().coerceIn(0, n - 1) else i
    val labelNow = labels.getOrElse(shownIdx) { "—" }

    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier
            // r160：整个轨就是一个手势场。拖和点写在**同一个 awaitEachGesture**
            // 里 —— detectTapGestures 会先吃掉 down，detectHorizontalDragGestures
            // 只认未消费的 down，两个 detector 并存必然互相抢，这正是旧版
            // "有时候点得动、有时候点不动"的根因。
            // key 用 Unit 而不是 index：拖一次值就变，拿 index 作 key 会重建节点、
            // 把手势连同抬手一起丢掉（连发停不下来就是这么来的）。
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val w = size.width.toFloat()
                    val x0 = down.position.x
                    val downAt = android.os.SystemClock.uptimeMillis()
                    holdAt = downAt
                    pointerMoved = false
                    var moved = false
                    var longFired = false
                    var lastX = x0
                    // r161：整条轨就是刻度尺，**点哪到哪**（指向准确），拖动连续跟手。
                    // 档位由 x 在轨宽上的位置直接换算，不再分"箭头区/数值区"。
                    fun posToIndex(x: Float): Float {
                        if (nNow.value <= 1) return 0f
                        val pad = w * 0.06f
                        return (((x - pad) / (w - pad * 2f)) * (nNow.value - 1))
                            .coerceIn(0f, (nNow.value - 1).toFloat())
                    }
                    // 按下即跳到触点档位（点哪到哪）
                    val hit = posToIndex(x0)
                    dragPos = hit
                    onIndexNow.value(hit.roundToInt().coerceIn(0, nNow.value - 1))
                    Feel.detent(ctx)
                    try {
                        while (true) {
                            val ev = awaitPointerEvent()
                            val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                            val dx = ch.position.x - lastX
                            if (kotlin.math.abs(ch.position.x - x0) > 4f) { moved = true; pointerMoved = true }
                            if (moved) {
                                val cur = if (dragPos.isNaN()) posToIndex(x0) else dragPos
                                dragPos = (cur + dx / ((w - w * 0.12f) / (nNow.value - 1).toFloat().coerceAtLeast(1f)))
                                    .coerceIn(0f, (nNow.value - 1).toFloat())
                                onIndexNow.value(dragPos.roundToInt().coerceIn(0, nNow.value - 1))
                            }
                            lastX = ch.position.x
                            // 长按 = 按住 480ms 且总位移 < 12px（容忍轻微抖动）。
                            // 不能用 moved：adb/手指的微小抖动会把它置 true，
                            // 于是长按永远触发不了（用户报的"长按没反应"）。
                            val totalDx = kotlin.math.abs(ch.position.x - x0)
                            if (totalDx < 12f && !longFired &&
                                android.os.SystemClock.uptimeMillis() - downAt > 480) {
                                longFired = true
                            }
                            if (!ch.pressed) break
                        }
                    } finally {
                        if (longFired) {
                            Feel.detent(ctx)
                            if (fineTune) fineOpen = true
                            else longPressNow.value?.invoke()
                        } else if (!dragPos.isNaN()) {
                            val t = dragPos.roundToInt().coerceIn(0, nNow.value - 1)
                            onIndexNow.value(t); Feel.detent(ctx)
                        }
                        dragPos = Float.NaN
                        hold = 0; holdAt = 0L; pointerMoved = false
                    }
                }
            }
            .clip(shape)
            .background(look.sunken)
            .border(1.dp, if (look.dark) look.edge else Color(0x26000000), shape)
            .padding(horizontal = 6.dp, vertical = 5.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            RailSide(
                text = if (shownIdx > 0) labels[shownIdx - 1] else null,
                dir = -1, look = look, enabled = shownIdx > 0,
                // 箭头区手势已由外层统一处理，这里只画外观、不再收 pointerInput
                onStep = null, onHold = null, onRelease = null,
                modifier = Modifier.weight(1f),
            )
            Row(
                Modifier.weight(1.2f).padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.Bottom,
            ) {
                Text(
                    labelNow, color = look.ink, fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    style = TextStyle(fontFeatureSettings = Dv.TABULAR), maxLines = 1,
                )
                if (u.isNotEmpty()) {
                    Spacer(Modifier.width(3.dp))
                    Text(u, color = look.ink2, fontSize = 8.sp, fontWeight = FontWeight.Medium,
                        letterSpacing = 0.6.sp, maxLines = 1, modifier = Modifier.offset(y = (-2).dp))
                }
            }
            RailSide(
                text = if (shownIdx < n - 1) labels[shownIdx + 1] else null,
                dir = 1, look = look, enabled = shownIdx < n - 1,
                onStep = null, onHold = null, onRelease = null,
                modifier = Modifier.weight(1f),
            )
        }
        Spacer(Modifier.height(4.dp))
        // 拖动时传连续位置，游标跟手；松手回整档。
        RailDots(look, if (dragging) dragPos else i.toFloat(), n,
            Modifier.fillMaxWidth().height(14.dp))
    }
    // 微调浮层：长按弹出，和操作台同一块面板语言，就地展开不违和。
    if (fineOpen) {
        androidx.compose.ui.window.Popup(
            onDismissRequest = { fineOpen = false },
            alignment = androidx.compose.ui.Alignment.BottomCenter,
        ) {
            Column(
                Modifier
                    .width(300.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(look.card)
                    .border(1.dp, look.edge, RoundedCornerShape(16.dp))
                    .padding(12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("精确调节", color = look.amber, fontSize = 11.sp,
                        fontWeight = FontWeight.Bold, letterSpacing = 0.4.sp)
                    Spacer(Modifier.width(6.dp))
                    Text("· $u", color = look.ink3, fontSize = 10.sp)
                    Spacer(Modifier.weight(1f))
                    Text("×", color = look.ink3, fontSize = 15.sp,
                        modifier = Modifier.iosTap(haptic = false) { fineOpen = false })
                }
                Spacer(Modifier.height(10.dp))
                val center = i.coerceIn(0, n - 1)
                val from = (center - 4).coerceAtLeast(0)
                val to = (center + 4).coerceAtMost(n - 1)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (k in from..to) {
                        val on = k == i
                        Box(
                            Modifier.weight(1f).height(38.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (on) look.amber else look.sunken)
                                .border(1.dp, if (on) Color.Transparent
                                        else if (look.dark) look.edge else Color(0x26000000),
                                    RoundedCornerShape(8.dp))
                                .iosTap(haptic = false) {
                                    onIndexNow.value(k); fineOpen = false; Feel.detent(ctx)
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(labels[k], color = if (on) Color(0xFF14140F) else look.ink,
                                fontSize = if (labels[k].length > 3) 8.sp else 10.sp,
                                fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

/** 左右相邻档提示：只画文字，点哪到哪由外层手势统一处理。 */
@Composable
private fun RailSide(
    text: String?,
    dir: Int,
    look: CamLook,
    enabled: Boolean,
    onStep: (() -> Unit)?,
    onHold: (() -> Unit)?,
    onRelease: (() -> Unit)?,
    modifier: Modifier,
) {
    Box(
        modifier.clip(RoundedCornerShape(9.dp)).padding(vertical = 6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (dir < 0) {
                ProGlyph(ProIcon.Chevron, look.ink2, Modifier.size(10.dp))
                Spacer(Modifier.width(2.dp))
            }
            Text(
                text ?: "",
                color = if (text != null) look.ink2 else look.ink3.copy(alpha = 0.5f),
                fontSize = 11.sp,
                style = TextStyle(fontFeatureSettings = Dv.TABULAR),
                maxLines = 1,
            )
            if (dir > 0) {
                Spacer(Modifier.width(2.dp))
                ProGlyph(ProIcon.Chevron, look.ink2,
                    Modifier.size(10.dp).graphicsLayer { rotationZ = 180f })
            }
        }
    }
}

/** 一排刻度：导轨 + 每档刻度线 + 琥珀游标（拖动时连续移动）。 */
@Composable
private fun RailDots(look: CamLook, index: Float, count: Int, modifier: Modifier) {
    Canvas(modifier) {
        if (count <= 1) return@Canvas
        val w = size.width; val h = size.height
        val y = h - 2.dp.toPx()
        val pad = w * 0.06f
        val usable = w - pad * 2f
        val step = usable / (count - 1f)
        drawLine(look.ink3.copy(alpha = 0.28f), Offset(pad, y), Offset(w - pad, y), 1.dp.toPx())
        for (k in 0 until count) {
            val x = pad + step * k
            val on = kotlin.math.abs(k - index) < 0.5f
            drawLine(
                if (on) look.amber else look.ink3.copy(alpha = 0.45f),
                Offset(x, y - (if (on) 9.dp.toPx() else 4.dp.toPx())),
                Offset(x, y),
                if (on) 2.dp.toPx() else 1.dp.toPx(),
            )
        }
        val cx = pad + step * index
        drawCircle(look.amber, 3.dp.toPx(), Offset(cx, y - 10.dp.toPx()))
    }
}

/** 中间那颗大快门。 */
@Composable
fun CamBigShutter(look: CamLook, enabled: Boolean, onClick: () -> Unit) {
    val scale by animateFloatAsState(if (enabled) 1f else 0.94f, label = "shutScale")
    var pressed by remember { mutableStateOf(false) }
    Box(
        Modifier
            .size(84.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            // 参考图里这颗是整屏最"高"的东西：投影范围最大、上缘最亮。
            // 分两层投影（大环境影 + 近接触影）才有"悬在读卡上方"的分量。
            .shadow(
                elevation = 22.dp, shape = CircleShape, clip = false,
                ambientColor = look.shadowTint, spotColor = look.shadowTint,
            )
            .shadow(
                elevation = 4.dp, shape = CircleShape, clip = false,
                ambientColor = look.shadowTint, spotColor = look.shadowTint,
            )
            .clip(CircleShape)
            .background(
                Brush.verticalGradient(
                    if (look.dark) listOf(Color(0xFF3B2D22), Color(0xFF211913))
                    else listOf(Color(0xFFFFF8ED), Color(0xFFF3E9D9))
                )
            )
            .border(
                1.dp,
                if (look.dark) Color(0xFFFFF1D6).copy(alpha = 0.24f) else Color(0xFFFFF8ED),
                CircleShape,
            )
            // [r171.9.93] 快门盘同心机加工：微拉丝 + 内沿倒角 + 按压翻转
            .machinedOverlay(100.dp, pressed = pressed)
            .iosTap(
                enabled = enabled, pressScale = 0.94f, pressDim = 0.9f, haptic = true,
                onPressedChange = { pressed = it }, onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        // 顶部高光弧
        Box(
            Modifier.matchParentSize().drawWithContent {
                drawContent()
                drawArc(
                    color = Color(0xFFFFF1D6).copy(alpha = if (look.dark) 0.18f else 0.95f),
                    startAngle = 200f, sweepAngle = 140f, useCenter = false,
                    topLeft = Offset(1.5.dp.toPx(), 1.5.dp.toPx()),
                    size = Size(this.size.width - 3.dp.toPx(), this.size.height - 3.dp.toPx()),
                    style = Stroke(1.2.dp.toPx(), cap = StrokeCap.Round),
                )
            }
        )
        // 内沿一圈极淡的环：把"实心圆"和"一颗磨过的键"区分开
        Box(
            Modifier.fillMaxSize().padding(7.dp)
                .border(
                    1.dp,
                    if (look.dark) Color(0xFFFFF1D6).copy(alpha = 0.08f) else Color(0xFF140A03).copy(alpha = 0.06f),
                    CircleShape,
                )
        )
        // r159：去掉"快门"二字（大圆键无需文字标签，全世界相机都是图形语言）。
        // 换成一个同心圆快门符号：外环 + 中心实心点，比文字更快识别。
        Canvas(Modifier.size(26.dp)) {
            val r = size.minDimension
            drawCircle(look.ink, radius = r * 0.42f, style = Stroke(1.6.dp.toPx()))
            drawCircle(look.ink, radius = r * 0.16f)
            // [r171.9.93] 快门刻印：外圈 4 枚 45° 刻点 + 内细环
            drawCircle(look.ink.copy(alpha = 0.35f), radius = r * 0.32f,
                style = Stroke(0.7.dp.toPx()))
            for (k in 0 until 4) {
                val a = Math.toRadians((45.0 + k * 90.0))
                val cx = center.x + r * 0.48f * kotlin.math.cos(a).toFloat()
                val cy = center.y + r * 0.48f * kotlin.math.sin(a).toFloat()
                drawCircle(look.ink.copy(alpha = 0.45f), radius = 0.9.dp.toPx(),
                    center = Offset(cx, cy))
            }
        }
    }
}

/** 圆键下面那行小字。 */
@Composable
fun CamKeyCaption(text: String, look: CamLook, hot: Boolean = false) {
    Text(
        text,
        color = if (hot) look.amber else look.ink3,
        fontSize = 8.5.sp,
        fontWeight = FontWeight.Medium,
        maxLines = 1,
    )
}

/** 底部分段控件：一枚会滑的胶囊。 */
@Composable
fun CamSegment(
    look: CamLook,
    labels: List<String>,
    index: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val n = labels.size.coerceAtLeast(1)
    // [r171.9.97] 分段槽与滑块统一 14dp / 11dp 圆角矩形，跟顶栏、按钮、轨卡同一家族；
    // 去掉底部镜面亮带与双层描边（原来读起来像一条倒影），改成哑光暖凹槽 + 两层暖光滑块。
    BoxWithConstraintsCompat(
        modifier
            .height(44.dp)
            .instrumentWell(14.dp, base = if (look.dark) Color(0xFF120C08) else look.sunken, depth = 0.08f)
            .padding(3.dp)
    ) { w ->
        val segW = w / n
        val pos by animateFloatAsState(index.toFloat(), label = "segPos")
        Box(
            Modifier
                .width(segW)
                .fillMaxHeight()
                .offset(x = segW * pos)
                .instrumentSurface(
                    radius = 11.dp,
                    base = if (look.dark) Color(0xFF2B2018) else look.card,
                    rim = if (look.dark) Dv.accent.copy(alpha = 0.36f)
                          else Color(0xFF6B4726).copy(alpha = 0.24f),
                )
        )
        Row(Modifier.fillMaxSize()) {
            labels.forEachIndexed { k, label ->
                Box(
                    Modifier
                        .width(segW)
                        .fillMaxHeight()
                        .iosTap(pressDim = 0.5f, haptic = true) { onSelect(k) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        label,
                        color = if (k == index) look.ink else look.ink3,
                        fontSize = 11.sp,
                        fontWeight = if (k == index) FontWeight.SemiBold else FontWeight.Normal,
                        letterSpacing = 0.2.sp,
                        textAlign = TextAlign.Center,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

/** `BoxWithConstraints` 的一层薄封装：这里只要一个"宽度"，省掉外部再算一遍。 */
@Composable
private fun BoxWithConstraintsCompat(
    modifier: Modifier,
    content: @Composable (Dp) -> Unit,
) {
    androidx.compose.foundation.layout.BoxWithConstraints(modifier) {
        content(maxWidth)
    }
}

// ================================================================ 小图标

/** 界面里自己画的小图标（不引图标库：一套 100KB 的字体只为几个形状）。 */
enum class ProIcon { Camera, Grid, Film, Rolls, Sun, Moon, More, Close, Chevron, Timer, Flash, FlashAuto, Reset, Meter, FocusPeak }

@Composable
fun ProGlyph(kind: ProIcon, tint: Color, modifier: Modifier) {
    Canvas(modifier) {
        val b = size.minDimension
        // [r171.9.93] 相机图标刻印笔画统一收细，与 GlyphIcon 同一套激光刻线
        val w = (b * 0.068f).coerceAtLeast(1.05f)
        when (kind) {
            ProIcon.Camera -> {
                val h = b * 0.62f
                val r = h * 0.26f
                val top = (b - h) / 2f
                drawRoundRect(
                    tint, Offset(b * 0.06f, top),
                    Size(b * 0.88f, h), CornerRadius(r), style = Stroke(w),
                )
                // 取景凸起
                drawLine(
                    tint, Offset(b * 0.34f, top), Offset(b * 0.34f, top - h * 0.13f), w,
                )
                drawLine(
                    tint, Offset(b * 0.34f, top - h * 0.13f), Offset(b * 0.60f, top - h * 0.13f), w,
                )
                drawLine(tint, Offset(b * 0.60f, top - h * 0.13f), Offset(b * 0.60f, top), w)
                drawCircle(tint, b * 0.155f, Offset(b * 0.5f, b * 0.52f), style = Stroke(w))
                // 镜头内刻点 + 机身右侧指示窗
                drawCircle(tint, w * 0.9f, Offset(b * 0.5f, b * 0.52f))
                drawLine(tint, Offset(b * 0.80f, b * 0.44f), Offset(b * 0.80f, b * 0.56f), w * 0.65f)
            }
            ProIcon.Grid -> {
                val p = b * 0.10f
                drawRoundRect(
                    tint, Offset(p, p), Size(b - p * 2, b - p * 2),
                    CornerRadius(b * 0.12f), style = Stroke(w),
                )
                drawLine(tint, Offset(b * 0.5f, p), Offset(b * 0.5f, b - p), w * 0.8f)
                drawLine(tint, Offset(p, b * 0.5f), Offset(b - p, b * 0.5f), w * 0.8f)
            }
            ProIcon.Film -> {
                // 卷筒：一个矩形，两侧打孔
                val p = b * 0.14f
                drawRoundRect(
                    tint, Offset(p, p * 0.6f), Size(b - p * 2, b - p * 1.2f),
                    CornerRadius(b * 0.10f), style = Stroke(w),
                )
                for (k in 0..2) {
                    val y = b * 0.26f + k * b * 0.20f
                    drawRect(tint, Offset(p * 1.5f, y), Size(b * 0.09f, b * 0.07f))
                    drawRect(tint, Offset(b - p * 1.5f - b * 0.09f, y), Size(b * 0.09f, b * 0.07f))
                }
            }
            ProIcon.Rolls -> {
                // 胶卷柜：三盒叠放，左上角一盒略微错开。线描和其余图标同一套。
                val p = b * 0.12f
                drawRoundRect(tint, Offset(p, b * 0.30f), Size(b * 0.60f, b * 0.52f),
                    CornerRadius(b * 0.08f), style = Stroke(w))
                drawLine(tint, Offset(p + b * 0.12f, b * 0.30f), Offset(p + b * 0.12f, b * 0.82f), w * 0.8f)
                drawRoundRect(tint, Offset(b * 0.30f, b * 0.16f), Size(b * 0.58f, b * 0.52f),
                    CornerRadius(b * 0.08f), style = Stroke(w))
                drawLine(tint, Offset(b * 0.42f, b * 0.16f), Offset(b * 0.42f, b * 0.68f), w * 0.8f)
            }
            ProIcon.Sun -> {
                drawCircle(tint, b * 0.16f, Offset(b * 0.5f, b * 0.5f), style = Stroke(w))
                for (k in 0 until 8) {
                    val a = Math.toRadians(k * 45.0)
                    val cx = kotlin.math.cos(a).toFloat()
                    val cy = kotlin.math.sin(a).toFloat()
                    drawLine(
                        tint,
                        Offset(b * 0.5f + cx * b * 0.28f, b * 0.5f + cy * b * 0.28f),
                        Offset(b * 0.5f + cx * b * 0.40f, b * 0.5f + cy * b * 0.40f),
                        w,
                    )
                }
            }
            ProIcon.Moon -> {
                val p = Path().apply {
                    addOval(androidx.compose.ui.geometry.Rect(b * 0.16f, b * 0.12f, b * 0.84f, b * 0.88f))
                }
                val cut = Path().apply {
                    addOval(androidx.compose.ui.geometry.Rect(b * 0.34f, b * 0.04f, b * 1.02f, b * 0.80f))
                }
                val out = Path().apply {
                    op(p, cut, androidx.compose.ui.graphics.PathOperation.Difference)
                }
                drawPath(out, tint)
            }
            ProIcon.More -> {
                for (k in -1..1) {
                    drawCircle(tint, w * 0.85f, Offset(b * 0.5f + k * b * 0.26f, b * 0.5f))
                }
            }
            ProIcon.Close -> {
                drawLine(tint, Offset(b * 0.24f, b * 0.24f), Offset(b * 0.76f, b * 0.76f), w)
                drawLine(tint, Offset(b * 0.76f, b * 0.24f), Offset(b * 0.24f, b * 0.76f), w)
            }
            ProIcon.Chevron -> {
                drawLine(tint, Offset(b * 0.60f, b * 0.24f), Offset(b * 0.36f, b * 0.5f), w)
                drawLine(tint, Offset(b * 0.36f, b * 0.5f), Offset(b * 0.60f, b * 0.76f), w)
            }
            ProIcon.Timer -> {
                drawCircle(tint, b * 0.30f, Offset(b * 0.5f, b * 0.56f), style = Stroke(w))
                drawLine(tint, Offset(b * 0.5f, b * 0.56f), Offset(b * 0.5f, b * 0.38f), w)
                drawLine(tint, Offset(b * 0.5f, b * 0.56f), Offset(b * 0.62f, b * 0.62f), w)
                drawLine(tint, Offset(b * 0.38f, b * 0.16f), Offset(b * 0.62f, b * 0.16f), w)
                // 12 点刻线
                drawLine(tint, Offset(b * 0.5f, b * 0.26f), Offset(b * 0.5f, b * 0.32f), w * 0.6f)
            }
            ProIcon.Flash -> {
                // 闪电：两段折线。上面宽、下面收尖，读起来是"电"不是"三角形"。
                val p = Path().apply {
                    moveTo(b * 0.58f, b * 0.06f)
                    lineTo(b * 0.24f, b * 0.54f)
                    lineTo(b * 0.47f, b * 0.54f)
                    lineTo(b * 0.40f, b * 0.94f)
                    lineTo(b * 0.76f, b * 0.44f)
                    lineTo(b * 0.53f, b * 0.44f)
                    close()
                }
                drawPath(p, tint)
            }
            ProIcon.FlashAuto -> {
                val p = Path().apply {
                    moveTo(b * 0.54f, b * 0.04f)
                    lineTo(b * 0.16f, b * 0.58f)
                    lineTo(b * 0.42f, b * 0.58f)
                    lineTo(b * 0.34f, b * 0.96f)
                    lineTo(b * 0.74f, b * 0.40f)
                    lineTo(b * 0.48f, b * 0.40f)
                    close()
                }
                drawPath(p, tint)
                // 右下角一个 A：AUTO 是"会自己决定"，不能只靠颜色区分
                drawLine(tint, Offset(b * 0.72f, b * 0.94f), Offset(b * 0.82f, b * 0.70f), w * 0.85f)
                drawLine(tint, Offset(b * 0.82f, b * 0.70f), Offset(b * 0.92f, b * 0.94f), w * 0.85f)
                drawLine(tint, Offset(b * 0.755f, b * 0.86f), Offset(b * 0.885f, b * 0.86f), w * 0.7f)
            }
            ProIcon.Reset -> {
                // 一圈开口 90° 的弧 + 箭头：逆时针回位的通用写法
                drawArc(
                    color = tint,
                    startAngle = -60f, sweepAngle = 265f, useCenter = false,
                    topLeft = Offset(b * 0.16f, b * 0.16f),
                    size = Size(b * 0.68f, b * 0.68f),
                    style = Stroke(w, cap = StrokeCap.Round),
                )
                val ax = b * 0.72f
                val ay = b * 0.14f
                drawLine(tint, Offset(ax, ay), Offset(ax - b * 0.16f, ay), w)
                drawLine(tint, Offset(ax, ay), Offset(ax, ay + b * 0.16f), w)
            }
            ProIcon.FocusPeak -> {
                drawCircle(tint, b * 0.19f, Offset(b * 0.5f, b * 0.5f), style = Stroke(w))
                drawLine(tint, Offset(b * 0.5f, b * 0.18f), Offset(b * 0.5f, b * 0.36f), w)
                drawLine(tint, Offset(b * 0.5f, b * 0.64f), Offset(b * 0.5f, b * 0.82f), w)
                drawLine(tint, Offset(b * 0.18f, b * 0.5f), Offset(b * 0.36f, b * 0.5f), w)
                drawLine(tint, Offset(b * 0.64f, b * 0.5f), Offset(b * 0.82f, b * 0.5f), w)
                drawCircle(tint, w * 1.7f, Offset(b * 0.5f, b * 0.5f))
            }
            ProIcon.Meter -> {
                // 测光：一个取景框 + 框里三个大小不同的点（矩阵/中央/点）
                val p = b * 0.10f
                drawRoundRect(
                    tint, Offset(p, p), Size(b - p * 2, b - p * 2),
                    CornerRadius(b * 0.14f), style = Stroke(w * 0.9f),
                )
                drawCircle(tint, b * 0.30f, Offset(b * 0.5f, b * 0.5f), style = Stroke(w * 0.6f))
                drawCircle(tint, b * 0.12f, Offset(b * 0.5f, b * 0.5f))
            }
        }
    }
}
