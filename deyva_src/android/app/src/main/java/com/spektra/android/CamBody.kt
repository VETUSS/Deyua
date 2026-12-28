package com.spektra.android

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.animation.core.animate
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.ImageShader
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/**
 * 机身零件库（r78 重做）。
 *
 * 这一版不是"胶片相机拟物"，而是照着参考图那台**塑料小机器**做的：
 *
 *  · 壳：深炭黑、厚圆角、边缘一圈受光的倒角。整块屏幕就是这台机器的正面。
 *  · 左：橙色闪电拨杆（带旋钮）、紫色滚花竖向滑块（曝光）、三颗圆键。
 *  · 中：挖进壳里的取景玻璃 —— 不是贴在上面的一块方框，四周有内陷的沟。
 *  · 右：橙色滚花横向滑块（变焦）、硬币大小的白色快门（正中一个黑十字）、
 *        「1×」小胶囊、以及右下角那个挂绳孔。
 *
 * 三条贯穿始终的规则：
 *
 *  1. **受光跟着手机走**（[rememberCamTilt]）。倾斜时高光滑动，静止时是死板贴纸。
 *  2. **按下去要有位移**。键面下沉 1–2 px、快门缩 3%，不是只换个颜色。
 *  3. **声音和震动同一下**（[Feel]）。漏一个，手感就散了。
 */
object CamSkin {
    // ---- 壳体（r171.9.95 暖炭片基，去紫灰冷调） ----
    val bodyHi = Color(0xFF3E352C)
    val body = Color(0xFF29221C)
    val bodyDeep = Color(0xFF19130F)
    val bodyInk = Color(0xFF0D0805)
    val rim = Color(0xFF7A6855)

    // ---- 强调色（r171.9.95 暗房安全灯琥珀回归，与 Dv.accent 同一语言） ----
    val orange = Color(0xFFE9A444)
    val orangeHi = Color(0xFFF5C36E)
    val orangeDeep = Color(0xFFA65E18)
    val purple = Color(0xFF96602F)
    val purpleHi = Color(0xFFC2874B)
    val purpleDeep = Color(0xFF4E2D12)

    // ---- 快门 / 键 ----
    val paper = Color(0xFFF8EBD5)
    val paperShade = Color(0xFFD9C3A3)
    val keyFace = Color(0xFF362C24)
    val keyHi = Color(0xFF4E4034)
    val keyDeep = Color(0xFF15100B)

    // ---- 字 ----
    val ink = Color(0xFFF7EDE0)
    val inkDim = Color(0x99F7EDE0)
    val inkFaint = Color(0x4DF7EDE0)
    val amber = Color(0xFFF6BC49)

    // ---- 深色面板沿用的旧语义（设置页、回看页）----
    val shellTop = Color(0xFFF7F0E1)
    val shell = Color(0xFFE8DDC6)
    val shellDeep = Color(0xFFD2C3A5)
    val shellShade = Color(0xFFBCAC8C)
    val shellEdge = Color(0xFF96866C)
    val seam = Color(0xFF6A5F4C)
    val deep = Color(0xFF3A3226)
    val deepDim = Color(0xFF7B6D56)
    val deepFaint = Color(0xFF9B8C72)
    val carbon = Color(0xFF2B2620)
    val carbonDeep = Color(0xFF16130F)
    val windowPit = Color(0xFF0B0908)
    val windowFrame = Color(0xFF221E19)
    val metalHi = Color(0xFFE3DCCD)
    val metalMid = Color(0xFFACA18B)
    val metalLow = Color(0xFF6A6151)
    val metalDark = Color(0xFF3D372D)
    // 第 1 轮裁定 1.b：对象初始化时捕获会把色值钉死在夜色，改为 getter 随 blend 走。
    val accent get() = Dv.accent
    val accentDeep = Color(0xFFB9711F)
    val hot = Color(0xFFE85B32)
    val hotDeep = Color(0xFFB93B18)
    val mint = Color(0xFF5FBF8C)
    val body2 = Color(0xFF090807)
    val leather = Color(0xFF1B1613)
    val inkDim2 = Color(0xFF9A9081)
    val inkFaint2 = Color(0xFF6A6255)
    val chrome = Color(0xFFCFC7B6)
    val chromeDim = Color(0xFF8B8477)
    val red = Color(0xFF9E2B20)
    val paperLabel = Color(0xFFD8CEB8)
    val finderPit = Color(0xFF050404)
    val rubber = Color(0xFF211E1A)
}

// ================================================================ 倾斜

/**
 * 机身倾斜量（-1..1）。读重力，`SENSOR_DELAY_UI`，变化极小就不更新 ——
 * 光影不需要 60 fps，但每帧重组整个机身会让滑动掉帧。
 */
@Composable
fun rememberCamTilt(): Offset {
    val ctx = LocalContext.current
    var tilt by remember { mutableStateOf(Offset.Zero) }
    DisposableEffect(Unit) {
        val sm = ctx.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
        val sensor = sm?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val listener = object : SensorEventListener {
            override fun onSensorChanged(e: SensorEvent) {
                val nx = (-e.values[0] / 9.81f).coerceIn(-1f, 1f)
                val ny = (e.values[1] / 9.81f).coerceIn(-1f, 1f)
                val cur = tilt
                if (abs(cur.x - nx) > 0.012f || abs(cur.y - ny) > 0.012f) {
                    tilt = Offset(cur.x + (nx - cur.x) * 0.45f, cur.y + (ny - cur.y) * 0.45f)
                }
            }

            override fun onAccuracyChanged(s: Sensor?, accuracy: Int) = Unit
        }
        if (sensor != null) runCatching { sm?.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_UI) }
        onDispose { runCatching { sm?.unregisterListener(listener) } }
    }
    return tilt
}

// ================================================================ 壳体

/**
 * 机身。整块屏幕就是这台机器的正面，所以除了圆角、受光、颗粒，还要有一圈
 * "倒角"—— 没有那圈亮的边，它看起来就是一块矩形色块。
 */
fun Modifier.deviceBody(
    corner: Dp = 40.dp,
    lightX: Float = 0f,
    lightY: Float = 0f,
): Modifier = this
    .clip(RoundedCornerShape(corner))
    .background(
        Brush.verticalGradient(
            0f to CamSkin.bodyHi,
            0.06f to CamSkin.body,
            0.55f to CamSkin.body,
            1f to CamSkin.bodyDeep,
        )
    )
    .drawWithContent {
        drawContent()
        val lx = lightX.coerceIn(-1f, 1f)
        val ly = lightY.coerceIn(-1f, 1f)
        // 倒角：上沿受光、下沿压暗，左右随倾斜偏移
        drawRoundRect(
            brush = Brush.verticalGradient(
                0f to Color.White.copy(alpha = 0.26f + 0.10f * -ly.coerceAtMost(0f)),
                0.012f to Color.White.copy(alpha = 0.05f),
                0.5f to Color.Transparent,
                0.985f to Color.Black.copy(alpha = 0.30f),
                1f to Color.Black.copy(alpha = 0.55f),
            ),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(corner.toPx()),
            style = Stroke(width = 2.4.dp.toPx()),
        )
        // 塑料的宽反光：位置跟着倾斜滑
        drawRect(
            Brush.horizontalGradient(
                (-0.1f + lx * 0.30f) to Color.Transparent,
                (0.42f + lx * 0.5f) to Color.White.copy(alpha = 0.05f),
                (0.95f + lx * 0.4f) to Color.Transparent,
            )
        )
        // 颗粒
        val rnd = Random(29)
        val pts = List(320) { Offset(rnd.nextFloat() * size.width, rnd.nextFloat() * size.height) }
        drawPoints(pts, androidx.compose.ui.graphics.PointMode.Points,
            Color.White.copy(alpha = 0.035f), 1.1f)
        drawPoints(
            List(320) { Offset(rnd.nextFloat() * size.width, rnd.nextFloat() * size.height) },
            androidx.compose.ui.graphics.PointMode.Points,
            Color.Black.copy(alpha = 0.10f), 1.1f
        )
    }

/** 内陷槽：上沿暗、下沿亮。取景窗、键槽都用它。 */
fun Modifier.recess(corner: Dp = 12.dp, tint: Color = CamSkin.bodyInk): Modifier = this
    .clip(RoundedCornerShape(corner))
    .background(tint)
    .drawWithContent {
        drawContent()
        drawRect(
            Brush.verticalGradient(
                0f to Color.Black.copy(alpha = 0.70f),
                0.16f to Color.Black.copy(alpha = 0.18f),
                0.78f to Color.Transparent,
                1f to Color.White.copy(alpha = 0.07f),
            )
        )
    }

/** 玻璃反光：一条斜向窄高光 + 一点顶部漫射。 */
fun Modifier.gloss(corner: Dp = 10.dp): Modifier = this
    .clip(RoundedCornerShape(corner))
    .drawWithContent {
        drawContent()
        drawRect(
            Brush.linearGradient(
                0f to Color.White.copy(alpha = 0.10f),
                0.16f to Color.White.copy(alpha = 0.035f),
                0.34f to Color.Transparent,
                1f to Color.Transparent,
                start = Offset(0f, 0f),
                end = Offset(size.width * 0.85f, size.height * 1.1f),
            )
        )
    }

// ================================================================ 字

