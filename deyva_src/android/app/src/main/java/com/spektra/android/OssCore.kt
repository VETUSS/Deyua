package com.spektra.android

import android.content.Context
import android.graphics.Bitmap
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * 开源组件接入层（r171.9.98）。
 *
 * 把 Lumi 400 致谢文件里列出的开源算法、字体、光谱数据库与外部纸包容器
 * 集中成一套可开关、可持久化的功能，而不只是写进「关于」页的致谢文字：
 *  · Depth Anything V2 Small（Apache-2.0）/ Base（CC BY-NC 4.0，仅非商业自用）→ 深度估计模型切换
 *  · Shitsukan Diffusion Kit（MIT）→ 4-tap 场景线性柔光配方（见 FotoFilmDiffusion）
 *  · BirdColorBase（MIT）→ 32 条真实羽毛反射光谱色卡
 *  · Oklab（MIT / 公有领域）→ 独立明度 / 彩度 / 色相调色空间
 *  · CIE 标准光源 + 肤色保护 → 白平衡增益与光谱染色
 *  · Barlow Semi Condensed / Glow Sans SC Condensed（OFL 1.1）→ 仪表字体
 *  · ExternalPaperContainer（MIT）→ 外部相纸包导入 / 导出
 *  · USGS / NIST / Dorin / Munsell / UEF 光谱表 → 自定义光谱 CSV 导入
 *
 * 所有开关的默认值都是关闭（除 Shitsukan 配方本身作为可选柔光类型存在），
 * 不动用户原有配方与画面；打开哪一条，哪一条才真正参与计算。
 */

// ================================================================ 状态与持久化

data class OssState(
    val depthModel: String = "midas",          // midas | depth_anything_v2
    val depthBokeh: Boolean = false,           // 对当前照片应用深度虚化（预览与导出一致）
    val depthAperture: Float = 2.8f,           // 模拟光圈 f/1.4 .. f/16
    val depthFocusX: Float = 0.5f,
    val depthFocusY: Float = 0.5f,
    val depthTapFocus: Boolean = true,      // 在照片预览上点选物体定焦点（默认开，打开虚化即可点选）
    val shitsukan: Boolean = false,            // 允许在柔光镜组里选 Shitsukan
    val bird: Boolean = false,                 // BirdColorBase 光谱染色
    val birdIndex: Int = 0,
    val birdStrength: Float = 0.35f,
    val skinProtect: Boolean = true,
    val oklab: Boolean = false,                // Oklab L/C/h 调色
    val oklabL: Float = 0f,                    // -0.20 .. 0.20
    val oklabC: Float = 1f,                    // 0.40 .. 1.80
    val oklabH: Float = 0f,                    // -180 .. 180 度
    val illuminant: String = "none",           // none | D65 | D50 | A | F11
    val illuminantStrength: Float = 0.5f,
    val fontMode: String = "default",          // default | barlow_glow
    val paperEnabled: Boolean = false,
    val selectedPaperId: String = "",
    val spectralImport: Boolean = false,
    val importedIndex: Int = 0,
)

object OssPrefs {
    private const val PREF = "deyva_oss_lab"
    const val DEPTH_MIDAS = "midas"
    const val DEPTH_ANYTHING_V2 = "depth_anything_v2"
    const val DEPTH_ANYTHING_V2_BASE = "depth_anything_v2_base"

    fun depthModelAsset(key: String): String = when (key) {
        DEPTH_ANYTHING_V2 -> com.hinnka.mycamera.ml.DepthEstimator.MODEL_DEPTH_ANYTHING_V2
        DEPTH_ANYTHING_V2_BASE -> com.hinnka.mycamera.ml.DepthEstimator.MODEL_DEPTH_ANYTHING_V2_BASE
        else -> com.hinnka.mycamera.ml.DepthEstimator.MODEL_MIDAS
    }
    const val FONT_DEFAULT = "default"
    const val FONT_BARLOW_GLOW = "barlow_glow"

