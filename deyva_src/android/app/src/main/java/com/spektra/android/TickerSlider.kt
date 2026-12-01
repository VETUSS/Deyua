package com.spektra.android

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 读数杆（r114）。
 *
 * 前几代依次画过：三态刻度（一堆小竖线 + 焦点光晕，每帧 200 次 drawLine，是
 * 界面"发灰"的根源）→ 1px 轨道 + 朱红竖条游标（干净，但像音量推子）。
 *
 * 这一代是 iOS Slider 的形：**一条 4dp 胶囊轨道 + 一枚白色圆 knob**。
 * 四样东西，每样对应一句人话：
 *   ① 4dp 胶囊轨道（白 10%）            —— 值的范围
 *   ② 默认值处一根 1px 短竖线（白 30%）  —— 中立位在哪（最重要的信息）
 *   ③ 从默认值到 knob 的琥珀段          —— 我加了多少 / 减了多少
 *   ④ 15dp 白圆 knob + 一圈软影         —— 值现在在哪
 *
 * ③ 从**默认值**画起而不是从最左端画起：大部分参数是双极的（−100…+100），
 * 从中立位往外长才读得出"我加了多少"；从最左端画，负值会被读成"还剩这么多没用"。
 *
 * knob 只在拖动时鼓一点（15 → 17dp）。这是 iOS 的细节：手指压上去时它
 * 短暂地"变大了一点"，抬起来又缩回去 —— 一个 2dp 的呼吸，但手感完全不同。
 *
 * 手感（拖动 / 点按定位 / 跨档触觉 / 端点实震）全部保留 —— 换的是画法，不是手感。
 */
