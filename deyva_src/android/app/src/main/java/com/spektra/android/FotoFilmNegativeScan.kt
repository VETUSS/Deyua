package com.spektra.android

import android.graphics.Bitmap
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * 扫描底片工作流（r171.9.56 起；r171.9.60 按上游 negative_panel 扩成完整小工作流）。
 *
 * 导入一张「扫描仪 / 翻拍得到的负片」（整条底片或一格），这里全自动：
 *  1. 取预览中央 80%，每通道在线性光里取 5% / 95% 分位作为 Lin–Tretter 端点；
 *     上游的「密度范围」对应把这两个分位各自内收 —— [trimLow]/[trimHigh] 0…1 最多各裁 10%；
 *  2. 每像素按 8 位 sRGB 解码进线性光，逐通道套用：
 *       density(t) = ln(base + flare) − ln(max(t,0) + flare),  flare = 0.002·base
 *       inv = (density(t) − density(high)) / (density(low) − density(high))
 *     两端用 C1 指数软延拓占 2%，再走 p = 1 + contrast 的感光曲线，最后解码回线性光；
 *  3. 扫描光源（[light]）在倒相后的线性光里给一组通道增益模拟背光色偏：
 *       white 白光 LED / screen 屏幕（偏冷）/ halogen 卤素灯（偏暖）/ rgb 三色 LED（更冷更艳）；
 *     「片基中和」[neutralize] 0…1 再按预览的通道均值把残色拉回中性（灰世界，按强度混合）；
 *  4. 编码成 8 位 sRGB 得到正片。
 *
 * 单色底片（黑白负片）三通道共用绿通道结果，避免色噪被放大。
 * 倒相后仍走引擎二后续链路：柔光镜、印刷边框、日期/SPTV 都能继续叠加。
 */
object FotoFilmNegativeScan {

    private val decode = FloatArray(256) { i -> srgbDecode(i / 255f) }
    private const val LUT_N = 4096
    private val encodeLut = IntArray(LUT_N + 1) { i ->
        val v = i.toFloat() / LUT_N
        val e = if (v <= 0.0031308f) v * 12.92f else 1.055f * v.pow(1f / 2.4f) - 0.055f
        (e * 255f).roundToInt().coerceIn(0, 255)
    }

    private fun srgbDecode(coded: Float): Float {
        val c = max(coded, 0f)
        return if (c <= 0.04045f) c / 12.92f else ((c + 0.055f) / 1.055f).pow(2.4f)
    }

    private fun encode8(lin: Float): Int {
        val v = lin.coerceIn(0f, 1f)
        return encodeLut[(v * LUT_N).roundToInt().coerceIn(0, LUT_N)]
    }

    /** 扫描光源（背光）的预设：倒相后线性光里的 RGB 增益 + 说明。 */
    val LIGHTS: List<Triple<String, String, FloatArray>> = listOf(
        Triple("white", "白光 LED", floatArrayOf(1f, 1f, 1f)),
        Triple("screen", "屏幕 / 平板", floatArrayOf(0.94f, 1f, 1.07f)),
        Triple("halogen", "卤素灯", floatArrayOf(1.09f, 1f, 0.88f)),
        Triple("rgb", "三色 LED", floatArrayOf(1.08f, 1f, 1.12f)),
    )

    fun lightGains(light: String): FloatArray =
        LIGHTS.firstOrNull { it.first == light }?.third ?: LIGHTS[0].third

    /** 上游 `negative_scan_channel` 的 Kotlin 移植（线性光进、线性光出）。 */
    private fun channel(sample: Float, low: Float, high: Float, contrast: Float): Float {
        val base = max(high, 1e-4f)
        val flare = 0.002f * base
        fun density(t: Float): Float = ln(base + flare) - ln(max(t, 0f) + flare)
        val dLow = density(high)
        val dHigh = density(low)
        val span = max(dHigh - dLow, 1e-6f)
        val inv = (density(sample) - dLow) / span
        val room = 0.02f
        val slope = 1f - 2f * room
        val soft = when {
            inv < 0f -> room * exp(min(0f, inv * (slope / room)))
            inv > 1f -> 1f - room * exp(min(0f, (1f - inv) * (slope / room)))
            else -> room + slope * inv
        }
        val x = soft.coerceIn(1e-6f, 1f - 1e-6f)
        val p = 1f + contrast
        val xp = x.pow(p)
        var y = xp / (xp + (1f - x).pow(p))
        // 平通道没有可辨识的范围：不要把它变成满对比
        if (high - low < max(high, 1e-6f) * 0.02f) y = 0.5f
        return srgbDecode(y)
    }

