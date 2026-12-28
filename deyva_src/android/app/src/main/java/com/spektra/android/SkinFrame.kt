package com.spektra.android

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.BlurMaskFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.pow

/**
 * 皮肤包 v2.5 §1.3 / §4.3：舞台四边立体齿孔取景框。
 *
 * 严格按规格 6 步：① 外投影 → ② 照片按 Ri 圆角裁切 → ③ 照片上四边向内渐变内阴影
 * → ④ 四条边轨 BitmapShader(REPEAT) 1:1 px 从各段起点平铺 → ⑤ 四角件 1:1 px
 * → ⑥ 框在照片之上、对焦胶囊/空态文案之下。
 *
 * 素材一律 1:1 设备像素绘制，不缩放、不 tint、不套圆角与额外阴影。
 */
@Composable
fun SprocketStageFrame(
    photoW: Dp,
    photoH: Dp,
    modifier: Modifier = Modifier,
    photo: @Composable () -> Unit,
) {
    val night = DvTheme.night.value
    val ctx = LocalContext.current
    val theme = if (night) "night" else "day"
    val T = if (night) 22.1.dp else 32.dp
    val Ri = if (night) 5.9.dp else 9.6.dp
    val Ro = if (night) 9.3.dp else 14.7.dp

    val bits = remember(theme) {
        fun b(name: String): Bitmap =
            BitmapFactory.decodeResource(ctx.resources,
                ctx.resources.getIdentifier("skin_frame_${name}_$theme", "drawable", ctx.packageName))
        FrameBits(
            top = b("top"), bottom = b("bottom"), left = b("left"), right = b("right"),
            tl = b("corner_tl"), tr = b("corner_tr"), bl = b("corner_bl"), br = b("corner_br"),
        )
    }

    Box(modifier.size(photoW + T * 2f, photoH + T * 2f)) {
        // ① 外投影 → ② 照片裁切 → ③ 内阴影 → ④⑤ 四条边轨 + 四角件，
        // 全部以照片左上角为原点在同一绘制通道内严格按序完成：
        // 阴影矩形与四边轨共用同一坐标系，四边齿孔得到均匀阴影底色且 right 轨绝不落在照片之下。
        Box(
            Modifier.offset(T, T).size(photoW, photoH)
                .drawWithContent {
                    val w = size.width; val h = size.height
                    val tPx = T.toPx()
                    val riPx = Ri.toPx()
                    // ① 外投影（画在 stage 上，只此一处允许阴影）
                    val blurPx = if (night) 10.dp.toPx() else 12.dp.toPx()
                    val dy = 4.dp.toPx()
                    val pad = blurPx
                    val shadowColor = (if (night) Color(0xFF000000) else Color(0xFF3C3024))
                        .copy(alpha = if (night) 0.43f else 0.27f).toArgb()
                    val ro = Ro.toPx()
                    drawIntoCanvas { c ->
                        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                            color = shadowColor
                            maskFilter = BlurMaskFilter(blurPx, BlurMaskFilter.Blur.NORMAL)
                        }
                        c.nativeCanvas.drawRoundRect(
                            RectF(-tPx - pad, -tPx + dy - pad,
                                w + tPx + pad, h + tPx + dy + pad), ro, ro, paint,
                        )
                    }
                    drawContent()
                    drawIntoCanvas { c ->
                        val nc = c.nativeCanvas
                        fun rail(bitmap: Bitmap, left: Float, top: Float, right: Float, bottom: Float) {
                            if (bitmap.width <= 0 || bitmap.height <= 0 || right <= left || bottom <= top) return
                            val sh = BitmapShader(bitmap, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
                            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = sh }
                            nc.save()
                            nc.translate(left, top)
                            nc.drawRect(0f, 0f, right - left, bottom - top, paint)
                            nc.restore()
                        }
                        rail(bits.top, riPx, -tPx, w - riPx, 0f)
                        rail(bits.bottom, riPx, h, w - riPx, h + tPx)
                        rail(bits.left, -tPx, riPx, 0f, h - riPx)
                        rail(bits.right, w, riPx, w + tPx, h - riPx)
                        nc.drawBitmap(bits.tl, -tPx, -tPx, null)
                        nc.drawBitmap(bits.tr, w - riPx, -tPx, null)
                        nc.drawBitmap(bits.bl, -tPx, h - riPx, null)
                        nc.drawBitmap(bits.br, w - riPx, h - riPx, null)
                    }
                },
        ) {
            Box(
                Modifier.matchParentSize()
                    .clip(androidx.compose.foundation.shape.RoundedCornerShape(Ri))
                    .drawWithContent {
                        drawContent()
                        val w = size.width; val h = size.height
                        val base = if (night) Color.Black else Color(0xFF2A2018)
                        val edgeA = if (night) 0.62f else 0.42f
                        val depth = (if (night) 16.dp else 15.5.dp).toPx()
                        val stops = (0..8).map { i ->
                            val t = i / 8f
                            base.copy(alpha = edgeA * (1f - t).pow(1.7f))
                        }
                        val d = depth.coerceAtMost(minOf(w, h) / 2f)
                        drawRect(Brush.verticalGradient(stops, 0f, d),
                            topLeft = Offset.Zero, size = Size(w, d))
                        drawRect(Brush.verticalGradient(stops.reversed(), h - d, h),
                            topLeft = Offset(0f, h - d), size = Size(w, d))
                        drawRect(Brush.horizontalGradient(stops, 0f, d),
                            topLeft = Offset.Zero, size = Size(d, h))
                        drawRect(Brush.horizontalGradient(stops.reversed(), w - d, w),
                            topLeft = Offset(w - d, 0f), size = Size(d, h))
                    },
            ) { photo() }
        }
    }
}

