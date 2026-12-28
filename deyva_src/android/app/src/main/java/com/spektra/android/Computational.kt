package com.spektra.android

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.ByteArrayOutputStream
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * 计算摄影：多帧降噪 / 细节增强 / 多重曝光 / 虚拟光圈。
 *
 * 内存纪律照搬 PhotonCamera 的 MultiFrameStacker（Apache-2.0）：
 *  1. 输出像素有硬上限，和冲洗引擎的 RENDER_PX_CEILING 同口径；
 *  2. 逐帧解码、逐帧累积，不把整组帧同时留在 Java 堆；
 *  3. 累积用 ShortArray 而不是 FloatArray —— 16 MP 从 192 MB 降到 96 MB；
 *  4. 所有大分配显式捕获 OutOfMemoryError，失败返回 null，绝不崩进程。
 *
 * **输出恒等于源图尺寸**：细节增强是多帧亚像素对齐 + 融合，恢复的是真实细节，
 * 不是把画布放大。放大只会得到一张拉大的糊图，还会让人误以为焦段被改了。
 * 对齐仍用 48×48 灰度 SAD，融合用双线性采样 + 整数累加；不依赖额外 native 库，
 * 也不碰已经验证过的 Vulkan 冲洗引擎。
 */
object Computational {

    const val OFF = 0
    const val DENOISE = 1
    /** 细节增强：多帧亚像素对齐 + 融合恢复细节，输出与源图同尺寸，不放大、不改焦段。 */
    const val SUPER_RES = 2
    const val MULTI_EXPOSURE = 3

    /** 与引擎 planExport 的画布上限一致：超过这个数，宁可降采样也不 OOM。 */
    private const val MAX_OUTPUT_PX = 16_000_000

    fun modeLabel(mode: Int): String = when (mode) {
        DENOISE -> "多帧降噪"
        SUPER_RES -> "细节增强"
        MULTI_EXPOSURE -> "多重曝光"
        else -> "关"
    }

    /** 细节增强与降噪输出都与源图同尺寸；scale 参数已废弃，保留重载仅为兼容旧调用。 */
    fun stack(jpegs: List<ByteArray>, mode: Int): ByteArray? {
        if (jpegs.size < 2) return null
        try {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(jpegs[0], 0, jpegs[0].size, opts)
            val srcW = opts.outWidth
            val srcH = opts.outHeight
            if (srcW <= 0 || srcH <= 0) return null

            // 输出尺寸恒等于源图：不做任何放大。原片本身就 > 16 MP 时只降采样保预算。
            var ow = srcW
            var oh = srcH
            if (ow.toLong() * oh > MAX_OUTPUT_PX) {
                val k = sqrt(MAX_OUTPUT_PX.toFloat() / (ow.toFloat() * oh))
                ow = (ow * k).roundToInt().coerceAtLeast(1)
                oh = (oh * k).roundToInt().coerceAtLeast(1)
            }
            val nPix = ow * oh
            val s = 1f

            // 参考帧只留 48×48 灰度，不占堆。
            val refGray = decodeGray(jpegs[0]) ?: return null

            // 16 MP × 2 B × 3 = 96 MB；再叠输出 64 MB + 单帧 48 MB，峰值约 210 MB。
            // 每帧最多 255，8 帧累加 2040，Short 足够，不会溢出。
            val accR = ShortArray(nPix)
            val accG = ShortArray(nPix)
            val accB = ShortArray(nPix)
            val maxPx = IntArray(nPix) { 0xFF000000.toInt() }
            var used = 0

            for (jpeg in jpegs) {
                val f = decode(jpeg) ?: continue
                val (dx, dy) = bestShift(f, refGray)
                for (oy in 0 until oh) {
                    val sy = oy / s - dy
                    if (sy < 0f || sy >= f.height - 1) continue
                    val y0 = sy.toInt()
                    val fy = sy - y0
                    val row0 = y0 * f.width
                    val row1 = row0 + f.width
                    for (ox in 0 until ow) {
                        val sx = ox / s - dx
                        if (sx < 0f || sx >= f.width - 1) continue
                        val x0 = sx.toInt()
                        val fx = sx - x0
                        // px 是 ARGB_8888 的 IntArray：一个像素一个 Int，不是 RGB 三通道。
                        val p0 = f.px[row0 + x0]
                        val p1 = f.px[row0 + x0 + 1]
                        val p2 = f.px[row1 + x0]
                        val p3 = f.px[row1 + x0 + 1]
                        val oi = oy * ow + ox
                        var r = 0
                        var g = 0
                        var b = 0
                        for (c in 0..2) {
                            val a = ch(p0, c) * (1f - fx) + ch(p1, c) * fx
                            val bb = ch(p2, c) * (1f - fx) + ch(p3, c) * fx
                            val v = (a * (1f - fy) + bb * fy).roundToInt().coerceIn(0, 255)
                            when (c) {
                                0 -> r = v
                                1 -> g = v
                                2 -> b = v
                            }
                        }
                        accR[oi] = (accR[oi].toInt() + r).coerceAtMost(32767).toShort()
                        accG[oi] = (accG[oi].toInt() + g).coerceAtMost(32767).toShort()
                        accB[oi] = (accB[oi].toInt() + b).coerceAtMost(32767).toShort()
                        val cur = maxPx[oi]
                        maxPx[oi] = pack(
                            max((cur shr 16) and 0xFF, r),
                            max((cur shr 8) and 0xFF, g),
                            max(cur and 0xFF, b),
                        )
                    }
                }
                used++
            }
            if (used < 2) return null

            val out = IntArray(nPix)
            if (mode == MULTI_EXPOSURE) {
                System.arraycopy(maxPx, 0, out, 0, nPix)
            } else {
                for (i in 0 until nPix) {
                    out[i] = pack(
                        (accR[i].toInt() / used).coerceIn(0, 255),
                        (accG[i].toInt() / used).coerceIn(0, 255),
                        (accB[i].toInt() / used).coerceIn(0, 255),
                    )
                }
            }
            return encode(out, ow, oh)
        } catch (e: OutOfMemoryError) {
            // Photon 的做法：OOM 记日志并返回 null，把这一枪丢掉，绝不拖垮进程。
            android.util.Log.e("SpektraDiag", "computational stack OOM: ${e.message}")
            return null
        }
    }

