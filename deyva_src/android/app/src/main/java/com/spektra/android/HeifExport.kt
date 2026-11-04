package com.spektra.android

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.media.MediaCodec
import android.media.MediaCodecList
import android.os.Build
import android.view.Surface
import java.io.File
import java.io.FileDescriptor
import java.io.FileOutputStream

/**
 * HEIF / HEIC 输出（r20）。
 *
 * 为什么用反射调 `android.media.HeifWriter`，而不是直接 `import`：
 * 本机编译用的 `platforms/android-34/android.jar` 是一份被裁过的 stub，里面**没有**
 * HeifWriter 这个类（`javap android.media.HeifWriter` 报"找不到符号"，api-versions.xml
 * 里也没有），直接引用编译不过。但这个类在真机上是公开 API（Android 9 / API 28 起），
 * 所以按名字找、按签名调 —— 找不到就整条 HEIF 选项不出现，不影响其它格式。
 *
 * 编码走 HeifWriter 的 **Surface 模式**：把已经冲洗好的 Bitmap 画到它给的输入
 * Surface 上，由系统 HEVC 编码器压成 HEIF。这条路上没有我们自己的容器封装，
 * 出来的就是标准 `.heic`（ftyp heic），相册 / 微信 / 系统分享都能直接吃。
 *
 * 三点必须交代清楚：
 *  ① 只有 HEVC（video/hevc）编码器存在时才认为可用 —— 有 HEIC 解码器不等于能编码；
 *  ② HEIF 里没有 ICC 的位置（HeifWriter 不写 colr 盒），所以**强制 sRGB**：调用方
 *     用 sRGB 渲染，面板里也把色彩那行藏掉。否则 P3 的像素会被当成 sRGB 显示，偏色；
 *  ③ EXIF 由 HeifWriter.addExifData 塞进去，内容是复用 JPEG 那条链路生成的 APP1
 *     段（见 [Exporter.exifApp1]）—— 同一套白名单、同一套"成片覆盖源片"的规则。
 */
object HeifExport {
    /** HeifWriter.INPUT_MODE_SURFACE */
    private const val INPUT_MODE_SURFACE = 1

    private val heifWriterClass: Class<*>? by lazy {
        if (Build.VERSION.SDK_INT < 28) null
        else runCatching { Class.forName("android.media.HeifWriter") }.getOrNull()
    }

    /** API 29+ 才有 HeifWriter.Builder（质量、maxImages、网格等都在它上面）。 */
    private val builderClass: Class<*>? by lazy {
        runCatching { Class.forName("android.media.HeifWriter\$Builder") }.getOrNull()
    }

    /**
     * 有没有 HEVC 编码器（有解码器 ≠ 能编码）。
     *
     * 两道判断：先查编解码器清单，再真去要一个编码器实例 —— 有些 ROM 的清单里
     * 漏报 HEVC 编码（或只把别名注册在 ALL_CODECS 里），只看清单会误伤成"本机不支持"。
     */
    private val hasHevcEncoder: Boolean by lazy {
        val listed = runCatching {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { info ->
                info.isEncoder && info.supportedTypes.any { it.equals("video/hevc", true) }
            }
        }.getOrDefault(false)
        if (listed) return@lazy true
        runCatching { MediaCodec.createEncoderByType("video/hevc").release() }.isSuccess
    }

    /**
     * 能不能调 HEIF 的压缩质量。
     *
     * API 28 的 HeifWriter 只有"最高质量"一档（质量参数是 API 29 的 Builder 才带进来的）。
     * 面板据此决定是给滑杆还是给一句"最高"—— 绝不能给一根拖到哪都一样的摆设滑杆。
     */
    val supportsQuality: Boolean by lazy {
        val c = heifWriterClass ?: return@lazy false
        val i = Int::class.javaPrimitiveType!!
        runCatching { c.getMethod("setQuality", i) }.isSuccess ||
            (builderClass?.let { runCatching { it.getMethod("setQuality", i) }.isSuccess } == true)
    }

    /**
     * 本机能不能导出 HEIF。**面板据此决定要不要显示这一项** —— 不显示总比点了
     * 之后弹一句"不支持"好；用户也就不用猜为什么导出来是空的。
     */
    val available: Boolean get() = heifWriterClass != null && hasHevcEncoder

