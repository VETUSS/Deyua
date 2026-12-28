package com.hinnka.mycamera.processor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.hinnka.mycamera.ml.DepthEstimator
import com.hinnka.mycamera.utils.PLog
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

/**
 * 照搬 PhotonCamera 1.17.1.1 的 DepthBokehProcessor（guided-filter 深度虚化）。
 * 唯一改动：深度图缓存目录从 Photon 的 GalleryManager 换成 Deyva 的 app-private 目录，
 * 算法本身（MiDaS 深度估计 → 极性校正 → JBU 上采样 → PSF splatting）一字未动。
 */
class DepthBokehProcessor(context: Context) {
    companion object {
        private const val TAG = "DepthBokehProcessor"
        private val modelLock = Any()
        @Volatile
        var preferredModel: String = DepthEstimator.MODEL_MIDAS
        @Volatile
        private var appCtx: Context? = null
        @Volatile
        private var active: DepthEstimator? = null
        @Volatile
        private var activeModel: String = DepthEstimator.MODEL_MIDAS
        @Volatile
        private var loading = false
        @Volatile
        private var photoProcessor: DepthBokehProcessor? = null
        /** 最近一次虚化在焦点处读到的相对深度（用于界面回显「点哪、对焦在哪」）。 */
        @Volatile
        var lastFocusDepth: Float? = null
        @Volatile
        var lastFocusAtMs: Long = 0L

        /** 照片编辑链路复用的离屏虚化处理器（与相机页互不抢实例）。 */
        fun forPhotos(ctx: Context): DepthBokehProcessor {
            photoProcessor?.let { return it }
            return synchronized(modelLock) {
                photoProcessor ?: DepthBokehProcessor(ctx.applicationContext)
                    .also { photoProcessor = it }
            }
        }

        /** 供「开源组件」页显示当前深度模型的实际加载状态与推理后端。 */
        fun modelStatus(): String {
            if (loading) return "加载中…（${modelLabel(preferredModel)}）"
            val e = active ?: return "未加载 · 内置 MiDaS / DA-V2 均已随包，点下方按钮预加载"
            return if (e.modelReady) "就绪 · ${e.delegateName} · ${e.shapeInfo}"
            else "加载失败 · ${e.lastError ?: "未知原因"}"
        }

        fun modelLabel(asset: String): String =
            if (asset == DepthEstimator.MODEL_DEPTH_ANYTHING_V2) "Depth Anything V2 Small · 99 MB"
            else "MiDaS · 17 MB"

        /** 在后台线程预先初始化所选模型并把结果回显到「开源组件」页。 */
        fun warmup(context: Context? = null) {
            if (context != null) appCtx = context.applicationContext
            val c = appCtx ?: return
            synchronized(modelLock) {
                if (active != null && activeModel == preferredModel && active!!.modelReady) return@synchronized
                loading = true
                try {
                    if (active == null || activeModel != preferredModel) {
                        active?.close()
                        activeModel = preferredModel
                        active = DepthEstimator(c, preferredModel)
                    }
                } catch (t: Throwable) {
                    PLog.e(TAG, "warmup failed: $preferredModel", t)
                } finally {
                    loading = false
                }
            }
        }
    }

    private val appContext = context.applicationContext
    private val processor = OglBokehProcessor()
    private val mutex = Mutex()

    init {
        appCtx = appContext
    }

    /** 来自「开源组件」页的开关：MiDaS / Depth Anything V2 Small（Apache-2.0）。 */
    private fun estimator(): DepthEstimator {
        warmup()
        return active ?: error("深度模型初始化失败：$preferredModel")
    }

    private fun depthFile(photoId: String): File {
        val tag = if (activeModel == DepthEstimator.MODEL_DEPTH_ANYTHING_V2) "dav2" else "midas"
        return File(File(appContext.filesDir, "depthcache"), "${photoId}_$tag.png")
    }

    /**
     * 对高分辨率图施加光学级计算虚化。
     * @param originalImage 高分辨率 RGB 图
     * @param focusX/focusY 用户对焦的归一化坐标（0-1）
     * @param aperture 模拟光圈值（1.4 强虚化，16 无虚化）
     */
    suspend fun applyHighQualityBokeh(
        photoId: String?,
        originalImage: Bitmap,
        focusX: Float?,
        focusY: Float?,
        aperture: Float
    ): Bitmap = mutex.withLock {
        if (aperture > 16.0f || aperture <= 0f) return@withLock originalImage

        var depthMap: Bitmap? = null
        var cacheFile: File? = null
        if (photoId != null) {
            cacheFile = depthFile(photoId)
            if (cacheFile.exists()) {
                depthMap = runCatching { BitmapFactory.decodeFile(cacheFile.absolutePath) }.getOrNull()
            }
        }

        val inputForBokeh = ensureArgb8888(originalImage)
        try {
        if (depthMap == null) {
            depthMap = try { estimator().estimateDepth(inputForBokeh) } catch (t: Throwable) {
                PLog.e(TAG, "depth estimate failed: ${t.javaClass.simpleName}"); null
            }
            if (depthMap != null && cacheFile != null) {
                runCatching {
                    cacheFile.parentFile?.mkdirs()
                    java.io.FileOutputStream(cacheFile).use { out ->
                        depthMap!!.compress(Bitmap.CompressFormat.PNG, 100, out)
                    }
                }
            }
        }

        var result: Bitmap? = null
        if (depthMap != null) {
            val fx = focusX ?: 0.5f
            val fy = focusY ?: 0.5f
            val prepared = DepthBokehDepthPreprocessor.prepare(depthMap, fx, fy)
            lastFocusDepth = prepared.focusDepth
            lastFocusAtMs = System.currentTimeMillis()
            PLog.d(
                TAG,
                "Prepared bokeh depth: focus=($fx,$fy) inverted=${prepared.inverted} focusDepth=${prepared.focusDepth} " +
                    "normalScore=${prepared.normalScore} invertedScore=${prepared.invertedScore}"
            )
            result = processor.applyBokeh(
                inputForBokeh, prepared.depthMap, fx, fy, aperture
            )
        }
        return@withLock result ?: originalImage
        } finally {
            if (inputForBokeh !== originalImage && !inputForBokeh.isRecycled) {
                inputForBokeh.recycle()
            }
        }
    }

    private fun ensureArgb8888(bitmap: Bitmap): Bitmap {
        if (bitmap.config == Bitmap.Config.ARGB_8888) return bitmap
        return bitmap.copy(Bitmap.Config.ARGB_8888, false) ?: bitmap
    }

    fun close() {
        synchronized(modelLock) {
            runCatching { active?.close() }
            active = null
        }
    }
}
