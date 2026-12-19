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
        // ---- 乳剂层扩散（r171.9.57）----
        // 宿主 coupler_matrix 的 reach 是「跨层透过率的 1/reach 次方」：1 附近一档只牵动
        // 交叉项，实测 diff 仅 1.5–2.3/255，肉眼读不出来。这里把 UI 0..3 映射为 host
        // reach = v²（2→4、3→9、0 封死层间），让每个旋钮的整段行程都有量。
        // 「整体抑制」倍率（mul:58/59 + warp 表）只由「层间抑制」的 couplers 与四个扩散
        // 旋钮的综合偏离 boost 相乘，并**封顶 1.45**：实测倍率再往上走会指数放大
        // （全 2.0 时 1.7 → diff 15、上限 2.4 → diff 105，整幅漂白）；封顶 1.45 后
        // 单旋钮满程仍有 7–9/255 的可见量，四个一起推到顶也只是「很重」。
        val reachDelta = (cfg.couplerReach - 1f) + 0.55f * ((cfg.couplerRG - 1f) + (cfg.couplerGB - 1f))
        val boost = (1f + 0.55f * reachDelta + 0.22f * (cfg.couplerSelf - 1f)).coerceIn(0.25f, 2.6f)
        fun sq(v: Float) = (v * v).coerceIn(0f, 12f)
        // 边缘对比（selfScale 直接乘在抑制矩阵对角上）比 reach 敏感得多：平方到 4 时
        // 实测整幅漂白（diff 75/255）。所以只在下压用平方（0.5→0.25，diff≈2），
        // 上压改线性并封顶 2.8（2.0→2.0，3.0→2.8）。
        fun selfMap(v: Float) = if (v <= 1f) (v * v).coerceIn(0f, 1f) else v.coerceAtMost(2.8f)
        if (abs(cfg.couplerReach - 1f) > 1e-4f) add("cr:", f4(sq(cfg.couplerReach)))
        if (abs(cfg.couplerRG - 1f) > 1e-4f) add("crg:", f4(sq(cfg.couplerRG)))
        if (abs(cfg.couplerGB - 1f) > 1e-4f) add("cgb:", f4(sq(cfg.couplerGB)))
        if (abs(cfg.couplerSelf - 1f) > 1e-4f) add("cs:", f4(selfMap(cfg.couplerSelf)))
        // 三段式调色（上游 ColorGrade）：三档冷暖/绿品/明暗 + 输出色阶在本地算成宿主
        // 九个核槽（470 起 lift/gain/invGamma）。宿主只认打包值，所以不再发旧的
        // bp:/wp:，也不再用 grade-lift / grade-gain 两个 CLI 旋钮（由本打包接管）。
        val grade = FotoFilmGrade.packed(cfg)
        if (grade != null) {
            fun f6(x: Float) = String.format(java.util.Locale.US, "%.6f", x)
            for (i in 0 until 9) add("${470 + i}=", f6(grade[i]))
        }
        if (cfg.printerPreflash > 1e-5f) add("ppf:", String.format(java.util.Locale.US, "%.5f", cfg.printerPreflash))
        val cpl = if (cfg.couplers <= 1f) cfg.couplers else 2f - 1f / cfg.couplers
        val totalScale = (cpl * boost).coerceIn(0f, 1.45f)
        if (abs(totalScale - 1f) > 1e-3f) {
            add("mul:58=", f4(totalScale)); add("mul:59=", f4(totalScale)); add("mulrange:66-449=", f4(totalScale))
        }
        if (cfg.halationColour > 1e-4f) add("hc:", f4(cfg.halationColour))
        if (abs(cfg.halation - 1f) > 1e-4f) for (i in 0..2) add("physmul:halationSigmaMM_$i=", f4(cfg.halation))
        if (cfg.shadowDetail > 1e-4f) add("sd:", f4(cfg.shadowDetail))
        if (cfg.highlightDetail > 1e-4f) add("hd:", f4(cfg.highlightDetail))
        if (cfg.printCorrection > 1e-4f) add("pc:", f4(cfg.printCorrection))
        if (!cfg.localTone) p.add("lct:0")
        if (cfg.gradeEncoded) add("gsc:", "1")
        // r171.9.60 白平衡：上游 whiteBalanceGains（色温/色调）+ 光源照度倒账 + 旧冷暖/色调细调，
        // 直接写 450–452 槽（白平衡三通道增益）。不再经 --warmth/--tint 传（两者已并入总增益）。
        val wbGains = FotoFilmBalance.totalGains(cfg)
        if (wbGains != null && (abs(wbGains[0] - 1f) > 1e-5f || abs(wbGains[1] - 1f) > 1e-5f || abs(wbGains[2] - 1f) > 1e-5f)) {
            fun f5(x: Float) = String.format(java.util.Locale.US, "%.5f", x)
            add("450=", f5(wbGains[0])); add("451=", f5(wbGains[1])); add("452=", f5(wbGains[2]))
        }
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
        }
        // r171.9.54：印刷边框不再下发旧宿主的 pf 槽位。旧实现只有薄薄一层色块，
        // 没有上游 v2 的 135 齿孔、厂印、DX 码、相纸裁切与卡纸厚度。现在统一走
        // FotoFilmPrintFrame 按上游毫米几何在客户端合成，预览和导出同源。
        // rebate（引擎一材料）仍由宿主画，和印刷边框互斥。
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

    /** 单色片：扫描负片时三通道共用绿通道，避免把色噪放大。 */
    private fun stockMonochrome(ctx: Context, stock: String): Boolean =
        runCatching {
            app.spektralab.engine.FotuFilm.readCatalog(ctx).firstOrNull { it.id == stock }?.monochrome ?: false
        }.getOrDefault(false)

    /**
     * 调用宿主出图（8 位 JPEG 或 16 位 TIFF，由 [ext] 决定）。成功返回待读取的文件，
     * 失败返回 null 并写好 [lastError]；临时输入文件已清理，输出文件由调用方删除。
     */
    private fun hostOut(
        ctx: Context, root: File, input: Bitmap, cfg: FotufilmCfg, maxEdge: Int, ext: String,
    ): File? {
        val stock = cfg.filmId
        val medium = cfg.mediumId
        // 每次调用用独立文件名：预览与导出可能同时在跑，固定 in.jpg/out.jpg 会互相覆盖。
        val tableCache = File(ctx.cacheDir, "fotu-tables").apply { mkdirs() }.absolutePath
        val cache = File(ctx.cacheDir, "fotu").apply { mkdirs() }
        val tag = System.nanoTime().toString()
        val inFile = File(cache, "in-$tag.jpg")
        val outFile = File(cache, "out-$tag.$ext")
        // rebate 要求画面与片门同形（宿主对 >4.5% 的偏差直接返回 2）。
        val hostSrc = if (usesRebate(cfg)) cropToGate(input, cfg.rebateFormat) else input
        val wrote = runCatching {
            inFile.outputStream().use { os -> hostSrc.compress(Bitmap.CompressFormat.JPEG, 96, os) }
        }.isSuccess
        if (hostSrc !== input) hostSrc.recycle()
        if (!wrote) { lastError = "输入写入失败"; return null }

        val slots = buildSlots(cfg, root, stock)
        if (slots.isNotEmpty()) Log.i(TAG, "slots=$slots")
        val t0 = System.currentTimeMillis()
        // 上游在每种带 rebate 的冲洗前都把宿主画布上限设到至少 84 MP。
        val envPrev = runCatching { android.system.Os.getenv("SPK_MAX_CANVAS_PIXELS") }.getOrNull()
        runCatching { android.system.Os.setenv("SPK_MAX_CANVAS_PIXELS", "84000000", true) }
        val code = runCatching {
            FotuFilm.process(
                // 是"前缀"不是目录：原生侧直接拼 config.f32。
                root.absolutePath, File(File(File(root, "cfg"), stock), medium).absolutePath + File.separator,
                inFile.absolutePath, outFile.absolutePath,
                stock, FotuFilm.mediumBin(medium), maxEdge, medium == FotuFilm.SCREEN,
                cfg.exposureEv, cfg.highlights, cfg.shadows, cfg.saturation, cfg.vibrance,
                0.95f,                     // quality
                0f,                         // warmth（已并入 450–452 白平衡槽）
                0f,                         // tint（同上）
                0f, 0f, 0f,
                cfg.expiredYears, cfg.bleach,
                tableCache, null, cfg.pushStops, slots,
            )
        }.getOrElse { t ->
            lastError = "调用异常：${t.message}"
            Log.w(TAG, "process 抛出", t)
            runCatching { android.system.Os.setenv("SPK_MAX_CANVAS_PIXELS", envPrev ?: "0", true) }
            runCatching { inFile.delete() }
            runCatching { outFile.delete() }
            return null
        }
        runCatching { android.system.Os.setenv("SPK_MAX_CANVAS_PIXELS", envPrev ?: "0", true) }
        runCatching { inFile.delete() }
        if (code != 0) {
            val missing = listOf("stocks.bin", "rec2020-reflectance-prior.coeff",
                FotuFilm.mediumBin(medium)).filterNot { File(root, it).isFile }
            val why = "冲洗失败（返回 $code）" + (if (missing.isNotEmpty()) " 缺文件=$missing" else "") +
                (FotuFilm.lastLog()?.let { "：$it" } ?: "")
            lastError = why
            Log.w(TAG, why)
            runCatching { outFile.delete() }
            return null
        }
        FotuFilm.lastLog()?.let { Log.i(TAG, "hostlog=${it.take(400)}") }
        Log.i(TAG, "宿主出图 $ext 用 ${System.currentTimeMillis() - t0} ms $stock/$medium bytes=${outFile.length()}" +
            (if (cfg.diffusionFamily != "none") " diff=${cfg.diffusionFamily}" else "") +
            (if (cfg.scanNegative) " scan-negative" else ""))
        return outFile
    }

    /** 已在客户端拿到基础成片（8 位）：叠印刷边框 → 日期 → SPTV。 */
    private fun decorate(ctx: Context, base: Bitmap, cfg: FotufilmCfg): Bitmap {
        val framed = if (cfg.printFrame != "none" && !cfg.rebateOn)
            runCatching { FotoFilmPrintFrame.compose(ctx, base, cfg) }.getOrElse { t ->
                Log.w(TAG, "边框合成失败，退回无边框", t)
                lastError = "边框合成失败：${t.message}"
                base
            }
        else base
        val dated = if (cfg.dateOn && !usesRebate(cfg)) DateImprint.draw(framed, cfg) else framed
        return if (cfg.sptvOn) {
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
    }

    /** 核对资源与 cfg 骨架；失败写 lastError。 */
    private fun readyRoot(ctx: Context, cfg: FotufilmCfg): File? {
        val root = runCatching { resources(ctx) }.getOrElse {
            lastError = "资源解包失败：${it.message}"
            return null
        }
        val cfgPrefix = File(File(File(root, "cfg"), cfg.filmId), cfg.mediumId)
        if (!cfgPrefix.isDirectory) {
            lastError = "缺少骨架 cfg/${cfg.filmId}/${cfg.mediumId}"
            return null
        }
        return root
    }

    /**
     * 冲洗一张（8 位成片）。null = 失败，原因在 [lastError]。
     *
     * 扫描底片模式（`cfg.scanNegative`）跳过宿主显影：先把扫进来的负片按
     * 上游 Lin–Tretter 端点法倒相成正片，再叠柔光镜 / 边框 / 日期 / SPTV。
     */
    // ---- r171.9.60 新增的源图前置阶段（几何 / 片幅 / Wratten / 柔光镜）----
    private fun releaseAll(list: List<Bitmap>, keep: Bitmap? = null) {
        for (b in list) if (b !== keep && !b.isRecycled) runCatching { b.recycle() }
    }

    /** 源图前置：几何（旋转/翻转/拉直/透视）→ 片幅格式裁切。产生的中间位图都记进 [owned]。 */
    private fun preBase(src: Bitmap, cfg: FotufilmCfg, owned: MutableList<Bitmap>): Bitmap {
        var b = src
        val g = FotoFilmGeometry.apply(b, cfg)
        if (g !== b) { owned.add(g); b = g }
        val f = FotoFilmFormats.crop(b, cfg.filmFormat)
        if (f !== b) { owned.add(f); b = f }
        return b
    }

    /** 进宿主之前：Wratten 吸收滤镜（线性光矩阵）→ 柔光镜。 */
    private fun prepInput(base: Bitmap, cfg: FotufilmCfg, owned: MutableList<Bitmap>): Bitmap {
        var input = base
        val f = FotoFilmBalance.applyFilter(input, cfg.wrattenFilter)
        if (f != null) { owned.add(f); input = f }
        if (FotoFilmDiffusion.active(cfg)) {
            val d = FotoFilmDiffusion.apply(input, cfg)
            if (d !== input) { owned.add(d); input = d }
        }
        return input
    }

    /**
     * 冲洗一张（8 位成片）。null = 失败，原因在 [lastError]。
     *
     * 扫描底片模式（`cfg.scanNegative`）跳过宿主显影：先把扫进来的负片按
     * 上游 Lin–Tretter 端点法倒相成正片，再叠柔光镜 / 边框 / 日期 / SPTV。
     * 正常模式：几何 → 片幅裁切 → Wratten 滤镜 → 柔光镜 → 宿主（含白平衡槽）→
     * 局部选区（第二遍 + 蒙版合成）→ 胶片强度 → 边框 / 日期 / SPTV。
     */
    fun render(ctx: Context, src: Bitmap, cfg: FotufilmCfg, maxEdge: Int = 0): Bitmap? = synchronized(lock) {
        val owned = ArrayList<Bitmap>(4)
        val base = preBase(src, cfg, owned)
        if (cfg.scanNegative) {
            var cur = base
            val wbg = FotoFilmBalance.applyGainsClient(cur, cfg)
            if (wbg != null) { owned.add(wbg); cur = wbg }
            var scanBmp = FotoFilmNegativeScan.convert(
                cur, cfg.scanContrast, stockMonochrome(ctx, cfg.filmId),
                cfg.scanLight, cfg.scanNeutralize, cfg.scanTrimLow, cfg.scanTrimHigh,
            )
            if (FotoFilmDiffusion.active(cfg)) {
                val d = FotoFilmDiffusion.apply(scanBmp, cfg)
                if (d !== scanBmp) { scanBmp.recycle(); scanBmp = d }
            }
            // 三段调色板（r171.9.61）：扫描负片模式不经宿主，直接在成片上按同一套查表分级
            if (!FotoFilmGrade.isNeutral(cfg)) {
                val gb = FotoFilmGrade.applyPreview(scanBmp, cfg)
                if (gb != null && gb !== scanBmp) { scanBmp.recycle(); scanBmp = gb }
            }
            if (scanBmp === cur) releaseAll(owned, keep = cur) else releaseAll(owned)
            val finalBmp = decorate(ctx, scanBmp, cfg)
            Log.i(TAG, "扫描底片倒相 ${finalBmp.width}x${finalBmp.height} ${
                cfg.filmId}" + (if (cfg.diffusionFamily != "none") " diff=${cfg.diffusionFamily}" else "") +
                (if (cfg.scanLight != "white") " light=${cfg.scanLight}" else ""))
            return finalBmp
        }
        val root = readyRoot(ctx, cfg)
        if (root == null) { releaseAll(owned); return null }
        val input = prepInput(base, cfg, owned)
        val outFile = hostOut(ctx, root, input, cfg, maxEdge, "jpg")
        val selActive = FotoFilmSelective.active(cfg)
        val outFileSel = if (outFile != null && selActive) {
            hostOut(ctx, root, input, FotoFilmSelective.adjustedCfg(cfg), maxEdge, "jpg")
        } else null
        releaseAll(owned)
        if (outFile == null) {
            if (outFileSel != null) runCatching { outFileSel.delete() }
            return null
        }
        val bmp = runCatching { BitmapFactory.decodeFile(outFile.absolutePath) }.getOrNull()
        runCatching { outFile.delete() }
        if (bmp == null) {
            if (outFileSel != null) runCatching { outFileSel.delete() }
            lastError = "输出读取失败"
            return null
        }
        var merged = bmp
        if (outFileSel != null) {
            val selBmp = runCatching { BitmapFactory.decodeFile(outFileSel.absolutePath) }.getOrNull()
            runCatching { outFileSel.delete() }
            if (selBmp != null) {
                val comp = FotoFilmSelective.composite(bmp, selBmp, cfg)
                if (comp != null && comp !== bmp) {
                    bmp.recycle()
                    merged = comp
                }
                if (selBmp !== merged) selBmp.recycle()
            }
        }
        val outBmp = if (cfg.filmStrength < 0.999f) blendWithSource(merged, src, cfg.filmStrength) else merged
        val finalBmp = decorate(ctx, outBmp, cfg)
        Log.i(TAG, "冲洗 ${finalBmp.width}x${finalBmp.height} ${cfg.filmId}/${cfg.mediumId}" +
            " strength=${cfg.filmStrength}" + (if (cfg.sptvOn) " sptv=on" else "") +
            (if (cfg.filmFormat != "orig") " fmt=${cfg.filmFormat}" else "") +
            (if (cfg.wrattenFilter.isNotEmpty() && cfg.wrattenFilter != "none") " flt=${cfg.wrattenFilter}" else "") +
            (if (selActive) " sel=on" else ""))
        return finalBmp
    }

    // ------------------------------------------------------------ true 16-bit composite

    private fun frame16FromBitmap(bmp: Bitmap): Frame16 {
        val w = bmp.width
        val h = bmp.height
        val px = ShortArray(w * h * 4)
        val row = IntArray(w)
        for (y in 0 until h) {
            bmp.getPixels(row, 0, w, 0, y, w, 1)
            val base = y * w * 4
            for (x in 0 until w) {
                val p = row[x]
                val i = base + x * 4
                px[i] = (((p ushr 16) and 0xFF) * 257).toShort()
                px[i + 1] = (((p ushr 8) and 0xFF) * 257).toShort()
                px[i + 2] = ((p and 0xFF) * 257).toShort()
                px[i + 3] = (-1).toShort()
            }
        }
        return Frame16(px, w, h)
    }

    /** 胶片强度混回源图，在 16 位 sRGB 码值上直接插值（近似线性域混合）。 */
    private fun blendFrame16InPlace(base: Frame16, src: Bitmap, k: Float) {
        val w = base.w
        val h = base.h
        val s = if (src.width == w && src.height == h) src else Bitmap.createScaledBitmap(src, w, h, true)
        val row = IntArray(w)
        val inv = 1f - k
        for (y in 0 until h) {
            s.getPixels(row, 0, w, 0, y, w, 1)
            val start = y * w * 4
            for (x in 0 until w) {
                val p = row[x]
                val i = start + x * 4
                val sr = ((p ushr 16) and 0xFF) * 257f
                val sg = ((p ushr 8) and 0xFF) * 257f
                val sb = (p and 0xFF) * 257f
                base.px[i] = ((base.px[i].toInt() and 0xFFFF) * k + sr * inv).toInt().coerceIn(0, 65535).toShort()
                base.px[i + 1] = ((base.px[i + 1].toInt() and 0xFFFF) * k + sg * inv).toInt().coerceIn(0, 65535).toShort()
                base.px[i + 2] = ((base.px[i + 2].toInt() and 0xFFFF) * k + sb * inv).toInt().coerceIn(0, 65535).toShort()
            }
        }
        if (s !== src) s.recycle()
    }

    /**
     * 真 16 位合成（r171.9.56）：返回可直接写 16 位 TIFF 的 `Frame16`（sRGB 编码）。
     *
     * 正常模式让宿主直接写 `.tif`（`write_tiff16_linear`，线性 Display P3 16 bit），
     * 读回后转 sRGB 16 位；客户端边框/日期/SPTV 仍按 8 位画，但**只覆盖真正被
     * 这些图层动过的像素**：照片本体逐像素保留宿主 16 位结果（不是把 8 位乘 257
     * 放大）。扫描底片模式与胶片强度混回按各自的数据来源如实合成。
     */
    fun render16(ctx: Context, src: Bitmap, cfg: FotufilmCfg, maxEdge: Int = 0): Frame16? = synchronized(lock) {
        if (cfg.scanNegative) {
            // 输入本身就是 8 位扫描件，倒相/叠加后的 16 位容器如实保存 8 位级精度
            val bmp = render(ctx, src, cfg, maxEdge) ?: return null
            val f = frame16FromBitmap(bmp)
            bmp.recycle()
            return f
        }
        val owned = ArrayList<Bitmap>(4)
        val base = preBase(src, cfg, owned)
        val root = readyRoot(ctx, cfg) ?: run { releaseAll(owned); return null }
        val input = prepInput(base, cfg, owned)
        val outFile = hostOut(ctx, root, input, cfg, maxEdge, "tif")
        val selActive = FotoFilmSelective.active(cfg)
        val outFileSel = if (outFile != null && selActive) {
            hostOut(ctx, root, input, FotoFilmSelective.adjustedCfg(cfg), maxEdge, "tif")
        } else null
        releaseAll(owned)
        if (outFile == null) {
            if (outFileSel != null) runCatching { outFileSel.delete() }
            return null
        }
        val base16 = FotoFilmTiff16.decodeSrgb16(outFile)
        runCatching { outFile.delete() }
        if (base16 == null) {
            if (outFileSel != null) runCatching { outFileSel.delete() }
            lastError = "16 位 TIFF 读回失败（宿主输出不是可读的 16 位 TIFF）"
            return null
        }
        if (outFileSel != null) {
            val adj16 = runCatching { FotoFilmTiff16.decodeSrgb16(outFileSel) }.getOrNull()
            runCatching { outFileSel.delete() }
            if (adj16 != null) {
                if (adj16.w == base16.w && adj16.h == base16.h) FotoFilmSelective.composite16(base16, adj16, cfg)
            }
        }
        if (cfg.filmStrength < 0.999f) blendFrame16InPlace(base16, src, cfg.filmStrength)
        var base8 = base16.toBitmap()
        if (base8 == null) { lastError = "16 位结果转预览失败"; return null }
        // 有边框/日期/SPTV 时在副本上画，base8 保持不动，逐像素比对找出被图层覆盖的位置。
        val hasOverlay = (cfg.printFrame != "none" && !cfg.rebateOn) || (cfg.dateOn && !usesRebate(cfg)) || cfg.sptvOn
        if (hasOverlay) {
            val w0 = base8.width
            val h0 = base8.height
            val work8 = base8.copy(Bitmap.Config.ARGB_8888, false) ?: base8
            val final8 = decorate(ctx, work8, cfg)
            val ow = final8.width
            val oh = final8.height
            // 照片落位（边框可把成片外扩，成片尺寸不再是 w0×h0）。
            val pl = if (cfg.printFrame != "none" && !cfg.rebateOn)
                FotoFilmPrintFrame.placeOf(ctx, w0, h0, cfg) else null
            val mapOk = pl != null && pl.outW == ow && pl.outH == oh
            val imgX = if (mapOk) pl!!.imgX else 0
            val imgTop = if (mapOk) pl!!.imgTop else 0
            val pw = if (mapOk) pl!!.imgW else 0
            val ph = if (mapOk) pl!!.imgH else 0
            val cx0 = pl?.crop?.left ?: 0
            val cy0 = pl?.crop?.top ?: 0
            val outPx = ShortArray(ow * oh * 4)
            val baseRow = IntArray(w0)
            val finalRow = IntArray(ow)
            var touched = 0L
            for (y in 0 until oh) {
                final8.getPixels(finalRow, 0, ow, 0, y, ow, 1)
                val py = y - imgTop
                val inPhotoY = mapOk && py in 0 until ph && (py + cy0) in 0 until h0
                if (inPhotoY) base8.getPixels(baseRow, 0, w0, 0, py + cy0, w0, 1)
                val start = y * ow * 4
                for (x in 0 until ow) {
                    val fp = finalRow[x]
                    val fr = (fp ushr 16) and 0xFF
                    val fg = (fp ushr 8) and 0xFF
                    val fb = fp and 0xFF
                    var rr = fr * 257
                    var gg = fg * 257
                    var bb = fb * 257
                    val px = x - imgX
                    if (inPhotoY && px in 0 until pw && (px + cx0) in 0 until w0) {
                        val bp = baseRow[px + cx0]
                        val si = ((py + cy0) * w0 + (px + cx0)) * 4
                        // 8 位图层（颗粒/日期/SPTV）只贡献「相对底图的差值」，
                        // 加到宿主 16 位底上 —— 低 8 位精度不被图层抹平。
                        rr = (base16.px[si].toInt() and 0xFFFF) + (fr - ((bp ushr 16) and 0xFF)) * 257
                        gg = (base16.px[si + 1].toInt() and 0xFFFF) + (fg - ((bp ushr 8) and 0xFF)) * 257
                        bb = (base16.px[si + 2].toInt() and 0xFFFF) + (fb - (bp and 0xFF)) * 257
                        if (fp != bp) touched++
                    }
                    val i = start + x * 4
                    outPx[i] = rr.coerceIn(0, 65535).toShort()
                    outPx[i + 1] = gg.coerceIn(0, 65535).toShort()
                    outPx[i + 2] = bb.coerceIn(0, 65535).toShort()
                    outPx[i + 3] = (-1).toShort()
                }
            }
            if (final8 !== work8 && final8 !== base8) final8.recycle()
            if (work8 !== base8) work8.recycle()
            base8.recycle()
            Log.i(TAG, "16 位合成 ${ow}x${oh} 图层像素=$touched/${ow.toLong() * oh} " +
                "frame=${cfg.printFrame} diff=${cfg.diffusionFamily}")
            return Frame16(outPx, ow, oh)
        }
        base8.recycle()
        return base16
    }
}
