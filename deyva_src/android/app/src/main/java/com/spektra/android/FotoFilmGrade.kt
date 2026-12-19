package com.spektra.android

import android.graphics.Bitmap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * 三段式调色（上游 `ColorGrade`）：阴影 / 中间调 / 高光 × 冷暖 / 绿品 / 明暗。
 *
 * 宿主只认最终打包好的九个配置槽（470 起：lift RGB / gain RGB / invGamma RGB），
 * 所以三档的方向推导全在这里按 `Sources/FotufilmCore/ColorGrade.swift` 逐式复刻：
 *   · 提升（阴影）：`lift = 0.04·L + 0.02·(tilt − min(tilt, P3→sRGB(tilt)))`，只抬不压黑；
 *   · 增益（高光）：`gain = 2^(0.6·L + 0.3·tilt)`；
 *   · 反伽马（中间调）：`invGamma = 2^−(0.5·L + 0.3·tilt)`（核里做 `pow`，传反伽马省一次除法）；
 *   · 输出色阶（黑点 / 白点）：按各通道根号折进 lift / gain，黑点落黑、白点落白。
 *
 * `gradeLift` / `gradeGain` 是旧的两根滑杆（等价于「阴影明暗」和「高光明暗」），
 * 老配方仍然生效：叠加进对应档的明暗里，不另开一条通道。
 */
object FotoFilmGrade {

    const val SHADOWS = 0
    const val MIDTONES = 1
    const val HIGHLIGHTS = 2

    private const val SHADOW_LIFT = 0.04f
    private const val SHADOW_TILT = 0.02f
    private const val MIDTONE_GAMMA = 0.5f
    private const val MIDTONE_TILT = 0.3f
    private const val HIGHLIGHT_GAIN = 0.6f
    private const val HIGHLIGHT_TILT = 0.3f
    private const val SRGB_SLOPE_WHITE: Float = 1.055f / 2.4f

    private fun clamp1(v: Float): Float = if (v.isFinite()) v.coerceIn(-1f, 1f) else 0f

    private fun exp2(v: Float): Float = java.lang.Math.pow(2.0, v.toDouble()).toFloat()

    /** sRGB 编码的「分级空间」解码：0…1 内是标准 EOTF，白点以上沿斜率延伸不截断。 */
    fun gradingDecode(codedIn: Float): Float {
        var coded = codedIn
        if (!coded.isFinite()) coded = 0f
        return when {
            coded <= 0.04045f -> coded / 12.92f
            coded >= 1f -> 1f + (coded - 1f) / SRGB_SLOPE_WHITE
            else -> ((coded + 0.055f) / 1.055f).toDouble().pow(2.4).toFloat()
        }
    }

    /** 与 [gradingDecode] 互逆：sRGB 编码（白点以上沿斜率延伸）。 */
    fun gradingEncode(linearIn: Float): Float {
        var v = linearIn
        if (!v.isFinite()) v = 0f
        return when {
            v <= 0.0031308f -> v * 12.92f
            v >= 1f -> 1f + (v - 1f) * SRGB_SLOPE_WHITE
            else -> 1.055f * v.toDouble().pow(1.0 / 2.4).toFloat() - 0.055f
        }
    }

    private fun tilt(x: Float, y: Float): FloatArray = floatArrayOf(
        x * 1f + y * -0.5f,
        x * 0f + y * 1f,
        x * -1f + y * -0.5f,
    )

    /** 一个档的 (冷暖, 绿品, 明暗)，已叠加旧滑杆并钳到 ±1。 */
    fun bandValues(cfg: FotufilmCfg, band: Int): FloatArray = when (band) {
        SHADOWS -> floatArrayOf(
            clamp1(cfg.gradeShadowsWarmth),
            clamp1(cfg.gradeShadowsTint),
            clamp1(cfg.gradeShadowsLevel + cfg.gradeLift),
        )
        MIDTONES -> floatArrayOf(
            clamp1(cfg.gradeMidtonesWarmth),
            clamp1(cfg.gradeMidtonesTint),
            clamp1(cfg.gradeMidtonesLevel),
        )
        else -> floatArrayOf(
            clamp1(cfg.gradeHighlightsWarmth),
            clamp1(cfg.gradeHighlightsTint),
            clamp1(cfg.gradeHighlightsLevel + cfg.gradeGain),
        )
    }

    fun isBandNeutral(cfg: FotufilmCfg, band: Int): Boolean {
        val v = bandValues(cfg, band)
        return abs(v[0]) < 1e-6f && abs(v[1]) < 1e-6f && abs(v[2]) < 1e-6f
    }

