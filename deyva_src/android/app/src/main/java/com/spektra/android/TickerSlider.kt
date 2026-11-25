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

            // ---------------- 玻璃槽（r122） ----------------
            //
            // r121 这里是 iOS 那套：4dp 平面胶囊 + 白色圆 knob。翻亮之后它
            // 整个失效了 —— 槽用 `Surface.raised`（纯白）画在白面板上，等于
            // 没有槽；刻度线是白 30%，在白底上完全看不见。用户看到的就是
            // "一条什么都没有的横线 + 一颗白球"，于是他说"拖动条也要做成
            // 液态玻璃"。
            //
            // 亮底上的玻璃槽必须**凹进去**：上缘是深线（影子落进槽里）、
            // 下缘是白线（槽的下沿受光）。这和按钮的"上白下深"正好相反，
            // 因为一个是凸起、一个是凹陷。这一条是整根滑杆成立的关键。
            // [r122] compact 8 → 10dp。
            //
            // 8dp 的槽在 600dpi 的屏上只有 13px 高，配上 5.5% 的黑，肉眼读到的
            // 是一条"若有若无的灰线"。滑杆是一个**可以抓的东西**，它首先要被看见。
            val trackH = (if (compact) 10f else 11f) * density
            val trackRect = Size(usableW, trackH)
            val trackTL = Offset(edgePad, cy - trackH / 2f)
            val trackR = androidx.compose.ui.geometry.CornerRadius(trackH / 2f)

            // 槽体：半透明深色（比纸暗一档），它才是"凹洞"的底面
            drawRoundRect(
                Color.Black.copy(alpha = 0.07f),
                topLeft = trackTL, size = trackRect, cornerRadius = trackR,
            )
            // 槽的内侧阴影：上缘一条 1px 深线 + 往下 30% 淡出 —— 光从上来，
            // 射进槽里的第一段一定是最暗的
            drawRoundRect(
                brush = Brush.verticalGradient(
                    0f to Color.Black.copy(alpha = 0.10f),
                    0.45f to Color.Transparent,
                    endY = trackH,
                ),
                topLeft = trackTL, size = trackRect, cornerRadius = trackR,
            )
            // 槽的下沿受光：一条极细的白线，压在槽底内侧 1px
            drawRoundRect(
                brush = Brush.verticalGradient(
                    0.55f to Color.Transparent,
                    1f to Color.White.copy(alpha = 0.85f),
                    endY = trackH,
                ),
                topLeft = trackTL, size = trackRect, cornerRadius = trackR,
                style = Stroke(1.dp.toPx()),
            )

            // ② 中立位刻度：上下各 7dp。亮底上它是**黑** 22%，
            //    画在槽里而不是压在槽上（比槽高 4dp，两头露出来）
            drawLine(
                Color.Black.copy(alpha = 0.24f),
                Offset(dx, cy - 7.dp.toPx()), Offset(dx, cy + 7.dp.toPx()),
                strokeWidth = 1.dp.toPx(),
            )

            // ③ 已走段：琥珀玻璃条。
            //
            // 不是一块平涂的琥珀：上缘亮一档、下缘深一档、两端胶囊。
            // 这三样让它读成"槽里的一段有色玻璃"，而不是"一条涂料"。
            if (abs(cx - dx) > 1f) {
                val l = minOf(cx, dx); val r2 = maxOf(cx, dx)
                val segH = trackH - 2.dp.toPx()
                val segTL = Offset(l, cy - segH / 2f)
                val segSize = Size(r2 - l, segH)
                drawRoundRect(
                    brush = Brush.verticalGradient(
                        0f to Color(0xFFF7AE3C),
                        0.45f to Dv.accent,
                        1f to Color(0xFFC9760A),
                    ),
                    topLeft = segTL, size = segSize,
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(segH / 2f),
                )
                // 顶部一条高光：玻璃条受光的那一面
                drawRoundRect(
                    brush = Brush.verticalGradient(
                        0f to Color.White.copy(alpha = 0.55f),
                        0.5f to Color.Transparent,
                        endY = segH * 0.55f,
                    ),
                    topLeft = segTL, size = segSize,
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(segH / 2f),
                )
            }

            // ④ knob：玻璃球（r122）。
            //
            // 上一版是一颗纯白圆 + 一圈黑晕。翻亮之后白球压在米白面板上只剩
            // 一个灰边，读起来像"一个洞"。现在的构造是四层：
            //   投影 → 球体（左上亮、右下暗的径向渐变）→ 一圈亮边 → 一点高光
            // 它就是一颗小的、实心的玻璃珠。
            val kr = (if (compact) 8f else 9f) * density * (if (dragging) 1.08f else 1f)
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(Color.Black.copy(alpha = 0.30f), Color.Transparent),
                    center = Offset(cx, cy + 2f * density),
                    radius = kr * 1.9f,
                ),
                radius = kr * 1.9f,
                center = Offset(cx, cy + 2f * density),
            )
            drawCircle(
                brush = Brush.radialGradient(
                    0f to Color(0xFFFFFFFF),
                    0.42f to Color(0xFFFDFBF6),
                    1f to Color(0xFFE7E0D2),
                    center = Offset(cx - kr * 0.35f, cy - kr * 0.40f),
                    radius = kr * 1.5f,
                ),
                radius = kr,
                center = Offset(cx, cy),
            )
            drawCircle(
                color = Color.White.copy(alpha = 0.95f),
                radius = kr * 0.98f,
                center = Offset(cx, cy),
                style = Stroke(1.dp.toPx()),
            )
            drawCircle(
                color = Color.Black.copy(alpha = 0.10f),
                radius = kr,
                center = Offset(cx, cy),
                style = Stroke(0.8.dp.toPx()),
            )
            drawCircle(
                brush = Brush.radialGradient(
                    0f to Color.White.copy(alpha = 0.85f),
                    1f to Color.Transparent,
                    center = Offset(cx - kr * 0.32f, cy - kr * 0.34f),
                    radius = kr * 0.75f,
                ),
                radius = kr * 0.75f,
                center = Offset(cx - kr * 0.32f, cy - kr * 0.34f),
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
        // [r122] 颜色全部翻过来：r121 这里是"白 9% 底 + 白 90% 图标"，
        // 在白面板上等于一个**隐形按钮** —— 用户根本不知道那个回位钮在哪。
        Box(
            Modifier.size(26.dp).clip(androidx.compose.foundation.shape.CircleShape)
                .background(Color.Black.copy(alpha = if (enabled) 0.055f else 0.025f))
                .border(1.dp, Color.Black.copy(alpha = if (enabled) 0.13f else 0.05f),
                    androidx.compose.foundation.shape.CircleShape),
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
