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

    /**
     * 这支胶卷档案里列出的推拉显影档位（ascending）。空 = 没有可推的档。
     * 上游的「推拉显影」是选择器而不是滑杆 —— 任意小数会被宿主拒绝（导出失败）。
     */
    /**
     * 推拉档位：每支胶卷的合法档位写死在资源里，一套版本里不会变。
     * r171.9.53：加静态缓存——之前它被放在冲洗页的条件组合里，切走再切回会
     * 重新调用 resources()（触发 FotuFilm.unpack 全量解包），这就是"只有切冲洗卡一下"的真因。
     * 缓存按 stock 索引，进程内恒有效；应用升级时进程重启自然失效。
     */
    private val pushStopsCache = java.util.concurrent.ConcurrentHashMap<String, List<Float>>()

    fun pushStops(ctx: Context, stock: String): List<Float> =
        pushStopsCache.getOrPut(stock) {
            runCatching {
                FotuFilm.pushStops(resources(ctx).absolutePath, stock)?.toList() ?: emptyList()
            }.getOrDefault(emptyList())
        }

    /**
     * 上游 rebateDraw / pfDraw 的互斥判定：两套片边不能叠在一张图上。
     * 印刷边框显式选中时它接管，否则「片边（引擎一材料）」开关走 rebate。
     */
    private fun usesRebate(cfg: FotufilmCfg): Boolean {
        val pfFilmGates = setOf("super35", "16mm", "super8", "4x5", "instax-mini", "instax-square", "instax-wide")
        val pfMaterial = cfg.printFrame.isNotEmpty() && cfg.printFrame != "none"
        val pfFilmKind = cfg.printFrame in setOf("film", "film-positive", "emulsion")
        val pfDraw = pfMaterial && (!pfFilmKind || cfg.printFrameGate in pfFilmGates) && !cfg.rebateOn
        return cfg.rebateOn && !pfDraw
    }

    /** 上游 osBaseCrop：送进宿主的画面必须先裁成 gate 的比例，否则 rebate 被拒（返回 2）。 */
    private fun cropToGate(src: Bitmap, format: String): Bitmap {
        val w = src.width.toDouble(); val h = src.height.toDouble()
        if (w <= 0 || h <= 0) return src
        val gate = osGateRatio(format)
        val cur = maxOf(w, h) / minOf(w, h)
        if (abs(cur / gate - 1.0) <= 0.05) return src
        val (cw, ch) = if (cur > gate) {
            val tl = minOf(w, h) * gate
            if (w >= h) tl / w to 1.0 else 1.0 to tl / h
        } else {
            val ts = maxOf(w, h) / gate
            if (w >= h) 1.0 to ts / h else ts / w to 1.0
        }
        val pw = maxOf(1, (w * cw).toInt()); val ph = maxOf(1, (h * ch).toInt())
        if (pw == src.width && ph == src.height) return src
        val left = ((src.width - pw) / 2).coerceAtLeast(0)
        val top = ((src.height - ph) / 2).coerceAtLeast(0)
        return Bitmap.createBitmap(src, left, top, minOf(pw, src.width - left), minOf(ph, src.height - top))
    }

    /**
     * 上游 imprintDate()：用户没写日期时用照片 EXIF 的拍摄日，读不到就用今天。
     * 引擎侧拿不到源 Uri（宿主只接文件），所以这里退回当天，格式与上游一致：
     * 'YY M D（两位世纪年 + 无前导零的月日）。
     */
    internal fun autoDateText(): String {
        val c = java.util.Calendar.getInstance()
        return "'" + (c.get(java.util.Calendar.YEAR) % 100) + " " +
            (c.get(java.util.Calendar.MONTH) + 1) + " " + c.get(java.util.Calendar.DAY_OF_MONTH)
    }

    /** 上游 dateInkRGB()：日期背三通道滤色片；蓝色不存在（黄滤层挡住蓝感光层）。 */
    private fun dateInkRgb(ink: String): FloatArray = when (ink) {
        "white" -> floatArrayOf(1f, 1f, 1f)
        "red" -> floatArrayOf(1f, 0.10f, 0f)
        "green" -> floatArrayOf(0.02f, 1f, 0.03f)
        else -> floatArrayOf(1f, 1f, 0f)   // amber：钨丝灯 + 橙滤镜，上游默认
    }

    /** 上游 EDGE_MM / EDGE_RATIOS：片门的短边（mm），跟 rebate 的 rgate 一起发。 */
    private fun rebateShortMm(gate: String): Float {
        val widths = floatArrayOf(36f, 24f, 65f, 56f, 56f, 69.5f, 76f, 84f, 112f, 168f)
        val ratios = doubleArrayOf(36.25 / 24.3, 24.0 / 18.0, 65.0 / 24.0, 56.0 / 41.5,
            1.0, 69.5 / 56.0, 76.0 / 56.0, 84.0 / 56.0, 112.0 / 56.0, 168.0 / 56.0)
        val ids = arrayOf("135", "135_half", "135_xpan", "120_645", "120_6x6",
            "120_6x7", "120_6x8", "120_6x9", "120_6x12", "120_6x17")
        val i = ids.indexOf(gate)
        return if (i < 0) 0f else (widths[i] / ratios[i]).toFloat()
    }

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
        if (!cfg.localTone) p.add("lct:0")
        if (cfg.gradeEncoded) add("gsc:", "1")
        if (cfg.digitalRef.isNotEmpty() && cfg.digitalRef != "auto-levels") add("dsr:", cfg.digitalRef)
        // 上游 fotuSlots 里两套片边是互斥的（sl_main.java 的 rebateDraw / pfDraw）：
        //  · rebate: 引擎一那条 overscan.cpp 编译进宿主，135/120 十个片门走它；
        //  · pf:      FotoFilm 的印刷画框，七个电影/一次成像片门的胶片边与纸边走它。
        // 两套一起发会在一张图上叠两层片边，所以这里按同一条规则二选一。
        val rebateDraw = usesRebate(cfg)
        val pfDraw = cfg.printFrame.isNotEmpty() && cfg.printFrame != "none" && !rebateDraw
        if (rebateDraw) {
            val gate = cfg.rebateFormat.ifEmpty { "135" }
            add("rebate:", "1")
            add("rgate:", gate)
            add("rfog:", String.format(java.util.Locale.US, "%.2f", cfg.rebateFog))
            add("rleaks:", String.format(java.util.Locale.US, "%.2f", cfg.rebateLeaks))
            if (cfg.rebateFrameNo > 0.5f) add("rnum:", cfg.rebateFrameNo.toInt().toString())
            if (cfg.rebateFNum > 0.5f) add("rfn:", String.format(java.util.Locale.US, "%.1f", cfg.rebateFNum))
            if (cfg.rebateCarrier != "none") add("rcar:", cfg.rebateCarrier)
            if (cfg.rebateHoles == "black") add("rholes:", "black")
            add("rcam:", cfg.rebateCamSeed.toInt().toString())
            add("rfr:", cfg.rebateFrameSeed.toInt().toString())
            if (cfg.edgeText) add("etext:", "1")
        } else if (pfDraw) {
            // print_frame：上游 fotuSlots 的同一组键。
            add("pf:", cfg.printFrame)
            val filmKind = cfg.printFrame == "film" || cfg.printFrame == "film-positive"
            if (filmKind) {
                add("pfg:", cfg.printFrameGate)
                //  upstream 连 1 也发：宿主把 pfframes 留在文件级全局，漏发会让
                // 从 2 格改回 1 格变成空操作。
                add("pffr:", cfg.pfFrames.toInt().toString())
                add("pfcam:", cfg.pfCamera)
                if (cfg.edgeText) add("etext:", "1")
            }
            if (cfg.printFrame.startsWith("paper-"))
                add("pfm:", String.format(java.util.Locale.US, "%.2f", cfg.pfMargin))
            if (abs(cfg.pfFx) > 1e-4f) add("pffx:", String.format(java.util.Locale.US, "%.3f", cfg.pfFx))
            if (abs(cfg.pfFy) > 1e-4f) add("pffy:", String.format(java.util.Locale.US, "%.3f", cfg.pfFy))
        }
        // 日期水印：上游 fotuSlots 的 appendDateSlots 在两套边框**之后**，不属于 rebate。
        // 有片边时宿主把日期印在片上；没有片边时走宿主的 date-only 路径，落在裸画面角上。
        // r171.9.39 之前它写在 rebateDraw 里，所以关掉片边后整个开关无效。
        if (cfg.dateOn) {
            val dt = cfg.dateText.ifBlank { autoDateText() }.replace(';', ' ').replace('|', ' ')
            if (dt.isNotBlank()) {
                add("rdate:", dt)
                add("rplace:", cfg.datePlacement)
                add("rcorner:", cfg.dateCorner)
                add("rstyle:", cfg.dateStyle)
                add("rsize:", String.format(java.util.Locale.US, "%.2f", cfg.dateSize))
                add("rinsx:", String.format(java.util.Locale.US, "%.2f", cfg.dateInsetX))
                add("rinsy:", String.format(java.util.Locale.US, "%.2f", cfg.dateInsetY))
                // 上游新版还有 `rev:` / `rdateink:` 两槽；本工程 libfotufilmhost.so
                // 是上一版（strings 里没有这两个键），发过去会被直接拒绝
                // （--slot wants N=value，返回 2）。字段保留给配方兼容，暂不发。
            }
        }
        // mm: 在上游跟着片门走；没手选时按 rebate 片门的短边算出来。
        val mm = if (cfg.gaugeMm > 0f) cfg.gaugeMm else if (rebateDraw) rebateShortMm(cfg.rebateFormat) else 0f
        if (mm > 0f) add("mm:", String.format(java.util.Locale.US, "%.2f", mm))
        val v = DoubleArray(66)
        v[0] = cfg.vTemp.toDouble(); v[1] = cfg.vTint.toDouble(); v[2] = cfg.vExp.toDouble()
        v[3] = cfg.vCon.toDouble(); v[4] = cfg.vBri.toDouble(); v[5] = cfg.vSat.toDouble()
        v[6] = cfg.vHi.toDouble(); v[7] = cfg.vSh.toDouble(); v[8] = cfg.vBlk.toDouble()
        v[9] = cfg.vWht.toDouble(); v[10] = cfg.vVig.toDouble(); v[11] = 50.0
        v[49] = cfg.vSharp.toDouble(); v[50] = 1.0; v[51] = 0.0; v[52] = cfg.vTex.toDouble()
        var anyView = false
        for (i in v.indices) if (i != 11 && i != 50 && kotlin.math.abs(v[i]) > 1e-6) { anyView = true; break }
        if (anyView) {
            add("view:", v.joinToString(",") { String.format(java.util.Locale.US, "%.4f", it) })
        }
        return p.joinToString(";")
    }

    /**
     * 胶片强度（0..1）：按比例把洗出来的画面往原片混。
     *
     * 上游是在 CompareView 里做 src-over 合成（不经过引擎），这里直接混像素 ——
     * 预览与导出都会经过 render()，所以两边一致。1 = 纯胶片结果。
     */
    private fun blendWithSource(dev: Bitmap, src: Bitmap, k: Float): Bitmap {
        val w = dev.width; val h = dev.height
        val s = if (src.width == w && src.height == h) src else Bitmap.createScaledBitmap(src, w, h, true)
        val res = dev.copy(Bitmap.Config.ARGB_8888, true) ?: dev
        val dp = IntArray(w); val sp = IntArray(w)
        val inv = 1f - k
        for (y in 0 until h) {
            res.getPixels(dp, 0, w, 0, y, w, 1)
            s.getPixels(sp, 0, w, 0, y, w, 1)
            for (x in 0 until w) {
                val a = dp[x]; val b = sp[x]
                val r = (((a ushr 16) and 0xFF) * k + ((b ushr 16) and 0xFF) * inv).toInt()
                val g = (((a ushr 8) and 0xFF) * k + ((b ushr 8) and 0xFF) * inv).toInt()
                val bl = ((a and 0xFF) * k + (b and 0xFF) * inv).toInt()
                dp[x] = (0xFF shl 24) or (r shl 16) or (g shl 8) or bl
            }
            res.setPixels(dp, 0, w, 0, y, w, 1)
        }
        if (s !== src) s.recycle()
        if (res !== dev) dev.recycle()
        return res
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
        // rebate 要求画面与片门同形（宿主对 >4.5% 的偏差直接返回 2）。
        // 引擎一是在构图层做 osBaseCrop；这里对送进宿主的那一份做同样的裁切。
        val hostSrc = if (usesRebate(cfg)) cropToGate(src, cfg.rebateFormat) else src
        val wrote = runCatching {
            input.outputStream().use { os -> hostSrc.compress(Bitmap.CompressFormat.JPEG, 96, os) }
        }.isSuccess
        if (!wrote) { lastError = "输入写入失败"; return null }

        val slots = buildSlots(cfg, root, stock)
        if (slots.isNotEmpty()) Log.i(TAG, "slots=$slots")
        val t0 = System.currentTimeMillis()
        // 上游在每种带 rebate 的冲洗前都把宿主画布上限设到至少 84 MP：
        // 宿主默认不认 rebate 画布，不设就直接返回 2（sl_main.java 的
        // SPK_MAX_CANVAS_PIXELS 段落）。这是进程级环境变量，渲染串行所以安全。
        val envPrev = runCatching { android.system.Os.getenv("SPK_MAX_CANVAS_PIXELS") }.getOrNull()
        runCatching { android.system.Os.setenv("SPK_MAX_CANVAS_PIXELS", "84000000", true) }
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
                cfg.warmth, cfg.tint, 0f, cfg.gradeLift, cfg.gradeGain,  // flare: 宿主实测无反应，面板已移除
                cfg.expiredYears, cfg.bleach,
                tableCache, null, cfg.pushStops, slots,
            )
        }.getOrElse { t ->
            lastError = "调用异常：${t.message}"
            Log.w(TAG, "process 抛出", t)
            runCatching { android.system.Os.setenv("SPK_MAX_CANVAS_PIXELS", envPrev ?: "0", true) }
            return null
        }
        runCatching { android.system.Os.setenv("SPK_MAX_CANVAS_PIXELS", envPrev ?: "0", true) }
        if (code != 0) {
            val missing = listOf("stocks.bin", "rec2020-reflectance-prior.coeff",
                FotuFilm.mediumBin(medium)).filterNot { File(root, it).isFile }
            val why = "冲洗失败（返回 $code）" + (if (missing.isNotEmpty()) " 缺文件=$missing" else "") +
                (FotuFilm.lastLog()?.let { "：$it" } ?: "")
            lastError = why
            Log.w(TAG, why)
            return null
        }
        if (slots.isNotEmpty()) FotuFilm.lastLog()?.let { Log.i(TAG, "hostlog=${it.take(300)}") }
        val bmp = runCatching { BitmapFactory.decodeFile(output.absolutePath) }.getOrNull()
        runCatching { input.delete(); output.delete() }
        if (bmp == null) { lastError = "输出读取失败"; return null }
        val outBmp = if (cfg.filmStrength < 0.999f) blendWithSource(bmp, src, cfg.filmStrength) else bmp
        // SPTV 是上游的客户端叠层（SptvWatermark.drawInto），不是宿主 slot；
        // 预览和导出都走 render()，所以在这里画一次就两边一致。
        val dated = if (cfg.dateOn && !usesRebate(cfg)) DateImprint.draw(outBmp, cfg) else outBmp
        val finalBmp = if (cfg.sptvOn) {
            SptvWatermark.drawInto(dated, SptvWatermark.Config(
                on = true, preset = cfg.sptvPreset, style = cfg.sptvStyle, wall = cfg.sptvWall,
                alpha = cfg.sptvAlpha, scale = cfg.sptvScale, broadcast = cfg.sptvBroadcast,
                bug = cfg.sptvBug, live = cfg.sptvLive, bar = cfg.sptvBar,
                channel = cfg.sptvChannel, sub = cfg.sptvSub, liveText = cfg.sptvLiveText,
                time = cfg.sptvTime, cat = cfg.sptvCat, headline = cfg.sptvHeadline,
                ticker = cfg.sptvTicker, more = cfg.sptvMore,
                progZh = cfg.sptvProgZh, progEn = cfg.sptvProgEn,
            ))
        } else dated
        Log.i(TAG, "冲洗 ${finalBmp.width}x${finalBmp.height} 用 ${System.currentTimeMillis() - t0} ms $stock/$medium" +
            " strength=${cfg.filmStrength}" + (if (cfg.sptvOn) " sptv=on" else ""))
        return finalBmp
    }
}