    fun isLevelsAtRest(cfg: FotufilmCfg): Boolean {
        val b = if (cfg.blackPoint.isFinite()) cfg.blackPoint.coerceIn(0f, 0.5f) else 0f
        val w = if (cfg.whitePoint.isFinite()) cfg.whitePoint.coerceIn(0.5f, 1f) else 1f
        return abs(b) < 1e-6f && abs(w - 1f) < 1e-6f
    }

    fun isNeutral(cfg: FotufilmCfg): Boolean =
        isBandNeutral(cfg, SHADOWS) && isBandNeutral(cfg, MIDTONES) &&
            isBandNeutral(cfg, HIGHLIGHTS) && isLevelsAtRest(cfg)

    /**
     * 打包成核里的九个槽：[lift r,g,b, gain r,g,b, invGamma r,g,b]。
     * 三段全中性且输出色阶在零点时返回 null —— 一个槽都不发，宿主保持烘好的恒等配置。
     */
    fun packed(cfg: FotufilmCfg): FloatArray? = pack(
        bandValues(cfg, SHADOWS), bandValues(cfg, MIDTONES), bandValues(cfg, HIGHLIGHTS),
        cfg.blackPoint, cfg.whitePoint, cfg.gradeEncoded,
    )

    /**
     * 三段原始值打包（共享给引擎一的 Layer 2 调色板）：每段 [冷暖, 绿品, 明暗]（±1），
     * [blackPoint]/[whitePoint] 是输出色阶，[encoded] 为编码信号空间分级。全中性返回 null。
     */
    fun pack(
        sIn: FloatArray, mIn: FloatArray, hIn: FloatArray,
        blackPoint: Float = 0f, whitePoint: Float = 1f, encoded: Boolean = false,
    ): FloatArray? {
        val s = FloatArray(3) { clamp1(sIn.getOrElse(it) { 0f }) }
        val m = FloatArray(3) { clamp1(mIn.getOrElse(it) { 0f }) }
        val h = FloatArray(3) { clamp1(hIn.getOrElse(it) { 0f }) }
        val levelsAtRest = abs(if (blackPoint.isFinite()) blackPoint else 0f) < 1e-6f &&
            abs((if (whitePoint.isFinite()) whitePoint else 1f) - 1f) < 1e-6f
        val neutralBands = abs(s[0]) < 1e-6f && abs(s[1]) < 1e-6f && abs(s[2]) < 1e-6f &&
            abs(m[0]) < 1e-6f && abs(m[1]) < 1e-6f && abs(m[2]) < 1e-6f &&
            abs(h[0]) < 1e-6f && abs(h[1]) < 1e-6f && abs(h[2]) < 1e-6f
        if (neutralBands && levelsAtRest) return null

        val sTilt = tilt(s[0], s[1])
        val mTilt = tilt(m[0], m[1])
        val hTilt = tilt(h[0], h[1])

        // 阴影 tilt 的 Display P3 → sRGB 下限：保证从 Display P3 交付出去也不落进负值。
        val p3 = floatArrayOf(
            1.22494018f * sTilt[0] - 0.224940176f * sTilt[1],
            -0.042056955f * sTilt[0] + 1.04205695f * sTilt[1],
            -0.019637555f * sTilt[0] - 0.078636046f * sTilt[1] + 1.09827360f * sTilt[2],
        )
        val floor = min(min(sTilt[0], min(sTilt[1], sTilt[2])),
            min(p3[0], min(p3[1], p3[2])))

        val lift = FloatArray(3) { c -> SHADOW_LIFT * s[2] + SHADOW_TILT * (sTilt[c] - floor) }
        val gain = FloatArray(3) { c -> exp2(HIGHLIGHT_GAIN * h[2] + HIGHLIGHT_TILT * hTilt[c]) }
        val invGamma = FloatArray(3) { c -> exp2(-(MIDTONE_GAMMA * m[2] + MIDTONE_TILT * mTilt[c])) }

        // 输出色阶：黑点/白点在 sRGB 编码信号上给定，按各通道反伽马开根后折进 lift/gain。
        if (!levelsAtRest) {
            val blackEncoded = if (blackPoint.isFinite()) blackPoint.coerceIn(0f, 0.5f) else 0f
            val whiteEncoded = if (whitePoint.isFinite()) whitePoint.coerceIn(0.5f, 1f) else 1f
            val black = if (encoded) blackEncoded else gradingDecode(blackEncoded)
            val white = if (encoded) whiteEncoded else gradingDecode(whiteEncoded)
            for (c in 0..2) {
                val root = 1f / invGamma[c]
                val low = max(black, 0f).toDouble().pow(root.toDouble()).toFloat()
                val high = max(white, 0f).toDouble().pow(root.toDouble()).toFloat()
                lift[c] = low + (high - low) * lift[c]
                gain[c] = low + (high - low) * gain[c]
            }
        }

        return floatArrayOf(
            lift[0], lift[1], lift[2],
            gain[0], gain[1], gain[2],
            invGamma[0], invGamma[1], invGamma[2],
        )
    }

