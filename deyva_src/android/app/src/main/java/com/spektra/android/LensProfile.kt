package com.spektra.android

import android.content.Context
import java.io.InputStream
import kotlin.math.hypot

/**
 * RAW 内嵌的镜头校正参数（r171.7）。
 *
 * 移植上游 SpektraLab 的 LensProfileReader.swift。只读 RAW 文件自己的 TIFF 标签，
 * 不查外部数据库、不联网：
 *  - Sony ARW：0x7037 DistortionCorrParams。上游实测 D = 1 + v/16384，
 *    和 Adobe 的 LCP 在同一支镜头上吻合到 0.02–0.045% 半对角线。
 *    Sony 的 0x7035 色差与 0x7032 暗角**不读** —— 上游实测硬套会造出假色边、
 *    暗角规律没有 oracle 验证，套错比不套更糟。
 *  - DNG：OpcodeList3 (0xC74E) 的 WarpRectilinear（畸变+三通道放大率）
 *    与 FixVignetteRadial（暗角），big-endian。
 *
 * 输出 JSON 交给引擎 C++ 侧 lens_correct.cpp 一次性重采样。
 */
internal object LensProfile {

    /** 一条归一化径向曲线：radii 递增，values 为各半径处的系数。 */
    private data class Radial(val radii: List<Double>, val values: List<Double>) {
        fun good() = radii.size >= 2 && radii.size == values.size
        fun toJson(): String =
            "{\"radii\":[${radii.joinToString(",") { fmt(it) }}]," +
            "\"values\":[${values.joinToString(",") { fmt(it) }}]}"
    }

    private data class Warp(val planes: List<List<Double>>, val cx: Double, val cy: Double)
    private data class Vignette(val k: List<Double>, val cx: Double, val cy: Double)

    private fun fmt(v: Double): String = if (v.isFinite()) "%.9g".format(v) else "1"

    // ---------------------------------------------------------------- TIFF 遍历

    private data class Entry(val type: Int, val count: Int, val offset: Int)
    private data class Ifd(val entries: Map<Int, Entry>)

    private class Tiff(bytes: ByteArray) {
        private val b = bytes
        val little: Boolean
        val ifds = mutableListOf<Ifd>()
        private val sizes = mapOf(1 to 1, 2 to 1, 3 to 2, 4 to 4, 5 to 8, 6 to 1, 7 to 1,
            8 to 2, 9 to 4, 10 to 8, 11 to 4, 12 to 8, 13 to 4)

        init {
            if (b.size < 8) throw IllegalArgumentException("too small")
            val b0 = b[0].toInt() and 0xFF; val b1 = b[1].toInt() and 0xFF
            if (!((b0 == 0x49 && b1 == 0x49) || (b0 == 0x4D && b1 == 0x4D)))
                throw IllegalArgumentException("not TIFF")
            little = b0 == 0x49
            val seen = HashSet<Int>()
            walk(u32(4).toInt(), chain = true, depth = 0, seen)
        }

        private fun u8(o: Int) = if (o in b.indices) b[o].toInt() and 0xFF else 0
        private fun u16(o: Int): Int {
            val a = u8(o); val c = u8(o + 1)
            return if (little) a or (c shl 8) else (a shl 8) or c
        }
        private fun u32(o: Int): Long {
            val a = u16(o).toLong(); val c = u16(o + 2).toLong()
            return if (little) a or (c shl 16) else (a shl 16) or c
        }

        private fun walk(start: Int, chain: Boolean, depth: Int, seen: MutableSet<Int>) {
            var off = start; var index = 0
            while (off > 0 && off + 2 <= b.size && !seen.contains(off) && depth < 4 && index < 16) {
                seen.add(off)
                val n = u16(off)
                if (n <= 0 || n >= 4096 || off + 2 + 12 * n + 4 > b.size) return
                val entries = HashMap<Int, Entry>()
                for (i in 0 until n) {
                    val o = off + 2 + 12 * i
                    val type = u16(o + 2); val count = u32(o + 4).toInt()
                    val size = (sizes[type] ?: 1) * count
                    entries[u16(o)] = Entry(type, count, if (size <= 4) o + 8 else u32(o + 8).toInt())
                }
                ifds.add(Ifd(entries))
                for (tag in listOf(0x14A, 0x8769)) {
                    val e = entries[tag] ?: continue
                    for (k in 0 until minOf(e.count, 8)) walk(u32(e.offset + 4 * k).toInt(), false, depth + 1, seen)
                }
                if (!chain) return
                off = u32(off + 2 + 12 * n).toInt()
                index++
            }
        }