    fun load(ctx: Context): OssState {
        val p = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        return OssState(
            depthModel = p.getString("depthModel", DEPTH_MIDAS) ?: DEPTH_MIDAS,
            depthBokeh = p.getBoolean("depthBokeh", false),
            depthAperture = p.getFloat("depthAperture", 2.8f),
            depthFocusX = p.getFloat("depthFocusX", 0.5f),
            depthFocusY = p.getFloat("depthFocusY", 0.5f),
            depthTapFocus = p.getBoolean("depthTapFocus", true),
            shitsukan = p.getBoolean("shitsukan", false),
            bird = p.getBoolean("bird", false),
            birdIndex = p.getInt("birdIndex", 0),
            birdStrength = p.getFloat("birdStrength", 0.35f),
            skinProtect = p.getBoolean("skinProtect", true),
            oklab = p.getBoolean("oklab", false),
            oklabL = p.getFloat("oklabL", 0f),
            oklabC = p.getFloat("oklabC", 1f),
            oklabH = p.getFloat("oklabH", 0f),
            illuminant = p.getString("illuminant", "none") ?: "none",
            illuminantStrength = p.getFloat("illuminantStrength", 0.5f),
            fontMode = p.getString("fontMode", FONT_DEFAULT) ?: FONT_DEFAULT,
            paperEnabled = p.getBoolean("paperEnabled", false),
            selectedPaperId = p.getString("selectedPaperId", "") ?: "",
            spectralImport = p.getBoolean("spectralImport", false),
            importedIndex = p.getInt("importedIndex", 0),
        )
    }

    fun save(ctx: Context, s: OssState) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().apply {
            putString("depthModel", s.depthModel)
            putBoolean("depthBokeh", s.depthBokeh)
            putFloat("depthAperture", s.depthAperture)
            putFloat("depthFocusX", s.depthFocusX)
            putFloat("depthFocusY", s.depthFocusY)
            putBoolean("depthTapFocus", s.depthTapFocus)
            putBoolean("shitsukan", s.shitsukan)
            putInt("birdIndex", s.birdIndex)
            putFloat("birdStrength", s.birdStrength)
            putBoolean("skinProtect", s.skinProtect)
            putFloat("oklabL", s.oklabL)
            putFloat("oklabC", s.oklabC)
            putFloat("oklabH", s.oklabH)
            putString("illuminant", s.illuminant)
            putFloat("illuminantStrength", s.illuminantStrength)
            putString("fontMode", s.fontMode)
            putBoolean("paperEnabled", s.paperEnabled)
            putString("selectedPaperId", s.selectedPaperId)
            putBoolean("spectralImport", s.spectralImport)
            putInt("importedIndex", s.importedIndex)
            // 两个主开关单独写，方便外部直接切
            putBoolean("bird", s.bird)
            putBoolean("oklab", s.oklab)
            apply()
        }
    }
}

// ================================================================ 光谱与色彩数学

/** Wyman / Sloan / Shirley 2013 的 CIE 1931 2° 观察者解析拟合（无原始数据拷贝）。 */
private fun cieX(lam: Float): Float {
    fun g(mu: Float, s1: Float, s2: Float): Float {
        val t = (lam - mu) / (if (lam < mu) s1 else s2)
        return exp(-0.5f * t * t)
    }
    return 1.056f * g(599.8f, 37.9f, 31.0f) +
        0.362f * g(442.0f, 16.0f, 26.7f) -
        0.065f * g(501.1f, 20.4f, 26.2f)
}

private fun cieY(lam: Float): Float {
    fun g(mu: Float, s1: Float, s2: Float): Float {
        val t = (lam - mu) / (if (lam < mu) s1 else s2)
        return exp(-0.5f * t * t)
    }
    return 0.821f * g(568.8f, 46.9f, 40.5f) + 0.286f * g(530.9f, 16.3f, 31.1f)
}

private fun cieZ(lam: Float): Float {
    fun g(mu: Float, s1: Float, s2: Float): Float {
        val t = (lam - mu) / (if (lam < mu) s1 else s2)
        return exp(-0.5f * t * t)
    }
    return 1.217f * g(437.0f, 11.8f, 36.0f) + 0.681f * g(459.0f, 26.0f, 13.8f)
}

/** 普朗克辐射近似，用于解析生成 CIE 标准光源 D65 / D50 / A 的相对光谱功率。 */
private fun planck(lam: Float, kelvin: Float): Float {
    val l = lam * 1e-9
    return (1.0 / (l.toDouble().pow(5) * (exp(0.01438777 / (l * kelvin)) - 1.0))).toFloat()
}

private fun illuminantSpd(name: String, lam: Float): Float = when (name) {
    "D65" -> planck(lam, 6504f)
    "D50" -> planck(lam, 5003f)
    "A" -> planck(lam, 2856f)
    // F11：窄带三峰荧光灯的解析近似（436 / 545 / 611 nm）
    "F11" -> {
        fun band(mu: Float, w: Float) = exp(-0.5f * ((lam - mu) / w) * ((lam - mu) / w))
        0.85f * band(436f, 10f) + 1.00f * band(545f, 18f) + 0.62f * band(611f, 12f) + 0.03f
    }
    else -> 1f
}

