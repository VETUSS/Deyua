package com.spektra.android

import android.content.Context
import android.net.Uri
import org.json.JSONObject
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/**
 * 最小 DCP（DNG Camera Profile）读取器。
 *
 * 只取真正影响基色的部分：两组矩阵 + 光源色温 + 一条 tone curve。hueSat / lookTable
 * 这类 3D 表留给后续版本；当前实现与 PhotonCamera 的 DcpProfile 同一思路，但纯 Kotlin
 * 解析 TIFF 标签，不依赖 DNG SDK，也不打包任何 Adobe DCP 文件。
 */
data class DcpProfile(
    val name: String,
    val path: String,
    val matrix1: FloatArray?,
    val matrix2: FloatArray?,
    val forward1: FloatArray?,
    val forward2: FloatArray?,
    val illuminant1: Int,
    val illuminant2: Int,
    val toneCurve: FloatArray?,
) {
    val usable: Boolean get() = (forward1 ?: matrix1) != null
}

object Dcp {

    private const val PREFS = "lab_prefs"
    private const val KEY_SELECTED = "selected_dcp"
    private const val TAG_COLOR_MATRIX1 = 0xC621
    private const val TAG_COLOR_MATRIX2 = 0xC622
    private const val TAG_FORWARD_MATRIX1 = 0xC714
    private const val TAG_FORWARD_MATRIX2 = 0xC715
    private const val TAG_ILLUMINANT1 = 0xC65A
    private const val TAG_ILLUMINANT2 = 0xC65B
    private const val TAG_TONE_CURVE = 0xC618

    fun dir(ctx: Context): File = File(ctx.filesDir, "dcp").apply { mkdirs() }

    fun list(ctx: Context): List<DcpProfile> =
        dir(ctx).listFiles { f -> f.extension.equals("dcp", true) }
            .orEmpty().sortedBy { it.name }.mapNotNull { parse(it) }

