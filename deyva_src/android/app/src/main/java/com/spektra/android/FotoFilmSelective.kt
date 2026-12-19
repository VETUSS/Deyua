package com.spektra.android

import android.graphics.Bitmap
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * 局部选区（r171.9.60）—— 上游 `selective.js` / `SelectiveMask.swift` 的客户端实现。
 *
 * 上游把一张照片的「选区」定义成按**画面自身的颜色或亮度**选出来的软蒙版：
 *  · 取一个样点（[FotufilmCfg.selU]/[FotufilmCfg.selV]，0…1 归一坐标）；
 *  · color 模式：Rec.2020 对置色度 `chroma = ((R−Y)/(Y+0.25), (B−Y)/(Y+0.25))` 的欧氏距离；
 *    light 模式：亮度 `Y = 0.2627R + 0.6780G + 0.0593B` 的差；
 *  · 范围 `range` 以内权重 1，`range·(1−softness)` 以内保持 1，再以 smoothstep 收到 0；
 *  · 选区里用自己的一套显影参数（曝光 / 冷暖 / 色调 / 高光 / 阴影 / 饱和度 / 鲜艳度）替代主参数。
 *
 * 实现上不改宿主：主图照常冲一遍，选区按同一张输入用选区参数再冲一遍，然后按蒙版在线性光里
 * 把两张图合起来。蒙版样点从主图取（我们只有成片，没有未显影的场景光）。8 位与 16 位两条路都支持。
 */
object FotoFilmSelective {

    const val KIND_COLOUR = "colour"
    const val KIND_LIGHT = "light"

    private val decode8 = FloatArray(256) { i ->
        val c = i / 255f
        if (c <= 0.04045f) c / 12.92f else ((c + 0.055f) / 1.055f).pow(2.4f)
    }
    private val lutN = 4096
    private val encodeLut = IntArray(lutN + 1) { i ->
        val v = i.toFloat() / lutN
        val e = if (v <= 0.0031308f) v * 12.92f else 1.055f * v.pow(1f / 2.4f) - 0.055f
        (e * 255f).roundToInt().coerceIn(0, 255)
    }
    private fun enc(v: Float): Int = encodeLut[(v.coerceIn(0f, 1f) * lutN).roundToInt().coerceIn(0, lutN)]

    private val decode16: FloatArray by lazy {
        FloatArray(65536) { i ->
            val c = i / 65535f
            if (c <= 0.04045f) c / 12.92f else ((c + 0.055f) / 1.055f).pow(2.4f)
        }
    }

    private fun luma(r: Float, g: Float, b: Float): Float = 0.2627002f * r + 0.6779981f * g + 0.0593017f * b

    /** 选区参数是否与主参数有实际区别（没有就不必多冲一遍）。 */
    fun differsFromMain(cfg: FotufilmCfg): Boolean =
        abs(cfg.selEv - cfg.exposureEv) > 1e-3f ||
            abs(cfg.selWarmth - cfg.warmth) > 1e-3f ||
            abs(cfg.selTint - cfg.tint) > 1e-3f ||
            abs(cfg.selHighlights - cfg.highlights) > 1e-3f ||
            abs(cfg.selShadows - cfg.shadows) > 1e-3f ||
            abs(cfg.selSaturation - cfg.saturation) > 1e-3f ||
            abs(cfg.selVibrance - cfg.vibrance) > 1e-3f

    fun active(cfg: FotufilmCfg): Boolean = cfg.selOn && differsFromMain(cfg)

    /** 把主 cfg 的七个选区参数换成选区自己的一套（并关掉 selOn 防递归）。 */
    fun adjustedCfg(cfg: FotufilmCfg): FotufilmCfg = cfg.copy(
        exposureEv = cfg.selEv,
        warmth = cfg.selWarmth,
        tint = cfg.selTint,
        highlights = cfg.selHighlights,
        shadows = cfg.selShadows,
        saturation = cfg.selSaturation,
        vibrance = cfg.selVibrance,
        selOn = false,
    )

    private fun clampUnit(v: Float, def: Float): Float = if (v.isFinite()) v.coerceIn(0f, 1f) else def

    /** 按上游 selectionWeight 算一个像素的蒙版权重（线性 RGB，样点同为线性 RGB）。 */
    private fun weight(
        cfg: FotufilmCfg, r: Float, g: Float, b: Float,
        sr: Float, sg: Float, sb: Float, sl: Float, sA: Float, sB: Float,
    ): Float {
        val range = (if (cfg.selRange.isFinite()) cfg.selRange else 0.25f).coerceIn(0.02f, 2.5f)
        val soft = clampUnit(cfg.selSoft, 0.5f)
        val distance = if (cfg.selKind == KIND_LIGHT) {
            abs(luma(r, g, b) - sl)
        } else {
            val y = max(luma(r, g, b), 1e-4f)
            val a = (r - y) / (y + 0.25f)
            val bb = (b - y) / (y + 0.25f)
            hypot(a - sA, bb - sB)
        }
        val outer = range
        val inner = outer * (1f - soft)
        val t = ((distance - inner) / max(1e-9f, outer - inner)).coerceIn(0f, 1f)
        return 1f - t * t * (3f - 2f * t)
    }

    /** 8 位主图里取样点（u,v）附近 5×5 的线性平均；并算出亮度/色度缓存。 */
    private class Sample(val l: Float, val a: Float, val bb: Float)