// Bradford 完整色适应矩阵（LMS 锥响应空间），比 sRGB 对角 von Kries 近似准确。
private val BRADFORD = floatArrayOf(
    0.8951f, 0.2664f, -0.1614f,
    -0.7502f, 1.7135f, 0.0367f,
    0.0389f, -0.0685f, 1.0296f,
)
private val BRADFORD_INV = floatArrayOf(
    0.9869929f, -0.1470543f, 0.1599627f,
    0.4323053f, 0.5183603f, 0.0492912f,
    -0.0085287f, 0.0400428f, 0.9684867f,
)
private val LINRGB_TO_XYZ = floatArrayOf(
    0.4124564f, 0.3575761f, 0.1804375f,
    0.2126729f, 0.7151522f, 0.0721750f,
    0.0193339f, 0.1191920f, 0.9503041f,
)
private val XYZ_TO_LINRGB = floatArrayOf(
    3.2404542f, -1.5371385f, -0.4985314f,
    -0.9692660f, 1.8760108f, 0.0415560f,
    0.0556434f, -0.2040259f, 1.0572252f,
)

private fun mul3(a: FloatArray, b: FloatArray): FloatArray {
    val o = FloatArray(9)
    for (r in 0..2) for (c in 0..2) {
        o[r * 3 + c] = a[r * 3] * b[c] + a[r * 3 + 1] * b[3 + c] + a[r * 3 + 2] * b[6 + c]
    }
    return o
}

private fun mul3v(m: FloatArray, v: FloatArray): FloatArray = floatArrayOf(
    m[0] * v[0] + m[1] * v[1] + m[2] * v[2],
    m[3] * v[0] + m[4] * v[1] + m[5] * v[2],
    m[6] * v[0] + m[7] * v[1] + m[8] * v[2],
)

private fun diag3(v: FloatArray): FloatArray = floatArrayOf(
    v[0], 0f, 0f,
    0f, v[1], 0f,
    0f, 0f, v[2],
)

private val xyzCache = java.util.concurrent.ConcurrentHashMap<String, FloatArray>()
private val matrixCache = java.util.concurrent.ConcurrentHashMap<String, FloatArray>()

/** CIE 1931 2° 标准光源白点（Y=1）；D65 / D50 取标准表值，避免黑体近似带来的色偏。 */
private val D65_WHITE = floatArrayOf(0.95047f, 1f, 1.08883f)
private val D50_WHITE = floatArrayOf(0.96422f, 1f, 0.82521f)

/** 光源相对功率 × CIE 1931 观察者 → 归一化到 Y=1 的相对 XYZ 白点。 */
private fun illuminantXYZ(name: String): FloatArray {
    xyzCache[name]?.let { return it }
    if (name == "D65") return D65_WHITE.also { xyzCache[name] = it }
    if (name == "D50") return D50_WHITE.also { xyzCache[name] = it }
    var x = 0f; var y = 0f; var z = 0f
    for (lam in 400..700 step 5) {
        val f = lam.toFloat()
        val e = illuminantSpd(name, f)
        x += cieX(f) * e; y += cieY(f) * e; z += cieZ(f) * e
    }
    val inv = 1f / max(1e-6f, y)
    return floatArrayOf(x * inv, 1f, z * inv).also { xyzCache[name] = it }
}

/**
 * CIE 光源 → 线性 sRGB 的完整 Bradford 色适应矩阵（行优先 3×3）。
 *
 * 输入是在 [name] 光源下拍摄/测得的线性 RGB（R=G=B 对应 [name] 白点），
 * 输出是校正到 D65 参考白后的线性 RGB（白点 (1,1,1)）：
 *   M = XYZ→RGB · (B⁻¹ · diag(cDst/cSrc) · B) · RGB→XYZ · diag(whiteSrcRGB)
 * 其中 whiteSrcRGB = XYZ→RGB · XYZ_src，保证源白点精确落到 (1,1,1)。
 * D65 / none 本身即参考白，返回精确单位阵。
 */