@Composable
fun CamLabel(
    text: String,
    size: androidx.compose.ui.unit.TextUnit,
    color: Color = CamSkin.inkDim,
    weight: FontWeight = FontWeight.Medium,
    letterSpacing: androidx.compose.ui.unit.TextUnit = 0.sp,
    modifier: Modifier = Modifier,
    maxLines: Int = 1,
) {
    Text(
        text, color = color, fontSize = size, fontWeight = weight,
        letterSpacing = letterSpacing, maxLines = maxLines, modifier = modifier,
        fontFamily = FontFamily.Monospace,
    )
}

/** 两个颜色按 t 混合（Compose 的 lerp 在 ui.graphics 里，但只吃 Color，省得每次 import）。 */
private fun lerp(a: Color, b: Color, t: Float): Color = Color(
    red = a.red + (b.red - a.red) * t,
    green = a.green + (b.green - a.green) * t,
    blue = a.blue + (b.blue - a.blue) * t,
    alpha = a.alpha + (b.alpha - a.alpha) * t,
)

// ================================================================ 闪光拨杆

/**
 * 左上角那组：橙色药丸（闪电）+ 边上那颗黑色旋钮。
 *
 * 三档就靠旋钮转角和药丸亮度区分 —— 关掉时药丸是暗灰的，自动时半亮，
 * 强制闪时整颗橙得发亮。旋钮跟着转 ±18°，像真的被拧过一格。
 */
@Composable
fun FlashLever(
    mode: Int,
    enabled: Boolean,
    width: Dp,
    height: Dp,
    onCycle: () -> Unit,
) {
    val on = mode != CamFlash.OFF
    val angle by animateFloatAsState(
        when (mode) {
            CamFlash.OFF -> 0f
            CamFlash.AUTO -> -18f
            else -> 18f
        },
        spring(dampingRatio = 0.55f, stiffness = 700f),
        label = "leverAngle",
    )
    val lit by animateFloatAsState(if (on) 1f else 0f, spring(stiffness = 900f), label = "leverLit")
    val knob = height - 2.dp

    Box(
        Modifier
            .width(width)
            .height(height)
            // 没有灯的机型把整组压暗，但**仍然可点** —— 点下去要能说一句"这台没有
            // 闪光灯"，而不是像坏了一样毫无反应。
            .graphicsLayer { alpha = if (enabled) 1f else 0.45f }
    ) {
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            // 药丸本体
            Box(
                Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(height / 2))
                    .background(
                        Brush.verticalGradient(
                            0f to lerp(CamSkin.keyFace, CamSkin.orangeHi, lit * 0.85f),
                            0.45f to lerp(CamSkin.bodyDeep, CamSkin.orange, lit),
                            1f to lerp(CamSkin.bodyInk, CamSkin.orangeDeep, lit * 0.9f),
                        )
                    )
                    .drawWithContent {
                        drawContent()
                        // 上沿高光 + 内阴影
                        drawRoundRect(
                            Brush.verticalGradient(
                                0f to Color.White.copy(alpha = 0.30f),
                                0.35f to Color.Transparent,
                                1f to Color.Black.copy(alpha = 0.35f),
                            ),
                            cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height / 2),
                            style = Stroke(1.4.dp.toPx()),
                        )
                    }
                    .pointerInput(enabled, mode) {
                        detectTapGestures(onTap = { onCycle() })
                    },
                contentAlignment = Alignment.Center,
            ) {
                Bolt(
                    Modifier.size(height * 0.52f),
                    tint = if (on) Color.White else CamSkin.inkFaint,
                )
            }
            Spacer(Modifier.width(3.dp))
            // 旋钮
            Box(
                Modifier
                    .size(knob)
                    .graphicsLayer { rotationZ = angle }
                    .clip(CircleShape)
                    .background(
                        Brush.radialGradient(
                            0f to CamSkin.keyHi,
                            0.55f to CamSkin.keyFace,
                            1f to CamSkin.keyDeep,
                        )
                    )
                    .drawWithContent {
                        drawContent()
                        drawCircle(
                            Color.White.copy(alpha = 0.16f),
                            radius = size.minDimension / 2 - 1.dp.toPx(),
                            style = Stroke(1.dp.toPx()),
                        )
                        // 一道刻线，转的时候才看得出来在转
                        drawLine(
                            CamSkin.inkFaint,
                            Offset(size.width / 2, size.height * 0.18f),
                            Offset(size.width / 2, size.height * 0.34f),
                            1.6.dp.toPx(), cap = StrokeCap.Round,
                        )
                    }
                    .pointerInput(enabled, mode) {
                        detectTapGestures(onTap = { onCycle() })
                    },
            )
        }
    }
}

@Composable
private fun Bolt(modifier: Modifier, tint: Color) {
    Canvas(modifier) {
        val w = size.width
        val h = size.height
        val p = Path().apply {
            moveTo(w * 0.58f, 0f)
            lineTo(w * 0.20f, h * 0.56f)
            lineTo(w * 0.46f, h * 0.56f)
            lineTo(w * 0.38f, h)
            lineTo(w * 0.80f, h * 0.42f)
            lineTo(w * 0.52f, h * 0.42f)
            lineTo(w * 0.62f, 0f)
            close()
        }
        drawPath(p, tint)
    }
}

// ================================================================ 键组

/**
 * 脚边那颗键：金属圆钮，字母刻在面上。
 *
 * 之前是"方键 + 键下一行中文"。方键本身就和这台机器不搭 —— 机身其它零件（滚轮、
 * 快门、取景框、刻度）全是圆的、金属的、刻字的，一块 30% 圆角的塑料方块摆进来
 * 就像贴错了图；键下那行字又把它彻底变成了 App 的底部工具栏。
 *
 * 现在收成一颗圆钮，字刻在面上，和滚轮是同一个语言。
 */
@Composable
fun FootKey(
    glyph: String,
    size: Dp,
    active: Boolean = false,
    enabled: Boolean = true,
    glyphSize: androidx.compose.ui.unit.TextUnit = 7.sp,
    onClick: () -> Unit,
) {
    MetalKnob(size, active = active, enabled = enabled, onClick = onClick) {
        Text(
            glyph,
            color = if (active) CamSkin.amber else CamSkin.inkDim,
            fontSize = glyphSize,
            fontWeight = FontWeight.Black,
            fontFamily = FontFamily.Monospace,
            letterSpacing = 0.2.sp,
            maxLines = 1,
        )
    }
}

/** 顶边那颗 PRO 钮：环上亮着就是专业模式。 */
@Composable
fun ProChip(on: Boolean, size: Dp, onClick: () -> Unit) {
    MetalKnob(size, active = on, onClick = onClick) {
        Text(
            "PRO",
            color = if (on) CamSkin.amber else CamSkin.inkDim,
            fontSize = 6.5.sp,
            fontWeight = FontWeight.Black,
            letterSpacing = 0.4.sp,
            fontFamily = FontFamily.Monospace,
        )
    }
}

// ================================================================ 滚花滑块

/**
 * 滚花滑块（左紫右橙那两根）。
 *
 * 视觉：底色 + 一排横向（竖杆）或纵向（横杆）的凸棱，每条棱上亮下暗，
 * 离当前值最近的那条被点亮 —— 手指按住时不用看文字也知道拧到哪了。
 *
 * 交互：按下即跳，拖动连续。带 `detents` 时每过一格发一次 [Feel.detent]。
 */
