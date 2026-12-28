package com.spektra.android

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/** DvChip 暗舱键列 32 张素材映射（16 键 × 日夜）。 */
internal fun chipRes(key: String, night: Boolean): Int = when (key) {
    "bay_l" -> if (night) R.drawable.skin_chip_bay_l_night else R.drawable.skin_chip_bay_l_day
    "bay_m" -> if (night) R.drawable.skin_chip_bay_m_night else R.drawable.skin_chip_bay_m_day
    "bay_r" -> if (night) R.drawable.skin_chip_bay_r_night else R.drawable.skin_chip_bay_r_day
    "plate_l" -> if (night) R.drawable.skin_chip_plate_l_night else R.drawable.skin_chip_plate_l_day
    "plate_m" -> if (night) R.drawable.skin_chip_plate_m_night else R.drawable.skin_chip_plate_m_day
    "plate_r" -> if (night) R.drawable.skin_chip_plate_r_night else R.drawable.skin_chip_plate_r_day
    "glow_l" -> if (night) R.drawable.skin_chip_glow_l_night else R.drawable.skin_chip_glow_l_day
    "glow_m" -> if (night) R.drawable.skin_chip_glow_m_night else R.drawable.skin_chip_glow_m_day
    "glow_r" -> if (night) R.drawable.skin_chip_glow_r_night else R.drawable.skin_chip_glow_r_day
    "dot" -> if (night) R.drawable.skin_chip_dot_night else R.drawable.skin_chip_dot_day
    "key_l" -> if (night) R.drawable.skin_btn_key_l_night else R.drawable.skin_btn_key_l_day
    "key_m" -> if (night) R.drawable.skin_btn_key_m_night else R.drawable.skin_btn_key_m_day
    "key_r" -> if (night) R.drawable.skin_btn_key_r_night else R.drawable.skin_btn_key_r_day
    "btn_glow_l" -> if (night) R.drawable.skin_btn_glow_l_night else R.drawable.skin_btn_glow_l_day
    "btn_glow_m" -> if (night) R.drawable.skin_btn_glow_m_night else R.drawable.skin_btn_glow_m_day
    "btn_glow_r" -> if (night) R.drawable.skin_btn_glow_r_night else R.drawable.skin_btn_glow_r_day
    else -> 0
}

internal fun chipInk(night: Boolean, selected: Boolean): Color = when {
    selected && night -> Color(0xFFFFF4E4)
    selected -> Color(0xFF251F1A)
    night -> Color(0xFF9C958C)
    else -> Color(0xFF7B7066)
}

/** 弹簧：ζ=0.78 / stiffness=320，可中断。 */
private val CHIP_SPRING = spring(dampingRatio = 0.78f, stiffness = 320f, visibilityThreshold = 0.001f)

/**
 * [DvChip 暗舱键列 A] 分段互斥组：整组共用一个 Bay 底座，
 * 选中 Plate + Glow 滑片按弹簧跟随，滑过 45% 切换字色/字重；不因发光改变测量宽高。
 */
