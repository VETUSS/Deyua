package com.spektra.android

import android.graphics.Bitmap
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * 柔光镜组（r171.9.56 接入；r171.9.57 换成上游物理模型）—— 对应上游 `DiffusionFilter`。
 *
 * 上一版为了「黑柔不抬黑」只拿 0.30 以上的高光做散射源，结果在暗调照片里几乎
 * 整幅低于阈值，看上去就是「选了也没效果」。上游的真实模型是**能量分配**，没有
 * 阈值：镜片把入射光按档位分成三份 —— 直射 `1 - g` 保持锐利，散射 `g · albedo`
 * 按粒子的 Airy 衍射斑落成光晕，吸收 `g · (1 - albedo)` 真的被吃掉。白柔
 * （albedo 0.92–0.97）几乎全散射成柔光；黑柔（albedo 0.50）一半被吸收，所以
 * 整体略压暗、只在亮部周围起晕，暗部不会被抬灰。
 *
 * 光晕不是一颗高斯：按上游 `DiffusionHalo` 取 10% / 96% 能量半径的几何中项作三
 * 档 σ，再按每通道（R 610 / G 545 / B 460 nm）解三档权重，叠出重尾衍射晕。
 * 粒径越大光晕越紧（glimmerglass 35 µm 紧而亮，fog 5 µm 铺满整幅）。
 *
 * 位置在镜头前（连同相机一起曝光），所以直接作用在送进宿主之前的源图上：
 * 8 位出片、16 位 TIFF、扫描负片三条路径天然带同一份柔光。
 */
object FotoFilmDiffusion {

    data class Family(
        val id: String,
        val label: String,
        val albedo: Float,
        val radiusUm: Float,
        val note: String,
    )

    val families: List<Family> = listOf(
        Family("none", "关闭", 0f, 0f, "不加柔光镜"),
        Family("pro-mist", "Pro-Mist", 0.95f, 12f, "白柔 · 高光扩散带薄雾"),
        Family("black-pro-mist", "Black Pro-Mist", 0.50f, 12f, "黑柔 · 只散高光不抬黑"),
        Family("glimmerglass", "Glimmerglass", 0.92f, 35f, "白柔 · 大颗粒光晕更紧更亮"),
        Family("black-glimmerglass", "Black Glimmerglass", 0.50f, 35f, "黑柔 · 大颗粒紧光晕"),
        Family("fog", "Fog", 0.97f, 5f, "白雾 · 细密整幅雾化"),
        Family("black-fog", "Black Fog", 0.50f, 5f, "黑雾 · 细密只绕高光"),
        Family("shitsukan", "Shitsukan 柔光", 0.90f, 12f, "MIT · 4-tap 场景线性柔光"),
    )

    /** 由「开源组件」页的 Shitsukan 开关控制；关掉后该类型不参与计算。 */
    @Volatile
    var shitsukanAllowed: Boolean = false

    /** 上游 `Grade`：interactedFraction（1/8、1/4、1/2、1、2 档）。 */
    val grades: List<Pair<Float, String>> = listOf(
        0.05f to "1/8",
        0.10f to "1/4",
        0.19f to "1/2",
        0.32f to "1",
        0.50f to "2",
    )

    /**
     * 档位 → 参与散射的光量比。
     *
     * 手机预览只有屏幕宽几百 dp，物理原值（1/2 档 0.19）在缩略观看下偏弱；乘 1.4
     * 后 1/2 档约 0.27、2 档约 0.70，既保持档位单调与「1/8 档最轻」的层级，又能
     * 在整屏预览上读出光晕。上限 0.94 保证直射份额不归零。
     */
    private const val GRADE_GAIN = 1.4f

    fun family(id: String): Family = families.firstOrNull { it.id == id } ?: families[0]

    fun gradeLabel(f: Float): String =
        grades.minByOrNull { abs(it.first - f) }?.second ?: "%.2f".format(f)

    fun active(cfg: FotufilmCfg): Boolean {
        if (cfg.diffusionFamily == "shitsukan" && !shitsukanAllowed) return false
        return cfg.diffusionFamily != "none" && cfg.diffusionGrade > 1e-4f && cfg.diffusionStrength > 1e-3f
    }

