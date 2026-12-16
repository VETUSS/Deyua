package com.spektra.android

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import app.spektralab.engine.FotuFilm
import java.io.File
import kotlin.math.abs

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

    /** 介质按"印相到哪一步"分组：相纸 / 电影印片 / Ilfochrome 直印 / 不印相。 */
    fun mediumGroups(available: List<String>): List<Triple<String, String, List<String>>> {
        val defs = listOf(
            Triple("相纸印相", "彩色相纸 · RA-4 投影印相",
                listOf("crystal-archive", "ektacolor-edge", "endura-premier", "agfa-cp30")),
            Triple("电影印片", "电影拷贝正片",
                listOf("vision-2383", "vision-2393", "eterna-cp", "eterna-cp-3521xd", "exr-5386")),
            Triple("银盐直印", "Ilfochrome 正片直印",
                listOf("ilfochrome-cps-1k", "ilfochrome-clm-1k")),
            Triple("不印相", "数字参考 / 负片 / 调色",
                listOf("screen", "negative", "cineon-log")),
        )
        return defs.mapNotNull { (n, note, ids) ->
            val l = ids.filter { it in available }
            if (l.isEmpty()) null else Triple(n, note, l)
        }
    }

    /** 每种介质的半句话说明，给列表第二行用。 */
    fun mediumNote(m: String): String = when (m) {
        "crystal-archive" -> "彩色相纸 · 经典印相"
        "ektacolor-edge" -> "彩色相纸 · 高反差"
        "endura-premier" -> "彩色相纸 · 人像与商业"
        "agfa-cp30" -> "彩色相纸 · 德系色调"
        "vision-2383" -> "电影拷贝片 · 印片"
        "vision-2393" -> "电影拷贝片 · 印片"
        "eterna-cp" -> "电影拷贝片 · 低反差"
        "eterna-cp-3521xd" -> "电影拷贝片 · 低反差"
        "exr-5386" -> "早期电影印片"
        "ilfochrome-cps-1k" -> "银盐直印 · 高饱和"
        "ilfochrome-clm-1k" -> "银盐直印 · 金属色"
        "screen" -> "不印纸 · 直接显示"
        "negative" -> "停在底片 · 负片"
        "cineon-log" -> "调色用 · Log 编码"
        else -> ""
    }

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
    private fun buildSlots(cfg: FotufilmCfg, root: File, stock: String): String {
        val p = ArrayList<String>()
        fun f4(x: Float) = String.format(java.util.Locale.US, "%.4f", x)
        fun add(k: String, v: String) { p.add("$k$v") }
        if (abs(cfg.grain - 1f) > 1e-4f) for (i in 0..2) add("mul:${30 + i}=", f4(cfg.grain))
        val records = File(root, "records-$stock.txt")
        if (cfg.filmGrain && records.isFile) {
            add("grain:", records.absolutePath)
            if (abs(cfg.grainSize - 1f) > 1e-4f) add("grainsize:", f4(cfg.grainSize))
            if (abs(cfg.grainColour - 1f) > 1e-4f) add("graincolour:", f4(cfg.grainColour))
            if (abs(cfg.grainSoft - 1f) > 1e-4f) add("grainsoft:", f4(cfg.grainSoft))
            if (abs(cfg.grainR - 1f) > 1e-4f || abs(cfg.grainG - 1f) > 1e-4f || abs(cfg.grainB - 1f) > 1e-4f)
                add("grainlayers:", f4(cfg.grainR) + "," + f4(cfg.grainG) + "," + f4(cfg.grainB))
        } else if (abs(cfg.grainSize - 1f) > 1e-4f) {
            add("grainscale:", f4(cfg.grainSize))
        }
        if (cfg.preflash > 1e-5f) add("18032=", String.format(java.util.Locale.US, "%.5f", cfg.preflash))
        if (cfg.condenser) add("enl:", "condenser")
        if (cfg.printLight.isNotEmpty()) add("plt:", cfg.printLight)
        if (cfg.printer) {
            add("prn:", "1")
            if (abs(cfg.printerLamp - 3200f) > 0.5f)
                add("prl:", String.format(java.util.Locale.US, "%.1f", cfg.printerLamp))
            if (abs(cfg.printerM - 0.4f) > 1e-4f) add("prm:", f4(cfg.printerM))
            if (abs(cfg.printerY - 0.5f) > 1e-4f) add("pry:", f4(cfg.printerY))
            if (abs(cfg.printerEv) > 1e-4f) add("pre:", f4(cfg.printerEv))
            if (abs(cfg.printerR - 25f) > 1e-4f) add("prr:", String.format(java.util.Locale.US, "%.3f", cfg.printerR))
            if (abs(cfg.printerG - 25f) > 1e-4f) add("prg:", String.format(java.util.Locale.US, "%.3f", cfg.printerG))
            if (abs(cfg.printerB - 25f) > 1e-4f) add("prb:", String.format(java.util.Locale.US, "%.3f", cfg.printerB))
        }
        if (cfg.mottle > 1e-4f) add("gm:", String.format(java.util.Locale.US, "%.3f", cfg.mottle))
        if (cfg.fringe > 1e-4f) {
            add("fr:", f4(cfg.fringe))
            add("frr:", String.format(java.util.Locale.US, "%.1f", cfg.fringeRadius))
        }
        if (abs(cfg.couplerReach - 1f) > 1e-4f) add("cr:", f4(cfg.couplerReach))
        if (abs(cfg.couplerRG - 1f) > 1e-4f) add("crg:", f4(cfg.couplerRG))
        if (abs(cfg.couplerGB - 1f) > 1e-4f) add("cgb:", f4(cfg.couplerGB))
        if (abs(cfg.couplerSelf - 1f) > 1e-4f) add("cs:", f4(cfg.couplerSelf))
        if (cfg.blackPoint > 1e-4f) add("bp:", f4(cfg.blackPoint))
        if (cfg.whitePoint < 0.9999f) add("wp:", f4(cfg.whitePoint))
        if (cfg.printerPreflash > 1e-5f) add("ppf:", String.format(java.util.Locale.US, "%.5f", cfg.printerPreflash))
        if (abs(cfg.couplers - 1f) > 1e-4f) {
            val cs = if (cfg.couplers <= 1f) cfg.couplers else 2f - 1f / cfg.couplers
            add("mul:58=", f4(cs)); add("mul:59=", f4(cs)); add("mulrange:66-449=", f4(cs))
        }
        if (cfg.halationColour > 1e-4f) add("hc:", f4(cfg.halationColour))
        if (abs(cfg.halation - 1f) > 1e-4f) for (i in 0..2) add("physmul:halationSigmaMM_$i=", f4(cfg.halation))
        if (cfg.shadowDetail > 1e-4f) add("sd:", f4(cfg.shadowDetail))
        if (cfg.highlightDetail > 1e-4f) add("hd:", f4(cfg.highlightDetail))
        if (cfg.printCorrection > 1e-4f) add("pc:", f4(cfg.printCorrection))
        return p.joinToString(";")
    }

    private val lock = Any()

    fun render(ctx: Context, src: Bitmap, cfg: FotufilmCfg, maxEdge: Int = 0): Bitmap? = synchronized(lock) {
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
        // 每次调用用独立文件名：预览与导出可能同时在跑，固定 in.jpg/out.jpg 会互相覆盖。
        // 宿主把表的中间结果缓存在这里（它自己的 App 传的是 cacheDir/fotu-tables）。
        // 传空串会让它每次都从零构建 —— 这也是返回 2 时第一个要查的参数。
        val tableCache = File(ctx.cacheDir, "fotu-tables").apply { mkdirs() }.absolutePath
        val cache = File(ctx.cacheDir, "fotu").apply { mkdirs() }
        val tag = System.nanoTime().toString()
        val input = File(cache, "in-$tag.jpg")
        val output = File(cache, "out-$tag.jpg")
        val wrote = runCatching {
            input.outputStream().use { os -> src.compress(Bitmap.CompressFormat.JPEG, 96, os) }
        }.isSuccess
        if (!wrote) { lastError = "输入写入失败"; return null }

        val slots = buildSlots(cfg, root, stock)
        val t0 = System.currentTimeMillis()
        val code = runCatching {
            FotuFilm.process(
                // 是"前缀"不是目录：原生侧直接拼 config.f32，结尾少了 / 就成了
                // crystal-archiveconfig.f32（实测报 missing .../crystal-archiveconfig.f32）。
                root.absolutePath, cfgPrefix.absolutePath + File.separator,
                input.absolutePath, output.absolutePath,
                // paper 要的是"表文件名"（paper_*.bin），不是介质 id；
                // 传 id 时宿主会去找 <resources>/crystal-archive（实测就是这么报的）。
                stock, FotuFilm.mediumBin(medium), maxEdge, medium == FotuFilm.SCREEN,
                // saturation 的 1f 是中性（不是 0）—— 上游默认 fotuSaturation = 1f，
                // 传 0 会把彩色卷整幅洗成黑白。
                cfg.exposureEv, cfg.highlights, cfg.shadows, cfg.saturation, cfg.vibrance,
                0.95f,                     // quality
                cfg.warmth, cfg.tint, cfg.flare, cfg.gradeLift, cfg.gradeGain,
                cfg.expiredYears, cfg.bleach,
                tableCache, null, cfg.pushStops, slots,
            )
        }.getOrElse { t ->
            lastError = "调用异常：${t.message}"
            Log.w(TAG, "process 抛出", t)
            return null
        }
        if (code != 0) {
            val missing = listOf("stocks.bin", "rec2020-reflectance-prior.coeff",
                FotuFilm.mediumBin(medium)).filterNot { File(root, it).isFile }
            val why = "冲洗失败（返回 $code）" + (if (missing.isNotEmpty()) " 缺文件=$missing" else "") +
                (FotuFilm.lastLog()?.let { "：$it" } ?: "")
            lastError = why
            Log.w(TAG, why)
            return null
        }
        val bmp = runCatching { BitmapFactory.decodeFile(output.absolutePath) }.getOrNull()
        runCatching { input.delete(); output.delete() }
        if (bmp == null) { lastError = "输出读取失败"; return null }
        Log.i(TAG, "冲洗 ${bmp.width}x${bmp.height} 用 ${System.currentTimeMillis() - t0} ms $stock/$medium")
        return bmp
    }
}
