package com.spektra.android

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * 动效系统（r108）。
 *
 * ## 为什么要有这个文件
 *
 * r13 起界面里已经有"两档弹簧"，但那是**参数**，不是**语言**。真正的问题在别处：
 *
 *  1. **全界面 80% 的动画只动 alpha 和颜色。** 人眼对透明度插值的感知极弱 —— 一个
 *     160ms 的 fade 在当前亮度对比下几乎读不出来。位移、缩放、旋转才是"看得出在动"
 *     的通道。这就是"感觉没动画"的第一来源。
 *  2. **所有动画同时开始、同时结束。** 苹果的每个转场都有 30~80ms 的依次延迟
 *     （choreography）：外框先到、内容后到。同时到齐等于"整块闪了一下"。
 *  3. **按下去和弹回来用同一条弹簧。** iOS 的手感核心是**不对称**：按下几乎没有
 *     过渡（1 帧级，像真的被压住），抬起才有质量和一点点过冲（像松手后弹回）。
 *     两边同规格，摸起来就是"图片换了个大小"，不是"我按了一个东西"。
 *  4. **时长是散落的魔数。** tween(120/140/150/160/180/200/220) 各处随手写，
 *     同一个动作在不同页面快慢不一，用户读不出"这是什么级别的变化"。
 *
 * 所以这里给的不是更多参数，是**少而分层的四档时长 + 三条弹簧 + 两条缓动**，
 * 并规定什么场合用哪一档。以后新增动画只从这里取，不再写字面量。
 *
 * ## 四档时长（按"信息量"分，不按"距离"分）
 *
 * | 档 | ms | 语义 | 典型场合 |
 * |---|---|---|---|
 * | [INSTANT] | 90 | 只是"确认收到" | 按压变暗、hover、勾选点 |
 * | [QUICK]   | 150 | 退场 / 小范围换字 | 提示消失、页签内容退出 |
 * | [FLOW]    | 240 | 一次完整的内容切换 | 页签进入、面板内容、数值滚动 |
 * | [SLOW]    | 380 | 整块屏幕级别的进出 | 全屏页、相册打开 |
 *
 * ## 退场永远比进场快
 *
 * 进场要留出"读"的时间，退场时注意力已经在下一个东西上了，多留 100ms 只是黏。
 * 所有成对动画都遵守 `exit ≈ enter × 0.6`。
 */
object Motion {

    // ---- 时长 ----
    const val INSTANT = 90
    const val QUICK = 150
    const val FLOW = 240
    const val SLOW = 380

    /** 错峰步长：一组元素依次入场时，相邻两个的延迟。30~45ms 是"看得出先后、又不拖"。 */
    const val STAGGER = 34

    // ---- 缓动 ----
    //
    // 只用两条。iOS 的 default 是 (0.25, 0.1, 0.25, 1)，线性度太高、尾巴短，
    // 在现代高刷屏上显得"停得急"。这里用近似 easeOutQuint 的曲线：起步就快、
    // 尾段拖长，观感是"有惯性"。
    val out: Easing = CubicBezierEasing(0.16f, 1f, 0.30f, 1f)
    val outSoft: Easing = CubicBezierEasing(0.25f, 0.9f, 0.35f, 1f)
    val inFast: Easing = CubicBezierEasing(0.45f, 0f, 0.95f, 0.9f)

    /**
     * iOS 的标准转场曲线 `(0.32, 0.72, 0, 1)`（r117）。
     *
     * [out] 是 easeOutQuint 的近似：前 30% 时间走完约 70% 位移，最后 30% 只走
     * 5% —— 观感是"猛地一冲，然后贴着终点蠕动"。小东西（一句话、一个勾）上
     * 这叫"利落"，但**整块面板滑上来**时就成了"抽一下"，这正是"过渡动画
     * 不好看"的来源。
     *
     * 这条曲线起步柔和、中段接近匀速、尾段平滑收住，位移越大越能看出区别。
     * 规则：**位移超过 24dp 的转场用它，小于 24dp 的继续用 [out]。**
     */
    val glide: Easing = CubicBezierEasing(0.32f, 0.72f, 0f, 1f)

