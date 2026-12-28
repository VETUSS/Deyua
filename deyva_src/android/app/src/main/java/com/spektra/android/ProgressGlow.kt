package com.spektra.android

import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

/** 组合期预加载进度条素材为 ImageBitmap，Canvas.draw 内不解码。 */
@Composable
internal fun rememberProgressBitmap(resId: Int): ImageBitmap {
    val ctx = LocalContext.current
    return remember(resId) {
        BitmapFactory.decodeResource(ctx.resources, resId).asImageBitmap()
    }
}

private fun smoothstep(a: Float, b: Float, x: Float): Float {
    val t = ((x - a) / (b - a)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

/** 3-slice 横向拉伸：只拉中间 tile，高度不缩放；宽 < 2×cap 时左右 cap 各取半宽裁切。 */
@Composable
internal fun ThreeSlice(
    l: ImageBitmap, m: ImageBitmap, r: ImageBitmap,
    capDp: androidx.compose.ui.unit.Dp,
    modifier: Modifier,
    alpha: Float = 1f,
) {
    val d = LocalDensity.current
    Canvas(modifier) {
        val w = size.width
        val h = size.height.roundToInt().coerceAtLeast(1)
        val cap = with(d) { capDp.toPx() }
        val mid = w - 2f * cap
        val q = FilterQuality.High
        if (mid <= 0f) {
            val half = (w / 2f).roundToInt().coerceAtLeast(1)
            drawImage(l,
                srcOffset = IntOffset.Zero, srcSize = IntSize(l.width / 2, l.height),
                dstOffset = IntOffset.Zero, dstSize = IntSize(half, h),
                alpha = alpha, filterQuality = q)
            drawImage(r,
                srcOffset = IntOffset(r.width / 2, 0), srcSize = IntSize(r.width / 2, r.height),
                dstOffset = IntOffset(half, 0), dstSize = IntSize(half, h),
                alpha = alpha, filterQuality = q)
        } else {
            val capI = cap.roundToInt()
            val midI = mid.roundToInt().coerceAtLeast(1)
            drawImage(l,
                srcOffset = IntOffset.Zero, srcSize = IntSize(l.width, l.height),
                dstOffset = IntOffset.Zero, dstSize = IntSize(capI, h),
                alpha = alpha, filterQuality = q)
            drawImage(m,
                srcOffset = IntOffset.Zero, srcSize = IntSize(m.width, m.height),
                dstOffset = IntOffset(capI, 0), dstSize = IntSize(midI, h),
                alpha = alpha, filterQuality = q)
            drawImage(r,
                srcOffset = IntOffset.Zero, srcSize = IntSize(r.width, r.height),
                dstOffset = IntOffset((cap + mid).roundToInt(), 0), dstSize = IntSize(capI, h),
                alpha = alpha, filterQuality = q)
        }
    }
}

/**
 * [导出进度条 · 辉光管 v2] 一条暗槽 + 发光灯带 + 头部光斑，36dp 高，3-slice 无接缝。
 *
 * 顺序固定 track → fill → head；无玻璃罩、无描边、无额外 glow/shader/tint。
 * 呼吸：fill alpha = 0.96 + 0.04×sin(2π·2.4t)，头部 1±0.03，reduceMotion 下完全静止。
 */
@Composable
fun DeyvaNixieProgress(progress: Float, modifier: Modifier = Modifier) {
    val night = DvTheme.night.value
    val reduce = Motion.reduce
    val trackL = rememberProgressBitmap(if (night) R.drawable.skin_progress_track_l_night else R.drawable.skin_progress_track_l_day)
    val trackM = rememberProgressBitmap(if (night) R.drawable.skin_progress_track_m_night else R.drawable.skin_progress_track_m_day)
    val trackR = rememberProgressBitmap(if (night) R.drawable.skin_progress_track_r_night else R.drawable.skin_progress_track_r_day)
    val fillL = rememberProgressBitmap(if (night) R.drawable.skin_progress_fill_l_night else R.drawable.skin_progress_fill_l_day)
    val fillM = rememberProgressBitmap(if (night) R.drawable.skin_progress_fill_m_night else R.drawable.skin_progress_fill_m_day)
    val fillR = rememberProgressBitmap(if (night) R.drawable.skin_progress_fill_r_night else R.drawable.skin_progress_fill_r_day)
    val headRes = if (night) R.drawable.skin_progress_head_night else R.drawable.skin_progress_head_day

    var t by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(reduce) {
        if (!reduce) while (true) { withFrameNanos { t = it / 1_000_000_000f } }
    }
    val breathe = if (reduce) 1f else 0.96f + 0.04f * sin(2f * PI.toFloat() * 2.4f * t)
    val headScale = if (reduce) 1f else 1f + 0.03f * sin(2f * PI.toFloat() * 1.7f * t + 0.8f)
    val p = progress.coerceIn(0f, 1f)
    val headAlpha = smoothstep(0f, 0.05f, p) * (1f - smoothstep(0.93f, 1f, p))
    val d = LocalDensity.current

    BoxWithConstraints(modifier.height(36.dp).fillMaxWidth()) {
        val wPx = with(d) { maxWidth.toPx() }
        // 1 暗槽
        ThreeSlice(trackL, trackM, trackR, 14.dp, Modifier.matchParentSize())
        if (p > 0.001f) {
            // 2 灯带：fw = max(2dp, progress × W)
            val fw = with(d) { (p * wPx).toDp().coerceAtLeast(2.dp) }
            ThreeSlice(fillL, fillM, fillR, 16.dp, Modifier.size(fw, 36.dp), alpha = breathe)
            // 3 头部光斑：中心 x = clamp(progress × W, 3dp, W-3dp)，中心 y = 18dp
            if (headAlpha > 0.01f) {
                val cx = (p * wPx).coerceIn(with(d) { 3.dp.toPx() }, (wPx - with(d) { 3.dp.toPx() }).coerceAtLeast(1f))
                val xDp = with(d) { (cx - 14.dp.toPx()).toDp() }
                Image(painterResource(headRes), contentDescription = null,
                    modifier = Modifier.align(Alignment.TopStart).offset(x = xDp, y = 4.dp)
                        .size(28.dp)
                        .graphicsLayer {
                            alpha = headAlpha
                            scaleX = headScale
                            scaleY = headScale
                        },
                    contentScale = ContentScale.FillBounds)
            }
        }
    }
}