/**
 * [v2.9 规格 §4.2] 控制台整仓：body 同源金属底 + 只裁背景层圆角 + 顶壳透明外晕保留。
 *
 * body 1380×1440 与控制台容器（368dp = 1380px）1:1 对齐，顶 318px 与顶壳同源，
 * 向下延续光带并收束到缎面；超过 body 高度时由 tile 无缝续铺。
 * 页签行与内容列必须透明，任何矩形底色/卡片底都会破坏圆角外裁切。
 */
@Composable
fun SkinConsoleSurface(
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val night = DvTheme.night.value
    val ctx = LocalContext.current
    val tile = remember(night) {
        BitmapFactory.decodeResource(ctx.resources,
            if (night) R.drawable.skin_panel_tile_night else R.drawable.skin_panel_tile_day)
    }
    val bodyRes = if (night) R.drawable.skin_panel_body_night else R.drawable.skin_panel_body_day
    val topRes = if (night) R.drawable.skin_console_top_night else R.drawable.skin_console_top_day
    Box(modifier) {
        // ① 背景层：只在这里裁 44dp 顶角 / 26dp 底角，保证圆角外不露矩形底纹
        Box(
            Modifier.matchParentSize().clip(
                // [第 17 轮] 背景层顶角内缩 4dp，让未裁切的顶壳外晕完全盖住
                // 裁剪抗锯齿边，消除夜白边 / 日黑边的点状接缝；不改任何素材外观。
                androidx.compose.foundation.shape.RoundedCornerShape(
                    topStart = 48.dp, topEnd = 48.dp, bottomStart = 26.dp, bottomEnd = 26.dp,
                )
            ).drawBehind {
                // [第 18 轮] 先铺不透明机身底色，裁剪抗锯齿不再与黑色透明底混合
                // （日光黑点 / 夜色白点的根因），再叠同源颗粒 tile。
                val r = 48.dp.toPx()
                drawRoundRect(
                    color = if (night) Color(0xFF151517) else Color(0xFFF1EBE5),
                    size = size,
                    cornerRadius = CornerRadius(r, r),
                )
                if (tile.width > 0 && tile.height > 0) {
                    // 顶 3dp 只留与舞台同色的底色，避免颗粒 tile 的上沿在顶壳外
                    // 形成一条浅灰横线；3dp 以下由不透明顶壳覆盖，外观不变。
                    val inset = 3.dp.toPx()
                    drawRect(
                        ShaderBrush(BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)),
                        topLeft = androidx.compose.ui.geometry.Offset(0f, inset),
                        size = androidx.compose.ui.geometry.Size(size.width, size.height - inset),
                    )
                }
            },
        ) {
            Image(
                painterResource(bodyRes), contentDescription = null,
                contentScale = ContentScale.FillWidth,
                alignment = Alignment.TopCenter,
                modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth(),
            )
        }
        // ② 顶壳不裁，保留自身透明外晕
        Image(
            painterResource(topRes), contentDescription = null,
            contentScale = ContentScale.FillBounds,
            modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth().height(97.dp),
        )
        content()
    }
}

