package com.spektra.android

import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * r171.9.96 · 温润半拟物材质系统（Warm Tactile Instrument）。
 *
 * 用户定调：「介于完全拟物与现代之间」「所有界面、所有按钮、所有推拉杆都要有质感，
 * 但不要搞土」「色调要温暖，不要黑白极简」。
 *
 * v94 把材质削成「一束光、零纹理」→ 按钮塌成平色块；v95 补了暖度但厚度仍不够。
 * v93 的五层五金（横纹 / 滚花 / 玻璃雾 / 同心刻环）则过拟物、显土。
 *
 * 这一版取中间路线，**两层光**，不做任何纹理与重复装饰：
 *  1. **有厚度的暖基底**：柔和垂直光弧（顶亮 5% → 底沉 4%），像模压胶木与
 *     阳极氧化金属，不是塑料高光，也不是平涂色块。
 *  2. **双向 1px 实边**：上缘暖白受光、下缘暖褐沉影；按下时受光翻转，
 *     这是「键被按下去」唯一需要的物理线索。
 *
 * r171.9.97 删掉「轻内沿」这一圈内缩描边：它在外缘之内再画一道框，让每枚
 * 按钮读成双层嵌套的小方块（用户明确不要这种重复添加）。顶栏图标同理回归裸图标。
 *
 * 游标从 v94 的 3dp 细线升为**黄铜滑块**（约 10×17dp 的柔和倒角铜块 +
 * 中央琥珀刻线），比 v93 的滚花豆干净现代，比一根线更有实体与手感。
 *
 * 全部函数签名与 r171.9.93 兼容，各组件原位接入，不改布局与尺寸。
 */
object Mate {
    val night get() = DvTheme.night.value

    /** 顶缘受光：夜色一线钨丝暖白，日光一道柔白纸缘光。 */
    val bevelLight: Color get() = if (night) Color(0xFFFFE6BF).copy(alpha = 0.30f)
                                  else Color(0xFFFFF8EB).copy(alpha = 0.92f)
    /** 底缘沉影：夜色压进暖炭，日光落到暖褐。 */
    val bevelDark: Color get() = if (night) Color(0xFF0A0502).copy(alpha = 0.58f)
                                 else Color(0xFF6B4726).copy(alpha = 0.20f)
    /** 内沿受光 / 内影：极轻，只交代厚度。 */
    val innerLight: Color get() = if (night) Color(0xFFFFE6BF).copy(alpha = 0.09f)
                                  else Color(0xFFFFF8EB).copy(alpha = 0.65f)
    val innerDark: Color get() = if (night) Color(0xFF0A0502).copy(alpha = 0.30f)
                                 else Color(0xFF6B4726).copy(alpha = 0.09f)
    /** 顶部柔弧光，不是玻璃雾。 */
    val glaze: Color get() = if (night) Color(0xFFFFE6BF).copy(alpha = 0.065f)
                             else Color(0xFFFFF8EB).copy(alpha = 0.16f)
    val engrave: Color get() = if (night) Color(0xFF0A0502).copy(alpha = 0.55f)
                               else Color(0xFF6B4726).copy(alpha = 0.18f)
    val tick: Color get() = if (night) Color(0xFFFFE6BF).copy(alpha = 0.10f)
                            else Color(0xFF6B4726).copy(alpha = 0.07f)

    /** 暗房安全灯琥珀：标「当前」与主操作。 */
    val amberTop: Color get() = Dv.accent
    val amberMid: Color get() = Dv.accent
    val amberBot: Color get() = Dv.accent

    /** 黄铜滑块：三段暖铜受光，非五金滚花。 */
    val knobTop: Color get() = if (night) Color(0xFFF6DCA8) else Color(0xFFF0C886)
    val knobMid: Color get() = if (night) Color(0xFFD9A85F) else Color(0xFFC68B40)
    val knobBot: Color get() = if (night) Color(0xFF9A682E) else Color(0xFF8F5A22)
    val knobEdge: Color get() = if (night) Color(0xFFFFEBD0).copy(alpha = 0.55f)
                                else Color(0xFF5A3618).copy(alpha = 0.34f)

