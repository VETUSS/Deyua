package com.spektra.android

import android.graphics.Bitmap
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Ultra HDR JPEG 封装（v0.8.41，Lightroom 高光恢复方案，libultrahdr 兼容布局）。
 *
 * 结构（Android Ultra HDR 规范 v1.1 / ISO 21496-1 兼容，字节对齐 Google libultrahdr 参考实现）：
 *   [SDR 主图 JPEG] + [APP1 XMP 主图：hdrgm:Version + GContainer 目录(Primary/GainMap)]
 *   + [APP2 MPF Index IFD] + [主图扫描段]
 *   + [gain map 8bit JPEG 次图] 内嵌 [APP1 XMP 次图：hdrgm 增益元数据]
 *
 * 关键（决定 Android 是否认的关键）：
 *   - libultrahdr 解码从「gain map 次图自己的 XMP」读增益元数据（GainMapMin/Max/Gamma/
 *     OffsetSDR/OffsetHDR/HDRCapacityMin/Max/BaseRenditionIsHDR），不是主图 XMP！
 *   - 主图 XMP 只放 Version(格式信号) + GContainer 目录，供定位增益图。
 *   - MPF：大端、3 标签(0xB000/0xB001/0xB002)、版本值 ASCII "0100"、偏移相对 TIFF。
 *
 * 高光恢复设计（Lightroom 做法）：
 *   - SDR 主图 = 当前胶片/相纸观感（高光滚到纸白），完全不变，非 HDR 设备看到的就是它；
 *   - gain map = 编码「胶片滚掉的高光被拉回」：从 SDR 亮度派生 Yhdr = 高光恢复曲线(Ysdr)，
 *     pixel_gain=(Yhdr+1/64)/(Ysdr+1/64)，HDR 屏据此把高光提亮，SDR 屏回退无变化。
 *   - 不再依赖引擎 EDR（其设计是深阴影+纸白封顶，gain map 必然平直、肉眼不可见）。
 *
 * gain map 按规范建议降到主图 1/16（每维 1/4），解码端双线性上采样。
 * XMP 的 GainMapMin/Max、HDRCapacityMin/Max 存 log2 值（Android 解码直接作为 log2 boost 使用）。
 */
object UltraHdrJpeg {

    private const val OFF_SDR = 1.0 / 64.0   // 0.015625，防除零（规范推荐值）
    private const val OFF_HDR = 1.0 / 64.0
    private const val XAP_NS = "http://ns.adobe.com/xap/1.0/\u0000"

    // ---- Lightroom 风格高光恢复 ----
    /** 高光恢复峰值：相对 SDR 的最大线性亮度倍数（= GainMapMax 的线性值，可调） */
    const val HDR_PEAK = 4.0
    /** 高光恢复起点（线性亮度）：低于此不提升，保持 SDR/HDR 在中灰以下一致 */
    const val KNEE = 0.5
    /** 恢复打满点（线性亮度）：高光在此处达到 HDR_PEAK 全量（胶片滚掉的纸白附近，保证肉眼可见） */
    const val RECOVERY_TOP = 0.85
    private val LOG2_PEAK = Math.log(HDR_PEAK) / Math.log(2.0)

    // MPF body（大端，libultrahdr 格式）："MPF\0"(4) + 端序(4) + IFD0off(4) + 标签数(2) + 3×12 + nextIFD(4) + 2×16 = 86
    private const val MPF_BODY_SIZE = 4 + 4 + 4 + 2 + 36 + 4 + 32

    /** 高光恢复曲线：线性亮度 y[0,1] -> 恢复后的 HDR 线性亮度。y<=KNEE 保持恒等。 */
    fun highlightRecover(y: Double): Double {
        if (y <= KNEE) return y
        val t = ((y - KNEE) / (RECOVERY_TOP - KNEE)).coerceIn(0.0, 1.0)
        val ss = t * t * (3.0 - 2.0 * t)   // smoothstep，过渡无断层
        return y * (1.0 + (HDR_PEAK - 1.0) * ss)
    }