/**
 * [第 9 轮 P0-6 / §2.6] 全屏二级页与自绘弹层的整机材质承托：
 * 根底与控制台同源 skin_panel_body（顶部锚定、FillWidth 铺满，超出由 tile 同色续铺），
 * 无平色 panel / #F4EFE9，保证任意非控件区颗粒 >0 且与机身中位色差 ≤2。
 */
@Composable
fun SkinPageSurface(
    modifier: Modifier = Modifier,
    topCorner: Dp = 0.dp,
    content: @Composable BoxScope.() -> Unit,
) {
    val night = DvTheme.night.value
    val ctx = LocalContext.current
    val tile = remember(night) {
        BitmapFactory.decodeResource(ctx.resources,
            if (night) R.drawable.skin_panel_tile_night else R.drawable.skin_panel_tile_day)
    }
    val bodyRes = if (night) R.drawable.skin_panel_body_night else R.drawable.skin_panel_body_day
    val shape = androidx.compose.foundation.shape.RoundedCornerShape(
        topStart = topCorner, topEnd = topCorner, bottomStart = 0.dp, bottomEnd = 0.dp)
    Box(modifier.clip(shape)) {
        Box(Modifier.matchParentSize().drawBehind {
            if (tile.width > 0 && tile.height > 0) {
                drawRect(
                    ShaderBrush(BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)),
                    size = size,
                )
            }
        }) {
            Image(
                painterResource(bodyRes), contentDescription = null,
                contentScale = ContentScale.FillWidth,
                alignment = Alignment.TopCenter,
                modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth(),
            )
        }
        content()
    }
}

/**
 * [第 9 轮 P0-6 / §2.6.1] 60dp 同源金属页头：取 skin_panel_body 顶部 60dp，
 * 左右版心交给内容，底边 1dp track α0.55 细线，不用整条阴影或平涂 panel。
 */
@Composable
fun SkinMetalHeader(
    modifier: Modifier = Modifier,
    content: @Composable RowScope.() -> Unit,
) {
    val night = DvTheme.night.value
    val bodyRes = if (night) R.drawable.skin_panel_body_night else R.drawable.skin_panel_body_day
    Column(modifier.fillMaxWidth()) {
        Box(Modifier.fillMaxWidth().height(60.dp).clipToBounds()) {
            Image(
                painterResource(bodyRes), contentDescription = null,
                contentScale = ContentScale.FillWidth,
                alignment = Alignment.TopCenter,
                modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth(),
            )
            Row(
                Modifier.matchParentSize().padding(horizontal = Dv.Space.gutter),
                verticalAlignment = Alignment.CenterVertically,
                content = content,
            )
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Dv.track.copy(alpha = 0.55f)))
    }
}

private data class FrameBits(
    val top: Bitmap, val bottom: Bitmap, val left: Bitmap, val right: Bitmap,
    val tl: Bitmap, val tr: Bitmap, val bl: Bitmap, val br: Bitmap,
)
