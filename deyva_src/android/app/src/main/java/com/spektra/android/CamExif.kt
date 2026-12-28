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

    /**
     * 把 JPEG 的像素真正旋转到竖直，并把 EXIF 写成 NORMAL(1)。
     *
     * PhotonCamera 的做法：CaptureInfo.orientation 恒为 ORIENTATION_NORMAL，
     * 方向靠**图像数据本身**表达，不靠 EXIF 标记。依赖标记的写法在某些查看器
     * （以及我们自己的堆栈/进卷链路）里会被忽略，于是竖拍的照片左旋 90°。
     *
     * 只在 deg 非 0 时重编码一次；deg=0 直接原样返回。
     */
    fun upright(jpeg: ByteArray, deg: Int, quality: Int = 96): ByteArray {
        val d = ((deg % 360) + 360) % 360
        if (d == 0) return jpeg
        val src = android.graphics.BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size)
            ?: return setOrientation(jpeg, deg)
        val m = android.graphics.Matrix().apply { postRotate(d.toFloat()) }
        val rotated = android.graphics.Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
        val out = java.io.ByteArrayOutputStream()
        val ok = rotated.compress(android.graphics.Bitmap.CompressFormat.JPEG, quality, out)
        val result = if (ok) out.toByteArray() else jpeg
        src.recycle()
        rotated.recycle()
        // 像素已转正，EXIF 必须是 1；否则查看器会再转一次。
        return setOrientation(result, 0)
    }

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

    /** 插入一段只含 GPS IFD 的 APP1。相册与微信都读这段；失败时原样返回。 */
    fun setGps(jpeg: ByteArray, lat: Double, lon: Double, alt: Double = 0.0): ByteArray {
        if (jpeg.size < 4 || u8(jpeg, 0) != 0xFF || u8(jpeg, 1) != 0xD8) return jpeg
        return runCatching {
            val gpsIfd = 26
            val dataAt = 104
            val tiff = ByteArray(dataAt + 84)
            // TIFF little-endian header
            tiff[0] = 'I'.code.toByte(); tiff[1] = 'I'.code.toByte()
            write16(tiff, 2, 42, true); write32le(tiff, 4, 8)
            // IFD0: one pointer to GPS IFD
            write16(tiff, 8, 1, true)
            write16(tiff, 10, 0x8825, true); write16(tiff, 12, 4, true)
            write32le(tiff, 14, 1); write32le(tiff, 18, gpsIfd)
            write32le(tiff, 22, 0)
            // GPS IFD: 6 entries
            write16(tiff, gpsIfd, 6, true)
            var o = gpsIfd + 2
            fun entry(tag: Int, type: Int, count: Int, valueOrOffset: Int) {
                write16(tiff, o, tag, true); write16(tiff, o + 2, type, true)
                write32le(tiff, o + 4, count); write32le(tiff, o + 8, valueOrOffset)
                o += 12
            }
            val latRef = if (lat >= 0) "N" else "S"
            val lonRef = if (lon >= 0) "E" else "W"
            entry(1, 2, 2, latRef[0].code or ('\u0000'.code shl 8))
            entry(2, 5, 3, dataAt)
            entry(3, 2, 2, lonRef[0].code or ('\u0000'.code shl 8))
            entry(4, 5, 3, dataAt + 36)
            entry(5, 1, 1, 0)
            entry(6, 5, 1, dataAt + 72)
            write32le(tiff, o, 0)
            fun dms(v: Double, at: Int) {
                val a = kotlin.math.abs(v)
                val d = kotlin.math.floor(a)
                val m = kotlin.math.floor((a - d) * 60)
                val s = (a - d - m / 60) * 3600
                write32le(tiff, at, d.toInt())
                write32le(tiff, at + 4, 1)
                write32le(tiff, at + 8, m.toInt())
                write32le(tiff, at + 12, 1)
                write32le(tiff, at + 16, (s * 100).toInt())
                write32le(tiff, at + 20, 100)
            }
            dms(lat, dataAt); dms(lon, dataAt + 36)
            write32le(tiff, dataAt + 72, (kotlin.math.abs(alt) * 100).toInt())
            write32le(tiff, dataAt + 76, 100)
            val app1Len = 2 + 6 + tiff.size
            val out = ByteArray(2 + 2 + app1Len + (jpeg.size - 2))
            out[0] = 0xFF.toByte(); out[1] = 0xD8.toByte()
            out[2] = 0xFF.toByte(); out[3] = 0xE1.toByte()
            out[4] = ((app1Len shr 8) and 0xFF).toByte()
            out[5] = (app1Len and 0xFF).toByte()
            "Exif".toByteArray().copyInto(out, 6)
            tiff.copyInto(out, 12)
            jpeg.copyInto(out, 12 + tiff.size, 2, jpeg.size)
            out
        }.getOrDefault(jpeg)
    }

    private fun write32le(b: ByteArray, i: Int, v: Int) {
        b[i] = (v and 0xFF).toByte()
        b[i + 1] = ((v shr 8) and 0xFF).toByte()
        b[i + 2] = ((v shr 16) and 0xFF).toByte()
        b[i + 3] = ((v shr 24) and 0xFF).toByte()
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

    /** 读 JPEG 里现有的 Orientation 值（1/3/6/8），0 = 没有该字段。诊断用。 */
    fun readOrientation(jpeg: ByteArray): Int {
        if (jpeg.size < 4 || u8(jpeg, 0) != 0xFF || u8(jpeg, 1) != 0xD8) return 0
        var pos = 2
        while (pos + 4 <= jpeg.size) {
            if (u8(jpeg, pos) != 0xFF) break
            val marker = u8(jpeg, pos + 1)
            if (marker == 0xDA || marker == 0xD9) break
            val len = (u8(jpeg, pos + 2) shl 8) or u8(jpeg, pos + 3)
            if (len < 2) break
            if (marker == 0xE1 && pos + 10 <= jpeg.size &&
                jpeg[pos + 4] == 'E'.code.toByte() && jpeg[pos + 5] == 'x'.code.toByte() &&
                jpeg[pos + 6] == 'i'.code.toByte() && jpeg[pos + 7] == 'f'.code.toByte()
            ) {
                val tiff = pos + 10
                val little = jpeg[tiff] == 'I'.code.toByte()
                val ifdOff = read32(jpeg, tiff + 4, little)
                val ifd = tiff + ifdOff
                if (ifd + 2 > jpeg.size) return 0
                val n = if (little) (u8(jpeg, ifd) or (u8(jpeg, ifd + 1) shl 8))
                        else (u8(jpeg, ifd) shl 8) or u8(jpeg, ifd + 1)
                for (i in 0 until n) {
                    val e = ifd + 2 + i * 12
                    if (e + 12 > jpeg.size) break
                    val tag = if (little) (u8(jpeg, e) or (u8(jpeg, e + 1) shl 8))
                              else (u8(jpeg, e) shl 8) or u8(jpeg, e + 1)
                    if (tag == 0x0112) {
                        val typ = if (little) (u8(jpeg, e + 2) or (u8(jpeg, e + 3) shl 8))
                                  else (u8(jpeg, e + 2) shl 8) or u8(jpeg, e + 3)
                        return if (typ == 3) {
                            if (little) u8(jpeg, e + 8) else u8(jpeg, e + 9)
                        } else 0
                    }
                }
            }
            pos += 2 + len
        }
        return 0
    }
}
