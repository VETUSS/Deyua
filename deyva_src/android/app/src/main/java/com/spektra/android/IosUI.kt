package com.spektra.android

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 触觉反馈（r13）。
 *
 * 之前只有 TickerSlider 会震，开关 / 分段 / 缩略图卡片点下去全都没反应 —— 手感和
 * 滑杆是两套语言。这里抽成一处，规则和滑杆保持一致：
 *  - [tick] 选中类（分段、胶囊、缩略图卡片、开关）：最轻的一下，只表示"收到了"；
 *  - [warn] 危险操作（删除）：稍重，给一点阻抗。
 *
 * 权限缺失 / 设备无马达时静默降级，绝不抛异常（老机器上 VIBRATOR_SERVICE 可能为 null）。
 */
object Haptics {
    /**
     * 四档触觉（r107 重排）。
     *
     * 以前名义上也是四档，但 `warn` 和 `detent` 在 API 29+ **映射到同一个效果**
     * （都是 EFFECT_CLICK）—— 也就是说"危险操作更重"这件事从来没实现过，删照片和
     * 卡进档位震感完全相同。四档必须选四个真能分辨的系统效果：
     *
     * | 语义 | 效果 | 用在 |
     * |---|---|---|
     * | [tick]   | EFFECT_TICK        | 选中、跨档 —— 最轻，只表示"收到了" |
     * | [detent] | EFFECT_CLICK       | 卡进档位（回位、tap 定位）—— 比 tick 实 |
     * | [edge]   | 18ms @ 180 幅度     | 撞到值域端点 —— 短而实，是"边界"不是"危险" |
     * | [warn]   | EFFECT_DOUBLE_CLICK | 危险操作 —— 两下，明显重于上面三个 |
     *
     * 为什么 edge 用自定义短震而不是系统预置：预置里没有"抵住"这个语义，
     * LONG_PRESS 太长、CLICK 又和 detent 撞车。18ms 带幅度是唯一能表达"到头了"的。
     */
    fun tick(ctx: Context) = play(ctx, if (Build.VERSION.SDK_INT >= 29) VibrationEffect.EFFECT_TICK else -1)

    /** 危险操作（删除）：两下连震，明显重于其余三档。 */
    fun warn(ctx: Context) =
        play(ctx, if (Build.VERSION.SDK_INT >= 29) VibrationEffect.EFFECT_DOUBLE_CLICK else -1, fallbackMs = 24)

    /**
     * 「落位」——值被吸回默认档位的那一下（r39，曲线控制点回位用）。
     *
     * 为什么不能复用 [tick]：tick 是「收到了」，很轻，拖动时每帧都在响，属于背景音；
     * 回位是**一个事件**（从"改过"变回"没改"），必须有量级差，否则用户分不清自己到底
     * 回没回位。也不该借 [warn] 的语义（那是阻抗）。取 EFFECT_CLICK：比 tick 实、比长震短，
     * 像拨盘卡进档位。API 26–28 没有效果分级，退化成 16ms 一次性短震 —— 仍明显重于 tick。
     */
    fun detent(ctx: Context) = play(ctx, if (Build.VERSION.SDK_INT >= 29) VibrationEffect.EFFECT_CLICK else -1,
        fallbackMs = 16)

    /**
     * 「撞到头」—— 值域端点的抵住感（r107）。
     *
     * 以前拖到头是**完全静默**的：手指还在动，画面不再变，用户分不清是"到头了"
     * 还是"卡住了"。这一下必须比 [detent] 实、比 [warn] 轻 —— 它是"边界"，不是
     * "危险"。只在**第一次**撞上时响，继续往外拖不重复（由调用方记账）。
     */
    fun edge(ctx: Context) = playOneShot(ctx, 18L, 180)

    private fun playOneShot(ctx: Context, ms: Long, amplitude: Int) {
        runCatching {
            val v = ctx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator ?: return
            if (!v.hasVibrator()) return
            if (Build.VERSION.SDK_INT >= 26) {
                v.vibrate(VibrationEffect.createOneShot(ms, amplitude))
            } else {
                @Suppress("DEPRECATION") v.vibrate(ms)
            }
        }
    }

