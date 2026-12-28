package com.spektra.android

import android.graphics.Bitmap
import android.graphics.ColorSpace
import com.hinnka.mycamera.lut.LutImageProcessor
import com.hinnka.mycamera.utils.YuvProcessor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.ByteOrder

/**
 * r83.1：照搬 PhotonCamera 1.17.1.1 的 16-bit 出图渲染，给相机阶段一用。
 *
 * 链路（全部是上游验证过的实现，这里只做接线）：
 *   16-bit JXL 文件 → YuvProcessor.loadCompressedArgb（native）→ LutImageProcessor.applyLut
 *   （NLM 降噪 + 锐化，lutConfig=null 不套胶片调色，那是引擎阶段二的事）→ 8-bit 照片。
 *
 * 相机/引擎解耦：本对象只把 16-bit 原始底片渲成更清楚的 8-bit 照片，
 * 不碰 FotoFilm 引擎，也不改变卷柜/冲洗链路。
 */
internal object PhotonRender {

    /** 降噪/锐化强度（上游 0..1 口径）。0.35 降噪 + 0.5 锐化，保守起步。 */
    private const val NOISE_REDUCTION = 0.35f
    private const val CHROMA_NR = 0.25f
    private const val SHARPENING = 0.5f

    private var processor: LutImageProcessor? = null

    /**
     * @param jxlPath processAndSaveYuv 写出的 16-bit JXL 原始底片
     * @return 渲染后的 8-bit 照片 Bitmap；失败返回 null（调用方回退 native 的 8-bit 直出）
     */
    suspend fun render(jxlPath: String): Bitmap? = withContext(Dispatchers.IO) {
        var buffer: java.nio.ByteBuffer? = null
        try {
            val dims = YuvProcessor.getCompressedArgbDimensions(jxlPath)
                ?: run {
                    Diagnostics.log("photonRender", "读 JXL 尺寸失败 $jxlPath")
                    return@withContext null
                }
            val w = dims[0]
            val h = dims[1]
            buffer = YuvProcessor.loadCompressedArgb(jxlPath)
                ?: run {
                    Diagnostics.log("photonRender", "loadCompressedArgb 返回 null")
                    return@withContext null
                }
            buffer.order(ByteOrder.nativeOrder())
            val shorts = buffer.asShortBuffer()

            // 诊断：确认 FP16 输入与输出的亮度范围（区分 JXL 暗 vs 渲染暗）
            runCatching {
                val step = maxOf(1, shorts.limit() / 2048)
                var mn = Float.MAX_VALUE
                var mx = -Float.MAX_VALUE
                var sum = 0f
                var n = 0
                var i = 0
                while (i + 3 < shorts.limit()) {
                    val r = halfToFloat(shorts[i])
                    if (r > 0f) {
                        mn = minOf(mn, r); mx = maxOf(mx, r); sum += r; n++
                    }
                    i += step * 4
                }
                Diagnostics.log("photonRender", "FP16 输入 R 均值=${if (n > 0) sum / n else 0f} 最大=$mx 最小=$mn 样本=$n")
            }

            if (processor == null) processor = LutImageProcessor()
            val bmp = processor!!.applyLut(
                argbData = shorts,
                width = w,
                height = h,
                colorSpace = ColorSpace.get(ColorSpace.Named.SRGB),
                isHlgInput = false,
                lutConfig = null,              // 不套 LUT：胶片调色是引擎阶段二的事
                colorRecipeParams = null,
                sharpeningValue = SHARPENING,
                noiseReductionValue = NOISE_REDUCTION,
                chromaNoiseReductionValue = CHROMA_NR,
            )
            Diagnostics.log("photonRender", "出片 ${bmp.width}x${bmp.height} NR=$NOISE_REDUCTION sharp=$SHARPENING")
            var meanR = -1L
            runCatching {
                var sum = 0L
                var cnt = 0
                for (y in 0 until bmp.height step 64) {
                    for (x in 0 until bmp.width step 64) {
                        sum += (bmp.getPixel(x, y) shr 16 and 0xff).toLong()
                        cnt++
                    }
                }
                meanR = if (cnt > 0) sum / cnt else 0
                Diagnostics.log("photonRender", "输出 R 均值=$meanR 样本=$cnt")
            }
            // 兜底：HAL 首帧偶发全黑 YUV（会话刚建好、AE 还没收敛时遇到过）。
            // 重渲结果近黑就放弃替换，保留 native 直接出的 8-bit，绝不把照片变黑。
            if (meanR in 0..3) {
                Diagnostics.log("photonRender", "渲染结果近黑，保留 native 8-bit 原片")
                bmp.recycle()
                return@withContext null
            }
            bmp
        } catch (t: Throwable) {
            Diagnostics.log("photonRender", "渲染失败 ${t.javaClass.simpleName}: ${t.message}")
            null
        } finally {
            if (buffer != null) runCatching { YuvProcessor.free(buffer!!) }
        }
    }

    fun release() {
        runCatching { processor?.release() }
        processor = null
    }

    private fun halfToFloat(v: Short): Float {
        val bits = v.toInt() and 0xffff
        val sign = if (bits and 0x8000 != 0) -1f else 1f
        val exp = (bits shr 10) and 0x1f
        val mant = bits and 0x3ff
        return when {
            exp == 0 -> sign * Math.scalb(mant.toFloat(), -24)
            exp == 31 -> if (mant == 0) sign * Float.POSITIVE_INFINITY else Float.NaN
            else -> sign * Math.scalb((mant + 1024).toFloat(), exp - 25)
        }
    }
}
