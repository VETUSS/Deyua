package com.spektra.android

import android.graphics.Bitmap
import kotlin.math.pow

/**
 * 画布色域的**显示变换**（r169）。
 *
 * 引擎的 `output_color_space` 决定渲染结果编码到哪个色域。选 ProPhoto / Adobe RGB
 * 时，引擎吐出来的是那个色域的码值，而 Android 的 Bitmap 按 sRGB 解释三通道 ——
 * 直接画出来会偏色（饱和度与明度全错）。这一层把工作空间的码值正确变换到
 * sRGB 供屏幕显示，导出时则由 ExportDialog 按目标色域嵌 ICC，两者互不干扰。
 *
 * 移植自上游 SpektraLab 2.2.0 的 `Engine/GamutProof.swift`：线性化 → RGB→XYZ
 * → XYZ→sRGB → sRGB CCTF 编码。矩阵取自引擎烘焙常量
 *（`colour/cs/<name>/matrix_RGB_to_XYZ`），所以和引擎内部用的是同一组原色。
 */
internal object GamutProof {

    /** 调校页可选的画布色域；sRGB 是默认，保持既有观感。 */
    val NAMES = listOf("sRGB", "Display P3", "ProPhoto RGB", "Adobe RGB (1998)")

    /** sRGB / Display P3 的显示编码和 Android Bitmap 一致，不需要变换。 */
    fun needsProof(name: String): Boolean =
        name == "ProPhoto RGB" || name == "Adobe RGB (1998)"

    // 行主序 RGB→XYZ(D50)，和 upstream/engine/src/core/colour.cpp 烘焙值一致。
    private val PROPHOTO_TO_XYZ = doubleArrayOf(
        0.7976749, 0.1351917, 0.0313534,
        0.2880402, 0.7118741, 0.0000857,
        0.0000000, 0.0000000, 0.8252100,
    )
    private val ADOBE_TO_XYZ = doubleArrayOf(
        0.5767309, 0.1855540, 0.1881852,
        0.2973769, 0.6273491, 0.0752741,
        0.0270343, 0.0706872, 0.9911085,
    )
    // XYZ(D50)→sRGB，含 Bradford 适配到 D65 的结果，Antoine Couts 的标准矩阵。
    private val XYZ_TO_SRGB = doubleArrayOf(
        3.2404542, -1.5371385, -0.4985314,
        -0.9692660, 1.8760108, 0.0415560,
        0.0556434, -0.2040259, 1.0572252,
    )

    private fun cctfDecode(v: Double, name: String): Double = when (name) {
        "ProPhoto RGB" -> if (v <= 0.03125) v / 16.0 else v.pow(1.8)
        "Adobe RGB (1998)" -> if (v <= 0.0) 0.0 else v.pow(563.0 / 256.0)
        else -> if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
    }

    private fun srgbEncode(v: Double): Double = when {
        v <= 0.0 -> 0.0
        v >= 1.0 -> 1.0
        v <= 0.0031308 -> v * 12.92
        else -> 1.055 * v.pow(1.0 / 2.4) - 0.055
    }

    private fun mul(m: DoubleArray, r: Double, g: Double, b: Double, out: DoubleArray) {
        out[0] = m[0] * r + m[1] * g + m[2] * b
        out[1] = m[3] * r + m[4] * g + m[5] * b
        out[2] = m[6] * r + m[7] * g + m[8] * b
    }

    /**
     * 把工作空间码值的位图变成 sRGB 显示位图。输入不变，返回新位图 ——
     * 调用方负责回收原图。
     */
    fun toDisplay(src: Bitmap, from: String): Bitmap? {
        if (!needsProof(from)) return src
        val m1 = when (from) {
            "ProPhoto RGB" -> PROPHOTO_TO_XYZ
            "Adobe RGB (1998)" -> ADOBE_TO_XYZ
            else -> return src
        }
        val w = src.width; val h = src.height
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val px = IntArray(w * h)
        src.getPixels(px, 0, w, 0, 0, w, h)
        val xyz = DoubleArray(3); val rgb = DoubleArray(3)
        for (i in px.indices) {
            val p = px[i]
            val a = p ushr 24
            val r = cctfDecode(((p shr 16) and 0xFF) / 255.0, from)
            val g = cctfDecode(((p shr 8) and 0xFF) / 255.0, from)
            val b = cctfDecode((p and 0xFF) / 255.0, from)
            mul(m1, r, g, b, xyz)
            mul(XYZ_TO_SRGB, xyz[0], xyz[1], xyz[2], rgb)
            val nr = (srgbEncode(rgb[0]) * 255.0).toInt().coerceIn(0, 255)
            val ng = (srgbEncode(rgb[1]) * 255.0).toInt().coerceIn(0, 255)
            val nb = (srgbEncode(rgb[2]) * 255.0).toInt().coerceIn(0, 255)
            px[i] = (a shl 24) or (nr shl 16) or (ng shl 8) or nb
        }
        out.setPixels(px, 0, w, 0, 0, w, h)
        return out
    }
}
