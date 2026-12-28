package com.spektra.android

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.Image
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 三段调色板（r171.9.61）—— 与引擎二的 Grade 调色盘同一套交互，给引擎一（Layer 2）用。
 *
 * 一张卡里三层：
 *   ① 三档切换（阴影 / 中间调 / 高光）—— 未中性的档带琥珀点；
 *   ② 色盘：横轴冷暖、纵轴绿品，11×9 点阵与中心十字准星；白珠拖动定位，
 *      中心带 ±0.06 死区，轻点即跳；「回中」只归零当前档；
 *   ③ 明暗胶囊：当前档的专属渐变，中位一根竖线，白珠拖动定本档明暗（±1）。
 *
 * 数据全部通过回调交回（[values] 读当前档三项、[onChange] 写当前档、[onResetAll] 全归零），
 * 真正作用到像素上的是 Layer2 的 `buildGradeLut`（与上游 ColorGrade 同式）。
 */
@Composable
fun GradeDeck(
    values: (Int) -> FloatArray,
    onChange: (Int, Float, Float, Float) -> Unit,
    onResetAll: () -> Unit,
    onCommit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var band by remember { mutableIntStateOf(0) }
    val ctx = LocalContext.current
    val curVals = rememberUpdatedState(values)
    val emit = rememberUpdatedState(onChange)
    val commit = rememberUpdatedState(onCommit)
    val resetAll = rememberUpdatedState(onResetAll)

    val names = listOf("阴影", "中间调", "高光")
    val hints = listOf("暗部底色", "中灰反差", "亮部染色")
    val grounds = listOf(Color(0xFF111112), Color(0xFF1E1E20), Color(0xFF303032))
    val washes = floatArrayOf(0.78f, 0.70f, 0.60f)
    val caps = listOf(
        listOf(Color(0xFF000000), Color(0xFF616161)),
        listOf(Color(0xFF1F1F1F), Color(0xFF737373), Color(0xFFC7C7C7)),
        listOf(Color(0xFF595959), Color(0xFFFFFFFF)),
    )

    val night = DvTheme.night.value
    // [v2.9 §2.6] 平底块 + 1dp track 边 + 圆角 4dp；中性分段，无橙底/橙边
    val cardFill = Color.Transparent
    val cardEdge = Dv.track.copy(alpha = 0.55f)
    val selectedFill = Dv.panelTop
    val selectedEdge = Dv.track
    val accentInk = Dv.accentText

    // [r171.9.89] 调色板的细节过渡：切档时底色/边框/盘底柔和接力，
    // 拖动色盘与明暗条时白珠平滑鼓起带淡晕，与全 App 的 TickerSlider 同语言。
    val selFillNow by animateColorAsState(selectedFill, Motion.fade(), label = "gradeSelFill")
    val selEdgeNow by animateColorAsState(selectedEdge, Motion.fade(), label = "gradeSelEdge")
    val groundNow by animateColorAsState(grounds[band], Motion.fade(), label = "gradeGround")
    val washNow by animateFloatAsState(washes[band], Motion.fade(), label = "gradeWash")
    var padPressing by remember { mutableStateOf(false) }
    var capPressing by remember { mutableStateOf(false) }
    val padKnob by animateFloatAsState(if (padPressing) 1.22f else 1f, Motion.settle(), label = "padKnob")
    val capKnob by animateFloatAsState(if (capPressing) 1.15f else 1f, Motion.settle(), label = "capKnob")

    fun writeBand(b: Int, x: Float? = null, y: Float? = null, l: Float? = null) {
        val cur = curVals.value(b)
        val cx = cur.getOrElse(0) { 0f }
        val cy = cur.getOrElse(1) { 0f }
        val cl = cur.getOrElse(2) { 0f }
        val nx = (x ?: cx).coerceIn(-1f, 1f)
        val ny = (y ?: cy).coerceIn(-1f, 1f)
        val nl = (l ?: cl).coerceIn(-1f, 1f)
        emit.value(b, nx, ny, nl)
    }

    val vals = values(band)
    val bx = vals.getOrElse(0) { 0f }
    val by = vals.getOrElse(1) { 0f }
    val bl = vals.getOrElse(2) { 0f }
    val bandDirty = abs(bx) >= 0.004f || abs(by) >= 0.004f || abs(bl) >= 0.004f
    val allNeutral = (0..2).all { b ->
        val v = values(b)
        abs(v.getOrElse(0) { 0f }) < 0.004f && abs(v.getOrElse(1) { 0f }) < 0.004f &&
            abs(v.getOrElse(2) { 0f }) < 0.004f
    }
    val cardEdgeNow by animateColorAsState(
        if (!allNeutral) selectedEdge.copy(alpha = 0.45f) else cardEdge,
        Motion.fade(), label = "gradeCardEdge")

    fun castText(x: Float, y: Float): String {
        val hasX = abs(x) >= 0.005f
        val hasY = abs(y) >= 0.005f
        if (!hasX && !hasY) return ""
        if (hasX && hasY) {
            val h = if (x > 0f) "暖" else "冷"
            val v = if (y > 0f) "绿" else "品红"
            return if (abs(x) >= abs(y)) "$h·$v" else "$v·$h"
        }
        return if (hasX) (if (x > 0f) "暖" else "冷") else (if (y > 0f) "绿" else "品红")
    }

    val pct = (bl * 100f).roundToInt()
    val levelText = if (pct == 0) "" else (if (pct > 0) "+$pct" else "$pct")
    val reading = listOfNotNull(castText(bx, by).takeIf { it.isNotEmpty() }, levelText.takeIf { it.isNotEmpty() })
        .joinToString(" · ").ifEmpty { "中性" }

    val padShape = RoundedCornerShape(4.dp)
    val capShape = RoundedCornerShape(3.dp)
    val cardShape = RoundedCornerShape(4.dp)
    val thumbRes = if (night) R.drawable.skin_slider_thumb_night else R.drawable.skin_slider_thumb_day

    Column(
        modifier.fillMaxWidth().padding(horizontal = Dv.Space.gutter, vertical = 4.dp)
            .clip(cardShape).background(cardFill)
            .border(1.dp, cardEdgeNow, cardShape)
            .padding(horizontal = 14.dp, vertical = 10.dp)
    ) {
        // ① 三档切换：[DvChip 暗舱键列 A] 整组 Bay + 选中滑片 Plate/Glow，非中性档保留琥珀点
        val dirtyBands = (0..2).filter { i ->
            val v = values(i)
            abs(v.getOrElse(0) { 0f }) >= 0.004f || abs(v.getOrElse(1) { 0f }) >= 0.004f ||
                abs(v.getOrElse(2) { 0f }) >= 0.004f
        }.toSet()
        DvChipGroup(names.toList(), band, { band = it },
            modifier = Modifier.fillMaxWidth(), dots = dirtyBands)

        // 读数行：当前档名 / 一句人话读数 / 本档回中
        Row(
            Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(names[band], color = Dv.label1, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.width(6.dp))
            Text(hints[band], color = Dv.label3, fontSize = 11.sp)
            Spacer(Modifier.weight(1f))
            RollingText(reading, up = true,
                style = TextStyle(
                    color = if (bandDirty) accentInk else Dv.label3,
                    fontSize = 11.sp,
                    fontWeight = if (bandDirty) FontWeight.SemiBold else FontWeight.Medium,
                ))
            if (bandDirty) {
                Spacer(Modifier.width(8.dp))
                Text("回中", color = accentInk, fontSize = 11.sp, fontWeight = FontWeight.Medium,
                    modifier = Modifier.clip(RoundedCornerShape(Dv.rTile))
                        .iosTap(pressDim = 0.6f, haptic = true) {
                            writeBand(band, 0f, 0f, 0f)
                            commit.value()
                        }
                        .padding(horizontal = 4.dp, vertical = 3.dp))
            }
        }

        // ② 色盘：横 = 冷暖，纵 = 绿品；21dp 滚花珠标
        BoxWithConstraints(Modifier.fillMaxWidth().height(172.dp)) {
        val halfW = (maxWidth - 32.dp) / 2f
        val halfH = (172.dp - 32.dp) / 2f
        Canvas(
            Modifier.matchParentSize().clip(padShape)
                .border(1.dp, Dv.track.copy(alpha = 0.55f), padShape)
                .pointerInput(band) {
                    fun setPad(p: Offset) {
                        val inset = 16.dp.toPx()
                        val spanX = (size.width / 2f - inset).coerceAtLeast(1f)
                        val spanY = (size.height / 2f - inset).coerceAtLeast(1f)
                        var x = ((p.x - size.width / 2f) / spanX).coerceIn(-1f, 1f)
                        var y = ((size.height / 2f - p.y) / spanY).coerceIn(-1f, 1f)
                        if (abs(x) < .06f && abs(y) < .06f) { x = 0f; y = 0f }
                        writeBand(band, x = x, y = y)
                    }
                    detectTapGestures { p -> setPad(p); commit.value(); Haptics.tick(ctx) }
                }
                .pointerInput(band) {
                    fun setPad(p: Offset) {
                        val inset = 16.dp.toPx()
                        val spanX = (size.width / 2f - inset).coerceAtLeast(1f)
                        val spanY = (size.height / 2f - inset).coerceAtLeast(1f)
                        var x = ((p.x - size.width / 2f) / spanX).coerceIn(-1f, 1f)
                        var y = ((size.height / 2f - p.y) / spanY).coerceIn(-1f, 1f)
                        if (abs(x) < .06f && abs(y) < .06f) { x = 0f; y = 0f }
                        writeBand(band, x = x, y = y)
                    }
                    detectDragGestures(
                        onDragStart = { p -> padPressing = true; setPad(p); Haptics.tick(ctx) },
                        onDrag = { change, _ -> setPad(change.position); change.consume() },
                        onDragEnd = { padPressing = false; commit.value() },
                        onDragCancel = { padPressing = false; commit.value() },
                    )
                }
        ) {
            val inset = 16.dp.toPx()
            val w = size.width
            val h = size.height
            val wash = washNow
            drawRect(color = groundNow)
            // 冷蓝 → 透明 → 暖橙（横向）；绿 → 透明 → 品红（纵向）
            drawRect(
                brush = Brush.horizontalGradient(
                    0f to Color(89, 128, 191).copy(alpha = wash),
                    0.5f to Color.Transparent,
                    1f to Color(230, 140, 51).copy(alpha = wash),
                ),
                topLeft = Offset.Zero, size = size,
            )
            drawRect(
                brush = Brush.verticalGradient(
                    0f to Color(102, 191, 89).copy(alpha = wash * 0.9f),
                    0.5f to Color.Transparent,
                    1f to Color(191, 77, 140).copy(alpha = wash * 0.9f),
                ),
                topLeft = Offset.Zero, size = size,
            )
            // 11×9 点阵，中心行/列更亮（读数参考线）
            for (i in 0..10) {
                for (j in 0..8) {
                    val gx = inset + (w - inset * 2) * i / 10f
                    val gy = inset + (h - inset * 2) * j / 8f
                    val centre = i == 5 || j == 4
                    drawCircle(Color.White.copy(alpha = if (centre) 0.65f else 0.38f),
                        radius = 1.4.dp.toPx(), center = Offset(gx, gy))
                }
            }
            // 中心准星
            drawCircle(Color.White.copy(alpha = 0.80f), radius = 4.5.dp.toPx(),
                center = Offset(w / 2f, h / 2f), style = Stroke(width = 1.4.dp.toPx()))
        }
        Image(
            painterResource(thumbRes), contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier.size(21.dp)
                .offset(x = maxWidth / 2f + halfW * bx - 10.5.dp,
                        y = 86.dp - halfH * by - 10.5.dp)
                .graphicsLayer { scaleX = padKnob; scaleY = padKnob },
        )
        }

        // ③ 本档明暗：2dp 凹槽 + 20dp 小滚花珠
        BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 8.dp).height(28.dp)) {
        Canvas(
            Modifier.matchParentSize()
                .pointerInput(band) {
                    fun setLevel(p: Offset) {
                        val h = size.height.toFloat()
                        val usable = maxOf(size.width - h, 1f)
                        var l = ((p.x - h / 2f) / usable).coerceIn(0f, 1f) * 2f - 1f
                        if (abs(l) < .04f) l = 0f
                        writeBand(band, l = l)
                    }
                    detectTapGestures { p -> setLevel(p); commit.value(); Haptics.tick(ctx) }
                }
                .pointerInput(band) {
                    fun setLevel(p: Offset) {
                        val h = size.height.toFloat()
                        val usable = maxOf(size.width - h, 1f)
                        var l = ((p.x - h / 2f) / usable).coerceIn(0f, 1f) * 2f - 1f
                        if (abs(l) < .04f) l = 0f
                        writeBand(band, l = l)
                    }
                    detectDragGestures(
                        onDragStart = { p -> capPressing = true; setLevel(p); Haptics.tick(ctx) },
                        onDrag = { change, _ -> setLevel(change.position); change.consume() },
                        onDragEnd = { capPressing = false; commit.value() },
                        onDragCancel = { capPressing = false; commit.value() },
                    )
                }
        ) {
            val h = size.height
            val railW = maxOf(size.width - 20.dp.toPx(), 1f)
            val railY = (h - 2.dp.toPx()) / 2f
            drawRoundRect(
                color = if (night) Color(0xFF0C0C0E) else Color(0xFFCFC6BE),
                topLeft = Offset(10.dp.toPx(), railY),
                size = Size(railW, 2.dp.toPx()),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(1.dp.toPx()),
            )
            drawRect(color = Color.White.copy(alpha = 0.35f),
                topLeft = Offset(size.width / 2f - 0.5.dp.toPx(), h * 0.25f),
                size = Size(1.dp.toPx(), h * 0.5f))
        }
        Image(
            painterResource(thumbRes), contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier.size(20.dp)
                .offset(x = (maxWidth - 20.dp) * ((bl + 1f) / 2f), y = 4.dp)
                .graphicsLayer { scaleX = capKnob; scaleY = capKnob },
        )
        }

        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("横 冷暖 · 纵 绿品 · 条 明暗", color = Dv.label3, fontSize = 11.sp,
                modifier = Modifier.weight(1f))
            Text(
                "复位分级",
                color = if (allNeutral) Dv.label4 else accentInk,
                fontSize = 11.sp, fontWeight = FontWeight.Medium,
                modifier = Modifier.clip(RoundedCornerShape(Dv.rTile))
                    .iosTap(enabled = !allNeutral, pressDim = 0.6f, haptic = true) {
                        resetAll.value()
                        commit.value()
                    }
                    .padding(horizontal = 6.dp, vertical = 4.dp),
            )
        }
    }
}
