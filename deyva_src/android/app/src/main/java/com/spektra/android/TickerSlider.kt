package com.spektra.android

import android.content.Context
import android.graphics.BitmapFactory
import android.os.Build
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.roundToInt

/**
 * 读数杆（r114；r148.2 刻度尺；r171.9.57 入卡精修）。
 *
 * 四样东西，每样对应一句人话：
 *   ① 4dp 圆角胶囊轨道（`Dv.separator`）     —— 值的范围，卡里凹下去的一道槽
 *   ② 轨道下方大档短刻线；中立位略长           —— 默认值在哪、每一步多大
 *   ③ 从默认位到游标的琥珀段                   —— 我加了多少 / 减了多少
 *   ④ 琥珀圆珠游标 + 中心刻点；拖动放大带晕     —— 值现在在哪（精密仪器的指针）
 *
 * ③ 从**默认值**画起而不是从最左端画起：大部分参数是双极的（−100…+100），
 * 从中立位往外长才读得出"我加了多少"；从最左端画，负值会被读成"还剩这么多没用"。
 *
 * 手感（拖动 / 点按定位 / 跨档触觉 / 端点实震）全部保留 —— 换的是画法，不是手感。
 */
/** 预加载滑条素材为 ImageBitmap；仅在组合期 decode，Canvas.draw 内不解码。 */
@Composable
private fun rememberSliderBitmap(resId: Int): ImageBitmap {
    val ctx = LocalContext.current
    return remember(resId) {
        BitmapFactory.decodeResource(ctx.resources, resId).asImageBitmap()
    }
}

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
    /** 刻度条两端的语义标签（例如 "冷" to "暖"）：暖灰小字直接落在刻线下方，不抢主读数。 */
    endLabels: Pair<String, String>? = null,
    /** 中立位上方的微标（例如 6504 K 白平衡中性点的 "D65"）。 */
    neutralMark: String? = null,
    modifier: Modifier = Modifier,
) {
    val ctx = LocalContext.current
    val d = LocalDensity.current
    val textMeasurer = rememberTextMeasurer()
    val hasLegend = endLabels != null || neutralMark != null
    // 端点字与 D65 微标各自需要的纵向余量；同时出现时多留 5dp，避免微标贴到中立基准线
    val extraH = when {
        endLabels != null && neutralMark != null -> 27.dp
        endLabels != null -> 18.dp
        neutralMark != null -> 26.dp
        else -> 8.dp
    }
    // [v2.9 §2.1] 28dp 滚花钢钮，两端各留 14dp 让钮不出界
    val edgePad = with(d) { 14.dp.toPx() }

    val start = valueRange.start
    val span = (valueRange.endInclusive - start).coerceAtLeast(1e-6f)

    // 手势块只按 valueRange/snapStep 重启，闭包里那份回调是第一次组合时的 ——
    // 必须通过 rememberUpdatedState 读最新值，否则会写回一份过期的参数快照。
    val emit = rememberUpdatedState(onValueChange)
    val finish = rememberUpdatedState(onValueChangeFinished)

    var dragging by remember { mutableStateOf(false) }
    var resetting by remember { mutableStateOf(false) }
    // [增量素材 §1.3] 拖动微动效只作用于材质/亮度：位置仍 1:1 跟手，
    // press/glow 与速度都是可中断的弹簧/低通，绝不触碰吸附步进与数值逻辑。
    val velocity = remember { mutableFloatStateOf(0f) }
    var rubberTarget by remember { mutableFloatStateOf(0f) }
    var rubberReleased by remember { mutableStateOf(false) }
    val rubberPx by animateFloatAsState(
        if (rubberReleased) 0f else rubberTarget,
        if (rubberReleased) spring(500f, 0.70f) else snap(),
        label = "sliderRubber",
    )
    val night = DvTheme.night.value

    // 按下 600f/0.62（90ms 级）、松手 420f/0.68（180ms 级），均可中断
    val press by animateFloatAsState(
        if (dragging) 1f else 0f,
        if (dragging) spring(stiffness = 600f, dampingRatio = 0.62f)
        else spring(stiffness = 420f, dampingRatio = 0.68f),
        label = "sliderPress",
    )
    // 按住 140ms 起、松手 450ms 退；reduceMotion 下 ≤120ms 过渡
    val glow by animateFloatAsState(
        if (dragging) 1f else 0f,
        if (reduceMotion) Motion.fade(120, reduceMotion)
        else tween(if (dragging) 140 else 450),
        label = "sliderGlow",
    )
    val n = (velocity.floatValue / 1800f).coerceIn(-1f, 1f)

    // 四张素材每主题预加载为 ImageBitmap；Canvas.draw 内不 decode
    val railBmp = rememberSliderBitmap(if (night) R.drawable.skin_slider_rail_night else R.drawable.skin_slider_rail_day)
    val fillBmp = rememberSliderBitmap(if (night) R.drawable.skin_slider_rail_fill_night else R.drawable.skin_slider_rail_fill_day)
    val haloBmp = rememberSliderBitmap(if (night) R.drawable.skin_slider_halo_night else R.drawable.skin_slider_halo_day)
    val thumbBmp = rememberSliderBitmap(if (night) R.drawable.skin_slider_thumb_night else R.drawable.skin_slider_thumb_day)

    LaunchedEffect(value) {
        if (resetting && abs(value - default) <= snapStep * 0.5f) resetting = false
    }

    val smoothValue by animateFloatAsState(
        value.coerceIn(start, valueRange.endInclusive),
        if (resetting) Motion.drift(reduceMotion) else Motion.detent(reduceMotion),
        label = "knobX",
    )
    val thumbScaleX = if (reduceMotion) 1f else 1f + press * (0.06f - 0.0583f * abs(n))
    val thumbScaleY = if (reduceMotion) 1f else 1f + press * (0.06f + 0.0424f * abs(n))
    val thumbRot = if (reduceMotion) 0f else 2.8f * n * press
    val rubberDp = with(d) { rubberPx.toDp() }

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
        BoxWithConstraints(Modifier.weight(1f)) {
        val canvasH = (if (compact) 42.dp else 48.dp) + extraH
        val cyDp = canvasH * (if (hasLegend) 0.34f else 0.42f)
        val usableWDp = (maxWidth - 28.dp).coerceAtLeast(1.dp)
        val cxDp = 14.dp + usableWDp * ((smoothValue - start) / span)
        Canvas(
            Modifier
                .fillMaxWidth()
                .height(canvasH)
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
                            resetting = false
                            velocity.floatValue = 0f
                            rubberReleased = false
                            rubberTarget = 0f
                            val i = idxOf(start + span * fracOf(pos.x))
                            lastIdx = i; lastBucket = i / stride
                            lastX = pos.x; lastT = SystemClock.uptimeMillis()
                        },
                        onDragEnd = {
                            dragging = false
                            velocity.floatValue = 0f
                            rubberReleased = true
                            finish.value()
                        },
                        onDragCancel = {
                            dragging = false
                            velocity.floatValue = 0f
                            rubberReleased = true
                            finish.value()
                        },
                    ) { change, _ ->
                        change.consume()
                        val x = change.position.x
                        val t = change.uptimeMillis
                        val speed = if (lastT > 0 && t > lastT) abs(x - lastX) / (t - lastT) else 0f
                        // 低通水平速度（dp/s）只驱动拨杆形变，不参与数值计算
                        val rawV = if (lastT > 0 && t > lastT)
                            (x - lastX) / (t - lastT) * 1000f / d.density else 0f
                        velocity.floatValue += (rawV - velocity.floatValue) * 0.25f
                        lastX = x; lastT = t
                        val idx = idxOf(start + span * fracOf(x))
                        // 端点橡胶：0.25 阻尼、最多 3dp，仅拨杆视觉外伸；充能/刻度/读数锁端点
                        val over = when {
                            idx <= 0 && x < edgePad -> (x - edgePad) * 0.25f
                            idx >= nTicks && x > trackW - edgePad -> (x - (trackW - edgePad)) * 0.25f
                            else -> 0f
                        }
                        rubberTarget = over.coerceIn(-with(d) { 3.dp.toPx() }, with(d) { 3.dp.toPx() })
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
            // 导轨 1080×60 @3x → 360×20dp，高 20dp；垂直中心对齐原轨道 y
            val railH = 20.dp.toPx()
            val capW = (64f / 3f).dp.toPx()      // 左/右帽 64px = 21.3dp，不拉伸
            val midSrcW = 952                    // 中段 952px = 317.3dp，水平拉伸
            val srcH = 60
            val cy = size.height * (if (hasLegend) 0.34f else 0.42f)
            val usableW = (w - 2 * edgePad).coerceAtLeast(1f)
            val xOf = { v: Float -> edgePad + (v - start) / span * usableW }
            val cx = xOf(smoothValue)
            val railTop = cy - railH / 2f
            val midW = (usableW - 2 * capW).coerceAtLeast(1f)
            val anchorX = if (neutralMark != null ||
                (start < 0f && valueRange.endInclusive > 0f && abs(default) <= snapStep)
            ) xOf(default.coerceIn(start, valueRange.endInclusive)) else edgePad

            // ① 导轨底件：三切片（左帽 → 中段拉伸 → 右帽）
            val railTopI = railTop.roundToInt()
            val capWI = capW.roundToInt()
            val midWI = midW.roundToInt()
            val railHI = railH.roundToInt()
            drawImage(
                image = railBmp,
                srcOffset = IntOffset(0, 0), srcSize = IntSize(64, srcH),
                dstOffset = IntOffset(edgePad.roundToInt(), railTopI),
                dstSize = IntSize(capWI, railHI),
                filterQuality = FilterQuality.High,
            )
            drawImage(
                image = railBmp,
                srcOffset = IntOffset(64, 0), srcSize = IntSize(midSrcW, srcH),
                dstOffset = IntOffset((edgePad + capW).roundToInt(), railTopI),
                dstSize = IntSize(midWI, railHI),
                filterQuality = FilterQuality.High,
            )
            drawImage(
                image = railBmp,
                srcOffset = IntOffset(64 + midSrcW, 0), srcSize = IntSize(64, srcH),
                dstOffset = IntOffset((edgePad + usableW - capW).roundToInt(), railTopI),
                dstSize = IntSize(capWI, railHI),
                filterQuality = FilterQuality.High,
            )

            // ② 余烬充能层：512×60 左淡右亮，亮头接拨杆；thumb 在 anchor 左侧时水平翻转
            val fillSpan = abs(cx - anchorX)
            if (fillSpan >= 2.dp.toPx()) {
                val left = minOf(cx, anchorX)
                val flip = cx < anchorX
                val alpha = 0.40f + 0.56f * glow
                val fillWI = fillSpan.roundToInt().coerceAtLeast(1)
                drawContext.canvas.save()
                drawContext.canvas.translate(left + fillSpan / 2f, cy)
                drawContext.canvas.scale(if (flip) -1f else 1f, 1f)
                drawImage(
                    image = fillBmp,
                    srcOffset = IntOffset.Zero, srcSize = IntSize(fillBmp.width, fillBmp.height),
                    dstOffset = IntOffset(-fillWI / 2, -railHI / 2),
                    dstSize = IntSize(fillWI, railHI),
                    alpha = alpha, filterQuality = FilterQuality.High,
                )
                drawContext.canvas.restore()
            }

            // ③ 刻度：数量/位置/步进完全沿用原逻辑，仅改点亮色、6dp 软过渡与最近一根脉冲
            val majors = (span / majorStep).roundToInt()
            val tickTop = cy + railH / 2f + (if (hasLegend) 8.dp else 9.dp).toPx()
            val ticks = mutableListOf<Pair<Float, Float>>()
            if (majors in 1..48) {
                val stepPx = usableW / majors
                if (stepPx >= 10.dp.toPx()) {
                    for (i in 0..(majors * 2)) {
                        val v = start + i * majorStep * 0.5f
                        if (v > valueRange.endInclusive + 1e-4f) break
                        val isMajor = i % 2 == 0
                        val isNeutral = abs(v - default) < (majorStep * 0.01f + 1e-4f)
                        ticks += xOf(v) to (if (isMajor || isNeutral) 10.dp else 6.dp).toPx()
                    }
                } else {
                    for (i in 0..majors) {
                        val v = start + i * majorStep
                        if (v > valueRange.endInclusive + 1e-4f) break
                        ticks += xOf(v) to 10.dp.toPx()
                    }
                }
            }
            val nearestX = ticks.minByOrNull { abs(it.first - cx) }?.first
            val soft = 6.dp.toPx()
            val lo = minOf(anchorX, cx)
            val hi = maxOf(anchorX, cx)
            val idleTick = if (night) Color(0xFF74747C) else Color(0xFF988D83)
            val litTick = if (night) Color(0xFFFF965A) else Color(0xFFC65624)
            val hiTick = Color(0xFFFFECD6)
            val tickW = 1.dp.toPx()
            for ((x, baseH) in ticks) {
                val lit = (minOf(1f, (x - lo) / soft).coerceIn(0f, 1f) *
                    minOf(1f, (hi - x) / soft).coerceIn(0f, 1f))
                val dn = (x - cx) / 12.dp.toPx()
                val pulse = if (!reduceMotion && nearestX == x) exp(-(dn * dn)) else 0f
                val hh = baseH * (1f + 0.35f * pulse)
                val alpha = (0.55f + (0.07f + 0.33f * glow) * lit + 0.05f * pulse).coerceIn(0f, 1f)
                val col = androidx.compose.ui.graphics.lerp(idleTick, litTick, lit)
                drawLine(col.copy(alpha = alpha), Offset(x, tickTop), Offset(x, tickTop + hh),
                    strokeWidth = tickW)
                if (lit > 0.3f) {
                    drawLine(hiTick.copy(alpha = 0.55f * lit),
                        Offset(x, tickTop), Offset(x, tickTop + minOf(2.dp.toPx(), hh)),
                        strokeWidth = tickW)
                }
            }

            val neutralX = xOf(default.coerceIn(start, valueRange.endInclusive))
            val legendStyle = TextStyle(fontSize = 10.5.sp, color = Dv.label3)
            if (endLabels != null) {
                val ly = tickTop + 13.dp.toPx()
                val lt = textMeasurer.measure(AnnotatedString(endLabels.first), legendStyle)
                val rt = textMeasurer.measure(AnnotatedString(endLabels.second), legendStyle)
                drawText(lt, topLeft = Offset(edgePad - 2.dp.toPx(), ly))
                drawText(rt, topLeft = Offset(w - edgePad + 2.dp.toPx() - rt.size.width, ly))
            }
            if (neutralMark != null) {
                // [第 9 轮 P1-2] 中立位微标（D65）从轨道上方移到轨道下方刻度行，
                // 与端点标签同基线，不再被 28dp 滚花钢钮压住一半。
                val mt = textMeasurer.measure(AnnotatedString(neutralMark), legendStyle)
                val my = tickTop + (if (endLabels != null) 13.dp else 14.dp).toPx()
                drawText(
                    mt,
                    topLeft = Offset(neutralX - mt.size.width / 2f, my),
                )
            }

            // ④ 按住光晕：256×256 显示 56dp，居中于拨杆，画在拨杆之下
            val haloAlpha = if (reduceMotion) 0f else 0.55f * glow
            if (haloAlpha > 0.01f) {
                val hs = 56.dp.toPx().roundToInt()
                drawImage(
                    image = haloBmp,
                    srcOffset = IntOffset.Zero, srcSize = IntSize(haloBmp.width, haloBmp.height),
                    dstOffset = IntOffset(cx.roundToInt() - hs / 2, cy.roundToInt() - hs / 2),
                    dstSize = IntSize(hs, hs),
                    alpha = haloAlpha, filterQuality = FilterQuality.High,
                )
            }
        }
        // ⑤ 拨杆：v3 立式滚轮原图，28dp 方框居中，中心在轨道中心线上；
        // 仅按住时做可中断的压缩/倾斜形变，边界橡胶只给视觉位移
        Image(
            bitmap = thumbBmp,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier
                .size(28.dp)
                .offset(x = cxDp - 14.dp + rubberDp, y = cyDp - 14.dp)
                .graphicsLayer {
                    scaleX = thumbScaleX; scaleY = thumbScaleY
                    rotationZ = thumbRot
                },
        )
        }
        if (showReset) {
            ResetDot(
                enabled = dirty,
                reduceMotion = reduceMotion,
                onClick = {
                    resetting = true
                    onValueChange(default)
                    onValueChangeFinished()
                },
            )
        }
    }
}