        fun int16s(e: Entry): IntArray {
            if (e.type != 8 && e.type != 3) return IntArray(0)
            return IntArray(minOf(e.count, 256)) { i ->
                val v = u16(e.offset + 2 * i)
                if (e.type == 8) v.toShort().toInt() else v
            }
        }

        fun uint(e: Entry?): Int? = when (e?.type) {
            3 -> u16(e.offset)
            4, 13 -> u32(e.offset).toInt()
            else -> null
        }

        fun bytes(e: Entry): ByteArray? {
            val size = (sizes[e.type] ?: 1) * e.count
            if (e.offset < 0 || e.offset + size > b.size) return null
            return b.copyOfRange(e.offset, e.offset + size)
        }

        fun first(tag: Int): Pair<Ifd, Entry>? {
            for (ifd in ifds) ifd.entries[tag]?.let { return ifd to it }
            return null
        }

        fun make(): String? {
            val e = first(0x10F)?.second ?: return null
            return bytes(e)?.let { String(it, Charsets.US_ASCII).trim('\u0000', ' ', '\n', '\r') }
        }
    }

    // ---------------------------------------------------------------- 入口

    /** 读一个 RAW 文件；无内嵌校正参数返回 null。 */
    fun read(input: InputStream): String? {
        val bytes = try { input.use { it.readBytes() } } catch (t: Throwable) { return null }
        if (bytes.size < 8) return null
        val t = try { Tiff(bytes) } catch (t: Throwable) { return null }
        return sony(t) ?: dng(t)
    }

    // ---------------------------------------------------------------- Sony ARW

    private fun sony(t: Tiff): String? {
        if (!t.make().orEmpty().uppercase().startsWith("SONY")) return null
        val ifd = t.ifds.firstOrNull {
            it.entries.containsKey(0x7037) || it.entries.containsKey(0x7032) || it.entries.containsKey(0x7035)
        } ?: return null
        fun knots(tag: Int): IntArray? {
            val e = ifd.entries[tag] ?: return null
            val v = t.int16s(e)
            if (v.isEmpty()) return null
            val n = v[0]
            if (n < 2 || v.size < n + 1) return null
            return v.copyOfRange(1, n + 1)
        }
        val d = knots(0x7037) ?: return null           // 畸变：上游唯一验证过的
        if (d.all { it == 0 }) return null
        val n = d.size
        val radial = Radial(
            radii = d.indices.map { it.toDouble() / (n - 1) },
            values = d.map { 1.0 + it / 16384.0 },
        )
        if (!radial.good()) return null
        return "{\"distortion\":${radial.toJson()},\"centre\":[0.5,0.5]}"
    }

    // ---------------------------------------------------------------- DNG opcodes