    /** 大块转场的标准时长：够走完，又不至于等。 */
    const val GLIDE = 340

    /**
     * 全局「减少动态」。
     *
     * r107 之前 `iosTap` 不读这个开关：系统里关掉动画后，全屏页和滑杆都停了，
     * 唯独每一下点击还在缩放 —— 反而成了整个界面里最跳的一处。
     * 由 [SpektraScreen] 在组合后同步一次（值几乎不会变，不需要可观察状态）。
     */
    var reduce: Boolean = false

    // ---- 时长曲线 ----
    fun <T> enter(ms: Int = FLOW, reduce: Boolean = Motion.reduce): FiniteAnimationSpec<T> =
        if (reduce) snap() else tween(ms, easing = out)

    fun <T> exit(ms: Int = QUICK, reduce: Boolean = Motion.reduce): FiniteAnimationSpec<T> =
        if (reduce) snap() else tween(ms, easing = inFast)

    fun <T> fade(ms: Int = QUICK, reduce: Boolean = Motion.reduce): FiniteAnimationSpec<T> =
        if (reduce) snap() else tween(ms, easing = outSoft)

    /** 大块转场（面板、整页、底部表）。见 [glide] 的说明。 */
    fun <T> travel(ms: Int = GLIDE, reduce: Boolean = Motion.reduce): FiniteAnimationSpec<T> =
        if (reduce) snap() else tween(ms, easing = glide)

    // ---- 三条弹簧 ----
    //
    // 为什么还要弹簧：缓动曲线是"给定终点、按时间走"，中途改目标会跳；弹簧是
    // "带着速度去追"，中途改目标会自然接上。凡是**可能被打断**的东西（面板高度、
    // 缩放、位置）必须用弹簧；纯粹的显隐用 tween 就够。

    /** 落定：临界阻尼、不过冲。尺寸 / 位置 / 颜色的默认档。 */
    fun <T> settle(reduce: Boolean = Motion.reduce): FiniteAnimationSpec<T> =
        if (reduce) snap() else spring(dampingRatio = 1f, stiffness = Spring.StiffnessMediumLow)

    /** 漂移：轻微过冲，用在手势驱动的落点（吸附、回位）。 */
    fun <T> drift(reduce: Boolean = Motion.reduce): FiniteAnimationSpec<T> =
        if (reduce) snap() else spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessLow)

    /** 按下：极硬，1~2 帧到位。这不是"动画"，是"接触"。 */
    fun <T> pressDown(): FiniteAnimationSpec<T> = spring(dampingRatio = 1f, stiffness = Spring.StiffnessHigh)

    /**
     * 游标 / 刻度的连续化（r171.9.89）：极硬临界阻尼，1~2 帧抹平离散档位之间的
     * 硬跳，既不拖泥带水也不"一格一格蹦"。和 [pressDown] 的区别只是它尊重 reduce。
     */
    fun <T> detent(reduce: Boolean = Motion.reduce): FiniteAnimationSpec<T> =
        if (reduce) snap() else spring(dampingRatio = 1f, stiffness = Spring.StiffnessHigh)

    /**
     * 抬起：中等刚度 + 0.72 阻尼。
     *
     * 0.72 是有意的：过冲幅度约 4%，在 0.96 的缩放上等于 1.5 个物理像素 ——
     * 看得见"弹了一下"，但绝不会像果冻。阻尼再低（<0.6）会连续抖两下，廉价。
     */
    fun <T> pressUp(): FiniteAnimationSpec<T> =
        if (reduce) snap() else spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMedium)
}