@Composable
fun TickerSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    snapStep: Float,
    majorStep: Float,
    reduceMotion: Boolean,
    default: Float,
    compact: Boolean = false,
    /** 是否显示右侧的「回位」钮。导出质量这类"一路到底"的杆不需要回位。 */
    showReset: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val ctx = LocalContext.current
    val d = LocalDensity.current
    val edgePad = with(d) { 11.dp.toPx() }

    val start = valueRange.start
    val span = (valueRange.endInclusive - start).coerceAtLeast(1e-6f)

    // 手势块只按 valueRange/snapStep 重启，闭包里那份回调是第一次组合时的 ——
    // 必须通过 rememberUpdatedState 读最新值，否则会写回一份过期的参数快照。
    val emit = rememberUpdatedState(onValueChange)
    val finish = rememberUpdatedState(onValueChangeFinished)

    var dragging by remember { mutableStateOf(false) }

    fun hapticTick(speedPxPerMs: Float) {
        runCatching {
            val v = ctx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator ?: return
            if (Build.VERSION.SDK_INT >= 29) {
                val eff = when {
                    speedPxPerMs >= 1.2f -> VibrationEffect.EFFECT_DOUBLE_CLICK
                    speedPxPerMs >= 0.4f -> VibrationEffect.EFFECT_CLICK
                    else -> VibrationEffect.EFFECT_TICK
                }
                v.vibrate(VibrationEffect.createPredefined(eff))
            } else if (Build.VERSION.SDK_INT >= 26) {
                v.vibrate(VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK))
            } else @Suppress("DEPRECATION") v.vibrate(8)
        }
    }

    val dirty = abs(value - default) > (snapStep * 0.5f)

    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Canvas(
            Modifier
                .weight(1f)
                .height(if (compact) 34.dp else 40.dp)
                // 点：抬起才跳（按下即跳会在起手时把值甩飞）
                .pointerInput(valueRange, snapStep) {
                    detectTapGestures { pos ->
                        val usable = (size.width - 2 * edgePad).coerceAtLeast(1f)
                        val frac = ((pos.x - edgePad) / usable).coerceIn(0f, 1f)
                        val idx = ((start + span * frac - start) / snapStep).roundToInt()
                        val next = (start + idx * snapStep).coerceIn(start, valueRange.endInclusive)
                        emit.value(next)
                        Haptics.detent(ctx)
                        finish.value()
                    }
                }
                .pointerInput(valueRange, snapStep) {
                    val trackW = size.width.toFloat()
                    val fracOf = { px: Float -> ((px - edgePad) / (trackW - 2 * edgePad)).coerceIn(0f, 1f) }
                    val idxOf = { v: Float -> ((v - start) / snapStep).roundToInt() }
                    // 触觉抽稀：整条最多 20 次。200 档的杆一档一震会变成按摩器。
                    val nTicks = ((span / snapStep).roundToInt()).coerceAtLeast(1)
                    val stride = (nTicks / 20.0).roundToInt().coerceAtLeast(1)
                    var lastX = -1f
                    var lastT = 0L
                    var lastIdx = Int.MIN_VALUE
                    var lastBucket = Int.MIN_VALUE
                    var lastEdge = 0
                    detectHorizontalDragGestures(
                        onDragStart = { pos ->
                            dragging = true
                            val i = idxOf(start + span * fracOf(pos.x))
                            lastIdx = i; lastBucket = i / stride
                            lastX = pos.x; lastT = SystemClock.uptimeMillis()
                        },
                        onDragEnd = { dragging = false; finish.value() },
                        onDragCancel = { dragging = false; finish.value() },
                    ) { change, _ ->
                        change.consume()
                        val x = change.position.x
                        val t = change.uptimeMillis
                        val speed = if (lastT > 0 && t > lastT) abs(x - lastX) / (t - lastT) else 0f
                        lastX = x; lastT = t
                        val idx = idxOf(start + span * fracOf(x))
                        if (idx != lastIdx) {
                            val bucket = idx / stride
                            if (bucket != lastBucket) { lastBucket = bucket; hapticTick(speed) }
                            val e = when { idx <= 0 -> -1; idx >= nTicks -> 1; else -> 0 }
                            if (e != 0) { if (e != lastEdge) Haptics.edge(ctx); lastEdge = e } else lastEdge = 0
                            lastIdx = idx
                        }
                        emit.value((start + idx * snapStep).coerceIn(start, valueRange.endInclusive))
                    }
                }
        ) {
            val w = size.width
            val cy = size.height / 2f
            val usableW = (w - 2 * edgePad).coerceAtLeast(1f)
            val xOf = { v: Float -> edgePad + (v - start) / span * usableW }
            val cx = xOf(value.coerceIn(start, valueRange.endInclusive))
            val dx = xOf(default.coerceIn(start, valueRange.endInclusive))

            // ------------------------------------------------------------
            // [r148.2] 读数杆重画：从"玻璃槽 + 玻璃珠"改成**一根刻度尺**。
            //
            // 上一版是给米白纸写的：槽是 7% 黑（在近黑面板上不存在）、下沿
            // 一道白线（在黑底上就是一条刺眼的白边）、右上角一颗白球
            // （整屏最亮的圆形物）。真机上读起来是"一根白棍在黑色里划"，
            // 用户说"拨杆不好看，换一种样式"。
            //
            // 现在只留四样，全部是线：
            //   ① 1px 基线（发丝线）        —— 这根杆量的是哪一段
            //   ② 每个大档一根 3dp 短刻度    —— 刻度在哪，值是读得出来的
            //   ③ 中立位到游标的 2dp 琥珀线  —— 我加了多少 / 减了多少
            //   ④ 3×16dp 的琥珀游标          —— 值现在在哪
            // 没有球、没有槽、没有影子。它和相机的刻度轨、页签的下划线
            // 是同一套语言：颜色只在"值"上出现，结构全部由线交代。
            // ------------------------------------------------------------

            // ① 基线
            drawLine(
                Dv.separator,
                Offset(edgePad, cy), Offset(w - edgePad, cy),
                strokeWidth = 1.dp.toPx(),
            )

            // ② 大档刻度。档数太多的杆（200 档）不画 —— 会糊成一条实心带。
            val majors = (span / majorStep).roundToInt()
            if (majors in 1..48) {
                for (i in 0..majors) {
                    val v = start + i * majorStep
                    if (v > valueRange.endInclusive + 1e-4f) break
                    val x = xOf(v)
                    val isNeutral = abs(v - default) < (majorStep * 0.01f + 1e-4f)
                    val hh = (if (isNeutral) 6f else 3.5f) * density
                    drawLine(
                        if (isNeutral) Dv.label3 else Dv.separator,
                        Offset(x, cy - hh), Offset(x, cy + hh),
                        strokeWidth = 1.dp.toPx(),
                    )
                }
            }

            // ③ 已走段：从中立位长出去，不是从最左端 —— 双极参数才读得出方向
            if (abs(cx - dx) > 0.5f) {
                drawLine(
                    Dv.accent,
                    Offset(dx, cy), Offset(cx, cy),
                    strokeWidth = 2.dp.toPx(),
                    cap = StrokeCap.Round,
                )
            }

            // ④ 游标：一根 3dp 宽的琥珀竖条，拖动时两头顶出去 2dp
            val half = (if (dragging) 10f else 8f) * density
            drawRoundRect(
                color = Dv.accent,
                topLeft = Offset(cx - 1.5f * density, cy - half),
                size = Size(3f * density, half * 2f),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(1.5f * density),
            )
        }
        if (showReset) {
            ResetDot(
                enabled = dirty,
                onClick = {
                    onValueChange(default)
                    onValueChangeFinished()
                },
            )
        }
    }
}

