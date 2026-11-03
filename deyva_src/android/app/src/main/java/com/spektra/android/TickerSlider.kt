package com.spektra.android

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt

/**
 * 苹果式「山丘刻度」滑块 —— apple-interface-design 规范 · 形态级重做。
 *
 * 视觉（醒目 + 苹果质感）：
 *  - 一条圆角胶囊「轨道槽」承载刻度（玻璃基座），刻度从槽上向上生长——不再悬空细碎；
 *  - 刻度整体加粗：主刻度粗而清晰，当前刻度最粗、用垂直渐变 + 顶部柔光辉光作高光焦点；
 *  - 主刻度距当前越近越亮（距离渐隐），形成「中间最高、两边渐低」的平滑山丘（高斯）；
 *  - 次刻度压到极淡，减少噪音，焦点服从优先级。
 *
 * 交互/动效（Apple 流体）：
 *  - 吸附：值只落在刻度档位（snapStep 粒度）；
 *  - 拖动时山丘「纯跟手」——高度由 value 直接推导、无动画重置，绝不闪烁卡顿；
 *  - 按下瞬间一次柔和淡入（可中断弹簧），松手后保持凸起表达当前位置；
 *  - 跨刻度触觉随速度分级：慢=TICK 清脆 / 中=CLICK / 快=DOUBLE_CLICK；
 *  - 「减少动态」时淡入降级为瞬时。
 *
 * 触觉安全：vibrate() 需 VIBRATE 权限，try-catch 兜底，权限被拒也不闪退。
 */