    private fun dng(t: Tiff): String? {
        if (t.ifds.firstOrNull()?.entries?.containsKey(0xC612) != true) return null  // DNGVersion
        val raw = t.ifds.firstOrNull {
            (t.uint(it.entries[0xFE]) ?: 0) == 0 && it.entries.containsKey(0xC74E)
        } ?: return null
        val list = t.bytes(raw.entries[0xC74E] ?: return null) ?: return null
        val o = opcodes(list)
        val parts = ArrayList<String>()
        o.warp?.let { w ->
            if (w.planes.size == 1 || w.planes.size == 3) {
                fun poly(k: List<Double>): (Double) -> Double = { r ->
                    val r2 = r * r
                    k[0] + r2 * (k[1] + r2 * (k[2] + r2 * k[3]))
                }
                val g = if (w.planes.size == 3) poly(w.planes[1]) else poly(w.planes[0])
                val sampled = Radial((0..16).map { it / 16.0 }, (0..16).map { g(it / 16.0) })
                if (sampled.good()) parts.add("\"distortion\":${sampled.toJson()}")
                if (w.planes.size == 3) {
                    val r = poly(w.planes[0]); val bl = poly(w.planes[2])
                    fun scale(f: (Double) -> Double): Radial? {
                        val v = (0..16).map { f(it / 16.0) / g(it / 16.0) }
                        if (v.all { kotlin.math.abs(it - 1.0) < 1e-7 }) return null
                        return Radial((0..16).map { it / 16.0 }, v)
                    }
                    scale(r)?.let { parts.add("\"redScale\":${it.toJson()}") }
                    scale(bl)?.let { parts.add("\"blueScale\":${it.toJson()}") }
                }
                parts.add("\"centre\":[${fmt(w.cx)},${fmt(w.cy)}]")
            }
        }
        o.vignette?.let { vg ->
            val k = vg.k
            val sampled = Radial((0..16).map { it / 16.0 }, (0..16).map { r ->
                val r2 = r * r
                1.0 + r2 * (k[0] + r2 * (k[1] + r2 * (k[2] + r2 * (k[3] + r2 * k[4]))))
            })
            if (sampled.good()) parts.add("\"vignetting\":${sampled.toJson()}")
            if (o.warp == null) parts.add("\"centre\":[${fmt(vg.cx)},${fmt(vg.cy)}]")
        }
        if (parts.none { it.startsWith("\"distortion\"") }) return null
        return "{${parts.joinToString(",")}}"
    }

    private data class OpCodes(val warp: Warp?, val vignette: Vignette?)

    private fun opcodes(data: ByteArray): OpCodes {
        fun u32(o: Int): Int =
            if (o + 4 > data.size) 0
            else ((data[o].toInt() and 0xFF) shl 24) or ((data[o + 1].toInt() and 0xFF) shl 16) or
                 ((data[o + 2].toInt() and 0xFF) shl 8) or (data[o + 3].toInt() and 0xFF)
        fun f64(o: Int): Double {
            if (o + 8 > data.size) return Double.NaN
            var bits = 0L
            for (i in 0 until 8) bits = (bits shl 8) or (data[o + i].toLong() and 0xFF)
            return Double.fromBits(bits)
        }
        var warp: Warp? = null; var vignette: Vignette? = null
        val count = u32(0)
        var o = 4
        repeat(minOf(count, 64)) {
            if (o + 16 > data.size) return@repeat
            val id = u32(o); val size = u32(o + 12); val p = o + 16
            if (p + size > data.size) return@repeat
            if (id == 1 && size >= 4) {
                val n = u32(p)
                if ((n == 1 || n == 3) && size >= 4 + 48 * n + 16) {
                    val planes = (0 until n).map { i -> (0 until 6).map { f64(p + 4 + 48 * i + 8 * it) } }
                    warp = Warp(planes, f64(p + 4 + 48 * n), f64(p + 12 + 48 * n))
                }
            } else if (id == 3 && size >= 56) {
                vignette = Vignette((0 until 5).map { f64(p + 8 * it) }, f64(p + 40), f64(p + 48))
            }
            o = p + size
        }
        return OpCodes(warp, vignette)
    }

    // ---------------------------------------------------------------- lensfun 兜底

    private var dbCache: Map<String, DbEntry>? = null

    private data class DbEntry(val maker: String, val model: String, val focal: Double, val d: List<Double>)

    /** 与上游 LensDatabase.matchKey 同口径：小写、去音符、f/→f、数字后 mm 去掉、只留字母数字点横、去厂商前缀。 */
    private fun matchKey(s: String): String {
        var k = s.lowercase()
        k = k.replace(Regex("\\p{M}"), "")
        k = k.replace("f/", "f")
        k = Regex("(\\d)\\s*mm").replace(k, "$1")
        k = Regex("[^a-z0-9.\\-]").replace(k, "")
        return k
    }

    @Suppress("UNCHECKED_CAST")
    private fun database(ctx: Context): Map<String, DbEntry> {
        dbCache?.let { return it }
        val raw = ctx.assets.open("lensfun_db.json").use { String(it.readBytes(), Charsets.UTF_8) }
        val obj = JsonLite.parse(raw) as? Map<String, Any?> ?: emptyMap()
        val out = HashMap<String, DbEntry>()
        for ((key, value) in obj) {
            val e = value as? Map<String, Any?> ?: continue
            val d = (e["d"] as? List<*>)?.map { (it as? Number)?.toDouble() ?: 1.0 } ?: continue
            out[key] = DbEntry(
                maker = e["maker"] as? String ?: "",
                model = e["model"] as? String ?: "",
                focal = (e["focal"] as? Number)?.toDouble() ?: 0.0,
                d = d,
            )
        }
        dbCache = out
        return out
    }

