package com.spektra.android

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.BlurredEdgeTreatment
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.Dp
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 舞台（r114）。
 *
 * 四代下来这一块改过四次，每次都在回答同一个问题：**照片周围应该是什么。**
 *
 *   一代：相纸边 + 从照片取色的房间光（照片"贴在相册里"）
 *   二代：裁切标记 + 无色温黑（照片"在取景台上"）
 *   三代：满屏模糊照片底衬（照片"在播放器里"）
 *   四代：纯黑 + 5% 径向光 + 朱红角标（照片"在工单上"）
 *
 * 这一代回到最简单也最难做对的一种：**照片是一张浮在黑色里的实体**。
 * 它靠三样东西成立 —— 圆角、投影、边缘受光。三样都是物理事实，不需要
 * 任何"设计语言"去解释。照片之外，屏幕就是黑的；黑不是风格，是让人
 * 把注意力放回照片上。
 *
 * 唯一留下的"取色"是照片下方那圈**极淡的反射光**（照片色的 4%）：它模拟
 * 一张纸放在深色台面上时，纸边在台面上的映色。很弱，弱到你不注意它，
 * 但换照片时整屏的"温度"会跟着变一点点 —— 这是"这一屏是活的"的暗号。
 */

/** 相纸白（保留给需要"纸"语义的地方）。 */
val PaperEdge = Color(0xFFF7F7F9)

/** 照片圆角：看起来像一张实体卡片，又不至于把构图切掉。 */
val PHOTO_RADIUS = 10.dp

/**
 * 从照片取一个环境色（r121 翻亮）。
 *
 * 只借色相，饱和度夹到 16%，亮度提到 **94%** —— 它现在是"米白纸上被照片
 * 映暖的那一圈"，不是暗房里的反光。所以它必须比纸更亮或更暖，而不是更暗。
 */
fun photoTint(bmp: Bitmap?): Color {
    if (bmp == null || bmp.width < 4 || bmp.height < 4) return Color(0xFFF0EBE2)
    var r = 0L; var g = 0L; var b = 0L; var n = 0
    val sx = (bmp.width / 12).coerceAtLeast(1)
    val sy = (bmp.height / 12).coerceAtLeast(1)
    var y = sy / 2
    while (y < bmp.height) {
        var x = sx / 2
        while (x < bmp.width) {
            val p = bmp.getPixel(x, y)
            r += (p shr 16) and 0xFF; g += (p shr 8) and 0xFF; b += p and 0xFF
            n++
            x += sx
        }
        y += sy
    }
    if (n == 0) return Color(0xFFF0EBE2)
    val hsv = FloatArray(3)
    android.graphics.Color.colorToHSV(
        android.graphics.Color.rgb((r / n).toInt(), (g / n).toInt(), (b / n).toInt()), hsv,
    )
    hsv[1] = hsv[1].coerceIn(0.02f, 0.16f)
    hsv[2] = 0.945f
    return Color(android.graphics.Color.HSVToColor(hsv))
}

/**
 * 舞台底色（r148.2）：**纯色**。
 *
 * 上一版是"照片取色的径向光"：中间一圈照片的色相、向外淡到纸色。空状态下
 * 看不出来，一导入照片就变成一盏打在照片背后的彩色灯 —— 用户的原话是
 * "背景有个打光的效果，不好看、太 low"。取色这套在亮纸时代是"纸被映暖"，
 * 在近黑机身上只剩"一圈彩光"，物理上也不成立（黑铝不发光）。
 *
 * 现在舞台就是机身色，光只来自照片自己。
 */
@Suppress("UNUSED_PARAMETER")
fun stageBackground(tint: Color): Brush = androidx.compose.ui.graphics.SolidColor(Dv.stage)

/**
 * 舞台矩形（第 2 轮规格 §2.1 / §2.3 纯函数）。
 *
 * 顶 = TopBar 底 + 8dp，底 = 控制台上沿，左右 16dp。
 * 控制台高度 = 屏高 × [sheetFrac] − 8dp、贴底且 bottom padding 8dp，
 * 故控制台上沿 = 屏高 × (1 − [sheetFrac])。
 *
 * 该函数只做算术，不读任何 Composition 状态；拖动时 [sheetFrac] 仅在
 * `graphicsLayer { }` 的 lambda 里读取以实现 deferred 缩放。
 */
data class StageRect(
    val left: Dp, val top: Dp, val right: Dp, val bottom: Dp,
) {
    val width: Dp get() = (right - left).coerceAtLeast(0.dp)
    val height: Dp get() = (bottom - top).coerceAtLeast(0.dp)
}

fun stageRect(
    sheetFrac: Float,
    screenW: Dp,
    screenH: Dp,
    topBarBottom: Dp,
    gutter: Dp = Dv.Space.gutter,
    gap: Dp = Dv.Space.float,
    capsuleRow: Dp = 0.dp,
): StageRect {
    // [第 10 轮] 对焦胶囊已移回控制台头，舞台不再预留 40dp 空带；
    // 照片在「顶栏下沿 → 控制台上沿」的完整舞台内居中，消除上方大片空白。
    val top = topBarBottom + gap + capsuleRow
    val consoleTop = screenH * (1f - sheetFrac.coerceIn(0f, 1f))
    val bottom = consoleTop.coerceAtLeast(top)
    return StageRect(gutter, top, screenW - gutter, bottom)
}

