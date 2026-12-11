package com.spektra.android

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import app.spektralab.engine.FotuFilm
import java.io.File

/**
 * FotoFilm 引擎适配层（r171.9.32）。
 *
 * 换成上游 SpektraLab 的完整宿主（`libfotufilmhost.so` + `libfotufilmcodecs.so` +
 * `libfotufilm_jni.so`）。和之前 pocket-ccd 的 `.fswp` 那套相比两点本质区别：
 *
 *  1. **不再"只到负片"**。宿主里有完整的 `screen_ref` 印相/扫描链，彩色卷出来
 *     就是印好的照片 —— 不需要宿主再补一条自动印相曲线（那一版彩色发灰的根因）。
 *  2. **接口是"文件进、JPEG 出"**（[FotuFilm.process]），47 支胶片全部可用：
 *     不用为每支卷准备 1.8 MB 的 .fswp，也就没有"只装了 8 支"这回事。
 *
 * 调用要落盘，所以输入位图先写 cache、输出再读回来；一次 4000×3000 实测 1.5–3 s。
 */
object FotufilmEngine {

    private const val TAG = "FotufilmEngine"

    @Volatile var lastError: String? = null
        private set

    fun isDirectRead(id: String): Boolean = FotuFilm.DIRECT_READ.contains(id)

    /** 该卷可用的介质（按引擎自己的可用性表：彩色纸九种、正片两种 Ilfochrome、一次成像只有屏幕）。 */
    fun mediaFor(id: String): List<String> {
        val s = FotufilmCatalog.film(id) ?: return listOf("crystal-archive")
        return FotuFilm.mediaFor(s)
    }

    fun mediumLabel(medium: String): String = FotuFilm.mediumLabel(medium)

    fun defaultMedium(id: String): String = FotuFilm.defaultMedium(id)

    /** 库是否可用：三个 .so 能载入即可，资源由 [resources] 负责。 */
    val available: Boolean
        get() = runCatching {
            Class.forName("app.spektralab.engine.FotuFilm")
            FotuFilm.available()
        }.getOrDefault(false)

    fun unavailableReason(ctx: Context): String? =
        if (available) null else "FotoFilm 引擎库未能载入（libfotufilmhost / libfotufilmcodecs / libfotufilm_jni）"

    /**
     * 资源根目录。`assets/fotufilm` 有 45 MB，宿主按路径打开（zip 不是文件系统），
     * 所以首次解一次，之后靠 `.unpacked-<versionCode>` 跳过。
     */
    fun resources(ctx: Context): File {
        val root = File(ctx.filesDir, "fotufilm")
        val version = runCatching {
            ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionCode.toString()
        }.getOrDefault("1")
        return FotuFilm.unpack(ctx, root, version)
    }

    /**
     * 冲洗一张。null = 失败，原因在 [lastError]。
     *
     * @param maxEdge 输出长边，0 = 跟源图一致。
     */
    fun render(ctx: Context, src: Bitmap, cfg: FotufilmCfg, maxEdge: Int = 0): Bitmap? {
        val root = runCatching { resources(ctx) }.getOrElse {
            lastError = "资源解包失败：${it.message}"
            return null
        }
        val stock = cfg.filmId
        val medium = cfg.mediumId
        val cfgPrefix = File(File(File(root, "cfg"), stock), medium)
        if (!cfgPrefix.isDirectory) {
            lastError = "缺少骨架 cfg/$stock/$medium"
            return null
        }
        val cache = File(ctx.cacheDir, "fotu").apply { mkdirs() }
        val input = File(cache, "in.jpg")
        val output = File(cache, "out.jpg")
        val wrote = runCatching {
            input.outputStream().use { os -> src.compress(Bitmap.CompressFormat.JPEG, 96, os) }
        }.isSuccess
        if (!wrote) { lastError = "输入写入失败"; return null }

        val t0 = System.currentTimeMillis()
        val code = runCatching {
            FotuFilm.process(
                root.absolutePath, cfgPrefix.absolutePath, input.absolutePath, output.absolutePath,
                stock, medium, maxEdge, medium == FotuFilm.SCREEN,
                cfg.exposureEv, 0f, 0f, 0f, 0f,
                1f,                        // quality
                cfg.warmth, cfg.tint, 0f, 0f, 0f,
                cfg.expiredYears, cfg.bleach,
                "", "", cfg.pushStops, "",  // tableCache / meterPrefix / pushStops / slots
            )
        }.getOrElse { t ->
            lastError = "调用异常：${t.message}"
            Log.w(TAG, "process 抛出", t)
            return null
        }
        if (code != 0) {
            val why = "冲洗失败（返回 $code）" + (FotuFilm.lastLog()?.let { "：$it" } ?: "")
            lastError = why
            Log.w(TAG, why)
            return null
        }
        val bmp = runCatching { BitmapFactory.decodeFile(output.absolutePath) }.getOrNull()
        if (bmp == null) { lastError = "输出读取失败"; return null }
        Log.i(TAG, "冲洗 ${bmp.width}x${bmp.height} 用 ${System.currentTimeMillis() - t0} ms $stock/$medium")
        return bmp
    }
}
