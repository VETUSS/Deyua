package com.spektra.android

import android.content.Context
import android.net.Uri
import com.hinnka.mycamera.ml.DepthEstimator
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.MappedByteBuffer
import java.nio.channels.FileChannel
import java.security.MessageDigest

/**
 * Depth Anything V2 Base 可选的独立模型包（CC BY-NC 4.0，仅自用非商用）。
 *
 * 371 MB 的 FP32 权重不随主包分发，改由「关于」页手动导入：
 * 主包减重 56%，已装用户覆盖升级保留 filesDir，不重复下载。
 * 导入时按字节数与 SHA-256 双重校验，换用临时文件 + 原子 rename，
 * 中途失败不留半截文件；加载仍与 assets 版一样走 mmap，推理路径完全相同。
 */
object BaseModelStore {
    const val ASSET_NAME = DepthEstimator.MODEL_DEPTH_ANYTHING_V2_BASE
    const val EXPECTED_SIZE = 388825580L
    const val EXPECTED_SHA256 = "7e34a1fc6f516919e8b0e2fd5759e8197ad5e842437fe2518c60e245b980233b"

    fun file(ctx: Context): File = File(File(ctx.filesDir, "oss"), ASSET_NAME)

    /** 加载与运行时只查大小，避免每次开模型都重算 371 MB 摘要。 */
    fun isReady(ctx: Context): Boolean = file(ctx).let { f -> f.isFile && f.length() == EXPECTED_SIZE }

    fun mappedFile(ctx: Context): MappedByteBuffer {
        val f = file(ctx)
        if (!isReady(ctx)) {
            throw IllegalStateException("V2 Base 模型包未导入，请在「关于」中导入（371 MB）")
        }
        return FileInputStream(f).use { input ->
            input.channel.map(FileChannel.MapMode.READ_ONLY, 0L, f.length())
        }
    }

    /** 在 IO 线程调用：流式拷贝 + SHA-256 校验，成功后原子替换。 */
    fun importFrom(ctx: Context, uri: Uri): Result<Unit> = runCatching {
        val target = file(ctx)
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "${target.name}.tmp")
        val digest = MessageDigest.getInstance("SHA-256")
        var bytes = 0L
        try {
            val input = ctx.contentResolver.openInputStream(uri)
                ?: throw IllegalStateException("无法读取所选文件")
            input.use { ins ->
                FileOutputStream(tmp).use { out ->
                    val arr = ByteArray(256 * 1024)
                    while (true) {
                        val n = ins.read(arr)
                        if (n <= 0) break
                        digest.update(arr, 0, n)
                        out.write(arr, 0, n)
                        bytes += n
                    }
                }
            }
            if (bytes != EXPECTED_SIZE) {
                throw IllegalStateException("文件大小不符：期望 $EXPECTED_SIZE 字节，实际 $bytes 字节")
            }
            val actual = digest.digest().joinToString("") { "%02x".format(it) }
            if (!actual.equals(EXPECTED_SHA256, ignoreCase = true)) {
                throw IllegalStateException("SHA-256 校验失败，请重新下载官方模型包")
            }
            if (!tmp.renameTo(target)) {
                if (target.exists()) target.delete()
                if (!tmp.renameTo(target)) throw IllegalStateException("写入模型文件失败")
            }
        } finally {
            if (tmp.exists()) tmp.delete()
        }
    }
}
