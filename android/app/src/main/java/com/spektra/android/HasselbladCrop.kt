package com.spektra.android

import java.io.InputStream

/**
 * 哈苏 3FR 的机内裁切（r169），移植自上游 SpektraLab 2.4.2 的 `HasselbladCrop`。
 *
 * 相机把 DNG DefaultCrop 留在整幅可视画面上，真正的取景裁切写在 MakerNote
 * 标签 0x0059，五个 uint16：`mode, x, y, width, height`。实测 X2D 100C 只有
 * mode 1（完整 4:3）与 mode 12（65:24）；裁切从矩形本身算，不从 mode 常数算。
 *
 * 3FR 的可视画面比 DefaultCrop 每边大几像素（X2D 是 4 px），所以 MakerNote
 * 的坐标要先减 DefaultCropOrigin、再加上这个边距，最后归一化到可视画面。
 * 不公开规范可查，校验来自实机样本与合成 TIFF；这里只做有界的经典 TIFF 子集，
 * 只读目录项，不解码几百 MB 的像素负载。
 */
internal object HasselbladCrop {

    /** x, y, w, h，全部 0…1，相对于可视画面。 */
    data class Rect(val x: Double, val y: Double, val w: Double, val h: Double) {
        val ratio: Double get() = if (h > 0.0) w / h else 0.0
    }

    /** 从 Uri 的输入流读文件头；非 3FR / 无裁切返回 null。 */
    fun read(input: InputStream): Rect? = try {
        val head = ByteArray(MAX_HEADER)
        val n = readUpTo(input, head)
        if (n < 8) null else parse(head, n)
    } catch (_: Throwable) {
        null
    }

    // 目录表通常在文件头几十 KB 内；限制读取量，避免碰像素负载。
    private const val MAX_HEADER = 2 * 1024 * 1024

    private fun readUpTo(input: InputStream, buf: ByteArray): Int {
        var total = 0
        while (total < buf.size) {
            val r = input.read(buf, total, buf.size - total)
            if (r < 0) break
            total += r
        }
        return total
    }

    private data class Entry(val tag: Int, val type: Int, val count: Long, val valueField: Int)

    private class Tiff(private val b: ByteArray, private val n: Int) {
        val little: Boolean = n >= 2 && b[0] == 0x49.toByte() && b[1] == 0x49.toByte()

        val headerOk: Boolean get() = n >= 8 && (little || (b[0] == 0x4d.toByte() && b[1] == 0x4d.toByte())) && u16(2) == 42

        private fun valid(off: Int, count: Int) = off >= 0 && count >= 0 && off <= n - count

        fun u16(off: Int): Int? {
            if (!valid(off, 2)) return null
            val a = b[off].toInt() and 0xFF
            val c = b[off + 1].toInt() and 0xFF
            return if (little) a or (c shl 8) else (a shl 8) or c
        }

        fun u32(off: Int): Long? {
            if (!valid(off, 4)) return null
            val a = b[off].toLong() and 0xFF
            val c = b[off + 1].toLong() and 0xFF
            val d = b[off + 2].toLong() and 0xFF
            val e = b[off + 3].toLong() and 0xFF
            return if (little) a or (c shl 8) or (d shl 16) or (e shl 24)
            else (a shl 24) or (c shl 16) or (d shl 8) or e
        }

        fun directory(off: Long): List<Entry>? {
            val start = off.toInt()
            val count = u16(start) ?: return null
            if (count <= 0 || count > 512) return null
            val out = ArrayList<Entry>(count)
            for (k in 0 until count) {
                val p = start + 2 + k * 12
                val tag = u16(p) ?: return null
                val type = u16(p + 2) ?: return null
                val cnt = u32(p + 4) ?: return null
                val vf = u32(p + 8)?.toInt() ?: return null
                out += Entry(tag, type, cnt, vf)
            }
            return out
        }

        fun firstDirectory(): List<Entry>? = u32(4)?.let { directory(it) }