    private fun play(ctx: Context, effect: Int, fallbackMs: Long = 6) {
        runCatching {
            val v = ctx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator ?: return
            if (!v.hasVibrator()) return
            if (effect >= 0) {
                v.vibrate(VibrationEffect.createPredefined(effect))
            } else if (Build.VERSION.SDK_INT >= 26) {
                if (fallbackMs > 8) v.vibrate(VibrationEffect.createOneShot(fallbackMs, 120))
                else v.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK))
            } else {
                @Suppress("DEPRECATION") v.vibrate(fallbackMs)
            }
        }
    }
}

/**
 * Apple 式按压反馈（r13）——「按下即反馈」。
 *
 * 现状问题：界面上所有可点区域都是 `Modifier.clickable`，在 iOS 风格表面上会盖出一层
 * Material 水波纹，语言是错的（涟漪是 Android 的隐喻，iOS 用「变暗 / 微缩」）。
 *
 * 这个修饰符做了三件事：
 *  1. 去掉水波纹（indication = null）；
 *  2. 按下立刻变暗 / 微缩，松手弹回 —— 用高刚度临界阻尼弹簧，按下约 1 帧到位，
 *     所以是"跟手"的，不是"等动画"；
 *  3. 可选触觉。
 *
 * 用法：把原来 `.clickable { ... }` 换成 `.iosTap { ... }`（参数默认值即"变暗 + 触觉关"）。
 * 文字按钮用 `pressDim = 0.45f, pressScale = 1f`（不缩，只暗，和 iOS 导航栏一致）；
 * 卡片 / 胶囊用 `pressScale = 0.96f, pressDim = 0.85f`（缩一点，像被按进去）。
 */
@Composable
fun Modifier.iosTap(
    enabled: Boolean = true,
    haptic: Boolean = false,
    pressScale: Float = 1f,
    pressDim: Float = 0.45f,
    // [r171.9.93] 按下态回调：让材质层从「凸起受光」翻到「压进机身」，供全组件接入。
    onPressedChange: (Boolean) -> Unit = {},
    onClick: () -> Unit,
): Modifier {
    val ctx = LocalContext.current
    val src = remember { MutableInteractionSource() }
    val pressed by src.collectIsPressedAsState()
    val down = pressed && enabled
    // [r108] 按下与抬起用**两条不同**的弹簧。这是 iOS 按压手感的核心差别，也是
    // 之前 r13~r107 一直没做到的一点：
    //
    //   按下 —— 刚度 High、阻尼 1.0。1 帧内到位，手指还没感觉到位移就已经压住了。
    //           这一档不是"动画"，是"接触本身"，任何可见的过渡都会显得迟钝。
    //   抬起 —— 刚度 Medium、阻尼 0.72。位移会**先冲过 1.0 一点点再回落**（约 4%），
    //           在 0.96 的缩放上等于 1.5 个物理像素。这一点点过冲就是"弹回来"的全部
    //           物理来源；两边用同一条弹簧（旧实现）时，抬手只是"图片换回原大小"。
    val scale by animateFloatAsState(
        if (down) pressScale else 1f,
        if (down) Motion.pressDown() else Motion.pressUp(),
        label = "iosPressScale")
    val dim by animateFloatAsState(
        if (down) pressDim else 1f,
        if (down) Motion.pressDown() else Motion.pressUp(),
        label = "iosPressDim")
    // [r171.9.89] 实体按压补上「微压」这一维：有缩放的按钮（胶囊 / 方格 / 图标键）
    // 按下时下沉 0.9dp，抬起过冲时顺势回弹到原位上方一点点。文字按钮
    // （pressScale = 1f）不动，沿用 iOS 导航栏的「只变暗」。
    // 用 scale 反推按压进度而不是再加一条弹簧：按下、抬起、过冲三条轨天然同相，
    // 不会出现"缩完了才慢慢沉下去"的错位。
    val dropPx = with(LocalDensity.current) { 0.9.dp.toPx() }
    val pressSpan = 1f - pressScale
    LaunchedEffect(down) { onPressedChange(down) }
    return this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
            alpha = dim
            translationY = if (pressSpan > 0.001f) (1f - scale) / pressSpan * dropPx else 0f
        }
        .clickable(interactionSource = src, indication = null, enabled = enabled) {
            if (haptic) Haptics.tick(ctx)
            onClick()
        }
}