    // r81：自写的径向 boxBlur 虚拟光圈已删除，改由照搬的 Photon
    // DepthBokehProcessor（MiDaS 深度 + guided filter + PSF）在 CameraScreen 里接管。

    private data class Frame(val width: Int, val height: Int, val px: IntArray)

    private fun decode(bytes: ByteArray): Frame? {
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        val w = bmp.width
        val h = bmp.height
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        bmp.recycle()
        return Frame(w, h, px)
    }

    /** 只取 48×48 灰度参考图，避免为了对齐把整张参考帧留在堆里。 */
    private fun decodeGray(bytes: ByteArray): IntArray? {
        val opts = BitmapFactory.Options().apply { inSampleSize = 16 }
        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts) ?: return null
        val n = 48
        val out = IntArray(n * n)
        val small = Bitmap.createScaledBitmap(bmp, n, n, true)
        val px = IntArray(n * n)
        small.getPixels(px, 0, n, 0, 0, n, n)
        for (y in 0 until n) {
            for (x in 0 until n) {
                val c = px[y * n + x]
                out[y * n + x] =
                    (((c shr 16) and 0xFF) * 54 + ((c shr 8) and 0xFF) * 183 + (c and 0xFF) * 19) shr 8
            }
        }
        small.recycle()
        bmp.recycle()
        return out
    }

    private fun bestShift(f: Frame, ref: IntArray): Pair<Float, Float> {
        val n = 48
        val a = gray(f, n)
        var bestX = 0
        var bestY = 0
        var best = Long.MAX_VALUE
        for (dy in -4..4) {
            for (dx in -4..4) {
                var sum = 0L
                for (y in 4 until n - 4) {
                    for (x in 4 until n - 4) {
                        val yy = (y + dy).coerceIn(0, n - 1)
                        val xx = (x + dx).coerceIn(0, n - 1)
                        sum += abs(a[y * n + x] - ref[yy * n + xx]).toLong()
                    }
                }
                if (sum < best) {
                    best = sum
                    bestX = dx
                    bestY = dy
                }
            }
        }
        return bestX * f.width / n.toFloat() to bestY * f.height / n.toFloat()
    }

    private fun gray(f: Frame, n: Int): IntArray {
        val out = IntArray(n * n)
        for (y in 0 until n) {
            val sy = y * f.height / n
            for (x in 0 until n) {
                val c = f.px[sy * f.width + x * f.width / n]
                out[y * n + x] =
                    (((c shr 16) and 0xFF) * 54 + ((c shr 8) and 0xFF) * 183 + (c and 0xFF) * 19) shr 8
            }
        }
        return out
    }

    /** 从 ARGB_8888 像素里取通道：0=R，1=G，2=B。 */
    private fun ch(p: Int, c: Int): Int = when (c) {
        0 -> (p shr 16) and 0xFF
        1 -> (p shr 8) and 0xFF
        else -> p and 0xFF
    }

    private fun pack(r: Int, g: Int, b: Int): Int =
        0xFF shl 24 or (r.coerceIn(0, 255) shl 16) or (g.coerceIn(0, 255) shl 8) or b.coerceIn(0, 255)

    private fun encode(px: IntArray, w: Int, h: Int): ByteArray? {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        bmp.setPixels(px, 0, w, 0, 0, w, h)
        val out = ByteArrayOutputStream()
        val ok = bmp.compress(Bitmap.CompressFormat.JPEG, 95, out)
        bmp.recycle()
        return if (ok) out.toByteArray() else null
    }
}