    /** 凹槽导轨：比面板沉一档的暖炭 / 暖纸，上沿内影、下沿受光。 */
    val railFill: Color get() = if (night) Color(0xFF120C08) else Color(0xFFE3D1B6)
    val railShadow: Color get() = if (night) Color(0xFF050201).copy(alpha = 0.62f)
                                  else Color(0xFF6B4726).copy(alpha = 0.19f)
    val railLip: Color get() = if (night) Color(0xFFFFE6BF).copy(alpha = 0.14f)
                               else Color(0xFFFFF8EB).copy(alpha = 0.75f)
    val railEnd: Color get() = if (night) Color(0xFFE2BA82).copy(alpha = 0.34f)
                               else Color(0xFF6E4620).copy(alpha = 0.30f)

    /** 主按钮：安全灯琥珀实底，字走 Dv.accentInk（AA 7.6:1）。 */
    val primaryFill: Color get() = if (night) Color(0xFFE8A447) else Color(0xFFDF9A36)
    val primaryRim: Color get() = if (night) Color(0xFFFFE2B0).copy(alpha = 0.65f)
                                  else Color(0xFFFFF3DC).copy(alpha = 0.80f)

    // ==================================================================
    // 器材拟物派 · 五个材质层 token（改版规格 §3.2 + 第 0 轮裁定 B9）
    // 全部随 DvTheme.blend 在 300ms 内连续插值，夜=1、日=0。
    // ==================================================================
    /** 顶缘高光（1px 内描）：夜 rgba(255,241,214,0.10) / 日 rgba(255,255,255,0.85) */
    val edgeHi: Color get() = lerp(
        Color(0xFFFFFFFF).copy(alpha = 0.85f),
        Color(0xFFFFF1D6).copy(alpha = 0.10f),
        DvTheme.blend.value,
    )
    /** 底缘压暗（1px 内描）：夜 rgba(0,0,0,0.35) / 日 rgba(0,0,0,0.10) */
    val edgeLo: Color get() = lerp(
        Color(0xFF000000).copy(alpha = 0.10f),
        Color(0xFF000000).copy(alpha = 0.35f),
        DvTheme.blend.value,
    )
    /** 面板主面渐变（180° 线性，顶→底）：夜 #211913→#1B140F / 日 #FBF3E6→#F6EDDD */
    val panelGrad: List<Color> get() = listOf(
        lerp(Color(0xFFFBF3E6), Color(0xFF211913), DvTheme.blend.value),
        lerp(Color(0xFFF6EDDD), Color(0xFF1B140F), DvTheme.blend.value),
    )
    /** 静态单色颗粒强度：夜 0.045 / 日 0.028（裁定 B9 目标值） */
    val grainSigma: Float get() = 0.028f + (0.045f - 0.028f) * DvTheme.blend.value
    /** 颗粒粒径（FP_GRAIN_SHADER 的 uScale）：1.8，夜/日一致 */
    const val GRAIN_SCALE: Float = 1.8f
    /** 强调键径向亮度梯度：#F2B75E → #E9A444 → #C8842E */
    val amberKeyGrad: List<Color> = listOf(
        Color(0xFFF2B75E), Color(0xFFE9A444), Color(0xFFC8842E),
    )
}

private fun shade(base: Color, toward: Color, amount: Float): Color = lerp(base, toward, amount)
internal fun lift(base: Color, amount: Float): Color = shade(base, Color(0xFFFFF3DF), amount)
internal fun sink(base: Color, amount: Float): Color = shade(base, Color(0xFF140A03), amount)

/**
 * 温润半拟物面：按钮、胶囊、方格、卡片通用。
 *
 * 两层：① 柔和垂直光弧基底 + 顶部柔弧光 ② 双向 1px 外缘（无内沿重框）。
 * 按下时基底沉 7%，外缘受光翻转。
 */
