package com.spektra.android

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.core.content.FileProvider
import com.hinnka.mycamera.ml.DnCNNDenoiseEstimator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 照搬 PhotonCamera 1.17.1.1 的 DnCNN 降噪，给观片台用的薄封装。
 *
 * 只做三件事：解码 → 调上游验证过的 [DnCNNDenoiseEstimator.denoisePatchwise] →
 * 把结果存成 app-private 的**新文件**（绝不覆盖原始成片），返回可供 FileProvider
 * 分享的 content Uri。算法本身一字未改。
 */
internal object DnDenoise {

    /** 降噪结果目录：已在 file_paths.xml 登记（files/exports/），FileProvider 可生成 uri。 */
    private fun outDir(ctx: Context): File =
        File(ctx.filesDir, "exports").apply { mkdirs() }

    /**
     * @param src 原始成片 Uri（观片台上的片子）
     * @param onProgress 0..1 进度回调（在主线程调用）
     * @return 降噪后的新片 content Uri；失败返回 null（调用方保留原片）
     */
    suspend fun denoise(
        ctx: Context,
        src: Uri,
        onProgress: ((Float) -> Unit)? = null,
    ): Uri? = withContext(Dispatchers.IO) {
        var estimator: DnCNNDenoiseEstimator? = null
        var bitmap: Bitmap? = null
        var out: Bitmap? = null
        try {
            bitmap = LtLoad.decode(ctx, src, LtLoad.FULL_EDGE) ?: run {
                Diagnostics.log("dndenoise", "解码失败 $src")
                return@withContext null
            }
            estimator = DnCNNDenoiseEstimator(ctx)
            out = estimator.denoisePatchwise(bitmap, strength = 0.8f) { p ->
                onProgress?.let { cb ->
                    kotlinx.coroutines.CoroutineScope(Dispatchers.Main).launch { cb(p) }
                }
            }
            if (out == null) {
                Diagnostics.log("dndenoise", "推理返回 null")
                return@withContext null
            }

            val f = File(outDir(ctx), "denoised_${System.currentTimeMillis()}.jpg")
            f.outputStream().use { s ->
                if (!out!!.compress(Bitmap.CompressFormat.JPEG, 95, s)) {
                    Diagnostics.log("dndenoise", "JPEG 编码失败")
                    return@withContext null
                }
            }
            val uri = FileProvider.getUriForFile(
                ctx, "${ctx.packageName}.fileprovider", f
            )
            Diagnostics.log("dndenoise", "出片 ${out!!.width}x${out!!.height} ${f.length()}B")
            uri
        } catch (t: Throwable) {
            Diagnostics.log("dndenoise", "失败 ${t.javaClass.simpleName}: ${t.message}")
            null
        } finally {
            estimator?.close()
            out?.recycle()
            bitmap?.recycle()
        }
    }
}