@Composable
fun TickerSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    snapStep: Float,    // 吸附粒度 = 每个刻度的间隔（值档位 + 震动 + 次刻度）
    majorStep: Float,   // 主刻度间隔（视觉较亮，层级更强）
    reduceMotion: Boolean,
    modifier: Modifier = Modifier,
) {
    val ctx = LocalContext.current
    val d = LocalDensity.current
    val tickBaseH = with(d) { 9.dp.toPx() }      // 刻度平时高度（粗而明显）
    val peakH = with(d) { 18.dp.toPx() }         // 当前刻度上浮峰值（山丘最高点）
    val sigma = 1.15f                            // 山丘宽度（越大越缓、越宽）
    val glowR = with(d) { 7.dp.toPx() }          // 当前刻度顶部柔光半径
    val edgePad = with(d) { 10.dp.toPx() }

    val start = valueRange.start
    val span = valueRange.endInclusive - start

    // 当前吸附档位索引；山丘高度直接由 value 推导（纯跟手，无动画重置）
    val currentIdx = ((value - start) / snapStep).roundToInt()

    // 山丘「淡入」：仅按下瞬间从平缓弹起一次，拖动中保持（解决闪烁卡顿）
    val bump = remember { Animatable(0f) }
    var dragging by remember { mutableStateOf(false) }
    val bounceSpec: AnimationSpec<Float>? = if (reduceMotion) null else
        spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMedium)
    LaunchedEffect(dragging, reduceMotion) {
        if (dragging && bump.value < 0.9f) {
            if (bounceSpec == null) bump.snapTo(1f) else { bump.snapTo(0f); bump.animateTo(1f, bounceSpec) }
        } else if (!dragging && bump.value <= 0f) {
            if (bounceSpec == null) bump.snapTo(1f) else bump.animateTo(1f, bounceSpec)
        }
    }

    // iOS 式跨刻度触觉，随拖动速度分级；权限缺失/异常时静默降级，绝不闪退
    fun hapticTick(speedPxPerMs: Float) {
        runCatching {
            val v = ctx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator ?: return
            if (Build.VERSION.SDK_INT >= 29) {
                val eff = when {
                    speedPxPerMs >= 1.2f -> VibrationEffect.EFFECT_DOUBLE_CLICK  // 快速横扫：急促双连
                    speedPxPerMs >= 0.4f -> VibrationEffect.EFFECT_CLICK          // 中速：中等
                    else -> VibrationEffect.EFFECT_TICK                            // 慢速逐格：清脆单次
                }
                v.vibrate(VibrationEffect.createPredefined(eff))
            } else if (Build.VERSION.SDK_INT >= 26) {
                v.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK))
            } else @Suppress("DEPRECATION") v.vibrate(8)
        }
    }

    var lastTick by remember { mutableIntStateOf(Int.MIN_VALUE) }

    Canvas(
        modifier
            .height(48.dp)
            .fillMaxWidth()
            .pointerInput(valueRange, snapStep) {
                val trackW = size.width.toFloat()                 // 手势回调无 PointerInputScope，提前捕获
                val fracOf = { px: Float -> ((px - edgePad) / (trackW - 2 * edgePad)).coerceIn(0f, 1f) }
                val idxOf = { v: Float -> kotlin.math.round((v - start) / snapStep).toInt() }
                var lastX = -1f
                var lastT = 0L
                detectHorizontalDragGestures(
                    onDragStart = { pos ->
                        dragging = true
                        lastTick = idxOf(start + span * fracOf(pos.x))
                        lastX = pos.x; lastT = SystemClock.uptimeMillis()
                    },
                    onDragEnd = { dragging = false; onValueChangeFinished() },
                    onDragCancel = { dragging = false; onValueChangeFinished() },
                ) { change, _ ->
                    change.consume()
                    val x = change.position.x
                    val t = change.uptimeMillis
                    val speed = if (lastT > 0 && t > lastT) abs(x - lastX) / (t - lastT) else 0f
                    lastX = x; lastT = t
                    val idx = idxOf(start + span * fracOf(x))
                    if (idx != lastTick) { lastTick = idx; hapticTick(speed) }
                    onValueChange((start + idx * snapStep).coerceIn(start, valueRange.endInclusive))
                }
            }
    ) {
        val w = size.width; val h = size.height
        val baseY = h * 0.70f                        // 轨道中线 / 刻度基座
        val usableW = (w - 2 * edgePad).coerceAtLeast(1f)
        val xOf = { v: Float -> edgePad + (v - start) / span * usableW }
        val nTicks = (span / snapStep).roundToInt()

        // 山丘高度轮廓：以当前刻度为中心的高斯曲线；乘以 bump 做按下淡入
        val liftOf = { dist: Int -> peakH * exp(-(dist * dist) / (2f * sigma * sigma)) * bump.value }

        for (i in 0..nTicks) {
            val v = start + i * snapStep
            val x = xOf(v.coerceIn(start, valueRange.endInclusive))
            val isMajor = abs(((v - start) / majorStep) - ((v - start) / majorStep).roundToInt()) < 1e-4f
            val dist = abs(i - currentIdx)
            val topH = tickBaseH + liftOf(dist)
            val top = Offset(x, baseY - topH)
            val bottom = Offset(x, baseY)
            val cur = isMajor && dist == 0
            if (isMajor) {
                val fade = (1f - dist / 3f).coerceIn(0f, 1f)
                val alpha = 0.35f + 0.60f * fade     // 当前≈0.95，随距离衰减
                if (cur) {
                    // 当前刻度：最粗 + 垂直渐变 + 顶部柔光辉光（苹果高光焦点）
                    if (topH > tickBaseH + 0.5f)
                        drawCircle(Color.White.copy(alpha = 0.20f), radius = glowR, center = top)
                    drawLine(
                        brush = Brush.verticalGradient(
                            colors = listOf(Color.White.copy(alpha = 0.98f), Color.White.copy(alpha = 0.55f)),
                            startY = top.y, endY = baseY,
                        ),
                        start = top, end = bottom, strokeWidth = 3.0f, cap = StrokeCap.Round,
                    )
                } else {
                    drawLine(Color.White.copy(alpha = alpha), top, bottom, strokeWidth = 2.4f, cap = StrokeCap.Round)
                }
            } else {
                drawLine(Color.White.copy(alpha = 0.13f), top, bottom, strokeWidth = 1.4f, cap = StrokeCap.Round)
            }
        }
    }
}