    /**
     * 把负片扫描转成正片。
     * @param contrast 0.6 = 上游 AutomaticNegativeScan 默认
     * @param light 扫描光源预设（见 [LIGHTS]）
     * @param neutralize 片基 / 光源残色中和强度 0…1（0 = 保留光源色偏）
     * @param trimLow 暗部密度余量 0…1（0 = 用 5% 分位，1 = 用 15% 分位）
     * @param trimHigh 高光密度余量 0…1（0 = 用 95% 分位，1 = 用 85% 分位）
     */
    fun convert(
        src: Bitmap,
        contrast: Float = 0.6f,
        monochrome: Boolean = false,
        light: String = "white",
        neutralize: Float = 0f,
        trimLow: Float = 0f,
        trimHigh: Float = 0f,
    ): Bitmap {
        val w = src.width
        val h = src.height
        if (w < 4 || h < 4) return src
        val lg = lightGains(light)
        val neu = if (neutralize.isFinite()) neutralize.coerceIn(0f, 1f) else 0f
        val qLow = 0.05f + (if (trimLow.isFinite()) trimLow.coerceIn(0f, 1f) else 0f) * 0.10f
        val qHigh = (0.95f - (if (trimHigh.isFinite()) trimHigh.coerceIn(0f, 1f) else 0f) * 0.10f)
            .coerceAtLeast(qLow + 0.05f)

        // ---- 1) 预览：中央 80% 每通道分位 ----
        val maxSide = 512
        val ratio = if (max(w, h) > maxSide) maxSide.toFloat() / max(w, h) else 1f
        val pw = max(8, (w * ratio).roundToInt())
        val ph = max(8, (h * ratio).roundToInt())
        val small = if (pw == w && ph == h) src else Bitmap.createScaledBitmap(src, pw, ph, true)
        val sp = IntArray(pw * ph)
        small.getPixels(sp, 0, pw, 0, 0, pw, ph)
        if (small !== src) small.recycle()
        val mx = pw / 10
        val my = ph / 10
        val chR = FloatArray((pw - 2 * mx) * (ph - 2 * my))
        val chG = FloatArray(chR.size)
        val chB = FloatArray(chR.size)
        var n = 0
        for (y in my until ph - my) {
            for (x in mx until pw - mx) {
                val c = sp[y * pw + x]
                chR[n] = decode[(c ushr 16) and 0xFF]
                chG[n] = decode[(c ushr 8) and 0xFF]
                chB[n] = decode[c and 0xFF]
                n++
            }
        }
        if (n < 4) return src
        fun percentile(a: FloatArray, q: Float): Float {
            val copy = a.copyOf(n)
            copy.sort()
            return copy[((n - 1) * q).roundToInt().coerceIn(0, n - 1)]
        }
        val lowR = percentile(chR, qLow); val highR = percentile(chR, qHigh)
        val lowG = percentile(chG, qLow); val highG = percentile(chG, qHigh)
        val lowB = percentile(chB, qLow); val highB = percentile(chB, qHigh)

        // ---- 1b) 中和：在 512 预览上先倒相一遍，按通道均值算补偿增益 ----
        var nr = 1f; var ng = 1f; var nb = 1f
        if (!monochrome && neu > 0.001f) {
            var mR = 0.0; var mG = 0.0; var mB = 0.0
            var k = 0
            val step = max(1, n / 40000)
            var idx = 0
            for (y in my until ph - my) {
                for (x in mx until pw - mx) {
                    if (idx % step == 0) {
                        val c = sp[y * pw + x]
                        val lr = decode[(c ushr 16) and 0xFF]
                        val lgg = decode[(c ushr 8) and 0xFF]
                        val lb = decode[c and 0xFF]
                        mR += (channel(lr, lowR, highR, contrast) * lg[0]).toDouble()
                        mG += (channel(lgg, lowG, highG, contrast) * lg[1]).toDouble()
                        mB += (channel(lb, lowB, highB, contrast) * lg[2]).toDouble()
                        k++
                    }
                    idx++
                }
            }
            if (k > 8) {
                val avgR = (mR / k).coerceAtLeast(1e-5)
                val avgG = (mG / k).coerceAtLeast(1e-5)
                val avgB = (mB / k).coerceAtLeast(1e-5)
                fun corr(m: Double): Float {
                    val raw = (avgG / m).toFloat()
                    // 只在 0.4×…2.5× 之间，超过说明画面本身就是单色
                    val c = raw.coerceIn(0.4f, 2.5f)
                    return (1f + (c - 1f) * neu).coerceIn(0.4f, 2.5f)
                }
                nr = corr(avgR); ng = 1f; nb = corr(avgB)
            }
        }
        val gr = lg[0] * nr; val gg = lg[1] * ng; val gb = lg[2] * nb

        // ---- 2) 全分辨率倒相 ----
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val bandRows = 64
        val inBuf = IntArray(w * min(bandRows, h))
        val outBuf = IntArray(w * min(bandRows, h))
        var y0 = 0
        while (y0 < h) {
            val rows = min(bandRows, h - y0)
            src.getPixels(inBuf, 0, w, 0, y0, w, rows)
            var i = 0
            for (yy in 0 until rows) {
                for (x in 0 until w) {
                    val c = inBuf[i]
                    val lr = decode[(c ushr 16) and 0xFF]
                    val lgg = decode[(c ushr 8) and 0xFF]
                    val lb = decode[c and 0xFF]
                    val o: Int
                    if (monochrome) {
                        val v = encode8(channel(lgg, lowG, highG, contrast) * gg)
                        o = (0xFF shl 24) or (v shl 16) or (v shl 8) or v
                    } else {
                        val rr = encode8(channel(lr, lowR, highR, contrast) * gr)
                        val rg = encode8(channel(lgg, lowG, highG, contrast) * gg)
                        val rb = encode8(channel(lb, lowB, highB, contrast) * gb)
                        o = (0xFF shl 24) or (rr shl 16) or (rg shl 8) or rb
                    }
                    outBuf[i] = o
                    i++
                }
            }
            out.setPixels(outBuf, 0, w, 0, y0, w, rows)
            y0 += rows
        }
        return out
    }
}