    fun selected(ctx: Context): DcpProfile? {
        val name = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_SELECTED, null) ?: return null
        return list(ctx).firstOrNull { it.name == name }
    }

    fun select(ctx: Context, name: String?) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putString(KEY_SELECTED, name).apply()
    }

    fun import(ctx: Context, uri: Uri): DcpProfile? {
        val name = uri.lastPathSegment?.substringAfterLast('/')
            ?.takeIf { it.endsWith(".dcp", true) } ?: return null
        val dst = File(dir(ctx), name)
        ctx.contentResolver.openInputStream(uri)?.use { input ->
            dst.outputStream().use { out -> input.copyTo(out) }
        } ?: return null
        val p = parse(dst)
        android.util.Log.i("SpektraDiag", "dcp: 导入 ${dst.name} size=${dst.length()} parse=${p?.name ?: "FAIL"}")
        if (p == null) runCatching { dst.delete() }
        else select(ctx, p.name)
        return p
    }

    fun remove(ctx: Context, name: String) {
        runCatching { File(dir(ctx), name).delete() }
        if (selected(ctx)?.name == name) select(ctx, null)
    }

    /** 返回 camera RGB → 工作 RGB 的 3×3。D65 与 A 光按色温线性插值。 */
    fun renderMatrix(profile: DcpProfile, kelvin: Float): FloatArray? {
        val m1 = profile.forward1 ?: profile.matrix1 ?: return null
        val m2 = profile.forward2 ?: profile.matrix2
        if (m2 == null) return m1.copyOf()
        val t1 = illuTemp(profile.illuminant1)
        val t2 = illuTemp(profile.illuminant2)
        if (abs(t2 - t1) < 1f) return m1.copyOf()
        val w = ((kelvin - t1) / (t2 - t1)).coerceIn(0f, 1f)
        return FloatArray(9) { i -> m1[i] * (1f - w) + m2[i] * w }
    }

    private fun illuTemp(i: Int): Float = when (i) {
        1 -> 5500f; 2 -> 4000f; 3 -> 3200f; 4 -> 3400f
        9 -> 6500f; 10 -> 7500f; 11 -> 8000f; 12 -> 6500f
        13 -> 5000f; 14 -> 4200f; 15 -> 3500f; 17 -> 2856f
        18 -> 4874f; 19 -> 6774f; 20 -> 5500f; 21 -> 6504f
        22 -> 7505f; 23 -> 5000f; 24 -> 3200f
        else -> 5000f
    }

    /**
     * 优先用 PhotonCamera 1.17.1.1 的 native DCP 解析器（Adobe DNG SDK，
     * 通过 libmy-native-lib.so 的 DcpNativeBridge）。这是上游验证过的实现，
     * 比自写的 TIFF 标签扫描支持更多 DCP 变体，也正确读 colorMatrix/illuminant。
     * native 失败时回退到下面的纯 Kotlin 解析器。
     */
    private fun parseNative(file: File): DcpProfile? = runCatching {
        val jsonText = com.hinnka.mycamera.raw.DcpNativeBridge.parseDcpToJson(file.absolutePath)
        if (jsonText.isBlank()) return@runCatching null
        val o = JSONObject(jsonText)
        fun matrix(key: String): FloatArray? {
            val arr = o.optJSONArray(key) ?: return null
            if (arr.length() != 9) return null
            return FloatArray(9) { arr.optDouble(it).toFloat() }
        }
        val m1 = matrix("colorMatrix1")
        val m2 = matrix("colorMatrix2")
        val f1 = matrix("forwardMatrix1")
        val f2 = matrix("forwardMatrix2")
        if ((f1 ?: m1) == null) return@runCatching null
        val curve = o.optJSONArray("toneCurve")?.let { arr ->
            FloatArray(arr.length()) { arr.optDouble(it).toFloat() }
        }
        DcpProfile(
            name = file.name,
            path = file.absolutePath,
            matrix1 = m1,
            matrix2 = m2,
            forward1 = f1,
            forward2 = f2,
            illuminant1 = o.optInt("calibrationIlluminant1", 21),
            illuminant2 = o.optInt("calibrationIlluminant2", 1),
            toneCurve = curve,
        )
    }.getOrElse {
        android.util.Log.i("SpektraDiag", "dcp: native 解析失败 ${it.javaClass.simpleName}: ${it.message}")
        null
    }

    private fun parse(file: File): DcpProfile? = parseNative(file)?.also {
        android.util.Log.i("SpektraDiag", "dcp: native 解析成功 ${it.name} m1=${it.matrix1?.size ?: -1} f1=${it.forward1?.size ?: -1}")
    } ?: runCatching {
        val bytes = file.readBytes()
        if (bytes.size < 8) return@runCatching null
        val head = ByteBuffer.wrap(bytes, 0, 8).order(ByteOrder.BIG_ENDIAN)
        val magicBE = head.getShort().toInt() and 0xFFFF
        val little = when (magicBE) {
            0x4949 -> true
            0x4D4D -> false
            else -> return@runCatching null
        }
        val order = if (little) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN
        val bb = ByteBuffer.wrap(bytes).order(order)
        if (bb.getShort().toInt() and 0xFFFF != magicBE) return@runCatching null
        if (bb.short.toInt() and 0xFFFF != 42) return@runCatching null
        val ifd = bb.int
        if (ifd <= 0 || ifd + 2 > bytes.size) return@runCatching null
        bb.position(ifd)
        val count = bb.short.toInt() and 0xFFFF
        val tags = LinkedHashMap<Int, Triple<Int, Int, Int>>()
        for (i in 0 until count) {
            val tag = bb.short.toInt() and 0xFFFF
            val type = bb.short.toInt() and 0xFFFF
            val n = bb.int
            val value = bb.int
            tags[tag] = Triple(type, n, value)
        }
        fun values(tag: Int): FloatArray? {
            val e = tags[tag] ?: return null
            val (type, n, value) = e
            if (n <= 0 || n > 4096) return null
            val size = when (type) {
                3 -> 2; 4 -> 4; 5 -> 8; 10 -> 8; 11 -> 4; 12 -> 8
                else -> return null
            }
            val total = size * n
            val off = if (total <= 4) (ifd + 2 + iTagOffset(tag, tags)) else value
            if (off <= 0 || off + total > bytes.size) return null
            val b = ByteBuffer.wrap(bytes, off, total).order(order)
            return FloatArray(n) { k ->
                when (type) {
                    3 -> (b.short.toInt() and 0xFFFF).toFloat()
                    4 -> java.lang.Integer.toUnsignedLong(b.int).toFloat()
                    5 -> {
                        val num = java.lang.Integer.toUnsignedLong(b.int).toFloat()
                        val den = java.lang.Integer.toUnsignedLong(b.int).toFloat()
                        if (den == 0f) 0f else num / den
                    }
                    10 -> {
                        val num = b.int.toFloat(); val den = b.int.toFloat()
                        if (den == 0f) 0f else num / den
                    }
                    11 -> b.float
                    12 -> b.double.toFloat()
                    else -> 0f
                }
            }
        }
        DcpProfile(
            name = file.name,
            path = file.absolutePath,
            matrix1 = values(TAG_COLOR_MATRIX1)?.takeIf { it.size == 9 },
            matrix2 = values(TAG_COLOR_MATRIX2)?.takeIf { it.size == 9 },
            forward1 = values(TAG_FORWARD_MATRIX1)?.takeIf { it.size == 9 },
            forward2 = values(TAG_FORWARD_MATRIX2)?.takeIf { it.size == 9 },
            illuminant1 = values(TAG_ILLUMINANT1)?.firstOrNull()?.toInt() ?: 21,
            illuminant2 = values(TAG_ILLUMINANT2)?.firstOrNull()?.toInt() ?: 1,
            toneCurve = values(TAG_TONE_CURVE),
        )
    }.getOrNull()

    private fun iTagOffset(tag: Int, tags: LinkedHashMap<Int, Triple<Int, Int, Int>>): Int {
        var off = 0
        for ((k, _) in tags) {
            if (k == tag) return off
            off += 12
        }
        return off
    }
}