    private fun sample8(base: Bitmap, u: Float, v: Float): Sample {
        val w = base.width
        val h = base.height
        val cx = (clampUnit(u, 0.5f) * (w - 1)).roundToInt().coerceIn(0, w - 1)
        val cy = (clampUnit(v, 0.5f) * (h - 1)).roundToInt().coerceIn(0, h - 1)
        var sr = 0f; var sg = 0f; var sb = 0f; var n = 0
        for (dy in -2..2) for (dx in -2..2) {
            val x = (cx + dx).coerceIn(0, w - 1)
            val y = (cy + dy).coerceIn(0, h - 1)
            val p = base.getPixel(x, y)
            sr += decode8[(p ushr 16) and 0xFF]
            sg += decode8[(p ushr 8) and 0xFF]
            sb += decode8[p and 0xFF]
            n++
        }
        sr /= n; sg /= n; sb /= n
        val y = max(luma(sr, sg, sb), 1e-4f)
        return Sample(y, (sr - y) / (y + 0.25f), (sb - y) / (y + 0.25f))
    }

    /** 8 位合成：base ← 按蒙版混入 adj。返回新位图（调用方负责回收两张输入）。 */
    fun composite(base: Bitmap, adj: Bitmap, cfg: FotufilmCfg): Bitmap? {
        val w = base.width
        val h = base.height
        if (adj.width != w || adj.height != h) return base
        val smp = sample8(base, cfg.selU, cfg.selV)
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val rows = 64
        val bBuf = IntArray(w * minOf(rows, h))
        val aBuf = IntArray(w * minOf(rows, h))
        val oBuf = IntArray(w * minOf(rows, h))
        var y0 = 0
        var touched = 0
        while (y0 < h) {
            val n = minOf(rows, h - y0)
            base.getPixels(bBuf, 0, w, 0, y0, w, n)
            adj.getPixels(aBuf, 0, w, 0, y0, w, n)
            var i = 0
            for (yy in 0 until n) {
                for (x in 0 until w) {
                    val bp = bBuf[i]
                    val ap = aBuf[i]
                    if (bp == ap) { oBuf[i] = bp; i++; continue }
                    val br = decode8[(bp ushr 16) and 0xFF]
                    val bg = decode8[(bp ushr 8) and 0xFF]
                    val bb = decode8[bp and 0xFF]
                    val wgt = weight(cfg, br, bg, bb, smp.l, smp.l, smp.l, smp.l, smp.a, smp.bb)
                    if (wgt <= 0.001f) { oBuf[i] = bp; i++; continue }
                    val ar = decode8[(ap ushr 16) and 0xFF]
                    val ag = decode8[(ap ushr 8) and 0xFF]
                    val ab = decode8[ap and 0xFF]
                    val rr = br + (ar - br) * wgt
                    val gg = bg + (ag - bg) * wgt
                    val bl = bb + (ab - bb) * wgt
                    oBuf[i] = (0xFF shl 24) or (enc(rr) shl 16) or (enc(gg) shl 8) or enc(bl)
                    touched++
                    i++
                }
            }
            out.setPixels(oBuf, 0, w, 0, y0, w, n)
            y0 += n
        }
        return out
    }

    /**
     * 16 位合成：直接在 sRGB 16 位码值上按蒙版混（近似线性插值）；样点取主 16 位图线性光。
     * 返回是否动过像素；结果原地写进 base16。
     */
    fun composite16(base: Frame16, adj: Frame16, cfg: FotufilmCfg): Boolean {
        val w = base.w
        val h = base.h
        if (adj.w != w || adj.h != h) return false
        // 样点：u,v 处 3×3 的平均（转线性）
        val cx = (clampUnit(cfg.selU, 0.5f) * (w - 1)).roundToInt().coerceIn(0, w - 1)
        val cy = (clampUnit(cfg.selV, 0.5f) * (h - 1)).roundToInt().coerceIn(0, h - 1)
        var sr = 0f; var sg = 0f; var sb = 0f; var sn = 0
        for (dy in -1..1) for (dx in -1..1) {
            val x = (cx + dx).coerceIn(0, w - 1)
            val y = (cy + dy).coerceIn(0, h - 1)
            val i = (y * w + x) * 4
            sr += decode16[base.px[i].toInt() and 0xFFFF]
            sg += decode16[base.px[i + 1].toInt() and 0xFFFF]
            sb += decode16[base.px[i + 2].toInt() and 0xFFFF]
            sn++
        }
        sr /= sn; sg /= sn; sb /= sn
        val sl = max(luma(sr, sg, sb), 1e-4f)
        val sA = (sr - sl) / (sl + 0.25f)
        val sB = (sb - sl) / (sl + 0.25f)
        var touched = false
        val px = base.px
        val ap = adj.px
        var i = 0
        for (y in 0 until h) {
            for (x in 0 until w) {
                val br = px[i].toInt() and 0xFFFF
                val bg = px[i + 1].toInt() and 0xFFFF
                val bb = px[i + 2].toInt() and 0xFFFF
                val ar = ap[i].toInt() and 0xFFFF
                val ag = ap[i + 1].toInt() and 0xFFFF
                val ab = ap[i + 2].toInt() and 0xFFFF
                if (br == ar && bg == ag && bb == ab) { i += 4; continue }
                val wgt = weight(
                    cfg,
                    decode16[br], decode16[bg], decode16[bb],
                    sl, sl, sl, sl, sA, sB,
                )
                if (wgt <= 0.001f) { i += 4; continue }
                px[i] = (br + (ar - br) * wgt).roundToInt().coerceIn(0, 65535).toShort()
                px[i + 1] = (bg + (ag - bg) * wgt).roundToInt().coerceIn(0, 65535).toShort()
                px[i + 2] = (bb + (ab - bb) * wgt).roundToInt().coerceIn(0, 65535).toShort()
                touched = true
                i += 4
            }
        }
        return touched
    }
}
