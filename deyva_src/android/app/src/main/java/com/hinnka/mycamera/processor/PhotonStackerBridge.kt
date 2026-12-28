package com.hinnka.mycamera.processor

import android.graphics.Bitmap
import java.nio.ByteBuffer

/**
 * PhotonCamera 1.17.1.1 native 多帧堆栈的 JNI 桥接（照搬验证过的实现）。
 *
 * 包名/类名刻意与 Photon 一致 —— native 库的 JNI 符号是
 * `Java_com_hinnka_mycamera_processor_MultiFrameStacker_*`，符号解析只看包名+类名+方法名。
 * 但方法名不能直接叫 MultiFrameStacker（会和公开 API 混淆），所以这里用一个技巧：
 *
 * 实际上 JNI 符号绑定的是**声明 native 方法的那个类的全限定名**。因此这个 bridge
 * 必须就叫 `MultiFrameStacker`。为了不和 Deyva 侧的同名类冲突，整个文件内容都是
 * Photon 原类的精简版（只保留 native 声明 + 一个 stack 入口），包名独立。
 *
 * 加载的 .so 是从 Photon 官方 release APK 提取的 libmy-native-lib.so，
 * 与 Deyva 的 spektrafilm_engine / jni_bridge / jni_raw 完全独立，互不干扰。
 */
object MultiFrameStacker {

    init {
        System.loadLibrary("my-native-lib")
    }

    private external fun createStackerNative(width: Int, height: Int, enableSuperRes: Boolean): Long

    private external fun stageFrameNative(
        stackerPtr: Long,
        yBuffer: ByteBuffer, uBuffer: ByteBuffer, vBuffer: ByteBuffer,
        yRowStride: Int, uvRowStride: Int, uvPixelStride: Int, format: Int,
    )

    private external fun processFrameNative(stackerPtr: Long, index: Int)
    private external fun clearStagedFramesNative(stackerPtr: Long)

    private external fun processStackNative(
        stackerPtr: Long, outBitmap: Bitmap?, rotation: Int,
        targetWR: Int, targetHR: Int, outputPath: String?,
    )

    private external fun releaseStackerNative(stackerPtr: Long)

    private external fun createVulkanStackerNative(width: Int, height: Int, enableSuperRes: Boolean): Long
    private external fun addVulkanFrameNative(
        stackerPtr: Long, hardwareBuffer: android.hardware.HardwareBuffer,
    ): Boolean
    private external fun processVulkanStackNative(
        stackerPtr: Long, outBitmap: Bitmap?, rotation: Int,
    ): Boolean
    private external fun releaseVulkanStackerNative(stackerPtr: Long)
    private external fun resetVulkanStackerNative(stackerPtr: Long): Boolean

    /** 设备是否具备可用的 Photon native stacker（.so 能否加载）。 */
    @Volatile var available: Boolean = true
        private set

    init {
        available = try {
            // 触发一次符号解析；create 只是分配一个空 stacker，随即释放。
            val p = createStackerNative(16, 16, false)
            if (p != 0L) releaseStackerNative(p)
            true
        } catch (t: Throwable) {
            android.util.Log.e("SpektraDiag", "Photon native stacker 不可用：${t.javaClass.simpleName} ${t.message}")
            false
        }
    }

    /**
     * 用 YUV_420_888 的 Image planes 堆栈多帧（Photon legacy 路径，不需要 HardwareBuffer）。
     *
     * @param frames 每帧是 (Y, U, V 三个 direct ByteBuffer + strides + format)
     * @return 合成后的 Bitmap；失败返回 null（调用方回退原片）。
     */
    fun stackYuv(
        frames: List<YuvFrame>,
        width: Int, height: Int,
        rotation: Int = 0,
        superRes: Boolean = false,
        targetW: Int = width, targetH: Int = height,
    ): Bitmap? {
        if (!available || frames.isEmpty()) return null
        val ptr = try { createStackerNative(width, height, superRes) } catch (t: Throwable) {
            return null
        }
        if (ptr == 0L) return null
        try {
            for (f in frames) {
                stageFrameNative(
                    ptr, f.y, f.u, f.v, f.yRowStride, f.uvRowStride, f.uvPixelStride, f.format,
                )
            }
            for (i in frames.indices) processFrameNative(ptr, i)
            clearStagedFramesNative(ptr)
            // 先按目标尺寸建位图，native 直接写它的像素。OOM 在这里兜住。
            val out = try {
                Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
            } catch (e: OutOfMemoryError) {
                return null
            }
            processStackNative(ptr, out, rotation, targetW, targetH, null)
            return out
        } catch (t: Throwable) {
            android.util.Log.e("SpektraDiag", "Photon stack 失败：${t.javaClass.simpleName} ${t.message}")
            return null
        } finally {
            try { releaseStackerNative(ptr) } catch (_: Throwable) {}
        }
    }

    data class YuvFrame(
        val y: ByteBuffer, val u: ByteBuffer, val v: ByteBuffer,
        val yRowStride: Int, val uvRowStride: Int, val uvPixelStride: Int,
        val format: Int,
    )

