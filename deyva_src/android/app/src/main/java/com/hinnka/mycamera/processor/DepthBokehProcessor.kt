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
        @Volatile
        private var loadError: String? = null
        /** 深度图只与照片内容和模型有关，与焦点/光圈无关：同图改焦点直接复用，跳过 Base 数十秒推理。 */
        @Volatile
        private var cachedDepthKey: String? = null
        @Volatile
        private var cachedDepthMap: Bitmap? = null

        fun clearDepthCache() {
            cachedDepthKey = null
            cachedDepthMap = null
        }

        fun modelStatus(): String {
            if (loading) return "加载中…（${modelLabel(preferredModel)}）"
            val e = active
            if (e == null) return "未就绪 · 点「立即加载并检查模型」预加载 ${modelLabel(preferredModel)}"
            if (activeModel != preferredModel) {
                val why = loadError?.let { "（$it）" } ?: ""
                return "未就绪 · 当前 ${modelLabel(activeModel)}，目标 ${modelLabel(preferredModel)}$why"
            }
            return if (e.modelReady) "就绪 · ${modelLabel(activeModel)} · ${e.delegateName} · ${e.shapeInfo}"
            else "加载失败 · ${modelLabel(activeModel)} · ${e.lastError ?: loadError ?: "未知原因"}"
        }

        fun modelLabel(asset: String): String = when (asset) {
            DepthEstimator.MODEL_DEPTH_ANYTHING_V2 -> "Depth Anything V2 Small · 99 MB"
            DepthEstimator.MODEL_DEPTH_ANYTHING_V2_BASE -> "Depth Anything V2 Base · 371 MB"
            else -> "MiDaS · 17 MB"
        }

        /** 在后台线程预先初始化所选模型并把结果回显到「开源组件」页。 */
        fun warmup(context: Context? = null) {
            if (context != null) appCtx = context.applicationContext
            val c = appCtx ?: return
            synchronized(modelLock) {
                // 锁内只取一次 preferredModel：UI 线程可能在锁外随时改写它，
                // 之前"先写 activeModel 再构造"会让 activeModel 与实际加载的模型不一致。
                val target = preferredModel
                val cur = active
                if (cur != null && activeModel == target && cur.modelReady) return@synchronized
                loading = true
                try {
                    // 先释放旧模型再加载新模型，避免 DA-V2 95 MB 与 MiDaS 两份 native 堆并存；
                    // 推理路径同样持有 modelLock，绝不会 close 正在推理的 Interpreter。
                    if (cur != null && activeModel != target) {
                        clearDepthCache()
                        active = null
                        cur.close()
                    }
                    var next = active
                    if (next == null) {
                        next = DepthEstimator(c, target)
                        active = next
                        activeModel = target
                    }
                    if (!next.modelReady && target != DepthEstimator.MODEL_MIDAS) {
                        // 目标模型加载失败时退回 MiDaS，不让深度虚化整体失效，但状态必须如实反映
                        loadError = next.lastError ?: "目标模型初始化失败"
                        PLog.w(TAG, "fallback to MiDaS because $target failed: ${next.lastError}")
                        next.close()
                        active = DepthEstimator(c, DepthEstimator.MODEL_MIDAS)
                        activeModel = DepthEstimator.MODEL_MIDAS
                    } else {
                        loadError = if (next.modelReady) null else (next.lastError ?: "初始化失败")
                    }
                } catch (t: Throwable) {
                    loadError = t.message ?: "加载异常"
                    PLog.e(TAG, "warmup failed: $target", t)
                } finally {
                    loading = false
                }
            }
        }

        /**
         * 在 modelLock 保护下执行推理：切换模型、warmup、close 与推理严格互斥，
         * 消除「推理中旧 Interpreter 被 close」导致的 native 闪退。
         */
        fun estimateLocked(bitmap: Bitmap): Bitmap? = synchronized(modelLock) {
            // modelLock 可重入：确保推理时 active 一定是当前所选模型，
            // 消除「切换模型后尚未 warmup 就点击对焦、用旧模型或空模型算」的问题。
            if (active == null || activeModel != preferredModel) warmup()
            active?.estimateDepth(bitmap)
        }
    }

    private val appContext = context.applicationContext
    private val processor = OglBokehProcessor()
    private val mutex = Mutex()

    init {
        appCtx = appContext
    }

    private fun depthFile(photoId: String): File {
        // v2：r55 曾因 Base 重复归一化写入错误深度缓存，换 tag 强制重算
        val tag = when (activeModel) {
            DepthEstimator.MODEL_DEPTH_ANYTHING_V2 -> "dav2_v2"
            DepthEstimator.MODEL_DEPTH_ANYTHING_V2_BASE -> "dav2b_v2"
            else -> "midas_v2"
        }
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

        val inputForBokeh = ensureArgb8888(originalImage)
        // 先确保 active 对齐所选模型，再用「模型 + 照片内容」作缓存键
        synchronized(modelLock) {
            if (active == null || activeModel != preferredModel) warmup()
        }
        val contentKey = contentKey(inputForBokeh, activeModel)
        var depthMap: Bitmap? = null
        var cacheFile: File? = null
        if (photoId != null) {
            cacheFile = depthFile(photoId)
            if (cacheFile.exists()) {
                depthMap = runCatching { BitmapFactory.decodeFile(cacheFile.absolutePath) }.getOrNull()
            }
        }
        if (depthMap == null && cachedDepthKey == contentKey) depthMap = cachedDepthMap

        try {
        if (depthMap == null) {
            val started = System.currentTimeMillis()
            depthMap = try { estimateLocked(inputForBokeh) } catch (t: Throwable) {
                PLog.e(TAG, "depth estimate failed: ${t.javaClass.simpleName}"); null
            }
            PLog.d(TAG, "depth inference ${modelLabel(activeModel)} cost=${System.currentTimeMillis() - started}ms")
            if (depthMap != null) {
                cachedDepthKey = contentKey
                cachedDepthMap = depthMap
                if (cacheFile != null) {
                    runCatching {
                        cacheFile.parentFile?.mkdirs()
                        java.io.FileOutputStream(cacheFile).use { out ->
                            depthMap!!.compress(Bitmap.CompressFormat.PNG, 100, out)
                        }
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

    /** 6×6 采样像素 + 尺寸 + 模型名构成内容签名；同图仅重算一次深度，焦点/光圈变化直接复用。 */
    private fun contentKey(bmp: Bitmap, model: String): String {
        val sb = StringBuilder("$model|${bmp.width}x${bmp.height}|")
        val n = 6
        for (gy in 0 until n) {
            for (gx in 0 until n) {
                val x = ((gx + 0.5f) / n * bmp.width).toInt().coerceIn(0, bmp.width - 1)
                val y = ((gy + 0.5f) / n * bmp.height).toInt().coerceIn(0, bmp.height - 1)
                sb.append(bmp.getPixel(x, y).ushr(8) and 0xFFFFFF).append(',')
            }
        }
        return sb.toString()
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