    /**
     * 无内嵌参数时的兜底：按 EXIF 镜头名查 lensfun 精简库。
     * @return profile JSON（只有畸变），或 null（没匹配到）。
     */
    fun fromDatabase(ctx: Context, input: InputStream, exifLens: String?, exifMake: String?): String? {
        val lens = exifLens?.takeIf { it.isNotBlank() } ?: return null
        val key = matchKey(lens)
        if (key.length < 3) return null
        val db = database(ctx)
        var e = db[key]
        if (e == null) {
            // 厂商前缀匹配（EXIF 镜头名常带 "Sony " / "FE " 等）
            for ((k, v) in db) {
                if (k.endsWith(key) || key.endsWith(k)) { e = v; break }
            }
        }
        if (e == null) {
            // TIFF 里可能没解析出 LensModel，再试着直接读
            val bytes = try { input.use { it.readBytes() } } catch (t: Throwable) { return null }
            val t = try { Tiff(bytes) } catch (t: Throwable) { return null }
            val l = t.first(0xA434)?.second?.let { tag -> t.bytes(tag)?.let { String(it, Charsets.US_ASCII).trim('\u0000', ' ') } }
            if (!l.isNullOrBlank()) {
                val k2 = matchKey(l)
                e = db[k2]
                if (e == null) for ((k, v) in db) {
                    if (k.endsWith(k2) || k2.endsWith(k)) { e = v; break }
                }
            }
        }
        e ?: return null
        if (e.d.size < 2) return null
        val r = (0 until e.d.size).map { it.toDouble() / (e.d.size - 1) }
        val curve = Radial(r, e.d)
        if (!curve.good() || curve.values.all { kotlin.math.abs(it - 1.0) < 1e-4 }) return null
        return "{\"distortion\":${curve.toJson()},\"centre\":[0.5,0.5]}"
    }

    // 轻量 JSON 解析器（assets 的库是简单对象+数组，避免引入依赖）
    private object JsonLite {
        fun parse(s: String): Any? {
            val p = Parser(s); val v = p.value(); return v
        }
        private class Parser(val s: String) {
            var i = 0
            fun ws() { while (i < s.length && s[i].isWhitespace()) i++ }
            fun value(): Any? {
                ws()
                if (i >= s.length) return null
                return when (s[i]) {
                    '{' -> obj()
                    '[' -> arr()
                    '"' -> str()
                    't' -> { i += 4; true }
                    'f' -> { i += 5; false }
                    'n' -> { i += 4; null }
                    else -> num()
                }
            }
            fun obj(): Map<String, Any?> {
                val m = HashMap<String, Any?>(); i++; ws()
                while (i < s.length && s[i] != '}') {
                    val k = str(); ws()
                    if (i < s.length && s[i] == ':') i++
                    m[k] = value(); ws()
                    if (i < s.length && s[i] == ',') i++
                }
                if (i < s.length) i++
                return m
            }
            fun arr(): List<Any?> {
                val a = ArrayList<Any?>(); i++; ws()
                while (i < s.length && s[i] != ']') {
                    a.add(value()); ws()
                    if (i < s.length && s[i] == ',') i++
                }
                if (i < s.length) i++
                return a
            }
            fun str(): String {
                if (i >= s.length || s[i] != '"') return ""
                i++; val sb = StringBuilder()
                while (i < s.length && s[i] != '"') {
                    if (s[i] == '\\' && i + 1 < s.length) { i++; sb.append(s[i]) } else sb.append(s[i])
                    i++
                }
                if (i < s.length) i++
                return sb.toString()
            }
            fun num(): Double {
                val st = i
                while (i < s.length && (s[i].isDigit() || s[i] in ".-+eE")) i++
                return s.substring(st, i).toDoubleOrNull() ?: 0.0
            }
        }
    }
}