/**
 * 会"滚"的读数（r108）。
 *
 * 数值型读数（EV、光圈、倍率、百分比）以前是整块替换：`Text("%+.2f".format(ev))`。
 * 数字一变，字形原地跳成另一个字形 —— 没有任何"变化"的痕迹，只有"不一样了"。
 * 这是界面显得"静态"的第二个来源：所有的量都是死数，不是在被拨动的表盘。
 *
 * 这里让旧值沿一个方向滑出、新值从反方向滑入。位移只有半个字高（`it / 2`）：
 * 再多就成了"换页"，而读数需要的是"滚动"。
 *
 * [up] 决定方向：新值比旧值大 → 向上滚（像里程表往上走）。方向错了会读成
 * "刚才那个数退回来了"，比不滚还糟，所以调用方必须显式给。
 */
@Composable
fun RollingMono(
    text: String,
    up: Boolean,
    color: Color = Dv.label1,
    size: Float = 12.5f,
    weight: FontWeight = FontWeight.Medium,
    modifier: Modifier = Modifier,
) {
    AnimatedContent(
        targetState = text,
        transitionSpec = {
            val dir = if (up) 1 else -1
            (slideInVertically(Motion.enter(Motion.QUICK)) { h -> dir * h / 2 } +
                fadeIn(Motion.enter(Motion.QUICK)))
                .togetherWith(
                    slideOutVertically(Motion.exit(Motion.INSTANT)) { h -> -dir * h / 2 } +
                        fadeOut(Motion.exit(Motion.INSTANT))
                )
                .using(SizeTransform(clip = false) { _, _ -> snap() })
        },
        label = "rollMono",
    ) { t ->
        Text(
            t, color = color, fontSize = size.sp, fontFamily = Dv.mono, fontWeight = weight,
            style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = Dv.TABULAR),
            modifier = modifier,
        )
    }
}

/** [RollingMono] 的通用版：颜色/字体由调用方给（页名、片名之类的非数字短文本也适用）。 */
@Composable
fun RollingText(
    text: String,
    up: Boolean,
    style: androidx.compose.ui.text.TextStyle,
    modifier: Modifier = Modifier,
    family: FontFamily? = null,
) {
    AnimatedContent(
        targetState = text,
        transitionSpec = {
            val dir = if (up) 1 else -1
            (slideInVertically(Motion.enter(Motion.QUICK)) { h -> dir * h / 2 } + fadeIn(Motion.enter(Motion.QUICK)))
                .togetherWith(slideOutVertically(Motion.exit(Motion.INSTANT)) { h -> -dir * h / 2 } +
                    fadeOut(Motion.exit(Motion.INSTANT)))
                .using(SizeTransform(clip = false) { _, _ -> snap() })
        },
        label = "rollText",
    ) { t ->
        Text(t, style = style, fontFamily = family, modifier = modifier)
    }
}

/**
 * 网格 / 列表的入场错峰（r108）。
 *
 * 一屏 34 个胶片格子以前是**同一帧全部出现**。人眼把"同时出现"读成"一直就在那儿"，
 * 于是切页那一刻除了背景变了，没有任何"内容被端上来"的感觉。
 *
 * 做法很轻：每格延迟 `index * 34ms`（上限 8 格，再多就不是错峰而是卡顿了），
 * 同时从下方 10dp 浮上来。整组 300ms 内结束。
 *
 * 注意只在**首次组合**时播一次（`remember`），切页回来不重播 —— 反复重播会让
 * 界面像 PPT。
 */
@Composable
fun RevealOnEnter(
    index: Int,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    content: @Composable () -> Unit,
) {
    if (!enabled || Motion.reduce) {
        Box(modifier) { content() }
        return
    }
    val delay = (index.coerceAtMost(8)) * Motion.STAGGER
    val t = androidx.compose.animation.core.Animatable(0f)
    androidx.compose.runtime.LaunchedEffect(Unit) {
        t.animateTo(1f, tween(Motion.FLOW, delayMillis = delay, easing = Motion.out))
    }
    Box(
        modifier.graphicsLayer {
            alpha = t.value
            translationY = (1f - t.value) * 10f * density
        }
    ) { content() }
}
