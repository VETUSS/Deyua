package com.spektra.android

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Matrix
import android.graphics.Shader
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.paint
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 器材拟物派材质基建（改版规格 §3.2，第 1 轮）。
 *
 * 五个单一入口，全部引用 `res/drawable-nodpi/` 的素材包 PNG 或 §3.2 的五个
 * 材质 token（[Mate.edgeHi] / [Mate.edgeLo] / [Mate.panelGrad] /
 * [Mate.grainSigma] / [Mate.amberKeyGrad]）：
 *  - [Modifier.anodizedPanel]  夜色阳极氧化铝面板
 *  - [Modifier.enamelPanel]    日光象牙白喷砂面板
 *  - [Modifier.amberKey]       导出圆键（三态 PNG）
 *  - [Modifier.knurlHandle]    控制台滚花把手（平铺 PNG）
 *  - [Modifier.sprocketFrame]  照片齿孔边框（平铺 PNG，横上下 / 竖左右）
 *
 * 不新增 `Modifier.shadow`；半透明玻璃仍走 Theme.kt 的 ringShadow + glassBead。
 * 主题切换由 [DvTheme.blend] 在 300ms 内连续插值，面板渐变、1px 双向内缘与
 * 颗粒强度随之一同淡入，不闪、不破版。
 */

private fun Modifier.dvPanelSurface(corner: Dp, darkGrain: Boolean): Modifier = this
    .clip(androidx.compose.foundation.shape.RoundedCornerShape(corner))
    .drawBehind {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@drawBehind
        val px = 1.dp.toPx()
        val r = CornerRadius(corner.toPx().coerceAtMost(minOf(w, h) / 2f))
        val sz = Size(w, h)
        // 180° 线性主面渐变（顶 → 底）
        drawRoundRect(
            brush = Brush.verticalGradient(Mate.panelGrad),
            topLeft = Offset.Zero, size = sz, cornerRadius = r,
        )
        // 内描 1px：顶缘高光、底缘压暗
        drawRoundRect(
            brush = Brush.verticalGradient(
                0f to Mate.edgeHi,
                0.35f to Color.Transparent,
                1f to Mate.edgeLo,
            ),
            topLeft = Offset(px * 0.5f, px * 0.5f),
            size = Size(w - px, h - px),
            cornerRadius = r,
            style = Stroke(width = px),
        )
    }
    // 静态单色亮度噪点，画在内容之下；API<33 为 no-op
    .fpGrainUnder(amount = Mate.grainSigma, scale = Mate.GRAIN_SCALE, dark = darkGrain)

/** [v2.5 规格] 面板底色：全局色板已切到 v2.5，主界面控制台另铺 skin_panel_tile。 */
fun Modifier.anodizedPanel(corner: Dp = Dv.rSheet): Modifier = this
    .clip(androidx.compose.foundation.shape.RoundedCornerShape(corner))
    .background(Dv.panel)

/** [v2.5 规格] 日光面板底色。 */
fun Modifier.enamelPanel(corner: Dp = Dv.rSheet): Modifier = anodizedPanel(corner)

/** 导出圆键：v2.5 引用 skin_export_key.png（512×512 → 52dp），中心「导出」由外部叠加。 */
@Composable
fun Modifier.amberKey(
    enabled: Boolean = true,
    pressed: Boolean = false,
): Modifier {
    val painter = painterResource(R.drawable.skin_export_key)
    return this
        .graphicsLayer { alpha = if (enabled) 1f else 0.62f }
        .paint(painter, contentScale = ContentScale.Fit)
}

/** [v2.5 规格] 滚花鼓轴已烘焙进 skin_console_top，代码不再重画。 */
@Composable
fun Modifier.knurlHandle(height: Dp = 24.dp, corner: Dp = 2.dp): Modifier = this

/** [v2.5 规格] 立体齿孔框由 [SprocketStageFrame] 6 步绘制，旧平铺入口保留为空实现。 */
@Composable
fun Modifier.sprocketFrame(vertical: Boolean = false, width: Dp = 10.dp): Modifier = this

private fun tiledShader(
    bitmap: Bitmap,
    matrix: Matrix,
): Shader = BitmapShader(
    bitmap, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT,
).apply { setLocalMatrix(matrix) }