/**
 * Apple 弹簧两条轨（r13）。
 *
 * 参考 WWDC「流体界面」给出的两档：
 *  - [fluidSpec]  默认 UI 变化（颜色、尺寸、透明度）→ 阻尼比 1.0，**不过冲**。
 *                 之前全界面用的是 DampingRatioMediumBouncy(0.5)，描边宽度、卡片缩放
 *                 都会来回抖一下，观感偏"果冻"，反而离苹果更远。
 *  - [livelySpec] 由手势/位移动画的场合（分段控制的胶囊滑动、选中卡片的弹起）→ 0.78，
 *                 轻微过冲，符合"带着动量"的直觉。
 *
 * 系统开启「减少动态」时两者都退化成 snap()。
 */
fun <T> fluidSpec(reduce: Boolean): AnimationSpec<T> = Motion.settle(reduce)

fun <T> livelySpec(reduce: Boolean): AnimationSpec<T> = Motion.drift(reduce)

/**
 * 全屏页面的出现/退场（r100）。
 *
 * 相机、相册、观片台、已导出、live 工作室这五层以前都是 `if (flag) Page(...)` ——
 * 开就是"啪"地一屏盖上来，关就是"啪"地消失，中间没有任何一帧过渡。这是整个应用里
 * 最突兀的一类动作：它动的不是某个控件，而是整块屏幕。
 *
 * 苹果的全屏模态是**轻推 + 淡入**：位移只有屏高的百分之几，靠透明度和位移一起
 * 说明"这一层是从上面盖下来的"，而不是从侧面飞进来（那是导航栈的语汇）。退场
 * 更快、位移更小，因为退场时用户的注意力已经在别处了。
 *
 * 位移取 `it / 28`（约 3.5% 屏高）：再大就成了"抽屉"，太小又只剩淡入、显得黏。
 */
@Composable
fun PageOverlay(visible: Boolean, content: @Composable () -> Unit) {
    // [r125] 去掉 scaleIn/scaleOut。
    //
    // 上一版是"淡入 + 下滑 + 1.03 缩放"三件套。真机上那一层缩放带来两个问题：
    //  1. 整屏照片在被缩放的那一帧走的是位图插值 —— 图会糊一下再清晰，
    //     读起来像"图片还没加载完"，恰好是最廉价的一种观感；
    //  2. 三个动画同时动，眼睛不知道该看哪一个，反而显得"晃"。
    //
    // iOS 的系统模态（相册大图、观片台）只有**位移 + 透明度**：一层纸从下方
    // 轻轻抬上来盖住当前页，没有缩放、没有旋转。减到两样之后，动作干净、
    // 也不再有插值模糊。位移仍取屏高的 3.5%——它负责交代"这层是从哪来的"；
    // 退场更快、位移更小，因为退场不该抢注意力。
    androidx.compose.animation.AnimatedVisibility(
        visible = visible,
        enter = androidx.compose.animation.fadeIn(Motion.enter(Motion.FLOW)) +
            androidx.compose.animation.slideInVertically(
                animationSpec = Motion.settle(),
                initialOffsetY = { it / 28 },
            ),
        exit = androidx.compose.animation.fadeOut(Motion.exit(Motion.QUICK)) +
            androidx.compose.animation.slideOutVertically(
                animationSpec = Motion.exit(Motion.INSTANT),
                targetOffsetY = { it / 40 },
            ),
    ) { content() }
}

/**
 * 工具栏 / 按钮上的矢量小图标（r13）。
 *
 * 原来底栏三个按钮是文字字形「↺」「…」「⧉」——字形来自字体，粗细、基线、留白都不可控，
 * 混在真图标里一眼就"不是系统画的"。这里用 Canvas 按 24dp 网格画三枚，线宽统一 1.7dp、
 * 圆角端点，和系统 SF Symbols 的观感一致（也方便以后换色/换尺寸）。
 */
