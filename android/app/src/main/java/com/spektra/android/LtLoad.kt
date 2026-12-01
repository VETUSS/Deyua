package com.spektra.android

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import androidx.annotation.RequiresApi
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * 观片台的全像素解码（r148.7）。
 *
 * 之前观片台走的是 [loadScaled] → `ContentResolver.loadThumbnail`，单张最长边只给
 * 1200、片条每格 900。那是"缩略图"的尺寸：屏幕上按 0.86 的灯箱宽摆一张 4000 px
 * 的成片，等于一上来就先烂掉七成；再放大一点就全是方块。观片台的全部意义就是
 * **贴着看细节**，用缩略图去看是自相矛盾的。
 *
 * 这里换成"不降采样"：
 *  · 原图最长边 ≤ [FULL_EDGE]（4096）时**一个像素都不缩**，直接按原尺寸解；
 *  · 更大的图才缩到 4096。上限不是拍脑袋：绝大多数 GPU 的纹理边长上限就是
 *    4096，超过它的位图上传时会要么被驱动拒绝、要么被静默截断（画出来一块花屏）。
 *    Deyva 自己的成片最大 4032，正好在这条线以内。
 *
 * 走 [ImageDecoder]（API 28+）而不是 BitmapFactory，有两个原因：它会按 EXIF 方向
 * 直接解正（BitmapFactory 要自己转会多一张位图），且能给出解码前的原始尺寸。
 * **必须是软件位图**：齿孔检测要 `getPixels`，硬件位图读不出像素。
 */
internal object LtLoad {

    /** 全像素上限：GPU 纹理边长。见类注释。 */
    const val FULL_EDGE = 4096

    fun decode(ctx: Context, uri: Uri, maxEdge: Int): Bitmap? = runCatching {
        if (Build.VERSION.SDK_INT >= 28) viaDecoder(ctx, uri, maxEdge)
        else viaFactory(ctx, uri, maxEdge)
    }.onFailure {
        Diagnostics.log("lighttable", "解码失败 ${uri.lastPathSegment}: ${it.message}")
    }.getOrNull()

    @RequiresApi(28)
    private fun viaDecoder(ctx: Context, uri: Uri, maxEdge: Int): Bitmap {
        val src = ImageDecoder.createSource(ctx.contentResolver, uri)
        return ImageDecoder.decodeBitmap(src) { d, info, _ ->
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            d.isMutableRequired = false
            val w = info.size.width
            val h = info.size.height
            val longest = max(w, h)
            if (longest > maxEdge) {
                val k = maxEdge.toFloat() / longest
                d.setTargetSize(
                    (w * k).roundToInt().coerceAtLeast(1),
                    (h * k).roundToInt().coerceAtLeast(1),
                )
            } else {
                // 原尺寸：不传 setTargetSize 就等于"不缩放"
                d.setTargetSize(w, h)
            }
        }
    }

    private fun viaFactory(ctx: Context, uri: Uri, maxEdge: Int): Bitmap {
        val cr = ctx.contentResolver
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
            ?: error("打不开")
        var s = 1
        while (max(opts.outWidth, opts.outHeight) / (s * 2) >= maxEdge) s *= 2
        val o = BitmapFactory.Options().apply {
            inSampleSize = s
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        return cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, o) }
            ?: error("解码为空")
    }
}