    // ---- sRGB 8bit ↔ 线性光 查表 ----
    private val decode = FloatArray(256) { i ->
        val c = i / 255f
        if (c <= 0.04045f) c / 12.92f else ((c + 0.055f) / 1.055f).pow(2.4f)
    }
    private const val LUT_N = 4096
    private val encodeLut = IntArray(LUT_N + 1) { i ->
        val v = i.toFloat() / LUT_N
        val e = if (v <= 0.0031308f) v * 12.92f else 1.055f * v.pow(1f / 2.4f) - 0.055f
        (e * 255f).roundToInt().coerceIn(0, 255)
    }

    private fun encode8(lin: Float): Int {
        val v = lin.coerceIn(0f, 1f)
        return encodeLut[(v * LUT_N).roundToInt().coerceIn(0, LUT_N)]
    }

    // ============================================================
    // 光晕轮廓：上游 DiffusionHalo 的 Kotlin 移植（只算一次，按粒径/焦距/像素宽缓存）
    // ============================================================
    private class Halo(val sigmas: FloatArray, val weights: Array<FloatArray>)

    private val haloCache = HashMap<String, Halo>()

    /** 三条记录的中心波长（R/G/B 层的灵敏度质心，近似值）。 */
    private val WAVELENGTHS = floatArrayOf(610f, 545f, 460f)
    private const val SIZE_SPREAD = 0.45f

    private fun haloOf(radiusUm: Float, focalMm: Float, pixelPitchMm: Float): Halo {
        val key = "%.3f|%.2f|%.6f".format(radiusUm, focalMm, pixelPitchMm)
        synchronized(haloCache) { haloCache[key] }?.let { return it }

        fun energy(radiusPx: Float, lambda: Float): Float {
            if (radiusPx <= 0f) return 0f
            val theta = radiusPx * pixelPitchMm / max(focalMm, 1e-3f)
            var total = 0f
            var weight = 0f
            for (step in -3..3) {
                val z = step * SIZE_SPREAD
                val rUm = radiusUm * exp(z)
                val w = exp(-0.5f * z * z)
                weight += w
                total += w * airyEnergyWithin(2f * PI.toFloat() * rUm * 1000f * theta / lambda)
            }
            return if (weight > 0f) (total / weight).coerceIn(0f, 1f) else 0f
        }

        fun quantile(fraction: Float, lambda: Float): Float {
            var low = 0f
            var high = 1f
            while (energy(high, lambda) < fraction && high < 1e6f) high *= 2f
            for (i in 0 until 40) {
                val mid = 0.5f * (low + high)
                if (energy(mid, lambda) < fraction) low = mid else high = mid
            }
            return 0.5f * (low + high)
        }

        fun sigmaFor(p: Float, lambda: Float): Float =
            quantile(p, lambda) / sqrt(-2f * ln(1f - p))

        fun meanSigma(p: Float): Float {
            var s = 0f
            for (l in WAVELENGTHS) s += sigmaFor(p, l)
            return s / WAVELENGTHS.size
        }

        val tight = meanSigma(0.10f).coerceIn(0.5f, 512f)
        val wide = meanSigma(0.96f).coerceIn(tight, 512f)
        val sigmas = floatArrayOf(tight, sqrt(tight * wide), wide)
        val reach = sigmas[2] * 3f
        val weights = Array(3) { ch ->
            val fitted = solveWeights(sigmas, reach) { r -> energy(r, WAVELENGTHS[ch]) }
            val total = fitted[0] + fitted[1] + fitted[2]
            if (total > 0f) FloatArray(3) { fitted[it] / total } else floatArrayOf(1f, 0f, 0f)
        }
        val halo = Halo(sigmas, weights)
        synchronized(haloCache) {
            if (haloCache.size > 48) haloCache.clear()
            haloCache[key] = halo
        }
        return halo
    }