    // ================================================================ 实时预览（r171.9.61）

    /** 去掉分级后的配置：宿主先冲一张"未分级底片"，拖动调色板时只在这张底片上查表。 */
    fun withoutGrade(cfg: FotufilmCfg): FotufilmCfg {
        if (isNeutral(cfg) && !cfg.gradeEncoded) return cfg
        return cfg.copy(
            gradeShadowsWarmth = 0f, gradeShadowsTint = 0f, gradeShadowsLevel = 0f,
            gradeMidtonesWarmth = 0f, gradeMidtonesTint = 0f, gradeMidtonesLevel = 0f,
            gradeHighlightsWarmth = 0f, gradeHighlightsTint = 0f, gradeHighlightsLevel = 0f,
            gradeLift = 0f, gradeGain = 0f,
            blackPoint = 0f, whitePoint = 1f,
            gradeEncoded = false,
        )
    }

    /**
     * 成片与「底片 + 实时查表」是否逐像素等价（可以跳过松手后的整帧重冲）。
     * 胶片强度混合、印刷边框、片边、日期、水印、局部选区都在分级之后（或各自分段）
     * 叠加，分级只能整张盖上去做近似 —— 这些情况松手后仍由宿主重冲一枚精确成片。
     */
    fun plainOutput(cfg: FotufilmCfg): Boolean {
        val noDecor = (cfg.printFrame.isEmpty() || cfg.printFrame == "none") &&
            !cfg.rebateOn && !cfg.dateOn && !cfg.sptvOn
        // 扫描负片不经宿主：分级在客户端叠在底片之后、装饰之前，同样只要求无装饰
        if (cfg.scanNegative) return noDecor
        return noDecor && cfg.filmStrength >= 0.999f && !FotoFilmSelective.active(cfg)
    }

    /**
     * 预览用三张 256 项 8 位查找表：与宿主里 `lifted = v·(gain−lift)+lift;
     * pow(max(lifted,0), invGamma)` 同一套公式（线性光空间做，编码回 sRGB；
     * `gradeEncoded` 时直接在编码信号上做）。分级逐通道独立，所以 1D LUT 即精确。
     */
    fun previewLut(cfg: FotufilmCfg): Array<IntArray>? {
        val g = packed(cfg) ?: return null
        val enc = cfg.gradeEncoded
        val out = Array(3) { IntArray(256) }
        for (c in 0..2) {
            val lift = g[c]; val gain = g[3 + c]; val inv = g[6 + c]
            val arr = out[c]
            for (i in 0..255) {
                val coded = i / 255f
                val v = if (enc) coded else gradingDecode(coded)
                val lifted = v * (gain - lift) + lift
                val graded = if (inv == 1f) lifted else {
                    val m = if (lifted > 0f) lifted else 0f
                    Math.pow(m.toDouble(), inv.toDouble()).toFloat()
                }
                val oc = if (enc) graded else gradingEncode(graded)
                arr[i] = (oc * 255f + 0.5f).toInt().coerceIn(0, 255)
            }
        }
        return out
    }

    /**
     * 把已烘好的 8 位成片按当前分级就地重算（逐像素 3 次查表）。
     * [dst] 尺寸一致且可写时原地复用（拖动时每帧一张，省掉反复分配 6 MB）；
     * [cancel] 每 16 行问一次，过期帧提前退出并返回 null。分级为中性时返回 null。
     */
    fun applyPreview(
        base: Bitmap, cfg: FotufilmCfg, dst: Bitmap? = null, cancel: (() -> Boolean)? = null,
    ): Bitmap? {
        val lut = previewLut(cfg) ?: return null
        val w = base.width; val h = base.height
        if (w <= 0 || h <= 0) return null
        val reuse = dst != null && !dst.isRecycled && dst.isMutable && dst.width == w && dst.height == h
        val out = if (reuse) dst!! else Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val lr = lut[0]; val lg = lut[1]; val lb = lut[2]
        val row = IntArray(w)
        var y = 0
        while (y < h) {
            if (cancel != null && (y and 15) == 0 && cancel()) {
                if (!reuse) out.recycle()
                return null
            }
            base.getPixels(row, 0, w, 0, y, w, 1)
            for (x in 0 until w) {
                val p = row[x]
                row[x] = (p and -0x1000000) or
                    (lr[(p ushr 16) and 0xFF] shl 16) or
                    (lg[(p ushr 8) and 0xFF] shl 8) or
                    lb[p and 0xFF]
            }
            out.setPixels(row, 0, w, 0, y, w, 1)
            y++
        }
        return out
    }
}
