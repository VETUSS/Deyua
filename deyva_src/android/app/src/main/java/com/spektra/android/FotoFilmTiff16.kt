package com.spektra.android

import java.io.File
import java.io.RandomAccessFile
import kotlin.math.pow

/**
 * 引擎二 16 位链路的读回器（r171.9.56）。
 *
 * 宿主 `libfotufilmhost.so` 的输出扩展名是 `.tif/.tiff` 时，写的是
 * `write_tiff16_linear`：未压缩、单条（或多条）16 位 RGB、线性 Display P3，
 * 可选内嵌 `io/linear-P3.icc`。Android 的 BitmapFactory 只给 8 位，所以这里
 * 自己按 TIFF 6.0 读 IFD，取 16 位样本，再做：
 *  线性 Display P3 → 线性 sRGB（D65 矩阵）→ sRGB 传递编码 → 16 位 sRGB 码值
 * 结果放进 `Frame16`（每像素 4 个 Short：R、G、B、A；与 `Exporter.tiff16ToStream`
 * 和三通道 TIFF 写出完全一致）。这样引擎二的 TIFF 16 位不是 8 位放大：照片
 * 本体保留宿主 16 位光谱显影的全部精度，客户端只叠加边框/日期这些本来就
 * 只有 8 位来源的图层。
 */
object FotoFilmTiff16 {

    // 宿主 `write_tiff16_linear` 写的是**线性** Display P3 码值（不是 sRGB 传递编码），
    // 所以这里直接 /65535 得线性光，不能再做一次 sRGB 解码。
    private val decodeLut = FloatArray(65536) { i -> i / 65535f }
    private const val ENC_N = 16384
    private val encodeLut = IntArray(ENC_N + 1) { i ->
        val v = i.toFloat() / ENC_N
        val e = if (v <= 0.0031308f) v * 12.92f else 1.055f * v.pow(1f / 2.4f) - 0.055f
        (e * 65535f + 0.5f).toInt().coerceIn(0, 65535)
    }

    private fun enc16(lin: Float): Int {
        val v = lin.coerceIn(0f, 1f)
        return encodeLut[(v * ENC_N + 0.5f).toInt().coerceIn(0, ENC_N)]
    }

    private class Reader(private val f: RandomAccessFile) {
        val le: Boolean
        init {
            val b = ByteArray(4)
            f.seek(0); f.readFully(b)
            le = when {
                b[0] == 'I'.code.toByte() && b[1] == 'I'.code.toByte() -> true
                b[0] == 'M'.code.toByte() && b[1] == 'M'.code.toByte() -> false
                else -> throw IllegalArgumentException("not a TIFF")
            }
        }
        fun u16(off: Long): Int {
            f.seek(off)
            val b = ByteArray(2); f.readFully(b)
            val a = b[0].toInt() and 0xFF; val c = b[1].toInt() and 0xFF
            return if (le) a or (c shl 8) else (a shl 8) or c
        }
        fun u32(off: Long): Long {
            f.seek(off)
            val b = ByteArray(4); f.readFully(b)
            var v = 0L
            if (le) for (i in 3 downTo 0) v = (v shl 8) or (b[i].toLong() and 0xFF)
            else for (i in 0 until 4) v = (v shl 8) or (b[i].toLong() and 0xFF)
            return v
        }
        fun bytes(off: Long, n: Int): ByteArray {
            val b = ByteArray(n); f.seek(off); f.readFully(b); return b
        }
    }

