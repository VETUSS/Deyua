package com.spektra.android

import android.content.Context
import android.graphics.Bitmap
import android.util.Log
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * 自动影调（r171.9.60）—— 上游 `AutoAdjustment.swift` 的「按胶片宽容度把曝光/高光/阴影拟合进
 * 画面」的客户端实现。
 *
 * 做法很直接：用当前胶片/介质/几何把源图在小尺寸（默认长边 480）先冲一张探针，
 * 统计 sRGB 编码亮度的 2% / 50% / 98% 分位：
 *   ① 中位拉向 0.46（线性光里算 EV 差 = log2(目标 / 当前)，钳到 ±2 EV，量化 0.05）；
 *   ② 按补了曝光后的探针再测一次：98% 分位过 0.90 → 收高光（负值）；2% 分位低于 0.06 → 提阴影；
 * 结果作为 [Fit] 返回，由调用方一次性写进 cfg 的 exposureEv / highlights / shadows（一步历史）。
 * 探针渲染时去掉边框/日期/水印/选区，只量照片本体。
 */
object FotoFilmAutoAdjust {

    private const val TAG = "FotoFilmAutoAdjust"
    private const val TARGET_MEDIAN = 0.46f

    class Fit(
        val ev: Float,
        val highlights: Float,
        val shadows: Float,
        val ok: Boolean,
        val medianBefore: Float,
        val medianAfter: Float,
        val p02: Float,
        val p98: Float,
        val note: String,
    )

    private fun decodeSrgb(c: Float): Float =
        if (c <= 0.04045f) c / 12.92f else ((c + 0.055f) / 1.055f).pow(2.4f)

    /** 编码亮度（Rec.709 权重）的 2% / 50% / 98% 分位；抽样步长自适应。 */
    fun stats(bmp: Bitmap): FloatArray {
        val w = bmp.width
        val h = bmp.height
        val step = maxOf(1, minOf(w, h) / 180)
        val list = ArrayList<Float>(4096)
        val row = IntArray(w)
        var y = 0
        while (y < h) {
            bmp.getPixels(row, 0, w, 0, y, w, 1)
            var x = 0
            while (x < w) {
                val p = row[x]
                val r = ((p ushr 16) and 0xFF) / 255f
                val g = ((p ushr 8) and 0xFF) / 255f
                val b = (p and 0xFF) / 255f
                list.add(0.2126f * r + 0.7152f * g + 0.0722f * b)
                x += step
            }
            y += step
        }
        if (list.isEmpty()) return floatArrayOf(0f, 0.5f, 1f)
        val arr = list.toFloatArray()
        arr.sort()
        fun q(t: Float) = arr[((arr.size - 1) * t).roundToInt().coerceIn(0, arr.size - 1)]
        return floatArrayOf(q(0.02f), q(0.50f), q(0.98f))
    }

    private fun probeCfg(cfg: FotufilmCfg): FotufilmCfg = cfg.copy(
        printFrame = "none", rebateOn = false, dateOn = false, sptvOn = false, selOn = false,
    )

    /** 运行一次拟合；失败（探针渲不出）返回 ok=false 且 ev/hi/sh 全零。 */
    fun fit(ctx: Context, src: Bitmap, cfg: FotufilmCfg, maxEdge: Int = 480): Fit {
        val t0 = System.currentTimeMillis()
        val base = probeCfg(cfg).copy(exposureEv = 0f, highlights = 0f, shadows = 0f)
        val r0 = FotufilmEngine.render(ctx, src, base, maxEdge)
            ?: return Fit(0f, 0f, 0f, false, 0.5f, 0.5f, 0f, 1f, "探针渲染失败")
        val s0 = stats(r0)
        r0.recycle()
        val m0 = s0[1].coerceIn(0.02f, 0.98f)
        val evRaw = ln2(decodeSrgb(TARGET_MEDIAN) / decodeSrgb(m0))
        val ev = (evRaw.coerceIn(-2f, 2f) * 20f).roundToInt() / 20f

        val r1 = FotufilmEngine.render(ctx, src, base.copy(exposureEv = ev), maxEdge)
        if (r1 == null) {
            Log.w(TAG, "二次探针失败 ev=$ev")
            return Fit(ev, 0f, 0f, false, s0[1], s0[1], s0[0], s0[2], "二次探针失败")
        }
        val s1 = stats(r1)
        r1.recycle()
        val p02 = s1[0]; val p50 = s1[1]; val p98 = s1[2]
        val hi = if (p98 > 0.90f) -(((p98 - 0.88f) * 2.5f).coerceIn(0f, 0.85f) * 20f).roundToInt() / 20f else 0f
        val sh = if (p02 < 0.06f) (((0.07f - p02) * 2.5f).coerceIn(0f, 0.85f) * 20f).roundToInt() / 20f else 0f
        val note = buildString {
            append("EV ").append(if (ev >= 0) "+" else "").append("%.2f".format(java.util.Locale.US, ev))
            if (abs(hi) > 1e-3f) append(" · 收高光 ").append("%.2f".format(java.util.Locale.US, hi))
            if (abs(sh) > 1e-3f) append(" · 提阴影 ").append("%.2f".format(java.util.Locale.US, sh))
        }
        Log.i(TAG, "fit $note 中位 %.3f→%.3f p02=%.3f p98=%.3f ${System.currentTimeMillis() - t0}ms"
            .format(java.util.Locale.US, s0[1], p50, p02, p98))
        return Fit(ev, hi, sh, true, s0[1], p50, p02, p98, note)
    }

    private fun ln2(x: Float): Float = (kotlin.math.ln(x.toDouble()) / kotlin.math.ln(2.0)).toFloat()
}
