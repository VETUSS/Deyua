package com.spektra.android

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * 几何调整（r171.9.60）—— 上游 Crop 面板的旋转 / 翻转 / 拉直 / 透视，在源图进冲洗之前做。
 *
 *  · 旋转：90° 步进（顺时针），输出尺寸随 90/270 互换；
 *  · 翻转：水平 / 垂直镜像；
 *  · 拉直：±10° 小角度旋转，按「旋转后外接框盖住画面」自动放大（裁掉四角，不露黑边）；
 *  · 透视：垂直 / 水平梯形校正（−1…+1）—— 用 `Matrix.setPolyToPoly` 把源图里的一个梯形
 *    拉伸铺满整幅。梯形永远在源图内部（窄边按 1−0.30·|v| 收缩），所以四角始终有像素，
 *    效果是「把倾斜的楼扶正」那种裁切式透视，而不是拉出一圈黑角。
 *
 * 全部恒等时返回原对象，不产生额外位图。
 */
object FotoFilmGeometry {

    fun isIdentity(cfg: FotufilmCfg): Boolean =
        cfg.geoRotate == 0 && !cfg.geoFlipH && !cfg.geoFlipV &&
            abs(cfg.geoStraighten) < 0.01f &&
            abs(cfg.geoPerspV) < 0.005f && abs(cfg.geoPerspH) < 0.005f

    fun normalizedRotation(r: Int): Int {
        val m = ((r % 360) + 360) % 360
        return when {
            m < 45 || m >= 315 -> 0
            m < 135 -> 90
            m < 225 -> 180
            else -> 270
        }
    }

    fun apply(src: Bitmap, cfg: FotufilmCfg): Bitmap {
        if (isIdentity(cfg)) return src
        var cur = src
        var owned: Bitmap? = null

        // 1) 旋转 90° 步进 + 翻转（一次矩阵完成，避免中间位图）
        val rot = normalizedRotation(cfg.geoRotate)
        if (rot != 0 || cfg.geoFlipH || cfg.geoFlipV) {
            val w = cur.width
            val h = cur.height
            val swap = rot == 90 || rot == 270
            val ow = if (swap) h else w
            val oh = if (swap) w else h
            val m = Matrix()
            // 先平移到中心，旋转/翻转，再移回目标中心
            m.postTranslate(-w / 2f, -h / 2f)
            if (rot != 0) m.postRotate(rot.toFloat())
            val sx = if (cfg.geoFlipH) -1f else 1f
            val sy = if (cfg.geoFlipV) -1f else 1f
            if (sx < 0f || sy < 0f) m.postScale(sx, sy)
            m.postTranslate(ow / 2f, oh / 2f)
            val out = Bitmap.createBitmap(ow, oh, Bitmap.Config.ARGB_8888)
            val can = Canvas(out)
            val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
            can.drawBitmap(cur, m, paint)
            if (owned != null) owned.recycle()
            owned = out
            cur = out
        }

        // 2) 拉直 ±10°：旋转 + 自动放大到盖住原画幅
        val angle = if (cfg.geoStraighten.isFinite()) cfg.geoStraighten.coerceIn(-10f, 10f) else 0f
        if (abs(angle) >= 0.01f) {
            val w = cur.width
            val h = cur.height
            val rad = Math.toRadians(angle.toDouble())
            val c = abs(cos(rad)).toFloat()
            val s = abs(sin(rad)).toFloat()
            val bw = w * c + h * s
            val bh = w * s + h * c
            val k = max(w / bw, h / bh) * 1.002f
            val m = Matrix()
            m.postTranslate(-w / 2f, -h / 2f)
            // 拉直滑块向右（正角）为顺时针，和相机水平仪一致
            m.postRotate(angle)
            m.postScale(k, k)
            m.postTranslate(w / 2f, h / 2f)
            val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val can = Canvas(out)
            can.drawBitmap(cur, m, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
            if (owned != null) owned.recycle()
            owned = out
            cur = out
        }

        // 3) 透视（垂直 / 水平梯形）
        val pv = if (cfg.geoPerspV.isFinite()) cfg.geoPerspV.coerceIn(-1f, 1f) else 0f
        val ph = if (cfg.geoPerspH.isFinite()) cfg.geoPerspH.coerceIn(-1f, 1f) else 0f
        if (abs(pv) >= 0.005f || abs(ph) >= 0.005f) {
            val w = cur.width.toFloat()
            val h = cur.height.toFloat()
            // 垂直：pv > 0 时把源图顶部收窄（输出顶部被拉宽 → 校正上窄下宽的透视）
            val topInset = if (pv > 0f) 0.30f * pv * w * 0.5f else 0f
            val botInset = if (pv < 0f) -0.30f * pv * w * 0.5f else 0f
            // 水平：ph > 0 时把源图左侧收窄（高度内缩）
            val leftInset = if (ph > 0f) 0.30f * ph * h * 0.5f else 0f
            val rightInset = if (ph < 0f) -0.30f * ph * h * 0.5f else 0f
            val srcPts = floatArrayOf(
                leftInset, topInset,           // TL
                w - rightInset, topInset,      // TR
                w - rightInset, h - botInset,  // BR
                leftInset, h - botInset,       // BL
            )
            val dstPts = floatArrayOf(0f, 0f, w, 0f, w, h, 0f, h)
            val m = Matrix()
            if (m.setPolyToPoly(srcPts, 0, dstPts, 0, 4)) {
                val out = Bitmap.createBitmap(cur.width, cur.height, Bitmap.Config.ARGB_8888)
                val can = Canvas(out)
                can.drawBitmap(cur, m, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
                if (owned != null) owned.recycle()
                owned = out
                cur = out
            }
        }
        return owned ?: src
    }
}
