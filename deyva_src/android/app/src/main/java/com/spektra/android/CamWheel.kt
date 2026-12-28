package com.spektra.android

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * 真的能滚的滚花轮。
 *
 * 之前那根"紫色条 / 橙色条"是画出来的假滑块：位置一到头就顶住，中间那条白线不会动，
 * 摸上去没有滚动感。这里换成一根**圆柱**：
 *
 *  · 齿是绕着圆柱排的，转过中心时最宽最亮，越靠近上下两端越窄、越暗、越挤
 *    （`sin/cos` 投影 + 沿轴的压缩 —— 这是"圆"唯一的视觉证据）；
 *  · 每过一格，齿真的从中间滚过去一格，同时震一下、响一下（[Feel.detent]）；
 *  · 松手带惯性，然后吸附到最近一格，像弹簧回位；
 *  · 手指点上半边 / 左半边 = 向那一侧滚一格，不用非要拖。
 *
 * @param labels 每一档的刻字（ISO 是数字，变焦是倍率）。空串表示这一档不刻字。
 * @param index  当前档（外部真值）。外部改了它会平滑滚过去，不会瞬移。
 */
@Composable
fun RollWheel(
    labels: List<String>,
    index: Int,
    onIndex: (Int) -> Unit,
    modifier: Modifier = Modifier,
    vertical: Boolean = true,
    base: Color = CamSkin.purple,
    deep: Color = CamSkin.purpleDeep,
    hi: Color = CamSkin.purpleHi,
    ink: Color = Color(0xFF1B0C22),
    stepSize: Dp = 30.dp,
    /** 刻字相对轮径的比例。短轮（专业模式那四根）要把字缩一点，不然长串会顶到边。 */
    labelScale: Float = 0.34f,
    enabled: Boolean = true,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val stepPx = with(density) { stepSize.toPx() }
    val pitch = with(density) { 7.dp.toPx() }
    val n = labels.size.coerceAtLeast(1)
    val lo = 0f
    val hiIndex = (n - 1).toFloat()

    var pos by remember(n) { mutableFloatStateOf(index.coerceIn(0, n - 1).toFloat()) }
    var lastStep by remember(n) { mutableIntStateOf(index.coerceIn(0, n - 1)) }
    var dragging by remember { mutableStateOf(false) }

    // 拖的时候不跟着外部值跳：否则手指还没松，状态就被自己写回来的 index 拽住
    LaunchedEffect(index, n) {
        val target = index.coerceIn(0, n - 1)
        lastStep = target
        if (dragging) return@LaunchedEffect
        if (abs(pos - target) > 0.02f) {
            animate(pos, target.toFloat(), animationSpec = spring(dampingRatio = 0.8f, stiffness = 520f)) { v, _ ->
                pos = v
            }
        }
    }

    fun emit() {
        val v = pos.roundToInt().coerceIn(0, n - 1)
        if (v != lastStep) {
            lastStep = v
            Feel.detent(ctx)
            onIndex(v)
        }
    }

    /** 松手：惯性余量 + 吸附到最近一格，停稳后补一次 emit（动画过程中值也在动）。 */
    fun settle() {
        val t = pos.roundToInt().coerceIn(0, n - 1).toFloat()
        val from = pos
        if (abs(t - from) < 0.01f) {
            pos = t
            emit()
            return
        }
        scope.launch {
            animate(from, t, animationSpec = spring(dampingRatio = 0.48f, stiffness = 420f)) { v, _ ->
                pos = v
                emit()
            }
        }
    }

    Canvas(
        modifier
            .pointerInput(enabled, vertical, stepPx, n) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    down.consume()
                    val alongMax = if (vertical) size.height.toFloat() else size.width.toFloat()
                    val crossMid = if (vertical) size.width / 2f else size.height / 2f
                    val startCross = if (vertical) down.position.x else down.position.y
                    var lastAlong = if (vertical) down.position.y else down.position.x
                    var lastT = System.nanoTime()
                    var v = 0f
                    var moved = 0f
                    dragging = true
                    while (true) {
                        val ev = awaitPointerEvent()
                        val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                        if (!ch.pressed) break
                        val cur = if (vertical) ch.position.y else ch.position.x
                        val d = cur - lastAlong
                        val now = System.nanoTime()
                        val dt = ((now - lastT) / 1_000_000_000f).coerceIn(0.004f, 0.08f)
                        lastAlong = cur
                        lastT = now
                        v = v * 0.72f + (d / dt) * 0.28f
                        moved += abs(d)
                        // 手指上移 = 后面的刻度滚进视野 = 档位变大
                        pos = (pos - d / stepPx).coerceIn(lo - 0.55f, hiIndex + 0.55f)
                        emit()
                        ch.consume()
                    }
                    dragging = false
                    if (moved < 9f) {
                        // 轻点：按点在轮子的哪一半决定滚向
                        val dir = if (startCross < crossMid) 1 else -1
                        pos = (pos.roundToInt().coerceIn(0, n - 1) + dir).coerceIn(0, n - 1).toFloat()
                        emit()
                        Feel.tap(ctx)
                    } else if (abs(v) > 55f) {
                        // 甩一下：惯性多滚几格
                        pos = (pos - v / stepPx * 0.055f).coerceIn(lo - 0.5f, hiIndex + 0.5f)
                        emit()
                    }
                    settle()
                }
            }
    ) {
        val w = size.width
        val h = size.height
        val cross = if (vertical) w else h
        val along = if (vertical) h else w
        val R = along / 2f
        val corner = cross * 0.30f

        val body = Path().apply {
            addRoundRect(
                RoundRect(0f, 0f, w, h, CornerRadius(corner, corner))
            )
        }

        clipPath(body) {
            // 1) 柱面底色：两侧（沿轴的两端）沉下去，中段亮起来
            drawRect(
                brush = if (vertical) {
                    Brush.verticalGradient(
                        0f to deep, 0.22f to base, 0.5f to base, 0.78f to base, 1f to deep
                    )
                } else {
                    Brush.horizontalGradient(
                        0f to deep, 0.22f to base, 0.5f to base, 0.78f to base, 1f to deep
                    )
                }
            )

            // 2) 滚花：齿是真的绕在柱面上的
            //
            // 覆盖**整个可见柱面**（不再按 ±1.46 rad 截断）：那个截断会把轮子两端
            // 直接留白，看起来就是"刻度只做了一半"。边缘的齿由 cos 投影自然压扁、
            // 压暗，圆角外的部分由 clip 裁掉，不需要再手写一个可见范围。
            val offset = pos * stepPx
            // 沿轴的范围必须覆盖整根柱子：`u` 是柱面上的弧长坐标，柱面从 -R 到 +R。
            // 以前从 -3*pitch 起、只画到 along/pitch 格 —— 于是只有中间约一半有齿，
            // 两端是光的（用户说的"刻度只做一半"就是从这来的，字同样只在中段）。
            val halfSpan = R + pitch * 2f
            var u = -halfSpan - (offset % pitch)
            while (u <= halfSpan) {
                val ang = u / R
                val c = cos(ang)
                val s = sin(ang)
                if (c <= 0.02f) { u += pitch; continue }
                val at = along / 2f + R * s
                val th = pitch * c
                val groove = (th * 0.42f).coerceAtLeast(0.9f)
                val crest = (th * 0.26f).coerceAtLeast(0.6f)
                // 靠边缘的齿被压扁、压暗 —— 这是圆柱最难伪造的那点
                val inset = (1f - c) * cross * 0.12f
                if (vertical) {
                    drawLine(
                        color = deep.copy(alpha = 0.55f + 0.30f * c),
                        start = Offset(inset * 0.5f, at),
                        end = Offset(w - inset * 0.5f, at),
                        strokeWidth = groove,
                    )
                    drawLine(
                        color = hi.copy(alpha = 0.05f + 0.30f * c),
                        start = Offset(inset * 0.5f, at - th * 0.34f),
                        end = Offset(w - inset * 0.5f, at - th * 0.34f),
                        strokeWidth = crest,
                    )
                } else {
                    drawLine(
                        color = deep.copy(alpha = 0.55f + 0.30f * c),
                        start = Offset(at, inset * 0.5f),
                        end = Offset(at, h - inset * 0.5f),
                        strokeWidth = groove,
                    )
                    drawLine(
                        color = hi.copy(alpha = 0.05f + 0.30f * c),
                        start = Offset(at - th * 0.34f, inset * 0.5f),
                        end = Offset(at - th * 0.34f, h - inset * 0.5f),
                        strokeWidth = crest,
                    )
                }
                u += pitch
            }

            // 3) 圆柱的横向受光：左亮右暗（沿轴的横截面）
            if (vertical) {
                drawRect(
                    Brush.horizontalGradient(
                        0f to Color(0xFFFFE6BF).copy(alpha = 0.10f),
                        0.28f to Color(0xFFFFE6BF).copy(alpha = 0.05f),
                        0.62f to Color(0xFF0A0502).copy(alpha = 0.10f),
                        1f to Color(0xFF0A0502).copy(alpha = 0.28f),
                    )
                )
            } else {
                drawRect(
                    Brush.verticalGradient(
                        0f to Color(0xFFFFE6BF).copy(alpha = 0.10f),
                        0.28f to Color(0xFFFFE6BF).copy(alpha = 0.05f),
                        0.62f to Color(0xFF0A0502).copy(alpha = 0.10f),
                        1f to Color(0xFF0A0502).copy(alpha = 0.28f),
                    )
                )
            }

            // 4) 中段那道光带：塑料/橡胶在高光下的那种窄反光
            val glowStops = arrayOf(
                0.30f to Color.Transparent,
                0.42f to Color(0xFFFFE6BF).copy(alpha = 0.13f),
                0.50f to Color(0xFFFFE6BF).copy(alpha = 0.05f),
                0.60f to Color.Transparent,
            )
            drawRect(
                brush = if (vertical)
                    Brush.verticalGradient(*glowStops)
                else Brush.horizontalGradient(*glowStops)
            )

            // 5) 沿轴两端的压暗（柱面转过去就看不见了）
            drawRect(
                brush = if (vertical)
                    Brush.verticalGradient(
                        0f to Color(0xFF0A0502).copy(alpha = 0.55f),
                        0.10f to Color(0xFF0A0502).copy(alpha = 0.10f),
                        0.90f to Color(0xFF0A0502).copy(alpha = 0.10f),
                        1f to Color(0xFF0A0502).copy(alpha = 0.55f),
                    )
                else Brush.horizontalGradient(
                    0f to Color(0xFF0A0502).copy(alpha = 0.55f),
                    0.10f to Color(0xFF0A0502).copy(alpha = 0.10f),
                    0.90f to Color(0xFF0A0502).copy(alpha = 0.10f),
                    1f to Color(0xFF0A0502).copy(alpha = 0.55f),
                )
            )
        }

        // 6) 刻度线 + 刻字
        //
        // 这里**只画真实存在的档位**（0..n-1）。曾经为了"两端不空白"，把范围外的
        // 位置也画出来 —— 短刻线照画、字重复最近的端点值并压淡。结果是一个橡胶
        // 滚轮转到底之后还在源源不断地冒出同一个 `A`，由深到浅、越来越虚：那是
        // 刻度盘的语义，不是拨盘。真机拧到头就是拧到头，剩下的柱面是光的。
        val paint = labelPaint
        val stepAngle = stepPx / R
        val nc = drawContext.canvas.nativeCanvas
        for (i in 0 until n) {
            val ang = (i - pos) * stepAngle
            if (abs(ang) > 1.25f) continue
            val c = cos(ang)
            if (c <= 0.06f) continue
            val at = along / 2f + R * sin(ang)
            val inset = (1f - c) * cross * 0.12f
            // 贴着轮缘的小刻线：越靠边越暗
            val tickAlpha = 0.10f + 0.52f * c
            val tickLen = cross * 0.15f
            val tickW = (1.0f + 1.4f * c).dp.toPx()
            if (vertical) {
                drawLine(
                    color = CamSkin.amber.copy(alpha = tickAlpha),
                    start = Offset(inset * 0.5f + 2.dp.toPx(), at),
                    end = Offset(inset * 0.5f + 2.dp.toPx() + tickLen, at),
                    strokeWidth = tickW,
                )
            } else {
                drawLine(
                    color = CamSkin.amber.copy(alpha = tickAlpha),
                    start = Offset(at, h - inset * 0.5f - 2.dp.toPx()),
                    end = Offset(at, h - inset * 0.5f - 2.dp.toPx() - tickLen),
                    strokeWidth = tickW,
                )
            }

            if (labels.none { it.isNotEmpty() }) continue
            val txt = labels[i]
            if (txt.isEmpty()) continue
            paint.alpha = (38 + 217 * c * c).toInt().coerceIn(0, 255)
            val squash = 0.28f + 0.72f * c
            val save = nc.save()
            if (vertical) {
                nc.translate(w / 2f, at)
                nc.scale(1f, squash)
                paint.textSize = cross * (labelScale - 0.04f)
                nc.drawText(txt, 0f, paint.textSize * 0.36f, paint)
            } else {
                // 横向轮：字沿切线排，读起来是从下往上的（真机就是这样）
                nc.translate(at, h / 2f)
                nc.rotate(-90f)
                nc.scale(1f, squash)
                paint.textSize = cross * labelScale
                nc.drawText(txt, 0f, paint.textSize * 0.36f, paint)
            }
            nc.restoreToCount(save)
        }

        // 7) 中心准线：取值看这一条
        drawLine(
            color = CamSkin.amber.copy(alpha = 0.75f),
            start = if (vertical) Offset(cross * 0.06f, along / 2f) else Offset(along / 2f, cross * 0.06f),
            end = if (vertical) Offset(cross * 0.16f, along / 2f) else Offset(along / 2f, cross * 0.16f),
            strokeWidth = 1.6.dp.toPx(),
        )
        drawLine(
            color = CamSkin.amber.copy(alpha = 0.75f),
            start = if (vertical) Offset(cross * 0.84f, along / 2f) else Offset(along / 2f, cross * 0.84f),
            end = if (vertical) Offset(cross * 0.94f, along / 2f) else Offset(along / 2f, cross * 0.94f),
            strokeWidth = 1.6.dp.toPx(),
        )
        // [r171.9.93] 准线两侧机加工刻印双线：一道亮、一道暗，读成金属槽口
        for (side in listOf(-1f, 1f)) {
            val dx = if (vertical) 2.4.dp.toPx() * side else 0f
            val dy = if (vertical) 0f else 2.4.dp.toPx() * side
            drawLine(
                color = Mate.bevelLight.copy(alpha = 0.45f),
                start = if (vertical) Offset(cross * 0.06f + dx, along / 2f + dy)
                        else Offset(along / 2f + dx, cross * 0.06f + dy),
                end = if (vertical) Offset(cross * 0.16f + dx, along / 2f + dy)
                      else Offset(along / 2f + dx, cross * 0.16f + dy),
                strokeWidth = 0.6.dp.toPx(),
            )
            drawLine(
                color = Mate.bevelDark.copy(alpha = 0.45f),
                start = if (vertical) Offset(cross * 0.84f + dx, along / 2f + dy)
                        else Offset(along / 2f + dx, cross * 0.84f + dy),
                end = if (vertical) Offset(cross * 0.94f + dx, along / 2f + dy)
                      else Offset(along / 2f + dx, cross * 0.94f + dy),
                strokeWidth = 0.6.dp.toPx(),
            )
        }
    }
}

/** 轮子上的漆字：一个 Paint 复用，别每帧 new。 */
private val labelPaint = android.graphics.Paint().apply {
    isAntiAlias = true
    typeface = android.graphics.Typeface.create("sans-serif-condensed", android.graphics.Typeface.BOLD)
    textAlign = android.graphics.Paint.Align.CENTER
    color = android.graphics.Color.rgb(28, 12, 34)
}

/** 滚轮旁边那块小窗：显示当前值。壳上挖出来的窗，不是浮在屏幕上的贴纸。 */
@Composable
fun WheelWindow(
    value: String,
    caption: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(CamSkin.bodyInk)
            .recess(corner = 6.dp)
            .padding(horizontal = 8.dp, vertical = 3.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            caption,
            color = CamSkin.inkFaint,
            fontSize = 5.5.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.8.sp,
            maxLines = 1,
        )
        Text(
            value,
            color = CamSkin.amber,
            fontSize = 10.sp,
            fontWeight = FontWeight.Black,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
        )
    }
}