/**
 * 舞台底衬 = **照片放在亮面黑台上**（r119.2）。
 *
 * ## 为什么不是"同一张照片的放大模糊版"
 *
 * r116–r119.1 一直这么干：底衬把同一张照片 `ContentScale.Crop` 铺满整屏，
 * 照片本体 `Fit` 摆在中间。问题在真机截图上看得一清二楚：面板背后是
 * **同一张照片的 2 倍放大副本**，海报上的「重磅升级」在面板里又出现一次、
 * 大了一倍 —— 读起来是双重曝光，不是玻璃。
 *
 * 而且这不是参数问题，是几何问题：面板盖在照片**下方**的空白处，那块地方
 * 的像素在照片里根本不存在。任何"填充"都是伪造，而伪造成"更大的同一张图"
 * 最刺眼。
 *
 * ## 这一版：镜面反射
 *
 * 照片是一张放在**亮面黑台**上的相纸。台面是黑的、有一点反光，所以照片
 * 下缘会映出它自己 —— 但那是**镜像**，不是复制：
 *
 *   · 1:1 对齐。倒影和照片同一个尺度、同一条边缘，折痕就落在照片的下缘上，
 *     和"相纸压着台面"的物理边界完全重合，所以看不出拼接。
 *   · 上下翻转。"翻过来"这个动作本身就让眼睛知道它是反射，而不是第二张图。
 *   · 压暗。反射只有 38% 亮度 —— 台面不发光。
 *
 * 于是面板终于有**真实且锐利**的内容可折射：拖照片时，面板里的倒影会跟着
 * 走；折射带的位移在明确的边缘上才看得见。
 *
 * 上方（顶栏那一块）不铺倒影：往上翻的反射像天花板镜子，不自然。那里只留
 * 一圈从照片取色的极淡辉光（`stageBackground`），顶栏因此读作"浮在暗处的一
 * 块玻璃"，而不是"压在一块死黑上"。
 */
@Composable
@Suppress("UNUSED_PARAMETER")
fun PhotoBackdrop(
    bmp: Bitmap?,
    tint: Color,
    modifier: Modifier = Modifier,
    scale: Float = 1f,
    pan: Offset = Offset.Zero,
    topInset: Dp = 0.dp,
    bottomInset: () -> Dp = { 0.dp },
    sheetGap: Dp = Dv.Space.float,
    sheetRadius: Dp = Dv.rSheet,
) {
    // [r148.2] 底衬只留一层机身色。
    //
    // r119–r148.1 这里一直画"照片在亮面黑台上的镜像倒影"：折痕对齐照片下缘、
    // 压在面板玻璃后面、拖照片时跟着走。它在设计上是有道理的，但真机上
    // 面板是不透明的石墨（Dv.panel），倒影只剩缝里露出的一道，读起来像
    // "照片下面拖了一条脏影"。用户的诉求很直接：素雅一点，倒影去掉。
    //
    // 参数全部保留（调用方不改），实现收缩成一层底色。写真需要的层次
    // 交给照片自己的投影和面板的发丝边，不再伪造一个反射面。
    // 第 2 轮：舞台底色 = stage 纯色 + 一层静态细颗粒（不开时间 uniform，无动态噪声）。
    Box(modifier
        .background(stageBackground(tint))
        .fpGrainUnder(Mate.grainSigma, Mate.GRAIN_SCALE, dark = DvTheme.blend.value >= 0.5f))
}

/**
 * 照片边缘的受光（r114）。
 *
 * 上一代这里是"四角朱红角标"—— 那是剪辑软件的时间线语汇，不是相机。
 * 真实的一张照片放在台面上，边缘只会有一道**从上方来的反光**：上缘亮、
 * 下缘几乎看不见。这里就画这一道，1px，上亮下暗。
 *
 * 放大看图时整体淡出：那时照片已经铺满舞台，边缘落在屏幕外，画了也看不见；
 * 但在缩放动画中间它会扫过画面，所以还是要淡掉。
 */
@Composable
@Suppress("UNUSED_PARAMETER")
fun CropMarks(photoW: Dp, photoH: Dp, alpha: Float = 1f) {
    // [r171.9.8] 去掉上沿那道受光白线。
    //
    // r148.2 把整圈白边收成"只有上沿一条 8% 白、两端淡出"，本意是模拟相纸
    // 压在台面上的受光。但在导入后的预览里它读成了一条**泛白的亮边** ——
    // 尤其在浅色照片上，那 1px 的白比画面还抢眼，像是玻璃效果留下的亮边。
    // 现在整条不画：边缘层次交给外层的 28dp 投影，相框保持干净。
    // 保留参数 a（缩放时淡出的语义由调用方继续传），仅不再绘制。
    Box(Modifier.size(photoW, photoH))
}

/**
 * 照片下缘的参数条：`35mm ｜ 相纸 Kodak ｜ +0.00 EV`。
 * 三段之间用一根极淡的竖线 —— 不用圆点，圆点是"标签组"。
 */
@Composable
fun ParamStrip(
    items: List<Pair<String, String>>,
    modifier: Modifier = Modifier,
    fontSp: Float = 10.5f,
    separatorGap: Dp = 4.dp,
) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        items.forEachIndexed { i, (k, v) ->
            if (i > 0) {
                Spacer(Modifier.width(separatorGap))
                Box(Modifier.width(1.dp).height(10.dp).background(Dv.Surface.active))
                Spacer(Modifier.width(separatorGap))
            }
            // [r127] 头部右侧三名按钮变紧凑后，参数条反而被压到"EV +0.00"
            // 断成两行（真机可见 "+0." / "00"）。读数是等宽数字，断行等于读错。
            // 收窄分隔符 + 强制单行；字号由 [第 7 轮 §1] 调用方按可用宽度等比自动缩，
            // 保证「片幅 135 | 相纸 Endura | EV +0.00」三段永远完整可见。
            Text(k, color = Dv.label2, fontSize = fontSp.sp, maxLines = 1, softWrap = false)
            Spacer(Modifier.width((fontSp * 0.32f).dp))
            Mono(v, color = Dv.label1, size = fontSp, maxLines = 1)
        }
    }
}