    /** 48 点对数半径网格上的非负最小二乘（投影坐标下降，同上游 `solveWeights`）。 */
    private fun solveWeights(sigmas: FloatArray, reachPx: Float, profile: (Float) -> Float): FloatArray {
        val samples = 48
        val smallest = max(sigmas[0], 1e-3f) * 0.15f
        val largest = max(reachPx, smallest * 2f)
        val radii = FloatArray(samples) { i ->
            smallest * (largest / smallest).pow(i.toFloat() / (samples - 1))
        }
        val target = FloatArray(samples) { profile(radii[it]) }
        val basis = Array(3) { k ->
            FloatArray(samples) { i ->
                val s = sigmas[k]
                if (s > 0f) 1f - exp(-(radii[i] * radii[i]) / (2f * s * s)) else 0f
            }
        }
        var w = floatArrayOf(1f / 3f, 1f / 3f, 1f / 3f)
        fun cost(v: FloatArray): Float {
            var total = 0f
            for (i in 0 until samples) {
                val m = v[0] * basis[0][i] + v[1] * basis[1][i] + v[2] * basis[2][i]
                val d = m - target[i]
                total += d * d
            }
            return total
        }
        var step = 0.25f
        var best = cost(w)
        for (iter in 0 until 400) {
            var improved = false
            for (k in 0 until 3) {
                for (signed in 0 until 2) {
                    val trial = w.copyOf()
                    trial[k] = max(trial[k] + (if (signed == 0) step else -step), 0f)
                    val sum = trial[0] + trial[1] + trial[2]
                    if (sum > 1f) for (j in 0 until 3) trial[j] /= sum
                    val c = cost(trial)
                    if (c < best) { best = c; w = trial; improved = true }
                }
            }
            if (!improved) {
                step *= 0.5f
                if (step < 1e-4f) break
            }
        }
        return w
    }

    private fun airyEnergyWithin(u: Float): Float {
        if (u <= 0f) return 0f
        val j0 = besselJ0(u)
        val j1 = besselJ1(u)
        return (1f - j0 * j0 - j1 * j1).coerceIn(0f, 1f)
    }

    // Abramowitz & Stegun 有理近似（同上游）
    private fun besselJ0(x: Float): Float {
        val ax = abs(x)
        if (ax < 3f) {
            val y = (x / 3f) * (x / 3f)
            return 1f - y * (2.2499997f - y * (1.2656208f - y * (0.3163866f - y * (0.0444479f - y * (0.0039444f - y * 0.00021f)))))
        }
        val z = 3f / ax
        val amp = 0.79788456f - z * (0.00000077f + z * (0.00552740f + z * (0.00009512f - z * (0.00137237f - z * (0.00072805f - z * 0.00014476f)))))
        val ph = ax - 0.78539816f - z * (0.04166397f + z * (0.00003954f - z * (0.00262573f - z * (0.00054125f + z * (0.00029333f - z * 0.00013558f)))))
        return amp * cos(ph) / sqrt(ax)
    }

    private fun besselJ1(x: Float): Float {
        val ax = abs(x)
        if (ax < 3f) {
            val y = (x / 3f) * (x / 3f)
            return x * (0.5f - y * (0.56249985f - y * (0.21093573f - y * (0.03954289f - y * (0.00443319f - y * (0.00031761f - y * 0.00001109f))))))
        }
        val z = 3f / ax
        val amp = 0.79788456f + z * (0.00000156f + z * (0.01659667f + z * (0.00017105f - z * (0.00249511f - z * (0.00113653f - z * 0.00020033f)))))
        val ph = ax - 2.35619449f + z * (0.12499612f + z * (0.00005650f - z * (0.00637879f - z * (0.00074348f + z * (0.00079824f - z * 0.00029166f)))))
        return amp * cos(ph) / sqrt(ax)
    }

    // ============================================================
    // 盒式模糊（三次 ≈ 高斯）
    // ============================================================
    private fun boxH(src: FloatArray, dst: FloatArray, w: Int, h: Int, r: Int) {
        val inv = 1f / (2 * r + 1)
        for (y in 0 until h) {
            val row = y * w
            var sum = 0f
            for (i in -r..r) sum += src[row + i.coerceIn(0, w - 1)]
            for (x in 0 until w) {
                dst[row + x] = sum * inv
                sum += src[row + (x + r + 1).coerceIn(0, w - 1)] - src[row + (x - r).coerceIn(0, w - 1)]
            }
        }
    }

    private fun boxV(src: FloatArray, dst: FloatArray, w: Int, h: Int, r: Int) {
        val inv = 1f / (2 * r + 1)
        for (x in 0 until w) {
            var sum = 0f
            for (i in -r..r) sum += src[i.coerceIn(0, h - 1) * w + x]
            for (y in 0 until h) {
                dst[y * w + x] = sum * inv
                sum += src[(y + r + 1).coerceIn(0, h - 1) * w + x] - src[(y - r).coerceIn(0, h - 1) * w + x]
            }
        }
    }

