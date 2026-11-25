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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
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

/** 舞台底色：米白纸 + 照片周围一圈很淡的映色。 */
fun stageBackground(tint: Color): Brush = Brush.radialGradient(
    0f to tint,
    0.62f to Dv.stage,
    1f to Dv.stage,
    center = Offset.Unspecified,
    radius = 1200f,
)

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
fun PhotoBackdrop(
    bmp: Bitmap?,
    tint: Color,
    modifier: Modifier = Modifier,
    scale: Float = 1f,
    pan: Offset = Offset.Zero,
    topInset: Dp = 0.dp,
    /**
     * 底部让给控制台的高度。
     *
     * r124 起改成 **lambda**：这个数在面板"事后让位"的动画里每帧都在变，如果由调用
     * 方在组合期算出来再传进来，那个读取就落在主界面的大作用域里 —— 松手后那 300ms
     * 会变成"整屏每帧重组"。传 lambda，读取就只发生在这里，重组范围收缩到这条底衬。
     */
    bottomInset: () -> Dp = { 0.dp },
    /** 面板与屏幕边缘的缝（和 MainActivity 里面板的 padding 是同一个值）。 */
    sheetGap: Dp = Dv.Space.float,
    /** 面板圆角（和 Dv.rSheet 是同一个值）。 */
    sheetRadius: Dp = Dv.rSheet,
) {
    Box(modifier.background(stageBackground(tint))) {
        if (bmp == null || bmp.width < 3 || bmp.height < 3) return@Box
        val img = remember(bmp) { bmp.asImageBitmap() }

        BoxWithConstraints(Modifier.fillMaxSize()) {
            val cw = constraints.maxWidth.toFloat()
            val ch = constraints.maxHeight.toFloat()
            val d = LocalDensity.current
            // 和舞台那张照片**逐像素同一套几何**：同样的内边距、同样的 fit。
            // 这一份算错，倒影的折痕就不在照片的边缘上 —— 那会立刻看穿。
            val padX = with(d) { 5.5.dp.toPx() }
            val padY = with(d) { 8.dp.toPx() }
            val top = with(d) { topInset.toPx() }
            val bot = with(d) { bottomInset().toPx() }
            val availW = (cw - padX * 2f).coerceAtLeast(1f)
            val availH = (ch - top - bot - padY * 2f).coerceAtLeast(1f)
            val iw = img.width.toFloat()
            val ih = img.height.toFloat()
            val fit = min(availW / iw, availH / ih)
            val dw = iw * fit
            val dh = ih * fit
            val x0 = (cw - dw) / 2f
            val y0 = top + padY + (availH - dh) / 2f

            // 面板的**真实矩形**（r122）。
            //
            // 面板 = 底边留 8dp、高 sheetH-8dp、四角 28dp。bottomInset 传进来的
            // 就是 sheetH-8dp，所以面板顶边 = ch - bot - gap。这个数和面板那边
            // 的 padding/height 是同一条算式，改一处必须改两处。
            val gap = with(d) { sheetGap.toPx() }
            val panelR = with(d) { sheetRadius.toPx() }
            val panelTop = ch - bot - gap
            val path = remember { Path() }
            val foldPath = remember { Path() }
            val shape = remember { Path() }

            Canvas(Modifier.fillMaxSize()) {
                val cx = cw / 2f
                val m = y0 + dh

                // 倒影宽度（r121）。
                //
                // 用户的原话是「竖着的照片的时候，我希望倒影宽一点，窄窄一条下去
                // 不好看」。这戳中了一个几何事实：1:1 镜像在竖构图上必然只有
                // 照片那么宽 —— 而竖构图 fit 到竖屏里，宽度只有屏幕的六成左右，
                // 下面就是一条窄带。
                //
                // 所以这里不再严格 1:1：横向**至少铺到屏宽 92%**，纵向跟着放大
                // 后**再压 14%**。压扁这一下很关键 —— 它让倒影读成"躺在纸上的
                // 影子"，而不是"第二张照片被放大了"。人眼对透视压缩的容忍度远
                // 高于对等比缩放的容忍度。
                val mirrorW = maxOf(dw, cw * 0.92f)
                val sxR = mirrorW / dw * scale.coerceIn(1f, 2.5f)
                val syR = sxR * 0.86f

                // [r122] 倒影裁进**面板的圆角矩形**。
                //
                // r121 的倒影是一块撑到屏宽 92% 的方角矩形，而面板是 28dp 圆角、
                // 左右各留 8dp 缝。于是面板圆角外面露出四个**直角**的倒影 ——
                // 用户的原话是「和下面面板的圆角不贴合」，那不是参数问题，
                // 是两个形状对不上：圆弧盖不住方角。
                //
                // 现在的物理读法反而更简单：纸面上有倒影，面板是压在纸上的一块
                // 玻璃 —— 你**只能通过面板**看到它下面的倒影。所以倒影只画在
                // 面板的形状里，边缘由面板的圆角决定，永远不会漏出来。
                path.reset()
                path.addRoundRect(
                    RoundRect(
                        Rect(gap, panelTop, cw - gap, ch),
                        CornerRadius(panelR),
                    )
                )
                // [r123] 折痕那一侧也必须是**圆角**。
                //
                // 上一版只把倒影裁进面板的圆角矩形，折痕本身还是一条横贯全宽的
                // 直边。于是照片（10dp 圆角）的下缘和倒影（直角）的上缘在同一条
                // 线上对不齐：圆角内侧那四个小三角里填的是倒影，不是纸 ——
                // 用户看到的就是"照片的角圆得不彻底"。
                //
                // 物理上倒影就是照片的镜像，照片的角是圆的，倒影的角自然也是圆的。
                // 所以倒影的形状 = **面板的圆角矩形 ∩ 以折痕为上缘、带照片圆角的矩形**。
                foldPath.reset()
                // 倒影实际的左右边界：照片中心 → 镜像中心（同一个 cx），半宽 = dw*sxR/2。
                // 不能用 gap（那是面板的边）—— 两者差得远，圆角会落在错的地方。
                val mHalf = dw * sxR / 2f
                foldPath.addRoundRect(
                    RoundRect(
                        Rect(cx - mHalf, m, cx + mHalf, ch),
                        CornerRadius(PHOTO_RADIUS.toPx().coerceAtMost(dh / 2f)),
                    )
                )
                shape.reset()
                shape.op(path, foldPath, PathOperation.Intersect)
                clipPath(shape) {
                    if (m < ch) {
                        withTransform({
                            translate(
                                pan.x + cx - (x0 + dw / 2f) * sxR,
                                pan.y + m + (y0 + dh) * syR,
                            )
                            scale(sxR, -syR, pivot = Offset.Zero)
                        }) {
                            drawImage(
                                image = img,
                                srcOffset = IntOffset.Zero,
                                srcSize = IntSize(img.width, img.height),
                                dstOffset = IntOffset(x0.roundToInt(), y0.roundToInt()),
                                dstSize = IntSize(dw.roundToInt(), dh.roundToInt()),
                                alpha = 0.62f,
                                filterQuality = FilterQuality.Low,
                            )
                        }

                        // [r123] 折痕那道"深线"删掉了。
                        //
                        // 它原本是为了压住"贴纸接缝"，但现在倒影的折痕正好落在
                        // 面板的上沿：一条横贯全宽的 8% 黑渐变会变成**玻璃顶边上
                        // 的一道脏影**，读起来像面板没擦干净。折痕的物理证据已经
                        // 有了（镜像翻转 + 圆角对齐 + 淡出），不需要再画一条线。

                        // 倒影往纸色淡出。用**纸色**而不是黑：亮底上的远处倒影是
                        // "越来越像纸"，不是"越来越黑"。
                        //
                        // 起点改成面板顶边：倒影在玻璃上缘先淡入，否则它会像一张
                        // 图被贴进面板、上缘一刀切。
                        val fadeFrom = maxOf(m, panelTop)
                        if (fadeFrom < ch) {
                            drawRect(
                                brush = Brush.verticalGradient(
                                    // [r122] 淡出**大幅放慢**。
                                    //
                                    // r121 是"每下 0.3 屏就把纸色压到 0.42"—— 倒影
                                    // 还没走到面板就淡没了，于是玻璃后面什么也没有，
                                    // 面板读作一块不透明的米白板（用户的原话是
                                    // 「效果不够透明」）。
                                    //
                                    // 现在前 45% 几乎不动（0.02→0.30），只在接近
                                    // 屏幕底缘时才收干净。倒影因此一直清晰到面板
                                    // 中部，玻璃里终于有东西可以折射。
                                    0f to Dv.stage.copy(alpha = if (m >= panelTop) 0.02f else 0.86f),
                                    0.45f to Dv.stage.copy(alpha = 0.30f),
                                    0.78f to Dv.stage.copy(alpha = 0.68f),
                                    1f to Dv.stage.copy(alpha = 0.92f),
                                    startY = fadeFrom,
                                    endY = ch,
                                ),
                                topLeft = Offset(0f, fadeFrom),
                                size = Size(cw, ch - fadeFrom),
                            )
                        }
                    }
                }

                // 四角极淡的压暗：让纸看起来有"边缘"，不是一块无限延伸的白。
                drawRect(
                    Brush.radialGradient(
                        0.00f to Color.Transparent,
                        0.60f to Color.Black.copy(alpha = 0.02f),
                        1.00f to Color.Black.copy(alpha = 0.07f),
                        center = Offset(cw * 0.5f, ch * 0.40f),
                        radius = maxOf(cw, ch) * 0.90f,
                    )
                )
            }
        }
    }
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
fun CropMarks(photoW: Dp, photoH: Dp, alpha: Float = 1f) {
    val a = alpha.coerceIn(0f, 1f)
    Box(
        Modifier.size(photoW, photoH)
            .drawBehind {
                if (a <= 0.01f) return@drawBehind
                val r = PHOTO_RADIUS.toPx()
                drawRoundRect(
                    brush = Brush.verticalGradient(
                        0f to Color.White.copy(alpha = 0.20f * a),
                        0.5f to Color.White.copy(alpha = 0.07f * a),
                        1f to Color.White.copy(alpha = 0.03f * a),
                    ),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(r),
                    style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx()),
                )
            }
    )
}

/**
 * 照片下缘的参数条：`35mm ｜ 相纸 Kodak ｜ +0.00 EV`。
 * 三段之间用一根极淡的竖线 —— 不用圆点，圆点是"标签组"。
 */
@Composable
fun ParamStrip(items: List<Pair<String, String>>, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        items.forEachIndexed { i, (k, v) ->
            if (i > 0) {
                Spacer(Modifier.width(6.dp))
                Box(Modifier.width(1.dp).height(10.dp).background(Dv.Surface.active))
                Spacer(Modifier.width(6.dp))
            }
            // [r127] 头部右侧三名按钮变紧凑后，参数条反而被压到"EV +0.00"
            // 断成两行（真机可见 "+0." / "00"）。读数是等宽数字，断行等于读错。
            // 收窄分隔符 + 用字号下限 10.5sp + 强制单行，三段读数永远各占一行。
            Text(k, color = Dv.label2, fontSize = 10.5.sp, maxLines = 1, softWrap = false)
            Spacer(Modifier.width(4.dp))
            Mono(v, color = Dv.label1, size = 10.5f, maxLines = 1)
        }
    }
}