fun illuminantMatrix(name: String): FloatArray {
    if (name == "none" || name == "D65") {
        return floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f)
    }
    matrixCache[name]?.let { return it }
    val xyzSrc = illuminantXYZ(name)
    val cSrc = mul3v(BRADFORD, xyzSrc)
    val cDst = mul3v(BRADFORD, illuminantXYZ("D65"))
    val adapt = diag3(floatArrayOf(
        cDst[0] / max(1e-6f, cSrc[0]),
        cDst[1] / max(1e-6f, cSrc[1]),
        cDst[2] / max(1e-6f, cSrc[2]),
    ))
    val bradford = mul3(mul3(BRADFORD_INV, adapt), BRADFORD)
    val whiteSrcRGB = mul3v(XYZ_TO_LINRGB, xyzSrc)
    val safeWhite = diag3(floatArrayOf(
        max(1e-3f, whiteSrcRGB[0]),
        max(1e-3f, whiteSrcRGB[1]),
        max(1e-3f, whiteSrcRGB[2]),
    ))
    val m = mul3(mul3(XYZ_TO_LINRGB, mul3(bradford, LINRGB_TO_XYZ)), safeWhite)
    return m.also { matrixCache[name] = it }
}

private fun linearToOklab(r: Float, g: Float, b: Float): FloatArray {
    val l = 0.41222147f * r + 0.53633254f * g + 0.05144599f * b
    val m = 0.21190350f * r + 0.68069955f * g + 0.10739696f * b
    val s = 0.08830246f * r + 0.28171884f * g + 0.62997870f * b
    val l_ = cbrt(l.coerceAtLeast(0f))
    val m_ = cbrt(m.coerceAtLeast(0f))
    val s_ = cbrt(s.coerceAtLeast(0f))
    return floatArrayOf(
        0.21045426f * l_ + 0.79361779f * m_ - 0.00407205f * s_,
        1.97799850f * l_ - 2.42859221f * m_ + 0.45059371f * s_,
        0.02590404f * l_ + 0.78277177f * m_ - 0.80867577f * s_,
    )
}

private fun oklabToLinear(L: Float, a: Float, bb: Float): FloatArray {
    val l_ = L + 0.39633778f * a + 0.21580376f * bb
    val m_ = L - 0.10556134f * a - 0.06385417f * bb
    val s_ = L - 0.08948418f * a - 1.29148555f * bb
    val lv = l_.coerceAtLeast(0f); val mv = m_.coerceAtLeast(0f); val sv = s_.coerceAtLeast(0f)
    val l = lv * lv * lv
    val m = mv * mv * mv
    val s = sv * sv * sv
    return floatArrayOf(
        +4.07674166f * l - 3.30771159f * m + 0.23096942f * s,
        -1.26843800f * l + 2.60975740f * m - 0.34131940f * s,
        -0.00419609f * l - 0.70341862f * m + 1.70761470f * s,
    )
}

private fun srgbDecode(c: Int): Float {
    val v = c / 255f
    return if (v <= 0.04045f) v / 12.92f else ((v + 0.055f) / 1.055f).pow(2.4f)
}

private fun srgbEncode(v: Float): Int {
    val c = v.coerceIn(0f, 1f)
    val s = if (c <= 0.0031308f) 12.92f * c else 1.055f * c.pow(1f / 2.4f) - 0.055f
    return (s * 255f + 0.5f).toInt().coerceIn(0, 255)
}

/** 每像素查表，避免全尺寸导出时 2400 万 × 6 次 pow。 */
private val DECODE_LUT = FloatArray(256) { srgbDecode(it) }
private const val ENCODE_LUT_SIZE = 4096
private val ENCODE_LUT = FloatArray(ENCODE_LUT_SIZE + 1) { i -> srgbEncode(i / ENCODE_LUT_SIZE.toFloat()).toFloat() }

private fun encodeFast(v: Float): Int {
    if (v <= 0f) return 0
    if (v >= 1f) return 255
    val p = v * ENCODE_LUT_SIZE
    val idx = p.toInt()
    return (ENCODE_LUT[idx] + (ENCODE_LUT[idx + 1] - ENCODE_LUT[idx]) * (p - idx) + 0.5f).toInt().coerceIn(0, 255)
}

/** 反射谱（默认 31 段 400–700 nm / 10 nm，也兼容任意等距波段）在 Oklab 中的色度目标。 */
fun spectrumToOklabChroma(bands: FloatArray): FloatArray {
    if (bands.isEmpty()) return floatArrayOf(0f, 0f)
    val span = if (bands.size == 31) 10f else 300f / max(1, bands.size - 1)
    var x = 0f; var y = 0f; var z = 0f
    for (i in bands.indices) {
        val lam = 400f + i * span
        val e = bands[i] * planck(lam, 6504f)
        x += cieX(lam) * e; y += cieY(lam) * e; z += cieZ(lam) * e
    }
    if (y <= 1e-6f) return floatArrayOf(0f, 0f)
    val X = x / y; val Z = z / y
    val r = (3.2406f * X - 1.5372f - 0.4986f * Z).coerceAtLeast(0f)
    val g = (-0.9689f * X + 1.8758f + 0.0415f * Z).coerceAtLeast(0f)
    val b = (0.0557f * X - 0.2040f + 1.0570f * Z).coerceAtLeast(0f)
    val lab = linearToOklab(r, g, b)
    return floatArrayOf(lab[1], lab[2])
}