    /** 三次盒式模糊到 out；scratchA/B 复用，避免每次分配。 */
    private fun gaussBlur(input: FloatArray, out: FloatArray, w: Int, h: Int, r: Int,
                          scratchA: FloatArray, scratchB: FloatArray) {
        if (r <= 0) { input.copyInto(out); return }
        boxH(input, scratchA, w, h, r); boxV(scratchA, scratchB, w, h, r)
        boxH(scratchB, scratchA, w, h, r); boxV(scratchA, out, w, h, r)
        boxH(out, scratchA, w, h, r); boxV(scratchA, out, w, h, r)
    }

    // ============================================================
    // 对整幅图做柔光；关闭时原样返回（不复制）
    // ============================================================
    fun apply(src: Bitmap, cfg: FotufilmCfg): Bitmap {
        if (!active(cfg)) return src
        if (cfg.diffusionFamily == "shitsukan") return applyShitsukan(src, cfg)
        val fam = family(cfg.diffusionFamily)
        // 有效散射份额 g：档位 × 强度 × 感知增益
        val g = (cfg.diffusionGrade * cfg.diffusionStrength * GRADE_GAIN).coerceIn(0f, 0.94f)
        val focal = cfg.diffusionFocal.coerceIn(18f, 200f)
        val w = src.width
        val h = src.height
        if (w < 8 || h < 8) return src

        val direct = 1f - g
        val scattered = g * fam.albedo

        // 像素间距：按 36 mm 片宽折算；σ 换算到全分辨率像素。光晕在低分辨率工作图上做。
        val pixelPitchMm = 36f / w
        val halo = haloOf(fam.radiusUm, focal, pixelPitchMm)

        val workMax = 820
        val ratio = if (max(w, h) > workMax) workMax.toFloat() / max(w, h) else 1f
        val sw = max(8, (w * ratio).roundToInt())
        val sh = max(8, (h * ratio).roundToInt())
        val work = if (sw == w && sh == h) src else Bitmap.createScaledBitmap(src, sw, sh, true)
        val wp = IntArray(sw * sh)
        work.getPixels(wp, 0, sw, 0, 0, sw, sh)
        if (work !== src) work.recycle()

        // 线性光三通道源
        val n = sw * sh
        val srcR = FloatArray(n); val srcG = FloatArray(n); val srcB = FloatArray(n)
        for (i in 0 until n) {
            val c = wp[i]
            srcR[i] = decode[(c ushr 16) and 0xFF]
            srcG[i] = decode[(c ushr 8) and 0xFF]
            srcB[i] = decode[c and 0xFF]
        }

        val haloR = FloatArray(n); val haloG = FloatArray(n); val haloB = FloatArray(n)
        val hSrc = FloatArray(n)
        val scratchA = FloatArray(n)
        val scratchB = FloatArray(n)
        val blurred = FloatArray(n)
        for (k in 0 until 3) {
            val sigWork = max(0.35f, halo.sigmas[k] * ratio)
            // 三次盒式模糊半径：使等效高斯 σ ≈ sigWork
            val r = max(1, ((sqrt(4f * sigWork * sigWork + 1f) - 1f) / 2f).roundToInt())
            for (ch in 0 until 3) {
                val weight = halo.weights[ch][k]
                if (weight <= 1e-4f) continue
                val source = when (ch) { 0 -> srcR; 1 -> srcG; else -> srcB }
                source.copyInto(hSrc)
                gaussBlur(hSrc, blurred, sw, sh, r, scratchA, scratchB)
                val hc = when (ch) { 0 -> haloR; 1 -> haloG; else -> haloB }
                for (i in 0 until n) hc[i] += weight * blurred[i]
            }
        }

        // 合回全分辨率：out = 直射 × 源 + 散射 × 光晕（双线性上采样）
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val bandRows = 64
        val outBuf = IntArray(w * min(bandRows, h))
        val fx = sw.toFloat() / w
        val fy = sh.toFloat() / h
        var y0 = 0
        while (y0 < h) {
            val rows = min(bandRows, h - y0)
            val inBuf = IntArray(w * rows)
            src.getPixels(inBuf, 0, w, 0, y0, w, rows)
            var oi = 0
            for (yy in 0 until rows) {
                val gfy = ((y0 + yy) * fy).coerceIn(0f, sh - 1f)
                val iy = gfy.toInt()
                val iy1 = min(sh - 1, iy + 1)
                val ty = gfy - iy
                val row0 = iy * sw
                val row1 = iy1 * sw
                for (x in 0 until w) {
                    val gfx = (x * fx).coerceIn(0f, sw - 1f)
                    val ix = gfx.toInt()
                    val ix1 = min(sw - 1, ix + 1)
                    val tx = gfx - ix
                    val a = row0 + ix; val b = row0 + ix1; val c = row1 + ix; val d = row1 + ix1
                    val w00 = (1f - tx) * (1f - ty); val w10 = tx * (1f - ty)
                    val w01 = (1f - tx) * ty; val w11 = tx * ty
                    val hr = haloR[a] * w00 + haloR[b] * w10 + haloR[c] * w01 + haloR[d] * w11
                    val hg = haloG[a] * w00 + haloG[b] * w10 + haloG[c] * w01 + haloG[d] * w11
                    val hb = haloB[a] * w00 + haloB[b] * w10 + haloB[c] * w01 + haloB[d] * w11
                    val p = inBuf[oi]
                    val lr = decode[(p ushr 16) and 0xFF]
                    val lg = decode[(p ushr 8) and 0xFF]
                    val lb = decode[p and 0xFF]
                    val rr = encode8(lr * direct + hr * scattered)
                    val rg = encode8(lg * direct + hg * scattered)
                    val rb = encode8(lb * direct + hb * scattered)
                    outBuf[oi] = (0xFF shl 24) or (rr shl 16) or (rg shl 8) or rb
                    oi++
                }
            }
            out.setPixels(outBuf, 0, w, 0, y0, w, rows)
            y0 += rows
        }
        return out
    }