@Composable
fun DvChipGroup(
    items: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    dots: Set<Int> = emptySet(),
) {
    val night = DvTheme.night.value
    val reduce = Motion.reduce
    val n = items.size.coerceAtLeast(1)
    val count = selected.coerceIn(0, n - 1)
    val scope = rememberCoroutineScope()
    val slide = remember { Animatable(count.toFloat()) }
    var pressedIdx by remember { mutableStateOf(-1) }
    val pulse = remember { Animatable(0f) }

    LaunchedEffect(count) {
        if (reduce) slide.snapTo(count.toFloat())
        else slide.animateTo(count.toFloat(), CHIP_SPRING, initialVelocity = slide.velocity)
    }

    val bayL = rememberProgressBitmap(chipRes("bay_l", night))
    val bayM = rememberProgressBitmap(chipRes("bay_m", night))
    val bayR = rememberProgressBitmap(chipRes("bay_r", night))
    val plateL = rememberProgressBitmap(chipRes("plate_l", night))
    val plateM = rememberProgressBitmap(chipRes("plate_m", night))
    val plateR = rememberProgressBitmap(chipRes("plate_r", night))
    val glowL = rememberProgressBitmap(chipRes("glow_l", night))
    val glowM = rememberProgressBitmap(chipRes("glow_m", night))
    val glowR = rememberProgressBitmap(chipRes("glow_r", night))
    val dotBmp = rememberProgressBitmap(chipRes("dot", night))

    val d = androidx.compose.ui.platform.LocalDensity.current
    BoxWithConstraints(modifier.height(36.dp)) {
        val wPx = with(d) { maxWidth.toPx() }
        val gap = with(d) { 4.dp.toPx() }
        val pad = with(d) { 4.dp.toPx() }
        val slotW = ((wPx - 2f * pad - (n - 1) * gap) / n).coerceAtLeast(1f)
        val step = slotW + gap

        // 1 整组 Bay 底座（36dp）
        ThreeSlice(bayL, bayM, bayR, 20.dp, Modifier.matchParentSize())

        // 2 Glow（44dp，外扩 8dp）与 Plate（28dp，槽内 y=4dp），1:1 跟随滑片
        val slideX = pad + slide.value * step
        Box(
            Modifier.offset(x = with(d) { (slideX - 8.dp.toPx()).toDp() }, y = (-4).dp)
                .size(with(d) { (slotW + 16.dp.toPx()).toDp() }, 44.dp)
        ) {
            ThreeSlice(glowL, glowM, glowR, 22.dp, Modifier.matchParentSize(),
                alpha = (1f + 0.12f * pulse.value).coerceIn(0f, 1f))
        }
        Box(
            Modifier.offset(x = with(d) { slideX.toDp() }, y = 4.dp)
                .size(with(d) { slotW.toDp() }, 28.dp)
        ) {
            ThreeSlice(plateL, plateM, plateR, 18.dp, Modifier.matchParentSize())
        }

        // 3 文字与琥珀点（整体在槽内居中）
        for (i in 0 until n) {
            val isSel = abs(slide.value - i) < 0.45f
            Box(
                Modifier.offset(x = with(d) { (pad + i * step).toDp() }, y = 0.dp)
                    .size(with(d) { slotW.toDp() }, 36.dp)
                    .graphicsLayer { scaleY = if (pressedIdx == i) 0.97f else 1f }
                    .iosTap(pressScale = 1f, pressDim = 1f, haptic = true,
                        onPressedChange = { pressedIdx = if (it) i else -1 }) {
                        if (i == count && !reduce) {
                            scope.launch {
                                pulse.snapTo(0f)
                                pulse.animateTo(1f, tween(110, easing = LinearEasing))
                                pulse.animateTo(0f, tween(110, easing = FastOutSlowInEasing))
                            }
                        } else onSelect(i)
                    },
                contentAlignment = Alignment.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(items[i], color = chipInk(night, isSel),
                        fontSize = 13.sp,
                        fontWeight = if (isSel) FontWeight.Medium else FontWeight.Normal,
                        maxLines = 1)
                    if (i in dots) {
                        Spacer(Modifier.width(2.dp))
                        Image(dotBmp, contentDescription = null,
                            modifier = Modifier.size(8.dp), contentScale = ContentScale.Fit)
                    }
                }
            }
        }
    }
}

/**
 * [DvChip 暗舱键列 C] 独立描边动作按钮：Key 44dp + Glow 60dp（外扩 8dp），
 * 文字 14sp Medium，按下 0.97 弹簧回弹，禁用态整键 alpha 0.45 且无 glow。
 */
@Composable
fun DvActionKey(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    desc: String? = null,
    dot: Boolean = false,
    dotActive: Boolean = false,
) {
    val night = DvTheme.night.value
    val reduce = Motion.reduce
    val measurer = androidx.compose.ui.text.rememberTextMeasurer()
    val tw = measurer.measure(
        androidx.compose.ui.text.AnnotatedString(label),
        androidx.compose.ui.text.TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Medium),
    ).size.width
    val d = androidx.compose.ui.platform.LocalDensity.current
    val keyW = with(d) { (tw + 32.dp.toPx()).toDp() }.coerceAtLeast(96.dp)

    val keyL = rememberProgressBitmap(chipRes("key_l", night))
    val keyM = rememberProgressBitmap(chipRes("key_m", night))
    val keyR = rememberProgressBitmap(chipRes("key_r", night))
    val glowL = rememberProgressBitmap(chipRes("btn_glow_l", night))
    val glowM = rememberProgressBitmap(chipRes("btn_glow_m", night))
    val glowR = rememberProgressBitmap(chipRes("btn_glow_r", night))

    var pressed by remember { mutableStateOf(false) }
    val press by androidx.compose.animation.core.animateFloatAsState(
        if (pressed) 0.97f else 1f,
        if (pressed) tween(90) else CHIP_SPRING,
        label = "actionKeyPress",
    )
    Box(
        modifier.size(keyW, 44.dp)
            .graphicsLayer {
                alpha = if (enabled) 1f else 0.45f
                scaleX = if (reduce) 1f else press
                scaleY = if (reduce) 1f else press
            }
            .semantics { if (desc != null) contentDescription = desc }
            .iosTap(enabled = enabled, pressScale = 1f, pressDim = 1f, haptic = true,
                onPressedChange = { pressed = it }, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        if (enabled) {
            Box(Modifier.offset(x = (-8).dp, y = (-8).dp).size(keyW + 16.dp, 60.dp)) {
                ThreeSlice(glowL, glowM, glowR, 28.dp, Modifier.matchParentSize(),
                    alpha = if (night) 0.55f else 0.32f)
            }
        }
        ThreeSlice(keyL, keyM, keyR, 22.dp, Modifier.matchParentSize())
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (dot) {
                Box(Modifier.size(4.dp).clip(androidx.compose.foundation.shape.CircleShape)
                    .background(if (dotActive) chipInk(night, true) else Color(0xFF9C958C)))
                Spacer(Modifier.width(4.dp))
            }
            Text(label, color = if (night) Color(0xFFFFF4E4) else Color(0xFF2A231D),
                fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1)
        }
    }
}