// ================================================================ BirdColorBase

data class BirdEntry(
    val name: String,
    val swatch: Int,
    val bands: FloatArray,
    val chroma: FloatArray,
)

object BirdSpectra {
    @Volatile
    private var cache: List<BirdEntry>? = null

    fun load(ctx: Context): List<BirdEntry> {
        cache?.let { return it }
        val list = try {
            val text = ctx.assets.open("oss/bird_spectra.json").bufferedReader().use { it.readText() }
            val root = JSONObject(text)
            val arr = root.getJSONArray("species")
            ArrayList<BirdEntry>(arr.length()).apply {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    val rgb = o.getJSONArray("rgb")
                    val swatch = (0xFF shl 24) or
                        ((srgbEncode(rgb.getDouble(0).toFloat()) and 0xFF) shl 16) or
                        ((srgbEncode(rgb.getDouble(1).toFloat()) and 0xFF) shl 8) or
                        (srgbEncode(rgb.getDouble(2).toFloat()) and 0xFF)
                    val s = o.getJSONArray("s")
                    val bands = FloatArray(s.length()) { k -> s.getDouble(k).toFloat() }
                    add(BirdEntry(o.getString("name"), swatch, bands, spectrumToOklabChroma(bands)))
                }
            }
        } catch (t: Throwable) {
            emptyList()
        }
        cache = list
        return list
    }
}

// ================================================================ 自定义光谱表导入

data class ImportedSpectrum(val name: String, val bands: FloatArray, val chroma: FloatArray)

/** 导入库（光谱 / 相纸包）变更版本号：三处开源面板据此同步列表。 */
object OssLibrary {
    val rev = java.util.concurrent.atomic.AtomicInteger(0)
    fun bump() { rev.incrementAndGet() }
    fun value(): Int = rev.get()
}

object SpectralImports {
    private const val DIR = "oss_spectra"

    /** 与落盘文件名保持同一套清洗规则，避免含空格/标点的名字无法删除。 */
    private fun safeName(name: String): String =
        name.replace(Regex("[^A-Za-z0-9_\\-一-龥]"), "_").take(48)

    fun list(ctx: Context): List<ImportedSpectrum> {
        val d = File(ctx.filesDir, DIR)
        if (!d.isDirectory) return emptyList()
        return d.listFiles { f -> f.extension == "json" }.orEmpty().sortedBy { it.name }.mapNotNull { f ->
            runCatching {
                val o = JSONObject(f.readText())
                val s = o.getJSONArray("bands")
                val bands = FloatArray(s.length()) { i -> s.getDouble(i).toFloat() }
                ImportedSpectrum(o.optString("name", f.nameWithoutExtension), bands, spectrumToOklabChroma(bands))
            }.getOrNull()
        }
    }

    /** 支持两列纯文本 CSV（波长,反射率）、JSON 数组或本应用导出的 JSON。 */
    fun importText(ctx: Context, name: String, text: String): ImportedSpectrum? {
        val bands = FloatArray(31)
        val weights = FloatArray(31)
        val trimmed = text.trim()
        if (trimmed.startsWith("[")) {
            val arr = JSONArray(trimmed)
            for (i in 0 until min(arr.length(), 31)) {
                bands[i] = arr.getDouble(i).toFloat().coerceIn(0f, 1f)
                weights[i] = 1f
            }
        } else {
            trimmed.lineSequence().forEach { line ->
                val parts = line.split(',', ';', '\t', ' ').filter { it.isNotBlank() }
                if (parts.size < 2) return@forEach
                val lam = parts[0].toFloatOrNull() ?: return@forEach
                val refl = parts[1].toFloatOrNull() ?: return@forEach
                // 反射率容许 0..100 百分比写法
                val v = (if (refl > 1f) refl / 100f else refl).coerceIn(0f, 1f)
                val idx = ((lam - 400f) / 10f).toInt()
                if (idx in 0 until 31) {
                    bands[idx] += v; weights[idx] += 1f
                }
            }
        }
        for (i in 0 until 31) if (weights[i] > 0f) bands[i] /= weights[i]
        if (weights.count { it > 0f } < 8) return null
        val entry = ImportedSpectrum(name, bands, spectrumToOklabChroma(bands))
        val d = File(ctx.filesDir, DIR).apply { mkdirs() }
        val safe = safeName(name).ifBlank { "spectrum" }
        val o = JSONObject().put("name", name).put("bands", JSONArray(bands.map { it.toDouble() }))
        File(d, "$safe.json").writeText(o.toString())
        OssLibrary.bump()
        return entry
    }