    /** 单像素 gain：给定 SDR sRGB 像素 -> (Yhdr+1/64)/(Ysdr+1/64) */
    fun pixelGain(srgb: Int): Double {
        val r = srgbDecode((srgb ushr 16) and 0xFF)
        val g = srgbDecode((srgb ushr 8) and 0xFF)
        val b = srgbDecode(srgb and 0xFF)
        val y = 0.2126 * r + 0.7152 * g + 0.0722 * b
        val yhdr = highlightRecover(y)
        return (yhdr + OFF_HDR) / (y + OFF_SDR)
    }

    /**
     * 把 SDR 位图转成 HDR 观感位图（预览/相册的「HDR 显示」，与导出 gain map 同一曲线）。
     * 逐通道 (c+off)*gain-off 应用，保留色相、提升高光。
     */
    fun hdrLook(src: Bitmap): Bitmap {
        val w = src.width; val h = src.height
        val px = IntArray(w * h)
        src.getPixels(px, 0, w, 0, 0, w, h)
        val out = IntArray(w * h)
        for (i in px.indices) out[i] = applyHdrPixel(px[i])
        return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun applyHdrPixel(srgb: Int): Int {
        val r0 = srgbDecode((srgb ushr 16) and 0xFF)
        val g0 = srgbDecode((srgb ushr 8) and 0xFF)
        val b0 = srgbDecode(srgb and 0xFF)
        val y = 0.2126 * r0 + 0.7152 * g0 + 0.0722 * b0
        val gain = (highlightRecover(y) + OFF_HDR) / (y + OFF_SDR)
        val r = srgbEncode(((r0 + OFF_SDR) * gain - OFF_HDR).coerceIn(0.0, 1.0))
        val g = srgbEncode(((g0 + OFF_SDR) * gain - OFF_HDR).coerceIn(0.0, 1.0))
        val b = srgbEncode(((b0 + OFF_SDR) * gain - OFF_HDR).coerceIn(0.0, 1.0))
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    /** gain(线性, 1..HDR_PEAK) -> 8bit（对数域：字节0=增益1、255=峰值，规范约定） */
    private fun encodeLog2(gain: Double): Int {
        val lg = Math.log(gain.coerceIn(1.0, HDR_PEAK)) / Math.log(2.0)
        return (lg / LOG2_PEAK * 255.0).toInt().coerceIn(0, 255)
    }

    /**
     * 编码为 Ultra HDR JPEG。仅需 SDR 主图（高光恢复派生 gain map）。
     *
     * [r27] `exifApp1` 是 [Exporter.exifApp1] 给出的 APP1 **载荷**
     * （"Exif\0\0" + TIFF，不含 FFE1 与长度）。以前这一档是 5 个格式里唯一
     * 不带配方/拍摄信息的：预编码字节直接走 saveBytes，绕过了 Exporter 里写
     * EXIF 的那条链。现在把它作为普通 APP1 段插在主图 SOS 之前 —— 与 XMP、
     * MPF 同一机制，不重写 JPEG、不动尾部的 gain map，容器偏移照常从最终
     * 数组反算，离线字节校验（work/check_uhdr.py）两项都通过。
     */
    fun encode(sdrBitmap: Bitmap, w: Int, h: Int, quality: Int = 90,
               exifApp1: ByteArray? = null): ByteArray {
        // ---------- 1. 主图 JPEG（SDR，保持胶片观感，非 HDR 端所见即所得）----------
        val mainBos = ByteArrayOutputStream()
        sdrBitmap.compress(Bitmap.CompressFormat.JPEG, quality, mainBos)
        val mainJpeg = mainBos.toByteArray()

        // ---------- 2. gain map：降到主图 1/16（每维 1/4，规范建议），解码端双线性上采样 ----------
        val gw = maxOf(1, w / 4); val gh = maxOf(1, h / 4)
        val small = Bitmap.createScaledBitmap(sdrBitmap, gw, gh, true)
        val spx = IntArray(gw * gh)
        small.getPixels(spx, 0, gw, 0, 0, gw, gh)
        small.recycle()
        val gmRgb = Bitmap.createBitmap(gw, gh, Bitmap.Config.ARGB_8888)
        // [r28] 顺手统计这张图的 gain 分布 —— 这是"HDR 到底有没有效"唯一能量化的证据。
        // 曲线是 KNEE 0.5 以下恒等、RECOVERY_TOP 0.85 以上打满，所以真正被提升的
        // 只有接近纸白的那一小撮像素：夜景、逆光、灯箱这类片子 boost 占比高，
        // 一张本来就平的大白天照片可能是 0.0% —— 那种片子导出 HDR，在 HDR 屏上看不出差别。
        var gMax = 1.0
        var boosted = 0            // gain > 1.05（肉眼刚能分辨）
        var strong = 0             // gain > 1.5（明显更亮）
        var boostSum = 0.0
        for (i in spx.indices) {
            val g = pixelGain(spx[i])
            if (g > gMax) gMax = g
            if (g > 1.05) { boosted++; boostSum += g }
            if (g > 1.5) strong++
            val v = encodeLog2(g)
            gmRgb.setPixel(i % gw, i / gw, (0xFF shl 24) or (v shl 16) or (v shl 8) or v)
        }
        run {
            val n = spx.size.coerceAtLeast(1)
            Diagnostics.log("hdr", "增益图 ${gw}x$gh 增益>1.05 的像素 %.1f%% · >1.5 的 %.1f%%" +
                " · 最大 %.2f · 被提亮部分均值 %.2f（画面越亮、高光越多，HDR 越看得出来）"
                    .format(boosted * 100.0 / n, strong * 100.0 / n, gMax,
                        if (boosted > 0) boostSum / boosted else 1.0))
        }
        val gmBos = ByteArrayOutputStream()
        gmRgb.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(80, 92), gmBos)
        val gainJpeg = gmBos.toByteArray()
        gmRgb.recycle()

        // ---------- 3. gain map 次图内嵌元数据 XMP（libultrahdr 从这里读增益元数据！）----------
        val secSeg = buildAppSegment(0xE1, XAP_NS.toByteArray(Charsets.US_ASCII) + buildXmpSecondary())
        val gainMapStream = insertBeforeSos(gainJpeg, secSeg)
        val gainMapSize = gainMapStream.size

        // ---------- 4. 主图 XMP：hdrgm:Version + GContainer 目录（Primary/GainMap）----------
        val primSeg = buildAppSegment(0xE1, XAP_NS.toByteArray(Charsets.US_ASCII) + buildXmpPrimary(gainMapSize))
        var primary = insertBeforeSos(mainJpeg, primSeg)
        // EXIF 与 XMP 都是 APP1，顺序无所谓，但必须在 SOS 之前；插完再算 MPF 偏移。
        if (exifApp1 != null && exifApp1.size in 7..65530) {
            primary = insertBeforeSos(primary, buildAppSegment(0xE1, exifApp1))
        }

        // ---------- 5. MPF Index IFD（libultrahdr 精确格式，偏移相对 TIFF）----------
        val mpfSegSize = MPF_BODY_SIZE + 4  // body(86) + FF E2 + len(2)
        val sosInMain = findMarker(primary, 0xDA)          // MPF 将插在此处
        val gainMapFileOffset = primary.size + mpfSegSize  // 拼上 MPF 后 gain map 的文件偏移
        val tiffOffset = sosInMain + 2 + 2 + 4                 // +FF E2, len, "MPF\0" -> 端序块(相对TIFF基准)
        val secondaryOffset = gainMapFileOffset - tiffOffset   // MPF 里 gain map 偏移（相对 TIFF）
        val primarySize = primary.size + mpfSegSize
        val app2 = buildMpfSegment(primarySize, 0, gainMapSize, secondaryOffset)
        val finalMain = insertBeforeSos(primary, app2)

        // ---------- 6. 拼接：主图 + gain map 次图（含其 XMP）----------
        return finalMain + gainMapStream
    }

    private fun srgbDecode(v: Int): Double {
        val c = v / 255.0
        return if (c <= 0.04045) c / 12.92 else Math.pow((c + 0.055) / 1.055, 2.4)
    }

    private fun srgbEncode(c: Double): Int {
        val c2 = c.coerceIn(0.0, 1.0)
        val v = if (c2 <= 0.0031308) c2 * 12.92 else 1.055 * Math.pow(c2, 1.0 / 2.4) - 0.055
        return (v * 255.0 + 0.5).toInt().coerceIn(0, 255)
    }

    /** 主图 XMP：hdrgm:Version(格式信号) + GContainer 目录（Primary + GainMap，含 Item:Length）。
     *  字节对齐 libultrahdr generateXmpForPrimaryImage（属性风格，无 xpacket 包装）。 */
    private fun buildXmpPrimary(gainMapStreamSize: Int): ByteArray {
        val xmp = """
            <x:xmpmeta xmlns:x="adobe:ns:meta/" x:xmptk="Adobe XMP Core 5.1.2">
              <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
                <rdf:Description xmlns:Container="http://ns.google.com/photos/1.0/container/" xmlns:Item="http://ns.google.com/photos/1.0/container/item/" xmlns:hdrgm="http://ns.adobe.com/hdr-gain-map/1.0/" hdrgm:Version="1.0">
                  <Container:Directory>
                    <rdf:Seq>
                      <rdf:li rdf:parseType="Resource">
                        <Container:Item Item:Semantic="Primary" Item:Mime="image/jpeg"/>
                      </rdf:li>
                      <rdf:li rdf:parseType="Resource">
                        <Container:Item Item:Semantic="GainMap" Item:Mime="image/jpeg" Item:Length="$gainMapStreamSize"/>
                      </rdf:li>
                    </rdf:Seq>
                  </Container:Directory>
                </rdf:Description>
              </rdf:RDF>
            </x:xmpmeta>
        """.trimIndent()
        return xmp.toByteArray(Charsets.UTF_8)
    }

    /** gain map 次图 XMP：实际增益元数据（libultrahdr 解码从次图 XMP 读这些字段）。
     *  GainMapMin/Max、HDRCapacityMin/Max 为 log2 值。字节对齐 libultrahdr generateXmpForSecondaryImage。 */
    private fun buildXmpSecondary(): ByteArray {
        val gmMaxLog2 = String.format(java.util.Locale.US, "%.6f", LOG2_PEAK)
        val xmp = """
            <x:xmpmeta xmlns:x="adobe:ns:meta/" x:xmptk="Adobe XMP Core 5.1.2">
              <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
                <rdf:Description rdf:about="" xmlns:hdrgm="http://ns.adobe.com/hdr-gain-map/1.0/" hdrgm:Version="1.0" hdrgm:GainMapMin="0.000000" hdrgm:GainMapMax="$gmMaxLog2" hdrgm:Gamma="1.0" hdrgm:OffsetSDR="0.015625" hdrgm:OffsetHDR="0.015625" hdrgm:HDRCapacityMin="0.000000" hdrgm:HDRCapacityMax="$gmMaxLog2" hdrgm:BaseRenditionIsHDR="False"/>
              </rdf:RDF>
            </x:xmpmeta>
        """.trimIndent()
        return xmp.toByteArray(Charsets.UTF_8)
    }

    /** 构造 APP 段：FF Ex + 长度(含自身) + payload */
    private fun buildAppSegment(marker: Int, payload: ByteArray): ByteArray {
        val len = payload.size + 2
        return ByteArrayOutputStream().apply {
            write(0xFF); write(marker)
            write((len ushr 8) and 0xFF); write(len and 0xFF)
            write(payload)
        }.toByteArray()
    }

    /** 构造 MPF Index IFD 段（APP2, "MPF\0"），libultrahdr 精确格式（大端）。
     *  primarySize/primaryOffset：主图流；secondarySize/secondaryOffset：gain map 次图（offset 相对 TIFF）。 */
    private fun buildMpfSegment(primarySize: Int, primaryOffset: Int, secondarySize: Int, secondaryOffset: Int): ByteArray {
        val be = ByteOrder.BIG_ENDIAN
        val body = ByteArrayOutputStream()
        body.write("MPF".toByteArray(Charsets.US_ASCII)); body.write(0)
        // 端序块（4字节）："MM" + magic 0x2A00（libultrahdr 参考为大端）
        body.write(ByteBuffer.allocate(4).order(be).putInt(0x4D4D002A).array())
        // IFD0 offset = 8
        body.write(ByteBuffer.allocate(4).order(be).putInt(8).array())
        // 标签数 = 3
        body.write(ByteBuffer.allocate(2).order(be).putShort(3).array())
        // 标签1 0xB000(MPFVersion): type=7, count=4, 内联值=ASCII "0100"
        body.write(ByteBuffer.allocate(2).order(be).putShort(0xB000.toShort()).array())
        body.write(ByteBuffer.allocate(2).order(be).putShort(7).array())
        body.write(ByteBuffer.allocate(4).order(be).putInt(4).array())
        body.write("0100".toByteArray(Charsets.US_ASCII))
        // 标签2 0xB001(NumberOfImages): type=4, count=1, value=2
        body.write(ByteBuffer.allocate(2).order(be).putShort(0xB001.toShort()).array())
        body.write(ByteBuffer.allocate(2).order(be).putShort(4).array())
        body.write(ByteBuffer.allocate(4).order(be).putInt(1).array())
        body.write(ByteBuffer.allocate(4).order(be).putInt(2).array())
        // 标签3 0xB002(MPEntry): type=7, count=32, value=entries_offset(相对TIFF)=50
        body.write(ByteBuffer.allocate(2).order(be).putShort(0xB002.toShort()).array())
        body.write(ByteBuffer.allocate(2).order(be).putShort(7).array())
        body.write(ByteBuffer.allocate(4).order(be).putInt(32).array())
        body.write(ByteBuffer.allocate(4).order(be).putInt(50).array())
        // nextIFD = 0
        body.write(ByteBuffer.allocate(4).order(be).putInt(0).array())
        // MP Entry 1 (primary): attr=0x030000, size, offset=0, dep=0
        body.write(ByteBuffer.allocate(4).order(be).putInt(0x030000).array())
        body.write(ByteBuffer.allocate(4).order(be).putInt(primarySize).array())
        body.write(ByteBuffer.allocate(4).order(be).putInt(primaryOffset).array())
        body.write(ByteBuffer.allocate(4).order(be).putInt(0).array())
        // MP Entry 2 (gain map): attr=0x020000, size=secondarySize, offset=secondaryOffset, dep=0
        body.write(ByteBuffer.allocate(4).order(be).putInt(0x020000).array())
        body.write(ByteBuffer.allocate(4).order(be).putInt(secondarySize).array())
        body.write(ByteBuffer.allocate(4).order(be).putInt(secondaryOffset).array())
        body.write(ByteBuffer.allocate(4).order(be).putInt(0).array())
        val bodyBytes = body.toByteArray()
        val len = bodyBytes.size + 2
        // 完整段 = FF E2 + len(2) + body；len 含自身 2 字节
        return ByteArrayOutputStream().apply {
            write(0xFF); write(0xE2)
            write((len ushr 8) and 0xFF); write(len and 0xFF)
            write(bodyBytes)
        }.toByteArray()
    }

    /** 在 JPEG 第一个 SOS(FFDA) 前插入一个 APP 段 */
    private fun insertBeforeSos(jpeg: ByteArray, seg: ByteArray): ByteArray {
        val sos = findMarker(jpeg, 0xDA)
        return if (sos < 0) jpeg else ByteArrayOutputStream().apply {
            write(jpeg, 0, sos)
            write(seg)
            write(jpeg, sos, jpeg.size - sos)
        }.toByteArray()
    }

    private fun findMarker(jpeg: ByteArray, marker: Int): Int {
        var i = 2
        while (i < jpeg.size) {
            if (jpeg[i].toInt() and 0xFF != 0xFF) { i++; continue }
            var j = i + 1
            while (j < jpeg.size && (jpeg[j].toInt() and 0xFF) == 0xFF) j++
            if (j >= jpeg.size) return -1
            val m = jpeg[j].toInt() and 0xFF
            if (m == marker) return i
            if (m == 0xD9 || m == 0xDA) return -1
            val len = ((jpeg[j + 1].toInt() and 0xFF) shl 8) or (jpeg[j + 2].toInt() and 0xFF)
            // 段 = [FF][code][len_hi][len_lo][data len-2]，段起于 i(j-1)，下个 marker 起点 = j + len + 1
            i = j + len + 1
        }
        return -1
    }
}
