package com.spektra.android

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 相机参数标尺。
 *
 * ## 为什么是刻度而不是滑杆
 *
 * 曝光三要素是**成档**的：快门按 1/3 或整档走（1/125 → 1/60），ISO 也是整档
 * （400 → 800），对焦是几段固定距离。用连续滑杆会出现"1/93 秒"这种没有人用的值，
 * 而且手指一抖就跳过两三档。
 *
 * 这里的做法：档位是离散的，每走一格"咔"一下（触感），当前值永远落在某个真实档位上。
 * 拖动时手指移动的距离累积起来，够半格才走一格 —— 这样小幅晃动不会误触。
 *
 * 刻度本身用 Canvas 画：主档（整档）长、次档（1/3 档）短，两侧渐隐表示"还能继续滚"。
 */
@Composable
fun CamRuler(
    title: String,
    values: List<Float>,
    label: (Float) -> String,
    selected: Float,
    onSelect: (Float) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    /** 副标题：说明这个参数在干什么，或者给出"自动"档位提示。 */
    hint: String? = null,
    /** 有它时右上角出现「AUTO」，点了退回自动。 */
    onAuto: (() -> Unit)? = null,
    autoActive: Boolean = false,
) {
    if (values.isEmpty()) return
    val haptic = LocalHapticFeedback.current
    val itemW = 26.dp

    // 当前索引：取离 selected 最近的那档
    val index = remember(values, selected) {
        values.indices.minByOrNull { abs(values[it] - selected) } ?: 0
    }
    var acc by remember { mutableFloatStateOf(0f) }
    // 拖动过程中 index 会随每次 onSelect 变化。如果把手势的 key 设成 index，
    // 每走一格手势就被取消重建 —— 手指还按着却拖不动第二格。
    // 这里用 rememberUpdatedState 取初始值，再由手势自己维护游标。
    val liveIndex by rememberUpdatedState(index)
    val scope = rememberCoroutineScope()

    // [r171.9.89] 刻度连续滑动：原先 index 一变整条刻度线原地重画，指针钉在
    // 中心，读起来像"数字换了"而不是"尺子在走"。现在拖动时刻度按手指位移
    // 连续跟手，松手后弹簧吸到最近一档；大读数同步滚动，指针跨档轻脉冲。
    val pos = remember(values) { Animatable(index.coerceIn(0, values.lastIndex).toFloat()) }
    var dragging by remember { mutableStateOf(false) }
    var dragPos by remember { mutableFloatStateOf(index.coerceIn(0, values.lastIndex).toFloat()) }
    val pulse = remember { Animatable(1f) }
    var prevIndex by remember { mutableIntStateOf(index) }
    var first by remember { mutableStateOf(true) }
    val rollUp = index >= prevIndex

    LaunchedEffect(index) {
        val target = index.coerceIn(0, values.lastIndex).toFloat()
        prevIndex = index
        if (!first) {
            pulse.snapTo(1.45f)
            launch { pulse.animateTo(1f, Motion.settle()) }
        }
        first = false
        if (!dragging && abs(pos.value - target) > 0.01f) {
            pos.animateTo(target, Motion.settle())
        }
    }

    val cur = values.getOrElse(index) { values.first() }
    val valueColor by animateColorAsState(
        if (autoActive) Dv.accentText else Dv.label1, Motion.fade(), label = "rulerValue"
    )

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(Dv.glassBar)
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        // ---- 标题行：参数名 + AUTO 开关 ----
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                title,
                color = Dv.label3, fontSize = 11.sp,
                fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f),
            )
            if (onAuto != null) {
                AutoChip(active = autoActive, onClick = onAuto)
            }
            Box(
                Modifier.padding(start = 8.dp).iosTap(haptic = true, pressDim = 0.5f) { onClose() }
            ) {
                Text("完成", color = Dv.accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
        }

        // ---- 大数值：与全局读数同语言，换档时沿滚动方向滑入 ----
        RollingText(
            label(cur),
            up = rollUp,
            style = TextStyle(
                color = valueColor,
                fontSize = 26.sp,
                fontWeight = FontWeight.Light,
                textAlign = TextAlign.Center,
            ),
            modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
        )

        // ---- 刻度 ----
        Box(
            Modifier
                .fillMaxWidth()
                .height(46.dp)
                .padding(top = 6.dp)
                .pointerInput(values) {
                    // 游标只在拖动开始时取一次，之后由手势自己推进 —— 这样手指不抬起来
                    // 就能连续走很多格
                    var stepIndex = liveIndex
                    val settleDrag = {
                        dragging = false
                        acc = 0f
                        scope.launch {
                            pos.snapTo(dragPos)
                            pos.animateTo(liveIndex.toFloat(), Motion.settle())
                        }
                    }
                    detectHorizontalDragGestures(
                        onDragStart = {
                            acc = 0f; stepIndex = liveIndex
                            dragging = true; dragPos = stepIndex.toFloat()
                        },
                        onDragEnd = { settleDrag() },
                        onDragCancel = { settleDrag() },
                    ) { change, dx ->
                        change.consume()
                        acc += dx
                        val step = itemW.toPx()
                        while (acc <= -step * 0.5f && stepIndex < values.size - 1) {
                            acc += step
                            stepIndex += 1
                            onSelect(values[stepIndex])
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                        while (acc >= step * 0.5f && stepIndex > 0) {
                            acc -= step
                            stepIndex -= 1
                            onSelect(values[stepIndex])
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        }
                        dragPos = (stepIndex + acc / step).coerceIn(0f, (values.size - 1).toFloat())
                    }
                }
        ) {
            Canvas(Modifier.fillMaxWidth().height(46.dp)) {
                val cx = size.width / 2f
                val step = itemW.toPx()
                val baseY = size.height - 4.dp.toPx()
                // 刻度按连续位置整体平移：手指每动一点，整条尺跟着走，而不是原地重画。
                val center = if (dragging) dragPos else pos.value
                val base = center.roundToInt()
                val frac = center - base
                // 多留一格覆盖 frac 带来的半格位移
                val span = (cx / step).roundToInt() + 2
                for (offset in -span..span) {
                    val i = base + offset
                    if (i !in values.indices) continue
                    val x = cx + (offset - frac) * step
                    // 主档：整数档（每 3 格一次，对应 1 整档），画长线；其余短线
                    val major = i % 3 == 0
                    val h = if (major) 18.dp.toPx() else 9.dp.toPx()
                    // 越靠边越淡，暗示可以继续滚
                    val dist = abs(x - cx) / (cx + step)
                    val a = (1f - dist).coerceIn(0.12f, 1f)
                    val col = if (i == index) Dv.label1 else Dv.label3.copy(alpha = a * 0.85f)
                    drawLine(
                        color = col,
                        start = Offset(x, baseY),
                        end = Offset(x, baseY - h),
                        strokeWidth = if (i == index) 2.2.dp.toPx() else 1.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                }
                // [r171.9.93] 中心指针重塑为车削滚花金属游标 + 琥珀基准线 + 导轨亮沿
                val p = pulse.value * (if (dragging) 1.25f else 1f)
                drawLine(
                    Mate.railLip.copy(alpha = 0.35f),
                    Offset(0f, baseY + 1.dp.toPx()), Offset(size.width, baseY + 1.dp.toPx()),
                    strokeWidth = 1.dp.toPx(),
                )
                drawLine(
                    color = Dv.accent,
                    start = Offset(cx, baseY + 1.dp.toPx()),
                    end = Offset(cx, baseY - (22f + (p - 1f) * 24f).dp.toPx()),
                    strokeWidth = 1.6.dp.toPx() * (0.72f + 0.28f * p),
                    cap = StrokeCap.Round,
                )
                drawKnurledThumb(
                    cx = cx, cy = baseY - 11.dp.toPx(),
                    width = 8.dp.toPx() * p, height = 16.dp.toPx() * p,
                    dragging = dragging, glow = if (dragging) 0.55f else 0f,
                )
                // 两侧渐隐遮罩
                drawRect(
                    brush = Brush.horizontalGradient(
                        listOf(Dv.glassBar, Color.Transparent)
                    ),
                    size = androidx.compose.ui.geometry.Size(cx * 0.45f, size.height),
                )
                drawRect(
                    brush = Brush.horizontalGradient(
                        listOf(Color.Transparent, Dv.glassBar)
                    ),
                    topLeft = Offset(size.width - cx * 0.45f, 0f),
                    size = androidx.compose.ui.geometry.Size(cx * 0.45f, size.height),
                )
            }
        }

        if (hint != null) {
            Text(
                hint, color = Dv.label3, fontSize = 10.sp,
                modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun AutoChip(active: Boolean, onClick: () -> Unit) {
    val bg by animateColorAsState(
        if (active) Dv.accentDim else Color.Transparent, Motion.fade(), label = "autoBg")
    val fg by animateColorAsState(
        if (active) Dv.accentText else Dv.label3, Motion.fade(), label = "autoFg")
    var pressed by remember { mutableStateOf(false) }
    Box(
        Modifier
            .then(if (active) Modifier.instrumentSurface(6.dp, base = Dv.accentDim,
                pressed = pressed, rim = Dv.accent.copy(alpha = 0.35f))
                  else Modifier.clip(RoundedCornerShape(6.dp)).background(bg))
            .iosTap(haptic = true, pressDim = 0.5f,
                onPressedChange = { pressed = it }, onClick = onClick)
            .padding(horizontal = 7.dp, vertical = 2.dp)
    ) {
        Text("AUTO", color = fg, fontSize = 9.sp, fontWeight = FontWeight.Bold)
    }
}

/**
 * 档位表。
 *
 * 全部按摄影惯用值给，不用"等分区间"：
 *  · 快门 1/8000 → 30 s，整档；
 *  · ISO 50 → 51200，1/3 档（50 640 800 1000 …），够细；
 *  · 对焦用**实际距离**（∞ / 5 m / 1 m / 10 cm），换算成屈光度下发 ——
 *    屈光度是线性倒数，直接给数值用户看不懂"0.33 屈光度"是多少。
 */
object CamRulerSpec {

    /** EV 补偿：按步进展开，返回**步数**（界面显示时乘 evStep）。 */
    fun evSteps(range: IntRange): List<Float> {
        if (range.isEmpty()) return listOf(0f)
        return (range.first..range.last).map { it.toFloat() }
    }

    fun evLabel(steps: Float, stepEv: Float): String {
        val v = steps * stepEv
        return when {
            abs(v) < 0.01f -> "±0.0"
            v > 0 -> String.format(java.util.Locale.US, "+%.1f", v)
            else -> String.format(java.util.Locale.US, "%.1f", v)
        }
    }

    /** 标准快门档（纳秒）。只保留落在硬件范围内的。 */
    fun shutterValues(range: LongRange): List<Float> {
        // 分母形式：1/8000 … 1/4，然后整秒 1" 2" 4" 8" 15" 30"
        val fractions = listOf(8000, 6400, 5000, 4000, 3200, 2500, 2000, 1600, 1250, 1000,
            800, 640, 500, 400, 320, 250, 200, 160, 125, 100, 80, 60, 50, 40, 30, 25, 20, 15, 13, 10, 8, 6, 5, 4)
        val seconds = listOf(1, 2, 3, 4, 5, 6, 8, 10, 15, 20, 25, 30)
        val all = ArrayList<Long>()
        for (f in fractions) all += (1_000_000_000L / f)
        for (s in seconds) all += s * 1_000_000_000L
        val lo = if (range.first > 0) range.first else 1_000L
        val hi = if (range.last > 0) range.last else 1_000_000_000L
        return all.filter { it in lo..hi }.map { it.toFloat() }.distinct().sorted()
    }

    fun shutterLabel(ns: Float): String {
        val v = ns.toLong()
        return when {
            v <= 0L -> "自动"
            v >= 1_000_000_000L -> {
                val s = v / 1_000_000_000.0
                if (abs(s - s.roundToInt()) < 0.05) "${s.roundToInt()}\"" else String.format(java.util.Locale.US, "%.1f\"", s)
            }
            else -> {
                val den = (1_000_000_000.0 / v).roundToInt()
                "1/$den"
            }
        }
    }

    /** 标准 ISO 档（1/3 步）。只保留落在硬件范围内的。 */
    fun isoValues(range: IntRange): List<Float> {
        val table = listOf(50, 64, 80, 100, 125, 160, 200, 250, 320, 400, 500, 640, 800, 1000, 1250,
            1600, 2000, 2500, 3200, 4000, 5000, 6400, 8000, 10000, 12800, 16000, 20000, 25600, 32000, 51200)
        val lo = if (range.first > 0) range.first else 25
        val hi = if (range.last > 0) range.last else 51200
        return table.filter { it in lo..hi }.map { it.toFloat() }.ifEmpty {
            // 有些机型给的范围极窄（如 100..800），退化成线性四档
            listOf(lo, (lo + hi) / 2, hi).map { it.toFloat() }.distinct()
        }
    }

    fun isoLabel(v: Float): String = v.roundToInt().toString()

    /**
     * 对焦档：以**实际距离**给，内部换算屈光度。
     * 0 表示无穷远（风景），1.0 屈光度 = 1 m，10 屈光度 = 10 cm。
     */
    fun focusValues(minDiopter: Float): List<Float> {
        if (minDiopter <= 0f) return emptyList()
        // 距离（米）从远到近；无穷远用 0 屈光度表示
        val meters = listOf(
            Float.POSITIVE_INFINITY, 20f, 10f, 7f, 5f, 4f, 3f, 2.5f, 2f, 1.7f, 1.5f,
            1.2f, 1f, 0.9f, 0.8f, 0.7f, 0.6f, 0.5f, 0.45f, 0.4f, 0.35f, 0.3f,
            0.25f, 0.2f, 0.17f, 0.15f, 0.12f, 0.1f, 0.08f, 0.07f, 0.06f, 0.05f,
        )
        val out = ArrayList<Float>()
        for (m in meters) {
            val d = if (m.isInfinite()) 0f else 1f / m
            if (d <= minDiopter + 1e-4f) out += d
        }
        return out.distinct().sorted()
    }

    fun focusLabel(diopter: Float): String {
        if (diopter <= 1e-4f) return "∞"
        val m = 1f / diopter
        return if (m >= 10f) String.format(java.util.Locale.US, "%.0f m", m)
        else if (m >= 1f) String.format(java.util.Locale.US, "%.1f m", m)
        else String.format(java.util.Locale.US, "%.0f cm", m * 100f)
    }

    /** 白平衡预设：(AWB_MODE 常量, 显示名)。 */
    val awbPresets: List<Pair<Int, String>> = listOf(
        android.hardware.camera2.CaptureRequest.CONTROL_AWB_MODE_AUTO to "自动",
        android.hardware.camera2.CaptureRequest.CONTROL_AWB_MODE_DAYLIGHT to "日光",
        android.hardware.camera2.CaptureRequest.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT to "阴天",
        android.hardware.camera2.CaptureRequest.CONTROL_AWB_MODE_SHADE to "阴影",
        android.hardware.camera2.CaptureRequest.CONTROL_AWB_MODE_INCANDESCENT to "白炽灯",
        android.hardware.camera2.CaptureRequest.CONTROL_AWB_MODE_FLUORESCENT to "荧光灯",
    )
}