    fun delete(ctx: Context, name: String) {
        val safe = safeName(name)
        val d = File(ctx.filesDir, DIR)
        // 兼容旧版按原始名落盘的文件
        d.listFiles { f -> f.extension == "json" && (f.nameWithoutExtension == safe || f.nameWithoutExtension == name) }
            ?.forEach { it.delete() }
        OssLibrary.bump()
    }
}

// ================================================================ 外部相纸包容器（MIT 记录定义）

data class ExternalPaper(
    val id: String,
    val name: String,
    val filmId: String,
    val printId: String,
    val exposureEv: Float,
    val contrast: Float,
    val grain: Float,
    val halation: Float,
    val note: String,
    val bands: FloatArray? = null,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("format", "deyva-external-paper/1")
        put("id", id); put("name", name)
        put("filmId", filmId); put("printId", printId)
        put("exposureEv", exposureEv.toDouble()); put("contrast", contrast.toDouble())
        put("grain", grain.toDouble()); put("halation", halation.toDouble())
        put("note", note)
        bands?.let { put("bands", JSONArray(it.map { v -> v.toDouble() })) }
    }

    companion object {
        fun fromJson(o: JSONObject): ExternalPaper? = runCatching {
            fun str(vararg keys: String, default: String): String {
                for (k in keys) {
                    val v = o.optString(k, "")
                    if (v.isNotBlank()) return v
                }
                return default
            }
            fun num(vararg keys: String, default: Float): Float {
                for (k in keys) {
                    if (o.has(k) && !o.isNull(k)) return o.optDouble(k, default.toDouble()).toFloat()
                }
                return default
            }
            val b = o.optJSONArray("bands") ?: o.optJSONArray("reflectance")
            ExternalPaper(
                id = str("id", "uuid", "name", default = "paper_${System.currentTimeMillis()}"),
                name = str("name", "title", "paperName", default = "未命名相纸"),
                filmId = str("filmId", "film", "stock", default = "portra400"),
                printId = str("printId", "print", "paper", default = "endura"),
                exposureEv = num("exposureEv", "exposure", "ev", default = 0f),
                contrast = num("contrast", "contrastGain", default = 1f),
                grain = num("grain", "grainAmount", default = 0f),
                halation = num("halation", "halationStrength", default = 0f),
                note = str("note", "description", default = ""),
                bands = if (b == null) null else FloatArray(b.length()) { i ->
                    b.getDouble(i).toFloat().coerceIn(0f, 1f)
                },
            )
        }.getOrNull()
    }
}

object ExternalPaperStore {
    private const val DIR = "external_papers"

    private fun dir(ctx: Context) = File(ctx.filesDir, DIR).apply { mkdirs() }

    fun list(ctx: Context): List<ExternalPaper> =
        dir(ctx).listFiles { f -> f.extension == "paper" }.orEmpty().sortedBy { it.name }
            .mapNotNull { f -> runCatching { ExternalPaper.fromJson(JSONObject(f.readText())) }.getOrNull() }

    fun save(ctx: Context, p: ExternalPaper): ExternalPaper {
        val safe = p.id.replace(Regex("[^A-Za-z0-9_\\-]"), "_").ifBlank { "paper" }
        File(dir(ctx), "$safe.paper").writeText(p.toJson().toString())
        OssLibrary.bump()
        return p
    }

    fun delete(ctx: Context, id: String) {
        val safe = id.replace(Regex("[^A-Za-z0-9_\\-]"), "_").ifBlank { "paper" }
        File(dir(ctx), "$safe.paper").delete()
        OssLibrary.bump()
    }

    fun importText(ctx: Context, text: String): ExternalPaper? =
        runCatching { ExternalPaper.fromJson(JSONObject(text)) }.getOrNull()?.let { save(ctx, it) }

    fun exportText(ctx: Context, id: String): String? =
        list(ctx).firstOrNull { it.id == id }?.toJson()?.toString(2)
}