    /**
     * 把一张已经冲洗好的成片编码成 HEIF 字节。
     *
     * 失败返回 null（并写诊断日志），调用方据此报错，不静默回落成 JPEG —— 用户
     * 选了 HEIF 却拿到 jpg，文件在相册里看着一样，最容易变成"这功能是假的"。
     */
    fun encode(
        ctx: Context, src: Bitmap, quality: Int,
        metadata: String, sourceExif: Map<String, String>,
    ): ByteArray? {
        if (heifWriterClass == null || !hasHevcEncoder) return null
        // HEVC 用 4:2:0 子采样，宽高必须是偶数；差的那一列/行由绘制时的目标矩形裁掉，
        // 不复制整张 Bitmap（12MP 复制一次就是 48MB，低端机会直接 OOM）。
        val w = src.width and 1.inv()
        val h = src.height and 1.inv()
        if (w < 2 || h < 2) return null
        val exif = Exporter.exifApp1(ctx, src, metadata, sourceExif, w, h)
        val tmp = File(ctx.cacheDir, "deyva_heif_${System.nanoTime()}.heic")
        return try {
            FileOutputStream(tmp).use { fos ->
                val writer = newWriter(fos.fd, w, h, quality) ?: return null
                var surface: Surface? = null
                try {
                    // API 28 没有 setQuality（Builder 才有），这时 isSuccess=false，
                    // 输出就是系统默认的最高质量 —— 面板那边也知道，不会显示滑杆。
                    runCatching {
                        writer.javaClass.getMethod("setQuality", Int::class.javaPrimitiveType)
                            .invoke(writer, quality.coerceIn(0, 100))
                    }
                    // EXIF 交给写入器的时机各家不一样：有的要求 start() 之前（那时还没有
                    // 图），有的要求 start() 之后。这里先试"之前"，失败就等 start 完再补一次
                    // —— 写在前后都不影响成片，只是元数据有没有。
                    var exifDone = exif == null || addExif(writer, exif)
                    surface = writer.javaClass.getMethod("getInputSurface").invoke(writer) as? Surface
                    val s = surface ?: error("HeifWriter 没有给出输入 Surface")
                    writer.javaClass.getMethod("start").invoke(writer)
                    if (!exifDone && exif != null) exifDone = addExif(writer, exif)
                    val canvas = s.lockCanvas(null) ?: error("lockCanvas 返回 null")
                    // 先铺一层不透明底：Surface 首帧可能是脏的，PNG 带 alpha 的成片
                    // 直接画上去会透出旧内容。
                    canvas.drawColor(Color.BLACK)
                    canvas.drawBitmap(src, null, Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG))
                    s.unlockCanvasAndPost(canvas)
                    stopWriter(writer)
                    runCatching { writer.javaClass.getMethod("close").invoke(writer) }
                    Diagnostics.log("heif", "编码完成 ${w}x$h q=$quality exif=${exif?.size ?: 0}B")
                } finally {
                    surface?.release()
                    closeQuietly(writer)
                }
            }
            val bytes = tmp.readBytes()
            // ftyp 在 4..8 字节；少于 512B 必然不是一个能看的图。
            val ok = bytes.size > 512 && bytes[4] == 'f'.code.toByte() &&
                bytes[5] == 't'.code.toByte() && bytes[6] == 'y'.code.toByte() && bytes[7] == 'p'.code.toByte()
            if (ok) bytes else {
                Diagnostics.log("heif", "输出不是 HEIF（${bytes.size}B）")
                null
            }
        } catch (e: Throwable) {
            val cause = (e as? java.lang.reflect.InvocationTargetException)?.targetException ?: e
            Diagnostics.log("heif", "编码失败 ${cause.javaClass.simpleName}: ${cause.message}")
            null
        } finally {
            runCatching { tmp.delete() }
        }
    }

    /**
     * 造一个 HeifWriter。
     *
     * 优先用 API 29+ 的 [HeifWriter.Builder]（质量、maxImages 都在它上面），没有就退回
     * API 28 的四参构造 —— 那条路没有质量参数，输出固定是系统最高质量。
     */
    private fun newWriter(fd: FileDescriptor, w: Int, h: Int, quality: Int): Any? {
        val i = Int::class.javaPrimitiveType!!
        builderClass?.let { bc ->
            runCatching {
                val b = bc.getConstructor(FileDescriptor::class.java, i, i, i)
                    .newInstance(fd, w, h, INPUT_MODE_SURFACE)
                // 单张图，不拼网格（一张 12MP 走 tile 会多出几层盒子，没必要）
                runCatching { bc.getMethod("setMaxImages", i).invoke(b, 1) }
                runCatching { bc.getMethod("setQuality", i).invoke(b, quality.coerceIn(0, 100)) }
                bc.getMethod("build").invoke(b)
            }.onSuccess { return it }
        }
        heifWriterClass?.let { c ->
            runCatching {
                c.getConstructor(FileDescriptor::class.java, i, i, i)
                    .newInstance(fd, w, h, INPUT_MODE_SURFACE)
            }.onSuccess { return it }
        }
        Diagnostics.log("heif", "找不到可用的 HeifWriter 构造器")
        return null
    }

    /** API 28 是 addExifData(byte[])；更高版本是 (index, data, offset, length)。成功返回 true。 */
    private fun addExif(writer: Any, block: ByteArray): Boolean {
        val c = writer.javaClass
        val i = Int::class.javaPrimitiveType!!
        val r = runCatching {
            c.getMethod("addExifData", ByteArray::class.java).invoke(writer, block)
        }.recoverCatching {
            c.getMethod("addExifData", i, ByteArray::class.java, i, i)
                .invoke(writer, 0, block, 0, block.size)
        }
        // EXIF 是旁路信息：写不进去也要把图导出来，只是少了配方/拍摄信息。
        r.onFailure { e ->
            Diagnostics.log("heif", "EXIF 未写入 ${(e as? java.lang.reflect.InvocationTargetException)?.targetException?.javaClass?.simpleName ?: e.javaClass.simpleName}")
        }
        return r.isSuccess
    }

    private fun stopWriter(writer: Any) {
        val c = writer.javaClass
        runCatching { c.getMethod("stop").invoke(writer) }
            .recoverCatching {
                c.getMethod("stop", Long::class.javaPrimitiveType).invoke(writer, 10_000L)
            }
            .onFailure { Diagnostics.log("heif", "stop() 失败 ${it.message}") }
    }

    private fun closeQuietly(writer: Any) {
        runCatching { writer.javaClass.getMethod("close").invoke(writer) }
    }
}
