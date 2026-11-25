package com.spektra.android

/**
 * JPEG 方向标记。
 *
 * 相机 HAL 一般会照着 `JPEG_ORIENTATION` 写 EXIF，但"一般"不等于"一定"：有的机型
 * 直接忽略这个字段，存下来是一张躺着的照片。这里在交付前把 EXIF 的 Orientation
 * 改成**我们自己算出来的角度**，两条路（HAL 写了 / 没写）都能得到正确结果。
 *
 * 只改一个 SHORT 字段，不重新编码，画质无损、开销可以忽略。
 */
object CamExif {

    /** EXIF Orientation 的 8 个取值里，只有这 4 个是纯旋转。 */
    private fun orientationValue(deg: Int): Int = when (((deg % 360) + 360) % 360) {
        0 -> 1
        90 -> 6
        180 -> 3
        270 -> 8
        else -> 1
    }

    /** 给 DNG 用：DngCreator.setOrientation 要的是 EXIF 的那个枚举，不是角度。 */
    fun exifOrientation(deg: Int): Int = orientationValue(deg)

    fun setOrientation(jpeg: ByteArray, deg: Int): ByteArray {
        val wanted = orientationValue(deg)
        return runCatching { patch(jpeg, wanted) }.getOrDefault(jpeg)
    }

    private fun patch(src: ByteArray, value: Int): ByteArray {
        if (src.size < 4 || u8(src, 0) != 0xFF || u8(src, 1) != 0xD8) return src

        var pos = 2
        while (pos + 4 <= src.size) {
            if (u8(src, pos) != 0xFF) break
            val marker = u8(src, pos + 1)
            if (marker == 0xDA || marker == 0xD9) break
            val len = (u8(src, pos + 2) shl 8) or u8(src, pos + 3)
            if (len < 2) break
            if (marker == 0xE1 && pos + 10 <= src.size &&
                src[pos + 4] == 'E'.code.toByte() && src[pos + 5] == 'x'.code.toByte() &&
                src[pos + 6] == 'i'.code.toByte() && src[pos + 7] == 'f'.code.toByte()
            ) {
                val tiff = pos + 10
                if (writeOrientation(src, tiff, value)) return src
                // 有 APP1 但没有 Orientation 项：不再往里插，交给后面的新建分支
                break
            }
            pos += 2 + len
        }
        return insertApp1(src, value)
    }

    /** 在已有的 IFD0 里改 Orientation。成功返回 true。 */
    private fun writeOrientation(src: ByteArray, tiff: Int, value: Int): Boolean {
        if (tiff + 8 > src.size) return false
        val little = src[tiff] == 'I'.code.toByte()
        val ifdOff = read32(src, tiff + 4, little)
        val ifd = tiff + ifdOff
        if (ifd + 2 > src.size) return false
        val count = read16(src, ifd, little)
        for (k in 0 until count.coerceAtMost(256)) {
            val e = ifd + 2 + k * 12
            if (e + 12 > src.size) return false
            if (read16(src, e, little) == 0x0112) {
                write16(src, e + 8, value, little)
                return true
            }
        }
        return false
    }

    /** 没有 EXIF 就自己造一个只含 Orientation 的 APP1，插在 SOI 之后。 */
    private fun insertApp1(src: ByteArray, value: Int): ByteArray {
        val tiff = byteArrayOf(
            0x49, 0x49, 0x2A, 0x00, 0x08, 0x00, 0x00, 0x00,      // II + 42 + IFD0@8
            0x01, 0x00,                                          // 1 个条目
            0x12, 0x01, 0x03, 0x00, 0x01, 0x00, 0x00, 0x00,      // tag 0x0112, SHORT, count 1
            0x00, 0x00, 0x00, 0x00,                              // 值（下面填）
            0x00, 0x00, 0x00, 0x00,                              // 没有下一个 IFD
        )
        tiff[18] = (value and 0xFF).toByte()
        tiff[19] = ((value shr 8) and 0xFF).toByte()

        val app1Len = 2 + 6 + tiff.size
        val out = ByteArray(2 + 2 + app1Len + (src.size - 2))
        out[0] = 0xFF.toByte(); out[1] = 0xD8.toByte()
        out[2] = 0xFF.toByte(); out[3] = 0xE1.toByte()
        out[4] = ((app1Len shr 8) and 0xFF).toByte()
        out[5] = (app1Len and 0xFF).toByte()
        "Exif".toByteArray().copyInto(out, 6)
        out[10] = 0; out[11] = 0
        tiff.copyInto(out, 12)
        src.copyInto(out, 2 + 2 + app1Len, 2, src.size)
        return out
    }

    private fun u8(b: ByteArray, i: Int): Int = b[i].toInt() and 0xFF

    private fun read16(b: ByteArray, i: Int, little: Boolean): Int =
        if (little) u8(b, i) or (u8(b, i + 1) shl 8)
        else (u8(b, i) shl 8) or u8(b, i + 1)

    private fun read32(b: ByteArray, i: Int, little: Boolean): Int =
        if (little) u8(b, i) or (u8(b, i + 1) shl 8) or (u8(b, i + 2) shl 16) or (u8(b, i + 3) shl 24)
        else (u8(b, i) shl 24) or (u8(b, i + 1) shl 16) or (u8(b, i + 2) shl 8) or u8(b, i + 3)

    private fun write16(b: ByteArray, i: Int, v: Int, little: Boolean) {
        if (little) {
            b[i] = (v and 0xFF).toByte()
            b[i + 1] = ((v shr 8) and 0xFF).toByte()
        } else {
            b[i] = ((v shr 8) and 0xFF).toByte()
            b[i + 1] = (v and 0xFF).toByte()
        }
    }
}