// ================================================================ 统一色彩后处理

object OssColorLab {
    /**
     * 后台批量冲洗专用：直接从磁盘读当前开源设置并套用，不依赖 Compose 状态。
     * 保证批量成品与单张导出的开源色彩处理完全一致。
     */
    fun applyFromPrefs(ctx: Context, src: Bitmap, fullRes: Boolean = true): Bitmap {
        val st = OssPrefs.load(ctx)
        val imported = SpectralImports.list(ctx)
        val paperBands = if (st.paperEnabled && st.selectedPaperId.isNotBlank())
            ExternalPaperStore.list(ctx).firstOrNull { it.id == st.selectedPaperId }?.bands
        else null
        return apply(ctx, src, st, imported, fullRes, paperBands)
    }

    /** 判断当前是否有任何色彩类开关生效；为假时不要复制 Bitmap。 */
    fun active(st: OssState, imported: List<ImportedSpectrum>, paperBands: FloatArray? = null): Boolean =
        st.oklab || st.bird || st.illuminant != "none" ||
            (st.spectralImport && imported.isNotEmpty()) ||
            (st.paperEnabled && paperBands != null)

    /**
     * 在 Oklab 空间里完成光源白平衡、光谱色卡染色与 L/C/h 调色。
     *
     * fullRes=false（预览）：长边 ≤1400 的工作图计算后放大；
     * fullRes=true（导出）：按 32 行带在原分辨率逐带处理，不降采样、不整幅分配 IntArray，
     *                       避免全尺寸照片被 1400px 中间图糊掉，同时控制峰值内存。
     * [paperBands] 来自外部相纸包 `.paper` 的 31 段反射谱，与鸟谱 / 导入谱加权合并。
     */
    fun apply(
        ctx: Context, src: Bitmap, st: OssState, imported: List<ImportedSpectrum>,
        fullRes: Boolean = false, paperBands: FloatArray? = null,
    ): Bitmap {
        if (!active(st, imported, paperBands)) return src
        val w = src.width; val h = src.height
        if (w < 8 || h < 8) return src

        // Bradford 色适应矩阵按强度与单位阵混合，D65 / none 为精确恒等
        val baseM = illuminantMatrix(st.illuminant)
        val k = st.illuminantStrength
        val m0 = 1f + (baseM[0] - 1f) * k; val m1 = baseM[1] * k; val m2 = baseM[2] * k
        val m3 = baseM[3] * k; val m4 = 1f + (baseM[4] - 1f) * k; val m5 = baseM[5] * k
        val m6 = baseM[6] * k; val m7 = baseM[7] * k; val m8 = 1f + (baseM[8] - 1f) * k
        val illumActive = st.illuminant != "none" && k > 1e-4f

        val birds = BirdSpectra.load(ctx)
        val birdChroma = if (st.bird && birds.isNotEmpty()) {
            birds[st.birdIndex.coerceIn(0, birds.lastIndex)].chroma
        } else null
        val impChroma = if (st.spectralImport && imported.isNotEmpty()) {
            imported[st.importedIndex.coerceIn(0, imported.lastIndex)].chroma
        } else null
        val paperChroma = if (st.paperEnabled && paperBands != null && paperBands.size >= 8) {
            spectrumToOklabChroma(paperBands)
        } else null
        // 多个光谱来源按权重合并方向，避免叠加后过度染色或相反色相互抵消到零
        var wSum = 0f
        var sumA = 0f
        var sumB = 0f
        fun addSource(chroma: FloatArray?, weight: Float) {
            if (chroma == null || weight <= 0f) return
            sumA += chroma[0] * weight
            sumB += chroma[1] * weight
            wSum += weight
        }
        addSource(birdChroma, st.birdStrength)
        addSource(impChroma, st.birdStrength * 0.75f)
        addSource(paperChroma, st.birdStrength * 0.60f)
        val targetA = if (wSum > 0f) sumA / wSum else 0f
        val targetB = if (wSum > 0f) sumB / wSum else 0f
        val tintStrength = wSum.coerceIn(0f, 1f)
        val doTint = tintStrength > 1e-4f && (targetA != 0f || targetB != 0f)
        val targetNorm = max(0.02f, hypot(targetA, targetB))

        val hueRad = Math.toRadians(st.oklabH.toDouble()).toFloat()
        val ch = cos(hueRad); val shHue = sin(hueRad)
        val oklabC = st.oklabC; val oklabL = st.oklabL

        val process: (IntArray, IntArray, Int) -> Unit = { buf, o, n ->
            for (i in 0 until n) {
                val c = buf[i]
                var r = DECODE_LUT[(c ushr 16) and 0xFF]
                var g = DECODE_LUT[(c ushr 8) and 0xFF]
                var b = DECODE_LUT[c and 0xFF]
                if (illumActive) {
                    val nr = m0 * r + m1 * g + m2 * b
                    val ng = m3 * r + m4 * g + m5 * b
                    val nb = m6 * r + m7 * g + m8 * b
                    r = nr; g = ng; b = nb
                }

                // 内联 Oklab 正变换，每像素零对象分配
                val l_ = cbrt(max(0f, 0.41222147f * r + 0.53633254f * g + 0.05144599f * b))
                val m_ = cbrt(max(0f, 0.21190350f * r + 0.68069955f * g + 0.10739696f * b))
                val s_ = cbrt(max(0f, 0.08830246f * r + 0.28171884f * g + 0.62997870f * b))
                var L = 0.21045426f * l_ + 0.79361779f * m_ - 0.00407205f * s_
                var a = 1.97799850f * l_ - 2.42859221f * m_ + 0.45059371f * s_
                var bb = 0.02590404f * l_ + 0.78277177f * m_ - 0.80867577f * s_

                // 光谱染色：在 Oklab 里朝目标色度方向混合，保持明度；肤色区可抑制
                if (doTint) {
                    val skinMask = if (st.skinProtect && a > 0f && bb > 0f) {
                        val hue = atan2(bb.toDouble(), a.toDouble())
                        // 肤色集中在 Oklab 约 25°–65°（橙红）的一段
                        val d = kotlin.math.abs(hue - 0.75)
                        (1.0 - exp(-(d * d) / 0.18)).toFloat().coerceIn(0.15f, 1f)
                    } else 1f
                    val f = (tintStrength * skinMask).coerceIn(0f, 1f)
                    val scale = (hypot(a, bb) / targetNorm).coerceIn(0.35f, 1.6f)
                    a += (targetA * scale - a) * f
                    bb += (targetB * scale - bb) * f
                }

                if (st.oklab) {
                    val da = a * ch - bb * shHue
                    val db = a * shHue + bb * ch
                    a = da * oklabC
                    bb = db * oklabC
                    L += oklabL * (4f * L * (1f - L)).coerceIn(0f, 1f)
                }

                // 内联 Oklab 逆变换
                val lc = L.coerceIn(0f, 1f)
                val tl = lc + 0.39633778f * a + 0.21580376f * bb
                val tm = lc - 0.10556134f * a - 0.06385417f * bb
                val ts = lc - 0.08948418f * a - 1.29148555f * bb
                val lv = max(0f, tl); val mv = max(0f, tm); val sv = max(0f, ts)
                val p1 = lv * lv * lv; val p2 = mv * mv * mv; val p3 = sv * sv * sv
                o[i] = (0xFF shl 24) or
                    (encodeFast(+4.07674166f * p1 - 3.30771159f * p2 + 0.23096942f * p3) shl 16) or
                    (encodeFast(-1.26843800f * p1 + 2.60975740f * p2 - 0.34131940f * p3) shl 8) or
                    encodeFast(-0.00419609f * p1 - 0.70341862f * p2 + 1.70761470f * p3)
            }
        }

        val band = 32
        val downRatio = if (!fullRes && max(w, h) > 1400) 1400f / max(w, h) else 1f
        val sw = max(8, (w * downRatio).roundToInt())
        val sh = max(8, (h * downRatio).roundToInt())
        val work = if (sw == w && sh == h) src else Bitmap.createScaledBitmap(src, sw, sh, true)
        val px = IntArray(sw * band)
        val ox = IntArray(sw * band)

        return if (sw == w && sh == h) {
            val dst = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            var y = 0
            while (y < h) {
                val rows = min(band, h - y)
                src.getPixels(px, 0, w, 0, y, w, rows)
                process(px, ox, rows * w)
                dst.setPixels(ox, 0, w, 0, y, w, rows)
                y += rows
            }
            dst
        } else {
            val small = Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888)
            var y = 0
            while (y < sh) {
                val rows = min(band, sh - y)
                work.getPixels(px, 0, sw, 0, y, sw, rows)
                process(px, ox, rows * sw)
                small.setPixels(ox, 0, sw, 0, y, sw, rows)
                y += rows
            }
            if (work !== src) work.recycle()
            val big = Bitmap.createScaledBitmap(small, w, h, true)
            small.recycle()
            big
        }
    }
}