@Composable
fun RoundKey(
    glyph: String,
    size: Dp,
    active: Boolean = false,
    enabled: Boolean = true,
    glyphSize: androidx.compose.ui.unit.TextUnit = 8.5.sp,
    onClick: () -> Unit,
) {
    val ctx = LocalContext.current
    var down by remember { mutableStateOf(false) }
    val sink by animateFloatAsState(if (down) 0.94f else 1f, spring(stiffness = 1400f), label = "keySink")

    Box(
        Modifier
            .size(size)
            .graphicsLayer {
                scaleX = sink
                scaleY = sink
            }
            .clip(CircleShape)
            .background(
                Brush.verticalGradient(
                    0f to CamSkin.keyHi,
                    0.5f to CamSkin.keyFace,
                    1f to CamSkin.keyDeep,
                )
            )
            .drawWithContent {
                drawContent()
                drawCircle(
                    brush = Brush.verticalGradient(
                        0f to Color.White.copy(alpha = 0.22f),
                        0.4f to Color.Transparent,
                        1f to Color.Black.copy(alpha = 0.45f),
                    ),
                    radius = this.size.minDimension / 2 - 1.dp.toPx(),
                    style = Stroke(1.4.dp.toPx()),
                )
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                detectTapGestures(
                    onPress = {
                        down = true
                        Feel.tap(ctx)
                        tryAwaitRelease()
                        down = false
                    },
                    onTap = { onClick() },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            glyph,
            color = when {
                !enabled -> CamSkin.inkFaint.copy(alpha = 0.4f)
                active -> CamSkin.orangeHi
                else -> CamSkin.inkDim
            },
            fontSize = glyphSize,
            fontWeight = FontWeight.Black,
            fontFamily = FontFamily.Monospace,
            maxLines = 1,
        )
    }
}

// ================================================================ 快门

/**
 * 白色大快门，正中一个黑十字。
 *
 * 按下：缩到 0.93、往下沉 1 px、外圈暗一圈 —— 同时出声和震（[Feel.shutter]）。
 * 松手回弹用 spring 而不是 tween，回弹才是"按钮"的手感。
 */
@Composable
fun BigShutter(
    diameter: Dp,
    enabled: Boolean,
    onClick: () -> Unit,
    /**
     * 半按：手指压住不放 300 ms 就锁 AE/AF（真机的半按），松手解锁、**不拍**。
     * 参数 true = 已经进入半按，false = 松开。
     */
    onHalfPress: (Boolean) -> Unit = {},
) {
    val ctx = LocalContext.current
    var pressed by remember { mutableStateOf(false) }
    val down = pressed
    val press by animateFloatAsState(if (down) 0.94f else 1f, spring(stiffness = 1600f), label = "shutterPress")
    val sinkDp by animateFloatAsState(if (down) 2.5f else 0f, spring(stiffness = 1600f), label = "shutterSink")

    Box(
        Modifier
            .size(diameter)
            .graphicsLayer {
                scaleX = press
                scaleY = press
                translationY = sinkDp.dp.toPx()
                alpha = if (enabled) 1f else 0.55f
            }
            .clip(CircleShape)
            .background(
                Brush.verticalGradient(
                    0f to Color(0xFFFFF8ED),
                    0.42f to CamSkin.paper,
                    1f to CamSkin.paperShade,
                )
            )
            .drawWithContent {
                drawContent()
                val rad = size.minDimension / 2
                // 内圈阴影：白色物体中间必须有一点凹陷，否则是个平面圆
                drawCircle(
                    brush = Brush.radialGradient(
                        0.55f to Color.Transparent,
                        1f to Color.Black.copy(alpha = 0.16f + (1f - press) * 0.3f),
                    ),
                    radius = rad,
                )
                drawCircle(
                    color = Color.Black.copy(alpha = 0.10f),
                    radius = rad - 1.dp.toPx(),
                    style = Stroke(1.2.dp.toPx()),
                )
            }
            .pointerInput(enabled) {
                if (!enabled) return@pointerInput
                awaitEachGesture {
                    val d = awaitFirstDown(requireUnconsumed = false)
                    d.consume()
                    pressed = true
                    Feel.shutter(ctx)
                    var locked = false
                    val t0 = System.currentTimeMillis()
                    var released = false
                    while (true) {
                        val e = awaitPointerEvent()
                        val ch = e.changes.firstOrNull { it.id == d.id } ?: break
                        if (!ch.pressed) {
                            released = true
                            break
                        }
                        if (!locked && System.currentTimeMillis() - t0 > 300) {
                            locked = true
                            onHalfPress(true)
                            Feel.detent(ctx)
                        }
                    }
                    pressed = false
                    when {
                        locked -> onHalfPress(false)
                        released -> onClick()
                    }
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val c = Offset(size.width / 2, size.height / 2)
            val R = size.minDimension / 2f
            // 1) 嵌进壳里的金属座
            drawCircle(
                brush = Brush.radialGradient(
                    0f to Color(0xFF413429),
                    0.72f to Color(0xFF15141A),
                    1f to Color(0xFF0B0704),
                    center = c,
                    radius = R,
                ),
                radius = R,
                center = c,
            )
            drawCircle(
                brush = Brush.verticalGradient(
                    0f to Color.Black.copy(alpha = 0.85f),
                    0.35f to Color.Transparent,
                    1f to Color.White.copy(alpha = 0.12f),
                ),
                radius = R,
                center = c,
                style = Stroke(R * 0.10f),
            )
            // 2) 圆顶：高光偏左上
            val domeR = R * 0.855f
            val hiCenter = Offset(c.x - domeR * 0.26f, c.y - domeR * 0.30f)
            drawCircle(
                brush = Brush.radialGradient(
                    0f to Color(0xFFFFFFFF),
                    0.34f to Color(0xFFF8EBD5),
                    0.74f to CamSkin.paper,
                    1f to Color(0xFFD9C3A3),
                    center = hiCenter,
                    radius = domeR * 1.28f,
                ),
                radius = domeR,
                center = c,
            )
            // 3) 顶部弧形高光 + 底部弧形暗边
            drawArc(
                brush = Brush.verticalGradient(
                    0f to Color.White.copy(alpha = 0.85f),
                    1f to Color.Transparent,
                ),
                startAngle = 200f, sweepAngle = 140f, useCenter = false,
                topLeft = Offset(c.x - domeR * 0.86f, c.y - domeR * 0.86f),
                size = Size(domeR * 1.72f, domeR * 1.72f),
                style = Stroke(width = domeR * 0.10f, cap = StrokeCap.Round),
            )
            drawArc(
                color = Color(0xFF78644E).copy(alpha = 0.55f),
                startAngle = 18f, sweepAngle = 144f, useCenter = false,
                topLeft = Offset(c.x - domeR * 0.90f, c.y - domeR * 0.90f),
                size = Size(domeR * 1.80f, domeR * 1.80f),
                style = Stroke(width = domeR * 0.055f, cap = StrokeCap.Round),
            )
            // 4) 内侧那圈很淡的凹环：把平面变成曲面
            drawCircle(
                color = Color(0xFF947B5F).copy(alpha = 0.30f),
                radius = domeR * 0.60f,
                center = Offset(c.x, c.y + domeR * 0.04f),
                style = Stroke(domeR * 0.028f),
            )
            drawCircle(
                color = Color.White.copy(alpha = 0.55f),
                radius = domeR * 0.585f,
                center = Offset(c.x, c.y + domeR * 0.03f),
                style = Stroke(domeR * 0.020f),
            )
        }
    }
}

// ================================================================ 取景玻璃

/**
 * 挖在壳体里的取景窗。
 *
 * 三层：外圈内陷的沟（recess）→ 玻璃本体 → 玻璃上的一层斜向反光。
 * 中间的内容（相机画面）由调用方塞进来，所以这里只管玻璃。
 */
@Composable
fun FinderGlass(
    modifier: Modifier = Modifier,
    corner: Dp = 12.dp,
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier
            .recess(corner = corner + 4.dp, tint = CamSkin.bodyInk)
            .padding(4.dp)
            .clip(RoundedCornerShape(corner))
            .background(Color.Black)
    ) {
        content()
        // 玻璃：斜向高光 + 四周轻微压暗
        Box(
            Modifier
                .matchParentSize()
                .clip(RoundedCornerShape(corner))
                .gloss(corner)
                // 玻璃的斜向高光是最容易出色带的一处：白 0.10 → 0.035 → 0
                .grainNoise(0.012f)
        )
        Box(
            Modifier
                .matchParentSize()
                .drawWithContent {
                    drawContent()
                    drawPointShadow()
                }
        )
    }
}

private fun DrawScope.drawPointShadow() {
    // 四周压暗一层，模拟玻璃边缘的黑边（很薄，别抢画面）
    // 阴影用**二次衰减的多段渐变**，而不是"一档 0.18 直接跳到透明"：
    // 6dp 里跨 46 个码值，屏幕上一眼就是三、四条硬边。段数给密一点，
    // 每段只差两三个码值，再加上 FinderGlass 上的抖动层，就看不到台阶了。
    val e = 10.dp.toPx()
    val top = Array(9) { i ->
        val t = i / 8f
        t to Color.Black.copy(alpha = 0.20f * (1f - t) * (1f - t))
    }
    val bot = Array(9) { i ->
        val t = i / 8f
        t to Color.Black.copy(alpha = 0.24f * t * t)
    }
    drawRect(Brush.verticalGradient(*top), size = Size(size.width, e))
    drawRect(
        Brush.verticalGradient(*bot),
        topLeft = Offset(0f, size.height - e),
        size = Size(size.width, e),
    )
}

// ================================================================ 小件

/** 取景窗里右下角那条亮度直方图。 */
@Composable
fun MiniHistogram(bins: IntArray, modifier: Modifier = Modifier, bars: Int = 22) {
    Canvas(modifier) {
        if (bins.isEmpty()) return@Canvas
        val n = bars.coerceAtMost(bins.size)
        val bw = size.width / n
        for (i in 0 until n) {
            val v = bins[(i.toFloat() / n * bins.size).toInt().coerceIn(0, bins.size - 1)] / 100f
            val h = (size.height * (0.12f + v * 0.88f)).coerceAtMost(size.height)
            drawRoundRect(
                color = Color.White.copy(alpha = 0.30f + v * 0.6f),
                topLeft = Offset(i * bw + bw * 0.18f, size.height - h),
                size = Size(bw * 0.64f, h),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(bw * 0.3f),
            )
        }
    }
}

/** 「1×」那类小胶囊。 */
@Composable
fun ZoomPill(
    text: String,
    width: Dp,
    height: Dp,
    active: Boolean = false,
    onClick: () -> Unit,
    onLong: () -> Unit = {},
) {
    val ctx = LocalContext.current
    var down by remember { mutableStateOf(false) }
    val sink by animateFloatAsState(if (down) 0.95f else 1f, spring(stiffness = 1500f), label = "pillSink")
    Box(
        Modifier
            .size(width, height)
            .graphicsLayer { scaleX = sink; scaleY = sink }
            .clip(RoundedCornerShape(height / 2))
            .background(
                Brush.verticalGradient(
                    0f to Color(0xFF332920),
                    1f to Color(0xFF19130E),
                )
            )
            .drawWithContent {
                drawContent()
                drawRoundRect(
                    color = if (active) CamSkin.orange.copy(alpha = 0.55f)
                    else Color.White.copy(alpha = 0.12f),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height / 2),
                    style = Stroke(1.2.dp.toPx()),
                )
            }
            .pointerInput(Unit) {
                detectTapGestures(
                    onPress = {
                        down = true
                        Feel.tap(ctx)
                        tryAwaitRelease()
                        down = false
                    },
                    onTap = { onClick() },
                    onLongPress = { onLong() },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text, color = if (active) CamSkin.ink else CamSkin.inkDim,
            fontSize = (height.value * 0.34f).sp, fontWeight = FontWeight.Black,
            fontFamily = FontFamily.Monospace, maxLines = 1,
        )
    }
}

/** 右下角挂绳孔 + 一小截橙色绳（绳跑出屏幕外，只留一段）。 */
@Composable
fun LanyardHole(hole: Dp, modifier: Modifier = Modifier) {
    Canvas(modifier.size(hole * 2.4f, hole * 1.6f)) {
        val r = hole.toPx() / 2
        val cx = r + 2.dp.toPx()
        val cy = size.height / 2
        // 绳：从孔里穿出，向右下甩出画面
        val cord = Path().apply {
            moveTo(cx, cy)
            cubicTo(cx + r * 2.2f, cy + r * 1.5f, cx + r * 4.6f, cy + r * 0.2f, size.width * 1.5f, cy + r * 1.1f)
        }
        drawPath(cord, Color(0xFFB43C0B), style = Stroke(r * 1.15f, cap = StrokeCap.Round))
        drawPath(cord, CamSkin.orange, style = Stroke(r * 0.78f, cap = StrokeCap.Round))
        drawPath(cord, Color(0xFFFFB183), style = Stroke(r * 0.22f, cap = StrokeCap.Round))
        // 孔
        drawCircle(Color.Black, r, Offset(cx, cy))
        drawCircle(
            brush = Brush.verticalGradient(
                0f to Color.Black, 1f to Color.White.copy(alpha = 0.22f)
            ),
            radius = r, center = Offset(cx, cy), style = Stroke(1.6.dp.toPx()),
        )
    }
}

/** 壳身上刻的一行小字，可直接点。 */
@Composable
fun Engraved(
    text: String,
    size: androidx.compose.ui.unit.TextUnit,
    color: Color = CamSkin.inkFaint,
    active: Boolean = false,
    onClick: (() -> Unit)? = null,
) {
    Text(
        text,
        color = if (active) CamSkin.amber else color,
        fontSize = size,
        fontWeight = FontWeight.Bold,
        fontFamily = FontFamily.Monospace,
        letterSpacing = 0.9.sp,
        maxLines = 1,
        modifier = if (onClick != null) Modifier
            .clip(RoundedCornerShape(6.dp))
            .iosTap(haptic = false) { onClick() }
            .padding(horizontal = 7.dp, vertical = 5.dp) else Modifier,
    )
}

/**
 * 状态小条（错误提示 / 定时提示 / 闪光档位）。
 *
 * r171.9.92：以前底和字都是写死的夜色常量（#E61A181D + CamSkin.ink），
 * 于是切到日光皮肤后「自动闪光」这类提示变成一块压在米白界面上的黑补丁
 * —— 违反 ui-ux-pro-max-plus 的 Token-driven theming / State contrast parity。
 * 现在按当前皮肤切换：夜色保持深炭黑 + 暖白字；日光改暖白纸 + 近黑字 +
 * 1px 发丝边，提示框和按钮用同一套语义 token。
 */
@Composable
fun CamNotice(
    text: String,
    modifier: Modifier = Modifier,
    warm: Boolean = false,
    dark: Boolean = true,
) {
    val bg = when {
        warm -> CamSkin.orange.copy(alpha = 0.92f)
        dark -> Color(0xE61A181D)
        else -> Color(0xEEF4F0E6)
    }
    val fg = when {
        warm -> Color(0xFF1A1010)
        dark -> CamSkin.ink
        else -> Color(0xFF2B2620)
    }
    val edge = if (dark || warm) Color.Transparent else Color(0x2E9B9282)
    Box(
        modifier
            .clip(RoundedCornerShape(9.dp))
            .background(bg)
            .then(if (edge == Color.Transparent) Modifier
                  else Modifier.border(1.dp, edge, RoundedCornerShape(9.dp)))
            .padding(horizontal = 11.dp, vertical = 6.dp)
    ) {
        Text(
            text,
            color = fg,
            fontSize = 10.sp, fontWeight = FontWeight.Medium, maxLines = 2,
        )
    }
}

// ================================================================ 金属圆钮

/**
 * 机身上的**圆形金属钮**。
 *
 * 之前这里是一排"方键 + 键下中文"：30% 圆角的塑料块、底下压一行字。那是 App 的
 * 工具栏语言，不是相机的语言 —— 这台机器的其它零件（滚轮、快门、取景器边框、
 * 琥珀刻度）全是圆的、金属的、刻字的，方键摆进来就像贴错了图。
 *
 * 现在统一成一颗小圆钮：外圈是一道金属环（左上受光、右下入暗），中间是凹陷的
 * 炭黑面，文字直接刻在面上；选中时环上亮一圈琥珀。按下去整体缩 7% —— 没有位移
 * 的按钮在相机上是不成立的。
 *
 * 内容由调用方给：[content] 里可以是文字，也可以是画出来的符号（闪电、胶卷罐）。
 */
@Composable
fun MetalKnob(
    size: Dp,
    active: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
    content: @Composable BoxScope.() -> Unit,
) {
    val ctx = LocalContext.current
    var down by remember { mutableStateOf(false) }
    val sink by animateFloatAsState(if (down) 0.92f else 1f, spring(stiffness = 1700f), label = "knobSink")
    val glow by animateFloatAsState(if (active) 1f else 0f, spring(stiffness = 700f), label = "knobGlow")

    Box(
        Modifier
            .size(size)
            .graphicsLayer {
                scaleX = sink
                scaleY = sink
                alpha = if (enabled) 1f else 0.42f
            }
            .pointerInput(enabled) {
                detectTapGestures(
                    onPress = {
                        down = true
                        Feel.tap(ctx)
                        tryAwaitRelease()
                        down = false
                    },
                    onTap = { onClick() },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val d = this.size.minDimension
            val r = d / 2f
            // 1) 金属外环：左上亮、右下几乎黑，一圈就读出"这是车出来的"
            drawCircle(
                brush = Brush.linearGradient(
                    0f to CamSkin.metalHi,
                    0.30f to Color(0xFFAD9476),
                    0.58f to Color(0xFF5E4E3D),
                    1f to Color(0xFF221A13),
                    start = Offset(d * 0.18f, d * 0.06f),
                    end = Offset(d * 0.84f, d * 0.98f),
                ),
                radius = r,
            )
            // 2) 内凹面：中心受光，边缘沉下去
            drawCircle(
                brush = Brush.radialGradient(
                    0f to lerp(Color(0xFF45372B), CamSkin.orange, glow * 0.20f),
                    0.66f to Color(0xFF2C231C),
                    1f to Color(0xFF140F0B),
                    center = Offset(d * 0.40f, d * 0.34f),
                    radius = r * 0.95f,
                ),
                radius = r * 0.76f,
            )
            // 3) 上内缘的暗边 + 下内缘的反光：凹陷的两个证据
            val inset = d * 0.12f
            val inner = d * 0.76f
            drawArc(
                color = Color.Black.copy(alpha = 0.55f),
                startAngle = 18f, sweepAngle = 144f, useCenter = false,
                topLeft = Offset(inset, inset), size = Size(inner, inner),
                style = Stroke(d * 0.034f, cap = StrokeCap.Round),
            )
            drawArc(
                color = Color.White.copy(alpha = 0.13f),
                startAngle = 198f, sweepAngle = 144f, useCenter = false,
                topLeft = Offset(inset, inset), size = Size(inner, inner),
                style = Stroke(d * 0.026f, cap = StrokeCap.Round),
            )
            // 4) 选中：环上亮一圈琥珀
            if (glow > 0.01f) {
                drawCircle(
                    color = CamSkin.amber.copy(alpha = 0.72f * glow),
                    radius = r * 0.985f,
                    style = Stroke(d * 0.042f),
                )
            }
        }
        content()
    }
}

/** 闪光档位钮：三档都在同一颗钮上，闪电亮/暗/带斜杠就是档位。 */
@Composable
fun FlashKnob(
    size: Dp,
    mode: Int,
    enabled: Boolean,
    onCycle: () -> Unit,
) {
    val lit = mode != CamFlash.OFF
    MetalKnob(size, active = lit, enabled = enabled, onClick = onCycle) {
        Canvas(Modifier.fillMaxSize(0.56f)) {
            val w = this.size.width
            val h = this.size.height
            val bw = w * 0.46f
            val bh = h * 0.94f
            val cx = w / 2f
            val top = h / 2f - bh / 2f
            val bolt = Path().apply {
                moveTo(cx + bw * 0.30f, top)
                lineTo(cx - bw * 0.52f, top + bh * 0.56f)
                lineTo(cx - bw * 0.06f, top + bh * 0.56f)
                lineTo(cx - bw * 0.22f, top + bh)
                lineTo(cx + bw * 0.54f, top + bh * 0.40f)
                lineTo(cx + bw * 0.06f, top + bh * 0.40f)
                close()
            }
            drawPath(bolt, if (lit) CamSkin.amber else CamSkin.inkFaint)
            if (!lit) {
                drawLine(
                    color = CamSkin.inkFaint.copy(alpha = 0.9f),
                    start = Offset(cx - bw * 0.72f, top + bh * 0.88f),
                    end = Offset(cx + bw * 0.72f, top + bh * 0.10f),
                    strokeWidth = 1.2.dp.toPx(),
                    cap = StrokeCap.Round,
                )
            }
        }
    }
}

// ================================================================ 抖动层

/**
 * 极轻的确定性噪声，用来**打散渐变色带**。
 *
 * 机身、取景框玻璃、快门圆顶都是大面积渐变，在 8 bit 下每跨过一级只有 1/255 的
 * 差，屏幕上就出现一圈一圈的硬边 —— 用户说的"明暗过渡有断层"就是这个 banding。
 * 唯一的根治办法是在渐变上叠一层幅度约半个码值的噪声：人眼看着是"细腻的颗粒"，
 * 色阶边界被抖散了。
 *
 * 用一张 128×128 的平铺贴图而不是逐帧随机：GPU 只采样一次，不掉帧；固定种子
 * 也保证每次打开界面纹理完全一样，不会闪。
 */
@Composable
private fun rememberGrainBitmap(): ImageBitmap = remember {
    val n = 128
    val px = IntArray(n * n)
    var seed = 0x9E3779B9.toInt()
    for (i in px.indices) {
        seed = seed * 1664525 + 1013904223
        val v = (seed ushr 20) and 0xFF
        px[i] = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
    }
    android.graphics.Bitmap.createBitmap(px, n, n, android.graphics.Bitmap.Config.ARGB_8888)
        .asImageBitmap()
}

@Composable
fun Modifier.grainNoise(alpha: Float = 0.020f): Modifier {
    val bmp = rememberGrainBitmap()
    return this.drawWithCache {
        val brush = ShaderBrush(ImageShader(bmp, TileMode.Repeated, TileMode.Repeated))
        onDrawWithContent {
            drawContent()
            drawRect(brush, alpha = alpha)
        }
    }
}

// ================================================================ 丝印符号（r85）
//
// 这一版的取舍只有一句：**键面上一律不写字**。
//
// 22dp 的圆里塞 5sp 的字，笔画只有半个像素宽，抗锯齿之后是一团灰点 —— 凑近才
// 认得出写的是 "RAW" 还是 "RAN"。而图形符号只要能共用同一个视觉框、同一条线宽、
// 同样的圆头线帽，缩到 18dp 也还立得住，并且一眼就能看出"这是同一台机器上的
// 一批零件"。字只留在 RAW 那块**铭牌**上 —— 那是印上去的，不是图标。
//
// 线宽统一取视觉框的 6.5%。比 r84 的 7.5% 细一档：上一版在小键上糊成了实心块。

typealias CamGlyphDraw = DrawScope.(tint: Color, box: Float) -> Unit

private fun DrawScope.glyphW(box: Float) = (box * 0.065f).coerceAtLeast(1.05f)

private fun DrawScope.tri(p: Path, ax: Float, ay: Float, bx: Float, by: Float, cx: Float, cy: Float) {
    p.reset()
    p.moveTo(ax, ay)
    p.lineTo(bx, by)
    p.lineTo(cx, cy)
    p.close()
}

object CamGlyph {

    /** 闪光：一枚厚实的闪电。键面上唯一一个实心符号 —— 它是"灯"，不是"刻线"。 */
    val flash: CamGlyphDraw = { tint, box ->
        val s = box * 0.84f
        val o = (box - s) / 2f
        val p = Path().apply {
            moveTo(o + 0.58f * s, o + 0.02f * s)
            lineTo(o + 0.16f * s, o + 0.55f * s)
            lineTo(o + 0.43f * s, o + 0.55f * s)
            lineTo(o + 0.36f * s, o + 0.98f * s)
            lineTo(o + 0.86f * s, o + 0.42f * s)
            lineTo(o + 0.58f * s, o + 0.42f * s)
            close()
        }
        drawPath(p, tint)
    }

    /** 光圈：六片叶子。相机上最"这台是相机"的符号，用来代替 PRO 三个字母。 */
    val iris: CamGlyphDraw = { tint, box ->
        val c = Offset(box / 2f, box / 2f)
        val r = box * 0.235f
        val w = glyphW(box)
        drawCircle(tint, r, c, style = Stroke(w))
        for (i in 0 until 6) {
            val a1 = Math.toRadians(60.0 * i - 100.0)
            val a2 = Math.toRadians(60.0 * i - 100.0 + 54.0)
            drawLine(
                tint,
                Offset(c.x + r * 0.93f * cos(a1).toFloat(), c.y + r * 0.93f * sin(a1).toFloat()),
                Offset(c.x + r * 0.28f * cos(a2).toFloat(), c.y + r * 0.28f * sin(a2).toFloat()),
                w, StrokeCap.Round,
            )
        }
    }

    /** 对焦：四个 L 角把画面框住，中间一个小方点（相机取景框里的合焦标记）。 */
    val af: CamGlyphDraw = { tint, box ->
        val c = Offset(box / 2f, box / 2f)
        val e = box * 0.26f
        val k = e * 0.46f
        val w = glyphW(box) * 1.05f
        for (sx in intArrayOf(-1, 1)) for (sy in intArrayOf(-1, 1)) {
            val x = c.x + sx * e
            val y = c.y + sy * e
            drawLine(tint, Offset(x, y), Offset(x, y - sy * k), w, StrokeCap.Round)
            drawLine(tint, Offset(x, y), Offset(x - sx * k, y), w, StrokeCap.Round)
        }
        drawRect(
            tint,
            topLeft = Offset(c.x - box * 0.045f, c.y - box * 0.045f),
            size = Size(box * 0.09f, box * 0.09f),
        )
    }

    /** 一键回自动：一圈几乎闭合的环，末端一个箭头。 */
    val reset: CamGlyphDraw = { tint, box ->
        val c = Offset(box / 2f, box / 2f)
        val r = box * 0.20f
        val w = glyphW(box) * 1.05f
        drawArc(
            tint, 132f, 254f, false,
            topLeft = Offset(c.x - r, c.y - r), size = Size(r * 2, r * 2),
            style = Stroke(w, cap = StrokeCap.Round),
        )
        // 箭头长在弧的末端（26°），沿切线方向
        val a = Math.toRadians(26.0)
        val px = c.x + r * cos(a).toFloat()
        val py = c.y + r * sin(a).toFloat()
        val tx = -sin(a).toFloat()
        val ty = cos(a).toFloat()
        val L = box * 0.105f
        val p = Path()
        tri(
            p,
            px + tx * L, py + ty * L,
            px - tx * L * 0.15f - ty * L * 0.85f, py - ty * L * 0.15f + tx * L * 0.85f,
            px - tx * L * 0.15f + ty * L * 0.85f, py - ty * L * 0.15f - tx * L * 0.85f,
        )
        drawPath(p, tint)
    }

    /**
     * 胶卷罐：竖罐 + 两道箍 + 罐盖 + 右侧片头。
     *
     * 用线稿而不是实心块 —— 实心块在 18dp 上就是一块白方糖，只有轮廓才留得住
     * "圆柱"这个信息。四笔一个都不能少：少了箍是方框，少了盖是电池。
     *
     * 所有坐标都从**整组的包围盒**反推，不再写"左边留 3%"这种死数：r85 那版
     * 罐身从 0.03 起、片头到 0.475 就结束，整组压在左半边 —— 用户一眼看出
     * "图标都不居中"。现在横向按 (罐宽 + 缝 + 片头) 居中，纵向按 (罐高 + 盖)
     * 居中，罐子始终坐在键面正中。
     */
    val roll: CamGlyphDraw = { tint, box ->
        val w = glyphW(box)
        val cw = box * 0.30f
        val ch = box * 0.46f
        val cap = box * 0.055f
        val tabW = box * 0.13f
        val gap = box * 0.035f
        val totalW = cw + gap + tabW
        val l = (box - totalW) / 2f
        val t = (box - (ch + cap)) / 2f + cap
        drawRoundRect(
            color = tint,
            topLeft = Offset(l, t), size = Size(cw, ch),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(box * 0.07f),
            style = Stroke(w),
        )
        drawLine(tint, Offset(l, t + ch * 0.30f), Offset(l + cw, t + ch * 0.30f), w * 0.9f)
        drawLine(tint, Offset(l, t + ch * 0.70f), Offset(l + cw, t + ch * 0.70f), w * 0.9f)
        // 罐盖
        drawLine(
            tint,
            Offset(l - box * 0.015f, t - cap),
            Offset(l + cw + box * 0.015f, t - cap),
            w * 1.1f, StrokeCap.Round,
        )
        // 片头
        drawRoundRect(
            color = tint,
            topLeft = Offset(l + cw + gap, t + ch * 0.34f), size = Size(tabW, ch * 0.30f),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(box * 0.015f),
            style = Stroke(w * 0.9f),
        )
    }

    /** 前后摄：取景器机身 + 镜头 + 顶上绕回来的箭头。 */
    val flip: CamGlyphDraw = { tint, box ->
        val w = glyphW(box)
        val bw = box * 0.46f
        val bh = box * 0.28f
        val l = (box - bw) / 2f
        val t = box * 0.53f
        drawRoundRect(
            color = tint,
            topLeft = Offset(l, t), size = Size(bw, bh),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(box * 0.065f),
            style = Stroke(w),
        )
        // 取景器凸起
        drawLine(
            tint,
            Offset(box / 2f - box * 0.075f, t),
            Offset(box / 2f + box * 0.075f, t),
            w * 1.2f, StrokeCap.Round,
        )
        // 镜头
        drawCircle(tint, box * 0.065f, Offset(box / 2f, t + bh * 0.55f), style = Stroke(w))
        drawCircle(tint, box * 0.026f, Offset(box / 2f, t + bh * 0.55f))
        // 换向弧 + 箭头
        val cc = Offset(box / 2f, box * 0.33f)
        val r = box * 0.30f
        drawArc(
            tint, 200f, 122f, false,
            topLeft = Offset(cc.x - r, cc.y - r), size = Size(r * 2, r * 2),
            style = Stroke(w, cap = StrokeCap.Round),
        )
        val a = Math.toRadians(322.0)
        val px = cc.x + r * cos(a).toFloat()
        val py = cc.y + r * sin(a).toFloat()
        val tx = -sin(a).toFloat()
        val ty = cos(a).toFloat()
        val L = box * 0.11f
        val p = Path()
        tri(
            p,
            px + tx * L, py + ty * L,
            px - tx * L * 0.15f - ty * L * 0.85f, py - ty * L * 0.15f + tx * L * 0.85f,
            px - tx * L * 0.15f + ty * L * 0.85f, py - ty * L * 0.15f - tx * L * 0.85f,
        )
        drawPath(p, tint)
    }
}

/** 在 [DrawScope] 里把符号按 [box] 居中画出来。 */
fun DrawScope.glyphOf(g: CamGlyphDraw, tint: Color, box: Float) {
    val left = (size.width - box) / 2f
    val top = (size.height - box) / 2f
    withTransform({ translate(left, top) }) {
        g.invoke(this, tint, box)
    }
}

// ================================================================ 机身圆键

/**
 * 机壳上的一颗圆键。
 *
 * r84 惨在"键面 = 壳面"：键底用 0xFF26242E，机壳下沿也是 0xFF26242A，于是底面
 * 那几颗键根本没有边界，只剩两道黑弧悬在空中 —— 看着像"洞"而不是"键"。
 *
 * 现在键面比壳**亮一档**（中心 0x56525F → 边缘 0x2A2830），亮面偏左上，外圈一道
 * 极细的亮边，下缘压一道暗弧。这样它才是一颗按在塑料壳里的塑料键。
 */
@Composable
fun BodyKey(
    size: Dp,
    active: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
    glyph: CamGlyphDraw? = null,
    label: String? = null,
) {
    val ctx = LocalContext.current
    var down by remember { mutableStateOf(false) }
    val sink by animateFloatAsState(if (down) 0.94f else 1f, spring(stiffness = 1800f), label = "bodyKeySink")
    val glow by animateFloatAsState(if (active) 1f else 0f, spring(stiffness = 620f), label = "bodyKeyGlow")
    // 手势协程按 enabled 重启，回调必须走 rememberUpdatedState —— 否则闭包里
    // 攥着的永远是第一次组合时的 lambda，按下去改的是旧状态。
    val tap by rememberUpdatedState(onClick)

    Box(
        Modifier
            .size(size)
            .graphicsLayer {
                scaleX = sink
                scaleY = sink
                alpha = if (enabled) 1f else 0.42f
            }
            .pointerInput(enabled) {
                // 自己接管 down / up，不依赖 detectTapGestures 的"未被消费"判定：
                // 相机整机外面套着一层触控闸门，任何一处判定口径不一致，按键就会
                // 变成"按了没反应"（PRO 那个键就是这么废掉的）。
                awaitEachGesture {
                    val d = awaitFirstDown(requireUnconsumed = false)
                    d.consume()
                    down = true
                    Feel.tap(ctx)
                    var up = false
                    while (true) {
                        val e = awaitPointerEvent()
                        val ch = e.changes.firstOrNull { it.id == d.id } ?: break
                        ch.consume()
                        if (!ch.pressed) {
                            up = true
                            break
                        }
                    }
                    down = false
                    if (up) tap()
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val d = this.size.minDimension
            val r = d / 2f
            val c = Offset(d / 2f, d / 2f)
            // 壳上的凹坑：只在键的下缘露出来，别的方向被键面盖住
            drawCircle(
                brush = Brush.radialGradient(
                    0f to Color(0xFF0D0805).copy(alpha = 0.85f),
                    0.80f to Color(0xFF0D0805).copy(alpha = 0.55f),
                    1f to Color.Transparent,
                    center = Offset(d * 0.52f, d * 0.60f),
                    radius = r * 1.14f,
                ),
                radius = r * 1.10f,
                center = Offset(d * 0.52f, d * 0.56f),
            )
            // 键面
            drawCircle(
                brush = Brush.radialGradient(
                    0f to Color(0xFF635341),
                    0.46f to Color(0xFF483A2E),
                    1f to Color(0xFF30261E),
                    center = Offset(d * 0.40f, d * 0.34f),
                    radius = r * 1.22f,
                ),
                radius = r * 0.985f,
            )
            // 选中：一层压得很低的琥珀底光
            if (glow > 0.01f) {
                drawCircle(
                    brush = Brush.radialGradient(
                        0f to CamSkin.amber.copy(alpha = 0.17f * glow),
                        0.66f to CamSkin.amber.copy(alpha = 0.07f * glow),
                        1f to Color.Transparent,
                        center = c,
                        radius = r * 0.96f,
                    ),
                    radius = r * 0.96f,
                )
            }
            // 下内缘反光 / 上内缘暗边：键面是微微凹的
            drawArc(
                color = Color.White.copy(alpha = if (down) 0.04f else 0.15f),
                startAngle = 18f, sweepAngle = 144f, useCenter = false,
                topLeft = Offset(d * 0.055f, d * 0.055f),
                size = Size(d * 0.89f, d * 0.89f),
                style = Stroke(d * 0.085f, cap = StrokeCap.Round),
            )
            drawArc(
                color = Color.Black.copy(alpha = if (down) 0.42f else 0.26f),
                startAngle = 198f, sweepAngle = 144f, useCenter = false,
                topLeft = Offset(d * 0.055f, d * 0.055f),
                size = Size(d * 0.89f, d * 0.89f),
                style = Stroke(d * 0.085f, cap = StrokeCap.Round),
            )
            // 外沿一道细亮边
            drawCircle(
                color = Color.White.copy(alpha = 0.075f),
                radius = r - 0.45.dp.toPx(),
                center = c,
                style = Stroke(0.8.dp.toPx()),
            )
        }
        if (glyph != null) {
            Canvas(Modifier.size(size * 0.62f)) {
                val tint = if (active) CamSkin.amber else Color(0xFFF3D6A8)
                glyph(tint, this.size.minDimension)
            }
        } else if (label != null) {
            // 印字的键：RAW 本来就不是图形概念，相机厂也是直接在机背印 RAW。
            // 圆钮上三个字母最多 6.6sp，再大就顶到圆边了。
            Text(
                label,
                color = if (active) CamSkin.amber else Color(0xFFE6C79B).copy(alpha = 0.80f),
                fontSize = 6.7.sp,
                fontWeight = FontWeight.Black,
                fontFamily = FontFamily.Monospace,
                letterSpacing = 0.4.sp,
                maxLines = 1,
            )
        }
    }
}

// ================================================================ 闪光三段开关

/**
 * 闪光三段开关：关 / 自动 / 强制。
 *
 * 形态是一条**短槽**，槽底三个凹点（左中右 = 三档），滑块是一颗小圆钮，钮面刻一枚闪电。
 * 上一版是"橙色长药丸"横贯左栏，跟旁边的圆键完全不成比例 —— 用户的原话是
 * "不要那个样子，不要这么的长"。现在它是顶边的一个小拨钮：宽度只够指腹推它，
 * 不再抢镜。
 *
 * 交互：点一下 = 前进一档（关 → 自动 → 强制 → 关）；拖 = 松手吸附最近一档。
 * 点按和拖动共用同一条手势，不用记"点几次转几圈"。
 */
@Composable
fun FlashToggle(
    mode: Int,
    enabled: Boolean,
    width: Dp,
    height: Dp,
    onMode: (Int) -> Unit,
) {
    val ctx = LocalContext.current
    val density = LocalDensity.current
    val target = when (mode) {
        CamFlash.OFF -> 0f
        CamFlash.AUTO -> 0.5f
        else -> 1f
    }
    var drag by remember { mutableStateOf<Float?>(null) }
    val settled by animateFloatAsState(
        target,
        spring(dampingRatio = 0.72f, stiffness = 900f),
        label = "flashSlide",
    )
    val pos = drag ?: settled
    // 亮起的强度：关 0 / 自动 0.58 / 强制 1。滑块和槽里的档位点都跟它走。
    val lit by animateFloatAsState(
        when (mode) {
            CamFlash.OFF -> 0f
            CamFlash.AUTO -> 0.58f
            else -> 1f
        },
        spring(stiffness = 780f),
        label = "flashLit",
    )
    val modeNow by rememberUpdatedState(mode)
    val setMode by rememberUpdatedState(onMode)

    val wPx = with(density) { width.toPx() }
    val hPx = with(density) { height.toPx() }
    val knobD = height - 4.dp
    val travel = with(density) { (width - knobD - 4.dp).toPx() }.coerceAtLeast(1f)
    val start0 = with(density) { 2.dp.toPx() + knobD.toPx() / 2f }

    Box(
        Modifier
            .size(width, height)
            .graphicsLayer { alpha = if (enabled) 1f else 0.45f }
            .pointerInput(enabled, wPx, hPx) {
                if (!enabled) {
                    // 没有闪光灯的机型：压暗但仍然能点 —— 点下去要能说一句原因
                    awaitEachGesture {
                        val d = awaitFirstDown(requireUnconsumed = false)
                        d.consume()
                        while (true) {
                            val e = awaitPointerEvent()
                            val ch = e.changes.firstOrNull { it.id == d.id } ?: break
                            ch.consume()
                            if (!ch.pressed) {
                                setMode(modeNow)
                                break
                            }
                        }
                    }
                    return@pointerInput
                }
                awaitEachGesture {
                    val d = awaitFirstDown(requireUnconsumed = false)
                    d.consume()
                    val slop = 8.dp.toPx()
                    var moved = false
                    var released = false
                    while (true) {
                        val e = awaitPointerEvent()
                        val ch = e.changes.firstOrNull { it.id == d.id } ?: break
                        ch.consume()
                        if (!ch.pressed) {
                            released = true
                            break
                        }
                        if (!moved && abs(ch.position.x - d.position.x) > slop) moved = true
                        if (moved) drag = ((ch.position.x - start0) / travel).coerceIn(0f, 1f)
                    }
                    if (!released) {
                        drag = null
                        return@awaitEachGesture
                    }
                    if (!moved) {
                        // 点按 = 前进一档。三段顺序固定，转一圈回到关。
                        val next = when (modeNow) {
                            CamFlash.OFF -> CamFlash.AUTO
                            CamFlash.AUTO -> CamFlash.ON
                            else -> CamFlash.OFF
                        }
                        setMode(next)
                        Feel.detent(ctx)
                    } else {
                        val p = drag ?: target
                        val next = when {
                            p < 0.25f -> CamFlash.OFF
                            p > 0.75f -> CamFlash.ON
                            else -> CamFlash.AUTO
                        }
                        drag = null
                        if (next != modeNow) {
                            setMode(next)
                            Feel.detent(ctx)
                        }
                    }
                }
            },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val h = size.height
            val r = h / 2f
            // 槽：压进壳里的一条浅凹
            drawRoundRect(
                brush = Brush.verticalGradient(
                    0f to Color(0xFF0D0805),
                    1f to Color(0xFF1C1510),
                ),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(r),
            )
            // 凹槽内影：上沿暗、下沿一线反光
            drawRoundRect(
                brush = Brush.verticalGradient(
                    0f to Color.Black.copy(alpha = 0.55f),
                    0.55f to Color.Transparent,
                    1f to Color.White.copy(alpha = 0.05f),
                ),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(r),
                style = Stroke(1.4.dp.toPx()),
            )
            // 三档凹点：当前那一档亮，另外两个只剩一个针尖大的暗点
            for (i in 0 until 3) {
                val cx = 2.dp.toPx() + travel * (i / 2f) + knobD.toPx() / 2f
                val isNow = when (i) {
                    0 -> mode == CamFlash.OFF
                    1 -> mode == CamFlash.AUTO
                    else -> mode == CamFlash.ON
                }
                drawCircle(
                    color = if (isNow) CamSkin.amber.copy(alpha = 0.30f + 0.55f * lit)
                    else Color.White.copy(alpha = 0.13f),
                    radius = if (isNow) 1.9.dp.toPx() else 1.3.dp.toPx(),
                    center = Offset(cx, h / 2f),
                )
            }
            // 槽沿
            drawRoundRect(
                color = Color.Black.copy(alpha = 0.45f),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(r),
                style = Stroke(0.9.dp.toPx()),
            )
        }
        // 滑块：小圆钮，钮面一枚闪电。开灯变橙，关灯是壳色的炭黑。
        Box(
            Modifier
                .offset(x = (width - knobD - 4.dp) * pos + 2.dp)
                .size(knobD)
        ) {
            Canvas(Modifier.fillMaxSize()) {
                val d = size.minDimension
                val r = d / 2f
                // 投影
                drawCircle(
                    brush = Brush.radialGradient(
                        0f to Color.Black.copy(alpha = 0.55f),
                        0.66f to Color.Black.copy(alpha = 0.26f),
                        1f to Color.Transparent,
                        center = Offset(r, r * 1.24f),
                        radius = r * 1.30f,
                    ),
                    radius = r * 1.28f,
                    center = Offset(r, r * 1.18f),
                )
                // 钮体：随档位从炭黑过渡到橙
                drawCircle(
                    brush = Brush.radialGradient(
                        0f to lerp(Color(0xFF6B5842), Color(0xFFFFA05E), lit),
                        0.52f to lerp(Color(0xFF413429), Color(0xFFF0742C), lit),
                        1f to lerp(Color(0xFF1F1711), Color(0xFFBB4610), lit),
                        center = Offset(d * 0.38f, d * 0.30f),
                        radius = r * 1.24f,
                    ),
                    radius = r,
                )
                drawArc(
                    color = Color.White.copy(alpha = 0.24f),
                    startAngle = 196f, sweepAngle = 148f, useCenter = false,
                    topLeft = Offset(r * 0.14f, r * 0.14f),
                    size = Size(d * 0.72f, d * 0.72f),
                    style = Stroke(d * 0.05f, cap = StrokeCap.Round),
                )
                drawArc(
                    color = Color.Black.copy(alpha = 0.36f),
                    startAngle = 16f, sweepAngle = 148f, useCenter = false,
                    topLeft = Offset(r * 0.14f, r * 0.14f),
                    size = Size(d * 0.72f, d * 0.72f),
                    style = Stroke(d * 0.05f, cap = StrokeCap.Round),
                )
                // 闪电：钮面上唯一的信息，跟着亮不亮走颜色
                val bolt = d * 0.56f
                withTransform({ translate((d - bolt) / 2f, (d - bolt) / 2f) }) {
                    CamGlyph.flash.invoke(
                        this,
                        lerp(Color(0xFF9B8368), Color(0xFF1A0D05), lit),
                        bolt,
                    )
                }
            }
        }
    }
}

// ================================================================ 专业模式调节台

/** 专业模式里的一根轮子：左下角的字、整条档位表、当前档、是否被手动接管。 */
data class ProRow(
    val key: String,
    val labels: List<String>,
    val index: Int,
    val manual: Boolean,
)

/**
 * 专业模式：左栏 ISO 那根滚轮的位置，换成一列**同一种轮子**。
 *
 * 三版之前的教训都指向同一件事 —— 专业模式不该"另起一套机构"。第一版是画面里
 * 一颗透明齿轮，第二版是画面下半部四行齿轮，用户都说丑 / 挡构图。真正的问题是：
 * 界面上已经有一根手感很好的紫色滚轮（ISO）和一根橙色滚轮（变焦），专业模式却
 * 又造了第三种长相的东西。
 *
 * 所以这一版不加新控件：**把 RollWheel 横过来用**，一根一行，四行一列，正好落在
 * ISO 轮原来的位置。柱面滚花、齿的疏密、压边暗角、印字字体、"一格一震"的吸附，
 * 全部来自同一个实现 —— 它读起来就是"同一台机器上多出来的四根轮子"。
 *
 * 配色沿用原来的语义：**橙色 = 这个参数正被手动接管**（和 r85 里 PRO 一亮 ISO 轮
 * 就变橙是同一个意思），紫色 = 还在自动。正在拧的那一行，左边的字变琥珀色。
 *
 * @param active   正在拧的行（只影响配色，不改值）
 * @param onIndex  (行号, 目标档)
 */
@Composable
fun ProDeck(
    rows: List<ProRow>,
    active: Int,
    width: Dp,
    onActive: (Int) -> Unit,
    onIndex: (Int, Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier.width(width)) {
        val n = rows.size.coerceAtLeast(1)
        val gap = 8.dp
        // 行高有上下限：太低握不住（<32dp），太高柱面会被拉成一块板（>44dp）——
        // 柱面的"圆"是靠齿的疏密读出来的，行一高，齿就散，看着像一块橙色板子。
        // 整列在可用高度里居中，上下留白对称，这是"比例"最容易被做坏的地方。
        val rowH = ((maxHeight - gap * (n - 1)) / n).coerceIn(32.dp, 44.dp)
        val colW = 23.dp
        Column(
            Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            rows.forEachIndexed { i, row ->
                val on = i == active
                Row(
                    Modifier.height(rowH).fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        row.key,
                        modifier = Modifier.width(colW),
                        color = when {
                            on -> CamSkin.amber
                            row.manual -> CamSkin.amber.copy(alpha = 0.62f)
                            else -> CamSkin.inkFaint
                        },
                        fontSize = 6.6.sp,
                        fontWeight = FontWeight.Black,
                        fontFamily = FontFamily.Monospace,
                        letterSpacing = 0.5.sp,
                        maxLines = 1,
                    )
                    Box(
                        Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            // 和 ISO 轮一样"陷进壳里"，只是横过来
                            .recess(corner = 11.dp)
                            .padding(2.dp),
                    ) {
                        RollWheel(
                            labels = row.labels,
                            index = row.index.coerceIn(0, (row.labels.size - 1).coerceAtLeast(0)),
                            onIndex = { v ->
                                onActive(i)
                                onIndex(i, v)
                            },
                            vertical = false,
                            // 只有**正在拧的那一根**转橙：一列里同时出现四根橙轮，
                            // 整条左栏会烧起来，也看不出手指到底落在哪一行。
                            // "这一项已被手动接管"由左边的字说（琥珀色）。
                            base = if (on) CamSkin.orange else CamSkin.purple,
                            deep = if (on) CamSkin.orangeDeep else CamSkin.purpleDeep,
                            hi = if (on) CamSkin.orangeHi else CamSkin.purpleHi,
                            stepSize = 24.dp,
                            labelScale = 0.34f,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
                if (i < rows.lastIndex) Spacer(Modifier.height(gap))
            }
        }
    }
}

// ================================================================ 右下焦段胶囊

/**
 * 右下角这条胶囊**本身就是焦段选择器**。
 *
 * 上一版是"胶囊 → 在画面上展开一条焦段条"：多一步、多一层状态，而且用户连着两版
 * 反馈"点胶囊没识别到镜头"。真实相机上焦段不是弹出来的 —— 0.5 / 1 / 3 / 4.1
 * 就印在拇指底下。所以这里把这一面**全部镜头**直接排进胶囊：
 *
 *     [ 0.6 │ 1 │ 3 │ 4.1 │ ⇄ ]
 *
 * 点哪一格就换到哪一颗（走的还是 `pickAnchor`，与滚轮同一个入口），当前那颗
 * 橙底黑字；末段仍是前后摄翻转；长按整条进"全部镜头"页（含前摄、像素）。
 *
 * 为什么要自己解析坐标：格子是画出来的，不是 `clickable` —— 整机根节点有一道
 * 触控闸门，`clickable` / `detectTapGestures` 在这一层之上收不到抬起。机身上
 * 所有自绘按键（闪光推子、滚轮、快门）都是 `awaitEachGesture` 自消费。
 */
@Composable
fun LensPill(
    lenses: List<Lens>,
    baseZoom: Float,
    currentKey: String?,
    front: Boolean,
    onPick: (Int) -> Unit,
    onFlip: () -> Unit,
    onAll: () -> Unit,
    modifier: Modifier = Modifier,
    height: Dp = 27.dp,
) {
    val ctx = LocalContext.current
    val density = LocalDensity.current
    val base = if (baseZoom > 0f) baseZoom else 1f
    val scope = rememberCoroutineScope()

    /**
     * 三个回调都走 `rememberUpdatedState` —— 这是这一版真正的病根。
     *
     * `pointerInput(key)` 的 lambda 只在 key 变化时才重建；它捕获的 lambda 是**第一次
     * 组合时那一份**。而 `onPick` 里包着 `pickAnchor`，`pickAnchor` 又捕获了当时的
     * `curIdx`（= 1×）。于是手指点哪一格，判断里看到的永远是"现在在 1×"：
     * 点 0.6 / 3 / 4.1 都能过，唯独点 1× 被"已经在这颗镜头上"悄悄吃掉 ——
     * 用户报的"能切别的，就是回不到 1 倍"正是这一条。机身上其它按键（闪光推子）
     * 早就用 `rememberUpdatedState` 了，这里漏了。
     */
    val pickNow by rememberUpdatedState(onPick)
    val flipNow by rememberUpdatedState(onFlip)
    val allNow by rememberUpdatedState(onAll)

    /** 按下的那一格（-1 = 无）。只用来做压暗反馈，不参与命中。 */
    var downCell by remember { mutableIntStateOf(-1) }
    var downFlip by remember { mutableStateOf(false) }
    var hold by remember { mutableStateOf<Job?>(null) }
    var longFired by remember { mutableStateOf(false) }

    val flipW = height + 8.dp
    val n = lenses.size

    BoxWithConstraints(modifier.height(height)) {
        val wPx = with(density) { maxWidth.toPx() }
        val hPx = with(density) { height.toPx() }
        val flipPx = with(density) { flipW.toPx() }
        val chipAreaPx = (wPx - flipPx).coerceAtLeast(1f)
        val chipPx = chipAreaPx / n.coerceAtLeast(1)

        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(n, wPx, hPx) {
                    awaitEachGesture {
                        val d = awaitFirstDown(requireUnconsumed = false)
                        d.consume()
                        val x0 = d.position.x
                        val onFlipZone = x0 >= chipAreaPx
                        val cell = if (onFlipZone || n == 0) -1
                        else ((x0 / chipPx).toInt()).coerceIn(0, n - 1)
                        downCell = cell
                        downFlip = onFlipZone
                        longFired = false
                        // 留下一条"手指确实落在这条胶囊上"的证据：如果下一版又报
                        // "点胶囊没反应"，日志里有没有这一行，就直接分清了是命中
                        // 测试没到、还是换镜头没生效。
                        Diagnostics.log(
                            "cam",
                            "焦段胶囊 按下 格=${cell + 1}/$n 翻转=$onFlipZone 宽=${wPx.toInt()}px",
                        )
                        if (onFlipZone) Feel.tap(ctx)
                        // 长按整条胶囊 = 全部镜头页。放一个定时任务，抬起就撤。
                        hold?.cancel()
                        hold = scope.launch {
                            delay(560)
                            longFired = true
                            downCell = -1
                            downFlip = false
                            Feel.detent(ctx)
                            allNow()
                        }
                        var released = false
                        while (true) {
                            val e = awaitPointerEvent()
                            val ch = e.changes.firstOrNull { it.id == d.id } ?: break
                            ch.consume()
                            if (!ch.pressed) {
                                released = true
                                break
                            }
                        }
                        hold?.cancel()
                        hold = null
                        downCell = -1
                        downFlip = false
                        if (!released) return@awaitEachGesture
                        if (longFired) return@awaitEachGesture
                        if (onFlipZone) flipNow()
                        else if (cell >= 0) pickNow(cell)
                    }
                },
        ) {
            Canvas(Modifier.matchParentSize()) {
                val h = size.height
                val r = h / 2f
                val rr = androidx.compose.ui.geometry.CornerRadius(r)
                drawRoundRect(
                    brush = Brush.verticalGradient(
                        0f to Color(0xFF2A2119),
                        1f to Color(0xFF131218),
                    ),
                    cornerRadius = rr,
                )
                drawRoundRect(
                    brush = Brush.verticalGradient(
                        0f to Color.Black.copy(alpha = 0.55f),
                        0.46f to Color.Transparent,
                    ),
                    cornerRadius = rr,
                )
                // 格与格之间一道极淡的刻线：有它才读得出"这是四格，不是四个字"
                for (i in 1 until n) {
                    val x = i * chipPx
                    drawLine(
                        Color.White.copy(alpha = 0.075f),
                        Offset(x, h * 0.28f), Offset(x, h * 0.72f),
                        0.8.dp.toPx(),
                    )
                }
                drawLine(
                    Color.White.copy(alpha = 0.13f),
                    Offset(chipAreaPx, h * 0.26f), Offset(chipAreaPx, h * 0.74f),
                    0.9.dp.toPx(),
                )
                drawRoundRect(
                    color = Color.White.copy(alpha = 0.10f),
                    cornerRadius = rr,
                    style = Stroke(0.9.dp.toPx()),
                )
            }

            Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    if (n == 0) {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Text(
                                "—", color = Color.White.copy(alpha = 0.5f),
                                fontSize = 10.sp, fontFamily = FontFamily.Monospace,
                            )
                        }
                    }
                    Row(Modifier.fillMaxSize()) {
                        lenses.forEachIndexed { i, l ->
                            val on = l.key == currentKey
                            Box(
                                Modifier.weight(1f).fillMaxHeight().padding(2.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (on || i == downCell) Box(
                                    Modifier.matchParentSize()
                                        .clip(RoundedCornerShape(9.dp))
                                        .background(
                                            if (on) CamSkin.orange.copy(alpha = 0.94f)
                                            else Color.White.copy(alpha = 0.10f)
                                        )
                                )
                                Text(
                                    CamOpticsLabels.zoomLabel((l.intrinsicZoom / base).coerceAtLeast(0.1f)),
                                    color = if (on) Color(0xFF1A1008) else Color(0xFFFFF1D6),
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.Black,
                                    fontFamily = FontFamily.Monospace,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
                Box(
                    Modifier.width(flipW).fillMaxHeight(),
                    contentAlignment = Alignment.Center,
                ) {
                    if (downFlip) Box(
                        Modifier.matchParentSize()
                            .clip(RoundedCornerShape(9.dp))
                            .background(CamSkin.amber.copy(alpha = 0.16f))
                    )
                    Canvas(Modifier.size(height * 0.62f)) {
                        val tint = if (front) CamSkin.amber else Color(0xFFF3D6A8)
                        glyphOf(CamGlyph.flip, tint, this.size.minDimension)
                    }
                }
            }
        }
    }
}