    /**
     * 读宿主 16 位线性 P3 TIFF，返回 sRGB 显示编码的 16 位 `Frame16`。
     * 失败返回 null（调用方报导出失败，不静默降级为假 16 位）。
     */
    fun decodeSrgb16(file: File): Frame16? = runCatching {
        RandomAccessFile(file, "r").use { raf ->
            val r = Reader(raf)
            val ifd = r.u32(4).toInt()
            val n = r.u16(ifd.toLong())
            var w = 0; var h = 0
            var bitsOff = -1L; var bitsCount = 0
            var stripOffs = LongArray(0); var stripCounts = LongArray(0)
            var samples = 0; var compression = 1; var photometric = 2
            var planar = 1; var rowsPerStrip = 0; var sampleFormat = 1
            fun arrOff(type: Int, count: Int, valOff: Long): Long =
                if (count * sizeOf(type) <= 4) valOff else r.u32(valOff)
            fun readLongs(type: Int, count: Int, valOff: Long): LongArray {
                val off = arrOff(type, count, valOff)
                return LongArray(count) { i ->
                    if (type == 3) r.u16(off + i * 2L).toLong() else r.u32(off + i * 4L)
                }
            }
            for (i in 0 until n) {
                val e = ifd + 2L + i * 12L
                val tag = r.u16(e)
                val type = r.u16(e + 2)
                val count = r.u32(e + 4).toInt()
                val len = count * sizeOf(type)
                val valOff = e + 8
                when (tag) {
                    256 -> w = r.u32(if (len <= 4) valOff else r.u32(valOff + 4)).toInt()
                    257 -> h = r.u32(if (len <= 4) valOff else r.u32(valOff + 4)).toInt()
                    258 -> { bitsOff = arrOff(type, count, valOff); bitsCount = count }
                    259 -> compression = if (len <= 4) r.u16(valOff) else r.u16(r.u32(valOff + 4))
                    262 -> photometric = if (len <= 4) r.u16(valOff) else r.u16(r.u32(valOff + 4))
                    273 -> stripOffs = readLongs(type, count, valOff)
                    277 -> samples = if (len <= 4) r.u16(valOff) else r.u16(r.u32(valOff + 4))
                    278 -> rowsPerStrip = r.u32(if (len <= 4) valOff else r.u32(valOff + 4)).toInt()
                    279 -> stripCounts = readLongs(type, count, valOff)
                    284 -> planar = if (len <= 4) r.u16(valOff) else r.u16(r.u32(valOff + 4))
                    339 -> sampleFormat = if (len <= 4) r.u16(valOff) else r.u16(r.u32(valOff + 4))
                }
            }
            require(w > 0 && h > 0 && w.toLong() * h <= 120_000_000L) { "bad size" }
            require(compression == 1 && planar == 1 && samples == 3 && photometric == 2) { "unsupported tiff" }
            require(sampleFormat == 1) { "not integer samples" }
            if (bitsCount > 0) {
                for (i in 0 until bitsCount) {
                    val b = r.u16(bitsOff + i * 2L)
                    require(b == 16) { "not 16-bit samples" }
                }
            }
            require(stripOffs.isNotEmpty() && stripCounts.size == stripOffs.size) { "no strips" }
            if (rowsPerStrip <= 0) rowsPerStrip = h
            val px = ShortArray(w * h * 4)
            val rowBytes = w * 6
            val rowsPerStripCap = maxOf(1, rowsPerStrip)
            var y = 0
            for (si in stripOffs.indices) {
                val rows = minOf(rowsPerStripCap, h - y)
                if (rows <= 0) break
                val expect = rows * rowBytes
                require(stripCounts[si] >= expect) { "short strip" }
                val data = ByteArray(expect)
                raf.seek(stripOffs[si])
                raf.readFully(data)
                var di = 0
                // r171.9.57 修复：一条 strip 里有多行时必须逐行展开。之前只有一层
                // `for (x in 0 until w)`，每张图只解出第 0 行，其余全是 0 —— 导出
                // 16 位 TIFF 成片除顶行外整幅全黑；自测的 non8bit 把 0 也算成
                // 「257 的倍数」，所以一直报 0 没暴露。
                for (r in 0 until rows) {
                    val base = (y + r) * w
                    for (x in 0 until w) {
                        val i = (base + x) * 4
                        // 16-bit LE samples (write_tiff16_linear writes little-endian)
                        val r16 = (data[di].toInt() and 0xFF) or ((data[di + 1].toInt() and 0xFF) shl 8)
                        val g16 = (data[di + 2].toInt() and 0xFF) or ((data[di + 3].toInt() and 0xFF) shl 8)
                        val b16 = (data[di + 4].toInt() and 0xFF) or ((data[di + 5].toInt() and 0xFF) shl 8)
                        di += 6
                        // 线性 Display P3 → 线性 sRGB（D65）
                        val lr = decodeLut[r16]
                        val lg = decodeLut[g16]
                        val lb = decodeLut[b16]
                        val sr = 1.2249401f * lr - 0.2249404f * lg
                        val sg = -0.0420569f * lr + 1.0420571f * lg
                        val sb = -0.0196376f * lr - 0.0786361f * lg + 1.0982735f * lb
                        px[i] = enc16(sr).toShort()
                        px[i + 1] = enc16(sg).toShort()
                        px[i + 2] = enc16(sb).toShort()
                        px[i + 3] = (-1).toShort()
                    }
                }
                y += rows
            }
            require(y == h) { "missing rows" }
            Frame16(px, w, h)
        }
    }.getOrNull()

    private fun sizeOf(type: Int): Int = when (type) {
        1, 2, 6, 7 -> 1
        3, 8 -> 2
        4, 9, 11 -> 4
        5, 10, 12 -> 8
        else -> 1
    }
}