    // ============================================================
    // Shitsukan Diffusion Kit 1.0.2（MIT · Stephan Wagner）配方移植
    // ------------------------------------------------------------
    // 照搬上游 dctl/HighlightExtract.dctl 与 dctl/ProMistVeil.dctl 的公式，
    // 并把 Resolve 节点树里的「4 级几何递增半径 bloom + 加法混合」落到盒式高斯：
    //   Tap 1/2/3/4 半径比 1:2:4:8，增益 0.50/0.35/0.20/0.10（上游默认预设）。
    // 全部在线性光里做，最后才编码回 sRGB 8bit；不依赖 Resolve / Metal。
    // ============================================================
    private fun softstep(a: Float, b: Float, x: Float): Float {
        val t = ((x - a) / (b - a)).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    private fun applyShitsukan(src: Bitmap, cfg: FotufilmCfg): Bitmap {
        val w = src.width; val h = src.height
        if (w < 8 || h < 8) return src
        val workMax = 820
        val ratio = if (max(w, h) > workMax) workMax.toFloat() / max(w, h) else 1f
        val sw = max(8, (w * ratio).roundToInt())
        val sh = max(8, (h * ratio).roundToInt())
        val work = if (sw == w && sh == h) src else Bitmap.createScaledBitmap(src, sw, sh, true)
        val wp = IntArray(sw * sh)
        work.getPixels(wp, 0, sw, 0, 0, sw, sh)
        if (work !== src) work.recycle()

        val n = sw * sh
        val r = FloatArray(n); val g = FloatArray(n); val b = FloatArray(n)
        val hlR = FloatArray(n); val hlG = FloatArray(n); val hlB = FloatArray(n)
        val threshold = cfg.shitsukanThreshold
        val softness = cfg.shitsukanSoftness.coerceAtLeast(0.001f)
        for (i in 0 until n) {
            val c = wp[i]
            val cr = decode[(c ushr 16) and 0xFF]
            val cg = decode[(c ushr 8) and 0xFF]
            val cb = decode[c and 0xFF]
            r[i] = cr; g[i] = cg; b[i] = cb
            // HighlightExtract：软阈值高光隔离
            val luma = 0.2126f * cr + 0.7152f * cg + 0.0722f * cb
            val m = softstep(threshold - softness, threshold + softness, luma)
            hlR[i] = cr * m; hlG[i] = cg * m; hlB[i] = cb * m
        }

        // 四级 bloom：1× / 2× / 4× / 8× 半径，0.50 / 0.35 / 0.20 / 0.10 权重
        val tapGains = floatArrayOf(0.50f, 0.35f, 0.20f, 0.10f)
        val tapRatios = floatArrayOf(1f, 2f, 4f, 8f)
        val baseSigma = max(1.1f, 2.0f * cfg.shitsukanRadius * sw / 820f)
        val bloomGain = cfg.diffusionStrength * cfg.diffusionGrade * 3.2f * cfg.shitsukanBloomGain
        val scratchA = FloatArray(n); val scratchB = FloatArray(n); val blurred = FloatArray(n)
        val accR = FloatArray(n); val accG = FloatArray(n); val accB = FloatArray(n)
        for (t in 0 until 3) {
            val sig = max(0.4f, baseSigma * tapRatios[t])
            val rad = max(1, ((sqrt(4f * sig * sig + 1f) - 1f) / 2f).roundToInt())
            val srcC = when (t) { 0 -> hlR; 1 -> hlG; else -> hlB }
            val accC = when (t) { 0 -> accR; 1 -> accG; else -> accB }
            for (tap in 0 until 4) {
                val rw = (rad * tapRatios[tap].toInt()).coerceAtLeast(1)
                gaussBlur(srcC, blurred, sw, sh, rw, scratchA, scratchB)
                val k = tapGains[tap] * bloomGain
                for (i in 0 until n) accC[i] += k * blurred[i]
            }
        }

        // ProMistVeil：高光去饱和 + 黑位抑制的薄雾。
        // 与上游主路径一致：仅在 820px 工作图上算 4-tap bloom，
        // 再按 64 行带把 bloom 双线性上采样回全分辨率与原图线性相加，
        // 避免整幅降采样放大把导出照片糊掉。
        val veil = cfg.shitsukanVeil * cfg.diffusionStrength
        val hStart = cfg.shitsukanHighlightStart
        val desat = cfg.shitsukanDesat
        val bSuppress = cfg.shitsukanBlackSuppress
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val bandRows = 64
        val outBuf = IntArray(w * min(bandRows, h))
        val fx = sw.toFloat() / w
        val fy = sh.toFloat() / h
        var y0 = 0
        while (y0 < h) {
            val rows = min(bandRows, h - y0)
            val inBuf = IntArray(w * rows)
            src.getPixels(inBuf, 0, w, 0, y0, w, rows)
            var oi = 0
            for (yy in 0 until rows) {
                val gfy = ((y0 + yy) * fy).coerceIn(0f, sh - 1f)
                val iy = gfy.toInt()
                val iy1 = min(sh - 1, iy + 1)
                val ty = gfy - iy
                val row0 = iy * sw
                val row1 = iy1 * sw
                for (x in 0 until w) {
                    val gfx = (x * fx).coerceIn(0f, sw - 1f)
                    val ix = gfx.toInt()
                    val ix1 = min(sw - 1, ix + 1)
                    val tx = gfx - ix
                    val a = row0 + ix; val b0 = row0 + ix1
                    val c = row1 + ix; val d = row1 + ix1
                    val w00 = (1f - tx) * (1f - ty); val w10 = tx * (1f - ty)
                    val w01 = (1f - tx) * ty; val w11 = tx * ty
                    val br = accR[a] * w00 + accR[b0] * w10 + accR[c] * w01 + accR[d] * w11
                    val bg = accG[a] * w00 + accG[b0] * w10 + accG[c] * w01 + accG[d] * w11
                    val bb = accB[a] * w00 + accB[b0] * w10 + accB[c] * w01 + accB[d] * w11
                    val p = inBuf[oi]
                    val cr = (decode[(p ushr 16) and 0xFF] + br).coerceIn(0f, 1.3f)
                    val cg = (decode[(p ushr 8) and 0xFF] + bg).coerceIn(0f, 1.3f)
                    val cb = (decode[p and 0xFF] + bb).coerceIn(0f, 1.3f)
                    val luma = 0.2126f * cr + 0.7152f * cg + 0.0722f * cb
                    val hi = softstep(hStart, hStart + 0.25f, luma)
                    val dk = desat * hi
                    val dr = cr + (luma - cr) * dk
                    val dg = cg + (luma - cg) * dk
                    val db = cb + (luma - cb) * dk
                    val shadowProtect = softstep(0f, 0.15f, luma)
                    val veilAmt = veil * ((1f - shadowProtect) * bSuppress + shadowProtect)
                    outBuf[oi] = (0xFF shl 24) or
                        (encode8(dr + veilAmt) shl 16) or
                        (encode8(dg + veilAmt) shl 8) or
                        encode8(db + veilAmt)
                    oi++
                }
            }
            out.setPixels(outBuf, 0, w, 0, y0, w, rows)
            y0 += rows
        }
        return out
    }
}