fun Modifier.instrumentSurface(
    radius: Dp,
    base: Color,
    pressed: Boolean = false,
    elevated: Boolean = false,
    grain: Boolean = true,
    rim: Color? = null,
): Modifier = this
    .clip(androidx.compose.foundation.shape.RoundedCornerShape(radius))
    .drawBehind {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@drawBehind
        val r = CornerRadius(radius.toPx().coerceAtMost(minOf(w, h) / 2f))
        val sz = Size(w, h)
        val px = 1.dp.toPx()
        val sheen = if (elevated) 1.45f else 1f

        // ① 有厚度的暖基底
        drawRoundRect(
            brush = Brush.verticalGradient(
                0f to (if (pressed) sink(base, 0.08f) else lift(base, 0.055f * sheen)),
                0.42f to base,
                1f to (if (pressed) lift(base, 0.015f) else sink(base, 0.048f * sheen)),
            ),
            topLeft = Offset.Zero, size = sz, cornerRadius = r,
        )
        // ② 顶部柔弧光（只在上 38% 内，不给整块面罩玻璃雾）
        if (!pressed) {
            drawRoundRect(
                brush = Brush.verticalGradient(
                    0f to Mate.glaze.copy(alpha = Mate.glaze.alpha * sheen),
                    1f to Color.Transparent,
                    endY = h * 0.38f,
                ),
                topLeft = Offset.Zero, size = sz, cornerRadius = r,
            )
        }
        // ③ 双向外缘：上亮下暗，按下翻转
        val top = rim ?: (if (pressed) Mate.bevelDark else Mate.bevelLight)
        val bottom = rim ?: (if (pressed) Mate.bevelLight else Mate.bevelDark)
        drawRoundRect(
            brush = Brush.verticalGradient(0f to top, 0.38f to Color.Transparent, 1f to bottom),
            topLeft = Offset(px * 0.5f, px * 0.5f),
            size = Size(w - px, h - px),
            cornerRadius = r,
            style = Stroke(width = px),
        )
    }

/**
 * 叠加层：不覆盖底色，只补双向外缘与轻内沿。
 * 供已有自定义底色的按钮原位接入。
 */
fun Modifier.machinedOverlay(
    radius: Dp,
    pressed: Boolean = false,
    grain: Boolean = true,
): Modifier = this.drawBehind {
    val w = size.width
    val h = size.height
    if (w <= 0f || h <= 0f) return@drawBehind
    val px = 1.dp.toPx()
    val r = CornerRadius(radius.toPx().coerceAtMost(minOf(w, h) / 2f))
    val top = if (pressed) Mate.bevelDark else Mate.bevelLight
    val bottom = if (pressed) Mate.bevelLight else Mate.bevelDark
    drawRoundRect(
        brush = Brush.verticalGradient(0f to top, 0.34f to Color.Transparent, 1f to bottom),
        topLeft = Offset(px * 0.5f, px * 0.5f),
        size = Size(w - px, h - px),
        cornerRadius = r,
        style = Stroke(width = px),
    )
}

/** 琥珀主按钮：釉面弧光 + 顶缘暖白高光 + 底缘深焙沉影，按压沉入。 */
fun Modifier.amberGlaze(radius: Dp, pressed: Boolean = false): Modifier = this
    .clip(androidx.compose.foundation.shape.RoundedCornerShape(radius))
    .drawBehind {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@drawBehind
        val r = CornerRadius(radius.toPx().coerceAtMost(minOf(w, h) / 2f))
        val px = 1.dp.toPx()
        val base = if (pressed) sink(Mate.primaryFill, 0.09f) else Mate.primaryFill
        drawRoundRect(
            brush = Brush.verticalGradient(
                0f to lift(base, 0.13f),
                0.45f to base,
                1f to sink(base, 0.11f),
            ),
            topLeft = Offset.Zero, size = Size(w, h), cornerRadius = r,
        )
        drawRoundRect(
            brush = Brush.verticalGradient(
                0f to Mate.glaze.copy(alpha = 0.22f),
                1f to Color.Transparent,
                endY = h * 0.45f,
            ),
            topLeft = Offset.Zero, size = Size(w, h), cornerRadius = r,
        )
        drawRoundRect(
            brush = Brush.verticalGradient(
                0f to (if (pressed) Mate.primaryRim.copy(alpha = 0.40f) else Mate.primaryRim),
                0.4f to Color.Transparent,
                1f to Color(0xFF3B1F08).copy(alpha = if (Mate.night) 0.42f else 0.28f),
            ),
            topLeft = Offset(px * 0.5f, px * 0.5f),
            size = Size(w - px, h - px),
            cornerRadius = r,
            style = Stroke(width = px),
        )
    }