/**
 * 「回位」按钮。始终占位、只在不在默认值上时才亮 —— 外观不随值左右跳动。
 * 视觉 22dp 的方框 + 一圈 ↺，触控 28×32dp。
 */
@Composable
private fun ResetDot(enabled: Boolean, onClick: () -> Unit) {
    val alpha = if (enabled) 1f else 0.20f
    Box(
        Modifier
            .size(width = 30.dp, height = 32.dp)
            .semantics { contentDescription = "回到默认值" }
            .then(
                if (enabled) Modifier.iosTap(pressScale = 0.9f, pressDim = 0.7f, haptic = true) { onClick() }
                else Modifier
            ),
        contentAlignment = Alignment.Center,
    ) {
        // [r148.2] 回位钮不再是一枚圆形玻璃：那在白纸上是一个槽，在近黑
        // 面板上却是一块比周围亮的圆盘，每根滑杆右边都挂一颗。现在只剩
        // 一根 12dp 的 ↺ 线，颜色随可用/不可用变——没有底、没有边。
        Box(
            Modifier.size(26.dp),
            contentAlignment = Alignment.Center,
        ) {
            Canvas(Modifier.size(12.dp)) {
                val stroke = 1.2.dp.toPx()
                val r = size.minDimension / 2f - 1.dp.toPx()
                val a0 = -40.0
                val ink = Dv.label2.copy(alpha = if (enabled) 0.95f else 0.35f)
                drawArc(
                    color = ink,
                    startAngle = a0.toFloat(), sweepAngle = 285f, useCenter = false,
                    style = Stroke(width = stroke, cap = StrokeCap.Round),
                    topLeft = Offset(center.x - r, center.y - r),
                    size = Size(r * 2f, r * 2f),
                )
                val th = Math.toRadians(a0)
                val cosT = kotlin.math.cos(th).toFloat()
                val sinT = kotlin.math.sin(th).toFloat()
                val p = Offset(center.x + r * cosT, center.y + r * sinT)
                val t = Offset(sinT, -cosT)
                val n = Offset(cosT, sinT)
                val apex = 1.9.dp.toPx()
                val half = 1.1.dp.toPx()
                val path = Path().apply {
                    moveTo(p.x + t.x * apex, p.y + t.y * apex)
                    lineTo(p.x + n.x * half, p.y + n.y * half)
                    lineTo(p.x - n.x * half, p.y - n.y * half)
                    close()
                }
                drawPath(path, ink)
            }
        }
    }
}