    /**
     * 直接用 Deyva 现有的 JPEG 连拍帧喂 Photon 原生堆栈（零会话改动）。
     *
     * 画质关键在 Photon 的 LK 光流对齐 + 结构张量核回归 + 鲁棒融合，而不是输入
     * 是否来自相机 YUV 流；JPEG 解码回 YUV420 虽有一次量化损失，但融合算法仍是
     * 上游验证过的那一套，远好于逐帧平均。
     *
     * **输出恒等于源图尺寸**：Photon 上游的 `enableSuperResolution=true` 会把画布
     * 放大 2×（那才是"超分"），但那是插值拉大的糊图、还会让人误以为焦段被改。
     * 这里一律传 `superRes=false` —— 亚像素对齐 + 各向异性核回归照样恢复细节，
     * 输出锁在原尺寸。这不是 AI 大模型，是上游验证过的经典多帧融合。
     *
     * @param mode 保留兼容（1=降噪 2=细节增强 3=多重曝光），本路径统一同尺寸融合
     * @return 合成后的 JPEG；失败返回 null（调用方回退到 Computational.stack）
     */
    fun stackJpegs(jpegs: List<ByteArray>, mode: Int): ByteArray? {
        if (!available || jpegs.size < 2) return null
        val first = try {
            android.graphics.BitmapFactory.decodeByteArray(jpegs[0], 0, jpegs[0].size)
        } catch (t: Throwable) { return null } ?: return null
        val w = first.width and 1.inv()
        val h = first.height and 1.inv()
        // 细节增强 = 多帧亚像素对齐 + 核回归重建**细节**，不是把画面放大。
        // 输出始终与源图同尺寸：tw=th=w/h。Photon 的 legacy stacker 在
        // enableSuperRes=false 时仍做 LK 对齐 + 各向异性核回归 + 细节恢复，
        // 这正是"细节更好"的部分；把画布放大只会得到一张拉大的糊图。
        val tw = w
        val th = h
        val superRes = false

        val frames = ArrayList<YuvFrame>(jpegs.size)
        try {
            for (bytes in jpegs) {
                val bmp = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    ?: continue
                frames += rgbToYuv420(bmp, w, h)
                if (bmp !== first) bmp.recycle()
            }
            first.recycle()
            if (frames.size < 2) return null
            val out = stackYuv(frames, w, h, 0, superRes, tw, th) ?: return null
            val stream = java.io.ByteArrayOutputStream()
            if (!out.compress(android.graphics.Bitmap.CompressFormat.JPEG, 95, stream)) {
                out.recycle(); return null
            }
            out.recycle()
            return stream.toByteArray()
        } catch (e: OutOfMemoryError) {
            android.util.Log.e("SpektraDiag", "Photon stackJpegs OOM: ${e.message}")
            return null
        } catch (t: Throwable) {
            android.util.Log.e("SpektraDiag", "Photon stackJpegs 失败：${t.javaClass.simpleName} ${t.message}")
            return null
        }
    }

    /** RGB(ARGB_8888) → I420 的 Y/U/V 三个 direct buffer，布局与 stageFrameNative 一致。 */
    private fun rgbToYuv420(bmp: android.graphics.Bitmap, w: Int, h: Int): YuvFrame {
        val scaled = if (bmp.width != w || bmp.height != h)
            android.graphics.Bitmap.createScaledBitmap(bmp, w, h, true) else bmp
        val px = IntArray(w * h)
        scaled.getPixels(px, 0, w, 0, 0, w, h)
        if (scaled !== bmp) scaled.recycle()

        val yBuf = ByteBuffer.allocateDirect(w * h)      // yRowStride = w，pixelStride = 1
        val uBuf = ByteBuffer.allocateDirect((w / 2) * (h / 2)) // uvPixelStride = 1
        val vBuf = ByteBuffer.allocateDirect((w / 2) * (h / 2))
        for (r in 0 until h) {
            for (c in 0 until w) {
                val p = px[r * w + c]
                val rr = (p shr 16) and 0xFF
                val gg = (p shr 8) and 0xFF
                val bb = p and 0xFF
                // BT.709 全范围，与 Photon rgb2ycbcr 的 (0.2126,0.7152,0.0722) 一致
                val y = (0.2126 * rr + 0.7152 * gg + 0.0722 * bb).toInt().coerceIn(0, 255)
                yBuf.put(r * w + c, y.toByte())
            }
        }
        // 2×2 平均下采样到 4:2:0
        for (r in 0 until h / 2) {
            for (c in 0 until w / 2) {
                var u = 0; var v = 0
                for (dy in 0..1) for (dx in 0..1) {
                    val p = px[(r * 2 + dy) * w + (c * 2 + dx)]
                    val rr = (p shr 16) and 0xFF
                    val gg = (p shr 8) and 0xFF
                    val bb = p and 0xFF
                    u += (-0.1146 * rr - 0.3854 * gg + 0.5 * bb + 128).toInt().coerceIn(0, 255)
                    v += (0.5 * rr - 0.4542 * gg - 0.0458 * bb + 128).toInt().coerceIn(0, 255)
                }
                val idx = r * (w / 2) + c
                uBuf.put(idx, (u / 4).toByte())
                vBuf.put(idx, (v / 4).toByte())
            }
        }
        return YuvFrame(yBuf, uBuf, vBuf, w, w / 2, 1, 35 /* ImageFormat.YUV_420_888 */)
    }
}