/** 凹槽面：上沿内影、下沿受光、底部柔弧，与凸起面受光方向相反。 */
fun Modifier.instrumentWell(
    radius: Dp,
    base: Color = Mate.railFill,
    depth: Float = 0.14f,
): Modifier = this
    .clip(androidx.compose.foundation.shape.RoundedCornerShape(radius))
    .drawBehind {
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@drawBehind
        val r = CornerRadius(radius.toPx().coerceAtMost(minOf(w, h) / 2f))
        val sz = Size(w, h)
        val px = 1.dp.toPx()
        drawRoundRect(base, topLeft = Offset.Zero, size = sz, cornerRadius = r)
        drawRoundRect(
            brush = Brush.verticalGradient(
                0f to Color(0xFF0A0502).copy(alpha = depth * 1.1f),
                0.48f to Color.Transparent,
                // [r171.9.97] 底缘只留极轻的受光，不再铺成一条像「倒影」的亮带
                1f to Mate.railLip.copy(alpha = 0.10f),
            ),
            topLeft = Offset.Zero, size = sz, cornerRadius = r,
        )
        drawRoundRect(
            brush = Brush.verticalGradient(
                0f to Mate.railShadow,
                0.42f to Color.Transparent,
                1f to Mate.railLip.copy(alpha = 0.38f),
            ),
            topLeft = Offset(px * 0.5f, px * 0.5f),
            size = Size(w - px, h - px),
            cornerRadius = r,
            style = Stroke(width = px),
        )
    }

/** 圆角矩形图标键：与顶栏胶囊同语汇，替代 v93 的同心圆盘。 */
fun Modifier.machinedKey(
    radius: Dp,
    base: Color,
    pressed: Boolean = false,
    ring: Boolean = true,
): Modifier = this.clip(androidx.compose.foundation.shape.RoundedCornerShape(radius)).drawBehind {
    val w = size.width
    val h = size.height
    if (w <= 0f || h <= 0f) return@drawBehind
    val px = 1.dp.toPx()
    val r = CornerRadius(radius.toPx().coerceAtMost(minOf(w, h) / 2f))
    val sz = Size(w, h)
    drawRoundRect(
        brush = Brush.verticalGradient(
            0f to (if (pressed) sink(base, 0.09f) else lift(base, 0.065f)),
            0.45f to base,
            1f to (if (pressed) lift(base, 0.02f) else sink(base, 0.055f)),
        ),
        topLeft = Offset.Zero, size = sz, cornerRadius = r,
    )
    if (!pressed) {
        drawRoundRect(
            brush = Brush.verticalGradient(0f to Mate.glaze, 1f to Color.Transparent, endY = h * 0.40f),
            topLeft = Offset.Zero, size = sz, cornerRadius = r,
        )
    }
    if (ring) {
        drawRoundRect(
            brush = Brush.verticalGradient(
                0f to (if (pressed) Mate.bevelDark else Mate.bevelLight),
                0.4f to Color.Transparent,
                1f to (if (pressed) Mate.bevelLight else Mate.bevelDark),
            ),
            topLeft = Offset(px * 0.5f, px * 0.5f),
            size = Size(w - px, h - px),
            cornerRadius = r,
            style = Stroke(width = px),
        )
    }
}