        fun numbers(e: Entry): List<Double>? {
            val size = when (e.type) {
                3 -> 2; 4 -> 4; 5, 10 -> 8; else -> return null
            }
            val total = size.toLong() * e.count
            if (total > 4096) return null
            val inline = total <= 4
            val base = if (inline) e.valueField else e.valueField
            if (!valid(base, total.toInt())) return null
            val out = ArrayList<Double>(e.count.toInt().coerceAtMost(512))
            for (k in 0 until e.count.toInt().coerceAtMost(512)) {
                val p = base + k * size
                val v = when (e.type) {
                    3 -> (u16(p) ?: return null).toDouble()
                    4 -> (u32(p) ?: return null).toDouble()
                    5, 10 -> {
                        val a = u32(p) ?: return null
                        val d = u32(p + 4) ?: return null
                        if (e.type == 5) a.toDouble() / d.toDouble()
                        else {
                            // SRATIONAL：按 32 位有符号处理
                            a.toInt().toDouble() / d.toInt().toDouble()
                        }
                    }
                    else -> return null
                }
                out += v
            }
            return out
        }

        fun text(e: Entry): String? {
            if (e.type != 2 || e.count <= 0 || e.count > 1024) return null
            if (!valid(e.valueField, e.count.toInt())) return null
            val bytes = ByteArray(e.count.toInt()) { b[e.valueField + it] }
            return String(bytes, Charsets.US_ASCII).trimEnd('\u0000')
        }

        /** MakerNote 的 payload 偏移（不作为 IFD 读，先拿到它自己的 directory 起点）。 */
        fun makerOffset(e: Entry): Int? = if (e.type == 7 || e.type == 1) e.valueField else null
    }

    private fun parse(data: ByteArray, n: Int): Rect? {
        val t = Tiff(data, n)
        if (!t.headerOk) return null
        val first = t.firstDirectory() ?: return null
        val make = first.firstOrNull { it.tag == 0x010F }?.let { t.text(it) } ?: return null
        if (!make.lowercase().contains("hasselblad")) return null

        // DNG DefaultCrop：SubIFD(0x014A) → DefaultCropOrigin(0xC61F) / Size(0xC620)
        var defaultX = 0.0; var defaultY = 0.0; var defaultW = 0.0; var defaultH = 0.0
        var haveDefault = false
        first.firstOrNull { it.tag == 0x014A }?.let { t.numbers(it) }?.let { offsets ->
            for (off in offsets) {
                val d = t.directory(off.toLong()) ?: continue
                val origin = d.firstOrNull { it.tag == 0xC61F }?.let { t.numbers(it) } ?: continue
                val size = d.firstOrNull { it.tag == 0xC620 }?.let { t.numbers(it) } ?: continue
                if (origin.size >= 2 && size.size >= 2) {
                    defaultX = origin[0]; defaultY = origin[1]
                    defaultW = size[0]; defaultH = size[1]
                    haveDefault = true
                    break
                }
            }
        }
        if (!haveDefault) return null

        // IFD0 → ExifIFD(0x8769) → MakerNote(0x927C) → tag 0x0059
        val exifOff = first.firstOrNull { it.tag == 0x8769 }?.let { t.numbers(it)?.firstOrNull() } ?: return null
        val exif = t.directory(exifOff.toLong()) ?: return null
        val maker = exif.firstOrNull { it.tag == 0x927C } ?: return null
        val makerOff = t.makerOffset(maker) ?: return null
        val notes = t.directory(makerOff.toLong()) ?: return null
        val vals = notes.firstOrNull { it.tag == 0x0059 }?.let { t.numbers(it) } ?: return null
        if (vals.size < 5) return null
        val mode = vals[0].toInt()
        val x = vals[1]; val y = vals[2]; val w = vals[3]; val h = vals[4]
        if (mode <= 0 || w <= 0.0 || h <= 0.0 || defaultW <= 0.0 || defaultH <= 0.0) return null
        if (x < defaultX || y < defaultY || x + w > defaultX + defaultW || y + h > defaultY + defaultH) return null

        // 可视画框比 DefaultCrop 每边大 4px（X2D 实测）；当作边距补回去。
        val inset = 4.0
        val vw = defaultW + inset * 2.0
        val vh = defaultH + inset * 2.0
        return Rect(
            (x - defaultX + inset) / vw,
            (y - defaultY + inset) / vh,
            w / vw,
            h / vh,
        )
    }
}
