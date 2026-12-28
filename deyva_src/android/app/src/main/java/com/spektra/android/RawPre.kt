package com.spektra.android

import kotlin.math.max
import kotlin.math.min

/** RAW 预处理：Look 矩阵、DRO、自动白平衡估计、黑电平。 */
object RawPre {
    const val LOOK_OFF = 0
    const val LOOK_ACES = 1
    const val LOOK_APPLE = 2
    const val LOOK_ARRI = 3
    const val LOOK_PROVIA = 4
    const val LOOK_SRGB = 5

    fun lookLabel(v: Int): String = when (v) {
        LOOK_ACES -> "ACES Cine"
        LOOK_APPLE -> "Apple Cinema"
        LOOK_ARRI -> "ARRI Master"
        LOOK_PROVIA -> "Fuji Provia"
        LOOK_SRGB -> "Standard sRGB"
        else -> "关"
    }

    /** 3×3 行主序，贴近各 Look 的基色倾向；只作为前置归一，不替代胶片引擎。 */
    fun matrix(look: Int): FloatArray? = when (look) {
        LOOK_ACES -> floatArrayOf(1.12f, -0.07f, -0.05f, -0.04f, 1.05f, -0.01f, -0.03f, -0.09f, 1.12f)
        LOOK_APPLE -> floatArrayOf(1.06f, -0.03f, -0.03f, -0.02f, 1.04f, -0.02f, -0.02f, -0.05f, 1.07f)
        LOOK_ARRI -> floatArrayOf(1.03f, -0.02f, -0.01f, -0.01f, 1.02f, -0.01f, -0.01f, -0.03f, 1.04f)
        LOOK_PROVIA -> floatArrayOf(1.09f, -0.06f, -0.03f, -0.02f, 1.03f, -0.01f, -0.02f, -0.06f, 1.08f)
        LOOK_SRGB -> floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
        else -> null
    }

    fun droAmount(dro: Int): Float = when (dro) {
        1 -> 0.28f
        2 -> 0.55f
        else -> 0f
    }

    /** 灰世界 AWB：只估 RGB 增益，返回 null 表示不调整。 */
    fun awbGains(px: FloatArray, w: Int, h: Int): FloatArray? {
        val step = max(1, (w * h) / 20_000)
        var sr = 0.0; var sg = 0.0; var sb = 0.0; var n = 0
        var i = 0
        while (i < w * h) {
            val o = i * 3
            sr += px[o].toDouble(); sg += px[o + 1].toDouble(); sb += px[o + 2].toDouble()
            n++
            i += step
        }
        if (n == 0 || sr <= 0 || sg <= 0 || sb <= 0) return null
        val g = sg / n
        return floatArrayOf(
            (g / (sr / n)).toFloat().coerceIn(0.6f, 1.6f),
            1f,
            (g / (sb / n)).toFloat().coerceIn(0.6f, 1.6f),
        )
    }

    /** 灰世界 AWB：直接对引擎原样 rgba16 交错缓冲采样估算 R/B 增益，避免额外分配整幅浮点数组。 */
    fun awbGains16(px: ShortArray, w: Int, h: Int): FloatArray? {
        val nPix = w * h
        if (nPix <= 0 || px.size < nPix * 4) return null
        val step = max(1, nPix / 20_000)
        var sr = 0.0; var sg = 0.0; var sb = 0.0; var n = 0
        var i = 0
        while (i < nPix) {
            val o = i * 4
            sr += (px[o].toInt() and 0xFFFF).toDouble()
            sg += (px[o + 1].toInt() and 0xFFFF).toDouble()
            sb += (px[o + 2].toInt() and 0xFFFF).toDouble()
            n++
            i += step
        }
        if (n == 0 || sr <= 0 || sg <= 0 || sb <= 0) return null
        val g = sg / n
        return floatArrayOf(
            (g / (sr / n)).toFloat().coerceIn(0.6f, 1.6f),
            1f,
            (g / (sb / n)).toFloat().coerceIn(0.6f, 1.6f),
        )
    }

    fun applyMatrix(r: Float, g: Float, b: Float, m: FloatArray?): FloatArray? {
        if (m == null) return null
        return floatArrayOf(
            max(0f, min(1f, m[0] * r + m[1] * g + m[2] * b)),
            max(0f, min(1f, m[3] * r + m[4] * g + m[5] * b)),
            max(0f, min(1f, m[6] * r + m[7] * g + m[8] * b)),
        )
    }
}