/** 圆形图标键：保留兼容，仅在确需圆形的地方使用。 */
fun Modifier.machinedDisc(
    base: Color,
    pressed: Boolean = false,
    ring: Boolean = true,
): Modifier = this.clip(androidx.compose.foundation.shape.CircleShape).drawBehind {
    val s = size.minDimension
    if (s <= 0f) return@drawBehind
    val px = 1.dp.toPx()
    val c = center
    drawCircle(
        brush = Brush.verticalGradient(
            0f to (if (pressed) sink(base, 0.07f) else lift(base, 0.055f)),
            1f to (if (pressed) lift(base, 0.015f) else sink(base, 0.05f)),
        ),
        radius = s / 2f, center = c,
    )
    if (ring) {
        drawCircle(
            brush = Brush.verticalGradient(
                0f to (if (pressed) Mate.bevelDark else Mate.bevelLight),
                1f to (if (pressed) Mate.bevelLight else Mate.bevelDark),
            ),
            radius = s / 2f - px * 0.5f, center = c,
            style = Stroke(width = px),
        )
    }
}

/**
 * 黄铜滑块游标：TickerSlider / CamRuler 共用。
 *
 * 约 10×17dp 的柔和倒角铜块，三段暖铜受光 + 顶缘高光 + 中央琥珀刻线，
 * 有实体手感但不做滚花齿与五色五金渐变。
 */
fun DrawScope.drawKnurledThumb(
    cx: Float,
    cy: Float,
    width: Float,
    height: Float,
    dragging: Boolean = false,
    glow: Float = 0f,
) {
    val barW = (minOf(width, height) * 0.64f).coerceIn(7.dp.toPx(), 12.dp.toPx())
    val barH = height * 1.08f
    val tl = Offset(cx - barW / 2f, cy - barH / 2f)
    val r = CornerRadius((barW * 0.30f).coerceAtMost(3.2.dp.toPx()))
    val px = 1.dp.toPx()

    if (glow > 0.01f || dragging) {
        val a = (0.08f + 0.12f * glow.coerceIn(0f, 1f))
        drawRoundRect(
            Dv.accent.copy(alpha = a),
            topLeft = Offset(tl.x - 2.dp.toPx(), tl.y - 2.dp.toPx()),
            size = Size(barW + 4.dp.toPx(), barH + 4.dp.toPx()),
            cornerRadius = CornerRadius(r.x + 2.dp.toPx()),
        )
    }
    drawRoundRect(
        brush = Brush.verticalGradient(
            0f to Mate.knobTop,
            0.42f to Mate.knobMid,
            1f to Mate.knobBot,
        ),
        topLeft = tl, size = Size(barW, barH), cornerRadius = r,
    )
    // 顶缘一道受光、底缘一道沉影，给滑块实体厚度
    drawRoundRect(
        brush = Brush.verticalGradient(
            0f to Mate.knobEdge,
            0.45f to Color.Transparent,
            1f to Color(0xFF2A1405).copy(alpha = 0.45f),
        ),
        topLeft = Offset(tl.x + px * 0.4f, tl.y + px * 0.4f),
        size = Size(barW - px * 0.8f, barH - px * 0.8f),
        cornerRadius = r, style = Stroke(width = px),
    )
    // 中央刻线：唯一一处安全灯琥珀，读准当前值
    drawLine(
        Dv.accent,
        Offset(cx, cy - barH * 0.34f), Offset(cx, cy + barH * 0.34f),
        strokeWidth = 1.15.dp.toPx(), cap = StrokeCap.Round,
    )
}

/** 导轨端帽：1px 极细刻线，交代行程起止。 */
fun DrawScope.drawRailEndCap(x: Float, cy: Float, h: Float) {
    drawLine(
        Mate.railEnd,
        Offset(x, cy - h * 0.85f), Offset(x, cy + h * 0.85f),
        strokeWidth = 1.dp.toPx(), cap = StrokeCap.Round,
    )
}

/** 刻印微标：保留兼容，极轻一道发丝刻线。 */
fun DrawScope.drawEngravedNotch(cx: Float, y: Float, halfW: Float, alpha: Float = 0.35f) {
    drawLine(
        Mate.bevelDark.copy(alpha = alpha),
        Offset(cx - halfW, y), Offset(cx + halfW, y),
        strokeWidth = 0.6.dp.toPx(), cap = StrokeCap.Round,
    )
}