enum class Glyph {
    Undo, More, Copy, Plus, Grid, Pulse, Close, Document,
    // [r50] 已导出胶片列表 / 取景器 / 观片台 / 播放 / 视频 / 动态照片 / 展开箭头
    Roll, Frame, Lamp, Play, Video, Live, Chevron,
    // [r68] 拍照入口 / 取景器内的闪光灯与切换镜头
    Camera, Flash, Flip,
    // [r69] 定时器 / 调整面板 / 滤镜面板 / AE-AF 锁
    Timer, Sliders, Filters, Lock,
    // [r122] 实况预览的暂停
    Pause,
}

@Composable
fun GlyphIcon(
    glyph: Glyph, tint: Color = Color.White, box: androidx.compose.ui.unit.Dp = 22.dp,
    rotation: Float = 0f,
) {
    androidx.compose.foundation.Canvas(
        Modifier.size(box).graphicsLayer { rotationZ = rotation }
    ) {
        val s = size.minDimension
        // [r171.9.93] 图标刻印笔画：1.7→1.55dp 等效（s*0.070），让全套图形更像
        // 仪器面板上的激光刻线，而不是粗头系统图标；关键图形另加端帽/刻度细节。
        val stroke = s * 0.070f
        val c = center
        when (glyph) {
            Glyph.Undo -> {
                val r = s * 0.31f
                // 开口圆弧（顺时针 290°，缺口留右上），与 TickerSlider 的回位按钮同一几何
                drawArc(
                    color = tint, startAngle = -40f, sweepAngle = 290f, useCenter = false,
                    style = Stroke(width = stroke, cap = StrokeCap.Round),
                    topLeft = Offset(c.x - r, c.y - r), size = Size(r * 2f, r * 2f),
                )
                // 箭头：贴着弧的起点、沿逆时针切线指出。底边沿切线回退 12%，
                // 让三角和弧的圆头稍微咬合，看起来是"一个符号"而不是"弧 + 一块碎片"。
                val th = Math.toRadians(-40.0)
                val cosT = kotlin.math.cos(th).toFloat(); val sinT = kotlin.math.sin(th).toFloat()
                val p = Offset(c.x + r * cosT, c.y + r * sinT)
                val t = Offset(sinT, -cosT)
                val n = Offset(cosT, sinT)
                val apex = s * 0.135f; val half = s * 0.072f
                val base = Offset(p.x + t.x * apex * 0.10f, p.y + t.y * apex * 0.10f)
                drawPath(Path().apply {
                    moveTo(base.x + t.x * apex, base.y + t.y * apex)
                    lineTo(base.x + n.x * half, base.y + n.y * half)
                    lineTo(base.x - n.x * half, base.y - n.y * half)
                    close()
                }, tint)
                // 弧尾端帽刻线：与回位盘的机加工端帽同一笔
                val e = Math.toRadians(250.0)
                val cs = kotlin.math.cos(e).toFloat(); val sn = kotlin.math.sin(e).toFloat()
                val ex = c.x + r * cs; val ey = c.y + r * sn
                drawLine(tint, Offset(ex - sn * s * 0.028f, ey + cs * s * 0.028f),
                    Offset(ex + sn * s * 0.028f, ey - cs * s * 0.028f),
                    strokeWidth = stroke * 0.7f, cap = StrokeCap.Round)
            }
            Glyph.More -> {
                val r = s * 0.068f
                listOf(-1f, 0f, 1f).forEach { k ->
                    drawCircle(tint, radius = r, center = Offset(c.x + k * s * 0.235f, c.y))
                }
            }
            Glyph.Copy -> {
                // 两张同尺寸纸片沿对角线错开 d，整体按 d 的一半居中（否则图标会偏右下）。
                // 后面那张只画「左 + 上」两条边（L 形）—— 两个完整矩形叠在一起，重叠处的
                // 轮廓会互相穿过，看起来像画错了；这也是系统 content_copy 的做法。
                val w = s * 0.48f
                val d = w * 0.36f
                val l = -w * 0.5f + d * 0.5f     // 前面那张的左边
                val tp = -w * 0.5f + d * 0.5f    // 前面那张的上边
                drawPath(Path().apply {
                    moveTo(l - d, tp + w - d * 0.55f)
                    lineTo(l - d, tp - d)
                    lineTo(l + w - d * 0.55f, tp - d)
                }, tint, style = Stroke(width = stroke * 0.95f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                drawRoundRect(
                    color = tint, topLeft = Offset(l, tp),
                    size = Size(w, w), cornerRadius = CornerRadius(s * 0.085f),
                    style = Stroke(width = stroke * 0.95f),
                )
            }
            // [r14] 导入照片：一枚十字。线宽与其它图标统一，交点圆头不重叠（两段各让出半线宽）
            Glyph.Plus -> {
                val r = s * 0.30f
                drawLine(tint, Offset(c.x - r, c.y), Offset(c.x + r, c.y),
                    strokeWidth = stroke, cap = StrokeCap.Round)
                drawLine(tint, Offset(c.x, c.y - r), Offset(c.x, c.y + r),
                    strokeWidth = stroke, cap = StrokeCap.Round)
            }
            // [r14] 相册：2×2 四格（与系统"照片"图标的语汇一致，但角更圆、格间距更大）
            Glyph.Grid -> {
                val w = s * 0.30f
                val gap = s * 0.075f
                val rad = s * 0.055f
                val o = w / 2f + gap / 2f
                listOf(-o to -o, o to -o, -o to o, o to o).forEach { (dx, dy) ->
                    drawRoundRect(
                        color = tint,
                        topLeft = Offset(c.x + dx - w / 2f, c.y + dy - w / 2f),
                        size = Size(w, w), cornerRadius = CornerRadius(rad),
                        style = Stroke(width = stroke * 0.9f),
                    )
                }
            }
            // [r14] 关闭：两条对角交叉线（交叉点留 1px 空隙，避免圆头叠出一个小疙瘩）
            Glyph.Document -> {
                // 一张折角纸：轮廓 + 折角的斜边收口 + 两行内容线。
                // 纸的右边缘停在折角处，折角自己走一条斜线，才不像「缺了一角的矩形」。
                val w = s * 0.52f
                val h = s * 0.66f
                val fold = s * 0.18f
                val left = c.x - w * 0.5f
                val top = c.y - h * 0.5f
                val right = left + w
                val bottom = top + h
                val foldX = right - fold
                val foldY = top + fold
                drawPath(Path().apply {
                    moveTo(left, top)
                    lineTo(foldX, top)
                    lineTo(right, foldY)
                    lineTo(right, bottom)
                    lineTo(left, bottom)
                    close()
                }, tint, style = Stroke(width = stroke, join = StrokeJoin.Round))
                drawPath(Path().apply {
                    moveTo(foldX, top)
                    lineTo(foldX, foldY)
                    lineTo(right, foldY)
                }, tint, style = Stroke(width = stroke * 0.8f, join = StrokeJoin.Round))
                val lx = left + w * 0.2f
                drawLine(tint, Offset(lx, top + h * 0.56f), Offset(right - w * 0.2f, top + h * 0.56f),
                    strokeWidth = stroke * 0.85f, cap = StrokeCap.Round)
                drawLine(tint, Offset(lx, top + h * 0.76f), Offset(right - w * 0.38f, top + h * 0.76f),
                    strokeWidth = stroke * 0.85f, cap = StrokeCap.Round)
            }
            Glyph.Close -> {
                val r = s * 0.24f
                drawLine(tint, Offset(c.x - r, c.y - r), Offset(c.x - r * 0.12f, c.y - r * 0.12f),
                    strokeWidth = stroke, cap = StrokeCap.Round)
                drawLine(tint, Offset(c.x + r * 0.12f, c.y + r * 0.12f), Offset(c.x + r, c.y + r),
                    strokeWidth = stroke, cap = StrokeCap.Round)
                drawLine(tint, Offset(c.x + r, c.y - r), Offset(c.x + r * 0.12f, c.y - r * 0.12f),
                    strokeWidth = stroke, cap = StrokeCap.Round)
                drawLine(tint, Offset(c.x - r * 0.12f, c.y + r * 0.12f), Offset(c.x - r, c.y + r),
                    strokeWidth = stroke, cap = StrokeCap.Round)
            }
            // [r14] 诊断：一条心电图（表示"读数/信号"，而不是虫子或问号）
            Glyph.Pulse -> {
                val y = c.y
                val p = Path().apply {
                    moveTo(c.x - s * 0.33f, y)
                    lineTo(c.x - s * 0.16f, y)
                    lineTo(c.x - s * 0.07f, y - s * 0.18f)
                    lineTo(c.x + s * 0.03f, y + s * 0.20f)
                    lineTo(c.x + s * 0.13f, y - s * 0.06f)
                    lineTo(c.x + s * 0.20f, y)
                    lineTo(c.x + s * 0.33f, y)
                }
                drawPath(p, tint, style = Stroke(width = stroke * 0.95f,
                    cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
            // [r50] 已导出胶片：一条 35mm 片条（两侧齿孔），比"抽屉"更像这个软件的东西
            Glyph.Roll -> {
                val w = s * 0.46f
                val h = s * 0.62f
                val l = c.x - w / 2f
                val tp = c.y - h / 2f
                drawRoundRect(
                    color = tint, topLeft = Offset(l, tp), size = Size(w, h),
                    cornerRadius = CornerRadius(s * 0.05f),
                    style = Stroke(width = stroke * 0.95f),
                )
                val hw = w * 0.15f
                val hh = h * 0.075f
                for (i in 0 until 3) {
                    val yy = tp + h * (0.14f + i * 0.28f)
                    drawRoundRect(color = tint, topLeft = Offset(l - hw * 0.55f, yy), size = Size(hw, hh),
                        cornerRadius = CornerRadius(hh * 0.3f), style = Stroke(width = stroke * 0.7f))
                    drawRoundRect(color = tint, topLeft = Offset(l + w - hw * 0.45f, yy), size = Size(hw, hh),
                        cornerRadius = CornerRadius(hh * 0.3f), style = Stroke(width = stroke * 0.7f))
                }
            }
            // [r50] 取景器：四角括号 + 中心点
            Glyph.Frame -> {
                val e = s * 0.29f
                val arm = s * 0.16f
                listOf(
                    Triple(-1f, -1f, 0), Triple(1f, -1f, 1), Triple(-1f, 1f, 2), Triple(1f, 1f, 3)
                ).forEach { (sx, sy, _) ->
                    val x = c.x + sx * e
                    val y = c.y + sy * e
                    drawLine(tint, Offset(x, y), Offset(x - sx * arm, y), strokeWidth = stroke, cap = StrokeCap.Round)
                    drawLine(tint, Offset(x, y), Offset(x, y - sy * arm), strokeWidth = stroke, cap = StrokeCap.Round)
                }
                drawCircle(tint, radius = s * 0.045f, center = c)
                // 中心十字准星外环：取景器的刻印光学环
                drawCircle(tint, radius = s * 0.105f, center = c,
                    style = Stroke(width = stroke * 0.55f))
            }
            // [r50] 观片台：一枚灯箱（圆 + 上下两道光）
            Glyph.Lamp -> {
                drawCircle(tint, radius = s * 0.20f, center = Offset(c.x, c.y + s * 0.04f),
                    style = Stroke(width = stroke * 0.95f))
                drawLine(tint, Offset(c.x - s * 0.30f, c.y + s * 0.30f), Offset(c.x + s * 0.30f, c.y + s * 0.30f),
                    strokeWidth = stroke * 0.9f, cap = StrokeCap.Round)
                for (k in -1..1) {
                    val a = Math.toRadians((-90 + k * 25).toDouble())
                    val r0 = s * 0.28f
                    val r1 = s * 0.39f
                    drawLine(tint,
                        Offset(c.x + (r0 * kotlin.math.cos(a)).toFloat(), c.y - s * 0.02f + (r0 * kotlin.math.sin(a)).toFloat()),
                        Offset(c.x + (r1 * kotlin.math.cos(a)).toFloat(), c.y - s * 0.02f + (r1 * kotlin.math.sin(a)).toFloat()),
                        strokeWidth = stroke * 0.85f, cap = StrokeCap.Round)
                }
            }
            Glyph.Play -> {
                val r = s * 0.30f
                drawPath(Path().apply {
                    moveTo(c.x - r * 0.62f, c.y - r)
                    lineTo(c.x + r, c.y)
                    lineTo(c.x - r * 0.62f, c.y + r)
                    close()
                }, tint, style = Stroke(width = stroke * 0.95f, join = StrokeJoin.Round))
            }
            // [r122] 暂停：两条圆头竖线。用描边而不是实心块，
            // 和这一套图标（Play / Video 都是描边）同一种笔。
            Glyph.Pause -> {
                listOf(-1f, 1f).forEach { k ->
                    drawLine(
                        tint,
                        Offset(c.x + k * s * 0.115f, c.y - s * 0.25f),
                        Offset(c.x + k * s * 0.115f, c.y + s * 0.25f),
                        strokeWidth = stroke * 1.25f,
                        cap = StrokeCap.Round,
                    )
                }
            }
            Glyph.Video -> {
                val w = s * 0.62f
                val h = s * 0.46f
                drawRoundRect(color = tint, topLeft = Offset(c.x - w / 2f, c.y - h / 2f), size = Size(w, h),
                    cornerRadius = CornerRadius(s * 0.07f), style = Stroke(width = stroke * 0.95f))
                val r = s * 0.09f
                drawPath(Path().apply {
                    moveTo(c.x - r * 0.5f, c.y - r)
                    lineTo(c.x + r * 0.85f, c.y)
                    lineTo(c.x - r * 0.5f, c.y + r)
                    close()
                }, tint, style = Stroke(width = stroke * 0.8f, join = StrokeJoin.Round))
            }
            Glyph.Live -> {
                drawCircle(tint, radius = s * 0.30f, center = c, style = Stroke(width = stroke * 0.9f))
                drawCircle(tint, radius = s * 0.17f, center = c, style = Stroke(width = stroke * 0.9f))
                drawCircle(tint, radius = s * 0.055f, center = c)
            }
            // [r68] 相机：机身 + 取景窗 + 顶部小凸起（比"一个大圆圈"更像相机）
            Glyph.Camera -> {
                val w = s * 0.62f
                val h = s * 0.44f
                val l = c.x - w / 2f
                val tp = c.y - h / 2f + s * 0.03f
                drawRoundRect(color = tint, topLeft = Offset(l, tp), size = Size(w, h),
                    cornerRadius = CornerRadius(s * 0.09f), style = Stroke(width = stroke * 0.95f))
                // 顶部取景器凸起：只画上沿与两肩
                val tw = w * 0.30f
                val th = s * 0.09f
                drawPath(Path().apply {
                    moveTo(c.x - tw / 2f, tp)
                    lineTo(c.x - tw / 2f, tp - th)
                    lineTo(c.x + tw / 2f, tp - th)
                    lineTo(c.x + tw / 2f, tp)
                }, tint, style = Stroke(width = stroke * 0.85f, join = StrokeJoin.Round))
                drawCircle(tint, radius = h * 0.29f, center = Offset(c.x, tp + h * 0.52f),
                    style = Stroke(width = stroke * 0.9f))
                // [r171.9.93] 镜头内刻点 + 机身右下采光窗，精密相机刻印细节
                drawCircle(tint, radius = s * 0.025f, center = Offset(c.x, tp + h * 0.52f))
                drawLine(tint,
                    Offset(l + w * 0.82f, tp + h * 0.24f),
                    Offset(l + w * 0.82f, tp + h * 0.40f),
                    strokeWidth = stroke * 0.65f, cap = StrokeCap.Round)
            }
            // [r68] 闪光灯：一道折线闪电
            Glyph.Flash -> {
                val h = s * 0.30f
                drawPath(Path().apply {
                    moveTo(c.x + s * 0.06f, c.y - h)
                    lineTo(c.x - s * 0.10f, c.y + s * 0.02f)
                    lineTo(c.x + s * 0.01f, c.y + s * 0.02f)
                    lineTo(c.x - s * 0.06f, c.y + h)
                    lineTo(c.x + s * 0.11f, c.y - s * 0.03f)
                    lineTo(c.x, c.y - s * 0.03f)
                    close()
                }, tint, style = Stroke(width = stroke * 0.85f, join = StrokeJoin.Round))
            }
            // [r68] 切换镜头：一个环形箭头（回转语义，与"前后摄互换"一致）
            Glyph.Flip -> {
                val r = s * 0.27f
                drawArc(color = tint, startAngle = -60f, sweepAngle = 250f, useCenter = false,
                    style = Stroke(width = stroke * 0.95f, cap = StrokeCap.Round),
                    topLeft = Offset(c.x - r, c.y - r), size = Size(r * 2f, r * 2f))
                val a = Math.toRadians(-60.0)
                val p = Offset(c.x + (r * kotlin.math.cos(a)).toFloat(), c.y + (r * kotlin.math.sin(a)).toFloat())
                val d = s * 0.11f
                drawPath(Path().apply {
                    moveTo(p.x + d, p.y - d * 0.2f)
                    lineTo(p.x - d * 0.35f, p.y - d * 0.55f)
                    lineTo(p.x - d * 0.1f, p.y + d * 0.75f)
                    close()
                }, tint)
            }
            // [r69] 定时器：一个钟面 + 两根指针
            Glyph.Timer -> {
                val r = s * 0.28f
                drawCircle(tint, radius = r, center = c, style = Stroke(width = stroke * 0.95f))
                drawLine(tint, Offset(c.x, c.y - r * 0.62f), Offset(c.x, c.y),
                    strokeWidth = stroke * 0.9f, cap = StrokeCap.Round)
                drawLine(tint, Offset(c.x, c.y), Offset(c.x + r * 0.48f, c.y + r * 0.18f),
                    strokeWidth = stroke * 0.9f, cap = StrokeCap.Round)
                // 12 点刻线：机械计时器的整点标记
                drawLine(tint, Offset(c.x, c.y - r), Offset(c.x, c.y - r * 0.80f),
                    strokeWidth = stroke * 0.6f, cap = StrokeCap.Round)
            }
            // [r69] 调整：三条滑轨，每条上一个小圆点（"可调"最直白的符号）
            Glyph.Sliders -> {
                val w = s * 0.34f
                val ys = listOf(-0.19f, 0f, 0.19f)
                val knobs = listOf(0.42f, -0.5f, 0.16f)
                ys.forEachIndexed { i, k ->
                    val y = c.y + s * k
                    drawLine(tint, Offset(c.x - w, y), Offset(c.x + w, y),
                        strokeWidth = stroke * 0.85f, cap = StrokeCap.Round)
                    drawCircle(tint, radius = s * 0.062f, center = Offset(c.x + w * knobs[i], y))
                    // 轨道两端刻印挡块，和刻度推杆的端帽同一套工艺
                    for (ex in listOf(c.x - w, c.x + w)) {
                        drawLine(tint, Offset(ex, y - s * 0.035f), Offset(ex, y + s * 0.035f),
                            strokeWidth = stroke * 0.55f, cap = StrokeCap.Round)
                    }
                }
            }
            // [r69] 滤镜：三枚交叠的圆（彩色滤镜转盘的语汇）
            Glyph.Filters -> {
                val r = s * 0.19f
                val d = s * 0.155f
                drawCircle(tint, radius = r, center = Offset(c.x - d, c.y - d * 0.55f),
                    style = Stroke(width = stroke * 0.85f))
                drawCircle(tint, radius = r, center = Offset(c.x + d, c.y - d * 0.55f),
                    style = Stroke(width = stroke * 0.85f))
                drawCircle(tint, radius = r, center = Offset(c.x, c.y + d * 0.75f),
                    style = Stroke(width = stroke * 0.85f))
            }
            // [r69] 锁定：一把锁（AE/AF 已经锁住）
            Glyph.Lock -> {
                val w = s * 0.24f
                val h = s * 0.19f
                val top = c.y - s * 0.02f
                drawRoundRect(
                    color = tint, topLeft = Offset(c.x - w, top), size = Size(w * 2f, h * 2f),
                    cornerRadius = CornerRadius(s * 0.06f), style = Stroke(width = stroke * 0.9f),
                )
                drawArc(
                    color = tint, startAngle = 180f, sweepAngle = 180f, useCenter = false,
                    style = Stroke(width = stroke * 0.9f, cap = StrokeCap.Round),
                    topLeft = Offset(c.x - w * 0.62f, top - w * 0.72f),
                    size = Size(w * 1.24f, w * 1.24f),
                )
            }
            Glyph.Chevron -> {
                val w = s * 0.14f
                val h = s * 0.22f
                drawPath(Path().apply {
                    moveTo(c.x - w * 0.4f, c.y - h)
                    lineTo(c.x + w * 0.6f, c.y)
                    lineTo(c.x - w * 0.4f, c.y + h)
                }, tint, style = Stroke(width = stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
    }
}
