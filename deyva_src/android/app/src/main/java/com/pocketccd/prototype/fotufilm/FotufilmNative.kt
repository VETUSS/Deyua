package com.pocketccd.prototype.fotufilm

/**
 * `libfotufilm_android.so` 的 JNI 边界（r171.9.28）。
 *
 * **为什么包名是别人的**：上游 Fotufilm 的 Android 移植把 JNI 符号写死成
 * `Java_com_pocketccd_prototype_fotufilm_FotufilmNative_*`（见
 * `native/fotufilm_jni.cpp` 的 `extern "C"` 导出）。.so 是预编译产物，符号名
 * 编在里面，改不了；要让 `System.loadLibrary` 之后能解析到它们，唯一的办法是在
 * 我们自己的 APK 里提供**同一个包名 + 同一个类名**。所以这个文件不在
 * `com.spektra.android` 下 —— 它是 .so 的 ABI 契面，不是我们的业务代码。
 *
 * **这个 object 不能是 internal**：Kotlin 会给 internal 成员的名字加模块后缀
 * （`nativeProcess$app_release`），那样 JNI 侧按 `nativeProcess` 找符号就会
 * `UnsatisfiedLinkError`。所以这里全部是 public。
 *
 * 库缺失不是致命错误：没放 `.so` 时 [loaded] 为 false，界面据此把 FotoFilm
 * 面板标成"未安装"，而不是让 App 崩掉。
 */
object FotufilmNative {

    private const val LIBRARY = "fotufilm_android"

    /**
     * 上游这个 .so 是按 **API 29** 编的（ELF 里 .note.android.ident 写着 0x1d）。
     * 应用 minSdk 是 24，所以旧机上不能硬 load：链接器会报符号缺失，日志里一片红。
     * 这里先看系统版本，给一句人能看懂的话。
     */
    private val loadResult: Result<Unit> =
        if (android.os.Build.VERSION.SDK_INT < 29) {
            Result.failure(UnsupportedOperationException("FotoFilm 引擎需要 Android 10（API 29）以上"))
        } else {
            runCatching { System.loadLibrary(LIBRARY) }
        }

    val loaded: Boolean get() = loadResult.isSuccess
    val loadFailure: Throwable? get() = loadResult.exceptionOrNull()

    const val OK = 0
    const val ERROR_INVALID_ARGUMENT = -1
    const val ERROR_BAD_PACK = -2
    const val ERROR_BUFFER_TOO_SMALL = -3
    const val ERROR_KERNEL_FAILED = -4

    external fun nativeAbiVersion(): Int
    external fun nativeAvailable(): Boolean
    external fun nativeOpenPack(bytes: ByteArray): Long
    external fun nativeReleasePack(handle: Long)
    external fun nativePackInfo(handle: Long): IntArray?
    external fun nativeMaxHalo(handle: Long): Int
    external fun nativeProcess(
        handle: Long,
        inputR: java.nio.ByteBuffer, inputG: java.nio.ByteBuffer, inputB: java.nio.ByteBuffer,
        outputR: java.nio.ByteBuffer, outputG: java.nio.ByteBuffer, outputB: java.nio.ByteBuffer,
        width: Int, height: Int, featureMask: Int, seed: Int,
    ): Int
    external fun nativeProcessStrip(
        handle: Long,
        inputR: java.nio.ByteBuffer, inputG: java.nio.ByteBuffer, inputB: java.nio.ByteBuffer,
        outputR: java.nio.ByteBuffer, outputG: java.nio.ByteBuffer, outputB: java.nio.ByteBuffer,
        inputWidth: Int, inputHeight: Int, outputWidth: Int, outputHeight: Int,
        originX: Int, originY: Int, interiorTop: Int, interiorHeight: Int,
        featureMask: Int, seed: Int,
    ): Int
    external fun nativeLastError(): String?

    fun describe(code: Int): String {
        val what = when (code) {
            OK -> "成功"
            ERROR_INVALID_ARGUMENT -> "参数非法"
            ERROR_BAD_PACK -> "档案不合法"
            ERROR_BUFFER_TOO_SMALL -> "缓冲区太小"
            ERROR_KERNEL_FAILED -> "Halide 内核失败"
            else -> "未知错误码 $code"
        }
        val detail = runCatching { nativeLastError() }.getOrNull()
        return if (detail.isNullOrBlank()) what else "$what：$detail"
    }
}