/**
 * 「回位」按钮。[v2.9 §2.1] 用 ic_sub_reset 24dp 源图显示 18dp，命中区 48dp；
 * 偏离默认满 α、默认 0.75α，无橙色外圈。
 */
@Composable
fun ResetDot(enabled: Boolean, reduceMotion: Boolean, onClick: () -> Unit) {
    val scope = rememberCoroutineScope()
    val spin = remember { Animatable(0f) }
    val inkAlpha by animateFloatAsState(
        if (enabled) 1f else 0.75f, Motion.fade(reduce = reduceMotion), label = "resetInk")
    val res = if (DvTheme.night.value) R.drawable.ic_sub_reset_night else R.drawable.ic_sub_reset_day
    Box(
        Modifier
            .size(48.dp)
            .semantics { contentDescription = "回到默认值" }
            .then(
                if (enabled) Modifier.iosTap(pressScale = 0.9f, pressDim = 0.7f, haptic = true) {
                    scope.launch {
                        spin.snapTo(0f)
                        spin.animateTo(360f, Motion.travel(Motion.FLOW, reduceMotion))
                    }
                    onClick()
                }
                else Modifier
            ),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painterResource(res), contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier.size(18.dp).graphicsLayer {
                alpha = inkAlpha; rotationZ = spin.value
            },
        )
    }
}
